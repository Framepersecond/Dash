package dash;

import dash.api.TokenApiBackend;
import dash.data.AuditDataManager;
import dash.data.AutopilotEngine;
import dash.data.BackupManager;
import dash.data.GuardianDataManager;
import dash.feature.FeatureHost;
import net.kyori.adventure.text.Component;
import org.bukkit.BanList;
import org.bukkit.Bukkit;
import org.bukkit.OfflinePlayer;
import org.bukkit.entity.Player;
import org.bukkit.plugin.java.JavaPlugin;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.Callable;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import java.util.function.Supplier;

/**
 * Paper side of the token API ({@link dash.api.TokenApiV1}): kicking players, the ban list, the whitelist, the
 * console, backups and the panel's data stores. Everything that touches game state runs on the server thread and
 * is waited for with a bounded timeout, so an HTTP thread never blocks for long and never touches Bukkit directly.
 * People, permissions, guardrails and the audit log come from the panel's {@link FeatureHostImpl}, so tokens follow
 * exactly the rules the panel itself applies.
 */
public final class PaperTokenApiBackend implements TokenApiBackend {

    private static final long SYNC_TIMEOUT_SECONDS = 8L;

    private final JavaPlugin plugin;
    private final FeatureHost host;
    private final Supplier<AutopilotHost> autopilot;

    public PaperTokenApiBackend(JavaPlugin plugin, FeatureHost host, Supplier<AutopilotHost> autopilot) {
        this.plugin = plugin;
        this.host = host;
        this.autopilot = autopilot;
    }

    // ------------------------------------------------------------------ people and policy

    @Override
    public boolean userExists(String user) {
        return host.userExists(user);
    }

    @Override
    public boolean isMainAdmin(String user) {
        return host.isMainAdmin(user);
    }

    @Override
    public boolean hasPermission(String user, String permission) {
        return host.hasPermission(user, permission);
    }

    @Override
    public FeatureHost.Guard checkGuardrails(String action, String user, String reason, Map<String, String> params) {
        return host.checkGuardrails(action, user, reason, params);
    }

    @Override
    public void audit(String action, String detail, String actor, String clientIp) {
        host.audit(action, detail, actor, clientIp);
    }

    @Override
    public Set<String> deniedCommandRoots() {
        String configured = host.configString("api.denied-commands", "");
        Set<String> roots = new java.util.HashSet<>();
        for (String part : configured.split("[,\\s]+")) {
            if (!part.isBlank()) {
                roots.add(part.trim().toLowerCase(java.util.Locale.ROOT));
            }
        }
        return roots;
    }

    // ------------------------------------------------------------------ console

    @Override
    public long consoleHeadSeq() {
        List<ConsoleLogAppender.Entry> all = ConsoleLogAppender.getEntries(0L);
        return all.isEmpty() ? 0L : all.get(all.size() - 1).seq();
    }

    @Override
    public List<ConsoleLine> consoleTail(long afterSeq, int max) {
        List<ConsoleLogAppender.Entry> entries = ConsoleLogAppender.getEntries(afterSeq);
        int from = Math.max(0, entries.size() - Math.max(1, max));
        List<ConsoleLine> out = new ArrayList<>();
        for (ConsoleLogAppender.Entry entry : entries.subList(from, entries.size())) {
            out.add(new ConsoleLine(entry.seq(), entry.time(), entry.level(), entry.message()));
        }
        return out;
    }

    @Override
    public Outcome dispatchConsole(String command, String actor) {
        if (!plugin.isEnabled()) {
            return Outcome.failed("The server is shutting down.");
        }
        Bukkit.getScheduler().runTask(plugin, () -> {
            ConsoleLogAppender.recordCommand(command);
            ServerActions.console(command);
        });
        return Outcome.ok("Command sent.");
    }

    // ------------------------------------------------------------------ players

    @Override
    public Outcome kick(String player, String reason, String actor) {
        return sync(() -> {
            Player target = Bukkit.getPlayerExact(player);
            if (target == null) {
                return Outcome.failed("Player is not online.");
            }
            Compat.kick(target, Component.text(shown(reason, "Kicked by an administrator")));
            return Outcome.ok("Player kicked.");
        });
    }

    @Override
    @SuppressWarnings("deprecation")
    public Outcome ban(String player, String reason, String actor) {
        return sync(() -> {
            String text = shown(reason, "Banned by an administrator");
            String problem = ServerActions.ban(player, text, null, "API (" + actor + ")");
            if (problem != null) {
                return Outcome.failed(problem);
            }
            Player target = Bukkit.getPlayerExact(player);
            if (target != null) {
                Compat.kick(target, Component.text(text));
            }
            return Outcome.ok("Player banned.");
        });
    }

    @Override
    @SuppressWarnings("deprecation")
    public Outcome unban(String player, String actor) {
        return sync(() -> {
            if (!ServerActions.isBanned(player)) {
                return Outcome.failed("That player is not banned.");
            }
            String problem = ServerActions.pardon(player);
            return problem == null ? Outcome.ok("Player unbanned.") : Outcome.failed(problem);
        });
    }

    @Override
    @SuppressWarnings("deprecation")
    public Outcome whitelist(String player, boolean add, String actor) {
        return sync(() -> {
            String problem = ServerActions.whitelist(player, add);
            return problem != null ? Outcome.failed(problem) : Outcome.ok(add ? "Player added to the whitelist." : "Player removed from the whitelist.");
        });
    }

    @Override
    public List<String> whitelistedNames() {
        List<String> names = new ArrayList<>();
        Outcome ignored = sync(() -> {
            for (dash.pumpkin.Pumpkin.Named player : ServerActions.whitelisted()) {
                if (player.name() != null) {
                    names.add(player.name());
                }
            }
            return Outcome.ok("");
        });
        return names;
    }

    @Override
    public boolean whitelistEnabled() {
        Boolean enabled = syncValue(ServerActions::whitelistOn, false);
        return enabled != null && enabled;
    }

    // ------------------------------------------------------------------ guardian, intelligence

    @Override
    public String guardianLookupJson(String player, int hours, int limit) {
        GuardianDataManager guardian = Dash.getGuardianDataManager();
        if (guardian == null) {
            return "{\"available\":false}";
        }
        long now = System.currentTimeMillis();
        long from = now - (long) hours * 3_600_000L;
        List<GuardianDataManager.BlockLogEntry> entries = guardian.searchBlockLogs(player, null, from, null, null, 1, limit);
        List<String> rows = new ArrayList<>();
        for (GuardianDataManager.BlockLogEntry entry : entries) {
            rows.add(dash.api.ApiJson.object().field("time", entry.timestamp()).field("action", entry.actionLabel())
                    .field("world", entry.world()).field("x", entry.x()).field("y", entry.y()).field("z", entry.z())
                    .field("block", entry.blockType()).end());
        }
        String score = "null";
        for (GuardianDataManager.SuspicionScoreRecord record : guardian.listSuspicionScores(from, 200)) {
            if (record.playerName() != null && record.playerName().equalsIgnoreCase(player)) {
                score = dash.api.ApiJson.object().field("score", record.score()).field("severity", record.severity())
                        .field("totalActions", record.totalActions()).field("blockBreaks", record.blockBreaks())
                        .field("rareHits", record.rareHits()).field("dangerHits", record.dangerHits()).end();
                break;
            }
        }
        return dash.api.ApiJson.object().field("available", true).field("player", player).field("hours", hours)
                .field("count", rows.size()).raw("suspicion", score).raw("blockActions", dash.api.ApiJson.array(rows)).end();
    }

    @Override
    public Optional<AutopilotEngine> autopilot() {
        AutopilotHost current = autopilot.get();
        return current == null ? Optional.empty() : Optional.of(current.engine());
    }

    @Override
    public String autopilotRunNow(String actor) {
        AutopilotHost current = autopilot.get();
        return current == null ? "Autopilot is not running on this server." : current.runNow(actor);
    }

    @Override
    public Collection<String> redactionList() {
        AutopilotHost current = autopilot.get();
        return current == null ? List.of() : current.redactionList();
    }

    // ------------------------------------------------------------------ backups

    @Override
    public List<BackupRow> backups() {
        BackupManager manager = Dash.getBackupManager();
        List<BackupRow> out = new ArrayList<>();
        if (manager != null) {
            for (BackupManager.BackupInfo info : manager.listBackups()) {
                out.add(new BackupRow(info.name(), info.timestamp(), info.size()));
            }
        }
        return out;
    }

    @Override
    public Outcome createBackup(String actor) {
        BackupManager manager = Dash.getBackupManager();
        if (manager == null) {
            return Outcome.failed("Backup service is unavailable.");
        }
        CompletableFuture<BackupManager.BackupResult> future = manager.createBackupAsync();
        if (future.isDone() && !future.isCompletedExceptionally()) {
            BackupManager.BackupResult result = future.getNow(null);
            if (result != null && !result.success()) {
                return Outcome.failed(result.error() == null ? "The backup could not be started." : result.error());
            }
        }
        return Outcome.ok("Backup started. It appears in the backup list when it is finished.");
    }

    @Override
    public Optional<Path> backupFile(String name) {
        BackupManager manager = Dash.getBackupManager();
        File file = manager == null ? null : manager.getBackupFile(name);
        return file == null ? Optional.empty() : Optional.of(file.toPath());
    }

    // ------------------------------------------------------------------ audit

    @Override
    public List<AuditRow> auditRows(int limit, int offset, String query) {
        AuditDataManager audit = Dash.getAuditDataManager();
        List<AuditRow> out = new ArrayList<>();
        if (audit == null) {
            return out;
        }
        List<AuditDataManager.AuditEntry> rows = query == null || query.isBlank()
                ? audit.getRecentLogs(limit, offset) : audit.searchLogs(query.trim(), limit, offset);
        for (AuditDataManager.AuditEntry row : rows) {
            out.add(new AuditRow(row.id(), row.timestamp(), row.username(), row.action(), row.details()));
        }
        return out;
    }

    @Override
    public int auditCount(String query) {
        AuditDataManager audit = Dash.getAuditDataManager();
        if (audit == null) {
            return 0;
        }
        return query == null || query.isBlank() ? audit.countLogs() : audit.countSearch(query.trim());
    }

    // ------------------------------------------------------------------ settings

    @Override
    public Map<String, String> safeSettings() {
        Map<String, String> settings = new LinkedHashMap<>();
        String motd = syncValue(Bukkit::getMotd, "");
        settings.put("motd", motd == null ? "" : motd);
        return settings;
    }

    @Override
    @SuppressWarnings("deprecation")
    public Outcome setSafeSetting(String key, String value, String actor) {
        if (!"motd".equals(key)) {
            return Outcome.failed("This setting cannot be changed through the API.");
        }
        // One line; only the section sign works as a colour code in server.properties.
        String motd = value.replaceAll("&([0-9a-fk-orA-FK-OR])", "§$1");
        if (dash.pumpkin.Pumpkin.active()) {
            String problem = dash.pumpkin.Pumpkin.motd(motd);
            return problem == null ? Outcome.ok("The message of the day was changed.") : Outcome.failed(problem);
        }
        File serverProps = new File(dash.Compat.serverRoot(), "server.properties");
        if (!serverProps.exists()) {
            return Outcome.failed("server.properties was not found.");
        }
        try {
            java.util.Properties props = new java.util.Properties();
            try (FileInputStream in = new FileInputStream(serverProps)) {
                props.load(in);
            }
            props.setProperty("motd", motd);
            try (FileOutputStream out = new FileOutputStream(serverProps)) {
                props.store(out, null);
            }
        } catch (java.io.IOException ex) {
            return Outcome.failed("server.properties could not be written.");
        }
        sync(() -> {
            try {
                Bukkit.setMotd(motd);
            } catch (Throwable ignored) {
                // the file is written; the new text applies at the next start at the latest
            }
            return Outcome.ok("");
        });
        return Outcome.ok("The message of the day was changed.");
    }

    // ------------------------------------------------------------------ helpers

    private static String shown(String reason, String fallback) {
        String clean = reason == null ? "" : reason.replace("§", "").trim();
        return clean.isEmpty() ? fallback : clean;
    }

    private Outcome sync(Callable<Outcome> task) {
        Outcome result = syncValue(task, Outcome.failed("The server is busy or shutting down."));
        return result == null ? Outcome.failed("The server is busy or shutting down.") : result;
    }

    private <T> T syncValue(Callable<T> task, T fallback) {
        if (!plugin.isEnabled()) {
            return fallback;
        }
        try {
            return Bukkit.getScheduler().callSyncMethod(plugin, task).get(SYNC_TIMEOUT_SECONDS, TimeUnit.SECONDS);
        } catch (Exception ex) {
            return fallback;
        }
    }

    @SuppressWarnings("unused")
    private static final Comparator<String> NAMES = String.CASE_INSENSITIVE_ORDER;
}
