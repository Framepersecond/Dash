package dash.offsite;

import dash.web.M3;

import java.time.Instant;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.util.Map;

/** The small status row of the offsite copy that the maintenance (Backups) page shows below the restore points. Platform free. */
public final class OffsiteUi {
    private static final DateTimeFormatter STAMP = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm 'UTC'").withZone(ZoneOffset.UTC);

    private OffsiteUi() {
    }

    /** Empty when the offsite feature is not running or the viewer may not read backups. Never throws, never contains a credential. */
    public static String backupsPanelRow(boolean canRead) {
        try {
            OffsiteService service = OffsiteService.Holder.current();
            if (service == null || !canRead) {
                return "";
            }
            Map<String, Object> st = service.status();
            boolean on = Boolean.TRUE.equals(st.get("enabled"));
            Map<?, ?> up = st.get("lastUpload") instanceof Map<?, ?> m ? m : null;
            Map<?, ?> test = st.get("lastTest") instanceof Map<?, ?> m ? m : null;
            StringBuilder sub = new StringBuilder();
            if (!on) {
                sub.append("Off. Encrypted copies outside this server protect against losing the machine.");
            } else {
                sub.append(M3.esc(String.valueOf(st.get("targetLabel"))));
                if (up != null) {
                    sub.append(" &middot; last upload ").append(Boolean.TRUE.equals(up.get("ok")) ? "OK " : "FAILED ")
                            .append(M3.esc(STAMP.format(Instant.ofEpochMilli(((Number) up.get("time")).longValue()))));
                } else {
                    sub.append(" &middot; no upload yet");
                }
                if (test != null && !Boolean.TRUE.equals(test.get("skipped"))) {
                    sub.append(" &middot; restore test ").append(Boolean.TRUE.equals(test.get("pass")) ? "passed" : "FAILED");
                }
            }
            boolean bad = on && ((up != null && Boolean.FALSE.equals(up.get("ok"))) || (test != null && Boolean.FALSE.equals(test.get("pass")) && !Boolean.TRUE.equals(test.get("skipped"))));
            return "<div style=\"margin-top:4px\">" + M3.row("cloud_sync", "Offsite copy", sub.toString(),
                    M3.chip(!on ? "Off" : bad ? "Problem" : "OK", !on ? "neutral" : bad ? "err" : "ok")
                            + " <a href=\"/offsite\" data-m3-soft style=\"color:var(--p);font-size:13px;font-weight:600;margin-left:8px\">Open</a>", null) + "</div>";
        } catch (RuntimeException ex) {
            return "";
        }
    }
}
