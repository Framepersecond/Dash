package dash.consolelog;

import java.util.Map;

/** Which panel actions reach the server console. */
public final class ConsoleLogTest {
    private ConsoleLogTest() {
    }

    private static void check(boolean ok, String what) {
        if (!ok) {
            throw new AssertionError("ConsoleLogTest: " + what);
        }
    }

    public static void run() {
        for (Map.Entry<String, String> e : Map.ofEntries(Map.entry("LOGIN", "logins"), Map.entry("MAIN_ADMIN_LOGIN_NEODASH", "logins"), Map.entry("MAIN_ADMIN_LINKED", "security"), Map.entry("LOGIN_FAILED", "security"), Map.entry("ACCESS_DENIED", "security"), Map.entry("API_READ", "api"),
                Map.entry("API_DENIED", "security"), Map.entry("API_TOKEN_CREATED", "security"), Map.entry("COMMAND", "commands"), Map.entry("COMMAND_BLOCKED", "security"), Map.entry("BAN", "players"),
                Map.entry("BAN_APPEAL_SUBMITTED", "community"), Map.entry("KICK", "players"), Map.entry("RESTART", "power"), Map.entry("RESTART_FAILED", "problems"), Map.entry("STATUS_INCIDENT_CREATED", "community"),
                Map.entry("PLUGIN_UPDATE_CONFIRMED", "power"), Map.entry("PLUGIN_DELETE", "files"), Map.entry("OFFSITE_UPLOAD_FAILED", "problems"), Map.entry("BACKUP_CREATE", "files"), Map.entry("SETTING_CHANGE", "settings"),
                Map.entry("OPERATIONS", "settings"), Map.entry("WHITELIST_ADD", "players"), Map.entry("WHITELIST_APPLICATION_SUBMITTED", "community"), Map.entry("SOMETHING_NEW", "settings")).entrySet()) {
            check(e.getValue().equals(ConsoleLog.kindOf(e.getKey())), e.getKey() + " is " + ConsoleLog.kindOf(e.getKey()) + ", not " + e.getValue());
        }
        ConsoleLog.reset();
        check(ConsoleLog.shows("LOGIN_FAILED") && ConsoleLog.shows("RESTART") && !ConsoleLog.shows("LOGIN") && !ConsoleLog.shows("API_READ") && !ConsoleLog.showsStatus(), "only important lines from the start");
        check(ConsoleLog.shows(ConsoleLog.CHANGED), "changing the choice is always shown");
        check(ConsoleLog.shows("LOGIN_FAILED") && "settings".equals(ConsoleLog.kindOf(null)), "an entry without a name does no harm");
        System.out.println("ConsoleLogTest: all checks passed");
    }
}
