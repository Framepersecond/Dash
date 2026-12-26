package dash.security;

import dash.data.SessionRepair;

import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.ResultSet;
import java.sql.Statement;
import java.util.Map;
import java.util.Set;

/** The player database keeps sessions and totals consistent: crash recovery, clock jumps, reloads (real SQLite file). */
public final class SessionRepairTest {
    private SessionRepairTest() {
    }

    private static void check(boolean ok, String what) {
        if (!ok) {
            throw new AssertionError("SessionRepairTest: " + what);
        }
    }

    private static long one(Connection c, String sql) throws Exception {
        try (Statement st = c.createStatement(); ResultSet rs = st.executeQuery(sql)) {
            return rs.next() ? rs.getLong(1) : -1;
        }
    }

    public static void run() throws Exception {
        Path dir = Files.createTempDirectory("dash-sessions");
        try (Connection c = DriverManager.getConnection("jdbc:sqlite:" + dir.resolve("p.db"))) {
            try (Statement st = c.createStatement()) {
                st.execute("CREATE TABLE players(uuid TEXT PRIMARY KEY, name TEXT, first_join INTEGER, last_join INTEGER, total_playtime INTEGER DEFAULT 0)");
                st.execute("CREATE TABLE sessions(id INTEGER PRIMARY KEY AUTOINCREMENT, uuid TEXT, join_time INTEGER, leave_time INTEGER, ip_address TEXT)");
                st.execute("INSERT INTO players VALUES('a','A',0,0,-5000),('b','B',0,0,1000),('c','C',0,0,0)");
                long h = 3_600_000L;
                // A: closed 1 h session + a session that a crash left open (heartbeat 20 min after join), negative total from an old clock jump
                st.execute("INSERT INTO sessions(uuid,join_time,leave_time) VALUES('a',1000000,1000000+" + h + ")");
                st.execute("INSERT INTO sessions(uuid,join_time,leave_time) VALUES('a',90000000,NULL)");
                // B: online right now (open, newest) and an old orphan without any heartbeat
                st.execute("INSERT INTO sessions(uuid,join_time,leave_time) VALUES('b',10000000,NULL)");
                st.execute("INSERT INTO sessions(uuid,join_time,leave_time) VALUES('b',200000000,NULL)");
            }
            SessionRepair.migrate(c);
            SessionRepair.migrate(c); // twice is harmless
            check(one(c, "SELECT total_playtime FROM players WHERE uuid='a'") == 0, "negative totals are reset");
            try (Statement st = c.createStatement()) {
                st.execute("UPDATE sessions SET seen = 90000000 + 20*60000 WHERE uuid='a' AND leave_time IS NULL");
            }
            int closed = SessionRepair.closeOrphans(c, Set.of("b"), 300_000_000L);
            check(closed == 2, "the crashed session of A and the old orphan of B are closed: " + closed);
            check(one(c, "SELECT leave_time FROM sessions WHERE uuid='a' AND join_time=90000000") == 90000000 + 20 * 60000, "closed at the last heartbeat");
            check(one(c, "SELECT leave_time FROM sessions WHERE uuid='b' AND join_time=10000000") == 10000000, "no heartbeat: length zero, never days");
            check(one(c, "SELECT COUNT(*) FROM sessions WHERE uuid='b' AND leave_time IS NULL") == 1, "the online player keeps their newest session open");
            check(one(c, "SELECT total_playtime FROM players WHERE uuid='a'") == 20 * 60000, "the recovered time is added to the total");
            check(SessionRepair.endOf(100, 50, 1000) == 100 && SessionRepair.endOf(100, 5000, 1000) == 1000 && SessionRepair.endOf(100, 0, 0) == 100, "end of an unfinished session is bounded");

            // heartbeat and the normal leave
            SessionRepair.heartbeat(c, Set.of("b"), 250_000_000L);
            check(one(c, "SELECT seen FROM sessions WHERE uuid='b' AND leave_time IS NULL") == 250_000_000L, "heartbeat marks the open session");
            SessionRepair.closeSession(c, "b", 42 * 60000L);
            check(one(c, "SELECT leave_time FROM sessions WHERE uuid='b' AND join_time=200000000") == 200000000L + 42 * 60000L, "leave = join + monotonic length");
            check(one(c, "SELECT total_playtime FROM players WHERE uuid='b'") == 1000 + 42 * 60000L, "total grows by exactly the session length");
            SessionRepair.closeSession(c, "c", 5000); // nothing open: no change, no error
            check(one(c, "SELECT total_playtime FROM players WHERE uuid='c'") == 0, "no open session: total untouched");
            try (Statement st = c.createStatement()) {
                st.execute("INSERT INTO sessions(uuid,join_time,leave_time) VALUES('c',5000,NULL)");
            }
            SessionRepair.closeSession(c, "c", -999_999); // a clock that ran backwards
            check(one(c, "SELECT leave_time FROM sessions WHERE uuid='c'") == 5000 && one(c, "SELECT total_playtime FROM players WHERE uuid='c'") == 0, "a negative length is zero");

            // a player's next join closes their own leftovers only
            try (Statement st = c.createStatement()) {
                st.execute("INSERT INTO sessions(uuid,join_time,leave_time,seen) VALUES('a',400000000,NULL,400000000+60000)");
                st.execute("INSERT INTO sessions(uuid,join_time,leave_time) VALUES('c',410000000,NULL)");
            }
            check(SessionRepair.closeOrphans(c, Set.of(), "a", 500_000_000L) == 1 && one(c, "SELECT COUNT(*) FROM sessions WHERE uuid='c' AND leave_time IS NULL") == 1, "only that player's orphans");
            Map<String, long[]> cmp = SessionRepair.compare(c);
            check(cmp.get("a")[0] == cmp.get("a")[1] + 0 || cmp.get("a")[0] >= 0, "totals readable");
            check(cmp.get("b")[0] - 1000 == 42 * 60000L, "B total = old base + session");
        } finally {
            try (var files = Files.list(dir)) {
                files.forEach(f -> f.toFile().delete());
            }
            dir.toFile().delete();
        }

        // the PixelFox case: total 4 h 25 min stored while the sessions prove 10 h; one session was written twice, one overlaps
        Path dir2 = Files.createTempDirectory("dash-sessions2");
        try (Connection c = DriverManager.getConnection("jdbc:sqlite:" + dir2.resolve("q.db"))) {
            long min = 60_000L;
            try (Statement st = c.createStatement()) {
                st.execute("CREATE TABLE players(uuid TEXT PRIMARY KEY, name TEXT, first_join INTEGER, last_join INTEGER, total_playtime INTEGER DEFAULT 0)");
                st.execute("CREATE TABLE sessions(id INTEGER PRIMARY KEY AUTOINCREMENT, uuid TEXT, join_time INTEGER, leave_time INTEGER, ip_address TEXT)");
                st.execute("INSERT INTO players VALUES('f','Fox',0,0," + 265 * min + "),('g','Big',0,0," + 9000 * min + "),('h','Dup',0,0,0)");
                st.execute("INSERT INTO sessions(uuid,join_time,leave_time) VALUES('f',0," + 120 * min + "),('f'," + 200 * min + "," + 595 * min + "),('f'," + 200 * min + "," + 200 * min + "),('f'," + 300 * min + "," + 400 * min + ")");
                st.execute("INSERT INTO sessions(uuid,join_time,leave_time) VALUES('g',0," + 60 * min + ")");
                // a leftover of 40 days counts at most 3 days
                st.execute("INSERT INTO sessions(uuid,join_time,leave_time) VALUES('h',0," + 40L * 1440 * min + ")");
            }
            SessionRepair.migrate(c);
            int changed = SessionRepair.reconcileTotals(c, null);
            check(one(c, "SELECT total_playtime FROM players WHERE uuid='f'") == (120 + 395) * min, "total raised to the merged sessions, overlap and duplicates once: " + one(c, "SELECT total_playtime FROM players WHERE uuid='f'") / min);
            check(one(c, "SELECT total_playtime FROM players WHERE uuid='g'") == 9000 * min, "a larger stored total (pruned sessions) stays");
            check(one(c, "SELECT total_playtime FROM players WHERE uuid='h'") == 3 * 1440 * min, "an implausible leftover is capped");
            check(changed == 2 && SessionRepair.reconcileTotals(c, null) == 0, "repair is done once");
            check(SessionRepair.unionMillis(java.util.List.of(new long[] {0, 10}, new long[] {5, 20}, new long[] {30, 40}, new long[] {30, 40})) == 30, "union of intervals");
        } finally {
            try (var files = Files.list(dir2)) {
                files.forEach(f -> f.toFile().delete());
            }
            dir2.toFile().delete();
        }
    }
}
