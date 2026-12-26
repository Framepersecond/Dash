package dash.lag;

import dash.feature.FeatureHost;
import dash.feature.FeatureModule;
import dash.feature.FeatureRequest;
import dash.feature.FeatureResponse;
import dash.mcp.McpJson;
import dash.mcp.McpResult;
import dash.ops.Limiter;
import dash.ops.OpsUi;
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
        StringBuilder html = new StringBuilder();
        String code = r.query("m");
        String text = r.query("t");
        boolean err = r.query("e") != null;
        if (text != null && !text.isBlank()) {
            html.append(OpsUi.flash(PropsFile.clean(text, 300), err));
        } else if (code != null && MESSAGES.containsKey(code)) {
            html.append(OpsUi.flash(MESSAGES.get(code), err));
        }
        LagDetective.Progress progress = e.progress();
        String id = r.query("id");
        Optional<LagDiagnosis> shown = id == null || id.isBlank() ? e.latest() : e.byId(id.length() > 40 ? "" : id);
        LagCollector c = collector.get();
        LagView.Model model = new LagView.Model(progress, c != null && c.sparkInstalled(), shown.orElse(null), id != null && !id.isBlank(), r.can(dash.playeredit.EntitiesModule.READ),
                e.history(), e.settings(), admin, write, System.currentTimeMillis());
        html.append(LagView.body(model));
        return FeatureResponse.page("Lag detective", OpsUi.page("lag", System.currentTimeMillis(), html.toString()));
    }

    /** The entity list filtered for an entity suspect: "world x,z" gives the world, a type name gives the type. */
    public static String entityLink(String name) {
        String n = name == null ? "" : name.trim();
        java.util.regex.Matcher m = java.util.regex.Pattern.compile("(\\S+) (-?[0-9]+),(-?[0-9]+)").matcher(n);
        if (m.matches()) {
            return dash.playeredit.EntitiesModule.filterLink(m.group(1), null);
        }
        if (n.isEmpty() || n.equals("entity count")) {
            return dash.playeredit.EntitiesModule.filterLink(null, null);
        }
        return dash.playeredit.EntitiesModule.filterLink(null, n.toLowerCase(Locale.ROOT).replace(' ', '_'));
    }

    static String kindLabel(String kind) {
        return switch (kind) {
            case "plugin" -> dash.web.Words.pick("Plugin", "Mod");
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
            dash.web.Words.pick("No plugin, entity crowd, chunk count or memory use looks like a problem.", "No mod, entity crowd, chunk count or memory use looks like a problem."), "Recommended action:", "Facts behind it",
            dash.web.Words.pick("Plugin", "Mod"), "Entities", "Chunks", "Redstone", "Block entities", "Lighting", "Network", "Memory", "Tasks", "Listeners", "Server",
            "Last diagnoses", "No history yet", "spark", "heuristic", "Settings", "Only the main admin can change these settings.",
            "Start a diagnosis by itself when the server stays slow", "TPS below", "MSPT above (milliseconds per tick)", "Checks in a row (ten seconds apart)",
            "Wait at least this many minutes between automatic diagnoses", "Take a spark profile (when spark is available)", "Profile length (seconds)", "Save settings",
            "Collects evidence while the server lags: TPS and MSPT history, loaded chunks and entities, the most crowded chunks",
            dash.web.Words.pick(", and a short spark profile that shows which plugin uses the tick time", ", and a short spark profile that shows which mod uses the tick time"), dash.web.Words.pick(". spark is not installed here, so there is no exact plugin attribution", ". spark is not installed here, so there is no exact mod attribution"),
            ". It ranks the suspects and tells you what to do. It never changes anything by itself.",
            "This page is not available right now.", "Show these entities", "N of 20", "Impact N", "Confidence N", "measured with spark", "without a spark profile", "started by ..."));

    static {
        TEXTS.addAll(MESSAGES.values());
    }

    static {
        TEXTS.addAll(LagView.texts());
    }
}
