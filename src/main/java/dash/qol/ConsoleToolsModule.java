package dash.qol;

import dash.feature.FeatureHost;
import dash.feature.FeatureModule;
import dash.feature.FeatureRequest;
import dash.feature.FeatureResponse;

import java.util.List;

/**
 * Console command history (Up/Down in the console input) and favourites, stored per panel user on the server (per user
 * and server in NeoDash). The console page calls {@code /api/console-tools/...}; the page script lives in {@link QolUi}.
 * Commands that carry passwords are never stored (see {@link QolRules#isSecretCommand}).
 */
public final class ConsoleToolsModule implements FeatureModule {
    public static final String ID = "console-tools";
    /** The right to send console commands: history and favourites only make sense for people who may send. */
    public static final String PERMISSION = "dash.web.console.command";

    private volatile ConsoleHistoryStore store;
    private static volatile ConsoleHistoryStore running;

    @Override
    public String id() {
        return ID;
    }

    @Override
    public String displayName() {
        return "Console history";
    }

    @Override
    public void onEnable(FeatureHost host) {
        store = new ConsoleHistoryStore(host.moduleDataDir(ID));
        running = store;
    }

    /** The account {@code from} was merged into {@code to} (the scope of a single server is empty). */
    public static void adoptUser(String from, String to) throws java.io.IOException {
        ConsoleHistoryStore current = running;
        if (current != null) {
            current.adopt(from, to, "");
        }
    }

    /** For tests: the module with a store in {@code dir} without a host. */
    public ConsoleToolsModule useStore(ConsoleHistoryStore historyStore) {
        this.store = historyStore;
        return this;
    }

    @Override
    public List<ApiEndpoint> apiEndpoints() {
        return List.of(
                ApiEndpoint.get("state", PERMISSION, this::state),
                ApiEndpoint.post("record", PERMISSION, this::record),
                ApiEndpoint.post("favourite", PERMISSION, this::favourite),
                ApiEndpoint.post("clear", PERMISSION, this::clear));
    }

    @Override
    public List<String> translations() {
        return List.of("Favourites", "Star this command", "Remove from favourites", "History cleared",
                "Clear history", "This command is not stored (it may contain a password).",
                "The favourites list is full.", "Click a favourite to put it into the command line.");
    }

    private FeatureResponse state(FeatureRequest r) {
        String scope = scopeOf(r);
        if (scope == null) {
            return denied();
        }
        ConsoleHistoryStore.Lists lists = store().get(r.user(), scope);
        return FeatureResponse.json("{\"ok\":true,\"history\":" + array(lists.history()) + ",\"favourites\":" + array(lists.favourites()) + "}");
    }

    private FeatureResponse record(FeatureRequest r) {
        String scope = scopeOf(r);
        if (scope == null) {
            return denied();
        }
        boolean stored = store().record(r.user(), scope, r.param("cmd", ""));
        return FeatureResponse.json("{\"ok\":true,\"stored\":" + stored + "}");
    }

    private FeatureResponse favourite(FeatureRequest r) {
        String scope = scopeOf(r);
        if (scope == null) {
            return denied();
        }
        boolean on = !"0".equals(r.param("on", "1"));
        String cmd = r.param("cmd", "");
        boolean ok = store().favourite(r.user(), scope, cmd, on);
        ConsoleHistoryStore.Lists lists = store().get(r.user(), scope);
        String message = ok ? "" : QolRules.storableCommand(cmd) == null
                ? "This command is not stored (it may contain a password)." : "The favourites list is full.";
        return FeatureResponse.json("{\"ok\":" + ok + ",\"message\":" + FeatureResponse.quote(message)
                + ",\"favourites\":" + array(lists.favourites()) + "}").withStatus(ok ? 200 : 400);
    }

    private FeatureResponse clear(FeatureRequest r) {
        String scope = scopeOf(r);
        if (scope == null) {
            return denied();
        }
        store().clearHistory(r.user(), scope);
        return FeatureResponse.json("{\"ok\":true}");
    }

    private ConsoleHistoryStore store() {
        ConsoleHistoryStore s = store;
        if (s == null) {
            throw new IllegalStateException("console tools not started");
        }
        return s;
    }

    /** The server the request is for, or null when it is invalid or the user may not use its console. */
    static String scopeOf(FeatureRequest r) {
        String scope = r.param("server", "").trim();
        if (!QolRules.validScope(scope)) {
            return null;
        }
        QolPlatform platform = QolPlatform.Holder.current();
        boolean allowed = platform == null ? scope.isEmpty() : platform.allowsScope(r.user(), scope);
        return allowed ? scope : null;
    }

    static FeatureResponse denied() {
        return FeatureResponse.json("{\"ok\":false,\"message\":\"You do not have access to this server.\"}").withStatus(403);
    }

    static String array(List<String> items) {
        StringBuilder out = new StringBuilder("[");
        for (int i = 0; i < items.size(); i++) {
            if (i > 0) {
                out.append(',');
            }
            out.append(FeatureResponse.quote(items.get(i)));
        }
        return out.append(']').toString();
    }
}
