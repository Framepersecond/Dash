package dash.community;

import dash.mcp.McpJson;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.Map;

/**
 * Optional lookup of a Java Edition account name at Mojang (name -> uuid). Used by the whitelist applications only when the
 * admin switched it on; it never blocks the visitor for long (short timeouts) and an unreachable service means "could not
 * verify", not "invalid". Platform free; the HTTP call is injectable for tests.
 */
public final class MojangClient {
    public enum Kind {
        FOUND, NOT_FOUND, UNAVAILABLE
    }

    public record Lookup(Kind kind, String name, String uuid) {
    }

    public record Reply(int status, String body) {
    }

    @FunctionalInterface
    public interface Fetcher {
        Reply get(String url) throws Exception;
    }

    static final String BASE = "https://api.mojang.com/users/profiles/minecraft/";

    private final Fetcher fetcher;

    public MojangClient() {
        this(defaultFetcher());
    }

    public MojangClient(Fetcher fetcher) {
        this.fetcher = fetcher;
    }

    public Lookup lookup(String name) {
        if (!NameRules.validName(name)) {
            return new Lookup(Kind.NOT_FOUND, name, "");
        }
        try {
            Reply reply = fetcher.get(BASE + name);
            if (reply == null) {
                return new Lookup(Kind.UNAVAILABLE, name, "");
            }
            if (reply.status() == 404 || reply.status() == 204) {
                return new Lookup(Kind.NOT_FOUND, name, "");
            }
            if (reply.status() != 200 || reply.body() == null || reply.body().length() > 4096) {
                return new Lookup(Kind.UNAVAILABLE, name, "");
            }
            Map<String, Object> json = McpJson.parseObject(reply.body());
            Object id = json.get("id");
            Object real = json.get("name");
            String uuid = id == null ? null : NameRules.normalizeUuid(String.valueOf(id));
            if (uuid == null || real == null || !NameRules.validName(String.valueOf(real))) {
                return new Lookup(Kind.UNAVAILABLE, name, "");
            }
            return new Lookup(Kind.FOUND, String.valueOf(real), uuid);
        } catch (Exception ex) {
            return new Lookup(Kind.UNAVAILABLE, name, "");
        }
    }

    private static Fetcher defaultFetcher() {
        HttpClient client = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(3)).followRedirects(HttpClient.Redirect.NEVER).build();
        return url -> {
            HttpRequest request = HttpRequest.newBuilder(URI.create(url)).timeout(Duration.ofSeconds(4)).header("Accept", "application/json").GET().build();
            HttpResponse<String> response = client.send(request, HttpResponse.BodyHandlers.ofString());
            return new Reply(response.statusCode(), response.body());
        };
    }
}
