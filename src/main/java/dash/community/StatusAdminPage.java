package dash.community;

import dash.community.AdmKit.Tab;
import dash.community.Incidents.Incident;
import dash.community.StatusView.Mood;
import dash.community.StatusView.Settings;
import dash.community.StatusView.Snapshot;
import dash.feature.FeatureHost;
import dash.feature.PublicSite;
import dash.web.M3;

import java.util.List;
import java.util.Locale;

/**
 * The staff page of the public status page: the header band wears the mood of the page (the colour the visitors see), the first tab
 * has the incident composer and the incident list, the second the page settings next to a live picture of the public page (rendered by
 * the same code as the real page), the third the public website settings. Markup only. Platform free.
 */
final class StatusAdminPage {
    private static final String PAGE = StatusModule.PAGE;

    private StatusAdminPage() {
    }

    static AdmKit.Role role(Mood mood) {
        return switch (mood) {
            case OPERATIONAL -> AdmKit.Role.OK;
            case DEGRADED -> AdmKit.Role.WARN;
            case MAINTENANCE -> AdmKit.Role.INFO;
            case OUTAGE -> AdmKit.Role.DANGER;
        };
    }

    /** Minutes the server has to have been seen running before a percentage means something. */
    private static final long ENOUGH = 120;

    static String render(Settings set, Snapshot snap, Mood mood, long[] running, boolean auto, List<Incident> incidents, String stripHtml, PublicSite site, FeatureHost host, String base,
            boolean write, boolean admin, String noticeHtml) {
        long open = incidents.stream().filter(i -> i.status().open()).count();
        String url = PublicSite.absolute(host, base);
        StringBuilder b = new StringBuilder(noticeHtml);
        b.append(hero(set, snap, mood, open, url, running));
        b.append(AdmKit.tabs(List.of(new Tab("overview", "monitor_heart", "Overview", (int) open, true), new Tab("page", "tune", "Page and widgets"),
                new Tab("public-website", "public", "Public website")), "overview"));
        b.append(AdmKit.panel("overview", false, overview(incidents, stripHtml, write)));
        b.append(AdmKit.panel("page", true, page(set, auto, host, base, admin)));
        b.append(AdmKit.panel("public-website", true, site == null ? "<div class=\"cm-card\">" + AdmKit.empty("public_off", "The public website is not available", "This server does not run the public website.", "") + "</div>"
                : AdmKit.card("public", "Public website", "The address, port and page paths of every public page (status, forms, reports).",
                PublicSiteUi.urlRows(site) + PublicSiteUi.settingsForm(site, PAGE + "/site", admin))));
        return AdmKit.root("status", role(mood), "data-preview=\"" + PAGE + "/preview\"", b.toString(), "community-status");
    }

    // ------------------------------------------------------------------ hero

    private static String hero(Settings set, Snapshot s, Mood mood, long open, String url, long[] running) {
        String word = switch (mood) {
            case OPERATIONAL -> "All systems running";
            case DEGRADED -> "Running slowly";
            case MAINTENANCE -> "Maintenance";
            case OUTAGE -> "Major outage";
        };
        String icon = switch (mood) {
            case OPERATIONAL -> "check_circle";
            case DEGRADED -> "speed";
            case MAINTENANCE -> "build";
            case OUTAGE -> "error";
        };
        String eyebrow = AdmKit.chip("public", set.enabled() ? "Page is public" : "Page is off", "glass")
                + AdmKit.chip(set.badge() ? "image" : "hide_image", set.badge() ? "Badge is on" : "Badge is off", "glass");
        String lead = set.enabled() ? "This is what visitors see right now: the colour of the page follows the state of the server. Open incidents change it."
                : "The page is switched off. Nobody can see it until the main admin turns it on under Page and widgets.";
        StringBuilder actions = new StringBuilder();
        if (set.enabled()) {
            actions.append(AdmKit.link("solid", "open_in_new", "Open the page", url, "target=\"_blank\" rel=\"noopener noreferrer\""));
            if (url.startsWith("http")) {
                actions.append(AdmKit.button("glass", "content_copy", "Copy link", "type=\"button\" data-m3-copy=\"" + M3.esc(url) + "\""));
            }
        }
        actions.append(AdmKit.button("glass", "campaign", "New incident", "type=\"button\" data-cm-goto=\"overview\" data-cm-focus=\"input[name=title]\""));
        String players = s.players() < 0 ? "-" : s.players() + (s.maxPlayers() > 0 ? " / " + s.maxPlayers() : "");
        String tiles = AdmKit.tiles(AdmKit.tile("timer", running[0] < ENOUGH ? "-" : StatusView.pct(s.uptime24h()).replace("no data yet", "-"), running[0] < ENOUGH ? "Uptime 24 hours: not enough data yet" : "Uptime 24 hours", "", null),
                AdmKit.tile("calendar_month", running[1] < ENOUGH ? "-" : StatusView.pct(s.uptime30d()).replace("no data yet", "-"), running[1] < ENOUGH ? "Uptime 30 days: not enough data yet" : "Uptime 30 days", "", null),
                AdmKit.tile("group", players, "Players online", "", null), AdmKit.tile("report", Long.toString(open), "Open incidents", open > 0 ? "warn" : "ok", null));
        return AdmKit.hero(icon, mood == Mood.OPERATIONAL ? 1 : mood == Mood.DEGRADED ? 5 : mood == Mood.MAINTENANCE ? 7 : 3, eyebrow, AdmKit.word(word), lead, actions.toString(), tiles);
    }

    // ------------------------------------------------------------------ overview

    private static String overview(List<Incident> incidents, String stripHtml, boolean write) {
        String left = AdmKit.card("campaign", "New incident", "Visitors read the title and the text on the public page.", composer(write))
                + AdmKit.card("insights", "Uptime", "Every minute the server runs counts. Incidents and maintenance show on their day.", stripHtml);
        return "<div class=\"cm-grid\"><div class=\"cm-col\">" + left + "</div><div class=\"cm-col\">"
                + AdmKit.card("report", "Incidents", "Automatic ones appear when the server restarts, goes into maintenance or was unavailable.", incidentList(incidents, write)) + "</div></div>";
    }

    private static String composer(boolean write) {
        if (!write) {
            return "<div class=\"cm-ro\"><span class=\"mi\">lock</span>You need the permission dash.web.status.write to write incidents.</div>";
        }
        return AdminUi.formOpen(PAGE + "/incident") + AdminUi.input("title", "Title", "", Incidents.MAX_TITLE, false) + AdmKit.help("Shown to the public.")
                + AdminUi.area("text", "Text", "", Incidents.MAX_TEXT, 3, false) + AdmKit.help("Shown to the public.")
                + "<div class=\"cm-lbl\">Impact</div>" + impact("impact", "minor")
                + "<div>" + AdmKit.button("filled", "campaign", "Publish incident", null) + "</div></form>";
    }

    private static String impact(String name, String current) {
        String[][] options = {{"none", "info", "Information"}, {"minor", "warning", "Minor"}, {"major", "error", "Major"}, {"maintenance", "build", "Maintenance"}};
        StringBuilder b = new StringBuilder("<div class=\"cm-impact\" role=\"radiogroup\">");
        for (String[] o : options) {
            b.append("<label data-impact=\"").append(o[0]).append("\"><input type=\"radio\" name=\"").append(name).append("\" value=\"").append(o[0]).append("\"").append(o[0].equals(current) ? " checked" : "")
                    .append("><span><span class=\"mi\" aria-hidden=\"true\">").append(o[1]).append("</span>").append(M3.esc(o[2])).append("</span></label>");
        }
        return b.append("</div>").toString();
    }

    private static String incidentList(List<Incident> all, boolean write) {
        if (all.isEmpty()) {
            return AdmKit.empty("check_circle", "No incidents", "Nothing happened lately. Automatic incidents show up here when the server restarts, goes into maintenance or was unavailable.", "");
        }
        StringBuilder b = new StringBuilder("<div class=\"cm-incs\">");
        int shown = 0;
        for (Incident i : all) {
            if (shown++ >= 40) {
                break;
            }
            String impactTone = switch (i.impact()) {
                case MAJOR -> "err";
                case MINOR -> "warn";
                case MAINTENANCE -> "tertiary";
                default -> "";
            };
            b.append("<details class=\"cm-inc\" data-impact=\"").append(i.impact().name().toLowerCase(Locale.ROOT)).append("\"").append(i.status().open() ? " open" : "").append("><summary>")
                    .append("<span class=\"dot\"></span><span class=\"t\"><b>").append(M3.esc(i.title())).append("</b><small>").append(AdmKit.time(i.createdAt()))
                    .append(i.resolvedAt() > 0 ? " - resolved " + M3.esc(AdminUi.stamp(i.resolvedAt())) : "").append("</small></span>")
                    .append(i.status().open() ? AdmKit.chip("pending", StatusView.statusLabel(i.status()), impactTone.isEmpty() ? "warn" : impactTone) : AdmKit.chip("check_circle", "Resolved", "ok"))
                    .append(i.auto() ? AdmKit.chip("smart_toy", "Automatic", "") : "").append("<span class=\"mi chev\" aria-hidden=\"true\">expand_more</span></summary><div class=\"body\">");
            if (!write) {
                b.append("<div class=\"cm-ans\">").append(AdmKit.linkify(i.text())).append("</div>");
            } else {
                b.append(AdminUi.formOpen(PAGE + "/incident-save")).append(M3.hidden("id", i.id()))
                        .append(M3.field("Title", "<input name=\"title\" maxlength=\"" + Incidents.MAX_TITLE + "\" value=\"" + M3.esc(i.title()) + "\" autocomplete=\"off\">", "var(--scl)"))
                        .append(M3.field("Text", "<textarea name=\"text\" maxlength=\"" + Incidents.MAX_TEXT + "\" rows=\"3\">" + M3.esc(i.text()) + "</textarea>", "var(--scl)"))
                        .append("<div class=\"cm-lbl\">Status</div>").append(AdmKit.segs("status", new String[][] {{"investigating", "Investigating"}, {"identified", "Identified"},
                                {"monitoring", "Monitoring"}, {"resolved", "Resolved"}}, i.status().name().toLowerCase(Locale.ROOT), false))
                        .append("<div class=\"cm-lbl\">Impact</div>").append(impact("impact", i.impact().name().toLowerCase(Locale.ROOT)))
                        .append("<div style=\"display:flex;gap:8px;flex-wrap:wrap\">").append(AdmKit.button("filled", "save", "Save", null))
                        .append(i.status().open() ? AdmKit.button("tonal", "task_alt", "Resolve", "formaction=\"" + PAGE + "/incident-resolve\"") : "")
                        .append(AdmKit.button("text", "delete", "Delete", "formaction=\"" + PAGE + "/incident-delete\" " + M3.confirm("delete", "Delete this incident?", "It disappears from the public page.", "Delete", true)))
                        .append("</div></form>");
            }
            b.append("</div></details>");
        }
        return b.append("</div>").toString();
    }

    // ------------------------------------------------------------------ page settings with the live picture

    private static String page(Settings set, boolean auto, FeatureHost host, String base, boolean admin) {
        boolean dis = !admin;
        String left = AdmKit.card("monitor_heart", "The page", "Visible to everybody, no sign-in. It never shows player names, addresses or versions.",
                AdmKit.switchRow("enabled", "public", "Show the public status page", "Also as JSON and, if you like, as a badge.", set.enabled(), dis)
                        + AdminUi.input("name", "Name shown on the page", set.name(), 60, dis))
                + AdmKit.card("widgets", "Widgets", "Everything is opt-in.",
                AdmKit.switchRow("w_players", "group", "Number of players online", null, set.players(), dis)
                        + AdmKit.switchRow("w_max", "groups", "... and the maximum", null, set.maxPlayers(), dis)
                        + AdmKit.switchRow("w_tps", "speed", "Performance band", "Smooth, slightly slow or lagging.", set.tps(), dis)
                        + AdmKit.switchRow("w_tpsn", "pin", "... with the TPS number", null, set.tpsNumbers(), dis)
                        + AdmKit.switchRow("w_uptime", "timer", "Uptime over 24 hours, 7 and 30 days", null, set.uptime(), dis)
                        + AdmKit.switchRow("w_incidents", "report", "Incidents", null, set.incidents(), dis)
                        + AdmKit.switchRow("w_maintenance", "build", "Maintenance mode and the next planned restart", null, set.maintenance(), dis)
                        + AdmKit.switchRow("w_badge", "image", "Embeddable badge (SVG)", "For your website or your Discord.", set.badge(), dis))
                + AdmKit.card("auto_mode", "Incidents", "How incidents are made and how long they stay.",
                AdmKit.switchRow("auto", "smart_toy", "Create incidents automatically", "Restart, maintenance, outage and Autopilot.", auto, dis)
                        + "<div class=\"cm-fieldrow\">" + AdmKit.cell(AdminUi.input("keep_days", "Keep resolved (days)", Integer.toString(set.keepDays()), 3, dis), "Resolved incidents stay on the page for this many days.") + "</div>");
        String frame = "<div class=\"cm-pv\" data-cm-preview><div class=\"cm-pv-bar\">"
                + "<div class=\"cm-rchips\" data-cm-pv-group=\"mood\">" + pv("mood", "live", "Live", true) + pv("mood", "operational", "Running", false) + pv("mood", "degraded", "Slow", false)
                + pv("mood", "maintenance", "Maintenance", false) + pv("mood", "outage", "Outage", false) + "</div>"
                + "<div class=\"cm-rchips\" data-cm-pv-group=\"theme\">" + pv("theme", "dark", "Dark", true) + pv("theme", "light", "Light", false) + "</div>"
                + "<div class=\"cm-rchips\" data-cm-pv-group=\"device\">" + pv("device", "desktop", "Desktop", true) + pv("device", "mobile", "Phone", false) + "</div></div>"
                + "<div class=\"cm-pv-note\" data-cm-pv-note hidden><span class=\"mi\">info</span><span>The moods show an example incident. Nothing is published.</span></div>"
                + "<div class=\"cm-pv-stage\" data-cm-pv-stage><iframe title=\"Preview of the public status page\" sandbox=\"allow-same-origin\" data-cm-pv-frame loading=\"lazy\"></iframe>"
                + "<div class=\"cm-pv-busy\" data-cm-pv-busy aria-hidden=\"true\"></div></div></div>";
        String right = AdmKit.card("visibility", "Live picture", "The real page, drawn with the settings on this form. Unsaved changes show up here at once.", frame);
        return "<form class=\"cm-form\" data-cm-form action=\"" + PAGE + "/settings\" method=\"post\"><div class=\"cm-grid cm-grid-wide\"><div class=\"cm-col\">" + left + "</div><div class=\"cm-col cm-sticky\">"
                + right + "</div></div>" + AdmKit.saveBar(admin) + "</form>";
    }

    private static String pv(String group, String value, String label, boolean on) {
        return "<button type=\"button\" class=\"cm-rchip\" data-cm-pv=\"" + group + "\" data-value=\"" + value + "\" aria-pressed=\"" + on + "\"><span>" + M3.esc(label) + "</span></button>";
    }
}
