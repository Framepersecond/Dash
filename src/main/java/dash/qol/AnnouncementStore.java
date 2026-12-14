package dash.qol;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalTime;
import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

/**
 * Scheduled announcements, kept in {@code announcements.tsv} of the module folder (one tab separated line each, the text
 * last; texts never contain control characters, so tabs and new lines cannot appear inside a field). Thread safe.
 */
public final class AnnouncementStore {
    public static final int MAX_ENTRIES = 50;
    public static final int MIN_INTERVAL = 1;
    public static final int MAX_INTERVAL = 10_080;
    /** A daily announcement whose time passed longer ago than this (server down) waits for the next day. */
    static final long DAILY_GRACE_MILLIS = 10 * 60_000L;

    private final Path file;
    private final List<Announcement> items = new ArrayList<>();
    private int nextId = 1;

    /**
     * One announcement. {@code mode} is {@code interval} (every {@code intervalMinutes}) or {@code daily} (at
     * {@code dailyTime}, HH:mm server time); {@code start}/{@code end} are epoch millis or 0 for none.
     */
    public record Announcement(int id, boolean enabled, String mode, int intervalMinutes, String dailyTime, long start, long end,
            String scope, long createdAt, long lastSent, String createdBy, String text) {

        public boolean daily() {
            return "daily".equals(mode);
        }

        Announcement withEnabled(boolean on) {
            return new Announcement(id, on, mode, intervalMinutes, dailyTime, start, end, scope, createdAt, lastSent, createdBy, text);
        }

        Announcement withLastSent(long millis) {
            return new Announcement(id, enabled, mode, intervalMinutes, dailyTime, start, end, scope, createdAt, millis, createdBy, text);
        }
    }

    public AnnouncementStore(Path file) {
        this.file = file;
        load();
    }

    public synchronized List<Announcement> list() {
        return List.copyOf(items);
    }

    public synchronized Optional<Announcement> find(int id) {
        return items.stream().filter(a -> a.id() == id).findFirst();
    }

    /**
     * Validates and stores a new announcement; returns null and the new entry through {@code created}, or a short
     * English reason why it was refused.
     */
    public synchronized String add(String text, String mode, int intervalMinutes, String dailyTime, long start, long end,
            String scope, String createdBy, long now, List<Announcement> created) {
        String problem = validate(text, mode, intervalMinutes, dailyTime, start, end, scope);
        if (problem != null) {
            return problem;
        }
        if (items.size() >= MAX_ENTRIES) {
            return "There are already " + MAX_ENTRIES + " announcements. Delete one first.";
        }
        boolean daily = "daily".equals(mode);
        Announcement a = new Announcement(nextId++, true, daily ? "daily" : "interval", daily ? 0 : intervalMinutes,
                daily ? dailyTime : "", start, end, scope == null ? "" : scope, now, 0L, clean(createdBy), text.trim());
        items.add(a);
        save();
        if (created != null) {
            created.add(a);
        }
        return null;
    }

    static String validate(String text, String mode, int intervalMinutes, String dailyTime, long start, long end, String scope) {
        String problem = QolRules.textProblem(text == null ? null : text.trim(), QolRules.MAX_ANNOUNCEMENT, true);
        if (problem != null) {
            return problem;
        }
        if (!QolRules.validScope(scope)) {
            return "Unknown server.";
        }
        if ("daily".equals(mode)) {
            if (parseTime(dailyTime) == null) {
                return "Enter the daily time as HH:mm.";
            }
        } else if ("interval".equals(mode)) {
            if (intervalMinutes < MIN_INTERVAL || intervalMinutes > MAX_INTERVAL) {
                return "The interval must be between " + MIN_INTERVAL + " and " + MAX_INTERVAL + " minutes.";
            }
        } else {
            return "Choose an interval or a daily time.";
        }
        if (start < 0 || end < 0 || (start > 0 && end > 0 && end <= start)) {
            return "The end must be after the start.";
        }
        return null;
    }

    public synchronized boolean setEnabled(int id, boolean on) {
        for (int i = 0; i < items.size(); i++) {
            if (items.get(i).id() == id) {
                items.set(i, items.get(i).withEnabled(on));
                save();
                return true;
            }
        }
        return false;
    }

    public synchronized boolean delete(int id) {
        boolean removed = items.removeIf(a -> a.id() == id);
        if (removed) {
            save();
        }
        return removed;
    }

    public synchronized void markSent(int id, long millis) {
        for (int i = 0; i < items.size(); i++) {
            if (items.get(i).id() == id) {
                items.set(i, items.get(i).withLastSent(millis));
                save();
                return;
            }
        }
    }

    /** The announcements that should go out now. */
    public synchronized List<Announcement> due(long now, ZoneId zone) {
        List<Announcement> out = new ArrayList<>();
        for (Announcement a : items) {
            if (isDue(a, now, zone)) {
                out.add(a);
            }
        }
        return out;
    }

    /**
     * Interval: one interval after the last send (or after creation/start). Daily: the most recent daily time that is
     * after creation/start and after the last send, at most {@link #DAILY_GRACE_MILLIS} ago.
     */
    public static boolean isDue(Announcement a, long now, ZoneId zone) {
        if (!a.enabled() || (a.start() > 0 && now < a.start()) || (a.end() > 0 && now > a.end())) {
            return false;
        }
        long anchor = Math.max(a.createdAt(), a.start());
        if (!a.daily()) {
            long base = a.lastSent() > 0 ? a.lastSent() : anchor;
            return now >= base + a.intervalMinutes() * 60_000L;
        }
        LocalTime time = parseTime(a.dailyTime());
        if (time == null) {
            return false;
        }
        ZonedDateTime current = Instant.ofEpochMilli(now).atZone(zone);
        ZonedDateTime slot = current.toLocalDate().atTime(time).atZone(zone);
        if (slot.isAfter(current)) {
            slot = slot.minusDays(1);
        }
        long slotMillis = slot.toInstant().toEpochMilli();
        return slotMillis >= anchor && slotMillis > a.lastSent() && now - slotMillis <= DAILY_GRACE_MILLIS;
    }

    /** The next time the announcement goes out, or -1 when it never will (disabled, ended). */
    public static long nextRun(Announcement a, long now, ZoneId zone) {
        if (!a.enabled() || (a.end() > 0 && now > a.end())) {
            return -1L;
        }
        long anchor = Math.max(a.createdAt(), a.start());
        long next;
        if (!a.daily()) {
            long base = a.lastSent() > 0 ? a.lastSent() : anchor;
            next = Math.max(now, base + a.intervalMinutes() * 60_000L);
        } else {
            LocalTime time = parseTime(a.dailyTime());
            if (time == null) {
                return -1L;
            }
            ZonedDateTime from = Instant.ofEpochMilli(Math.max(now, anchor)).atZone(zone);
            ZonedDateTime slot = from.toLocalDate().atTime(time).atZone(zone);
            if (slot.isBefore(from) || slot.toInstant().toEpochMilli() <= a.lastSent()) {
                slot = slot.plusDays(1);
            }
            next = slot.toInstant().toEpochMilli();
        }
        return a.end() > 0 && next > a.end() ? -1L : next;
    }

    static LocalTime parseTime(String text) {
        if (text == null || !text.matches("([01][0-9]|2[0-3]):[0-5][0-9]")) {
            return null;
        }
        return LocalTime.of(Integer.parseInt(text.substring(0, 2)), Integer.parseInt(text.substring(3, 5)));
    }

    /** {@code yyyy-MM-ddTHH:mm} (an HTML datetime-local value) in {@code zone} to epoch millis; 0 for blank, -1 when invalid. */
    public static long parseDateTime(String text, ZoneId zone) {
        if (text == null || text.isBlank()) {
            return 0L;
        }
        String value = text.trim();
        if (!value.matches("[0-9]{4}-[0-9]{2}-[0-9]{2}T[0-9]{2}:[0-9]{2}")) {
            return -1L;
        }
        try {
            LocalDate date = LocalDate.parse(value.substring(0, 10));
            LocalTime time = parseTime(value.substring(11));
            if (time == null) {
                return -1L;
            }
            return date.atTime(time).atZone(zone).toInstant().toEpochMilli();
        } catch (RuntimeException ex) {
            return -1L;
        }
    }

    private static String clean(String text) {
        return QolRules.auditText(text == null ? "" : text, 64).replace('\t', ' ');
    }

    private void load() {
        items.clear();
        if (!Files.isRegularFile(file)) {
            return;
        }
        try {
            for (String line : Files.readAllLines(file, StandardCharsets.UTF_8)) {
                String[] f = line.split("\t", 12);
                if (f.length != 12) {
                    continue;
                }
                try {
                    Announcement a = new Announcement(Integer.parseInt(f[0]), "1".equals(f[1]), f[2], Integer.parseInt(f[3]), f[4],
                            Long.parseLong(f[5]), Long.parseLong(f[6]), f[7], Long.parseLong(f[8]), Long.parseLong(f[9]), f[10], f[11]);
                    if (validate(a.text(), a.mode(), a.intervalMinutes(), a.dailyTime(), a.start(), a.end(), a.scope()) != null
                            || items.size() >= MAX_ENTRIES) {
                        continue;
                    }
                    items.add(a);
                    nextId = Math.max(nextId, a.id() + 1);
                } catch (NumberFormatException ignored) {
                    // a damaged line is skipped
                }
            }
        } catch (IOException ignored) {
            // unreadable file: start empty
        }
    }

    private void save() {
        StringBuilder out = new StringBuilder();
        for (Announcement a : items) {
            out.append(a.id()).append('\t').append(a.enabled() ? "1" : "0").append('\t').append(a.mode()).append('\t')
                    .append(a.intervalMinutes()).append('\t').append(a.dailyTime()).append('\t').append(a.start()).append('\t')
                    .append(a.end()).append('\t').append(a.scope()).append('\t').append(a.createdAt()).append('\t')
                    .append(a.lastSent()).append('\t').append(a.createdBy()).append('\t').append(a.text()).append('\n');
        }
        try {
            Path parent = file.getParent();
            if (parent != null) {
                Files.createDirectories(parent);
            }
            Path tmp = file.resolveSibling(file.getFileName() + ".tmp");
            Files.writeString(tmp, out.toString(), StandardCharsets.UTF_8);
            try {
                Files.move(tmp, file, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
            } catch (AtomicMoveNotSupportedException ex) {
                Files.move(tmp, file, StandardCopyOption.REPLACE_EXISTING);
            }
        } catch (IOException ignored) {
            // keeps the in-memory state; the next change tries again
        }
    }
}
