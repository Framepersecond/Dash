package dash;

import dash.securitycheck.SecurityPlatform;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import org.bukkit.Bukkit;
import org.bukkit.entity.Player;
import org.bukkit.plugin.java.JavaPlugin;

/** Paper side of {@link SecurityPlatform}: version and cached update state from {@link GithubUpdater}, operator chat lines. */
final class PaperSecurityPlatform implements SecurityPlatform {
    private static final int LINE_LIMIT = 220;
    private final JavaPlugin plugin;

    PaperSecurityPlatform(JavaPlugin plugin) {
        this.plugin = plugin;
    }

    @Override
    public String panelVersion() {
        try {
            return plugin.getDescription().getVersion();
        } catch (RuntimeException ex) {
            return "";
        }
    }

    @Override
    public boolean updateCheckEnabled() {
        GithubUpdater updater = Dash.getGithubUpdater();
        return updater != null && updater.isEnabled();
    }

    @Override
    public long lastUpdateCheck() {
        GithubUpdater updater = Dash.getGithubUpdater();
        return updater == null ? 0L : updater.getLastCheckAt();
    }

    @Override
    public String lastUpdateError() {
        GithubUpdater updater = Dash.getGithubUpdater();
        String error = updater == null ? null : updater.getLastCheckError();
        return error == null ? "" : error;
    }

    @Override
    public boolean updateAvailable() {
        GithubUpdater updater = Dash.getGithubUpdater();
        return updater != null && updater.isEnabled() && updater.isUpdateAvailableCached();
    }

    @Override
    public void notifyOps(String line) {
        if (line == null || line.isBlank() || !plugin.isEnabled()) {
            return;
        }
        String text = line.length() > LINE_LIMIT ? line.substring(0, LINE_LIMIT) : line;
        try {
            Bukkit.getScheduler().runTask(plugin, () -> {
                for (Player online : Bukkit.getOnlinePlayers()) {
                    if (online.isOp()) {
                        Compat.send(online, Component.text("[Dash] ", NamedTextColor.AQUA).append(Component.text(text, NamedTextColor.YELLOW)));
                    }
                }
            });
        } catch (RuntimeException ex) {
            plugin.getLogger().warning("Login alert could not be sent in game: " + ex.getMessage());
        }
    }
}
