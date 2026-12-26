package dash.security;

import dash.feature.FeatureHost;
import dash.feature.FeatureModule;
import dash.feature.FeatureRequest;
import dash.feature.FeatureResponse;
import dash.ui.UiPrefsModule;

import java.lang.reflect.Proxy;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;

/** Per-user navigation layout and accent color, and the main admin's default accent (issue #8: navigation, themes). */
public final class UiPrefsModuleTest {
    private UiPrefsModuleTest() {
    }

    static final Map<String, Object> CONFIG = new ConcurrentHashMap<>();
    static final List<String> AUDIT = new CopyOnWriteArrayList<>();

    public static void run() throws Exception {
        Path dir = Files.createTempDirectory("dash-uiprefs-test");
        try {
            FeatureHost host = host(dir);
            UiPrefsModule m = new UiPrefsModule();
            CONFIG.put("features.uiprefs.default-accent", "  VIOLET ");
            m.onEnable(host);
            check("uiprefs".equals(m.id()), "module id");
            check("violet".equals(UiPrefsModule.defaultAccent()), "default accent read and normalized at start");

            for (FeatureModule.ApiEndpoint e : m.apiEndpoints()) {
                check("dash.web.account.security".equals(e.permission()), "every endpoint uses the own-account permission");
                check(e.mainAdminOnly() == e.path().equals("default-accent"), "only the default accent is main-admin-only: " + e.path());
            }

            check(UiPrefsModule.normalizeAccent("#A1B2C3").equals("#a1b2c3"), "hex accent normalized");
            check(UiPrefsModule.normalizeAccent("green").equals("green"), "preset accent kept");
            for (String bad : new String[] {"red", "#12345", "#1234567", "url(x)", "#12345g", "\"><script>", null}) {
                check(UiPrefsModule.normalizeAccent(bad).isEmpty(), "bad accent rejected: " + bad);
            }

            FeatureResponse empty = api(m, host, "GET", "prefs", Map.of(), "Alice", false);
            check(empty.status() == 200 && empty.body().contains("\"nav\":\"\"") && empty.body().contains("\"defaultAccent\":\"violet\"")
                    && empty.body().contains("\"canSetDefault\":false"), "fresh user: no layout, default shown: " + empty.body());

            String layout = "{\"v\":1,\"groups\":[{\"id\":\"Operate\",\"items\":[\"/console\",\"/\"]}],\"hidden\":[\"/audit\"]}";
            FeatureResponse saved = api(m, host, "POST", "prefs", Map.of("nav", layout, "accent", "#00FF88"), "Alice", false);
            check(saved.status() == 200, "save ok: " + saved.body());
            FeatureResponse back = api(m, host, "GET", "prefs", Map.of(), "alice", false);
            check(back.body().contains(FeatureResponse.quote(layout)) && back.body().contains("\"accent\":\"#00ff88\""),
                    "round trip per user (case-insensitive name): " + back.body());
            FeatureResponse other = api(m, host, "GET", "prefs", Map.of(), "Bob", false);
            check(other.body().contains("\"nav\":\"\"") && other.body().contains("\"accent\":\"\""), "other users are not affected");

            // accent only: the layout stays
            api(m, host, "POST", "prefs", Map.of("accent", "cyan"), "Alice", false);
            back = api(m, host, "GET", "prefs", Map.of(), "Alice", false);
            check(back.body().contains(FeatureResponse.quote(layout)) && back.body().contains("\"accent\":\"cyan\""), "partial save keeps other fields");

            check(api(m, host, "POST", "prefs", Map.of("accent", "javascript:alert(1)"), "Alice", false).status() == 400, "bad accent 400");
            check(api(m, host, "POST", "prefs", Map.of("nav", "<script>"), "Alice", false).status() == 400, "non-JSON layout 400");
            check(api(m, host, "POST", "prefs", Map.of("nav", "{" + "x".repeat(9000) + "}"), "Alice", false).status() == 413, "oversized layout 413");
            check(api(m, host, "GET", "prefs", Map.of(), "", false).status() == 401, "no user 401");

            // a user name with the separator character cannot reach another user's keys
            api(m, host, "POST", "prefs", Map.of("nav", "{\"evil\":1}"), "alice.nav", false);
            back = api(m, host, "GET", "prefs", Map.of(), "Alice", false);
            check(back.body().contains(FeatureResponse.quote(layout)), "dotted user names are isolated");

            // reset clears
            api(m, host, "POST", "prefs", Map.of("nav", "", "accent", ""), "Alice", false);
            back = api(m, host, "GET", "prefs", Map.of(), "Alice", false);
            check(back.body().contains("\"nav\":\"\"") && back.body().contains("\"accent\":\"\""), "empty values reset");

            // survives a restart (new module instance reads the file)
            api(m, host, "POST", "prefs", Map.of("nav", layout), "Carol", false);
            UiPrefsModule again = new UiPrefsModule();
            again.onEnable(host);
            check(api(again, host, "GET", "prefs", Map.of(), "Carol", false).body().contains(FeatureResponse.quote(layout)), "persisted on disk");

            // the main admin's default
            FeatureResponse admin = api(m, host, "GET", "prefs", Map.of(), "root", true);
            check(admin.body().contains("\"canSetDefault\":true"), "main admin may set the default");
            check(api(m, host, "POST", "default-accent", Map.of("accent", "nope"), "root", true).status() == 400, "bad default 400");
            FeatureResponse def = api(m, host, "POST", "default-accent", Map.of("accent", "#123ABC"), "root", true);
            check(def.status() == 200 && "#123abc".equals(UiPrefsModule.defaultAccent())
                    && "#123abc".equals(CONFIG.get("features.uiprefs.default-accent")), "default stored in config and live");
            check(AUDIT.stream().anyMatch(a -> a.startsWith("UI_DEFAULT_ACCENT|accent=#123abc|root")), "default change audited");
            api(m, host, "POST", "default-accent", Map.of("accent", ""), "root", true);
            check(UiPrefsModule.defaultAccent().isEmpty(), "default reset to built-in");
            m.onDisable();
            again.onDisable();
            System.out.println("UiPrefsModuleTest: all checks passed");
        } finally {
            try (var walk = Files.walk(dir)) {
                walk.sorted(java.util.Comparator.reverseOrder()).forEach(p -> p.toFile().delete());
            }
        }
    }

    static FeatureResponse api(FeatureModule m, FeatureHost host, String method, String suffix, Map<String, String> form, String user, boolean admin)
            throws Exception {
        FeatureRequest request = new FeatureRequest(method, "/api/" + m.id() + "/" + suffix, "GET".equals(method) ? form : Map.of(),
                "GET".equals(method) ? Map.of() : form, "", Map.of(), user, "198.51.100.7", admin, host, "");
        for (FeatureModule.ApiEndpoint endpoint : m.apiEndpoints()) {
            if (endpoint.path().equals(suffix) && endpoint.methods().contains(method)) {
                return endpoint.handler().handle(request);
            }
        }
        throw new AssertionError("no api " + method + " " + suffix);
    }

    static FeatureHost host(Path dir) {
        return (FeatureHost) Proxy.newProxyInstance(FeatureHost.class.getClassLoader(), new Class<?>[] {FeatureHost.class}, (proxy, method, args) -> {
            switch (method.getName()) {
                case "configString" -> {
                    Object v = CONFIG.get((String) args[0]);
                    return v == null ? args[1] : String.valueOf(v);
                }
                case "configSet" -> {
                    CONFIG.put((String) args[0], args[1]);
                    return null;
                }
                case "dataDir", "serverRoot" -> {
                    return dir;
                }
                case "moduleDataDir" -> {
                    Path p = dir.resolve("features").resolve((String) args[0]);
                    Files.createDirectories(p);
                    return p;
                }
                case "audit" -> {
                    AUDIT.add(args[0] + "|" + args[1] + "|" + args[2]);
                    return null;
                }
                case "hasPermission" -> {
                    return true;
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

    static void check(boolean condition, String message) {
        if (!condition) {
            throw new AssertionError("UiPrefsModuleTest: " + message);
        }
    }
}
