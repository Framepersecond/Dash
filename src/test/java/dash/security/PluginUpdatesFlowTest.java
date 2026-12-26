package dash.security;

import dash.feature.FeatureHost;
import dash.feature.FeatureModule;
import dash.feature.FeatureRequest;
import dash.feature.FeatureResponse;
import dash.mcp.McpJson;
import dash.update.DownloadPolicy;
import dash.update.JarInspector;
import dash.update.ModrinthApi;
import dash.update.PluginUpdatesModule;
import dash.update.UpdateBackend;
import dash.update.UpdateConsole;
import dash.update.UpdateJob;
import dash.update.UpdateJob.State;
import dash.update.UpdateModels.ConsoleLine;
import dash.update.UpdateModels.ConsoleTail;
import dash.update.UpdateModels.Discovery;
import dash.update.UpdateModels.InstalledPlugin;
import dash.update.UpdateModels.LabRun;
import dash.update.UpdateModels.Row;
import dash.update.UpdateModels.Status;
import dash.update.UpdateNet;
import dash.update.UpdateService;
import dash.update.UpdateSettings;
import dash.update.UpdateTools;

import java.io.IOException;
import java.lang.reflect.Proxy;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.Function;

import static dash.security.PluginUpdatesTest.check;

/**
 * Wave 3 / B flows against a fake server, a fake Modrinth and a fake lab with a fake clock: discovery, the trial (PASS,
 * FAIL, hash mismatch, wrong plugin, bad address), the rollout with backup point and swap, the watch with every rollback
 * trigger, manual rollback, archive retention, deny list, automatic patch rollout, the module's handlers and the tools.
 */
final class PluginUpdatesFlowTest {
    private PluginUpdatesFlowTest() {
    }

    static void run() throws Exception {
        discovery();
        trialAndBlocking();
        hashAndSourceProblems();
        happyPath();
        autoRollbackTriggers();
        manualRollbackAndRetention();
        autoApply();
        moduleAndTools();
        noTrial();
        System.out.println("PluginUpdatesFlowTest: all checks passed");
    }

    // ================================================================================================ fakes

    static String sha512(byte[] data) throws Exception {
        return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-512").digest(data));
    }

    static final class FakeBackend implements UpdateBackend {
        final Path plugins;
        final Map<String, String> versions = new LinkedHashMap<>();
        final Map<String, String> jars = new LinkedHashMap<>();
        final Set<String> enabled = new java.util.HashSet<>();
        final List<ConsoleLine> console = new ArrayList<>();
        final List<String> restarts = new ArrayList<>();
        final List<String> disabled = new ArrayList<>();
        final List<LabRequest> labs = new ArrayList<>();
        double tps = 20;
        boolean trial = true;
        int players = 0;
        volatile Function<LabRequest, LabRun> lab;

        FakeBackend(Path plugins) {
            this.plugins = plugins;
        }

        @Override
        public boolean trialAvailable() {
            return trial;
        }

        @Override
        public List<InstalledPlugin> installed() {
            List<InstalledPlugin> out = new ArrayList<>();
            for (Map.Entry<String, String> e : versions.entrySet()) {
                Path jar = plugins.resolve(jars.get(e.getKey()));
                out.add(new InstalledPlugin(e.getKey(), e.getValue(), Files.exists(jar) ? jar : null, plugins.resolve(e.getKey()), enabled.contains(e.getKey())));
            }
            return out;
        }

        @Override
        public String minecraftVersion() {
            return "1.21.3";
        }

        @Override
        public List<String> loaders() {
            return List.of("bukkit", "spigot", "paper");
        }

        @Override
        public Path pluginsDir() {
            return plugins;
        }

        @Override
        public String ownPluginName() {
            return "Dash";
        }

        @Override
        public boolean isPluginEnabled(String name) {
            return enabled.contains(name);
        }

        @Override
        public ConsoleTail console(long after) {
            return new ConsoleTail(new ArrayList<>(console), console.size());
        }

        @Override
        public double tps() {
            return tps;
        }

        @Override
        public int onlinePlayers() {
            return players;
        }

        @Override
        public LabRun runLab(LabRequest request) {
            labs.add(request);
            return lab.apply(request);
        }

        @Override
        public boolean disablePlugin(String name) {
            disabled.add(name);
            return true;
        }

        @Override
        public void requestRestart(String reason, String actor) {
            restarts.add(reason + "|" + actor);
        }
    }

    static List<String> goodLab(UpdateBackend.LabRequest r) {
        List<String> lines = new ArrayList<>(List.of("[12:00:00 INFO]: Starting minecraft server version 1.21.3"));
        for (Path jar : r.addJars().values()) {
            try {
                JarInspector.Info info = JarInspector.inspect(jar);
                lines.add("[12:00:05 INFO]: [" + info.name() + "] Enabling " + info.name() + " v" + info.version());
            } catch (IOException ex) {
                throw new AssertionError(ex);
            }
        }
        lines.add(PluginUpdatesTest.READY);
        lines.add("[12:00:20 INFO]: Stopping the server");
        return lines;
    }

    static LabRun defaultLab(UpdateBackend.LabRequest r) {
        List<String> lines = new ArrayList<>(goodLab(r));
        boolean bad = r.addJars().keySet().stream().anyMatch(n -> n.startsWith("Beta"));
        if (r.addJars().keySet().stream().anyMatch(n -> n.startsWith("Zeta"))) {
            return new LabRun(false, true, true, 180_000, List.of("[12:00:00 INFO]: Starting minecraft server version 1.21.3", "[12:00:09 ERROR]: Could not load 'plugins/Zeta-9.jar' in folder 'plugins'"), "The boot did not finish");
        }
        if (bad) {
            lines.add(2, "[12:00:05 ERROR]: Error occurred while enabling Beta v2.0.0 (Is it up to date?)");
            lines.add(3, "java.lang.IllegalStateException: boom");
            lines.add(4, "\tat com.example.beta.BetaPlugin.onEnable(BetaPlugin.java:12) ~[Beta-2.0.0.jar:?]");
            lines.add(5, "[12:00:05 INFO]: [Beta] Disabling Beta v2.0.0");
        }
        return new LabRun(true, false, true, 42_000, lines, "");
    }

    static class FakeHttp implements ModrinthApi.Http {
        final Map<String, String> current = new LinkedHashMap<>();
        final Map<String, String> latest = new LinkedHashMap<>();
        final List<String> requests = new ArrayList<>();
        volatile boolean down;

        @Override
        public String get(String url) throws IOException {
            throw new IOException("no GET expected: " + url);
        }

        @Override
        public String post(String url, String body) throws IOException {
            requests.add(url + " " + body);
            if (down) {
                throw new IOException("The update source answered HTTP 503.");
            }
            Map<String, Object> req = McpJson.parseObject(body);
            Map<String, String> source = url.endsWith("/version_files/update") ? latest : url.endsWith("/version_files") ? current : null;
            if (source == null) {
                throw new IOException("unexpected " + url);
            }
            StringBuilder out = new StringBuilder("{");
            for (Object h : McpJson.asArray(req.get("hashes"))) {
                String json = source.get(String.valueOf(h));
                if (json != null) {
                    out.append(out.length() > 1 ? "," : "").append('"').append(h).append("\":").append(json);
                }
            }
            return out.append('}').toString();
        }
    }

    static final class Files2 {
        final Map<String, byte[]> byUrl = new LinkedHashMap<>();
        final List<String> downloads = new ArrayList<>();
        volatile boolean tamper;
    }

    static FeatureHost host(Path dir, Map<String, Object> config, List<String> audit, List<String> notes) {
        return (FeatureHost) Proxy.newProxyInstance(PluginUpdatesFlowTest.class.getClassLoader(), new Class<?>[] {FeatureHost.class}, (proxy, method, args) -> {
            switch (method.getName()) {
                case "configString" -> {
                    Object v = config.get((String) args[0]);
                    return v == null ? args[1] : String.valueOf(v);
                }
                case "configBoolean" -> {
                    Object v = config.get((String) args[0]);
                    return v == null ? args[1] : Boolean.valueOf(String.valueOf(v));
                }
                case "configLong" -> {
                    Object v = config.get((String) args[0]);
                    return v == null ? args[1] : Long.valueOf(String.valueOf(v));
                }
                case "configSet" -> {
                    config.put((String) args[0], args[1]);
                    return null;
                }
                case "dataDir" -> {
                    return dir;
                }
                case "moduleDataDir" -> {
                    Path d = dir.resolve("features").resolve((String) args[0]);
                    Files.createDirectories(d);
                    return d;
                }
                case "audit" -> {
                    synchronized (audit) {
                        audit.add(args[0] + "|" + args[1] + "|" + args[2]);
                    }
                    return null;
                }
                case "notifyStaff" -> {
                    synchronized (notes) {
                        notes.add(args[2] + "|" + args[0] + "|" + args[1]);
                    }
                    return null;
                }
                case "isMainAdmin" -> {
                    return "root".equals(args[0]);
                }
                case "hasPermission" -> {
                    return "root".equals(args[0]) || ("viewer".equals(args[0]) && UpdateTools.READ_PERMISSION.equals(args[1]));
                }
                default -> {
                }
            }
            Class<?> type = method.getReturnType();
            if (type == boolean.class) {
                return false;
            }
            if (type == int.class || type == long.class) {
                return 0;
            }
            return null;
        });
    }

    /** One complete fake server: plugins Alpha (patch update), Beta (major update, broken), Gamma (not on Modrinth), Delta (current), Epsilon (tampered download), Dash. */
    static final class Env implements AutoCloseable {
        final Path dir;
        final Path plugins;
        final Map<String, Object> config = new LinkedHashMap<>();
        final List<String> audit = new ArrayList<>();
        final List<String> notes = new ArrayList<>();
        final FakeBackend backend;
        final FakeHttp http = new FakeHttp();
        final Files2 files = new Files2();
        final AtomicLong clock = new AtomicLong(ZonedDateTime.of(2026, 10, 25, 12, 0, 0, 0, ZoneId.systemDefault()).toInstant().toEpochMilli());
        final FeatureHost host;
        UpdateService service;

        Env() throws Exception {
            dir = Files.createTempDirectory("dash-upd-flow");
            plugins = dir.resolve("plugins");
            Files.createDirectories(plugins);
            backend = new FakeBackend(plugins);
            backend.lab = PluginUpdatesFlowTest::defaultLab;
            host = host(dir, config, audit, notes);
            addPlugin("Alpha", "1.0.0", "com.example.alpha.Main", "commands:\n  alpha:\n    description: a\n", "settings:\n  enabled: true\n");
            addPlugin("Beta", "1.0.0", "com.example.beta.BetaPlugin", "", "a: 1\n");
            addPlugin("Gamma", "1.0.0", "com.example.gamma.Main", "", null);
            addPlugin("Delta", "1.0.0", "com.example.delta.Main", "", null);
            addPlugin("Epsilon", "1.0.0", "com.example.epsilon.Main", "", null);
            addPlugin("Dash", "5.0.0", "dash.Dash", "", null);
            Files.createDirectories(plugins.resolve("Alpha"));
            Files.writeString(plugins.resolve("Alpha/config.yml"), "user: setting-before-update\n");
            offer("Alpha", "AV1", "AV2", "1.0.1", "release", "com.example.alpha.Main", "commands:\n  alpha:\n    description: a\n  alpha-new:\n    description: b\n", "settings:\n  enabled: true\n  added: 1\n");
            offer("Beta", "BV1", "BV2", "2.0.0", "release", "com.example.beta.BetaPlugin", "", "a: 1\n");
            offer("Epsilon", "EV1", "EV2", "1.0.1", "release", "com.example.epsilon.Main", "", null);
            // Delta: Modrinth knows it and the newest compatible version is the installed one
            String dh = hashOf("Delta");
            http.current.put(dh, PluginUpdatesTest.versionJson("DV1", "1.0.0", "release", "2026-01-01T00:00:00Z", dh, "https://cdn.modrinth.com/data/P/versions/DV1/Delta-1.0.0.jar", "Delta-1.0.0.jar"));
            http.latest.put(dh, http.current.get(dh));
            service = newService();
        }

        UpdateService newService() {
            return new UpdateService(host, () -> backend, http, policy -> (url, target, max) -> {
                String problem = policy.problem(url);
                if (problem != null) {
                    throw new IOException(problem);
                }
                byte[] data = files.byUrl.get(url);
                if (data == null) {
                    throw new IOException("The download answered HTTP 404.");
                }
                files.downloads.add(url);
                byte[] out = files.tamper ? (new String(data, java.nio.charset.StandardCharsets.ISO_8859_1) + "x").getBytes(java.nio.charset.StandardCharsets.ISO_8859_1) : data;
                Files.write(target, out);
            }, clock::get);
        }

        void addPlugin(String name, String version, String main, String yaml, String config) throws Exception {
            String file = name + "-" + version + ".jar";
            Files.write(plugins.resolve(file), PluginUpdatesTest.jar(name, version, main, yaml, config, true));
            backend.versions.put(name, version);
            backend.jars.put(name, file);
            backend.enabled.add(name);
        }

        String hashOf(String name) throws Exception {
            return sha512(Files.readAllBytes(plugins.resolve(backend.jars.get(name))));
        }

        void offer(String name, String curId, String newId, String number, String type, String main, String yaml, String cfg) throws Exception {
            String h = hashOf(name);
            http.current.put(h, PluginUpdatesTest.versionJson(curId, backend.versions.get(name), "release", "2026-01-01T00:00:00Z", h,
                    "https://cdn.modrinth.com/data/P/versions/" + curId + "/" + backend.jars.get(name), backend.jars.get(name)));
            byte[] bytes = PluginUpdatesTest.jar(name, number, main, yaml, cfg, true);
            String file = name + "-" + number + ".jar";
            String url = "https://cdn.modrinth.com/data/P/versions/" + newId + "/" + file;
            files.byUrl.put(url, bytes);
            http.latest.put(h, PluginUpdatesTest.versionJson(newId, number, type, "2026-10-20T08:00:00Z", sha512(bytes), url, file));
        }

        UpdateJob job(String plugin) {
            return service.store().list().stream().filter(j -> j.plugin().equals(plugin)).findFirst().orElseThrow();
        }

        UpdateJob trial(String plugin) {
            clock.addAndGet(11 * 60_000L);
            UpdateService.StartResult r = service.startTrial(List.of(plugin), "root", "198.51.100.1");
            check(r.ok(), "trial for " + plugin + " starts: " + r.message());
            check(service.awaitTrial(20_000), "trial finishes");
            return service.store().get(r.jobIds().get(0));
        }

        boolean audited(String prefix) {
            synchronized (audit) {
                return audit.stream().anyMatch(a -> a.startsWith(prefix));
            }
        }

        boolean noted(String needle) {
            synchronized (notes) {
                return notes.stream().anyMatch(n -> n.contains(needle));
            }
        }

        UpdateJob reload(UpdateJob old) {
            return service.store().get(old.id());
        }

        /** The server stops (swap), a new process starts with the new jar in place. */
        UpdateService restart(String plugin, String newVersion) {
            service.performPending();
            if (plugin != null) {
                backend.versions.put(plugin, newVersion);
                backend.jars.put(plugin, plugin + "-" + newVersion + ".jar");
            }
            backend.console.clear();
            service = newService();
            service.register();
            service.onServerStart();
            return service;
        }

        @Override
        public void close() throws Exception {
            service.unregister();
            PluginUpdatesTest.deleteTree(dir);
        }
    }

    // ================================================================================================ discovery

    private static void discovery() throws Exception {
        try (Env e = new Env()) {
            Discovery d = e.service.discover("root", "198.51.100.1", false);
            check(d.error().isEmpty() && d.rows().size() == 6, "six plugins looked up: " + d.error() + d.rows().size());
            Map<String, Row> rows = new LinkedHashMap<>();
            for (Row r : d.rows()) {
                rows.put(r.plugin().name(), r);
            }
            check(rows.get("Alpha").status() == Status.UPDATE && rows.get("Alpha").latest().versionNumber().equals("1.0.1") && rows.get("Alpha").patchUpdate() && rows.get("Alpha").compatible(), "Alpha: patch update");
            check(rows.get("Beta").status() == Status.UPDATE && !rows.get("Beta").patchUpdate() && rows.get("Beta").compatible(), "Beta: major update, not a patch");
            check(rows.get("Gamma").status() == Status.UNKNOWN && rows.get("Gamma").note().contains("GitHub"), "Gamma: not on Modrinth");
            check(rows.get("Delta").status() == Status.UP_TO_DATE, "Delta: current");
            check(rows.get("Dash").status() == Status.SELF && rows.get("Dash").note().contains("Updates page"), "the panel is never offered an update");
            check(d.rows().get(0).status() == Status.UPDATE, "updates are listed first");
            check(rows.get("Alpha").latest().changelog().contains("Fixed things") && rows.get("Alpha").latest().published().startsWith("2026-10-20") && rows.get("Alpha").latest().versionType().equals("release"), "changelog, date and type are kept");
            String lookup = e.http.requests.get(0);
            String update = e.http.requests.get(1);
            check(lookup.contains("/version_files ") && lookup.contains("\"algorithm\":\"sha512\"") && !lookup.contains("Dash-5.0.0"), "hash lookup by SHA-512, only the jars' hashes are sent");
            check(update.contains("/version_files/update") && update.contains("\"paper\"") && update.contains("\"1.21.3\""), "the update lookup carries loaders and the Minecraft version");
            check(e.noted(dash.web.Words.pick("Plugin updates available", "Mod updates available")) && e.notes.size() == 1 && e.notes.get(0).contains("Alpha 1.0.0 to 1.0.1"), "staff are told once about the new updates");
            e.service.discover("root", null, true);
            check(e.notes.size() == 1, "the same updates are not announced again");
            check(e.audited("PLUGIN_UPDATES_CHECKED|plugins=6 updates=3"), "check audited");
            // rate limit
            Discovery limited = null;
            for (int i = 0; i < 12; i++) {
                limited = e.service.discover("root", null, false);
            }
            check(limited.error().contains("Too many checks") && limited.rows().size() == 6, "checks are rate limited and keep the last result");
            // Modrinth down
            e.http.down = true;
            Discovery down = e.service.discover("root", null, true);
            check(down.error().contains("Modrinth could not be asked") && down.rows().stream().filter(r -> r.plugin().name().equals("Alpha")).allMatch(r -> r.status() == Status.ERROR), "a failing source is reported, nothing is claimed up to date");
            e.http.down = false;
            // deny list and notifications off
            e.config.put(UpdateSettings.KEY_DENY, "Beta");
            e.config.put(UpdateSettings.KEY_NOTIFY, false);
            e.service.discover("root", null, true);
            check(e.service.discovery().rows().stream().filter(r -> r.plugin().name().equals("Beta")).allMatch(Row::denied), "deny list is shown");
            // an update that is not compatible with this server
            e.config.remove(UpdateSettings.KEY_DENY);
            String h = e.hashOf("Alpha");
            e.http.latest.put(h, e.http.latest.get(h).replace("\"1.21.3\"", "\"1.20.4\"").replace("\"1.21.1\"", "\"1.20.1\""));
            e.service.discover("root", null, true);
            Row a = e.service.discovery().rows().stream().filter(r -> r.plugin().name().equals("Alpha")).findFirst().orElseThrow();
            check(a.status() == Status.UPDATE && !a.compatible() && !a.patchUpdate() && a.note().contains("compatible"), "an update for another Minecraft version is shown but not offered");
            check(!e.service.startTrial(List.of("Alpha"), "root", null).ok(), "and cannot be tested");
            // GitHub source for Gamma
            e.config.put(UpdateSettings.KEY_GITHUB, "Gamma=owner/gamma");
            FakeHttp gh = new FakeHttp() {
                @Override
                public String get(String url) {
                    return "{\"tag_name\":\"v1.2.0\",\"published_at\":\"2026-03-03T00:00:00Z\",\"body\":\"gh notes\",\"assets\":[{\"name\":\"Gamma-1.2.0.jar\",\"browser_download_url\":\"https://github.com/owner/gamma/releases/download/v1.2.0/Gamma-1.2.0.jar\",\"size\":10,\"digest\":\"sha256:" + "a".repeat(64) + "\"}]}";
                }
            };
            UpdateService svc = new UpdateService(e.host, () -> e.backend, gh, p -> (u, t, m) -> { }, e.clock::get);
            Row g = svc.discover("root", null, true).rows().stream().filter(r -> r.plugin().name().equals("Gamma")).findFirst().orElseThrow();
            check(g.status() == Status.UPDATE && g.latest().source() == dash.update.UpdateModels.Source.GITHUB && g.latest().versionNumber().equals("1.2.0") && g.compatible(), "GitHub release found for a plugin that is not on Modrinth");
        }
    }

    // ================================================================================================ trial

    private static void trialAndBlocking() throws Exception {
        try (Env e = new Env()) {
            e.service.discover("root", null, true);
            check(!e.service.startTrial(List.of(), "root", null).ok(), "nothing selected");
            check(!e.service.startTrial(List.of("Nope"), "root", null).ok(), "unknown plugin");
            check(!e.service.startTrial(List.of("Dash"), "root", null).ok() && e.service.startTrial(List.of("Dash"), "root", null).message().contains("never updated"), "the panel cannot be selected");
            check(!e.service.startTrial(List.of("Gamma"), "root", null).ok() && !e.service.startTrial(List.of("Delta"), "root", null).ok(), "plugins without an update cannot be selected");
            String aliveBefore = e.hashOf("Alpha");
            UpdateJob alpha = e.trial("Alpha");
            check(alpha.state() == State.TRIAL_PASSED && alpha.summary().startsWith("PASS") && alpha.summary().contains("1.0.1"), "Alpha passes: " + alpha.summary());
            check(alpha.evidence().stream().anyMatch(l -> l.contains("Enabling Alpha v1.0.1")), "evidence shows the enable line");
            check(alpha.changes().stream().anyMatch(c -> c.contains("New commands: alpha-new")) && alpha.changes().stream().anyMatch(c -> c.contains("New config keys: settings.added")) && alpha.changes().get(0).contains("1.0.0 to 1.0.1"), "what changed: " + alpha.changes());
            UpdateBackend.LabRequest lab = e.backend.labs.get(0);
            check(lab.addJars().containsKey("Alpha-1.0.1.jar") && lab.removeJars().contains("Alpha-1.0.0.jar") && lab.timeoutSeconds() == 180, "the lab got the new jar and drops the old one");
            check(e.hashOf("Alpha").equals(aliveBefore) && !Files.exists(e.plugins.resolve("Alpha-1.0.1.jar")) && e.backend.disabled.isEmpty() && e.backend.restarts.isEmpty(),
                    "the live server is untouched by the trial");
            check(e.audited("PLUGIN_UPDATE_TRIAL_STARTED|batch=") && e.audited("PLUGIN_UPDATE_TRIAL_PASSED|plugin=Alpha"), "trial audited");
            check(!e.service.trialLog(alpha.batchId(), 5000).isEmpty() && e.service.trialLog("../x", 100).isEmpty(), "the lab console is kept; the id is validated");
            check(e.noted(dash.web.Words.pick("Plugin update trial finished", "Mod update trial finished")), "staff are told the result");
            // a second trial of the same plugin while one is passed is fine; while running it is refused
            UpdateJob beta = e.trial("Beta");
            check(beta.state() == State.TRIAL_FAILED && beta.summary().startsWith("FAIL") && beta.evidence().stream().anyMatch(l -> l.contains("Error occurred while enabling Beta")), "Beta fails with evidence: " + beta.summary() + beta.evidence());
            check(e.audited("PLUGIN_UPDATE_TRIAL_FAILED|plugin=Beta"), "failure audited");
            // FAIL blocks the rollout
            UpdateService.Outcome o = e.service.apply(beta.id(), false, "", "root", null, false);
            check(!o.ok() && o.message().contains(UpdateService.OVERRIDE_WORD) && beta.state() == State.TRIAL_FAILED, "a failed trial cannot be rolled out");
            o = e.service.apply(beta.id(), true, "override", "root", null, false);
            check(!o.ok() && beta.state() == State.TRIAL_FAILED, "the override needs the exact typed word");
            o = e.service.apply(beta.id(), true, "", "root", null, false);
            check(!o.ok(), "an empty confirmation is not accepted");
            check(e.service.archive().entries().isEmpty() && Files.exists(e.plugins.resolve("Beta-1.0.0.jar")) && !Files.exists(e.plugins.resolve("Beta-2.0.0.jar")), "nothing was archived or swapped");
            e.service.performPending();
            check(Files.exists(e.plugins.resolve("Beta-1.0.0.jar")) && e.backend.disabled.isEmpty(), "a failed trial leaves nothing for the shutdown swap");
            // a hung boot is a FAIL
            e.addPlugin("Zeta", "1.0.0", "com.example.zeta.Main", "", null);
            e.offer("Zeta", "ZV1", "ZV2", "9", "release", "com.example.zeta.Main", "", null);
            e.service.discover("root", null, true);
            UpdateJob zeta = e.trial("Zeta");
            check(zeta.state() == State.TRIAL_FAILED && zeta.summary().contains("did not finish starting") && zeta.evidence().stream().anyMatch(l -> l.contains("Could not load")), "a boot that never gets ready fails: " + zeta.summary());
            // an update in progress blocks a second one
            UpdateJob first = e.trial("Alpha");
            UpdateService.Outcome armed = e.service.apply(first.id(), false, "", "root", null, false);
            check(armed.ok(), "armed");
            UpdateService.StartResult second = e.service.startTrial(List.of("Alpha"), "root", null);
            check(!second.ok() && second.message().contains("in progress"), "no second trial while a rollout is armed");
            // rate limit of trials
            for (int i = 0; i < 6; i++) {
                e.service.startTrial(List.of("Beta"), "root", null);
                e.service.awaitTrial(20_000);
            }
            check(e.service.startTrial(List.of("Beta"), "root", null).message().contains("Too many trials") || e.service.startTrial(List.of("Beta"), "root", null).message().contains("already"), "trials are rate limited");
        }
    }

    private static void hashAndSourceProblems() throws Exception {
        try (Env e = new Env()) {
            e.service.discover("root", null, true);
            e.files.tamper = true;
            UpdateJob eps = e.trial("Epsilon");
            check(eps.state() == State.TRIAL_FAILED && eps.summary().contains("verification failed") && e.backend.labs.isEmpty(), "a download that does not match the published hash fails before any lab run: " + eps.summary());
            check(e.audited("PLUGIN_UPDATE_TRIAL_FAILED|plugin=Epsilon stage=download"), "audited");
            UpdateService.Outcome o = e.service.apply(eps.id(), true, UpdateService.OVERRIDE_WORD, "root", null, false);
            check(!o.ok() && o.message().contains("gone") && eps.state() == State.TRIAL_FAILED, "a hash mismatch can never be overridden: " + o.message());
            check(!Files.exists(e.plugins.resolve("Epsilon-1.0.1.jar")), "no jar of the bad download exists");
            e.files.tamper = false;

            // the download is another plugin
            String h = e.hashOf("Epsilon");
            byte[] other = PluginUpdatesTest.jar("Somebody", "1.0.1", "x.Y", "", null, true);
            String url = "https://cdn.modrinth.com/data/P/versions/EV3/Epsilon-1.0.2.jar";
            e.files.byUrl.put(url, other);
            e.http.latest.put(h, PluginUpdatesTest.versionJson("EV3", "1.0.2", "release", "2026-10-21T00:00:00Z", sha512(other), url, "Epsilon-1.0.2.jar"));
            e.service.discover("root", null, true);
            UpdateJob wrong = e.trial("Epsilon");
            check(wrong.state() == State.TRIAL_FAILED && wrong.summary().contains("Somebody"), "a jar of another plugin is refused: " + wrong.summary());

            // not a plugin at all
            byte[] nothing = PluginUpdatesTest.jar("x", "1", "x.Y", "", null, false);
            e.files.byUrl.put(url, nothing);
            e.http.latest.put(h, PluginUpdatesTest.versionJson("EV4", "1.0.3", "release", "2026-10-22T00:00:00Z", sha512(nothing), url, "Epsilon-1.0.3.jar"));
            e.service.discover("root", null, true);
            check(e.trial("Epsilon").summary().contains(dash.web.Words.pick("not a plugin", "not a mod")), "a jar without plugin.yml is refused");

            // an address that is not Modrinth or GitHub
            String evil = "https://evil.example/Epsilon-1.0.4.jar";
            e.http.latest.put(h, PluginUpdatesTest.versionJson("EV5", "1.0.4", "release", "2026-10-23T00:00:00Z", sha512(nothing), evil, "Epsilon-1.0.4.jar"));
            e.service.discover("root", null, true);
            UpdateJob bad = e.trial("Epsilon");
            check(bad.summary().contains("only downloaded from Modrinth or GitHub") && e.files.downloads.stream().noneMatch(u -> u.contains("evil")), "a foreign address is never fetched: " + bad.summary());

            // oversized and unhashed files
            e.http.latest.put(h, PluginUpdatesTest.versionJson("EV6", "1.0.5", "release", "2026-10-24T00:00:00Z", sha512(nothing), url, "Epsilon-1.0.5.jar").replace("\"size\":1234", "\"size\":99999999999"));
            e.service.discover("root", null, true);
            check(e.service.startTrial(List.of("Epsilon"), "root", null).message().contains("larger than the allowed"), "an update above the size cap is refused");
            e.http.latest.put(h, PluginUpdatesTest.versionJson("EV7", "1.0.6", "release", "2026-10-24T00:00:00Z", "", url, "Epsilon-1.0.6.jar").replace("\"sha512\":\"\"", "\"sha512\":\"zz\""));
            Discovery d = e.service.discover("root", null, true);
            Row r = d.rows().stream().filter(x -> x.plugin().name().equals("Epsilon")).findFirst().orElseThrow();
            check(r.status() == Status.UPDATE && !r.compatible() && r.note().contains("hash"), "an update without a usable published hash is not offered: " + r.note());
            check(!e.service.startTrial(List.of("Epsilon"), "root", null).ok(), "and cannot be tested");
            // a boot cannot start
            e.backend.lab = req -> new LabRun(false, false, false, 5, List.of(), "No server launcher JAR found.");
            e.http.latest.put(h, PluginUpdatesTest.versionJson("EV2", "1.0.1", "release", "2026-10-20T08:00:00Z", sha512(e.files.byUrl.get("https://cdn.modrinth.com/data/P/versions/EV2/Epsilon-1.0.1.jar")),
                    "https://cdn.modrinth.com/data/P/versions/EV2/Epsilon-1.0.1.jar", "Epsilon-1.0.1.jar"));
            e.service.discover("root", null, true);
            check(e.trial("Epsilon").summary().contains("could not be started"), "a lab that cannot start is a failed trial, never a pass");
        }
    }

    // ================================================================================================ rollout and watch

    private static UpdateJob armedAlpha(Env e) throws Exception {
        e.service.discover("root", null, true);
        UpdateJob job = e.trial("Alpha");
        UpdateService.Outcome o = e.service.apply(job.id(), false, "", "root", "198.51.100.1", false);
        check(o.ok() && o.message().contains("stops next time"), "armed: " + o.message());
        return job;
    }

    private static void happyPath() throws Exception {
        try (Env e = new Env()) {
            UpdateJob job = armedAlpha(e);
            check(job.state() == State.APPLY_ARMED && !job.swapDone() && !job.overridden() && e.backend.restarts.isEmpty(), "armed without a restart");
            UpdateArchiveCheck.afterArm(e, job);
            check(Files.exists(e.plugins.resolve("Alpha-1.0.0.jar")) && !Files.exists(e.plugins.resolve("Alpha-1.0.1.jar")), "the live jar is untouched until the server stops");
            check(e.audited("PLUGIN_UPDATE_ARMED|plugin=Alpha from=1.0.0 to=1.0.1 trial=passed"), "arming audited");
            // the "update" modifies the plugin's config while it runs
            Files.writeString(e.plugins.resolve("Alpha/config.yml"), "user: changed-by-new-version\n");
            // a second apply of the same job is not possible
            check(!e.service.apply(job.id(), false, "", "root", null, false).ok(), "a job is rolled out once");
            e.service.performPending();
            check(e.backend.disabled.equals(List.of("Alpha")) && Files.exists(e.plugins.resolve("Alpha-1.0.1.jar")) && !Files.exists(e.plugins.resolve("Alpha-1.0.0.jar")), "at the stop: plugin switched off, jar swapped");
            check(job.swapDone() && job.state() == State.APPLY_ARMED && !Files.exists(e.dir.resolve("features/plugin-updates/staging/" + job.id())), "swap recorded, staging cleaned");
            e.service.performPending();
            check(e.backend.disabled.size() == 1, "the swap runs once");
            // new process
            e.restart("Alpha", "1.0.1");
            UpdateJob watched = e.service.store().get(job.id());
            check(watched.state() == State.WATCHING && watched.watchUntil() == e.clock.get() + 600_000L && watched.starts() == 1, "the next start begins the watch");
            check(e.audited("PLUGIN_UPDATE_WATCH_STARTED|plugin=Alpha"), "watch audited");
            e.backend.console.add(new ConsoleLine(1, "INFO", "[Alpha] Enabling Alpha v1.0.1"));
            e.backend.console.add(new ConsoleLine(2, "WARN", "[Alpha] a harmless warning"));
            e.clock.addAndGet(120_000);
            e.service.tick();
            check(watched.state() == State.WATCHING, "a quiet watch goes on");
            e.clock.addAndGet(400_000);
            e.service.tick();
            check(watched.state() == State.WATCHING, "not confirmed before the end");
            e.clock.addAndGet(100_000);
            e.service.tick();
            check(watched.state() == State.CONFIRMED && e.audited("PLUGIN_UPDATE_CONFIRMED|plugin=Alpha") && e.noted(dash.web.Words.pick("Plugin update confirmed", "Mod update confirmed")), "confirmed after the whole watch");
            check(e.backend.restarts.isEmpty(), "a good update never restarts the server");
        }
    }

    /** Checks of the archive right after arming. */
    static final class UpdateArchiveCheck {
        static void afterArm(Env e, UpdateJob job) throws Exception {
            var entry = e.service.archive().entry(job.archiveId()).orElseThrow();
            check(entry.hasJar() && entry.hasConfig() && entry.plugin().equals("Alpha") && entry.oldVersion().equals("1.0.0") && entry.newVersion().equals("1.0.1"), "backup point of the old jar and the config exists");
            check(Files.readString(e.dir.resolve("features/plugin-updates/archive/" + job.archiveId() + "/config/config.yml")).contains("setting-before-update"), "the config snapshot has the old content");
        }
    }

    private static void autoRollbackTriggers() throws Exception {
        // 1. errors from the plugin
        try (Env e = new Env()) {
            UpdateJob job = armedAlpha(e);
            Files.writeString(e.plugins.resolve("Alpha/config.yml"), "user: migrated-by-1.0.1\n");
            e.restart("Alpha", "1.0.1");
            job = e.reload(job);
            check(job.state() == State.WATCHING, "watching");
            for (int i = 0; i < 3; i++) {
                e.backend.console.add(new ConsoleLine(i, "ERROR", "[Alpha] Task #" + i + " for Alpha v1.0.1 generated an exception"));
            }
            e.clock.addAndGet(30_000);
            e.service.tick();
            check(job.state() == State.ROLLBACK_ARMED && job.rollbackKind().equals("AUTO") && job.rollbackReason().contains("3 errors"), "three errors arm the rollback: " + job.rollbackReason());
            check(e.backend.restarts.size() == 1 && e.backend.restarts.get(0).contains("Automatic rollback of Alpha"), "a restart is requested through the same mechanism");
            check(e.audited("PLUGIN_UPDATE_ROLLBACK_AUTO|plugin=Alpha") && e.noted(dash.web.Words.pick("CRITICAL|Plugin update is being rolled back", "CRITICAL|Mod update is being rolled back")), "audited and the staff are told (critical)");
            e.service.tick();
            check(e.backend.restarts.size() == 1, "one request only");
            UpdateService svc = e.restart("Alpha", "1.0.0");
            job = e.reload(job);
            check(job.state() == State.ROLLED_BACK && Files.exists(e.plugins.resolve("Alpha-1.0.0.jar")) && !Files.exists(e.plugins.resolve("Alpha-1.0.1.jar")), "old jar is back");
            check(Files.readString(e.plugins.resolve("Alpha/config.yml")).contains("setting-before-update"), "old config is back");
            check(Files.readString(e.dir.resolve("features/plugin-updates/archive/" + job.archiveId() + "/config-before-rollback/config.yml")).contains("migrated-by-1.0.1"), "the new version's config is kept aside");
            check(e.noted(dash.web.Words.pick("Plugin update rolled back", "Mod update rolled back")) && e.notes.stream().filter(n -> n.contains(dash.web.Words.pick("Plugin update rolled back", "Mod update rolled back"))).count() == 1, "the result is announced after the restart");
            svc.onServerStart();
            check(e.notes.stream().filter(n -> n.contains(dash.web.Words.pick("Plugin update rolled back", "Mod update rolled back"))).count() == 1, "announced only once");
            check(svc.store().get(job.id()).state() == State.ROLLED_BACK, "state persisted");
        }
        // 2. plugin never enabled
        try (Env e = new Env()) {
            UpdateJob job = armedAlpha(e);
            e.restart("Alpha", "1.0.1");
            job = e.reload(job);
            e.backend.enabled.remove("Alpha");
            e.clock.addAndGet(100_000);
            e.service.tick();
            check(job.state() == State.WATCHING, "inside the grace period");
            e.clock.addAndGet(100_000);
            e.service.tick();
            check(job.state() == State.ROLLBACK_ARMED && job.rollbackReason().contains("not enabled"), "not enabled after three minutes: " + job.rollbackReason());
        }
        // 3. TPS drop against the baseline
        try (Env e = new Env()) {
            e.backend.tps = 19.8;
            UpdateJob job = armedAlpha(e);
            check(job.baselineTps() == 19.8, "baseline taken when the rollout was armed");
            e.restart("Alpha", "1.0.1");
            job = e.reload(job);
            e.backend.tps = 6.0;
            for (int i = 0; i < 17; i++) {
                e.clock.addAndGet(10_000);
                e.service.tick();
                check(i < 16 ? job.state() == State.WATCHING : job.state() == State.ROLLBACK_ARMED, "tick " + i);
            }
            check(job.state() == State.ROLLBACK_ARMED && job.rollbackReason().contains("TPS"), "a sustained TPS drop rolls back: " + job.rollbackReason());
        }
        // 4. TPS dip that recovers
        try (Env e = new Env()) {
            UpdateJob job = armedAlpha(e);
            e.restart("Alpha", "1.0.1");
            job = e.reload(job);
            for (int i = 0; i < 30; i++) {
                e.clock.addAndGet(10_000);
                e.backend.tps = i % 4 == 3 ? 18.0 : 9.0;
                e.service.tick();
            }
            check(job.state() == State.WATCHING, "a recovering server is not rolled back");
        }
        // 5. crash loop
        try (Env e = new Env()) {
            UpdateJob job = armedAlpha(e);
            e.restart("Alpha", "1.0.1");
            job = e.reload(job);
            e.clock.addAndGet(20_000);
            e.restart(null, null);
            job = e.reload(job);
            check(job.state() == State.WATCHING && job.starts() == 2, "second start counted");
            e.clock.addAndGet(20_000);
            e.restart(null, null);
            job = e.reload(job);
            check(job.state() == State.ROLLBACK_ARMED && job.rollbackReason().contains("restarted 3 times"), "a crash loop rolls back: " + job.rollbackReason());
            check(e.backend.restarts.size() == 1, "and asks for the restart");
        }
        // 6. other plugins' errors do not count, and shutdown lines are ignored
        try (Env e = new Env()) {
            UpdateJob job = armedAlpha(e);
            e.restart("Alpha", "1.0.1");
            job = e.reload(job);
            for (int i = 0; i < 6; i++) {
                e.backend.console.add(new ConsoleLine(i, "ERROR", "[Beta] noise " + i));
            }
            e.clock.addAndGet(20_000);
            e.service.tick();
            check(job.state() == State.WATCHING, "errors of other plugins are not attributed");
            e.backend.console.add(new ConsoleLine(9, "INFO", "Stopping the server"));
            e.backend.console.add(new ConsoleLine(10, "INFO", "[Alpha] Disabling Alpha v1.0.1"));
            e.backend.enabled.remove("Alpha");
            e.clock.addAndGet(400_000);
            e.service.tick();
            check(job.state() == State.WATCHING, "nothing is judged while the server is stopping");
        }
    }

    private static void manualRollbackAndRetention() throws Exception {
        try (Env e = new Env()) {
            UpdateJob job = armedAlpha(e);
            e.restart("Alpha", "1.0.1");
            job = e.reload(job);
            e.clock.addAndGet(700_000);
            e.service.tick();
            check(job.state() == State.CONFIRMED && e.service.rollbackAvailable(job), "confirmed update can still be rolled back");
            Files.writeString(e.plugins.resolve("Alpha/config.yml"), "user: later-edit\n");
            e.clock.addAndGet(10 * 86_400_000L);
            UpdateService.Outcome o = e.service.rollback(job.id(), "root", "198.51.100.1", true);
            check(o.ok() && job.state() == State.ROLLBACK_ARMED && job.rollbackKind().equals("MANUAL") && e.backend.restarts.size() == 1, "manual rollback with restart: " + o.message());
            check(e.audited("PLUGIN_UPDATE_ROLLBACK_MANUAL|plugin=Alpha"), "audited");
            check(!e.service.rollback(job.id(), "root", null, false).ok(), "no second rollback");
            e.restart("Alpha", "1.0.0");
            job = e.reload(job);
            check(job.state() == State.ROLLED_BACK && Files.exists(e.plugins.resolve("Alpha-1.0.0.jar")) && Files.readString(e.plugins.resolve("Alpha/config.yml")).contains("setting-before-update"), "rolled back ten days later");
            check(e.service.archive().entry(job.archiveId()).isPresent(), "the archive is kept");
            // retention: a confirmed update older than 30 days cannot be rolled back, the archive is purged by the hourly tick
            UpdateJob j2 = armedAlphaAgain(e);
            e.restart("Alpha", "1.0.1");
            j2 = e.reload(j2);
            e.clock.addAndGet(700_000);
            e.service.tick();
            check(j2.state() == State.CONFIRMED, "second update confirmed");
            e.clock.addAndGet(29L * 86_400_000L);
            e.service.tick();
            check(e.service.rollbackAvailable(j2), "still available after 29 days");
            e.clock.addAndGet(2L * 86_400_000L);
            e.service.tick();
            check(!e.service.rollbackAvailable(j2) && e.service.archive().entry(j2.archiveId()).isEmpty() && e.audited("PLUGIN_UPDATE_ARCHIVE_PURGED"), "after 31 days the archive is purged and the rollback is gone");
            check(!e.service.rollback(j2.id(), "root", null, false).ok() && e.service.archive().entry(job.archiveId()).isEmpty(), "rollback refused, the old rolled-back entry was purged too");
            // withdraw before the swap
            UpdateJob j3 = armedAlphaAgain(e);
            UpdateService.Outcome c = e.service.cancel(j3.id(), "root", null);
            check(c.ok() && j3.state() == State.CANCELLED && e.service.archive().entry(j3.archiveId()).isEmpty(), "withdrawn: archive removed");
            e.service.performPending();
            check(Files.exists(e.plugins.resolve("Alpha-1.0.0.jar")) && !Files.exists(e.plugins.resolve("Alpha-1.0.1.jar")), "a withdrawn rollout never swaps");
            check(!e.service.cancel(j2.id(), "root", null).ok(), "a finished job cannot be withdrawn");
        }
        // override path: failed trial + typed word, then watch fails -> rolled back
        try (Env e = new Env()) {
            e.service.discover("root", null, true);
            UpdateJob beta = e.trial("Beta");
            UpdateService.Outcome o = e.service.apply(beta.id(), true, UpdateService.OVERRIDE_WORD, "root", "198.51.100.1", false);
            check(o.ok() && beta.state() == State.APPLY_ARMED && beta.overridden() && beta.overrideBy().equals("root") && e.audited("PLUGIN_UPDATE_OVERRIDE|plugin=Beta"), "override with the typed word: " + o.message());
            e.restart("Beta", "2.0.0");
            beta = e.reload(beta);
            e.backend.enabled.remove("Beta");
            e.clock.addAndGet(200_000);
            e.service.tick();
            check(beta.state() == State.ROLLBACK_ARMED, "an overridden rollout that does not come up is rolled back");
            e.restart("Beta", "1.0.0");
            beta = e.reload(beta);
            check(beta.state() == State.ROLLED_BACK && Files.exists(e.plugins.resolve("Beta-1.0.0.jar")) && !Files.exists(e.plugins.resolve("Beta-2.0.0.jar")), "back on the old Beta");
        }
        // a swap that fails stays pending
        try (Env e = new Env()) {
            UpdateJob job = armedAlpha(e);
            Files.delete(e.dir.resolve("features/plugin-updates/staging/" + job.id() + "/Alpha-1.0.1.jar"));
            e.service.performPending();
            check(!job.swapDone() && job.state() == State.APPLY_ARMED && Files.exists(e.plugins.resolve("Alpha-1.0.0.jar")) && e.service.hasPending(), "a failed swap changes nothing and stays pending");
            // the staged file is replaced by a tampered one: the hash check at swap time stops it
            Files.write(e.dir.resolve("features/plugin-updates/staging/" + job.id() + "/Alpha-1.0.1.jar"), new byte[]{1, 2, 3});
            e.service.performPending();
            check(!job.swapDone() && Files.exists(e.plugins.resolve("Alpha-1.0.0.jar")) && !Files.exists(e.plugins.resolve("Alpha-1.0.1.jar")), "a staged jar that changed since the trial is never installed");
        }
        // server restarted during a running trial
        try (Env e = new Env()) {
            e.service.discover("root", null, true);
            UpdateJob stuck = new UpdateJob("stuck1", "Alpha", e.clock.get());
            stuck.describe("Alpha-1.0.0.jar", "Alpha-1.0.1.jar", "1.0.0", "1.0.1", "MODRINTH", "release", "x", "p", "a", "b", "u", "d", "root", "b");
            e.service.store().put(stuck);
            e.service.store().save();
            e.restart(null, null);
            stuck = e.reload(stuck);
            check(stuck.state() == State.TRIAL_FAILED && stuck.summary().contains("interrupted"), "a trial that died with the server is closed");
        }
    }

    private static UpdateJob armedAlphaAgain(Env e) throws Exception {
        e.backend.versions.put("Alpha", "1.0.0");
        e.backend.jars.put("Alpha", "Alpha-1.0.0.jar");
        e.http.current.clear();
        e.http.latest.clear();
        e.files.byUrl.clear();
        if (!Files.exists(e.plugins.resolve("Alpha-1.0.0.jar"))) {
            Files.write(e.plugins.resolve("Alpha-1.0.0.jar"), PluginUpdatesTest.jar("Alpha", "1.0.0", "com.example.alpha.Main", "commands:\n  alpha:\n    description: a\n", "settings:\n  enabled: true\n", true));
        }
        e.offer("Alpha", "AV1", "AV9", "1.0.2", "release", "com.example.alpha.Main", "", "settings:\n  enabled: true\n");
        e.clock.addAndGet(11 * 60_000L);
        e.service.discover("root", null, true);
        UpdateJob job = e.trial("Alpha");
        check(job.state() == State.TRIAL_PASSED, "second trial passes");
        check(e.service.apply(job.id(), false, "", "root", null, false).ok(), "second rollout armed");
        return job;
    }

    // ================================================================================================ automatic patch rollout

    private static void autoApply() throws Exception {
        try (Env e = new Env()) {
            e.config.put(UpdateSettings.KEY_INTERVAL, 24L);
            e.config.put(UpdateSettings.KEY_DENY, "Epsilon");
            e.config.put(UpdateSettings.KEY_AUTO_PATCH, true);
            e.config.put(UpdateSettings.KEY_WINDOW, "0:00-23:59");
            e.service.tick();
            check(e.service.discovery() != null && e.service.store().list().size() == 1 && e.service.store().list().get(0).plugin().equals("Alpha"),
                    "scheduled check found updates and tested only the patch update (Beta is a major update): " + e.service.store().list().size());
            check(e.service.awaitTrial(20_000), "auto trial finishes");
            check(e.job("Alpha").createdBy().equals("auto") && e.job("Alpha").state() == State.TRIAL_PASSED, "auto trial passed");
            e.backend.players = 3;
            e.service.tick();
            check(e.job("Alpha").state() == State.APPLY_ARMED && e.backend.restarts.isEmpty(), "armed but no restart with players online");
            check(e.audited("PLUGIN_UPDATE_AUTO_APPLY|plugin=Alpha ok=true restart=false"), "audited");
        }
        try (Env e = new Env()) {
            e.config.put(UpdateSettings.KEY_DENY, "Epsilon");
            e.config.put(UpdateSettings.KEY_AUTO_PATCH, true);
            e.config.put(UpdateSettings.KEY_WINDOW, "0:00-23:59");
            e.service.tick();
            e.service.awaitTrial(20_000);
            e.service.tick();
            check(e.job("Alpha").state() == State.APPLY_ARMED && e.backend.restarts.size() == 1 && e.backend.restarts.get(0).contains("Alpha"), "an empty server in the window restarts to roll out");
        }
        try (Env e = new Env()) {
            e.config.put(UpdateSettings.KEY_AUTO_PATCH, true);
            e.config.put(UpdateSettings.KEY_WINDOW, "");
            e.service.tick();
            check(e.service.discovery() != null && e.service.store().list().isEmpty(), "without a maintenance window nothing is tested or rolled out automatically");
        }
        try (Env e = new Env()) {
            e.config.put(UpdateSettings.KEY_AUTO_PATCH, false);
            e.config.put(UpdateSettings.KEY_WINDOW, "0:00-23:59");
            e.service.tick();
            check(e.service.discovery() != null && e.service.store().list().isEmpty() && e.noted(dash.web.Words.pick("Plugin updates available", "Mod updates available")), "default: notify only, nothing is tested or installed");
        }
        try (Env e = new Env()) {
            e.config.put(UpdateSettings.KEY_AUTO_PATCH, true);
            e.config.put(UpdateSettings.KEY_WINDOW, "0:00-23:59");
            e.config.put(UpdateSettings.KEY_DENY, "Alpha,Epsilon");
            e.service.tick();
            check(e.service.store().list().isEmpty(), "a plugin on the deny list is never updated automatically");
            check(e.service.startTrial(List.of("Alpha"), "root", null).ok(), "but an operator can still test it by hand");
            e.service.awaitTrial(20_000);
        }
        try (Env e = new Env()) {
            e.config.put(UpdateSettings.KEY_INTERVAL, 0L);
            e.service.tick();
            check(e.service.discovery() == null, "interval 0 switches the scheduled check off");
        }
    }

    // ================================================================================================ module, API, tools, console

    private static FeatureResponse call(PluginUpdatesModule m, String user, String method, String path, Map<String, String> query, Map<String, String> form, FeatureHost host) throws Exception {
        FeatureRequest request = new FeatureRequest(method, path, query, form, "", Map.of(), user, "198.51.100.1", "root".equals(user), host, "");
        for (FeatureModule.Route route : m.routes()) {
            if (route.path().equals(path) && route.methods().contains(method)) {
                return route.handler().handle(request);
            }
        }
        throw new AssertionError("no route " + method + " " + path);
    }

    private static FeatureResponse api(PluginUpdatesModule m, String suffix, String method, String body, FeatureHost host) throws Exception {
        FeatureRequest request = new FeatureRequest(method, "/api/plugin-updates/" + suffix, Map.of(), Map.of(), body, Map.of(), "root", "198.51.100.1", true, host, "");
        for (FeatureModule.ApiEndpoint ep : m.apiEndpoints()) {
            if (ep.path().equals(suffix) && ep.methods().contains(method)) {
                return ep.handler().handle(request);
            }
        }
        throw new AssertionError("no endpoint " + method + " " + suffix);
    }

    /** A server that cannot test-boot (the mod loaders): nothing offers a test, "Install" does the verified rollout. */
    private static void noTrial() throws Exception {
        try (Env e = new Env()) {
            e.backend.trial = false;
            PluginUpdatesModule module = new PluginUpdatesModule(e.http, p -> (url, target, max) -> {
                byte[] data = e.files.byUrl.get(url);
                if (data == null || p.problem(url) != null) {
                    throw new IOException("no");
                }
                Files.write(target, data);
            }, e.clock::get, () -> e.backend);
            module.onEnable(e.host);
            UpdateService svc = module.service();
            UpdateBackend.Holder.install(e.backend);
            UpdateTools.register();
            try {
                check(dash.mcp.McpStandardTools.all().stream().noneMatch(t -> t.name().equals("run_update_trial"))
                        && dash.mcp.McpStandardTools.all().stream().anyMatch(t -> t.name().equals("list_updates")), "no trial tool without a trial");
                call(module, "root", "POST", "/plugin-updates/check", Map.of(), Map.of(), e.host);
                String html = call(module, "root", "GET", "/plugin-updates", Map.of(), Map.of(), e.host).body();
                check(html.contains("Install selected updates") && html.contains("Install without a test?") && html.contains("/plugin-updates/install")
                        && html.contains("Verified download") && html.contains("name=\"pick.Alpha\""), "the page offers to install");
                for (String promise : List.of("Tested before installed", "Test selected", "Isolated test", "tested first", "test boot", "Trusted", "Trust every", "passed trial", "auto_patch")) {
                    check(!html.contains(promise), "the page must not say: " + promise);
                }
                check(svc.startTrial(List.of("Alpha"), "root", null).message().equals(UpdateService.NO_TRIAL), "a trial is refused");
                call(module, "root", "POST", "/plugin-updates/trial", Map.of(), Map.of("pick.Alpha", "1"), e.host);
                FeatureResponse api = api(module, "trial", "POST", "{\"plugins\":[\"Alpha\"]}", e.host);
                check(api.status() == 409 && api.body().contains("cannot test-boot") && svc.store().list().isEmpty(), "page and API start nothing: " + api.body());
                check(UpdateConsole.run(new String[]{"trial", "Alpha"}, true).equals(List.of(UpdateService.NO_TRIAL))
                        && !UpdateConsole.run(new String[]{"bogus"}, true).get(0).contains("trial"), "the console says why and does not list it");

                e.config.put(UpdateSettings.KEY_AUTO_PATCH, true);
                e.clock.addAndGet(25 * 3_600_000L);
                svc.tick();
                check(svc.awaitTrial(5_000) && svc.store().list().isEmpty(), "nothing is installed by itself without a trial");
                call(module, "root", "POST", "/plugin-updates/settings", Map.of(), Map.of("interval", "12", "watch", "10", "retention", "30"), e.host);
                check(UpdateSettings.read(e.host).autoApplyPatch() && UpdateSettings.read(e.host).checkIntervalHours() == 12, "hidden settings stay as they were");

                call(module, "root", "POST", "/plugin-updates/install", Map.of(), Map.of("pick.Alpha", "1"), e.host);
                check(svc.awaitTrial(20_000) && jobOf(svc, "Alpha").state() == State.APPLY_ARMED, "install arms the rollout without any trust setting");
                check(e.backend.labs.isEmpty() && e.audited("PLUGIN_UPDATE_TRIAL_SKIPPED|plugin=Alpha to=1.0.1 reason=no_trial") && e.audited("PLUGIN_UPDATE_ARMED|plugin=Alpha from=1.0.0 to=1.0.1 trial=unavailable"), "no test boot, audited as such");
                String after = call(module, "root", "GET", "/plugin-updates", Map.of(), Map.of(), e.host).body();
                check(after.contains("Not tested before it was installed.") && after.contains("Withdraw") && !after.contains("test boot"), "the rollout is shown as not tested");
            } finally {
                UpdateTools.unregister();
                UpdateBackend.Holder.uninstall(e.backend);
                module.onDisable();
            }
        }
    }

    private static void moduleAndTools() throws Exception {
        try (Env e = new Env()) {
            PluginUpdatesModule module = new PluginUpdatesModule(e.http, p -> (url, target, max) -> {
                byte[] data = e.files.byUrl.get(url);
                if (data == null || p.problem(url) != null) {
                    throw new IOException("no");
                }
                Files.write(target, data);
            }, e.clock::get, () -> e.backend);
            module.onEnable(e.host);
            UpdateService svc = module.service();
            try {
                check(module.id().equals("plugin-updates") && module.navItems().size() == 1 && module.navItems().get(0).path().equals("/plugin-updates"), "id and navigation entry");
                for (FeatureModule.Route r : module.routes()) {
                    boolean post = r.methods().contains("POST");
                    check(r.permission().equals(post ? "dash.web.updates.write" : "dash.web.updates.read") && !r.methods().contains("GET") == post, "permission of " + r.path());
                }
                check(module.apiEndpoints().stream().filter(x -> x.methods().contains("POST")).allMatch(x -> x.permission().equals("dash.web.updates.write") && x.scope().equals("write"))
                        && module.apiEndpoints().stream().filter(x -> x.methods().contains("GET")).allMatch(x -> x.permission().equals("dash.web.updates.read") && x.scope().equals("read")), "API permissions and scopes");
                // page before the first check
                String html = call(module, "root", "GET", "/plugin-updates", Map.of(), Map.of(), e.host).body();
                check(html.contains("Not checked") && html.contains("Check for updates") && html.contains("Settings") && html.contains("Update archive"), "page before the first check");
                // check
                FeatureResponse r = call(module, "root", "POST", "/plugin-updates/check", Map.of(), Map.of(), e.host);
                check(r.kind() == FeatureResponse.Kind.REDIRECT && r.body().contains("m=1"), "check redirects back");
                html = call(module, "root", "GET", "/plugin-updates", Map.of("m", "1"), Map.of(), e.host).body();
                check(html.contains(dash.web.Words.pick("Checked 6 plugins.", "Checked 6 mods.")), "one-time message after the redirect");
                html = call(module, "root", "GET", "/plugin-updates", Map.of("m", "1"), Map.of(), e.host).body();
                check(!html.contains(dash.web.Words.pick("Checked 6 plugins.", "Checked 6 mods.")), "the message is shown once");
                check(html.contains("Alpha") && html.contains("1.0.1") && html.contains("Test selected updates") && html.contains("name=\"pick.Alpha\"") && html.contains("What is new") && html.contains("Fixed things")
                        && html.contains("Updates itself") && html.contains("Not tracked") && html.contains("Up to date") && html.contains("Small fix"), "page lists the updates with changelog");
                // read-only user: no forms, no settings
                String viewer = call(module, "viewer", "GET", "/plugin-updates", Map.of(), Map.of(), e.host).body();
                check(viewer.contains("Alpha") && !viewer.contains("pick.Alpha") && !viewer.contains("/plugin-updates/check") && !viewer.contains("Save settings"), "a read-only user sees no buttons");
                // trial through the page
                r = call(module, "root", "POST", "/plugin-updates/trial", Map.of(), Map.of("pick.Alpha", "1", "pick.Dash", "1"), e.host);
                check(!svc.trialRunning() || svc.awaitTrial(20_000), "trial from the page");
                check(svc.store().list().isEmpty(), "the whole request is refused when it contains the panel");
                call(module, "root", "POST", "/plugin-updates/trial", Map.of(), Map.of("pick.Alpha", "1"), e.host);
                check(svc.awaitTrial(20_000) && jobOf(svc, "Alpha").state() == State.TRIAL_PASSED, "trial passes");
                html = call(module, "root", "GET", "/plugin-updates", Map.of(), Map.of(), e.host).body();
                check(html.contains("Install at next restart") && html.contains("Install and restart now") && html.contains("New commands: alpha-new") && html.contains("PASS"), "passed trial offers the rollout and shows what changed");
                String detail = call(module, "root", "GET", "/plugin-updates/job", Map.of("id", jobOf(svc, "Alpha").id()), Map.of(), e.host).body();
                check(detail.contains("History") && detail.contains("Console of the isolated boot") && detail.contains("Enabling Alpha"), "detail page with the lab console");
                check(call(module, "root", "GET", "/plugin-updates/job", Map.of("id", "nope"), Map.of(), e.host).body().contains("not known"), "unknown job");
                // apply through the page
                call(module, "root", "POST", "/plugin-updates/apply", Map.of(), Map.of("id", jobOf(svc, "Alpha").id(), "restart", ""), e.host);
                check(jobOf(svc, "Alpha").state() == State.APPLY_ARMED, "apply from the page");
                html = call(module, "root", "GET", "/plugin-updates", Map.of(), Map.of(), e.host).body();
                check(html.contains("Withdraw") && html.contains("Installed when the server stops next time."), "armed state with withdraw button");
                call(module, "root", "POST", "/plugin-updates/cancel", Map.of(), Map.of("id", jobOf(svc, "Alpha").id()), e.host);
                check(jobOf(svc, "Alpha").state() == State.CANCELLED, "withdraw from the page");
                // settings
                call(module, "root", "POST", "/plugin-updates/settings", Map.of(), Map.of("interval", "12", "notify", "1", "auto_patch", "1", "window", "2-5; drop table", "watch", "15",
                        "retention", "45", "deny", "Alpha\nBeta", "github", "Gamma=owner/gamma\nBad=x", "restart_mode", "stop"), e.host);
                UpdateSettings s = UpdateSettings.read(e.host);
                check(s.checkIntervalHours() == 12 && s.notifyNew() && s.autoApplyPatch() && s.window().equals("2-5  ") == false && s.window().equals("2-5") && s.watchMinutes() == 15 && s.retentionDays() == 45
                        && s.deny().equals(List.of("Alpha", "Beta")) && s.githubSources().equals(Map.of("gamma", "owner/gamma")) && s.restartMode().equals("stop"), "settings saved and sanitised: " + s);
                call(module, "root", "POST", "/plugin-updates/settings", Map.of(), Map.of("interval", "99999", "watch", "0", "retention", "x"), e.host);
                s = UpdateSettings.read(e.host);
                check(s.checkIntervalHours() == 720 && s.watchMinutes() == 1 && s.retentionDays() == 30 && !s.autoApplyPatch() && !s.notifyNew() && s.deny().isEmpty(), "out-of-range values are clamped, unchecked boxes are off");
                check(e.audited("PLUGIN_UPDATE_SETTINGS|"), "settings audited");
                // escaping: a plugin name with markup characters and a hostile changelog
                e.backend.versions.put("Ev&il", "1.0");
                e.backend.jars.put("Ev&il", "Alpha-1.0.0.jar");
                String ah = e.hashOf("Alpha");
                e.http.latest.put(ah, e.http.latest.get(ah).replace("Fixed things", "<img src=x onerror=alert(1)>"));
                svc.discover("root", null, true);
                html = call(module, "root", "GET", "/plugin-updates", Map.of(), Map.of(), e.host).body();
                check(!html.contains("<img src=x") && html.contains("&lt;img src=x onerror=alert(1)&gt;") && html.contains("Ev&amp;il"), "plugin names and changelogs are escaped");
                e.backend.versions.remove("Ev&il");

                // JSON API
                String list = api(module, "list", "GET", "", e.host).body();
                Map<String, Object> parsed = McpJson.parseObject(list);
                check(parsed.get("plugins") instanceof Number n && n.intValue() >= 6 && McpJson.asArray(parsed.get("updates")).size() >= 2 && McpJson.asArray(parsed.get("jobs")) != null, "API list: " + list.length());
                check(!list.contains(e.plugins.toString().replace("\\", "\\\\")) && !list.contains("sha512"), "the API shows no paths and no hashes");
                FeatureResponse bad = api(module, "trial", "POST", "not json", e.host);
                check(bad.status() == 400, "bad API body");
                FeatureResponse started = api(module, "trial", "POST", "{\"plugins\":[\"Beta\"]}", e.host);
                check(started.status() == 202 && McpJson.parseObject(started.body()).get("ok") == Boolean.TRUE, "API trial accepted: " + started.body());
                check(svc.awaitTrial(20_000), "API trial finished");
                FeatureResponse refused = api(module, "trial", "POST", "{\"plugins\":[\"Dash\"]}", e.host);
                check(refused.status() == 409, "API trial refused for the panel");

                // MCP tools
                UpdateTools.register();
                try {
                    List<dash.mcp.McpTool> tools = dash.mcp.McpStandardTools.all();
                    dash.mcp.McpTool listTool = tools.stream().filter(t -> t.name().equals("list_updates")).findFirst().orElseThrow();
                    dash.mcp.McpTool trialTool = tools.stream().filter(t -> t.name().equals("run_update_trial")).findFirst().orElseThrow();
                    check(listTool.readOnly() && !trialTool.readOnly() && listTool.permissions().equals(List.of("dash.web.updates.read")) && trialTool.permissions().equals(List.of("dash.web.updates.write"))
                            && listTool.scope() == dash.api.ApiScope.READ_STATUS && trialTool.scope().kind() == dash.api.ApiScope.Kind.WRITE, "tool scopes and permissions");
                    dash.api.ApiKeyStore keys = dash.api.ApiKeyStore.forFile(e.dir.resolve("api-keys.txt"));
                    dash.api.ApiKey key = keys.issueToken(new dash.api.ApiKeyStore.TokenRequest("root", "t", Set.of(dash.api.ApiScope.READ_STATUS, dash.api.ApiScope.WRITE_SETTINGS), 30, List.of(), 0)).key();
                    dash.mcp.McpToolContext ctx = new dash.mcp.McpToolContext(key, "198.51.100.2", null);
                    dash.mcp.McpResult res = listTool.executor().run(ctx, Map.of());
                    check(!res.error() && res.structured().get("updatesAvailable") instanceof Number, "list_updates answers");
                    e.config.put(UpdateSettings.KEY_DENY, "");
                    e.clock.addAndGet(11 * 60_000L);
                    dash.mcp.McpResult t1 = trialTool.executor().run(ctx, Map.of("plugins", "Alpha"));
                    check(!t1.error() && Boolean.TRUE.equals(t1.structured().get("started")), "run_update_trial starts a trial: " + t1.text());
                    check(svc.awaitTrial(20_000), "tool trial finished");
                    check(trialTool.executor().run(ctx, Map.of("plugins", "Dash")).error(), "tool refuses the panel");
                    check(e.audited("PLUGIN_UPDATE_TRIAL_STARTED|batch=") , "tool trial audited");
                    check(dash.mcp.JsonSchema.validate(trialTool.inputSchema(), Map.of("plugins", "Alpha")).isEmpty() && !dash.mcp.JsonSchema.validate(trialTool.inputSchema(), Map.of()).isEmpty()
                            && !dash.mcp.JsonSchema.validate(trialTool.inputSchema(), Map.of("plugins", "A", "extra", 1)).isEmpty(), "input schema is strict");
                } finally {
                    UpdateTools.unregister();
                }
                check(dash.mcp.McpStandardTools.all().stream().noneMatch(t -> t.name().equals("list_updates")), "tools are removed again");

                // console
                List<String> lines = UpdateConsole.run(new String[]{"list"}, false);
                check(lines.stream().anyMatch(l -> l.contains("update")), "console list for an operator");
                check(UpdateConsole.run(new String[]{"trial", "Alpha"}, false).get(0).contains("Only the server console"), "operators in game cannot change anything");
                e.clock.addAndGet(11 * 60_000L);
                lines = UpdateConsole.run(new String[]{"trial", "Alpha"}, true);
                check(lines.get(0).contains("Trial started") || lines.get(0).contains("already"), "console trial: " + lines);
                svc.awaitTrial(20_000);
                lines = UpdateConsole.run(new String[]{"apply", "Alpha"}, true);
                check(lines.get(0).contains("Backup point saved") || lines.get(0).contains("in progress"), "console apply: " + lines);
                check(UpdateConsole.run(new String[]{"apply", "Nobody"}, true).get(0).contains("No passed trial"), "console apply needs a passed trial");
                check(UpdateConsole.run(new String[]{"bogus"}, true).get(0).startsWith("Usage"), "usage");
                check(UpdateConsole.run(new String[]{"rollback", "Nobody"}, true).get(0).contains("Nothing to roll back"), "console rollback");
                check(module.translations().size() > 40 && module.translations().stream().allMatch(t -> !t.isBlank()), "texts for the translation run");
            } finally {
                module.onDisable();
            }
        }
    }

    private static UpdateJob jobOf(UpdateService svc, String plugin) {
        return svc.store().list().stream().filter(j -> j.plugin().equals(plugin)).findFirst().orElseThrow();
    }
}
