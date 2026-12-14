package dash.gdpr;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Audit-log entries that name the person (as the acting user or inside the text). The audit log is a tamper-evident hash chain, so
 * erasure never changes or deletes these rows (that would break the chain and its signed checkpoints); it records the person's
 * identifiers in {@link AuditRedaction} and every view of the audit log shows the pseudonym instead. The preview counts the rows
 * that will be shown anonymised; once the identifiers are recorded the count is zero. Platform free.
 */
public final class AuditReferencesProvider implements GdprProvider {
    private static final Pattern WORD = Pattern.compile("[A-Za-z0-9_-]+(?:\\.[A-Za-z0-9_-]+)*");
    private final SqlProvider.Source source;
    private final AuditRedaction redaction;

    public AuditReferencesProvider(SqlProvider.Source source, AuditRedaction redaction) {
        this.source = source;
        this.redaction = redaction;
    }

    @Override
    public String id() {
        return "audit-references";
    }

    @Override
    public String title() {
        return "Audit log entries";
    }

    @Override
    public String description() {
        return "Entries of the audit log in which this person is the actor or is named. They are shown anonymised, never rewritten.";
    }

    @Override
    public int order() {
        return 90;
    }

    @Override
    public List<RetentionInfo> retention() {
        return List.of(new RetentionInfo("Audit log", "Entries are removed after this many days (the chain keeps a signed marker). 0 keeps them for good.",
                "audit.retention-days", 0, 3650, -1, "days"));
    }

    private static boolean namesSubject(String text, Subject s) {
        if (text == null || text.isEmpty()) {
            return false;
        }
        Matcher m = WORD.matcher(text);
        while (m.find()) {
            String w = m.group();
            if ((s.hasName() && w.equalsIgnoreCase(s.name())) || (s.hasUuid() && Subject.canonicalUuid(w).equals(s.uuid()))) {
                return true;
            }
        }
        return false;
    }

    private record Row(long id, long time, String user, String action, String details, String ip) {
    }

    private List<Row> matching(Subject s, int limit) {
        List<Row> out = new ArrayList<>();
        List<String> likes = new ArrayList<>();
        if (s.hasName()) {
            likes.add("%" + escape(s.name()) + "%");
        }
        if (s.hasUuid()) {
            likes.add("%" + escape(s.uuid()) + "%");
            likes.add("%" + escape(s.uuid().replace("-", "")) + "%");
        }
        StringBuilder sql = new StringBuilder("SELECT id, timestamp, username, action, details, ip_address FROM audit_log WHERE ");
        for (int i = 0; i < likes.size(); i++) {
            if (i > 0) {
                sql.append(" OR ");
            }
            sql.append("username LIKE ? ESCAPE '\\' OR details LIKE ? ESCAPE '\\'");
        }
        sql.append(" ORDER BY id");
        try (Connection c = source.open(); PreparedStatement st = c.prepareStatement(sql.toString())) {
            int i = 1;
            for (String like : likes) {
                st.setString(i++, like);
                st.setString(i++, like);
            }
            try (ResultSet rs = st.executeQuery()) {
                while (rs.next() && out.size() < limit) {
                    Row row = new Row(rs.getLong(1), rs.getLong(2), rs.getString(3), rs.getString(4), rs.getString(5), rs.getString(6));
                    if (namesSubject(row.user(), s) || namesSubject(row.details(), s)) {
                        out.add(row);
                    }
                }
            }
        } catch (SQLException ex) {
            String message = ex.getMessage() == null ? "" : ex.getMessage().toLowerCase(Locale.ROOT);
            if (message.contains("no such table")) {
                return out;
            }
            throw new IllegalStateException(ex);
        }
        return out;
    }

    private static String escape(String text) {
        return text.replace("\\", "\\\\").replace("%", "\\%").replace("_", "\\_");
    }

    private boolean alreadyRedacted(Subject s) {
        boolean nameDone = !s.hasName() || redaction.isRedacted(s.name());
        boolean uuidDone = !s.hasUuid() || redaction.isRedacted(s.uuid());
        return nameDone && uuidDone;
    }

    @Override
    public Map<String, Long> count(Subject subject) {
        Map<String, Long> out = new LinkedHashMap<>();
        out.put("audit_log", (long) matching(subject, 1_000_000).size());
        return out;
    }

    @Override
    public List<Map<String, Object>> export(Subject subject, Context ctx) {
        List<Map<String, Object>> rows = new ArrayList<>();
        for (Row row : matching(subject, ctx.maxRows())) {
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("table", "audit_log");
            m.put("id", row.id());
            m.put("time", row.time());
            m.put("user", row.user());
            m.put("action", row.action());
            m.put("details", row.details());
            m.put("address", ctx.ip(row.ip()));
            rows.add(m);
        }
        return rows;
    }

    @Override
    public List<Step> plan(Subject subject, Context ctx) {
        long rows = alreadyRedacted(subject) ? 0 : matching(subject, 1_000_000).size();
        return List.of(new Step("audit_log", Mode.ANONYMISE, rows, rows == 0 ? "" : "Shown with the pseudonym; the chained entries themselves are not changed."));
    }

    @Override
    public List<Step> erase(Subject subject, Context ctx) {
        // The service records the identifiers after all providers ran; nothing in audit.db changes.
        return plan(subject, ctx);
    }
}
