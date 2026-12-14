package dash.access;

import dash.feature.FeatureHost;
import dash.feature.FeatureModule;
import dash.feature.FeatureRequest;
import dash.feature.FeatureResponse;
import dash.security.ClientIp;
import dash.web.M3;

import java.util.List;
import java.util.Map;

/**
 * "IP allow-list" page: the main admin edits the panel's allow-list (CIDR, IPv4 and IPv6) and the trusted proxies,
 * switches it on or off and sees beforehand whether the change would lock them out (the address their own request
 * resolves to under the new settings). Enabling a list that does not contain that address is refused unless the
 * confirmation box is ticked. Everybody else with the settings right sees the state read-only. The emergency switch is
 * the console command {@code /dash allowlist off}. Platform free; the state lives in {@link PanelAccess}.
 */
public final class PanelAccessModule implements FeatureModule {
    public static final String ID = "ip-allowlist";
    public static final String PERMISSION = "dash.web.settings.write";
    static final String PAGE = "/ip-allowlist";

    private volatile FeatureHost host;

    @Override
    public String id() {
        return ID;
    }

    @Override
    public String displayName() {
        return "IP allow-list";
    }

    @Override
    public void onEnable(FeatureHost host) {
        this.host = host;
    }

    @Override
    public List<Route> routes() {
        return List.of(
                Route.get(PAGE, PERMISSION, r -> FeatureResponse.page("IP allow-list", page(r, null, null, null))),
                Route.post(PAGE + "/preview", PERMISSION, this::preview).adminOnly(),
                Route.post(PAGE + "/save", PERMISSION, this::save).adminOnly());
    }

    @Override
    public List<NavItem> navItems() {
        return List.of(NavItem.of("IP allow-list", PAGE, "lan", PERMISSION).inGroup("Admin"));
    }

    @Override
    public List<String> translations() {
        return TEXTS;
    }

    // ------------------------------------------------------------------ handlers

    private ClientIp.Mode mode() {
        FeatureHost h = host;
        if (h == null) {
            return ClientIp.Mode.AUTO;
        }
        return ClientIp.mode(h.configString("proxy.client-ip", "auto"), h.configBoolean("proxy.trust-forwarded-headers", false));
    }

    private static PanelAccess.Settings proposed(FeatureRequest r) {
        return new PanelAccess.Settings("1".equals(r.form("enabled")), limit(r.form("entries")), limit(r.form("trusted")));
    }

    private static String limit(String value) {
        if (value == null) {
            return "";
        }
        return value.length() > 20_000 ? value.substring(0, 20_000) : value;
    }

    /** The current request as the filter saw it; without the filter (tests) the resolved address stands in. */
    private static PanelAccess.Peer peer(FeatureRequest r) {
        PanelAccess.Peer p = PanelAccess.currentPeer();
        return p != null ? p : new PanelAccess.Peer(r.clientIp(), Map.of());
    }

    private FeatureResponse preview(FeatureRequest r) {
        PanelAccess.Settings s = proposed(r);
        PanelAccess.Preview p = PanelAccess.preview(s, peer(r), mode());
        return FeatureResponse.page("IP allow-list", page(r, s, p, null));
    }

    private FeatureResponse save(FeatureRequest r) {
        PanelAccess access = PanelAccess.Holder.current();
        if (!PanelAccess.Holder.installed()) {
            return FeatureResponse.page("IP allow-list", page(r, null, null, "The allow-list is not available right now."));
        }
        PanelAccess.Settings s = proposed(r);
        List<String> errors = PanelAccess.validate(s);
        PanelAccess.Preview p = PanelAccess.preview(s, peer(r), mode());
        if (!errors.isEmpty()) {
            return FeatureResponse.page("IP allow-list", page(r, s, p, String.join(" ", errors)));
        }
        boolean lockout = s.enabled() && !p.allowed();
        if (lockout && !"1".equals(r.form("confirm_lockout"))) {
            host.audit("IP_ALLOWLIST_REFUSED", "reason=would_lock_out ip=" + p.clientIp(), r.user(), r.clientIp());
            return FeatureResponse.page("IP allow-list", page(r, s, p,
                    "Not saved: your own address " + p.clientIp() + " is not on the list, so you would be locked out. Add it, or tick the confirmation box if that is really what you want."));
        }
        boolean wasOn = access.enabled();
        try {
            access.apply(s);
        } catch (IllegalArgumentException ex) {
            return FeatureResponse.page("IP allow-list", page(r, s, p, ex.getMessage()));
        } catch (Exception ex) {
            host.warn("IP allow-list could not be saved", ex);
            return FeatureResponse.page("IP allow-list", page(r, s, p, "The settings could not be saved."));
        }
        host.audit("IP_ALLOWLIST_CHANGED", "enabled=" + s.enabled() + " entries=" + access.allowList().size()
                + " trusted_proxies=" + access.trustedProxies().size() + (lockout ? " self_lockout=true" : ""), r.user(), r.clientIp());
        if (s.enabled() != wasOn) {
            host.notifyStaff("Panel IP allow-list " + (s.enabled() ? "switched on" : "switched off"),
                    r.user() + (s.enabled() ? " switched the panel IP allow-list on (" + access.allowList().size() + " entries)." : " switched the panel IP allow-list off."),
                    FeatureHost.Severity.WARNING);
        }
        return FeatureResponse.redirect(PAGE + "?m=saved");
    }

    // ------------------------------------------------------------------ page

    private String page(FeatureRequest r, PanelAccess.Settings shown, PanelAccess.Preview preview, String error) {
        PanelAccess access = PanelAccess.Holder.current();
        PanelAccess.Settings current = access.settings();
        PanelAccess.Settings s = shown != null ? shown : current;
        boolean admin = r.isMainAdmin();
        StringBuilder html = new StringBuilder("<div style=\"display:flex;flex-direction:column;gap:16px;max-width:900px\">");
        if (!PanelAccess.Holder.installed()) {
            html.append(M3.banner("info", "The allow-list is not available right now.", "info"));
        }
        if ("saved".equals(r.query("m"))) {
            html.append(M3.banner("check_circle", "The allow-list settings were saved.", "ok"));
        }
        if (error != null) {
            html.append(M3.banner("error", M3.esc(error), "err"));
        }
        String ip = r.clientIp();
        boolean matchesNow = Cidr.anyContains(access.allowList(), ip);
        StringBuilder state = new StringBuilder();
        state.append("<div style=\"color:var(--onv);font-size:14px\">When the allow-list is on, the panel answers only requests from these addresses and networks, "
                + "before anybody signs in: pages, the APIs and the MCP endpoint alike. Everybody else gets a short &quot;Access denied&quot; page. "
                + "The server console is never affected: <code>/dash allowlist off</code> switches the list off at once.</div>");
        state.append(M3.row("person_pin_circle", "Your address as seen by the panel: " + M3.esc(ip.isEmpty() ? "unknown" : ip),
                current.enabled() ? (matchesNow ? "It is on the list." : "It is not on the list (you are let in by an exemption).")
                        : (access.allowList().isEmpty() ? "The list is empty." : matchesNow ? "It is on the list." : "It is not on the list: switching the list on would lock you out."),
                null, null));
        html.append(M3.section("lan", "IP allow-list", current.enabled() ? M3.chip("On", "warn") : M3.chip("Off", "neutral"), state.toString()));

        if (preview != null) {
            String text = preview.allowed()
                    ? "Preview: with these settings your address " + M3.esc(preview.clientIp()) + " is allowed (rule " + M3.esc(preview.matchedRule()) + ")."
                    : "Preview: with these settings your address " + M3.esc(preview.clientIp()) + " is NOT on the list. "
                    + (s.enabled() ? "Saving would lock you out." : "Switching the list on would lock you out.");
            html.append(M3.banner(preview.allowed() ? "check_circle" : "warning", text, preview.allowed() ? "ok" : "warn"));
        }

        StringBuilder form = new StringBuilder();
        String ro = admin ? "" : " disabled";
        form.append("<form action=\"").append(PAGE).append("/save\" method=\"post\" style=\"display:flex;flex-direction:column;gap:14px\">");
        form.append("<label style=\"display:flex;gap:8px;align-items:center\"><input type=\"checkbox\" name=\"enabled\" value=\"1\"")
                .append(s.enabled() ? " checked" : "").append(ro).append("> Allow-list on (only the addresses below may open the panel)</label>");
        form.append(M3.field("Allowed addresses and networks (one per line, e.g. 203.0.113.7, 198.51.100.0/24, 2001:db8::/32; # starts a comment)",
                "<textarea name=\"entries\" rows=\"6\" spellcheck=\"false\"" + ro + ">" + M3.esc(s.entries()) + "</textarea>", "var(--scl)"));
        form.append(M3.field("Trusted proxies (empty = loopback and private networks)",
                "<textarea name=\"trusted\" rows=\"3\" spellcheck=\"false\"" + ro + ">" + M3.esc(s.trustedProxies()) + "</textarea>", "var(--scl)"));
        form.append("<div style=\"font-size:13px;color:var(--onv)\">X-Forwarded-For and X-Real-IP are only believed when the connection comes from a trusted proxy. "
                + "Behind a reverse proxy, list its address here. The same rule decides the address shown in sessions and the audit log.</div>");
        if (admin) {
            form.append("<label style=\"display:flex;gap:8px;align-items:center\"><input type=\"checkbox\" name=\"confirm_lockout\" value=\"1\"> "
                    + "I understand that these settings may lock me out of the panel</label>");
            form.append("<div style=\"display:flex;gap:8px;flex-wrap:wrap\">")
                    .append(M3.button("tonal", "visibility", "Preview: would I be locked out?", "formaction=\"" + PAGE + "/preview\""))
                    .append(M3.button("filled", "save", "Save", null)).append("</div>");
        } else {
            form.append(M3.banner("lock", "Only the main admin can change the allow-list.", "info"));
        }
        form.append("</form>");
        html.append(M3.section("edit", "Settings", null, form.toString()));
        html.append(M3.section("terminal", "Emergency switch", null,
                "<div style=\"font-size:14px;color:var(--onv)\">Locked out? In the server console run <code>/dash allowlist off</code> "
                        + "(and <code>/dash allowlist status</code> to check). The list is kept, only switched off. Requests from this machine "
                        + "to the health and NeoDash bridge endpoints are always let through.</div>"));
        return html.append("</div>").toString();
    }

    static final List<String> TEXTS = List.of(
            "IP allow-list", "Settings", "Emergency switch", "On", "Off", "Save", "Preview: would I be locked out?",
            "Allow-list on (only the addresses below may open the panel)",
            "Allowed addresses and networks (one per line, e.g. 203.0.113.7, 198.51.100.0/24, 2001:db8::/32; # starts a comment)",
            "Trusted proxies (empty = loopback and private networks)",
            "I understand that these settings may lock me out of the panel",
            "Only the main admin can change the allow-list.",
            "The allow-list settings were saved.",
            "The allow-list is not available right now.",
            "It is on the list.", "The list is empty.");
}
