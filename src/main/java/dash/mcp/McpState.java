package dash.mcp;

import dash.security.FilePermissions;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Deque;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

/**
 * The switches of the MCP server and its call log, shared by the HTTP handler and the "AI access" page (platform
 * free). One instance per folder ({@link #forDir}), persisted in {@code mcp-access.properties}.
 *
 * <ul>
 *   <li><b>enabled</b> - the kill switch. Default {@code false}: a fresh install answers 404 on {@code /mcp}.</li>
 *   <li><b>disabled tools</b> - tools the admin switched off one by one (they vanish from {@code tools/list} and
 *       cannot be called).</li>
 *   <li><b>allowed origins</b> - browser origins that may call {@code /mcp} (empty: only the panel's own public
 *       address and loopback pages on a loopback address).</li>
 *   <li><b>rate</b> - default requests per minute for a token that has no limit of its own.</li>
 *   <li>the <b>call log</b>: the last {@value #LOG_SIZE} calls, in memory (the audit log keeps the full history).</li>
 * </ul>
 */
public final class McpState {

    public static final int LOG_SIZE = 100;
    public static final int DEFAULT_RATE = 120;
    public static final int MAX_RATE = 3000;
    static final String FILE_NAME = "mcp-access.properties";

    /** One entry of the call log. {@code status} is ok, error, denied or invalid. */
    public record CallEntry(long time, String tool, String token, String owner, String status, long millis,
            String summary) {
    }

    private static final Map<String, McpState> INSTANCES = new ConcurrentHashMap<>();

    private final Path file;
    private volatile boolean enabled;
    private volatile Set<String> disabledTools = Set.of();
    private volatile List<String> allowedOrigins = List.of();
    private volatile int rate = DEFAULT_RATE;
    private final Deque<CallEntry> log = new ArrayDeque<>();

    public McpState(Path dir) {
        this.file = dir.resolve(FILE_NAME);
        load();
    }

    /** The shared instance for this folder, so the handler and the page never write the file from two objects. */
    public static McpState forDir(Path dir) {
        return INSTANCES.computeIfAbsent(dir.toAbsolutePath().normalize().toString(), key -> new McpState(dir));
    }

    // ------------------------------------------------------------------ switches

    public boolean enabled() {
        return enabled;
    }

    public synchronized void setEnabled(boolean value) {
        enabled = value;
        save();
    }

    public boolean toolEnabled(String name) {
        return !disabledTools.contains(name);
    }

    public Set<String> disabledTools() {
        return disabledTools;
    }

    public synchronized void setToolEnabled(String name, boolean value) {
        Set<String> copy = new LinkedHashSet<>(disabledTools);
        if (value) {
            copy.remove(name);
        } else {
            copy.add(name);
        }
        disabledTools = Set.copyOf(copy);
        save();
    }

    public List<String> allowedOrigins() {
        return allowedOrigins;
    }

    public synchronized void setAllowedOrigins(List<String> origins) {
        allowedOrigins = List.copyOf(origins);
        save();
    }

    public int ratePerMinute() {
        return rate;
    }

    public synchronized void setRatePerMinute(int value) {
        rate = Math.max(1, Math.min(MAX_RATE, value));
        save();
    }

    // ------------------------------------------------------------------ call log

    public void record(CallEntry entry) {
        synchronized (log) {
            log.addFirst(entry);
            while (log.size() > LOG_SIZE) {
                log.removeLast();
            }
        }
    }

    /** Newest first. */
    public List<CallEntry> calls() {
        synchronized (log) {
            return Collections.unmodifiableList(new ArrayList<>(log));
        }
    }

    public void clearCalls() {
        synchronized (log) {
            log.clear();
        }
    }

    // ------------------------------------------------------------------ persistence

    private void load() {
        try {
            if (!Files.isRegularFile(file) || Files.size(file) > 64 * 1024L) {
                return;
            }
            for (String line : Files.readAllLines(file, StandardCharsets.UTF_8)) {
                int eq = line.indexOf('=');
                if (eq <= 0 || line.startsWith("#")) {
                    continue;
                }
                String key = line.substring(0, eq).trim();
                String value = line.substring(eq + 1).trim();
                switch (key) {
                    case "enabled" -> enabled = "true".equalsIgnoreCase(value);
                    case "disabled-tools" -> disabledTools = Set.copyOf(split(value));
                    case "allowed-origins" -> allowedOrigins = List.copyOf(split(value));
                    case "rate" -> {
                        try {
                            rate = Math.max(1, Math.min(MAX_RATE, Integer.parseInt(value)));
                        } catch (NumberFormatException ignored) {
                            rate = DEFAULT_RATE;
                        }
                    }
                    default -> {
                    }
                }
            }
        } catch (IOException | RuntimeException ignored) {
            // an unreadable file leaves the safe defaults: MCP off
        }
    }

    private static List<String> split(String value) {
        List<String> out = new ArrayList<>();
        for (String part : value.split("[,\\s]+")) {
            if (!part.isBlank()) {
                out.add(part.trim());
            }
        }
        return out;
    }

    private void save() {
        Path temp = file.resolveSibling(FILE_NAME + ".tmp");
        try {
            Files.createDirectories(file.getParent());
            List<String> lines = List.of(
                    "# Dash AI access (MCP). Managed by the panel page \"AI access\".",
                    "enabled=" + enabled,
                    "disabled-tools=" + String.join(",", new java.util.TreeSet<>(disabledTools)),
                    "allowed-origins=" + String.join(",", allowedOrigins),
                    "rate=" + rate);
            Files.write(temp, lines, StandardCharsets.UTF_8);
            try {
                Files.move(temp, file, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
            } catch (AtomicMoveNotSupportedException ignored) {
                Files.move(temp, file, StandardCopyOption.REPLACE_EXISTING);
            }
            FilePermissions.ownerReadWrite(file);
        } catch (IOException | RuntimeException ex) {
            try {
                Files.deleteIfExists(temp);
            } catch (IOException ignored) {
                // nothing more to do
            }
        }
    }
}
