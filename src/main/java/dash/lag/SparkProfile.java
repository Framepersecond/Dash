package dash.lag;

import java.util.List;

/**
 * The summary of one spark sampler profile of the server thread, reduced to what the lag detective needs (platform
 * free). Times are milliseconds of sampled thread time; percentages are of the <em>busy</em> time (total minus the time
 * the thread spent waiting for the next tick).
 */
public record SparkProfile(long durationMillis, int ticks, String threadName, double totalMillis, double busyMillis,
        List<PluginCost> plugins, List<Category> categories, List<Hotspot> hotspots) {

    public SparkProfile {
        threadName = threadName == null ? "" : threadName;
        plugins = plugins == null ? List.of() : List.copyOf(plugins);
        categories = categories == null ? List.of() : List.copyOf(categories);
        hotspots = hotspots == null ? List.of() : List.copyOf(hotspots);
    }

    /** Time under the outermost frame of a plugin (everything the plugin made the server thread do). */
    public record PluginCost(String plugin, double millis, double percent, List<Hotspot> top) {
        public PluginCost {
            top = top == null ? List.of() : List.copyOf(top);
        }
    }

    /** Own time of server code that no plugin called, grouped (entities, chunks, ...). */
    public record Category(String id, String label, double millis, double percent) {
    }

    /** A method with its own time; {@code plugin} is the plugin it ran for (empty = server code). */
    public record Hotspot(String method, String plugin, double millis, double percent) {
    }

    /** Milliseconds of thread time per tick during the profile (0 when the tick count is unknown). */
    public double msPerTick(double millis) {
        return ticks > 0 ? millis / ticks : 0;
    }
}
