package dash.web;

import dash.Dash;
import dash.WebAuth;
import dash.adm.SecUi;

import java.util.Locale;
import java.util.Map;

/** Users & roles page in the "Dash M3 Expressive v2" design language. */
public class UsersPage {

    public static String render(Map<String, WebAuth.UserInfo> users, Iterable<String> roles, Map<String, Integer> roleValues,
            String actorUsername, boolean actorIsMainAdmin, String generatedCode, String message,
            java.util.List<dash.RegistrationApprovalManager.PendingRegistration> pendingRegistrations,
            java.util.List<WebAuth.UserInfo> pendingBridgeUsers, boolean viaNeoDash) {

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

        StringBuilder html = new StringBuilder(24_000).append(SecUi.open("users"));
        int pendingCount = (pendingRegistrations == null ? 0 : pendingRegistrations.size()) + (pendingBridgeUsers == null ? 0 : pendingBridgeUsers.size());
        int admins = 0;
        for (WebAuth.UserInfo u : users.values()) {
            if (u.mainAdmin() || "ADMIN".equalsIgnoreCase(u.role()) || "MAIN_ADMIN".equalsIgnoreCase(u.role())) {
                admins++;
            }
        }
        String stats = SecUi.stat(Integer.toString(users.size()), users.size() == 1 ? "Account" : "Accounts", "")
                + SecUi.stat(Integer.toString(pendingCount), pendingCount == 1 ? "Waiting for approval" : "Waiting for approval", pendingCount > 0 ? "warn" : "")
                + SecUi.stat(Integer.toString(admins), admins == 1 ? "Admin" : "Admins", "");
        SecUi.heroArt("people");
        html.append(SecUi.hero(pendingCount > 0 ? "warn" : "info", "group", 2, "Users",
                pendingCount > 0 ? (pendingCount == 1 ? "1 person is waiting for you" : pendingCount + " people are waiting for you") : "Who can sign in to this panel",
                "Accounts, invitations and approvals in one place. Rights come from the role; the permission matrix shows what each role may do.",
                SecUi.link("outline", "rule", "Open the permissions", "/permissions", null), stats));
        if (generatedCode != null && !generatedCode.isBlank()) {
            html.append("<section class=\"sx-ticket\" data-tone=\"ok\"><span class=\"material-symbols-rounded big\" aria-hidden=\"true\">key</span><div class=\"tx\"><small>INVITE CODE CREATED</small>")
                    .append("<div id=\"invite-code\" class=\"code\">").append(M3.esc(generatedCode)).append("</div>")
                    .append("<p>Share it with the new user; it expires after 5 minutes.</p></div>")
                    .append(SecUi.button("filled", "content_copy", "Copy", "type=\"button\" data-sx-copy=\"#invite-code\"")).append("</section>");
        }
        html.append("<div class=\"sx-cols\"><div class=\"sx-stack\">");

        // Pending registrations + bridge users
        StringBuilder pending = new StringBuilder();
        if (pendingRegistrations != null) {
            for (dash.RegistrationApprovalManager.PendingRegistration p : pendingRegistrations) {
                String actions = actorIsMainAdmin
                        ? "<div class=\"sx-actions\">"
                        + M3.actionForm("registration_approve", "data-toast=\"Registration approved\"", SecUi.smallButton("filled", "check", "Approve", null), "request_id", p.id())
                        + M3.actionForm("registration_deny", M3.confirm("block", "Deny " + p.username() + "?", "The registration request is discarded.", "Deny", true), SecUi.smallButton("danger", "close", "Deny", null), "request_id", p.id())
                        + "</div>" : "";
                pending.append("<article class=\"sx-pend\" data-tone=\"warn\"><div class=\"ic\">").append(SecUi.badge("how_to_reg", 3)).append("</div><div class=\"tx\"><b>").append(M3.esc(p.username()))
                        .append(" <code class=\"rid\">").append(M3.esc(p.id())).append("</code></b><small>")
                        .append("Role ").append(M3.esc(p.role())).append(" · linked ").append(M3.esc(p.linkedPlayer())).append(" · from ").append(M3.esc(p.requestedFromIp() == null ? "-" : p.requestedFromIp()))
                        .append(p.permissions() == null || p.permissions().isEmpty() ? ""
                                : " · extra rights: " + M3.esc(String.join(", ", p.permissions()))
                                + (p.permissions().stream().anyMatch(x -> x != null && (x.equals("*") || x.endsWith(".*"))) ? " " + SecUi.chip("wildcard", "warn") : ""))
                        .append("</small></div>").append(actions).append("</article>");
            }
        }
        if (pendingBridgeUsers != null) {
            for (WebAuth.UserInfo b : pendingBridgeUsers) {
                String actions = actorIsMainAdmin
                        ? "<form action=\"/action\" method=\"post\" data-toast=\"Bridge user approved\" class=\"sx-inline-form\">" + M3.hidden("action", "bridge_user_allow") + M3.hidden("username", b.username())
                        + "<select name='role' aria-label='Role' class=\"sx-select\">" + roleOptions + "</select>"
                        + "<input name='permissions' aria-label='Extra permissions' placeholder='Extra perms (optional)' class=\"sx-input\">"
                        + SecUi.smallButton("filled", "check", "Approve", null) + "</form>"
                        + M3.actionForm("bridge_user_deny", M3.confirm("block", "Deny " + toDisplayName(b.username()) + "?", "The NeoDash user cannot sign in to this panel.", "Deny", true), SecUi.smallButton("danger", "close", "Deny", null), "username", b.username())
                        : "";
                pending.append("<article class=\"sx-pend\" data-tone=\"warn\"><div class=\"ic\">").append(SecUi.badge("hub", 1)).append("</div><div class=\"tx\"><b>").append(M3.esc(toDisplayName(b.username())))
                        .append(" ").append(SecUi.chip("NeoDash", "info")).append("</b><small>Waiting for approval</small></div><div class=\"sx-actions\">").append(actions).append("</div></article>");
            }
        }
        html.append(SecUi.card("pending_actions", "Pending approvals", pendingCount > 0 ? "warn" : "ok", pendingCount > 0 ? SecUi.chip(String.valueOf(pendingCount), "warn") : "",
                (actorIsMainAdmin ? "" : "<p class=\"sx-small\">Read-only: only the MAIN_ADMIN can approve registrations and NeoDash users.</p>")
                        + (pending.length() == 0 ? SecUi.empty("task_alt", "Nothing waiting", "New registrations and NeoDash SSO users appear here for approval.", null)
                        : "<div class=\"sx-stack tight\">" + pending + "</div>")));

        // Users
        StringBuilder cards = new StringBuilder("<div class=\"sx-people\">");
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
            cards.append("<article class=\"sx-person-card\"").append(user.mainAdmin() ? " data-tone=\"warn\"" : "").append("><div class=\"head\">").append(M3.avatar(display, M3.indexFor(display), 56, 22, 800, null))
                    .append("<div class=\"tx\"><div class=\"nm\"><b>").append(M3.esc(display)).append("</b>")
                    .append(user.mainAdmin() ? SecUi.chip("MAIN ADMIN", "warn") : "").append(user.bridgeUser() ? SecUi.chip("NEODASH", "ok") : "").append(user.mainAdmin() && actorIsMainAdmin ? linkChip() : "").append(username.equals(actorUsername) ? SecUi.chip("You", "primary") : "")
                    .append("</div><small>")
                    .append(user.bridgeUser() ? "Origin: NeoDash SSO" : "Linked player: " + M3.esc(user.linkedPlayer() == null || user.linkedPlayer().isBlank() ? "none" : user.linkedPlayer()))
                    .append("</small></div></div><div class=\"facts\"><div><small>ROLE</small><b class=\"role\">").append(M3.esc(user.role())).append("</b></div><div><small>RANK VALUE</small><b>")
                    .append(userRoleValue).append("</b></div></div>");
            if (canManage) {
                cards.append("<form action=\"/action\" method=\"post\" data-toast=\"Role updated\" class=\"sx-inline-form grow\">").append(M3.hidden("action", "user_set_role")).append(M3.hidden("username", username))
                        .append(SecUi.field("Role", "<select name='role'>" + opts + "</select>"))
                        .append(SecUi.smallButton("tonal", "save", "Update", null)).append("</form>");
            } else {
                cards.append("<p class=\"sx-small\">You can only manage users below your own rank value.</p>");
            }
            cards.append("<div class=\"sx-actions end\">");
            if (actorIsMainAdmin && !user.mainAdmin() && viaNeoDash) {
                cards.append("<details class=\"sx-key-rm\"><summary class=\"sx-btn outline sm\"><span class=\"material-symbols-rounded\" aria-hidden=\"true\">shield_person</span>Make main admin</summary>")
                        .append("<form action=\"/action\" method=\"post\" class=\"sx-form\">").append(M3.hidden("action", "user_make_main_admin")).append(M3.hidden("username", username))
                        .append("<p class=\"sx-small\">You signed in through NeoDash, so your Dash password is needed for this.</p>")
                        .append(SecUi.passwordField("Your Dash password", "password", null))
                        .append(SecUi.smallButton("warn", "shield_person", "Transfer", M3.confirm("shield_person", "Make " + display + " the main admin?", "The MAIN_ADMIN role moves to this account.", "Transfer", true)))
                        .append("</form></details>");
            } else if (actorIsMainAdmin && !user.mainAdmin()) {
                cards.append(M3.actionForm("user_make_main_admin", M3.confirm("shield_person", "Make " + display + " the main admin?", "The MAIN_ADMIN role moves to this account.", "Transfer", true),
                        SecUi.smallButton("outline", "shield_person", "Make main admin", null), "username", username));
            }
            if (canManage) {
                cards.append(M3.actionForm("user_delete", M3.confirm("delete", "Delete " + display + "?", "The account is removed and its sessions end immediately.", "Delete user", true),
                        SecUi.smallButton("danger", "delete", "Delete", null), "username", username));
            }
            cards.append("</div></article>");
        }
        cards.append("</div>");
        html.append(SecUi.card("group", "Accounts", "info", SecUi.chip(users.size() + (users.size() == 1 ? " account" : " accounts"), "info"), cards.toString()));
        html.append("</div><aside class=\"sx-stack\">");

        html.append(SecUi.card("person_add", "Invite a user", "ok", null,
                "<form action=\"/action\" method=\"post\" class=\"sx-form\">" + M3.hidden("action", "invite_generate")
                        + SecUi.field("Target player (optional)", "<input name='player' autocomplete='off'>")
                        + SecUi.field("Role", "<select name='role'>" + roleOptions + "</select>")
                        + SecUi.field("Extra permissions (comma-separated)", "<input name='permissions' autocomplete='off' placeholder='dash.web.files.read'>")
                        + SecUi.button("filled", "key", "Generate invite code", null) + "</form>"));
        if (actorIsMainAdmin) {
            WebAuth webAuth = new WebAuth(Dash.getInstance());
            String code = webAuth.getCurrentOwner2faCode();
            int secs = webAuth.getOwner2faSecondsRemaining();
            html.append(SecUi.card("verified_user", "Owner 2FA code", "tert", null,
                    "<p class=\"sx-note\">Current 30-second TOTP code invited users enter during registration.</p>"
                            + "<div class=\"sx-otp-box\"><span id=\"tfa-code\" class=\"code\">" + M3.esc(code) + "</span>"
                            + "<div class=\"bar\"><i id=\"tfa-bar\" style=\"width:" + Math.max(0, Math.min(100, secs * 100 / 30)) + "%\"></i></div>"
                            + "<span class=\"sx-small\">Refreshes in ~<span id=\"tfa-secs\">" + secs + "</span>s</span></div>"
                            + "<div>" + M3.actionForm("owner_2fa_regen", M3.confirm("key_off", "Regenerate the owner 2FA secret?", "Codes from the old secret stop working immediately.", "Regenerate", true),
                            SecUi.smallButton("warn", "autorenew", "Regenerate secret", null)) + "</div>"));
        }
        html.append("</aside></div>").append(SecUi.close());
        return HtmlTemplate.page("Users", "/users", html.toString());
    }

    /** Shows which NeoDash user signs in as the main admin; only the main admin sees it. */
    private static String linkChip() {
        dash.neolink.OwnerLinkStore store = dash.neolink.OwnerLinkStore.Holder.current();
        dash.neolink.OwnerLink link = store == null ? null : store.ownerLink();
        return link == null ? "" : SecUi.chip("link", "NeoDash: " + dash.neolink.OwnerLink.displayName(link.neoUser()), "ok");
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
