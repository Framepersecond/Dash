package dash.lag;

import dash.feature.FeatureHost;
import dash.mcp.McpJson;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.security.SecureRandom;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.Executor;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.LongSupplier;
import java.util.function.Supplier;

/**
 * The engine of the lag detective (platform free; collector, clock and executor are injected): runs a diagnosis (collect
 * the server's facts, take a short spark profile when spark is there, rank), keeps the last {@value #HISTORY} diagnoses in
 * a file, and optionally starts one by itself when TPS or MSPT stay bad for a while (off by default, with a cool-down).
 * It never changes anything on the server: the result is evidence and advice.
 */
public final class LagDetective {
    public static final int HISTORY = 20;
    public static final String KEY_AUTO = "features.lag-detective.auto.enabled";
    public static final String KEY_TPS = "features.lag-detective.auto.tps-below";
    public static final String KEY_MSPT = "features.lag-detective.auto.mspt-above";
    public static final String KEY_COOLDOWN = "features.lag-detective.auto.cooldown-minutes";
    public static final String KEY_SAMPLES = "features.lag-detective.auto.samples";
    public static final String KEY_SECONDS = "features.lag-detective.profile-seconds";
    public static final String KEY_SPARK = "features.lag-detective.use-spark";
    private static final SecureRandom RANDOM = new SecureRandom();

    public record Settings(boolean auto, double tpsBelow, double msptAbove, int cooldownMinutes, int samples, int profileSeconds, boolean useSpark) {
    }

    public record Result(boolean ok, String message) {
    }

    /** A diagnosis that is running right now. */
    public record Progress(String step, long startedAt, String trigger) {
    }

    private final FeatureHost host;
    private final Supplier<LagCollector> collector;
    private final LongSupplier clock;
    private final Executor executor;
    private final Path historyFile;
    private final AtomicBoolean running = new AtomicBoolean();
    private final List<LagDiagnosis> history = new ArrayList<>();
    private volatile Progress progress;
    private int badSamples;
    private long lastSampleTime;
    private long lastAuto;

    public LagDetective(FeatureHost host, Supplier<LagCollector> collector, LongSupplier clock, Executor executor, Path dir) {
        this.host = host;
        this.collector = collector;
        this.clock = clock;
        this.executor = executor;
        this.historyFile = dir.resolve("history.json");
        loadHistory();
    }

    public Settings settings() {
        return new Settings(host.configBoolean(KEY_AUTO, false), Math.max(1, Math.min(20, host.configLong(KEY_TPS, 15))),
                Math.max(20, Math.min(1000, host.configLong(KEY_MSPT, 50))), (int) Math.max(1, Math.min(1440, host.configLong(KEY_COOLDOWN, 30))),
                (int) Math.max(1, Math.min(60, host.configLong(KEY_SAMPLES, 3))), (int) Math.max(5, Math.min(60, host.configLong(KEY_SECONDS, 15))),
                host.configBoolean(KEY_SPARK, true));
    }

    // ------------------------------------------------------------------ running

    public boolean running() {
        return running.get();
    }

    public Progress progress() {
        return running.get() ? progress : null;
    }

    /** Starts a diagnosis in the background; one at a time. {@code trigger}: manual, api, mcp or auto. */
    public Result start(String trigger, String actor) {
        if (collector.get() == null) {
            return new Result(false, "The lag detective is not available on this server.");
        }
        if (!running.compareAndSet(false, true)) {
            return new Result(false, "A diagnosis is already running.");
        }
        progress = new Progress("Starting", clock.getAsLong(), trigger);
        host.audit("LAG_DIAGNOSIS_STARTED", "trigger=" + trigger, actor);
        try {
            executor.execute(() -> runLocked(trigger, actor));
        } catch (RuntimeException ex) {
            running.set(false);
            return new Result(false, "The diagnosis could not be started.");
        }
        return new Result(true, "The diagnosis is running. It takes about " + (settings().useSpark() ? settings().profileSeconds() + 10 : 5) + " seconds.");
    }

    /** Runs a diagnosis on the calling thread (tests, and the worker). Returns null when one is already running or nothing is installed. */
    public LagDiagnosis runNow(String trigger, String actor) {
        if (collector.get() == null || !running.compareAndSet(false, true)) {
            return null;
        }
        progress = new Progress("Starting", clock.getAsLong(), trigger);
        return runLocked(trigger, actor);
    }

    private LagDiagnosis runLocked(String trigger, String actor) {
        try {
            LagCollector c = collector.get();
            if (c == null) {
                return null;
            }
            Settings s = settings();
            progress = new Progress("Collecting facts from the server", progress.startedAt(), trigger);
            LagEvidence evidence = c.collect(trigger).withTrigger(trigger);
            LagEvidence.SparkStatus spark;
            if (!c.sparkInstalled()) {
                spark = LagEvidence.SparkStatus.absent();
            } else if (!s.useSpark()) {
                spark = LagEvidence.SparkStatus.failed("Profiling with spark is switched off in the settings.");
            } else {
                progress = new Progress("Profiling the server thread for " + s.profileSeconds() + " seconds (spark)", progress.startedAt(), trigger);
                spark = profile(c, s.profileSeconds());
            }
            progress = new Progress("Ranking the suspects", progress.startedAt(), trigger);
            long now = clock.getAsLong();
            LagDiagnosis diagnosis = LagRanker.rank(evidence.withSpark(spark), newId(now), now);
            synchronized (history) {
                history.add(0, diagnosis);
                while (history.size() > HISTORY) {
                    history.remove(history.size() - 1);
                }
                saveHistory();
            }
            host.audit("LAG_DIAGNOSIS", "id=" + diagnosis.id() + " trigger=" + trigger + " severity=" + diagnosis.severity() + " spark=" + diagnosis.sparkUsed()
                    + " top=" + (diagnosis.suspects().isEmpty() ? "none" : diagnosis.suspects().get(0).kind() + ":" + diagnosis.suspects().get(0).name()), actor);
            if ("auto".equals(trigger)) {
                host.notifyStaff("Lag detective ran by itself", diagnosis.headline(), LagDiagnosis.CRITICAL.equals(diagnosis.severity())
                        ? FeatureHost.Severity.WARNING : FeatureHost.Severity.INFO);
            }
            return diagnosis;
        } catch (RuntimeException ex) {
            host.warn("The lag diagnosis failed", ex);
            host.audit("LAG_DIAGNOSIS_FAILED", "trigger=" + trigger, actor);
            return null;
        } finally {
            progress = null;
            running.set(false);
        }
    }

    private LagEvidence.SparkStatus profile(LagCollector c, int seconds) {
        try {
            LagCollector.SparkRun run = c.profile(seconds);
            if (run == null || !run.ok() || run.data() == null) {
                return LagEvidence.SparkStatus.failed(run == null ? "spark did not answer." : run.note().isBlank() ? "spark did not produce a profile." : run.note());
            }
            return LagEvidence.SparkStatus.done(SparkProfileParser.parse(run.data()));
        } catch (IllegalArgumentException ex) {
            return LagEvidence.SparkStatus.failed("The profile could not be read (" + ex.getMessage() + ")");
        } catch (RuntimeException ex) {
            host.warn("The spark profile failed", ex);
            return LagEvidence.SparkStatus.failed("The profile failed unexpectedly.");
        }
    }

    // ------------------------------------------------------------------ automatic trigger

    /** Called about every ten seconds; starts a diagnosis when the server stayed slow and the cool-down is over. */
    public void autoCheck() {
        Settings s = settings();
        if (!s.auto() || running.get()) {
            badSamples = 0;
            return;
        }
        LagCollector c = collector.get();
        if (c == null) {
            return;
        }
        Optional<LagEvidence.TpsPoint> point = c.current();
        if (point.isEmpty()) {
            return;
        }
        if (point.get().time() == lastSampleTime) {
            return;
        }
        lastSampleTime = point.get().time();
        boolean bad = point.get().tps() > 0 && (point.get().tps() < s.tpsBelow() || point.get().mspt() > s.msptAbove());
        badSamples = bad ? badSamples + 1 : 0;
        long now = clock.getAsLong();
        if (badSamples >= s.samples() && (lastAuto == 0 || now - lastAuto >= s.cooldownMinutes() * 60_000L)) {
            badSamples = 0;
            lastAuto = now;
            start("auto", "lag-detective");
        }
    }

    // ------------------------------------------------------------------ history

    public Optional<LagDiagnosis> latest() {
        synchronized (history) {
            return history.isEmpty() ? Optional.empty() : Optional.of(history.get(0));
        }
    }

    public List<LagDiagnosis> history() {
        synchronized (history) {
            return List.copyOf(history);
        }
    }

    public Optional<LagDiagnosis> byId(String id) {
        synchronized (history) {
            return history.stream().filter(d -> d.id().equals(id)).findFirst();
        }
    }

    private static String newId(long now) {
        return Long.toString(now, 36) + Integer.toString(RANDOM.nextInt(36 * 36 * 36), 36);
    }

    private void loadHistory() {
        try {
            if (!Files.isRegularFile(historyFile)) {
                return;
            }
            Object parsed = McpJson.parse(Files.readString(historyFile, StandardCharsets.UTF_8));
            List<Object> list = McpJson.asArray(parsed);
            if (list == null) {
                return;
            }
            for (Object o : list) {
                Map<String, Object> map = McpJson.asObject(o);
                LagDiagnosis d = map == null ? null : LagDiagnosis.fromMap(map);
                if (d != null && history.size() < HISTORY) {
                    history.add(d);
                }
            }
        } catch (IOException | RuntimeException ex) {
            history.clear();
        }
    }

    private void saveHistory() {
        List<Object> list = new ArrayList<>();
        for (LagDiagnosis d : history) {
            list.add(d.toMap());
        }
        try {
            Files.createDirectories(historyFile.getParent());
            Path temp = historyFile.resolveSibling("history.json.tmp");
            Files.writeString(temp, McpJson.write(list), StandardCharsets.UTF_8);
            try {
                Files.move(temp, historyFile, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
            } catch (AtomicMoveNotSupportedException ex) {
                Files.move(temp, historyFile, StandardCopyOption.REPLACE_EXISTING);
            }
        } catch (IOException ex) {
            host.warn("The lag diagnosis history could not be saved", ex);
        }
    }

    /** The running engine for the MCP tool, the Intelligence page and other read-only users; null while the module is not running. */
    public static final class Holder {
        private static volatile LagDetective installed;

        private Holder() {
        }

        public static void install(LagDetective engine) {
            installed = engine;
        }

        public static void uninstall(LagDetective engine) {
            if (installed == engine) {
                installed = null;
            }
        }

        public static LagDetective current() {
            return installed;
        }
    }
}
