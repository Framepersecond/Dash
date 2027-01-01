package dash.pumpkin;

import org.bukkit.Bukkit;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.plugin.Plugin;
import org.bukkit.plugin.RegisteredListener;

import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

/**
 * PatchBukkit puts empty placeholders called "pre-..." next to the packet handlers of plugins. PacketEvents uses the very same names
 * for handlers of its own, finds the placeholder instead and fails for every player who joins, and with it all plugins built on
 * it. The placeholders do nothing, so they are taken out before PacketEvents looks (at LOWEST, like this).
 */
final class PumpkinPipeline implements Listener {
    private static final List<String> EMPTY = List.of("io.netty.channel.ChannelOutboundHandlerAdapter", "io.netty.channel.ChannelInboundHandlerAdapter");
    private final Plugin plugin;
    private boolean failed;

    private PumpkinPipeline(Plugin plugin) {
        this.plugin = plugin;
    }

    static void start(Plugin plugin) {
        // once every plugin has started: within one priority the order of registration counts, and this has to be the first
        Bukkit.getScheduler().runTask(plugin, () -> {
            List<RegisteredListener> others = new ArrayList<>();
            for (RegisteredListener listener : PlayerJoinEvent.getHandlerList().getRegisteredListeners()) {
                if (listener.getPriority() == EventPriority.LOWEST) {
                    others.add(listener);
                }
            }
            others.forEach(PlayerJoinEvent.getHandlerList()::unregister);
            Bukkit.getPluginManager().registerEvents(new PumpkinPipeline(plugin), plugin);
            others.forEach(PlayerJoinEvent.getHandlerList()::register);
        });
    }

    @EventHandler(priority = EventPriority.LOWEST)
    public void onJoin(PlayerJoinEvent event) {
        if (failed) {
            return;
        }
        try {
            clear(pipeline(event.getPlayer()));
        } catch (ReflectiveOperationException | RuntimeException | LinkageError e) {
            failed = true;
            plugin.getLogger().warning("This Pumpkin version is different than expected, so plugins that use PacketEvents may fail: " + e);
        }
    }

    /** Asked at PatchBukkit itself: the first join event comes before the player object knows its connection. */
    private static Object pipeline(Player player) throws ReflectiveOperationException {
        Class<?> manager = Class.forName("org.patchbukkit.network.VirtualChannelManager", true, Bukkit.getServer().getClass().getClassLoader());
        Object channel = manager.getMethod("getOrCreateChannel", UUID.class).invoke(manager.getMethod("getInstance").invoke(null), player.getUniqueId());
        return channel == null ? null : Class.forName("io.netty.channel.Channel", false, channel.getClass().getClassLoader()).getMethod("pipeline").invoke(channel);
    }

    static int clear(Object pipeline) throws ReflectiveOperationException {
        int removed = 0;
        if (pipeline == null) {
            return removed;
        }
        Class<?> type = Class.forName("io.netty.channel.ChannelPipeline", false, pipeline.getClass().getClassLoader());
        Method get = type.getMethod("get", String.class);
        Method remove = type.getMethod("remove", String.class);
        for (Object name : new ArrayList<>((List<?>) type.getMethod("names").invoke(pipeline))) {
            Object handler = name.toString().startsWith("pre-") ? get.invoke(pipeline, name) : null;
            if (handler != null && EMPTY.contains(handler.getClass().getName())) {
                remove.invoke(pipeline, name);
                removed++;
            }
        }
        return removed;
    }
}
