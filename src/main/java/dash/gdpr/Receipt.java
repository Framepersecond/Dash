package dash.gdpr;

import dash.audit.AuditKeys;
import dash.mcp.McpJson;

import java.nio.charset.StandardCharsets;
import java.security.PublicKey;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * The deletion receipt: a JSON document that says which stores were touched and how many rows were deleted, anonymised or
 * kept, for which pseudonym, by whom, when and why. It contains no name and no content. When the audit signing key exists the
 * receipt is signed with it (Ed25519 over the {@code payload} text), so the receipt can be checked later with the public key
 * of the audit chain. Platform free.
 */
public final class Receipt {
    public static final String FORMAT = "dash-gdpr-receipt-v1";

    private Receipt() {
    }

    /** The receipt as a JSON file. {@code keys} may be null (unsigned). */
    public static String create(String id, long time, String pseudonym, String actor, String reason, ErasePlan done, AuditKeys keys) {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("id", id);
        body.put("time", time);
        body.put("subject", pseudonym);
        body.put("requestedBy", actor);
        body.put("reason", reason);
        List<Object> stores = new ArrayList<>();
        for (ErasePlan.ProviderPlan p : done.providers()) {
            Map<String, Object> store = new LinkedHashMap<>();
            store.put("id", p.id());
            store.put("title", p.title());
            List<Object> steps = new ArrayList<>();
            for (GdprProvider.Step s : p.steps()) {
                Map<String, Object> step = new LinkedHashMap<>();
                step.put("table", s.table());
                step.put("mode", s.mode().name().toLowerCase(java.util.Locale.ROOT));
                step.put("rows", s.rows());
                if (!s.note().isEmpty()) {
                    step.put("note", s.note());
                }
                steps.add(step);
            }
            store.put("steps", steps);
            if (!p.error().isEmpty()) {
                store.put("error", p.error());
            }
            stores.add(store);
        }
        body.put("stores", stores);
        Map<String, Object> totals = new LinkedHashMap<>();
        totals.put("deleted", done.deleted());
        totals.put("anonymised", done.anonymised());
        totals.put("kept", done.kept());
        body.put("totals", totals);
        body.put("auditLog", "Audit entries were not changed (the log is a tamper-evident chain); the displayed log shows the pseudonym instead of the identifiers.");
        String payload = McpJson.write(body);

        Map<String, Object> file = new LinkedHashMap<>();
        file.put("format", FORMAT);
        file.put("payload", payload);
        if (keys != null) {
            file.put("signed", Boolean.TRUE);
            file.put("algorithm", "Ed25519");
            file.put("keyId", keys.keyId());
            file.put("publicKey", keys.publicKeyBase64());
            file.put("signature", keys.sign(signedBytes(payload)));
        } else {
            file.put("signed", Boolean.FALSE);
            file.put("note", "No audit signing key was available, so this receipt is not signed.");
        }
        return McpJson.write(file);
    }

    static byte[] signedBytes(String payload) {
        return (FORMAT + "\n" + payload).getBytes(StandardCharsets.UTF_8);
    }

    public enum Verdict { VALID, UNSIGNED, INVALID }

    /** Checks the signature of a receipt file against {@code trustedKey}, or against the key inside the file when it is null. */
    public static Verdict verify(String receiptJson, PublicKey trustedKey) {
        try {
            Map<String, Object> file = McpJson.parseObject(receiptJson);
            if (!FORMAT.equals(file.get("format")) || !(file.get("payload") instanceof String payload)) {
                return Verdict.INVALID;
            }
            if (!Boolean.TRUE.equals(file.get("signed"))) {
                return Verdict.UNSIGNED;
            }
            PublicKey key = trustedKey != null ? trustedKey : AuditKeys.publicKeyFromBase64(String.valueOf(file.get("publicKey")));
            return AuditKeys.verify(key, signedBytes(payload), String.valueOf(file.get("signature"))) ? Verdict.VALID : Verdict.INVALID;
        } catch (RuntimeException ex) {
            return Verdict.INVALID;
        }
    }
}
