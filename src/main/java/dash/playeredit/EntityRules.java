package dash.playeredit;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * The platform-free rules of the entity page, shared by the panel and the tests: how an entity type is classified, how the
 * list is filtered, sorted and paged, how the summary tiles are aggregated from one scan and which ids a bulk removal accepts. The platforms only read the game (see {@link PlayerEditPlatform#entities}); everything
 * that decides what is shown or removed lives here, so the limits are the same on Paper, Forge and Fabric.
 */
public final class EntityRules {
    /** The classes the page groups entities in, in display order. "player" is never removable. */
    public static final List<String> CATEGORIES = List.of("hostile", "passive", "water", "villager", "item", "xp", "projectile", "vehicle", "decoration", "other", "player");
    private static final Set<String> VILLAGERS = Set.of("villager", "wandering_trader", "iron_golem", "snow_golem", "copper_golem");
    private static final Set<String> WATER = Set.of("squid", "glow_squid", "dolphin", "cod", "salmon", "tropical_fish", "pufferfish", "turtle", "axolotl", "tadpole", "nautilus");
    private static final Set<String> DECORATION = Set.of("armor_stand", "item_frame", "glow_item_frame", "painting", "leash_knot", "text_display", "block_display",
            "item_display", "interaction", "marker", "mannequin", "end_crystal", "cushion");
    /** Entity ids one "remove the selection" accepts (the page offers at most this many). */
    public static final int MAX_BULK = 200;
    /** Types one summary lists (a modded server can have hundreds; the long tail is cut). */
    public static final int SUMMARY_TYPES = 250;
    public static final int MAX_TEXT = 64;
    public static final int DEFAULT_PAGE_SIZE = 25;
    public static final int MAX_PAGE_SIZE = 100;
    private static final int MAX_PLAYERS = 100;

    private EntityRules() {
    }

    // ------------------------------------------------------------------ classification

    /** A valid category id; unknown or blank values become "player" for players and "other" for everything else. */
    public static String category(String raw, boolean player) {
        if (player) {
            return "player";
        }
        String c = raw == null ? "" : raw.trim().toLowerCase(Locale.ROOT);
        return CATEGORIES.contains(c) && !c.equals("player") ? c : "other";
    }

    /**
     * Classifies a type from what the game says about it: players first, then item stacks, projectiles, mobs (hostile when
     * the game's spawn category is "monster", otherwise passive), vehicles, and everything else ("other": armor stands,
     * experience orbs, falling blocks, paintings ...).
     */
    public static String classify(boolean player, boolean item, boolean projectile, boolean mob, boolean hostile, boolean vehicle) {
        if (player) {
            return "player";
        }
        if (item) {
            return "item";
        }
        if (projectile) {
            return "projectile";
        }
        if (mob) {
            return hostile ? "hostile" : "passive";
        }
        return vehicle ? "vehicle" : "other";
    }

    /**
     * Splits the game's coarse classes where the page needs it finer: villagers and golems, water animals, experience orbs and
     * decoration get their own category. Only vanilla ids are listed; a modded type keeps the class the game gives it.
     */
    public static String refine(String type, String category) {
        if (type == null || !type.startsWith("minecraft:")) {
            return category;
        }
        String id = type.substring("minecraft:".length());
        if (category.equals("passive")) {
            return VILLAGERS.contains(id) ? "villager" : WATER.contains(id) ? "water" : category;
        }
        if (category.equals("other")) {
            return id.equals("experience_orb") ? "xp" : DECORATION.contains(id) ? "decoration" : VILLAGERS.contains(id) ? "villager" : category;
        }
        return category;
    }

    // ------------------------------------------------------------------ filter, sort, page

    /** What the list shows: filters, sort and page. {@code text} searches the custom name, the display name and the id. */
    public record Filter(String world, String type, String text, Set<String> categories, String sort, boolean desc, int page, int size) {
        public Filter {
            categories = categories == null ? Set.of() : Set.copyOf(categories);
        }
    }

    /** Builds a filter from request values; invalid values fall back to the defaults (no filter, sort by type, page 1). */
    public static Filter filter(String world, String type, String text, String categories, String sort, String dir, String page, String size) {
        String w = world == null ? "" : world.trim();
        if (!w.isEmpty() && !PlayerEditRules.validWorld(w)) {
            w = "";
        }
        String t = PlayerEditRules.typeFilter(type);
        if (t == null) {
            t = "";
        }
        String q = PlayerEditRules.plain(text, MAX_TEXT);
        String s = sort == null ? "type" : sort.trim().toLowerCase(Locale.ROOT);
        if (!PlayerEditRules.SORTS.contains(s)) {
            s = "type";
        }
        Integer p = PlayerEditRules.intIn(page, 1, 100_000);
        Integer z = PlayerEditRules.intIn(size, 1, MAX_PAGE_SIZE);
        return new Filter(w, t, q, categorySet(categories), s, "desc".equalsIgnoreCase(dir), p == null ? 1 : p, z == null ? DEFAULT_PAGE_SIZE : z);
    }

    /** The categories named in a comma separated list, in display order; unknown names are dropped. */
    public static Set<String> categorySet(String raw) {
        Set<String> named = new LinkedHashSet<>();
        if (raw != null) {
            for (String part : raw.split(",")) {
                named.add(part.trim().toLowerCase(Locale.ROOT));
            }
        }
        Set<String> out = new LinkedHashSet<>();
        for (String c : CATEGORIES) {
            if (named.contains(c)) {
                out.add(c);
            }
        }
        return out;
    }

    public static boolean matches(PlayerEditPlatform.EntityView e, Filter f) {
        if (!f.world().isEmpty() && !f.world().equals(e.world())) {
            return false;
        }
        if (!PlayerEditRules.typeMatches(e.type(), f.type())) {
            return false;
        }
        if (!f.categories().isEmpty() && !f.categories().contains(e.category())) {
            return false;
        }
        if (!f.text().isEmpty()) {
            String needle = f.text().toLowerCase(Locale.ROOT);
            return e.name().toLowerCase(Locale.ROOT).contains(needle) || e.label().toLowerCase(Locale.ROOT).contains(needle)
                    || e.type().toLowerCase(Locale.ROOT).contains(needle) || e.detail().toLowerCase(Locale.ROOT).contains(needle);
        }
        return true;
    }

    /** One page of the filtered and sorted list; {@code removable} counts the matches that are not players. */
    public record Page(List<PlayerEditPlatform.EntityView> items, int total, int page, int pages, int removable) {
    }

    /** The entities of {@code all} that pass the filter, in the filter's order. */
    public static List<PlayerEditPlatform.EntityView> filtered(List<PlayerEditPlatform.EntityView> all, Filter f) {
        List<PlayerEditPlatform.EntityView> list = new ArrayList<>();
        for (PlayerEditPlatform.EntityView e : all) {
            if (matches(e, f)) {
                list.add(e);
            }
        }
        Comparator<PlayerEditPlatform.EntityView> order = switch (f.sort()) {
            case "name" -> Comparator.comparing((PlayerEditPlatform.EntityView e) -> e.name().isEmpty() ? "\uffff" : e.name().toLowerCase(Locale.ROOT));
            case "world" -> Comparator.comparing(PlayerEditPlatform.EntityView::world);
            case "age" -> Comparator.comparingLong(PlayerEditPlatform.EntityView::ageTicks);
            case "health" -> Comparator.comparingDouble((PlayerEditPlatform.EntityView e) -> Double.isNaN(e.health()) ? -1 : e.health());
            case "chunk" -> Comparator.comparing(PlayerEditPlatform.EntityView::world).thenComparingInt(PlayerEditPlatform.EntityView::chunkX)
                    .thenComparingInt(PlayerEditPlatform.EntityView::chunkZ);
            default -> Comparator.comparing((PlayerEditPlatform.EntityView e) -> e.label().toLowerCase(Locale.ROOT)).thenComparing(PlayerEditPlatform.EntityView::type);
        };
        order = order.thenComparing(PlayerEditPlatform.EntityView::id);
        list.sort(f.desc() ? order.reversed() : order);
        return list;
    }

    public static Page page(List<PlayerEditPlatform.EntityView> all, Filter f) {
        List<PlayerEditPlatform.EntityView> list = filtered(all, f);
        int total = list.size();
        int removable = 0;
        for (PlayerEditPlatform.EntityView e : list) {
            if (!e.player()) {
                removable++;
            }
        }
        int pages = Math.max(1, (total + f.size() - 1) / f.size());
        int page = Math.min(f.page(), pages);
        int from = (page - 1) * f.size();
        int to = Math.min(total, from + f.size());
        return new Page(List.copyOf(list.subList(from, to)), total, page, pages, removable);
    }

    /** The ids of the removable entities (no players) the filter matches, in the filter's order, at most {@code max}. */
    public static List<String> removableIds(List<PlayerEditPlatform.EntityView> all, Filter f, int max) {
        List<String> ids = new ArrayList<>();
        for (PlayerEditPlatform.EntityView e : removableViews(all, f, max)) {
            ids.add(e.id());
        }
        return ids;
    }

    /** The removable entities (no players) the filter matches, in the filter's order, at most {@code max}. */
    public static List<PlayerEditPlatform.EntityView> removableViews(List<PlayerEditPlatform.EntityView> all, Filter f, int max) {
        List<PlayerEditPlatform.EntityView> out = new ArrayList<>();
        for (PlayerEditPlatform.EntityView e : filtered(all, f)) {
            if (out.size() >= max) {
                break;
            }
            if (!e.player()) {
                out.add(e);
            }
        }
        return out;
    }

    // ------------------------------------------------------------------ summary

    /** One entity type of the summary: how many of it are loaded. */
    public record TypeStat(String type, String label, String category, boolean egg, int count) {
    }

    public record WorldStat(String name, int count) {
    }

    /** Where an online player stands (the cleanup tool centres on it). */
    public record PlayerPos(String name, String world, double x, double y, double z) {
    }

    /**
     * What the summary tiles show. {@code total} counts the scanned entities of the chosen world (all worlds when none is
     * chosen), {@code seen} what the server reported loaded in the scanned worlds, {@code truncated} that the scan stopped at
     * its cap; {@code worlds} always counts every world, so the chips stay stable while one world is chosen.
     */
    public record Summary(int total, int seen, boolean truncated, Map<String, Integer> categories, List<TypeStat> types,
            int typeCount, List<WorldStat> worlds, List<PlayerPos> players) {
    }

    /** Aggregates one scan: per category, per type (most common first) and per world; {@code world} empty = all worlds. */
    public static Summary summarize(PlayerEditPlatform.EntityScan scan, String world) {
        String only = world == null ? "" : world;
        Map<String, Integer> categories = new LinkedHashMap<>();
        for (String c : CATEGORIES) {
            categories.put(c, 0);
        }
        Map<String, int[]> perWorld = new LinkedHashMap<>();
        for (String w : scan.worlds()) {
            perWorld.put(w, new int[1]);
        }
        Map<String, TypeStat> types = new LinkedHashMap<>();
        Map<String, int[]> typeCounts = new LinkedHashMap<>();
        List<PlayerPos> players = new ArrayList<>();
        int total = 0;
        for (PlayerEditPlatform.EntityView e : scan.entities()) {
            perWorld.computeIfAbsent(e.world(), k -> new int[1])[0]++;
            if (!only.isEmpty() && !only.equals(e.world())) {
                continue;
            }
            total++;
            categories.merge(e.category(), 1, Integer::sum);
            typeCounts.computeIfAbsent(e.type(), k -> new int[1])[0]++;
            types.putIfAbsent(e.type(), new TypeStat(e.type(), e.label(), e.category(), e.egg(), 0));
            if (e.player() && players.size() < MAX_PLAYERS) {
                players.add(new PlayerPos(e.name(), e.world(), e.x(), e.y(), e.z()));
            }
        }
        List<TypeStat> stats = new ArrayList<>();
        for (Map.Entry<String, TypeStat> t : types.entrySet()) {
            TypeStat s = t.getValue();
            stats.add(new TypeStat(s.type(), s.label(), s.category(), s.egg(), typeCounts.get(t.getKey())[0]));
        }
        stats.sort(Comparator.comparingInt(TypeStat::count).reversed().thenComparing(TypeStat::label).thenComparing(TypeStat::type));
        int typeCount = stats.size();
        if (stats.size() > SUMMARY_TYPES) {
            stats = new ArrayList<>(stats.subList(0, SUMMARY_TYPES));
        }
        List<WorldStat> worlds = new ArrayList<>();
        for (Map.Entry<String, int[]> w : perWorld.entrySet()) {
            worlds.add(new WorldStat(w.getKey(), w.getValue()[0]));
        }
        return new Summary(total, scan.seen(), scan.truncated(), categories, List.copyOf(stats), typeCount, worlds, players);
    }

    // ------------------------------------------------------------------ bulk removal

    /**
     * The entity ids in a list separated by commas, spaces or line breaks: valid UUIDs in lower case without duplicates, or
     * null when there are none, a value is not a UUID, or there are more than {@link #MAX_BULK}.
     */
    public static List<String> ids(String raw) {
        if (raw == null || raw.isBlank() || raw.length() > MAX_BULK * 40) {
            return null;
        }
        Set<String> out = new LinkedHashSet<>();
        for (String part : raw.trim().split("[,;\\s]+")) {
            if (part.isEmpty()) {
                continue;
            }
            String id = PlayerEditRules.entityId(part);
            if (id == null) {
                return null;
            }
            out.add(id);
            if (out.size() > MAX_BULK) {
                return null;
            }
        }
        return out.isEmpty() ? null : List.copyOf(out);
    }

    /** Whether a removal of {@code count} entities in one go is inside the cap. */
    public static boolean bulkAllowed(int count) {
        return count >= 1 && count <= MAX_BULK;
    }
}
