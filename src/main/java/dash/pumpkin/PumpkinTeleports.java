package dash.pumpkin;

import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.event.player.PlayerRespawnEvent;
import org.bukkit.plugin.Plugin;

import java.util.HashMap;
import java.util.Map;
import java.util.UUID;

/**
 * Teleports on Pumpkin. It disconnects a player ("Wrong teleport id") whose game confirms a teleport after the next one was
 * already sent, which happens when two follow each other quickly, for example when a player joins and is sent to the spawn. So a
 * teleport waits until the one before is certainly confirmed; of several waiting ones only the last is done. Server thread only.
 */
public final class PumpkinTeleports implements Listener {
    private static final long JOIN = 2_500_000_000L;
    private static final long NEXT = 1_000_000_000L;
    private static final Map<UUID, Long> FREE = new HashMap<>();
    private static final Map<UUID, Location> WAITING = new HashMap<>();
    private static Plugin plugin;

    private PumpkinTeleports() {
    }

    public static void start(Plugin owner) {
        plugin = owner;
        Bukkit.getPluginManager().registerEvents(new PumpkinTeleports(), owner);
    }

    /** False when PatchBukkit cannot do it. A teleport that has to wait counts as done. */
    public static boolean go(Player player, Location to) {
        UUID id = player.getUniqueId();
        long wait = waitNanos(FREE.get(id), System.nanoTime(), player.getPing());
        if (wait <= 0 || plugin == null) {
            block(id, NEXT);
            return PumpkinTicks.teleport(id, to);
        }
        if (WAITING.put(id, to.clone()) == null) {
            later(id, wait);
        }
        return true;
    }

    /** How long a teleport still has to wait: until the time given for it, longer for a slow connection. */
    static long waitNanos(Long free, long now, int ping) {
        return free == null ? 0 : Math.max(0, free - now + Math.min(3000, Math.max(0, ping)) * 1_000_000L);
    }

    private static void later(UUID id, long nanos) {
        Bukkit.getScheduler().runTaskLater(plugin, () -> {
            Location to = WAITING.remove(id);
            Player player = Bukkit.getPlayer(id);
            if (to != null && player != null) {
                go(player, to); // waits once more when a respawn came in between
            }
        }, nanos / 50_000_000L + 1);
    }

    private static void block(UUID id, long nanos) {
        FREE.merge(id, System.nanoTime() + nanos, Math::max);
    }

    @EventHandler(priority = EventPriority.LOWEST)
    public void onJoin(PlayerJoinEvent e) {
        block(e.getPlayer().getUniqueId(), JOIN);
    }

    @EventHandler(priority = EventPriority.LOWEST)
    public void onRespawn(PlayerRespawnEvent e) {
        block(e.getPlayer().getUniqueId(), JOIN);
    }

    @EventHandler
    public void onQuit(PlayerQuitEvent e) {
        FREE.remove(e.getPlayer().getUniqueId());
        WAITING.remove(e.getPlayer().getUniqueId());
    }
}
