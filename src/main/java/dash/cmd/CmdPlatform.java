package dash.cmd;

import java.util.List;
import java.util.Optional;
import java.util.function.Consumer;

/**
 * What the in-game commands need from the running server and cannot get from the shared services. Implemented once per
 * project (Paper: Bukkit, ForgeDash/FabricDash: the loader's server); everything else a command does goes through the
 * panel's own services (ticket store, application and appeal stores, update service, switches, gamerules, audit).
 * <p>
 * All methods are called on the server thread (the command thread) unless stated otherwise, and never throw for a normal
 * failure.
 */
public interface CmdPlatform {

    // ------------------------------------------------------------------ the product

    /** "Dash", "ForgeDash" or "FabricDash". */
    String productName();

    String version();

    /** What this server calls an add-on: "plugin" on Paper, "mod" on the mod loaders. */
    default String pluginWord() {
        return "plugin";
    }

    /** The sentence for this server; both are whole sentences because each is a translation key. */
    default String worded(String plugins, String mods) {
        return "mod".equals(pluginWord()) ? mods : plugins;
    }

    /** The server's name as players know it: the first line of the MOTD without colour codes. */
    String serverName();

    // ------------------------------------------------------------------ live numbers

    int online();

    int maxPlayers();

    /** Ticks per second (about the last minute); NaN when unknown. */
    double tps();

    /** Milliseconds per tick; NaN when unknown. */
    double mspt();

    long ramUsedBytes();

    long ramMaxBytes();

    long uptimeMillis();

    // ------------------------------------------------------------------ players

    /** One online player. {@code gameMode} is lower case ("survival"). */
    record OnlinePlayer(String name, String uuid, int ping, String world, String gameMode) {
    }

    List<OnlinePlayer> onlinePlayers();

    /** What the game knows about one player; offline players only have the stored fields. */
    record PlayerCard(String name, String uuid, boolean online, int ping, String world, String position, String gameMode,
            double health, int food, int level, long playtimeMillis, long firstJoin, long lastSeen) {
    }

    Optional<PlayerCard> playerCard(String name);

    /** Everybody who is online, as command senders (name, id, operator flag, client language). */
    List<Actor> onlineActors();

    /**
     * True for a player who got staff notifications before panel accounts mattered: an operator or a holder of the game
     * permission {@code dash.ticket.notify}. Used only for players without a linked panel account.
     */
    boolean legacyStaff(String name);

    /** The names listed under {@code notifications.ingame.users}; empty means "everybody who qualifies". */
    List<String> notifyUsers();

    /** Kicks an online player; false when the player is not online. */
    boolean kick(String name, String reason);

    // ------------------------------------------------------------------ output

    /** A chat line to every player and to the console. */
    void broadcast(Line line);

    /** Lines to one online player (nothing when the player is not online); may be called from any thread. */
    void send(String playerName, List<Line> lines);

    /** Lines to the sender of a command (the player, or the console) from any thread; used when work finishes later. */
    void tell(Actor to, List<Line> lines);

    /** The client language of an online player ("de_de"), or an empty string when unknown. */
    String locale(String playerName);

    /** Runs a task on the server thread (from any thread). */
    void runOnServerThread(Runnable task);

    // ------------------------------------------------------------------ panel and services of the platform

    /**
     * The base address of the web panel ("http://host:8080" or the configured public address), without a trailing slash;
     * empty when unknown. {@code playerName} (empty for the console) lets the platform use the address the player joined by.
     */
    String panelUrl(String playerName);

    /** One backup archive. */
    record Backup(String name, long timestamp, long size) {
    }

    /** Newest first. */
    List<Backup> backups(int limit);

    boolean backupBusy();

    /** Starts a backup in the background; the result is reported once, from any thread. */
    void startBackup(Consumer<String> done);

    /** One audit line, newest first from {@link #recentAudit}. */
    record AuditRow(long timestamp, String user, String action, String details, String ip) {
    }

    List<AuditRow> recentAudit(int limit);

    /** The installed platform; the staff notifier runs outside of a command and needs it. */
    final class Holder {
        private static volatile CmdPlatform installed;

        private Holder() {
        }

        public static void install(CmdPlatform platform) {
            installed = platform;
        }

        public static void uninstall(CmdPlatform platform) {
            if (installed == platform) {
                installed = null;
            }
        }

        /** Removes whatever is installed (the server is shutting down). */
        public static void clear() {
            installed = null;
        }

        public static CmdPlatform current() {
            return installed;
        }
    }
}
