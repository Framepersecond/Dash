package dash.gdpr;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.ResultSetMetaData;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * A provider for a SQLite (or any JDBC) database: each table is described once (what identifies the person, what is
 * exported, whether the rows are deleted or anonymised, which rows stay on purpose) and the provider derives the counts, the
 * export, the preview and the erasure from that one description, so they cannot drift apart. Opens a short-lived connection
 * for every operation (the stores' own connections are not touched) and runs an erasure in one transaction. Platform free.
 *
 * <p>SQL fragments may use the named values {@code :uuid} (canonical lower-case uuid or NULL), {@code :name} (lower-case name
 * or NULL), {@code :nameRaw} (the name as given or NULL) and, in {@code setSql} only, {@code :token} (the pseudonym).</p>
 */
public final class SqlProvider implements GdprProvider {

    /** Opens a connection to the store; the provider closes it. */
    public interface Source {
        Connection open() throws SQLException;
    }

    /**
     * @param label     name shown in counts and receipts ("sessions")
     * @param table     SQL table
     * @param columns   what is exported ("join_time, leave_time, ip_address")
     * @param where     which rows are about the person ("uuid = :uuid")
     * @param keepWhere rows (of those) that stay on purpose, or empty
     * @param keepNote  why they stay
     * @param mode      DELETE or ANONYMISE for the rest
     * @param setSql    for ANONYMISE: the SET list ("player_name = :token")
     * @param ipColumns exported columns that hold addresses (masked on request)
     */
    public record Table(String label, String table, String columns, String where, String keepWhere, String keepNote, Mode mode, String setSql,
            List<String> ipColumns) {
        public Table {
            keepWhere = keepWhere == null ? "" : keepWhere;
            keepNote = keepNote == null ? "" : keepNote;
            setSql = setSql == null ? "" : setSql;
            ipColumns = ipColumns == null ? List.of() : List.copyOf(ipColumns);
        }

        public static Table delete(String label, String table, String columns, String where) {
            return new Table(label, table, columns, where, "", "", Mode.DELETE, "", List.of());
        }

        public static Table anonymise(String label, String table, String columns, String where, String setSql) {
            return new Table(label, table, columns, where, "", "", Mode.ANONYMISE, setSql, List.of());
        }

        public Table keeping(String keep, String note) {
            return new Table(label, table, columns, where, keep, note, mode, setSql, ipColumns);
        }

        public Table ips(String... names) {
            return new Table(label, table, columns, where, keepWhere, keepNote, mode, setSql, List.of(names));
        }
    }

    private final String id;
    private final String title;
    private final String description;
    private final int order;
    private final Source source;
    private final List<Table> tables;
    private final List<RetentionInfo> retention;

    public SqlProvider(String id, String title, String description, int order, Source source, List<Table> tables, List<RetentionInfo> retention) {
        this.id = id;
        this.title = title;
        this.description = description;
        this.order = order;
        this.source = source;
        this.tables = List.copyOf(tables);
        this.retention = List.copyOf(retention);
    }

    @Override
    public String id() {
        return id;
    }

    @Override
    public String title() {
        return title;
    }

    @Override
    public String description() {
        return description;
    }

    @Override
    public int order() {
        return order;
    }

    @Override
    public List<RetentionInfo> retention() {
        return retention;
    }

    // ------------------------------------------------------------------ SQL building

    private record Bound(String sql, List<String> names) {
    }

    private static Bound bind(String sql) {
        StringBuilder out = new StringBuilder();
        List<String> names = new ArrayList<>();
        for (int i = 0; i < sql.length(); i++) {
            char c = sql.charAt(i);
            if (c == ':' && i + 1 < sql.length() && Character.isLetter(sql.charAt(i + 1))) {
                int j = i + 1;
                while (j < sql.length() && Character.isLetter(sql.charAt(j))) {
                    j++;
                }
                String name = sql.substring(i + 1, j);
                if (name.equals("uuid") || name.equals("name") || name.equals("nameRaw") || name.equals("token")) {
                    names.add(name);
                    out.append('?');
                    i = j - 1;
                    continue;
                }
            }
            out.append(c);
        }
        return new Bound(out.toString(), names);
    }

    private static void fill(PreparedStatement st, List<String> names, Subject s, String token) throws SQLException {
        for (int i = 0; i < names.size(); i++) {
            String value = switch (names.get(i)) {
                case "uuid" -> s.hasUuid() ? s.uuid() : null;
                case "name" -> s.hasName() ? s.lowerName() : null;
                case "nameRaw" -> s.hasName() ? s.name() : null;
                default -> token;
            };
            if (value == null) {
                st.setNull(i + 1, java.sql.Types.VARCHAR);
            } else {
                st.setString(i + 1, value);
            }
        }
    }

    private static boolean missing(SQLException ex) {
        String message = ex.getMessage() == null ? "" : ex.getMessage().toLowerCase(Locale.ROOT);
        return message.contains("no such table") || message.contains("no such column");
    }

    private long count(Connection c, Table t, Subject s, String where) throws SQLException {
        Bound b = bind("SELECT COUNT(*) FROM " + t.table() + " WHERE " + where);
        try (PreparedStatement st = c.prepareStatement(b.sql())) {
            fill(st, b.names(), s, "");
            try (ResultSet rs = st.executeQuery()) {
                return rs.next() ? rs.getLong(1) : 0;
            }
        } catch (SQLException ex) {
            if (missing(ex)) {
                return 0;
            }
            throw ex;
        }
    }

    private static String act(Table t) {
        return t.keepWhere().isEmpty() ? "(" + t.where() + ")" : "(" + t.where() + ") AND NOT (" + t.keepWhere() + ")";
    }

    private static String keep(Table t) {
        return "(" + t.where() + ") AND (" + t.keepWhere() + ")";
    }

    // ------------------------------------------------------------------ provider

    @Override
    public Map<String, Long> count(Subject subject) {
        Map<String, Long> out = new LinkedHashMap<>();
        try (Connection c = source.open()) {
            for (Table t : tables) {
                out.put(t.label(), count(c, t, subject, "(" + t.where() + ")"));
            }
        } catch (SQLException ex) {
            throw new IllegalStateException(ex);
        }
        return out;
    }

    @Override
    public List<Map<String, Object>> export(Subject subject, Context ctx) {
        List<Map<String, Object>> rows = new ArrayList<>();
        try (Connection c = source.open()) {
            for (Table t : tables) {
                Bound b = bind("SELECT " + t.columns() + " FROM " + t.table() + " WHERE (" + t.where() + ") LIMIT " + (ctx.maxRows() + 1));
                try (PreparedStatement st = c.prepareStatement(b.sql())) {
                    fill(st, b.names(), subject, "");
                    try (ResultSet rs = st.executeQuery()) {
                        ResultSetMetaData meta = rs.getMetaData();
                        int n = 0;
                        while (rs.next()) {
                            if (++n > ctx.maxRows()) {
                                Map<String, Object> note = new LinkedHashMap<>();
                                note.put("table", t.label());
                                note.put("note", "More than " + ctx.maxRows() + " rows exist; only the first " + ctx.maxRows() + " are listed here.");
                                rows.add(note);
                                break;
                            }
                            Map<String, Object> row = new LinkedHashMap<>();
                            row.put("table", t.label());
                            for (int i = 1; i <= meta.getColumnCount(); i++) {
                                String column = meta.getColumnLabel(i);
                                Object value = rs.getObject(i);
                                if (value instanceof byte[]) {
                                    value = "(binary)";
                                } else if (value instanceof Integer || value instanceof Short || value instanceof Byte) {
                                    value = ((Number) value).longValue();
                                }
                                if (value instanceof String text && t.ipColumns().contains(column)) {
                                    value = ctx.ip(text);
                                }
                                row.put(column, value);
                            }
                            rows.add(row);
                        }
                    }
                } catch (SQLException ex) {
                    if (!missing(ex)) {
                        throw ex;
                    }
                }
            }
        } catch (SQLException ex) {
            throw new IllegalStateException(ex);
        }
        return rows;
    }

    @Override
    public List<Step> plan(Subject subject, Context ctx) {
        List<Step> steps = new ArrayList<>();
        try (Connection c = source.open()) {
            for (Table t : tables) {
                steps.add(new Step(t.label(), t.mode(), count(c, t, subject, act(t)), ""));
                if (!t.keepWhere().isEmpty()) {
                    steps.add(new Step(t.label(), Mode.KEEP, count(c, t, subject, keep(t)), t.keepNote()));
                }
            }
        } catch (SQLException ex) {
            throw new IllegalStateException(ex);
        }
        return steps;
    }

    @Override
    public List<Step> erase(Subject subject, Context ctx) {
        List<Step> steps = new ArrayList<>();
        String token = ctx.token(subject);
        try (Connection c = source.open()) {
            c.setAutoCommit(false);
            try {
                for (Table t : tables) {
                    long kept = t.keepWhere().isEmpty() ? 0 : count(c, t, subject, keep(t));
                    String sql = t.mode() == Mode.DELETE
                            ? "DELETE FROM " + t.table() + " WHERE " + act(t)
                            : "UPDATE " + t.table() + " SET " + t.setSql() + " WHERE " + act(t);
                    Bound b = bind(sql);
                    long rows;
                    try (PreparedStatement st = c.prepareStatement(b.sql())) {
                        fill(st, b.names(), subject, token);
                        rows = st.executeUpdate();
                    } catch (SQLException ex) {
                        String m = ex.getMessage() == null ? "" : ex.getMessage().toLowerCase(Locale.ROOT);
                        if (!m.contains("no such table")) {
                            throw ex;
                        }
                        rows = 0;
                    }
                    steps.add(new Step(t.label(), t.mode(), rows, ""));
                    if (!t.keepWhere().isEmpty()) {
                        steps.add(new Step(t.label(), Mode.KEEP, kept, t.keepNote()));
                    }
                }
                c.commit();
            } catch (SQLException ex) {
                c.rollback();
                throw ex;
            }
        } catch (SQLException ex) {
            throw new IllegalStateException(ex);
        }
        return steps;
    }
}
