package dash.security;

import dash.community.Incidents;
import dash.community.StatusView;
import dash.community.Uptime;

import java.util.List;

/**
 * Status page uptime history: calendar days from the minute ring, the per-day incident counts (only from what the viewer
 * may see), the colours and tooltips of the 30-day strip. Platform free: copied byte-identically to the mods.
 */
public final class UptimeStripTest {
    private static final String S = "UptimeStripTest";

    private UptimeStripTest() {
    }

    public static void main(String[] args) {
        run();
    }

    private static void ok(boolean condition, String message) {
        if (!condition) {
            throw new AssertionError(S + ": " + message);
        }
    }

    public static void run() {
        days();
        strip();
        System.out.println("UptimeStripTest: all checks passed");
    }

    private static void days() {
        long day0 = 20_000L * 1440L; // a midnight (UTC) in minutes
        long now = day0 + 2 * 1440L + 600; // 10:00 on the third day
        Uptime u = new Uptime();
        for (long m = day0; m <= now; m++) {
            byte s = Uptime.UP;
            if (m >= day0 + 1440 && m < day0 + 1440 + 60) {
                s = Uptime.DOWN; // one hour down on day two
            } else if (m >= day0 + 1440 + 120 && m < day0 + 1440 + 150) {
                s = Uptime.PLANNED; // 30 minutes maintenance
            }
            u.record(m, s);
        }
        List<Uptime.Day> days = u.days(now, 30);
        ok(days.size() == 30, "30 bars");
        Uptime.Day today = days.get(29);
        ok(today.startMinute() == day0 + 2 * 1440L && today.up() == 601 && today.down() == 0, "today so far: " + today);
        Uptime.Day two = days.get(28);
        ok(two.down() == 60 && two.planned() == 30 && two.up() == 1440 - 90, "day two minutes: " + two);
        ok(two.percent() == Math.floor((1350 * 10000.0) / 1410) / 100.0, "planned minutes count neither way: " + two.percent());
        ok(days.get(27).percent() == 100.0 && days.get(0).percent() == -1.0 && !days.get(0).hasData(), "full day and day without data");
        Uptime maint = new Uptime();
        for (long m = day0; m < day0 + 1440; m++) {
            maint.record(m, Uptime.PLANNED);
        }
        Uptime.Day onlyPlanned = maint.days(day0 + 1439, 1).get(0);
        ok(onlyPlanned.percent() == -1.0 && onlyPlanned.hasData(), "a maintenance-only day has data but no percentage");
        // incidents per day: an incident spanning day two and day three counts on both, an open one up to now
        long ms = 60_000L;
        Incidents.Incident spanning = incident("a", (day0 + 1440 + 1400) * ms, (day0 + 2 * 1440 + 10) * ms);
        Incidents.Incident open = incident("b", (day0 + 2 * 1440 + 5) * ms, 0);
        List<StatusView.DayBar> bars = StatusView.dayBars(days, List.of(spanning, open), now * ms);
        ok(bars.get(28).incidents() == 1 && bars.get(29).incidents() == 2 && bars.get(27).incidents() == 0, "incident counts per day");
        ok(StatusView.dayBars(days, null, now * ms).stream().allMatch(b -> b.incidents() == -1), "no list, no counts");
        ok(bars.get(28).downMinutes() == 60 && bars.get(28).plannedMinutes() == 30 && bars.get(29).dayStartMillis() == (day0 + 2 * 1440L) * ms, "bar fields");
        StatusView.DayBar mb = StatusView.dayBars(maint.days(day0 + 1439, 1), null, 0).get(0);
        ok(mb.maintenanceOnly(), "maintenance-only bar");
    }

    private static void strip() {
        long ms = 86_400_000L;
        List<StatusView.DayBar> bars = List.of(
                new StatusView.DayBar(20_000L * ms, -1, 0, 0, 0),
                new StatusView.DayBar(20_001L * ms, 99.95, 1, 0, 0),
                new StatusView.DayBar(20_002L * ms, 96.0, 50, 20, 1),
                new StatusView.DayBar(20_003L * ms, 80.0, 300, 0, 2),
                new StatusView.DayBar(20_004L * ms, -1, 0, 1440, 0));
        String pub = StatusView.strip(bars, 93.5);
        ok(pub.contains("93.50%") && pub.contains("Last 30 days"), "overall percentage: " + pub);
        ok(pub.contains("title=\"2024-10-04: no data, 0 incidents\""), "tooltip with date and count: " + pub);
        ok(pub.contains("99.95%") && pub.contains("96.00%, 1 incident, maintenance") && pub.contains("80.00%, 2 incidents"), "tooltips");
        ok(pub.contains("maintenance\"") && pub.contains("#3b7bd4"), "maintenance-only day is blue");
        ok(pub.contains("var(--ok,#2e9e5b)") && pub.contains("#d9a21b") && pub.contains("#cf4a3d") && pub.contains("var(--schh)"), "colours by uptime");
        ok(!pub.contains("min down") && !pub.contains("min maintenance"), "the public strip has no minute counts");
        String staff = StatusView.strip(bars, 93.5, true);
        ok(staff.contains("50 min down") && staff.contains("20 min maintenance") && staff.contains("1440 min maintenance"), "staff tooltips carry minutes");
        List<StatusView.DayBar> hidden = List.of(new StatusView.DayBar(20_000L * ms, 100.0, 0, 0, -1));
        ok(!StatusView.strip(hidden, 100.0).contains("incident"), "incident counts hidden when the widget is off");
        ok(StatusView.strip(bars, null).contains("no data yet"), "no overall value yet");
    }

    private static Incidents.Incident incident(String id, long created, long resolved) {
        return new Incidents.Incident(id, "", false, "t", "x", resolved > 0 ? Incidents.Status.RESOLVED : Incidents.Status.INVESTIGATING,
                Incidents.Impact.MINOR, created, created, resolved, "alice");
    }
}
