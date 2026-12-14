package dash.mcp;

import dash.api.ApiScope;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * One tool: stable name, a description written for models, a strict input schema, behaviour annotations, the token
 * scope and owner permissions it needs, and the executor. Platform free.
 *
 * @param readOnly    the tool changes nothing (MCP {@code readOnlyHint})
 * @param destructive the tool can lose or alter data or affect players (MCP {@code destructiveHint}; only meaningful
 *                    for tools that are not read-only)
 * @param idempotent  repeating the call with the same arguments has no further effect
 * @param permissions panel permissions the owner must hold at the moment of the call
 */
public record McpTool(String name, String title, String description, Map<String, Object> inputSchema,
        boolean readOnly, boolean destructive, boolean idempotent, ApiScope scope, List<String> permissions,
        Executor executor) {

    @FunctionalInterface
    public interface Executor {
        McpResult run(McpToolContext context, Map<String, Object> arguments);
    }

    public McpTool {
        permissions = List.copyOf(permissions);
    }

    /** The entry of {@code tools/list}. */
    public Map<String, Object> toDescriptor() {
        Map<String, Object> annotations = new LinkedHashMap<>();
        annotations.put("title", title);
        annotations.put("readOnlyHint", readOnly);
        annotations.put("destructiveHint", !readOnly && destructive);
        annotations.put("idempotentHint", idempotent);
        annotations.put("openWorldHint", Boolean.FALSE);
        Map<String, Object> descriptor = new LinkedHashMap<>();
        descriptor.put("name", name);
        descriptor.put("title", title);
        descriptor.put("description", description);
        descriptor.put("inputSchema", inputSchema);
        descriptor.put("annotations", annotations);
        return descriptor;
    }
}
