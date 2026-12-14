package dash.security;

import dash.feature.FeatureHost;
import dash.feature.FeatureModule;
import dash.feature.FeatureRegistry;
import dash.feature.FeatureResponse;
import dash.restart.Countdown;
import dash.restart.RestartConsole;
import dash.restart.RestartEngine;
import dash.restart.RestartModule;
import dash.restart.RestartPlatform;
import dash.restart.RestartSchedule;

import java.nio.file.Files;
import java.nio.file.Path;
import java.time.DayOfWeek;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;

/** Tests of the restart module: schedule computation (time zones, daylight saving), countdown marks, the state machine with a fake clock, the page. */
final class RestartTest {
    private static final String S = "RestartTest";
    private static final ZoneId BERLIN = ZoneId.of("Europe/Berlin");

    private RestartTest() {
    }

    static void run() throws Exception {
        schedules();
        daylightSaving();
        countdownMarks();
        scheduledRestart();
        quietWait();
        guardrailsAndManual();
        persistenceAndEdges();
        console();
        module();
        System.out.println("RestartTest: all checks passed");
    }

    private static void check(boolean c, String m) {
        OpsTestKit.check(S, c, m);
    }

    private static Instant utc(String text) {
        return Instant.parse(text);
    }

    // ------------------------------------------------------------------ schedule computation

    private static RestartSchedule.Entry daily(String times, String days) {
        return new RestartSchedule.Entry("abc123", RestartSchedule.Kind.DAILY, RestartSchedule.parseTimes(times), RestartSchedule.parseDays(days), null, true, "");
    }

    private static void schedules() {
        check(RestartSchedule.parseTimes("16:30, 4:00;04:00").equals(List.of(LocalTime.of(4, 0), LocalTime.of(16, 30))), "times sorted and unique, 4:00 accepted");
        for (String bad : new String[] {"", "25:00", "04:60", "abc", "4", "04:00pm", "-1:00", "04:00:00"}) {
            boolean refused = false;
            try {
                RestartSchedule.parseTimes(bad);
            } catch (IllegalArgumentException ex) {
                refused = true;
            }
            check(refused, "bad time refused: '" + bad + "'");
        }
        check(RestartSchedule.parseDays("").isEmpty() && RestartSchedule.parseDays("all").isEmpty() && RestartSchedule.parseDays("mon,tue,wed,thu,fri,sat,sun").isEmpty(), "every day = empty set");
        check(RestartSchedule.parseDays("weekdays").equals(Set.of(DayOfWeek.MONDAY, DayOfWeek.TUESDAY, DayOfWeek.WEDNESDAY, DayOfWeek.THURSDAY, DayOfWeek.FRIDAY)), "weekdays");
        check(RestartSchedule.parseDays("Sat, sunday").equals(Set.of(DayOfWeek.SATURDAY, DayOfWeek.SUNDAY)), "weekend names");
        boolean refused = false;
        try {
            RestartSchedule.parseDays("someday");
        } catch (IllegalArgumentException ex) {
            refused = true;
        }
        check(refused, "unknown weekday refused");
        // daily in UTC
        RestartSchedule.Entry d = daily("04:00,16:00", "");
        check(RestartSchedule.next(d, ZoneId.of("UTC"), utc("2026-01-10T03:00:00Z")).get().equals(utc("2026-01-10T04:00:00Z")), "next is today 04:00");
        check(RestartSchedule.next(d, ZoneId.of("UTC"), utc("2026-01-10T04:00:00Z")).get().equals(utc("2026-01-10T16:00:00Z")), "strictly after: 04:00 sharp gives 16:00");
        check(RestartSchedule.next(d, ZoneId.of("UTC"), utc("2026-01-10T16:00:01Z")).get().equals(utc("2026-01-11T04:00:00Z")), "after the last time: tomorrow");
        // weekdays only: 2026-01-09 is a Friday
        RestartSchedule.Entry wd = daily("04:00", "weekdays");
        check(RestartSchedule.next(wd, ZoneId.of("UTC"), utc("2026-01-09T05:00:00Z")).get().equals(utc("2026-01-12T04:00:00Z")), "Friday after 04:00 -> Monday");
        RestartSchedule.Entry sat = daily("04:00", "sat");
        check(RestartSchedule.next(sat, ZoneId.of("UTC"), utc("2026-01-01T00:00:00Z")).get().equals(utc("2026-01-03T04:00:00Z")), "a single weekday");
        // zones
        check(RestartSchedule.next(d, ZoneId.of("America/New_York"), utc("2026-01-10T03:00:00Z")).get().equals(utc("2026-01-10T09:00:00Z")), "04:00 in New York is 09:00Z in winter");
        check(RestartSchedule.next(daily("04:00", ""), ZoneId.of("Asia/Kolkata"), utc("2026-01-10T00:00:00Z")).get().equals(utc("2026-01-09T22:30:00Z")) == false
                && RestartSchedule.next(daily("04:00", ""), ZoneId.of("Asia/Kolkata"), utc("2026-01-10T00:00:00Z")).get().equals(utc("2026-01-10T22:30:00Z")), "a half hour zone");
        // across the date line and the day of the week follows the local date
        check(RestartSchedule.next(daily("01:00", "mon"), ZoneId.of("Pacific/Auckland"), utc("2026-01-10T00:00:00Z")).get().equals(utc("2026-01-11T12:00:00Z")), "weekday is the local weekday (Monday 01:00 NZDT)");
        // one-off
        RestartSchedule.Entry once = new RestartSchedule.Entry("once01", RestartSchedule.Kind.ONCE, null, null, LocalDateTime.of(2026, 3, 1, 5, 0), true, "x");
        check(RestartSchedule.next(once, BERLIN, utc("2026-01-01T00:00:00Z")).get().equals(utc("2026-03-01T04:00:00Z")), "one-off in local time");
        check(RestartSchedule.next(once, BERLIN, utc("2026-03-01T04:00:00Z")).isEmpty(), "a one-off in the past gives nothing");
        check(RestartSchedule.next(once.withEnabled(false), BERLIN, utc("2026-01-01T00:00:00Z")).isEmpty(), "disabled gives nothing");
        // several schedules
        RestartSchedule.Entry other = new RestartSchedule.Entry("other1", RestartSchedule.Kind.DAILY, List.of(LocalTime.of(3, 0)), Set.of(), null, true, "");
        RestartSchedule.Next best = RestartSchedule.next(List.of(d, other, once), ZoneId.of("UTC"), utc("2026-01-10T02:00:00Z")).get();
        check(best.when().equals(utc("2026-01-10T03:00:00Z")) && best.entry().id().equals("other1"), "earliest over all schedules");
        check(RestartSchedule.next(List.of(), ZoneId.of("UTC"), utc("2026-01-10T02:00:00Z")).isEmpty(), "no schedules, no next");
        // lines
        for (RestartSchedule.Entry e : List.of(d, wd, once)) {
            RestartSchedule.Entry back = RestartSchedule.fromLine(RestartSchedule.toLine(e));
            check(back != null && back.equals(e), "line round trip: " + RestartSchedule.describe(e));
        }
        check(RestartSchedule.fromLine("garbage") == null && RestartSchedule.fromLine("a|B|c|d|e|f|g") == null && RestartSchedule.fromLine(null) == null
                && RestartSchedule.fromLine("abc123|DAILY|99:00||||x") == null, "damaged lines are dropped");
        check(RestartSchedule.zone("Nowhere/Land", ZoneId.of("UTC")).equals(ZoneId.of("UTC")) && !RestartSchedule.validZone("Nowhere/Land") && RestartSchedule.validZone("Europe/Berlin")
                && RestartSchedule.validZone(""), "zone helpers");
        check(RestartSchedule.describe(daily("04:00", "mon,fri")).equals("Mon, Fri at 04:00"), "describe: " + RestartSchedule.describe(daily("04:00", "mon,fri")));
    }

    private static void daylightSaving() {
        RestartSchedule.Entry d = daily("02:30", "");
        // spring forward in Berlin 2026-03-29: 02:00 -> 03:00, so 02:30 does not exist and moves to 03:30 CEST (01:30Z)
        Instant spring = RestartSchedule.next(d, BERLIN, utc("2026-03-28T12:00:00Z")).get();
        check(spring.equals(utc("2026-03-29T01:30:00Z")), "02:30 in the gap moves forward to 03:30 CEST: " + spring);
        check(RestartSchedule.next(d, BERLIN, spring).get().equals(utc("2026-03-30T00:30:00Z")), "the day after is 02:30 CEST again");
        // the day before is normal CET
        check(RestartSchedule.next(d, BERLIN, utc("2026-03-27T12:00:00Z")).get().equals(utc("2026-03-28T01:30:00Z")), "winter 02:30 CET");
        // fall back 2026-10-25: 02:30 happens twice; it fires once, at the first one (00:30Z), and the next is the next day (01:30Z)
        Instant first = RestartSchedule.next(d, BERLIN, utc("2026-10-24T12:00:00Z")).get();
        check(first.equals(utc("2026-10-25T00:30:00Z")), "fall back: first 02:30 only: " + first);
        Instant second = RestartSchedule.next(d, BERLIN, first).get();
        check(second.equals(utc("2026-10-26T01:30:00Z")), "no second run in the repeated hour: " + second);
        // a time outside the changed hour is simply local
        check(RestartSchedule.next(daily("04:00", ""), BERLIN, utc("2026-10-24T12:00:00Z")).get().equals(utc("2026-10-25T03:00:00Z")), "04:00 on the fall-back day is CET (03:00Z)");
        check(RestartSchedule.next(daily("04:00", ""), BERLIN, utc("2026-03-28T12:00:00Z")).get().equals(utc("2026-03-29T02:00:00Z")), "04:00 on the spring day is CEST (02:00Z)");
        // New York, spring forward 2026-03-08: 02:30 -> 03:30 EDT (07:30Z)
        check(RestartSchedule.next(d, ZoneId.of("America/New_York"), utc("2026-03-07T12:00:00Z")).get().equals(utc("2026-03-08T07:30:00Z")), "New York gap");
        // Sydney, fall back 2026-04-05 03:00 -> 02:00: 02:30 twice, first (AEDT +11) = 15:30Z on the 4th
        check(RestartSchedule.next(d, ZoneId.of("Australia/Sydney"), utc("2026-04-04T00:00:00Z")).get().equals(utc("2026-04-04T15:30:00Z")), "Sydney first 02:30");
        check(RestartSchedule.next(d, ZoneId.of("Australia/Sydney"), utc("2026-04-04T15:30:00Z")).get().equals(utc("2026-04-05T16:30:00Z")), "Sydney: next day, no repeat");
        // a one-off inside the gap
        RestartSchedule.Entry once = new RestartSchedule.Entry("onceg1", RestartSchedule.Kind.ONCE, null, null, LocalDateTime.of(2026, 3, 29, 2, 15), true, "");
        check(RestartSchedule.next(once, BERLIN, utc("2026-03-01T00:00:00Z")).get().equals(utc("2026-03-29T01:15:00Z")), "one-off in the gap: 03:15 CEST");
        // many days walk through the whole year without a skipped or double day
        Instant at = utc("2026-01-01T00:00:00Z");
        int days = 0;
        Instant previous = null;
        while (at.isBefore(utc("2027-01-01T00:00:00Z"))) {
            Instant next = RestartSchedule.next(daily("03:00", ""), BERLIN, at).get();
            check(previous == null || java.time.Duration.between(previous, next).toHours() >= 23 && java.time.Duration.between(previous, next).toHours() <= 25, "one run per day, 23 to 25 hours apart: " + previous + " -> " + next);
            previous = next;
            at = next;
            days++;
        }
        check(days >= 364 && days <= 366, "a year of daily runs: " + days);
    }

    // ------------------------------------------------------------------ countdown marks

    private static void countdownMarks() {
        check(Countdown.parseMarks("10m,5m,1m,30s,10s,5s").equals(List.of(600, 300, 60, 30, 10, 5)), "default marks");
        check(Countdown.parseMarks("5s 30s, 1h 90").equals(List.of(3600, 90, 30, 5)), "other separators, hours, plain seconds");
        check(Countdown.parseMarks("1m,60s,1m").equals(List.of(60)), "duplicates folded");
        check(Countdown.parseMarks("").isEmpty(), "no marks is allowed (restart without warning)");
        for (String bad : new String[] {"abc", "0s", "25h", "1.5m", "-5s", "10x", "1000000s", "5m,xx"}) {
            boolean refused = false;
            try {
                Countdown.parseMarks(bad);
            } catch (IllegalArgumentException ex) {
                refused = true;
            }
            check(refused, "bad marks refused: " + bad);
        }
        StringBuilder many = new StringBuilder();
        for (int i = 1; i <= 13; i++) {
            many.append(i).append("m,");
        }
        boolean refused = false;
        try {
            Countdown.parseMarks(many.toString());
        } catch (IllegalArgumentException ex) {
            refused = true;
        }
        check(refused, "more than twelve marks refused");
        check(Countdown.formatMarks(List.of(3600, 600, 90, 30)).equals("1h,10m,90s,30s"), "format marks: " + Countdown.formatMarks(List.of(3600, 600, 90, 30)));
        check(Countdown.words(300).equals("5 minutes") && Countdown.words(60).equals("1 minute") && Countdown.words(30).equals("30 seconds")
                && Countdown.words(1).equals("1 second") && Countdown.words(125).equals("3 minutes") && Countdown.words(120).equals("2 minutes"), "words");
        check(Countdown.leadSeconds(List.of(600, 30)) == 600 && Countdown.leadSeconds(List.of()) == 0, "lead time");

        // a whole countdown with a fake clock, polled every second
        List<Integer> marks = Countdown.parseMarks("10m,5m,1m,30s,10s,5s");
        Countdown c = new Countdown(600_000, marks, 60);
        List<String> seen = new ArrayList<>();
        for (long t = 0; t <= 600_000; t += 1000) {
            int at = (int) (t / 1000);
            c.poll(t).ifPresent(a -> seen.add(at + ":" + a.mark() + ":" + a.displaySeconds() + ":" + a.title()));
        }
        check(seen.equals(List.of("0:600:600:false", "300:300:300:false", "540:60:60:true", "570:30:30:true", "590:10:10:true", "595:5:5:true")), "warnings at the marks: " + seen);
        check(c.finished(600_000) && !c.finished(599_999) && c.remainingSeconds(599_001) == 1 && c.remainingSeconds(700_000) == 0, "finished and remaining");
        // a slow tick: 10 seconds late for several marks -> one message, the smallest mark reached
        Countdown slow = new Countdown(600_000, marks, 60);
        slow.poll(0);
        Optional<Countdown.Announcement> jump = slow.poll(591_000);
        check(jump.isPresent() && jump.get().mark() == 10 && slow.poll(591_500).isEmpty(), "skipped marks are not repeated: " + jump);
        check(slow.poll(595_000).get().mark() == 5, "then the next mark");
        // a countdown that starts with less time than the biggest marks: one message with the real time
        Countdown late = new Countdown(240_000, marks, 60);
        Countdown.Announcement first = late.poll(0).get();
        check(first.mark() == 300 && first.remainingSeconds() == 240 && first.displaySeconds() == 240 && late.poll(1000).isEmpty(), "late start says the real remaining time: " + first);
        check(late.poll(180_000).get().mark() == 60, "continues with the next mark");
        // jitter: a tick one second late still says the mark
        Countdown jitter = new Countdown(100_000, List.of(60), 60);
        Countdown.Announcement j = jitter.poll(41_000).get();
        check(j.remainingSeconds() == 59 && j.displaySeconds() == 60, "one second late still reads 60: " + j);
        Countdown none = new Countdown(5000, List.of(), 60);
        check(none.poll(0).isEmpty() && none.poll(4000).isEmpty(), "no marks, no warnings");
        Countdown zero = new Countdown(1000, List.of(5), 60);
        check(zero.poll(2000).isEmpty(), "nothing is announced after the end");
    }

    // ------------------------------------------------------------------ fakes

    static final class FakePlatform implements RestartPlatform {
        volatile int players;
        final List<String> chats = new ArrayList<>();
        final List<String> titles = new ArrayList<>();
        final AtomicInteger restarts = new AtomicInteger();
        final List<String> actors = new ArrayList<>();
        volatile boolean accept = true;
        volatile Optional<QuietWindow> window = Optional.empty();

        @Override
        public int onlinePlayers() {
            return players;
        }

        @Override
        public void announce(String chat, String title, String subtitle) {
            chats.add(chat);
            titles.add(title == null || title.isBlank() ? "" : title + "/" + subtitle);
        }

        @Override
        public boolean restart(String actor) {
            restarts.incrementAndGet();
            actors.add(actor);
            return accept;
        }

        @Override
        public Optional<QuietWindow> suggestedWindow() {
            return window;
        }
    }

    private static final class Rig {
        final OpsTestKit.Host host = new OpsTestKit.Host();
        final FakePlatform platform = new FakePlatform();
        final AtomicLong clock = new AtomicLong();
        RestartEngine engine;

        Rig(String startUtc) {
            clock.set(Instant.parse(startUtc).toEpochMilli());
            host.config.put(RestartEngine.KEY_ZONE, "UTC");
            engine = new RestartEngine(host.host, platform, clock::get, host.host.moduleDataDir("restart-schedule"));
        }

        RestartEngine again() {
            engine = new RestartEngine(host.host, platform, clock::get, host.host.moduleDataDir("restart-schedule"));
            return engine;
        }

        void advanceTo(String utc) {
            clock.set(Instant.parse(utc).toEpochMilli());
        }

        /** Ticks every second from now until {@code utc}. */
        void tickUntil(String utc) {
            long end = Instant.parse(utc).toEpochMilli();
            while (clock.get() < end) {
                engine.tick();
                clock.addAndGet(1000);
            }
            clock.set(end);
            engine.tick();
        }

        boolean notes(String prefix) {
            return host.notes.stream().anyMatch(n -> n.startsWith(prefix));
        }

        boolean audit(String prefix) {
            return host.audited(prefix);
        }

        void close() {
            host.close();
        }
    }

    // ------------------------------------------------------------------ scheduled restart

    private static void scheduledRestart() {
        Rig rig = new Rig("2026-01-10T03:00:00Z");
        try {
            check(rig.engine.addDaily("04:00", "", "", "root").ok(), "schedule added");
            rig.tickUntil("2026-01-10T03:49:59Z");
            check(rig.engine.status().phase() == RestartEngine.Phase.IDLE && rig.platform.chats.isEmpty(), "disabled: nothing happens");
            rig.host.config.put(RestartEngine.KEY_ENABLED, true);
            RestartEngine.Status s = rig.engine.status();
            check(s.enabled() && s.nextMillis() == Instant.parse("2026-01-10T04:00:00Z").toEpochMilli() && s.phase() == RestartEngine.Phase.IDLE, "status shows the next restart");
            rig.tickUntil("2026-01-10T03:49:59Z");
            check(rig.engine.status().phase() == RestartEngine.Phase.IDLE, "one second before the first warning");
            rig.tickUntil("2026-01-10T03:50:00Z");
            check(rig.engine.status().phase() == RestartEngine.Phase.COUNTDOWN && rig.platform.chats.size() == 1 && rig.platform.chats.get(0).contains("10 minutes"), "countdown starts with the 10 minute warning: " + rig.platform.chats);
            check(rig.host.audited("RESTART_COUNTDOWN_STARTED") && !rig.host.notes.isEmpty(), "countdown audited and staff told");
            rig.tickUntil("2026-01-10T03:59:59Z");
            check(rig.platform.chats.size() == 6 && rig.platform.chats.get(1).contains("5 minutes") && rig.platform.chats.get(2).contains("1 minute")
                    && rig.platform.chats.get(3).contains("30 seconds") && rig.platform.chats.get(4).contains("10 seconds") && rig.platform.chats.get(5).contains("5 seconds"),
                    "one warning per mark: " + rig.platform.chats);
            check(rig.platform.titles.get(0).isEmpty() && rig.platform.titles.get(1).isEmpty() && !rig.platform.titles.get(2).isEmpty() && !rig.platform.titles.get(3).isEmpty() && rig.platform.titles.get(5).contains("in 5 seconds"),
                    "titles only at 60 seconds and below: " + rig.platform.titles);
            check(rig.platform.restarts.get() == 0, "not restarted before the time");
            rig.tickUntil("2026-01-10T04:00:00Z");
            check(rig.platform.restarts.get() == 1 && rig.platform.actors.get(0).equals("restart-scheduler") && rig.host.audited("RESTART_EXECUTED"), "restart at 04:00 exactly once");
            check(rig.platform.chats.get(rig.platform.chats.size() - 1).contains("restarts now"), "last message: restarts now");
            check(rig.engine.status().phase() == RestartEngine.Phase.IDLE, "idle after the restart call");
            check(Files.exists(rig.host.host.moduleDataDir("restart-schedule").resolve("restart-pending.properties")), "marker written for the next start");
            rig.tickUntil("2026-01-10T04:30:00Z");
            check(rig.platform.restarts.get() == 1 && rig.platform.chats.size() == 7, "not triggered a second time");
            check(rig.engine.status().nextMillis() == Instant.parse("2026-01-11T04:00:00Z").toEpochMilli(), "next is tomorrow");
            // the server is back: a new engine instance (new process) reports it and removes the marker
            rig.advanceTo("2026-01-10T04:01:00Z");
            RestartEngine back = rig.again();
            rig.host.audit.clear();
            back.afterStart();
            check(rig.host.audited("RESTART_COMPLETED") && !Files.exists(rig.host.host.moduleDataDir("restart-schedule").resolve("restart-pending.properties")), "completion reported once");
            rig.host.audit.clear();
            back.afterStart();
            check(!rig.host.audited("RESTART_COMPLETED"), "and not twice");
            // after the restart the same occurrence is not run again even if the new process starts within the grace period
            rig.advanceTo("2026-01-10T04:00:20Z");
            back.tick();
            check(rig.platform.restarts.get() == 1 && back.status().phase() == RestartEngine.Phase.IDLE, "handled occurrence survives the restart");

            // skipping the next restart
            check(back.skipNext("root").ok() && back.status().nextSkipped(), "skip next");
            check(!back.skipNext("root").ok(), "skipping twice is refused");
            rig.advanceTo("2026-01-11T03:40:00Z");
            rig.tickUntil("2026-01-11T04:05:00Z");
            check(rig.platform.restarts.get() == 1 && back.status().phase() == RestartEngine.Phase.IDLE, "the skipped restart does not run");
            rig.tickUntil("2026-01-12T03:50:00Z");
            check(back.status().phase() == RestartEngine.Phase.COUNTDOWN, "the one after it runs");
            // cancel in the middle
            rig.platform.chats.clear();
            rig.tickUntil("2026-01-12T03:56:00Z");
            RestartEngine.Result cancelled = back.cancel("alice");
            check(cancelled.ok() && back.status().phase() == RestartEngine.Phase.IDLE && rig.platform.chats.get(rig.platform.chats.size() - 1).contains("cancelled")
                    && rig.host.audited("RESTART_COUNTDOWN_CANCELLED"), "cancel stops the countdown and tells the players");
            rig.tickUntil("2026-01-12T04:10:00Z");
            check(rig.platform.restarts.get() == 1, "a cancelled restart does not come back");
            check(!back.cancel("alice").ok(), "nothing to cancel");
            // skip, then un-skip
            check(back.skipNext("root").ok() && back.status().nextSkipped(), "skip again");
            check(back.unskip("root").ok() && !back.status().nextSkipped() && !back.unskip("root").ok(), "unskip toggles");
        } finally {
            rig.close();
        }

        // skipping a countdown that is already running
        Rig r2 = new Rig("2026-01-10T03:00:00Z");
        try {
            r2.engine.addDaily("04:00", "", "", "root");
            r2.host.config.put(RestartEngine.KEY_ENABLED, true);
            r2.tickUntil("2026-01-10T03:55:00Z");
            check(r2.engine.status().phase() == RestartEngine.Phase.COUNTDOWN, "running");
            check(r2.engine.skipNext("root").ok() && r2.engine.status().phase() == RestartEngine.Phase.IDLE, "skip cancels a running scheduled countdown");
            r2.tickUntil("2026-01-10T04:30:00Z");
            check(r2.platform.restarts.get() == 0, "and it does not restart");
        } finally {
            r2.close();
        }

        // late start of the countdown: enabled 30 seconds before the time
        Rig r3 = new Rig("2026-01-10T03:00:00Z");
        try {
            r3.engine.addDaily("04:00", "", "", "root");
            r3.advanceTo("2026-01-10T03:59:30Z");
            r3.host.config.put(RestartEngine.KEY_ENABLED, true);
            r3.engine.tick();
            check(r3.engine.status().phase() == RestartEngine.Phase.COUNTDOWN && r3.platform.chats.size() == 1 && r3.platform.chats.get(0).contains("30 seconds"), "late: one message with the real time: " + r3.platform.chats);
        } finally {
            r3.close();
        }

        // a missed occurrence (the engine was not running at 04:00) is not run late
        Rig r4 = new Rig("2026-01-10T03:00:00Z");
        try {
            r4.engine.addDaily("04:00", "", "", "root");
            r4.host.config.put(RestartEngine.KEY_ENABLED, true);
            r4.advanceTo("2026-01-10T04:03:00Z");
            r4.engine.tick();
            check(r4.engine.status().phase() == RestartEngine.Phase.IDLE && r4.platform.restarts.get() == 0, "missed by three minutes: not run");
        } finally {
            r4.close();
        }

        // a one-off schedule is used up when it starts
        Rig r5 = new Rig("2026-01-10T03:00:00Z");
        try {
            check(r5.engine.addOnce("2026-01-10 04:00", "maintenance", "root").ok(), "one-off added");
            check(!r5.engine.addOnce("2025-01-10 04:00", "", "root").ok() && !r5.engine.addOnce("tomorrow", "", "root").ok(), "past or malformed one-off refused");
            r5.host.config.put(RestartEngine.KEY_ENABLED, true);
            r5.tickUntil("2026-01-10T04:00:00Z");
            check(r5.platform.restarts.get() == 1 && !r5.engine.schedules().get(0).enabled(), "one-off ran and is switched off");
            r5.tickUntil("2026-01-11T04:30:00Z");
            check(r5.platform.restarts.get() == 1, "never again");
        } finally {
            r5.close();
        }

        // a restart that the platform refuses
        Rig r6 = new Rig("2026-01-10T03:00:00Z");
        try {
            r6.platform.accept = false;
            r6.engine.addDaily("04:00", "", "", "root");
            r6.host.config.put(RestartEngine.KEY_ENABLED, true);
            r6.tickUntil("2026-01-10T04:00:00Z");
            check(r6.host.audited("RESTART_FAILED") && r6.notes("Restart failed") && !Files.exists(r6.host.host.moduleDataDir("restart-schedule").resolve("restart-pending.properties")), "a refused restart is reported and leaves no marker");
        } finally {
            r6.close();
        }
    }

    // ------------------------------------------------------------------ quiet window

    private static void quietWait() {
        Rig rig = new Rig("2026-01-10T03:00:00Z");
        try {
            rig.engine.addDaily("04:00", "", "", "root");
            rig.host.config.put(RestartEngine.KEY_ENABLED, true);
            rig.host.config.put(RestartEngine.KEY_QUIET, true);
            rig.host.config.put(RestartEngine.KEY_QUIET_PLAYERS, 2L);
            rig.host.config.put(RestartEngine.KEY_QUIET_WAIT, 30L);
            rig.platform.players = 5;
            rig.tickUntil("2026-01-10T03:50:00Z");
            check(rig.engine.status().phase() == RestartEngine.Phase.WAITING_QUIET && rig.platform.chats.isEmpty() && rig.host.audited("RESTART_POSTPONED"), "five players, limit two: waiting, players are not warned yet");
            rig.tickUntil("2026-01-10T04:19:59Z");
            check(rig.engine.status().phase() == RestartEngine.Phase.WAITING_QUIET && rig.platform.restarts.get() == 0, "still waiting after the scheduled time");
            rig.platform.players = 2;
            rig.advanceTo("2026-01-10T04:20:00Z");
            rig.engine.tick();
            check(rig.engine.status().phase() == RestartEngine.Phase.COUNTDOWN && rig.host.audited("RESTART_QUIET") && !rig.engine.status().forced(), "two players: quiet, the full countdown starts");
            check(rig.platform.chats.size() == 1 && rig.platform.chats.get(0).contains("10 minutes"), "countdown begins with 10 minutes: " + rig.platform.chats);
            rig.tickUntil("2026-01-10T04:29:59Z");
            check(rig.platform.restarts.get() == 0, "not yet");
            rig.tickUntil("2026-01-10T04:30:00Z");
            check(rig.platform.restarts.get() == 1, "restart ten minutes after the quiet moment");
        } finally {
            rig.close();
        }

        // never quiet: forced after the longest wait
        Rig forced = new Rig("2026-01-10T03:00:00Z");
        try {
            forced.engine.addDaily("04:00", "", "", "root");
            forced.host.config.put(RestartEngine.KEY_ENABLED, true);
            forced.host.config.put(RestartEngine.KEY_QUIET, true);
            forced.host.config.put(RestartEngine.KEY_QUIET_PLAYERS, 0L);
            forced.host.config.put(RestartEngine.KEY_QUIET_WAIT, 30L);
            forced.platform.players = 8;
            forced.tickUntil("2026-01-10T04:19:00Z");
            check(forced.engine.status().phase() == RestartEngine.Phase.WAITING_QUIET && !forced.host.audited("RESTART_FORCED"), "waiting up to the limit (30 minutes after the countdown should have begun)");
            forced.tickUntil("2026-01-10T04:20:00Z");
            check(forced.engine.status().phase() == RestartEngine.Phase.COUNTDOWN && forced.host.audited("RESTART_FORCED") && forced.engine.status().forced(), "forced after the longest wait, the players get the full warning");
            forced.tickUntil("2026-01-10T04:30:00Z");
            check(forced.platform.restarts.get() == 1, "and the restart follows");
        } finally {
            forced.close();
        }

        // quiet already at the start: no waiting
        Rig calm = new Rig("2026-01-10T03:00:00Z");
        try {
            calm.engine.addDaily("04:00", "", "", "root");
            calm.host.config.put(RestartEngine.KEY_ENABLED, true);
            calm.host.config.put(RestartEngine.KEY_QUIET, true);
            calm.platform.players = 0;
            calm.tickUntil("2026-01-10T03:50:00Z");
            check(calm.engine.status().phase() == RestartEngine.Phase.COUNTDOWN && !calm.host.audited("RESTART_POSTPONED"), "nobody online: straight to the countdown");
            // cancel while waiting
            Rig w = new Rig("2026-01-10T03:00:00Z");
            try {
                w.engine.addDaily("04:00", "", "", "root");
                w.host.config.put(RestartEngine.KEY_ENABLED, true);
                w.host.config.put(RestartEngine.KEY_QUIET, true);
                w.platform.players = 3;
                w.tickUntil("2026-01-10T03:55:00Z");
                check(w.engine.cancel("root").ok() && w.platform.chats.isEmpty(), "cancel while waiting says nothing to the players");
                w.tickUntil("2026-01-10T05:00:00Z");
                check(w.platform.restarts.get() == 0 && w.engine.status().phase() == RestartEngine.Phase.IDLE, "and nothing comes back");
            } finally {
                w.close();
            }
        } finally {
            calm.close();
        }
    }

    // ------------------------------------------------------------------ guardrails, manual restarts

    private static void guardrailsAndManual() {
        Rig rig = new Rig("2026-01-10T03:00:00Z");
        try {
            // scheduled restart blocked by a guardrail at the moment of the restart
            rig.engine.addDaily("04:00", "", "", "root");
            rig.host.config.put(RestartEngine.KEY_ENABLED, true);
            rig.host.guard = a -> FeatureHost.Guard.deny("Blocked by guardrail: 4 players are online; maximum is 0.");
            rig.tickUntil("2026-01-10T04:00:00Z");
            check(rig.platform.restarts.get() == 0 && rig.host.audited("RESTART_SKIPPED_GUARDRAIL") && rig.notes("Scheduled restart skipped"), "a guardrail stops the scheduled restart");
            check(rig.host.guardCalls.contains("restart|restart-scheduler|scheduled restart"), "guardrails asked for the action restart as the scheduler: " + rig.host.guardCalls);
            check(rig.platform.chats.get(rig.platform.chats.size() - 1).contains("cancelled") && rig.engine.status().phase() == RestartEngine.Phase.IDLE, "players are told it was cancelled");
            rig.tickUntil("2026-01-10T05:00:00Z");
            check(rig.platform.restarts.get() == 0, "no silent retry");

            // manual
            rig.host.guard = a -> FeatureHost.Guard.deny("Blocked by guardrail: an operator reason is required.");
            RestartEngine.Result denied = rig.engine.startNow("alice", 60, "");
            check(!denied.ok() && denied.message().contains("reason is required") && rig.engine.status().phase() == RestartEngine.Phase.IDLE && rig.host.audited("RESTART_REFUSED_GUARDRAIL"), "manual restart refused by the guardrails: " + denied);
            rig.host.guard = a -> FeatureHost.Guard.allow();
            rig.platform.chats.clear();
            RestartEngine.Result started = rig.engine.startNow("alice", 90, "testing the countdown");
            check(started.ok() && rig.engine.status().phase() == RestartEngine.Phase.COUNTDOWN && rig.engine.status().source() == RestartEngine.Source.MANUAL
                    && rig.engine.status().actor().equals("alice") && rig.host.guardCalls.contains("restart|alice|testing the countdown"), "manual countdown started with the reason: " + started);
            check(rig.platform.chats.size() == 1 && rig.platform.chats.get(0).contains("90 seconds"), "late start says 90 seconds: " + rig.platform.chats);
            check(!rig.engine.startNow("bob", 30, "x").ok(), "a second countdown is refused");
            rig.clock.addAndGet(60_000);
            rig.engine.tick();
            check(rig.platform.chats.get(rig.platform.chats.size() - 1).contains("30 seconds"), "30 second warning");
            rig.tickUntil("2026-01-10T05:01:30Z");
            check(rig.platform.restarts.get() == 1 && rig.platform.actors.get(0).equals("alice"), "the manual restart runs as the person who started it");
            check(rig.host.audit.stream().anyMatch(a -> a.startsWith("RESTART_EXECUTED|source=MANUAL") && a.endsWith("|alice")), "audited as manual");

            // immediate restart
            Rig now = new Rig("2026-01-10T03:00:00Z");
            try {
                RestartEngine.Result at = now.engine.startNow("console", 0, "console command");
                check(at.ok() && now.platform.restarts.get() == 1 && now.engine.status().phase() == RestartEngine.Phase.IDLE, "0 seconds restarts at once");
                // the guardrail "reason required" is not relevant for the scheduler, the actor of a manual restart is never the scheduler
                check(!now.host.guardCalls.isEmpty() && now.host.guardCalls.get(0).startsWith("restart|console|"), "guardrails asked for the console actor");
            } finally {
                now.close();
            }
            // settings clamp
            Rig clamp = new Rig("2026-01-10T03:00:00Z");
            try {
                clamp.host.config.put(RestartEngine.KEY_MARKS, "garbage!");
                clamp.host.config.put(RestartEngine.KEY_MESSAGE, "no placeholder");
                clamp.host.config.put(RestartEngine.KEY_QUIET_WAIT, 99999L);
                RestartEngine.Settings s = clamp.engine.settings();
                check(s.marks().equals(List.of(600, 300, 60, 30, 10, 5)) && s.message().contains("{time}") && s.quietMaxWaitMinutes() == 1440, "bad settings fall back to safe values");
                check(!s.enabled() && !s.quietEnabled(), "off by default");
            } finally {
                clamp.close();
            }
        } finally {
            rig.close();
        }
    }

    // ------------------------------------------------------------------ persistence, edge cases

    private static void persistenceAndEdges() throws Exception {
        Rig rig = new Rig("2026-01-10T03:00:00Z");
        try {
            rig.engine.addDaily("04:00,16:00", "mon,fri", "Backups first", "root");
            rig.engine.addOnce("2026-02-01 05:00", "Update", "root");
            RestartEngine e2 = rig.again();
            check(e2.schedules().size() == 2 && e2.schedules().get(0).label().equals("Backups first"), "schedules survive a restart");
            String id = e2.schedules().get(0).id();
            check(e2.setScheduleEnabled(id, false, "root").ok() && !rig.again().schedules().get(0).enabled(), "disabling is stored");
            check(!e2.setScheduleEnabled("nope", true, "root").ok() && !e2.removeSchedule("nope", "root").ok(), "unknown id");
            check(rig.again().removeSchedule(id, "root").ok() && rig.again().schedules().size() == 1, "remove");
            check(rig.again().clearSchedules("root").ok() && rig.again().schedules().isEmpty(), "clear");
            for (int i = 0; i < RestartSchedule.MAX_ENTRIES; i++) {
                check(rig.engine.addDaily("0" + (i % 9) + ":00", "", "", "root").ok(), "fill " + i);
            }
            RestartEngine full = rig.again();
            check(!full.addDaily("05:00", "", "", "root").ok() && !full.addOnce("2026-12-01 05:00", "", "root").ok(), "at most twenty schedules");
            check(rig.audit("RESTART_SCHEDULE_CHANGED"), "changes audited");
            // a damaged state file
            Files.writeString(rig.host.host.moduleDataDir("restart-schedule").resolve("state.properties"), "schedule.0=garbage\n\u0000\u0001 not properties \\u12\nskipped=abc\n");
            RestartEngine broken = rig.again();
            check(broken.schedules().isEmpty() && broken.status().nextMillis() == 0, "a damaged state file gives an empty schedule, no crash");
            // label cleaning
            Rig lab = new Rig("2026-01-10T03:00:00Z");
            try {
                lab.engine.addDaily("04:00", "", "a|b\u0000c\u00a7x" + "y".repeat(100), "root");
                String label = lab.engine.schedules().get(0).label();
                check(label.length() <= 40 && !label.contains("|") && !label.contains("\u0000") && !label.contains("\u00a7"), "labels are cleaned: " + label);
                check(RestartSchedule.fromLine(RestartSchedule.toLine(lab.engine.schedules().get(0))) != null, "a cleaned label survives the line format");
            } finally {
                lab.close();
            }
        } finally {
            rig.close();
        }
    }

    // ------------------------------------------------------------------ console

    private static void console() {
        Rig rig = new Rig("2026-01-10T03:00:00Z");
        try {
            check(RestartConsole.run(null, "x", new String[0]).get(0).contains("not running"), "no module");
            List<String> status = RestartConsole.run(rig.engine, "console", new String[0]);
            check(status.get(0).contains("OFF") && status.get(1).contains("No restart is planned"), "status when off: " + status);
            check(RestartConsole.run(rig.engine, "console", new String[] {"schedule", "daily", "04:00,16:00", "weekdays"}).get(0).contains("Schedule added"), "schedule daily");
            check(RestartConsole.run(rig.engine, "console", new String[] {"schedule", "daily", "99:00"}).get(0).contains("not a time"), "bad time message");
            check(RestartConsole.run(rig.engine, "console", new String[] {"schedule", "once", "2026-02-01", "05:00"}).get(0).contains("Schedule added"), "schedule once");
            check(RestartConsole.run(rig.engine, "console", new String[] {"schedule", "once", "x"}).get(0).startsWith("Usage"), "usage");
            check(RestartConsole.run(rig.engine, "console", new String[] {"schedule", "enable"}).get(0).contains("on") && rig.host.config.get(RestartEngine.KEY_ENABLED).equals(true), "enable");
            List<String> list = RestartConsole.run(rig.engine, "console", new String[] {"schedule"});
            check(list.stream().anyMatch(l -> l.contains("Next restart:")) && list.stream().anyMatch(l -> l.contains("Once, 2026-02-01 05:00")), "list shows next and schedules: " + list);
            String id = rig.engine.schedules().get(0).id();
            check(RestartConsole.run(rig.engine, "console", new String[] {"schedule", "skip"}).get(0).contains("skipped"), "skip");
            check(RestartConsole.run(rig.engine, "console", new String[] {"schedule", "remove", id}).get(0).contains("removed"), "remove by id");
            check(RestartConsole.run(rig.engine, "console", new String[] {"schedule", "clear"}).get(0).contains("removed"), "clear");
            check(RestartConsole.run(rig.engine, "console", new String[] {"schedule", "disable"}).get(0).contains("off"), "disable");
            check(RestartConsole.run(rig.engine, "console", new String[] {"cancel"}).get(0).contains("No restart"), "cancel without countdown");
            check(RestartConsole.run(rig.engine, "console", new String[] {"now", "abc"}).get(0).contains("whole number") && RestartConsole.run(rig.engine, "console", new String[] {"now", "-1"}).get(0).contains("between"), "now validates");
            check(RestartConsole.run(rig.engine, "console", new String[] {"now", "45"}).get(0).contains("45 seconds") && rig.engine.status().phase() == RestartEngine.Phase.COUNTDOWN, "now with seconds");
            check(RestartConsole.run(rig.engine, "console", new String[0]).stream().anyMatch(l -> l.contains("Countdown running")), "status during the countdown");
            check(RestartConsole.run(rig.engine, "console", new String[] {"cancel"}).get(0).contains("cancelled"), "cancel");
            check(RestartConsole.run(rig.engine, "console", new String[] {"now"}).get(0).contains("1 minute"), "now uses the default countdown of 60 seconds");
            check(RestartConsole.run(rig.engine, "console", new String[] {"bogus"}).get(0).startsWith("Usage"), "unknown word");
            check(rig.host.audit.stream().anyMatch(a -> a.endsWith("|console")), "console actions audited as console");
        } finally {
            rig.close();
        }
    }

    // ------------------------------------------------------------------ module

    private static void module() throws Exception {
        OpsTestKit.Host h = new OpsTestKit.Host();
        try {
            AtomicLong clock = new AtomicLong(Instant.parse("2026-01-10T03:00:00Z").toEpochMilli());
            FakePlatform platform = new FakePlatform();
            platform.window = Optional.of(new RestartPlatform.QuietWindow("TUESDAY", 4, 0.8, "This hour has the lowest observed join activity in the last 60 days."));
            h.config.put(RestartEngine.KEY_ZONE, "UTC");
            RestartModule module = new RestartModule(platform, clock::get);
            module.onEnable(h.host);
            check(RestartEngine.Holder.current() == module.engine(), "the engine is installed for the console");

            // registry accepts the module (names, paths, permissions)
            FeatureRegistry registry = new FeatureRegistry(List.<java.util.function.Supplier<FeatureModule>>of(() -> new RestartModule(platform, clock::get)), name -> false);
            check(registry.problems().isEmpty() && registry.entry("restart-schedule").get().state() == FeatureRegistry.State.PENDING, "registry accepts the module: " + registry.problems());

            check(module.routes().stream().filter(r -> r.methods().contains("POST")).allMatch(r -> r.permission().equals("dash.web.restart.write")) && module.routes().get(0).permission().equals("dash.web.restart.read"), "permissions");
            Set<String> adminOnly = new java.util.TreeSet<>();
            module.routes().stream().filter(FeatureModule.Route::mainAdminOnly).forEach(r -> adminOnly.add(r.path()));
            check(adminOnly.equals(Set.of("/restart-schedule/settings", "/restart-schedule/add", "/restart-schedule/remove", "/restart-schedule/toggle")), "schedule and settings are main-admin-only: " + adminOnly);
            check(module.navItems().size() == 1 && module.dashboardCards().size() == 1 && module.backgroundJobs().size() == 1 && module.backgroundJobs().get(0).periodMillis() == 1000, "nav, card, one-second job");
            check(!module.translations().isEmpty(), "translations");

            // page
            String page = OpsTestKit.call(module, "GET", "/restart-schedule", Map.of(), Map.of()).body();
            check(page.contains("Scheduled restarts are switched off") && page.contains("No restart planned") && page.contains("Add a daily schedule") && page.contains("Quietest time: Tuesday around 04:00"), "page when off");
            check(page.contains("name=\"seconds\"") && page.contains("Use as a weekly schedule"), "manual restart form and quiet-window shortcut");
            // add (main admin), invalid input
            FeatureResponse add = OpsTestKit.call(module, "POST", "/restart-schedule/add", Map.of(), Map.of("type", "daily", "times", "04:00", "days", "", "label", "<b>x</b>"));
            check(add.body().contains("Schedule+added") && !add.body().contains("e=1"), "added: " + add.body());
            check(OpsTestKit.call(module, "POST", "/restart-schedule/add", Map.of(), Map.of("type", "daily", "times", "xx")).body().contains("e=1"), "bad time is an error");
            FeatureResponse quietAdd = OpsTestKit.call(module, "POST", "/restart-schedule/add", Map.of(), Map.of("type", "daily", "times", "04:00", "days", "tue", "label", "Quiet window"));
            check(!quietAdd.body().contains("e=1"), "the quiet window shortcut posts a valid schedule");
            page = OpsTestKit.call(module, "GET", "/restart-schedule", Map.of(), Map.of()).body();
            check(!page.contains("<b>x</b>") && page.contains("&lt;b&gt;x&lt;/b&gt;") && page.contains("Every day at 04:00") && page.contains("Tue at 04:00"), "labels escaped, schedules listed");
            // settings
            Map<String, String> good = new java.util.LinkedHashMap<>(Map.of("enabled", "1", "timezone", "Europe/Berlin", "marks", "5m,1m,10s", "title_below", "30", "message", "&eRestart in {time}",
                    "now_seconds", "45", "quiet", "1", "quiet_players", "2", "quiet_wait", "20"));
            FeatureResponse saved = OpsTestKit.call(module, "POST", "/restart-schedule/settings", Map.of(), good);
            check(saved.body().contains("m=saved") && h.config.get(RestartEngine.KEY_ENABLED).equals(true) && h.config.get(RestartEngine.KEY_MARKS).equals("5m,1m,10s")
                    && h.config.get(RestartEngine.KEY_ZONE).equals("Europe/Berlin") && h.audited("RESTART_SETTINGS_CHANGED") && !h.notes.isEmpty(), "settings saved, audited, staff told when switched on");
            for (Map.Entry<String, String> bad : Map.of("timezone", "Mars/Base", "marks", "5x", "title_below", "-1", "message", "no placeholder", "now_seconds", "99999", "quiet_wait", "0", "quiet_players", "abc").entrySet()) {
                Map<String, String> form = new java.util.LinkedHashMap<>(good);
                form.put(bad.getKey(), bad.getValue());
                Object before = h.config.get(RestartEngine.KEY_MARKS);
                FeatureResponse r = OpsTestKit.call(module, "POST", "/restart-schedule/settings", Map.of(), form);
                check(r.body().contains("e=1") && h.config.get(RestartEngine.KEY_MARKS).equals(before), "bad " + bad.getKey() + " refused, nothing changed: " + r.body());
            }
            // status after enabling: next 04:00 Berlin = 03:00Z
            page = OpsTestKit.call(module, "GET", "/restart-schedule", Map.of(), Map.of()).body();
            check(page.contains("Next restart:") && page.contains("Europe/Berlin"), "next restart shown in the zone: " + page.substring(0, Math.min(200, page.length())));
            // manual restart
            check(OpsTestKit.call(module, "POST", "/restart-schedule/now", Map.of(), Map.of("seconds", "abc")).body().contains("m=badseconds"), "bad seconds");
            check(OpsTestKit.call(module, "POST", "/restart-schedule/now", Map.of(), Map.of("seconds", "100000")).body().contains("m=badseconds"), "too many seconds");
            FeatureResponse now = OpsTestKit.call(module, "POST", "/restart-schedule/now", Map.of(), Map.of("seconds", "120", "reason", "test run"));
            check(!now.body().contains("e=1") && module.engine().status().phase() == RestartEngine.Phase.COUNTDOWN && h.guardCalls.contains("restart|root|test run"), "manual countdown through the page");
            page = OpsTestKit.call(module, "GET", "/restart-schedule", Map.of(), Map.of()).body();
            check(page.contains("Cancel the restart") && page.contains("Restart in 2 minutes"), "page shows the countdown and the cancel button");
            String card = module.dashboardCards().get(0).html().get();
            check(card.contains("Restart in 2 minutes") && card.contains("/restart-schedule"), "card shows the countdown");
            check(module.navItems().get(0).badge().getAsInt() == 1, "nav badge while a restart is planned");
            String api = OpsTestKit.api(module, "GET", "status", Map.of()).body();
            check(api.contains("\"phase\":\"COUNTDOWN\"") && api.contains("\"available\":true") && !api.contains("test run"), "API status without free text");
            check(OpsTestKit.call(module, "POST", "/restart-schedule/cancel", Map.of(), Map.of()).body().contains("cancelled") && module.engine().status().phase() == RestartEngine.Phase.IDLE, "cancel through the page");
            // rate limit: six requests per ten minutes
            int refused = 0;
            for (int i = 0; i < 8; i++) {
                FeatureResponse r = OpsTestKit.call(module, "POST", "/restart-schedule/now", Map.of(), Map.of("seconds", "100"));
                if (r.body().contains("m=rate")) {
                    refused++;
                }
                OpsTestKit.call(module, "POST", "/restart-schedule/cancel", Map.of(), Map.of());
            }
            check(refused >= 2, "restart requests are rate limited: " + refused);
            clock.addAndGet(11 * 60_000L);
            check(!OpsTestKit.call(module, "POST", "/restart-schedule/now", Map.of(), Map.of("seconds", "100")).body().contains("m=rate"), "the limit is a window");
            OpsTestKit.call(module, "POST", "/restart-schedule/cancel", Map.of(), Map.of());
            // toggle and remove
            String id = module.engine().schedules().get(0).id();
            check(OpsTestKit.call(module, "POST", "/restart-schedule/toggle", Map.of(), Map.of("id", id, "enabled", "0")).body().contains("switched+off") && !module.engine().schedules().get(0).enabled(), "toggle");
            check(OpsTestKit.call(module, "POST", "/restart-schedule/remove", Map.of(), Map.of("id", id)).body().contains("removed"), "remove");
            check(OpsTestKit.call(module, "POST", "/restart-schedule/remove", Map.of(), Map.of("id", "nope")).body().contains("e=1"), "remove unknown");
            // the job ticks the engine
            module.onEnable(h.host);
            module.engine().addDaily("04:00", "", "", "root");
            h.config.put(RestartEngine.KEY_ZONE, "UTC");
            h.config.put(RestartEngine.KEY_MARKS, "10m");
            clock.set(Instant.parse("2026-01-10T03:50:00Z").toEpochMilli());
            module.backgroundJobs().get(0).task().run(h.host);
            check(module.engine().status().phase() == RestartEngine.Phase.COUNTDOWN, "the background job drives the countdown");
            // an unavailable platform: the restart is refused, not faked
            module.onDisable();
            check(RestartEngine.Holder.current() == null, "holder cleared on disable");
        } finally {
            h.close();
        }
    }

    // helpers on the rig
}
