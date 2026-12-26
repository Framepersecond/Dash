package dash.web;

import dash.web.PublicKit.Option;
import dash.web.PublicKit.Role;
import dash.web.PublicKit.State;
import dash.web.PublicKit.Step;
import dash.web.PublicKit.Tone;
import dash.web.PublicReportLinks.Identity;
import dash.web.PublicReportLinks.Link;
import dash.web.PublicReportLinks.Outcome;

import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;

/**
 * The public player report page: the page a player reaches through the one-time link of {@code /dash report}.
 * Tonal role "error" (serious, not scary). The reporter is the identity of the link ({@link Identity}): an in-game link shows the
 * name as a locked chip next to the player's face, an operator's link makes it editable, a link made by staff in the panel keeps
 * an optional free-text name. Platform free; the markup comes from {@link PublicKit}, the look from {@code web/pub/report.css}.
 */
final class ReportPage {
    private static final List<Option> CATEGORIES = List.of(
            new Option("cheating", "bolt", "Cheating", "Hacks, x-ray, unfair advantages"),
            new Option("griefing", "construction", "Griefing", "Breaking or stealing builds"),
            new Option("chat", "forum", "Harassment or chat", "Insults, spam, threats"),
            new Option("other", "more_horiz", "Something else", "Anything staff should know"));

    private ReportPage() {
    }

    static String render(Link link, String token, Outcome outcome, String action, Map<String, String> form) {
        if (outcome != null && outcome.submitted()) {
            return success(outcome);
        }
        if (link == null) {
            return token == null || token.isBlank() ? explainer() : unavailable();
        }
        return formPage(link, token, outcome == null ? "" : outcome.message(), action, form);
    }

    // ------------------------------------------------------------------ the form

    private static String formPage(Link link, String token, String message, String action, Map<String, String> form) {
        String headBase = action + "/head?token=" + URLEncoder.encode(token == null ? "" : token, StandardCharsets.UTF_8);
        Identity identity = link.identity();
        StringBuilder b = new StringBuilder();

        // hero: who is reporting, as the focal point
        String side = "";
        if (identity != Identity.PANEL) {
            boolean locked = link.nameLocked();
            String chips = (locked ? "" : PublicKit.chip("admin_panel_settings", "Operator", Tone.TERTIARY))
                    + PublicKit.chip("verified_user", "Verified from your in-game link", Tone.OK);
            String typed = form.getOrDefault("reporter", "");
            String name = locked || typed.isBlank() ? link.createdBy() : typed;
            side = PublicKit.identity("Reporting as", name, locked, "reporter", headBase + "&who=reporter", chips,
                    locked ? "This name comes from your link and cannot be changed." : "As an operator you can change this name.");
        }
        b.append(PublicKit.hero("flag", new int[] {0, 3, 1},
                PublicKit.chip("lock", "One-time link", Tone.GLASS) + PublicKit.countdown(link.expiresAt(), Tone.GLASS),
                "Report a player", "Tell the team what happened. Only staff can read your report.", side));

        b.append("<div class=\"pk-grid\">");
        b.append("<form class=\"pk-form\" method=\"post\" action=\"").append(M3.esc(action)).append("\" data-pk-form data-head-base=\"").append(M3.esc(headBase))
                .append("\" autocomplete=\"off\" style=\"position:relative\"><input type=\"hidden\" name=\"token\" value=\"").append(M3.esc(token)).append("\">");
        if (!message.isBlank()) {
            b.append(PublicKit.notice(Tone.ERROR, message));
        }

        int step = 1;
        if (identity == Identity.PANEL) {
            b.append(PublicKit.section(step++, "Who are you?", "Optional. Staff see exactly what you type here.",
                    "<div class=\"pk-target\">" + PublicKit.head(56, "", "id=\"pk-reporter-head\"")
                            + PublicKit.input("reporter", "Your Minecraft name (optional)", form.getOrDefault("reporter", ""), 16, false, "Your name in the game",
                            "data-head-for=\"pk-reporter-head\" autocapitalize=\"off\"", "") + "</div>"));
        }

        // 1/2 who
        String targetBody;
        if (!link.target().isBlank()) {
            targetBody = PublicKit.identity("Reported player", link.target(), true, "", headBase + "&name=" + URLEncoder.encode(link.target(), StandardCharsets.UTF_8), "", "");
        } else {
            targetBody = "<div class=\"pk-target\">" + PublicKit.head(56, "", "id=\"pk-target-head\"")
                    + PublicKit.input("target_player", "Player name (optional)", form.getOrDefault("target_player", ""), 16, false, "For example Steve",
                    "id=\"pk-target\" data-head-for=\"pk-target-head\" data-status-for=\"pk-target-status\" autocapitalize=\"off\"", "") + "</div>"
                    + "<div class=\"pk-field-hint\" style=\"margin-top:-8px\"><span id=\"pk-target-status\" aria-live=\"polite\" data-idle=\"Type the name exactly as it appears in the game.\">Type the name exactly as it appears in the game.</span></div>";
        }
        b.append(PublicKit.section(step++, "Who are you reporting?", "Leave it empty if the problem is not about one player.", targetBody));

        // what kind
        String selected = form.containsKey("category") ? form.get("category") : link.category();
        b.append(PublicKit.section(step++, "What kind of problem is it?", "Pick the closest one.",
                PublicKit.tiles("category", "Kind of problem", CATEGORIES, selected, true)));

        // the details
        String evidenceHelp = PublicKit.help("lightbulb", "What helps staff the most",
                List.of("When it happened (date and time)", "Where: the world and the coordinates", "Who else was there", "A screenshot or video, as a link below"));
        String details = PublicKit.textarea("pk-body", "body", "What happened?", form.getOrDefault("body", ""), PublicReportLinks.MIN_DETAILS, PublicReportLinks.MAX_DETAILS, true,
                "Describe what you saw: what happened, where and when.", "At least " + PublicReportLinks.MIN_DETAILS + " characters. Never write passwords or private data.")
                + evidenceHelp
                + PublicKit.input("evidence", "Link to a screenshot or video (optional)", form.getOrDefault("evidence", ""), 300, false, "https://", "inputmode=\"url\"", "")
                + "<details class=\"pk-more\"" + (form.getOrDefault("contact", "").isBlank() && form.getOrDefault("title", "").isBlank() ? "" : " open") + "><summary><span class=\"material-symbols-rounded\" aria-hidden=\"true\">tune</span>"
                + "<span>Add a title or a way to reach you (optional)</span><span class=\"material-symbols-rounded pk-more-arrow\" aria-hidden=\"true\">expand_more</span></summary>"
                + "<div class=\"pk-more-body\">"
                + PublicKit.input("title", "Short title", form.getOrDefault("title", ""), 160, false, "For example: flying and speeding near spawn", "", "")
                + PublicKit.input("contact", "Discord or email", form.getOrDefault("contact", ""), 160, false, "Only if you want an answer", "", "") + "</div></details>";
        b.append(PublicKit.section(step, "Tell us what happened", "A few clear sentences are enough.", details));

        b.append("<div class=\"pk-actions pk-rise\" style=\"--i:6\">").append(PublicKit.button("send", "Send report", "Sending…"))
                .append("<small>Sending closes this one-time link. Your report goes to the private staff inbox.</small></div>");
        b.append(PublicKit.honeypot("website"));
        b.append("</form>");

        // the side: what happens next
        b.append("<aside class=\"pk-aside\">")
                .append(PublicKit.card("route", "What happens next", PublicKit.timeline(List.of(
                        new Step("send", "You send the report", "This link closes after you send it.", State.NOW),
                        new Step("manage_search", "Staff read it", "A moderator reads it in the private staff inbox.", State.NEXT),
                        new Step("gavel", "Staff act", "If the evidence is clear, staff take action. You may not get a personal answer.", State.NEXT)), false)))
                .append(PublicKit.card("visibility_off", "Your report stays private",
                        "<p>Only the team can read it. No account is created and nothing you send is shown to other players.</p>"))
                .append("</aside></div>");
        return PublicKit.page("Report a player", Role.ERROR, "report", b.toString());
    }

    // ------------------------------------------------------------------ after sending

    private static String success(Outcome outcome) {
        String who = outcome.reporter() == null || outcome.reporter().isBlank() ? "" : PublicKit.chipValue("person", "Filed as", outcome.reporter(), Tone.GLASS);
        String ticket = outcome.ticketNumber().isEmpty() ? "" : PublicKit.ticket("Report number", outcome.ticketNumber());
        String steps = PublicKit.timeline(List.of(
                new Step("inbox", "Received", "Your report is in the private staff inbox.", State.DONE),
                new Step("manage_search", "Staff review", "A moderator reads it and checks the evidence.", State.NOW),
                new Step("gavel", "Staff act", "If the evidence is clear, staff take action.", State.NEXT)), true);
        String answers = outcome.statusLink() == null || outcome.statusLink().isBlank() ? "" : "<div class=\"pk-card pk-linkbox\" style=\"width:100%;text-align:left\"><h2><span class=\"material-symbols-rounded\" aria-hidden=\"true\">forum</span>Your private link</h2>"
                + "<p>Staff answer on this page, and you can write back there. Save the link: it is shown only now.</p>"
                + "<div class=\"pk-linkrow\"><input id=\"rep-link\" data-pk-abs readonly value=\"" + M3.esc(outcome.statusLink()) + "\" aria-label=\"Your private link\" onfocus=\"this.select()\">"
                + "<button type=\"button\" class=\"pk-icon-btn\" data-pk-copy-from=\"#rep-link\" aria-label=\"Copy the link\"><span class=\"material-symbols-rounded\" aria-hidden=\"true\">content_copy</span></button>"
                + "<a class=\"pk-btn is-tonal is-compact\" data-pk-abs href=\"" + M3.esc(outcome.statusLink()) + "\"><span class=\"material-symbols-rounded\" aria-hidden=\"true\">open_in_new</span>Open</a></div></div>";
        String body = "<div style=\"display:flex;flex-direction:column;align-items:center;gap:18px;width:100%;max-width:760px\">" + ticket + answers
                + "<div class=\"pk-card pk-next\" style=\"width:100%;text-align:left\"><h2><span class=\"material-symbols-rounded\" aria-hidden=\"true\">route</span>What happens next</h2>" + steps + "</div>"
                + "<p style=\"font-size:14px\">" + (answers.isEmpty() ? "This one-time link is closed now. You can close this page." : "The report link you used is closed now. The private link above is yours.") + "</p></div>";
        return PublicKit.page("Report received", Role.ERROR, "report",
                PublicKit.success("Report received", "Thank you. Staff will look at it as soon as they can.", who, body));
    }

    // ------------------------------------------------------------------ link no longer valid

    /** Someone opened the report address without a link (for example from the website's front page): explain how a report starts. */
    private static String explainer() {
        String how = PublicKit.timeline(List.of(
                new Step("sports_esports", "Open the game", "Join the server you want to report something on.", State.NOW),
                new Step("terminal", "Type the command", "Write /dash report in the chat.", State.NEXT),
                new Step("link", "Click the new link", "Every link works once and expires after a short time.", State.NEXT)), false);
        String inner = PublicKit.hero("flag", new int[] {3, 1, 4}, PublicKit.chip("lock", "One-time link", Tone.GLASS),
                "Report a player", "Reports start in the game, so staff know who is writing. You get a personal link there.", "")
                + "<div class=\"pk-grid pk-single\"><div class=\"pk-card pk-rise\" style=\"--i:1\"><h2><span class=\"material-symbols-rounded\" aria-hidden=\"true\">help</span>How to report</h2>" + how + "</div></div>";
        return PublicKit.page("Report a player", Role.SECONDARY, "report", inner);
    }

    private static String unavailable() {
        String how = PublicKit.timeline(List.of(
                new Step("sports_esports", "Open the game", "Join the server you want to report something on.", State.NOW),
                new Step("terminal", "Type the command", "Write /dash report in the chat.", State.NEXT),
                new Step("link", "Click the new link", "Every link works once and expires after a short time.", State.NEXT)), false);
        String inner = PublicKit.hero("link_off", new int[] {3, 1, 4}, PublicKit.chip("lock", "One-time link", Tone.GLASS),
                "This link does not work anymore", "A report link can be used once and expires after a short time. You can get a new one in the game.", "")
                + "<div class=\"pk-grid pk-single\"><div class=\"pk-card pk-rise\" style=\"--i:1\"><h2><span class=\"material-symbols-rounded\" aria-hidden=\"true\">help</span>How to get a new link</h2>" + how + "</div></div>";
        return PublicKit.page("Report link", Role.ERROR, "report", inner);
    }
}
