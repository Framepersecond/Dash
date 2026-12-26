package dash.web;

import dash.community.AdmKit;

import java.util.ArrayList;
import java.util.List;

/** Checks of the pure parts of the Tickets page: conversation parsing, queue order, names and the escaping of the text. */
public final class StaffViewTest {
    private StaffViewTest() {
    }

    private static void ok(boolean condition, String message) {
        if (!condition) {
            throw new AssertionError("StaffView: " + message);
        }
    }

    private static StaffPage.Item item(String id, String status, String priority, long created, String body) {
        return new StaffPage.Item(id, "ticket", status, priority, "Public: Alex", "Title " + id, body, "Notch", created);
    }

    public static void run() {
        StaffPage.Item first = item("a", "open", "normal", 1_000_000L,
                "Category: griefing\n\nSomeone broke my build.\n\n--- Staff reply \u00b7 Mod \u00b7 2026-12-01T10:15:30Z ---\nWe look into it.\n\n--- Staff reply \u00b7 Mod2 \u00b7 2026-12-02T08:00:00Z ---\nFixed, see https://example.com/x.");
        StaffView.Thread thread = StaffView.thread(first);
        ok("griefing".equals(thread.category()), "category line is split off");
        ok(thread.messages().size() == 3, "one report and two replies: " + thread.messages().size());
        ok(!thread.messages().get(0).staff() && thread.messages().get(1).staff() && "Mod".equals(thread.messages().get(1).who()), "replies are staff messages with their author");
        ok("We look into it.".equals(thread.messages().get(1).text()) && thread.messages().get(0).text().equals("Someone broke my build."), "texts are trimmed");
        ok(StaffView.thread(item("b", "open", "normal", 1L, "plain text")).messages().size() == 1, "a plain ticket is one message");

        List<StaffPage.Item> list = new ArrayList<>(List.of(item("done", "resolved", "normal", 10, "x"), item("old", "open", "normal", 100, "x"), item("wait", "waiting_player", "normal", 50, "x"),
                item("urgent", "open", "urgent", 900, "x"), item("new", "reviewing", "normal", 500, "x"), item("done2", "dismissed", "normal", 20, "x")));
        list.sort(StaffView.queueOrder());
        ok(list.stream().map(StaffPage.Item::id).toList().equals(List.of("urgent", "old", "new", "wait", "done2", "done")), "queue order: " + list.stream().map(StaffPage.Item::id).toList());

        ok("Alex".equals(StaffView.person("Public: Alex")) && "Alex".equals(StaffView.person("Ingame: Alex")) && "Alex".equals(StaffView.person("Alex")), "names are read from the author");
        ok(StaffView.person("Public: ban appeals").isEmpty() && StaffView.person("").isEmpty() && StaffView.person(null).isEmpty(), "no person for system authors");
        ok("Waiting for player".equals(StaffView.statusLabel("waiting_player")) && "Open".equals(StaffView.statusLabel("open")), "status labels");
        ok("a b".equals(StaffView.query("q=a+b&view=x", "q")) && StaffView.query("q=a", "x").isEmpty() && StaffView.query(null, "q").isEmpty(), "query parsing");
        ok(StaffView.integer("x", 3) == 3 && StaffView.integer("7", 3) == 7, "integer fallback");

        String linked = AdmKit.linkify("<b>x</b> see https://example.com/a?b=1.");
        ok(linked.contains("&lt;b&gt;") && !linked.contains("<b>") && linked.contains("href=\"https://example.com/a?b=1\"") && linked.contains("noopener"), "linkify escapes and links: " + linked);
        // regression: the delete form used to sit inside the reply form, so sending a reply deleted the ticket
        String reply = StaffView.replyForm(first, "Alex");
        int depth = 0;
        for (String part : reply.split("(?=<form)|(?=</form>)")) {
            if (part.startsWith("<form")) depth++;
            if (part.startsWith("</form>")) depth--;
            ok(depth <= 1, "forms are not nested");
        }
        String own = reply.substring(0, reply.indexOf("</form>"));
        ok(own.contains("staff_ticket_reply") && !own.contains("staff_ticket_delete"), "a reply never carries the delete action");
        ok(own.contains("form=\"del-a\"") && reply.contains("id=\"del-a\""), "the delete button submits its own form");
        System.out.println("StaffViewTest: all checks passed");
    }
}
