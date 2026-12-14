package dash.web;

import dash.Dash;
import dash.WebAuth;

import java.util.Locale;
import java.util.Map;

/** Users & roles page in the "Dash M3 Expressive v2" design language. */
public class UsersPage {

    public static String render(Map<String, WebAuth.UserInfo> users, Iterable<String> roles, Map<String, Integer> roleValues,
            String actorUsername, boolean actorIsMainAdmin, String generatedCode, String message,
            java.util.List<dash.RegistrationApprovalManager.PendingRegistration> pendingRegistrations,
            java.util.List<WebAuth.UserInfo> pendingBridgeUsers) {

        StringBuilder roleOptions = new StringBuilder();
        for (String role : roles) {
            roleOptions.append("<option value='").append(M3.esc(role)).append("'>").append(M3.esc(role)).append("</option>");
        }
        int highestRoleValue = 0;
        for (Integer value : roleValues.values()) {
            if (value != null) highestRoleValue = Math.max(highestRoleValue, value);
        }
        int actorRoleValue = 0;
        WebAuth.UserInfo actorInfo = users.get(actorUsername);
        if (actorIsMainAdmin) {
            actorRoleValue = highestRoleValue + 1;
        } else if (actorInfo != null) {
            actorRoleValue = roleValues.getOrDefault(actorInfo.role().toUpperCase(Locale.ROOT), 0);
        }

        StringBuilder html = new StringBuilder(16_000);
        html.append("<div data-screen-label=\"Users\" style=\"display:flex;flex-direction:column;gap:16px\">");
        if (generatedCode != null && !generatedCode.isBlank()) {
            html.append("<div style=\"display:flex;align-items:center;gap:16px;flex-wrap:wrap;padding:20px 24px;border-radius:32px;background:var(--okc);color:var(--onokc)\">")
                    .append("<span class=\"material-symbols-rounded\" style=\"font-size:28px\">key</span><div style=\"flex:1;min-width:200px\"><div style=\"font-size:12px;font-weight:700;letter-spacing:.6px\">INVITE CODE CREATED</div>")
                    .append("<div id=\"invite-code\" style=\"font:700 32px/40px 'JetBrains Mono',monospace;letter-spacing:.2em\">").append(M3.esc(generatedCode)).append("</div>")
                    .append("<div style=\"font-size:13px;opacity:.9\">Share it with the new user; it expires after 5 minutes.</div></div>")
                    .append("<button type=\"button\" onclick=\"navigator.clipboard&&navigator.clipboard.writeText(document.getElementById('invite-code').textContent);m3.toast('Invite code copied')\" style=\"height:48px;padding:0 20px;border:0;border-radius:24px;background:var(--ok);color:var(--okc);font-size:15px;font-weight:600;display:flex;align-items:center;gap:8px;cursor:pointer\"><span class=\"material-symbols-rounded\" style=\"font-size:20px\">content_copy</span>Copy</button></div>");
        }

        // Owner 2FA + invite in one row
        html.append("<div style=\"display:grid;grid-template-columns:repeat(auto-fit,minmax(min(320px,100%),1fr));gap:16px;align-items:start\">");
        if (actorIsMainAdmin) {
            WebAuth webAuth = new WebAuth(Dash.getInstance());
            String code = webAuth.getCurrentOwner2faCode();
            int secs = webAuth.getOwner2faSecondsRemaining();
            html.append(M3.section("verified_user", "Owner 2FA code", null,
                    "<div style=\"font-size:13px;color:var(--onv)\">Current 30-second TOTP code invited users enter during registration.</div>"
                            + "<div style=\"display:flex;align-items:center;gap:16px;flex-wrap:wrap;padding:16px 20px;border-radius:24px;background:var(--bg)\">"
                            + "<span id=\"tfa-code\" style=\"font:800 36px/44px 'JetBrains Mono',monospace;letter-spacing:.3em;color:var(--p)\">" + M3.esc(code) + "</span>"
                            + "<span style=\"font-size:13px;color:var(--onv)\">Refreshes in ~<span id=\"tfa-secs\">" + secs + "</span>s</span></div>"
                            + "<div>" + M3.actionForm("owner_2fa_regen", M3.confirm("key_off", "Regenerate the owner 2FA secret?", "Codes from the old secret stop working immediately.", "Regenerate", true),
                            M3.button("warn", "autorenew", "Regenerate secret", null)) + "</div>"));
        }
        html.append(M3.section("person_add", "Invite a user", null,
                "<form action=\"/action\" method=\"post\" style=\"display:grid;grid-template-columns:1fr 1fr;gap:16px 8px;margin:4px 0 0;align-items:end\">" + M3.hidden("action", "invite_generate")
                        + M3.field("Target player (optional)", "<input name='player' autocomplete='off'>", null)
                        + M3.field("Role", "<select name='role'>" + roleOptions + "</select>", null)
                        + "<div style=\"grid-column:1/-1\">" + M3.field("Extra permissions (comma-separated)", "<input name='permissions' autocomplete='off' placeholder='dash.web.files.read'>", null) + "</div>"
                        + "<div style=\"grid-column:1/-1;display:flex;justify-content:flex-end\">" + M3.button("filled", "key", "Generate invite code", null) + "</div></form>"));
        html.append("</div>");

        // Pending registrations + bridge users
        boolean anyPending = (pendingRegistrations != null && !pendingRegistrations.isEmpty()) || (pendingBridgeUsers != null && !pendingBridgeUsers.isEmpty());
        StringBuilder pending = new StringBuilder();
        if (pendingRegistrations != null) {
            for (dash.RegistrationApprovalManager.PendingRegistration p : pendingRegistrations) {
                String actions = actorIsMainAdmin
                        ? "<div style=\"display:flex;gap:4px\">"
                        + M3.actionForm("registration_approve", "data-toast=\"Registration approved\"", M3.button("filled", "check", "Approve", null), "request_id", p.id())
                        + M3.actionForm("registration_deny", M3.confirm("block", "Deny " + p.username() + "?", "The registration request is discarded.", "Deny", true), M3.button("danger", "close", "Deny", null), "request_id", p.id())
                        + "</div>" : "";
                pending.append(M3.row("how_to_reg", M3.esc(p.username()) + " <span style=\"font:500 12px 'JetBrains Mono',monospace;color:var(--onv)\">" + M3.esc(p.id()) + "</span>",
                        "Role " + M3.esc(p.role()) + " · linked " + M3.esc(p.linkedPlayer()) + " · from " + M3.esc(p.requestedFromIp() == null ? "-" : p.requestedFromIp())
                                + (p.permissions() == null || p.permissions().isEmpty() ? ""
                                : " · extra rights: " + M3.esc(String.join(", ", p.permissions()))
                                + (p.permissions().stream().anyMatch(x -> x != null && (x.equals("*") || x.endsWith(".*"))) ? " " + M3.chip("wildcard", "warn") : "")),
                        actions, null));
            }
        }
        if (pendingBridgeUsers != null) {
            for (WebAuth.UserInfo b : pendingBridgeUsers) {
                String actions = actorIsMainAdmin
                        ? "<form action=\"/action\" method=\"post\" data-toast=\"Bridge user approved\" style=\"display:flex;gap:6px;align-items:center;flex-wrap:wrap;margin:0\">" + M3.hidden("action", "bridge_user_allow") + M3.hidden("username", b.username())
                        + "<select name='role' aria-label='Role' style=\"height:40px;border-radius:12px;border:1px solid var(--ol);background:transparent;color:var(--on);padding:0 10px\">" + roleOptions + "</select>"
                        + "<input name='permissions' aria-label='Extra permissions' placeholder='Extra perms (optional)' style=\"height:48px;border-radius:12px;border:1px solid var(--ol);background:transparent;color:var(--on);padding:0 12px;width:180px\">"
                        + M3.button("filled", "check", "Approve", null) + "</form>"
                        + M3.actionForm("bridge_user_deny", M3.confirm("block", "Deny " + toDisplayName(b.username()) + "?", "The NeoDash user cannot sign in to this panel.", "Deny", true), M3.button("danger", "close", null, "aria-label=\"Deny\""), "username", b.username())
                        : "";
                pending.append(M3.row("hub", M3.esc(toDisplayName(b.username())) + " " + M3.chip("NeoDash", "info"), "Waiting for approval", actions, null));
            }
        }
        html.append(M3.section("pending_actions", "Pending approvals", anyPending ? M3.chip(String.valueOf((pendingRegistrations == null ? 0 : pendingRegistrations.size()) + (pendingBridgeUsers == null ? 0 : pendingBridgeUsers.size())), "warn") : null,
                (actorIsMainAdmin ? "" : "<div style=\"font-size:13px;color:var(--onv)\">Read-only: only the MAIN_ADMIN can approve registrations and NeoDash users.</div>")
                        + (pending.length() == 0 ? M3.empty("task_alt", "Nothing waiting", "New registrations and NeoDash SSO users appear here for approval.")
                        : "<div style=\"display:flex;flex-direction:column;gap:4px\">" + pending + "</div>")));

        // Users
        html.append("<div style=\"display:grid;grid-template-columns:repeat(auto-fill,minmax(min(300px,100%),1fr));gap:12px\">");
        for (WebAuth.UserInfo user : users.values()) {
            String username = user.username();
            String display = toDisplayName(username);
            String selectedRole = "MAIN_ADMIN".equalsIgnoreCase(user.role()) ? "ADMIN" : user.role();
            int userRoleValue = user.mainAdmin() ? highestRoleValue + 1 : roleValues.getOrDefault(selectedRole.toUpperCase(Locale.ROOT), 0);
            boolean canManage = actorIsMainAdmin || (!user.mainAdmin() && userRoleValue < actorRoleValue);
            StringBuilder opts = new StringBuilder();
            for (String role : roles) {
                int v = roleValues.getOrDefault(role.toUpperCase(Locale.ROOT), 0);
                boolean assignable = actorIsMainAdmin || v < actorRoleValue;
                opts.append("<option value='").append(M3.esc(role)).append("'").append(assignable ? "" : " disabled").append(role.equalsIgnoreCase(selectedRole) ? " selected" : "")
                        .append(" title=\"v=").append(v).append("\">").append(M3.esc(role)).append("</option>");
            }
            html.append("<article style=\"background:var(--scl);border-radius:28px;padding:18px;display:flex;flex-direction:column;gap:14px;transition:border-radius .3s var(--std),background .2s\" style-hover=\"border-radius:32px;background:var(--scn)\">")
                    .append("<div style=\"display:flex;align-items:center;gap:14px\">").append(M3.avatar(display, M3.indexFor(display), 56, 22, 800, null))
                    .append("<div style=\"flex:1;min-width:0\"><div style=\"display:flex;align-items:center;gap:8px;flex-wrap:wrap\"><span style=\"font-size:17px;line-height:24px;font-weight:650\">").append(M3.esc(display)).append("</span>")
                    .append(user.mainAdmin() ? M3.chip("MAIN ADMIN", "warn") : "").append(user.bridgeUser() ? M3.chip("NEODASH", "ok") : "").append(username.equals(actorUsername) ? M3.chip("You", "primary") : "")
                    .append("</div><div style=\"font-size:12.5px;color:var(--onv)\">")
                    .append(user.bridgeUser() ? "Origin: NeoDash SSO" : "Linked player: " + M3.esc(user.linkedPlayer() == null || user.linkedPlayer().isBlank() ? "none" : user.linkedPlayer()))
                    .append("</div></div></div>")
                    .append("<div style=\"display:grid;grid-template-columns:1fr 1fr;gap:8px\"><div style=\"background:var(--bg);border-radius:16px;padding:10px 12px\"><div style=\"font-size:12px;font-weight:600;letter-spacing:.5px;color:var(--onv)\">ROLE</div><div style=\"font-size:14px;font-weight:600;color:var(--p)\">")
                    .append(M3.esc(user.role())).append("</div></div><div style=\"background:var(--bg);border-radius:16px;padding:10px 12px\"><div style=\"font-size:12px;font-weight:600;letter-spacing:.5px;color:var(--onv)\">RANK VALUE</div><div style=\"font-size:14px;font-weight:600\">")
                    .append(userRoleValue).append("</div></div></div>");
            if (canManage) {
                html.append("<form action=\"/action\" method=\"post\" data-toast=\"Role updated\" style=\"display:flex;gap:8px;align-items:center;margin:0\">").append(M3.hidden("action", "user_set_role")).append(M3.hidden("username", username))
                        .append("<div style=\"flex:1;min-width:0\">").append(M3.field("Role", "<select name='role'>" + opts + "</select>", null)).append("</div>")
                        .append(M3.button("tonal", "save", "Update", null)).append("</form>");
            } else {
                html.append("<div style=\"font-size:12px;color:var(--onv)\">You can only manage users below your own rank value.</div>");
            }
            html.append("<div style=\"display:flex;gap:8px;justify-content:flex-end;flex-wrap:wrap\">");
            if (actorIsMainAdmin && !user.mainAdmin()) {
                html.append(M3.actionForm("user_make_main_admin", M3.confirm("shield_person", "Make " + display + " the main admin?", "The MAIN_ADMIN role moves to this account.", "Transfer", true),
                        M3.button("outline", "shield_person", "Make main admin", null), "username", username));
            }
            if (canManage) {
                html.append(M3.actionForm("user_delete", M3.confirm("delete", "Delete " + display + "?", "The account is removed and its sessions end immediately.", "Delete user", true),
                        M3.button("text", "delete", "Delete", null).replace("color:var(--p)", "color:var(--e)").replace("style-hover=\"background:var(--sch)\"", "style-hover=\"background:var(--ec);color:var(--oec)\""),
                        "username", username));
            }
            html.append("</div></article>");
        }
        html.append("</div></div>");
        if (actorIsMainAdmin) {
            html.append("<script>(function(){var s=document.getElementById('tfa-secs');if(!s)return;var n=+s.textContent;m3.every(function(){n--;if(n<=0){var typing=[].some.call(document.querySelectorAll('input:not([type=hidden]):not([type=checkbox]):not([type=radio]):not([readonly]),textarea'),function(i){return i.value;});if(typing){n=30;return;}n=30;fetch(location.pathname+location.search,{credentials:'same-origin',cache:'no-store'}).then(function(r){return r.ok&&!r.redirected?r.text():null;}).then(function(h){if(!h)return;var d=new DOMParser().parseFromString(h,'text/html'),c=d.getElementById('tfa-code'),t=d.getElementById('tfa-secs'),cur=document.getElementById('tfa-code');if(c&&cur&&cur.textContent!==c.textContent){cur.textContent=c.textContent;if(cur.animate&&!m3.reduced())cur.animate([{opacity:0},{opacity:1}],{duration:200,easing:m3.STD});}if(t)n=Math.max(1,+t.textContent||30);}).catch(function(){});return;}s.textContent=n;},1000);})();</script>");
        }
        return HtmlTemplate.page("Users", "/users", html.toString());
    }

    private static String toDisplayName(String username) {
        if (username == null) {
            return "";
        }
        if (username.startsWith("nd_") && username.length() > 3) {
            return username.substring(3);
        }
        return username;
    }
}
