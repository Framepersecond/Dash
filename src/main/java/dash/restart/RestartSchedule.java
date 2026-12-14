package dash.restart;

import java.time.DayOfWeek;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeParseException;
import java.time.format.TextStyle;
import java.util.ArrayList;
import java.util.Collections;
import java.util.EnumSet;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.Set;
import java.util.TreeSet;

/**
 * Restart schedules and the computation of the next restart time (platform free, no clock of its own).
 *
 * <p>A schedule is "daily" (one or more local times, optionally only on some weekdays) or "once" (a local date and
 * time). Times are local wall-clock times in the configured zone, so a restart at 04:00 stays at 04:00 across daylight
 * saving changes. A time that does not exist on a spring-forward day (02:30 when 02:00 jumps to 03:00) moves forward by
 * the length of the gap (03:30); a time that exists twice on a fall-back day fires only once, at its first
 * occurrence.
 */
public final class RestartSchedule {
    public static final int MAX_ENTRIES = 20;
    public static final int MAX_TIMES = 12;
    private static final DateTimeFormatter TIME = DateTimeFormatter.ofPattern("HH:mm", Locale.ROOT);
    private static final DateTimeFormatter STAMP = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm", Locale.ROOT);

    private RestartSchedule() {
    }

    public enum Kind {
        DAILY, ONCE
    }

    /**
     * One schedule. {@code days} empty = every day (daily only); {@code at} is set for ONCE only; {@code times} for DAILY only.
     */
    public record Entry(String id, Kind kind, List<LocalTime> times, Set<DayOfWeek> days, LocalDateTime at, boolean enabled,
            String label) {
        public Entry {
            id = id == null ? "" : id;
            times = times == null ? List.of() : List.copyOf(times);
            days = days == null || days.isEmpty() ? Set.of() : Collections.unmodifiableSet(EnumSet.copyOf(days));
            label = label == null ? "" : label;
        }

        public Entry withEnabled(boolean value) {
            return new Entry(id, kind, times, days, at, value, label);
        }
    }

    /** The earliest enabled occurrence after {@code after}, with the schedule it belongs to. */
    public record Next(Instant when, Entry entry) {
    }

    // ------------------------------------------------------------------ computation

    /** The first occurrence of {@code entry} strictly after {@code after}, or empty (disabled, or a one-off in the past). */
    public static Optional<Instant> next(Entry entry, ZoneId zone, Instant after) {
        if (!entry.enabled()) {
            return Optional.empty();
        }
        if (entry.kind() == Kind.ONCE) {
            if (entry.at() == null) {
                return Optional.empty();
            }
            Instant when = resolve(entry.at().toLocalDate(), entry.at().toLocalTime(), zone);
            return when.isAfter(after) ? Optional.of(when) : Optional.empty();
        }
        if (entry.times().isEmpty()) {
            return Optional.empty();
        }
        LocalDate start = after.atZone(zone).toLocalDate().minusDays(1);
        Instant best = null;
        for (int offset = 0; offset <= 15; offset++) {
            LocalDate date = start.plusDays(offset);
            if (!entry.days().isEmpty() && !entry.days().contains(date.getDayOfWeek())) {
                continue;
            }
            for (LocalTime time : entry.times()) {
                Instant candidate = resolve(date, time, zone);
                if (candidate.isAfter(after) && (best == null || candidate.isBefore(best))) {
                    best = candidate;
                }
            }
            if (best != null) {
                break;
            }
        }
        return Optional.ofNullable(best);
    }

    /** The earliest next occurrence over all schedules. */
    public static Optional<Next> next(List<Entry> entries, ZoneId zone, Instant after) {
        Next best = null;
        for (Entry entry : entries) {
            Optional<Instant> when = next(entry, zone, after);
            if (when.isPresent() && (best == null || when.get().isBefore(best.when()))) {
                best = new Next(when.get(), entry);
            }
        }
        return Optional.ofNullable(best);
    }

    /** Local date and time to an instant; a gap moves forward, an overlap takes the first (earlier) offset. */
    static Instant resolve(LocalDate date, LocalTime time, ZoneId zone) {
        return ZonedDateTime.of(date, time, zone).toInstant();
    }

    // ------------------------------------------------------------------ parsing and formatting

    /** {@code "04:00, 16:30"} to times (sorted, unique); throws {@link IllegalArgumentException} with a short reason. */
    public static List<LocalTime> parseTimes(String text) {
        TreeSet<LocalTime> out = new TreeSet<>();
        for (String part : (text == null ? "" : text).split("[,;\\s]+")) {
            if (part.isBlank()) {
                continue;
            }
            String p = part.trim();
            if (!p.matches("([01]?\\d|2[0-3]):[0-5]\\d")) {
                throw new IllegalArgumentException("'" + p + "' is not a time like 04:00.");
            }
            out.add(LocalTime.parse(p.length() == 4 ? "0" + p : p));
        }
        if (out.isEmpty()) {
            throw new IllegalArgumentException("Enter at least one time like 04:00.");
        }
        if (out.size() > MAX_TIMES) {
            throw new IllegalArgumentException("At most " + MAX_TIMES + " times per schedule.");
        }
        return List.copyOf(out);
    }

    /** {@code "mon,wed"}, {@code "weekdays"}, {@code "weekend"}, {@code ""} (every day) or {@code "all"} to weekdays. */
    public static Set<DayOfWeek> parseDays(String text) {
        Set<DayOfWeek> out = EnumSet.noneOf(DayOfWeek.class);
        for (String raw : (text == null ? "" : text).toLowerCase(Locale.ROOT).split("[,;\\s]+")) {
            String part = raw.trim();
            if (part.isEmpty() || part.equals("all") || part.equals("daily") || part.equals("every")) {
                continue;
            }
            switch (part) {
                case "weekdays" -> out.addAll(EnumSet.range(DayOfWeek.MONDAY, DayOfWeek.FRIDAY));
                case "weekend", "weekends" -> out.addAll(EnumSet.of(DayOfWeek.SATURDAY, DayOfWeek.SUNDAY));
                default -> {
                    DayOfWeek day = day(part);
                    if (day == null) {
                        throw new IllegalArgumentException("'" + part + "' is not a weekday (use mon, tue, wed, thu, fri, sat, sun).");
                    }
                    out.add(day);
                }
            }
        }
        return out.size() == 7 ? Set.of() : out;
    }

    private static DayOfWeek day(String part) {
        if (part.length() < 3) {
            return null;
        }
        for (DayOfWeek day : DayOfWeek.values()) {
            String name = day.getDisplayName(TextStyle.FULL, Locale.ENGLISH).toLowerCase(Locale.ROOT);
            if (name.startsWith(part) && part.length() >= 3) {
                return day;
            }
        }
        return null;
    }

    /** {@code "2026-11-01 04:00"} (also with a T) to a local date-time; throws {@link IllegalArgumentException}. */
    public static LocalDateTime parseAt(String text) {
        String value = text == null ? "" : text.trim().replace('T', ' ');
        try {
            return LocalDateTime.parse(value, STAMP);
        } catch (DateTimeParseException ex) {
            throw new IllegalArgumentException("Use the form 2026-11-01 04:00 (year-month-day hour:minute).");
        }
    }

    /** Resolves a zone id; empty or unknown text gives the fallback. */
    public static ZoneId zone(String id, ZoneId fallback) {
        if (id == null || id.isBlank()) {
            return fallback;
        }
        try {
            return ZoneId.of(id.trim());
        } catch (RuntimeException ex) {
            return fallback;
        }
    }

    public static boolean validZone(String id) {
        if (id == null || id.isBlank()) {
            return true;
        }
        try {
            ZoneId.of(id.trim());
            return true;
        } catch (RuntimeException ex) {
            return false;
        }
    }

    public static String describe(Entry e) {
        if (e.kind() == Kind.ONCE) {
            return "Once, " + (e.at() == null ? "?" : STAMP.format(e.at()));
        }
        StringBuilder times = new StringBuilder();
        for (LocalTime t : e.times()) {
            times.append(times.length() == 0 ? "" : ", ").append(TIME.format(t));
        }
        String days = e.days().isEmpty() ? "Every day"
                : e.days().stream().sorted().map(d -> d.getDisplayName(TextStyle.SHORT, Locale.ENGLISH)).reduce((a, b) -> a + ", " + b).orElse("");
        return days + " at " + times;
    }

    public static String formatTimes(List<LocalTime> times) {
        List<String> out = new ArrayList<>();
        for (LocalTime t : times) {
            out.add(TIME.format(t));
        }
        return String.join(", ", out);
    }

    public static String formatDays(Set<DayOfWeek> days) {
        List<String> out = new ArrayList<>();
        for (DayOfWeek d : days.stream().sorted().toList()) {
            out.add(d.getDisplayName(TextStyle.SHORT, Locale.ENGLISH).toLowerCase(Locale.ROOT));
        }
        return String.join(",", out);
    }

    public static String formatAt(LocalDateTime at) {
        return at == null ? "" : STAMP.format(at);
    }

    // ------------------------------------------------------------------ persistence line

    /** {@code id|kind|times|days|at|enabled|label} (label without the separator). */
    public static String toLine(Entry e) {
        return e.id() + "|" + e.kind().name() + "|" + formatTimes(e.times()) + "|" + formatDays(e.days()) + "|" + formatAt(e.at()) + "|"
                + e.enabled() + "|" + e.label().replace('|', ' ');
    }

    /** Parses a stored line; null when it is damaged (such an entry is dropped, never repaired by guessing). */
    public static Entry fromLine(String line) {
        if (line == null) {
            return null;
        }
        String[] p = line.split("\\|", -1);
        if (p.length < 7) {
            return null;
        }
        try {
            Kind kind = Kind.valueOf(p[1]);
            if (!p[0].matches("[a-z0-9]{3,16}")) {
                return null;
            }
            return new Entry(p[0], kind, kind == Kind.DAILY ? parseTimes(p[2]) : List.of(), kind == Kind.DAILY ? parseDays(p[3]) : Set.of(),
                    kind == Kind.ONCE ? parseAt(p[4]) : null, Boolean.parseBoolean(p[5]), p[6]);
        } catch (RuntimeException ex) {
            return null;
        }
    }
}
