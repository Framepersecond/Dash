package dash.lag;

import java.util.List;

/**
 * Everything the lag detective collected at one moment (platform free). The platform collector fills it with what
 * Bukkit or the loader can tell without a profiler; the profile of spark, when there is one, is added by the engine.
 */
public record LagEvidence(long collectedAt, String trigger, String serverVersion, int players, List<TpsPoint> history, List<WorldStat> worlds,
        List<ChunkStat> hotChunks, List<TypeCount> entityTypes, List<PluginLoad> pluginTasks, List<PluginLoad> listeners, SparkStatus spark) {

    public LagEvidence {
        trigger = trigger == null ? "manual" : trigger;
        serverVersion = serverVersion == null ? "" : serverVersion;
        history = history == null ? List.of() : List.copyOf(history);
        worlds = worlds == null ? List.of() : List.copyOf(worlds);
        hotChunks = hotChunks == null ? List.of() : List.copyOf(hotChunks);
        entityTypes = entityTypes == null ? List.of() : List.copyOf(entityTypes);
        pluginTasks = pluginTasks == null ? List.of() : List.copyOf(pluginTasks);
        listeners = listeners == null ? List.of() : List.copyOf(listeners);
        spark = spark == null ? SparkStatus.absent() : spark;
    }

    /** One performance sample (about one a minute): ticks per second, milliseconds per tick, heap use in percent. */
    public record TpsPoint(long time, double tps, double mspt, double heapPercent) {
    }

    public record WorldStat(String name, int loadedChunks, int entities, int livingEntities, int players) {
    }

    /** A chunk with many entities and what they are. */
    public record ChunkStat(String world, int x, int z, int entities, List<TypeCount> top) {
        public ChunkStat {
            top = top == null ? List.of() : List.copyOf(top);
        }
    }

    public record TypeCount(String type, int count) {
    }

    /** What a plugin has registered: repeating tasks on the server thread, or listeners for hot events. */
    public record PluginLoad(String plugin, int count, String detail) {
        public PluginLoad {
            detail = detail == null ? "" : detail;
        }
    }

    /**
     * Whether spark is there and what came of the profile. {@code installed} false = not available; {@code ran} true = a profile
     * was taken and parsed into {@code profile}; otherwise {@code note} says why not.
     */
    public record SparkStatus(boolean installed, boolean ran, String note, SparkProfile profile) {
        public SparkStatus {
            note = note == null ? "" : note;
        }

        public static SparkStatus absent() {
            return new SparkStatus(false, false, "spark is not installed on this server.", null);
        }

        public static SparkStatus failed(String note) {
            return new SparkStatus(true, false, note, null);
        }

        public static SparkStatus done(SparkProfile profile) {
            return new SparkStatus(true, true, "", profile);
        }
    }

    public LagEvidence withSpark(SparkStatus status) {
        return new LagEvidence(collectedAt, trigger, serverVersion, players, history, worlds, hotChunks, entityTypes, pluginTasks, listeners, status);
    }

    public LagEvidence withTrigger(String newTrigger) {
        return new LagEvidence(collectedAt, newTrigger, serverVersion, players, history, worlds, hotChunks, entityTypes, pluginTasks, listeners, spark);
    }
}
