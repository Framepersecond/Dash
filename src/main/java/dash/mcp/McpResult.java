package dash.mcp;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * What a tool returns: text for the model (always), the same data as {@code structuredContent} when it is a JSON
 * object, and {@code isError} for a failure of the tool itself (as opposed to a protocol error). Platform free.
 */
public record McpResult(String text, Map<String, Object> structured, boolean error) {

    public McpResult {
        text = text == null ? "" : text;
    }

    public static McpResult ok(String text) {
        return new McpResult(text, null, false);
    }

    /** A JSON object result: the text is its serialization, as the MCP specification recommends. */
    public static McpResult okJson(Map<String, Object> structured) {
        return new McpResult(McpJson.write(structured), structured, false);
    }

    public static McpResult error(String message) {
        return new McpResult(message, null, true);
    }

    /** The {@code result} object of a {@code tools/call} response. */
    public Map<String, Object> toMap() {
        Map<String, Object> map = new LinkedHashMap<>();
        List<Object> content = new ArrayList<>();
        content.add(McpJson.obj("type", "text", "text", text));
        map.put("content", content);
        if (structured != null && !error) {
            map.put("structuredContent", structured);
        }
        map.put("isError", error);
        return map;
    }
}
