package dash.api;

import dash.feature.FeatureHost;
import dash.feature.FeatureModule;
import dash.feature.FeatureRequest;
import dash.feature.FeatureResponse;
import dash.web.HtmlTemplate;
import dash.web.M3;

import java.time.Instant;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Optional;

/**
 * The "API access" section of the panel settings: list, create, rotate and revoke API tokens. The endpoints
 * themselves are served by {@link ReadApiHandler} / {@link TokenApiV1} (they need bearer authentication, not the
 * panel session, and live at {@code /api/v1}); this module is the people-facing side and uses only the host
 * services, so it is identical on Paper, Forge and Fabric.
 *
 * <ul>
 *   <li>Everybody with {@value ApiTokenPolicy#PERMISSION_READ} sees and manages <b>their own</b> tokens; the main
 *       admin sees all tokens and can revoke any of them.</li>
 *   <li>Creating a token follows {@link ApiTokenPolicy}: write and admin scopes only for the main admin or with
 *       {@value ApiTokenPolicy#PERMISSION_WRITE}, and never more than the creator holds.</li>
 *   <li>The secret is shown once, on the page that answers the creation form, and is never stored or logged.</li>
 * </ul>
 */
public final class ApiAccessModule implements FeatureModule {

    public static final String ID = "api-access";
    public static final String ACTION_REVOKE = "api_token_revoke";
    public static final String ACTION_SWITCH = "api_access_switch";
    static final String SETTINGS_PAGE = "/api-access";
    private static final DateTimeFormatter STAMP = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm 'UTC'")
            .withZone(ZoneOffset.UTC);

    private volatile FeatureHost host;
    private volatile ApiKeyStore store;

    @Override
    public String id() {
        return ID;
    }

    @Override
    public String displayName() {
        return "API access";
    }

    @Override
    public void onEnable(FeatureHost host) {
        this.host = host;
        this.store = ApiKeyStore.forFile(host.dataDir().resolve("api-keys.txt"));
    }

    @Override
    public void onDisable() {
        ApiKeyStore current = store;
        if (current != null) {
            current.flush();
        }
    }

    // ------------------------------------------------------------------ declarations

    @Override
    public List<Route> routes() {
        return List.of(
                Route.get("/api-access", ApiTokenPolicy.PERMISSION_READ,
                        r -> FeatureResponse.page("API access", section(r.user()))),
                Route.post("/api-access/create", ApiTokenPolicy.PERMISSION_READ, this::create),
                Route.post("/api-access/rotate", ApiTokenPolicy.PERMISSION_READ, this::rotate));
    }

    @Override
    public List<Action> actions() {
        return List.of(
                Action.of(ACTION_REVOKE, ApiTokenPolicy.PERMISSION_READ, this::revoke),
                Action.of(ACTION_SWITCH, ApiTokenPolicy.PERMISSION_READ, this::switchApi).adminOnly());
    }

    @Override
    public List<NavItem> navItems() {
        return List.of(NavItem.of("API access", "/api-access", "key", ApiTokenPolicy.PERMISSION_READ).inGroup("Admin"));
    }

    @Override
    public List<SettingsSection> settingsSections() {
        return List.of(new SettingsSection("tokens", "API access", "key", ApiTokenPolicy.PERMISSION_READ,
                () -> section(HtmlTemplate.currentUiUser())));
    }

    @Override
    public List<BackgroundJob> backgroundJobs() {
        return List.of(new BackgroundJob("token-sweep", 60_000L, 3_600_000L, h -> sweep()));
    }

    @Override
    public List<String> translations() {
        return TEXTS;
    }

    // ------------------------------------------------------------------ rights

    private ApiTokenPolicy.Rights rights() {
        FeatureHost h = host;
        return new ApiTokenPolicy.Rights() {
            @Override
            public boolean isMainAdmin(String user) {
                return h.isMainAdmin(user);
            }

            @Override
            public boolean has(String user, String permission) {
                return h.hasPermission(user, permission);
            }
        };
    }

    // ------------------------------------------------------------------ handlers

    private FeatureResponse create(FeatureRequest request) {
        String user = request.user();
        List<String> scopes = new ArrayList<>();
        for (String raw : multi(request.body(), "scope")) {
            scopes.add(raw);
        }
        ApiTokenPolicy.Decision decision = ApiTokenPolicy.validate(user, request.form("name"), scopes,
                request.form("expiry"), request.form("sources"), request.form("rate"), rights(), store);
        if (!decision.ok()) {
            host.audit("API_TOKEN_REFUSED", "reason=" + clip(decision.problem()), user, request.clientIp());
            return failurePage(decision.problem());
        }
        ApiKeyStore.IssuedKey issued;
        try {
            issued = store.issueToken(decision.request());
        } catch (IllegalStateException | IllegalArgumentException refused) {
            return failurePage(refused.getMessage());
        } catch (java.io.IOException ex) {
            host.warn("API token could not be stored", ex);
            return failurePage("The token could not be saved. See the server log.");
        }
        ApiKey key = issued.key();
        host.audit("API_TOKEN_CREATED", "API token " + ApiKeyStore.auditLabel(key) + " scopes=" + ApiScope.join(key.scopes())
                + " expires=" + expiry(key) + " sources=" + key.allowedSources().size()
                + " rate=" + key.rateLimitPerMinute(), user, request.clientIp());
        return FeatureResponse.page("API token created", shownOnce("Token created", key, issued.token()));
    }

    private FeatureResponse rotate(FeatureRequest request) {
        String user = request.user();
        Optional<ApiKey> existing = store.find(request.form("id") == null ? "" : request.form("id"));
        if (existing.isEmpty() || !existing.get().isToken() || !existing.get().owner().equalsIgnoreCase(user)) {
            return failurePage("You can only rotate your own tokens.");
        }
        ApiKey key = existing.get();
        if (key.revoked()) {
            return failurePage("This token is revoked. Create a new one instead.");
        }
        for (ApiScope scope : key.scopes()) {
            if (!ApiTokenPolicy.mayPick(user, scope, rights())) {
                return failurePage("You no longer have the rights for the scope " + scope.id()
                        + ". Revoke this token and create a new one.");
            }
        }
        try {
            Optional<ApiKeyStore.IssuedKey> rotated = store.rotate(key.id());
            if (rotated.isEmpty()) {
                return failurePage("This token cannot be rotated.");
            }
            host.audit("API_TOKEN_ROTATED", "API token " + ApiKeyStore.auditLabel(rotated.get().key()), user, request.clientIp());
            return FeatureResponse.page("API token rotated", shownOnce("Token rotated", rotated.get().key(), rotated.get().token()));
        } catch (java.io.IOException ex) {
            host.warn("API token could not be rotated", ex);
            return failurePage("The token could not be saved. See the server log.");
        }
    }

    private ActionResult revoke(FeatureRequest request) {
        String id = request.form("id") == null ? "" : request.form("id");
        Optional<ApiKey> key = store.find(id);
        if (key.isEmpty() || !key.get().isToken()) {
            return ActionResult.failed("Unknown token.");
        }
        if (!key.get().owner().equalsIgnoreCase(request.user()) && !request.isMainAdmin()) {
            return ActionResult.failed("You can only revoke your own tokens.");
        }
        try {
            if (!store.revoke(id)) {
                return ActionResult.failed("This token is already revoked.");
            }
        } catch (java.io.IOException ex) {
            host.warn("API token could not be revoked", ex);
            return ActionResult.failed("The token could not be saved. See the server log.");
        }
        host.audit("API_TOKEN_REVOKED", "API token " + ApiKeyStore.auditLabel(key.get()) + " owner=" + key.get().owner(),
                request.user(), request.clientIp());
        return ActionResult.ok("Token revoked.");
    }

    private ActionResult switchApi(FeatureRequest request) {
        boolean enable = "1".equals(request.form("enable"));
        host.configSet("api.enabled", enable);
        host.audit("API_SWITCH", "api.enabled=" + enable, request.user(), request.clientIp());
        return ActionResult.ok(enable ? "The API is on." : "The API is off.");
    }

    /** Revokes the tokens of owners that no longer exist; runs hourly (tokens of a deleted owner never work anyway). */
    private void sweep() {
        ApiKeyStore current = store;
        FeatureHost h = host;
        if (current == null || h == null) {
            return;
        }
        for (String owner : current.activeOwners()) {
            if (!h.userExists(owner)) {
                try {
                    int revoked = current.revokeOwnedBy(owner);
                    if (revoked > 0) {
                        h.audit("API_TOKEN_REVOKED", "reason=owner_deleted owner=" + owner + " tokens=" + revoked, "");
                    }
                } catch (java.io.IOException ex) {
                    h.warn("Tokens of a deleted user could not be revoked", ex);
                }
            }
        }
        current.flush();
    }

    // ------------------------------------------------------------------ pages

    private static FeatureResponse failurePage(String message) {
        String body = "<div style=\"display:flex;flex-direction:column;gap:16px;max-width:720px\">"
                + M3.banner("error", M3.esc(message), "err")
                + "<div>" + M3.linkButton("tonal", "arrow_back", "Back to the settings", SETTINGS_PAGE, null) + "</div></div>";
        return FeatureResponse.page("API token", body).withStatus(400);
    }

    private static String shownOnce(String heading, ApiKey key, String token) {
        StringBuilder sb = new StringBuilder("<div style=\"display:flex;flex-direction:column;gap:16px;max-width:760px\">");
        sb.append(M3.banner("key", "Copy the token now. It is shown only once and cannot be recovered; if you lose it, rotate or revoke the token.", "warn"));
        sb.append("<section style=\"background:var(--scl);border-radius:28px;padding:20px;display:flex;flex-direction:column;gap:12px\">")
                .append("<h2 style=\"margin:0;font-size:16px\">").append(M3.esc(heading)).append(": ").append(M3.esc(key.label())).append("</h2>")
                .append("<pre style=\"margin:0;padding:14px 16px;border-radius:16px;background:var(--bg);overflow-x:auto;user-select:all;font-family:'JetBrains Mono',monospace;font-size:13px\"><code>")
                .append(M3.esc(token)).append("</code></pre>")
                .append("<div style=\"font-size:13px;color:var(--onv);overflow-wrap:anywhere\">Scopes: ")
                .append(M3.esc(ApiScope.join(key.scopes()).replace(",", ", "))).append("<br>Expires: ").append(M3.esc(expiry(key)))
                .append(key.allowedSources().isEmpty() ? "" : "<br>Only from: " + M3.esc(String.join(", ", key.allowedSources())))
                .append("</div>")
                .append("<div style=\"font-size:13px;color:var(--onv);overflow-wrap:anywhere\">Use it as <code>Authorization: Bearer &lt;token&gt;</code>, for example <code>curl -H \"Authorization: Bearer &lt;token&gt;\" https://&lt;your-panel&gt;/api/v1/status</code></div></section>")
                .append("<div>").append(M3.linkButton("filled", "check", "I have copied it", SETTINGS_PAGE, null)).append("</div></div>");
        return sb.toString();
    }

    private String section(String user) {
        FeatureHost h = host;
        ApiKeyStore s = store;
        if (h == null || s == null || user == null || user.isBlank()) {
            return M3.banner("info", "This section is not available right now.", "info");
        }
        ApiTokenPolicy.Rights rights = rights();
        boolean main = h.isMainAdmin(user);
        boolean enabled = h.configBoolean("api.enabled", false);
        StringBuilder html = new StringBuilder("<div style=\"display:flex;flex-direction:column;gap:16px\">");

        if (enabled) {
            html.append(M3.banner("check_circle", "The API is on at /api/v1. Tokens act as their owner and can never do more than the owner may.", "ok"));
        } else {
            html.append(M3.banner("block", "The API is off. Tokens can be created but nobody can use them until it is switched on.", "warn"));
        }
        if (main) {
            html.append(M3.actionForm(ACTION_SWITCH, null,
                    M3.button(enabled ? "outline" : "filled", enabled ? "toggle_off" : "toggle_on",
                            enabled ? "Switch the API off" : "Switch the API on", null),
                    "enable", enabled ? "0" : "1"));
        }

        html.append("<div style=\"font-weight:600\">").append(main ? "All tokens" : "Your tokens").append("</div>");
        List<ApiKey> tokens = new ArrayList<>();
        for (ApiKey key : s.list()) {
            if (key.isToken() && (main || key.owner().equalsIgnoreCase(user))) {
                tokens.add(key);
            }
        }
        long now = System.currentTimeMillis();
        if (tokens.isEmpty()) {
            html.append(M3.empty("key_off", "No tokens yet", "Create a token below to let a script or tool use the API."));
        }
        for (ApiKey key : tokens) {
            html.append(tokenRow(key, user, main, now));
        }

        if (ApiTokenPolicy.maySeeSection(user, rights)) {
            html.append(createForm(user, rights, main));
        }
        return html.append("</div>").toString();
    }

    private String tokenRow(ApiKey key, String viewer, boolean main, long now) {
        String state = key.revoked() ? "Revoked" : key.isExpired(now) ? "Expired" : "Active";
        String tone = key.revoked() ? "err" : key.isExpired(now) ? "warn" : "ok";
        StringBuilder sub = new StringBuilder();
        sub.append(M3.esc(key.displayPrefix())).append("&hellip; &middot; ")
                .append(key.owner().equalsIgnoreCase(viewer) ? "" : "Owner " + M3.esc(key.owner()) + " &middot; ")
                .append("Expires: ").append(M3.esc(expiry(key))).append(" &middot; Last used: ")
                .append(key.lastUsedAtEpochMillis() == 0 ? "never"
                        : M3.esc(STAMP.format(Instant.ofEpochMilli(key.lastUsedAtEpochMillis()))
                                + (key.lastUsedIp().isEmpty() ? "" : " from " + key.lastUsedIp())));
        StringBuilder chips = new StringBuilder("<div style=\"display:flex;gap:6px;flex-wrap:wrap;margin-top:6px\">")
                .append(M3.chip(state, tone));
        for (ApiScope scope : ApiScope.values()) {
            if (key.scopes().contains(scope)) {
                chips.append(M3.chip(scope.id(), scope.dangerous() ? "warn" : "neutral"));
            }
        }
        if (!key.allowedSources().isEmpty()) {
            chips.append(M3.chip("limited to " + key.allowedSources().size() + " address(es)", "info"));
        }
        if (key.rateLimitPerMinute() > 0) {
            chips.append(M3.chip(key.rateLimitPerMinute() + "/min", "info"));
        }
        chips.append("</div>");
        StringBuilder buttons = new StringBuilder("<div style=\"display:flex;gap:8px;flex-wrap:wrap\">");
        boolean own = key.owner().equalsIgnoreCase(viewer);
        if (!key.revoked() && own) {
            buttons.append("<form action=\"/api-access/rotate\" method=\"post\" class=\"m3-inline\">")
                    .append(M3.hidden("id", key.id()))
                    .append(M3.button("outline", "autorenew", "Rotate", M3.confirm("autorenew", "Rotate this token?",
                            "A new secret is created and shown once. The old secret stops working immediately.", "Rotate", false)))
                    .append("</form>");
        }
        if (!key.revoked() && (own || main)) {
            buttons.append(M3.actionForm(ACTION_REVOKE, null,
                    M3.button("danger", "block", "Revoke", M3.confirm("block", "Revoke this token?",
                            "Everything that uses it stops working immediately. This cannot be undone.", "Revoke", true)),
                    "id", key.id()));
        }
        buttons.append("</div>");
        return "<div style=\"display:flex;align-items:flex-start;gap:12px;padding:12px 16px;border-radius:20px;background:var(--bg);flex-wrap:wrap\">"
                + "<span class=\"material-symbols-rounded\" aria-hidden=\"true\" style=\"color:var(--onv)\">key</span>"
                + "<div style=\"flex:1 1 280px;min-width:0\"><div style=\"font-weight:600;overflow-wrap:anywhere\">" + M3.esc(key.label()) + "</div>"
                + "<div style=\"font-size:12px;line-height:16px;color:var(--onv);overflow-wrap:anywhere\">" + sub + "</div>" + chips + "</div>"
                + buttons + "</div>";
    }

    private String createForm(String user, ApiTokenPolicy.Rights rights, boolean main) {
        StringBuilder f = new StringBuilder();
        f.append("<form action=\"/api-access/create\" method=\"post\" style=\"display:flex;flex-direction:column;gap:14px;padding:16px;border-radius:24px;background:var(--bg)\">")
                .append("<div style=\"font-weight:600\">Create a token</div>")
                .append(M3.field("Name", "<input name=\"name\" required maxlength=\"" + ApiTokenPolicy.MAX_NAME_LENGTH
                        + "\" autocomplete=\"off\" placeholder=\"e.g. Monitoring script\">", "var(--bg)"));
        f.append("<div style=\"font-size:13px;color:var(--onv)\">What may this token do? It can never do more than your own account may do at the moment of the call.</div>");
        String group = "";
        for (ApiScope scope : ApiScope.selectableTokenScopes()) {
            String label = scope.kind() == ApiScope.Kind.READ ? "Read" : scope.kind() == ApiScope.Kind.WRITE ? "Write (changes the server)" : "Administration";
            if (!label.equals(group)) {
                group = label;
                f.append("<div style=\"font-size:12px;font-weight:600;letter-spacing:.6px;text-transform:uppercase;color:var(--onv);margin-top:6px\">")
                        .append(M3.esc(label)).append("</div>");
            }
            boolean allowed = ApiTokenPolicy.mayPick(user, scope, rights);
            f.append("<label style=\"display:flex;gap:10px;align-items:flex-start;padding:6px 4px;").append(allowed ? "" : "opacity:.55;")
                    .append("\"><input type=\"checkbox\" name=\"scope\" value=\"").append(M3.esc(scope.id())).append("\"")
                    .append(allowed ? "" : " disabled").append(" style=\"margin-top:3px\"><span><strong>")
                    .append(M3.esc(scope.id())).append("</strong> &mdash; ").append(M3.esc(scope.description()))
                    .append(allowed ? "" : " <em>(" + M3.esc(whyNot(user, scope, rights)) + ")</em>").append("</span></label>");
        }
        f.append(M3.field("Expires after", "<select name=\"expiry\"><option value=\"30\">30 days</option><option value=\"90\" selected>90 days (default)</option>"
                + "<option value=\"180\">180 days</option><option value=\"365\">365 days (maximum)</option>"
                + (main ? "<option value=\"never\">Never (main admin only)</option>" : "") + "</select>", "var(--bg)"));
        f.append(M3.field("Allowed source addresses (optional)", "<input name=\"sources\" maxlength=\"400\" autocomplete=\"off\" placeholder=\"e.g. 203.0.113.7, 10.0.0.0/24\">", "var(--bg)"));
        f.append(M3.field("Requests per minute (optional)", "<input name=\"rate\" type=\"number\" min=\"1\" max=\"" + ApiTokenPolicy.MAX_RATE_LIMIT
                + "\" placeholder=\"server default\">", "var(--bg)"));
        f.append("<div style=\"display:flex;justify-content:flex-end\">").append(M3.button("filled", "add", "Create token", null)).append("</div></form>");
        return f.toString();
    }

    private static String whyNot(String user, ApiScope scope, ApiTokenPolicy.Rights rights) {
        if (scope.mainAdminOnly()) {
            return "main admin only";
        }
        if (scope.dangerous() && !ApiTokenPolicy.mayCreateDangerous(user, rights)) {
            return "needs " + ApiTokenPolicy.PERMISSION_WRITE;
        }
        return "you lack a right this scope needs";
    }

    // ------------------------------------------------------------------ helpers

    /** Values of a repeated form field from an {@code application/x-www-form-urlencoded} body. */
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
                String key = java.net.URLDecoder.decode(pair.substring(0, eq), java.nio.charset.StandardCharsets.UTF_8);
                if (key.equals(name)) {
                    out.add(java.net.URLDecoder.decode(pair.substring(eq + 1), java.nio.charset.StandardCharsets.UTF_8));
                }
            } catch (IllegalArgumentException ignored) {
                // malformed pair
            }
            if (out.size() > 32) {
                break;
            }
        }
        return out;
    }

    private static String expiry(ApiKey key) {
        return key.expiresAtEpochMillis() == 0 ? "never" : STAMP.format(Instant.ofEpochMilli(key.expiresAtEpochMillis()));
    }

    private static String clip(String value) {
        return value == null ? "" : value.length() <= 160 ? value : value.substring(0, 160);
    }

    private static final List<String> TEXTS = buildTexts();

    private static List<String> buildTexts() {
        List<String> texts = new ArrayList<>(List.of(
                "API access", "All tokens", "Your tokens", "No tokens yet",
                "Create a token below to let a script or tool use the API.",
                "The API is off. Tokens can be created but nobody can use them until it is switched on.",
                "The API is on at /api/v1. Tokens act as their owner and can never do more than the owner may.",
                "Switch the API on", "Switch the API off", "The API is on.", "The API is off.",
                "Create a token", "Name", "Create token", "Rotate", "Revoke", "Expires after", "30 days", "90 days (default)",
                "180 days", "365 days (maximum)", "Never (main admin only)",
                "Allowed source addresses (optional)", "Requests per minute (optional)",
                "What may this token do? It can never do more than your own account may do at the moment of the call.",
                "Read", "Write (changes the server)", "Administration",
                "Rotate this token?", "A new secret is created and shown once. The old secret stops working immediately.",
                "Revoke this token?", "Everything that uses it stops working immediately. This cannot be undone.",
                "Token revoked.", "Unknown token.", "You can only revoke your own tokens.", "This token is already revoked.",
                "Copy the token now. It is shown only once and cannot be recovered; if you lose it, rotate or revoke the token.",
                "I have copied it", "Back to the settings", "API token created", "API token rotated",
                "This section is not available right now."));
        for (ApiScope scope : ApiScope.selectableTokenScopes()) {
            texts.add(scope.description());
        }
        return List.copyOf(texts);
    }

    /** Lower-case helper kept package-private for tests. */
    static String lower(String value) {
        return value == null ? "" : value.toLowerCase(Locale.ROOT);
    }
}
