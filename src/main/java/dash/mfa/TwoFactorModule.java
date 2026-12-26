package dash.mfa;

import dash.adm.SecUi;
import dash.feature.FeatureHost;
import dash.feature.FeatureModule;
import dash.feature.FeatureRequest;
import dash.feature.FeatureResponse;
import dash.neolink.OwnerLinkModule;
import dash.neolink.OwnerLinkService;
import dash.sessions.SessionAccess;
import dash.web.M3;

import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/**
 * The "Security" page of the panel: every user sets up their own authenticator app, recovery codes and passkeys; the
 * main admin also sets the "2FA required" policy and resets the factors of a user who lost them. All state lives in
 * {@link TwoFactorService}; the passkey ceremonies run against {@link TwoFactorHttp}. Platform free.
 *
 * <p>Rights: the page is for every signed-in user ({@value #PERMISSION} is granted to every account by the panel), the
 * policy and reset forms are main-admin only. Removing a method asks for the account password again.
 */
public final class TwoFactorModule implements FeatureModule {
    public static final String ID = "two-factor";
    public static final String PERMISSION = "dash.web.account.security";
    static final String PAGE = "/security";
    private static final String ISSUER = "Dash Panel";
    private static final DateTimeFormatter STAMP = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm 'UTC'").withZone(ZoneOffset.UTC);

    private volatile FeatureHost host;
    private volatile TwoFactorService service;

    @Override
    public String id() {
        return ID;
    }

    @Override
    public String displayName() {
        return "Security";
    }

    @Override
    public void onEnable(FeatureHost host) {
        this.host = host;
        this.service = TwoFactorService.forDir(host.dataDir());
    }

    @Override
    public List<Route> routes() {
        return List.of(
                Route.get(PAGE, PERMISSION, r -> page(r, r.query("m"), r.query("e") != null)),
                Route.post(PAGE + "/totp/start", PERMISSION, this::totpStart),
                Route.post(PAGE + "/totp/confirm", PERMISSION, this::totpConfirm),
                Route.post(PAGE + "/totp/disable", PERMISSION, this::totpDisable),
                Route.post(PAGE + "/recovery/regenerate", PERMISSION, this::recoveryRegenerate),
                Route.post(PAGE + "/passkey/remove", PERMISSION, this::passkeyRemove),
                Route.post(PAGE + "/policy", PERMISSION, this::policySave).adminOnly(),
                Route.post(PAGE + "/reset", PERMISSION, this::reset).adminOnly());
    }

    @Override
    public List<NavItem> navItems() {
        return List.of(NavItem.of("Security", PAGE, "shield_lock", PERMISSION).inGroup("Admin"));
    }

    @Override
    public List<String> translations() {
        return TEXTS;
    }

    // ------------------------------------------------------------------ handlers

    private TwoFactorService svc() {
        return service;
    }

    private FeatureResponse totpStart(FeatureRequest r) {
        FeatureResponse denied = confirmPassword(r);
        if (denied != null) {
            return denied;
        }
        TwoFactorService.TotpEnrolment enrolment = svc().beginTotp(r.user(), ISSUER);
        host.audit("2FA_TOTP_ENROLMENT_STARTED", "user=" + r.user(), r.user(), r.clientIp());
        return enrolmentPage(enrolment, false);
    }

    private FeatureResponse totpConfirm(FeatureRequest r) {
        List<String> codes = svc().confirmTotp(r.user(), r.form("code"), r.clientIp());
        if (codes == null) {
            TwoFactorService.TotpEnrolment pending = svc().pendingTotp(r.user(), ISSUER);
            if (pending == null) {
                return back("expired", true);
            }
            return enrolmentPage(pending, true);
        }
        return FeatureResponse.page("Recovery codes", recoveryCodesBody("Two-step verification is on", codes));
    }

    private FeatureResponse totpDisable(FeatureRequest r) {
        FeatureResponse denied = confirmPassword(r);
        if (denied != null) {
            return denied;
        }
        if (leavesNoMethodWhileRequired(r.user(), true, 0)) {
            return back("required", true);
        }
        svc().disableTotp(r.user(), r.user(), r.clientIp());
        return back("totp_off", false);
    }

    private FeatureResponse recoveryRegenerate(FeatureRequest r) {
        FeatureResponse denied = confirmPassword(r);
        if (denied != null) {
            return denied;
        }
        List<String> codes = svc().regenerateRecovery(r.user(), r.user(), r.clientIp());
        if (codes == null) {
            return back("no_method", true);
        }
        return FeatureResponse.page("Recovery codes", recoveryCodesBody("New recovery codes", codes));
    }

    private FeatureResponse passkeyRemove(FeatureRequest r) {
        FeatureResponse denied = confirmPassword(r);
        if (denied != null) {
            return denied;
        }
        if (leavesNoMethodWhileRequired(r.user(), false, 1)) {
            return back("required", true);
        }
        return back(svc().removePasskey(r.user(), r.form("id"), r.user(), r.clientIp()) ? "passkey_removed" : "unknown", false);
    }

    private FeatureResponse policySave(FeatureRequest r) {
        TwoFactorPolicy.Mode mode = switch (r.form("mode") == null ? "" : r.form("mode")) {
            case "all" -> TwoFactorPolicy.Mode.ALL;
            case "roles" -> TwoFactorPolicy.Mode.ROLES;
            default -> TwoFactorPolicy.Mode.OFF;
        };
        List<String> known = svc().directory().roles();
        List<String> roles = new ArrayList<>();
        for (String role : multi(r.body(), "role")) {
            if (known.stream().anyMatch(k -> k.equalsIgnoreCase(role))) {
                roles.add(role);
            }
        }
        if (mode == TwoFactorPolicy.Mode.ROLES && roles.isEmpty()) {
            return back("no_roles", true);
        }
        int days = 0;
        try {
            days = Math.max(0, Math.min(90, Integer.parseInt(r.form("grace") == null ? "0" : r.form("grace").trim())));
        } catch (NumberFormatException ignored) {
            // no grace period
        }
        long graceUntil = mode == TwoFactorPolicy.Mode.OFF || days == 0 ? 0L : System.currentTimeMillis() + days * 86_400_000L;
        svc().setPolicy(new TwoFactorPolicy(mode, new java.util.TreeSet<>(roles), graceUntil, "1".equals(r.form("exempt_bridge"))),
                r.user(), r.clientIp());
        host.notifyStaff("2FA policy changed", r.user() + " set the two-step verification policy to " + mode.name().toLowerCase() + ".",
                FeatureHost.Severity.INFO);
        return back("policy_saved", false);
    }

    private FeatureResponse reset(FeatureRequest r) {
        String user = r.form("user") == null ? "" : r.form("user").trim();
        // This form asks for no password. From a session opened through NeoDash it must not strip the main admin's own second step.
        if (user.equalsIgnoreCase(r.user()) && OwnerLinkService.originOf(SessionAccess.Holder.current(), r.user(), r.sessionId())
                == OwnerLinkService.Origin.NEODASH) {
            host.audit("2FA_RESET_BLOCKED", "user=" + user + " reason=neodash_session", r.user(), r.clientIp());
            return back("neodash_session", true);
        }
        if (user.isEmpty() || !svc().adminReset(user, r.user(), r.clientIp())) {
            return back("unknown", true);
        }
        return back("reset_done", false);
    }

    /** Null when the password is right; otherwise the answer to send. */
    private FeatureResponse confirmPassword(FeatureRequest r) {
        if (svc().confirmPassword(r.user(), r.form("password"), r.clientIp())) {
            return null;
        }
        return back(svc().passwordLocked(r.user()) ? "locked" : "password", true);
    }

    /** True when removing a factor would break a policy that applies to the user (the account must keep one). */
    private boolean leavesNoMethodWhileRequired(String user, boolean removeTotp, int removePasskeys) {
        TwoFactorService s = svc();
        TwoFactorService.Directory d = s.directory();
        TwoFactorPolicy policy = s.policy();
        if (!policy.appliesTo(d.roleOf(user)) || (d.bridgeUser(user) && policy.exemptBridgeUsers())) {
            return false;
        }
        int left = (s.hasTotp(user) && !removeTotp ? 1 : 0) + s.passkeyCount(user) - removePasskeys;
        return left <= 0;
    }

    private static FeatureResponse back(String code, boolean error) {
        return FeatureResponse.redirect(PAGE + "?m=" + code + (error ? "&e=1" : ""));
    }

    // ------------------------------------------------------------------ pages

    private static final Map<String, String> MESSAGES = Map.ofEntries(
            Map.entry("totp_off", "The authenticator app was removed."),
            Map.entry("password", "That password is not correct. Nothing was changed."),
            Map.entry("locked", "Too many wrong passwords. Try again in a few minutes."),
            Map.entry("required", "Two-step verification is required for your account, so your last method cannot be removed."),
            Map.entry("expired", "The setup took too long. Start again."),
            Map.entry("no_method", "Set up an authenticator app or a passkey first."),
            Map.entry("passkey_removed", "The passkey was removed."),
            Map.entry("unknown", "Nothing was changed: unknown entry."),
            Map.entry("policy_saved", "The policy was saved."),
            Map.entry("no_roles", "Pick at least one role, or choose another option."),
            Map.entry("neodash_session", "You signed in through NeoDash. Use the buttons on this page with your Dash password to remove your own second step."),
            Map.entry("reset_done", "The second factors of that user were removed."));

    private FeatureResponse page(FeatureRequest r, String message, boolean error) {
        String user = r.user();
        TwoFactorService s = svc();
        if (s == null || user == null || user.isBlank()) {
            return FeatureResponse.page("Security", SecUi.page("security", SecUi.note("info", "info", "This page is not available right now.")));
        }
        boolean main = host.isMainAdmin(user);
        TwoFactorService.Directory d = s.directory();
        TwoFactorPolicy.Standing standing = s.standing(user, d.roleOf(user), d.bridgeUser(user));
        TwoFactorPolicy policy = s.policy();
        boolean totp = s.hasTotp(user);
        List<TwoFactorService.PasskeyInfo> keys = s.passkeys(user);
        int left = s.recoveryRemaining(user);
        boolean protectedAccount = totp || !keys.isEmpty();
        StringBuilder html = new StringBuilder(24_000).append(SecUi.open("security"));
        if (message != null && MESSAGES.containsKey(message)) {
            html.append(SecUi.note(error ? "err" : "ok", error ? "error" : "check_circle", M3.esc(MESSAGES.get(message))));
        }
        if (main) {
            html.append(OwnerLinkModule.notice(r.query("link")));
        }
        if (!s.usable()) {
            html.append(SecUi.note("err", "error", "The two-step verification store cannot be read. Run /dash 2fa reset-all in the server console."));
        }
        if (standing == TwoFactorPolicy.Standing.ENFORCED) {
            html.append(SecUi.note("warn", "lock", "Your administrators require two-step verification. Set up an authenticator app or a passkey to continue using the panel."));
        } else if (standing == TwoFactorPolicy.Standing.GRACE) {
            html.append(SecUi.note("warn", "schedule", "Two-step verification will be required for your account after "
                    + M3.esc(STAMP.format(Instant.ofEpochMilli(policy.graceUntil()))) + ". Please set it up now."));
        } else if (standing == TwoFactorPolicy.Standing.SATISFIED) {
            html.append(SecUi.note("ok", "verified_user", "Two-step verification is required for your account and you have it set up."));
        }
        String stats = SecUi.stat(totp ? "On" : "Off", "Authenticator app", totp ? "ok" : "")
                + SecUi.stat(Integer.toString(keys.size()), keys.size() == 1 ? "Passkey" : "Passkeys", keys.isEmpty() ? "" : "ok")
                + SecUi.stat(protectedAccount ? Integer.toString(left) : "0", "Recovery codes left", protectedAccount && left > 2 ? "ok" : (protectedAccount ? "warn" : ""));
        if (protectedAccount) {
            boolean both = totp && !keys.isEmpty();
            SecUi.heroArt("shield");
            html.append(SecUi.hero("ok", "verified_user", 1, "Your sign-in", both ? "Two-step verification is on, twice" : "Two-step verification is on",
                    both ? "A password alone cannot open your account. You can also sign in with a passkey, and the recovery codes cover a lost phone."
                            : "A password alone cannot open your account. Add a second method so that one lost device never locks you out.",
                    null, stats));
        } else {
            SecUi.heroArt("shield-warn");
            html.append(SecUi.hero("warn", "gpp_maybe", 1, "Your sign-in", "Only a password protects your account",
                    "If someone learns the password, they are in. An authenticator app or a passkey takes a minute to set up and stops that.",
                    null, stats));
        }
        html.append("<div class=\"sx-cols\"><div class=\"sx-stack\">");
        html.append(totpSection(user, s));
        html.append(passkeySection(user, s));
        html.append(recoverySection(user, s));
        if (main) {
            html.append(OwnerLinkModule.card(host, user, r.sessionId()));
        }
        html.append("</div><aside class=\"sx-stack\">");
        if (main) {
            html.append(policySection(s)).append(resetSection(s));
        } else {
            html.append(SecUi.card("help", "Why two steps?", "info", null,
                    "<p class=\"sx-note\">The panel can restart the server, read files and change who may join. Two-step verification keeps all of that "
                            + "safe when a password leaks, is guessed or is typed into a fake page.</p>"
                            + "<p class=\"sx-note\">Passkeys are the strongest choice: they cannot be typed into a fake page at all.</p>"));
        }
        html.append("</aside></div>").append(SecUi.close());
        return FeatureResponse.page("Security", html.toString());
    }

    private static String passwordField() {
        return SecUi.passwordField("Your password", "password", null);
    }

    private String totpSection(String user, TwoFactorService s) {
        boolean on = s.hasTotp(user);
        StringBuilder b = new StringBuilder();
        b.append("<p class=\"sx-note\">Use an authenticator app (Google Authenticator, Aegis, 1Password, Microsoft Authenticator and others) to confirm your sign-in with a 6-digit code.</p>");
        if (on) {
            b.append(SecUi.note("ok", "check_circle", "The app is linked. The panel asks for its code after the password."));
            b.append(SecUi.danger("Remove the authenticator app", "Your recovery codes stop working too. You can set it up again later.",
                    "<form action=\"/security/totp/disable\" method=\"post\" class=\"sx-form\">" + passwordField()
                            + SecUi.button("danger", "no_encryption", "Remove the authenticator app", M3.confirm("no_encryption",
                                    "Remove the authenticator app?", "Your recovery codes stop working too. You can set it up again later.", "Remove", true))
                            + "</form>", false));
        } else {
            b.append("<form action=\"/security/totp/start\" method=\"post\" class=\"sx-form\">").append(passwordField())
                    .append(SecUi.button("filled", "qr_code_2", "Set up an authenticator app", null)).append("</form>");
        }
        return SecUi.card("pin", "Authenticator app", on ? "ok" : "info", SecUi.dotChip(on ? "On" : "Off", on ? "ok" : "neutral"), b.toString());
    }

    private String recoverySection(String user, TwoFactorService s) {
        int left = s.recoveryRemaining(user);
        boolean any = s.hasAnyMethod(user);
        StringBuilder b = new StringBuilder();
        b.append("<p class=\"sx-note\">Each recovery code works once, if you lose your phone or passkey. Keep them somewhere safe and offline.</p>");
        if (any) {
            b.append("<div class=\"sx-dots\" role=\"img\" aria-label=\"").append(left).append(" of 10\">");
            for (int i = 0; i < 10; i++) {
                b.append("<span").append(i < left ? " class=\"on\"" : "").append("></span>");
            }
            b.append("</div><p class=\"sx-small\">").append(left).append(" of 10 codes left").append(left <= 2 ? ". Create new ones soon." : "").append("</p>");
            b.append("<form action=\"/security/recovery/regenerate\" method=\"post\" class=\"sx-form\">").append(passwordField())
                    .append(SecUi.button("outline", "autorenew", "Create new recovery codes", M3.confirm("autorenew", "Create new recovery codes?",
                            "The old codes stop working immediately. The new ones are shown once.", "Create", false)))
                    .append("</form>");
        } else {
            b.append(SecUi.empty("password_2", "No recovery codes yet", "They are created when you turn on an authenticator app or a passkey.", null));
        }
        return SecUi.card("password_2", "Recovery codes", any && left <= 2 ? "warn" : "sec", any ? SecUi.chip(left + " left", left <= 2 ? "warn" : "info") : "", b.toString());
    }

    private String passkeySection(String user, TwoFactorService s) {
        List<TwoFactorService.PasskeyInfo> keys = s.passkeys(user);
        StringBuilder b = new StringBuilder();
        b.append("<p class=\"sx-note\">A passkey lets you sign in with your fingerprint, face, screen lock or a security key. It replaces the password and the code, and cannot be phished.</p>");
        if (keys.isEmpty()) {
            b.append(SecUi.empty("passkey", "No passkeys yet", "Add this device or a security key below.", null));
        } else {
            b.append("<div class=\"sx-keys\">");
        }
        for (TwoFactorService.PasskeyInfo k : keys) {
            String sub = "Added " + SecUi.time(k.created()) + " &middot; "
                    + (k.lastUsed() == 0 ? "never used" : "last used " + SecUi.time(k.lastUsed()))
                    + " &middot; " + (k.alg() == WebAuthn.ALG_ES256 ? "ES256" : "RS256");
            String remove = "<details class=\"sx-key-rm\"><summary class=\"sx-btn outline sm\"><span class=\"material-symbols-rounded\" aria-hidden=\"true\">delete</span>Remove</summary>"
                    + "<form action=\"/security/passkey/remove\" method=\"post\" class=\"sx-form\">" + M3.hidden("id", k.id()) + passwordField()
                    + SecUi.button("danger", "delete", "Remove", M3.confirm("delete", "Remove this passkey?", "You will no longer be able to sign in with it.", "Remove", true))
                    + "</form></details>";
            b.append("<article class=\"sx-key\" data-tone=\"ok\"><div class=\"ic\">").append(SecUi.badge("passkey", 3)).append("</div><div class=\"tx\"><b>")
                    .append(M3.esc(k.name())).append("</b><small>").append(sub).append("</small></div>").append(remove).append("</article>");
        }
        if (!keys.isEmpty()) {
            b.append("</div>");
        }
        b.append("<div id=\"pk-add\" class=\"sx-pk-add\" hidden><div class=\"sx-pk-fields\">")
                .append(SecUi.field("Name (for example Laptop)", "<input id=\"pk-name\" maxlength=\"40\" autocomplete=\"off\" placeholder=\"Passkey\">"))
                .append(SecUi.passwordField("Your password", "pk-password", "id=\"pk-pw\" data-sx-plain"))
                .append("</div>")
                .append(SecUi.button("filled", "add", "Add a passkey", "type=\"button\" id=\"pk-btn\""))
                .append("</div><div id=\"pk-msg\" class=\"sx-ban\" role=\"status\" hidden></div><div id=\"pk-codes\" class=\"sx-pk-codes\" hidden></div>")
                .append("<div id=\"pk-unsupported\" hidden>").append(SecUi.note("info", "info", "This browser or connection cannot create passkeys. Passkeys need HTTPS (or localhost).")).append("</div>")
                .append(PasskeyScript.SCRIPT);
        return SecUi.card("passkey", "Passkeys", keys.isEmpty() ? "info" : "ok", SecUi.chip(keys.size() + (keys.size() == 1 ? " passkey" : " passkeys"), keys.isEmpty() ? "neutral" : "ok"), b.toString());
    }

    private String policySection(TwoFactorService s) {
        TwoFactorPolicy p = s.policy();
        TwoFactorService.Directory d = s.directory();
        StringBuilder b = new StringBuilder();
        b.append("<form action=\"/security/policy\" method=\"post\" class=\"sx-form\">");
        b.append("<p class=\"sx-note\">Require two-step verification. Users without it are sent to this page after signing in; once the grace period is over they can do nothing else.</p>");
        b.append(radio("off", "Not required", "Everybody can sign in with the password alone.", p.mode() == TwoFactorPolicy.Mode.OFF))
                .append(radio("all", "Required for everybody", "Every account needs an authenticator app or a passkey.", p.mode() == TwoFactorPolicy.Mode.ALL))
                .append(radio("roles", "Required for these roles", "Only the roles ticked below.", p.mode() == TwoFactorPolicy.Mode.ROLES));
        b.append("<div class=\"sx-picks\">");
        for (String role : d.roles()) {
            b.append("<label class=\"sx-pick\"><input type=\"checkbox\" name=\"role\" value=\"").append(M3.esc(role)).append("\"")
                    .append(p.roles().contains(role.toUpperCase(java.util.Locale.ROOT)) ? " checked" : "").append("><span>").append(M3.esc(role)).append("</span></label>");
        }
        b.append("</div>");
        b.append(SecUi.field("Grace period in days (0 = enforce at once)", "<input name=\"grace\" type=\"number\" min=\"0\" max=\"90\" value=\"7\">"));
        b.append("<label class=\"sx-tick\"><input type=\"checkbox\" name=\"exempt_bridge\" value=\"1\"").append(p.exemptBridgeUsers() ? " checked" : "")
                .append("><span>Users who sign in through NeoDash (single sign-on) are exempt, because NeoDash authenticates them</span></label>");
        b.append(SecUi.button("filled", "save", "Save the policy", null)).append("</form>");
        b.append("<p class=\"sx-small\">").append(s.usersWithMethod().size()).append(" account(s) have a second factor set up.")
                .append(p.mode() != TwoFactorPolicy.Mode.OFF && p.graceUntil() > 0
                        ? " Grace period ends " + M3.esc(STAMP.format(Instant.ofEpochMilli(p.graceUntil()))) + "." : "").append("</p>");
        boolean off = p.mode() == TwoFactorPolicy.Mode.OFF;
        return SecUi.card("policy", "Two-step verification policy", off ? "info" : "warn", SecUi.chip(off ? "Optional" : "Required", off ? "neutral" : "warn"), b.toString());
    }

    private static String radio(String value, String label, String hint, boolean checked) {
        return "<label class=\"sx-opt\"><input type=\"radio\" name=\"mode\" value=\"" + value + "\"" + (checked ? " checked" : "") + "><span><b>" + M3.esc(label)
                + "</b><small>" + M3.esc(hint) + "</small></span></label>";
    }

    private String resetSection(TwoFactorService s) {
        StringBuilder options = new StringBuilder();
        for (String name : s.usersWithMethod()) {
            options.append("<option value=\"").append(M3.esc(name)).append("\">").append(M3.esc(name)).append("</option>");
        }
        if (options.length() == 0) {
            return SecUi.card("lock_reset", "Reset a user's second factor", "info", null, "<p class=\"sx-note\">Nobody has a second factor set up yet.</p>");
        }
        String form = "<form action=\"/security/reset\" method=\"post\" class=\"sx-form\">"
                + SecUi.field("User", "<select name=\"user\">" + options + "</select>")
                + SecUi.button("danger", "lock_reset", "Reset", M3.confirm("lock_reset", "Reset this user's second factor?",
                        "Their authenticator app, recovery codes and passkeys are removed.", "Reset", true)) + "</form>";
        return SecUi.danger("Reset a user's second factor", "If somebody lost their phone and their recovery codes, remove their authenticator app and passkeys. They sign in with the password and set it up again.", form, false);
    }

    private FeatureResponse enrolmentPage(TwoFactorService.TotpEnrolment e, boolean wrongCode) {
        QrCode qr = QrCode.encode(e.uri());
        String secret = e.secretBase32().replaceAll("(.{4})", "$1 ").trim();
        StringBuilder b = new StringBuilder(6_000).append(SecUi.open("security"));
        if (wrongCode) {
            b.append(SecUi.note("err", "error", "That code was not accepted. Wait for the next code and try again."));
        }
        b.append(SecUi.hero("info", "qr_code_2", 2, "Authenticator app", "Link your authenticator app",
                "Two short steps: scan the code, then type the 6 digits the app shows.", SecUi.link("text", "arrow_back", "Cancel", PAGE, null), null));
        String scan = "<div class=\"sx-qr\"><div class=\"code\">" + qr.toSvg(220) + "</div><p class=\"sx-small\">Cannot scan? Enter this key by hand (time-based, 6 digits):</p>"
                + "<div class=\"sx-key-line\"><code id=\"tk\">" + M3.esc(secret) + "</code>"
                + SecUi.smallButton("tonal", "content_copy", "Copy", "type=\"button\" data-sx-copy=\"#tk\"") + "</div></div>";
        String code = "<form action=\"/security/totp/confirm\" method=\"post\" class=\"sx-form\">"
                + SecUi.field("Code from the app", "<input name=\"code\" class=\"sx-otp\" required inputmode=\"numeric\" autocomplete=\"one-time-code\" pattern=\"[0-9 ]{6,7}\" maxlength=\"7\" autofocus placeholder=\"123 456\">")
                + SecUi.button("filled", "check", "Confirm and turn on", null) + "</form>";
        b.append("<div class=\"sx-steps\">")
                .append(SecUi.card("looks_one", "Scan the code", "info", null, "<p class=\"sx-note\">Open your authenticator app and add an account by scanning this code.</p>" + scan))
                .append(SecUi.card("looks_two", "Enter the code", "ok", null, "<p class=\"sx-note\">Enter the 6-digit code the app shows to finish.</p>" + code))
                .append("</div>").append(SecUi.close());
        return FeatureResponse.page("Set up an authenticator app", b.toString());
    }

    private static String recoveryCodesBody(String heading, List<String> codes) {
        StringBuilder b = new StringBuilder(4_000).append(SecUi.open("security"));
        b.append(SecUi.hero("warn", "key", 4, "Recovery codes", heading,
                "Save these recovery codes now. They are shown only once. Each one works a single time if you lose your authenticator or passkey.", null, null));
        b.append("<div class=\"sx-codes-card\">");
        StringBuilder grid = new StringBuilder("<ol class=\"sx-codes\">");
        for (String c : codes) {
            grid.append("<li><code>").append(M3.esc(c)).append("</code></li>");
        }
        grid.append("</ol>");
        b.append(SecUi.card("password_2", "Your codes", "warn", SecUi.chip(codes.size() + " codes", "warn"),
                grid + "<pre id=\"rc\" class=\"sr\">" + M3.esc(String.join("\n", codes)) + "</pre><div class=\"sx-actions\">"
                        + SecUi.button("tonal", "content_copy", "Copy", "type=\"button\" data-sx-copy=\"#rc\"")
                        + SecUi.button("tonal", "download", "Download .txt", "type=\"button\" data-sx-download=\"#rc\" data-sx-file=\"dash-recovery-codes.txt\"")
                        + SecUi.link("filled", "check", "I have saved them", PAGE, null) + "</div>"));
        b.append("</div>").append(SecUi.close());
        return b.toString();
    }

    // ------------------------------------------------------------------ helpers

    static List<String> multi(String body, String name) {
        List<String> out = new ArrayList<>();
        if (body == null || body.isBlank()) {
            return out;
        }
        for (String pair : body.split("&")) {
            int eq = pair.indexOf('=');
            if (eq <= 0) {
                continue;
            }
            try {
                String key = java.net.URLDecoder.decode(pair.substring(0, eq), StandardCharsets.UTF_8);
                if (key.equals(name)) {
                    out.add(java.net.URLDecoder.decode(pair.substring(eq + 1), StandardCharsets.UTF_8));
                }
            } catch (IllegalArgumentException ignored) {
                // malformed pair
            }
            if (out.size() > 64) {
                break;
            }
        }
        return out;
    }

    private static final List<String> TEXTS = List.of(
            "Security", "Authenticator app", "Recovery codes", "Passkeys", "Two-step verification policy",
            "Set up an authenticator app", "Remove the authenticator app", "Create new recovery codes", "Add a passkey",
            "Your password", "Confirm and turn on", "Code from the app", "I have saved them", "Save the policy",
            "Not required", "Required for everybody", "Required for these roles",
            "Grace period in days (0 = enforce at once)", "Reset a user's second factor", "Cannot scan? Enter this key by hand (time-based, 6 digits):");
}
