package dash.modules;

import dash.mcp.McpJson;
import dash.modules.ModuleExpr.Problem;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/** What one module remembers: values of the server and of each player, kept in one JSON file. Server thread only. */
final class ModuleData {
    private static final int MAX_FILE = 16 * 1024 * 1024;

    private final Path file; // null: only in memory (test mode)
    private final Map<String, Object> server;
    private final Map<String, Object> players;
    private boolean dirty;
    /** Players somebody looked at since the last question of {@link ModuleShare}. */
    private final java.util.Set<UUID> touched = new java.util.LinkedHashSet<>();

    private ModuleData(Path file, Map<String, Object> server, Map<String, Object> players) {
        this.file = file;
        this.server = server;
        this.players = players;
    }

    static ModuleData memory() {
        return new ModuleData(null, new LinkedHashMap<>(), new LinkedHashMap<>());
    }

    /** Reads the file. A damaged one is kept next to it and the module starts empty, so nothing is lost silently. */
    static ModuleData load(Path file, java.util.function.Consumer<String> warn) {
        if (Files.exists(file)) {
            try {
                Map<String, Object> all = McpJson.parseObject(Files.readString(file, StandardCharsets.UTF_8));
                return new ModuleData(file, map(all.get("server")), map(all.get("players")));
            } catch (IOException | RuntimeException ex) {
                Path kept = file.resolveSibling(file.getFileName() + ".damaged-" + System.currentTimeMillis());
                try {
                    Files.move(file, kept);
                } catch (IOException ignored) {
                    // reading failed already; the next save reports the problem
                }
                warn.accept("The saved data of the module " + file.getFileName() + " could not be read. It was kept as " + kept.getFileName() + ".");
            }
        }
        return new ModuleData(file, new LinkedHashMap<>(), new LinkedHashMap<>());
    }

    private static Map<String, Object> map(Object value) {
        Map<String, Object> map = McpJson.asObject(value);
        return map == null ? new LinkedHashMap<>() : map;
    }

    Map<String, Object> server() {
        return server;
    }

    Map<String, Object> player(UUID id) {
        touched.add(id);
        Object known = players.get(id.toString());
        if (known instanceof Map<?, ?>) {
            return map(known);
        }
        Map<String, Object> fresh = new LinkedHashMap<>();
        players.put(id.toString(), fresh);
        return fresh;
    }

    boolean knows(UUID id) {
        return players.containsKey(id.toString());
    }

    /** Remembers the current name, so lists in the panel can show it. */
    void name(UUID id, String name) {
        Map<String, Object> data = player(id);
        if (!name.equals(data.get("_name"))) {
            data.put("_name", name);
            dirty = true;
        }
    }

    /** Everybody with saved values: {id, name, data}. */
    List<Object> all() {
        List<Object> out = new ArrayList<>();
        players.forEach((id, data) -> {
            Map<String, Object> values = map(data);
            if (values.size() > (values.containsKey("_name") ? 1 : 0)) {
                Map<String, Object> row = new LinkedHashMap<>();
                row.put("id", id);
                row.put("name", values.getOrDefault("_name", id));
                row.put("data", values);
                out.add(row);
            }
        });
        return out;
    }

    List<UUID> touched() {
        List<UUID> out = new ArrayList<>(touched);
        touched.clear();
        return out;
    }

    /** The values of one player without the name. */
    String json(UUID id) {
        Map<String, Object> data = map(players.get(id.toString()));
        Map<String, Object> out = new LinkedHashMap<>(data);
        out.remove("_name");
        return McpJson.write(out);
    }

    /** Every player with saved values. */
    Map<UUID, String> players() {
        Map<UUID, String> out = new LinkedHashMap<>();
        for (String id : players.keySet()) {
            String json = json(UUID.fromString(id));
            if (!json.equals("{}")) {
                out.put(UUID.fromString(id), json);
            }
        }
        return out;
    }

    void forget(UUID id) {
        if (players.remove(id.toString()) != null) {
            touched.add(id);
            dirty = true;
        }
    }

    /** Replaces the values of one player with those of another server. */
    void put(UUID id, String name, Map<String, Object> values) {
        Map<String, Object> data = player(id);
        Object known = data.get("_name");
        data.clear();
        if (known != null || !name.isEmpty()) {
            data.put("_name", known != null ? known : name);
        }
        values.forEach((k, v) -> {
            if (!k.equals("_name")) {
                data.put(k, v);
            }
        });
        dirty = true;
    }

    void changed() {
        dirty = true;
    }

    /** The JSON to write, or null when nothing changed. Built on the server thread, written elsewhere. */
    String pending() {
        if (!dirty || file == null) {
            return null;
        }
        Map<String, Object> kept = new LinkedHashMap<>(players);
        kept.values().removeIf(v -> v instanceof Map<?, ?> m && m.size() <= (m.containsKey("_name") ? 1 : 0));
        String json = McpJson.write(McpJson.obj("server", server, "players", kept));
        dirty = false;
        return json;
    }

    Path file() {
        return file;
    }

    static void write(Path file, String json) throws IOException {
        if (json.length() > MAX_FILE) {
            throw new IOException("the data is larger than " + MAX_FILE / 1024 / 1024 + " MB");
        }
        Files.createDirectories(file.getParent());
        Path temp = file.resolveSibling(file.getFileName() + ".tmp");
        Files.writeString(temp, json, StandardCharsets.UTF_8);
        try {
            Files.move(temp, file, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
        } catch (AtomicMoveNotSupportedException ex) {
            Files.move(temp, file, StandardCopyOption.REPLACE_EXISTING);
        }
    }

    /** A copy that can be stored: only JSON values, limited in size and depth. A player becomes their id. */
    static Object storable(Object value) {
        return storable(value, 0, new int[1]);
    }

    private static Object storable(Object value, int depth, int[] count) {
        if (depth > 8 || ++count[0] > 5000) {
            throw new Problem("a stored value is too large");
        }
        if (value == null || value instanceof Boolean || value instanceof Number) {
            return value;
        }
        if (value instanceof Collection<?> c) {
            List<Object> out = new ArrayList<>();
            c.forEach(v -> out.add(storable(v, depth + 1, count)));
            return out;
        }
        if (value instanceof Map<?, ?> m) {
            Map<String, Object> out = new LinkedHashMap<>();
            m.forEach((k, v) -> out.put(String.valueOf(k), storable(v, depth + 1, count)));
            return out;
        }
        String text = value instanceof ModuleExpr.View v ? ModuleExpr.text(v.get("id")) : value.toString();
        if (text.length() > 64 * 1024) {
            throw new Problem("a stored text is too long");
        }
        return text;
    }
}
