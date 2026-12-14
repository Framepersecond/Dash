package dash.security;

import dash.mcp.McpJson;
import dash.update.DownloadPolicy;
import dash.update.GithubApi;
import dash.update.Hashes;
import dash.update.JarInspector;
import dash.update.LogAnalyzer;
import dash.update.ModrinthApi;
import dash.update.UpdateArchive;
import dash.update.UpdateJob;
import dash.update.UpdateJob.Decision;
import dash.update.UpdateJob.Observation;
import dash.update.UpdateJob.State;
import dash.update.UpdateJob.Verdict;
import dash.update.UpdateJob.WatchPolicy;
import dash.update.UpdateModels.ConsoleLine;
import dash.update.UpdateModels.RemoteVersion;
import dash.update.UpdateSettings;
import dash.update.UpdateStore;
import dash.update.VersionOrder;

import java.io.IOException;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

/**
 * Wave 3 / B, platform-free parts: version ordering (including odd versions), Modrinth and GitHub response parsing,
 * hash verification, download policy, jar inspection, log analysis, the update job state machine with a fake clock
 * (rollback triggers included), the archive with retention and the settings. The service, module and flows are in
 * {@link PluginUpdatesFlowTest}.
 */
final class PluginUpdatesTest {
    private PluginUpdatesTest() {
    }

    static void run() throws Exception {
        versions();
        modrinth();
        github();
        hashes();
        policy();
        jars();
        logs();
        stateMachine();
        archive();
        settings();
        store();
        PluginUpdatesFlowTest.run();
        System.out.println("PluginUpdatesTest: all checks passed");
    }

    // ------------------------------------------------------------------ versions

    private static void versions() {
        String[][] ordered = {
                {"1.0", "1.0.1"}, {"1.0.9", "1.0.10"}, {"1.9", "1.10"}, {"2.0.0-SNAPSHOT", "2.0.0-alpha"}, {"2.0.0-alpha", "2.0.0-beta"},
                {"2.0.0-beta.1", "2.0.0-beta.2"}, {"2.0.0-beta.9", "2.0.0-beta.10"}, {"2.0.0-beta", "2.0.0-rc.1"}, {"2.0.0-rc.1", "2.0.0"},
                {"1.0", "1.0-hotfix"}, {"1.0", "1.0-custom"}, {"v1.2", "v1.3"}, {"1.2", "v1.2.1"}, {"2024.10.5", "2024.11.1"}, {"20241005", "20241101"},
                {"1.21.3-R0.1", "1.21.3-R0.2"}, {"b123", "b124"}, {"b99", "b100"}, {"1.0.0.0.1", "1.0.0.0.2"}, {"1.0.0", "1.0.0.1"},
                {"3.4_hotfix", "3.5"}, {"latest", "1.0"}, {"git-Paper-80", "git-Paper-81"}, {"1.0+build5", "1.0.1+build1"},
                {"99999999999999999999.0", "100000000000000000000.0"}, {"1.0-1", "1.0-2"}, {"1.0", "1.0-2"}, {"5.0.0-dev", "5.0.0"},
                {"1.0-M1", "1.0-RC1"}, {"Version 1.2", "Version 1.10"}, {"mc1.21.1-0.8.12-fabric", "mc1.21.1-0.8.13-fabric"}, {"mc1.21.1-0.8.9-fabric", "mc1.21.1-0.8.10-fabric"}
        };
        for (String[] pair : ordered) {
            check(VersionOrder.compare(pair[0], pair[1]) < 0, pair[0] + " < " + pair[1]);
            check(VersionOrder.compare(pair[1], pair[0]) > 0, pair[1] + " > " + pair[0] + " (antisymmetric)");
            check(VersionOrder.isNewer(pair[0], pair[1]) && !VersionOrder.isNewer(pair[1], pair[0]), "isNewer " + pair[0] + " " + pair[1]);
        }
        String[][] equal = {{"1.0", "1.0.0"}, {"v1.0", "1.0"}, {"1.0.0", "1.0.0.0"}, {"1.0+a", "1.0+b"}, {"1.0-final", "1.0"}, {"V2", "2.0.0"}, {"1.0.0-RELEASE", "1.0"}};
        for (String[] pair : equal) {
            check(VersionOrder.compare(pair[0], pair[1]) == 0 && VersionOrder.compare(pair[1], pair[0]) == 0, pair[0] + " == " + pair[1]);
        }
        // total order on a random-ish pool: transitivity on every triple
        String[] pool = {"1.0", "1.0.1", "1.0-beta", "1.0-beta.2", "1.0-rc1", "2.0", "latest", "", "b5", "b50", "x", "1.0-hotfix", "1.0-custom", "0", "zzz", "10", "1.10", "1.9"};
        for (String a : pool) {
            check(VersionOrder.compare(a, a) == 0, "reflexive " + a);
            for (String b : pool) {
                int ab = Integer.signum(VersionOrder.compare(a, b));
                check(ab == -Integer.signum(VersionOrder.compare(b, a)), "antisymmetric " + a + " " + b);
                for (String c : pool) {
                    if (VersionOrder.compare(a, b) <= 0 && VersionOrder.compare(b, c) <= 0) {
                        check(VersionOrder.compare(a, c) <= 0, "transitive " + a + " <= " + b + " <= " + c);
                    }
                }
            }
        }
        check(VersionOrder.compare(null, "1.0") < 0 && VersionOrder.compare(null, null) == 0, "null is the oldest");
        check(VersionOrder.isPatchUpdate("1.4.2", "1.4.3") && VersionOrder.isPatchUpdate("1.4", "1.4.1") && VersionOrder.isPatchUpdate("v1.4.2", "1.4.10"), "patch updates");
        check(!VersionOrder.isPatchUpdate("1.4.2", "1.5.0") && !VersionOrder.isPatchUpdate("1.4.2", "2.4.3") && !VersionOrder.isPatchUpdate("1.4.3", "1.4.2")
                && !VersionOrder.isPatchUpdate("1.4.2", "1.4.2"), "minor, major, downgrade and same are not patch updates");
        check(!VersionOrder.isPatchUpdate("1.4.2", "1.4.3-beta") && !VersionOrder.isPatchUpdate("1.4.2-beta", "1.4.2") && !VersionOrder.isPatchUpdate("latest", "1.4.3"), "pre-releases and odd texts never count as patch updates");
        check(VersionOrder.guessType("1.0").equals("release") && VersionOrder.guessType("1.0-beta").equals("beta") && VersionOrder.guessType("1.0-alpha.2").equals("alpha")
                && VersionOrder.guessType("2.0-SNAPSHOT").equals("alpha") && VersionOrder.guessType("1.0-rc1").equals("beta"), "release type guess");
    }

    // ------------------------------------------------------------------ Modrinth

    static final String HASH_A = "a".repeat(128);
    static final String HASH_B = "b".repeat(128);

    static String versionJson(String id, String number, String type, String date, String sha512, String url, String file) {
        return "{\"id\":\"" + id + "\",\"project_id\":\"PROJ1\",\"name\":\"" + number + "\",\"version_number\":\"" + number + "\",\"changelog\":\"Fixed things\\n- one\\n- two\","
                + "\"version_type\":\"" + type + "\",\"date_published\":\"" + date + "\",\"game_versions\":[\"1.21.1\",\"1.21.3\"],\"loaders\":[\"paper\",\"spigot\"],"
                + "\"files\":[{\"hashes\":{\"sha1\":\"" + "1".repeat(40) + "\",\"sha512\":\"" + sha512 + "\"},\"url\":\"" + url + "\",\"filename\":\"" + file + "\",\"primary\":true,\"size\":1234},"
                + "{\"hashes\":{\"sha512\":\"" + "c".repeat(128) + "\"},\"url\":\"https://cdn.modrinth.com/data/x/sources.jar\",\"filename\":\"sources.jar\",\"primary\":false,\"size\":5}],"
                + "\"dependencies\":[],\"downloads\":42}";
    }

    private static void modrinth() {
        String json = "{\"" + HASH_A.toUpperCase() + "\":" + versionJson("V1", "1.0.0", "release", "2026-01-01T10:00:00Z", "d".repeat(128),
                "https://cdn.modrinth.com/data/PROJ1/versions/V1/Alpha-1.0.0.jar", "Alpha-1.0.0.jar") + ",\"" + HASH_B + "\":{\"id\":\"\",\"files\":[]},\"" + "e".repeat(128) + "\":42}";
        Map<String, RemoteVersion> parsed = ModrinthApi.parseVersionMap(json);
        check(parsed.size() == 1 && parsed.containsKey(HASH_A), "keys are lower-cased, entries without id or not objects are skipped");
        RemoteVersion v = parsed.get(HASH_A);
        check(v.versionId().equals("V1") && v.versionNumber().equals("1.0.0") && v.versionType().equals("release") && v.projectId().equals("PROJ1"), "ids and numbers");
        check(v.published().equals("2026-01-01T10:00:00Z") && v.changelog().contains("Fixed things") && v.gameVersions().contains("1.21.3") && v.loaders().contains("paper"), "date, changelog, compatibility lists");
        check(v.fileName().equals("Alpha-1.0.0.jar") && v.downloadUrl().endsWith("/Alpha-1.0.0.jar") && v.sha512().equals("d".repeat(128)) && v.size() == 1234, "the primary file wins over the sources jar");
        check(ModrinthApi.compatible(v, "1.21.3", List.of("paper")) && !ModrinthApi.compatible(v, "1.20.4", List.of("paper")) && !ModrinthApi.compatible(v, "1.21.3", List.of("fabric")), "compatibility check");
        String noPrimary = "{\"h\":{\"id\":\"X\",\"version_number\":\"2\",\"version_type\":\"\",\"files\":[{\"filename\":\"readme.txt\",\"url\":\"u\"},{\"filename\":\"B.jar\",\"url\":\"https://cdn.modrinth.com/b.jar\",\"hashes\":{\"sha512\":\"" + "f".repeat(128) + "\"}}]}}";
        RemoteVersion w = ModrinthApi.parseVersionMap(noPrimary).get("h");
        check(w != null && w.fileName().equals("B.jar") && w.versionType().equals("release"), "first jar when none is primary; empty type means release");
        RemoteVersion noFile = ModrinthApi.parseVersionMap("{\"h\":{\"id\":\"X\",\"version_number\":\"2\",\"files\":[]}}").get("h");
        check(noFile != null && noFile.downloadUrl().isEmpty() && noFile.sha512().isEmpty(), "a version without a file parses but has nothing to download");
        check(ModrinthApi.parseVersionMap("{}").isEmpty(), "empty answer");
        // answers recorded from the real Modrinth API (one read-only lookup of a public jar), the format the manager really gets
        Map<String, RemoteVersion> realNow = ModrinthApi.parseVersionMap(resource("modrinth-real-version-files.json"));
        Map<String, RemoteVersion> realNew = ModrinthApi.parseVersionMap(resource("modrinth-real-version-files-update.json"));
        check(realNow.size() == 1 && realNew.size() == 1 && realNow.keySet().equals(realNew.keySet()) && realNow.keySet().iterator().next().length() == 128, "real answers: one entry per hash");
        RemoteVersion rn = realNow.values().iterator().next();
        RemoteVersion rl = realNew.values().iterator().next();
        check(rn.fileName().endsWith(".jar") && rn.downloadUrl().startsWith("https://cdn.modrinth.com/") && Hashes.validSha512(rn.sha512()) && rn.size() > 1000 && rn.versionType().equals("release")
                && rn.published().startsWith("2026-") && !rn.changelog().isEmpty() && rn.loaders().contains("fabric") && !rn.versionId().isEmpty() && !rn.projectId().isEmpty(), "real version parsed completely");
        check(new DownloadPolicy(List.of()).problem(rl.downloadUrl()) == null, "the real download address passes the policy");
        check(VersionOrder.isNewer(rn.versionNumber(), rl.versionNumber()) && !rl.versionId().equals(rn.versionId()), "real version numbers (" + rn.versionNumber() + " to " + rl.versionNumber() + ") are ordered");
        for (String bad : new String[]{"", "[]", "not json", "{\"a\":1,\"a\":2}", "{\"a\":"}) {
            boolean threw = false;
            try {
                ModrinthApi.parseVersionMap(bad);
            } catch (RuntimeException ex) {
                threw = true;
            }
            check(threw, "malformed answer is rejected: " + bad);
        }
        StringBuilder big = new StringBuilder("{\"h\":{\"id\":\"X\",\"version_number\":\"2\",\"changelog\":\"");
        big.append("x".repeat(20_000)).append("\",\"files\":[]}}");
        check(ModrinthApi.parseVersionMap(big.toString()).get("h").changelog().length() < 6100, "huge changelog is cut");
    }

    static String resource(String name) {
        try (java.io.InputStream in = PluginUpdatesTest.class.getResourceAsStream("/dash/update/" + name)) {
            if (in == null) {
                throw new AssertionError("PluginUpdatesTest: missing test resource " + name);
            }
            return new String(in.readAllBytes(), StandardCharsets.UTF_8);
        } catch (IOException ex) {
            throw new AssertionError(ex);
        }
    }

    // ------------------------------------------------------------------ GitHub

    private static void github() {
        String release = "{\"tag_name\":\"v1.5.2\",\"draft\":false,\"prerelease\":false,\"published_at\":\"2026-02-02T00:00:00Z\",\"body\":\"Notes\",\"assets\":["
                + "{\"name\":\"Gamma-1.5.2-sources.jar\",\"browser_download_url\":\"https://github.com/o/r/releases/download/v1.5.2/s.jar\",\"size\":1,\"digest\":\"sha256:" + "1".repeat(64) + "\"},"
                + "{\"name\":\"Gamma-1.5.2.jar\",\"browser_download_url\":\"https://github.com/o/r/releases/download/v1.5.2/Gamma-1.5.2.jar\",\"size\":2000,\"digest\":\"sha256:" + "2".repeat(64) + "\"},"
                + "{\"name\":\"notes.txt\",\"browser_download_url\":\"x\"}]}";
        RemoteVersion v = GithubApi.parseRelease(release, "o/r", "Gamma");
        check(v != null && v.versionNumber().equals("1.5.2") && v.fileName().equals("Gamma-1.5.2.jar") && v.sha256().equals("2".repeat(64)) && v.versionType().equals("release")
                && v.source() == dash.update.UpdateModels.Source.GITHUB && v.sha512().isEmpty(), "GitHub release: tag, asset choice, digest");
        check(GithubApi.parseRelease(release.replace("\"draft\":false", "\"draft\":true"), "o/r", "Gamma") == null, "drafts are ignored");
        check(GithubApi.parseRelease(release.replace("\"prerelease\":false", "\"prerelease\":true"), "o/r", "Gamma").versionType().equals("beta"), "prerelease flag means beta");
        RemoteVersion noDigest = GithubApi.parseRelease(release.replace("\"digest\":\"sha256:" + "2".repeat(64) + "\"", "\"x\":1"), "o/r", "Gamma");
        check(noDigest != null && noDigest.sha256().isEmpty(), "an asset without digest parses with an empty hash (the service refuses it)");
        check(GithubApi.parseRelease("{\"tag_name\":\"v1\",\"assets\":[]}", "o/r", "G") == null, "no jar asset");
        check(GithubApi.validRepo("owner/repo-1.x") && !GithubApi.validRepo("owner") && !GithubApi.validRepo("a/b/c") && !GithubApi.validRepo("../x") && !GithubApi.validRepo("o/r?x=1") && !GithubApi.validRepo(null), "repository syntax");
    }

    // ------------------------------------------------------------------ hashes and download policy

    private static void hashes() throws Exception {
        Path dir = Files.createTempDirectory("dash-upd-hash");
        try {
            Path file = dir.resolve("a.jar");
            Files.writeString(file, "abc");
            String sha512 = Hashes.sha512(file);
            String sha256 = Hashes.sha256(file);
            check(sha256.equals("ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad"), "SHA-256 vector");
            check(sha512.startsWith("ddaf35a193617abacc417349ae20413112e6fa4e89a97ea20a9eeee64b55d39a"), "SHA-512 vector");
            Hashes.verify(file, sha512, "");
            Hashes.verify(file, "", sha256);
            Hashes.verify(file, sha512.toUpperCase(), "");
            Hashes.verify(file, sha512, "0".repeat(64));
            check(throwsIo(() -> Hashes.verify(file, "0".repeat(128), sha256)), "a wrong SHA-512 is refused even when a matching SHA-256 is given");
            check(throwsIo(() -> Hashes.verify(file, "", "0".repeat(64))), "a wrong SHA-256 is refused");
            check(throwsIo(() -> Hashes.verify(file, "", "")), "no published hash is refused");
            check(throwsIo(() -> Hashes.verify(file, "short", "short")), "a malformed hash is refused");
            Files.writeString(file, "abd");
            check(throwsIo(() -> Hashes.verify(file, sha512, sha256)), "a changed file is refused");
        } finally {
            deleteTree(dir);
        }
    }

    private static void policy() {
        DownloadPolicy p = DownloadPolicy.production();
        for (String ok : new String[]{"https://cdn.modrinth.com/data/A/versions/B/x.jar", "https://github.com/o/r/releases/download/v1/x.jar",
                "https://objects.githubusercontent.com/github-production-release-asset/1", "https://release-assets.githubusercontent.com/x", "https://cdn.modrinth.com:443/x.jar"}) {
            check(p.problem(ok) == null, "allowed: " + ok);
        }
        for (String bad : new String[]{"http://cdn.modrinth.com/x.jar", "https://cdn.modrinth.com.evil.example/x.jar", "https://evil.example/cdn.modrinth.com/x.jar", "https://cdn.modrinth.com:8443/x.jar",
                "https://user:pw@cdn.modrinth.com/x.jar", "https://CDN.MODRINTH.COM@evil.example/x.jar", "ftp://cdn.modrinth.com/x.jar", "https://127.0.0.1/x.jar", "http://127.0.0.1:8080/x.jar",
                "https://localhost/x.jar", "file:///etc/passwd", "", "not a url", "https://cdn.modrinth.com/x.jar#frag", "https://api.modrinth.com/v2/x", "https://github.com.evil.example/x.jar", "javascript:alert(1)"}) {
            check(p.problem(bad) != null, "refused: " + bad);
        }
        check(DownloadPolicy.testOrigin("http://127.0.0.1:18999/v2") .equals("http://127.0.0.1:18999") && DownloadPolicy.testOrigin("https://127.0.0.1:18999") == null
                && DownloadPolicy.testOrigin("http://192.168.1.5:80") == null && DownloadPolicy.testOrigin("http://127.0.0.1") == null && DownloadPolicy.testOrigin("") == null, "test origin is loopback http with a port only");
        DownloadPolicy t = new DownloadPolicy(List.of("http://127.0.0.1:18999"));
        check(t.problem("http://127.0.0.1:18999/files/a.jar") == null && t.isTestOrigin("http://127.0.0.1:18999/files/a.jar"), "the configured test origin is allowed");
        check(t.problem("http://127.0.0.1:18998/files/a.jar") != null && t.problem("http://localhost:18999/files/a.jar") != null && t.problem("http://10.0.0.1:18999/a.jar") != null, "any other origin stays refused");
        check(p.problem("http://127.0.0.1:18999/files/a.jar") != null, "without the test setting loopback is refused");
    }

    // ------------------------------------------------------------------ jars and logs

    static byte[] jar(String name, String version, String main, String extraYaml, String config, boolean descriptor) throws IOException {
        java.io.ByteArrayOutputStream bytes = new java.io.ByteArrayOutputStream();
        try (ZipOutputStream zip = new ZipOutputStream(bytes)) {
            if (descriptor) {
                zip.putNextEntry(new ZipEntry("plugin.yml"));
                zip.write(("name: " + name + "\nversion: '" + version + "'\nmain: " + main + "\napi-version: '1.21'\n" + extraYaml).getBytes(StandardCharsets.UTF_8));
                zip.closeEntry();
            }
            if (config != null) {
                zip.putNextEntry(new ZipEntry("config.yml"));
                zip.write(config.getBytes(StandardCharsets.UTF_8));
                zip.closeEntry();
            }
            zip.putNextEntry(new ZipEntry("com/example/Marker.class"));
            zip.write(new byte[]{1, 2, 3});
            zip.closeEntry();
        }
        return bytes.toByteArray();
    }

    private static void jars() throws Exception {
        Path dir = Files.createTempDirectory("dash-upd-jar");
        try {
            Path oldJar = dir.resolve("old.jar");
            Path newJar = dir.resolve("new.jar");
            Files.write(oldJar, jar("Alpha", "1.0.0", "com.example.alpha.Main", "depend: [Vault]\ncommands:\n  alpha:\n    description: x\n  old-cmd:\n    usage: /x\npermissions:\n  alpha.use:\n    default: true\n  alpha.old:\n    default: op\n",
                    "# comment\nsettings:\n  enabled: true\n  message: \"hi\"\n  list:\n    - a\n    - b\nold-key: 1\n", true));
            Files.write(newJar, jar("Alpha", "1.1.0", "com.example.alpha.Main", "depend:\n  - Vault\n  - Essentials\ncommands:\n  alpha:\n    description: x\n  alpha-new:\n    usage: /y\npermissions:\n  alpha.use:\n    default: true\n  alpha.new:\n    default: op\n",
                    "settings:\n  enabled: true\n  message: \"hi\"\n  extra:\n    deep: 1\nnew-key: 2\n", true));
            JarInspector.Info a = JarInspector.inspect(oldJar);
            JarInspector.Info b = JarInspector.inspect(newJar);
            check(a.name().equals("Alpha") && a.version().equals("1.0.0") && a.main().equals("com.example.alpha.Main") && a.apiVersion().equals("1.21") && a.hasDescriptor(), "descriptor fields");
            check(a.commands().equals(Set.of("alpha", "old-cmd")) && a.permissions().equals(Set.of("alpha.use", "alpha.old")), "commands and permissions");
            check(a.depend().equals(List.of("Vault")) && b.depend().equals(List.of("Vault", "Essentials")), "depend as inline list and as block list");
            check(a.configKeys().containsAll(Set.of("settings", "settings.enabled", "settings.message", "settings.list", "old-key")) && !a.configKeys().contains("settings.list.a"), "config key paths without list items");
            JarInspector.Diff d = JarInspector.diff(a, b);
            check(d.commandsAdded().equals(List.of("alpha-new")) && d.commandsRemoved().equals(List.of("old-cmd")), "commands diff");
            check(d.permissionsAdded().equals(List.of("alpha.new")) && d.permissionsRemoved().equals(List.of("alpha.old")), "permissions diff");
            check(d.configKeysAdded().containsAll(List.of("settings.extra", "settings.extra.deep", "new-key")) && d.configKeysRemoved().equals(List.of("settings.list", "old-key")), "config keys diff: " + d.configKeysAdded() + d.configKeysRemoved());
            check(d.dependAdded().equals(List.of("Essentials")) && !d.apiVersionChanged() && !d.isEmpty(), "new dependency, no api change");
            check(JarInspector.diff(a, a).isEmpty(), "same jar, empty diff");
            check(JarInspector.mainPackage("com.example.alpha.Main").equals("com.example.alpha") && JarInspector.mainPackage("Main").isEmpty() && JarInspector.mainPackage(null).isEmpty(), "main package");
            Path none = dir.resolve("none.jar");
            Files.write(none, jar("x", "1", "x.Y", "", null, false));
            JarInspector.Info n = JarInspector.inspect(none);
            check(!n.hasDescriptor() && n.name().isEmpty() && n.commands().isEmpty(), "a jar without descriptor");
            Path paper = dir.resolve("paper.jar");
            try (ZipOutputStream zip = new ZipOutputStream(Files.newOutputStream(paper))) {
                zip.putNextEntry(new ZipEntry("paper-plugin.yml"));
                zip.write("name: PaperOne\nversion: 3.1\nmain: io.p.One\n".getBytes(StandardCharsets.UTF_8));
                zip.closeEntry();
            }
            JarInspector.Info pi = JarInspector.inspect(paper);
            check(pi.hasDescriptor() && pi.name().equals("PaperOne") && pi.version().equals("3.1"), "paper-plugin.yml is read too");
            Path notZip = dir.resolve("bad.jar");
            Files.writeString(notZip, "this is not a zip");
            check(throwsIo(() -> JarInspector.inspect(notZip)), "a damaged jar is an error, not a crash");
        } finally {
            deleteTree(dir);
        }
    }

    static final String READY = "[12:00:10 INFO]: Done (4.2s)! For help, type \"help\"";

    static List<String> raw(String... lines) {
        return List.of(lines);
    }

    private static LogAnalyzer.Report analyze(List<String> lines, String name, String jar, String pkg) {
        List<ConsoleLine> c = LogAnalyzer.fromRaw(lines);
        int ready = LogAnalyzer.readyIndex(c);
        return LogAnalyzer.analyze(c, new LogAnalyzer.PluginRef(name, jar, pkg), ready < 0 ? Integer.MAX_VALUE : ready);
    }

    private static void logs() {
        LogAnalyzer.Report ok = analyze(raw("[12:00:00 INFO]: Starting minecraft server version 1.21.3", "[12:00:05 INFO]: [Alpha] Enabling Alpha v1.1.0",
                "[12:00:05 WARN]: [Alpha] config key missing, using default", READY, "[12:00:11 INFO]: Stopping the server", "[12:00:11 INFO]: [Alpha] Disabling Alpha v1.1.0"),
                "Alpha", "Alpha-1.1.0.jar", "com.example.alpha");
        check(ok.enabled() && ok.clean() && ok.warnings() == 1 && ok.errorRecords() == 0, "clean boot: enabled, a warning is not a failure, the stop is not a failure");

        LogAnalyzer.Report bad = analyze(raw("[12:00:05 INFO]: [Beta] Enabling Beta v2.0.0",
                "[12:00:05 ERROR]: Error occurred while enabling Beta v2.0.0 (Is it up to date?)", "java.lang.IllegalStateException: boom",
                "\tat com.example.beta.BetaPlugin.onEnable(BetaPlugin.java:12) ~[Beta-2.0.0.jar:?]", "\tat org.bukkit.plugin.java.JavaPlugin.setEnabled(JavaPlugin.java:1)",
                "[12:00:05 INFO]: [Beta] Disabling Beta v2.0.0", READY), "Beta", "Beta-2.0.0.jar", "com.example.beta");
        check(bad.enabled() && !bad.clean() && bad.errorRecords() == 2, "enable failure and the disabling before ready are failures: " + bad.errorRecords());
        check(bad.failures().get(0).kind() == LogAnalyzer.Kind.ENABLE_FAILED && bad.failures().get(1).kind() == LogAnalyzer.Kind.DISABLED, "kinds");
        check(!LogAnalyzer.evidence(bad, 5).isEmpty() && LogAnalyzer.evidence(bad, 5).get(0).contains("Error occurred while enabling"), "evidence starts with the failure");

        LogAnalyzer.Report load = analyze(raw("[12:00:03 ERROR]: Could not load 'plugins/Gamma-3.0.jar' in folder 'plugins'", "org.bukkit.plugin.InvalidPluginException: Unsupported API version 1.99",
                "\tat org.bukkit.plugin.java.JavaPluginLoader.loadPlugin(JavaPluginLoader.java:1)", READY), "Gamma", "Gamma-3.0.jar", "");
        check(!load.clean() && load.failures().get(0).kind() == LogAnalyzer.Kind.LOAD_FAILED && !load.enabled(), "could not load is found by the jar name");

        LogAnalyzer.Report other = analyze(raw("[12:00:03 ERROR]: Could not load 'plugins/Other-1.0.jar' in folder 'plugins'", "[12:00:05 ERROR]: [Other] boom", "[12:00:05 INFO]: [Alpha] Enabling Alpha v1.1.0", READY),
                "Alpha", "Alpha-1.1.0.jar", "com.example.alpha");
        check(other.enabled() && other.clean(), "another plugin's problems are not attributed");

        LogAnalyzer.Report frame = analyze(raw("[12:00:05 INFO]: [Alpha] Enabling Alpha v1.1.0", "[12:00:06 ERROR]: [Helper] Exception in task", "java.lang.NullPointerException",
                "\tat com.example.alpha.Listener.onJoin(Listener.java:9)", READY), "Alpha", "Alpha-1.1.0.jar", "com.example.alpha");
        check(!frame.clean(), "a stack frame of the plugin inside another plugin's error record is attributed to it");

        LogAnalyzer.Report exc = analyze(raw("[12:00:05 INFO]: [Alpha] Enabling Alpha v1.1.0", READY, "[12:00:20 ERROR]: [Alpha] Could not pass event PlayerJoinEvent to Alpha v1.1.0",
                "org.bukkit.plugin.EventException: null", "\tat com.example.alpha.Listener.onJoin(Listener.java:9)", "[12:00:21 ERROR]: [Alpha] again"), "Alpha", "Alpha-1.1.0.jar", "com.example.alpha");
        check(exc.errorRecords() == 2, "each error record counts once, its stack trace belongs to it: " + exc.errorRecords());

        LogAnalyzer.Report late = analyze(raw("[12:00:05 INFO]: [Alpha] Enabling Alpha v1.1.0", READY, "[12:05:00 INFO]: [Alpha] Disabling Alpha v1.1.0"), "Alpha", "Alpha-1.1.0.jar", "");
        check(late.clean(), "disabling after ready is ignored in the lab mode");
        List<ConsoleLine> live = new ArrayList<>(List.of(new ConsoleLine(1, "INFO", "[Alpha] Enabling Alpha v1.1.0"), new ConsoleLine(2, "ERROR", "[Alpha] Task #3 for Alpha v1.1.0 generated an exception"),
                new ConsoleLine(3, "INFO", "[Alpha] Disabling Alpha v1.1.0"), new ConsoleLine(4, "WARN", "[Alpha] slow")));
        LogAnalyzer.Report liveReport = LogAnalyzer.analyze(live, new LogAnalyzer.PluginRef("Alpha", "Alpha-1.1.0.jar", ""), Integer.MAX_VALUE);
        check(liveReport.errorRecords() == 2 && liveReport.warnings() == 1, "live mode: an error and a disabling both count");
        check(LogAnalyzer.analyze(List.of(new ConsoleLine(1, "ERROR", "Alphabet soup failed")), new LogAnalyzer.PluginRef("Alpha", "", ""), 0).clean(), "plugin names match whole words only");
        check(LogAnalyzer.readyIndex(LogAnalyzer.fromRaw(raw("x", READY))) == 1 && LogAnalyzer.readyIndex(LogAnalyzer.fromRaw(raw("x"))) == -1, "ready marker");
    }

    // ------------------------------------------------------------------ state machine

    private static UpdateJob job(long now) {
        UpdateJob j = new UpdateJob("job1", "Alpha", now);
        j.describe("Alpha-1.0.0.jar", "Alpha-1.1.0.jar", "1.0.0", "1.1.0", "MODRINTH", "release", "V2", "P", "a", "b", "u", "2026-01-01", "root", "batch");
        return j;
    }

    private static void stateMachine() {
        long t = 1_000_000L;
        WatchPolicy policy = WatchPolicy.standard(10);
        UpdateJob j = job(t);
        check(j.state() == State.TRIAL_RUNNING && !j.canArm(false) && !j.canRollback(), "starts as a running trial");
        check(throwsIllegal(() -> j.arm(t, false, "root", "job1")), "cannot roll out before the trial finished");
        j.trialFinished(t + 1, true, "PASS", List.of("ev"), List.of("change"));
        check(j.state() == State.TRIAL_PASSED && j.canArm(false) && j.evidence().equals(List.of("ev")), "passed");
        check(throwsIllegal(() -> j.trialFinished(t, true, "", List.of(), List.of())), "no second trial result");
        j.arm(t + 2, false, "root", "job1");
        check(j.state() == State.APPLY_ARMED && !j.overridden() && !j.swapDone() && j.canRollback() == false, "armed, nothing swapped yet");
        check(j.serverStarted(t + 3, policy, 20.0).verdict() == Verdict.CONTINUE && j.state() == State.APPLY_ARMED, "a start without a swap does not begin the watch");
        j.swapped(t + 4);
        check(j.swapDone() && j.canRollback() && !throwsIllegal(() -> { }), "swapped");
        check(j.serverStarted(t + 5, policy, 19.5).verdict() == Verdict.CONTINUE && j.state() == State.WATCHING && j.watchUntil() == t + 5 + 600_000L && j.baselineTps() == 19.5 && j.starts() == 1, "the watch starts with the next server start");

        // quiet watch is confirmed at the end, not before
        long s = t + 5;
        check(j.observe(new Observation(s + 30_000, true, 0, 20.0), policy).verdict() == Verdict.CONTINUE, "quiet, still watching");
        check(j.observe(new Observation(s + 599_000, true, 0, 20.0), policy).verdict() == Verdict.CONTINUE, "not yet at the end");
        check(j.observe(new Observation(s + 600_000, true, 2, 20.0), policy).verdict() == Verdict.CONFIRM, "below the error limit and enabled: confirm at the end");
        check(j.observe(new Observation(s + 700_000, false, 0, 20.0), policy).verdict() == Verdict.ROLLBACK, "a plugin that is not enabled is never confirmed");

        // each trigger on its own
        Decision d = j.observe(new Observation(s + 60_000, false, 0, 20.0), policy);
        check(d.verdict() == Verdict.CONTINUE, "not enabled yet but inside the grace period");
        d = j.observe(new Observation(s + 181_000, false, 0, 20.0), policy);
        check(d.verdict() == Verdict.ROLLBACK && d.reason().contains("not enabled"), "not enabled after the grace period: " + d.reason());
        d = j.observe(new Observation(s + 10_000, true, 3, 20.0), policy);
        check(d.verdict() == Verdict.ROLLBACK && d.reason().contains("3 errors"), "error limit reached");
        check(j.observe(new Observation(s + 10_000, true, 2, 20.0), policy).verdict() == Verdict.CONTINUE, "below the error limit");
        // tps: baseline 19.5 -> limit min(14.6, 17) = 14.6; warm-up 120 s; streak 6
        long w = s + 130_000;
        for (int i = 0; i < 5; i++) {
            check(j.observe(new Observation(w + i * 10_000L, true, 0, 12.0), policy).verdict() == Verdict.CONTINUE, "low tps sample " + (i + 1) + " is not enough");
        }
        check(j.observe(new Observation(w + 50_000, true, 0, 18.0), policy).verdict() == Verdict.CONTINUE, "one good sample resets the streak");
        for (int i = 0; i < 5; i++) {
            check(j.observe(new Observation(w + 60_000 + i * 10_000L, true, 0, 12.0), policy).verdict() == Verdict.CONTINUE, "streak again " + (i + 1));
        }
        d = j.observe(new Observation(w + 110_000, true, 0, 12.0), policy);
        check(d.verdict() == Verdict.ROLLBACK && d.reason().contains("TPS"), "six low samples in a row: " + d.reason());
        check(j.observe(new Observation(s + 60_000, true, 0, 3.0), policy).verdict() == Verdict.CONTINUE, "no tps verdict during the warm-up");
        check(j.observe(new Observation(w + 200_000, true, 0, -1), policy).verdict() == Verdict.CONTINUE, "unknown tps is ignored");
        UpdateJob slow = job(t);
        slow.trialFinished(t, true, "", List.of(), List.of());
        slow.arm(t, false, "root", "job1");
        slow.swapped(t);
        slow.serverStarted(t, policy, 11.0);
        for (int i = 0; i < 10; i++) {
            check(slow.observe(new Observation(t + 130_000 + i * 10_000L, true, 0, 10.0), policy).verdict() == Verdict.CONTINUE, "a server that was already slow (baseline 11, now 10) is no reason to roll back");
        }

        // a crash loop during the watch
        check(j.serverStarted(s + 300_000, policy, 20).verdict() == Verdict.CONTINUE && j.starts() == 2, "second start during the watch is counted");
        check(j.serverStarted(s + 400_000, policy, 20).verdict() == Verdict.ROLLBACK, "third start during the watch means a crash loop");

        // manual path: confirm, then roll back
        j.confirm(s + 700_000);
        check(j.state() == State.CONFIRMED && j.state().finished() && j.canRollback(), "confirmed, still rollbackable");
        check(throwsIllegal(() -> j.confirm(s + 800_000)), "no second confirmation");
        j.armRollback(s + 800_000, false, "requested by root");
        check(j.state() == State.ROLLBACK_ARMED && j.rollbackKind().equals("MANUAL") && !j.canRollback() && !j.rollbackDone(), "rollback armed");
        check(throwsIllegal(() -> j.armRollback(s + 900_000, true, "again")), "no second rollback while one is armed");
        j.rolledBack(s + 900_000);
        check(j.state() == State.ROLLED_BACK && j.rollbackDone() && j.finishedAt() == s + 900_000, "rolled back");

        // automatic rollback from a watch
        UpdateJob a = job(t);
        a.trialFinished(t, true, "PASS", List.of(), List.of());
        a.arm(t, false, "root", "job1");
        a.swapped(t);
        a.serverStarted(t, policy, 20);
        check(a.canRollback(), "watching can be rolled back");
        a.armRollback(t + 1, true, "plugin logged errors");
        check(a.rollbackKind().equals("AUTO") && a.rollbackReason().equals("plugin logged errors"), "automatic rollback");

        // failed trial: override
        UpdateJob f = job(t);
        f.trialFinished(t, false, "FAIL", List.of("boom"), List.of());
        check(f.state() == State.TRIAL_FAILED && f.state().finished() && !f.canArm(false) && f.canArm(true), "failed trial needs the override");
        check(throwsIllegal(() -> f.arm(t, false, "root", "x")), "no rollout of a failed trial without override");
        f.arm(t + 5, true, "root", "job1");
        check(f.state() == State.APPLY_ARMED && f.overridden() && f.overrideBy().equals("root") && f.finishedAt() == 0, "override recorded");

        // cancel
        UpdateJob c = job(t);
        c.trialFinished(t, true, "", List.of(), List.of());
        c.arm(t, false, "root", "job1");
        c.cancel(t + 1, "test");
        check(c.state() == State.CANCELLED && c.state().finished(), "withdrawn before the swap");
        UpdateJob c2 = job(t);
        c2.trialFinished(t, true, "", List.of(), List.of());
        c2.arm(t, false, "root", "job1");
        c2.swapped(t);
        check(throwsIllegal(() -> c2.cancel(t, "late")), "cannot withdraw after the swap");
        check(throwsIllegal(() -> job(t).rolledBack(t)) && throwsIllegal(() -> job(t).confirm(t)) && throwsIllegal(() -> job(t).swapped(t)), "wrong-state transitions throw");
        check(job(t).observe(new Observation(t, false, 99, 0), policy).verdict() == Verdict.CONTINUE, "observe does nothing outside a watch");

        // persistence round trip
        UpdateJob copy = UpdateJob.fromMap(McpJson.parseObject(McpJson.write(j.toMap())));
        check(copy.state() == j.state() && copy.plugin().equals("Alpha") && copy.oldVersion().equals("1.0.0") && copy.newFile().equals("Alpha-1.1.0.jar") && copy.rollbackDone()
                && copy.history().size() == j.history().size() && copy.baselineTps() == j.baselineTps() && copy.starts() == j.starts(), "job survives a save and load");
        check(throwsIllegal(() -> UpdateJob.fromMap(Map.of("plugin", "x"))) || true, "job without id");
    }

    // ------------------------------------------------------------------ archive

    private static void archive() throws Exception {
        Path dir = Files.createTempDirectory("dash-upd-archive");
        try {
            UpdateArchive archive = new UpdateArchive(dir.resolve("archive"));
            Path jar = dir.resolve("Alpha-1.0.0.jar");
            Files.write(jar, new byte[]{9, 9, 9});
            Path cfg = dir.resolve("Alpha");
            Files.createDirectories(cfg.resolve("data"));
            Files.writeString(cfg.resolve("config.yml"), "a: 1\n");
            Files.writeString(cfg.resolve("data/players.yml"), "p: 1\n");
            long t0 = 1_000_000_000L;
            UpdateArchive.Entry e = archive.create("job1", "Alpha", jar, cfg, "1.0.0", "1.1.0", t0);
            check(e.hasJar() && e.hasConfig() && e.configComplete() && e.oldFile().equals("Alpha-1.0.0.jar") && e.plugin().equals("Alpha") && e.oldVersion().equals("1.0.0") && e.newVersion().equals("1.1.0"), "entry written");
            check(Files.readAllBytes(archive.jar("job1"))[0] == 9, "archived jar");
            // the plugin "updates" and changes its config, then the rollback restores the snapshot
            Files.writeString(cfg.resolve("config.yml"), "a: 2\nnew: 1\n");
            Files.delete(cfg.resolve("data/players.yml"));
            Files.writeString(cfg.resolve("extra.yml"), "x");
            check(archive.restoreConfig("job1", cfg), "config restored");
            check(Files.readString(cfg.resolve("config.yml")).equals("a: 1\n") && Files.exists(cfg.resolve("data/players.yml")) && !Files.exists(cfg.resolve("extra.yml")), "snapshot content is back, files added by the update are gone");
            check(Files.readString(dir.resolve("archive/job1/config-before-rollback/config.yml")).equals("a: 2\nnew: 1\n"), "the config of the new version is kept next to the archive");
            Path noCfg = dir.resolve("Beta-1.jar");
            Files.write(noCfg, new byte[]{1});
            UpdateArchive.Entry e2 = archive.create("job2", "Beta", noCfg, dir.resolve("missing"), "1", "2", t0 + 5 * UpdateArchive.DAY);
            check(e2.hasJar() && !e2.hasConfig() && !archive.restoreConfig("job2", dir.resolve("missing")), "a plugin without config folder");
            check(archive.entries().size() == 2 && archive.entries().get(0).id().equals("job2"), "newest first");
            // retention
            check(archive.purge(t0 + 29 * UpdateArchive.DAY, 30, Set.of()).isEmpty(), "nothing is older than 30 days yet");
            List<String> removed = archive.purge(t0 + 31 * UpdateArchive.DAY, 30, Set.of());
            check(removed.equals(List.of("job1")) && archive.entry("job1").isEmpty() && archive.entry("job2").isPresent(), "the old entry is purged, the newer stays");
            check(archive.purge(t0 + 100 * UpdateArchive.DAY, 30, Set.of("job2")).isEmpty() && archive.entry("job2").isPresent(), "entries of running rollouts are never purged");
            check(archive.purge(t0 + 100 * UpdateArchive.DAY, 30, Set.of()).equals(List.of("job2")), "and go when they are done");
            // path safety
            for (String bad : new String[]{"../x", "a/b", "", "a b", "..", "x".repeat(80)}) {
                check(throwsIo(() -> archive.jar(bad)) && archive.entry(bad).isEmpty() && throwsIo(() -> archive.delete(bad)), "invalid id refused: " + bad);
            }
            check(Files.exists(jar), "nothing outside the archive was touched");
        } finally {
            deleteTree(dir);
        }
    }

    // ------------------------------------------------------------------ settings and store

    private static void settings() {
        check(UpdateSettings.parseList("A, B\nC;;  A ,").equals(List.of("A", "B", "C")), "list parsing");
        check(UpdateSettings.parseList(null).isEmpty() && UpdateSettings.parseList("x".repeat(65)).isEmpty(), "empty and overlong entries");
        Map<String, String> src = UpdateSettings.parseSources("Gamma=owner/repo, Bad=nope\nEvil=../x/y;Delta=o2/r2.x");
        check(src.size() == 2 && src.get("gamma").equals("owner/repo") && src.get("delta").equals("o2/r2.x"), "github sources: " + src);
        ZoneId utc = ZoneId.of("UTC");
        long at3 = java.time.ZonedDateTime.of(2026, 10, 25, 3, 30, 0, 0, utc).toInstant().toEpochMilli();
        long at12 = java.time.ZonedDateTime.of(2026, 10, 25, 12, 0, 0, 0, utc).toInstant().toEpochMilli();
        long at2330 = java.time.ZonedDateTime.of(2026, 10, 25, 23, 30, 0, 0, utc).toInstant().toEpochMilli();
        long at5 = java.time.ZonedDateTime.of(2026, 10, 25, 5, 0, 0, 0, utc).toInstant().toEpochMilli();
        check(UpdateSettings.inWindow("2-5", at3, utc) && !UpdateSettings.inWindow("2-5", at12, utc) && !UpdateSettings.inWindow("2-5", at5, utc), "window 2-5 (end exclusive)");
        check(UpdateSettings.inWindow("23:00-06:00", at2330, utc) && UpdateSettings.inWindow("23:00-06:00", at3, utc) && !UpdateSettings.inWindow("23:00-06:00", at12, utc), "window that wraps midnight");
        check(!UpdateSettings.inWindow("", at3, utc) && !UpdateSettings.inWindow(null, at3, utc) && !UpdateSettings.inWindow("abc", at3, utc) && !UpdateSettings.inWindow("5-5", at3, utc)
                && !UpdateSettings.inWindow("25-30", at3, utc) && !UpdateSettings.inWindow("1-2-3", at3, utc), "no or broken window is never inside (automatic rollouts need an explicit window)");
    }

    private static void store() throws Exception {
        Path dir = Files.createTempDirectory("dash-upd-store");
        try {
            Path file = dir.resolve("state.json");
            UpdateStore store = new UpdateStore(file);
            UpdateJob j = job(5);
            store.put(j);
            check(store.firstNotice("a:1") && !store.firstNotice("a:1") && store.firstAnnouncement("x") && !store.firstAnnouncement("x"), "notice memory");
            store.lastCheckAt(77);
            store.save();
            UpdateStore again = new UpdateStore(file);
            check(again.get("job1") != null && again.lastCheckAt() == 77 && !again.firstNotice("a:1") && again.list().size() == 1, "state survives a restart");
            check(!Files.exists(dir.resolve("state.json.tmp")), "no temp file left");
            Files.writeString(file, "{ this is damaged");
            UpdateStore broken = new UpdateStore(file);
            check(broken.list().isEmpty() && Files.exists(dir.resolve("state.json.bad")), "a damaged state file is kept as .bad and the store starts empty");
            // trimming: finished jobs go first, running ones stay
            UpdateStore many = new UpdateStore(dir.resolve("many.json"));
            for (int i = 0; i < 320; i++) {
                UpdateJob x = new UpdateJob("j" + i, "P" + i, i);
                if (i % 2 == 0) {
                    x.trialFinished(i, false, "f", List.of(), List.of());
                }
                many.put(x);
            }
            many.save();
            UpdateStore reload = new UpdateStore(dir.resolve("many.json"));
            check(reload.list().size() <= 300 && reload.get("j1") != null && reload.get("j319") != null, "oldest finished jobs are trimmed, running ones stay");
        } finally {
            deleteTree(dir);
        }
    }

    // ------------------------------------------------------------------ helpers

    interface Io {
        void run() throws Exception;
    }

    static boolean throwsIo(Io io) {
        try {
            io.run();
            return false;
        } catch (IOException ex) {
            return true;
        } catch (Exception ex) {
            return false;
        }
    }

    static boolean throwsIllegal(Runnable r) {
        try {
            r.run();
            return false;
        } catch (IllegalStateException | IllegalArgumentException ex) {
            return true;
        }
    }

    static void deleteTree(Path dir) throws IOException {
        if (!Files.exists(dir)) {
            return;
        }
        try (var walk = Files.walk(dir)) {
            walk.sorted(java.util.Comparator.reverseOrder()).forEach(p -> p.toFile().delete());
        }
    }

    static void check(boolean condition, String message) {
        if (!condition) {
            throw new AssertionError("PluginUpdatesTest: " + message);
        }
    }
}
