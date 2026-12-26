package dash.sessions;

import dash.adm.SecUi;
import dash.feature.FeatureModule;
import dash.feature.FeatureHost;
import dash.feature.FeatureRequest;
import dash.feature.FeatureResponse;
import dash.web.M3;

import java.time.Instant;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * "Sessions" page: every user sees their own signed-in browsers (device and browser from the User-Agent, address as the
 * panel resolves it behind proxies, when it started, when it was last used, which one is this one) and can sign out one
 * or all others. The main admin sees and ends the sessions of every user. New-device alerts (see {@link DeviceTracker})
 * are shown here and counted in the navigation badge. Platform free; the live sessions belong to the web server and
 * come through {@link SessionAccess}.
 */
public final class SessionsModule implements FeatureModule {
    public static final String ID = "sessions";
    public static final String PERMISSION = "dash.web.account.security";
    /** Changing where login alerts go is a panel setting (main admin, like the other security settings). */
    public static final String SETTINGS_PERMISSION = "dash.web.settings.write";
    static final String PAGE = "/sessions";
    private static final DateTimeFormatter STAMP = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm 'UTC'").withZone(ZoneOffset.UTC);

    private volatile FeatureHost host;

    @Override
    public String id() {
        return ID;
    }

    @Override
    public String displayName() {
        return "Sessions";
    }

    @Override
    public void onEnable(FeatureHost host) {
        this.host = host;
        SessionAccess access = SessionAccess.Holder.current();
        if (access != null && access.devices() != null) {
            access.devices().configureAlerts(() -> LoginAlerts.Settings.from(host), line -> {
                dash.securitycheck.SecurityPlatform platform = dash.securitycheck.SecurityPlatform.Holder.current();
                if (platform != null) {
                    platform.notifyOps(line);
                }
            });
        }
    }

    @Override
    public List<Route> routes() {
        return List.of(
                Route.get(PAGE, PERMISSION, r -> page(r)),
                Route.post(PAGE + "/revoke", PERMISSION, this::revoke),
                Route.post(PAGE + "/revoke-others", PERMISSION, this::revokeOthers),
                Route.post(PAGE + "/revoke-user", PERMISSION, this::revokeUser).adminOnly(),
                Route.post(PAGE + "/login-alerts", SETTINGS_PERMISSION, this::saveLoginAlerts).adminOnly());
    }

    @Override
    public List<SettingsSection> settingsSections() {
        return List.of(new SettingsSection("login-alerts", "Login alerts", "notification_important", SETTINGS_PERMISSION,
                () -> loginAlertSettings(host)));
    }

    @Override
    public List<NavItem> navItems() {
        return List.of(NavItem.of("Sessions", PAGE, "devices", PERMISSION).inGroup("Admin").withBadge(() -> {
            SessionAccess access = SessionAccess.Holder.current();
            FeatureHost h = host;
            return access == null || h == null ? 0 : access.devices().unseen(h.currentUser());
        }));
    }

    @Override
    public List<String> translations() {
        return TEXTS;
    }

    // ------------------------------------------------------------------ handlers

    private FeatureResponse revoke(FeatureRequest r) {
        SessionAccess access = SessionAccess.Holder.current();
        if (access == null) {
            return back("unavailable", true, 0);
        }
        String id = r.form("id") == null ? "" : r.form("id").trim();
        SessionAccess.Entry target = null;
        for (SessionAccess.Entry e : r.isMainAdmin() ? access.listAll() : access.list(r.user())) {
            if (e.id().equals(id)) {
                target = e;
                break;
            }
        }
        if (target == null) {
            return back("unknown", true, 0);
        }
        if (target.id().equals(r.sessionId())) {
            return back("current", true, 0);
        }
        if (!access.revoke(id)) {
            return back("unknown", true, 0);
        }
        String label = DeviceInfo.parse(target.userAgent()).label();
        boolean own = target.user().equalsIgnoreCase(r.user());
        host.audit("SESSION_REVOKED", "target=" + target.user() + " device=" + label + " ip=" + target.ip()
                + (own ? "" : " by_admin=true"), r.user(), r.clientIp());
        if (!own) {
            access.devices().note(target.user(), "revoked", r.user(), label, target.ip());
        }
        return back("revoked", false, 1);
    }

    private FeatureResponse revokeOthers(FeatureRequest r) {
        SessionAccess access = SessionAccess.Holder.current();
        if (access == null) {
            return back("unavailable", true, 0);
        }
        int n = access.revokeOthers(r.user(), r.sessionId());
        host.audit("SESSIONS_REVOKED_OTHERS", "count=" + n, r.user(), r.clientIp());
        return back("others", false, n);
    }

    private FeatureResponse revokeUser(FeatureRequest r) {
        SessionAccess access = SessionAccess.Holder.current();
        if (access == null) {
            return back("unavailable", true, 0);
        }
        String user = r.form("user") == null ? "" : r.form("user").trim();
        boolean exists = false;
        for (SessionAccess.Entry e : access.listAll()) {
            if (e.user().equalsIgnoreCase(user)) {
                exists = true;
                user = e.user();
                break;
            }
        }
        if (!exists) {
            return back("unknown", true, 0);
        }
        boolean self = user.equalsIgnoreCase(r.user());
        int n = self ? access.revokeOthers(user, r.sessionId()) : access.revokeAll(user);
        host.audit("SESSIONS_REVOKED_USER", "target=" + user + " count=" + n, r.user(), r.clientIp());
        if (!self && n > 0) {
            access.devices().note(user, "revoked", r.user(), n + " session(s)", "");
        }
        return back("user", false, n);
    }

    private FeatureResponse saveLoginAlerts(FeatureRequest r) {
        boolean discord = "1".equals(r.form("discord"));
        boolean ingame = "1".equals(r.form("ingame"));
        boolean country = "1".equals(r.form("country"));
        host.configSet(LoginAlerts.KEY_DISCORD, discord);
        host.configSet(LoginAlerts.KEY_INGAME, ingame);
        host.configSet(LoginAlerts.KEY_COUNTRY, country);
        host.audit("LOGIN_ALERTS_SETTINGS", "discord=" + discord + " ingame=" + ingame + " country=" + country, r.user(), r.clientIp());
        return back("alerts", false, 0);
    }

    /** The settings tab: where sign-ins from a new device or country are reported. */
    static String loginAlertSettings(FeatureHost host) {
        LoginAlerts.Settings s = LoginAlerts.Settings.from(host);
        boolean editable = host != null && host.isMainAdmin(host.currentUser());
        StringBuilder b = new StringBuilder();
        b.append("<div style=\"color:var(--onv);font-size:14px\">A sign-in from a new device or a new country is always shown to the user on the Sessions page and written to the audit log. Choose where else it is reported. Texts that leave the panel never contain the full address.</div>");
        b.append("<form action=\"").append(PAGE).append("/login-alerts\" method=\"post\" style=\"display:flex;flex-direction:column;gap:10px;margin:0\">");
        b.append(checkbox("discord", s.discord(), editable, "Discord (webhook event \"security\")", "Off by default. The message names the user, the device and the country, the address only with its last part hidden."));
        b.append(checkbox("ingame", s.ingame(), editable, "Operators in game", "A short chat line to online operators (servers with a game only)."));
        b.append(checkbox("country", s.country(), editable, "Detect new countries", "Uses the country header Cloudflare adds when the panel is reached through Cloudflare. No address is sent anywhere. Without Cloudflare only new devices are reported."));
        if (editable) {
            b.append("<div>").append(M3.button("filled", "save", "Save", null)).append("</div>");
        } else {
            b.append("<div style=\"font-size:13px;color:var(--onv)\">Only the main admin can change these settings.</div>");
        }
        return b.append("</form>").toString();
    }

    private static String checkbox(String name, boolean on, boolean editable, String label, String help) {
        return "<label style=\"display:flex;gap:10px;align-items:flex-start;font-size:14px\"><input type=\"checkbox\" name=\"" + name + "\" value=\"1\""
                + (on ? " checked" : "") + (editable ? "" : " disabled") + " style=\"margin-top:3px\"><span><span style=\"font-weight:600\">" + M3.esc(label)
                + "</span><br><span style=\"color:var(--onv);font-size:13px\">" + M3.esc(help) + "</span></span></label>";
    }

    private static FeatureResponse back(String code, boolean error, int n) {
        return FeatureResponse.redirect(PAGE + "?m=" + code + (n > 0 ? "&n=" + n : "") + (error ? "&e=1" : ""));
    }

    // ------------------------------------------------------------------ page

    private static final Map<String, String> MESSAGES = Map.of(
            "revoked", "The session was signed out.",
            "others", "All other sessions were signed out.",
            "user", "The sessions of that user were signed out.",
            "unknown", "Nothing was changed: that session does not exist any more.",
            "current", "This is the session you are using right now. Use Sign out in the menu to end it.",
            "unavailable", "Sessions are not available right now.",
            "alerts", "The login alert settings were saved.");

    private FeatureResponse page(FeatureRequest r) {
        SessionAccess access = SessionAccess.Holder.current();
        if (access == null) {
            return FeatureResponse.page("Sessions", SecUi.page("sessions", SecUi.note("info", "info", "Sessions are not available right now.")));
        }
        String user = r.user();
        DeviceTracker tracker = access.devices();
        List<DeviceTracker.Alert> alerts = tracker.alerts(user);
        int unseen = tracker.unseen(user);
        List<SessionAccess.Entry> own = new ArrayList<>(access.list(user));
        own.sort((x, y) -> Boolean.compare(y.id().equals(r.sessionId()), x.id().equals(r.sessionId())));
        int others = 0;
        for (SessionAccess.Entry e : own) {
            if (!e.id().equals(r.sessionId())) {
                others++;
            }
        }
        StringBuilder html = new StringBuilder(24_000).append(SecUi.open("sessions"));
        String code = r.query("m");
        if (code != null && MESSAGES.containsKey(code)) {
            boolean err = r.query("e") != null;
            html.append(SecUi.note(err ? "err" : "ok", err ? "error" : "check_circle", M3.esc(MESSAGES.get(code))));
        }
        boolean linkNews = alerts.stream().anyMatch(a -> !a.seen() && a.kind().startsWith("neodash-"));
        if (linkNews) {
            html.append(SecUi.note("warn", "link", "The NeoDash link of your account was changed. If that was not you, open the Security page, remove the link and change your password in NeoDash."));
        }
        if (alerts.stream().anyMatch(a -> !a.seen() && !a.kind().startsWith("neodash-"))) {
            html.append(SecUi.note("warn", "warning", "A new device signed in to an account you look after. If that was not expected, sign out the session below and change the password."));
        }
        // header band
        String title = own.size() == 1 ? "You are signed in on 1 device" : "You are signed in on " + own.size() + " devices";
        StringBuilder stats = new StringBuilder();
        stats.append(SecUi.stat(Integer.toString(own.size()), own.size() == 1 ? "Session" : "Sessions", ""))
                .append(SecUi.stat(Integer.toString(others), others == 1 ? "Other device" : "Other devices", others > 0 ? "warn" : ""))
                .append(SecUi.stat(Integer.toString(unseen), unseen == 1 ? "New alert" : "New alerts", unseen > 0 ? "err" : ""));
        SecUi.heroArt("sessions");
        html.append(SecUi.hero(unseen > 0 ? "warn" : "info", "devices", 1, "Sessions", title,
                "Sign out the ones you do not recognise. A session that is signed out stops working at once, also while a page is open.",
                null, stats.toString()));
        html.append("<div class=\"sx-cols\"><div class=\"sx-stack\">");
        html.append(devices(own, r.sessionId()));
        if (r.isMainAdmin()) {
            html.append(allUsersSection(access, user));
        }
        html.append("</div><aside class=\"sx-stack\">");
        html.append(alertSection(alerts, tracker.devices(user)));
        html.append(endAllCard(others));
        html.append("</aside></div>").append(SecUi.close());
        // Showing the alerts counts as reading them; the history stays in the list.
        tracker.markSeen(user);
        return FeatureResponse.page("Sessions", html.toString());
    }

    private static String devices(List<SessionAccess.Entry> own, String currentId) {
        if (own.isEmpty()) {
            return SecUi.card("devices", "Your sessions", "info", null, SecUi.empty("devices", "No sessions", "Sign in again to see this browser here.", null));
        }
        StringBuilder b = new StringBuilder("<div class=\"sx-devs\">");
        for (SessionAccess.Entry e : own) {
            b.append(deviceCard(e, e.id().equals(currentId), false));
        }
        b.append("</div>");
        return SecUi.card("devices", "Your sessions", "info", SecUi.chip(own.size() + (own.size() == 1 ? " session" : " sessions"), "info"), b.toString());
    }

    private static String deviceCard(SessionAccess.Entry e, boolean current, boolean showUser) {
        DeviceInfo info = DeviceInfo.parse(e.userAgent());
        boolean active = e.lastSeen() > 0 && System.currentTimeMillis() - e.lastSeen() < 5 * 60_000L;
        StringBuilder chips = new StringBuilder();
        if (current) {
            chips.append(SecUi.dotChip("This device", "ok"));
        } else if (active) {
            chips.append(SecUi.dotChip("Active now", "info"));
        }
        if (e.bridge()) {
            chips.append(SecUi.chip("NeoDash", "primary"));
        }
        if (showUser) {
            chips.append(SecUi.chip(e.user(), "neutral"));
        }
        StringBuilder b = new StringBuilder(1_400);
        b.append("<article class=\"sx-dev").append(current ? " is-current" : "").append("\" data-tone=\"").append(current ? "ok" : "info").append("\">")
                .append("<div class=\"sx-dev-ic\">").append(SecUi.badge(info.icon(), M3.indexFor(e.id()) % 5)).append("</div><div class=\"sx-dev-main\"><h3>")
                .append(M3.esc(info.label())).append("</h3><div class=\"sx-chips\">").append(chips).append("</div><dl>")
                .append("<div><dt>Network</dt><dd class=\"mono\">IP ").append(M3.esc(e.ip().isEmpty() ? "unknown" : e.ip())).append("</dd></div>")
                .append("<div><dt>Signed in</dt><dd>").append(e.created() == 0 ? "before the last restart" : SecUi.time(e.created())).append("</dd></div>")
                .append("<div><dt>Last seen</dt><dd>").append(e.lastSeen() == 0 ? "unknown" : SecUi.time(e.lastSeen())).append("</dd></div></dl></div>");
        if (!current) {
            b.append("<form action=\"/sessions/revoke\" method=\"post\" class=\"sx-dev-act\">").append(M3.hidden("id", e.id()))
                    .append(SecUi.smallButton("outline", "logout", "Sign out", M3.confirm("logout", "Sign out this session?", "That browser has to sign in again.", "Sign out", true)))
                    .append("</form>");
        }
        return b.append("</article>").toString();
    }

    private static String endAllCard(int others) {
        String body;
        if (others > 0) {
            body = "<form action=\"/sessions/revoke-others\" method=\"post\">"
                    + SecUi.button("danger", "logout", "Sign out all other sessions", M3.confirm("logout", "Sign out all other sessions?",
                            "Every browser except this one has to sign in again.", "Sign out", true))
                    + "</form>";
        } else {
            body = "<p class=\"sx-small\">There is no other session to end.</p>";
        }
        return SecUi.danger("Lost a device?", "Ends every session except the one you are using now. Use it after a lost phone or a shared computer.", body, others > 0);
    }

    private static String alertSection(List<DeviceTracker.Alert> alerts, List<DeviceTracker.Device> devices) {
        StringBuilder b = new StringBuilder();
        b.append("<p class=\"sx-note\">The panel remembers the browsers and networks you signed in from (only a hash, never the address). A sign-in from one it has not seen before is reported here, in the audit log and, if you chose it, to the Discord event &quot;security&quot;.</p>");
        if (alerts.isEmpty()) {
            b.append(SecUi.empty("notifications", "No alerts", "You will see a note here when a new device signs in.", null));
        } else {
            b.append("<ol class=\"sx-alerts\">");
            for (DeviceTracker.Alert a : alerts) {
                String text;
                String icon;
                switch (a.kind()) {
                    case "admin-device" -> {
                        text = "New device for admin " + M3.esc(a.subject()) + ": " + M3.esc(a.label());
                        icon = "admin_panel_settings";
                    }
                    case "country" -> {
                        text = "Sign-in from a new country: " + M3.esc(a.label());
                        icon = "public";
                    }
                    case "admin-country" -> {
                        text = "Admin " + M3.esc(a.subject()) + " signed in from a new country: " + M3.esc(a.label());
                        icon = "public";
                    }
                    case "neodash-link" -> {
                        text = "Your account was linked with the NeoDash user " + M3.esc(a.subject());
                        icon = "link";
                    }
                    case "neodash-unlink" -> {
                        text = "The link with the NeoDash user " + M3.esc(a.subject()) + " was removed";
                        icon = "link_off";
                    }
                    case "revoked" -> {
                        text = "A session of yours was signed out by " + M3.esc(a.subject()) + (a.label().isEmpty() ? "" : " (" + M3.esc(a.label()) + ")");
                        icon = "logout";
                    }
                    default -> {
                        text = "New device signed in: " + M3.esc(a.label());
                        icon = "devices";
                    }
                }
                String sub = SecUi.time(a.time()) + (a.country().isEmpty() ? "" : " &middot; Country " + M3.esc(a.country()))
                        + (a.ip().isEmpty() ? "" : " &middot; IP " + M3.esc(a.ip()));
                b.append("<li data-tone=\"").append(a.seen() ? "neutral" : "warn").append("\"><span class=\"node\"><span class=\"material-symbols-rounded\" aria-hidden=\"true\">").append(icon)
                        .append("</span></span><div class=\"tx\"><b>").append(text).append("</b><small>").append(sub).append("</small></div>")
                        .append(a.seen() ? "" : SecUi.chip("New", "warn")).append("</li>");
            }
            b.append("</ol>");
        }
        String chip = SecUi.chip(devices.size() + (devices.size() == 1 ? " known device" : " known devices"), "neutral");
        return SecUi.card("notifications", "Alerts", "warn", chip, b.toString());
    }

    private static String allUsersSection(SessionAccess access, String self) {
        Map<String, List<SessionAccess.Entry>> byUser = new LinkedHashMap<>();
        List<SessionAccess.Entry> all = new ArrayList<>(access.listAll());
        all.sort((x, y) -> x.user().compareToIgnoreCase(y.user()));
        for (SessionAccess.Entry e : all) {
            if (!e.user().equalsIgnoreCase(self)) {
                byUser.computeIfAbsent(e.user().toLowerCase(Locale.ROOT), k -> new ArrayList<>()).add(e);
            }
        }
        StringBuilder b = new StringBuilder();
        b.append("<p class=\"sx-note\">As main admin you see the sessions of every user and can end them, for example after a lost device.</p>");
        if (byUser.isEmpty()) {
            b.append(SecUi.empty("group", "Nobody else is signed in", null, null));
        }
        for (List<SessionAccess.Entry> list : byUser.values()) {
            String name = list.get(0).user();
            b.append("<div class=\"sx-person\"><div class=\"sx-person-head\">").append(M3.avatar(name, M3.indexFor(name), 44, 18, 800, null))
                    .append("<b>").append(M3.esc(name)).append("</b>").append(SecUi.chip(list.size() + (list.size() == 1 ? " session" : " sessions"), "info"))
                    .append("<span class=\"sp\"></span><form action=\"/sessions/revoke-user\" method=\"post\">").append(M3.hidden("user", name))
                    .append(SecUi.smallButton("danger", "logout", "Sign out all", M3.confirm("logout", "Sign out all sessions of " + name + "?",
                            "Every browser of that user has to sign in again.", "Sign out", true)))
                    .append("</form></div><div class=\"sx-devs compact\">");
            for (SessionAccess.Entry e : list) {
                b.append(deviceCard(e, false, false));
            }
            b.append("</div></div>");
        }
        return SecUi.card("admin_panel_settings", "All users", "tert", SecUi.chip("Main admin", "primary"), b.toString());
    }

    // ------------------------------------------------------------------ texts for the translation run

    private static final List<String> TEXTS = List.of(
            "Sessions", "Your sessions", "This device", "Sign out", "Sign out all other sessions", "Sign out all sessions of ...", "Sign out all", "All users", "Alerts",
            "No sessions", "No alerts", "You will see a note here when a new device signs in.", "Main admin", "Nobody else is signed in", "New",
            "These browsers are signed in to your account. Sign out the ones you do not recognise. A session that is signed out stops working at once, also while a page is open.",
            "The panel remembers the browsers and networks you signed in from (only a hash, never the address). A sign-in from one it has not seen before is reported here, in the audit log and, if you chose it, to the Discord event \"security\".",
            "As main admin you see the sessions of every user and can end them, for example after a lost device.",
            "Every browser except this one has to sign in again.", "That browser has to sign in again.", "Every browser of that user has to sign in again.",
            "Sign out all other sessions?", "Sign out this session?",
            "IP ...", "Signed in ...", "Last seen ...", "before the last restart", "unknown", "N session(s)", "N known device(s)",
            "A new device signed in to an account you look after. If that was not expected, sign out the session below and change the password.",
            "New device signed in: ...", "New device for admin ...: ...", "A session of yours was signed out by ...",
            "The session was signed out.", "All other sessions were signed out.", "The sessions of that user were signed out.",
            "Nothing was changed: that session does not exist any more.",
            "This is the session you are using right now. Use Sign out in the menu to end it.", "Sessions are not available right now.",
            "Login alerts", "The login alert settings were saved.", "Sign-in from a new country: ...", "Admin ... signed in from a new country: ...", "Country ...",
            "A sign-in from a new device or a new country is always shown to the user on the Sessions page and written to the audit log. Choose where else it is reported. Texts that leave the panel never contain the full address.",
            "Discord (webhook event \"security\")", "Off by default. The message names the user, the device and the country, the address only with its last part hidden.",
            "Operators in game", "A short chat line to online operators (servers with a game only).", "Detect new countries",
            "Uses the country header Cloudflare adds when the panel is reached through Cloudflare. No address is sent anywhere. Without Cloudflare only new devices are reported.",
            "Save", "Only the main admin can change these settings.");
}
