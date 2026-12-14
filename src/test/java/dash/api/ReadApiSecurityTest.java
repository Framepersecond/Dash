package dash.api;

import com.sun.net.httpserver.HttpServer;

import java.net.InetSocketAddress;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Comparator;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

/**
 * Regression suite for the read-only API.
 *
 * <p>These are the guarantees the API is allowed to make. They run against a
 * real {@link HttpServer} with a real {@link ApiKeyStore} on disk, so what is
 * verified is the shipped behaviour, not a mock of it.
 *
 * <p>Follows the project's standalone-test convention: call {@link #run()} from
 * {@code SecurityUtilitiesTest.main}, and fail by throwing.
 */
public final class ReadApiSecurityTest {

    private static boolean apiEnabled = true;
    private static int rateLimit = 1000;

    private ReadApiSecurityTest() {
    }

    public static void main(String[] args) throws Exception {
        run();
    }

    public static void run() throws Exception {
        Path dir = Files.createTempDirectory("dash-read-api-test");
        try {
            Path keyFile = dir.resolve("api-keys.txt");
            ApiKeyStore store = new ApiKeyStore(keyFile);

            ApiKeyStore.IssuedKey full = store.issue("full", ApiScope.parse("*"), 0);
            ApiKeyStore.IssuedKey limited = store.issue("limited", ApiScope.parse("server:read"), 0);
            ApiKeyStore.IssuedKey doomed = store.issue("doomed", ApiScope.parse("*"), 0);

            ApiSettings settings = new ApiSettings() {
                @Override
                public boolean enabled() {
                    return apiEnabled;
                }

                @Override
                public int rateLimitPerMinute() {
                    return rateLimit;
                }

                @Override
                public boolean https() {
                    return false;
                }
            };

            apiEnabled = true;
            rateLimit = 1000;
            HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
            server.createContext(ReadApiHandler.BASE_PATH,
                    new ReadApiHandler(new StubApi(), store, settings, (action, details) -> {
                    }));
            server.start();
            String base = "http://127.0.0.1:" + server.getAddress().getPort() + ReadApiHandler.BASE_PATH;
            HttpClient http = HttpClient.newHttpClient();

            try {
                // The API is read-only at the transport layer, before auth.
                for (String method : List.of("POST", "PUT", "DELETE", "PATCH")) {
                    check(send(http, base + "/server", full.token(), method).statusCode() == 405,
                            method + " must be rejected on a read-only API");
                }
                check("GET, HEAD".equals(send(http, base + "/server", full.token(), "POST")
                                .headers().firstValue("Allow").orElse("")),
                        "405 must advertise the permitted methods");

                // Authentication fails closed and reveals nothing.
                check(get(http, base + "/server", null).statusCode() == 401,
                        "missing credentials must be rejected");
                check(get(http, base + "/server", "dash_ak_zzz.zzz").statusCode() == 401,
                        "a malformed token must be rejected");
                check(get(http, base + "/server", "dash_ak_" + full.key().id() + ".wrong").statusCode() == 401,
                        "a known key id with the wrong secret must be rejected");
                check(sendRaw(http, base + "/server", "Basic " + full.token()).statusCode() == 401,
                        "only the Bearer scheme may authenticate");
                check(get(http, base + "/server", null).headers().firstValue("WWW-Authenticate").isPresent(),
                        "401 must carry WWW-Authenticate");

                // Scopes are enforced per endpoint.
                check(get(http, base + "/server", limited.token()).statusCode() == 200,
                        "an in-scope read must succeed");
                for (String path : List.of("/players", "/worlds", "/extensions")) {
                    check(get(http, base + path, limited.token()).statusCode() == 403,
                            "out-of-scope read " + path + " must be forbidden");
                }

                // Revocation and expiry take effect.
                store.revoke(doomed.key().id());
                check(get(http, base + "/server", doomed.token()).statusCode() == 401,
                        "a revoked key must stop working");
                check(expiredKeyIsRejected(store, keyFile),
                        "an expired key must stop working");

                // Secrets never reach disk or the wire.
                String secret = full.token().substring(full.token().indexOf('.') + 1);
                String stored = Files.readString(keyFile);
                check(!stored.contains(secret), "the plaintext token must never be stored");
                check(stored.contains(full.key().secretHashHex()), "the key file must store the hash");

                HttpResponse<String> ok = get(http, base + "/server", full.token());
                check("no-store".equals(ok.headers().firstValue("Cache-Control").orElse("")),
                        "API responses must not be cached");
                check(ok.headers().firstValue("Access-Control-Allow-Origin").isEmpty(),
                        "no CORS header may be sent, or browsers could read the API cross-origin");
                check(ok.headers().firstValue("Content-Type").orElse("").startsWith("application/json"),
                        "responses must be typed as JSON");
                check(!ok.body().contains(secret) && !ok.body().contains(full.key().secretHashHex()),
                        "no credential material may appear in a response body");

                // Payloads are correct and free of sensitive fields.
                check(ok.body().contains("\"platform\":\"test\"") && ok.body().contains("\"maxPlayers\":20"),
                        "the server payload must carry its fields");
                String players = get(http, base + "/players", full.token()).body();
                check(players.contains("Tester\\\"quote\\n"),
                        "quotes and control characters must be JSON-escaped");
                check(!players.toLowerCase().contains("\"ip\""),
                        "player payloads must never include addresses");
                check(!get(http, base + "/worlds", full.token()).body().toLowerCase().contains("seed"),
                        "world payloads must never include the seed");
                String index = get(http, base, limited.token()).body();
                check(index.contains("\"server:read\"") && !index.contains("players:read"),
                        "the index must list only the scopes a key actually holds");
                check(get(http, base + "/nope", full.token()).statusCode() == 404,
                        "unknown endpoints must 404");
                check(get(http, base + "/players/11111111-2222-3333-4444-555555555555", full.token())
                                .statusCode() == 200,
                        "a player must be addressable by uuid");

                // The master switch really switches it off.
                apiEnabled = false;
                HttpResponse<String> off = get(http, base + "/server", full.token());
                check(off.statusCode() == 404, "a disabled API must answer 404");
                check(!off.body().contains("platform"), "a disabled API must not leak data");
                apiEnabled = true;
            } finally {
                server.stop(0);
            }

            checkRateLimiting(store, settings, full.token(), http);
        } finally {
            deleteRecursively(dir);
        }
        System.out.println("Dash read-only API security tests passed.");
    }

    private static void checkRateLimiting(ApiKeyStore store, ApiSettings settings,
                                          String token, HttpClient http) throws Exception {
        rateLimit = 5;
        HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext(ReadApiHandler.BASE_PATH,
                new ReadApiHandler(new StubApi(), store, settings, (action, details) -> {
                }));
        server.start();
        try {
            String base = "http://127.0.0.1:" + server.getAddress().getPort() + ReadApiHandler.BASE_PATH;
            int status = 200;
            for (int i = 0; i < 12; i++) {
                status = get(http, base + "/server", token).statusCode();
            }
            check(status == 429, "a burst beyond the configured rate must be throttled");
            check(get(http, base + "/server", token).headers().firstValue("Retry-After").isPresent(),
                    "429 must tell the caller when to retry");
        } finally {
            server.stop(0);
            rateLimit = 1000;
        }
    }

    /** Ages a freshly issued key past its expiry by rewriting the store on disk. */
    private static boolean expiredKeyIsRejected(ApiKeyStore store, Path keyFile) throws Exception {
        ApiKeyStore.IssuedKey expiring = store.issue("expiring", ApiScope.parse("*"), 0);
        StringBuilder rewritten = new StringBuilder();
        for (String line : Files.readString(keyFile).split("\n")) {
            if (line.startsWith(expiring.key().id() + "\t")) {
                String[] parts = line.split("\t", -1);
                parts[4] = "1";
                line = String.join("\t", parts);
            }
            rewritten.append(line).append("\n");
        }
        Files.writeString(keyFile, rewritten.toString());
        return new ApiKeyStore(keyFile).authenticate("Bearer " + expiring.token()).isEmpty();
    }

    // ------------------------------------------------------------------

    private static HttpResponse<String> get(HttpClient c, String url, String token) throws Exception {
        return send(c, url, token, "GET");
    }

    private static HttpResponse<String> send(HttpClient c, String url, String token, String method)
            throws Exception {
        HttpRequest.Builder builder = HttpRequest.newBuilder(URI.create(url));
        if (token != null) {
            builder.header("Authorization", "Bearer " + token);
        }
        builder.method(method, HttpRequest.BodyPublishers.noBody());
        return c.send(builder.build(), HttpResponse.BodyHandlers.ofString());
    }

    private static HttpResponse<String> sendRaw(HttpClient c, String url, String authorization)
            throws Exception {
        return c.send(HttpRequest.newBuilder(URI.create(url))
                .header("Authorization", authorization).GET().build(),
                HttpResponse.BodyHandlers.ofString());
    }

    private static void deleteRecursively(Path root) throws Exception {
        if (!Files.exists(root)) {
            return;
        }
        try (var paths = Files.walk(root)) {
            for (Path path : paths.sorted(Comparator.reverseOrder()).toList()) {
                Files.deleteIfExists(path);
            }
        }
    }

    private static void check(boolean condition, String message) {
        if (!condition) {
            throw new AssertionError(message);
        }
    }

    /** A fixed data source, so assertions are about the API, not the server. */
    private static final class StubApi implements DashReadApi {
        @Override
        public String apiVersion() {
            return API_VERSION;
        }

        @Override
        public ServerSnapshot server() {
            return new ServerSnapshot("test", "Paper", "1.2.3", "1.21.8", "4.5", 3, 20, 1000L, true);
        }

        @Override
        public PerformanceSnapshot performance() {
            return new PerformanceSnapshot(1L, 19.98, 12.5, 100L, 200L, 0.25, 42, 7);
        }

        @Override
        public List<PerformanceSnapshot> performanceHistory(int maxPoints) {
            return List.of(performance());
        }

        @Override
        public List<PlayerSnapshot> players() {
            return List.of(new PlayerSnapshot(
                    UUID.fromString("11111111-2222-3333-4444-555555555555"),
                    "Tester\"quote\n", true, "world", "SURVIVAL", 5, 20.0, 20.0, false, 1L, 2L, 3L));
        }

        @Override
        public Optional<PlayerSnapshot> player(UUID uuid) {
            return players().stream().filter(p -> p.uuid().equals(uuid)).findFirst();
        }

        @Override
        public Optional<PlayerSnapshot> playerByName(String name) {
            return players().stream().filter(p -> p.name().equalsIgnoreCase(name)).findFirst();
        }

        @Override
        public List<WorldSnapshot> worlds() {
            return List.of(new WorldSnapshot("world", "NORMAL", 10, 5, 1, "HARD"));
        }

        @Override
        public List<ExtensionSnapshot> extensions() {
            return List.of(new ExtensionSnapshot("dash", "Dash", "4.5", true, List.of("Frxme")));
        }
    }
}
