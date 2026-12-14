package dash;

import dash.data.AutopilotEngine;
import dash.data.AutopilotModels;
import dash.data.AutopilotModels.ActionOutcome;
import dash.data.AutopilotModels.AutopilotEvent;
import dash.data.AutopilotModels.Evaluation;
import dash.data.AutopilotModels.Settings;
import dash.data.AutopilotNotifications;
import dash.data.IntelligenceManager;
import dash.web.AutopilotApi;
import dash.web.AutopilotUi;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import org.bukkit.Bukkit;
import org.bukkit.entity.Player;
import org.bukkit.plugin.java.JavaPlugin;

import java.lang.management.ManagementFactory;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.OptionalLong;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;

/**
 * Paper side of the Autopilot: creates the engine from the intelligence manager, supplies the platform callbacks
 * (log and artifacts come from the manager; configuration, runtime facts, notifications and the restart are here) and
 * owns the single background thread that evaluates every 60 seconds, starting 90 seconds after the server came up.
 */
public final class AutopilotHost {
    /** Config switch for the in-game message to online operators. */
    public static final String INGAME_KEY = "notifications.ingame.autopilot";
    private static final int INGAME_TEXT_LIMIT = 220;

    private final JavaPlugin plugin;
    private final AutopilotEngine engine;
    private final AutopilotNotifications notifications;
    private final Object configLock = new Object();
    private final long jvmStart;
    private final ExecutorService manual = Executors.newSingleThreadExecutor(runnable -> {
        Thread thread = new Thread(runnable, "Dash-Autopilot-Manual");
        thread.setDaemon(true);
        return thread;
    });
    private volatile boolean closed;

    public AutopilotHost(JavaPlugin plugin, IntelligenceManager manager) {
        this.plugin = plugin;
        long start;
        try {
            start = ManagementFactory.getRuntimeMXBean().getStartTime();
        } catch (RuntimeException ex) {
            start = System.currentTimeMillis();
        }
        this.jvmStart = start;
        this.notifications = new AutopilotNotifications(this::sendDiscord, this::sendInGame, this::audit,
                null, () -> TimeUnit.MINUTES.toMillis(engineCooldownMinutes()));
        this.engine = manager.createAutopilotEngine(this::config, new HostRuntime(), notifications, this::restart);
    }

    public AutopilotEngine engine() {
        return engine;
    }

    /** Starts the evaluation thread; the first pass runs once the log has had time to settle. */
    public void start() {
        if (closed) return;
        engine.start();
        AutopilotUi.setPresenceSource(this::presence);
        plugin.getLogger().info("[Autopilot] Watching the server log (mode " + engine.settings().mode() + ").");
    }

    /** Stops the thread and withdraws the presence source; safe to call twice. */
    public void close() {
        if (closed) return;
        closed = true;
        AutopilotUi.setPresenceSource(null);
        engine.close();
        manual.shutdownNow();
    }

    // ------------------------------------------------------------------ configuration

    /**
     * Reads a key at the moment of use. Reads and the web layer's writes share one lock, so the evaluation thread
     * never sees a half-written section. Without the Intelligence feature the Autopilot stays off.
     */
    private String config(String key, String fallback) {
        if (Settings.KEY_MODE.equals(key) && !FeatureFlags.enabled("intelligence")) return "OFF";
        synchronized (configLock) {
            try {
                return plugin.getConfig().getString(key, fallback);
            } catch (RuntimeException ex) {
                return fallback;
            }
        }
    }

    private int engineCooldownMinutes() {
        return engine == null ? 15 : engine.settings().cooldownMinutes();
    }

    /** Writes validated {@code autopilot.*} values and saves once. Switching to OFF also cancels the queue at once. */
    public void applyConfig(Map<String, Object> values, String actor) {
        synchronized (configLock) {
            for (Map.Entry<String, Object> entry : values.entrySet()) {
                plugin.getConfig().set(entry.getKey(), entry.getValue());
            }
            plugin.saveConfig();
        }
        Object mode = values.get(Settings.KEY_MODE);
        if (mode != null && AutopilotModels.Mode.OFF.name().equalsIgnoreCase(String.valueOf(mode))) {
            // Cancelling takes the engine lock, which an evaluation may hold: wait only briefly for it, so the answer
            // normally already shows the cancelled queue, but a long evaluation never blocks the web thread.
            try {
                Future<?> cancelled = manual.submit(() -> engine.cancelQueued("Autopilot was switched off by " + actor + "."));
                try {
                    cancelled.get(1, TimeUnit.SECONDS);
                } catch (InterruptedException ex) {
                    Thread.currentThread().interrupt();
                } catch (ExecutionException | TimeoutException ignored) {
                    // the next evaluation cancels the queue anyway
                }
            } catch (RuntimeException ignored) {
                // closing: the next evaluation cancels the queue anyway
            }
        }
    }

    // ------------------------------------------------------------------ manual evaluation

    /** Runs one evaluation now on the helper thread and waits briefly; the page keeps polling when it takes longer. */
    public String runNow(String actor) {
        if (closed) return "Autopilot is shutting down.";
        if (engine.settings().mode() == AutopilotModels.Mode.OFF) return "Autopilot is off. Switch it on to check now.";
        Future<Evaluation> future;
        try {
            future = manual.submit(engine::evaluate);
        } catch (RuntimeException ex) {
            return "Autopilot is busy. Try again in a moment.";
        }
        try {
            Evaluation evaluation = future.get(8, TimeUnit.SECONDS);
            if (evaluation.skipped()) return evaluation.skipReason();
            long issues = evaluation.analysis().diagnoses().stream().filter(AutopilotEngine::isIssue).count();
            return issues == 0 ? "Check finished: no issues found." : "Check finished: "
                    + issues + (issues == 1 ? " issue" : " issues") + " found.";
        } catch (TimeoutException ex) {
            return "The check is still running. The page updates when it is done.";
        } catch (Exception ex) {
            return "The check could not run: " + (ex.getMessage() == null ? "internal error" : ex.getMessage());
        }
    }

    // ------------------------------------------------------------------ presence

    private AutopilotUi.Presence presence() {
        AutopilotModels.Status status = engine.status();
        boolean off = status.mode() == AutopilotModels.Mode.OFF;
        return new AutopilotUi.Presence(true, off ? 0 : status.openDiagnoses(), AutopilotApi.badgeCount(status),
                status.mode().name(), status.headline());
    }

    // ------------------------------------------------------------------ platform callbacks

    private final class HostRuntime implements AutopilotModels.RuntimeInfo {
        @Override
        public String bootId() {
            return String.valueOf(jvmStart);
        }

        @Override
        public long bootStartedAt() {
            return jvmStart;
        }

        @Override
        public boolean busy() {
            dash.data.BackupManager backups = Dash.getBackupManager();
            return backups != null && backups.isBusy();
        }

        @Override
        public int onlinePlayers() {
            try {
                return Bukkit.getOnlinePlayers().size();
            } catch (RuntimeException ex) {
                return 0;
            }
        }

        @Override
        public java.util.OptionalDouble tps() {
            try {
                double[] tps = Bukkit.getTPS();
                return tps.length == 0 ? java.util.OptionalDouble.empty() : java.util.OptionalDouble.of(Math.min(20.0, tps[0]));
            } catch (RuntimeException | LinkageError ex) {
                return java.util.OptionalDouble.empty();
            }
        }

        @Override
        public OptionalLong usableDiskBytes() {
            try {
                return OptionalLong.of(Bukkit.getWorldContainer().getUsableSpace());
            } catch (RuntimeException ex) {
                return OptionalLong.empty();
            }
        }
    }

    /** The panel's restart: the same call the restart button uses, scheduled a few seconds ahead. */
    private ActionOutcome restart(String actor) {
        if (closed || !plugin.isEnabled()) return ActionOutcome.fail("The plugin is shutting down.");
        try {
            Bukkit.getScheduler().runTaskLater(plugin, () -> {
                WebActionLogger.log("RESTART", "Server restart initiated by the Autopilot (" + actor + ")", actor, null);
                Bukkit.spigot().restart();
            }, 20L * 5L);
            return ActionOutcome.ok("Restart scheduled in 5 seconds.");
        } catch (RuntimeException ex) {
            return ActionOutcome.fail("Restart could not be scheduled: " + ex.getMessage());
        }
    }

    // ------------------------------------------------------------------ notifications

    private List<String> secrets() {
        List<String> secrets = new ArrayList<>();
        try {
            secrets.add(plugin.getConfig().getString("bridge.secret", ""));
            secrets.add(plugin.getConfig().getString("setup-discord-webhook-url", ""));
            secrets.add(plugin.getConfig().getString("discord.webhook_url", ""));
            DiscordWebhookManager hooks = Dash.getDiscordWebhookManager();
            if (hooks != null) hooks.getWebhooks().forEach(entry -> secrets.add(entry.url()));
        } catch (RuntimeException ignored) {
            // best effort: the pattern based redaction still runs
        }
        return secrets;
    }

    /** Secrets the web layer must never print (bridge secret, webhook URLs). */
    public List<String> redactionList() {
        return secrets();
    }

    private static String clean(String value, int max) {
        if (value == null) return "";
        StringBuilder out = new StringBuilder(Math.min(value.length(), max));
        for (int i = 0; i < value.length() && out.length() < max; i++) {
            char c = value.charAt(i);
            out.append(Character.isISOControl(c) || c == '§' ? ' ' : c);
        }
        return out.toString().trim();
    }

    private void sendDiscord(AutopilotEvent event) {
        DiscordWebhookManager hooks = Dash.getDiscordWebhookManager();
        if (hooks == null) return;
        List<String> secrets = secrets();
        String title = AutopilotApi.redact(clean("Autopilot · " + event.title(), 240), secrets);
        String text = AutopilotApi.redact(clean(event.message(), 1_800), secrets);
        hooks.dispatchEmbed(DiscordWebhookManager.EVENT_AUTOPILOT, title, text, color(event));
    }

    private static int color(AutopilotEvent event) {
        return switch (event.kind()) {
            case ACTION_EXECUTED, VERIFIED -> 0x10B981;
            case APPROVAL_NEEDED -> 0x3B82F6;
            case UNDO -> 0x94A3B8;
            case ESCALATION, ACTION_FAILED -> 0xF43F5E;
            default -> "critical".equalsIgnoreCase(event.severity()) ? 0xF43F5E : 0xF59E0B;
        };
    }

    /** One short chat line to online operators; the scheduler hop keeps Bukkit calls on the server thread. */
    private void sendInGame(AutopilotEvent event) {
        Recipients view = new Recipients();
        if (!view.enabled || closed || !plugin.isEnabled()) return;
        String text = AutopilotApi.redact(clean(event.title() + (event.message().isBlank() ? "" : ": " + event.message()),
                INGAME_TEXT_LIMIT), secrets());
        NamedTextColor tone = switch (event.kind()) {
            case ACTION_EXECUTED, VERIFIED -> NamedTextColor.GREEN;
            case ESCALATION, ACTION_FAILED -> NamedTextColor.RED;
            default -> NamedTextColor.YELLOW;
        };
        Bukkit.getScheduler().runTask(plugin, () -> {
            for (Player online : Bukkit.getOnlinePlayers()) {
                if (!view.wants(online)) continue;
                online.sendMessage(Component.text("[Dash] ", NamedTextColor.AQUA)
                        .append(Component.text("Autopilot · " + text, tone)));
            }
        });
    }

    /** Recipient rules shared with the ticket alerts: the configured names, else operators. */
    private final class Recipients {
        final boolean enabled;
        final List<String> names;

        Recipients() {
            boolean on;
            List<String> recipients;
            synchronized (configLock) {
                on = plugin.getConfig().getBoolean("notifications.ingame.enabled", true)
                        && plugin.getConfig().getBoolean(INGAME_KEY, true);
                recipients = plugin.getConfig().getStringList("notifications.ingame.users");
            }
            this.enabled = on;
            this.names = recipients;
        }

        boolean wants(Player player) {
            if (!names.isEmpty()) return names.stream().anyMatch(name -> name.equalsIgnoreCase(player.getName()));
            return player.isOp() || player.hasPermission("dash.autopilot.notify") || player.hasPermission("dash.ticket.notify");
        }
    }

    private void audit(String actor, String action, String detail) {
        WebActionLogger.log(action == null ? "AUTOPILOT" : action.toUpperCase(Locale.ROOT), detail, actor, "");
    }
}
