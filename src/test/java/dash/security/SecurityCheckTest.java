package dash.security;

import dash.feature.FeatureHost;
import dash.feature.FeatureModule;
import dash.feature.FeatureRegistry;
import dash.feature.FeatureRequest;
import dash.feature.FeatureResponse;
import dash.securitycheck.SecretAges;
import dash.securitycheck.SecurityCheck;
import dash.securitycheck.SecurityCheck.Status;
import dash.securitycheck.SecurityCheckModule;
import dash.securitycheck.SecurityPlatform;

import java.lang.reflect.Proxy;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDate;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicLong;

/**
 * Security check page: every check's traffic light from plain facts, the secret age store, and the module (route,
 * permission, navigation entry, page with all items, links, escaping, no secret in the page).
 */
final class SecurityCheckTest {
    private static final long DAY = 86_400_000L;

    private SecurityCheckTest() {
    }

    static void run() throws Exception {
        checks();
        ages();
        module();
        System.out.println("SecurityCheckTest: all checks passed");
    }

    private static SecurityCheck.ProxyFacts proxy(String mode, boolean legacy, String trusted, String url, boolean https, boolean allow, List<String> ips) {
        return new SecurityCheck.ProxyFacts(mode, legacy, trusted, url, https, allow, ips);
    }

    private static void checks() {
        // second factor
        check(SecurityCheck.twoFactor(3, 3, true, "/security").status() == Status.OK, "all admins protected");
        check(SecurityCheck.twoFactor(4, 2, true, "/security").status() == Status.WARN, "half protected: yellow");
        check(SecurityCheck.twoFactor(3, 1, true, "/security").status() == Status.BAD, "most unprotected: red");
        check(SecurityCheck.twoFactor(3, 1, true, "/security").explanation().contains("1 of 3 admins"), "share in the sentence");
        check(SecurityCheck.twoFactor(0, 0, true, "/security").status() == Status.INFO, "no admins");
        check(SecurityCheck.twoFactor(2, 2, false, "/security").status() == Status.BAD, "store broken");

        // proxy plausibility
        check(SecurityCheck.proxy(proxy("auto", false, "", "", false, false, List.of("203.0.113.5")), "/x").status() == Status.OK, "plain setup");
        check(SecurityCheck.proxy(proxy("forwarded", false, "", "", false, false, List.of()), "/x").status() == Status.WARN, "forwarded from anyone");
        check(SecurityCheck.proxy(proxy("auto", true, "", "", false, true, List.of()), "/x").status() == Status.BAD, "legacy switch + allow-list = bypass");
        check(SecurityCheck.proxy(proxy("forwarded", false, "10.0.0.0/8", "", false, false, List.of()), "/x").status() == Status.OK, "forwarded with trusted list");
        check(SecurityCheck.proxy(proxy("direct", false, "", "https://panel.example.org", false, false, List.of()), "/x").status() == Status.WARN,
                "proxy in front, direct mode");
        check(SecurityCheck.proxy(proxy("auto", false, "", "https://panel.example.org", false, false, List.of("172.18.0.2", "172.18.0.2")), "/x").status() == Status.WARN,
                "public URL but only private session addresses");
        check(SecurityCheck.proxy(proxy("auto", false, "", "https://panel.example.org", false, false, List.of("172.18.0.2", "198.51.100.3")), "/x").status() == Status.OK,
                "public client addresses seen");

        // transport
        check(SecurityCheck.transport("", true, "/s").status() == Status.OK, "own HTTPS");
        check(SecurityCheck.transport("https://panel.example.org", false, "/s").status() == Status.OK, "HTTPS at the proxy");
        check(SecurityCheck.transport("http://panel.example.org", false, "/s").status() == Status.BAD, "plain HTTP on a public name");
        check(SecurityCheck.transport("http://203.0.113.4:8080", false, "/s").status() == Status.BAD, "plain HTTP on a public address");
        check(SecurityCheck.transport("http://192.168.1.20:8080", false, "/s").status() == Status.OK, "plain HTTP in the LAN");
        check(SecurityCheck.transport("http://minecraft.local:8080", false, "/s").status() == Status.OK, "plain HTTP on a .local name");
        check(SecurityCheck.transport("", false, "/s").status() == Status.INFO, "unknown address");
        check(!SecurityCheck.isPublicUrl("not a url") && !SecurityCheck.isPublicUrl("http://localhost:8080") && !SecurityCheck.isPublicUrl("http://[::1]:8080")
                && SecurityCheck.isPublicUrl("https://[2001:db8::1]/"), "public URL rule");

        // secrets
        SecurityCheck.Secret fresh = new SecurityCheck.Secret("Bridge secret", true, true, 10, 1);
        SecurityCheck.Secret old = new SecurityCheck.Secret("Bridge secret", true, true, 120, 1);
        SecurityCheck.Secret weak = new SecurityCheck.Secret("Bridge secret", true, false, 1, 1);
        SecurityCheck.Secret none = new SecurityCheck.Secret("Bridge secret", false, false, 0, 0);
        check(SecurityCheck.secrets(List.of(fresh), 2, 0, 90, "/r").status() == Status.OK, "fresh secrets");
        check(SecurityCheck.secrets(List.of(none), 0, 0, 90, "/r").status() == Status.OK, "no secrets");
        SecurityCheck.Item stale = SecurityCheck.secrets(List.of(old), 3, 2, 90, "/r");
        check(stale.status() == Status.WARN && stale.explanation().contains("120 days") && stale.explanation().contains("2 API tokens")
                && stale.fixHref().equals("/r"), "old secret and tokens: yellow with link to the rotation wizard");
        check(SecurityCheck.secrets(List.of(weak), 0, 0, 90, "/r").status() == Status.BAD, "weak secret: red");

        // version
        long now = 100 * DAY;
        check(SecurityCheck.version("5.0", true, now - DAY, "", false, "", now, "/u").status() == Status.OK, "up to date");
        check(SecurityCheck.version("5.0", true, now - DAY, "", true, "5.1", now, "/u").status() == Status.WARN, "update available");
        check(SecurityCheck.version("5.0", true, now - DAY, "", true, "5.1", now, "/u").explanation().contains("5.1"), "latest named");
        check(SecurityCheck.version("5.0", false, 0, "", false, "", now, "/u").status() == Status.WARN, "check off");
        check(SecurityCheck.version("5.0", true, 0, "", false, "", now, "/u").status() == Status.INFO, "never checked");
        check(SecurityCheck.version("5.0", true, now - 10 * DAY, "rate limited", false, "", now, "/u").status() == Status.WARN, "check failing for long");

        // java
        LocalDate today = LocalDate.of(2026, 12, 13);
        check(SecurityCheck.java(21, "21.0.13", LocalDate.of(2026, 10, 20), today).status() == Status.OK, "current 21");
        check(SecurityCheck.java(25, "25.0.1", LocalDate.of(2025, 10, 21), today).status() == Status.BAD, "25 from a year ago missed updates");
        check(SecurityCheck.java(21, "21.0.11", LocalDate.of(2026, 4, 21), today).status() == Status.WARN, "21 two updates behind");
        check(SecurityCheck.java(11, "11.0.25", LocalDate.of(2026, 10, 20), today).status() == Status.BAD, "too old");
        check(SecurityCheck.java(24, "24.0.2", LocalDate.of(2025, 7, 15), today).status() == Status.BAD, "short-term release out of support");
        check(SecurityCheck.java(27, "27", LocalDate.of(2026, 9, 15), today).status() == Status.OK, "newest short-term release");
        check(SecurityCheck.java(26, "26.0.2", LocalDate.of(2026, 7, 21), today).status() == Status.BAD, "superseded short-term release");
        check(SecurityCheck.java(21, "21", null, today).status() == Status.OK, "unknown build date is not judged");

        // ports
        check(SecurityCheck.ports(List.of(new SecurityCheck.Listener("Panel", "0.0.0.0", 8080)), false, "/a").status() == Status.WARN, "panel on all interfaces");
        check(SecurityCheck.ports(List.of(new SecurityCheck.Listener("Panel", "0.0.0.0", 8080)), true, "/a").status() == Status.OK, "allow-list on");
        check(SecurityCheck.ports(List.of(new SecurityCheck.Listener("Panel", "127.0.0.1", 8080)), false, "/a").status() == Status.OK, "loopback only");
        check(SecurityCheck.ports(List.of(new SecurityCheck.Listener("Panel", "0.0.0.0", 8080), new SecurityCheck.Listener("Public website", "::", 8090)),
                false, "/a").explanation().contains("port 8090"), "every open port listed");

        // defaults
        check(SecurityCheck.defaults(List.of(), "/s").status() == Status.OK && SecurityCheck.defaults(List.of("x"), "/s").status() == Status.WARN, "defaults");

        // rendering
        String html = SecurityCheck.render(List.of(SecurityCheck.twoFactor(3, 1, true, "/security"), SecurityCheck.defaults(List.of("<script>x</script>"), "/s")), "Intro");
        check(html.contains("data-status=\"bad\"") && html.contains("Fix now") && html.contains("href=\"/security\""), "traffic light and link");
        check(!html.contains("<script>x</script>") && html.contains("&lt;script&gt;"), "explanations escaped");
        check(html.contains("needs attention now"), "summary banner");
    }

    private static void ages() throws Exception {
        Path dir = Files.createTempDirectory("dash-secret-ages");
        try {
            AtomicLong clock = new AtomicLong(10 * DAY);
            Path file = dir.resolve("ages.txt");
            SecretAges ages = new SecretAges(file, clock::get);
            check(ages.since("bridge", "abcd1234") == 10 * DAY, "first sight starts the clock");
            clock.set(50 * DAY);
            check(ages.since("bridge", "abcd1234") == 10 * DAY && ages.ageDays(10 * DAY) == 40, "same value keeps its age");
            SecretAges again = new SecretAges(file, clock::get);
            check(again.since("bridge", "abcd1234") == 10 * DAY, "age survives a restart");
            check(again.since("bridge", "ffff0000") == 50 * DAY, "a new value restarts the clock");
            check(again.since("bridge", "") == 0 && again.since("bridge", "ffff0000") == 50 * DAY, "no secret forgets the key");
            check(!Files.readString(file).contains("\n\n") && again.ageDays(0) == 0, "file sane, unknown age 0");
            Files.writeString(file, "broken\nkey\tfp\tnot-a-number\n");
            check(new SecretAges(file, clock::get).since("key", "fp") == 50 * DAY, "damaged file starts clean");
        } finally {
            try (var walk = Files.walk(dir)) {
                walk.sorted(java.util.Comparator.reverseOrder()).forEach(p -> p.toFile().delete());
            }
        }
    }

    private static FeatureHost host(Path dataDir, Map<String, Object> config) {
        return (FeatureHost) Proxy.newProxyInstance(SecurityCheckTest.class.getClassLoader(), new Class<?>[] {FeatureHost.class}, (proxy, method, args) -> {
            switch (method.getName()) {
                case "configString", "configBoolean", "configLong" -> {
                    Object v = config.get((String) args[0]);
                    return v == null ? args[1] : v;
                }
                case "dataDir" -> {
                    return dataDir;
                }
                case "moduleDataDir" -> {
                    Path p = dataDir.resolve("features").resolve((String) args[0]);
                    Files.createDirectories(p);
                    return p;
                }
                case "isMainAdmin" -> {
                    return "root".equals(args[0]);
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

    private static void module() throws Exception {
        Path dir = Files.createTempDirectory("dash-security-check");
        SecurityPlatform platform = new SecurityPlatform() {
            @Override
            public String panelVersion() {
                return "9.9.9";
            }

            @Override
            public boolean updateCheckEnabled() {
                return true;
            }

            @Override
            public long lastUpdateCheck() {
                return 0;
            }

            @Override
            public String lastUpdateError() {
                return "";
            }

            @Override
            public boolean updateAvailable() {
                return true;
            }
        };
        try {
            String secret = "s".repeat(20) + "VerySecretBridgeValue0123456789abcdefABCDEF";
            Map<String, Object> config = new HashMap<>();
            config.put("bridge.secret", secret);
            config.put("panel-url", "http://panel.example.org:8080");
            config.put("port", 8123L);
            FeatureHost host = host(dir, config);
            SecurityCheckModule module = new SecurityCheckModule(() -> 400 * DAY);
            module.onEnable(host);

            check(module.routes().size() == 1 && module.routes().get(0).path().equals("/security-check")
                    && module.routes().get(0).permission().equals("dash.web.settings.read") && module.routes().get(0).methods().equals(java.util.Set.of("GET")),
                    "one read-only page with the settings read permission");
            FeatureModule.NavItem nav = module.navItems().get(0);
            check(nav.path().equals("/security-check") && nav.group().equals("Admin") && nav.title().equals("Security check"), "navigation entry (also feeds Ctrl K)");
            check(new FeatureRegistry(List.of(SecurityCheckModule::new), name -> false).problems().isEmpty(), "module declaration is valid");

            SecurityPlatform.Holder.install(platform);
            FeatureResponse page = module.routes().get(0).handler().handle(new FeatureRequest("GET", "/security-check", Map.of(), Map.of(), "",
                    Map.of(), "root", "198.51.100.1", true, host, "s"));
            String html = page.body();
            for (String id : new String[] {"twofa", "proxy", "https", "secrets", "version", "java", "ports", "defaults"}) {
                check(html.contains("data-check=\"" + id + "\""), "item " + id + " on the page");
            }
            check(html.contains("href=\"/secret-rotation\"") && html.contains("href=\"/updates\"") && html.contains("href=\"/ip-allowlist\""), "fix links");
            check(html.contains("port 8123"), "configured panel port");
            check(html.contains("9.9.9 is out of date"), "cached update state used");
            check(html.contains("plain HTTP"), "plain HTTP on a public address reported");
            check(!html.contains(secret) && !html.contains("VerySecret"), "the secret never reaches the page");
            check(Files.exists(dir.resolve("features").resolve("security-check").resolve("secret-ages.txt")), "secret age recorded");
            check(!Files.readString(dir.resolve("features").resolve("security-check").resolve("secret-ages.txt")).contains("VerySecret"), "only the fingerprint is stored");

            SecurityPlatform.Holder.uninstall(platform);
            String without = module.routes().get(0).handler().handle(new FeatureRequest("GET", "/security-check", Map.of(), Map.of(), "",
                    Map.of(), "root", "198.51.100.1", true, host, "s")).body();
            check(without.contains("not available on this platform"), "no platform: version item says so");
            check(!module.translations().isEmpty() && module.translations().contains("Security check"), "texts for the translation run");
        } finally {
            SecurityPlatform.Holder.uninstall(platform);
            dash.mfa.TwoFactorService.forget(dir);
            try (var walk = Files.walk(dir)) {
                walk.sorted(java.util.Comparator.reverseOrder()).forEach(p -> p.toFile().delete());
            }
        }
    }

    private static void check(boolean condition, String message) {
        if (!condition) {
            throw new AssertionError("SecurityCheckTest: " + message);
        }
    }
}
