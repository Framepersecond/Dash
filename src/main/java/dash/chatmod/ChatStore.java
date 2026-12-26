package dash.chatmod;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.RejectedExecutionHandler;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.Consumer;
import java.util.function.LongSupplier;

/**
 * The module's own SQLite file: the log of offending messages (player, rule, text, address code), the active mutes and the
 * history of mutes. Writes go through one daemon writer thread with a bounded queue (the chat thread never waits for the
 * disk; when the queue is full the entry is dropped and counted), reads are short and take the same lock. Retention by days
 * and by number of rows. Platform free.
 */
public final class ChatStore implements AutoCloseable {
    public static final int MAX_TEXT = 300;

    public record HitRow(long id, long time, String uuid, String name, String ip, String category, String rule, String action, String text) {
    }

    private final Connection connection;
    private final Object lock = new Object();
    private final ThreadPoolExecutor writer;
    private final AtomicLong dropped = new AtomicLong();
    private final AtomicLong inserted = new AtomicLong();
    private final Consumer<String> warn;
    private final LongSupplier clock;
    private final byte[] salt;
    private volatile int maxRows = 20_000;

    public ChatStore(Path dbFile, LongSupplier clock, Consumer<String> warn) throws SQLException {
        this.clock = clock == null ? System::currentTimeMillis : clock;
        this.warn = warn == null ? m -> { } : warn;
        try {
            Files.createDirectories(dbFile.toAbsolutePath().getParent());
        } catch (java.io.IOException ex) {
            throw new SQLException("cannot create the folder of the chat log", ex);
        }
        this.connection = DriverManager.getConnection("jdbc:sqlite:" + dbFile.toAbsolutePath());
        try (Statement st = connection.createStatement()) {
            st.execute("PRAGMA busy_timeout=5000");
            st.execute("CREATE TABLE IF NOT EXISTS hit (id INTEGER PRIMARY KEY AUTOINCREMENT, ts INTEGER NOT NULL, uuid TEXT, name TEXT NOT NULL, "
                    + "ip TEXT, category TEXT NOT NULL, rule TEXT, action TEXT, text TEXT)");
            st.execute("CREATE INDEX IF NOT EXISTS idx_hit_ts ON hit(ts)");
            st.execute("CREATE INDEX IF NOT EXISTS idx_hit_uuid ON hit(uuid, ts)");
            st.execute("CREATE TABLE IF NOT EXISTS mute (uuid TEXT PRIMARY KEY, name TEXT NOT NULL, since INTEGER NOT NULL, until INTEGER NOT NULL, "
                    + "reason TEXT, by TEXT, automatic INTEGER NOT NULL, minutes INTEGER NOT NULL)");
            st.execute("CREATE TABLE IF NOT EXISTS mute_event (id INTEGER PRIMARY KEY AUTOINCREMENT, uuid TEXT NOT NULL, ts INTEGER NOT NULL, "
                    + "minutes INTEGER NOT NULL, automatic INTEGER NOT NULL, by TEXT)");
            st.execute("CREATE INDEX IF NOT EXISTS idx_mute_event_uuid ON mute_event(uuid, ts)");
        }
        this.salt = loadSalt(dbFile.toAbsolutePath().resolveSibling("ip-salt.key"));
        RejectedExecutionHandler drop = (task, pool) -> dropped.incrementAndGet();
        this.writer = new ThreadPoolExecutor(1, 1, 0L, TimeUnit.MILLISECONDS, new ArrayBlockingQueue<>(5000), r -> {
            Thread t = new Thread(r, "Dash-ChatMod-Writer");
            t.setDaemon(true);
            return t;
        }, drop);
    }

    private static byte[] loadSalt(Path file) {
        try {
            if (Files.isRegularFile(file) && Files.size(file) == 32) {
                return Files.readAllBytes(file);
            }
            byte[] fresh = new byte[32];
            new java.security.SecureRandom().nextBytes(fresh);
            Files.write(file, fresh);
            dash.security.FilePermissions.ownerReadWrite(file);
            return fresh;
        } catch (java.io.IOException ex) {
            byte[] fresh = new byte[32];
            new java.security.SecureRandom().nextBytes(fresh);
            return fresh;
        }
    }

    public void setMaxRows(int rows) {
        this.maxRows = Math.max(1, rows);
    }

    public long dropped() {
        return dropped.get();
    }

    // ------------------------------------------------------------------ address coding (privacy)

    /** What is stored for an address: a masked form, a one-way code, or nothing. */
    public String codeIp(ChatConfig.IpMode mode, String ip) {
        if (ip == null || ip.isBlank() || mode == ChatConfig.IpMode.NONE) {
            return "";
        }
        if (mode == ChatConfig.IpMode.HASH) {
            try {
                MessageDigest digest = MessageDigest.getInstance("SHA-256");
                digest.update(salt);
                byte[] hash = digest.digest(ip.getBytes(StandardCharsets.UTF_8));
                StringBuilder out = new StringBuilder("h:");
                for (int i = 0; i < 6; i++) {
                    out.append(String.format(Locale.ROOT, "%02x", hash[i]));
                }
                return out.toString();
            } catch (java.security.NoSuchAlgorithmException ex) {
                return "";
            }
        }
        return maskIp(ip);
    }

    public static String maskIp(String ip) {
        String v = ip.strip();
        if (v.startsWith("/")) {
            v = v.substring(1);
        }
        int colon = v.indexOf(':');
        if (colon >= 0 && v.indexOf(':', colon + 1) >= 0) {
            String[] parts = v.split(":");
            StringBuilder out = new StringBuilder();
            for (int i = 0; i < Math.min(3, parts.length); i++) {
                out.append(parts[i]).append(':');
            }
            return out + ":x";
        }
        int end = v.indexOf(':');
        if (end > 0) {
            v = v.substring(0, end);
        }
        int dot = v.lastIndexOf('.');
        return dot > 0 ? v.substring(0, dot) + ".x" : "x";
    }

    // ------------------------------------------------------------------ async writes

    public void logHit(long time, UUID uuid, String name, String ipCode, String category, String rule, String action, String text) {
        String clipped = text == null ? "" : text.length() > MAX_TEXT ? text.substring(0, MAX_TEXT) : text;
        submit(() -> {
            try (PreparedStatement st = connection.prepareStatement(
                    "INSERT INTO hit (ts, uuid, name, ip, category, rule, action, text) VALUES (?,?,?,?,?,?,?,?)")) {
                st.setLong(1, time);
                st.setString(2, uuid == null ? null : uuid.toString());
                st.setString(3, name);
                st.setString(4, ipCode);
                st.setString(5, category);
                st.setString(6, rule);
                st.setString(7, action);
                st.setString(8, clipped);
                st.executeUpdate();
            }
            if (inserted.incrementAndGet() % 500 == 0) {
                trimRows();
            }
        });
    }

    public void saveMute(ChatEngine.Mute mute) {
        submit(() -> {
            try (PreparedStatement st = connection.prepareStatement(
                    "INSERT OR REPLACE INTO mute (uuid, name, since, until, reason, by, automatic, minutes) VALUES (?,?,?,?,?,?,?,?)")) {
                st.setString(1, mute.uuid().toString());
                st.setString(2, mute.name());
                st.setLong(3, mute.since());
                st.setLong(4, mute.until());
                st.setString(5, mute.reason());
                st.setString(6, mute.by());
                st.setInt(7, mute.automatic() ? 1 : 0);
                st.setInt(8, mute.minutes());
                st.executeUpdate();
            }
            try (PreparedStatement st = connection.prepareStatement("INSERT INTO mute_event (uuid, ts, minutes, automatic, by) VALUES (?,?,?,?,?)")) {
                st.setString(1, mute.uuid().toString());
                st.setLong(2, mute.since());
                st.setInt(3, mute.minutes());
                st.setInt(4, mute.automatic() ? 1 : 0);
                st.setString(5, mute.by());
                st.executeUpdate();
            }
        });
    }

    public void endMute(UUID uuid) {
        submit(() -> {
            try (PreparedStatement st = connection.prepareStatement("DELETE FROM mute WHERE uuid=?")) {
                st.setString(1, uuid.toString());
                st.executeUpdate();
            }
        });
    }

    private interface Work {
        void run() throws SQLException;
    }

    private void submit(Work work) {
        try {
            writer.execute(() -> {
                synchronized (lock) {
                    try {
                        work.run();
                    } catch (SQLException ex) {
                        warn.accept("Chat moderation log: " + ex.getMessage());
                    }
                }
            });
        } catch (RuntimeException ex) {
            dropped.incrementAndGet();
        }
    }

    /** Waits until everything queued so far is written (tests, shutdown). */
    public void flush() {
        java.util.concurrent.CountDownLatch latch = new java.util.concurrent.CountDownLatch(1);
        try {
            writer.execute(latch::countDown);
            latch.await(10, TimeUnit.SECONDS);
        } catch (RuntimeException | InterruptedException ex) {
            Thread.currentThread().interrupt();
        }
    }

    // ------------------------------------------------------------------ reads

    public List<HitRow> recent(int limit, String category, String search, long afterId) {
        StringBuilder sql = new StringBuilder("SELECT id, ts, uuid, name, ip, category, rule, action, text FROM hit WHERE id > ?");
        List<String> args = new ArrayList<>();
        if (category != null && !category.isBlank()) {
            sql.append(" AND category = ?");
            args.add(category);
        }
        if (search != null && !search.isBlank()) {
            sql.append(" AND (name LIKE ? ESCAPE '\\' OR text LIKE ? ESCAPE '\\' OR rule LIKE ? ESCAPE '\\')");
            String like = like(search);
            args.add(like);
            args.add(like);
            args.add(like);
        }
        sql.append(" ORDER BY id DESC LIMIT ?");
        return queryHits(sql.toString(), afterId, args, Math.max(1, Math.min(500, limit)));
    }

    public List<HitRow> forPlayer(String uuid, int limit) {
        return queryHits("SELECT id, ts, uuid, name, ip, category, rule, action, text FROM hit WHERE uuid = ? AND id > ? ORDER BY id DESC LIMIT ?",
                0, List.of(uuid), Math.max(1, Math.min(500, limit)), true);
    }

    private List<HitRow> queryHits(String sql, long afterId, List<String> args, int limit) {
        return queryHits(sql, afterId, args, limit, false);
    }

    private List<HitRow> queryHits(String sql, long afterId, List<String> args, int limit, boolean argsFirst) {
        List<HitRow> out = new ArrayList<>();
        synchronized (lock) {
            try (PreparedStatement st = connection.prepareStatement(sql)) {
                int i = 1;
                if (argsFirst) {
                    for (String arg : args) {
                        st.setString(i++, arg);
                    }
                    st.setLong(i++, afterId);
                } else {
                    st.setLong(i++, afterId);
                    for (String arg : args) {
                        st.setString(i++, arg);
                    }
                }
                st.setInt(i, limit);
                try (ResultSet rs = st.executeQuery()) {
                    while (rs.next()) {
                        out.add(new HitRow(rs.getLong(1), rs.getLong(2), rs.getString(3), rs.getString(4), rs.getString(5),
                                rs.getString(6), rs.getString(7), rs.getString(8), rs.getString(9)));
                    }
                }
            } catch (SQLException ex) {
                warn.accept("Chat moderation log read: " + ex.getMessage());
            }
        }
        return out;
    }

    private static String like(String text) {
        return "%" + text.replace("\\", "\\\\").replace("%", "\\%").replace("_", "\\_") + "%";
    }

    /** Events per player since {@code since} for the score; the key is the uuid, names come from the newest row. */
    /** The offences of every player. Lines that were only logged, and calls for help (staff told by a preset), are no offence. */
    public Map<String, List<Scoring.Event>> eventsByPlayer(long since, Map<String, String> namesOut) {
        Map<String, List<Scoring.Event>> out = new LinkedHashMap<>();
        synchronized (lock) {
            try (PreparedStatement st = connection.prepareStatement(
                    "SELECT uuid, name, ts, category FROM hit WHERE ts >= ? AND uuid IS NOT NULL "
                            + "AND NOT (category = 'WORD' AND (action = 'LOG' OR (action = 'NOTIFY' AND rule LIKE 'p-%'))) ORDER BY id ASC LIMIT 100000")) {
                st.setLong(1, since);
                try (ResultSet rs = st.executeQuery()) {
                    while (rs.next()) {
                        ChatEngine.Category category;
                        try {
                            category = ChatEngine.Category.valueOf(rs.getString(4));
                        } catch (IllegalArgumentException ex) {
                            continue;
                        }
                        out.computeIfAbsent(rs.getString(1), k -> new ArrayList<>()).add(new Scoring.Event(rs.getLong(3), category));
                        namesOut.put(rs.getString(1), rs.getString(2));
                    }
                }
            } catch (SQLException ex) {
                warn.accept("Chat moderation score: " + ex.getMessage());
            }
        }
        return out;
    }

    public long lastTime(String uuid) {
        synchronized (lock) {
            try (PreparedStatement st = connection.prepareStatement("SELECT MAX(ts) FROM hit WHERE uuid = ?")) {
                st.setString(1, uuid);
                try (ResultSet rs = st.executeQuery()) {
                    return rs.next() ? rs.getLong(1) : 0;
                }
            } catch (SQLException ex) {
                return 0;
            }
        }
    }

    public List<ChatEngine.Mute> activeMutes(long now) {
        List<ChatEngine.Mute> out = new ArrayList<>();
        synchronized (lock) {
            try (PreparedStatement st = connection.prepareStatement(
                    "SELECT uuid, name, since, until, reason, by, automatic, minutes FROM mute WHERE until > ?")) {
                st.setLong(1, now);
                try (ResultSet rs = st.executeQuery()) {
                    while (rs.next()) {
                        try {
                            out.add(new ChatEngine.Mute(UUID.fromString(rs.getString(1)), rs.getString(2), rs.getLong(3), rs.getLong(4),
                                    rs.getString(5), rs.getString(6), rs.getInt(7) == 1, rs.getInt(8)));
                        } catch (IllegalArgumentException ignored) {
                            // damaged row
                        }
                    }
                }
            } catch (SQLException ex) {
                warn.accept("Chat moderation mutes: " + ex.getMessage());
            }
        }
        return out;
    }

    public Map<UUID, List<Long>> automaticMuteTimes(long since) {
        Map<UUID, List<Long>> out = new HashMap<>();
        synchronized (lock) {
            try (PreparedStatement st = connection.prepareStatement("SELECT uuid, ts FROM mute_event WHERE automatic = 1 AND ts >= ? ORDER BY ts LIMIT 50000")) {
                st.setLong(1, since);
                try (ResultSet rs = st.executeQuery()) {
                    while (rs.next()) {
                        try {
                            out.computeIfAbsent(UUID.fromString(rs.getString(1)), k -> new ArrayList<>()).add(rs.getLong(2));
                        } catch (IllegalArgumentException ignored) {
                            // damaged row
                        }
                    }
                }
            } catch (SQLException ex) {
                warn.accept("Chat moderation mute history: " + ex.getMessage());
            }
        }
        return out;
    }

    public long countHits() {
        return scalar("SELECT COUNT(*) FROM hit", null);
    }

    public long countSince(long since) {
        return scalar("SELECT COUNT(*) FROM hit WHERE ts >= ? AND category NOT IN ('JOIN','MUTED')", since);
    }

    public long fileBytes(Path dbFile) {
        try {
            return Files.size(dbFile);
        } catch (java.io.IOException ex) {
            return 0;
        }
    }

    private long scalar(String sql, Long arg) {
        synchronized (lock) {
            try (PreparedStatement st = connection.prepareStatement(sql)) {
                if (arg != null) {
                    st.setLong(1, arg);
                }
                try (ResultSet rs = st.executeQuery()) {
                    return rs.next() ? rs.getLong(1) : 0;
                }
            } catch (SQLException ex) {
                return 0;
            }
        }
    }

    // ------------------------------------------------------------------ retention and erasure

    /** Removes entries older than the retention and everything beyond the row cap. Returns the number of rows removed. */
    public int applyRetention(long retentionMillis) {
        int removed = 0;
        synchronized (lock) {
            try (PreparedStatement st = connection.prepareStatement("DELETE FROM hit WHERE ts < ?")) {
                st.setLong(1, clock.getAsLong() - retentionMillis);
                removed += st.executeUpdate();
            } catch (SQLException ex) {
                warn.accept("Chat moderation retention: " + ex.getMessage());
            }
            try (PreparedStatement st = connection.prepareStatement("DELETE FROM mute_event WHERE ts < ?")) {
                st.setLong(1, clock.getAsLong() - Math.max(retentionMillis, 30L * 86_400_000L));
                st.executeUpdate();
            } catch (SQLException ex) {
                warn.accept("Chat moderation retention: " + ex.getMessage());
            }
            try (PreparedStatement st = connection.prepareStatement("DELETE FROM mute WHERE until < ?")) {
                st.setLong(1, clock.getAsLong() - 86_400_000L);
                st.executeUpdate();
            } catch (SQLException ex) {
                warn.accept("Chat moderation retention: " + ex.getMessage());
            }
        }
        return removed + trimRows();
    }

    private int trimRows() {
        synchronized (lock) {
            try (PreparedStatement st = connection.prepareStatement(
                    "DELETE FROM hit WHERE id <= (SELECT id FROM hit ORDER BY id DESC LIMIT 1 OFFSET ?)")) {
                st.setInt(1, maxRows);
                return st.executeUpdate();
            } catch (SQLException ex) {
                warn.accept("Chat moderation trim: " + ex.getMessage());
                return 0;
            }
        }
    }

    /** Rows about one player: hits, the active mute, mute events. For the data-protection tool. */
    public long[] countPlayer(String uuid) {
        flush();
        long hits = 0;
        long mutes = 0;
        long events = 0;
        synchronized (lock) {
            hits = scalarLocked("SELECT COUNT(*) FROM hit WHERE uuid = ?", uuid);
            mutes = scalarLocked("SELECT COUNT(*) FROM mute WHERE uuid = ?", uuid);
            events = scalarLocked("SELECT COUNT(*) FROM mute_event WHERE uuid = ?", uuid);
        }
        return new long[] {hits, mutes, events};
    }

    private long scalarLocked(String sql, String arg) {
        try (PreparedStatement st = connection.prepareStatement(sql)) {
            st.setString(1, arg);
            try (ResultSet rs = st.executeQuery()) {
                return rs.next() ? rs.getLong(1) : 0;
            }
        } catch (SQLException ex) {
            return 0;
        }
    }

    /** Deletes everything about one player; returns the rows deleted (hits, mutes, mute events). Waits for queued writes first. */
    public long[] erasePlayer(String uuid) {
        flush();
        long[] out = new long[3];
        synchronized (lock) {
            String[] sql = {"DELETE FROM hit WHERE uuid = ?", "DELETE FROM mute WHERE uuid = ?", "DELETE FROM mute_event WHERE uuid = ?"};
            for (int i = 0; i < sql.length; i++) {
                try (PreparedStatement st = connection.prepareStatement(sql[i])) {
                    st.setString(1, uuid);
                    out[i] = st.executeUpdate();
                } catch (SQLException ex) {
                    warn.accept("Chat moderation erase: " + ex.getMessage());
                }
            }
        }
        return out;
    }

    public List<Map<String, Object>> exportPlayer(String uuid, boolean maskIps) {
        flush();
        List<Map<String, Object>> rows = new ArrayList<>();
        for (HitRow row : forPlayer(uuid, 500)) {
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("table", "hit");
            m.put("time", row.time());
            m.put("category", row.category());
            m.put("rule", row.rule());
            m.put("action", row.action());
            m.put("text", row.text());
            m.put("address", maskIps ? maskIp(row.ip() == null ? "" : row.ip()) : row.ip());
            rows.add(m);
        }
        synchronized (lock) {
            try (PreparedStatement st = connection.prepareStatement("SELECT since, until, reason, by, automatic, minutes FROM mute WHERE uuid = ?")) {
                st.setString(1, uuid);
                try (ResultSet rs = st.executeQuery()) {
                    while (rs.next()) {
                        Map<String, Object> m = new LinkedHashMap<>();
                        m.put("table", "mute");
                        m.put("since", rs.getLong(1));
                        m.put("until", rs.getLong(2));
                        m.put("reason", rs.getString(3));
                        m.put("by", rs.getString(4));
                        m.put("automatic", rs.getInt(5) == 1);
                        m.put("minutes", rs.getInt(6));
                        rows.add(m);
                    }
                }
            } catch (SQLException ex) {
                warn.accept("Chat moderation export: " + ex.getMessage());
            }
            try (PreparedStatement st = connection.prepareStatement("SELECT ts, minutes, automatic, by FROM mute_event WHERE uuid = ? ORDER BY ts")) {
                st.setString(1, uuid);
                try (ResultSet rs = st.executeQuery()) {
                    while (rs.next()) {
                        Map<String, Object> m = new LinkedHashMap<>();
                        m.put("table", "mute_event");
                        m.put("time", rs.getLong(1));
                        m.put("minutes", rs.getInt(2));
                        m.put("automatic", rs.getInt(3) == 1);
                        m.put("by", rs.getString(4));
                        rows.add(m);
                    }
                }
            } catch (SQLException ex) {
                warn.accept("Chat moderation export: " + ex.getMessage());
            }
        }
        return rows;
    }

    @Override
    public void close() {
        writer.shutdown();
        try {
            writer.awaitTermination(5, TimeUnit.SECONDS);
        } catch (InterruptedException ex) {
            Thread.currentThread().interrupt();
        }
        synchronized (lock) {
            try {
                connection.close();
            } catch (SQLException ignored) {
                // closing
            }
        }
    }
}
