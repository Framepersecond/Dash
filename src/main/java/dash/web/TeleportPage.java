package dash.web;

import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.entity.Player;
import dash.web.adp.AdpUi;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * Teleport a player: pick a spot on a live map of the world, or another player. This page places the players and the frame of
 * the map; the ground itself is loaded by {@code adp-teleport.js} from {@code /api/entities/ground}, so a slow server never
 * holds the page back.
 */
public class TeleportPage {
    /** Narrowest and widest map in blocks. A wider one would show the ground too small to pick a spot. */
    private static final int MIN_SPAN = 160;
    private static final int MAX_SPAN = 672;

    public static String render(String targetPlayerName) {
        boolean canModerate = HtmlTemplate.can("dash.web.players.moderate");
        String target = M3.esc(targetPlayerName);
        Player targetPlayer = targetPlayerName == null ? null : Bukkit.getPlayerExact(targetPlayerName);
        boolean usable = canModerate && targetPlayer != null; // only an online player can be moved
        String dis = usable ? "" : " disabled";

        List<Player> online = new ArrayList<>(Bukkit.getOnlinePlayers());
        online.removeIf(p -> p.getName().equalsIgnoreCase(targetPlayerName));
        String world = targetPlayer == null ? "" : dash.Worlds.name(targetPlayer.getWorld());

        // map bounds: everybody in the same world who is near enough, padded, kept square
        List<Player> onMap = new ArrayList<>();
        int far = 0;
        for (Player p : online) {
            if (targetPlayer != null && dash.Worlds.name(p.getWorld()).equals(world)) {
                Location a = p.getLocation();
                Location b = targetPlayer.getLocation();
                if (Math.max(Math.abs(a.getX() - b.getX()), Math.abs(a.getZ() - b.getZ())) <= MAX_SPAN / 3.0) {
                    onMap.add(p);
                } else {
                    far++;
                }
            }
        }
        double minX = 0;
        double maxX = 0;
        double minZ = 0;
        double maxZ = 0;
        boolean first = true;
        List<Player> bounds = new ArrayList<>(onMap);
        if (targetPlayer != null) {
            bounds.add(targetPlayer);
        }
        for (Player p : bounds) {
            Location l = p.getLocation();
            if (first) {
                minX = maxX = l.getX();
                minZ = maxZ = l.getZ();
                first = false;
            } else {
                minX = Math.min(minX, l.getX());
                maxX = Math.max(maxX, l.getX());
                minZ = Math.min(minZ, l.getZ());
                maxZ = Math.max(maxZ, l.getZ());
            }
        }
        // whole blocks, so one block of the picture is one pixel
        int span = (int) Math.max(MIN_SPAN, Math.min(MAX_SPAN, Math.ceil(Math.max(maxX - minX, maxZ - minZ) * 1.5)));
        int x0 = (int) Math.floor((minX + maxX) / 2) - span / 2;
        int z0 = (int) Math.floor((minZ + maxZ) / 2) - span / 2;

        StringBuilder dots = new StringBuilder();
        if (targetPlayer != null) {
            dots.append(dot(targetPlayer, x0, z0, span, true));
        }
        for (Player p : onMap) {
            dots.append(dot(p, x0, z0, span, false));
        }

        StringBuilder players = new StringBuilder();
        Location from = targetPlayer == null ? null : targetPlayer.getLocation();
        for (Player p : online) {
            String name = M3.esc(p.getName());
            Location loc = p.getLocation();
            String dist = from == null ? "" : from.getWorld() == loc.getWorld() ? Math.round(Math.hypot(loc.getX() - from.getX(), loc.getZ() - from.getZ())) + " blocks away" : "other world";
            players.append("<button type=\"button\" class=\"adp-tp-p\" data-tp-pick=\"").append(name).append("\"").append(dis).append(">")
                    .append(AdpUi.avatar(p.getName(), p.getUniqueId().toString(), false, 44)).append("<span class=\"adp-tp-pt\"><b>").append(name).append("</b><small><code>")
                    .append(M3.esc(dash.Worlds.name(p.getWorld()))).append(" · ").append(loc.getBlockX()).append(" ").append(loc.getBlockY()).append(" ").append(loc.getBlockZ())
                    .append("</code></small></span><span class=\"adp-tp-d\">").append(M3.esc(dist)).append("</span></button>");
        }
        if (online.isEmpty()) {
            players.append(AdpUi.empty("group_off", "No other players online", "When someone joins, you can send " + (targetPlayerName == null ? "the player" : targetPlayerName) + " to them from here.", null));
        }

        String where = "";
        int defY = 100;
        if (targetPlayer != null) {
            Location loc = targetPlayer.getLocation();
            defY = loc.getBlockY();
            where = "<div class=\"adp-tp-now\">" + AdpUi.avatar(targetPlayer.getName(), targetPlayer.getUniqueId().toString(), true, 52) + "<span class=\"adp-tp-pt\"><b>" + target + "</b><small>"
                    + "<code>" + M3.esc(dash.Worlds.name(targetPlayer.getWorld())) + " · " + loc.getBlockX() + " " + loc.getBlockY() + " " + loc.getBlockZ() + "</code></small></span></div>";
        }

        StringBuilder html = new StringBuilder(12_000);
        html.append(AdpUi.styles("adp-teleport.css")).append("<div class=\"adp\" data-screen-label=\"Teleport\">")
                .append(AdpUi.hero("tertiary", "near_me", targetPlayerName == null ? "Teleport" : "Teleport " + targetPlayerName,
                        M3.esc(targetPlayer == null ? "Only players who are online can be teleported."
                                : "Click the map to pick a spot, or choose another player. Nothing happens until you press the button."),
                        targetPlayer == null ? null : AdpUi.chip(dash.Worlds.name(targetPlayer.getWorld()), "ok", "public"), null,
                        AdpUi.tile("group", String.valueOf(online.size()), "Other players online", null)))
                .append(canModerate ? "" : M3.banner("lock", "Read-only access: teleport actions are disabled.", "info"))
                .append("<div class=\"adp-tp\">");
        // the map
        if (targetPlayer == null) {
            html.append("<section class=\"adp-card adp-tp-off\">").append(AdpUi.empty("person_off", "This player is not online",
                    "The map shows the ground around a player, so the player has to be on the server. Look again when they have joined.",
                    "<a class=\"adp-btn m3b\" data-kind=\"tonal\" href=\"/players/" + pathName(targetPlayerName) + "/teleport\">" + AdpUi.icon("refresh") + "<span>Look again</span></a>"))
                    .append("</section>");
        } else {
            html.append("<section class=\"adp-card\"><h3 class=\"adp-h\">").append(AdpUi.icon("explore")).append("<span class=\"adp-grow\">Map of ").append(M3.esc(world))
                    .append("</span>").append(AdpUi.chip(span + " blocks wide", "neutral", "straighten")).append("</h3>")
                    .append("<div class=\"adp-map\" id=\"tp-map\" data-world=\"").append(M3.esc(world)).append("\" data-x0=\"").append(x0).append("\" data-z0=\"").append(z0)
                    .append("\" data-span=\"").append(span).append("\"").append(canModerate ? "" : " data-ro").append(">")
                    .append("<canvas class=\"adp-map-g\" id=\"tp-ground\" width=\"").append(span).append("\" height=\"").append(span).append("\" aria-hidden=\"true\"></canvas>")
                    .append("<span class=\"adp-map-c adp-map-nw\">").append(x0).append(", ").append(z0).append("</span><span class=\"adp-map-c adp-map-se\">")
                    .append(x0 + span).append(", ").append(z0 + span).append("</span>")
                    .append("<span class=\"adp-pin\" id=\"tp-pin\" hidden>").append(AdpUi.icon("location_on")).append("</span>").append(dots)
                    .append("<div class=\"adp-map-s\" id=\"tp-state\" role=\"status\" hidden></div></div>")
                    .append("<p class=\"adp-map-n\" id=\"tp-note\" hidden></p>");
            if (far > 0) {
                html.append("<p class=\"adp-map-n\">").append(far == 1 ? "1 more player in this world is too far away for this map."
                        : far + " more players in this world are too far away for this map.").append("</p>");
            }
            html.append("</section>");
        }
        // the controls
        html.append("<div class=\"adp-col\"><section class=\"adp-card\"><h3 class=\"adp-h\">").append(AdpUi.icon("my_location")).append("<span class=\"adp-grow\">Teleport to coordinates</span></h3>").append(where)
                .append("<form action=\"/action\" method=\"post\" data-toast=\"Teleported ").append(target).append("\" class=\"adp-tp-form\">")
                .append(M3.hidden("action", "tp_to_coords")).append(M3.hidden("player", targetPlayerName == null ? "" : targetPlayerName))
                .append("<div class=\"adp-tp-xyz\">")
                .append(M3.field("X", "<input type=\"number\" step=\"any\" name=\"x\" placeholder=\"0\" required" + dis + ">", null))
                .append(M3.field("Y", "<input type=\"number\" step=\"any\" name=\"y\" placeholder=\"64\" value=\"" + defY + "\" required" + dis + ">", null))
                .append(M3.field("Z", "<input type=\"number\" step=\"any\" name=\"z\" placeholder=\"0\" required" + dis + ">", null)).append("</div><p class=\"adp-tp-h\" id=\"tp-height\" role=\"status\" hidden></p>")
                .append(M3.button("filled", "near_me", "Teleport", usable ? null : "disabled")).append("</form></section>");
        html.append("<section class=\"adp-card\"><h3 class=\"adp-h\">").append(AdpUi.icon("group")).append("<span class=\"adp-grow\">Teleport to player</span>")
                .append(AdpUi.chip(online.size() + " online", "neutral", null)).append("</h3><div class=\"adp-tp-list\">").append(players).append("</div>");
        if (usable && !online.isEmpty()) {
            html.append(M3.actionForm("tp_player_to_player", "data-toast=\"Teleported " + target + "\" id=\"tp-pform\"",
                    "<input type=\"hidden\" name=\"destination\" id=\"tp-dest\"><button type=\"submit\" class=\"adp-btn m3b\" data-kind=\"filled\" id=\"tp-go\" disabled>" + AdpUi.icon("near_me")
                            + "<span id=\"tp-go-t\">Pick a player</span></button>", "target", targetPlayerName == null ? "" : targetPlayerName));
        }
        html.append("</section></div></div></div>").append(AdpUi.script("adp-teleport.js"));
        return HtmlTemplate.page("Teleport " + targetPlayerName, "/players", html.toString(),
                new HtmlTemplate.Header("profile", "Teleport", targetPlayerName == null ? "Player" : targetPlayerName,
                        "/players/" + pathName(targetPlayerName) + "/profile"));
    }

    private static String pathName(String player) {
        return java.net.URLEncoder.encode(player == null ? "" : player, java.nio.charset.StandardCharsets.UTF_8).replace("+", "%20");
    }

    /** A player on the map: only a picture. Clicks go through it to the ground below; another player is chosen in the list. */
    private static String dot(Player p, int x0, int z0, int span, boolean self) {
        Location l = p.getLocation();
        double px = (l.getX() - x0) / span * 100;
        double pz = (l.getZ() - z0) / span * 100;
        String name = M3.esc(p.getName());
        return "<span class=\"adp-dot\" role=\"img\"" + (self ? " data-self" : " data-tp-dot=\"" + name + "\"") + " style=\"left:" + String.format(Locale.ROOT, "%.2f", px) + "%;top:"
                + String.format(Locale.ROOT, "%.2f", pz) + "%\" aria-label=\"" + name + "\">"
                + AdpUi.avatar(p.getName(), p.getUniqueId().toString(), false, 40) + "<span class=\"adp-dot-n\">" + name + "</span></span>";
    }
}
