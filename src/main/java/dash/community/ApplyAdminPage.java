package dash.community;

import dash.community.ApplicationStore.Application;
import dash.community.AdmKit.Tab;
import dash.community.WhitelistApplyModule.Settings;
import dash.feature.FeatureHost;
import dash.feature.PublicSite;
import dash.web.M3;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;

/**
 * The staff page of the whitelist applications: the header band (how many wait, how long), the work queue (list of people on the left,
 * the person with the answers and the decision on the right, keyboard and undo), the decided applications, and the settings in
 * cards next to live previews. Markup only; the decisions are done by {@link WhitelistApplyModule}. Platform free.
 */
final class ApplyAdminPage {
    private static final String PAGE = WhitelistApplyModule.PAGE;

    private ApplyAdminPage() {
    }

    static String render(Settings set, ApplicationStore store, CommunityPlatform platform, FeatureHost host, String base, boolean write, boolean admin, String noticeHtml) {
        List<Application> pending = new ArrayList<>();
        List<Application> decided = new ArrayList<>();
        for (Application a : store.all()) {
            (a.status() == ApplicationStore.Status.PENDING ? pending : decided).add(a);
        }
        pending.sort(Comparator.comparingLong(Application::createdAt));
        long now = System.currentTimeMillis();
        long approved = decided.stream().filter(a -> a.status() == ApplicationStore.Status.APPROVED).count();
        long rejected = decided.size() - approved;
        long oldest = pending.isEmpty() ? 0 : pending.get(0).createdAt();

        StringBuilder b = new StringBuilder(noticeHtml);
        b.append(hero(set, platform, host, base, pending.stream().map(Application::name).toList(), oldest, now, approved, rejected));
        b.append(AdmKit.tabs(List.of(new Tab("queue", "inbox", "Waiting", pending.size(), true), new Tab("decided", "history", "Decided", decided.size(), false),
                new Tab("settings", "tune", "Settings")), "queue"));
        b.append(AdmKit.panel("queue", false, queue(pending, set, platform, write, PublicSite.absolute(host, base))));
        b.append(AdmKit.panel("decided", true, "<div data-cm-region=\"history\">" + history(decided, write) + "</div>"));
        b.append(AdmKit.panel("settings", true, settings(set, host, base, admin)));
        return AdmKit.root("apply", AdmKit.Role.PRIMARY, null, b.toString());
    }

    // ------------------------------------------------------------------ hero

    private static String hero(Settings set, CommunityPlatform platform, FeatureHost host, String base, List<String> names, long oldest, long now, long approved, long rejected) {
        int pending = names.size();
        String eyebrow = AdmKit.chip("public", set.enabled() ? "Public form is open" : "Public form is off", "glass")
                + AdmKit.chip(platform != null && platform.whitelistEnabled() ? "verified_user" : "shield", platform != null && platform.whitelistEnabled() ? "Whitelist is on" : "Whitelist is off on the server", "glass");
        String big = pending > 0 ? AdmKit.big(pending, pending == 1 ? "application waiting" : "applications waiting", "count") : AdmKit.word("All caught up");
        String lead = pending > 0 ? "Read the answers, then approve or reject. The applicant sees your decision on their private status link."
                : "New applications show up here as soon as somebody sends the form. Nothing needs you right now.";
        String url = PublicSite.absolute(host, base);
        StringBuilder actions = new StringBuilder();
        actions.append(AdmKit.link("solid", "open_in_new", "Open the form", url, "target=\"_blank\" rel=\"noopener noreferrer\""));
        if (url.startsWith("http")) {
            actions.append(AdmKit.button("glass", "content_copy", "Copy link", "type=\"button\" data-m3-copy=\"" + M3.esc(url) + "\""));
        }
        actions.append(AdmKit.button("glass", "tune", "Settings", "type=\"button\" data-cm-goto=\"settings\""));
        String waiting = pending == 0 ? "-" : waited(now - oldest);
        String tiles = AdmKit.tiles(AdmKit.tile("check_circle", Long.toString(approved), "Approved", "ok", null), AdmKit.tile("cancel", Long.toString(rejected), "Rejected", "err", null),
                AdmKit.tile("hourglass_top", waiting, "Longest wait", pending > 0 && now - oldest > 86_400_000L ? "warn" : "", null),
                AdmKit.tile("schedule", set.retentionDays() == 0 ? "Forever" : set.retentionDays() + " days", "Kept after a decision", "", null));
        return AdmKit.hero("faces", AdmKit.faceStack(names), "how_to_reg", 0, eyebrow, big, lead, actions.toString(), tiles);
    }

    static String waited(long millis) {
        long min = Math.max(0, millis / 60_000L);
        if (min < 60) {
            return Math.max(1, min) + " min";
        }
        long hours = min / 60;
        return hours < 48 ? hours + " h" : hours / 24 + " d";
    }

    // ------------------------------------------------------------------ queue

    private static String queue(List<Application> pending, Settings set, CommunityPlatform platform, boolean write, String url) {
        StringBuilder list = new StringBuilder();
        StringBuilder stage = new StringBuilder();
        for (Application a : pending) {
            list.append(listItem(a, platform));
            stage.append(detail(a, set, platform, write));
        }
        String open = AdmKit.link("tonal", "open_in_new", "Open the public form", url, "target=\"_blank\" rel=\"noopener noreferrer\"");
        return "<div class=\"cm-queue\" data-cm-queue data-kind=\"apply\" data-post=\"" + PAGE + "/decision\" data-poll=\"25\">"
                + "<aside class=\"cm-list\" aria-label=\"Waiting applications\"><div class=\"cm-list-head\"><h2><span class=\"mi\" aria-hidden=\"true\" style=\"color:var(--strong)\">inbox</span>Waiting <span class=\"n\" data-cm-live=\"count\">"
                + pending.size() + "</span></h2></div>"
                + "<label class=\"cm-search\"><span class=\"mi\" aria-hidden=\"true\">search</span><input type=\"search\" data-cm-search placeholder=\"Search name or answer\" aria-label=\"Search\" autocomplete=\"off\"></label>"
                + "<div data-cm-items role=\"listbox\" style=\"display:flex;flex-direction:column;gap:6px\">" + list + "</div>"
                + "<div data-cm-nomatch hidden style=\"padding:18px;text-align:center;color:var(--onv)\">No match</div>"
                + keysHint() + "</aside>"
                + "<div class=\"cm-stage" + (pending.isEmpty() ? " is-empty" : "") + "\" data-cm-stage>" + stage + "<div data-cm-nothing" + (pending.isEmpty() ? "" : " hidden") + ">"
                + AdmKit.empty("inbox", "Nothing is waiting", "Every application has an answer. When somebody applies, the person shows up here with their answers and two big buttons.", open) + "</div></div></div>";
    }

    static String keysHint() {
        return "<div class=\"cm-keys\" aria-hidden=\"true\"><span><span class=\"cm-kbd\">j</span><span class=\"cm-kbd\">k</span>Move</span><span><span class=\"cm-kbd\">a</span>Approve</span>"
                + "<span><span class=\"cm-kbd\">d</span>Reject</span><span><span class=\"cm-kbd\">z</span>Undo</span></div>";
    }

    private static String listItem(Application a, CommunityPlatform platform) {
        String sub = !a.discord().isEmpty() ? a.discord() : a.answers().isEmpty() ? "" : a.answers().get(0);
        StringBuilder meta = new StringBuilder(AdmKit.time(a.createdAt()));
        if (platform != null && platform.ban(a.name()).isPresent()) {
            meta.append(AdmKit.chip("gavel", "Banned", "err"));
        } else if ("verified".equals(a.mojang())) {
            meta.append(AdmKit.chip("verified", "Verified", "ok"));
        }
        return "<button type=\"button\" class=\"cm-li\" role=\"option\" data-cm-item=\"" + M3.esc(a.id()) + "\" data-name=\"" + M3.esc(a.name()) + "\" data-q=\""
                + M3.esc(a.name() + " " + a.discord() + " " + String.join(" ", a.answers())) + "\" aria-selected=\"false\">"
                + AdmKit.face(a.name(), a.uuid(), 44) + "<span class=\"main\"><b>" + M3.esc(a.name()) + "</b><small>" + M3.esc(sub) + "</small></span><span class=\"meta\">" + meta + "</span></button>";
    }

    private static String detail(Application a, Settings set, CommunityPlatform platform, boolean write) {
        StringBuilder b = new StringBuilder("<article class=\"cm-detail\" data-cm-detail=\"" + M3.esc(a.id()) + "\" hidden>");
        b.append("<button type=\"button\" class=\"cm-btn sm cm-back\" data-k=\"tonal\" data-cm-back><span class=\"mi\">arrow_back</span>Back to the list</button>");
        StringBuilder chips = new StringBuilder();
        chips.append(AdmKit.chip("schedule", "Application sent", "")).append("");
        chips = new StringBuilder();
        if ("verified".equals(a.mojang())) {
            chips.append(AdmKit.chip("verified", "Mojang verified", "ok"));
        } else if ("unverified".equals(a.mojang())) {
            chips.append(AdmKit.chip("help", "Mojang check failed", "warn"));
        }
        if (!a.discord().isEmpty()) {
            chips.append(AdmKit.chip("forum", a.discord(), "secondary"));
        }
        b.append("<div class=\"cm-d-head\">").append(AdmKit.face(a.name(), a.uuid(), 76)).append("<div class=\"who\"><h2>").append(M3.esc(a.name())).append("</h2><div class=\"cm-d-chips\">").append(chips)
                .append("</div><div class=\"cm-d-meta\"><span><span class=\"mi\">schedule</span>Application sent ").append(AdmKit.time(a.createdAt())).append("</span></div></div></div>");
        b.append("<div class=\"cm-d-body\">");
        if (platform != null) {
            java.util.Optional<CommunityPlatform.Ban> ban = platform.ban(a.name());
            if (ban.isPresent()) {
                b.append("<div class=\"cm-fact\"><span class=\"ico\"><span class=\"mi\">gavel</span></span><div class=\"txt\"><b>This name is banned right now</b><small>")
                        .append(M3.esc(ban.get().reason().isEmpty() ? "No reason given." : ban.get().reason())).append(" The applicant should use the ban appeal page.</small></div></div>");
            } else if (platform.whitelisted(a.name())) {
                b.append("<div class=\"cm-fact\" data-tone=\"ok\"><span class=\"ico\"><span class=\"mi\">verified_user</span></span><div class=\"txt\"><b>Already on the whitelist</b><small>Approving only closes this application.</small></div></div>");
            }
        }
        for (int i = 0; i < a.answers().size(); i++) {
            String q = i < set.questions().size() ? set.questions().get(i) : "Question " + (i + 1);
            String ans = a.answers().get(i);
            b.append("<div class=\"cm-qa\"><div class=\"q\"><span class=\"mi\">chat_bubble</span>").append(M3.esc(q)).append("</div><div class=\"cm-ans")
                    .append(ans.length() <= 40 ? " cm-short" : "").append("\">").append(AdmKit.linkify(ans)).append("</div></div>");
        }
        if (a.answers().isEmpty()) {
            b.append("<div class=\"cm-ans cm-empty-ans\">The form has no questions. The name and the accepted rules are all there is.</div>");
        }
        b.append(approvePreview(a, set));
        b.append("</div>");
        if (write) {
            b.append(decideForm(a, set));
        }
        return b.append("</article>").toString();
    }

    private static String approvePreview(Application a, Settings set) {
        StringBuilder b = new StringBuilder("<div class=\"cm-prev\"><div class=\"cm-prev-top\"><span class=\"mi\">visibility</span>If you approve, ").append(M3.esc(a.name())).append(" sees</div>");
        b.append("<div class=\"cm-prev-card\" data-tone=\"ok\"><span class=\"mi fill\">check_circle</span><div><b>Approved</b><p>You are on the whitelist. Join the server and have fun.</p></div></div>");
        if (set.welcome()) {
            b.append("<div class=\"cm-prev-game\" data-cm-mc=\"").append(M3.esc(set.welcomeText())).append("\"></div>");
        }
        return b.append("</div>").toString();
    }

    private static String decideForm(Application a, Settings set) {
        StringBuilder reasons = new StringBuilder();
        for (String t : set.templates()) {
            reasons.append("<button type=\"button\" class=\"cm-rchip\" data-cm-reason data-text=\"").append(M3.esc(t)).append("\" aria-pressed=\"false\"><span class=\"mi\">format_quote</span><span>")
                    .append(M3.esc(t)).append("</span></button>");
        }
        StringBuilder b = new StringBuilder("<form class=\"cm-decide\" data-cm-decide method=\"post\" action=\"" + PAGE + "/decide\">").append(M3.hidden("id", a.id()));
        b.append("<div class=\"cm-sheet\" data-cm-sheet=\"reject\" hidden><h3><span class=\"mi fill\">cancel</span>Reject ").append(M3.esc(a.name())).append("</h3>");
        if (reasons.length() > 0) {
            b.append("<div class=\"cm-label-s\">Pick a reason</div><div class=\"cm-rchips\">").append(reasons).append("</div>");
        }
        b.append("<div class=\"cm-label-s\">The applicant can read this</div><textarea class=\"cm-ta\" name=\"reason\" maxlength=\"300\" rows=\"3\" placeholder=\"Write a short, friendly reason\" aria-label=\"Reason\"></textarea>")
                .append("<div class=\"cm-count\" data-cm-count>0 / 300</div>")
                .append("<div class=\"cm-prev\"><div class=\"cm-prev-top\"><span class=\"mi\">visibility</span>What ").append(M3.esc(a.name())).append(" sees</div><div class=\"cm-prev-card\" data-tone=\"err\"><span class=\"mi fill\">cancel</span><div><b>Not approved</b>")
                .append("<p>Your application was not approved.</p><div class=\"cm-prev-reason\" data-cm-prev-reason></div></div></div></div>")
                .append("<div style=\"display:flex;gap:8px;flex-wrap:wrap\">")
                .append(AdmKit.button("danger", "send", "Reject and tell them", "name=\"decision\" value=\"reject\" data-done=\"{0} was rejected\""))
                .append(AdmKit.button("text", "close", "Cancel", "type=\"button\" data-cm-toggle=\"reject\"")).append("</div></div>");
        b.append("<div class=\"cm-bar\">").append(AdmKit.keyButton("filled", "check", "Approve and whitelist", "a", "name=\"decision\" value=\"approve\" data-done=\"{0} is now on the whitelist\""))
                .append(AdmKit.keyButton("tonal", "close", "Reject", "d", "type=\"button\" data-cm-toggle=\"reject\" aria-expanded=\"false\""))
                .append("<span class=\"sp\"></span>")
                .append(AdmKit.button("text", "delete", null, "formaction=\"" + PAGE + "/delete\" aria-label=\"Delete record\" title=\"Delete record\" "
                        + M3.confirm("delete", "Delete this application?", "The record and its status link are removed.", "Delete", true)))
                .append("</div></form>");
        return b.toString();
    }

    // ------------------------------------------------------------------ decided

    private static String history(List<Application> decided, boolean write) {
        if (decided.isEmpty()) {
            return "<div class=\"cm-card\" style=\"padding:0\">" + AdmKit.empty("history", "Nothing decided yet",
                    "Approved and rejected applications are kept here for a while, so you can see who decided what and why.", "") + "</div>";
        }
        StringBuilder b = new StringBuilder("<div class=\"cm-hist\">");
        int shown = 0;
        for (Application a : decided) {
            if (shown++ >= 60) {
                break;
            }
            boolean ok = a.status() == ApplicationStore.Status.APPROVED;
            boolean auto = a.decidedBy().isEmpty() || "system".equalsIgnoreCase(a.decidedBy()) || "automatic".equalsIgnoreCase(a.decidedBy());
            String sub = (auto ? "Automatic" : "by " + a.decidedBy()) + (a.reason().isEmpty() ? "" : " - " + a.reason());
            b.append("<div class=\"cm-hrow\">").append(AdmKit.face(a.name(), a.uuid(), 40)).append("<div class=\"main\"><b>").append(M3.esc(a.name())).append("</b><small title=\"").append(M3.esc(sub)).append("\">")
                    .append(M3.esc(sub)).append("</small></div><div class=\"end\">").append(AdmKit.chip(ok ? "check_circle" : "cancel", ok ? "Approved" : "Rejected", ok ? "ok" : "err"))
                    .append("<span style=\"font-size:12px;color:var(--onv);min-width:64px;text-align:right\">").append(AdmKit.time(a.decidedAt())).append("</span>");
            if (write) {
                b.append("<form action=\"").append(PAGE).append("/delete\" method=\"post\" style=\"margin:0\">").append(M3.hidden("id", a.id()))
                        .append(AdmKit.button("icon", "delete", null, "aria-label=\"Delete record\" title=\"Delete record\" " + M3.confirm("delete", "Delete this application?", "The record and its status link are removed.", "Delete", true)))
                        .append("</form>");
            }
            b.append("</div></div>");
        }
        return b.append("</div>").toString();
    }

    // ------------------------------------------------------------------ settings

    private static String settings(Settings set, FeatureHost host, String base, boolean admin) {
        boolean dis = !admin;
        String P = WhitelistApplyModule.P;
        String left = AdmKit.card("public", "The public form", "What visitors see at the top of the page.",
                AdmKit.switchRow("enabled", "door_open", "Accept applications on the public page", "When this is off the page answers with not found.", set.enabled(), dis)
                        + AdminUi.input("title", "Page title", set.title(), 80, dis) + AdminUi.area("intro", "Introduction text", set.intro(), 600, 3, dis))
                + AdmKit.card("gavel", "Rules", "Lines ending with a colon become cards, lines starting with a dash become bullets.",
                AdminUi.area("rules", "Rules text", set.rules(), 1200, 7, dis) + AdmKit.help("Leave it empty to skip the rules step.")
                        + AdmKit.switchRow("rules_required", "task_alt", "Applicants must accept the rules", "The form cannot be sent without the checkbox.", set.rulesRequired(), dis)
                        + "<div class=\"cm-lbl\">How visitors see it</div><div class=\"cm-rules\" data-cm-rules data-from=\"textarea[name=rules]\" data-empty=\"No rules text: the form skips the rules step.\"></div>")
                + AdmKit.card("quiz", "Questions", "Every question gets its own answer field. At most five.",
                AdmKit.lines("questions", "Questions", set.questions(), ApplicationStore.MAX_ANSWERS, 160, "Ask something short", dis)
                        + "<div class=\"cm-lbl\">Discord name</div>" + AdmKit.segs("discord", new String[][] {{"off", "Not asked"}, {"optional", "Optional"}, {"required", "Required"}}, set.discord(), dis)
                        + AdmKit.switchRow("lookup", "verified", "Check the name at Mojang", "Contacts api.mojang.com when somebody applies and shows a verified badge.", set.lookup(), dis));
        String right = AdmKit.card("fact_check", "Your decisions", "Presets for a rejection and who hears about it.",
                AdmKit.lines("templates", "Rejection presets", set.templates(), 10, 300, "A reason the applicant can read", dis)
                        + AdmKit.switchRow("notify", "notifications_active", "Tell staff about new and decided applications", "A notification in the panel and in game.", set.notifyStaff(), dis))
                + AdmKit.card("waving_hand", "After an approval", "What happens when somebody joins for the first time.",
                AdmKit.switchRow("welcome_enabled", "celebration", "Greet an approved player in game at the next join", "Shown once, in chat.", set.welcome(), dis)
                        + AdminUi.area("welcome", "Greeting", set.welcomeText(), 600, 3, dis) + AdmKit.help("Colour codes with & and line breaks are allowed.")
                        + "<div class=\"cm-livegreet\" data-cm-mc-from=\"textarea[name=welcome]\" data-empty=\"No greeting\"></div>"
                        + AdmKit.switchRow("join_hint", "login", "Tell players who are not whitelisted where to apply", "Uses the public address.", host.configBoolean(P + "join-hint", true), dis)
                        + AdminUi.area("join_hint_text", "Join message", host.configString(P + "join-hint-text", ""), JoinHints.MAX_TEMPLATE, 2, dis) + AdmKit.help("{url} is the address of the form. Line breaks are allowed."))
                + AdmKit.card("inventory_2", "Housekeeping", "Names and answers are personal data: keep them short.",
                "<div class=\"cm-fieldrow\">" + AdmKit.cell(AdminUi.input("retention", "Delete after (days)", Integer.toString(set.retentionDays()), 4, dis), "Decided applications are deleted after this many days. 0 = never.")
                        + AdmKit.cell(AdminUi.input("max_pending", "Waiting limit", Integer.toString(set.maxPending()), 4, dis), "At most this many applications can wait at once.") + "</div>"
                        + "<div class=\"cm-note\"><span class=\"mi\">info</span><span>Applications are kept on this server only.</span></div>")
                + AdmKit.card("link", "Public address", "Where visitors find the form.", PublicSiteUi.urlRow(PublicSite.of(host), WhitelistApplyModule.ID + "|path"));
        return "<form class=\"cm-form\" data-cm-form action=\"" + PAGE + "/settings\" method=\"post\"><div class=\"cm-grid\"><div class=\"cm-col\">" + left + "</div><div class=\"cm-col\">" + right + "</div></div>"
                + AdmKit.saveBar(admin) + "</form>";
    }
}
