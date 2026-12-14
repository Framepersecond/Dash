package dash.security;

import dash.feature.FeatureHost;
import dash.feature.FeatureModule;
import dash.feature.FeatureRequest;
import dash.feature.FeatureResponse;
import dash.sessions.DeviceTracker;
import dash.sessions.LoginAlerts;
import dash.sessions.LoginCountry;
import dash.sessions.SessionAccess;
import dash.sessions.SessionsModule;

import java.lang.reflect.Proxy;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.atomic.AtomicReference;

/**
 * Login notifications: the country only from a real Cloudflare hop, masked addresses in every text that leaves the panel,
 * the tracker's new-country alerts (first country silent, admins to the main admin, persistence), Discord and in-game
 * routing by the settings (Discord off by default), and the settings form of the sessions module.
 */
final class LoginAlertsTest {
    private static final String CHROME_WIN = "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/130.0.0.0 Safari/537.36";
    private static final String FIREFOX_LINUX = "Mozilla/5.0 (X11; Linux x86_64; rv:131.0) Gecko/20100101 Firefox/131.0";

    private LoginAlertsTest() {
    }

    static void run() throws Exception {
        country();
        masking();
        tracker();
        settings();
        System.out.println("LoginAlertsTest: all checks passed");
    }

    private static java.util.function.Function<String, String> headers(String... pairs) {
        Map<String, String> map = new HashMap<>();
        for (int i = 0; i + 1 < pairs.length; i += 2) {
            map.put(pairs[i], pairs[i + 1]);
        }
        return map::get;
    }

    private static void country() {
        check(LoginCountry.clean("de").equals("DE") && LoginCountry.clean(" US ").equals("US"), "codes are upper-cased");
        for (String bad : new String[] {null, "", "XX", "T1", "DEU", "1A", "<b", "d"}) {
            check(LoginCountry.clean(bad).isEmpty(), "invalid code dropped: " + bad);
        }
        ClientIp.Mode auto = ClientIp.Mode.AUTO;
        // straight from a Cloudflare edge to the panel
        check(LoginCountry.resolve("104.16.1.1", headers("CF-IPCountry", "DE"), auto, null).equals("DE"), "Cloudflare peer is believed");
        // a client on the internet sending the header itself
        check(LoginCountry.resolve("203.0.113.9", headers("CF-IPCountry", "DE"), auto, null).isEmpty(), "spoofed header from a direct client is ignored");
        check(LoginCountry.resolve("104.16.1.1", headers("CF-IPCountry", "DE"), ClientIp.Mode.DIRECT, null).equals("DE"), "direct mode still believes a Cloudflare peer");
        check(LoginCountry.resolve("10.0.0.2", headers("CF-IPCountry", "DE"), ClientIp.Mode.DIRECT, null).isEmpty(), "direct mode ignores headers from a proxy");
        // a local proxy: only when the last untrusted hop is Cloudflare
        check(LoginCountry.resolve("10.0.0.2", headers("CF-IPCountry", "FR", "X-Forwarded-For", "198.51.100.7, 172.64.3.3"), auto, null).equals("FR"),
                "proxy chain ending at Cloudflare");
        check(LoginCountry.resolve("10.0.0.2", headers("CF-IPCountry", "FR", "X-Forwarded-For", "172.64.3.3, 198.51.100.7"), auto, null).isEmpty(),
                "client-supplied hop to the left of a normal proxy is not enough");
        check(LoginCountry.resolve("10.0.0.2", headers("CF-IPCountry", "FR", "X-Forwarded-For", "198.51.100.7"), auto, null).isEmpty(),
                "nginx without Cloudflare: no country");
        check(LoginCountry.resolve("127.0.0.1", headers("CF-IPCountry", "NL", "CF-Connecting-IP", "198.51.100.7"), auto, null).equals("NL"),
                "cloudflared tunnel without a chain");
        check(LoginCountry.resolve("127.0.0.1", headers("CF-IPCountry", "NL"), auto, null).isEmpty(), "no Cloudflare evidence at all");
        check(LoginCountry.resolve("104.16.1.1", headers(), auto, null).isEmpty(), "no header");
        check(LoginCountry.resolve("104.16.1.1", headers("CF-IPCountry", "XX"), auto, null).isEmpty(), "unknown country");
        check(LoginCountry.resolve("104.16.1.1", null, auto, null).isEmpty(), "no headers at all");
    }

    private static void masking() {
        check(LoginAlerts.maskIp("203.0.113.77").equals("203.0.113.x"), "IPv4 last octet hidden");
        check(LoginAlerts.maskIp("2001:db8:abcd:12::1").equals("2001:db8:abcd::/48"), "IPv6 cut to /48");
        check(LoginAlerts.maskIp("garbage").equals("unknown") && LoginAlerts.maskIp(null).equals("unknown"), "garbage is unknown");
        String text = LoginAlerts.text(new LoginAlerts.Event("@everyone", true, true, true, "Chrome on Windows", "DE", "203.0.113.77"));
        check(!text.contains("203.0.113.77") && text.contains("203.0.113.x") && text.contains("DE") && text.contains("Admin"), "text: masked address, country, admin");
        check(!text.contains("@"), "no mention can be triggered");
        check(LoginAlerts.Settings.DEFAULTS.equals(new LoginAlerts.Settings(false, true, true)), "defaults: Discord off, in game on, country on");
    }

    private static DeviceTracker tracker(Path file, List<String> audit, List<String> discord, List<String> ops, AtomicReference<LoginAlerts.Settings> settings,
            AtomicLong clock) {
        DeviceTracker.Directory dir = new DeviceTracker.Directory() {
            @Override
            public boolean isAdmin(String user) {
                return user.equalsIgnoreCase("root") || user.equalsIgnoreCase("boss");
            }

            @Override
            public String mainAdmin() {
                return "root";
            }
        };
        DeviceTracker t = new DeviceTracker(file, dir, (a, d, u, i) -> audit.add(a + "|" + d), (title, m) -> discord.add(title + "|" + m), clock::get);
        t.configureAlerts(settings::get, ops::add);
        return t;
    }

    private static void tracker() throws Exception {
        Path dir = Files.createTempDirectory("dash-login-alerts");
        try {
            List<String> audit = new ArrayList<>();
            List<String> discord = new ArrayList<>();
            List<String> ops = new ArrayList<>();
            AtomicReference<LoginAlerts.Settings> settings = new AtomicReference<>(LoginAlerts.Settings.DEFAULTS);
            AtomicLong clock = new AtomicLong(1_000_000);
            Path file = dir.resolve("devices.dat");
            DeviceTracker t = tracker(file, audit, discord, ops, settings, clock);

            check(t.observe("Mia", CHROME_WIN, "203.0.113.5", "DE") == DeviceTracker.Outcome.FIRST_DEVICE, "first device");
            check(t.countries("Mia").equals(List.of("DE")) && t.alerts("Mia").isEmpty(), "first country learned silently");
            check(t.observe("Mia", CHROME_WIN, "203.0.113.6", "DE") == DeviceTracker.Outcome.KNOWN, "same device, same country");
            check(t.observe("Mia", CHROME_WIN, "203.0.113.7", "") == DeviceTracker.Outcome.KNOWN, "no country: nothing new");
            check(t.observe("Mia", CHROME_WIN, "203.0.113.8", "FR") == DeviceTracker.Outcome.NEW_COUNTRY, "known device from a new country");
            DeviceTracker.Alert a = t.alerts("Mia").get(0);
            check(a.kind().equals("country") && a.country().equals("FR") && !a.seen(), "country alert");
            check(audit.stream().anyMatch(s -> s.startsWith("NEW_COUNTRY|") && s.contains("country=FR")), "country audited");
            check(discord.isEmpty(), "Discord is off by default");
            check(ops.size() == 1 && ops.get(0).contains("FR") && ops.get(0).contains("203.0.113.x") && !ops.get(0).contains("203.0.113.8"),
                    "in-game line with masked address");
            check(t.observe("Mia", CHROME_WIN, "203.0.113.9", "FR") == DeviceTracker.Outcome.KNOWN, "the new country is known afterwards");

            // Discord on, in game off; a new device in a new country is one alert
            settings.set(new LoginAlerts.Settings(true, false, true));
            check(t.observe("Mia", FIREFOX_LINUX, "198.51.100.4", "US") == DeviceTracker.Outcome.NEW_DEVICE, "new device");
            check(t.alerts("Mia").get(0).kind().equals("device") && t.alerts("Mia").get(0).country().equals("US"), "device alert carries the country");
            check(discord.size() == 1 && discord.get(0).contains("new device in a new country") && discord.get(0).contains("198.51.100.x")
                    && !discord.get(0).contains("198.51.100.4"), "Discord text masked");
            check(ops.size() == 1, "in game off");
            check(audit.stream().anyMatch(s -> s.startsWith("NEW_DEVICE|") && s.contains("new_country=true")), "audit flags the new country");

            // country detection off: the header is ignored
            settings.set(new LoginAlerts.Settings(false, false, false));
            check(t.observe("Mia", CHROME_WIN, "203.0.113.5", "JP") == DeviceTracker.Outcome.KNOWN && !t.countries("Mia").contains("JP"), "country switch off");

            // admins: the main admin hears about a new country too
            settings.set(LoginAlerts.Settings.DEFAULTS);
            t.observe("Boss", CHROME_WIN, "203.0.113.5", "DE");
            check(t.observe("Boss", CHROME_WIN, "203.0.113.5", "AT") == DeviceTracker.Outcome.NEW_COUNTRY, "admin new country");
            check(t.alerts("root").stream().anyMatch(x -> x.kind().equals("admin-country") && x.subject().equals("Boss") && x.country().equals("AT")),
                    "main admin alert");
            check(ops.get(ops.size() - 1).contains("Admin Boss"), "in-game line names the admin");

            // accounts that signed in before countries were known learn their first country silently
            check(t.observe("Old", CHROME_WIN, "203.0.113.5", "") == DeviceTracker.Outcome.FIRST_DEVICE, "old account");
            check(t.observe("Old", CHROME_WIN, "203.0.113.5", "DE") == DeviceTracker.Outcome.KNOWN, "first country of an old account is silent");

            // persistence and failing sinks
            t.markSeen("Mia");
            DeviceTracker again = tracker(file, new ArrayList<>(), new ArrayList<>(), new ArrayList<>(), settings, clock);
            check(again.countries("Mia").containsAll(List.of("DE", "FR", "US")), "countries survive a restart");
            check(again.alerts("Mia").stream().anyMatch(x -> x.country().equals("FR") && x.seen()), "alert country and seen flag survive");
            check(again.observe("Mia", CHROME_WIN, "203.0.113.5", "FR") == DeviceTracker.Outcome.KNOWN, "known country after restart");
            again.forgetUser("Boss");
            check(again.alerts("root").stream().noneMatch(x -> x.subject().equals("Boss")) && again.countries("Boss").isEmpty(), "forget user clears countries and admin alerts");
            DeviceTracker angry = new DeviceTracker(dir.resolve("x.dat"), null, null, (x, y) -> {
                throw new IllegalStateException("discord down");
            }, clock::get);
            angry.configureAlerts(() -> {
                throw new IllegalStateException("config broken");
            }, line -> {
                throw new IllegalStateException("game down");
            });
            angry.observe("Zed", CHROME_WIN, "203.0.113.5", "DE");
            check(angry.observe("Zed", FIREFOX_LINUX, "203.0.113.5", "DE") == DeviceTracker.Outcome.NEW_DEVICE, "failing settings and sinks never throw");
            // legacy 8-field alert line still loads
            Path legacy = dir.resolve("legacy.dat");
            String b64 = java.util.Base64.getUrlEncoder().withoutPadding().encodeToString("Ann".getBytes());
            String kind = java.util.Base64.getUrlEncoder().withoutPadding().encodeToString("device".getBytes());
            Files.writeString(legacy, "a\t" + b64 + "\t5\t" + kind + "\t" + b64 + "\t" + kind + "\t" + kind + "\t0\n");
            DeviceTracker old = new DeviceTracker(legacy, null, null, null, clock::get);
            check(old.alerts("Ann").size() == 1 && old.alerts("Ann").get(0).country().isEmpty(), "legacy alert line loads");
        } finally {
            try (var walk = Files.walk(dir)) {
                walk.sorted(java.util.Comparator.reverseOrder()).forEach(p -> p.toFile().delete());
            }
        }
    }

    // ------------------------------------------------------------------ settings form

    private static FeatureHost host(Map<String, Object> config, List<String> audit, String currentUser) {
        return (FeatureHost) Proxy.newProxyInstance(LoginAlertsTest.class.getClassLoader(), new Class<?>[] {FeatureHost.class}, (proxy, method, args) -> {
            switch (method.getName()) {
                case "configBoolean" -> {
                    Object v = config.get((String) args[0]);
                    return v instanceof Boolean b ? b : args[1];
                }
                case "configSet" -> {
                    config.put((String) args[0], args[1]);
                    return null;
                }
                case "audit" -> {
                    audit.add(args[0] + "|" + args[1]);
                    return null;
                }
                case "isMainAdmin" -> {
                    return "root".equalsIgnoreCase(String.valueOf(args[0]));
                }
                case "currentUser" -> {
                    return currentUser;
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

    private static void settings() throws Exception {
        Path dir = Files.createTempDirectory("dash-login-alerts-settings");
        try {
            Map<String, Object> config = new HashMap<>();
            List<String> audit = new ArrayList<>();
            FeatureHost host = host(config, audit, "root");
            List<String> discord = new ArrayList<>();
            List<String> ops = new ArrayList<>();
            DeviceTracker tracker = new DeviceTracker(dir.resolve("devices.dat"), null, null, (t, m) -> discord.add(m), () -> 1_000L);
            SessionAccess access = new SessionAccess() {
                @Override
                public List<Entry> list(String user) {
                    return List.of();
                }

                @Override
                public List<Entry> listAll() {
                    return List.of();
                }

                @Override
                public boolean revoke(String id) {
                    return false;
                }

                @Override
                public int revokeOthers(String user, String exceptId) {
                    return 0;
                }

                @Override
                public int revokeAll(String user) {
                    return 0;
                }

                @Override
                public DeviceTracker devices() {
                    return tracker;
                }
            };
            SessionAccess.Holder.install(access);
            try {
                SessionsModule module = new SessionsModule();
                module.onEnable(host);
                check(module.settingsSections().size() == 1 && module.settingsSections().get(0).permission().equals("dash.web.settings.write"),
                        "one settings section with the settings permission");
                String form = module.settingsSections().get(0).html().get();
                check(form.contains("name=\"discord\"") && !form.contains("name=\"discord\" value=\"1\" checked"), "Discord unchecked by default");
                check(form.contains("name=\"ingame\" value=\"1\" checked") && form.contains("name=\"country\" value=\"1\" checked"), "in game and country on by default");
                check(!form.contains("disabled"), "the main admin can edit");

                FeatureModule.Route save = null;
                for (FeatureModule.Route r : module.routes()) {
                    if (r.path().equals("/sessions/login-alerts")) {
                        save = r;
                    }
                }
                check(save != null && save.mainAdminOnly() && save.methods().contains("POST") && save.permission().equals("dash.web.settings.write"),
                        "save route: POST, settings permission, main admin only");
                FeatureResponse resp = save.handler().handle(new FeatureRequest("POST", "/sessions/login-alerts", Map.of(),
                        Map.of("discord", "1", "country", "1"), "", Map.of(), "root", "198.51.100.1", true, host, "s"));
                check(resp.body().contains("m=alerts"), "redirect with message");
                check(Boolean.TRUE.equals(config.get(LoginAlerts.KEY_DISCORD)) && Boolean.FALSE.equals(config.get(LoginAlerts.KEY_INGAME))
                        && Boolean.TRUE.equals(config.get(LoginAlerts.KEY_COUNTRY)), "settings stored");
                check(audit.stream().anyMatch(s -> s.startsWith("LOGIN_ALERTS_SETTINGS|") && s.contains("discord=true")), "change audited");

                // the tracker follows the stored settings at once
                tracker.observe("Mia", CHROME_WIN, "203.0.113.5", "DE");
                tracker.observe("Mia", FIREFOX_LINUX, "203.0.113.5", "DE");
                check(discord.size() == 1 && !discord.get(0).contains("203.0.113.5"), "Discord on after saving, masked");

                String readOnly = SessionsModuleView.settingsFor(host(config, audit, "mia"));
                check(readOnly.contains("disabled") && readOnly.contains("Only the main admin"), "others see the settings read-only");
            } finally {
                SessionAccess.Holder.uninstall(access);
            }
        } finally {
            try (var walk = Files.walk(dir)) {
                walk.sorted(java.util.Comparator.reverseOrder()).forEach(p -> p.toFile().delete());
            }
        }
    }

    /** The settings tab as another user sees it (the section supplier reads the host's current user). */
    private static final class SessionsModuleView {
        static String settingsFor(FeatureHost host) {
            SessionsModule module = new SessionsModule();
            module.onEnable(host);
            return module.settingsSections().get(0).html().get();
        }
    }

    private static void check(boolean condition, String message) {
        if (!condition) {
            throw new AssertionError("LoginAlertsTest: " + message);
        }
    }
}
