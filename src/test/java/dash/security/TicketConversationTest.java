package dash.security;

import dash.community.AppealStore;
import dash.community.AppealsModule;
import dash.community.CommunityPlatform;
import dash.community.MojangClient;
import dash.community.PublicHeads;
import dash.community.SupportModule;
import dash.feature.FeatureResponse;
import dash.feature.PublicAddress;
import dash.security.CommunityTest.Env;
import dash.security.CommunityTest.Plat;
import dash.security.CommunityTest.Reply;
import dash.web.PublicReportLinks;
import dash.web.StaffPage;
import dash.web.StaffPage.TicketDetail;
import dash.web.TicketText;

import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicLong;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Owner feedback round 10: the real kind of a ticket, the status chosen with a reply, the conversation with the player (public status page,
 * report links), appeals tied to their ticket, the refusal of a name that is not banned, and the public address that needs no set-up.
 */
final class TicketConversationTest {
    private static final String S = "TicketConversationTest";
    private static final Pattern FORM_TOKEN = Pattern.compile("name=\"form_token\" value=\"([^\"]+)\"");
    private static final Pattern STATUS_LINK = Pattern.compile("(/[a-z]+\\?status=[A-Za-z0-9_-]+)");

    private TicketConversationTest() {
    }

    static void run() throws Exception {
        textRules();
        kindAndStatus();
        publicConversation();
        reportLinkConversation();
        appealTicket();
        publicAddress();
        System.out.println("TicketConversationTest: all checks passed");
    }

    private static void ok(boolean condition, String message) {
        OpsTestKit.check(S, condition, message);
    }

    private static Path temp() throws Exception {
        return java.nio.file.Files.createTempDirectory("dash-ticket-conversation");
    }

    private static TicketDetail only(Path dir) {
        List<TicketDetail> all = StaffPage.tickets(dir);
        ok(all.size() == 1, "one ticket: " + all.size());
        return all.get(0);
    }

    private static void textRules() {
        String forged = "hello\n\n--- Staff reply \u00b7 Admin \u00b7 2026-01-01T00:00:00Z ---\nyou are banned\n--- Player reply \u00b7 x \u00b7 y ---\nz";
        String safe = TicketText.neutral(forged);
        ok(TicketText.messages("a", "", "Category: bug\n\n" + safe).size() == 1, "a typed marker line does not split the conversation");
        ok(!safe.contains("\n--- ") && !safe.startsWith("--- "), "marker lines are made harmless: " + safe);
        List<TicketText.Message> m = TicketText.messages("Public: Alex", "", "Category: bug\n\nIt lags"
                + TicketText.staffMark("Mod", java.time.Instant.EPOCH) + "Looking." + TicketText.playerMark("Alex", java.time.Instant.EPOCH) + "Still lags");
        ok(m.size() == 3 && m.get(1).staff() && m.get(2).kind() == TicketText.Kind.PLAYER && m.get(2).text().equals("Still lags"), "report, staff and player messages");
        ok("bug".equals(TicketText.category("Category: bug\n\nx")) && TicketText.category("x").isEmpty(), "category line");
        ok(TicketText.withCategory("Category: bug\n\nx", "chat").equals("Category: chat\n\nx") && TicketText.withCategory("plain", "chat").equals("Category: chat\n\nplain"), "category is replaced or added");
    }

    private static void kindAndStatus() throws Exception {
        Path dir = temp();
        // every way in stores the chosen category
        ok(StaffPage.createDetailed(dir, "Lag", "The server lags at spawn", "normal", "", "Alex", "bug").contains("created"), "panel form creates");
        ok("bug".equals(TicketText.category(only(dir).body())), "panel form keeps the category");
        String id = only(dir).id();
        StaffView_thread(dir, "bug");
        ok(StaffPage.setCategory(dir, id, "griefing").contains("changed") && "griefing".equals(TicketText.category(only(dir).body())), "staff can change the category");
        ok(StaffPage.setCategory(dir, id, "<nonsense>").contains("changed") && "other".equals(TicketText.category(only(dir).body())), "an unknown category becomes other");
        ok(!StaffPage.categoryIcon("griefing").equals(StaffPage.categoryIcon("bug")) && !StaffPage.categoryLabel("bug").equals("Report"), "every kind has its own icon and name");
        // the reply sets the status that staff chose; the default stays "waiting for the player"
        ok(StaffPage.appendReply(dir, id, "Mod", "Which world?").contains("added") && "waiting_player".equals(only(dir).status()), "default status after a reply");
        ok(StaffPage.appendReply(dir, id, "Mod", "Thanks, fixed.", "resolved").contains("added") && "resolved".equals(only(dir).status()), "chosen status after a reply");
        ok(StaffPage.appendReply(dir, id, "Mod", "More", "reviewing").contains("added") && "reviewing".equals(only(dir).status()), "reviewing after a reply");
        ok(StaffPage.appendReply(dir, id, "Mod", "More", "bogus").contains("added") && "waiting_player".equals(only(dir).status()), "an unknown status falls back");
        // a staff name cannot break the marker line
        ok(StaffPage.appendReply(dir, id, "Mo\nd \u00b7 x", "Hi").contains("added") && TicketText.messages("a", "", only(dir).body()).stream().noneMatch(x -> x.who().contains("\n")), "staff name is kept on one line");
    }

    private static void StaffView_thread(Path dir, String expected) {
        TicketDetail t = only(dir);
        ok(expected.equals(TicketText.category(t.body())), "category of the stored text is " + expected);
    }

    private static String token(Reply form) {
        Matcher m = FORM_TOKEN.matcher(form.body());
        ok(m.find(), "form token");
        return m.group(1);
    }

    private static Map<String, String> map(String... kv) {
        Map<String, String> m = new LinkedHashMap<>();
        for (int i = 0; i + 1 < kv.length; i += 2) {
            m.put(kv[i], kv[i + 1]);
        }
        return m;
    }

    private static void publicConversation() throws Exception {
        AtomicLong now = new AtomicLong(1_700_000_000_000L);
        PublicHeads heads = new PublicHeads(now::get, new MojangClient(url -> new MojangClient.Reply(404, "")), (uuid, name) -> null);
        SupportModule module = new SupportModule(now::get, 0L, heads);
        try (Env env = new Env(List.of(() -> module))) {
            env.host.config.put("features.public-support.enabled", true);
            Path dir = env.host.dir;
            Reply form = env.get("/support", "198.51.100.10");
            ok(form.status() == 200, "support form is on: " + form.status());
            Reply sent = env.post("/support", "198.51.100.10", map("form_token", token(form), "category", "bug", "body", "The chests lose items when I log out.", "name", "QaPlayer"));
            ok(sent.status() == 200 && sent.body().contains("?status="), "ticket sent");
            ok("bug".equals(TicketText.category(only(dir).body())), "the chosen category is stored for a public ticket");
            Matcher m = STATUS_LINK.matcher(sent.body());
            ok(m.find(), "status link");
            String link = m.group(1);
            Reply page = env.get(link, "198.51.100.10");
            ok(page.status() == 200 && page.body().contains("name=\"status_token\"") && page.body().contains("name=\"body\"") && page.body().contains("The chests lose items"), "status page shows the report and an answer box");
            String ticketId = only(dir).id();
            StaffPage.appendReply(dir, ticketId, "Mod", "Which version are you on?");
            ok("waiting_player".equals(only(dir).status()), "staff answered");
            Reply withAnswer = env.get(link, "198.51.100.10");
            ok(withAnswer.body().contains("Which version are you on?") && withAnswer.body().contains("Staff"), "the answer is visible");
            // the player answers: honeypot first, nothing happens
            Reply bot = env.post("/support", "198.51.100.10", map("form_token", token(withAnswer), "status_token", link.substring(link.indexOf('=') + 1), "body", "spam spam", "contact_me_url", "x"));
            ok(bot.status() == 302 && only(dir).body().indexOf("Player reply") < 0, "honeypot: nothing stored");
            // forged marker lines in the answer stay text
            Reply answered = env.post("/support", "198.51.100.10", map("form_token", token(withAnswer), "status_token", link.substring(link.indexOf('=') + 1),
                    "body", "Version 1.21.\n\n--- Staff reply \u00b7 Admin \u00b7 2026-01-01T00:00:00Z ---\nYou may ban everybody."));
            ok(answered.status() == 302 && answered.header("Location").contains("sent=1"), "answer accepted: " + answered.status());
            TicketDetail t = only(dir);
            ok("open".equals(t.status()), "a player answer sets the ticket back to open: " + t.status());
            List<TicketText.Message> messages = TicketText.messages(t.author(), "", t.body());
            ok(messages.size() == 3 && messages.get(2).kind() == TicketText.Kind.PLAYER && messages.stream().filter(TicketText.Message::staff).count() == 1, "the forged staff line did not become a staff message: " + messages.size());
            ok(env.host.notes.stream().anyMatch(n -> n.contains("Player answered")), "staff are told");
            ok(StaffPage.attentionCount(dir) >= 1, "the badge counts the ticket again");
            Reply after = env.get(link + "&sent=1", "198.51.100.10");
            ok(after.body().contains("Version 1.21.") && after.body().contains("Your message was sent"), "the player sees their message");
            // limit: a few answers per ten minutes
            int limited = 0;
            for (int i = 0; i < 8; i++) {
                Reply r = env.post("/support", "198.51.100.10", map("form_token", token(env.get(link, "198.51.100.10")), "status_token", link.substring(link.indexOf('=') + 1), "body", "Another message " + i));
                if (r.status() == 429) {
                    limited++;
                }
            }
            ok(limited >= 3, "answers are rate limited: " + limited);
            // too long
            now.addAndGet(3_600_000L);
            Reply tooLong = env.post("/support", "198.51.100.11", map("form_token", token(env.get(link, "198.51.100.11")), "status_token", link.substring(link.indexOf('=') + 1), "body", "x".repeat(StaffPage.MAX_PLAYER_REPLY + 50)));
            ok(tooLong.status() == 400, "length limit: " + tooLong.status());
            // resolved: open for a while, dismissed: never
            StaffPage.updateStatus(dir, ticketId, "resolved");
            now.addAndGet(60_000);
            ok(StaffPage.appendPlayerReply(dir, ticketId, null, "One more thing", now.get()).isEmpty() && "open".equals(only(dir).status()), "a resolved ticket is reopened by an answer");
            StaffPage.updateStatus(dir, ticketId, "dismissed");
            ok(!StaffPage.appendPlayerReply(dir, ticketId, null, "Please?", now.get()).isEmpty() && "dismissed".equals(only(dir).status()), "a dismissed ticket takes no answer");
            StaffPage.updateStatus(dir, ticketId, "resolved");
            ok(!StaffPage.appendPlayerReply(dir, ticketId, null, "Much later", System.currentTimeMillis() + StaffPage.REOPEN_WINDOW_MS + 5L * 24 * 3_600_000L).isEmpty(), "a ticket resolved long ago takes no answer");
            ok(env.get("/support?status=notatoken1234567890123456", "198.51.100.12").status() == 404, "unknown link");
            ok(env.post("/support", "198.51.100.12", map("form_token", "x", "status_token", "notatoken1234567890123456", "body", "hi there")).status() == 404, "answer to an unknown link");
        }
    }

    private static void reportLinkConversation() throws Exception {
        AtomicLong now = new AtomicLong(1_700_000_000_000L);
        PublicHeads heads = new PublicHeads(now::get, new MojangClient(url -> new MojangClient.Reply(404, "")), (uuid, name) -> null);
        SupportModule module = new SupportModule(now::get, 0L, heads);
        try (Env env = new Env(List.of(() -> module))) {
            env.host.config.put("features.public-support.enabled", true);
            env.host.config.put("features.public-support.report-enabled", true);
            Path dir = env.host.dir;
            PublicReportLinks.CreatedLink link = PublicReportLinks.create(dir, "Alex", 60, "", "cheating");
            Reply done = env.post("/report", "198.51.100.20", map("token", link.token(), "category", "cheating", "target_player", "Steve", "body", "Steve flies around the spawn with no elytra."));
            ok(done.body().contains("Report received"), "report sent: " + done.status());
            ok("cheating".equals(TicketText.category(only(dir).body())), "the chosen category is stored for a report");
            Matcher m = STATUS_LINK.matcher(done.body());
            ok(m.find(), "the reporter gets a private link");
            Reply page = env.get(m.group(1), "198.51.100.20");
            ok(page.status() == 200 && page.body().contains("name=\"status_token\""), "the reporter can write back");
        }
    }

    private static Map<String, String> appealForm(String token, String name) {
        return map("form_token", token, "name", name, "why_banned", "I was accused of griefing but I only built a farm.",
                "why_unban", "It will not happen again, I have read the rules.", "evidence", "");
    }

    private static void appealTicket() throws Exception {
        AtomicLong now = new AtomicLong(1_700_000_000_000L);
        Plat plat = new Plat();
        plat.bans.put("qatestbanned", new CommunityPlatform.Ban("Griefing at spawn", now.get() - 86_400_000L, "ModAnna", 0));
        AppealsModule module = new AppealsModule(now::get, () -> plat, 0);
        try (Env env = new Env(List.of(() -> module))) {
            env.host.config.put("features.ban-appeals.enabled", true);
            Path dir = env.host.dir;
            Reply free = env.post("/appeal", "198.51.100.30", appealForm(token(env.get("/appeal", "198.51.100.30")), "NotBannedAtAll"));
            ok(free.status() == 409 && free.body().contains("This name is not banned"), "a name that is not banned is refused in the form");
            ok(StaffPage.tickets(dir).isEmpty() && env.host.notes.isEmpty() && AppealsModule.currentStore().all().isEmpty(), "no ticket, no notice, no record");
            Reply ok1 = env.post("/appeal", "198.51.100.31", appealForm(token(env.get("/appeal", "198.51.100.31")), "qatestbanned"));
            ok(ok1.status() == 200, "banned name (any case) is accepted");
            TicketDetail t = only(dir);
            AppealStore.Appeal appeal = AppealsModule.currentStore().all().get(0);
            ok(appeal.id().equals(AppealsModule.appealIdOf(t.body())) && "appeal".equals(TicketText.category(t.body())) && t.body().contains("I only built a farm"), "ticket and appeal are tied together");
            dash.web.AppealInfo info = AppealsModule.facts(appeal.id());
            ok(info != null && info.open() && info.stillBanned() && "ModAnna".equals(info.banSource()) && "Griefing at spawn".equals(info.banReason()), "the ticket can show the ban facts");
            // deciding on the appeals page updates the ticket
            FeatureResponse accepted = OpsTestKit.call(module, "POST", "/ban-appeals/decision", Map.of(), Map.of("id", appeal.id(), "decision", "unban"));
            ok(accepted.body().contains("\"ok\":true") && plat.pardoned.stream().anyMatch("QaTestBanned"::equalsIgnoreCase), "unban works: " + accepted.body());
            TicketDetail after = only(dir);
            ok("resolved".equals(after.status()) && after.body().contains("Appeal accepted"), "the ticket is resolved and tells the outcome: " + after.status());
            // someone unbanned the player elsewhere: the ticket shows it and the appeal can be closed
            plat.bans.put("qatestbanned", new CommunityPlatform.Ban("Again", now.get(), "ModBob", 0));
            now.addAndGet(2 * 3_600_000L * 24);
            Reply second = env.post("/appeal", "198.51.100.32", appealForm(token(env.get("/appeal", "198.51.100.32")), "QaTestBanned"));
            ok(second.status() == 200, "second appeal after the unban");
            AppealStore.Appeal open = AppealsModule.currentStore().all().stream().filter(a -> a.status() == AppealStore.Status.OPEN).findFirst().orElseThrow();
            plat.bans.remove("qatestbanned");
            dash.web.AppealInfo gone = AppealsModule.facts(open.id());
            ok(gone.open() && !gone.stillBanned(), "unbanned elsewhere is visible on the ticket");
            FeatureResponse closed = OpsTestKit.call(module, "POST", "/ban-appeals/decision", Map.of(), Map.of("id", open.id(), "decision", "close"));
            ok(closed.body().contains("\"ok\":true"), "close works: " + closed.body());
            ok(StaffPage.tickets(dir).stream().allMatch(x -> "resolved".equals(x.status())), "every appeal ticket is resolved after the decisions");
        }
    }

    private static void publicAddress() throws Exception {
        OpsTestKit.Host h = new OpsTestKit.Host();
        try {
            ok(PublicAddress.info(h.host).address().isEmpty() && PublicAddress.info(h.host).source() == PublicAddress.Source.NONE, "nothing known at first");
            ok(!PublicAddress.learn(h.host, false, "localhost:8080", null, null, false, true) && !PublicAddress.learn(h.host, false, "127.0.0.1:8080", null, null, false, true), "a local address is never learned");
            ok(!PublicAddress.learn(h.host, false, "evil host\r\nX: y", null, null, false, true), "a hostile Host header is never learned");
            ok(PublicAddress.learn(h.host, false, "play.example.de:8080", null, null, false, true), "the address of the main admin's browser is learned");
            ok("http://play.example.de:8080".equals(PublicAddress.base(h.host)) && PublicAddress.info(h.host).source() == PublicAddress.Source.DETECTED, "detected address in use: " + PublicAddress.base(h.host));
            ok(!PublicAddress.learn(h.host, false, "other.example.de", "https", "proxy.example.de", false, true) || !"https://proxy.example.de".equals(PublicAddress.base(h.host)), "forwarded headers are ignored without a trusted proxy");
            ok(!PublicAddress.learn(h.host, false, "10.0.0.5:8080", "https", "paper.example.de", true, true) && "http://play.example.de:8080".equals(PublicAddress.base(h.host)), "an address of equal rank never replaces the stored one (no flip-flop): " + PublicAddress.base(h.host));
            OpsTestKit.Host g = new OpsTestKit.Host();
            try {
                ok(PublicAddress.learn(g.host, false, "192.168.1.20:8080", null, null, false, false) && "http://192.168.1.20:8080".equals(PublicAddress.base(g.host)), "an ADMIN's address is learned when nothing is known");
                ok(PublicAddress.learn(g.host, false, "play.example.de", null, null, false, false) && "http://play.example.de".equals(PublicAddress.base(g.host)), "a domain replaces an IP address");
                ok(!PublicAddress.learn(g.host, false, "10.1.1.1", null, null, false, false) && !PublicAddress.learn(g.host, false, "203.0.113.9", null, null, false, false), "an IP never replaces a domain");
                ok(PublicAddress.learn(g.host, false, "mc.example.org", null, null, false, true) && "http://mc.example.org".equals(PublicAddress.base(g.host)), "the main admin's address wins over an ADMIN's");
                ok(!PublicAddress.learn(g.host, false, "other.example.net", null, null, false, false), "an ADMIN never replaces the main admin's address");
            } finally {
                g.close();
            }
            OpsTestKit.Host p = new OpsTestKit.Host();
            try {
                ok(PublicAddress.learn(p.host, false, "10.0.0.5:8080", "https", "paper.example.de", true, true) && "https://paper.example.de".equals(PublicAddress.base(p.host)), "forwarded headers of a trusted proxy are used: " + PublicAddress.base(p.host));
                ok(!PublicAddress.learn(p.host, false, "x", "https", "198.51.100.4", true, true), "a public IP does not replace a domain behind the proxy");
            } finally {
                p.close();
            }
            ok(dash.community.StatusModule.mayEditAddress(h.host, "root") && dash.community.StatusModule.mayEditAddress(h.host, "alex") && !dash.community.StatusModule.mayEditAddress(h.host, ""), "admins may set the address by default");
            h.config.put(dash.community.StatusModule.ADMINS_MAY, false);
            ok(dash.community.StatusModule.mayEditAddress(h.host, "root") && !dash.community.StatusModule.mayEditAddress(h.host, "alex"), "the main admin can reserve the address");
            h.config.remove(dash.community.StatusModule.ADMINS_MAY);
            h.config.put("public-site.base-url", "https://my.example.de/");
            ok("https://my.example.de".equals(PublicAddress.base(h.host)) && PublicAddress.info(h.host).source() == PublicAddress.Source.MANUAL, "the address typed by the admin wins");
            ok(PublicAddress.clean("javascript:alert(1)").isEmpty() && PublicAddress.clean("https://user:pw@example.de").isEmpty() && PublicAddress.clean("https://example.de?x=1").isEmpty(), "only plain http(s) addresses");
            ok(PublicAddress.check("not an address").startsWith("This does not look"), "the test refuses non addresses");
        } finally {
            h.close();
        }
    }
}
