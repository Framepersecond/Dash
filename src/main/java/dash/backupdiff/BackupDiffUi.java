package dash.backupdiff;

import dash.ops.OpsUi;
import dash.web.M3;

import java.util.List;
import java.util.Locale;

/** Renders a {@link BackupDiff.Result} with the shared M3 helpers (Dash, the mods and NeoDash). Platform free. */
public final class BackupDiffUi {
    private BackupDiffUi() {
    }

    /** The page body. {@code backHref}/{@code backLabel}: the restore form this preview belongs to (may be null). */
    public static String body(BackupDiff.Result r, String backHref, String backLabel) {
        StringBuilder html = new StringBuilder();
        if (!r.ok()) {
            html.append(OpsUi.hero("err", 16, OpsUi.hchip("visibility", "Preview only: nothing was changed."), "error", "Restore preview", "No preview", M3.esc(r.error()), "", back(backHref, backLabel)));
            return html.toString();
        }
        int total = r.added() + r.changed() + r.removed() + r.unchanged();
        String tone = r.changes() == 0 ? "ok" : "primary";
        String facts = OpsUi.fact("Backup", r.entries() + " " + M3.esc("files") + " &middot; " + M3.esc(bytes(r.archiveBytes()))) + OpsUi.fact("Compared in", r.elapsedMillis() + " ms")
                + OpsUi.fact("Would be restored", r.added() + " (" + M3.esc(bytes(r.addedBytes())) + ")") + OpsUi.fact("Would be overwritten", r.changed() + " (" + M3.esc(bytes(r.changedBytes())) + ")");
        String sub = "<b>" + M3.esc(r.backup()) + "</b> &middot; " + M3.esc("Preview only: nothing was changed.") + " " + M3.esc("This compares the backup with the files on the server right now.");
        String seg = total == 0 ? "" : "<div class=\"bd-seg\" role=\"img\" aria-label=\"" + M3.esc("What would change") + "\">" + seg("add", r.added(), total) + seg("chg", r.changed(), total) + seg("rem", r.removed(), total) + seg("same", r.unchanged(), total) + "</div>";
        html.append(OpsUi.hero(tone, 16, OpsUi.hchip("visibility", "Preview only"), r.changes() == 0 ? "task_alt" : "difference", "Restore preview",
                r.changes() == 0 ? "The server matches this backup" : r.changes() + " " + "changes", sub, facts, back(backHref, backLabel), seg.isEmpty() ? null : seg));
        if (r.partial()) {
            html.append(OpsUi.callout("warn", "hourglass_bottom", "<b>" + M3.esc("Partial result") + "</b> &middot; " + M3.esc(partialText(r.partialReason()))
                    + " " + M3.esc("The counts below cover only the part that was compared.")));
        }
        html.append("<div class=\"bd-tiles\">")
                .append(tile("add", "add_circle", "Missing now (would be restored)", r.added(), r.addedBytes()))
                .append(tile("chg", "difference", "Different (would be overwritten)", r.changed(), r.changedBytes()))
                .append(tile("rem", "fiber_new", "Only on the server (newer than the backup)", r.removed(), r.removedBytes()))
                .append(tile("same", "check_circle", "Unchanged", r.unchanged(), -1L)).append("</div>");
        StringBuilder note = new StringBuilder();
        if (r.protectedSkipped() > 0) {
            note.append(r.protectedSkipped()).append(' ').append(M3.esc("entries in the panel data folder are never restored and were skipped"));
        }
        if (r.unsafeSkipped() > 0) {
            note.append(note.length() > 0 ? " &middot; " : "").append(r.unsafeSkipped()).append(' ').append(M3.esc("unsafe entries were skipped"));
        }
        html.append(OpsUi.card("folder_zip", "Changes by folder", r.changes() == 0 ? M3.chip("No changes", "ok") : M3.chip(r.changes() + " " + "changes", "warn"),
                groups(r.groups()) + (note.length() > 0 ? "<div class=\"ops-note\">" + note + "</div>" : "")));
        html.append(OpsUi.callout(null, "info", M3.esc("A restore writes the files of the backup. Files that exist only on the server are left as they are.")));
        return html.toString();
    }

    private static String seg(String cls, int n, int total) {
        return n <= 0 ? "" : "<i class=\"" + cls + "\" style=\"flex:" + n + "\"></i>";
    }

    private static String groups(List<BackupDiff.Group> groups) {
        boolean any = groups.stream().anyMatch(g -> g.total() > 0);
        if (!any) {
            return OpsUi.empty("task_alt", "No changes", "The server files match this backup.", null);
        }
        long max = 1;
        for (BackupDiff.Group g : groups) {
            max = Math.max(max, g.total());
        }
        StringBuilder b = new StringBuilder("<div class=\"ops-stack\" style=\"gap:8px\">");
        for (BackupDiff.Group g : groups) {
            if (g.total() == 0) {
                continue;
            }
            String folder = g.folder().isEmpty() ? "(server folder)" : g.folder() + "/";
            b.append("<details class=\"bd-group\"><summary><span class=\"bd-name\">").append(M3.esc(folder)).append("</span>")
                    .append("<span class=\"bd-mini\" style=\"width:").append(Math.max(8, g.total() * 100 / max)).append("%\">").append(seg("add", g.added(), g.total())).append(seg("chg", g.changed(), g.total())).append(seg("rem", g.removed(), g.total())).append("</span>");
            if (g.added() > 0) {
                b.append(M3.chip("+" + g.added(), "ok"));
            }
            if (g.changed() > 0) {
                b.append(M3.chip("~" + g.changed(), "warn"));
            }
            if (g.removed() > 0) {
                b.append(M3.chip("*" + g.removed(), "info"));
            }
            b.append("<span class=\"bd-size\">").append(M3.esc(bytes(g.addedBytes() + g.changedBytes()))).append("</span><span class=\"material-symbols-rounded chev\" aria-hidden=\"true\">expand_more</span></summary><div class=\"bd-paths\">")
                    .append(paths("Missing now (would be restored)", g.addedPaths(), g.added()))
                    .append(paths("Different (would be overwritten)", g.changedPaths(), g.changed()))
                    .append(paths("Only on the server (newer than the backup)", g.removedPaths(), g.removed()))
                    .append("</div></details>");
        }
        return b.append("</div>").toString();
    }

    private static String paths(String title, List<String> paths, int total) {
        if (total <= 0) {
            return "";
        }
        StringBuilder b = new StringBuilder("<div><div class=\"bd-pt\">").append(M3.esc(title)).append(" (").append(total).append(")</div><ul class=\"bd-pl\">");
        for (String p : paths) {
            b.append("<li>").append(M3.esc(p)).append("</li>");
        }
        if (total > paths.size()) {
            b.append("<li class=\"more\">").append(M3.esc("and")).append(' ').append(total - paths.size()).append(' ').append(M3.esc("more")).append("</li>");
        }
        return b.append("</ul></div>").toString();
    }

    private static String tile(String cls, String icon, String label, int count, long size) {
        return "<div class=\"bd-tile " + cls + "\"><span class=\"material-symbols-rounded\" aria-hidden=\"true\">" + icon + "</span><div><div class=\"bd-l\">" + M3.esc(label)
                + "</div><div class=\"bd-n\">" + count + (size >= 0 ? " <small>(" + M3.esc(bytes(size)) + ")</small>" : "") + "</div></div></div>";
    }

    private static String back(String href, String label) {
        if (href == null || href.isBlank()) {
            return "";
        }
        return M3.linkButton("filled", "arrow_back", label == null || label.isBlank() ? "Back" : label, href, null);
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
            "A preview is already running. Try again in a moment.", "What would change", "Preview only", "No preview", "The server matches this backup", "Would be restored", "Would be overwritten", "Preview only: nothing was changed.");
}
