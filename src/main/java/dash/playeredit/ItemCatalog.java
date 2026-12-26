package dash.playeredit;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * The item and enchantment registry of the running game as the picker needs it, platform free: the records the platforms fill
 * from the real registries, the category of an item, and the search (ranked by how well the name or id matches).
 *
 * <p>Categories are derived from properties every platform can read (block, edible, durability, id patterns), because the
 * server software has no creative tab API; the result is the same on every project.
 */
public final class ItemCatalog {
    /** Largest page of results one search returns. */
    public static final int MAX_PAGE = 100;
    public static final int DEFAULT_PAGE = 60;
    public static final int MAX_QUERY = 64;

    /** Category ids in display order ({@code all} is not a category of an item). */
    public static final List<String> CATEGORIES = List.of("all", "blocks", "tools", "armor", "food", "redstone", "brewing", "materials", "eggs", "operator", "misc");

    /** Shown first when nothing is typed. */
    private static final List<String> POPULAR = List.of("diamond_sword", "diamond_pickaxe", "diamond_axe", "diamond_shovel", "netherite_ingot", "diamond",
            "emerald", "gold_ingot", "iron_ingot", "golden_apple", "enchanted_golden_apple", "cooked_beef", "bread", "torch", "cobblestone", "dirt", "oak_planks",
            "oak_log", "bow", "arrow", "shield", "elytra", "firework_rocket", "ender_pearl", "experience_bottle", "totem_of_undying", "water_bucket",
            "tnt", "command_block", "chest", "ender_chest", "shulker_box", "crafting_table", "furnace");

    private static final Set<String> OPERATOR = Set.of("command_block", "chain_command_block", "repeating_command_block", "command_block_minecart",
            "structure_block", "structure_void", "jigsaw", "barrier", "light", "debug_stick", "bedrock", "spawner", "trial_spawner", "vault", "reinforced_deepslate",
            "end_portal_frame", "knowledge_book", "test_block", "test_instance_block", "dragon_egg", "budding_amethyst", "petrified_oak_slab", "farmland", "player_head");
    private static final Set<String> BREWING = Set.of("potion", "splash_potion", "lingering_potion", "tipped_arrow", "brewing_stand", "glass_bottle", "ominous_bottle",
            "dragon_breath", "blaze_powder", "nether_wart", "fermented_spider_eye", "ghast_tear", "glistering_melon_slice", "magma_cream", "rabbit_foot", "phantom_membrane",
            "cauldron", "experience_bottle");
    private static final Set<String> TOOLS = Set.of("bow", "crossbow", "trident", "shield", "fishing_rod", "flint_and_steel", "shears", "brush", "spyglass", "compass",
            "recovery_compass", "clock", "lead", "name_tag", "saddle", "carrot_on_a_stick", "warped_fungus_on_a_stick", "mace", "fire_charge", "wind_charge", "goat_horn");
    private static final Set<String> REDSTONE = Set.of("redstone", "repeater", "comparator", "piston", "sticky_piston", "observer", "hopper", "dropper", "dispenser",
            "lever", "tripwire_hook", "target", "daylight_detector", "tnt", "note_block", "sculk_sensor", "calibrated_sculk_sensor", "lightning_rod", "redstone_lamp",
            "redstone_torch", "redstone_block", "slime_block", "honey_block", "crafter", "bell", "jukebox", "tnt_minecart", "hopper_minecart", "copper_bulb");

    private ItemCatalog() {
    }

    /** One item of the registry: id, the game's own English name, the real maximum stack size and what the category needs. */
    public record ItemInfo(String id, String name, int maxStack, boolean block, boolean edible, int durability) {
        public ItemInfo {
            id = id == null ? "" : id;
            name = name == null || name.isBlank() ? PlayerEditRules.prettyName(id) : name;
            maxStack = Math.max(1, Math.min(PlayerEditRules.MAX_STACK_LIMIT, maxStack));
        }

        public String category() {
            return categoryOf(this);
        }
    }

    /** One enchantment: id, the game's own English name, the normal maximum level. */
    public record EnchantInfo(String id, String name, int maxLevel) {
        public EnchantInfo {
            id = id == null ? "" : id;
            name = name == null || name.isBlank() ? PlayerEditRules.prettyName(id) : name;
            maxLevel = Math.max(1, maxLevel);
        }
    }

    /** One page of search results; {@code total} counts all matches. */
    public record Page(List<ItemInfo> items, int total) {
    }

    /** The category of an item (one of {@link #CATEGORIES} except {@code all}). */
    public static String categoryOf(ItemInfo item) {
        String path = path(item.id());
        if (OPERATOR.contains(path) || path.startsWith("infested_")) {
            return "operator";
        }
        if (path.endsWith("_spawn_egg")) {
            return "eggs";
        }
        if (path.endsWith("_helmet") || path.endsWith("_chestplate") || path.endsWith("_leggings") || path.endsWith("_boots") || path.endsWith("_armor")
                || path.equals("elytra")) {
            return "armor";
        }
        if (BREWING.contains(path)) {
            return "brewing";
        }
        if (item.edible()) {
            return "food";
        }
        if (REDSTONE.contains(path) || path.endsWith("_button") || path.endsWith("_pressure_plate") || path.endsWith("rail")) {
            return "redstone";
        }
        if (TOOLS.contains(path) || path.endsWith("_sword") || path.endsWith("_pickaxe") || path.endsWith("_axe") || path.endsWith("_shovel") || path.endsWith("_hoe")
                || path.endsWith("_spear") || path.endsWith("_bucket") || (item.durability() > 0 && !item.block())) {
            return "tools";
        }
        if (item.block()) {
            return "blocks";
        }
        for (String part : List.of("ingot", "nugget", "shard", "dust", "scrap", "string", "feather", "leather", "bone", "slime_ball", "clay_ball", "brick", "flint",
                "stick", "paper", "gem", "diamond", "emerald", "coal", "charcoal", "quartz", "lapis", "amethyst", "copper", "pearl", "eye_of", "blaze_rod", "star", "dye")) {
            if (path.contains(part)) {
                return "materials";
            }
        }
        return "misc";
    }

    private static String path(String id) {
        int colon = id.indexOf(':');
        return colon >= 0 ? id.substring(colon + 1) : id;
    }

    /**
     * Searches {@code all}: {@code query} (empty for none) is split into words, every word must appear in the name or id; names
     * that start with the query rank first, then names with a word that starts with it, then the rest. {@code category} is one
     * of {@link #CATEGORIES} ({@code all} or empty for any). Without a query the popular items come first, then A-Z.
     */
    public static Page search(List<ItemInfo> all, String query, String category, int offset, int limit) {
        String q = normalize(query);
        String cat = category == null ? "" : category.trim().toLowerCase(Locale.ROOT);
        boolean anyCat = cat.isEmpty() || cat.equals("all");
        List<String> words = q.isEmpty() ? List.of() : List.of(q.split(" "));
        List<Scored> hits = new ArrayList<>();
        for (ItemInfo item : all) {
            if (!anyCat && !categoryOf(item).equals(cat)) {
                continue;
            }
            int score = words.isEmpty() ? popularRank(item) : score(item, q, words);
            if (score >= 0) {
                hits.add(new Scored(item, score));
            }
        }
        hits.sort(Comparator.<Scored>comparingInt(s -> s.score).thenComparingInt(s -> s.item.name().length()).thenComparing(s -> s.item.name()));
        int from = Math.max(0, Math.min(offset, hits.size()));
        int to = Math.min(hits.size(), from + Math.max(1, Math.min(MAX_PAGE, limit)));
        List<ItemInfo> page = new ArrayList<>();
        for (int i = from; i < to; i++) {
            page.add(hits.get(i).item);
        }
        return new Page(page, hits.size());
    }

    /** The items with these ids in the given order; unknown ids are left out. */
    public static List<ItemInfo> lookup(List<ItemInfo> all, List<String> ids) {
        Map<String, ItemInfo> byId = new HashMap<>();
        for (ItemInfo i : all) {
            byId.put(i.id(), i);
        }
        List<ItemInfo> out = new ArrayList<>();
        for (String id : ids) {
            String key = id.contains(":") ? id : "minecraft:" + id;
            ItemInfo i = byId.get(key);
            if (i != null) {
                out.add(i);
            }
        }
        return out;
    }

    private record Scored(ItemInfo item, int score) {
    }

    private static int popularRank(ItemInfo item) {
        int i = POPULAR.indexOf(path(item.id()));
        return i >= 0 ? i : 1000;
    }

    private static int score(ItemInfo item, String q, List<String> words) {
        String name = normalize(item.name());
        String id = normalize(path(item.id()).replace('_', ' '));
        if (name.equals(q) || id.equals(q)) {
            return 0;
        }
        if (name.startsWith(q)) {
            return 1;
        }
        boolean allInName = true;
        boolean allInId = true;
        boolean prefixWords = true;
        for (String w : words) {
            if (!name.contains(w)) {
                allInName = false;
            }
            if (!id.contains(w)) {
                allInId = false;
            }
            if (!(name.startsWith(w) || name.contains(" " + w))) {
                prefixWords = false;
            }
        }
        if (allInName && prefixWords) {
            return 2;
        }
        if (allInName) {
            return 3;
        }
        if (allInId) {
            return 4;
        }
        return -1;
    }

    /** Lower case, letters and digits only, single spaces; the query limit applies. */
    static String normalize(String text) {
        if (text == null) {
            return "";
        }
        String t = text.length() > MAX_QUERY ? text.substring(0, MAX_QUERY) : text;
        StringBuilder b = new StringBuilder();
        boolean space = true;
        for (int i = 0; i < t.length(); i++) {
            char c = Character.toLowerCase(t.charAt(i));
            if (Character.isLetterOrDigit(c)) {
                b.append(c);
                space = false;
            } else if (!space) {
                b.append(' ');
                space = true;
            }
        }
        return b.toString().trim();
    }
}
