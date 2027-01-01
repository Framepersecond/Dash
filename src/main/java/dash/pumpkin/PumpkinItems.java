package dash.pumpkin;

import org.bukkit.Bukkit;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;
import org.bukkit.plugin.Plugin;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/**
 * Items that do not fit into an inventory. They fall to the ground, except on Pumpkin: PatchBukkit is a library with its own memory,
 * and when it adds something to the world or takes it away while Pumpkin goes through its list, the whole server crashes. So the
 * items wait there until the player has room. Server thread only.
 */
public final class PumpkinItems {
    /** What modules cannot do on Pumpkin for the same reason. */
    public static final Set<String> UNSAFE = Set.of("summon", "drop", "explode", "lightning");
    public static final String NO_REMOVE = "Pumpkin can crash when a plugin removes entities, so Dash does not do it. Use the command kill in the console of Pumpkin.";
    private static final Map<UUID, List<ItemStack>> WAITING = new HashMap<>();

    private PumpkinItems() {
    }

    public static void start(Plugin owner) {
        Bukkit.getScheduler().runTaskTimer(owner, PumpkinItems::retry, 40, 20);
    }

    public static void rest(Player player, ItemStack item) {
        if (!Pumpkin.active()) {
            player.getWorld().dropItemNaturally(player.getLocation(), item);
            return;
        }
        WAITING.computeIfAbsent(player.getUniqueId(), id -> new ArrayList<>()).add(item.clone());
    }

    private static void retry() {
        WAITING.entrySet().removeIf(e -> {
            Player player = Bukkit.getPlayer(e.getKey());
            if (player == null || player.isDead()) {
                return false; // they get it when they are back
            }
            List<ItemStack> left = new ArrayList<>(player.getInventory().addItem(e.getValue().stream().map(ItemStack::clone).toArray(ItemStack[]::new)).values());
            e.setValue(left);
            return left.isEmpty();
        });
    }
}
