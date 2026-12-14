package dash.update;

import dash.mcp.McpJson;
import dash.update.UpdateModels.RemoteVersion;
import dash.update.UpdateModels.Source;

import java.io.IOException;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Pattern;

/**
 * The newest GitHub release of a repository as a {@link RemoteVersion}. Used for plugins that are not on Modrinth and
 * for which the operator named a repository ({@code PluginName=owner/repo}). A release asset is only accepted when
 * GitHub published its SHA-256 digest ({@code digest: "sha256:..."}), the same rule the Dash self-update uses.
 * Platform free.
 */
public final class GithubApi {
    public static final String DEFAULT_BASE = "https://api.github.com";
    private static final Pattern REPO = Pattern.compile("[A-Za-z0-9_.-]{1,100}/[A-Za-z0-9_.-]{1,100}");

    private final ModrinthApi.Http http;
    private final String base;

    public GithubApi(ModrinthApi.Http http, String base) {
        this.http = http;
        this.base = base == null || base.isBlank() ? DEFAULT_BASE : base.replaceAll("/+$", "");
    }

    public static boolean validRepo(String repo) {
        return repo != null && REPO.matcher(repo).matches() && !repo.contains("..");
    }

    /** The latest non-draft release, or null when the repository has none or none with a usable jar. */
    public RemoteVersion latest(String repo, String pluginName) throws IOException {
        if (!validRepo(repo)) {
            throw new IOException("Not a GitHub repository (owner/name).");
        }
        return parseRelease(http.get(base + "/repos/" + repo + "/releases/latest"), repo, pluginName);
    }

    public static RemoteVersion parseRelease(String json, String repo, String pluginName) {
        Map<String, Object> r = McpJson.parseObject(json);
        if (Boolean.TRUE.equals(r.get("draft"))) {
            return null;
        }
        String tag = r.get("tag_name") instanceof String s ? s : "";
        List<Object> assets = McpJson.asArray(r.get("assets"));
        if (tag.isBlank() || assets == null) {
            return null;
        }
        Map<String, Object> best = null;
        int bestScore = -1;
        String needle = pluginName == null ? "" : pluginName.toLowerCase(Locale.ROOT);
        for (Object o : assets) {
            Map<String, Object> a = McpJson.asObject(o);
            String name = a != null && a.get("name") instanceof String s ? s : "";
            String lower = name.toLowerCase(Locale.ROOT);
            if (!lower.endsWith(".jar") || lower.contains("-sources") || lower.contains("-javadoc") || lower.contains("-api.")) {
                continue;
            }
            int score = 1 + (!needle.isEmpty() && lower.contains(needle) ? 2 : 0);
            if (score > bestScore) {
                best = a;
                bestScore = score;
            }
        }
        if (best == null) {
            return null;
        }
        String digest = best.get("digest") instanceof String s ? s.toLowerCase(Locale.ROOT) : "";
        String sha256 = digest.startsWith("sha256:") ? digest.substring(7) : "";
        String version = tag.replaceFirst("^[vV](?=\\d)", "");
        boolean pre = Boolean.TRUE.equals(r.get("prerelease"));
        String type = pre ? (VersionOrder.guessType(version).equals("alpha") ? "alpha" : "beta") : VersionOrder.guessType(version);
        String body = r.get("body") instanceof String s ? s : "";
        if (body.length() > ModrinthApi.MAX_CHANGELOG) {
            body = body.substring(0, ModrinthApi.MAX_CHANGELOG) + "\n...";
        }
        return new RemoteVersion(Source.GITHUB, repo, tag, version, type,
                r.get("published_at") instanceof String s ? s : "", body, List.of(), List.of(),
                best.get("name") instanceof String s ? s : "",
                best.get("browser_download_url") instanceof String s ? s : "", "", sha256,
                best.get("size") instanceof Number n ? n.longValue() : 0);
    }
}
