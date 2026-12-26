package dash.community;

import dash.web.M3;
import dash.web.PublicKit;
import dash.web.StaffPage;
import dash.web.PublicKit.Option;
import dash.web.PublicKit.Role;
import dash.web.PublicKit.State;
import dash.web.PublicKit.Step;
import dash.web.PublicKit.Tone;

import java.util.List;

/**
 * The look of the public support pages: the ticket form, the "ticket received" screen and the status page behind the private
 * link. Tonal role "secondary" (friendly): the form page is a split composition - a large illustrated panel with a headset
 * motif, tips and the typical answer time on the left, a chat-composer style form on the right. Markup comes from
 * {@link PublicKit}, the look from {@code web/pub/support.css}. Platform free.
 */
final class SupportPage {
    /** The topics of the form; the value is the stored ticket category. */
    static final List<Option> TOPICS = List.of(
            new Option("bug", "bug_report", "Bug", ""),
            new Option("question", "help", "Question", ""),
            new Option("store", "payments", "Store or payment", ""),
            new Option("other", "more_horiz", "Other", ""));

    private SupportPage() {
    }

    /** What to write in the message box for each topic (shown as placeholder by support.js, here the first one). */
    static final String[] PLACEHOLDERS = {
            "What did you do, and what happened instead?", "What would you like to know?",
            "Which purchase is it about? Add the date and what went wrong.", "Tell us what is on your mind."};

    // ------------------------------------------------------------------ the form

    static String form(String title, String lead, String answerTime, String action, String formToken, String error,
            String name, String contact, String subject, String body, String category) {
        StringBuilder b = new StringBuilder();
        b.append("<div class=\"pk-sup-grid\">");

        // left: the illustrated panel
        b.append("<aside class=\"pk-sup-panel pk-rise\" style=\"--i:0\"><div class=\"pk-hero-art\" aria-hidden=\"true\">")
                .append(M3.shapeSvg(2, 360, "var(--pk-art-1)", "right:-120px;top:-140px")).append(M3.shapeSvg(1, 240, "var(--pk-art-2)", "left:-90px;bottom:-120px"))
                .append("</div>")
                .append("<div class=\"pk-sup-stage\" aria-hidden=\"true\">").append(PublicKit.badge("headset_mic", new int[] {1, 0, 3}, 148))
                .append("<span class=\"pk-bubble is-a\">Hi! Need a hand?</span>")
                .append("<span class=\"pk-bubble is-b\"><span class=\"material-symbols-rounded\">favorite</span>We read every message</span></div>")
                .append("<div class=\"pk-sup-copy\"><div class=\"pk-eyebrow\">").append(PublicKit.chip("support_agent", "Support", Tone.GLASS)).append("</div>")
                .append("<h1>").append(M3.esc(title)).append("</h1><p>").append(M3.esc(lead)).append("</p>");
        if (!answerTime.isEmpty()) {
            b.append("<div class=\"pk-eyebrow\">").append(PublicKit.chipValue("schedule", "Usually answered in", answerTime, Tone.GLASS)).append("</div>");
        }
        b.append("</div><ul class=\"pk-sup-tips\">")
                .append(tip("edit_note", "Say what happened, and when."))
                .append(tip("badge", "Add your Minecraft name so we can find you."))
                .append(tip("key_off", "Never share your password. We will never ask for it."))
                .append("</ul></aside>");

        // right: the form
        b.append("<form class=\"pk-sup-form pk-rise\" style=\"--i:1\" method=\"post\" action=\"").append(M3.esc(action)).append("\" data-pk-form autocomplete=\"off\">")
                .append("<input type=\"hidden\" name=\"").append(PublicUi.TOKEN).append("\" value=\"").append(M3.esc(formToken)).append("\">")
                .append(PublicKit.honeypot(PublicUi.HONEYPOT));
        b.append("<div class=\"pk-sup-head\"><h2>How can we help?</h2><p>Pick a topic and write your message.</p></div>");
        if (error != null && !error.isEmpty()) {
            b.append(PublicKit.notice(Tone.ERROR, error));
        }
        b.append(PublicKit.choices("category", "Topic", TOPICS, category, true));
        b.append("<div class=\"pk-composer\"><textarea id=\"sup-body\" name=\"body\" required minlength=\"8\" maxlength=\"4000\" rows=\"5\" aria-label=\"Your message\" data-pk-count=\"4000\" data-pk-count-for=\"#sup-body-n\" placeholder=\"")
                .append(M3.esc(PLACEHOLDERS[3])).append("\">").append(M3.esc(body)).append("</textarea>")
                .append("<div class=\"pk-composer-bar\"><span class=\"pk-count\" id=\"sup-body-n\">0 / 4000</span>")
                .append("<button type=\"submit\" class=\"pk-btn is-compact\"><span class=\"material-symbols-rounded\" aria-hidden=\"true\">send</span><span class=\"pk-btn-label\" data-busy=\"Sending…\">Send ticket</span></button></div></div>");
        b.append("<details class=\"pk-more\"").append(name.isEmpty() && contact.isEmpty() && subject.isEmpty() ? "" : " open").append("><summary><span class=\"material-symbols-rounded\" aria-hidden=\"true\">person_add</span>")
                .append("<span>Add your name or contact (optional)</span><span class=\"material-symbols-rounded pk-more-arrow\" aria-hidden=\"true\">expand_more</span></summary><div class=\"pk-more-body\">")
                .append(PublicKit.input("name", "Minecraft name", name, 16, false, "Your in-game name", "autocapitalize=\"off\"", ""))
                .append(PublicKit.input("contact", "Discord or other contact", contact, 60, false, "How staff can reach you", "", ""))
                .append(PublicKit.input("title", "Subject", subject, 120, false, "A few words about it", "", ""))
                .append("</div></details>");
        b.append("<p class=\"pk-sup-note\"><span class=\"material-symbols-rounded\" aria-hidden=\"true\">lock</span>Only staff can read your ticket. You get a private link to see the answer.</p>");
        b.append("</form></div>");
        return PublicKit.page("Support ticket", Role.SECONDARY, "support", b.toString());
    }

    private static String tip(String icon, String text) {
        return "<li><span class=\"pk-tip-icon\"><span class=\"material-symbols-rounded\" aria-hidden=\"true\">" + M3.esc(icon) + "</span></span><span>" + M3.esc(text) + "</span></li>";
    }

    // ------------------------------------------------------------------ after sending

    static String received(String link, String answerTime, boolean noLink) {
        String chips = answerTime.isEmpty() ? "" : PublicKit.chipValue("schedule", "Usually answered in", answerTime, Tone.GLASS);
        StringBuilder body = new StringBuilder("<div class=\"pk-done\">");
        if (!noLink) {
            body.append("<div class=\"pk-card pk-linkbox\"><h2><span class=\"material-symbols-rounded\" aria-hidden=\"true\">bookmark</span>Your private link</h2>")
                    .append("<p>Bookmark this link to see the status and the answers. Nobody else needs it, and it is shown only now.</p>")
                    .append("<div class=\"pk-linkrow\"><input id=\"sup-link\" data-pk-abs readonly value=\"").append(M3.esc(link)).append("\" aria-label=\"Your private link\" onfocus=\"this.select()\">")
                    .append("<button type=\"button\" class=\"pk-icon-btn\" data-pk-copy-from=\"#sup-link\" aria-label=\"Copy the link\"><span class=\"material-symbols-rounded\" aria-hidden=\"true\">content_copy</span></button>")
                    .append("<a class=\"pk-btn is-tonal is-compact\" data-pk-abs href=\"").append(M3.esc(link)).append("\"><span class=\"material-symbols-rounded\" aria-hidden=\"true\">open_in_new</span>Open</a></div></div>");
        }
        body.append("<div class=\"pk-card\" style=\"text-align:left\"><h2><span class=\"material-symbols-rounded\" aria-hidden=\"true\">route</span>What happens next</h2>")
                .append(PublicKit.timeline(List.of(
                        new Step("inbox", "Received", "Your message is in the staff inbox.", State.DONE),
                        new Step("manage_search", "Staff read it", "A team member looks at your ticket.", State.NOW),
                        new Step("mark_chat_read", "You get an answer", "The answer appears on your private link.", State.NEXT)), true))
                .append("</div></div>");
        return PublicKit.page("Support ticket", Role.SECONDARY, "support",
                PublicKit.success("Ticket received", "Thank you. Staff will read your message and answer on your private link.", chips, body.toString()));
    }

    // ------------------------------------------------------------------ status behind the private link

    /** What the status page needs besides the conversation: the form of the answer box and what happened to the last answer. */
    record Reply(boolean canAnswer, String action, String statusToken, String formToken, String error, boolean sent, String closedText) {
    }

    /** {@code status}: open, reviewing, waiting_player, resolved or dismissed. */
    static String status(String status, List<StaffPage.PublicMessage> messages, String ticketTitle, String report, Reply reply) {
        String title;
        String lead;
        String icon;
        List<Step> steps;
        switch (status) {
            case "reviewing" -> {
                title = "Being looked at";
                lead = "A staff member is working on your ticket.";
                icon = "manage_search";
                steps = steps(State.DONE, State.NOW, State.NEXT, State.NEXT);
            }
            case "waiting_player" -> {
                title = "Staff answered";
                lead = "Staff wrote to you. Answer below if they asked for more information.";
                icon = "mark_chat_unread";
                steps = steps(State.DONE, State.DONE, State.NOW, State.NEXT);
            }
            case "resolved" -> {
                title = "Resolved";
                lead = "The team marked this ticket as resolved.";
                icon = "task_alt";
                steps = steps(State.DONE, State.DONE, State.DONE, State.DONE);
            }
            case "dismissed" -> {
                title = "Closed";
                lead = "The team closed this ticket without further action.";
                icon = "block";
                steps = steps(State.DONE, State.DONE, State.DONE, State.DONE);
            }
            default -> {
                title = "Waiting for review";
                lead = "Staff have not looked at your ticket yet. Check this page again later.";
                icon = "hourglass_top";
                steps = steps(State.DONE, State.NOW, State.NEXT, State.NEXT);
            }
        }
        StringBuilder b = new StringBuilder();
        b.append(PublicKit.hero(icon, new int[] {1, 0, 3}, PublicKit.chip("confirmation_number", "Your ticket", Tone.GLASS),
                title, lead, ""));
        b.append("<div class=\"pk-grid\"><div class=\"pk-form\">");
        b.append("<section class=\"pk-card pk-rise\" style=\"--i:1\"><h2><span class=\"material-symbols-rounded\" aria-hidden=\"true\">forum</span>Conversation</h2>");
        b.append("<div class=\"pk-chat\">");
        String first = report == null || report.isBlank() ? ticketTitle : report;
        if (first != null && !first.isBlank()) {
            b.append("<div class=\"pk-msg is-you\"><span class=\"pk-msg-who\">You</span>").append(PublicUi.multiline(first)).append("</div>");
        }
        if (messages.isEmpty()) {
            b.append("<div class=\"pk-chat-empty\"><span class=\"material-symbols-rounded\" aria-hidden=\"true\">chat_bubble</span>No answer yet. Staff will reply here.</div>");
        }
        for (StaffPage.PublicMessage m : messages) {
            b.append("<div class=\"pk-msg ").append(m.staff() ? "is-staff" : "is-you").append("\"><span class=\"pk-msg-who\">").append(m.staff() ? "Staff" : "You")
                    .append("</span>").append(PublicUi.multiline(m.text())).append("</div>");
        }
        b.append("</div>");
        if (reply != null) {
            b.append(replyBox(reply));
        }
        b.append("</section></div>");
        b.append("<aside class=\"pk-aside\">").append(PublicKit.card("route", "Progress", PublicKit.timeline(steps, false))).append("</aside></div>");
        return PublicKit.page("Ticket status", Role.SECONDARY, "support", b.toString());
    }

    private static String replyBox(Reply r) {
        StringBuilder b = new StringBuilder();
        if (r.sent()) {
            b.append(PublicKit.notice(Tone.OK, "Your message was sent. Staff will see it."));
        }
        if (r.error() != null && !r.error().isEmpty()) {
            b.append(PublicKit.notice(Tone.ERROR, r.error()));
        }
        if (!r.canAnswer()) {
            return b.append("<p class=\"pk-sup-note\"><span class=\"material-symbols-rounded\" aria-hidden=\"true\">lock</span>")
                    .append(M3.esc(r.closedText())).append("</p>").toString();
        }
        b.append("<form class=\"pk-composer-form\" method=\"post\" action=\"").append(M3.esc(r.action())).append("\" data-pk-form autocomplete=\"off\">")
                .append("<input type=\"hidden\" name=\"").append(PublicUi.TOKEN).append("\" value=\"").append(M3.esc(r.formToken())).append("\">")
                .append("<input type=\"hidden\" name=\"status_token\" value=\"").append(M3.esc(r.statusToken())).append("\">")
                .append(PublicKit.honeypot(PublicUi.HONEYPOT))
                .append("<div class=\"pk-composer\"><textarea id=\"sup-answer\" name=\"body\" required minlength=\"2\" maxlength=\"").append(StaffPage.MAX_PLAYER_REPLY)
                .append("\" rows=\"3\" aria-label=\"Your message\" data-pk-count=\"").append(StaffPage.MAX_PLAYER_REPLY).append("\" data-pk-count-for=\"#sup-answer-n\" placeholder=\"Write to the team\"></textarea>")
                .append("<div class=\"pk-composer-bar\"><span class=\"pk-count\" id=\"sup-answer-n\">0 / ").append(StaffPage.MAX_PLAYER_REPLY).append("</span>")
                .append("<button type=\"submit\" class=\"pk-btn is-compact\"><span class=\"material-symbols-rounded\" aria-hidden=\"true\">send</span><span class=\"pk-btn-label\" data-busy=\"Sending…\">Send message</span></button></div></div></form>");
        return b.toString();
    }

    private static List<Step> steps(State received, State review, State answer, State done) {
        return List.of(new Step("inbox", "Received", "Your message reached the team.", received),
                new Step("manage_search", "Staff read it", "", review),
                new Step("mark_chat_read", "Answer", "", answer),
                new Step("task_alt", "Done", "", done));
    }

    static String notFound() {
        String inner = PublicKit.hero("link_off", new int[] {3, 1, 4}, "", "Link not found",
                "This status link is not valid. The ticket may have been deleted.", "");
        return PublicKit.page("Ticket status", Role.SECONDARY, "support", inner);
    }
}
