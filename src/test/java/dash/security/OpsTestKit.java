package dash.security;

import dash.feature.FeatureHost;
import dash.feature.FeatureModule;
import dash.feature.FeatureRequest;
import dash.feature.FeatureResponse;

import java.lang.reflect.Proxy;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.function.Function;

/** Shared helpers of the tests of the operations modules (restart, maintenance mode, lag detective): a fake host and a route caller. */
final class OpsTestKit {
    private OpsTestKit() {
    }

    /** The host of the most recently created {@link Host}; the route caller passes it to the request so that {@code can(...)} works. */
    static volatile FeatureHost lastHost;

    /** A fake {@link FeatureHost}: configuration in a map, audit and notifications recorded, guardrails decided by a function. */
    static final class Host {
        final Path dir;
        final Map<String, Object> config = new ConcurrentHashMap<>();
        final List<String> audit = new CopyOnWriteArrayList<>();
        final List<String> notes = new CopyOnWriteArrayList<>();
        final List<String> warnings = new CopyOnWriteArrayList<>();
        final List<String> guardCalls = new CopyOnWriteArrayList<>();
        volatile Function<String, FeatureHost.Guard> guard = action -> FeatureHost.Guard.allow();
        final FeatureHost host;

        Host() {
            try {
                dir = Files.createTempDirectory("dash-ops-test");
            } catch (java.io.IOException ex) {
                throw new IllegalStateException(ex);
            }
            host = (FeatureHost) Proxy.newProxyInstance(FeatureHost.class.getClassLoader(), new Class<?>[] {FeatureHost.class}, (proxy, method, args) -> {
                switch (method.getName()) {
                    case "configString" -> {
                        Object v = config.get((String) args[0]);
                        return v == null ? args[1] : String.valueOf(v);
                    }
                    case "configBoolean" -> {
                        Object v = config.get((String) args[0]);
                        return v == null ? args[1] : Boolean.parseBoolean(String.valueOf(v));
                    }
                    case "configLong" -> {
                        Object v = config.get((String) args[0]);
                        return v == null ? args[1] : Long.parseLong(String.valueOf(v));
                    }
                    case "configSet" -> {
                        config.put((String) args[0], args[1]);
                        return null;
                    }
                    case "dataDir", "serverRoot" -> {
                        return dir;
                    }
                    case "moduleDataDir" -> {
                        Path p = dir.resolve("features").resolve((String) args[0]);
                        Files.createDirectories(p);
                        return p;
                    }
                    case "audit" -> {
                        audit.add(args[0] + "|" + args[1] + "|" + args[2]);
                        return null;
                    }
                    case "notifyStaff" -> {
                        notes.add(args[0] + "|" + args[1]);
                        return null;
                    }
                    case "checkGuardrails" -> {
                        guardCalls.add(args[0] + "|" + args[1] + "|" + args[2]);
                        return guard.apply((String) args[0]);
                    }
                    case "isMainAdmin" -> {
                        return "root".equalsIgnoreCase(String.valueOf(args[0]));
                    }
                    case "hasPermission", "userExists" -> {
                        return true;
                    }
                    case "runOnServerThread" -> {
                        ((Runnable) args[0]).run();
                        return null;
                    }
                    case "onlinePlayers" -> {
                        return List.of();
                    }
                    case "warn" -> {
                        warnings.add(String.valueOf(args[0]));
                        return null;
                    }
                    case "currentUser" -> {
                        return "";
                    }
                    default -> {
                    }
                }
                Class<?> type = method.getReturnType();
                if (type == boolean.class) {
                    return false;
                }
                if (type == int.class || type == long.class) {
                    return 0;
                }
                return null;
            });
            lastHost = host;
        }

        boolean audited(String prefix) {
            return audit.stream().anyMatch(a -> a.startsWith(prefix + "|"));
        }

        long count(String prefix) {
            return audit.stream().filter(a -> a.startsWith(prefix + "|")).count();
        }

        void close() {
            try (var walk = Files.walk(dir)) {
                walk.sorted(java.util.Comparator.reverseOrder()).forEach(p -> p.toFile().delete());
            } catch (java.io.IOException ignored) {
                // temp folder
            }
        }
    }

    /** Calls a route of the module as the main admin ({@code root}) the way the host's gate would after its checks. */
    /** Routes for admins that the main admin can reserve: with the reservation on, another admin gets a 403 and nothing runs. */
    static void reservable(FeatureModule m, String... paths) throws Exception {
        lastHost.configSet(dash.feature.Manage.KEY, false);
        for (String path : paths) {
            check("reserved routes", call(m, "POST", path, Map.of(), Map.of(), "mod", false).status() == 403, path + " is refused when reserved for the main admin");
        }
        lastHost.configSet(dash.feature.Manage.KEY, true);
    }

    static FeatureResponse call(FeatureModule m, String method, String path, Map<String, String> query, Map<String, String> form) throws Exception {
        return call(m, method, path, query, form, "root", true);
    }

    static FeatureResponse call(FeatureModule m, String method, String path, Map<String, String> query, Map<String, String> form, String user, boolean admin)
            throws Exception {
        FeatureRequest request = new FeatureRequest(method, path, query, form, "", Map.of(), user, "198.51.100.1", admin, lastHost, "");
        for (FeatureModule.Route route : m.routes()) {
            if (route.path().equals(path) && route.methods().contains(method)) {
                if (route.mainAdminOnly() && !admin) {
                    throw new AssertionError("route is main-admin-only: " + path);
                }
                return route.handler().handle(request);
            }
        }
        throw new AssertionError("no route " + method + " " + path);
    }

    static FeatureResponse api(FeatureModule m, String method, String suffix, Map<String, String> query) throws Exception {
        FeatureRequest request = new FeatureRequest(method, "/api/" + m.id() + "/" + suffix, query, Map.of(), "", Map.of(), "root", "198.51.100.1", true, lastHost, "");
        for (FeatureModule.ApiEndpoint endpoint : m.apiEndpoints()) {
            if (endpoint.path().equals(suffix) && endpoint.methods().contains(method)) {
                return endpoint.handler().handle(request);
            }
        }
        throw new AssertionError("no api " + method + " " + suffix);
    }

    static List<String> list(String... items) {
        return new ArrayList<>(List.of(items));
    }

    static void check(String suite, boolean condition, String message) {
        if (!condition) {
            throw new AssertionError(suite + ": " + message);
        }
    }
}
