package dash.playeredit;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.function.Function;
import java.util.regex.Pattern;

/**
 * What the panel asks the server to build: an item id (or a full expert spec in {@code /give} syntax) plus the structured
 * customization from the Customize form. The server never concatenates these into one syntax string: the platform builds the
 * stack with the game's own parser for {@link #spec()} and applies the rest through typed calls, so every game version gets the
 * syntax it understands, and the result is shown back as the game's own component text.
 *
 * <p>Platform free. {@link #parse} validates every field and says what is wrong in one plain sentence.
 */
public record ItemDraft(String spec, String name, List<String> lore, Map<String, Integer> enchants, boolean unsafe,
        boolean unbreakable, Integer stackSize) {
    public static final int MAX_ENCHANTS = 32;
    public static final int MAX_LEVEL = 255;

    private static final Pattern ENCHANT = Pattern.compile("[a-z0-9_.-]{1,64}:[a-z0-9_./-]{1,128}");

    public ItemDraft {
        spec = spec == null ? "" : spec;
        name = name == null ? "" : name;
        lore = lore == null ? List.of() : List.copyOf(lore);
        enchants = enchants == null ? Map.of() : Collections.unmodifiableMap(new LinkedHashMap<>(enchants));
    }

    /** An item without customization. */
    public static ItemDraft plain(String spec) {
        return new ItemDraft(spec, "", List.of(), Map.of(), false, false, null);
    }

    /** True when the draft is only an id/spec (no name, lore, enchantments, unbreakable or stack size). */
    public boolean isPlain() {
        return name.isEmpty() && lore.isEmpty() && enchants.isEmpty() && !unbreakable && stackSize == null;
    }

    /** True when the draft needs more than the panel's plain give right: components in the spec, or any customization. */
    public boolean needsEdit() {
        return !isPlain() || !spec.equals(PlayerEditRules.specId(spec));
    }

    /** The registry id of the item. */
    public String id() {
        return PlayerEditRules.specId(spec);
    }

    public List<RichText.Run> nameRuns() {
        return RichText.parse(name);
    }

    public List<List<RichText.Run>> loreRuns() {
        List<List<RichText.Run>> out = new ArrayList<>();
        for (String line : lore) {
            out.add(RichText.parse(line));
        }
        return out;
    }

    /** Result of {@link #parse}: the draft, or the problem. */
    public record Parse(ItemDraft draft, String problem) {
        public boolean ok() {
            return draft != null;
        }
    }

    /**
     * Reads a draft from request parameters: {@code spec} (or {@code id}/{@code material}), {@code name}, {@code lore} (lines
     * separated by line breaks), {@code ench} ({@code id=level} pairs separated by commas), {@code unsafe}, {@code unbreakable}
     * and {@code stack} (1 to 99).
     */
    public static Parse parse(Function<String, String> param) {
        String raw = firstNonEmpty(param.apply("spec"), param.apply("id"), param.apply("material"));
        String spec = PlayerEditRules.normalizeSpec(raw);
        if (spec == null) {
            return new Parse(null, "Enter an item id, optionally with components, for example minecraft:dirt[max_stack_size=99].");
        }
        String name = clean(param.apply("name"));
        String problem = RichText.nameProblem(name);
        if (problem != null) {
            return new Parse(null, problem);
        }
        List<String> lore = new ArrayList<>();
        String loreRaw = param.apply("lore");
        if (loreRaw != null && !loreRaw.isBlank()) {
            for (String line : loreRaw.replace("\r", "").split("\n", -1)) {
                lore.add(line);
            }
            while (!lore.isEmpty() && lore.get(lore.size() - 1).isBlank()) {
                lore.remove(lore.size() - 1);
            }
        }
        problem = RichText.loreProblem(lore);
        if (problem != null) {
            return new Parse(null, problem);
        }
        boolean unsafe = flag(param.apply("unsafe"));
        Map<String, Integer> enchants = new LinkedHashMap<>();
        String enchRaw = param.apply("ench");
        if (enchRaw != null && !enchRaw.isBlank()) {
            for (String pair : enchRaw.split(",")) {
                String p = pair.trim();
                if (p.isEmpty()) {
                    continue;
                }
                int eq = p.lastIndexOf('=');
                if (eq < 1) {
                    return new Parse(null, "An enchantment needs a name and a level.");
                }
                String id = p.substring(0, eq).trim().toLowerCase(Locale.ROOT);
                if (!id.contains(":")) {
                    id = "minecraft:" + id;
                }
                if (!ENCHANT.matcher(id).matches()) {
                    return new Parse(null, "Unknown enchantment.");
                }
                Integer level = PlayerEditRules.intIn(p.substring(eq + 1), 1, MAX_LEVEL);
                if (level == null) {
                    return new Parse(null, "An enchantment level must be a whole number from 1 to " + MAX_LEVEL + ".");
                }
                enchants.put(id, level);
                if (enchants.size() > MAX_ENCHANTS) {
                    return new Parse(null, "At most " + MAX_ENCHANTS + " enchantments are possible.");
                }
            }
        }
        Integer stack = null;
        String stackRaw = param.apply("stack");
        if (stackRaw != null && !stackRaw.isBlank()) {
            stack = PlayerEditRules.intIn(stackRaw, 1, PlayerEditRules.MAX_STACK_LIMIT);
            if (stack == null) {
                return new Parse(null, "The stack size must be a whole number from 1 to " + PlayerEditRules.MAX_STACK_LIMIT + ".");
            }
        }
        return new Parse(new ItemDraft(spec, name, lore, enchants, unsafe, flag(param.apply("unbreakable")), stack), null);
    }

    /** The problem with an enchantment level when unsafe levels are off ({@code max} is the enchantment's normal maximum), or null. */
    public static String levelProblem(int level, int max, boolean unsafe) {
        if (level < 1) {
            return "An enchantment level must be at least 1.";
        }
        if (!unsafe && level > max) {
            return "This enchantment goes up to level " + max + " normally. Turn on unsafe levels to go higher.";
        }
        return null;
    }

    /** {@code id=level,id=level} as the panel sends it. */
    public static String enchantText(Map<String, Integer> enchants) {
        StringBuilder b = new StringBuilder();
        for (Map.Entry<String, Integer> e : enchants.entrySet()) {
            if (b.length() > 0) {
                b.append(',');
            }
            b.append(e.getKey()).append('=').append(e.getValue());
        }
        return b.toString();
    }

    private static String firstNonEmpty(String... values) {
        for (String v : values) {
            if (v != null && !v.isBlank()) {
                return v;
            }
        }
        return "";
    }

    private static String clean(String s) {
        return s == null ? "" : s.replace("\r", "").replace("\n", " ").trim();
    }

    private static boolean flag(String v) {
        return v != null && (v.equals("1") || v.equalsIgnoreCase("true") || v.equalsIgnoreCase("on"));
    }
}
