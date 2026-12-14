package dash.mfa;

import dash.feature.FeatureHost;
import dash.feature.FeatureModule;
import dash.feature.FeatureRequest;
import dash.feature.FeatureResponse;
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
                Route.get(PAGE, PERMISSION, r -> page(r.user(), r.query("m"), r.query("e") != null)),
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
            Map.entry("reset_done", "The second factors of that user were removed."));

    private FeatureResponse page(String user, String message, boolean error) {
        TwoFactorService s = svc();
        if (s == null || user == null || user.isBlank()) {
            return FeatureResponse.page("Security", M3.banner("info", "This page is not available right now.", "info"));
        }
        boolean main = host.isMainAdmin(user);
        TwoFactorService.Directory d = s.directory();
        TwoFactorPolicy.Standing standing = s.standing(user, d.roleOf(user), d.bridgeUser(user));
        TwoFactorPolicy policy = s.policy();
        StringBuilder html = new StringBuilder("<div style=\"display:flex;flex-direction:column;gap:16px;max-width:860px\">");
        if (message != null && MESSAGES.containsKey(message)) {
            html.append(M3.banner(error ? "error" : "check_circle", M3.esc(MESSAGES.get(message)), error ? "err" : "ok"));
        }
        if (!s.usable()) {
            html.append(M3.banner("error", "The two-step verification store cannot be read. Run /dash 2fa reset-all in the server console.", "err"));
        }
        if (standing == TwoFactorPolicy.Standing.ENFORCED) {
            html.append(M3.banner("lock", "Your administrators require two-step verification. Set up an authenticator app or a passkey to continue using the panel.", "warn"));
        } else if (standing == TwoFactorPolicy.Standing.GRACE) {
            html.append(M3.banner("schedule", "Two-step verification will be required for your account after "
                    + M3.esc(STAMP.format(Instant.ofEpochMilli(policy.graceUntil()))) + ". Please set it up now.", "warn"));
        } else if (standing == TwoFactorPolicy.Standing.SATISFIED) {
            html.append(M3.banner("verified_user", "Two-step verification is required for your account and you have it set up.", "ok"));
        }
        html.append(totpSection(user, s));
        html.append(recoverySection(user, s));
        html.append(passkeySection(user, s));
        if (main) {
            html.append(policySection(s)).append(resetSection(s));
        }
        return FeatureResponse.page("Security", html.append("</div>").toString());
    }

    private static String passwordField() {
        return M3.field("Your password", "<input type=\"password\" name=\"password\" required autocomplete=\"current-password\" maxlength=\"256\">", "var(--scl)");
    }

    private String totpSection(String user, TwoFactorService s) {
        boolean on = s.hasTotp(user);
        StringBuilder b = new StringBuilder();
        b.append("<div style=\"color:var(--onv);font-size:14px\">Use an authenticator app (Google Authenticator, Aegis, 1Password, Microsoft Authenticator and others) to confirm your sign-in with a 6-digit code.</div>");
        if (on) {
            b.append("<form action=\"/security/totp/disable\" method=\"post\" style=\"display:flex;flex-direction:column;gap:12px\">")
                    .append(passwordField())
                    .append(M3.button("danger", "no_encryption", "Remove the authenticator app", M3.confirm("no_encryption",
                            "Remove the authenticator app?", "Your recovery codes stop working too. You can set it up again later.", "Remove", true)))
                    .append("</form>");
        } else {
            b.append("<form action=\"/security/totp/start\" method=\"post\" style=\"display:flex;flex-direction:column;gap:12px\">")
                    .append(passwordField()).append(M3.button("filled", "qr_code_2", "Set up an authenticator app", null)).append("</form>");
        }
        return M3.section("pin", "Authenticator app", M3.chip(on ? "On" : "Off", on ? "ok" : "neutral"), b.toString());
    }

    private String recoverySection(String user, TwoFactorService s) {
        int left = s.recoveryRemaining(user);
        boolean any = s.hasAnyMethod(user);
        StringBuilder b = new StringBuilder();
        b.append("<div style=\"color:var(--onv);font-size:14px\">Each recovery code works once, if you lose your phone or passkey. Keep them somewhere safe and offline.</div>");
        if (any) {
            b.append("<form action=\"/security/recovery/regenerate\" method=\"post\" style=\"display:flex;flex-direction:column;gap:12px\">")
                    .append(passwordField())
                    .append(M3.button("outline", "autorenew", "Create new recovery codes", M3.confirm("autorenew", "Create new recovery codes?",
                            "The old codes stop working immediately. The new ones are shown once.", "Create", false)))
                    .append("</form>");
        } else {
            b.append(M3.empty("password_2", "No recovery codes yet", "They are created when you turn on an authenticator app or a passkey."));
        }
        return M3.section("password_2", "Recovery codes", any ? M3.chip(left + " left", left <= 2 ? "warn" : "info") : "", b.toString());
    }

    private String passkeySection(String user, TwoFactorService s) {
        List<TwoFactorService.PasskeyInfo> keys = s.passkeys(user);
        StringBuilder b = new StringBuilder();
        b.append("<div style=\"color:var(--onv);font-size:14px\">A passkey lets you sign in with your fingerprint, face, screen lock or a security key. It replaces the password and the code, and cannot be phished.</div>");
        if (keys.isEmpty()) {
            b.append(M3.empty("passkey", "No passkeys yet", "Add this device or a security key below."));
        }
        for (TwoFactorService.PasskeyInfo k : keys) {
            String sub = "Added " + STAMP.format(Instant.ofEpochMilli(k.created())) + " &middot; "
                    + (k.lastUsed() == 0 ? "never used" : "last used " + STAMP.format(Instant.ofEpochMilli(k.lastUsed())))
                    + " &middot; " + (k.alg() == WebAuthn.ALG_ES256 ? "ES256" : "RS256");
            String remove = "<form action=\"/security/passkey/remove\" method=\"post\" style=\"display:flex;gap:8px;align-items:center;flex-wrap:wrap\">"
                    + M3.hidden("id", k.id())
                    + "<input type=\"password\" name=\"password\" required placeholder=\"Password\" aria-label=\"Your password\" autocomplete=\"current-password\" maxlength=\"256\" "
                    + "style=\"height:40px;border-radius:12px;border:1px solid var(--ol);background:transparent;padding:0 12px;color:var(--on);width:150px\">"
                    + M3.button("danger", "delete", "Remove", M3.confirm("delete", "Remove this passkey?", "You will no longer be able to sign in with it.", "Remove", true))
                    + "</form>";
            b.append(M3.row("passkey", M3.esc(k.name()), sub, remove, null));
        }
        b.append("<div id=\"pk-add\" hidden style=\"display:flex;gap:12px;align-items:flex-end;flex-wrap:wrap\">")
                .append("<div style=\"flex:1 1 200px\">").append(M3.field("Name (for example Laptop)", "<input id=\"pk-name\" maxlength=\"40\" autocomplete=\"off\" placeholder=\"Passkey\">", "var(--scl)")).append("</div>")
                .append("<div style=\"flex:1 1 200px\">").append(M3.field("Your password", "<input id=\"pk-pw\" type=\"password\" maxlength=\"256\" autocomplete=\"current-password\">", "var(--scl)")).append("</div>")
                .append(M3.button("filled", "add", "Add a passkey", "type=\"button\" id=\"pk-btn\""))
                .append("</div><div id=\"pk-msg\" role=\"status\" hidden></div><div id=\"pk-codes\" hidden></div>")
                .append("<div id=\"pk-unsupported\" hidden>").append(M3.banner("info", "This browser or connection cannot create passkeys. Passkeys need HTTPS (or localhost).", "info")).append("</div>")
                .append(PasskeyScript.SCRIPT)
                .append("<script>(function(){var add=document.getElementById('pk-add'),btn=document.getElementById('pk-btn'),msg=document.getElementById('pk-msg'),")
                .append("codes=document.getElementById('pk-codes'),un=document.getElementById('pk-unsupported');")
                .append("if(!window.DashPasskey||!DashPasskey.supported||!navigator.credentials.create){un.hidden=false;return;}add.hidden=false;")
                .append("function say(t,err){msg.hidden=false;msg.textContent=t;msg.style.cssText='padding:12px 16px;border-radius:16px;font-weight:500;background:'+(err?'var(--ec)':'var(--okc)')+';color:'+(err?'var(--oec)':'var(--onokc)');}")
                .append("btn.addEventListener('click',function(){btn.disabled=true;DashPasskey.register(document.getElementById('pk-name').value,document.getElementById('pk-pw').value).then(function(r){btn.disabled=false;")
                .append("if(!r||!r.ok){say(r&&r.reason==='cancelled'?'Cancelled.':(r&&r.reason==='limit'?'You reached the limit of passkeys.':(r&&r.reason==='password'?'That password is not correct.':'The passkey could not be added.')),true);return;}")
                .append("say('Passkey added: '+r.name,false);if(r.recoveryCodes&&r.recoveryCodes.length){codes.hidden=false;codes.textContent='';")
                .append("var h=document.createElement('div');h.style.fontWeight='600';h.textContent='Your recovery codes (shown once, save them now)';codes.appendChild(h);")
                .append("var pre=document.createElement('pre');pre.style.cssText='margin:8px 0;padding:14px 16px;border-radius:16px;background:var(--bg);user-select:all;font-family:monospace';")
                .append("pre.textContent=r.recoveryCodes.join(String.fromCharCode(10));codes.appendChild(pre);var a=document.createElement('a');a.href='/security';a.textContent='Done';a.style.fontWeight='600';codes.appendChild(a);}")
                .append("else{setTimeout(function(){location.href=(window.dashUrl?window.dashUrl('/security'):'/security');},900);}});});})();</script>");
        return M3.section("passkey", "Passkeys", M3.chip(keys.size() + (keys.size() == 1 ? " passkey" : " passkeys"), keys.isEmpty() ? "neutral" : "ok"), b.toString());
    }

    private String policySection(TwoFactorService s) {
        TwoFactorPolicy p = s.policy();
        TwoFactorService.Directory d = s.directory();
        StringBuilder b = new StringBuilder();
        b.append("<form action=\"/security/policy\" method=\"post\" style=\"display:flex;flex-direction:column;gap:12px\">");
        b.append("<div style=\"color:var(--onv);font-size:14px\">Require two-step verification. Users without it are sent to this page after signing in; once the grace period is over they can do nothing else.</div>");
        b.append(radio("off", "Not required", p.mode() == TwoFactorPolicy.Mode.OFF))
                .append(radio("all", "Required for everybody", p.mode() == TwoFactorPolicy.Mode.ALL))
                .append(radio("roles", "Required for these roles", p.mode() == TwoFactorPolicy.Mode.ROLES));
        b.append("<div style=\"display:flex;gap:16px;flex-wrap:wrap;padding-left:30px\">");
        for (String role : d.roles()) {
            b.append("<label style=\"display:flex;gap:6px;align-items:center\"><input type=\"checkbox\" name=\"role\" value=\"").append(M3.esc(role)).append("\"")
                    .append(p.roles().contains(role.toUpperCase(java.util.Locale.ROOT)) ? " checked" : "").append("> ").append(M3.esc(role)).append("</label>");
        }
        b.append("</div>");
        b.append(M3.field("Grace period in days (0 = enforce at once)", "<input name=\"grace\" type=\"number\" min=\"0\" max=\"90\" value=\"7\">", "var(--scl)"));
        b.append("<label style=\"display:flex;gap:8px;align-items:center\"><input type=\"checkbox\" name=\"exempt_bridge\" value=\"1\"")
                .append(p.exemptBridgeUsers() ? " checked" : "").append("> Users who sign in through NeoDash (single sign-on) are exempt, because NeoDash authenticates them</label>");
        b.append(M3.button("filled", "save", "Save the policy", null)).append("</form>");
        b.append("<div style=\"font-size:13px;color:var(--onv)\">").append(s.usersWithMethod().size()).append(" account(s) have a second factor set up.")
                .append(p.mode() != TwoFactorPolicy.Mode.OFF && p.graceUntil() > 0
                        ? " Grace period ends " + M3.esc(STAMP.format(Instant.ofEpochMilli(p.graceUntil()))) + "." : "").append("</div>");
        return M3.section("policy", "Two-step verification policy", M3.chip(p.mode() == TwoFactorPolicy.Mode.OFF ? "Optional" : "Required", p.mode() == TwoFactorPolicy.Mode.OFF ? "neutral" : "warn"), b.toString());
    }

    private static String radio(String value, String label, boolean checked) {
        return "<label style=\"display:flex;gap:10px;align-items:center\"><input type=\"radio\" name=\"mode\" value=\"" + value + "\"" + (checked ? " checked" : "") + "> " + M3.esc(label) + "</label>";
    }

    private String resetSection(TwoFactorService s) {
        StringBuilder options = new StringBuilder();
        for (String name : s.usersWithMethod()) {
            options.append("<option value=\"").append(M3.esc(name)).append("\">").append(M3.esc(name)).append("</option>");
        }
        if (options.length() == 0) {
            return M3.section("lock_reset", "Reset a user's second factor", "", "<div style=\"color:var(--onv)\">Nobody has a second factor set up yet.</div>");
        }
        String form = "<div style=\"color:var(--onv);font-size:14px\">If somebody lost their phone and their recovery codes, remove their authenticator app and passkeys. They sign in with the password and set it up again.</div>"
                + "<form action=\"/security/reset\" method=\"post\" style=\"display:flex;gap:12px;align-items:flex-end;flex-wrap:wrap\"><div style=\"flex:1 1 220px\">"
                + M3.field("User", "<select name=\"user\">" + options + "</select>", "var(--scl)") + "</div>"
                + M3.button("danger", "lock_reset", "Reset", M3.confirm("lock_reset", "Reset this user's second factor?",
                        "Their authenticator app, recovery codes and passkeys are removed.", "Reset", true)) + "</form>";
        return M3.section("lock_reset", "Reset a user's second factor", "", form);
    }

    private FeatureResponse enrolmentPage(TwoFactorService.TotpEnrolment e, boolean wrongCode) {
        QrCode qr = QrCode.encode(e.uri());
        String secret = e.secretBase32().replaceAll("(.{4})", "$1 ").trim();
        StringBuilder b = new StringBuilder("<div style=\"display:flex;flex-direction:column;gap:16px;max-width:620px\">");
        if (wrongCode) {
            b.append(M3.banner("error", "That code was not accepted. Wait for the next code and try again.", "err"));
        }
        b.append("<ol style=\"margin:0;padding-left:20px;display:flex;flex-direction:column;gap:8px;color:var(--onv)\">")
                .append("<li>Open your authenticator app and add an account by scanning this code.</li>")
                .append("<li>Enter the 6-digit code the app shows to finish.</li></ol>")
                .append("<div style=\"background:#fff;border-radius:20px;padding:8px;align-self:flex-start;line-height:0\">").append(qr.toSvg(240)).append("</div>")
                .append("<div style=\"font-size:13px;color:var(--onv)\">Cannot scan? Enter this key by hand (time-based, 6 digits):</div>")
                .append("<code style=\"padding:12px 16px;border-radius:16px;background:var(--scl);user-select:all;font-size:15px;overflow-wrap:anywhere\">")
                .append(M3.esc(secret)).append("</code>")
                .append("<form action=\"/security/totp/confirm\" method=\"post\" style=\"display:flex;gap:12px;align-items:flex-end;flex-wrap:wrap\"><div style=\"flex:1 1 200px\">")
                .append(M3.field("Code from the app", "<input name=\"code\" required inputmode=\"numeric\" autocomplete=\"one-time-code\" pattern=\"[0-9 ]{6,7}\" maxlength=\"7\" autofocus>", "var(--bg)"))
                .append("</div>").append(M3.button("filled", "check", "Confirm and turn on", null)).append("</form>")
                .append("<div>").append(M3.linkButton("text", "arrow_back", "Cancel", PAGE, null)).append("</div></div>");
        return FeatureResponse.page("Set up an authenticator app", b.toString());
    }

    private static String recoveryCodesBody(String heading, List<String> codes) {
        StringBuilder b = new StringBuilder("<div style=\"display:flex;flex-direction:column;gap:16px;max-width:620px\">");
        b.append(M3.banner("key", "Save these recovery codes now. They are shown only once. Each one works a single time if you lose your authenticator or passkey.", "warn"))
                .append("<section style=\"background:var(--scl);border-radius:28px;padding:20px;display:flex;flex-direction:column;gap:12px\"><h2 style=\"margin:0;font-size:16px\">")
                .append(M3.esc(heading)).append("</h2><pre id=\"rc\" style=\"margin:0;padding:14px 16px;border-radius:16px;background:var(--bg);user-select:all;font-family:'JetBrains Mono',monospace;font-size:15px;line-height:26px\"><code>")
                .append(M3.esc(String.join("\n", codes))).append("</code></pre>")
                .append("<div style=\"display:flex;gap:8px;flex-wrap:wrap\">")
                .append(M3.button("tonal", "content_copy", "Copy", "type=\"button\" onclick=\"navigator.clipboard&&navigator.clipboard.writeText(document.getElementById('rc').innerText)\""))
                .append(M3.linkButton("filled", "check", "I have saved them", PAGE, null)).append("</div></section></div>");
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
