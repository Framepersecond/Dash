package dash.mcp;

import dash.ai.AiRedactor;
import dash.api.ApiKey;
import dash.api.ApiKeyStore;
import dash.api.TokenApiV1;
import dash.bridge.BridgeSecurity;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * The MCP server without HTTP: protocol, tool catalog, switches and the per-call pipeline (platform free).
 *
 * <p>Every call, whatever the tool, runs through {@link #call} in this order: the tool is switched on; the token
 * holds the tool's scope and its owner holds the permissions <i>now</i> ({@code TokenApiV1.authorize}); the executor
 * runs (token-API tools run the full token-API pipeline again with their own rules: deny list, guardrails, reasons);
 * the output is <b>redacted</b> (every string, structurally, so the JSON stays valid) and <b>capped</b>; one audit
 * entry and one call-log entry are written.
 */
public final class McpService {

    /** Output cap in characters; longer results are cut with a notice and lose their structuredContent. */
    public static final int MAX_RESULT_CHARS = 60_000;

    private static final String INSTRUCTIONS = "Dash is the admin panel of a Minecraft server. These tools read its state and, with the right token scopes, "
            + "act on it: players, console, backups, files, Autopilot. Every action is audited and runs with the permissions of the human who "
            + "owns the token. Guardrails can refuse an action or require another operator's approval; do not work around a refusal, tell the human. "
            + "Give a clear reason whenever a tool asks for one. Start with get_server_status.";

    private final McpServices services;
    private final McpState state;
    private final List<McpTool> tools;
    private final List<McpResource> resources;
    private final McpProtocol protocol;

    public McpService(McpServices services, McpState state, List<McpTool> tools, List<McpResource> resources, String version) {
        this.services = services;
        this.state = state;
        this.tools = List.copyOf(tools);
        this.resources = List.copyOf(resources);
        this.protocol = new McpProtocol("dash", version, INSTRUCTIONS);
    }

    /** The standard catalog. */
    public McpService(McpServices services, McpState state, String version) {
        this(services, state, McpStandardTools.all(), McpStandardTools.resources(), version);
    }

    public McpProtocol protocol() {
        return protocol;
    }

    public McpState state() {
        return state;
    }

    public List<McpTool> catalog() {
        return tools;
    }

    public McpServices services() {
        return services;
    }

    public McpProtocol.Session session(ApiKey key, String clientIp) {
        return new CallSession(key, clientIp == null ? "" : clientIp);
    }

    /** Audit entry outside a tool call (refused requests, rate limit). */
    public void audit(String action, String detail, String actor, String ip) {
        services.tokenApi().auditEvent(action, detail, actor, ip);
    }

    private McpTool find(String name) {
        for (McpTool tool : tools) {
            if (tool.name().equals(name)) {
                return tool;
            }
        }
        return null;
    }

    private final class CallSession implements McpProtocol.Session {
        private final ApiKey key;
        private final String ip;

        CallSession(ApiKey key, String ip) {
            this.key = key;
            this.ip = ip;
        }

        @Override
        public List<McpTool> tools() {
            List<McpTool> visible = new ArrayList<>();
            for (McpTool tool : tools) {
                if (state.toolEnabled(tool.name()) && key.hasScope(tool.scope())) {
                    visible.add(tool);
                }
            }
            return visible;
        }

        @Override
        public McpTool tool(String name) {
            McpTool tool = find(name);
            return tool != null && state.toolEnabled(tool.name()) ? tool : null;
        }

        @Override
        public McpResult call(McpTool tool, Map<String, Object> arguments) {
            return run(key, ip, tool, arguments, "tool");
        }

        @Override
        public List<McpResource> resources() {
            List<McpResource> visible = new ArrayList<>();
            for (McpResource resource : resources) {
                McpTool tool = find(resource.toolName());
                if (tool != null && state.toolEnabled(tool.name()) && key.hasScope(tool.scope())) {
                    visible.add(resource);
                }
            }
            return visible;
        }

        @Override
        public McpResource resource(String uri) {
            for (McpResource resource : resources()) {
                if (resource.uri().equals(uri)) {
                    return resource;
                }
            }
            return null;
        }

        @Override
        public McpResult read(McpResource resource) {
            McpTool tool = find(resource.toolName());
            if (tool == null || !state.toolEnabled(tool.name())) {
                return McpResult.error("Resource not available.");
            }
            return run(key, ip, tool, new LinkedHashMap<>(resource.arguments()), "resource " + resource.uri());
        }
    }

    // ------------------------------------------------------------------ the pipeline

    McpResult run(ApiKey key, String ip, McpTool tool, Map<String, Object> arguments, String via) {
        long started = System.currentTimeMillis();
        McpToolContext context = new McpToolContext(key, ip, services);
        String status;
        McpResult result;
        TokenApiV1.Response denied = null;
        try {
            denied = services.tokenApi().authorize(key, tool.scope(), tool.permissions());
        } catch (RuntimeException ex) {
            result = McpResult.error("The access check failed, nothing was done.");
            return finish(key, ip, tool, arguments, via, started, "error", result, context);
        }
        if (denied != null) {
            result = McpResult.error(deniedMessage(denied));
            status = "denied";
        } else {
            try {
                result = tool.executor().run(context, arguments);
                status = result.error() ? "error" : "ok";
            } catch (RuntimeException ex) {
                result = McpResult.error("The tool failed safely. Details are in the server log.");
                status = "error";
                context.note().append(" exception=").append(ex.getClass().getSimpleName());
            }
        }
        return finish(key, ip, tool, arguments, via, started, status, result, context);
    }

    private McpResult finish(ApiKey key, String ip, McpTool tool, Map<String, Object> arguments, String via, long started,
            String status, McpResult raw, McpToolContext context) {
        McpResult safe = sanitize(raw, MAX_RESULT_CHARS);
        long millis = System.currentTimeMillis() - started;
        String note = TokenApiV1Notes.clean(context.note().toString(), 300);
        String argsHash = BridgeSecurity.sha256Hex(McpJson.write(arguments)).substring(0, 16);
        try {
            services.tokenApi().auditEvent("MCP_CALL", "MCP " + via + " " + tool.name() + " token " + ApiKeyStore.auditLabel(key)
                    + " status=" + status + " args=" + argsHash + " ms=" + millis + (note.isEmpty() ? "" : " " + note),
                    key.owner(), ip);
        } catch (RuntimeException ignored) {
            // auditing never breaks a call
        }
        state.record(new McpState.CallEntry(System.currentTimeMillis(), tool.name(), key.label(), key.owner(), status, millis,
                note.isEmpty() ? (safe.error() ? firstLine(safe.text()) : "") : note));
        return safe;
    }

    private static String deniedMessage(TokenApiV1.Response denied) {
        String body = denied.body();
        try {
            Map<String, Object> parsed = McpJson.parseObject(body);
            return "Access denied: " + parsed.get("message") + " [" + parsed.get("error") + "]";
        } catch (McpJson.ParseException ex) {
            return "Access denied.";
        }
    }

    private static String firstLine(String text) {
        String line = text.lines().findFirst().orElse("");
        return line.length() > 120 ? line.substring(0, 120) : line;
    }

    // ------------------------------------------------------------------ output safety

    /** Redacts every string of the result and applies the size cap. */
    static McpResult sanitize(McpResult result, int maxChars) {
        Map<String, Object> structured = null;
        String text;
        if (result.structured() != null && !result.error()) {
            structured = McpJson.asObject(redact(result.structured()));
            text = McpJson.write(structured);
        } else {
            text = AiRedactor.redact(result.text(), 1_000_000);
        }
        if (text.length() > maxChars) {
            String cut = text.substring(0, maxChars);
            text = cut + "\n[TRUNCATED: the result was longer than " + maxChars
                    + " characters. Ask for less (smaller limit or lines) or page through it.]";
            structured = null; // a cut-off JSON object is not valid structured content
        }
        return new McpResult(text, structured, result.error());
    }

    @SuppressWarnings("unchecked")
    static Object redact(Object value) {
        if (value instanceof String s) {
            return AiRedactor.redact(s, 1_000_000);
        }
        if (value instanceof Map<?, ?> map) {
            Map<String, Object> copy = new LinkedHashMap<>();
            for (Map.Entry<String, Object> entry : ((Map<String, Object>) map).entrySet()) {
                copy.put(entry.getKey(), redact(entry.getValue()));
            }
            return copy;
        }
        if (value instanceof List<?> list) {
            List<Object> copy = new ArrayList<>(list.size());
            for (Object item : list) {
                copy.add(redact(item));
            }
            return copy;
        }
        return value;
    }

    /** One line of text safe for audit lines. */
    private static final class TokenApiV1Notes {
        static String clean(String value, int max) {
            if (value == null) {
                return "";
            }
            StringBuilder out = new StringBuilder(Math.min(value.length(), max));
            for (int i = 0; i < value.length() && out.length() < max; i++) {
                char c = value.charAt(i);
                out.append(Character.isISOControl(c) ? ' ' : c);
            }
            return out.toString().trim();
        }
    }
}
