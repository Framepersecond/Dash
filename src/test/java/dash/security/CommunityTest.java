package dash.security;

import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import dash.community.AdminUi;
import dash.community.AppealStore;
import dash.community.AppealsModule;
import dash.community.ApplicationStore;
import dash.community.CommunityPlatform;
import dash.community.FormGuard;
import dash.community.Incidents;
import dash.community.KeyedLimiter;
import dash.community.MojangClient;
import dash.community.NameRules;
import dash.community.StatusModule;
import dash.community.StatusView;
import dash.community.Uptime;
import dash.community.WhitelistApplyModule;
import dash.feature.FeatureHttp;
import dash.feature.FeatureModule;
import dash.feature.FeatureRegistry;
import dash.feature.FeatureResponse;
import dash.feature.PublicModule;
import dash.mcp.McpJson;
import dash.security.HttpSecurity;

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
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.Supplier;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Wave 5 / I1 + I2: public status page, whitelist applications, ban appeals. Platform-free logic (limiter, form guard, names,
 * uptime, incidents, stores and their state machines, Mojang lookup, status rendering) and the three modules over a real
 * in-process HTTP server with the production gate {@link FeatureHttp} (public routes: no session, rate limit, enumeration safety,
 * XSS, anti-abuse). Runs inside SecurityUtilitiesTest.
 */
public final class CommunityTest {
    private static final String S = "CommunityTest";

    private CommunityTest() {
    }

    /** Quick run outside Maven: {@code java -cp target/classes:target/test-classes:<deps> dash.security.CommunityTest}. */
    public static void main(String[] args) throws Exception {
        run();
    }

    public static void run() throws Exception {
        limiter();
        formGuard();
        names();
        uptime();
        incidents();
        applicationStore();
        appealStore();
        mojang();
        statusView();
        resolvePath();
        statusHttp();
        applyHttp();
        appealHttp();
        dash.web.StaffViewTest.run();
        TicketConversationTest.run();
        System.out.println("CommunityTest: all checks passed");
    }

    private static double num(Object value) {
        return ((Number) value).doubleValue();
    }

    private static void ok(boolean condition, String message) {
        OpsTestKit.check(S, condition, message);
    }

    // ------------------------------------------------------------------ platform-free

    private static void limiter() {
        AtomicLong now = new AtomicLong(1_000);
        KeyedLimiter l = new KeyedLimiter(3, 10_000, 16, now::get);
        ok(l.allow("a") && l.allow("a") && l.allow("a"), "three hits pass");
        ok(!l.allow("a") && l.blocked("a"), "fourth is refused");
        ok(l.allow("b"), "other key unaffected");
        ok(l.retryAfterSeconds("a") >= 1 && l.retryAfterSeconds("a") <= 10, "retry after");
        now.addAndGet(10_001);
        ok(l.allow("a") && !l.blocked("a"), "window slides");
        for (int i = 0; i < 100; i++) {
            l.allow("k" + i);
        }
        ok(l.trackedKeys() <= 16, "key table is capped: " + l.trackedKeys());
        ok(!l.allow("fresh-key-when-full") || l.trackedKeys() <= 16, "a full table never grows");
    }

    private static void formGuard() {
        AtomicLong now = new AtomicLong(1_000_000);
        FormGuard g = new FormGuard(now::get, 4_000, 3_600_000);
        String t = g.issue("apply");
        ok(g.check("apply", t, "") == FormGuard.Verdict.TOO_FAST, "immediately: too fast");
        now.addAndGet(5_000);
        ok(g.check("apply", t, "") == FormGuard.Verdict.OK, "after 5s ok");
        ok(g.check("appeal", t, "") == FormGuard.Verdict.INVALID, "other purpose refused");
        ok(g.check("apply", t, "http://spam") == FormGuard.Verdict.HONEYPOT, "honeypot filled");
        ok(g.check("apply", null, null) == FormGuard.Verdict.MISSING && g.check("apply", "", "") == FormGuard.Verdict.MISSING, "missing token");
        ok(g.check("apply", "a.b.c", "") == FormGuard.Verdict.INVALID && g.check("apply", "x".repeat(300), "") == FormGuard.Verdict.INVALID, "garbage");
        String[] parts = t.split("\\.");
        ok(g.check("apply", parts[0] + "1." + parts[1] + "." + parts[2], "") == FormGuard.Verdict.INVALID, "changed time breaks the mac");
        now.addAndGet(3_700_000);
        ok(g.check("apply", t, "") == FormGuard.Verdict.EXPIRED, "old token expired");
        FormGuard other = new FormGuard(now::get, 0, 3_600_000);
        ok(other.check("apply", other.issue("apply"), "") == FormGuard.Verdict.OK, "own token ok with no minimum age");
        ok(other.check("apply", t, "") == FormGuard.Verdict.INVALID, "token of another secret (restart) refused");
        ok(!FormGuard.message(FormGuard.Verdict.INVALID).isEmpty() && FormGuard.message(FormGuard.Verdict.OK).isEmpty(), "messages");
    }

    private static void names() {
        ok(NameRules.validName("Steve") && NameRules.validName("a_b") && NameRules.validName("A234567890123456"), "valid names");
        ok(!NameRules.validName("ab") && !NameRules.validName("A2345678901234567") && !NameRules.validName("a b") && !NameRules.validName("ä") && !NameRules.validName("<b>x</b>")
                && !NameRules.validName(null) && !NameRules.validName(""), "invalid names");
        ok("Steve".equals(NameRules.cleanName("  Steve ")) && NameRules.cleanName("St eve") == null, "clean name");
        ok(NameRules.key("StEvE").equals("steve"), "key");
        ok("123e4567-e89b-12d3-a456-426614174000".equals(NameRules.normalizeUuid("123E4567E89B12D3A456426614174000")), "uuid plain");
        ok(NameRules.normalizeUuid("nope") == null, "uuid invalid");
        ok(NameRules.cleanDiscord("name#1234") != null && NameRules.cleanDiscord("@some.one") != null && NameRules.cleanDiscord("<script>") == null && NameRules.cleanDiscord("") == null, "discord");
        ok("ab".equals(NameRules.text("a\u0000‮b", 10)), "control and bidi characters dropped");
        ok("a b".equals(NameRules.line("a\n\n  b", 10)) && NameRules.text("x".repeat(50), 10).length() == 10, "line and limit");
    }

    private static void uptime() {
        Uptime u = new Uptime();
        ok(u.percent(100, 60) == -1 && !u.hasData(), "no data");
        for (long m = 1; m <= 100; m++) {
            u.record(m, Uptime.UP);
        }
        ok(u.percent(100, 60) == 100.0, "all up");
        for (long m = 101; m <= 110; m++) {
            u.record(m, Uptime.DOWN);
        }
        double p = u.percent(110, 110);
        ok(Math.abs(p - Math.floor(100 * 10000.0 / 110) / 100.0) < 0.001, "100 up of 110: " + p);
        for (long m = 111; m <= 120; m++) {
            u.record(m, Uptime.PLANNED);
        }
        ok(u.percent(120, 120) == Math.floor(100 * 10000.0 / 110) / 100.0, "planned minutes count neither way");
        // gap after a crash: down; after a clean stop: first 15 planned
        Uptime g = new Uptime();
        g.record(1000, Uptime.UP);
        g.fillGap(1030, false, 15);
        ok(g.stateAt(1001) == Uptime.DOWN && g.stateAt(1029) == Uptime.DOWN && g.latestMinute() == 1029, "crash gap is down");
        Uptime c = new Uptime();
        c.record(1000, Uptime.UP);
        c.fillGap(1030, true, 15);
        ok(c.stateAt(1001) == Uptime.PLANNED && c.stateAt(1015) == Uptime.PLANNED && c.stateAt(1016) == Uptime.DOWN, "clean stop: 15 planned, then down");
        Uptime none = new Uptime();
        none.fillGap(500, false, 15);
        ok(!none.hasData(), "no gap without history");
        // ring: samples older than 30 days fall out
        Uptime ring = new Uptime();
        ring.record(0, Uptime.DOWN);
        ring.record(Uptime.CAPACITY + 5, Uptime.UP);
        ok(ring.stateAt(0) == Uptime.NONE && ring.stateAt(Uptime.CAPACITY + 5) == Uptime.UP, "ring wraps");
        ok(ring.percent(Uptime.CAPACITY + 5, Uptime.CAPACITY) == 100.0, "old down minute is gone");
        Uptime big = new Uptime();
        big.record(10, Uptime.UP);
        big.record(10 + 3L * Uptime.CAPACITY, Uptime.UP);
        ok(big.stateAt(10) == Uptime.NONE, "huge jump clears the ring");
        // 24h / 7d / 30d windows and daily bars
        Uptime w = new Uptime();
        long now = 50_000;
        for (long m = now - 43_199; m <= now; m++) {
            w.record(m, m > now - 1440 ? Uptime.UP : Uptime.DOWN);
        }
        ok(w.percent(now, 1440) == 100.0 && w.percent(now, 7 * 1440) < 20 && w.percent(now, 30 * 1440) < 5, "windows differ");
        List<Double> bars = w.dailyBars(now, 30);
        ok(bars.size() == 30 && bars.get(29) == 100.0 && bars.get(0) == 0.0, "daily bars");
        // persistence
        Uptime back = Uptime.parse(w.serialize());
        ok(back.latestMinute() == now && back.percent(now, 1440) == 100.0 && back.percent(now, 30 * 1440) == w.percent(now, 30 * 1440), "round trip");
        ok(w.serialize().length() < 20_000, "compact: " + w.serialize().length());
        ok(!Uptime.parse("garbage").hasData() && !Uptime.parse(null).hasData() && !Uptime.parse("v1\n5\nAAAA").hasData(), "damaged data is ignored");
    }

    private static void incidents() throws Exception {
        Path dir = Files.createTempDirectory("dash-inc");
        Path file = dir.resolve("i.txt");
        Incidents inc = new Incidents(file);
        Incidents.Result created = inc.create("Lag spike", "We are looking", "minor", "alice", 1000);
        ok(created.ok() && inc.openCount() == 1, "create");
        ok(!inc.create("", "x", "minor", "a", 1).ok() && !inc.create("t", "x", "bogus", "a", 1).ok(), "validation");
        ok(inc.update(created.id(), "Lag spike 2", "Found it", "monitoring", "major", 2000).ok(), "update");
        ok(inc.find(created.id()).get().status() == Incidents.Status.MONITORING && inc.find(created.id()).get().impact() == Incidents.Impact.MAJOR, "fields");
        ok(!inc.update(created.id(), "t", "x", "weird", "", 3).ok() && !inc.update("nope", "t", "x", "", "", 3).ok(), "bad status / unknown id");
        ok(inc.resolve(created.id(), 3000).ok() && inc.openCount() == 0 && inc.find(created.id()).get().resolvedAt() == 3000, "resolve");
        ok(inc.resolve(created.id(), 4000).ok() && inc.find(created.id()).get().resolvedAt() == 3000, "resolving twice keeps the time");
        ok(inc.update(created.id(), "Back again", "", "investigating", "", 5000).ok() && inc.openCount() == 1 && inc.find(created.id()).get().resolvedAt() == 0, "reopen");
        // automatic ones
        ok(inc.openAuto("restart", "Restart", "text", Incidents.Impact.MAINTENANCE, 6000).isPresent(), "auto open");
        ok(inc.openAuto("restart", "Restart", "text", Incidents.Impact.MAINTENANCE, 6001).isEmpty(), "one open per key");
        ok(inc.hasOpenAuto("restart") && inc.resolveAuto("restart", 7000) && !inc.hasOpenAuto("restart") && !inc.resolveAuto("restart", 7001), "auto resolve");
        ok(inc.openAuto("restart", "Restart", "text", Incidents.Impact.MAINTENANCE, 8000).isPresent(), "can open again after resolve");
        inc.addResolved("outage", "Unavailable", "back", Incidents.Impact.MAJOR, 100, 200);
        ok(inc.find(inc.all().get(0).id()).get().status() == Incidents.Status.RESOLVED, "addResolved");
        // visibility window
        long now = 100L * 86_400_000L;
        inc.addResolved("old", "Ancient", "x", Incidents.Impact.MINOR, now - 40L * 86_400_000L, now - 40L * 86_400_000L);
        List<Incidents.Incident> visible = inc.visible(now, 14, 20);
        ok(visible.stream().noneMatch(i -> i.title().equals("Ancient")), "resolved long ago is hidden");
        ok(inc.visible(now, 90, 20).stream().anyMatch(i -> i.title().equals("Ancient")), "within the window it shows");
        ok(inc.visible(now, 90, 2).size() == 2, "limit");
        // persistence and limits
        Incidents reloaded = new Incidents(file);
        ok(reloaded.all().size() == inc.all().size() && reloaded.find(created.id()).isPresent(), "persisted");
        Incidents.Result longText = inc.create("T".repeat(500), "x".repeat(5000), "minor", "a", 9);
        ok(longText.ok() && inc.find(longText.id()).get().title().length() == Incidents.MAX_TITLE && inc.find(longText.id()).get().text().length() == Incidents.MAX_TEXT, "title and text are cut");
        for (int i = 0; i < 260; i++) {
            inc.addResolved("bulk", "b" + i, "x", Incidents.Impact.NONE, i, i);
        }
        ok(inc.all().size() <= Incidents.MAX_KEPT && inc.openCount() >= 1, "bounded, open ones are kept");
        ok(inc.delete(created.id()).ok() && !inc.delete(created.id()).ok(), "delete");
        Files.writeString(file, "###\nnot|valid\n");
        ok(new Incidents(file).all().isEmpty(), "damaged file is ignored");
    }

    private static void applicationStore() throws Exception {
        Path dir = Files.createTempDirectory("dash-apps");
        Path file = dir.resolve("a.txt");
        ApplicationStore s = new ApplicationStore(file);
        ApplicationStore.Submitted one = s.submit("Alice", "", "alice#1234", List.of("because", "second"), "none", null, 10, 1000);
        ok(one.ok() && s.pendingCount() == 1 && !one.token().isEmpty(), "submit");
        ok(Files.readString(file).indexOf(one.token()) < 0, "the token is not stored in clear");
        ok(!s.submit("alice", "", "", List.of(), "none", null, 10, 1001).ok(), "one pending per name (case-insensitive)");
        ok(!s.submit("Bob", "", "", List.of(), "none", null, 1, 1002).ok(), "pending cap");
        ok(s.byToken(one.token()).isPresent() && s.byToken("short").isEmpty() && s.byToken(one.token() + "x").isEmpty() && s.byToken(null).isEmpty(), "token lookup");
        ok(s.decide("zzz", true, "m", "", "", true, 5).message().contains("not found"), "unknown id");
        ApplicationStore.Decision approved = s.decide(one.id(), true, "mod", "fine", "", true, 2000);
        ok(approved.ok() && approved.application().status() == ApplicationStore.Status.APPROVED && approved.application().welcomePending(), "approve");
        ok(!s.decide(one.id(), false, "mod", "x", "x", false, 2001).ok(), "a decision is final");
        ok(s.takeWelcome("ALICE") && !s.takeWelcome("alice"), "greeting once");
        ApplicationStore.Submitted two = s.submit("Carol", "", "", List.of("x"), "none", null, 10, 3000);
        ApplicationStore.Decision rejected = s.decide(two.id(), false, "mod", "staff note", "public text", false, 4000);
        ok(rejected.ok() && rejected.application().publicReason().equals("public text") && !rejected.application().welcomePending(), "reject");
        ApplicationStore.Submitted auto = s.submit("Banny", "", "", List.of(), "none", "banned", 1, 5000);
        ok(auto.ok() && s.byId(auto.id()).get().status() == ApplicationStore.Status.REJECTED && s.byId(auto.id()).get().publicReason().isEmpty(), "automatic rejection has no public reason");
        ok(s.purge(4000 + 86_400_000L * 29, 30) == 0, "not yet old enough");
        ok(s.purge(4000 + 86_400_000L * 31, 30) == 3, "decided ones past the retention are deleted");
        ok(s.purge(Long.MAX_VALUE / 2, 0) == 0, "0 days = keep");
        ApplicationStore.Submitted three = s.submit("Dave", "", "", List.of(), "none", null, 10, 99_999_999_999L);
        ok(s.purge(Long.MAX_VALUE / 2, 1) == 0 && s.byId(three.id()).isPresent(), "pending ones are never purged");
        ApplicationStore reload = new ApplicationStore(file);
        ok(reload.all().size() == s.all().size() && reload.byToken(three.token()).isPresent(), "persisted");
        ok(s.delete(three.id()) && !s.delete(three.id()), "delete");
    }

    private static void appealStore() throws Exception {
        Path dir = Files.createTempDirectory("dash-appeals");
        AppealStore s = new AppealStore(dir.resolve("a.txt"));
        CommunityPlatform.Ban ban = new CommunityPlatform.Ban("griefing", 500, "Mod1", 0);
        long day = 86_400_000L;
        AppealStore.Submitted free = s.submit("QaTestFree", "w", "u", "e", null, 1000);
        ok(free.status() == AppealStore.Status.NOT_BANNED && s.byId(free.id()).get().whyBanned().isEmpty(), "not banned: closed, text not kept");
        AppealStore.Submitted banned = s.submit("QaTestBanned", "why", "please", "ev", ban, 1000);
        ok(banned.status() == AppealStore.Status.OPEN && s.byId(banned.id()).get().banReason().equals("griefing") && s.byId(banned.id()).get().banSource().equals("Mod1"), "banned: open with the ban snapshot");
        ok(!banned.token().equals(free.token()), "tokens differ");
        AppealStore.Submitted dup = s.submit("qatestbanned", "again", "again", "", ban, 1001);
        ok(dup.status() == AppealStore.Status.DUPLICATE && s.openCount() == 1, "one open appeal per name");
        ok(s.decide("none", true, "x", "", 0, 5).message().contains("not found"), "unknown id");
        ok(!s.decide(free.id(), true, "x", "", 0, 5).ok() && !s.decide(dup.id(), true, "x", "", 0, 5).ok(), "automatic closes cannot be decided");
        AppealStore.Decision rej = s.decide(banned.id(), false, "mod", "no", 14, 2000);
        ok(rej.ok() && rej.appeal().cooldownUntil() == 2000 + 14 * day, "reject with cooldown");
        ok(!s.decide(banned.id(), true, "mod", "", 0, 2001).ok(), "final");
        ok(s.cooldownUntil("QATESTBANNED", 3000) == 2000 + 14 * day && s.cooldownUntil("Other", 3000) == 0, "cooldown is per name");
        ok(s.submit("QaTestBanned", "x", "y", "", ban, 3000).status() == AppealStore.Status.COOLDOWN, "cooldown blocks a new appeal");
        AppealStore.Submitted later = s.submit("QaTestBanned", "x", "y", "", ban, 2000 + 15 * day);
        ok(later.status() == AppealStore.Status.OPEN, "after the cooldown it is open again");
        AppealStore.Decision unban = s.decide(later.id(), true, "mod", "ok", 0, 2000 + 15 * day + 1);
        ok(unban.ok() && unban.appeal().status() == AppealStore.Status.UNBANNED && unban.appeal().cooldownUntil() == 0, "unban");
        ok(s.byToken(banned.token()).get().id().equals(banned.id()) && s.byToken("x".repeat(20)).isEmpty(), "token lookup");
        ok(!Files.readString(dir.resolve("a.txt")).contains(banned.token()), "token not stored in clear");
        int purged = s.purge(2000 + 15 * day + 31 * day, 30);
        ok(purged >= 2, "closed ones past retention go: " + purged);
        ok(new AppealStore(dir.resolve("a.txt")).all().size() == s.all().size(), "persisted");
    }

    private static void mojang() {
        MojangClient ok = new MojangClient(url -> {
            ok(url.endsWith("/Steve"), "url " + url);
            return new MojangClient.Reply(200, "{\"id\":\"8667ba71b85a4004af54457a9734eed7\",\"name\":\"Steve\"}");
        });
        MojangClient.Lookup found = ok.lookup("Steve");
        ok(found.kind() == MojangClient.Kind.FOUND && found.uuid().equals("8667ba71-b85a-4004-af54-457a9734eed7"), "found");
        ok(new MojangClient(url -> new MojangClient.Reply(404, "")).lookup("Nobody1").kind() == MojangClient.Kind.NOT_FOUND, "404");
        ok(new MojangClient(url -> new MojangClient.Reply(500, "x")).lookup("Nobody1").kind() == MojangClient.Kind.UNAVAILABLE, "500 = unavailable");
        ok(new MojangClient(url -> {
            throw new IOException("down");
        }).lookup("Nobody1").kind() == MojangClient.Kind.UNAVAILABLE, "network error = unavailable, not invalid");
        ok(new MojangClient(url -> new MojangClient.Reply(200, "not json")).lookup("Nobody1").kind() == MojangClient.Kind.UNAVAILABLE, "garbage");
        ok(new MojangClient(url -> new MojangClient.Reply(200, "{\"id\":\"zz\",\"name\":\"<b>\"}")).lookup("Nobody1").kind() == MojangClient.Kind.UNAVAILABLE, "bad fields");
        ok(new MojangClient(url -> {
            throw new AssertionError("must not call");
        }).lookup("a b").kind() == MojangClient.Kind.NOT_FOUND, "invalid names never leave the server");
    }

    private static StatusView.Snapshot snap(StatusView.State state, List<Incidents.Incident> incidents) {
        return new StatusView.Snapshot(1_700_000_000_000L, "My <b>Server</b>", state, 5, 20, StatusView.Band.DEGRADED, 16.4, 99.5, 99.0, 98.0,
                List.of(100.0, 99.0, -1.0), incidents, state == StatusView.State.MAINTENANCE, 0, 1_700_000_000_000L);
    }

    private static void statusView() {
        Incidents.Incident evil = new Incidents.Incident("abc", "", false, "<script>alert(1)</script>", "\"><img src=x onerror=alert(2)>", Incidents.Status.INVESTIGATING,
                Incidents.Impact.MINOR, 1_700_000_000_000L, 1_700_000_000_000L, 0, "alice");
        StatusView.Settings all = new StatusView.Settings(true, "My <b>Server</b>", true, true, true, false, true, true, true, true, 14);
        StatusView.Settings minimal = new StatusView.Settings(true, "S", false, false, false, false, false, false, false, false, 14);
        String htmlAll = StatusView.html(snap(StatusView.State.ONLINE, List.of(evil)), all, "/status.json", "/status/badge.svg");
        ok(!htmlAll.contains("<script>alert(1)") && htmlAll.contains("&lt;script&gt;alert(1)") && !htmlAll.contains("<img src=x"), "incident text is escaped in HTML");
        ok(!htmlAll.contains("<b>Server</b>") && htmlAll.contains("My &lt;b&gt;Server"), "server name is escaped");
        ok(htmlAll.contains("5 / 20") && htmlAll.contains("Slightly slow") && !htmlAll.contains("16.4"), "players and band, no raw TPS");
        String htmlMin = StatusView.html(snap(StatusView.State.ONLINE, List.of(evil)), minimal, "/status.json", "/status/badge.svg");
        ok(!htmlMin.contains("Players online") && !htmlMin.contains("Performance") && !htmlMin.contains("Uptime 24") && !htmlMin.contains("Incidents") && !htmlMin.contains("alert(1)")
                && !htmlMin.contains("Badge"), "every widget is opt-in");
        ok(htmlMin.contains("Online"), "the state is always there");
        String jsonAll = StatusView.json(snap(StatusView.State.ONLINE, List.of(evil)), all);
        Map<String, Object> parsed = McpJson.parseObject(jsonAll);
        ok("online".equals(parsed.get("status")) && parsed.containsKey("players") && parsed.containsKey("uptime") && parsed.containsKey("incidents") && parsed.containsKey("maintenance"), "json widgets");
        ok(!jsonAll.contains("<") && !jsonAll.contains(">"), "json has no raw angle brackets");
        ok(!jsonAll.contains("tps\":16") && McpJson.asObject(parsed.get("performance")).get("tps") == null, "no raw TPS unless enabled");
        StatusView.Settings numbers = new StatusView.Settings(true, "S", false, false, true, true, false, false, false, false, 14);
        ok(McpJson.asObject(McpJson.parseObject(StatusView.json(snap(StatusView.State.ONLINE, List.of()), numbers)).get("performance")).get("tps") != null, "TPS number when enabled");
        Map<String, Object> minJson = McpJson.parseObject(StatusView.json(snap(StatusView.State.ONLINE, List.of(evil)), minimal));
        ok(minJson.keySet().equals(Set.of("generatedAt", "name", "status", "lastSeen")), "minimal json: " + minJson.keySet());
        for (String text : List.of(jsonAll, htmlAll, StatusView.json(snap(StatusView.State.ONLINE, List.of()), minimal))) {
            ok(!text.matches("(?s).*\\b\\d{1,3}\\.\\d{1,3}\\.\\d{1,3}\\.\\d{1,3}\\b.*") || text.contains("1_700"), "no address-like text");
        }
        String badge = StatusView.badge(snap(StatusView.State.ONLINE, List.of()), all, "");
        ok(badge.startsWith("<svg") && badge.contains("online") && badge.contains("#2e9e5b"), "badge online");
        ok(StatusView.badge(snap(StatusView.State.MAINTENANCE, List.of()), all, "").contains("maintenance"), "badge maintenance");
        ok(StatusView.badge(snap(StatusView.State.ONLINE, List.of()), all, "uptime").contains("98.00%"), "uptime badge");
        ok(StatusView.badge(snap(StatusView.State.ONLINE, List.of()), minimal, "uptime").contains("online"), "uptime badge needs the uptime widget");
        ok(StatusView.Band.of(19.9) == StatusView.Band.GOOD && StatusView.Band.of(16) == StatusView.Band.DEGRADED && StatusView.Band.of(10) == StatusView.Band.BAD, "bands");
    }

    private static void resolvePath() {
        ok("/apply".equals(PublicModule.resolvePath("", "/apply")) && "/join".equals(PublicModule.resolvePath("join", "/apply")) && "/join".equals(PublicModule.resolvePath(" /join ", "/apply")), "paths");
        ok("/apply".equals(PublicModule.resolvePath("/login", "/apply")) && "/apply".equals(PublicModule.resolvePath("/api", "/apply")) && "/apply".equals(PublicModule.resolvePath("/a/b", "/apply"))
                && "/apply".equals(PublicModule.resolvePath("/A", "/apply")) && "/apply".equals(PublicModule.resolvePath("/..", "/apply")) && "/apply".equals(PublicModule.resolvePath("/x y", "/apply")), "core and bad paths fall back");
        ok("/status".equals(PublicModule.resolvePath("/status", "/status")) && "/appeal".equals(PublicModule.resolvePath("/status", "/appeal")), "only the status module may take /status");
        ok(PublicModule.covers("/status", "/status") && PublicModule.covers("/status", "/status.json") && PublicModule.covers("/status", "/status/badge.svg")
                && !PublicModule.covers("/status", "/statusx") && !PublicModule.covers("/apply", "/apple"), "covers");
    }

    // ------------------------------------------------------------------ HTTP harness

    /** A platform with settable facts. */
    static final class Plat implements CommunityPlatform {
        volatile int online = 3;
        volatile int max = 20;
        volatile double tps = 19.9;
        final Map<String, Ban> bans = new ConcurrentHashMap<>();
        final Set<String> white = ConcurrentHashMap.newKeySet();
        final List<AutopilotEvent> events = new CopyOnWriteArrayList<>();
        final List<String> pardoned = new CopyOnWriteArrayList<>();

        @Override
        public int onlinePlayers() {
            return online;
        }

        @Override
        public int maxPlayers() {
            return max;
        }

        @Override
        public double tps() {
            return tps;
        }

        @Override
        public java.util.Optional<Ban> ban(String name) {
            return java.util.Optional.ofNullable(bans.get(NameRules.key(name)));
        }

        @Override
        public boolean whitelistEnabled() {
            return true;
        }

        @Override
        public boolean whitelisted(String name) {
            return white.contains(NameRules.key(name));
        }

        @Override
        public boolean whitelistAdd(String name) {
            return white.add(NameRules.key(name)) || true;
        }

        @Override
        public boolean pardon(String name) {
            pardoned.add(name);
            return bans.remove(NameRules.key(name)) != null;
        }

        @Override
        public List<AutopilotEvent> autopilotEvents(long since) {
            return events.stream().filter(e -> e.atMillis() > since).toList();
        }
    }

    record Reply(int status, String body, java.net.http.HttpHeaders headers) {
        String header(String name) {
            return headers.firstValue(name).orElse(null);
        }
    }

    /** Production gate over a fake panel: a "core" /status page that the status module may take over, no session at all. */
    static final class Env implements AutoCloseable {
        final OpsTestKit.Host host = new OpsTestKit.Host();
        final FeatureRegistry registry;
        final HttpServer server;
        final HttpClient client = HttpClient.newBuilder().followRedirects(HttpClient.Redirect.NEVER).build();

        Env(List<Supplier<FeatureModule>> modules) throws IOException {
            registry = new FeatureRegistry(modules, name -> false);
            server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
            FeatureHttp.Services services = new Services();
            FeatureHttp gate = new FeatureHttp(registry, host.host, services);
            server.createContext("/", t -> {
                if (!gate.handlePublic(t)) { // the panel's catch-all page handler asks the public gate first
                    services.send(t, 200, "core dashboard");
                }
            });
            server.createContext("/status", t -> {
                if (!gate.handlePublic(t)) {
                    services.send(t, 200, "core status page");
                }
            });
            registry.start(host.host);
            gate.mount(server);
            server.setExecutor(Executors.newFixedThreadPool(4, r -> {
                Thread thread = new Thread(r, "community-test-http");
                thread.setDaemon(true);
                return thread;
            }));
            server.start();
        }

        Reply get(String path, String ip) throws Exception {
            return send("GET", path, ip, Map.of(), null);
        }

        Reply post(String path, String ip, Map<String, String> form) throws Exception {
            StringBuilder body = new StringBuilder();
            for (Map.Entry<String, String> e : form.entrySet()) {
                if (body.length() > 0) {
                    body.append('&');
                }
                body.append(URLEncoder.encode(e.getKey(), StandardCharsets.UTF_8)).append('=').append(URLEncoder.encode(e.getValue(), StandardCharsets.UTF_8));
            }
            return send("POST", path, ip, Map.of("Content-Type", "application/x-www-form-urlencoded"), body.toString());
        }

        Reply send(String method, String path, String ip, Map<String, String> headers, String body) throws Exception {
            HttpRequest.Builder request = HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + server.getAddress().getPort() + path)).timeout(java.time.Duration.ofSeconds(10));
            request.header("X-Test-Ip", ip == null ? "203.0.113.5" : ip);
            headers.forEach(request::header);
            request.method(method, body == null ? HttpRequest.BodyPublishers.noBody() : HttpRequest.BodyPublishers.ofString(body));
            HttpResponse<String> response = client.send(request.build(), HttpResponse.BodyHandlers.ofString());
            return new Reply(response.statusCode(), response.body(), response.headers());
        }

        @Override
        public void close() {
            registry.stop();
            server.stop(0);
            ((java.util.concurrent.ExecutorService) server.getExecutor()).shutdownNow();
            host.close();
        }
    }

    static final class Services implements FeatureHttp.Services {
        @Override
        public String sessionUser(HttpExchange exchange) {
            return null;
        }

        @Override
        public boolean sameOriginMutation(HttpExchange exchange) {
            return false;
        }

        @Override
        public String clientIp(HttpExchange exchange) {
            return exchange.getRequestHeaders().getFirst("X-Test-Ip");
        }

        @Override
        public void send(HttpExchange exchange, int status, String body) throws IOException {
            HttpSecurity.applyResponseHeaders(exchange, false);
            if (exchange.getResponseHeaders().getFirst("Cache-Control") == null) {
                exchange.getResponseHeaders().set("Cache-Control", "no-store");
            }
            byte[] bytes = body.getBytes(StandardCharsets.UTF_8);
            if (exchange.getResponseHeaders().getFirst("Content-Type") == null) {
                exchange.getResponseHeaders().set("Content-Type", "text/html; charset=utf-8");
            }
            exchange.sendResponseHeaders(status, "HEAD".equals(exchange.getRequestMethod()) ? -1 : bytes.length);
            if (!"HEAD".equals(exchange.getRequestMethod())) {
                try (var out = exchange.getResponseBody()) {
                    out.write(bytes);
                }
            } else {
                exchange.close();
            }
        }

        @Override
        public void redirect(HttpExchange exchange, String location) throws IOException {
            exchange.getResponseHeaders().set("Location", location);
            exchange.sendResponseHeaders(302, -1);
            exchange.close();
        }

        @Override
        public String withMessage(String returnTarget, String message) {
            return returnTarget;
        }

        @Override
        public String renderPage(HttpExchange exchange, String user, String title, String crumb, String path, String bodyHtml) {
            return bodyHtml;
        }

        @Override
        public void loginPage(HttpExchange exchange) throws IOException {
            send(exchange, 200, "login page");
        }

        @Override
        public boolean guardrailChallenge(HttpExchange exchange, String message, Map<String, String> params) {
            return false;
        }
    }

    private static final Pattern TOKEN_FIELD = Pattern.compile("name=\"form_token\" value=\"([^\"]+)\"");
    private static final Pattern STATUS_LINK = Pattern.compile("href=\"(/[a-z]+\\?status=[A-Za-z0-9_-]+)\"");

    private static String formToken(Reply form) {
        Matcher m = TOKEN_FIELD.matcher(form.body());
        ok(m.find(), "form has a token");
        return m.group(1);
    }

    private static String statusLink(Reply done) {
        Matcher m = STATUS_LINK.matcher(done.body());
        ok(m.find(), "answer has a status link: " + done.body().substring(0, Math.min(200, done.body().length())));
        return m.group(1);
    }

    private static void noAdminExposure(Reply r, String what) {
        String b = r.body();
        ok(!b.contains("/ban-appeals") && !b.contains("/whitelist-applications") && !b.contains("/community-status") && !b.contains("href=\"/settings")
                && !b.contains("href=\"/users") && !b.contains("href=\"/console") && !b.contains("data-m3-nav"), what + ": no admin link");
        ok(r.header("Set-Cookie") == null, what + ": no cookie");
        ok("nosniff".equals(r.header("X-Content-Type-Options")) && r.header("Content-Security-Policy") != null, what + ": security headers");
    }

    // ------------------------------------------------------------------ status page

    private static void statusHttp() throws Exception {
        AtomicLong now = new AtomicLong(1_700_000_000_000L);
        Plat plat = new Plat();
        StatusModule module = new StatusModule(now::get, () -> plat);
        try (Env env = new Env(List.of(() -> module))) {
            String p = "features.community-status.";
            // OFF by default: the core page keeps answering, nothing else exists
            ok(env.get("/status", null).body().equals("core status page"), "default: the core /status page answers");
            ok(env.get("/status.json", null).body().equals("core status page"), "default: no status.json (core context answers)");
            // on
            env.host.config.put(p + "enabled", true);
            Reply page = env.get("/status", null);
            ok(page.status() == 200 && page.body().contains("Online") && page.body().contains("Uptime 24 hours"), "page when on");
            ok("public, max-age=15".equals(page.header("Cache-Control")), "html cacheable for 15 s: " + page.header("Cache-Control"));
            noAdminExposure(page, "status page");
            ok(!page.body().contains("Players online") && !page.body().contains("Performance"), "players and tps are opt-in");
            Reply json = env.get("/status.json", null);
            Map<String, Object> parsed = McpJson.parseObject(json.body());
            ok(json.status() == 200 && json.header("Content-Type").startsWith("application/json") && "online".equals(parsed.get("status")), "json");
            ok("public, max-age=30".equals(json.header("Cache-Control")), "json cacheable");
            ok(!parsed.containsKey("players") && !parsed.containsKey("performance") && parsed.containsKey("uptime"), "json widgets follow the settings");
            ok(env.get("/status/badge.svg", null).status() == 404, "badge is opt-in");
            ok(env.get("/status/other", null).status() == 404 && env.get("/status.txt", null).status() == 404, "unknown sub paths");
            Reply wrongMethod = env.post("/status", null, Map.of("a", "b"));
            ok(wrongMethod.status() == 405 && "GET".equals(wrongMethod.header("Allow")), "POST is refused");
            // widgets
            env.host.config.put(p + "w.players", true);
            env.host.config.put(p + "w.tps", true);
            env.host.config.put(p + "w.badge", true);
            now.addAndGet(20_000);
            plat.online = 7;
            Map<String, Object> j2 = McpJson.parseObject(env.get("/status.json", null).body());
            ok(num(McpJson.asObject(j2.get("players")).get("online")) == 7 && !McpJson.asObject(j2.get("players")).containsKey("max"), "players without the maximum");
            ok("good".equals(McpJson.asObject(j2.get("performance")).get("band")) && !McpJson.asObject(j2.get("performance")).containsKey("tps"), "band, no raw number");
            env.host.config.put(p + "w.max-players", true);
            env.host.config.put(p + "w.tps-numbers", true);
            now.addAndGet(20_000);
            Map<String, Object> j3 = McpJson.parseObject(env.get("/status.json", null).body());
            ok(num(McpJson.asObject(j3.get("players")).get("max")) == 20 && McpJson.asObject(j3.get("performance")).containsKey("tps"), "max and number when enabled");
            plat.tps = 12.0;
            now.addAndGet(20_000);
            ok("bad".equals(McpJson.asObject(McpJson.parseObject(env.get("/status.json", null).body()).get("performance")).get("band")), "band follows the server");
            Reply badge = env.get("/status/badge.svg", null);
            ok(badge.status() == 200 && badge.header("Content-Type").startsWith("image/svg+xml") && badge.body().contains("online"), "badge");
            ok(env.get("/status/badge.svg?type=uptime", null).body().contains("uptime"), "uptime badge");
            // uptime: sample minutes, then a crash
            for (int i = 0; i < 90; i++) {
                module.tick();
                now.addAndGet(60_000);
            }
            now.addAndGet(20_000);
            Map<String, Object> j4 = McpJson.parseObject(env.get("/status.json", null).body());
            ok(num(McpJson.asObject(j4.get("uptime")).get("24h")) == 100.0, "all minutes up: " + j4.get("uptime"));
            // incidents through the staff routes, shown publicly, escaped
            FeatureResponse created = OpsTestKit.call(module, "POST", "/community-status/incident", Map.of(), Map.of("title", "<script>alert(1)</script>Lag", "text", "\"><img src=x onerror=alert(2)>", "impact", "minor"));
            ok(created.body().startsWith("/community-status?t=") && !created.body().contains("&e=1"), "incident created: " + created.body());
            now.addAndGet(20_000);
            String publicHtml = env.get("/status", null).body();
            ok(publicHtml.contains("&lt;script&gt;alert(1)") && !publicHtml.contains("<script>alert(1)") && !publicHtml.contains("<img src=x"), "XSS payload is inert on the page");
            String publicJson = env.get("/status.json", null).body();
            ok(!publicJson.contains("<script") && !publicJson.contains("<img") && publicJson.contains("\\u003cscript"), "XSS payload is inert in json");
            Incidents.Incident inc = module.incidents().all().get(0);
            ok(module.incidents().openCount() == 1 && !inc.auto() && inc.status() == Incidents.Status.INVESTIGATING, "open manual incident");
            ok(OpsTestKit.call(module, "POST", "/community-status/incident-save", Map.of(), Map.of("id", inc.id(), "title", "Lag", "text", "Fixing", "status", "monitoring", "impact", "major")).body().contains("t=Incident+saved"), "edit");
            now.addAndGet(20_000);
            ok(McpJson.asObject(McpJson.asArray(McpJson.parseObject(env.get("/status.json", null).body()).get("incidents")).get(0)).get("status").equals("monitoring"), "edit visible");
            ok(OpsTestKit.call(module, "POST", "/community-status/incident-resolve", Map.of(), Map.of("id", inc.id())).body().contains("resolved"), "resolve");
            now.addAndGet(20_000);
            ok(McpJson.asObject(McpJson.asArray(McpJson.parseObject(env.get("/status.json", null).body()).get("incidents")).get(0)).get("status").equals("resolved"), "resolved visible");
            ok(OpsTestKit.call(module, "POST", "/community-status/incident-delete", Map.of(), Map.of("id", inc.id())).body().contains("deleted") && module.incidents().all().isEmpty(), "delete");
            ok(env.host.audited("STATUS_INCIDENT_CREATED") && env.host.audited("STATUS_INCIDENT_RESOLVED") && env.host.audited("STATUS_INCIDENT_DELETED"), "audited");
            // Autopilot events become incidents once
            plat.events.add(new CommunityPlatform.AutopilotEvent("ap1", now.get() + 1000, false));
            now.addAndGet(5_000);
            module.tick();
            module.tick();
            ok(module.incidents().all().stream().filter(i -> i.key().equals("autopilot")).count() == 1, "one automatic incident per Autopilot action");
            ok(module.incidents().all().get(0).text().indexOf("ap1") < 0, "no detail from the Autopilot reaches the public text");
            // the staff page and the settings route
            FeatureResponse admin = OpsTestKit.call(module, "GET", "/community-status", Map.of(), Map.of());
            ok(admin.body().contains("Show the public status page") && admin.body().contains("Everything is opt-in."), "staff page");
            for (FeatureModule.Route route : module.routes()) {
                if (route.path().endsWith("/settings") || route.path().endsWith("/site")) {
                    OpsTestKit.reservable(module, route.path());
                }
            }
            ok(module.routes().stream().filter(r -> r.methods().contains("POST")).allMatch(r -> r.permission().equals(r.path().endsWith("/address") ? "dash.web.status.address" : "dash.web.status.write")), "writes need dash.web.status.write, the address its own right");
            ok(module.routes().stream().filter(r -> r.path().endsWith("/address-test")).allMatch(FeatureModule.Route::mainAdminOnly), "only the main admin lets the server call an address");
            FeatureResponse saved = OpsTestKit.call(module, "POST", "/community-status/settings", Map.of(), Map.of("enabled", "1", "name", "Hi", "w_uptime", "1", "keep_days", "999"));
            ok(saved.body().contains("t=The+settings+were+saved") && env.host.config.get(p + "keep-days").equals(90L) && env.host.config.get(p + "w.players").equals(false), "settings saved and clamped");
            ok(OpsTestKit.call(module, "POST", "/community-status/site", Map.of(), Map.of("site_port", "8099", "path_community_status_path", "/login")).body().contains("e=1"), "reserved path refused");
            // the per-address view limit
            int refused = 0;
            for (int i = 0; i < 70; i++) {
                if (env.get("/status", "198.51.100.77").status() == 429) {
                    refused++;
                }
            }
            ok(refused >= 5, "per address limit: " + refused);
            ok(env.get("/status", "198.51.100.78").status() == 200, "another address is fine");
            // off again: back to the core page
            env.host.config.put(p + "enabled", false);
            ok(env.get("/status", "198.51.100.79").body().equals("core status page"), "off again: core page");
        }
        // restart bookkeeping: a crash leaves a gap that shows as downtime and as an automatic incident
        AtomicLong clock = new AtomicLong(1_800_000_000_000L);
        OpsTestKit.Host h = new OpsTestKit.Host();
        StatusModule first = new StatusModule(clock::get, () -> null);
        first.onEnable(h.host);
        for (int i = 0; i < 30; i++) {
            first.tick();
            clock.addAndGet(60_000);
        }
        clock.addAndGet(20 * 60_000L); // the process was gone for 20 minutes without a clean stop
        StatusModule second = new StatusModule(clock::get, () -> null);
        second.onEnable(h.host);
        ok(second.incidents().all().stream().anyMatch(i -> i.key().equals("outage") && i.status() == Incidents.Status.RESOLVED && i.impact() == Incidents.Impact.MAJOR), "outage incident after a crash");
        StatusView.Snapshot s = second.snapshot(new StatusView.Settings(true, "S", false, false, false, false, true, true, true, false, 14));
        ok(s.uptime24h() != null && s.uptime24h() < 100.0 && s.uptime24h() > 40.0, "crash gap lowers uptime: " + s.uptime24h());
        // a clean stop is announced: the gap is planned, no incident
        StatusModule third = new StatusModule(clock::get, () -> null);
        second.onDisable();
        clock.addAndGet(5 * 60_000L);
        int before = second.incidents().all().size();
        third.onEnable(h.host);
        ok(third.incidents().all().size() == before, "clean stop makes no incident");
        ok(Files.exists(h.dir.resolve("features/community-status/heartbeat.json")), "heartbeat file");
        h.close();
    }

    // ------------------------------------------------------------------ whitelist applications

    private static Map<String, String> applyForm(String token, String name) {
        Map<String, String> f = new LinkedHashMap<>();
        f.put("form_token", token);
        f.put("name", name);
        f.put("discord", "tester#1234");
        f.put("q1", "I like building");
        f.put("rules", "1");
        return f;
    }

    private static void applyHttp() throws Exception {
        AtomicLong now = new AtomicLong(1_700_000_000_000L);
        Plat plat = new Plat();
        Map<String, MojangClient.Lookup> directory = new ConcurrentHashMap<>();
        WhitelistApplyModule module = new WhitelistApplyModule(now::get, () -> plat, name -> directory.getOrDefault(name, new MojangClient.Lookup(MojangClient.Kind.NOT_FOUND, name, "")), 4_000);
        try (Env env = new Env(List.of(() -> module))) {
            String p = "features.whitelist-apply.";
            ok(env.get("/apply", null).status() == 404, "OFF by default");
            env.host.config.put(p + "enabled", true);
            env.host.config.put(p + "questions", "Why do you want to join?");
            env.host.config.put(p + "rules", "Be nice <b>always</b>");
            Reply form = env.get("/apply", null);
            ok(form.status() == 200 && form.body().contains("name=\"name\"") && form.body().contains("name=\"q1\"") && form.body().contains("Why do you want to join?"), "form with the configured fields");
            ok(form.body().contains("contact_me_url") && form.body().contains("name=\"rules\""), "honeypot and rules checkbox");
            ok(form.body().contains("Be nice &lt;b&gt;always") && !form.body().contains("Be nice <b>"), "rules text escaped");
            ok("no-store".equals(form.header("Cache-Control")), "forms are not cached");
            noAdminExposure(form, "apply form");
            // refused submissions
            Reply noToken = env.post("/apply", null, applyForm("", "Alice"));
            ok(noToken.status() == 400 && noToken.body().contains("could not be verified"), "no token");
            String token = formToken(form);
            Reply fast = env.post("/apply", null, applyForm(token, "Alice"));
            ok(fast.status() == 429 && fast.body().contains("very fast"), "time trap: " + fast.status());
            ok(env.post("/apply", null, applyForm(token.replace('.', '_'), "Alice")).status() == 400, "forged token");
            now.addAndGet(6_000);
            Map<String, String> bad = applyForm(token, "Al ice");
            ok(env.post("/apply", "198.51.100.101", bad).status() == 400, "invalid name");
            Map<String, String> noQuestion = applyForm(token, "Refuse1");
            noQuestion.remove("q1");
            ok(env.post("/apply", "198.51.100.102", noQuestion).status() == 400, "question is required");
            Map<String, String> noRules = applyForm(token, "Refuse2");
            noRules.remove("rules");
            ok(env.post("/apply", "198.51.100.103", noRules).status() == 400, "rules must be accepted");
            Map<String, String> badDiscord = applyForm(token, "Refuse3");
            badDiscord.put("discord", "<script>");
            ok(env.post("/apply", "198.51.100.104", badDiscord).status() == 400, "discord is validated");
            // honeypot: looks like success, stores nothing
            Map<String, String> bot = applyForm(token, "BotName");
            bot.put("contact_me_url", "http://spam.example");
            Reply botReply = env.post("/apply", null, bot);
            ok(botReply.status() == 200 && botReply.body().contains("Application received") && !botReply.body().contains("?status=") && WhitelistApplyModule.currentStore().all().isEmpty(), "honeypot");
            // content type and cross-site and size
            ok(env.send("POST", "/apply", null, Map.of("Content-Type", "text/plain"), "name=Alice").status() == 415, "content type");
            ok(env.send("POST", "/apply", null, Map.of("Content-Type", "application/x-www-form-urlencoded", "Sec-Fetch-Site", "cross-site"), "name=Alice").status() == 403, "cross-site post refused");
            ok(env.send("POST", "/apply", null, Map.of("Content-Type", "application/x-www-form-urlencoded"), "name=" + "a".repeat(40_000)).status() == 413, "oversize body");
            // a good one
            Reply done = env.post("/apply", null, applyForm(token, "Alice"));
            ok(done.status() == 200 && done.body().contains("Application received"), "submit: " + done.status());
            String link = statusLink(done);
            noAdminExposure(done, "apply answer");
            ApplicationStore store = WhitelistApplyModule.currentStore();
            ok(store.pendingCount() == 1 && store.all().get(0).name().equals("Alice") && store.all().get(0).answers().equals(List.of("I like building")), "stored");
            ok(env.host.audited("WHITELIST_APPLICATION_SUBMITTED") && env.host.notes.stream().anyMatch(n -> n.startsWith("New whitelist application")), "audited and staff told");
            ok(env.get(link, null).body().contains("Waiting for review"), "status link: pending");
            ok(env.get("/apply?status=" + "x".repeat(30), null).status() == 404, "wrong status token");
            ok(env.get("/apply?status=%3Cscript%3E", null).status() == 404 && !env.get("/apply?status=%3Cscript%3E", null).body().contains("script>alert") && !env.get("/apply?status=%3Cscript%3E", null).body().contains("%3Cscript"), "status token is never echoed");
            // duplicate pending and already whitelisted
            String t2 = formToken(env.get("/apply", null));
            now.addAndGet(6_000);
            ok(env.post("/apply", null, applyForm(t2, "alice")).status() == 409, "one pending application per name");
            plat.white.add("wally");
            ok(env.post("/apply", null, applyForm(t2, "Wally")).body().contains("already on the whitelist"), "already whitelisted");
            // staff: approve -> whitelist
            ApplicationStore.Application app = store.all().get(0);
            FeatureResponse bad2 = OpsTestKit.call(module, "POST", "/whitelist-applications/decide", Map.of(), Map.of("id", app.id(), "decision", "reject"));
            ok(bad2.body().contains("e=1") && store.pendingCount() == 1, "a rejection needs a reason or template");
            env.host.guard = action -> dash.feature.FeatureHost.Guard.deny("Dual control needed");
            FeatureResponse denied = OpsTestKit.call(module, "POST", "/whitelist-applications/decide", Map.of(), Map.of("id", app.id(), "decision", "approve"));
            ok(denied.body().contains("Dual+control") && !plat.whitelisted("Alice") && store.pendingCount() == 1, "guardrails can stop an approval");
            env.host.guard = action -> dash.feature.FeatureHost.Guard.allow();
            FeatureResponse approve = OpsTestKit.call(module, "POST", "/whitelist-applications/decide", Map.of(), Map.of("id", app.id(), "decision", "approve"));
            ok(!approve.body().contains("e=1") && plat.whitelisted("Alice") && store.byId(app.id()).get().status() == ApplicationStore.Status.APPROVED, "approved: player is on the whitelist");
            ok(env.host.audited("WHITELIST_APPLICATION_APPROVED") && env.host.guardCalls.stream().anyMatch(c -> c.startsWith("whitelist_add|root")), "audited, guardrail asked");
            ok(env.get(link, null).body().contains("Approved"), "status link: approved");
            ok(OpsTestKit.call(module, "POST", "/whitelist-applications/decide", Map.of(), Map.of("id", app.id(), "decision", "approve")).body().contains("e=1"), "second decision refused");
            FeatureResponse jsonTwice = OpsTestKit.call(module, "POST", "/whitelist-applications/decision", Map.of(), Map.of("id", app.id(), "decision", "approve"));
            ok(jsonTwice.body().contains("\"ok\":false") && jsonTwice.body().contains("already decided"), "the queue's JSON route answers a second decision with ok=false");
            FeatureResponse jsonUnknown = OpsTestKit.call(module, "POST", "/whitelist-applications/decision", Map.of(), Map.of("id", "nope", "decision", "approve"));
            ok(jsonUnknown.body().contains("\"ok\":false") && jsonUnknown.body().contains("not found"), "the queue's JSON route reports an unknown application");
            String greeting = CommunityPlatform.Holder.joinMessageFor("Alice");
            ok(greeting != null && greeting.contains("approved") && CommunityPlatform.Holder.joinMessageFor("Alice") == null, "greeting at the next join, once");
            // rejection with a template and a hostile applicant text on the staff page
            now.addAndGet(60_000);
            String t3 = formToken(env.get("/apply", "198.51.100.20"));
            now.addAndGet(6_000);
            Map<String, String> evil = applyForm(t3, "Evil_One");
            evil.put("q1", "<script>alert('x')</script>");
            evil.put("discord", "evil.one");
            Reply evilDone = env.post("/apply", "198.51.100.20", evil);
            ok(evilDone.status() == 200, "second application");
            ApplicationStore.Application evilApp = store.all().get(0);
            FeatureResponse staffPage = OpsTestKit.call(module, "GET", "/whitelist-applications", Map.of(), Map.of());
            ok(staffPage.body().contains("&lt;script&gt;alert(&#39;x&#39;)") && !staffPage.body().contains("<script>alert('x')"), "applicant text is escaped on the staff page");
            FeatureResponse rejected = OpsTestKit.call(module, "POST", "/whitelist-applications/decide", Map.of(), Map.of("id", evilApp.id(), "decision", "reject", "template", "1"));
            ok(!rejected.body().contains("e=1") && store.byId(evilApp.id()).get().status() == ApplicationStore.Status.REJECTED && !plat.whitelisted("Evil_One"), "rejected with a template");
            String evilLink = statusLink(evilDone);
            ok(env.get(evilLink, "198.51.100.20").body().contains("Not approved") && env.get(evilLink, "198.51.100.20").body().contains("read the rules"), "status link: rejected with the reason");
            // a banned name looks like any other
            plat.bans.put("banny", new CommunityPlatform.Ban("grief", 1, "Mod", 0));
            now.addAndGet(60_000);
            String t4 = formToken(env.get("/apply", "198.51.100.21"));
            now.addAndGet(6_000);
            Reply bannedReply = env.post("/apply", "198.51.100.21", applyForm(t4, "Banny"));
            ok(bannedReply.status() == 200 && bannedReply.body().contains("Application received") && bannedReply.body().contains("?status="), "banned name: same answer");
            ok(store.all().get(0).name().equals("Banny") && store.all().get(0).status() == ApplicationStore.Status.REJECTED && store.all().get(0).publicReason().isEmpty(), "banned name: rejected automatically, no public reason");
            ok(!env.get(statusLink(bannedReply), "198.51.100.21").body().contains("banned"), "the ban is never mentioned to the applicant");
            ok(env.host.notes.stream().noneMatch(n -> n.contains("Banny")), "no staff alert for an automatic rejection");
            now.addAndGet(60_000);
            String t4b = formToken(env.get("/apply", "198.51.100.22"));
            now.addAndGet(6_000);
            Reply bannedAgain = env.post("/apply", "198.51.100.22", applyForm(t4b, "Banny"));
            ok(bannedAgain.status() == 409 && bannedAgain.body().contains("already a pending application"), "banned name twice: the same refusal as a pending name");
            // limits: three per address and hour, two per name and day
            String ip = "198.51.100.30";
            int accepted = 0;
            int limited = 0;
            for (int i = 0; i < 5; i++) {
                now.addAndGet(60_000);
                String t = formToken(env.get("/apply", ip));
                now.addAndGet(6_000);
                int status = env.post("/apply", ip, applyForm(t, "Limit" + i)).status();
                if (status == 200) {
                    accepted++;
                } else if (status == 429) {
                    limited++;
                }
            }
            ok(accepted == 3 && limited == 2, "per address limit: " + accepted + "/" + limited);
            now.addAndGet(2 * 3_600_000L);
            int nameOk = 0;
            for (int i = 0; i < 4; i++) {
                String t = formToken(env.get("/apply", "198.51.100." + (40 + i)));
                now.addAndGet(6_000);
                Reply r = env.post("/apply", "198.51.100." + (40 + i), applyForm(t, "SameName"));
                if (r.status() == 200 || r.status() == 409) {
                    nameOk++;
                }
            }
            ok(nameOk == 2, "per name limit across addresses: " + nameOk);
            // status link brute force: locked after a few failures
            int locked = 0;
            for (int i = 0; i < 15; i++) {
                if (env.get("/apply?status=" + "g".repeat(20) + i, "198.51.100.99").status() == 429) {
                    locked++;
                }
            }
            ok(locked >= 5, "status link guessing is locked: " + locked);
            // retention
            int removed = module.purgeNow();
            ok(removed == 0, "nothing old yet");
            now.addAndGet(40L * 86_400_000L);
            ok(module.purgeNow() >= 3 && store.all().stream().noneMatch(a -> a.status() != ApplicationStore.Status.PENDING), "decided applications are deleted after the retention");
            ok(env.get(link, null).status() == 404, "status link of a purged application");
            // Mojang lookup
            env.host.config.put(p + "uuid-lookup", true);
            directory.put("RealName", new MojangClient.Lookup(MojangClient.Kind.FOUND, "RealName", "8667ba71-b85a-4004-af54-457a9734eed7"));
            now.addAndGet(3_600_000L * 3);
            String t5 = formToken(env.get("/apply", "198.51.100.50"));
            now.addAndGet(6_000);
            ok(env.post("/apply", "198.51.100.50", applyForm(t5, "NoSuchAccount")).body().contains("does not exist"), "unknown account refused");
            Reply real = env.post("/apply", "198.51.100.50", applyForm(t5, "RealName"));
            ok(real.status() == 200 && store.all().get(0).mojang().equals("verified") && store.all().get(0).uuid().startsWith("8667ba71"), "verified account");
            // MCP
            Map<String, Object> mcp = dash.mcp.McpJson.parseObject(WhitelistApplyModule.mcpList(Map.of("status", "pending")).text());
            ok(Boolean.TRUE.equals(mcp.get("available")) && !WhitelistApplyModule.mcpList(Map.of()).text().contains("I like building"), "MCP list without answers");
            // settings
            for (FeatureModule.Route route : module.routes()) {
                if (route.path().endsWith("/settings") || route.path().endsWith("/site")) {
                    OpsTestKit.reservable(module, route.path());
                }
            }
            FeatureResponse saved = OpsTestKit.call(module, "POST", "/whitelist-applications/settings", Map.of(), Map.of("enabled", "1", "discord", "weird", "retention", "99999"));
            ok(saved.body().contains("saved") && env.host.config.get(p + "discord").equals("optional") && env.host.config.get(p + "retention-days").equals(3650L), "settings saved, values clamped");
            ok(!WhitelistApplyModule.mcpList(Map.of()).error(), "mcp ok");
        }
        ok(WhitelistApplyModule.currentStore() == null, "store released on disable");
    }

    // ------------------------------------------------------------------ appeals

    private static String normalize(String body) {
        return body.replaceAll("form_token\" value=\"[^\"]+\"", "form_token\" value=\"T\"").replaceAll("status=[A-Za-z0-9_-]+", "status=X");
    }

    private static Map<String, String> appealForm(String token, String name) {
        Map<String, String> f = new LinkedHashMap<>();
        f.put("form_token", token);
        f.put("name", name);
        f.put("why_banned", "I was accused of griefing but I only built a farm.");
        f.put("why_unban", "It will not happen again, I have read the rules.");
        f.put("evidence", "");
        return f;
    }

    private static void appealHttp() throws Exception {
        AtomicLong now = new AtomicLong(1_700_000_000_000L);
        Plat plat = new Plat();
        plat.bans.put("qatestbanned", new CommunityPlatform.Ban("Griefing at spawn", now.get() - 86_400_000L, "ModAnna", 0));
        AppealsModule module = new AppealsModule(now::get, () -> plat, 4_000);
        try (Env env = new Env(List.of(() -> module))) {
            String p = "features.ban-appeals.";
            ok(env.get("/appeal", null).status() == 404, "OFF by default");
            env.host.config.put(p + "enabled", true);
            Reply form = env.get("/appeal", null);
            ok(form.status() == 200 && form.body().contains("If this name is banned") && form.body().contains("name=\"why_unban\""), "form");
            ok(!form.body().contains("Griefing") && !form.body().contains("QaTestBanned"), "the form shows nothing about bans");
            noAdminExposure(form, "appeal form");
            // a name that is not banned is refused right in the form (no appeal, no ticket, no notice); the limits below still apply
            String ipA = "198.51.100.61";
            String ipB = "198.51.100.62";
            String tokenA = formToken(env.get("/appeal", ipA));
            String tokenB = formToken(env.get("/appeal", ipB));
            now.addAndGet(6_000);
            Reply banned = env.post("/appeal", ipA, appealForm(tokenA, "QaTestBanned"));
            Reply free = env.post("/appeal", ipB, appealForm(tokenB, "QaTestFree"));
            ok(banned.status() == 200 && banned.body().contains("?status="), "the banned name is accepted");
            ok(free.status() == 409 && free.body().contains("This name is not banned") && free.body().contains("nothing to appeal") && !free.body().contains("?status="), "a free name is refused with a friendly text");
            String bannedLink = statusLink(banned);
            Reply statusBanned = env.get(bannedLink, ipA);
            ok(!statusBanned.body().contains("ModAnna") && !statusBanned.body().contains("Griefing") && !banned.body().contains("ModAnna"), "no ban detail on the public side");
            AppealStore store = AppealsModule.currentStore();
            ok(store.openCount() == 1, "only the banned name is open");
            AppealStore.Appeal open = store.all().stream().filter(a -> a.status() == AppealStore.Status.OPEN).findFirst().get();
            ok(open.name().equals("QaTestBanned") && open.banReason().equals("Griefing at spawn") && open.banSource().equals("ModAnna"), "staff side: ban snapshot");
            ok(store.all().stream().noneMatch(a -> a.name().equals("QaTestFree")), "a name that is not banned leaves no appeal behind");
            FeatureResponse staff = OpsTestKit.call(module, "GET", "/ban-appeals", Map.of(), Map.of());
            ok(staff.body().contains("Griefing at spawn") && staff.body().contains("ModAnna"), "staff page shows the ban");
            ok(Files.readString(env.host.dir.resolve("staff-workflow.txt")).length() > 0 && staffInbox(env).contains("Ban appeal"), "ticket of type appeal in the staff inbox");
            ok(env.host.notes.stream().anyMatch(n -> n.startsWith("New ban appeal")) && env.host.notes.stream().noneMatch(n -> n.contains("QaTestFree")), "staff alert only for the real appeal");
            // second appeal: duplicate, same answer
            now.addAndGet(60_000);
            String tokenC = formToken(env.get("/appeal", "198.51.100.63"));
            now.addAndGet(6_000);
            Reply dup = env.post("/appeal", "198.51.100.63", appealForm(tokenC, "QaTestBanned"));
            ok(dup.status() == 200 && normalize(dup.body()).equals(normalize(banned.body())) && store.openCount() == 1, "duplicate looks the same and is not queued");
            // limits are identical for every name
            int limited = 0;
            for (int i = 0; i < 5; i++) {
                now.addAndGet(60_000);
                String t = formToken(env.get("/appeal", "198.51.100.64"));
                now.addAndGet(6_000);
                if (env.post("/appeal", "198.51.100.64", appealForm(t, "Name" + i)).status() == 429) {
                    limited++;
                }
            }
            ok(limited == 2, "per address limit: " + limited);
            // refusals
            now.addAndGet(2 * 3_600_000L);
            String tok = formToken(env.get("/appeal", "198.51.100.65"));
            ok(env.post("/appeal", "198.51.100.65", appealForm(tok, "QaTestBanned")).status() == 429, "time trap");
            now.addAndGet(6_000);
            Map<String, String> shortText = appealForm(tok, "QaTestBanned");
            shortText.put("why_unban", "pls");
            ok(env.post("/appeal", "198.51.100.65", shortText).status() == 400, "text is required");
            ok(env.post("/appeal", "198.51.100.65", appealForm(tok, "no spaces!")).status() == 400, "name is validated");
            Map<String, String> bot = appealForm(tok, "BotBot");
            bot.put("contact_me_url", "x");
            Reply botReply = env.post("/appeal", "198.51.100.65", bot);
            ok(botReply.status() == 200 && !botReply.body().contains("?status=") && store.all().stream().noneMatch(a -> a.name().equals("BotBot")), "honeypot");
            // hostile text on the staff page
            now.addAndGet(3_600_000L);
            plat.bans.put("xssname", new CommunityPlatform.Ban("<b>reason</b>", 1, "<i>mod</i>", 0));
            String tx = formToken(env.get("/appeal", "198.51.100.66"));
            now.addAndGet(6_000);
            Map<String, String> evil = appealForm(tx, "XssName");
            evil.put("why_banned", "<script>alert('b')</script> and more text here");
            evil.put("evidence", "<img src=x onerror=alert(3)>");
            Reply evilReply = env.post("/appeal", "198.51.100.66", evil);
            ok(evilReply.status() == 200, "hostile text accepted");
            String xssLink = statusLink(evilReply);
            String staffHtml = OpsTestKit.call(module, "GET", "/ban-appeals", Map.of(), Map.of()).body();
            ok(staffHtml.contains("&lt;script&gt;alert(&#39;b&#39;)") && !staffHtml.contains("<script>alert('b')") && !staffHtml.contains("<img src=x") && !staffHtml.contains("<b>reason</b>"), "XSS payloads are inert on the staff page");
            // staff: guardrail stops the unban, then reject with a cooldown
            AppealStore.Appeal xss = store.all().stream().filter(a -> a.name().equals("XssName")).findFirst().get();
            env.host.guard = action -> dash.feature.FeatureHost.Guard.deny("A reason is required");
            ok(OpsTestKit.call(module, "POST", "/ban-appeals/decide", Map.of(), Map.of("id", open.id(), "decision", "unban")).body().contains("e=1") && plat.bans.containsKey("qatestbanned"), "guardrails can stop an unban");
            env.host.guard = action -> dash.feature.FeatureHost.Guard.allow();
            ok(OpsTestKit.call(module, "POST", "/ban-appeals/decide", Map.of(), Map.of("id", xss.id(), "decision", "reject")).body().contains("e=1"), "rejection needs a reason");
            FeatureResponse rej = OpsTestKit.call(module, "POST", "/ban-appeals/decide", Map.of(), Map.of("id", xss.id(), "decision", "reject", "template", "0", "cooldown", "14"));
            ok(!rej.body().contains("e=1") && store.byId(xss.id()).get().status() == AppealStore.Status.REJECTED && plat.bans.containsKey("xssname"), "rejected, still banned");
            ok(store.byId(xss.id()).get().cooldownUntil() == now.get() + 14L * 86_400_000L, "14 day cooldown");
            Reply xssStatus = env.get(xssLink, "198.51.100.66");
            ok(xssStatus.body().contains("Appeal rejected") && xssStatus.body().contains("ban stays"), "applicant sees the decision and the reason");
            now.addAndGet(3_600_000L);
            String tc = formToken(env.get("/appeal", "198.51.100.67"));
            now.addAndGet(6_000);
            Reply during = env.post("/appeal", "198.51.100.67", appealForm(tc, "XssName"));
            ok(during.status() == 200 && store.all().get(0).status() == AppealStore.Status.COOLDOWN, "cooldown: accepted but not queued");
            ok(env.get(statusLink(during), "198.51.100.67").body().contains("paused"), "cooldown explained on the status link");
            // unban
            FeatureResponse unban = OpsTestKit.call(module, "POST", "/ban-appeals/decide", Map.of(), Map.of("id", open.id(), "decision", "unban", "reason", "served the time"));
            ok(!unban.body().contains("e=1") && !plat.bans.containsKey("qatestbanned") && plat.pardoned.contains("QaTestBanned"), "unbanned through the platform");
            ok(store.byId(open.id()).get().status() == AppealStore.Status.UNBANNED && env.host.audited("BAN_APPEAL_UNBANNED") && env.host.guardCalls.stream().anyMatch(c -> c.startsWith("unban|root")), "audited, guardrail asked");
            ok(env.get(bannedLink, "198.51.100.61").body().contains("Ban lifted"), "applicant sees the unban");
            ok(OpsTestKit.call(module, "POST", "/ban-appeals/decide", Map.of(), Map.of("id", open.id(), "decision", "unban")).body().contains("e=1"), "second decision refused");
            // retention and MCP
            now.addAndGet(40L * 86_400_000L);
            ok(module.purgeNow() >= 3, "retention");
            ok(!AppealsModule.mcpList(Map.of("status", "open")).error() && !AppealsModule.mcpList(Map.of()).text().contains("griefing but I only"), "MCP list without the players' texts");
            for (FeatureModule.Route route : module.routes()) {
                if (route.path().endsWith("/settings") || route.path().endsWith("/site")) {
                    OpsTestKit.reservable(module, route.path());
                }
            }
            ok(OpsTestKit.call(module, "POST", "/ban-appeals/settings", Map.of(), Map.of("enabled", "1", "cooldown_days", "9999")).body().contains("saved") && env.host.config.get(p + "cooldown-days").equals(365L), "settings clamped");
            ok(AdminUi.stamp(0).equals("-"), "stamp");
        }
        ok(AppealsModule.currentStore() == null, "released on disable");
    }

    private static String staffInbox(Env env) throws IOException {
        Path file = env.host.dir.resolve("staff-workflow.txt");
        if (!Files.exists(file)) {
            return "";
        }
        StringBuilder out = new StringBuilder();
        for (String line : Files.readAllLines(file)) {
            for (String part : line.split("\\|")) {
                try {
                    out.append(new String(java.util.Base64.getUrlDecoder().decode(part.startsWith("~") ? part.substring(1) : part), StandardCharsets.UTF_8)).append('\n');
                } catch (IllegalArgumentException ignored) {
                    // plain field
                }
            }
        }
        return out.toString();
    }
}
