package dash.data;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Keeps the {@code sessions} and {@code players.total_playtime} columns of the player database consistent. Platform free (plain
 * JDBC), so every project uses the same rules.
 *
 * <p>Why it exists: a session is written as "open" ({@code leave_time} NULL) when the player joins and closed when they leave.
 * A crash, a killed process or a lost power line leaves it open for ever, and the old code then counted such a session up to
 * "now" in the charts and never added it to the total. Now the running server writes a heartbeat ({@code seen}) for every
 * open session once a minute; at start (and before a player's next session) every session that has no end is closed at its last
 * heartbeat and the time is added to the total, so the total always equals the sum of the closed sessions.</p>
 */
public final class SessionRepair {
    private SessionRepair() {
    }

    /** Adds the heartbeat column when it is missing and fixes values that can never be right. */
    public static void migrate(Connection c) throws SQLException {
        try (Statement st = c.createStatement()) {
            boolean has = false;
            try (ResultSet rs = st.executeQuery("PRAGMA table_info(sessions)")) {
                while (rs.next()) {
                    if ("seen".equalsIgnoreCase(rs.getString("name"))) {
                        has = true;
                    }
                }
            }
            if (!has) {
                st.execute("ALTER TABLE sessions ADD COLUMN seen INTEGER");
            }
            st.execute("UPDATE players SET total_playtime = 0 WHERE total_playtime IS NULL OR total_playtime < 0");
        }
    }

    /** One session that has no end. */
    private record Open(long id, String uuid, long join, long seen) {
    }

    /**
     * Closes every open session except the newest open session of each player in {@code keepOpen} (the players who are online
     * right now). The end is the last heartbeat (or the join when there never was one, so a session of unknown length counts as
     * zero rather than as days); the length is added to {@code total_playtime}.
     *
     * @return how many sessions were closed
     */
    public static int closeOrphans(Connection c, Set<String> keepOpen, long now) throws SQLException {
        return closeOrphans(c, keepOpen, null, now);
    }

    /** Like {@link #closeOrphans(Connection, Set, long)} for one player only ({@code onlyUuid}); used just before a new session starts. */
    public static int closeOrphans(Connection c, Set<String> keepOpen, String onlyUuid, long now) throws SQLException {
        List<Open> open = new ArrayList<>();
        try (Statement st = c.createStatement(); ResultSet rs = st.executeQuery("SELECT id, uuid, join_time, seen FROM sessions WHERE leave_time IS NULL ORDER BY join_time DESC")) {
            while (rs.next()) {
                if (onlyUuid != null && !onlyUuid.equals(rs.getString("uuid"))) {
                    continue;
                }
                long seen = rs.getLong("seen");
                open.add(new Open(rs.getLong("id"), rs.getString("uuid"), rs.getLong("join_time"), rs.wasNull() ? 0 : seen));
            }
        }
        Set<String> kept = new HashSet<>();
        int closed = 0;
        boolean auto = c.getAutoCommit();
        c.setAutoCommit(false);
        try (PreparedStatement close = c.prepareStatement("UPDATE sessions SET leave_time = ? WHERE id = ?");
             PreparedStatement credit = c.prepareStatement("UPDATE players SET total_playtime = total_playtime + ? WHERE uuid = ?")) {
            for (Open o : open) { // newest first: the first open session of an online player stays open
                if (keepOpen != null && keepOpen.contains(o.uuid()) && kept.add(o.uuid())) {
                    continue;
                }
                long end = endOf(o.join(), o.seen(), now);
                close.setLong(1, end);
                close.setLong(2, o.id());
                close.addBatch();
                credit.setLong(1, end - o.join());
                credit.setString(2, o.uuid());
                credit.addBatch();
                closed++;
            }
            close.executeBatch();
            credit.executeBatch();
            c.commit();
        } catch (SQLException ex) {
            c.rollback();
            throw ex;
        } finally {
            c.setAutoCommit(auto);
        }
        return closed;
    }

    /** The end of a session that never got one: the last heartbeat, never before the join and never after now. */
    public static long endOf(long join, long seen, long now) {
        if (seen <= join) {
            return join;
        }
        return Math.min(seen, Math.max(join, now));
    }

    /** Writes the heartbeat of the newest open session of each listed (online) player. */
    public static void heartbeat(Connection c, Collection<String> online, long now) throws SQLException {
        if (online.isEmpty()) {
            return;
        }
        try (PreparedStatement ps = c.prepareStatement("UPDATE sessions SET seen = ? WHERE id = (SELECT id FROM sessions WHERE uuid = ? AND leave_time IS NULL ORDER BY join_time DESC LIMIT 1)")) {
            for (String uuid : online) {
                ps.setLong(1, now);
                ps.setString(2, uuid);
                ps.addBatch();
            }
            ps.executeBatch();
        }
    }

    /** The join time of the newest open session of a player, or 0 when there is none. */
    public static long openJoin(Connection c, String uuid) throws SQLException {
        try (PreparedStatement ps = c.prepareStatement("SELECT join_time FROM sessions WHERE uuid = ? AND leave_time IS NULL ORDER BY join_time DESC LIMIT 1")) {
            ps.setString(1, uuid);
            try (ResultSet rs = ps.executeQuery()) {
                return rs.next() ? rs.getLong(1) : 0;
            }
        }
    }

    /**
     * Ends the newest open session of a player after {@code durationMs} (measured with a monotonic clock, so a changed system
     * time cannot make it negative or enormous) and adds exactly that to the total, which keeps total == sum of the sessions.
     */
    public static void closeSession(Connection c, String uuid, long durationMs) throws SQLException {
        long length = Math.max(0, durationMs);
        long join = openJoin(c, uuid);
        if (join == 0) {
            return;
        }
        try (PreparedStatement ps = c.prepareStatement("UPDATE sessions SET leave_time = ? WHERE id = (SELECT id FROM sessions WHERE uuid = ? AND leave_time IS NULL ORDER BY join_time DESC LIMIT 1)")) {
            ps.setLong(1, join + length);
            ps.setString(2, uuid);
            ps.executeUpdate();
        }
        try (PreparedStatement ps = c.prepareStatement("UPDATE players SET total_playtime = total_playtime + ? WHERE uuid = ?")) {
            ps.setLong(1, length);
            ps.setString(2, uuid);
            ps.executeUpdate();
        }
    }

    /** A single session longer than this is treated as a leftover, not as play time. */
    public static final long MAX_PLAUSIBLE = 3L * 86_400_000L;

    /** Length of the union of the intervals {@code {start, end}}: overlapping or duplicated sessions count once. */
    public static long unionMillis(List<long[]> intervals) {
        List<long[]> sorted = new ArrayList<>();
        for (long[] i : intervals) {
            if (i != null && i[1] > i[0]) {
                sorted.add(new long[] {i[0], Math.min(i[1], i[0] + MAX_PLAUSIBLE)});
            }
        }
        sorted.sort((a, b) -> Long.compare(a[0], b[0]));
        long total = 0;
        long curStart = 0;
        long curEnd = Long.MIN_VALUE;
        for (long[] i : sorted) {
            if (curEnd == Long.MIN_VALUE) {
                curStart = i[0];
                curEnd = i[1];
            } else if (i[0] <= curEnd) {
                curEnd = Math.max(curEnd, i[1]);
            } else {
                total += curEnd - curStart;
                curStart = i[0];
                curEnd = i[1];
            }
        }
        return curEnd == Long.MIN_VALUE ? 0 : total + (curEnd - curStart);
    }

    /**
     * The total can never be smaller than the play time the sessions prove: raises each stored total to the union of its finished
     * sessions (a session a crash left open counts up to its last heartbeat). A larger stored total stays, it may come from pruned
     * sessions. {@code onlyUuid} limits the work to one player. Returns how many totals changed.
     */
    public static int reconcileTotals(Connection c, String onlyUuid) throws SQLException {
        Map<String, List<long[]>> byPlayer = new HashMap<>();
        String sql = "SELECT uuid, join_time, leave_time, seen FROM sessions" + (onlyUuid == null ? "" : " WHERE uuid = ?");
        try (PreparedStatement ps = c.prepareStatement(sql)) {
            if (onlyUuid != null) {
                ps.setString(1, onlyUuid);
            }
            try (ResultSet rs = ps.executeQuery()) {
                while (rs.next()) {
                    long join = rs.getLong(2);
                    long leave = rs.getLong(3);
                    boolean open = rs.wasNull();
                    long seen = rs.getLong(4);
                    boolean noSeen = rs.wasNull();
                    long end = open ? (noSeen ? 0 : seen) : leave;
                    if (end > join) {
                        byPlayer.computeIfAbsent(rs.getString(1), k -> new ArrayList<>()).add(new long[] {join, end});
                    }
                }
            }
        }
        int changed = 0;
        for (Map.Entry<String, List<long[]>> e : byPlayer.entrySet()) {
            long proven = unionMillis(e.getValue());
            try (PreparedStatement ps = c.prepareStatement("UPDATE players SET total_playtime = ? WHERE uuid = ? AND COALESCE(total_playtime, 0) < ?")) {
                ps.setLong(1, proven);
                ps.setString(2, e.getKey());
                ps.setLong(3, proven);
                changed += ps.executeUpdate();
            }
        }
        return changed;
    }

    /** Totals and the sum of the closed sessions per player, for the consistency check in tests and diagnostics. */
    public static Map<String, long[]> compare(Connection c) throws SQLException {
        Map<String, long[]> out = new HashMap<>();
        try (Statement st = c.createStatement(); ResultSet rs = st.executeQuery(
                "SELECT p.uuid, p.total_playtime, COALESCE((SELECT SUM(CASE WHEN s.leave_time > s.join_time THEN s.leave_time - s.join_time ELSE 0 END) FROM sessions s WHERE s.uuid = p.uuid AND s.leave_time IS NOT NULL), 0) FROM players p")) {
            while (rs.next()) {
                out.put(rs.getString(1), new long[] {rs.getLong(2), rs.getLong(3)});
            }
        }
        return out;
    }
}
