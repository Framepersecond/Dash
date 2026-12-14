package dash.maintenance;

import dash.feature.FeatureHost;
import dash.feature.FeatureModule;
import dash.feature.FeatureRequest;
import dash.feature.FeatureResponse;
import dash.mcp.McpJson;
import dash.mcp.McpResult;
import dash.ops.PropsFile;
import dash.restart.Countdown;
import dash.web.M3;

import java.time.Instant;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.LongSupplier;

/**
 * "Maintenance mode": one switch that turns the whitelist on (remembering the previous state), shows a maintenance MOTD,
 * politely disconnects everybody who is not staff after a countdown, keeps staff in, ends by itself when asked to, shows a
 * banner on every panel page and a dashboard card, survives restarts, and has the console command
 * {@code /dash maintenance on|off|status}. The logic is {@link MaintenanceEngine}; this class is the web side. Switched
 * on by anybody with the write right; the texts and timings can only be changed by the main admin. Platform free.
 */
public final class MaintenanceModule implements FeatureModule {
    public static final String ID = "maintenance-mode";
    public static final String READ = "dash.web.maintenance.read";
    public static final String WRITE = "dash.web.maintenance.write";
    static final String PAGE = "/maintenance-mode";
    private static final DateTimeFormatter STAMP = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm 'UTC'").withZone(ZoneOffset.UTC);

    private final MaintenancePlatform fixedPlatform;
    private final LongSupplier clock;
    private volatile FeatureHost host;
    private volatile MaintenanceEngine engine;

    public MaintenanceModule() {
        this(null, System::currentTimeMillis);
    }

    public MaintenanceModule(MaintenancePlatform platform, LongSupplier clock) {
        this.fixedPlatform = platform;
        this.clock = clock;
    }

    public MaintenanceEngine engine() {
        return engine;
    }

    @Override
    public String id() {
        return ID;
    }

    @Override
    public String displayName() {
        return "Maintenance mode";
    }

    @Override
    public void onEnable(FeatureHost host) {
        this.host = host;
        MaintenanceEngine created = new MaintenanceEngine(host, fixedPlatform != null ? fixedPlatform : new Lazy(), clock, host.moduleDataDir(ID));
        this.engine = created;
        MaintenanceEngine.Holder.install(created);
        created.afterStart();
    }

    @Override
    public void onDisable() {
        MaintenanceEngine.Holder.uninstall(engine);
    }

    /** Reads the installed platform on every call; harmless defaults while there is none. */
    private static final class Lazy implements MaintenancePlatform {
        @Override
        public boolean whitelistEnabled() {
            MaintenancePlatform p = Holder.current();
            return p != null && p.whitelistEnabled();
        }

        @Override
        public void setWhitelist(boolean on) {
            MaintenancePlatform p = Holder.current();
            if (p != null) {
                p.setWhitelist(on);
            }
        }

        @Override
        public String currentMotd() {
            MaintenancePlatform p = Holder.current();
            return p == null ? "" : p.currentMotd();
        }

        @Override
        public void setMotdOverride(String text) {
            MaintenancePlatform p = Holder.current();
            if (p != null) {
                p.setMotdOverride(text);
            }
        }

        @Override
        public List<Person> onlinePlayers() {
            MaintenancePlatform p = Holder.current();
            return p == null ? List.of() : p.onlinePlayers();
        }

        @Override
        public boolean isStaff(String name, String uuid, boolean linkedPlayersStay) {
            MaintenancePlatform p = Holder.current();
            return p == null || p.isStaff(name, uuid, linkedPlayersStay);
        }

        @Override
        public void kick(String name, String message) {
            MaintenancePlatform p = Holder.current();
            if (p != null) {
                p.kick(name, message);
            }
        }

        @Override
        public void announce(String chat) {
            MaintenancePlatform p = Holder.current();
            if (p != null) {
                p.announce(chat);
            }
        }
    }

    // ------------------------------------------------------------------ declaration

    @Override
    public List<Route> routes() {
        return List.of(
                Route.get(PAGE, READ, this::page),
                Route.post(PAGE + "/on", WRITE, this::on),
                Route.post(PAGE + "/off", WRITE, this::off),
                Route.post(PAGE + "/settings", WRITE, this::settings).adminOnly());
    }

    @Override
    public List<ApiEndpoint> apiEndpoints() {
        return List.of(ApiEndpoint.get("status", READ, r -> FeatureResponse.json(McpJson.write(describe(engine)))));
    }

    @Override
    public List<NavItem> navItems() {
        return List.of(NavItem.of("Maintenance mode", PAGE, "construction", READ).inGroup("Operate").withBadge(() -> {
            MaintenanceEngine e = engine;
            return e != null && e.active() ? 1 : 0;
        }));
    }

    @Override
    public List<DashboardCard> dashboardCards() {
        return List.of(new DashboardCard("state", "Maintenance mode", "construction", READ, this::card));
    }

    @Override
    public List<PanelBanner> banners() {
        return List.of(new PanelBanner("active", "construction", "warn", READ, () -> {
            MaintenanceEngine e = engine;
            if (e == null || !e.active()) {
                return "";
            }
            MaintenanceEngine.Status s = e.status();
            return "Maintenance mode is on" + (s.since() > 0 ? " since " + M3.esc(STAMP.format(Instant.ofEpochMilli(s.since()))) : "")
                    + ". Only staff can join. <a href=\"" + PAGE + "\" style=\"color:inherit;font-weight:700\">Open maintenance mode</a>";
        }));
    }

    @Override
    public List<BackgroundJob> backgroundJobs() {
        return List.of(new BackgroundJob("maintenance-tick", 3_000L, 1_000L, h -> {
            MaintenanceEngine e = engine;
            if (e != null) {
                e.tick();
            }
        }));
    }

    @Override
    public List<String> translations() {
        return TEXTS;
    }

    // ------------------------------------------------------------------ actions

    private FeatureResponse on(FeatureRequest r) {
        MaintenanceEngine e = engine;
        if (e == null) {
            return back("unavailable", true);
        }
        Integer minutes = null;
        String raw = r.form("auto_off") == null ? "" : r.form("auto_off").trim();
        if (!raw.isEmpty()) {
            try {
                long value = Long.parseLong(raw);
                if (value < 0 || value > MaintenanceEngine.MAX_AUTO_OFF_MINUTES) {
                    return back("badminutes", true);
                }
                minutes = (int) value;
            } catch (NumberFormatException ex) {
                return back("badminutes", true);
            }
        }
        return custom(e.on(r.user(), minutes, r.form("reason") == null ? "" : r.form("reason")));
    }

    private FeatureResponse off(FeatureRequest r) {
        MaintenanceEngine e = engine;
        return e == null ? back("unavailable", true) : custom(e.off(r.user()));
    }

    private FeatureResponse settings(FeatureRequest r) {
        MaintenanceEngine e = engine;
        if (e == null) {
            return back("unavailable", true);
        }
        String motd = r.form("motd") == null ? "" : r.form("motd").replace("\r", "");
        if (motd.length() > 260) {
            return back("badtext", true);
        }
        String marks = PropsFile.clean(r.form("marks"), 120);
        try {
            Countdown.parseMarks(marks.isBlank() ? MaintenanceEngine.DEFAULT_MARKS : marks);
        } catch (IllegalArgumentException ex) {
            return custom(new MaintenanceEngine.Result(false, ex.getMessage()));
        }
        Long delay = number(r.form("kick_delay"), 0, 3600);
        Long autoOff = number(r.form("auto_off_default"), 0, MaintenanceEngine.MAX_AUTO_OFF_MINUTES);
        if (delay == null || autoOff == null) {
            return back("badnumber", true);
        }
        String announce = PropsFile.clean(r.form("announce"), 240);
        if (announce.isBlank()) {
            announce = MaintenanceEngine.DEFAULT_ANNOUNCE;
        }
        if (!announce.contains("{time}")) {
            return back("badannounce", true);
        }
        String kickMessage = PropsFile.clean(r.form("kick_message"), 200);
        host.configSet(MaintenanceEngine.KEY_MOTD, motd.isBlank() ? MaintenanceEngine.DEFAULT_MOTD : MaintenanceEngine.motd(motd));
        host.configSet(MaintenanceEngine.KEY_KICK, "1".equals(r.form("kick")));
        host.configSet(MaintenanceEngine.KEY_KICK_DELAY, delay);
        host.configSet(MaintenanceEngine.KEY_KICK_MESSAGE, kickMessage.isBlank() ? MaintenanceEngine.DEFAULT_KICK_MESSAGE : kickMessage);
        host.configSet(MaintenanceEngine.KEY_MARKS, marks.isBlank() ? MaintenanceEngine.DEFAULT_MARKS : Countdown.formatMarks(Countdown.parseMarks(marks)));
        host.configSet(MaintenanceEngine.KEY_ANNOUNCE, announce);
        host.configSet(MaintenanceEngine.KEY_AUTO_OFF, autoOff);
        host.configSet(MaintenanceEngine.KEY_LINKED, "1".equals(r.form("linked")));
        host.audit("MAINTENANCE_SETTINGS_CHANGED", "kick=" + "1".equals(r.form("kick")) + " kick_delay=" + delay + "s auto_off_default=" + autoOff
                + "min linked_players_stay=" + "1".equals(r.form("linked")), r.user(), r.clientIp());
        e.refresh();
        return back("saved", false);
    }

    // ------------------------------------------------------------------ views

    private static final Map<String, String> MESSAGES = Map.ofEntries(
            Map.entry("unavailable", "Maintenance mode is not available right now."),
            Map.entry("badminutes", "Enter the automatic end in minutes (0 = none, at most 10080)."),
            Map.entry("badtext", "The text is too long. Nothing was changed."),
            Map.entry("badnumber", "One of the numbers is outside its range. Nothing was changed."),
            Map.entry("badannounce", "The warning text must contain {time}. Nothing was changed."),
            Map.entry("saved", "The settings were saved."));

    private FeatureResponse back(String code, boolean error) {
        return FeatureResponse.redirect(PAGE + "?m=" + code + (error ? "&e=1" : ""));
    }

    private FeatureResponse custom(MaintenanceEngine.Result result) {
        String text = PropsFile.clean(result.message(), 300);
        return FeatureResponse.redirect(PAGE + "?t=" + java.net.URLEncoder.encode(text, java.nio.charset.StandardCharsets.UTF_8) + (result.ok() ? "" : "&e=1"));
    }

    private FeatureResponse page(FeatureRequest r) {
        MaintenanceEngine e = engine;
        if (e == null || host == null) {
            return FeatureResponse.page("Maintenance mode", M3.banner("info", "This page is not available right now.", "info"));
        }
        boolean admin = r.isMainAdmin();
        boolean write = r.can(WRITE);
        MaintenanceEngine.Status s = e.status();
        MaintenanceEngine.Settings set = e.settings();
        StringBuilder html = new StringBuilder("<div style=\"display:flex;flex-direction:column;gap:16px;max-width:900px\">");
        String code = r.query("m");
        String text = r.query("t");
        boolean err = r.query("e") != null;
        if (text != null && !text.isBlank()) {
            html.append(M3.banner(err ? "error" : "check_circle", M3.esc(PropsFile.clean(text, 300)), err ? "err" : "ok"));
        } else if (code != null && MESSAGES.containsKey(code)) {
            html.append(M3.banner(err ? "error" : "check_circle", M3.esc(MESSAGES.get(code)), err ? "err" : "ok"));
        }
        html.append(switchSection(s, set, write));
        html.append(settingsSection(set, admin));
        return FeatureResponse.page("Maintenance mode", html.append("</div>").toString());
    }

    private String switchSection(MaintenanceEngine.Status s, MaintenanceEngine.Settings set, boolean write) {
        StringBuilder b = new StringBuilder();
        if (s.active()) {
            b.append(M3.row("construction", "Maintenance mode is on", "Since " + M3.esc(STAMP.format(Instant.ofEpochMilli(s.since()))) + " &middot; switched on by " + M3.esc(s.by())
                    + (s.reason().isBlank() ? "" : " &middot; " + M3.esc(s.reason())), M3.chip("On", "warn"), null));
            b.append(M3.row("lock", "Whitelist", "Was " + (s.prevWhitelist() ? "on" : "off") + " before; it goes back to that when maintenance ends. The list of names is not changed.", null, null));
            b.append(M3.row("campaign", "Server list text", M3.esc(set.motd().replace("\n", " / ")) + (s.prevMotd().isBlank() ? "" : " &middot; before: " + M3.esc(s.prevMotd().replace("\n", " / "))), null, null));
            b.append(M3.row("group_off", "Players", s.onlineStaff() + " staff online &middot; " + s.onlineOthers() + " other players online"
                    + (set.kick() ? (s.kicked() ? " &middot; others were disconnected" : " &middot; others are disconnected " + (s.kickAt() > 0 ? "at " + M3.esc(STAMP.format(Instant.ofEpochMilli(s.kickAt()))) : "soon")) : " &middot; kicking is off"), null, null));
            b.append(M3.row("timer", s.autoOffAt() > 0 ? "Ends automatically at " + M3.esc(STAMP.format(Instant.ofEpochMilli(s.autoOffAt()))) : "No automatic end", null, null, null));
            if (write) {
                b.append("<form action=\"").append(PAGE).append("/off\" method=\"post\" style=\"margin:0\">")
                        .append(M3.button("filled", "power_settings_new", "Turn maintenance mode off", M3.confirm("power_settings_new", "Turn maintenance mode off?",
                                "The whitelist goes back to its earlier state and the normal server list text returns.", "Turn off", false))).append("</form>");
            }
        } else {
            b.append(M3.row("construction", "Maintenance mode is off", "Switching it on turns the whitelist on, shows the maintenance text in the server list and "
                    + (set.kick() ? "disconnects everybody who is not staff after " + set.kickDelaySeconds() + " seconds." : "keeps the players who are online (kicking is off)."),
                    M3.chip("Off", "neutral"), null));
            if (write) {
                b.append("<form action=\"").append(PAGE).append("/on\" method=\"post\" style=\"display:flex;flex-direction:column;gap:12px;margin:0\">")
                        .append(M3.field("Ends by itself after (minutes, 0 = never)", "<input name=\"auto_off\" inputmode=\"numeric\" value=\"" + set.autoOffMinutes() + "\">", "var(--scl)"))
                        .append(M3.field("Reason (audit log)", "<input name=\"reason\" maxlength=\"200\" autocomplete=\"off\">", "var(--scl)"))
                        .append("<div>").append(M3.button("filled", "construction", "Turn maintenance mode on", M3.confirm("construction", "Turn maintenance mode on?",
                                "Players who are not staff are warned and disconnected, and nobody but staff can join.", "Turn on", true))).append("</div></form>");
            }
        }
        b.append("<div style=\"font-size:13px;color:var(--onv)\">Staff stay and can join: everybody with the permission dash.maintenance.bypass (operators have it) and the linked players of panel users"
                + (set.linkedStay() ? "" : " (switched off in the settings)") + ". The console command is /dash maintenance on | off | status.</div>");
        return M3.section("construction", "Maintenance mode", s.active() ? M3.chip("On", "warn") : M3.chip("Off", "neutral"), b.toString());
    }

    private String settingsSection(MaintenanceEngine.Settings set, boolean admin) {
        StringBuilder b = new StringBuilder();
        if (!admin) {
            b.append("<div style=\"color:var(--onv);font-size:14px\">Only the main admin can change these settings.</div>");
        }
        String dis = admin ? "" : " disabled";
        b.append("<form action=\"").append(PAGE).append("/settings\" method=\"post\" style=\"display:flex;flex-direction:column;gap:12px;margin:0\">")
                .append(M3.field("Server list text while maintenance is on (two lines at most, & colour codes work)", "<textarea name=\"motd\" rows=\"2\" maxlength=\"260\"" + dis + ">"
                        + M3.esc(set.motd()) + "</textarea>", "var(--scl)"))
                .append("<label style=\"display:flex;gap:8px;align-items:center\"><input type=\"checkbox\" name=\"kick\" value=\"1\"").append(set.kick() ? " checked" : "").append(dis)
                .append("> Disconnect players who are not staff</label>")
                .append(M3.field("Disconnect after (seconds)", "<input name=\"kick_delay\" inputmode=\"numeric\" value=\"" + set.kickDelaySeconds() + "\"" + dis + ">", "var(--scl)"))
                .append(M3.field("Warnings before the disconnect (for example 5m,1m,30s,10s)", "<input name=\"marks\" maxlength=\"120\" value=\"" + M3.esc(Countdown.formatMarks(set.marks())) + "\"" + dis + ">", "var(--scl)"))
                .append(M3.field("Warning text ({time} is replaced)", "<input name=\"announce\" maxlength=\"240\" value=\"" + M3.esc(set.announce()) + "\"" + dis + ">", "var(--scl)"))
                .append(M3.field("Message the disconnected player sees", "<input name=\"kick_message\" maxlength=\"200\" value=\"" + M3.esc(set.kickMessage()) + "\"" + dis + ">", "var(--scl)"))
                .append(M3.field("Usual automatic end (minutes, 0 = never)", "<input name=\"auto_off_default\" inputmode=\"numeric\" value=\"" + set.autoOffMinutes() + "\"" + dis + ">", "var(--scl)"))
                .append("<label style=\"display:flex;gap:8px;align-items:center\"><input type=\"checkbox\" name=\"linked\" value=\"1\"").append(set.linkedStay() ? " checked" : "").append(dis)
                .append("> Linked players of panel users may stay and join</label>");
        if (admin) {
            b.append("<div>").append(M3.button("filled", "save", "Save settings", null)).append("</div>");
        }
        b.append("</form>");
        return M3.section("tune", "Settings", null, b.toString());
    }

    private String card() {
        MaintenanceEngine e = engine;
        if (e == null) {
            return "<div style=\"color:var(--onv);font-size:14px\">Not available.</div>";
        }
        MaintenanceEngine.Status s = e.status();
        String main = s.active() ? "On since " + STAMP.format(Instant.ofEpochMilli(s.since())) : "Off";
        String sub = s.active() ? (s.autoOffAt() > 0 ? "Ends automatically at " + STAMP.format(Instant.ofEpochMilli(s.autoOffAt())) : "No automatic end") : "";
        return "<div style=\"display:flex;flex-direction:column;gap:6px\"><div style=\"font-size:20px;font-weight:600\">" + M3.esc(main) + "</div>"
                + (sub.isEmpty() ? "" : "<div style=\"color:var(--onv);font-size:14px\">" + M3.esc(sub) + "</div>")
                + "<div>" + M3.linkButton("text", "arrow_forward", "Open maintenance mode", PAGE, null) + "</div></div>";
    }

    /** The state as a JSON object (also used by the API and the MCP tool): no secrets, no player names. */
    public static Map<String, Object> describe(MaintenanceEngine engine) {
        Map<String, Object> out = new LinkedHashMap<>();
        if (engine == null) {
            out.put("available", Boolean.FALSE);
            out.put("active", Boolean.FALSE);
            return out;
        }
        MaintenanceEngine.Status s = engine.status();
        out.put("available", Boolean.TRUE);
        out.put("active", s.active());
        if (s.active()) {
            out.put("sinceMillis", s.since());
            out.put("switchedOnBy", s.by());
            out.put("reason", s.reason());
            out.put("autoOffMillis", s.autoOffAt());
            out.put("whitelistBefore", s.prevWhitelist() ? "on" : "off");
            out.put("playersDisconnected", s.kicked());
            out.put("staffOnline", (long) s.onlineStaff());
            out.put("otherPlayersOnline", (long) s.onlineOthers());
        }
        return out;
    }

    /** The MCP tool {@code maintenance_status}: whether maintenance mode is on and since when. Read-only, no player names. */
    public static McpResult mcpStatus() {
        MaintenanceEngine e = MaintenanceEngine.Holder.current();
        if (e == null) {
            return McpResult.error("Maintenance mode is not running on this server.");
        }
        return McpResult.okJson(describe(e));
    }

    private static Long number(String value, long min, long max) {
        try {
            long n = Long.parseLong(value == null ? "" : value.trim());
            return n < min || n > max ? null : n;
        } catch (NumberFormatException ex) {
            return null;
        }
    }

    // ------------------------------------------------------------------ texts for the translation run

    private static final List<String> TEXTS = new ArrayList<>(List.of(
            "Maintenance mode", "Maintenance mode is on", "Maintenance mode is off", "Open maintenance mode", "Turn maintenance mode on", "Turn maintenance mode on?",
            "Turn maintenance mode off", "Turn maintenance mode off?", "Turn on", "Turn off", "Whitelist", "Server list text", "Players", "Settings", "On", "Off",
            "Players who are not staff are warned and disconnected, and nobody but staff can join.",
            "The whitelist goes back to its earlier state and the normal server list text returns.",
            "Ends by itself after (minutes, 0 = never)", "Reason (audit log)", "No automatic end",
            "Server list text while maintenance is on (two lines at most, & colour codes work)", "Disconnect players who are not staff", "Disconnect after (seconds)",
            "Warnings before the disconnect (for example 5m,1m,30s,10s)", "Warning text ({time} is replaced)", "Message the disconnected player sees",
            "Usual automatic end (minutes, 0 = never)", "Linked players of panel users may stay and join", "Save settings", "Only the main admin can change these settings.",
            "Maintenance mode is on since ...", "Only staff can join.", "Not available.", "This page is not available right now.",
            "The list of names is not changed.", "staff online", "other players online", "others were disconnected", "kicking is off",
            "Staff stay and can join: everybody with the permission dash.maintenance.bypass (operators have it) and the linked players of panel users. The console command is /dash maintenance on | off | status."));

    static {
        TEXTS.addAll(MESSAGES.values());
    }
}
