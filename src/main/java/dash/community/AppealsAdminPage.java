package dash.community;

import dash.community.AdmKit.Tab;
import dash.community.AppealStore.Appeal;
import dash.community.AppealsModule.Settings;
import dash.feature.FeatureHost;
import dash.feature.PublicSite;
import dash.web.M3;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.TreeSet;

/**
 * The staff page of the ban appeals: the header band, the work queue (the person, the ban they were given, what they wrote, three
 * decisions with the text the player will read), the decided and closed appeals and the settings in cards. Markup only; the
 * decisions are done by {@link AppealsModule}. Platform free.
 */
final class AppealsAdminPage {
    private static final String PAGE = AppealsModule.PAGE;

    private AppealsAdminPage() {
    }

    static String render(Settings set, AppealStore store, CommunityPlatform platform, FeatureHost host, String base, boolean write, boolean admin, String noticeHtml) {
        List<Appeal> open = new ArrayList<>();
        List<Appeal> done = new ArrayList<>();
        for (Appeal a : store.all()) {
            (a.status() == AppealStore.Status.OPEN ? open : done).add(a);
        }
        open.sort(Comparator.comparingLong(Appeal::createdAt));
        long now = System.currentTimeMillis();
        long unbanned = done.stream().filter(a -> a.status() == AppealStore.Status.UNBANNED).count();
        long rejected = done.stream().filter(a -> a.status() == AppealStore.Status.REJECTED).count();
        String url = PublicSite.absolute(host, base);
        StringBuilder b = new StringBuilder(noticeHtml);
        b.append(hero(set, url, open.size(), open.isEmpty() ? 0 : open.get(0).createdAt(), now, unbanned, rejected, done.size()));
        b.append(AdmKit.tabs(List.of(new Tab("queue", "inbox", "Open", open.size(), true), new Tab("decided", "history", "Decided and closed", done.size(), false),
                new Tab("settings", "tune", "Settings")), "queue"));
        b.append(AdmKit.panel("queue", false, queue(open, set, platform, write, url)));
        b.append(AdmKit.panel("decided", true, "<div data-cm-region=\"history\">" + history(done, write) + "</div>"));
        b.append(AdmKit.panel("settings", true, settings(set, host, admin)));
        return AdmKit.root("appeals", AdmKit.Role.TERTIARY, null, b.toString());
    }

    private static String hero(Settings set, String url, int open, long oldest, long now, long unbanned, long rejected, int closed) {
        String eyebrow = AdmKit.chip("public", set.enabled() ? "Public page is open" : "Public page is off", "glass")
                + AdmKit.chip("visibility_off", "Never shows whether a name is banned", "glass");
        String big = open > 0 ? AdmKit.big(open, open == 1 ? "open appeal" : "open appeals", "count") : AdmKit.word("No open appeals");
        String lead = open > 0 ? "Check the ban, read both sides, then lift it or answer with a reason. The player reads your answer on their private status link."
                : "Appeals from banned players show up here. Nothing needs you right now.";
        StringBuilder actions = new StringBuilder(AdmKit.link("solid", "open_in_new", "Open the page", url, "target=\"_blank\" rel=\"noopener noreferrer\""));
        if (url.startsWith("http")) {
            actions.append(AdmKit.button("glass", "content_copy", "Copy link", "type=\"button\" data-m3-copy=\"" + M3.esc(url) + "\""));
        }
        actions.append(AdmKit.button("glass", "tune", "Settings", "type=\"button\" data-cm-goto=\"settings\""));
        String tiles = AdmKit.tiles(AdmKit.tile("lock_open", Long.toString(unbanned), "Unbanned", "ok", null), AdmKit.tile("cancel", Long.toString(rejected), "Rejected", "err", null),
                AdmKit.tile("hourglass_top", open == 0 ? "-" : ApplyAdminPage.waited(now - oldest), "Longest wait", open > 0 && now - oldest > 86_400_000L ? "warn" : "", null),
                AdmKit.tile("timer", set.cooldownDays() == 0 ? "None" : set.cooldownDays() + " days", "Default cooldown", "", null));
        return AdmKit.hero("scale", AdmKit.scale("gavel", "record_voice_over"), "gavel", 2, eyebrow, big, lead, actions.toString(), tiles);
    }

    // ------------------------------------------------------------------ queue

    private static String queue(List<Appeal> open, Settings set, CommunityPlatform platform, boolean write, String url) {
        StringBuilder list = new StringBuilder();
        StringBuilder stage = new StringBuilder();
        for (Appeal a : open) {
            boolean banned = platform != null && platform.ban(a.name()).isPresent();
            list.append("<button type=\"button\" class=\"cm-li\" role=\"option\" data-cm-item=\"").append(M3.esc(a.id())).append("\" data-name=\"").append(M3.esc(a.name())).append("\" data-q=\"")
                    .append(M3.esc(a.name() + " " + a.banReason() + " " + a.whyBanned() + " " + a.whyUnban())).append("\" aria-selected=\"false\">")
                    .append(AdmKit.face(a.name(), "", 44)).append("<span class=\"main\"><b>").append(M3.esc(a.name())).append("</b><small>")
                    .append(M3.esc(a.banReason().isEmpty() ? a.whyBanned() : a.banReason())).append("</small></span><span class=\"meta\">").append(AdmKit.time(a.createdAt()))
                    .append(banned ? "" : AdmKit.chip("lock_open", "Not banned", "ok")).append("</span></button>");
            stage.append(detail(a, set, platform, write, banned));
        }
        String openLink = AdmKit.link("tonal", "open_in_new", "Open the public page", url, "target=\"_blank\" rel=\"noopener noreferrer\"");
        return "<div class=\"cm-queue\" data-cm-queue data-kind=\"appeals\" data-post=\"" + PAGE + "/decision\" data-poll=\"25\">"
                + "<aside class=\"cm-list\" aria-label=\"Open appeals\"><div class=\"cm-list-head\"><h2><span class=\"mi\" aria-hidden=\"true\" style=\"color:var(--strong)\">inbox</span>Open <span class=\"n\" data-cm-live=\"count\">"
                + open.size() + "</span></h2></div>"
                + "<label class=\"cm-search\"><span class=\"mi\" aria-hidden=\"true\">search</span><input type=\"search\" data-cm-search placeholder=\"Search name or text\" aria-label=\"Search\" autocomplete=\"off\"></label>"
                + "<div data-cm-items role=\"listbox\" style=\"display:flex;flex-direction:column;gap:6px\">" + list + "</div>"
                + "<div data-cm-nomatch hidden style=\"padding:18px;text-align:center;color:var(--onv)\">No match</div>"
                + "<div class=\"cm-keys\" aria-hidden=\"true\"><span><span class=\"cm-kbd\">j</span><span class=\"cm-kbd\">k</span>Move</span><span><span class=\"cm-kbd\">a</span>Unban</span>"
                + "<span><span class=\"cm-kbd\">d</span>Reject</span><span><span class=\"cm-kbd\">z</span>Undo</span></div></aside>"
                + "<div class=\"cm-stage" + (open.isEmpty() ? " is-empty" : "") + "\" data-cm-stage>" + stage + "<div data-cm-nothing" + (open.isEmpty() ? "" : " hidden") + ">"
                + AdmKit.empty("gavel", "No open appeals", "When a banned player writes an appeal, they show up here with their ban, their side and the three decisions.", openLink) + "</div></div></div>";
    }

    private static String detail(Appeal a, Settings set, CommunityPlatform platform, boolean write, boolean banned) {
        StringBuilder b = new StringBuilder("<article class=\"cm-detail\" data-cm-detail=\"" + M3.esc(a.id()) + "\" hidden>");
        b.append("<button type=\"button\" class=\"cm-btn sm cm-back\" data-k=\"tonal\" data-cm-back><span class=\"mi\">arrow_back</span>Back to the list</button>");
        String chip = banned ? AdmKit.chip("gavel", "Banned now", "err") : AdmKit.chip("lock_open", "Not banned now", "ok");
        b.append("<div class=\"cm-d-head\">").append(AdmKit.face(a.name(), "", 76)).append("<div class=\"who\"><h2>").append(M3.esc(a.name())).append("</h2><div class=\"cm-d-chips\">").append(chip)
                .append("</div><div class=\"cm-d-meta\"><span><span class=\"mi\">schedule</span>Appealed ").append(AdmKit.time(a.createdAt())).append("</span></div></div></div>");
        b.append("<div class=\"cm-d-body\">");
        String since = a.banCreated() > 0 ? " Since " + AdminUi.stamp(a.banCreated()) + "." : "";
        String by = a.banSource().isEmpty() ? "" : " By " + a.banSource() + ".";
        b.append("<div class=\"cm-fact\" data-tone=\"").append(banned ? "err" : "ok").append("\"><span class=\"ico\"><span class=\"mi\">gavel</span></span><div class=\"txt\"><b>")
                .append(M3.esc(a.banReason().isEmpty() ? "No reason on the ban" : a.banReason())).append("</b><small>").append(M3.esc("Ban when the appeal was sent." + since + by))
                .append(banned ? "" : " The name is not banned any more: you can close this appeal.").append("</small></div></div>");
        qa(b, "Why they say they were banned", a.whyBanned());
        qa(b, "Why the ban should be lifted", a.whyUnban());
        if (!a.evidence().isEmpty()) {
            qa(b, "Evidence", a.evidence());
        }
        b.append("</div>");
        if (write) {
            b.append(decideForm(a, set, banned));
        }
        return b.append("</article>").toString();
    }

    private static void qa(StringBuilder b, String q, String text) {
        b.append("<div class=\"cm-qa\"><div class=\"q\"><span class=\"mi\">chat_bubble</span>").append(M3.esc(q)).append("</div><div class=\"cm-ans\">").append(AdmKit.linkify(text)).append("</div></div>");
    }

    private static String decideForm(Appeal a, Settings set, boolean banned) {
        StringBuilder reasons = new StringBuilder();
        for (String t : set.templates()) {
            reasons.append("<button type=\"button\" class=\"cm-rchip\" data-cm-reason data-text=\"").append(M3.esc(t)).append("\" aria-pressed=\"false\"><span class=\"mi\">format_quote</span><span>")
                    .append(M3.esc(t)).append("</span></button>");
        }
        TreeSet<Integer> days = new TreeSet<>(List.of(0, 7, 14, 30, 90));
        days.add(set.cooldownDays());
        StringBuilder cd = new StringBuilder();
        for (int d : days) {
            cd.append("<button type=\"button\" class=\"cm-rchip\" data-cm-cd data-days=\"").append(d).append("\" aria-pressed=\"").append(d == set.cooldownDays()).append("\"><span>")
                    .append(d == 0 ? "No wait" : d + (d == 1 ? " day" : " days")).append("</span></button>");
        }
        String name = M3.esc(a.name());
        StringBuilder b = new StringBuilder("<form class=\"cm-decide\" data-cm-decide method=\"post\" action=\"" + PAGE + "/decide\">").append(M3.hidden("id", a.id()))
                .append("<input type=\"hidden\" name=\"cooldown\" value=\"").append(set.cooldownDays()).append("\">");
        b.append("<div class=\"cm-prev\"><div class=\"cm-prev-top\"><span class=\"mi\">visibility</span>If you unban, ").append(name).append(" sees</div>")
                .append("<div class=\"cm-prev-card\" data-tone=\"ok\"><span class=\"mi fill\">lock_open</span><div><b>Ban lifted</b><p>Your appeal was accepted. You can join the server again.</p></div></div></div>");
        b.append("<div class=\"cm-sheet\" data-cm-sheet=\"reject\" hidden><h3><span class=\"mi fill\">cancel</span>Reject the appeal of ").append(name).append("</h3>");
        if (reasons.length() > 0) {
            b.append("<div class=\"cm-label-s\">Pick a reason</div><div class=\"cm-rchips\">").append(reasons).append("</div>");
        }
        b.append("<div class=\"cm-label-s\">The player can read this</div><textarea class=\"cm-ta\" name=\"reason\" maxlength=\"300\" rows=\"3\" placeholder=\"Write a short, fair reason\" aria-label=\"Reason\"></textarea>")
                .append("<div class=\"cm-count\" data-cm-count>0 / 300</div>")
                .append("<div class=\"cm-label-s\">Before they can appeal again</div><div class=\"cm-rchips\">").append(cd).append("</div>")
                .append("<div class=\"cm-prev\"><div class=\"cm-prev-top\"><span class=\"mi\">visibility</span>What ").append(name).append(" sees</div><div class=\"cm-prev-card\" data-tone=\"err\"><span class=\"mi fill\">cancel</span><div><b>Appeal rejected</b>")
                .append("<p>Your appeal was rejected.</p><div class=\"cm-prev-reason\" data-cm-prev-reason></div><p data-cm-prev-cd></p></div></div></div>")
                .append("<div style=\"display:flex;gap:8px;flex-wrap:wrap\">")
                .append(AdmKit.button("danger", "send", "Reject and tell them", "name=\"decision\" value=\"reject\" data-done=\"The appeal of {0} was rejected\""))
                .append(AdmKit.button("text", "close", "Cancel", "type=\"button\" data-cm-toggle=\"reject\"")).append("</div></div>");
        b.append("<div class=\"cm-bar\">")
                .append(AdmKit.keyButton("filled", "lock_open", "Accept and unban", "a", "name=\"decision\" value=\"unban\" data-done=\"{0} was unbanned\" data-confirm-icon=\"lock_open\" data-confirm-title=\"Unban "
                        + name + "?\" data-confirm-body=\"The ban is removed now. The guardrails and the audit log apply.\" data-confirm-cta=\"Unban\""))
                .append(AdmKit.keyButton("tonal", "close", "Reject", "d", "type=\"button\" data-cm-toggle=\"reject\" aria-expanded=\"false\""))
                .append(AdmKit.keyButton(banned ? "text" : "ok", "check", "Close (not banned)", "c", "name=\"decision\" value=\"close\" data-done=\"The appeal of {0} was closed\""))
                .append("<span class=\"sp\"></span>")
                .append(AdmKit.button("text", "delete", null, "formaction=\"" + PAGE + "/delete\" aria-label=\"Delete record\" title=\"Delete record\" "
                        + M3.confirm("delete", "Delete this appeal?", "The record and its status link are removed.", "Delete", true)))
                .append("</div></form>");
        return b.toString();
    }

    // ------------------------------------------------------------------ decided

    private static String history(List<Appeal> done, boolean write) {
        if (done.isEmpty()) {
            return "<div class=\"cm-card\" style=\"padding:0\">" + AdmKit.empty("history", "Nothing here yet",
                    "Decided and closed appeals are kept for a while, so you can see who decided what and why.", "") + "</div>";
        }
        StringBuilder b = new StringBuilder("<div class=\"cm-hist\">");
        int shown = 0;
        for (Appeal a : done) {
            if (shown++ >= 60) {
                break;
            }
            String[] st = switch (a.status()) {
                case UNBANNED -> new String[] {"lock_open", "Unbanned", "ok"};
                case REJECTED -> new String[] {"cancel", "Rejected", "err"};
                case NOT_BANNED -> new String[] {"check", "Not banned", ""};
                case DUPLICATE -> new String[] {"content_copy", "Duplicate", ""};
                case COOLDOWN -> new String[] {"timer", "Cooldown", ""};
                default -> new String[] {"hourglass_top", "Open", "warn"};
            };
            boolean auto = a.decidedBy().isEmpty() || "system".equalsIgnoreCase(a.decidedBy()) || "automatic".equalsIgnoreCase(a.decidedBy());
            String sub = (auto ? "Automatic" : "by " + a.decidedBy()) + (a.reason().isEmpty() ? "" : " - " + a.reason())
                    + (a.cooldownUntil() > 0 ? " - cooldown until " + AdminUi.stamp(a.cooldownUntil()) : "");
            b.append("<div class=\"cm-hrow\">").append(AdmKit.face(a.name(), "", 40)).append("<div class=\"main\"><b>").append(M3.esc(a.name())).append("</b><small title=\"").append(M3.esc(sub)).append("\">")
                    .append(M3.esc(sub)).append("</small></div><div class=\"end\">").append(AdmKit.chip(st[0], st[1], st[2]))
                    .append("<span style=\"font-size:12px;color:var(--onv);min-width:64px;text-align:right\">").append(AdmKit.time(a.decidedAt() > 0 ? a.decidedAt() : a.createdAt())).append("</span>");
            if (write) {
                b.append("<form action=\"").append(PAGE).append("/delete\" method=\"post\" style=\"margin:0\">").append(M3.hidden("id", a.id()))
                        .append(AdmKit.button("icon", "delete", null, "aria-label=\"Delete record\" title=\"Delete record\" " + M3.confirm("delete", "Delete this appeal?", "The record and its status link are removed.", "Delete", true)))
                        .append("</form>");
            }
            b.append("</div></div>");
        }
        return b.append("</div>").toString();
    }

    // ------------------------------------------------------------------ settings

    private static String settings(Settings set, FeatureHost host, boolean admin) {
        boolean dis = !admin;
        String P = AppealsModule.P;
        String left = AdmKit.card("public", "The public page", "What banned players see. It never shows whether a name is banned.",
                AdmKit.switchRow("enabled", "door_open", "Accept appeals on the public page", "When this is off the page answers with not found.", set.enabled(), dis)
                        + AdminUi.input("title", "Page title", set.title(), 80, dis) + AdminUi.area("intro", "Introduction text", set.intro(), 600, 3, dis))
                + AdmKit.card("link", "Public address", "Where players find the form.", PublicSiteUi.urlRow(PublicSite.of(host), AppealsModule.ID + "|path"))
                + AdmKit.card("campaign", "When a banned player joins", "The ban message can point to the appeal page.",
                AdmKit.switchRow("join_hint", "login", "Add the appeal address to the ban message", "Uses the public address.", host.configBoolean(P + "join-hint", true), dis)
                        + AdminUi.area("join_hint_text", "Ban message text", host.configString(P + "join-hint-text", ""), JoinHints.MAX_TEMPLATE, 2, dis) + AdmKit.help("{url} is the address of the form. Line breaks are allowed."));
        String right = AdmKit.card("fact_check", "Your decisions", "Presets for a rejection and the wait before the next appeal.",
                AdmKit.lines("templates", "Rejection presets", set.templates(), 10, 300, "A reason the player can read", dis)
                        + "<div class=\"cm-fieldrow\">" + AdmKit.cell(AdminUi.input("cooldown_days", "Cooldown (days)", Integer.toString(set.cooldownDays()), 4, dis), "Days to wait after a rejected appeal.") + "</div>"
                        + AdmKit.switchRow("notify", "notifications_active", "Tell staff about new appeals and unbans", "A notification in the panel and in game.", set.notifyStaff(), dis)
                        + AdmKit.switchRow("ticket", "support_agent", "Also add a ticket to the staff inbox", "A ticket of type appeal, so replies and notes live in one place.", set.ticket(), dis))
                + AdmKit.card("inventory_2", "Housekeeping", "Appeals are personal data: keep them short.",
                "<div class=\"cm-fieldrow\">" + AdmKit.cell(AdminUi.input("retention", "Delete after (days)", Integer.toString(set.retentionDays()), 4, dis), "Decided appeals are deleted after this many days. 0 = never.") + "</div>"
                        + "<div class=\"cm-note\"><span class=\"mi\">info</span><span>Appeals are kept on this server only. Only bans of the name ban list are checked; IP bans cannot be matched to a name.</span></div>");
        return "<form class=\"cm-form\" data-cm-form action=\"" + PAGE + "/settings\" method=\"post\"><div class=\"cm-grid\"><div class=\"cm-col\">" + left + "</div><div class=\"cm-col\">" + right + "</div></div>"
                + AdmKit.saveBar(admin) + "</form>";
    }
}
