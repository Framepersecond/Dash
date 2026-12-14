package dash.web;

/** Shown to a verified SSO user until an administrator approves the account (design login card). */
public class WaitingRoomPage {

    public static String render(String pendingUser) {
        String who = pendingUser == null || pendingUser.isBlank() ? "" : " for " + pendingUser.trim();
        String content = AuthUi.cardStart("hourglass_top", "Approval pending", "Identity verified" + who + ". An administrator has to approve your access before you can sign in.")
                + "<div style=\"position:relative;display:flex;flex-direction:column;gap:16px\">"
                + "<div style=\"display:flex;align-items:center;gap:12px;padding:14px 16px;border-radius:20px;background:var(--warnc);color:var(--onwarnc)\"><m3-loader size=\"24\" color=\"currentColor\"></m3-loader><span style=\"font-weight:500\">Waiting for MAIN_ADMIN approval…</span></div>"
                + "<a href=\"/login\" data-m3-full class=\"m3b\" style=\"height:56px;border-radius:28px;border:1px solid var(--ol);background:transparent;color:var(--p);font-size:15px;font-weight:600;display:flex;align-items:center;justify-content:center;gap:8px\" style-hover=\"background:var(--scl)\"><span class=\"material-symbols-rounded\" style=\"font-size:20px\">arrow_back</span>Back to login</a>"
                + "</div>"
                + AuthUi.cardEnd();
        return HtmlTemplate.authPage("Waiting Room", content);
    }
}
