package dash.security;

import dash.audit.AuditChain;
import dash.audit.AuditChainStore;
import dash.audit.AuditExport;
import dash.audit.AuditKeys;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.PreparedStatement;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicLong;

/**
 * Wave 2 / H3, part 2: the audit hash chain (canonical form, tamper detection for changed, deleted and reordered
 * entries, inserted rows, truncated tails, a missing start), Ed25519 checkpoints (valid, wrong key, forged signature),
 * the SQLite store (upgrade of an old table without rewriting history, genesis, retention marker, checkpoints,
 * restart, tampered rows) and the JSON Lines export (round trip, offline tamper detection).
 */
final class AuditChainTest {
    private static final String EMOJI = new String(Character.toChars(0x1F600));
    private static final char LONE_SURROGATE = (char) 0xD800;
    private static final char REPLACEMENT = (char) 0xFFFD;
    private static final char A_UMLAUT = (char) 0xE4;

    private AuditChainTest() {
    }

    static void run() throws Exception {
        canonical();
        chain();
        signatures();
        keyFile();
        store();
        System.out.println("AuditChainTest: all checks passed");
    }

    private static void canonical() {
        byte[] c = AuditChain.canonical(7, 1000, "Alex", "LOGIN", "line\nbreak " + A_UMLAUT, "127.0.0.1", AuditChain.ZERO);
        String text = new String(c, StandardCharsets.UTF_8);
        check(text.startsWith("dash-audit-v1\n1:7\n4:1000\n4:Alex\n5:LOGIN\n13:line\nbreak " + A_UMLAUT + "\n9:127.0.0.1\n64:"), "canonical layout (UTF-8 byte lengths): " + text);
        // length prefixes make field boundaries unambiguous
        check(!AuditChain.hash(1, 1, "ab", "c", "", "", "").equals(AuditChain.hash(1, 1, "a", "bc", "", "", "")), "field boundaries matter");
        check(AuditChain.hash(1, 1, "a", "b", "c", "d", "e").matches("[0-9a-f]{64}"), "hex hash");
        String vector = AuditChain.hash(1, 1700000000000L, "SYSTEM", AuditChain.GENESIS_ACTION, "Audit hash chain started", "", AuditChain.ZERO);
        check(vector.equals(AuditChain.sha256(("dash-audit-v1\n1:1\n13:1700000000000\n6:SYSTEM\n19:AUDIT_CHAIN_STARTED\n24:Audit hash chain started\n0:\n64:"
                + AuditChain.ZERO + "\n").getBytes(StandardCharsets.UTF_8))), "test vector");
    }

    private static List<AuditChain.Entry> build(int n) {
        List<AuditChain.Entry> out = new ArrayList<>();
        String prev = AuditChain.ZERO;
        for (int i = 1; i <= n; i++) {
            AuditChain.Entry e = AuditChain.seal(i, 1000L * i, i == 1 ? "SYSTEM" : "user" + i, i == 1 ? AuditChain.GENESIS_ACTION : "ACTION_" + i,
                    "detail " + i, "198.51.100." + i, prev);
            out.add(e);
            prev = e.hash();
        }
        return out;
    }

    private static AuditChain.Entry with(AuditChain.Entry e, String details) {
        return new AuditChain.Entry(e.id(), e.timestamp(), e.user(), e.action(), details, e.ip(), e.prev(), e.hash());
    }

    private static void chain() {
        List<AuditChain.Entry> good = build(10);
        AuditChain.Result r = AuditChain.verify(good, List.of(), null);
        check(r.intact() && r.entries() == 10 && r.since() == 1000 && r.summary().startsWith("Chain intact since"), "intact chain: " + r.summary());

        List<AuditChain.Entry> modified = new ArrayList<>(good);
        modified.set(4, with(good.get(4), "detail 5 (edited)"));
        r = AuditChain.verify(modified, List.of(), null);
        check(!r.intact() && r.brokenId() == 5 && r.brokenPosition() == 4 && r.reason().contains("changed"), "modified entry found: " + r.summary());

        List<AuditChain.Entry> rehashed = new ArrayList<>(good);
        AuditChain.Entry e5 = good.get(4);
        rehashed.set(4, AuditChain.seal(e5.id(), e5.timestamp(), e5.user(), e5.action(), "forged", e5.ip(), e5.prev()));
        r = AuditChain.verify(rehashed, List.of(), null);
        check(!r.intact() && r.brokenId() == 6, "modified + rehashed entry breaks the next link: " + r.summary());

        List<AuditChain.Entry> deleted = new ArrayList<>(good);
        deleted.remove(6);
        r = AuditChain.verify(deleted, List.of(), null);
        check(!r.intact() && r.brokenId() == 8 && r.reason().contains("previous"), "deleted entry found: " + r.summary());

        List<AuditChain.Entry> reordered = new ArrayList<>(good);
        reordered.set(2, good.get(3));
        reordered.set(3, good.get(2));
        r = AuditChain.verify(reordered, List.of(), null);
        check(!r.intact() && r.brokenId() == 4, "reordered entries found: " + r.summary());

        List<AuditChain.Entry> headless = new ArrayList<>(good.subList(3, 10));
        r = AuditChain.verify(headless, List.of(), null);
        check(!r.intact() && r.brokenId() == 4 && r.reason().contains("start of the chain"), "deleted start found: " + r.summary());

        List<AuditChain.Entry> inserted = new ArrayList<>(good);
        inserted.add(5, new AuditChain.Entry(55, 5500, "x", "FAKE", "", "", null, null));
        r = AuditChain.verify(inserted, List.of(), null);
        check(!r.intact() && r.reason().contains("without a hash"), "row without hash inside the chain: " + r.summary());

        List<AuditChain.Entry> legacy = new ArrayList<>();
        legacy.add(new AuditChain.Entry(-5, 1, "old", "LOGIN", "", "", null, null));
        legacy.addAll(good);
        r = AuditChain.verify(legacy, List.of(), null);
        check(r.intact() && r.legacy() == 1 && r.entries() == 10, "legacy rows before the chain are counted, not judged");

        List<AuditChain.Entry> secondGenesis = new ArrayList<>(good);
        secondGenesis.add(AuditChain.seal(11, 11000, "SYSTEM", AuditChain.GENESIS_ACTION, "restart", "", AuditChain.ZERO));
        r = AuditChain.verify(secondGenesis, List.of(), null);
        check(!r.intact() && r.brokenId() == 11, "a second genesis inside the chain is a break");

        // start after retention: valid only with a marker naming the last removed hash
        List<AuditChain.Entry> pruned = new ArrayList<>(good.subList(5, 10));
        r = AuditChain.verify(pruned, List.of(), null);
        check(!r.intact(), "pruned start without marker");
        String prev = good.get(9).hash();
        pruned.add(AuditChain.seal(11, 11000, "SYSTEM", AuditChain.RETENTION_ACTION, AuditChain.retentionDetail(5, 5, good.get(4).hash()), "", prev));
        r = AuditChain.verify(pruned, List.of(), null);
        check(r.intact() && r.since() == 6000, "retention marker vouches for the new start: " + r.summary());
        check(AuditChain.verify(List.of(), List.of(), null).summary().contains("not started"), "empty");
    }

    private static AuditChain.Checkpoint cp(AuditKeys keys, AuditChain.Entry e, long created) {
        return new AuditChain.Checkpoint(e.id(), e.hash(), created, keys.keyId(),
                keys.sign(AuditChain.checkpointPayload(e.id(), e.hash(), created)));
    }

    private static void signatures() {
        AuditKeys keys = AuditKeys.generate();
        AuditKeys other = AuditKeys.generate();
        byte[] payload = "hello".getBytes(StandardCharsets.UTF_8);
        String sig = keys.sign(payload);
        check(AuditKeys.verify(keys.publicKey(), payload, sig), "Ed25519 signature verifies");
        check(!AuditKeys.verify(other.publicKey(), payload, sig), "wrong key rejected");
        check(!AuditKeys.verify(keys.publicKey(), "hellO".getBytes(StandardCharsets.UTF_8), sig), "changed payload rejected");
        check(!AuditKeys.verify(keys.publicKey(), payload, "AAAA") && !AuditKeys.verify(keys.publicKey(), payload, "!!notbase64"), "garbage signature rejected");
        check(keys.keyId().matches("[0-9a-f]{16}") && !keys.keyId().equals(other.keyId()), "key ids");
        check(AuditKeys.keyId(AuditKeys.publicKeyFromBase64(keys.publicKeyBase64())).equals(keys.keyId()), "public key round trip");
        check(keys.publicKeyPem().startsWith("-----BEGIN PUBLIC KEY-----\n") && keys.publicKeyPem().endsWith("-----END PUBLIC KEY-----\n"), "PEM");

        List<AuditChain.Entry> good = build(10);
        List<AuditChain.Checkpoint> cps = List.of(cp(keys, good.get(4), 5555), cp(keys, good.get(9), 9999));
        AuditChain.Result r = AuditChain.verify(good, cps, keys.publicKey());
        check(r.intact() && r.checkpointsValid() == 2 && r.lastSignedId() == 10 && r.unsignedTail() == 0, "valid checkpoints: " + r);
        r = AuditChain.verify(good, cps, other.publicKey());
        check(r.intact() && r.checkpointsValid() == 0 && r.checkpointsOtherKey() == 2, "checkpoints of another key are not counted as valid");
        AuditChain.Checkpoint forged = new AuditChain.Checkpoint(10, good.get(9).hash(), 9999, keys.keyId(), other.sign(AuditChain.checkpointPayload(10, good.get(9).hash(), 9999)));
        r = AuditChain.verify(good, List.of(forged), keys.publicKey());
        check(!r.intact() && r.reason().contains("signature"), "forged checkpoint signature found");
        // rewriting the tail: new hashes from entry 6 on, consistent chain, but the signed checkpoint at #10 disagrees
        List<AuditChain.Entry> rewritten = new ArrayList<>(good.subList(0, 5));
        String prev = good.get(4).hash();
        for (int i = 6; i <= 10; i++) {
            AuditChain.Entry e = AuditChain.seal(i, 1000L * i, "user" + i, "ACTION_" + i, i == 7 ? "rewritten" : "detail " + i, "198.51.100." + i, prev);
            rewritten.add(e);
            prev = e.hash();
        }
        r = AuditChain.verify(rewritten, cps, keys.publicKey());
        check(!r.intact() && r.brokenId() == 10 && r.reason().contains("checkpoint"), "rewritten tail caught by the signed checkpoint: " + r.summary());
        r = AuditChain.verify(good.subList(0, 8), cps, keys.publicKey());
        check(!r.intact() && r.reason().contains("after #8"), "truncated tail caught: " + r.summary());
        r = AuditChain.verify(good, List.of(cp(keys, good.get(4), 5555)), keys.publicKey());
        check(r.intact() && r.unsignedTail() == 5, "unsigned tail counted");
    }

    private static void keyFile() throws Exception {
        Path dir = Files.createTempDirectory("dash-audit-key");
        try {
            Path file = dir.resolve(AuditKeys.FILE_NAME);
            AuditKeys a = AuditKeys.loadOrCreate(file);
            AuditKeys b = AuditKeys.loadOrCreate(file);
            check(a.keyId().equals(b.keyId()), "key survives a restart");
            String content = Files.readString(file);
            check(content.startsWith("dash-audit-signing-key v1") && content.contains("private "), "file format");
            check(!Files.exists(dir.resolve(AuditKeys.FILE_NAME + ".tmp")), "no temp file left");
            Files.writeString(file, "garbage");
            try {
                AuditKeys.loadOrCreate(file);
                throw new AssertionError("AuditChainTest: damaged key loaded");
            } catch (java.io.IOException expected) {
                check(Files.readString(file).equals("garbage"), "a damaged key file is never replaced");
            }
        } finally {
            deleteTree(dir);
        }
    }

    private static void store() throws Exception {
        Path dir = Files.createTempDirectory("dash-audit-store");
        Path db = dir.resolve("audit.db");
        AtomicLong clock = new AtomicLong(1_000_000L);
        List<String> warnings = new ArrayList<>();
        try {
            // an old installation: table without hash columns, two rows
            try (Connection c = DriverManager.getConnection("jdbc:sqlite:" + db.toAbsolutePath())) {
                try (Statement st = c.createStatement()) {
                    st.execute("CREATE TABLE audit_log (id INTEGER PRIMARY KEY AUTOINCREMENT, timestamp INTEGER NOT NULL, username TEXT NOT NULL, "
                            + "action TEXT NOT NULL, details TEXT, ip_address TEXT)");
                    st.execute("INSERT INTO audit_log (timestamp, username, action, details, ip_address) VALUES (10, 'Alex', 'LOGIN', 'old one', '1.2.3.4')");
                    st.execute("INSERT INTO audit_log (timestamp, username, action, details, ip_address) VALUES (20, 'Alex', 'LOGOUT', 'old two', '1.2.3.4')");
                }
            }
            String keyId;
            try (Connection c = DriverManager.getConnection("jdbc:sqlite:" + db.toAbsolutePath())) {
                AuditChainStore s = new AuditChainStore(c, dir, warnings::add, clock::get);
                keyId = s.status().keyId();
                check(!keyId.isEmpty() && s.status().keyProblem().isEmpty(), "key created in the data folder");
                check(s.status().legacyEntries() == 2 && s.status().entries() == 1, "old rows kept, genesis written: " + s.status());
                try (Statement st = c.createStatement(); var rs = st.executeQuery("SELECT details FROM audit_log WHERE id = 1")) {
                    check(rs.next() && rs.getString(1).equals("old one"), "history not rewritten");
                }
                for (int i = 0; i < 20; i++) {
                    clock.addAndGet(1000);
                    s.append(clock.get(), "Alex", "ACTION", "entry " + i + " " + EMOJI + " bad" + LONE_SURROGATE, "198.51.100.1");
                }
                AuditChain.Result r = s.verify();
                check(r.intact() && r.entries() == 21 && r.legacy() == 2 && r.summary().contains("Chain intact since"), "stored chain intact: " + r.summary());
                check(s.checkpoint() && !s.checkpoint(), "checkpoint written once while nothing new");
                r = s.verify();
                check(r.intact() && r.checkpointsValid() == 1 && r.unsignedTail() == 0, "checkpoint verified");
                s.append(clock.addAndGet(1000), "Alex", "MORE", "after checkpoint", "");
                check(s.verify().unsignedTail() == 1, "new entry is unsigned until the next checkpoint");

                // export round trip and offline tamper detection
                StringBuilder out = new StringBuilder();
                int n = s.export(out);
                check(n == 24, "export rows (legacy + chained): " + n);
                String export = out.toString();
                String[] lines = export.split("\n");
                check(lines[0].contains("\"type\":\"header\"") && lines[0].contains(keyId) && lines[lines.length - 1].contains("\"type\":\"export\""), "header and export statement");
                AuditExport.Parsed parsed = AuditExport.parse(export);
                r = parsed.verify(null);
                check(r.intact() && r.checkpointsValid() == 2 && r.unsignedTail() == 0, "export verifies offline incl. the export signature: " + r);
                check(!AuditExport.parse(export.replace("entry 7 ", "entry 8 ")).verify(null).intact(), "export: modified line detected");
                List<String> list = new ArrayList<>(List.of(lines));
                list.remove(10);
                check(!AuditExport.parse(String.join("\n", list)).verify(null).intact(), "export: deleted line detected");
                list = new ArrayList<>(List.of(lines));
                String tmp = list.get(8);
                list.set(8, list.get(9));
                list.set(9, tmp);
                check(!AuditExport.parse(String.join("\n", list)).verify(null).intact(), "export: reordered lines detected");
                list = new ArrayList<>(List.of(lines).subList(0, lines.length - 4));
                list.add(lines[lines.length - 1]);
                check(!AuditExport.parse(String.join("\n", list)).verify(null).intact(), "export: cut tail detected by the export signature");
                AuditChain.Result foreign = parsed.verify(AuditKeys.generate().publicKey());
                check(foreign.checkpointsValid() == 0, "with a key kept elsewhere the file's signatures are not accepted");
                try {
                    AuditExport.parse("{not json");
                    throw new AssertionError("AuditChainTest: bad export parsed");
                } catch (IllegalArgumentException expected) {
                    // ok
                }

                // tampering in the database
                try (Statement st = c.createStatement()) {
                    st.execute("UPDATE audit_log SET details = 'edited' WHERE id = 10");
                }
                r = s.verify();
                check(!r.intact() && r.brokenId() == 10, "edited row detected: " + r.summary());
                try (PreparedStatement ps = c.prepareStatement("UPDATE audit_log SET details = ? WHERE id = 10")) {
                    ps.setString(1, "entry 6 " + EMOJI + " bad" + REPLACEMENT);
                    ps.executeUpdate();
                }
                r = s.verify();
                check(r.intact(), "restored row is intact again (a lone surrogate is stored as U+FFFD): " + r.summary());
                try (Statement st = c.createStatement()) {
                    st.execute("DELETE FROM audit_log WHERE id = 12");
                }
                r = s.verify();
                check(!r.intact() && r.brokenId() == 13, "deleted row detected: " + r.summary());
            }
            // restart: the chain continues from the stored head (and is still broken where it was)
            try (Connection c = DriverManager.getConnection("jdbc:sqlite:" + db.toAbsolutePath())) {
                AuditChainStore s = new AuditChainStore(c, dir, warnings::add, clock::get);
                check(s.status().keyId().equals(keyId), "same key after restart");
                check(s.status().entries() == 21, "no second genesis after restart: " + s.status());
                check(!s.verify().intact(), "still broken after restart");
            }
            // a fresh database: retention keeps the remaining chain verifiable
            Path db2 = dir.resolve("audit2.db");
            try (Connection c = DriverManager.getConnection("jdbc:sqlite:" + db2.toAbsolutePath())) {
                AuditChainStore s = new AuditChainStore(c, dir, warnings::add, clock::get);
                for (int i = 0; i < 10; i++) {
                    s.append(clock.addAndGet(1000), "u", "A", "x" + i, "");
                }
                s.checkpoint();
                long cutoff = clock.get() - 4500;
                int removed = s.prune(cutoff);
                AuditChain.Result r = s.verify();
                check(removed == 6 && r.intact() && r.entries() == 6 && r.checkpointsValid() == 1, "retention: removed " + removed + ", remaining chain intact: " + r.summary());
                try (Statement st = c.createStatement()) {
                    st.execute("DELETE FROM audit_log WHERE id = (SELECT MIN(id) FROM audit_log)");
                }
                check(!s.verify().intact(), "deleting the new start is still detected");
                check(s.prune(clock.get() + 10_000) >= 0, "pruning everything keeps the newest entry");
                try (PreparedStatement ps = c.prepareStatement("SELECT COUNT(*) FROM audit_log"); var rs = ps.executeQuery()) {
                    check(rs.next() && rs.getLong(1) >= 1, "head kept");
                }
            }
            // no key: chain still works, checkpoints off, problem reported
            Path db3 = dir.resolve("audit3.db");
            try (Connection c = DriverManager.getConnection("jdbc:sqlite:" + db3.toAbsolutePath())) {
                AuditChainStore s = new AuditChainStore(c, null, warnings::add, clock::get);
                s.append(clock.addAndGet(1), "u", "A", "x", "");
                check(!s.checkpoint() && !s.status().keyProblem().isEmpty() && s.verify().intact() && s.publicKeyPem().isEmpty(), "without a key");
            }
        } finally {
            deleteTree(dir);
        }
    }

    private static void deleteTree(Path dir) {
        try (var walk = Files.walk(dir)) {
            walk.sorted(java.util.Comparator.reverseOrder()).forEach(p -> {
                try {
                    Files.deleteIfExists(p);
                } catch (Exception ignored) {
                }
            });
        } catch (Exception ignored) {
        }
    }

    private static void check(boolean condition, String message) {
        if (!condition) {
            throw new AssertionError("AuditChainTest: " + message);
        }
    }
}
