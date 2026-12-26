package dash.update;

import dash.feature.FeatureHost;
import dash.update.UpdateJob.Decision;
import dash.update.UpdateJob.State;
import dash.update.UpdateJob.Verdict;
import dash.update.UpdateJob.WatchPolicy;
import dash.update.UpdateModels.ConsoleLine;
import dash.update.UpdateModels.Discovery;
import dash.update.UpdateModels.InstalledPlugin;
import dash.update.UpdateModels.LabRun;
import dash.update.UpdateModels.RemoteVersion;
import dash.update.UpdateModels.Row;
import dash.update.UpdateModels.Source;
import dash.update.UpdateModels.Status;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.time.ZoneId;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.Function;
import java.util.function.LongSupplier;
import java.util.function.Supplier;

/**
 * The update manager's brain: discovery (Modrinth hash lookup, optional GitHub releases), the trial in the lab, the
 * rollout (archive, swap while the server is stopped), the watch after the restart and the rollback. All platform facts
 * come from {@link UpdateBackend}, all settings from {@link FeatureHost}; everything else is plain Java, so the whole
 * flow runs in tests with a fake backend, a fake Modrinth and a fake clock. Platform free.
 */
public final class UpdateService {
    public static final String ID = "plugin-updates";
    public static final String OVERRIDE_WORD = "OVERRIDE";
    static final long TICK_MILLIS = 10_000L;

    /** Result of an operator action. */
    public record Outcome(boolean ok, String message) {
        static Outcome ok(String m) {
            return new Outcome(true, m);
        }

        static Outcome fail(String m) {
            return new Outcome(false, m);
        }
    }

    private static volatile UpdateService current;

    /** The running service (for the console command); null when the module is not enabled. */
    public static UpdateService current() {
        return current;
    }

    private final FeatureHost host;
    private final Supplier<UpdateBackend> backendSupplier;
    private final ModrinthApi.Http http;
    private final Function<DownloadPolicy, UpdateNet.Downloader> downloaders;
    private final LongSupplier clock;
    private final Path dir;
    private final UpdateStore store;
    private final UpdateArchive archive;
    private final Limiter trialLimiter;
    private final Limiter applyLimiter;
    private final Limiter checkLimiter;
    private final AtomicBoolean trialRunning = new AtomicBoolean();
    private final Object swapLock = new Object();
    private final Map<Path, String[]> hashCache = new LinkedHashMap<>();
    private volatile Discovery discovery;
    private volatile long lastPurge;
    private volatile Thread trialThread;

    public UpdateService(FeatureHost host, Supplier<UpdateBackend> backendSupplier, ModrinthApi.Http http,
            Function<DownloadPolicy, UpdateNet.Downloader> downloaders, LongSupplier clock) {
        this.host = host;
        this.backendSupplier = backendSupplier;
        this.http = http;
        this.downloaders = downloaders;
        this.clock = clock;
        this.dir = host.moduleDataDir(ID);
        this.store = new UpdateStore(dir.resolve("state.json"));
        this.archive = new UpdateArchive(dir.resolve("archive"));
        this.trialLimiter = new Limiter(4, 10 * 60_000L, clock);
        this.applyLimiter = new Limiter(12, 10 * 60_000L, clock);
        this.checkLimiter = new Limiter(8, 10 * 60_000L, clock);
    }

    public void register() {
        current = this;
    }

    public void unregister() {
        if (current == this) {
            current = null;
        }
    }

    public UpdateStore store() {
        return store;
    }

    public UpdateArchive archive() {
        return archive;
    }

    public Discovery discovery() {
        return discovery;
    }

    public boolean trialRunning() {
        return trialRunning.get();
    }

    private volatile UpdateBackend lastBackend;

    /** The platform adapter; after the panel stopped (the holder is empty) the last one is still used for the swap at JVM exit. */
    private UpdateBackend backend() {
        UpdateBackend b = backendSupplier.get();
        if (b != null) {
            lastBackend = b;
            return b;
        }
        return lastBackend;
    }

    private long now() {
        return clock.getAsLong();
    }

    // ================================================================================================ discovery

    /** Looks up every installed plugin. Rate limited; the previous result stays when the limit is hit. */
    public synchronized Discovery discover(String actor, String ip, boolean force) {
        UpdateBackend backend = backend();
        if (backend == null) {
            return new Discovery(now(), List.of(), "The server adapter of the update manager is not available.");
        }
        if (!force && !checkLimiter.allow()) {
            Discovery old = discovery;
            return old != null ? new Discovery(old.checkedAt(), old.rows(), "Too many checks in a short time. Showing the last result.")
                    : new Discovery(now(), List.of(), "Too many checks in a short time. Try again in a few minutes.");
        }
        UpdateSettings settings = UpdateSettings.read(host);
        List<InstalledPlugin> installed = backend.installed();
        String modrinthBase = testBase(settings.testModrinthBase());
        String githubBase = testBase(settings.testGithubBase());
        ModrinthApi modrinth = new ModrinthApi(http, modrinthBase);
        GithubApi github = new GithubApi(http, githubBase);
        List<Row> rows = new ArrayList<>();
        Map<String, String> hashes = new LinkedHashMap<>();
        String error = "";
        for (InstalledPlugin p : installed) {
            if (p.jar() != null && Files.isRegularFile(p.jar()) && !p.name().equals(backend.ownPluginName())) {
                try {
                    hashes.put(p.name(), hash(p.jar()));
                } catch (IOException ex) {
                    // reported per row below
                }
            }
        }
        Map<String, RemoteVersion> current = Map.of();
        Map<String, RemoteVersion> latest = Map.of();
        boolean apiFailed = false;
        try {
            if (!hashes.isEmpty()) {
                List<String> list = new ArrayList<>(new java.util.LinkedHashSet<>(hashes.values()));
                current = modrinth.versionsByHash(list);
                List<String> known = new ArrayList<>();
                for (String h : list) {
                    if (current.containsKey(h)) {
                        known.add(h);
                    }
                }
                if (!known.isEmpty()) {
                    latest = modrinth.latestByHash(known, backend.loaders(), List.of(backend.minecraftVersion()));
                }
            }
        } catch (IOException | RuntimeException ex) {
            apiFailed = true;
            error = "Modrinth could not be asked: " + friendly(ex);
        }
        for (InstalledPlugin p : installed) {
            boolean denied = settings.denied(p.name());
            String jarName = p.jar() == null ? "" : p.jar().getFileName().toString();
            if (p.name().equals(backend.ownPluginName())) {
                rows.add(new Row(p, jarName, "", Status.SELF, p.version(), null,
                        "The panel updates itself on the Updates page, never through this path.", false, false, denied));
                continue;
            }
            String hash = hashes.get(p.name());
            if (hash == null) {
                rows.add(new Row(p, jarName, "", Status.UNKNOWN, p.version(), null, "The jar file was not found.", false, false, denied));
                continue;
            }
            RemoteVersion cur = current.get(hash);
            if (cur == null) {
                rows.add(githubRow(p, jarName, hash, denied, settings, github, apiFailed));
                continue;
            }
            RemoteVersion newest = latest.get(hash);
            String currentVersion = cur.versionNumber().isBlank() ? p.version() : cur.versionNumber();
            if (newest == null || newest.versionId().equals(cur.versionId())) {
                rows.add(new Row(p, jarName, hash, Status.UP_TO_DATE, currentVersion, null,
                        newest == null ? "No compatible release for this server was found." : "Up to date.", true, false, denied));
                continue;
            }
            boolean newer = VersionOrder.isNewer(cur.versionNumber(), newest.versionNumber())
                    || (cur.published().compareTo(newest.published()) < 0 && VersionOrder.compare(cur.versionNumber(), newest.versionNumber()) == 0);
            if (!newer) {
                rows.add(new Row(p, jarName, hash, Status.UP_TO_DATE, currentVersion, null,
                        "The newest compatible version (" + newest.versionNumber() + ") is not newer than the installed one.", true, false, denied));
                continue;
            }
            boolean usable = !newest.downloadUrl().isBlank() && (Hashes.validSha512(newest.sha512()) || Hashes.validSha256(newest.sha256()));
            boolean compatible = usable && ModrinthApi.compatible(newest, backend.minecraftVersion(), backend.loaders());
            String note = !usable ? "The new version has no downloadable jar with a published hash." : compatible ? "" : "Not marked compatible with this server.";
            rows.add(new Row(p, jarName, hash, Status.UPDATE, currentVersion, newest, note, compatible,
                    compatible && "release".equals(newest.versionType()) && VersionOrder.isPatchUpdate(cur.versionNumber(), newest.versionNumber()), denied));
        }
        rows.sort(java.util.Comparator.comparing((Row r) -> r.status() != Status.UPDATE).thenComparing(r -> r.plugin().name().toLowerCase(Locale.ROOT)));
        Discovery result = new Discovery(now(), rows, error);
        discovery = result;
        store.lastCheckAt(now());
        int updates = 0;
        List<String> fresh = new ArrayList<>();
        for (Row r : rows) {
            if (r.status() == Status.UPDATE) {
                updates++;
                if (!r.denied() && store.firstNotice(r.plugin().name() + ":" + r.latest().versionId())) {
                    fresh.add(r.plugin().name() + " " + r.currentVersion() + " to " + r.latest().versionNumber());
                }
            }
        }
        persist();
        host.audit("PLUGIN_UPDATES_CHECKED", "plugins=" + installed.size() + " updates=" + updates + (error.isEmpty() ? "" : " error=\"" + error + "\""),
                actor, ip);
        if (!fresh.isEmpty() && settings.notifyNew()) {
            String text = fresh.size() + (fresh.size() == 1 ? dash.web.Words.pick(" plugin update is", " mod update is") : dash.web.Words.pick(" plugin updates are", " mod updates are")) + " available: "
                    + String.join(", ", fresh.subList(0, Math.min(6, fresh.size()))) + (fresh.size() > 6 ? ", ..." : "")
                    + (backend.trialAvailable()
                    ? dash.web.Words.pick(". Nothing was changed; open the Plugin updates page to test them first.", ". Nothing was changed; open the Mod updates page to test them first.")
                    : ". Nothing was changed; open the " + dash.web.Words.pick("Plugin", "Mod") + " updates page to install them.");
            host.notifyStaff(dash.web.Words.pick("Plugin updates available", "Mod updates available"), text, FeatureHost.Severity.INFO);
        }
        return result;
    }

    private Row githubRow(InstalledPlugin p, String jarName, String hash, boolean denied, UpdateSettings settings, GithubApi github,
            boolean apiFailed) {
        String repo = settings.githubSources().get(p.name().toLowerCase(Locale.ROOT));
        if (repo == null) {
            return new Row(p, jarName, hash, apiFailed ? Status.ERROR : Status.UNKNOWN, p.version(), null,
                    apiFailed ? "Not checked: Modrinth could not be asked." : "Not found on Modrinth. Name a GitHub repository in the settings to check it there.",
                    false, false, denied);
        }
        try {
            RemoteVersion v = github.latest(repo, p.name());
            if (v == null) {
                return new Row(p, jarName, hash, Status.UNKNOWN, p.version(), null, "GitHub has no usable release (a jar with a SHA-256 digest) for " + repo + ".", false, false, denied);
            }
            if (!VersionOrder.isNewer(p.version(), v.versionNumber())) {
                return new Row(p, jarName, hash, Status.UP_TO_DATE, p.version(), null, "Up to date (GitHub " + repo + ").", true, false, denied);
            }
            boolean usable = Hashes.validSha256(v.sha256());
            return new Row(p, jarName, hash, Status.UPDATE, p.version(), v, usable ? "GitHub release of " + repo + "." : "The release asset has no published SHA-256 digest.",
                    usable, usable && "release".equals(v.versionType()) && VersionOrder.isPatchUpdate(p.version(), v.versionNumber()), denied);
        } catch (IOException | RuntimeException ex) {
            return new Row(p, jarName, hash, Status.ERROR, p.version(), null, "GitHub could not be asked: " + friendly(ex), false, false, denied);
        }
    }

    private String hash(Path jar) throws IOException {
        long size = Files.size(jar);
        String stamp = size + ":" + Files.getLastModifiedTime(jar).toMillis();
        synchronized (hashCache) {
            String[] cached = hashCache.get(jar);
            if (cached != null && cached[0].equals(stamp)) {
                return cached[1];
            }
        }
        String sha = Hashes.sha512(jar);
        synchronized (hashCache) {
            hashCache.put(jar, new String[]{stamp, sha});
            while (hashCache.size() > 400) {
                hashCache.remove(hashCache.keySet().iterator().next());
            }
        }
        return sha;
    }

    private static String testBase(String configured) {
        return DownloadPolicy.testOrigin(configured) == null ? "" : configured.trim();
    }

    private static String friendly(Exception ex) {
        String m = ex.getMessage() == null ? ex.getClass().getSimpleName() : ex.getMessage();
        m = m.replaceAll("[\\p{Cntrl}]", " ");
        return m.length() > 160 ? m.substring(0, 160) : m;
    }

    // ================================================================================================ trial

    public record StartResult(boolean ok, String message, String batchId, List<String> jobIds) {
    }

    /** The one answer of every "test this update" action on a server that cannot test-boot. */
    public static final String NO_TRIAL = "This server cannot test-boot an update. Use Install: the download is verified and the old jar and config are kept for a rollback.";

    /** See {@link UpdateBackend#trialAvailable()}. */
    public boolean trialAvailable() {
        UpdateBackend b = backend();
        return b == null || b.trialAvailable();
    }

    /** Starts the trial of the named plugins (one lab boot for the whole batch). Returns at once; the work runs in a thread. */
    public StartResult startTrial(List<String> plugins, String actor, String ip) {
        if (!trialAvailable()) {
            return new StartResult(false, NO_TRIAL, "", List.of());
        }
        return start(plugins, actor, ip, false, false);
    }

    /**
     * Installs updates of trusted plugins without the isolated test boot: the download is still verified (hash, plugin
     * descriptor, plugin name), then the rollout is armed exactly like after a passed trial (backup point, watch, rollback).
     * Every named plugin must be trusted ({@link UpdateSettings#isTrusted}); otherwise nothing starts. Where no trial is
     * available this is the normal way to install and needs no trust.
     */
    public StartResult installDirect(List<String> plugins, String actor, String ip, boolean restartNow) {
        if (plugins != null && trialAvailable()) {
            for (String name : plugins) {
                if (!UpdateSettings.isTrusted(host, name)) {
                    host.audit("PLUGIN_UPDATE_DIRECT_REFUSED", "plugin=" + clean(name) + " reason=not_trusted", actor, ip);
                    return new StartResult(false, clean(name) + " is not marked as trusted. Mark it as trusted in the settings or run the test first.", "", List.of());
                }
            }
        }
        return start(plugins, actor, ip, true, restartNow);
    }

    private StartResult start(List<String> plugins, String actor, String ip, boolean direct, boolean restartNow) {
        UpdateBackend backend = backend();
        Discovery d = discovery;
        if (backend == null) {
            return new StartResult(false, "The server adapter of the update manager is not available.", "", List.of());
        }
        if (d == null) {
            return new StartResult(false, "Check for updates first.", "", List.of());
        }
        if (plugins == null || plugins.isEmpty()) {
            return new StartResult(false, dash.web.Words.pick("Select at least one plugin with an update.", "Select at least one mod with an update."), "", List.of());
        }
        UpdateSettings settings = UpdateSettings.read(host);
        List<Row> rows = new ArrayList<>();
        for (String name : plugins) {
            Row row = d.rows().stream().filter(r -> r.plugin().name().equalsIgnoreCase(name)).findFirst().orElse(null);
            if (row == null) {
                return new StartResult(false, dash.web.Words.pick("Unknown plugin: ", "Unknown mod: ") + clean(name), "", List.of());
            }
            if (row.status() == Status.SELF) {
                return new StartResult(false, "The panel is never updated through this path.", "", List.of());
            }
            if (row.status() != Status.UPDATE || row.latest() == null) {
                return new StartResult(false, row.plugin().name() + (backend.trialAvailable() ? " has no update to test." : " has no update to install."), "", List.of());
            }
            if (!row.compatible()) {
                return new StartResult(false, row.plugin().name() + ": " + (row.note().isBlank() ? "the update is not compatible." : row.note()), "", List.of());
            }
            if (row.latest().size() > settings.maxDownloadMb() * 1024L * 1024L) {
                return new StartResult(false, row.plugin().name() + ": the update file is larger than the allowed " + settings.maxDownloadMb() + " MB.", "", List.of());
            }
            for (UpdateJob j : store.list()) {
                if (j.plugin().equalsIgnoreCase(row.plugin().name()) && !j.state().finished() && j.state() != State.TRIAL_PASSED) {
                    return new StartResult(false, row.plugin().name() + " already has an update in progress.", "", List.of());
                }
            }
            rows.add(row);
        }
        if (!trialLimiter.allow()) {
            host.audit("PLUGIN_UPDATE_TRIAL_REFUSED", "reason=rate_limit", actor, ip);
            return new StartResult(false, backend.trialAvailable() ? "Too many trials in a short time. Wait a few minutes."
                    : "Too many installations in a short time. Wait a few minutes.", "", List.of());
        }
        if (!trialRunning.compareAndSet(false, true)) {
            return new StartResult(false, backend.trialAvailable() ? "A trial is already running. Wait for it to finish."
                    : "Another installation is still being prepared. Wait for it to finish.", "", List.of());
        }
        String batch = UUID.randomUUID().toString().substring(0, 8);
        List<UpdateJob> jobs = new ArrayList<>();
        try {
            for (Row row : rows) {
                UpdateJob job = new UpdateJob(UUID.randomUUID().toString().replace("-", "").substring(0, 16), row.plugin().name(), now());
                RemoteVersion v = row.latest();
                job.describe(row.jarName(), safeFileName(v.fileName(), row.plugin().name(), v.versionNumber()), row.currentVersion(),
                        v.versionNumber(), v.source().name(), v.versionType(), v.versionId(), v.projectId(), v.sha512(), v.sha256(),
                        v.downloadUrl(), v.published(), actor, batch);
                store.put(job);
                jobs.add(job);
            }
            persist();
        } catch (RuntimeException ex) {
            trialRunning.set(false);
            return new StartResult(false, (backend.trialAvailable() ? "The trial could not be started: " : "The installation could not be started: ") + friendly(ex), "", List.of());
        }
        host.audit(direct ? "PLUGIN_UPDATE_DIRECT_STARTED" : "PLUGIN_UPDATE_TRIAL_STARTED", "batch=" + batch + " plugins=" + names(jobs)
                + (direct ? " trial=skipped restart=" + restartNow : ""), actor, ip);
        Thread t = new Thread(() -> runTrial(batch, jobs, rows, settings, actor, direct, restartNow), "Dash-Update-Trial");
        t.setDaemon(true);
        trialThread = t;
        t.start();
        List<String> ids = new ArrayList<>();
        for (UpdateJob j : jobs) {
            ids.add(j.id());
        }
        if (direct && !backend.trialAvailable()) {
            return new StartResult(true, "Downloading " + names(jobs) + ". It is verified and then installed "
                    + (restartNow ? "with a restart" : "when the server stops next time") + ". It was not tested; you can roll it back.", batch, ids);
        }
        if (direct) {
            return new StartResult(true, "Downloading " + names(jobs) + ". The update is verified and installed " + (restartNow ? "with a restart" : "at the next restart")
                    + " without a test boot.", batch, ids);
        }
        return new StartResult(true, "Trial started for " + names(jobs) + ". The isolated test boot takes a minute or two.", batch, ids);
    }

    /** Waits for the running trial (tests, console). */
    public boolean awaitTrial(long timeoutMillis) {
        Thread t = trialThread;
        if (t == null) {
            return true;
        }
        try {
            t.join(timeoutMillis);
        } catch (InterruptedException ex) {
            Thread.currentThread().interrupt();
        }
        return !t.isAlive();
    }

    private static String names(List<UpdateJob> jobs) {
        List<String> n = new ArrayList<>();
        for (UpdateJob j : jobs) {
            n.add(j.plugin());
        }
        return String.join(", ", n);
    }

    private static String safeFileName(String fileName, String plugin, String version) {
        String name = fileName == null ? "" : fileName.replaceAll("[^A-Za-z0-9._+ -]", "_").trim();
        if (name.isEmpty() || !name.toLowerCase(Locale.ROOT).endsWith(".jar") || name.startsWith(".")) {
            name = (plugin + "-" + version).replaceAll("[^A-Za-z0-9._+-]", "_") + ".jar";
        }
        return name;
    }

    private static String clean(String s) {
        String t = s == null ? "" : s.replaceAll("[\\p{Cntrl}]", " ");
        return t.length() > 60 ? t.substring(0, 60) : t;
    }

    private Path stagingDir(UpdateJob job) {
        return dir.resolve("staging").resolve(job.id());
    }

    private void runTrial(String batch, List<UpdateJob> jobs, List<Row> rows, UpdateSettings settings, String actor, boolean direct, boolean restartNow) {
        UpdateBackend backend = backend();
        List<UpdateJob> ready = new ArrayList<>();
        Map<String, Path> add = new LinkedHashMap<>();
        Set<String> remove = new HashSet<>();
        Map<String, JarInspector.Info> infos = new LinkedHashMap<>();
        Map<String, List<String>> changes = new LinkedHashMap<>();
        try {
            DownloadPolicy policy = new DownloadPolicy(testOrigins(settings));
            UpdateNet.Downloader downloader = downloaders.apply(policy);
            for (int i = 0; i < jobs.size(); i++) {
                UpdateJob job = jobs.get(i);
                Row row = rows.get(i);
                try {
                    Path staged = stagingDir(job).resolve(job.newFile());
                    Files.createDirectories(staged.getParent());
                    Path part = staged.resolveSibling(job.newFile() + ".part");
                    downloader.download(job.url(), part, settings.maxDownloadMb() * 1024L * 1024L);
                    if (Files.size(part) > settings.maxDownloadMb() * 1024L * 1024L) {
                        throw new IOException("The download is larger than the allowed size.");
                    }
                    Hashes.verify(part, job.sha512(), job.sha256());
                    move(part, staged);
                    JarInspector.Info info = JarInspector.inspect(staged);
                    if (!info.hasDescriptor()) {
                        throw new IOException(dash.web.Words.pick("The download is not a plugin (no plugin.yml).", "The download is not a mod (it has no mod descriptor)."));
                    }
                    if (!info.name().equalsIgnoreCase(job.plugin())) {
                        throw new IOException(dash.web.Words.pick("The download is the plugin \"", "The download is the mod \"") + clean(info.name()) + "\", not \"" + job.plugin() + "\".");
                    }
                    JarInspector.Info before = row.plugin().jar() == null ? null : JarInspector.inspect(row.plugin().jar());
                    infos.put(job.id(), info);
                    changes.put(job.id(), before == null ? List.of("Version " + job.oldVersion() + " to " + job.newVersion())
                            : describeChanges(JarInspector.diff(before, info), job));
                    add.put(job.newFile(), staged);
                    if (!job.oldFile().equalsIgnoreCase(job.newFile())) {
                        remove.add(job.oldFile());
                    }
                    ready.add(job);
                } catch (IOException | RuntimeException ex) {
                    deleteQuietly(stagingDir(job));
                    job.trialFinished(now(), false, "The update could not be prepared: " + friendly(ex), List.of(), List.of());
                    host.audit("PLUGIN_UPDATE_TRIAL_FAILED", "plugin=" + job.plugin() + " stage=download reason=\"" + friendly(ex) + "\"", actor, null);
                }
            }
            persist();
            if (ready.isEmpty()) {
                return;
            }
            if (direct) {
                finishDirect(ready, changes, actor, restartNow);
                return;
            }
            LabRun lab = backend.runLab(new UpdateBackend.LabRequest("plugin-update-" + batch, actor, add, remove,
                    settings.trialTimeoutSeconds(), settings.settleSeconds()));
            saveLabLog(batch, lab);
            List<ConsoleLine> lines = LogAnalyzer.fromRaw(lab.lines());
            int readyIdx = LogAnalyzer.readyIndex(lines);
            for (UpdateJob job : ready) {
                JarInspector.Info info = infos.get(job.id());
                LogAnalyzer.Report report = LogAnalyzer.analyze(lines, new LogAnalyzer.PluginRef(job.plugin(), job.newFile(),
                        JarInspector.mainPackage(info.main())), readyIdx < 0 ? Integer.MAX_VALUE : readyIdx);
                boolean passed = lab.launched() && lab.reachedReady() && report.enabled() && report.clean();
                String summary;
                if (!lab.launched()) {
                    summary = "The test server could not be started: " + (lab.note().isBlank() ? "no launcher found." : lab.note());
                } else if (lab.timedOut() || !lab.reachedReady()) {
                    summary = "The test server did not finish starting within " + settings.trialTimeoutSeconds() + " seconds.";
                } else if (!report.clean()) {
                    summary = "FAIL: " + report.errorRecords() + " problem" + (report.errorRecords() == 1 ? "" : "s") + " logged by " + job.plugin() + " in the isolated boot.";
                } else if (!report.enabled()) {
                    summary = "FAIL: " + job.plugin() + " never reported that it was enabled.";
                } else {
                    summary = "PASS: " + job.plugin() + " " + job.newVersion() + " enabled cleanly in an isolated boot (" + (lab.durationMillis() / 1000L)
                            + " s, " + report.warnings() + " warning" + (report.warnings() == 1 ? "" : "s") + ").";
                }
                List<String> evidence = new ArrayList<>(LogAnalyzer.evidence(report, 8));
                if (!lab.reachedReady() && evidence.isEmpty()) {
                    evidence.addAll(tailErrors(lab.lines()));
                }
                job.trialFinished(now(), passed, summary, evidence, changes.get(job.id()));
                if (!passed) {
                    // The jar stays staged for a day so an explicit override can still use it; the hash is checked again then.
                    job.addNote(now(), "Staged jar kept for the override");
                }
                host.audit(passed ? "PLUGIN_UPDATE_TRIAL_PASSED" : "PLUGIN_UPDATE_TRIAL_FAILED",
                        "plugin=" + job.plugin() + " to=" + job.newVersion() + " " + summary, actor, null);
            }
            host.notifyStaff(dash.web.Words.pick("Plugin update trial finished", "Mod update trial finished"), summaryLine(jobs), FeatureHost.Severity.INFO);
        } catch (RuntimeException ex) {
            host.warn(dash.web.Words.pick("Plugin update trial failed", "Mod update trial failed"), ex);
            for (UpdateJob job : jobs) {
                if (job.state() == State.TRIAL_RUNNING) {
                    job.trialFinished(now(), false, (trialAvailable() ? "The trial could not run: " : "The installation could not be prepared: ") + friendly(ex), List.of(), List.of());
                }
            }
        } finally {
            try {
                persist();
            } finally {
                trialRunning.set(false);
            }
        }
    }

    /** The trusted path: no test boot, the verified jars are armed for the swap at the next stop (optionally restarting now). */
    private void finishDirect(List<UpdateJob> ready, Map<String, List<String>> changes, String actor, boolean restartNow) {
        boolean tested = trialAvailable();
        for (UpdateJob job : ready) {
            job.trialSkipped(now(), !tested ? "Not tested. The download was verified (hash and mod descriptor)." : "Test boot skipped: " + job.plugin() + dash.web.Words.pick(" is marked as trusted. The download was verified (hash and plugin descriptor).", " is marked as trusted. The download was verified (hash and mod descriptor)."),
                    changes.get(job.id()));
            host.audit("PLUGIN_UPDATE_TRIAL_SKIPPED", "plugin=" + job.plugin() + " to=" + job.newVersion() + " reason=" + (tested ? "trusted" : "no_trial"), actor, null);
        }
        persist();
        List<String> armed = new ArrayList<>();
        for (UpdateJob job : ready) {
            Outcome o = apply(job.id(), false, null, actor, null, false);
            if (o.ok()) {
                armed.add(job.plugin() + " " + job.newVersion());
            } else {
                job.addNote(now(), "Not installed: " + o.message());
            }
        }
        persist();
        String text = armed.isEmpty() ? "No update could be installed."
                : String.join(", ", armed) + (tested ? " installed without a test boot (trusted source)." : " downloaded and verified, not tested.");
        if (!armed.isEmpty() && restartNow) {
            String refused = restart(dash.web.Words.pick("Plugin update: ", "Mod update: ") + String.join(", ", armed), actor, false);
            text += refused == null ? " The server restarts now." : " The restart was not started (" + refused + "); the jars are swapped at the next stop.";
        } else if (!armed.isEmpty()) {
            text += " The jars are swapped at the next stop.";
        }
        host.notifyStaff(dash.web.Words.pick("Plugin updates installed", "Mod updates installed"), text, FeatureHost.Severity.INFO);
    }

    private static String summaryLine(List<UpdateJob> jobs) {
        List<String> parts = new ArrayList<>();
        for (UpdateJob j : jobs) {
            parts.add(j.plugin() + " " + j.newVersion() + ": " + (j.state() == State.TRIAL_PASSED ? "PASS" : "FAIL"));
        }
        return String.join("; ", parts) + ". Nothing was changed on the live server.";
    }

    private static List<String> tailErrors(List<String> lines) {
        List<String> out = new ArrayList<>();
        for (int i = lines.size() - 1; i >= 0 && out.size() < 4; i--) {
            String l = lines.get(i);
            if (l.contains("ERROR") || l.contains("Exception") || l.contains("Could not load")) {
                out.add(0, LogAnalyzer.shorten(l));
            }
        }
        if (out.isEmpty() && !lines.isEmpty()) {
            out.add(LogAnalyzer.shorten(lines.get(lines.size() - 1)));
        }
        return out;
    }

    private static List<String> describeChanges(JarInspector.Diff d, UpdateJob job) {
        List<String> out = new ArrayList<>();
        out.add("Version " + job.oldVersion() + " to " + job.newVersion());
        add(out, "New commands", d.commandsAdded());
        add(out, "Removed commands", d.commandsRemoved());
        add(out, "New permissions", d.permissionsAdded());
        add(out, "Removed permissions", d.permissionsRemoved());
        add(out, "New config keys", d.configKeysAdded());
        add(out, "Config keys no longer in the default config", d.configKeysRemoved());
        add(out, dash.web.Words.pick("New required plugins", "New required mods"), d.dependAdded());
        if (d.apiVersionChanged()) {
            out.add("api-version " + (d.oldApi().isEmpty() ? "none" : d.oldApi()) + " to " + (d.newApi().isEmpty() ? "none" : d.newApi()));
        }
        if (out.size() == 1) {
            out.add("No change in commands, permissions or default config keys.");
        }
        return out;
    }

    private static void add(List<String> out, String label, List<String> items) {
        if (!items.isEmpty()) {
            out.add(label + ": " + String.join(", ", items.subList(0, Math.min(12, items.size()))) + (items.size() > 12 ? " (+" + (items.size() - 12) + " more)" : ""));
        }
    }

    private void saveLabLog(String batch, LabRun lab) {
        try {
            Path logs = dir.resolve("trials");
            Files.createDirectories(logs);
            StringBuilder sb = new StringBuilder();
            for (String l : lab.lines()) {
                if (sb.length() > 200_000) {
                    sb.append("... (truncated)\n");
                    break;
                }
                sb.append(l).append('\n');
            }
            Files.writeString(logs.resolve(batch + ".log"), sb.toString(), StandardCharsets.UTF_8);
        } catch (IOException ex) {
            host.warn("The trial log could not be saved", ex);
        }
    }

    /** The saved console output of a trial batch (for the job page), or an empty string. */
    public String trialLog(String batch, int maxChars) {
        if (batch == null || !batch.matches("[a-f0-9]{8}")) {
            return "";
        }
        try {
            Path p = dir.resolve("trials").resolve(batch + ".log");
            if (!Files.isRegularFile(p)) {
                return "";
            }
            String text = Files.readString(p, StandardCharsets.UTF_8);
            return text.length() <= maxChars ? text : "... (start cut)\n" + text.substring(text.length() - maxChars);
        } catch (IOException ex) {
            return "";
        }
    }

    private static List<String> testOrigins(UpdateSettings s) {
        List<String> out = new ArrayList<>();
        for (String base : List.of(s.testModrinthBase(), s.testGithubBase())) {
            String o = DownloadPolicy.testOrigin(base);
            if (o != null) {
                out.add(o);
            }
        }
        return out;
    }

    // ================================================================================================ rollout

    /**
     * Arms the rollout of a job whose trial passed (or failed, with the typed override): archives the old jar and config,
     * and from now on the swap happens when the server stops. {@code restartNow} asks for that stop right away.
     */
    public Outcome apply(String jobId, boolean override, String typed, String actor, String ip, boolean restartNow) {
        UpdateBackend backend = backend();
        UpdateJob job = store.get(jobId);
        if (backend == null || job == null) {
            return Outcome.fail("That update is not known any more.");
        }
        if (job.plugin().equals(backend.ownPluginName())) {
            return Outcome.fail("The panel is never updated through this path.");
        }
        if (job.state() == State.TRIAL_FAILED) {
            if (!backend.trialAvailable()) {
                return Outcome.fail("This download could not be verified. Install the update again.");
            }
            if (!override || typed == null || !OVERRIDE_WORD.equals(typed.trim())) {
                return Outcome.fail("The trial failed. To roll out anyway, tick the override and type " + OVERRIDE_WORD + ".");
            }
        } else if (job.state() != State.TRIAL_PASSED) {
            return Outcome.fail("This update is not ready to roll out (" + job.state().name().toLowerCase(Locale.ROOT).replace('_', ' ') + ").");
        }
        if (!applyLimiter.allow()) {
            host.audit("PLUGIN_UPDATE_REFUSED", "reason=rate_limit plugin=" + job.plugin(), actor, ip);
            return Outcome.fail("Too many rollouts in a short time. Wait a few minutes.");
        }
        for (UpdateJob other : store.list()) {
            if (other != job && other.plugin().equalsIgnoreCase(job.plugin())
                    && (other.state() == State.APPLY_ARMED || other.state() == State.WATCHING || other.state() == State.ROLLBACK_ARMED)) {
                return Outcome.fail(job.plugin() + " already has a rollout in progress.");
            }
        }
        Path staged = stagingDir(job).resolve(job.newFile());
        Path oldJar = backend.pluginsDir().resolve(job.oldFile());
        try {
            if (!Files.isRegularFile(staged)) {
                return Outcome.fail(backend.trialAvailable() ? "The staged update file is gone. Run the trial again." : "The downloaded file is gone. Install the update again.");
            }
            Hashes.verify(staged, job.sha512(), job.sha256());
            if (!Files.isRegularFile(oldJar)) {
                return Outcome.fail("The installed jar " + job.oldFile() + " was not found any more.");
            }
            UpdateArchive.Entry entry = archive.create(job.id(), job.plugin(), oldJar, backend.dataFolder(job.plugin()), job.oldVersion(),
                    job.newVersion(), now());
            double tps = backend.tps();
            job.arm(now(), override, actor, entry.id());
            job.setBaseline(tps);
            persist();
        } catch (IOException | RuntimeException ex) {
            return Outcome.fail("The rollout could not be prepared: " + friendly(ex));
        }
        host.audit(override ? "PLUGIN_UPDATE_OVERRIDE" : "PLUGIN_UPDATE_ARMED", "plugin=" + job.plugin() + " from=" + job.oldVersion() + " to=" + job.newVersion()
                + (override ? " trial=failed override=typed" : backend.trialAvailable() ? " trial=passed" : " trial=unavailable") + " archive=" + job.archiveId(), actor, ip);
        if (restartNow) {
            String refused = restart(dash.web.Words.pick("Plugin update: ", "Mod update: ") + job.plugin() + " " + job.newVersion(), actor, false);
            if (refused != null) {
                return Outcome.ok("Backup point saved. The restart was not started (" + refused + "), so " + job.plugin() + " " + job.newVersion()
                        + " is installed when the server stops next time.");
            }
            return Outcome.ok("Backup point saved. The server restarts to load " + job.plugin() + " " + job.newVersion() + ".");
        }
        return Outcome.ok("Backup point saved. " + job.plugin() + " " + job.newVersion() + " is installed when the server stops next time.");
    }

    public Outcome cancel(String jobId, String actor, String ip) {
        UpdateJob job = store.get(jobId);
        if (job == null) {
            return Outcome.fail("That update is not known any more.");
        }
        try {
            job.cancel(now(), "withdrawn by " + actor);
            try {
                archive.delete(job.id());
            } catch (IOException ignored) {
                // purged later
            }
            deleteQuietly(stagingDir(job));
            persist();
        } catch (IllegalStateException ex) {
            return Outcome.fail("This rollout can no longer be withdrawn.");
        }
        host.audit("PLUGIN_UPDATE_CANCELLED", "plugin=" + job.plugin(), actor, ip);
        return Outcome.ok("The rollout of " + job.plugin() + " was withdrawn.");
    }

    // ================================================================================================ rollback

    /** Manual rollback of an update that is being watched or was confirmed, while its archive is kept. */
    public Outcome rollback(String jobId, String actor, String ip, boolean restartNow) {
        UpdateJob job = store.get(jobId);
        if (job == null) {
            return Outcome.fail("That update is not known any more.");
        }
        if (!job.canRollback()) {
            return Outcome.fail("This update cannot be rolled back (" + job.state().name().toLowerCase(Locale.ROOT).replace('_', ' ') + ").");
        }
        if (!applyLimiter.allow()) {
            return Outcome.fail("Too many rollouts in a short time. Wait a few minutes.");
        }
        UpdateArchive.Entry archived = archive.entry(job.archiveId()).orElse(null);
        if (archived == null || !archived.hasJar()) {
            return Outcome.fail("The old version is no longer archived (the archive is kept for " + UpdateSettings.read(host).retentionDays() + " days).");
        }
        try {
            job.armRollback(now(), false, "requested by " + actor);
            persist();
        } catch (IllegalStateException ex) {
            return Outcome.fail("This update cannot be rolled back.");
        }
        host.audit("PLUGIN_UPDATE_ROLLBACK_MANUAL", "plugin=" + job.plugin() + " restore=" + job.oldVersion() + " archive=" + job.archiveId(), actor, ip);
        if (restartNow) {
            String refused = restart(dash.web.Words.pick("Plugin update rollback: ", "Mod update rollback: ") + job.plugin(), actor, false);
            if (refused != null) {
                return Outcome.ok("The restart was not started (" + refused + "). " + job.plugin() + " " + job.oldVersion() + " is put back when the server stops next time.");
            }
            return Outcome.ok("The server restarts and puts " + job.plugin() + " " + job.oldVersion() + " back.");
        }
        return Outcome.ok(job.plugin() + " " + job.oldVersion() + " is put back when the server stops next time.");
    }

    /**
     * Asks for a restart: an installed {@link UpdateBackend.RestartProvider} first, then the panel's restart module (countdown,
     * player warnings, guardrails) when it is running, then the platform's own restart. An emergency (automatic rollback) falls
     * back to the platform when the restart module refuses.
     *
     * @return null when a restart was started, else the reason it was not
     */
    private String restart(String reason, String actor, boolean emergency) {
        UpdateBackend.RestartProvider provider = UpdateBackend.RestartBridge.current();
        try {
            if (provider != null && provider.request(reason, actor)) {
                return null;
            }
        } catch (RuntimeException ex) {
            host.warn("The restart provider failed", ex);
        }
        dash.restart.RestartEngine engine = dash.restart.RestartEngine.Holder.current();
        if (engine != null) {
            try {
                int seconds = engine.settings().nowSeconds();
                dash.restart.RestartEngine.Result r = engine.startNow(actor == null || actor.isBlank() ? "update-manager" : actor,
                        emergency ? Math.min(30, seconds) : seconds, reason);
                if (r.ok()) {
                    host.audit("PLUGIN_UPDATE_RESTART_REQUESTED", "via=restart-module " + r.message(), actor);
                    return null;
                }
                host.audit("PLUGIN_UPDATE_RESTART_REFUSED", "via=restart-module " + r.message(), actor);
                if (!emergency) {
                    return r.message();
                }
            } catch (RuntimeException ex) {
                host.warn("The restart module failed", ex);
                if (!emergency) {
                    return "the restart module is not available";
                }
            }
        }
        UpdateBackend backend = backend();
        if (backend == null) {
            return "the server adapter is not available";
        }
        backend.requestRestart(reason, actor);
        return null;
    }

    // ================================================================================================ shutdown swap

    /**
     * Called while the server stops (and again by a shutdown hook): switches the plugin of every armed job off, then
     * installs the new jar or puts the old jar and config back. Idempotent; a failed step is logged and tried again next
     * time. Nothing runs when no job is armed.
     */
    public void performPending() {
        UpdateBackend backend = backend();
        if (backend == null) {
            return;
        }
        synchronized (swapLock) {
            for (UpdateJob job : store.list()) {
                try {
                    if (job.state() == State.APPLY_ARMED && !job.swapDone()) {
                        swapIn(backend, job);
                    } else if (job.state() == State.ROLLBACK_ARMED && !job.rollbackDone()) {
                        swapBack(backend, job);
                    }
                } catch (IOException | RuntimeException ex) {
                    host.warn("Plugin update step for " + job.plugin() + " failed; it is tried again at the next stop", ex);
                    job.addNote(now(), "Swap failed: " + friendly(ex));
                    safeSave();
                }
            }
        }
    }

    private void swapIn(UpdateBackend backend, UpdateJob job) throws IOException {
        Path staged = stagingDir(job).resolve(job.newFile());
        Hashes.verify(staged, job.sha512(), job.sha256());
        backend.disablePlugin(job.plugin());
        Path plugins = backend.pluginsDir();
        Path oldJar = plugins.resolve(job.oldFile());
        Path target = plugins.resolve(job.newFile());
        if (!target.normalize().startsWith(plugins.normalize()) || !oldJar.normalize().startsWith(plugins.normalize())) {
            throw new IOException(dash.web.Words.pick("The jar path leaves the plugins folder.", "The jar path leaves the mods folder."));
        }
        retry(() -> {
            if (!job.oldFile().equalsIgnoreCase(job.newFile())) {
                Files.deleteIfExists(oldJar);
            }
            move(staged, target);
        });
        job.swapped(now());
        deleteQuietly(stagingDir(job));
        persist();
        host.info(dash.web.Words.pick("Plugin update: ", "Mod update: ") + job.plugin() + " " + job.oldVersion() + " replaced by " + job.newVersion() + " (loads at the next start).");
    }

    private void swapBack(UpdateBackend backend, UpdateJob job) throws IOException {
        Path jar = archive.jar(job.archiveId());
        backend.disablePlugin(job.plugin());
        Path plugins = backend.pluginsDir();
        Path oldTarget = plugins.resolve(job.oldFile());
        Path newTarget = plugins.resolve(job.newFile());
        retry(() -> {
            Files.deleteIfExists(newTarget);
            Path tmp = plugins.resolve("." + job.oldFile() + ".restore");
            Files.copy(jar, tmp, StandardCopyOption.REPLACE_EXISTING);
            move(tmp, oldTarget);
        });
        boolean config = archive.restoreConfig(job.archiveId(), backend.dataFolder(job.plugin()));
        job.rolledBack(now());
        persist();
        host.info(dash.web.Words.pick("Plugin update: ", "Mod update: ") + job.plugin() + " rolled back to " + job.oldVersion() + (config ? " (config restored)" : "") + ".");
    }

    private interface IoAction {
        void run() throws IOException;
    }

    /** A jar that was just released can still be locked for a moment on some systems. */
    private static void retry(IoAction action) throws IOException {
        IOException last = null;
        for (int i = 0; i < 12; i++) {
            try {
                action.run();
                return;
            } catch (IOException ex) {
                last = ex;
                try {
                    Thread.sleep(500L);
                } catch (InterruptedException ie) {
                    Thread.currentThread().interrupt();
                    break;
                }
            }
        }
        throw last == null ? new IOException("interrupted") : last;
    }

    private static void move(Path from, Path to) throws IOException {
        try {
            Files.move(from, to, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
        } catch (AtomicMoveNotSupportedException ex) {
            Files.move(from, to, StandardCopyOption.REPLACE_EXISTING);
        }
    }

    /** A short fingerprint of everything the page shows about running work (the page polls it instead of reloading itself). */
    public String stateSignature() {
        StringBuilder b = new StringBuilder(trialRunning.get() ? "T" : "-");
        for (UpdateJob j : store.list()) {
            b.append('|').append(j.id()).append(':').append(j.state().name()).append(':').append(j.updatedAt()).append(':').append(j.swapDone() ? 1 : 0);
        }
        return Integer.toHexString(b.toString().hashCode()) + "-" + b.length();
    }

    /** Whether anything is running that changes on its own (a trial or download, or a watch after a rollout). */
    public boolean busy() {
        return trialRunning.get() || store.list().stream().anyMatch(j -> j.state() == State.TRIAL_RUNNING || j.state() == State.WATCHING);
    }

    /** Files and bytes below {@code sub} of the update folder (trial logs: "trials", downloads: "staging"). */
    public long[] usage(String sub) {
        long[] out = new long[2];
        Path root = dir.resolve(sub);
        if (!Files.isDirectory(root)) {
            return out;
        }
        try (java.util.stream.Stream<Path> walk = Files.walk(root)) {
            walk.filter(Files::isRegularFile).forEach(f -> {
                out[0]++;
                try {
                    out[1] += Files.size(f);
                } catch (IOException ignored) {
                    // skip
                }
            });
        } catch (IOException | RuntimeException ignored) {
            // partial numbers
        }
        return out;
    }

    /** Deletes the saved consoles of past test boots (never while a trial runs). Returns the number of files removed, -1 when busy. */
    public int clearTrialLogs(String actor, String ip) {
        if (trialRunning.get()) {
            return -1;
        }
        int n = 0;
        Path logs = dir.resolve("trials");
        if (Files.isDirectory(logs)) {
            try (java.util.stream.Stream<Path> list = Files.list(logs)) {
                for (Path f : list.toList()) {
                    if (Files.isRegularFile(f) && f.getFileName().toString().endsWith(".log")) {
                        try {
                            Files.delete(f);
                            n++;
                        } catch (IOException ignored) {
                            // try again next time
                        }
                    }
                }
            } catch (IOException ignored) {
                // nothing to list
            }
        }
        host.audit("PLUGIN_UPDATE_LOGS_CLEARED", "files=" + n, actor, ip);
        return n;
    }

    /**
     * Deletes downloaded update jars that no update needs any more. Downloads of a passed test, an armed rollout or a running
     * trial are kept (the swap needs them); a failed test loses its staged jar (an override then needs a new test). The
     * rollback archive is never touched here. Returns the number of folders removed, -1 while a trial runs.
     */
    public int clearStaging(String actor, String ip) {
        if (trialRunning.get()) {
            return -1;
        }
        Set<String> keep = new HashSet<>();
        for (UpdateJob j : store.list()) {
            if (j.state() == State.TRIAL_RUNNING || j.state() == State.TRIAL_PASSED || j.state() == State.APPLY_ARMED) {
                keep.add(j.id());
            }
        }
        int n = 0;
        Path staging = dir.resolve("staging");
        if (Files.isDirectory(staging)) {
            try (java.util.stream.Stream<Path> list = Files.list(staging)) {
                for (Path f : list.toList()) {
                    if (!keep.contains(f.getFileName().toString())) {
                        deleteQuietly(f);
                        n++;
                    }
                }
            } catch (IOException ignored) {
                // nothing to list
            }
        }
        host.audit("PLUGIN_UPDATE_DOWNLOADS_CLEARED", "folders=" + n + " kept=" + keep.size(), actor, ip);
        return n;
    }

    private static void deleteQuietly(Path path) {
        try {
            UpdateArchive.deleteTree(path);
        } catch (IOException ignored) {
            // leftover staging is removed with the next purge
        }
    }

    // ================================================================================================ start and watch

    public WatchPolicy policy() {
        return WatchPolicy.standard(UpdateSettings.read(host).watchMinutes());
    }

    /** Called once when the module starts with the server: begins watches, resolves leftovers, announces rollbacks. */
    public void onServerStart() {
        WatchPolicy policy = policy();
        for (UpdateJob job : store.list()) {
            try {
                switch (job.state()) {
                    case APPLY_ARMED -> {
                        if (job.swapDone()) {
                            job.serverStarted(now(), policy, job.baselineTps());
                            host.audit("PLUGIN_UPDATE_WATCH_STARTED", "plugin=" + job.plugin() + " version=" + job.newVersion() + " minutes=" + policy.watchMillis() / 60_000L, "", null);
                        }
                    }
                    case WATCHING -> {
                        Decision d = job.serverStarted(now(), policy, job.baselineTps());
                        if (d.verdict() == Verdict.ROLLBACK) {
                            autoRollback(job, d.reason());
                        }
                    }
                    case TRIAL_RUNNING -> job.trialFinished(now(), false, trialAvailable() ? "The trial was interrupted by a server restart." : "The installation was interrupted by a server restart.", List.of(), List.of());
                    case ROLLED_BACK -> {
                        if (store.firstAnnouncement(job.id() + ":rolledback")) {
                            host.notifyStaff(dash.web.Words.pick("Plugin update rolled back", "Mod update rolled back"), job.plugin() + " is back on " + job.oldVersion() + ". Reason: "
                                    + (job.rollbackReason().isBlank() ? "rollback" : job.rollbackReason()), job.rollbackKind().equals("AUTO")
                                    ? FeatureHost.Severity.CRITICAL : FeatureHost.Severity.WARNING);
                        }
                    }
                    default -> {
                    }
                }
            } catch (RuntimeException ex) {
                host.warn("Plugin update state of " + job.plugin() + " could not be resumed", ex);
            }
        }
        safeSave();
    }

    /** One tick of the background job: the watch, the scheduled check, the optional auto-apply, the archive retention. */
    public void tick() {
        UpdateBackend backend = backend();
        if (backend == null) {
            return;
        }
        UpdateSettings settings = UpdateSettings.read(host);
        WatchPolicy policy = WatchPolicy.standard(settings.watchMinutes());
        watch(backend, policy);
        if (settings.checkIntervalHours() > 0 && now() - store.lastCheckAt() >= settings.checkIntervalHours() * 3_600_000L && now() - lastCheckTry >= 600_000L) {
            lastCheckTry = now();
            Discovery d = discover("auto", null, true);
            if (settings.autoApplyPatch() && backend.trialAvailable() && UpdateSettings.inWindow(settings.window(), now(), ZoneId.systemDefault()) && d != null) {
                autoTrial(d);
            }
        }
        if (settings.autoApplyPatch() && backend.trialAvailable()) {
            autoApply(settings);
        }
        if (now() - lastPurge > 3_600_000L) {
            lastPurge = now();
            purge(settings);
        }
    }

    private volatile long lastCheckTry;

    private void watch(UpdateBackend backend, WatchPolicy policy) {
        List<UpdateJob> watching = new ArrayList<>();
        for (UpdateJob j : store.list()) {
            if (j.state() == State.WATCHING) {
                watching.add(j);
            }
        }
        if (watching.isEmpty()) {
            return;
        }
        List<ConsoleLine> lines = backend.console(0).lines();
        for (ConsoleLine l : lines) {
            if (l.text().contains("Stopping the server") || l.text().contains("Stopping server")) {
                return; // the stop is under way: plugins are switched off on purpose
            }
        }
        double tps = backend.tps();
        for (UpdateJob job : watching) {
            try {
                LogAnalyzer.Report report = LogAnalyzer.analyze(lines, new LogAnalyzer.PluginRef(job.plugin(), job.newFile(), ""), Integer.MAX_VALUE);
                Decision d = job.observe(new UpdateJob.Observation(now(), backend.isPluginEnabled(job.plugin()), report.errorRecords(), tps), policy);
                if (d.verdict() == Verdict.CONFIRM) {
                    job.confirm(now());
                    host.audit("PLUGIN_UPDATE_CONFIRMED", "plugin=" + job.plugin() + " version=" + job.newVersion(), "", null);
                    host.notifyStaff(dash.web.Words.pick("Plugin update confirmed", "Mod update confirmed"), job.plugin() + " " + job.newVersion() + " ran cleanly for the whole watch. "
                            + "The old version stays archived for one-click rollback.", FeatureHost.Severity.INFO);
                    try {
                        deleteQuietly(stagingDir(job));
                    } finally {
                        safeSave();
                    }
                } else if (d.verdict() == Verdict.ROLLBACK) {
                    autoRollback(job, d.reason());
                    safeSave();
                }
            } catch (RuntimeException ex) {
                host.warn("The watch of " + job.plugin() + " failed", ex);
            }
        }
    }

    private void autoRollback(UpdateJob job, String reason) {
        job.armRollback(now(), true, reason);
        host.audit("PLUGIN_UPDATE_ROLLBACK_AUTO", "plugin=" + job.plugin() + " from=" + job.newVersion() + " to=" + job.oldVersion() + " reason=\"" + reason + "\"", "", null);
        host.notifyStaff(dash.web.Words.pick("Plugin update is being rolled back", "Mod update is being rolled back"), job.plugin() + " " + job.newVersion() + " failed its watch: " + reason
                + " The old version " + job.oldVersion() + " is restored and the server restarts.", FeatureHost.Severity.CRITICAL);
        restart("Automatic rollback of " + job.plugin(), "update-manager", true);
    }

    private void autoTrial(Discovery d) {
        List<String> names = new ArrayList<>();
        for (Row r : d.rows()) {
            if (r.status() == Status.UPDATE && r.patchUpdate() && r.compatible() && !r.denied()
                    && store.list().stream().noneMatch(j -> j.plugin().equalsIgnoreCase(r.plugin().name()) && !j.state().finished() && j.state() != State.TRIAL_PASSED)) {
                names.add(r.plugin().name());
            }
        }
        if (!names.isEmpty()) {
            StartResult res = startTrial(names, "auto", null);
            if (!res.ok()) {
                host.audit("PLUGIN_UPDATE_AUTO_SKIPPED", "reason=\"" + res.message() + "\"", "auto", null);
            }
        }
    }

    private void autoApply(UpdateSettings settings) {
        if (!UpdateSettings.inWindow(settings.window(), now(), ZoneId.systemDefault())) {
            return;
        }
        for (UpdateJob job : store.list()) {
            if (job.state() == State.TRIAL_PASSED && "auto".equals(job.createdBy()) && !settings.denied(job.plugin())
                    && VersionOrder.isPatchUpdate(job.oldVersion(), job.newVersion()) && "release".equals(job.versionType())) {
                UpdateBackend backend = backend();
                boolean quiet = backend != null && backend.onlinePlayers() == 0;
                Outcome o = apply(job.id(), false, "", "auto", null, quiet);
                host.audit("PLUGIN_UPDATE_AUTO_APPLY", "plugin=" + job.plugin() + " ok=" + o.ok() + " restart=" + quiet, "auto", null);
            }
        }
    }

    private void purge(UpdateSettings settings) {
        Set<String> keep = new HashSet<>();
        for (UpdateJob j : store.list()) {
            if (!j.archiveId().isEmpty() && (j.state() == State.APPLY_ARMED || j.state() == State.WATCHING || j.state() == State.ROLLBACK_ARMED)) {
                keep.add(j.archiveId());
            }
        }
        List<String> removed = archive.purge(now(), settings.retentionDays(), keep);
        if (!removed.isEmpty()) {
            host.audit("PLUGIN_UPDATE_ARCHIVE_PURGED", "entries=" + removed.size() + " retention_days=" + settings.retentionDays(), "", null);
        }
        long cutoff = now() - 24L * 3_600_000L;
        for (UpdateJob j : store.list()) {
            if (j.state() == State.TRIAL_FAILED && j.updatedAt() < cutoff) {
                deleteQuietly(stagingDir(j));
            }
        }
    }

    /** True while a rollout or rollback waits for the stop that swaps the jar. */
    public boolean hasPending() {
        for (UpdateJob j : store.list()) {
            if ((j.state() == State.APPLY_ARMED && !j.swapDone()) || (j.state() == State.ROLLBACK_ARMED && !j.rollbackDone())) {
                return true;
            }
        }
        return false;
    }

    /** Whether the archive of this job still exists (the page shows the rollback button only then). */
    public boolean rollbackAvailable(UpdateJob job) {
        return job.canRollback() && !job.archiveId().isEmpty() && archive.entry(job.archiveId()).map(UpdateArchive.Entry::hasJar).orElse(false);
    }

    private void persist() {
        store.save();
    }

    private void safeSave() {
        try {
            store.save();
        } catch (RuntimeException ex) {
            host.warn("The update state could not be saved", ex);
        }
    }

    /** At most {@code max} calls per window; thread-safe. */
    static final class Limiter {
        private final int max;
        private final long windowMillis;
        private final LongSupplier clock;
        private final ArrayDeque<Long> hits = new ArrayDeque<>();

        Limiter(int max, long windowMillis, LongSupplier clock) {
            this.max = max;
            this.windowMillis = windowMillis;
            this.clock = clock;
        }

        synchronized boolean allow() {
            long now = clock.getAsLong();
            while (!hits.isEmpty() && now - hits.peekFirst() >= windowMillis) {
                hits.pollFirst();
            }
            if (hits.size() >= max) {
                return false;
            }
            hits.addLast(now);
            return true;
        }
    }
}
