package dash;

import dash.cmd.Actor;
import dash.cmd.CmdPlatform;
import dash.cmd.Line;
import dash.data.AuditDataManager;
import dash.data.BackupManager;
import dash.data.PlayerDataManager;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer;
import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.entity.Player;

import java.lang.management.ManagementFactory;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Optional;
import java.util.function.Consumer;

/** What the {@code /dash} engine needs from a Paper server: live numbers, players, chat delivery, backups and the audit log. */
final class PaperCmdPlatform implements CmdPlatform {
    private final Dash plugin;

    PaperCmdPlatform(Dash plugin) {
        this.plugin = plugin;
    }

    @Override
    public String productName() {
        return "Dash";
    }

    @Override
    @SuppressWarnings("deprecation")
    public String version() {
        return plugin.getDescription().getVersion();
    }

    @Override
    public String serverName() {
        try {
            String motd = PlainTextComponentSerializer.plainText().serialize(Compat.motd());
            int cut = motd.indexOf('\n');
            String first = (cut >= 0 ? motd.substring(0, cut) : motd).trim();
            return first.isEmpty() ? "Minecraft server" : first;
        } catch (RuntimeException | LinkageError ex) {
            return "Minecraft server";
        }
    }

    @Override
    public int online() {
        return Bukkit.getOnlinePlayers().size();
    }

    @Override
    public int maxPlayers() {
        return ServerActions.maxPlayers();
    }

    @Override
    public double tps() {
        StatsCollector.StatsSample s = sample();
        if (s != null) {
            return s.tps;
        }
        try {
            return Compat.tps()[0];
        } catch (RuntimeException | LinkageError ex) {
            return Double.NaN;
        }
    }

    @Override
    public double mspt() {
        StatsCollector.StatsSample s = sample();
        if (s != null && s.mspt > 0) {
            return s.mspt;
        }
        try {
            return Compat.mspt();
        } catch (RuntimeException | LinkageError ex) {
            return Double.NaN;
        }
    }

    private static StatsCollector.StatsSample sample() {
        StatsCollector collector = Dash.getStatsCollector();
        return collector == null ? null : collector.getLatest();
    }

    @Override
    public long ramUsedBytes() {
        Runtime rt = Runtime.getRuntime();
        return rt.totalMemory() - rt.freeMemory();
    }

    @Override
    public long ramMaxBytes() {
        return Runtime.getRuntime().maxMemory();
    }

    @Override
    public long uptimeMillis() {
        return ManagementFactory.getRuntimeMXBean().getUptime();
    }

    // ------------------------------------------------------------------ players

    @Override
    public List<OnlinePlayer> onlinePlayers() {
        List<OnlinePlayer> out = new ArrayList<>();
        for (Player p : Bukkit.getOnlinePlayers()) {
            out.add(new OnlinePlayer(p.getName(), p.getUniqueId().toString(), p.getPing(), Worlds.name(p.getWorld()),
                    p.getGameMode().name().toLowerCase(java.util.Locale.ROOT)));
        }
        out.sort(Comparator.comparing(OnlinePlayer::name, String.CASE_INSENSITIVE_ORDER));
        return out;
    }

    @Override
    public Optional<PlayerCard> playerCard(String name) {
        PlayerDataManager store = Dash.getPlayerDataManager();
        PlayerDataManager.PlayerInfo stored = store == null ? null : store.getPlayerInfo(name);
        Player online = Bukkit.getPlayerExact(name);
        if (online != null) {
            Location l = online.getLocation();
            long playtime = stored == null ? 0L : stored.totalPlaytime();
            long first = stored == null ? online.getFirstPlayed() : stored.firstJoin();
            return Optional.of(new PlayerCard(online.getName(), online.getUniqueId().toString(), true, online.getPing(),
                    Worlds.name(online.getWorld()), l.getBlockX() + " " + l.getBlockY() + " " + l.getBlockZ(),
                    online.getGameMode().name().toLowerCase(java.util.Locale.ROOT), online.getHealth(), online.getFoodLevel(),
                    online.getLevel(), playtime, first, System.currentTimeMillis()));
        }
        if (stored == null) {
            return Optional.empty();
        }
        return Optional.of(new PlayerCard(stored.name(), stored.uuid(), false, -1, "", "", "", 0, 0, 0, stored.totalPlaytime(),
                stored.firstJoin(), stored.lastJoin()));
    }

    @Override
    public List<Actor> onlineActors() {
        List<Actor> out = new ArrayList<>();
        for (Player p : Bukkit.getOnlinePlayers()) {
            out.add(actorOf(p));
        }
        return out;
    }

    static Actor actorOf(Player p) {
        String locale = "";
        try {
            locale = Compat.locale(p);
        } catch (RuntimeException | LinkageError ex) {
            // an old API without Player#locale: English
        }
        return Actor.player(p.getName(), p.getUniqueId().toString(), p.isOp(), locale);
    }

    @Override
    public boolean legacyStaff(String name) {
        Player p = Bukkit.getPlayerExact(name);
        return p != null && (p.isOp() || p.hasPermission("dash.ticket.notify"));
    }

    @Override
    public List<String> notifyUsers() {
        return plugin.getConfig().getStringList("notifications.ingame.users");
    }

    @Override
    public boolean kick(String name, String reason) {
        Player p = Bukkit.getPlayerExact(name);
        if (p == null) {
            return false;
        }
        Compat.kick(p, Component.text(reason));
        return true;
    }

    // ------------------------------------------------------------------ output

    @Override
    public void broadcast(Line line) {
        Compat.broadcast(PaperChat.render(line));
    }

    @Override
    public void send(String playerName, List<Line> lines) {
        onServerThread(() -> {
            Player p = Bukkit.getPlayerExact(playerName);
            if (p != null) {
                PaperChat.send(p, lines);
            }
        });
    }

    @Override
    public void tell(Actor to, List<Line> lines) {
        if (to.console()) {
            onServerThread(() -> PaperChat.send(Bukkit.getConsoleSender(), lines));
        } else {
            send(to.name(), lines);
        }
    }

    @Override
    public String locale(String playerName) {
        Player p = Bukkit.getPlayerExact(playerName);
        return p == null ? "" : actorOf(p).locale();
    }

    @Override
    public void runOnServerThread(Runnable task) {
        onServerThread(task);
    }

    private void onServerThread(Runnable task) {
        if (!plugin.isEnabled()) {
            return;
        }
        if (Bukkit.isPrimaryThread()) {
            task.run();
        } else {
            Bukkit.getScheduler().runTask(plugin, task);
        }
    }

    // ------------------------------------------------------------------ panel and services

    @Override
    public String panelUrl(String playerName) {
        try {
            Player p = playerName == null || playerName.isEmpty() ? null : Bukkit.getPlayerExact(playerName);
            String url = SetupNotifier.buildSetupUrl(plugin, p, "");
            return url.endsWith("/setup") ? url.substring(0, url.length() - "/setup".length()) : url;
        } catch (RuntimeException ex) {
            return "";
        }
    }

    @Override
    public List<Backup> backups(int limit) {
        BackupManager manager = Dash.getBackupManager();
        List<Backup> out = new ArrayList<>();
        if (manager == null) {
            return out;
        }
        List<BackupManager.BackupInfo> all = new ArrayList<>(manager.listBackups());
        all.sort(Comparator.comparingLong(BackupManager.BackupInfo::timestamp).reversed());
        for (BackupManager.BackupInfo b : all) {
            if (out.size() >= limit) {
                break;
            }
            out.add(new Backup(b.name(), b.timestamp(), b.size()));
        }
        return out;
    }

    @Override
    public boolean backupBusy() {
        BackupManager manager = Dash.getBackupManager();
        return manager != null && manager.isBusy();
    }

    @Override
    public void startBackup(Consumer<String> done) {
        BackupManager manager = Dash.getBackupManager();
        if (manager == null) {
            done.accept("error: The backup service is not available.");
            return;
        }
        manager.createBackupAsync().whenComplete((result, error) -> {
            if (error != null || result == null) {
                done.accept("error: " + (error == null ? "unknown" : error.getClass().getSimpleName()));
            } else if (result.success()) {
                done.accept(result.fileName());
            } else {
                done.accept("error: " + (result.error() == null ? "unknown" : result.error()));
            }
        });
    }

    @Override
    public List<AuditRow> recentAudit(int limit) {
        AuditDataManager audit = Dash.getAuditDataManager();
        List<AuditRow> out = new ArrayList<>();
        if (audit == null) {
            return out;
        }
        for (AuditDataManager.AuditEntry e : audit.getRecentLogs(limit)) {
            out.add(new AuditRow(e.timestamp(), e.username() == null ? "" : e.username(), e.action() == null ? "" : e.action(),
                    e.details() == null ? "" : e.details(), e.ipAddress() == null ? "" : e.ipAddress()));
        }
        return out;
    }
}
