package dash.web;

import dash.mfa.PasskeyScript;

/** Second step of the login: authenticator or recovery code, or a passkey. */
public final class TwoFactorLoginPage {
    private TwoFactorLoginPage() {
    }

    /**
     * @param error null, {@code wrong}, {@code locked} or {@code expired}
     */
    public static String render(String ticket, String error, boolean hasTotp, boolean hasPasskey) {
        String notice = "";
        if ("wrong".equals(error)) {
            notice = AuthUi.notice("pin", "That code was not accepted. Check the code and try again.", true);
        } else if ("locked".equals(error)) {
            notice = AuthUi.notice("lock_clock", "Too many attempts. Try again in a few minutes.", true);
        } else if ("passkey".equals(error)) {
            notice = AuthUi.notice("passkey", "The passkey was not accepted.", true);
        }
        StringBuilder form = new StringBuilder();
        if (hasTotp) {
            form.append("<form action=\"/action\" method=\"post\" id=\"tf-form\" data-m3-full style=\"display:flex;flex-direction:column;gap:20px;margin:0;position:relative\">")
                    .append("<input type=\"hidden\" name=\"action\" value=\"login_2fa\">")
                    .append(M3.hidden("ticket", ticket))
                    .append(AuthUi.field("Authenticator code or recovery code",
                            "<input type=\"text\" name=\"code\" required autocomplete=\"one-time-code\" autofocus spellcheck=\"false\" "
                                    + "autocapitalize=\"off\" inputmode=\"text\" maxlength=\"24\" aria-invalid=\"" + (error != null && !"passkey".equals(error)) + "\">"))
                    .append("<button type=\"submit\" style=\"height:64px;border-radius:32px;border:0;background:var(--p);color:var(--op);font-size:18px;font-weight:600;display:flex;align-items:center;justify-content:center;gap:12px;cursor:pointer\">"
                            + "<span>Verify</span><span class=\"material-symbols-rounded\">arrow_forward</span></button></form>");
        }
        if (hasPasskey) {
            form.append("<button type=\"button\" id=\"tf-passkey\" hidden style=\"height:56px;border-radius:28px;border:1px solid var(--ol);background:transparent;color:var(--p);"
                    + "font-size:15px;font-weight:600;display:flex;align-items:center;justify-content:center;gap:8px;cursor:pointer\">"
                    + "<span class=\"material-symbols-rounded\" style=\"font-size:20px\">passkey</span>Use a passkey</button>");
        }
        String content = AuthUi.cardStart("verified_user", "Two-step verification",
                hasTotp ? "Enter the 6-digit code from your authenticator app." : "Confirm it is you with your passkey.")
                + notice + "<div style=\"display:flex;flex-direction:column;gap:16px\">" + form + "</div>"
                + "<a href=\"/login\" data-m3-full class=\"m3b\" style=\"height:48px;border-radius:24px;display:flex;align-items:center;justify-content:center;gap:8px;color:var(--onv);font-size:14px;font-weight:600\">"
                + "<span class=\"material-symbols-rounded\" style=\"font-size:20px\">arrow_back</span>Back to sign in</a>"
                + AuthUi.cardEnd()
                + (hasPasskey ? PasskeyScript.SCRIPT
                        + "<script>(function(){var b=document.getElementById('tf-passkey');if(!b||!window.DashPasskey||!DashPasskey.supported)return;b.hidden=false;"
                        + "b.addEventListener('click',function(){b.disabled=true;DashPasskey.ticket(" + jsString(ticket) + ").then(function(r){"
                        + "if(!r||!r.ok){b.disabled=false;var n=document.createElement('div');n.setAttribute('role','alert');"
                        + "n.style.cssText='padding:14px 16px;border-radius:20px;background:var(--ec);color:var(--oec);font-weight:500';"
                        + "n.textContent='The passkey was not accepted.';b.parentNode.insertBefore(n,b);}});});})();</script>" : "");
        return HtmlTemplate.authPage("Two-step verification", content);
    }

    private static String jsString(String value) {
        StringBuilder sb = new StringBuilder("'");
        for (int i = 0; i < value.length(); i++) {
            char c = value.charAt(i);
            sb.append(Character.isLetterOrDigit(c) || c == '-' || c == '_' ? String.valueOf(c) : String.format("\\u%04x", (int) c));
        }
        return sb.append("'").toString();
    }
}
