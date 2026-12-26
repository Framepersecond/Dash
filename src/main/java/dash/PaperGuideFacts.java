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

    @Override
    public void whitelist(boolean on) {
        Dash self = Dash.getInstance();
        if (Bukkit.isPrimaryThread()) {
            Bukkit.setWhitelist(on);
        } else {
            try {
                Bukkit.getScheduler().callSyncMethod(self, () -> {
                    Bukkit.setWhitelist(on);
                    return null;
                }).get(10, java.util.concurrent.TimeUnit.SECONDS);
            } catch (Exception ex) {
                throw new IllegalStateException("The whitelist could not be switched", ex);
            }
        }
    }

    @Override
    public int backupHours() {
        dash.data.BackupManager m = Dash.getBackupManager();
        return m == null ? -1 : m.getScheduleHours();
    }

    @Override
    public void backupHours(int hours) {
        dash.data.BackupManager m = Dash.getBackupManager();
        if (hours == 0) {
            m.stopSchedule();
        } else {
            m.startSchedule(hours);
        }
    }

    @Override
    public String menu() {
        return FeatureFlags.setupProfile();
    }

    @Override
    public void menu(String profile) {
        FeatureFlags.applySetupPreset(profile);
    }

    @Override
    public java.util.Map<String, Boolean> menuFlags() {
        java.util.Map<String, Boolean> out = new java.util.LinkedHashMap<>();
        for (String id : FeatureFlags.IDS) {
            out.put(id, FeatureFlags.configured(id));
        }
        out.put("advanced", FeatureFlags.configured("advanced"));
        return out;
    }

    @Override
    public boolean webhookAllowed(String url) {
        return dash.security.DiscordWebhookPolicy.isAllowed(url);
    }

    @Override
    public boolean addWebhook(String url, java.util.List<String> events) {
        DiscordWebhookManager m = Dash.getDiscordWebhookManager();
        java.util.List<DiscordWebhookManager.WebhookEntry> all = new java.util.ArrayList<>(m.getWebhooks());
        if (all.stream().anyMatch(w -> w.url().equals(url))) {
            return false;
        }
        all.add(new DiscordWebhookManager.WebhookEntry(url, events));
        m.saveWebhooks(all);
        return true;
    }

    @Override
    public void removeWebhook(String url) {
        DiscordWebhookManager m = Dash.getDiscordWebhookManager();
        m.saveWebhooks(m.getWebhooks().stream().filter(w -> !w.url().equals(url)).toList());
    }
}
