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
import dash.web.M3;

import java.time.Instant;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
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
    private static final DateTimeFormatter STAMP = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm 'UTC'").withZone(ZoneOffset.UTC);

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
        return "Plugin updates";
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
        return List.of(NavItem.of("Plugin updates", PAGE, "system_security_update_good", READ).inGroup("Server").withBadge(() -> {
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
        return List.of(new DashboardCard("plugin-updates", "Plugin updates", "system_security_update_good", READ, () -> {
            UpdateService s = service;
            if (s == null) {
                return "";
            }
            Discovery d = s.discovery();
            long updates = d == null ? 0 : d.rows().stream().filter(r -> r.status() == Status.UPDATE).count();
            long watching = s.store().list().stream().filter(j -> j.state() == State.WATCHING).count();
            String text = d == null ? "Not checked yet." : updates == 0 ? "All checked plugins are up to date." : updates + (updates == 1 ? " plugin has an update." : " plugins have updates.");
            if (watching > 0) {
                text += " " + watching + " update" + (watching == 1 ? " is" : "s are") + " under watch.";
            }
            return "<div style=\"display:flex;flex-direction:column;gap:10px\"><div>" + M3.esc(text) + "</div><div>"
                    + M3.linkButton("tonal", "arrow_forward", "Open plugin updates", PAGE, null) + "</div></div>";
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
        return back(r, d.error().isEmpty() ? "Checked " + d.rows().size() + " plugins." : d.error(), !d.error().isEmpty());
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
        try {
            h.configSet(UpdateSettings.KEY_INTERVAL, clampInt(r.form("interval"), 0, 720, 24));
            h.configSet(UpdateSettings.KEY_NOTIFY, "1".equals(r.form("notify")));
            h.configSet(UpdateSettings.KEY_AUTO_PATCH, "1".equals(r.form("auto_patch")));
            h.configSet(UpdateSettings.KEY_WINDOW, cleanLine(r.form("window"), 24));
            h.configSet(UpdateSettings.KEY_WATCH, clampInt(r.form("watch"), 1, 120, 10));
            h.configSet(UpdateSettings.KEY_RETENTION, clampInt(r.form("retention"), 1, 365, 30));
            h.configSet(UpdateSettings.KEY_DENY, String.join(",", UpdateSettings.parseList(nz(r.form("deny")))));
            StringBuilder gh = new StringBuilder();
            for (Map.Entry<String, String> e : UpdateSettings.parseSources(nz(r.form("github"))).entrySet()) {
                gh.append(gh.length() == 0 ? "" : ",").append(e.getKey()).append('=').append(e.getValue());
            }
            h.configSet(UpdateSettings.KEY_GITHUB, gh.toString());
            h.configSet(UpdateSettings.KEY_RESTART, "stop".equals(r.form("restart_mode")) ? "stop" : "restart");
        } catch (RuntimeException ex) {
            return back(r, "The settings could not be saved. See the server log.", true);
        }
        h.audit("PLUGIN_UPDATE_SETTINGS", "interval=" + h.configLong(UpdateSettings.KEY_INTERVAL, 24) + " auto_patch=" + h.configBoolean(UpdateSettings.KEY_AUTO_PATCH, false)
                + " notify=" + h.configBoolean(UpdateSettings.KEY_NOTIFY, true), r.user(), r.clientIp());
        return back(r, "The settings were saved.", false);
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
        flash.put(nz(r.user()), new String[]{message, error ? "1" : "0", String.valueOf(clock.getAsLong())});
        return FeatureResponse.redirect(PAGE + "?m=1" + (error ? "&e=1" : ""));
    }

    // ------------------------------------------------------------------ pages

    private FeatureResponse page(FeatureRequest r) {
        UpdateService s = service;
        if (s == null) {
            return FeatureResponse.page("Plugin updates", M3.banner("info", "This page is not available right now.", "info"));
        }
        boolean write = r.can(WRITE);
        StringBuilder html = new StringBuilder("<div style=\"display:flex;flex-direction:column;gap:16px;max-width:1000px\">");
        String[] note = "1".equals(r.query("m")) ? flash.remove(nz(r.user())) : null;
        if (note != null && clock.getAsLong() - Long.parseLong(note[2]) < 120_000L) {
            html.append(M3.banner("1".equals(note[1]) ? "error" : "check_circle", M3.esc(note[0]), "1".equals(note[1]) ? "err" : "ok"));
        }
        boolean busy = s.trialRunning() || s.store().list().stream().anyMatch(j -> j.state() == State.TRIAL_RUNNING || j.state() == State.WATCHING);
        if (busy) {
            html.append("<meta http-equiv=\"refresh\" content=\"8\">");
        }
        html.append(M3.banner("shield", "Updates are tested first in an isolated copy of the server. The live server is not touched until you roll an update out, and a rollout that misbehaves is rolled back automatically.", "info"));
        html.append(overviewSection(s, write));
        html.append(jobsSection(s, write));
        html.append(archiveSection(s));
        if (write) {
            html.append(settingsSection());
        }
        return FeatureResponse.page("Plugin updates", html.append("</div>").toString());
    }

    private String overviewSection(UpdateService s, boolean write) {
        Discovery d = s.discovery();
        StringBuilder b = new StringBuilder();
        long updates = d == null ? 0 : d.rows().stream().filter(x -> x.status() == Status.UPDATE).count();
        String chips = d == null ? M3.chip("Not checked", "neutral")
                : M3.chip(updates + (updates == 1 ? " update" : " updates"), updates > 0 ? "warn" : "ok") + " " + M3.chip(d.rows().size() + " plugins", "neutral");
        if (d != null && !d.error().isEmpty()) {
            b.append(M3.banner("cloud_off", M3.esc(d.error()), "warn"));
        }
        b.append("<div style=\"color:var(--onv);font-size:14px\">")
                .append(d == null ? "Nothing was checked yet." : "Last check " + M3.esc(STAMP.format(Instant.ofEpochMilli(d.checkedAt()))) + ".")
                .append(" Installed jars are looked up by their SHA-512 on Modrinth; only versions that fit this server's Minecraft version and loader are offered.</div>");
        if (write) {
            b.append("<form action=\"" + PAGE + "/check\" method=\"post\" style=\"margin:0\">").append(M3.button("tonal", "refresh", "Check for updates", null)).append("</form>");
        }
        if (d != null && !d.rows().isEmpty()) {
            StringBuilder list = new StringBuilder("<form action=\"" + PAGE + "/trial\" method=\"post\" style=\"display:flex;flex-direction:column;gap:8px;margin:0\">");
            for (Row row : d.rows()) {
                list.append(rowHtml(row, write));
            }
            if (write && updates > 0) {
                list.append("<div>").append(M3.button("filled", "science", "Test selected updates", null)).append("</div>")
                        .append("<div style=\"font-size:12px;color:var(--onv)\">The test boots a copy of the server on a free port with the new jars (about a minute or two) and reports PASS or FAIL. Nothing is installed.</div>");
            }
            b.append(list.append("</form>"));
        } else if (d != null) {
            b.append(M3.empty("extension_off", "No plugins found", null));
        }
        return M3.section("system_update_alt", "Installed plugins", chips, b.toString());
    }

    private String rowHtml(Row row, boolean write) {
        String name = M3.esc(row.plugin().name());
        String sub = M3.esc(row.currentVersion().isEmpty() ? "unknown version" : row.currentVersion());
        String trailing;
        switch (row.status()) {
            case UPDATE -> {
                sub = sub + " &rarr; <b>" + M3.esc(row.latest().versionNumber()) + "</b> &middot; " + M3.esc(row.latest().versionType())
                        + (row.latest().published().length() >= 10 ? " &middot; " + M3.esc(row.latest().published().substring(0, 10)) : "")
                        + (row.latest().source() == UpdateModels.Source.GITHUB ? " &middot; GitHub" : "");
                String extra = (row.denied() ? " " + M3.chip("No auto-update", "neutral") : "") + (row.patchUpdate() ? " " + M3.chip("Patch", "info") : "");
                String box = write && row.compatible()
                        ? "<input type=\"checkbox\" name=\"pick." + name + "\" value=\"1\" aria-label=\"Test " + name + "\" style=\"width:20px;height:20px\"> " : "";
                trailing = box + M3.chip(row.compatible() ? "Update" : "Incompatible", row.compatible() ? "warn" : "err") + extra;
            }
            case UP_TO_DATE -> trailing = M3.chip("Up to date", "ok");
            case SELF -> trailing = M3.chip("Updates itself", "neutral");
            case ERROR -> trailing = M3.chip("Check failed", "err");
            default -> trailing = M3.chip("Not tracked", "neutral");
        }
        if (!row.note().isBlank() && row.status() != Status.UP_TO_DATE) {
            sub = sub + "<br>" + M3.esc(row.note());
        }
        String changelog = "";
        if (row.status() == Status.UPDATE && !row.latest().changelog().isBlank()) {
            changelog = "<details style=\"margin:0 14px\"><summary style=\"cursor:pointer;font-size:13px;color:var(--p)\">Changelog</summary><pre style=\"white-space:pre-wrap;overflow-wrap:anywhere;margin:6px 0;font-size:12px;max-height:240px;overflow:auto\">"
                    + M3.esc(row.latest().changelog()) + "</pre></details>";
        }
        return M3.row("extension", name, sub, trailing, null) + changelog;
    }

    private String jobsSection(UpdateService s, boolean write) {
        List<UpdateJob> jobs = s.store().list();
        StringBuilder b = new StringBuilder();
        if (jobs.isEmpty()) {
            b.append(M3.empty("history", "No update tests yet", "Select updates above and run a test."));
        }
        int shown = 0;
        for (UpdateJob j : jobs) {
            if (shown++ >= 25) {
                break;
            }
            b.append(jobHtml(s, j, write));
        }
        return M3.section("rule", "Tests, rollouts and rollbacks", null, b.toString());
    }

    private String jobHtml(UpdateService s, UpdateJob j, boolean write) {
        State st = j.state();
        String tone = switch (st) {
            case TRIAL_PASSED, CONFIRMED -> "ok";
            case TRIAL_FAILED, ROLLBACK_ARMED -> "err";
            case WATCHING, APPLY_ARMED, TRIAL_RUNNING -> "warn";
            default -> "neutral";
        };
        StringBuilder b = new StringBuilder();
        String title = M3.esc(j.plugin()) + " " + M3.esc(j.oldVersion()) + " &rarr; " + M3.esc(j.newVersion());
        StringBuilder sub = new StringBuilder(M3.esc(STAMP.format(Instant.ofEpochMilli(j.createdAt()))));
        if (!j.summary().isEmpty()) {
            sub.append("<br>").append(M3.esc(j.summary()));
        }
        if (st == State.WATCHING) {
            sub.append("<br>Watching until ").append(M3.esc(STAMP.format(Instant.ofEpochMilli(j.watchUntil()))));
        }
        if (st == State.APPLY_ARMED) {
            sub.append("<br>").append(j.swapDone() ? "Installed, waiting for the server to start." : "Installed when the server stops next time.");
        }
        if (st == State.ROLLBACK_ARMED || st == State.ROLLED_BACK) {
            sub.append("<br>").append(j.rollbackKind().equals("AUTO") ? "Automatic rollback: " : "Rollback: ").append(M3.esc(j.rollbackReason()));
        }
        if (j.overridden()) {
            sub.append("<br>Rolled out with an override by ").append(M3.esc(j.overrideBy())).append('.');
        }
        String label = st.name().replace('_', ' ').toLowerCase(Locale.ROOT);
        b.append(M3.row("deployed_code", title, sub.toString(), M3.chip(label.substring(0, 1).toUpperCase(Locale.ROOT) + label.substring(1), tone), null));
        if (!j.evidence().isEmpty()) {
            b.append("<pre style=\"white-space:pre-wrap;overflow-wrap:anywhere;margin:4px 14px;font-size:12px;max-height:160px;overflow:auto\">");
            for (String line : j.evidence()) {
                b.append(M3.esc(line)).append('\n');
            }
            b.append("</pre>");
        }
        if (!j.changes().isEmpty()) {
            b.append("<ul style=\"margin:4px 14px;padding-left:20px;font-size:13px;color:var(--onv)\">");
            for (String line : j.changes()) {
                b.append("<li>").append(M3.esc(line)).append("</li>");
            }
            b.append("</ul>");
        }
        StringBuilder buttons = new StringBuilder();
        if (write) {
            if (st == State.TRIAL_PASSED) {
                buttons.append(applyForm(j, false, "Install at next restart", "download", "tonal", ""))
                        .append(applyForm(j, true, "Install and restart now", "restart_alt", "filled", "1"));
            } else if (st == State.TRIAL_FAILED && j.createdAt() > 0) {
                buttons.append("<form action=\"" + PAGE + "/apply\" method=\"post\" style=\"display:flex;gap:8px;align-items:center;flex-wrap:wrap;margin:0\">")
                        .append(M3.hidden("id", j.id())).append(M3.hidden("override", "1"))
                        .append("<span style=\"font-size:13px;color:var(--onv)\">Roll out anyway: type " + UpdateService.OVERRIDE_WORD + "</span>")
                        .append("<input name=\"typed\" autocomplete=\"off\" spellcheck=\"false\" style=\"height:40px;border-radius:12px;border:1px solid var(--ol);background:transparent;color:var(--on);padding:0 12px\">")
                        .append(M3.button("danger", "warning", "Override and install at next restart", null)).append("</form>");
            }
            if (st == State.APPLY_ARMED && !j.swapDone()) {
                buttons.append("<form action=\"" + PAGE + "/cancel\" method=\"post\" style=\"margin:0\">").append(M3.hidden("id", j.id()))
                        .append(M3.button("outline", "undo", "Withdraw", null)).append("</form>");
            }
            if (s.rollbackAvailable(j)) {
                buttons.append(rollbackForm(j, false)).append(rollbackForm(j, true));
            }
        }
        buttons.append(M3.linkButton("text", "article", "Details", PAGE + "/job?id=" + j.id(), null));
        b.append("<div style=\"display:flex;gap:8px;flex-wrap:wrap;margin:4px 14px 12px\">").append(buttons).append("</div>");
        return b.toString();
    }

    private static String applyForm(UpdateJob j, boolean restart, String label, String icon, String kind, String restartValue) {
        return "<form action=\"" + PAGE + "/apply\" method=\"post\" style=\"margin:0\">" + M3.hidden("id", j.id()) + M3.hidden("restart", restartValue)
                + M3.button(kind, icon, label, M3.confirm(icon, restart ? "Install and restart now?" : "Install at the next restart?",
                restart ? "A backup point of the old jar and config is saved, the server restarts and loads the new version, and the first minutes are watched."
                        : "A backup point of the old jar and config is saved. The new jar is put in place when the server stops next time, then the first minutes are watched.",
                restart ? "Restart now" : "Install", restart)) + "</form>";
    }

    private static String rollbackForm(UpdateJob j, boolean restart) {
        return "<form action=\"" + PAGE + "/rollback\" method=\"post\" style=\"margin:0\">" + M3.hidden("id", j.id()) + M3.hidden("restart", restart ? "1" : "")
                + M3.button(restart ? "danger" : "outline", restart ? "history" : "undo", restart ? "Roll back and restart now" : "Roll back at next restart",
                M3.confirm("undo", "Roll back " + j.plugin() + "?", "The old jar " + j.oldVersion() + " and the saved config are put back while the server is stopped.",
                        "Roll back", restart)) + "</form>";
    }

    private String archiveSection(UpdateService s) {
        List<UpdateArchive.Entry> entries = s.archive().entries();
        StringBuilder b = new StringBuilder();
        int days = UpdateSettings.read(host).retentionDays();
        b.append("<div style=\"color:var(--onv);font-size:14px\">Every rollout keeps the old jar and the plugin's config folder for ").append(days)
                .append(" days, so any update can be rolled back.</div>");
        if (entries.isEmpty()) {
            b.append(M3.empty("inventory_2", "Nothing archived", null));
        }
        for (UpdateArchive.Entry e : entries) {
            long left = Math.max(0, (e.createdAt() + days * UpdateArchive.DAY - clock.getAsLong()) / UpdateArchive.DAY);
            b.append(M3.row("inventory_2", M3.esc(e.plugin()) + " " + M3.esc(e.oldVersion()),
                    M3.esc(e.oldFile()) + " &middot; " + (e.bytes() / 1024) + " KB &middot; saved " + M3.esc(STAMP.format(Instant.ofEpochMilli(e.createdAt())))
                            + (e.hasConfig() ? "" : " &middot; no config folder") + (e.configComplete() ? "" : " &middot; config too large, partly saved"),
                    M3.chip(left + " d left", "neutral"), null));
        }
        return M3.section("inventory_2", "Update archive", null, b.toString());
    }

    private String settingsSection() {
        FeatureHost h = host;
        UpdateSettings st = UpdateSettings.read(h);
        StringBuilder b = new StringBuilder("<form action=\"" + PAGE + "/settings\" method=\"post\" style=\"display:flex;flex-direction:column;gap:14px;margin:0\">");
        b.append(M3.field("Check every (hours, 0 = never)", "<input name=\"interval\" type=\"number\" min=\"0\" max=\"720\" value=\"" + st.checkIntervalHours() + "\">", "var(--scl)"));
        b.append(check("notify", "Tell the staff when a new update is found (nothing is installed)", st.notifyNew()));
        b.append(check("auto_patch", "Install patch updates automatically after a passed trial, inside the maintenance window (off by default)", st.autoApplyPatch()));
        b.append(M3.field("Maintenance window (for example 2-5 or 23:00-06:00)", "<input name=\"window\" value=\"" + M3.esc(st.window()) + "\" maxlength=\"24\">", "var(--scl)"));
        b.append(M3.field("Watch the first minutes after a rollout", "<input name=\"watch\" type=\"number\" min=\"1\" max=\"120\" value=\"" + st.watchMinutes() + "\">", "var(--scl)"));
        b.append(M3.field("Keep old versions for (days)", "<input name=\"retention\" type=\"number\" min=\"1\" max=\"365\" value=\"" + st.retentionDays() + "\">", "var(--scl)"));
        b.append(M3.field("Never update automatically (plugin names, one per line)", "<textarea name=\"deny\" rows=\"3\">" + M3.esc(String.join("\n", st.deny())) + "</textarea>", "var(--scl)"));
        StringBuilder gh = new StringBuilder();
        for (Map.Entry<String, String> e : st.githubSources().entrySet()) {
            gh.append(e.getKey()).append('=').append(e.getValue()).append('\n');
        }
        b.append(M3.field("GitHub repositories for plugins that are not on Modrinth (PluginName=owner/repo)", "<textarea name=\"github\" rows=\"3\">" + M3.esc(gh.toString()) + "</textarea>", "var(--scl)"));
        b.append(M3.field("When the server must restart", "<select name=\"restart_mode\"><option value=\"restart\"" + ("restart".equals(st.restartMode()) ? " selected" : "")
                + ">Restart it (needs a restart script or host)</option><option value=\"stop\"" + ("stop".equals(st.restartMode()) ? " selected" : "")
                + ">Stop it (my host starts it again)</option></select>", "var(--scl)"));
        b.append("<div>").append(M3.button("filled", "save", "Save settings", null)).append("</div></form>");
        return M3.section("tune", "Settings", null, b.toString());
    }

    private static String check(String name, String label, boolean on) {
        return "<label style=\"display:flex;gap:10px;align-items:center;font-size:14px\"><input type=\"checkbox\" name=\"" + name + "\" value=\"1\"" + (on ? " checked" : "")
                + " style=\"width:20px;height:20px\"> " + M3.esc(label) + "</label>";
    }

    private FeatureResponse jobPage(FeatureRequest r) {
        UpdateService s = service;
        UpdateJob j = s == null ? null : s.store().get(nz(r.query("id")));
        if (j == null) {
            return FeatureResponse.page("Update details", M3.banner("info", "That update is not known any more.", "info")
                    + "<div style=\"margin-top:12px\">" + M3.linkButton("tonal", "arrow_back", "Back to plugin updates", PAGE, null) + "</div>");
        }
        StringBuilder b = new StringBuilder("<div style=\"display:flex;flex-direction:column;gap:16px;max-width:1000px\">");
        b.append(M3.section("deployed_code", M3.esc(j.plugin()) + " " + M3.esc(j.oldVersion()) + " &rarr; " + M3.esc(j.newVersion()), M3.chip(j.state().name().replace('_', ' ').toLowerCase(Locale.ROOT), "neutral"),
                "<div style=\"font-size:14px\">" + M3.esc(j.summary()) + "</div>"
                        + "<div style=\"font-size:13px;color:var(--onv)\">Source " + M3.esc(j.source().toLowerCase(Locale.ROOT)) + " &middot; " + M3.esc(j.versionType())
                        + " &middot; by " + M3.esc(j.createdBy()) + (j.baselineTps() > 0 ? " &middot; TPS before " + Math.round(j.baselineTps() * 10) / 10.0 : "") + "</div>"));
        StringBuilder hist = new StringBuilder();
        for (String line : j.history()) {
            int bar = line.indexOf('|');
            long t = 0;
            try {
                t = Long.parseLong(line.substring(0, Math.max(0, bar)));
            } catch (NumberFormatException ignored) {
                // keep zero
            }
            hist.append(M3.row("schedule", M3.esc(bar < 0 ? line : line.substring(bar + 1)), M3.esc(STAMP.format(Instant.ofEpochMilli(t))), null, null));
        }
        b.append(M3.section("timeline", "History", null, hist.toString()));
        String log = s.trialLog(j.batchId(), 60_000);
        if (!log.isEmpty()) {
            b.append(M3.section("terminal", "Console of the isolated boot", null,
                    "<pre style=\"white-space:pre-wrap;overflow-wrap:anywhere;margin:0;font-size:12px;max-height:480px;overflow:auto\">" + M3.esc(log) + "</pre>"));
        }
        b.append("<div>").append(M3.linkButton("tonal", "arrow_back", "Back to plugin updates", PAGE, null)).append("</div></div>");
        return FeatureResponse.page("Update details", b.toString());
    }

    // ------------------------------------------------------------------ texts

    @Override
    public List<String> translations() {
        return TEXTS;
    }

    static final List<String> TEXTS = List.of("Plugin updates", "Installed plugins", "Check for updates", "Test selected updates",
            "Tests, rollouts and rollbacks", "Update archive", "Settings", "Save settings", "Open plugin updates",
            "Updates are tested first in an isolated copy of the server. The live server is not touched until you roll an update out, and a rollout that misbehaves is rolled back automatically.",
            "Installed jars are looked up by their SHA-512 on Modrinth; only versions that fit this server's Minecraft version and loader are offered.",
            "The test boots a copy of the server on a free port with the new jars (about a minute or two) and reports PASS or FAIL. Nothing is installed.",
            "Not checked", "Up to date", "Update", "Incompatible", "Updates itself", "Check failed", "Not tracked", "Patch", "No auto-update", "Changelog",
            "No plugins found", "No update tests yet", "Select updates above and run a test.", "Nothing archived", "Install at next restart",
            "Install and restart now", "Override and install at next restart", "Withdraw", "Roll back at next restart", "Roll back and restart now", "Details",
            "Install at the next restart?", "Install and restart now?", "Install", "Restart now", "Roll back", "Back to plugin updates", "History",
            "Console of the isolated boot", "Nothing was checked yet.", "Every rollout keeps the old jar and the plugin's config folder for N days, so any update can be rolled back.",
            "Check every (hours, 0 = never)", "Tell the staff when a new update is found (nothing is installed)",
            "Install patch updates automatically after a passed trial, inside the maintenance window (off by default)",
            "Maintenance window (for example 2-5 or 23:00-06:00)", "Watch the first minutes after a rollout", "Keep old versions for (days)",
            "Never update automatically (plugin names, one per line)", "GitHub repositories for plugins that are not on Modrinth (PluginName=owner/repo)",
            "When the server must restart", "Restart it (needs a restart script or host)", "Stop it (my host starts it again)",
            "Roll out anyway: type OVERRIDE", "This page is not available right now.", "A backup point of the old jar and config is saved. The new jar is put in place when the server stops next time, then the first minutes are watched.",
            "A backup point of the old jar and config is saved, the server restarts and loads the new version, and the first minutes are watched.",
            "Installed when the server stops next time.", "Installed, waiting for the server to start.");
}
