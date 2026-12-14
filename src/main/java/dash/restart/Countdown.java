package dash.restart;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Locale;
import java.util.Optional;

/**
 * The warning logic of a restart countdown (platform free, no clock of its own: every call gets "now" in milliseconds,
 * so tests use a fake clock).
 *
 * <p>Marks are remaining-time points in seconds ("10m,5m,1m,30s,10s,5s"). {@link #poll} gives the warning that is due:
 * the smallest mark that has been reached and not announced yet; marks that were skipped (a late tick, or a countdown
 * that started with less time left than the biggest marks) are marked as announced without being repeated, so players
 * never get a burst of five messages.
 */
public final class Countdown {
    public static final int MAX_MARKS = 12;
    public static final int MAX_MARK_SECONDS = 24 * 3600;

    /** One warning: the mark that triggered it, the time left, and whether a title should be shown as well. */
    public record Announcement(int mark, long remainingSeconds, boolean title) {
        /** The seconds to say: the mark itself when the tick is within two seconds of it, else the real remainder. */
        public long displaySeconds() {
            return remainingSeconds >= mark - 2 && remainingSeconds <= mark ? mark : remainingSeconds;
        }
    }

    private final long targetMillis;
    private final List<Integer> marks;
    private final boolean[] announced;
    private final int titleBelowSeconds;

    public Countdown(long targetMillis, List<Integer> marks, int titleBelowSeconds) {
        this.targetMillis = targetMillis;
        List<Integer> sorted = new ArrayList<>(marks == null ? List.of() : marks);
        sorted.sort(Collections.reverseOrder());
        this.marks = List.copyOf(sorted);
        this.announced = new boolean[this.marks.size()];
        this.titleBelowSeconds = titleBelowSeconds;
    }

    public long targetMillis() {
        return targetMillis;
    }

    /** Whole seconds left, rounded up, never negative. */
    public long remainingSeconds(long nowMillis) {
        long ms = targetMillis - nowMillis;
        return ms <= 0 ? 0 : (ms + 999) / 1000;
    }

    public boolean finished(long nowMillis) {
        return nowMillis >= targetMillis;
    }

    /** The warning that is due now, if any; every mark that has been reached counts as announced afterwards. */
    public Optional<Announcement> poll(long nowMillis) {
        long remaining = remainingSeconds(nowMillis);
        if (remaining <= 0) {
            return Optional.empty();
        }
        int due = -1;
        for (int i = 0; i < marks.size(); i++) {
            if (!announced[i] && remaining <= marks.get(i)) {
                announced[i] = true;
                due = marks.get(i);
            }
        }
        // marks are sorted from big to small, so the last one reached is the smallest
        return due < 0 ? Optional.empty() : Optional.of(new Announcement(due, remaining, due <= titleBelowSeconds));
    }

    /** The biggest mark in seconds: how long before the restart the countdown has to begin (0 without marks). */
    public static long leadSeconds(List<Integer> marks) {
        long lead = 0;
        for (int mark : marks) {
            lead = Math.max(lead, mark);
        }
        return lead;
    }

    // ------------------------------------------------------------------ parsing and wording

    /** {@code "10m,5m,1m,30s,10s,5s"} to seconds, biggest first; plain numbers are seconds. Throws with a short reason. */
    public static List<Integer> parseMarks(String text) {
        List<Integer> out = new ArrayList<>();
        for (String raw : (text == null ? "" : text).split("[,;\\s]+")) {
            String part = raw.trim().toLowerCase(Locale.ROOT);
            if (part.isEmpty()) {
                continue;
            }
            if (!part.matches("\\d{1,6}[smh]?")) {
                throw new IllegalArgumentException("'" + part + "' is not a time like 10m, 30s or 1h.");
            }
            char unit = part.charAt(part.length() - 1);
            long value = Long.parseLong(Character.isDigit(unit) ? part : part.substring(0, part.length() - 1));
            long seconds = unit == 'm' ? value * 60 : unit == 'h' ? value * 3600 : value;
            if (seconds < 1 || seconds > MAX_MARK_SECONDS) {
                throw new IllegalArgumentException("Warning times must be between 1 second and 24 hours.");
            }
            if (!out.contains((int) seconds)) {
                out.add((int) seconds);
            }
        }
        if (out.size() > MAX_MARKS) {
            throw new IllegalArgumentException("At most " + MAX_MARKS + " warning times.");
        }
        out.sort(Collections.reverseOrder());
        return List.copyOf(out);
    }

    public static String formatMarks(List<Integer> marks) {
        List<String> out = new ArrayList<>();
        for (int mark : marks) {
            out.add(mark % 3600 == 0 ? mark / 3600 + "h" : mark % 60 == 0 ? mark / 60 + "m" : mark + "s");
        }
        return String.join(",", out);
    }

    /** "5 minutes", "1 minute", "30 seconds", "1 second" (minutes only when at least two minutes and exact). */
    public static String words(long seconds) {
        if (seconds >= 120 && seconds % 60 == 0) {
            return seconds / 60 + " minutes";
        }
        if (seconds == 60) {
            return "1 minute";
        }
        if (seconds > 120) {
            long minutes = (seconds + 59) / 60;
            return minutes + " minutes";
        }
        return seconds + (seconds == 1 ? " second" : " seconds");
    }
}
