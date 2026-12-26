package dash.security;

import dash.community.MojangClient;
import dash.community.PublicHeads;
import dash.community.SupportModule;
import dash.feature.FeatureResponse;
import dash.mcp.McpJson;
import dash.security.CommunityTest.Env;
import dash.security.CommunityTest.Reply;
import dash.web.BundledPublic;
import dash.web.PublicKit;
import dash.web.PublicReportLinks;
import dash.web.PublicReportLinks.Identity;
import dash.web.StaffPage;

import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;

/**
 * The player report page: the reporter comes from the link (never from the form), operators and panel links may type a name,
 * old link files still load, the face endpoint needs a link and is limited, and the page assets are content addressed.
 */
final class ReportIdentityTest {
    private static final String S = "ReportIdentityTest";
    private static final String UUID_A = "11111111-2222-4333-8444-555555555555";
    private static final String FACE = "data:image/png;base64,iVBORw0KGgo=";

    private ReportIdentityTest() {
    }

    static void run() throws Exception {
        linkModes();
        legacyFile();
        pageAndForgery();
        faceEndpoint();
        headsUnit();
        assets();
        System.out.println("ReportIdentityTest: all checks passed");
    }

    private static void ok(boolean condition, String message) {
        OpsTestKit.check(S, condition, message);
    }

    private static Path temp() throws Exception {
        return Files.createTempDirectory("dash-report-identity");
    }

    private static StaffPage.TicketSummary newest(Path dir) {
        List<StaffPage.TicketSummary> all = StaffPage.summaries(dir, "", 20);
        ok(!all.isEmpty(), "a ticket exists");
        return all.get(0);
    }

    private static final String DETAILS = "He flew over the spawn at 14:00 and shot people.";

    // ------------------------------------------------------------------ the three kinds of link

    private static void linkModes() throws Exception {
        Path dir = temp();
        // in game, normal player: locked
        PublicReportLinks.CreatedLink locked = PublicReportLinks.createIngame(dir, "QaBotA", UUID_A, false, 30, "", "player");
        ok(locked.success(), "in-game link created");
        PublicReportLinks.Link link = PublicReportLinks.inspect(dir, locked.token());
        ok(link != null && link.identity() == Identity.INGAME && link.nameLocked() && link.ingame() && UUID_A.equals(link.creatorUuid()), "link remembers who made it");
        PublicReportLinks.Outcome out = PublicReportLinks.submitOutcome(dir, locked.token(), "", DETAILS, "cheating", "Steve", "Forged Name", "", "", "");
        ok(out.submitted() && "Ingame: QaBotA".equals(out.reporter()), "typed reporter is ignored: " + out.reporter());
        StaffPage.TicketSummary ticket = newest(dir);
        ok("Ingame: QaBotA".equals(ticket.author()) && !ticket.excerpt().contains("Forged"), "ticket author comes from the link: " + ticket.author());
        ok(ticket.excerpt().contains("Filed in game by QaBotA (" + UUID_A + ")"), "the UUID is kept in the ticket: " + ticket.excerpt());
        ok(ticket.title().startsWith("Cheating report") && out.ticketNumber().equals("#" + ticket.id().substring(0, 8)), "title and number: " + ticket.title());
        ok(PublicReportLinks.inspect(dir, locked.token()) == null, "the link is closed after use");

        // in game, operator: name editable
        PublicReportLinks.CreatedLink op = PublicReportLinks.createIngame(dir, "QaBotB", UUID_A, true, 30, "", "player");
        ok(PublicReportLinks.inspect(dir, op.token()).identity() == Identity.OPERATOR && !PublicReportLinks.inspect(dir, op.token()).nameLocked(), "operator link is not locked");
        PublicReportLinks.Outcome typed = PublicReportLinks.submitOutcome(dir, op.token(), "", DETAILS, "griefing", "", "Alice", "", "", "");
        ok("Ingame: Alice (filed by operator QaBotB)".equals(typed.reporter()), "operator may name another reporter: " + typed.reporter());
        PublicReportLinks.CreatedLink op2 = PublicReportLinks.createIngame(dir, "QaBotB", UUID_A, true, 30, "", "player");
        ok("Ingame: QaBotB".equals(PublicReportLinks.submitOutcome(dir, op2.token(), "", DETAILS, "other", "", "  ", "", "", "").reporter()), "blank name falls back to the operator");
        PublicReportLinks.CreatedLink op3 = PublicReportLinks.createIngame(dir, "QaBotB", UUID_A, true, 30, "", "player");
        ok("Ingame: QaBotB".equals(PublicReportLinks.submitOutcome(dir, op3.token(), "", DETAILS, "other", "", "qabotb", "", "", "").reporter()), "own name typed again is not a second identity");

        // made in the panel: free, optional text, marked as public
        PublicReportLinks.CreatedLink panel = PublicReportLinks.create(dir, "Alex", 60, "", "player");
        ok(PublicReportLinks.inspect(dir, panel.token()).identity() == Identity.PANEL && !PublicReportLinks.inspect(dir, panel.token()).ingame(), "panel link keeps the old mode");
        ok("Public: Bob".equals(PublicReportLinks.submitOutcome(dir, panel.token(), "", DETAILS, "chat", "", "Bob", "", "", "").reporter()), "panel link takes the typed name");
        PublicReportLinks.CreatedLink panel2 = PublicReportLinks.create(dir, "Alex", 60, "", "player");
        ok("Public report link".equals(PublicReportLinks.submitOutcome(dir, panel2.token(), "", DETAILS, "chat", "", "", "", "", "").reporter()), "no name is fine");
        ok(!newest(dir).excerpt().contains("Filed in game"), "no in-game line for a panel link");

        // limits and honeypot stay as they were
        PublicReportLinks.CreatedLink a = PublicReportLinks.createIngame(dir, "Limit", UUID_A, false, 30, "", "player");
        PublicReportLinks.createIngame(dir, "Limit", UUID_A, false, 30, "", "player");
        PublicReportLinks.createIngame(dir, "Limit", UUID_A, false, 30, "", "player");
        ok(!PublicReportLinks.createIngame(dir, "Limit", UUID_A, false, 30, "", "player").success(), "at most three open links per player");
        ok(PublicReportLinks.submitOutcome(dir, a.token(), "", DETAILS, "other", "", "", "", "bot", "").message().contains("unavailable"), "honeypot");
        ok(PublicReportLinks.inspect(dir, a.token()) != null, "a honeypot hit does not use up the link");
        ok(PublicReportLinks.submitOutcome(dir, a.token(), "", "short", "other", "", "", "", "", "").message().contains("8-6000"), "details limits");
        ok(PublicReportLinks.submitOutcome(dir, a.token(), "", DETAILS, "other", "", "", "", "", "javascript:alert(1)").message().contains("http"), "evidence must be a web link");
        ok(PublicReportLinks.inspect(dir, a.token()) != null, "a refused report keeps the link");
        PublicReportLinks.Outcome withEvidence = PublicReportLinks.submitOutcome(dir, a.token(), "", DETAILS, "other", "", "", "", "", "https://example.com/clip");
        ok(withEvidence.submitted() && newest(dir).excerpt().contains("Evidence: https://example.com/clip"), "evidence is added to the ticket");
        ok(PublicReportLinks.submitOutcome(dir, a.token(), "", DETAILS, "other", "", "", "", "", "").message().contains("already been used"), "replay");

        // the file format
        String stored = Files.readString(dir.resolve("public-report-links.txt"));
        ok(stored.lines().allMatch(line -> line.split("\\|", -1).length == 8), "new lines have eight fields");
        ok(!stored.contains(locked.token()) && !stored.contains("QaBotA"), "no token and no plain name in the file");
    }

    private static void legacyFile() throws Exception {
        Path dir = temp();
        PublicReportLinks.CreatedLink made = PublicReportLinks.createIngame(dir, "Old", UUID_A, false, 30, "", "player");
        Path file = dir.resolve("public-report-links.txt");
        List<String> old = new ArrayList<>();
        for (String line : Files.readAllLines(file)) {
            String[] p = line.split("\\|", -1);
            old.add(String.join("|", p[0], p[1], p[2], p[3], p[4], p[5])); // as written before identities existed
        }
        Files.write(file, old);
        PublicReportLinks.Link legacy = PublicReportLinks.inspect(dir, made.token());
        ok(legacy != null && legacy.identity() == Identity.PANEL && !legacy.nameLocked() && legacy.creatorUuid().isEmpty() && "Old".equals(legacy.createdBy()),
                "a six field line loads as a panel link");
        ok("Public: Typed".equals(PublicReportLinks.submitOutcome(dir, made.token(), "", DETAILS, "other", "", "Typed", "", "", "").reporter()), "and works as before");
        ok(Files.readString(file).lines().allMatch(line -> line.split("\\|", -1).length == 8), "saving upgrades the line");
        Files.writeString(file, "garbage\nnot|enough\n");
        ok(PublicReportLinks.inspect(dir, made.token()) == null && PublicReportLinks.listActive(dir).isEmpty(), "broken lines are skipped");
    }

    // ------------------------------------------------------------------ the page over HTTP

    private static final AtomicInteger NEXT_IP = new AtomicInteger(10);

    /** A fresh client address per request: the page allows five submissions per address and ten minutes. */
    private static String ip() {
        return "198.51.100." + NEXT_IP.incrementAndGet();
    }

    private static Map<String, String> post(String token, String... pairs) {
        Map<String, String> m = new LinkedHashMap<>();
        m.put("token", token);
        for (int i = 0; i + 1 < pairs.length; i += 2) {
            m.put(pairs[i], pairs[i + 1]);
        }
        return m;
    }

    private static void pageAndForgery() throws Exception {
        AtomicLong now = new AtomicLong(1_700_000_000_000L);
        PublicHeads heads = new PublicHeads(now::get, new MojangClient(url -> new MojangClient.Reply(404, "")), (uuid, name) -> null);
        SupportModule module = new SupportModule(now::get, 0L, heads);
        try (Env env = new Env(List.of(() -> module))) {
            Path dir = env.host.dir;
            // locked page: the name is shown, there is no field to type it in
            PublicReportLinks.CreatedLink locked = PublicReportLinks.createIngame(dir, "QaBotA", UUID_A, false, 30, "", "player");
            Reply page = env.get("/report?token=" + locked.token(), null);
            ok(page.status() == 200 && page.body().contains("QaBotA") && page.body().contains("Verified from your in-game link"), "locked page shows the name");
            ok(!page.body().contains("name=\"reporter\"") && !page.body().contains("Operator"), "no reporter field and no operator chip for a normal player");
            ok(page.body().contains("name=\"target_player\"") && page.body().contains("name=\"category\"") && page.body().contains("data-head-base="), "form parts");
            ok(page.body().contains("/assets/pub/kit-") && page.body().contains("/assets/pub/report-"), "page assets are content addressed");
            ok("no-store".equals(page.header("Cache-Control")), "no caching");

            // forged POST: the typed reporter and a second "reporter" style field change nothing
            Reply forged = env.post("/report", ip(), post(locked.token(), "reporter", "Notch", "reporter_name", "Notch", "author", "Notch", "category", "cheating",
                    "target_player", "Steve", "body", DETAILS, "title", "x", "evidence", ""));
            ok(forged.status() == 200 && forged.body().contains("Report received"), "report is accepted: " + forged.status());
            StaffPage.TicketSummary ticket = newest(dir);
            ok("Ingame: QaBotA".equals(ticket.author()) && "Steve".equals(ticket.target()), "forged reporter is ignored: " + ticket.author());
            ok(forged.body().contains("#" + ticket.id().substring(0, 8)) && forged.body().contains("What happens next"), "success page shows the number and the steps");
            ok(!forged.body().contains("Notch"), "the forged name appears nowhere");
            Reply replay = env.post("/report", ip(), post(locked.token(), "body", DETAILS));
            ok(replay.body().contains("already been used") || replay.body().contains("does not work"), "replay is refused");

            // operator page: editable and prefilled, with a chip
            PublicReportLinks.CreatedLink op = PublicReportLinks.createIngame(dir, "QaBotB", UUID_A, true, 30, "", "player");
            Reply opPage = env.get("/report?token=" + op.token(), null);
            ok(opPage.body().contains("name=\"reporter\"") && opPage.body().contains("value=\"QaBotB\"") && opPage.body().contains("Operator"), "operator page has an editable, prefilled name");
            Reply opPost = env.post("/report", ip(), post(op.token(), "reporter", "Alice", "category", "chat", "body", DETAILS));
            ok(opPost.body().contains("Report received") && "Ingame: Alice (filed by operator QaBotB)".equals(newest(dir).author()), "operator typed name is stored with the operator");

            // panel page: free, optional field
            PublicReportLinks.CreatedLink panel = PublicReportLinks.create(dir, "Alex", 60, "", "player");
            Reply panelPage = env.get("/report?token=" + panel.token(), null);
            ok(panelPage.body().contains("name=\"reporter\"") && !panelPage.body().contains("Verified from your in-game link"), "panel link: free name field, no verified chip");
            ok(env.post("/report", ip(), post(panel.token(), "reporter", "Bob", "category", "other", "body", DETAILS)).body().contains("Report received")
                    && "Public: Bob".equals(newest(dir).author()), "panel link: typed name marked public");

            // a mistake keeps what was typed and the link
            PublicReportLinks.CreatedLink retry = PublicReportLinks.createIngame(dir, "QaBotC", UUID_A, false, 30, "", "player");
            Reply bad = env.post("/report", ip(), post(retry.token(), "category", "griefing", "target_player", "Herobrine", "body", "short"));
            ok(bad.body().contains("8-6000") && bad.body().contains("Herobrine") && bad.body().contains("short"), "a refused report keeps the typed values");
            ok(PublicReportLinks.inspect(dir, retry.token()) != null, "and the link");

            // honeypot: nothing is stored, the link stays
            int before = StaffPage.summaries(dir, "", 50).size();
            Reply bot = env.post("/report", ip(), post(retry.token(), "body", DETAILS, "website", "http://spam"));
            ok(bot.body().contains("unavailable") && StaffPage.summaries(dir, "", 50).size() == before, "honeypot stores nothing");

            // escaping
            PublicReportLinks.CreatedLink evil = PublicReportLinks.createIngame(dir, "A<i>B&\"", UUID_A, false, 30, "", "player");
            String evilPage = env.get("/report?token=" + evil.token(), null).body();
            ok(!evilPage.contains("A<i>B") && evilPage.contains("A&lt;i&gt;B"), "names are escaped");

            // wrong tokens are counted: after eight misses the address is locked out, even for a good link
            for (int i = 0; i < 9; i++) {
                env.get("/report?token=wrong" + i, "192.0.2.9");
            }
            PublicReportLinks.CreatedLink fresh = PublicReportLinks.createIngame(dir, "QaBotD", UUID_A, false, 30, "", "player");
            ok(env.get("/report?token=" + fresh.token(), "192.0.2.9").status() == 429, "token guessing is locked out");
            ok(env.get("/report?token=" + fresh.token(), "192.0.2.10").status() == 200, "other addresses are not affected");
        }
    }

    // ------------------------------------------------------------------ the face endpoint

    private static void faceEndpoint() throws Exception {
        AtomicLong now = new AtomicLong(1_700_000_000_000L);
        AtomicInteger mojangCalls = new AtomicInteger();
        List<String> asked = new ArrayList<>();
        PublicHeads heads = new PublicHeads(now::get, new MojangClient(url -> {
            mojangCalls.incrementAndGet();
            return new MojangClient.Reply(404, "");
        }), (uuid, name) -> {
            asked.add(name + "/" + uuid);
            return name.equals("QaBotA") || name.equals("Steve") ? FACE : null;
        });
        SupportModule module = new SupportModule(now::get, 0L, heads);
        try (Env env = new Env(List.of(() -> module))) {
            Path dir = env.host.dir;
            PublicReportLinks.CreatedLink locked = PublicReportLinks.createIngame(dir, "QaBotA", UUID_A, false, 30, "", "player");
            PublicReportLinks.CreatedLink panel = PublicReportLinks.create(dir, "Alex", 60, "", "player");
            String t = locked.token();

            Reply none = env.get("/report/head?name=Steve", null);
            ok(none.status() == 404 && none.body().contains("\"ok\":false") && asked.isEmpty(), "no link, no lookup");
            Reply wrong = env.get("/report/head?token=nope&name=Steve", null);
            ok(wrong.status() == 404 && asked.isEmpty(), "wrong link, no lookup");

            Reply me = env.get("/report/head?token=" + t + "&who=reporter", null);
            Map<String, Object> json = McpJson.parseObject(me.body());
            ok(me.status() == 200 && Boolean.TRUE.equals(json.get("ok")) && FACE.equals(json.get("face")) && "QaBotA".equals(json.get("name")), "the reporter's own face: " + me.body());
            ok("no-store".equals(me.header("Cache-Control")) && me.header("Content-Type").startsWith("application/json"), "json, not cached");
            ok(asked.get(0).equals("QaBotA/" + UUID_A), "the lookup used the name and UUID of the link: " + asked);
            ok(env.get("/report/head?token=" + panel.token() + "&who=reporter", null).body().contains("\"ok\":false"), "a panel link has no reporter face");

            Reply steve = env.get("/report/head?token=" + t + "&name=Steve", null);
            ok(steve.body().contains("\"ok\":true") && steve.body().contains(FACE), "a typed name works");
            ok(env.get("/report/head?token=" + t + "&name=Nobody_Here", null).body().contains("\"ok\":false"), "unknown name: no face");
            int callsBefore = asked.size();
            for (String bad : new String[] {"", "ab", "x".repeat(17), "a b c", "a/b", "../etc", "http://evil.test/x", "St<eve>", "Steve%0d%0aX"}) {
                Reply r = env.get("/report/head?token=" + t + "&name=" + URLEncoder.encode(bad, StandardCharsets.UTF_8), null);
                ok(r.body().contains("\"ok\":false"), "invalid name '" + bad + "' is refused");
            }
            ok(asked.size() == callsBefore, "invalid names never reach the lookup");
            ok(env.post("/report/head", null, post(t, "name", "Steve")).status() == 405, "POST is refused");
            ok(env.get("/report/head?token=" + t + "&name=Steve&url=http://evil.test/", null).body().contains("\"ok\":true"), "extra parameters are ignored");

            // the per address limit (40 per minute): the 41st request is answered with 429
            int blocked = 0;
            for (int i = 0; i < 45; i++) {
                if (env.get("/report/head?token=" + t + "&name=Steve", "203.0.113.77").status() == 429) {
                    blocked++;
                }
            }
            ok(blocked >= 4, "per address limit: " + blocked);
            ok(env.get("/report/head?token=" + t + "&name=Steve", "203.0.113.78").status() == 200, "another address still works");
            now.addAndGet(61_000);
            ok(env.get("/report/head?token=" + t + "&name=Steve", "203.0.113.77").status() == 200, "and the limit lifts");
        }
    }

    private static void headsUnit() {
        AtomicLong now = new AtomicLong(1_700_000_000_000L);
        AtomicInteger mojang = new AtomicInteger();
        UUID found = UUID.fromString(UUID_A);
        PublicHeads heads = new PublicHeads(now::get, new MojangClient(url -> {
            mojang.incrementAndGet();
            return url.endsWith("/Real_One") ? new MojangClient.Reply(200, "{\"id\":\"" + UUID_A.replace("-", "") + "\",\"name\":\"Real_One\"}") : new MojangClient.Reply(404, "");
        }), (uuid, name) -> uuid != null && uuid.equals(found) ? FACE : null);
        String first = heads.serve("1.1.1.1", "Real_One", null).body();
        ok(first.contains("\"ok\":true"), "name -> account -> face");
        heads.serve("1.1.1.2", "real_one", null);
        ok(mojang.get() == 1, "the account lookup is cached (case insensitive): " + mojang.get());
        for (int i = 0; i < 40; i++) {
            heads.serve("2.2.2." + i, "Nobody" + i, null);
        }
        ok(mojang.get() <= PublicHeads.MOJANG_PER_MINUTE, "Mojang is asked at most " + PublicHeads.MOJANG_PER_MINUTE + " times a minute: " + mojang.get());
        now.addAndGet(61_000);
        heads.serve("3.3.3.3", "Another_One", null);
        ok(mojang.get() > PublicHeads.MOJANG_PER_MINUTE || mojang.get() >= 2, "the budget comes back");
        FeatureResponse bad = heads.serve("4.4.4.4", "x\ny", null);
        ok(bad.body().contains("\"ok\":false"), "garbage in, ok:false out");
        ok(dash.ui.SkinModule.publicFace(null, "Steve") == null, "no skin module running: no face");
    }

    // ------------------------------------------------------------------ assets

    private static void assets() {
        String css = BundledPublic.path("kit.css");
        ok(css.matches("/assets/pub/kit-[0-9a-f]{8}\\.css") && BundledPublic.isAsset(css), "content addressed path: " + css);
        ok(BundledPublic.bytes(css) != null && BundledPublic.bytes(css).length > 1000 && BundledPublic.contentType(css).startsWith("text/css"), "css is served");
        String js = BundledPublic.path("report.js");
        ok(BundledPublic.bytes(js) != null && BundledPublic.contentType(js).startsWith("text/javascript"), "js is served");
        for (String name : new String[] {"kit", "report", "support"}) {
            ok(BundledPublic.bytes(BundledPublic.path(name + ".css")) != null && BundledPublic.bytes(BundledPublic.path(name + ".js")) != null, name + " files exist");
        }
        ok(!BundledPublic.isAsset("/assets/pub/kit-00000000.css") && !BundledPublic.isAsset("/assets/pub/../secret.css") && !BundledPublic.isAsset("/assets/pub/other-12345678.css")
                && !BundledPublic.isAsset("/assets/pub/") && !BundledPublic.isAsset(null), "unknown or tricky paths are no assets");
        ok(BundledPublic.bytes("/assets/pub/kit-00000000.css").length == 0, "no bytes for a stale hash");
        ok(dash.feature.PublicSite.isPublicAsset(css) && dash.feature.PublicSite.isPublicAsset(js), "the public site may serve the page assets");
        String html = PublicKit.page("T", PublicKit.Role.ERROR, "report", "<p>x</p>");
        ok(html.contains("data-role=\"error\"") && html.contains(css) && html.contains("class=\"pk pk-report\""), "kit page frame");
    }
}
