package dash.community;

import dash.community.AppealsModule.Settings;
import dash.web.M3;
import dash.web.PublicKit;
import dash.web.PublicKit.Role;
import dash.web.PublicKit.State;
import dash.web.PublicKit.Step;
import dash.web.PublicKit.Tone;

import java.util.List;
import java.util.Map;

/**
 * The look of the ban appeal: calm and warm. Tonal role tertiary: one soft gradient surface instead of a flat card, a human
 * introduction and a vertical "what happens next" timeline on the left, a friendly cooldown banner, and a sheet with the form on
 * the right (name with a face, two questions with prompts and examples, evidence). The words are respectful on purpose.
 * The form never says whether a name is banned or in a cooldown; only the private status link tells the applicant about their own
 * appeal. Markup comes from {@link PublicKit}, the look from {@code web/pub/appeal.css}, the prompt buttons from
 * {@code appeal.js}. Platform free.
 */
final class AppealPage {
    private AppealPage() {
    }

    // ------------------------------------------------------------------ the form

    static String form(Settings set, String action, String token, String error, Map<String, String> v) {
        StringBuilder b = new StringBuilder("<div class=\"pk-appeal-shell pk-rise\" style=\"--i:0\"><div class=\"pk-hero-art\" aria-hidden=\"true\">")
                .append(M3.shapeSvg(2, 420, "var(--pk-art-1)", "right:-140px;top:-170px")).append(M3.shapeSvg(1, 260, "var(--pk-art-2)", "left:-100px;bottom:-130px"))
                .append("</div>");

        // left: who we are, what happens next, the cooldown
        String lead = set.intro().isEmpty() ? "Explain what happened. Be honest and polite." : set.intro();
        b.append("<aside class=\"pk-appeal-side\">")
                .append("<div class=\"pk-appeal-intro\">").append(PublicKit.badge("handshake", new int[] {3, 0, 2}, 88))
                .append("<div class=\"pk-eyebrow\">").append(PublicKit.chip("gavel", "Appeals", Tone.GLASS)).append("</div>")
                .append("<h1>").append(M3.esc(set.title())).append("</h1><p>").append(M3.esc(lead)).append("</p></div>")
                .append("<div class=\"pk-appeal-next\"><h2><span class=\"material-symbols-rounded\" aria-hidden=\"true\">route</span>What happens next</h2>")
                .append(PublicKit.timeline(List.of(
                        new Step("edit_note", "You send your appeal", "Tell us your side in your own words.", State.NOW),
                        new Step("manage_search", "Staff read it", "A team member goes through it with care.", State.NEXT),
                        new Step("mark_email_read", "You get an answer", "It appears on your private link. No account needed.", State.NEXT)), false))
                .append("</div>");
        if (set.cooldownDays() > 0) {
            b.append(PublicKit.banner(Tone.TERTIARY, "hourglass_top", "One appeal at a time",
                    "", "<p>" + PublicKit.fmt(set.cooldownDays() == 1 ? "If an appeal is rejected, you can send a new one after {0} day."
                            : "If an appeal is rejected, you can send a new one after {0} days.", set.cooldownDays()) + "</p>"));
        }
        b.append("<div class=\"pk-appeal-tips\">").append(PublicKit.help("lightbulb", "What helps", List.of(
                "Be honest. A short, clear story is better than a long one.",
                "Say what you understood about the rule.",
                "Rude words will not help your appeal."))).append("</div>");
        b.append("</aside>");

        // right: the sheet with the form
        b.append("<form class=\"pk-appeal-sheet\" method=\"post\" action=\"").append(M3.esc(action)).append("\" data-pk-form autocomplete=\"off\">")
                .append("<input type=\"hidden\" name=\"").append(PublicUi.TOKEN).append("\" value=\"").append(M3.esc(token)).append("\">").append(PublicKit.honeypot(PublicUi.HONEYPOT));
        b.append("<div class=\"pk-appeal-head\"><h2>Your appeal</h2><p>Take your time. There is no rush, and every appeal gets read.</p></div>");
        if (error != null && !error.isEmpty()) {
            b.append(PublicKit.notice(Tone.ERROR, error));
        }
        b.append(PublicKit.banner(Tone.SECONDARY, "info", "Before you start",
                "If this name is banned you can submit an appeal here. Staff read every appeal. Please send only one.", ""));

        b.append("<div class=\"pk-appeal-part\"><h3><span class=\"pk-part-n\" aria-hidden=\"true\">1</span>Who is asking?</h3>")
                .append(PublicKit.nameCheck("name", "Minecraft name", v.getOrDefault("name", ""), action + "/head", true, "The exact name that was banned",
                        "Type the name exactly as it appears in the game.", "No skin found for {0}. That is fine, you can still send your appeal.", 84))
                .append("</div>");

        b.append("<div class=\"pk-appeal-part\"><h3><span class=\"pk-part-n\" aria-hidden=\"true\">2</span>What happened?</h3>")
                .append(PublicKit.textarea("appeal-why-banned", "why_banned", "Why do you think you were banned?", v.getOrDefault("why_banned", ""), 10, 1500, true,
                        "For example: I was building near spawn when staff told me I broke a rule. I think I was banned because\u2026",
                        "A few honest sentences are enough."))
                .append(prompts("#appeal-why-banned", List.of("I was online when\u2026", "I think the rule was\u2026", "Looking back, I should have\u2026")))
                .append("</div>");

        b.append("<div class=\"pk-appeal-part\"><h3><span class=\"pk-part-n\" aria-hidden=\"true\">3</span>What would be different?</h3>")
                .append(PublicKit.textarea("appeal-why-unban", "why_unban", "Why should the ban be lifted?", v.getOrDefault("why_unban", ""), 10, 1500, true,
                        "For example: I understand the rule now and I will follow it. I would love to play with my friends again.",
                        "Tell us what you learned and what you will do differently."))
                .append(prompts("#appeal-why-unban", List.of("What I learned:", "What I will do differently:", "I would like to play again because\u2026")))
                .append("</div>");

        b.append("<div class=\"pk-appeal-part\"><h3><span class=\"pk-part-n\" aria-hidden=\"true\">4</span>Anything else?</h3>")
                .append(PublicKit.textarea("appeal-evidence", "evidence", "Evidence (optional): links or a description", v.getOrDefault("evidence", ""), 0, 1500, false,
                        "A link to a screenshot or video, or a few words about it", "Optional. It helps when your side can be seen."))
                .append("</div>");

        b.append("<div class=\"pk-actions pk-appeal-actions\">").append(PublicKit.button("send", "Send appeal", "Sending\u2026"))
                .append("<small>Staff only ever see what you write here. We never share it.</small></div></form></div>");
        return PublicKit.page("Ban appeal", Role.TERTIARY, "appeal", b.toString());
    }

    /** Small buttons that put a sentence starter into the text area (with script; without it the placeholder carries the example). */
    private static String prompts(String target, List<String> texts) {
        StringBuilder b = new StringBuilder("<div class=\"pk-prompts pk-js-only\" role=\"group\" aria-label=\"Ways to start\"><span class=\"pk-prompts-cap\">Need a start?</span>");
        for (String text : texts) {
            b.append("<button type=\"button\" class=\"pk-prompt\" data-pk-insert=\"").append(M3.esc(text)).append("\" data-pk-insert-into=\"").append(M3.esc(target)).append("\">")
                    .append("<span class=\"material-symbols-rounded\" aria-hidden=\"true\">add</span><span>").append(M3.esc(text)).append("</span></button>");
        }
        return b.append("</div>").toString();
    }

    // ------------------------------------------------------------------ after sending

    /** {@code link} is the private status link, or null (a bot got the page: no link). */
    static String received(String link) {
        StringBuilder body = new StringBuilder("<div class=\"pk-done\">");
        if (link != null) {
            body.append("<div class=\"pk-card pk-linkbox\"><h2><span class=\"material-symbols-rounded\" aria-hidden=\"true\">bookmark</span>Your private link</h2>")
                    .append("<p>Bookmark this link to see the answer later. It is shown only now.</p>")
                    .append("<div class=\"pk-linkrow\"><input id=\"appeal-link\" data-pk-abs readonly value=\"").append(M3.esc(link)).append("\" aria-label=\"Your private link\" onfocus=\"this.select()\">")
                    .append("<button type=\"button\" class=\"pk-icon-btn\" data-pk-copy-from=\"#appeal-link\" aria-label=\"Copy the link\"><span class=\"material-symbols-rounded\" aria-hidden=\"true\">content_copy</span></button>")
                    .append("<a class=\"pk-btn is-tonal is-compact\" data-pk-abs href=\"").append(M3.esc(link)).append("\"><span class=\"material-symbols-rounded\" aria-hidden=\"true\">open_in_new</span>Open</a></div></div>");
        }
        body.append("<div class=\"pk-card\" style=\"text-align:left\"><h2><span class=\"material-symbols-rounded\" aria-hidden=\"true\">route</span>What happens next</h2>")
                .append(PublicKit.timeline(List.of(
                        new Step("edit_note", "Submitted", "Thank you for telling us your side.", State.DONE),
                        new Step("manage_search", "Staff read it", "If the name is banned, a team member reads your appeal with care.", State.NOW),
                        new Step("mark_email_read", "You get an answer", "It appears on your private link.", State.NEXT)), true))
                .append("</div></div>");
        return PublicKit.page("Ban appeal", Role.TERTIARY, "appeal",
                PublicKit.success("Appeal received", "Your appeal was received. If the name is banned, staff will read it.", "", body.toString()));
    }

    // ------------------------------------------------------------------ the private status link

    /**
     * {@code state}: open, unbanned, rejected or cooldown. {@code reason} is what staff wrote (rejection). {@code waitUntil} is the end
     * of the pause before the next appeal (0 = none or over); {@code now} the current time; {@code formPath} where a new appeal goes.
     */
    static String status(String state, String reason, long waitUntil, long now, String formPath) {
        String title;
        String lead;
        String icon;
        Role role = Role.TERTIARY;
        List<Step> steps = null;
        switch (state) {
            case "unbanned" -> {
                title = "Ban lifted";
                lead = "Your appeal was accepted. You can join the server again.";
                icon = "celebration";
                role = Role.OK;
                steps = timeline(State.DONE, State.DONE, State.DONE);
            }
            case "rejected" -> {
                title = "Appeal rejected";
                lead = "Your appeal was rejected.";
                icon = "mail";
                steps = timeline(State.DONE, State.DONE, State.DONE);
            }
            case "cooldown" -> {
                title = "Please wait";
                lead = "Appeals for this name are paused after a recent rejection.";
                icon = "hourglass_top";
            }
            default -> {
                title = "Appeal received";
                lead = "If the name is banned, staff will read your appeal and answer here. Check this page again later.";
                icon = "hourglass_top";
                steps = timeline(State.DONE, State.NOW, State.NEXT);
            }
        }
        StringBuilder b = new StringBuilder();
        b.append(PublicKit.hero(icon, new int[] {3, 0, 2}, PublicKit.chip("gavel", "Appeals", Tone.GLASS), title, lead, ""));
        b.append("<div class=\"pk-grid pk-single pk-appeal-status\">");
        if (reason != null && !reason.isEmpty()) {
            b.append("<div class=\"pk-card pk-rise\" style=\"--i:1\"><h2><span class=\"material-symbols-rounded\" aria-hidden=\"true\">chat</span>Reason from staff</h2>")
                    .append("<div class=\"pk-reason\">").append(M3.esc(reason)).append("</div></div>");
        }
        if ("rejected".equals(state) || "cooldown".equals(state)) {
            if (waitUntil > now) {
                b.append(PublicKit.banner(Tone.TERTIARY, "hourglass_top", "You can try again later",
                        "", "<p>" + PublicKit.until(waitUntil, now, "A new appeal is possible in {0}.") + "</p><p class=\"pk-banner-sub\"><span>Possible from</span> <time>"
                        + M3.esc(PublicKit.stampUtc(waitUntil)) + "</time></p>"));
            } else {
                b.append(PublicKit.banner(Tone.OK, "event_available", "You can send a new appeal now", "", "<p><a href=\"" + M3.esc(formPath) + "\">Open the appeal form</a></p>"));
            }
        }
        if (steps != null) {
            b.append(PublicKit.card("route", "Progress", PublicKit.timeline(steps, false)));
        }
        b.append("</div>");
        return PublicKit.page("Appeal status", role, "appeal", b.toString());
    }

    private static List<Step> timeline(State submitted, State review, State decision) {
        return List.of(new Step("edit_note", "Submitted", "Your appeal reached the team.", submitted),
                new Step("manage_search", "Staff read it", "", review),
                new Step("mark_email_read", "Decision", "", decision));
    }

    static String notFound() {
        String inner = PublicKit.hero("link_off", new int[] {3, 1, 4}, PublicKit.chip("gavel", "Appeals", Tone.GLASS), "Link not found",
                "This status link is not valid. It may have been deleted after the retention period.", "");
        return PublicKit.page("Appeal status", Role.TERTIARY, "appeal", inner);
    }
}
