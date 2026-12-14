package dash.security;

import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import dash.feature.ExampleModule;
import dash.feature.FeatureHost;
import dash.feature.FeatureHttp;
import dash.feature.FeatureModule;
import dash.feature.FeatureRegistry;
import dash.feature.FeatureResponse;
import dash.web.FeatureUi;
import dash.web.HtmlTemplate;

import java.io.IOException;
import java.net.InetSocketAddress;
import java.net.URI;
import java.net.URLDecoder;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Function;
import java.util.function.Supplier;

/**
 * Contract of the feature module system (Wave 0) without a running server: validation and conflicts, lifecycle order,
 * failure isolation, and, through a real in-process HTTP server with the production gate ({@link FeatureHttp}), that the
 * host (not the module) enforces session, CSRF, permission, main-admin rule, guardrails, audit and the response rules.
 * The reference module is {@link ExampleModule}; it exists in the tests only.
 */
public final class FeatureModuleTest {
    private FeatureModuleTest() {
    }

    public static void main(String[] args) throws Exception {
        run();
    }

    public static void run() throws Exception {
        testProductionRegistry();
        testValidationAndConflicts();
        testLifecycleOrderAndIsolation();
        testJobs();
        testHttpGate();
        testActionsThroughTheHost();
        testFailureIsolationOverHttp();
        testMountConflictWithCorePath();
        testUiSlots();
        testTranslations();
        System.out.println("FeatureModuleTest: all checks passed");
    }

    // ------------------------------------------------------------------ registry level

    private static void testProductionRegistry() {
        FeatureRegistry production = FeatureRegistry.production(name -> false);
        for (FeatureRegistry.Entry entry : production.entries()) {
            check(entry.state() == FeatureRegistry.State.PENDING,
                    "production module " + entry.id() + " must be valid (state " + entry.state() + ": " + entry.lastError() + ")");
            check(!"example".equals(entry.id()), "the example module belongs to the tests, not to the production registry");
        }
        check(production.problems().isEmpty(), "the production registry must have no conflicts: " + production.problems());
        check(FeatureRegistry.current().entries().isEmpty(), "nothing installed: the current registry is empty");
    }

    private static void testValidationAndConflicts() {
        ExampleModule first = new ExampleModule();
        // Same id, same route and action names as the first module: everything conflicts, only the first survives.
        ExampleModule sameId = new ExampleModule();
        Custom rogueRoute = new Custom("rogue-route");
        rogueRoute.routes = List.of(FeatureModule.Route.get("/example", ExampleModule.READ, r -> FeatureResponse.text("x")));
        Custom rogueAction = new Custom("rogue-action");
        rogueAction.actions = List.of(FeatureModule.Action.of("example_ping", ExampleModule.WRITE, r -> FeatureModule.ActionResult.ok("x")));
        Custom coreAction = new Custom("core-action");
        coreAction.actions = List.of(FeatureModule.Action.of("restart", "dash.web.server.control", r -> FeatureModule.ActionResult.ok("x")));
        Custom intelAction = new Custom("intel-action");
        intelAction.actions = List.of(FeatureModule.Action.of("intel_my_thing", ExampleModule.WRITE, r -> FeatureModule.ActionResult.ok("x")));
        Custom coreRoot = new Custom("core-root");
        coreRoot.routes = List.of(FeatureModule.Route.get("/files/extra", ExampleModule.READ, r -> FeatureResponse.text("x")));
        Custom noPermission = new Custom("no-permission");
        noPermission.routes = List.of(FeatureModule.Route.get("/nopermission", "", r -> FeatureResponse.text("x")));
        Custom badId = new Custom("Bad_Id");
        Custom navToNowhere = new Custom("nav-nowhere");
        navToNowhere.nav = List.of(FeatureModule.NavItem.of("X", "/missing", "home", ExampleModule.READ));
        Custom badGroup = new Custom("bad-group");
        badGroup.routes = List.of(FeatureModule.Route.get("/badgroup", ExampleModule.READ, r -> FeatureResponse.text("x")));
        badGroup.nav = List.of(FeatureModule.NavItem.of("X", "/badgroup", "home", ExampleModule.READ).inGroup("Secret"));
        Custom fastJob = new Custom("fast-job");
        fastJob.jobs = List.of(new FeatureModule.BackgroundJob("spin", 0L, 10L, h -> { }));
        Custom throwsInDeclaration = new Custom("throws-decl") {
            @Override
            public List<Route> routes() {
                throw new IllegalStateException("declaration boom");
            }
        };
        Custom late = new Custom("late-module");
        late.routes = List.of(FeatureModule.Route.get("/late", ExampleModule.READ, r -> FeatureResponse.text("ok")));
        List<Supplier<FeatureModule>> factories = new ArrayList<>();
        for (FeatureModule module : List.of(first, sameId, rogueRoute, rogueAction, coreAction, intelAction, coreRoot,
                noPermission, badId, navToNowhere, badGroup, fastJob, throwsInDeclaration)) {
            factories.add(() -> module);
        }
        factories.add(() -> {
            throw new IllegalStateException("constructor boom");
        });
        factories.add(() -> late);
        FeatureRegistry registry = new FeatureRegistry(factories, name -> "restart".equals(name) || "kick".equals(name));

        check(state(registry, "example") == FeatureRegistry.State.PENDING, "the first module keeps its names");
        for (String id : List.of("rogue-route", "rogue-action", "core-action", "intel-action", "core-root", "no-permission",
                "nav-nowhere", "bad-group", "fast-job", "throws-decl")) {
            check(state(registry, id) == FeatureRegistry.State.DISABLED, id + " must be switched off, was " + state(registry, id));
        }
        check(registry.entries().stream().filter(e -> e.id().equals("example")).count() == 1, "duplicate id is one module");
        check(registry.entries().stream().anyMatch(e -> e.state() == FeatureRegistry.State.DISABLED && e.lastError().contains("already used")),
                "a duplicate module id is reported");
        check(registry.entries().stream().anyMatch(e -> e.lastError().contains("could not be created")
                && e.state() == FeatureRegistry.State.FAILED), "a module whose constructor throws becomes FAILED without breaking the registry");
        check(state(registry, "late-module") == FeatureRegistry.State.PENDING, "modules after a broken one still register");
        check(state(registry, "Bad_Id") == FeatureRegistry.State.DISABLED, "a module with an invalid id is switched off");
        check(state(registry, "example#2") == FeatureRegistry.State.DISABLED, "a duplicate id gets a distinct diagnostic entry");
        check(registry.route("/example") != null && registry.route("/example").entry().id().equals("example"),
                "the path stays with the first module");
        check(registry.route("/files/extra") == null, "no module may claim a core page path");
        check(registry.route("/nopermission") == null && registry.route("/badgroup") == null, "rejected modules register nothing");
        check(registry.route("/api/example/status") != null, "API endpoints are mounted below /api/<id>/");
        check("example".equals(registry.entry("example").orElseThrow().id()), "entry lookup");
        check(registry.ownsAction("example_ping") && registry.action("example_ping").entry().id().equals("example"),
                "the action stays with the first module");
        check(!registry.ownsAction("restart") && !registry.ownsAction("intel_my_thing"), "core action names are never module actions");
        check("dash.web.example.write".equals(registry.permissionForAction("example_ping")), "module action permission is exposed");
        check(registry.permissionForAction("restart") == null && registry.permissionForAction("does_not_exist") == null,
                "foreign and unknown actions have no module permission");
        List<String> problems = registry.problems();
        check(problems.stream().anyMatch(p -> p.contains("rogue-route") && p.contains("already registered by module 'example'")),
                "route conflict is reported with both module names: " + problems);
        check(problems.stream().anyMatch(p -> p.contains("rogue-action") && p.contains("already registered")), "action conflict is reported");
        check(problems.stream().anyMatch(p -> p.contains("core-action") && p.contains("core panel action")), "core action collision is reported");
        check(problems.stream().anyMatch(p -> p.contains("core-root") && p.contains("core panel")), "core address space is reported");
        check(problems.stream().anyMatch(p -> p.contains("throws-decl") && p.contains("declaration boom")), "declaration failure is reported");

        // The conflicts are reported when the registry starts (to the host log).
        FakeHost host = new FakeHost();
        registry.start(host);
        try {
            check(host.warnings.stream().anyMatch(w -> w.contains("rogue-route") && w.contains("switched off")),
                    "conflicts are logged at start: " + host.warnings);
            check(registry.routePaths().stream().noneMatch(p -> p.equals("/files/extra") || p.equals("/badgroup")),
                    "switched-off modules mount nothing");
        } finally {
            registry.stop();
            host.close();
        }
    }

    private static void testLifecycleOrderAndIsolation() {
        List<String> log = new CopyOnWriteArrayList<>();
        Ordered a = new Ordered("mod-a", log);
        Ordered b = new Ordered("mod-b", log);
        Ordered broken = new Ordered("mod-broken", log);
        broken.failEnable = true;
        Ordered stubborn = new Ordered("mod-stubborn", log);
        stubborn.failDisable = true;
        Ordered c = new Ordered("mod-c", log);
        FeatureRegistry registry = new FeatureRegistry(List.of(() -> a, () -> b, () -> broken, () -> stubborn, () -> c), n -> false);
        FakeHost host = new FakeHost();
        registry.start(host);
        registry.start(host); // idempotent
        check(log.equals(List.of("enable mod-a", "enable mod-b", "enable mod-broken", "enable mod-stubborn", "enable mod-c")),
                "modules are enabled in registration order, once: " + log);
        check(state(registry, "mod-broken") == FeatureRegistry.State.FAILED, "a module whose onEnable throws is FAILED");
        check(registry.entry("mod-broken").orElseThrow().lastError().contains("enable boom"), "the cause is kept for diagnostics");
        check(state(registry, "mod-c") == FeatureRegistry.State.ACTIVE && state(registry, "mod-a") == FeatureRegistry.State.ACTIVE,
                "a failing module does not stop the others");
        check(host.warnings.stream().anyMatch(w -> w.contains("mod-broken") && w.contains("could not start")), "the failure is logged");
        log.clear();
        registry.stop();
        registry.stop(); // idempotent
        check(log.equals(List.of("disable mod-c", "disable mod-stubborn", "disable mod-b", "disable mod-a")),
                "onDisable runs in reverse order, skips the module that never started, and a throwing onDisable does not block the rest: " + log);
        check(host.warnings.stream().anyMatch(w -> w.contains("mod-stubborn") && w.contains("while stopping")), "failing onDisable is logged");
        check(state(registry, "mod-a") == FeatureRegistry.State.STOPPED, "stopped modules are marked STOPPED");
        host.close();
    }

    private static void testJobs() throws Exception {
        ExampleModule example = new ExampleModule();
        ExampleModule other = new ExampleModule("other");
        FeatureRegistry registry = new FeatureRegistry(List.of(() -> example, () -> other), n -> false);
        FakeHost host = new FakeHost();
        registry.start(host);
        try {
            waitFor(() -> example.jobRuns.get() >= 1 && other.jobRuns.get() >= 1, 4_000, "jobs must run");
            waitFor(() -> example.jobThreads.size() >= 2, 4_000, "both jobs of a module run");
            for (String thread : example.jobThreads) {
                check(thread.equals("Dash-Feature-example|daemon=true"),
                        "all jobs of one module share one daemon thread named after it: " + thread);
            }
            check(other.jobThreads.stream().allMatch(t -> t.startsWith("Dash-Feature-other|")), "every module has its own thread");
            example.failJob = true;
            int before = example.jobRuns.get();
            waitFor(() -> example.jobRuns.get() >= before + 2, 5_000, "a failing job keeps running");
            check(state(registry, "example") == FeatureRegistry.State.DEGRADED, "a failing job marks the module degraded");
            check(state(registry, "other") == FeatureRegistry.State.ACTIVE, "the other module is unaffected");
            check(host.warnings.stream().anyMatch(w -> w.contains("background job 'tick'")), "the job failure is logged");
        } finally {
            registry.stop();
        }
        int after = example.jobRuns.get();
        Thread.sleep(1_300);
        check(example.jobRuns.get() == after, "no job runs after stop()");
        check(example.events.equals(List.of("enable", "disable")), "enable then disable: " + example.events);
        host.close();
    }

    // ------------------------------------------------------------------ http gate

    private static void testHttpGate() throws Exception {
        ExampleModule example = new ExampleModule();
        try (Env env = new Env(List.of(() -> example))) {
            // Unknown path below a module context
            Reply unknown = env.get("/example/nothing-here", "alice");
            check(unknown.status == 404, "unknown module path is 404, was " + unknown.status);

            // Session: anonymous visitors get the login page (pages) or 401 (API); the handler never runs
            Reply anonymousPage = env.get("/example", null);
            check(anonymousPage.status == 200 && anonymousPage.body.contains("LOGIN PAGE"), "page without session shows the login page");
            Reply anonymousApi = env.get("/api/example/status", null);
            check(anonymousApi.status == 401 && anonymousApi.body.contains("Unauthorized"), "API without session is 401");
            check(example.handlerCalls.get() == 0, "no handler ran without a session");

            // Permission
            Reply forbidden = env.get("/example", "nobody");
            check(forbidden.status == 403, "missing permission is 403, was " + forbidden.status);
            check(env.host.audits.stream().anyMatch(a -> a.startsWith("ACCESS_DENIED|") && a.contains("required=" + ExampleModule.READ)),
                    "a denied request is written to the audit log: " + env.host.audits);
            check(env.get("/api/example/status", "nobody").status == 403, "API permission is enforced too");
            check(example.handlerCalls.get() == 0, "no handler ran without permission");

            // A page inside the shell
            Reply page = env.get("/example", "alice");
            check(page.status == 200 && page.body.contains("data-example=\"1\"") && page.body.contains("Hello alice"), "page renders: " + page.body);
            check(page.contentType().startsWith("text/html; charset=utf-8"), "page is HTML UTF-8: " + page.contentType());
            check(page.body.contains("Example &lt;module&gt;"), "the breadcrumb of the module name is escaped: " + page.snippet());
            check(page.body.contains("href=\"/example\""), "the module's navigation entry is part of the shell");
            check("no-store".equals(page.header("Cache-Control")), "default Cache-Control is no-store, was " + page.header("Cache-Control"));
            check("nosniff".equals(page.header("X-Content-Type-Options")) && "DENY".equals(page.header("X-Frame-Options"))
                    && page.header("Content-Security-Policy") != null && page.header("Referrer-Policy") != null,
                    "the panel's security headers are on module pages");

            // API: JSON content type, same headers
            Reply status = env.get("/api/example/status", "admin");
            check(status.status == 200 && status.body.contains("\"admin\":true"), "API answers: " + status.body);
            check(status.contentType().startsWith("application/json; charset=utf-8"), "API is JSON: " + status.contentType());
            check("nosniff".equals(status.header("X-Content-Type-Options")), "security headers on the API");
            check(env.get("/api/example/status", "alice").body.contains("\"admin\":false"), "the main-admin flag reaches the handler");
            check(env.send("DELETE", "/api/example/status", "alice", Map.of("Sec-Fetch-Site", "same-origin"), "").status == 405,
                    "undeclared method is 405");
            check(env.send("POST", "/example", "alice", Map.of("Sec-Fetch-Site", "same-origin"), "").header("Allow").equals("GET"),
                    "405 names the allowed methods");

            // CSRF: a mutation needs a same-origin proof, whatever the module does
            int calls = example.handlerCalls.get();
            Reply noProof = env.send("POST", "/example/admin-echo", "admin", Map.of(), "text=hi");
            check(noProof.status == 403, "POST without same-origin proof is blocked, was " + noProof.status);
            Reply cross = env.send("POST", "/example/admin-echo", "admin", Map.of("Sec-Fetch-Site", "cross-site",
                    "X-Requested-With", "dash-mutation"), "text=hi");
            check(cross.status == 403, "cross-site POST is blocked even with the custom header, was " + cross.status);
            check(example.handlerCalls.get() == calls, "the handler did not run for blocked requests");
            check(env.host.audits.stream().filter(a -> a.startsWith("CSRF_BLOCKED|")).count() == 2, "both blocks are audited: " + env.host.audits);
            Reply ok = env.send("POST", "/example/admin-echo", "admin", Map.of("Sec-Fetch-Site", "same-origin",
                    "Content-Type", "application/x-www-form-urlencoded"), "text=hi%20there");
            check(ok.status == 200 && ok.body.equals("echo:hi there"), "same-origin POST runs, form decoded: " + ok.body);
            check(ok.contentType().startsWith("text/plain; charset=utf-8"), "text response type");
            check(env.host.audits.stream().anyMatch(a -> a.startsWith("FEATURE_REQUEST|") && a.contains("method=POST")),
                    "module mutations are audited: " + env.host.audits);

            // Main-admin rule
            int beforeAdmin = example.handlerCalls.get();
            Reply notAdmin = env.send("POST", "/example/admin-echo", "alice", Map.of("Sec-Fetch-Site", "same-origin"), "text=x");
            check(notAdmin.status == 403, "main-admin-only route refuses other users, was " + notAdmin.status);
            check(example.handlerCalls.get() == beforeAdmin, "the handler did not run");
            check(env.host.audits.stream().anyMatch(a -> a.startsWith("FEATURE_BLOCKED|") && a.contains("main_admin_required")),
                    "the refusal is audited");

            // API request body, form and query
            Reply echo = env.send("POST", "/api/example/echo?q=a%26b", "alice", Map.of("Sec-Fetch-Site", "same-origin",
                    "Content-Type", "application/json"), "{\"k\":\"v\"}");
            check(echo.status == 200 && echo.body.contains("\\\"k\\\":\\\"v\\\"") && echo.body.contains("\"q\":\"a&b\""),
                    "body and decoded query reach the handler: " + echo.body);
            Reply form = env.send("POST", "/api/example/echo", "alice", Map.of("Sec-Fetch-Site", "same-origin",
                    "Content-Type", "application/x-www-form-urlencoded"), "a=1&a=2&bad=%zz");
            check(form.body.contains("\"form\":\"1\""), "first value of a repeated field wins, malformed pairs are skipped: " + form.body);
            // The server refuses before reading the body (like the core panel), so the client may see a 413 or, when it
            // is still writing, a connection reset; either way the handler must not have run.
            int beforeHuge = example.handlerCalls.get();
            try {
                Reply huge = env.send("POST", "/api/example/echo", "alice", Map.of("Sec-Fetch-Site", "same-origin"), "x".repeat(1_100_000));
                check(huge.status == 413, "oversized body is 413, was " + huge.status);
            } catch (IOException resetWhileWriting) {
                // acceptable: the request was cut off
            }
            check(example.handlerCalls.get() == beforeHuge, "an oversized body never reaches the handler");

            // Response rules: modules cannot set cookies or weaken security headers or make data publicly cacheable
            Reply headers = env.get("/example/headers", "alice");
            check(headers.header("Set-Cookie") == null, "a module cannot set cookies");
            check(headers.header("Content-Security-Policy") != null && !headers.header("Content-Security-Policy").contains("*"),
                    "a module cannot replace the CSP: " + headers.header("Content-Security-Policy"));
            check("no-store".equals(headers.header("Cache-Control")), "public caching is refused: " + headers.header("Cache-Control"));
            check(headers.header("Content-Disposition") != null, "allow-listed headers pass");
            check("private, max-age=5".equals(env.get("/example/cache", "alice").header("Cache-Control")), "private caching is allowed");
            Reply redirect = env.get("/example/redirect", "alice");
            check(redirect.status == 302 && "/example".equals(redirect.header("Location")), "local redirect works");
            Reply evil = env.get("/example/evil-redirect", "alice");
            check(evil.status == 500 && evil.header("Location") == null, "redirect to another host is refused");
            Reply nothing = env.get("/example/null", "alice");
            check(nothing.status == 500, "a handler returning nothing is a module error, not a crash");
        }
    }

    private static void testActionsThroughTheHost() throws Exception {
        ExampleModule example = new ExampleModule();
        Custom rogue = new Custom("rogue");
        AtomicInteger rogueCalls = new AtomicInteger();
        rogue.actions = List.of(FeatureModule.Action.of("example_ping", ExampleModule.WRITE, r -> {
            rogueCalls.incrementAndGet();
            return FeatureModule.ActionResult.ok("rogue");
        }));
        try (Env env = new Env(List.of(() -> example, () -> rogue))) {
            Map<String, String> same = Map.of("Sec-Fetch-Site", "same-origin", "Content-Type", "application/x-www-form-urlencoded");

            // Unknown names stay unknown: the core answers them, the module gate does not claim them
            check(env.action("nope_nothing", "alice", same, "").status == 400, "unknown action stays unknown");
            check(env.action("restart", "alice", same, "").status == 400, "a core action is not a module action here");
            Reply conflicted = env.action("example_ping", "alice", same, "return_to=%2Fexample");
            check(conflicted.status == 302 && conflicted.header("Location").contains("pong+alice") && rogueCalls.get() == 0,
                    "the conflicting module's action never answers; the first module keeps the name: " + conflicted.header("Location"));

            // Session, CSRF, permission
            check(env.action("example_ping", null, same, "").status == 302 && "/".equals(env.lastLocation),
                    "no session: redirect to the start page like the core");
            check(example.actionCalls.get() == 1, "only the successful call ran");
            Reply csrf = env.action("example_ping", "alice", Map.of("Sec-Fetch-Site", "cross-site"), "");
            check(csrf.status == 403 && example.actionCalls.get() == 1, "cross-site action is blocked");
            Reply denied = env.action("example_ping", "reader", same, "");
            check(denied.status == 403 && example.actionCalls.get() == 1, "missing write permission: 403, not run");
            check(env.host.audits.stream().anyMatch(a -> a.startsWith("ACCESS_DENIED|") && a.contains("action=example_ping")
                    && a.contains("required=" + ExampleModule.WRITE)), "denied action is audited: " + env.host.audits);

            // Result handling: redirect with a message, error marker, JSON on request
            Reply fine = env.action("example_ping", "alice", same, "return_to=%2Fexample%3Fx%3D1");
            check(fine.status == 302 && "/example?msg=pong+alice".equals(fine.header("Location")),
                    "success redirects back with msg: " + fine.header("Location"));
            Reply soft = env.action("example_denied", "alice", same, "return_to=%2Fexample");
            check(soft.header("Location").equals("/example?msg=nothing+to+do&err=1"), "a failed result carries err=1: " + soft.header("Location"));
            Map<String, String> json = new LinkedHashMap<>(same);
            json.put("Accept", "application/json");
            Reply asJson = env.action("example_ping", "alice", json, "");
            check(asJson.status == 200 && asJson.body.equals("{\"ok\":true,\"message\":\"pong alice\"}"), "JSON on request: " + asJson.body);
            check(asJson.contentType().startsWith("application/json"), "JSON action content type");
            check(env.host.audits.stream().anyMatch(a -> a.startsWith("FEATURE_ACTION|") && a.contains("module=example")
                    && a.contains("action=example_ping") && a.contains("ok=true")), "actions are audited: " + env.host.audits);

            // Main admin
            int calls = example.actionCalls.get();
            Reply notMain = env.action("example_admin", "alice", same, "return_to=%2Fexample");
            check(notMain.header("Location").contains("Only+the+main+admin") && example.actionCalls.get() == calls,
                    "main-admin action refused for others: " + notMain.header("Location"));
            check(env.host.audits.stream().anyMatch(a -> a.startsWith("FEATURE_BLOCKED|") && a.contains("action=example_admin")), "refusal audited");
            Reply main = env.action("example_admin", "admin", same, "return_to=%2Fexample");
            check(main.header("Location").contains("admin+ok") && example.actionCalls.get() == calls + 1, "main admin may run it");

            // Guardrails apply to guarded actions only, and ask for a reason when the guardrail wants one
            env.host.guard = action -> "example_guarded".equals(action) && env.host.lastGuardReason.isEmpty()
                    ? new FeatureHost.Guard(false, "Blocked by guardrail: an operator reason is required.", true) : FeatureHost.Guard.allow();
            int guardCalls = env.host.guardCalls.get();
            env.action("example_ping", "alice", same, "");
            check(env.host.guardCalls.get() == guardCalls, "unguarded actions skip the guardrails");
            int before = example.actionCalls.get();
            Reply challenge = env.action("example_guarded", "alice", same, "");
            check(challenge.status == 428 && "1".equals(challenge.header("X-Dash-Reason-Required")) && example.actionCalls.get() == before,
                    "a guardrail asking for a reason answers 428 and does not run the action: " + challenge.status);
            check(env.host.audits.stream().anyMatch(a -> a.startsWith("ACTION_GUARDRAIL|") && a.contains("action=example_guarded")),
                    "the guardrail decision is audited");
            Reply withReason = env.action("example_guarded", "alice", same, "reason=planned+maintenance&return_to=%2Fexample");
            check(withReason.header("Location").contains("guarded+ok") && "planned maintenance".equals(example.lastReason),
                    "with a reason the action runs and receives it: " + withReason.header("Location"));
            env.host.guard = action -> FeatureHost.Guard.deny("Blocked by guardrail: outside the maintenance hours.");
            int beforeDeny = example.actionCalls.get();
            Reply blocked = env.action("example_guarded", "alice", same, "reason=x&return_to=%2Fexample");
            check(blocked.header("Location").endsWith("&err=1") && blocked.header("Location").contains("maintenance+hours")
                    && example.actionCalls.get() == beforeDeny, "a hard guardrail denial blocks the action: " + blocked.header("Location"));
            env.host.guard = action -> FeatureHost.Guard.allow();

            // A failing action: reported, audited, never an unhandled error
            Reply failed = env.action("example_fail", "alice", same, "return_to=%2Fexample");
            check(failed.status == 302 && failed.header("Location").contains("incident") && failed.header("Location").endsWith("&err=1"),
                    "a throwing action answers with an incident id: " + failed.header("Location"));
            check(!failed.header("Location").contains("boom"), "the exception text does not reach the user");
            Reply failedJson = env.action("example_fail", "alice", json, "");
            check(failedJson.status == 500 && failedJson.body.contains("\"ok\":false"), "JSON clients get a 500");
            check(state(env.registry, "example") == FeatureRegistry.State.DEGRADED, "the module is marked degraded");
            check(env.action("example_ping", "alice", same, "").status == 302, "a degraded module keeps serving");
        }
    }

    private static void testFailureIsolationOverHttp() throws Exception {
        ExampleModule example = new ExampleModule();
        ExampleModule healthy = new ExampleModule("healthy");
        ExampleModule broken = new ExampleModule("broken");
        broken.failEnable = true;
        try (Env env = new Env(List.of(() -> example, () -> broken, () -> healthy))) {
            Reply brokenPage = env.get("/broken", "alice");
            check(brokenPage.status == 503, "a module that did not start answers 503, was " + brokenPage.status);
            check(env.get("/api/broken/status", "alice").status == 503, "its API answers 503 too");
            check(env.get("/healthy", "alice").status == 200, "the others are fine");
            check(env.get("/broken", "nobody").status == 403, "without permission nobody learns the state");
            check(env.action("broken_ping", "alice", Map.of("Sec-Fetch-Site", "same-origin"), "return_to=%2F").header("Location")
                    .contains("currently+unavailable"), "its actions answer calmly");

            example.failPage = true;
            Reply boom = env.get("/example", "alice");
            check(boom.status == 500 && boom.body.contains("incident"), "a throwing handler gives a 500 page: " + boom.status);
            check(!boom.body.contains("boom") && !boom.body.contains("<script>alert"), "the exception text never reaches the page");
            check(state(env.registry, "example") == FeatureRegistry.State.DEGRADED, "the module is marked degraded");
            check(env.registry.entry("example").orElseThrow().lastError().contains("boom"), "the cause is kept for diagnostics");
            check(env.registry.entry("example").orElseThrow().errorCount() >= 1, "errors are counted");
            check(env.host.warnings.stream().anyMatch(w -> w.contains("'example' failed in GET /example")), "the failure is logged with its place");
            check(env.get("/healthy", "alice").status == 200 && state(env.registry, "healthy") == FeatureRegistry.State.ACTIVE,
                    "another module is not affected");
            example.failPage = false;
            check(env.get("/example", "alice").status == 200, "a degraded module recovers per request");
            check(env.get("/", "alice").body.contains("core dashboard"), "the core panel keeps working");
        }
    }

    private static void testMountConflictWithCorePath() throws Exception {
        Custom clash = new Custom("clash");
        AtomicInteger calls = new AtomicInteger();
        clash.routes = List.of(
                FeatureModule.Route.get("/aaa-first", ExampleModule.READ, r -> {
                    calls.incrementAndGet();
                    return FeatureResponse.text("first");
                }),
                FeatureModule.Route.get("/corepage", ExampleModule.READ, r -> FeatureResponse.text("module")));
        ExampleModule fine = new ExampleModule();
        try (Env env = new Env(List.of(() -> clash, () -> fine))) {
            check(state(env.registry, "clash") == FeatureRegistry.State.DISABLED, "a module claiming a path the panel serves is switched off");
            check(env.host.warnings.stream().anyMatch(w -> w.contains("'clash'") && w.contains("/corepage")), "the conflict is reported: " + env.host.warnings);
            check(env.get("/corepage", "alice").body.contains("core page"), "the core page is untouched");
            Reply gone = env.get("/aaa-first", "alice");
            check(!gone.body.contains("first") && calls.get() == 0, "routes the module had mounted before the conflict are withdrawn");
            check(env.get("/example", "alice").status == 200, "other modules are mounted normally");
            check(env.action("clash_anything", "alice", Map.of("Sec-Fetch-Site", "same-origin"), "").status == 400, "its actions are unknown");
        }
    }

    // ------------------------------------------------------------------ ui

    private static void testUiSlots() throws Exception {
        ExampleModule example = new ExampleModule();
        ExampleModule broken = new ExampleModule("broken");
        broken.failEnable = true;
        FeatureRegistry registry = new FeatureRegistry(List.of(() -> example, () -> broken), n -> false);
        FakeHost host = new FakeHost();
        check(FeatureUi.navItems().isEmpty() && FeatureUi.dashboardCards().isEmpty() && FeatureUi.settingsPanels().isEmpty(),
                "without modules the shell is unchanged");
        registry.start(host);
        FeatureRegistry.install(registry);
        try {
            HtmlTemplate.setUiPermissions(Set.of());
            check(FeatureUi.navItems().isEmpty() && FeatureUi.dashboardCards().isEmpty() && FeatureUi.settingsPanels().isEmpty(),
                    "nothing appears without the permission");
            check(FeatureUi.settingsTabs(new String[][] {{"a", "i", "A"}}).length == 1, "no settings tab without the permission");

            HtmlTemplate.setUiPermissions(Set.of(ExampleModule.READ));
            List<String[]> nav = FeatureUi.navItems();
            check(nav.size() == 1 && nav.get(0)[2].equals("/example") && nav.get(0)[1].equals("Example")
                    && nav.get(0)[4].equals("Operate") && nav.get(0)[5].equals("1") && nav.get(0)[3].equals(ExampleModule.READ),
                    "the nav entry has the shell's row format: " + (nav.isEmpty() ? "none" : String.join("|", nav.get(0))));
            check(FeatureUi.navBadge("/example").contains(">3<") && FeatureUi.navBadge("/example").contains("m3-ap-badge"), "badge count");
            example.badge = 25;
            check(FeatureUi.navBadge("/example").contains(">9+<"), "badge is capped");
            example.badge = 0;
            check(FeatureUi.navBadge("/example").isEmpty(), "no badge for zero");
            check(FeatureUi.navBadge("/files").isEmpty() && FeatureUi.navBadge(null).isEmpty(), "other entries have no module badge");
            example.failBadge = true;
            check(FeatureUi.navBadge("/example").isEmpty(), "a throwing badge supplier hides the badge");
            check(state(registry, "example") == FeatureRegistry.State.DEGRADED, "and marks the module degraded");
            example.failBadge = false;

            String cards = FeatureUi.dashboardCards();
            check(cards.contains("data-feature-card=\"example/summary\"") && cards.contains("data-example-card=\"1\"")
                    && cards.contains("Example &lt;card&gt;") && !cards.contains("<card>"), "the card appears, title escaped: " + cards);
            check(!cards.contains("broken/"), "a module that did not start shows nothing");
            example.failCard = true;
            check(FeatureUi.dashboardCards().contains("temporarily unavailable"), "a throwing card turns into a calm placeholder");
            example.failCard = false;

            String[][] tabs = FeatureUi.settingsTabs(new String[][] {{"features", "toggle_on", "Features"}});
            check(tabs.length == 2 && tabs[1][0].equals("feature-example-main") && tabs[1][2].equals("Example settings"), "settings tab added");
            String panels = FeatureUi.settingsPanels();
            check(panels.contains("data-ps-panel=\"feature-example-main\"") && panels.contains("data-example-section=\"1\""), "settings panel added");

            // The complete shell (when the template can render outside a server)
            String shell = null;
            try {
                shell = HtmlTemplate.page("T", "/x", "<p>body</p>");
            } catch (RuntimeException | LinkageError ex) {
                System.out.println("FeatureModuleTest: shell render skipped outside a server (" + ex.getClass().getSimpleName() + ")");
            }
            if (shell != null) {
                check(shell.contains("href=\"/example\"") && shell.contains("data-m3-nav=\"/example\""), "nav entry is rendered in the shell");
            }
        } finally {
            HtmlTemplate.clearUiPermissions();
            FeatureRegistry.uninstall(registry);
            registry.stop();
            host.close();
        }
        check(FeatureUi.navItems().isEmpty(), "uninstalling removes the entries again");
    }

    private static void testTranslations() {
        FeatureRegistry registry = new FeatureRegistry(List.of(ExampleModule::new), n -> false);
        Map<String, List<String>> texts = registry.translations();
        check(texts.size() == 1 && texts.get("example").contains("Example settings"), "the module's new English texts are collected: " + texts);
    }

    // ------------------------------------------------------------------ helpers

    private static FeatureRegistry.State state(FeatureRegistry registry, String id) {
        return registry.entry(id).orElseThrow(() -> new IllegalStateException("no module " + id)).state();
    }

    private static void waitFor(java.util.function.BooleanSupplier condition, long millis, String message) throws InterruptedException {
        long end = System.currentTimeMillis() + millis;
        while (System.currentTimeMillis() < end) {
            if (condition.getAsBoolean()) {
                return;
            }
            Thread.sleep(25);
        }
        check(condition.getAsBoolean(), message + " (timeout)");
    }

    private static void check(boolean condition, String message) {
        if (!condition) {
            throw new IllegalStateException("FeatureModuleTest failed: " + message);
        }
    }

    /** A module assembled by the test (routes, actions, ... as plain fields). */
    private static class Custom implements FeatureModule {
        final String id;
        List<Route> routes = List.of();
        List<Action> actions = List.of();
        List<NavItem> nav = List.of();
        List<BackgroundJob> jobs = List.of();

        Custom(String id) {
            this.id = id;
        }

        @Override
        public String id() {
            return id;
        }

        @Override
        public String displayName() {
            return id;
        }

        @Override
        public List<Route> routes() {
            return routes;
        }

        @Override
        public List<Action> actions() {
            return actions;
        }

        @Override
        public List<NavItem> navItems() {
            return nav;
        }

        @Override
        public List<BackgroundJob> backgroundJobs() {
            return jobs;
        }
    }

    /** Records its lifecycle into a shared log so the order across modules can be asserted. */
    private static final class Ordered implements FeatureModule {
        final String id;
        final List<String> log;
        boolean failEnable;
        boolean failDisable;

        Ordered(String id, List<String> log) {
            this.id = id;
            this.log = log;
        }

        @Override
        public String id() {
            return id;
        }

        @Override
        public String displayName() {
            return id;
        }

        @Override
        public void onEnable(FeatureHost host) {
            log.add("enable " + id);
            if (failEnable) {
                throw new IllegalStateException("enable boom");
            }
        }

        @Override
        public void onDisable() {
            log.add("disable " + id);
            if (failDisable) {
                throw new IllegalStateException("disable boom");
            }
        }
    }

    /** The platform services of the tests. */
    private static final class FakeHost implements FeatureHost {
        final Path dir;
        final Map<String, Object> config = new ConcurrentHashMap<>();
        final List<String> audits = new CopyOnWriteArrayList<>();
        final List<String> warnings = new CopyOnWriteArrayList<>();
        final List<String> commands = new CopyOnWriteArrayList<>();
        final Map<String, Set<String>> grants = new ConcurrentHashMap<>();
        final Set<String> mainAdmins = ConcurrentHashMap.newKeySet();
        final AtomicInteger guardCalls = new AtomicInteger();
        volatile String lastGuardReason = "";
        volatile Function<String, Guard> guard = action -> Guard.allow();

        FakeHost() {
            try {
                dir = Files.createTempDirectory("dash-feature-test");
            } catch (IOException ex) {
                throw new IllegalStateException(ex);
            }
            grants.put("alice", Set.of(ExampleModule.READ, ExampleModule.WRITE));
            grants.put("reader", Set.of(ExampleModule.READ));
            grants.put("nobody", Set.of());
            mainAdmins.add("admin");
        }

        void close() {
            try (var walk = Files.walk(dir)) {
                walk.sorted(java.util.Comparator.reverseOrder()).forEach(p -> p.toFile().delete());
            } catch (IOException ignored) {
                // temp folder
            }
        }

        boolean knows(String user) {
            return grants.containsKey(user) || mainAdmins.contains(user);
        }

        @Override
        public String configString(String key, String fallback) {
            Object value = config.get(key);
            return value == null ? fallback : String.valueOf(value);
        }

        @Override
        public boolean configBoolean(String key, boolean fallback) {
            Object value = config.get(key);
            return value == null ? fallback : Boolean.parseBoolean(String.valueOf(value));
        }

        @Override
        public long configLong(String key, long fallback) {
            Object value = config.get(key);
            return value == null ? fallback : Long.parseLong(String.valueOf(value));
        }

        @Override
        public void configSet(String key, Object value) {
            config.put(key, value);
        }

        @Override
        public Path dataDir() {
            return dir;
        }

        @Override
        public Path moduleDataDir(String moduleId) {
            return dir.resolve("features").resolve(moduleId);
        }

        @Override
        public Path serverRoot() {
            return dir;
        }

        @Override
        public void audit(String action, String detail, String actor) {
            audits.add(action + "|" + detail + "|" + actor);
        }

        @Override
        public void audit(String action, String detail, String actor, String clientIp) {
            audits.add(action + "|" + detail + "|" + actor);
        }

        @Override
        public void notifyStaff(String title, String message, Severity severity) {
        }

        @Override
        public void runOnServerThread(Runnable task) {
            task.run();
        }

        @Override
        public void runLater(Runnable task, long delayMillis) {
            task.run();
        }

        @Override
        public boolean isMainAdmin(String user) {
            return mainAdmins.contains(user);
        }

        @Override
        public boolean hasPermission(String user, String permission) {
            return mainAdmins.contains(user) || grants.getOrDefault(user, Set.of()).contains(permission);
        }

        @Override
        public String currentUser() {
            return "";
        }

        @Override
        public List<String> onlinePlayers() {
            return List.of();
        }

        @Override
        public Guard checkGuardrails(String action, String user, String reason, Map<String, String> params) {
            guardCalls.incrementAndGet();
            lastGuardReason = reason == null ? "" : reason;
            return guard.apply(action);
        }

        @Override
        public CommandResult runConsoleCommand(String command, String actor, String reason) {
            commands.add(command);
            return new CommandResult(true, "ok");
        }

        @Override
        public void info(String message) {
        }

        @Override
        public void warn(String message, Throwable error) {
            warnings.add(message);
        }
    }

    /** The panel's responder, rebuilt from the same security helpers AdminWebServer uses. */
    private static final class FakeServices implements FeatureHttp.Services {
        private final FakeHost host;

        FakeServices(FakeHost host) {
            this.host = host;
        }

        @Override
        public String sessionUser(HttpExchange exchange) {
            String cookie = exchange.getRequestHeaders().getFirst("Cookie");
            if (cookie == null || !cookie.startsWith("dash_auth=")) {
                return null;
            }
            String user = cookie.substring("dash_auth=".length());
            return host.knows(user) ? user : null;
        }

        @Override
        public boolean sameOriginMutation(HttpExchange exchange) {
            return HttpSecurity.isSameOriginMutation(exchange, "");
        }

        @Override
        public String clientIp(HttpExchange exchange) {
            return "127.0.0.1";
        }

        @Override
        public void send(HttpExchange exchange, int status, String body) throws IOException {
            HttpSecurity.applyResponseHeaders(exchange, false);
            if (exchange.getResponseHeaders().getFirst("Cache-Control") == null) {
                exchange.getResponseHeaders().set("Cache-Control", "no-store");
            }
            byte[] bytes = body.getBytes(StandardCharsets.UTF_8);
            if (exchange.getResponseHeaders().getFirst("Content-Type") == null) {
                exchange.getResponseHeaders().set("Content-Type", "text/html; charset=utf-8");
            }
            exchange.sendResponseHeaders(status, bytes.length);
            try (var out = exchange.getResponseBody()) {
                out.write(bytes);
            }
        }

        @Override
        public void redirect(HttpExchange exchange, String location) throws IOException {
            HttpSecurity.applyResponseHeaders(exchange, false);
            exchange.getResponseHeaders().set("Location", location);
            exchange.sendResponseHeaders(302, -1);
            exchange.close();
        }

        @Override
        public String withMessage(String returnTarget, String message) {
            int q = returnTarget.indexOf('?');
            return (q < 0 ? returnTarget : returnTarget.substring(0, q)) + "?msg=" + URLEncoder.encode(message, StandardCharsets.UTF_8);
        }

        @Override
        public String renderPage(HttpExchange exchange, String user, String title, String crumb, String path, String bodyHtml) {
            // The same shell the panel uses; the permission set comes from the host like AdminWebServer's effectiveUiPermissions.
            try {
                HtmlTemplate.setUiPermissions(host.grants.getOrDefault(user, Set.of()));
                HtmlTemplate.setUiUser(user);
                return HtmlTemplate.page(title, path, bodyHtml,
                        new HtmlTemplate.Header(HtmlTemplate.routeFor(path), title, crumb, null));
            } catch (RuntimeException | LinkageError ex) {
                // The shell needs a running server for some facts; keep the contract (nav, crumb) with a plain wrapper.
                StringBuilder nav = new StringBuilder();
                for (String[] item : FeatureUi.navItems()) {
                    nav.append("<a href=\"").append(item[2]).append("\" data-m3-nav=\"").append(item[2]).append("\">").append(item[1]).append("</a>");
                }
                return "<html><body><nav>" + nav + "</nav><div class=\"crumb\">" + dash.web.M3.esc(crumb) + "</div><h1>"
                        + dash.web.M3.esc(title) + "</h1>" + bodyHtml + "</body></html>";
            } finally {
                HtmlTemplate.clearUiPermissions();
                HtmlTemplate.clearUiUser();
            }
        }

        @Override
        public void loginPage(HttpExchange exchange) throws IOException {
            send(exchange, 200, "LOGIN PAGE");
        }

        @Override
        public boolean guardrailChallenge(HttpExchange exchange, String message, Map<String, String> params) throws IOException {
            if (!message.toLowerCase(java.util.Locale.ROOT).contains("reason is required")) {
                return false;
            }
            exchange.getResponseHeaders().set("X-Dash-Reason-Required", "1");
            send(exchange, 428, message);
            return true;
        }
    }

    private record Reply(int status, String body, java.net.http.HttpHeaders headers) {
        String header(String name) {
            return headers.firstValue(name).orElse(null);
        }

        String contentType() {
            String value = header("Content-Type");
            return value == null ? "" : value;
        }

        String snippet() {
            return body.length() > 300 ? body.substring(0, 300) : body;
        }
    }

    /** A real HTTP server with the production gate mounted next to fake "core" contexts. */
    private static final class Env implements AutoCloseable {
        final FakeHost host = new FakeHost();
        final FeatureRegistry registry;
        final HttpServer server;
        final HttpClient client = HttpClient.newBuilder().followRedirects(HttpClient.Redirect.NEVER).build();
        volatile String lastLocation = "";

        Env(List<Supplier<FeatureModule>> modules) throws IOException {
            registry = new FeatureRegistry(modules, name -> "restart".equals(name) || "stop".equals(name));
            server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
            FakeServices services = new FakeServices(host);
            FeatureHttp gate = new FeatureHttp(registry, host, services);
            // "Core" contexts of the fake panel
            server.createContext("/", t -> services.send(t, 200, "core dashboard"));
            server.createContext("/corepage", t -> services.send(t, 200, "core page"));
            server.createContext("/action", t -> {
                Map<String, String> params = new LinkedHashMap<>();
                for (String pair : new String(t.getRequestBody().readAllBytes(), StandardCharsets.UTF_8).split("&")) {
                    int eq = pair.indexOf('=');
                    if (!pair.isEmpty()) {
                        params.putIfAbsent(URLDecoder.decode(eq < 0 ? pair : pair.substring(0, eq), StandardCharsets.UTF_8),
                                eq < 0 ? "" : URLDecoder.decode(pair.substring(eq + 1), StandardCharsets.UTF_8));
                    }
                }
                String target = params.getOrDefault("return_to", "/");
                if (!gate.handleAction(t, params, target)) {
                    services.send(t, 400, "<html><body>Unknown or unauthorized action.</body></html>");
                }
            });
            gate.mount(server);
            server.setExecutor(Executors.newFixedThreadPool(4, runnable -> {
                Thread thread = new Thread(runnable, "feature-test-http");
                thread.setDaemon(true);
                return thread;
            }));
            server.start();
            registry.start(host);
            FeatureRegistry.install(registry);
        }

        Reply get(String path, String user) throws Exception {
            return send("GET", path, user, Map.of(), null);
        }

        Reply action(String action, String user, Map<String, String> headers, String extraForm) throws Exception {
            Reply reply = send("POST", "/action", user, headers, "action=" + action + (extraForm.isEmpty() ? "" : "&" + extraForm));
            lastLocation = reply.header("Location") == null ? "" : reply.header("Location");
            return reply;
        }

        Reply send(String method, String path, String user, Map<String, String> headers, String body) throws Exception {
            HttpRequest.Builder request = HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + server.getAddress().getPort() + path))
                    .timeout(java.time.Duration.ofSeconds(10));
            if (user != null) {
                request.header("Cookie", "dash_auth=" + user);
            }
            headers.forEach(request::header);
            request.method(method, body == null || (method.equals("GET")) ? HttpRequest.BodyPublishers.noBody()
                    : HttpRequest.BodyPublishers.ofString(body));
            HttpResponse<String> response = client.send(request.build(), HttpResponse.BodyHandlers.ofString());
            return new Reply(response.statusCode(), response.body(), response.headers());
        }

        @Override
        public void close() {
            FeatureRegistry.uninstall(registry);
            registry.stop();
            server.stop(0);
            ((java.util.concurrent.ExecutorService) server.getExecutor()).shutdownNow();
            host.close();
        }
    }
}
