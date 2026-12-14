package dash.update;

import dash.mcp.McpJson;
import dash.update.UpdateModels.RemoteVersion;
import dash.update.UpdateModels.Source;

import java.io.IOException;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * The part of the Modrinth API the update manager needs: look up installed jars by their SHA-512 and ask for the newest
 * compatible version of each. Only read-only lookups, no credentials are ever sent. Responses are parsed strictly into
 * {@link RemoteVersion}; the HTTP layer is injected so tests and the local mock can stand in for the real service.
 * Platform free.
 */
public final class ModrinthApi {
    public static final String DEFAULT_BASE = "https://api.modrinth.com/v2";
    static final int BATCH = 100;
    static final int MAX_CHANGELOG = 6000;

    /** Minimal JSON-over-HTTP transport. */
    public interface Http {
        String get(String url) throws IOException;

        String post(String url, String json) throws IOException;
    }

    private final Http http;
    private final String base;

    public ModrinthApi(Http http, String base) {
        this.http = http;
        this.base = base == null || base.isBlank() ? DEFAULT_BASE : base.replaceAll("/+$", "");
    }

    /** The versions the given jar hashes belong to (hash to version); unknown hashes are simply missing. */
    public Map<String, RemoteVersion> versionsByHash(List<String> sha512) throws IOException {
        Map<String, RemoteVersion> out = new LinkedHashMap<>();
        for (int i = 0; i < sha512.size(); i += BATCH) {
            List<String> part = sha512.subList(i, Math.min(sha512.size(), i + BATCH));
            String body = McpJson.write(McpJson.obj("hashes", new ArrayList<Object>(part), "algorithm", "sha512"));
            out.putAll(parseVersionMap(http.post(base + "/version_files", body)));
        }
        return out;
    }

    /** The newest version per hash that fits the loaders and Minecraft versions (Modrinth's own filter). */
    public Map<String, RemoteVersion> latestByHash(List<String> sha512, List<String> loaders, List<String> gameVersions) throws IOException {
        Map<String, RemoteVersion> out = new LinkedHashMap<>();
        for (int i = 0; i < sha512.size(); i += BATCH) {
            List<String> part = sha512.subList(i, Math.min(sha512.size(), i + BATCH));
            String body = McpJson.write(McpJson.obj("hashes", new ArrayList<Object>(part), "algorithm", "sha512",
                    "loaders", new ArrayList<Object>(loaders), "game_versions", new ArrayList<Object>(gameVersions)));
            out.putAll(parseVersionMap(http.post(base + "/version_files/update", body)));
        }
        return out;
    }

    /** Parses {@code {"<hash>": <version>, ...}}; entries that are not usable versions are skipped. */
    public static Map<String, RemoteVersion> parseVersionMap(String json) {
        Map<String, RemoteVersion> out = new LinkedHashMap<>();
        Map<String, Object> root = McpJson.parseObject(json);
        for (Map.Entry<String, Object> entry : root.entrySet()) {
            Map<String, Object> version = McpJson.asObject(entry.getValue());
            if (version == null) {
                continue;
            }
            RemoteVersion parsed = parseVersion(version);
            if (parsed != null) {
                out.put(entry.getKey().toLowerCase(Locale.ROOT), parsed);
            }
        }
        return out;
    }

    /** One Modrinth version object; null when it carries no id or no jar file. */
    public static RemoteVersion parseVersion(Map<String, Object> v) {
        String id = text(v.get("id"));
        if (id.isBlank()) {
            return null;
        }
        Map<String, Object> file = primaryFile(McpJson.asArray(v.get("files")));
        String changelog = text(v.get("changelog"));
        if (changelog.length() > MAX_CHANGELOG) {
            changelog = changelog.substring(0, MAX_CHANGELOG) + "\n...";
        }
        String fileName = "";
        String url = "";
        String sha512 = "";
        String sha256 = "";
        long size = 0;
        if (file != null) {
            fileName = text(file.get("filename"));
            url = text(file.get("url"));
            size = file.get("size") instanceof Number n ? n.longValue() : 0;
            Map<String, Object> hashes = McpJson.asObject(file.get("hashes"));
            if (hashes != null) {
                sha512 = text(hashes.get("sha512")).toLowerCase(Locale.ROOT);
                sha256 = text(hashes.get("sha256")).toLowerCase(Locale.ROOT);
            }
        }
        return new RemoteVersion(Source.MODRINTH, text(v.get("project_id")), id, text(v.get("version_number")),
                text(v.get("version_type")), text(v.get("date_published")), changelog, strings(v.get("game_versions")),
                strings(v.get("loaders")), fileName, url, sha512, sha256, size);
    }

    private static Map<String, Object> primaryFile(List<Object> files) {
        if (files == null) {
            return null;
        }
        Map<String, Object> firstJar = null;
        for (Object o : files) {
            Map<String, Object> f = McpJson.asObject(o);
            if (f == null || !text(f.get("filename")).toLowerCase(Locale.ROOT).endsWith(".jar")) {
                continue;
            }
            if (Boolean.TRUE.equals(f.get("primary"))) {
                return f;
            }
            if (firstJar == null) {
                firstJar = f;
            }
        }
        return firstJar;
    }

    private static List<String> strings(Object value) {
        List<Object> list = McpJson.asArray(value);
        List<String> out = new ArrayList<>();
        if (list != null) {
            for (Object o : list) {
                if (o instanceof String s) {
                    out.add(s);
                }
            }
        }
        return out;
    }

    private static String text(Object value) {
        return value instanceof String s ? s : "";
    }

    /** Whether the version lists the server's Minecraft version and one of its loaders. */
    public static boolean compatible(RemoteVersion version, String minecraftVersion, List<String> loaders) {
        boolean game = version.gameVersions().isEmpty() || version.gameVersions().contains(minecraftVersion);
        boolean loader = version.loaders().isEmpty();
        for (String l : version.loaders()) {
            if (loaders.contains(l.toLowerCase(Locale.ROOT))) {
                loader = true;
            }
        }
        return game && loader;
    }
}
