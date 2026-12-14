package dash.restart;

import dash.feature.FeatureHost;
import dash.ops.PropsFile;

import java.nio.file.Path;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Properties;
import java.util.UUID;
import java.util.function.LongSupplier;

/**
 * The state machine behind scheduled restarts (platform free; clock, platform and host are injected, so the tests drive
 * it with a fake clock).
 *
 * <pre>
 *   IDLE --(T - biggest warning mark reached)--> WAITING_QUIET --(players <= limit, or the longest wait is over)--> COUNTDOWN
 *   IDLE --(no quiet wait configured)-------------------------------------------------------------------------> COUNTDOWN
 *   COUNTDOWN --(warnings at the marks, then zero)--> guardrails --> platform.restart
 * </pre>
 *
 * Guardrails are authoritative: a manual restart is checked when the countdown is started (a person is there to give a
 * reason or to wait for a second operator); a scheduled one is checked at the moment of the restart, as the actor
 * {@value #SCHEDULER}, and is skipped (staff are told) when the guardrails say no. Nothing is retried silently.
 */
public final class RestartEngine {
    public static final String SCHEDULER = "restart-scheduler";
    public static final String KEY_ENABLED = "features.restart-schedule.enabled";
    public static final String KEY_ZONE = "features.restart-schedule.timezone";
    public static final String KEY_MARKS = "features.restart-schedule.marks";
    public static final String KEY_TITLE_BELOW = "features.restart-schedule.title-below-seconds";
    public static final String KEY_QUIET = "features.restart-schedule.quiet.enabled";
    public static final String KEY_QUIET_PLAYERS = "features.restart-schedule.quiet.max-players";
    public static final String KEY_QUIET_WAIT = "features.restart-schedule.quiet.max-wait-minutes";
    public static final String KEY_NOW_SECONDS = "features.restart-schedule.now-seconds";
    public static final String KEY_MESSAGE = "features.restart-schedule.message";
    public static final String DEFAULT_MARKS = "10m,5m,1m,30s,10s,5s";
    public static final String DEFAULT_MESSAGE = "&6[Server] &eThe server restarts in {time}. Please finish what you are doing.";
    /** How long after its time a scheduled restart may still start (a late start of the countdown, not a re-run). */
    static final long GRACE_MILLIS = 60_000L;
    private static final long MARKER_MAX_AGE_MILLIS = 30L * 60_000L;

    public enum Phase {
        IDLE, WAITING_QUIET, COUNTDOWN
    }

    public enum Source {
        SCHEDULE, MANUAL
    }

    /** The settings as read from the configuration at one moment. */
    public record Settings(boolean enabled, ZoneId zone, List<Integer> marks, int titleBelow, boolean quietEnabled, int quietMaxPlayers,
            int quietMaxWaitMinutes, int nowSeconds, String message) {
    }

    public record Result(boolean ok, String message) {
        static Result ok(String message) {
            return new Result(true, message);
        }

        static Result no(String message) {
            return new Result(false, message);
        }
    }

    /** What the page, the card, the API and the console show. */
    public record Status(boolean enabled, Phase phase, Source source, long targetMillis, long remainingSeconds, String actor, String reason,
            boolean forced, long waitedMillis, int players, long nextMillis, String nextLabel, ZoneId zone, boolean nextSkipped,
            List<RestartSchedule.Entry> schedules) {
    }

    /** One running restart (a countdown or the wait before it). */
    private static final class Run {
        Source source;
        long scheduledFor;
        long planStart;
        long target;
        Countdown countdown;
        String actor = "";
        String reason = "";
        boolean forced;
        String label = "";
    }

    private final FeatureHost host;
    private final RestartPlatform platform;
    private final LongSupplier clock;
    private final Path stateFile;
    private final Path markerFile;
    private final List<RestartSchedule.Entry> schedules = new ArrayList<>();
    private Phase phase = Phase.IDLE;
    private Run run;
    private long skippedFire;
    private long handledFire;

    public RestartEngine(FeatureHost host, RestartPlatform platform, LongSupplier clock, Path dir) {
        this.host = host;
        this.platform = platform;
        this.clock = clock;
        this.stateFile = dir.resolve("state.properties");
        this.markerFile = dir.resolve("restart-pending.properties");
        load();
    }

    // ------------------------------------------------------------------ settings

    public Settings settings() {
        ZoneId zone = RestartSchedule.zone(host.configString(KEY_ZONE, ""), ZoneId.systemDefault());
        List<Integer> marks;
        try {
            marks = Countdown.parseMarks(host.configString(KEY_MARKS, DEFAULT_MARKS));
        } catch (IllegalArgumentException ex) {
            marks = Countdown.parseMarks(DEFAULT_MARKS);
        }
        String message = PropsFile.clean(host.configString(KEY_MESSAGE, DEFAULT_MESSAGE), 200);
        if (!message.contains("{time}")) {
            message = DEFAULT_MESSAGE;
        }
        return new Settings(host.configBoolean(KEY_ENABLED, false), zone, marks,
                (int) Math.max(0, Math.min(3600, host.configLong(KEY_TITLE_BELOW, 60))),
                host.configBoolean(KEY_QUIET, false),
                (int) Math.max(0, Math.min(10_000, host.configLong(KEY_QUIET_PLAYERS, 0))),
                (int) Math.max(1, Math.min(1440, host.configLong(KEY_QUIET_WAIT, 30))),
                (int) Math.max(0, Math.min(3600, host.configLong(KEY_NOW_SECONDS, 60))), message);
    }

    // ------------------------------------------------------------------ schedules

    public synchronized List<RestartSchedule.Entry> schedules() {
        return List.copyOf(schedules);
    }

    public synchronized Result addDaily(String times, String days, String label, String actor) {
        if (schedules.size() >= RestartSchedule.MAX_ENTRIES) {
            return Result.no("There are already " + RestartSchedule.MAX_ENTRIES + " schedules.");
        }
        try {
            RestartSchedule.Entry entry = new RestartSchedule.Entry(newId(), RestartSchedule.Kind.DAILY, RestartSchedule.parseTimes(times),
                    RestartSchedule.parseDays(days), null, true, PropsFile.clean(label, 40).replace('|', ' '));
            schedules.add(entry);
            save();
            host.audit("RESTART_SCHEDULE_CHANGED", "added " + RestartSchedule.describe(entry), actor);
            return Result.ok("Schedule added: " + RestartSchedule.describe(entry) + ".");
        } catch (IllegalArgumentException ex) {
            return Result.no(ex.getMessage());
        }
    }

    public synchronized Result addOnce(String at, String label, String actor) {
        if (schedules.size() >= RestartSchedule.MAX_ENTRIES) {
            return Result.no("There are already " + RestartSchedule.MAX_ENTRIES + " schedules.");
        }
        try {
            LocalDateTime when = RestartSchedule.parseAt(at);
            ZoneId zone = settings().zone();
            if (!RestartSchedule.next(new RestartSchedule.Entry("x", RestartSchedule.Kind.ONCE, null, null, when, true, ""), zone,
                    Instant.ofEpochMilli(clock.getAsLong())).isPresent()) {
                return Result.no("That time is in the past.");
            }
            RestartSchedule.Entry entry = new RestartSchedule.Entry(newId(), RestartSchedule.Kind.ONCE, null, null, when, true,
                    PropsFile.clean(label, 40).replace('|', ' '));
            schedules.add(entry);
            save();
            host.audit("RESTART_SCHEDULE_CHANGED", "added " + RestartSchedule.describe(entry), actor);
            return Result.ok("Schedule added: " + RestartSchedule.describe(entry) + ".");
        } catch (IllegalArgumentException ex) {
            return Result.no(ex.getMessage());
        }
    }

    public synchronized Result removeSchedule(String id, String actor) {
        for (RestartSchedule.Entry entry : schedules) {
            if (entry.id().equals(id)) {
                schedules.remove(entry);
                save();
                host.audit("RESTART_SCHEDULE_CHANGED", "removed " + RestartSchedule.describe(entry), actor);
                return Result.ok("Schedule removed.");
            }
        }
        return Result.no("That schedule does not exist any more.");
    }

    public synchronized Result setScheduleEnabled(String id, boolean enabled, String actor) {
        for (int i = 0; i < schedules.size(); i++) {
            RestartSchedule.Entry entry = schedules.get(i);
            if (entry.id().equals(id)) {
                schedules.set(i, entry.withEnabled(enabled));
                save();
                host.audit("RESTART_SCHEDULE_CHANGED", (enabled ? "enabled " : "disabled ") + RestartSchedule.describe(entry), actor);
                return Result.ok(enabled ? "Schedule switched on." : "Schedule switched off.");
            }
        }
        return Result.no("That schedule does not exist any more.");
    }

    /** Removes every schedule (console {@code schedule off}). */
    public synchronized Result clearSchedules(String actor) {
        int count = schedules.size();
        schedules.clear();
        save();
        host.audit("RESTART_SCHEDULE_CHANGED", "removed all " + count + " schedules", actor);
        return Result.ok(count == 0 ? "There were no schedules." : count + " schedule(s) removed.");
    }

    // ------------------------------------------------------------------ the clock

    /** One step of the state machine; called about once a second by the module's job. */
    public synchronized Phase tick() {
        long now = clock.getAsLong();
        Settings s = settings();
        switch (phase) {
            case IDLE -> idle(now, s);
            case WAITING_QUIET -> waitForQuiet(now, s);
            case COUNTDOWN -> countdown(now, s);
            default -> {
            }
        }
        return phase;
    }

    private void idle(long now, Settings s) {
        if (!s.enabled() || schedules.isEmpty()) {
            return;
        }
        long lead = Countdown.leadSeconds(s.marks()) * 1000L;
        Optional<RestartSchedule.Next> next = upcoming(now, s);
        if (next.isEmpty()) {
            return;
        }
        long fire = next.get().when().toEpochMilli();
        if (now < fire - lead) {
            return;
        }
        if (skippedFire == fire) {
            return;
        }
        run = new Run();
        run.source = Source.SCHEDULE;
        run.scheduledFor = fire;
        run.planStart = now;
        run.actor = SCHEDULER;
        run.reason = "scheduled restart";
        run.label = RestartSchedule.describe(next.get().entry());
        handledFire = fire;
        if (next.get().entry().kind() == RestartSchedule.Kind.ONCE) {
            for (int i = 0; i < schedules.size(); i++) {
                if (schedules.get(i).id().equals(next.get().entry().id())) {
                    schedules.set(i, schedules.get(i).withEnabled(false));
                }
            }
        }
        save();
        if (s.quietEnabled() && platform.onlinePlayers() > s.quietMaxPlayers()) {
            phase = Phase.WAITING_QUIET;
            host.audit("RESTART_POSTPONED", "waiting for a quiet moment: " + platform.onlinePlayers() + " players online, limit "
                    + s.quietMaxPlayers() + ", at most " + s.quietMaxWaitMinutes() + " minutes", SCHEDULER);
            host.notifyStaff("Restart is waiting for a quiet moment", platform.onlinePlayers() + " players are online (limit "
                    + s.quietMaxPlayers() + "). The restart starts when fewer are online, at the latest after " + s.quietMaxWaitMinutes()
                    + " minutes.", FeatureHost.Severity.INFO);
            return;
        }
        beginCountdown(now, s, Math.max(fire, now));
    }

    private void waitForQuiet(long now, Settings s) {
        int players = platform.onlinePlayers();
        long waited = now - run.planStart;
        if (players <= s.quietMaxPlayers()) {
            host.audit("RESTART_QUIET", "quiet moment reached after " + waited / 1000 + " s (" + players + " players online)", SCHEDULER);
            beginCountdown(now, s, now + Countdown.leadSeconds(s.marks()) * 1000L);
        } else if (waited >= s.quietMaxWaitMinutes() * 60_000L) {
            run.forced = true;
            host.audit("RESTART_FORCED", "no quiet moment within " + s.quietMaxWaitMinutes() + " minutes, " + players + " players online", SCHEDULER);
            host.notifyStaff("Restart is going ahead", "No quiet moment within " + s.quietMaxWaitMinutes() + " minutes. The countdown starts now with "
                    + players + " players online.", FeatureHost.Severity.WARNING);
            beginCountdown(now, s, now + Countdown.leadSeconds(s.marks()) * 1000L);
        }
    }

    private void beginCountdown(long now, Settings s, long target) {
        run.target = target;
        run.countdown = new Countdown(target, s.marks(), s.titleBelow());
        phase = Phase.COUNTDOWN;
        host.audit("RESTART_COUNTDOWN_STARTED", "source=" + run.source + " target_in=" + Math.max(0, (target - now) / 1000) + "s"
                + (run.forced ? " forced=true" : "") + (run.reason.isBlank() ? "" : " reason=" + run.reason), run.actor);
        host.notifyStaff("Server restart countdown started", (run.source == Source.MANUAL ? "Started by " + run.actor + ". " : "Scheduled restart. ")
                + "The server restarts in " + Countdown.words(Math.max(0, (target - now) / 1000)) + ".", FeatureHost.Severity.INFO);
        countdown(now, s);
    }

    private void countdown(long now, Settings s) {
        Optional<Countdown.Announcement> due = run.countdown.poll(now);
        if (due.isPresent()) {
            announce(s, due.get());
        }
        if (run.countdown.finished(now)) {
            execute(now, s);
        }
    }

    private void announce(Settings s, Countdown.Announcement a) {
        String time = Countdown.words(a.displaySeconds());
        String chat = s.message().replace("{time}", time);
        String title = a.title() ? "&cServer restart" : "";
        String subtitle = a.title() ? "&ein " + time : "";
        try {
            platform.announce(chat, title, subtitle);
        } catch (RuntimeException ex) {
            host.warn("Restart warning could not be sent to the players", ex);
        }
    }

    private void execute(long now, Settings s) {
        Run current = run;
        phase = Phase.IDLE;
        run = null;
        if (current.source == Source.SCHEDULE) {
            FeatureHost.Guard guard = host.checkGuardrails("restart", SCHEDULER, current.reason, Map.of("source", "schedule"));
            if (!guard.allowed()) {
                host.audit("RESTART_SKIPPED_GUARDRAIL", "scheduled restart not run: " + guard.message(), SCHEDULER);
                host.notifyStaff("Scheduled restart skipped", "The guardrails did not allow it: " + guard.message(), FeatureHost.Severity.WARNING);
                try {
                    platform.announce("&aThe planned restart was cancelled.", "", "");
                } catch (RuntimeException ignored) {
                    // players are only informed
                }
                return;
            }
        }
        Properties marker = new Properties();
        marker.setProperty("at", Long.toString(now));
        marker.setProperty("source", current.source.name());
        marker.setProperty("actor", current.actor);
        PropsFile.save(markerFile, marker);
        host.audit("RESTART_EXECUTED", "source=" + current.source + (current.forced ? " forced=true" : "")
                + " players=" + platform.onlinePlayers(), current.actor);
        host.notifyStaff("Server restarting now", current.source == Source.MANUAL ? "Restart started by " + current.actor + "." : "Scheduled restart.",
                FeatureHost.Severity.INFO);
        try {
            platform.announce("&cThe server restarts now.", "&cRestarting now", "");
        } catch (RuntimeException ignored) {
            // players are only informed
        }
        boolean accepted;
        try {
            accepted = platform.restart(current.actor);
        } catch (RuntimeException ex) {
            host.warn("The restart could not be started", ex);
            accepted = false;
        }
        if (!accepted) {
            try {
                java.nio.file.Files.deleteIfExists(markerFile);
            } catch (java.io.IOException ignored) {
                // marker only helps the log after the restart
            }
            host.audit("RESTART_FAILED", "the server did not accept the restart", current.actor);
            host.notifyStaff("Restart failed", "The server did not accept the restart request.", FeatureHost.Severity.CRITICAL);
        }
    }

    // ------------------------------------------------------------------ commands

    /**
     * Starts a countdown of {@code seconds} (0 = restart now). {@code reason} goes to the guardrails and the audit log.
     * Refused while another countdown runs or the guardrails say no.
     */
    public synchronized Result startNow(String actor, long seconds, String reason) {
        if (phase != Phase.IDLE) {
            return Result.no("A restart is already planned. Cancel it first.");
        }
        long clamped = Math.max(0, Math.min(86_400, seconds));
        FeatureHost.Guard guard = host.checkGuardrails("restart", actor, reason, Map.of("source", "manual"));
        if (!guard.allowed()) {
            host.audit("RESTART_REFUSED_GUARDRAIL", guard.message(), actor);
            return Result.no(guard.message());
        }
        long now = clock.getAsLong();
        Settings s = settings();
        run = new Run();
        run.source = Source.MANUAL;
        run.planStart = now;
        run.actor = actor == null || actor.isBlank() ? "console" : actor;
        run.reason = PropsFile.clean(reason, 200);
        run.label = "Restart now";
        beginCountdown(now, s, now + clamped * 1000L);
        return Result.ok(clamped == 0 ? "Restarting now." : "Restart in " + Countdown.words(clamped) + ".");
    }

    public synchronized Result cancel(String actor) {
        if (phase == Phase.IDLE) {
            return Result.no("No restart is planned right now.");
        }
        Run current = run;
        phase = Phase.IDLE;
        run = null;
        boolean announced = current.countdown != null;
        host.audit("RESTART_COUNTDOWN_CANCELLED", "source=" + current.source + (announced ? " after warnings" : " while waiting for a quiet moment"), actor);
        host.notifyStaff("Server restart cancelled", "Cancelled by " + actor + ".", FeatureHost.Severity.INFO);
        if (announced) {
            try {
                platform.announce("&aThe planned restart was cancelled.", "&aRestart cancelled", "");
            } catch (RuntimeException ignored) {
                // players are only informed
            }
        }
        return Result.ok("The planned restart was cancelled.");
    }

    /** Skips the next scheduled restart (cancels it when it is already counting down). */
    public synchronized Result skipNext(String actor) {
        long now = clock.getAsLong();
        Settings s = settings();
        if (phase != Phase.IDLE && run != null && run.source == Source.SCHEDULE) {
            skippedFire = run.scheduledFor;
            save();
            Result r = cancel(actor);
            host.audit("RESTART_SKIPPED", "the running scheduled restart was skipped", actor);
            return r.ok() ? Result.ok("The scheduled restart was cancelled and skipped.") : r;
        }
        Optional<RestartSchedule.Next> next = upcoming(now, s);
        if (next.isEmpty()) {
            return Result.no("There is no scheduled restart to skip.");
        }
        if (skippedFire == next.get().when().toEpochMilli()) {
            return Result.no("The next scheduled restart is already skipped.");
        }
        skippedFire = next.get().when().toEpochMilli();
        save();
        host.audit("RESTART_SKIPPED", "next scheduled restart skipped: " + RestartSchedule.describe(next.get().entry()) + " at "
                + next.get().when(), actor);
        return Result.ok("The next scheduled restart is skipped.");
    }

    /** Clears the skip again. */
    public synchronized Result unskip(String actor) {
        if (skippedFire == 0) {
            return Result.no("Nothing is skipped.");
        }
        skippedFire = 0;
        save();
        host.audit("RESTART_SKIP_CLEARED", "", actor);
        return Result.ok("The next scheduled restart will run again.");
    }

    // ------------------------------------------------------------------ views

    public synchronized Status status() {
        long now = clock.getAsLong();
        Settings s = settings();
        Optional<RestartSchedule.Next> next = s.enabled() ? upcomingIncludingSkipped(now, s) : Optional.empty();
        long nextMillis = next.map(n -> n.when().toEpochMilli()).orElse(0L);
        boolean skipped = nextMillis != 0 && nextMillis == skippedFire;
        if (skipped) {
            Optional<RestartSchedule.Next> after = RestartSchedule.next(schedules, s.zone(), Instant.ofEpochMilli(nextMillis));
            // show the one that will really run, and remember that the previous one is skipped
            nextMillis = after.map(n -> n.when().toEpochMilli()).orElse(0L);
            next = after;
        }
        int players = 0;
        try {
            players = platform.onlinePlayers();
        } catch (RuntimeException ignored) {
            // status only
        }
        return new Status(s.enabled(), phase, run == null ? null : run.source, run == null ? 0 : run.target,
                run == null || run.countdown == null ? 0 : run.countdown.remainingSeconds(now), run == null ? "" : run.actor,
                run == null ? "" : run.reason, run != null && run.forced, run == null ? 0 : Math.max(0, now - run.planStart), players,
                nextMillis, next.map(n -> RestartSchedule.describe(n.entry())).orElse(""), s.zone(), skipped || (skippedFire != 0 && skippedFire > now),
                List.copyOf(schedules));
    }

    /** The upcoming occurrence that still counts (skipped and already handled ones left out). */
    private Optional<RestartSchedule.Next> upcoming(long now, Settings s) {
        long after = now - GRACE_MILLIS;
        for (int i = 0; i < 12; i++) {
            Optional<RestartSchedule.Next> next = RestartSchedule.next(schedules, s.zone(), Instant.ofEpochMilli(after));
            if (next.isEmpty()) {
                return next;
            }
            long when = next.get().when().toEpochMilli();
            if (when == handledFire) {
                after = when;
                continue;
            }
            return next;
        }
        return Optional.empty();
    }

    private Optional<RestartSchedule.Next> upcomingIncludingSkipped(long now, Settings s) {
        return phase == Phase.IDLE ? upcoming(now, s) : RestartSchedule.next(schedules, s.zone(), Instant.ofEpochMilli(now));
    }

    // ------------------------------------------------------------------ persistence

    /** After a start: tells staff the restart is done when a marker from the previous run is there. */
    public synchronized void afterStart() {
        Properties marker = PropsFile.load(markerFile);
        if (marker.isEmpty()) {
            return;
        }
        try {
            long at = Long.parseLong(marker.getProperty("at", "0"));
            long ago = clock.getAsLong() - at;
            if (ago >= 0 && ago < MARKER_MAX_AGE_MILLIS) {
                host.audit("RESTART_COMPLETED", "the server is back " + ago / 1000 + " s after the restart was started (source="
                        + marker.getProperty("source", "?") + ")", marker.getProperty("actor", ""));
                host.notifyStaff("Server restarted", "The server is back, " + ago / 1000 + " s after the restart started.", FeatureHost.Severity.INFO);
            }
        } catch (NumberFormatException ignored) {
            // damaged marker: just remove it
        }
        try {
            java.nio.file.Files.deleteIfExists(markerFile);
        } catch (java.io.IOException ignored) {
            // harmless
        }
    }

    private void load() {
        Properties props = PropsFile.load(stateFile);
        schedules.clear();
        for (int i = 0; i < RestartSchedule.MAX_ENTRIES; i++) {
            RestartSchedule.Entry entry = RestartSchedule.fromLine(props.getProperty("schedule." + i));
            if (entry != null) {
                schedules.add(entry);
            }
        }
        skippedFire = parse(props.getProperty("skipped"));
        handledFire = parse(props.getProperty("handled"));
    }

    private void save() {
        Properties props = new Properties();
        for (int i = 0; i < schedules.size(); i++) {
            props.setProperty("schedule." + i, RestartSchedule.toLine(schedules.get(i)));
        }
        props.setProperty("skipped", Long.toString(skippedFire));
        props.setProperty("handled", Long.toString(handledFire));
        if (!PropsFile.save(stateFile, props)) {
            host.warn("The restart schedule could not be saved", null);
        }
    }

    private static long parse(String value) {
        try {
            return value == null ? 0 : Long.parseLong(value.trim());
        } catch (NumberFormatException ex) {
            return 0;
        }
    }

    private String newId() {
        while (true) {
            String id = UUID.randomUUID().toString().replace("-", "").substring(0, 8);
            if (schedules.stream().noneMatch(e -> e.id().equals(id))) {
                return id;
            }
        }
    }

    /** Switches the scheduled restarts on or off (the manual countdown always works). */
    public synchronized Result setEnabled(boolean on, String actor) {
        host.configSet(KEY_ENABLED, on);
        host.audit("RESTART_SCHEDULE_CHANGED", "scheduled restarts " + (on ? "enabled" : "disabled"), actor);
        return Result.ok(on ? "Scheduled restarts are on." : "Scheduled restarts are off.");
    }

    /** The running engine, for the console command and other in-process users; null while the module is not running. */
    public static final class Holder {
        private static volatile RestartEngine installed;

        private Holder() {
        }

        public static void install(RestartEngine engine) {
            installed = engine;
        }

        public static void uninstall(RestartEngine engine) {
            if (installed == engine) {
                installed = null;
            }
        }

        public static RestartEngine current() {
            return installed;
        }
    }
}
