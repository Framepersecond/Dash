package dash.web;

import dash.Dash;
import dash.FeatureFlags;
import dash.GithubUpdater;
import dash.data.PlayerDataManager;
import org.bukkit.Bukkit;
import org.bukkit.entity.Player;
import org.bukkit.plugin.Plugin;

import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * Material 3 Expressive app shell (navigation rail/drawer, header with search and live status strip,
 * quick actions, snackbar/dialog hosts) shared by every page. Layout and motion follow the
 * "Dash M3 Expressive v2" design.
 */
public class HtmlTemplate {

    /** icon, label, path, permission, group, shown-in-rail. Drawer order follows the design's NAV list. */
    private static final String[][] NAV_ITEMS = {
            { "home", "Dashboard", "/", "dash.web.stats.read", "Operate", "1" },
            { "neurology", "Intelligence", "/intelligence", "dash.web.intelligence.read", "Operate", "1" },
            { "terminal", "Console", "/console", "dash.web.console.read", "Operate", "1" },
            { "query_stats", "Graphs", "/graphs", "dash.web.stats.read", "Operate", "1" },
            { "shield", "Guardian", "/guardian", "dash.web.guardian.read", "Operate", "1" },
            { "group", "Players", "/players", "dash.web.players.read", "Community", "1" },
            { "support_agent", "Tickets", "/staff", "dash.web.stats.read", "Community", "0" },
            { "campaign", "Notifications", "/notifications", "dash.web.pluginsettings.read", "Community", "0" },
            { "folder", "Files", "/files", "dash.web.files.read", "Server", "1" },
            { "extension", "Plugins", "/plugins", "dash.web.plugins.read", "Server", "1" },
            { "settings", "Minecraft Settings", "/settings", "dash.web.settings.read", "Server", "1", "Settings" },
            { "stethoscope", "Maintenance", "/maintenance", "dash.web.settings.read", "Server", "0" },
            { "schedule", "Tasks", "/scheduled-tasks", "dash.web.tasks.read", "Server", "0" },
            { "system_update", "Updates", "/updates", "dash.web.settings.read", "Server", "0" },
            { "manage_accounts", "Users", "/users", "dash.web.users.manage", "Admin", "0" },
            { "menu_book", "Permissions", "/permissions", "dash.web.users.manage", "Admin", "0" },
            { "tune", "Plugin Settings", "/plugin-settings", "dash.web.pluginsettings.read", "Admin", "0" },
            { "receipt_long", "Audit Log", "/audit", "dash.web.audit.read", "Admin", "0" }
    };
    private static final String[] NAV_GROUPS = { "Operate", "Community", "Server", "Admin" };

    /** Platform words used in shared page copy. */
    public static final String PLUGIN_WORD = "Plugin";
    public static final String PLUGINS_WORD = "Plugins";

    private static final ThreadLocal<Set<String>> UI_PERMISSIONS = ThreadLocal.withInitial(Set::of);
    private static final ThreadLocal<Boolean> UI_BRIDGE_USER = ThreadLocal.withInitial(() -> false);
    private static final ThreadLocal<String> UI_BRIDGE_MASTER_URL = ThreadLocal.withInitial(() -> "");
    private static final ThreadLocal<String> UI_LANGUAGE = ThreadLocal.withInitial(() -> I18n.DEFAULT_LANGUAGE);
    private static final ThreadLocal<String> UI_USER = ThreadLocal.withInitial(() -> "");

    /** Header/route overrides for pages that are not top-level (player profile, editors). */
    public record Header(String route, String title, String crumb, String backHref) {
    }

    public static void setUiPermissions(Set<String> permissions) {
        UI_PERMISSIONS.set(permissions == null ? Set.of() : permissions);
    }

    public static void clearUiPermissions() {
        UI_PERMISSIONS.remove();
    }

    public static void setBridgeContext(boolean bridgeUser, String bridgeMasterUrl) {
        UI_BRIDGE_USER.set(bridgeUser);
        UI_BRIDGE_MASTER_URL.set(bridgeMasterUrl == null ? "" : bridgeMasterUrl.trim());
    }

    public static void clearBridgeContext() {
        UI_BRIDGE_USER.remove();
        UI_BRIDGE_MASTER_URL.remove();
    }

    private static final ThreadLocal<String> UI_LANGUAGE_PREF = ThreadLocal.withInitial(() -> I18n.AUTO);

    /** The language preference as saved (may be "auto"), as opposed to the resolved language. */
    public static void setUiLanguagePreference(String pref) {
        UI_LANGUAGE_PREF.set(I18n.normalizePreference(pref));
    }

    public static String currentUiLanguagePreference() {
        return UI_LANGUAGE_PREF.get();
    }

    public static void setUiLanguage(String code) {
        UI_LANGUAGE.set(I18n.normalize(code));
    }

    public static void clearUiLanguage() {
        UI_LANGUAGE.remove();
        UI_LANGUAGE_PREF.remove();
    }

    public static String currentUiLanguage() {
        return UI_LANGUAGE.get();
    }

    public static void setUiUser(String username) {
        UI_USER.set(username == null ? "" : username.trim());
    }

    public static void clearUiUser() {
        UI_USER.remove();
    }

    public static String currentUiUser() {
        return UI_USER.get();
    }

    public static boolean can(String permission) {
        if (permission == null || permission.isBlank()) {
            return true;
        }
        Set<String> grants = UI_PERMISSIONS.get();
        if (grants.contains("*") || grants.contains("dash.web.*")) {
            return true;
        }
        if (grants.contains(permission)) {
            return true;
        }
        for (String grant : grants) {
            if (grant.endsWith(".*")) {
                String prefix = grant.substring(0, grant.length() - 1);
                if (permission.startsWith(prefix)) {
                    return true;
                }
            }
        }
        return false;
    }

    // ------------------------------------------------------------------ platform facts

    /** Server software chip on the dashboard hero, e.g. "Paper 1.21.3". */
    public static String platformLabel() {
        try {
            return Bukkit.getName() + " " + dash.Compat.minecraftVersion();
        } catch (Throwable ignored) {
            return "Minecraft";
        }
    }

    public static String dashVersion() {
        try {
            Plugin plugin = Dash.getInstance();
            return plugin == null ? "" : plugin.getDescription().getVersion();
        } catch (Throwable ignored) {
            return "";
        }
    }

    /** Short server name for the dashboard crumb and the boot splash (first MOTD line, codes stripped). */
    public static String serverLabel() {
        try {
            String motd = M3.stripFormatting(Bukkit.getMotd()).replace("\r", "");
            int nl = motd.indexOf('\n');
            if (nl >= 0) {
                motd = motd.substring(0, nl);
            }
            motd = motd.trim();
            if (motd.length() > 40) {
                motd = motd.substring(0, 40).trim() + "…";
            }
            return motd.isEmpty() ? "Minecraft server" : motd;
        } catch (Throwable ignored) {
            return "Minecraft server";
        }
    }

    /** Address players use to join (config server-ip, then the bound IP, then localhost). */
    public static String serverAddress() {
        String host = "";
        try {
            Dash plugin = Dash.getInstance();
            if (plugin != null) {
                host = plugin.getConfig().getString("server-ip", "");
            }
            if (host == null || host.isBlank()) {
                host = Bukkit.getIp();
            }
        } catch (Throwable ignored) {
        }
        if (host == null || host.isBlank()) {
            host = "localhost";
        }
        int port = 25565;
        try {
            port = Bukkit.getPort();
        } catch (Throwable ignored) {
        }
        return port == 25565 ? host.trim() : host.trim() + ":" + port;
    }

    public static int maxPlayers() {
        try {
            return Bukkit.getMaxPlayers();
        } catch (Throwable ignored) {
            return 0;
        }
    }

    private static boolean isUpdateAvailableForBadge() {
        try {
            GithubUpdater updater = Dash.getGithubUpdater();
            // Cache only: a page render must never wait for the network.
            return updater != null && updater.isEnabled() && updater.isUpdateAvailableCached();
        } catch (Exception ignored) {
            return false;
        }
    }

    /** Search index: online + recently seen players. */
    private static void appendPlayersIndex(StringBuilder json) {
        Set<String> seen = new HashSet<>();
        boolean first = true;
        json.append("\"players\":[");
        try {
            for (Player p : Bukkit.getOnlinePlayers()) {
                if (!seen.add(p.getName().toLowerCase(Locale.ROOT))) {
                    continue;
                }
                json.append(first ? "" : ",").append("{\"name\":").append(M3.json(p.getName())).append(",\"online\":true}");
                first = false;
            }
            PlayerDataManager pdm = Dash.getPlayerDataManager();
            if (pdm != null) {
                SimpleDateFormat fmt = new SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.ROOT);
                for (PlayerDataManager.PlayerInfo info : pdm.getAllPlayers(120, 0)) {
                    if (info.name() == null || !seen.add(info.name().toLowerCase(Locale.ROOT))) {
                        continue;
                    }
                    json.append(first ? "" : ",").append("{\"name\":").append(M3.json(info.name()))
                            .append(",\"online\":false,\"last\":").append(M3.json(fmt.format(new Date(info.lastJoin())))).append('}');
                    first = false;
                }
            }
        } catch (Throwable ignored) {
        }
        json.append(']');
    }

    /** Search index: installed plugins. */
    private static void appendPluginsIndex(StringBuilder json) {
        json.append("\"plugins\":[");
        try {
            boolean first = true;
            for (Plugin plugin : Bukkit.getPluginManager().getPlugins()) {
                json.append(first ? "" : ",").append("{\"name\":").append(M3.json(plugin.getName()))
                        .append(",\"version\":").append(M3.json(plugin.getDescription().getVersion())).append('}');
                first = false;
            }
        } catch (Throwable ignored) {
        }
        json.append(']');
    }

    // ------------------------------------------------------------------ navigation

    private static List<String[]> visibleNav() {
        List<String[]> items = new ArrayList<>();
        for (String[] item : NAV_ITEMS) {
            String path = item[2];
            if (!FeatureFlags.pageVisibleForSetupProfile(path)) continue;
            String feature = FeatureFlags.featureForPath(path);
            if (feature != null && !FeatureFlags.enabled(feature)) continue;
            if (!can(item[3])) continue;
            items.add(item);
        }
        // Feature modules (dash.feature) add their own entries after the built-in ones.
        items.addAll(FeatureUi.navItems());
        return items;
    }

    /** Autopilot count (pending approvals plus open findings) on the Intelligence entry; empty for every other entry. */
    private static String navBadge(String path) {
        return "/intelligence".equals(path) ? AutopilotUi.navBadge() : "/staff".equals(path) ? StaffPage.attentionBadge() : FeatureUi.navBadge(path);
    }

    private static boolean navActive(String itemPath, String currentPath) {
        if (currentPath == null) {
            return false;
        }
        if ("/".equals(itemPath)) {
            return "/".equals(currentPath);
        }
        if ("/plugins".equals(itemPath) && "/plugin-browser".equals(currentPath)) {
            return true;
        }
        return currentPath.equals(itemPath) || currentPath.startsWith(itemPath + "/");
    }

    private static String rail(List<String[]> nav, String currentPath, boolean hasFab) {
        StringBuilder html = new StringBuilder("<nav id=\"m3-rail\" aria-label=\"Primary\">");
        html.append("<button type=\"button\" data-m3-act=\"nav\" aria-label=\"Open navigation\" style=\"flex:none;width:48px;height:48px;border-radius:24px;border:0;background:transparent;color:var(--onv);display:grid;place-items:center;cursor:pointer\" style-hover=\"background:var(--sch)\"><span class=\"material-symbols-rounded\">menu</span></button>");
        if (hasFab) {
            html.append("<button type=\"button\" data-m3-act=\"fab\" aria-label=\"Quick actions\" style=\"flex:none;width:56px;height:56px;border-radius:16px;border:0;background:var(--pc);color:var(--opc);display:grid;place-items:center;cursor:pointer;margin:4px 0 16px;box-shadow:0 1px 3px rgba(0,0,0,.25)\" style-hover=\"border-radius:28px\"><span class=\"material-symbols-rounded\" data-m3-fab-icon style=\"font-variation-settings:'FILL' 1;transform:rotate(0deg);transition:transform .5s cubic-bezier(.34,1.56,.64,1)\">bolt</span></button>");
        } else {
            html.append("<div style=\"height:16px;flex:none\"></div>");
        }
        for (String[] item : nav) {
            boolean inRail = "1".equals(item[5]);
            boolean active = navActive(item[2], currentPath);
            html.append("<a href=\"").append(item[2]).append("\" data-m3-nav=\"").append(item[2]).append("\"").append(inRail ? "" : " data-m3-rail-extra").append(" class=\"m3b m3-rail-item")
                    .append(active ? " is-active" : "").append("\" title=\"").append(item[1]).append("\"")
                    .append(active ? " aria-current=\"page\"" : "").append("><span class=\"m3-ind\"><span class=\"material-symbols-rounded\">")
                    .append(item[0]).append("</span>").append(navBadge(item[2])).append("</span><span class=\"m3-lbl\">").append(item.length > 6 ? item[6] : item[1]).append("</span></a>");
        }
        if (Boolean.TRUE.equals(UI_BRIDGE_USER.get())) {
            html.append("<a href=\"").append(M3.esc(neoDashHref())).append("\" data-m3-full title=\"Back to NeoDash\" class=\"m3b\" style=\"margin-top:auto;width:48px;height:48px;border-radius:24px;border:0;background:transparent;color:var(--onv);display:grid;place-items:center;cursor:pointer;flex:none\" style-hover=\"background:var(--sch)\"><span class=\"material-symbols-rounded\">arrow_back</span></a>");
        }
        html.append("<form action=\"/action\" method=\"post\" data-m3-full style=\"")
                .append(Boolean.TRUE.equals(UI_BRIDGE_USER.get()) ? "" : "margin-top:auto;")
                .append("flex:none;margin-bottom:0\"><input type=\"hidden\" name=\"action\" value=\"logout\"><button type=\"submit\" title=\"Logout\" aria-label=\"Logout\" style=\"width:48px;height:48px;border-radius:24px;border:0;background:transparent;color:var(--onv);display:grid;place-items:center;cursor:pointer;flex:none\" style-hover=\"background:var(--ec);color:var(--oec)\"><span class=\"material-symbols-rounded\">logout</span></button></form>");
        return html.append("</nav>").toString();
    }

    private static String drawer(List<String[]> nav, String currentPath, boolean hasFab) {
        StringBuilder html = new StringBuilder("<nav id=\"m3-drawer\" aria-label=\"Navigation\">");
        html.append("<div style=\"display:flex;align-items:center;gap:8px;padding:0 4px 0 12px;height:48px;flex:none\">")
                .append(M3.shapeIcon(0, 32, "var(--p)", "var(--op)", "dashboard", 18, true))
                .append("<span style=\"font-size:22px;font-weight:750;font-variation-settings:'wdth' 125;letter-spacing:-.3px;flex:1\">Dash</span>")
                .append("<button type=\"button\" data-m3-act=\"nav\" aria-label=\"Collapse navigation\" style=\"width:48px;height:48px;border-radius:24px;border:0;background:transparent;color:var(--onv);display:grid;place-items:center;cursor:pointer\" style-hover=\"background:var(--sch)\"><span class=\"material-symbols-rounded\">menu_open</span></button></div>");
        html.append(drawerMobileTools());
        if (hasFab) {
            html.append("<button type=\"button\" data-m3-act=\"fab\" class=\"m3-drawer-fab\" style=\"flex:none;height:56px;border-radius:16px;border:0;background:var(--pc);color:var(--opc);display:flex;align-items:center;gap:12px;padding:0 20px 0 16px;cursor:pointer;margin:8px 4px 16px;align-self:flex-start;font-size:16px;font-weight:600;box-shadow:0 1px 3px rgba(0,0,0,.25)\" style-hover=\"border-radius:28px\"><span class=\"material-symbols-rounded\" data-m3-fab-icon style=\"font-variation-settings:'FILL' 1;transform:rotate(0deg);transition:transform .5s cubic-bezier(.34,1.56,.64,1)\">bolt</span>Quick actions</button>");
        } else {
            html.append("<div style=\"height:16px;flex:none\"></div>");
        }
        boolean updateBadge = isUpdateAvailableForBadge();
        for (String group : NAV_GROUPS) {
            StringBuilder items = new StringBuilder();
            for (String[] item : nav) {
                if (!group.equals(item[4])) continue;
                boolean active = navActive(item[2], currentPath);
                items.append("<a href=\"").append(item[2]).append("\" data-m3-nav=\"").append(item[2]).append("\" class=\"m3b m3-drawer-item")
                        .append(active ? " is-active" : "").append("\"").append(active ? " aria-current=\"page\"" : "")
                        .append("><span class=\"material-symbols-rounded\">").append(item[0]).append("</span><span class=\"m3-lbl\">")
                        .append(item[1]).append("</span>").append(navBadge(item[2]));
                if ("/updates".equals(item[2]) && updateBadge) {
                    items.append("<span style=\"min-width:16px;height:16px;padding:0 4px;border-radius:8px;background:var(--e);color:var(--oe);font-size:11px;font-weight:700;display:grid;place-items:center;box-sizing:border-box\">1</span>");
                }
                items.append("</a>");
            }
            if (items.length() == 0) continue;
            html.append("<div data-m3-group=\"").append(M3.esc(group)).append("\" style=\"display:flex;flex-direction:column;gap:2px;margin-bottom:8px;flex:none\"><div data-m3-group-head style=\"padding:12px 16px 6px;font-size:12px;line-height:16px;font-weight:600;letter-spacing:.6px;color:var(--onv);text-transform:uppercase\">")
                    .append(group).append("</div>").append(items).append("</div>");
        }
        boolean bridge = Boolean.TRUE.equals(UI_BRIDGE_USER.get());
        if (bridge) {
            html.append("<a href=\"").append(M3.esc(neoDashHref())).append("\" data-m3-full class=\"m3b\" style=\"margin-top:auto;height:48px;border-radius:24px;border:0;background:var(--okc);color:var(--onokc);display:flex;align-items:center;gap:12px;padding:0 16px;cursor:pointer;font-size:14px;font-weight:600;flex:none;margin-bottom:4px\"><span class=\"material-symbols-rounded\">arrow_back</span>Back to NeoDash</a>");
        }
        html.append("<form action=\"/action\" method=\"post\" data-m3-full style=\"").append(bridge ? "" : "margin-top:auto;")
                .append("flex:none;display:flex;flex-direction:column;margin-bottom:0\"><input type=\"hidden\" name=\"action\" value=\"logout\"><button type=\"submit\" style=\"height:48px;border-radius:24px;border:0;background:transparent;color:var(--onv);display:flex;align-items:center;gap:12px;padding:0 16px;cursor:pointer;font-size:14px;font-weight:500;flex:none\" style-hover=\"background:var(--ec);color:var(--oec)\"><span class=\"material-symbols-rounded\">logout</span>Logout</button></form>");
        return html.append("</nav>").toString();
    }

    /** Server status, power controls and theme switch; only shown inside the phone drawer (the top bar has no room). */
    private static String drawerMobileTools() {
        boolean showStats = can("dash.web.stats.read");
        boolean canControl = can("dash.web.server.control");
        StringBuilder html = new StringBuilder("<div class=\"m3-drawer-mobile\">");
        if (showStats) {
            html.append("<div data-m3-chip style=\"display:flex;align-items:center;gap:10px;min-height:44px;padding:10px 16px;border-radius:22px;background:var(--okc);color:var(--onokc);font-size:13px;font-weight:600;line-height:18px;transition:background .5s,color .5s;box-sizing:border-box\"><span data-m3-chip-dot style=\"width:8px;height:8px;border-radius:4px;background:var(--ok);transition:background .5s;flex:none\"></span><span data-m3-chip-text>Connecting…</span></div>");
        }
        html.append("<div style=\"display:flex;gap:2px\">");
        if (canControl) {
            html.append("<button type=\"button\" data-m3-act=\"restart\" style=\"flex:1;height:44px;padding:0 14px;border:0;border-radius:22px 6px 6px 22px;background:var(--sc2);color:var(--osc2);display:flex;align-items:center;justify-content:center;gap:8px;cursor:pointer;font-size:14px;font-weight:600\"><span class=\"material-symbols-rounded\" style=\"font-size:20px\">refresh</span>Restart</button>")
                    .append("<button type=\"button\" data-m3-act=\"stop\" style=\"flex:1;height:44px;padding:0 14px;border:0;border-radius:6px;background:var(--ec);color:var(--oec);display:flex;align-items:center;justify-content:center;gap:8px;cursor:pointer;font-size:14px;font-weight:600\"><span class=\"material-symbols-rounded\" style=\"font-size:20px\">power_settings_new</span>Stop</button>");
        }
        html.append("<button type=\"button\" data-m3-act=\"theme\" aria-label=\"Toggle theme\" style=\"").append(canControl ? "width:56px;flex:none;border-radius:6px 22px 22px 6px;" : "flex:1;border-radius:22px;gap:8px;font-size:14px;font-weight:600;")
                .append("height:44px;border:0;background:var(--sch);color:var(--on);display:flex;align-items:center;justify-content:center;cursor:pointer\"><span class=\"material-symbols-rounded\" data-m3-theme-icon style=\"font-size:20px\">light_mode</span>")
                .append(canControl ? "" : "Theme").append("</button></div>")
                .append("<button type=\"button\" data-lang-switch style=\"height:44px;border:0;border-radius:22px;background:var(--sch);color:var(--on);display:flex;align-items:center;justify-content:center;gap:8px;cursor:pointer;font-size:14px;font-weight:600\"><span class=\"material-symbols-rounded\" style=\"font-size:20px\">translate</span>Language</button></div>");
        return html.toString();
    }

    /** Phone navigation bar: the four most used pages the user can open, plus "More" for the full drawer. */
    private static String bottomBar(List<String[]> nav) {
        String[] preferred = {"/", "/console", "/players", "/files", "/plugins", "/guardian", "/settings", "/intelligence"};
        List<String[]> picks = new ArrayList<>();
        for (String path : preferred) {
            for (String[] item : nav) {
                if (path.equals(item[2])) {
                    picks.add(item);
                    break;
                }
            }
            if (picks.size() == 4) break;
        }
        StringBuilder html = new StringBuilder("<nav id=\"m3-bottom\" aria-label=\"Main sections\">");
        for (String[] item : picks) {
            html.append("<a href=\"").append(item[2]).append("\" data-m3-nav=\"").append(item[2]).append("\" class=\"m3b m3-bottom-item\"><span class=\"m3-ind\"><span class=\"material-symbols-rounded\">")
                    .append(item[0]).append("</span>").append(navBadge(item[2])).append("</span><span class=\"m3-lbl\">").append(item.length > 6 ? item[6] : item[1]).append("</span></a>");
        }
        html.append("<button type=\"button\" data-m3-act=\"nav\" class=\"m3-bottom-item\" aria-label=\"All pages\"><span class=\"m3-ind\"><span class=\"material-symbols-rounded\">menu</span></span><span class=\"m3-lbl\">More</span></button>");
        return html.append("</nav>").toString();
    }

    private static String mobileFab() {
        return "<button type=\"button\" id=\"m3-mobile-fab\" data-m3-act=\"fab\" aria-label=\"Quick actions\"><span class=\"material-symbols-rounded\" data-m3-fab-icon style=\"font-variation-settings:'FILL' 1;transition:transform .5s cubic-bezier(.34,1.56,.64,1)\">bolt</span></button>";
    }

    private static String neoDashHref() {
        String configured = UI_BRIDGE_MASTER_URL.get();
        if (configured == null || configured.isBlank()) {
            return "/";
        }
        // Only http(s) links: a stored "javascript:" value must never become a clickable link.
        String lower = configured.trim().toLowerCase(java.util.Locale.ROOT);
        return lower.startsWith("http://") || lower.startsWith("https://") || lower.startsWith("/") && !lower.startsWith("//")
                ? configured : "/";
    }

    /** Quick-action items (permission filtered); empty when the user has none. */
    private static String fabTemplate() {
        List<String[]> items = new ArrayList<>();
        if (can("dash.web.console.command") && can("dash.web.console.read")) {
            items.add(new String[]{"run", "terminal", "Run command", "var(--pc)", "var(--opc)"});
            items.add(new String[]{"broadcast", "campaign", "Broadcast message", "var(--pc)", "var(--opc)"});
        }
        if (can("dash.web.backups.create")) {
            items.add(new String[]{"backup", "backup", "Backup now", "var(--pc)", "var(--opc)"});
        }
        if (can("dash.web.server.control")) {
            items.add(new String[]{"restart", "restart_alt", "Restart server", "var(--tc)", "var(--otc)"});
        }
        if (items.isEmpty()) {
            return "";
        }
        StringBuilder html = new StringBuilder("<template id=\"m3-fab-tpl\">");
        for (int i = 0; i < items.size(); i++) {
            String[] f = items.get(i);
            html.append("<button type=\"button\" data-m3-act=\"fab:").append(f[0]).append("\" style=\"height:56px;padding:0 24px 0 18px;border:0;border-radius:28px;background:")
                    .append(f[3]).append(";color:").append(f[4]).append(";display:flex;align-items:center;gap:12px;font-size:16px;font-weight:600;cursor:pointer;box-shadow:0 4px 14px rgba(0,0,0,.28);animation:m3fab .5s cubic-bezier(.38,1.21,.22,1) backwards;animation-delay:")
                    .append(i * 50).append("ms;transform-origin:left center;white-space:nowrap\" style-hover=\"border-radius:18px\"><span class=\"material-symbols-rounded\" style=\"font-variation-settings:'FILL' 1\">")
                    .append(f[1]).append("</span>").append(f[2]).append("</button>");
        }
        return html.append("</template>").toString();
    }

    // ------------------------------------------------------------------ routes / header

    /** Route id (design screen ids) for a navigation path. */
    public static String routeFor(String path) {
        if (path == null || path.isEmpty()) return "page";
        if ("/".equals(path)) return "dash";
        if (path.startsWith("/players/")) return "profile";
        return switch (path) {
            case "/intelligence" -> "intel";
            case "/console" -> "console";
            case "/graphs" -> "graphs";
            case "/guardian" -> "guardian";
            case "/players" -> "players";
            case "/files" -> "files";
            case "/plugins" -> "plugins";
            case "/settings" -> "settings";
            default -> path.substring(1).replaceAll("[^A-Za-z0-9-]", "-");
        };
    }

    private static final Map<String, String[]> HEADERS = new LinkedHashMap<>();

    static {
        HEADERS.put("/intelligence", new String[]{"Intelligence", "Investigation, player care, policy and service reliability"});
        HEADERS.put("/console", new String[]{"Console", "Live log and command dispatch"});
        HEADERS.put("/graphs", new String[]{"Server Graphs", "Live performance, stable ranges and portable metric snapshots"});
        HEADERS.put("/guardian", new String[]{"Guardian", "Block and container history, rollback and alerts"});
        HEADERS.put("/players", new String[]{"Players", "Player Management"});
        HEADERS.put("/files", new String[]{"File Manager", "Server root"});
        HEADERS.put("/plugins", new String[]{PLUGINS_WORD, "Installed on this server"});
        HEADERS.put("/settings", new String[]{"Minecraft Settings", "World, access and backups"});
        HEADERS.put("/staff", new String[]{"Tickets", "Player reports, staff notes and report links"});
        HEADERS.put("/notifications", new String[]{"Notifications", "Discord and in-game alerts"});
        HEADERS.put("/plugin-browser", new String[]{PLUGINS_WORD, "Discover compatible " + PLUGINS_WORD.toLowerCase(Locale.ROOT) + " on Modrinth"});
        HEADERS.put("/plugin-settings", new String[]{PLUGIN_WORD + " Settings", "Panel, bridge, webhooks and feature availability"});
        HEADERS.put("/maintenance", new String[]{"Maintenance", "Health checks, crash reports and repairs"});
        HEADERS.put("/scheduled-tasks", new String[]{"Tasks", "Scheduled commands, saves and restarts"});
        HEADERS.put("/updates", new String[]{"Updates", "Dash release channel"});
        HEADERS.put("/users", new String[]{"Users", "Accounts, roles and invites"});
        HEADERS.put("/permissions", new String[]{"Permissions", "What each role can see and do"});
        HEADERS.put("/audit", new String[]{"Audit Log", "Every panel action, searchable"});
        HEADERS.put("/doctor", new String[]{"Dash Doctor", "Crash reports and diagnostics"});
        HEADERS.put("/operations", new String[]{"Operations", "Plans, incidents and handovers"});
    }

    private static Header defaultHeader(String title, String currentPath) {
        String route = routeFor(currentPath);
        if ("/".equals(currentPath)) {
            return new Header(route, "Dashboard", serverLabel() + " · " + serverAddress(), null);
        }
        String[] h = currentPath == null ? null : HEADERS.get(currentPath);
        if (h != null && !"/players".equals(currentPath) && !"/files".equals(currentPath)) {
            return new Header(route, h[0], h[1], null);
        }
        if ("/players".equals(currentPath) && title != null && title.equals("Players")) {
            return new Header(route, h[0], h[1], null);
        }
        if ("/files".equals(currentPath) && title != null && title.equals("Files")) {
            return new Header(route, h[0], h[1], null);
        }
        String crumb = h != null ? h[0] : "Dash";
        return new Header(route.isEmpty() ? "page" : route + "-sub", title == null ? "Dash" : title, crumb,
                currentPath == null || currentPath.isEmpty() ? null : currentPath);
    }

    private static String headline(Header h) {
        StringBuilder html = new StringBuilder("<div id=\"m3-headline\" style=\"display:flex;align-items:center;gap:12px;flex:1 1 220px;min-width:0\">");
        if (h.backHref() != null && !h.backHref().isBlank()) {
            html.append("<a href=\"").append(M3.esc(h.backHref())).append("\" aria-label=\"Back\" class=\"m3b\" style=\"width:48px;height:48px;border-radius:24px;border:0;background:var(--sch);color:var(--on);display:grid;place-items:center;cursor:pointer;flex:none\"><span class=\"material-symbols-rounded\">arrow_back</span></a>");
        }
        html.append("<div style=\"flex:1 1 220px;min-width:0\"><div style=\"font-size:12px;line-height:16px;color:var(--onv);font-weight:500;letter-spacing:.4px;white-space:nowrap;overflow:hidden;text-overflow:ellipsis\">")
                .append(M3.esc(h.crumb())).append("</div><h1 id=\"m3-title\" style=\"margin:0;font-size:32px;line-height:40px;font-weight:650;font-variation-settings:'wdth' 115;letter-spacing:-.4px;white-space:nowrap;overflow:hidden;text-overflow:ellipsis\">")
                .append(M3.esc(h.title())).append("</h1></div></div>");
        return html.toString();
    }

    private static String header(Header h, boolean showStats, boolean canControl) {
        StringBuilder html = new StringBuilder("<header id=\"m3-header\">");
        html.append("<button type=\"button\" id=\"m3-mobile-menu\" data-m3-act=\"nav\" aria-label=\"Open navigation\" style=\"width:48px;height:48px;border-radius:24px;border:0;background:transparent;color:var(--onv);place-items:center;cursor:pointer;flex:none\" style-hover=\"background:var(--sch)\"><span class=\"material-symbols-rounded\">menu</span></button>");
        html.append(headline(h));
        html.append("<button type=\"button\" id=\"m3-mobile-search\" data-m3-act=\"search\" aria-label=\"Search\" style=\"width:48px;height:48px;border-radius:24px;border:0;background:transparent;color:var(--onv);place-items:center;cursor:pointer;flex:none\" style-hover=\"background:var(--sch)\"><span class=\"material-symbols-rounded\">search</span></button>");
        html.append("<div id=\"m3-search-wrap\" style=\"position:relative;flex:0 1 340px;min-width:180px;z-index:30\">")
                .append("<button type=\"button\" id=\"m3-search-back\" data-m3-act=\"search-close\" aria-label=\"Close search\"><span class=\"material-symbols-rounded\">arrow_back</span></button>")
                .append("<label id=\"m3-search\" style=\"display:flex;align-items:center;gap:10px;height:48px;padding:0 6px 0 16px;border-radius:24px;background:var(--sch);color:var(--onv);transition:border-radius .35s cubic-bezier(.2,0,0,1),background .2s;cursor:text;box-sizing:border-box\" style-hover=\"background:var(--schh)\">")
                .append("<span class=\"material-symbols-rounded\">search</span>")
                .append("<input id=\"m3-search-input\" type=\"text\" autocomplete=\"off\" spellcheck=\"false\" placeholder=\"Search pages, players, ").append(PLUGINS_WORD.toLowerCase(Locale.ROOT))
                .append("\" aria-label=\"Search\" style=\"border:0;background:none;outline:none;color:var(--on);font-size:15px;flex:1;min-width:0;padding:0;height:auto;box-shadow:none\">")
                .append("<span style=\"font:500 11px/1 'JetBrains Mono',monospace;padding:6px 8px;border-radius:8px;background:var(--schh);color:var(--onv);white-space:nowrap\" data-m3-kbd>Ctrl K</span></label>")
                .append("<div id=\"m3-search-pop\" hidden style=\"position:absolute;left:0;right:0;top:52px;min-width:300px;background:var(--sch);border-radius:8px 8px 28px 28px;padding:6px;box-shadow:0 14px 32px rgba(0,0,0,.3);transform-origin:top center;animation:m3drop .34s cubic-bezier(.2,0,0,1);display:flex;flex-direction:column;gap:2px;box-sizing:border-box\"></div></div>");
        if (showStats || canControl) {
            html.append("<div id=\"m3-strip\">");
            if (showStats) {
                html.append("<div id=\"m3-chip\" data-m3-chip style=\"display:flex;align-items:center;gap:8px;height:40px;padding:0 14px 0 12px;border-radius:20px;background:var(--okc);color:var(--onokc);font-size:13px;font-weight:600;white-space:nowrap;transition:background .5s,color .5s\"><span data-m3-chip-dot style=\"width:8px;height:8px;border-radius:4px;background:var(--ok);transition:background .5s;flex:none\"></span><span data-m3-chip-text>Connecting…</span></div>");
            }
            if (canControl) {
                html.append("<div style=\"display:flex;gap:2px\">")
                        .append("<button type=\"button\" data-m3-act=\"restart\" title=\"Restart\" style=\"height:40px;padding:0 14px;border:0;border-radius:20px 6px 6px 20px;background:var(--sc2);color:var(--osc2);display:flex;align-items:center;gap:6px;cursor:pointer;font-size:13px;font-weight:600\" style-active=\"border-radius:20px\"><span class=\"material-symbols-rounded\" style=\"font-size:18px\">refresh</span>Restart</button>")
                        .append("<button type=\"button\" data-m3-act=\"stop\" title=\"Stop\" aria-label=\"Stop\" style=\"height:40px;width:44px;border:0;border-radius:6px 20px 20px 6px;background:var(--ec);color:var(--oec);display:grid;place-items:center;cursor:pointer\" style-active=\"border-radius:20px\"><span class=\"material-symbols-rounded\" style=\"font-size:20px\">power_settings_new</span></button></div>");
            }
            html.append("</div>");
        }
        html.append(themeButton("transparent"));
        html.append(langButton("transparent"));
        String user = currentUiUser();
        String initial = user == null || user.isBlank() ? "?" : user.substring(0, 1).toUpperCase(Locale.ROOT);
        html.append("<div id=\"m3-avatar\" title=\"").append(M3.esc(user)).append("\" style=\"width:40px;height:40px;border-radius:20px;background:var(--tc);color:var(--otc);display:grid;place-items:center;font-weight:700;flex:none\">")
                .append(M3.esc(initial)).append("</div>");
        return html.append("</header>").toString();
    }

    /** Language switcher button; the menu is built by dash-i18n.js. */
    private static String langButton(String background) {
        return "<button type=\"button\" data-lang-switch aria-label=\"Language\" title=\"Language\" style=\"width:48px;height:48px;border-radius:24px;border:0;background:" + background
                + ";color:var(--onv);display:grid;place-items:center;cursor:pointer;flex:none\"" + ("transparent".equals(background) ? " style-hover=\"background:var(--sch)\"" : "")
                + "><span class=\"material-symbols-rounded\">translate</span></button>";
    }

    private static String themeButton(String background) {
        return "<button type=\"button\" data-m3-act=\"theme\" aria-label=\"Toggle theme\" style=\"width:48px;height:48px;border-radius:24px;border:0;background:" + background
                + ";color:var(--onv);display:grid;place-items:center;cursor:pointer;flex:none\"" + ("transparent".equals(background) ? " style-hover=\"background:var(--sch)\"" : "")
                + "><span class=\"material-symbols-rounded\" data-m3-theme-icon>light_mode</span></button>";
    }

    private static String searchIndex(List<String[]> nav) {
        StringBuilder json = new StringBuilder("{\"pages\":[");
        boolean first = true;
        for (String[] item : nav) {
            json.append(first ? "" : ",").append("{\"icon\":").append(M3.json(item[0])).append(",\"label\":").append(M3.json(item[1]))
                    .append(",\"href\":").append(M3.json(item[2])).append('}');
            first = false;
        }
        if (can("dash.web.plugins.read")) {
            json.append(first ? "" : ",").append("{\"icon\":\"travel_explore\",\"label\":").append(M3.json(PLUGIN_WORD + " Browser"))
                    .append(",\"href\":\"/plugin-browser\"}");
        }
        json.append("],");
        if (can("dash.web.players.read")) {
            appendPlayersIndex(json);
            json.append(',');
        }
        if (can("dash.web.plugins.read")) {
            appendPluginsIndex(json);
            json.append(',');
        }
        json.append("\"pluginWord\":").append(M3.json(PLUGIN_WORD))
                .append(",\"canConsole\":").append(can("dash.web.console.read") && can("dash.web.console.command"))
                .append(",\"canBackup\":").append(can("dash.web.backups.create") && can("dash.web.settings.read"))
                .append('}');
        return "<script type=\"application/json\" id=\"m3-index\">" + json + "</script>";
    }

    private static String boot() {
        return "<div id=\"m3-boot\" style=\"position:absolute;inset:0;z-index:100;background:var(--scn);display:flex;flex-direction:column;align-items:center;justify-content:center;gap:24px\">"
                + "<m3-loader size=\"80\" color=\"var(--p)\"></m3-loader>"
                + "<div style=\"display:flex;flex-direction:column;align-items:center;gap:4px;animation:m3splash .7s cubic-bezier(.38,1.21,.22,1) .1s backwards\"><span style=\"font-size:36px;line-height:44px;font-weight:800;font-variation-settings:'wdth' 130;letter-spacing:-.6px\">Dash</span><span style=\"font-size:13px;color:var(--onv)\">Connecting to "
                + M3.esc(serverLabel()) + "…</span></div></div>";
    }

    // ------------------------------------------------------------------ document

    private static final String THEME_BOOT_JS = "<script>(function(){var d=document.documentElement,t,a,n,p,o,u,c,s;try{t=localStorage.getItem('dash.m3.theme');u=(d.getAttribute('data-m3-u')||'').toLowerCase();a=u?localStorage.getItem('dash.m3.accent:'+u):null;if(!a)a=d.getAttribute('data-m3-accent-default')||'';n=localStorage.getItem('dash.m3.nav');if(sessionStorage.getItem('dash.m3.booted'))d.classList.add('m3-booted');p=location.pathname||'/';if(p.length>1&&p.charAt(p.length-1)==='/')p=p.slice(0,-1);o=(JSON.parse(localStorage.getItem('dash.m3.pagetheme')||'{}')||{})[p];if(o==='light'||o==='dark')t=o;if(/^#[0-9a-f]{6}$/.test(a)){c=localStorage.getItem('dash.m3.accentcss')||'';if(c.indexOf('/*'+a+'*/')===0){s=document.createElement('style');s.id='m3-accent-css';s.textContent=c;document.head.appendChild(s);}}}catch(e){}d.setAttribute('data-theme',t==='light'?'light':'dark');d.setAttribute('data-accent',a==='violet'||a==='green'?a:/^#[0-9a-f]{6}$/.test(a||'')?'custom':'cyan');if(n==='expanded'&&(window.innerWidth||1200)>760)d.classList.add('m3-nav-open');})();</script>\n";

    /** Who the per-user accent/navigation preferences belong to, and the main admin's default accent (read by THEME_BOOT_JS). */
    private static String uiPrefsAttributes() {
        String user = "";
        try {
            user = currentUiUser();
        } catch (RuntimeException ignored) {
            // no user context
        }
        String accent = dash.ui.UiPrefsModule.defaultAccent();
        return (user == null || user.isBlank() ? "" : " data-m3-u=\"" + M3.esc(user) + "\"")
                + (accent.isEmpty() ? "" : " data-m3-accent-default=\"" + M3.esc(accent) + "\"");
    }

    public static String head(String title) {
        return head(title, "page");
    }

    private static String head(String title, String route) {
        String lang = UI_LANGUAGE.get();
        if (lang == null || lang.isBlank()) lang = I18n.DEFAULT_LANGUAGE;
        return "<!DOCTYPE html>\n"
                + "<html lang=\"" + lang + "\" data-theme=\"dark\" data-accent=\"cyan\" data-m3-route=\"" + M3.esc(route) + "\"" + uiPrefsAttributes() + "><head>\n"
                + "<meta charset=\"utf-8\"/>\n"
                + "<meta name=\"viewport\" content=\"width=device-width, initial-scale=1\"/>\n"
                + "<meta name=\"color-scheme\" content=\"dark light\"/>\n"
                + "<title>" + (title == null ? "" : title.replace("<", "&lt;").replace(">", "&gt;")) + " - Dash Admin</title>\n"
                + THEME_BOOT_JS
                + BundledM3.headTags()
                // Third-party script only on pages that show a 3D skin: never on the sign-in, setup, waiting-room or
                // public report/status pages (route "login"), where a compromised CDN could read credentials.
                + ("login".equals(route) ? "" : "<script src=\"https://cdn.jsdelivr.net/npm/skinview3d@3.4.1/bundles/skinview3d.bundle.js\" defer onerror=\"this.onerror=null;this.src='https://unpkg.com/skinview3d@3.4.1/bundles/skinview3d.bundle.js'\"></script>\n")
                + legacyHelpersScript()
                + I18n.translatorScript(lang)
                + "</head>\n";
    }

    /** Helpers older page scripts rely on: value bump, text setter and the custom select popover. */
    private static String legacyHelpersScript() {
        return "<script>\n" +
                "window.dashBump=function(el,cls){\n" +
                "  if(!el)return;cls=cls||'dash-value-flash';\n" +
                "  el.classList.remove(cls);void el.offsetWidth;el.classList.add(cls);\n" +
                "  setTimeout(function(){el.classList.remove(cls);},620);\n" +
                "};\n" +
                "window.dashSetText=function(el,value,cls){\n" +
                "  if(!el)return;var next=String(value);\n" +
                "  if(el.textContent!==next){el.textContent=next;window.dashBump(el,cls||'dash-value-flash');}\n" +
                "};\n" +
                "window.dashInitCustomSelects=function(root){\n" +
                "  root=root||document;\n" +
                "  document.querySelectorAll('.dash-select-menu').forEach(function(menu){var owner=menu._dashSelectOwner;if(!owner||!document.documentElement.contains(owner)){menu.remove();}});\n" +
                "  function closeOne(w){if(!w)return;w.removeAttribute('data-open');var b=w.querySelector('.dash-select-button');if(b)b.setAttribute('aria-expanded','false');if(w._dashSelectMenu)w._dashSelectMenu.removeAttribute('data-open');}\n" +
                "  function closeAll(except){document.querySelectorAll('.dash-select[data-open=\"true\"]').forEach(function(w){if(w!==except)closeOne(w);});document.querySelectorAll('.dash-select-menu[data-open=\"true\"]').forEach(function(m){var owner=m._dashSelectOwner;if(!owner||(owner!==except&&(!document.documentElement.contains(owner)||owner.getAttribute('data-open')!=='true')))m.removeAttribute('data-open');});}\n" +
                "  function positionMenu(w){var b=w&&w.querySelector?w.querySelector('.dash-select-button'):null,m=w&&w._dashSelectMenu;if(!b||!m)return;var r=b.getBoundingClientRect(),gap=7,vw=document.documentElement.clientWidth||window.innerWidth,vh=document.documentElement.clientHeight||window.innerHeight;var width=Math.max(160,Math.min(r.width,vw-16));var left=Math.max(8,Math.min(r.left,vw-width-8));var below=vh-r.bottom-gap,above=r.top-gap;var openUp=below<190&&above>below;var room=(openUp?above:below)-8;if(room<128&&above>below){openUp=true;room=above-8;}var maxH=Math.max(128,Math.min(260,room));var top=openUp?Math.max(8,r.top-gap-maxH):Math.min(vh-8,r.bottom+gap);m.style.left=Math.round(left)+'px';m.style.top=Math.round(top)+'px';m.style.width=Math.round(width)+'px';m.style.maxHeight=Math.round(maxH)+'px';m.dataset.placement=openUp?'top':'bottom';}\n" +
                "  function openSelect(w){closeAll(w);w.setAttribute('data-open','true');var b=w.querySelector('.dash-select-button');if(b)b.setAttribute('aria-expanded','true');positionMenu(w);if(w._dashSelectMenu)w._dashSelectMenu.setAttribute('data-open','true');}\n" +
                "  function positionOpenMenus(){document.querySelectorAll('.dash-select[data-open=\"true\"]').forEach(positionMenu);}\n" +
                "  root.querySelectorAll('select:not([data-dash-select-ready])').forEach(function(sel){\n" +
                "    if(sel.multiple||sel.closest('.dash-select'))return;sel.dataset.dashSelectReady='1';\n" +
                "    var wrap=document.createElement('div');wrap.className='dash-select';if((sel.className||'').indexOf('flex-1')>=0){wrap.style.flex='1 1 0%';}\n" +
                "    var pill=sel.getAttribute('data-m3-pill');if(pill!==null){wrap.classList.add('is-pill');if(pill)wrap.style.setProperty('--pill-h',pill+'px');if(sel.hasAttribute('data-m3-pill-fill'))wrap.classList.add('is-filled');}\n" +
                "    var btn=document.createElement('button');btn.type='button';btn.className='dash-select-button';btn.setAttribute('aria-haspopup','listbox');btn.setAttribute('aria-expanded','false');\n" +
                "    var mh=sel.style.minHeight||sel.style.height;if(mh&&pill===null)btn.style.minHeight=mh;\n" +
                "    var value=document.createElement('span');value.className='dash-select-value';var icon=document.createElement('span');icon.className='material-symbols-outlined dash-select-chevron text-[20px]';icon.textContent='expand_more';\n" +
                "    var menu=document.createElement('div');menu.className='dash-select-menu console-scrollbar';menu.setAttribute('role','listbox');menu.addEventListener('click',function(e){e.stopPropagation();});menu._dashSelectOwner=wrap;wrap._dashSelectMenu=menu;btn.appendChild(value);btn.appendChild(icon);wrap.appendChild(btn);document.body.appendChild(menu);\n" +
                "    sel.parentNode.insertBefore(wrap,sel);wrap.insertBefore(sel,btn);sel.classList.add('dash-select-native');\n" +
                "    function selectedOption(){return sel.options[sel.selectedIndex]||sel.options[0]||null;}\n" +
                "    function sync(){var opt=selectedOption();value.textContent=opt?opt.textContent.trim():'';wrap.classList.toggle('is-disabled',sel.disabled);btn.disabled=sel.disabled;menu.querySelectorAll('.dash-select-option').forEach(function(item){var active=item.dataset.value===sel.value;item.setAttribute('aria-selected',active?'true':'false');item.setAttribute('data-active',active?'true':'false');});}\n" +
                "    function choose(opt,keepOpen){if(!opt||opt.disabled||sel.disabled)return;sel.value=opt.value;sel.dispatchEvent(new Event('input',{bubbles:true}));sel.dispatchEvent(new Event('change',{bubbles:true}));if(!keepOpen)closeOne(wrap);sync();}\n" +
                "    function rebuild(){menu.innerHTML='';Array.from(sel.options).forEach(function(opt){var item=document.createElement('button');item.type='button';item.className='dash-select-option';item.setAttribute('role','option');item.dataset.value=opt.value;item.disabled=opt.disabled;item.textContent=opt.textContent;item.addEventListener('click',function(e){e.preventDefault();e.stopPropagation();choose(opt);});menu.appendChild(item);});sync();}\n" +
                "    btn.addEventListener('click',function(e){e.preventDefault();e.stopPropagation();if(sel.disabled)return;var open=wrap.getAttribute('data-open')==='true';if(open){closeOne(wrap);}else{sync();openSelect(wrap);}});\n" +
                "    btn.addEventListener('keydown',function(e){var opts=Array.from(sel.options).filter(function(o){return !o.disabled;});if(!opts.length)return;var idx=Math.max(0,opts.indexOf(selectedOption()));if(e.key==='ArrowDown'||e.key==='ArrowUp'){e.preventDefault();idx=e.key==='ArrowDown'?Math.min(opts.length-1,idx+1):Math.max(0,idx-1);choose(opts[idx],true);openSelect(wrap);}else if(e.key==='Escape'){closeAll();btn.focus();}});\n" +
                "    sel.addEventListener('change',sync);if(window.MutationObserver){new MutationObserver(rebuild).observe(sel,{childList:true,subtree:true,attributes:true,attributeFilter:['disabled','label','value','selected']});}rebuild();\n" +
                "  });\n" +
                "  if(!window._dashSelectGlobalBound){window._dashSelectGlobalBound=true;document.addEventListener('click',function(e){var t=e.target;if(t&&t.closest&&(t.closest('.dash-select')||t.closest('.dash-select-menu')))return;closeAll();},true);document.addEventListener('keydown',function(e){if(e.key==='Escape')closeAll();},true);window.addEventListener('resize',positionOpenMenus,{passive:true});window.addEventListener('scroll',function(e){var t=e.target;if(t&&t.closest&&t.closest('.dash-select-menu'))return;positionOpenMenus();},true);}\n" +
                "};\n" +
                "</script>\n";
    }

    public static String page(String title, String currentPath, String content) {
        return page(title, currentPath, content, null);
    }

    public static String page(String title, String currentPath, String content, Header header) {
        Header h = header != null ? header : defaultHeader(title, currentPath);
        List<String[]> nav = visibleNav();
        String fab = fabTemplate();
        boolean showStats = can("dash.web.stats.read");
        boolean canControl = can("dash.web.server.control");
        return head(title, h.route())
                + "<body>\n"
                + "<div id=\"m3-root\" data-m3-stats=\"" + (showStats ? "1" : "0") + "\"" + AutopilotUi.rootAttributes() + ">"
                + M3.shapeDefs()
                + "<div id=\"m3-nav\">"
                + rail(nav, currentPath, !fab.isEmpty())
                + drawer(nav, currentPath, !fab.isEmpty())
                + "</div>"
                + "<div id=\"m3-nav-scrim\" data-m3-act=\"nav-close\"></div>"
                + "<div id=\"m3-main\"><div id=\"m3-surface\">"
                + header(h, showStats, canControl)
                + "<div id=\"dash-content\">\n"
                + FeatureUi.banners()
                + content
                + "\n</div></div>"
                + bottomBar(nav)
                + "</div>"
                + releaseIntroduction(currentPath)
                + (fab.isEmpty() ? "" : mobileFab())
                + fab
                + searchIndex(nav)
                + dash.guide.GuideHook.tags(currentPath)
                + boot()
                + "</div>\n"
                + "</body></html>";
    }

    /** One-time "what's new" dialog for this release, styled like the design's dialogs. */
    private static String releaseIntroduction(String currentPath) {
        if (currentPath == null || currentPath.equals("/login") || currentPath.equals("/setup") || currentPath.equals("/register")) return "";
        String tile = "<div style='background:var(--bg);border-radius:20px;padding:14px 16px'><div style='font-size:15px;font-weight:650'>%s</div><div style='margin-top:4px;font-size:13px;line-height:18px;color:var(--onv)'>%s</div></div>";
        return "<div id='dash-release-intro' class='hidden' role='dialog' aria-modal='true' aria-labelledby='dash-release-title' style='position:absolute;inset:0;z-index:62;align-items:center;justify-content:center;padding:24px;background:rgba(0,0,0,.45)'>"
                + "<section style='width:100%;max-width:560px;max-height:100%;overflow:auto;background:var(--sch);color:var(--on);border-radius:32px;padding:28px 24px 20px;display:flex;flex-direction:column;gap:16px;box-shadow:0 20px 60px rgba(0,0,0,.4);box-sizing:border-box'>"
                + "<div style='display:flex;align-items:center;gap:16px'>" + M3.shapeIcon(0, 64, "var(--tc)", "var(--otc)", "palette", 30, false)
                + "<div><div style='font-size:12px;font-weight:700;letter-spacing:.6px;color:var(--p)'>DASH " + M3.esc(dashVersion()) + "</div>"
                + "<h2 id='dash-release-title' style='margin:2px 0 0;font-size:28px;line-height:36px;font-weight:700;font-variation-settings:\"wdth\" 115'>Every page, redrawn</h2></div></div>"
                + "<p style='margin:0;font-size:15px;line-height:22px;color:var(--onv)'>Each page now has its own layout, and your players get their own pages for applications, appeals and support.</p>"
                + "<div style='display:grid;grid-template-columns:repeat(auto-fit,minmax(min(150px,100%),1fr));gap:8px'>"
                + String.format(tile, "Decide faster", "Applications, appeals and tickets with quick replies and undo.")
                + String.format(tile, "Run it from the game", "The /dash command opens menus for the tools you use most.")
                + String.format(tile, "See problems early", "Security check, lag detective and the restart timeline.")
                + "</div><div style='display:flex;gap:8px;justify-content:flex-end;flex-wrap:wrap;margin-top:8px'>"
                + "<button type='button' data-release-close style='height:48px;padding:0 20px;border:0;border-radius:24px;background:transparent;color:var(--p);font-size:15px;font-weight:600;cursor:pointer' style-hover='background:var(--schh)'>Continue</button>"
                + "<a href='/' data-release-close class='m3b' style='height:48px;padding:0 24px;border-radius:16px;background:var(--p);color:var(--op);font-size:15px;font-weight:600;display:inline-flex;align-items:center;gap:8px' style-hover='border-radius:24px'><span class='material-symbols-rounded' style='font-size:20px'>space_dashboard</span>Open the dashboard</a>"
                + "</div></section></div>"
                + releaseIntroductionScript("dash-release-intro-" + dashVersion());
    }

    private static String releaseIntroductionScript(String storageKey) {
        return "<script>(function(){var key='" + storageKey.replaceAll("[^A-Za-z0-9._-]", "") + "',layer=document.getElementById('dash-release-intro');if(!layer)return;var cookieKey=key.replace(/[^A-Za-z0-9_-]/g,'_'),seen=false;try{seen=localStorage.getItem(key)==='1';}catch(e){}if(!seen){seen=document.cookie.split(';').some(function(value){return value.trim()===cookieKey+'=1';});}if(seen)return;var remember=function(){try{localStorage.setItem(key,'1');}catch(e){}document.cookie=cookieKey+'=1; Max-Age=31536000; Path=/; SameSite=Lax'+(location.protocol==='https:'?'; Secure':'');};remember();layer.classList.remove('hidden');layer.classList.add('flex');var reduce=window.matchMedia&&window.matchMedia('(prefers-reduced-motion: reduce)').matches,card=layer.querySelector('section');if(!reduce&&layer.animate){layer.animate([{opacity:0},{opacity:1}],{duration:250,easing:'ease-out'});if(card)card.animate([{opacity:0,transform:'scale(.84) translateY(16px)'},{opacity:1,transform:'none'}],{duration:500,easing:'cubic-bezier(.38,1.21,.22,1)'});}var prev=document.activeElement,button=layer.querySelector('button');if(button)button.focus();var trap=function(e){if(e.key!=='Tab')return;var f=[].slice.call(layer.querySelectorAll('button,a[href]'));if(!f.length)return;var first=f[0],last=f[f.length-1];if(e.shiftKey&&document.activeElement===first){e.preventDefault();last.focus();}else if(!e.shiftKey&&document.activeElement===last){e.preventDefault();first.focus();}};document.addEventListener('keydown',trap);var closed=false,close=function(){if(closed)return;closed=true;remember();var done=function(){layer.classList.add('hidden');layer.classList.remove('flex');document.removeEventListener('keydown',trap);if(prev&&prev.focus){try{prev.focus();}catch(e){}}};if(!reduce&&layer.animate){layer.animate([{opacity:1},{opacity:0}],{duration:150,easing:'cubic-bezier(.3,0,1,1)'}).finished.then(done,done);}else done();};layer.querySelectorAll('[data-release-close]').forEach(function(el){el.addEventListener('click',close);});layer.addEventListener('click',function(e){if(e.target===layer)close();});document.addEventListener('keydown',function(e){if(e.key==='Escape')close();});})();</script>";
    }

    /** Full-page frame for login, setup and waiting room (design: Login screen). */
    public static String authPage(String title, String content) {
        return head(title, "login")
                + "<body>\n"
                + "<style>@media(max-width:600px){#m3-root>div[data-screen-label]{padding-top:84px!important}}</style>"
                + "<div id=\"m3-root\" data-m3-stats=\"0\">"
                + M3.shapeDefs()
                + "<div data-screen-label=\"" + M3.esc(title) + "\" style=\"flex:1;display:flex;padding:24px;position:relative;overflow:auto\">"
                + "<div style=\"position:absolute;top:20px;right:20px;z-index:2;display:flex;gap:8px\">" + langButton("var(--sch)") + themeButton("var(--sch)") + "</div>"
                + content
                + "</div></div>\n"
                + "<script>document.documentElement.classList.add('m3-booted');</script>"
                + "</body></html>";
    }

    /** The header strip replaced the old stats bar; kept so older call sites keep compiling. */
    public static String statsHeader() {
        return "";
    }

    /** Older pages call pollStats() from their timers; live stats now come from the shell runtime. */
    public static String statsScript() {
        return "<script>window.pollStats=window.pollStats||function(){};</script>\n";
    }

    private static String escapeHtml(String text) {
        return M3.esc(text);
    }
}
