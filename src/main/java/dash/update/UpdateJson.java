package dash.update;

import dash.mcp.McpJson;
import dash.update.UpdateModels.Discovery;
import dash.update.UpdateModels.Row;
import dash.update.UpdateModels.Status;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/** JSON views of the update manager for the API, the MCP tools and the console. Platform free; no secrets, no paths. */
public final class UpdateJson {
    private UpdateJson() {
    }

    public static Map<String, Object> row(Row r) {
        Map<String, Object> m = McpJson.obj("plugin", r.plugin().name(), "status", r.status().name().toLowerCase(Locale.ROOT),
                "installedVersion", r.currentVersion(), "jar", r.jarName(), "denied", r.denied(), "note", r.note());
        if (r.status() == Status.UPDATE && r.latest() != null) {
            m.put("latestVersion", r.latest().versionNumber());
            m.put("versionType", r.latest().versionType());
            m.put("published", r.latest().published());
            m.put("source", r.latest().source().name().toLowerCase(Locale.ROOT));
            m.put("compatible", r.compatible());
            m.put("patchUpdate", r.patchUpdate());
            m.put("changelog", r.latest().changelog());
        }
        return m;
    }

    public static Map<String, Object> job(UpdateJob j, boolean rollbackAvailable) {
        return McpJson.obj("id", j.id(), "plugin", j.plugin(), "state", j.state().name().toLowerCase(Locale.ROOT),
                "from", j.oldVersion(), "to", j.newVersion(), "versionType", j.versionType(), "summary", j.summary(),
                "evidence", new ArrayList<Object>(j.evidence()), "changes", new ArrayList<Object>(j.changes()),
                "overridden", j.overridden(), "rollbackReason", j.rollbackReason(), "rollbackAvailable", rollbackAvailable,
                "createdAt", j.createdAt(), "updatedAt", j.updatedAt(), "watchUntil", j.watchUntil(), "batch", j.batchId());
    }

    /** The whole picture: the last discovery (rows with an update or a problem first) and the jobs. */
    public static Map<String, Object> overview(UpdateService service, boolean includeCurrent) {
        Discovery d = service.discovery();
        List<Object> rows = new ArrayList<>();
        int updates = 0;
        if (d != null) {
            for (Row r : d.rows()) {
                if (r.status() == Status.UPDATE) {
                    updates++;
                }
                if (includeCurrent || r.status() == Status.UPDATE) {
                    rows.add(row(r));
                }
            }
        }
        List<Object> jobs = new ArrayList<>();
        for (UpdateJob j : service.store().list()) {
            if (jobs.size() >= 30) {
                break;
            }
            jobs.add(job(j, service.rollbackAvailable(j)));
        }
        return McpJson.obj("checkedAt", d == null ? 0L : d.checkedAt(), "error", d == null ? "" : d.error(),
                "plugins", d == null ? 0L : (long) d.rows().size(), "updatesAvailable", (long) updates,
                "trialRunning", service.trialRunning(), "updates", rows, "jobs", jobs);
    }
}
