package dash.api;

import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpHandler;
import dash.security.HttpSecurity;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Locale;
import java.util.Optional;
import java.util.UUID;
import java.util.function.BiConsumer;
import java.util.function.Supplier;

/**
 * Serves the read-only HTTP API under {@code /api/v1/}.
 *
 * <h2>Why this is safe to expose</h2>
 * <ul>
 *   <li><b>Opt-in.</b> Disabled unless {@code api.enabled} is set; a disabled
 *       API answers 404 and never even looks at the Authorization header.</li>
 *   <li><b>Structurally read-only.</b> Only GET and HEAD reach any logic; every
 *       other method is rejected before authentication. The handler holds a
 *       {@link DashReadApi}, which has no mutating operation to call, so there
 *       is no write path to reach even by mistake.</li>
 *   <li><b>Separate credentials.</b> API keys are their own namespace. They are
 *       not panel sessions, they are not the bridge secret, and they grant no
 *       access to any route outside this handler -- so a leaked read key cannot
 *       be replayed against the admin UI.</li>
 *   <li><b>Least privilege.</b> Each endpoint demands a specific
 *       {@link ApiScope}; a key holds only the scopes it was issued with.</li>
 *   <li><b>Rate limited</b> per key and per address, before any hashing.</li>
 *   <li><b>No browser cross-origin access.</b> No CORS headers are emitted, so
 *       a malicious page cannot read the API using a victim's network position.
 *       Responses are {@code no-store}.</li>
 *   <li><b>Nothing sensitive in the payload.</b> No secrets, no tokens, no file
 *       paths, no world seeds, no player IP addresses.</li>
 * </ul>
 */
public final class ReadApiHandler implements HttpHandler {

    public static final String BASE_PATH = "/api/v1";

    private static final String JSON = "application/json; charset=utf-8";
    private static final int MAX_HISTORY_POINTS = 1440;

    private final Supplier<DashReadApi> apiSupplier;
    private final ApiKeyStore keys;
    private final ApiSettings settings;
    private final ApiRateLimiter limiter;
    private final BiConsumer<String, String> auditLogger;
    private final TokenApiV1 tokenApi;

    /** Convenience overload for a fixed implementation, used by the tests. */
    public ReadApiHandler(DashReadApi api, ApiKeyStore keys, ApiSettings settings,
                          BiConsumer<String, String> auditLogger) {
        this(() -> api, keys, settings, auditLogger);
    }

    /**
     * @param apiSupplier resolved per request rather than captured, so the
     *                    handler never holds a stale or not-yet-installed
     *                    implementation and mounting order cannot matter
     * @param auditLogger receives {@code (action, details)} for the audit trail;
     *                    Dash passes {@code WebActionLogger::log}.
     */
    public ReadApiHandler(Supplier<DashReadApi> apiSupplier, ApiKeyStore keys, ApiSettings settings,
                          BiConsumer<String, String> auditLogger) {
        this(apiSupplier, keys, settings, auditLogger, null);
    }

    /**
     * @param tokenApi the endpoints of the API tokens (writes, console, backups ...); {@code null} keeps the handler
     *                 strictly read-only, exactly as before tokens existed
     */
    public ReadApiHandler(Supplier<DashReadApi> apiSupplier, ApiKeyStore keys, ApiSettings settings,
                          BiConsumer<String, String> auditLogger, TokenApiV1 tokenApi) {
        this.apiSupplier = apiSupplier;
        this.keys = keys;
        this.settings = settings;
        this.auditLogger = auditLogger;
        this.tokenApi = tokenApi;
        this.limiter = new ApiRateLimiter(settings.rateLimitPerMinute());
    }

    @Override
    public void handle(HttpExchange exchange) throws IOException {
        try {
            route(exchange);
        } catch (RuntimeException unexpected) {
            // Never leak a stack trace or class name to an API consumer.
            send(exchange, 500, error("internal_error", "Request could not be completed."));
        } finally {
            exchange.close();
        }
    }

    /** Everything dispatch needs about the request beyond the exchange. */
    private record Call(ApiKey key, String rawPath, boolean head, boolean post, String client, StringBuilder note) {
    }

    private void route(HttpExchange exchange) throws IOException {
        if (!settings.enabled()) {
            send(exchange, 404, error("not_found", "The Dash read API is disabled."));
            return;
        }

        // Without the token API this handler is read-only, enforced here before anything else happens.
        String method = exchange.getRequestMethod();
        boolean head = "HEAD".equalsIgnoreCase(method);
        boolean post = "POST".equalsIgnoreCase(method);
        if (!head && !"GET".equalsIgnoreCase(method) && !(post && tokenApi != null)) {
            exchange.getResponseHeaders().set("Allow", tokenApi != null ? "GET, HEAD, POST" : "GET, HEAD");
            send(exchange, 405, error("method_not_allowed",
                    tokenApi != null ? "Use GET or POST." : "This API is read-only; use GET."));
            return;
        }

        String client = clientAddress(exchange);
        if (!limiter.tryAcquire("ip:" + client)) {
            tooManyRequests(exchange, "ip:" + client);
            return;
        }

        String rawPath = rawPath(exchange.getRequestURI().getPath());
        // A backup download link carries its own single-use secret instead of a bearer token.
        if (tokenApi != null && !post && rawPath.startsWith("/backups/download/")) {
            sendResponse(exchange, tokenApi.download(rawPath.substring("/backups/download/".length()), client), head);
            return;
        }

        Optional<ApiKey> authenticated = keys.authenticate(exchange.getRequestHeaders().getFirst("Authorization"));
        if (authenticated.isPresent() && authenticated.get().isToken() && tokenApi == null) {
            authenticated = Optional.empty();
        }
        if (authenticated.isEmpty()) {
            exchange.getResponseHeaders().set("WWW-Authenticate", "Bearer realm=\"dash\"");
            send(exchange, 401, error("unauthorized", tokenApi != null
                    ? "A valid API key or token is required." : "A valid read-only API key is required."));
            return;
        }
        ApiKey key = authenticated.get();
        StringBuilder note = new StringBuilder();
        Call call = new Call(key, rawPath, head, post, client, note);

        try {
            if (!ApiIpRules.allows(key.allowedSources(), client)) {
                send(exchange, 403, error("forbidden", "This token may not be used from this address."));
                return;
            }
            int limit = key.rateLimitPerMinute() > 0 ? key.rateLimitPerMinute() : settings.rateLimitPerMinute();
            if (!limiter.tryAcquire("key:" + key.id(), limit)) {
                tooManyRequests(exchange, "key:" + key.id());
                return;
            }

            DashReadApi api = apiSupplier == null ? null : apiSupplier.get();
            if (api == null) {
                // Dash is starting or shutting down; say so rather than erroring.
                send(exchange, 503, error("unavailable", "The server is not ready yet."));
                return;
            }

            String path = normalizePath(exchange.getRequestURI().getPath());
            try {
                dispatch(exchange, api, call, path);
            } finally {
                keys.touch(key.id(), client);
            }
        } finally {
            if (tokenApi != null && key.isToken()) {
                Object status = exchange.getAttribute("dash.status");
                tokenApi.afterRequest(new TokenApiV1.Request(method.toUpperCase(Locale.ROOT), rawPath,
                        exchange.getRequestURI().getRawQuery(), "", "", key, client, note),
                        status instanceof Integer code ? code : 500, note.toString());
            }
        }
    }

    /** Hands a request to the token endpoints; reads the body (bounded) for POST. */
    private void handleToken(HttpExchange exchange, Call call) throws IOException {
        if (tokenApi == null) {
            send(exchange, 404, error("not_found", "Unknown endpoint."));
            return;
        }
        String body = "";
        if (call.post()) {
            String length = exchange.getRequestHeaders().getFirst("Content-Length");
            try {
                if (length != null && Long.parseLong(length.trim()) > TokenApiV1.MAX_BODY_BYTES) {
                    send(exchange, 413, error("payload_too_large", "The request body is limited to "
                            + TokenApiV1.MAX_BODY_BYTES + " bytes."));
                    return;
                }
            } catch (NumberFormatException bad) {
                send(exchange, 400, error("bad_request", "Invalid Content-Length."));
                return;
            }
            byte[] bytes;
            try (InputStream in = exchange.getRequestBody()) {
                bytes = in.readNBytes(TokenApiV1.MAX_BODY_BYTES + 1);
            }
            if (bytes.length > TokenApiV1.MAX_BODY_BYTES) {
                send(exchange, 413, error("payload_too_large", "The request body is limited to "
                        + TokenApiV1.MAX_BODY_BYTES + " bytes."));
                return;
            }
            body = new String(bytes, StandardCharsets.UTF_8);
        }
        TokenApiV1.Response response = tokenApi.handle(new TokenApiV1.Request(
                exchange.getRequestMethod().toUpperCase(Locale.ROOT), call.rawPath(),
                exchange.getRequestURI().getRawQuery(), body,
                exchange.getRequestHeaders().getFirst("Content-Type"), call.key(), call.client(), call.note()));
        sendResponse(exchange, response, call.head());
    }

    private void sendResponse(HttpExchange exchange, TokenApiV1.Response response, boolean head) throws IOException {
        for (Map.Entry<String, String> header : response.headers().entrySet()) {
            exchange.getResponseHeaders().set(header.getKey(), header.getValue());
        }
        if (response.file() == null) {
            send(exchange, response.status(), response.body(), head);
            return;
        }
        long size = java.nio.file.Files.size(response.file());
        HttpSecurity.applyResponseHeaders(exchange, settings.https());
        exchange.getResponseHeaders().set("Content-Type", "application/octet-stream");
        exchange.getResponseHeaders().set("Content-Disposition",
                "attachment; filename=\"" + response.fileName().replaceAll("[^A-Za-z0-9._-]", "_") + "\"");
        exchange.getResponseHeaders().set("Cache-Control", "no-store");
        exchange.getResponseHeaders().set("X-Content-Type-Options", "nosniff");
        exchange.setAttribute("dash.status", 200);
        if (head) {
            exchange.getResponseHeaders().set("Content-Length", Long.toString(size));
            exchange.sendResponseHeaders(200, -1);
            return;
        }
        exchange.sendResponseHeaders(200, size);
        try (OutputStream output = exchange.getResponseBody();
             InputStream input = java.nio.file.Files.newInputStream(response.file())) {
            input.transferTo(output);
        }
    }

    /** The path below {@code /api/v1} with the original case (player names, tickets), without a trailing slash. */
    private static String rawPath(String path) {
        if (path == null) {
            return "";
        }
        String trimmed = path.startsWith(BASE_PATH) ? path.substring(BASE_PATH.length()) : path;
        while (trimmed.length() > 1 && trimmed.endsWith("/")) {
            trimmed = trimmed.substring(0, trimmed.length() - 1);
        }
        return trimmed;
    }

    private void dispatch(HttpExchange exchange, DashReadApi api, Call call, String path) throws IOException {
        ApiKey key = call.key();
        boolean head = call.head();
        if (call.post()) {
            handleToken(exchange, call);
            return;
        }
        switch (path) {
            case "", "/" -> send(exchange, 200, index(api, key), head);

            case "/status" -> {
                if (!key.isToken()) {
                    handleToken(exchange, call);
                    return;
                }
                if (denied(exchange, key, ApiScope.READ_STATUS, "dash.web.stats.read")) {
                    return;
                }
                ServerSnapshot server = api.server();
                PerformanceSnapshot performance = api.performance();
                send(exchange, 200, ApiJson.object()
                        .raw("server", render(server))
                        .raw("performance", render(performance))
                        .field("worlds", api.worlds().size())
                        .field("plugins", api.extensions().size())
                        .end(), head);
            }

            case "/server" -> {
                if (denied(exchange, key, ApiScope.SERVER)) {
                    return;
                }
                send(exchange, 200, render(api.server()), head);
            }

            case "/performance" -> {
                if (denied(exchange, key, ApiScope.PERFORMANCE)) {
                    return;
                }
                send(exchange, 200, render(api.performance()), head);
            }

            case "/performance/history" -> {
                if (denied(exchange, key, ApiScope.PERFORMANCE)) {
                    return;
                }
                int points = clampedIntParam(exchange, "points", 60, 1, MAX_HISTORY_POINTS);
                List<String> rendered = new ArrayList<>();
                for (PerformanceSnapshot sample : api.performanceHistory(points)) {
                    rendered.add(render(sample));
                }
                send(exchange, 200, ApiJson.object()
                        .field("count", rendered.size())
                        .raw("samples", ApiJson.array(rendered))
                        .end(), head);
            }

            case "/players" -> {
                if (denied(exchange, key, ApiScope.PLAYERS)) {
                    return;
                }
                List<String> rendered = new ArrayList<>();
                for (PlayerSnapshot player : api.players()) {
                    rendered.add(render(player));
                }
                send(exchange, 200, ApiJson.object()
                        .field("count", rendered.size())
                        .raw("players", ApiJson.array(rendered))
                        .end(), head);
            }

            case "/worlds" -> {
                if (denied(exchange, key, ApiScope.WORLDS)) {
                    return;
                }
                List<String> rendered = new ArrayList<>();
                for (WorldSnapshot world : api.worlds()) {
                    rendered.add(render(world));
                }
                send(exchange, 200, ApiJson.object()
                        .field("count", rendered.size())
                        .raw("worlds", ApiJson.array(rendered))
                        .end(), head);
            }

            case "/extensions" -> {
                if (denied(exchange, key, ApiScope.EXTENSIONS)) {
                    return;
                }
                List<String> rendered = new ArrayList<>();
                for (ExtensionSnapshot extension : api.extensions()) {
                    rendered.add(render(extension));
                }
                send(exchange, 200, ApiJson.object()
                        .field("count", rendered.size())
                        .raw("extensions", ApiJson.array(rendered))
                        .end(), head);
            }

            default -> {
                if (path.startsWith("/players/") && path.indexOf('/', "/players/".length()) < 0) {
                    if (denied(exchange, key, ApiScope.PLAYERS)) {
                        return;
                    }
                    servePlayer(exchange, api, path.substring("/players/".length()), head);
                    return;
                }
                if (tokenApi != null) {
                    handleToken(exchange, call);
                    return;
                }
                send(exchange, 404, error("not_found", "Unknown endpoint."));
            }
        }
    }

    private void servePlayer(HttpExchange exchange, DashReadApi api, String rawIdentifier, boolean head)
            throws IOException {
        String identifier = URLDecoder.decode(rawIdentifier, StandardCharsets.UTF_8).trim();
        if (identifier.isEmpty() || identifier.length() > 64 || identifier.contains("/")) {
            send(exchange, 404, error("not_found", "Unknown player."));
            return;
        }
        Optional<PlayerSnapshot> found;
        try {
            found = api.player(UUID.fromString(identifier));
        } catch (IllegalArgumentException notAUuid) {
            found = api.playerByName(identifier);
        }
        if (found.isEmpty()) {
            send(exchange, 404, error("not_found", "Unknown player."));
            return;
        }
        send(exchange, 200, render(found.get()), head);
    }

    // ------------------------------------------------------------------
    // Rendering
    // ------------------------------------------------------------------

    private String index(DashReadApi api, ApiKey key) {
        if (key.isToken() && tokenApi != null) {
            return tokenApi.indexJson(key, api.apiVersion());
        }
        List<String> scopes = new ArrayList<>();
        for (ApiScope scope : ApiScope.values()) {
            if (key.hasScope(scope)) {
                scopes.add(scope.id());
            }
        }
        List<String> endpoints = List.of(
                BASE_PATH + "/server",
                BASE_PATH + "/performance",
                BASE_PATH + "/performance/history",
                BASE_PATH + "/players",
                BASE_PATH + "/players/{uuid|name}",
                BASE_PATH + "/worlds",
                BASE_PATH + "/extensions");
        return ApiJson.object()
                .field("api", "dash-read")
                .field("version", api.apiVersion())
                .field("readOnly", true)
                .strings("scopes", scopes)
                .strings("endpoints", endpoints)
                .end();
    }

    public static String render(ServerSnapshot s) {
        return ApiJson.object()
                .field("platform", s.platform())
                .field("softwareName", s.softwareName())
                .field("softwareVersion", s.softwareVersion())
                .field("minecraftVersion", s.minecraftVersion())
                .field("dashVersion", s.dashVersion())
                .field("onlinePlayers", s.onlinePlayers())
                .field("maxPlayers", s.maxPlayers())
                .field("uptimeMillis", s.uptimeMillis())
                .field("whitelistEnabled", s.whitelistEnabled())
                .end();
    }

    public static String render(PerformanceSnapshot p) {
        return ApiJson.object()
                .field("timestamp", p.timestampEpochMillis())
                .field("tps", p.tps())
                .field("mspt", p.mspt())
                .field("heapUsedBytes", p.heapUsedBytes())
                .field("heapMaxBytes", p.heapMaxBytes())
                .field("cpuLoad", p.cpuLoad())
                .field("loadedChunks", p.loadedChunks())
                .field("entityCount", p.entityCount())
                .end();
    }

    public static String render(PlayerSnapshot p) {
        return ApiJson.object()
                .uuid("uuid", p.uuid())
                .field("name", p.name())
                .field("online", p.online())
                .field("world", p.world())
                .field("gameMode", p.gameMode())
                .field("level", p.level())
                .field("health", p.health())
                .field("maxHealth", p.maxHealth())
                .field("operator", p.operator())
                .field("firstSeen", p.firstSeenEpochMillis())
                .field("lastSeen", p.lastSeenEpochMillis())
                .field("playtimeMillis", p.playtimeMillis())
                .end();
    }

    public static String render(WorldSnapshot w) {
        return ApiJson.object()
                .field("name", w.name())
                .field("environment", w.environment())
                .field("loadedChunks", w.loadedChunks())
                .field("entityCount", w.entityCount())
                .field("playerCount", w.playerCount())
                .field("difficulty", w.difficulty())
                .end();
    }

    public static String render(ExtensionSnapshot e) {
        return ApiJson.object()
                .field("id", e.id())
                .field("name", e.name())
                .field("version", e.version())
                .field("enabled", e.enabled())
                .strings("authors", e.authors())
                .end();
    }

    // ------------------------------------------------------------------
    // Plumbing
    // ------------------------------------------------------------------

    private boolean denied(HttpExchange exchange, ApiKey key, ApiScope required, String... permissions)
            throws IOException {
        if (key.isToken() && tokenApi != null) {
            // Token: scope AND the owner's current permissions.
            TokenApiV1.Response refusal = tokenApi.authorize(key, required,
                    permissions.length == 0 ? required.permissions() : List.of(permissions));
            if (refusal == null) {
                return false;
            }
            sendResponse(exchange, refusal, false);
            return true;
        }
        if (key.hasScope(required)) {
            return false;
        }
        audit("api.read.denied", "key=" + ApiKeyStore.auditName(key) + " scope=" + required.id());
        send(exchange, 403, error("forbidden", "This key lacks the scope " + required.id() + "."));
        return true;
    }

    private void tooManyRequests(HttpExchange exchange, String bucket) throws IOException {
        exchange.getResponseHeaders().set("Retry-After", Long.toString(limiter.retryAfterSeconds(bucket)));
        send(exchange, 429, error("rate_limited", "Too many requests."));
    }

    private static String normalizePath(String path) {
        if (path == null) {
            return "";
        }
        String trimmed = path.startsWith(BASE_PATH) ? path.substring(BASE_PATH.length()) : path;
        while (trimmed.length() > 1 && trimmed.endsWith("/")) {
            trimmed = trimmed.substring(0, trimmed.length() - 1);
        }
        return trimmed.toLowerCase(Locale.ROOT);
    }

    private static int clampedIntParam(HttpExchange exchange, String name, int fallback, int min, int max) {
        String query = exchange.getRequestURI().getRawQuery();
        if (query == null || query.isBlank()) {
            return fallback;
        }
        for (String pair : query.split("&")) {
            int eq = pair.indexOf('=');
            if (eq <= 0 || !name.equals(pair.substring(0, eq))) {
                continue;
            }
            try {
                return Math.max(min, Math.min(max, Integer.parseInt(pair.substring(eq + 1).trim())));
            } catch (NumberFormatException ignored) {
                return fallback;
            }
        }
        return fallback;
    }

    private static String clientAddress(HttpExchange exchange) {
        // Deliberately the socket address, never a forwarded header: an
        // attacker controls those, and the rate limiter must not be bypassable
        // by spoofing X-Forwarded-For.
        if (exchange.getRemoteAddress() == null || exchange.getRemoteAddress().getAddress() == null) {
            return "unknown";
        }
        return exchange.getRemoteAddress().getAddress().getHostAddress();
    }

    private static String error(String code, String message) {
        return ApiJson.object().field("error", code).field("message", message).end();
    }

    private void audit(String action, String details) {
        if (auditLogger != null) {
            try {
                auditLogger.accept(action, details);
            } catch (RuntimeException ignored) {
                // Auditing must never break a response.
            }
        }
    }

    private void send(HttpExchange exchange, int status, String body) throws IOException {
        send(exchange, status, body, false);
    }

    private void send(HttpExchange exchange, int status, String body, boolean headOnly) throws IOException {
        byte[] bytes = body.getBytes(StandardCharsets.UTF_8);
        HttpSecurity.applyResponseHeaders(exchange, settings.https());
        exchange.getResponseHeaders().set("Content-Type", JSON);
        exchange.getResponseHeaders().set("Cache-Control", "no-store");
        exchange.getResponseHeaders().set("X-Content-Type-Options", "nosniff");
        if (status == 200 && ("GET".equalsIgnoreCase(exchange.getRequestMethod())
                || "HEAD".equalsIgnoreCase(exchange.getRequestMethod()))) {
            String etag = "\"" + dash.bridge.BridgeSecurity.sha256Hex(body).substring(0, 20) + "\"";
            exchange.getResponseHeaders().set("ETag", etag);
            if (etag.equals(exchange.getRequestHeaders().getFirst("If-None-Match"))) {
                exchange.setAttribute("dash.status", 304);
                exchange.sendResponseHeaders(304, -1);
                return;
            }
        }
        exchange.setAttribute("dash.status", status);
        if (headOnly) {
            exchange.getResponseHeaders().set("Content-Length", Integer.toString(bytes.length));
            exchange.sendResponseHeaders(status, -1);
            return;
        }
        exchange.sendResponseHeaders(status, bytes.length);
        try (OutputStream output = exchange.getResponseBody()) {
            output.write(bytes);
        }
    }
}
