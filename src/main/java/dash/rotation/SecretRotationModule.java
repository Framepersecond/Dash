package dash.rotation;

import dash.api.ApiKey;
import dash.api.ApiKeyStore;
import dash.feature.FeatureHost;
import dash.feature.FeatureModule;
import dash.feature.FeatureRequest;
import dash.feature.FeatureResponse;
import dash.web.M3;

import java.time.Instant;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.LongSupplier;

/**
 * "Secret rotation" (main admin only): a guided rotation of the NeoDash bridge secret (generate, push to the linked
 * NeoDash, save, test, roll back both sides when the test fails), re-entering Discord webhook URLs with a test message
 * before they are saved, and a reminder for API tokens that are older than {@value #TOKEN_AGE_DAYS} days. Secrets are
 * never shown except the one new secret of a local-only rotation (once, on the answer page); audit entries carry
 * fingerprints and masked URLs only. Platform free: the configuration goes through the host, webhooks through
 * {@link WebhookStore}, NeoDash through {@link BridgePeer}.
 */
public final class SecretRotationModule implements FeatureModule {
    public static final String ID = "secret-rotation";
    public static final String PERMISSION = "dash.web.settings.write";
    public static final int TOKEN_AGE_DAYS = 90;
    static final String PAGE = "/secret-rotation";
    public static final String KEY_TEST_FAIL = "features.secret-rotation.test-fail-after-push";
    public static final String KEY_TEST_WEBHOOK_BASE = "features.secret-rotation.test-webhook-base";
    private static final DateTimeFormatter STAMP = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm 'UTC'").withZone(ZoneOffset.UTC);

    private final BridgePeer peer;
    private final WebhookStore.Sender sender;
    private final LongSupplier clock;
    private final Limiter wizardLimiter;
    private final Limiter webhookLimiter;
    private final AtomicBoolean running = new AtomicBoolean();
    private volatile FeatureHost host;
    private volatile ApiKeyStore tokens;
    private volatile Check lastCheck;

    public SecretRotationModule() {
        this(new BridgePeer.Http(), new WebhookStore.HttpSender(), System::currentTimeMillis);
    }

    public SecretRotationModule(BridgePeer peer, WebhookStore.Sender sender, LongSupplier clock) {
        this.peer = peer;
        this.sender = sender;
        this.clock = clock;
        this.wizardLimiter = new Limiter(5, 10 * 60_000L, clock);
        this.webhookLimiter = new Limiter(15, 10 * 60_000L, clock);
    }

    /** Result of the last "Check connection" (kept in memory only). */
    private record Check(long time, boolean reachable, boolean accepted, boolean neodashToDash) {
    }

    @Override
    public String id() {
        return ID;
    }

    @Override
    public String displayName() {
        return "Secret rotation";
    }

    @Override
    public void onEnable(FeatureHost host) {
        this.host = host;
        try {
            this.tokens = ApiKeyStore.forFile(host.dataDir().resolve("api-keys.txt"));
        } catch (RuntimeException ex) {
            host.warn("Secret rotation: the API token list is not available", ex);
        }
    }

    @Override
    public List<Route> routes() {
        return List.of(
                Route.get(PAGE, PERMISSION, this::page).adminOnly(),
                Route.post(PAGE + "/bridge-check", PERMISSION, this::bridgeCheck).adminOnly(),
                Route.post(PAGE + "/bridge-rotate", PERMISSION, this::bridgeRotate).adminOnly(),
                Route.post(PAGE + "/webhook", PERMISSION, this::webhook).adminOnly());
    }

    @Override
    public List<NavItem> navItems() {
        return List.of(NavItem.of("Secret rotation", PAGE, "key", PERMISSION).inGroup("Admin"));
    }

    @Override
    public List<String> translations() {
        return TEXTS;
    }

    // ------------------------------------------------------------------ bridge

    private SecretTools.NeoDashLink link() {
        return SecretTools.parseMasterUrl(host.configString("bridge.master_url", ""));
    }

    private BridgeRotation.Store store() {
        FeatureHost h = host;
        return new BridgeRotation.Store() {
            @Override
            public String current() {
                return h.configString("bridge.secret", "");
            }

            @Override
            public boolean save(String secret) {
                try {
                    h.configSet("bridge.secret", secret);
                    if (h.configString("bridge-secret", null) != null) {
                        h.configSet("bridge-secret", secret);
                    }
                    return true;
                } catch (RuntimeException ex) {
                    h.warn("Secret rotation: the bridge secret could not be saved", ex);
                    return false;
                }
            }
        };
    }

    private FeatureResponse bridgeCheck(FeatureRequest r) {
        SecretTools.NeoDashLink link = link();
        if (link == null) {
            return back("nolink", true);
        }
        if (!wizardLimiter.allow()) {
            return back("rate", true);
        }
        String secret = host.configString("bridge.secret", "");
        boolean reachable = peer.reachable(link);
        BridgePeer.Reply reply = reachable && SecretTools.validSecret(secret) ? peer.check(link, secret) : BridgePeer.Reply.down("");
        lastCheck = new Check(clock.getAsLong(), reachable, reply.ok(), reply.ok() && reply.neodashToDash());
        host.audit("BRIDGE_CONNECTION_CHECKED", "reachable=" + reachable + " accepted=" + reply.ok()
                + " neodash_reads_panel=" + lastCheck.neodashToDash() + " fingerprint=" + SecretTools.fingerprint(secret), r.user(), r.clientIp());
        return back(!reachable ? "unreachable" : lastCheck.neodashToDash() ? "linkok" : "linkbad", !lastCheck.neodashToDash());
    }

    private FeatureResponse bridgeRotate(FeatureRequest r) {
        if (!"ROTATE".equals(r.form("confirm") == null ? "" : r.form("confirm").trim())) {
            return back("confirm", true);
        }
        if (!wizardLimiter.allow()) {
            host.audit("BRIDGE_ROTATION_REFUSED", "reason=rate_limit", r.user(), r.clientIp());
            return back("rate", true);
        }
        if (!running.compareAndSet(false, true)) {
            return back("busy", true);
        }
        try {
            SecretTools.NeoDashLink link = link();
            host.audit("BRIDGE_ROTATION_STARTED", "mode=" + (link == null ? "local" : "neodash") + " old_fingerprint="
                    + SecretTools.fingerprint(host.configString("bridge.secret", "")), r.user(), r.clientIp());
            BridgeRotation.Outcome out = new BridgeRotation(store(), peer, SecretTools::newSecret,
                    () -> host.configBoolean(KEY_TEST_FAIL, false)).rotate(link);
            for (BridgeRotation.Step step : out.steps()) {
                host.audit("BRIDGE_ROTATION_STEP", "step=\"" + step.name() + "\" ok=" + step.ok(), r.user(), r.clientIp());
            }
            String result = out.success() ? "DONE" : out.rolledBack() ? "ROLLED_BACK" : out.changed() ? "INCOMPLETE" : "FAILED";
            host.audit("BRIDGE_ROTATION_" + result, "old_fingerprint=" + out.oldFingerprint() + " new_fingerprint=" + out.newFingerprint(),
                    r.user(), r.clientIp());
            if (out.success()) {
                host.notifyStaff("Bridge secret rotated", "The bridge secret was rotated by " + r.user() + " (new fingerprint "
                        + out.newFingerprint() + ").", FeatureHost.Severity.INFO);
            } else if (out.changed() || out.rolledBack()) {
                host.notifyStaff("Bridge secret rotation did not finish", out.headline(), FeatureHost.Severity.WARNING);
            }
            return FeatureResponse.page("Bridge secret rotation", resultPage(out));
        } finally {
            running.set(false);
        }
    }

    private static String resultPage(BridgeRotation.Outcome out) {
        StringBuilder b = new StringBuilder("<div style=\"display:flex;flex-direction:column;gap:16px;max-width:820px\">");
        b.append(out.success() ? M3.banner("check_circle", M3.esc(out.headline()), "ok")
                : out.rolledBack() ? M3.banner("undo", M3.esc(out.headline()), "warn")
                : M3.banner("error", M3.esc(out.headline()), "err"));
        StringBuilder rows = new StringBuilder();
        for (BridgeRotation.Step s : out.steps()) {
            rows.append(M3.row(s.ok() ? "check_circle" : "cancel", M3.esc(s.name()), M3.esc(s.detail()), M3.chip(s.ok() ? "OK" : "Failed", s.ok() ? "ok" : "err"), null));
        }
        b.append(M3.section("list_alt", "What happened", null, rows.toString()));
        if (!out.manualSecret().isEmpty()) {
            b.append(M3.banner("key", "Copy the new secret now. It is shown only once and is not stored anywhere else. Put it into every tool that uses the bridge (for example a NeoDash you set up by hand).", "warn"));
            b.append("<pre style=\"margin:0;padding:14px 16px;border-radius:16px;background:var(--scl);overflow-x:auto;user-select:all;font-family:'JetBrains Mono',monospace;font-size:13px\"><code>")
                    .append(M3.esc(out.manualSecret())).append("</code></pre>");
        }
        b.append("<div>").append(M3.linkButton("filled", "arrow_back", "Back to secret rotation", PAGE, null)).append("</div></div>");
        return b.toString();
    }

    // ------------------------------------------------------------------ webhooks

    private FeatureResponse webhook(FeatureRequest r) {
        WebhookStore store = WebhookStore.Holder.current();
        if (store == null) {
            return back("whunavailable", true);
        }
        int index;
        try {
            index = Integer.parseInt(r.form("index") == null ? "" : r.form("index").trim());
        } catch (NumberFormatException ex) {
            return back("whunknown", true);
        }
        List<WebhookStore.Hook> hooks = store.list();
        if (index < 0 || index >= hooks.size()) {
            return back("whunknown", true);
        }
        String url = r.form("new_url") == null ? "" : r.form("new_url").trim();
        String masked = SecretTools.maskWebhook(hooks.get(index).url());
        String problem = SecretTools.webhookProblem(url);
        if (problem != null) {
            host.audit("WEBHOOK_ROTATION_REFUSED", "webhook=" + masked + " reason=invalid_url", r.user(), r.clientIp());
            return back("whinvalid", true);
        }
        if (!webhookLimiter.allow()) {
            return back("rate", true);
        }
        boolean saveMode = "save".equals(r.form("mode"));
        boolean override = "1".equals(r.form("override"));
        int status;
        boolean ok;
        try {
            status = sender.send(url, "{\"content\":\"Dash secret rotation: this is a test message. If you can read it, the new webhook works.\","
                    + "\"allowed_mentions\":{\"parse\":[]}}", host.configString(KEY_TEST_WEBHOOK_BASE, ""));
            ok = status >= 200 && status < 300;
        } catch (java.io.IOException | RuntimeException ex) {
            status = 0;
            ok = false;
        }
        host.audit("WEBHOOK_ROTATION_TEST", "webhook=" + SecretTools.maskWebhook(url) + " ok=" + ok + " status=" + status, r.user(), r.clientIp());
        if (!saveMode) {
            return back(ok ? "whtestok" : "whtestfail", !ok);
        }
        if (!ok && !override) {
            return back("whnotsaved", true);
        }
        if (!store.replaceUrl(index, url)) {
            return back("whsavefail", true);
        }
        host.audit("WEBHOOK_ROTATION_SAVED", "old=" + masked + " new=" + SecretTools.maskWebhook(url) + (ok ? "" : " override=true"), r.user(), r.clientIp());
        return back(ok ? "whsaved" : "whsavedoverride", !ok);
    }

    // ------------------------------------------------------------------ page

    private static final Map<String, String> MESSAGES = Map.ofEntries(
            Map.entry("confirm", "Type ROTATE exactly to confirm. Nothing was changed."),
            Map.entry("rate", "Too many attempts in a short time. Wait a few minutes and try again."),
            Map.entry("busy", "A rotation is already running."),
            Map.entry("nolink", "No NeoDash is linked to this panel (bridge.master_url is empty)."),
            Map.entry("unreachable", "NeoDash could not be reached at the configured address."),
            Map.entry("linkok", "NeoDash accepts the current secret and can read this server with it."),
            Map.entry("linkbad", "NeoDash is reachable but does not accept the current secret, or cannot read this server with it."),
            Map.entry("whunavailable", "Webhooks are not available right now."),
            Map.entry("whunknown", "That webhook does not exist any more."),
            Map.entry("whinvalid", "Only Discord webhook URLs (https://discord.com/api/webhooks/<id>/<token>) are accepted. Nothing was changed."),
            Map.entry("whtestok", "The test message was delivered. The URL was not saved (test only)."),
            Map.entry("whtestfail", "The test message could not be delivered. The URL was not saved."),
            Map.entry("whnotsaved", "The test message could not be delivered, so the new URL was not saved. Tick the override box to save it anyway."),
            Map.entry("whsaved", "The test message was delivered and the new webhook URL is saved."),
            Map.entry("whsavedoverride", "The test message failed, but the new webhook URL was saved because you chose the override."),
            Map.entry("whsavefail", "The webhook URL could not be saved. See the server log."));

    private FeatureResponse page(FeatureRequest r) {
        FeatureHost h = host;
        if (h == null) {
            return FeatureResponse.page("Secret rotation", M3.banner("info", "This page is not available right now.", "info"));
        }
        StringBuilder html = new StringBuilder("<div style=\"display:flex;flex-direction:column;gap:16px;max-width:900px\">");
        String code = r.query("m");
        if (code != null && MESSAGES.containsKey(code)) {
            boolean err = r.query("e") != null;
            html.append(M3.banner(err ? "error" : "check_circle", M3.esc(MESSAGES.get(code)), err ? "err" : "ok"));
        }
        html.append(bridgeSection());
        html.append(webhookSection());
        html.append(tokenSection());
        return FeatureResponse.page("Secret rotation", html.append("</div>").toString());
    }

    private String bridgeSection() {
        String secret = host.configString("bridge.secret", "");
        SecretTools.NeoDashLink link = link();
        StringBuilder b = new StringBuilder();
        b.append("<div style=\"color:var(--onv);font-size:14px\">The bridge secret is the password between this panel and NeoDash. Rotating it replaces the secret on every side that uses it, tests the link and puts everything back if the test fails.</div>");
        b.append("<div style=\"font-weight:600\">Who has to be updated</div>");
        b.append(M3.row("dns", "This panel", "Fingerprint " + M3.esc(SecretTools.fingerprint(secret)) + " &middot; stored in config.yml (bridge.secret)",
                M3.chip(SecretTools.validSecret(secret) ? "Configured" : "No valid secret", SecretTools.validSecret(secret) ? "ok" : "warn"), null));
        if (link == null) {
            b.append(M3.row("hub", "NeoDash", "No NeoDash is linked (bridge.master_url is empty). A rotation changes only this panel and shows the new secret once for you to copy.",
                    M3.chip("Not linked", "neutral"), null));
        } else {
            Check c = lastCheck;
            String status = c == null ? M3.chip("Not checked", "neutral")
                    : !c.reachable() ? M3.chip("Not reachable", "err")
                    : c.neodashToDash() ? M3.chip("Linked and working", "ok") : M3.chip("Secret mismatch", "err");
            String sub = M3.esc(link.origin()) + " &middot; server #" + link.serverId() + (c == null ? "" : " &middot; checked " + M3.esc(STAMP.format(Instant.ofEpochMilli(c.time()))));
            b.append(M3.row("hub", "NeoDash", sub, status, null));
        }
        b.append("<div style=\"font-size:13px;color:var(--onv)\">Anything else you set up by hand with this secret (scripts that call the bridge, a second NeoDash) must be updated too: the old secret stops working at once.</div>");
        if (link != null) {
            b.append("<form action=\"" + PAGE + "/bridge-check\" method=\"post\" style=\"margin:0\">")
                    .append(M3.button("outline", "network_check", "Check connection", null)).append("</form>");
        }
        b.append("<form action=\"" + PAGE + "/bridge-rotate\" method=\"post\" style=\"display:flex;flex-direction:column;gap:12px;margin:0\">")
                .append("<div style=\"font-weight:600\">Rotate the bridge secret</div>")
                .append("<ol style=\"margin:0;padding-left:20px;color:var(--onv);font-size:14px;line-height:22px\"><li>A new 384-bit secret is generated.</li>")
                .append(link == null ? "<li>It is saved in this panel.</li><li>You copy it once.</li>"
                        : "<li>NeoDash is told the new secret, authenticated with the old one.</li><li>It is saved in this panel.</li><li>The link is tested with the new secret in both directions.</li><li>If the test fails, both sides go back to the old secret.</li>")
                .append("</ol>")
                .append(M3.field("Type ROTATE to confirm", "<input name=\"confirm\" autocomplete=\"off\" spellcheck=\"false\" required>", "var(--scl)"))
                .append("<div>").append(M3.button("filled", "autorenew", "Rotate the bridge secret", M3.confirm("autorenew", "Rotate the bridge secret?",
                        link == null ? "The old secret stops working at once." : "NeoDash is updated first and the link is tested. If the test fails, both sides are rolled back.", "Rotate", true)))
                .append("</div></form>");
        return M3.section("key", "Bridge secret", null, b.toString());
    }

    private String webhookSection() {
        WebhookStore store = WebhookStore.Holder.current();
        StringBuilder b = new StringBuilder();
        b.append("<div style=\"color:var(--onv);font-size:14px\">Create a new webhook in Discord, delete the old one there, and enter the new URL here. A test message is sent first; the URL is saved only if Discord accepts it.</div>");
        List<WebhookStore.Hook> hooks = store == null ? List.of() : store.list();
        if (hooks.isEmpty()) {
            b.append(M3.empty("webhook", "No webhooks configured", "Add a webhook in the panel settings first."));
        }
        for (int i = 0; i < hooks.size(); i++) {
            WebhookStore.Hook hook = hooks.get(i);
            StringBuilder form = new StringBuilder("<form action=\"" + PAGE + "/webhook\" method=\"post\" style=\"display:flex;flex-direction:column;gap:10px;margin:0\">")
                    .append(M3.hidden("index", String.valueOf(i)))
                    .append(M3.field("New webhook URL", "<input name=\"new_url\" type=\"password\" autocomplete=\"off\" spellcheck=\"false\" placeholder=\"https://discord.com/api/webhooks/...\" required>", "var(--bg)"))
                    .append("<label style=\"display:flex;gap:8px;align-items:center;font-size:13px\"><input type=\"checkbox\" name=\"override\" value=\"1\"> Save even if the test message fails</label>")
                    .append("<div style=\"display:flex;gap:8px;flex-wrap:wrap\">")
                    .append(M3.button("outline", "send", "Send test only", "name=\"mode\" value=\"test\""))
                    .append(M3.button("filled", "save", "Test and save", "name=\"mode\" value=\"save\""))
                    .append("</div></form>");
            b.append(M3.row("webhook", "Webhook " + (i + 1), M3.esc(SecretTools.maskWebhook(hook.url())) + (hook.events().isEmpty() ? "" : " &middot; " + M3.esc(String.join(", ", hook.events()))), null, null))
                    .append("<div style=\"padding:0 14px 8px\">").append(form).append("</div>");
        }
        return M3.section("webhook", "Discord webhooks", M3.chip(hooks.size() + (hooks.size() == 1 ? " webhook" : " webhooks"), "neutral"), b.toString());
    }

    private String tokenSection() {
        StringBuilder b = new StringBuilder();
        b.append("<div style=\"color:var(--onv);font-size:14px\">API tokens are rotated in the API access settings: Rotate gives the same token a new secret and the old one stops working at once. Tokens older than ")
                .append(TOKEN_AGE_DAYS).append(" days are marked here.</div>");
        ApiKeyStore store = tokens;
        long now = clock.getAsLong();
        int old = 0;
        int total = 0;
        if (store != null) {
            for (ApiKey key : store.list()) {
                if (!key.isToken() || key.revoked()) {
                    continue;
                }
                total++;
                long days = Math.max(0, (now - key.createdAtEpochMillis()) / 86_400_000L);
                boolean stale = days >= TOKEN_AGE_DAYS;
                if (stale) {
                    old++;
                }
                b.append(M3.row("key", M3.esc(key.label()), "Owner " + M3.esc(key.owner()) + " &middot; " + days + (days == 1 ? " day" : " days") + " old &middot; created or rotated "
                        + M3.esc(STAMP.format(Instant.ofEpochMilli(key.createdAtEpochMillis()))),
                        stale ? M3.chip("Rotation recommended", "warn") : M3.chip("Recent", "ok"), null));
            }
        }
        if (total == 0) {
            b.append(M3.empty("key_off", "No active tokens", null));
        }
        b.append("<div>").append(M3.linkButton("tonal", "open_in_new", "Open API access", "/api-access", null)).append("</div>");
        return M3.section("vpn_key", "API tokens", old > 0 ? M3.chip(old + " to rotate", "warn") : null, b.toString());
    }

    private static FeatureResponse back(String code, boolean error) {
        return FeatureResponse.redirect(PAGE + "?m=" + code + (error ? "&e=1" : ""));
    }

    // ------------------------------------------------------------------ rate limit

    /** At most {@code max} calls per window; thread-safe. */
    static final class Limiter {
        private final int max;
        private final long windowMillis;
        private final LongSupplier clock;
        private final ArrayDeque<Long> hits = new ArrayDeque<>();

        Limiter(int max, long windowMillis, LongSupplier clock) {
            this.max = max;
            this.windowMillis = windowMillis;
            this.clock = clock;
        }

        synchronized boolean allow() {
            long now = clock.getAsLong();
            while (!hits.isEmpty() && now - hits.peekFirst() >= windowMillis) {
                hits.pollFirst();
            }
            if (hits.size() >= max) {
                return false;
            }
            hits.addLast(now);
            return true;
        }
    }

    // ------------------------------------------------------------------ texts for the translation run

    private static final List<String> TEXTS = new ArrayList<>(List.of(
            "Secret rotation", "Bridge secret", "Discord webhooks", "API tokens", "Who has to be updated", "This panel", "NeoDash",
            "Configured", "No valid secret", "Not linked", "Not checked", "Not reachable", "Linked and working", "Secret mismatch",
            "Check connection", "Rotate the bridge secret", "Rotate the bridge secret?", "Type ROTATE to confirm", "Rotate",
            "What happened", "OK", "Failed", "Back to secret rotation",
            "New webhook URL", "Save even if the test message fails", "Send test only", "Test and save", "No webhooks configured",
            "Add a webhook in the panel settings first.", "Recent", "Rotation recommended", "Open API access", "No active tokens",
            "The bridge secret is the password between this panel and NeoDash. Rotating it replaces the secret on every side that uses it, tests the link and puts everything back if the test fails.",
            "Anything else you set up by hand with this secret (scripts that call the bridge, a second NeoDash) must be updated too: the old secret stops working at once.",
            "Create a new webhook in Discord, delete the old one there, and enter the new URL here. A test message is sent first; the URL is saved only if Discord accepts it.",
            "Copy the new secret now. It is shown only once and is not stored anywhere else. Put it into every tool that uses the bridge (for example a NeoDash you set up by hand).",
            "A new 384-bit secret is generated.", "It is saved in this panel.", "You copy it once.",
            "NeoDash is told the new secret, authenticated with the old one.", "The link is tested with the new secret in both directions.",
            "If the test fails, both sides go back to the old secret.", "The old secret stops working at once.",
            "NeoDash is updated first and the link is tested. If the test fails, both sides are rolled back.",
            "This page is not available right now.", "N webhook(s)", "N to rotate", "Webhook N", "N day(s) old"));

    static {
        TEXTS.addAll(MESSAGES.values());
    }
}
