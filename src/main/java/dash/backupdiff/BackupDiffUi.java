package dash.backupdiff;

import dash.web.M3;

import java.util.List;
import java.util.Locale;

/** Renders a {@link BackupDiff.Result} with the shared M3 helpers (Dash, the mods and NeoDash). Platform free. */
public final class BackupDiffUi {
    private BackupDiffUi() {
    }

    /** The page body. {@code backHref}/{@code backLabel}: the restore form this preview belongs to (may be null). */
    public static String body(BackupDiff.Result r, String backHref, String backLabel) {
        StringBuilder html = new StringBuilder("<div style=\"display:flex;flex-direction:column;gap:16px;max-width:1080px\">");
        if (!r.ok()) {
            html.append(M3.banner("error", M3.esc(r.error()), "err"));
            return html.append(back(backHref, backLabel)).append("</div>").toString();
        }
        html.append(M3.banner("visibility", "<b>" + M3.esc(r.backup()) + "</b> &middot; " + M3.esc("Preview only: nothing was changed.")
                + " " + M3.esc("This compares the backup with the files on the server right now."), "info"));
        if (r.partial()) {
            html.append(M3.banner("hourglass_bottom", "<b>" + M3.esc("Partial result") + "</b> &middot; " + M3.esc(partialText(r.partialReason()))
                    + " " + M3.esc("The counts below cover only the part that was compared."), "warn"));
        }
        html.append("<div style=\"display:grid;grid-template-columns:repeat(auto-fit,minmax(min(200px,100%),1fr));gap:12px\">")
                .append(tile("add_circle", "Missing now (would be restored)", r.added(), r.addedBytes()))
                .append(tile("difference", "Different (would be overwritten)", r.changed(), r.changedBytes()))
                .append(tile("fiber_new", "Only on the server (newer than the backup)", r.removed(), r.removedBytes()))
                .append(tile("check_circle", "Unchanged", r.unchanged(), -1L))
                .append("</div>");
        html.append("<div style=\"font-size:13px;color:var(--onv)\">").append(M3.esc("Backup")).append(": ").append(r.entries()).append(' ')
                .append(M3.esc("files")).append(", ").append(M3.esc(bytes(r.archiveBytes()))).append(" &middot; ")
                .append(M3.esc("Compared in")).append(' ').append(r.elapsedMillis()).append(" ms");
        if (r.protectedSkipped() > 0) {
            html.append(" &middot; ").append(r.protectedSkipped()).append(' ').append(M3.esc("entries in the panel data folder are never restored and were skipped"));
        }
        if (r.unsafeSkipped() > 0) {
            html.append(" &middot; ").append(r.unsafeSkipped()).append(' ').append(M3.esc("unsafe entries were skipped"));
        }
        html.append("</div>");
        html.append(M3.section("folder_zip", "Changes by folder", r.changes() == 0 ? M3.chip("No changes", "ok") : M3.chip(r.changes() + " " + "changes", "warn"),
                groups(r.groups())));
        html.append(M3.banner("info", M3.esc("A restore writes the files of the backup. Files that exist only on the server are left as they are."), "info"));
        return html.append(back(backHref, backLabel)).append("</div>").toString();
    }

    private static String groups(List<BackupDiff.Group> groups) {
        boolean any = groups.stream().anyMatch(g -> g.total() > 0);
        if (!any) {
            return M3.empty("task_alt", "No changes", "The server files match this backup.");
        }
        StringBuilder b = new StringBuilder("<div style=\"display:flex;flex-direction:column;gap:8px\">");
        for (BackupDiff.Group g : groups) {
            if (g.total() == 0) {
                continue;
            }
            String folder = g.folder().isEmpty() ? "(server folder)" : g.folder() + "/";
            b.append("<details style=\"background:var(--bg);border-radius:16px;padding:12px 16px\"><summary style=\"cursor:pointer;display:flex;gap:8px;align-items:center;flex-wrap:wrap\">")
                    .append("<b style=\"flex:1;min-width:0;overflow-wrap:anywhere\">").append(M3.esc(folder)).append("</b>");
            if (g.added() > 0) {
                b.append(M3.chip("+" + g.added(), "ok"));
            }
            if (g.changed() > 0) {
                b.append(M3.chip("~" + g.changed(), "warn"));
            }
            if (g.removed() > 0) {
                b.append(M3.chip("*" + g.removed(), "info"));
            }
            b.append("<span style=\"font-size:12px;color:var(--onv)\">").append(M3.esc(bytes(g.addedBytes() + g.changedBytes()))).append("</span></summary>")
                    .append(paths("Missing now (would be restored)", g.addedPaths(), g.added()))
                    .append(paths("Different (would be overwritten)", g.changedPaths(), g.changed()))
                    .append(paths("Only on the server (newer than the backup)", g.removedPaths(), g.removed()))
                    .append("</details>");
        }
        return b.append("</div>").toString();
    }

    private static String paths(String title, List<String> paths, int total) {
        if (total <= 0) {
            return "";
        }
        StringBuilder b = new StringBuilder("<div style=\"margin-top:10px\"><div style=\"font-size:13px;font-weight:600\">").append(M3.esc(title))
                .append(" (").append(total).append(")</div><ul style=\"margin:4px 0 0;padding-left:20px;font-family:var(--mono,monospace);font-size:12px\">");
        for (String p : paths) {
            b.append("<li style=\"overflow-wrap:anywhere\">").append(M3.esc(p)).append("</li>");
        }
        if (total > paths.size()) {
            b.append("<li style=\"list-style:none;color:var(--onv)\">").append(M3.esc("and")).append(' ').append(total - paths.size()).append(' ').append(M3.esc("more"))
                    .append("</li>");
        }
        return b.append("</ul></div>").toString();
    }

    private static String tile(String icon, String label, int count, long size) {
        return "<div style=\"padding:14px 16px;border-radius:20px;background:var(--sc2);color:var(--osc2);display:flex;gap:12px;align-items:center\">"
                + "<span class=\"material-symbols-rounded\">" + icon + "</span><div style=\"min-width:0\"><div style=\"font-size:12px;opacity:.8\">" + M3.esc(label)
                + "</div><div style=\"font-size:18px;font-weight:650\">" + count + (size >= 0 ? " <span style=\"font-size:13px;font-weight:400\">(" + M3.esc(bytes(size)) + ")</span>" : "")
                + "</div></div></div>";
    }

    private static String back(String href, String label) {
        if (href == null || href.isBlank()) {
            return "";
        }
        return "<div>" + M3.linkButton("tonal", "arrow_back", label == null || label.isBlank() ? "Back" : label, href, null) + "</div>";
    }

    public static String partialText(String reason) {
        return switch (reason == null ? "" : reason) {
            case "time" -> "The time limit of the preview was reached.";
            case "bytes" -> "The read limit of the preview was reached.";
            case "entries" -> "The backup has more files than the preview reads.";
            case "files" -> "The server folder has more files than the preview reads.";
            default -> "A limit of the preview was reached.";
        };
    }

    public static String bytes(long size) {
        if (size < 1024) {
            return size + " B";
        }
        if (size < 1024L * 1024L) {
            return String.format(Locale.ROOT, "%.1f KB", size / 1024.0);
        }
        if (size < 1024L * 1024L * 1024L) {
            return String.format(Locale.ROOT, "%.1f MB", size / (1024.0 * 1024.0));
        }
        return String.format(Locale.ROOT, "%.2f GB", size / (1024.0 * 1024.0 * 1024.0));
    }

    /** English texts of the preview for the translation pipeline. */
    public static final List<String> TEXTS = List.of("Restore preview", "Preview only: nothing was changed.",
            "This compares the backup with the files on the server right now.", "Partial result",
            "The counts below cover only the part that was compared.", "Missing now (would be restored)", "Different (would be overwritten)",
            "Only on the server (newer than the backup)", "Unchanged", "Backup", "files", "Compared in",
            "entries in the panel data folder are never restored and were skipped", "unsafe entries were skipped", "Changes by folder",
            "No changes", "changes", "A restore writes the files of the backup. Files that exist only on the server are left as they are.",
            "The server files match this backup.", "(server folder)", "and", "more", "Back", "The time limit of the preview was reached.",
            "The read limit of the preview was reached.", "The backup has more files than the preview reads.",
            "The server folder has more files than the preview reads.", "A limit of the preview was reached.", "Preview restore",
            "Back to the backup explorer", "The backup was not found.", "Restoring needs the intelligence write right as well.",
            "A preview is already running. Try again in a moment.", "What would change");
}
