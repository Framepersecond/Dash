package dash.feature;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ScheduledThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.function.IntSupplier;
import java.util.function.Predicate;
import java.util.function.Supplier;
import java.util.regex.Pattern;

/**
 * The module list of the panel and the one place that knows the state of every module (identical in Dash, ForgeDash and
 * FabricDash).
 *
 * <p><b>Adding a module:</b> add one line to {@link #MODULES} ({@code MyModule::new}); nothing else in the panel changes.
 *
 * <p><b>Isolation:</b> every call into module code is wrapped. A module that throws while it is created, validated,
 * enabled, serves a request, renders a card or runs a job is logged (with an incident id), never takes the panel down and
 * is marked {@link State#DEGRADED} (still serving) or {@link State#FAILED} (switched off because it could not start). A
 * module with an invalid declaration or a path/action that another module (or the core panel) already owns is switched
 * off completely ({@link State#DISABLED}) and the conflict is reported at start.
 */
public final class FeatureRegistry {

    // ====================================================================================== THE MODULE LIST
    /**
     * Production modules, in the order they start (and the reverse order they stop). Empty in Wave 0: the module system
     * itself changes nothing for users. One line per module:
     * <pre>
     *     ApiTokensModule::new,
     * </pre>
     */
    private static final List<Supplier<FeatureModule>> MODULES = List.of(
            dash.api.ApiAccessModule::new,
            dash.mcp.McpAccessModule::new,
            dash.mfa.TwoFactorModule::new,
            dash.neolink.OwnerLinkModule::new,
            dash.sessions.SessionsModule::new,
            dash.access.PanelAccessModule::new,
            dash.audit.AuditIntegrityModule::new,
            dash.rotation.SecretRotationModule::new,
            dash.restart.RestartModule::new,
            dash.maintenance.MaintenanceModule::new,
            dash.lag.LagDetectiveModule::new,
            dash.offsite.OffsiteModule::new,
            dash.backupdiff.BackupDiffModule::new,
            dash.update.PluginUpdatesModule::new,
            dash.community.StatusModule::new,
            dash.community.WhitelistApplyModule::new,
            dash.community.AppealsModule::new,
            dash.community.SupportModule::new,
            dash.community.CooldownsModule::new,
            dash.chatmod.ChatModerationModule::new,
            dash.gdpr.GdprModule::new,
            dash.securitycheck.SecurityCheckModule::new,
            dash.qol.ConsoleToolsModule::new,
            dash.qol.PlayerBulkModule::new,
            dash.qol.AnnouncementsModule::new,
            dash.switches.CustomSwitchesModule::new,
            dash.ui.UiPrefsModule::new,
            dash.ui.SkinModule::new,
            dash.playeredit.PlayerEditModule::new,
            dash.playeredit.EntitiesModule::new,
            dash.adm.SecModule::new,
            dash.consolelog.ConsoleLogModule::new,
            dash.guide.GuideModule::new,
            dash.modules.ModulesModule::new
    );
    // ====================================================================================================

    /** First path segments that belong to the core panel (pages, APIs, assets) and can never be claimed by a module. */
    static final Set<String> RESERVED_PATH_ROOTS = Set.of("", "login", "console", "players", "files", "plugins",
            "plugin-browser", "intelligence", "status", "maintenance", "doctor", "ai", "mcp", "staff", "report", "notifications",
            "graphs", "guardian", "users", "permissions", "settings", "setup", "waiting-room", "audit", "plugin-settings",
            "scheduled-tasks", "updates", "operations", "api", "sso", "action", "assets", "webauthn", "favicon.ico", "robots.txt");
    /** Actions the core handles before the permission table (plus every name the host reports as a core action). */
    static final Set<String> RESERVED_ACTIONS = Set.of("login", "logout", "register_code", "login_2fa");
    static final List<String> RESERVED_ACTION_PREFIXES = List.of("intel_", "operations_");
    static final Set<String> NAV_GROUPS = Set.of("Operate", "Community", "Server", "Admin", "Modules");

    private static final Pattern ID = Pattern.compile("[a-z][a-z0-9-]{1,31}");
    private static final Pattern PATH = Pattern.compile("/[a-z0-9][a-z0-9_-]*(/[a-z0-9][a-z0-9_-]*)*");
    private static final Pattern API_SUFFIX = Pattern.compile("([a-z0-9][a-z0-9_-]*(/[a-z0-9][a-z0-9_-]*)*)?");
    private static final Pattern ACTION = Pattern.compile("[a-z][a-z0-9_]{2,63}");
    private static final Pattern PERMISSION = Pattern.compile("dash\\.[a-z0-9_.-]{1,80}");
    private static final Pattern ITEM_ID = Pattern.compile("[a-z][a-z0-9-]{0,31}");
    private static final Set<String> METHODS = Set.of("GET", "POST", "PUT", "DELETE");
    private static final long MIN_JOB_PERIOD_MILLIS = 1_000L;
    private static final long STOP_WAIT_MILLIS = 2_000L;

    /** An empty registry (no modules); what {@link #current()} returns until a server installs its own. */
    private static final FeatureRegistry EMPTY = new FeatureRegistry(List.of(), name -> false);
    private static volatile FeatureRegistry current = EMPTY;

    public enum State {
        /** Validated, waiting for {@code onEnable}. */
        PENDING,
        ACTIVE,
        /** Running, but an error happened (request, card, job); see {@link Entry#lastError()}. */
        DEGRADED,
        /** {@code onEnable} threw or the module could not be created: routes answer 503, no jobs, no UI. */
        FAILED,
        /** Invalid declaration or conflict: nothing of it is registered. */
        DISABLED,
        /** Stopped on shutdown. */
        STOPPED
    }

    /** Runtime record of one module. */
    public static final class Entry {
        private final int index;
        private final String id;
        private final String displayName;
        private final FeatureModule module;
        private volatile State state;
        private volatile String lastError = "";
        private volatile long lastErrorAt;
        private final java.util.concurrent.atomic.AtomicInteger errorCount = new java.util.concurrent.atomic.AtomicInteger();
        private volatile boolean enabledOk;
        private volatile ScheduledThreadPoolExecutor jobs;
        private List<FeatureModule.Route> routes = List.of();
        private List<FeatureModule.ApiEndpoint> apis = List.of();
        private List<FeatureModule.Action> actions = List.of();
        private List<FeatureModule.NavItem> nav = List.of();
        private List<FeatureModule.DashboardCard> cards = List.of();
        private List<FeatureModule.SettingsSection> sections = List.of();
        private List<FeatureModule.BackgroundJob> jobList = List.of();
        private List<FeatureModule.PanelBanner> bannerList = List.of();
        private List<String> texts = List.of();

        private Entry(int index, String id, String displayName, FeatureModule module, State state, String error) {
            this.index = index;
            this.id = id;
            this.displayName = displayName;
            this.module = module;
            this.state = state;
            this.lastError = error == null ? "" : error;
        }

        public String id() {
            return id;
        }

        /** The module instance (the host looks for optional extension interfaces such as {@link PublicModule}). */
        public FeatureModule module() {
            return module;
        }

        public String displayName() {
            return displayName;
        }

        public State state() {
            return state;
        }

        /** The module answers requests and shows its UI (ACTIVE or DEGRADED). */
        public boolean serving() {
            State s = state;
            return s == State.ACTIVE || s == State.DEGRADED;
        }

        public String lastError() {
            return lastError;
        }

        public int errorCount() {
            return errorCount.get();
        }

        public long lastErrorAt() {
            return lastErrorAt;
        }

        public List<String> translations() {
            return texts;
        }
    }

    /** A mounted page route or API endpoint. */
    public record RouteBinding(Entry entry, String path, String permission, Set<String> methods, boolean mainAdminOnly,
            boolean api, String scope, FeatureModule.RouteHandler handler) {
    }

    /** A module action. */
    public record ActionBinding(Entry entry, FeatureModule.Action action) {
    }

    /** Navigation entry of a serving module. */
    public record NavBinding(Entry entry, FeatureModule.NavItem item) {
    }

    public record BannerBinding(Entry entry, FeatureModule.PanelBanner banner) {
    }

    public record CardBinding(Entry entry, FeatureModule.DashboardCard card) {
    }

    public record SectionBinding(Entry entry, FeatureModule.SettingsSection section) {
    }

    private final List<Entry> entries;
    private final Map<String, RouteBinding> routes = new LinkedHashMap<>();
    private final Map<String, ActionBinding> actions = new LinkedHashMap<>();
    private final List<String> problems = new java.util.concurrent.CopyOnWriteArrayList<>();
    private final Predicate<String> coreAction;
    private volatile FeatureHost host;
    private volatile boolean started;
    private final Object lifecycle = new Object();

    /** The registry of this build: the modules listed in {@link #MODULES}. */
    public static FeatureRegistry production(Predicate<String> coreAction) {
        return production(coreAction, List.of());
    }

    /** The same with modules only this platform has. */
    public static FeatureRegistry production(Predicate<String> coreAction, List<Supplier<FeatureModule>> extra) {
        List<Supplier<FeatureModule>> all = new ArrayList<>(MODULES);
        all.addAll(extra);
        return new FeatureRegistry(all, coreAction);
    }

    /**
     * Builds a registry from module factories (tests pass their own). {@code coreAction} tells whether a name is already
     * an action of the core panel. Creation and validation never throw: problems become module states.
     */
    public FeatureRegistry(List<Supplier<FeatureModule>> factories, Predicate<String> coreAction) {
        this.coreAction = coreAction == null ? name -> false : coreAction;
        List<Entry> list = new ArrayList<>();
        Set<String> seenIds = new LinkedHashSet<>();
        int index = 0;
        for (Supplier<FeatureModule> factory : factories) {
            index++;
            FeatureModule module;
            try {
                module = factory.get();
                if (module == null) {
                    throw new IllegalStateException("factory returned null");
                }
            } catch (Throwable error) {
                if (isFatal(error)) {
                    throw (Error) error;
                }
                Entry broken = new Entry(index, "module-" + index, "Module " + index, null, State.FAILED,
                        "could not be created: " + describe(error));
                broken.errorCount.set(1);
                broken.lastErrorAt = System.currentTimeMillis();
                list.add(broken);
                problems.add("Feature module #" + index + " could not be created: " + describe(error));
                continue;
            }
            Entry entry = validate(module, index, seenIds);
            list.add(entry);
        }
        this.entries = Collections.unmodifiableList(list);
    }

    // ------------------------------------------------------------------ global access

    /** The registry the running server installed, or an empty one. Used by the page renderers. */
    public static FeatureRegistry current() {
        return current;
    }

    public static void install(FeatureRegistry registry) {
        current = registry == null ? EMPTY : registry;
    }

    /** Removes {@code registry} again (only when it is still the installed one). */
    public static void uninstall(FeatureRegistry registry) {
        if (current == registry) {
            current = EMPTY;
        }
    }

    // ------------------------------------------------------------------ validation

    private Entry validate(FeatureModule module, int index, Set<String> seenIds) {
        String id;
        String name;
        try {
            id = module.id();
            name = module.displayName();
        } catch (Throwable error) {
            if (isFatal(error)) {
                throw (Error) error;
            }
            return reject(new Entry(index, "module-" + index, "Module " + index, module, State.DISABLED, ""),
                    "id() or displayName() threw " + describe(error));
        }
        // A second module with an id that is already taken gets a distinct entry id, so ids stay unique in diagnostics.
        String entryId = id == null ? "module-" + index : seenIds.contains(id) ? id + "#" + index : id;
        Entry entry = new Entry(index, entryId, name == null || name.isBlank() ? String.valueOf(id) : name,
                module, State.PENDING, "");
        if (id == null || !ID.matcher(id).matches()) {
            return reject(entry, "id '" + id + "' is invalid (use [a-z][a-z0-9-]{1,31})");
        }
        if (name == null || name.isBlank()) {
            return reject(entry, "displayName is empty");
        }
        if (!seenIds.add(id)) {
            return reject(entry, "id '" + id + "' is already used by another module");
        }
        try {
            entry.routes = List.copyOf(nonNull(module.routes()));
            entry.apis = List.copyOf(nonNull(module.apiEndpoints()));
            entry.actions = List.copyOf(nonNull(module.actions()));
            entry.nav = List.copyOf(nonNull(module.navItems()));
            entry.cards = List.copyOf(nonNull(module.dashboardCards()));
            entry.sections = List.copyOf(nonNull(module.settingsSections()));
            entry.jobList = List.copyOf(nonNull(module.backgroundJobs()));
            entry.bannerList = List.copyOf(nonNull(module.banners()));
            entry.texts = List.copyOf(nonNull(module.translations()));
        } catch (Throwable error) {
            if (isFatal(error)) {
                throw (Error) error;
            }
            return reject(entry, "a declaration method threw " + describe(error));
        }

        // Collect into scratch maps first: a module is registered completely or not at all.
        Map<String, RouteBinding> newRoutes = new LinkedHashMap<>();
        Map<String, ActionBinding> newActions = new LinkedHashMap<>();
        String problem = null;
        Set<String> pagePaths = new LinkedHashSet<>();
        for (FeatureModule.Route route : entry.routes) {
            if (route == null) {
                problem = "a route is null";
            } else {
                problem = checkAccess(route.path(), route.permission(), route.methods(), route.handler(), false);
                if (problem == null && !PATH.matcher(route.path()).matches()) {
                    problem = "route path '" + route.path() + "' is invalid (lower case, absolute, no trailing slash)";
                }
                if (problem == null && RESERVED_PATH_ROOTS.contains(firstSegment(route.path()))) {
                    problem = "route '" + route.path() + "' lies in the core panel's address space";
                }
                if (problem == null) {
                    problem = claim(newRoutes, route.path(), new RouteBinding(entry, route.path(), route.permission(),
                            route.methods(), route.mainAdminOnly(), false, "read", route.handler()), "route");
                    pagePaths.add(route.path());
                }
            }
            if (problem != null) {
                return reject(entry, problem);
            }
        }
        for (FeatureModule.ApiEndpoint api : entry.apis) {
            if (api == null) {
                problem = "an API endpoint is null";
            } else {
                String suffix = api.path() == null ? "" : api.path();
                problem = checkAccess(suffix, api.permission(), api.methods(), api.handler(), true);
                if (problem == null && !API_SUFFIX.matcher(suffix).matches()) {
                    problem = "API path '" + suffix + "' is invalid (lower case, no leading slash)";
                }
                if (problem == null) {
                    String full = api.fullPath(id);
                    problem = claim(newRoutes, full, new RouteBinding(entry, full, api.permission(), api.methods(),
                            api.mainAdminOnly(), true, api.scope(), api.handler()), "API endpoint");
                }
            }
            if (problem != null) {
                return reject(entry, problem);
            }
        }
        for (FeatureModule.Action action : entry.actions) {
            if (action == null) {
                problem = "an action is null";
            } else if (action.name() == null || !ACTION.matcher(action.name()).matches()) {
                problem = "action name '" + (action == null ? null : action.name()) + "' is invalid (use [a-z][a-z0-9_]{2,63})";
            } else if (action.handler() == null) {
                problem = "action '" + action.name() + "' has no handler";
            } else if (action.permission() == null || !PERMISSION.matcher(action.permission()).matches()) {
                problem = "action '" + action.name() + "' needs a permission like dash.web.<area>.write";
            } else if (isCoreAction(action.name())) {
                problem = "action '" + action.name() + "' is a core panel action";
            } else {
                problem = claim(newActions, action.name(), new ActionBinding(entry, action), "action");
            }
            if (problem != null) {
                return reject(entry, problem);
            }
        }
        Set<String> itemIds = new LinkedHashSet<>();
        for (FeatureModule.NavItem item : entry.nav) {
            if (item == null || item.title() == null || item.title().isBlank()) {
                problem = "a navigation item has no title";
            } else if (!pagePaths.contains(item.path())) {
                problem = "navigation item '" + item.title() + "' points to '" + item.path() + "', which is not one of its page routes";
            } else if (item.permission() == null || !PERMISSION.matcher(item.permission()).matches()) {
                problem = "navigation item '" + item.title() + "' needs a permission";
            } else if (!NAV_GROUPS.contains(item.group())) {
                problem = "navigation item '" + item.title() + "' has unknown group '" + item.group() + "'";
            } else {
                problem = null;
            }
            if (problem != null) {
                return reject(entry, problem);
            }
        }
        for (FeatureModule.DashboardCard card : entry.cards) {
            problem = checkItem("dashboard card", card == null ? null : card.id(), card == null ? null : card.title(),
                    card == null ? null : card.permission(), card == null ? null : card.html(), itemIds);
            if (problem != null) {
                return reject(entry, problem);
            }
        }
        itemIds.clear();
        for (FeatureModule.SettingsSection section : entry.sections) {
            problem = checkItem("settings section", section == null ? null : section.id(), section == null ? null : section.title(),
                    section == null ? null : section.permission(), section == null ? null : section.html(), itemIds);
            if (problem != null) {
                return reject(entry, problem);
            }
        }
        Set<String> jobNames = new LinkedHashSet<>();
        for (FeatureModule.BackgroundJob job : entry.jobList) {
            if (job == null || job.name() == null || job.name().isBlank() || job.task() == null) {
                problem = "a background job needs a name and a task";
            } else if (job.periodMillis() < MIN_JOB_PERIOD_MILLIS) {
                problem = "background job '" + job.name() + "' runs more often than once per second";
            } else if (job.initialDelayMillis() < 0) {
                problem = "background job '" + job.name() + "' has a negative start delay";
            } else if (!jobNames.add(job.name())) {
                problem = "background job '" + job.name() + "' is declared twice";
            }
            if (problem != null) {
                return reject(entry, problem);
            }
        }
        // Conflicts with modules accepted earlier: path and action names are global.
        for (Map.Entry<String, RouteBinding> candidate : newRoutes.entrySet()) {
            RouteBinding owner = routes.get(candidate.getKey());
            if (owner != null) {
                return reject(entry, "path '" + candidate.getKey() + "' is already registered by module '" + owner.entry().id() + "'");
            }
        }
        for (Map.Entry<String, ActionBinding> candidate : newActions.entrySet()) {
            ActionBinding owner = actions.get(candidate.getKey());
            if (owner != null) {
                return reject(entry, "action '" + candidate.getKey() + "' is already registered by module '" + owner.entry().id() + "'");
            }
        }
        routes.putAll(newRoutes);
        actions.putAll(newActions);
        return entry;
    }

    private static String checkAccess(String path, String permission, Set<String> methods, Object handler, boolean api) {
        if (path == null) {
            return "a route has no path";
        }
        if (handler == null) {
            return (api ? "API endpoint '" : "route '") + path + "' has no handler";
        }
        if (permission == null || !PERMISSION.matcher(permission).matches()) {
            return (api ? "API endpoint '" : "route '") + path + "' needs a permission like dash.web.<area>.read";
        }
        for (String method : methods) {
            if (!METHODS.contains(method)) {
                return (api ? "API endpoint '" : "route '") + path + "' uses unsupported method " + method;
            }
        }
        return null;
    }

    private static String checkItem(String what, String id, String title, String permission, Object supplier, Set<String> ids) {
        if (id == null || !ITEM_ID.matcher(id).matches()) {
            return what + " id '" + id + "' is invalid (use [a-z][a-z0-9-]{0,31})";
        }
        if (title == null || title.isBlank()) {
            return what + " '" + id + "' has no title";
        }
        if (permission == null || !PERMISSION.matcher(permission).matches()) {
            return what + " '" + id + "' needs a permission";
        }
        if (supplier == null) {
            return what + " '" + id + "' has no content supplier";
        }
        if (!ids.add(id)) {
            return what + " id '" + id + "' is used twice";
        }
        return null;
    }

    private static <T> String claim(Map<String, T> into, String key, T binding, String what) {
        if (into.putIfAbsent(key, binding) != null) {
            return what + " '" + key + "' is declared twice";
        }
        return null;
    }

    private boolean isCoreAction(String name) {
        if (RESERVED_ACTIONS.contains(name)) {
            return true;
        }
        for (String prefix : RESERVED_ACTION_PREFIXES) {
            if (name.startsWith(prefix)) {
                return true;
            }
        }
        try {
            return coreAction.test(name);
        } catch (RuntimeException ex) {
            return true; // when in doubt the core wins
        }
    }

    private Entry reject(Entry entry, String reason) {
        entry.state = State.DISABLED;
        entry.lastError = reason;
        entry.lastErrorAt = System.currentTimeMillis();
        entry.errorCount.set(1);
        entry.routes = List.of();
        entry.apis = List.of();
        entry.actions = List.of();
        entry.nav = List.of();
        entry.cards = List.of();
        entry.sections = List.of();
        entry.jobList = List.of();
        problems.add("Feature module '" + entry.id + "' was switched off: " + reason);
        return entry;
    }

    private static <T> List<T> nonNull(List<T> list) {
        return list == null ? List.of() : list;
    }

    private static String firstSegment(String path) {
        int next = path.indexOf('/', 1);
        return path.substring(1, next < 0 ? path.length() : next);
    }

    // ------------------------------------------------------------------ lookups

    public List<Entry> entries() {
        return entries;
    }

    public Optional<Entry> entry(String id) {
        for (Entry entry : entries) {
            if (entry.id.equals(id)) {
                return Optional.of(entry);
            }
        }
        return Optional.empty();
    }

    /** Conflict and validation reports collected so far (also written to the host log at {@link #start}). */
    public List<String> problems() {
        return List.copyOf(problems);
    }

    /** True when no module is registered (every module is switched off or there are none). */
    public boolean isEmpty() {
        return routes.isEmpty() && actions.isEmpty() && entries.stream().noneMatch(e -> e.state != State.DISABLED);
    }

    public RouteBinding route(String path) {
        RouteBinding exact = path == null ? null : routes.get(path);
        // every installed module has its own page address: /modules/<id>
        return exact == null && path != null && path.matches("/modules/[a-z][a-z0-9-]{1,31}") ? routes.get("/modules/view") : exact;
    }

    /** Paths the HTTP layer has to mount: every route/endpoint of every module that was not switched off. */
    public List<String> routePaths() {
        List<String> out = new ArrayList<>();
        for (Map.Entry<String, RouteBinding> route : routes.entrySet()) {
            if (route.getValue().entry().state != State.DISABLED) {
                out.add(route.getKey());
            }
        }
        return out;
    }

    public ActionBinding action(String name) {
        return name == null ? null : actions.get(name);
    }

    /** Whether a module owns {@code name} (also while it is degraded or failed: it then answers with an error, not "unknown"). */
    public boolean ownsAction(String name) {
        ActionBinding binding = action(name);
        return binding != null && binding.entry().state != State.DISABLED;
    }

    /** Permission the module action needs, or null when no module owns the name. Feeds the host's action permission table. */
    public String permissionForAction(String name) {
        ActionBinding binding = action(name);
        return binding == null || binding.entry().state == State.DISABLED ? null : binding.action().permission();
    }

    public List<NavBinding> navItems() {
        List<NavBinding> out = new ArrayList<>();
        for (Entry entry : entries) {
            if (entry.serving()) {
                for (FeatureModule.NavItem item : entry.nav) {
                    out.add(new NavBinding(entry, item));
                }
            }
        }
        return out;
    }

    public List<CardBinding> dashboardCards() {
        List<CardBinding> out = new ArrayList<>();
        for (Entry entry : entries) {
            if (entry.serving()) {
                for (FeatureModule.DashboardCard card : entry.cards) {
                    out.add(new CardBinding(entry, card));
                }
            }
        }
        return out;
    }

    public List<BannerBinding> banners() {
        List<BannerBinding> out = new ArrayList<>();
        for (Entry entry : entries) {
            if (entry.serving()) {
                for (FeatureModule.PanelBanner banner : entry.bannerList) {
                    if (banner != null && banner.html() != null && banner.permission() != null) {
                        out.add(new BannerBinding(entry, banner));
                    }
                }
            }
        }
        return out;
    }

    public List<SectionBinding> settingsSections() {
        List<SectionBinding> out = new ArrayList<>();
        for (Entry entry : entries) {
            if (entry.serving()) {
                for (FeatureModule.SettingsSection section : entry.sections) {
                    out.add(new SectionBinding(entry, section));
                }
            }
        }
        return out;
    }

    /** New English UI texts per module id, for the translation pipeline. */
    public Map<String, List<String>> translations() {
        Map<String, List<String>> out = new LinkedHashMap<>();
        for (Entry entry : entries) {
            if (!entry.texts.isEmpty()) {
                out.put(entry.id, entry.texts);
            }
        }
        return out;
    }

    // ------------------------------------------------------------------ guarded calls

    /** Renders HTML from a module supplier; on failure the module is marked degraded and {@code fallback} is returned. */
    public String safeHtml(Entry entry, String label, Supplier<String> supplier, String fallback) {
        try {
            String html = supplier.get();
            return html == null ? "" : html;
        } catch (Throwable error) {
            if (isFatal(error)) {
                throw (Error) error;
            }
            fail(entry, label, error);
            return fallback;
        }
    }

    /** Reads a badge count; failures hide the badge and mark the module degraded. */
    public int safeBadge(Entry entry, IntSupplier supplier) {
        if (supplier == null) {
            return 0;
        }
        try {
            return supplier.getAsInt();
        } catch (Throwable error) {
            if (isFatal(error)) {
                throw (Error) error;
            }
            fail(entry, "navigation badge", error);
            return 0;
        }
    }

    /**
     * Records a failure of module code: logs it with an incident id and sets DEGRADED (unless the module is already
     * FAILED/DISABLED). Returns the incident id for the error page.
     */
    public String fail(Entry entry, String where, Throwable error) {
        String incident = UUID.randomUUID().toString().substring(0, 8);
        if (entry != null) {
            entry.errorCount.incrementAndGet();
            entry.lastErrorAt = System.currentTimeMillis();
            entry.lastError = where + ": " + describe(error);
            if (entry.state == State.ACTIVE) {
                entry.state = State.DEGRADED;
            }
        }
        FeatureHost h = host;
        String message = "Feature module '" + (entry == null ? "?" : entry.id) + "' failed in " + where + " (incident " + incident + ")";
        if (h != null) {
            try {
                h.warn(message, error);
            } catch (RuntimeException ignored) {
                // logging must never fail a request
            }
        }
        return incident;
    }

    /** Switches a module off after the HTTP layer found that one of its paths is taken (core context already exists). */
    public void disableForConflict(Entry entry, String reason) {
        if (entry == null || entry.state == State.DISABLED) {
            return;
        }
        reject(entry, reason);
        FeatureHost h = host;
        if (h != null) {
            h.warn("Feature module '" + entry.id + "' was switched off: " + reason, null);
        }
    }

    // ------------------------------------------------------------------ lifecycle

    /**
     * Enables the modules in registration order: reports validation conflicts, calls {@code onEnable} (a throw marks the
     * module FAILED), then starts the background jobs of the modules that enabled cleanly (one daemon thread per module).
     * Call after the web server started. Safe to call twice.
     */
    public void start(FeatureHost newHost) {
        synchronized (lifecycle) {
            if (started) {
                return;
            }
            started = true;
            host = newHost;
            for (String problem : problems()) {
                newHost.warn(problem, null);
            }
            for (Entry entry : entries) {
                if (entry.state != State.PENDING && entry.state != State.STOPPED) {
                    continue;
                }
                try {
                    entry.module.onEnable(newHost);
                    entry.enabledOk = true;
                    entry.state = State.ACTIVE;
                } catch (Throwable error) {
                    if (isFatal(error)) {
                        throw (Error) error;
                    }
                    entry.state = State.FAILED;
                    entry.errorCount.incrementAndGet();
                    entry.lastErrorAt = System.currentTimeMillis();
                    entry.lastError = "onEnable: " + describe(error);
                    newHost.warn("Feature module '" + entry.id + "' could not start and was switched off", error);
                    continue;
                }
                startJobs(entry, newHost);
            }
            newHost.info("Feature modules: " + summary());
        }
    }

    private void startJobs(Entry entry, FeatureHost newHost) {
        if (entry.jobList.isEmpty()) {
            return;
        }
        ScheduledThreadPoolExecutor executor = new ScheduledThreadPoolExecutor(1, runnable -> {
            Thread thread = new Thread(runnable, "Dash-Feature-" + entry.id);
            thread.setDaemon(true);
            return thread;
        });
        executor.setRemoveOnCancelPolicy(true);
        entry.jobs = executor;
        for (FeatureModule.BackgroundJob job : entry.jobList) {
            executor.scheduleWithFixedDelay(() -> {
                try {
                    job.task().run(newHost);
                } catch (Throwable error) {
                    if (isFatal(error)) {
                        throw (Error) error;
                    }
                    fail(entry, "background job '" + job.name() + "'", error);
                }
            }, job.initialDelayMillis(), job.periodMillis(), TimeUnit.MILLISECONDS);
        }
    }

    /**
     * Stops the jobs of every module (reverse order), then calls {@code onDisable} for the modules that enabled cleanly.
     * Every step is isolated. Safe to call twice.
     */
    public void stop() {
        synchronized (lifecycle) {
            if (!started) {
                return;
            }
            started = false;
            FeatureHost h = host;
            for (int i = entries.size() - 1; i >= 0; i--) {
                Entry entry = entries.get(i);
                ScheduledThreadPoolExecutor executor = entry.jobs;
                entry.jobs = null;
                if (executor != null) {
                    executor.shutdownNow();
                    try {
                        executor.awaitTermination(STOP_WAIT_MILLIS, TimeUnit.MILLISECONDS);
                    } catch (InterruptedException ex) {
                        Thread.currentThread().interrupt();
                    }
                }
                if (entry.enabledOk) {
                    entry.enabledOk = false;
                    try {
                        entry.module.onDisable();
                    } catch (Throwable error) {
                        if (isFatal(error)) {
                            throw (Error) error;
                        }
                        if (h != null) {
                            h.warn("Feature module '" + entry.id + "' failed while stopping", error);
                        }
                    }
                }
                if (entry.state != State.DISABLED && entry.state != State.FAILED) {
                    entry.state = State.STOPPED;
                }
            }
            host = null;
        }
    }

    public boolean started() {
        return started;
    }

    /** One line for the log: {@code 2 modules (example active, other degraded)}. */
    public String summary() {
        if (entries.isEmpty()) {
            return "none";
        }
        StringBuilder out = new StringBuilder(entries.size() + (entries.size() == 1 ? " module (" : " modules ("));
        for (int i = 0; i < entries.size(); i++) {
            Entry entry = entries.get(i);
            if (i > 0) {
                out.append(", ");
            }
            out.append(entry.id).append(' ').append(entry.state.name().toLowerCase(Locale.ROOT));
        }
        return out.append(')').toString();
    }

    // ------------------------------------------------------------------ helpers

    /** Short, single-line description of a throwable for logs and the health view (no stack, bounded). */
    static String describe(Throwable error) {
        if (error == null) {
            return "unknown error";
        }
        String message = error.getMessage();
        String text = error.getClass().getSimpleName() + (message == null || message.isBlank() ? "" : ": " + message);
        text = text.replace('\r', ' ').replace('\n', ' ');
        return text.length() > 200 ? text.substring(0, 200) : text;
    }

    /** Errors that must not be swallowed (the JVM is in trouble); everything else is a module bug we isolate. */
    static boolean isFatal(Throwable error) {
        return error instanceof OutOfMemoryError;
    }
}
