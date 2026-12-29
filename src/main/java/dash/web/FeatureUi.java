package dash.web;

import dash.feature.FeatureModule;
import dash.feature.FeatureRegistry;

import java.util.ArrayList;
import java.util.List;

/**
 * The three places where feature modules appear in the panel's own pages: navigation entries (plus badge), Dashboard
 * cards and settings tabs. Identical in Dash, ForgeDash and FabricDash; the page classes only call one method each, so a
 * new module never touches them. Everything a module supplies is escaped here or comes from a supplier that is guarded
 * by the registry (a throwing supplier turns into a calm placeholder and marks the module degraded).
 */
public final class FeatureUi {
    private FeatureUi() {
    }

    private static final String UNAVAILABLE = "<div style=\"color:var(--onv);font-size:14px\">This section is temporarily unavailable.</div>";

    /** Navigation rows in {@code HtmlTemplate}'s array format {icon, label, path, permission, group, rail}; already escaped. */
    public static List<String[]> navItems() {
        List<String[]> out = new ArrayList<>();
        for (FeatureRegistry.NavBinding binding : FeatureRegistry.current().navItems()) {
            FeatureModule.NavItem item = binding.item();
            if (!HtmlTemplate.can(item.permission())) {
                continue;
            }
            out.add(new String[] { M3.esc(item.icon()), M3.esc(item.title()), M3.esc(item.path()), item.permission(),
                    item.group(), item.rail() ? "1" : "0" });
        }
        if (HtmlTemplate.can(dash.modules.ModulesModule.READ)) {
            if (dash.modules.ModulesModule.builderFor(HtmlTemplate.currentUiUser())) {
                out.add(new String[] { "route", "Module builder", dash.modules.ModulesModule.PAGE + "/blocks", dash.modules.ModulesModule.MANAGE, "Modules", "0" });
            }
            for (String[] module : dash.modules.ModulesModule.sidebar()) {
                out.add(new String[] { M3.esc(module[0]), "<span translate=\"no\" data-i18n-skip>" + M3.esc(module[1]) + "</span>", M3.esc(module[2]), dash.modules.ModulesModule.READ, "Modules", "0" });
            }
        }
        return out;
    }

    /** Badge markup for the nav entry at {@code path} (a count of zero or less gives nothing). */
    public static String navBadge(String path) {
        if (path == null) {
            return "";
        }
        FeatureRegistry registry = FeatureRegistry.current();
        for (FeatureRegistry.NavBinding binding : registry.navItems()) {
            FeatureModule.NavItem item = binding.item();
            if (item.badge() == null || !path.equals(item.path())) {
                continue;
            }
            int count = registry.safeBadge(binding.entry(), item.badge());
            if (count <= 0) {
                return "";
            }
            return "<span class=\"m3-ap-badge\" role=\"img\" aria-label=\"" + (count == 1 ? "1 item needs attention"
                    : count + " items need attention") + "\">" + (count > 9 ? "9+" : Integer.toString(count)) + "</span>";
        }
        return "";
    }

    /** The cards of all serving modules the user may see as one wrapping row; empty when there are none. */
    public static String dashboardCards() {
        FeatureRegistry registry = FeatureRegistry.current();
        StringBuilder cards = new StringBuilder();
        for (FeatureRegistry.CardBinding binding : registry.dashboardCards()) {
            FeatureModule.DashboardCard card = binding.card();
            if (!HtmlTemplate.can(card.permission())) {
                continue;
            }
            String body = registry.safeHtml(binding.entry(), "dashboard card " + card.id(), card.html(), UNAVAILABLE);
            if (body == null || body.isBlank()) {
                continue; // a card with nothing to say (for example the public website card once it is set up and off) is not drawn
            }
            cards.append("<div data-feature-card=\"").append(M3.esc(binding.entry().id())).append('/').append(M3.esc(card.id()))
                    .append("\" style=\"flex:1 1 360px;min-width:0;display:flex;flex-direction:column\">")
                    .append(M3.section(M3.esc(icon(card.icon())), M3.esc(card.title()), null, body)).append("</div>");
        }
        if (cards.length() == 0) {
            return "";
        }
        return "<div style=\"display:flex;flex-wrap:wrap;gap:16px;align-items:stretch\">" + cards + "</div>";
    }

    /** The notices of all serving modules the user may see, for the top of every page; empty when there are none. */
    public static String banners() {
        FeatureRegistry registry = FeatureRegistry.current();
        StringBuilder out = new StringBuilder();
        for (FeatureRegistry.BannerBinding binding : registry.banners()) {
            FeatureModule.PanelBanner banner = binding.banner();
            if (!HtmlTemplate.can(banner.permission())) {
                continue;
            }
            String text = registry.safeHtml(binding.entry(), "banner " + banner.id(), banner.html(), "");
            if (text == null || text.isBlank()) {
                continue;
            }
            String tone = banner.tone() == null ? "info" : banner.tone().replaceAll("[^a-z]", "");
            out.append("<div data-feature-banner=\"").append(M3.esc(binding.entry().id())).append('/').append(M3.esc(banner.id())).append("\">")
                    .append(M3.banner(icon(banner.icon()), text, tone)).append("</div>");
        }
        return out.length() == 0 ? "" : "<div style=\"display:flex;flex-direction:column;gap:8px;margin-bottom:16px\">" + out + "</div>";
    }

    /** {@code base} plus one tab per settings section the user may see: {id, icon, title}. */
    public static String[][] settingsTabs(String[][] base) {
        List<String[]> tabs = new ArrayList<>(List.of(base));
        for (FeatureRegistry.SectionBinding binding : FeatureRegistry.current().settingsSections()) {
            FeatureModule.SettingsSection section = binding.section();
            if (HtmlTemplate.can(section.permission())) {
                tabs.add(new String[] { panelId(binding), icon(section.icon()), M3.esc(section.title()) });
            }
        }
        return tabs.toArray(new String[0][]);
    }

    /** The hidden panels that belong to {@link #settingsTabs}; placed outside the core form (modules bring their own forms). */
    public static String settingsPanels() {
        FeatureRegistry registry = FeatureRegistry.current();
        StringBuilder out = new StringBuilder();
        for (FeatureRegistry.SectionBinding binding : registry.settingsSections()) {
            FeatureModule.SettingsSection section = binding.section();
            if (!HtmlTemplate.can(section.permission())) {
                continue;
            }
            String body = registry.safeHtml(binding.entry(), "settings section " + section.id(), section.html(), UNAVAILABLE);
            out.append("<div data-ps-panel=\"").append(panelId(binding)).append("\" hidden>")
                    .append(M3.section(M3.esc(icon(section.icon())), M3.esc(section.title()), null, body)).append("</div>");
        }
        return out.toString();
    }

    private static String panelId(FeatureRegistry.SectionBinding binding) {
        return "feature-" + binding.entry().id() + "-" + binding.section().id();
    }

    private static String icon(String icon) {
        return icon == null || icon.isBlank() ? "extension" : icon.replaceAll("[^a-z0-9_]", "");
    }
}
