package dash.update;

import dash.api.ApiScope;
import dash.mcp.McpResult;
import dash.mcp.McpStandardTools;
import dash.mcp.McpTool;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import static dash.mcp.JsonSchema.bool;
import static dash.mcp.JsonSchema.object;
import static dash.mcp.JsonSchema.props;
import static dash.mcp.JsonSchema.string;

/**
 * The two MCP tools of the update manager: {@code list_updates} (read) and {@code run_update_trial} (write, rate limited
 * by the service). The trial only boots an isolated copy of the server; rolling out stays a human decision in the panel.
 * The platform registers them once at start-up, before the MCP service is built. Platform free.
 */
public final class UpdateTools {
    public static final String READ_PERMISSION = "dash.web.updates.read";
    public static final String WRITE_PERMISSION = "dash.web.updates.write";

    private UpdateTools() {
    }

    public static void register() {
        McpStandardTools.registerExtra(listUpdates());
        if (trialAvailable()) {
            McpStandardTools.registerExtra(runTrial());
        }
    }

    private static boolean trialAvailable() {
        UpdateBackend b = UpdateBackend.Holder.current();
        return b == null || b.trialAvailable();
    }

    public static void unregister() {
        McpStandardTools.unregisterExtra("list_updates");
        McpStandardTools.unregisterExtra("run_update_trial");
    }

    static McpTool listUpdates() {
        return new McpTool("list_updates", dash.web.Words.pick("Plugin updates", "Mod updates"),
                dash.web.Words.pick("Installed plugins that have a newer version on Modrinth (or a configured GitHub repository) with the installed and the new ", "Installed mods that have a newer version on Modrinth (or a configured GitHub repository) with the installed and the new ")
                        + "version, release type, release date, changelog and whether it is compatible with this server, plus the state of every update "
                        + (trialAvailable() ? "trial, rollout and rollback." : "installation and rollback.") + " Read-only: it changes nothing. Use refresh=true to ask Modrinth again (rate limited).",
                object(props("refresh", bool("Ask the update sources again before answering.", false))),
                true, false, true, ApiScope.READ_STATUS, List.of(READ_PERMISSION), (c, a) -> {
                    UpdateService s = UpdateService.current();
                    if (s == null) {
                        return McpResult.error(dash.web.Words.pick("The plugin update manager is not running.", "The mod update manager is not running."));
                    }
                    if (Boolean.TRUE.equals(a.get("refresh")) || s.discovery() == null) {
                        s.discover(c.owner(), c.clientIp(), false);
                    }
                    return McpResult.okJson(UpdateJson.overview(s, false));
                });
    }

    static McpTool runTrial() {
        return new McpTool("run_update_trial", dash.web.Words.pick("Test plugin updates in an isolated boot", "Test mod updates in an isolated boot"),
                dash.web.Words.pick("Downloads the newer version of the named plugins (hash-verified from Modrinth or GitHub), boots an isolated copy of the server ", "Downloads the newer version of the named mods (hash-verified from Modrinth or GitHub), boots an isolated copy of the server ")
                        + "with them on a free loopback port and reports PASS or FAIL with the console evidence. The live server is never touched. "
                        + "It does not install anything: a human rolls out a passed update in the panel. Returns at once; poll list_updates for the "
                        + "result (a trial takes one to three minutes). Rate limited; one trial runs at a time.",
                object(props("plugins", string(dash.web.Words.pick("Plugin names with an update, separated by commas.", "Mod names with an update, separated by commas."), 1, 500)), "plugins"),
                false, false, false, ApiScope.WRITE_SETTINGS, List.of(WRITE_PERMISSION), (c, a) -> {
                    UpdateService s = UpdateService.current();
                    if (s == null) {
                        return McpResult.error(dash.web.Words.pick("The plugin update manager is not running.", "The mod update manager is not running."));
                    }
                    List<String> names = new ArrayList<>(UpdateSettings.parseList(String.valueOf(a.get("plugins"))));
                    if (s.discovery() == null) {
                        s.discover(c.owner(), c.clientIp(), false);
                    }
                    UpdateService.StartResult r = s.startTrial(names, c.owner(), c.clientIp());
                    c.note().append("plugins=").append(String.join(",", names));
                    if (!r.ok()) {
                        return McpResult.error(r.message());
                    }
                    return McpResult.okJson(Map.of("started", true, "message", r.message(), "batch", r.batchId(), "jobs", new ArrayList<Object>(r.jobIds())));
                });
    }
}
