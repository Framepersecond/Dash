package dash.feature;

import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpHandler;
import com.sun.net.httpserver.HttpServer;
import dash.security.HttpSecurity;

import java.io.IOException;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * The host side of the module system: mounts the module routes on the panel's HTTP server and runs every module request
 * and action through the same gate (identical in Dash, ForgeDash and FabricDash; the project supplies {@link Services}).
 *
 * <p>Order of checks for a route: unknown path, module switched off, session (login page / 401), method (405), CSRF for
 * anything but GET, permission (403, audit {@code ACCESS_DENIED}), main-admin rule (403, audit {@code FEATURE_BLOCKED}),
 * module available (503), then the handler inside a guard (exception: 500 with an incident id, module degraded). For an
 * action the same order applies, followed by the guardrails and the audit entry. A module cannot skip any of it: it only
 * returns a {@link FeatureResponse} / {@link FeatureModule.ActionResult}, and the response leaves through
 * {@link Services#send}, the panel's normal responder (security headers, Content-Type fallback, no-store default, base
 * path).
 */
public final class FeatureHttp {
    private static final String HTML_UTF8 = "text/html; charset=utf-8";
    private static final long MAX_BODY_BYTES = 1024L * 1024L;
    private static final int MAX_PARAMS = 200;
    private static final java.util.Set<String> SAFE_HEADERS = java.util.Set.of(
            "accept", "content-type", "x-requested-with", "referer");

    /** What the project's AdminWebServer provides; each method maps to an existing private helper there. */
    public interface Services {
        /** The signed-in user of the request, or null (also makes that user the audit actor of the thread). */
        String sessionUser(HttpExchange exchange);

        /** True when the request is not a cross-site mutation (always true for GET). */
        boolean sameOriginMutation(HttpExchange exchange);

        String clientIp(HttpExchange exchange);

        /** The panel's responder: security headers, Content-Type fallback, Cache-Control no-store default, base path. */
        void send(HttpExchange exchange, int status, String body) throws IOException;

        void redirect(HttpExchange exchange, String location) throws IOException;

        /** {@code returnTarget} plus {@code ?msg=...} (the panel's own helper). */
        String withMessage(String returnTarget, String message);

        /** Wraps a body fragment in the panel shell for {@code user} (permissions, language, navigation). */
        String renderPage(HttpExchange exchange, String user, String title, String crumb, String path, String bodyHtml);

        /** Answers an unauthenticated page request (the login page). */
        void loginPage(HttpExchange exchange) throws IOException;

        /**
         * Sends the "operator reason required" challenge (428) when {@code message} asks for a reason; returns true when it
         * answered the request.
         */
        boolean guardrailChallenge(HttpExchange exchange, String message, Map<String, String> params) throws IOException;

        /**
         * Sends a binary download (only content types the host allows reach it). The project answers with the panel's security
         * headers, {@code Content-Type} and {@code nosniff}; the default refuses, so a project without it fails loudly.
         */
        default void sendBytes(HttpExchange exchange, int status, byte[] body, String contentType) throws IOException {
            throw new IOException("binary responses are not supported by this host");
        }

        /** Opaque public id of the request's session (not the cookie token); empty when the project has none. */
        default String sessionId(HttpExchange exchange) {
            return "";
        }

        /** The panel language of this user (a code such as {@code de}); English when the project does not say. */
        default String language(HttpExchange exchange, String user) {
            return "en";
        }

        /** Called before / after a public (signed-out) module page runs: sets and clears the page language of the thread. */
        default void publicEnter(HttpExchange exchange) {
        }

        default void publicExit() {
        }

        /**
         * Serves one of the bundled design/language files the public pages load (the request path already passed
         * {@link PublicSite#isPublicAsset}); true when the answer was sent. The default serves nothing (404).
         */
        default boolean publicAsset(HttpExchange exchange) throws IOException {
            return false;
        }
    }

    private final FeatureRegistry registry;
    private final FeatureHost host;
    private final Services services;
    private final List<PublicBinding> publicRoutes = new java.util.concurrent.CopyOnWriteArrayList<>();
    private final PublicSite site;
    private final dash.community.KeyedLimiter publicLimiter = new dash.community.KeyedLimiter(240, 60_000L, 20_000, System::currentTimeMillis);

    /** A public route of a module; its path is resolved live ({@link #baseOf}). */
    private record PublicBinding(FeatureRegistry.Entry entry, PublicModule.PublicRoute route) {
    }

    public FeatureHttp(FeatureRegistry registry, FeatureHost host, Services services) {
        this.registry = registry;
        this.host = host;
        this.services = services;
        this.site = new PublicSite(host, this);
    }

    /**
     * Registers one context per module route/endpoint. A path the core already serves makes {@code createContext} throw: the
     * module is then switched off completely (contexts it already added are removed again) and the conflict is reported.
     */
    public void mount(HttpServer server) {
        HttpHandler handler = this::handleSafely;
        Map<FeatureRegistry.Entry, List<String>> mounted = new LinkedHashMap<>();
        for (String path : registry.routePaths()) {
            FeatureRegistry.RouteBinding binding = registry.route(path);
            if (binding == null || binding.entry().state() == FeatureRegistry.State.DISABLED) {
                continue;
            }
            try {
                server.createContext(path, handler);
                mounted.computeIfAbsent(binding.entry(), key -> new ArrayList<>()).add(path);
            } catch (RuntimeException ex) {
                registry.disableForConflict(binding.entry(),
                        "path '" + path + "' is already served by the panel (" + ex.getMessage() + ")");
                for (String done : mounted.getOrDefault(binding.entry(), List.of())) {
                    try {
                        server.removeContext(done);
                    } catch (RuntimeException ignored) {
                        // already gone
                    }
                }
                mounted.remove(binding.entry());
            }
        }
        mountPublic(server);
    }

    /**
     * Collects the public routes of the modules that implement {@link PublicModule} (see there for the rules). No context is
     * created per route: the paths are read live from the configuration on every request, so the main admin can change them
     * without a restart. The panel serves them through its catch-all page handler ({@link #handlePublic(HttpExchange)}), the
     * public website listener through {@link #handlePublicSite(HttpExchange)}.
     */
    private void mountPublic(HttpServer server) {
        publicRoutes.clear();
        for (FeatureRegistry.Entry entry : registry.entries()) {
            if (entry.state() == FeatureRegistry.State.DISABLED || !(entry.module() instanceof PublicModule pm)) {
                continue;
            }
            List<PublicModule.PublicRoute> routes;
            try {
                routes = pm.publicRoutes();
            } catch (RuntimeException ex) {
                host.warn("Public routes of module " + entry.id() + " could not be read", ex);
                continue;
            }
            for (PublicModule.PublicRoute route : routes == null ? List.<PublicModule.PublicRoute>of() : routes) {
                publicRoutes.add(new PublicBinding(entry, route));
            }
        }
    }

    /** The path a public route is served at right now (the configured one when valid, else the default). */
    private String baseOf(PublicBinding binding) {
        return PublicModule.resolvePath(host.configString("features." + binding.entry().id() + "." + binding.route().configKey(), ""),
                binding.route().defaultPath());
    }

    /** The public site of this host (landing page, settings, optional listener). */
    public PublicSite publicSite() {
        return site;
    }

    FeatureRegistry registry() {
        return registry;
    }

    /** One entry per public route with its live path, for the landing page and the settings. */
    List<PublicSite.Page> publicPages() {
        List<PublicSite.Page> pages = new ArrayList<>();
        for (PublicBinding binding : publicRoutes) {
            boolean on;
            try {
                on = binding.entry().state() != FeatureRegistry.State.DISABLED && binding.entry().serving()
                        && (binding.route().enabled() == null || binding.route().enabled().getAsBoolean());
            } catch (RuntimeException ex) {
                on = false;
            }
            String name = binding.route().title().isEmpty() ? binding.entry().id() : binding.route().title();
            pages.add(new PublicSite.Page(binding.entry().id() + "|" + binding.route().configKey(), name, binding.route().defaultPath(),
                    baseOf(binding), on, "features." + binding.entry().id() + "." + binding.route().configKey()));
        }
        return pages;
    }

    /**
     * The core panel calls this first for every page request; true when a public module answered. Public pages are served on
     * the panel only while the public site is off or {@code public-site.also-on-panel} is set (the old behaviour).
     */
    public boolean handlePublic(HttpExchange t) throws IOException {
        return handlePublic(t, false);
    }

    /**
     * Request handler of the public website listener: the landing page at {@code /}, the public pages of the modules and the
     * few bundled files they load. Everything else answers 404; there is no session, panel route or API behind it.
     */
    public void handlePublicSite(HttpExchange t) throws IOException {
        try {
            String path = t.getRequestURI().getPath();
            if (path == null || path.isEmpty()) {
                path = "/";
            }
            if (handlePublic(t, true)) {
                return;
            }
            boolean get = "GET".equalsIgnoreCase(t.getRequestMethod());
            if (path.equals("/") && get) {
                services.publicEnter(t);
                try {
                    String ip = services.clientIp(t);
                    if (!publicLimiter.allow("pub|" + ip)) {
                        t.getResponseHeaders().set("Retry-After", String.valueOf(publicLimiter.retryAfterSeconds("pub|" + ip)));
                        services.send(t, 429, "Too many requests");
                    } else {
                        t.getResponseHeaders().set("Content-Type", HTML_UTF8);
                        t.getResponseHeaders().set("Cache-Control", "no-store");
                        services.send(t, 200, dash.community.PublicSiteUi.landing(site.settings(), publicPages()));
                    }
                } finally {
                    services.publicExit();
                }
                return;
            }
            if (get && PublicSite.isPublicAsset(path) && services.publicAsset(t)) {
                return;
            }
            services.send(t, 404, "Not found");
        } catch (IOException ex) {
            throw ex;
        } catch (Throwable error) {
            if (error instanceof OutOfMemoryError) {
                throw (Error) error;
            }
            host.warn("Public site request failed: " + t.getRequestURI().getPath(), error);
            try {
                services.send(t, 500, errorPage("0"));
            } catch (IOException | RuntimeException ignored) {
                // the connection is gone
            }
        }
    }

    private PublicBinding publicFor(String path) {
        for (PublicBinding binding : publicRoutes) {
            if (PublicModule.covers(baseOf(binding), path)) {
                return binding;
            }
        }
        return null;
    }

    private boolean handlePublic(HttpExchange t, boolean publicPort) throws IOException {
        String path = t.getRequestURI().getPath();
        PublicBinding binding = publicFor(path);
        if (binding == null || (!publicPort && !site.servedOnPanel())) {
            return false;
        }
        boolean enabled;
        try {
            enabled = binding.route().enabled() == null || binding.route().enabled().getAsBoolean();
        } catch (RuntimeException ex) {
            enabled = false;
        }
        if (binding.entry().state() == FeatureRegistry.State.DISABLED || !binding.entry().serving() || !enabled) {
            if (!publicPort && !PublicModule.ownsCorePath(baseOf(binding))) {
                services.send(t, 404, "Not found"); // as before: a switched-off public page answers 404 on the panel
                return true;
            }
            return false; // for /status the core page continues; on the public site the caller answers 404
        }
        String method = t.getRequestMethod() == null ? "GET" : t.getRequestMethod().toUpperCase(Locale.ROOT);
        String ip = services.clientIp(t);
        if (!publicPort) {
            return runPublic(t, binding, method, path, ip); // the core already set the page language of this request
        }
        services.publicEnter(t);
        try {
            return runPublic(t, binding, method, path, ip);
        } finally {
            services.publicExit();
        }
    }

    private boolean runPublic(HttpExchange t, PublicBinding binding, String method, String path, String ip) throws IOException {
        if (!publicLimiter.allow("pub|" + ip)) {
            t.getResponseHeaders().set("Retry-After", String.valueOf(publicLimiter.retryAfterSeconds("pub|" + ip)));
            services.send(t, 429, "Too many requests");
            return true;
        }
        PublicModule.PublicRoute route = binding.route();
        if (!route.methods().contains(method)) {
            t.getResponseHeaders().set("Allow", String.join(", ", new java.util.TreeSet<>(route.methods())));
            services.send(t, 405, "Method not allowed");
            return true;
        }
        Map<String, String> query = parseParams(t.getRequestURI().getRawQuery());
        Map<String, String> form = Map.of();
        String body = "";
        if (!"GET".equals(method)) {
            if ("cross-site".equalsIgnoreCase(String.valueOf(t.getRequestHeaders().getFirst("Sec-Fetch-Site")))) {
                host.audit("PUBLIC_CROSS_SITE_BLOCKED", "ip=" + ip + " path=" + path, "public", ip);
                services.send(t, 403, "Cross-site request blocked.");
                return true;
            }
            String type = String.valueOf(t.getRequestHeaders().getFirst("Content-Type")).toLowerCase(Locale.ROOT);
            if (!type.startsWith("application/x-www-form-urlencoded")) {
                services.send(t, 415, "Unsupported content type");
                return true;
            }
            try {
                body = new String(HttpSecurity.readRequestBody(t, route.maxBody()), StandardCharsets.UTF_8);
            } catch (HttpSecurity.RequestBodyTooLargeException tooLarge) {
                services.send(t, 413, "Request body too large.");
                return true;
            }
            form = parseParams(body);
        }
        FeatureRequest request = new FeatureRequest(method, path, query, form, body, headersOf(t), "", ip, false, host, "");
        FeatureResponse response;
        try {
            response = route.handler().handle(request);
            if (response == null || response.kind() == FeatureResponse.Kind.PAGE) {
                throw new IllegalStateException("public handler returned no usable response");
            }
        } catch (Throwable error) {
            if (error instanceof OutOfMemoryError) {
                throw (Error) error;
            }
            String incident = registry.fail(binding.entry(), method + " " + path, error);
            services.send(t, 500, errorPage(incident));
            return true;
        }
        respondPublic(t, response);
        return true;
    }

    private void respondPublic(HttpExchange t, FeatureResponse response) throws IOException {
        for (Map.Entry<String, String> header : response.headers().entrySet()) {
            String name = header.getKey().toLowerCase(Locale.ROOT);
            String value = header.getValue();
            if (value == null || value.indexOf('\r') >= 0 || value.indexOf('\n') >= 0 || value.length() > 120) {
                continue;
            }
            if ("retry-after".equals(name) || "allow".equals(name)) {
                t.getResponseHeaders().set(name, value);
            } else if ("cache-control".equals(name)) {
                String lower = value.trim().toLowerCase(Locale.ROOT);
                if (lower.matches("public, max-age=([0-9]|[1-9][0-9]|[1-2][0-9][0-9]|300)") || lower.startsWith("no-store") || lower.startsWith("no-cache")) {
                    t.getResponseHeaders().set(name, lower);
                }
            }
        }
        int status = response.status() < 100 || response.status() > 599 ? 200 : response.status();
        switch (response.kind()) {
            case REDIRECT -> {
                if (!isLocalTarget(response.body())) {
                    services.send(t, 500, errorPage("0"));
                    return;
                }
                services.redirect(t, response.body());
            }
            case JSON -> {
                t.getResponseHeaders().set("Content-Type", "application/json; charset=utf-8");
                services.send(t, status, response.body());
            }
            case TEXT -> {
                t.getResponseHeaders().set("Content-Type", "text/plain; charset=utf-8");
                services.send(t, status, response.body());
            }
            case SVG -> {
                t.getResponseHeaders().set("Content-Type", "image/svg+xml; charset=utf-8");
                services.send(t, status, response.body());
            }
            default -> {
                t.getResponseHeaders().set("Content-Type", HTML_UTF8);
                services.send(t, status, response.body());
            }
        }
    }

    /** The handler behind every module context (exposed for tests). */
    public HttpHandler handler() {
        return this::handleSafely;
    }

    private void handleSafely(HttpExchange t) throws IOException {
        try {
            handleRoute(t);
        } catch (IOException ex) {
            throw ex;
        } catch (Throwable error) {
            if (error instanceof OutOfMemoryError) {
                throw (Error) error;
            }
            host.warn("Feature module request failed outside a module handler: " + t.getRequestURI().getPath(), error);
            try {
                services.send(t, 500, errorPage("0"));
            } catch (IOException | RuntimeException ignored) {
                // the connection is gone
            }
        }
    }

    // ------------------------------------------------------------------ routes

    private void handleRoute(HttpExchange t) throws IOException {
        String path = t.getRequestURI().getPath();
        String method = t.getRequestMethod() == null ? "GET" : t.getRequestMethod().toUpperCase(Locale.ROOT);
        FeatureRegistry.RouteBinding binding = registry.route(path);
        boolean api = path != null && path.startsWith("/api/");
        if (api) {
            t.getResponseHeaders().set("Content-Type", "application/json; charset=utf-8");
        }
        if (binding == null || binding.entry().state() == FeatureRegistry.State.DISABLED) {
            services.send(t, 404, api ? FeatureResponse.error(404, "Not found").body() : "Not found");
            return;
        }
        String user = services.sessionUser(t);
        if (user == null || user.isBlank()) {
            if (api) {
                services.send(t, 401, FeatureResponse.error(401, "Unauthorized").body());
            } else if ("GET".equals(method)) {
                services.loginPage(t);
            } else {
                services.send(t, 403, "Forbidden");
            }
            return;
        }
        String ip = services.clientIp(t);
        if (!binding.methods().contains(method)) {
            t.getResponseHeaders().set("Allow", String.join(", ", new java.util.TreeSet<>(binding.methods())));
            services.send(t, 405, api ? FeatureResponse.error(405, "Method not allowed").body() : "Method not allowed");
            return;
        }
        if (!services.sameOriginMutation(t)) {
            host.audit("CSRF_BLOCKED", "ip=" + ip + " path=" + path, user, ip);
            services.send(t, 403, api ? FeatureResponse.error(403, "Cross-site request blocked").body()
                    : "<html><body><h1>403 Forbidden</h1><p>Cross-site request blocked.</p></body></html>");
            return;
        }
        if (!host.hasPermission(user, binding.permission())) {
            host.audit("ACCESS_DENIED", "user=" + user + " ip=" + ip + " path=" + path + " required=" + binding.permission(),
                    user, ip);
            services.send(t, 403, api ? FeatureResponse.error(403, "Forbidden").body() : forbiddenPage());
            return;
        }
        if (binding.mainAdminOnly() && !host.isMainAdmin(user)) {
            host.audit("FEATURE_BLOCKED", "module=" + binding.entry().id() + " path=" + path + " reason=main_admin_required",
                    user, ip);
            services.send(t, 403, api ? FeatureResponse.error(403, "Only the main admin can use this.").body()
                    : "Only the main admin can use this.");
            return;
        }
        if (!binding.entry().serving()) {
            t.getResponseHeaders().set("Retry-After", "30");
            services.send(t, 503, api ? FeatureResponse.error(503, "This feature is currently unavailable.").body()
                    : unavailablePage());
            return;
        }

        FeatureRequest request;
        try {
            request = buildRequest(t, method, path, user, ip);
        } catch (HttpSecurity.RequestBodyTooLargeException tooLarge) {
            services.send(t, 413, api ? FeatureResponse.error(413, "Request body too large").body() : "Request body too large.");
            return;
        }
        FeatureResponse response;
        try {
            response = binding.handler().handle(request);
            if (response == null) {
                throw new IllegalStateException("handler returned no response");
            }
        } catch (Throwable error) {
            if (error instanceof OutOfMemoryError) {
                throw (Error) error;
            }
            String incident = registry.fail(binding.entry(), method + " " + path, error);
            services.send(t, 500, api ? FeatureResponse.error(500, "Internal error (incident " + incident + ")").body()
                    : errorPage(incident));
            return;
        }
        if (!"GET".equals(method)) {
            host.audit("FEATURE_REQUEST", "module=" + binding.entry().id() + " method=" + method + " path=" + path
                    + " status=" + response.status(), user, ip);
        }
        respond(t, user, binding, response);
    }

    /** Content types a module may send as binary: downloads and a module's own page script and stylesheet (never HTML, so a module cannot serve a page this way). */
    private static final java.util.Set<String> BINARY_TYPES = java.util.Set.of("application/zip", "application/json", "text/plain",
            "text/css; charset=utf-8", "text/javascript; charset=utf-8");

    private void respond(HttpExchange t, String user, FeatureRegistry.RouteBinding binding, FeatureResponse response)
            throws IOException {
        String path = binding.path();
        applyHeaders(t, response);
        int status = response.status() < 100 || response.status() > 599 ? 200 : response.status();
        switch (response.kind()) {
            case REDIRECT -> {
                if (!isLocalTarget(response.body())) {
                    String incident = registry.fail(binding.entry(), "redirect to a non-local target", new IllegalStateException(response.body()));
                    services.send(t, 500, errorPage(incident));
                    return;
                }
                services.redirect(t, response.body());
            }
            case JSON -> {
                t.getResponseHeaders().set("Content-Type", "application/json; charset=utf-8");
                services.send(t, status, response.body());
            }
            case TEXT -> {
                t.getResponseHeaders().set("Content-Type", "text/plain; charset=utf-8");
                services.send(t, status, response.body());
            }
            case SVG -> {
                t.getResponseHeaders().set("Content-Type", "image/svg+xml; charset=utf-8");
                services.send(t, status, response.body());
            }
            case HTML -> {
                t.getResponseHeaders().set("Content-Type", HTML_UTF8);
                services.send(t, status, response.body());
            }
            case BINARY -> {
                String type = response.body();
                if (!BINARY_TYPES.contains(type)) {
                    String incident = registry.fail(binding.entry(), "binary response with a content type that is not allowed", new IllegalStateException(type));
                    services.send(t, 500, errorPage(incident));
                    return;
                }
                services.sendBytes(t, status, response.bytes(), type);
            }
            case PAGE -> {
                String html;
                try {
                    html = services.renderPage(t, user, response.title().isBlank() ? binding.entry().displayName() : response.title(),
                            binding.entry().displayName(), path, response.body());
                } catch (RuntimeException | LinkageError error) {
                    String incident = registry.fail(binding.entry(), "rendering " + path, error);
                    services.send(t, 500, errorPage(incident));
                    return;
                }
                t.getResponseHeaders().set("Content-Type", HTML_UTF8);
                services.send(t, status, html);
            }
        }
    }

    private static void applyHeaders(HttpExchange t, FeatureResponse response) {
        for (Map.Entry<String, String> header : response.headers().entrySet()) {
            String name = header.getKey().toLowerCase(Locale.ROOT);
            String value = header.getValue();
            if (!FeatureResponse.ALLOWED_HEADERS.contains(name) || value == null
                    || value.indexOf('\r') >= 0 || value.indexOf('\n') >= 0 || value.length() > 300) {
                continue;
            }
            if ("cache-control".equals(name)) {
                String lower = value.trim().toLowerCase(Locale.ROOT);
                if (!lower.startsWith("no-store") && !lower.startsWith("private") && !lower.startsWith("no-cache")) {
                    continue; // panel data is per user: never let a module mark it publicly cacheable
                }
            }
            t.getResponseHeaders().set(name, value);
        }
    }

    // ------------------------------------------------------------------ actions

    /**
     * Handles {@code POST /action} for a module action. Returns false when no module owns the action name (the caller then
     * continues with the core's own handling, so an unknown name stays unknown). Returns true when it answered.
     *
     * @param params   the decoded form of the request (already read by the caller)
     * @param redirectTo the local return target the core computed ({@code return_to} or the referer)
     */
    public boolean handleAction(HttpExchange t, Map<String, String> params, String redirectTo) throws IOException {
        String name = params.get("action");
        FeatureRegistry.ActionBinding binding = registry.action(name);
        if (binding == null || binding.entry().state() == FeatureRegistry.State.DISABLED) {
            return false;
        }
        String user = services.sessionUser(t);
        if (user == null || user.isBlank()) {
            services.redirect(t, "/");
            return true;
        }
        String ip = services.clientIp(t);
        FeatureModule.Action action = binding.action();
        String moduleId = binding.entry().id();
        if (!"POST".equalsIgnoreCase(t.getRequestMethod())) {
            t.getResponseHeaders().set("Allow", "POST");
            services.send(t, 405, "Method not allowed");
            return true;
        }
        if (!services.sameOriginMutation(t)) {
            host.audit("CSRF_BLOCKED", "ip=" + ip + " path=/action action=" + name, user, ip);
            services.send(t, 403, "<html><body><h1>403 Forbidden</h1><p>Cross-site request blocked.</p></body></html>");
            return true;
        }
        if (!host.hasPermission(user, action.permission())) {
            host.audit("ACCESS_DENIED", "user=" + user + " ip=" + ip + " path=/action action=" + name
                    + " required=" + action.permission(), user, ip);
            services.send(t, 403, forbiddenPage());
            return true;
        }
        if (action.mainAdminOnly() && !host.isMainAdmin(user)) {
            host.audit("FEATURE_BLOCKED", "module=" + moduleId + " action=" + name + " reason=main_admin_required", user, ip);
            answerAction(t, redirectTo, false, "Only the main admin can do this.");
            return true;
        }
        if (!binding.entry().serving()) {
            answerAction(t, redirectTo, false, "This feature is currently unavailable.");
            return true;
        }
        String reason = params.get("reason") == null ? "" : params.get("reason").trim();
        if (action.guarded()) {
            FeatureHost.Guard guard;
            try {
                guard = host.checkGuardrails(name, user, reason, params);
            } catch (RuntimeException ex) {
                host.warn("Guardrail check failed for module action " + name, ex);
                guard = FeatureHost.Guard.deny("The guardrails could not be checked, the action was not run.");
            }
            if (guard == null) {
                guard = FeatureHost.Guard.deny("The guardrails could not be checked, the action was not run.");
            }
            if (!guard.allowed()) {
                host.audit("ACTION_GUARDRAIL", "action=" + name + " actor=" + user + " result=" + guard.message(), user, ip);
                if (guard.reasonRequired() && reason.isEmpty() && services.guardrailChallenge(t, guard.message(), params)) {
                    return true;
                }
                answerAction(t, redirectTo, false, guard.message());
                return true;
            }
        }
        FeatureRequest request = new FeatureRequest("POST", "/action", Map.of(), params, "", headersOf(t), user, ip,
                host.isMainAdmin(user), host, services.sessionId(t));
        FeatureModule.ActionResult result;
        try {
            result = action.handler().handle(request);
            if (result == null) {
                throw new IllegalStateException("handler returned no result");
            }
        } catch (Throwable error) {
            if (error instanceof OutOfMemoryError) {
                throw (Error) error;
            }
            String incident = registry.fail(binding.entry(), "action " + name, error);
            host.audit("FEATURE_ACTION", "module=" + moduleId + " action=" + name + " ok=false error=incident-" + incident,
                    user, ip);
            answerAction(t, redirectTo, false, "The action failed (incident " + incident + "). See the server log.", 500);
            return true;
        }
        host.audit("FEATURE_ACTION", "module=" + moduleId + " action=" + name + " ok=" + result.ok()
                + (reason.isEmpty() ? "" : " reason=" + reason), user, ip);
        answerAction(t, redirectTo, result.ok(), result.message());
        return true;
    }

    private void answerAction(HttpExchange t, String redirectTo, boolean ok, String message) throws IOException {
        answerAction(t, redirectTo, ok, message, 200);
    }

    /** JSON when the caller asks for it ({@code Accept: application/json}), otherwise a redirect back with {@code ?msg=}. */
    private void answerAction(HttpExchange t, String redirectTo, boolean ok, String message, int jsonStatus) throws IOException {
        String accept = t.getRequestHeaders().getFirst("Accept");
        if (accept != null && accept.toLowerCase(Locale.ROOT).contains("application/json")) {
            t.getResponseHeaders().set("Content-Type", "application/json; charset=utf-8");
            services.send(t, jsonStatus, "{\"ok\":" + ok + ",\"message\":" + FeatureResponse.quote(message) + "}");
            return;
        }
        String target = services.withMessage(redirectTo == null || redirectTo.isBlank() ? "/" : redirectTo, message);
        services.redirect(t, ok ? target : target + (target.contains("?") ? "&" : "?") + "err=1");
    }

    // ------------------------------------------------------------------ request building

    private FeatureRequest buildRequest(HttpExchange t, String method, String path, String user, String ip) throws IOException {
        Map<String, String> query = parseParams(t.getRequestURI().getRawQuery());
        Map<String, String> form = Map.of();
        String body = "";
        if (!"GET".equals(method)) {
            byte[] raw = HttpSecurity.readRequestBody(t, MAX_BODY_BYTES);
            body = new String(raw, StandardCharsets.UTF_8);
            String type = t.getRequestHeaders().getFirst("Content-Type");
            if (type == null || type.toLowerCase(Locale.ROOT).startsWith("application/x-www-form-urlencoded")) {
                form = parseParams(body);
            }
        }
        Map<String, String> headers = headersOf(t);
        headers.put(FeatureRequest.LANGUAGE, services.language(t, user));
        return new FeatureRequest(method, path, query, form, body, headers, user, ip, host.isMainAdmin(user), host, services.sessionId(t));
    }

    private static Map<String, String> headersOf(HttpExchange t) {
        Map<String, String> out = new LinkedHashMap<>();
        for (String name : SAFE_HEADERS) {
            String value = t.getRequestHeaders().getFirst(name);
            if (value != null) {
                out.put(name, value);
            }
        }
        return out;
    }

    /** Decodes {@code a=1&b=2}; the first value of a repeated name wins, malformed pairs are skipped. */
    static Map<String, String> parseParams(String raw) {
        Map<String, String> out = new LinkedHashMap<>();
        if (raw == null || raw.isEmpty()) {
            return out;
        }
        for (String pair : raw.split("&")) {
            if (pair.isEmpty() || out.size() >= MAX_PARAMS) {
                continue;
            }
            int eq = pair.indexOf('=');
            try {
                String key = URLDecoder.decode(eq < 0 ? pair : pair.substring(0, eq), StandardCharsets.UTF_8);
                String value = eq < 0 ? "" : URLDecoder.decode(pair.substring(eq + 1), StandardCharsets.UTF_8);
                if (!key.isEmpty() && key.length() <= 128) {
                    out.putIfAbsent(key, value);
                }
            } catch (IllegalArgumentException ignored) {
                // malformed escape: skip the pair
            }
        }
        return out;
    }

    // ------------------------------------------------------------------ small pages

    static boolean isLocalTarget(String value) {
        return value != null && value.startsWith("/") && !value.startsWith("//") && value.indexOf('\\') < 0
                && value.indexOf('\r') < 0 && value.indexOf('\n') < 0;
    }

    private static String errorPage(String incident) {
        return "<!doctype html><meta charset=\"utf-8\"><title>Feature error</title>"
                + "<body style=\"font-family:sans-serif;padding:32px\"><h1>This page could not be shown</h1>"
                + "<p>The error was written to the server log (incident " + incident.replaceAll("[^0-9a-f]", "")
                + ").</p><p><a href=\"/\">Back to the dashboard</a></p></body>";
    }

    private static String unavailablePage() {
        return "<!doctype html><meta charset=\"utf-8\"><title>Feature unavailable</title>"
                + "<body style=\"font-family:sans-serif;padding:32px\"><h1>This feature is currently unavailable</h1>"
                + "<p>It did not start correctly. Details are in the server log.</p><p><a href=\"/\">Back to the dashboard</a></p></body>";
    }

    private static String forbiddenPage() {
        return "<html><body style='background:#0f172a;color:#fff;font-family:sans-serif;display:flex;align-items:center;"
                + "justify-content:center;height:100vh'><div><h1>403 Forbidden</h1><p>You do not have permission for this.</p></div></body></html>";
    }
}
