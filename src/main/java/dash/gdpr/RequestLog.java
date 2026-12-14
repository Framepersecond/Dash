package dash.gdpr;

import dash.mcp.McpJson;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * The request log: who exported, previewed or erased which person's data when and why. It holds no content and no names: the
 * person is only the pseudonym token. One JSON object per line, append only. Platform free.
 */
public final class RequestLog {
    public record Entry(long time, String actor, String kind, String subject, String reason, String result) {
    }

    private final Path file;

    public RequestLog(Path file) {
        this.file = file;
    }

    public synchronized void add(long time, String actor, String kind, String subject, String reason, String result) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("time", time);
        m.put("actor", clip(actor, 64));
        m.put("kind", clip(kind, 32));
        m.put("subject", clip(subject, 32));
        m.put("reason", clip(reason, 300));
        m.put("result", clip(result, 300));
        try {
            Files.createDirectories(file.getParent());
            Files.writeString(file, McpJson.write(m) + "\n", StandardCharsets.UTF_8, StandardOpenOption.CREATE, StandardOpenOption.APPEND);
        } catch (IOException ex) {
            // the audit entry of the request is the second record
        }
    }

    /** Newest first. */
    public synchronized List<Entry> recent(int limit) {
        List<Entry> out = new ArrayList<>();
        try {
            if (!Files.isRegularFile(file) || Files.size(file) > 20_000_000L) {
                return out;
            }
            List<String> lines = Files.readAllLines(file, StandardCharsets.UTF_8);
            for (int i = lines.size() - 1; i >= 0 && out.size() < limit; i--) {
                try {
                    Map<String, Object> m = McpJson.parseObject(lines.get(i));
                    out.add(new Entry(((Number) m.get("time")).longValue(), String.valueOf(m.get("actor")), String.valueOf(m.get("kind")),
                            String.valueOf(m.get("subject")), String.valueOf(m.get("reason")), String.valueOf(m.get("result"))));
                } catch (RuntimeException ignored) {
                    // damaged line
                }
            }
        } catch (IOException ex) {
            // empty
        }
        return out;
    }

    private static String clip(String text, int max) {
        String t = text == null ? "" : text.replaceAll("\\p{Cntrl}", " ").strip();
        return t.length() > max ? t.substring(0, max) : t;
    }
}
