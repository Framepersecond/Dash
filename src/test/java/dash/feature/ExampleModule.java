package dash.feature;

import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * Reference module: uses every extension point of {@link FeatureModule}. It lives in {@code src/test} only and is never in
 * the production registry; the tests register it themselves. Copy it as the starting point of a real module.
 *
 * <p>Test knobs (public fields) let the tests make it fail on purpose.
 */
public final class ExampleModule implements FeatureModule {
    public static final String READ = "dash.web.example.read";
    public static final String WRITE = "dash.web.example.write";

    /** Everything the lifecycle and handlers did, in order (for the tests). */
    public final List<String> events = new CopyOnWriteArrayList<>();
    public final AtomicInteger handlerCalls = new AtomicInteger();
    public final AtomicInteger actionCalls = new AtomicInteger();
    public final AtomicInteger jobRuns = new AtomicInteger();
    public final List<String> jobThreads = new CopyOnWriteArrayList<>();
    public volatile int badge = 3;
    public volatile boolean failEnable;
    public volatile boolean failDisable;
    public volatile boolean failPage;
    public volatile boolean failCard;
    public volatile boolean failBadge;
    public volatile boolean failJob;
    public volatile String lastReason = "";
    public volatile String lastEchoUser = "";
    private final String id;

    public ExampleModule() {
        this("example");
    }

    public ExampleModule(String id) {
        this.id = id;
    }

    @Override
    public String id() {
        return id;
    }

    @Override
    public String displayName() {
        return "Example <module>";
    }

    @Override
    public List<Route> routes() {
        return List.of(
                // A page inside the panel shell; the host has already checked session, permission and CSRF.
                Route.get("/" + id, READ, request -> {
                    handlerCalls.incrementAndGet();
                    if (failPage) {
                        throw new IllegalStateException("boom <script>alert(1)</script>");
                    }
                    return FeatureResponse.page("Example page", "<p data-example=\"1\">Hello " + request.user() + "</p>");
                }),
                // A POST route that only the main admin may call.
                Route.post("/" + id + "/admin-echo", WRITE, request -> {
                    handlerCalls.incrementAndGet();
                    lastEchoUser = request.user();
                    return FeatureResponse.text("echo:" + request.param("text", ""));
                }).adminOnly(),
                // Tries to misuse the response headers.
                Route.get("/" + id + "/headers", READ, request -> FeatureResponse.text("h")
                        .withHeader("Set-Cookie", "dash_auth=stolen")
                        .withHeader("Content-Security-Policy", "default-src *")
                        .withHeader("Cache-Control", "public, max-age=3600")
                        .withHeader("Content-Disposition", "attachment; filename=\"x.txt\"")),
                Route.get("/" + id + "/cache", READ, request -> FeatureResponse.text("c")
                        .withHeader("Cache-Control", "private, max-age=5")),
                Route.get("/" + id + "/redirect", READ, request -> FeatureResponse.redirect("/" + id)),
                Route.get("/" + id + "/evil-redirect", READ, request -> FeatureResponse.redirect("https://evil.example/")),
                Route.get("/" + id + "/null", READ, request -> null));
    }

    @Override
    public List<ApiEndpoint> apiEndpoints() {
        return List.of(
                ApiEndpoint.get("status", READ, request -> FeatureResponse.json("{\"ok\":true,\"user\":"
                        + FeatureResponse.quote(request.user()) + ",\"admin\":" + request.isMainAdmin() + "}")),
                ApiEndpoint.post("echo", WRITE, request -> {
                    handlerCalls.incrementAndGet();
                    return FeatureResponse.json("{\"body\":" + FeatureResponse.quote(request.body()) + ",\"form\":"
                            + FeatureResponse.quote(request.form("a") == null ? "" : request.form("a")) + ",\"q\":"
                            + FeatureResponse.quote(request.query("q") == null ? "" : request.query("q")) + "}");
                }));
    }

    @Override
    public List<Action> actions() {
        String prefix = id.replace('-', '_');
        return List.of(
                Action.of(prefix + "_ping", WRITE, request -> {
                    actionCalls.incrementAndGet();
                    return ActionResult.ok("pong " + request.user());
                }),
                Action.of(prefix + "_admin", WRITE, request -> {
                    actionCalls.incrementAndGet();
                    return ActionResult.ok("admin ok");
                }).adminOnly(),
                Action.of(prefix + "_guarded", WRITE, request -> {
                    actionCalls.incrementAndGet();
                    lastReason = request.form("reason") == null ? "" : request.form("reason");
                    return ActionResult.ok("guarded ok");
                }).withGuardrails(),
                Action.of(prefix + "_denied", WRITE, request -> {
                    actionCalls.incrementAndGet();
                    return ActionResult.failed("nothing to do");
                }),
                Action.of(prefix + "_fail", WRITE, request -> {
                    actionCalls.incrementAndGet();
                    throw new IllegalStateException("action boom");
                }));
    }

    @Override
    public List<NavItem> navItems() {
        return List.of(NavItem.of("Example", "/" + id, "science", READ).inGroup("Operate").inRail().withBadge(() -> {
            if (failBadge) {
                throw new IllegalStateException("badge boom");
            }
            return badge;
        }));
    }

    @Override
    public List<DashboardCard> dashboardCards() {
        return List.of(new DashboardCard("summary", "Example <card>", "science", READ, () -> {
            if (failCard) {
                throw new IllegalStateException("card boom");
            }
            return "<div data-example-card=\"1\">card body</div>";
        }));
    }

    @Override
    public List<SettingsSection> settingsSections() {
        return List.of(new SettingsSection("main", "Example settings", "tune", READ,
                () -> "<div data-example-section=\"1\">section body</div>"));
    }

    @Override
    public List<BackgroundJob> backgroundJobs() {
        return List.of(
                new BackgroundJob("tick", 0L, 1_000L, host -> {
                    jobThreads.add(Thread.currentThread().getName() + "|daemon=" + Thread.currentThread().isDaemon());
                    jobRuns.incrementAndGet();
                    if (failJob) {
                        throw new IllegalStateException("job boom");
                    }
                }),
                new BackgroundJob("tock", 0L, 1_000L, host -> jobThreads.add(Thread.currentThread().getName() + "|daemon="
                        + Thread.currentThread().isDaemon())));
    }

    @Override
    public List<String> translations() {
        return List.of("Example page", "Example settings", "Hello from the example module");
    }

    @Override
    public void onEnable(FeatureHost host) throws Exception {
        events.add("enable");
        if (failEnable) {
            throw new IllegalStateException("enable boom");
        }
    }

    @Override
    public void onDisable() throws Exception {
        events.add("disable");
        if (failDisable) {
            throw new IllegalStateException("disable boom");
        }
    }

    /** Permissions this module uses (the tests grant them to users). */
    public static Set<String> permissions() {
        return Set.of(READ, WRITE);
    }

    /** A copy of the event list (for assertions). */
    public List<String> eventsCopy() {
        return new ArrayList<>(events);
    }
}
