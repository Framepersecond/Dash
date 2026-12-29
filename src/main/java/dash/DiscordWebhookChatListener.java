package dash;

import net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer;
import org.bukkit.Bukkit;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.plugin.Plugin;

/**
 * Sends player chat lines to Discord webhooks subscribed to the "chat" event. Only lines the players really see: on Paper the old
 * chat event comes before chat moderation and the staff chat, so the new one is used there.
 */
public class DiscordWebhookChatListener implements Listener {

    static void register(Plugin plugin) {
        Bukkit.getPluginManager().registerEvents(Compat.PAPER ? new OnPaper() : new OnSpigot(), plugin);
    }

    private static void send(Player player, String message) {
        DiscordWebhookManager manager = Dash.getDiscordWebhookManager();
        if (manager != null) {
            manager.dispatch(DiscordWebhookManager.EVENT_CHAT, "[" + player.getWorld().getName() + "] <" + player.getName() + "> " + message);
        }
    }

    private static final class OnPaper implements Listener {
        @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
        public void onChat(io.papermc.paper.event.player.AsyncChatEvent event) {
            send(event.getPlayer(), PlainTextComponentSerializer.plainText().serialize(event.message()));
        }
    }

    @SuppressWarnings("deprecation")
    private static final class OnSpigot implements Listener {
        @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
        public void onChat(org.bukkit.event.player.AsyncPlayerChatEvent event) {
            send(event.getPlayer(), event.getMessage());
        }
    }
}
