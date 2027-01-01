package dash;

import dash.chatmod.ChatEngine;
import dash.chatmod.ChatPlatform;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer;
import org.bukkit.BanList;
import org.bukkit.Bukkit;
import org.bukkit.OfflinePlayer;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.player.PlayerCommandPreprocessEvent;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.plugin.java.JavaPlugin;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;

/**
 * Paper adapter of chat moderation. The chat listener runs on the asynchronous chat thread, reads only the module's immutable
 * snapshots (no disk, no main-thread call) and cancels or rewrites the message; the optional command filter runs on the server
 * thread for the commands the settings name. Exempt: permission {@code dash.chat.bypass} and, unless switched off in the
 * settings, operators. Everything that touches players (warn, kick, ban) is scheduled on the server thread.
 */
final class PaperChatModeration implements ChatPlatform, Listener {
    static final String BYPASS = "dash.chat.bypass";

    private final JavaPlugin plugin;
    private Listener chatListener;

    PaperChatModeration(JavaPlugin plugin) {
        this.plugin = plugin;
    }

    void register() {
        Bukkit.getPluginManager().registerEvents(this, plugin);
        chatListener = Compat.PAPER ? new PaperListener() : new SpigotListener();
        dash.pumpkin.Pumpkin.registerChat(chatListener, plugin);
    }

    void unregister() {
        org.bukkit.event.HandlerList.unregisterAll(this);
        if (chatListener != null) {
            dash.pumpkin.Pumpkin.unregisterChat(chatListener);
        }
    }

    // ------------------------------------------------------------------ events

    /** Paper's chat event works on components. */
    private static final class PaperListener implements Listener {
        @EventHandler(priority = EventPriority.LOW, ignoreCancelled = true)
        public void onChat(io.papermc.paper.event.player.AsyncChatEvent event) {
            if (!Hooks.active()) {
                return;
            }
            String text = PlainTextComponentSerializer.plainText().serialize(event.message());
            ChatEngine.Verdict verdict = check(event.getPlayer(), text);
            if (!verdict.allowed()) {
                event.setCancelled(true);
            } else if (verdict.changed(text)) {
                event.message(Component.text(verdict.text()));
            }
        }
    }

    /** Spigot and CraftBukkit only have the event with plain text. */
    @SuppressWarnings("deprecation")
    private static final class SpigotListener implements Listener {
        @EventHandler(priority = EventPriority.LOW, ignoreCancelled = true)
        public void onChat(org.bukkit.event.player.AsyncPlayerChatEvent event) {
            if (!Hooks.active()) {
                return;
            }
            String text = event.getMessage();
            ChatEngine.Verdict verdict = check(event.getPlayer(), text);
            if (!verdict.allowed()) {
                event.setCancelled(true);
            } else if (verdict.changed(text)) {
                event.setMessage(verdict.text());
            }
        }
    }

    private static ChatEngine.Verdict check(Player player, String text) {
        return Hooks.check(new ChatEngine.Msg(player.getUniqueId(), player.getName(), text, address(player), exempt(player), false));
    }

    @EventHandler(priority = EventPriority.LOW, ignoreCancelled = true)
    public void onCommand(PlayerCommandPreprocessEvent event) {
        if (!Hooks.filterCommands()) {
            return;
        }
        String line = event.getMessage();
        String text = Hooks.commandText(line);
        if (text == null) {
            return;
        }
        Player player = event.getPlayer();
        ChatEngine.Verdict verdict = Hooks.check(new ChatEngine.Msg(player.getUniqueId(), player.getName(), text, address(player), exempt(player), true));
        if (!verdict.allowed()) {
            event.setCancelled(true);
        } else if (verdict.changed(text) && line.endsWith(text)) {
            event.setMessage(line.substring(0, line.length() - text.length()) + verdict.text());
        }
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onJoin(PlayerJoinEvent event) {
        if (Hooks.active()) {
            Player player = event.getPlayer();
            Hooks.joined(player.getUniqueId(), player.getName(), address(player));
        }
    }

    private static boolean exempt(Player player) {
        return player.hasPermission(BYPASS) || (Hooks.opsBypass() && player.isOp());
    }

    private static String address(Player player) {
        try {
            return player.getAddress() == null || player.getAddress().getAddress() == null ? "" : player.getAddress().getAddress().getHostAddress();
        } catch (RuntimeException ex) {
            return "";
        }
    }

    // ------------------------------------------------------------------ platform

    @Override
    public void tell(String playerName, String line) {
        try {
            Bukkit.getScheduler().runTask(plugin, () -> {
                Player player = Bukkit.getPlayerExact(playerName);
                if (player != null) {
                    Compat.send(player, Component.text(line, net.kyori.adventure.text.format.NamedTextColor.YELLOW));
                }
            });
        } catch (RuntimeException ex) {
            // shutting down
        }
    }

    @Override
    public boolean kick(String playerName, String message) {
        return onMainThread(() -> {
            Player player = Bukkit.getPlayerExact(playerName);
            if (player == null) {
                return false;
            }
            Compat.kick(player, Component.text(message));
            return true;
        });
    }

    @Override
    public boolean ban(String playerName, String reason, String by) {
        return onMainThread(() -> {
            if (ServerActions.ban(playerName, reason, null, "Dash chat moderation (" + by + ")") != null) {
                return false;
            }
            Player player = Bukkit.getPlayerExact(playerName);
            if (player != null) {
                Compat.kick(player, Component.text("Banned: " + reason));
            }
            return true;
        });
    }

    @Override
    public List<String> onlineNames() {
        List<String> names = new ArrayList<>();
        for (Player player : Bukkit.getOnlinePlayers()) {
            names.add(player.getName());
        }
        return names;
    }

    @Override
    public UUID uuidOf(String playerName) {
        Player online = Bukkit.getPlayerExact(playerName);
        if (online != null) {
            return online.getUniqueId();
        }
        OfflinePlayer cached = Compat.knownPlayer(playerName);
        return cached == null ? null : cached.getUniqueId();
    }

    private boolean onMainThread(java.util.function.Supplier<Boolean> task) {
        if (Bukkit.isPrimaryThread()) {
            return task.get();
        }
        CompletableFuture<Boolean> future = new CompletableFuture<>();
        try {
            Bukkit.getScheduler().runTask(plugin, () -> {
                try {
                    future.complete(task.get());
                } catch (RuntimeException ex) {
                    future.completeExceptionally(ex);
                }
            });
            return future.get(5, TimeUnit.SECONDS);
        } catch (Exception ex) {
            return false;
        }
    }
}
