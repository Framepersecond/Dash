package dash.update;

import dash.feature.FeatureHost;
import dash.feature.FeatureModule;
import dash.feature.FeatureRequest;
import dash.feature.FeatureResponse;
import dash.mcp.McpJson;
import dash.update.UpdateJob.State;
import dash.update.UpdateModels.Discovery;
import dash.update.UpdateModels.Row;
import dash.update.UpdateModels.Status;
import dash.ops.OpsUi;
import dash.web.M3;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.function.LongSupplier;

/**
 * "Plugin updates": update plugin jars the safe way. Discovery (Modrinth hash lookup, optional GitHub), a trial in the
 * isolated Shadow Boot Lab that never touches the live server, a rollout only after PASS (or a typed override) with a
 * backup point of the old jar and config, the jar swap while the server stops, a watch after the restart and an
 * automatic rollback when the watch fails, plus one-click rollback for 30 days. Page {@code /plugin-updates}, JSON below
 * {@code /api/plugin-updates/}, MCP tools {@code list_updates} and {@code run_update_trial}, console
 * {@code /dash updates}. Everything is behind {@code dash.web.updates.write} (main admin always) with the host's CSRF,
 * audit and the service's rate limits. Platform free; the server is reached through {@link UpdateBackend}.
 */
public final class PluginUpdatesModule implements FeatureModule {
    public static final String ID = UpdateService.ID;
    public static final String READ = UpdateTools.READ_PERMISSION;
    public static final String WRITE = UpdateTools.WRITE_PERMISSION;
    static final String PAGE = "/plugin-updates";
    /** What the panel's own restart button needs; without it the page shows no restart button. */
    private static final String SERVER_CONTROL = "dash.web.server.control";

    private final ModrinthApi.Http http;
    private final java.util.function.Function<DownloadPolicy, UpdateNet.Downloader> downloaders;
    private final LongSupplier clock;
    private final java.util.function.Supplier<UpdateBackend> backend;
    private volatile FeatureHost host;
    private volatile UpdateService service;
    private volatile Thread shutdownHook;
    private final java.util.concurrent.ConcurrentHashMap<String, String[]> flash = new java.util.concurrent.ConcurrentHashMap<>();

    public PluginUpdatesModule() {
        this(new UpdateNet.JsonHttp(), UpdateNet.PolicyDownloader::new, System::currentTimeMillis, UpdateBackend.Holder::current);
    }

    public PluginUpdatesModule(ModrinthApi.Http http, java.util.function.Function<DownloadPolicy, UpdateNet.Downloader> downloaders,
            LongSupplier clock, java.util.function.Supplier<UpdateBackend> backend) {
        this.http = http;
        this.downloaders = downloaders;
        this.clock = clock;
        this.backend = backend;
    }

    /** The service of this module (tests). */
    public UpdateService service() {
        return service;
    }

    @Override
    public String id() {
        return ID;
    }

    @Override
    public String displayName() {
        return dash.web.Words.pick("Plugin updates", "Mod updates");
    }

    @Override
    public void onEnable(FeatureHost host) {
        this.host = host;
        UpdateService s = new UpdateService(host, backend, http, downloaders, clock);
        this.service = s;
        s.register();
        s.onServerStart();
        // Last resort: if the server is stopped in a way that skips onDisable, the pending swap still runs at JVM exit.
        Thread hook = new Thread(s::performPending, "Dash-Update-Swap");
        try {
            Runtime.getRuntime().addShutdownHook(hook);
            this.shutdownHook = hook;
        } catch (IllegalStateException | SecurityException ignored) {
            // the JVM is already shutting down
        }
    }

    @Override
    public void onDisable() {
        UpdateService s = service;
        if (s != null) {
            s.performPending();
            s.unregister();
        }
        Thread hook = shutdownHook;
        if (hook != null) {
            try {
                // Keep the hook only while something is still armed: a swap that failed here is retried at JVM exit.
                boolean pending = s != null && s.hasPending();
                if (!pending) {
                    Runtime.getRuntime().removeShutdownHook(hook);
                }
            } catch (IllegalStateException ignored) {
                // already shutting down: the hook runs
            }
        }
    }

    @Override
    public List<Route> routes() {
        return List.of(
                Route.get(PAGE, READ, this::page),
                Route.get(PAGE + "/job", READ, this::jobPage),
                Route.get(PAGE + "/state", READ, this::state),
                Route.post(PAGE + "/install", WRITE, this::install),
                Route.post(PAGE + "/clear", WRITE, this::clear),
                Route.post(PAGE + "/check", WRITE, this::check),
                Route.post(PAGE + "/trial", WRITE, this::trial),
                Route.post(PAGE + "/apply", WRITE, this::apply),
                Route.post(PAGE + "/cancel", WRITE, this::cancel),
                Route.post(PAGE + "/rollback", WRITE, this::rollback),
                Route.post(PAGE + "/settings", WRITE, this::settings));
    }

    @Override
    public List<ApiEndpoint> apiEndpoints() {
        return List.of(
                ApiEndpoint.get("list", READ, r -> FeatureResponse.json(McpJson.write(UpdateJson.overview(need(), "1".equals(r.query("all")))))),
                ApiEndpoint.post("check", WRITE, r -> {
                    Discovery d = need().discover(r.user(), r.clientIp(), false);
                    return FeatureResponse.json(McpJson.write(UpdateJson.overview(need(), false))).withStatus(d.error().isEmpty() ? 200 : 502);
                }),
                ApiEndpoint.post("trial", WRITE, r -> {
                    List<String> names = new ArrayList<>();
                    try {
                        Map<String, Object> body = McpJson.parseObject(r.body() == null || r.body().isBlank() ? "{}" : r.body());
                        List<Object> list = McpJson.asArray(body.get("plugins"));
                        if (list != null) {
                            for (Object o : list) {
                                if (o instanceof String s && !s.isBlank() && names.size() < 40) {
                                    names.add(s.trim());
                                }
                            }
                        }
                    } catch (RuntimeException ex) {
                        return FeatureResponse.json("{\"ok\":false,\"message\":\"The body must be JSON like {\\\"plugins\\\":[\\\"Name\\\"]}.\"}").withStatus(400);
                    }
                    UpdateService.StartResult res = need().startTrial(names, r.user(), r.clientIp());
                    return FeatureResponse.json(McpJson.write(McpJson.obj("ok", res.ok(), "message", res.message(), "batch", res.batchId(),
                            "jobs", new ArrayList<Object>(res.jobIds())))).withStatus(res.ok() ? 202 : 409);
                }));
    }

    private UpdateService need() {
        UpdateService s = service;
        if (s == null) {
            throw new IllegalStateException("not started");
        }
        return s;
    }

    @Override
    public List<NavItem> navItems() {
        return List.of(NavItem.of(dash.web.Words.pick("Plugin updates", "Mod updates"), PAGE, "system_security_update_good", READ).inGroup("Server").withBadge(() -> {
            UpdateService s = service;
            if (s == null) {
                return 0;
            }
            int n = 0;
            Discovery d = s.discovery();
            if (d != null) {
                for (Row r : d.rows()) {
                    if (r.status() == Status.UPDATE) {
                        n++;
                    }
                }
            }
            for (UpdateJob j : s.store().list()) {
                if (j.state() == State.TRIAL_PASSED || j.state() == State.ROLLBACK_ARMED || j.state() == State.APPLY_ARMED) {
                    n++;
                }
            }
            return n;
        }));
    }

    @Override
    public List<DashboardCard> dashboardCards() {
        return List.of(new DashboardCard("plugin-updates", dash.web.Words.pick("Plugin updates", "Mod updates"), "system_security_update_good", READ, () -> {
            UpdateService s = service;
            if (s == null) {
                return "";
            }
            Discovery d = s.discovery();
            long updates = d == null ? 0 : d.rows().stream().filter(r -> r.status() == Status.UPDATE).count();
            long watching = s.store().list().stream().filter(j -> j.state() == State.WATCHING).count();
            String text = d == null ? "Not checked yet." : updates == 0 ? dash.web.Words.pick("All checked plugins are up to date.", "All checked mods are up to date.") : updates + (updates == 1 ? dash.web.Words.pick(" plugin has an update.", " mod has an update.") : dash.web.Words.pick(" plugins have updates.", " mods have updates."));
            if (watching > 0) {
                text += " " + watching + " update" + (watching == 1 ? " is" : "s are") + " under watch.";
            }
            return "<div style=\"display:flex;flex-direction:column;gap:10px\"><div>" + M3.esc(text) + "</div><div>"
                    + M3.linkButton("tonal", "arrow_forward", dash.web.Words.pick("Open plugin updates", "Open mod updates"), PAGE, null) + "</div></div>";
        }));
    }

    @Override
    public List<BackgroundJob> backgroundJobs() {
        return List.of(new BackgroundJob("tick", 20_000L, UpdateService.TICK_MILLIS, h -> {
            UpdateService s = service;
            if (s != null) {
                s.tick();
            }
        }));
    }

    // ------------------------------------------------------------------ actions

    private FeatureResponse check(FeatureRequest r) {
        Discovery d = need().discover(r.user(), r.clientIp(), false);
        return back(r, d.error().isEmpty() ? "Checked " + d.rows().size() + dash.web.Words.pick(" plugins.", " mods.") : d.error(), !d.error().isEmpty());
    }

    private FeatureResponse trial(FeatureRequest r) {
        List<String> names = new ArrayList<>();
        for (Map.Entry<String, String> e : r.formParams().entrySet()) {
            if (e.getKey().startsWith("pick.") && "1".equals(e.getValue()) && names.size() < 40) {
                names.add(e.getKey().substring(5));
            }
        }
        UpdateService.StartResult res = need().startTrial(names, r.user(), r.clientIp());
        return back(r, res.message(), !res.ok());
    }

    /** Updates of trusted plugins without the test boot (verified download, then the normal rollout with backup and watch). */
    private FeatureResponse install(FeatureRequest r) {
        List<String> names = new ArrayList<>();
        for (Map.Entry<String, String> e : r.formParams().entrySet()) {
            if (e.getKey().startsWith("pick.") && "1".equals(e.getValue()) && names.size() < 40) {
                names.add(e.getKey().substring(5));
            }
        }
        UpdateService.StartResult res = need().installDirect(names, r.user(), r.clientIp(), "1".equals(r.form("restart_direct")));
        return back(r, res.message(), !res.ok());
    }

    /** Clears saved test-boot consoles or leftover downloads; the rollback archive and the audit log are never cleared here. */
    private FeatureResponse clear(FeatureRequest r) {
        String what = nz(r.form("what"));
        if (!"logs".equals(what) && !"downloads".equals(what)) {
            return back(r, "Unknown item.", true, "history");
        }
        int n = "logs".equals(what) ? need().clearTrialLogs(r.user(), r.clientIp()) : need().clearStaging(r.user(), r.clientIp());
        if (n < 0) {
            return back(r, need().trialAvailable() ? "A test is running. Try again when it has finished." : "An installation is being prepared. Try again when it has finished.", true, "history");
        }
        return back(r, ("logs".equals(what) ? "Test boot logs deleted: " : "Downloads deleted: ") + n + ".", false, "history");
    }

    /** Small JSON the page polls while work runs: it reloads its content only when this changes. */
    private FeatureResponse state(FeatureRequest r) {
        UpdateService s = service;
        if (s == null) {
            return FeatureResponse.json("{\"busy\":false,\"sig\":\"\"}");
        }
        return FeatureResponse.json(McpJson.write(McpJson.obj("busy", s.busy(), "sig", s.stateSignature()))).withHeader("Cache-Control", "no-store");
    }

    private FeatureResponse apply(FeatureRequest r) {
        boolean override = "1".equals(r.form("override"));
        UpdateService.Outcome o = need().apply(nz(r.form("id")), override, nz(r.form("typed")), r.user(), r.clientIp(), "1".equals(r.form("restart")));
        return back(r, o.message(), !o.ok());
    }

    private FeatureResponse cancel(FeatureRequest r) {
        UpdateService.Outcome o = need().cancel(nz(r.form("id")), r.user(), r.clientIp());
        return back(r, o.message(), !o.ok());
    }

    private FeatureResponse rollback(FeatureRequest r) {
        UpdateService.Outcome o = need().rollback(nz(r.form("id")), r.user(), r.clientIp(), "1".equals(r.form("restart")));
        return back(r, o.message(), !o.ok());
    }

    private FeatureResponse settings(FeatureRequest r) {
        FeatureHost h = host;
        boolean trial = service == null || service.trialAvailable();
        try {
            h.configSet(UpdateSettings.KEY_INTERVAL, clampInt(r.form("interval"), 0, 720, 24));
            h.configSet(UpdateSettings.KEY_NOTIFY, "1".equals(r.form("notify")));
            if (trial) {
                h.configSet(UpdateSettings.KEY_AUTO_PATCH, "1".equals(r.form("auto_patch")));
                h.configSet(UpdateSettings.KEY_WINDOW, cleanLine(r.form("window"), 24));
            }
            h.configSet(UpdateSettings.KEY_WATCH, clampInt(r.form("watch"), 1, 120, 10));
            h.configSet(UpdateSettings.KEY_RETENTION, clampInt(r.form("retention"), 1, 365, 30));
            h.configSet(UpdateSettings.KEY_DENY, String.join(",", UpdateSettings.parseList(nz(r.form("deny")))));
            StringBuilder gh = new StringBuilder();
            for (Map.Entry<String, String> e : UpdateSettings.parseSources(nz(r.form("github"))).entrySet()) {
                gh.append(gh.length() == 0 ? "" : ",").append(e.getKey()).append('=').append(e.getValue());
            }
            h.configSet(UpdateSettings.KEY_GITHUB, gh.toString());
            h.configSet(UpdateSettings.KEY_RESTART, "stop".equals(r.form("restart_mode")) ? "stop" : "restart");
            if (trial) {
                List<String> trustedBefore = UpdateSettings.trusted(h);
                boolean allBefore = UpdateSettings.trustAll(h);
                List<String> trusted = UpdateSettings.parseList(nz(r.form("trusted")));
                boolean all = "1".equals(r.form("trust_all"));
                h.configSet(UpdateSettings.KEY_TRUSTED, String.join(",", trusted));
                h.configSet(UpdateSettings.KEY_TRUST_ALL, all);
                if (!trustedBefore.equals(trusted) || allBefore != all) {
                    h.audit("PLUGIN_UPDATE_TRUST_CHANGED", "trusted=" + String.join(",", trusted) + " trust_all=" + all
                            + " before=" + String.join(",", trustedBefore) + " trust_all_before=" + allBefore, r.user(), r.clientIp());
                }
            }
        } catch (RuntimeException ex) {
            return back(r, "The settings could not be saved. See the server log.", true, "settings");
        }
        h.audit("PLUGIN_UPDATE_SETTINGS", "interval=" + h.configLong(UpdateSettings.KEY_INTERVAL, 24) + " auto_patch=" + h.configBoolean(UpdateSettings.KEY_AUTO_PATCH, false)
                + " notify=" + h.configBoolean(UpdateSettings.KEY_NOTIFY, true), r.user(), r.clientIp());
        return back(r, "The settings were saved.", false, "settings");
    }

    private static int clampInt(String raw, int min, int max, int fallback) {
        try {
            return Math.max(min, Math.min(max, Integer.parseInt(raw == null ? "" : raw.trim())));
        } catch (NumberFormatException ex) {
            return fallback;
        }
    }

    private static String cleanLine(String raw, int max) {
        String t = raw == null ? "" : raw.replaceAll("[^0-9:\\- ]", "").trim();
        return t.length() > max ? t.substring(0, max) : t;
    }

    private static String nz(String s) {
        return s == null ? "" : s;
    }

    private FeatureResponse back(FeatureRequest r, String message, boolean error) {
        return back(r, message, error, "");
    }

    /** Back to the page, on the tab the action came from ({@code tab} empty: the updates). */
    private FeatureResponse back(FeatureRequest r, String message, boolean error, String tab) {
        flash.put(nz(r.user()), new String[]{message, error ? "1" : "0", String.valueOf(clock.getAsLong())});
        return FeatureResponse.redirect(PAGE + "?m=1" + (error ? "&e=1" : "") + (tab.isEmpty() ? "" : "&tab=" + tab));
    }

    // ------------------------------------------------------------------ pages

    private FeatureResponse page(FeatureRequest r) {
        UpdateService s = service;
        if (s == null) {
            return FeatureResponse.page(dash.web.Words.pick("Plugin updates", "Mod updates"), M3.banner("info", "This page is not available right now.", "info"));
        }
        String[] note = "1".equals(r.query("m")) ? flash.remove(nz(r.user())) : null;
        String banner = note != null && clock.getAsLong() - Long.parseLong(note[2]) < 120_000L ? dash.ops.OpsUi.flash(note[0], "1".equals(note[1])) : "";
        return FeatureResponse.page(dash.web.Words.pick("Plugin updates", "Mod updates"), OpsUi.page("updates", clock.getAsLong(), view(s, r).render(banner, nz(r.query("tab")))));
    }

    private UpdatesView view(UpdateService s, FeatureRequest r) {
        UpdateBackend b = backend.get();
        return new UpdatesView(s, host, clock.getAsLong(), r.can(WRITE), r.can(SERVER_CONTROL), b == null ? "" : b.minecraftVersion());
    }

    private FeatureResponse jobPage(FeatureRequest r) {
        UpdateService s = service;
        UpdateJob j = s == null ? null : s.store().get(nz(r.query("id")));
        if (j == null) {
            return FeatureResponse.page("Update details", M3.banner("info", "That update is not known any more.", "info")
                    + "<div style=\"margin-top:12px\">" + M3.linkButton("tonal", "arrow_back", dash.web.Words.pick("Back to plugin updates", "Back to mod updates"), PAGE, null) + "</div>");
        }
        return FeatureResponse.page("Update details", OpsUi.page("updates", clock.getAsLong(), view(s, r).job(j)));
    }

    // ------------------------------------------------------------------ texts

    @Override
    public List<String> translations() {
        java.util.stream.Stream<String> all = java.util.stream.Stream.concat(TEXTS.stream(), UpdatesView.TEXTS.stream());
        return (dash.web.Words.MODS ? java.util.stream.Stream.concat(all, NO_TRIAL_TEXTS.stream())
                .filter(s -> !s.contains("test boot") && !s.contains("passed trial")) : all).distinct().toList();
    }

    // texts of a server that cannot test-boot (UpdateBackend.trialAvailable)
    static final String NO_TRIAL_CONFIRM = "These updates were not tested. Each download is verified and the old jar and config are saved first. The new jar is put in place when the server stops next time, and you can roll it back.";
    static final String NO_TRIAL_DOWNLOADS = "Downloaded jars that no update needs any more are deleted. Downloads of waiting installations are kept.";
    private static final List<String> NO_TRIAL_TEXTS = List.of(NO_TRIAL_CONFIRM, NO_TRIAL_DOWNLOADS, UpdateService.NO_TRIAL,
            "An installation is being prepared. Try again when it has finished.");

    /** Texts of the module and the ones every update page of the family shares; the page's own are in {@link UpdatesView#TEXTS}. */
    static final List<String> TEXTS = List.of(dash.web.Words.pick("Plugin updates", "Mod updates"), dash.web.Words.pick("Open plugin updates", "Open mod updates"),
            dash.web.Words.pick("Back to plugin updates", "Back to mod updates"), "Update details", "Save settings", "Install at next restart",
            "Install and restart now", "Override and install at next restart", "Withdraw", "Roll back at next restart", "Roll back and restart now",
            "Install at the next restart?", "Install and restart now?", "Install", "Restart now", "Roll back", "Console of the isolated boot",
            "Check every (hours, 0 = never)", "Maintenance window (for example 2-5 or 23:00-06:00)", "Watch the first minutes after a rollout", "Keep old versions for (days)",
            dash.web.Words.pick("Never update automatically (plugin names, one per line)", "Never update automatically (mod names, one per line)"),
            "When the server must restart", "Restart it (needs a restart script or host)", "Stop it (my host starts it again)",
            "Roll out anyway: type OVERRIDE", "This page is not available right now.", "That update is not known any more.",
            "A backup point of the old jar and config is saved. The new jar is put in place when the server stops next time, then the first minutes are watched.",
            "A backup point of the old jar and config is saved, the server restarts and loads the new version, and the first minutes are watched.",
            "Installed when the server stops next time.", "Installed, waiting for the server to start.", "Restart the server right after",
            "Installed without a test boot (trusted source).", "Not marked compatible with this server.",
            "Without the test boot a broken update is only noticed on the live server. The watch after the rollout and the rollback still work.",
            "Delete?", "Delete", "The saved consoles of past test boots are deleted. The update history stays.",
            "Downloaded jars that no update needs any more are deleted. Downloads of passed tests and armed rollouts are kept.",
            "A test is running. Try again when it has finished.");
}
