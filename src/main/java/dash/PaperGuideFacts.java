package dash;

import dash.guide.GuideFacts;
import org.bukkit.Bukkit;

/** What only Paper can tell the setup guide: the server whitelist, the Discord webhooks and what a restart does. */
final class PaperGuideFacts implements GuideFacts {
    @Override
    public Boolean whitelistEnforced() {
        try {
            return Bukkit.hasWhitelist();
        } catch (RuntimeException ex) {
            return null;
        }
    }

    @Override
    public int discordWebhooks() {
        DiscordWebhookManager m = Dash.getDiscordWebhookManager();
        return m == null ? -1 : m.getWebhooks().size();
    }

    @Override
    public String restartMode() {
        Dash self = Dash.getInstance();
        if (self == null) {
            return "";
        }
        String script = "";
        try {
            java.io.File yml = new java.io.File(Bukkit.getWorldContainer(), "spigot.yml");
            if (yml.isFile()) {
                script = org.bukkit.configuration.file.YamlConfiguration.loadConfiguration(yml).getString("settings.restart-script", "");
            }
        } catch (RuntimeException ignored) {
            // unknown: treated as no script
        }
        return dash.restart.RestartMode.detect(self.getConfig().getString("bridge.restart_url", ""), script, Bukkit.getWorldContainer());
    }
}
