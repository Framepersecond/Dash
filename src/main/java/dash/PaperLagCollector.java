package dash;

import dash.lag.LagCollector;
import dash.lag.LagEvidence;
import org.bukkit.Bukkit;
import org.bukkit.World;
import org.bukkit.entity.Entity;
import org.bukkit.event.HandlerList;
import org.bukkit.plugin.Plugin;
import org.bukkit.plugin.RegisteredListener;
import org.bukkit.scheduler.BukkitTask;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.Callable;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.stream.Stream;

/**
 * Paper adapter of the lag detective: reads the worlds, chunks, entities, scheduler and listeners on the server thread (one
 * short pass, entity scan capped), and runs the bundled or installed spark profiler through its console command, then reads
 * the saved {@code .sparkprofile} file. Nothing here changes the server; the spark command only profiles.
 */
final class PaperLagCollector implements LagCollector {
    private static final int ENTITY_SCAN_CAP = 60_000;
    private static final int HISTORY_POINTS = 30;
    private static final long SYNC_TIMEOUT_SECONDS = 15;
    private static final long MAX_PROFILE_BYTES = 64L * 1024 * 1024;
    /** Events that fire very often; the number of listeners per plugin on them is a (weak) hint without a profile. */
    private static final List<String> HOT_EVENTS = List.of(
            "org.bukkit.event.player.PlayerMoveEvent", "io.papermc.paper.event.entity.EntityMoveEvent", "org.bukkit.event.block.BlockPhysicsEvent",
            "org.bukkit.event.entity.EntitySpawnEvent", "org.bukkit.event.entity.CreatureSpawnEvent", "org.bukkit.event.world.ChunkLoadEvent",
            "org.bukkit.event.block.BlockRedstoneEvent", "org.bukkit.event.entity.EntityDamageEvent", "org.bukkit.event.inventory.InventoryMoveItemEvent",
            "org.bukkit.event.block.BlockFromToEvent");

    private final dash.Dash plugin;

    PaperLagCollector(dash.Dash plugin) {
        this.plugin = plugin;
    }

    // ------------------------------------------------------------------ facts

    @Override
    public LagEvidence collect(String trigger) {
        List<LagEvidence.TpsPoint> history = history();
        Facts facts;
        try {
            facts = sync(this::serverFacts);
        } catch (RuntimeException ex) {
            plugin.getLogger().log(java.util.logging.Level.WARNING, "Lag detective: the server thread could not be read", ex);
            facts = new Facts(List.of(), List.of(), List.of(), List.of());
        }
        return new LagEvidence(System.currentTimeMillis(), trigger, Bukkit.getName() + " " + Bukkit.getMinecraftVersion(), Bukkit.getOnlinePlayers().size(),
                history, facts.worlds, facts.chunks, facts.types, tasks(), listeners(), LagEvidence.SparkStatus.absent());
    }

    private record Facts(List<LagEvidence.WorldStat> worlds, List<LagEvidence.ChunkStat> chunks, List<LagEvidence.TypeCount> types,
            List<String> notes) {
    }

    private List<LagEvidence.TpsPoint> history() {
        List<LagEvidence.TpsPoint> out = new ArrayList<>();
        StatsCollector stats = Dash.getStatsCollector();
        if (stats == null) {
            return out;
        }
        List<StatsCollector.StatsSample> samples = stats.getHistory();
        for (int i = Math.max(0, samples.size() - HISTORY_POINTS); i < samples.size(); i++) {
            StatsCollector.StatsSample s = samples.get(i);
            out.add(new LagEvidence.TpsPoint(s.timestamp, s.tps, s.mspt, s.ramMax > 0 ? s.ramUsed * 100.0 / s.ramMax : 0));
        }
        return out;
    }

    private <T> T sync(Callable<T> task) {
        if (Bukkit.isPrimaryThread()) {
            try {
                return task.call();
            } catch (Exception ex) {
                throw new IllegalStateException(ex);
            }
        }
        Future<T> future = Bukkit.getScheduler().callSyncMethod(plugin, task);
        try {
            return future.get(SYNC_TIMEOUT_SECONDS, TimeUnit.SECONDS);
        } catch (InterruptedException ex) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException(ex);
        } catch (ExecutionException | TimeoutException ex) {
            future.cancel(false);
            throw new IllegalStateException(ex);
        }
    }

    /** Runs on the server thread. */
    private Facts serverFacts() {
        List<LagEvidence.WorldStat> worlds = new ArrayList<>();
        Map<Long, Integer> chunkCounts = new HashMap<>();
        Map<Long, String> chunkWorld = new HashMap<>();
        Map<Long, Map<String, Integer>> chunkTypes = new HashMap<>();
        Map<String, Integer> types = new HashMap<>();
        int scanned = 0;
        int worldIndex = 0;
        for (World world : Bukkit.getWorlds()) {
            List<Entity> entities = world.getEntities();
            int living = 0;
            for (Entity entity : entities) {
                if (entity instanceof org.bukkit.entity.LivingEntity) {
                    living++;
                }
                if (scanned++ >= ENTITY_SCAN_CAP) {
                    continue;
                }
                String type = entity.getType().name();
                types.merge(type, 1, Integer::sum);
                int cx = entity.getLocation().getBlockX() >> 4;
                int cz = entity.getLocation().getBlockZ() >> 4;
                long key = ((long) worldIndex << 56) ^ (((long) cx & 0xFFFFFFFL) << 28) ^ ((long) cz & 0xFFFFFFFL);
                chunkCounts.merge(key, 1, Integer::sum);
                chunkWorld.putIfAbsent(key, world.getName() + "|" + cx + "|" + cz);
                chunkTypes.computeIfAbsent(key, k -> new HashMap<>()).merge(type, 1, Integer::sum);
            }
            worlds.add(new LagEvidence.WorldStat(world.getName(), world.getLoadedChunks().length, entities.size(), living, world.getPlayers().size()));
            worldIndex++;
        }
        List<LagEvidence.ChunkStat> chunks = new ArrayList<>();
        chunkCounts.entrySet().stream().sorted(Map.Entry.<Long, Integer>comparingByValue().reversed()).limit(5).forEach(e -> {
            String[] parts = chunkWorld.get(e.getKey()).split("\\|");
            List<LagEvidence.TypeCount> top = new ArrayList<>();
            chunkTypes.get(e.getKey()).entrySet().stream().sorted(Map.Entry.<String, Integer>comparingByValue().reversed()).limit(3)
                    .forEach(t -> top.add(new LagEvidence.TypeCount(t.getKey(), t.getValue())));
            chunks.add(new LagEvidence.ChunkStat(parts[0], Integer.parseInt(parts[1]), Integer.parseInt(parts[2]), e.getValue(), top));
        });
        List<LagEvidence.TypeCount> typeList = new ArrayList<>();
        types.entrySet().stream().sorted(Map.Entry.<String, Integer>comparingByValue().reversed()).limit(8)
                .forEach(t -> typeList.add(new LagEvidence.TypeCount(t.getKey(), t.getValue())));
        return new Facts(worlds, chunks, typeList, List.of());
    }

    private List<LagEvidence.PluginLoad> tasks() {
        Map<String, int[]> counts = new LinkedHashMap<>();
        try {
            for (BukkitTask task : Bukkit.getScheduler().getPendingTasks()) {
                Plugin owner = task.getOwner();
                int[] c = counts.computeIfAbsent(owner == null ? "unknown" : owner.getName(), k -> new int[2]);
                c[task.isSync() ? 0 : 1]++;
            }
        } catch (RuntimeException ex) {
            return List.of();
        }
        List<LagEvidence.PluginLoad> out = new ArrayList<>();
        counts.forEach((plugin, c) -> out.add(new LagEvidence.PluginLoad(plugin, c[0] + c[1], c[0] + " on the server thread, " + c[1] + " asynchronous")));
        out.sort(Comparator.comparingInt(LagEvidence.PluginLoad::count).reversed());
        return out.size() > 12 ? out.subList(0, 12) : out;
    }

    private List<LagEvidence.PluginLoad> listeners() {
        Map<String, Map<String, Integer>> perPlugin = new HashMap<>();
        for (String className : HOT_EVENTS) {
            try {
                Class<?> type = Class.forName(className);
                Object handlers = type.getMethod("getHandlerList").invoke(null);
                for (RegisteredListener listener : ((HandlerList) handlers).getRegisteredListeners()) {
                    perPlugin.computeIfAbsent(listener.getPlugin().getName(), k -> new HashMap<>())
                            .merge(type.getSimpleName(), 1, Integer::sum);
                }
            } catch (ReflectiveOperationException | RuntimeException | LinkageError ex) {
                // this server does not have that event
            }
        }
        List<LagEvidence.PluginLoad> out = new ArrayList<>();
        perPlugin.forEach((name, events) -> {
            int total = events.values().stream().mapToInt(Integer::intValue).sum();
            StringBuilder detail = new StringBuilder();
            events.forEach((event, n) -> detail.append(detail.length() == 0 ? "" : ", ").append(event).append(" x").append(n));
            out.add(new LagEvidence.PluginLoad(name, total, detail.toString()));
        });
        out.sort(Comparator.comparingInt(LagEvidence.PluginLoad::count).reversed());
        return out.size() > 12 ? out.subList(0, 12) : out;
    }

    @Override
    public Optional<LagEvidence.TpsPoint> current() {
        try {
            double[] tps = Bukkit.getTPS();
            double heap = 0;
            Runtime rt = Runtime.getRuntime();
            if (rt.maxMemory() > 0) {
                heap = (rt.totalMemory() - rt.freeMemory()) * 100.0 / rt.maxMemory();
            }
            return Optional.of(new LagEvidence.TpsPoint(System.currentTimeMillis(), Math.min(20.0, tps.length > 0 ? tps[0] : 20.0), Bukkit.getAverageTickTime(), heap));
        } catch (RuntimeException | LinkageError ex) {
            return Optional.empty();
        }
    }

    // ------------------------------------------------------------------ spark

    @Override
    public boolean sparkInstalled() {
        try {
            Plugin spark = Bukkit.getPluginManager().getPlugin("spark");
            if (spark != null && spark.isEnabled()) {
                return true;
            }
            return Bukkit.getCommandMap().getKnownCommands().containsKey("spark");
        } catch (RuntimeException ex) {
            return false;
        }
    }

    @Override
    public SparkRun profile(int seconds) {
        Path sparkDir = plugin.getDataFolder().toPath().toAbsolutePath().getParent().resolve("spark");
        long started = System.currentTimeMillis();
        Map<Path, Long> before = profiles(sparkDir);
        try {
            sync(() -> Bukkit.dispatchCommand(Bukkit.getConsoleSender(), "spark profiler start --timeout " + seconds + " --save-to-file"));
        } catch (RuntimeException ex) {
            return SparkRun.failed("spark could not be started: " + ex.getMessage());
        }
        long deadline = started + (seconds + 45L) * 1000L;
        while (System.currentTimeMillis() < deadline) {
            try {
                Thread.sleep(500);
            } catch (InterruptedException ex) {
                Thread.currentThread().interrupt();
                return SparkRun.failed("The diagnosis was interrupted.");
            }
            if (System.currentTimeMillis() < started + seconds * 1000L) {
                continue;
            }
            Path found = newest(sparkDir, before, started - 2_000L);
            if (found != null) {
                try {
                    long size = Files.size(found);
                    Thread.sleep(800);
                    if (Files.size(found) != size) {
                        continue;
                    }
                    if (size > MAX_PROFILE_BYTES) {
                        return SparkRun.failed("The profile file is too large to read.");
                    }
                    return new SparkRun(true, "", Files.readAllBytes(found));
                } catch (IOException ex) {
                    return SparkRun.failed("The profile file could not be read: " + ex.getMessage());
                } catch (InterruptedException ex) {
                    Thread.currentThread().interrupt();
                    return SparkRun.failed("The diagnosis was interrupted.");
                }
            }
        }
        return SparkRun.failed("spark did not save a profile in time. Another profile may be running (stop it with /spark profiler stop), or spark cannot write to its folder.");
    }

    private static Map<Path, Long> profiles(Path dir) {
        Map<Path, Long> out = new HashMap<>();
        if (!Files.isDirectory(dir)) {
            return out;
        }
        try (Stream<Path> walk = Files.walk(dir, 3)) {
            walk.filter(p -> p.getFileName().toString().endsWith(".sparkprofile")).forEach(p -> {
                try {
                    out.put(p, Files.getLastModifiedTime(p).toMillis());
                } catch (IOException ignored) {
                    // skip
                }
            });
        } catch (IOException ignored) {
            // empty
        }
        return out;
    }

    private static Path newest(Path dir, Map<Path, Long> before, long notBefore) {
        Path best = null;
        long bestTime = 0;
        for (Map.Entry<Path, Long> e : profiles(dir).entrySet()) {
            Long old = before.get(e.getKey());
            if ((old == null || e.getValue() > old) && e.getValue() >= notBefore && e.getValue() >= bestTime) {
                best = e.getKey();
                bestTime = e.getValue();
            }
        }
        return best;
    }
}
