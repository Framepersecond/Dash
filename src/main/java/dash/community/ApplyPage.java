package dash.community;

import dash.community.RuleCards.Card;
import dash.community.WhitelistApplyModule.Settings;
import dash.web.M3;
import dash.web.PublicKit;
import dash.web.PublicKit.Role;
import dash.web.PublicKit.State;
import dash.web.PublicKit.Step;
import dash.web.PublicKit.Tone;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/**
 * The look of the whitelist application: "the gate". Tonal role primary. A wide hero band with a pixel-block archway, a three step
 * wizard (You, Rules, Send) with progress, the rules as expandable cards with a "read them all" progress and an accept switch,
 * and a summary before sending. Without script the same markup is one long form that posts the same fields (the wizard parts
 * are marked {@code pk-js-only}, see kit.css). Markup comes from {@link PublicKit}, behaviour from {@code web/pub/apply.js}.
 * Every visitor or admin text is escaped by the kit; texts are English and translated in the browser. Platform free.
 */
final class ApplyPage {
    /** The step of the wizard an error belongs to; the page opens there. */
    enum At {
        YOU, RULES, SEND
    }

    private ApplyPage() {
    }

    // ------------------------------------------------------------------ the form

    static String form(Settings set, String action, String token, String error, At at, Map<String, String> v) {
        List<Card> cards = RuleCards.parse(set.rules());
        boolean rules = !cards.isEmpty();
        int sendIndex = rules ? 2 : 1;
        int active = at == At.YOU ? 0 : at == At.RULES && rules ? 1 : sendIndex;
        StringBuilder b = new StringBuilder();

        String intro = set.intro().isEmpty() ? "Tell us who you are. Staff will review your application." : set.intro();
        b.append(PublicKit.hero("how_to_reg", new int[] {0, 3, 1},
                PublicKit.chip("lock_open", "Whitelist", Tone.GLASS) + PublicKit.chip("timer", "Takes about two minutes", Tone.GLASS),
                set.title(), intro, gateArt(), "", "pk-gate-hero"));

        b.append("<form class=\"pk-gate-form\" method=\"post\" action=\"").append(M3.esc(action)).append("\" data-pk-form data-pk-gate autocomplete=\"off\"")
                .append(rules ? " data-pk-rules=\"" + (set.rulesRequired() ? "required" : "optional") + "\"" : "").append(">");
        b.append("<input type=\"hidden\" name=\"").append(PublicUi.TOKEN).append("\" value=\"").append(M3.esc(token)).append("\">").append(PublicKit.honeypot(PublicUi.HONEYPOT));
        if (error != null && !error.isEmpty()) {
            b.append(PublicKit.notice(Tone.ERROR, error));
        }
        b.append("<div class=\"pk-gatebar pk-js-only pk-rise\" style=\"--i:1\">")
                .append(PublicKit.stepper(rules ? List.of("You", "Rules", "Send") : List.of("You", "Send"), active)).append("</div>");

        // 1: you
        b.append(pane(0, active, youPane(set, action, v, rules)));
        // 2: the rules
        if (rules) {
            b.append(pane(1, active, rulesPane(set, cards, v)));
        }
        // 3: send
        b.append(pane(sendIndex, active, sendPane(rules)));
        return PublicKit.page("Whitelist application", Role.PRIMARY, "apply", b.append("</form>").toString());
    }

    private static String pane(int index, int active, String inner) {
        return "<div class=\"pk-pane pk-gate-pane" + (index == active ? " is-active" : "") + "\" data-pk-pane=\"" + index + "\">" + inner + "</div>";
    }

    private static String youPane(Settings set, String action, Map<String, String> v, boolean rules) {
        StringBuilder b = new StringBuilder();
        b.append(PublicKit.panel("badge", "Your Minecraft name", "Type it exactly as it appears in the game. Your face shows up when we find it.",
                PublicKit.nameCheck("name", "Minecraft name", v.getOrDefault("name", ""), action + "/head", true, "Your exact in-game name", "Names have 3 to 16 letters, digits or underscores.",
                        "No skin found for {0}. That is fine, you can still continue.", 96)));
        boolean discord = !"off".equals(set.discord());
        if (discord || !set.questions().isEmpty()) {
            StringBuilder more = new StringBuilder();
            if (discord) {
                boolean required = "required".equals(set.discord());
                more.append(PublicKit.input("discord", required ? "Discord name" : "Discord name (optional)", v.getOrDefault("discord", ""), 40, required, "for example name or name#1234",
                        "data-sum=\"Discord\" autocapitalize=\"off\"", "How staff can reach you if they have a question."));
            }
            for (int i = 0; i < set.questions().size(); i++) {
                more.append(question(i + 1, set.questions().get(i), v.getOrDefault("q" + (i + 1), "")));
            }
            b.append(PublicKit.panel("chat", set.questions().isEmpty() ? "How to reach you" : "A little about you",
                    set.questions().isEmpty() ? "Staff only contact you if they have a question." : "Staff read your answers. A few honest sentences are plenty.", more.toString()));
        }
        b.append(nav(false, rules ? "Next: the rules" : "Next: review", true));
        return b.toString();
    }

    /** A question of the admin as a real labelled text area (the question is the visible label, not a floating one: it can be long). */
    private static String question(int n, String text, String value) {
        String id = "apply-q" + n;
        return "<div class=\"pk-q\"><label class=\"pk-q-label\" for=\"" + id + "\"><span class=\"pk-q-n\" aria-hidden=\"true\">" + n + "</span><span data-i18n-skip>" + M3.esc(text) + "</span></label>"
                + "<div class=\"pk-field\"><textarea id=\"" + id + "\" name=\"q" + n + "\" required maxlength=\"600\" rows=\"3\" data-pk-autosize data-pk-count=\"600\" data-pk-count-for=\"#" + id + "-n\""
                + " data-sum=\"" + M3.esc(text) + "\" aria-describedby=\"" + id + "-n\">" + M3.esc(value) + "</textarea></div>"
                + "<div class=\"pk-field-hint\"><span></span><span class=\"pk-count\" id=\"" + id + "-n\">0 / 600</span></div></div>";
    }

    private static String rulesPane(Settings set, List<Card> cards, Map<String, String> v) {
        StringBuilder list = new StringBuilder("<div class=\"pk-rules\">");
        for (Card c : cards) {
            StringBuilder body = new StringBuilder();
            for (String note : c.notes()) {
                body.append("<p>").append(M3.esc(note)).append("</p>");
            }
            if (!c.bullets().isEmpty()) {
                body.append("<ul>");
                for (String bullet : c.bullets()) {
                    body.append("<li>").append(M3.esc(bullet)).append("</li>");
                }
                body.append("</ul>");
            }
            list.append(PublicKit.fold(RuleCards.icon(c.title()), c.title(), "", body.length() == 0 ? "<p></p>" : body.toString(), false));
        }
        list.append("</div>");
        String progress = "<div class=\"pk-js-only pk-rules-progress\">" + PublicKit.progress(0, "0 of " + cards.size() + " read", "data-pk-rules-progress data-total=\"" + cards.size() + "\"") + "</div>";
        boolean checked = "1".equals(v.get("rules"));
        String accept = PublicKit.switchRow("rules", "I have read and accept the rules",
                set.rulesRequired() ? "You need to accept them to apply." : "Accepting is optional, but staff like to see it.", checked, set.rulesRequired(), "data-pk-accept");
        return PublicKit.panel("gavel", "The rules", set.rulesRequired() ? "Open every card. The switch unlocks when you have read them all." : "Take a minute to read what we expect from players.",
                progress + list + accept)
                + nav(true, "Next: review", true);
    }

    private static String sendPane(boolean rules) {
        String summary = "<div class=\"pk-summary pk-js-only\" data-pk-summary aria-live=\"polite\"></div>";
        String next = PublicKit.timeline(List.of(
                new Step("inbox", "You send it", "Your application reaches the staff inbox.", State.NOW),
                new Step("manage_search", "Staff look at it", "A team member reads your answers.", State.NEXT),
                new Step("how_to_reg", "You can join", "You get a private link to see the answer.", State.NEXT)), true);
        StringBuilder b = new StringBuilder();
        b.append(PublicKit.panel("task_alt", "Ready to send", "Have a last look. You can go back and change anything.", summary + next));
        b.append("<div class=\"pk-actions pk-gate-send pk-rise\" style=\"--i:3\">");
        b.append("<button type=\"button\" class=\"pk-btn is-text pk-js-only\" data-pk-prev><span class=\"material-symbols-rounded\" aria-hidden=\"true\">arrow_back</span>Back</button>");
        b.append(PublicKit.button("send", "Send application", "Sending\u2026"));
        b.append("<small>Only staff can read it. No account is created.</small></div>");
        return b.toString();
    }

    private static String nav(boolean back, String nextLabel, boolean next) {
        StringBuilder b = new StringBuilder("<div class=\"pk-gate-nav pk-js-only\">");
        if (back) {
            b.append("<button type=\"button\" class=\"pk-btn is-text\" data-pk-prev><span class=\"material-symbols-rounded\" aria-hidden=\"true\">arrow_back</span>Back</button>");
        } else {
            b.append("<span></span>");
        }
        if (next) {
            b.append("<button type=\"button\" class=\"pk-btn\" data-pk-next><span class=\"pk-btn-label\">").append(M3.esc(nextLabel))
                    .append("</span><span class=\"material-symbols-rounded\" aria-hidden=\"true\">arrow_forward</span></button>");
        }
        return b.append("</div>").toString();
    }

    // ------------------------------------------------------------------ hero art

    /** The archway of blocks on the hero band: pillars and a lintel of stone-like blocks, a lit doorway, a few loose blocks floating above. */
    private static String gateArt() {
        return "<div class=\"pk-gate-art\" aria-hidden=\"true\">" + PublicKit.blocks(gateRows(), 22, "pk-gate-blocks") + "</div>";
    }

    /** The block grid of the archway (15 x 11 cells), built from a circle so the numbers stay readable. */
    static String[] gateRows() {
        int width = 15;
        int height = 11;
        double cx = 7;
        double archY = 5;
        String[] rows = new String[height];
        for (int y = 0; y < height; y++) {
            StringBuilder row = new StringBuilder();
            for (int x = 0; x < width; x++) {
                double dx = x - cx;
                double dy = y - archY;
                boolean outer = y > archY ? Math.abs(dx) <= 7 : Math.sqrt(dx * dx + dy * dy) <= 7.2;
                boolean inner = y > archY ? Math.abs(dx) <= 3 : Math.sqrt(dx * dx + dy * dy) <= 3.6;
                char c = ' ';
                if (outer && !inner) {
                    c = (x + y) % 2 == 0 ? '#' : 'o';
                } else if (inner) {
                    c = Math.abs(dx) <= 1 && y >= 4 && y <= 8 ? '*' : '.';
                }
                row.append(c);
            }
            rows[y] = row.toString();
        }
        return rows;
    }

    // ------------------------------------------------------------------ after sending

    /** {@code link} is the private status link, or null (a bot got the page: no link). */
    static String received(String link) {
        StringBuilder body = new StringBuilder("<div class=\"pk-done\">");
        if (link != null) {
            body.append("<div class=\"pk-card pk-linkbox\"><h2><span class=\"material-symbols-rounded\" aria-hidden=\"true\">bookmark</span>Your private link</h2>")
                    .append("<p>Bookmark this link to check the answer later. Nobody else needs it, and it is shown only now.</p>")
                    .append("<div class=\"pk-linkrow\"><input id=\"apply-link\" data-pk-abs readonly value=\"").append(M3.esc(link)).append("\" aria-label=\"Your private link\" onfocus=\"this.select()\">")
                    .append("<button type=\"button\" class=\"pk-icon-btn\" data-pk-copy-from=\"#apply-link\" aria-label=\"Copy the link\"><span class=\"material-symbols-rounded\" aria-hidden=\"true\">content_copy</span></button>")
                    .append("<a class=\"pk-btn is-tonal is-compact\" data-pk-abs href=\"").append(M3.esc(link)).append("\"><span class=\"material-symbols-rounded\" aria-hidden=\"true\">open_in_new</span>Open</a></div></div>");
        }
        body.append("<div class=\"pk-card\" style=\"text-align:left\"><h2><span class=\"material-symbols-rounded\" aria-hidden=\"true\">route</span>What happens next</h2>")
                .append(PublicKit.timeline(List.of(
                        new Step("inbox", "Received", "Your application is in the staff inbox.", State.DONE),
                        new Step("manage_search", "Staff look at it", "A team member reads your answers.", State.NOW),
                        new Step("how_to_reg", "You can join", "If it is approved, you are on the whitelist. Check your private link.", State.NEXT)), true))
                .append("</div></div>");
        return PublicKit.page("Whitelist application", Role.PRIMARY, "apply",
                PublicKit.success("Application received", "Thank you. Staff will look at your application soon.", "", body.toString()));
    }

    // ------------------------------------------------------------------ the private status link

    /** {@code state}: pending, approved or rejected; {@code reason} is what staff wrote for the applicant (rejection only). */
    static String status(String state, String reason) {
        String title;
        String lead;
        String icon;
        Role role;
        List<Step> steps;
        switch (state) {
            case "approved" -> {
                title = "Approved";
                lead = "You are on the whitelist. Join the server and have fun.";
                icon = "check_circle";
                role = Role.OK;
                steps = steps(State.DONE, State.DONE, State.DONE);
            }
            case "rejected" -> {
                title = "Not approved";
                lead = "Your application was not approved.";
                icon = "cancel";
                role = Role.ERROR;
                steps = steps(State.DONE, State.DONE, State.DONE);
            }
            default -> {
                title = "Waiting for review";
                lead = "Staff have not decided yet. Check this page again later.";
                icon = "hourglass_top";
                role = Role.PRIMARY;
                steps = steps(State.DONE, State.NOW, State.NEXT);
            }
        }
        StringBuilder b = new StringBuilder();
        b.append(PublicKit.hero(icon, new int[] {0, 3, 1}, PublicKit.chip("how_to_reg", "Whitelist application", Tone.GLASS), title, lead, ""));
        b.append("<div class=\"pk-grid pk-single\">");
        if (reason != null && !reason.isEmpty()) {
            b.append("<div class=\"pk-card pk-rise\" style=\"--i:1\"><h2><span class=\"material-symbols-rounded\" aria-hidden=\"true\">chat</span>Reason from staff</h2>")
                    .append("<div class=\"pk-reason\">").append(M3.esc(reason)).append("</div></div>");
        }
        b.append(PublicKit.card("route", "Progress", PublicKit.timeline(steps, false))).append("</div>");
        return PublicKit.page("Application status", role, "apply", b.toString());
    }

    private static List<Step> steps(State received, State review, State decision) {
        return List.of(new Step("inbox", "Received", "Your application reached the team.", received),
                new Step("manage_search", "Staff look at it", "", review),
                new Step("how_to_reg", "Decision", "", decision));
    }

    static String notFound() {
        String inner = PublicKit.hero("link_off", new int[] {3, 1, 4}, PublicKit.chip("how_to_reg", "Whitelist application", Tone.GLASS), "Link not found",
                "This status link is not valid. It may have been deleted after the retention period.", "");
        return PublicKit.page("Application status", Role.PRIMARY, "apply", inner);
    }

    /** The texts the script shows (the summary and its labels), so the translation list stays complete. */
    static List<String> scriptTexts() {
        return new ArrayList<>(List.of("Minecraft name", "Discord", "Rules accepted", "Rules not accepted yet", "{0} of {1} read", "All read", "Open every card to unlock this switch.",
                "Please type a valid Minecraft name first.", "Please fill in the highlighted fields.", "Please read and accept the rules first."));
    }
}
