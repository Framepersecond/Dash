package dash.web;

import org.bukkit.BanEntry;
import org.bukkit.Bukkit;
import org.bukkit.OfflinePlayer;
import org.bukkit.entity.Player;
import dash.Dash;
import dash.FreezeManager;
import dash.WebAuth;
import dash.data.PlayerDataManager;
import dash.web.adp.AdpUi;
import dash.web.adp.ProfileView;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

/** Player profile: the Paper side collects the facts, {@link ProfileView} draws the dossier (identical in all three projects). */
public class PlayerProfilePage {

    private static boolean isWhitelisted(String uuid) {
        try {
            UUID id = UUID.fromString(uuid);
            return dash.pumpkin.Pumpkin.active() ? dash.pumpkin.Pumpkin.allowed().stream().anyMatch(p -> p.id().equals(id)) : Bukkit.getOfflinePlayer(id).isWhitelisted();
        } catch (Exception ignored) {
            return false;
        }
    }

    private static ProfileView.Ban banOf(String name) {
        try {
            dash.ServerActions.Ban e = dash.ServerActions.banOf(name);
            if (e == null) {
                return null;
            }
            return new ProfileView.Ban(e.reason(), e.source(), e.created(), e.expires());
        } catch (Throwable ignored) {
            return null;
        }
    }

    public static String render(String playerName) {
        return render(playerName, null);
    }

    public static String render(String playerName, WebAuth auth) {
        PlayerDataManager pdm = Dash.getPlayerDataManager();
        if (pdm == null) {
            return notFound(playerName, "Player data is not available yet", "The player database has not been initialised on this server.");
        }
        PlayerDataManager.PlayerInfo info = pdm.getPlayerInfo(playerName);
        if (info == null) {
            return notFound(playerName, "Player not found", "No data recorded for “" + playerName + "” yet.");
        }
        String name = info.name();
        Player live = Bukkit.getPlayerExact(name);
        long now = System.currentTimeMillis();
        List<ProfileView.Session> sessions = new ArrayList<>();
        for (PlayerDataManager.SessionInfo s : pdm.getPlayerSessions(info.uuid(), 40)) {
            String ip = s.ipAddress();
            if ((ip == null || ip.isEmpty()) && s.leaveTime() == 0 && live != null && live.getAddress() != null) {
                ip = live.getAddress().getAddress().getHostAddress();
            }
            sessions.add(new ProfileView.Session(s.joinTime(), s.leaveTime(), ip));
        }
        List<ProfileView.Note> notes = new ArrayList<>();
        for (PlayerDataManager.NoteInfo n : pdm.getPlayerNotes(info.uuid())) {
            notes.add(new ProfileView.Note(n.id(), n.adminName(), n.note(), n.createdAt()));
        }
        String linked = "";
        if (auth != null) {
            WebAuth.UserInfo user = auth.findLinkedUser(name, info.uuid());
            if (user != null) {
                linked = user.username() + " · " + user.role();
            }
        }
        long playtime = info.totalPlaytime();
        // the stored total already includes the running session of an online player (PlayerDataManager.withLive); it can never be
        // smaller than the play time the listed sessions prove
        playtime = Math.max(playtime, ProfileView.provenMillis(sessions, now, live != null));
        String world = "";
        int x = 0, y = 0, z = 0, ping = 0;
        String ip = "";
        if (live != null) {
            world = dash.Worlds.name(live.getWorld());
            x = live.getLocation().getBlockX();
            y = live.getLocation().getBlockY();
            z = live.getLocation().getBlockZ();
            ping = live.getPing();
            ip = live.getAddress() == null ? "" : live.getAddress().getAddress().getHostAddress();
        }
        ProfileView.Data data = new ProfileView.Data(name, info.uuid(), live != null, info.firstJoin(), info.lastJoin(), playtime, pdm.getSessionCount(info.uuid()), sessions, notes, linked,
                isWhitelisted(info.uuid()), banOf(name), ip, world, x, y, z, ping, live != null && live.isOp(), live != null && FreezeManager.isFrozen(live.getUniqueId()));
        ProfileView.Perms perms = new ProfileView.Perms(HtmlTemplate.can("dash.web.players.kick"), HtmlTemplate.can("dash.web.players.ban"), HtmlTemplate.can("dash.web.players.notes"),
                HtmlTemplate.can("dash.web.players.moderate"), HtmlTemplate.can("dash.web.whitelist.manage"), HtmlTemplate.can("dash.web.guardian.read"),
                HtmlTemplate.can("dash.web.chatmod.read"), HtmlTemplate.can("dash.web.players.read"));
        return HtmlTemplate.page(name + " - Profile", "/players/" + name + "/profile", ProfileView.render(data, perms, now),
                new HtmlTemplate.Header("profile", name, "Players", "/players"));
    }

    private static String notFound(String playerName, String title, String body) {
        String html = "<div class=\"adp\" data-screen-label=\"Player profile\">" + AdpUi.styles() + AdpUi.empty("person_off", title, body,
                "<a href=\"/players\" class=\"adp-btn m3b\" data-m3-soft>" + AdpUi.icon("arrow_back") + "<span>Back to players</span></a>") + "</div>";
        return HtmlTemplate.page(title, "/players/" + playerName + "/profile", html,
                new HtmlTemplate.Header("profile", playerName == null ? "Player" : playerName, "Players", "/players"));
    }
}
