package dash.security;

import dash.web.adp.AdpUi;
import dash.web.adp.PlayersView;
import dash.web.adp.ProfileView;

import java.util.List;
import java.util.TimeZone;

/** Pure logic of the players list and the player profile (no server needed). */
public final class AdpViewsTest {
    private AdpViewsTest() {
    }

    private static void check(boolean ok, String what) {
        if (!ok) {
            throw new AssertionError("AdpViewsTest: " + what);
        }
    }

    private static PlayersView.Offline off(String name, long first, long last, long play, boolean banned, boolean wl) {
        return new PlayersView.Offline(name, "uuid-" + name, first, last, play, 1, "", null, banned, wl);
    }

    public static void run() {
        long day = 86_400_000L;
        long now = 100 * day;
        List<PlayersView.Offline> all = List.of(
                off("Alpha", 10 * day, 99 * day, 5, false, true),
                off("bravo", 20 * day, 50 * day, 900, true, false),
                off("Charlie", 30 * day, 95 * day, 100, false, false));
        check(PlayersView.select(all, new PlayersView.Query(true, "", "all", "seen", 1), now).get(0).name().equals("Alpha"), "seen sort");
        check(PlayersView.select(all, new PlayersView.Query(true, "", "all", "playtime", 1), now).get(0).name().equals("bravo"), "playtime sort");
        check(PlayersView.select(all, new PlayersView.Query(true, "", "all", "name", 1), now).get(1).name().equals("bravo"), "name sort ignores case");
        check(PlayersView.select(all, new PlayersView.Query(true, "", "all", "joined", 1), now).get(0).name().equals("Charlie"), "joined sort");
        check(PlayersView.select(all, new PlayersView.Query(true, "", "week", "seen", 1), now).size() == 2, "week filter");
        check(PlayersView.select(all, new PlayersView.Query(true, "", "banned", "seen", 1), now).size() == 1, "banned filter");
        check(PlayersView.select(all, new PlayersView.Query(true, "", "whitelisted", "seen", 1), now).get(0).name().equals("Alpha"), "whitelisted filter");
        check(PlayersView.select(all, new PlayersView.Query(true, " ARL ", "all", "seen", 1), now).size() == 1, "search is trimmed and case-insensitive");
        check(PlayersView.select(all, new PlayersView.Query(true, "uuid-bra", "all", "seen", 1), now).size() == 1, "search matches the uuid");
        PlayersView.Query bad = new PlayersView.Query(true, null, "evil", "evil", -4);
        check(bad.filter().equals("all") && bad.sort().equals("seen") && bad.page() == 1 && bad.text().isEmpty(), "query normalises junk");
        check(PlayersView.pingClass(10).equals("good") && PlayersView.pingClass(100).equals("ok") && PlayersView.pingClass(400).equals("bad"), "ping classes");
        check(PlayersView.dimension("world_nether").equals("nether") && PlayersView.dimension("world_the_end").equals("end")
                && PlayersView.dimension("world").equals("overworld"), "dimensions");

        TimeZone utc = TimeZone.getTimeZone("UTC");
        long now2 = 100 * day + 12 * 3_600_000L;
        long[] m = ProfileView.dailyMinutes(List.of(
                new ProfileView.Session(now2 - 30 * 60_000L, 0, ""),
                new ProfileView.Session(100 * day - 10 * 60_000L, 100 * day + 20 * 60_000L, ""),
                new ProfileView.Session(now2 - 40 * day, now2 - 40 * day + 60_000L, "")), now2, utc);
        long total = 0;
        for (long v : m) {
            total += v;
        }
        check(m[m.length - 1] == 50 && m[m.length - 2] == 10, "open session counts until now, crossing session splits at midnight");
        check(total == 60, "sessions older than the window are ignored (total " + total + ")");
        playtime();
    }

    /** Durations as the owner sees them: new player, minutes, hours, days, years, and the values that must never show up. */
    private static void playtime() {
        long min = 60_000L;
        long h = 60 * min;
        long d = 24 * h;
        check(AdpUi.span(0).equals("<1 min") && AdpUi.span(20_000).equals("<1 min"), "a new player has under a minute");
        check(AdpUi.span(-5 * h).equals("<1 min"), "a negative value never shows");
        check(AdpUi.span(5 * min).equals("5 min") && AdpUi.span(59 * min + 59_000).equals("59 min"), "minutes");
        check(AdpUi.span(h).equals("1 h") && AdpUi.span(h + 5 * min).equals("1 h 5 min") && AdpUi.span(3 * h).equals("3 h"), "hours drop empty parts and do not pad: " + AdpUi.span(h + 5 * min));
        check(AdpUi.span(23 * h + 59 * min).equals("23 h 59 min") && AdpUi.span(d).equals("1 d"), "day boundary");
        check(AdpUi.span(40 * d).equals("40 d") && AdpUi.span(40 * d + 3 * h + 20 * min).equals("40 d 3 h"), "days show hours, not minutes: " + AdpUi.span(40 * d + 3 * h));
        check(AdpUi.span(365 * d).equals("1 y") && AdpUi.span(2 * 365 * d + 35 * d).equals("2 y 35 d"), "years");
        check(AdpUi.dur(h + 5 * min).contains("data-ms=\"" + (h + 5 * min) + "\"") && AdpUi.dur(h + 5 * min).contains(">1 h 5 min<"), "duration element carries value and English text");
        check(AdpUi.tileDur("schedule", 3 * h, "Total playtime", "primary").contains("class=\"adp-dur\" data-ms=\"" + 3 * h + "\""), "tile duration");

        // sessions: a running one counts up to now, one that a crash left open has no length, a clock jump gives zero
        ProfileView.Session running = new ProfileView.Session(1_000_000, 0, "");
        check(running.length(1_000_000 + 6 * h, true) == 6 * h, "live session counts to now");
        check(running.length(1_000_000 + 6 * h, false) == 0 && running.endedUnexpectedly(false) && !running.endedUnexpectedly(true), "an open session that is not live ended unexpectedly");
        check(new ProfileView.Session(5000, 1000, "").length(9000, false) == 0, "leave before join (clock jump) is zero, never negative");
        check(new ProfileView.Session(1000, 61_000, "").length(0, false) == 60_000, "a closed session is leave minus join");
        TimeZone utc = TimeZone.getTimeZone("UTC");
        long now = 100 * d + 12 * h;
        long[] days = ProfileView.dailyMinutes(List.of(new ProfileView.Session(now - 30 * min, 0, ""), new ProfileView.Session(now - 3 * d, 0, "")), now, utc, true);
        long sum = 0;
        for (long v : days) {
            sum += v;
        }
        check(sum == 30, "a left-over open session does not count as running for days: " + sum);
        long[] offline = ProfileView.dailyMinutes(List.of(new ProfileView.Session(now - 30 * min, 0, "")), now, utc, false);
        check(offline[offline.length - 1] == 0, "nobody online: no session is running");
        List<ProfileView.Session> dup = List.of(new ProfileView.Session(now - 600 * min, now - 200 * min, ""), new ProfileView.Session(now - 600 * min, now - 600 * min + 1, ""),
                new ProfileView.Session(now - 400 * min, now - 100 * min, ""));
        check(ProfileView.provenMillis(dup, now, false) == 500 * min, "overlapping sessions count once: " + ProfileView.provenMillis(dup, now, false) / min);
        long chart = 0;
        for (long v : ProfileView.dailyMinutes(dup, now, utc, false)) {
            chart += v;
        }
        check(chart == 500, "the chart and the total come from the same merged sessions: " + chart);
    }
}
