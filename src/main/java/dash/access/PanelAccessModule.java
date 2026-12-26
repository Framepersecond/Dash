package dash.access;

import dash.adm.SecUi;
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
                Route.post(PAGE + "/check", PERMISSION, this::check).adminOnly(),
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
        String ip = r.clientIp();
        boolean matchesNow = Cidr.anyContains(access.allowList(), ip);
        PanelAccess.Preview verdict = preview != null ? preview : PanelAccess.preview(s, peer(r), mode());
        StringBuilder html = new StringBuilder(14_000).append(SecUi.open("ip"));
        if (!PanelAccess.Holder.installed()) {
            html.append(SecUi.note("info", "info", "The allow-list is not available right now."));
        }
        if ("saved".equals(r.query("m"))) {
            html.append(SecUi.note("ok", "check_circle", "The allow-list settings were saved."));
        }
        if (error != null) {
            html.append(SecUi.note("err", "error", M3.esc(error)));
        }
        int entries = access.allowList().size();
        String stats = SecUi.stat(Integer.toString(entries), entries == 1 ? "Allowed entry" : "Allowed entries", "")
                + SecUi.stat(Integer.toString(access.trustedProxies().size()), access.trustedProxies().size() == 1 ? "Trusted proxy" : "Trusted proxies", "");
        SecUi.heroArt(current.enabled() ? "gate-closed" : "gate-open");
        html.append(SecUi.hero(current.enabled() ? "warn" : "info", "lan", 2, "IP allow-list",
                current.enabled() ? "Only listed addresses can open the panel" : "The allow-list is off",
                "When the allow-list is on, the panel answers only requests from these addresses and networks, "
                        + "before anybody signs in: pages, the APIs and the MCP endpoint alike. Everybody else gets a short &quot;Access denied&quot; page.",
                null, stats));
        html.append("<div class=\"sx-cols\"><div class=\"sx-stack\">");
        html.append(verdictPanel(s, verdict, preview != null, ip, current.enabled(), matchesNow, access.allowList().isEmpty()));

        StringBuilder form = new StringBuilder();
        String ro = admin ? "" : " disabled";
        form.append("<form action=\"").append(PAGE).append("/save\" method=\"post\" class=\"sx-form\" data-sx-ip-form>");
        form.append(SecUi.switchRow("enabled", "1", s.enabled(), !admin, "Allow-list on (only the addresses below may open the panel)"));
        form.append(SecUi.field("Allowed addresses and networks (one per line, e.g. 203.0.113.7, 198.51.100.0/24, 2001:db8::/32; # starts a comment)",
                "<textarea name=\"entries\" rows=\"6\" spellcheck=\"false\"" + ro + ">" + M3.esc(s.entries()) + "</textarea>"));
        form.append(SecUi.field("Trusted proxies (empty = loopback and private networks)",
                "<textarea name=\"trusted\" rows=\"3\" spellcheck=\"false\"" + ro + ">" + M3.esc(s.trustedProxies()) + "</textarea>"));
        form.append("<p class=\"sx-small\">X-Forwarded-For and X-Real-IP are only believed when the connection comes from a trusted proxy. "
                + "Behind a reverse proxy, list its address here. The same rule decides the address shown in sessions and the audit log.</p>");
        if (admin) {
            boolean showConfirm = s.enabled() && !verdict.allowed();
            form.append("<label class=\"sx-tick sx-lock-confirm\" data-sx-lock-only").append(showConfirm ? "" : " hidden")
                    .append("><input type=\"checkbox\" name=\"confirm_lockout\" value=\"1\"><span>I understand that these settings may lock me out of the panel</span></label>");
            form.append("<div class=\"sx-actions\">")
                    .append(SecUi.button("tonal", "visibility", "Preview: would I be locked out?", "formaction=\"" + PAGE + "/preview\""))
                    .append(SecUi.button("filled", "save", "Save", null)).append("</div>");
        } else {
            form.append(SecUi.note("info", "lock", "Only the main admin can change the allow-list."));
        }
        form.append("</form>");
        html.append(SecUi.card("edit", "Settings", "info", SecUi.dotChip(current.enabled() ? "On" : "Off", current.enabled() ? "warn" : "neutral"), form.toString()));
        html.append("</div><aside class=\"sx-stack\">");
        html.append(SecUi.card("terminal", "Emergency switch", "err", null,
                "<p class=\"sx-note\">Locked out? In the server console run <code>/dash allowlist off</code> "
                        + "(and <code>/dash allowlist status</code> to check). The list is kept, only switched off. Requests from this machine "
                        + "to the health and NeoDash bridge endpoints are always let through.</p>"
                        + "<div class=\"sx-actions\">" + SecUi.smallButton("tonal", "content_copy", "Copy command", "type=\"button\" data-sx-copy=\"/dash allowlist off\" data-sx-text=\"/dash allowlist off\"") + "</div>"));
        html.append(SecUi.card("lightbulb", "Before you switch it on", "tert", null,
                "<ol class=\"sx-tips\"><li>Add your own address first. The panel above tells you at once if you are missing.</li>"
                        + "<li>Behind a reverse proxy, list the proxy under trusted proxies, or every visitor looks like the proxy.</li>"
                        + "<li>Keep a console open the first time, so <code>/dash allowlist off</code> is one command away.</li></ol>"));
        html.append("</aside></div>").append(SecUi.close());
        return html.toString();
    }

    private String verdictPanel(PanelAccess.Settings s, PanelAccess.Preview p, boolean isPreview, String ip, boolean currentOn, boolean matchesNow, boolean emptyList) {
        String tone;
        String icon;
        String head;
        String detail;
        String shownIp = M3.esc(p.clientIp());
        if (s.enabled()) {
            if (p.allowed()) {
                tone = "ok";
                icon = "verified_user";
                head = "You stay in";
                detail = (isPreview ? "Preview: with" : "With") + " these settings your address " + shownIp + " is allowed (rule " + M3.esc(p.matchedRule()) + ").";
            } else {
                tone = "err";
                icon = "block";
                head = "You would be locked out";
                detail = (isPreview ? "Preview: with" : "With") + " these settings your address " + shownIp + " is " + (isPreview ? "NOT" : "not") + " on the list. Saving would lock you out.";
            }
        } else if (p.allowed()) {
            tone = "info";
            icon = "lock_open";
            head = "The list is off";
            detail = "If you switched it on now, your address " + shownIp + " would still be allowed (rule " + M3.esc(p.matchedRule()) + ").";
        } else {
            tone = "warn";
            icon = "warning";
            head = "The list is off";
            detail = (emptyList ? "The list is empty. " : "") + "Your address " + shownIp + " is " + (isPreview ? "NOT" : "not")
                    + " on the list: switching the list on would lock you out.";
        }
        String own = currentOn ? (matchesNow ? "It is on the list." : "It is not on the list (you are let in by an exemption).")
                : (emptyList ? "The list is empty." : matchesNow ? "It is on the list." : "It is not on the list: switching the list on would lock you out.");
        return "<section class=\"sx-verdict\" data-tone=\"" + tone + "\" data-sx-ip-check=\"" + PAGE + "/check\" aria-live=\"polite\"><div class=\"v-ic\">" + SecUi.badge(icon, 2)
                + "</div><div class=\"v-tx\"><small>Would I be locked out?</small><b class=\"v-head\">" + head + "</b><p class=\"v-detail\">" + detail + "</p></div>"
                + "<div class=\"v-ip\"><small>Your address as seen by the panel</small><code>" + M3.esc(ip.isEmpty() ? "unknown" : ip) + "</code><span class=\"sx-small\">" + own + "</span></div></section>";
    }

    private FeatureResponse check(FeatureRequest r) {
        PanelAccess.Settings s = proposed(r);
        List<String> errors = PanelAccess.validate(s);
        PanelAccess.Preview p = PanelAccess.preview(s, peer(r), mode());
        StringBuilder j = new StringBuilder("{\"enabled\":").append(s.enabled()).append(",\"allowed\":").append(p.allowed())
                .append(",\"ip\":\"").append(json(p.clientIp())).append("\",\"rule\":\"").append(json(p.matchedRule())).append("\",\"errors\":[");
        for (int i = 0; i < errors.size(); i++) {
            j.append(i == 0 ? "" : ",").append('"').append(json(errors.get(i))).append('"');
        }
        return FeatureResponse.json(j.append("]}").toString());
    }

    private static String json(String v) {
        if (v == null) {
            return "";
        }
        StringBuilder b = new StringBuilder(v.length() + 8);
        for (int i = 0; i < v.length(); i++) {
            char c = v.charAt(i);
            if (c == '"' || c == '\\') {
                b.append('\\').append(c);
            } else if (c < 0x20) {
                b.append(' ');
            } else {
                b.append(c);
            }
        }
        return b.toString();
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
