package dash.web;

import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.entity.Player;
import dash.Dash;
import dash.data.PlayerDataManager;
import dash.WebAuth;

import java.net.URLDecoder;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.UUID;

/**
 * Players screen of the "Dash M3 Expressive v2" design: online/offline segmented tabs and player cards with every
 * tool of the classic table (skin preview, linked Dash user, location, IP, inventory, ender chest, teleport, freeze,
 * kick, ban, whitelist).
 */
public class PlayersPage {

    private static final int PAGE_SIZE = 24;

    /** Platform-neutral view of an online player. */
    private record OnlinePlayer(String name, String uuid, String world, int x, int y, int z, int ping, String ip) {
    }

    private static List<OnlinePlayer> onlinePlayers() {
        List<OnlinePlayer> players = new ArrayList<>();
        for (Player p : Bukkit.getOnlinePlayers()) {
            String ip = p.getAddress() != null ? p.getAddress().getAddress().getHostAddress() : "";
            Location loc = p.getLocation();
            players.add(new OnlinePlayer(p.getName(), p.getUniqueId().toString(), p.getWorld().getName(),
                    loc.getBlockX(), loc.getBlockY(), loc.getBlockZ(), p.getPing(), ip));
        }
        return players;
    }

    private static boolean isWhitelisted(String uuid, String name) {
        try {
            return Bukkit.getOfflinePlayer(UUID.fromString(uuid)).isWhitelisted();
        } catch (Exception ignored) {
            return false;
        }
    }

    private static String linkedDashUser(WebAuth auth, String name, String uuid) {
        if (auth == null) {
            return "";
        }
        try {
            WebAuth.UserInfo user = auth.findLinkedUser(name, uuid);
            return user == null ? "" : user.username();
        } catch (Exception ignored) {
            return "";
        }
    }

    public static String render(String query, WebAuth auth) {
        String tab = getQueryParam(query, "tab");
        boolean offlineTab = "offline".equals(tab);
        int page = 1;
        try {
            String raw = getQueryParam(query, "page");
            if (raw != null) page = Math.max(1, Integer.parseInt(raw));
        } catch (NumberFormatException ignored) {
        }
        String q = getQueryParam(query, "q");
        if (q == null) q = "";

        boolean canModerate = HtmlTemplate.can("dash.web.players.moderate");
        boolean canKick = HtmlTemplate.can("dash.web.players.kick");
        boolean canBan = HtmlTemplate.can("dash.web.players.ban");
        boolean canInventoryWrite = HtmlTemplate.can("dash.web.players.inventory.write");
        boolean canWhitelist = HtmlTemplate.can("dash.web.whitelist.manage");
        // Bulk actions: the buttons follow the rights the server checks for the single actions.
        dash.qol.QolPlatform qol = dash.qol.QolPlatform.Holder.current();
        boolean bulkKick = qol != null && HtmlTemplate.can(qol.permissionFor(dash.qol.QolPlatform.KICK));
        boolean bulkWhitelist = qol != null && HtmlTemplate.can(qol.permissionFor(dash.qol.QolPlatform.WHITELIST_ADD));
        boolean bulkMessage = qol != null && HtmlTemplate.can(qol.permissionFor(dash.qol.QolPlatform.MESSAGE));
        boolean bulk = bulkKick || bulkWhitelist || bulkMessage;

        List<OnlinePlayer> online = onlinePlayers();
        Set<String> onlineNames = new HashSet<>();
        for (OnlinePlayer p : online) onlineNames.add(p.name().toLowerCase(Locale.ROOT));

        PlayerDataManager pdm = Dash.getPlayerDataManager();
        List<PlayerDataManager.PlayerInfo> offline = new ArrayList<>();
        if (pdm != null) {
            for (PlayerDataManager.PlayerInfo info : pdm.searchPlayers(q, 2000, 0)) {
                if (info.name() != null && !onlineNames.contains(info.name().toLowerCase(Locale.ROOT))) {
                    offline.add(info);
                }
            }
        }
        int totalOffline = offline.size();
        int totalPages = Math.max(1, (int) Math.ceil(totalOffline / (double) PAGE_SIZE));
        page = Math.min(page, totalPages);
        int from = (page - 1) * PAGE_SIZE;
        List<PlayerDataManager.PlayerInfo> offlinePage = offline.subList(Math.min(from, totalOffline), Math.min(from + PAGE_SIZE, totalOffline));

        StringBuilder html = new StringBuilder(40_000);
        html.append("<style>#pl-root .pl-ip-full{display:none}#pl-root.pl-show-ip .pl-ip-full{display:inline}#pl-root.pl-show-ip .pl-ip-mask{display:none}")
                .append("#pl-root .pl-actions{display:flex;align-items:center;gap:6px;flex-wrap:wrap}#pl-root .pl-actions form{display:contents}</style>")
                .append("<div id=\"pl-root\" data-screen-label=\"Players\" style=\"display:flex;flex-direction:column;gap:16px\">")
                .append("<div style=\"display:flex;align-items:center;gap:12px;flex-wrap:wrap\"><div id=\"pl-tabs\" role=\"tablist\" style=\"display:flex;gap:2px;max-width:100%;overflow-x:auto;scrollbar-width:none\">")
                .append(tabButton(0, "online", "Online", online.size(), !offlineTab))
                .append(tabButton(1, "offline", "Offline", totalOffline, offlineTab))
                .append("</div><span style=\"flex:1\"></span>")
                .append("<button type=\"button\" id=\"pl-ip-toggle\" aria-pressed=\"false\" style=\"height:48px;padding:0 16px;border:1px solid var(--ol);border-radius:20px;background:transparent;color:var(--onv);font-size:13px;font-weight:600;display:flex;align-items:center;gap:6px;cursor:pointer\" style-hover=\"background:var(--scl)\"><span class=\"material-symbols-rounded\" aria-hidden=\"true\" style=\"font-size:18px\">visibility</span><span>Show IPs</span></button>")
                .append("<label class=\"m3-grow-m\" style=\"display:flex;align-items:center;gap:8px;height:48px;padding:0 16px;border-radius:24px;border:1px solid var(--ol);flex:1 1 220px;max-width:320px;min-width:0;color:var(--onv);box-sizing:border-box\"><span class=\"material-symbols-rounded\" aria-hidden=\"true\" style=\"font-size:20px\">person_search</span>")
                .append("<input id=\"pl-q\" type=\"search\" aria-label=\"Search players\" value=\"").append(M3.esc(q)).append("\" autocomplete=\"off\" placeholder=\"Search name or UUID…\" style=\"border:0;background:none;outline:none;color:var(--on);font-size:15px;flex:1;min-width:0;padding:0;box-shadow:none\"></label></div>");
        html.append(dash.qol.QolUi.bulkBar("", bulkKick, bulkWhitelist, bulkMessage));

        // Online cards
        html.append("<div data-pl-view=\"online\" style=\"display:").append(offlineTab ? "none" : "grid")
                .append(";grid-template-columns:repeat(auto-fill,minmax(min(360px,100%),1fr));gap:16px\">");
        for (OnlinePlayer p : online) {
            if (!q.isEmpty() && !p.name().toLowerCase(Locale.ROOT).contains(q.toLowerCase(Locale.ROOT)) && !p.uuid().contains(q)) continue;
            String pingColor = p.ping() < 100 ? "var(--ok)" : p.ping() < 200 ? "var(--warn)" : "var(--e)";
            StringBuilder actions = new StringBuilder();
            String enc = urlEncode(p.name());
            actions.append(iconLink("/players/" + enc + "/inventory", "backpack", "Inventory"));
            if (canInventoryWrite) actions.append(iconLink("/players/" + enc + "/enderchest", "inventory_2", "Ender chest"));
            if (canModerate) {
                actions.append(iconLink("/players/" + enc + "/teleport", "my_location", "Teleport"));
                actions.append(M3.actionForm("freeze", "data-toast=\"Toggled freeze for " + M3.esc(p.name()) + "\"",
                        iconButton("ac_unit", "Freeze / unfreeze", "var(--sc2)", "var(--osc2)"), "player", p.name()));
            }
            if (canKick) {
                actions.append(M3.actionForm("kick", M3.confirm("logout", "Kick " + p.name() + "?", p.name() + " is disconnected and can rejoin right away.", "Kick", false)
                                + " data-toast=\"Kicked " + M3.esc(p.name()) + "\"",
                        iconButton("logout", "Kick", "var(--warnc)", "var(--onwarnc)"), "player", p.name()));
            }
            if (canBan) actions.append(banForm(p.name()));
            html.append(card(p.name(), p.uuid(), true, "Online · " + p.world(), linkedDashUser(auth, p.name(), p.uuid()),
                    "PING", p.ping() + " ms", pingColor, "LOCATION", p.world() + " · " + p.x() + " " + p.y() + " " + p.z(),
                    p.ip(), "", actions.toString(), bulk));
        }
        html.append("</div>");

        // Offline cards
        SimpleDateFormat fmt = new SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.ROOT);
        html.append("<div data-pl-view=\"offline\" style=\"display:").append(offlineTab ? "grid" : "none")
                .append(";grid-template-columns:repeat(auto-fill,minmax(min(360px,100%),1fr));gap:16px\">");
        for (PlayerDataManager.PlayerInfo info : offlinePage) {
            int sessions = pdm == null ? 0 : pdm.getSessionCount(info.uuid());
            String lastIp = "";
            if (pdm != null) {
                List<PlayerDataManager.SessionInfo> recent = pdm.getPlayerSessions(info.uuid(), 1);
                if (!recent.isEmpty() && recent.get(0).ipAddress() != null) lastIp = recent.get(0).ipAddress();
            }
            boolean wl = isWhitelisted(info.uuid(), info.name());
            StringBuilder actions = new StringBuilder();
            actions.append(iconLink("/players/" + urlEncode(info.name()) + "/profile", "person", "Profile"));
            if (canWhitelist) {
                actions.append(M3.actionForm(wl ? "whitelist_remove" : "whitelist_add",
                        "data-toast=\"" + M3.esc(info.name()) + (wl ? " removed from the whitelist" : " added to the whitelist") + "\"",
                        iconButton(wl ? "person_remove" : "verified_user", wl ? "Remove from whitelist" : "Add to whitelist", "var(--sc2)", "var(--osc2)"),
                        "player", info.name()));
            }
            boolean banned = isBanned(info.name());
            if (canBan) actions.append(banned ? unbanForm(info.name()) : banForm(info.name()));
            html.append(card(info.name(), info.uuid(), false, "Last seen " + lastSeen(info.lastJoin(), fmt), linkedDashUser(auth, info.name(), info.uuid()),
                    "PLAYTIME", info.getFormattedPlaytime(), "var(--on)", "SESSIONS", String.valueOf(sessions),
                    lastIp, (banned ? M3.chip("Banned", "err") : "") + (wl ? M3.chip("Whitelisted", "ok") : ""), actions.toString(), bulk));
        }
        html.append("</div>");

        html.append("<div id=\"pl-empty\" style=\"padding:48px;text-align:center;color:var(--onv);background:var(--scl);border-radius:28px;display:none\"></div>");

        if (totalPages > 1) {
            html.append("<div data-pl-pager style=\"display:").append(offlineTab ? "flex" : "none")
                    .append(";align-items:center;gap:12px;flex-wrap:wrap\"><span style=\"flex:1;font-size:13px;color:var(--onv)\">Showing ")
                    .append(from + 1).append('–').append(Math.min(from + PAGE_SIZE, totalOffline)).append(" of ").append(totalOffline)
                    .append(" players</span><div style=\"display:flex;gap:2px\">")
                    .append(pagerLink(page > 1, "/players?tab=offline&page=" + (page - 1) + (q.isEmpty() ? "" : "&q=" + urlEncode(q)), "chevron_left", "Previous", true))
                    .append("<span style=\"height:48px;padding:0 16px;display:flex;align-items:center;background:var(--sch);color:var(--onv);font:600 12px 'JetBrains Mono',monospace;border-radius:6px\">")
                    .append(page).append(" / ").append(totalPages).append("</span>")
                    .append(pagerLink(page < totalPages, "/players?tab=offline&page=" + (page + 1) + (q.isEmpty() ? "" : "&q=" + urlEncode(q)), "chevron_right", "Next", false))
                    .append("</div></div>");
        }
        html.append("</div>");
        html.append(script(offlineTab));
        return HtmlTemplate.page("Players", "/players", html.toString());
    }

    private static String tabButton(int i, String id, String label, int count, boolean on) {
        String radius = on ? "24px" : (i > 0 ? "8px 24px 24px 8px" : "24px 8px 8px 24px");
        return "<button type=\"button\" role=\"tab\" aria-selected=\"" + on + "\" data-pl-tab=\"" + id + "\" data-i=\"" + i + "\" style=\"height:48px;padding:0 20px;border:0;border-radius:" + radius
                + ";background:" + (on ? "var(--p)" : "var(--sch)") + ";color:" + (on ? "var(--op)" : "var(--onv)")
                + ";font-size:15px;font-weight:600;cursor:pointer;display:flex;align-items:center;gap:8px;flex:none;transition:border-radius .3s var(--exp),background .25s\">" + label
                + "<span data-count style=\"min-width:24px;height:24px;padding:0 6px;border-radius:12px;background:" + (on ? "rgba(0,0,0,.18)" : "var(--schh)")
                + ";font:600 12px/24px 'JetBrains Mono',monospace;box-sizing:border-box\">" + count + "</span></button>";
    }

    private static String pagerLink(boolean enabled, String href, String icon, String label, boolean left) {
        String radius = left ? "20px 6px 6px 20px" : "6px 20px 20px 6px";
        String style = "height:48px;padding:0 14px;border:0;border-radius:" + radius + ";background:var(--sch);color:var(--onv);display:flex;align-items:center;gap:4px;font-weight:600";
        String inner = left ? "<span class=\"material-symbols-rounded\" style=\"font-size:20px\">" + icon + "</span>" + label
                : label + "<span class=\"material-symbols-rounded\" style=\"font-size:20px\">" + icon + "</span>";
        if (!enabled) {
            return "<span style=\"" + style + ";opacity:.38\">" + inner + "</span>";
        }
        return "<a href=\"" + M3.esc(href) + "\" class=\"m3b\" style=\"" + style + "\" style-active=\"border-radius:20px\" style-hover=\"background:var(--schh)\">" + inner + "</a>";
    }

    private static final String ICON_BTN = "width:48px;height:48px;border-radius:24px;border:0;background:var(--bg);color:var(--on);display:grid;place-items:center;cursor:pointer;flex:none";

    private static String iconLink(String href, String icon, String label) {
        return "<a href=\"" + M3.esc(href) + "\" title=\"" + label + "\" aria-label=\"" + label + "\" class=\"m3b\" style=\"" + ICON_BTN
                + "\" style-hover=\"background:var(--sch);color:var(--on)\"><span class=\"material-symbols-rounded\" style=\"font-size:20px\">" + icon + "</span></a>";
    }

    private static String iconButton(String icon, String label, String hoverBg, String hoverFg) {
        return "<button type=\"submit\" title=\"" + label + "\" aria-label=\"" + label + "\" data-m3-nobusy style=\"" + ICON_BTN + "\" style-hover=\"background:" + hoverBg
                + ";color:" + hoverFg + "\"><span class=\"material-symbols-rounded\" style=\"font-size:20px\">" + icon + "</span></button>";
    }

    private static boolean isBanned(String name) {
        try {
            return Bukkit.getBanList(org.bukkit.BanList.Type.NAME).isBanned(name);
        } catch (Throwable ignored) {
            return false;
        }
    }

    private static String unbanForm(String name) {
        return M3.actionForm("unban", M3.confirm("lock_open", "Unban " + name + "?",
                        name + " can join the server again. The change is recorded in the audit log.", "Unban player", false)
                        + " data-toast=\"" + M3.esc(name) + " was unbanned\"",
                iconButton("lock_open", "Unban", "var(--okc)", "var(--onokc)"), "player", name);
    }

    private static String banForm(String name) {
        return M3.actionForm("ban", M3.confirm("block", "Ban " + name + "?",
                        name + " is disconnected and can’t rejoin until unbanned. The ban is recorded in the audit log.", "Ban player", true)
                        + " data-toast=\"" + M3.esc(name) + " was banned\"",
                iconButton("block", "Ban", "var(--ec)", "var(--oec)"), "player", name);
    }

    /** Player face inside the design's avatar shape; the runtime picks the first skin service that answers. */
    private static String skinAvatar(String name, String uuid, boolean online) {
        String[] pal = M3.AV[Math.floorMod(M3.indexFor(name), M3.AV.length)];
        String letter = name == null || name.isEmpty() ? "?" : name.substring(0, 1).toUpperCase(Locale.ROOT);
        return "<button type=\"button\" data-skin-uuid=\"" + M3.esc(uuid) + "\" data-skin-name=\"" + M3.esc(name) + "\" aria-label=\"Preview skin of " + M3.esc(name)
                + "\" title=\"3D skin preview\" style=\"position:relative;width:64px;height:64px;flex:none;border:0;padding:0;background:none;cursor:zoom-in\">"
                + M3.shapeSvg(M3.indexFor(name), 64, pal[0], "position:absolute;inset:0")
                + "<span style=\"position:absolute;inset:0;display:grid;place-items:center;font-weight:800;font-size:24px;color:" + pal[1] + "\">" + M3.esc(letter) + "</span>"
                + "<img data-m3-head=\"" + M3.esc(name) + "\" data-m3-uuid=\"" + M3.esc(uuid) + "\" alt=\"\" style=\"position:absolute;left:16px;top:16px;width:32px;height:32px;border-radius:7px;image-rendering:pixelated;box-shadow:0 1px 3px rgba(0,0,0,.35);opacity:0;transition:opacity .3s\">"
                + "<span style=\"position:absolute;right:2px;bottom:2px;width:16px;height:16px;border-radius:8px;background:" + (online ? "var(--ok)" : "var(--ol)") + ";border:3px solid var(--scl)\"></span></button>";
    }

    private static String card(String name, String uuid, boolean online, String status, String linkedUser, String k1, String v1, String v1c,
                               String k2, String v2, String ip, String badge, String actions, boolean bulk) {
        String safe = M3.esc(name);
        String enc = urlEncode(name);
        StringBuilder html = new StringBuilder(3_200);
        html.append("<article data-pl-name=\"").append(M3.esc((name + " " + uuid).toLowerCase(Locale.ROOT)))
                .append("\" style=\"background:var(--scl);border-radius:28px;padding:20px;display:flex;flex-direction:column;gap:16px;transition:border-radius .3s var(--std),background .2s\" style-hover=\"border-radius:32px;background:var(--scn)\">")
                .append("<div style=\"display:flex;align-items:center;gap:14px\">")
                .append(bulk ? dash.qol.QolUi.bulkCheckbox(name) : "")
                .append(skinAvatar(name, uuid, online))
                .append("<a href=\"/players/").append(enc).append("/profile\" class=\"m3b\" style=\"flex:1;min-width:0;color:var(--on)\"><div style=\"display:flex;align-items:center;gap:8px;min-width:0\"><span style=\"font-size:17px;line-height:24px;font-weight:650;white-space:nowrap;overflow:hidden;text-overflow:ellipsis\">").append(safe)
                .append("</span>").append(badge).append("</div><div style=\"font-size:12.5px;color:var(--onv);white-space:nowrap;overflow:hidden;text-overflow:ellipsis\">").append(M3.esc(status)).append("</div></a>")
                .append("<a href=\"/players/").append(enc).append("/profile\" aria-label=\"Open profile\" tabindex=\"-1\" aria-hidden=\"true\" class=\"m3b\" style=\"").append(ICON_BTN).append("\" style-hover=\"background:var(--sch)\"><span class=\"material-symbols-rounded\" style=\"font-size:20px\">chevron_right</span></a></div>");
        if (!linkedUser.isEmpty()) {
            html.append("<a href=\"/users\" class=\"m3b\" title=\"Manage the linked Dash user\" style=\"align-self:flex-start;height:28px;padding:0 12px;border-radius:14px;background:var(--tc);color:var(--otc);font-size:12px;font-weight:700;display:flex;align-items:center;gap:6px\"><span class=\"material-symbols-rounded\" style=\"font-size:16px\">link</span>Dash user ")
                    .append(M3.esc(linkedUser)).append("</a>");
        }
        html.append("<div style=\"display:grid;grid-template-columns:1fr 1fr;gap:8px\">")
                .append(stat(k1, v1, v1c)).append(stat(k2, v2, "var(--on)")).append("</div>")
                .append("<div style=\"display:flex;align-items:center;gap:8px;font:12px 'JetBrains Mono',monospace;color:var(--onv);min-width:0\"><span title=\"UUID\" style=\"white-space:nowrap\">")
                .append(M3.esc(uuid.length() > 8 ? uuid.substring(0, 8) + "…" : uuid)).append("</span>");
        if (!ip.isEmpty()) {
            html.append("<span style=\"opacity:.5\">·</span><span title=\"IP address\" style=\"white-space:nowrap;overflow:hidden;text-overflow:ellipsis\"><span class=\"pl-ip-mask\">")
                    .append(M3.esc(maskIp(ip))).append("</span><span class=\"pl-ip-full\">").append(M3.esc(ip)).append("</span></span>");
        }
        html.append("</div><div class=\"pl-actions\">").append(actions).append("</div></article>");
        return html.toString();
    }

    private static String stat(String label, String value, String color) {
        return "<div style=\"background:var(--bg);border-radius:16px;padding:10px 12px;min-width:0\"><div style=\"font-size:11px;font-weight:600;letter-spacing:.5px;color:var(--onv)\">" + label
                + "</div><div style=\"font-size:14px;font-weight:600;color:" + color + ";white-space:nowrap;overflow:hidden;text-overflow:ellipsis\" title=\"" + M3.esc(value) + "\">" + M3.esc(value) + "</div></div>";
    }

    private static String script(boolean offlineTab) {
        return "<script>(function(){\n"
                + "var tab='" + (offlineTab ? "offline" : "online") + "',q=document.getElementById('pl-q'),empty=document.getElementById('pl-empty'),root=document.getElementById('pl-root');\n"
                + "var tabs=[].slice.call(document.querySelectorAll('[data-pl-tab]'));\n"
                + "function apply(){var term=q.value.trim().toLowerCase(),shown=0;\n"
                + " [].forEach.call(document.querySelectorAll('[data-pl-view]'),function(v){var on=v.getAttribute('data-pl-view')===tab;v.style.display=on?'grid':'none';\n"
                + "  if(on)[].forEach.call(v.children,function(c){var m=!term||c.getAttribute('data-pl-name').indexOf(term)>=0;c.style.display=m?'':'none';if(m)shown++;});});\n"
                + " var pg=document.querySelector('[data-pl-pager]');if(pg)pg.style.display=tab==='offline'?'flex':'none';\n"
                + " empty.style.display=shown?'none':'block';empty.textContent='';var eic=document.createElement('span');eic.className='material-symbols-rounded';eic.setAttribute('aria-hidden','true');eic.style.cssText='font-size:36px;display:block;margin-bottom:6px';eic.textContent=term?'search_off':'group_off';empty.appendChild(eic);empty.appendChild(document.createTextNode(term?'No players match \\u201c'+q.value.trim()+'\\u201d.':(tab==='online'?'No players online.':'No offline players recorded yet.')));}\n"
                + "tabs.forEach(function(b){b.addEventListener('click',function(){tab=b.getAttribute('data-pl-tab');tabs.forEach(function(x){var on=x===b,i=+x.getAttribute('data-i');\n"
                + " x.style.borderRadius=on?'24px':(i?'8px 24px 24px 8px':'24px 8px 8px 24px');x.style.background=on?'var(--p)':'var(--sch)';x.style.color=on?'var(--op)':'var(--onv)';x.setAttribute('aria-selected',String(on));x.querySelector('[data-count]').style.background=on?'rgba(0,0,0,.18)':'var(--schh)';});\n"
                + " try{var u=new URL(location.href);u.searchParams.set('tab',tab);if(tab==='online')u.searchParams.delete('page');history.replaceState(null,'',u.pathname+u.search);}catch(_){}apply();\n"
                + " if(!m3.reduced())[].forEach.call(document.querySelectorAll('[data-pl-view=\"'+tab+'\"]>*'),function(c,i){if(c.style.display!=='none'&&c.animate)c.animate([{opacity:0,transform:'translateY(12px)'},{opacity:1,transform:'none'}],{duration:240,delay:Math.min(i,8)*24,easing:m3.STD,fill:'backwards'});});});});\n"
                + "q.addEventListener('input',apply);q.addEventListener('keydown',function(e){if(e.key==='Enter'&&tab==='offline'){e.preventDefault();m3.go('/players?tab=offline&q='+encodeURIComponent(q.value.trim()));}});\n"
                + "var ipt=document.getElementById('pl-ip-toggle');function ipState(on){root.classList.toggle('pl-show-ip',on);ipt.setAttribute('aria-pressed',String(on));ipt.querySelector('.material-symbols-rounded').textContent=on?'visibility_off':'visibility';ipt.lastChild.textContent=on?'Hide IPs':'Show IPs';}\n"
                + "ipState(m3.store('dash.players.ip')==='1');ipt.addEventListener('click',function(){var on=!root.classList.contains('pl-show-ip');ipState(on);m3.store('dash.players.ip',on?'1':'0');});\n"
                + "root.addEventListener('click',function(e){var b=e.target.closest('[data-skin-uuid]');if(!b)return;e.preventDefault();skin(b.getAttribute('data-skin-uuid'),b.getAttribute('data-skin-name'));});\n"
                + "function skin(uuid,name){var host=document.getElementById('m3-root')||document.body,scrim=document.createElement('div'),wrap=document.createElement('div'),viewer=null;\n"
                + " scrim.style.cssText='position:absolute;inset:0;background:rgba(0,0,0,.45);z-index:60;animation:m3fade .25s';wrap.style.cssText='position:absolute;inset:0;z-index:61;display:flex;align-items:center;justify-content:center;padding:24px;pointer-events:none';\n"
                + " wrap.innerHTML='<div role=\"dialog\" aria-modal=\"true\" aria-labelledby=\"pl-skin-title\" style=\"pointer-events:auto;width:100%;max-width:360px;background:var(--sch);border-radius:32px;padding:20px;display:flex;flex-direction:column;align-items:center;gap:12px;box-shadow:0 20px 60px rgba(0,0,0,.4);animation:m3pop .5s cubic-bezier(.38,1.21,.22,1)\"><div data-n id=\"pl-skin-title\" style=\"font-size:22px;font-weight:700;font-variation-settings:\\'wdth\\' 115\"></div><canvas width=\"280\" height=\"340\" style=\"cursor:grab;touch-action:none\"></canvas><img hidden alt=\"\" style=\"max-height:320px;image-rendering:pixelated\"><div style=\"display:flex;gap:8px\"><a data-p class=\"m3b\" style=\"height:40px;padding:0 16px;border-radius:20px;background:var(--sc2);color:var(--osc2);font-weight:600;display:flex;align-items:center;gap:6px\"><span class=\"material-symbols-rounded\" style=\"font-size:18px\">person</span>Profile</a><button type=\"button\" data-x style=\"height:40px;padding:0 18px;border:0;border-radius:20px;background:var(--p);color:var(--op);font-weight:600;cursor:pointer\">Close</button></div></div>';\n"
                + " wrap.querySelector('[data-n]').textContent=name;wrap.querySelector('[data-p]').setAttribute('href',m3.url('/players/'+encodeURIComponent(name)+'/profile'));host.appendChild(scrim);host.appendChild(wrap);\n"
                + " m3.skin3d({canvas:wrap.querySelector('canvas'),img:wrap.querySelector('img'),name:name,uuid:uuid,width:280,height:340}).then(function(v){viewer=v;});\n"
                + " var opener=document.activeElement;function close(){if(viewer){try{viewer.dispose();}catch(_){}}document.removeEventListener('keydown',key);var rm=m3.reduced();if(!rm&&wrap.firstChild.animate){wrap.firstChild.animate([{opacity:1,transform:'none'},{opacity:0,transform:'scale(.92)'}],{duration:160,easing:'cubic-bezier(.3,0,1,1)',fill:'forwards'});scrim.animate([{opacity:1},{opacity:0}],{duration:160,fill:'forwards'});setTimeout(function(){scrim.remove();wrap.remove();},160);}else{scrim.remove();wrap.remove();}if(opener&&opener.focus&&opener.isConnected)opener.focus({preventScroll:true});}function key(e){if(e.key==='Escape')close();}\n"
                + " document.addEventListener('keydown',key);scrim.addEventListener('click',close);wrap.querySelector('[data-x]').addEventListener('click',close);wrap.querySelector('[data-p]').addEventListener('click',close);m3.onLeave(close);setTimeout(function(){var x=wrap.querySelector('[data-x]');if(x)x.focus({preventScroll:true});},30);}\n"
                + "apply();\n"
                + "m3.live('[data-pl-view=\"online\"]',10000);\n"
                + "m3.pageOn('m3:live',function(){var v=document.querySelector('[data-pl-view=\"online\"]'),t=document.querySelector('[data-pl-tab=\"online\"] [data-count]');if(v&&t)t.textContent=v.children.length;apply();});\n"
                + "})();</script>";
    }

    static String maskIp(String ip) {
        if (ip == null || ip.isBlank()) return "Unknown";
        String[] parts = ip.split("\\.");
        if (parts.length == 4) return parts[0] + "." + parts[1] + ".xxx.xxx";
        int colon = ip.indexOf(':');
        if (colon > 0) {
            int second = ip.indexOf(':', colon + 1);
            return (second > 0 ? ip.substring(0, second) : ip.substring(0, colon)) + ":xxxx:…";
        }
        return ip;
    }

    /** "2 hours ago", "Yesterday, 22:10", or the date for older visits (design wording). */
    static String lastSeen(long millis, SimpleDateFormat fallback) {
        long diff = System.currentTimeMillis() - millis;
        if (diff < 0) diff = 0;
        long minutes = diff / 60_000L;
        if (minutes < 1) return "just now";
        if (minutes < 60) return minutes + (minutes == 1 ? " minute ago" : " minutes ago");
        long hours = minutes / 60;
        if (hours < 24) return hours + (hours == 1 ? " hour ago" : " hours ago");
        long days = hours / 24;
        if (days == 1) return "Yesterday, " + new SimpleDateFormat("HH:mm", Locale.ROOT).format(new Date(millis));
        if (days < 7) return days + " days ago";
        return new SimpleDateFormat("MMM d, HH:mm", Locale.ENGLISH).format(new Date(millis));
    }

    private static String getQueryParam(String query, String key) {
        if (query == null || query.isBlank()) {
            return null;
        }
        for (String part : query.split("&")) {
            String[] pair = part.split("=", 2);
            if (pair.length == 2 && key.equals(pair[0])) {
                try {
                    return URLDecoder.decode(pair[1], StandardCharsets.UTF_8);
                } catch (Exception ignored) {
                    return null;
                }
            }
        }
        return null;
    }

    private static String urlEncode(String text) {
        return URLEncoder.encode(text, StandardCharsets.UTF_8).replace("+", "%20");
    }
}
