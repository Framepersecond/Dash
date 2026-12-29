package dash.modules;

import dash.gdpr.GdprProvider;
import dash.gdpr.Subject;
import dash.mcp.McpJson;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.Callable;

/** What the modules keep about a player, for the data-protection tool: saved values and money. */
final class ModulePrivacy implements GdprProvider {
    /** Runs on the server thread and waits. */
    interface Server {
        <T> T run(Callable<T> work) throws Exception;
    }

    private final Server server;
    private final java.util.function.Supplier<ModuleEngine> engine;

    ModulePrivacy(Server server, java.util.function.Supplier<ModuleEngine> engine) {
        this.server = server;
        this.engine = engine;
    }

    @Override
    public String id() {
        return "modules";
    }

    @Override
    public String title() {
        return "Modules";
    }

    @Override
    public String description() {
        return "What Dash modules saved about a player (for example homes or rewards), and the money of the player.";
    }

    /** Module id (or "money") → what is saved there. */
    private Map<String, String> found(Subject subject, boolean erase) {
        ModuleEngine e = engine.get();
        if (e == null || !subject.hasUuid()) {
            return Map.of();
        }
        UUID id = UUID.fromString(subject.uuid());
        try {
            return server.run(() -> e.personal(id, erase));
        } catch (Exception ex) {
            throw new IllegalStateException("The server is busy. Please try again.", ex);
        }
    }

    @Override
    public Map<String, Long> count(Subject subject) {
        Map<String, Long> out = new LinkedHashMap<>();
        found(subject, false).keySet().forEach(k -> out.put(k, 1L));
        return out;
    }

    @Override
    public List<Map<String, Object>> export(Subject subject, Context ctx) {
        List<Map<String, Object>> out = new ArrayList<>();
        found(subject, false).forEach((k, v) -> out.add(McpJson.obj("table", k, "data", v)));
        return out;
    }

    private static List<Step> steps(Map<String, String> found) {
        return found.keySet().stream().map(k -> new Step(k, Mode.DELETE, 1, "")).toList();
    }

    @Override
    public List<Step> plan(Subject subject, Context ctx) {
        return steps(found(subject, false));
    }

    @Override
    public List<Step> erase(Subject subject, Context ctx) {
        return steps(found(subject, true));
    }
}
