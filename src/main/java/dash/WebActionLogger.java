package dash;

import dash.data.AuditDataManager;
import org.bukkit.Bukkit;

import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.logging.Logger;

public class WebActionLogger {

    private static final DateTimeFormatter TIME_FORMAT = DateTimeFormatter.ofPattern("HH:mm:ss");
    private static Logger logger;
    private static AuditDataManager auditManager;
    private static DiscordWebhookManager discordWebhookManager;
    // The authenticated web user of the request being handled on this thread. Audit rows take their actor from here
    // (never from the free text of an entry, which an operator could forge with "user=...").
    private static final ThreadLocal<String> ACTOR = new ThreadLocal<>();
    private static final int MAX_DETAILS = 1000;

    public static void setActor(String username) {
        if (username == null || username.isBlank()) {
            ACTOR.remove();
        } else {
            ACTOR.set(username);
        }
    }

    public static void clearActor() {
        ACTOR.remove();
    }

    public static String currentActor() {
        return ACTOR.get();
    }

    /** Replaces control characters (line breaks, ANSI escapes ...) and bounds the length of a logged value. */
    public static String sanitize(String value, int max) {
        if (value == null) {
            return "";
        }
        StringBuilder out = new StringBuilder(Math.min(value.length(), max));
        for (int i = 0; i < value.length() && out.length() < max; i++) {
            char c = value.charAt(i);
            out.append(Character.isISOControl(c) || c == ' ' || c == ' ' ? ' ' : c);
        }
        if (value.length() > max) {
            out.append("...");
        }
        return out.toString();
    }

    public static void init(Logger pluginLogger) {
        logger = pluginLogger;
    }

    public static void setAuditManager(AuditDataManager manager) {
        auditManager = manager;
    }

    public static void setDiscordWebhookManager(DiscordWebhookManager manager) {
        discordWebhookManager = manager;
    }

    public static void log(String action, String details) {
        log(action, details, null, null);
    }

    public static void log(String action, String details, String username, String ip) {
        if (logger == null) {
            logger = Bukkit.getLogger();
        }
        String time = LocalDateTime.now().format(TIME_FORMAT);
        action = sanitize(action, 64);
        details = sanitize(details, MAX_DETAILS);
        String actor = username != null ? sanitize(username, 64) : ACTOR.get();
        if (actor == null || actor.isBlank()) {
            actor = extractUser(details);
        }
        if (dash.consolelog.ConsoleLog.shows(action)) logger.info("[WebAdmin] [" + time + "] " + action + ": " + details);

        // Audit and webhook failures must never break the request that triggered the entry (for example while the
        // plugin is shutting down).
        try {
            if (auditManager != null) {
                auditManager.insertLog(actor, action, details, ip != null ? sanitize(ip, 64) : extractIp(details));
            }
        } catch (RuntimeException ex) {
            logger.warning("[WebAdmin] Audit entry could not be stored: " + ex.getMessage());
        }

        try {
            if (discordWebhookManager != null) {
                discordWebhookManager.dispatch(DiscordWebhookManager.EVENT_AUDIT,
                        "**[" + action + "]** " + details);
            }
        } catch (RuntimeException ex) {
            logger.warning("[WebAdmin] Audit webhook could not be dispatched: " + ex.getMessage());
        }
    }

    public static void logLogin(String username, String ip) {
        log("LOGIN", "User '" + username + "' logged in from " + ip, username, ip);
    }

    public static void logLogout(String ip) {
        log("LOGOUT", "Session ended from " + ip, null, ip);
    }

    public static void logCommand(String command, String ip) {
        log("COMMAND", "'" + dash.security.ConsoleCommandPolicy.maskForLog(command) + "' executed from " + ip, null, ip);
    }

    public static void logPlayerAction(String action, String targetPlayer, String ip) {
        log(action.toUpperCase(), "Target: " + targetPlayer + " from " + ip, null, ip);
    }

    public static void logFileEdit(String filePath, String ip) {
        log("FILE_EDIT", "Modified: " + filePath + " from " + ip, null, ip);
    }

    public static void logUpload(String type, String fileName, String ip) {
        log("UPLOAD_" + type.toUpperCase(), "File: " + fileName + " from " + ip, null, ip);
    }

    public static void logBackup(String action, String details) {
        log("BACKUP_" + action.toUpperCase(), details);
    }

    public static void logPluginAction(String action, String pluginName, String ip) {
        log("PLUGIN_" + action.toUpperCase(), "Plugin: " + pluginName + " from " + ip, null, ip);
    }

    public static void logSettingChange(String setting, String value, String ip) {
        log("SETTING_CHANGE", setting + " = " + value + " from " + ip, null, ip);
    }

    public static void logRegistration(String username, String playerName) {
        log("REGISTRATION", "User '" + username + "' registered (linked to player: " + playerName + ")", username, null);
    }

    private static String extractUser(String details) {
        if (details == null) return "SYSTEM";
        int idx = details.indexOf("User '");
        if (idx >= 0) {
            int end = details.indexOf("'", idx + 6);
            if (end > idx) return details.substring(idx + 6, end);
        }
        for (String key : new String[]{"user=", "actor="}) {
            idx = details.indexOf(key);
            if (idx >= 0) {
                int start = idx + key.length();
                int end = details.indexOf(" ", start);
                String value = end > start ? details.substring(start, end) : details.substring(start);
                if (!value.isBlank() && !"anonymous".equalsIgnoreCase(value)) {
                    return value;
                }
            }
        }
        return "SYSTEM";
    }

    private static String extractIp(String details) {
        if (details == null) return "";
        int idx = details.lastIndexOf(" from ");
        if (idx >= 0) {
            return details.substring(idx + 6).trim();
        }
        int ipIdx = details.indexOf("ip=");
        if (ipIdx >= 0) {
            int end = details.indexOf(" ", ipIdx + 3);
            return end > ipIdx ? details.substring(ipIdx + 3, end) : details.substring(ipIdx + 3);
        }
        return "";
    }
}
