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
 * What "remove many entities" selects: a world, optionally a circle in it, categories and/or exact types (none of both means
 * everything), and the protections that are switched on. Players are never selected, whatever the values say.
 *
 * <p>Platform free: the platforms only walk the loaded entities and hand every {@link PlayerEditPlatform.EntityView} to
 * {@link Counter#accept}; the same rule is asked once more for each entity right before it is removed.
 */
public record EntitySelection(String world, boolean area, double x, double z, double radius, Set<String> categories, Set<String> types, Set<String> protect) {
    /** The protection switches in display order. All of them are on until somebody turns one off. */
    public static final List<String> PROTECTIONS = List.of("named", "tamed", "leashed", "ridden", "persistent", "traders", "armor_stands",
            "item_frames", "paintings", "displays", "passengers", "bosses");
    /** Largest radius around a point; "the whole world" has no radius. */
    public static final int MAX_RADIUS = 1_000;
    /** Exact types one selection may name. */
    public static final int MAX_TYPES = 60;
    /** Entities one run removes at most; a larger selection is cut and says so. */
    public static final int MAX_REMOVE = 50_000;
    /** Positions the preview hands to the map. */
    private static final int BREAKDOWN_TYPES = 40;

    private static final Set<String> BOSSES = Set.of("minecraft:ender_dragon", "minecraft:wither", "minecraft:warden", "minecraft:elder_guardian");
    private static final Set<String> STANDS = Set.of("minecraft:armor_stand", "minecraft:mannequin", "minecraft:cushion");
    private static final Set<String> FRAMES = Set.of("minecraft:item_frame", "minecraft:glow_item_frame");
    private static final Set<String> DISPLAYS = Set.of("minecraft:text_display", "minecraft:block_display", "minecraft:item_display", "minecraft:interaction",
            "minecraft:marker", "minecraft:end_crystal");

    public EntitySelection {
        categories = categories == null ? Set.of() : Set.copyOf(categories);
        types = types == null ? Set.of() : Set.copyOf(types);
        protect = protect == null ? Set.copyOf(PROTECTIONS) : Set.copyOf(protect);
    }

    /** A selection read from request values, or the reason why it is refused. */
    public record Parsed(EntitySelection selection, String problem) {
    }

    /**
     * Reads a selection. {@code scope} is "world" or "area"; {@code categories}, {@code types} and {@code unprotect} are comma
     * separated. The switches are sent as the ones turned OFF, so a missing or unknown value always leaves a protection on.
     */
    public static Parsed parse(String world, String scope, String x, String z, String radius, String everything, String categories, String types, String unprotect) {
        String w = world == null ? "" : world.trim();
        if (!PlayerEditRules.validWorld(w)) {
            return new Parsed(null, "Choose a world.");
        }
        boolean area = !"world".equals(scope);
        double cx = 0;
        double cz = 0;
        double r = 0;
        if (area) {
            Double px = PlayerEditRules.decimal(x);
            Double pz = PlayerEditRules.decimal(z);
            Double pr = PlayerEditRules.decimal(radius);
            if (px == null || pz == null || Math.abs(px) > 30_000_000 || Math.abs(pz) > 30_000_000) {
                return new Parsed(null, "The centre must be two numbers inside the world.");
            }
            if (pr == null || pr < 1 || pr > MAX_RADIUS) {
                return new Parsed(null, "The radius must be between 1 and " + MAX_RADIUS + " blocks.");
            }
            cx = px;
            cz = pz;
            r = pr;
        }
        Set<String> cats = new LinkedHashSet<>(EntityRules.categorySet(categories));
        cats.remove("player");
        Set<String> exact = new LinkedHashSet<>();
        for (String part : split(types)) {
            String t = PlayerEditRules.typeFilter(part);
            if (t == null || !t.contains(":")) {
                return new Parsed(null, "Choose exact entity types (for example minecraft:zombie).");
            }
            if (t.equals("minecraft:player")) {
                return new Parsed(null, "Players cannot be removed.");
            }
            exact.add(t);
        }
        if (exact.size() > MAX_TYPES) {
            return new Parsed(null, "Choose at most " + MAX_TYPES + " types.");
        }
        boolean all = "1".equals(everything);
        if (!all && cats.isEmpty() && exact.isEmpty()) {
            return new Parsed(null, "Choose what to remove.");
        }
        if (all) {
            cats.clear();
            exact.clear();
        }
        Set<String> protect = new LinkedHashSet<>(PROTECTIONS);
        split(unprotect).forEach(protect::remove);
        return new Parsed(new EntitySelection(w, area, cx, cz, r, cats, exact, protect), null);
    }

    private static List<String> split(String raw) {
        List<String> out = new ArrayList<>();
        if (raw != null) {
            for (String part : raw.split(",")) {
                if (!part.isBlank()) {
                    out.add(part.trim().toLowerCase(Locale.ROOT));
                }
            }
        }
        return out;
    }

    /** Whether the entity is inside the chosen place and kind, before any protection is looked at. Never a player. */
    public boolean covers(PlayerEditPlatform.EntityView e) {
        if (e.player() || e.type().equals("minecraft:player") || !world.equals(e.world())) {
            return false;
        }
        if (area && !PlayerEditRules.inRadius(e.x(), e.z(), x, z, radius)) {
            return false;
        }
        return (categories.isEmpty() && types.isEmpty()) || types.contains(e.type()) || categories.contains(e.category());
    }

    /** The protection that keeps this entity, or null when nothing does. */
    public String protection(PlayerEditPlatform.EntityView e) {
        return protection(e, protect);
    }

    public static String protection(PlayerEditPlatform.EntityView e, Set<String> on) {
        EntityTraits t = e.traits();
        if (t.has(EntityTraits.PLAYER_ABOARD)) {
            // taking the seat away from under a player is never part of a cleanup
            return "passengers";
        }
        for (String p : PROTECTIONS) {
            if (on.contains(p) && applies(p, e, t)) {
                return p;
            }
        }
        return null;
    }

    private static boolean applies(String protection, PlayerEditPlatform.EntityView e, EntityTraits t) {
        return switch (protection) {
            case "named" -> !e.name().isEmpty() || t.has(EntityTraits.NAMED);
            case "tamed" -> t.has(EntityTraits.TAMED);
            case "leashed" -> t.has(EntityTraits.LEASHED) || e.type().equals("minecraft:leash_knot");
            case "ridden" -> t.has(EntityTraits.RIDDEN) && !e.category().equals("vehicle");
            case "persistent" -> t.has(EntityTraits.PERSISTENT) || t.has(EntityTraits.PLACED);
            case "traders" -> t.has(EntityTraits.TRADES);
            case "armor_stands" -> STANDS.contains(e.type());
            case "item_frames" -> FRAMES.contains(e.type());
            case "paintings" -> e.type().equals("minecraft:painting");
            case "displays" -> DISPLAYS.contains(e.type());
            case "passengers" -> t.has(EntityTraits.RIDDEN) && e.category().equals("vehicle");
            case "bosses" -> BOSSES.contains(e.type());
            default -> false;
        };
    }

    /** Whether this entity would go. */
    public boolean removes(PlayerEditPlatform.EntityView e) {
        return covers(e) && protection(e) == null;
    }

    /** Short text for the audit log: where, what, and which protections were off. */
    public String describe() {
        StringBuilder b = new StringBuilder("world=").append(world);
        if (area) {
            b.append(" x=").append(PlayerEditRules.trim(x)).append(" z=").append(PlayerEditRules.trim(z)).append(" radius=").append(PlayerEditRules.trim(radius));
        } else {
            b.append(" scope=whole-world");
        }
        List<String> what = new ArrayList<>(categories);
        what.addAll(types);
        what.sort(Comparator.naturalOrder());
        b.append(" what=").append(what.isEmpty() ? "everything" : String.join("+", what));
        List<String> off = new ArrayList<>(PROTECTIONS);
        off.removeAll(protect);
        return b.append(" unprotected=").append(off.isEmpty() ? "none" : String.join("+", off)).toString();
    }

    /** Counts a selection while the platform walks the world, and keeps the ids for the run. */
    public static final class Counter {
        private final EntitySelection selection;
        private final int cap;
        private final List<String> ids = new ArrayList<>();
        private final Map<String, Integer> categories = new LinkedHashMap<>();
        private final Map<String, int[]> types = new LinkedHashMap<>();
        private final Map<String, String[]> typeInfo = new LinkedHashMap<>();
        private final Map<String, Integer> kept = new LinkedHashMap<>();
        private int matching;

        public Counter(EntitySelection selection) {
            this(selection, MAX_REMOVE);
        }

        public Counter(EntitySelection selection, int cap) {
            this.selection = selection;
            this.cap = cap;
        }

        public void accept(PlayerEditPlatform.EntityView e) {
            if (!selection.covers(e)) {
                return;
            }
            String p = selection.protection(e);
            if (p != null) {
                kept.merge(p, 1, Integer::sum);
                return;
            }
            matching++;
            if (ids.size() >= cap) {
                return;
            }
            ids.add(e.id());
            categories.merge(e.category(), 1, Integer::sum);
            types.computeIfAbsent(e.type(), k -> new int[1])[0]++;
            typeInfo.putIfAbsent(e.type(), new String[] {e.label(), e.category()});
        }

        /** The ids that go, at most the cap. */
        public List<String> ids() {
            return ids;
        }

        /** Everything that matches, also beyond the cap. */
        public int matching() {
            return matching;
        }

        public boolean capped() {
            return matching > ids.size();
        }

        /** What goes per category, in display order. */
        public Map<String, Integer> categories() {
            Map<String, Integer> out = new LinkedHashMap<>();
            for (String c : EntityRules.CATEGORIES) {
                if (categories.containsKey(c)) {
                    out.put(c, categories.get(c));
                }
            }
            return out;
        }

        /** What stays because of a protection, in the order of the switches. */
        public Map<String, Integer> kept() {
            Map<String, Integer> out = new LinkedHashMap<>();
            for (String p : PROTECTIONS) {
                if (kept.containsKey(p)) {
                    out.put(p, kept.get(p));
                }
            }
            return out;
        }

        /** What goes per type, most common first. */
        public List<EntityRules.TypeStat> types() {
            List<EntityRules.TypeStat> out = new ArrayList<>();
            types.forEach((t, n) -> out.add(new EntityRules.TypeStat(t, typeInfo.get(t)[0], typeInfo.get(t)[1], false, n[0])));
            out.sort(Comparator.comparingInt(EntityRules.TypeStat::count).reversed().thenComparing(EntityRules.TypeStat::type));
            return out.size() > BREAKDOWN_TYPES ? List.copyOf(out.subList(0, BREAKDOWN_TYPES)) : out;
        }
    }
}
