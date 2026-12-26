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
    /** Set the public address by hand. The role ADMIN has it through its wildcard; the main admin can switch it off for everyone else. */
    public static final String ADDRESS = "dash.web.status.address";
    public static final String ADMINS_MAY = "public-site.admins-may-edit";
    static final String PAGE = "/community-status";
    private static final String P = Settings.P;
    private static final long CACHE_MILLIS = 15_000L;
    private static final long PLANNED_GAP_MINUTES = 15;

    private static volatile StatusModule active;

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

    /**
     * What the front page of the public website shows next to the link to the status page: the mood, its headline, and the players
     * (-1 unless the owner switched that widget on). {@code null} when the status page is off.
     */
    public record Glance(StatusView.Mood mood, String label, int players, int maxPlayers, String path) {
    }

    public static Glance glance() {
        StatusModule m = active;
        if (m == null || m.host == null) {
            return null;
        }
        Settings set = m.settings();
        if (!set.enabled()) {
            return null;
        }
        Snapshot s = m.snapshot(set);
        StatusView.Mood mood = StatusView.mood(s, set);
        return new Glance(mood, StatusPage.title(mood, s.state()), set.players() ? s.players() : -1, set.players() && set.maxPlayers() ? s.maxPlayers() : -1, m.basePath());
    }

    @Override
    public void onEnable(FeatureHost host) {
        active = this;
        this.host = host;
        dash.guide.SetupAssistant.onChange(ID, () -> cached = null);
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
        if (active == this) {
            active = null;
        }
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
        return settings(host);
    }

    private static Settings settings(FeatureHost h) {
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

    /** Minutes the server was seen running in the last 24 hours and 30 days; the staff page shows "not enough data yet" when this is short. */
    public synchronized long[] runningMinutes() {
        long minute = Uptime.minuteOf(clock.getAsLong());
        return new long[] {history.runningMinutes(minute, 1440), history.runningMinutes(minute, 30 * 1440)};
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
                Route.get(PAGE + "/preview", READ, this::preview),
                Route.post(PAGE + "/settings", WRITE, dash.feature.Manage.guard(this::saveSettings)),
                Route.post(PAGE + "/site", WRITE, dash.feature.Manage.guard(this::saveSite)),
                Route.post(PAGE + "/address", ADDRESS, this::saveAddress),
                Route.post(PAGE + "/address-test", WRITE, this::testAddress).adminOnly(),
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

    static final String ADDRESS_TAB = "feature-" + ID + "-address";
    private volatile long lastAddressTest;

    /** The address players use: empty = use the detected one. */
    /** The main admin always; others with the permission unless the main admin switched that off. */
    public static boolean mayEditAddress(dash.feature.FeatureHost host, String user) {
        return user != null && !user.isBlank()
                && (host.isMainAdmin(user) || host.configBoolean(ADMINS_MAY, true) && host.hasPermission(user, ADDRESS));
    }

    private FeatureResponse saveAddress(FeatureRequest r) {
        if (!mayEditAddress(host, r.user())) {
            return FeatureResponse.redirect("/plugin-settings?msg=" + java.net.URLEncoder.encode("The main admin has reserved changing the public address.", java.nio.charset.StandardCharsets.UTF_8)
                    + "#" + ADDRESS_TAB);
        }
        String typed = r.form("address") == null ? "" : r.form("address").trim();
        String clean = dash.feature.PublicAddress.clean(typed);
        String back = "/plugin-settings?msg=";
        if (!typed.isEmpty() && clean.isEmpty()) {
            return FeatureResponse.redirect(back + java.net.URLEncoder.encode("This does not look like an address. Use the form https://paper.example.de", java.nio.charset.StandardCharsets.UTF_8) + "#" + ADDRESS_TAB);
        }
        if (r.isMainAdmin() && r.form("admins_shown") != null) {
            boolean allowed = r.form("admins_may") != null;
            if (allowed != host.configBoolean(ADMINS_MAY, true)) {
                host.configSet(ADMINS_MAY, allowed);
                host.audit("PUBLIC_ADDRESS_RIGHTS", "admins=" + allowed, r.user(), r.clientIp());
            }
            boolean setup = r.form("admins_setup") != null;
            if (setup != host.configBoolean(dash.feature.Manage.KEY, true)) {
                host.configSet(dash.feature.Manage.KEY, setup);
                host.audit("SETUP_RIGHTS", "admins=" + setup, r.user(), r.clientIp());
            }
        }
        host.configSet("public-site.base-url", clean);
        host.audit("PUBLIC_ADDRESS_CHANGED", clean.isEmpty() ? "reset to detected" : "address=" + clean, r.user(), r.clientIp());
        cached = null;
        return FeatureResponse.redirect(back + java.net.URLEncoder.encode(clean.isEmpty() ? "The address was reset to the detected one." : "The address was saved.", java.nio.charset.StandardCharsets.UTF_8)
                + "#" + ADDRESS_TAB);
    }

    /** The server asks the address itself and says what came back (JSON for the test button). */
    private FeatureResponse testAddress(FeatureRequest r) {
        long now = System.currentTimeMillis();
        if (now - lastAddressTest < 2_000) {
            return FeatureResponse.json(dash.mcp.McpJson.write(java.util.Map.of("ok", false, "message", "Please wait a moment and try again.")));
        }
        lastAddressTest = now;
        dash.feature.PublicAddress.Check result = dash.feature.PublicAddress.test(r.form("address"));
        return FeatureResponse.json(dash.mcp.McpJson.write(java.util.Map.of("ok", result.ok(), "message", result.template(), "args", java.util.List.of(result.args()))));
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
                r.form("site_title"), r.form("site_tagline"), site.settings().baseUrl(), paths);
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
        Settings set = settings();
        // the band shows everything the server knows, whatever widgets the public page shows
        Settings full = new Settings(set.enabled(), set.name(), true, true, true, true, true, true, true, set.badge(), set.keepDays());
        Snapshot snap = build(full, clock.getAsLong());
        StatusView.Mood mood = StatusView.mood(snap, full);
        return FeatureResponse.page("Status page", StatusAdminPage.render(set, snap, mood, runningMinutes(), autoIncidents(), incidents.all(), staffStrip(), PublicSite.of(host), host, basePath(),
                r.can(WRITE), dash.feature.Manage.may(r), AdminUi.notice(r)));
    }

    /**
     * The public page as it would look with the settings in the query (the form of the editor), for the live picture in the panel. {@code mood}
     * shows the page in another state with an example incident; nothing is stored or published.
     */
    /** The public page with other settings, for the preview of the setup assistant; null while the module does not run. */
    static String sample(FeatureHost with) {
        StatusModule m = active;
        if (m == null || m.incidents == null) {
            return null;
        }
        Settings set = settings(with);
        return StatusView.html(m.build(set, m.clock.getAsLong()), set, PublicSite.absolute(m.host, m.basePath() + ".json"), PublicSite.absolute(m.host, m.basePath() + "/badge.svg"));
    }

    private FeatureResponse preview(FeatureRequest r) {
        if (host == null || incidents == null) {
            return notFound();
        }
        String name = NameRules.line(r.query("name"), 60);
        int keep = 14;
        try {
            keep = Math.max(1, Math.min(90, Integer.parseInt(r.query("keep_days") == null ? "14" : r.query("keep_days").trim())));
        } catch (NumberFormatException ignored) {
            // the default stays
        }
        Settings set = new Settings(true, name.isEmpty() ? "Server" : name, flag(r, "w_players"), flag(r, "w_max"), flag(r, "w_tps"), flag(r, "w_tpsn"), flag(r, "w_uptime"),
                flag(r, "w_incidents"), flag(r, "w_maintenance"), flag(r, "w_badge"), keep);
        long now = clock.getAsLong();
        Snapshot s = build(set, now);
        String want = r.query("mood") == null ? "" : r.query("mood");
        if (List.of("operational", "degraded", "maintenance", "outage").contains(want)) {
            List<Incident> list = new ArrayList<>();
            for (Incident i : s.incidents()) {
                if (!i.status().open()) {
                    list.add(i);
                }
            }
            StatusView.State state = StatusView.State.ONLINE;
            boolean maint = false;
            StatusView.Band band = set.tps() ? StatusView.Band.GOOD : null;
            double tps = set.tps() ? 20.0 : Double.NaN;
            Incidents.Impact impact = null;
            switch (want) {
                case "degraded" -> {
                    impact = Incidents.Impact.MINOR;
                    band = set.tps() ? StatusView.Band.DEGRADED : null;
                    tps = set.tps() ? 16.5 : Double.NaN;
                }
                case "maintenance" -> {
                    state = StatusView.State.MAINTENANCE;
                    maint = true;
                }
                case "outage" -> impact = Incidents.Impact.MAJOR;
                default -> {
                }
            }
            if (impact != null) {
                list.add(0, new Incident("preview", "preview", false, "Example incident", "This is an example for the preview. Nothing was published.",
                        Incidents.Status.INVESTIGATING, impact, now - 600_000L, now - 300_000L, 0, ""));
                set = new Settings(true, set.name(), set.players(), set.maxPlayers(), set.tps(), set.tpsNumbers(), set.uptime(), true, set.maintenance(), set.badge(), keep);
            }
            s = new Snapshot(s.generatedAt(), s.name(), state, s.players(), s.maxPlayers(), band, tps, s.uptime24h(), s.uptime7d(), s.uptime30d(), s.dailyBars(), list, maint,
                    maint ? now + 3_600_000L : s.nextRestartAt(), s.lastSeenAt(), s.days());
        }
        String base = basePath();
        String doc = StatusView.html(s, set, PublicSite.absolute(host, base + ".json"), PublicSite.absolute(host, base + "/badge.svg"));
        if ("light".equals(r.query("theme"))) {
            doc = doc.replace("data-theme=\"dark\"", "data-theme=\"light\"");
        }
        return FeatureResponse.html(doc).withHeader("Cache-Control", "no-store");
    }

    private static boolean flag(FeatureRequest r, String key) {
        return "1".equals(r.query(key));
    }

    @Override
    public List<SettingsSection> settingsSections() {
        return List.of(new SettingsSection("status", "Status page", "monitor_heart", READ,
                () -> "<div style=\"display:flex;flex-direction:column;gap:8px\"><div>The public status page is "
                        + (settings().enabled() ? "<b>on</b>" : "<b>off</b>") + ".</div>" + M3.linkButton("tonal", "arrow_forward", "Open the status page settings", PAGE, null) + "</div>"),
                new SettingsSection("address", "Public address", "public", READ, () -> AddressSettings.section(host, PAGE + "/address", PAGE + "/address-test")));
    }

    @Override
    public List<String> translations() {
        return CommunityTexts.with(java.util.stream.Stream.concat(java.util.stream.Stream.concat(TEXTS.stream(), PublicSiteUi.TEXTS.stream()), AddressSettings.TEXTS.stream()).toList());
    }

    static final List<String> TEXTS = List.of(
            "Status page", "Public status page", "New incident", "Incidents", "Settings", "On", "Off", "Publish incident", "Title (shown to the public)",
            "Text (shown to the public)", "Impact", "Minor", "Major", "Maintenance", "Information", "Status", "Investigating", "Identified", "Monitoring", "Resolved",
            "Automatic", "Save", "Resolve", "Delete", "Delete this incident?", "It disappears from the public page.", "Save settings",
            "Your account may not change these settings.", "Show the public status page", "Name shown on the page",
            "Widgets (everything is opt-in)", "Number of players online", "... and the maximum",
            "Performance band (smooth / slightly slow / lagging)", "... with the TPS number", "Uptime over 24 hours, 7 and 30 days", "Embeddable badge (SVG)",
            "Maintenance mode and the next planned restart", "Create incidents automatically (restart, maintenance, outage, Autopilot)",
            "Show resolved incidents for (days)", "No incidents", "Automatic incidents appear here when the server restarts, goes into maintenance or was unavailable.",
            "The page is switched off. Nobody can see it until an admin turns it on below.", "The page shows no player names, no addresses and no version numbers.",
            "You need the permission dash.web.status.write to write incidents.", "Open the status page settings", "This page is not available right now.",
            "Online", "Maintenance", "Restarting soon", "Server status", "Players online", "Performance", "Uptime 24 hours", "Uptime 7 days", "Uptime 30 days", "Last 30 days",
            "Planned restart", "Maintenance is in progress.", "Running smoothly", "Slightly slow", "Lagging", "no data yet", "JSON", "Badge",
            "Uptime", "uptime", "30 days ago", "Today", "No uptime data yet. The history fills up minute by minute while the server runs.");
}
