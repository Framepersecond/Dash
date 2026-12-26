package dash.data;

import org.bukkit.Bukkit;
import org.bukkit.plugin.java.JavaPlugin;

import java.io.File;
import java.sql.*;
import java.util.ArrayList;
import java.util.List;

/**
 * SQLite-backed storage for audit/action log entries produced by {@link dash.WebActionLogger}.
 * Stores: id, timestamp, username, action, details, ip_address.
 */
public class AuditDataManager {

    private final JavaPlugin plugin;
    private Connection connection;
    // Hash chain + signed checkpoints (Wave 2 / H3); null only when the database could not be opened.
    private dash.audit.AuditChainStore chain;

    private org.bukkit.scheduler.BukkitTask retentionTask;

    public AuditDataManager(JavaPlugin plugin) {
        this.plugin = plugin;
        initDatabase();
        scheduleRetention();
    }

    /**
     * Old rows are removed once a day: {@code audit.retention-days} (default 365, 0 keeps everything). Without it the
     * audit database grows without bound.
     */
    private void scheduleRetention() {
        try {
            long day = 24L * 60L * 60L * 20L;
            retentionTask = Bukkit.getScheduler().runTaskTimerAsynchronously(plugin, this::applyRetention, 20L * 120L, day);
        } catch (RuntimeException ex) {
            plugin.getLogger().warning("Audit retention could not be scheduled: " + ex.getMessage());
        }
    }

    public int applyRetention() {
        int days = plugin.getConfig().getInt("audit.retention-days", 365);
        if (days <= 0 || connection == null) {
            return 0;
        }
        long cutoff = System.currentTimeMillis() - days * 24L * 60L * 60L * 1000L;
        if (chain != null) {
            // the chain writes a retention marker first, so the remaining entries keep a verifiable start
            try {
                return chain.prune(cutoff);
            } catch (SQLException e) {
                plugin.getLogger().warning("Audit retention failed: " + e.getMessage());
                return 0;
            }
        }
        try (PreparedStatement stmt = connection.prepareStatement("DELETE FROM audit_log WHERE timestamp < ?")) {
            stmt.setLong(1, cutoff);
            return stmt.executeUpdate();
        } catch (SQLException e) {
            plugin.getLogger().warning("Audit retention failed: " + e.getMessage());
            return 0;
        }
    }

    private void initDatabase() {
        try {
            File dataFolder = plugin.getDataFolder();
            if (!dataFolder.exists()) dataFolder.mkdirs();

            File dbFile = new File(dataFolder, "audit.db");
            connection = DriverManager.getConnection("jdbc:sqlite:" + dbFile.getAbsolutePath());

            try (Statement stmt = connection.createStatement()) {
                stmt.execute("""
                    CREATE TABLE IF NOT EXISTS audit_log (
                        id INTEGER PRIMARY KEY AUTOINCREMENT,
                        timestamp INTEGER NOT NULL,
                        username TEXT NOT NULL,
                        action TEXT NOT NULL,
                        details TEXT,
                        ip_address TEXT
                    )
                """);
                stmt.execute("CREATE INDEX IF NOT EXISTS idx_audit_timestamp ON audit_log(timestamp DESC)");
                stmt.execute("CREATE INDEX IF NOT EXISTS idx_audit_action ON audit_log(action)");
            }
            try {
                chain = new dash.audit.AuditChainStore(connection, dataFolder.toPath(), msg -> plugin.getLogger().warning(msg),
                        System::currentTimeMillis);
                dash.audit.AuditChainAccess.Holder.install(chain);
            } catch (SQLException e) {
                chain = null;
                plugin.getLogger().severe("Audit hash chain could not be prepared: " + e.getMessage());
            }
        } catch (SQLException e) {
            plugin.getLogger().severe("Audit DB init failed: " + e.getMessage());
        }
    }

    /**
     * Insert a new audit entry. Called asynchronously from WebActionLogger.
     */
    public void insertLog(String username, String action, String details, String ipAddress) {
        final long timestamp = System.currentTimeMillis();
        Runnable write = () -> {
            try {
                if (connection == null || connection.isClosed()) {
                    return;
                }
                if (chain != null) {
                    chain.append(timestamp, truncate(username != null ? username : "SYSTEM", 64), truncate(action, 64),
                            truncate(details, 2000), truncate(ipAddress != null ? ipAddress : "", 64));
                    return;
                }
                try (PreparedStatement stmt = connection.prepareStatement(
                        "INSERT INTO audit_log (timestamp, username, action, details, ip_address) VALUES (?, ?, ?, ?, ?)")) {
                    stmt.setLong(1, timestamp);
                    stmt.setString(2, truncate(username != null ? username : "SYSTEM", 64));
                    stmt.setString(3, truncate(action, 64));
                    stmt.setString(4, truncate(details, 2000));
                    stmt.setString(5, truncate(ipAddress != null ? ipAddress : "", 64));
                    stmt.executeUpdate();
                }
            } catch (SQLException e) {
                plugin.getLogger().warning("Failed to insert audit log: " + e.getMessage());
            }
        };
        // A disabled plugin cannot schedule tasks (the scheduler throws), so write inline while shutting down.
        if (!plugin.isEnabled()) {
            write.run();
            return;
        }
        try {
            Bukkit.getScheduler().runTaskAsynchronously(plugin, write);
        } catch (RuntimeException ex) {
            write.run();
        }
    }

    private static String truncate(String value, int max) {
        if (value == null) {
            return "";
        }
        return value.length() <= max ? value : value.substring(0, max);
    }

    /**
     * Retrieve the most recent audit entries, up to limit.
     */
    public List<AuditEntry> getRecentLogs(int limit) {
        return getRecentLogs(limit, 0);
    }

    /** One page of the newest entries; ties on the timestamp are ordered by id so pages never overlap. */
    public List<AuditEntry> getRecentLogs(int limit, int offset) {
        List<AuditEntry> entries = new ArrayList<>();
        try (PreparedStatement stmt = connection.prepareStatement(
                "SELECT id, timestamp, username, action, details, ip_address FROM audit_log ORDER BY timestamp DESC, id DESC LIMIT ? OFFSET ?")) {
            stmt.setInt(1, limit);
            stmt.setInt(2, Math.max(0, offset));
            ResultSet rs = stmt.executeQuery();
            while (rs.next()) {
                // Erased people are shown as a pseudonym; the stored (hash-chained) rows are never changed.
                entries.add(new AuditEntry(
                        rs.getInt("id"),
                        rs.getLong("timestamp"),
                        dash.gdpr.AuditRedaction.Holder.show(rs.getString("username")),
                        rs.getString("action"),
                        dash.gdpr.AuditRedaction.Holder.show(rs.getString("details")),
                        rs.getString("ip_address")
                ));
            }
        } catch (SQLException e) {
            plugin.getLogger().warning("Failed to query audit log: " + e.getMessage());
        }
        return entries;
    }

    /** The newest entries since {@code from} whose action is one of {@code actions}. */
    public List<AuditEntry> entriesSince(long from, java.util.Collection<String> actions, int limit) {
        List<AuditEntry> entries = new ArrayList<>();
        if (connection == null || actions.isEmpty()) {
            return entries;
        }
        String marks = String.join(",", java.util.Collections.nCopies(actions.size(), "?"));
        try (PreparedStatement stmt = connection.prepareStatement("SELECT id, timestamp, username, action, details, ip_address FROM audit_log "
                + "WHERE timestamp >= ? AND action IN (" + marks + ") ORDER BY timestamp DESC, id DESC LIMIT ?")) {
            int i = 1;
            stmt.setLong(i++, from);
            for (String action : actions) {
                stmt.setString(i++, action);
            }
            stmt.setInt(i, limit);
            try (ResultSet rs = stmt.executeQuery()) {
                while (rs.next()) {
                    entries.add(new AuditEntry(rs.getInt("id"), rs.getLong("timestamp"),
                            dash.gdpr.AuditRedaction.Holder.show(rs.getString("username")), rs.getString("action"),
                            dash.gdpr.AuditRedaction.Holder.show(rs.getString("details")), rs.getString("ip_address")));
                }
            }
        } catch (SQLException e) {
            plugin.getLogger().warning("Failed to query audit log: " + e.getMessage());
        }
        return entries;
    }

    /**
     * Search audit entries by action or username.
     */
    public List<AuditEntry> searchLogs(String query, int limit) {
        return searchLogs(query, limit, 0);
    }

    private static String likePattern(String query) {
        // % and _ typed by the operator are literal characters, not wildcards.
        return "%" + query.replace("\\", "\\\\").replace("%", "\\%").replace("_", "\\_") + "%";
    }

    public int countSearch(String query) {
        if (dash.gdpr.AuditRedaction.Holder.isErasedTerm(query)) {
            return 0;
        }
        String sql = "SELECT COUNT(*) FROM audit_log WHERE username LIKE ? ESCAPE '\\' OR action LIKE ? ESCAPE '\\' OR details LIKE ? ESCAPE '\\'";
        try (PreparedStatement stmt = connection.prepareStatement(sql)) {
            String pattern = likePattern(query);
            stmt.setString(1, pattern);
            stmt.setString(2, pattern);
            stmt.setString(3, pattern);
            ResultSet rs = stmt.executeQuery();
            if (rs.next()) return rs.getInt(1);
        } catch (SQLException ignored) {
        }
        return 0;
    }

    public List<AuditEntry> searchLogs(String query, int limit, int offset) {
        List<AuditEntry> entries = new ArrayList<>();
        if (dash.gdpr.AuditRedaction.Holder.isErasedTerm(query)) {
            return entries;
        }
        String sql = "SELECT id, timestamp, username, action, details, ip_address FROM audit_log " +
                "WHERE username LIKE ? ESCAPE '\\' OR action LIKE ? ESCAPE '\\' OR details LIKE ? ESCAPE '\\' ORDER BY timestamp DESC, id DESC LIMIT ? OFFSET ?";
        try (PreparedStatement stmt = connection.prepareStatement(sql)) {
            String pattern = likePattern(query);
            stmt.setString(1, pattern);
            stmt.setString(2, pattern);
            stmt.setString(3, pattern);
            stmt.setInt(4, limit);
            stmt.setInt(5, Math.max(0, offset));
            ResultSet rs = stmt.executeQuery();
            while (rs.next()) {
                // Erased people are shown as a pseudonym; the stored (hash-chained) rows are never changed.
                entries.add(new AuditEntry(
                        rs.getInt("id"),
                        rs.getLong("timestamp"),
                        dash.gdpr.AuditRedaction.Holder.show(rs.getString("username")),
                        rs.getString("action"),
                        dash.gdpr.AuditRedaction.Holder.show(rs.getString("details")),
                        rs.getString("ip_address")
                ));
            }
        } catch (SQLException e) {
            plugin.getLogger().warning("Failed to search audit log: " + e.getMessage());
        }
        return entries;
    }

    /**
     * Count total entries (useful for pagination info).
     */
    public int countLogs() {
        try (Statement stmt = connection.createStatement()) {
            ResultSet rs = stmt.executeQuery("SELECT COUNT(*) FROM audit_log");
            if (rs.next()) return rs.getInt(1);
        } catch (SQLException ignored) {}
        return 0;
    }

    public void close() {
        if (retentionTask != null) {
            retentionTask.cancel();
            retentionTask = null;
        }
        if (chain != null) {
            // a last signed checkpoint over everything written until the shutdown
            chain.checkpoint();
            dash.audit.AuditChainAccess.Holder.uninstall(chain);
        }
        try {
            if (connection != null && !connection.isClosed()) {
                connection.close();
            }
        } catch (SQLException ignored) {}
    }

    public record AuditEntry(int id, long timestamp, String username, String action, String details, String ipAddress) {
        public String getFormattedTime() {
            java.time.Instant instant = java.time.Instant.ofEpochMilli(timestamp);
            java.time.LocalDateTime ldt = java.time.LocalDateTime.ofInstant(instant, java.time.ZoneId.systemDefault());
            return ldt.format(java.time.format.DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss"));
        }
    }
}

