package dash;

import dash.gdpr.GdprPlatform;
import dash.gdpr.PanelAccountsProvider;
import dash.gdpr.ServerListsProvider;
import dash.gdpr.Subject;
import org.bukkit.BanEntry;
import org.bukkit.BanList;
import org.bukkit.Bukkit;
import org.bukkit.OfflinePlayer;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.plugin.java.JavaPlugin;

import java.io.File;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import java.util.function.Supplier;

/**
 * Paper side of the data-protection tool: the linked panel accounts (read from {@code web-users.yml}: user name, role and linked
 * player only, never hashes or secrets), the ban list and the whitelist (read and changed on the server thread), and the lock
 * of the ticket page.
 */
final class PaperGdprPlatform implements GdprPlatform, ServerListsProvider.Access {
    private final JavaPlugin plugin;

    PaperGdprPlatform(JavaPlugin plugin) {
        this.plugin = plugin;
    }

    @Override
    public List<PanelAccountsProvider.Account> panelAccounts() {
        List<PanelAccountsProvider.Account> out = new ArrayList<>();
        File file = new File(plugin.getDataFolder(), "web-users.yml");
        if (!file.isFile()) {
            return out;
        }
        ConfigurationSection users = YamlConfiguration.loadConfiguration(file).getConfigurationSection("users");
        if (users == null) {
            return out;
        }
        for (String name : users.getKeys(false)) {
            ConfigurationSection u = users.getConfigurationSection(name);
            if (u == null) {
                continue;
            }
            out.add(new PanelAccountsProvider.Account(name, u.getString("role", ""), u.getString("linkedPlayer", ""), u.getString("linkedUuid", ""),
                    u.getBoolean("is_bridge_user", false)));
        }
        return out;
    }

    @Override
    public ServerListsProvider.Access serverLists() {
        return this;
    }

    @Override
    public Object ticketLock() {
        return dash.web.StaffPage.class;
    }

    // ------------------------------------------------------------------ ban list and whitelist

    @Override
    @SuppressWarnings("deprecation")
    public List<ServerListsProvider.Entry> entries(Subject subject) {
        return onMainThread(() -> {
            List<ServerListsProvider.Entry> out = new ArrayList<>();
            if (subject.hasName()) {
                ServerActions.Ban ban = ServerActions.banOf(subject.name());
                if (ban != null) {
                    out.add(new ServerListsProvider.Entry("ban", subject.name(), subject.uuid(), String.valueOf(ban.reason()), String.valueOf(ban.source()),
                            ban.created(), ban.expires()));
                }
            }
            for (dash.pumpkin.Pumpkin.Named player : ServerActions.whitelisted()) {
                boolean byName = subject.hasName() && player.name() != null && player.name().equalsIgnoreCase(subject.name());
                boolean byUuid = subject.hasUuid() && player.id().toString().equalsIgnoreCase(subject.uuid());
                if (byName || byUuid) {
                    out.add(new ServerListsProvider.Entry("whitelist", player.name() == null ? "" : player.name(), player.id().toString(), "", "", 0, 0));
                }
            }
            return out;
        }, List.of());
    }

    @Override
    @SuppressWarnings("deprecation")
    public long remove(Subject subject) {
        return onMainThread(() -> {
            long n = 0;
            if (subject.hasName() && ServerActions.isBanned(subject.name()) && ServerActions.pardon(subject.name()) == null) {
                n++;
            }
            for (dash.pumpkin.Pumpkin.Named player : ServerActions.whitelisted()) {
                boolean byName = subject.hasName() && player.name() != null && player.name().equalsIgnoreCase(subject.name());
                boolean byUuid = subject.hasUuid() && player.id().toString().equalsIgnoreCase(subject.uuid());
                if (byName || byUuid) {
                    if (dash.pumpkin.Pumpkin.active()) {
                        if (ServerActions.whitelist(player.name(), false) != null) {
                            continue;
                        }
                    } else {
                        Bukkit.getOfflinePlayer(player.id()).setWhitelisted(false);
                    }
                    n++;
                }
            }
            return n;
        }, 0L);
    }

    private <T> T onMainThread(Supplier<T> task, T fallback) {
        if (Bukkit.isPrimaryThread()) {
            return task.get();
        }
        CompletableFuture<T> future = new CompletableFuture<>();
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
            throw new IllegalStateException("the server thread did not answer", ex);
        }
    }
}
