package dash.guide;

import dash.community.AdmKit;
import dash.web.HtmlTemplate;
import dash.web.M3;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

/**
 * What changed in this and the last releases, in short sentences for the people who use the panel. Shown as a sheet over the page
 * after an update, from the menu at any time and as the page {@code /whats-new}. Add a new release at the top.
 */
public final class News {
    public static final String PAGE = "/whats-new";
    private static final String NOTES = "https://github.com/Framepersecond/Dash/releases/tag/v";

    /** One change: {@code href} opens the page it is about ("" for none). */
    record Change(String icon, String title, String text, String href, String permission) {
    }

    record Release(String version, String title, List<Change> changes) {
    }

    private static Change change(String icon, String title, String text, String href, String permission) {
        return new Change(icon, title, text, href, permission);
    }

    static final List<Release> RELEASES = List.of(
            new Release("5.5.0", "Ranks, teams and nicknames", List.of(
                    change("military_tech", "Ranks and rights", "Ranks with colours, rights and an end date, all with clicks. Dash explains why a player may do something and takes over your data from LuckPerms.", "/modules/ranks", "dash.web.modules.read"),
                    change("sell", "Prefixes from Dash", "The prefix can come from a rank or from the role in Dash. A nickname never shows the real one.", "/modules/chat", "dash.web.modules.read"),
                    change("theater_comedy", "Nicknames and skins", "Players appear with another name or another skin. Your team still sees who it is.", "/modules/nick", "dash.web.modules.read"),
                    change("groups", "Teams for players", "Players found teams, invite friends and have their own chat and home.", "/modules/teams", "dash.web.modules.read"),
                    change("view_sidebar", "A sidebar that moves", "Several boards for worlds and ranks, moving titles, lines with conditions and a live preview.", "/modules/sidebar", "dash.web.modules.read"),
                    change("terminal", "Commands that control Dash", "Your own commands can start a backup, a restart or the maintenance mode. The rights of the Dash account count.", "/modules/commands", "dash.web.modules.read"))),
            new Release("5.4.0", "Build what you imagine", List.of(
                    change("route", "Trails: cards and lines", "Follow the trail from the start to the result and see at once what your module does.", "/modules/blocks?view=trails", "dash.web.modules.manage"),
                    change("extension", "Blocks like in Scratch", "The same module as blocks to put together. Change the view whenever you want.", "/modules/blocks?view=blocks", "dash.web.modules.manage"),
                    change("construction", "Many more building blocks", "React when players mine, craft or fish, at night or in an area. Call monsters, show bars, write to Discord.", "/modules/build", "dash.web.modules.manage"),
                    change("lightbulb", "Examples to start from", "A boss fight, a chat quiz, a treasure hunt, a wheel of fortune and more.", "/modules/blocks", "dash.web.modules.manage"))),
            new Release("5.3.0", "Your server, your modules", List.of(
                    change("extension", "23 modules, ready to use", "Vanish, homes, warps, kits, a sidebar and more. Switch them on with one click, without a restart.", "/modules", "dash.web.modules.read"),
                    change("science", "Try it alone first", "Test a module with a few players before everyone gets it.", "/modules", "dash.web.modules.read"),
                    change("payments", "Money and a shop", "Players earn, send and spend money. It works together with Vault and EssentialsX.", "/modules/economy", "dash.web.modules.read"),
                    change("construction", "Build your own module", "With clicks instead of code. Share it as a small file.", "/modules/build", "dash.web.modules.manage"),
                    change("hub", "The same on all servers", "Share money, daily rewards and more through NeoDash 3.2.0 or newer.", "/modules", "dash.web.modules.read"))),
            new Release("5.2.4", "Less noise, more order", List.of(
                    change("auto_awesome", "Set up only what is missing", "The setup assistant remembers what is done. The setup of one page only asks about that page.", "/setup-guide?run=all", GuideModule.READ),
                    change("terminal", "A quiet console", "The main admin chooses which actions Dash writes to the server console.", "/plugin-settings#feature-console-log-messages", "dash.web.pluginsettings.write"),
                    change("restart_alt", "Restarts that come back", "A server started by NeoDash 3.1.1 or newer starts again after a restart.", "", null),
                    change("toggle_on", "Tidy switches", "Switches, sliders, check marks and numbers in circles line up on every page.", "", null),
                    change("campaign", "News only once", "This window opens once per version and then stays closed.", "", null))),
            new Release("5.1.3", "Offsite and Google Drive fixes", List.of(
                    change("cloud_done", "Clearer Google Drive setup", "Added the required Branding step before publishing the app, fixed the code box layout and cleared old test warnings after setup.", "/offsite", "dash.web.backups.read"))),
            new Release("5.1.2", "Dash sets itself up", List.of(
                    change("auto_awesome", "The new setup assistant", "It leads you through everything, also your player pages, and shows what players will see. You can undo it.", "/setup-guide?run=all", GuideModule.READ),
                    change("query_stats", "Graphs that explain", "See when it lagged, what happened then and how many players your server can take.", "/graphs", "dash.web.stats.read"),
                    change("cloud_upload", "Backups on Google Drive", "A guide shows every click, and Dash checks each step.", "/offsite", "dash.web.backups.read"),
                    change("map", "Teleport on a real map", "Click a spot and Dash finds a safe height.", "/players", "dash.web.players.read"),
                    change("hub", "One account with NeoDash", "The main admin can link both accounts and is signed in directly.", "/security", null),
                    change("system_update_alt", "Updates and Intelligence, redrawn", "Clearer pages for updates, rules and what Dash has learned.", "/intelligence", "dash.web.intelligence.read"))),
            new Release("5.1.1", "Ender chest fix", List.of(
                    change("favorite", "Attributes stay visible", "Health, hunger and attributes no longer disappear when you open the ender chest of a player.", "/players", "dash.web.players.read"))),
            new Release("5.1.0", "Players, entities and Minecraft 26.4", List.of(
                    change("deployed_code", "Minecraft 26.4 and 26.4.1", "On every supported server type. Spigot and CraftBukkit now run all of Dash.", "", null),
                    change("backpack", "Edit players", "Change single slots, items, attributes, health and hunger.", "/players", "dash.web.players.read"),
                    change("pets", "All entities on a map", "Find what fills your world and clean it up safely.", "/entities", "dash.web.entities.read"),
                    change("tune", "Your own switches", "Every game rule, plus buttons that run your own commands.", "/settings?tab=gamerules", "dash.web.settings.read"),
                    change("palette", "Your own menu", "Sort and hide pages and choose your colors.", "", null))),
            new Release("5.0.0", "Every page, redrawn", List.of(
                    change("brush", "A new look", "Dark and light, on computer and phone, in 14 languages.", "", null),
                    change("language", "Pages for your players", "Status, help, applications and appeals on your own website.", "/community-status", "dash.web.status.read"),
                    change("psychology", "Autopilot", "Explains errors and suggests how to fix them.", "/intelligence", "dash.web.intelligence.read"))));

    private News() {
    }

    static String page() {
        return page(HtmlTemplate::can);
    }

    static String page(java.util.function.Predicate<String> can) {
        StringBuilder b = new StringBuilder("<div class=\"nw\">");
        int i = 0;
        for (Release r : RELEASES) {
            boolean first = i == 0;
            b.append(first ? "<section class=\"nw-now cm-rise\">" : "<details class=\"nw-old cm-rise\"" + (i == 1 ? " open" : "") + " style=\"--i:" + i + "\"><summary>");
            b.append("<span class=\"nw-v\">").append(M3.esc(r.version().replaceFirst("\\.0$", ""))).append("</span>");
            b.append(first ? "<h1>" : "<b>").append(M3.esc(r.title())).append(first ? "</h1>" : "</b><span class=\"mi\" aria-hidden=\"true\">expand_more</span></summary>");
            b.append("<ul>");
            for (Change c : r.changes()) {
                boolean link = !c.href().isEmpty() && (c.permission() == null || can.test(c.permission()));
                b.append("<li><span class=\"mi\" aria-hidden=\"true\">").append(c.icon()).append("</span><span><b>").append(M3.esc(c.title())).append("</b><span>").append(M3.esc(c.text())).append("</span></span>");
                if (link) {
                    b.append(AdmKit.link("tonal", "arrow_forward", first ? "Try it" : "Open", c.href(), null));
                }
                b.append("</li>");
            }
            b.append("</ul><a class=\"nw-more\" target=\"_blank\" rel=\"noopener noreferrer\" href=\"").append(NOTES).append(r.version()).append("\">").append(M3.esc("Read all changes")).append("</a>");
            b.append(first ? "</section>" : "</details>");
            i++;
        }
        return AdmKit.root("news", AdmKit.Role.PRIMARY, "", b.append("</div>").toString(), "news");
    }

    static List<String> texts() {
        Set<String> out = new LinkedHashSet<>(List.of("What's new", "Try it", "Open", "Read all changes"));
        for (Release r : RELEASES) {
            out.add(r.title());
            for (Change c : r.changes()) {
                out.add(c.title());
                out.add(c.text());
            }
        }
        return new ArrayList<>(out);
    }
}
