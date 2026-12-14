package dash;

import dash.qol.QolPlatform;
import net.kyori.adventure.text.Component;
import org.bukkit.Bukkit;
import org.bukkit.OfflinePlayer;
import org.bukkit.entity.Player;
import org.bukkit.plugin.java.JavaPlugin;

import java.util.concurrent.Callable;
import java.util.concurrent.TimeUnit;

/**
 * Paper adapter of the quality-of-life modules (bulk player actions, scheduled announcements). The permissions are the
 * ones the panel's single actions need ({@code AdminWebServer.corePermissionForAction}); the operations use the same
 * Bukkit calls as those actions and run on the main thread (bounded wait).
 */
final class PaperQolPlatform implements QolPlatform {
    private static final long TIMEOUT_SECONDS = 10;

    private final JavaPlugin plugin;

    PaperQolPlatform(JavaPlugin plugin) {
        this.plugin = plugin;
    }

    @Override
    public String permissionFor(String action) {
        if (action == null) {
            return null;
        }
        return switch (action) {
            case KICK -> "dash.web.players.kick";
            case WHITELIST_ADD, WHITELIST_REMOVE -> "dash.web.whitelist.manage";
            case MESSAGE -> "dash.web.chat.send";
            default -> null;
        };
    }

    @Override
    public Result kick(String scope, String player, String reason) {
        return onMain(() -> {
            Player target = Bukkit.getPlayerExact(player);
            if (target == null) {
                return Result.fail("Player is not online.");
            }
            target.kick(Component.text(reason == null || reason.isBlank() ? "Kicked by an admin" : reason));
            return Result.ok("Kicked");
        });
    }

    @Override
    public Result whitelist(String scope, String player, boolean add) {
        return onMain(() -> {
            OfflinePlayer target = Bukkit.getOfflinePlayer(player);
            target.setWhitelisted(add);
            return Result.ok(add ? "Added to the whitelist" : "Removed from the whitelist");
        });
    }

    @Override
    public Result message(String scope, String player, String text) {
        return onMain(() -> {
            Player target = Bukkit.getPlayerExact(player);
            if (target == null) {
                return Result.fail("Player is not online.");
            }
            target.sendMessage(Component.text("[Staff] " + text));
            return Result.ok("Message sent");
        });
    }

    @Override
    public Result broadcast(String scope, String text) {
        return onMain(() -> {
            Bukkit.getServer().broadcast(Component.text(text));
            return Result.ok("Sent");
        });
    }

    private Result onMain(Callable<Result> task) {
        if (!plugin.isEnabled()) {
            return Result.fail("The server is shutting down.");
        }
        try {
            if (Bukkit.isPrimaryThread()) {
                return task.call();
            }
            return Bukkit.getScheduler().callSyncMethod(plugin, task).get(TIMEOUT_SECONDS, TimeUnit.SECONDS);
        } catch (InterruptedException ex) {
            Thread.currentThread().interrupt();
            return Result.fail("The server did not answer.");
        } catch (Exception ex) {
            return Result.fail("The server did not answer.");
        }
    }
}
