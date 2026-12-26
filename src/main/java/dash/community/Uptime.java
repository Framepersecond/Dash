package dash.community;

import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Base64;
import java.util.List;

/**
 * Uptime history with one sample per minute for the last 30 days in a ring of 2-bit states (about 11 KB on disk).
 * States: {@code UP}, {@code DOWN}, {@code PLANNED} (restart or maintenance: counted neither way) and no data. The
 * percentage of a window is up / (up + down) over the minutes that have data; with no data it is {@code -1}. After a
 * restart the minutes between the last sample and the first new one are filled by {@link #fillGap}: down, or planned for a
 * short announced restart. Not thread-safe by itself: the owner synchronises (the status service does). Platform free.
 */
public final class Uptime {
    public static final byte NONE = 0;
    public static final byte UP = 1;
    public static final byte DOWN = 2;
    public static final byte PLANNED = 3;
    /** Minutes kept: 30 days. */
    public static final int CAPACITY = 30 * 24 * 60;

    private final byte[] slots = new byte[CAPACITY];
    private long latest = Long.MIN_VALUE;

    public long latestMinute() {
        return latest;
    }

    public static long minuteOf(long millis) {
        return Math.floorDiv(millis, 60_000L);
    }

    public boolean hasData() {
        return latest != Long.MIN_VALUE;
    }

    /** Records the state of {@code minute}; older minutes inside the ring may be corrected, newer ones advance the ring. */
    public void record(long minute, byte state) {
        if (latest == Long.MIN_VALUE) {
            latest = minute;
            slots[slot(minute)] = state;
            return;
        }
        if (minute > latest) {
            long skipped = Math.min(minute - latest - 1, CAPACITY);
            for (long i = 1; i <= skipped; i++) {
                slots[slot(latest + i)] = NONE;
            }
            if (minute - latest - 1 > CAPACITY) {
                java.util.Arrays.fill(slots, NONE);
            }
            latest = minute;
            slots[slot(minute)] = state;
        } else if (minute > latest - CAPACITY) {
            slots[slot(minute)] = state;
        }
    }

    /**
     * Fills the minutes after the last sample and before {@code nowMinute} (the process was not running). The first
     * {@code plannedMinutes} are {@link #PLANNED} when {@code planned}, everything else is {@link #DOWN}.
     */
    public void fillGap(long nowMinute, boolean planned, long plannedMinutes) {
        if (latest == Long.MIN_VALUE || nowMinute <= latest + 1) {
            return;
        }
        long gap = nowMinute - latest - 1;
        long from = latest + 1;
        long limit = Math.min(gap, CAPACITY);
        long skipFrom = gap - limit;
        for (long i = skipFrom; i < gap; i++) {
            byte state = planned && i < plannedMinutes ? PLANNED : DOWN;
            long m = from + i;
            slots[slot(m)] = state;
        }
        latest = nowMinute - 1;
    }

    public byte stateAt(long minute) {
        if (latest == Long.MIN_VALUE || minute > latest || minute <= latest - CAPACITY) {
            return NONE;
        }
        return slots[slot(minute)];
    }

    /** Percent (0-100, rounded down to two decimals) over the last {@code windowMinutes} up to {@code nowMinute}; -1 without data. */
    public double percent(long nowMinute, int windowMinutes) {
        long up = 0;
        long down = 0;
        int window = Math.min(windowMinutes, CAPACITY);
        for (int i = 0; i < window; i++) {
            byte s = stateAt(nowMinute - i);
            if (s == UP) {
                up++;
            } else if (s == DOWN) {
                down++;
            }
        }
        if (up + down == 0) {
            return -1;
        }
        return Math.floor(up * 10000.0 / (up + down)) / 100.0;
    }

    /** Minutes of the last {@code windowMinutes} in which the server was seen running (up or planned maintenance). */
    public long runningMinutes(long nowMinute, int windowMinutes) {
        long n = 0;
        int window = Math.min(windowMinutes, CAPACITY);
        for (int i = 0; i < window; i++) {
            byte s = stateAt(nowMinute - i);
            if (s == UP || s == PLANNED) {
                n++;
            }
        }
        return n;
    }

    /** Daily availability for the last {@code days} days, oldest first: percent or -1 for a day without data. */
    public List<Double> dailyBars(long nowMinute, int days) {
        List<Double> out = new ArrayList<>();
        for (int d = days - 1; d >= 0; d--) {
            long up = 0;
            long down = 0;
            for (int i = 0; i < 1440; i++) {
                byte s = stateAt(nowMinute - (long) d * 1440 - i);
                if (s == UP) {
                    up++;
                } else if (s == DOWN) {
                    down++;
                }
            }
            out.add(up + down == 0 ? -1.0 : Math.floor(up * 10000.0 / (up + down)) / 100.0);
        }
        return out;
    }

    /** Minutes of one calendar day (UTC) by state; {@code startMinute} is the first minute of the day. */
    public record Day(long startMinute, int up, int down, int planned) {
        /** Availability of the day (planned minutes count neither way), -1 without up or down minutes. */
        public double percent() {
            return up + down == 0 ? -1.0 : Math.floor(up * 10000.0 / (up + down)) / 100.0;
        }

        public boolean hasData() {
            return up + down + planned > 0;
        }
    }

    /**
     * The last {@code days} calendar days (UTC) up to {@code nowMinute}, oldest first; the last one is today (so far).
     * Unlike {@link #dailyBars} the days start at midnight UTC, so a bar can be labelled with its date.
     */
    public List<Day> days(long nowMinute, int days) {
        List<Day> out = new ArrayList<>();
        long today = Math.floorDiv(nowMinute, 1440L) * 1440L;
        for (int d = days - 1; d >= 0; d--) {
            long start = today - (long) d * 1440L;
            int up = 0;
            int down = 0;
            int planned = 0;
            long end = Math.min(start + 1439L, nowMinute);
            for (long m = start; m <= end; m++) {
                byte s = stateAt(m);
                if (s == UP) {
                    up++;
                } else if (s == DOWN) {
                    down++;
                } else if (s == PLANNED) {
                    planned++;
                }
            }
            out.add(new Day(start, up, down, planned));
        }
        return out;
    }

    // ------------------------------------------------------------------ persistence

    public String serialize() {
        byte[] packed = new byte[(CAPACITY + 3) / 4];
        for (int i = 0; i < CAPACITY; i++) {
            packed[i / 4] |= (byte) ((slots[i] & 3) << ((i % 4) * 2));
        }
        return "v1\n" + latest + "\n" + Base64.getEncoder().encodeToString(packed) + "\n";
    }

    public static Uptime parse(String text) {
        Uptime out = new Uptime();
        if (text == null) {
            return out;
        }
        try {
            String[] lines = text.split("\n");
            if (lines.length < 3 || !"v1".equals(lines[0].trim())) {
                return out;
            }
            long latest = Long.parseLong(lines[1].trim());
            byte[] packed = Base64.getDecoder().decode(lines[2].trim());
            if (packed.length != (CAPACITY + 3) / 4) {
                return out;
            }
            for (int i = 0; i < CAPACITY; i++) {
                out.slots[i] = (byte) ((packed[i / 4] >> ((i % 4) * 2)) & 3);
            }
            out.latest = latest;
        } catch (RuntimeException ex) {
            return new Uptime();
        }
        return out;
    }

    public static Uptime load(Path file) {
        try {
            if (file != null && java.nio.file.Files.isRegularFile(file) && java.nio.file.Files.size(file) < 64 * 1024) {
                return parse(new String(java.nio.file.Files.readAllBytes(file), StandardCharsets.UTF_8));
            }
        } catch (java.io.IOException | RuntimeException ignored) {
            // behave like no history
        }
        return new Uptime();
    }

    public boolean save(Path file) {
        return Lines.write(file, List.of(serialize().stripTrailing()));
    }

    private static int slot(long minute) {
        return (int) Math.floorMod(minute, (long) CAPACITY);
    }
}
