package dash.neolink;

import dash.adm.SecUi;
import dash.web.M3;

import java.util.List;
import java.util.Map;

/** The card on the Security page and the confirmation page for the link between the main admin and a NeoDash user. */
final class OwnerLinkView {
    static final String PAGE = "/security/neodash-link";
    static final String ANCHOR = "neodash-link";

    /** Answers of {@link OwnerLinkService}, in words. */
    private static final Map<String, String> PROBLEMS = Map.ofEntries(
            Map.entry("password", "That password is not correct. Nothing was changed."),
            Map.entry("locked", "Too many wrong passwords. Try again in a few minutes."),
            Map.entry("code", "That code is not correct. Nothing was changed."),
            Map.entry("code_locked", "Too many wrong codes. Try again in a few minutes."),
            Map.entry("session", "You signed in through NeoDash. Sign in with your Dash password to link an account."),
            Map.entry("bridge_off", "The connection to NeoDash is switched off on this server."),
            Map.entry("second_step", "Set up two-step verification first. It is required for your account."),
            Map.entry("already", "Your account is already linked. Remove that link first."),
            Map.entry("account", "That NeoDash account does not exist any more. Choose again."),
            Map.entry("same_name", "A local account has the same name. Delete it first."),
            Map.entry("own_account", "Your main admin account came from NeoDash itself and has no password here, so it cannot be linked."),
            Map.entry("not_linked", "There is no link to remove."),
            Map.entry("not_main", "Only the main admin can do this."));

    private OwnerLinkView() {
    }

    static String problem(String key) {
        return PROBLEMS.getOrDefault(key, "The change could not be saved. Nothing was changed.");
    }

    static boolean isProblem(String key) {
        return key != null && (PROBLEMS.containsKey(key) || "save".equals(key));
    }

    /** Notice after an action, or "". */
    static String notice(String code) {
        if ("linked".equals(code)) {
            return SecUi.note("ok", "check_circle", "The accounts are linked. From now on NeoDash signs you in as the main admin.");
        }
        if ("unlinked".equals(code)) {
            return SecUi.note("ok", "check_circle", "The link was removed. That NeoDash user no longer gets in as the main admin.");
        }
        return isProblem(code) ? SecUi.note("err", "error", M3.esc(problem(code))) : "";
    }

    static String card(String mainAdmin, OwnerLink link, List<OwnerLinkStore.Candidate> accounts, OwnerLinkService.Origin origin,
            boolean neoDashOn) {
        StringBuilder b = new StringBuilder(3_000);
        String chip;
        if (link != null) {
            chip = SecUi.dotChip("Linked", "ok");
            b.append(pair(link.neoUser(), mainAdmin, true));
            b.append("<p class=\"sx-note\">").append(M3.esc("Linked with " + OwnerLink.displayName(link.neoUser()))).append(" &middot; ")
                    .append(SecUi.time(link.since())).append("</p>");
            b.append("<p class=\"sx-note\">When this NeoDash user opens this server from NeoDash, they are signed in as you, with all your rights.</p>");
            if (!neoDashOn) {
                b.append(SecUi.note("info", "info", "The connection to NeoDash is switched off on this server, so nobody can use the link right now."));
            }
            b.append("<form action=\"").append(PAGE).append("/remove\" method=\"post\" class=\"sx-form\">");
            if (origin != OwnerLinkService.Origin.DIRECT) {
                b.append("<p class=\"sx-small\">You signed in through NeoDash, so your Dash password is needed to remove the link.</p>")
                        .append(SecUi.passwordField("Your Dash password", "password", null));
            }
            b.append(SecUi.button("outline", "link_off", "Remove the link", M3.confirm("link_off", "Remove the link with NeoDash?",
                    "That NeoDash user is signed out here and no longer gets in as the main admin. Your own account stays as it is.", "Remove", true)))
                    .append("</form>");
        } else {
            chip = SecUi.dotChip("Not linked", "neutral");
            b.append("<p class=\"sx-note\">Do you also have a NeoDash account? Link it with your main admin account and NeoDash signs you in here as the main admin, without a second account.</p>");
            if (origin != OwnerLinkService.Origin.DIRECT) {
                b.append(SecUi.note("info", "info", M3.esc(problem("session"))));
            } else if (!neoDashOn) {
                b.append(SecUi.note("info", "info", M3.esc(problem("bridge_off"))));
            } else if (accounts.isEmpty()) {
                b.append(SecUi.empty("hub", "No NeoDash account here yet",
                        "Open this server once from NeoDash with the account you want to link. It then appears here.", null));
            } else {
                b.append("<form action=\"").append(PAGE).append("\" method=\"get\" class=\"sx-form\"><div class=\"sx-fuse-list\" role=\"radiogroup\" aria-label=\"NeoDash accounts\">");
                for (OwnerLinkStore.Candidate c : accounts) {
                    String name = OwnerLink.displayName(c.name());
                    b.append("<label class=\"sx-opt\"><input type=\"radio\" name=\"user\" required value=\"").append(M3.esc(c.name())).append("\"")
                            .append(accounts.size() == 1 ? " checked" : "").append(">").append(M3.avatar(name, M3.indexFor(name), 40, 16, 800, null))
                            .append("<span><b translate=\"no\">").append(M3.esc(name)).append("</b><small>")
                            .append(c.approved() ? M3.esc("Role here: " + c.role()) : "Waiting for approval").append("</small></span></label>");
                }
                b.append("</div>").append(SecUi.button("filled", "arrow_forward", "Continue", null)).append("</form>");
            }
        }
        return "<div id=\"" + ANCHOR + "\">" + SecUi.card("hub", "Sign in through NeoDash", link != null ? "ok" : "info", chip, b.toString()) + "</div>";
    }

    static String confirmPage(String mainAdmin, OwnerLinkStore.Candidate account, boolean hasCodes, boolean hasApp, String problem) {
        String name = OwnerLink.displayName(account.name());
        StringBuilder b = new StringBuilder(6_000).append(SecUi.open("security"));
        b.append(notice(problem));
        b.append(SecUi.hero("warn", "link", 2, "Sign in through NeoDash", "Make two accounts one",
                "Read what changes, then confirm with your password.", SecUi.link("text", "arrow_back", "Cancel", "/security#" + ANCHOR, "style=\"color:inherit\""),
                pair(account.name(), mainAdmin, false)));
        String changes = "<div class=\"sx-fuse-facts\">"
                + SecUi.li("person_remove", M3.esc("The account " + name + " is deleted in this panel"),
                        "Its sessions end and its API tokens stop working. The account in NeoDash stays.", null)
                + SecUi.li("login", M3.esc(name + " signs in here as " + mainAdmin),
                        "With all rights of the main admin. Dash asks for no password and no second step on this way in, NeoDash does that.", null)
                + SecUi.li("tune", "Your own settings stay",
                        "Language, colour, menu order and console favourites are only taken over where you have none.", null)
                + SecUi.li("history", "The audit log and notes stay as they are",
                        "Older entries keep the name they were written with.", null)
                + "</div>"
                + SecUi.note("warn", "warning", M3.esc("Whoever controls the NeoDash user " + name
                        + ", and whoever controls the NeoDash server, gets full control of this server."));
        StringBuilder form = new StringBuilder("<form action=\"" + PAGE + "/create\" method=\"post\" class=\"sx-form\">")
                .append(M3.hidden("user", account.name()))
                .append("<p class=\"sx-note\">").append(M3.esc("Enter the Dash password of " + mainAdmin + ".")).append("</p>")
                .append(SecUi.passwordField("Your Dash password", "password", null));
        if (hasCodes) {
            form.append(SecUi.field(hasApp ? "Code from the app" : "One of your recovery codes",
                    "<input name=\"code\" required autocomplete=\"" + (hasApp ? "one-time-code" : "off") + "\" autocapitalize=\"off\" spellcheck=\"false\" maxlength=\"40\">"));
            if (!hasApp) {
                form.append("<p class=\"sx-small\">You use a passkey. Here a recovery code stands in for it and is used up.</p>");
            }
        }
        form.append(SecUi.button("filled", "link", "Link the accounts", M3.confirm("link", "Delete " + name + " and link it with your account?",
                "That NeoDash user gets full control of this server. You can remove the link at any time, the deleted account does not come back.",
                "Link", true)))
                .append(hasApp ? "<p class=\"sx-small\">A recovery code works here too.</p>" : "").append("</form>");
        b.append("<div class=\"sx-steps\">").append(SecUi.card("looks_one", "What changes", "info", null, changes))
                .append(SecUi.card("looks_two", "Confirm it is you", "ok", null, form.toString())).append("</div>").append(SecUi.close());
        return b.toString();
    }

    /** The two accounts side by side; joined once they are linked. */
    private static String pair(String neoUser, String mainAdmin, boolean joined) {
        String name = OwnerLink.displayName(neoUser);
        return "<div class=\"sx-fuse" + (joined ? " joined" : "") + "\"><div class=\"who\">" + M3.avatar(name, M3.indexFor(name), 52, 20, 800, null)
                + "<b translate=\"no\">" + M3.esc(name) + "</b><small>NeoDash</small></div><span class=\"knot\" aria-hidden=\"true\"><span class=\"material-symbols-rounded\">"
                + (joined ? "link" : "arrow_forward") + "</span></span><div class=\"who\">" + M3.avatar(mainAdmin, M3.indexFor(mainAdmin), 52, 20, 800, null)
                + "<b translate=\"no\">" + M3.esc(mainAdmin) + "</b><small>Main admin</small></div></div>";
    }
}
