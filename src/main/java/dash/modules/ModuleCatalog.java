package dash.modules;

import dash.mcp.McpJson;
import dash.modules.ModuleExpr.Problem;

import java.io.IOException;
import java.io.InputStream;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Duration;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** Where modules come from: the official ones inside Dash and the public list of the community. */
public final class ModuleCatalog {
    public static final String DEFAULT_INDEX = "https://raw.githubusercontent.com/Framepersecond/Dash-Modules/main/index.json";
    private static final long FRESH_MILLIS = 30 * 60_000L;

    public record Entry(String id, String name, String version, String author, String about, String icon, String category, String file, String sha256) {
    }

    /** {@code problem} is empty when the list could be read (it may still have no entries). */
    public record Community(List<Entry> entries, String problem, long at) {
    }

    private final String index;
    private final HttpClient http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(5)).followRedirects(HttpClient.Redirect.NEVER).build();
    private volatile Community known;

    public ModuleCatalog(String index) {
        this.index = index == null || index.isBlank() ? DEFAULT_INDEX : index.trim();
    }

    /** The official modules in the order of the file {@code modules/index.txt}. */
    public static Map<String, ModuleDef> bundled(java.util.function.Consumer<String> warn) {
        Map<String, ModuleDef> out = new LinkedHashMap<>();
        for (String id : resource("index.txt").split("\\s+")) {
            if (id.isBlank()) {
                continue;
            }
            try {
                ModuleDef def = ModuleDef.parse(resource(id + ".json"));
                if (!def.id.equals(id)) {
                    throw new Problem("the file and the id differ");
                }
                out.put(id, def);
            } catch (Problem ex) {
                warn.accept("The official module " + id + " cannot be used: " + ex.getMessage());
            }
        }
        return out;
    }

    static String resource(String name) {
        try (InputStream in = ModuleCatalog.class.getClassLoader().getResourceAsStream("modules/" + name)) {
            return in == null ? "" : new String(in.readAllBytes(), StandardCharsets.UTF_8);
        } catch (IOException ex) {
            return "";
        }
    }

    /** What was loaded last, or null. Never waits. */
    public Community known() {
        return known;
    }

    /** Loads the public list (waits for the network; not on the server thread). */
    public Community load(boolean again) {
        Community before = known;
        if (!again && before != null && System.currentTimeMillis() - before.at() < (before.problem().isEmpty() ? FRESH_MILLIS : 60_000)) {
            return before;
        }
        Community fresh;
        try {
            fresh = new Community(read(fetch(URI.create(index), 1024 * 1024)), "", System.currentTimeMillis());
        } catch (NoList ex) {
            fresh = new Community(List.of(), "", System.currentTimeMillis());
        } catch (IOException | RuntimeException ex) {
            fresh = new Community(before == null ? List.of() : before.entries(), "The community list cannot be reached right now.", System.currentTimeMillis());
        }
        known = fresh;
        return fresh;
    }

    static List<Entry> read(String json) {
        List<Entry> out = new ArrayList<>();
        List<Object> items = McpJson.asArray(McpJson.parseObject(json).get("modules"));
        for (Object item : items == null ? new ArrayList<>() : items) {
            Map<String, Object> m = McpJson.asObject(item);
            if (m == null || out.size() >= 2000) {
                continue;
            }
            Entry e = new Entry(text(m, "id"), text(m, "name"), text(m, "version"), text(m, "author"), text(m, "about"), text(m, "icon"), text(m, "category"), text(m, "file"), text(m, "sha256"));
            // broken entries are left out, the rest of the list still works
            if (ModuleDef.ID.matcher(e.id()).matches() && !e.name().isBlank() && e.sha256().matches("[0-9a-f]{64}") && e.file().matches("[A-Za-z0-9_-]+(/[A-Za-z0-9_-]+){0,4}\\.json")) {
                out.add(new Entry(e.id(), e.name(), e.version(), e.author(), e.about(), e.icon().matches("[a-z0-9_]{1,40}") ? e.icon() : "extension",
                        ModuleDef.CATEGORIES.contains(e.category()) ? e.category() : "Other", e.file(), e.sha256()));
            }
        }
        return out;
    }

    private static String text(Map<String, Object> m, String key) {
        String s = m.get(key) instanceof String t ? t : "";
        return s.length() > 300 ? s.substring(0, 300) : s;
    }

    /** Loads one module of the list and checks that it is exactly the file the list names. */
    public ModuleDef download(Entry e) throws IOException {
        String json = fetch(URI.create(index).resolve(e.file()), ModuleDef.MAX_FILE);
        try {
            String hash = HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(json.getBytes(StandardCharsets.UTF_8)));
            if (!hash.equals(e.sha256())) {
                throw new Problem("The file does not match the community list. It was not installed.");
            }
        } catch (NoSuchAlgorithmException ex) {
            throw new IOException(ex);
        }
        ModuleDef def = ModuleDef.parse(json);
        if (!def.id.equals(e.id())) {
            throw new Problem("The file does not match the community list. It was not installed.");
        }
        return def;
    }

    private static final class NoList extends IOException {
    }

    private String fetch(URI uri, int limit) throws IOException {
        if (!"https".equals(uri.getScheme()) && !("http".equals(uri.getScheme()) && List.of("127.0.0.1", "localhost").contains(uri.getHost()))) {
            throw new IOException("only https is allowed");
        }
        try {
            HttpResponse<InputStream> answer = http.send(HttpRequest.newBuilder(uri).timeout(Duration.ofSeconds(10)).header("User-Agent", "Dash").build(), HttpResponse.BodyHandlers.ofInputStream());
            try (InputStream in = answer.body()) {
                if (answer.statusCode() == 404) {
                    throw new NoList();
                }
                if (answer.statusCode() != 200) {
                    throw new IOException("status " + answer.statusCode());
                }
                byte[] data = in.readNBytes(limit + 1);
                if (data.length > limit) {
                    throw new IOException("the file is too large");
                }
                return new String(data, StandardCharsets.UTF_8);
            }
        } catch (InterruptedException ex) {
            Thread.currentThread().interrupt();
            throw new IOException(ex);
        }
    }
}
