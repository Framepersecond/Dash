package dash.ui;

import dash.feature.FeatureHost;
import dash.feature.FeatureModule;
import dash.feature.FeatureRequest;
import dash.feature.FeatureResponse;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.List;
import java.util.Locale;
import java.util.Properties;
import java.util.regex.Pattern;

/**
 * Per-user interface preferences that follow the account from browser to browser: the navigation layout (order,
 * custom categories, hidden entries, rail pins; an opaque JSON text that only the browser interprets) and the accent
 * color. The main admin also sets the accent every user sees until they pick their own. Platform free; identical in
 * Dash, ForgeDash, FabricDash and NeoDash.
 *
 * <p>The layout only rearranges what the server already rendered for the user: permission filtering stays in the
 * page renderer, so a stored layout can never reveal an entry the user may not open.
 */
public final class UiPrefsModule implements FeatureModule {
    public static final String ID = "uiprefs";
    /** Granted to every account by the panel (own account settings). */
    static final String PERMISSION = "dash.web.account.security";
    static final String DEFAULT_KEY = "features.uiprefs.default-accent";
    static final int MAX_NAV = 8000;
    static final int MAX_USERS = 2000;
    private static final Pattern HEX = Pattern.compile("#[0-9a-f]{6}");
    private static final String FILE = "prefs.properties";

    /** Admin default accent for {@code HtmlTemplate}; read on every page render, so a plain volatile field. */
    private static volatile String defaultAccent = "";

    private volatile FeatureHost host;
    private static final Object lock = new Object();

    /** The accent the main admin chose for everybody ("" = built-in cyan). Safe for an HTML attribute. */
    public static String defaultAccent() {
        return defaultAccent;
    }

    /** "cyan", "violet", "green", "#rrggbb" or "" when the value is not one of them. */
    public static String normalizeAccent(String value) {
        if (value == null) {
            return "";
        }
        String v = value.trim().toLowerCase(Locale.ROOT);
        if ("cyan".equals(v) || "violet".equals(v) || "green".equals(v) || HEX.matcher(v).matches()) {
            return v;
        }
        return "";
    }

    @Override
    public String id() {
        return ID;
    }

    @Override
    public String displayName() {
        return "Interface preferences";
    }

    @Override
    public void onEnable(FeatureHost host) {
        this.host = host;
        defaultAccent = normalizeAccent(host.configString(DEFAULT_KEY, ""));
    }

    @Override
    public void onDisable() {
        defaultAccent = "";
    }

    @Override
    public List<ApiEndpoint> apiEndpoints() {
        return List.of(
                // one path, two methods: GET reads, POST (same-origin, checked by the host) saves
                new ApiEndpoint("prefs", PERMISSION, java.util.Set.of("GET", "POST"), false, "write",
                        r -> "POST".equals(r.method()) ? save(r) : read(r)),
                ApiEndpoint.post("default-accent", PERMISSION, this::saveDefault).adminOnly());
    }

    // ------------------------------------------------------------------ handlers

    private FeatureResponse read(FeatureRequest r) {
        String user = key(r.user());
        if (user.isEmpty()) {
            return FeatureResponse.error(401, "No session");
        }
        Properties p = load();
        return FeatureResponse.json("{\"ok\":true,\"nav\":" + FeatureResponse.quote(p.getProperty(user + ".nav", ""))
                + ",\"accent\":" + FeatureResponse.quote(normalizeAccent(p.getProperty(user + ".accent", "")))
                + ",\"defaultAccent\":" + FeatureResponse.quote(defaultAccent)
                + ",\"canSetDefault\":" + r.isMainAdmin() + "}");
    }

    private FeatureResponse save(FeatureRequest r) {
        String user = key(r.user());
        if (user.isEmpty()) {
            return FeatureResponse.error(401, "No session");
        }
        String nav = r.form("nav");
        String accent = r.form("accent");
        if (nav != null) {
            nav = nav.trim();
            if (nav.length() > MAX_NAV) {
                return FeatureResponse.error(413, "The navigation layout is too large.");
            }
            if (!nav.isEmpty() && !(nav.startsWith("{") && nav.endsWith("}"))) {
                return FeatureResponse.error(400, "The navigation layout is not valid.");
            }
        }
        if (accent != null && !accent.isBlank() && normalizeAccent(accent).isEmpty()) {
            return FeatureResponse.error(400, "Unknown accent color.");
        }
        synchronized (lock) {
            Properties p = load();
            if (!p.containsKey(user + ".nav") && !p.containsKey(user + ".accent") && users(p) >= MAX_USERS) {
                return FeatureResponse.error(507, "Too many stored preferences.");
            }
            put(p, user + ".nav", nav);
            put(p, user + ".accent", accent == null ? null : normalizeAccent(accent));
            if (!store(p)) {
                return FeatureResponse.error(500, "Could not save the preferences.");
            }
        }
        return FeatureResponse.json("{\"ok\":true}");
    }

    private FeatureResponse saveDefault(FeatureRequest r) {
        String raw = r.form("accent");
        String accent = normalizeAccent(raw);
        if (raw != null && !raw.isBlank() && accent.isEmpty()) {
            return FeatureResponse.error(400, "Unknown accent color.");
        }
        FeatureHost h = host;
        if (h != null) {
            h.configSet(DEFAULT_KEY, accent);
            h.audit("UI_DEFAULT_ACCENT", "accent=" + (accent.isEmpty() ? "built-in" : accent), r.user(), r.clientIp());
        }
        defaultAccent = accent;
        return FeatureResponse.json("{\"ok\":true,\"defaultAccent\":" + FeatureResponse.quote(accent) + "}");
    }

    /**
     * The account {@code from} was merged into {@code to}: settings {@code to} never chose are taken over, the rest is
     * dropped. {@code dir} is the data folder of this module.
     */
    public static void adoptUser(Path dir, String from, String to) throws IOException {
        Path f = dir.resolve(FILE);
        synchronized (lock) {
            if (!Files.isRegularFile(f)) {
                return;
            }
            Properties p = new Properties();
            try (InputStream in = Files.newInputStream(f)) {
                p.load(in);
            }
            boolean changed = false;
            for (String field : List.of(".nav", ".accent")) {
                String value = (String) p.remove(key(from) + field);
                if (value != null) {
                    p.putIfAbsent(key(to) + field, value);
                    changed = true;
                }
            }
            if (changed) {
                write(p, f);
            }
        }
    }

    // ------------------------------------------------------------------ storage

    private static String key(String user) {
        if (user == null) {
            return "";
        }
        // Properties keys: the dot separates the field, so it must not appear in the user part.
        return user.trim().toLowerCase(Locale.ROOT).replaceAll("[^a-z0-9_@+-]", "_");
    }

    private static void put(Properties p, String key, String value) {
        if (value == null) {
            return;
        }
        if (value.isEmpty()) {
            p.remove(key);
        } else {
            p.setProperty(key, value);
        }
    }

    private static int users(Properties p) {
        java.util.Set<String> names = new java.util.HashSet<>();
        for (String k : p.stringPropertyNames()) {
            int dot = k.lastIndexOf('.');
            names.add(dot < 0 ? k : k.substring(0, dot));
        }
        return names.size();
    }

    private Path file() throws IOException {
        FeatureHost h = host;
        if (h == null) {
            throw new IOException("module not enabled");
        }
        return h.moduleDataDir(ID).resolve(FILE);
    }

    private Properties load() {
        Properties p = new Properties();
        try {
            Path f = file();
            if (Files.isRegularFile(f)) {
                try (InputStream in = Files.newInputStream(f)) {
                    p.load(in);
                }
            }
        } catch (IOException | IllegalArgumentException ex) {
            FeatureHost h = host;
            if (h != null) {
                h.warn("Could not read the interface preferences", ex);
            }
        }
        return p;
    }

    private static void write(Properties p, Path f) throws IOException {
        Path tmp = f.resolveSibling(FILE + ".tmp");
        try (OutputStream out = Files.newOutputStream(tmp)) {
            p.store(out, "Dash interface preferences per user (navigation layout, accent color)");
        }
        try {
            Files.move(tmp, f, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
        } catch (IOException atomicFailed) {
            Files.move(tmp, f, StandardCopyOption.REPLACE_EXISTING);
        }
    }

    private boolean store(Properties p) {
        try {
            write(p, file());
            return true;
        } catch (IOException ex) {
            FeatureHost h = host;
            if (h != null) {
                h.warn("Could not save the interface preferences", ex);
            }
            return false;
        }
    }
}
