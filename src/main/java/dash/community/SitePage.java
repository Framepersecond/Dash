package dash.community;

import dash.feature.PublicSite;
import dash.web.M3;
import dash.web.PublicKit;
import dash.web.PublicKit.Role;
import dash.web.PublicKit.Tone;

import java.util.ArrayList;
import java.util.List;

/**
 * The front page of the public website: a small welcoming hub. The headline band carries the server's title and tagline and, when the
 * status page is on, a live status card; below it one large tile for every page that is switched on (never a link to a page that is
 * off). Same family as the other public pages (role primary, {@link PublicKit}), look in {@code web/pub/site.css}. Platform free.
 */
final class SitePage {
    private SitePage() {
    }

    /** One tile of the hub: the module that owns the page, what it is called here and what it is for. */
    record Tile(String icon, String title, String text, String href, Tone tone) {
    }

    static String html(PublicSite.Settings settings, List<PublicSite.Page> pages, StatusModule.Glance glance) {
        String title = settings.title().isEmpty() ? "Server" : settings.title();
        String lead = settings.tagline().isEmpty() ? "Welcome! Pick what you need." : settings.tagline();
        StringBuilder b = new StringBuilder();
        String side = glance == null ? "" : statusCard(glance);
        b.append(PublicKit.hero("home", new int[] {0, 3, 1}, PublicKit.chip("public", "Server community", Tone.GLASS), title, lead, side, "", "pk-site-hero"));
        List<Tile> tiles = tiles(pages);
        if (tiles.isEmpty()) {
            b.append("<div class=\"pk-card pk-rise\" style=\"--i:1\"><div class=\"pk-site-empty\"><span class=\"material-symbols-rounded\" aria-hidden=\"true\">info</span><span>No pages are published right now.</span></div></div>");
        } else {
            b.append("<div class=\"pk-site-hubs\">");
            int i = 1;
            for (Tile t : tiles) {
                b.append("<div class=\"pk-rise\" style=\"--i:").append(i++).append("\">").append(PublicKit.hubTile(t.icon(), t.title(), t.text(), t.href(), t.tone(), "")).append("</div>");
            }
            b.append("</div>");
        }
        return PublicKit.page(title, Role.PRIMARY, "site", b.toString());
    }

    private static String statusCard(StatusModule.Glance g) {
        String role = StatusPage.role(g.mood()).name().toLowerCase(java.util.Locale.ROOT);
        String icon = switch (g.mood()) {
            case OPERATIONAL -> "check_circle";
            case DEGRADED -> "speed";
            case MAINTENANCE -> "construction";
            case OUTAGE -> "error";
        };
        StringBuilder b = new StringBuilder("<a class=\"pk-site-status\" data-mood=\"").append(g.mood().key()).append("\" data-role=\"").append(role).append("\" href=\"").append(M3.esc(g.path()))
                .append("\"><span class=\"pk-site-status-icon\"><span class=\"material-symbols-rounded\" aria-hidden=\"true\">").append(icon).append("</span></span><span class=\"pk-site-status-text\"><small>Server status</small><b>")
                .append(M3.esc(g.label())).append("</b>");
        if (g.players() >= 0) {
            b.append("<span><span class=\"material-symbols-rounded\" aria-hidden=\"true\">group</span>").append(g.players()).append(g.maxPlayers() > 0 ? " / " + g.maxPlayers() : "").append(" <span>online</span></span>");
        }
        return b.append("</span><span class=\"material-symbols-rounded pk-site-status-arrow\" aria-hidden=\"true\">arrow_forward</span></a>").toString();
    }

    /** The tiles for the pages that are switched on, in a fixed friendly order (unknown pages come last with their own name). */
    static List<Tile> tiles(List<PublicSite.Page> pages) {
        String[] order = {"whitelist", "public-support|path", "public-support|report-path", "ban-", "community-status"};
        List<Tile> out = new ArrayList<>();
        List<PublicSite.Page> rest = new ArrayList<>();
        for (PublicSite.Page p : pages) {
            if (p.on()) {
                rest.add(p);
            }
        }
        for (String key : order) {
            for (PublicSite.Page p : new ArrayList<>(rest)) {
                if (p.key().startsWith(key)) {
                    out.add(tile(p));
                    rest.remove(p);
                }
            }
        }
        for (PublicSite.Page p : rest) {
            out.add(new Tile("public", p.label(), "Open this page.", p.path(), Tone.NEUTRAL));
        }
        return out;
    }

    private static Tile tile(PublicSite.Page p) {
        String key = p.key();
        if (key.startsWith("whitelist")) {
            return new Tile("how_to_reg", "Join the whitelist", "Tell us who you are and get on the list.", p.path(), Tone.PRIMARY);
        }
        if (key.startsWith("ban-")) {
            return new Tile("gavel", "Appeal a ban", "Banned? Tell us your side. Every appeal is read.", p.path(), Tone.TERTIARY);
        }
        if (key.endsWith("|report-path")) {
            return new Tile("flag", "Report a player", "Reports start in the game. See how it works.", p.path(), Tone.WARN);
        }
        if (key.startsWith("public-support")) {
            return new Tile("support_agent", "Get support", "Ask a question or tell us about a problem.", p.path(), Tone.SECONDARY);
        }
        if (key.startsWith("community-status")) {
            return new Tile("monitor_heart", "Server status", "Is everything running? Uptime and incidents.", p.path(), Tone.OK);
        }
        return new Tile("public", p.label(), "Open this page.", p.path(), Tone.NEUTRAL);
    }
}
