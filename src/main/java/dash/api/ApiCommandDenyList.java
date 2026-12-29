package dash.api;

import dash.security.ConsoleCommandPolicy;

import java.util.Locale;
import java.util.Set;

/**
 * Console commands that an API token can never send, whatever its scopes or its owner's rights: they stop or
 * restart the server, hand out operator status, edit permission plugins, lift bans by address, switch the whitelist
 * off, reload plugins or manage Dash itself. A person may still do these in the panel (with the matching right and
 * the guardrails); a leaked token must not be able to.
 *
 * <p>Wrapping is looked through: {@code execute as @a run stop} is refused like {@code stop}, and a plugin namespace
 * ({@code minecraft:stop}, {@code bukkit:reload}) does not help.
 */
public final class ApiCommandDenyList {

    private static final Set<String> DENIED_ROOTS = Set.of(
            "stop", "restart", "end", "shutdown", "reload", "rl", "save-off", "op", "deop",
            "ban-ip", "banip", "pardon-ip", "unbanip", "ipban",
            "plugman", "plugmanx", "lp", "luckperms", "perm", "permission", "perms", "pex", "permissions", "groupmanager", "manuadd", "manudel",
            "dash", "rcon", "function", "attachdebugger");

    private ApiCommandDenyList() {
    }

    /** Null when the command may be sent through the API, otherwise the sentence for the caller. */
    public static String problem(String command) {
        return problem(command, Set.of());
    }

    /** As {@link #problem(String)} with additional operator-defined command roots. */
    public static String problem(String command, Set<String> extraRoots) {
        String basic = ConsoleCommandPolicy.problem(command);
        if (basic != null) {
            return basic;
        }
        for (String candidate : ConsoleCommandPolicy.commandCandidates(command)) {
            String root = ConsoleCommandPolicy.rootOf(candidate);
            if (DENIED_ROOTS.contains(root) || (extraRoots != null && extraRoots.contains(root))) {
                return "The command \"" + root + "\" is not available through the API.";
            }
            if ("whitelist".equals(root)) {
                String verb = ConsoleCommandPolicy.whitelistVerb(candidate);
                if ("off".equals(verb) || "reload".equals(verb)) {
                    return "\"whitelist " + verb + "\" is not available through the API.";
                }
            }
        }
        return null;
    }
}
