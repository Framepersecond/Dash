package dash.feature;

import com.sun.net.httpserver.HttpServer;
import dash.community.NameRules;
import dash.community.PublicUi;
import dash.web.BundledM3;
import dash.web.BundledMotion;
import dash.web.BundledPublic;
import dash.web.I18n;

import java.io.IOException;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.regex.Pattern;

/**
 * The public website of a Dash server: the pages of the {@link PublicModule}s (status, whitelist application, ban appeal)
 * behind their own listener, so a reverse proxy or domain can point at it without exposing the panel.
 *
 * <p>Settings ({@code config.yml}, edited by the main admin under "Public website" on the Status page, every change applies
 * live): {@code public-site.enabled} (default false), {@code .port}, {@code .bind} (default 127.0.0.1),
 * {@code .also-on-panel} (keep the public pages on the panel port as well), {@code .title}, {@code .tagline},
 * {@code .base-url}; the path of each page is {@code features.<module id>.path}. With the site off, nothing changes: the pages
 * are served by the panel as before. With the site on, they are served on the public port and, unless {@code also-on-panel},
 * no longer on the panel port.
 *
 * <p>The listener serves {@code /} (landing page), the public pages, and the few bundled design files the pages load
 * ({@link #isPublicAsset}); everything else is 404. It uses the same gate as the panel ({@link FeatureHttp}): per-address
 * limit, body limits, client address through the configured trusted proxies. Platform free (JDK HTTP server).
 */
public final class PublicSite {
    public static final String K = "public-site.";
    private static final Pattern SEGMENT = Pattern.compile("/[a-z0-9][a-z0-9_-]{0,31}");
    private static final Pattern BIND = Pattern.compile("[0-9A-Fa-f:.]{2,45}");
    private static final Pattern BASE_URL = Pattern.compile("https?://[A-Za-z0-9.-]{1,100}(:[0-9]{1,5})?(/[A-Za-z0-9._~/-]{0,60})?");
    private static final Pattern DICTIONARY = Pattern.compile("/assets/i18n/[A-Za-z0-9_-]{1,40}\\.js");
    private static final Map<FeatureHost, PublicSite> SITES = new ConcurrentHashMap<>();

    /** The site settings. {@code title}/{@code tagline}/{@code baseUrl} are empty when not set. */
    public record Settings(boolean enabled, int port, String bind, boolean alsoOnPanel, String title, String tagline, String baseUrl) {
    }

    /** One public page: {@code key} = module id + "|" + config key, {@code path} the live path, {@code on} = switched on and serving. */
    public record Page(String key, String label, String defaultPath, String path, boolean on, String configKey) {
    }

    /** Result of {@link #save}. */
    public record Result(boolean ok, String message) {
    }

    private final FeatureHost host;
    private final FeatureHttp http;
    private final Object lock = new Object();
    private HttpServer server;
    private ExecutorService pool;
    private String running = "";
    private String lastError = "";

    PublicSite(FeatureHost host, FeatureHttp http) {
        this.host = host;
        this.http = http;
        SITES.put(host, this);
    }

    /** The public site of this server's panel (a server runs one panel), or null when none is running. */
    public static PublicSite any() {
        for (PublicSite site : SITES.values()) {
            return site;
        }
        return null;
    }

    /** The public site of the host's panel, or null when the host runs no {@link FeatureHttp}. */
    public static PublicSite of(FeatureHost host) {
        return host == null ? null : SITES.get(host);
    }

    // ------------------------------------------------------------------ settings

    public Settings settings() {
        long port = host.configLong(K + "port", 8081);
        return new Settings(host.configBoolean(K + "enabled", false), (int) Math.max(1, Math.min(65535, port)),
                cleanBind(host.configString(K + "bind", "127.0.0.1")), host.configBoolean(K + "also-on-panel", false),
                NameRules.line(host.configString(K + "title", ""), 60), NameRules.line(host.configString(K + "tagline", ""), 200),
                cleanBaseUrl(host.configString(K + "base-url", "")));
    }

    /** The public address in use and where it comes from (see {@link PublicAddress}). */
    public PublicAddress.Info addressInfo() {
        return PublicAddress.info(host);
    }

    /** The port players use for the public pages, without a proxy in front. */
    public long playerPort() {
        return servedOnPanel() ? host.configLong("port", 8080) : settings().port();
    }

    /** True when the panel port answers the public pages (site off = the old behaviour, or the explicit also-on-panel switch). */
    public boolean servedOnPanel() {
        Settings s = settings();
        return !s.enabled() || s.alsoOnPanel();
    }

    /** The public pages with their live paths. */
    public List<Page> pages() {
        return http.publicPages();
    }

    /** The public base URL without a trailing slash, or "". */
    static String cleanBaseUrl(String raw) {
        String value = raw == null ? "" : raw.trim();
        while (value.endsWith("/")) {
            value = value.substring(0, value.length() - 1);
        }
        return BASE_URL.matcher(value).matches() ? value : "";
    }

    private static String cleanBind(String raw) {
        String value = raw == null ? "" : raw.trim();
        return BIND.matcher(value).matches() ? value : "127.0.0.1";
    }

    /**
     * {@code path} below the public address of this server (what the main admin typed, else the address learned from the main admin's
     * browser, see {@link PublicAddress}), or {@code path} itself (a relative link) when no address is known yet.
     */
    public static String absolute(FeatureHost host, String path) {
        String base = PublicAddress.base(host);
        return base.isEmpty() || path == null || !path.startsWith("/") ? path : base + path;
    }

    /** {@code /name} (lower case, one segment) from what an admin typed, or "" for empty input. */
    public static String normalize(String raw) {
        String value = raw == null ? "" : raw.trim().toLowerCase(java.util.Locale.ROOT);
        if (value.isEmpty()) {
            return "";
        }
        return value.startsWith("/") ? value : "/" + value;
    }

    // ------------------------------------------------------------------ save

    /**
     * Validates everything first and writes nothing on an error. {@code paths}: page key -> requested path (empty = the
     * default). Refused: a path that is not one lower-case word, a core panel path, the path of a module's staff page, a
     * path used twice. Then the settings are written, the listener is started, restarted or stopped as needed (live) and
     * the page paths are active immediately.
     */
    public Result save(boolean enabled, String portRaw, String bind, boolean alsoOnPanel, String title, String tagline, String baseUrl,
            Map<String, String> paths) {
        int port;
        try {
            port = Integer.parseInt(portRaw == null ? "" : portRaw.trim());
        } catch (NumberFormatException ex) {
            return new Result(false, "The port must be a number between 1024 and 65535.");
        }
        if (port < 1024 || port > 65535) {
            return new Result(false, "The port must be a number between 1024 and 65535.");
        }
        if (port == host.configLong("port", -1)) {
            return new Result(false, "The public website needs its own port; " + port + " is the panel's port.");
        }
        String bindClean = bind == null ? "" : bind.trim();
        if (bindClean.isEmpty()) {
            bindClean = "127.0.0.1";
        }
        if (!BIND.matcher(bindClean).matches() || !validAddress(bindClean)) {
            return new Result(false, "The bind address must be an IP address such as 127.0.0.1 or 0.0.0.0.");
        }
        String url = baseUrl == null ? "" : baseUrl.trim();
        if (!url.isEmpty() && cleanBaseUrl(url).isEmpty()) {
            return new Result(false, "The public base URL must look like https://paper.example.de (no query, no login).");
        }
        String problem = checkPaths(paths);
        if (problem != null) {
            return new Result(false, problem);
        }
        long before = playerPort();
        host.configSet(K + "enabled", enabled);
        host.configSet(K + "port", port);
        host.configSet(K + "bind", bindClean);
        host.configSet(K + "also-on-panel", alsoOnPanel);
        host.configSet(K + "title", NameRules.line(title, 60));
        host.configSet(K + "tagline", NameRules.line(tagline, 200));
        host.configSet(K + "base-url", cleanBaseUrl(url));
        PublicAddress.portMoved(host, before, playerPort());
        Map<String, Page> byKey = new LinkedHashMap<>();
        for (Page page : pages()) {
            byKey.put(page.key(), page);
        }
        for (Map.Entry<String, String> e : paths.entrySet()) {
            Page page = byKey.get(e.getKey());
            if (page != null) {
                String wanted = normalize(e.getValue());
                host.configSet(page.configKey(), wanted.equals(page.defaultPath()) ? "" : wanted);
            }
        }
        PublicUi.setBrand(NameRules.line(title, 60));
        String state = apply();
        return new Result(true, state.isEmpty() ? "The public website settings were saved. Paths apply immediately." : "The settings were saved. " + state);
    }

    private static boolean validAddress(String literal) {
        try {
            return InetAddress.getByName(literal) != null; // a literal: no name lookup happens for these characters
        } catch (IOException | RuntimeException ex) {
            return false;
        }
    }

    /** Null when the requested paths are acceptable, else the sentence for the admin. */
    String checkPaths(Map<String, String> requested) {
        java.util.Set<String> routeRoots = new java.util.HashSet<>();
        for (String path : http.registry().routePaths()) {
            routeRoots.add(firstSegment(path));
        }
        Map<String, String> used = new LinkedHashMap<>();
        for (Page page : pages()) {
            String wanted = requested.containsKey(page.key()) ? normalize(requested.get(page.key())) : page.path();
            if (wanted.isEmpty()) {
                wanted = page.defaultPath();
            }
            if (!SEGMENT.matcher(wanted).matches()) {
                return "The path of \"" + page.label() + "\" must be one lower-case word (letters, digits, - or _), for example " + page.defaultPath() + ".";
            }
            String root = wanted.substring(1);
            boolean ownStatus = wanted.equals(page.defaultPath()) && PublicModule.ownsCorePath(wanted);
            if (!ownStatus && FeatureRegistry.RESERVED_PATH_ROOTS.contains(root)) {
                return "The path " + wanted + " belongs to the panel and cannot be used for \"" + page.label() + "\".";
            }
            if (routeRoots.contains(root)) {
                return "The path " + wanted + " is used by a panel page and cannot be used for \"" + page.label() + "\".";
            }
            String other = used.put(wanted, page.label());
            if (other != null) {
                return "The path " + wanted + " is used twice (\"" + other + "\" and \"" + page.label() + "\").";
            }
        }
        // a path also must not swallow the sub-paths of another page (/status.json, /status/badge.svg)
        for (Map.Entry<String, String> a : used.entrySet()) {
            for (Map.Entry<String, String> b : used.entrySet()) {
                if (!a.getKey().equals(b.getKey()) && PublicModule.covers(a.getKey(), b.getKey())) {
                    return "The path " + b.getKey() + " would overlap with " + a.getKey() + ".";
                }
            }
        }
        return null;
    }

    private static String firstSegment(String path) {
        String p = path.startsWith("/") ? path.substring(1) : path;
        int slash = p.indexOf('/');
        return slash < 0 ? p : p.substring(0, slash);
    }

    // ------------------------------------------------------------------ listener

    /** The bundled files the public pages load: design stylesheet and scripts, motion, language runtime and dictionaries. */
    public static boolean isPublicAsset(String path) {
        if (path == null) {
            return false;
        }
        return path.equals(BundledM3.STYLE_PATH) || path.equals(BundledM3.ELEMENTS_PATH) || path.equals(BundledM3.RUNTIME_PATH)
                || path.equals(BundledMotion.SCRIPT_PATH) || path.equals(BundledMotion.STYLE_PATH) || path.equals(I18n.runtimePath())
                || BundledPublic.isAsset(path) || DICTIONARY.matcher(path).matches();
    }

    /**
     * Makes the listener match the settings: starts it when the site is on, stops it when off, restarts it when the port or
     * bind address changed. Returns "" when all is as configured, else a sentence for the admin (for example port in use).
     */
    public String apply() {
        synchronized (lock) {
            Settings s = settings();
            PublicUi.setBrand(s.title());
            String wanted = s.enabled() ? s.bind() + ":" + s.port() : "";
            if (wanted.equals(running)) {
                return s.enabled() && server == null ? lastError : "";
            }
            stopLocked();
            running = "";
            lastError = "";
            if (!s.enabled()) {
                return "";
            }
            try {
                HttpServer created = HttpServer.create(new InetSocketAddress(InetAddress.getByName(s.bind()), s.port()), 0);
                created.createContext("/", http::handlePublicSite);
                pool = Executors.newFixedThreadPool(6, runnable -> {
                    Thread thread = new Thread(runnable, "dash-public-site");
                    thread.setDaemon(true);
                    return thread;
                });
                created.setExecutor(pool);
                created.start();
                server = created;
                running = wanted;
                host.info("Public website listening on " + wanted);
            } catch (IOException | RuntimeException ex) {
                stopLocked();
                running = wanted; // do not retry on every call; a changed setting retries
                lastError = "The public website could not start on " + wanted + " (" + (ex.getMessage() == null ? "error" : NameRules.line(ex.getMessage(), 80)) + ").";
                host.warn(lastError, null);
                return lastError;
            }
            return "";
        }
    }

    /** Stops the listener (server shutdown). */
    public void stop() {
        synchronized (lock) {
            stopLocked();
            running = "";
        }
    }

    private void stopLocked() {
        if (server != null) {
            try {
                server.stop(0);
            } catch (RuntimeException ignored) {
                // already stopped
            }
            server = null;
        }
        if (pool != null) {
            pool.shutdownNow();
            pool = null;
        }
    }

    /** The port the listener is bound to, or -1 when it is not running. */
    public int boundPort() {
        synchronized (lock) {
            return server == null ? -1 : server.getAddress().getPort();
        }
    }

    /** Why the listener is not running although the site is on, or "". */
    public String lastError() {
        synchronized (lock) {
            return lastError;
        }
    }
}
