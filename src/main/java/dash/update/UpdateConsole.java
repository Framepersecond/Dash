package dash.update;

import dash.update.UpdateJob.State;
import dash.update.UpdateModels.Discovery;
import dash.update.UpdateModels.Row;
import dash.update.UpdateModels.Status;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * {@code /dash updates list|check|trial <plugin>|apply <plugin> [restart]|rollback <plugin> [restart]}. The server console
 * may do everything; an operator in game only reads ({@code list}). Returns the lines to print. Platform free.
 */
public final class UpdateConsole {
    private UpdateConsole() {
    }

    public static List<String> run(String[] args, boolean console) {
        List<String> out = new ArrayList<>();
        UpdateService service = UpdateService.current();
        if (service == null) {
            out.add("The plugin update manager is not running.");
            return out;
        }
        String sub = args.length == 0 ? "list" : args[0].toLowerCase(Locale.ROOT);
        String plugin = args.length > 1 ? args[1] : "";
        boolean restart = args.length > 2 && args[2].equalsIgnoreCase("restart");
        switch (sub) {
            case "list" -> list(service, out);
            case "check" -> {
                if (!console) {
                    return deny(out);
                }
                Discovery d = service.discover("console", null, false);
                out.add(d.error().isEmpty() ? "Checked " + d.rows().size() + " plugins." : d.error());
                list(service, out);
            }
            case "trial" -> {
                if (!console) {
                    return deny(out);
                }
                if (plugin.isBlank()) {
                    out.add("Usage: /dash updates trial <plugin>");
                    return out;
                }
                if (service.discovery() == null) {
                    service.discover("console", null, false);
                }
                UpdateService.StartResult r = service.startTrial(List.of(plugin), "console", null);
                out.add(r.message());
                if (r.ok()) {
                    out.add("The result appears in /dash updates list and on the Plugin updates page.");
                }
            }
            case "apply" -> {
                if (!console) {
                    return deny(out);
                }
                UpdateJob job = newest(service, plugin, State.TRIAL_PASSED);
                if (job == null) {
                    out.add("No passed trial for " + plugin + ". Run /dash updates trial " + plugin + " first (a failed trial can only be overridden in the panel).");
                    return out;
                }
                out.add(service.apply(job.id(), false, "", "console", null, restart).message());
            }
            case "rollback" -> {
                if (!console) {
                    return deny(out);
                }
                UpdateJob job = null;
                for (UpdateJob j : service.store().list()) {
                    if (j.plugin().equalsIgnoreCase(plugin) && service.rollbackAvailable(j)) {
                        job = j;
                        break;
                    }
                }
                if (job == null) {
                    out.add("Nothing to roll back for " + plugin + ".");
                    return out;
                }
                out.add(service.rollback(job.id(), "console", null, restart).message());
            }
            default -> out.add("Usage: /dash updates list | check | trial <plugin> | apply <plugin> [restart] | rollback <plugin> [restart]");
        }
        return out;
    }

    private static List<String> deny(List<String> out) {
        out.add("Only the server console can change plugin updates. Use the Plugin updates page in the panel.");
        return out;
    }

    private static UpdateJob newest(UpdateService service, String plugin, State state) {
        for (UpdateJob j : service.store().list()) {
            if (j.plugin().equalsIgnoreCase(plugin) && j.state() == state) {
                return j;
            }
        }
        return null;
    }

    private static void list(UpdateService service, List<String> out) {
        Discovery d = service.discovery();
        if (d == null) {
            out.add("No check has run yet. Use /dash updates check.");
        } else {
            int n = 0;
            for (Row r : d.rows()) {
                if (r.status() == Status.UPDATE) {
                    n++;
                    out.add(r.plugin().name() + " " + r.currentVersion() + " -> " + r.latest().versionNumber() + " (" + r.latest().versionType()
                            + (r.compatible() ? "" : ", not compatible") + (r.denied() ? ", on the deny list" : "") + ")");
                }
            }
            out.add(n == 0 ? "No plugin updates found (" + d.rows().size() + " plugins checked)." : n + " update" + (n == 1 ? "" : "s") + " available.");
        }
        int shown = 0;
        for (UpdateJob j : service.store().list()) {
            if (shown++ >= 8) {
                break;
            }
            out.add("job " + j.plugin() + " " + j.oldVersion() + " -> " + j.newVersion() + ": " + j.state().name().toLowerCase(Locale.ROOT).replace('_', ' ')
                    + (j.summary().isEmpty() ? "" : " - " + j.summary()));
        }
    }
}
