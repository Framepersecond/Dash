package dash.web.adp;

import dash.web.M3;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.Set;

/**
 * The player list: a header band with live numbers, a filter bar and one card per player (online and offline). The page
 * adapter of each platform collects the players and passes plain values; the markup, the filtering and the sorting of the
 * offline list live here, identical in Dash, ForgeDash and FabricDash.
 */
public final class PlayersView {
    public static final int PAGE_SIZE = 24;

    private PlayersView() {
    }

    /** One player who is on the server right now. {@code playtimeMs} includes the running session. */
    public record Online(String name, String uuid, String world, int x, int y, int z, int ping, String ip, String linkedUser,
                         boolean op, boolean frozen, boolean whitelisted, long joinedAt, long playtimeMs) {
    }

    /** One player the server has seen before. */
    public record Offline(String name, String uuid, long firstJoin, long lastJoin, long playtimeMs, int sessions, String lastIp,
                          String linkedUser, boolean banned, boolean whitelisted) {
    }

    /** What the signed-in user may do. */
    public record Perms(boolean moderate, boolean kick, boolean ban, boolean inventoryWrite, boolean whitelist, boolean bulkKick, boolean bulkWhitelist,
                        boolean bulkMessage) {
        boolean bulk() {
            return bulkKick || bulkWhitelist || bulkMessage;
        }
    }

    /** The request: tab, search text, offline filter and sort, page. */
    public record Query(boolean offlineTab, String text, String filter, String sort, int page) {
        public Query {
            text = text == null ? "" : text.trim();
            filter = filter == null || !FILTERS.contains(filter) ? "all" : filter;
            sort = sort == null || !SORTS.contains(sort) ? "seen" : sort;
            page = Math.max(1, page);
        }
    }

    static final Set<String> FILTERS = Set.of("all", "week", "banned", "whitelisted");
    static final Set<String> SORTS = Set.of("seen", "playtime", "name", "joined");

    // ------------------------------------------------------------------ pure logic (tested)

    /** The offline players that match the search text and the filter, in the order of {@code sort}. */
    public static List<Offline> select(List<Offline> all, Query q, long now) {
        String needle = q.text().toLowerCase(Locale.ROOT);
        List<Offline> out = new ArrayList<>();
        for (Offline o : all) {
            if (!needle.isEmpty() && !o.name().toLowerCase(Locale.ROOT).contains(needle) && !o.uuid().toLowerCase(Locale.ROOT).contains(needle)) {
                continue;
            }
            boolean keep = switch (q.filter()) {
                case "week" -> now - o.lastJoin() <= 7L * 86_400_000L;
                case "banned" -> o.banned();
                case "whitelisted" -> o.whitelisted();
                default -> true;
            };
            if (keep) {
                out.add(o);
            }
        }
        Comparator<Offline> order = switch (q.sort()) {
            case "playtime" -> Comparator.comparingLong(Offline::playtimeMs).reversed();
            case "name" -> Comparator.comparing((Offline o) -> o.name().toLowerCase(Locale.ROOT));
            case "joined" -> Comparator.comparingLong(Offline::firstJoin).reversed();
            default -> Comparator.comparingLong(Offline::lastJoin).reversed();
        };
        out.sort(order);
        return out;
    }

    /** "good" under 80 ms, "ok" under 160 ms, else "bad". */
    public static String pingClass(int ping) {
        return ping < 80 ? "good" : ping < 160 ? "ok" : "bad";
    }

    /** "overworld", "nether", "end": the dimension a world belongs to, from its name. */
    public static String dimension(String world) {
        String w = world == null ? "" : world.toLowerCase(Locale.ROOT);
        if (w.contains("nether")) {
            return "nether";
        }
        if (w.endsWith("end") || w.contains("the_end") || w.contains("_end")) {
            return "end";
        }
        return "overworld";
    }

    // ------------------------------------------------------------------ markup

    /**
     * @param detail fills in the expensive facts (session count, last address, linked user) of the offline players that are shown;
     *               it is called for one page of rows only
     */
    public static String render(List<Online> online, List<Offline> allOffline, int maxPlayers, Perms perms, Query q, long now,
                                java.util.function.UnaryOperator<Offline> detail) {
        List<Offline> shown = select(allOffline, q, now);
        int banned = 0;
        int whitelisted = 0;
        for (Offline o : allOffline) {
            banned += o.banned() ? 1 : 0;
            whitelisted += o.whitelisted() ? 1 : 0;
        }
        for (Online o : online) {
            // an online player is not in the offline list; count them too so the tiles show the whole server
            whitelisted += o.whitelisted() ? 1 : 0;
        }
        int known = allOffline.size() + online.size();
        int totalPages = Math.max(1, (int) Math.ceil(shown.size() / (double) PAGE_SIZE));
        int page = Math.min(q.page(), totalPages);
        int from = (page - 1) * PAGE_SIZE;
        List<Offline> pageRows = shown.subList(Math.min(from, shown.size()), Math.min(from + PAGE_SIZE, shown.size()));

        StringBuilder html = new StringBuilder(48_000);
        html.append(AdpUi.styles("adp-players.css")).append("<div id=\"adp-root\" class=\"adp adp-pl\" data-screen-label=\"Players\" data-tab=\"")
                .append(q.offlineTab() ? "offline" : "online").append("\">");
        html.append(hero(online, known, banned, whitelisted, maxPlayers, perms));
        html.append(bar(online.size(), allOffline.size(), shown.size(), q, perms));
        html.append(dash.qol.QolUi.bulkBar("", perms.bulkKick(), perms.bulkWhitelist(), perms.bulkMessage()));
        html.append("<div id=\"adp-online\" class=\"adp-grid\" data-adp-view=\"online\"").append(q.offlineTab() ? " hidden" : "").append(">");
        for (Online p : online) {
            html.append(onlineCard(p, perms, now));
        }
        if (online.isEmpty()) {
            html.append("<div class=\"adp-span\">").append(AdpUi.empty("person_off", "Nobody is online", "When someone joins, their card shows up here within a few seconds.", null)).append("</div>");
        }
        html.append("</div>");
        html.append("<div id=\"adp-offline\" class=\"adp-grid\" data-adp-view=\"offline\"").append(q.offlineTab() ? "" : " hidden").append(">");
        for (Offline p : pageRows) {
            html.append(offlineCard(detail == null ? p : detail.apply(p), perms, now));
        }
        if (pageRows.isEmpty()) {
            boolean filtered = !q.text().isEmpty() || !"all".equals(q.filter());
            html.append("<div class=\"adp-span\">").append(filtered
                    ? AdpUi.empty("search_off", "No player matches", "Try another name or clear the filter.", "<a class=\"adp-btn m3b\" data-kind=\"tonal\" href=\"/players?tab=offline\">" + AdpUi.icon("filter_alt_off") + "<span>Clear filter</span></a>")
                    : AdpUi.empty("history_toggle_off", "No one has played here yet", "Every player who joins is remembered here with their playtime and sessions.", null)).append("</div>");
        }
        html.append("</div>");
        html.append("<div id=\"adp-empty\" hidden></div><template id=\"adp-tpl-nomatch\">")
                .append(AdpUi.empty("search_off", "No player matches", "Check the spelling, or clear the search to see everyone again.",
                        "<button type=\"button\" class=\"adp-btn\" data-kind=\"tonal\" data-adp-clear>" + AdpUi.icon("close") + "<span>Clear search</span></button>"))
                .append("</template>");
        if (totalPages > 1) {
            html.append(pager(page, totalPages, shown.size(), from, q));
        }
        html.append("</div>").append(AdpUi.script("adp-players.js"));
        return html.toString();
    }

    private static String hero(List<Online> online, int known, int banned, int whitelisted, int maxPlayers, Perms perms) {
        StringBuilder faces = new StringBuilder("<div class=\"adp-faces\" aria-hidden=\"true\">");
        int shown = Math.min(7, online.size());
        for (int i = 0; i < shown; i++) {
            Online p = online.get(i);
            faces.append("<span style=\"--i:").append(i).append("\">").append(AdpUi.avatar(p.name(), p.uuid(), false, 40)).append("</span>");
        }
        if (online.size() > shown) {
            faces.append("<span class=\"adp-faces-more\" style=\"--i:").append(shown).append("\">+").append(online.size() - shown).append("</span>");
        }
        faces.append("</div>");
        long pingSum = 0;
        for (Online p : online) {
            pingSum += p.ping();
        }
        String avg = online.isEmpty() ? "-" : (pingSum / online.size()) + " ms";
        String headline = online.isEmpty() ? "The server is quiet" : online.size() == 1 ? "1 player online" : online.size() + " players online";
        String sentence = online.isEmpty()
                ? "Nobody is on right now. <b>" + known + "</b> players have been here before."
                : "Out of <b>" + known + "</b> players the server knows, here is who is on right now.";
        String tiles = AdpUi.tile("sensors", online.size() + (maxPlayers > 0 ? "/" + maxPlayers : ""), "Online now", "primary")
                + AdpUi.tile("network_ping", avg, "Average ping", online.isEmpty() ? "" : online.stream().mapToInt(Online::ping).max().orElse(0) < 160 ? "ok" : "warn")
                + AdpUi.tile("groups", String.valueOf(known), "Known players", "")
                + AdpUi.tile("gavel", String.valueOf(banned), "Banned", banned > 0 ? "err" : "")
                + AdpUi.tile("verified_user", String.valueOf(whitelisted), "Whitelisted", "");
        return AdpUi.hero("tertiary", "groups", headline, sentence, online.isEmpty() ? "" : faces.toString(),
                perms.whitelist() ? "<a class=\"adp-btn\" data-kind=\"tonal\" href=\"/settings#whitelist\" data-m3-soft>" + AdpUi.icon("person_add") + "<span>Whitelist</span></a>" : "", tiles);
    }

    private static String bar(int onlineCount, int offlineCount, int offlineShown, Query q, Perms perms) {
        StringBuilder b = new StringBuilder("<div class=\"adp-bar\" role=\"toolbar\" aria-label=\"Filter players\">");
        b.append("<div class=\"adp-seg\" role=\"tablist\">")
                .append(tab("online", "sensors", "Online", onlineCount, !q.offlineTab()))
                .append(tab("offline", "history", "Offline", offlineCount, q.offlineTab())).append("</div>");
        b.append("<label class=\"adp-search\">").append(AdpUi.icon("search")).append("<input id=\"adp-q\" type=\"search\" aria-label=\"Search players\" value=\"")
                .append(AdpUi.esc(q.text())).append("\" autocomplete=\"off\" placeholder=\"Search name or UUID…\"></label>");
        // online sort (client side) and offline filter/sort (server side, they change the paging)
        b.append("<span class=\"adp-sel\" data-adp-for=\"online\">").append(AdpUi.icon("sort")).append("<select id=\"adp-sort-online\" aria-label=\"Sort online players\" data-m3-pill=\"44\" data-m3-pill-fill><option value=\"joined\">Newest first</option><option value=\"name\">Name</option><option value=\"ping\">Ping</option><option value=\"playtime\">Playtime</option></select></span>");
        b.append("<span class=\"adp-sel\" data-adp-for=\"offline\">").append(AdpUi.icon("sort")).append("<select id=\"adp-sort-offline\" aria-label=\"Sort offline players\" data-m3-pill=\"44\" data-m3-pill-fill>")
                .append(option("seen", "Last seen", q.sort())).append(option("playtime", "Playtime", q.sort()))
                .append(option("name", "Name", q.sort())).append(option("joined", "First joined", q.sort())).append("</select></span>");
        b.append("<div class=\"adp-chips\" data-adp-for=\"offline\" role=\"group\" aria-label=\"Offline filter\">")
                .append(filterChip(q, "all", "All")).append(filterChip(q, "week", "This week"))
                .append(filterChip(q, "banned", "Banned")).append(filterChip(q, "whitelisted", "Whitelisted")).append("</div>");
        b.append("<span class=\"adp-grow\"></span>");
        if (perms.bulk()) {
            b.append("<button type=\"button\" id=\"adp-select\" class=\"adp-btn\" data-kind=\"outline\" aria-pressed=\"false\" title=\"Select several players to act on them together\">").append(AdpUi.icon("checklist")).append("<span>Select</span></button>");
        }
        b.append("<button type=\"button\" id=\"adp-ip\" class=\"adp-btn\" data-kind=\"outline\" aria-pressed=\"false\">").append(AdpUi.icon("visibility")).append("<span>Show IPs</span></button>")
                .append("<button type=\"button\" id=\"adp-dense\" class=\"adp-ico\" aria-pressed=\"false\" aria-label=\"Compact list\" title=\"Compact list\">").append(AdpUi.icon("view_list")).append("</button>");
        return b.append("</div>").toString();
    }

    private static String option(String value, String label, String current) {
        return "<option value=\"" + value + "\"" + (value.equals(current) ? " selected" : "") + ">" + label + "</option>";
    }

    private static String tab(String id, String icon, String label, int count, boolean on) {
        return "<button type=\"button\" role=\"tab\" aria-selected=\"" + on + "\" data-adp-tab=\"" + id + "\">" + AdpUi.icon(icon) + "<span>" + label
                + "</span><i data-count>" + count + "</i></button>";
    }

    private static String filterChip(Query q, String id, String label) {
        return "<a class=\"adp-fchip\" data-adp-filter=\"" + id + "\" aria-pressed=\"" + id.equals(q.filter()) + "\" href=\"" + AdpUi.esc(href(q, id, q.sort(), 1)) + "\">" + label + "</a>";
    }

    static String href(Query q, String filter, String sort, int page) {
        StringBuilder u = new StringBuilder("/players?tab=offline");
        if (!"all".equals(filter)) {
            u.append("&f=").append(filter);
        }
        if (!"seen".equals(sort)) {
            u.append("&s=").append(sort);
        }
        if (!q.text().isEmpty()) {
            u.append("&q=").append(AdpUi.enc(q.text()));
        }
        if (page > 1) {
            u.append("&page=").append(page);
        }
        return u.toString();
    }

    // ------------------------------------------------------------------ cards

    private static String onlineCard(Online p, Perms perms, long now) {
        String enc = AdpUi.enc(p.name());
        String dim = dimension(p.world());
        StringBuilder b = new StringBuilder(3_000);
        b.append("<article class=\"adp-pc\" data-adp-card data-name=\"").append(AdpUi.esc((p.name() + " " + p.uuid()).toLowerCase(Locale.ROOT)))
                .append("\" data-ping=\"").append(p.ping()).append("\" data-joined=\"").append(p.joinedAt()).append("\" data-play=\"").append(p.playtimeMs())
                .append("\" data-nm=\"").append(AdpUi.esc(p.name().toLowerCase(Locale.ROOT))).append("\"><div class=\"adp-pc-top\">");
        b.append(faceWithCheck(p.name(), p.uuid(), true, perms.bulk())).append("<a class=\"adp-pc-id m3b\" href=\"/players/").append(enc).append("/profile\"><b>").append(AdpUi.esc(p.name())).append("</b>")
                .append("<small>Online for ").append(AdpUi.dur(Math.max(0, now - p.joinedAt()))).append("</small></a>")
                .append("<span class=\"adp-ping\" data-q=\"").append(pingClass(p.ping())).append("\" title=\"Ping\"><span class=\"adp-bars\" aria-hidden=\"true\"><i></i><i></i><i></i><i></i></span><b>")
                .append(p.ping()).append(" ms</b></span></div>");
        b.append("<div class=\"adp-pc-badges\">");
        if (p.op()) {
            b.append(AdpUi.chip("Operator", "primary", "shield_person"));
        }
        if (p.frozen()) {
            b.append(AdpUi.chip("Frozen", "info", "ac_unit"));
        }
        if (p.whitelisted()) {
            b.append(AdpUi.chip("Whitelisted", "ok", "verified_user"));
        }
        if (p.linkedUser() != null && !p.linkedUser().isEmpty()) {
            b.append("<a class=\"adp-chip m3b\" data-tone=\"tertiary\" href=\"/users\" title=\"Linked Dash user\">").append(AdpUi.icon("link")).append("<span>").append(AdpUi.esc(p.linkedUser())).append("</span></a>");
        }
        b.append("</div>");
        b.append("<div class=\"adp-pc-facts\"><span class=\"adp-world\" data-dim=\"").append(dim).append("\">").append(AdpUi.icon(worldIcon(dim))).append("<span>").append(AdpUi.esc(p.world()))
                .append("</span></span><button type=\"button\" class=\"adp-coord\" data-copy=\"").append(p.x()).append(' ').append(p.y()).append(' ').append(p.z()).append("\" title=\"Copy coordinates\"><span>")
                .append(p.x()).append(", ").append(p.y()).append(", ").append(p.z()).append("</span>").append(AdpUi.icon("content_copy")).append("</button></div>");
        b.append("<div class=\"adp-pc-stats adp-pc-stats2\"><div><b>").append(AdpUi.dur(Math.max(0, now - p.joinedAt()))).append("</b><small>This session</small></div><div><b>")
                .append(AdpUi.dur(p.playtimeMs())).append("</b><small>Total playtime</small></div></div>");
        if (!AdpUi.ipSpan(p.ip()).isEmpty()) {
            b.append("<div class=\"adp-pc-meta\"><span>").append(AdpUi.icon("lan")).append(AdpUi.ipSpan(p.ip())).append("</span></div>");
        }
        b.append("<div class=\"adp-pc-actions\">");
        b.append(link("/players/" + enc + "/inventory", "backpack", "Inventory"));
        if (perms.inventoryWrite()) {
            b.append(link("/players/" + enc + "/enderchest", "inventory_2", "Ender chest"));
        }
        if (perms.moderate()) {
            b.append(link("/players/" + enc + "/teleport", "my_location", "Teleport"));
            b.append(M3.actionForm("freeze", "data-toast=\"Toggled freeze for " + AdpUi.esc(p.name()) + "\"", btn("ac_unit", "Freeze / unfreeze", p.frozen() ? "on" : ""), "player", p.name()));
        }
        b.append("<span class=\"adp-grow\"></span>");
        if (perms.kick()) {
            b.append(M3.actionForm("kick", M3.confirm("logout", "Kick " + p.name() + "?", p.name() + " is disconnected and can rejoin right away.", "Kick", false)
                    + " data-toast=\"Kicked " + AdpUi.esc(p.name()) + "\"", btn("logout", "Kick", "warn"), "player", p.name()));
        }
        if (perms.ban()) {
            b.append(banForm(p.name()));
        }
        return b.append("</div></article>").toString();
    }

    private static String offlineCard(Offline p, Perms perms, long now) {
        String enc = AdpUi.enc(p.name());
        StringBuilder b = new StringBuilder(3_000);
        b.append("<article class=\"adp-pc\" data-off data-adp-card data-name=\"").append(AdpUi.esc((p.name() + " " + p.uuid()).toLowerCase(Locale.ROOT))).append("\"><div class=\"adp-pc-top\">");
        b.append(faceWithCheck(p.name(), p.uuid(), false, perms.bulk())).append("<a class=\"adp-pc-id m3b\" href=\"/players/").append(enc).append("/profile\"><b>").append(AdpUi.esc(p.name())).append("</b><small>Last seen ")
                .append(AdpUi.ago(p.lastJoin(), now)).append("</small></a><a class=\"adp-ico m3b\" href=\"/players/").append(enc).append("/profile\" aria-label=\"Open profile\" tabindex=\"-1\" aria-hidden=\"true\">")
                .append(AdpUi.icon("chevron_right")).append("</a></div>");
        b.append("<div class=\"adp-pc-badges\">");
        if (p.banned()) {
            b.append(AdpUi.chip("Banned", "err", "gavel"));
        }
        if (p.whitelisted()) {
            b.append(AdpUi.chip("Whitelisted", "ok", "verified_user"));
        }
        if (p.linkedUser() != null && !p.linkedUser().isEmpty()) {
            b.append("<a class=\"adp-chip m3b\" data-tone=\"tertiary\" href=\"/users\" title=\"Linked Dash user\">").append(AdpUi.icon("link")).append("<span>").append(AdpUi.esc(p.linkedUser())).append("</span></a>");
        }
        b.append("</div><div class=\"adp-pc-stats\"><div><b>").append(AdpUi.dur(p.playtimeMs())).append("</b><small>Playtime</small></div><div><b>").append(p.sessions())
                .append("</b><small>Sessions</small></div><div><b>").append(AdpUi.ago(p.firstJoin(), now)).append("</b><small>First joined</small></div></div>");
        b.append("<div class=\"adp-pc-meta\"><span>").append(AdpUi.icon("fingerprint")).append("<code title=\"UUID\">").append(AdpUi.esc(p.uuid().length() > 8 ? p.uuid().substring(0, 8) + "…" : p.uuid())).append("</code></span>")
                .append(AdpUi.ipSpan(p.lastIp()).isEmpty() ? "" : "<span>" + AdpUi.icon("lan") + AdpUi.ipSpan(p.lastIp()) + "</span>").append("</div>");
        b.append("<div class=\"adp-pc-actions\">").append(link("/players/" + enc + "/profile", "person", "Profile"));
        if (perms.whitelist()) {
            b.append(M3.actionForm(p.whitelisted() ? "whitelist_remove" : "whitelist_add",
                    "data-toast=\"" + AdpUi.esc(p.name()) + (p.whitelisted() ? " removed from the whitelist" : " added to the whitelist") + "\"",
                    btn(p.whitelisted() ? "person_remove" : "verified_user", p.whitelisted() ? "Remove from whitelist" : "Add to whitelist", p.whitelisted() ? "on" : ""), "player", p.name()));
        }
        b.append("<span class=\"adp-grow\"></span>");
        if (perms.ban()) {
            b.append(p.banned() ? unbanForm(p.name()) : banForm(p.name()));
        }
        return b.append("</div></article>").toString();
    }

    /** The face (opens the 3D skin) with the round selection check on it when the user may use bulk actions. */
    private static String faceWithCheck(String name, String uuid, boolean online, boolean selectable) {
        return "<span class=\"adp-pc-fw\">" + face(name, uuid, online) + (selectable ? dash.qol.QolUi.bulkCheckbox(name) : "") + "</span>";
    }

    private static String face(String name, String uuid, boolean online) {
        return "<button type=\"button\" class=\"adp-pc-face\" data-skin-uuid=\"" + AdpUi.esc(uuid) + "\" data-skin-name=\"" + AdpUi.esc(name)
                + "\" aria-label=\"Preview skin of " + AdpUi.esc(name) + "\" title=\"3D skin preview\">" + AdpUi.avatar(name, uuid, online, 64) + "</button>";
    }

    private static String worldIcon(String dim) {
        return switch (dim) {
            case "nether" -> "local_fire_department";
            case "end" -> "auto_awesome";
            default -> "public";
        };
    }

    private static String link(String href, String icon, String label) {
        return "<a href=\"" + AdpUi.esc(href) + "\" class=\"adp-ico m3b\" aria-label=\"" + label + "\" title=\"" + label + "\" data-m3-soft>" + AdpUi.icon(icon) + "</a>";
    }

    private static String btn(String icon, String label, String tone) {
        return "<button type=\"submit\" class=\"adp-ico\" data-tone=\"" + tone + "\" aria-label=\"" + label + "\" title=\"" + label + "\" data-m3-nobusy>" + AdpUi.icon(icon) + "</button>";
    }

    private static String banForm(String name) {
        return M3.actionForm("ban", M3.confirm("block", "Ban " + name + "?", name + " is disconnected and can’t rejoin until unbanned. The ban is recorded in the audit log.", "Ban player", true)
                + " data-toast=\"" + AdpUi.esc(name) + " was banned\"", btn("block", "Ban", "err"), "player", name);
    }

    private static String unbanForm(String name) {
        return M3.actionForm("unban", M3.confirm("lock_open", "Unban " + name + "?", name + " can join the server again. The change is recorded in the audit log.", "Unban player", false)
                + " data-toast=\"" + AdpUi.esc(name) + " was unbanned\"", btn("lock_open", "Unban", "ok"), "player", name);
    }

    private static String pager(int page, int totalPages, int total, int from, Query q) {
        StringBuilder b = new StringBuilder("<nav class=\"adp-pager\" data-adp-pager aria-label=\"Pages\"><span>Showing ").append(from + 1).append('–').append(Math.min(from + PAGE_SIZE, total))
                .append(" of ").append(total).append(" players</span><div>");
        b.append(page > 1 ? "<a class=\"adp-btn m3b\" data-kind=\"tonal\" href=\"" + AdpUi.esc(href(q, q.filter(), q.sort(), page - 1)) + "\">" + AdpUi.icon("chevron_left") + "<span>Previous</span></a>" : "");
        b.append("<span class=\"adp-page\">").append(page).append(" / ").append(totalPages).append("</span>");
        b.append(page < totalPages ? "<a class=\"adp-btn m3b\" data-kind=\"tonal\" href=\"" + AdpUi.esc(href(q, q.filter(), q.sort(), page + 1)) + "\"><span>Next</span>" + AdpUi.icon("chevron_right") + "</a>" : "");
        return b.append("</div></nav>").toString();
    }
}
