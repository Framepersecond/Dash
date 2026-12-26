package dash.rotation;

import dash.api.ApiKey;
import dash.api.ApiKeyStore;
import dash.adm.SecUi;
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
        StringBuilder b = new StringBuilder(4_000).append(SecUi.open("rotation"));
        String tone = out.success() ? "ok" : out.rolledBack() ? "warn" : "err";
        b.append(SecUi.hero(tone, out.success() ? "check_circle" : out.rolledBack() ? "undo" : "error", 4, "Bridge secret", out.headline(),
                null, SecUi.link("filled", "arrow_back", "Back to secret rotation", PAGE, null), null));
        StringBuilder rows = new StringBuilder("<ol class=\"sx-timeline\">");
        for (BridgeRotation.Step s : out.steps()) {
            rows.append("<li data-tone=\"").append(s.ok() ? "ok" : "err").append("\"><span class=\"node\"><span class=\"material-symbols-rounded\" aria-hidden=\"true\">")
                    .append(s.ok() ? "check" : "close").append("</span></span><div class=\"tx\"><b>").append(M3.esc(s.name())).append("</b><small>")
                    .append(M3.esc(s.detail())).append("</small></div>").append(SecUi.chip(s.ok() ? "OK" : "Failed", s.ok() ? "ok" : "err")).append("</li>");
        }
        rows.append("</ol>");
        b.append(SecUi.card("list_alt", "What happened", tone, null, rows.toString()));
        if (!out.manualSecret().isEmpty()) {
            b.append(SecUi.card("key", "Your new secret", "warn", SecUi.chip("Shown once", "warn"),
                    "<p class=\"sx-note\">Copy the new secret now. It is shown only once and is not stored anywhere else. Put it into every tool that uses the bridge (for example a NeoDash you set up by hand).</p>"
                            + "<pre class=\"sx-code wrap\" id=\"nsec\"><code>" + M3.esc(out.manualSecret()) + "</code></pre><div class=\"sx-actions\">"
                            + SecUi.smallButton("tonal", "content_copy", "Copy", "type=\"button\" data-sx-copy=\"#nsec\"") + "</div>"));
        }
        return b.append(SecUi.close()).toString();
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
            return FeatureResponse.page("Secret rotation", SecUi.page("rotation", SecUi.note("info", "info", "This page is not available right now.")));
        }
        StringBuilder html = new StringBuilder(16_000).append(SecUi.open("rotation"));
        String code = r.query("m");
        if (code != null && MESSAGES.containsKey(code)) {
            boolean err = r.query("e") != null;
            html.append(SecUi.note(err ? "err" : "ok", err ? "error" : "check_circle", M3.esc(MESSAGES.get(code))));
        }
        String secret = h.configString("bridge.secret", "");
        boolean valid = SecretTools.validSecret(secret);
        int hooks = WebhookStore.Holder.current() == null ? 0 : WebhookStore.Holder.current().list().size();
        int stale = staleTokens();
        String stats = SecUi.stat(valid ? "Set" : "Missing", "Bridge secret", valid ? "ok" : "warn")
                + SecUi.stat(Integer.toString(hooks), hooks == 1 ? "Webhook" : "Webhooks", "")
                + SecUi.stat(Integer.toString(stale), "Tokens to rotate", stale > 0 ? "warn" : "ok");
        SecUi.heroArt("bridge");
        html.append(SecUi.hero(stale > 0 || !valid ? "warn" : "info", "key", 4, "Secret rotation", "Change a secret before it leaks, not after",
                "Rotate the bridge secret, replace a Discord webhook and spot API tokens that have not changed in a long time. "
                        + "A secret is never shown here again, except the new one you create now.", null, stats));
        html.append("<div class=\"sx-cols\"><div class=\"sx-stack\">").append(bridgeSection());
        html.append("</div><aside class=\"sx-stack\">").append(tokenSection()).append(webhookSection()).append("</aside></div>");
        return FeatureResponse.page("Secret rotation", html.append(SecUi.close()).toString());
    }

    private int staleTokens() {
        ApiKeyStore store = tokens;
        int old = 0;
        if (store != null) {
            long now = clock.getAsLong();
            for (ApiKey key : store.list()) {
                if (key.isToken() && !key.revoked() && (now - key.createdAtEpochMillis()) / 86_400_000L >= TOKEN_AGE_DAYS) {
                    old++;
                }
            }
        }
        return old;
    }

    private String bridgeSection() {
        String secret = host.configString("bridge.secret", "");
        SecretTools.NeoDashLink link = link();
        boolean valid = SecretTools.validSecret(secret);
        Check c = lastCheck;
        StringBuilder b = new StringBuilder();
        b.append("<p class=\"sx-note\">The bridge secret is the password between this panel and NeoDash. Rotating it replaces the secret on every side that uses it, tests the link and puts everything back if the test fails.</p>");
        b.append("<h3 class=\"sx-h3\">Who has to be updated</h3><div class=\"sx-bridge\">");
        b.append("<div class=\"end\" data-tone=\"").append(valid ? "ok" : "warn").append("\"><span class=\"material-symbols-rounded\" aria-hidden=\"true\">dns</span><b>This panel</b>")
                .append("<small>Fingerprint <code>").append(M3.esc(SecretTools.fingerprint(secret))).append("</code> &middot; stored in config.yml (bridge.secret)</small>")
                .append(SecUi.chip(valid ? "Configured" : "No valid secret", valid ? "ok" : "warn")).append("</div>");
        String linkTone = link == null ? "" : c == null ? "" : !c.reachable() ? "err" : c.neodashToDash() ? "ok" : "err";
        b.append("<div class=\"wire\" data-tone=\"").append(linkTone.isEmpty() ? "info" : linkTone).append("\" aria-hidden=\"true\"><i></i><span class=\"material-symbols-rounded\">")
                .append(link == null ? "link_off" : "sync_alt").append("</span><i></i></div>");
        if (link == null) {
            b.append("<div class=\"end\" data-tone=\"info\"><span class=\"material-symbols-rounded\" aria-hidden=\"true\">hub</span><b>NeoDash</b>")
                    .append("<small>No NeoDash is linked (bridge.master_url is empty). A rotation changes only this panel and shows the new secret once for you to copy.</small>")
                    .append(SecUi.chip("Not linked", "neutral")).append("</div>");
        } else {
            String status = c == null ? SecUi.chip("Not checked", "neutral")
                    : !c.reachable() ? SecUi.chip("Not reachable", "err")
                    : c.neodashToDash() ? SecUi.chip("Linked and working", "ok") : SecUi.chip("Secret mismatch", "err");
            b.append("<div class=\"end\" data-tone=\"").append(linkTone.isEmpty() ? "info" : linkTone).append("\"><span class=\"material-symbols-rounded\" aria-hidden=\"true\">hub</span><b>NeoDash</b><small>")
                    .append(M3.esc(link.origin())).append(" &middot; server #").append(link.serverId())
                    .append(c == null ? "" : " &middot; checked " + SecUi.time(c.time())).append("</small>").append(status).append("</div>");
        }
        b.append("</div><p class=\"sx-small\">Anything else you set up by hand with this secret (scripts that call the bridge, a second NeoDash) must be updated too: the old secret stops working at once.</p>");
        if (link != null) {
            b.append("<form action=\"" + PAGE + "/bridge-check\" method=\"post\">").append(SecUi.button("outline", "network_check", "Check connection", null)).append("</form>");
        }
        StringBuilder steps = new StringBuilder("<ol class=\"sx-steps-list\"><li>A new 384-bit secret is generated.</li>");
        steps.append(link == null ? "<li>It is saved in this panel.</li><li>You copy it once.</li>"
                : "<li>NeoDash is told the new secret, authenticated with the old one.</li><li>It is saved in this panel.</li><li>The link is tested with the new secret in both directions.</li><li>If the test fails, both sides go back to the old secret.</li>");
        steps.append("</ol>");
        String form = "<form action=\"" + PAGE + "/bridge-rotate\" method=\"post\" class=\"sx-form\">" + steps
                + SecUi.field("Type ROTATE to confirm", "<input name=\"confirm\" autocomplete=\"off\" spellcheck=\"false\" required>")
                + SecUi.button("danger", "autorenew", "Rotate the bridge secret", M3.confirm("autorenew", "Rotate the bridge secret?",
                        link == null ? "The old secret stops working at once." : "NeoDash is updated first and the link is tested. If the test fails, both sides are rolled back.", "Rotate", true))
                + "</form>";
        b.append(SecUi.danger("Rotate the bridge secret", "The old secret stops working at once. Everything that still uses it has to be updated.", form, false));
        return SecUi.card("key", "Bridge secret", valid ? "info" : "warn", null, b.toString());
    }

    private String webhookSection() {
        WebhookStore store = WebhookStore.Holder.current();
        StringBuilder b = new StringBuilder();
        b.append("<p class=\"sx-note\">Create a new webhook in Discord, delete the old one there, and enter the new URL here. A test message is sent first; the URL is saved only if Discord accepts it.</p>");
        List<WebhookStore.Hook> hooks = store == null ? List.of() : store.list();
        if (hooks.isEmpty()) {
            b.append(SecUi.empty("webhook", "No webhooks configured", "Add a webhook in the panel settings first.", null));
        }
        for (int i = 0; i < hooks.size(); i++) {
            WebhookStore.Hook hook = hooks.get(i);
            String form = "<form action=\"" + PAGE + "/webhook\" method=\"post\" class=\"sx-form\">" + M3.hidden("index", String.valueOf(i))
                    + SecUi.field("New webhook URL", "<input name=\"new_url\" type=\"password\" autocomplete=\"off\" spellcheck=\"false\" placeholder=\"https://discord.com/api/webhooks/...\" required>")
                    + "<label class=\"sx-tick\"><input type=\"checkbox\" name=\"override\" value=\"1\"><span>Save even if the test message fails</span></label>"
                    + "<div class=\"sx-actions\">" + SecUi.smallButton("outline", "send", "Send test only", "name=\"mode\" value=\"test\"")
                    + SecUi.smallButton("filled", "save", "Test and save", "name=\"mode\" value=\"save\"") + "</div></form>";
            b.append("<details class=\"sx-hook\"><summary><span class=\"material-symbols-rounded\" aria-hidden=\"true\">webhook</span><span class=\"tx\"><b>Webhook ").append(i + 1)
                    .append("</b><small>").append(M3.esc(SecretTools.maskWebhook(hook.url()))).append(hook.events().isEmpty() ? "" : " &middot; " + M3.esc(String.join(", ", hook.events())))
                    .append("</small></span><span class=\"material-symbols-rounded chev\" aria-hidden=\"true\">expand_more</span></summary>").append(form).append("</details>");
        }
        return SecUi.card("webhook", "Discord webhooks", "sec", SecUi.chip(hooks.size() + (hooks.size() == 1 ? " webhook" : " webhooks"), "neutral"), b.toString());
    }

    private String tokenSection() {
        StringBuilder b = new StringBuilder();
        b.append("<p class=\"sx-note\">API tokens are rotated in the API access settings: Rotate gives the same token a new secret and the old one stops working at once. Tokens older than ")
                .append(TOKEN_AGE_DAYS).append(" days are marked here.</p>");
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
                int pct = (int) Math.min(100, days * 100 / Math.max(1, TOKEN_AGE_DAYS));
                b.append("<div class=\"sx-tok\" data-tone=\"").append(stale ? "warn" : "ok").append("\"><div class=\"top\"><b>").append(M3.esc(key.label())).append("</b>")
                        .append(stale ? SecUi.chip("Rotation recommended", "warn") : SecUi.chip("Recent", "ok")).append("</div><div class=\"bar\"><i style=\"width:").append(pct).append("%\"></i></div><small>Owner ")
                        .append(M3.esc(key.owner())).append(" &middot; ").append(days).append(days == 1 ? " day" : " days").append(" old &middot; created or rotated ")
                        .append(M3.esc(STAMP.format(Instant.ofEpochMilli(key.createdAtEpochMillis())))).append("</small></div>");
            }
        }
        if (total == 0) {
            b.append(SecUi.empty("key_off", "No active tokens", null, null));
        }
        b.append("<div class=\"sx-actions\">").append(SecUi.link("tonal", "open_in_new", "Open API access", "/api-access", null)).append("</div>");
        return SecUi.card("vpn_key", "API tokens", old > 0 ? "warn" : "ok", old > 0 ? SecUi.chip(old + " to rotate", "warn") : "", b.toString());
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
