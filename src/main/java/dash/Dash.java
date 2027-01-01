package dash;

import net.kyori.adventure.platform.bukkit.BukkitAudiences;
import org.bukkit.Bukkit;
import org.bukkit.plugin.java.JavaPlugin;
import org.bukkit.scheduler.BukkitTask;
import dash.bridge.ConsoleCatcher;
import dash.bridge.BridgeSecurity;
import dash.data.BackupManager;
import dash.data.PlayerDataManager;
import dash.data.AuditDataManager;
import dash.data.GuardianDataManager;
import dash.data.ScheduledTaskManager;
import dash.api.ApiKeyStore;
import dash.api.BukkitReadApi;
import dash.api.DashApiProvider;
import dash.api.DashReadApi;
import dash.security.FilePermissions;

import java.time.Duration;
import java.time.ZonedDateTime;
import java.time.format.DateTimeFormatter;

public class Dash extends JavaPlugin {

    private static Dash instance;
    private BukkitTask killTask;
    private AdminWebServer webServer;
    private static StatsCollector statsCollector;
    private static PlayerDataManager playerDataManager;
    private static BackupManager backupManager;
    private static RegistrationManager registrationManager;
    private static RegistrationApprovalManager registrationApprovalManager;
    private static DiscordWebhookManager discordWebhookManager;
    private static AuditDataManager auditDataManager;
    private static GuardianDataManager guardianDataManager;
    private static ScheduledTaskManager scheduledTaskManager;
    private static GithubUpdater githubUpdater;
    private static int webPort;
    private BukkitAudiences adventure;
    private BukkitTask updaterScanTask;

    @Override
    public void onLoad() {
        dash.pumpkin.Pumpkin.prepareCore(getLogger());
    }

    @Override
    public void onEnable() {
        instance = this;
        saveDefaultConfig();
        getConfig().addDefault("bridge.enabled", true);
        getConfig().addDefault("bridge.secret", "");
        getConfig().addDefault("bridge.master_url", "");
        getConfig().addDefault("server-ip", "");
        getConfig().addDefault("ssl-enabled", false);
        getConfig().addDefault("panel-url", "");
        getConfig().addDefault("report-url", "");
        getConfig().addDefault("discord.webhook_url", "");
        getConfig().addDefault("updater.github-repo", "Framepersecond/Dash");
        getConfig().addDefault("updater.enabled", true);
        getConfig().addDefault("updater.check-interval-hours", 2);
        getConfig().addDefault("autopilot.mode", "SUGGEST");
        getConfig().addDefault("autopilot.min-confidence", 90);
        getConfig().addDefault("autopilot.max-actions-per-day", 3);
        getConfig().addDefault("autopilot.cooldown-minutes", 15);
        getConfig().addDefault("autopilot.allow-restart", false);
        getConfig().addDefault("autopilot.quiet-hours", "");
        getConfig().addDefault("autopilot.reject-snooze", "24h");
        getConfig().addDefault("notifications.ingame.autopilot", true);
        getConfig().options().copyDefaults(true);
        ensureSecureBridgeSecret();
        saveConfig();
        FilePermissions.ownerReadWrite(getDataFolder().toPath().resolve("config.yml"));

        webPort = getConfig().getInt("port", 8080);
        WebActionLogger.init(getLogger());

        if (getConfig().getBoolean("bridge.enabled", true)) {
            ConsoleCatcher.register();
            getLogger().info("NeoBridge mode enabled.");
        }
        Compat.start(this);
        this.adventure = BukkitAudiences.create(this);
        migrateBetaFlags();
        logStartupBetaBanner();

        playerDataManager = new PlayerDataManager(this);
        backupManager = new BackupManager(this);
        registrationManager = new RegistrationManager();
        registrationApprovalManager = new RegistrationApprovalManager();
        auditDataManager = new AuditDataManager(this);
        guardianDataManager = new GuardianDataManager(
                getDataFolder().toPath(),
                task -> Bukkit.getScheduler().runTaskAsynchronously(this, task),
                msg -> getLogger().warning(msg));
        discordWebhookManager = new DiscordWebhookManager(this);
        dash.rotation.WebhookStore.Holder.install(PaperWebhookStore.INSTANCE);
        dash.guide.GuideFacts.Holder.install(new PaperGuideFacts());
        scheduledTaskManager = new ScheduledTaskManager(this);
        githubUpdater = new GithubUpdater(this);

        WebActionLogger.setAuditManager(auditDataManager);
        WebActionLogger.setDiscordWebhookManager(discordWebhookManager);

        // The internal Dash AI is gone: remove its stored provider key once (and leave one audit line).
        java.util.List<String> removedAiFiles = dash.mcp.LegacyAiCleanup.removeProviderSecrets(getDataFolder().toPath());
        if (!removedAiFiles.isEmpty()) {
            WebActionLogger.log("AI_REMOVED", dash.mcp.LegacyAiCleanup.auditDetail(removedAiFiles));
        }
        if (getConfig().isSet("features.ai")) {
            getConfig().set("features.ai", null);
            saveConfig();
        }

        WebAuth webAuth = new WebAuth(this);
        if (webAuth.isSetupRequired()) {
            SetupNotifier setupNotifier = new SetupNotifier(this, registrationManager);
            getServer().getPluginManager().registerEvents(setupNotifier, this);
            setupNotifier.start();
            setupNotifier.sendDiscordSetupNotificationIfConfigured();
        }

        statsCollector = new StatsCollector(this);
        statsCollector.start();

        // Publish the read-only API. This happens regardless of whether the
        // HTTP API is enabled, so plugins on this server can integrate in
        // process without any network surface being opened at all.
        DashReadApi readApi = new BukkitReadApi();
        DashApiProvider.install(readApi);
        getServer().getServicesManager().register(DashReadApi.class, readApi, this,
                org.bukkit.plugin.ServicePriority.Normal);

        dash.modules.ModulesModule.platform(tick -> new PaperModulePlatform(this, tick));
        webServer = new AdminWebServer(this, webPort);
        webServer.start();
        // After the web server: a busy port must not stop the Autopilot, and the pages read its state lazily.
        webServer.startAutopilot();
        // Feature modules (dash.feature) start last: their routes are already mounted, their jobs get a running panel.
        webServer.startFeatures();

        startUpdaterSchedule();

        if (dash.pumpkin.Pumpkin.active()) {
            dash.pumpkin.PumpkinTeleports.start(this);
            dash.pumpkin.PumpkinMenus.start(this);
            dash.pumpkin.PumpkinItems.start(this);
            dash.pumpkin.PumpkinStore.start(this);
            dash.pumpkin.Pumpkin.watchConnections(this);
        }
        getServer().getPluginManager().registerEvents(new FreezeManager(), this);
        DiscordWebhookChatListener.register(this);
        getServer().getPluginManager().registerEvents(new GuardianBukkitListener(guardianDataManager), this);
        getServer().getPluginManager().registerEvents(new DashIngameUi(this), this);

        dash.cmd.CmdPlatform cmdPlatform = new PaperCmdPlatform(this);
        dash.cmd.CmdPlatform.Holder.install(cmdPlatform);
        DashCommand dashCommand = new DashCommand(this, cmdPlatform);
        getCommand("dash").setExecutor(dashCommand);
        getCommand("dash").setTabCompleter(dashCommand);
        getServer().getPluginManager().registerEvents(new DashJoinNotice(this, cmdPlatform), this);

        getLogger().info("Dash Admin started on port " + webPort);

        if (discordWebhookManager != null) {
            discordWebhookManager.dispatchEmbed(
                    DiscordWebhookManager.EVENT_SERVER_START_STOP,
                    "Server Started", "The Minecraft server is now online.", 0x10B981);
        }
    }

    /**
     * Intelligence, Maintenance and Guardian left the beta in 5.0. Installs that never opted in had them switched off
     * only because of the beta gate, so switch them on once (except for the minimal setup profile) and drop the key.
     */
    private void migrateBetaFlags() {
        if (!getConfig().isSet("beta.enabled")) return;
        boolean minimal = "minimal".equals(getConfig().getString("setup.profile", "full"));
        if (!minimal && !getConfig().getBoolean("beta.enabled", false)) {
            for (String id : new String[]{"intelligence", "maintenance", "guardian"}) {
                getConfig().set("features." + id + ".enabled", true);
            }
        }
        getConfig().set("beta.enabled", null);
        saveConfig();
    }

    private void logStartupBetaBanner() {
        StartupBanner.lines(getDescription().getVersion()).forEach(getLogger()::info);
    }

    public BukkitAudiences adventure() {
        return this.adventure;
    }

    public static StatsCollector getStatsCollector() {
        return statsCollector;
    }

    private static dash.api.ApiKeyStore apiKeyStore;

    /**
     * The read-only API key store, created on first use.
     *
     * <p>Deliberately a single instance: the store serialises its own writes,
     * so two instances over the same file could interleave and lose a key.
     */
    public static dash.api.ApiKeyStore getApiKeyStore() {
        if (apiKeyStore == null) {
            apiKeyStore = dash.api.ApiKeyStore.forFile(
                    getPlugin(Dash.class).getDataFolder().toPath().resolve("api-keys.txt"));
        }
        return apiKeyStore;
    }

    public static PlayerDataManager getPlayerDataManager() {
        return playerDataManager;
    }

    public static BackupManager getBackupManager() {
        return backupManager;
    }

    public static RegistrationManager getRegistrationManager() {
        return registrationManager;
    }

    public static RegistrationApprovalManager getRegistrationApprovalManager() {
        return registrationApprovalManager;
    }

    public static Dash getInstance() {
        return instance;
    }

    public static DiscordWebhookManager getDiscordWebhookManager() {
        return discordWebhookManager;
    }

    public static AuditDataManager getAuditDataManager() {
        return auditDataManager;
    }

    private void ensureSecureBridgeSecret() {
        String secret = getConfig().getString("bridge.secret", "").trim();
        if (secret.isBlank() || "your-super-secret-key".equals(secret)) {
            getConfig().set("bridge.secret", BridgeSecurity.generateSecret());
            getLogger().warning("Generated a new random NeoBridge secret because the configured value was empty or insecure.");
        }
    }

    public static GuardianDataManager getGuardianDataManager() {
        return guardianDataManager;
    }

    public static ScheduledTaskManager getScheduledTaskManager() {
        return scheduledTaskManager;
    }

    public static GithubUpdater getGithubUpdater() {
        return githubUpdater;
    }

    public static int getWebPort() {
        return webPort;
    }

    @Override
    public void onDisable() {
        dash.cmd.CmdPlatform.Holder.clear();
        if (dash.pumpkin.Pumpkin.active()) {
            shutdownStep("plugin watch", () -> dash.pumpkin.PumpkinStore.stop(this));
        }
        // Stop the web panel first. If any later step throws, the HTTP server must not stay online as a zombie that
        // still accepts connections but can no longer answer them. Every step is isolated for the same reason.
        shutdownStep("feature modules", () -> {
            if (webServer != null) {
                webServer.stopFeatures();
            }
        });
        shutdownStep("autopilot", () -> {
            if (webServer != null) {
                webServer.stopAutopilot();
            }
        });
        shutdownStep("web server", () -> {
            if (webServer != null) {
                webServer.stop();
            }
        });
        // Withdraw the API, so integrations stop seeing a live handle
        // bound to a server that is going away.
        shutdownStep("api", DashApiProvider::uninstall);
        shutdownStep("webhook store", () -> dash.rotation.WebhookStore.Holder.uninstall(PaperWebhookStore.INSTANCE));
        shutdownStep("services", () -> getServer().getServicesManager().unregisterAll(this));
        shutdownStep("scheduled tasks", () -> {
            if (scheduledTaskManager != null) {
                scheduledTaskManager.close();
            }
        });
        shutdownStep("player data", () -> {
            if (playerDataManager != null) {
                playerDataManager.close();
            }
        });
        shutdownStep("audit data", () -> {
            if (auditDataManager != null) {
                auditDataManager.close();
            }
        });
        shutdownStep("guardian data", () -> {
            if (guardianDataManager != null) {
                guardianDataManager.close();
            }
        });
        shutdownStep("backups", () -> {
            if (backupManager != null) {
                backupManager.stop();
            }
        });
        shutdownStep("adventure", () -> {
            if (this.adventure != null) {
                this.adventure.close();
                this.adventure = null;
            }
        });
        shutdownStep("stats", () -> {
            if (statsCollector != null) {
                statsCollector.stop();
            }
        });
        shutdownStep("kill task", () -> {
            if (killTask != null) {
                killTask.cancel();
            }
        });
        shutdownStep("updater schedule", this::stopUpdaterSchedule);
        // Apply any staged update: delete the running jar and rename the staged file to Dash.jar
        shutdownStep("staged update", () -> {
            if (githubUpdater != null) {
                githubUpdater.applyUpdateOnShutdown();
            }
        });
        shutdownStep("discord notice", () -> {
            if (discordWebhookManager != null) {
                discordWebhookManager.dispatchEmbed(
                        DiscordWebhookManager.EVENT_SERVER_START_STOP,
                        "Server Stopped", "The Minecraft server has been shut down.", 0xF43F5E);
            }
        });
        getLogger().info("Dash Admin stopped");
    }

    private void shutdownStep(String name, Runnable step) {
        try {
            step.run();
        } catch (Throwable ex) {
            getLogger().warning("Shutdown step '" + name + "' failed: " + ex);
        }
    }

    private void startUpdaterSchedule() {
        stopUpdaterSchedule();
        if (githubUpdater == null || !githubUpdater.isEnabled()) {
            return;
        }

        final int intervalHours = githubUpdater.checkIntervalHours();
        final long periodTicks = intervalHours * 60L * 60L * 20L;
        // Shortly after startup, then every interval: an operator who restarts rarely still learns about releases early.
        final long initialDelayTicks = 2L * 60L * 20L;
        updaterScanTask = Bukkit.getScheduler().runTaskTimerAsynchronously(this, this::runUpdaterScan,
                initialDelayTicks, periodTicks);

        ZonedDateTime nextRun = ZonedDateTime.now().plusSeconds(Math.max(1L, initialDelayTicks / 20L));
        getLogger().info("[Updater] Scheduled update scan every " + intervalHours + " hours. Next scan at "
                + nextRun.format(DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss z")) + ".");
    }

    private void stopUpdaterSchedule() {
        if (updaterScanTask != null) {
            updaterScanTask.cancel();
            updaterScanTask = null;
        }
    }

    private void runUpdaterScan() {
        try {
            if (githubUpdater == null || !githubUpdater.isEnabled()) {
                return;
            }
            if (!githubUpdater.isUpdateAvailable()) {
                return;
            }
            if (githubUpdater.isUpdatePrepared()) {
                // Already staged — no need to re-download
                return;
            }
            getLogger().info("[Dash] New version available. Auto-downloading update in the background...");
            boolean ok = githubUpdater.downloadUpdate();
            if (!ok) {
                getLogger().warning("[Dash] Auto-download failed. You can retry from the admin panel under Updates.");
            }
        } catch (Exception ex) {
            getLogger().warning("[Updater] Scheduled update scan failed: " + ex.getMessage());
        }
    }

    private long computeDelayToNextTwoHourBoundaryTicks() {
        ZonedDateTime now = ZonedDateTime.now();
        ZonedDateTime next = now.withMinute(0).withSecond(0).withNano(0);
        if ((next.getHour() % 2) != 0) {
            next = next.plusHours(1);
        }
        if (!next.isAfter(now)) {
            next = next.plusHours(2);
        }

        long secondsUntilNext = Math.max(1L, Duration.between(now, next).getSeconds());
        return Math.max(20L, secondsUntilNext * 20L);
    }
}
