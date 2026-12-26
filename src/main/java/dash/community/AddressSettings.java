package dash.community;

import dash.feature.PublicAddress;
import dash.web.M3;

/**
 * The "Public address" tab of the plugin settings: the address players use for the public pages. It is found by Dash on its own (from
 * the address the main admin uses for the panel); this page shows it, says where it comes from, and offers one place to override it,
 * with a plain explanation, an example and a test. Platform free.
 */
final class AddressSettings {
    private AddressSettings() {
    }

    static String section(dash.feature.FeatureHost host, String savePath, String testPath) {
        PublicAddress.Info info = PublicAddress.info(host);
        String viewer = host.currentUser();
        boolean main = viewer != null && !viewer.isBlank() && host.isMainAdmin(viewer);
        boolean edit = StatusModule.mayEditAddress(host, viewer);
        StringBuilder b = new StringBuilder();
        b.append("<div class=\"cm-note\"><span class=\"mi\">info</span><span>This is the web address players type in their browser to reach the status page, the whitelist form, "
                + "ban appeals and support. Dash finds it by itself from the address you use to open this panel, so most servers need nothing here.</span></div>");
        String chip = switch (info.source()) {
            case MANUAL -> AdmKit.chip("edit", "Set by you", "tertiary");
            case DETECTED -> AdmKit.chip("auto_awesome", "Detected automatically", "ok");
            default -> AdmKit.chip("help", "Not known yet", "warn");
        };
        StringBuilder now = new StringBuilder("<div class=\"cm-addr\"><div class=\"cm-addr-line\">");
        if (info.address().isEmpty()) {
            now.append("<span class=\"cm-addr-none\">Dash does not know the address yet.</span></div>")
                    .append(AdmKit.help("Open this panel once with the real address of your server (not localhost), for example http://play.example.de:8080. Dash learns the address from that visit. "
                            + "Or type the address below."));
        } else {
            now.append("<code data-cm-addr>").append(M3.esc(info.address())).append("</code>").append(chip).append("</div>");
            if (info.source() == PublicAddress.Source.MANUAL && !info.detected().isEmpty()) {
                now.append(AdmKit.help("Dash would use " + info.detected() + " on its own. Your own address wins."));
            } else if (info.source() == PublicAddress.Source.DETECTED) {
                now.append(AdmKit.help("Taken from the address you use for this panel. If players reach the server under another name, set it below."));
            }
        }
        now.append("</div>");
        b.append(AdmKit.card("public", "Address in use", "What links and kick messages contain.", now.toString()));
        b.append(AdmKit.card("tune", "Use another address", "Only needed when players use a different address than you.",
                "<div class=\"cm-fcell\">" + AdminUi.input("address", "Address for players (optional)", info.manual(), 160, !edit)
                        + AdmKit.help("Example: https://paper.example.de. Write it with http:// or https://, without a path and without a password. Leave the field empty to use the detected address.")
                        + (edit ? "" : AdmKit.help("The main admin has reserved changing the public address."))
                        + "</div>" + (!main ? "" : "<div class=\"cm-bar\" style=\"position:static;padding:0;background:none;box-shadow:none;flex-wrap:wrap\">"
                        + AdmKit.button("tonal", "network_check", "Test the address", "type=\"button\" data-cm-addr-test data-url=\"" + M3.esc(testPath) + "\"")
                        + "</div><div class=\"cm-addr-result\" data-cm-addr-result role=\"status\" aria-live=\"polite\"></div>")));
        if (main) {
            b.append(AdmKit.card("admin_panel_settings", "Who may change it", "You always can. This is about the other admins.",
                    "<input type=\"hidden\" name=\"admins_shown\" value=\"1\">" + AdminUi.checkbox("admins_may", "Admins may change the public address", host.configBoolean(StatusModule.ADMINS_MAY, true), false)
                            + AdminUi.checkbox("admins_setup", "Admins may use the whole setup and change the public pages, the chat filter and the restarts", host.configBoolean(dash.feature.Manage.KEY, true), false)));
        }
        String body = "<form class=\"cm-form\" data-cm-form action=\"" + M3.esc(savePath) + "\" method=\"post\">" + b + (edit ? AdmKit.saveBar(true) : "") + "</form>";
        return AdmKit.root("address", AdmKit.Role.PRIMARY, null, body, "community-address");
    }

    static final java.util.List<String> TEXTS = java.util.List.of("Public address", "Address in use", "What links and kick messages contain.", "Use another address",
            "Only needed when players use a different address than you.", "Address for players (optional)", "Test the address", "Detected automatically", "Set by you", "Not known yet",
            "This is the web address players type in their browser to reach the status page, the whitelist form, ban appeals and support. Dash finds it by itself from the address you use to open this panel, so most servers need nothing here.",
            "Dash does not know the address yet.",
            "Open this panel once with the real address of your server (not localhost), for example http://play.example.de:8080. Dash learns the address from that visit. Or type the address below.",
            "Taken from the address you use for this panel. If players reach the server under another name, set it below.",
            "Example: https://paper.example.de. Write it with http:// or https://, without a path and without a password. Leave the field empty to use the detected address.",
            "Who may change it", "You always can. This is about the other admins.", "Admins may change the public address", "Admins may use the whole setup and change the public pages, the chat filter and the restarts", "The main admin has reserved changing the public address.",
            "Testing...", "The address was saved.", "The address was reset to the detected one.");
}
