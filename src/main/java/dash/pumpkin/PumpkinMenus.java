package dash.pumpkin;

import net.kyori.adventure.text.Component;
import org.bukkit.Bukkit;
import org.bukkit.entity.Player;
import org.bukkit.inventory.Inventory;
import org.bukkit.plugin.Plugin;

import java.lang.reflect.Method;
import java.util.UUID;

/**
 * Windows with buttons on Pumpkin. The hidden Paper core opens them, but its "open a window" never reaches the game of the player;
 * only the items do. So it is sent once more through the channel of the player. Pumpkin itself does not know the window: it passes
 * clicks on, but does not put back what the game of the player moved, so the items are sent again after each click. Used for
 * windows whose clicks do nothing but press a button. Server thread only; does nothing on any other server.
 */
public final class PumpkinMenus {
    private static Plugin plugin;
    private static boolean told;

    private PumpkinMenus() {
    }

    public static void start(Plugin owner) {
        plugin = owner;
    }

    private static Object field(Object of, String name) throws ReflectiveOperationException {
        return of.getClass().getField(name).get(of);
    }

    private static Method method(Class<?> type, String name, int parameters) throws NoSuchMethodException {
        for (Method m : type.getMethods()) {
            if (m.getName().equals(name) && m.getParameterCount() == parameters && !m.isBridge()) {
                return m;
            }
        }
        throw new NoSuchMethodException(type.getName() + "." + name);
    }

    private static Object handle(Player player) throws ReflectiveOperationException {
        return player.getClass().getMethod("getHandle").invoke(player);
    }

    /** Opens an inventory made by Dash, on every kind of server. */
    public static void open(Player player, Inventory inventory, Component title) {
        player.openInventory(inventory);
        if (!Pumpkin.active()) {
            return;
        }
        try {
            Object handle = handle(player);
            Object menu = field(handle, "containerMenu");
            Object text = Class.forName("io.papermc.paper.adventure.PaperAdventure").getMethod("asVanilla", Component.class).invoke(null, title);
            Object type = method(menu.getClass(), "getType", 0).invoke(menu);
            for (var made : Class.forName("net.minecraft.network.protocol.game.ClientboundOpenScreenPacket").getConstructors()) {
                if (made.getParameterCount() == 3) {
                    send(handle, made.newInstance(menu.getClass().getField("containerId").getInt(menu), type, text));
                }
            }
        } catch (ReflectiveOperationException | RuntimeException | LinkageError ex) {
            tell(ex);
        }
        refresh(player);
    }

    private static void send(Object handle, Object packet) throws ReflectiveOperationException {
        Object channel = field(field(field(handle, "connection"), "connection"), "channel");
        Class.forName("io.netty.channel.ChannelOutboundInvoker").getMethod("writeAndFlush", Object.class).invoke(channel, packet);
    }

    /** Sends the items of the open window again, once now and once when the click is over. */
    public static void refresh(Player player) {
        if (!Pumpkin.active()) {
            return;
        }
        items(player);
        UUID id = player.getUniqueId();
        if (plugin != null) {
            Bukkit.getScheduler().runTaskLater(plugin, () -> {
                Player now = Bukkit.getPlayer(id);
                if (now != null) {
                    items(now);
                }
            }, 2);
        }
    }

    private static void items(Player player) {
        try {
            Object menu = field(handle(player), "containerMenu");
            method(menu.getClass(), "sendAllDataToRemote", 0).invoke(menu);
        } catch (ReflectiveOperationException | RuntimeException | LinkageError ex) {
            tell(ex);
        }
    }

    /**
     * The player closed a window: without this the hidden core believes it is still open and gives every later click in the own
     * inventory to it. The real items of the player are shown again.
     */
    public static void closed(Player player) {
        if (!Pumpkin.active() || plugin == null) {
            return;
        }
        UUID id = player.getUniqueId();
        Bukkit.getScheduler().runTask(plugin, () -> {
            Player now = Bukkit.getPlayer(id);
            if (now == null) {
                return;
            }
            try {
                Object handle = handle(now);
                handle.getClass().getField("containerMenu").set(handle, field(handle, "inventoryMenu"));
                now.updateInventory();
            } catch (ReflectiveOperationException | RuntimeException | LinkageError ex) {
                tell(ex);
            }
        });
    }

    private static void tell(Throwable ex) {
        if (!told && plugin != null) {
            told = true;
            plugin.getLogger().warning("Windows do not work with this version of PatchBukkit: " + ex);
        }
    }
}
