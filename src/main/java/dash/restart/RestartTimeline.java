package dash.restart;

import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;

/**
 * The planned restarts of the coming days, laid out for the week view of the restart page. Pure computation on top of
 * {@link RestartSchedule}: it never reads the clock (the caller passes "now"), so tests can pin it. Platform free.
 */
public final class RestartTimeline {
    /** Upper bound of occurrences per schedule and view, so a schedule with many times cannot blow up the page. */
    public static final int MAX_PER_SCHEDULE = 120;

    private RestartTimeline() {
    }

    /**
     * One planned restart. {@code past}: earlier today (already happened or missed). {@code skipped}: the single occurrence the
     * operator skipped. {@code next}: the first upcoming one that is not skipped.
     */
    public record Occurrence(Instant when, RestartSchedule.Entry entry, boolean past, boolean skipped, boolean next) {
    }

    /** One day row of the view. */
    public record Day(LocalDate date, boolean today, List<Occurrence> occurrences) {
    }

    /**
     * {@code days} rows starting with the day of {@code now} in {@code zone}. Only enabled schedules appear. {@code skipFirst}
     * is true when the operator skipped the next upcoming restart (that occurrence is marked, the one after it becomes {@code next}).
     */
    public static List<Day> week(List<RestartSchedule.Entry> entries, ZoneId zone, Instant now, int days, boolean skipFirst) {
        int span = Math.max(1, Math.min(31, days));
        LocalDate first = now.atZone(zone).toLocalDate();
        Instant from = first.atStartOfDay(zone).toInstant();
        Instant until = first.plusDays(span).atStartOfDay(zone).toInstant();
        List<Occurrence> all = new ArrayList<>();
        for (RestartSchedule.Entry entry : entries) {
            if (!entry.enabled()) {
                continue;
            }
            Instant after = from.minusMillis(1);
            for (int i = 0; i < MAX_PER_SCHEDULE; i++) {
                var next = RestartSchedule.next(entry, zone, after);
                if (next.isEmpty() || !next.get().isBefore(until)) {
                    break;
                }
                Instant when = next.get();
                after = when;
                all.add(new Occurrence(when, entry, when.isBefore(now), false, false));
            }
        }
        all.sort(Comparator.comparing(Occurrence::when));
        Instant skippedAt = null;
        Instant firstUpcoming = null;
        for (Occurrence o : all) {
            if (o.past()) {
                continue;
            }
            if (skipFirst && skippedAt == null) {
                skippedAt = o.when();
            } else if (firstUpcoming == null) {
                firstUpcoming = o.when();
            }
        }
        List<Day> out = new ArrayList<>();
        for (int d = 0; d < span; d++) {
            LocalDate date = first.plusDays(d);
            List<Occurrence> of = new ArrayList<>();
            for (Occurrence o : all) {
                if (o.when().atZone(zone).toLocalDate().equals(date)) {
                    boolean skipped = o.when().equals(skippedAt);
                    of.add(skipped || o.when().equals(firstUpcoming) ? new Occurrence(o.when(), o.entry(), false, skipped, !skipped) : o);
                }
            }
            out.add(new Day(date, d == 0, List.copyOf(of)));
        }
        return out;
    }

    /** Minutes since local midnight of {@code when} (for the position on the 24 hour track). */
    public static int minuteOfDay(Instant when, ZoneId zone) {
        var t = when.atZone(zone).toLocalTime();
        return t.getHour() * 60 + t.getMinute();
    }
}
