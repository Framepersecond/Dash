package dash.web;

import org.bukkit.Bukkit;
import org.bukkit.OfflinePlayer;
import org.bukkit.entity.Player;
import dash.Dash;
import dash.WebAuth;
import dash.data.PlayerDataManager;

import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.List;
import java.util.Locale;
import java.util.UUID;

/** Player profile screen of the "Dash M3 Expressive v2" design. */
public class PlayerProfilePage {

    private static boolean isOnline(String name) {
        return Bukkit.getPlayerExact(name) != null;
    }

    private static boolean isWhitelisted(String uuid, String name) {
        try {
            OfflinePlayer op = Bukkit.getOfflinePlayer(UUID.fromString(uuid));
            return op.isWhitelisted();
        } catch (Exception ignored) {
            return false;
        }
    }

    private static String currentIp(String name) {
        Player p = Bukkit.getPlayerExact(name);
        return p != null && p.getAddress() != null ? p.getAddress().getAddress().getHostAddress() : null;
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

        boolean canKick = HtmlTemplate.can("dash.web.players.kick");
        boolean canBan = HtmlTemplate.can("dash.web.players.ban");
        boolean canNotes = HtmlTemplate.can("dash.web.players.notes");
        boolean canModerate = HtmlTemplate.can("dash.web.players.moderate");
        boolean canWhitelist = HtmlTemplate.can("dash.web.whitelist.manage");
        String name = info.name();
        String safe = M3.esc(name);
        String enc = URLEncoder.encode(name, StandardCharsets.UTF_8).replace("+", "%20");
        boolean online = isOnline(name);
        SimpleDateFormat fmt = new SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.ROOT);
        List<PlayerDataManager.SessionInfo> sessions = pdm.getPlayerSessions(info.uuid(), 10);
        int sessionCount = pdm.getSessionCount(info.uuid());
        List<PlayerDataManager.NoteInfo> notes = pdm.getPlayerNotes(info.uuid());
        int idx = M3.indexFor(name);
        String[] pal = M3.AV[Math.floorMod(idx, M3.AV.length)];

        String linked = "";
        if (auth != null) {
            WebAuth.UserInfo user = auth.findLinkedUser(name, info.uuid());
            if (user != null) {
                linked = user.username() + " · " + user.role();
            }
        }

        StringBuilder html = new StringBuilder(16_000);
        html.append("<div data-screen-label=\"Player profile\" style=\"display:flex;flex-direction:column;gap:16px;max-width:1100px\">")
                .append("<style>.pp-hero{display:grid;grid-template-columns:260px minmax(0,1fr);gap:24px;align-items:center}@media(max-width:760px){.pp-hero{grid-template-columns:1fr}}</style>")
                .append("<section class=\"pp-hero\" style=\"background:var(--sc2);color:var(--osc2);border-radius:48px 48px 16px 48px;padding:24px\">")
                .append("<div style=\"position:relative;height:320px;border-radius:36px;background:var(--bg);display:grid;place-items:center;overflow:hidden\">")
                .append(M3.shapeSvg(M3.SHAPE_PROFILE, 260, pal[0], "position:absolute;left:0;top:30px;opacity:.35;pointer-events:none;animation:m3spin 40s linear infinite"))
                .append("<span id=\"pp-letter\" style=\"position:absolute;inset:0;display:grid;place-items:center;font-weight:800;font-size:64px;font-variation-settings:'wdth' 120;color:")
                .append(pal[1]).append("\">").append(M3.esc(name.substring(0, 1).toUpperCase(Locale.ROOT))).append("</span>")
                .append("<canvas id=\"pp-skin\" width=\"240\" height=\"300\" style=\"position:relative;cursor:grab;touch-action:none\" aria-label=\"3D skin of ").append(safe).append("\"></canvas>")
                .append("<img id=\"pp-skin-flat\" hidden alt=\"\" style=\"position:relative;max-height:280px;image-rendering:pixelated\">")
                .append("<div style=\"position:absolute;right:10px;bottom:10px;display:flex;gap:4px\">")
                .append("<button type=\"button\" id=\"pp-rotate\" title=\"Rotate\" aria-label=\"Rotate\" style=\"width:48px;height:48px;border-radius:24px;border:0;background:var(--p);color:var(--op);display:grid;place-items:center;cursor:pointer\"><span class=\"material-symbols-rounded\" style=\"font-size:18px\">360</span></button>")
                .append("<button type=\"button\" id=\"pp-walk\" title=\"Walk\" aria-label=\"Walk\" style=\"width:48px;height:48px;border-radius:24px;border:0;background:var(--sch);color:var(--on);display:grid;place-items:center;cursor:pointer\"><span class=\"material-symbols-rounded\" style=\"font-size:18px\">directions_walk</span></button>")
                .append("</div></div>")
                .append("<div style=\"display:flex;flex-direction:column;gap:24px;min-width:0\">")
                .append("<div style=\"display:flex;align-items:center;gap:24px;flex-wrap:wrap\">")
                .append("<div style=\"flex:1 1 240px;min-width:0\"><div style=\"display:flex;align-items:center;gap:12px;flex-wrap:wrap\">")
                .append("<h2 style=\"margin:0;font-size:40px;line-height:48px;font-weight:750;font-variation-settings:'wdth' 120;letter-spacing:-.6px;overflow-wrap:anywhere\">").append(safe).append("</h2>")
                .append("<span style=\"height:28px;padding:0 12px;border-radius:14px;background:").append(online ? "var(--okc)" : "var(--schh)").append(";color:")
                .append(online ? "var(--onokc)" : "var(--onv)").append(";font-size:12px;font-weight:700;display:flex;align-items:center;gap:6px\">").append(online ? "Online" : "Offline").append("</span>");
        if (!linked.isEmpty()) {
            html.append("<a href=\"/users\" class=\"m3b\" title=\"Linked Dash user\" style=\"height:28px;padding:0 12px;border-radius:14px;background:var(--tc);color:var(--otc);font-size:12px;font-weight:700;display:flex;align-items:center;gap:6px\"><span class=\"material-symbols-rounded\" style=\"font-size:16px\">link</span>")
                    .append(M3.esc(linked)).append("</a>");
        }
        html.append("</div><div style=\"font:13px 'JetBrains Mono',monospace;opacity:.85;margin-top:4px;word-break:break-all\">").append(M3.esc(info.uuid())).append("</div></div>")
                .append("<div style=\"text-align:right\"><div style=\"font-size:13px;font-weight:600\">Total playtime</div><div style=\"font-size:40px;line-height:48px;font-weight:800;font-variation-settings:'wdth' 125;color:var(--p)\">")
                .append(M3.esc(info.getFormattedPlaytime())).append("</div></div></div>")
                .append("<div style=\"display:grid;grid-template-columns:repeat(auto-fit,minmax(min(160px,100%),1fr));gap:8px\">")
                .append(tile("FIRST SEEN", fmt.format(new Date(info.firstJoin())), true))
                .append(tile("LAST SEEN", online ? "Online now" : PlayersPage.lastSeen(info.lastJoin(), fmt), false))
                .append(tile("SESSIONS", String.valueOf(sessionCount), false))
                .append("</div><div style=\"display:flex;gap:8px;flex-wrap:wrap\">");
        String tonal = "height:48px;padding:0 20px;border:0;border-radius:24px;background:var(--bg);color:var(--on);font-size:15px;font-weight:600;display:flex;align-items:center;gap:8px;cursor:pointer";
        if (online) {
            html.append("<a href=\"/players/").append(enc).append("/inventory\" class=\"m3b\" style=\"").append(tonal).append("\"><span class=\"material-symbols-rounded\" style=\"font-size:20px\">backpack</span>View Inventory</a>")
                    .append("<a href=\"/players/").append(enc).append("/enderchest\" class=\"m3b\" style=\"").append(tonal).append("\"><span class=\"material-symbols-rounded\" style=\"font-size:20px\">inventory_2</span>Ender Chest</a>");
            if (canModerate) {
                html.append("<a href=\"/players/").append(enc).append("/teleport\" class=\"m3b\" style=\"").append(tonal).append("\"><span class=\"material-symbols-rounded\" style=\"font-size:20px\">my_location</span>Teleport</a>")
                        .append(M3.actionForm("freeze", "data-toast=\"Toggled freeze for " + safe + "\"",
                                "<button type=\"submit\" style=\"" + tonal + "\"><span class=\"material-symbols-rounded\" style=\"font-size:20px\">ac_unit</span>Freeze</button>", "player", name));
            }
        }
        if (canWhitelist) {
            boolean wl = isWhitelisted(info.uuid(), name);
            html.append(M3.actionForm(wl ? "whitelist_remove" : "whitelist_add", "data-toast=\"" + safe + (wl ? " removed from the whitelist" : " added to the whitelist") + "\"",
                    "<button type=\"submit\" style=\"" + tonal + "\"><span class=\"material-symbols-rounded\" style=\"font-size:20px\">" + (wl ? "person_remove" : "verified_user") + "</span>"
                            + (wl ? "Remove from whitelist" : "Add to whitelist") + "</button>", "player", name));
        }
        html.append("<span style=\"flex:1\"></span>");
        boolean kick = canKick && online;
        if (kick || canBan) {
            html.append("<div style=\"display:flex;gap:2px\">");
            if (kick) {
                html.append(M3.actionForm("kick", "data-toast=\"Kicked " + safe + "\"",
                        "<button type=\"submit\" style=\"height:48px;padding:0 20px;border:0;border-radius:" + (canBan ? "24px 8px 8px 24px" : "24px")
                                + ";background:var(--warnc);color:var(--onwarnc);font-size:15px;font-weight:600;display:flex;align-items:center;gap:8px;cursor:pointer\" style-active=\"border-radius:24px\"><span class=\"material-symbols-rounded\" style=\"font-size:20px\">logout</span>Kick</button>",
                        "player", name));
            }
            if (canBan) {
                html.append(M3.actionForm("ban", M3.confirm("block", "Ban " + name + "?",
                                name + " is disconnected and can’t rejoin until unbanned. The ban is recorded in the audit log.", "Ban player", true)
                                + " data-toast=\"" + safe + " was banned\"",
                        "<button type=\"submit\" style=\"height:48px;padding:0 20px;border:0;border-radius:" + (kick ? "8px 24px 24px 8px" : "24px")
                                + ";background:var(--e);color:var(--oe);font-size:15px;font-weight:600;display:flex;align-items:center;gap:8px;cursor:pointer\" style-active=\"border-radius:24px\"><span class=\"material-symbols-rounded\" style=\"font-size:20px\">block</span>Ban</button>",
                        "player", name));
            }
            html.append("</div>");
        }
        html.append("</div></div></section>");
        html.append("<script>(function(){var c=document.getElementById('pp-skin'),flat=document.getElementById('pp-skin-flat'),letter=document.getElementById('pp-letter'),viewer=null,walking=false;if(!c||!window.m3||!m3.skin3d)return;")
                .append("m3.skin3d({canvas:c,img:flat,name:").append(M3.json(name)).append(",uuid:").append(M3.json(info.uuid())).append(",width:240,height:300}).then(function(v){viewer=v;if(v||!flat.hidden)letter.style.display='none';});")
                .append("function paint(b,on){b.style.background=on?'var(--p)':'var(--sch)';b.style.color=on?'var(--op)':'var(--on)';}var rot=document.getElementById('pp-rotate'),walk=document.getElementById('pp-walk');")
                .append("rot.addEventListener('click',function(){if(!viewer)return;viewer.autoRotate=!viewer.autoRotate;paint(rot,viewer.autoRotate);});")
                .append("walk.addEventListener('click',function(){if(!viewer)return;walking=!walking;viewer.animation=walking?new skinview3d.WalkingAnimation():new skinview3d.IdleAnimation();paint(walk,walking);});")
                .append("})();</script>");

        // Session history + admin notes
        html.append("<div style=\"display:grid;grid-template-columns:repeat(auto-fit,minmax(min(320px,100%),1fr));gap:16px\">")
                .append("<section style=\"background:var(--scl);border-radius:32px;padding:20px;display:flex;flex-direction:column;gap:12px\">")
                .append("<div style=\"display:flex;align-items:center;gap:10px\"><span class=\"material-symbols-rounded\" style=\"color:var(--p)\">history</span><span style=\"font-size:16px;font-weight:600\">Session history</span></div>")
                .append("<div style=\"display:flex;flex-direction:column;gap:4px\">");
        String liveIp = currentIp(name);
        for (int i = 0; i < sessions.size(); i++) {
            PlayerDataManager.SessionInfo session = sessions.get(i);
            boolean live = session.leaveTime() == 0 && online && i == 0;
            String ip = session.ipAddress() != null ? session.ipAddress() : (live ? liveIp : null);
            html.append("<div style=\"display:flex;align-items:center;gap:12px;padding:10px 14px;border-radius:").append(M3.stackRadius(i, sessions.size()))
                    .append(";background:var(--bg)\"><span class=\"material-symbols-rounded\" style=\"color:var(--onv);font-size:20px\">login</span>")
                    .append("<div style=\"flex:1;min-width:0\"><div style=\"font-weight:600;font-variant-numeric:tabular-nums\">").append(fmt.format(new Date(session.joinTime())))
                    .append("</div><div style=\"font:12px 'JetBrains Mono',monospace;color:var(--onv)\">").append(M3.esc(PlayersPage.maskIp(ip))).append("</div></div>")
                    .append("<span style=\"font:500 13px 'JetBrains Mono',monospace;color:var(--onv)\">").append(live ? "live" : M3.esc(duration(session))).append("</span></div>");
        }
        if (sessions.isEmpty()) {
            html.append("<div style=\"padding:20px;text-align:center;color:var(--onv)\">No sessions recorded</div>");
        }
        html.append("</div></section>")
                .append("<section style=\"background:var(--scl);border-radius:32px;padding:20px;display:flex;flex-direction:column;gap:12px\">")
                .append("<div style=\"display:flex;align-items:center;gap:10px\"><span class=\"material-symbols-rounded\" style=\"color:var(--p)\">note_alt</span><span style=\"font-size:16px;font-weight:600\">Admin notes</span></div>");
        if (canNotes) {
            html.append("<form action=\"/action\" method=\"post\" data-toast=\"Note added\" style=\"display:flex;gap:8px;margin:0\">").append(M3.hidden("action", "add_note")).append(M3.hidden("uuid", info.uuid()))
                    .append("<input name=\"note\" required maxlength=\"1000\" autocomplete=\"off\" placeholder=\"Add a note…\" style=\"flex:1;min-width:0;height:48px;border-radius:24px;border:1px solid var(--ol);background:var(--bg);color:var(--on);padding:0 18px;font-size:15px;outline:none;box-sizing:border-box\" style-focus=\"border:2px solid var(--p);padding:0 17px\">")
                    .append("<button type=\"submit\" style=\"height:48px;padding:0 20px;border:0;border-radius:16px;background:var(--p);color:var(--op);font-size:15px;font-weight:600;cursor:pointer;flex:none\" style-hover=\"border-radius:24px\">Add</button></form>");
        } else {
            html.append("<div style=\"font-size:13px;color:var(--onv)\">Read-only access: note editing is disabled for your role.</div>");
        }
        html.append("<div style=\"display:flex;flex-direction:column;gap:8px\">");
        for (PlayerDataManager.NoteInfo note : notes) {
            html.append("<div style=\"background:var(--tc);color:var(--otc);border-radius:20px 20px 20px 6px;padding:12px 16px\"><div style=\"display:flex;align-items:center;gap:8px;font-size:12px;font-weight:600;opacity:.9\"><span style=\"flex:1\">")
                    .append(M3.esc(note.adminName())).append(" • ").append(fmt.format(new Date(note.createdAt()))).append("</span>");
            if (canNotes) {
                html.append(M3.actionForm("delete_note", "data-toast=\"Note deleted\"",
                        "<button type=\"submit\" aria-label=\"Delete note\" data-m3-nobusy style=\"width:28px;height:28px;border-radius:14px;border:0;background:transparent;color:inherit;display:grid;place-items:center;cursor:pointer\"><span class=\"material-symbols-rounded\" style=\"font-size:16px\">delete</span></button>",
                        "id", String.valueOf(note.id())));
            }
            html.append("</div><div style=\"font-size:15px;line-height:22px;overflow-wrap:anywhere\">").append(M3.esc(note.note())).append("</div></div>");
        }
        if (notes.isEmpty()) {
            html.append("<div style=\"padding:20px;text-align:center;color:var(--onv)\">No notes</div>");
        }
        html.append("</div></section></div></div>");
        return HtmlTemplate.page(name + " - Profile", "/players/" + name + "/profile", html.toString(),
                new HtmlTemplate.Header("profile", name, "Players", "/players"));
    }

    private static String tile(String label, String value, boolean tabular) {
        return "<div style=\"background:var(--bg);color:var(--on);border-radius:20px;padding:14px 16px\"><div style=\"font-size:11px;font-weight:600;letter-spacing:.6px;color:var(--onv)\">"
                + label + "</div><div style=\"font-size:16px;font-weight:600" + (tabular ? ";font-variant-numeric:tabular-nums" : "") + "\">" + M3.esc(value) + "</div></div>";
    }

    private static String duration(PlayerDataManager.SessionInfo session) {
        if (session.leaveTime() == 0) return "—";
        long minutes = Math.max(0, (session.leaveTime() - session.joinTime()) / 60_000L);
        long h = minutes / 60, m = minutes % 60;
        return h > 0 ? h + "h " + String.format(Locale.ROOT, "%02dm", m) : m + "m";
    }

    private static String notFound(String playerName, String title, String body) {
        String html = "<div data-screen-label=\"Player profile\" style=\"display:flex;flex-direction:column;gap:16px;max-width:1100px\">"
                + "<div style=\"padding:56px 24px;display:flex;flex-direction:column;align-items:center;gap:12px;background:var(--scl);border-radius:32px;color:var(--onv);text-align:center\">"
                + "<span class=\"material-symbols-rounded\" style=\"font-size:40px\">person_off</span><div style=\"font-size:16px;font-weight:600;color:var(--on)\">" + M3.esc(title) + "</div><div>" + M3.esc(body) + "</div>"
                + "<a href=\"/players\" class=\"m3b\" style=\"margin-top:8px;height:48px;padding:0 20px;border-radius:24px;background:var(--p);color:var(--op);font-size:15px;font-weight:600;display:flex;align-items:center;gap:8px\"><span class=\"material-symbols-rounded\" style=\"font-size:20px\">arrow_back</span>Back to players</a></div></div>";
        return HtmlTemplate.page(title, "/players/" + playerName + "/profile", html,
                new HtmlTemplate.Header("profile", playerName == null ? "Player" : playerName, "Players", "/players"));
    }
}
