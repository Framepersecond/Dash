package dash;

import dash.pumpkin.Pumpkin;
import dash.pumpkin.PumpkinTeleports;
import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.NamespacedKey;
import org.bukkit.World;
import org.bukkit.entity.Player;

import java.util.ArrayList;
import java.util.List;

/**
 * Worlds by name and teleporting. Everywhere the plain Bukkit calls. On Pumpkin every dimension carries the same name there, so
 * Bukkit's list only holds the last one (the End) and looking up "world" finds the wrong one; and its teleport moves a player on
 * the server only, without telling the player's game.
 */
public final class Worlds {
    private static final String[][] PUMPKIN = {{"overworld", ""}, {"the_nether", "_nether"}, {"the_end", "_the_end"}};

    private Worlds() {
    }

    /** All loaded worlds, the main one first. */
    public static List<World> all() {
        if (!Pumpkin.active()) {
            return Bukkit.getWorlds();
        }
        List<World> out = new ArrayList<>();
        for (String[] one : PUMPKIN) {
            World world = Bukkit.getWorld(NamespacedKey.minecraft(one[0]));
            if (world != null) {
                out.add(world);
            }
        }
        for (World world : Bukkit.getWorlds()) {
            if (!out.contains(world)) {
                out.add(world);
            }
        }
        return out;
    }

    /** The name Dash shows and stores: "world", "world_nether" and "world_the_end", as on Paper. */
    public static String name(World world) {
        if (Pumpkin.active() && world.getKey().getNamespace().equals("minecraft")) {
            for (String[] one : PUMPKIN) {
                if (world.getKey().getKey().equals(one[0])) {
                    return one[1].isEmpty() || !world.getName().endsWith(one[1]) ? world.getName() + one[1] : world.getName();
                }
            }
        }
        return world.getName();
    }

    /** The world with that name, or null. */
    public static World get(String name) {
        if (!Pumpkin.active()) {
            return Bukkit.getWorld(name);
        }
        for (World world : all()) {
            if (name(world).equalsIgnoreCase(name)) {
                return world;
            }
        }
        return null;
    }

    /** False when it did not happen. On Pumpkin PatchBukkit cannot move a player into another dimension. */
    public static boolean teleport(Player player, Location to) {
        if (!Pumpkin.active()) {
            return player.teleport(to);
        }
        return (to.getWorld() == null || to.getWorld().getUID().equals(player.getWorld().getUID())) && PumpkinTeleports.go(player, to);
    }
}
