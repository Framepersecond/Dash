package dash.security;

import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import dash.feature.FeatureModule;
import dash.feature.FeatureRequest;
import dash.feature.FeatureResponse;
import dash.mcp.McpJson;
import dash.offsite.GoogleSignIn;
import dash.offsite.OffsiteModule;
import dash.offsite.OffsiteService;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.net.InetSocketAddress;
import java.net.URLDecoder;
import java.net.http.HttpClient;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicInteger;

import static dash.security.OffsiteTest.check;

/**
 * "Sign in with Google" of the offsite backups against a fake Google in this process: the device flow with all its answers, the
 * folder Dash makes itself, upload, list, delete, token renewal, a permission that Google ended, disconnect, and that no
 * credential reaches a page, the JSON, the audit log or a readable file.
 */
final class OffsiteGoogleTest {
    private static final String ID = "123456789012-abcdefghijklmnop.apps.googleusercontent.com";
    private static final String SECRET = "GOCSPX-client-secret-value-01";
    private static final String PASS = "correct horse battery staple 42";
    private static final String SCOPE = "https://www.googleapis.com/auth/drive.file";

    private OffsiteGoogleTest() {
    }

    static void run() throws Exception {
        inputRules();
        flow();
        background();
        System.out.println("OffsiteGoogleTest: all checks passed");
    }

    /** Device sign-in and the part of Drive that Dash uses. Enforces that only what the app created is visible. */
    static final class FakeGoogle {
        final HttpServer server;
        final Map<String, Map<String, Object>> files = new ConcurrentHashMap<>();
        final Map<String, byte[]> data = new ConcurrentHashMap<>();
        final Map<String, Map<String, Object>> sessions = new ConcurrentHashMap<>();
        final Map<String, ByteArrayOutputStream> parts = new ConcurrentHashMap<>();
        final List<String> log = java.util.Collections.synchronizedList(new ArrayList<>());
        final AtomicInteger counter = new AtomicInteger();
        volatile String answer = "authorization_pending";
        volatile String scope = SCOPE;
        volatile String page = "https://www.google.com/device";
        volatile String refresh = "";
        volatile String access = "";
        volatile int interval = 5;
        volatile boolean revokeFails;
        volatile String elsewhere = "";

        FakeGoogle() throws IOException {
            server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
            server.createContext("/", x -> {
                try {
                    handle(x);
                } catch (RuntimeException ex) {
                    send(x, 500, "{}");
                }
            });
            server.start();
        }

        String base() {
            return "http://127.0.0.1:" + server.getAddress().getPort();
        }

        GoogleSignIn client() {
            return new GoogleSignIn(new GoogleSignIn.Hosts(base() + "/device/code", base() + "/token", base() + "/revoke", base()),
                    HttpClient.newBuilder().version(HttpClient.Version.HTTP_1_1).followRedirects(HttpClient.Redirect.NEVER).build(), millis -> { });
        }

        long count(String line) {
            synchronized (log) {
                return log.stream().filter(l -> l.startsWith(line)).count();
            }
        }

        static void send(HttpExchange x, int status, String body) throws IOException {
            byte[] b = body.getBytes(StandardCharsets.UTF_8);
            x.sendResponseHeaders(status, b.length == 0 ? -1 : b.length);
            if (b.length > 0) {
                x.getResponseBody().write(b);
            }
            x.close();
        }

        private static Map<String, String> pairs(String text) {
            Map<String, String> f = new LinkedHashMap<>();
            for (String pair : text == null ? new String[0] : text.split("&")) {
                String[] kv = pair.split("=", 2);
                f.put(kv[0], URLDecoder.decode(kv.length > 1 ? kv[1] : "", StandardCharsets.UTF_8));
            }
            return f;
        }

        private void handle(HttpExchange x) throws IOException {
            String path = x.getRequestURI().getPath();
            String method = x.getRequestMethod();
            byte[] body = x.getRequestBody().readAllBytes();
            Map<String, String> f = pairs(path.startsWith("/session/") || path.startsWith("/drive") || path.startsWith("/upload") ? null : new String(body, StandardCharsets.UTF_8));
            log.add(path.equals("/token") ? path + " " + f.get("grant_type") : method + " " + path);
            if (path.equals("/device/code")) {
                if (!ID.equals(f.get("client_id")) || !SCOPE.equals(f.get("scope"))) {
                    send(x, 401, "{\"error\":\"invalid_client\"}");
                    return;
                }
                send(x, 200, "{\"device_code\":\"DEVICE-CODE-SECRET\",\"user_code\":\"GQVQ-JKEC\",\"verification_url\":\"" + page + "\",\"expires_in\":1800,\"interval\":" + interval + "}");
            } else if (path.equals("/token")) {
                if (!ID.equals(f.get("client_id")) || !SECRET.equals(f.get("client_secret"))) {
                    send(x, 401, "{\"error\":\"invalid_client\"}");
                } else if ("refresh_token".equals(f.get("grant_type"))) {
                    if (refresh.isEmpty() || !refresh.equals(f.get("refresh_token"))) {
                        send(x, 400, "{\"error\":\"invalid_grant\",\"error_description\":\"Token has been expired or revoked.\"}");
                    } else {
                        access = "ACCESS-SECRET-" + counter.incrementAndGet();
                        send(x, 200, "{\"access_token\":\"" + access + "\",\"expires_in\":3599,\"token_type\":\"Bearer\"}");
                    }
                } else if (!"urn:ietf:params:oauth:grant-type:device_code".equals(f.get("grant_type")) || !"DEVICE-CODE-SECRET".equals(f.get("device_code"))) {
                    send(x, 400, "{\"error\":\"invalid_grant\"}");
                } else if (answer.equals("ok")) {
                    refresh = "REFRESH-SECRET-" + counter.incrementAndGet();
                    access = "ACCESS-SECRET-" + counter.incrementAndGet();
                    send(x, 200, "{\"access_token\":\"" + access + "\",\"refresh_token\":\"" + refresh + "\",\"expires_in\":3599,\"scope\":\"" + scope + "\",\"token_type\":\"Bearer\"}");
                } else if (answer.equals("redirect")) {
                    x.getResponseHeaders().add("Location", elsewhere);
                    send(x, 307, "");
                } else {
                    send(x, answer.equals("authorization_pending") ? 428 : 403, "{\"error\":\"" + answer + "\"}");
                }
            } else if (path.equals("/revoke")) {
                log.add("revoked " + refresh.equals(f.get("token")));
                refresh = "";
                access = "";
                send(x, revokeFails ? 400 : 200, "{}");
            } else {
                drive(x, method, path, body);
            }
        }

        private void drive(HttpExchange x, String method, String path, byte[] body) throws IOException {
            if (path.startsWith("/session/")) {
                String id = path.substring(9);
                String[] range = x.getRequestHeaders().getFirst("Content-Range").replace("bytes ", "").split("[-/]");
                ByteArrayOutputStream part = parts.get(id);
                part.write(body);
                if (part.size() < Long.parseLong(range[2])) {
                    send(x, 308, "");
                    return;
                }
                String file = "file-" + counter.incrementAndGet();
                files.put(file, sessions.remove(id));
                data.put(file, part.toByteArray());
                send(x, 200, "{\"id\":\"" + file + "\"}");
                return;
            }
            if (access.isEmpty() || !("Bearer " + access).equals(x.getRequestHeaders().getFirst("Authorization"))) {
                send(x, 401, "{\"error\":{\"message\":\"Invalid Credentials\"}}");
                return;
            }
            Map<String, String> q = pairs(x.getRequestURI().getRawQuery());
            if (path.equals("/drive/v3/about")) {
                send(x, 200, "{\"user\":{\"emailAddress\":\"owner@gmail.com\"}}");
            } else if (path.equals("/upload/drive/v3/files")) {
                Map<String, Object> meta = McpJson.parseObject(new String(body, StandardCharsets.UTF_8));
                String parent = String.valueOf(McpJson.asArray(meta.get("parents")).get(0));
                if (!files.containsKey(parent)) {
                    send(x, 404, "{\"error\":{\"message\":\"File not found: " + parent + ".\"}}");
                    return;
                }
                String id = "s" + counter.incrementAndGet();
                sessions.put(id, meta);
                parts.put(id, new ByteArrayOutputStream());
                x.getResponseHeaders().add("Location", base() + "/session/" + id);
                send(x, 200, "");
            } else if (path.equals("/drive/v3/files") && method.equals("POST")) {
                String id = "folder-" + counter.incrementAndGet();
                files.put(id, McpJson.parseObject(new String(body, StandardCharsets.UTF_8)));
                send(x, 200, "{\"id\":\"" + id + "\"}");
            } else if (path.equals("/drive/v3/files")) {
                List<Object> out = new ArrayList<>();
                for (var e : files.entrySet()) {
                    Map<String, Object> m = e.getValue();
                    boolean folder = "application/vnd.google-apps.folder".equals(m.get("mimeType"));
                    boolean hit = q.get("q").startsWith("mimeType='application/vnd.google-apps.folder'")
                            ? folder && q.get("q").contains("value='" + McpJson.asObject(m.get("appProperties")).get("dash") + "'")
                            : !folder && q.get("q").contains("'" + McpJson.asArray(m.get("parents")).get(0) + "' in parents");
                    if (hit && !Boolean.TRUE.equals(m.get("trashed"))) {
                        Map<String, Object> o = new LinkedHashMap<>();
                        o.put("id", e.getKey());
                        o.put("name", m.get("name"));
                        if (!folder) {
                            o.put("size", String.valueOf(data.get(e.getKey()).length));
                            o.put("modifiedTime", "2026-12-26T10:00:00.000Z");
                        }
                        out.add(o);
                    }
                }
                send(x, 200, McpJson.write(new LinkedHashMap<>(Map.of("files", out))));
            } else {
                String id = path.substring("/drive/v3/files/".length());
                if (!files.containsKey(id)) {
                    send(x, 404, "{\"error\":{\"message\":\"File not found: " + id + ".\"}}");
                } else if (method.equals("DELETE")) {
                    files.remove(id);
                    data.remove(id);
                    send(x, 204, "");
                } else if ("media".equals(q.get("alt"))) {
                    x.sendResponseHeaders(200, data.get(id).length);
                    x.getResponseBody().write(data.get(id));
                    x.close();
                } else {
                    send(x, 200, "{\"id\":\"" + id + "\",\"trashed\":" + Boolean.TRUE.equals(files.get(id).get("trashed")) + "}");
                }
            }
        }
    }

    // ------------------------------------------------------------------ helpers

    private static FeatureResponse call(OffsiteModule m, boolean admin, String method, String path, Map<String, String> query, Map<String, String> form) throws Exception {
        FeatureRequest request = new FeatureRequest(method, path, query, form, "", Map.of(), admin ? "root" : "viewer", "198.51.100.1", admin, null, "");
        for (FeatureModule.Route route : m.routes()) {
            if (route.path().equals(path) && route.methods().contains(method)) {
                return route.handler().handle(request);
            }
        }
        for (FeatureModule.ApiEndpoint e : m.apiEndpoints()) {
            if (e.fullPath("offsite").equals(path)) {
                return e.handler().handle(request);
            }
        }
        throw new AssertionError("no route " + path);
    }

    private static final class Setup implements AutoCloseable {
        final OffsiteServiceTest.Env env = new OffsiteServiceTest.Env();
        final FakeGoogle google = new FakeGoogle();
        final OffsiteModule module;
        final StringBuilder seen = new StringBuilder();

        Setup(boolean background) throws IOException {
            module = new OffsiteModule(h -> new OffsiteService(h, OffsiteTest.CHEAP, background ? System::currentTimeMillis : env.clock::get, null, google.client(), background), env.clock::get);
            module.onEnable(env.host);
        }

        String get(String... query) throws Exception {
            Map<String, String> q = new LinkedHashMap<>();
            for (int i = 0; i + 1 < query.length; i += 2) {
                q.put(query[i], query[i + 1]);
            }
            String html = call(module, true, "GET", "/offsite", q, Map.of()).body();
            seen.append(html);
            return html;
        }

        String details() throws Exception {
            return get("step", "details", "target", "drive");
        }

        String post(String path, String... form) throws Exception {
            // the limiter is tested elsewhere
            env.clock.addAndGet(31_000L);
            Map<String, String> f = new LinkedHashMap<>();
            for (int i = 0; i + 1 < form.length; i += 2) {
                f.put(form[i], form[i + 1]);
            }
            FeatureResponse r = call(module, true, "POST", path, Map.of(), f);
            seen.append(r.body()).append(r.headers());
            return r.body() + r.headers();
        }

        String connect() throws Exception {
            return post("/offsite/google/connect", "client_id", ID, "client_secret", SECRET, "published", "1");
        }

        String[] formFor() {
            Map<String, String> f = env.form("target", "drive", "drive_way", "google", "keep_last", "1", "enabled", "1");
            List<String> out = new ArrayList<>();
            f.forEach((k, v) -> {
                out.add(k);
                out.add(v);
            });
            return out.toArray(new String[0]);
        }

        void poll(long seconds) {
            env.clock.addAndGet(seconds * 1000L);
            module.service().googlePoll();
        }

        long asked() {
            return google.count("/token urn:ietf:params:oauth:grant-type:device_code");
        }

        String waiting() throws Exception {
            String json = call(module, true, "GET", "/api/offsite/google", Map.of(), Map.of()).body();
            seen.append(json);
            return json;
        }

        @Override
        public void close() throws IOException {
            module.onDisable();
            google.server.stop(0);
            env.close();
        }
    }

    // ------------------------------------------------------------------ tests

    private static void inputRules() throws Exception {
        check(GoogleSignIn.SCOPE.equals(SCOPE), "the sign-in asks only for the files of the app");
        check(GoogleSignIn.Hosts.GOOGLE.device().equals("https://oauth2.googleapis.com/device/code") && GoogleSignIn.Hosts.GOOGLE.token().equals("https://oauth2.googleapis.com/token")
                && GoogleSignIn.Hosts.GOOGLE.revoke().equals("https://oauth2.googleapis.com/revoke") && GoogleSignIn.Hosts.GOOGLE.api().equals("https://www.googleapis.com"), "fixed addresses of Google");
        check(!new GoogleSignIn.Client(ID, SECRET).toString().contains(SECRET), "toString hides the secret");
        try (Setup s = new Setup(false)) {
            // the overrides of the old way, which only a loopback server may use, do not reach the sign-in
            s.env.config.put("features.offsite.test.drive-api-base", "http://127.0.0.1:9");
            s.env.config.put("features.offsite.test.drive-token-url", "http://127.0.0.1:9/token");
            check(s.post("/offsite/google/connect", "client_id", ID, "client_secret", SECRET).contains("e=1") && s.google.log.isEmpty(), "without the publish tick nothing is sent");
            check(s.post("/offsite/google/connect", "client_id", "nope", "client_secret", SECRET, "published", "1").contains("e=1")
                    && s.post("/offsite/google/connect", "client_id", ID, "client_secret", "a b", "published", "1").contains("e=1") && s.google.log.isEmpty(), "malformed client is refused locally");
            for (String bad : new String[] {"http://www.google.com/device", "https://google.com.evil.test/device", "https://evil.test/google.com", "javascript:alert(1)", "https://a@www.google.com/"}) {
                s.google.page = bad;
                check(s.connect().contains("e=1") && s.waiting().equals("{\"waiting\":false}"), "a page that is not Google's is refused: " + bad);
            }
            for (FeatureModule.Route r : s.module.routes()) {
                check(!r.path().startsWith("/offsite/google/") || r.mainAdminOnly() && r.methods().equals(java.util.Set.of("POST")), "sign-in routes: main admin, POST only");
            }
            check(s.module.apiEndpoints().stream().filter(e -> e.path().equals("google")).allMatch(FeatureModule.ApiEndpoint::mainAdminOnly), "the waiting state is for the main admin");
        }
    }

    private static void flow() throws Exception {
        try (Setup s = new Setup(false)) {
            FakeGoogle g = s.google;
            String html = s.details();
            check(html.contains("Publish app") && html.contains("after 7 days") && html.contains("TVs and Limited Input devices") && html.contains("name=\"published\" value=\"1\" required"), "the guide names the publish step");
            check(s.get("step", "details", "target", "drive", "way", "service").contains("only works with Google Workspace"), "the service account stays reachable");

            // pending, the interval and slow_down
            check(!s.connect().contains("e=1") && s.waiting().equals("{\"waiting\":true}"), "a code was given");
            html = s.details();
            check(html.contains("GQVQ-JKEC") && html.contains("href=\"https://www.google.com/device\"") && !html.contains("DEVICE-CODE-SECRET") && !html.contains(SECRET), "the page shows the code and Google's page, no credential");
            check(!call(s.module, false, "GET", "/offsite", Map.of("step", "details", "target", "drive"), Map.of()).body().contains("GQVQ-JKEC"), "others do not see the code");
            check(s.connect().contains("e=1") && g.count("POST /device/code") == 1, "only one attempt at a time");
            s.poll(0);
            long before = s.asked();
            s.poll(1);
            check(s.asked() == before, "never faster than the interval");
            s.poll(5);
            check(s.asked() == before + 1, "asked again after the interval");
            g.answer = "slow_down";
            s.poll(5);
            check(s.asked() == before + 2, "slow_down received");
            s.poll(5);
            check(s.asked() == before + 2, "slow_down adds five seconds");
            s.poll(5);
            check(s.asked() == before + 3 && s.waiting().contains("true"), "and the sign-in goes on");

            // cancel, denied, expired, a redirect
            s.post("/offsite/google/cancel");
            before = s.asked();
            s.poll(60);
            check(s.waiting().contains("false") && s.asked() == before, "cancelled: nobody asks any more");
            g.answer = "access_denied";
            check(!s.post("/offsite/google/connect", "published", "1").contains("e=1"), "the stored client is used again");
            s.poll(5);
            check(s.waiting().contains("false") && s.details().contains("The sign-in was refused at Google"), "denied");
            g.answer = "authorization_pending";
            s.connect();
            before = s.asked();
            s.poll(1801);
            check(s.asked() == before && s.waiting().contains("false") && s.details().contains("The code is no longer valid"), "expired without asking");
            g.answer = "expired_token";
            s.connect();
            s.poll(5);
            check(s.details().contains("The code is no longer valid"), "expired at Google");
            FakeGoogle other = new FakeGoogle();
            try {
                g.answer = "redirect";
                g.elsewhere = other.base() + "/token";
                s.connect();
                s.poll(5);
                check(other.log.isEmpty() && s.waiting().contains("false"), "redirects are not followed");
            } finally {
                other.server.stop(0);
            }
            g.answer = "ok";
            g.scope = "openid";
            s.connect();
            s.poll(5);
            check(s.details().contains("was not ticked") && !s.module.service().store().hasSecret("drive-grant"), "without the Drive permission nothing is stored");
            g.scope = SCOPE;

            // success
            check(s.post("/offsite/save", s.formFor()).contains("Connect"), "not usable before the sign-in");
            s.connect();
            s.poll(5);
            html = s.details();
            check(html.contains("Google Drive is connected") && html.contains("owner@gmail.com"), "connected");
            String file = Files.readString(s.env.data.resolve("features/offsite/offsite-secrets.json"));
            check(!file.contains(SECRET) && !file.contains("REFRESH") && !file.contains("owner@gmail.com") && !file.contains(ID) && file.contains("drive-grant"), "stored encrypted only");

            // folder, upload, list, retention, delete
            check(!s.post("/offsite/passphrase", "passphrase", PASS, "passphrase2", PASS, "stored", "1").contains("e=1"), "passphrase");
            check(!s.post("/offsite/save", s.formFor()).contains("e=1") && "google".equals(s.env.config.get("features.offsite.drive.way")), "settings saved");
            check(!s.post("/offsite/check").contains("e=1"), "the target check works in the folder Dash made");
            check(g.files.size() == 1 && "Dash backups".equals(g.files.values().iterator().next().get("name")), "one folder, nothing else left");
            String folder = g.files.keySet().iterator().next();
            s.env.backup("2026-10-01_10-00-00-000", 1, true, -100);
            check(s.module.service().uploadNowSync("root").ok() && g.data.size() == 1, "upload");
            check(new String(g.data.values().iterator().next(), 0, 8, StandardCharsets.ISO_8859_1).startsWith("DASHENC1"), "encrypted before it leaves");
            check(Boolean.TRUE.equals(s.module.service().testNowSync("root").get("pass")), "restore test: list and download");
            s.env.backup("2026-10-02_10-00-00-000", 2, true, 0);
            check(s.module.service().uploadNowSync("root").ok() && g.data.size() == 1 && g.count("POST /drive/v3/files") == 1, "the older copy is deleted, the folder is used again");

            // a token that ran out or was refused is replaced; a deleted folder is made again
            long renewals = g.count("/token refresh_token");
            s.env.clock.addAndGet(3_600_000L);
            check(!s.post("/offsite/check").contains("e=1") && g.count("/token refresh_token") == renewals + 1, "renewed after an hour");
            g.access = "ACCESS-SECRET-OTHER";
            check(!s.post("/offsite/check").contains("e=1") && g.count("/token refresh_token") == renewals + 2, "a refused token is replaced once");
            g.files.get(folder).put("trashed", true);
            check(!s.post("/offsite/check").contains("e=1") && g.count("POST /drive/v3/files") == 2, "a folder in the bin is not used");

            // Google ended the permission
            String good = g.refresh;
            g.refresh = "";
            s.env.clock.addAndGet(3_600_000L);
            s.env.backup("2026-10-03_10-00-00-000", 3, true, 10);
            check(!s.module.service().uploadNowSync("root").ok(), "the upload fails");
            check(String.valueOf(s.module.service().status().get("problem")).contains("Connect Google Drive again") && s.get().contains("Connect again"), "the overview says what to do");
            check(s.details().contains("Google has ended the connection"), "and so does the guide");
            check(s.env.notes.stream().anyMatch(n -> n.contains("invalid_grant")), "the staff was told");
            renewals = g.count("/token refresh_token");
            s.env.clock.addAndGet(3_600_000L);
            s.module.service().tick();
            check(g.count("/token refresh_token") == renewals, "a dead permission is not tried again and again");
            check(!s.post("/offsite/google/connect", "published", "1").contains("e=1"), "one click to connect again");
            s.poll(5);
            check(!g.refresh.equals(good) && String.valueOf(s.module.service().status().get("problem")).isEmpty(), "connected again");
            int copies = g.data.size();
            s.env.clock.addAndGet(6 * 3_600_000L);
            s.module.service().tick();
            check(g.data.values().size() >= copies && Boolean.TRUE.equals(((Map<?, ?>) s.module.service().status().get("lastUpload")).get("ok")), "the waiting backup was sent by itself");

            // a failed new attempt leaves the working connection alone
            g.answer = "access_denied";
            s.connect();
            s.poll(5);
            check(!s.post("/offsite/check").contains("e=1"), "still connected after a refused attempt");

            // disconnect
            s.post("/offsite/google/disconnect");
            check(g.count("revoked true") == 1 && !s.module.service().store().hasSecret("drive-grant") && !s.module.service().store().hasSecret("drive-client")
                    && !Boolean.parseBoolean(String.valueOf(s.env.config.get("features.offsite.enabled"))), "disconnect revokes, forgets and switches off");
            check(s.post("/offsite/check").contains("e=1"), "no access afterwards");
            g.answer = "ok";
            s.connect();
            s.poll(5);
            g.revokeFails = true;
            check(s.post("/offsite/google/disconnect").contains("did+not+confirm") && !s.module.service().store().hasSecret("drive-grant"), "forgotten here even when Google does not answer");

            // nothing secret anywhere
            s.seen.append(s.get()).append(McpJson.write(s.module.service().status())).append(s.module.service().statusLines());
            for (String part : new String[] {s.seen.toString(), s.env.everythingSaid(), s.env.config.toString(), Files.readString(s.env.data.resolve("features/offsite/offsite-state.json"))}) {
                for (String secret : new String[] {SECRET, "DEVICE-CODE-SECRET", "REFRESH-SECRET", "ACCESS-SECRET", PASS}) {
                    check(!part.contains(secret), "a credential is visible: " + secret);
                }
            }
            check(!s.env.everythingSaid().contains("owner@gmail.com") && !s.env.everythingSaid().contains("GQVQ"), "neither account nor code in the audit log");
            check(s.env.audit.stream().anyMatch(a -> a.startsWith("OFFSITE_GOOGLE_CONNECTED|")) && s.env.audit.stream().anyMatch(a -> a.startsWith("OFFSITE_GOOGLE_DISCONNECTED|")), "audited");
        }
    }

    /** The own thread finds the answer without anybody looking at the page. */
    private static void background() throws Exception {
        try (Setup s = new Setup(true)) {
            s.google.interval = 1;
            s.google.answer = "ok";
            s.connect();
            for (int i = 0; i < 60 && s.waiting().contains("true"); i++) {
                Thread.sleep(100);
            }
            check(s.details().contains("Google Drive is connected"), "connected in the background");
        }
    }
}
