package dash.web;

/** First-run setup and invite registration, styled like the design's login card. */
public class SetupPage {

    /** Setup page for somebody who came from NeoDash before the owner claimed this panel in the game. */
    public static String renderUnclaimed(String neoDashUrl) {
        String url = neoDashUrl == null ? "" : neoDashUrl.trim();
        boolean safe = url.regionMatches(true, 0, "http://", 0, 7) || url.regionMatches(true, 0, "https://", 0, 8);
        String back = !safe ? "" : "<a href=\"" + M3.esc(url) + "\" class=\"m3b\" style=\"height:56px;border-radius:28px;background:var(--sch);color:var(--p);font-size:15px;font-weight:600;display:flex;align-items:center;justify-content:center;gap:8px;margin-bottom:20px\">"
                + M3.icon("arrow_back", 20) + "<span>Open this server in NeoDash</span></a>";
        return render(null, true, "This panel has no owner yet. Join the server as an operator and open the setup link from the chat, or run /dash register in the game. NeoDash accounts can sign in after that.", back);
    }

    public static String render(String codePrefill, boolean setupRequired, String message) {
        return render(codePrefill, setupRequired, message, "");
    }

    private static String render(String codePrefill, boolean setupRequired, String message, String extra) {
        String headline = setupRequired ? "Dash Initial Setup" : "Dash Invite Registration";
        String note = setupRequired
                ? "Create the owner account, choose a starting feature profile."
                : "Enter your invite code to create a new dashboard account.";
        String safeCode = codePrefill == null ? "" : codePrefill.replace("\"", "");
        String msgBox = message != null && !message.isBlank() ? AuthUi.notice("info", message, false) : "";

        String content = AuthUi.cardStart("verified_user", headline, note)
                + msgBox
                + extra
                + "<form action=\"/action\" method=\"post\" id=\"dash-setup-form\" data-m3-full style=\"display:flex;flex-direction:column;gap:20px;margin:0;position:relative\">"
                + "<input type=\"hidden\" name=\"action\" value=\"register_code\">"
                + AuthUi.field("Registration code", "<input type=\"text\" name=\"code\" required value=\"" + M3.esc(safeCode) + "\" autocomplete=\"one-time-code\" spellcheck=\"false\">")
                .replace("font-size:16px;outline:none", "font-size:16px;outline:none;text-align:center;text-transform:uppercase;letter-spacing:.25em;font-family:'JetBrains Mono',monospace")
                + AuthUi.field("Username", "<input type=\"text\" name=\"username\" required minlength=\"3\" maxlength=\"32\" pattern=\"[A-Za-z0-9_-]+\" title=\"3-32 letters, numbers, underscores or hyphens\" autocomplete=\"username\" spellcheck=\"false\">")
                + "<div style=\"display:flex;flex-direction:column;gap:6px\">"
                + AuthUi.field("Password", "<input type=\"password\" name=\"password\" required minlength=\"12\" maxlength=\"256\" autocomplete=\"new-password\" aria-describedby=\"password-help\">")
                + "<span id=\"password-help\" style=\"font-size:12px;line-height:16px;color:var(--onv);padding:0 4px\">Use at least 12 characters. Invalid account details never consume the registration code.</span></div>"
                + AuthUi.field("Confirm password", "<input type=\"password\" name=\"password_confirm\" required minlength=\"12\" maxlength=\"256\" autocomplete=\"new-password\">")
                + (setupRequired ? setupProfiles() : "")
                + (!setupRequired
                        ? "<div style=\"display:flex;flex-direction:column;gap:6px\">"
                                + AuthUi.field("Owner 2FA code (30s)", "<input type=\"text\" name=\"owner_2fa_code\" required maxlength=\"6\" inputmode=\"numeric\" autocomplete=\"one-time-code\">")
                                .replace("font-size:16px;outline:none", "font-size:16px;outline:none;text-align:center;letter-spacing:.2em;font-family:'JetBrains Mono',monospace")
                                + "<span style=\"font-size:12px;color:var(--onv);padding:0 4px\">Ask the MAIN_ADMIN for the current 30-second code.</span></div>"
                        : "")
                + "<div style=\"display:flex;flex-direction:column;gap:12px;margin-top:8px\">"
                + "<button type=\"submit\" style=\"height:64px;border-radius:32px;border:0;background:var(--p);color:var(--op);font-size:18px;font-weight:600;display:flex;align-items:center;justify-content:center;gap:12px;cursor:pointer\" style-active=\"border-radius:16px\"><span>Complete setup</span><span class=\"material-symbols-rounded\">arrow_forward</span></button>"
                + "<a href=\"/\" data-m3-full class=\"m3b\" style=\"height:56px;border-radius:28px;border:1px solid var(--ol);background:transparent;color:var(--p);font-size:15px;font-weight:600;display:flex;align-items:center;justify-content:center;gap:8px\" style-hover=\"background:var(--scl)\" style-active=\"border-radius:14px\"><span class=\"material-symbols-rounded\" style=\"font-size:20px\">arrow_back</span>Back to login</a>"
                + "</div></form>"
                + AuthUi.cardEnd()
                + "<script>(function(){var f=document.getElementById('dash-setup-form');if(!f)return;f.addEventListener('submit',function(e){var a=f.elements.password,b=f.elements.password_confirm;if(a&&b&&a.value!==b.value){e.preventDefault();b.setCustomValidity('Passwords do not match.');b.reportValidity();}else if(b)b.setCustomValidity('');});})();</script>";
        return HtmlTemplate.authPage("Setup", content);
    }

    private static String setupProfiles() {
        return profileOptions("normal");
    }

    /** The three page selections; {@code current} is preselected (first setup and "Set up the pages again" in the settings). */
    public static String profileOptions(String current) {
        return "<fieldset style=\"border:0;margin:0;padding:0;display:flex;flex-direction:column;gap:8px\"><legend style=\"padding:0 4px 8px;font-size:12px;font-weight:600;letter-spacing:.6px;color:var(--onv);text-transform:uppercase\">Feature profile</legend>"
                + profile("minimal", "Light", "Dashboard, console, players, files, plugins, updates and essential settings.", "minimal".equals(current))
                + profile("normal", "Normal", "Light pages plus tickets, notifications, graphs, users, audit and plugin settings.", "normal".equals(current))
                + profile("full", "Full functionality", "Normal pages plus every advanced administration workspace.", "full".equals(current))
                + "</fieldset>";
    }

    private static String profile(String value, String title, String description, boolean selected) {
        return "<label style=\"display:flex;align-items:flex-start;gap:12px;border-radius:20px;background:var(--scl);padding:14px 16px;cursor:pointer\" style-hover=\"background:var(--sch)\"><input type='radio' name='setup_profile' value='" + value + "'"
                + (selected ? " checked" : "")
                + " class=\"m3-check m3-radio\" style=\"margin-top:2px\"><span><b style=\"display:flex;align-items:center;gap:8px;font-size:15px\">"
                + title + ("normal".equals(value) ? "<span style=\"height:20px;padding:0 8px;border-radius:10px;background:var(--pc);color:var(--opc);font-size:10px;font-weight:700;letter-spacing:.4px;display:flex;align-items:center\">RECOMMENDED</span>" : "")
                + "</b><small style=\"display:block;margin-top:2px;font-size:13px;line-height:18px;color:var(--onv)\">" + description + "</small></span></label>";
    }
}
