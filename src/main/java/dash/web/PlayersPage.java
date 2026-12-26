package dash.web;

import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.OfflinePlayer;
import org.bukkit.entity.Player;
import dash.Dash;
import dash.FreezeManager;
import dash.WebAuth;
import dash.data.PlayerDataManager;
import dash.web.adp.PlayersView;

import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.UUID;

/**
 * Players screen: the Paper side collects who is online, who has been here and who is banned or whitelisted; the
 * markup, filters and sorting are {@link PlayersView} (identical in all three projects).
 */
public class PlayersPage {

    public static String render(String query, WebAuth auth) {
        int page = 1;
        try {
            String raw = getQueryParam(query, "page");
            if (raw != null) page = Math.max(1, Integer.parseInt(raw));
        } catch (NumberFormatException ignored) {
        }
        PlayersView.Query q = new PlayersView.Query("offline".equals(getQueryParam(query, "tab")), getQueryParam(query, "q"),
                getQueryParam(query, "f"), getQueryParam(query, "s"), page);

        dash.qol.QolPlatform qol = dash.qol.QolPlatform.Holder.current();
        PlayersView.Perms perms = new PlayersView.Perms(HtmlTemplate.can("dash.web.players.moderate"), HtmlTemplate.can("dash.web.players.kick"),
                HtmlTemplate.can("dash.web.players.ban"), HtmlTemplate.can("dash.web.players.inventory.write"), HtmlTemplate.can("dash.web.whitelist.manage"),
                qol != null && HtmlTemplate.can(qol.permissionFor(dash.qol.QolPlatform.KICK)),
                qol != null && HtmlTemplate.can(qol.permissionFor(dash.qol.QolPlatform.WHITELIST_ADD)),
                qol != null && HtmlTemplate.can(qol.permissionFor(dash.qol.QolPlatform.MESSAGE)));

        long now = System.currentTimeMillis();
        PlayerDataManager pdm = Dash.getPlayerDataManager();
        Set<String> whitelist = new HashSet<>();
        try {
            for (OfflinePlayer op : Bukkit.getWhitelistedPlayers()) {
                if (op.getName() != null) whitelist.add(op.getName().toLowerCase(Locale.ROOT));
            }
        } catch (Throwable ignored) {
        }

        List<PlayersView.Online> online = new ArrayList<>();
        Set<String> onlineNames = new HashSet<>();
        for (Player p : Bukkit.getOnlinePlayers()) {
            String uuid = p.getUniqueId().toString();
            Location loc = p.getLocation();
            String ip = p.getAddress() != null ? p.getAddress().getAddress().getHostAddress() : "";
            long joined = now;
            long playtime = 0;
            if (pdm != null) {
                List<PlayerDataManager.SessionInfo> recent = pdm.getPlayerSessions(uuid, 1);
                if (!recent.isEmpty() && recent.get(0).leaveTime() == 0) joined = recent.get(0).joinTime();
                PlayerDataManager.PlayerInfo info = pdm.getPlayerInfo(uuid);
                if (info != null) playtime = info.totalPlaytime();
            }
            online.add(new PlayersView.Online(p.getName(), uuid, p.getWorld().getName(), loc.getBlockX(), loc.getBlockY(), loc.getBlockZ(), p.getPing(), ip,
                    linkedDashUser(auth, p.getName(), uuid), p.isOp(), FreezeManager.isFrozen(p.getUniqueId()), whitelist.contains(p.getName().toLowerCase(Locale.ROOT)),
                    joined, playtime));
            onlineNames.add(p.getName().toLowerCase(Locale.ROOT));
        }

        List<PlayersView.Offline> offline = new ArrayList<>();
        if (pdm != null) {
            for (PlayerDataManager.PlayerInfo info : pdm.searchPlayers("", 5000, 0)) {
                if (info.name() == null || onlineNames.contains(info.name().toLowerCase(Locale.ROOT))) continue;
                offline.add(new PlayersView.Offline(info.name(), info.uuid(), info.firstJoin(), info.lastJoin(), info.totalPlaytime(), -1, "", "",
                        isBanned(info.name()), whitelist.contains(info.name().toLowerCase(Locale.ROOT))));
            }
        }
        String html = PlayersView.render(online, offline, Bukkit.getMaxPlayers(), perms, q, now, row -> {
            int sessions = pdm == null ? 0 : pdm.getSessionCount(row.uuid());
            String lastIp = "";
            if (pdm != null) {
                List<PlayerDataManager.SessionInfo> recent = pdm.getPlayerSessions(row.uuid(), 1);
                if (!recent.isEmpty() && recent.get(0).ipAddress() != null) lastIp = recent.get(0).ipAddress();
            }
            return new PlayersView.Offline(row.name(), row.uuid(), row.firstJoin(), row.lastJoin(), row.playtimeMs(), sessions, lastIp,
                    linkedDashUser(auth, row.name(), row.uuid()), row.banned(), row.whitelisted());
        });
        return HtmlTemplate.page("Players", "/players", html);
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

    private static boolean isBanned(String name) {
        try {
            return Bukkit.getBanList(org.bukkit.BanList.Type.NAME).isBanned(name);
        } catch (Throwable ignored) {
            return false;
        }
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

    static String maskIp(String ip) {
        return dash.web.adp.AdpUi.maskIp(ip);
    }

    static String lastSeen(long millis, java.text.SimpleDateFormat fallback) {
        return dash.web.adp.AdpUi.ago(millis, System.currentTimeMillis());
    }
}
