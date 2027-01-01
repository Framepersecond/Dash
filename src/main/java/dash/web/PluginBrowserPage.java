package dash.web;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import dash.Dash;
import dash.security.SafeHttpDownloads;
import org.bukkit.Bukkit;

import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.net.URLConnection;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.stream.Stream;

/** Plugin browser (Modrinth search, update scan, direct install) in the "Dash M3 Expressive v2" design language. */
public final class PluginBrowserPage {

    private static final long SCAN_THROTTLE_MS = 5 * 60 * 1000L;
    private static volatile long lastScanStartedAt;

    private PluginBrowserPage() {
    }

    public static String render(String message) {
        Path root = dash.Compat.serverRoot().toPath().toAbsolutePath().normalize();
        Path dataDir = Dash.getInstance().getDataFolder().toPath().toAbsolutePath().normalize();
        recordStartupScan(root, dataDir, "plugins", "bukkit");
        List<JarInfo> jars = mergeScanState(listJars(root.resolve("plugins")), dataDir.resolve("plugin-browser-scan.json"));
        return renderPage(message, jars, PUMPKIN ? "Pumpkin" : "Bukkit/Paper", HtmlTemplate.PLUGIN_WORD, HtmlTemplate.PLUGINS_WORD,
                "WorldGuard, LuckPerms, BlueMap…", "Bukkit, Paper, Spigot and Purpur",
                "[[\"all_project_types:plugin\"],[\"categories:bukkit\",\"categories:spigot\",\"categories:paper\",\"categories:purpur\"]]",
                "[\"bukkit\",\"spigot\",\"paper\",\"purpur\"]");
    }

    private static final boolean PUMPKIN = dash.pumpkin.Pumpkin.active();

    static String renderPage(String message, List<JarInfo> jars, String loaderLabel, String word, String words,
            String placeholder, String platforms, String facetsJson, String loadersJson) {
        String lower = word.toLowerCase(Locale.ROOT);
        long updates = jars.stream().filter(JarInfo::updateAvailable).count();
        boolean aside = PUMPKIN && dash.pumpkin.PumpkinStore.hasAside();
        StringBuilder html = new StringBuilder(16_000);
        html.append("<div data-screen-label=\"").append(escape(word)).append(" Browser\" style=\"display:flex;flex-direction:column;gap:16px\">");
        if (message != null && !message.isBlank()) {
            html.append(M3.banner("info", escape(message), "info"));
        }
        html.append("<div style=\"display:flex;align-items:center;gap:8px;flex-wrap:wrap\">")
                .append(M3.segLinks(new String[][]{{"/plugins", "extension", "Installed"}, {"/plugin-browser", "travel_explore", "Discover"}}, "/plugin-browser"))
                .append("<span style=\"flex:1\"></span>")
                .append(M3.chip(loaderLabel, "info")).append(M3.chip(jars.size() + (jars.size() == 1 ? " jar" : " jars"), "neutral")).append(updates > 0 ? M3.chip(updates + (updates == 1 ? " update" : " updates"), "warn") : "")
                .append("</div>");
        if (PUMPKIN) {
            html.append(dash.pumpkin.PumpkinStore.notice());
            if (aside) {
                html.append(dash.pumpkin.PumpkinStore.card(HtmlTemplate.can("dash.web.plugins.manage")));
            }
        }

        html.append("<section style=\"background:var(--pc);color:var(--opc);border-radius:48px 48px 48px 16px;padding:28px 32px;display:flex;flex-direction:column;gap:18px;position:relative;overflow:hidden\">")
                .append(M3.shapeSvg(2, 280, "var(--p)", "position:absolute;right:-70px;top:-90px;pointer-events:none;opacity:.3;animation:m3spin 60s linear infinite"))
                .append("<div style=\"position:relative\"><div style=\"font-size:14px;font-weight:600;letter-spacing:.4px\">Modrinth</div><div style=\"font-size:clamp(28px,8vw,40px);line-height:1.2;font-weight:800;font-variation-settings:'wdth' 125;letter-spacing:-1px\">")
                .append(PUMPKIN ? "Find plugins for Pumpkin" : "Find compatible " + escape(words.toLowerCase(Locale.ROOT))).append("</div><div style=\"font-size:15px;margin-top:6px;opacity:.9\">")
                .append(PUMPKIN ? "Paper plugins that Pumpkin translates automatically. Every download is verified and checked first."
                        : "Trusted " + escape(platforms) + " builds for this server version, verified by hash on install.").append("</div></div>")
                .append("<div style=\"display:flex;gap:8px;flex-wrap:wrap;position:relative\"><label style=\"display:flex;align-items:center;gap:10px;height:56px;padding:0 8px 0 20px;border-radius:28px;background:var(--bg);color:var(--onv);flex:1 1 320px;min-width:0;box-sizing:border-box\"><span class=\"material-symbols-rounded\" aria-hidden=\"true\">search</span>")
                .append("<input id=\"browser-query\" type=\"text\" aria-label=\"Search Modrinth\" autocomplete=\"off\" placeholder=\"").append(escape(placeholder)).append("\" style=\"border:0;background:none;outline:none;color:var(--on);font-size:16px;flex:1;min-width:0;padding:0;box-shadow:none\">")
                .append("<button id=\"browser-search\" type=\"button\" style=\"height:48px;padding:0 20px;border:0;border-radius:24px;background:var(--p);color:var(--op);font-size:15px;font-weight:600;cursor:pointer;display:flex;align-items:center;gap:6px\" style-hover=\"border-radius:14px\">Search</button></label>")
                .append("<select id=\"browser-sort\" aria-label=\"Sort\" data-m3-pill=\"56\" data-m3-pill-fill style=\"height:56px;border-radius:28px;border:0;background:var(--bg);color:var(--on);padding:0 20px;font:inherit;font-size:15px;font-weight:600;color-scheme:inherit\"><option value=\"relevance\">Relevance</option><option value=\"downloads\">Downloads</option><option value=\"follows\">Follows</option><option value=\"updated\">Recently updated</option></select></div></section>");

        html.append("<div class=\"pb-layout\" style=\"display:grid;grid-template-columns:minmax(0,1fr) 360px;gap:16px;align-items:start\"><style>@media(max-width:1100px){.pb-layout{grid-template-columns:1fr!important}}</style>")
                .append("<div style=\"min-width:0\"><div id=\"browser-results\" aria-live=\"polite\" style=\"display:grid;grid-template-columns:repeat(auto-fill,minmax(min(300px,100%),1fr));gap:12px\"></div>")
                .append("<div id=\"browser-empty\" style=\"background:var(--scl);border-radius:32px;padding:16px\">").append(M3.empty("travel_explore", "Start with a " + lower + " name or keyword", "Results only include builds for this server version."))
                .append("</div></div><div style=\"display:flex;flex-direction:column;gap:16px;min-width:0\">");

        StringBuilder installed = new StringBuilder("<div style=\"display:flex;flex-direction:column;gap:4px;max-height:520px;overflow-y:auto\">");
        for (int i = 0; i < jars.size(); i++) {
            JarInfo jar = jars.get(i);
            String tone = jar.updateAvailable() ? "warn" : "Current".equalsIgnoreCase(jar.status()) ? "ok" : "neutral";
            installed.append("<div data-installed-jar=\"").append(escapeAttr(jar.name())).append("\" style=\"padding:10px 14px;border-radius:").append(M3.stackRadius(i, jars.size()))
                    .append(";background:var(--bg);display:flex;flex-direction:column;gap:4px\"><div style=\"display:flex;align-items:center;gap:10px\"><span class=\"material-symbols-rounded\" style=\"font-size:20px;color:var(--onv)\">deployed_code</span><div style=\"flex:1;min-width:0\"><div style=\"font-weight:600;font-size:14px;white-space:nowrap;overflow:hidden;text-overflow:ellipsis\">")
                    .append(escape(jar.name())).append("</div><div style=\"font-size:12px;color:var(--onv)\">").append(escape(jar.size())).append("</div></div><span class=\"browser-scan-state\" data-scan-pending=\"")
                    .append("Queued".equalsIgnoreCase(jar.status())).append("\">").append(M3.chip(jar.status(), tone)).append("</span></div>")
                    .append(jar.scanSummary().isBlank() ? "" : "<div style=\"font-size:12px;color:var(--onv);padding-left:30px\">" + escape(jar.scanSummary()) + "</div>")
                    .append("</div>");
        }
        if (jars.isEmpty()) {
            installed.append(M3.empty("deployed_code", "No " + lower + " jars found", null));
        }
        installed.append("</div>");
        if (PUMPKIN && !aside) {
            html.append(dash.pumpkin.PumpkinStore.card(HtmlTemplate.can("dash.web.plugins.manage")));
        }
        html.append(M3.section("radar", "Update scan", null,
                "<div style=\"font-size:13px;color:var(--onv)\">Dash hashes installed jars at startup and refreshes update hints when this page opens.</div>" + installed));
        html.append(M3.section("link", "Direct jar install", null,
                "<form action=\"/action\" method=\"post\" data-toast=\"Installing…\" style=\"display:flex;flex-direction:column;gap:16px;margin:4px 0 0\">" + M3.hidden("action", "plugin_browser_install") + M3.hidden("return_to", "/plugin-browser")
                        + M3.field("Download URL", "<input name=\"download_url\" type=\"text\" required placeholder=\"https://…/" + lower + ".jar\" autocomplete=\"off\">", null)
                        + M3.field("File name", "<input name=\"file_name\" type=\"text\" required placeholder=\"" + lower + ".jar\" autocomplete=\"off\">", null)
                        + M3.field("SHA-256", "<input name=\"sha256\" type=\"text\" required minlength=\"64\" maxlength=\"64\" pattern=\"[A-Fa-f0-9]{64}\" placeholder=\"64 hexadecimal characters\" autocomplete=\"off\" spellcheck=\"false\">", null)
                        + "<label style=\"display:flex;align-items:center;gap:10px;font-size:14px;color:var(--onv)\"><input type=\"checkbox\" name=\"allow_other_host\" value=\"1\">Allow other download hosts</label>"
                        + "<div style=\"display:flex;justify-content:flex-end\">" + M3.button("filled", "download", "Install jar", M3.confirm("download", "Install this jar?", "The file is downloaded from the given URL into the plugins folder and replaces a file with the same name. A server restart is needed to load it.", "Install", false)) + "</div></form>"));
        html.append("</div></div></div>");
        html.append(script(lower, words.toLowerCase(Locale.ROOT), facetsJson, loadersJson));
        if (PUMPKIN) {
            html.append(dash.pumpkin.PumpkinStore.script());
        }
        return HtmlTemplate.page(word + " Browser", "/plugin-browser", html.toString());
    }

    public static String installFromUrl(Path root, String folderName, String rawUrl, String rawFileName,
            String rawSha256, String rawSha512) throws Exception {
        return installFromUrl(root, folderName, rawUrl, rawFileName, rawSha256, rawSha512, null);
    }

    /** Plugin descriptors a jar must carry to be installed into the plugins folder of this platform. */
    private static final java.util.Set<String> PLUGIN_DESCRIPTORS = java.util.Set.of("plugin.yml", "paper-plugin.yml");

    private static boolean hasPluginDescriptor(Path jar) throws java.io.IOException {
        try (java.util.zip.ZipFile zip = new java.util.zip.ZipFile(jar.toFile())) {
            for (String descriptor : PLUGIN_DESCRIPTORS) {
                if (zip.getEntry(descriptor) != null) {
                    return true;
                }
            }
        }
        return false;
    }

    /**
     * @param beforeReplace called with the target path after the download passed every check and right before it is
     *                      swapped in, so the caller can keep a copy of the jar being replaced (may be null)
     */
    public static String installFromUrl(Path root, String folderName, String rawUrl, String rawFileName,
            String rawSha256, String rawSha512, java.util.function.Consumer<Path> beforeReplace) throws Exception {
        if (rawUrl == null || rawUrl.isBlank() || rawFileName == null || rawFileName.isBlank()) {
            return "Missing download URL or file name.";
        }
        String fileName = rawFileName.trim().replaceAll("[^a-zA-Z0-9._-]", "_");
        if (!fileName.toLowerCase(Locale.ROOT).endsWith(".jar")) {
            return "Only .jar files can be installed.";
        }
        String sha512 = rawSha512 == null ? "" : rawSha512.trim();
        String sha256 = rawSha256 == null ? "" : rawSha256.trim();
        String algorithm;
        String expected;
        if (sha512.matches("(?i)[a-f0-9]{128}")) {
            algorithm = "SHA-512";
            expected = sha512;
        } else if (sha256.matches("(?i)[a-f0-9]{64}")) {
            algorithm = "SHA-256";
            expected = sha256;
        } else {
            return "A valid SHA-256 digest is required for direct JAR installs.";
        }
        Path targetDir = root.resolve(folderName).toAbsolutePath().normalize();
        Files.createDirectories(targetDir);
        Path target = targetDir.resolve(fileName).normalize();
        if (!target.startsWith(targetDir) || Files.isSymbolicLink(targetDir) || Files.isSymbolicLink(target)) {
            return "Invalid target file.";
        }
        // Stage outside the folder the server scans for plugins: a crash must not leave a half-installed ".jar" there.
        Path stagingDir = targetDir.resolve(".dash-staging");
        Files.createDirectories(stagingDir);
        Path staged = Files.createTempFile(stagingDir, ".dash-browser-install-", ".part");
        try {
            SafeHttpDownloads.downloadPublicHttpsJar(rawUrl, staged);
            String actual = hashFile(staged, algorithm);
            if (!MessageDigest.isEqual(actual.getBytes(StandardCharsets.US_ASCII),
                    expected.toLowerCase(Locale.ROOT).getBytes(StandardCharsets.US_ASCII))) {
                return algorithm + " verification failed; the existing JAR was not changed.";
            }
            if (!hasPluginDescriptor(staged)) {
                return "The download is not a plugin for this server (no plugin.yml); nothing was installed.";
            }
            if (beforeReplace != null) {
                beforeReplace.accept(target);
            }
            try {
                Files.move(staged, target, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
            } catch (java.nio.file.AtomicMoveNotSupportedException ignored) {
                Files.move(staged, target, StandardCopyOption.REPLACE_EXISTING);
            }
        } finally {
            Files.deleteIfExists(staged);
        }
        return "Installed " + fileName + ". Restart the server to load it.";
    }

    public static String searchJson(String query, String sort, String facetsJson, String loadersJson) {
        String trimmed = query == null ? "" : query.trim();
        if (trimmed.isBlank()) {
            return "{\"success\":true,\"hits\":[]}";
        }
        String safeSort = switch (sort == null ? "" : sort.toLowerCase(Locale.ROOT)) {
            case "downloads", "follows", "updated" -> sort.toLowerCase(Locale.ROOT);
            default -> "relevance";
        };
        String gameVersion = dash.Compat.minecraftVersion();
        String versionedFacets = addGameVersionFacet(facetsJson, gameVersion);
        String base = "https://api.modrinth.com/v2/search?limit=18&query=" + encodeUrl(trimmed)
                + "&index=" + encodeUrl(safeSort);
        try {
            JsonArray hits = searchHits(base + "&facets=" + encodeUrl(versionedFacets));
            return browserHitsJson(hits, loadersJson, gameVersion);
        } catch (Exception ex) {
            return "{\"success\":false,\"error\":\"" + json(friendlySearchError(ex)) + "\",\"hits\":[]}";
        }
    }

    private static JsonArray searchHits(String url) throws Exception {
        JsonObject root = fetchJsonObjectStrict(url);
        if (root == null || !root.has("hits") || !root.get("hits").isJsonArray()) {
            return new JsonArray();
        }
        return root.getAsJsonArray("hits");
    }

    private static String browserHitsJson(JsonArray hits, String loadersJson, String gameVersion) {
        StringBuilder out = new StringBuilder("{\"success\":true,\"hits\":[");
        int added = 0;
        // One version lookup per hit: run them four at a time instead of one after the other.
        java.util.Map<String, ResolvedInstall> resolved = new java.util.HashMap<>();
        java.util.concurrent.ExecutorService pool = java.util.concurrent.Executors.newFixedThreadPool(4);
        try {
            java.util.Map<String, java.util.concurrent.Future<ResolvedInstall>> pending = new java.util.LinkedHashMap<>();
            for (JsonElement element : hits) {
                if (!element.isJsonObject()) {
                    continue;
                }
                JsonObject lookupHit = element.getAsJsonObject();
                String lookupSlug = firstNonBlank(jsonString(lookupHit, "slug"), jsonString(lookupHit, "project_id"));
                pending.computeIfAbsent(lookupSlug, key -> pool.submit(() -> resolveInstallFile(key, loadersJson, gameVersion)));
            }
            for (java.util.Map.Entry<String, java.util.concurrent.Future<ResolvedInstall>> entry : pending.entrySet()) {
                try {
                    resolved.put(entry.getKey(), entry.getValue().get(30, java.util.concurrent.TimeUnit.SECONDS));
                } catch (Exception ex) {
                    resolved.put(entry.getKey(), new ResolvedInstall("", "", "Version lookup unavailable."));
                }
            }
        } finally {
            pool.shutdownNow();
        }
        for (JsonElement element : hits) {
            if (!element.isJsonObject()) {
                continue;
            }
            JsonObject hit = element.getAsJsonObject();
            String slug = firstNonBlank(jsonString(hit, "slug"), jsonString(hit, "project_id"));
            ResolvedInstall install = resolved.getOrDefault(slug, new ResolvedInstall("", "", "Version lookup unavailable."));
            if (added++ > 0) {
                out.append(',');
            }
            out.append("{\"title\":\"").append(json(firstNonBlank(jsonString(hit, "title"), slug)))
                    .append("\",\"slug\":\"").append(json(slug))
                    .append("\",\"description\":\"").append(json(jsonString(hit, "description")))
                    .append("\",\"icon_url\":\"").append(json(jsonString(hit, "icon_url")))
                    .append("\",\"downloads\":").append(jsonLong(hit, "downloads"))
                    .append(",\"download_url\":\"").append(json(install.url()))
                    .append("\",\"file_name\":\"").append(json(install.fileName()))
                    .append("\",\"sha512\":\"").append(json(install.sha512()))
                    .append("\",\"version_note\":\"").append(json(install.note()))
                    .append("\"").append(PUMPKIN ? knownJson(slug, install.sha512()) : "").append("}");
        }
        return out.append("]}").toString();
    }

    /** What is known about a project on Pumpkin before it is downloaded. */
    private static String knownJson(String slug, String sha512) {
        dash.pumpkin.PluginIndex.Chip known = dash.pumpkin.PluginIndex.chip(slug, sha512);
        return known == null ? "" : ",\"known\":\"" + json(known.label()) + "\",\"known_tone\":\"" + known.tone() + "\"";
    }

    private static ResolvedInstall resolveInstallFile(String project, String loadersJson, String gameVersion) {
        if (project == null || project.isBlank()) {
            return new ResolvedInstall("", "", "No compatible jar found.");
        }
        try {
            JsonArray versions = fetchJsonArray("https://api.modrinth.com/v2/project/" + encodeUrl(project)
                    + "/version?loaders=" + encodeUrl(loadersJson)
                    + "&game_versions=" + encodeUrl("[\"" + gameVersion + "\"]"));
            if (versions == null) {
                return new ResolvedInstall("", "", "No compatible jar found.");
            }
            for (JsonElement versionElement : versions) {
                if (!versionElement.isJsonObject()) {
                    continue;
                }
                JsonObject version = versionElement.getAsJsonObject();
                JsonObject file = firstJarFile(version.has("files") && version.get("files").isJsonArray()
                        ? version.getAsJsonArray("files")
                        : new JsonArray());
                if (file != null) {
                    String versionName = displayVersion(jsonString(version, "version_number"), jsonString(version, "id"));
                    String sha512 = file.has("hashes") && file.get("hashes").isJsonObject()
                            ? jsonString(file.getAsJsonObject("hashes"), "sha512") : "";
                    return new ResolvedInstall(jsonString(file, "url"), jsonString(file, "filename"),
                            (PUMPKIN ? "Paper build " : "Compatible build ") + versionName, sha512);
                }
            }
        } catch (Exception ignored) {
            return new ResolvedInstall("", "", "Version lookup unavailable.");
        }
        return new ResolvedInstall("", "", "No compatible jar found.");
    }

    private static String addGameVersionFacet(String facetsJson, String gameVersion) {
        try {
            JsonArray facets = JsonParser.parseString(facetsJson).getAsJsonArray();
            JsonArray version = new JsonArray();
            version.add("versions:" + gameVersion);
            facets.add(version);
            return facets.toString();
        } catch (Exception ignored) {
            return "[[\"versions:" + json(gameVersion) + "\"]]";
        }
    }

    private static JsonObject firstJarFile(JsonArray files) {
        JsonObject fallback = null;
        for (JsonElement fileElement : files) {
            if (!fileElement.isJsonObject()) {
                continue;
            }
            JsonObject file = fileElement.getAsJsonObject();
            String name = jsonString(file, "filename").toLowerCase(Locale.ROOT);
            if (!name.endsWith(".jar")) {
                continue;
            }
            if (fallback == null) {
                fallback = file;
            }
            try {
                if (file.has("primary") && file.get("primary").getAsBoolean()) {
                    return file;
                }
            } catch (Exception ignored) {
            }
        }
        return fallback;
    }

    public static void recordStartupScan(Path root, Path dataDir, String folderName, String loader) {
        try {
            Files.createDirectories(dataDir);
            Path scanFile = dataDir.resolve("plugin-browser-scan.json");
            List<JarInfo> jars = listJars(root.resolve(folderName));
            long now = System.currentTimeMillis();
            if (Files.isRegularFile(scanFile) && now - lastScanStartedAt < SCAN_THROTTLE_MS) {
                return;
            }
            writeScanReport(scanFile, loader, jars, false, "Hash scan queued.");
            lastScanStartedAt = now;
            Thread scanner = new Thread(() -> runUpdateScan(root, dataDir, folderName, loader),
                    "dash-plugin-browser-scan");
            scanner.setDaemon(true);
            scanner.start();
        } catch (Exception ignored) {
        }
    }

    private static void runUpdateScan(Path root, Path dataDir, String folderName, String loader) {
        try {
            Path scanFile = dataDir.resolve("plugin-browser-scan.json");
            List<Path> jarPaths = listJarPaths(root.resolve(folderName));
            List<JarInfo> report = new ArrayList<>();
            for (Path jar : jarPaths) {
                report.add(scanJarUpdate(jar, loader));
            }
            writeScanReport(scanFile, loader, report, true, "Hash scan complete.");
        } catch (Exception ignored) {
        }
    }

    private static JarInfo scanJarUpdate(Path jar, String loader) {
        JarInfo fallback = new JarInfo(jar.getFileName().toString(), size(jar));
        try {
            String sha1 = hashFile(jar);
            JsonObject current = fetchJsonObject("https://api.modrinth.com/v2/version_file/"
                    + encodeUrl(sha1) + "?algorithm=sha1");
            if (current == null) {
                return fallback.withScan(sha1, "Local only", "", "", "", false,
                        "Not recognized by Modrinth's hash database.");
            }
            String projectId = jsonString(current, "project_id");
            String projectTitle = resolveProjectTitle(projectId);
            String currentVersionId = jsonString(current, "id");
            String currentVersion = displayVersion(jsonString(current, "version_number"), currentVersionId);
            JsonObject latest = fetchLatestFromHash(sha1, loader);
            if (latest == null) {
                return fallback.withScan(sha1, "Current", projectTitle, currentVersion, "", false,
                        projectTitle.isBlank() ? "Recognized by Modrinth." : projectTitle + " is recognized by Modrinth.");
            }
            String latestVersionId = jsonString(latest, "id");
            String latestVersion = displayVersion(jsonString(latest, "version_number"), latestVersionId);
            boolean updateAvailable = !latestVersionId.isBlank() && !latestVersionId.equals(currentVersionId);
            String summary = updateAvailable
                    ? firstNonBlank(projectTitle, fallback.name()) + ": " + currentVersion + " -> " + latestVersion
                    : firstNonBlank(projectTitle, fallback.name()) + " is current.";
            return fallback.withScan(sha1, updateAvailable ? "Update" : "Current", projectTitle,
                    currentVersion, latestVersion, updateAvailable, summary);
        } catch (Exception ex) {
            return fallback.withScan("", "Saved", "", "", "", false,
                    "Saved locally; online update check failed.");
        }
    }

    private static List<JarInfo> listJars(Path dir) {
        List<JarInfo> jars = new ArrayList<>();
        for (Path path : listJarPaths(dir)) {
            jars.add(new JarInfo(path.getFileName().toString(), size(path)));
        }
        return jars;
    }

    private static List<Path> listJarPaths(Path dir) {
        if (!Files.isDirectory(dir)) {
            return List.of();
        }
        List<Path> paths = new ArrayList<>();
        try (Stream<Path> stream = Files.list(dir)) {
            stream.filter(Files::isRegularFile)
                    .filter(path -> path.getFileName().toString().toLowerCase(Locale.ROOT).endsWith(".jar"))
                    .sorted(Comparator.comparing(path -> path.getFileName().toString().toLowerCase(Locale.ROOT)))
                    .limit(80)
                    .forEach(paths::add);
        } catch (Exception ignored) {
        }
        return paths;
    }

    private static List<JarInfo> mergeScanState(List<JarInfo> jars, Path scanFile) {
        if (!Files.isRegularFile(scanFile)) {
            return jars;
        }
        try (InputStreamReader reader = new InputStreamReader(Files.newInputStream(scanFile), StandardCharsets.UTF_8)) {
            JsonObject root = JsonParser.parseReader(reader).getAsJsonObject();
            if (!root.has("jars") || !root.get("jars").isJsonArray()) {
                return jars;
            }
            List<JarInfo> scanned = new ArrayList<>();
            for (JsonElement element : root.getAsJsonArray("jars")) {
                if (!element.isJsonObject()) {
                    continue;
                }
                JsonObject object = element.getAsJsonObject();
                scanned.add(new JarInfo(
                        jsonString(object, "name"),
                        jsonString(object, "size"),
                        jsonString(object, "sha1"),
                        firstNonBlank(jsonString(object, "status"), "Queued"),
                        jsonString(object, "project"),
                        jsonString(object, "currentVersion"),
                        jsonString(object, "latestVersion"),
                        jsonString(object, "summary"),
                        object.has("updateAvailable") && object.get("updateAvailable").getAsBoolean()));
            }
            List<JarInfo> merged = new ArrayList<>();
            for (JarInfo jar : jars) {
                merged.add(scanned.stream()
                        .filter(item -> item.name().equals(jar.name()))
                        .findFirst()
                        .orElse(jar));
            }
            return merged;
        } catch (Exception ignored) {
            return jars;
        }
    }

    private static void writeScanReport(Path scanFile, String loader, List<JarInfo> jars, boolean complete, String status) throws Exception {
        StringBuilder out = new StringBuilder();
        out.append("{\"timestamp\":").append(Instant.now().toEpochMilli())
                .append(",\"loader\":\"").append(json(loader)).append("\"")
                .append(",\"complete\":").append(complete)
                .append(",\"status\":\"").append(json(status)).append("\",\"jars\":[");
        for (int i = 0; i < jars.size(); i++) {
            if (i > 0) {
                out.append(',');
            }
            JarInfo jar = jars.get(i);
            out.append("{\"name\":\"").append(json(jar.name()))
                    .append("\",\"size\":\"").append(json(jar.size()))
                    .append("\",\"sha1\":\"").append(json(jar.sha1()))
                    .append("\",\"status\":\"").append(json(jar.status()))
                    .append("\",\"project\":\"").append(json(jar.project()))
                    .append("\",\"currentVersion\":\"").append(json(jar.currentVersion()))
                    .append("\",\"latestVersion\":\"").append(json(jar.latestVersion()))
                    .append("\",\"summary\":\"").append(json(jar.scanSummary()))
                    .append("\",\"updateAvailable\":").append(jar.updateAvailable()).append('}');
        }
        out.append("]}");
        Files.writeString(scanFile, out.toString(), StandardCharsets.UTF_8);
    }

    private static JsonObject fetchLatestFromHash(String sha1, String loader) throws Exception {
        JsonObject body = new JsonObject();
        JsonArray loaders = new JsonArray();
        for (String accepted : acceptedLoaders(loader)) {
            loaders.add(accepted);
        }
        body.add("loaders", loaders);
        return postJsonObject("https://api.modrinth.com/v2/version_file/" + encodeUrl(sha1)
                + "/update?algorithm=sha1", body.toString());
    }

    private static String[] acceptedLoaders(String loader) {
        return switch (loader == null ? "" : loader.toLowerCase(Locale.ROOT)) {
            case "bukkit" -> new String[]{"bukkit", "spigot", "paper", "purpur"};
            case "forge" -> new String[]{"forge", "neoforge"};
            case "fabric" -> new String[]{"fabric"};
            default -> new String[]{loader};
        };
    }

    private static String resolveProjectTitle(String projectId) {
        try {
            JsonObject project = fetchJsonObject("https://api.modrinth.com/v2/project/" + encodeUrl(projectId));
            return project == null ? "" : firstNonBlank(jsonString(project, "title"), jsonString(project, "slug"));
        } catch (Exception ignored) {
            return "";
        }
    }

    /** Like {@link #fetchJsonObject}, but any HTTP error is reported instead of looking like "no results". */
    private static JsonObject fetchJsonObjectStrict(String rawUrl) throws Exception {
        HttpURLConnection connection = (HttpURLConnection) new URL(rawUrl).openConnection();
        connection.setConnectTimeout(5000);
        connection.setReadTimeout(9000);
        connection.setRequestProperty("User-Agent", "Dash-PluginBrowser/4.3");
        int status = connection.getResponseCode();
        if (status < 200 || status >= 300) {
            throw new java.io.IOException("Modrinth returned HTTP " + status);
        }
        try (InputStreamReader reader = new InputStreamReader(connection.getInputStream(), StandardCharsets.UTF_8)) {
            JsonElement parsed = JsonParser.parseReader(reader);
            return parsed.isJsonObject() ? parsed.getAsJsonObject() : null;
        }
    }

    /** Fixed, readable texts instead of raw exception messages (a host name is not an error message). */
    private static String friendlySearchError(Exception ex) {
        String message = ex.getMessage() == null ? "" : ex.getMessage();
        if (message.contains("HTTP 429")) {
            return "Modrinth is rate-limiting this server. Try again in a minute.";
        }
        if (message.matches(".*HTTP 5\\d\\d.*")) {
            return "Modrinth is having problems right now. Try again later.";
        }
        if (ex instanceof java.net.UnknownHostException || ex instanceof java.net.ConnectException
                || ex instanceof java.net.SocketTimeoutException) {
            return "Modrinth could not be reached from this server.";
        }
        return "The search failed.";
    }

    private static JsonObject fetchJsonObject(String rawUrl) throws Exception {
        HttpURLConnection connection = (HttpURLConnection) new URL(rawUrl).openConnection();
        connection.setConnectTimeout(5000);
        connection.setReadTimeout(9000);
        connection.setRequestProperty("User-Agent", "Dash-PluginBrowser/4.3");
        int status = connection.getResponseCode();
        if (status == 404) {
            return null;
        }
        if (status < 200 || status >= 300) {
            return null;
        }
        try (InputStreamReader reader = new InputStreamReader(connection.getInputStream(), StandardCharsets.UTF_8)) {
            JsonElement parsed = JsonParser.parseReader(reader);
            return parsed.isJsonObject() ? parsed.getAsJsonObject() : null;
        }
    }

    private static JsonArray fetchJsonArray(String rawUrl) throws Exception {
        HttpURLConnection connection = (HttpURLConnection) new URL(rawUrl).openConnection();
        connection.setConnectTimeout(5000);
        connection.setReadTimeout(9000);
        connection.setRequestProperty("User-Agent", "Dash-PluginBrowser/4.3");
        int status = connection.getResponseCode();
        if (status == 404) {
            return null;
        }
        if (status < 200 || status >= 300) {
            return null;
        }
        try (InputStreamReader reader = new InputStreamReader(connection.getInputStream(), StandardCharsets.UTF_8)) {
            JsonElement parsed = JsonParser.parseReader(reader);
            return parsed.isJsonArray() ? parsed.getAsJsonArray() : null;
        }
    }

    private static JsonObject postJsonObject(String rawUrl, String body) throws Exception {
        HttpURLConnection connection = (HttpURLConnection) new URL(rawUrl).openConnection();
        connection.setConnectTimeout(5000);
        connection.setReadTimeout(9000);
        connection.setRequestMethod("POST");
        connection.setDoOutput(true);
        connection.setRequestProperty("User-Agent", "Dash-PluginBrowser/4.3");
        connection.setRequestProperty("Content-Type", "application/json; charset=utf-8");
        try (OutputStream output = connection.getOutputStream()) {
            output.write(body.getBytes(StandardCharsets.UTF_8));
        }
        int status = connection.getResponseCode();
        if (status == 404 || status == 204) {
            return null;
        }
        if (status < 200 || status >= 300) {
            return null;
        }
        try (InputStreamReader reader = new InputStreamReader(connection.getInputStream(), StandardCharsets.UTF_8)) {
            JsonElement parsed = JsonParser.parseReader(reader);
            return parsed.isJsonObject() ? parsed.getAsJsonObject() : null;
        }
    }

    private static String hashFile(Path file) throws Exception {
        return hashFile(file, "SHA-1");
    }

    private static String hashFile(Path file, String algorithm) throws Exception {
        try {
            MessageDigest digest = MessageDigest.getInstance(algorithm);
            try (InputStream input = Files.newInputStream(file)) {
                byte[] buffer = new byte[8192];
                int read;
                while ((read = input.read(buffer)) >= 0) {
                    if (read > 0) {
                        digest.update(buffer, 0, read);
                    }
                }
            }
            byte[] bytes = digest.digest();
            StringBuilder hex = new StringBuilder(bytes.length * 2);
            for (byte value : bytes) {
                hex.append(String.format(Locale.ROOT, "%02x", value & 0xff));
            }
            return hex.toString();
        } catch (NoSuchAlgorithmException ex) {
            throw new IllegalStateException(algorithm + " unavailable", ex);
        }
    }

    private static String encodeUrl(String value) {
        return URLEncoder.encode(value == null ? "" : value, StandardCharsets.UTF_8);
    }

    private static String jsonString(JsonObject object, String key) {
        if (object == null || !object.has(key) || object.get(key).isJsonNull()) {
            return "";
        }
        try {
            return object.get(key).getAsString();
        } catch (Exception ignored) {
            return "";
        }
    }

    private static long jsonLong(JsonObject object, String key) {
        if (object == null || !object.has(key) || object.get(key).isJsonNull()) {
            return 0L;
        }
        try {
            return object.get(key).getAsLong();
        } catch (Exception ignored) {
            return 0L;
        }
    }

    private static String displayVersion(String version, String fallbackId) {
        if (version != null && !version.isBlank()) {
            return version;
        }
        if (fallbackId == null || fallbackId.isBlank()) {
            return "Unknown";
        }
        return fallbackId.length() > 8 ? fallbackId.substring(0, 8) : fallbackId;
    }

    private static String firstNonBlank(String... values) {
        if (values == null) {
            return "";
        }
        for (String value : values) {
            if (value != null && !value.isBlank()) {
                return value;
            }
        }
        return "";
    }

    private static String script(String itemLabel, String folderLabel, String facetsJson, String loadersJson) {
        return "<script>(function(){"
                + "var q=document.getElementById('browser-query'),sort=document.getElementById('browser-sort'),btn=document.getElementById('browser-search'),results=document.getElementById('browser-results'),empty=document.getElementById('browser-empty'),seq=0;\n"
                + "function esc(v){return String(v==null?'':v).replace(/[&<>\"']/g,function(c){return {'&':'&amp;','<':'&lt;','>':'&gt;','\"':'&quot;',\"'\":'&#39;'}[c];});}\n"
                + "function fmt(n){n=+n||0;return n>=1e6?(n/1e6).toFixed(1)+'M':n>=1e3?(n/1e3).toFixed(1)+'k':String(n);}\n"
                + "function msg(icon,title,body){empty.style.display='block';empty.innerHTML='<div style=\"padding:40px 24px;display:flex;flex-direction:column;align-items:center;gap:10px;background:var(--bg);border-radius:24px;color:var(--onv);text-align:center\"><span class=\"material-symbols-rounded\" style=\"font-size:36px\">'+icon+'</span><div style=\"font-size:16px;font-weight:600;color:var(--on)\">'+esc(title)+'</div>'+(body?'<div>'+esc(body)+'</div>':'')+'</div>';}\n"
                + "function loading(){empty.style.display='none';var s='<span class=\"m3-sr\" role=\"status\">Searching Modrinth…</span>';for(var i=0;i<6;i++)s+='<div class=\"m3-skel\" aria-hidden=\"true\" style=\"min-height:190px;border-radius:28px\"></div>';results.innerHTML=s;}\n"
                + "var have=[].slice.call(document.querySelectorAll('[data-installed-jar]')).map(function(x){return (x.getAttribute('data-installed-jar')||'').toLowerCase();});\n"
                + "function installForm(url,name,sha512,slug){var again=have.indexOf(String(name).toLowerCase())>=0;return '<form action=\"/action\" method=\"post\" data-toast=\"Installed '+esc(name)+' — restart to load\" style=\"margin:0\"><input type=\"hidden\" name=\"action\" value=\"plugin_browser_install\"><input type=\"hidden\" name=\"return_to\" value=\"/plugin-browser\"><input type=\"hidden\" name=\"download_url\" value=\"'+esc(url)+'\"><input type=\"hidden\" name=\"file_name\" value=\"'+esc(name)+'\"><input type=\"hidden\" name=\"sha512\" value=\"'+esc(sha512)+'\">'\n"
                + " +'<button "
                + (PUMPKIN ? "type=\"button\" data-pk-check=\"'+esc(slug)+'\" " : "type=\"submit\" data-confirm=\"'+(again?'Reinstall ':'Install ')+esc(name)+'?\" data-confirm-body=\"The verified file is downloaded into the plugins folder'+(again?' and replaces the installed copy':'')+'. A server restart is needed to load it.\" data-confirm-cta=\"'+(again?'Reinstall':'Install')+'\" data-confirm-icon=\"download\" ")
                + "style=\"height:48px;padding:0 20px;border:0;border-radius:24px;background:var(--sc2);color:var(--osc2);font-size:14px;font-weight:600;display:inline-flex;align-items:center;gap:8px;cursor:pointer\" style-hover=\"border-radius:14px\"><span class=\"material-symbols-rounded\" aria-hidden=\"true\" style=\"font-size:20px\">'+(again?'refresh':'download')+'</span>'+(again?'Reinstall':'" + (PUMPKIN ? "Check and install" : "Install") + "')+'</button></form>';}\n"
                + "function search(){var query=(q.value||'').trim();if(!query){q.focus();return;}var my=++seq;loading();m3.busy(btn,true);\n"
                + " fetch(m3.url('/api/plugin-browser/search?query='+encodeURIComponent(query)+'&sort='+encodeURIComponent(sort.value)),{headers:{'Accept':'application/json'},credentials:'same-origin'}).then(function(r){return r.json();}).then(function(data){if(my!==seq)return;results.innerHTML='';var hits=data.hits||[];\n"
                + "  if(!data.success){msg('cloud_off','Search failed',data.error||'Modrinth could not be reached.');return;}if(!hits.length){msg('search_off','No results','Nothing compatible matched \\u201c'+query+'\\u201d.');return;}empty.style.display='none';\n"
                + "  hits.forEach(function(h,i){var card=document.createElement('article');card.style.cssText='background:var(--scl);border-radius:28px;padding:18px;display:flex;flex-direction:column;gap:12px;animation:m3pop .45s var(--exp) both;animation-delay:'+Math.min(i,10)*35+'ms';\n"
                + "   var ok=h.download_url&&h.sha512,icon=h.icon_url?'<img src=\"'+esc(h.icon_url)+'\" alt=\"\" loading=\"lazy\" style=\"width:48px;height:48px;border-radius:16px;object-fit:cover;background:var(--sch);flex:none\">':'<span style=\"width:48px;height:48px;border-radius:16px;background:var(--sc2);color:var(--osc2);display:grid;place-items:center;flex:none\"><span class=\"material-symbols-rounded\">extension</span></span>';\n"
                + "   card.innerHTML='<div style=\"display:flex;align-items:flex-start;gap:14px\">'+icon+'<div style=\"flex:1;min-width:0\"><div style=\"font-size:17px;font-weight:650;overflow-wrap:anywhere\">'+(h.slug?'<a href=\"https://modrinth.com/project/'+encodeURIComponent(h.slug)+'\" target=\"_blank\" rel=\"noopener noreferrer\" style=\"color:inherit;text-decoration:none\">'+esc(h.title)+'</a>':esc(h.title))+'</div><div style=\"display:flex;align-items:center;gap:4px;font-size:13px;color:var(--onv)\"><span class=\"material-symbols-rounded\" style=\"font-size:16px\">download</span>'+fmt(h.downloads)+' downloads</div></div></div>'\n"
                + "    +'<p style=\"margin:0;font-size:14px;line-height:20px;color:var(--onv);display:-webkit-box;-webkit-line-clamp:3;-webkit-box-orient:vertical;overflow:hidden\">'+esc(h.description)+'</p>'\n"
                + "    +'<div style=\"display:flex;align-items:center;gap:8px;margin-top:auto;flex-wrap:wrap\">" + (PUMPKIN ? "'+(ok?(function(c){return '<span style=\"height:24px;padding:0 10px;border-radius:12px;background:var('+c[0]+');color:var('+c[1]+');font-size:12px;font-weight:700;display:inline-flex;align-items:center\">'+esc(c[2])+'</span>';})(h.known?(h.known_tone==='ok'?['--okc','--onokc']:h.known_tone==='err'?['--ec','--oec']:['--warnc','--onwarnc']).concat(h.known):['--warnc','--onwarnc','Not tested']):'')+'" : "")
                + "<span style=\"height:24px;padding:0 10px;border-radius:12px;background:'+(ok?'" + (PUMPKIN ? "var(--schh)" : "var(--okc)") + "':'var(--schh)')+';color:'+(ok?'" + (PUMPKIN ? "var(--onv)" : "var(--onokc)") + "':'var(--onv)')+';font-size:12px;font-weight:700;display:inline-flex;align-items:center;max-width:100%;overflow:hidden;text-overflow:ellipsis;white-space:nowrap\">'+esc(h.version_note||('No compatible " + itemLabel + " jar'))+'</span><span style=\"flex:1\"></span>'+(ok?installForm(h.download_url,h.file_name,h.sha512,h.slug):'')+'</div>';\n"
                + "   results.appendChild(card);});}).catch(function(){if(my===seq){results.innerHTML='';msg('cloud_off','Search failed','Verify the URL and digest, then use direct jar install.');}}).then(function(){if(my===seq)m3.busy(btn,false);});}\n"
                + "btn.addEventListener('click',search);q.addEventListener('keydown',function(e){if(e.key==='Enter'){e.preventDefault();search();}});sort.addEventListener('change',function(){if((q.value||'').trim())search();});\n"
                + "})();</script>";
    }

    private static String size(Path path) {
        try {
            long bytes = Files.size(path);
            if (bytes < 1024L * 1024L) {
                return Math.max(1L, bytes / 1024L) + " KB";
            }
            return String.format(Locale.ROOT, "%.1f MB", bytes / 1024.0d / 1024.0d);
        } catch (Exception ignored) {
            return "Unknown size";
        }
    }

    private static String escape(String text) {
        if (text == null) {
            return "";
        }
        return text.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;")
                .replace("\"", "&quot;").replace("'", "&#39;");
    }

    private static String escapeAttr(String text) {
        return escape(text);
    }

    private static String json(String text) {
        if (text == null) {
            return "";
        }
        return text.replace("\\", "\\\\").replace("\"", "\\\"").replace("\r", "\\r")
                .replace("\n", "\\n").replace("\t", "\\t");
    }

    private record ResolvedInstall(String url, String fileName, String note, String sha512) {
        private ResolvedInstall(String url, String fileName, String note) {
            this(url, fileName, note, "");
        }
    }

    private record JarInfo(String name, String size, String sha1, String status, String project,
            String currentVersion, String latestVersion, String scanSummary, boolean updateAvailable) {

        JarInfo(String name, String size) {
            this(name, size, "", "Queued", "", "", "", "", false);
        }

        JarInfo withScan(String sha1, String status, String project, String currentVersion,
                String latestVersion, boolean updateAvailable, String scanSummary) {
            return new JarInfo(name, size, sha1, status, project, currentVersion, latestVersion,
                    scanSummary, updateAvailable);
        }
    }
}
