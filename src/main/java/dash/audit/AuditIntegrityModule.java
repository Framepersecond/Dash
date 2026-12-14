package dash.audit;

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
        StringBuilder html = new StringBuilder("<div style=\"display:flex;flex-direction:column;gap:16px;max-width:900px\">");
        if (access == null) {
            return html.append(M3.banner("info", "The audit store is not available right now.", "info")).append("</div>").toString();
        }
        if (result != null) {
            html.append(M3.banner(result.intact() ? "verified" : "gpp_bad", M3.esc(result.summary()), result.intact() ? "ok" : "err"));
            if (result.intact() && result.started()) {
                html.append(M3.banner("info", M3.esc(result.unsignedTail() == 0 ? "Every entry is covered by a signed checkpoint."
                        : result.unsignedTail() + " newer entr" + (result.unsignedTail() == 1 ? "y is" : "ies are")
                        + " chained but not yet covered by a signed checkpoint (the next one follows within the hour; an export signs them at once).")
                        + (result.checkpointsOtherKey() > 0 ? " " + result.checkpointsOtherKey() + " checkpoint(s) were signed by another key and could not be checked." : ""), "info"));
            }
        }
        AuditChainAccess.Status s = access.status();
        if (!s.keyProblem().isEmpty()) {
            html.append(M3.banner("warning", M3.esc(s.keyProblem()), "warn"));
        }
        StringBuilder b = new StringBuilder();
        b.append("<div style=\"color:var(--onv);font-size:14px\">Every audit entry stores the hash of the entry before it, so changing, deleting or reordering an entry breaks the chain. "
                + "Signed checkpoints (Ed25519) are written regularly, so even rewriting the whole tail is detected. Entries from before the chain was switched on are kept unchanged.</div>");
        b.append(M3.row("link", "Chain started " + when(s.chainStarted()), s.entries() + " chained entries" + (s.legacyEntries() > 0 ? ", " + s.legacyEntries() + " older entries outside the chain" : ""), null, null));
        b.append(M3.row("draw", "Last signed checkpoint " + when(s.lastCheckpoint()), s.checkpoints() + " checkpoints"
                + (s.lastCheckpointId() >= 0 ? ", the last one covers entry #" + s.lastCheckpointId() : ""), null, null));
        b.append(M3.row("key", "Signing key " + (s.keyId().isEmpty() ? "unavailable" : M3.esc(s.keyId())), "Ed25519. The private key never leaves the server; keep a copy of the public key somewhere else.", null, null));
        b.append("<div style=\"display:flex;gap:8px;flex-wrap:wrap\">")
                .append("<form action=\"").append(PAGE).append("/verify\" method=\"post\">").append(M3.button("filled", "verified", "Verify now", null)).append("</form>")
                .append("<form action=\"").append(PAGE).append("/export\" method=\"post\">").append(M3.button("tonal", "download", "Download export (JSON Lines)", null)).append("</form>")
                .append(s.keyId().isEmpty() ? "" : M3.linkButton("outline", "key", "Download public key", PAGE + "/public-key", "download"))
                .append("</div>");
        html.append(M3.section("verified", "Audit integrity", result == null ? null : M3.chip(result.intact() ? "Intact" : "Broken", result.intact() ? "ok" : "err"), b.toString()));
        String pem = access.publicKeyPem();
        if (!pem.isEmpty()) {
            html.append(M3.section("key", "Public key", null, "<pre style=\"margin:0;padding:12px;border-radius:12px;background:var(--bg);overflow-x:auto;font-size:12px\">"
                    + M3.esc(pem) + "</pre><div style=\"font-size:13px;color:var(--onv)\">The export contains this key and every checkpoint signature. "
                    + "It can be checked offline without the panel (see the documentation).</div>"));
        }
        return html.append("</div>").toString();
    }

    static final List<String> TEXTS = List.of(
            "Audit integrity", "Verify now", "Download export (JSON Lines)", "Download public key", "Public key", "Intact", "Broken",
            "Every entry is covered by a signed checkpoint.", "The audit store is not available right now.");
}
