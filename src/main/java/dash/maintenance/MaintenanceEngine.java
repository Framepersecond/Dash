package dash.maintenance;

import dash.feature.FeatureHost;
import dash.ops.PropsFile;
import dash.restart.Countdown;

import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.Properties;
import java.util.function.LongSupplier;

/**
 * The state machine of the one-click maintenance mode (platform free; clock, platform and host are injected).
 *
 * <p><b>On:</b> the whitelist state before is remembered and the whitelist is switched on (the list of names is never
 * touched), a maintenance text replaces the server list MOTD (the platform overrides it on the fly, so the original
 * MOTD is never edited; it is remembered only for the page), players that are not staff are warned and, after a
 * configurable delay, disconnected politely; new logins of non-staff are refused. Staff = permission
 * {@code dash.maintenance.bypass} or a linked player of a panel user.
 *
 * <p><b>Off:</b> the whitelist goes back to what it was, the MOTD override is removed.
 *
 * <p><b>Restart safe:</b> the state is a small file; after a restart {@link #afterStart()} applies it again (an expired
 * auto-off turns maintenance off), so a server that restarts during maintenance stays in maintenance.
 */
public final class MaintenanceEngine {
    public static final String KEY_MOTD = "features.maintenance-mode.motd";
    public static final String KEY_KICK = "features.maintenance-mode.kick-enabled";
    public static final String KEY_KICK_DELAY = "features.maintenance-mode.kick-delay-seconds";
    public static final String KEY_KICK_MESSAGE = "features.maintenance-mode.kick-message";
    public static final String KEY_MARKS = "features.maintenance-mode.warn-marks";
    public static final String KEY_ANNOUNCE = "features.maintenance-mode.announce";
    public static final String KEY_AUTO_OFF = "features.maintenance-mode.auto-off-minutes";
    public static final String KEY_LINKED = "features.maintenance-mode.linked-players-stay";
    public static final String DEFAULT_MOTD = "&c&lMaintenance\n&7The server is being worked on. Please come back later.";
    public static final String DEFAULT_KICK_MESSAGE = "The server is going into maintenance. Please come back later.";
    public static final String DEFAULT_ANNOUNCE = "&6[Server] &eMaintenance starts in {time}. You will be disconnected then; please log out in a safe place.";
    public static final String DEFAULT_MARKS = "5m,1m,30s,10s";
    public static final int MAX_AUTO_OFF_MINUTES = 7 * 24 * 60;

    public record Settings(String motd, boolean kick, int kickDelaySeconds, String kickMessage, List<Integer> marks, String announce,
            int autoOffMinutes, boolean linkedStay) {
    }

    public record Result(boolean ok, String message) {
        static Result ok(String message) {
            return new Result(true, message);
        }

        static Result no(String message) {
            return new Result(false, message);
        }
    }

    /** What the page, the card, the banner, the API, the console and the MCP tool show. */
    public record Status(boolean active, long since, String by, String reason, boolean prevWhitelist, String prevMotd, long autoOffAt,
            long kickAt, boolean kicked, int onlineStaff, int onlineOthers) {
    }

    private final FeatureHost host;
    private final MaintenancePlatform platform;
    private final LongSupplier clock;
    private final Path stateFile;
    private boolean active;
    private long since;
    private String by = "";
    private String reason = "";
    private boolean prevWhitelist;
    private String prevMotd = "";
    private long autoOffAt;
    private long kickAt;
    private boolean kicked;
    private Countdown kickCountdown;

    public MaintenanceEngine(FeatureHost host, MaintenancePlatform platform, LongSupplier clock, Path dir) {
        this.host = host;
        this.platform = platform;
        this.clock = clock;
        this.stateFile = dir.resolve("state.properties");
        load();
    }

    // ------------------------------------------------------------------ settings

    public Settings settings() {
        List<Integer> marks;
        try {
            marks = Countdown.parseMarks(host.configString(KEY_MARKS, DEFAULT_MARKS));
        } catch (IllegalArgumentException ex) {
            marks = Countdown.parseMarks(DEFAULT_MARKS);
        }
        String announce = PropsFile.clean(host.configString(KEY_ANNOUNCE, DEFAULT_ANNOUNCE), 240);
        if (!announce.contains("{time}")) {
            announce = DEFAULT_ANNOUNCE;
        }
        return new Settings(motd(host.configString(KEY_MOTD, DEFAULT_MOTD)), host.configBoolean(KEY_KICK, true),
                (int) Math.max(0, Math.min(3600, host.configLong(KEY_KICK_DELAY, 60))),
                PropsFile.clean(host.configString(KEY_KICK_MESSAGE, DEFAULT_KICK_MESSAGE), 200), marks, announce,
                (int) Math.max(0, Math.min(MAX_AUTO_OFF_MINUTES, host.configLong(KEY_AUTO_OFF, 0))), host.configBoolean(KEY_LINKED, true));
    }

    /** MOTD text: at most two lines of 120 characters, no control characters except the line break. */
    public static String motd(String raw) {
        String text = raw == null ? "" : raw.replace("\\n", "\n").replace("\r", "");
        String[] lines = text.split("\n", -1);
        StringBuilder out = new StringBuilder();
        for (int i = 0; i < Math.min(2, lines.length); i++) {
            out.append(i == 0 ? "" : "\n").append(PropsFile.clean(lines[i], 120));
        }
        String result = out.toString().trim();
        return result.isEmpty() ? DEFAULT_MOTD : result;
    }

    // ------------------------------------------------------------------ switching

    /**
     * Turns maintenance on. {@code autoOffMinutes} null = the default of the settings (0 = no automatic end).
     * The guardrails are asked for the action {@code maintenance_mode}.
     */
    public synchronized Result on(String actor, Integer autoOffMinutes, String reasonText) {
        if (active) {
            return Result.no("Maintenance mode is already on.");
        }
        Settings s = settings();
        int minutes = autoOffMinutes == null ? s.autoOffMinutes() : Math.max(0, Math.min(MAX_AUTO_OFF_MINUTES, autoOffMinutes));
        FeatureHost.Guard guard = host.checkGuardrails("maintenance_mode", actor, reasonText, Map.of("state", "on"));
        if (!guard.allowed()) {
            host.audit("MAINTENANCE_REFUSED_GUARDRAIL", guard.message(), actor);
            return Result.no(guard.message());
        }
        long now = clock.getAsLong();
        prevWhitelist = platform.whitelistEnabled();
        prevMotd = PropsFile.clean(platform.currentMotd(), 240);
        active = true;
        since = now;
        by = actor == null || actor.isBlank() ? "console" : actor;
        reason = PropsFile.clean(reasonText, 200);
        autoOffAt = minutes > 0 ? now + minutes * 60_000L : 0;
        kicked = false;
        kickAt = s.kick() ? now + s.kickDelaySeconds() * 1000L : 0;
        kickCountdown = s.kick() && s.kickDelaySeconds() > 0 ? new Countdown(kickAt, s.marks(), 0) : null;
        save();
        apply(s);
        host.audit("MAINTENANCE_ON", "whitelist_before=" + prevWhitelist + " kick=" + s.kick() + " kick_delay=" + s.kickDelaySeconds() + "s auto_off="
                + (minutes > 0 ? minutes + "min" : "none") + (reason.isBlank() ? "" : " reason=" + reason), by);
        host.notifyStaff("Maintenance mode is ON", "Switched on by " + by + (minutes > 0 ? "; it ends automatically in " + minutes + " minutes" : "")
                + ". Players without the bypass right are disconnected" + (s.kick() ? " after " + s.kickDelaySeconds() + " s" : " not (kicking is off)") + ".",
                FeatureHost.Severity.WARNING);
        tickLocked(now, s);
        return Result.ok("Maintenance mode is on.");
    }

    public synchronized Result off(String actor) {
        if (!active) {
            return Result.no("Maintenance mode is not on.");
        }
        String who = actor == null || actor.isBlank() ? "console" : actor;
        long seconds = Math.max(0, (clock.getAsLong() - since) / 1000);
        boolean restoreWhitelist = prevWhitelist;
        active = false;
        kickCountdown = null;
        save();
        try {
            platform.setMotdOverride(null);
            platform.setWhitelist(restoreWhitelist);
        } catch (RuntimeException ex) {
            host.warn("Maintenance mode could not restore everything", ex);
        }
        host.audit("MAINTENANCE_OFF", "whitelist_restored_to=" + restoreWhitelist + " lasted=" + seconds + "s", who);
        host.notifyStaff("Maintenance mode is OFF", "Switched off by " + who + " after " + seconds / 60 + " minutes. The whitelist is back to "
                + (restoreWhitelist ? "on" : "off") + ".", FeatureHost.Severity.INFO);
        return Result.ok("Maintenance mode is off. The whitelist is " + (restoreWhitelist ? "on" : "off") + " again.");
    }

    /** Applies the visible parts of an active state (after switching on, after a restart, after a settings change). */
    private void apply(Settings s) {
        try {
            platform.setWhitelist(true);
            platform.setMotdOverride(s.motd());
        } catch (RuntimeException ex) {
            host.warn("Maintenance mode could not be applied completely", ex);
        }
    }

    /** Re-reads the MOTD from the settings (after the settings were saved while maintenance is on). */
    public synchronized void refresh() {
        if (active) {
            try {
                platform.setMotdOverride(settings().motd());
            } catch (RuntimeException ex) {
                host.warn("The maintenance MOTD could not be updated", ex);
            }
        }
    }

    // ------------------------------------------------------------------ clock

    /** One step (about once a second): warnings, the kick, the automatic end. */
    public synchronized void tick() {
        if (active) {
            tickLocked(clock.getAsLong(), settings());
        }
    }

    private void tickLocked(long now, Settings s) {
        if (autoOffAt > 0 && now >= autoOffAt) {
            off("auto-off");
            return;
        }
        if (!s.kick()) {
            return;
        }
        if (!kicked) {
            if (kickCountdown != null) {
                kickCountdown.poll(now).ifPresent(a -> announce(s, a));
            }
            if (now >= kickAt) {
                kicked = true;
                save();
            } else {
                return;
            }
        }
        kickOthers(s);
    }

    private void announce(Settings s, Countdown.Announcement a) {
        try {
            platform.announce(s.announce().replace("{time}", Countdown.words(a.displaySeconds())));
        } catch (RuntimeException ex) {
            host.warn("The maintenance warning could not be sent", ex);
        }
    }

    private void kickOthers(Settings s) {
        int count = 0;
        try {
            for (MaintenancePlatform.Person person : platform.onlinePlayers()) {
                if (!staff(person.name(), person.uuid(), s)) {
                    platform.kick(person.name(), s.kickMessage());
                    count++;
                }
            }
        } catch (RuntimeException ex) {
            host.warn("Maintenance mode could not disconnect everybody", ex);
        }
        if (count > 0) {
            host.audit("MAINTENANCE_KICKED", "players=" + count, "maintenance-mode");
        }
    }

    private boolean staff(String name, String uuid, Settings s) {
        return platform.isStaff(name, uuid, s.linkedStay());
    }

    /** Whether a login must be refused right now (maintenance is on and the player is not staff). */
    public boolean blocksLogin(String name, String uuid) {
        boolean on;
        synchronized (this) {
            on = active;
        }
        return on && !platform.isStaff(name, uuid, settings().linkedStay());
    }

    /** The text a refused player sees. */
    public synchronized String loginMessage() {
        return settings().kickMessage();
    }

    public synchronized boolean active() {
        return active;
    }

    public synchronized Status status() {
        int staff = 0;
        int others = 0;
        boolean linked = settings().linkedStay();
        if (active) {
            try {
                for (MaintenancePlatform.Person p : platform.onlinePlayers()) {
                    if (platform.isStaff(p.name(), p.uuid(), linked)) {
                        staff++;
                    } else {
                        others++;
                    }
                }
            } catch (RuntimeException ignored) {
                // status only
            }
        }
        return new Status(active, since, by, reason, prevWhitelist, prevMotd, autoOffAt, kickAt, kicked, staff, others);
    }

    // ------------------------------------------------------------------ persistence

    /** After a start: applies an active state again (or ends it when its automatic end has passed). */
    public synchronized void afterStart() {
        if (!active) {
            return;
        }
        long now = clock.getAsLong();
        Settings s = settings();
        host.audit("MAINTENANCE_RESUMED", "maintenance mode was on before the restart; it stays on", "maintenance-mode");
        if (autoOffAt > 0 && now >= autoOffAt) {
            off("auto-off");
            return;
        }
        apply(s);
        if (!kicked && kickAt > now && s.kick() && s.kickDelaySeconds() > 0) {
            kickCountdown = new Countdown(kickAt, s.marks(), 0);
        }
        tickLocked(now, s);
    }

    private void load() {
        Properties p = PropsFile.load(stateFile);
        active = Boolean.parseBoolean(p.getProperty("active", "false"));
        since = parse(p.getProperty("since"));
        by = p.getProperty("by", "");
        reason = p.getProperty("reason", "");
        prevWhitelist = Boolean.parseBoolean(p.getProperty("prevWhitelist", "false"));
        prevMotd = p.getProperty("prevMotd", "");
        autoOffAt = parse(p.getProperty("autoOffAt"));
        kickAt = parse(p.getProperty("kickAt"));
        kicked = Boolean.parseBoolean(p.getProperty("kicked", "false"));
    }

    private void save() {
        Properties p = new Properties();
        p.setProperty("active", Boolean.toString(active));
        p.setProperty("since", Long.toString(since));
        p.setProperty("by", by);
        p.setProperty("reason", reason);
        p.setProperty("prevWhitelist", Boolean.toString(prevWhitelist));
        p.setProperty("prevMotd", prevMotd);
        p.setProperty("autoOffAt", Long.toString(autoOffAt));
        p.setProperty("kickAt", Long.toString(kickAt));
        p.setProperty("kicked", Boolean.toString(kicked));
        if (!PropsFile.save(stateFile, p)) {
            host.warn("The maintenance state could not be saved", null);
        }
    }

    private static long parse(String value) {
        try {
            return value == null ? 0 : Long.parseLong(value.trim());
        } catch (NumberFormatException ex) {
            return 0;
        }
    }

    /** The running engine for the console command, the MCP tool and the platform's login check; null while not running. */
    public static final class Holder {
        private static volatile MaintenanceEngine installed;

        private Holder() {
        }

        public static void install(MaintenanceEngine engine) {
            installed = engine;
        }

        public static void uninstall(MaintenanceEngine engine) {
            if (installed == engine) {
                installed = null;
            }
        }

        public static MaintenanceEngine current() {
            return installed;
        }
    }
}
