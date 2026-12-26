package dash.security;

import dash.restart.RestartSchedule;
import dash.restart.RestartTimeline;

import java.time.DayOfWeek;
import java.time.Instant;
import java.time.LocalTime;
import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.util.List;
import java.util.Set;

/** The week layout of the restart page: counts per day, past / next / skipped marks, disabled schedules. Platform free. */
public final class OpsViewTest {
    private OpsViewTest() {
    }

    private static void check(boolean ok, String what) {
        if (!ok) {
            throw new AssertionError("OpsViewTest: " + what);
        }
    }

    public static void run() {
        ZoneId zone = ZoneId.of("UTC");
        Instant now = ZonedDateTime.of(2026, 1, 5, 10, 0, 0, 0, zone).toInstant();
        RestartSchedule.Entry daily = new RestartSchedule.Entry("a", RestartSchedule.Kind.DAILY, List.of(LocalTime.of(4, 0), LocalTime.of(16, 30)), Set.of(), null, true, "x");
        RestartSchedule.Entry off = new RestartSchedule.Entry("b", RestartSchedule.Kind.DAILY, List.of(LocalTime.of(5, 0)), Set.of(DayOfWeek.MONDAY), null, false, "");
        List<RestartTimeline.Day> days = RestartTimeline.week(List.of(daily, off), zone, now, 7, false);
        check(days.size() == 7, "seven rows");
        check(days.get(0).today() && !days.get(1).today(), "today is the first row");
        check(days.get(0).occurrences().size() == 2 && days.get(0).occurrences().get(0).past() && !days.get(0).occurrences().get(1).past(), "earlier today is past");
        check(days.get(0).occurrences().get(1).next() && !days.get(0).occurrences().get(0).next(), "the first upcoming one is next");
        check(days.stream().allMatch(d -> d.occurrences().size() == 2), "the disabled schedule does not appear");
        List<RestartTimeline.Day> skipped = RestartTimeline.week(List.of(daily), zone, now, 2, true);
        check(skipped.get(0).occurrences().get(1).skipped() && !skipped.get(0).occurrences().get(1).next() && skipped.get(1).occurrences().get(0).next(), "skip moves next to the following one");
        check(RestartTimeline.week(List.of(), zone, now, 7, false).stream().allMatch(d -> d.occurrences().isEmpty()), "empty");
        System.out.println("OpsViewTest: all checks passed");
    }
}
