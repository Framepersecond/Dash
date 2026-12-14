package dash;

import dash.community.CommunityPlatform;
import dash.data.AutopilotEngine;
import dash.data.AutopilotModels;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.serializer.legacy.LegacyComponentSerializer;
import org.bukkit.BanEntry;
import org.bukkit.BanList;
import org.bukkit.Bukkit;
import org.bukkit.OfflinePlayer;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.event.player.PlayerLoginEvent;
import org.bukkit.plugin.java.JavaPlugin;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.Callable;
import java.util.concurrent.TimeUnit;
import java.util.function.Supplier;

/**
 * Paper adapter of the community modules: server facts for the status page, the name ban list and the whitelist for appeals and
 * applications (the same Bukkit calls the panel's own ban / unban / whitelist buttons use), the executed Autopilot actions, and
 * the one-time greeting of a player whose whitelist application was approved.
 */
final class PaperCommunityPlatform implements CommunityPlatform, Listener {
    private static final LegacyComponentSerializer LEGACY = LegacyComponentSerializer.legacyAmpersand();

    private final JavaPlugin plugin;
    private final Supplier<AutopilotEngine> autopilot;

    PaperCommunityPlatform(JavaPlugin plugin, Supplier<AutopilotEngine> autopilot) {
        this.plugin = plugin;
        this.autopilot = autopilot;
    }

    void register() {
        Bukkit.getPluginManager().registerEvents(this, plugin);
    }

    void unregister() {
        org.bukkit.event.HandlerList.unregisterAll(this);
    }

    @Override
    public int onlinePlayers() {
        return Bukkit.getOnlinePlayers().size();
    }

    @Override
    public int maxPlayers() {
        return Bukkit.getMaxPlayers();
    }

    @Override
    public double tps() {
        try {
            double[] tps = Bukkit.getTPS();
            return tps.length > 0 ? Math.min(20.0, tps[0]) : Double.NaN;
        } catch (RuntimeException | LinkageError ex) {
            return Double.NaN;
        }
    }

    @Override
    @SuppressWarnings({"deprecation", "unchecked"})
    public Optional<Ban> ban(String name) {
        try {
            BanList<?> list = Bukkit.getBanList(BanList.Type.NAME);
            BanEntry<?> entry = list.getBanEntry(name);
            if (entry == null) {
                return Optional.empty();
            }
            java.util.Date expires = entry.getExpiration();
            if (expires != null && expires.getTime() < System.currentTimeMillis()) {
                return Optional.empty();
            }
            java.util.Date created = entry.getCreated();
            return Optional.of(new Ban(entry.getReason() == null ? "" : entry.getReason(), created == null ? 0 : created.getTime(),
                    entry.getSource() == null ? "" : entry.getSource(), expires == null ? 0 : expires.getTime()));
        } catch (RuntimeException | LinkageError ex) {
            return Optional.empty();
        }
    }

    @Override
    public boolean ticketsEnabled() {
        return FeatureFlags.enabled("tickets");
    }

    @Override
    public boolean whitelistEnabled() {
        return Bukkit.hasWhitelist();
    }

    @Override
    public boolean whitelisted(String name) {
        try {
            // The whitelist as the server holds it: no profile lookup, safe to read from the web thread.
            for (OfflinePlayer player : Bukkit.getWhitelistedPlayers()) {
                if (player.getName() != null && player.getName().equalsIgnoreCase(name)) {
                    return true;
                }
            }
            return false;
        } catch (RuntimeException ex) {
            return false;
        }
    }

    @Override
    public boolean whitelistAdd(String name) {
        // Same call as the panel's whitelist button, on the server thread.
        return onServerThread(() -> {
            OfflinePlayer player = Bukkit.getOfflinePlayer(name);
            player.setWhitelisted(true);
            return player.isWhitelisted();
        }, false);
    }

    @Override
    @SuppressWarnings("deprecation")
    public boolean pardon(String name) {
        return onServerThread(() -> {
            BanList<?> list = Bukkit.getBanList(BanList.Type.NAME);
            if (!list.isBanned(name)) {
                return false;
            }
            list.pardon(name);
            return !list.isBanned(name);
        }, false);
    }

    /** Runs {@code task} on the server thread and waits for it (at most 10 s); {@code fallback} on any failure. */
    private boolean onServerThread(Callable<Boolean> task, boolean fallback) {
        try {
            if (Bukkit.isPrimaryThread()) {
                return task.call();
            }
            if (!plugin.isEnabled()) {
                return fallback;
            }
            return Bukkit.getScheduler().callSyncMethod(plugin, task).get(10, TimeUnit.SECONDS);
        } catch (Exception | LinkageError ex) {
            plugin.getLogger().log(java.util.logging.Level.WARNING, "Community platform call failed: " + ex.getMessage());
            return fallback;
        }
    }

    @Override
    public List<AutopilotEvent> autopilotEvents(long sinceMillis) {
        List<AutopilotEvent> out = new ArrayList<>();
        try {
            AutopilotEngine engine = autopilot.get();
            if (engine == null) {
                return out;
            }
            for (AutopilotModels.JournalEntry entry : engine.journal(40)) {
                boolean failed = AutopilotModels.RESULT_FAILED.equals(entry.result());
                long at = failed ? entry.updatedAt() : entry.executedAt();
                if (at > sinceMillis && (failed || entry.executedAt() > 0)) {
                    out.add(new AutopilotEvent(entry.id(), at, failed));
                }
            }
        } catch (RuntimeException | LinkageError ex) {
            // no Autopilot events this time
        }
        return out;
    }

    /** A refused login (not whitelisted, banned) gets the apply / appeal address added when one is known and switched on. */
    @EventHandler(priority = EventPriority.HIGHEST)
    @SuppressWarnings("deprecation")
    public void onLogin(PlayerLoginEvent event) {
        try {
            PlayerLoginEvent.Result result = event.getResult();
            if (result == PlayerLoginEvent.Result.KICK_WHITELIST) {
                String line = Holder.whitelistHintLine();
                if (line != null && !line.isBlank()) {
                    event.kickMessage(Component.text(clean(line)));
                }
            } else if (result == PlayerLoginEvent.Result.KICK_BANNED) {
                String line = Holder.appealHintLine();
                if (line != null && !line.isBlank()) {
                    // the vanilla text (with its reason) stays exactly as it is; only a line is added
                    event.kickMessage(event.kickMessage().append(Component.newline()).append(Component.newline()).append(Component.text(clean(line))));
                }
            }
        } catch (RuntimeException | LinkageError ex) {
            // keep the vanilla message
        }
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onJoin(PlayerJoinEvent event) {
        String line = Holder.joinMessageFor(event.getPlayer().getName());
        if (line == null || line.isBlank()) {
            return;
        }
        Player player = event.getPlayer();
        Component text = LEGACY.deserialize(clean(line));
        Bukkit.getScheduler().runTaskLater(plugin, () -> {
            if (player.isOnline()) {
                player.sendMessage(text);
            }
        }, 40L);
    }

    private static String clean(String text) {
        StringBuilder out = new StringBuilder();
        for (int i = 0; i < text.length() && out.length() < 200; i++) {
            char c = text.charAt(i);
            out.append(Character.isISOControl(c) || c == '§' ? ' ' : c);
        }
        return out.toString();
    }
}
