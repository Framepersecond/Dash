package dash.audit;

import dash.adm.SecUi;
import dash.feature.FeatureHost;
import dash.feature.FeatureModule;
import dash.feature.FeatureRequest;
import dash.feature.FeatureResponse;
import dash.web.M3;

import java.time.Instant;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.util.List;

/**
 * "Audit integrity" page: state of the audit hash chain, "verify now" ("Chain intact since ..." or the first broken
 * entry), the JSON Lines export with checkpoint signatures and public key, and the public key itself. A background job
 * writes a signed checkpoint every {@code features.audit-chain.checkpoint-minutes} (default 60) when new entries exist.
 * Access: the audit-log right ({@code dash.web.audit.read}); the main admin has every right. Platform free; the store
 * comes through {@link AuditChainAccess}.
 */
public final class AuditIntegrityModule implements FeatureModule {
    public static final String ID = "audit-chain";
    public static final String PERMISSION = "dash.web.audit.read";
    static final String PAGE = "/audit-integrity";
    private static final DateTimeFormatter STAMP = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm 'UTC'").withZone(ZoneOffset.UTC);
    private static final DateTimeFormatter FILE_STAMP = DateTimeFormatter.ofPattern("yyyyMMdd-HHmmss").withZone(ZoneOffset.UTC);

    private volatile FeatureHost host;
    private volatile long lastCheckpointAttempt;

    @Override
    public String id() {
        return ID;
    }

    @Override
    public String displayName() {
        return "Audit integrity";
    }

    @Override
    public void onEnable(FeatureHost host) {
        this.host = host;
    }

    @Override
    public List<Route> routes() {
        return List.of(
                Route.get(PAGE, PERMISSION, r -> FeatureResponse.page("Audit integrity", page(null))),
                Route.post(PAGE + "/verify", PERMISSION, this::verify),
                Route.post(PAGE + "/export", PERMISSION, this::export),
                Route.get(PAGE + "/public-key", PERMISSION, this::publicKey));
    }

    @Override
    public List<NavItem> navItems() {
        return List.of(NavItem.of("Audit integrity", PAGE, "verified", PERMISSION).inGroup("Admin"));
    }

    @Override
    public List<BackgroundJob> backgroundJobs() {
        return List.of(new BackgroundJob("checkpoint", 60_000L, 60_000L, h -> checkpointIfDue()));
    }

    @Override
    public List<String> translations() {
        return TEXTS;
    }

    long intervalMillis() {
        FeatureHost h = host;
        long minutes = h == null ? 60 : h.configLong("features.audit-chain.checkpoint-minutes", 60);
        return Math.max(1, Math.min(1440, minutes)) * 60_000L;
    }

    void checkpointIfDue() {
        AuditChainAccess access = AuditChainAccess.Holder.current();
        if (access == null) {
            return;
        }
        long now = System.currentTimeMillis();
        AuditChainAccess.Status s = access.status();
        long last = Math.max(s.lastCheckpoint(), lastCheckpointAttempt);
        if (now - last < intervalMillis() || s.lastId() <= s.lastCheckpointId()) {
            return;
        }
        lastCheckpointAttempt = now;
        access.checkpoint();
    }

    // ------------------------------------------------------------------ handlers

    private FeatureResponse verify(FeatureRequest r) {
        AuditChainAccess access = AuditChainAccess.Holder.current();
        if (access == null) {
            return FeatureResponse.page("Audit integrity", page(null));
        }
        AuditChain.Result result = access.verify();
        host.audit("AUDIT_CHAIN_VERIFIED", "intact=" + result.intact() + " entries=" + result.entries()
                + (result.intact() ? "" : " broken_id=" + result.brokenId()), r.user(), r.clientIp());
        if (!result.intact()) {
            host.notifyStaff("Audit log integrity", result.summary(), FeatureHost.Severity.CRITICAL);
        }
        return FeatureResponse.page("Audit integrity", page(result));
    }

    private FeatureResponse export(FeatureRequest r) {
        AuditChainAccess access = AuditChainAccess.Holder.current();
        if (access == null) {
            return FeatureResponse.page("Audit integrity", page(null));
        }
        StringBuilder out = new StringBuilder(64 * 1024);
        int n = access.export(out);
        host.audit("AUDIT_CHAIN_EXPORTED", "entries=" + n, r.user(), r.clientIp());
        return FeatureResponse.text(out.toString())
                .withHeader("Content-Disposition", "attachment; filename=\"dash-audit-" + FILE_STAMP.format(Instant.now()) + ".jsonl\"");
    }

    private FeatureResponse publicKey(FeatureRequest r) {
        AuditChainAccess access = AuditChainAccess.Holder.current();
        String pem = access == null ? "" : access.publicKeyPem();
        if (pem.isEmpty()) {
            return FeatureResponse.error(404, "No signing key is available.");
        }
        return FeatureResponse.text(pem).withHeader("Content-Disposition", "attachment; filename=\"dash-audit-public-key.pem\"");
    }

    // ------------------------------------------------------------------ page

    private static String when(long millis) {
        return millis <= 0 ? "never" : M3.esc(STAMP.format(Instant.ofEpochMilli(millis)));
    }

    private String page(AuditChain.Result result) {
        AuditChainAccess access = AuditChainAccess.Holder.current();
        if (access == null) {
            return SecUi.page("integrity", SecUi.note("info", "info", "The audit store is not available right now."));
        }
        AuditChainAccess.Status s = access.status();
        StringBuilder html = new StringBuilder(10_000).append(SecUi.open("integrity"));
        if (!s.keyProblem().isEmpty()) {
            html.append(SecUi.note("warn", "warning", M3.esc(s.keyProblem())));
        }
        String tone = result == null ? "info" : result.intact() ? "ok" : "err";
        String icon = result == null ? "fact_check" : result.intact() ? "verified" : "gpp_bad";
        String title = result == null ? "The audit log is chained and signed" : result.intact() ? "The chain is intact" : "The chain is broken";
        String lead = result == null ? "Every audit entry stores the hash of the entry before it, so changing, deleting or reordering an entry breaks the chain. "
                + "Press Verify to check all of it now."
                : M3.esc(result.summary());
        String actions = "<form action=\"" + PAGE + "/verify\" method=\"post\">" + SecUi.button("filled", "verified", "Verify now", null) + "</form>"
                + "<form action=\"" + PAGE + "/export\" method=\"post\">" + SecUi.button("tonal", "download", "Download export (JSON Lines)", null) + "</form>"
                + (s.keyId().isEmpty() ? "" : SecUi.link("outline", "key", "Download public key", PAGE + "/public-key", "download"));
        String stats = SecUi.stat(Long.toString(s.entries()), s.entries() == 1 ? "Chained entry" : "Chained entries", "")
                + SecUi.stat(Long.toString(s.checkpoints()), s.checkpoints() == 1 ? "Checkpoint" : "Checkpoints", "");
        SecUi.heroArt("err".equals(tone) ? "chain-broken" : "chain");
        html.append(SecUi.hero(tone, icon, 3, "Audit integrity", title, lead, actions, stats));
        if (result != null) {
            html.append("<div class=\"sx-chips\">").append(SecUi.chip(result.intact() ? "Intact" : "Broken", result.intact() ? "ok" : "err")).append("</div>");
            if (result.intact() && result.started()) {
                html.append(SecUi.note("info", "info", M3.esc(result.unsignedTail() == 0 ? "Every entry is covered by a signed checkpoint."
                        : result.unsignedTail() + " newer entr" + (result.unsignedTail() == 1 ? "y is" : "ies are")
                        + " chained but not yet covered by a signed checkpoint (the next one follows within the hour; an export signs them at once).")
                        + (result.checkpointsOtherKey() > 0 ? " " + result.checkpointsOtherKey() + " checkpoint(s) were signed by another key and could not be checked." : "")));
            }
        }
        html.append("<div class=\"sx-cols\"><div class=\"sx-stack\">");
        StringBuilder b = new StringBuilder();
        b.append("<p class=\"sx-note\">Every audit entry stores the hash of the entry before it, so changing, deleting or reordering an entry breaks the chain. "
                + "Signed checkpoints (Ed25519) are written regularly, so even rewriting the whole tail is detected. Entries from before the chain was switched on are kept unchanged.</p>");
        b.append("<ol class=\"sx-chain\">");
        b.append(chainNode("link", "Chain started " + when(s.chainStarted()),
                s.entries() + " chained entries" + (s.legacyEntries() > 0 ? ", " + s.legacyEntries() + " older entries outside the chain" : "")));
        b.append(chainNode("draw", "Last signed checkpoint " + when(s.lastCheckpoint()),
                s.checkpoints() + " checkpoints" + (s.lastCheckpointId() >= 0 ? ", the last one covers entry #" + s.lastCheckpointId() : "")));
        b.append(chainNode("key", "Signing key " + (s.keyId().isEmpty() ? "unavailable" : M3.esc(s.keyId())),
                "Ed25519. The private key never leaves the server; keep a copy of the public key somewhere else."));
        b.append("</ol>");
        html.append(SecUi.card("verified", "Audit integrity", tone, result == null ? "" : SecUi.chip(result.intact() ? "Intact" : "Broken", result.intact() ? "ok" : "err"), b.toString()));
        html.append("</div><aside class=\"sx-stack\">");
        String pem = access.publicKeyPem();
        if (!pem.isEmpty()) {
            html.append(SecUi.card("key", "Public key", "sec", null, "<pre class=\"sx-code\" id=\"pubkey\">" + M3.esc(pem) + "</pre>"
                    + "<p class=\"sx-small\">The export contains this key and every checkpoint signature. It can be checked offline without the panel (see the documentation).</p>"
                    + "<div class=\"sx-actions\">" + SecUi.smallButton("tonal", "content_copy", "Copy", "type=\"button\" data-sx-copy=\"#pubkey\"") + "</div>"));
        } else {
            html.append(SecUi.card("key", "Public key", "sec", null, SecUi.empty("key_off", "No key yet", "The signing key is created with the first checkpoint.", null)));
        }
        html.append("</aside></div>").append(SecUi.close());
        return html.toString();
    }

    private static String chainNode(String icon, String titleHtml, String subHtml) {
        return "<li><span class=\"node\"><span class=\"material-symbols-rounded\" aria-hidden=\"true\">" + icon + "</span></span><div class=\"tx\"><b>" + titleHtml
                + "</b><small>" + subHtml + "</small></div></li>";
    }

    static final List<String> TEXTS = List.of(
            "Audit integrity", "Verify now", "Download export (JSON Lines)", "Download public key", "Public key", "Intact", "Broken",
            "Every entry is covered by a signed checkpoint.", "The audit store is not available right now.");
}
