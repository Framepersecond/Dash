package dash.mcp;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * The JSON-RPC 2.0 layer of the Model Context Protocol (Streamable HTTP transport, no server push), platform free
 * and free of HTTP types: it turns one request body into one {@link Reply}.
 *
 * <p>Supported: {@code initialize} (protocol version negotiation), {@code notifications/*} (no answer),
 * {@code ping}, {@code tools/list}, {@code tools/call}, {@code resources/list}, {@code resources/templates/list},
 * {@code resources/read}. Everything else is {@code -32601 Method not found}. Batches are refused (the 2025-06-18
 * revision removed them), as are {@code null} ids. Notifications and responses from the client are accepted with
 * {@code 202} and no body.
 *
 * <p>Errors: parse errors, invalid requests and batches answer HTTP 400 with {@code id:null}; errors tied to a valid
 * request answer HTTP 200 with the JSON-RPC error object. Unknown or switched-off tools and arguments that violate
 * the input schema are protocol errors ({@code -32602}); everything a tool does wrong at run time (refused scope,
 * guardrail, failed command) is a normal result with {@code isError:true}.
 */
public final class McpProtocol {

    public static final String LATEST_VERSION = "2025-06-18";
    public static final List<String> SUPPORTED_VERSIONS = List.of("2025-06-18", "2025-03-26");
    /** Assumed when a client sends no {@code MCP-Protocol-Version} header (the 2025-03-26 rule). */
    public static final String DEFAULT_VERSION = "2025-03-26";

    public static final int PARSE_ERROR = -32700;
    public static final int INVALID_REQUEST = -32600;
    public static final int METHOD_NOT_FOUND = -32601;
    public static final int INVALID_PARAMS = -32602;
    public static final int INTERNAL_ERROR = -32603;
    public static final int RESOURCE_NOT_FOUND = -32002;

    /** What the protocol needs from the caller's context; the implementation applies scope, switches and audit. */
    public interface Session {
        /** Tools this caller may see: switched on and within the token's scopes. */
        List<McpTool> tools();

        /** A tool this caller may call, or null (unknown or switched off: indistinguishable). */
        McpTool tool(String name);

        /** Runs a tool. Never throws; failures are results with {@code isError}. */
        McpResult call(McpTool tool, Map<String, Object> arguments);

        List<McpResource> resources();

        McpResource resource(String uri);

        McpResult read(McpResource resource);
    }

    /** HTTP status and body ({@code null} body = send nothing, used with 202). */
    public record Reply(int status, String body) {
        public static Reply accepted() {
            return new Reply(202, null);
        }
    }

    private final String serverName;
    private final String serverVersion;
    private final String instructions;

    public McpProtocol(String serverName, String serverVersion, String instructions) {
        this.serverName = serverName;
        this.serverVersion = serverVersion;
        this.instructions = instructions;
    }

    public Reply handle(String body, Session session) {
        Object parsed;
        try {
            parsed = McpJson.parse(body);
        } catch (McpJson.ParseException ex) {
            return error(400, null, PARSE_ERROR, "Parse error: " + ex.getMessage(), null);
        }
        if (parsed instanceof List<?>) {
            return error(400, null, INVALID_REQUEST,
                    "Batch requests are not supported. Send one JSON-RPC message per HTTP request.", null);
        }
        Map<String, Object> message = McpJson.asObject(parsed);
        if (message == null) {
            return error(400, null, INVALID_REQUEST, "A JSON-RPC message must be a JSON object.", null);
        }
        if (!"2.0".equals(message.get("jsonrpc"))) {
            return error(400, null, INVALID_REQUEST, "The field \"jsonrpc\" must be \"2.0\".", null);
        }
        Object method = message.get("method");
        boolean hasId = message.containsKey("id");
        Object id = message.get("id");
        if (method == null) {
            // A response from the client to a server request (we never send any): accept and ignore.
            if (hasId && (message.containsKey("result") || message.containsKey("error"))) {
                return Reply.accepted();
            }
            return error(400, null, INVALID_REQUEST, "Missing \"method\".", null);
        }
        if (!(method instanceof String methodName) || methodName.isEmpty() || methodName.length() > 100) {
            return error(400, null, INVALID_REQUEST, "\"method\" must be a string.", null);
        }
        if (!hasId) {
            return Reply.accepted(); // notification: never answered, whatever it is
        }
        if (!(id instanceof String) && !(id instanceof Long)) {
            return error(400, null, INVALID_REQUEST, "\"id\" must be a string or an integer (null is not allowed).", null);
        }
        if (id instanceof String text && text.length() > 200) {
            return error(400, null, INVALID_REQUEST, "\"id\" is too long.", null);
        }
        Object params = message.get("params");
        if (message.containsKey("params") && !(params instanceof Map<?, ?>)) {
            return error(200, id, INVALID_PARAMS, "\"params\" must be an object.", null);
        }
        Map<String, Object> p = params == null ? new LinkedHashMap<>() : McpJson.asObject(params);
        try {
            return switch (methodName) {
                case "initialize" -> initialize(id, p);
                case "ping" -> result(id, new LinkedHashMap<>());
                case "tools/list" -> toolsList(id, p, session);
                case "tools/call" -> toolsCall(id, p, session);
                case "resources/list" -> resourcesList(id, p, session);
                case "resources/templates/list" -> result(id, McpJson.obj("resourceTemplates", new ArrayList<>()));
                case "resources/read" -> resourcesRead(id, p, session);
                default -> error(200, id, METHOD_NOT_FOUND, "Method not found: " + printable(methodName), null);
            };
        } catch (RuntimeException ex) {
            return error(200, id, INTERNAL_ERROR, "Internal error.", null);
        }
    }

    // ------------------------------------------------------------------ methods

    private Reply initialize(Object id, Map<String, Object> p) {
        Object requested = p.get("protocolVersion");
        if (!(requested instanceof String version) || version.isEmpty()) {
            return error(200, id, INVALID_PARAMS, "initialize needs the string \"protocolVersion\".", null);
        }
        if (p.containsKey("capabilities") && McpJson.asObject(p.get("capabilities")) == null) {
            return error(200, id, INVALID_PARAMS, "\"capabilities\" must be an object.", null);
        }
        String negotiated = SUPPORTED_VERSIONS.contains(version) ? version : LATEST_VERSION;
        Map<String, Object> capabilities = McpJson.obj(
                "tools", McpJson.obj("listChanged", false),
                "resources", McpJson.obj("subscribe", false, "listChanged", false));
        Map<String, Object> result = McpJson.obj(
                "protocolVersion", negotiated,
                "capabilities", capabilities,
                "serverInfo", McpJson.obj("name", serverName, "title", "Dash", "version", serverVersion),
                "instructions", instructions);
        return result(id, result);
    }

    private Reply toolsList(Object id, Map<String, Object> p, Session session) {
        Reply bad = noCursor(id, p);
        if (bad != null) {
            return bad;
        }
        List<Object> tools = new ArrayList<>();
        for (McpTool tool : session.tools()) {
            tools.add(tool.toDescriptor());
        }
        return result(id, McpJson.obj("tools", tools));
    }

    private Reply toolsCall(Object id, Map<String, Object> p, Session session) {
        Object name = p.get("name");
        if (!(name instanceof String toolName) || toolName.isEmpty()) {
            return error(200, id, INVALID_PARAMS, "tools/call needs the string \"name\".", null);
        }
        Object arguments = p.get("arguments");
        if (p.containsKey("arguments") && arguments != null && McpJson.asObject(arguments) == null) {
            return error(200, id, INVALID_PARAMS, "\"arguments\" must be an object.", null);
        }
        McpTool tool = session.tool(toolName);
        if (tool == null) {
            return error(200, id, INVALID_PARAMS, "Unknown tool: " + printable(toolName), null);
        }
        Map<String, Object> args = arguments == null ? new LinkedHashMap<>() : McpJson.asObject(arguments);
        List<String> problems = JsonSchema.validate(tool.inputSchema(), args);
        if (!problems.isEmpty()) {
            return error(200, id, INVALID_PARAMS, "Invalid arguments for " + tool.name() + ": " + String.join("; ", problems),
                    McpJson.obj("errors", new ArrayList<Object>(problems)));
        }
        return result(id, session.call(tool, args).toMap());
    }

    private Reply resourcesList(Object id, Map<String, Object> p, Session session) {
        Reply bad = noCursor(id, p);
        if (bad != null) {
            return bad;
        }
        List<Object> resources = new ArrayList<>();
        for (McpResource resource : session.resources()) {
            resources.add(resource.toDescriptor());
        }
        return result(id, McpJson.obj("resources", resources));
    }

    private Reply resourcesRead(Object id, Map<String, Object> p, Session session) {
        Object uri = p.get("uri");
        if (!(uri instanceof String address) || address.isEmpty()) {
            return error(200, id, INVALID_PARAMS, "resources/read needs the string \"uri\".", null);
        }
        McpResource resource = session.resource(address);
        if (resource == null) {
            return error(200, id, RESOURCE_NOT_FOUND, "Resource not found: " + printable(address),
                    McpJson.obj("uri", address.length() > 200 ? address.substring(0, 200) : address));
        }
        McpResult result = session.read(resource);
        if (result.error()) {
            return error(200, id, INTERNAL_ERROR, result.text(), null);
        }
        List<Object> contents = new ArrayList<>();
        contents.add(McpJson.obj("uri", resource.uri(), "mimeType", McpResource.MIME_TYPE, "text", result.text()));
        return result(id, McpJson.obj("contents", contents));
    }

    private Reply noCursor(Object id, Map<String, Object> p) {
        Object cursor = p.get("cursor");
        if (cursor != null && !(cursor instanceof String text && text.isEmpty())) {
            return error(200, id, INVALID_PARAMS, "Invalid cursor: this server returns every entry in one page.", null);
        }
        return null;
    }

    // ------------------------------------------------------------------ replies

    private static Reply result(Object id, Map<String, Object> result) {
        return new Reply(200, McpJson.write(McpJson.obj("jsonrpc", "2.0", "id", id, "result", result)));
    }

    /** A JSON-RPC error reply; also used by the HTTP layer for failures that happen before parsing. */
    public static Reply error(int status, Object id, int code, String message, Map<String, Object> data) {
        Map<String, Object> error = McpJson.obj("code", (long) code, "message", message);
        if (data != null) {
            error.put("data", data);
        }
        return new Reply(status, McpJson.write(McpJson.obj("jsonrpc", "2.0", "id", id, "error", error)));
    }

    private static String printable(String text) {
        String clean = text.replaceAll("\\p{Cntrl}", " ");
        return clean.length() > 80 ? clean.substring(0, 80) + "..." : clean;
    }
}
