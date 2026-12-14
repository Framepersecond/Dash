package dash.feature;

import java.util.List;
import java.util.Set;
import java.util.function.BooleanSupplier;

/**
 * Optional extension of a {@link FeatureModule}: pages for people who are <em>not</em> signed in (a public status page, an
 * application form). The host ({@link FeatureHttp}) mounts them and enforces what a public page needs instead of the
 * session rules: a per-address request limit, the method list, a body size limit, a refusal of cross-site posts
 * ({@code Sec-Fetch-Site: cross-site}), the panel's security headers and a response that can never carry cookies, panel
 * data or the shell. There is no session: the request's user is empty and {@link FeatureRequest#can} is always false.
 * Everything else (CSRF token, honeypot, time trap, per-field limits, escaping) stays the module's job, see
 * {@code dash.community.FormGuard}.
 *
 * <p>The path of a public route is configurable: {@code features.<module id>.<configKey>} in {@code config.yml} (read on every
 * request, so a change applies live; the main admin edits it under "Public website", see {@link PublicSite}), default {@code defaultPath}. It must be a single lower-case segment and
 * must not be a core page; the only core path a module may take over is {@code /status}, and only while its
 * {@code enabled} supplier is true (otherwise the core's own page keeps answering). The module is also asked for the paths
 * below its base: {@code /status}, {@code /status.json} and {@code /status/badge.svg} all go to the same handler, which
 * decides by {@link FeatureRequest#path()}.
 */
public interface PublicModule {

    /** The public routes of the module (the list is read once, when the routes are mounted). */
    List<PublicRoute> publicRoutes();

    /**
     * The path a public route is mounted at: {@code configured} when it is one lower-case segment of letters, digits, dash
     * or underscore that is not a core page root (only {@code /status} is allowed, and only when it is the route's own
     * default), else {@code fallback}. The host and the module both call this, so they always agree.
     */
    static String resolvePath(String configured, String fallback) {
        String path = configured == null ? "" : configured.trim();
        if (path.isEmpty()) {
            return fallback;
        }
        if (!path.startsWith("/")) {
            path = "/" + path;
        }
        if (!path.matches("/[a-z0-9][a-z0-9_-]{0,31}")) {
            return fallback;
        }
        String root = path.substring(1);
        if (FeatureRegistry.RESERVED_PATH_ROOTS.contains(root) && !(path.equals(fallback) && ownsCorePath(fallback))) {
            return fallback;
        }
        return path;
    }

    /** The core paths a public module may keep serving as its own default ({@code /status}, the player report page). */
    static boolean ownsCorePath(String path) {
        return "/status".equals(path) || "/report".equals(path);
    }

    /** True when {@code requestPath} is {@code base} or below it ({@code base/...}, {@code base.json}). */
    static boolean covers(String base, String requestPath) {
        return requestPath != null && (requestPath.equals(base) || requestPath.startsWith(base + "/") || requestPath.startsWith(base + "."));
    }

    @FunctionalInterface
    interface PublicHandler {
        FeatureResponse handle(FeatureRequest request) throws Exception;
    }

    /**
     * @param configKey  config key below {@code features.<id>.} that holds the path
     * @param defaultPath the path when the key is empty, for example {@code /apply}
     * @param methods    allowed methods, GET and/or POST
     * @param maxBody    largest accepted request body in bytes (at most 64 KiB)
     * @param enabled    asked on every request; false answers 404 (or, for {@code /status}, the core page continues)
     */
    record PublicRoute(String configKey, String defaultPath, Set<String> methods, int maxBody, BooleanSupplier enabled,
            PublicHandler handler, String title) {
        public PublicRoute {
            methods = methods == null || methods.isEmpty() ? Set.of("GET") : Set.copyOf(methods);
            maxBody = Math.max(1024, Math.min(64 * 1024, maxBody));
            title = title == null ? "" : title;
        }

        public PublicRoute(String configKey, String defaultPath, Set<String> methods, int maxBody, BooleanSupplier enabled,
                PublicHandler handler) {
            this(configKey, defaultPath, methods, maxBody, enabled, handler, "");
        }

        /** The same route with the name shown on the landing page and in the "Public website" settings. */
        public PublicRoute withTitle(String name) {
            return new PublicRoute(configKey, defaultPath, methods, maxBody, enabled, handler, name);
        }

        public static PublicRoute get(String configKey, String defaultPath, BooleanSupplier enabled, PublicHandler handler) {
            return new PublicRoute(configKey, defaultPath, Set.of("GET"), 1024, enabled, handler);
        }

        public static PublicRoute form(String configKey, String defaultPath, BooleanSupplier enabled, PublicHandler handler) {
            return new PublicRoute(configKey, defaultPath, Set.of("GET", "POST"), 24 * 1024, enabled, handler);
        }
    }
}
