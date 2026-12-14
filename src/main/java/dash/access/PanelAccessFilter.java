package dash.access;

import com.sun.net.httpserver.Filter;
import com.sun.net.httpserver.HttpContext;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpHandler;
import com.sun.net.httpserver.HttpServer;
import dash.security.ClientIp;

import java.io.IOException;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.concurrent.Executor;
import java.util.function.Supplier;

/**
 * The IP allow-list gate. It runs before every handler of the panel's HTTP server (pages, static assets, login,
 * {@code /action}, {@code /api/...}, {@code /api/v1}, {@code /mcp}, module routes), so a blocked address never reaches a
 * session check or a login form. Use {@link #guard(HttpServer, Supplier)}: every context created on the returned server
 * gets the filter, also those added later by feature modules.
 *
 * <p>Platform free; identical in Dash, ForgeDash and FabricDash.</p>
 */
public final class PanelAccessFilter extends Filter {
    static final String BLOCKED_PAGE = "<!doctype html><html lang=\"en\"><head><meta charset=\"utf-8\"><title>403 Forbidden</title>"
            + "<meta name=\"viewport\" content=\"width=device-width,initial-scale=1\"></head><body style=\"font-family:system-ui,sans-serif;max-width:560px;margin:15vh auto;padding:0 16px\">"
            + "<h1 style=\"font-size:22px\">Access denied</h1><p>This panel does not accept connections from your network address.</p>"
            + "<p style=\"color:#666;font-size:14px\">If you run this server, add your address to the panel's IP allow-list or switch it off in the server console with <code>/dash allowlist off</code>.</p></body></html>";

    private final Supplier<ClientIp.Mode> mode;

    public PanelAccessFilter(Supplier<ClientIp.Mode> mode) {
        this.mode = mode == null ? () -> ClientIp.Mode.AUTO : mode;
    }

    /** Wraps {@code server} so that every context it creates is guarded by a {@link PanelAccessFilter}. */
    public static HttpServer guard(HttpServer server, Supplier<ClientIp.Mode> mode) {
        return new GuardedServer(server, new PanelAccessFilter(mode));
    }

    @Override
    public String description() {
        return "Dash panel IP allow-list";
    }

    @Override
    public void doFilter(HttpExchange exchange, Chain chain) throws IOException {
        String peer = "";
        try {
            if (exchange.getRemoteAddress() != null && exchange.getRemoteAddress().getAddress() != null) {
                peer = exchange.getRemoteAddress().getAddress().getHostAddress();
            }
        } catch (RuntimeException ignored) {
        }
        Map<String, String> forwarding = new LinkedHashMap<>();
        for (String name : PanelAccess.FORWARDING_HEADERS) {
            String value = exchange.getRequestHeaders().getFirst(name);
            if (value != null) {
                forwarding.put(name, value.length() > 2048 ? value.substring(0, 2048) : value);
            }
        }
        PanelAccess access = PanelAccess.Holder.current();
        PanelAccess.enter(new PanelAccess.Peer(peer, forwarding));
        try {
            String path = exchange.getRequestURI() == null ? "" : exchange.getRequestURI().getPath();
            PanelAccess.Decision decision = access.decide(peer, name -> exchange.getRequestHeaders().getFirst(name), path, currentMode());
            if (!decision.allowed()) {
                access.recordBlocked(decision.clientIp(), path);
                refuse(exchange);
                return;
            }
            chain.doFilter(exchange);
        } finally {
            PanelAccess.leave();
        }
    }

    private ClientIp.Mode currentMode() {
        try {
            ClientIp.Mode m = mode.get();
            return m == null ? ClientIp.Mode.AUTO : m;
        } catch (RuntimeException ex) {
            return ClientIp.Mode.AUTO;
        }
    }

    private static void refuse(HttpExchange exchange) throws IOException {
        try (exchange) {
            byte[] body = BLOCKED_PAGE.getBytes(StandardCharsets.UTF_8);
            exchange.getResponseHeaders().set("Content-Type", "text/html; charset=utf-8");
            exchange.getResponseHeaders().set("Cache-Control", "no-store");
            exchange.getResponseHeaders().set("X-Content-Type-Options", "nosniff");
            exchange.getResponseHeaders().set("X-Frame-Options", "DENY");
            exchange.getResponseHeaders().set("Content-Security-Policy", "default-src 'none'; style-src 'unsafe-inline'");
            exchange.getResponseHeaders().set("Referrer-Policy", "no-referrer");
            boolean head = "HEAD".equalsIgnoreCase(exchange.getRequestMethod());
            exchange.sendResponseHeaders(403, head ? -1 : body.length);
            if (!head) {
                try (OutputStream out = exchange.getResponseBody()) {
                    out.write(body);
                }
            }
        }
    }

    /** Delegating server that adds the filter to every context. */
    private static final class GuardedServer extends HttpServer {
        private final HttpServer delegate;
        private final Filter filter;

        GuardedServer(HttpServer delegate, Filter filter) {
            this.delegate = delegate;
            this.filter = filter;
        }

        @Override
        public void bind(InetSocketAddress addr, int backlog) throws IOException {
            delegate.bind(addr, backlog);
        }

        @Override
        public void start() {
            delegate.start();
        }

        @Override
        public void setExecutor(Executor executor) {
            delegate.setExecutor(executor);
        }

        @Override
        public Executor getExecutor() {
            return delegate.getExecutor();
        }

        @Override
        public void stop(int delay) {
            delegate.stop(delay);
        }

        @Override
        public HttpContext createContext(String path, HttpHandler handler) {
            HttpContext context = delegate.createContext(path, handler);
            context.getFilters().add(0, filter);
            return context;
        }

        @Override
        public HttpContext createContext(String path) {
            HttpContext context = delegate.createContext(path);
            context.getFilters().add(0, filter);
            return context;
        }

        @Override
        public void removeContext(String path) {
            delegate.removeContext(path);
        }

        @Override
        public void removeContext(HttpContext context) {
            delegate.removeContext(context);
        }

        @Override
        public InetSocketAddress getAddress() {
            return delegate.getAddress();
        }
    }
}
