package dash.restart;

import dash.feature.FeatureHost;
import dash.feature.FeatureModule;
import dash.feature.FeatureRequest;
import dash.feature.FeatureResponse;
import dash.ops.Limiter;
import dash.ops.PropsFile;
import dash.web.M3;

import java.time.DayOfWeek;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.function.LongSupplier;

/**
 * "Restarts": scheduled restarts with a countdown (player warnings at configurable marks, optional wait for a quiet
 * moment, skip and cancel), a manual countdown, the link to the adaptive maintenance window of the Intelligence page, a
 * dashboard card and the console command {@code /dash restart}. Everything that decides <em>when</em> lives in
 * {@link RestartEngine}; the restart itself goes through the panel's own restart call ({@link RestartPlatform#restart})
 * after the guardrails. Switched off by default; the schedule and the settings can only be changed by the main admin.
 * Platform free.
 */
public final class RestartModule implements FeatureModule {
    public static final String ID = "restart-schedule";
    public static final String READ = "dash.web.restart.read";
    public static final String WRITE = "dash.web.restart.write";
    static final String PAGE = "/restart-schedule";

    private final RestartPlatform fixedPlatform;
    private final LongSupplier clock;
    private final Limiter nowLimiter;
    private volatile FeatureHost host;
    private volatile RestartEngine engine;

    public RestartModule() {
        this(null, System::currentTimeMillis);
    }

    /** Tests pass a fake platform and clock; production reads the installed platform on every call. */
    public RestartModule(RestartPlatform platform, LongSupplier clock) {
        this.fixedPlatform = platform;
        this.clock = clock;
        this.nowLimiter = new Limiter(6, 10 * 60_000L, clock);
    }

    public RestartEngine engine() {
        return engine;
    }

    @Override
    public String id() {
        return ID;
    }

    @Override
    public String displayName() {
        return "Restarts";
    }

    @Override
    public void onEnable(FeatureHost host) {
        this.host = host;
        RestartEngine created = new RestartEngine(host, fixedPlatform != null ? fixedPlatform : new Lazy(), clock, host.moduleDataDir(ID));
        this.engine = created;
        RestartEngine.Holder.install(created);
        created.afterStart();
    }

    @Override
    public void onDisable() {
        RestartEngine.Holder.uninstall(engine);
    }

    /** The platform installed by the server, looked up at every call; harmless defaults while there is none. */
    private static final class Lazy implements RestartPlatform {
        @Override
        public int onlinePlayers() {
            RestartPlatform p = Holder.current();
            return p == null ? 0 : p.onlinePlayers();
        }

        @Override
        public void announce(String chat, String title, String subtitle) {
            RestartPlatform p = Holder.current();
            if (p != null) {
                p.announce(chat, title, subtitle);
            }
        }

        @Override
        public boolean restart(String actor) {
            RestartPlatform p = Holder.current();
            return p != null && p.restart(actor);
        }

        @Override
        public Optional<QuietWindow> suggestedWindow() {
            RestartPlatform p = Holder.current();
            return p == null ? Optional.empty() : p.suggestedWindow();
        }
    }

    // ------------------------------------------------------------------ declaration

    @Override
    public List<Route> routes() {
        return List.of(
                Route.get(PAGE, READ, this::page),
                Route.post(PAGE + "/now", WRITE, this::now),
                Route.post(PAGE + "/cancel", WRITE, this::cancel),
                Route.post(PAGE + "/skip", WRITE, this::skip),
                Route.post(PAGE + "/settings", WRITE, this::settings).adminOnly(),
                Route.post(PAGE + "/add", WRITE, this::add).adminOnly(),
                Route.post(PAGE + "/remove", WRITE, this::remove).adminOnly(),
                Route.post(PAGE + "/toggle", WRITE, this::toggle).adminOnly());
    }

    @Override
    public List<ApiEndpoint> apiEndpoints() {
        return List.of(ApiEndpoint.get("status", READ, r -> FeatureResponse.json(statusJson())));
    }

    @Override
    public List<NavItem> navItems() {
        return List.of(NavItem.of("Restarts", PAGE, "restart_alt", READ).inGroup("Operate").withBadge(this::badge));
    }

    @Override
    public List<DashboardCard> dashboardCards() {
        return List.of(new DashboardCard("next", "Next restart", "restart_alt", READ, this::card));
    }

    @Override
    public List<BackgroundJob> backgroundJobs() {
        return List.of(new BackgroundJob("restart-tick", 3_000L, 1_000L, h -> {
            RestartEngine e = engine;
            if (e != null) {
                e.tick();
            }
        }));
    }

    @Override
    public List<String> translations() {
        return TEXTS;
    }

    private int badge() {
        RestartEngine e = engine;
        return e != null && e.status().phase() != RestartEngine.Phase.IDLE ? 1 : 0;
    }

    // ------------------------------------------------------------------ actions

    private FeatureResponse now(FeatureRequest r) {
        RestartEngine e = engine;
        if (e == null) {
            return back("unavailable", true);
        }
        long seconds;
        String raw = r.form("seconds") == null ? "" : r.form("seconds").trim();
        if (raw.isEmpty()) {
            seconds = e.settings().nowSeconds();
        } else {
            try {
                seconds = Long.parseLong(raw);
            } catch (NumberFormatException ex) {
                return back("badseconds", true);
            }
        }
        if (seconds < 0 || seconds > 86_400) {
            return back("badseconds", true);
        }
        if (!nowLimiter.allow()) {
            host.audit("RESTART_REFUSED_RATE", "too many restart requests", r.user(), r.clientIp());
            return back("rate", true);
        }
        RestartEngine.Result result = e.startNow(r.user(), seconds, r.form("reason") == null ? "" : r.form("reason"));
        return custom(result);
    }

    private FeatureResponse cancel(FeatureRequest r) {
        RestartEngine e = engine;
        return e == null ? back("unavailable", true) : custom(e.cancel(r.user()));
    }

    private FeatureResponse skip(FeatureRequest r) {
        RestartEngine e = engine;
        if (e == null) {
            return back("unavailable", true);
        }
        return custom("1".equals(r.form("undo")) ? e.unskip(r.user()) : e.skipNext(r.user()));
    }

    private FeatureResponse settings(FeatureRequest r) {
        RestartEngine e = engine;
        if (e == null) {
            return back("unavailable", true);
        }
        String zone = clean(r.form("timezone"), 64);
        if (!RestartSchedule.validZone(zone)) {
            return back("badzone", true);
        }
        String marks = clean(r.form("marks"), 120);
        try {
            Countdown.parseMarks(marks.isBlank() ? RestartEngine.DEFAULT_MARKS : marks);
        } catch (IllegalArgumentException ex) {
            return custom(new RestartEngine.Result(false, ex.getMessage()));
        }
        Long titleBelow = number(r.form("title_below"), 0, 3600);
        Long quietPlayers = number(r.form("quiet_players"), 0, 10_000);
        Long quietWait = number(r.form("quiet_wait"), 1, 1440);
        Long nowSeconds = number(r.form("now_seconds"), 0, 3600);
        if (titleBelow == null || quietPlayers == null || quietWait == null || nowSeconds == null) {
            return back("badnumber", true);
        }
        String message = clean(r.form("message"), 200);
        if (message.isBlank()) {
            message = RestartEngine.DEFAULT_MESSAGE;
        }
        if (!message.contains("{time}")) {
            return back("badmessage", true);
        }
        boolean enabled = "1".equals(r.form("enabled"));
        boolean wasEnabled = host.configBoolean(RestartEngine.KEY_ENABLED, false);
        host.configSet(RestartEngine.KEY_ENABLED, enabled);
        host.configSet(RestartEngine.KEY_ZONE, zone);
        host.configSet(RestartEngine.KEY_MARKS, marks.isBlank() ? RestartEngine.DEFAULT_MARKS : Countdown.formatMarks(Countdown.parseMarks(marks)));
        host.configSet(RestartEngine.KEY_TITLE_BELOW, titleBelow);
        host.configSet(RestartEngine.KEY_QUIET, "1".equals(r.form("quiet")));
        host.configSet(RestartEngine.KEY_QUIET_PLAYERS, quietPlayers);
        host.configSet(RestartEngine.KEY_QUIET_WAIT, quietWait);
        host.configSet(RestartEngine.KEY_NOW_SECONDS, nowSeconds);
        host.configSet(RestartEngine.KEY_MESSAGE, message);
        host.audit("RESTART_SETTINGS_CHANGED", "enabled=" + enabled + " zone=" + (zone.isBlank() ? "system" : zone) + " marks="
                + host.configString(RestartEngine.KEY_MARKS, "") + " quiet=" + "1".equals(r.form("quiet")) + " quiet_players=" + quietPlayers
                + " quiet_wait_minutes=" + quietWait, r.user(), r.clientIp());
        if (enabled != wasEnabled) {
            host.notifyStaff("Scheduled restarts " + (enabled ? "switched on" : "switched off"), r.user() + " changed the restart settings.",
                    FeatureHost.Severity.INFO);
        }
        return back("saved", false);
    }

    private FeatureResponse add(FeatureRequest r) {
        RestartEngine e = engine;
        if (e == null) {
            return back("unavailable", true);
        }
        String type = r.form("type") == null ? "daily" : r.form("type");
        RestartEngine.Result result = "once".equals(type)
                ? e.addOnce(r.form("at") == null ? "" : r.form("at"), r.form("label") == null ? "" : r.form("label"), r.user())
                : e.addDaily(r.form("times") == null ? "" : r.form("times"), r.form("days") == null ? "" : r.form("days"),
                        r.form("label") == null ? "" : r.form("label"), r.user());
        return custom(result);
    }

    private FeatureResponse remove(FeatureRequest r) {
        RestartEngine e = engine;
        return e == null ? back("unavailable", true) : custom(e.removeSchedule(r.form("id") == null ? "" : r.form("id"), r.user()));
    }

    private FeatureResponse toggle(FeatureRequest r) {
        RestartEngine e = engine;
        return e == null ? back("unavailable", true)
                : custom(e.setScheduleEnabled(r.form("id") == null ? "" : r.form("id"), "1".equals(r.form("enabled")), r.user()));
    }

    // ------------------------------------------------------------------ views

    private static final Map<String, String> MESSAGES = Map.ofEntries(
            Map.entry("unavailable", "The restart scheduler is not available right now."),
            Map.entry("badseconds", "Enter the countdown in seconds, between 0 and 86400 (0 restarts at once)."),
            Map.entry("rate", "Too many restart requests in a short time. Wait a few minutes."),
            Map.entry("badzone", "That time zone is not known. Use a name like Europe/Berlin, or leave it empty for the server's zone."),
            Map.entry("badnumber", "One of the numbers is outside its range. Nothing was changed."),
            Map.entry("badmessage", "The warning text must contain {time}. Nothing was changed."),
            Map.entry("saved", "The settings were saved."),
            Map.entry("ok", "Done."));

    private FeatureResponse back(String code, boolean error) {
        return FeatureResponse.redirect(PAGE + "?m=" + code + (error ? "&e=1" : ""));
    }

    /** Free-text answer of the engine, passed to the page through a short-lived query parameter. */
    private FeatureResponse custom(RestartEngine.Result result) {
        String text = PropsFile.clean(result.message(), 300);
        return FeatureResponse.redirect(PAGE + "?t=" + java.net.URLEncoder.encode(text, java.nio.charset.StandardCharsets.UTF_8) + (result.ok() ? "" : "&e=1"));
    }

    private FeatureResponse page(FeatureRequest r) {
        RestartEngine e = engine;
        if (e == null || host == null) {
            return FeatureResponse.page("Restarts", M3.banner("info", "This page is not available right now.", "info"));
        }
        boolean admin = r.isMainAdmin();
        boolean write = r.can(WRITE);
        RestartEngine.Status s = e.status();
        RestartEngine.Settings set = e.settings();
        StringBuilder html = new StringBuilder("<div style=\"display:flex;flex-direction:column;gap:16px;max-width:980px\">");
        String code = r.query("m");
        String text = r.query("t");
        boolean err = r.query("e") != null;
        if (text != null && !text.isBlank()) {
            html.append(M3.banner(err ? "error" : "check_circle", M3.esc(PropsFile.clean(text, 300)), err ? "err" : "ok"));
        } else if (code != null && MESSAGES.containsKey(code)) {
            html.append(M3.banner(err ? "error" : "check_circle", M3.esc(MESSAGES.get(code)), err ? "err" : "ok"));
        }
        html.append(statusSection(s, write));
        if (write) {
            html.append(nowSection(set, s));
        }
        html.append(scheduleSection(s, admin));
        html.append(windowSection(admin));
        html.append(settingsSection(set, admin));
        return FeatureResponse.page("Restarts", html.append("</div>").toString());
    }

    private String statusSection(RestartEngine.Status s, boolean write) {
        StringBuilder b = new StringBuilder();
        ZoneId zone = s.zone();
        b.append("<div style=\"color:var(--onv);font-size:14px\">Scheduled restarts are ").append(s.enabled() ? "switched on" : "switched off")
                .append(". Times are shown in ").append(M3.esc(zone.toString())).append(".</div>");
        switch (s.phase()) {
            case COUNTDOWN -> b.append(M3.row("timer", "Restart in " + M3.esc(Countdown.words(s.remainingSeconds())),
                    (s.source() == RestartEngine.Source.MANUAL ? "Started by " + M3.esc(s.actor()) : "Scheduled restart")
                            + (s.forced() ? " &middot; started although players were online" : "")
                            + " &middot; at " + M3.esc(RestartConsole.format(s.targetMillis(), zone)),
                    M3.chip("Countdown", "warn"), null));
            case WAITING_QUIET -> b.append(M3.row("hourglass_top", "Waiting for a quiet moment",
                    s.players() + " players online &middot; waiting for " + s.waitedMillis() / 1000 + " s",
                    M3.chip("Waiting", "info"), null));
            default -> {
                if (s.nextMillis() > 0) {
                    b.append(M3.row("event", "Next restart: " + M3.esc(RestartConsole.format(s.nextMillis(), zone)), M3.esc(s.nextLabel())
                            + (s.nextSkipped() ? " &middot; the one before it is skipped" : ""), M3.chip(s.enabled() ? "Planned" : "Schedules are off",
                            s.enabled() ? "ok" : "neutral"), null));
                } else {
                    b.append(M3.row("event_busy", "No restart planned", s.enabled() ? "Add a schedule below." : "Scheduled restarts are off.",
                            M3.chip("None", "neutral"), null));
                }
            }
        }
        if (write) {
            StringBuilder buttons = new StringBuilder("<div style=\"display:flex;gap:8px;flex-wrap:wrap\">");
            if (s.phase() != RestartEngine.Phase.IDLE) {
                buttons.append("<form action=\"").append(PAGE).append("/cancel\" method=\"post\" style=\"margin:0\">")
                        .append(M3.button("danger", "cancel", "Cancel the restart", M3.confirm("cancel", "Cancel the restart?",
                                "Players get a message that the restart was cancelled.", "Cancel the restart", false))).append("</form>");
            }
            if (s.enabled() && (s.nextMillis() > 0 || s.nextSkipped())) {
                if (s.nextSkipped()) {
                    buttons.append("<form action=\"").append(PAGE).append("/skip\" method=\"post\" style=\"margin:0\">").append(M3.hidden("undo", "1"))
                            .append(M3.button("outline", "undo", "Do not skip", null)).append("</form>");
                } else if (s.nextMillis() > 0) {
                    buttons.append("<form action=\"").append(PAGE).append("/skip\" method=\"post\" style=\"margin:0\">")
                            .append(M3.button("outline", "skip_next", "Skip the next restart", null)).append("</form>");
                }
            }
            b.append(buttons.append("</div>"));
        }
        return M3.section("restart_alt", "Status", null, b.toString());
    }

    private String nowSection(RestartEngine.Settings set, RestartEngine.Status s) {
        StringBuilder b = new StringBuilder();
        b.append("<div style=\"color:var(--onv);font-size:14px\">Warns the players with the same messages as a scheduled restart, then restarts the server through the panel's restart function. The guardrails of the Intelligence page apply.</div>");
        b.append("<form action=\"").append(PAGE).append("/now\" method=\"post\" style=\"display:flex;flex-direction:column;gap:12px;margin:0\">")
                .append(M3.field("Countdown in seconds (0 = at once)", "<input name=\"seconds\" inputmode=\"numeric\" pattern=\"[0-9]*\" value=\"" + set.nowSeconds() + "\">", "var(--scl)"))
                .append(M3.field("Reason (audit log)", "<input name=\"reason\" maxlength=\"200\" autocomplete=\"off\">", "var(--scl)"))
                .append("<div>").append(M3.button("filled", "restart_alt", "Start the countdown", s.phase() != RestartEngine.Phase.IDLE ? "disabled" : M3.confirm("restart_alt",
                        "Restart the server?", "Players are warned, then the server restarts.", "Start the countdown", true)))
                .append("</div></form>");
        return M3.section("play_circle", "Restart with a countdown", null, b.toString());
    }

    private String scheduleSection(RestartEngine.Status s, boolean admin) {
        StringBuilder b = new StringBuilder();
        List<RestartSchedule.Entry> entries = s.schedules();
        if (entries.isEmpty()) {
            b.append(M3.empty("event_repeat", "No schedules", admin ? "Add one below." : "Only the main admin can add schedules."));
        }
        for (RestartSchedule.Entry e : entries) {
            StringBuilder trailing = new StringBuilder("<span style=\"display:flex;gap:6px;align-items:center\">");
            trailing.append(M3.chip(e.enabled() ? "On" : "Off", e.enabled() ? "ok" : "neutral"));
            if (admin) {
                trailing.append("<form action=\"").append(PAGE).append("/toggle\" method=\"post\" style=\"margin:0\">").append(M3.hidden("id", e.id()))
                        .append(M3.hidden("enabled", e.enabled() ? "0" : "1")).append(M3.button("outline", e.enabled() ? "toggle_off" : "toggle_on",
                                e.enabled() ? "Switch off" : "Switch on", null)).append("</form>")
                        .append("<form action=\"").append(PAGE).append("/remove\" method=\"post\" style=\"margin:0\">").append(M3.hidden("id", e.id()))
                        .append(M3.button("text", "delete", "Delete", M3.confirm("delete", "Delete this schedule?", RestartSchedule.describe(e), "Delete", true)))
                        .append("</form>");
            }
            trailing.append("</span>");
            b.append(M3.row(e.kind() == RestartSchedule.Kind.ONCE ? "event" : "event_repeat", M3.esc(RestartSchedule.describe(e)),
                    e.label().isBlank() ? null : M3.esc(e.label()), trailing.toString(), null));
        }
        if (admin) {
            b.append("<form action=\"").append(PAGE).append("/add\" method=\"post\" style=\"display:flex;flex-direction:column;gap:10px;margin:0\">")
                    .append(M3.hidden("type", "daily"))
                    .append("<div style=\"font-weight:600\">Add a daily schedule</div>")
                    .append(M3.field("Times (for example 04:00, 16:30)", "<input name=\"times\" autocomplete=\"off\" required>", "var(--scl)"))
                    .append(M3.field("Days (empty = every day; for example mon,wed,fri or weekdays)", "<input name=\"days\" autocomplete=\"off\">", "var(--scl)"))
                    .append(M3.field("Note (optional)", "<input name=\"label\" maxlength=\"40\" autocomplete=\"off\">", "var(--scl)"))
                    .append("<div>").append(M3.button("tonal", "add", "Add daily schedule", null)).append("</div></form>");
            b.append("<form action=\"").append(PAGE).append("/add\" method=\"post\" style=\"display:flex;flex-direction:column;gap:10px;margin:0\">")
                    .append(M3.hidden("type", "once"))
                    .append("<div style=\"font-weight:600\">Add a one-off restart</div>")
                    .append(M3.field("Date and time (2026-11-01 04:00)", "<input name=\"at\" autocomplete=\"off\" required>", "var(--scl)"))
                    .append(M3.field("Note (optional)", "<input name=\"label\" maxlength=\"40\" autocomplete=\"off\">", "var(--scl)"))
                    .append("<div>").append(M3.button("tonal", "add", "Add one-off restart", null)).append("</div></form>");
        }
        return M3.section("event_repeat", "Schedules", M3.chip(entries.size() + (entries.size() == 1 ? " schedule" : " schedules"), "neutral"), b.toString());
    }

    private String windowSection(boolean admin) {
        StringBuilder b = new StringBuilder();
        b.append("<div style=\"color:var(--onv);font-size:14px\">The Intelligence page learns the quietest hour from the last sixty days of player joins. You can use it as the restart time here.</div>");
        RestartPlatform platform = fixedPlatform != null ? fixedPlatform : RestartPlatform.Holder.current();
        Optional<RestartPlatform.QuietWindow> window = platform == null ? Optional.empty() : platform.suggestedWindow();
        if (window.isPresent() && window.get().confidence() > 0 && !"UNKNOWN".equalsIgnoreCase(window.get().day())) {
            RestartPlatform.QuietWindow w = window.get();
            String day = w.day().substring(0, 1) + w.day().substring(1).toLowerCase(Locale.ROOT);
            String time = String.format(Locale.ROOT, "%02d:00", w.hour());
            StringBuilder trailing = new StringBuilder();
            if (admin) {
                trailing.append("<form action=\"").append(PAGE).append("/add\" method=\"post\" style=\"margin:0\">").append(M3.hidden("type", "daily"))
                        .append(M3.hidden("times", time)).append(M3.hidden("days", day.toLowerCase(Locale.ROOT).substring(0, 3)))
                        .append(M3.hidden("label", "Quiet window"))
                        .append(M3.button("tonal", "add", "Use as a weekly schedule", null)).append("</form>");
            }
            b.append(M3.row("bedtime", "Quietest time: " + M3.esc(day) + " around " + M3.esc(time), M3.esc(w.message()), trailing.toString(), null));
        } else {
            b.append(M3.row("bedtime", "No quiet window known yet", window.map(w -> M3.esc(w.message())).orElse("The Intelligence page needs more player sessions."), null, null));
        }
        b.append("<div>").append(M3.linkButton("outline", "open_in_new", "Open Intelligence", "/intelligence", null)).append("</div>");
        return M3.section("bedtime", "Maintenance window", null, b.toString());
    }

    private String settingsSection(RestartEngine.Settings set, boolean admin) {
        StringBuilder b = new StringBuilder();
        if (!admin) {
            b.append("<div style=\"color:var(--onv);font-size:14px\">Only the main admin can change these settings.</div>");
        }
        String dis = admin ? "" : " disabled";
        b.append("<form action=\"").append(PAGE).append("/settings\" method=\"post\" style=\"display:flex;flex-direction:column;gap:12px;margin:0\">")
                .append("<label style=\"display:flex;gap:8px;align-items:center\"><input type=\"checkbox\" name=\"enabled\" value=\"1\"").append(set.enabled() ? " checked" : "").append(dis)
                .append("> Run the scheduled restarts</label>")
                .append(M3.field("Time zone (empty = the server's zone, for example Europe/Berlin)", "<input name=\"timezone\" maxlength=\"64\" value=\""
                        + M3.esc(host.configString(RestartEngine.KEY_ZONE, "")) + "\"" + dis + ">", "var(--scl)"))
                .append(M3.field("Warnings before the restart (for example 10m,5m,1m,30s,10s,5s)", "<input name=\"marks\" maxlength=\"120\" value=\""
                        + M3.esc(Countdown.formatMarks(set.marks())) + "\"" + dis + ">", "var(--scl)"))
                .append(M3.field("Also show a title at or below (seconds)", "<input name=\"title_below\" inputmode=\"numeric\" value=\"" + set.titleBelow() + "\"" + dis + ">", "var(--scl)"))
                .append(M3.field("Warning text ({time} is replaced; & colour codes work)", "<input name=\"message\" maxlength=\"200\" value=\"" + M3.esc(set.message()) + "\"" + dis + ">", "var(--scl)"))
                .append(M3.field("Countdown of the manual restart (seconds)", "<input name=\"now_seconds\" inputmode=\"numeric\" value=\"" + set.nowSeconds() + "\"" + dis + ">", "var(--scl)"))
                .append("<label style=\"display:flex;gap:8px;align-items:center\"><input type=\"checkbox\" name=\"quiet\" value=\"1\"").append(set.quietEnabled() ? " checked" : "").append(dis)
                .append("> Wait for a quiet moment before a scheduled restart</label>")
                .append(M3.field("Quiet means at most this many players online", "<input name=\"quiet_players\" inputmode=\"numeric\" value=\"" + set.quietMaxPlayers() + "\"" + dis + ">", "var(--scl)"))
                .append(M3.field("Wait at most this many minutes, then restart anyway", "<input name=\"quiet_wait\" inputmode=\"numeric\" value=\"" + set.quietMaxWaitMinutes() + "\"" + dis + ">", "var(--scl)"));
        if (admin) {
            b.append("<div>").append(M3.button("filled", "save", "Save settings", null)).append("</div>");
        }
        b.append("</form>");
        b.append("<div style=\"font-size:13px;color:var(--onv)\">The guardrails of the Intelligence page (reason, player limit, verified backup, maintenance hours, dual control) are checked for the action \"restart\": "
                + "for a manual restart when you start the countdown, for a scheduled one at the moment of the restart. A scheduled restart that a guardrail refuses is skipped and the staff are told.</div>");
        return M3.section("tune", "Settings", null, b.toString());
    }

    private String card() {
        RestartEngine e = engine;
        if (e == null) {
            return "<div style=\"color:var(--onv);font-size:14px\">Not available.</div>";
        }
        RestartEngine.Status s = e.status();
        String main;
        String sub;
        switch (s.phase()) {
            case COUNTDOWN -> {
                main = "Restart in " + Countdown.words(s.remainingSeconds());
                sub = s.source() == RestartEngine.Source.MANUAL ? "Started by " + s.actor() : "Scheduled restart";
            }
            case WAITING_QUIET -> {
                main = "Waiting for a quiet moment";
                sub = s.players() + " players online";
            }
            default -> {
                if (s.nextMillis() > 0 && s.enabled()) {
                    main = RestartConsole.format(s.nextMillis(), s.zone());
                    sub = s.nextLabel() + (s.nextSkipped() ? " (one skipped)" : "");
                } else {
                    main = s.enabled() ? "No restart planned" : "Scheduled restarts are off";
                    sub = "";
                }
            }
        }
        return "<div style=\"display:flex;flex-direction:column;gap:6px\"><div style=\"font-size:20px;font-weight:600\">" + M3.esc(main) + "</div>"
                + (sub.isEmpty() ? "" : "<div style=\"color:var(--onv);font-size:14px\">" + M3.esc(sub) + "</div>")
                + "<div>" + M3.linkButton("text", "arrow_forward", "Open restarts", PAGE, null) + "</div></div>";
    }

    private String statusJson() {
        RestartEngine e = engine;
        if (e == null) {
            return "{\"available\":false}";
        }
        RestartEngine.Status s = e.status();
        return "{\"available\":true,\"enabled\":" + s.enabled() + ",\"phase\":\"" + s.phase() + "\",\"remainingSeconds\":" + s.remainingSeconds()
                + ",\"source\":" + (s.source() == null ? "null" : "\"" + s.source() + "\"") + ",\"nextRestartMillis\":" + s.nextMillis()
                + ",\"nextSkipped\":" + s.nextSkipped() + ",\"timezone\":" + FeatureResponse.quote(s.zone().toString()) + ",\"schedules\":" + s.schedules().size() + "}";
    }

    private static String clean(String value, int max) {
        return PropsFile.clean(value, max);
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
            "Restarts", "Next restart", "Open restarts", "Status", "Restart with a countdown", "Schedules", "Maintenance window", "Settings",
            "Cancel the restart", "Cancel the restart?", "Players get a message that the restart was cancelled.", "Skip the next restart", "Do not skip",
            "Start the countdown", "Restart the server?", "Players are warned, then the server restarts.", "Countdown in seconds (0 = at once)", "Reason (audit log)",
            "Switch off", "Switch on", "Delete", "Delete this schedule?", "On", "Off", "No schedules", "Add one below.", "Only the main admin can add schedules.",
            "Add a daily schedule", "Add a one-off restart", "Times (for example 04:00, 16:30)", "Days (empty = every day; for example mon,wed,fri or weekdays)",
            "Note (optional)", "Add daily schedule", "Add one-off restart", "Date and time (2026-11-01 04:00)", "Use as a weekly schedule", "Open Intelligence",
            "No quiet window known yet", "The Intelligence page needs more player sessions.", "Only the main admin can change these settings.",
            "Run the scheduled restarts", "Time zone (empty = the server's zone, for example Europe/Berlin)", "Warnings before the restart (for example 10m,5m,1m,30s,10s,5s)",
            "Also show a title at or below (seconds)", "Warning text ({time} is replaced; & colour codes work)", "Countdown of the manual restart (seconds)",
            "Wait for a quiet moment before a scheduled restart", "Quiet means at most this many players online", "Wait at most this many minutes, then restart anyway",
            "Save settings", "Countdown", "Waiting", "Planned", "Schedules are off", "None", "Quiet window",
            "Warns the players with the same messages as a scheduled restart, then restarts the server through the panel's restart function. The guardrails of the Intelligence page apply.",
            "The Intelligence page learns the quietest hour from the last sixty days of player joins. You can use it as the restart time here.",
            "The guardrails of the Intelligence page (reason, player limit, verified backup, maintenance hours, dual control) are checked for the action \"restart\": for a manual restart when you start the countdown, for a scheduled one at the moment of the restart. A scheduled restart that a guardrail refuses is skipped and the staff are told.",
            "This page is not available right now.", "N schedule(s)", "Restart in N minutes", "Started by ...", "Scheduled restart", "Waiting for a quiet moment",
            "No restart planned", "Scheduled restarts are off", "Next restart: ...", "Quietest time: ... around ...", "Not available."));

    static {
        TEXTS.addAll(MESSAGES.values());
    }
}
