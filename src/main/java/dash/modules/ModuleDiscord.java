package dash.modules;

import dash.mcp.McpJson;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.function.Consumer;
import java.util.regex.Pattern;

/**
 * Messages from modules to Discord. Only addresses of Discord webhooks an admin wrote into the settings are ever called, nothing is
 * read back, no redirect is followed and nobody can be pinged.
 */
class ModuleDiscord {
    static final Pattern ADDRESS = Pattern.compile("https://(?:(?:ptb|canary)\\.)?discord(?:app)?\\.com/api(?:/v[0-9]{1,2})?/webhooks/[0-9]{5,25}/[A-Za-z0-9_-]{20,120}");

    private ThreadPoolExecutor worker;
    private HttpClient client;

    /** {@code failed} is called on another thread, with words that never contain the address. */
    void send(String address, String name, String text, Consumer<String> failed) {
        if (!ADDRESS.matcher(address).matches()) {
            failed.accept("this is not the address of a Discord webhook");
            return;
        }
        Map<String, Object> body = McpJson.obj("content", shorten(text, 1900), "allowed_mentions", McpJson.obj("parse", List.of()));
        if (!name.isBlank()) {
            body.put("username", shorten(name.trim(), 80));
        }
        synchronized (this) {
            if (worker == null) {
                worker = new ThreadPoolExecutor(0, 1, 30, TimeUnit.SECONDS, new ArrayBlockingQueue<>(100), run -> {
                    Thread t = new Thread(run, "Dash module messages");
                    t.setDaemon(true);
                    return t;
                }, (run, pool) -> failed.accept("too many messages to Discord are waiting"));
                client = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(5)).followRedirects(HttpClient.Redirect.NEVER).build();
            }
        }
        worker.execute(() -> post(address, McpJson.write(body), failed));
    }

    private void post(String address, String json, Consumer<String> failed) {
        try {
            HttpRequest request = HttpRequest.newBuilder(URI.create(address)).timeout(Duration.ofSeconds(8)).header("Content-Type", "application/json")
                    .POST(HttpRequest.BodyPublishers.ofString(json, StandardCharsets.UTF_8)).build();
            int status = client.send(request, HttpResponse.BodyHandlers.discarding()).statusCode();
            if (status / 100 != 2) {
                failed.accept("Discord did not take the message (" + status + ")");
            }
            Thread.sleep(500); // Discord allows about 30 messages a minute per webhook
        } catch (InterruptedException ex) {
            Thread.currentThread().interrupt();
        } catch (java.io.IOException | RuntimeException ex) {
            failed.accept("Discord could not be reached");
        }
    }

    synchronized void stop() {
        if (worker != null) {
            worker.shutdownNow();
            worker = null;
        }
    }

    private static String shorten(String text, int most) {
        return text.length() > most ? text.substring(0, most) : text;
    }
}
