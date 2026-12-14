package dash.audit;

import dash.feature.FeatureResponse;
import dash.mfa.MiniJson;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.security.PublicKey;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/**
 * JSON Lines export of the audit chain: a {@code header} line (format, export time, public key, key id), one line per
 * entry ({@code entry}, or {@code legacy} for rows from before the chain), the stored {@code checkpoint} lines, and a
 * final {@code export} line, a checkpoint signed at export time over the last entry so the whole file is covered by a
 * signature. {@link #parse} reads such a file back (tests and the offline description in the docs).
 *
 * <p>Platform free; identical in Dash, ForgeDash and FabricDash.</p>
 */
public final class AuditExport {
    public static final String FORMAT = "dash-audit-export-v1";

    private AuditExport() {
    }

    /** Writes the header line. */
    public static void header(Appendable out, long exported, AuditKeys keys, int entries, int legacy) {
        line(out, "{\"type\":\"header\",\"format\":\"" + FORMAT + "\",\"exported\":" + exported
                + ",\"canonical\":" + FeatureResponse.quote("sha256(\"dash-audit-v1\\n\" + for id,timestamp,user,action,details,ip,prev: utf8len \":\" value \"\\n\")")
                + ",\"checkpointPayload\":" + FeatureResponse.quote("\"dash-audit-checkpoint-v1\\n\" + entryId \"\\n\" + entryHash \"\\n\" + created \"\\n\"")
                + ",\"publicKey\":" + FeatureResponse.quote(keys == null ? "" : keys.publicKeyBase64())
                + ",\"keyId\":" + FeatureResponse.quote(keys == null ? "" : keys.keyId())
                + ",\"entries\":" + entries + ",\"legacyEntries\":" + legacy + "}");
    }

    public static void entry(Appendable out, AuditChain.Entry e) {
        StringBuilder b = new StringBuilder(160 + e.details().length());
        b.append("{\"type\":\"").append(e.chained() ? "entry" : "legacy").append("\",\"id\":").append(e.id())
                .append(",\"timestamp\":").append(e.timestamp())
                .append(",\"user\":").append(FeatureResponse.quote(e.user()))
                .append(",\"action\":").append(FeatureResponse.quote(e.action()))
                .append(",\"details\":").append(FeatureResponse.quote(e.details()))
                .append(",\"ip\":").append(FeatureResponse.quote(e.ip()));
        if (e.chained()) {
            b.append(",\"prev\":\"").append(e.prev()).append("\",\"hash\":\"").append(e.hash()).append('"');
        }
        line(out, b.append('}').toString());
    }

    public static void checkpoint(Appendable out, AuditChain.Checkpoint cp, boolean export) {
        line(out, "{\"type\":\"" + (export ? "export" : "checkpoint") + "\",\"entryId\":" + cp.entryId() + ",\"entryHash\":\"" + cp.entryHash()
                + "\",\"created\":" + cp.created() + ",\"keyId\":" + FeatureResponse.quote(cp.keyId())
                + ",\"signature\":" + FeatureResponse.quote(cp.signature()) + "}");
    }

    private static void line(Appendable out, String text) {
        try {
            out.append(text).append('\n');
        } catch (IOException ex) {
            throw new UncheckedIOException(ex);
        }
    }

    /** A parsed export. */
    public record Parsed(String publicKey, String keyId, List<AuditChain.Entry> entries, List<AuditChain.Checkpoint> checkpoints) {
        /** Verifies with the public key in the file, or with {@code trusted} when given (a key kept elsewhere). */
        public AuditChain.Result verify(PublicKey trusted) {
            PublicKey key = trusted != null ? trusted : publicKey.isEmpty() ? null : AuditKeys.publicKeyFromBase64(publicKey);
            return AuditChain.verify(entries, checkpoints, key);
        }
    }

    /** Reads an export; throws {@link IllegalArgumentException} for a line that is not valid. */
    public static Parsed parse(String text) {
        String publicKey = "";
        String keyId = "";
        List<AuditChain.Entry> entries = new ArrayList<>();
        List<AuditChain.Checkpoint> checkpoints = new ArrayList<>();
        int n = 0;
        for (String line : text.split("\n")) {
            n++;
            if (line.isBlank()) {
                continue;
            }
            Map<String, Object> o;
            try {
                o = MiniJson.parseObject(line.trim());
            } catch (IllegalArgumentException ex) {
                throw new IllegalArgumentException("line " + n + " is not valid JSON");
            }
            String type = MiniJson.string(o, "type");
            if ("header".equals(type)) {
                publicKey = str(o, "publicKey");
                keyId = str(o, "keyId");
            } else if ("entry".equals(type) || "legacy".equals(type)) {
                boolean chained = "entry".equals(type);
                entries.add(new AuditChain.Entry(num(o, "id"), num(o, "timestamp"), str(o, "user"), str(o, "action"), str(o, "details"),
                        str(o, "ip"), chained ? str(o, "prev") : null, chained ? str(o, "hash") : null));
            } else if ("checkpoint".equals(type) || "export".equals(type)) {
                checkpoints.add(new AuditChain.Checkpoint(num(o, "entryId"), str(o, "entryHash"), num(o, "created"), str(o, "keyId"), str(o, "signature")));
            } else {
                throw new IllegalArgumentException("line " + n + " has an unknown type");
            }
        }
        return new Parsed(publicKey, keyId, entries, checkpoints);
    }

    private static String str(Map<String, Object> o, String key) {
        String v = MiniJson.string(o, key);
        return v == null ? "" : v;
    }

    private static long num(Map<String, Object> o, String key) {
        return o.get(key) instanceof Number number ? number.longValue() : -1L;
    }
}
