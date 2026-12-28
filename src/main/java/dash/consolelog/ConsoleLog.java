package dash.consolelog;

import dash.feature.FeatureHost;

import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Decides which lines about panel actions also go to the server console. Only the console line depends on it: the audit log, the
 * Discord messages, warnings and errors are never left out. Platform free, identical in Dash, ForgeDash and FabricDash.
 */
public final class ConsoleLog {
    static final String PREFIX = "features.console-log.show.";
    /** Written whenever the choice changes and always shown, so nobody can make the console quiet unnoticed. */
    public static final String CHANGED = "CONSOLE_LOG_CHANGED";

    /** One kind of lines; {@code important} ones are on from the start. */
    record Kind(String id, String icon, String title, String hint, boolean important) {
    }

    static final List<Kind> KINDS = List.of(
            new Kind("security", "shield", "Security", "Refused logins, blocked requests, accounts, roles and rights.", true),
            new Kind("problems", "error", "Problems", "Everything that did not work.", true),
            new Kind("power", "restart_alt", "Restarts and updates", "Start, stop, maintenance and new versions.", true),
            new Kind("logins", "login", "Logins", "Who signs in to the panel and out again.", false),
            new Kind("commands", "terminal", "Commands", "Commands sent from the panel. Their output always stays visible.", false),
            new Kind("players", "group", "Players and entities", "Kicks, bans, teleports, items and chat moderation.", false),
            new Kind("community", "forum", "Tickets and applications", "Tickets, applications, ban appeals and the status page.", false),
            new Kind("files", "folder", "Files and backups", "Edited files, uploads, plugins and backups.", false),
            new Kind("api", "api", "API and AI access", "Every request of other programs. This can be a lot.", false),
            new Kind("settings", "tune", "Settings and everything else", "Changed settings and all other actions.", false),
            new Kind("status", "info", "Messages from Dash itself", "Short notes about what Dash does in the background.", false));

    private static final Set<String> HIDDEN = ConcurrentHashMap.newKeySet();

    static {
        reset();
    }

    private ConsoleLog() {
    }

    static void reset() {
        for (Kind k : KINDS) {
            set(k, k.important());
        }
    }

    static void load(FeatureHost host) {
        for (Kind k : KINDS) {
            set(k, host.configBoolean(PREFIX + k.id(), k.important()));
        }
    }

    private static void set(Kind k, boolean show) {
        if (show) {
            HIDDEN.remove(k.id());
        } else {
            HIDDEN.add(k.id());
        }
    }

    static boolean on(String kind) {
        return !HIDDEN.contains(kind);
    }

    /** Whether the line of this action goes to the console. */
    public static boolean shows(String action) {
        return CHANGED.equals(action) || on(kindOf(action));
    }

    /** Whether notes of Dash itself (not about an action) go to the console. */
    public static boolean showsStatus() {
        return on("status");
    }

    /** The kind of an action. The first match wins: a refused or failed action is about security or a problem, whatever it is about. */
    static String kindOf(String action) {
        String a = action == null ? "" : action.toUpperCase(Locale.ROOT);
        if (has(a, "BLOCKED", "DENIED", "REFUSED", "RATE_LIMITED", "GUARDRAIL", "LOGIN_FAILED", "SSO_REJECTED", "CSRF")) {
            return "security";
        }
        if (has(a, "FAILED", "ERROR", "CRASH")) {
            return "problems";
        }
        if (starts(a, "MAIN_ADMIN_LOGIN")) {
            return "logins";
        }
        if (starts(a, "LOGIN_ALERTS", "MAIN_ADMIN", "ROLE_", "USER_", "INVITE_", "REGIST", "SESSION", "API_TOKEN", "IP_", "BRIDGE_", "WEBHOOK_ROTATION", "TWO_FACTOR", "2FA", "MFA", "TOTP", "PASSKEY", "RECOVERY",
                "JIT_", "SETUP_CODE", "SETUP_RIGHTS", "GDPR_", "AUDIT_", "OFFSITE_PASSPHRASE", "PUBLIC_ADDRESS_RIGHTS")) {
            return "security";
        }
        if (starts(a, "RESTART", "STOP", "START", "UPDATE", "PLUGIN_UPDATE", "MOD_UPDATE", "MAINTENANCE", "INGAME_UI_RESTART")) {
            return "power";
        }
        if (starts(a, "LOGIN", "LOGOUT", "SSO_")) {
            return "logins";
        }
        if (starts(a, "COMMAND", "SCHEDULED_COMMAND", "SCHEDULED_BROADCAST", "BROADCAST", "ANNOUNCEMENT", "TASK_")) {
            return "commands";
        }
        if (starts(a, "BAN_APPEAL", "WHITELIST_APPLICATION", "PUBLIC_", "STAFF_", "TICKET", "STATUS_")) {
            return "community";
        }
        if (starts(a, "KICK", "BAN", "UNBAN", "PARDON", "MUTE", "OP", "DEOP", "TELEPORT", "PLAYER", "INVENTORY", "ENDER", "ENTITY", "WHITELIST", "GAMEMODE", "HEAL", "KILL", "FREEZE", "UNFREEZE", "CHAT_MOD", "GUARDIAN", "MESSAGE")
                && !a.startsWith("OPERATION") && !a.startsWith("OPTION")) {
            return "players";
        }
        if (starts(a, "FILE", "UPLOAD", "BACKUP", "OFFSITE", "PLUGIN", "MOD_", "DOWNLOAD", "DATAPACK")) {
            return "files";
        }
        if (starts(a, "API_", "MCP_")) {
            return "api";
        }
        return "settings";
    }

    private static boolean has(String a, String... parts) {
        for (String p : parts) {
            if (a.contains(p)) {
                return true;
            }
        }
        return false;
    }

    private static boolean starts(String a, String... parts) {
        for (String p : parts) {
            if (a.startsWith(p)) {
                return true;
            }
        }
        return false;
    }
}
