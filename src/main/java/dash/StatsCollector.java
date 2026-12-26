package dash;

import dash.graphs.GraphEvents;
import dash.graphs.GraphHistory;
import dash.graphs.GraphPoint;
import dash.graphs.GraphView;
import dash.graphs.JvmProbe;
import dash.graphs.SessionCounter;
import org.bukkit.Bukkit;
import org.bukkit.World;
import org.bukkit.plugin.java.JavaPlugin;
import org.bukkit.scheduler.BukkitTask;

import java.util.LinkedList;
import java.util.List;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

public class StatsCollector {

    private static final int SAMPLE_INTERVAL_TICKS = 200;
    private static final int PERSIST_EVERY_SAMPLES = 60; // every 10 minutes at one sample per 10 s
    private static final long EVENT_CACHE_MS = 20_000L;

    private final JavaPlugin plugin;
    private final String dashVersion;
    private final GraphHistory history = new GraphHistory();
    private final GraphEvents events;
    private BukkitTask task;
    private int samplesSincePersist = 0;
    private long lastSampleAt = 0;
    private boolean playersFilled = false;
    // the counts of the last sample that reached the server thread: a hanging server must not look like an empty one
    private volatile int[] lastCounts = {0, 0, 0, -1};
    private List<GraphEvents.Event> cachedEvents = List.of();
    private boolean cachedNames;
    private long cachedEventsAt = 0;

    public StatsCollector(JavaPlugin plugin) {
        this.plugin = plugin;
        this.dashVersion = plugin.getDescription() != null ? plugin.getDescription().getVersion() : "unknown";
        this.events = new GraphEvents(plugin.getDataFolder().toPath().resolve("graph-events.json"));
    }

    public void start() {
        loadPersisted();
        events.started(System.currentTimeMillis(), JvmProbe.startedAt());
        task = Bukkit.getScheduler().runTaskTimerAsynchronously(plugin, this::collectSample, SAMPLE_INTERVAL_TICKS,
                SAMPLE_INTERVAL_TICKS);
    }

    public void stop() {
        if (task != null) {
            task.cancel();
        }
        persist();
        events.stopped(System.currentTimeMillis(), JvmProbe.startedAt());
    }

    private java.nio.file.Path persistFile() {
        return plugin.getDataFolder().toPath().resolve("server-graphs.json");
    }

    /** Reads the history written by {@link #persist()} so the graphs survive a restart. */
    private void loadPersisted() {
        java.nio.file.Path file = persistFile();
        try {
            if (!java.nio.file.Files.isRegularFile(file) || java.nio.file.Files.size(file) > 16L * 1024L * 1024L) {
                return;
            }
            history.restore(GraphHistory.fromFile(
                    java.nio.file.Files.readString(file, java.nio.charset.StandardCharsets.UTF_8), System.currentTimeMillis()));
        } catch (Exception ex) {
            plugin.getLogger().warning("Graph history could not be restored: " + ex.getMessage());
        }
    }

    /** Writes a down-sampled copy of the history (temp file, then atomic move). */
    private synchronized void persist() {
        try {
            GraphEvents.writeAtomically(persistFile(), history.toFile(System.currentTimeMillis(), dashVersion));
        } catch (Exception ex) {
            plugin.getLogger().warning("Graph history could not be saved: " + ex.getMessage());
        }
    }

    /** History of an older Dash has no player counts; the recorded sessions know them. Runs once, off the game thread. */
    private void fillPlayersOnce() {
        if (playersFilled) {
            return;
        }
        playersFilled = true;
        try {
            if (Dash.getPlayerDataManager() != null) {
                history.fillPlayers(SessionCounter.of(
                        Dash.getPlayerDataManager().sessionSpans(System.currentTimeMillis() - GraphHistory.KEEP), System.currentTimeMillis()));
            }
        } catch (RuntimeException ex) {
            plugin.getLogger().fine("Player counts of older graph samples stay unknown: " + ex.getMessage());
        }
    }

    /**
     * Everything that happened in the recorded week, for the time axis. {@code withNames}: the viewer may read the audit log, so
     * the names of changed plugins and settings are included.
     */
    public synchronized List<GraphEvents.Event> events(boolean withNames) {
        long now = System.currentTimeMillis();
        if (now - cachedEventsAt < EVENT_CACHE_MS && cachedNames == withNames) {
            return cachedEvents;
        }
        long from = now - GraphHistory.KEEP;
        List<GraphEvents.Event> out = new java.util.ArrayList<>(events.since(from));
        if (Dash.getBackupManager() != null) {
            Dash.getBackupManager().listBackups().stream().filter(b -> b.timestamp() >= from)
                    .forEach(b -> out.add(new GraphEvents.Event(b.timestamp(), GraphEvents.Kind.BACKUP, "")));
        }
        if (Dash.getAuditDataManager() != null) {
            Dash.getAuditDataManager().entriesSince(from, GraphEvents.auditActions(), 400).forEach(a -> {
                GraphEvents.Event e = GraphEvents.fromAudit(a.timestamp(), a.action(), a.details(), withNames);
                if (e != null) {
                    out.add(e);
                }
            });
        }
        cachedEvents = GraphEvents.tidy(out);
        cachedNames = withNames;
        cachedEventsAt = now;
        return cachedEvents;
    }

    /** Everything the graphs page draws for one range, see {@link GraphView}. */
    public String viewJson(String range, boolean withNames) {
        return GraphView.build(history.all(), events(withNames), range, System.currentTimeMillis()).toString();
    }

    private void collectSample() {
        fillPlayersOnce();
        double tps = 20.0;
        double mspt = 0.0;

        try {
            double[] tpsArray = Compat.tps();
            if (tpsArray != null && tpsArray.length > 0) {
                tps = Math.min(tpsArray[0], 20.0);
            }
        } catch (Throwable ignored) {
        }

        try {
            mspt = Compat.mspt();
        } catch (Throwable ignored) {
            mspt = tps > 0 ? 1000.0 / tps : 50.0;
        }

        long maxMem = Runtime.getRuntime().maxMemory() / 1024 / 1024;
        long totalMem = Runtime.getRuntime().totalMemory() / 1024 / 1024;
        long freeMem = Runtime.getRuntime().freeMemory() / 1024 / 1024;
        long usedMem = totalMem - freeMem;

        int[] counts = countsOnServerThread();
        long now = System.currentTimeMillis();
        // the timer runs in ticks: while the server lags one sample covers more than ten seconds
        int seconds = lastSampleAt == 0 ? GraphPoint.RAW_SECONDS
                : (int) Math.max(1, Math.min(GraphHistory.MAX_SAMPLE_SECONDS, Math.round((now - lastSampleAt) / 1000.0)));
        lastSampleAt = now;

        history.add(GraphPoint.sample(now, seconds, tps, mspt, Compat.msptP95(), usedMem, JvmProbe.ramAfterGc(), maxMem,
                JvmProbe.cpu(), JvmProbe.cpuOwn(), counts[3], counts[0], counts[1], counts[2]));
        if (++samplesSincePersist >= PERSIST_EVERY_SAMPLES) {
            samplesSincePersist = 0;
            persist();
        }
    }

    public List<StatsSample> getHistory() {
        List<StatsSample> out = new LinkedList<>();
        for (GraphPoint p : history.all()) {
            out.add(new StatsSample(p, dashVersion));
        }
        return out;
    }

    public StatsSample getLatest() {
        GraphPoint last = history.latest();
        if (last == null) {
            return new StatsSample(System.currentTimeMillis(), 20.0, 0, 0, 0, 0.0, 0, 0, 0, dashVersion);
        }
        return new StatsSample(last, dashVersion);
    }

    /** Loaded chunks of the three dimensions and the number of players; the last known values when the server does not answer. */
    private int[] countsOnServerThread() {
        if (!Bukkit.isPrimaryThread()) {
            try {
                Future<int[]> future = Bukkit.getScheduler().callSyncMethod(plugin, this::counts);
                lastCounts = future.get(750, TimeUnit.MILLISECONDS);
            } catch (Exception ignored) {
                // keep the last counts
            }
            return lastCounts;
        }
        return counts();
    }

    private int[] counts() {
        int[] chunks = collectWorldChunks();
        return new int[] { chunks[0], chunks[1], chunks[2], Bukkit.getOnlinePlayers().size() };
    }

    private int[] collectWorldChunks() {
        int overworldChunks = 0;
        int netherChunks = 0;
        int endChunks = 0;

        try {
            for (World world : Bukkit.getWorlds()) {
                int chunks = world.getLoadedChunks().length;
                switch (world.getEnvironment()) {
                    case NORMAL:
                        overworldChunks += chunks;
                        break;
                    case NETHER:
                        netherChunks += chunks;
                        break;
                    case THE_END:
                        endChunks += chunks;
                        break;
                }
            }
        } catch (Throwable ignored) {
        }
        return new int[] { overworldChunks, netherChunks, endChunks };
    }

    public String getHistoryJson() {
        return getHistoryJson(System.currentTimeMillis() - TimeUnit.HOURS.toMillis(1), 600);
    }

    /**
     * Each output point stands for one or more samples and keeps the worst values of the group (lowest TPS, highest MSPT/RAM/CPU), so
     * a short lag spike is not thinned away on the longer ranges.
     */
    public String getHistoryJson(long sinceEpochMillis, int maxPoints) {
        StringBuilder json = new StringBuilder("[");
        for (GraphPoint point : GraphHistory.thin(history.since(sinceEpochMillis), Math.max(1, Math.min(maxPoints, 2_000)))) {
            if (json.length() > 1)
                json.append(",");
            json.append(point.toJson(dashVersion));
        }
        return json.append("]").toString();
    }

    /** One sample as the rest of the panel reads it: a {@link GraphPoint} plus the version of Dash. */
    public static class StatsSample extends GraphPoint {
        public final String dashVersion;

        public StatsSample(long timestamp, double tps, double mspt, long ramUsed, long ramMax, double cpuUsage,
                int overworldChunks, int netherChunks, int endChunks, String dashVersion) {
            this(GraphPoint.sample(timestamp, GraphPoint.RAW_SECONDS, tps, mspt, -1, ramUsed, -1, ramMax, cpuUsage, -1, -1,
                    overworldChunks, netherChunks, endChunks), dashVersion);
        }

        StatsSample(GraphPoint point, String dashVersion) {
            super(point);
            this.dashVersion = dashVersion == null ? "unknown" : dashVersion;
        }

        public String toJson() {
            return toJson(dashVersion);
        }
    }
}
