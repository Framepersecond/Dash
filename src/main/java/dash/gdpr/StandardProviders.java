package dash.gdpr;

import java.nio.file.Path;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.List;

import static dash.gdpr.SqlProvider.Table;

/**
 * The providers for the stores Dash itself keeps, described once per table: player profile and notes, sessions and addresses,
 * Guardian logs and cases, support cases. Tickets, audit references, panel accounts, ban list/whitelist and the chat moderation
 * log have their own provider classes. To add a store, build a {@link SqlProvider} (or implement {@link GdprProvider}) and
 * register it; see {@code WAVE5-I3I4.md}. Platform free.
 */
public final class StandardProviders {
    private StandardProviders() {
    }

    /** A source that opens a short-lived connection to a SQLite file. */
    public static SqlProvider.Source sqlite(Path file) {
        return () -> {
            Connection c = DriverManager.getConnection("jdbc:sqlite:" + file.toAbsolutePath());
            try (Statement st = c.createStatement()) {
                st.execute("PRAGMA busy_timeout=5000");
            }
            return c;
        };
    }

    private static final String BY_PLAYER_UUID = "uuid = :uuid OR uuid IN (SELECT uuid FROM players WHERE lower(name) = :name)";

    /** playerdata.db: sessions with addresses (first), then notes and the profile row. */
    public static List<GdprProvider> playerData(Path playerDataDb) {
        SqlProvider.Source source = sqlite(playerDataDb);
        SqlProvider sessions = new SqlProvider("player-sessions", "Sessions and addresses",
                "Every join and leave of this player with the IP address used.", 20, source,
                List.of(Table.delete("sessions", "sessions", "join_time, leave_time, ip_address", BY_PLAYER_UUID).ips("ip_address")),
                List.of(GdprProvider.RetentionInfo.fixed("Sessions", "Kept without limit (no automatic purge). Erasure removes them.")));
        SqlProvider profile = new SqlProvider("player-profile", "Player profile and notes",
                "Name, first and last join, total play time, and the staff notes written about this player.", 30, source,
                List.of(Table.delete("notes", "notes", "admin_name, note, created_at", BY_PLAYER_UUID),
                        Table.delete("players", "players", "uuid, name, first_join, last_join, total_playtime", "uuid = :uuid OR lower(name) = :name")),
                List.of(GdprProvider.RetentionInfo.fixed("Player profiles", "Kept without limit (no automatic purge). Erasure removes them.")));
        return List.of(sessions, profile);
    }

    /** guardian.db: block and container logs are deleted, cases are anonymised (locked cases stay), notes are deleted. */
    public static GdprProvider guardian(Path guardianDb) {
        String byPlayer = "player_uuid = :uuid OR lower(player_name) = :name";
        String anonCase = "player_name = :token, title = REPLACE(title, IFNULL(:nameRaw, ''), :token), notes = REPLACE(notes, IFNULL(:nameRaw, ''), :token)";
        return new SqlProvider("guardian", "Guardian logs, cases and notes",
                "Blocks placed or broken, container actions, investigation cases and watch notes about this player.", 50, sqlite(guardianDb),
                List.of(Table.delete("block_log", "guardian_block_log", "source, timestamp, action, world, x, y, z, block_type, old_block_type", byPlayer),
                        Table.delete("container_log", "guardian_container_log", "source, timestamp, action, world, x, y, z, item_material, item_amount", byPlayer),
                        Table.anonymise("cases", "guardian_case", "id, title, status, priority, world, x, y, z, notes, created_at, locked", "lower(player_name) = :name", anonCase)
                                .keeping("locked = 1", "Kept: the case is locked (a legal-hold flag). Unlock the case in Guardian to include it."),
                        Table.delete("watch_notes", "guardian_player_note", "severity, notes, created_by, created_at, updated_at", "lower(player_name) = :name")),
                List.of(new GdprProvider.RetentionInfo("Guardian logs", "Managed on the Guardian page (retention policy, default 90 days; cases are kept by default).", "", 0, 0, -1, "")));
    }

    /** intelligence/intelligence.db: support cases of this player (replies first, then the cases) are anonymised. */
    public static GdprProvider support(Path intelligenceDb) {
        String cases = "lower(player) = :name";
        return new SqlProvider("support-cases", "Support cases", "Support cases this player opened and the staff replies to them.", 55, sqlite(intelligenceDb),
                List.of(Table.anonymise("replies", "intel_support_replies", "author, message, public_reply, created_at", "case_id IN (SELECT id FROM intel_support WHERE " + cases + ")",
                                "message = REPLACE(message, IFNULL(:nameRaw, ''), :token)"),
                        Table.anonymise("cases", "intel_support", "id, type, subject, message, status, owner, created_at, updated_at", cases,
                                "player = :token, subject = REPLACE(subject, IFNULL(:nameRaw, ''), :token), message = REPLACE(message, IFNULL(:nameRaw, ''), :token)")),
                List.of(GdprProvider.RetentionInfo.fixed("Support cases", "Kept until deleted on the Intelligence page.")));
    }

    /** Fills in the missing identifier (uuid from the name or the name from the uuid) from the player profile table. */
    public static Subject resolve(Path playerDataDb, Subject subject) {
        if (subject.hasUuid() && subject.hasName()) {
            return subject;
        }
        try (Connection c = sqlite(playerDataDb).open()) {
            if (subject.hasName()) {
                try (PreparedStatement st = c.prepareStatement("SELECT uuid, name FROM players WHERE lower(name) = ? ORDER BY last_join DESC LIMIT 1")) {
                    st.setString(1, subject.lowerName());
                    try (ResultSet rs = st.executeQuery()) {
                        if (rs.next()) {
                            return new Subject(rs.getString(1), rs.getString(2));
                        }
                    }
                }
            } else if (subject.hasUuid()) {
                try (PreparedStatement st = c.prepareStatement("SELECT uuid, name FROM players WHERE lower(uuid) = ? LIMIT 1")) {
                    st.setString(1, subject.uuid());
                    try (ResultSet rs = st.executeQuery()) {
                        if (rs.next()) {
                            return new Subject(rs.getString(1), rs.getString(2));
                        }
                    }
                }
            }
        } catch (SQLException ex) {
            // an unreadable profile table leaves the subject as typed
        }
        return subject;
    }
}
