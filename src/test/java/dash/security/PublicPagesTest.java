package dash.security;

import dash.community.AppealsModule;
import dash.community.CommunityTexts;
import dash.community.CommunityPlatform;
import dash.community.Incidents;
import dash.community.MojangClient;
import dash.community.PublicHeads;
import dash.community.PublicSiteUi;
import dash.community.RuleCards;
import dash.community.StatusView;
import dash.community.WhitelistApplyModule;
import dash.feature.FeatureResponse;
import dash.feature.PublicSite;
import dash.mcp.McpJson;
import dash.web.PublicKit;

import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;

import static dash.security.CommunityTest.Env;
import static dash.security.CommunityTest.Plat;
import static dash.security.CommunityTest.Reply;

/**
 * The redesigned public pages (whitelist application, ban appeal, status, front page): what has logic in it. The rules text turned
 * into cards, the wording of times, the mood of the status page, the anonymous face endpoint with its limits (unit and over HTTP,
 * no network: the Mojang lookup is a counter), and what the pages show and hide. The existing form/limit behaviour of the modules is
 * covered by {@link CommunityTest}.
 */
public final class PublicPagesTest {
    private static final String S = "PublicPagesTest";
    private static final String FACE = "data:image/png;base64,iVBORw0KGgo=";

    private PublicPagesTest() {
    }

    public static void main(String[] args) throws Exception {
        run();
    }

    public static void run() throws Exception {
        ruleCards();
        wording();
        mood();
        statusPage();
        landing();
        anonymousHeads();
        headEndpoints();
        germanTexts();
        System.out.println("PublicPagesTest: all checks passed");
    }

    private static String header(FeatureResponse r, String name) {
        for (Map.Entry<String, String> e : r.headers().entrySet()) {
            if (e.getKey().equalsIgnoreCase(name)) {
                return e.getValue();
            }
        }
        return null;
    }

    private static void ok(boolean condition, String message) {
        OpsTestKit.check(S, condition, message);
    }

    // ------------------------------------------------------------------ rules text -> cards

    private static void ruleCards() {
        List<RuleCards.Card> cards = RuleCards.parse("Griefing:\n- no griefing near spawn\n- ask before building\nRespect:\n* be kind\n\u2022 no spam\nBe a good neighbour.");
        ok(cards.size() == 2 && cards.get(0).title().equals("Griefing") && cards.get(1).title().equals("Respect"), "headings become cards: " + cards);
        ok(cards.get(0).bullets().equals(List.of("no griefing near spawn", "ask before building")), "dash bullets");
        ok(cards.get(1).bullets().equals(List.of("be kind", "no spam")) && cards.get(1).notes().equals(List.of("Be a good neighbour.")), "star and dot bullets, a plain line is a note: " + cards.get(1));
        List<RuleCards.Card> lead = RuleCards.parse("Welcome to the server.\nPlay fair.\nBuilding:\n- be nice");
        ok(lead.size() == 2 && lead.get(0).title().equals(RuleCards.LEADING_TITLE) && lead.get(0).notes().size() == 2 && lead.get(1).title().equals("Building"), "text before the first heading is its own card: " + lead);
        List<RuleCards.Card> plain = RuleCards.parse("Be nice <b>always</b>\nNo cheating.");
        ok(plain.size() == 1 && plain.get(0).title().equals(RuleCards.ONLY_TITLE) && plain.get(0).notes().size() == 2, "no headings: one card: " + plain);
        ok(plain.get(0).notes().get(0).contains("<b>"), "the parser keeps raw text (the page escapes it)");
        ok(RuleCards.parse("").isEmpty() && RuleCards.parse("  \n \n").isEmpty() && RuleCards.parse(null).isEmpty(), "empty text, no cards");
        StringBuilder many = new StringBuilder();
        for (int i = 0; i < 40; i++) {
            many.append("Rule ").append(i).append(":\n- text ").append(i).append('\n');
        }
        ok(RuleCards.parse(many.toString()).size() == RuleCards.MAX_CARDS, "the number of cards is capped: " + RuleCards.parse(many.toString()).size());
        ok(RuleCards.parse("Empty heading:\nNext:\n- a").size() >= 1, "a heading without lines does not break the parser");
        ok(RuleCards.icon("Griefing").equals(RuleCards.icon("griefing")) && !RuleCards.icon("zzz unknown").isEmpty(), "icons by keyword, with a fallback");
    }

    // ------------------------------------------------------------------ times in a sentence

    private static void wording() {
        long min = 60_000L;
        ok(PublicKit.duration(0).equals("less than a minute") && PublicKit.duration(-5).equals("less than a minute") && PublicKit.duration(10_000).equals("1 minute"), "under a minute");
        ok(PublicKit.duration(45 * min).equals("45 minutes") && PublicKit.duration(60 * min).equals("1 hour"), "minutes and hours");
        ok(PublicKit.duration(200 * min).equals("3 hours and 20 minutes"), "hours and minutes: " + PublicKit.duration(200 * min));
        ok(PublicKit.duration(14 * 1440 * min).equals("14 days") && PublicKit.duration((12 * 1440 + 4 * 60) * min).equals("12 days and 4 hours"), "days: " + PublicKit.duration((12 * 1440 + 4 * 60) * min));
        ok(PublicKit.duration((1440 + 61) * min).equals("1 day and 1 hour"), "singular units");
        ok(PublicKit.duration(14 * 1440 * min - 3_000).equals("14 days"), "rounds up to the minute, never shows seconds");
        ok(PublicKit.stampUtc(0).equals("1970-01-01 00:00 UTC") && PublicKit.stampUtc(1_700_000_000_000L).equals("2023-11-14 22:13 UTC"), "UTC stamp");
        String until = PublicKit.until(10_000_000L, 0, "Ready in {0}.");
        ok(until.contains("data-pk-until=\"10000000\"") && until.contains("Ready in 2 hours and 47 minutes.") && until.contains("data-pk-fmt=\"Ready in {0}.\""), "live span with the pattern: " + until);
        String fmt = PublicKit.fmt("after {0} days", 14);
        ok(fmt.contains("data-pk-n=\"14\"") && fmt.contains(">after 14 days<"), "number pattern: " + fmt);
        ok(PublicKit.fmt("<b>{0}</b>", 3).contains("&lt;b&gt;"), "the pattern is escaped");
    }

    // ------------------------------------------------------------------ status mood and page

    private static StatusView.Snapshot snap(StatusView.State state, StatusView.Band band, List<Incidents.Incident> incidents) {
        return new StatusView.Snapshot(1_700_000_000_000L, "Srv <i>1</i>", state, 5, 20, band, 19.0, 99.9, 99.0, 98.0, List.of(100.0), incidents,
                state == StatusView.State.MAINTENANCE, 0, 1_700_000_000_000L);
    }

    private static Incidents.Incident incident(Incidents.Impact impact, Incidents.Status status) {
        return new Incidents.Incident("i1", "", false, "T", "Text", status, impact, 1_700_000_000_000L - 1000, 1_700_000_000_000L, status.open() ? 0 : 1_700_000_000_000L, "x");
    }

    private static void mood() {
        StatusView.Settings all = new StatusView.Settings(true, "S", true, true, true, false, true, true, true, true, 14);
        StatusView.Settings noTps = new StatusView.Settings(true, "S", true, true, false, false, true, true, true, true, 14);
        StatusView.Settings noIncidents = new StatusView.Settings(true, "S", true, true, true, false, true, false, true, true, 14);
        ok(StatusView.mood(snap(StatusView.State.ONLINE, StatusView.Band.GOOD, List.of()), all) == StatusView.Mood.OPERATIONAL, "calm server");
        ok(StatusView.mood(snap(StatusView.State.ONLINE, StatusView.Band.DEGRADED, List.of()), all) == StatusView.Mood.DEGRADED, "slow server is degraded");
        ok(StatusView.mood(snap(StatusView.State.ONLINE, StatusView.Band.BAD, List.of()), all) == StatusView.Mood.DEGRADED, "lagging server is degraded");
        ok(StatusView.mood(snap(StatusView.State.ONLINE, StatusView.Band.BAD, List.of()), noTps) == StatusView.Mood.OPERATIONAL, "the speed counts only when the widget is on");
        ok(StatusView.mood(snap(StatusView.State.MAINTENANCE, StatusView.Band.GOOD, List.of()), all) == StatusView.Mood.MAINTENANCE, "maintenance mode");
        ok(StatusView.mood(snap(StatusView.State.RESTARTING, StatusView.Band.GOOD, List.of()), all) == StatusView.Mood.MAINTENANCE, "restart countdown is the maintenance mood");
        ok(StatusView.mood(snap(StatusView.State.ONLINE, StatusView.Band.GOOD, List.of(incident(Incidents.Impact.MINOR, Incidents.Status.INVESTIGATING))), all) == StatusView.Mood.DEGRADED, "open minor incident");
        ok(StatusView.mood(snap(StatusView.State.ONLINE, StatusView.Band.GOOD, List.of(incident(Incidents.Impact.MINOR, Incidents.Status.RESOLVED))), all) == StatusView.Mood.OPERATIONAL, "resolved incident is history");
        ok(StatusView.mood(snap(StatusView.State.ONLINE, StatusView.Band.GOOD, List.of(incident(Incidents.Impact.MAINTENANCE, Incidents.Status.MONITORING))), all) == StatusView.Mood.MAINTENANCE, "open maintenance notice");
        ok(StatusView.mood(snap(StatusView.State.ONLINE, StatusView.Band.GOOD, List.of(incident(Incidents.Impact.MAJOR, Incidents.Status.IDENTIFIED))), all) == StatusView.Mood.OUTAGE, "major incident is an outage");
        ok(StatusView.mood(snap(StatusView.State.MAINTENANCE, StatusView.Band.BAD, List.of(incident(Incidents.Impact.MAJOR, Incidents.Status.IDENTIFIED), incident(Incidents.Impact.MINOR, Incidents.Status.IDENTIFIED))), all) == StatusView.Mood.OUTAGE,
                "worst first: outage beats maintenance and slow");
        ok(StatusView.mood(snap(StatusView.State.ONLINE, StatusView.Band.GOOD, List.of(incident(Incidents.Impact.MAJOR, Incidents.Status.IDENTIFIED))), noIncidents) == StatusView.Mood.OPERATIONAL, "incidents count only when shown");
    }

    private static void statusPage() {
        StatusView.Settings all = new StatusView.Settings(true, "Srv <i>1</i>", true, true, true, true, true, true, true, true, 14);
        StatusView.Settings minimal = new StatusView.Settings(true, "S", false, false, false, false, false, false, false, false, 14);
        String calm = StatusView.html(snap(StatusView.State.ONLINE, StatusView.Band.GOOD, List.of()), all, "/status.json", "/status/badge.svg");
        ok(calm.contains("data-role=\"ok\"") && calm.contains("data-st-mood=\"operational\"") && calm.contains("All systems operational"), "calm page: green role and headline");
        ok(calm.contains("Updated") && calm.contains("/status.json") && calm.contains("/status/badge.svg"), "footer with the data links");
        String out = StatusView.html(snap(StatusView.State.ONLINE, StatusView.Band.GOOD, List.of(incident(Incidents.Impact.MAJOR, Incidents.Status.INVESTIGATING))), all, "/s.json", "/b.svg");
        ok(out.contains("data-role=\"danger\"") && out.contains("data-st-mood=\"outage\"") && out.contains("We have a problem"), "outage page: red role and headline");
        String maint = StatusView.html(snap(StatusView.State.MAINTENANCE, StatusView.Band.GOOD, List.of()), all, "/s.json", "/b.svg");
        ok(maint.contains("data-role=\"info\"") && maint.contains("Under maintenance") && maint.contains("Maintenance is in progress."), "maintenance page");
        String restart = StatusView.html(snap(StatusView.State.RESTARTING, StatusView.Band.GOOD, List.of()), all, "/s.json", "/b.svg");
        ok(restart.contains("Restarting soon"), "restart headline");
        String slow = StatusView.html(snap(StatusView.State.ONLINE, StatusView.Band.DEGRADED, List.of()), all, "/s.json", "/b.svg");
        ok(slow.contains("data-role=\"warn\"") && slow.contains("Running a little slow"), "degraded page");
        String minor = StatusView.html(snap(StatusView.State.ONLINE, StatusView.Band.GOOD, List.of(incident(Incidents.Impact.MINOR, Incidents.Status.INVESTIGATING))), all, "/s.json", "/b.svg");
        ok(!calm.contains("pk-banner") && minor.contains("pk-banner") && minor.contains("data-role=\"warn\""), "an open minor incident is read out in a notice, a calm page has none");
        String bothOpen = StatusView.html(snap(StatusView.State.ONLINE, StatusView.Band.GOOD, List.of(incident(Incidents.Impact.MINOR, Incidents.Status.INVESTIGATING), incident(Incidents.Impact.MAJOR, Incidents.Status.IDENTIFIED))), all, "/s.json", "/b.svg");
        ok(bothOpen.indexOf("pk-banner") > 0 && bothOpen.substring(bothOpen.indexOf("pk-banner"), bothOpen.indexOf("pk-banner") + 400).contains("error"), "the worst open incident is the notice");
        String min = StatusView.html(snap(StatusView.State.ONLINE, StatusView.Band.GOOD, List.of(incident(Incidents.Impact.MAJOR, Incidents.Status.INVESTIGATING))), minimal, "/s.json", "/b.svg");
        ok(min.contains("data-role=\"ok\"") && !min.contains("pk-st-tiles") && !min.contains("pk-st-strip") && !min.contains("pk-st-incidents") && !min.contains("Badge"), "minimal settings: no tiles, strip, incidents, badge, and an incident that is not shown does not colour the page");
        ok(calm.contains("class=\"pk-st-tiles\" data-n=\"5\"") && calm.contains("Players online") && calm.contains("Performance") && calm.contains("Uptime 30 days"), "five tiles when every widget is on");
        ok(!calm.contains("<i>1</i>") && calm.contains("Srv &lt;i&gt;1&lt;/i&gt;"), "the server name is escaped");
        ok(calm.contains("data-st-sig=\"") && !calm.equals(out), "a fingerprint of the live region");
        String sigA = calm.replaceAll("(?s).*data-st-sig=\"([^\"]+)\".*", "$1");
        String sigB = StatusView.html(new StatusView.Snapshot(1_800_000_000_000L, "Srv <i>1</i>", StatusView.State.ONLINE, 5, 20, StatusView.Band.GOOD, 19.0, 99.9, 99.0, 98.0, List.of(100.0), List.of(), false, 0, 1_800_000_000_000L),
                all, "/status.json", "/status/badge.svg").replaceAll("(?s).*data-st-sig=\"([^\"]+)\".*", "$1");
        ok(sigA.equals(sigB), "the fingerprint ignores the time of the snapshot: " + sigA + " " + sigB);
        StatusView.DayBar up = new StatusView.DayBar(1_700_000_000_000L, 100.0, 0, 0, 0);
        StatusView.DayBar part = new StatusView.DayBar(1_700_086_400_000L, 96.5, 30, 0, 2);
        StatusView.DayBar planned = new StatusView.DayBar(1_700_172_800_000L, -1, 0, 120, 1);
        StatusView.DayBar none = new StatusView.DayBar(1_700_259_200_000L, -1, 0, 0, 0);
        StatusView.Snapshot withDays = new StatusView.Snapshot(1_700_300_000_000L, "S", StatusView.State.ONLINE, 1, 2, StatusView.Band.GOOD, 19.0, 99.9, 99.0, 98.0, List.of(), List.of(), false, 0, 1_700_300_000_000L,
                List.of(up, part, planned, none));
        String strip = StatusView.html(withDays, all, "/s.json", "/b.svg");
        ok(strip.contains("data-level=\"ok\"") && strip.contains("data-level=\"warn\"") && strip.contains("data-level=\"maint\"") && strip.contains("data-level=\"none\""), "a level per day");
        ok(strip.contains("2023-11-14") && strip.contains("96.50%") && strip.contains(">2 incidents<") && !strip.contains("30 min"), "tooltip: date, percent, incident count, no minute counts for the public");
    }

    // ------------------------------------------------------------------ front page

    private static void landing() {
        PublicSite.Settings settings = new PublicSite.Settings(true, 18108, "127.0.0.1", false, "My <b>Server</b>", "Hello & welcome", "");
        PublicSite.Page apply = new PublicSite.Page("whitelist-apply|path", "Whitelist application", "/apply", "/join", true, "features.whitelist-apply.path");
        PublicSite.Page appeal = new PublicSite.Page("ban-appeals|path", "Ban appeal", "/appeal", "/appeal", false, "features.ban-appeals.path");
        PublicSite.Page report = new PublicSite.Page("public-support|report-path", "Player report", "/report", "/report", true, "features.public-support.report-path");
        PublicSite.Page status = new PublicSite.Page("community-status|path", "Server status", "/status", "/status", true, "features.community-status.path");
        String page = PublicSiteUi.landing(settings, List.of(apply, appeal, report, status));
        ok(page.contains("href=\"/join\"") && page.contains("href=\"/report\"") && page.contains("href=\"/status\""), "tiles for the pages that are on, with their live paths");
        ok(!page.contains("href=\"/appeal\""), "no tile for a page that is off");
        ok(!page.contains("<b>Server</b>") && page.contains("My &lt;b&gt;Server&lt;/b&gt;") && page.contains("Hello &amp; welcome"), "title and tagline are escaped");
        String empty = PublicSiteUi.landing(settings, List.of(appeal));
        ok(empty.contains("No pages are published right now.") && !empty.contains("pk-hub"), "no pages, no tiles");
        ok(PublicSiteUi.landing(new PublicSite.Settings(true, 18108, "127.0.0.1", false, "", "", ""), List.of(status)).contains("Welcome! Pick what you need."), "default welcome line");
        ok(page.indexOf("href=\"/join\"") < page.indexOf("href=\"/report\"") && page.indexOf("href=\"/report\"") < page.indexOf("href=\"/status\""), "tiles in a fixed friendly order");
    }

    // ------------------------------------------------------------------ anonymous face endpoint

    private static void anonymousHeads() {
        AtomicLong now = new AtomicLong(1_700_000_000_000L);
        AtomicInteger mojang = new AtomicInteger();
        AtomicInteger faces = new AtomicInteger();
        PublicHeads heads = new PublicHeads(now::get, new MojangClient(url -> {
            mojang.incrementAndGet();
            return new MojangClient.Reply(404, "");
        }), (uuid, name) -> {
            faces.incrementAndGet();
            return "Steve".equalsIgnoreCase(name) ? FACE : null;
        });
        FeatureResponse steve = heads.serveAnonymous("203.0.113.7", "Steve");
        Map<String, Object> json = McpJson.parseObject(steve.body());
        ok(steve.status() == 200 && Boolean.TRUE.equals(json.get("ok")) && FACE.equals(json.get("face")) && "Steve".equals(json.get("name")), "a known face: " + steve.body());
        ok("no-store".equals(header(steve, "Cache-Control")), "not cached by browsers: " + steve.headers());
        int calls = faces.get();
        heads.serveAnonymous("203.0.113.8", "steve");
        ok(faces.get() == calls, "the same name from another visitor is answered from the cache");
        FeatureResponse miss = heads.serveAnonymous("203.0.113.7", "Nobody_Here");
        ok(miss.status() == 200 && miss.body().contains("\"ok\":false"), "unknown name: no face");
        ok(mojang.get() <= 1, "an unknown name asks Mojang at most once: " + mojang.get());
        int before = faces.get();
        for (String bad : new String[] {"", "ab", "x".repeat(17), "a b c", "a/b", "../etc", "http://evil.test/x", "St<eve>", "Steve%0d%0aX", "Ste ve", "St\u00e9ve", "https://textures.minecraft.net/texture/abc"}) {
            FeatureResponse r = heads.serveAnonymous("203.0.113.9", bad);
            ok(r.status() == 200 && r.body().equals("{\"ok\":false}"), "invalid name '" + bad + "' is refused without a lookup");
        }
        ok(faces.get() == before && mojang.get() <= 1, "invalid names cost no lookup at all");
        // per address: 30 lookups a minute, then 429 with Retry-After
        int accepted = 0;
        FeatureResponse last = null;
        for (int i = 0; i < PublicHeads.ANON_PER_ADDRESS + 5; i++) {
            last = heads.serveAnonymous("198.51.100.1", "Name" + i);
            if (last.status() == 200) {
                accepted++;
            }
        }
        ok(accepted == PublicHeads.ANON_PER_ADDRESS && last.status() == 429 && header(last, "Retry-After") != null && last.body().contains("\"ok\":false"), "per address limit: " + accepted + " then " + last.status());
        ok(heads.serveAnonymous("198.51.100.2", "Steve").status() == 200, "another address is unaffected (and the cached name is free)");
        now.addAndGet(61_000);
        ok(heads.serveAnonymous("198.51.100.1", "Name0").status() == 200, "the limit slides");
        // global budget across many addresses
        AtomicInteger denied = new AtomicInteger();
        int served = 0;
        for (int i = 0; i < PublicHeads.ANON_GLOBAL + 40; i++) {
            FeatureResponse r = heads.serveAnonymous("192.0.2." + (i % 250 + 1), "Glob" + i);
            if (r.status() == 429) {
                denied.incrementAndGet();
            } else {
                served++;
            }
        }
        ok(denied.get() >= 30 && served <= PublicHeads.ANON_GLOBAL, "the global budget holds: served " + served + ", refused " + denied.get());
        ok(heads.serveAnonymous("192.0.2.250", "Steve").status() == 200, "cached answers do not need the global budget");
        now.addAndGet(61_000);
        ok(heads.serveAnonymous("192.0.2.251", "Fresh1").status() == 200, "the global budget comes back");
        ok(PublicHeads.shared() == PublicHeads.shared(), "one shared instance for the public pages");
    }

    private static void headEndpoints() throws Exception {
        AtomicLong now = new AtomicLong(1_700_000_000_000L);
        AtomicInteger asked = new AtomicInteger();
        AtomicInteger mojang = new AtomicInteger();
        PublicHeads heads = new PublicHeads(now::get, new MojangClient(url -> {
            mojang.incrementAndGet();
            return new MojangClient.Reply(404, "");
        }), (uuid, name) -> {
            asked.incrementAndGet();
            return "Steve".equals(name) ? FACE : null;
        });
        Plat plat = new Plat();
        WhitelistApplyModule apply = new WhitelistApplyModule(now::get, () -> plat, name -> new MojangClient.Lookup(MojangClient.Kind.NOT_FOUND, name, ""), 4_000, heads);
        AppealsModule appeal = new AppealsModule(now::get, () -> plat, 4_000, heads);
        try (Env env = new Env(List.of(() -> apply, () -> appeal))) {
            ok(env.get("/apply/head?name=Steve", null).status() == 404 && env.get("/appeal/head?name=Steve", null).status() == 404 && asked.get() == 0, "pages off: no endpoint, no lookup");
            env.host.config.put("features.whitelist-apply.enabled", true);
            env.host.config.put("features.ban-appeals.enabled", true);
            for (String page : new String[] {"/apply", "/appeal"}) {
                Reply r = env.get(page + "/head?name=Steve", null);
                Map<String, Object> json = McpJson.parseObject(r.body());
                ok(r.status() == 200 && Boolean.TRUE.equals(json.get("ok")) && FACE.equals(json.get("face")), page + " face: " + r.body());
                ok(r.header("Content-Type").startsWith("application/json") && "no-store".equals(r.header("Cache-Control")) && r.header("Set-Cookie") == null, page + " json, not cached, no cookie");
                ok(env.get(page + "/head?name=Nobody_X", null).body().contains("\"ok\":false"), page + " unknown name");
                ok(env.get(page + "/head", null).body().equals("{\"ok\":false}") && env.get(page + "/head?name=", null).body().equals("{\"ok\":false}"), page + " no name");
                int before = asked.get();
                String evil = "/head?name=Steve&url=" + URLEncoder.encode("http://evil.test/x.png", StandardCharsets.UTF_8) + "&host=evil.test&uuid=00000000000000000000000000000001";
                Reply extra = env.get(page + evil, null);
                ok(extra.body().contains("\"ok\":true") && !extra.body().contains("evil"), page + " other parameters are ignored");
                ok(asked.get() == before, page + " answered from the cache");
                ok(env.post(page + "/head", null, Map.of("name", "Steve")).status() == 405, page + " POST is refused");
                ok(env.get(page + "/head/extra?name=Steve", null).status() == 404 && env.get(page + "/heads?name=Steve", null).status() == 404, page + " only this exact path");
            }
            ok(env.get("/apply/head?name=Steve", null).body().contains(FACE), "still answered after many calls");
            int passed = 0;
            Reply last = null;
            for (int i = 0; i < PublicHeads.ANON_PER_ADDRESS + 5; i++) {
                last = env.get("/apply/head?name=Walker" + i, "198.51.100.40");
                if (last.status() == 200) {
                    passed++;
                }
            }
            ok(last.status() == 429 && last.header("Retry-After") != null, "over HTTP: the address limit answers 429 with Retry-After (" + passed + " passed)");
            ok(env.get("/appeal/head?name=Walker1", "198.51.100.40").status() == 429, "apply and appeal share the budget of one address");
            ok(mojang.get() <= PublicHeads.MOJANG_PER_MINUTE, "Mojang is asked at most " + PublicHeads.MOJANG_PER_MINUTE + " times a minute: " + mojang.get());
            Reply form = env.get("/apply", null);
            ok(form.body().contains("data-pk-head-endpoint=\"/apply/head\"") && !form.body().contains("minotar") && !form.body().contains("crafatar") && !form.body().contains("mc-heads"), "the form uses its own endpoint, no avatar service");
            Reply appealForm = env.get("/appeal", null);
            ok(appealForm.body().contains("data-pk-head-endpoint=\"/appeal/head\"") && !appealForm.body().contains("minotar") && !appealForm.body().contains("crafatar"), "the appeal form too");
        }
    }

    // ------------------------------------------------------------------ translations

    private static void germanTexts() throws Exception {
        Map<String, Object> de;
        try (java.io.InputStream in = PublicPagesTest.class.getResourceAsStream("/web/i18n/de.json")) {
            ok(in != null, "the German dictionary is on the class path");
            de = McpJson.parseObject(new String(in.readAllBytes(), StandardCharsets.UTF_8));
        }
        List<String> texts = CommunityTexts.with(List.of());
        ok(texts.contains("Whitelist application") && texts.contains("{0} incidents") && texts.contains("Updates automatically"), "the page texts are in the translation list of the community modules");
        List<String> missing = new java.util.ArrayList<>();
        for (String text : texts) {
            if (!de.containsKey(text)) {
                missing.add(text);
            }
        }
        ok(missing.isEmpty(), "every public page text has a German translation, missing: " + missing);
        for (String text : texts) {
            Object german = de.get(text);
            ok(german instanceof String g && !g.isBlank(), "German text for '" + text + "'");
            String g = (String) german;
            for (String token : new String[] {"{0}", "{1}"}) {
                ok(text.contains(token) == g.contains(token), "placeholder " + token + " survives the translation of '" + text + "'");
            }
        }
    }
}
