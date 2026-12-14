package dash.audit;

import java.nio.file.Path;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.List;
import java.util.function.Consumer;
import java.util.function.LongSupplier;

/**
 * The hash-chained audit table on a JDBC (SQLite) connection: schema upgrade, chained inserts, retention with a
 * marker, signed checkpoints, verification and export. All writes go through one lock, and every insert is a single
 * statement with an explicit id, so an entry is never visible without its hash. Reads that must see a consistent chain
 * (verify, export) stop at the last id written under the lock.
 *
 * <p>Platform free; identical in Dash, ForgeDash and FabricDash.</p>
 */
public final class AuditChainStore implements AuditChainAccess {
    private static final String COLUMNS = "id, timestamp, username, action, details, ip_address, prev_hash, entry_hash";

    private final Connection connection;
    private final Consumer<String> warn;
    private final LongSupplier clock;
    private final Object lock = new Object();
    private AuditKeys keys;
    private String keyProblem = "";
    private long nextId = 1;
    private long lastId = -1;
    private String lastHash;

    /**
     * Upgrades the schema (adds {@code prev_hash}/{@code entry_hash}, the checkpoint table), loads or creates the
     * signing key in {@code dataDir} and starts the chain with a genesis entry when it has not started yet. Existing
     * rows are left exactly as they are.
     */
    public AuditChainStore(Connection connection, Path dataDir, Consumer<String> warn, LongSupplier clock) throws SQLException {
        this.connection = connection;
        this.warn = warn == null ? m -> { } : warn;
        this.clock = clock == null ? System::currentTimeMillis : clock;
        try (Statement st = connection.createStatement()) {
            st.execute("CREATE TABLE IF NOT EXISTS audit_log (id INTEGER PRIMARY KEY AUTOINCREMENT, timestamp INTEGER NOT NULL, "
                    + "username TEXT NOT NULL, action TEXT NOT NULL, details TEXT, ip_address TEXT)");
            if (!hasColumn("prev_hash")) {
                st.execute("ALTER TABLE audit_log ADD COLUMN prev_hash TEXT");
            }
            if (!hasColumn("entry_hash")) {
                st.execute("ALTER TABLE audit_log ADD COLUMN entry_hash TEXT");
            }
            st.execute("CREATE TABLE IF NOT EXISTS audit_checkpoint (id INTEGER PRIMARY KEY AUTOINCREMENT, entry_id INTEGER NOT NULL, "
                    + "entry_hash TEXT NOT NULL, created INTEGER NOT NULL, key_id TEXT NOT NULL, signature TEXT NOT NULL)");
        }
        if (dataDir != null) {
            try {
                keys = AuditKeys.loadOrCreate(dataDir.resolve(AuditKeys.FILE_NAME));
            } catch (Exception ex) {
                keys = null;
                keyProblem = "The signing key " + AuditKeys.FILE_NAME + " cannot be used (" + ex.getMessage()
                        + "). Checkpoints are not signed until the file is fixed or removed.";
                this.warn.accept("Audit signing key unavailable: " + ex.getMessage());
            }
        } else {
            keyProblem = "No signing key configured.";
        }
        synchronized (lock) {
            loadHead();
            if (lastHash == null) {
                long legacy = scalar("SELECT COUNT(*) FROM audit_log");
                appendLocked(this.clock.getAsLong(), "SYSTEM", AuditChain.GENESIS_ACTION,
                        "Audit hash chain started" + (legacy > 0 ? "; the " + legacy + " earlier entries are kept unchanged but are not part of the chain" : ""),
                        "", AuditChain.ZERO);
            }
        }
    }

    /** For tests: a store with a given key (null = no signing). */
    public AuditChainStore withKeys(AuditKeys testKeys) {
        synchronized (lock) {
            this.keys = testKeys;
            this.keyProblem = testKeys == null ? "No signing key configured." : "";
        }
        return this;
    }

    private boolean hasColumn(String name) throws SQLException {
        try (Statement st = connection.createStatement(); ResultSet rs = st.executeQuery("PRAGMA table_info(audit_log)")) {
            while (rs.next()) {
                if (name.equalsIgnoreCase(rs.getString("name"))) {
                    return true;
                }
            }
        }
        return false;
    }

    private void loadHead() throws SQLException {
        long maxId = scalar("SELECT COALESCE(MAX(id), 0) FROM audit_log");
        long seq = 0;
        try {
            seq = scalar("SELECT COALESCE(MAX(seq), 0) FROM sqlite_sequence WHERE name = 'audit_log'");
        } catch (SQLException ignored) {
            // no sqlite_sequence yet (empty database)
        }
        nextId = Math.max(maxId, seq) + 1;
        lastHash = null;
        lastId = -1;
        try (Statement st = connection.createStatement();
             ResultSet rs = st.executeQuery("SELECT id, entry_hash FROM audit_log WHERE entry_hash IS NOT NULL ORDER BY id DESC LIMIT 1")) {
            if (rs.next()) {
                lastId = rs.getLong(1);
                lastHash = rs.getString(2);
            }
        }
    }

    private long scalar(String sql) throws SQLException {
        try (Statement st = connection.createStatement(); ResultSet rs = st.executeQuery(sql)) {
            return rs.next() ? rs.getLong(1) : 0L;
        }
    }

    // ------------------------------------------------------------------ writes

    /** Appends one entry to the chain (values are stored, and hashed, exactly as given). */
    public void append(long timestamp, String user, String action, String details, String ip) throws SQLException {
        synchronized (lock) {
            appendLocked(timestamp, user, action, details, ip, lastHash == null ? AuditChain.ZERO : lastHash);
        }
    }

    private void appendLocked(long timestamp, String user, String action, String details, String ip, String prev) throws SQLException {
        // what is hashed must be exactly what the database gives back: no lone surrogates (they do not survive UTF-8)
        user = wellFormed(user);
        action = wellFormed(action);
        details = wellFormed(details);
        ip = wellFormed(ip);
        SQLException last = null;
        for (int attempt = 0; attempt < 2; attempt++) {
            long id = nextId;
            AuditChain.Entry e = AuditChain.seal(id, timestamp, user, action, details, ip, prev);
            try (PreparedStatement ps = connection.prepareStatement("INSERT INTO audit_log (" + COLUMNS + ") VALUES (?, ?, ?, ?, ?, ?, ?, ?)")) {
                ps.setLong(1, id);
                ps.setLong(2, timestamp);
                ps.setString(3, e.user());
                ps.setString(4, e.action());
                ps.setString(5, e.details());
                ps.setString(6, e.ip());
                ps.setString(7, prev);
                ps.setString(8, e.hash());
                ps.executeUpdate();
                nextId = id + 1;
                lastId = id;
                lastHash = e.hash();
                return;
            } catch (SQLException ex) {
                // somebody else wrote a row (another process or a manual insert): re-read the head and retry once
                last = ex;
                loadHead();
                if (lastHash != null) {
                    prev = lastHash;
                }
            }
        }
        throw last;
    }

    static String wellFormed(String value) {
        if (value == null) {
            return "";
        }
        StringBuilder out = null;
        for (int i = 0; i < value.length(); i++) {
            char c = value.charAt(i);
            boolean bad = Character.isHighSurrogate(c) ? i + 1 >= value.length() || !Character.isLowSurrogate(value.charAt(i + 1))
                    : Character.isLowSurrogate(c) && (i == 0 || !Character.isHighSurrogate(value.charAt(i - 1)));
            if (bad && out == null) {
                out = new StringBuilder(value.substring(0, i));
            }
            if (out != null) {
                out.append(bad ? (char) 0xFFFD : c);
            }
        }
        return out == null ? value : out.toString();
    }

    /**
     * Removes entries older than {@code cutoff}: first a retention marker naming the last removed entry's hash is
     * appended (so the remaining chain has a verifiable start), then the rows and their checkpoints are deleted.
     */
    public int prune(long cutoff) throws SQLException {
        synchronized (lock) {
            long throughId;
            String throughHash;
            try (PreparedStatement ps = connection.prepareStatement(
                    "SELECT id, entry_hash FROM audit_log WHERE id = (SELECT MAX(id) FROM audit_log WHERE timestamp < ?)")) {
                ps.setLong(1, cutoff);
                try (ResultSet rs = ps.executeQuery()) {
                    if (!rs.next()) {
                        return 0;
                    }
                    throughId = rs.getLong(1);
                    throughHash = rs.getString(2);
                }
            }
            if (throughId >= lastId && throughHash != null) {
                // never remove the head of the chain: keep at least the newest chained entry
                throughId = lastId - 1;
                throughHash = hashOf(throughId);
                if (throughId <= 0) {
                    return 0;
                }
            }
            long count;
            try (PreparedStatement ps = connection.prepareStatement("SELECT COUNT(*) FROM audit_log WHERE id <= ?")) {
                ps.setLong(1, throughId);
                try (ResultSet rs = ps.executeQuery()) {
                    count = rs.next() ? rs.getLong(1) : 0;
                }
            }
            if (count == 0) {
                return 0;
            }
            if (throughHash != null) {
                appendLocked(clock.getAsLong(), "SYSTEM", AuditChain.RETENTION_ACTION,
                        AuditChain.retentionDetail((int) count, throughId, throughHash), "", lastHash == null ? AuditChain.ZERO : lastHash);
            }
            try (PreparedStatement del = connection.prepareStatement("DELETE FROM audit_log WHERE id <= ?");
                 PreparedStatement delCp = connection.prepareStatement("DELETE FROM audit_checkpoint WHERE entry_id <= ?")) {
                del.setLong(1, throughId);
                int removed = del.executeUpdate();
                delCp.setLong(1, throughId);
                delCp.executeUpdate();
                return removed;
            }
        }
    }

    private String hashOf(long id) throws SQLException {
        try (PreparedStatement ps = connection.prepareStatement("SELECT entry_hash FROM audit_log WHERE id <= ? AND entry_hash IS NOT NULL ORDER BY id DESC LIMIT 1")) {
            ps.setLong(1, id);
            try (ResultSet rs = ps.executeQuery()) {
                return rs.next() ? rs.getString(1) : null;
            }
        }
    }

    @Override
    public boolean checkpoint() {
        synchronized (lock) {
            if (keys == null || lastHash == null) {
                return false;
            }
            try {
                if (scalar("SELECT COALESCE(MAX(entry_id), -1) FROM audit_checkpoint") >= lastId) {
                    return false;
                }
                AuditChain.Checkpoint cp = sign(lastId, lastHash);
                try (PreparedStatement ps = connection.prepareStatement(
                        "INSERT INTO audit_checkpoint (entry_id, entry_hash, created, key_id, signature) VALUES (?, ?, ?, ?, ?)")) {
                    ps.setLong(1, cp.entryId());
                    ps.setString(2, cp.entryHash());
                    ps.setLong(3, cp.created());
                    ps.setString(4, cp.keyId());
                    ps.setString(5, cp.signature());
                    ps.executeUpdate();
                }
                return true;
            } catch (SQLException | RuntimeException ex) {
                warn.accept("Audit checkpoint failed: " + ex.getMessage());
                return false;
            }
        }
    }

    private AuditChain.Checkpoint sign(long id, String hash) {
        long created = clock.getAsLong();
        return new AuditChain.Checkpoint(id, hash, created, keys.keyId(), keys.sign(AuditChain.checkpointPayload(id, hash, created)));
    }

    // ------------------------------------------------------------------ reads

    private long snapshotLastId() {
        synchronized (lock) {
            return Math.max(lastId, nextId - 1);
        }
    }

    public List<AuditChain.Checkpoint> checkpoints() throws SQLException {
        List<AuditChain.Checkpoint> out = new ArrayList<>();
        try (Statement st = connection.createStatement();
             ResultSet rs = st.executeQuery("SELECT entry_id, entry_hash, created, key_id, signature FROM audit_checkpoint ORDER BY id")) {
            while (rs.next()) {
                out.add(new AuditChain.Checkpoint(rs.getLong(1), rs.getString(2), rs.getLong(3), rs.getString(4), rs.getString(5)));
            }
        }
        return out;
    }

    /** Calls {@code sink} for every row up to {@code maxId} in id order; stops when it returns false. */
    private void scan(long maxId, java.util.function.Predicate<AuditChain.Entry> sink) throws SQLException {
        try (PreparedStatement ps = connection.prepareStatement("SELECT " + COLUMNS + " FROM audit_log WHERE id <= ? ORDER BY id ASC")) {
            ps.setLong(1, maxId);
            try (ResultSet rs = ps.executeQuery()) {
                while (rs.next()) {
                    AuditChain.Entry e = new AuditChain.Entry(rs.getLong(1), rs.getLong(2), rs.getString(3), rs.getString(4), rs.getString(5),
                            rs.getString(6), rs.getString(7), rs.getString(8));
                    if (!sink.test(e)) {
                        return;
                    }
                }
            }
        }
    }

    @Override
    public AuditChain.Result verify() {
        try {
            AuditChain.Verifier v = new AuditChain.Verifier(checkpoints(), keys == null ? null : keys.publicKey());
            scan(snapshotLastId(), v::accept);
            return v.finish();
        } catch (SQLException ex) {
            warn.accept("Audit verification failed: " + ex.getMessage());
            return new AuditChain.Result(false, true, 0, -1, -1, 0, 0, 0, 0, -1, 0, 0, -1, 0, "the audit database could not be read");
        }
    }

    @Override
    public int export(Appendable out) {
        long maxId = snapshotLastId();
        try {
            long legacy;
            long total;
            try (PreparedStatement ps = connection.prepareStatement("SELECT COUNT(*), SUM(CASE WHEN entry_hash IS NULL THEN 1 ELSE 0 END) FROM audit_log WHERE id <= ?")) {
                ps.setLong(1, maxId);
                try (ResultSet rs = ps.executeQuery()) {
                    rs.next();
                    total = rs.getLong(1);
                    legacy = rs.getLong(2);
                }
            }
            AuditExport.header(out, clock.getAsLong(), keys, (int) (total - legacy), (int) legacy);
            long[] last = {-1};
            String[] lastHashSeen = {null};
            int[] n = {0};
            scan(maxId, e -> {
                AuditExport.entry(out, e);
                n[0]++;
                if (e.chained()) {
                    last[0] = e.id();
                    lastHashSeen[0] = e.hash();
                }
                return true;
            });
            for (AuditChain.Checkpoint cp : checkpoints()) {
                if (cp.entryId() <= maxId) {
                    AuditExport.checkpoint(out, cp, false);
                }
            }
            if (keys != null && last[0] >= 0) {
                AuditExport.checkpoint(out, sign(last[0], lastHashSeen[0]), true);
            }
            return n[0];
        } catch (SQLException ex) {
            throw new IllegalStateException("the audit database could not be read", ex);
        }
    }

    @Override
    public Status status() {
        try {
            long started = 0;
            try (Statement st = connection.createStatement();
                 ResultSet rs = st.executeQuery("SELECT MIN(timestamp) FROM audit_log WHERE id = (SELECT MIN(id) FROM audit_log WHERE entry_hash IS NOT NULL)")) {
                if (rs.next()) {
                    started = rs.getLong(1);
                }
            }
            long entries = scalar("SELECT COUNT(*) FROM audit_log WHERE entry_hash IS NOT NULL");
            long legacy = scalar("SELECT COUNT(*) FROM audit_log WHERE entry_hash IS NULL");
            long cps = scalar("SELECT COUNT(*) FROM audit_checkpoint");
            long lastCp = scalar("SELECT COALESCE(MAX(created), 0) FROM audit_checkpoint");
            long lastCpId = scalar("SELECT COALESCE(MAX(entry_id), -1) FROM audit_checkpoint");
            AuditKeys k;
            String problem;
            long head;
            synchronized (lock) {
                k = keys;
                problem = keyProblem;
                head = lastId;
            }
            return new Status(started, head, entries, legacy, cps, lastCp, lastCpId, k == null ? "" : k.keyId(), problem);
        } catch (SQLException ex) {
            return new Status(0, -1, 0, 0, 0, 0, -1, "", "The audit database could not be read.");
        }
    }

    @Override
    public String publicKeyPem() {
        AuditKeys k = keys;
        return k == null ? "" : k.publicKeyPem();
    }
}
