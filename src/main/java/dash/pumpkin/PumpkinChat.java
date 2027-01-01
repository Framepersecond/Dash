package dash.pumpkin;

import io.papermc.paper.chat.ChatRenderer;
import io.papermc.paper.event.player.AsyncChatEvent;
import net.kyori.adventure.chat.SignedMessage;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer;
import org.bukkit.Bukkit;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.plugin.Plugin;

import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.logging.Level;

/**
 * Chat on Pumpkin. PatchBukkit only tells Pumpkin about the old chat event, holds the server tick while plugins look at a message and
 * passes on no new look. So Dash takes each message, shows it to its own chat listeners on the next tick and sends the line itself.
 */
@SuppressWarnings("deprecation")
public final class PumpkinChat implements Listener {
    private record Handler(Listener listener, Method method, EventPriority priority, boolean ignoreCancelled) {
    }

    private static final List<Handler> HANDLERS = new CopyOnWriteArrayList<>();
    private static boolean started;
    private final Plugin plugin;

    private PumpkinChat(Plugin plugin) {
        this.plugin = plugin;
    }

    static void register(Listener listener, Plugin plugin) {
        for (Method method : listener.getClass().getDeclaredMethods()) {
            EventHandler how = method.getAnnotation(EventHandler.class);
            if (how != null && method.getParameterCount() == 1 && method.getParameterTypes()[0] == AsyncChatEvent.class) {
                method.setAccessible(true);
                HANDLERS.add(new Handler(listener, method, how.priority(), how.ignoreCancelled()));
            }
        }
        if (!started) {
            started = true;
            PumpkinChat own = new PumpkinChat(plugin);
            Bukkit.getPluginManager().registerEvents(own, plugin);
            // never called, but without it Pumpkin does not report chat at all
            Bukkit.getPluginManager().registerEvent(org.bukkit.event.player.PlayerChatEvent.class, own, EventPriority.MONITOR, (l, event) -> { }, plugin);
        }
    }

    static void unregister(Listener listener) {
        HANDLERS.removeIf(h -> h.listener() == listener);
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onChat(AsyncChatEvent e) {
        e.setCancelled(true);
        Player from = e.getPlayer();
        Component message = e.message();
        Bukkit.getScheduler().runTask(plugin, () -> handle(from, message));
    }

    private void handle(Player from, Component said) {
        AsyncChatEvent e = new AsyncChatEvent(true, from, new HashSet<>(Bukkit.getOnlinePlayers()), ChatRenderer.defaultRenderer(), said, said,
                SignedMessage.system(PlainTextComponentSerializer.plainText().serialize(said), said));
        for (Handler h : HANDLERS.stream().sorted(Comparator.comparing(Handler::priority)).toList()) {
            if (e.isCancelled() && h.ignoreCancelled()) {
                continue;
            }
            try {
                h.method().invoke(h.listener(), e);
            } catch (InvocationTargetException | IllegalAccessException ex) {
                plugin.getLogger().log(Level.WARNING, "A chat message could not be handled", ex);
                return; // it may have been meant for a few players only
            }
        }
        if (e.isCancelled()) {
            return;
        }
        Component name = from.displayName();
        for (Player viewer : Bukkit.getOnlinePlayers()) {
            viewer.sendMessage(e.renderer().render(from, name, e.message(), viewer));
        }
        plugin.getLogger().info("[Chat] " + PlainTextComponentSerializer.plainText().serialize(e.renderer().render(from, name, e.message(), Bukkit.getConsoleSender())));
    }
}
