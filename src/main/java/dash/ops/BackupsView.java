package dash.ops;

import dash.web.M3;

import java.nio.charset.StandardCharsets;
import java.util.List;

/**
 * The body of the Backups card on the maintenance page: a health line (how fresh the newest restore point is), the
 * create button and schedule form, and the newest restore points with download and delete. Platform free; the platform
 * page passes its backups and rights. Uses inline styles only, because the maintenance page loads no ops stylesheet.
 */
public final class BackupsView {
    private BackupsView() {
    }

    public record Row(String name, String date, String size, long timestamp, long bytes) {
    }

    public record Rights(boolean create, boolean delete, boolean read, boolean schedule) {
    }

    private static String scheduleOption(int hours, int current, String label) {
        return "<option value=\"" + hours + "\"" + (hours == current ? " selected" : "") + ">" + M3.esc(label) + "</option>";
    }

    public static String body(List<Row> backups, int scheduleHours, Rights rights, String offsiteRow, long now) {
        StringBuilder b = new StringBuilder();
        b.append(health(backups, scheduleHours, now));
        b.append("<div style=\"display:flex;gap:8px;align-items:center;flex-wrap:wrap\">")
                .append(M3.button("filled", "verified", "Create restore point", "type=\"button\" id=\"mt-backup\"" + (rights.create() ? " data-m3-act=\"backup\"" : " disabled")))
                .append("<form action=\"/action\" method=\"post\" data-toast=\"Backup schedule updated\" style=\"display:flex;gap:6px;align-items:center;margin:0\">").append(M3.hidden("action", "backup_schedule"))
                .append(M3.hidden("return_to", "/maintenance?msg=Backup%20schedule%20updated."))
                .append("<select name=\"hours\" aria-label=\"Backup schedule\" data-m3-pill=\"40\"").append(rights.schedule() ? "" : " disabled")
                .append(" style=\"height:40px;border-radius:20px;border:1px solid var(--ol);background:transparent;color:var(--on);padding:0 12px;font:inherit;font-size:13px;font-weight:600;color-scheme:inherit\">")
                .append(scheduleOption(0, scheduleHours, "Manual only")).append(scheduleOption(1, scheduleHours, "Every hour")).append(scheduleOption(6, scheduleHours, "Every 6 hours"))
                .append(scheduleOption(12, scheduleHours, "Every 12 hours")).append(scheduleOption(24, scheduleHours, "Daily"))
                .append("</select>").append(M3.button("tonal", null, "Save", rights.schedule() ? null : "disabled")).append("</form></div>");
        int shown = Math.min(6, backups.size());
        StringBuilder rows = new StringBuilder();
        long newest = backups.isEmpty() ? 0 : backups.stream().mapToLong(Row::timestamp).max().orElse(0);
        for (int i = 0; i < shown; i++) {
            Row r = backups.get(i);
            String trailing = (rights.read() ? "<a href=\"/api/backups/download?name=" + M3.esc(java.net.URLEncoder.encode(r.name(), StandardCharsets.UTF_8))
                    + "\" data-m3-full download aria-label=\"Download backup\" title=\"Download\" class=\"m3b\" style=\"width:48px;height:48px;border-radius:24px;display:grid;place-items:center;color:var(--onv)\" style-hover=\"background:var(--sch);color:var(--p)\"><span class=\"material-symbols-rounded\">download</span></a>" : "")
                    + (rights.delete() ? M3.actionForm("backup_delete", M3.confirm("delete", "Delete " + r.name() + "?", "This restore point is removed permanently.", "Delete", true),
                    "<button type=\"submit\" aria-label=\"Delete backup\" title=\"Delete\" style=\"width:48px;height:48px;border-radius:24px;border:0;background:transparent;color:var(--onv);display:grid;place-items:center;cursor:pointer\" style-hover=\"background:var(--ec);color:var(--oec)\"><span class=\"material-symbols-rounded\" style=\"font-size:22px\">delete</span></button>",
                    "name", r.name(), "return_to", "/maintenance?msg=Backup%20deleted.") : "");
            String fresh = i == 0 ? " " + M3.chip("Newest", "ok") : "";
            rows.append(M3.row("folder_zip", "<span style=\"font:500 13px 'JetBrains Mono',monospace\">" + M3.esc(r.name()) + "</span>" + fresh,
                    M3.esc(r.date()) + " \u00b7 " + M3.esc(r.size()) + " \u00b7 " + OpsUi.ago(r.timestamp(), now), "<div style=\"display:flex;gap:2px\">" + trailing + "</div>", M3.stackRadius(i, shown)));
        }
        if (backups.isEmpty()) {
            rows.append(M3.empty("inventory_2", "No backups yet.", "Create the first restore point with the button above."));
        }
        b.append("<div style=\"display:flex;flex-direction:column;gap:4px\">").append(rows).append("</div>");
        if (backups.size() > shown) {
            b.append("<div style=\"font-size:12px;color:var(--onv)\">").append(backups.size() - shown).append(" older restore points are kept.</div>");
        }
        b.append(offsiteRow == null ? "" : offsiteRow);
        return b.toString();
    }

    /** The health line: tone by the age of the newest restore point compared with the schedule. */
    private static String health(List<Row> backups, int scheduleHours, long now) {
        long total = backups.stream().mapToLong(Row::bytes).sum();
        String tone;
        String icon;
        String title;
        String sub;
        if (backups.isEmpty()) {
            tone = "warn";
            icon = "warning";
            title = "No restore point yet";
            sub = "A backup is the only way back after a crash or a mistake.";
        } else {
            long newest = backups.stream().mapToLong(Row::timestamp).max().orElse(0);
            long hours = Math.max(0, (now - newest) / 3_600_000L);
            long limit = scheduleHours > 0 ? scheduleHours * 2L + 1 : 24L * 7L;
            boolean stale = hours > limit;
            tone = stale ? "warn" : "ok";
            icon = stale ? "history_toggle_off" : "verified_user";
            title = (stale ? "Newest restore point is " : "Newest restore point: ") + OpsUi.ago(newest, now);
            sub = backups.size() + (backups.size() == 1 ? " restore point" : " restore points") + " \u00b7 " + OpsUi.bytes(total) + " on disk"
                    + (scheduleHours > 0 ? " \u00b7 made every " + scheduleHours + " h" : " \u00b7 made by hand only");
        }
        String bg = "warn".equals(tone) ? "var(--warnc)" : "var(--okc)";
        String fg = "warn".equals(tone) ? "var(--onwarnc)" : "var(--onokc)";
        return "<div style=\"display:flex;gap:12px;align-items:center;padding:12px 16px;border-radius:20px;background:" + bg + ";color:" + fg + "\"><span class=\"material-symbols-rounded\" aria-hidden=\"true\" style=\"font-size:26px\">" + icon
                + "</span><div style=\"min-width:0\"><div style=\"font-weight:700\">" + title + "</div><div style=\"font-size:13px;opacity:.85\">" + M3.esc(sub) + "</div></div></div>";
    }

    public static List<String> texts() {
        return List.of("No restore point yet", "A backup is the only way back after a crash or a mistake.", "Newest restore point is", "Newest restore point:", "restore point", "restore points",
                "on disk", "made every", "made by hand only", "Newest", "No backups yet.", "Create the first restore point with the button above.", "older restore points are kept.",
                "Create restore point", "Manual only", "Every hour", "Every 6 hours", "Every 12 hours", "Daily", "Save", "Download", "Delete");
    }
}
