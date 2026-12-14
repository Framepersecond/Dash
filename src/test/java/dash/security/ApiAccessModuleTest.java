package dash.security;

import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import dash.api.ApiAccessModule;
import dash.api.ApiKey;
import dash.api.ApiKeyStore;
import dash.api.ApiScope;
import dash.feature.FeatureHost;
import dash.feature.FeatureHttp;
import dash.feature.FeatureModule;
import dash.feature.FeatureRegistry;
import dash.web.HtmlTemplate;

import java.io.IOException;
import java.net.InetSocketAddress;
import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.Executors;
import java.util.function.Supplier;

/**
 * The "API access" module: registered in the production registry, create / rotate / revoke through the real gate
 * ({@code FeatureHttp}: session, CSRF, permission), the one-time display of the secret, who sees which tokens, and the
 * creation rules as the user meets them.
 */
final class ApiAccessModuleTest {

    private ApiAccessModuleTest() {
    }

    static void run() throws Exception {
        FeatureRegistry production = FeatureRegistry.production(name -> false);
        check(production.problems().isEmpty() && production.entries().stream().anyMatch(e -> e.id().equals("api-access")),
                "the production registry contains API access and is valid: " + production.problems());
        Path dir = Files.createTempDirectory("dash-api-access");
        Host host = new Host(dir);
        ApiAccessModule module = new ApiAccessModule();
        FeatureRegistry registry = new FeatureRegistry(List.of((Supplier<FeatureModule>) () -> module), name -> false);
        HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        FeatureHttp gate = new FeatureHttp(registry, host, new Services(host));
        server.createContext("/", t -> new Services(host).send(t, 200, "core"));
        server.createContext("/action", t -> {
            Map<String, String> params = new java.util.LinkedHashMap<>();
            for (String pair : new String(t.getRequestBody().readAllBytes(), StandardCharsets.UTF_8).split("&")) {
                int eq = pair.indexOf('=');
                if (!pair.isEmpty()) {
                    params.putIfAbsent(java.net.URLDecoder.decode(eq < 0 ? pair : pair.substring(0, eq), StandardCharsets.UTF_8),
                            eq < 0 ? "" : java.net.URLDecoder.decode(pair.substring(eq + 1), StandardCharsets.UTF_8));
                }
            }
            if (!gate.handleAction(t, params, "/plugin-settings")) {
                new Services(host).send(t, 400, "Unknown or unauthorized action.");
            }
        });
        gate.mount(server);
        server.setExecutor(Executors.newFixedThreadPool(3));
        server.start();
        registry.start(host);
        try {
            String base = "http://127.0.0.1:" + server.getAddress().getPort();
            ApiKeyStore store = ApiKeyStore.forFile(dir.resolve("api-keys.txt"));
            check(registry.entries().get(0).state() == FeatureRegistry.State.ACTIVE, "the module is active");

            // ---- create: gate rules
            String form = "name=Monitor&scope=read:status&scope=read:console&expiry=30";
            Reply anon = post(base, "/api-access/create", null, form, true);
            check(anon.status == 403 && ApiKeyStore.forFile(dir.resolve("api-keys.txt")).list().isEmpty(), "no session: refused, nothing created");
            Reply csrf = post(base, "/api-access/create", "alice", form, false);
            check(csrf.status == 403 && store.listFor("alice").isEmpty(), "no same-origin proof: refused, nothing created");
            Reply forbidden = post(base, "/api-access/create", "outsider", form, true);
            check(forbidden.status == 403 && store.listFor("outsider").isEmpty(), "no api.tokens.read right: refused");

            // ---- the page (reachable without the plugin settings right)
            Reply pageAnon = get(base, "/api-access", null);
            check(pageAnon.body.contains("LOGIN"), "the page needs a session");
            Reply pageOut = get(base, "/api-access", "outsider");
            check(pageOut.status == 403, "the page needs api.tokens.read");
            Reply pageAlice = get(base, "/api-access", "alice");
            check(pageAlice.status == 200 && pageAlice.body.contains("Create a token") && "no-store".equals(pageAlice.header("Cache-Control")),
                    "the page shows the section with no-store");
            check(module.navItems().get(0).path().equals("/api-access") && module.navItems().get(0).permission().equals("dash.web.api.tokens.read"),
                    "navigation entry");

            // ---- create: the one-time display
            Reply created = post(base, "/api-access/create", "alice", form, true);
            check(created.status == 200 && created.body.contains("dash_pat_") && created.body.contains("shown only once"), "token shown once");
            String token = created.body.replaceAll("(?s).*(dash_pat_[A-Za-z0-9_-]{43}).*", "$1");
            check(token.length() == 52 && store.authenticate("Bearer " + token).isPresent(), "the shown token is the working one");
            check("no-store".equals(created.header("Cache-Control")), "the page with the secret is not cacheable");
            check(!Files.readString(dir.resolve("api-keys.txt")).contains(token), "never stored in plaintext");
            check(host.audits.stream().anyMatch(a -> a.startsWith("API_TOKEN_CREATED|") && a.contains("\"Monitor\"") && a.contains("read:status")),
                    "creation audited with name and scopes");
            check(host.audits.stream().noneMatch(a -> a.contains(token) || a.contains("dash_pat_")), "the token is never written to the audit log");
            ApiKey key = store.listFor("alice").get(0);
            check(key.owner().equals("alice") && key.scopes().equals(Set.of(ApiScope.READ_STATUS, ApiScope.READ_CONSOLE)), "owner and scopes stored");

            // ---- the section: own tokens, no secret, rules visible
            String aliceView = section(module, "alice");
            check(aliceView.contains("Monitor") && aliceView.contains(M3esc(key.displayPrefix())) && !aliceView.contains(token),
                    "the list shows name and prefix, never the token");
            check(aliceView.contains("Create a token") && aliceView.contains("Rotate") && aliceView.contains("Revoke"), "create form and buttons");
            check(aliceView.contains("name=\"scope\" value=\"read:status\"") && aliceView.contains("value=\"read:files\""), "scope picker lists the selectable scopes");
            check(aliceView.matches("(?s).*value=\"write:console\"[^>]*disabled.*"), "write scopes are disabled for a user without the write right");
            check(aliceView.matches("(?s).*value=\"admin:tokens\"[^>]*disabled.*"), "admin scope disabled");
            check(!aliceView.contains("value=\"never\""), "'never' is not offered to a normal user");
            check(aliceView.contains("Read the live console output"), "plain-language scope descriptions");
            String bobView = section(module, "bob");
            check(!bobView.contains(M3esc(key.displayPrefix())), "another user does not see alice's tokens");
            String rootView = section(module, "root");
            check(rootView.contains(M3esc(key.displayPrefix())) && rootView.contains("value=\"never\"") && !rootView.matches("(?s).*value=\"write:console\"[^>]*disabled.*"),
                    "the main admin sees every token, 'never' and all scopes");
            check(rootView.contains("Owner alice"), "owner is named for foreign tokens");

            // ---- create: the rules as the user meets them
            Reply writeRefused = post(base, "/api-access/create", "alice", "name=W&scope=write:console", true);
            check(writeRefused.status == 400 && writeRefused.body.contains("tokens.write") && store.listFor("alice").size() == 1, "write scope without right: 400 page, nothing created");
            Reply adminRefused = post(base, "/api-access/create", "bob", "name=A&scope=admin:tokens", true);
            check(adminRefused.status == 400 && store.listFor("bob").isEmpty(), "admin scope: refused for a normal user");
            Reply beyond = post(base, "/api-access/create", "alice", "name=B&scope=read:audit", true);
            check(beyond.status == 400 && beyond.body.contains("do not have"), "a right the creator lacks cannot be handed out");
            Reply never = post(base, "/api-access/create", "alice", "name=N&scope=read:status&expiry=never", true);
            check(never.status == 400 && store.listFor("alice").size() == 1, "never-expiring refused for a normal user");
            Reply xss = post(base, "/api-access/create", "alice", "name=%3Cscript%3E&scope=read:status", true);
            check(xss.status == 400 && !xss.body.contains("<script>"), "bad names refused and never reflected raw");
            Reply writer = post(base, "/api-access/create", "writer", "name=Mod&scope=write:players&scope=read:players&expiry=365&sources=203.0.113.0/24&rate=60", true);
            check(writer.status == 200, "a user with tokens.write and all implied rights may create a write token (" + writer.status + ")");
            ApiKey writerKey = store.listFor("writer").get(0);
            check(writerKey.rateLimitPerMinute() == 60 && writerKey.allowedSources().equals(List.of("203.0.113.0/24")), "rate and addresses applied");
            Reply rootNever = post(base, "/api-access/create", "root", "name=Forever&scope=admin:tokens&scope=write:console&expiry=never", true);
            check(rootNever.status == 200 && store.listFor("root").get(0).expiresAtEpochMillis() == 0L, "main admin: admin scope and never");

            // ---- rotate
            Reply rotateForeign = post(base, "/api-access/rotate", "bob", "id=" + key.id(), true);
            check(rotateForeign.status == 400 && store.authenticate("Bearer " + token).isPresent(), "only the owner can rotate");
            Reply rotateAdmin = post(base, "/api-access/rotate", "root", "id=" + key.id(), true);
            check(rotateAdmin.status == 400 && store.authenticate("Bearer " + token).isPresent(), "not even the main admin gets a foreign token's new secret");
            Reply rotated = post(base, "/api-access/rotate", "alice", "id=" + key.id(), true);
            String newToken = rotated.body.replaceAll("(?s).*(dash_pat_[A-Za-z0-9_-]{43}).*", "$1");
            check(rotated.status == 200 && !newToken.equals(token) && store.authenticate("Bearer " + newToken).isPresent()
                    && store.authenticate("Bearer " + token).isEmpty(), "rotation: new secret shown once, old one dead");
            check(host.audits.stream().anyMatch(a -> a.startsWith("API_TOKEN_ROTATED|")), "rotation audited");
            host.grants.put("alice", Set.of("dash.web.api.tokens.read"));
            ApiKeyStore.IssuedKey weak = store.issueToken(new ApiKeyStore.TokenRequest("alice", "Beyond", Set.of(ApiScope.READ_AUDIT), 30, List.of(), 0));
            Reply rotateWeak = post(base, "/api-access/rotate", "alice", "id=" + weak.key().id(), true);
            check(rotateWeak.status == 400 && store.authenticate("Bearer " + weak.token()).isPresent(), "rotating a token the owner may no longer hold is refused");

            // ---- revoke
            Reply revokeForeign = action(base, "api_token_revoke", "bob", "id=" + key.id());
            check(store.authenticate("Bearer " + newToken).isPresent(), "someone else cannot revoke it (" + revokeForeign.status + ")");
            Reply revoke = action(base, "api_token_revoke", "alice", "id=" + key.id());
            check(store.authenticate("Bearer " + newToken).isEmpty() && store.find(key.id()).get().revoked(), "the owner revokes: dead at once");
            check(host.audits.stream().anyMatch(a -> a.startsWith("API_TOKEN_REVOKED|") && a.contains("Monitor")), "revocation audited");
            ApiKeyStore.IssuedKey foreign = store.issueToken(new ApiKeyStore.TokenRequest("bob", "Bobs", Set.of(ApiScope.READ_STATUS), 30, List.of(), 0));
            action(base, "api_token_revoke", "root", "id=" + foreign.key().id());
            check(store.find(foreign.key().id()).get().revoked(), "the main admin can revoke anyone's token");
            check(action(base, "api_token_revoke", "alice", "id=nonsense").body.length() >= 0, "unknown ids do not break the action");

            // ---- the API switch
            check(!host.configBoolean("api.enabled", false), "the API is off by default");
            check(section(module, "root").contains("The API is off"), "the section says so");
            action(base, "api_access_switch", "alice", "enable=1");
            check(!host.configBoolean("api.enabled", false), "a normal user cannot switch the API on");
            action(base, "api_access_switch", "root", "enable=1");
            check(host.configBoolean("api.enabled", false) && section(module, "root").contains("The API is on"), "the main admin switches it on");
            check(host.audits.stream().anyMatch(a -> a.startsWith("API_SWITCH|")), "switch audited");
            check(!section(module, "alice").contains("Switch the API"), "no switch button for normal users");

            // ---- owner sweep
            host.users.remove("bob");
            ApiKeyStore.IssuedKey orphan = store.issueToken(new ApiKeyStore.TokenRequest("bob", "Orphan", Set.of(ApiScope.READ_STATUS), 30, List.of(), 0));
            check(store.authenticate("Bearer " + orphan.token()).isPresent(), "(before the sweep the token still exists)");
            module.backgroundJobs().get(0).task().run(host);
            check(store.authenticate("Bearer " + orphan.token()).isEmpty() && host.audits.stream().anyMatch(a -> a.contains("reason=owner_deleted")),
                    "the sweep revokes the tokens of a deleted user");

            check(module.translations().contains("API access") && module.translations().stream().anyMatch(t -> t.startsWith("Send console commands")),
                    "translations list the section texts and scope descriptions");
        } finally {
            registry.stop();
            server.stop(0);
            ((java.util.concurrent.ExecutorService) server.getExecutor()).shutdownNow();
            host.close();
        }
    }

    private static String M3esc(String text) {
        return dash.web.M3.esc(text);
    }

    private static String section(ApiAccessModule module, String user) {
        try {
            HtmlTemplate.setUiUser(user);
            return module.settingsSections().get(0).html().get();
        } finally {
            HtmlTemplate.clearUiUser();
        }
    }

    // ------------------------------------------------------------------ http helpers

    record Reply(int status, String body, java.net.http.HttpHeaders headers) {
        String header(String name) {
            return headers.firstValue(name).orElse(null);
        }
    }

    static final HttpClient CLIENT = HttpClient.newBuilder().followRedirects(HttpClient.Redirect.NEVER).build();

    static Reply post(String base, String path, String user, String body, boolean sameOrigin) throws Exception {
        HttpRequest.Builder request = HttpRequest.newBuilder(URI.create(base + path)).timeout(java.time.Duration.ofSeconds(10))
                .header("Content-Type", "application/x-www-form-urlencoded");
        if (user != null) {
            request.header("Cookie", "dash_auth=" + user);
        }
        if (sameOrigin) {
            request.header("Sec-Fetch-Site", "same-origin");
        }
        HttpResponse<String> response = CLIENT.send(request.POST(HttpRequest.BodyPublishers.ofString(body)).build(),
                HttpResponse.BodyHandlers.ofString());
        return new Reply(response.statusCode(), response.body(), response.headers());
    }

    static Reply get(String base, String path, String user) throws Exception {
        HttpRequest.Builder request = HttpRequest.newBuilder(URI.create(base + path)).timeout(java.time.Duration.ofSeconds(10));
        if (user != null) {
            request.header("Cookie", "dash_auth=" + user);
        }
        HttpResponse<String> response = CLIENT.send(request.GET().build(), HttpResponse.BodyHandlers.ofString());
        return new Reply(response.statusCode(), response.body(), response.headers());
    }

    static Reply action(String base, String action, String user, String extra) throws Exception {
        return post(base, "/action", user, "action=" + URLEncoder.encode(action, StandardCharsets.UTF_8) + "&" + extra, true);
    }

    private static void check(boolean condition, String message) {
        if (!condition) {
            throw new IllegalStateException("ApiAccessModuleTest: " + message);
        }
    }

    // ------------------------------------------------------------------ fakes

    static final class Host implements FeatureHost {
        final Path dir;
        final Map<String, Object> config = new ConcurrentHashMap<>();
        final List<String> audits = new CopyOnWriteArrayList<>();
        final Set<String> users = ConcurrentHashMap.newKeySet();
        final Map<String, Set<String>> grants = new ConcurrentHashMap<>();

        Host(Path dir) {
            this.dir = dir;
            users.addAll(List.of("root", "alice", "bob", "outsider", "writer"));
            grants.put("alice", Set.of("dash.web.api.tokens.read", "dash.web.stats.read", "dash.web.plugins.read", "dash.web.console.read"));
            grants.put("bob", Set.of("dash.web.api.tokens.read"));
            grants.put("outsider", Set.of());
            grants.put("writer", Set.of("dash.web.api.tokens.read", "dash.web.api.tokens.write", "dash.web.players.kick",
                    "dash.web.players.ban", "dash.web.whitelist.manage", "dash.web.players.read"));
        }

        void close() {
            try (var walk = Files.walk(dir)) {
                walk.sorted(java.util.Comparator.reverseOrder()).forEach(p -> p.toFile().delete());
            } catch (IOException ignored) {
                // temp folder
            }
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
            return fallback;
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
            return "root".equals(user);
        }

        @Override
        public boolean userExists(String user) {
            return users.contains(user);
        }

        @Override
        public boolean hasPermission(String user, String permission) {
            return users.contains(user) && ("root".equals(user) || grants.getOrDefault(user, Set.of()).contains(permission));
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
            return Guard.allow();
        }

        @Override
        public CommandResult runConsoleCommand(String command, String actor, String reason) {
            return new CommandResult(true, "ok");
        }

        @Override
        public void info(String message) {
        }

        @Override
        public void warn(String message, Throwable error) {
        }
    }

    static final class Services implements FeatureHttp.Services {
        private final Host host;

        Services(Host host) {
            this.host = host;
        }

        @Override
        public String sessionUser(HttpExchange exchange) {
            String cookie = exchange.getRequestHeaders().getFirst("Cookie");
            if (cookie == null || !cookie.startsWith("dash_auth=")) {
                return null;
            }
            String user = cookie.substring("dash_auth=".length());
            return host.users.contains(user) ? user : null;
        }

        @Override
        public boolean sameOriginMutation(HttpExchange exchange) {
            return dash.security.HttpSecurity.isSameOriginMutation(exchange, "");
        }

        @Override
        public String clientIp(HttpExchange exchange) {
            return "127.0.0.1";
        }

        @Override
        public void send(HttpExchange exchange, int status, String body) throws IOException {
            dash.security.HttpSecurity.applyResponseHeaders(exchange, false);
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
            dash.security.HttpSecurity.applyResponseHeaders(exchange, false);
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
            return "<html><body><h1>" + dash.web.M3.esc(title) + "</h1>" + bodyHtml + "</body></html>";
        }

        @Override
        public void loginPage(HttpExchange exchange) throws IOException {
            send(exchange, 200, "LOGIN PAGE");
        }

        @Override
        public boolean guardrailChallenge(HttpExchange exchange, String message, Map<String, String> params) throws IOException {
            return false;
        }
    }
}
