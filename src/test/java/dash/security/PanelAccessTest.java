package dash.security;

import com.sun.net.httpserver.HttpServer;
import dash.access.Cidr;
import dash.access.PanelAccess;
import dash.access.PanelAccessFilter;
import dash.access.PanelAccessModule;
import dash.feature.FeatureHost;
import dash.feature.FeatureModule;
import dash.feature.FeatureRequest;
import dash.feature.FeatureResponse;

import java.io.InputStream;
import java.lang.reflect.Proxy;
import java.net.HttpURLConnection;
import java.net.InetSocketAddress;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.atomic.AtomicReference;

/**
 * Wave 2 / H3, part 1: CIDR matching (IPv4, IPv6, mapped, edge masks, malformed input), client address behind proxies
 * (trusted-proxy list, spoofed headers from untrusted peers), the allow-list decisions (exemptions, rate-limited audit),
 * the filter on a real HTTP server (blocked before the handler) and the settings page's lock-out rule.
 */
final class PanelAccessTest {
    private PanelAccessTest() {
    }

    static void run() throws Exception {
        cidr();
        clientIp();
        decisions();
        auditRateLimit();
        filter();
        module();
        System.out.println("PanelAccessTest: all checks passed");
    }

    private static void cidr() {
        Cidr net24 = Cidr.parse("203.0.113.77/24");
        check(net24.toString().equals("203.0.113.0/24"), "network bits are masked: " + net24);
        check(net24.contains("203.0.113.0") && net24.contains("203.0.113.255") && !net24.contains("203.0.114.1"), "IPv4 /24");
        check(Cidr.parse("0.0.0.0/0").contains("8.8.8.8") && Cidr.parse("0.0.0.0/0").contains("255.255.255.255"), "/0 matches every IPv4");
        check(!Cidr.parse("0.0.0.0/0").contains("2001:db8::1"), "IPv4 /0 does not match IPv6");
        check(Cidr.parse("198.51.100.7/32").contains("198.51.100.7") && !Cidr.parse("198.51.100.7/32").contains("198.51.100.8"), "/32 is one address");
        check(Cidr.parse("198.51.100.7").toString().equals("198.51.100.7/32"), "bare address = /32");
        check(Cidr.parse("10.1.2.3/7").contains("11.255.0.1") && !Cidr.parse("10.1.2.3/7").contains("12.0.0.1"), "odd prefix /7");
        Cidr v6 = Cidr.parse("2001:db8:abcd::/48");
        check(v6.contains("2001:db8:abcd:1::5") && !v6.contains("2001:db8:abce::1"), "IPv6 /48");
        check(v6.toString().equals("2001:db8:abcd::/48"), "IPv6 printed compressed: " + v6);
        check(Cidr.parse("::/0").contains("2001:db8::1") && Cidr.parse("::/0").contains("::1") && !Cidr.parse("::/0").contains("1.2.3.4"), "IPv6 /0");
        check(Cidr.parse("2001:db8::1/128").contains("2001:0db8:0:0:0:0:0:1") && !Cidr.parse("2001:db8::1/128").contains("2001:db8::2"), "/128 is one address");
        check(Cidr.parse("2001:db8::1").prefix() == 128, "bare IPv6 = /128");
        check(Cidr.parse("::1").contains("[::1]") && Cidr.parse("fe80::/10").contains("fe80::1%eth0"), "brackets and zone ids");
        check(Cidr.parse("192.0.2.0/24").contains("::ffff:192.0.2.9"), "IPv4-mapped address matches the IPv4 rule");
        check(Cidr.parse("::ffff:192.0.2.0/120").toString().equals("192.0.2.0/24"), "mapped rule becomes IPv4");
        check(Cidr.parse("::ffff:192.0.2.5").contains("192.0.2.5"), "mapped single address");
        for (String bad : new String[] {"", "   ", "1.2.3", "256.1.1.1", "1.2.3.4/33", "1.2.3.4/-1", "1.2.3.4/abc", "1.2.3.4/", "2001:db8::/129",
                "example.org", "localhost", "1.2.3.4.5", "2001:::1", "gggg::1", "1.2.3.4/24/8", "x".repeat(200)}) {
            try {
                Cidr.parse(bad);
                throw new AssertionError("PanelAccessTest: malformed input accepted: " + bad);
            } catch (IllegalArgumentException expected) {
                check(expected.getMessage() != null && expected.getMessage().length() < 200, "short message for " + bad.length());
            }
        }
        check(!Cidr.parse("10.0.0.0/8").contains(null) && !Cidr.parse("10.0.0.0/8").contains("not-an-ip") && !Cidr.parse("10.0.0.0/8").contains("10.0.0"), "garbage never matches");
        List<String> errors = new ArrayList<>();
        List<Cidr> list = Cidr.parseList("10.0.0.0/8, 192.168.1.1\n# office\n2001:db8::/32 # v6\nbogus;10.0.0.0/8", errors);
        check(list.size() == 3 && errors.size() == 1 && errors.get(0).contains("bogus"), "list: separators, comments, duplicates, errors " + list + errors);
    }

    private static Map<String, String> headers(String... kv) {
        Map<String, String> m = new java.util.TreeMap<>(String.CASE_INSENSITIVE_ORDER);
        for (int i = 0; i + 1 < kv.length; i += 2) {
            m.put(kv[i], kv[i + 1]);
        }
        return m;
    }

    private static String resolve(String peer, Map<String, String> h, ClientIp.Mode mode, String trusted) {
        List<Cidr> list = Cidr.parseList(trusted, null);
        return ClientIp.resolve(peer, h::get, mode,
                list.isEmpty() ? ClientIp::isTrustedProxy : ip -> Cidr.anyContains(list, ip));
    }

    private static void clientIp() {
        Map<String, String> spoof = headers("X-Forwarded-For", "203.0.113.9", "X-Real-IP", "203.0.113.10", "CF-Connecting-IP", "203.0.113.11");
        check(resolve("198.51.100.20", spoof, ClientIp.Mode.AUTO, "").equals("198.51.100.20"), "headers from an untrusted public peer are ignored (default rule)");
        check(resolve("198.51.100.20", spoof, ClientIp.Mode.AUTO, "10.0.0.0/8").equals("198.51.100.20"), "headers from a peer outside the trusted list are ignored");
        check(resolve("127.0.0.1", spoof, ClientIp.Mode.AUTO, "10.0.0.5").equals("127.0.0.1"), "loopback is not trusted when a list is configured without it");
        check(resolve("127.0.0.1", headers("X-Forwarded-For", "203.0.113.9"), ClientIp.Mode.AUTO, "").equals("203.0.113.9"), "default rule: loopback proxy is believed");
        check(resolve("10.0.0.5", headers("X-Forwarded-For", "203.0.113.9"), ClientIp.Mode.AUTO, "10.0.0.5").equals("203.0.113.9"), "trusted proxy: forwarded address");
        check(resolve("127.0.0.1", headers("X-Forwarded-For", "198.51.100.7", "CF-Connecting-IP", "203.0.113.11"), ClientIp.Mode.AUTO, "").equals("198.51.100.7"), "spoofed CF-Connecting-IP through a non-Cloudflare proxy is ignored");
        check(resolve("127.0.0.1", headers("X-Forwarded-For", "203.0.113.50, 162.158.1.2", "CF-Connecting-IP", "203.0.113.50"), ClientIp.Mode.AUTO, "").equals("203.0.113.50"), "CF-Connecting-IP is believed when the hop is a Cloudflare edge");
        check(resolve("127.0.0.1", headers("CF-Connecting-IP", "203.0.113.11"), ClientIp.Mode.AUTO, "").equals("203.0.113.11"), "local cloudflared tunnel without XFF keeps CF-Connecting-IP");
        check(ClientIp.bucket("2001:db8:1:2:aaaa::1").equals(ClientIp.bucket("2001:db8:1:2:bbbb::9")), "IPv6 addresses of one /64 share a limiter bucket");
        check(!ClientIp.bucket("2001:db8:1:2::1").equals(ClientIp.bucket("2001:db8:1:3::1")), "different /64 get different buckets");
        check(ClientIp.bucket("203.0.113.9").equals("203.0.113.9") && ClientIp.bucket("ns:name").equals("ns:name"), "IPv4 and non-addresses unchanged");
        // a client sends its own XFF; the trusted proxy appends the real peer: right to left, skip trusted proxies
        check(resolve("10.0.0.5", headers("X-Forwarded-For", "1.1.1.1, 203.0.113.9, 10.0.0.6"), ClientIp.Mode.AUTO, "10.0.0.0/24").equals("203.0.113.9"),
                "chain walked right to left, spoofed left part ignored");
        check(resolve("10.0.0.5", headers("X-Forwarded-For", "10.0.0.7, 10.0.0.6"), ClientIp.Mode.AUTO, "10.0.0.0/24").equals("10.0.0.7"), "all trusted: left-most");
        check(resolve("10.0.0.5", headers("X-Real-IP", "203.0.113.4"), ClientIp.Mode.AUTO, "10.0.0.5").equals("203.0.113.4"), "X-Real-IP from a trusted proxy");
        check(resolve("10.0.0.5", headers("X-Forwarded-For", "garbage, <script>"), ClientIp.Mode.AUTO, "10.0.0.5").equals("10.0.0.5"), "garbage XFF falls back to the peer");
        check(resolve("10.0.0.5", headers("X-Forwarded-For", "[2001:db8::7]:443"), ClientIp.Mode.AUTO, "10.0.0.5").equals("2001:db8::7"), "IPv6 with port in XFF");
        check(resolve("2001:db8::1", headers("X-Forwarded-For", "203.0.113.9"), ClientIp.Mode.AUTO, "2001:db8::/64").equals("203.0.113.9"), "IPv6 trusted proxy");
        check(resolve("10.0.0.5", headers("X-Forwarded-For", "203.0.113.9"), ClientIp.Mode.DIRECT, "10.0.0.5").equals("10.0.0.5"), "direct mode ignores headers");
        check(resolve("::ffff:127.0.0.1", headers(), ClientIp.Mode.AUTO, "").equals("127.0.0.1"), "mapped peer cleaned");
    }

    private static final class MemStore implements PanelAccess.Store {
        PanelAccess.Settings saved;
        int saves;

        MemStore(PanelAccess.Settings initial) {
            saved = initial;
        }

        @Override
        public PanelAccess.Settings load() {
            return saved;
        }

        @Override
        public void save(PanelAccess.Settings settings) {
            saved = settings;
            saves++;
        }
    }

    private static void decisions() throws Exception {
        MemStore store = new MemStore(PanelAccess.Settings.off());
        List<String> audit = new ArrayList<>();
        PanelAccess access = new PanelAccess(store, (a, d, i) -> audit.add(a + "|" + d), () -> 0L);
        Map<String, String> none = headers();
        check(access.decide("198.51.100.1", none::get, "/", ClientIp.Mode.AUTO).allowed(), "off by default: everybody");
        try {
            access.apply(new PanelAccess.Settings(true, "", ""));
            throw new AssertionError("PanelAccessTest: empty list switched on");
        } catch (IllegalArgumentException expected) {
            check(store.saves == 0 && !access.enabled(), "empty list refused, nothing stored");
        }
        try {
            access.apply(new PanelAccess.Settings(true, "10.0.0.0/8\nnope", ""));
            throw new AssertionError("PanelAccessTest: bad entry accepted");
        } catch (IllegalArgumentException expected) {
            check(expected.getMessage().contains("nope") && !access.enabled(), "bad entry refused");
        }
        access.apply(new PanelAccess.Settings(true, "127.0.0.1/32\n2001:db8::/32", "10.9.0.0/16"));
        check(store.saves == 1 && store.saved.enabled(), "stored");
        check(access.decide("127.0.0.1", none::get, "/console", ClientIp.Mode.AUTO).allowed(), "listed address allowed");
        check(access.decide("2001:db8::77", none::get, "/", ClientIp.Mode.AUTO).allowed(), "listed IPv6 network allowed");
        PanelAccess.Decision blocked = access.decide("198.51.100.1", none::get, "/login", ClientIp.Mode.AUTO);
        check(!blocked.allowed() && blocked.clientIp().equals("198.51.100.1"), "unlisted address blocked");
        // spoofing: a public client claims to be 127.0.0.1
        Map<String, String> claim = headers("X-Forwarded-For", "127.0.0.1", "X-Real-IP", "127.0.0.1");
        check(!access.decide("198.51.100.1", claim::get, "/", ClientIp.Mode.AUTO).allowed(), "spoofed X-Forwarded-For from an untrusted peer does not open the door");
        // ... while a trusted proxy's header counts
        check(access.decide("10.9.1.1", headers("X-Forwarded-For", "127.0.0.1")::get, "/", ClientIp.Mode.AUTO).allowed(), "trusted proxy forwards a listed address");
        check(!access.decide("10.9.1.1", headers("X-Forwarded-For", "198.51.100.1")::get, "/", ClientIp.Mode.AUTO).allowed(), "trusted proxy forwards an unlisted address");
        // loopback exemption: only health/bridge paths, only direct, only without forwarding headers
        access.apply(new PanelAccess.Settings(true, "203.0.113.0/24", ""));
        PanelAccess.Decision health = access.decide("127.0.0.1", none::get, "/api/health", ClientIp.Mode.AUTO);
        check(health.allowed() && health.exempt(), "local health probe passes");
        check(access.decide("::1", none::get, "/api/bridge/console", ClientIp.Mode.AUTO).allowed(), "local bridge call passes (IPv6 loopback)");
        check(!access.decide("127.0.0.1", none::get, "/", ClientIp.Mode.AUTO).allowed(), "loopback is not exempt for panel pages");
        check(!access.decide("127.0.0.1", none::get, "/api/v1/status", ClientIp.Mode.AUTO).allowed() && !access.decide("127.0.0.1", none::get, "/mcp", ClientIp.Mode.AUTO).allowed(),
                "nor for the API and MCP");
        check(!access.decide("127.0.0.1", headers("X-Forwarded-For", "198.51.100.1")::get, "/api/health", ClientIp.Mode.AUTO).allowed(), "proxied request is not exempt");
        check(!access.decide("198.51.100.1", none::get, "/api/health", ClientIp.Mode.AUTO).allowed(), "remote health probe blocked");
        check(!access.decide("127.0.0.1", none::get, "/api/healthx", ClientIp.Mode.AUTO).allowed(), "exact paths only");
        // emergency off keeps the list
        check(access.disable() && !access.enabled() && store.saved.entries().contains("203.0.113.0/24"), "disable keeps the list");
        check(!access.disable(), "second disable reports already off");
        check(access.decide("198.51.100.1", none::get, "/", ClientIp.Mode.AUTO).allowed(), "off again: everybody");
        // reloading from the store
        PanelAccess reloaded = new PanelAccess(store, null, null);
        check(!reloaded.enabled() && reloaded.allowList().size() == 1, "state comes back from the store");
        // preview
        PanelAccess.Settings proposal = new PanelAccess.Settings(true, "203.0.113.0/24", "");
        PanelAccess.Preview p = PanelAccess.preview(proposal, new PanelAccess.Peer("198.51.100.1", Map.of()), ClientIp.Mode.AUTO);
        check(!p.allowed() && p.clientIp().equals("198.51.100.1"), "preview: would be locked out");
        p = PanelAccess.preview(proposal, new PanelAccess.Peer("127.0.0.1", Map.of("X-Forwarded-For", "203.0.113.5")), ClientIp.Mode.AUTO);
        check(p.allowed() && p.matchedRule().equals("203.0.113.0/24"), "preview with default proxies honours a loopback proxy");
        p = PanelAccess.preview(new PanelAccess.Settings(true, "203.0.113.0/24", "10.0.0.1"), new PanelAccess.Peer("127.0.0.1", Map.of("X-Forwarded-For", "203.0.113.5")), ClientIp.Mode.AUTO);
        check(!p.allowed() && p.clientIp().equals("127.0.0.1"), "preview uses the proposed trusted proxies");
        check(access.describe().contains("off"), "describe");
    }

    private static void auditRateLimit() {
        AtomicLong clock = new AtomicLong(1_000_000);
        List<String> audit = new ArrayList<>();
        PanelAccess access = new PanelAccess(new MemStore(PanelAccess.Settings.off()), (a, d, i) -> audit.add(a + "|" + d), clock::get);
        for (int i = 0; i < 1000; i++) {
            access.recordBlocked("198.51.100.1", "/login");
        }
        check(audit.size() == 1 && audit.get(0).startsWith("IP_BLOCKED|ip=198.51.100.1 path=/login"), "one entry per address for a flood");
        for (int i = 0; i < 500; i++) {
            access.recordBlocked("203.0.113." + (i % 250), "/x");
        }
        check(audit.size() == 20, "at most 20 per minute overall: " + audit.size());
        clock.addAndGet(11 * 60_000L);
        access.recordBlocked("198.51.100.1", "/login\nINJECTED");
        String last = audit.get(audit.size() - 1);
        check(last.contains("suppressed_since_last=") && !last.contains("\n"), "after the window: one entry with the suppressed count, path sanitised: " + last);
        PanelAccess failing = new PanelAccess(null, (a, d, i) -> {
            throw new IllegalStateException("audit down");
        }, null);
        failing.recordBlocked("198.51.100.1", "/");
    }

    private static String body(HttpURLConnection c) throws Exception {
        InputStream in = c.getResponseCode() >= 400 ? c.getErrorStream() : c.getInputStream();
        return in == null ? "" : new String(in.readAllBytes(), StandardCharsets.UTF_8);
    }

    private static void filter() throws Exception {
        MemStore store = new MemStore(PanelAccess.Settings.off());
        List<String> audit = new ArrayList<>();
        PanelAccess access = new PanelAccess(store, (a, d, i) -> audit.add(a + "|" + d), null);
        PanelAccess.Holder.install(access);
        AtomicInteger handled = new AtomicInteger();
        AtomicReference<PanelAccess.Peer> seenPeer = new AtomicReference<>();
        HttpServer server = PanelAccessFilter.guard(HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0), () -> ClientIp.Mode.AUTO);
        try {
            server.createContext("/", ex -> {
                handled.incrementAndGet();
                seenPeer.set(PanelAccess.currentPeer());
                byte[] ok = "ok".getBytes(StandardCharsets.UTF_8);
                ex.sendResponseHeaders(200, ok.length);
                ex.getResponseBody().write(ok);
                ex.close();
            });
            server.createContext("/api/health", ex -> {
                handled.incrementAndGet();
                ex.sendResponseHeaders(204, -1);
                ex.close();
            });
            server.start();
            String base = "http://127.0.0.1:" + server.getAddress().getPort();
            HttpURLConnection c = (HttpURLConnection) URI.create(base + "/console").toURL().openConnection();
            check(c.getResponseCode() == 200 && handled.get() == 1, "off: request served");
            check(seenPeer.get() != null && seenPeer.get().address().equals("127.0.0.1"), "handler sees the peer of its request");
            check(PanelAccess.currentPeer() == null, "peer is not leaked to other threads");

            access.apply(new PanelAccess.Settings(true, "203.0.113.0/24", "10.0.0.1"));
            c = (HttpURLConnection) URI.create(base + "/login").toURL().openConnection();
            c.setRequestProperty("X-Forwarded-For", "203.0.113.5");
            int code = c.getResponseCode();
            String text = body(c);
            check(code == 403 && handled.get() == 1, "blocked before the handler, spoofed XFF from untrusted loopback ignored: " + code);
            check(text.contains("Access denied") && "no-store".equals(c.getHeaderField("Cache-Control")) && "nosniff".equals(c.getHeaderField("X-Content-Type-Options")),
                    "minimal 403 page with safe headers");
            check(audit.stream().anyMatch(s -> s.startsWith("IP_BLOCKED|ip=127.0.0.1 path=/login")), "blocked request audited");
            c = (HttpURLConnection) URI.create(base + "/api/health").toURL().openConnection();
            check(c.getResponseCode() == 204 && handled.get() == 2, "local health probe still works");
            // a context added later (feature module) is guarded as well
            server.createContext("/late", ex -> {
                handled.incrementAndGet();
                ex.sendResponseHeaders(200, -1);
                ex.close();
            });
            c = (HttpURLConnection) URI.create(base + "/late").toURL().openConnection();
            check(c.getResponseCode() == 403 && handled.get() == 2, "late context guarded");
            access.apply(new PanelAccess.Settings(true, "127.0.0.1/32", ""));
            c = (HttpURLConnection) URI.create(base + "/late").toURL().openConnection();
            check(c.getResponseCode() == 200, "listed: served");
            c = (HttpURLConnection) URI.create(base + "/").toURL().openConnection();
            c.setRequestMethod("HEAD");
            check(c.getResponseCode() == 200, "HEAD listed");
            access.apply(new PanelAccess.Settings(true, "203.0.113.0/24", ""));
            c = (HttpURLConnection) URI.create(base + "/").toURL().openConnection();
            c.setRequestMethod("HEAD");
            check(c.getResponseCode() == 403, "HEAD blocked");
        } finally {
            server.stop(0);
            PanelAccess.Holder.uninstall(access);
        }
        check(!PanelAccess.Holder.installed(), "uninstalled");
    }

    private static FeatureHost host(List<String> audit) {
        return (FeatureHost) Proxy.newProxyInstance(PanelAccessTest.class.getClassLoader(), new Class<?>[] {FeatureHost.class}, (proxy, method, args) -> {
            switch (method.getName()) {
                case "audit" -> audit.add(args[0] + "|" + args[1]);
                case "configString" -> {
                    return args[1];
                }
                case "configBoolean" -> {
                    return args[1];
                }
                default -> {
                }
            }
            Class<?> type = method.getReturnType();
            if (type == boolean.class) {
                return false;
            }
            if (type == int.class || type == long.class) {
                return 0;
            }
            return null;
        });
    }

    private static FeatureResponse call(PanelAccessModule m, String method, String path, Map<String, String> form, boolean mainAdmin, String ip,
            FeatureHost host) throws Exception {
        FeatureRequest r = new FeatureRequest(method, path, Map.of(), form, "", Map.of(), mainAdmin ? "root" : "mia", ip, mainAdmin, host);
        for (FeatureModule.Route route : m.routes()) {
            if (route.path().equals(path) && route.methods().contains(method)) {
                if (route.mainAdminOnly() && !mainAdmin) {
                    return FeatureResponse.error(403, "main admin only");
                }
                return route.handler().handle(r);
            }
        }
        throw new AssertionError("no route " + path);
    }

    private static String text(FeatureResponse r) {
        return String.valueOf(r.body());
    }

    private static void module() throws Exception {
        MemStore store = new MemStore(PanelAccess.Settings.off());
        PanelAccess access = new PanelAccess(store, null, null);
        PanelAccess.Holder.install(access);
        try {
            List<String> audit = new ArrayList<>();
            FeatureHost host = host(audit);
            PanelAccessModule m = new PanelAccessModule();
            m.onEnable(host);
            FeatureResponse page = call(m, "GET", "/ip-allowlist", Map.of(), true, "198.51.100.1", host);
            check(text(page).contains("198.51.100.1") && text(page).contains("/dash allowlist off") && text(page).contains("confirm_lockout"), "page: own address, emergency hint, confirm box");
            FeatureResponse ro = call(m, "GET", "/ip-allowlist", Map.of(), false, "198.51.100.1", host);
            check(text(ro).contains("Only the main admin") && text(ro).contains("disabled") && !text(ro).contains("confirm_lockout"), "read-only for others");
            check(call(m, "POST", "/ip-allowlist/save", Map.of("enabled", "1", "entries", "198.51.100.1"), false, "198.51.100.1", host).status() == 403, "save is main-admin only");

            FeatureResponse pv = call(m, "POST", "/ip-allowlist/preview", Map.of("enabled", "1", "entries", "203.0.113.0/24"), true, "198.51.100.1", host);
            check(text(pv).contains("NOT on the list") && store.saves == 0, "preview warns and stores nothing");
            pv = call(m, "POST", "/ip-allowlist/preview", Map.of("enabled", "1", "entries", "198.51.100.0/24"), true, "198.51.100.1", host);
            check(text(pv).contains("is allowed (rule 198.51.100.0/24)"), "preview names the matching rule");

            FeatureResponse refused = call(m, "POST", "/ip-allowlist/save", Map.of("enabled", "1", "entries", "203.0.113.0/24"), true, "198.51.100.1", host);
            check(text(refused).contains("you would be locked out") && !access.enabled() && store.saves == 0, "lock-out refused without confirmation");
            check(audit.stream().anyMatch(s -> s.startsWith("IP_ALLOWLIST_REFUSED|")), "refusal audited");
            FeatureResponse bad = call(m, "POST", "/ip-allowlist/save", Map.of("enabled", "1", "entries", "nonsense<script>"), true, "198.51.100.1", host);
            check(text(bad).contains("not an IP address") && !text(bad).contains("<script>") && !access.enabled(), "bad entry refused, escaped");

            FeatureResponse ok = call(m, "POST", "/ip-allowlist/save", Map.of("enabled", "1", "entries", "198.51.100.0/24\n2001:db8::/32", "trusted", "10.0.0.1"), true, "198.51.100.1", host);
            check(ok.status() == 302 && ok.body().contains("m=saved"), "saved: " + ok.status());
            check(access.enabled() && access.allowList().size() == 2 && access.trustedProxies().size() == 1, "applied at once");
            check(audit.stream().anyMatch(s -> s.startsWith("IP_ALLOWLIST_CHANGED|enabled=true entries=2 trusted_proxies=1") && !s.contains("self_lockout")), "change audited");

            FeatureResponse forced = call(m, "POST", "/ip-allowlist/save", Map.of("enabled", "1", "entries", "203.0.113.0/24", "confirm_lockout", "1"), true, "198.51.100.1", host);
            check(access.enabled() && access.allowList().get(0).toString().equals("203.0.113.0/24") && forced.status() == 302, "with confirmation it is saved");
            check(audit.stream().anyMatch(s -> s.contains("self_lockout=true")), "self lock-out audited");
            call(m, "POST", "/ip-allowlist/save", Map.of("entries", "203.0.113.0/24"), true, "198.51.100.1", host);
            check(!access.enabled() && access.allowList().size() == 1, "switching off needs no confirmation, list kept");
            check(!m.translations().isEmpty() && m.navItems().get(0).path().equals("/ip-allowlist"), "texts and nav");
        } finally {
            PanelAccess.Holder.uninstall(access);
        }
    }

    private static void check(boolean condition, String message) {
        if (!condition) {
            throw new AssertionError("PanelAccessTest: " + message);
        }
    }
}
