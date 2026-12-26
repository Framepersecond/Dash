package dash.gamerules;

import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.function.Predicate;

/**
 * Platform free rules for the gamerule editor: who may change which rule, how a rule is shown (label, category,
 * description), value validation and the change itself (key checked against the running server's list).
 *
 * <p>Permissions: {@code dash.web.settings.write} or {@link #ALL_PERMISSION} may change every gamerule; the seven
 * per-rule rights of earlier versions ({@code dash.web.settings.gamerule.keep_inventory} ...) keep working for their rule,
 * under the old name ({@code keepInventory}) as well as the name 1.21.11+/26.x uses ({@code keep_inventory}).
 */
public final class GameRuleCatalog {
    /** Changes any gamerule (the per-rule rights cover one rule each). */
    public static final String ALL_PERMISSION = "dash.web.settings.gamerule.all";
    public static final String SETTINGS_WRITE = "dash.web.settings.write";
    public static final int MAX_KEY_LENGTH = 96;
    /** Category ids in display order; others (mods) follow alphabetically, rules without a category last. */
    public static final List<String> CATEGORY_ORDER = List.of("player", "mobs", "spawning", "drops", "updates", "chat", "misc");

    private static final Map<String, String> PERMISSIONS = new HashMap<>();
    private static final Map<String, String> CATEGORIES = new HashMap<>();
    private static final Map<String, String> DESCRIPTIONS = new HashMap<>();
    /** Old name and new name of a renamed rule point at the same group id. */
    private static final Map<String, String> ALIASES = new HashMap<>();
    private static final Map<String, long[]> BOUNDS = new HashMap<>();

    static {
        permission("dash.web.settings.gamerule.keep_inventory", "keepInventory", "keep_inventory");
        permission("dash.web.settings.gamerule.mob_spawning", "doMobSpawning", "spawn_mobs");
        permission("dash.web.settings.gamerule.daylight_cycle", "doDaylightCycle", "advance_time");
        permission("dash.web.settings.gamerule.weather_cycle", "doWeatherCycle", "advance_weather");
        permission("dash.web.settings.gamerule.mob_griefing", "mobGriefing", "mob_griefing");
        permission("dash.web.settings.gamerule.fire_tick", "doFireTick", "fire_spread_radius_around_player");
        permission("dash.web.settings.gamerule.natural_regeneration", "naturalRegeneration", "natural_health_regeneration");

        describe("Advance time of day", "doDaylightCycle", "advance_time");
        describe("Weather changes over time", "doWeatherCycle", "advance_weather");
        describe("Keep items after death", "keepInventory", "keep_inventory");
        describe("Mobs can change blocks", "mobGriefing", "mob_griefing");
        describe("Fire spreads and burns out", "doFireTick", "fire_spread_radius_around_player");
        describe("Mobs spawn naturally", "doMobSpawning", "spawn_mobs");
        describe("Players regenerate health", "naturalRegeneration", "natural_health_regeneration");

        category("player", "keepInventory", "naturalRegeneration", "natural_health_regeneration", "spectatorsGenerateChunks",
                "spawnRadius", "respawn_radius", "disablePlayerMovementCheck", "player_movement_check",
                "disableElytraMovementCheck", "elytra_movement_check", "doLimitedCrafting", "limited_crafting",
                "doImmediateRespawn", "immediate_respawn", "playersNetherPortalDefaultDelay", "playersNetherPortalCreativeDelay",
                "drowningDamage", "fallDamage", "fireDamage", "freezeDamage", "playersSleepingPercentage",
                "enderPearlsVanishOnDeath", "locatorBar", "pvp");
        category("mobs", "mobGriefing", "maxEntityCramming", "disableRaids", "raids", "forgiveDeadPlayers", "universalAnger");
        category("spawning", "doMobSpawning", "spawn_mobs", "doInsomnia", "spawn_phantoms", "doPatrolSpawning", "spawn_patrols",
                "doTraderSpawning", "spawn_wandering_traders", "doWardenSpawning", "spawn_wardens", "spawnMonsters");
        category("drops", "doMobLoot", "mob_drops", "projectilesCanBreakBlocks", "doTileDrops", "block_drops", "doEntityDrops",
                "entity_drops", "blockExplosionDropDecay", "mobExplosionDropDecay", "tntExplosionDropDecay");
        category("updates", "doFireTick", "allowFireTicksAwayFromPlayer", "fire_spread_radius_around_player", "randomTickSpeed",
                "doDaylightCycle", "advance_time", "doWeatherCycle", "advance_weather", "snowAccumulationHeight",
                "max_snow_accumulation_height", "waterSourceConversion", "lavaSourceConversion", "doVinesSpread", "spread_vines");
        category("chat", "commandBlockOutput", "logAdminCommands", "showDeathMessages", "sendCommandFeedback",
                "announceAdvancements", "show_advancement_messages");
        category("misc", "reducedDebugInfo", "maxCommandChainLength", "max_command_sequence_length", "maxCommandForkCount",
                "max_command_forks", "commandModificationBlockLimit", "max_block_modifications", "globalSoundEvents",
                "minecartMaxSpeed", "max_minecart_speed", "tntExplodes", "allowEnteringNetherUsingPortals",
                "commandBlocksEnabled", "command_blocks_work", "spawnerBlocksEnabled", "spawner_blocks_work");

        bounds(0, 100, "playersSleepingPercentage");
        bounds(0, 8, "snowAccumulationHeight", "max_snow_accumulation_height");
        bounds(1, 1000, "minecartMaxSpeed", "max_minecart_speed");
        bounds(-1, Integer.MAX_VALUE, "fire_spread_radius_around_player");
        bounds(1, Integer.MAX_VALUE, "commandModificationBlockLimit", "max_block_modifications");
    }

    private GameRuleCatalog() {
    }

    private static void permission(String permission, String... keys) {
        for (String key : keys) {
            PERMISSIONS.put(normalize(key), permission);
            ALIASES.put(normalize(key), normalize(keys[0]));
        }
    }

    private static void describe(String text, String... keys) {
        for (String key : keys) {
            DESCRIPTIONS.put(normalize(key), text);
        }
    }

    private static void category(String id, String... keys) {
        for (String key : keys) {
            CATEGORIES.put(normalize(key), id);
        }
    }

    private static void bounds(long min, long max, String... keys) {
        for (String key : keys) {
            BOUNDS.put(normalize(key), new long[] {min, max});
        }
    }

    /** "minecraft:keep_inventory", "keep_inventory" and "keepInventory" all become "keepinventory". */
    public static String normalize(String key) {
        if (key == null) {
            return "";
        }
        String text = key.trim();
        int colon = text.lastIndexOf(':');
        if (colon >= 0) {
            text = text.substring(colon + 1);
        }
        StringBuilder out = new StringBuilder(text.length());
        for (int i = 0; i < text.length(); i++) {
            char c = text.charAt(i);
            if (c != '_' && c != '-' && c != '.') {
                out.append(Character.toLowerCase(c));
            }
        }
        return out.toString();
    }

    /** Syntax check of a key sent by a browser (the real check is against the running server's list). */
    public static boolean validKey(String key) {
        if (key == null || key.isEmpty() || key.length() > MAX_KEY_LENGTH) {
            return false;
        }
        for (int i = 0; i < key.length(); i++) {
            char c = key.charAt(i);
            boolean ok = (c >= 'a' && c <= 'z') || (c >= 'A' && c <= 'Z') || (c >= '0' && c <= '9')
                    || c == '_' || c == ':' || c == '.' || c == '-' || c == '/';
            if (!ok) {
                return false;
            }
        }
        return true;
    }

    /** The per-rule right of earlier versions for this rule (old or new name), or null. */
    public static String specificPermission(String key) {
        return PERMISSIONS.get(normalize(key));
    }

    /** Every right that allows changing {@code key}; holding any one of them is enough. */
    public static String[] permissionsFor(String key) {
        String specific = specificPermission(key);
        return specific == null ? new String[] {ALL_PERMISSION, SETTINGS_WRITE} : new String[] {specific, ALL_PERMISSION, SETTINGS_WRITE};
    }

    public static boolean mayChange(String key, Predicate<String> can) {
        if (can == null) {
            return false;
        }
        for (String permission : permissionsFor(key)) {
            if (can.test(permission)) {
                return true;
            }
        }
        return false;
    }

    /** Category id: the platform's when it tells, else the vanilla category of the rule, else "misc". */
    public static String categoryOf(GameRuleAccess.Rule rule) {
        String own = rule.category() == null ? "" : rule.category().trim().toLowerCase(Locale.ROOT);
        int colon = own.lastIndexOf(':');
        if (colon >= 0 && own.startsWith("minecraft:")) {
            own = own.substring(colon + 1);
        }
        if (own.startsWith("gamerule.category.")) {
            own = own.substring("gamerule.category.".length());
        }
        if (!own.isEmpty()) {
            return own;
        }
        return CATEGORIES.getOrDefault(normalize(rule.key()), "misc");
    }

    public static String categoryLabel(String id) {
        return switch (id == null ? "" : id) {
            case "player" -> "Player";
            case "mobs" -> "Mobs";
            case "spawning" -> "Spawning";
            case "drops" -> "Drops";
            case "updates" -> "World updates";
            case "chat" -> "Chat";
            case "misc" -> "Miscellaneous";
            default -> label(id);
        };
    }

    /** Sort rank of a category id (known ones in {@link #CATEGORY_ORDER}, then the rest). */
    public static int categoryRank(String id) {
        int index = CATEGORY_ORDER.indexOf(id);
        return index < 0 ? CATEGORY_ORDER.size() : index;
    }

    /** Short English description for the rules earlier versions listed, otherwise empty. */
    public static String description(String key) {
        return DESCRIPTIONS.getOrDefault(normalize(key), "");
    }

    /** Readable name from the key: "keep_inventory" and "keepInventory" become "Keep inventory". */
    public static String label(String key) {
        String text = key == null ? "" : key.trim();
        int colon = text.lastIndexOf(':');
        if (colon >= 0) {
            text = text.substring(colon + 1);
        }
        StringBuilder words = new StringBuilder();
        for (int i = 0; i < text.length(); i++) {
            char c = text.charAt(i);
            if (c == '_' || c == '-' || c == '.' || c == '/') {
                words.append(' ');
            } else if (Character.isUpperCase(c) && i > 0 && !Character.isUpperCase(text.charAt(i - 1))) {
                words.append(' ').append(Character.toLowerCase(c));
            } else {
                words.append(Character.toLowerCase(c));
            }
        }
        String joined = words.toString().trim().replaceAll(" +", " ");
        if (joined.isEmpty()) {
            return "";
        }
        joined = (" " + joined + " ").replace(" pvp ", " PvP ").replace(" tnt ", " TNT ").trim();
        return Character.toUpperCase(joined.charAt(0)) + joined.substring(1);
    }

    /** Bounds for an integer rule: the platform's when it reports real ones, else known vanilla bounds, else 0..2^31-1. */
    public static long[] boundsOf(GameRuleAccess.Rule rule) {
        long[] known = BOUNDS.get(normalize(rule.key()));
        boolean platformBounds = rule.min() != 0 || rule.max() != 0;
        if (platformBounds && !(rule.min() == Integer.MIN_VALUE && rule.max() == Integer.MAX_VALUE)) {
            return new long[] {rule.min(), rule.max()};
        }
        if (known != null) {
            return known;
        }
        return new long[] {0, Integer.MAX_VALUE};
    }

    /** The normalised value ("true"/"false" or the number) or null when {@code raw} is not valid for the rule. */
    public static String validate(GameRuleAccess.Rule rule, String raw) {
        String text = raw == null ? "" : raw.trim().toLowerCase(Locale.ROOT);
        if (rule.type() == GameRuleAccess.Type.BOOLEAN) {
            return switch (text) {
                case "true", "on", "1" -> "true";
                case "false", "off", "0" -> "false";
                default -> null;
            };
        }
        if (text.isEmpty() || text.length() > 11) {
            return null;
        }
        long value;
        try {
            value = Long.parseLong(text);
        } catch (NumberFormatException ex) {
            return null;
        }
        long[] b = boundsOf(rule);
        if (value < b[0] || value > b[1] || value < Integer.MIN_VALUE || value > Integer.MAX_VALUE) {
            return null;
        }
        return String.valueOf(value);
    }

    /** The rule called {@code key} in {@code rules}: same key, same key in another spelling, or the renamed rule. */
    public static GameRuleAccess.Rule find(List<GameRuleAccess.Rule> rules, String key) {
        if (rules == null || key == null) {
            return null;
        }
        for (GameRuleAccess.Rule rule : rules) {
            if (rule.key().equals(key)) {
                return rule;
            }
        }
        String wanted = normalize(key);
        for (GameRuleAccess.Rule rule : rules) {
            if (normalize(rule.key()).equals(wanted)) {
                return rule;
            }
        }
        String group = ALIASES.get(wanted);
        if (group != null) {
            for (GameRuleAccess.Rule rule : rules) {
                if (group.equals(ALIASES.get(normalize(rule.key())))) {
                    return rule;
                }
            }
        }
        return null;
    }

    /** Result of {@link #change}: {@code auditDetail} is set on success. */
    public record Change(boolean ok, String message, String auditDetail) {
    }

    /**
     * Validates and applies a change (call on the server thread). {@code world} blank means every world (what older
     * forms meant). The key must be a rule the server reports right now; the value must fit the rule.
     */
    public static Change change(GameRuleAccess access, String world, String key, String rawValue) {
        if (access == null) {
            return new Change(false, "Gamerules are not available on this server.", "");
        }
        if (!validKey(key)) {
            return new Change(false, "Unknown gamerule.", "");
        }
        List<String> worlds = access.worlds();
        if (worlds == null || worlds.isEmpty()) {
            return new Change(false, "No world is loaded yet.", "");
        }
        String scope = world == null || world.isBlank() ? GameRuleAccess.ALL_WORLDS : world.trim();
        if (!access.perWorld()) {
            scope = GameRuleAccess.ALL_WORLDS;
        }
        if (!GameRuleAccess.ALL_WORLDS.equals(scope) && !worlds.contains(scope)) {
            return new Change(false, "Unknown world.", "");
        }
        GameRuleAccess.Rule rule = find(access.rules(scope), key);
        if (rule == null) {
            return new Change(false, "Unknown gamerule.", "");
        }
        String value = validate(rule, rawValue);
        if (value == null) {
            if (rule.type() == GameRuleAccess.Type.INTEGER) {
                long[] b = boundsOf(rule);
                return new Change(false, "Enter a whole number from " + b[0] + " to " + b[1] + ".", "");
            }
            return new Change(false, "Invalid value.", "");
        }
        String problem;
        try {
            problem = access.apply(scope, rule.key(), value);
        } catch (RuntimeException ex) {
            problem = "The server refused the change.";
        }
        if (problem != null) {
            return new Change(false, problem, "");
        }
        return new Change(true, "", "rule=" + rule.key() + " value=" + value + " world="
                + (GameRuleAccess.ALL_WORLDS.equals(scope) ? "all" : scope));
    }
}
