package dash.gamerules;

import java.util.List;

/**
 * The server's gamerules as the panel sees them. Implemented once per platform ({@code PlatformGameRules}: Paper reads
 * the Bukkit API, the mods read the loader's game rule registry), so the page and the action handler stay platform free.
 * Every rule comes from the running server: nothing is hard coded, rules added by a newer game version or a mod appear
 * on their own.
 */
public interface GameRuleAccess {

    /** Scope value meaning "every world". */
    String ALL_WORLDS = "*";

    /**
     * The worlds whose gamerules can be read and changed, the default world first. Empty while no world is loaded. On
     * platforms where gamerules are server wide ({@link #perWorld()} false) this is a single entry.
     */
    List<String> worlds();

    /** Whether every world has its own gamerules (Paper) or one set applies to the whole server (vanilla, the mods). */
    boolean perWorld();

    /**
     * All rules with their current value in {@code world} (a name from {@link #worlds()}; {@link #ALL_WORLDS} or an
     * unknown name reads the default world and marks rules whose value differs between worlds). Empty when no world is
     * loaded. Must be safe to call from a web thread (reads only).
     */
    List<Rule> rules(String world);

    /**
     * Sets {@code key} (a key reported by {@link #rules}) to {@code value} (already validated: "true"/"false" or a
     * whole number inside the rule's bounds) in {@code world}, or in every world for {@link #ALL_WORLDS}. Called on
     * the server thread. Returns null on success, otherwise a short reason for the operator.
     */
    String apply(String world, String key, String value);

    /** Value types the panel can edit. */
    enum Type { BOOLEAN, INTEGER }

    /**
     * One gamerule. {@code key} is what the server calls it (for example {@code keep_inventory} on 1.21.11+/26.x or
     * {@code keepInventory} before); {@code category} is a lower case id ({@code player}, {@code mobs}, ...) or empty
     * when the platform does not tell; {@code min}/{@code max} bound integer rules.
     */
    record Rule(String key, Type type, String value, String defaultValue, String category, long min, long max,
                boolean differs) {
        public Rule {
            key = key == null ? "" : key;
            type = type == null ? Type.BOOLEAN : type;
            value = value == null ? "" : value;
            defaultValue = defaultValue == null ? "" : defaultValue;
            category = category == null ? "" : category;
            if (min > max) {
                long swap = min;
                min = max;
                max = swap;
            }
        }

        public static Rule bool(String key, boolean value, Boolean defaultValue, String category) {
            return new Rule(key, Type.BOOLEAN, String.valueOf(value), defaultValue == null ? "" : String.valueOf(defaultValue),
                    category, 0, 1, false);
        }

        public static Rule integer(String key, int value, Integer defaultValue, String category, long min, long max) {
            return new Rule(key, Type.INTEGER, String.valueOf(value), defaultValue == null ? "" : String.valueOf(defaultValue),
                    category, min, max, false);
        }

        public Rule withDiffers(boolean differsNow) {
            return new Rule(key, type, value, defaultValue, category, min, max, differsNow);
        }
    }
}
