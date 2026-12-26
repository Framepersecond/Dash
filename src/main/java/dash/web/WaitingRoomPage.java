package dash.web;

import dash.adm.SecAssets;

/** Shown to a verified SSO user until an administrator approves the account (design login card). */
public class WaitingRoomPage {

    public static String render(String pendingUser) {
        String who = pendingUser == null || pendingUser.isBlank() ? "" : " for " + pendingUser.trim();
        String content = "<style>" + SecAssets.text("sec-wait.css") + "</style>"
                + AuthUi.cardStart("hourglass_top", "Approval pending", "Identity verified" + who + ". An administrator has to approve your access before you can sign in.")
                + "<div style=\"position:relative;display:flex;flex-direction:column;gap:16px\">"
                + "<ol class=\"sxw-steps\">"
                + "<li class=\"done\"><span class=\"nd\"><span class=\"material-symbols-rounded\" aria-hidden=\"true\">check</span></span><div><b>Identity verified</b><small>Your sign-in through NeoDash worked.</small></div></li>"
                + "<li class=\"now\"><span class=\"nd\"><span class=\"material-symbols-rounded\" aria-hidden=\"true\">hourglass_top</span></span><div><b>Waiting for MAIN_ADMIN approval\u2026</b><small>An administrator sees your request in the panel under Users.</small></div></li>"
                + "<li class=\"wait\"><span class=\"nd\"><span class=\"material-symbols-rounded\" aria-hidden=\"true\">login</span></span><div><b>Sign in</b><small>Once you are approved, sign in again from the login page.</small></div></li>"
                + "</ol>"
                + "<a href=\"/login\" data-m3-full class=\"m3b\" style=\"height:56px;border-radius:28px;border:1px solid var(--ol);background:transparent;color:var(--p);font-size:15px;font-weight:600;display:flex;align-items:center;justify-content:center;gap:8px\" style-hover=\"background:var(--scl)\"><span class=\"material-symbols-rounded\" style=\"font-size:20px\">arrow_back</span>Back to login</a>"
                + "</div>"
                + AuthUi.cardEnd();
        return HtmlTemplate.authPage("Waiting Room", content);
    }
}
