package dash.security;

import com.sun.net.httpserver.HttpServer;
import dash.api.ApiKey;
import dash.api.ApiKeyStore;
import dash.api.ApiScope;
import dash.api.TokenApiV1;
import dash.feature.FeatureHttp;
import dash.feature.FeatureModule;
import dash.feature.FeatureRegistry;
import dash.mcp.JsonSchema;
import dash.mcp.LegacyAiCleanup;
import dash.mcp.McpAccessModule;
import dash.mcp.McpFiles;
import dash.mcp.McpHttpHandler;
import dash.mcp.McpJson;
import dash.mcp.McpPlatform;
import dash.mcp.McpProtocol;
import dash.mcp.McpResult;
import dash.mcp.McpService;
import dash.mcp.McpServices;
import dash.mcp.McpState;
import dash.mcp.McpStandardTools;
import dash.mcp.McpTool;
import dash.web.FeatureUi;
import dash.web.HtmlTemplate;

import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.Executors;
import java.util.function.Supplier;

/**
 * K: the MCP server and the removal of the internal Dash AI. Platform free (no Bukkit): JSON reader, schema validator,
 * file rules, the whole {@code POST /mcp} surface through a real in-process HTTP server with the fake token backend of
 * {@link ApiTokensTest}, the "AI access" page through the real gate, and the AI removal.
 */
public final class McpAccessTest {

    private static final List<String> ALL_RESPONSES = new CopyOnWriteArrayList<>();
    private static final HttpClient CLIENT = HttpClient.newBuilder().followRedirects(HttpClient.Redirect.NEVER).build();

    private McpAccessTest() {
    }

    public static void main(String[] args) throws Exception {
        run();
    }

    public static void run() throws Exception {
        jsonReader();
        redactorStaysFast();
        schemaValidator();
        fileRules();
        catalog();
        protocolAndSecurity();
        pageAndModule();
        aiRemoval();
        System.out.println("McpAccessTest: all checks passed");
    }

    // ------------------------------------------------------------------ JSON

    private static void jsonReader() {
        Map<String, Object> parsed = McpJson.parseObject("{\"a\":1,\"b\":[true,null,\"x\\n\\u00e9\"],\"c\":{\"d\":2.5},\"e\":1.5e2}");
        check(parsed.get("a").equals(1L) && McpJson.asArray(parsed.get("b")).size() == 3 && McpJson.asArray(parsed.get("b")).get(2).equals("x\n\u00e9"),
                "values parse");
        check(McpJson.parseObject(McpJson.write(parsed)).equals(parsed), "write and parse round trip");
        for (String bad : new String[] {"", "{", "{\"a\":1,\"a\":2}", "{\"a\":1} x", "[1,]", "{\"a\":01}", "{'a':1}", "{\"a\":\"\t\"}",
                "{\"a\":99999999999999999999}", "nul", "{\"a\":\"\\x\"}", "{\"a\" 1}", "\"unterminated", "-", "1.", "{\"a\":1e}"}) {
            boolean rejected = false;
            try {
                McpJson.parse(bad);
            } catch (McpJson.ParseException expected) {
                rejected = true;
            }
            check(rejected, "malformed JSON rejected: " + bad);
        }
        StringBuilder deep = new StringBuilder();
        for (int i = 0; i < 60; i++) {
            deep.append('[');
        }
        boolean tooDeep = false;
        try {
            McpJson.parse(deep.toString());
        } catch (McpJson.ParseException expected) {
            tooDeep = true;
        }
        check(tooDeep, "deep nesting rejected");
        check(McpJson.write("a\"b\\c\n\u0001\u2028").equals("\"a\\\"b\\\\c\\n\\u0001\\u2028\""), "strings are escaped");
        check(McpJson.write(Double.NaN).equals("null") && McpJson.write(3L).equals("3"), "numbers");
    }

    /** A huge value (log line, file) must not cost quadratic time in the redactor: that would be a cheap way to stall the server. */
    private static void redactorStaysFast() {
        long started = System.nanoTime();
        for (String adversarial : new String[] {"x".repeat(100_000), "a.".repeat(50_000), "a@".repeat(50_000), "-".repeat(100_000),
                "a-b.".repeat(100_000), "password=".repeat(40_000), "1.".repeat(200_000), "token".repeat(80_000), "A1".repeat(200_000) + "@" + "b.".repeat(100_000)}) {
            String out = dash.ai.AiRedactor.redact(adversarial, 1_000_000);
            check(out != null && !out.isEmpty(), "the redactor answers for an adversarial input");
        }
        long millis = (System.nanoTime() - started) / 1_000_000L;
        check(millis < 8_000L, "the redactor is linear on adversarial input (" + millis + " ms)");
        String capped = dash.ai.AiRedactor.redact("password=hunter2 ".repeat(100_000), 1000);
        check(capped.length() < 1100 && !capped.contains("hunter2"), "the redactor only works on what it returns");
    }

    private static void schemaValidator() {
        Map<String, Object> schema = JsonSchema.object(JsonSchema.props(
                "name", JsonSchema.string("n", 1, 5),
                "count", JsonSchema.integer("c", 1, 10, 3L),
                "mode", JsonSchema.choice("m", "a", "a", "b"),
                "flag", JsonSchema.bool("f", false),
                "id", JsonSchema.pattern(JsonSchema.string("i", 1, 8), "^[a-z]+$")), "name");
        check(JsonSchema.validate(schema, McpJson.obj("name", "abc", "count", 5L, "mode", "b", "flag", true, "id", "xyz")).isEmpty(), "valid input passes");
        check(!JsonSchema.validate(schema, McpJson.obj()).isEmpty(), "missing required");
        check(!JsonSchema.validate(schema, McpJson.obj("name", "abc", "extra", 1L)).isEmpty(), "unknown property rejected");
        check(!JsonSchema.validate(schema, McpJson.obj("name", "abcdef")).isEmpty(), "too long");
        check(!JsonSchema.validate(schema, McpJson.obj("name", "")).isEmpty(), "too short");
        check(!JsonSchema.validate(schema, McpJson.obj("name", 5L)).isEmpty(), "number is not a string");
        check(!JsonSchema.validate(schema, McpJson.obj("name", "a", "count", "5")).isEmpty(), "string is not an integer");
        check(!JsonSchema.validate(schema, McpJson.obj("name", "a", "count", 2.5)).isEmpty(), "fraction is not an integer");
        check(!JsonSchema.validate(schema, McpJson.obj("name", "a", "count", 11L)).isEmpty(), "above maximum");
        check(!JsonSchema.validate(schema, McpJson.obj("name", "a", "count", 0L)).isEmpty(), "below minimum");
        check(!JsonSchema.validate(schema, McpJson.obj("name", "a", "mode", "c")).isEmpty(), "enum");
        check(!JsonSchema.validate(schema, McpJson.obj("name", "a", "flag", "true")).isEmpty(), "string is not a boolean");
        check(!JsonSchema.validate(schema, McpJson.obj("name", "a", "id", "A1")).isEmpty(), "pattern");
        check(!JsonSchema.validate(schema, "not an object").isEmpty(), "root type");
        check(!JsonSchema.validate(schema, McpJson.obj("name", null)).isEmpty(), "null is not a string");
    }

    // ------------------------------------------------------------------ files

    private static void fileRules() throws Exception {
        Path root = Files.createTempDirectory("dash-mcp-files");
        try {
            seedServer(root);
            McpFiles files = new McpFiles(root, root.resolve("plugins/Dash"));
            McpFiles.FileText props = files.read("server.properties", 0, 1000);
            check(props.text().contains("motd=Hello") && !props.truncated() && props.path().equals("server.properties"), "a text file is readable");
            McpFiles.FileText paged = files.read("big.txt", 0, 1000);
            check(paged.truncated() && paged.bytesRead() == 1000 && paged.nextOffset() == 1000, "size limit pages the file");
            McpFiles.FileText second = files.read("big.txt", paged.nextOffset(), McpFiles.MAX_READ * 4);
            check(second.bytesRead() == McpFiles.MAX_READ && second.truncated(), "a read never exceeds the cap: " + second.bytesRead());
            McpFiles.FileText utf = files.read("utf.txt", 0, 5);
            check(!utf.text().contains("\uFFFD"), "a page boundary never splits a character");
            McpFiles.FileText past = files.read("server.properties", 99999, 10);
            check(past.text().isEmpty() && !past.truncated(), "an offset past the end is empty");

            String[] refused = {"../outside.txt", "/etc/passwd", "C:/Windows/win.ini", "logs\\latest.log", "a/../../x", "plugins/Dash/web-users.yml",
                    "plugins/Dash", "plugins/Dash/../Dash/config.yml", "id_rsa.pem", "plugins/Other/db-password.txt", "world/secrets.txt", ".git/config",
                    "binary.bin", "plugins", "missing.txt", "x".repeat(400), "ctl\u0001.txt", "trailing.", "server.properties/../../x"};
            for (String path : refused) {
                boolean denied = false;
                try {
                    files.read(path, 0, 100);
                } catch (McpFiles.Denied expected) {
                    denied = true;
                }
                check(denied, "refused: " + path.replace('\u0001', '?'));
            }
            McpFiles.Listing top = files.list("");
            List<String> names = top.entries().stream().map(McpFiles.Entry::name).toList();
            check(names.contains("server.properties") && names.contains("plugins") && !names.contains("id_rsa.pem") && !names.contains(".git"),
                    "the listing hides protected names: " + names);
            McpFiles.Listing plugins = files.list("plugins");
            check(plugins.entries().stream().noneMatch(e -> e.name().equals("Dash")) && plugins.entries().stream().anyMatch(e -> e.name().equals("Other")),
                    "the panel data folder is not listed");
            boolean notDir = false;
            try {
                files.list("server.properties");
            } catch (McpFiles.Denied expected) {
                notDir = true;
            }
            check(notDir, "listing a file is refused");
            // symbolic link out of the server folder (skipped where links cannot be created)
            Path outside = Files.createTempFile("dash-mcp-outside", ".txt");
            Files.writeString(outside, "outside secret");
            try {
                Files.createSymbolicLink(root.resolve("link.txt"), outside);
                boolean linkDenied = false;
                try {
                    files.read("link.txt", 0, 100);
                } catch (McpFiles.Denied expected) {
                    linkDenied = true;
                }
                check(linkDenied, "a symbolic link out of the server folder is refused");
                check(files.list("").entries().stream().noneMatch(e -> e.name().equals("link.txt")), "and not listed");
            } catch (UnsupportedOperationException | java.io.IOException | SecurityException noLinks) {
                System.out.println("McpAccessTest: symlink check skipped (" + noLinks.getClass().getSimpleName() + ")");
            } finally {
                Files.deleteIfExists(outside);
            }
        } finally {
            deleteRecursively(root);
        }
    }

    private static void seedServer(Path root) throws Exception {
        Files.writeString(root.resolve("server.properties"), "motd=Hello\nrcon.password=hunter2\nserver-ip=203.0.113.9\n");
        Files.createDirectories(root.resolve("logs"));
        Files.writeString(root.resolve("logs/latest.log"), "[12:00:00 INFO]: Done\n");
        Files.createDirectories(root.resolve("plugins/Dash"));
        Files.writeString(root.resolve("plugins/Dash/web-users.yml"), "alex:\n  password-hash: abcdef\n");
        Files.writeString(root.resolve("plugins/Dash/config.yml"), "bridge-secret: topsecret\n");
        Files.createDirectories(root.resolve("plugins/Other"));
        Files.writeString(root.resolve("plugins/Other/config.yml"), "database:\n  password: secret123\n  user: bob\n");
        Files.writeString(root.resolve("plugins/Other/db-password.txt"), "x");
        Files.writeString(root.resolve("id_rsa.pem"), "-----BEGIN PRIVATE KEY-----");
        Files.createDirectories(root.resolve(".git"));
        Files.writeString(root.resolve(".git/config"), "x");
        Files.createDirectories(root.resolve("world"));
        Files.writeString(root.resolve("world/secrets.txt"), "x");
        Files.write(root.resolve("binary.bin"), new byte[] {1, 2, 0, 3, 4, 0, 0, 9});
        Files.writeString(root.resolve("big.txt"), "0123456789".repeat(20_000));
        Files.writeString(root.resolve("utf.txt"), "\u00e9\u00e9\u00e9\u00e9\u00e9\u00e9");
    }

    // ------------------------------------------------------------------ catalog

    private static void catalog() {
        List<McpTool> tools = McpStandardTools.all();
        Set<String> names = new LinkedHashSet<>();
        for (McpTool tool : tools) {
            check(names.add(tool.name()) && tool.name().matches("[a-z][a-z0-9_]{2,40}"), "unique stable name: " + tool.name());
            check(tool.description().length() > 40 && !tool.title().isBlank(), "description for models: " + tool.name());
            check("object".equals(tool.inputSchema().get("type")) && Boolean.FALSE.equals(tool.inputSchema().get("additionalProperties")),
                    "strict object schema: " + tool.name());
            check(!tool.permissions().isEmpty() && tool.scope() != null && !tool.scope().legacy() && tool.scope().selectable(),
                    "scope and permissions: " + tool.name());
            check(tool.readOnly() == (tool.scope().kind() == ApiScope.Kind.READ), "read-only tools have read scopes, write tools write scopes: " + tool.name());
            Map<String, Object> annotations = McpJson.asObject(tool.toDescriptor().get("annotations"));
            check(Boolean.TRUE.equals(annotations.get("readOnlyHint")) == tool.readOnly()
                    && !(Boolean.TRUE.equals(annotations.get("readOnlyHint")) && Boolean.TRUE.equals(annotations.get("destructiveHint"))),
                    "annotations: " + tool.name());
            check(McpJson.parseObject(McpJson.write(tool.toDescriptor())).containsKey("inputSchema"), "descriptor is valid JSON: " + tool.name());
        }
        for (String required : List.of("get_server_status", "get_performance_history", "read_console", "run_console_command", "list_players",
                "get_player_profile", "kick_player", "ban_player", "unban_player", "whitelist_add", "whitelist_remove", "guardian_lookup",
                "get_diagnosis", "autopilot_status", "autopilot_stats", "autopilot_rules_list", "autopilot_approve", "autopilot_reject", "autopilot_undo", "list_backups", "create_backup",
                "list_plugins", "read_file", "list_files", "get_audit_log", "list_tickets", "create_ticket")) {
            check(names.contains(required), "the specified tool exists: " + required);
        }
        for (McpTool tool : tools) {
            if (List.of("kick_player", "ban_player", "unban_player", "whitelist_add", "whitelist_remove").contains(tool.name())) {
                check(((List<?>) tool.inputSchema().get("required")).contains("reason"), "reason is mandatory: " + tool.name());
            }
        }
        check(tool(tools, "run_console_command").destructive() && !tool(tools, "run_console_command").readOnly()
                && tool(tools, "get_server_status").readOnly() && tool(tools, "kick_player").destructive(), "annotation values");
    }

    private static McpTool tool(List<McpTool> tools, String name) {
        return tools.stream().filter(t -> t.name().equals(name)).findFirst().orElseThrow();
    }

    // ------------------------------------------------------------------ rig

    private static final class FakePlatform implements McpPlatform {
        final Path root;
        final List<String> created = new CopyOnWriteArrayList<>();

        FakePlatform(Path root) {
            this.root = root;
        }

        @Override
        public Path serverRoot() {
            return root;
        }

        @Override
        public Path panelDataDir() {
            return root.resolve("plugins/Dash");
        }

        @Override
        public List<TicketRow> tickets(String status, int limit) {
            List<TicketRow> all = List.of(
                    new TicketRow("t1", "ticket", "open", "high", "alice", "Lag at spawn", "Steve", 1000L, "Players report lag"),
                    new TicketRow("t2", "note", "resolved", "normal", "bob", "Done", "", 900L, "ok"));
            List<TicketRow> out = new ArrayList<>();
            for (TicketRow row : all) {
                if ((status == null || status.isEmpty() || status.equals(row.status())) && out.size() < limit) {
                    out.add(row);
                }
            }
            return out;
        }

        @Override
        public dash.api.TokenApiBackend.Outcome createTicket(String title, String body, String priority, String player, String author) {
            created.add(title + "|" + priority + "|" + player + "|" + author);
            return dash.api.TokenApiBackend.Outcome.ok("Ticket created.");
        }
    }

    private static final class Rig implements AutoCloseable {
        final Path dir;
        final ApiTokensTest.FakeBackend backend;
        final ApiKeyStore store;
        final McpState state;
        final McpService service;
        final FakePlatform platform;
        final HttpServer server;
        final String base;
        final String url;

        Rig(List<McpTool> tools, int rate) throws Exception {
            dir = Files.createTempDirectory("dash-mcp-rig");
            seedServer(dir);
            backend = new ApiTokensTest.FakeBackend(dir) {
                @Override
                public List<ConsoleLine> consoleTail(long afterSeq, int max) {
                    List<ConsoleLine> out = new ArrayList<>(super.consoleTail(afterSeq, max));
                    if (afterSeq >= 4L) {
                        out.add(new ConsoleLine(5, 5000, "INFO", "Command output for 203.0.113.9"));
                    }
                    return out;
                }
            };
            backend.users.add("carol");
            backend.users.add("dave");
            for (McpTool tool : McpStandardTools.all()) {
                backend.grant("alice", tool.permissions().toArray(new String[0]));
            }
            store = new ApiKeyStore(dir.resolve("api-keys.txt"));
            platform = new FakePlatform(dir);
            TokenApiV1 tokenApi = new TokenApiV1(backend, store);
            state = new McpState(dir.resolve("mcp"));
            state.setEnabled(true);
            state.setRatePerMinute(rate);
            service = new McpService(new McpServices(tokenApi, backend, ApiTokensTest.StubApi::new, platform), state,
                    tools, McpStandardTools.resources(), "5.0.0-test");
            server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
            server.createContext("/mcp", new McpHttpHandler(service, store, () -> "https://panel.example.com", () -> false));
            server.setExecutor(Executors.newFixedThreadPool(4));
            server.start();
            base = "http://127.0.0.1:" + server.getAddress().getPort();
            url = base + "/mcp";
        }

        String token(String owner, String name, int rate, List<String> sources, ApiScope... scopes) throws Exception {
            return store.issueToken(new ApiKeyStore.TokenRequest(owner, name, new LinkedHashSet<>(List.of(scopes)), 30, sources, rate)).token();
        }

        @Override
        public void close() throws Exception {
            server.stop(0);
            ((java.util.concurrent.ExecutorService) server.getExecutor()).shutdownNow();
            deleteRecursively(dir);
        }
    }

    private record R(int status, String body, java.net.http.HttpHeaders headers) {
        String header(String name) {
            return headers.firstValue(name).orElse(null);
        }

        Map<String, Object> json() {
            return McpJson.parseObject(body);
        }
    }

    private static R send(String url, String method, String token, String body, String... headers) throws Exception {
        HttpRequest.Builder request = HttpRequest.newBuilder(URI.create(url)).timeout(java.time.Duration.ofSeconds(15));
        boolean contentType = false;
        for (int i = 0; i + 1 < headers.length; i += 2) {
            request.header(headers[i], headers[i + 1]);
            contentType |= headers[i].equalsIgnoreCase("Content-Type");
        }
        if (!contentType && body != null) {
            request.header("Content-Type", "application/json");
        }
        if (token != null) {
            request.header("Authorization", "Bearer " + token);
        }
        request.method(method, body == null ? HttpRequest.BodyPublishers.noBody() : HttpRequest.BodyPublishers.ofString(body));
        HttpResponse<String> response = CLIENT.send(request.build(), HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
        ALL_RESPONSES.add(response.body());
        return new R(response.statusCode(), response.body(), response.headers());
    }

    private static R rpc(Rig rig, String token, String method, String paramsJson) throws Exception {
        String body = "{\"jsonrpc\":\"2.0\",\"id\":7,\"method\":\"" + method + "\"" + (paramsJson == null ? "" : ",\"params\":" + paramsJson) + "}";
        return send(rig.url, "POST", token, body);
    }

    private static Map<String, Object> callTool(Rig rig, String token, String name, String argsJson) throws Exception {
        R r = rpc(rig, token, "tools/call", "{\"name\":\"" + name + "\",\"arguments\":" + argsJson + "}");
        check(r.status() == 200, "tools/call HTTP 200 for " + name + " but " + r.status() + " " + r.body());
        return r.json();
    }

    private static Map<String, Object> result(Map<String, Object> response) {
        return McpJson.asObject(response.get("result"));
    }

    private static String text(Map<String, Object> response) {
        Map<String, Object> res = result(response);
        return (String) McpJson.asObject(McpJson.asArray(res.get("content")).get(0)).get("text");
    }

    private static boolean isError(Map<String, Object> response) {
        return result(response) != null && Boolean.TRUE.equals(result(response).get("isError"));
    }

    private static long errorCode(Map<String, Object> response) {
        return ((Number) McpJson.asObject(response.get("error")).get("code")).longValue();
    }

    // ------------------------------------------------------------------ protocol and security

    private static void protocolAndSecurity() throws Exception {
        try (Rig rig = new Rig(McpStandardTools.all(), McpState.MAX_RATE)) {
            String read = rig.token("alice", "Reader", 0, List.of(), ApiScope.READ_STATUS, ApiScope.READ_CONSOLE, ApiScope.READ_PLAYERS);
            String all = rig.token("alice", "Everything", 0, List.of(), ApiScope.selectableTokenScopes().toArray(new ApiScope[0]));
            String tokenText = read;

            // ---- off by default, kill switch
            rig.state.setEnabled(false);
            check(rpc(rig, read, "ping", null).status() == 404 && send(rig.url, "GET", read, null).status() == 404, "MCP off: 404 for everything");
            check(rig.service.state().enabled() == false, "the switch holds");
            check(new McpState(rig.dir.resolve("mcp-fresh")).enabled() == false, "a fresh install has MCP off");
            rig.state.setEnabled(true);
            check(rpc(rig, read, "ping", null).status() == 200, "switched on again");
            check(new McpState(rig.dir.resolve("mcp")).enabled(), "the switch is persisted");

            // ---- HTTP rules
            R get = send(rig.url, "GET", read, null);
            check(get.status() == 405 && "POST".equals(get.header("Allow")), "GET: 405 with Allow: POST (no event stream)");
            check(send(rig.url, "DELETE", read, null).status() == 405 && send(rig.url, "PUT", read, "{}").status() == 405, "other methods: 405");
            check(send(rig.base + "/mcpx", "POST", read, "{}").status() == 404 && send(rig.base + "/mcp/x", "POST", read, "{}").status() == 404, "only /mcp");
            R noAuth = send(rig.url, "POST", null, "{\"jsonrpc\":\"2.0\",\"id\":1,\"method\":\"ping\"}");
            check(noAuth.status() == 401 && noAuth.header("WWW-Authenticate") != null && noAuth.header("WWW-Authenticate").startsWith("Bearer"),
                    "no token: 401 with WWW-Authenticate: Bearer");
            check(send(rig.url, "POST", "dash_pat_" + "A".repeat(43), "{}").status() == 401, "unknown token: 401");
            check(send(rig.url, "POST", "garbage", "{}").status() == 401, "garbage token: 401");
            check(send(rig.url, "POST", null, "{}", "Authorization", "Basic abc").status() == 401, "Basic: 401");
            String legacy = rig.store.issue("legacy", ApiScope.parse("*"), 0).token();
            R legacyReply = send(rig.url, "POST", legacy, "{\"jsonrpc\":\"2.0\",\"id\":1,\"method\":\"ping\"}");
            check(legacyReply.status() == 401, "a read-only legacy key cannot use MCP");
            R wrongType = send(rig.url, "POST", read, "{}", "Content-Type", "text/plain");
            check(wrongType.status() == 415, "Content-Type must be JSON: " + wrongType.status());
            check(send(rig.url, "POST", read, "{}", "Content-Type", "application/json; charset=utf-8", "Accept", "text/html").status() == 406,
                    "Accept without JSON: 406");
            check(send(rig.url, "POST", read, "{\"jsonrpc\":\"2.0\",\"id\":1,\"method\":\"ping\"}", "Accept", "application/json, text/event-stream").status() == 200,
                    "the usual MCP Accept header is fine");
            check(send(rig.url, "POST", read, "{\"jsonrpc\":\"2.0\",\"id\":1,\"method\":\"ping\"}", "MCP-Protocol-Version", "1999-01-01").status() == 400,
                    "an unsupported MCP-Protocol-Version header: 400");
            check(send(rig.url, "POST", read, "{\"jsonrpc\":\"2.0\",\"id\":1,\"method\":\"ping\"}", "MCP-Protocol-Version", "2025-06-18").status() == 200, "supported version header");
            R big = send(rig.url, "POST", read, "{\"jsonrpc\":\"2.0\",\"id\":1,\"method\":\"ping\",\"params\":{\"x\":\"" + "a".repeat(McpHttpHandler.MAX_BODY_BYTES) + "\"}}");
            check(big.status() == 413, "oversized body: 413");
            R okPing = rpc(rig, read, "ping", null);
            check("no-store".equals(okPing.header("Cache-Control")) && okPing.header("Access-Control-Allow-Origin") == null
                    && okPing.header("Content-Type").startsWith("application/json"), "no-store, no CORS, JSON");

            // ---- Origin: cross-site, rebinding, allowed
            check(send(rig.url, "POST", read, "{\"jsonrpc\":\"2.0\",\"id\":1,\"method\":\"ping\"}", "Origin", "https://evil.example").status() == 403, "foreign origin: 403");
            check(send(rig.url, "POST", read, "{}", "Origin", "null").status() == 403, "Origin: null: 403");
            check(send(rig.url, "POST", read, "{}", "Origin", "http://127.0.0.1.evil.example").status() == 403, "look-alike origin: 403");
            check(send(rig.url, "POST", read, "{\"jsonrpc\":\"2.0\",\"id\":1,\"method\":\"ping\"}", "Origin", "http://localhost:6274").status() == 200,
                    "a loopback page may call a loopback server");
            check(send(rig.url, "POST", read, "{\"jsonrpc\":\"2.0\",\"id\":1,\"method\":\"ping\"}", "Origin", "https://panel.example.com").status() == 200,
                    "the panel's public origin is allowed");
            check(send(rig.url, "POST", read, "{}", "Origin", "https://inspector.example.com").status() == 403, "an unlisted origin is refused");
            rig.state.setAllowedOrigins(List.of("https://inspector.example.com"));
            check(send(rig.url, "POST", read, "{\"jsonrpc\":\"2.0\",\"id\":1,\"method\":\"ping\"}", "Origin", "https://inspector.example.com:443").status() == 200,
                    "a listed origin is allowed (default port normalized)");
            rig.state.setAllowedOrigins(List.of());
            check(McpHttpHandler.originAllowed("http://localhost:3000", "localhost:18091", List.of(), "")
                            && McpHttpHandler.originAllowed("http://[::1]:3000", "[::1]:18091", List.of(), "")
                            && !McpHttpHandler.originAllowed("http://localhost:3000", "attacker.example", List.of(), "")
                            && !McpHttpHandler.originAllowed("http://attacker.example", "attacker.example", List.of(), "")
                            && !McpHttpHandler.originAllowed("http://attacker.example:8080", "127.0.0.1:8080", List.of(), "")
                            && !McpHttpHandler.originAllowed("file://", "localhost", List.of(), "")
                            && !McpHttpHandler.originAllowed("", "localhost", List.of(), "")
                            && !McpHttpHandler.originAllowed("javascript:alert(1)", "localhost", List.of(), ""),
                    "origin rules: DNS rebinding (origin equals Host) and non-loopback hosts are refused");
            String rebinding = rawPost(rig, "Host: attacker.example:" + rig.server.getAddress().getPort() + "\r\nOrigin: http://localhost:6274", read);
            check(rebinding.startsWith("HTTP/1.1 403"), "a loopback origin with a foreign Host header (rebinding) is refused: " + rebinding.split("\r\n")[0]);
            check(rig.backend.audits.stream().anyMatch(a -> a.startsWith("MCP_DENIED|") && a.contains("Origin refused")), "a refused origin is audited");

            // ---- JSON-RPC conformance
            R init = rpc(rig, read, "initialize", "{\"protocolVersion\":\"2025-06-18\",\"capabilities\":{},\"clientInfo\":{\"name\":\"t\",\"version\":\"1\"}}");
            Map<String, Object> initResult = result(init.json());
            check(init.status() == 200 && "2.0".equals(init.json().get("jsonrpc")) && init.json().get("id").equals(7L), "initialize answers with the request id");
            check("2025-06-18".equals(initResult.get("protocolVersion")), "initialize: the requested version is negotiated");
            Map<String, Object> caps = McpJson.asObject(initResult.get("capabilities"));
            check(caps.containsKey("tools") && caps.containsKey("resources") && !caps.containsKey("prompts"), "capabilities: tools and resources");
            check("dash".equals(McpJson.asObject(initResult.get("serverInfo")).get("name")) && ((String) initResult.get("instructions")).contains("Dash"),
                    "serverInfo and instructions");
            check("2025-03-26".equals(result(rpc(rig, read, "initialize", "{\"protocolVersion\":\"2025-03-26\",\"capabilities\":{}}").json()).get("protocolVersion")),
                    "initialize: the older version is negotiated");
            check("2025-06-18".equals(result(rpc(rig, read, "initialize", "{\"protocolVersion\":\"1999-12-31\",\"capabilities\":{}}").json()).get("protocolVersion")),
                    "initialize: an unknown version gets the server's latest");
            check(errorCode(rpc(rig, read, "initialize", "{\"capabilities\":{}}").json()) == McpProtocol.INVALID_PARAMS, "initialize without protocolVersion: -32602");
            R initialized = send(rig.url, "POST", read, "{\"jsonrpc\":\"2.0\",\"method\":\"notifications/initialized\"}");
            check(initialized.status() == 202 && initialized.body().isEmpty(), "a notification gets 202 and no body");
            check(send(rig.url, "POST", read, "{\"jsonrpc\":\"2.0\",\"method\":\"nobody/knows\",\"params\":{}}").status() == 202, "an unknown notification is accepted silently");
            check(send(rig.url, "POST", read, "{\"jsonrpc\":\"2.0\",\"id\":3,\"result\":{}}").status() == 202, "a client response is accepted");
            check(result(rpc(rig, read, "ping", null).json()).isEmpty(), "ping answers an empty result");
            R unknown = rpc(rig, read, "does/not/exist", null);
            check(unknown.status() == 200 && errorCode(unknown.json()) == McpProtocol.METHOD_NOT_FOUND && unknown.json().get("id").equals(7L), "unknown method: -32601 with the id");
            check(errorCode(rpc(rig, read, "prompts/list", null).json()) == McpProtocol.METHOD_NOT_FOUND, "prompts are not offered: -32601");
            R batch = send(rig.url, "POST", read, "[{\"jsonrpc\":\"2.0\",\"id\":1,\"method\":\"ping\"},{\"jsonrpc\":\"2.0\",\"id\":2,\"method\":\"ping\"}]");
            check(batch.status() == 400 && errorCode(batch.json()) == McpProtocol.INVALID_REQUEST && batch.body().contains("Batch"), "batches are rejected: 400 / -32600");
            R broken = send(rig.url, "POST", read, "{\"jsonrpc\":");
            check(broken.status() == 400 && errorCode(broken.json()) == McpProtocol.PARSE_ERROR && broken.json().get("id") == null, "invalid JSON: 400 / -32700");
            check(send(rig.url, "POST", read, "{\"id\":1,\"method\":\"ping\"}").status() == 400, "missing jsonrpc version: 400");
            check(send(rig.url, "POST", read, "{\"jsonrpc\":\"2.0\",\"id\":null,\"method\":\"ping\"}").status() == 400, "id null: 400");
            check(send(rig.url, "POST", read, "{\"jsonrpc\":\"2.0\",\"id\":{\"a\":1},\"method\":\"ping\"}").status() == 400, "object id: 400");
            check(send(rig.url, "POST", read, "{\"jsonrpc\":\"2.0\",\"id\":1}").status() == 400, "no method: 400");
            check(send(rig.url, "POST", read, "{\"jsonrpc\":\"2.0\",\"id\":1,\"method\":5}").status() == 400, "method must be a string");
            check(send(rig.url, "POST", read, "\"text\"").status() == 400, "a bare string is not a message");
            check(errorCode(send(rig.url, "POST", read, "{\"jsonrpc\":\"2.0\",\"id\":\"abc\",\"method\":\"ping\",\"params\":[1]}").json()) == McpProtocol.INVALID_PARAMS,
                    "params must be an object");
            check(send(rig.url, "POST", read, "{\"jsonrpc\":\"2.0\",\"id\":\"abc\",\"method\":\"ping\"}").json().get("id").equals("abc"), "string ids are echoed");
            check(errorCode(send(rig.url, "POST", read, "{\"jsonrpc\":\"2.0\",\"id\":1,\"method\":\"ping\",\"id\":2}").json()) == McpProtocol.PARSE_ERROR,
                    "a duplicate key is a parse error");
            check(errorCode(rpc(rig, read, "tools/list", "{\"cursor\":\"abc\"}").json()) == McpProtocol.INVALID_PARAMS, "an invented cursor is refused");

            // ---- tools/list
            List<Object> readerTools = McpJson.asArray(result(rpc(rig, read, "tools/list", null).json()).get("tools"));
            Set<String> readerNames = new LinkedHashSet<>();
            for (Object entry : readerTools) {
                Map<String, Object> descriptor = McpJson.asObject(entry);
                readerNames.add((String) descriptor.get("name"));
                check(descriptor.get("description") instanceof String && "object".equals(McpJson.asObject(descriptor.get("inputSchema")).get("type"))
                        && McpJson.asObject(descriptor.get("annotations")).containsKey("readOnlyHint"), "tools/list entry is complete: " + descriptor.get("name"));
            }
            check(readerNames.containsAll(List.of("get_server_status", "read_console", "list_players", "get_player_profile", "list_plugins", "get_performance_history"))
                            && !readerNames.contains("kick_player") && !readerNames.contains("read_file") && !readerNames.contains("create_backup"),
                    "a token sees only the tools its scopes allow: " + readerNames);
            check(McpJson.asArray(result(rpc(rig, all, "tools/list", null).json()).get("tools")).size() == McpStandardTools.all().size(), "a token with every scope sees every tool");

            // ---- tools/call: success and structured content
            Map<String, Object> status = callTool(rig, read, "get_server_status", "{}");
            Map<String, Object> statusResult = result(status);
            check(!isError(status) && text(status).contains("\"onlinePlayers\":3") && McpJson.asObject(statusResult.get("structuredContent")) != null
                            && McpJson.asObject(McpJson.asObject(statusResult.get("structuredContent")).get("server")).get("softwareName").equals("Paper"),
                    "tools/call returns text and structuredContent: " + text(status));
            check("text".equals(McpJson.asObject(McpJson.asArray(statusResult.get("content")).get(0)).get("type")), "content is a text block");
            Map<String, Object> players = callTool(rig, read, "list_players", "{}");
            check(text(players).contains("Tester") && !text(players).contains("203.0."), "list_players");
            Map<String, Object> profile = callTool(rig, read, "get_player_profile", "{\"player\":\"tester\"}");
            check(!isError(profile) && text(profile).contains("\"name\":\"Tester\""), "get_player_profile by name");
            check(!isError(callTool(rig, read, "get_player_profile", "{\"player\":\"11111111-2222-3333-4444-555555555555\"}")), "by uuid");
            check(isError(callTool(rig, read, "get_player_profile", "{\"player\":\"Nobody\"}")), "unknown player is a tool error");
            check(text(callTool(rig, read, "list_plugins", "{}")).contains("Dash"), "list_plugins");
            check(text(callTool(rig, read, "get_performance_history", "{\"points\":5}")).contains("\"tps\""), "performance history");

            // ---- tools/call: protocol errors for bad input, tool errors for failures
            check(errorCode(rpc(rig, read, "tools/call", "{\"name\":\"no_such_tool\",\"arguments\":{}}").json()) == McpProtocol.INVALID_PARAMS, "unknown tool: -32602");
            check(errorCode(rpc(rig, read, "tools/call", "{\"arguments\":{}}").json()) == McpProtocol.INVALID_PARAMS, "no tool name: -32602");
            check(errorCode(rpc(rig, read, "tools/call", "{\"name\":\"get_performance_history\",\"arguments\":{\"points\":\"5\"}}").json()) == McpProtocol.INVALID_PARAMS,
                    "a string for an integer: -32602");
            check(errorCode(rpc(rig, read, "tools/call", "{\"name\":\"get_performance_history\",\"arguments\":{\"points\":9999}}").json()) == McpProtocol.INVALID_PARAMS,
                    "above the maximum: -32602");
            check(errorCode(rpc(rig, read, "tools/call", "{\"name\":\"get_performance_history\",\"arguments\":{\"surprise\":1}}").json()) == McpProtocol.INVALID_PARAMS,
                    "an unknown argument is refused, not ignored");
            check(errorCode(rpc(rig, read, "tools/call", "{\"name\":\"get_player_profile\",\"arguments\":{}}").json()) == McpProtocol.INVALID_PARAMS, "missing required argument");
            check(errorCode(rpc(rig, read, "tools/call", "{\"name\":\"get_server_status\",\"arguments\":[]}").json()) == McpProtocol.INVALID_PARAMS, "arguments must be an object");
            R noArgs = rpc(rig, read, "tools/call", "{\"name\":\"get_server_status\"}");
            check(noArgs.status() == 200 && !isError(noArgs.json()) && result(noArgs.json()) != null, "arguments may be omitted");

            // ---- scope / owner matrix over every tool
            Map<String, String> sample = sampleArguments();
            check(sample.keySet().containsAll(McpStandardTools.all().stream().map(McpTool::name).toList()), "the matrix covers every tool");
            Map<ApiScope, String> scopeTokens = new LinkedHashMap<>();
            Map<ApiScope, String> poorTokens = new LinkedHashMap<>();
            for (McpTool tool : McpStandardTools.all()) {
                if (!scopeTokens.containsKey(tool.scope())) {
                    scopeTokens.put(tool.scope(), rig.token("alice", "only-" + tool.scope().id(), 0, List.of(), tool.scope()));
                    poorTokens.put(tool.scope(), rig.token("carol", "poor-" + tool.scope().id(), 0, List.of(), tool.scope()));
                }
            }
            for (McpTool tool : McpStandardTools.all()) {
                String args = sample.get(tool.name());
                Map<String, Object> allowed = callTool(rig, scopeTokens.get(tool.scope()), tool.name(), args);
                check(allowed.containsKey("result") && !(isError(allowed) && text(allowed).startsWith("Access denied")),
                        "the right scope opens " + tool.name() + ": " + allowed);
                for (Map.Entry<ApiScope, String> other : scopeTokens.entrySet()) {
                    if (other.getKey() == tool.scope()) {
                        continue;
                    }
                    Map<String, Object> refused = callTool(rig, other.getValue(), tool.name(), args);
                    check(isError(refused) && text(refused).startsWith("Access denied") && text(refused).contains("forbidden"),
                            tool.name() + " is refused for scope " + other.getKey().id() + ": " + text(refused));
                }
                Map<String, Object> poor = callTool(rig, poorTokens.get(tool.scope()), tool.name(), args);
                check(isError(poor) && text(poor).contains("owner_permission_missing"),
                        "scope alone is not enough for " + tool.name() + " (owner without rights): " + text(poor));
            }
            check(rig.backend.calls.isEmpty() || rig.backend.calls.stream().noneMatch(c -> c.contains(":carol")), "nothing ran for the owner without rights");

            // ---- write tools: validation, guardrails, deny list, backend calls
            String operator = rig.token("alice", "Operator", 0, List.of(), ApiScope.WRITE_PLAYERS, ApiScope.WRITE_CONSOLE, ApiScope.WRITE_BACKUPS,
                    ApiScope.READ_CONSOLE, ApiScope.WRITE_TICKETS, ApiScope.READ_TICKETS);
            rig.backend.calls.clear();
            check(errorCode(rpc(rig, operator, "tools/call", "{\"name\":\"kick_player\",\"arguments\":{\"player\":\"Steve\"}}").json()) == McpProtocol.INVALID_PARAMS,
                    "kick without a reason is refused by the schema");
            check(errorCode(rpc(rig, operator, "tools/call", "{\"name\":\"ban_player\",\"arguments\":{\"player\":\"Steve\",\"reason\":\"\"}}").json()) == McpProtocol.INVALID_PARAMS,
                    "an empty reason is refused");
            check(rig.backend.calls.isEmpty(), "nothing ran for invalid input");
            Map<String, Object> kicked = callTool(rig, operator, "kick_player", "{\"player\":\"Steve\",\"reason\":\"AFK for hours\"}");
            check(!isError(kicked) && rig.backend.calls.contains("kick:Steve:AFK for hours:alice"), "kick runs with the owner as actor: " + rig.backend.calls);
            check(isError(callTool(rig, operator, "kick_player", "{\"player\":\"Ghost\",\"reason\":\"x\"}")), "a failed action is a tool error");
            check(isError(callTool(rig, operator, "kick_player", "{\"player\":\"../x\",\"reason\":\"x\"}")), "an invalid player name is a tool error");
            callTool(rig, operator, "ban_player", "{\"player\":\"Griefer\",\"reason\":\"griefing the spawn\"}");
            callTool(rig, operator, "unban_player", "{\"player\":\"Griefer\",\"reason\":\"appeal\"}");
            callTool(rig, operator, "whitelist_add", "{\"player\":\"Friend\",\"reason\":\"friend of Alex\"}");
            callTool(rig, operator, "whitelist_remove", "{\"player\":\"Friend\",\"reason\":\"left\"}");
            check(rig.backend.calls.contains("ban:Griefer:griefing the spawn:alice") && rig.backend.calls.contains("unban:Griefer:alice")
                            && rig.backend.calls.contains("wl:add:Friend") && rig.backend.calls.contains("wl:remove:Friend"),
                    "ban, unban, whitelist add and remove reach the backend: " + rig.backend.calls);
            Map<String, Object> command = callTool(rig, operator, "run_console_command", "{\"command\":\"say hello\",\"reason\":\"test\"}");
            check(!isError(command) && rig.backend.calls.contains("console:say hello:alice") && text(command).contains("consoleSeq"), "console command: " + text(command));
            check(text(command).contains("Command output for [REDACTED_IP]") && !text(command).contains("203.0.113.9"), "its output is returned and redacted");
            for (String denied : List.of("stop", "/restart", "op Steve", "ban-ip 1.2.3.4", "whitelist off", "minecraft:stop", "execute as @a run stop", "lp user x permission set a")) {
                Map<String, Object> blocked = callTool(rig, operator, "run_console_command", "{\"command\":" + McpJson.quote(denied) + "}");
                check(isError(blocked) && text(blocked).contains("command_denied"), "deny list: " + denied + " -> " + text(blocked));
            }
            check(rig.backend.calls.stream().noneMatch(c -> c.startsWith("console:stop") || c.startsWith("console:restart") || c.startsWith("console:op ")),
                    "denied commands never reach the console");
            rig.backend.guard = action -> dash.feature.FeatureHost.Guard.deny("Blocked by the guardrail.");
            int before = rig.backend.calls.size();
            Map<String, Object> guarded = callTool(rig, operator, "kick_player", "{\"player\":\"Steve\",\"reason\":\"x\"}");
            check(isError(guarded) && text(guarded).contains("guardrail_denied") && rig.backend.calls.size() == before, "a guardrail denial stops the tool");
            rig.backend.guard = action -> new dash.feature.FeatureHost.Guard(false, "Dual control required: approval sent", false);
            Map<String, Object> dual = callTool(rig, operator, "run_console_command", "{\"command\":\"say hi\"}");
            check(isError(dual) && text(dual).contains("approval_required") && rig.backend.calls.size() == before, "dual control stops the tool and says so");
            rig.backend.guard = action -> dash.feature.FeatureHost.Guard.allow();
            check(!isError(callTool(rig, operator, "create_backup", "{}")) && rig.backend.calls.contains("backup:create"), "create_backup");
            Map<String, Object> ticket = callTool(rig, operator, "create_ticket", "{\"title\":\"Lag\",\"body\":\"TPS dropped\",\"priority\":\"high\",\"player\":\"Steve\"}");
            check(!isError(ticket) && rig.platform.created.contains("Lag|high|Steve|alice (via MCP)"), "create_ticket is attributed to the owner via MCP");
            check(text(callTool(rig, operator, "list_tickets", "{\"status\":\"open\"}")).contains("Lag at spawn")
                    && !text(callTool(rig, operator, "list_tickets", "{\"status\":\"open\"}")).contains("Done"), "list_tickets filters");

            // ---- reads through the token API: console redaction and filters
            String console = rig.token("alice", "Console", 0, List.of(), ApiScope.READ_CONSOLE);
            String consoleText = text(callTool(rig, console, "read_console", "{}"));
            check(consoleText.contains("Server started") && !consoleText.contains("hunter2") && !consoleText.contains("203.0.113.9")
                    && !consoleText.contains("abcSECRET1234567890"), "console output is redacted: " + consoleText);
            check(text(callTool(rig, console, "read_console", "{\"level\":\"CMD\"}")).contains("\"level\":\"CMD\"")
                    && !text(callTool(rig, console, "read_console", "{\"level\":\"CMD\"}")).contains("Server started"), "level filter");
            check(text(callTool(rig, console, "read_console", "{\"contains\":\"STARTED\"}")).contains("Server started")
                    && !text(callTool(rig, console, "read_console", "{\"contains\":\"STARTED\"}")).contains("password"), "text filter");
            check(!text(callTool(rig, console, "read_console", "{\"after\":3}")).contains("Server started"), "after cursor");

            // ---- files
            String files = rig.token("alice", "Files", 0, List.of(), ApiScope.READ_FILES);
            Map<String, Object> props = callTool(rig, files, "read_file", "{\"path\":\"server.properties\"}");
            check(!isError(props) && text(props).contains("motd=Hello") && !text(props).contains("hunter2") && !text(props).contains("203.0.113.9"),
                    "read_file masks secrets and addresses in the text: " + text(props));
            check(text(callTool(rig, files, "read_file", "{\"path\":\"plugins/Other/config.yml\"}")).contains("[REDACTED]")
                    && !text(callTool(rig, files, "read_file", "{\"path\":\"plugins/Other/config.yml\"}")).contains("secret123"), "plugin config passwords are masked");
            for (String bad : List.of("plugins/Dash/web-users.yml", "plugins/Dash/config.yml", "../x", "id_rsa.pem", "binary.bin", "/etc/passwd")) {
                check(isError(callTool(rig, files, "read_file", "{\"path\":" + McpJson.quote(bad) + "}")), "read_file refuses " + bad);
            }
            Map<String, Object> pagedRead = callTool(rig, files, "read_file", "{\"path\":\"big.txt\",\"max_bytes\":100}");
            check(!isError(pagedRead) && McpJson.asObject(result(pagedRead).get("structuredContent")).get("truncated").equals(Boolean.TRUE)
                    && ((Number) McpJson.asObject(result(pagedRead).get("structuredContent")).get("nextOffset")).longValue() == 100L, "paging fields");
            check(errorCode(rpc(rig, files, "tools/call", "{\"name\":\"read_file\",\"arguments\":{\"path\":\"a\",\"max_bytes\":999999}}").json()) == McpProtocol.INVALID_PARAMS,
                    "the size limit is part of the schema");
            Map<String, Object> listing = callTool(rig, files, "list_files", "{\"path\":\"plugins\"}");
            check(text(listing).contains("Other") && !text(listing).contains("\"Dash\""), "list_files hides the panel data");

            // ---- audit log tool: redaction
            String audit = rig.token("alice", "Audit", 0, List.of(), ApiScope.READ_AUDIT);
            String auditText = text(callTool(rig, audit, "get_audit_log", "{}"));
            check(auditText.contains("LOGIN") && !auditText.contains("topsecretvalue") && !auditText.contains("198.51.100.4"), "audit rows are redacted: " + auditText);

            // ---- resources
            List<Object> resources = McpJson.asArray(result(rpc(rig, read, "resources/list", null).json()).get("resources"));
            Set<String> uris = new LinkedHashSet<>();
            for (Object entry : resources) {
                uris.add((String) McpJson.asObject(entry).get("uri"));
            }
            check(uris.contains("dash://server/status") && uris.contains("dash://console/recent") && uris.contains("dash://players/online")
                    && !uris.contains("dash://backups") && !uris.contains("dash://autopilot/status"), "resources/list follows the token's scopes: " + uris);
            Map<String, Object> resource = rpc(rig, read, "resources/read", "{\"uri\":\"dash://server/status\"}").json();
            Map<String, Object> content = McpJson.asObject(McpJson.asArray(result(resource).get("contents")).get(0));
            check("dash://server/status".equals(content.get("uri")) && "application/json".equals(content.get("mimeType"))
                    && ((String) content.get("text")).contains("\"softwareName\":\"Paper\""), "resources/read returns the data");
            check(errorCode(rpc(rig, read, "resources/read", "{\"uri\":\"dash://backups\"}").json()) == McpProtocol.RESOURCE_NOT_FOUND, "a resource outside the scope looks absent: -32002");
            check(errorCode(rpc(rig, read, "resources/read", "{\"uri\":\"file:///etc/passwd\"}").json()) == McpProtocol.RESOURCE_NOT_FOUND, "unknown uri: -32002");
            check(errorCode(rpc(rig, read, "resources/read", "{}").json()) == McpProtocol.INVALID_PARAMS, "uri required");
            check(McpJson.asArray(result(rpc(rig, read, "resources/templates/list", null).json()).get("resourceTemplates")).isEmpty(), "no templates");

            // ---- tools switched off one by one
            rig.state.setToolEnabled("list_players", false);
            List<Object> afterOff = McpJson.asArray(result(rpc(rig, read, "tools/list", null).json()).get("tools"));
            check(afterOff.stream().noneMatch(t -> "list_players".equals(McpJson.asObject(t).get("name"))), "a switched-off tool leaves tools/list");
            check(errorCode(rpc(rig, read, "tools/call", "{\"name\":\"list_players\",\"arguments\":{}}").json()) == McpProtocol.INVALID_PARAMS
                            && rpc(rig, read, "tools/call", "{\"name\":\"list_players\",\"arguments\":{}}").body().contains("Unknown tool"),
                    "and cannot be called (looks unknown)");
            check(!uriList(rig, read).contains("dash://players/online"), "its resource disappears too");
            check(new McpState(rig.dir.resolve("mcp")).disabledTools().contains("list_players"), "the switch is persisted");
            rig.state.setToolEnabled("list_players", true);
            check(!isError(callTool(rig, read, "list_players", "{}")), "switched on again");

            // ---- owner deleted, source addresses, rate limits
            String ghost = rig.token("dave", "Ghost", 0, List.of(), ApiScope.READ_STATUS);
            check(rpc(rig, ghost, "ping", null).status() == 200, "dave works");
            rig.backend.deleteUser("dave");
            check(rpc(rig, ghost, "ping", null).status() == 401 && rig.store.authenticate("Bearer " + ghost).isEmpty(), "a deleted owner kills the token at once");
            String limited = rig.token("alice", "Remote", 0, List.of("203.0.113.5"), ApiScope.READ_STATUS);
            check(rpc(rig, limited, "ping", null).status() == 403, "a source address list is enforced");
            String fast = rig.token("alice", "Fast", 3, List.of(), ApiScope.READ_STATUS);
            String other = rig.token("alice", "Other", 0, List.of(), ApiScope.READ_STATUS);
            int[] codes = new int[5];
            R lastLimited = null;
            for (int i = 0; i < 5; i++) {
                lastLimited = rpc(rig, fast, "ping", null);
                codes[i] = lastLimited.status();
            }
            check(codes[0] == 200 && codes[2] == 200 && codes[3] == 429 && codes[4] == 429, "the per-token rate limit applies: " + java.util.Arrays.toString(codes));
            check(lastLimited.header("Retry-After") != null && Integer.parseInt(lastLimited.header("Retry-After")) >= 1, "429 carries Retry-After");
            check(rpc(rig, other, "ping", null).status() == 200, "another token is unaffected");
            check(rig.backend.audits.stream().anyMatch(a -> a.startsWith("MCP_DENIED|") && a.contains("Rate limit")), "a rate limit hit is audited");

            // ---- audit and call log
            check(rig.backend.audits.stream().anyMatch(a -> a.startsWith("MCP_CALL|") && a.contains("get_server_status") && a.contains("\"Reader\"")
                    && a.contains("status=ok") && a.endsWith("|alice")), "every call is audited with tool, token name, status and the owner as actor");
            check(rig.backend.audits.stream().anyMatch(a -> a.startsWith("MCP_CALL|") && a.contains("kick_player") && a.contains("status=ok") && a.contains("player=Steve")),
                    "writes carry what was done");
            check(rig.backend.audits.stream().anyMatch(a -> a.startsWith("MCP_CALL|") && a.contains("status=denied")), "denied calls are audited");
            check(rig.backend.audits.stream().anyMatch(a -> a.startsWith("MCP_CALL|") && a.contains("status=error")), "failed calls are audited");
            check(rig.backend.audits.stream().anyMatch(a -> a.startsWith("MCP_CALL|") && a.contains("console:") == false && a.contains("run_console_command") && a.contains("command=say hello")),
                    "the command is in the audit line (masked by the console policy)");
            check(rig.backend.audits.stream().anyMatch(a -> a.contains("args=") && a.matches(".*args=[0-9a-f]{16} .*")), "arguments appear only as a hash");
            check(rig.backend.audits.stream().noneMatch(a -> a.contains("AFK for hours") && a.contains("args=") && !a.contains("player=Steve")), "(argument text is not copied wholesale)");
            List<McpState.CallEntry> log = rig.state.calls();
            check(!log.isEmpty() && log.get(0).time() >= log.get(log.size() - 1).time(), "the call log is newest first");
            for (int i = 0; i < 150; i++) {
                rig.state.record(new McpState.CallEntry(System.currentTimeMillis(), "x", "t", "o", "ok", 1, ""));
            }
            check(rig.state.calls().size() == McpState.LOG_SIZE, "the call log keeps the last " + McpState.LOG_SIZE);

            // ---- the kill switch, mid-session
            rig.state.setEnabled(false);
            check(rpc(rig, all, "tools/call", "{\"name\":\"get_server_status\",\"arguments\":{}}").status() == 404, "the kill switch stops a running session at once");
            rig.state.setEnabled(true);

            // ---- no secret anywhere
            for (String secretText : List.of(tokenText, all, operator)) {
                check(ALL_RESPONSES.stream().noneMatch(body -> body.contains(secretText)), "a token never appears in a response");
                check(rig.backend.audits.stream().noneMatch(a -> a.contains(secretText) || a.contains("dash_pat_")), "a token never appears in the audit log");
            }
            check(ALL_RESPONSES.stream().noneMatch(body -> body.contains("hunter2") || body.contains("secret123") || body.contains("topsecretvalue")
                    || body.contains("password-hash") || body.contains("bridge-secret")), "no secret from the data leaves through any tool");
            check(!Files.readString(rig.dir.resolve("api-keys.txt")).contains("dash_pat_" + all.substring(9)), "tokens are stored hashed");
        }

        // ---- output cap and a failing tool
        McpTool huge = new McpTool("huge_result", "Huge", "Returns far more text than allowed, to test the output limit of the server.",
                JsonSchema.object(JsonSchema.props()), true, false, true, ApiScope.READ_STATUS, List.of("dash.web.stats.read"),
                (c, a) -> McpResult.okJson(McpJson.obj("text", "x".repeat(200_000), "secret", "password=hunter2 and Bearer abcdefghijklmnop12345")));
        McpTool boom = new McpTool("always_fails", "Fails", "Throws an exception, to test that tool failures are contained.",
                JsonSchema.object(JsonSchema.props()), true, false, true, ApiScope.READ_STATUS, List.of("dash.web.stats.read"),
                (c, a) -> {
                    throw new IllegalStateException("secret internals password=hunter2");
                });
        McpTool leaky = new McpTool("leaky", "Leaky", "Returns secrets in structured and plain text, to test the redaction of output.",
                JsonSchema.object(JsonSchema.props()), true, false, true, ApiScope.READ_STATUS, List.of("dash.web.stats.read"),
                (c, a) -> McpResult.okJson(McpJson.obj("nested", McpJson.obj("list", List.of("db password: hunter2", "token=abc123def456", "from 198.51.100.7")))));
        try (Rig rig = new Rig(List.of(huge, boom, leaky), McpState.MAX_RATE)) {
            String token = rig.token("alice", "Cap", 0, List.of(), ApiScope.READ_STATUS);
            Map<String, Object> big = callTool(rig, token, "huge_result", "{}");
            check(!isError(big) && text(big).length() < McpService.MAX_RESULT_CHARS + 300 && text(big).contains("TRUNCATED")
                    && !result(big).containsKey("structuredContent"), "the output cap truncates with a notice and drops structuredContent: " + text(big).length());
            Map<String, Object> failing = callTool(rig, token, "always_fails", "{}");
            check(isError(failing) && !text(failing).contains("hunter2") && !text(failing).contains("internals") && text(failing).contains("failed safely"),
                    "a throwing tool becomes a contained error without its message");
            check(rig.backend.audits.stream().anyMatch(a -> a.startsWith("MCP_CALL|") && a.contains("always_fails") && a.contains("status=error")), "and is audited");
            Map<String, Object> leak = callTool(rig, token, "leaky", "{}");
            check(!text(leak).contains("hunter2") && !text(leak).contains("abc123def456") && !text(leak).contains("198.51.100.7")
                    && McpJson.parseObject(text(leak)) != null && !McpJson.write(result(leak).get("structuredContent")).contains("hunter2"),
                    "structured output is redacted string by string and stays valid JSON: " + text(leak));
        }

        // ---- the per-address limit
        try (Rig rig = new Rig(McpStandardTools.all(), 1)) {
            int limited = 0;
            for (int i = 0; i < 70; i++) {
                if (send(rig.url, "POST", null, "{}").status() == 429) {
                    limited++;
                }
            }
            check(limited > 0, "an unauthenticated flood from one address is rate limited");
            long denied = rig.backend.audits.stream().filter(a -> a.startsWith("MCP_DENIED|") && a.contains("No valid token")).count();
            check(denied == 1, "refused requests are audited once a minute, not per request: " + denied);
        }
    }

    private static Set<String> uriList(Rig rig, String token) throws Exception {
        Set<String> uris = new LinkedHashSet<>();
        for (Object entry : McpJson.asArray(result(rpc(rig, token, "resources/list", null).json()).get("resources"))) {
            uris.add((String) McpJson.asObject(entry).get("uri"));
        }
        return uris;
    }

    private static Map<String, String> sampleArguments() {
        Map<String, String> m = new LinkedHashMap<>();
        m.put("get_server_status", "{}");
        m.put("get_performance_history", "{}");
        m.put("list_plugins", "{}");
        m.put("read_console", "{}");
        m.put("run_console_command", "{\"command\":\"say hi\"}");
        m.put("list_players", "{}");
        m.put("get_player_profile", "{\"player\":\"Tester\"}");
        m.put("list_whitelist", "{}");
        m.put("kick_player", "{\"player\":\"Steve\",\"reason\":\"afk\"}");
        m.put("ban_player", "{\"player\":\"Steve\",\"reason\":\"grief\"}");
        m.put("unban_player", "{\"player\":\"Steve\",\"reason\":\"appeal\"}");
        m.put("whitelist_add", "{\"player\":\"Steve\",\"reason\":\"friend\"}");
        m.put("whitelist_remove", "{\"player\":\"Steve\",\"reason\":\"left\"}");
        m.put("guardian_lookup", "{\"player\":\"Steve\"}");
        m.put("get_diagnosis", "{}");
        m.put("get_lag_diagnosis", "{}");
        m.put("maintenance_status", "{}");
        m.put("chat_suspicious_players", "{}");
        m.put("chat_recent_hits", "{}");
        m.put("gdpr_data_summary", "{\"player\":\"Steve\"}");
        m.put("list_whitelist_applications", "{}");
        m.put("list_appeals", "{}");
        m.put("autopilot_status", "{}");
        m.put("autopilot_stats", "{}");
        m.put("autopilot_rules_list", "{}");
        m.put("autopilot_approve", "{\"journal_id\":\"abc123\"}");
        m.put("autopilot_reject", "{\"journal_id\":\"abc123\"}");
        m.put("autopilot_undo", "{\"journal_id\":\"abc123\"}");
        m.put("list_backups", "{}");
        m.put("create_backup", "{}");
        m.put("list_files", "{}");
        m.put("read_file", "{\"path\":\"server.properties\"}");
        m.put("get_audit_log", "{}");
        m.put("list_tickets", "{}");
        m.put("create_ticket", "{\"title\":\"t\",\"body\":\"b\"}");
        m.put("offsite_status", "{}");
        m.put("offsite_test", "{}");
        return m;
    }

    /** A raw HTTP request, because the JDK client does not let a test choose the Host header. */
    private static String rawPost(Rig rig, String extraHeaders, String token) throws Exception {
        String body = "{\"jsonrpc\":\"2.0\",\"id\":1,\"method\":\"ping\"}";
        try (Socket socket = new Socket("127.0.0.1", rig.server.getAddress().getPort())) {
            socket.setSoTimeout(10_000);
            OutputStream out = socket.getOutputStream();
            String request = "POST /mcp HTTP/1.1\r\n" + extraHeaders + "\r\nAuthorization: Bearer " + token
                    + "\r\nContent-Type: application/json\r\nContent-Length: " + body.length() + "\r\nConnection: close\r\n\r\n" + body;
            out.write(request.getBytes(StandardCharsets.UTF_8));
            out.flush();
            return new String(socket.getInputStream().readAllBytes(), StandardCharsets.UTF_8);
        }
    }

    // ------------------------------------------------------------------ the page

    private static void pageAndModule() throws Exception {
        FeatureRegistry production = FeatureRegistry.production(name -> false);
        check(production.problems().isEmpty() && production.entries().stream().anyMatch(e -> e.id().equals("ai-access")),
                "the production registry contains AI access and is valid: " + production.problems());
        Path dir = Files.createTempDirectory("dash-mcp-page");
        ApiAccessModuleTest.Host host = new ApiAccessModuleTest.Host(dir);
        host.grants.put("alice", Set.of(McpAccessModule.PERMISSION, "dash.web.api.tokens.read", "dash.web.stats.read"));
        host.grants.put("bob", Set.of("dash.web.api.tokens.read"));
        McpAccessModule module = new McpAccessModule();
        FeatureRegistry registry = new FeatureRegistry(List.of((Supplier<FeatureModule>) () -> module), name -> false);
        HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        ApiAccessModuleTest.Services services = new ApiAccessModuleTest.Services(host);
        FeatureHttp gate = new FeatureHttp(registry, host, services);
        server.createContext("/", t -> services.send(t, 200, "core"));
        server.createContext("/action", t -> {
            Map<String, String> params = new LinkedHashMap<>();
            for (String pair : new String(t.getRequestBody().readAllBytes(), StandardCharsets.UTF_8).split("&")) {
                int eq = pair.indexOf('=');
                if (!pair.isEmpty()) {
                    params.putIfAbsent(java.net.URLDecoder.decode(eq < 0 ? pair : pair.substring(0, eq), StandardCharsets.UTF_8),
                            eq < 0 ? "" : java.net.URLDecoder.decode(pair.substring(eq + 1), StandardCharsets.UTF_8));
                }
            }
            if (!gate.handleAction(t, params, "/ai-access")) {
                services.send(t, 400, "Unknown or unauthorized action.");
            }
        });
        gate.mount(server);
        server.setExecutor(Executors.newFixedThreadPool(3));
        server.start();
        registry.start(host);
        try {
            String base = "http://127.0.0.1:" + server.getAddress().getPort();
            McpState state = McpState.forDir(McpAccessModule.mcpDir(dir));
            check(!state.enabled(), "MCP is off after the module started");
            check(registry.entries().get(0).state() == FeatureRegistry.State.ACTIVE, "the module is active");
            check(module.navItems().get(0).path().equals("/ai-access") && module.navItems().get(0).permission().equals("dash.web.mcp.read"), "nav entry with its own permission");

            check(ApiAccessModuleTest.get(base, "/ai-access", null).body().contains("LOGIN"), "the page needs a session");
            check(ApiAccessModuleTest.get(base, "/ai-access", "bob").status() == 403, "the page needs dash.web.mcp.read");
            ApiAccessModuleTest.Reply asAlice = ApiAccessModuleTest.get(base, "/ai-access", "alice");
            check(asAlice.status() == 200 && "no-store".equals(asAlice.header("Cache-Control")), "the page renders with no-store");
            String alice = asAlice.body();
            ApiAccessModuleTest.Reply asRoot = ApiAccessModuleTest.get(base, "/ai-access", "root");
            String root = asRoot.body();
            check(root.contains("AI access is off") && root.contains("Switch AI access on"), "the main admin sees the state and the switch");
            check(alice.contains("Only the main admin can switch") && !alice.contains("Switch AI access on"), "others see no switch");
            check(root.contains("tools/list") && root.contains("mcpServers") && root.contains("claude mcp add") && root.contains("Authorization: Bearer &lt;YOUR_TOKEN&gt;"),
                    "connection snippets (JSON config, CLI, curl tools/list)");
            check(root.contains("{{URL}}") && root.contains("location.origin"), "the endpoint address comes from the request origin when no public URL is configured");
            host.config.put("panel-url", "https://panel.example.com/");
            check(ApiAccessModuleTest.get(base, "/ai-access", "root").body().contains("https://panel.example.com/mcp"), "the configured public panel URL is used");
            host.config.remove("panel-url");
            for (McpTool tool : McpStandardTools.all()) {
                check(root.contains(tool.name()) && root.contains(tool.scope().id()), "the tool list shows " + tool.name() + " with its scope");
            }
            check(root.contains("role=\"switch\"") && root.contains("aria-checked") && root.contains("aria-label"), "tool switches are accessible");
            check(root.contains("MCP read-only") && root.contains("MCP operator") && root.contains("action=\"/api-access/create\"")
                    && root.contains("name=\"scope\" value=\"read:status\"") && root.contains("name=\"scope\" value=\"write:console\""),
                    "token presets post to the token creation with their scopes");
            check(root.contains("Create token") && !root.contains("Your account cannot create this token"), "the main admin may use both presets");
            check(alice.contains("Your account cannot create this token") && alice.contains("Missing rights for"), "a user who lacks rights sees why the presets are off");
            check(!root.contains("dash_pat_") && !alice.contains("dash_pat_"), "the page never contains a token");
            check(root.contains("No calls yet"), "empty call log");
            state.record(new McpState.CallEntry(System.currentTimeMillis(), "kick_player", "My <token>", "alice", "denied", 4, "refused <b>x</b>"));
            String withLog = ApiAccessModuleTest.get(base, "/ai-access", "root").body();
            check(withLog.contains("kick_player") && withLog.contains("My &lt;token&gt;") && withLog.contains("refused &lt;b&gt;x&lt;/b&gt;") && !withLog.contains("<b>x</b>"),
                    "the call log is shown and escaped");

            // ---- actions through the real gate
            ApiAccessModuleTest.action(base, McpAccessModule.ACTION_SWITCH, "alice", "enable=1");
            check(!state.enabled(), "a normal user cannot switch MCP on");
            ApiAccessModuleTest.action(base, McpAccessModule.ACTION_SWITCH, "root", "enable=1");
            check(state.enabled() && host.audits.stream().anyMatch(a -> a.startsWith("MCP_SWITCH_ON|")), "the main admin switches it on (audited)");
            check(ApiAccessModuleTest.get(base, "/ai-access", "root").body().contains("Switch off now"), "and sees the kill switch");
            ApiAccessModuleTest.action(base, McpAccessModule.ACTION_TOOL, "alice", "tool=list_players&enable=0");
            check(state.toolEnabled("list_players"), "a normal user cannot switch a tool");
            ApiAccessModuleTest.action(base, McpAccessModule.ACTION_TOOL, "root", "tool=list_players&enable=0");
            check(!state.toolEnabled("list_players") && host.audits.stream().anyMatch(a -> a.startsWith("MCP_TOOL_SWITCH|") && a.contains("list_players")), "the main admin switches a tool off");
            ApiAccessModuleTest.action(base, McpAccessModule.ACTION_TOOL, "root", "tool=nonsense&enable=0");
            check(state.disabledTools().equals(Set.of("list_players")), "an unknown tool name changes nothing");
            ApiAccessModuleTest.action(base, McpAccessModule.ACTION_TOOL, "root", "tool=list_players&enable=1");
            check(state.toolEnabled("list_players"), "and back on");
            ApiAccessModuleTest.action(base, McpAccessModule.ACTION_ORIGINS, "root", "origins=" + java.net.URLEncoder.encode("https://Inspector.example.com:443 http://localhost:6274", StandardCharsets.UTF_8));
            check(state.allowedOrigins().equals(List.of("https://inspector.example.com", "http://localhost:6274")), "origins are saved normalized: " + state.allowedOrigins());
            ApiAccessModuleTest.action(base, McpAccessModule.ACTION_ORIGINS, "root", "origins=" + java.net.URLEncoder.encode("javascript:alert(1)", StandardCharsets.UTF_8));
            check(state.allowedOrigins().size() == 2, "an invalid origin is refused and nothing changes");
            ApiAccessModuleTest.action(base, McpAccessModule.ACTION_ORIGINS, "alice", "origins=https://x.example");
            check(state.allowedOrigins().size() == 2, "a normal user cannot edit the origins");
            ApiAccessModuleTest.action(base, McpAccessModule.ACTION_ORIGINS, "root", "origins=");
            ApiAccessModuleTest.action(base, McpAccessModule.ACTION_SWITCH, "root", "enable=0");
            check(!state.enabled() && host.audits.stream().anyMatch(a -> a.startsWith("MCP_SWITCH_OFF|")), "the kill switch works (audited)");
            ApiAccessModuleTest.Reply csrf = ApiAccessModuleTest.post(base, "/action", "root", "action=" + McpAccessModule.ACTION_SWITCH + "&enable=1", false);
            check(!state.enabled(), "without same-origin proof the switch is refused (" + csrf.status() + ")");
            check(module.translations().contains("AI access") && module.translations().contains("MCP operator") && module.translations().size() > 40, "translations listed");

            // ---- nav through the shell
            FeatureRegistry.install(registry);
            try {
                HtmlTemplate.setUiPermissions(Set.of(McpAccessModule.PERMISSION));
                List<String[]> nav = FeatureUi.navItems();
                check(nav.size() == 1 && nav.get(0)[2].equals("/ai-access") && nav.get(0)[1].equals("AI access"), "the nav entry appears with the permission");
                HtmlTemplate.setUiPermissions(Set.of());
                check(FeatureUi.navItems().isEmpty(), "and not without it");
            } finally {
                HtmlTemplate.clearUiPermissions();
                FeatureRegistry.uninstall(registry);
            }
        } finally {
            registry.stop();
            server.stop(0);
            ((java.util.concurrent.ExecutorService) server.getExecutor()).shutdownNow();
            host.close();
        }
    }

    // ------------------------------------------------------------------ AI removal

    private static void aiRemoval() throws Exception {
        for (String gone : List.of("dash.ai.AiAgentManager", "dash.ai.AiHttpHandler", "dash.ai.AiSecretVault", "dash.ai.AiTerms",
                "dash.ai.GeminiInteractionsClient", "dash.web.AiPage")) {
            boolean missing = false;
            try {
                Class.forName(gone);
            } catch (ClassNotFoundException expected) {
                missing = true;
            }
            check(missing, "the class " + gone + " is gone");
        }
        check(Class.forName("dash.ai.AiRedactor") != null, "AiRedactor stays for the output redaction");

        // feature flags: no "ai" feature, no /api/ai mapping
        check(!dash.FeatureFlags.IDS.contains("ai"), "no AI feature flag");
        check(dash.FeatureFlags.featureForPath("/api/ai/status") == null && dash.FeatureFlags.featureForPath("/ai") == null
                && dash.FeatureFlags.featureForAction("ai_chat") == null, "no AI path or action is tied to a feature");

        // navigation, headers, permissions
        java.lang.reflect.Field navField = HtmlTemplate.class.getDeclaredField("NAV_ITEMS");
        navField.setAccessible(true);
        for (String[] item : (String[][]) navField.get(null)) {
            check(!"/ai".equals(item[2]) && !item[1].contains("AI") && !item[3].contains(".ai."), "no AI navigation entry: " + String.join("|", item));
        }
        java.lang.reflect.Field headers = HtmlTemplate.class.getDeclaredField("HEADERS");
        headers.setAccessible(true);
        check(!((Map<?, ?>) headers.get(null)).containsKey("/ai"), "no page header for /ai");
        java.lang.reflect.Field permissions = dash.web.PermissionsPage.class.getDeclaredField("KNOWN_PERMISSIONS");
        permissions.setAccessible(true);
        check(((List<?>) permissions.get(null)).stream().noneMatch(p -> String.valueOf(p).startsWith("dash.web.ai.")), "no AI permission is offered");
        check(((List<?>) permissions.get(null)).contains("dash.web.mcp.read"), "the AI access permission is offered");

        // the source tree no longer mentions the removed classes or routes
        Path sources = Path.of("src/main/java");
        if (Files.isDirectory(sources)) {
            List<String> hits = new ArrayList<>();
            try (var walk = Files.walk(sources)) {
                for (Path file : walk.filter(p -> p.toString().endsWith(".java")).toList()) {
                    String content = Files.readString(file);
                    for (String needle : List.of("AiAgentManager", "AiHttpHandler", "AiSecretVault", "AiTerms", "GeminiInteractionsClient", "AiPage",
                            "\"/api/ai\"", "dash.web.ai.", "createContext(\"/api/ai")) {
                        if (content.contains(needle)) {
                            hits.add(file.getFileName() + ": " + needle);
                        }
                    }
                }
            }
            check(hits.isEmpty(), "nothing in the sources refers to the removed AI: " + hits);
            check(Files.readString(Path.of("src/main/resources/config.yml")).toLowerCase().indexOf("gemini") < 0, "no AI keys in config.yml");
            Path descriptor = Path.of("src/main/resources/plugin.yml"); // Paper only; the mods have no such file
            check(!Files.exists(descriptor) || !Files.readString(descriptor).contains("dash.web.ai"), "no AI permission in plugin.yml");
        }

        // startup cleanup of the provider vault
        Path data = Files.createTempDirectory("dash-ai-cleanup");
        try {
            Files.createDirectories(data.resolve("ai"));
            Files.writeString(data.resolve("ai/ai-secrets.dat"), "ENCRYPTEDPROVIDERKEY");
            Files.writeString(data.resolve("ai/ai-agent.key"), "VAULTKEY");
            Files.writeString(data.resolve("ai/ai-agent.db"), "conversations");
            List<String> removed = LegacyAiCleanup.removeProviderSecrets(data);
            check(removed.size() == 2 && !Files.exists(data.resolve("ai/ai-secrets.dat")) && !Files.exists(data.resolve("ai/ai-agent.key")),
                    "the stored provider key and the vault key are deleted at the first start: " + removed);
            check(Files.exists(data.resolve("ai/ai-agent.db")), "the old conversation database is not touched");
            check(LegacyAiCleanup.auditDetail(removed).contains("ai-secrets.dat") && LegacyAiCleanup.auditDetail(removed).contains("removed"), "the audit line names the files");
            check(LegacyAiCleanup.removeProviderSecrets(data).isEmpty(), "a second start finds nothing and writes no second audit line");
            check(LegacyAiCleanup.removeProviderSecrets(data.resolve("nothing-here")).isEmpty(), "a fresh install has nothing to clean");
        } finally {
            deleteRecursively(data);
        }
    }

    // ------------------------------------------------------------------ helpers

    private static void check(boolean condition, String message) {
        if (!condition) {
            throw new IllegalStateException("McpAccessTest: " + message);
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
}
