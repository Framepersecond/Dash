package dash.lag;

import dash.feature.FeatureHost;
import dash.feature.FeatureModule;
import dash.feature.FeatureRequest;
import dash.feature.FeatureResponse;
import dash.mcp.McpJson;
import dash.mcp.McpResult;
import dash.ops.Limiter;
import dash.ops.PropsFile;
import dash.web.M3;

import java.time.Instant;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.function.LongSupplier;
import java.util.function.Supplier;

/**
 * "Lag detective" ("why is it lagging now?"): a page, an API and an MCP tool that collect evidence on demand (and, when
 * switched on, by themselves when TPS or MSPT stay bad), attribute the cost to plugins with a short spark profile when
 * spark is there, rank the suspects with a plain explanation and a recommended action, and keep the last
 * {@value LagDetective#HISTORY} diagnoses. It never changes anything on the server. Switched off for the automatic part
 * by default; the settings are main-admin only. Platform free; the server side is {@link LagCollector}.
 */
public final class LagDetectiveModule implements FeatureModule {
    public static final String ID = "lag-detective";
    public static final String READ = "dash.web.lag.read";
    public static final String WRITE = "dash.web.lag.write";
    static final String PAGE = "/lag-detective";
    private static final DateTimeFormatter STAMP = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss 'UTC'").withZone(ZoneOffset.UTC);

    private final Supplier<LagCollector> collector;
    private final LongSupplier clock;
    private final java.util.concurrent.Executor fixedExecutor;
    private final Limiter runLimiter;
    private volatile FeatureHost host;
    private volatile LagDetective engine;
    private volatile ExecutorService ownExecutor;

    public LagDetectiveModule() {
        this(LagCollector.Holder::current, System::currentTimeMillis, null);
    }

    /** Tests pass a fake collector, a fake clock and a direct executor. */
    public LagDetectiveModule(Supplier<LagCollector> collector, LongSupplier clock, java.util.concurrent.Executor executor) {
        this.collector = collector;
        this.clock = clock;
        this.fixedExecutor = executor;
        this.runLimiter = new Limiter(8, 10 * 60_000L, clock);
    }

    public LagDetective engine() {
        return engine;
    }

    @Override
    public String id() {
        return ID;
    }

    @Override
    public String displayName() {
        return "Lag detective";
    }

    @Override
    public void onEnable(FeatureHost host) {
        this.host = host;
        java.util.concurrent.Executor executor = fixedExecutor;
        if (executor == null) {
            ownExecutor = Executors.newSingleThreadExecutor(runnable -> {
                Thread thread = new Thread(runnable, "Dash-Lag-Detective");
                thread.setDaemon(true);
                return thread;
            });
            executor = ownExecutor;
        }
        LagDetective created = new LagDetective(host, collector, clock, executor, host.moduleDataDir(ID));
        this.engine = created;
        LagDetective.Holder.install(created);
    }

    @Override
    public void onDisable() {
        LagDetective.Holder.uninstall(engine);
        ExecutorService e = ownExecutor;
        if (e != null) {
            e.shutdownNow();
        }
    }

    // ------------------------------------------------------------------ declaration

    @Override
    public List<Route> routes() {
        return List.of(
                Route.get(PAGE, READ, this::page),
                Route.post(PAGE + "/run", WRITE, this::run),
                Route.post(PAGE + "/settings", WRITE, this::settings).adminOnly());
    }

    @Override
    public List<ApiEndpoint> apiEndpoints() {
        return List.of(
                ApiEndpoint.get("diagnosis", READ, r -> {
                    LagDetective e = engine;
                    if (e == null) {
                        return FeatureResponse.json("{\"available\":false}");
                    }
                    String id = r.query("id");
                    Optional<LagDiagnosis> d = id == null || id.isBlank() ? e.latest() : e.byId(id);
                    Map<String, Object> out = new LinkedHashMap<>();
                    out.put("available", Boolean.TRUE);
                    out.put("running", e.running());
                    out.put("diagnosis", d.map(LagDiagnosis::toMap).orElse(null));
                    return FeatureResponse.json(McpJson.write(out));
                }),
                ApiEndpoint.get("history", READ, r -> {
                    LagDetective e = engine;
                    List<Object> list = new ArrayList<>();
                    if (e != null) {
                        for (LagDiagnosis d : e.history()) {
                            list.add(McpJson.obj("id", d.id(), "time", d.time(), "trigger", d.trigger(), "severity", d.severity(), "headline", d.headline(), "sparkUsed", d.sparkUsed()));
                        }
                    }
                    return FeatureResponse.json(McpJson.write(McpJson.obj("available", e != null, "running", e != null && e.running(), "history", list)));
                }),
                ApiEndpoint.post("run", WRITE, r -> {
                    LagDetective e = engine;
                    if (e == null) {
                        return FeatureResponse.json("{\"ok\":false,\"message\":\"not available\"}");
                    }
                    if (!runLimiter.allow()) {
                        return FeatureResponse.error(429, "Too many diagnoses in a short time.");
                    }
                    LagDetective.Result result = e.start("api", r.user());
                    return FeatureResponse.json("{\"ok\":" + result.ok() + ",\"message\":" + FeatureResponse.quote(result.message()) + "}");
                }));
    }

    @Override
    public List<NavItem> navItems() {
        return List.of(NavItem.of("Lag detective", PAGE, "troubleshoot", READ).inGroup("Operate").withBadge(() -> {
            LagDetective e = engine;
            return e != null && e.running() ? 1 : 0;
        }));
    }

    @Override
    public List<BackgroundJob> backgroundJobs() {
        return List.of(new BackgroundJob("lag-auto", 20_000L, 10_000L, h -> {
            LagDetective e = engine;
            if (e != null) {
                e.autoCheck();
            }
        }));
    }

    @Override
    public List<String> translations() {
        return TEXTS;
    }

    // ------------------------------------------------------------------ actions

    private FeatureResponse run(FeatureRequest r) {
        LagDetective e = engine;
        if (e == null) {
            return back("unavailable", true, null);
        }
        if (!runLimiter.allow()) {
            host.audit("LAG_DIAGNOSIS_REFUSED", "reason=rate_limit", r.user(), r.clientIp());
            return back("rate", true, null);
        }
        LagDetective.Result result = e.start("manual", r.user());
        String text = PropsFile.clean(result.message(), 300);
        return FeatureResponse.redirect(PAGE + "?t=" + java.net.URLEncoder.encode(text, java.nio.charset.StandardCharsets.UTF_8) + (result.ok() ? "" : "&e=1"));
    }

    private FeatureResponse settings(FeatureRequest r) {
        LagDetective e = engine;
        if (e == null) {
            return back("unavailable", true, null);
        }
        Long tps = number(r.form("tps"), 1, 20);
        Long mspt = number(r.form("mspt"), 20, 1000);
        Long cooldown = number(r.form("cooldown"), 1, 1440);
        Long samples = number(r.form("samples"), 1, 60);
        Long seconds = number(r.form("seconds"), 5, 60);
        if (tps == null || mspt == null || cooldown == null || samples == null || seconds == null) {
            return back("badnumber", true, null);
        }
        boolean auto = "1".equals(r.form("auto"));
        boolean wasAuto = host.configBoolean(LagDetective.KEY_AUTO, false);
        host.configSet(LagDetective.KEY_AUTO, auto);
        host.configSet(LagDetective.KEY_TPS, tps);
        host.configSet(LagDetective.KEY_MSPT, mspt);
        host.configSet(LagDetective.KEY_COOLDOWN, cooldown);
        host.configSet(LagDetective.KEY_SAMPLES, samples);
        host.configSet(LagDetective.KEY_SECONDS, seconds);
        host.configSet(LagDetective.KEY_SPARK, "1".equals(r.form("spark")));
        host.audit("LAG_SETTINGS_CHANGED", "auto=" + auto + " tps_below=" + tps + " mspt_above=" + mspt + " cooldown=" + cooldown + "min samples=" + samples
                + " profile=" + seconds + "s spark=" + "1".equals(r.form("spark")), r.user(), r.clientIp());
        if (auto != wasAuto) {
            host.notifyStaff("Automatic lag diagnosis " + (auto ? "switched on" : "switched off"), r.user() + " changed the lag detective settings.", FeatureHost.Severity.INFO);
        }
        return back("saved", false, null);
    }

    // ------------------------------------------------------------------ page

    private static final Map<String, String> MESSAGES = Map.ofEntries(
            Map.entry("unavailable", "The lag detective is not available right now."),
            Map.entry("rate", "Too many diagnoses in a short time. Wait a few minutes."),
            Map.entry("badnumber", "One of the numbers is outside its range. Nothing was changed."),
            Map.entry("saved", "The settings were saved."));

    private static FeatureResponse back(String code, boolean error, String id) {
        return FeatureResponse.redirect(PAGE + "?m=" + code + (error ? "&e=1" : "") + (id == null ? "" : "&id=" + id));
    }

    private FeatureResponse page(FeatureRequest r) {
        LagDetective e = engine;
        if (e == null || host == null) {
            return FeatureResponse.page("Lag detective", M3.banner("info", "This page is not available right now.", "info"));
        }
        boolean admin = r.isMainAdmin();
        boolean write = r.can(WRITE);
        StringBuilder html = new StringBuilder("<div style=\"display:flex;flex-direction:column;gap:16px;max-width:980px\">");
        String code = r.query("m");
        String text = r.query("t");
        boolean err = r.query("e") != null;
        if (text != null && !text.isBlank()) {
            html.append(M3.banner(err ? "error" : "check_circle", M3.esc(PropsFile.clean(text, 300)), err ? "err" : "ok"));
        } else if (code != null && MESSAGES.containsKey(code)) {
            html.append(M3.banner(err ? "error" : "check_circle", M3.esc(MESSAGES.get(code)), err ? "err" : "ok"));
        }
        LagDetective.Progress progress = e.progress();
        html.append(runSection(e, progress, write));
        String id = r.query("id");
        Optional<LagDiagnosis> shown = id == null || id.isBlank() ? e.latest() : e.byId(id.length() > 40 ? "" : id);
        if (shown.isPresent()) {
            html.append(diagnosisSection(shown.get(), id != null && !id.isBlank()));
        } else {
            html.append(M3.section("search", "Diagnosis", null, M3.empty("troubleshoot", "No diagnosis yet",
                    write ? "Press the button above while the server lags." : "Somebody with the right to run it can start one.")));
        }
        html.append(historySection(e.history(), shown.map(LagDiagnosis::id).orElse("")));
        html.append(settingsSection(e.settings(), admin));
        if (progress != null) {
            html.append("<span data-lag-running hidden></span><script>(function(){var t=setInterval(function(){"
                    + "if(!document.querySelector('[data-lag-running]')){clearInterval(t);return;}"
                    + "fetch(location.href,{credentials:'same-origin',cache:'no-store'}).then(function(r){return r.text();}).then(function(x){"
                    + "if(x.indexOf('data-lag-running')<0){clearInterval(t);location.reload();}}).catch(function(){});},3000);})();</script>");
        }
        return FeatureResponse.page("Lag detective", html.append("</div>").toString());
    }

    private String runSection(LagDetective e, LagDetective.Progress progress, boolean write) {
        StringBuilder b = new StringBuilder();
        LagCollector c = collector.get();
        boolean spark = c != null && c.sparkInstalled();
        b.append("<div style=\"color:var(--onv);font-size:14px\">Collects evidence while the server lags: TPS and MSPT history, loaded chunks and entities, the most crowded chunks")
                .append(spark ? ", and a short spark profile that shows which plugin uses the tick time" : ". spark is not installed here, so there is no exact plugin attribution")
                .append(". It ranks the suspects and tells you what to do. It never changes anything by itself.</div>");
        if (progress != null) {
            b.append(M3.row("hourglass_top", "Diagnosis running", M3.esc(progress.step()) + " &middot; started " + M3.esc(STAMP.format(Instant.ofEpochMilli(progress.startedAt()))),
                    M3.chip("Running", "info"), null));
        } else if (write) {
            b.append("<form action=\"").append(PAGE).append("/run\" method=\"post\" style=\"margin:0\">")
                    .append(M3.button("filled", "troubleshoot", "Why is it lagging now?", null)).append("</form>");
        }
        b.append("<div style=\"display:flex;gap:8px;flex-wrap:wrap\">").append(M3.linkButton("outline", "psychology", "Open Intelligence", "/intelligence", null)).append("</div>");
        return M3.section("troubleshoot", "Run a diagnosis", spark ? M3.chip("spark available", "ok") : M3.chip("no spark", "neutral"), b.toString());
    }

    private String diagnosisSection(LagDiagnosis d, boolean older) {
        StringBuilder b = new StringBuilder();
        String tone = LagDiagnosis.CRITICAL.equals(d.severity()) ? "err" : LagDiagnosis.WARN.equals(d.severity()) ? "warn" : "ok";
        String label = LagDiagnosis.CRITICAL.equals(d.severity()) ? "Server is lagging" : LagDiagnosis.WARN.equals(d.severity()) ? "Some slowdown" : "Running smoothly";
        b.append(M3.banner(LagDiagnosis.OK.equals(d.severity()) ? "check_circle" : "warning", M3.esc(d.headline()), tone));
        b.append("<div style=\"color:var(--onv);font-size:13px\">").append(M3.esc(STAMP.format(Instant.ofEpochMilli(d.time())))).append(" &middot; started by ")
                .append(M3.esc(d.trigger())).append(d.sparkUsed() ? " &middot; measured with spark" : " &middot; without a spark profile").append("</div>");
        if (d.suspects().isEmpty()) {
            b.append(M3.empty("check_circle", "Nothing stands out", "No plugin, entity crowd, chunk count or memory use looks like a problem."));
        }
        int rank = 0;
        for (LagDiagnosis.Suspect s : d.suspects()) {
            rank++;
            StringBuilder card = new StringBuilder("<div style=\"background:var(--bg);border-radius:20px;padding:14px 16px;display:flex;flex-direction:column;gap:8px\">");
            card.append("<div style=\"display:flex;gap:8px;align-items:center;flex-wrap:wrap\"><span style=\"font-weight:700;font-size:15px\">").append(rank).append(". ").append(M3.esc(s.title())).append("</span>")
                    .append(M3.chip("Impact " + s.impact(), s.impact() >= 40 ? "err" : s.impact() >= 15 ? "warn" : "neutral"))
                    .append(M3.chip("Confidence " + s.confidence(), s.confidence() >= 70 ? "ok" : "neutral")).append(M3.chip(kindLabel(s.kind()), "info")).append("</div>");
            card.append("<div style=\"font-size:14px\">").append(M3.esc(s.explanation())).append("</div>");
            if (!s.evidence().isEmpty()) {
                card.append("<ul style=\"margin:0;padding-left:20px;font-size:13px;color:var(--onv);font-family:'JetBrains Mono',monospace;overflow-wrap:anywhere\">");
                for (String line : s.evidence()) {
                    card.append("<li>").append(M3.esc(line)).append("</li>");
                }
                card.append("</ul>");
            }
            card.append("<div style=\"font-size:14px\"><b>Recommended action:</b> ").append(M3.esc(s.recommendation())).append("</div></div>");
            b.append(card);
        }
        b.append("<div style=\"font-weight:600;margin-top:4px\">Facts behind it</div><ul style=\"margin:0;padding-left:20px;font-size:13px;color:var(--onv);line-height:20px\">");
        for (String fact : d.facts()) {
            b.append("<li>").append(M3.esc(fact)).append("</li>");
        }
        b.append("</ul>");
        return M3.section("search", older ? "Earlier diagnosis" : "Latest diagnosis", M3.chip(label, tone), b.toString());
    }

    private static String kindLabel(String kind) {
        return switch (kind) {
            case "plugin" -> "Plugin";
            case "entities" -> "Entities";
            case "chunks" -> "Chunks";
            case "redstone" -> "Redstone";
            case "block-entities" -> "Block entities";
            case "lighting" -> "Lighting";
            case "network" -> "Network";
            case "memory" -> "Memory";
            case "tasks" -> "Tasks";
            case "listeners" -> "Listeners";
            default -> "Server";
        };
    }

    private String historySection(List<LagDiagnosis> history, String selected) {
        StringBuilder b = new StringBuilder();
        if (history.isEmpty()) {
            b.append(M3.empty("history", "No history yet", null));
        }
        for (LagDiagnosis d : history) {
            String tone = LagDiagnosis.CRITICAL.equals(d.severity()) ? "err" : LagDiagnosis.WARN.equals(d.severity()) ? "warn" : "ok";
            String head = d.headline().length() > 140 ? d.headline().substring(0, 140) + "..." : d.headline();
            b.append("<a href=\"").append(PAGE).append("?id=").append(M3.esc(d.id())).append("\" style=\"text-decoration:none;color:inherit\">")
                    .append(M3.row(d.id().equals(selected) ? "radio_button_checked" : "history", M3.esc(STAMP.format(Instant.ofEpochMilli(d.time()))) + " &middot; " + M3.esc(d.trigger()),
                            M3.esc(head), M3.chip(d.sparkUsed() ? "spark" : "heuristic", d.sparkUsed() ? "ok" : "neutral") + M3.chip(d.severity(), tone), null)).append("</a>");
        }
        return M3.section("history", "Last diagnoses", M3.chip(history.size() + " of " + LagDetective.HISTORY, "neutral"), b.toString());
    }

    private String settingsSection(LagDetective.Settings s, boolean admin) {
        StringBuilder b = new StringBuilder();
        if (!admin) {
            b.append("<div style=\"color:var(--onv);font-size:14px\">Only the main admin can change these settings.</div>");
        }
        String dis = admin ? "" : " disabled";
        b.append("<form action=\"").append(PAGE).append("/settings\" method=\"post\" style=\"display:flex;flex-direction:column;gap:12px;margin:0\">")
                .append("<label style=\"display:flex;gap:8px;align-items:center\"><input type=\"checkbox\" name=\"auto\" value=\"1\"").append(s.auto() ? " checked" : "").append(dis)
                .append("> Start a diagnosis by itself when the server stays slow</label>")
                .append(M3.field("TPS below", "<input name=\"tps\" inputmode=\"numeric\" value=\"" + (int) s.tpsBelow() + "\"" + dis + ">", "var(--scl)"))
                .append(M3.field("MSPT above (milliseconds per tick)", "<input name=\"mspt\" inputmode=\"numeric\" value=\"" + (int) s.msptAbove() + "\"" + dis + ">", "var(--scl)"))
                .append(M3.field("Checks in a row (ten seconds apart)", "<input name=\"samples\" inputmode=\"numeric\" value=\"" + s.samples() + "\"" + dis + ">", "var(--scl)"))
                .append(M3.field("Wait at least this many minutes between automatic diagnoses", "<input name=\"cooldown\" inputmode=\"numeric\" value=\"" + s.cooldownMinutes() + "\"" + dis + ">", "var(--scl)"))
                .append("<label style=\"display:flex;gap:8px;align-items:center\"><input type=\"checkbox\" name=\"spark\" value=\"1\"").append(s.useSpark() ? " checked" : "").append(dis)
                .append("> Take a spark profile (when spark is available)</label>")
                .append(M3.field("Profile length (seconds)", "<input name=\"seconds\" inputmode=\"numeric\" value=\"" + s.profileSeconds() + "\"" + dis + ">", "var(--scl)"));
        if (admin) {
            b.append("<div>").append(M3.button("filled", "save", "Save settings", null)).append("</div>");
        }
        b.append("</form>");
        return M3.section("tune", "Settings", null, b.toString());
    }

    // ------------------------------------------------------------------ MCP

    /** The MCP tool {@code get_lag_diagnosis}: the latest (or a named) diagnosis, or the list of the last ones. Read-only. */
    public static McpResult mcpDiagnosis(Map<String, Object> args) {
        LagDetective e = LagDetective.Holder.current();
        if (e == null) {
            return McpResult.error("The lag detective is not running on this server.");
        }
        Object view = args == null ? null : args.get("view");
        Object id = args == null ? null : args.get("id");
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("running", e.running());
        if ("history".equals(view)) {
            List<Object> list = new ArrayList<>();
            for (LagDiagnosis d : e.history()) {
                list.add(McpJson.obj("id", d.id(), "time", d.time(), "trigger", d.trigger(), "severity", d.severity(), "headline", d.headline(), "sparkUsed", d.sparkUsed()));
            }
            out.put("history", list);
            return McpResult.okJson(out);
        }
        Optional<LagDiagnosis> d = id instanceof String s && !s.isBlank() ? e.byId(s) : e.latest();
        if (d.isEmpty()) {
            out.put("diagnosis", null);
            out.put("note", id instanceof String s && !s.isBlank() ? "No diagnosis with that id." : "No diagnosis has been run yet. A person starts one with the button on the Lag detective page.");
            return McpResult.okJson(out);
        }
        out.put("diagnosis", d.get().toMap());
        return McpResult.okJson(out);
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
            "Lag detective", "Run a diagnosis", "Why is it lagging now?", "Diagnosis running", "Running", "spark available", "no spark", "Open Intelligence",
            "Diagnosis", "No diagnosis yet", "Press the button above while the server lags.", "Somebody with the right to run it can start one.",
            "Latest diagnosis", "Earlier diagnosis", "Server is lagging", "Some slowdown", "Running smoothly", "Nothing stands out",
            "No plugin, entity crowd, chunk count or memory use looks like a problem.", "Recommended action:", "Facts behind it",
            "Plugin", "Entities", "Chunks", "Redstone", "Block entities", "Lighting", "Network", "Memory", "Tasks", "Listeners", "Server",
            "Last diagnoses", "No history yet", "spark", "heuristic", "Settings", "Only the main admin can change these settings.",
            "Start a diagnosis by itself when the server stays slow", "TPS below", "MSPT above (milliseconds per tick)", "Checks in a row (ten seconds apart)",
            "Wait at least this many minutes between automatic diagnoses", "Take a spark profile (when spark is available)", "Profile length (seconds)", "Save settings",
            "Collects evidence while the server lags: TPS and MSPT history, loaded chunks and entities, the most crowded chunks",
            ", and a short spark profile that shows which plugin uses the tick time", ". spark is not installed here, so there is no exact plugin attribution",
            ". It ranks the suspects and tells you what to do. It never changes anything by itself.",
            "This page is not available right now.", "N of 20", "Impact N", "Confidence N", "measured with spark", "without a spark profile", "started by ..."));

    static {
        TEXTS.addAll(MESSAGES.values());
    }
}
