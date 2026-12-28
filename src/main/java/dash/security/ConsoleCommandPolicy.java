package dash.security;

import java.util.Locale;
import java.util.Set;

/**
 * Rules for commands typed into the web console or stored in scheduled tasks. The console runs as the server
 * console, so a plain "send commands" permission would otherwise be a way around the finer grained rights
 * (server control, bans, whitelist). This class names the extra right a command needs; it does not execute anything.
 */
public final class ConsoleCommandPolicy {
    public static final int MAX_COMMAND_LENGTH = 2000;
    public static final String SERVER_CONTROL = "dash.web.server.control";
    public static final String PLAYER_BAN = "dash.web.players.ban";
    public static final String PLAYER_KICK = "dash.web.players.kick";
    public static final String WHITELIST = "dash.web.whitelist.manage";

    private static final Set<String> SERVER_CONTROL_ROOTS = Set.of(
            "stop", "restart", "reload", "rl", "save-off", "op", "deop", "function", "plugman", "plugmanx",
            "lp", "luckperms", "perms", "pex", "permissions", "groupmanager", "manuadd", "manudel");
    private static final Set<String> BAN_ROOTS = Set.of(
            "ban", "ban-ip", "banip", "pardon", "pardon-ip", "unban", "tempban", "ipban", "unbanip");
    private static final Set<String> SECRET_ROOTS = Set.of(
            "login", "l", "log", "register", "reg", "changepassword", "changepass", "cp", "passwd", "password",
            "setpassword", "resetpassword", "unregister", "authme", "2fa", "totp", "cpw");

    private ConsoleCommandPolicy() {
    }

    /** Null when the command may be sent, otherwise a short reason for the operator. */
    public static String problem(String command) {
        if (command == null || command.isBlank()) {
            return "Command is empty.";
        }
        if (command.length() > MAX_COMMAND_LENGTH) {
            return "Command is too long (limit " + MAX_COMMAND_LENGTH + " characters).";
        }
        if (InputRules.hasControlChars(command)) {
            return "Command contains control characters.";
        }
        return null;
    }

    /** First word of the command without the slash and without a plugin namespace ("minecraft:stop" -> "stop"). */
    public static String rootOf(String command) {
        if (command == null) {
            return "";
        }
        String text = command.trim();
        while (text.startsWith("/")) {
            text = text.substring(1).trim();
        }
        int space = text.indexOf(' ');
        String first = space < 0 ? text : text.substring(0, space);
        int colon = first.lastIndexOf(':');
        if (colon >= 0) {
            first = first.substring(colon + 1);
        }
        return first.toLowerCase(Locale.ROOT);
    }

    /**
     * The additional web permission a command needs on top of the console right, or null when none is needed.
     * Wrapping commands ("execute ... run stop") are unwrapped.
     */
    public static String requiredExtraPermission(String command) {
        String best = null;
        for (String candidate : commandCandidates(command)) {
            String root = rootOf(candidate);
            String needed = SERVER_CONTROL_ROOTS.contains(root) ? SERVER_CONTROL
                    : BAN_ROOTS.contains(root) ? PLAYER_BAN
                    : "whitelist".equals(root) ? WHITELIST
                    : "kick".equals(root) ? PLAYER_KICK : null;
            if (rank(needed) > rank(best)) {
                best = needed;
            }
        }
        return best;
    }

    /** Shown when somebody else than the main admin sends a command only the main admin may send. */
    public static final String MAIN_ADMIN_ONLY = "Only the main admin can do this.";

    /**
     * Dash's own command, sent as the server console, can reset two-step verification, switch the allow-list off or create
     * API keys. In the panel those need the main admin, and everything else it does has its own page with its own right.
     */
    public static boolean needsMainAdmin(String command) {
        return commandCandidates(command).stream().anyMatch(candidate -> "dash".equals(rootOf(candidate)));
    }

    private static int rank(String permission) {
        if (permission == null) {
            return 0;
        }
        return switch (permission) {
            case SERVER_CONTROL -> 4;
            case PLAYER_BAN -> 3;
            case WHITELIST -> 2;
            default -> 1;
        };
    }

    /**
     * The command itself plus every command a wrapper could run. For {@code execute} and {@code return} the text after
     * EVERY " run " keyword is a candidate, not only the first one, so a " run " hidden inside a quoted selector
     * ({@code execute unless entity @e[name=" run "] run op x}) cannot hide the real wrapped command. Function calls
     * inside a wrapper ({@code execute if function ns:f}) are candidates as well.
     */
    public static java.util.List<String> commandCandidates(String command) {
        java.util.List<String> out = new java.util.ArrayList<>();
        String text = command == null ? "" : command.trim();
        out.add(text);
        String root = rootOf(text);
        if (!"execute".equals(root) && !"return".equals(root)) {
            return out;
        }
        String lower = text.toLowerCase(Locale.ROOT);
        for (int i = lower.indexOf(" run "); i >= 0; i = lower.indexOf(" run ", i + 1)) {
            String next = text.substring(i + 5).trim();
            if (!next.isEmpty()) {
                out.add(next);
            }
        }
        for (int i = lower.indexOf(" function "); i >= 0; i = lower.indexOf(" function ", i + 1)) {
            out.add(text.substring(i + 1).trim());
        }
        return out;
    }

    public static String whitelistVerb(String candidate) {
        String lower = candidate.toLowerCase(Locale.ROOT);
        String rest = lower.substring(lower.indexOf("whitelist") + "whitelist".length()).trim();
        return rest.isEmpty() ? "" : rest.split("\\s+")[0];
    }

    /** Hides arguments of commands that carry passwords before the text is stored in a log or shown to readers. */
    public static String maskForLog(String command) {
        if (command == null) {
            return "";
        }
        String text = command.trim();
        String root = rootOf(text);
        if (SECRET_ROOTS.contains(root)) {
            String slash = text.startsWith("/") ? "/" : "";
            return slash + root + " ***";
        }
        if (("lp".equals(root) || "luckperms".equals(root)) && text.toLowerCase(Locale.ROOT).contains("password")) {
            return root + " *** (password)";
        }
        return text;
    }
}
