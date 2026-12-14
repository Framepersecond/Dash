package dash;

import dash.data.IntelligenceManager;
import dash.feature.FeatureHost;
import dash.security.ConsoleCommandPolicy;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import org.bukkit.Bukkit;
import org.bukkit.entity.Player;
import org.bukkit.plugin.java.JavaPlugin;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.Executors;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.function.BiPredicate;
import java.util.function.Predicate;
import java.util.regex.Pattern;

/**
 * Paper implementation of {@link FeatureHost}: the platform services of the feature modules on top of the plugin's
 * configuration, the audit log, Discord, the Bukkit scheduler and the Intelligence guardrails. Created by
 * AdminWebServer; permission and main-admin checks are passed in so modules get exactly the rules the panel itself applies.
 */
public final class FeatureHostImpl implements FeatureHost {
    private static final Pattern MODULE_ID = Pattern.compile("[a-z][a-z0-9-]{1,31}");
    private static final int INGAME_TEXT_LIMIT = 220;

    private final JavaPlugin plugin;
    private final IntelligenceManager intelligence;
    private final BiPredicate<String, String> permissions;
    private final Predicate<String> mainAdmins;
    private final Predicate<String> existingUsers;
    private final Object configLock = new Object();
    private final ScheduledExecutorService timer = Executors.newSingleThreadScheduledExecutor(runnable -> {
        Thread thread = new Thread(runnable, "Dash-Feature-Timer");
        thread.setDaemon(true);
        return thread;
    });

    public FeatureHostImpl(JavaPlugin plugin, IntelligenceManager intelligence, BiPredicate<String, String> permissions,
            Predicate<String> mainAdmins, Predicate<String> existingUsers) {
        this.existingUsers = existingUsers;
        this.plugin = plugin;
        this.intelligence = intelligence;
        this.permissions = permissions;
        this.mainAdmins = mainAdmins;
    }

    /** Stops the shared timer thread (called when the web server stops). */
    public void close() {
        timer.shutdownNow();
    }

    // ------------------------------------------------------------------ configuration

    @Override
    public String configString(String key, String fallback) {
        synchronized (configLock) {
            return plugin.getConfig().getString(key, fallback);
        }
    }

    @Override
    public boolean configBoolean(String key, boolean fallback) {
        synchronized (configLock) {
            return plugin.getConfig().getBoolean(key, fallback);
        }
    }

    @Override
    public long configLong(String key, long fallback) {
        synchronized (configLock) {
            return plugin.getConfig().getLong(key, fallback);
        }
    }

    @Override
    public void configSet(String key, Object value) {
        synchronized (configLock) {
            plugin.getConfig().set(key, value);
            saveConfigAtomically();
        }
    }

    /** Writes config.yml through a temporary file and an atomic move, so a crash never leaves a half-written file. */
    private void saveConfigAtomically() {
        try {
            Path target = plugin.getDataFolder().toPath().resolve("config.yml");
            Path temp = target.resolveSibling("config.yml.tmp");
            Files.writeString(temp, plugin.getConfig().saveToString(), java.nio.charset.StandardCharsets.UTF_8);
            try {
                Files.move(temp, target, java.nio.file.StandardCopyOption.ATOMIC_MOVE, java.nio.file.StandardCopyOption.REPLACE_EXISTING);
            } catch (java.nio.file.AtomicMoveNotSupportedException ex) {
                Files.move(temp, target, java.nio.file.StandardCopyOption.REPLACE_EXISTING);
            }
        } catch (IOException | RuntimeException ex) {
            warn("config.yml could not be written atomically, using the plain save", ex);
            plugin.saveConfig();
        }
    }

    // ------------------------------------------------------------------ folders

    @Override
    public Path dataDir() {
        return plugin.getDataFolder().toPath();
    }

    @Override
    public Path moduleDataDir(String moduleId) {
        if (moduleId == null || !MODULE_ID.matcher(moduleId).matches()) {
            throw new IllegalArgumentException("invalid module id");
        }
        Path dir = dataDir().resolve("features").resolve(moduleId);
        try {
            Files.createDirectories(dir);
        } catch (IOException ex) {
            warn("Could not create the data folder of feature module " + moduleId, ex);
        }
        return dir;
    }

    @Override
    public Path serverRoot() {
        return Bukkit.getWorldContainer().toPath();
    }

    // ------------------------------------------------------------------ audit and notifications

    @Override
    public void audit(String action, String detail, String actor) {
        audit(action, detail, actor, null);
    }

    @Override
    public void audit(String action, String detail, String actor, String clientIp) {
        WebActionLogger.log(action == null ? "FEATURE" : action.toUpperCase(Locale.ROOT), detail == null ? "" : detail,
                actor == null || actor.isBlank() ? null : actor, clientIp == null || clientIp.isBlank() ? null : clientIp);
    }

    @Override
    public void notifyStaff(String title, String message, Severity severity) {
        Severity level = severity == null ? Severity.INFO : severity;
        String cleanTitle = clean(title, 240);
        String cleanMessage = clean(message, 1_800);
        try {
            DiscordWebhookManager hooks = Dash.getDiscordWebhookManager();
            if (hooks != null) {
                int color = switch (level) {
                    case CRITICAL -> 0xF43F5E;
                    case WARNING -> 0xF59E0B;
                    default -> 0x3B82F6;
                };
                hooks.dispatchEmbed(DiscordWebhookManager.EVENT_AUDIT, cleanTitle, cleanMessage, color);
            }
        } catch (RuntimeException ex) {
            warn("Feature notification could not be sent to Discord", ex);
        }
        boolean ingame;
        List<String> names;
        synchronized (configLock) {
            ingame = plugin.getConfig().getBoolean("notifications.ingame.enabled", true);
            names = plugin.getConfig().getStringList("notifications.ingame.users");
        }
        if (!ingame || !plugin.isEnabled()) {
            return;
        }
        String line = clean(cleanTitle + (cleanMessage.isBlank() ? "" : ": " + cleanMessage), INGAME_TEXT_LIMIT);
        NamedTextColor tone = level == Severity.CRITICAL ? NamedTextColor.RED
                : level == Severity.WARNING ? NamedTextColor.YELLOW : NamedTextColor.GREEN;
        try {
            Bukkit.getScheduler().runTask(plugin, () -> {
                for (Player online : Bukkit.getOnlinePlayers()) {
                    boolean wanted = names.isEmpty()
                            ? online.isOp() || online.hasPermission("dash.ticket.notify")
                            : names.stream().anyMatch(name -> name.equalsIgnoreCase(online.getName()));
                    if (wanted) {
                        online.sendMessage(Component.text("[Dash] ", NamedTextColor.AQUA).append(Component.text(line, tone)));
                    }
                }
            });
        } catch (RuntimeException ex) {
            warn("Feature notification could not be sent in game", ex);
        }
    }

    private static String clean(String value, int max) {
        if (value == null) {
            return "";
        }
        StringBuilder out = new StringBuilder(Math.min(value.length(), max));
        for (int i = 0; i < value.length() && out.length() < max; i++) {
            char c = value.charAt(i);
            out.append(Character.isISOControl(c) || c == '§' ? ' ' : c);
        }
        return out.toString().trim();
    }

    // ------------------------------------------------------------------ scheduling

    @Override
    public void runOnServerThread(Runnable task) {
        if (!plugin.isEnabled()) {
            return;
        }
        try {
            Bukkit.getScheduler().runTask(plugin, task);
        } catch (RuntimeException ex) {
            warn("A feature task could not be scheduled on the server thread", ex);
        }
    }

    @Override
    public void runLater(Runnable task, long delayMillis) {
        try {
            timer.schedule(() -> {
                try {
                    task.run();
                } catch (RuntimeException ex) {
                    warn("A delayed feature task failed", ex);
                }
            }, Math.max(0L, delayMillis), TimeUnit.MILLISECONDS);
        } catch (RejectedExecutionException ignored) {
            // shutting down
        }
    }

    // ------------------------------------------------------------------ people and permissions

    @Override
    public boolean isMainAdmin(String user) {
        return user != null && !user.isBlank() && mainAdmins.test(user);
    }

    @Override
    public boolean userExists(String user) {
        return user != null && !user.isBlank() && existingUsers.test(user);
    }

    @Override
    public boolean hasPermission(String user, String permission) {
        return user != null && !user.isBlank() && permission != null && !permission.isBlank()
                && permissions.test(user, permission);
    }

    @Override
    public String currentUser() {
        String actor = WebActionLogger.currentActor();
        return actor == null ? "" : actor;
    }

    @Override
    public List<String> onlinePlayers() {
        List<String> names = new ArrayList<>();
        for (Player player : Bukkit.getOnlinePlayers()) {
            names.add(player.getName());
        }
        return names;
    }

    // ------------------------------------------------------------------ guarded operations

    @Override
    public Guard checkGuardrails(String action, String user, String reason, Map<String, String> params) {
        IntelligenceManager.GuardDecision decision = intelligence.authorizeAction(action, user, reason,
                Bukkit.getOnlinePlayers().size(), params == null ? Map.of() : params);
        if (decision.allowed()) {
            return Guard.allow();
        }
        String message = decision.message() == null ? "" : decision.message();
        return new Guard(false, message, message.toLowerCase(Locale.ROOT).contains("reason is required"));
    }

    @Override
    public CommandResult runConsoleCommand(String command, String actor, String reason) {
        String text = command == null ? "" : command.trim();
        while (text.startsWith("/")) {
            text = text.substring(1).trim();
        }
        String problem = ConsoleCommandPolicy.problem(text);
        if (problem != null) {
            return new CommandResult(false, problem);
        }
        String extra = ConsoleCommandPolicy.requiredExtraPermission(text);
        if (!hasPermission(actor, "dash.web.console.command") || (extra != null && !hasPermission(actor, extra))) {
            audit("COMMAND_BLOCKED", "missing=" + (extra == null ? "dash.web.console.command" : extra) + " command="
                    + ConsoleCommandPolicy.maskForLog(text), actor);
            return new CommandResult(false, "This command needs the additional permission "
                    + (extra == null ? "dash.web.console.command" : extra) + ".");
        }
        Guard guard = checkGuardrails("command", actor, reason, Map.of("cmd", text));
        if (!guard.allowed()) {
            audit("ACTION_GUARDRAIL", "action=command actor=" + actor + " result=" + guard.message(), actor);
            return new CommandResult(false, guard.message());
        }
        final String finalText = text;
        runOnServerThread(() -> {
            ConsoleLogAppender.recordCommand(finalText);
            Bukkit.dispatchCommand(Bukkit.getConsoleSender(), finalText);
            WebActionLogger.log("COMMAND", "cmd=" + ConsoleCommandPolicy.maskForLog(finalText) + " via feature module",
                    actor == null || actor.isBlank() ? null : actor, null);
        });
        return new CommandResult(true, "Command sent.");
    }

    // ------------------------------------------------------------------ logging

    @Override
    public void info(String message) {
        plugin.getLogger().info(message);
    }

    @Override
    public void warn(String message, Throwable error) {
        if (error == null) {
            plugin.getLogger().warning(message);
        } else {
            plugin.getLogger().log(java.util.logging.Level.WARNING, message, error);
        }
    }
}
