package dash.pumpkin;

import dash.mcp.McpJson;

import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.WebSocket;
import java.time.Duration;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionStage;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicLong;

/**
 * Client of the Minecraft server management protocol (JSON-RPC over a WebSocket) as Pumpkin offers it. One connection is kept
 * and opened again when it broke. Calls block for at most a few seconds; after a failed connection the next attempts fail at
 * once for a short while, so a page never waits again and again.
 */
public final class PumpkinRpc {
    private static final Duration TIMEOUT = Duration.ofSeconds(3);
    private static final long COOLDOWN_NANOS = TimeUnit.SECONDS.toNanos(5);
    private static final int MAX_MESSAGE = 4 * 1024 * 1024;

    /** The server answered, but refused the call. */
    public static final class Refused extends IOException {
        public Refused(String message) {
            super(message);
        }
    }

    public record Endpoint(String host, int port, String secret) {
    }

    private final HttpClient http = HttpClient.newBuilder().connectTimeout(TIMEOUT).build();
    private final AtomicLong ids = new AtomicLong();
    private Link link;
    private long failedAt;
    private boolean failed;

    /** The {@code result} of the call. {@code params} may be null for calls without parameters. */
    public Object call(Endpoint endpoint, String method, Map<String, Object> params) throws IOException {
        Link current = connect(endpoint);
        long id = ids.incrementAndGet();
        CompletableFuture<Map<String, Object>> answer = new CompletableFuture<>();
        current.waiting.put(id, answer);
        try {
            Map<String, Object> request = params == null ? McpJson.obj("jsonrpc", "2.0", "id", id, "method", method)
                    : McpJson.obj("jsonrpc", "2.0", "id", id, "method", method, "params", params);
            current.send(McpJson.write(request));
            Map<String, Object> reply = answer.get(TIMEOUT.toMillis(), TimeUnit.MILLISECONDS);
            if (reply.get("error") instanceof Map<?, ?> error) {
                Object detail = error.get("data") == null ? error.get("message") : error.get("data");
                throw new Refused(String.valueOf(detail));
            }
            return reply.get("result");
        } catch (InterruptedException ex) {
            Thread.currentThread().interrupt();
            throw new IOException("interrupted", ex);
        } catch (ExecutionException | TimeoutException ex) {
            drop(current);
            throw new IOException("Pumpkin did not answer", ex);
        } finally {
            current.waiting.remove(id);
        }
    }

    /** Forgets a failed attempt, so the next call tries again at once. */
    public synchronized void retryNow() {
        failed = false;
    }

    public synchronized void close() {
        if (link != null) {
            link.fail(new IOException("closed"));
            link.socket.abort();
            link = null;
        }
    }

    private synchronized Link connect(Endpoint endpoint) throws IOException {
        if (link != null && link.open && link.endpoint.equals(endpoint)) {
            return link;
        }
        close();
        if (failed && System.nanoTime() - failedAt < COOLDOWN_NANOS) {
            throw new IOException("Pumpkin cannot be reached");
        }
        Link fresh = new Link(endpoint);
        try {
            fresh.socket = http.newWebSocketBuilder().connectTimeout(TIMEOUT).header("Authorization", "Bearer " + endpoint.secret())
                    .buildAsync(URI.create("ws://" + (endpoint.host().contains(":") ? "[" + endpoint.host() + "]" : endpoint.host()) + ":" + endpoint.port() + "/"), fresh)
                    .get(TIMEOUT.toMillis(), TimeUnit.MILLISECONDS);
        } catch (InterruptedException ex) {
            Thread.currentThread().interrupt();
            throw new IOException("interrupted", ex);
        } catch (ExecutionException | TimeoutException | RuntimeException ex) {
            failed = true;
            failedAt = System.nanoTime();
            throw new IOException("Pumpkin cannot be reached", ex);
        }
        failed = false;
        link = fresh;
        return fresh;
    }

    private synchronized void drop(Link broken) {
        if (link == broken) {
            close();
        }
    }

    private static final class Link implements WebSocket.Listener {
        private final Endpoint endpoint;
        private final Map<Long, CompletableFuture<Map<String, Object>>> waiting = new ConcurrentHashMap<>();
        private final StringBuilder text = new StringBuilder();
        private volatile WebSocket socket;
        private volatile boolean open = true;

        private Link(Endpoint endpoint) {
            this.endpoint = endpoint;
        }

        /** A WebSocket takes one message at a time. */
        private synchronized void send(String message) throws InterruptedException, ExecutionException, TimeoutException {
            socket.sendText(message, true).get(TIMEOUT.toMillis(), TimeUnit.MILLISECONDS);
        }

        @Override
        public CompletionStage<?> onText(WebSocket webSocket, CharSequence data, boolean last) {
            text.append(data);
            if (text.length() > MAX_MESSAGE) {
                fail(new IOException("answer too large"));
                webSocket.abort();
                return null;
            }
            if (last) {
                String message = text.toString();
                text.setLength(0);
                try {
                    Map<String, Object> reply = McpJson.parseObject(message);
                    // notifications (somebody joined, a rule changed) carry no id and are not needed here
                    CompletableFuture<Map<String, Object>> target = reply.get("id") instanceof Number n ? waiting.get(n.longValue()) : null;
                    if (target != null) {
                        target.complete(reply);
                    }
                } catch (RuntimeException ignored) {
                    // not JSON: the caller runs into its timeout
                }
            }
            webSocket.request(1);
            return null;
        }

        @Override
        public CompletionStage<?> onClose(WebSocket webSocket, int statusCode, String reason) {
            fail(new IOException("connection closed"));
            return null;
        }

        @Override
        public void onError(WebSocket webSocket, Throwable error) {
            fail(error);
        }

        private void fail(Throwable error) {
            open = false;
            waiting.values().forEach(f -> f.completeExceptionally(error));
        }
    }
}
