package dash.security;

import com.sun.net.httpserver.HttpServer;
import dash.api.ApiCommandDenyList;
import dash.api.ApiIpRules;
import dash.api.ApiJsonIn;
import dash.api.ApiKey;
import dash.api.ApiKeyStore;
import dash.api.ApiScope;
import dash.api.ApiSettings;
import dash.api.ApiTokenPolicy;
import dash.api.DashReadApi;
import dash.api.ExtensionSnapshot;
import dash.api.PerformanceSnapshot;
import dash.api.PlayerSnapshot;
import dash.api.ReadApiHandler;
import dash.api.ServerSnapshot;
import dash.api.TokenApiBackend;
import dash.api.TokenApiV1;
import dash.api.WorldSnapshot;
import dash.bridge.BridgeSecurity;
import dash.data.AutopilotEngine;
import dash.feature.FeatureHost;

import java.net.InetSocketAddress;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.Executors;
import java.util.function.Function;

/**
 * J1: API tokens with scopes and the write API. Platform-free (no Bukkit): the store, the policy, the deny list, the
 * request validation and the whole {@code /api/v1} token surface through a real in-process HTTP server with a fake
 * {@link TokenApiBackend}. The panel UI part is in {@link ApiAccessModuleTest}.
 */
public final class ApiTokensTest {

    private static volatile boolean apiEnabled = true;
    private static volatile int rateLimit = 1000;
    private static final List<String> ALL_RESPONSES = new CopyOnWriteArrayList<>();

    private ApiTokensTest() {
    }

    public static void main(String[] args) throws Exception {
        run();
    }

    public static void run() throws Exception {
        storeAndHashing();
        policyMatrix();
        denyList();
        ipRules();
        strictJson();
        httpSurface();
        ApiAccessModuleTest.run();
        System.out.println("ApiTokensTest: all checks passed");
    }

    // ------------------------------------------------------------------ store

    private static void storeAndHashing() throws Exception {
        Path dir = Files.createTempDirectory("dash-token-store");
        try {
            Path file = dir.resolve("api-keys.txt");
            ApiKeyStore store = new ApiKeyStore(file);
            ApiKeyStore.IssuedKey issued = store.issueToken(new ApiKeyStore.TokenRequest("alice", "CI deploy",
                    Set.of(ApiScope.READ_STATUS, ApiScope.WRITE_PLAYERS), 30, List.of("10.0.0.0/8"), 17));
            String token = issued.token();
            check(token.matches("dash_pat_[A-Za-z0-9_-]{43}"), "token format dash_pat_ + 32 bytes base64url: " + token.length());
            ApiKey key = issued.key();
            check(key.isToken() && key.owner().equals("alice") && key.label().equals("CI deploy"), "fields stored");
            check(key.displayPrefix().equals(token.substring(0, 13)), "display prefix is the first characters");
            check(!key.displayPrefix().equals(token), "prefix is not the token");
            check(key.expiresAtEpochMillis() > System.currentTimeMillis() + 29L * 86_400_000L, "30 day expiry");
            check(key.rateLimitPerMinute() == 17 && key.allowedSources().equals(List.of("10.0.0.0/8")), "rate and sources kept");

            String stored = Files.readString(file);
            check(!stored.contains(token), "the plaintext token is never stored");
            check(!stored.contains(token.substring(9)), "not even the secret part is stored");
            check(stored.contains(BridgeSecurity.sha256Hex(token)) && stored.contains(key.secretHashHex()), "the SHA-256 hash is stored");
            check(store.list().stream().noneMatch(k -> k.toString().contains(token)), "listing has no secret");

            check(store.authenticate("Bearer " + token).isPresent(), "token authenticates");
            check(store.authenticate("bearer " + token).isPresent(), "scheme is case-insensitive");
            check(store.authenticate("Bearer " + token + "x").isEmpty(), "wrong secret fails");
            check(store.authenticate("Bearer dash_pat_" + "A".repeat(43)).isEmpty(), "unknown well-formed token fails");
            check(store.authenticate("Bearer dash_pat_short").isEmpty(), "malformed token fails");
            check(store.authenticate("Basic " + token).isEmpty() && store.authenticate(null).isEmpty(), "other schemes fail");

            // reload from disk keeps everything, tokens work after a restart
            ApiKeyStore reloaded = new ApiKeyStore(file);
            Optional<ApiKey> again = reloaded.authenticate("Bearer " + token);
            check(again.isPresent() && again.get().scopes().equals(key.scopes()) && again.get().owner().equals("alice"),
                    "token survives a restart");
            check(again.get().allowedSources().equals(List.of("10.0.0.0/8")) && again.get().rateLimitPerMinute() == 17, "extra columns survive");

            // legacy v1 rows (eight columns) still load as read-only keys
            ApiKeyStore legacy = new ApiKeyStore(dir.resolve("legacy.txt"));
            ApiKeyStore.IssuedKey old = legacy.issue("old", ApiScope.parse("*"), 0);
            String legacyText = Files.readString(dir.resolve("legacy.txt"));
            String legacyRow = legacyText.lines().filter(l -> l.startsWith(old.key().id())).findFirst().orElseThrow();
            String[] cols = legacyRow.split("\t", -1);
            Files.writeString(dir.resolve("legacy8.txt"), String.join("\t", java.util.Arrays.copyOf(cols, 8)) + "\n");
            ApiKeyStore from8 = new ApiKeyStore(dir.resolve("legacy8.txt"));
            check(from8.authenticate("Bearer " + old.token()).map(k -> !k.isToken()).orElse(false), "a v1 row loads as a legacy key");
            check(legacy.authenticate("Bearer " + old.token()).isPresent(), "legacy key still authenticates");
            check(store.authenticate("Bearer dash_ak_" + key.id() + ".whatever").isEmpty(),
                    "a token id cannot be used with the legacy prefix");

            // revoke
            check(store.revoke(key.id()), "revoke works");
            check(store.authenticate("Bearer " + token).isEmpty(), "a revoked token stops working");
            check(store.find(key.id()).get().revokedAtEpochMillis() > 0, "revocation time recorded");
            check(store.rotate(key.id()).isEmpty(), "a revoked token cannot be rotated");

            // rotation
            ApiKeyStore.IssuedKey second = store.issueToken(new ApiKeyStore.TokenRequest("alice", "second",
                    Set.of(ApiScope.READ_STATUS), 10, List.of(), 0));
            ApiKeyStore.IssuedKey rotated = store.rotate(second.key().id()).orElseThrow();
            check(rotated.key().id().equals(second.key().id()) && rotated.key().label().equals("second"), "rotation keeps id and name");
            check(!rotated.token().equals(second.token()), "rotation makes a new secret");
            check(store.authenticate("Bearer " + second.token()).isEmpty(), "the old secret dies at once");
            check(store.authenticate("Bearer " + rotated.token()).isPresent(), "the new secret works");
            check(!Files.readString(file).contains(rotated.token()), "rotated secret not stored");

            // expiry (the row is rewritten with a past expiry and loaded again)
            ApiKeyStore.IssuedKey shortLived = store.issueToken(new ApiKeyStore.TokenRequest("bob", "short",
                    Set.of(ApiScope.READ_STATUS), 1, List.of(), 0));
            StringBuilder rewritten = new StringBuilder();
            for (String line : Files.readAllLines(file)) {
                if (line.startsWith(shortLived.key().id() + "\t")) {
                    String[] c = line.split("\t", -1);
                    c[4] = Long.toString(System.currentTimeMillis() - 1000L);
                    line = String.join("\t", c);
                }
                rewritten.append(line).append('\n');
            }
            Files.writeString(file, rewritten.toString());
            check(new ApiKeyStore(file).authenticate("Bearer " + shortLived.token()).isEmpty(), "an expired token stops working");

            // owner deletion
            ApiKeyStore.IssuedKey carol = store.issueToken(new ApiKeyStore.TokenRequest("carol", "c1", Set.of(ApiScope.READ_STATUS), 10, List.of(), 0));
            check(store.revokeOwnedBy("carol") == 1 && store.authenticate("Bearer " + carol.token()).isEmpty(), "revoking by owner works");
            check(store.activeOwners().contains("alice") && !store.activeOwners().contains("carol"), "active owners");

            // limits
            ApiKeyStore small = new ApiKeyStore(dir.resolve("limit.txt"));
            for (int i = 0; i < ApiKeyStore.MAX_TOKENS_PER_OWNER; i++) {
                small.issueToken(new ApiKeyStore.TokenRequest("dave", "t" + i, Set.of(ApiScope.READ_STATUS), 5, List.of(), 0));
            }
            boolean refused = false;
            try {
                small.issueToken(new ApiKeyStore.TokenRequest("dave", "extra", Set.of(ApiScope.READ_STATUS), 5, List.of(), 0));
            } catch (IllegalStateException expected) {
                refused = true;
            }
            check(refused, "a user cannot hoard tokens");
            check(ApiKeyStore.auditLabel(key).contains("CI deploy") && !ApiKeyStore.auditLabel(key).contains(token), "audit label has the name, never the token");
            check(ApiKeyStore.forFile(file) == ApiKeyStore.forFile(file), "shared instance per file");
            String line = "API token " + ApiKeyStore.auditLabel(key) + " method=POST path=/players/Steve/ban status=200";
            check(dash.ai.AiRedactor.redact(line, 500).contains("CI deploy"), "the redactor keeps the token name in audit lines");
            check(dash.ai.AiRedactor.redact("pasted " + token + " here", 500).contains("[REDACTED_TOKEN]")
                    && !dash.ai.AiRedactor.redact("pasted " + token + " here", 500).contains(token.substring(12)), "a pasted token is redacted");
        } finally {
            deleteRecursively(dir);
        }
    }

    // ------------------------------------------------------------------ policy

    private static void policyMatrix() throws Exception {
        Path dir = Files.createTempDirectory("dash-token-policy");
        try {
            ApiKeyStore store = new ApiKeyStore(dir.resolve("k.txt"));
            Map<String, Set<String>> grants = new LinkedHashMap<>();
            grants.put("reader", Set.of("dash.web.api.tokens.read", "dash.web.stats.read", "dash.web.plugins.read", "dash.web.console.read"));
            grants.put("moderator", Set.of("dash.web.api.tokens.read", "dash.web.api.tokens.write", "dash.web.players.kick",
                    "dash.web.players.ban", "dash.web.whitelist.manage", "dash.web.players.read"));
            grants.put("writer-no-perms", Set.of("dash.web.api.tokens.read", "dash.web.api.tokens.write"));
            grants.put("outsider", Set.of());
            ApiTokenPolicy.Rights rights = new ApiTokenPolicy.Rights() {
                @Override
                public boolean isMainAdmin(String user) {
                    return "root".equals(user);
                }

                @Override
                public boolean has(String user, String permission) {
                    return "root".equals(user) || grants.getOrDefault(user, Set.of()).contains(permission);
                }
            };
            check(ok(ApiTokenPolicy.validate("reader", "monitor", List.of("read:status", "read:console"), "", "", "", rights, store)),
                    "reader may create a read token for rights it has");
            ApiTokenPolicy.Decision def = ApiTokenPolicy.validate("reader", "m2", List.of("read:status"), "", "", "", rights, store);
            check(def.request().ttlDays() == 90, "default expiry is 90 days");
            check(!ok(ApiTokenPolicy.validate("reader", "m3", List.of("read:audit"), "", "", "", rights, store)),
                    "a scope implying a right the creator lacks is refused");
            check(!ok(ApiTokenPolicy.validate("reader", "m4", List.of("write:console"), "", "", "", rights, store)),
                    "write scope without the tokens.write right is refused");
            check(!ok(ApiTokenPolicy.validate("writer-no-perms", "w1", List.of("write:console"), "", "", "", rights, store)),
                    "write right without the implied rights is refused");
            check(ok(ApiTokenPolicy.validate("moderator", "w2", List.of("write:players", "read:players"), "", "", "", rights, store)),
                    "write scopes with tokens.write and every implied right");
            check(!ok(ApiTokenPolicy.validate("moderator", "w3", List.of("admin:tokens"), "", "", "", rights, store)),
                    "admin:tokens is main admin only");
            check(ok(ApiTokenPolicy.validate("root", "a1", List.of("admin:tokens", "write:console", "write:settings"), "never", "", "", rights, store)),
                    "main admin may create write/admin tokens and a never-expiring one");
            check(ApiTokenPolicy.validate("root", "a2", List.of("read:status"), "never", "", "", rights, store).request().ttlDays() == 0,
                    "never means no expiry");
            check(!ok(ApiTokenPolicy.validate("moderator", "n1", List.of("read:players"), "never", "", "", rights, store)),
                    "never-expiring tokens are main admin only");
            check(!ok(ApiTokenPolicy.validate("moderator", "n2", List.of("read:players"), "0", "", "", rights, store)), "0 is never");
            check(!ok(ApiTokenPolicy.validate("moderator", "n3", List.of("read:players"), "366", "", "", rights, store)), "more than 365 days refused");
            check(!ok(ApiTokenPolicy.validate("moderator", "n4", List.of("read:players"), "-5", "", "", rights, store)), "negative expiry refused");
            check(ok(ApiTokenPolicy.validate("moderator", "n5", List.of("read:players"), "365", "", "", rights, store)), "365 days is the maximum");
            check(!ok(ApiTokenPolicy.validate("outsider", "o1", List.of("read:status"), "", "", "", rights, store)), "no right to the section");
            check(!ok(ApiTokenPolicy.validate("reader", "", List.of("read:status"), "", "", "", rights, store)), "name required");
            check(!ok(ApiTokenPolicy.validate("reader", "x".repeat(65), List.of("read:status"), "", "", "", rights, store)), "name length");
            check(!ok(ApiTokenPolicy.validate("reader", "bad<name>", List.of("read:status"), "", "", "", rights, store)), "name characters");
            check(!ok(ApiTokenPolicy.validate("reader", "m5", List.of(), "", "", "", rights, store)), "at least one scope");
            check(!ok(ApiTokenPolicy.validate("reader", "m6", List.of("server:read"), "", "", "", rights, store)), "legacy scopes cannot be picked");
            check(!ok(ApiTokenPolicy.validate("reader", "m7", List.of("read:files"), "", "", "", rights, store)), "read:files needs the files.read right the reader lacks");
            check(!ok(ApiTokenPolicy.validate("reader", "m8", List.of("nonsense"), "", "", "", rights, store)), "unknown scope refused");
            check(!ok(ApiTokenPolicy.validate("reader", "m9", List.of("read:status"), "", "not an ip", "", rights, store)), "bad address refused");
            check(!ok(ApiTokenPolicy.validate("reader", "m10", List.of("read:status"), "", "", "0", rights, store)), "rate limit below 1");
            check(!ok(ApiTokenPolicy.validate("reader", "m11", List.of("read:status"), "", "", "99999", rights, store)), "rate limit above the maximum");
            check(!ok(ApiTokenPolicy.validate("reader", "m12", List.of("read:status"), "", "", "abc", rights, store)), "rate limit must be a number");
            check(ApiTokenPolicy.validate("reader", "m13", List.of("read:status"), "", "1.2.3.4, 10.0.0.0/8", "30", rights, store).request().allowedSources().size() == 2,
                    "addresses and rate accepted");
            store.issueToken(ApiTokenPolicy.validate("reader", "dup", List.of("read:status"), "", "", "", rights, store).request());
            check(!ok(ApiTokenPolicy.validate("reader", "DUP", List.of("read:status"), "", "", "", rights, store)), "duplicate active names refused");
            check(!ApiTokenPolicy.mayPick("reader", ApiScope.WRITE_CONSOLE, rights) && ApiTokenPolicy.mayPick("root", ApiScope.ADMIN_TOKENS, rights),
                    "mayPick follows the same rules");
            check(ApiTokenPolicy.impliedPermissions(Set.of(ApiScope.WRITE_PLAYERS)).containsAll(
                    List.of("dash.web.players.kick", "dash.web.players.ban", "dash.web.whitelist.manage")), "implied permissions");
        } finally {
            deleteRecursively(dir);
        }
    }

    private static boolean ok(ApiTokenPolicy.Decision decision) {
        return decision.ok();
    }

    // ------------------------------------------------------------------ deny list, ip rules, json

    private static void denyList() {
        for (String denied : List.of("stop", "/stop", "STOP", "minecraft:stop", "bukkit:reload", "reload", "reload confirm", "rl",
                "restart", "spigot:restart", "op Steve", "/op Steve", "deop Steve", "ban-ip 1.2.3.4", "pardon-ip 1.2.3.4",
                "whitelist off", "whitelist  OFF", "/whitelist reload", "execute as @a run stop", "execute at @a run execute as @s run op Steve",
                "minecraft:execute as @a run deop x", "save-off", "lp user x permission set *", "luckperms group default", "dash api create x",
                "plugman unload Dash", "function evil:all", "rcon")) {
            check(ApiCommandDenyList.problem(denied) != null, "denied: " + denied);
        }
        for (String allowed : List.of("say hello", "list", "whitelist add Steve", "whitelist on", "whitelist list", "tp Steve 0 70 0",
                "time set day", "execute as @a run say hi", "give Steve diamond 1", "weather clear", "save-all", "kick Steve afk", "ban Steve")) {
            check(ApiCommandDenyList.problem(allowed) == null, "allowed: " + allowed);
        }
        check(ApiCommandDenyList.problem("") != null && ApiCommandDenyList.problem("   ") != null, "empty refused");
        for (String bypass : List.of("execute unless entity @e[name=\" run \"] run op attacker", "return run op attacker", "execute if function evil:all", "execute as @a[name=\"x run y\"] run stop")) {
            check(ApiCommandDenyList.problem(bypass) != null, "wrapper bypass denied: " + bypass);
        }
        check(ApiCommandDenyList.problem("say " + "x".repeat(3000)) != null, "overlong refused");
        check(ApiCommandDenyList.problem("say a\nstop") != null, "control characters refused");
        check(ApiCommandDenyList.problem("kill @e", Set.of("kill")) != null, "operator-defined roots");
    }

    private static void ipRules() {
        check(ApiIpRules.parse("").ok() && ApiIpRules.parse("").entries().isEmpty(), "empty list is allowed (any address)");
        check(ApiIpRules.allows(List.of(), "9.9.9.9"), "no list allows everything");
        List<String> list = ApiIpRules.parse("203.0.113.7, 10.0.0.0/8; 2001:db8::/32 192.168.1.0/24").entries();
        check(list.size() == 4, "parsed four entries");
        check(ApiIpRules.allows(list, "203.0.113.7") && !ApiIpRules.allows(list, "203.0.113.8"), "exact");
        check(ApiIpRules.allows(list, "10.200.3.4") && !ApiIpRules.allows(list, "11.0.0.1"), "cidr v4");
        check(ApiIpRules.allows(list, "192.168.1.200") && !ApiIpRules.allows(list, "192.168.2.1"), "cidr /24");
        check(ApiIpRules.allows(list, "2001:db8:1::5") && !ApiIpRules.allows(list, "2001:db9::1"), "cidr v6");
        check(ApiIpRules.allows(list, "::ffff:10.1.1.1"), "v4-mapped v6 matches the v4 rule");
        check(!ApiIpRules.allows(list, "unknown") && !ApiIpRules.allows(list, ""), "unparseable address is refused");
        for (String bad : List.of("example.com", "300.1.1.1", "1.2.3.4/33", "1.2.3.4/-1", "::1/129", "10.0.0.0/abc", "1.2.3")) {
            check(!ApiIpRules.parse(bad).ok(), "rejected: " + bad);
        }
        check(!ApiIpRules.parse("1.1.1.1,1.1.1.2,1.1.1.3,1.1.1.4,1.1.1.5,1.1.1.6,1.1.1.7,1.1.1.8,1.1.1.9,1.1.1.10,1.1.1.11,1.1.1.12,1.1.1.13,1.1.1.14,1.1.1.15,1.1.1.16,1.1.1.17").ok(),
                "at most 16 entries");
    }

    private static void strictJson() {
        Map<String, Object> ok = ApiJsonIn.parseObject("{\"a\":\"x\\ny\\u0041\",\"n\":12,\"f\":1.5,\"b\":true,\"z\":null}");
        check("x\nyA".equals(ok.get("a")) && Long.valueOf(12).equals(ok.get("n")) && Boolean.TRUE.equals(ok.get("b")) && ok.containsKey("z"), "values parsed");
        check(ApiJsonIn.parseObject("").isEmpty() && ApiJsonIn.parseObject("{}").isEmpty(), "empty body is an empty object");
        for (String bad : List.of("[]", "{\"a\":{}}", "{\"a\":[1]}", "{\"a\":1,\"a\":2}", "{\"a\":1} x", "{\"a\":1", "{a:1}", "{\"a\":\"\u0001\"}",
                "\"s\"", "{\"a\":tru}", "{\"a\":\"\\q\"}", "{\"a\":\"\\u12\"}", "{\"a\":1,}", "null")) {
            boolean threw = false;
            try {
                ApiJsonIn.parseObject(bad);
            } catch (ApiJsonIn.BadJson expected) {
                threw = true;
            }
            check(threw, "rejected JSON: " + bad.replace("\u0001", "<ctl>"));
        }
        boolean tooLong = false;
        try {
            ApiJsonIn.parseObject("{\"a\":\"" + "x".repeat(5000) + "\"}");
        } catch (ApiJsonIn.BadJson expected) {
            tooLong = true;
        }
        check(tooLong, "overlong strings rejected");
    }

    // ------------------------------------------------------------------ http

    private static void httpSurface() throws Exception {
        Path dir = Files.createTempDirectory("dash-token-http");
        HttpServer server = null;
        try {
            Path keyFile = dir.resolve("api-keys.txt");
            ApiKeyStore store = new ApiKeyStore(keyFile);
            FakeBackend backend = new FakeBackend(dir);
            TokenApiV1 tokens = new TokenApiV1(backend, store);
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
            server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
            server.createContext(ReadApiHandler.BASE_PATH, new ReadApiHandler(() -> new StubApi(), store, settings,
                    (action, details) -> {
                    }, tokens));
            server.setExecutor(Executors.newFixedThreadPool(4));
            server.start();
            String base = "http://127.0.0.1:" + server.getAddress().getPort() + ReadApiHandler.BASE_PATH;
            Http http = new Http(base);

            ApiKeyStore.IssuedKey all = issue(store, "root", "all", ApiScope.READ_STATUS, ApiScope.READ_CONSOLE, ApiScope.READ_PLAYERS,
                    ApiScope.READ_GUARDIAN, ApiScope.READ_INTELLIGENCE, ApiScope.READ_BACKUPS, ApiScope.READ_AUDIT, ApiScope.WRITE_CONSOLE,
                    ApiScope.WRITE_PLAYERS, ApiScope.WRITE_AUTOPILOT, ApiScope.WRITE_BACKUPS, ApiScope.WRITE_SETTINGS, ApiScope.ADMIN_TOKENS);
            ApiKeyStore.IssuedKey statusOnly = issue(store, "root", "status-only", ApiScope.READ_STATUS);
            ApiKeyStore.IssuedKey legacy = store.issue("legacy", ApiScope.parse("*"), 0);

            // ---- authentication
            Reply anon = http.get("/status", null);
            check(anon.status == 401 && anon.header("WWW-Authenticate") != null, "no token: 401 with WWW-Authenticate");
            check(http.get("/status", "dash_pat_" + "A".repeat(43)).status == 401, "unknown token: 401");
            check(http.get("/status", "garbage").status == 401, "garbage: 401");
            check(http.send("GET", "/status", "Basic " + all.token(), null, null).status == 401, "Basic scheme refused");
            apiEnabled = false;
            check(http.get("/status", all.token()).status == 404, "a disabled API answers 404");
            apiEnabled = true;

            // ---- legacy keys keep working and cannot use token endpoints
            check(http.get("/server", legacy.token()).status == 200, "legacy key: legacy endpoint works");
            check(http.get("/status", legacy.token()).status == 403 && http.get("/audit", legacy.token()).status == 403, "legacy key cannot use token endpoints");
            check(http.post("/console/command", legacy.token(), "{\"command\":\"say x\"}").status == 403, "legacy key cannot write");
            check(http.get("/tokens", legacy.token()).body.contains("token_required"), "legacy key is told to use a token");

            // ---- status, index, headers
            Reply status = http.get("/status", statusOnly.token());
            check(status.status == 200 && status.body.contains("\"performance\"") && status.body.contains("\"tps\""), "status works");
            check("no-store".equals(status.header("Cache-Control")) && status.header("ETag") != null, "no-store and ETag");
            check(http.send("GET", "/status", "Bearer " + statusOnly.token(), null, Map.of("If-None-Match", status.header("ETag"))).status == 304, "If-None-Match gives 304");
            check(status.header("Access-Control-Allow-Origin") == null, "no CORS");
            Reply index = http.get("", statusOnly.token());
            check(index.body.contains("\"read:status\"") && !index.body.contains("write:players") && index.body.contains("/api/v1/status"), "index shows the token's scopes only");
            check(http.get("/server", statusOnly.token()).status == 200 && http.get("/worlds", statusOnly.token()).status == 200
                    && http.get("/extensions", statusOnly.token()).status == 200, "read:status opens the legacy status endpoints");
            check(http.get("/players", statusOnly.token()).status == 403, "read:status does not open players");

            // ---- scope matrix
            record Probe(String method, String path, String body, ApiScope needed) {
            }
            List<Probe> probes = List.of(
                    new Probe("GET", "/status", null, ApiScope.READ_STATUS),
                    new Probe("GET", "/console", null, ApiScope.READ_CONSOLE),
                    new Probe("POST", "/console/command", "{\"command\":\"say hi\"}", ApiScope.WRITE_CONSOLE),
                    new Probe("GET", "/players", null, ApiScope.READ_PLAYERS),
                    new Probe("GET", "/whitelist", null, ApiScope.READ_PLAYERS),
                    new Probe("POST", "/players/Steve/kick", "{\"reason\":\"afk\"}", ApiScope.WRITE_PLAYERS),
                    new Probe("POST", "/whitelist/add", "{\"player\":\"Steve\",\"reason\":\"ok\"}", ApiScope.WRITE_PLAYERS),
                    new Probe("GET", "/guardian/lookup?player=Steve", null, ApiScope.READ_GUARDIAN),
                    new Probe("GET", "/intelligence/diagnosis", null, ApiScope.READ_INTELLIGENCE),
                    new Probe("GET", "/autopilot", null, ApiScope.READ_INTELLIGENCE),
                    new Probe("POST", "/autopilot/run-now", "{}", ApiScope.WRITE_AUTOPILOT),
                    new Probe("GET", "/backups", null, ApiScope.READ_BACKUPS),
                    new Probe("POST", "/backups", "{}", ApiScope.WRITE_BACKUPS),
                    new Probe("GET", "/audit", null, ApiScope.READ_AUDIT),
                    new Probe("GET", "/settings", null, ApiScope.WRITE_SETTINGS),
                    new Probe("GET", "/tokens", null, ApiScope.ADMIN_TOKENS));
            for (Probe probe : probes) {
                ApiKeyStore.IssuedKey only = issue(store, "root", "only-" + probe.needed.id() + probe.path.hashCode(), probe.needed);
                ApiKeyStore.IssuedKey others = issue(store, "root", "not-" + probe.needed.id() + probe.path.hashCode(),
                        ApiScope.selectableTokenScopes().stream().filter(s -> s != probe.needed).toArray(ApiScope[]::new));
                Reply allowed = http.send(probe.method, probe.path, "Bearer " + only.token(), probe.body, Map.of("Content-Type", "application/json"));
                check(allowed.status != 403 && allowed.status != 401 && allowed.status != 404, "scope " + probe.needed.id() + " opens " + probe.method + " " + probe.path + " (got " + allowed.status + ")");
                Reply denied = http.send(probe.method, probe.path, "Bearer " + others.token(), probe.body, Map.of("Content-Type", "application/json"));
                check(denied.status == 403 && denied.body.contains("forbidden"), "every other scope is refused on " + probe.method + " " + probe.path + " (got " + denied.status + ")");
                store.revoke(only.key().id());
                store.revoke(others.key().id());
            }

            // ---- owner permission intersection
            backend.calls.clear();
            backend.grant("alice", "dash.web.players.kick", "dash.web.players.read", "dash.web.stats.read", "dash.web.plugins.read");
            ApiKeyStore.IssuedKey alice = issue(store, "alice", "alice-token", ApiScope.WRITE_PLAYERS, ApiScope.READ_STATUS, ApiScope.READ_PLAYERS);
            Reply kick = http.post("/players/Steve/kick", alice.token(), "{\"reason\":\"afk too long\"}");
            check(kick.status == 200 && backend.calls.contains("kick:Steve:afk too long:alice"), "owner has the right: kick works (" + kick.status + " " + kick.body + ")");
            Reply ban = http.post("/players/Steve/ban", alice.token(), "{\"reason\":\"grief\"}");
            check(ban.status == 403 && ban.body.contains("owner_permission_missing") && backend.calls.stream().noneMatch(c -> c.startsWith("ban:")),
                    "scope alone is not enough: owner lacks players.ban");
            check(http.get("/status", alice.token()).status == 200, "owner's read right works");
            backend.revokeGrant("alice", "dash.web.players.kick");
            Reply kick2 = http.post("/players/Steve/kick", alice.token(), "{\"reason\":\"again\"}");
            check(kick2.status == 403 && kick2.body.contains("owner_permission_missing"), "a demoted owner loses the power at once");
            check(backend.calls.stream().filter(c -> c.startsWith("kick:")).count() == 1, "the second kick never ran");
            backend.grant("alice", "dash.web.players.kick");
            check(http.post("/players/Steve/kick", alice.token(), "{\"reason\":\"back\"}").status == 200, "rights restored: works again");
            backend.revokeGrant("alice", "dash.web.stats.read");
            check(http.get("/status", alice.token()).status == 403, "legacy-style read endpoint also checks the owner's rights");
            backend.deleteUser("alice");
            Reply ghost = http.get("/players", alice.token());
            check(ghost.status == 401, "a deleted owner: the token is dead (" + ghost.status + ")");
            check(store.find(alice.key().id()).get().revoked(), "and it is revoked in the store");
            check(store.authenticate("Bearer " + alice.token()).isEmpty(), "authentication fails afterwards");

            // ---- write validation
            backend.calls.clear();
            String t = all.token();
            check(http.post("/players/Steve/kick", t, "{}").status == 400, "reason is required");
            check(http.post("/players/Steve/kick", t, "{\"reason\":\"\"}").status == 400, "empty reason refused");
            check(http.post("/players/Steve/kick", t, "{\"reason\":\"a\\u0007b\"}").status == 400, "control characters in the reason refused");
            check(http.post("/players/Steve/kick", t, "{\"reason\":\"" + "x".repeat(201) + "\"}").status == 400, "reason length limit");
            check(http.post("/players/bad%20name!/kick", t, "{\"reason\":\"x\"}").status == 400, "invalid player name");
            check(http.post("/players/Steve/kick", t, "not json").status == 400, "malformed JSON");
            check(http.post("/players/Steve/kick", t, "{\"reason\":{\"a\":1}}").status == 400, "nested JSON refused");
            check(http.post("/players/Steve/kick", t, "{\"reason\":\"a\",\"reason\":\"b\"}").status == 400, "duplicate keys refused");
            check(http.send("POST", "/players/Steve/kick", "Bearer " + t, "{\"reason\":\"x\"}", Map.of("Content-Type", "text/plain")).status == 415, "wrong content type: 415");
            check(http.post("/players/Steve/kick", t, "{\"reason\":\"" + "x".repeat(20000) + "\"}").status == 413, "oversized body: 413");
            check(http.post("/players/Steve/explode", t, "{\"reason\":\"x\"}").status == 404, "unknown verb: 404");
            check(http.post("/nope", t, "{}").status == 404, "unknown endpoint: 404");
            Reply wrongMethod = http.get("/players/Steve/kick", t);
            check(wrongMethod.status == 404 || wrongMethod.status == 405, "GET on a write endpoint is not served");
            Reply put = http.send("PUT", "/console/command", "Bearer " + t, "{}", null);
            check(put.status == 405 && put.header("Allow") != null, "other methods: 405 with Allow");
            Reply getCmd = http.get("/console/command", t);
            check(getCmd.status == 405 && "POST".equals(getCmd.header("Allow")), "GET on the command endpoint: 405 Allow POST");
            check(backend.calls.isEmpty(), "nothing ran for any invalid request: " + backend.calls);
            check(http.post("/whitelist/add", t, "{\"player\":\"x y\",\"reason\":\"r\"}").status == 400, "whitelist validates the name");
            check(http.post("/autopilot/approve", t, "{\"journal_id\":\"../x\"}").status == 400 || http.post("/autopilot/approve", t, "{\"journal_id\":\"../x\"}").status == 503,
                    "journal id validated (or autopilot absent)");

            // ---- write actions
            Reply banOk = http.post("/players/Steve/ban", t, "{\"reason\":\"griefing the spawn\"}");
            check(banOk.status == 200 && backend.calls.contains("ban:Steve:griefing the spawn:root"), "ban works");
            check(http.post("/players/Steve/unban", t, "{\"reason\":\"appeal accepted\"}").status == 200 && backend.calls.contains("unban:Steve:root"), "unban works");
            check(http.post("/whitelist/add", t, "{\"player\":\"Newbie\",\"reason\":\"friend\"}").status == 200 && backend.calls.contains("wl:add:Newbie"), "whitelist add");
            check(http.post("/whitelist/remove", t, "{\"player\":\"Newbie\",\"reason\":\"left\"}").status == 200 && backend.calls.contains("wl:remove:Newbie"), "whitelist remove");
            Reply wl = http.get("/whitelist", t);
            check(wl.status == 200 && wl.body.contains("\"enabled\":true") && wl.body.contains("Steve"), "whitelist read");
            check(http.post("/players/Ghost/kick", t, "{\"reason\":\"x\"}").status == 409, "an action that did not happen is reported (409)");

            // ---- guardrails
            backend.calls.clear();
            backend.guard = action -> action.equals("kick") ? new FeatureHost.Guard(false, "Blocked by guardrail: an operator reason is required.", true) : FeatureHost.Guard.allow();
            check(http.post("/players/Steve/kick", t, "{\"reason\":\"x\"}").status == 428, "guardrail asking for a reason: 428");
            backend.guard = action -> action.equals("ban") ? FeatureHost.Guard.deny("Dual control required. Approval request abcd1234 is awaiting another operator.") : FeatureHost.Guard.allow();
            Reply dual = http.post("/players/Steve/ban", t, "{\"reason\":\"x\"}");
            check(dual.status == 409 && dual.body.contains("approval_required") && dual.body.contains("abcd1234"), "dual control: approval_required");
            backend.guard = action -> FeatureHost.Guard.deny("Blocked by guardrail: 9 players are online; maximum is 5.");
            Reply blocked = http.post("/console/command", t, "{\"command\":\"say hello\"}");
            check(blocked.status == 403 && blocked.body.contains("guardrail_denied"), "guardrail denial: 403");
            check(backend.calls.isEmpty(), "no guarded action ran: " + backend.calls);
            backend.guard = action -> {
                throw new IllegalStateException("db down");
            };
            check(http.post("/players/Steve/kick", t, "{\"reason\":\"x\"}").status == 503 && backend.calls.isEmpty(), "guardrails failing = closed");
            backend.guard = action -> FeatureHost.Guard.allow();
            check(backend.guardActions.containsAll(List.of("kick", "ban", "command")), "guardrails were asked under the panel's action names: " + backend.guardActions);

            // ---- console
            backend.calls.clear();
            Reply cmd = http.post("/console/command", t, "{\"command\":\"/say hello world\"}");
            check(cmd.status == 202 && backend.calls.contains("console:say hello world:root") && cmd.body.contains("consoleSeq"), "command queued with the slash stripped");
            for (String denied : List.of("stop", "execute as @a run stop", "op Steve", "ban-ip 1.2.3.4", "whitelist off", "reload", "minecraft:restart")) {
                Reply d = http.post("/console/command", t, "{\"command\":\"" + denied + "\"}");
                check(d.status == 403 && d.body.contains("command_denied"), "deny list over HTTP: " + denied + " (" + d.status + ")");
            }
            check(backend.calls.size() == 1, "denied commands never reached the console: " + backend.calls);
            check(http.post("/console/command", t, "{\"command\":\"\"}").status == 400 && http.post("/console/command", t, "{}").status == 400, "empty command refused");
            backend.grant("bob", "dash.web.console.command", "dash.web.console.read");
            ApiKeyStore.IssuedKey bob = issue(store, "bob", "bob-console", ApiScope.WRITE_CONSOLE);
            check(http.post("/console/command", bob.token(), "{\"command\":\"say hi\"}").status == 202, "owner with console.command can send plain commands");
            Reply needsBan = http.post("/console/command", bob.token(), "{\"command\":\"ban Steve griefing\"}");
            check(needsBan.status == 403 && needsBan.body.contains("owner_permission_missing"), "extra permission of the console policy applies to the owner");
            ApiKeyStore.IssuedKey bobRead = issue(store, "bob", "bob-read", ApiScope.READ_CONSOLE);
            Reply tail = http.get("/console?lines=100", bobRead.token());
            check(tail.status == 200 && tail.body.contains("lastSeq") && tail.body.contains("Server started"), "console tail");
            check(!tail.body.contains("hunter2") && !tail.body.contains("203.0.113.9") && !tail.body.contains("abcSECRET"), "console output is redacted: " + tail.body);
            check(!tail.body.contains("changeme"), "password commands are masked");
            check(http.get("/console?after=999999", bobRead.token()).body.contains("\"count\":0"), "after cursor");
            check(http.get("/console?lines=1", bobRead.token()).body.contains("\"count\":1"), "lines limit");

            // ---- expiry / revoke / address list / rate limit
            ApiKeyStore.IssuedKey doomed = issue(store, "root", "doomed", ApiScope.READ_STATUS);
            check(http.get("/status", doomed.token()).status == 200, "token works before revoke");
            store.revoke(doomed.key().id());
            check(http.get("/status", doomed.token()).status == 401, "revoked token: 401 at once");
            ApiKeyStore.IssuedKey rot = issue(store, "root", "rotating", ApiScope.READ_STATUS);
            ApiKeyStore.IssuedKey rotated = store.rotate(rot.key().id()).orElseThrow();
            check(http.get("/status", rot.token()).status == 401 && http.get("/status", rotated.token()).status == 200, "rotation over HTTP");
            ApiKeyStore.IssuedKey fenced = store.issueToken(new ApiKeyStore.TokenRequest("root", "fenced", Set.of(ApiScope.READ_STATUS), 5,
                    List.of("10.0.0.0/8"), 0));
            Reply fencedReply = http.get("/status", fenced.token());
            check(fencedReply.status == 403 && fencedReply.body.contains("address"), "source address outside the list: 403");
            ApiKeyStore.IssuedKey fencedOk = store.issueToken(new ApiKeyStore.TokenRequest("root", "fenced-ok", Set.of(ApiScope.READ_STATUS), 5,
                    List.of("127.0.0.0/8"), 0));
            check(http.get("/status", fencedOk.token()).status == 200, "source address inside the list: works");
            check(store.find(fencedOk.key().id()).get().lastUsedIp().equals("127.0.0.1") && store.find(fencedOk.key().id()).get().lastUsedAtEpochMillis() > 0,
                    "last used time and address recorded");

            ApiKeyStore.IssuedKey slow = store.issueToken(new ApiKeyStore.TokenRequest("root", "slow", Set.of(ApiScope.READ_STATUS), 5, List.of(), 3));
            ApiKeyStore.IssuedKey fast = issue(store, "root", "fast", ApiScope.READ_STATUS);
            int tooMany = 0;
            Reply last = null;
            for (int i = 0; i < 6; i++) {
                last = http.get("/status", slow.token());
                if (last.status == 429) {
                    tooMany++;
                }
            }
            check(tooMany == 3 && last.header("Retry-After") != null, "per-token rate limit: 3 per minute then 429 with Retry-After (" + tooMany + ")");
            check(http.get("/status", fast.token()).status == 200, "another token is not affected");

            // ---- backups
            backend.calls.clear();
            Reply backups = http.get("/backups", t);
            check(backups.status == 200 && backups.body.contains("backup_test.zip"), "backup list");
            Reply create = http.post("/backups", t, "{}");
            check(create.status == 202 && backend.calls.contains("backup:create"), "backup create (async)");
            Reply link = http.post("/backups/backup_test.zip/download-link", t, "{}");
            check(link.status == 200 && link.body.contains("/api/v1/backups/download/") && link.body.contains("\"singleUse\":true"), "download link");
            String url = link.body.replaceAll(".*\"url\":\"([^\"]+)\".*", "$1");
            Reply download = http.getAbsolute(url.substring(ReadApiHandler.BASE_PATH.length()), null);
            check(download.status == 200 && download.body.equals("ZIPDATA") && download.header("Content-Disposition").contains("backup_test.zip"),
                    "the link downloads the archive without a bearer token: " + download.status);
            check(http.getAbsolute(url.substring(ReadApiHandler.BASE_PATH.length()), null).status == 404, "a link works once");
            check(http.post("/backups/missing.zip/download-link", t, "{}").status == 404, "unknown backup");
            check(http.post("/backups/..%2f..%2fsecret/download-link", t, "{}").status == 400 || http.post("/backups/..%2f..%2fsecret/download-link", t, "{}").status == 404,
                    "path tricks refused");
            check(http.getAbsolute("/backups/download/nonsense", null).status == 404, "unknown ticket");
            ApiKeyStore.IssuedKey linkOwner = issue(store, "root", "linker", ApiScope.WRITE_BACKUPS);
            Reply link2 = http.post("/backups/backup_test.zip/download-link", linkOwner.token(), "{}");
            String url2 = link2.body.replaceAll(".*\"url\":\"([^\"]+)\".*", "$1");
            store.revoke(linkOwner.key().id());
            check(http.getAbsolute(url2.substring(ReadApiHandler.BASE_PATH.length()), null).status == 403, "a link dies with its token");

            // ---- audit
            Reply auditReply = http.get("/audit?limit=2&offset=1", t);
            check(auditReply.status == 200 && auditReply.body.contains("\"total\":5") && auditReply.body.contains("\"nextOffset\":3")
                    && auditReply.body.contains("\"limit\":2"), "audit read with pagination: " + auditReply.body);
            check(!auditReply.body.contains("198.51.100.4") && !auditReply.body.contains("topsecretvalue"), "audit details are redacted");
            check(http.get("/audit?limit=abc&offset=-4", t).status == 200, "bad numbers fall back instead of failing");

            // ---- settings
            Reply settings1 = http.get("/settings", t);
            check(settings1.status == 200 && settings1.body.contains("\"motd\"") && settings1.body.contains("\"writable\":[\"motd\"]"), "settings list");
            check(http.post("/settings", t, "{\"key\":\"motd\",\"value\":\"Welcome\"}").status == 200 && backend.calls.contains("setting:motd:Welcome"), "safe setting changed");
            check(http.post("/settings", t, "{\"key\":\"online-mode\",\"value\":\"false\"}").status == 400, "other keys are refused");
            check(http.post("/settings", t, "{\"key\":\"motd\",\"value\":\"" + "x".repeat(121) + "\"}").status == 400, "value length limit");

            // ---- token administration
            Reply tokenList = http.get("/tokens", t);
            check(tokenList.status == 200 && tokenList.body.contains("\"owner\":\"root\"") && tokenList.body.contains("status-only"), "admin lists tokens");
            check(!tokenList.body.contains(BridgeSecurity.sha256Hex(statusOnly.token())) && !tokenList.body.contains("secretHash") && !tokenList.body.contains(statusOnly.token()),
                    "token list has neither secrets nor hashes");
            ApiKeyStore.IssuedKey victim = issue(store, "bob", "victim", ApiScope.READ_STATUS);
            check(http.post("/tokens/" + victim.key().id() + "/revoke", t, "{}").status == 200 && store.find(victim.key().id()).get().revoked(), "admin revokes a token");
            backend.grant("bob", "dash.web.stats.read");
            ApiKeyStore.IssuedKey weakAdmin = issue(store, "bob", "not-really-admin", ApiScope.ADMIN_TOKENS);
            Reply weak = http.get("/tokens", weakAdmin.token());
            check(weak.status == 403, "admin:tokens held by a non-main-admin owner is useless (" + weak.status + ")");
            check(http.post("/tokens/x/revoke", t, "{}").status == 400, "token id validated");
            check(http.post("/tokens/AAAAAAAAAAAA/revoke", t, "{}").status == 404, "unknown token id");

            // ---- intelligence / autopilot without an engine
            check(http.get("/intelligence/diagnosis", t).status == 503 && http.get("/autopilot", t).status == 503, "no autopilot engine: 503");
            check(http.post("/autopilot/run-now", t, "{}").status == 503, "autopilot write without engine: 503");
            check(http.get("/guardian/lookup?player=Steve&hours=5&limit=3", t).body.contains("\"player\":\"Steve\""), "guardian lookup");
            check(http.get("/guardian/lookup", t).status == 400 && http.get("/guardian/lookup?player=a%20b", t).status == 400, "guardian lookup validates the player");

            // ---- audit trail and secrets
            List<String> audits = backend.audits;
            check(audits.stream().anyMatch(a -> a.startsWith("API_WRITE|") && a.contains("\"all\"") && a.contains("method=POST") && a.contains("/players/Steve/ban")
                    && a.contains("status=200")), "writes are audited with the token name");
            check(audits.stream().anyMatch(a -> a.startsWith("API_DENIED|") && a.contains("not-") && a.contains("status=403")), "denials are audited");
            check(audits.stream().anyMatch(a -> a.startsWith("API_RATE_LIMITED|") && a.contains("\"slow\"")), "throttling is audited");
            check(audits.stream().anyMatch(a -> a.startsWith("API_READ|") && a.contains("calls=")), "reads are audited in summary");
            check(audits.stream().anyMatch(a -> a.startsWith("API_WRITE|") && a.contains("denied") == false && a.contains("command=say hello world")), "command audited (masked)");
            check(audits.stream().anyMatch(a -> a.contains("reason=griefing the spawn")), "reason audited");
            check(audits.stream().anyMatch(a -> a.endsWith("|bob") || a.endsWith("|root")), "audit actor is the owner");
            List<String> every = new ArrayList<>(audits);
            every.addAll(ALL_RESPONSES);
            String blob = String.join("\n", every);
            for (ApiKeyStore.IssuedKey issued : List.of(all, statusOnly, bob, bobRead, rotated, fast, slow, fencedOk)) {
                check(!blob.contains(issued.token()), "a token never appears in an audit line or response: " + issued.key().label());
                check(!blob.contains(issued.key().secretHashHex()), "a hash never appears in an audit line or response: " + issued.key().label());
            }
            check(!Files.readString(keyFile).contains(all.token()) && !Files.readString(keyFile).contains(bob.token()), "no plaintext in the store file");
            check(audits.stream().noneMatch(a -> a.contains("hunter2") || a.contains("changeme")), "no secrets in the audit");
        } finally {
            if (server != null) {
                server.stop(0);
                ((java.util.concurrent.ExecutorService) server.getExecutor()).shutdownNow();
            }
            deleteRecursively(dir);
        }
    }

    static ApiKeyStore.IssuedKey issue(ApiKeyStore store, String owner, String name, ApiScope... scopes) throws Exception {
        return store.issueToken(new ApiKeyStore.TokenRequest(owner, name, new LinkedHashSet<>(List.of(scopes)), 30, List.of(), 0));
    }

    // ------------------------------------------------------------------ helpers

    private record Reply(int status, String body, java.net.http.HttpHeaders headers) {
        String header(String name) {
            return headers.firstValue(name).orElse(null);
        }
    }

    private static final class Http {
        private final String base;
        private final HttpClient client = HttpClient.newBuilder().followRedirects(HttpClient.Redirect.NEVER).build();

        Http(String base) {
            this.base = base;
        }

        Reply get(String path, String token) throws Exception {
            return send("GET", path, token == null ? null : "Bearer " + token, null, null);
        }

        Reply getAbsolute(String pathBelowBase, String token) throws Exception {
            return get(pathBelowBase, token);
        }

        Reply post(String path, String token, String body) throws Exception {
            return send("POST", path, "Bearer " + token, body, Map.of("Content-Type", "application/json"));
        }

        Reply send(String method, String path, String authorization, String body, Map<String, String> headers) throws Exception {
            HttpRequest.Builder request = HttpRequest.newBuilder(URI.create(base + path)).timeout(java.time.Duration.ofSeconds(10));
            if (authorization != null) {
                request.header("Authorization", authorization);
            }
            if (headers != null) {
                headers.forEach(request::header);
            }
            request.method(method, body == null ? HttpRequest.BodyPublishers.noBody() : HttpRequest.BodyPublishers.ofString(body));
            HttpResponse<String> response = client.send(request.build(), HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
            ALL_RESPONSES.add(response.body());
            return new Reply(response.statusCode(), response.body(), response.headers());
        }
    }

    private static void check(boolean condition, String message) {
        if (!condition) {
            throw new IllegalStateException("ApiTokensTest: " + message);
        }
    }

    private static void deleteRecursively(Path root) throws Exception {
        if (!Files.exists(root)) {
            return;
        }
        try (var walk = Files.walk(root)) {
            walk.sorted(java.util.Comparator.reverseOrder()).forEach(path -> path.toFile().delete());
        }
    }

    /** Fake platform: users, permissions, a console buffer, recorded actions. */
    static class FakeBackend implements TokenApiBackend {
        final Set<String> users = ConcurrentHashMap.newKeySet();
        final Map<String, Set<String>> grants = new ConcurrentHashMap<>();
        final List<String> calls = new CopyOnWriteArrayList<>();
        final List<String> audits = new CopyOnWriteArrayList<>();
        final List<String> guardActions = new CopyOnWriteArrayList<>();
        final Path backupDir;
        volatile Function<String, FeatureHost.Guard> guard = action -> FeatureHost.Guard.allow();

        FakeBackend(Path dir) throws Exception {
            users.add("root");
            users.add("alice");
            users.add("bob");
            backupDir = dir;
            Files.writeString(dir.resolve("backup_test.zip"), "ZIPDATA");
        }

        void grant(String user, String... permissions) {
            grants.computeIfAbsent(user, k -> ConcurrentHashMap.newKeySet()).addAll(List.of(permissions));
        }

        void revokeGrant(String user, String permission) {
            grants.getOrDefault(user, Set.of()).remove(permission);
        }

        void deleteUser(String user) {
            users.remove(user);
        }

        @Override
        public boolean userExists(String user) {
            return users.contains(user);
        }

        @Override
        public boolean isMainAdmin(String user) {
            return "root".equals(user) && users.contains(user);
        }

        @Override
        public boolean hasPermission(String user, String permission) {
            return users.contains(user) && ("root".equals(user) || grants.getOrDefault(user, Set.of()).contains(permission));
        }

        @Override
        public FeatureHost.Guard checkGuardrails(String action, String user, String reason, Map<String, String> params) {
            guardActions.add(action);
            return guard.apply(action);
        }

        @Override
        public void audit(String action, String detail, String actor, String clientIp) {
            audits.add(action + "|" + detail + "|" + actor);
        }

        @Override
        public long consoleHeadSeq() {
            return 4L;
        }

        @Override
        public List<ConsoleLine> consoleTail(long afterSeq, int max) {
            List<ConsoleLine> all = List.of(
                    new ConsoleLine(1, 1000, "INFO", "Server started"),
                    new ConsoleLine(2, 2000, "INFO", "login attempt password=hunter2 from 203.0.113.9"),
                    new ConsoleLine(3, 3000, "INFO", "header Authorization: Bearer abcSECRET1234567890"),
                    new ConsoleLine(4, 4000, "CMD", "> login changeme"));
            List<ConsoleLine> out = new ArrayList<>();
            for (ConsoleLine line : all) {
                if (line.seq() > afterSeq) {
                    out.add(line);
                }
            }
            return out.subList(Math.max(0, out.size() - max), out.size());
        }

        @Override
        public Outcome dispatchConsole(String command, String actor) {
            calls.add("console:" + command + ":" + actor);
            return Outcome.ok("sent");
        }

        @Override
        public Outcome kick(String player, String reason, String actor) {
            if (player.equals("Ghost")) {
                return Outcome.failed("Player is not online.");
            }
            calls.add("kick:" + player + ":" + reason + ":" + actor);
            return Outcome.ok("Player kicked.");
        }

        @Override
        public Outcome ban(String player, String reason, String actor) {
            calls.add("ban:" + player + ":" + reason + ":" + actor);
            return Outcome.ok("Player banned.");
        }

        @Override
        public Outcome unban(String player, String actor) {
            calls.add("unban:" + player + ":" + actor);
            return Outcome.ok("Player unbanned.");
        }

        @Override
        public Outcome whitelist(String player, boolean add, String actor) {
            calls.add("wl:" + (add ? "add" : "remove") + ":" + player);
            return Outcome.ok("done");
        }

        @Override
        public List<String> whitelistedNames() {
            return List.of("Steve", "alex");
        }

        @Override
        public boolean whitelistEnabled() {
            return true;
        }

        @Override
        public String guardianLookupJson(String player, int hours, int limit) {
            return "{\"available\":true,\"player\":\"" + player + "\",\"hours\":" + hours + ",\"count\":0,\"blockActions\":[]}";
        }

        @Override
        public Optional<AutopilotEngine> autopilot() {
            return Optional.empty();
        }

        @Override
        public String autopilotRunNow(String actor) {
            return "n/a";
        }

        @Override
        public Collection<String> redactionList() {
            return List.of();
        }

        @Override
        public List<BackupRow> backups() {
            return List.of(new BackupRow("backup_test.zip", 5000L, 7L));
        }

        @Override
        public Outcome createBackup(String actor) {
            calls.add("backup:create");
            return Outcome.ok("Backup started.");
        }

        @Override
        public Optional<Path> backupFile(String name) {
            return "backup_test.zip".equals(name) ? Optional.of(backupDir.resolve(name)) : Optional.empty();
        }

        @Override
        public List<AuditRow> auditRows(int limit, int offset, String query) {
            List<AuditRow> all = List.of(
                    new AuditRow(5, 5000, "root", "LOGIN", "login from 198.51.100.4"),
                    new AuditRow(4, 4000, "root", "COMMAND", "cmd=say hi"),
                    new AuditRow(3, 3000, "bob", "SETTING", "api_key=topsecretvalue changed"),
                    new AuditRow(2, 2000, "root", "KICK", "Steve"),
                    new AuditRow(1, 1000, "root", "BAN", "Alex"));
            return all.subList(Math.min(offset, all.size()), Math.min(all.size(), offset + limit));
        }

        @Override
        public int auditCount(String query) {
            return 5;
        }

        @Override
        public Map<String, String> safeSettings() {
            return Map.of("motd", "A Minecraft Server");
        }

        @Override
        public Outcome setSafeSetting(String key, String value, String actor) {
            calls.add("setting:" + key + ":" + value);
            return Outcome.ok("changed");
        }
    }

    /** A fixed data source, so assertions are about the API, not the server. */
    static final class StubApi implements DashReadApi {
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
            return List.of(new PlayerSnapshot(UUID.fromString("11111111-2222-3333-4444-555555555555"),
                    "Tester", true, "world", "SURVIVAL", 5, 20.0, 20.0, false, 1L, 2L, 3L));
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
