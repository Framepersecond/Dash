package dash.api;

import dash.data.AutopilotEngine;
import dash.feature.FeatureHost;

import java.nio.file.Path;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

/**
 * Everything the token API needs from the platform. {@link TokenApiV1} (the endpoints, the checks, the rules) is
 * platform free and identical on Paper, Forge and Fabric; each project supplies one implementation of this
 * interface (kicking a player, writing the ban list, starting a backup ...). Methods may be called from any HTTP
 * thread: an implementation moves work to the server thread itself and must not throw for ordinary failures (it
 * returns an {@link Outcome}).
 */
public interface TokenApiBackend {

    /** Result of an action: {@code message} is shown to the API caller, so it must not contain secrets. */
    record Outcome(boolean ok, String message) {
        public Outcome {
            message = message == null ? "" : message;
        }

        public static Outcome ok(String message) {
            return new Outcome(true, message);
        }

        public static Outcome failed(String message) {
            return new Outcome(false, message);
        }
    }

    record ConsoleLine(long seq, long timeEpochMillis, String level, String text) {
    }

    record AuditRow(long id, long timeEpochMillis, String user, String action, String details) {
    }

    record BackupRow(String name, long timeEpochMillis, long sizeBytes) {
    }

    // ------------------------------------------------------------------ people and policy

    /** Whether the panel account exists (a deleted owner makes the token worthless at once). */
    boolean userExists(String user);

    boolean isMainAdmin(String user);

    /** The panel's own rules: roles, wildcards, temporary grants. */
    boolean hasPermission(String user, String permission);

    /** Guardrails of the Intelligence module for an action name the panel also uses (kick, ban, command ...). */
    FeatureHost.Guard checkGuardrails(String action, String user, String reason, Map<String, String> params);

    /** Audit entry (database, console, Discord) for {@code actor} with the caller's address. */
    void audit(String action, String detail, String actor, String clientIp);

    /** Operator-defined extra command roots refused for tokens (config), on top of {@link ApiCommandDenyList}. */
    default Set<String> deniedCommandRoots() {
        return Set.of();
    }

    // ------------------------------------------------------------------ console

    /** Newest console line number, so a client can poll for what its command prints. */
    long consoleHeadSeq();

    /** Console lines with a number above {@code afterSeq}, oldest first, at most {@code max} (the newest ones). */
    List<ConsoleLine> consoleTail(long afterSeq, int max);

    /** Sends an already validated command as the console on the server thread. */
    Outcome dispatchConsole(String command, String actor);

    // ------------------------------------------------------------------ players

    Outcome kick(String player, String reason, String actor);

    Outcome ban(String player, String reason, String actor);

    Outcome unban(String player, String actor);

    Outcome whitelist(String player, boolean add, String actor);

    List<String> whitelistedNames();

    boolean whitelistEnabled();

    // ------------------------------------------------------------------ guardian, intelligence

    /** JSON object with the block log of one player (no addresses). */
    String guardianLookupJson(String player, int hours, int limit);

    Optional<AutopilotEngine> autopilot();

    String autopilotRunNow(String actor);

    /** Strings (webhooks, keys) that must never appear in output of the Autopilot. */
    Collection<String> redactionList();

    // ------------------------------------------------------------------ backups

    List<BackupRow> backups();

    /** Starts a backup in the background; ok means started, not finished. */
    Outcome createBackup(String actor);

    /** The archive of an existing backup by name, never a path the caller chose. */
    Optional<Path> backupFile(String name);

    // ------------------------------------------------------------------ audit

    List<AuditRow> auditRows(int limit, int offset, String query);

    int auditCount(String query);

    // ------------------------------------------------------------------ settings

    /** The settings a token may change (key to current value); an empty map switches {@code write:settings} off. */
    Map<String, String> safeSettings();

    Outcome setSafeSetting(String key, String value, String actor);
}
