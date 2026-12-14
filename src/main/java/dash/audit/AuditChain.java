package dash.audit;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.PublicKey;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Tamper evidence for the audit log. Every entry stores the SHA-256 hash of the previous entry ({@code prev}) and its own
 * hash over a canonical serialization ({@link #canonical}); periodic checkpoints sign "entry #n has hash h" with the
 * panel's Ed25519 key ({@link AuditKeys}). Changing, deleting or reordering an entry breaks the chain at that point;
 * rewriting the whole tail with new hashes is caught by the next signed checkpoint.
 *
 * <p>Canonical form (version 1), also documented for offline verifiers: the UTF-8 bytes of {@code "dash-audit-v1\n"},
 * then for each field in the order id, timestamp (epoch milliseconds), user, action, details, ip, prev: the decimal
 * byte length of the field's UTF-8 value, a colon, the value, a new line. Checkpoint payload:
 * {@code "dash-audit-checkpoint-v1\n" + entryId + "\n" + entryHash + "\n" + created + "\n"} (UTF-8).</p>
 *
 * <p>Entries written before the chain existed have no hash ("legacy"); the chain begins with a genesis entry
 * ({@value #GENESIS_ACTION}, previous hash = 64 zeros). History is never rewritten. When the retention job removes old
 * entries it first writes a {@value #RETENTION_ACTION} entry naming the hash of the last removed entry, so the remaining
 * chain still has a verifiable start.</p>
 *
 * <p>Platform free; identical in Dash, ForgeDash and FabricDash.</p>
 */
public final class AuditChain {
    public static final String ZERO = "0".repeat(64);
    public static final String GENESIS_ACTION = "AUDIT_CHAIN_STARTED";
    public static final String RETENTION_ACTION = "AUDIT_RETENTION";
    static final Pattern THROUGH_HASH = Pattern.compile("through_hash=([0-9a-f]{64})");
    private static final Pattern HEX64 = Pattern.compile("[0-9a-f]{64}");

    private AuditChain() {
    }

    /** One audit row. {@code prev} and {@code hash} are null for legacy rows written before the chain existed. */
    public record Entry(long id, long timestamp, String user, String action, String details, String ip, String prev, String hash) {
        public Entry {
            user = user == null ? "" : user;
            action = action == null ? "" : action;
            details = details == null ? "" : details;
            ip = ip == null ? "" : ip;
        }

        public boolean chained() {
            return hash != null && !hash.isEmpty();
        }
    }

    /** A signed statement "entry {@code entryId} has hash {@code entryHash}" made at {@code created}. */
    public record Checkpoint(long entryId, String entryHash, long created, String keyId, String signature) {
    }

    // ------------------------------------------------------------------ hashing

    public static byte[] canonical(long id, long timestamp, String user, String action, String details, String ip, String prev) {
        StringBuilder out = new StringBuilder(128 + (details == null ? 0 : details.length()));
        out.append("dash-audit-v1\n");
        for (String field : new String[] {Long.toString(id), Long.toString(timestamp), user, action, details, ip, prev}) {
            String value = field == null ? "" : field;
            out.append(value.getBytes(StandardCharsets.UTF_8).length).append(':').append(value).append('\n');
        }
        return out.toString().getBytes(StandardCharsets.UTF_8);
    }

    public static String hash(long id, long timestamp, String user, String action, String details, String ip, String prev) {
        return sha256(canonical(id, timestamp, user, action, details, ip, prev));
    }

    public static String hashOf(Entry e) {
        return hash(e.id(), e.timestamp(), e.user(), e.action(), e.details(), e.ip(), e.prev());
    }

    /** The entry with its hash filled in. */
    public static Entry seal(long id, long timestamp, String user, String action, String details, String ip, String prev) {
        Entry draft = new Entry(id, timestamp, user, action, details, ip, prev, null);
        return new Entry(id, timestamp, draft.user(), draft.action(), draft.details(), draft.ip(), prev, hashOf(draft));
    }

    public static byte[] checkpointPayload(long entryId, String entryHash, long created) {
        return ("dash-audit-checkpoint-v1\n" + entryId + "\n" + entryHash + "\n" + created + "\n").getBytes(StandardCharsets.UTF_8);
    }

    public static String sha256(byte[] data) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(data));
        } catch (Exception ex) {
            throw new IllegalStateException("SHA-256 unavailable", ex);
        }
    }

    /** The detail text of a retention marker (what the verifier looks for). */
    public static String retentionDetail(int removed, long throughId, String throughHash) {
        return "removed=" + removed + " through_id=" + throughId + " through_hash=" + throughHash;
    }

    // ------------------------------------------------------------------ verification

    /** Outcome of a verification. {@code since}: time of the first chained entry; {@code brokenPosition}: 0-based in the chain. */
    public record Result(boolean intact, boolean started, long since, long firstId, long lastId, int entries, int legacy,
            int checkpointsValid, int checkpointsOtherKey, long lastSignedId, long lastSignedTime, int unsignedTail,
            long brokenId, int brokenPosition, String reason) {

        /** One English sentence for the panel and the console. */
        public String summary() {
            if (!started) {
                return "The audit chain has not started yet.";
            }
            if (!intact) {
                return "Chain broken at entry #" + brokenId + " (position " + (brokenPosition + 1) + " of the chain): " + reason;
            }
            return "Chain intact since " + java.time.format.DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm 'UTC'")
                    .withZone(java.time.ZoneOffset.UTC).format(java.time.Instant.ofEpochMilli(since))
                    + " (" + entries + " entries, " + checkpointsValid + " signed checkpoint" + (checkpointsValid == 1 ? "" : "s") + ").";
        }
    }

    /**
     * Checks entries in id order, one at a time (the audit table can be large). Feed every row with {@link #accept}
     * (it returns false once the chain is broken, further rows are ignored), then call {@link #finish}.
     */
    public static final class Verifier {
        private final Map<Long, List<Checkpoint>> checkpoints = new HashMap<>();
        private final PublicKey key;
        private final String keyId;
        private final Set<String> retentionHashes = new HashSet<>();
        private final Set<Long> seenCheckpointIds = new HashSet<>();
        private int legacy;
        private int chained;
        private long firstId = -1;
        private long since;
        private long lastId = -1;
        private String lastHash;
        private String firstPrev;
        private boolean genesisStart;
        private int valid;
        private int otherKey;
        private long lastSignedId = -1;
        private long lastSignedTime;
        private int sinceSigned;
        private long brokenId = -1;
        private int brokenPosition = -1;
        private String reason = "";

        /** {@code key} may be null (no signature checks, every checkpoint counts as "other key"). */
        public Verifier(List<Checkpoint> checkpointList, PublicKey key) {
            this.key = key;
            this.keyId = key == null ? "" : AuditKeys.keyId(key);
            for (Checkpoint cp : checkpointList == null ? List.<Checkpoint>of() : checkpointList) {
                checkpoints.computeIfAbsent(cp.entryId(), k -> new ArrayList<>()).add(cp);
            }
        }

        public boolean broken() {
            return brokenId >= 0;
        }

        public boolean accept(Entry e) {
            if (broken()) {
                return false;
            }
            if (!e.chained()) {
                if (chained == 0) {
                    legacy++;
                    return true;
                }
                return fail(e.id(), "an entry without a hash inside the chain (inserted around the chain)");
            }
            if (lastId >= 0 && e.id() <= lastId) {
                return fail(e.id(), "entries are out of order (id " + e.id() + " after " + lastId + ")");
            }
            if (!HEX64.matcher(e.hash()).matches() || e.prev() == null || !HEX64.matcher(e.prev()).matches()) {
                return fail(e.id(), "the stored hash is malformed");
            }
            if (!hashOf(e).equals(e.hash())) {
                return fail(e.id(), "the entry was changed after it was written (hash mismatch)");
            }
            if (chained == 0) {
                firstId = e.id();
                since = e.timestamp();
                genesisStart = e.prev().equals(ZERO) && GENESIS_ACTION.equals(e.action());
                firstPrev = e.prev();
            } else if (!e.prev().equals(lastHash)) {
                return fail(e.id(), "the previous entry is missing, was changed or the order was changed (previous hash does not match)");
            }
            if (RETENTION_ACTION.equals(e.action())) {
                Matcher m = THROUGH_HASH.matcher(e.details());
                if (m.find()) {
                    retentionHashes.add(m.group(1));
                }
            }
            chained++;
            lastId = e.id();
            lastHash = e.hash();
            sinceSigned++;
            List<Checkpoint> cps = checkpoints.get(e.id());
            if (cps != null) {
                seenCheckpointIds.add(e.id());
                for (Checkpoint cp : cps) {
                    if (!e.hash().equals(cp.entryHash())) {
                        return fail(e.id(), "a signed checkpoint names a different hash for this entry");
                    }
                    if (key == null || !keyId.equals(cp.keyId())) {
                        otherKey++;
                        continue;
                    }
                    if (!AuditKeys.verify(key, checkpointPayload(cp.entryId(), cp.entryHash(), cp.created()), cp.signature())) {
                        return fail(e.id(), "the signature of the checkpoint for this entry is not valid");
                    }
                    valid++;
                    lastSignedId = e.id();
                    lastSignedTime = Math.max(lastSignedTime, cp.created());
                    sinceSigned = 0;
                }
            }
            return true;
        }

        private boolean fail(long id, String why) {
            brokenId = id;
            brokenPosition = chained;
            reason = why;
            return false;
        }

        public Result finish() {
            if (!broken() && chained > 0) {
                if (!genesisStart && !retentionHashes.contains(firstPrev)) {
                    brokenId = firstId;
                    brokenPosition = 0;
                    reason = "the start of the chain is missing (entries before it were deleted)";
                } else {
                    for (Map.Entry<Long, List<Checkpoint>> e : checkpoints.entrySet()) {
                        long id = e.getKey();
                        if (id < firstId || seenCheckpointIds.contains(id)) {
                            continue;
                        }
                        brokenId = id;
                        brokenPosition = chained;
                        reason = id > lastId ? "entries after #" + lastId + " are missing (a signed checkpoint covers #" + id + ")"
                                : "entry #" + id + " is missing (a signed checkpoint covers it)";
                        break;
                    }
                }
            } else if (!broken() && chained == 0) {
                for (Checkpoint cp : checkpoints.values().stream().flatMap(List::stream).toList()) {
                    brokenId = cp.entryId();
                    brokenPosition = 0;
                    reason = "all chained entries are missing (a signed checkpoint covers #" + cp.entryId() + ")";
                    break;
                }
            }
            return new Result(!broken(), chained > 0 || broken(), since, firstId, lastId, chained, legacy, valid, otherKey,
                    lastSignedId, lastSignedTime, broken() ? 0 : sinceSigned, brokenId, brokenPosition, reason);
        }
    }

    /** Verifies a complete list (tests, exports). */
    public static Result verify(List<Entry> entries, List<Checkpoint> checkpointList, PublicKey key) {
        Verifier v = new Verifier(checkpointList, key);
        for (Entry e : entries) {
            if (!v.accept(e)) {
                break;
            }
        }
        return v.finish();
    }
}
