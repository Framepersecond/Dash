package dash.playeredit;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * What the panel knows about player attributes, platform free: friendly names, one-line descriptions, groups, the range a slider
 * covers (the hard limits come from the game), the vanilla value of a player and the presets (Giant, Tiny, ...). Attributes
 * that a game version adds are not in the table: they land in the group "Other" with a readable name made from their id.
 *
 * <p>The descriptions say honestly what each value does in game, including what only the client applies.
 */
public final class AttributeCatalog {
    public static final List<String> GROUPS = List.of("combat", "movement", "health", "reach", "other");
    public static final Map<String, String> GROUP_NAMES = Map.of("combat", "Combat", "movement", "Movement", "health", "Health & body", "reach", "Reach & mining", "other", "Other");

    private static final Map<String, Meta> TABLE = new LinkedHashMap<>();
    private static final List<Preset> PRESETS = new ArrayList<>();

    /** Panel facts about one attribute. {@code playerDefault} is the vanilla base value of a player (NaN when unknown). */
    public record Meta(String key, String group, String icon, String name, String description, double softMin, double softMax, double step,
            String unit, double playerDefault, String note) {
        public boolean known() {
            return !key.isEmpty() && !description.isEmpty();
        }
    }

    /** A named set of attribute values. */
    public record Preset(String id, String name, String icon, String description, Map<String, Double> values) {
    }

    /** One planned change: attribute and the value to set (already inside the attribute's limits). */
    public record Step(String key, double value) {
    }

    /** What a preset does to one player: the steps and how many of its attributes this player does not have. */
    public record Plan(List<Step> steps, int skipped) {
    }

    private AttributeCatalog() {
    }

    private static void meta(String key, String group, String icon, String name, String description, double softMin, double softMax, double step,
            String unit, double playerDefault, String note) {
        TABLE.put(key, new Meta(key, group, icon, name, description, softMin, softMax, step, unit, playerDefault, note));
    }

    private static void preset(String id, String name, String icon, String description, Object... pairs) {
        Map<String, Double> values = new LinkedHashMap<>();
        for (int i = 0; i + 1 < pairs.length; i += 2) {
            values.put((String) pairs[i], ((Number) pairs[i + 1]).doubleValue());
        }
        PRESETS.add(new Preset(id, name, icon, description, values));
    }

    static {
        meta("attack_damage", "combat", "swords", "Attack damage", "Damage of one hit with bare hands, before weapons and enchantments.", 0, 20, 0.5, "", 1.0, "");
        meta("attack_speed", "combat", "bolt", "Attack speed", "How fast the attack cooldown recharges, in hits per second.", 0, 20, 0.1, "", 4.0, "");
        meta("attack_knockback", "combat", "sports_martial_arts", "Attack knockback", "Extra knockback of every hit.", 0, 5, 0.1, "", 0.0, "");
        meta("sweeping_damage_ratio", "combat", "autorenew", "Sweeping damage", "Share of the damage that sweeping attacks pass on to nearby targets.", 0, 1, 0.05, "", 0.0, "");
        meta("armor", "combat", "shield", "Armor", "Armor points. Each point blocks a part of the damage taken; 20 is a full set of diamond armor.", 0, 30, 1, "", 0.0, "");
        meta("armor_toughness", "combat", "security", "Armor toughness", "Makes armor hold up better against very strong hits.", 0, 20, 0.5, "", 0.0, "");
        meta("knockback_resistance", "combat", "anchor", "Knockback resistance", "How much of any knockback is ignored. 1 means the player cannot be pushed back.", 0, 1, 0.05, "", 0.0, "");
        meta("explosion_knockback_resistance", "combat", "crisis_alert", "Explosion resistance", "How much of the knockback from explosions is ignored.", 0, 1, 0.05, "", 0.0, "");

        meta("movement_speed", "movement", "directions_run", "Walking speed", "Base walking speed. The vanilla value of 0.1 is about 4.3 blocks per second.", 0, 0.5, 0.005, "", 0.1,
                "Applies to walking and sprinting. Flying and elytra speed are separate and not changed.");
        meta("sneaking_speed", "movement", "airline_seat_legroom_reduced", "Sneaking speed", "How much of the walking speed is kept while sneaking.", 0, 1, 0.05, "", 0.3, "");
        meta("jump_strength", "movement", "keyboard_double_arrow_up", "Jump strength", "How powerful a jump is. 0.42 clears a little more than one block.", 0, 2, 0.02, "", 0.42, "");
        meta("gravity", "movement", "south", "Gravity", "How strongly the player is pulled down. Low values make the player float.", 0, 0.2, 0.005, "", 0.08,
                "Also changes how long a fall lasts. The client predicts movement, so very high values can feel jerky.");
        meta("step_height", "movement", "stairs", "Step height", "The highest block the player can walk up without jumping.", 0, 5, 0.1, "blocks", 0.6,
                dash.web.Words.pick("Applied by the client when it predicts movement; some anti-cheat plugins object to high values.", "Applied by the client when it predicts movement; some anti-cheat mods object to high values."));
        meta("safe_fall_distance", "movement", "height", "Safe fall distance", "How many blocks the player can fall without taking damage.", 0, 100, 1, "blocks", 3.0, "");
        meta("fall_damage_multiplier", "movement", "falling", "Fall damage", "Multiplier for fall damage. 0 means no fall damage at all.", 0, 5, 0.1, "\u00d7", 1.0, "");
        meta("water_movement_efficiency", "movement", "pool", "Water movement", "How much of the slowdown in water is ignored (like Depth Strider).", 0, 1, 0.05, "", 0.0, "");
        meta("movement_efficiency", "movement", "landscape", "Terrain efficiency", "How much of the slowdown from blocks such as soul sand is ignored.", 0, 1, 0.05, "", 0.0, "");

        meta("max_health", "health", "favorite", "Max health", "Health points; 2 points are one heart. Health drops to the new maximum if it is above it.", 2, 100, 2, "HP", 20.0, "");
        meta("max_absorption", "health", "health_and_safety", "Max absorption", "How many extra yellow hearts, for example from golden apples, can be added.", 0, 40, 2, "HP", 0.0, "");
        meta("scale", "health", "zoom_out_map", "Size", "Scales the player's model, hitbox and camera. Everybody on the server sees it.", 0.1, 5, 0.05, "\u00d7", 1.0,
                "Reach is not scaled with it: change the reach settings too (the Giant and Tiny presets do).");
        meta("burning_time", "health", "local_fire_department", "Burning time", "Multiplier for how long the player keeps burning. 0 puts fires out at once.", 0, 5, 0.1, "\u00d7", 1.0, "");
        meta("oxygen_bonus", "health", "air", "Breath", "Chance to not lose air underwater, like Respiration. Higher values hold the breath much longer.", 0, 10, 0.5, "", 0.0, "");

        meta("block_interaction_range", "reach", "back_hand", "Block reach", "How far the player can place and break blocks.", 0, 20, 0.5, "blocks", 4.5, "");
        meta("entity_interaction_range", "reach", "ads_click", "Attack reach", "How far the player can hit mobs and players, and open villager trades.", 0, 20, 0.5, "blocks", 3.0, "");
        meta("block_break_speed", "reach", "construction", "Mining speed", "Multiplier for how fast blocks break.", 0, 10, 0.1, "\u00d7", 1.0, "");
        meta("mining_efficiency", "reach", "hardware", "Mining efficiency", "Extra mining speed with the right tool, like the Efficiency enchantment.", 0, 10, 0.5, "", 0.0, "");
        meta("submerged_mining_speed", "reach", "scuba_diving", "Underwater mining", "Share of the mining speed that is kept underwater.", 0, 1, 0.05, "", 0.2, "");

        meta("luck", "other", "casino", "Luck", "Raises the chance of better loot wherever a loot table uses luck, for example fishing.", -10, 10, 1, "", 0.0, "");

        preset("giant", "Giant", "unfold_more", "Three times as tall, steps over blocks and reaches far.",
                "scale", 3, "step_height", 1.8, "block_interaction_range", 8, "entity_interaction_range", 5, "movement_speed", 0.12);
        preset("tiny", "Tiny", "unfold_less", "A small player that squeezes through one-block gaps.",
                "scale", 0.4, "step_height", 0.4, "block_interaction_range", 3, "entity_interaction_range", 2, "movement_speed", 0.09, "jump_strength", 0.35);
        preset("speedy", "Speedy", "speed", "Fast on foot and quick to jump.",
                "movement_speed", 0.2, "sneaking_speed", 0.6, "jump_strength", 0.55, "step_height", 1.0);
        preset("tank", "Tank", "shield", "Lots of health and armor, but slower.",
                "max_health", 60, "armor", 20, "armor_toughness", 8, "knockback_resistance", 0.8, "movement_speed", 0.085);
        preset("feather", "Feather", "air", "Low gravity, high jumps and no fall damage.",
                "gravity", 0.02, "jump_strength", 0.6, "safe_fall_distance", 100, "fall_damage_multiplier", 0);
        preset("glass", "Glass cannon", "flare", "Hits hard and fast, but very little health.",
                "max_health", 6, "attack_damage", 10, "attack_speed", 6, "movement_speed", 0.13);
    }

    public static List<Preset> presets() {
        return List.copyOf(PRESETS);
    }

    public static Preset preset(String id) {
        for (Preset p : PRESETS) {
            if (p.id().equals(id)) {
                return p;
            }
        }
        return null;
    }

    /** {@code minecraft:generic.max_health} and {@code max_health} both give {@code max_health}. */
    public static String core(String key) {
        String k = key == null ? "" : key.toLowerCase(Locale.ROOT);
        int colon = k.indexOf(':');
        if (colon >= 0) {
            k = k.substring(colon + 1);
        }
        for (String prefix : List.of("generic.", "player.", "zombie.", "horse.")) {
            if (k.startsWith(prefix)) {
                k = k.substring(prefix.length());
            }
        }
        return k;
    }

    /** The facts about {@code key}; unknown attributes get the group "other" and a readable name made from the id. */
    public static Meta meta(String key) {
        String core = core(key);
        Meta m = TABLE.get(core);
        if (m != null) {
            return m;
        }
        return new Meta(core, "other", "tune", readable(core), "", Double.NaN, Double.NaN, Double.NaN, "", Double.NaN, "");
    }

    /** {@code air_drag_modifier} gives {@code Air drag modifier}. */
    public static String readable(String core) {
        String s = core == null ? "" : core.replace('.', ' ').replace('_', ' ').trim();
        if (s.isEmpty()) {
            return "Attribute";
        }
        return Character.toUpperCase(s.charAt(0)) + s.substring(1);
    }

    /**
     * The value a reset goes back to: the game's own default for the player when the platform knows it, else the vanilla table,
     * else NaN.
     */
    public static double defaultFor(String key, double fromGame) {
        if (Double.isFinite(fromGame)) {
            return fromGame;
        }
        return meta(key).playerDefault();
    }

    /**
     * What applying {@code preset} would do to a player with {@code available} attributes (key to {min, max}): one step per
     * attribute the player has, the value clamped into the attribute's limits; attributes this game version or player does not
     * have are counted as skipped.
     */
    public static Plan plan(Preset preset, Map<String, double[]> available) {
        List<Step> steps = new ArrayList<>();
        int skipped = 0;
        for (Map.Entry<String, Double> e : preset.values().entrySet()) {
            double[] bounds = null;
            String key = null;
            for (Map.Entry<String, double[]> a : available.entrySet()) {
                if (core(a.getKey()).equals(core(e.getKey()))) {
                    bounds = a.getValue();
                    key = a.getKey();
                    break;
                }
            }
            if (key == null) {
                skipped++;
                continue;
            }
            double v = e.getValue();
            if (bounds != null && bounds.length == 2 && Double.isFinite(bounds[0]) && Double.isFinite(bounds[1])) {
                v = Math.max(bounds[0], Math.min(bounds[1], v));
            }
            steps.add(new Step(key, v));
        }
        return new Plan(steps, skipped);
    }

    /** Parses {@code key=value,key=value} (at most 40 pairs); null when malformed. Keys are kept as typed. */
    public static Map<String, Double> parseChanges(String text) {
        Map<String, Double> out = new LinkedHashMap<>();
        if (text == null || text.isBlank()) {
            return out;
        }
        for (String pair : text.split(",")) {
            String p = pair.trim();
            int eq = p.lastIndexOf('=');
            if (eq < 1) {
                return null;
            }
            String key = p.substring(0, eq).trim().toLowerCase(Locale.ROOT);
            Double value = PlayerEditRules.decimal(p.substring(eq + 1));
            if (!PlayerEditRules.validAttributeKey(key) || value == null || out.size() >= 40) {
                return null;
            }
            out.put(key, value);
        }
        return out;
    }

    /** All texts of the table and the presets, for the translation run. */
    public static List<String> texts() {
        List<String> out = new ArrayList<>(GROUP_NAMES.values());
        for (Meta m : TABLE.values()) {
            out.add(m.name());
            out.add(m.description());
            if (!m.note().isEmpty()) {
                out.add(m.note());
            }
        }
        for (Preset p : PRESETS) {
            out.add(p.name());
            out.add(p.description());
        }
        return out;
    }
}
