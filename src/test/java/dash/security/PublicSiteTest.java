package dash.security;

import dash.community.AppealsModule;
import dash.community.CommunityPlatform;
import dash.community.MojangClient;
import dash.community.PublicUi;
import dash.community.StatusModule;
import dash.community.WhitelistApplyModule;
import dash.feature.FeatureResponse;
import dash.feature.PublicSite;
import dash.security.CommunityTest.Env;
import dash.security.CommunityTest.Reply;

import java.net.ServerSocket;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicLong;

/**
 * The public website listener: its own port that serves only the public pages and a landing page, live path changes,
 * refused paths, off by default, same limits as the panel. Runs the production gate over a fake panel (see CommunityTest.Env).
 */
public final class PublicSiteTest {
    private static final String S = "PublicSiteTest";

    private PublicSiteTest() {
    }

    public static void main(String[] args) throws Exception {
        run();
    }

    public static void run() throws Exception {
        defaultsAndPanelPort();
        publicPortAndLivePaths();
        System.out.println("PublicSiteTest: all checks passed");
    }

    private static void ok(boolean condition, String message) {
        OpsTestKit.check(S, condition, message);
    }

    private static int freePort() throws Exception {
        try (ServerSocket socket = new ServerSocket(0, 50, java.net.InetAddress.getByName("127.0.0.1"))) {
            return socket.getLocalPort();
        }
    }

    private static Env env(AtomicLong now) throws Exception {
        CommunityTest.Plat plat = new CommunityTest.Plat();
        StatusModule status = new StatusModule(now::get, () -> plat);
        WhitelistApplyModule apply = new WhitelistApplyModule(now::get, () -> plat, name -> new MojangClient.Lookup(MojangClient.Kind.NOT_FOUND, name, ""), 4_000);
        AppealsModule appeal = new AppealsModule(now::get, () -> plat, 4_000);
        return new Env(List.of(() -> status, () -> apply, () -> appeal));
    }

    private static Reply get(HttpClient client, int port, String path, String ip) throws Exception {
        HttpRequest.Builder request = HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + port + path)).timeout(java.time.Duration.ofSeconds(10));
        request.header("X-Test-Ip", ip == null ? "203.0.113.9" : ip);
        HttpResponse<String> response = client.send(request.GET().build(), HttpResponse.BodyHandlers.ofString());
        return new Reply(response.statusCode(), response.body(), response.headers());
    }

    private static Reply post(HttpClient client, int port, String path, String body) throws Exception {
        HttpRequest request = HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + port + path)).timeout(java.time.Duration.ofSeconds(10))
                .header("Content-Type", "application/x-www-form-urlencoded").header("X-Test-Ip", "203.0.113.9")
                .POST(HttpRequest.BodyPublishers.ofString(body)).build();
        HttpResponse<String> response = client.send(request, HttpResponse.BodyHandlers.ofString());
        return new Reply(response.statusCode(), response.body(), response.headers());
    }

    /** Public site off: nothing changes, the panel port serves the public pages under their default paths. */
    private static void defaultsAndPanelPort() throws Exception {
        AtomicLong now = new AtomicLong(1_700_000_000_000L);
        try (Env env = env(now)) {
            PublicSite site = PublicSite.of(env.host.host);
            ok(site != null && !site.settings().enabled() && site.boundPort() < 0, "public site is off by default and nothing listens");
            ok(site.servedOnPanel(), "site off: the panel serves the public pages (old behaviour)");
            ok(site.apply().isEmpty() && site.boundPort() < 0, "apply() with the site off starts nothing");
            env.host.config.put("features.whitelist-apply.enabled", true);
            ok(env.get("/apply", null).status() == 200, "old behaviour: /apply on the panel port");
            ok(env.get("/apply", null).body().contains("name=\"name\""), "form is served");
        }
    }

    private static void publicPortAndLivePaths() throws Exception {
        AtomicLong now = new AtomicLong(1_700_000_000_000L);
        HttpClient client = HttpClient.newBuilder().followRedirects(HttpClient.Redirect.NEVER).build();
        try (Env env = env(now)) {
            env.host.config.put("features.whitelist-apply.enabled", true);
            env.host.config.put("features.ban-appeals.enabled", true);
            env.host.config.put("features.community-status.enabled", true);
            PublicSite site = PublicSite.of(env.host.host);
            int port = freePort();
            // refused settings write nothing
            PublicSite.Result bad = site.save(true, "80", "127.0.0.1", false, "T", "", "", Map.of());
            ok(!bad.ok() && !site.settings().enabled(), "port below 1024 refused");
            ok(!site.save(true, "x", "127.0.0.1", false, "T", "", "", Map.of()).ok(), "port must be a number");
            ok(!site.save(true, Integer.toString(port), "not an ip!", false, "T", "", "", Map.of()).ok(), "bind must be an address");
            ok(!site.save(true, Integer.toString(port), "127.0.0.1", false, "T", "", "javascript:alert(1)", Map.of()).ok(), "base url must be http(s)");
            ok(!site.save(true, Integer.toString(port), "127.0.0.1", false, "T", "", "https://u:p@host.example", Map.of()).ok(), "base url without credentials");
            // collisions and reserved paths
            String apply = "whitelist-apply|path";
            String appeal = "ban-appeals|path";
            String status = "community-status|path";
            for (String reserved : List.of("/login", "/api", "/console", "/settings", "/assets", "/mcp", "/status", "/sso", "/community-status", "/ban-appeals", "/whitelist-applications")) {
                PublicSite.Result r = site.save(true, Integer.toString(port), "127.0.0.1", false, "T", "", "", Map.of(apply, reserved));
                ok(!r.ok(), "refused: " + reserved + " -> " + r.message());
            }
            ok(!site.save(true, Integer.toString(port), "127.0.0.1", false, "T", "", "", Map.of(apply, "/a/b")).ok(), "single segment only");
            ok(!site.save(true, Integer.toString(port), "127.0.0.1", false, "T", "", "", Map.of(apply, "/Upper Case")).ok(), "safe characters only");
            ok(!site.save(true, Integer.toString(port), "127.0.0.1", false, "T", "", "", Map.of(apply, "/same", appeal, "/same")).ok(), "two pages cannot share a path");
            ok(!site.save(true, Integer.toString(port), "127.0.0.1", false, "T", "", "", Map.of(appeal, "/status")).ok(), "only the status page may take /status");
            ok(!site.settings().enabled() && env.host.config.get("features.whitelist-apply.path") == null, "nothing was written by refused saves");
            ok(site.boundPort() < 0, "nothing listens after refused saves");
            // a valid save starts the listener live
            PublicSite.Result good = site.save(true, Integer.toString(port), "127.0.0.1", false, "My <b>Server</b>", "Welcome <i>home</i>", "https://paper.example.de/",
                    Map.of(apply, "whitelist", appeal, "/appeal", status, ""));
            ok(good.ok(), "valid save: " + good.message());
            ok(site.boundPort() == port, "listener started live on " + port + ": " + site.boundPort() + " " + site.lastError());
            ok("https://paper.example.de".equals(site.settings().baseUrl()), "base url cleaned");
            ok(!site.servedOnPanel(), "site on: panel port no longer serves the public pages");
            // public port: landing, pages, assets
            Reply landing = get(client, port, "/", null);
            ok(landing.status() == 200 && landing.body().contains("href=\"/whitelist\"") && landing.body().contains("href=\"/appeal\"") && landing.body().contains("href=\"/status\""),
                    "landing lists the enabled pages: " + landing.status());
            ok(landing.body().contains("My &lt;b&gt;Server&lt;/b&gt;") && !landing.body().contains("My <b>Server") && landing.body().contains("Welcome &lt;i&gt;home&lt;/i&gt;"), "title and tagline escaped");
            ok(landing.body().contains("- My &lt;b&gt;Server&lt;/b&gt;</title>"), "browser tab carries the site title");
            ok(landing.header("Set-Cookie") == null, "no cookie on the landing page");
            ok(!landing.body().contains("/community-status") && !landing.body().contains("/login") && !landing.body().contains("/settings"), "landing has no admin links");
            Reply form = get(client, port, "/whitelist", null);
            ok(form.status() == 200 && form.body().contains("name=\"name\"") && form.body().contains("action=\"/whitelist\""), "whitelist form on the new path");
            ok(form.header("Set-Cookie") == null && "no-store".equals(form.header("Cache-Control")), "form: no cookie, not cached");
            ok(get(client, port, "/apply", null).status() == 404, "the old default path is gone on the public port");
            ok(get(client, port, "/appeal", null).status() == 200, "appeal page");
            Reply stat = get(client, port, "/status", null);
            ok(stat.status() == 200 && stat.body().contains("href=\"https://paper.example.de/status.json\""), "status links use the public base url: " + stat.status());
            ok(get(client, port, "/status.json", null).status() == 200, "status.json on the public port");
            // everything of the panel is 404 there
            for (String path : List.of("/login", "/console", "/players", "/settings", "/users", "/api/stats", "/api/health", "/api/ping", "/mcp", "/community-status",
                    "/ban-appeals", "/whitelist-applications", "/audit", "/permissions", "/sso", "/webauthn", "/action", "/assets/secret.js", "/assets/dash-m3-x.css",
                    "/assets/i18n/../../etc", "/status/../login", "/robots.txt", "/favicon.ico", "/security", "/report", "//login", "/whitelist/../login")) {
                Reply r = get(client, port, path, null);
                // newer JDKs refuse a path that starts with // themselves (400), before the panel sees it
                boolean refused = r.status() == 404 || r.status() == 400 && path.startsWith("//");
                ok(refused && !r.body().toLowerCase().contains("dash admin"), "public port: " + path + " -> " + r.status());
            }
            ok(post(client, port, "/login", "username=a&password=b").status() == 404, "POST /login is 404");
            ok(post(client, port, "/action", "action=logout").status() == 404, "POST /action is 404");
            ok(post(client, port, "/", "a=b").status() == 404, "POST / is 404");
            // the panel port does not serve the public pages now (falls to the core), the core status page still answers
            ok(env.get("/whitelist", null).body().equals("core dashboard"), "panel port: public page not served while the site is on");
            ok(env.get("/status", null).body().equals("core status page"), "panel port: the core status page continues");
            // body limit and honeypot rules still apply on the public port
            ok(post(client, port, "/whitelist", "x=" + "a".repeat(30_000)).status() == 413, "body limit on the public port");
            ok(post(client, port, "/whitelist", "name=Alice").status() == 400, "form token still required on the public port");
            // live path change: no restart, no new listener
            PublicSite.Result moved = site.save(true, Integer.toString(port), "127.0.0.1", false, "T", "", "", Map.of(apply, "/join", appeal, "/unban", status, "/server-status"));
            ok(moved.ok() && site.boundPort() == port, "paths changed live: " + moved.message());
            ok(get(client, port, "/join", null).status() == 200 && get(client, port, "/whitelist", null).status() == 404, "whitelist moved live");
            ok(get(client, port, "/unban", null).status() == 200 && get(client, port, "/appeal", null).status() == 404, "appeal moved live");
            Reply moved2 = get(client, port, "/server-status", null);
            ok(moved2.status() == 200 && get(client, port, "/server-status.json", null).status() == 200 && get(client, port, "/status", null).status() == 404, "status moved live with its json");
            ok(get(client, port, "/join", null).body().contains("action=\"/join\""), "form posts to the new path");
            Reply landing2 = get(client, port, "/", null);
            ok(landing2.body().contains("href=\"/join\"") && landing2.body().contains("href=\"/unban\"") && landing2.body().contains("href=\"/server-status\""), "landing follows the paths");
            // a disabled page is not listed and 404
            env.host.config.put("features.ban-appeals.enabled", false);
            ok(get(client, port, "/unban", null).status() == 404 && !get(client, port, "/", null).body().contains("/unban"), "a switched-off page is neither served nor listed");
            // back to defaults: empty path = default
            ok(site.save(true, Integer.toString(port), "127.0.0.1", false, "", "", "", Map.of(apply, "", appeal, "", status, "")).ok(), "reset to defaults");
            ok(get(client, port, "/apply", null).status() == 200, "default path again");
            // per-address limit applies on the public port (240 / minute)
            int limited = 0;
            for (int i = 0; i < 260; i++) {
                if (get(client, port, "/apply", "198.51.100.77").status() == 429) {
                    limited++;
                }
            }
            ok(limited >= 15, "per-address limit on the public port: " + limited);
            ok(get(client, port, "/apply", "198.51.100.78").status() == 200, "other addresses are not affected");
            // port conflict is reported, the old listener goes
            try (ServerSocket taken = new ServerSocket(0, 50, java.net.InetAddress.getByName("127.0.0.1"))) {
                PublicSite.Result clash = site.save(true, Integer.toString(taken.getLocalPort()), "127.0.0.1", false, "", "", "", Map.of());
                ok(clash.ok() && clash.message().contains("could not start") && site.boundPort() < 0, "a port in use is reported: " + clash.message());
            }
            // switch off: listener stops, the panel serves the pages again
            ok(site.save(false, Integer.toString(port), "127.0.0.1", false, "", "", "", Map.of()).ok(), "switched off");
            ok(site.boundPort() < 0 && site.servedOnPanel(), "off again: nothing listens, panel serves the pages");
            try {
                get(client, port, "/apply", null);
                ok(false, "the port is closed after switching off");
            } catch (java.io.IOException expected) {
                ok(true, "closed");
            }
            ok(env.get("/apply", null).status() == 200, "panel port serves /apply again");
            // off and on again with the same port starts the listener again
            ok(site.save(true, Integer.toString(port), "127.0.0.1", false, "", "", "", Map.of()).ok() && site.boundPort() == port, "on again with the same port");
            ok(site.save(false, Integer.toString(port), "127.0.0.1", false, "", "", "", Map.of()).ok() && site.boundPort() < 0, "off again");
            // also-on-panel keeps both
            ok(site.save(true, Integer.toString(port), "127.0.0.1", true, "", "", "", Map.of()).ok() && site.servedOnPanel(), "also-on-panel");
            ok(get(client, port, "/apply", null).status() == 200 && env.get("/apply", null).status() == 200, "both ports serve the pages");
            // staff route
            FeatureResponse saved = OpsTestKit.call(new StatusModule(now::get, () -> new CommunityTest.Plat()), "POST", "/community-status/site", Map.of(),
                    Map.of("site_port", Integer.toString(port), "site_bind", "127.0.0.1", "site_title", "Staff", "path_whitelist_apply_path", "/via-form"));
            ok(saved.body().startsWith("/community-status?t="), "staff route answers with a banner: " + saved.body());
            site.stop();
            ok(site.boundPort() < 0, "stop() closes the listener");
            PublicUi.setBrand("");
        }
    }
}
