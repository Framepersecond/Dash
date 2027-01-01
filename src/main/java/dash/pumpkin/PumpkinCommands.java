package dash.pumpkin;

import dash.security.ConsoleCommandPolicy;

import java.util.List;
import java.util.Set;

/**
 * Which console commands reach the real server on Pumpkin. The game's own commands run inside the hidden Paper core there and
 * change nothing, so those Dash can do itself are translated and the rest is refused with a reason.
 */
public final class PumpkinCommands {
    /** Commands Dash carries out itself. */
    public static final Set<String> TRANSLATED = Set.of("stop", "ban", "pardon", "banlist", "whitelist", "gamerule", "difficulty", "time",
            "weather", "kick", "op", "deop", "say", "save-all", "list", "give", "clear", "gamemode", "tp", "teleport", "tell", "msg", "w", "xp", "experience");
    /** The other commands of the game: only the hidden Paper core would see them. */
    static final Set<String> UNREACHABLE = Set.of("advancement", "attribute", "ban-ip", "bossbar", "clone", "compute", "damage", "data", "datapack", "debug",
            "defaultgamemode", "dialog", "effect", "enchant", "execute", "fetchprofile", "fill", "fillbiome", "forceload", "function",
            "item", "jfr", "kill", "locate", "loot", "me", "pardon-ip", "particle", "perf", "place", "playsound", "posteffect", "raid",
            "random", "recipe", "reload", "return", "ride", "rotate", "save-off", "save-on", "schedule", "scoreboard", "seed", "setblock",
            "setidletimeout", "setworldspawn", "spawnpoint", "spectate", "spreadplayers", "stopsound", "stopwatch", "summon", "swing", "tag", "team",
            "teammsg", "test", "tick", "title", "tm", "transfer", "trigger", "waypoint", "worldborder");

    public enum Kind {
        /** A command of a plugin: runs as usual. */
        PLUGIN,
        TRANSLATED,
        UNREACHABLE
    }

    private PumpkinCommands() {
    }

    public static Kind kind(String command) {
        String root = ConsoleCommandPolicy.rootOf(command);
        return TRANSLATED.contains(root) ? Kind.TRANSLATED : UNREACHABLE.contains(root) ? Kind.UNREACHABLE : Kind.PLUGIN;
    }

    /** The words after the command name. */
    public static List<String> arguments(String command) {
        String[] parts = command.trim().split("\\s+");
        return List.of(parts).subList(1, parts.length);
    }

    /** "6000", "300s", "2d" or a time of day as ticks; -1 when it is none. */
    public static long ticks(String text) {
        switch (text) {
            case "day" -> {
                return 1000;
            }
            case "noon" -> {
                return 6000;
            }
            case "night" -> {
                return 13000;
            }
            case "midnight" -> {
                return 18000;
            }
            default -> {
                if (!text.matches("\\d{1,9}(\\.\\d{1,4})?[tsd]?")) {
                    return -1;
                }
                char unit = text.charAt(text.length() - 1);
                double number = Double.parseDouble(Character.isDigit(unit) ? text : text.substring(0, text.length() - 1));
                return Math.round(number * (unit == 's' ? 20 : unit == 'd' ? 24000 : 1));
            }
        }
    }
}
