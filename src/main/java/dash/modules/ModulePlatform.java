package dash.modules;

import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * What the game server does for modules. One implementation per platform; the engine itself knows no Bukkit and no loader.
 * Everything is called on the server thread.
 */
public interface ModulePlatform {
    /** Every effect a platform may offer; {@link #supports} says which ones really work there. */
    List<String> EFFECTS = List.of("teleport", "spread", "give", "heal", "feed", "fly", "speed", "god", "freeze", "vanish", "mode", "effect", "kick",
            "sound", "title", "actionbar", "sidebar", "tablist", "tabname", "open", "skipnight", "chat", "inventory",
            "money", "take", "perform", "dash", "menu", "discord", "typed",
            "block", "fill", "summon", "drop", "explode", "lightning", "weather", "clock",
            "xp", "levels", "health", "food", "hurt", "burn", "push", "clearitems", "respawnpoint", "equip", "particle", "bossbar", "rank", "nametag", "nick", "skin");

    /** A right the server knows: {@code by} is the plugin or part it belongs to, {@code who} has it anyway (everyone, team, nobody). */
    record Known(String node, String about, String by, String who) {
    }

    /** One button of a menu: an item as {@code give} understands it, with a name and lines of text (section sign colours). */
    record MenuItem(String item, String name, String lore) {
    }

    /** Commands of the game that run the server: a module only gets them when the admin says so. */
    java.util.Set<String> GUARDED = java.util.Set.of("ban", "ban-ip", "banlist", "deop", "kick", "op", "pardon", "pardon-ip", "plugins", "pl", "reload", "restart", "save-all",
            "save-off", "save-on", "stop", "version", "whitelist");

    /** {@code test}: other players must not notice it, so it replaces nothing. {@code first}: the admin wants this command instead of the one another plugin has under this name. */
    record Command(String module, String name, List<String> aliases, String about, boolean first, boolean test) {
    }

    /** What the engine wants to hear about. */
    interface Listener {
        /** Something happened; the engine may change {@code values} ("message", "format", "cancelled"). */
        void event(String type, UUID player, Map<String, Object> values);

        /** True when some running module listens to this event. */
        boolean listens(String type);

        /** Whether an online player has a permission of a module ("see"). */
        boolean can(String module, UUID player, String node);

        boolean mayUse(String module, String command, UUID player);

        void run(String module, String command, UUID player, List<String> arguments);

        List<String> complete(String module, String command, UUID player, List<String> arguments);

        /** A player clicked a place of the menu; {@code kind} is left, right or shift. */
        void click(UUID player, int slot, String kind);

        /** The menu of a player is gone. */
        void closed(UUID player);

        ModuleBank bank();

        /**
         * What the ranks of Dash say about a right: null when nothing is set or the module Ranks is off. {@code world} is where the
         * player is. May be called from any thread.
         */
        Boolean right(UUID player, String world, String node);

        /** The ranks for other plugins, or null while the module Ranks is not on for everyone. Reading works from any thread. */
        ModuleRanks ranks();

        /** Whether this player sees the real names of players with another one. */
        boolean knows(UUID player);

        /** The money of Dash is in use (the module Economy is on), so other plugins may be offered it. */
        boolean economy();

        /** "1,250 $" */
        String price(double amount);
    }

    void start(Listener listener);

    void stop();

    /** Replaces the commands of all modules. Returns the names another plugin already uses; they stay with that plugin, except for {@link Command#first}. */
    List<String> commands(List<Command> commands);

    boolean supports(String effect);

    List<UUID> online();

    /** The online player with this name (any case), or null. */
    UUID find(String name);

    /** A property of an online player ("name", "place", "health", ...), or null. */
    Object property(UUID player, String key);

    /** Set by a permission plugin: true or false; null when nothing is set. */
    Boolean permission(UUID player, String node);

    /** The ranks changed: rights that were handed to the game before have to be looked up again. */
    default void rights() {
    }

    /** Another permission tool that runs here and decides instead of the ranks of Dash, or null. */
    default String otherRights() {
        return null;
    }

    /** Every right the server knows, for the panel. */
    default List<Known> knownRights() {
        return List.of();
    }

    /** right → the rights that contain it, with the value they give it. */
    default Map<String, Map<String, Boolean>> insideRights() {
        return Map.of();
    }

    /** Properties of the server: "online", "max", "tps", "worlds", "world". */
    Object server(String key);

    /** Shows text; the section sign carries the colours. A null player is the console. */
    void tell(UUID player, String text);

    /** Does one of {@link #EFFECTS}. Throws {@link ModuleExpr.Problem} with the reason when it cannot be done. */
    void effect(UUID player, String effect, Map<String, Object> values);

    /**
     * Looks at the world: "block" and "biome" (names without "minecraft:"), "surface" (the place on top of the highest block) and
     * "mobs" (how many creatures are within {@code radius}, {@code type} empty: all but players). Null where nothing is loaded.
     */
    default Object look(String what, Map<String, Object> place, double radius, String type) {
        return null;
    }

    /** How many plain or special items of this kind a player carries. */
    default int count(UUID player, String item) {
        return 0;
    }

    /** The things a player carries, as texts {@code give} understands. */
    List<Object> inventory(UUID player);

    /**
     * Takes items away, only when all of them are there and only plain ones (no own name, enchantment or damage). Texts as
     * {@code give} understands them.
     */
    boolean take(UUID player, List<Object> items);

    /** Shows a menu of 9 to 54 places ({@code null}: empty place), or closes it when {@code slots} is null. An open one is only changed. */
    void menu(UUID player, String title, List<MenuItem> slots);

    /** Whether a command with this name exists. */
    boolean known(String command);

    /** The player runs a command that was already checked, with their own rights. */
    void perform(UUID player, String command);

    /** Another plugin that keeps the money of the server, or null. */
    default ModuleBank.Outside money() {
        return null;
    }

    /** Runs a console command that was already checked. */
    void console(String command);
}
