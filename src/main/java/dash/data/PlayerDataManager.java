package dash.data;

import org.bukkit.Bukkit;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.plugin.java.JavaPlugin;

import java.io.File;
import java.sql.*;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

public class PlayerDataManager implements Listener {

    private final JavaPlugin plugin;
    private Connection connection;
    /** Join of every online player: wall clock (for the record) and monotonic clock (for the length, immune to clock changes). */
    private final ConcurrentHashMap<UUID, long[]> sessionStartTimes = new ConcurrentHashMap<>();
    private org.bukkit.scheduler.BukkitTask heartbeat;

    public PlayerDataManager(JavaPlugin plugin) {
        this.plugin = plugin;
        initDatabase();
        Bukkit.getPluginManager().registerEvents(this, plugin);

        long now = System.currentTimeMillis();
        java.util.Set<String> online = new java.util.HashSet<>();
        for (Player p : Bukkit.getOnlinePlayers()) {
            online.add(p.getUniqueId().toString());
        }
        synchronized (this) {
            try {
                if (connection != null) {
                    // sessions that a crash left open are closed at their last heartbeat; online players (a reload) keep theirs
                    int closed = SessionRepair.closeOrphans(connection, online, now);
                    if (closed > 0) {
                        plugin.getLogger().info("Closed " + closed + " player session" + (closed == 1 ? "" : "s") + " that a crash or kill had left open.");
                    }
                    int raised = SessionRepair.reconcileTotals(connection, null);
                    if (raised > 0) {
                        plugin.getLogger().info("Corrected the play time total of " + raised + " player" + (raised == 1 ? "" : "s") + " to match their sessions.");
                    }
                    for (Player p : Bukkit.getOnlinePlayers()) {
                        long join = SessionRepair.openJoin(connection, p.getUniqueId().toString());
                        long sinceJoin = join > 0 ? Math.max(0, now - join) : 0;
                        sessionStartTimes.put(p.getUniqueId(), new long[] {join > 0 ? join : now, System.nanoTime() - sinceJoin * 1_000_000L});
                    }
                }
            } catch (SQLException ex) {
                plugin.getLogger().warning("Player sessions could not be checked: " + ex.getMessage());
            }
        }
        for (Player p : Bukkit.getOnlinePlayers()) {
            sessionStartTimes.computeIfAbsent(p.getUniqueId(), k -> new long[] {now, System.nanoTime()});
        }
        try {
            heartbeat = Bukkit.getScheduler().runTaskTimerAsynchronously(plugin, this::beat, 1200L, 1200L);
        } catch (RuntimeException ignored) {
            heartbeat = null;
        }
    }

    /** Once a minute: remember that the open sessions are still running (the end of a session that a crash cuts off). */
    private void beat() {
        List<String> online = new ArrayList<>();
        for (UUID id : sessionStartTimes.keySet()) {
            online.add(id.toString());
        }
        synchronized (this) {
            try {
                if (connection != null && !connection.isClosed()) {
                    SessionRepair.heartbeat(connection, online, System.currentTimeMillis());
                }
            } catch (SQLException ignored) {
            }
        }
    }

    private void initDatabase() {
        try {
            File dataFolder = plugin.getDataFolder();
            if (!dataFolder.exists())
                dataFolder.mkdirs();

            File dbFile = new File(dataFolder, "playerdata.db");
            connection = DriverManager.getConnection("jdbc:sqlite:" + dbFile.getAbsolutePath());

            try (Statement stmt = connection.createStatement()) {
                stmt.execute("""
                            CREATE TABLE IF NOT EXISTS players (
                                uuid TEXT PRIMARY KEY,
                                name TEXT NOT NULL,
                                first_join INTEGER NOT NULL,
                                last_join INTEGER NOT NULL,
                                total_playtime INTEGER DEFAULT 0
                            )
                        """);

                stmt.execute("""
                            CREATE TABLE IF NOT EXISTS sessions (
                                id INTEGER PRIMARY KEY AUTOINCREMENT,
                                uuid TEXT NOT NULL,
                                join_time INTEGER NOT NULL,
                                leave_time INTEGER,
                                ip_address TEXT,
                                FOREIGN KEY (uuid) REFERENCES players(uuid)
                            )
                        """);

                stmt.execute("""
                            CREATE TABLE IF NOT EXISTS notes (
                                id INTEGER PRIMARY KEY AUTOINCREMENT,
                                uuid TEXT NOT NULL,
                                admin_name TEXT NOT NULL,
                                note TEXT NOT NULL,
                                created_at INTEGER NOT NULL,
                                FOREIGN KEY (uuid) REFERENCES players(uuid)
                            )
                        """);

                stmt.execute("CREATE INDEX IF NOT EXISTS idx_sessions_uuid ON sessions(uuid)");
                stmt.execute("CREATE INDEX IF NOT EXISTS idx_notes_uuid ON notes(uuid)");
            }
            SessionRepair.migrate(connection);
        } catch (SQLException e) {
            plugin.getLogger().severe("SQLite init failed: " + e.getMessage());
        }
    }

    public void close() {
        if (heartbeat != null) {
            try {
                heartbeat.cancel();
            } catch (RuntimeException ignored) {
            }
        }
        for (Player p : Bukkit.getOnlinePlayers()) {
            recordPlayerLeave(p);
        }

        try {
            if (connection != null && !connection.isClosed()) {
                connection.close();
            }
        } catch (SQLException ignored) {
        }
    }

    @EventHandler
    public void onPlayerJoin(PlayerJoinEvent event) {
        Player player = event.getPlayer();
        UUID uuid = player.getUniqueId();
        String name = player.getName();
        long now = System.currentTimeMillis();
        String ip = player.getAddress() != null ? player.getAddress().getAddress().getHostAddress() : "Unknown";

        sessionStartTimes.put(uuid, new long[] {now, System.nanoTime()});

        Bukkit.getScheduler().runTaskAsynchronously(plugin, () -> {
            try {
                synchronized (this) {
                    // an earlier session of this player that never ended (crash) is closed before the new one starts
                    SessionRepair.closeOrphans(connection, java.util.Set.of(), uuid.toString(), now);
                }
                try (PreparedStatement stmt = connection.prepareStatement("""
                            INSERT INTO players (uuid, name, first_join, last_join, total_playtime)
                            VALUES (?, ?, ?, ?, 0)
                            ON CONFLICT(uuid) DO UPDATE SET name = ?, last_join = ?
                        """)) {
                    stmt.setString(1, uuid.toString());
                    stmt.setString(2, name);
                    stmt.setLong(3, now);
                    stmt.setLong(4, now);
                    stmt.setString(5, name);
                    stmt.setLong(6, now);
                    stmt.executeUpdate();
                }

                try (PreparedStatement stmt = connection.prepareStatement(
                        "INSERT INTO sessions (uuid, join_time, ip_address) VALUES (?, ?, ?)")) {
                    stmt.setString(1, uuid.toString());
                    stmt.setLong(2, now);
                    stmt.setString(3, ip);
                    stmt.executeUpdate();
                }
            } catch (SQLException ignored) {
            }
        });
    }

    @EventHandler
    public void onPlayerQuit(PlayerQuitEvent event) {
        recordPlayerLeave(event.getPlayer());
    }

    private void recordPlayerLeave(Player player) {
        UUID uuid = player.getUniqueId();
        long[] start = sessionStartTimes.remove(uuid);
        if (start == null)
            return;

        // the length comes from the monotonic clock: a changed system clock cannot make it negative or huge
        long sessionDuration = Math.max(0, (System.nanoTime() - start[1]) / 1_000_000L);

        Runnable leaveWrite = () -> {
            try {
                synchronized (this) {
                    SessionRepair.closeSession(connection, uuid.toString(), sessionDuration);
                    SessionRepair.reconcileTotals(connection, uuid.toString());
                }
            } catch (SQLException ignored) {
            }
        };
        // During onDisable the plugin is already disabled and the scheduler refuses new tasks: write inline then.
        if (!plugin.isEnabled()) {
            leaveWrite.run();
            return;
        }
        try {
            Bukkit.getScheduler().runTaskAsynchronously(plugin, leaveWrite);
        } catch (RuntimeException ex) {
            leaveWrite.run();
        }
    }

    /** Stored total plus the running session of an online player: the one play time every page, card, API and MCP shows. */
    private long withLive(String uuid, long stored) {
        try {
            long[] start = sessionStartTimes.get(UUID.fromString(uuid));
            return start == null ? stored : stored + Math.max(0, (System.nanoTime() - start[1]) / 1_000_000L);
        } catch (IllegalArgumentException ex) {
            return stored;
        }
    }

    public PlayerInfo getPlayerInfo(String uuidOrName) {
        try {
            String sql = "SELECT * FROM players WHERE uuid = ? OR name = ? COLLATE NOCASE";
            try (PreparedStatement stmt = connection.prepareStatement(sql)) {
                stmt.setString(1, uuidOrName);
                stmt.setString(2, uuidOrName);
                ResultSet rs = stmt.executeQuery();
                if (rs.next()) {
                    return new PlayerInfo(
                            rs.getString("uuid"),
                            rs.getString("name"),
                            rs.getLong("first_join"),
                            rs.getLong("last_join"),
                            withLive(rs.getString("uuid"), rs.getLong("total_playtime")));
                }
            }
        } catch (SQLException ignored) {
        }
        return null;
    }

    public List<SessionInfo> getPlayerSessions(String uuid, int limit) {
        List<SessionInfo> sessions = new ArrayList<>();
        try {
            String sql = "SELECT * FROM sessions WHERE uuid = ? ORDER BY join_time DESC LIMIT ?";
            try (PreparedStatement stmt = connection.prepareStatement(sql)) {
                stmt.setString(1, uuid);
                stmt.setInt(2, limit);
                ResultSet rs = stmt.executeQuery();
                while (rs.next()) {
                    sessions.add(new SessionInfo(
                            rs.getLong("join_time"),
                            rs.getLong("leave_time"),
                            rs.getString("ip_address")));
                }
            }
        } catch (SQLException ignored) {
        }
        return sessions;
    }

    /** Join and leave times of all sessions since {@code from} (leave 0 = still open), oldest first; nobody's name. */
    public List<long[]> sessionSpans(long from) {
        List<long[]> out = new ArrayList<>();
        try (PreparedStatement stmt = connection.prepareStatement(
                "SELECT join_time, leave_time FROM sessions WHERE leave_time IS NULL OR leave_time >= ? ORDER BY join_time LIMIT 100000")) {
            stmt.setLong(1, from);
            try (ResultSet rs = stmt.executeQuery()) {
                while (rs.next()) {
                    out.add(new long[]{rs.getLong(1), rs.getLong(2)});
                }
            }
        } catch (SQLException ignored) {
        }
        return out;
    }

    public int getSessionCount(String uuid) {
        try {
            try (PreparedStatement stmt = connection.prepareStatement("SELECT COUNT(*) FROM sessions WHERE uuid = ?")) {
                stmt.setString(1, uuid);
                try (ResultSet rs = stmt.executeQuery()) {
                    if (rs.next()) {
                        return rs.getInt(1);
                    }
                }
            }
        } catch (SQLException ignored) {
        }
        return 0;
    }

    public List<NoteInfo> getPlayerNotes(String uuid) {
        List<NoteInfo> notes = new ArrayList<>();
        try {
            String sql = "SELECT * FROM notes WHERE uuid = ? ORDER BY created_at DESC";
            try (PreparedStatement stmt = connection.prepareStatement(sql)) {
                stmt.setString(1, uuid);
                ResultSet rs = stmt.executeQuery();
                while (rs.next()) {
                    notes.add(new NoteInfo(
                            rs.getInt("id"),
                            rs.getString("admin_name"),
                            rs.getString("note"),
                            rs.getLong("created_at")));
                }
            }
        } catch (SQLException ignored) {
        }
        return notes;
    }

    public void addNote(String uuid, String adminName, String note) {
        try {
            String sql = "INSERT INTO notes (uuid, admin_name, note, created_at) VALUES (?, ?, ?, ?)";
            try (PreparedStatement stmt = connection.prepareStatement(sql)) {
                stmt.setString(1, uuid);
                stmt.setString(2, adminName);
                stmt.setString(3, note);
                stmt.setLong(4, System.currentTimeMillis());
                stmt.executeUpdate();
            }
        } catch (SQLException ignored) {
        }
    }

    public void deleteNote(int noteId) {
        try {
            try (PreparedStatement stmt = connection.prepareStatement("DELETE FROM notes WHERE id = ?")) {
                stmt.setInt(1, noteId);
                stmt.executeUpdate();
            }
        } catch (SQLException ignored) {
        }
    }

    public List<PlayerInfo> getAllPlayers(int limit, int offset) {
        List<PlayerInfo> players = new ArrayList<>();
        try {
            String sql = "SELECT * FROM players ORDER BY last_join DESC LIMIT ? OFFSET ?";
            try (PreparedStatement stmt = connection.prepareStatement(sql)) {
                stmt.setInt(1, limit);
                stmt.setInt(2, offset);
                ResultSet rs = stmt.executeQuery();
                while (rs.next()) {
                    players.add(new PlayerInfo(
                            rs.getString("uuid"),
                            rs.getString("name"),
                            rs.getLong("first_join"),
                            rs.getLong("last_join"),
                            withLive(rs.getString("uuid"), rs.getLong("total_playtime"))));
                }
            }
        } catch (SQLException ignored) {
        }
        return players;
    }

    public List<PlayerInfo> searchPlayers(String q, int limit, int offset) {
        List<PlayerInfo> players = new ArrayList<>();
        try {
            String sql = "SELECT * FROM players WHERE name LIKE ? OR uuid LIKE ? ORDER BY last_join DESC LIMIT ? OFFSET ?";
            try (PreparedStatement stmt = connection.prepareStatement(sql)) {
                stmt.setString(1, "%" + q + "%");
                stmt.setString(2, "%" + q + "%");
                stmt.setInt(3, limit);
                stmt.setInt(4, offset);
                try (ResultSet rs = stmt.executeQuery()) {
                    while (rs.next()) {
                        players.add(new PlayerInfo(
                                rs.getString("uuid"),
                                rs.getString("name"),
                                rs.getLong("first_join"),
                                rs.getLong("last_join"),
                                withLive(rs.getString("uuid"), rs.getLong("total_playtime"))));
                    }
                }
            }
        } catch (SQLException ignored) {
        }
        return players;
    }

    public int getPlayerCount(String q) {
        try {
            String sql = (q == null || q.isBlank()) 
                ? "SELECT COUNT(*) FROM players" 
                : "SELECT COUNT(*) FROM players WHERE name LIKE ? OR uuid LIKE ?";
            try (PreparedStatement stmt = connection.prepareStatement(sql)) {
                if (q != null && !q.isBlank()) {
                    stmt.setString(1, "%" + q + "%");
                    stmt.setString(2, "%" + q + "%");
                }
                try (ResultSet rs = stmt.executeQuery()) {
                    if (rs.next()) {
                        return rs.getInt(1);
                    }
                }
            }
        } catch (SQLException ignored) {
        }
        return 0;
    }


    public record PlayerInfo(String uuid, String name, long firstJoin, long lastJoin, long totalPlaytime) {
        public String getFormattedPlaytime() {
            long hours = totalPlaytime / 3600000;
            long minutes = (totalPlaytime % 3600000) / 60000;
            return hours + "h " + minutes + "m";
        }
    }

    public record SessionInfo(long joinTime, long leaveTime, String ipAddress) {
        public String getDuration() {
            if (leaveTime == 0)
                return "Online";
            long duration = leaveTime - joinTime;
            long hours = duration / 3600000;
            long minutes = (duration % 3600000) / 60000;
            return hours + "h " + minutes + "m";
        }
    }

    public record NoteInfo(int id, String adminName, String note, long createdAt) {
    }
}
