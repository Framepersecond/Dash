package dash.security;

import dash.feature.FeatureHost;
import dash.feature.FeatureModule;
import dash.feature.FeatureRequest;
import dash.feature.FeatureResponse;
import dash.sessions.DeviceInfo;
import dash.sessions.DeviceTracker;
import dash.sessions.SessionAccess;
import dash.sessions.SessionsModule;

import java.lang.reflect.Proxy;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicLong;

/**
 * Wave 2 / H2: User-Agent families, coarse address and device fingerprint, new-device tracker (first device silent, alerts,
 * admin alert to the main admin, persistence), the session store with details, and the sessions module handlers
 * (own list, revoke one / others, the main admin's view, ownership rules).
 */
final class SessionsTest {
    private static final String CHROME_WIN = "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/130.0.0.0 Safari/537.36";
    private static final String CHROME_WIN_NEWER = "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/140.2.0.0 Safari/537.36";
    private static final String EDGE_WIN = CHROME_WIN + " Edg/130.0.0.0";
    private static final String FIREFOX_LINUX = "Mozilla/5.0 (X11; Linux x86_64; rv:131.0) Gecko/20100101 Firefox/131.0";
    private static final String SAFARI_IPHONE = "Mozilla/5.0 (iPhone; CPU iPhone OS 17_5 like Mac OS X) AppleWebKit/605.1.15 (KHTML, like Gecko) Version/17.5 Mobile/15E148 Safari/604.1";
    private static final String SAFARI_MAC = "Mozilla/5.0 (Macintosh; Intel Mac OS X 10_15_7) AppleWebKit/605.1.15 (KHTML, like Gecko) Version/17.4 Safari/605.1.15";
    private static final String CHROME_ANDROID = "Mozilla/5.0 (Linux; Android 14; Pixel 8) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/130.0.0.0 Mobile Safari/537.36";
    private static final String ANDROID_TABLET = "Mozilla/5.0 (Linux; Android 13; SM-X700) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/130.0.0.0 Safari/537.36";

    private SessionsTest() {
    }

    static void run() throws Exception {
        userAgents();
        networks();
        fingerprints();
        tracker();
        store();
        module();
        System.out.println("SessionsTest: all checks passed");
    }

    private static void userAgents() {
        expect(CHROME_WIN, "Chrome on Windows", "Desktop");
        expect(EDGE_WIN, "Edge on Windows", "Desktop");
        expect(FIREFOX_LINUX, "Firefox on Linux", "Desktop");
        expect(SAFARI_IPHONE, "Safari on iOS", "Mobile");
        expect(SAFARI_MAC, "Safari on macOS", "Desktop");
        expect(CHROME_ANDROID, "Chrome on Android", "Mobile");
        expect(ANDROID_TABLET, "Chrome on Android", "Tablet");
        expect("curl/8.5.0", "curl on Unknown OS", "Tool");
        expect("python-requests/2.31.0", "Python on Unknown OS", "Tool");
        expect("", "Unknown browser on Unknown OS", "Desktop");
        expect(null, "Unknown browser on Unknown OS", "Desktop");
        check(DeviceInfo.parse(SAFARI_IPHONE).icon().equals("smartphone") && DeviceInfo.parse(CHROME_WIN).icon().equals("computer"), "icons");
    }

    private static void expect(String ua, String label, String type) {
        DeviceInfo info = DeviceInfo.parse(ua);
        check(info.label().equals(label) && info.type().equals(type), "UA '" + ua + "' -> " + info);
    }

    private static void networks() {
        check(DeviceInfo.coarseIp("203.0.113.77").equals("203.0.113.0/24"), "IPv4 /24");
        check(DeviceInfo.coarseIp("2001:db8:abcd:12:1:2:3:4").equals("2001:db8:abcd::/48"), "IPv6 /48");
        check(DeviceInfo.coarseIp("[2001:db8:abcd::1]").equals("2001:db8:abcd::/48"), "bracketed IPv6");
        check(DeviceInfo.coarseIp("::ffff:198.51.100.9").equals("198.51.100.0/24"), "IPv4-mapped IPv6");
        check(DeviceInfo.coarseIp("fe80::1%eth0").equals("fe80:0:0::/48"), "zone id dropped");
        for (String bad : new String[] {null, "", "not an ip", "example.org", "1.2.3", "999.1.1.1", "1.2.3.4.5", "x".repeat(100)}) {
            check(DeviceInfo.coarseIp(bad).equals("unknown") || bad != null && bad.equals("999.1.1.1") && DeviceInfo.coarseIp(bad).equals("unknown"),
                    "garbage address is unknown: " + bad);
        }
    }

    private static void fingerprints() {
        String base = DeviceInfo.fingerprint("Alex", CHROME_WIN, "203.0.113.5");
        check(base.matches("[0-9a-f]{64}"), "fingerprint is a SHA-256 hex");
        check(base.equals(DeviceInfo.fingerprint("alex", CHROME_WIN_NEWER, "203.0.113.200")), "browser update and same /24 stay the same device");
        check(!base.equals(DeviceInfo.fingerprint("Alex", EDGE_WIN, "203.0.113.5")), "other browser family differs");
        check(!base.equals(DeviceInfo.fingerprint("Alex", FIREFOX_LINUX, "203.0.113.5")), "other system differs");
        check(!base.equals(DeviceInfo.fingerprint("Alex", CHROME_WIN, "203.0.114.5")), "other /24 differs");
        check(!base.equals(DeviceInfo.fingerprint("Bob", CHROME_WIN, "203.0.113.5")), "other user differs");
        check(!base.contains("203") && !base.contains("Chrome"), "no readable input in the hash");
    }

    private static final class Log {
        final List<String> audit = new ArrayList<>();
        final List<String> notes = new ArrayList<>();
    }

    private static DeviceTracker newTracker(Path file, Log log, AtomicLong clock) {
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
        DeviceTracker tracker = new DeviceTracker(file, dir, (a, d, u, i) -> log.audit.add(a + "|" + d + "|" + u + "|" + i),
                (t, m) -> log.notes.add(t + "|" + m), clock::get);
        // Discord is off by default since the login-alert settings; these checks cover the notification itself.
        tracker.configureAlerts(() -> new dash.sessions.LoginAlerts.Settings(true, false, true), null);
        return tracker;
    }

    private static void tracker() throws Exception {
        Path dir = Files.createTempDirectory("dash-sessions-test");
        try {
            Path file = dir.resolve("devices.dat");
            Log log = new Log();
            AtomicLong clock = new AtomicLong(1_000_000);
            DeviceTracker t = newTracker(file, log, clock);
            check(t.observe("Mia", CHROME_WIN, "203.0.113.5") == DeviceTracker.Outcome.FIRST_DEVICE, "first device is learned silently");
            check(t.unseen("Mia") == 0 && t.alerts("Mia").isEmpty() && log.notes.isEmpty(), "no alert for the first device");
            check(log.audit.stream().anyMatch(s -> s.startsWith("DEVICE_FIRST|")), "first device is audited");
            check(t.observe("Mia", CHROME_WIN_NEWER, "203.0.113.99") == DeviceTracker.Outcome.KNOWN, "same family and network is known");
            check(t.observe("Mia", FIREFOX_LINUX, "198.51.100.4") == DeviceTracker.Outcome.NEW_DEVICE, "other device alerts");
            check(t.unseen("Mia") == 1, "one unseen alert");
            DeviceTracker.Alert alert = t.alerts("Mia").get(0);
            check(alert.kind().equals("device") && alert.label().equals("Firefox on Linux") && alert.ip().equals("198.51.100.4") && !alert.seen(), "alert content");
            check(log.audit.stream().anyMatch(s -> s.startsWith("NEW_DEVICE|") && s.contains("Firefox on Linux") && s.contains("198.51.100.0/24")), "audit entry");
            check(log.notes.size() == 1 && log.notes.get(0).contains("Mia") && log.notes.get(0).contains("Firefox on Linux"), "webhook notification once");
            check(t.alerts("root").isEmpty(), "a normal user's device is not the main admin's business");
            check(t.observe("Mia", FIREFOX_LINUX, "198.51.100.4") == DeviceTracker.Outcome.KNOWN, "the new device is known afterwards");
            check(log.notes.size() == 1, "no second notification");

            // admins: the main admin hears about it
            t.observe("Boss", CHROME_WIN, "203.0.113.5");
            check(t.observe("Boss", SAFARI_MAC, "203.0.113.5") == DeviceTracker.Outcome.NEW_DEVICE, "admin new device");
            check(t.unseen("Boss") == 1 && t.unseen("root") == 1, "admin and main admin are alerted");
            DeviceTracker.Alert adminAlert = t.alerts("root").get(0);
            check(adminAlert.kind().equals("admin-device") && adminAlert.subject().equals("Boss"), "main admin alert names the admin");
            check(log.audit.stream().anyMatch(s -> s.startsWith("NEW_DEVICE|") && s.contains("admin=true")), "admin flag in audit");
            t.observe("root", CHROME_WIN, "203.0.113.5");
            t.observe("root", FIREFOX_LINUX, "203.0.113.5");
            check(t.unseen("root") == 2, "the main admin's own new device gives one alert (not two)");

            // reading
            t.markSeen("Mia");
            check(t.unseen("Mia") == 0 && t.alerts("Mia").size() == 1 && t.alerts("Mia").get(0).seen(), "marked read, history kept");
            check(t.unseen("Boss") == 1, "other recipients untouched");

            // persistence
            DeviceTracker again = newTracker(file, new Log(), clock);
            check(again.unseen("Boss") == 1 && again.unseen("root") == 2 && again.alerts("Mia").size() == 1, "alerts survive a restart");
            check(again.devices("mia").size() == 2, "known devices survive a restart");
            check(again.observe("Mia", FIREFOX_LINUX, "198.51.100.77") == DeviceTracker.Outcome.KNOWN, "known device after restart");
            String raw = Files.readString(file);
            check(!raw.contains("Mia") && !raw.contains("Firefox") && !raw.contains("198.51"), "the file holds encoded values only");

            // notes and cleanup
            again.note("Mia", "revoked", "root", "Chrome on Windows", "1.2.3.4");
            check(again.unseen("Mia") == 1 && again.alerts("Mia").get(0).kind().equals("revoked"), "note");
            again.forgetUser("Mia");
            check(again.alerts("Mia").isEmpty() && again.devices("Mia").isEmpty(), "deleted user is forgotten");

            // bounds
            DeviceTracker bounded = newTracker(dir.resolve("b.dat"), new Log(), clock);
            bounded.observe("Zed", CHROME_WIN, "10.0.0.1");
            for (int i = 0; i < DeviceTracker.MAX_DEVICES + 15; i++) {
                bounded.observe("Zed", CHROME_WIN, "10." + (i % 250) + "." + (i / 250) + ".1");
            }
            check(bounded.devices("Zed").size() <= DeviceTracker.MAX_DEVICES, "device list is bounded");
            check(bounded.alerts("Zed").size() <= DeviceTracker.MAX_ALERTS, "alert list is bounded");

            // a damaged file starts clean instead of failing
            Files.writeString(dir.resolve("c.dat"), "d\tnot-base64!!\tx\ngarbage\na\t1\n");
            check(newTracker(dir.resolve("c.dat"), new Log(), clock).unseen("Mia") == 0, "damaged lines are ignored");
            // an audit/notifier failure never breaks the sign-in
            DeviceTracker angry = new DeviceTracker(dir.resolve("d.dat"), null, (a, d, u, i) -> {
                throw new IllegalStateException("audit down");
            }, (x, y) -> {
                throw new IllegalStateException("hook down");
            });
            angry.observe("Q", CHROME_WIN, "1.1.1.1");
            check(angry.observe("Q", FIREFOX_LINUX, "1.1.1.1") == DeviceTracker.Outcome.NEW_DEVICE, "failing sinks do not throw");
        } finally {
            try (var walk = Files.walk(dir)) {
                walk.sorted(java.util.Comparator.reverseOrder()).forEach(p -> p.toFile().delete());
            }
        }
    }

    private static void store() throws Exception {
        Path dir = Files.createTempDirectory("dash-sessions-store");
        try {
            Path file = dir.resolve("sessions.dat");
            long future = System.currentTimeMillis() + 600_000;
            Map<String, SessionStore.Saved> in = new java.util.HashMap<>();
            in.put(SessionStore.hash("tok1"), new SessionStore.Saved("Alex", future, "abcdef0123456789abcdef01", 111L, 222L, CHROME_WIN, "203.0.113.9"));
            in.put(SessionStore.hash("tok2"), new SessionStore.Saved("Bob", future));
            SessionStore.save(file, in);
            String raw = Files.readString(file);
            check(!raw.contains("tok1") && !raw.contains("Chrome") && !raw.contains("203.0.113"), "store holds hashes and encoded values only");
            // legacy line (3 fields) next to a new one
            Files.writeString(file, raw + SessionStore.hash("old") + "\t" + future + "\t" + java.util.Base64.getUrlEncoder().withoutPadding()
                    .encodeToString("Cy".getBytes()) + "\n");
            Map<String, SessionStore.Saved> out = SessionStore.load(file);
            SessionStore.Saved one = out.get(SessionStore.hash("tok1"));
            check(one != null && one.id().equals("abcdef0123456789abcdef01") && one.created() == 111L && one.lastSeen() == 222L
                    && one.userAgent().equals(CHROME_WIN) && one.ip().equals("203.0.113.9"), "details round trip");
            check(out.get(SessionStore.hash("tok2")).id().isEmpty() && out.get(SessionStore.hash("old")).username().equals("Cy"), "sessions without details load");
            check(!Files.exists(file), "the file is consumed on load");
        } finally {
            try (var walk = Files.walk(dir)) {
                walk.sorted(java.util.Comparator.reverseOrder()).forEach(p -> p.toFile().delete());
            }
        }
    }

    // ------------------------------------------------------------------ module

    private static final class FakeAccess implements SessionAccess {
        final List<Entry> all = new ArrayList<>();
        final DeviceTracker tracker;

        FakeAccess(DeviceTracker tracker) {
            this.tracker = tracker;
        }

        @Override
        public List<Entry> list(String user) {
            return all.stream().filter(e -> e.user().equalsIgnoreCase(user)).toList();
        }

        @Override
        public List<Entry> listAll() {
            return List.copyOf(all);
        }

        @Override
        public boolean revoke(String id) {
            return all.removeIf(e -> e.id().equals(id));
        }

        @Override
        public int revokeOthers(String user, String exceptId) {
            int before = all.size();
            all.removeIf(e -> e.user().equalsIgnoreCase(user) && !e.id().equals(exceptId));
            return before - all.size();
        }

        @Override
        public int revokeAll(String user) {
            return revokeOthers(user, null);
        }

        @Override
        public DeviceTracker devices() {
            return tracker;
        }
    }

    private static FeatureHost host(List<String> audit) {
        return (FeatureHost) Proxy.newProxyInstance(SessionsTest.class.getClassLoader(), new Class<?>[] {FeatureHost.class}, (proxy, method, args) -> {
            switch (method.getName()) {
                case "audit" -> audit.add(args[0] + "|" + args[1] + "|" + args[2]);
                case "isMainAdmin" -> {
                    return "root".equalsIgnoreCase(String.valueOf(args[0]));
                }
                case "currentUser" -> {
                    return "mia";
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

    private static FeatureRequest request(FeatureHost host, String method, String path, Map<String, String> query, Map<String, String> form,
            String user, String sessionId) {
        return new FeatureRequest(method, path, query, form, "", Map.of(), user, "198.51.100.1", "root".equals(user), host, sessionId);
    }

    private static FeatureResponse call(SessionsModule m, FeatureRequest r) throws Exception {
        for (FeatureModule.Route route : m.routes()) {
            if (route.path().equals(r.path()) && route.methods().contains(r.method())) {
                if (route.mainAdminOnly() && !r.isMainAdmin()) {
                    return FeatureResponse.error(403, "main admin only");
                }
                return route.handler().handle(r);
            }
        }
        throw new AssertionError("no route " + r.method() + " " + r.path());
    }

    private static void module() throws Exception {
        Path dir = Files.createTempDirectory("dash-sessions-module");
        try {
            Log log = new Log();
            AtomicLong clock = new AtomicLong(5_000_000);
            DeviceTracker tracker = newTracker(dir.resolve("devices.dat"), log, clock);
            FakeAccess access = new FakeAccess(tracker);
            long now = System.currentTimeMillis();
            access.all.add(new SessionAccess.Entry("aaaaaaaaaaaaaaaaaaaaaaaa", "Mia", CHROME_WIN, "203.0.113.5", now - 5000, now, now + 3600_000, false));
            access.all.add(new SessionAccess.Entry("bbbbbbbbbbbbbbbbbbbbbbbb", "Mia", SAFARI_IPHONE, "198.51.100.8", now - 9000, now - 4000, now + 3600_000, false));
            access.all.add(new SessionAccess.Entry("cccccccccccccccccccccccc", "Mia", FIREFOX_LINUX, "192.0.2.4", 0, 0, now + 3600_000, false));
            access.all.add(new SessionAccess.Entry("dddddddddddddddddddddddd", "Bob", EDGE_WIN, "192.0.2.77", now - 100, now, now + 3600_000, true));
            access.all.add(new SessionAccess.Entry("eeeeeeeeeeeeeeeeeeeeeeee", "root", CHROME_WIN, "203.0.113.5", now - 100, now, now + 3600_000, false));
            SessionAccess.Holder.install(access);
            List<String> audit = new ArrayList<>();
            FeatureHost host = host(audit);
            SessionsModule module = new SessionsModule();
            module.onEnable(host);
            try {
                check(module.navItems().size() == 1 && module.navItems().get(0).badge().getAsInt() == 0, "nav entry, badge 0");
                tracker.note("mia", "revoked", "root", "x", "");
                check(module.navItems().get(0).badge().getAsInt() == 1, "badge counts unread alerts of the current user");

                FeatureResponse page = call(module, request(host, "GET", "/sessions", Map.of(), Map.of(), "Mia", "aaaaaaaaaaaaaaaaaaaaaaaa"));
                String html = page.body();
                check(page.status() == 200 && html.contains("Chrome on Windows") && html.contains("Safari on iOS") && html.contains("Firefox on Linux"), "own sessions listed");
                check(html.contains("This device") && html.contains("203.0.113.5") && html.contains("before the last restart"), "current marker, IP, restored session");
                check(!html.contains("Edge on Windows") && !html.contains("All users"), "no foreign sessions for a normal user");
                check(!html.contains("aaaaaaaaaaaaaaaaaaaaaaaa"), "the current session has no sign-out form");
                check(html.contains("bbbbbbbbbbbbbbbbbbbbbbbb") && html.contains("Sign out all other sessions"), "other sessions can be signed out");
                check(module.navItems().get(0).badge().getAsInt() == 0, "viewing the page reads the alerts");

                // revoke: ownership and current
                FeatureResponse r = call(module, request(host, "POST", "/sessions/revoke", Map.of(), Map.of("id", "dddddddddddddddddddddddd"), "Mia", "aaaaaaaaaaaaaaaaaaaaaaaa"));
                check(r.body().contains("m=unknown") && access.all.size() == 5, "a user cannot end somebody else's session");
                r = call(module, request(host, "POST", "/sessions/revoke", Map.of(), Map.of("id", "aaaaaaaaaaaaaaaaaaaaaaaa"), "Mia", "aaaaaaaaaaaaaaaaaaaaaaaa"));
                check(r.body().contains("m=current") && access.all.size() == 5, "the current session is not ended from the list");
                r = call(module, request(host, "POST", "/sessions/revoke", Map.of(), Map.of("id", "bbbbbbbbbbbbbbbbbbbbbbbb"), "Mia", "aaaaaaaaaaaaaaaaaaaaaaaa"));
                check(r.body().contains("m=revoked") && access.all.size() == 4 && audit.stream().anyMatch(s -> s.startsWith("SESSION_REVOKED|") && s.contains("Safari on iOS")), "own session ended and audited");
                r = call(module, request(host, "POST", "/sessions/revoke", Map.of(), Map.of("id", "nope"), "Mia", "aaaaaaaaaaaaaaaaaaaaaaaa"));
                check(r.body().contains("m=unknown"), "unknown id");
                r = call(module, request(host, "POST", "/sessions/revoke-others", Map.of(), Map.of(), "Mia", "aaaaaaaaaaaaaaaaaaaaaaaa"));
                check(r.body().contains("m=others") && access.list("Mia").size() == 1 && access.list("Mia").get(0).id().startsWith("aaaa")
                        && access.list("Bob").size() == 1 && audit.stream().anyMatch(s -> s.startsWith("SESSIONS_REVOKED_OTHERS|")), "all other own sessions ended, others untouched");
                r = call(module, request(host, "POST", "/sessions/revoke-user", Map.of(), Map.of("user", "Bob"), "Mia", "aaaaaaaaaaaaaaaaaaaaaaaa"));
                check(r.status() == 403 && access.list("Bob").size() == 1, "revoke-user is main admin only");

                // main admin
                FeatureResponse admin = call(module, request(host, "GET", "/sessions", Map.of(), Map.of(), "root", "eeeeeeeeeeeeeeeeeeeeeeee"));
                check(admin.body().contains("All users") && admin.body().contains("Bob") && admin.body().contains("Edge on Windows") && admin.body().contains("NeoDash"), "main admin sees other users");
                access.all.add(new SessionAccess.Entry("ffffffffffffffffffffffff", "Mia", FIREFOX_LINUX, "192.0.2.9", now, now, now + 3600_000, false));
                r = call(module, request(host, "POST", "/sessions/revoke", Map.of(), Map.of("id", "ffffffffffffffffffffffff"), "root", "eeeeeeeeeeeeeeeeeeeeeeee"));
                check(r.body().contains("m=revoked") && access.list("Mia").size() == 1 && audit.stream().anyMatch(s -> s.contains("by_admin=true")), "main admin ends a foreign session, audited as admin action");
                check(tracker.alerts("Mia").get(0).kind().equals("revoked") && tracker.alerts("Mia").get(0).subject().equals("root"), "the affected user gets a note");
                r = call(module, request(host, "POST", "/sessions/revoke-user", Map.of(), Map.of("user", "Bob"), "root", "eeeeeeeeeeeeeeeeeeeeeeee"));
                check(r.body().contains("m=user") && access.list("Bob").isEmpty() && audit.stream().anyMatch(s -> s.startsWith("SESSIONS_REVOKED_USER|")), "main admin ends all sessions of a user");
                r = call(module, request(host, "POST", "/sessions/revoke-user", Map.of(), Map.of("user", "ghost"), "root", "eeeeeeeeeeeeeeeeeeeeeeee"));
                check(r.body().contains("m=unknown"), "unknown user");
                access.all.add(new SessionAccess.Entry("1111111111111111aaaaaaaa", "root", CHROME_WIN, "203.0.113.6", now, now, now + 3600_000, false));
                r = call(module, request(host, "POST", "/sessions/revoke-user", Map.of(), Map.of("user", "root"), "root", "eeeeeeeeeeeeeeeeeeeeeeee"));
                check(access.list("root").size() == 1 && access.list("root").get(0).id().startsWith("eeee"), "revoke-user on yourself keeps the current session");

                // user names in the page are escaped
                access.all.add(new SessionAccess.Entry("2222222222222222bbbbbbbb", "<b>x</b>", "<script>alert(1)</script>", "<i>", now, now, now + 3600_000, false));
                String escaped = call(module, request(host, "GET", "/sessions", Map.of(), Map.of(), "root", "eeeeeeeeeeeeeeeeeeeeeeee")).body();
                check(!escaped.contains("<script>alert(1)</script>") && !escaped.contains("<b>x</b>"), "page output is escaped");
            } finally {
                SessionAccess.Holder.uninstall(access);
            }
            check(call(module, request(host, "GET", "/sessions", Map.of(), Map.of(), "Mia", "x")).body().contains("not available"), "no access installed -> notice");
            check(module.navItems().get(0).badge().getAsInt() == 0, "badge is 0 without access");
        } finally {
            try (var walk = Files.walk(dir)) {
                walk.sorted(java.util.Comparator.reverseOrder()).forEach(p -> p.toFile().delete());
            }
        }
    }

    private static void check(boolean condition, String message) {
        if (!condition) {
            throw new AssertionError("SessionsTest: " + message);
        }
    }
}
