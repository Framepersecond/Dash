package dash.feature;

import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.function.IntSupplier;
import java.util.function.Supplier;

/**
 * One self-contained feature of the panel (Wave 0 module system, identical in Dash, ForgeDash and FabricDash).
 *
 * <p>A module only <em>declares</em> what it adds. The host (AdminWebServer plus {@link FeatureHttp}) mounts the routes,
 * resolves the session, enforces CSRF, permissions, the main-admin rule, the guardrails and the audit log, and wraps
 * every call into the module so that a failing module can never take the panel down. Nothing in here may import
 * Bukkit or a loader class: platform services come through {@link FeatureHost}.
 *
 * <p>Every method except {@link #id()} and {@link #displayName()} has an empty default, so a module implements only
 * the extension points it needs. The descriptor lists are read once, when the registry starts; handlers and suppliers
 * are called on every request or tick and may throw (the host catches it, logs it and marks the module degraded).
 *
 * <p>Naming rules (checked when the registry starts, a violation switches the module off):
 * <ul>
 *   <li>{@code id}: {@code [a-z][a-z0-9-]{1,31}}</li>
 *   <li>route paths: lower case, absolute, e.g. {@code /backups} or {@code /backups/offsite}; never under a core page</li>
 *   <li>API endpoints: the suffix after {@code /api/<id>/}, e.g. {@code status}</li>
 *   <li>action names: {@code [a-z][a-z0-9_]{2,63}}; use the id as prefix ({@code backups_run_now})</li>
 *   <li>permissions: {@code dash.web.<area>.read|write} and friends; never blank</li>
 * </ul>
 */
public interface FeatureModule {

    /** Stable machine id (also the {@code /api/<id>/...} namespace and the settings key prefix). */
    String id();

    /** Human readable English name (shown as breadcrumb and in diagnostics). */
    String displayName();

    /** Page routes: path to handler. The host checks session, permission and CSRF before the handler runs. */
    default List<Route> routes() {
        return List.of();
    }

    /** Named POST actions behind {@code /action}: handler, permission, main-admin rule, guardrails. */
    default List<Action> actions() {
        return List.of();
    }

    /** Entries for the navigation rail/drawer (the built-in entries stay as they are). */
    default List<NavItem> navItems() {
        return List.of();
    }

    /** Cards appended to the end of the Dashboard. */
    default List<DashboardCard> dashboardCards() {
        return List.of();
    }

    /** Sections added to the panel settings page (one tab each). */
    default List<SettingsSection> settingsSections() {
        return List.of();
    }

    /** Recurring jobs; all jobs of one module share one daemon thread. */
    default List<BackgroundJob> backgroundJobs() {
        return List.of();
    }

    /** Notices shown at the top of every panel page while their supplier returns text (for example "maintenance mode is on"). */
    default List<PanelBanner> banners() {
        return List.of();
    }

    /** JSON endpoints below {@code /api/<id>/}. */
    default List<ApiEndpoint> apiEndpoints() {
        return List.of();
    }

    /** New English UI texts of the module, collected for the translation pipeline. */
    default List<String> translations() {
        return List.of();
    }

    /** Called once after the web server started. Throwing marks the module FAILED (no routes, jobs or UI). */
    default void onEnable(FeatureHost host) throws Exception {
    }

    /** Called first on shutdown (after the jobs stopped); in reverse registration order. */
    default void onDisable() throws Exception {
    }

    // ------------------------------------------------------------------ handlers

    @FunctionalInterface
    interface RouteHandler {
        FeatureResponse handle(FeatureRequest request) throws Exception;
    }

    @FunctionalInterface
    interface ActionHandler {
        ActionResult handle(FeatureRequest request) throws Exception;
    }

    @FunctionalInterface
    interface JobTask {
        void run(FeatureHost host) throws Exception;
    }

    /** Outcome of an action: shown to the user as toast (page script) or {@code ?msg=} (plain form post). */
    record ActionResult(boolean ok, String message) {
        public ActionResult {
            message = message == null ? "" : message;
        }

        public static ActionResult ok(String message) {
            return new ActionResult(true, message);
        }

        public static ActionResult failed(String message) {
            return new ActionResult(false, message);
        }
    }

    // ------------------------------------------------------------------ descriptors

    /**
     * A page or JSON route. {@code permission} is required (never blank). {@code methods} defaults to GET.
     * Non-GET methods additionally get the CSRF check of the host.
     */
    record Route(String path, String permission, Set<String> methods, boolean mainAdminOnly, RouteHandler handler) {
        public Route {
            methods = normalizeMethods(methods);
        }

        public static Route get(String path, String permission, RouteHandler handler) {
            return new Route(path, permission, Set.of("GET"), false, handler);
        }

        public static Route post(String path, String permission, RouteHandler handler) {
            return new Route(path, permission, Set.of("POST"), false, handler);
        }

        public Route adminOnly() {
            return new Route(path, permission, methods, true, handler);
        }

        public Route withMethods(String... allowed) {
            return new Route(path, permission, new LinkedHashSet<>(List.of(allowed)), mainAdminOnly, handler);
        }
    }

    /**
     * A JSON endpoint at {@code /api/<id>/<path>}. {@code scope} is reserved for API token scopes (read, write, admin);
     * it is already stored so modules need no change when scoped tokens arrive.
     */
    record ApiEndpoint(String path, String permission, Set<String> methods, boolean mainAdminOnly, String scope,
            RouteHandler handler) {
        public ApiEndpoint {
            methods = normalizeMethods(methods);
            scope = scope == null || scope.isBlank() ? "read" : scope.trim().toLowerCase(Locale.ROOT);
        }

        public static ApiEndpoint get(String path, String permission, RouteHandler handler) {
            return new ApiEndpoint(path, permission, Set.of("GET"), false, "read", handler);
        }

        public static ApiEndpoint post(String path, String permission, RouteHandler handler) {
            return new ApiEndpoint(path, permission, Set.of("POST"), false, "write", handler);
        }

        public ApiEndpoint adminOnly() {
            return new ApiEndpoint(path, permission, methods, true, scope, handler);
        }

        /** The full URL path of the endpoint for module {@code moduleId}. */
        public String fullPath(String moduleId) {
            String suffix = path == null ? "" : path;
            while (suffix.startsWith("/")) {
                suffix = suffix.substring(1);
            }
            return "/api/" + moduleId + (suffix.isEmpty() ? "" : "/" + suffix);
        }
    }

    /**
     * A named POST action. {@code guarded}: the guardrails (reason, backup, maintenance hours, dual control) of the
     * Intelligence module apply and the operator reason is passed along. {@code mainAdminOnly}: only the main admin.
     */
    record Action(String name, String permission, boolean mainAdminOnly, boolean guarded, ActionHandler handler) {
        public static Action of(String name, String permission, ActionHandler handler) {
            return new Action(name, permission, false, false, handler);
        }

        public Action adminOnly() {
            return new Action(name, permission, true, guarded, handler);
        }

        public Action withGuardrails() {
            return new Action(name, permission, mainAdminOnly, true, handler);
        }
    }

    /**
     * A navigation entry. {@code group} is one of Operate, Community, Server, Admin (default Server); {@code rail}
     * puts it into the narrow rail as well; {@code badge} (nullable) returns a count, zero or less means no badge.
     */
    record NavItem(String title, String path, String icon, String permission, String group, boolean rail,
            IntSupplier badge) {
        public NavItem {
            group = group == null || group.isBlank() ? "Server" : group;
            icon = icon == null || icon.isBlank() ? "extension" : icon;
        }

        public static NavItem of(String title, String path, String icon, String permission) {
            return new NavItem(title, path, icon, permission, "Server", false, null);
        }

        public NavItem inGroup(String newGroup) {
            return new NavItem(title, path, icon, permission, newGroup, rail, badge);
        }

        public NavItem inRail() {
            return new NavItem(title, path, icon, permission, group, true, badge);
        }

        public NavItem withBadge(IntSupplier supplier) {
            return new NavItem(title, path, icon, permission, group, rail, supplier);
        }
    }

    /** A Dashboard card: the host draws the frame and title, {@code html} supplies the inner markup. */
    record DashboardCard(String id, String title, String icon, String permission, Supplier<String> html) {
    }

    /** A tab on the panel settings page; the module's own forms post to its actions. */
    record SettingsSection(String id, String title, String icon, String permission, Supplier<String> html) {
    }

    /** A recurring task. All jobs of a module run on that module's single daemon thread, never on a web thread. */
    record BackgroundJob(String name, long initialDelayMillis, long periodMillis, JobTask task) {
    }

    /**
     * A notice on top of every page for the users who hold {@code permission}. {@code html} returns the already escaped text
     * (it runs on every page view, keep it fast); empty text hides the banner. {@code tone}: ok | warn | err | info.
     */
    record PanelBanner(String id, String icon, String tone, String permission, Supplier<String> html) {
    }

    private static Set<String> normalizeMethods(Set<String> methods) {
        Set<String> out = new LinkedHashSet<>();
        if (methods != null) {
            for (String method : methods) {
                if (method != null && !method.isBlank()) {
                    out.add(method.trim().toUpperCase(Locale.ROOT));
                }
            }
        }
        if (out.isEmpty()) {
            out.add("GET");
        }
        return Set.copyOf(out);
    }
}
