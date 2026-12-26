package dash.community;

import dash.feature.FeatureHost;
import dash.feature.FeatureModule;
import dash.feature.FeatureRequest;
import dash.feature.FeatureResponse;
import dash.web.M3;

import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/**
 * "Cooldowns &amp; limits": one settings tab (plugin settings) that lists every abuse limit of the public forms and the in-game
 * report command ({@link Cooldowns}) and saves them. Changes apply at once. Values are clamped, so the protection cannot be
 * switched off by a typo; the only limit that may be 0 is the in-game report cooldown, and the page warns about it. Saving
 * needs {@code dash.web.pluginsettings.write}, goes through the host's CSRF check and is audited. Platform free.
 */
public final class CooldownsModule implements FeatureModule {
    public static final String ID = "cooldowns";
    public static final String PERMISSION = "dash.web.pluginsettings.write";
    static final String SAVE = "/cooldowns/save";
    static final String TAB = "feature-" + ID + "-limits";

    private volatile FeatureHost host;

    @Override
    public String id() {
        return ID;
    }

    @Override
    public String displayName() {
        return "Cooldowns & limits";
    }

    @Override
    public void onEnable(FeatureHost host) {
        this.host = host;
        Cooldowns.load(host);
    }

    @Override
    public void onDisable() {
        Cooldowns.reset();
    }

    @Override
    public List<Route> routes() {
        return List.of(Route.post(SAVE, PERMISSION, this::save));
    }

    @Override
    public List<SettingsSection> settingsSections() {
        return List.of(new SettingsSection("limits", "Cooldowns & limits", "timer", PERMISSION, this::form));
    }

    String form() {
        StringBuilder b = new StringBuilder();
        b.append("<div class=\"cm-note\"><span class=\"mi\">info</span><span>How often players and visitors may use the forms and commands. Changes apply at once. "
                + "The values are kept within safe bounds so the protection cannot be switched off by mistake.</span></div>");
        StringBuilder cards = new StringBuilder();
        StringBuilder rows = new StringBuilder();
        String group = "";
        for (Cooldowns.Limit l : Cooldowns.LIMITS) {
            if (!l.group().equals(group)) {
                if (!group.isEmpty()) {
                    cards.append("<div class=\"cm-col\">").append(AdmKit.card("In game".equals(group) ? "sports_esports" : "public", group, "In game".equals(group) ? "Commands players type in the game chat." : "Forms visitors fill in on the public website.", rows.toString())).append("</div>");
                    rows.setLength(0);
                }
                group = l.group();
            }
            rows.append(row(l));
        }
        if (!group.isEmpty()) {
            cards.append("<div class=\"cm-col\">").append(AdmKit.card("In game".equals(group) ? "sports_esports" : "public", group, "In game".equals(group) ? "Commands players type in the game chat." : "Forms visitors fill in on the public website.", rows.toString())).append("</div>");
        }
        b.append("<div class=\"cm-grid\">").append(cards).append("</div>");
        b.append("<div class=\"cm-note\"><span class=\"mi\">shield</span><span>0 minutes is only allowed for the in-game cooldown and switches it off. Staff actions in the panel are not limited here.</span></div>");
        String body = "<form class=\"cm-form\" data-cm-form action=\"" + SAVE + "\" method=\"post\">" + b + AdmKit.saveBar(true) + "</form>";
        return AdmKit.root("cooldowns", AdmKit.Role.PRIMARY, null, body, "community-cooldowns");
    }

    private static String row(Cooldowns.Limit l) {
        String icon = l.id().contains("appeal") ? "gavel" : l.id().contains("apply") ? "how_to_reg" : l.id().contains("report") && l.group().startsWith("Public") ? "flag" : l.id().contains("ticket") && l.group().startsWith("Public") ? "support_agent"
                : l.id().contains("staff") ? "admin_panel_settings" : "forum";
        long window = Cooldowns.windowMinutes(l.id());
        StringBuilder b = new StringBuilder("<div class=\"cm-limit\" data-cm-limit data-count=\"" + l.countEditable() + "\"><span class=\"ico\"><span class=\"mi\" aria-hidden=\"true\">" + icon + "</span></span>"
                + "<div class=\"txt\"><b>" + M3.esc(l.label()) + "</b><small data-cm-human></small></div><div class=\"ctl\">");
        if (l.countEditable()) {
            b.append("<label class=\"num\"><span>At most</span><input type=\"number\" name=\"" + l.id() + ".max\" min=\"" + l.minMax() + "\" max=\"" + l.maxMax() + "\" value=\"" + Cooldowns.max(l.id()) + "\"></label>");
        }
        b.append("<label class=\"num\"><span>" + (l.countEditable() ? "Per minutes" : "Wait minutes") + "</span><input type=\"number\" name=\"" + l.id() + ".window\" min=\"" + l.minWindow() + "\" max=\"" + l.maxWindow()
                + "\" value=\"" + window + "\"></label></div><div class=\"presets\">");
        for (long m : new long[] {5, 15, 60, 360, 1440}) {
            if (m >= l.minWindow() && m <= l.maxWindow()) {
                b.append("<button type=\"button\" class=\"cm-rchip\" data-cm-window=\"" + m + "\" aria-pressed=\"" + (m == window) + "\"><span>" + (m < 60 ? m + " min" : m < 1440 ? m / 60 + " h" : "1 day") + "</span></button>");
            }
        }
        b.append("</div>");
        if (l.minWindow() == 0) {
            b.append("<div class=\"cm-limit-warn\" data-cm-off hidden><span class=\"mi\">warning</span>The cooldown is off: every player can open new report links without waiting.</div>");
        }
        return b.append("</div>").toString();
    }

    private FeatureResponse save(FeatureRequest r) {
        FeatureHost h = host;
        List<String> warnings = new ArrayList<>();
        Map<String, long[]> values = Cooldowns.parse(r.formParams(), warnings);
        StringBuilder audit = new StringBuilder();
        for (Map.Entry<String, long[]> e : values.entrySet()) {
            h.configSet(Cooldowns.PREFIX + e.getKey() + ".max", e.getValue()[0]);
            h.configSet(Cooldowns.PREFIX + e.getKey() + ".window-minutes", e.getValue()[1]);
            audit.append(audit.length() == 0 ? "" : " ").append(e.getKey()).append('=').append(e.getValue()[0]).append('/').append(e.getValue()[1]).append("m");
        }
        Cooldowns.load(h);
        h.audit("COOLDOWNS_CHANGED", audit.toString(), r.user(), r.clientIp());
        String text = "Limits saved." + (warnings.isEmpty() ? "" : " Note: " + String.join(" ", warnings));
        return FeatureResponse.redirect("/plugin-settings?msg=" + URLEncoder.encode(text, StandardCharsets.UTF_8) + "#" + TAB);
    }

    @Override
    public List<String> translations() {
        return CommunityTexts.with(List.of("Cooldowns & limits", "How often players and visitors may use the forms and commands. Changes apply at once. The values are kept within safe bounds so the protection cannot be switched off by mistake.",
                "In game", "Public website", "One at a time", "Save limits", "Limits saved.",
                "The cooldown is off: every player can open new report links without waiting.",
                "0 minutes is only allowed for the in-game cooldown and switches it off. Staff actions in the panel are not limited here.",
                "/dash ticket and /dash report per player", "Support tickets per address", "Player reports (one-time report links) per address",
                "Whitelist applications per address", "Whitelist applications per player name", "Ban appeals per address", "Ban appeals per player name"));
    }
}
