package dash.community;

import dash.feature.PublicSite;
import dash.web.M3;

import java.util.List;

/**
 * Pages of the public website that are not one of the community modules: the landing page at {@code /} of the public
 * listener and the "Public website" settings section (shown on the Status page staff screen, main admin only). Platform free.
 */
public final class PublicSiteUi {
    private PublicSiteUi() {
    }

    /** The landing page: the title, the tagline, a live status card and a tile per switched-on page (see {@link SitePage}). */
    public static String landing(PublicSite.Settings settings, List<PublicSite.Page> pages) {
        StatusModule.Glance glance = null;
        try {
            glance = StatusModule.glance();
        } catch (RuntimeException ignored) {
            // the status card is a nicety: the page works without it
        }
        return SitePage.html(settings, pages, glance);
    }

    /** One row for the page with {@code key}: its full public address with copy and open buttons, or the hint to set the base URL. */
    public static String urlRow(PublicSite site, String key) {
        if (site == null) {
            return "";
        }
        for (PublicSite.Page page : site.pages()) {
            if (page.key().equals(key)) {
                return row(site, page);
            }
        }
        return "";
    }

    /** Rows for every page that is switched on (empty string when none is). */
    public static String urlRows(PublicSite site) {
        if (site == null) {
            return "";
        }
        StringBuilder b = new StringBuilder();
        for (PublicSite.Page page : site.pages()) {
            if (page.on()) {
                b.append(row(site, page));
            }
        }
        return b.toString();
    }

    /** Where the address of the public pages is set and tested (a tab of the plugin settings). */
    static final String ADDRESS_SETTINGS = "/plugin-settings#feature-community-status-address";

    private static String row(PublicSite site, PublicSite.Page page) {
        dash.feature.PublicAddress.Info info = site.addressInfo();
        String base = info.address();
        StringBuilder b = new StringBuilder("<div style=\"display:flex;flex-direction:column;gap:6px;margin-top:8px\">")
                .append("<div style=\"font-size:12px;color:var(--onv)\">Public address</div>");
        if (base.isEmpty()) {
            b.append("<div style=\"font-size:14px;color:var(--onv)\">The page is at <b>").append(M3.esc(page.path()))
                    .append("</b>. Dash learns the full address when you open this panel with your server's real address (not localhost).</div>")
                    .append("<div>").append(M3.linkButton("tonal", "settings", "Address settings", ADDRESS_SETTINGS, null)).append("</div>");
        } else {
            String url = base + page.path();
            b.append("<div style=\"display:flex;gap:8px;align-items:center;flex-wrap:wrap\"><code style=\"flex:1 1 240px;min-width:0;overflow-wrap:anywhere;padding:10px 14px;border-radius:14px;background:var(--bg)\">")
                    .append(M3.esc(url)).append("</code>")
                    .append(M3.button("tonal", "content_copy", "Copy", "type=\"button\" data-m3-copy=\"" + M3.esc(url) + "\""))
                    .append(M3.linkButton("filled", "open_in_new", "Open", url, "target=\"_blank\" rel=\"noopener noreferrer\""))
                    .append("</div>");
            b.append("<div style=\"font-size:13px;color:var(--onv)\">").append(info.source() == dash.feature.PublicAddress.Source.DETECTED ? "Detected automatically. " : "Set by you. ")
                    .append("<a href=\"").append(ADDRESS_SETTINGS).append("\">Change or test the address</a></div>");
            if (!page.on()) {
                b.append("<div style=\"font-size:13px;color:var(--onv)\">This page is switched off at the moment.</div>");
            }
        }
        return b.append("</div>").toString();
    }

    /** The dashboard card: empty (not drawn) once the site is set up and off; the way in while it is not set up. */
    public static String dashboardCard(PublicSite site, boolean dismissed) {
        if (site == null) {
            return "";
        }
        PublicSite.Settings s = site.settings();
        if (s.enabled()) {
            String rows = urlRows(site);
            String state = site.boundPort() > 0 ? "Running on " + s.bind() + ":" + site.boundPort() + "." : "Not running: " + (site.lastError().isEmpty() ? "see the settings." : site.lastError());
            return "<div style=\"display:flex;flex-direction:column;gap:8px\"><div style=\"color:var(--onv);font-size:14px\">" + M3.esc(state) + "</div>" + rows
                    + "<div>" + M3.linkButton("text", "tune", "Public website settings", "/community-status#public-website", null) + "</div></div>";
        }
        if (dismissed) {
            return "";
        }
        return "<div style=\"display:flex;flex-direction:column;gap:10px\"><div style=\"color:var(--onv);font-size:14px\">"
                + "Give your players a website: a status page, whitelist applications, ban appeals and support tickets on their own port, without exposing this panel. It is off until you set it up.</div>"
                + "<div>" + M3.linkButton("filled", "public", "Set up", "/community-status#public-website", null) + "</div></div>";
    }

    /** The lines for the console and the {@code /dash site} command. */
    public static java.util.List<String> consoleLines(PublicSite site) {
        java.util.List<String> out = new java.util.ArrayList<>();
        if (site == null) {
            out.add("The public website is not available on this server.");
            return out;
        }
        PublicSite.Settings s = site.settings();
        out.add(!s.enabled() ? "Public website: off. The main admin sets it up in the panel under Status page > Public website."
                : site.boundPort() > 0 ? "Public website: listening on " + s.bind() + ":" + site.boundPort() + "."
                : "Public website: not running (" + (site.lastError().isEmpty() ? "see the panel" : site.lastError()) + ").");
        for (PublicSite.Page page : site.pages()) {
            if (page.on()) {
                String known = site.addressInfo().address();
                out.add(page.label() + ": " + (known.isEmpty() ? page.path() + " (the full address is learned when the main admin opens the panel with the server's real address)" : known + page.path()));
            }
        }
        return out;
    }

    /** Form field name of the path input of {@code page}. */
    public static String pathField(PublicSite.Page page) {
        return "path_" + page.key().replaceAll("[^a-z0-9]", "_");
    }

    /** The settings section body ({@code actionPath} = POST route that calls {@link PublicSite#save}). */
    public static String settingsForm(PublicSite site, String actionPath, boolean admin) {
        PublicSite.Settings s = site.settings();
        boolean dis = !admin;
        StringBuilder b = new StringBuilder();
        String state;
        if (!s.enabled()) {
            state = "<div style=\"color:var(--onv);font-size:14px\">The public website is off: the public pages are served on the panel's own port, as before.</div>";
        } else if (site.boundPort() > 0) {
            state = "<div style=\"color:var(--onv);font-size:14px\">The public website is running on <b>" + M3.esc(s.bind()) + ":" + site.boundPort() + "</b>. It serves only the pages below; the panel is not reachable there.</div>";
        } else {
            state = PublicUi.notice("err", M3.esc(site.lastError().isEmpty() ? "The public website is not running." : site.lastError()));
        }
        b.append(state);
        if (dis) {
            b.append("<div style=\"color:var(--onv);font-size:14px\">Only the main admin can change these settings.</div>");
        }
        b.append(AdminUi.formOpen(actionPath))
                .append(AdminUi.checkbox("site_enabled", "Serve the public pages on their own port (public website)", s.enabled(), dis))
                .append(AdminUi.input("site_port", "Port of the public website (1024-65535)", Integer.toString(s.port()), 5, dis))
                .append(AdminUi.input("site_bind", "Bind address (127.0.0.1 for a reverse proxy on this machine, 0.0.0.0 for everybody)", s.bind(), 45, dis))
                .append(AdminUi.checkbox("site_also_panel", "Keep the public pages on the panel port as well", s.alsoOnPanel(), dis))
                .append(AdminUi.input("site_title", "Site title (landing page and browser tab)", s.title(), 60, dis))
                .append(AdminUi.input("site_tagline", "Short text below the title", s.tagline(), 200, dis))
                .append("<div style=\"font-weight:600\">Page paths (one lower-case word, applied immediately)</div>");
        for (PublicSite.Page page : site.pages()) {
            b.append(AdminUi.input(pathField(page), page.label() + " (empty = " + page.defaultPath() + ")", page.path().equals(page.defaultPath()) ? "" : page.path(), 33, dis));
        }
        b.append("<div style=\"color:var(--onv);font-size:13px\">Put a reverse proxy in front for HTTPS and a domain, and add its address under trusted proxies in the panel settings so visitors are counted by their real address.</div>");
        if (admin) {
            b.append("<div>").append(M3.button("filled", "save", "Save public website", null)).append("</div>");
        }
        return b.append("</form>").toString();
    }

    public static final List<String> TEXTS = List.of(
            "Public website", "No pages are published right now.", "Whitelist application", "Ban appeal",
            "The public website is off: the public pages are served on the panel's own port, as before.",
            "The public website is not running.", "Only the main admin can change these settings.",
            "Serve the public pages on their own port (public website)", "Port of the public website (1024-65535)",
            "Bind address (127.0.0.1 for a reverse proxy on this machine, 0.0.0.0 for everybody)",
            "Keep the public pages on the panel port as well", "Site title (landing page and browser tab)", "Short text below the title",
            "Page paths (one lower-case word, applied immediately)",
            "Put a reverse proxy in front for HTTPS and a domain, and add its address under trusted proxies in the panel settings so visitors are counted by their real address.",
            "Save public website", "Public address", "Address settings", "Detected automatically. ", "Set by you. ", "Change or test the address", "Dash learns the full address when you open this panel with your server's real address (not localhost). ", "Copy", "Open", "This page is switched off at the moment.",
            "Public website settings", "Set up",
            "Give your players a website: a status page, whitelist applications, ban appeals and support tickets on their own port, without exposing this panel. It is off until you set it up.");
}
