package dash.offsite;

import dash.api.ApiScope;
import dash.mcp.McpResult;
import dash.mcp.McpTool;

import java.util.ArrayDeque;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static dash.mcp.JsonSchema.object;
import static dash.mcp.JsonSchema.props;

/** The MCP tools of the offsite module: {@code offsite_status} (read) and {@code offsite_test} (write, rate limited). */
public final class OffsiteMcpTools {
    private static final int TESTS_PER_HOUR = 3;
    private static final ArrayDeque<Long> TEST_CALLS = new ArrayDeque<>();

    private OffsiteMcpTools() {
    }

    public static List<McpTool> tools() {
        return List.of(
                new McpTool("offsite_status", "Offsite backup status",
                        "State of the offsite (off-server, encrypted) backups: whether they are on, the target kind, the key fingerprint, the upload queue, "
                                + "the last upload and the last automatic restore test with its steps. Never contains credentials. Read-only.",
                        object(props()), true, false, true, ApiScope.READ_BACKUPS, List.of("dash.web.backups.read"),
                        (c, a) -> {
                            OffsiteService service = OffsiteService.Holder.current();
                            if (service == null) {
                                return McpResult.error("Offsite backups are not available (the feature is not running).");
                            }
                            Map<String, Object> status = new LinkedHashMap<>(service.status());
                            return McpResult.okJson(status);
                        }),
                new McpTool("offsite_test", "Test the offsite backup restore",
                        "Starts the restore test of the offsite copy: the newest offsite backup is downloaded, decrypted, unpacked into a temporary folder "
                                + "and checked (world files, level.dat, configuration). The live server is not touched. It runs in the background and can take "
                                + "minutes: call offsite_status afterwards and read lastTest. At most 3 calls per hour; a failure alerts the staff.",
                        object(props()), false, false, false, ApiScope.WRITE_BACKUPS, List.of("dash.web.backups.create"),
                        (c, a) -> {
                            OffsiteService service = OffsiteService.Holder.current();
                            if (service == null) {
                                return McpResult.error("Offsite backups are not available (the feature is not running).");
                            }
                            if (!allow()) {
                                return McpResult.error("Rate limit: at most " + TESTS_PER_HOUR + " restore tests per hour through MCP.");
                            }
                            c.note().append("offsite restore test");
                            OffsiteService.Result r = service.testNow("mcp:" + c.owner());
                            return r.ok() ? McpResult.ok(r.message()) : McpResult.error(r.message());
                        }));
    }

    private static synchronized boolean allow() {
        long now = System.currentTimeMillis();
        while (!TEST_CALLS.isEmpty() && now - TEST_CALLS.peekFirst() > 3_600_000L) {
            TEST_CALLS.pollFirst();
        }
        if (TEST_CALLS.size() >= TESTS_PER_HOUR) {
            return false;
        }
        TEST_CALLS.addLast(now);
        return true;
    }

    /** For tests. */
    static synchronized void resetLimit() {
        TEST_CALLS.clear();
    }
}
