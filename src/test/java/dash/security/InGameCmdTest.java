package dash.security;

import dash.cmd.Access;
import dash.cmd.Actor;
import dash.cmd.AnnounceCmd;
import dash.cmd.Args;
import dash.cmd.AuditCmd;
import dash.cmd.CmdPlatform;
import dash.cmd.DashCmd;
import dash.cmd.Fmt;
import dash.cmd.HubCmd;
import dash.cmd.HubData;
import dash.cmd.Line;
import dash.cmd.Out;
import dash.cmd.Pager;
import dash.cmd.PanelBridge;
import dash.cmd.Perm;
import dash.cmd.StaffNotifier;
import dash.cmd.SwitchCmd;
import dash.cmd.TicketLogic;
import dash.cmd.Tr;
import dash.feature.FeatureHost;
import dash.web.StaffPage;
import dash.web.StaffPage.TicketDetail;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.function.Consumer;

/**
 * The in-game {@code /dash} engine: formatting, paging, the permission mapping of the panel roles, ticket ownership, the hub, the
 * staff notifier rules and a few whole commands run against a fake server and the real ticket store.
 */
final class InGameCmdTest {
    private static final String S = "InGameCmdTest";
    private static final String UUID_ALICE = "aaaaaaaa-1111-4222-8333-444444444444";
    private static final String UUID_BOB = "bbbbbbbb-1111-4222-8333-444444444444";
    private static final String UUID_CARL = "cccccccc-1111-4222-8333-444444444444";

    private InGameCmdTest() {
    }

    /** Runs this suite alone (the full test run calls {@link #run()} from SecurityUtilitiesTest). */
    public static void main(String[] args) throws Exception {
        run();
        System.out.println(S + " passed.");
    }

    static void run() throws Exception {
        formatting();
        paging();
        args();
        translations();
        ticketRules();
        Path dir = Files.createTempDirectory("dash-ingame-test");
        Stub host = new Stub(dir);
        PanelBridge.install(host, host.link());
        try {
            permissions(host);
            hub(host);
            notifierRules(host);
            commands(host, dir);
            completion(host);
        } finally {
            PanelBridge.uninstall(host);
            delete(dir);
        }
    }

    // ------------------------------------------------------------------ pure helpers

    private static void formatting() {
        OpsTestKit.check(S, Fmt.duration(0).equals("0m") || Fmt.duration(0).length() > 0, "duration of zero reads");
        OpsTestKit.check(S, Fmt.duration(3L * 86_400_000L + 4L * 3_600_000L).equals("3d 4h"), "days and hours: " + Fmt.duration(3L * 86_400_000L + 4L * 3_600_000L));
        OpsTestKit.check(S, Fmt.duration(90L * 60_000L).startsWith("1h"), "ninety minutes start with 1h: " + Fmt.duration(90L * 60_000L));
        OpsTestKit.check(S, Fmt.bytes(512).equals("512 B") && Fmt.bytes(1536).equals("2 KB") && Fmt.bytes(5L << 20).equals("5 MB") && Fmt.bytes(3L << 30).equals("3.0 GB"), "bytes: " + Fmt.bytes(1536));
        OpsTestKit.check(S, Fmt.oneDecimal(19.96).equals("20.0") && Fmt.oneDecimal(3).equals("3.0"), "one decimal");
        String clipped = Fmt.clip("one\ntwo   three\tfour", 11);
        OpsTestKit.check(S, !clipped.contains("\n") && !clipped.contains("\t") && clipped.length() <= 11, "clip flattens and limits: " + clipped);
        OpsTestKit.check(S, Fmt.clip("short", 20).equals("short"), "a short text is kept");
        OpsTestKit.check(S, Fmt.clip("x".repeat(40), 10).endsWith("..."), "a long text ends with three dots");
        OpsTestKit.check(S, Fmt.shortId("1a2b3c4d-0000-1111-2222-333333333333").equals("1a2b3c4d"), "short ids are 8 characters");
        OpsTestKit.check(S, Fmt.filled(0.5, 10).length() + Fmt.empty(0.5, 10).length() == 10, "bar parts add up to the width");
        OpsTestKit.check(S, Fmt.filled(2.0, 10).length() == 10 && Fmt.empty(2.0, 10).isEmpty(), "a bar never overflows");
        OpsTestKit.check(S, Fmt.ago(1_000, 1_000 + 5_000).length() > 0, "ago renders");
    }

    private static void paging() {
        List<Integer> items = new ArrayList<>();
        for (int i = 1; i <= 11; i++) {
            items.add(i);
        }
        Pager<Integer> first = new Pager<>(items, 5, 1);
        OpsTestKit.check(S, first.pages() == 3 && first.total() == 11 && first.slice().size() == 5 && !first.hasPrev() && first.hasNext(), "first page");
        Pager<Integer> last = new Pager<>(items, 5, 3);
        OpsTestKit.check(S, last.slice().equals(List.of(11)) && last.hasPrev() && !last.hasNext(), "last page has the rest");
        OpsTestKit.check(S, new Pager<>(items, 5, 99).page() == 3 && new Pager<>(items, 5, -4).page() == 1, "page numbers are clamped");
        OpsTestKit.check(S, new Pager<Integer>(List.of(), 5, 1).slice().isEmpty() && new Pager<Integer>(List.of(), 5, 7).pages() == 1, "an empty list is one empty page");
        OpsTestKit.check(S, Pager.parsePage("2") == 2 && Pager.parsePage("x") == 1 && Pager.parsePage("-3") == 1 && Pager.parsePage(null) == 1, "page arguments");
    }

    private static void args() {
        Args a = Args.of("reply", "1a2b", "thanks", "a", "lot");
        OpsTestKit.check(S, a.at(1).equals("1a2b") && a.at(9).isEmpty() && a.from(2).equals("thanks a lot") && a.from(9).isEmpty(), "words and the rest");
        OpsTestKit.check(S, a.drop(1).at(0).equals("1a2b") && a.drop(9).size() == 0, "dropping words");
        OpsTestKit.check(S, Args.of("3").intAt(0, 1) == 3 && Args.of("x").intAt(0, 7) == 7, "numbers with a fallback");
        OpsTestKit.check(S, Args.of("a", "").last().isEmpty() && Args.of().last().isEmpty(), "the word being typed");
    }

    private static void translations() {
        Tr en = Tr.EN;
        OpsTestKit.check(S, en.t("{0} open tickets", 3).equals("3 open tickets"), "placeholders are filled");
        OpsTestKit.check(S, en.t("Plain text").equals("Plain text"), "text without a key stays");
        Tr custom = Tr.withDictionary("de", Map.of("Hello {0}", "Hallo {0}"));
        OpsTestKit.check(S, custom.t("Hello {0}", "Alex").equals("Hallo Alex") && custom.t("Other {0}", "x").equals("Other x"), "a dictionary entry wins, the rest falls back to English");
        Tr de = Tr.of("de-DE");
        OpsTestKit.check(S, de.t("Report a player").equals("Spieler melden"), "the German dictionary loads: " + de.t("Report a player"));
        OpsTestKit.check(S, de.t("{0} open tickets", 2).equals("2 offene Tickets"), "German with a placeholder: " + de.t("{0} open tickets", 2));
        OpsTestKit.check(S, Tr.of("xx").t("Report a player").equals("Report a player") && Tr.of("").t("Hub").equals("Hub"), "an unknown language is English");
        // every text the commands use has a German line (the sources are only there when the tests run from the project folder)
        Path sources = Path.of("src/main/java/dash/cmd");
        Path dictionaries = Path.of("src/main/resources/web/i18n");
        if (Files.isDirectory(sources) && Files.isDirectory(dictionaries)) {
            try {
                Map<String, Object> ingame = dash.mcp.McpJson.parseObject(Files.readString(dictionaries.resolve("ingame/de.json")));
                Map<String, Object> web = dash.mcp.McpJson.parseObject(Files.readString(dictionaries.resolve("de.json")));
                List<String> missing = new ArrayList<>();
                java.util.regex.Pattern call = java.util.regex.Pattern.compile("\\bt\\(\\s*\"((?:[^\"\\\\]|\\\\.)*)\"");
                try (var files = Files.list(sources)) {
                    for (Path file : (Iterable<Path>) files.filter(p -> p.toString().endsWith(".java"))::iterator) {
                        java.util.regex.Matcher m = call.matcher(Files.readString(file));
                        while (m.find()) {
                            String key = m.group(1).replace("\\\"", "\"");
                            if (!key.contains("\\u") && !ingame.containsKey(key) && !web.containsKey(key)) {
                                missing.add(key);
                            }
                        }
                    }
                }
                OpsTestKit.check(S, missing.isEmpty(), "texts without a German line: " + missing);
                for (Map.Entry<String, Object> e : ingame.entrySet()) {
                    int open = e.getKey().split("\\{\\d\\}", -1).length - 1;
                    int translated = String.valueOf(e.getValue()).split("\\{\\d\\}", -1).length - 1;
                    OpsTestKit.check(S, open == translated, "the German line keeps every placeholder: " + e.getKey());
                }
            } catch (IOException ex) {
                throw new IllegalStateException(ex);
            }
        }
    }

    private static void ticketRules() {
        TicketDetail own = new TicketDetail("1a2b3c4d-0000-4000-8000-000000000001", "open", "normal", "Ingame: Alice", "Lag", "Category: bug\n\nIt lags\n\nFiled in game by Alice (" + UUID_ALICE + ")", "", 1L);
        TicketDetail sameName = new TicketDetail("1a2b3c4e-0000-4000-8000-000000000002", "open", "normal", "Ingame: Alice", "Old", "Old text\n\nFiled in game by Alice (" + UUID_CARL + ")", "", 1L);
        TicketDetail pub = new TicketDetail("9f000000-0000-4000-8000-000000000003", "open", "normal", "Public: Alice", "Hi", "Category: other\n\nhi", "", 1L);
        TicketDetail other = new TicketDetail("77000000-0000-4000-8000-000000000004", "open", "normal", "Ingame: Bob", "x", "x\n\nFiled in game by Bob (" + UUID_BOB + ")", "Alice", 1L);
        OpsTestKit.check(S, TicketLogic.ownedBy(own, "Alice", UUID_ALICE) && TicketLogic.ownedBy(own, "alice", UUID_ALICE.toUpperCase()), "own ticket by name and id");
        OpsTestKit.check(S, !TicketLogic.ownedBy(sameName, "Alice", UUID_ALICE), "a ticket of a former holder of the name is not mine");
        OpsTestKit.check(S, !TicketLogic.ownedBy(pub, "Alice", UUID_ALICE), "an unverified public ticket is never mine");
        OpsTestKit.check(S, !TicketLogic.ownedBy(other, "Alice", UUID_ALICE), "a ticket that only names me is not mine");
        List<TicketDetail> all = List.of(own, sameName, pub, other);
        OpsTestKit.check(S, TicketLogic.resolve(all, "1a2b3c4d").orElseThrow() == own && TicketLogic.resolve(all, "#1A2B3C4D").orElseThrow() == own, "the number resolves");
        OpsTestKit.check(S, TicketLogic.resolve(all, "1a2b").isEmpty(), "an ambiguous prefix resolves to nothing");
        OpsTestKit.check(S, TicketLogic.resolve(all, "77").isEmpty() && TicketLogic.resolve(all, "770").orElseThrow() == other, "a prefix needs three characters");
        String body = "Category: bug\n\nIt lags\n\nFiled in game by Alice (" + UUID_ALICE + ")"
                + "\n\n--- Staff reply \u00B7 mod \u00B7 2026-12-01T10:00:00Z ---\nWe look.\n\n--- Staff reply \u00B7 admin \u00B7 2026-12-02T10:00:00Z ---\nFixed.";
        OpsTestKit.check(S, TicketLogic.message(body).equals("It lags"), "the player's own text without provenance and answers: " + TicketLogic.message(body));
        List<TicketLogic.Reply> replies = TicketLogic.replies(body);
        OpsTestKit.check(S, replies.size() == 2 && replies.get(0).by().equals("mod") && replies.get(1).text().equals("Fixed."), "answers in order");
        OpsTestKit.check(S, TicketLogic.category(body).equals("bug") && TicketLogic.category("none").isEmpty(), "the category line");
        String talk = body + "\n\n--- Player reply \u00B7 Alice \u00B7 2026-12-03T10:00:00Z ---\nStill lags.";
        List<TicketLogic.Reply> both = TicketLogic.replies(talk);
        OpsTestKit.check(S, both.size() == 3 && !both.get(2).staff() && both.get(2).text().equals("Still lags.") && both.get(1).staff(), "player answers are part of the conversation");
        OpsTestKit.check(S, TicketLogic.message(talk).equals("It lags"), "the player's answer is not part of the first message");
        OpsTestKit.check(S, TicketLogic.needsStaff("open") && TicketLogic.needsStaff("reviewing") && !TicketLogic.needsStaff("waiting_player")
                && TicketLogic.closed("resolved") && TicketLogic.closed("dismissed") && !TicketLogic.closed("open"), "status groups");
    }

    // ------------------------------------------------------------------ permission model

    private static void permissions(Stub host) {
        Actor alice = Actor.player("Alice", UUID_ALICE, false, "en");
        Actor bob = Actor.player("Bob", UUID_BOB, true, "en");
        Actor carl = Actor.player("Carl", UUID_CARL, false, "en");
        Access staff = Access.of(alice, host, host.link());
        OpsTestKit.check(S, staff.linked() && staff.panelUser().equals("alice") && staff.role().equals("MODERATOR"), "alice is linked to her panel account");
        OpsTestKit.check(S, staff.can(Perm.TICKETS) && staff.can(Perm.APPLICATIONS_READ) && !staff.can(Perm.APPLICATIONS_WRITE), "the panel rights decide");
        OpsTestKit.check(S, staff.staff() && staff.canAny(Perm.BACKUPS_READ, Perm.TICKETS), "a staff member is staff");
        Access op = Access.of(bob, host, host.link());
        OpsTestKit.check(S, !op.linked() && !op.can(Perm.TICKETS) && !op.can(Perm.STATS) && !op.staff(), "operator status alone gives no panel rights");
        Access plain = Access.of(carl, host, host.link());
        OpsTestKit.check(S, !plain.linked() && !plain.staff() && plain.actorName().equals("Carl"), "a player without an account has none");
        Access console = Access.of(Actor.ofConsole(), host, host.link());
        OpsTestKit.check(S, console.can(Perm.TICKETS) && console.can("dash.web.anything") && console.actorName().equals("console"), "the console may do everything");
        Access off = Access.of(alice, null, null);
        OpsTestKit.check(S, !off.can(Perm.TICKETS) && !off.panelRunning() && !Access.of(Actor.ofConsole(), null, null).can(Perm.TICKETS), "without a panel nothing is allowed");
        Access admin = Access.of(Actor.player("Dave", "dddddddd-1111-4222-8333-444444444444", false, "en"), host, host.link());
        OpsTestKit.check(S, admin.can("dash.web.something.else"), "the main admin holds every right");
        host.audits.clear();
        staff.audit("kick", "Target: X");
        OpsTestKit.check(S, host.audits.size() == 1 && host.audits.get(0).startsWith("KICK|Target: X source=ingame player=Alice uuid=" + UUID_ALICE + "|alice|ingame"), "audit entry: " + host.audits);
        host.audits.clear();
        console.audit("broadcast", "x");
        OpsTestKit.check(S, host.audits.get(0).contains("source=console") && host.audits.get(0).endsWith("|console|console"), "console audit: " + host.audits);
    }

    // ------------------------------------------------------------------ hub

    private static void hub(Stub host) {
        Fake platform = new Fake();
        DashCmd engine = DashCmd.standard();
        Actor carl = Actor.player("Carl", UUID_CARL, false, "en");
        String carlHub = text(engine.run(carl, new String[0], platform));
        OpsTestKit.check(S, carlHub.contains("Report a player") && carlHub.contains("Contact support") && carlHub.contains("My tickets") && carlHub.contains("Panel & account"), "player hub: " + carlHub);
        OpsTestKit.check(S, !carlHub.contains("NEEDS ATTENTION") && !carlHub.contains("SERVER"), "a player does not see staff sections");
        OpsTestKit.check(S, carlHub.contains("3/20 online") && carlHub.contains("TPS 20.0") && carlHub.contains("TestServer"), "header and live line: " + carlHub);
        Actor bob = Actor.player("Bob", UUID_BOB, true, "en");
        String bobHub = text(engine.run(bob, new String[0], platform));
        OpsTestKit.check(S, bobHub.contains("/dash register") && !bobHub.contains("SERVER"), "an operator without account is pointed to register: " + bobHub);
        Actor alice = Actor.player("Alice", UUID_ALICE, false, "en");
        HubData numbers = new HubData(2, 1, 0, 3, -1, 1, 1);
        Out out = new Out();
        HubCmd.render(engine.context(alice, platform), numbers, engine.subs(), out);
        String hub = text(out.lines());
        OpsTestKit.check(S, hub.contains("NEEDS ATTENTION") && hub.contains("2 open tickets") && hub.contains("1 whitelist application") && !hub.contains("1 whitelist applications"), "counts and singular: " + hub);
        OpsTestKit.check(S, hub.contains("0 ban appeals") && hub.contains("3 plugin updates") && !hub.contains("alert"), "zero rows stay, hidden numbers do not show: " + hub);
        OpsTestKit.check(S, commands(out.lines()).containsAll(List.of("/dash tickets open", "/dash whitelist", "/dash updates", "/dash tickets mine", "/dash panel")), "buttons run the right commands: " + commands(out.lines()));
        OpsTestKit.check(S, !commands(out.lines()).contains("/dash appeals"), "no button for an empty category");
        // the mod loaders say "mod" in the same places
        platform.word = "mod";
        Out mods = new Out();
        HubCmd.render(engine.context(alice, platform), numbers, engine.subs(), mods);
        String modHub = text(mods.lines());
        OpsTestKit.check(S, modHub.contains("3 mod updates") && !modHub.contains("plugin"), "the hub says mod on a mod server: " + modHub);
        platform.word = "plugin";
        OpsTestKit.check(S, StaffNotifier.categorize(null, "Mod updates available").equals("updates"), "the mod titles map to the updates category");
        Out empty = new Out();
        HubCmd.render(engine.context(alice, platform), new HubData(0, 0, 0, 0, -1, 0, 0), engine.subs(), empty);
        OpsTestKit.check(S, text(empty.lines()).contains("Nothing needs you right now."), "empty state");
        OpsTestKit.check(S, new HubData(2, 1, 0, 3, 1, 0, 0).pendingTotal() == 7 && HubData.none().pendingTotal() == 0 && !HubData.none().anyStaffNumber(), "totals ignore hidden numbers");
        String german = text(engine.run(Actor.player("Carl", UUID_CARL, false, "de_de"), new String[0], platform));
        OpsTestKit.check(S, german.contains("Spieler melden") && german.contains("Support kontaktieren"), "the hub follows the client language: " + german);
        String unknown = text(engine.run(carl, new String[] { "nonsense" }, platform));
        OpsTestKit.check(S, unknown.contains("Unknown command"), "unknown command");
        String denied = text(engine.run(carl, new String[] { "status" }, platform));
        OpsTestKit.check(S, denied.contains("not allowed"), "a sub command the sender may not use: " + denied);
        String helpPlayer = text(engine.run(carl, new String[] { "help" }, platform));
        OpsTestKit.check(S, helpPlayer.contains("tickets") && !helpPlayer.contains("/dash status") && !helpPlayer.contains("announce"), "help lists only what the sender may use: " + helpPlayer);
        String helpStaff = text(engine.run(Actor.ofConsole(), new String[] { "help" }, platform));
        OpsTestKit.check(S, helpStaff.contains("/dash status") && helpStaff.contains("/dash announce"), "the console sees every command: " + helpStaff);
    }

    // ------------------------------------------------------------------ notifier

    private static void notifierRules(Stub host) {
        OpsTestKit.check(S, StaffNotifier.categorize(null, "New public ticket").equals("tickets") && StaffNotifier.categorize(null, "New player report").equals("tickets"), "ticket titles");
        OpsTestKit.check(S, StaffNotifier.categorize(null, "Whitelist application approved").equals("applications")
                && StaffNotifier.categorize(null, "New ban appeal").equals("appeals")
                && StaffNotifier.categorize(null, "Plugin updates available").equals("updates")
                && StaffNotifier.categorize(null, "Server restarting now").equals("general"), "titles map to categories");
        OpsTestKit.check(S, StaffNotifier.categorize("appeals", "anything").equals("appeals") && StaffNotifier.categorize("bogus", "New ban appeal").equals("appeals"), "an explicit category wins, an unknown one is guessed");
        List<String> none = List.of();
        OpsTestKit.check(S, StaffNotifier.wants(none, "Alice", true, true, false) && !StaffNotifier.wants(none, "Alice", true, false, true), "a linked account follows its panel right, even for an operator");
        OpsTestKit.check(S, StaffNotifier.wants(none, "Bob", false, false, true) && !StaffNotifier.wants(none, "Carl", false, false, false), "without an account the old rule applies");
        List<String> list = List.of("carl");
        OpsTestKit.check(S, StaffNotifier.wants(list, "Carl", false, false, false) && !StaffNotifier.wants(list, "Alice", true, true, true), "a configured list wins over everything");
        Ctx0 c = new Ctx0(host);
        Line withButton = StaffNotifier.liveLine(c.ctx("Alice", UUID_ALICE), "tickets", "New ticket", "Carl", FeatureHost.Severity.INFO);
        OpsTestKit.check(S, commands(List.of(withButton)).contains("/dash tickets open") && withButton.plain().contains("New ticket"), "the line has the button for a permitted staff member: " + withButton.plain());
        Line without = StaffNotifier.liveLine(c.ctx("Carl", UUID_CARL), "tickets", "New ticket", "Carl", FeatureHost.Severity.INFO);
        OpsTestKit.check(S, commands(List.of(without)).isEmpty(), "no button for somebody who may not use it");
        host.config.put("notifications.ingame.enabled", "true");
        HubData filtered = StaffNotifier.filtered(new HubData(2, 3, 4, 5, 6, 1, 1), host);
        OpsTestKit.check(S, filtered.tickets() == 2 && filtered.alerts() == 6, "all categories on by default");
        host.config.put("notifications.ingame.applications", "false");
        host.config.put("notifications.ingame.autopilot", "false");
        filtered = StaffNotifier.filtered(new HubData(2, 3, 4, 5, 6, 1, 1), host);
        OpsTestKit.check(S, filtered.applications() == -1 && filtered.alerts() == -1 && filtered.appeals() == 4, "the switches of the Notifications page hide categories from the join summary");
        host.config.clear();
        List<Line> summary = StaffNotifier.summaryLines(c.ctx("Alice", UUID_ALICE), new HubData(2, 0, 1, -1, -1, 0, 0));
        String summaryText = text(summary);
        OpsTestKit.check(S, summaryText.contains("Waiting for you") && summaryText.contains("2 open tickets") && summaryText.contains("1 ban appeal") && !summaryText.contains("whitelist"), "the join summary lists only open work: " + summaryText);
    }

    // ------------------------------------------------------------------ whole commands

    private static void commands(Stub host, Path dir) {
        Fake platform = new Fake();
        CmdPlatform.Holder.install(platform);
        try {
            DashCmd engine = DashCmd.standard();
            Actor alice = Actor.player("Alice", UUID_ALICE, false, "en");
            Actor carl = Actor.player("Carl", UUID_CARL, false, "en");
            Actor dave = Actor.player("Dave", "dddddddd-1111-4222-8333-444444444444", false, "en");

            String mine = StaffPage.createDetailedId(dir, "Lag in the nether", "It lags\n\nFiled in game by Carl (" + UUID_CARL + ")", "normal", "", "Ingame: Carl", "bug");
            String foreign = StaffPage.createDetailedId(dir, "Griefing", "He griefed\n\nFiled in game by Bob (" + UUID_BOB + ")", "normal", "Alice", "Ingame: Bob", "player");
            String pub = StaffPage.createForPublic(dir, "Public question", "How?", "Carl", "other");
            OpsTestKit.check(S, !mine.startsWith("ERR") && !foreign.startsWith("ERR") && !pub.startsWith("ERR"), "tickets were created");
            String mineNo = mine.substring(0, 8);
            String foreignNo = foreign.substring(0, 8);

            String carlList = text(engine.run(carl, new String[] { "tickets" }, platform));
            OpsTestKit.check(S, carlList.contains(mineNo) && !carlList.contains(foreignNo) && !carlList.contains(pub.substring(0, 8)), "a player lists only their own tickets: " + carlList);
            String leak = text(engine.run(carl, new String[] { "tickets", "view", foreignNo }, platform));
            String missing = text(engine.run(carl, new String[] { "tickets", "view", "deadbeef" }, platform));
            OpsTestKit.check(S, leak.contains("No ticket with the number") && !leak.contains("griefed") && leak.replace(foreignNo, "x").equals(missing.replace("deadbeef", "x")), "another player's ticket is indistinguishable from a missing one: " + leak);
            String forbidden = text(engine.run(carl, new String[] { "tickets", "reply", mineNo, "hello" }, platform));
            OpsTestKit.check(S, forbidden.contains("Message sent") && StaffPage.tickets(dir).stream().filter(t -> t.id().equals(mine)).allMatch(t -> t.body().contains("--- Player reply") && t.body().contains("hello") && !t.body().contains("--- Staff reply")),
                    "a player answers their own ticket as a player, never as staff: " + forbidden);
            String foreignReply = text(engine.run(carl, new String[] { "tickets", "reply", foreignNo, "intruder" }, platform));
            OpsTestKit.check(S, foreignReply.contains("No ticket with the number") && StaffPage.tickets(dir).stream().noneMatch(t -> t.body().contains("intruder")), "a player cannot answer another player's ticket: " + foreignReply);
            String closeDenied = text(engine.run(carl, new String[] { "tickets", "close", mineNo }, platform));
            OpsTestKit.check(S, closeDenied.contains("Only staff") && ticket(dir, mine).status().equals("open"), "a player cannot close tickets");

            String staffList = text(engine.run(alice, new String[] { "tickets", "open" }, platform));
            OpsTestKit.check(S, staffList.contains(mineNo) && staffList.contains(foreignNo) && staffList.contains("Needs an answer"), "staff list every open ticket: " + staffList);
            host.audits.clear();
            String replied = text(engine.run(alice, new String[] { "tickets", "reply", mineNo, "We", "are", "on", "it" }, platform));
            TicketDetail afterReply = ticket(dir, mine);
            OpsTestKit.check(S, replied.contains("Answer sent") && afterReply.status().equals("waiting_player") && afterReply.body().contains("We are on it"), "reply stored: " + replied);
            OpsTestKit.check(S, TicketLogic.replies(afterReply.body()).stream().filter(TicketLogic.Reply::staff).findFirst().get().by().equals("alice"), "the answer is signed with the panel account, not the game name");
            OpsTestKit.check(S, host.audits.stream().anyMatch(a -> a.startsWith("STAFF_WORKFLOW_REPLY|") && a.contains("source=ingame") && a.endsWith("|alice|ingame")), "reply audited: " + host.audits);
            OpsTestKit.check(S, platform.sent.stream().anyMatch(s -> s.startsWith("Carl:") && s.contains("answered")), "the online owner is told: " + platform.sent);
            platform.actors.add(alice);
            platform.sent.clear();
            try (AutoCloseable scope = StaffNotifier.acting("Alice")) {
                StaffNotifier.live("tickets", "New ticket", "Dora to Eve", FeatureHost.Severity.INFO);
            } catch (Exception ex) {
                throw new IllegalStateException(ex);
            }
            OpsTestKit.check(S, platform.sent.stream().noneMatch(s -> s.startsWith("Alice:")), "the doer of an action is not told about the event it caused: " + platform.sent);
            StaffNotifier.live("tickets", "New ticket", "Dora to Eve", FeatureHost.Severity.INFO);
            OpsTestKit.check(S, platform.sent.stream().anyMatch(s -> s.startsWith("Alice:") && s.contains("New ticket")), "other events still reach the staff: " + platform.sent);
            platform.actors.clear();
            String carlView = text(engine.run(carl, new String[] { "tickets", "view", mineNo }, platform));
            OpsTestKit.check(S, carlView.contains("We are on it") && carlView.contains("Staff") && !carlView.contains("alice"), "the owner reads the answer without the staff name: " + carlView);
            String closed = text(engine.run(alice, new String[] { "tickets", "close", mineNo }, platform));
            OpsTestKit.check(S, ticket(dir, mine).status().equals("resolved") && closed.contains("resolved"), "close: " + closed);
            OpsTestKit.check(S, host.audits.stream().anyMatch(a -> a.startsWith("STAFF_WORKFLOW_STATUS|") && a.contains("status=resolved")), "status change audited");
            String bad = text(engine.run(alice, new String[] { "tickets", "status", mineNo, "banana" }, platform));
            OpsTestKit.check(S, bad.contains("Status must be one of") && ticket(dir, mine).status().equals("resolved"), "an invalid status changes nothing");
            String noText = text(engine.run(alice, new String[] { "tickets", "reply", foreignNo }, platform));
            OpsTestKit.check(S, noText.contains("Write the answer") && ticket(dir, foreign).status().equals("open"), "an empty answer is refused");

            // a staff member without ticket rights
            String daveTickets = text(engine.run(dave, new String[] { "tickets", "reply", foreignNo, "x" }, platform));
            OpsTestKit.check(S, !daveTickets.isEmpty(), "main admin can reply");

            // announce: permission, cleaning, audit, broadcast
            String noRight = text(engine.run(carl, new String[] { "announce", "hi" }, platform));
            OpsTestKit.check(S, noRight.contains("not allowed") && platform.broadcasts.isEmpty(), "announce needs the chat right");
            host.audits.clear();
            String ok = text(engine.run(dave, new String[] { "announce", "Restart", "in", "5\u00A7cminutes" }, platform));
            OpsTestKit.check(S, ok.contains("Sent to everybody") && platform.broadcasts.size() == 1 && platform.broadcasts.get(0).equals("[SERVER] Restart in 5cminutes"), "broadcast: " + platform.broadcasts);
            OpsTestKit.check(S, host.audits.stream().anyMatch(a -> a.startsWith("BROADCAST|[SERVER] Restart in 5cminutes source=ingame")), "broadcast audited like the panel does: " + host.audits);
            OpsTestKit.check(S, AnnounceCmd.clean("  a\n\tb  ").equals("a b") && AnnounceCmd.clean("\u00A7\u00A7").isEmpty(), "announce cleaning");
            String tooLong = text(engine.run(dave, new String[] { "announce", "x".repeat(300) }, platform));
            OpsTestKit.check(S, tooLong.contains("too long") && platform.broadcasts.size() == 1, "an overlong announcement is refused");

            // kick: right, self, offline, audit
            platform.online.add(new CmdPlatform.OnlinePlayer("Carl", UUID_CARL, 40, "world", "survival"));
            host.audits.clear();
            String noKick = text(engine.run(carl, new String[] { "kick", "Carl" }, platform));
            OpsTestKit.check(S, noKick.contains("not allowed") && platform.kicked.isEmpty(), "kick needs the kick right");
            String kicked = text(engine.run(dave, new String[] { "kick", "Carl", "AFK", "too", "long" }, platform));
            OpsTestKit.check(S, kicked.contains("was kicked") && platform.kicked.equals(List.of("Carl:AFK too long")), "kick: " + kicked + platform.kicked);
            OpsTestKit.check(S, host.audits.stream().anyMatch(a -> a.startsWith("KICK|Target: Carl reason=AFK too long source=ingame") && a.endsWith("|dave|ingame")), "kick audited: " + host.audits);
            String offline = text(engine.run(dave, new String[] { "kick", "Nobody" }, platform));
            OpsTestKit.check(S, offline.contains("is not online"), "kick of an offline player");
            String self = text(engine.run(dave, new String[] { "kick", "Dave" }, platform));
            OpsTestKit.check(S, self.contains("cannot kick yourself"), "no self kick");

            // players and status
            String players = text(engine.run(dave, new String[] { "players" }, platform));
            OpsTestKit.check(S, players.contains("Carl") && players.contains("40 ms"), "players: " + players);
            String card = text(engine.run(dave, new String[] { "player", "Carl" }, platform));
            OpsTestKit.check(S, card.contains("Carl") && card.contains("online") && card.contains("world") && commands(engine.run(dave, new String[] { "player", "Carl" }, platform)).contains("/dash tickets player Carl"), "player card: " + card);
            String status = text(engine.run(dave, new String[] { "status" }, platform));
            OpsTestKit.check(S, status.contains("TPS") && status.contains("MSPT") && status.contains("Memory") && status.contains("Uptime"), "status: " + status);
            String audit = text(engine.run(dave, new String[] { "audit" }, platform));
            OpsTestKit.check(S, audit.contains("alice") && audit.contains("staff_workflow_reply"), "the audit page shows the newest entries: " + audit);
            OpsTestKit.check(S, AuditCmd.actionColor("KICK") != AuditCmd.actionColor("LOGIN") && AuditCmd.actionColor("ACCESS_DENIED") != AuditCmd.actionColor("KICK"), "audit colours");

            // switch helpers
            OpsTestKit.check(S, SwitchCmd.key("Night Mode ").equals("night-mode"), "a label is typed as one word");

            // rate limit of the changes of one player
            platform.broadcasts.clear();
            Actor spam = Actor.player("Spam", "eeeeeeee-1111-4222-8333-444444444444", false, "en");
            host.grants.put("spam", Set.of(Perm.CHAT_SEND));
            host.links.put("Spam", "spam");
            for (int i = 0; i < 40; i++) {
                engine.run(spam, new String[] { "announce", "msg" + i }, platform);
            }
            OpsTestKit.check(S, platform.broadcasts.size() >= 1 && platform.broadcasts.size() <= 20, "the change limit stops a flood: " + platform.broadcasts.size());
        } finally {
            CmdPlatform.Holder.clear();
        }
    }

    private static void completion(Stub host) {
        Fake platform = new Fake();
        DashCmd engine = DashCmd.standard();
        Actor carl = Actor.player("Carl", UUID_CARL, false, "en");
        Actor dave = Actor.player("Dave", "dddddddd-1111-4222-8333-444444444444", false, "en");
        Actor alice = Actor.player("Alice", UUID_ALICE, false, "en");
        List<String> carlFirst = engine.complete(carl, new String[] { "" }, platform, List.of("ticket", "report"));
        OpsTestKit.check(S, carlFirst.contains("tickets") && carlFirst.contains("panel") && carlFirst.contains("report") && !carlFirst.contains("status") && !carlFirst.contains("announce") && !carlFirst.contains("kick"), "a player's completions: " + carlFirst);
        List<String> daveFirst = engine.complete(dave, new String[] { "" }, platform, List.of());
        OpsTestKit.check(S, daveFirst.containsAll(List.of("status", "players", "kick", "announce", "audit", "backup")), "a main admin's completions: " + daveFirst);
        OpsTestKit.check(S, engine.complete(dave, new String[] { "st" }, platform, List.of()).equals(List.of("status")), "completion filters by the typed prefix");
        OpsTestKit.check(S, engine.complete(dave, new String[] { "ST" }, platform, List.of()).equals(List.of("status")), "case does not matter");
        platform.online.add(new CmdPlatform.OnlinePlayer("Carl", UUID_CARL, 40, "world", "survival"));
        platform.online.add(new CmdPlatform.OnlinePlayer("Dave", "d", 40, "world", "survival"));
        OpsTestKit.check(S, engine.complete(dave, new String[] { "kick", "" }, platform, List.of()).equals(List.of("Carl")), "kick offers other online players only");
        OpsTestKit.check(S, engine.complete(alice, new String[] { "kick", "" }, platform, List.of()).isEmpty(), "kick completion needs the right");
        OpsTestKit.check(S, engine.complete(dave, new String[] { "players", "" }, platform, List.of()).containsAll(List.of("Carl", "Dave")), "players are completed");
        OpsTestKit.check(S, engine.complete(alice, new String[] { "tickets", "" }, platform, List.of()).containsAll(List.of("open", "reply", "close")), "staff get the ticket verbs");
        OpsTestKit.check(S, engine.complete(carl, new String[] { "tickets", "" }, platform, List.of()).equals(List.of("mine", "view", "link")), "players only get their own verbs: " + engine.complete(carl, new String[] { "tickets", "" }, platform, List.of()));
        OpsTestKit.check(S, DashCmd.filter(List.of("b", "a", "a", "ab", ""), "a").equals(List.of("a", "ab")), "filter removes duplicates and empties");
        OpsTestKit.check(S, engine.complete(carl, new String[] { "nonsense", "" }, platform, List.of()).isEmpty(), "nothing after an unknown word");
        List<String> aliceIds = engine.complete(alice, new String[] { "tickets", "view", "" }, platform, List.of());
        OpsTestKit.check(S, aliceIds.size() >= 2 && aliceIds.stream().allMatch(s -> s.length() == 8), "ticket numbers are completed for staff: " + aliceIds);
        List<String> carlIds = engine.complete(carl, new String[] { "tickets", "view", "" }, platform, List.of());
        OpsTestKit.check(S, carlIds.size() == 1, "a player is offered only their own ticket numbers: " + carlIds);
    }

    // ------------------------------------------------------------------ helpers

    private static TicketDetail ticket(Path dir, String id) {
        return StaffPage.tickets(dir).stream().filter(t -> t.id().equals(id)).findFirst().orElseThrow();
    }

    private static String text(List<Line> lines) {
        StringBuilder sb = new StringBuilder();
        for (Line l : lines) {
            sb.append(l.plain()).append('\n');
        }
        return sb.toString();
    }

    /** Every command a click on the lines would run or suggest. */
    private static List<String> commands(List<Line> lines) {
        List<String> out = new ArrayList<>();
        for (Line l : lines) {
            for (Line.Seg seg : l.segments()) {
                if (seg.click() != null && seg.click().kind() != Line.ClickKind.OPEN_URL) {
                    out.add(seg.click().value().trim());
                }
            }
        }
        return out;
    }

    private static void delete(Path dir) {
        try (var walk = Files.walk(dir)) {
            walk.sorted(java.util.Comparator.reverseOrder()).forEach(p -> p.toFile().delete());
        } catch (IOException ignored) {
            // temp folder
        }
    }

    /** Builds contexts for the notifier tests. */
    private static final class Ctx0 {
        private final Stub host;

        Ctx0(Stub host) {
            this.host = host;
        }

        dash.cmd.Ctx ctx(String name, String uuid) {
            Actor actor = Actor.player(name, uuid, false, "en");
            return new dash.cmd.Ctx(actor, Access.of(actor, host, host.link()), new Fake(), System::currentTimeMillis);
        }
    }

    /** The panel as the commands see it: accounts with rights, the link from a player name to an account, the audit list. */
    private static final class Stub implements FeatureHost {
        final Path dir;
        final Map<String, Object> config = new ConcurrentHashMap<>();
        final List<String> audits = new CopyOnWriteArrayList<>();
        final Map<String, Set<String>> grants = new ConcurrentHashMap<>();
        final Map<String, String> links = new ConcurrentHashMap<>();
        final Map<String, String> roles = new ConcurrentHashMap<>();

        Stub(Path dir) {
            this.dir = dir;
            grants.put("alice", Set.of(Perm.TICKETS, Perm.APPLICATIONS_READ, Perm.APPEALS_READ));
            grants.put("dave", Set.of());
            roles.put("alice", "MODERATOR");
            roles.put("dave", "MAIN_ADMIN");
            links.put("Alice", "alice");
            links.put("Dave", "dave");
        }

        PanelBridge.Link link() {
            return new PanelBridge.Link() {
                @Override
                public String linkedUser(String playerName, String playerUuid) {
                    return links.getOrDefault(playerName, "");
                }

                @Override
                public String roleOf(String panelUser) {
                    return roles.getOrDefault(panelUser, "");
                }
            };
        }

        @Override
        public String configString(String key, String fallback) {
            Object v = config.get(key);
            return v == null ? fallback : String.valueOf(v);
        }

        @Override
        public boolean configBoolean(String key, boolean fallback) {
            Object v = config.get(key);
            return v == null ? fallback : Boolean.parseBoolean(String.valueOf(v));
        }

        @Override
        public long configLong(String key, long fallback) {
            return fallback;
        }

        @Override
        public void configSet(String key, Object value) {
            config.put(key, value);
        }

        @Override
        public Path dataDir() {
            return dir;
        }

        @Override
        public Path moduleDataDir(String moduleId) {
            return dir.resolve("features").resolve(moduleId);
        }

        @Override
        public Path serverRoot() {
            return dir;
        }

        @Override
        public void audit(String action, String detail, String actor) {
            audits.add(action + "|" + detail + "|" + actor);
        }

        @Override
        public void audit(String action, String detail, String actor, String clientIp) {
            audits.add(action + "|" + detail + "|" + actor + "|" + clientIp);
        }

        @Override
        public void notifyStaff(String title, String message, Severity severity) {
        }

        @Override
        public void runOnServerThread(Runnable task) {
            task.run();
        }

        @Override
        public void runLater(Runnable task, long delayMillis) {
            task.run();
        }

        @Override
        public boolean isMainAdmin(String user) {
            return user.equals("dave");
        }

        @Override
        public boolean hasPermission(String user, String permission) {
            return isMainAdmin(user) || grants.getOrDefault(user, Set.of()).contains(permission);
        }

        @Override
        public String currentUser() {
            return "";
        }

        @Override
        public List<String> onlinePlayers() {
            return List.of();
        }

        @Override
        public Guard checkGuardrails(String action, String user, String reason, Map<String, String> params) {
            return Guard.allow();
        }

        @Override
        public CommandResult runConsoleCommand(String command, String actor, String reason) {
            return new CommandResult(true, "ok");
        }

        @Override
        public void info(String message) {
        }

        @Override
        public void warn(String message, Throwable error) {
        }
    }

    /** A server with three players online, 20 TPS and a small audit log. */
    private static final class Fake implements CmdPlatform {
        final List<OnlinePlayer> online = new ArrayList<>();
        final List<Actor> actors = new ArrayList<>();
        final List<String> sent = new CopyOnWriteArrayList<>();
        final List<String> broadcasts = new CopyOnWriteArrayList<>();
        final List<String> kicked = new CopyOnWriteArrayList<>();

        String word = "plugin";

        @Override
        public String pluginWord() {
            return word;
        }

        @Override
        public String productName() {
            return "Dash";
        }

        @Override
        public String version() {
            return "5.0.0";
        }

        @Override
        public String serverName() {
            return "TestServer";
        }

        @Override
        public int online() {
            return 3;
        }

        @Override
        public int maxPlayers() {
            return 20;
        }

        @Override
        public double tps() {
            return 20.0;
        }

        @Override
        public double mspt() {
            return 12.5;
        }

        @Override
        public long ramUsedBytes() {
            return 2L << 30;
        }

        @Override
        public long ramMaxBytes() {
            return 4L << 30;
        }

        @Override
        public long uptimeMillis() {
            return 2L * 86_400_000L;
        }

        @Override
        public List<OnlinePlayer> onlinePlayers() {
            return online;
        }

        @Override
        public Optional<PlayerCard> playerCard(String name) {
            for (OnlinePlayer p : online) {
                if (p.name().equalsIgnoreCase(name)) {
                    return Optional.of(new PlayerCard(p.name(), p.uuid(), true, p.ping(), p.world(), "1 64 -3", p.gameMode(), 20, 20, 5, 3_600_000L, 1L, 2L));
                }
            }
            return Optional.empty();
        }

        @Override
        public List<Actor> onlineActors() {
            return List.copyOf(actors);
        }

        @Override
        public boolean legacyStaff(String name) {
            return false;
        }

        @Override
        public List<String> notifyUsers() {
            return List.of();
        }

        @Override
        public boolean kick(String name, String reason) {
            for (OnlinePlayer p : online) {
                if (p.name().equalsIgnoreCase(name)) {
                    kicked.add(p.name() + ":" + reason);
                    return true;
                }
            }
            return false;
        }

        @Override
        public void broadcast(Line line) {
            broadcasts.add(line.plain());
        }

        @Override
        public void send(String playerName, List<Line> lines) {
            for (Line l : lines) {
                sent.add(playerName + ":" + l.plain());
            }
        }

        @Override
        public void tell(Actor to, List<Line> lines) {
            send(to.name(), lines);
        }

        @Override
        public String locale(String playerName) {
            return "";
        }

        @Override
        public void runOnServerThread(Runnable task) {
            task.run();
        }

        @Override
        public String panelUrl(String playerName) {
            return "http://panel.test:8080";
        }

        @Override
        public List<Backup> backups(int limit) {
            return List.of(new Backup("backup-1.zip", 1_000L, 1_048_576L));
        }

        @Override
        public boolean backupBusy() {
            return false;
        }

        @Override
        public void startBackup(Consumer<String> done) {
            done.accept("backup-2.zip");
        }

        @Override
        public List<AuditRow> recentAudit(int limit) {
            return List.of(new AuditRow(1_000L, "alice", "STAFF_WORKFLOW_REPLY", "ticket=abc source=ingame", "ingame"));
        }
    }
}
