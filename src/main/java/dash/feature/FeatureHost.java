package dash.feature;

import java.nio.file.Path;
import java.util.List;
import java.util.Map;

/**
 * Platform services a module may use. Implemented once per project (Paper: Bukkit, ForgeDash/FabricDash: the loader's
 * server), so modules stay platform free. Every method is safe to call from any thread unless noted; none of them
 * throws for a normal failure (they report it in the result or do nothing).
 */
public interface FeatureHost {

    // ------------------------------------------------------------------ configuration (config.yml of the panel)

    String configString(String key, String fallback);

    boolean configBoolean(String key, boolean fallback);

    long configLong(String key, long fallback);

    /** Sets a value and saves the configuration. Use keys below {@code features.<id>.} for module settings. */
    void configSet(String key, Object value);

    // ------------------------------------------------------------------ folders

    /** The panel data folder (the plugin/mod config folder). */
    Path dataDir();

    /** {@code <dataDir>/features/<moduleId>}, created on demand; the place for a module's own files. */
    Path moduleDataDir(String moduleId);

    /** The server root folder (worlds, logs, server.properties). Module code must never write outside the data folder. */
    Path serverRoot();

    // ------------------------------------------------------------------ audit and notifications

    /**
     * Writes an audit entry (audit database, console line, Discord {@code audit} event). {@code actor} may be empty for
     * background work; {@code action} is upper-cased and limited by the audit log itself.
     */
    void audit(String action, String detail, String actor);

    /** Audit entry with the client address (for web-triggered work). */
    void audit(String action, String detail, String actor, String clientIp);

    /**
     * Tells the staff: a Discord embed (event {@code audit}) and a short chat line to online operators. Best effort, never
     * throws, rate limiting is the caller's job.
     */
    void notifyStaff(String title, String message, Severity severity);

    enum Severity { INFO, WARNING, CRITICAL }

    /**
     * {@link #notifyStaff(String, String, Severity)} tagged with a notification category ({@code tickets}, {@code applications},
     * {@code appeals}, {@code updates}, {@code general}). The in-game part follows the per-category switches of the
     * Notifications page. Hosts that do not know categories forward to the plain method.
     */
    default void notifyStaff(String category, String title, String message, Severity severity) {
        notifyStaff(title, message, severity);
    }

    // ------------------------------------------------------------------ scheduling

    /** Runs {@code task} on the game/server thread as soon as possible. */
    void runOnServerThread(Runnable task);

    /** Runs {@code task} once after {@code delayMillis} on a shared panel thread (not the game thread). */
    void runLater(Runnable task, long delayMillis);

    // ------------------------------------------------------------------ people and permissions

    boolean isMainAdmin(String user);

    /** The same permission rules the panel itself applies (roles, wildcards, temporary grants). */
    boolean hasPermission(String user, String permission);

    /**
     * Whether the panel account exists. The default says yes (a platform that cannot tell never revokes anything on
     * its own); API tokens of a user who no longer exists are revoked when this returns false.
     */
    default boolean userExists(String user) {
        return true;
    }

    /** The panel user the calling thread acts for (the audit actor); empty on background threads. */
    String currentUser();

    /** Names of the players that are online right now. */
    List<String> onlinePlayers();

    // ------------------------------------------------------------------ guarded operations

    /**
     * Applies the guardrails of the Intelligence module for {@code action} (reason, verified backup, maintenance hours,
     * dual control). The host calls this for every module action marked {@code guarded}; modules calling it directly
     * (for work they start on their own) get the same answer.
     */
    Guard checkGuardrails(String action, String user, String reason, Map<String, String> params);

    /**
     * Runs a console command as the server console: the console command policy (blocked commands, extra permission for
     * dangerous roots), the {@code command} guardrails and the audit entry are applied first, then the command runs on
     * the server thread. {@code actor} is a panel user whose permissions are checked; use an empty reason when there is none.
     */
    CommandResult runConsoleCommand(String command, String actor, String reason);

    // ------------------------------------------------------------------ logging

    void info(String message);

    void warn(String message, Throwable error);

    // ------------------------------------------------------------------ result types

    /** Guardrail verdict; {@code reasonRequired} tells the web layer to ask for an operator reason and repeat the request. */
    record Guard(boolean allowed, String message, boolean reasonRequired) {
        public Guard {
            message = message == null ? "" : message;
        }

        public static Guard allow() {
            return new Guard(true, "", false);
        }

        public static Guard deny(String message) {
            return new Guard(false, message, false);
        }
    }

    /** {@code accepted}: the command passed all checks and was queued for the server thread. */
    record CommandResult(boolean accepted, String message) {
        public CommandResult {
            message = message == null ? "" : message;
        }
    }
}
