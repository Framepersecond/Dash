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
                BanEntry<?> ban = Bukkit.getBanList(BanList.Type.NAME).getBanEntry(subject.name());
                if (ban != null) {
                    out.add(new ServerListsProvider.Entry("ban", subject.name(), subject.uuid(), String.valueOf(ban.getReason()), String.valueOf(ban.getSource()),
                            ban.getCreated() == null ? 0 : ban.getCreated().getTime(), ban.getExpiration() == null ? 0 : ban.getExpiration().getTime()));
                }
            }
            for (OfflinePlayer player : Bukkit.getWhitelistedPlayers()) {
                boolean byName = subject.hasName() && player.getName() != null && player.getName().equalsIgnoreCase(subject.name());
                boolean byUuid = subject.hasUuid() && player.getUniqueId().toString().equalsIgnoreCase(subject.uuid());
                if (byName || byUuid) {
                    out.add(new ServerListsProvider.Entry("whitelist", player.getName() == null ? "" : player.getName(), player.getUniqueId().toString(), "", "", 0, 0));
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
            if (subject.hasName() && Bukkit.getBanList(BanList.Type.NAME).isBanned(subject.name())) {
                Bukkit.getBanList(BanList.Type.NAME).pardon(subject.name());
                n++;
            }
            for (OfflinePlayer player : new ArrayList<>(Bukkit.getWhitelistedPlayers())) {
                boolean byName = subject.hasName() && player.getName() != null && player.getName().equalsIgnoreCase(subject.name());
                boolean byUuid = subject.hasUuid() && player.getUniqueId().toString().equalsIgnoreCase(subject.uuid());
                if (byName || byUuid) {
                    player.setWhitelisted(false);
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
