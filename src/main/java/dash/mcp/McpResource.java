package dash.mcp;

import java.util.Map;

/** A read-only resource: a fixed address that runs one tool with fixed arguments (same checks, same audit). */
public record McpResource(String uri, String name, String description, String toolName, Map<String, Object> arguments) {

    public static final String MIME_TYPE = "application/json";

    public Map<String, Object> toDescriptor() {
        return McpJson.obj("uri", uri, "name", name, "description", description, "mimeType", MIME_TYPE);
    }
}
