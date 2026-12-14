package dash.mcp;

import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpHandler;
import dash.api.ApiIpRules;
import dash.api.ApiKey;
import dash.api.ApiKeyStore;
import dash.api.ApiRateLimiter;
import dash.security.HttpSecurity;

import java.io.IOException;
import java.io.OutputStream;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;
import java.util.Map;
import java.util.function.BooleanSupplier;
import java.util.function.Supplier;

/**
 * {@code POST /mcp}: the Streamable HTTP endpoint of the MCP server (platform free, JDK HTTP types only).
 *
 * <h2>Order of the checks (cheapest and least informative first)</h2>
 * <ol>
 *   <li><b>Kill switch</b>: MCP is off by default and the whole endpoint answers 404 while it is off (no look at any header).</li>
 *   <li>Path exactly {@code /mcp}; method POST only ({@code GET}, {@code DELETE} ... answer 405 with {@code Allow: POST}:
 *       this server never streams, so there is no SSE stream to open and no session to end).</li>
 *   <li><b>Origin</b>: a request with an {@code Origin} header (a browser) is refused unless that origin is allow-listed
 *       (the panel's public address, the admin's list) or both the origin and the {@code Host} are loopback. This
 *       stops cross-site pages and DNS-rebinding pages (their origin is the attacker's name, whatever it resolves to).
 *       Tools and scripts send no {@code Origin} and are not affected.</li>
 *   <li>Per-address rate limit (socket address, never a forwarded header), before any hashing.</li>
 *   <li>{@code Content-Type: application/json}, an {@code Accept} that allows JSON.</li>
 *   <li><b>Bearer token</b> ({@code dash_pat_}, not the read-only legacy keys): 401 + {@code WWW-Authenticate: Bearer};
 *       source address list, per-token rate limit, owner still exists.</li>
 *   <li>{@code MCP-Protocol-Version} supported, body at most {@value #MAX_BODY_BYTES} bytes, then the protocol layer.</li>
 * </ol>
 * No CORS header is ever sent; responses are {@code no-store}.
 */
public final class McpHttpHandler implements HttpHandler {

    public static final String PATH = "/mcp";
    public static final int MAX_BODY_BYTES = 128 * 1024;
    private static final long AUDIT_INTERVAL_MILLIS = 60_000L;
    private static final String JSON = "application/json; charset=utf-8";

    private final McpService service;
    private final ApiKeyStore keys;
    private final McpState state;
    private final Supplier<String> publicPanelUrl;
    private final BooleanSupplier https;
    private final ApiRateLimiter limiter;
    private final Map<String, Long> auditTimes = new ConcurrentHashMap<>();

    public McpHttpHandler(McpService service, ApiKeyStore keys, Supplier<String> publicPanelUrl, BooleanSupplier https) {
        this.service = service;
        this.keys = keys;
        this.state = service.state();
        this.publicPanelUrl = publicPanelUrl;
        this.https = https;
        this.limiter = new ApiRateLimiter(McpState.MAX_RATE);
    }

    @Override
    public void handle(HttpExchange exchange) throws IOException {
        try {
            route(exchange);
        } catch (RuntimeException unexpected) {
            send(exchange, McpProtocol.error(500, null, McpProtocol.INTERNAL_ERROR, "Internal error.", null));
        } finally {
            exchange.close();
        }
    }

    private void route(HttpExchange exchange) throws IOException {
        if (!state.enabled()) {
            send(exchange, McpProtocol.error(404, null, -32000, "The MCP server is switched off.", null));
            return;
        }
        String path = exchange.getRequestURI().getPath();
        if (!PATH.equals(path) && !(PATH + "/").equals(path)) {
            send(exchange, McpProtocol.error(404, null, -32000, "Not found.", null));
            return;
        }
        String client = clientAddress(exchange);
        if (!"POST".equalsIgnoreCase(exchange.getRequestMethod())) {
            exchange.getResponseHeaders().set("Allow", "POST");
            send(exchange, McpProtocol.error(405, null, -32000, "Use POST. This server has no event stream and no sessions.", null));
            return;
        }
        String origin = exchange.getRequestHeaders().getFirst("Origin");
        if (origin != null && !originAllowed(origin, exchange.getRequestHeaders().getFirst("Host"),
                state.allowedOrigins(), publicPanelUrl == null ? "" : publicPanelUrl.get())) {
            denied("origin", client, "Origin refused: " + clip(origin));
            send(exchange, McpProtocol.error(403, null, -32000, "This origin is not allowed to call the MCP server.", null));
            return;
        }
        if (!limiter.tryAcquire("ip:" + client, Math.max(state.ratePerMinute() * 3, 60))) {
            tooMany(exchange, "ip:" + client);
            return;
        }
        String type = exchange.getRequestHeaders().getFirst("Content-Type");
        if (type == null || !type.toLowerCase(Locale.ROOT).trim().startsWith("application/json")) {
            send(exchange, McpProtocol.error(415, null, -32000, "Send the request as application/json.", null));
            return;
        }
        String accept = exchange.getRequestHeaders().getFirst("Accept");
        if (accept != null && !accept.isBlank() && !acceptsJson(accept)) {
            send(exchange, McpProtocol.error(406, null, -32000, "This server answers with application/json.", null));
            return;
        }

        Optional<ApiKey> authenticated = keys.authenticate(exchange.getRequestHeaders().getFirst("Authorization"));
        if (authenticated.isEmpty()) {
            denied("auth", client, "No valid token");
            exchange.getResponseHeaders().set("WWW-Authenticate", "Bearer realm=\"dash-mcp\"");
            send(exchange, McpProtocol.error(401, null, -32000, "A valid API token (dash_pat_...) is required as Authorization: Bearer.", null));
            return;
        }
        ApiKey key = authenticated.get();
        if (!key.isToken()) {
            denied("auth", client, "Read-only API key refused");
            exchange.getResponseHeaders().set("WWW-Authenticate", "Bearer realm=\"dash-mcp\"");
            send(exchange, McpProtocol.error(401, null, -32000, "Read-only API keys cannot use MCP. Create an API token in the panel.", null));
            return;
        }
        if (!ApiIpRules.allows(key.allowedSources(), client)) {
            denied("source:" + key.id(), client, "Token " + ApiKeyStore.auditLabel(key) + " used from a refused address");
            send(exchange, McpProtocol.error(403, null, -32000, "This token may not be used from this address.", null));
            return;
        }
        int limit = key.rateLimitPerMinute() > 0 ? key.rateLimitPerMinute() : state.ratePerMinute();
        if (!limiter.tryAcquire("key:" + key.id(), limit)) {
            denied("rate:" + key.id(), client, "Rate limit exceeded by token " + ApiKeyStore.auditLabel(key));
            tooMany(exchange, "key:" + key.id());
            return;
        }
        if (!service.services().backend().userExists(key.owner())) {
            try {
                keys.revokeOwnedBy(key.owner());
            } catch (IOException ignored) {
                // the check fails closed on every request anyway
            }
            exchange.getResponseHeaders().set("WWW-Authenticate", "Bearer realm=\"dash-mcp\"");
            send(exchange, McpProtocol.error(401, null, -32000, "A valid API token is required.", null));
            return;
        }
        String version = exchange.getRequestHeaders().getFirst("MCP-Protocol-Version");
        if (version != null && !McpProtocol.SUPPORTED_VERSIONS.contains(version.trim())) {
            send(exchange, McpProtocol.error(400, null, -32000,
                    "Unsupported MCP-Protocol-Version. Supported: " + String.join(", ", McpProtocol.SUPPORTED_VERSIONS) + ".", null));
            return;
        }

        String body;
        try {
            body = new String(HttpSecurity.readRequestBody(exchange, MAX_BODY_BYTES), StandardCharsets.UTF_8);
        } catch (HttpSecurity.RequestBodyTooLargeException tooLarge) {
            drain(exchange);
            send(exchange, McpProtocol.error(413, null, -32000, "The request body is limited to " + MAX_BODY_BYTES + " bytes.", null));
            return;
        } catch (IOException bad) {
            send(exchange, McpProtocol.error(400, null, -32000, "The request body could not be read.", null));
            return;
        }
        try {
            McpProtocol.Reply reply = service.protocol().handle(body, service.session(key, client));
            send(exchange, reply);
        } finally {
            keys.touch(key.id(), client);
        }
    }

    // ------------------------------------------------------------------ origin

    /**
     * Whether a browser origin may call the endpoint: it is in the admin's list or is the panel's own public address,
     * or the origin and the Host header are both loopback (a local tool on the same machine). Anything else, including
     * {@code Origin: null} and an origin that merely equals the Host header (DNS rebinding), is refused.
     */
    public static boolean originAllowed(String origin, String hostHeader, List<String> allowed, String publicUrl) {
        String normalized = normalizeOrigin(origin);
        if (normalized == null) {
            return false;
        }
        for (String candidate : allowed) {
            if (normalized.equals(normalizeOrigin(candidate))) {
                return true;
            }
        }
        String own = normalizeOrigin(publicUrl);
        if (own != null && normalized.equals(own)) {
            return true;
        }
        URI uri = URI.create(normalized);
        return loopback(uri.getHost()) && loopback(hostOf(hostHeader));
    }

    public static String normalizeOrigin(String value) {
        if (value == null || value.isBlank()) {
            return null;
        }
        try {
            URI uri = URI.create(value.trim());
            String scheme = uri.getScheme();
            if (uri.getHost() == null || scheme == null
                    || (!scheme.equalsIgnoreCase("http") && !scheme.equalsIgnoreCase("https"))) {
                return null;
            }
            int port = uri.getPort();
            String host = uri.getHost().toLowerCase(Locale.ROOT);
            boolean standard = port < 0 || (port == 80 && scheme.equalsIgnoreCase("http")) || (port == 443 && scheme.equalsIgnoreCase("https"));
            return scheme.toLowerCase(Locale.ROOT) + "://" + host + (standard ? "" : ":" + port);
        } catch (IllegalArgumentException ex) {
            return null;
        }
    }

    private static String hostOf(String hostHeader) {
        if (hostHeader == null) {
            return "";
        }
        String value = hostHeader.trim().toLowerCase(Locale.ROOT);
        if (value.startsWith("[")) {
            int end = value.indexOf(']');
            return end > 0 ? value.substring(0, end + 1) : value;
        }
        int colon = value.lastIndexOf(':');
        return colon > 0 ? value.substring(0, colon) : value;
    }

    private static boolean loopback(String host) {
        if (host == null) {
            return false;
        }
        String h = host.toLowerCase(Locale.ROOT);
        return h.equals("localhost") || h.equals("127.0.0.1") || h.equals("[::1]") || h.equals("::1");
    }

    private static boolean acceptsJson(String accept) {
        String lower = accept.toLowerCase(Locale.ROOT);
        return lower.contains("application/json") || lower.contains("*/*") || lower.contains("application/*");
    }

    // ------------------------------------------------------------------ plumbing

    /** Reads and discards (a bounded amount of) an unwanted request body, so the client sees our answer, not a reset. */
    private static void drain(HttpExchange exchange) {
        try (java.io.InputStream in = exchange.getRequestBody()) {
            byte[] buffer = new byte[16 * 1024];
            long total = 0L;
            int read;
            while (total < 4L * 1024 * 1024 && (read = in.read(buffer)) != -1) {
                total += read;
            }
        } catch (IOException ignored) {
            // the client went away
        }
    }

    private void tooMany(HttpExchange exchange, String bucket) throws IOException {
        exchange.getResponseHeaders().set("Retry-After", Long.toString(limiter.retryAfterSeconds(bucket)));
        send(exchange, McpProtocol.error(429, null, -32000, "Too many requests. Wait for the time in Retry-After.", null));
    }

    /** Audits and logs a refused request, at most once a minute per kind and address (scanners must not flood the log). */
    private void denied(String kind, String client, String summary) {
        long now = System.currentTimeMillis();
        String bucket = kind + "|" + client;
        Long last = auditTimes.get(bucket);
        if (last != null && now - last < AUDIT_INTERVAL_MILLIS) {
            return;
        }
        if (auditTimes.size() > 2000) {
            auditTimes.entrySet().removeIf(entry -> now - entry.getValue() >= AUDIT_INTERVAL_MILLIS);
        }
        auditTimes.put(bucket, now);
        try {
            service.audit("MCP_DENIED", "MCP request refused: " + clip(summary), "", client);
        } catch (RuntimeException ignored) {
            // auditing never breaks a response
        }
        state.record(new McpState.CallEntry(now, "-", "", "", "denied", 0L, clip(summary)));
    }

    private static String clip(String value) {
        String clean = value == null ? "" : value.replaceAll("\\p{Cntrl}", " ");
        return clean.length() > 160 ? clean.substring(0, 160) : clean;
    }

    private static String clientAddress(HttpExchange exchange) {
        if (exchange.getRemoteAddress() == null || exchange.getRemoteAddress().getAddress() == null) {
            return "unknown";
        }
        return exchange.getRemoteAddress().getAddress().getHostAddress();
    }

    private void send(HttpExchange exchange, McpProtocol.Reply reply) throws IOException {
        HttpSecurity.applyResponseHeaders(exchange, https != null && https.getAsBoolean());
        exchange.getResponseHeaders().set("Cache-Control", "no-store");
        exchange.getResponseHeaders().set("X-Content-Type-Options", "nosniff");
        if (reply.body() == null) {
            exchange.sendResponseHeaders(reply.status(), -1);
            return;
        }
        byte[] bytes = reply.body().getBytes(StandardCharsets.UTF_8);
        exchange.getResponseHeaders().set("Content-Type", JSON);
        exchange.sendResponseHeaders(reply.status(), bytes.length);
        try (OutputStream output = exchange.getResponseBody()) {
            output.write(bytes);
        }
    }
}
