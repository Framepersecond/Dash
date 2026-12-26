package dash.community;

import dash.community.SupportModule.Settings;
import dash.feature.FeatureHost;
import dash.feature.PublicSite;
import dash.web.StaffPage;

/**
 * The settings page of the public support form and the report links: the header band (open public tickets, where the tickets go), the
 * settings in cards, and a small live picture of the form head the visitors see. Markup only. Platform free.
 */
final class SupportAdminPage {
    private static final String PAGE = SupportModule.PAGE;

    private SupportAdminPage() {
    }

    static String render(Settings set, FeatureHost host, boolean admin, String noticeHtml) {
        boolean dis = !admin;
        PublicSite site = PublicSite.of(host);
        int open = StaffPage.openPublicCount(host.dataDir());
        StringBuilder b = new StringBuilder(noticeHtml);
        String eyebrow = AdmKit.chip("public", set.enabled() ? "Ticket form is open" : "Ticket form is off", "glass") + AdmKit.chip("flag", set.reportOn() ? "Report links are on" : "Report links are off", "glass");
        String big = open > 0 ? AdmKit.big(open, open == 1 ? "public ticket needs an answer" : "public tickets need an answer", "count") : AdmKit.word("No public ticket waits");
        String lead = "Visitors open tickets at the form and send reports through one-time links. Both arrive in the staff inbox, where you answer them.";
        String actions = AdmKit.link("solid", "inbox", "Open the staff inbox", "/staff", null) + AdmKit.link("glass", "link", "Create a report link", "/staff?view=links", null);
        eyebrow += AdmKit.chip("timer", set.answerTime().isEmpty() ? "No answer time shown" : set.answerTime(), "glass") + AdmKit.chip(set.notifyStaff() ? "notifications_active" : "notifications_off", set.notifyStaff() ? "Staff are notified" : "Staff are not notified", "glass");
        b.append(AdmKit.hero("slim", null, "support_agent", 4, eyebrow, big, lead, actions, null));

        String left = AdmKit.card("edit_note", "The ticket form", "What visitors see at the top of the page.",
                AdmKit.switchRow("enabled", "door_open", "Accept tickets on the public ticket form", "When this is off the page answers with not found.", set.enabled(), dis)
                        + AdminUi.input("title", "Form title", set.title(), 80, dis) + AdminUi.area("intro", "Introduction text", set.intro(), 600, 3, dis)
                        + AdminUi.input("answer_time", "Answer time", set.answerTime(), 40, dis) + AdmKit.help("Shown on the support page. Leave it empty to hide it."))
                + AdmKit.card("tune", "Limits and notices", "Keep the inbox calm.",
                "<div class=\"cm-fieldrow\">" + AdmKit.cell(AdminUi.input("max_open", "Open ticket limit", Integer.toString(set.maxOpen()), 4, dis), "At most this many public tickets can be open at once.") + "</div>"
                        + AdmKit.switchRow("notify", "notifications_active", "Tell staff about new tickets and reports", "A notification in the panel and in game.", set.notifyStaff(), dis));
        String preview = "<div class=\"cm-mini\"><div class=\"cm-mini-hero\"><span class=\"mi fill\">support_agent</span><div><b data-cm-mirror=\"input[name=title]\" data-empty=\"Contact the team\"></b>"
                + "<p data-cm-mirror=\"textarea[name=intro]\" data-empty=\"\"></p></div></div>"
                + "<div class=\"cm-mini-row\"><span class=\"mi\">timer</span><span>Usually answered within <b data-cm-mirror=\"input[name=answer_time]\" data-empty=\"a few days\"></b></span></div>"
                + "<div class=\"cm-mini-fields\"><span></span><span></span><span class=\"tall\"></span><i>Send ticket</i></div></div>";
        String right = AdmKit.card("link", "Public addresses", "Where visitors find the ticket form and the report page.",
                PublicSiteUi.urlRow(site, SupportModule.ID + "|path") + PublicSiteUi.urlRow(site, SupportModule.ID + "|report-path")
                        + "<div class=\"cm-note\"><span class=\"mi\">info</span><span>The paths of both pages are set under Public website on the Status page. Tickets are stored in the staff inbox; keep them only as long as needed.</span></div>")
                + AdmKit.card("visibility", "How the form looks", "A live picture of the head of the public form.", preview);
        b.append("<form class=\"cm-form\" data-cm-form action=\"").append(PAGE).append("/settings\" method=\"post\"><div class=\"cm-grid\"><div class=\"cm-col\">").append(left)
                .append("</div><div class=\"cm-col\">").append(right).append("</div></div>").append(AdmKit.saveBar(admin)).append("</form>");
        return AdmKit.root("support", AdmKit.Role.SECONDARY, null, b.toString());
    }
}
