package dash;

import dash.maintenance.MaintenanceEngine;
import dash.maintenance.MaintenancePlatform;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.serializer.legacy.LegacyComponentSerializer;
import org.bukkit.Bukkit;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.player.PlayerLoginEvent;
import org.bukkit.event.server.ServerListPingEvent;
import org.bukkit.plugin.java.JavaPlugin;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.function.BiPredicate;

/**
 * Paper adapter of maintenance mode. The server list text is an override of {@link ServerListPingEvent} (server.properties is
 * never edited), the whitelist is switched with {@code Bukkit.setWhitelist} (the list of names stays as it is), non-staff logins
 * are refused while maintenance is on, and staff who are not whitelisted are let in. Staff = permission
 * {@code dash.maintenance.bypass} (operators have it by default) or the linked player of a panel user.
 */
final class PaperMaintenancePlatform implements MaintenancePlatform, Listener {
    static final String BYPASS = "dash.maintenance.bypass";
    private static final LegacyComponentSerializer LEGACY = LegacyComponentSerializer.legacyAmpersand();

    private final JavaPlugin plugin;
    private final BiPredicate<String, String> linkedPlayer;
    private volatile Component override;

    PaperMaintenancePlatform(JavaPlugin plugin, BiPredicate<String, String> linkedPlayer) {
        this.plugin = plugin;
        this.linkedPlayer = linkedPlayer;
    }

    void register() {
        Bukkit.getPluginManager().registerEvents(this, plugin);
    }

    void unregister() {
        org.bukkit.event.HandlerList.unregisterAll(this);
    }

    // ------------------------------------------------------------------ platform

    @Override
    public boolean whitelistEnabled() {
        return ServerActions.whitelistOn();
    }

    @Override
    public void setWhitelist(boolean on) {
        onMainThread(() -> {
            String problem = ServerActions.whitelist(on);
            if (problem != null) {
                // the logins are refused by onLogin either way
                plugin.getLogger().warning("[Maintenance] The whitelist was not switched: " + problem);
            }
        });
    }

    @Override
    @SuppressWarnings("deprecation")
    public String currentMotd() {
        return dash.pumpkin.Pumpkin.active() ? dash.pumpkin.Pumpkin.motd() : Bukkit.getMotd();
    }

    @Override
    public void setMotdOverride(String text) {
        override = text == null || text.isBlank() ? null : LEGACY.deserialize(clean(text, 300));
    }

    @Override
    public List<Person> onlinePlayers() {
        List<Person> out = new ArrayList<>();
        for (Player player : Bukkit.getOnlinePlayers()) {
            out.add(new Person(player.getName(), player.getUniqueId().toString()));
        }
        return out;
    }

    @Override
    public boolean isStaff(String name, String uuid, boolean linkedPlayersStay) {
        Player player = null;
        try {
            player = uuid == null || uuid.isBlank() ? Bukkit.getPlayerExact(name) : Bukkit.getPlayer(UUID.fromString(uuid));
        } catch (IllegalArgumentException ex) {
            player = Bukkit.getPlayerExact(name);
        }
        return staff(player, name, uuid, linkedPlayersStay);
    }

    private boolean staff(Player player, String name, String uuid, boolean linkedPlayersStay) {
        if (player != null && player.hasPermission(BYPASS)) {
            return true;
        }
        return linkedPlayersStay && linkedPlayer.test(name, uuid);
    }

    @Override
    public void kick(String name, String message) {
        onMainThread(() -> {
            Player player = Bukkit.getPlayerExact(name);
            if (player != null) {
                Compat.kick(player, Component.text(clean(message, 200)));
            }
        });
    }

    @Override
    public void announce(String chat) {
        Component line = LEGACY.deserialize(clean(chat, 300));
        onMainThread(() -> Compat.broadcast(line));
    }

    private void onMainThread(Runnable task) {
        if (!plugin.isEnabled()) {
            return;
        }
        if (Bukkit.isPrimaryThread()) {
            task.run();
        } else {
            Bukkit.getScheduler().runTask(plugin, task);
        }
    }

    // ------------------------------------------------------------------ events

    @EventHandler(priority = EventPriority.HIGHEST)
    public void onPing(ServerListPingEvent event) {
        Component text = override;
        if (text != null) {
            Compat.motd(event, text);
        }
    }

    @EventHandler(priority = EventPriority.HIGHEST)
    public void onLogin(PlayerLoginEvent event) {
        MaintenanceEngine engine = MaintenanceEngine.Holder.current();
        if (engine == null || !engine.active()) {
            return;
        }
        Player player = event.getPlayer();
        boolean staff = staff(player, player.getName(), player.getUniqueId().toString(), engine.settings().linkedStay());
        if (staff) {
            if (event.getResult() == PlayerLoginEvent.Result.KICK_WHITELIST) {
                event.allow();
            }
            return;
        }
        Compat.disallow(event, PlayerLoginEvent.Result.KICK_WHITELIST, Component.text(clean(engine.loginMessage(), 200)));
    }

    private static String clean(String text, int max) {
        if (text == null) {
            return "";
        }
        StringBuilder out = new StringBuilder(Math.min(text.length(), max));
        for (int i = 0; i < text.length() && out.length() < max; i++) {
            char c = text.charAt(i);
            out.append(c == '\n' ? c : Character.isISOControl(c) || c == '§' ? ' ' : c);
        }
        return out.toString();
    }
}
