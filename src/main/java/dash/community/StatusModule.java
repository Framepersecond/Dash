package dash.community;

import dash.community.Incidents.Incident;
import dash.community.StatusView.Settings;
import dash.community.StatusView.Snapshot;
import dash.feature.FeatureHost;
import dash.feature.FeatureModule;
import dash.feature.FeatureRequest;
import dash.feature.FeatureResponse;
import dash.feature.PublicModule;
import dash.feature.PublicSite;
import dash.maintenance.MaintenanceEngine;
import dash.ops.PropsFile;
import dash.restart.RestartEngine;
import dash.web.M3;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Properties;
import java.util.function.LongSupplier;
import java.util.function.Supplier;

/**
 * "Status page": a public page (default {@code /status}, no login) with the real state of the server: online / maintenance /
 * restart soon, player count (optional), a performance band (optional), uptime over 24 hours, 7 and 30 days from a persisted
 * one-minute history, recent incidents (staff-written plus automatic ones from restarts, maintenance mode, outages and the
 * Autopilot) and the next planned restart. Every widget is opt-in, the page is OFF by default and shows no names, no
 * addresses and no versions. {@code /status.json} is the same data for machines, {@code /status/badge.svg} an embeddable badge.
 * Staff manage the settings (main admin) and the incidents on {@code /community-status}. Platform free.
 *
 * <p>A fully stopped server cannot answer; the panel is part of the server process. The module therefore writes a small
 * heartbeat file ({@code heartbeat.json}, last-seen time) that NeoDash or any reverse proxy page can read. Missing minutes
 * after a crash show up as downtime in the history and as an automatic incident after the next start.
 */
public final class StatusModule implements FeatureModule, PublicModule {
    public static final String ID = "community-status";
    public static final String READ = "dash.web.status.read";
    public static final String WRITE = "dash.web.status.write";
    static final String PAGE = "/community-status";
    private static final String P = Settings.P;
    private static final long CACHE_MILLIS = 15_000L;
    private static final long PLANNED_GAP_MINUTES = 15;

    private final LongSupplier clock;
    private final Supplier<CommunityPlatform> platform;
    private final KeyedLimiter viewLimiter;
    private volatile FeatureHost host;
    private volatile Incidents incidents;
    private Uptime history = new Uptime();
    private volatile Path dir;
    private volatile Snapshot cached;
    private volatile long cachedAt;
    private volatile Settings cachedSettings;
    private int ticks;

    public StatusModule() {
        this(System::currentTimeMillis, CommunityPlatform.Holder::current);
    }

    public StatusModule(LongSupplier clock, Supplier<CommunityPlatform> platform) {
        this.clock = clock;
        this.platform = platform;
        this.viewLimiter = new KeyedLimiter(60, 60_000L, 5_000, clock);
    }

    @Override
    public String id() {
        return ID;
    }

    @Override
    public String displayName() {
        return "Status page";
    }

    public Incidents incidents() {
        return incidents;
    }

    // ------------------------------------------------------------------ lifecycle

    @Override
    public void onEnable(FeatureHost host) {
        this.host = host;
        this.dir = host.moduleDataDir(ID);
        this.incidents = new Incidents(dir.resolve("incidents.txt"));
        synchronized (this) {
            this.history = Uptime.load(dir.resolve("uptime.dat"));
            long now = clock.getAsLong();
            long nowMinute = Uptime.minuteOf(now);
            Properties state = PropsFile.load(dir.resolve("state.properties"));
            long lastBeat = Lines.num(state.getProperty("last-beat", "0"), 0);
            boolean clean = state.getProperty("clean-shutdown-at") != null;
            boolean hadHistory = history.hasData();
            long gapMinutes = hadHistory ? nowMinute - history.latestMinute() - 1 : 0;
            history.fillGap(nowMinute, clean, PLANNED_GAP_MINUTES);
            if (hadHistory && !clean && gapMinutes >= 3 && lastBeat > 0 && autoIncidents()) {
                incidents.addResolved("outage", "Server was unavailable",
                        "The server was not reachable for about " + gapMinutes + " minutes and is back.", Incidents.Impact.MAJOR, lastBeat, now);
            }
            state.remove("clean-shutdown-at");
            PropsFile.save(dir.resolve("state.properties"), state);
        }
        tick();
    }

    @Override
    public void onDisable() {
        Path d = dir;
        if (d == null) {
            return;
        }
        synchronized (this) {
            history.save(d.resolve("uptime.dat"));
            Properties state = PropsFile.load(d.resolve("state.properties"));
            state.setProperty("clean-shutdown-at", Long.toString(clock.getAsLong()));
            PropsFile.save(d.resolve("state.properties"), state);
        }
    }

    @Override
    public List<BackgroundJob> backgroundJobs() {
        return List.of(new BackgroundJob("status-heartbeat", 60_000L, 60_000L, h -> tick()));
    }

    /** One minute step: samples the history, keeps the automatic incidents in step, writes the heartbeat. Public for tests. */
    public void tick() {
        Path d = dir;
        Incidents inc = incidents;
        if (d == null || inc == null) {
            return;
        }
        long now = clock.getAsLong();
        MaintenanceEngine maintenance = MaintenanceEngine.Holder.current();
        RestartEngine restart = RestartEngine.Holder.current();
        boolean maintenanceOn = maintenance != null && maintenance.active();
        boolean countdown = false;
        if (restart != null) {
            try {
                countdown = restart.status().phase() == RestartEngine.Phase.COUNTDOWN;
            } catch (RuntimeException ignored) {
                // status only
            }
        }
        boolean save;
        synchronized (this) {
            history.record(Uptime.minuteOf(now), maintenanceOn ? Uptime.PLANNED : Uptime.UP);
            save = ++ticks % 5 == 0;
            if (save) {
                history.save(d.resolve("uptime.dat"));
            }
        }
        if (autoIncidents()) {
            if (maintenanceOn) {
                inc.openAuto("maintenance", "Maintenance", "The server is in maintenance mode. Only staff can join right now.", Incidents.Impact.MAINTENANCE, now);
            } else {
                inc.resolveAuto("maintenance", now);
            }
            if (countdown) {
                inc.openAuto("restart", "Server restart", "The server restarts and will be back in a few minutes.", Incidents.Impact.MAINTENANCE, now);
            } else {
                inc.resolveAuto("restart", now);
            }
            autopilotIncidents(d, inc, now);
        }
        Properties state = PropsFile.load(d.resolve("state.properties"));
        state.setProperty("last-beat", Long.toString(now));
        PropsFile.save(d.resolve("state.properties"), state);
        Lines.write(d.resolve("heartbeat.json"), List.of("{\"lastSeenMillis\":" + now + ",\"status\":\"" + (maintenanceOn ? "maintenance" : "online") + "\"}"));
    }

    private void autopilotIncidents(Path d, Incidents inc, long now) {
        CommunityPlatform p = platform.get();
        if (p == null) {
            return;
        }
        Properties state = PropsFile.load(d.resolve("state.properties"));
        long seen = Lines.num(state.getProperty("autopilot-seen", "0"), 0);
        if (seen == 0) {
            seen = now; // the first run starts "from now" so old actions do not flood the page
        }
        long newest = seen;
        int added = 0;
        List<CommunityPlatform.AutopilotEvent> events = new ArrayList<>(p.autopilotEvents(seen));
        events.sort(java.util.Comparator.comparingLong(CommunityPlatform.AutopilotEvent::atMillis));
        for (CommunityPlatform.AutopilotEvent e : events) {
            if (e.atMillis() <= seen || added >= 5) {
                continue;
            }
            inc.addResolved("autopilot", e.failed() ? "Automatic repair did not succeed" : "Automatic repair",
                    e.failed() ? "The server noticed a problem and tried to repair it, but that did not work. Staff were told."
                            : "The server noticed a problem and repaired it by itself.",
                    e.failed() ? Incidents.Impact.MINOR : Incidents.Impact.NONE, e.atMillis(), e.atMillis());
            newest = Math.max(newest, e.atMillis());
            added++;
        }
        state.setProperty("autopilot-seen", Long.toString(newest));
        PropsFile.save(d.resolve("state.properties"), state);
    }

    // ------------------------------------------------------------------ settings

    public Settings settings() {
        FeatureHost h = host;
        if (h == null) {
            return Settings.defaults();
        }
        Settings d = Settings.defaults();
        return new Settings(h.configBoolean(P + "enabled", false), NameRules.line(h.configString(P + "name", d.name()), 60).isEmpty() ? d.name()
                : NameRules.line(h.configString(P + "name", d.name()), 60),
                h.configBoolean(P + "w.players", d.players()), h.configBoolean(P + "w.max-players", d.maxPlayers()), h.configBoolean(P + "w.tps", d.tps()),
                h.configBoolean(P + "w.tps-numbers", d.tpsNumbers()), h.configBoolean(P + "w.uptime", d.uptime()),
                h.configBoolean(P + "w.incidents", d.incidents()), h.configBoolean(P + "w.maintenance", d.maintenance()),
                h.configBoolean(P + "w.badge", d.badge()), (int) Math.max(1, Math.min(90, h.configLong(P + "keep-days", d.keepDays()))));
    }

    private boolean autoIncidents() {
        FeatureHost h = host;
        return h == null || h.configBoolean(P + "auto-incidents", true);
    }

    public String basePath() {
        FeatureHost h = host;
        return PublicModule.resolvePath(h == null ? "" : h.configString(P + "path", ""), "/status");
    }

    // ------------------------------------------------------------------ public side

    @Override
    public List<PublicRoute> publicRoutes() {
        return List.of(PublicRoute.get("path", "/status", () -> settings().enabled(), this::publicPage).withTitle("Server status"));
    }

    private FeatureResponse publicPage(FeatureRequest r) {
        Settings set = settings();
        if (!set.enabled()) {
            return notFound();
        }
        if (!viewLimiter.allow("view|" + r.clientIp())) {
            return FeatureResponse.text("Too many requests").withStatus(429).withHeader("Retry-After", "30");
        }
        String base = basePath();
        String rest = r.path().length() >= base.length() ? r.path().substring(base.length()) : "?";
        Snapshot s = snapshot(set);
        return switch (rest) {
            case "" -> FeatureResponse.html(StatusView.html(s, set, PublicSite.absolute(host, base + ".json"), PublicSite.absolute(host, base + "/badge.svg"))).withHeader("Cache-Control", "public, max-age=15");
            case ".json" -> FeatureResponse.json(StatusView.json(s, set)).withHeader("Cache-Control", "public, max-age=30");
            case "/badge.svg" -> set.badge()
                    ? FeatureResponse.svg(StatusView.badge(s, set, r.query("type"))).withHeader("Cache-Control", "public, max-age=30")
                    : notFound();
            default -> notFound();
        };
    }

    private static FeatureResponse notFound() {
        return FeatureResponse.text("Not found").withStatus(404);
    }

    /** The values of the page, rebuilt at most every 15 seconds. */
    public Snapshot snapshot(Settings set) {
        long now = clock.getAsLong();
        Snapshot c = cached;
        if (c != null && now - cachedAt < CACHE_MILLIS && set.equals(cachedSettings)) {
            return c;
        }
        Snapshot fresh = build(set, now);
        cached = fresh;
        cachedAt = now;
        cachedSettings = set;
        return fresh;
    }

    private Snapshot build(Settings set, long now) {
        CommunityPlatform p = platform.get();
        MaintenanceEngine maintenance = MaintenanceEngine.Holder.current();
        RestartEngine restart = RestartEngine.Holder.current();
        boolean maint = maintenance != null && maintenance.active();
        long nextRestart = 0;
        boolean countdown = false;
        if (restart != null) {
            try {
                RestartEngine.Status rs = restart.status();
                countdown = rs.phase() == RestartEngine.Phase.COUNTDOWN;
                nextRestart = rs.enabled() && !rs.nextSkipped() && rs.nextMillis() > now ? rs.nextMillis() : 0;
                if (countdown && rs.targetMillis() > 0) {
                    nextRestart = rs.targetMillis();
                }
            } catch (RuntimeException ignored) {
                // status only
            }
        }
        StatusView.State state = maint ? StatusView.State.MAINTENANCE : countdown ? StatusView.State.RESTARTING : StatusView.State.ONLINE;
        int players = -1;
        int max = -1;
        StatusView.Band band = null;
        double tps = Double.NaN;
        if (p != null) {
            if (set.players()) {
                players = Math.max(0, p.onlinePlayers());
                max = p.maxPlayers();
            }
            if (set.tps()) {
                tps = p.tps();
                band = Double.isNaN(tps) ? null : StatusView.Band.of(tps);
            }
        }
        Double u24 = null;
        Double u7 = null;
        Double u30 = null;
        List<Double> bars = List.of();
        List<Uptime.Day> days = List.of();
        if (set.uptime()) {
            synchronized (this) {
                long minute = Uptime.minuteOf(now);
                u24 = history.percent(minute, 1440);
                u7 = history.percent(minute, 7 * 1440);
                u30 = history.percent(minute, 30 * 1440);
                bars = history.dailyBars(minute, 30);
                days = history.days(minute, 30);
            }
        }
        Incidents inc = incidents;
        List<Incident> list = set.incidents() && inc != null ? inc.visible(now, set.keepDays(), 20) : List.of();
        // Incident counts per day come only from the incidents this page shows anyway (never hidden or older ones).
        List<StatusView.DayBar> dayBars = StatusView.dayBars(days, set.incidents() ? list : null, now);
        return new Snapshot(now, set.name(), state, players, max, band, tps, u24, u7, u30, bars, list, maint, set.maintenance() ? nextRestart : 0, now, dayBars);
    }

    /** The 30-day strip for staff pages: every incident counts and the tooltips carry the down and maintenance minutes. */
    public String staffStrip() {
        long now = clock.getAsLong();
        List<Uptime.Day> days;
        Double u30;
        synchronized (this) {
            long minute = Uptime.minuteOf(now);
            days = history.days(minute, 30);
            u30 = history.percent(minute, 30 * 1440);
        }
        Incidents inc = incidents;
        List<StatusView.DayBar> bars = StatusView.dayBars(days, inc == null ? List.of() : inc.all(), now);
        if (bars.stream().noneMatch(d -> d.percent() >= 0 || d.plannedMinutes() > 0)) {
            return "<div style=\"color:var(--onv);font-size:14px\">No uptime data yet. The history fills up minute by minute while the server runs.</div>";
        }
        return StatusView.strip(bars, u30, true);
    }

    // ------------------------------------------------------------------ staff side

    @Override
    public List<Route> routes() {
        return List.of(
                Route.get(PAGE, READ, this::adminPage),
                Route.post(PAGE + "/settings", WRITE, this::saveSettings).adminOnly(),
                Route.post(PAGE + "/site", WRITE, this::saveSite).adminOnly(),
                Route.post(PAGE + "/incident", WRITE, this::createIncident),
                Route.post(PAGE + "/incident-save", WRITE, this::saveIncident),
                Route.post(PAGE + "/incident-resolve", WRITE, this::resolveIncident),
                Route.post(PAGE + "/incident-delete", WRITE, this::deleteIncident));
    }

    @Override
    public List<DashboardCard> dashboardCards() {
        return List.of(new DashboardCard("public-website", "Public website", "public", READ,
                () -> PublicSiteUi.dashboardCard(PublicSite.of(host), host != null && host.configBoolean("public-site.card-hidden", false))),
                new DashboardCard("uptime", "Uptime", "insights", READ, () -> staffStrip()
                        + "<div style=\"margin-top:8px\">" + M3.linkButton("text", "arrow_forward", "Status page", PAGE, null) + "</div>"));
    }

    @Override
    public List<NavItem> navItems() {
        return List.of(NavItem.of("Status page", PAGE, "monitor_heart", READ).inGroup("Community").withBadge(() -> {
            Incidents inc = incidents;
            return inc == null ? 0 : (int) inc.all().stream().filter(i -> !i.auto() && i.status().open()).count();
        }));
    }

    @Override
    public List<ApiEndpoint> apiEndpoints() {
        return List.of(ApiEndpoint.get("incidents", READ, r -> FeatureResponse.json(incidentsJson())));
    }

    private String incidentsJson() {
        Incidents inc = incidents;
        List<Object> list = new ArrayList<>();
        if (inc != null) {
            for (Incident i : inc.all()) {
                list.add(dash.mcp.McpJson.obj("id", i.id(), "title", i.title(), "status", i.status().name().toLowerCase(Locale.ROOT),
                        "impact", i.impact().name().toLowerCase(Locale.ROOT), "auto", i.auto(), "createdAt", i.createdAt(), "resolvedAt", i.resolvedAt()));
            }
        }
        return dash.mcp.McpJson.write(dash.mcp.McpJson.obj("incidents", list));
    }

    private FeatureResponse saveSettings(FeatureRequest r) {
        FeatureHost h = host;
        boolean on = "1".equals(r.form("enabled"));
        String name = NameRules.line(r.form("name"), 60);
        h.configSet(P + "enabled", on);
        h.configSet(P + "name", name.isEmpty() ? "Server" : name);
        h.configSet(P + "w.players", "1".equals(r.form("w_players")));
        h.configSet(P + "w.max-players", "1".equals(r.form("w_max")));
        h.configSet(P + "w.tps", "1".equals(r.form("w_tps")));
        h.configSet(P + "w.tps-numbers", "1".equals(r.form("w_tpsn")));
        h.configSet(P + "w.uptime", "1".equals(r.form("w_uptime")));
        h.configSet(P + "w.incidents", "1".equals(r.form("w_incidents")));
        h.configSet(P + "w.maintenance", "1".equals(r.form("w_maintenance")));
        h.configSet(P + "w.badge", "1".equals(r.form("w_badge")));
        h.configSet(P + "auto-incidents", "1".equals(r.form("auto")));
        h.configSet(P + "keep-days", Long.parseLong(AdminUi.number(r, "keep_days", 1, 90, 14)));
        cached = null;
        h.audit("STATUS_SETTINGS_CHANGED", "enabled=" + on, r.user(), r.clientIp());
        return AdminUi.back(PAGE, "The settings were saved.", false);
    }

    private FeatureResponse saveSite(FeatureRequest r) {
        PublicSite site = PublicSite.of(host);
        if (site == null) {
            return AdminUi.back(PAGE, "The public website is not available on this server.", true);
        }
        java.util.Map<String, String> paths = new java.util.LinkedHashMap<>();
        for (PublicSite.Page page : site.pages()) {
            paths.put(page.key(), r.form(PublicSiteUi.pathField(page)));
        }
        PublicSite.Result res = site.save("1".equals(r.form("site_enabled")), r.form("site_port"), r.form("site_bind"), "1".equals(r.form("site_also_panel")),
                r.form("site_title"), r.form("site_tagline"), r.form("site_base_url"), paths);
        if (res.ok()) {
            host.audit("PUBLIC_SITE_SETTINGS_CHANGED", "enabled=" + site.settings().enabled(), r.user(), r.clientIp());
            cached = null;
        }
        return AdminUi.back(PAGE, res.message(), !res.ok());
    }

    private FeatureResponse createIncident(FeatureRequest r) {
        Incidents.Result res = incidents.create(r.form("title"), r.form("text"), r.form("impact"), r.user(), clock.getAsLong());
        if (res.ok()) {
            host.audit("STATUS_INCIDENT_CREATED", "id=" + res.id(), r.user(), r.clientIp());
            cached = null;
        }
        return AdminUi.back(PAGE, res.message(), !res.ok());
    }

    private FeatureResponse saveIncident(FeatureRequest r) {
        Incidents.Result res = incidents.update(r.form("id"), r.form("title"), r.form("text"), r.form("status"), r.form("impact"), clock.getAsLong());
        if (res.ok()) {
            host.audit("STATUS_INCIDENT_UPDATED", "id=" + res.id(), r.user(), r.clientIp());
            cached = null;
        }
        return AdminUi.back(PAGE, res.message(), !res.ok());
    }

    private FeatureResponse resolveIncident(FeatureRequest r) {
        Incidents.Result res = incidents.resolve(r.form("id"), clock.getAsLong());
        if (res.ok()) {
            host.audit("STATUS_INCIDENT_RESOLVED", "id=" + res.id(), r.user(), r.clientIp());
            cached = null;
        }
        return AdminUi.back(PAGE, res.message(), !res.ok());
    }

    private FeatureResponse deleteIncident(FeatureRequest r) {
        Incidents.Result res = incidents.delete(r.form("id"));
        if (res.ok()) {
            host.audit("STATUS_INCIDENT_DELETED", "id=" + res.id(), r.user(), r.clientIp());
            cached = null;
        }
        return AdminUi.back(PAGE, res.message(), !res.ok());
    }

    private FeatureResponse adminPage(FeatureRequest r) {
        if (host == null || incidents == null) {
            return FeatureResponse.page("Status page", M3.banner("info", "This page is not available right now.", "info"));
        }
        boolean admin = r.isMainAdmin();
        boolean write = r.can(WRITE);
        Settings set = settings();
        StringBuilder html = new StringBuilder("<div style=\"display:flex;flex-direction:column;gap:16px;max-width:960px\">");
        html.append(AdminUi.notice(r));
        String base = basePath();
        html.append(M3.section("monitor_heart", "Public status page", set.enabled() ? M3.chip("On", "ok") : M3.chip("Off", "neutral"),
                "<div style=\"color:var(--onv);font-size:14px\">" + (set.enabled() ? "Visible to everybody (no sign-in) at <b>" + M3.esc(base) + "</b>, as JSON at <b>" + M3.esc(base + ".json")
                        + "</b>" + (set.badge() ? " and as a badge at <b>" + M3.esc(base + "/badge.svg") + "</b>" : "") + "."
                        : "The page is switched off. Nobody can see it until the main admin turns it on below.")
                        + " The page shows no player names, no addresses and no version numbers.</div>" + PublicSiteUi.urlRow(PublicSite.of(host), ID + "|path")));
        html.append(M3.section("insights", "Uptime", null, staffStrip()));
        html.append(M3.section("campaign", "New incident", null, newIncidentForm(write)));
        html.append(M3.section("report", "Incidents", null, incidentList(write)));
        PublicSite site = PublicSite.of(host);
        if (site != null) {
            html.append("<div id=\"public-website\">").append(M3.section("public", "Public website", site.settings().enabled() ? M3.chip("On", "ok") : M3.chip("Off", "neutral"),
                    PublicSiteUi.urlRows(site) + PublicSiteUi.settingsForm(site, PAGE + "/site", admin))).append("</div>");
        }
        html.append(M3.section("tune", "Settings", null, settingsForm(set, admin)));
        return FeatureResponse.page("Status page", html.append("</div>").toString());
    }

    private String newIncidentForm(boolean write) {
        if (!write) {
            return "<div style=\"color:var(--onv)\">You need the permission dash.web.status.write to write incidents.</div>";
        }
        return AdminUi.formOpen(PAGE + "/incident")
                + AdminUi.input("title", "Title (shown to the public)", "", Incidents.MAX_TITLE, false)
                + AdminUi.area("text", "Text (shown to the public)", "", Incidents.MAX_TEXT, 3, false)
                + AdminUi.select("impact", "Impact", new String[][] {{"minor", "Minor"}, {"major", "Major"}, {"maintenance", "Maintenance"}, {"none", "Information"}}, "minor", false)
                + "<div>" + M3.button("filled", "add", "Publish incident", null) + "</div></form>";
    }

    private String incidentList(boolean write) {
        List<Incident> all = incidents.all();
        if (all.isEmpty()) {
            return M3.empty("check_circle", "No incidents", "Automatic incidents appear here when the server restarts, goes into maintenance or was unavailable.");
        }
        StringBuilder b = new StringBuilder("<div style=\"display:flex;flex-direction:column;gap:12px\">");
        int shown = 0;
        for (Incident i : all) {
            if (shown++ >= 40) {
                break;
            }
            b.append("<div style=\"background:var(--bg);border-radius:20px;padding:14px 16px;display:flex;flex-direction:column;gap:10px\">")
                    .append("<div style=\"display:flex;gap:8px;align-items:center;flex-wrap:wrap\">")
                    .append(i.status().open() ? M3.chip(StatusView.statusLabel(i.status()), "warn") : M3.chip("Resolved", "ok"))
                    .append(i.auto() ? M3.chip("Automatic", "info") : "")
                    .append("<span style=\"font-size:12px;color:var(--onv)\">").append(M3.esc(AdminUi.stamp(i.createdAt()))).append(i.resolvedAt() > 0 ? " - " + M3.esc(AdminUi.stamp(i.resolvedAt())) : "")
                    .append("</span></div>");
            if (!write) {
                b.append("<div style=\"font-weight:600;overflow-wrap:anywhere\">").append(M3.esc(i.title())).append("</div>").append(PublicUi.multiline(i.text()));
            } else {
                b.append(AdminUi.formOpen(PAGE + "/incident-save")).append(M3.hidden("id", i.id()))
                        .append(AdminUi.input("title", "Title", i.title(), Incidents.MAX_TITLE, false))
                        .append(AdminUi.area("text", "Text", i.text(), Incidents.MAX_TEXT, 2, false))
                        .append("<div style=\"display:grid;grid-template-columns:repeat(auto-fit,minmax(180px,1fr));gap:12px\">")
                        .append(AdminUi.select("status", "Status", new String[][] {{"investigating", "Investigating"}, {"identified", "Identified"}, {"monitoring", "Monitoring"}, {"resolved", "Resolved"}},
                                i.status().name().toLowerCase(Locale.ROOT), false))
                        .append(AdminUi.select("impact", "Impact", new String[][] {{"none", "Information"}, {"minor", "Minor"}, {"major", "Major"}, {"maintenance", "Maintenance"}},
                                i.impact().name().toLowerCase(Locale.ROOT), false)).append("</div>")
                        .append("<div style=\"display:flex;gap:8px;flex-wrap:wrap\">").append(M3.button("filled", "save", "Save", null))
                        .append(i.status().open() ? M3.button("tonal", "task_alt", "Resolve", "formaction=\"" + PAGE + "/incident-resolve\"") : "")
                        .append(M3.button("danger", "delete", "Delete", "formaction=\"" + PAGE + "/incident-delete\" " + M3.confirm("delete", "Delete this incident?", "It disappears from the public page.", "Delete", true)))
                        .append("</div></form>");
            }
            b.append("</div>");
        }
        return b.append("</div>").toString();
    }

    private String settingsForm(Settings set, boolean admin) {
        boolean dis = !admin;
        StringBuilder b = new StringBuilder();
        if (dis) {
            b.append("<div style=\"color:var(--onv);font-size:14px\">Only the main admin can change these settings.</div>");
        }
        b.append(AdminUi.formOpen(PAGE + "/settings"))
                .append(AdminUi.checkbox("enabled", "Show the public status page", set.enabled(), dis))
                .append(AdminUi.input("name", "Name shown on the page", set.name(), 60, dis))
                .append("<div style=\"font-weight:600\">Widgets (everything is opt-in)</div>")
                .append(AdminUi.checkbox("w_players", "Number of players online", set.players(), dis))
                .append(AdminUi.checkbox("w_max", "... and the maximum", set.maxPlayers(), dis))
                .append(AdminUi.checkbox("w_tps", "Performance band (smooth / slightly slow / lagging)", set.tps(), dis))
                .append(AdminUi.checkbox("w_tpsn", "... with the TPS number", set.tpsNumbers(), dis))
                .append(AdminUi.checkbox("w_uptime", "Uptime over 24 hours, 7 and 30 days", set.uptime(), dis))
                .append(AdminUi.checkbox("w_incidents", "Incidents", set.incidents(), dis))
                .append(AdminUi.checkbox("w_maintenance", "Maintenance mode and the next planned restart", set.maintenance(), dis))
                .append(AdminUi.checkbox("w_badge", "Embeddable badge (SVG)", set.badge(), dis))
                .append(AdminUi.checkbox("auto", "Create incidents automatically (restart, maintenance, outage, Autopilot)", autoIncidents(), dis))
                .append(AdminUi.input("keep_days", "Show resolved incidents for (days)", Integer.toString(set.keepDays()), 3, dis));
        if (admin) {
            b.append("<div>").append(M3.button("filled", "save", "Save settings", null)).append("</div>");
        }
        return b.append("</form>").toString();
    }

    @Override
    public List<SettingsSection> settingsSections() {
        return List.of(new SettingsSection("status", "Status page", "monitor_heart", READ,
                () -> "<div style=\"display:flex;flex-direction:column;gap:8px\"><div>The public status page is "
                        + (settings().enabled() ? "<b>on</b>" : "<b>off</b>") + ".</div>" + M3.linkButton("tonal", "arrow_forward", "Open the status page settings", PAGE, null) + "</div>"));
    }

    @Override
    public List<String> translations() {
        return CommunityTexts.with(java.util.stream.Stream.concat(TEXTS.stream(), PublicSiteUi.TEXTS.stream()).toList());
    }

    static final List<String> TEXTS = List.of(
            "Status page", "Public status page", "New incident", "Incidents", "Settings", "On", "Off", "Publish incident", "Title (shown to the public)",
            "Text (shown to the public)", "Impact", "Minor", "Major", "Maintenance", "Information", "Status", "Investigating", "Identified", "Monitoring", "Resolved",
            "Automatic", "Save", "Resolve", "Delete", "Delete this incident?", "It disappears from the public page.", "Save settings",
            "Only the main admin can change these settings.", "Show the public status page", "Name shown on the page",
            "Widgets (everything is opt-in)", "Number of players online", "... and the maximum",
            "Performance band (smooth / slightly slow / lagging)", "... with the TPS number", "Uptime over 24 hours, 7 and 30 days", "Embeddable badge (SVG)",
            "Maintenance mode and the next planned restart", "Create incidents automatically (restart, maintenance, outage, Autopilot)",
            "Show resolved incidents for (days)", "No incidents", "Automatic incidents appear here when the server restarts, goes into maintenance or was unavailable.",
            "The page is switched off. Nobody can see it until the main admin turns it on below.", "The page shows no player names, no addresses and no version numbers.",
            "You need the permission dash.web.status.write to write incidents.", "Open the status page settings", "This page is not available right now.",
            "Online", "Maintenance", "Restarting soon", "Server status", "Players online", "Performance", "Uptime 24 hours", "Uptime 7 days", "Uptime 30 days", "Last 30 days",
            "Planned restart", "Maintenance is in progress.", "Running smoothly", "Slightly slow", "Lagging", "no data yet", "JSON", "Badge",
            "Uptime", "uptime", "30 days ago", "Today", "No uptime data yet. The history fills up minute by minute while the server runs.");
}
