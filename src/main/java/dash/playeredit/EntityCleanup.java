package dash.playeredit;

import java.util.ArrayList;
import java.util.Collection;
import java.util.IdentityHashMap;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Finds what is worth cleaning up. The loaded entities are grouped into crowds (many of one kind in little space), every
 * crowd is scored, and only clear cases become a suggestion with a place, a reason, an estimated load and a sensible rest that
 * stays. What somebody cares about never gets into a suggestion: named, tamed, leashed, ridden and persistent entities,
 * villagers, golems, bosses, decoration, carts on rails, containers on wheels, and items with their own data.
 *
 * <p>Two cases look like rubbish but are not and are left alone on purpose: the pile a dead player leaves behind (many different
 * things, several of them valuable), and boats or carts that stand next to a build.
 *
 * <p>Pure logic without game classes; the tests feed it the scenes that were measured on a real server.
 */
public final class EntityCleanup {
    /** Suggestions one analysis returns at most. */
    public static final int MAX_SUGGESTIONS = 12;
    /** Entities one suggestion can remove. */
    public static final int MAX_KEEP = 200;
    public static final int MAX_AGE_MINUTES = 60;
    /** Positions one suggestion hands to the map. */
    public static final int POINTS = 240;

    /** Player builds are recognised by what stands around: decoration, villagers and named entities within this distance. */
    private static final double BUILD_DISTANCE = 12;
    /** Different valuable things in one pile that make it a death drop. */
    private static final int DEATH_VALUABLES = 3;
    private static final int DEATH_MAX = 120;
    /** A dead player drops everything in the same tick and never more than the slots of the inventory. */
    private static final int DROP_STACKS = 45;
    private static final int DROP_TICKS = 2;
    private static final double DROP_GAP = 6;
    /** Distance to the last place of death of a player. */
    private static final double DROP_DISTANCE = 12;
    /** Things of one age that are too many to be looked at one by one: an explosion or a command, not a player. */
    private static final int DROP_LOOK = 600;

    /**
     * One kind of crowd. {@code cell} is the edge of the search grid in blocks, {@code dense} how many must share a cell for it
     * to count as crowded, {@code min} the size a crowd needs; {@code cost} the estimated microseconds one entity takes per tick
     * and {@code push} what every close neighbour adds (mobs push each other).
     */
    enum Kind {
        ITEMS("items", 8, 5, 40, 0, 60, 3, 0),
        XP("xp", 8, 6, 40, 0, 30, 4, 0),
        PROJECTILES("projectiles", 8, 5, 30, 0, 30, 1.5, 0),
        MONSTERS("monsters", 6, 6, 24, 8, 0, 40, .5),
        ANIMALS("animals", 8, 5, 30, 10, 0, 28, .5),
        WATER("water", 8, 10, 40, 10, 0, 22, .4),
        VEHICLES("vehicles", 16, 3, 6, 0, 300, 8, .5),
        FALLING("falling", 8, 8, 40, 0, 10, 12, 0);

        final String id;
        final int cell;
        final int dense;
        final int min;
        final int keep;
        final int ageSeconds;
        final double cost;
        final double push;

        Kind(String id, int cell, int dense, int min, int keep, int ageSeconds, double cost, double push) {
            this.id = id;
            this.cell = cell;
            this.dense = dense;
            this.min = min;
            this.keep = keep;
            this.ageSeconds = ageSeconds;
            this.cost = cost;
            this.push = push;
        }
    }

    /** Items worth keeping even without data of their own. */
    private static final Set<String> VALUABLE = Set.of("diamond", "diamond_block", "emerald", "emerald_block", "netherite_ingot", "netherite_scrap", "netherite_block", "ancient_debris",
            "totem_of_undying", "nether_star", "beacon", "elytra", "trident", "mace", "heavy_core", "dragon_egg", "dragon_head", "enchanted_golden_apple", "golden_apple", "enchanted_book",
            "conduit", "heart_of_the_sea", "echo_shard", "saddle", "name_tag", "spawner", "trial_key", "ominous_trial_key", "end_crystal", "experience_bottle", "shulker_shell");

    private static final Set<String> LEFTOVER_PROJECTILES = Set.of("minecraft:arrow", "minecraft:spectral_arrow");
    private static final Set<String> FALLING = Set.of("minecraft:falling_block", "minecraft:tnt");

    private EntityCleanup() {
    }

    /**
     * One suggestion. {@code count} is the size of the crowd, {@code members} everything of it that may go; how many really go
     * depends on {@link #pick}. {@code score} runs from 50 (worth a look) to 100 (obvious); {@code loadMs} is the estimated time
     * per tick the default removal saves.
     */
    public record Suggestion(String id, String kind, String world, double x, double y, double z, double radius, String type, String label, String category, int count,
            int keep, int ageMinutes, int remove, int score, double loadMs, int perBlock, boolean mixed, boolean playerNear, List<PlayerEditPlatform.EntityView> members) {
        public Suggestion {
            members = List.copyOf(members);
        }
    }

    /** A crowd that was looked at and left alone, with the reason ("death_drop", "build"). */
    public record LeftAlone(String reason, String kind, String world, double x, double y, double z, int count) {
    }

    /** {@code kept} counts the entities no suggestion will ever touch, by reason. */
    public record Report(List<Suggestion> suggestions, List<LeftAlone> leftAlone, Map<String, Integer> kept, int looked) {
    }

    // ------------------------------------------------------------------ analysis

    public static Report analyse(Collection<PlayerEditPlatform.EntityView> all) {
        return analyse(all, List.of());
    }

    /** {@code deaths}: where players died last, see {@link PlayerEditPlatform#deathSpots()}. */
    public static Report analyse(Collection<PlayerEditPlatform.EntityView> all, List<PlayerEditPlatform.DeathSpot> deaths) {
        List<LeftAlone> alone = new ArrayList<>();
        Set<PlayerEditPlatform.EntityView> dropped = deathDrops(all, deaths == null ? List.of() : deaths, alone);
        Map<String, Integer> kept = new LinkedHashMap<>();
        Map<String, List<PlayerEditPlatform.EntityView>> groups = new LinkedHashMap<>();
        List<PlayerEditPlatform.EntityView> evidence = new ArrayList<>();
        List<PlayerEditPlatform.EntityView> valuables = new ArrayList<>();
        List<PlayerEditPlatform.EntityView> players = new ArrayList<>();
        int looked = 0;
        for (PlayerEditPlatform.EntityView e : all) {
            if (e.player()) {
                players.add(e);
                continue;
            }
            looked++;
            if (dropped.contains(e)) {
                continue;
            }
            String why = untouchable(e);
            if (why != null) {
                kept.merge(why, 1, Integer::sum);
                if (why.equals("valuable")) {
                    valuables.add(e);
                } else if (!why.equals("persistent") && !why.equals("rails")) {
                    evidence.add(e);
                }
                continue;
            }
            Kind k = kind(e);
            if (k != null) {
                // animals and vehicles are judged per type; monsters, items and the rest of a pile belong together
                String sub = k == Kind.ANIMALS || k == Kind.WATER ? e.type() : k == Kind.VEHICLES ? (e.type().contains("minecart") ? "minecart" : "boat") : "";
                groups.computeIfAbsent(e.world() + "|" + k.name() + "|" + sub, x -> new ArrayList<>()).add(e);
            }
        }
        List<Suggestion> found = new ArrayList<>();
        for (Map.Entry<String, List<PlayerEditPlatform.EntityView>> g : groups.entrySet()) {
            Kind k = Kind.valueOf(g.getKey().split("\\|")[1]);
            List<PlayerEditPlatform.EntityView> candidates = g.getValue();
            if (k != Kind.ITEMS) {
                // a boat somebody just stepped out of is not abandoned; arrows and orbs only live for a minute or five, so
                // "older than a few minutes" would never match them: here seconds count
                candidates = candidates.stream().filter(e -> e.ageTicks() >= k.ageSeconds * 20L).toList();
            }
            if (candidates.size() < k.min) {
                continue;
            }
            for (List<PlayerEditPlatform.EntityView> crowd : crowds(candidates, k)) {
                judge(crowd, k, evidence, valuables, players, found, alone);
            }
        }
        // what costs the most comes first; the score only decides whether something is suggested at all
        found.sort(Comparator.comparingDouble(Suggestion::loadMs).reversed().thenComparing(Comparator.comparingInt(Suggestion::score).reversed()).thenComparing(Suggestion::id));
        return new Report(found.size() > MAX_SUGGESTIONS ? List.copyOf(found.subList(0, MAX_SUGGESTIONS)) : List.copyOf(found), List.copyOf(alone), kept, looked);
    }

    /**
     * The things players left behind when they died. They all fell in the same tick at one spot; it counts when a player died
     * there, or when the pile looks like an inventory: different things, some of them tools, armour or food. Every pile found is
     * added to {@code alone} and none of its items can become part of a suggestion.
     */
    private static Set<PlayerEditPlatform.EntityView> deathDrops(Collection<PlayerEditPlatform.EntityView> all, List<PlayerEditPlatform.DeathSpot> deaths, List<LeftAlone> alone) {
        Set<PlayerEditPlatform.EntityView> dropped = Collections.newSetFromMap(new IdentityHashMap<>());
        List<PlayerEditPlatform.EntityView> items = new ArrayList<>();
        for (PlayerEditPlatform.EntityView e : all) {
            if (!e.player() && e.category().equals("item")) {
                items.add(e);
            }
        }
        items.sort(Comparator.comparing(PlayerEditPlatform.EntityView::world).thenComparingLong(PlayerEditPlatform.EntityView::ageTicks));
        int from = 0;
        while (from < items.size()) {
            PlayerEditPlatform.EntityView first = items.get(from);
            int to = from + 1;
            while (to < items.size() && items.get(to).world().equals(first.world()) && items.get(to).ageTicks() - first.ageTicks() <= DROP_TICKS) {
                to++;
            }
            if (to - from > 1 && to - from <= DROP_LOOK) {
                List<PlayerEditPlatform.EntityView> rest = new ArrayList<>(items.subList(from, to));
                while (!rest.isEmpty()) {
                    List<PlayerEditPlatform.EntityView> pile = pile(rest);
                    if (pile.size() > 1 && pile.size() <= DROP_STACKS && fromPlayer(pile, deaths)) {
                        dropped.addAll(pile);
                        double x = pile.stream().mapToDouble(PlayerEditPlatform.EntityView::x).average().orElse(0);
                        double y = pile.stream().mapToDouble(PlayerEditPlatform.EntityView::y).average().orElse(0);
                        double z = pile.stream().mapToDouble(PlayerEditPlatform.EntityView::z).average().orElse(0);
                        alone.add(new LeftAlone("death_drop", Kind.ITEMS.id, first.world(), x, y, z, pile.size()));
                    }
                }
            }
            from = to;
        }
        return dropped;
    }

    /** Takes the first item and everything connected to it by small gaps out of {@code rest}. */
    private static List<PlayerEditPlatform.EntityView> pile(List<PlayerEditPlatform.EntityView> rest) {
        List<PlayerEditPlatform.EntityView> pile = new ArrayList<>();
        pile.add(rest.remove(rest.size() - 1));
        for (int i = 0; i < pile.size(); i++) {
            PlayerEditPlatform.EntityView a = pile.get(i);
            for (int k = rest.size() - 1; k >= 0; k--) {
                PlayerEditPlatform.EntityView b = rest.get(k);
                if (Math.abs(a.x() - b.x()) <= DROP_GAP && Math.abs(a.z() - b.z()) <= DROP_GAP) {
                    pile.add(b);
                    rest.remove(k);
                }
            }
        }
        return pile;
    }

    private static boolean fromPlayer(List<PlayerEditPlatform.EntityView> pile, List<PlayerEditPlatform.DeathSpot> deaths) {
        for (PlayerEditPlatform.DeathSpot d : deaths) {
            for (PlayerEditPlatform.EntityView e : pile) {
                if (d.world().equals(e.world()) && PlayerEditRules.inRadius(e.x(), e.z(), d.x(), d.z(), DROP_DISTANCE)) {
                    return true;
                }
            }
        }
        Set<String> kinds = new HashSet<>();
        Set<String> personal = new HashSet<>();
        for (PlayerEditPlatform.EntityView e : pile) {
            kinds.add(e.traits().item());
            if (valuable(e) || carried(e.traits().item())) {
                personal.add(e.traits().item());
            }
        }
        return kinds.size() >= 4 && personal.size() >= 2;
    }

    /** Tools, armour, food and other things people carry with them. */
    private static boolean carried(String id) {
        String path = id.substring(id.indexOf(':') + 1);
        for (String end : List.of("_sword", "_pickaxe", "_axe", "_shovel", "_hoe", "_spear", "_helmet", "_chestplate", "_leggings", "_boots", "_bucket", "_bed", "_boat", "_bundle")) {
            if (path.endsWith(end)) {
                return true;
            }
        }
        return path.startsWith("cooked_") || Set.of("bread", "baked_potato", "golden_carrot", "torch", "bucket", "shield", "crossbow", "trident", "mace", "fishing_rod", "shears",
                "flint_and_steel", "compass", "recovery_compass", "clock", "spyglass", "filled_map", "bundle", "ender_pearl", "firework_rocket", "crafting_table").contains(path);
    }

    /** Why this entity is never part of a suggestion, or null when it may be. */
    static String untouchable(PlayerEditPlatform.EntityView e) {
        EntityTraits t = e.traits();
        if (!e.name().isEmpty() || t.has(EntityTraits.NAMED)) {
            return "named";
        }
        if (t.has(EntityTraits.TAMED)) {
            return "tamed";
        }
        if (t.has(EntityTraits.LEASHED)) {
            return "leashed";
        }
        if (t.has(EntityTraits.RIDDEN)) {
            return "ridden";
        }
        String c = e.category();
        if (c.equals("villager")) {
            return "villager";
        }
        if (c.equals("decoration")) {
            return "decoration";
        }
        if (EntitySelection.protection(e, Set.of("bosses")) != null) {
            return "boss";
        }
        if (c.equals("item") && valuable(e)) {
            return "valuable";
        }
        if (c.equals("vehicle")) {
            if (t.has(EntityTraits.ON_RAIL)) {
                return "rails";
            }
            if (!plainVehicle(e.type())) {
                return "cargo";
            }
        }
        if (t.has(EntityTraits.PERSISTENT) || t.has(EntityTraits.PLACED)) {
            return "persistent";
        }
        return null;
    }

    static boolean valuable(PlayerEditPlatform.EntityView e) {
        String id = e.traits().item();
        String path = id.substring(id.indexOf(':') + 1);
        return e.traits().has(EntityTraits.SPECIAL_ITEM) || VALUABLE.contains(path) || path.startsWith("netherite_") || path.endsWith("shulker_box") || path.startsWith("music_disc_");
    }

    /** Boats and carts without a chest, hopper, furnace or anything else on them. */
    private static boolean plainVehicle(String type) {
        String path = type.substring(type.indexOf(':') + 1);
        return path.equals("minecart") || ((path.endsWith("boat") || path.endsWith("raft")) && !path.contains("chest"));
    }

    private static Kind kind(PlayerEditPlatform.EntityView e) {
        return switch (e.category()) {
            case "item" -> Kind.ITEMS;
            case "xp" -> Kind.XP;
            case "projectile" -> LEFTOVER_PROJECTILES.contains(e.type()) && e.traits().has(EntityTraits.STUCK) ? Kind.PROJECTILES : null;
            case "hostile" -> Kind.MONSTERS;
            case "passive" -> Kind.ANIMALS;
            case "water" -> Kind.WATER;
            case "vehicle" -> Kind.VEHICLES;
            case "other" -> FALLING.contains(e.type()) ? Kind.FALLING : null;
            default -> null;
        };
    }

    // ------------------------------------------------------------------ crowds

    private record Cell(int x, int y, int z) {
    }

    /**
     * Groups the entities of one kind: cells of the grid that hold enough of them are joined with crowded neighbours, thin cells
     * at the edge belong to the crowd next to them. Entities spread over a landscape never form a crowd, however many there are.
     */
    static List<List<PlayerEditPlatform.EntityView>> crowds(List<PlayerEditPlatform.EntityView> list, Kind k) {
        Map<Cell, List<PlayerEditPlatform.EntityView>> cells = new LinkedHashMap<>();
        for (PlayerEditPlatform.EntityView e : list) {
            cells.computeIfAbsent(new Cell(floor(e.x(), k.cell), floor(e.y(), k.cell), floor(e.z(), k.cell)), c -> new ArrayList<>()).add(e);
        }
        List<List<PlayerEditPlatform.EntityView>> out = new ArrayList<>();
        Set<Cell> used = new HashSet<>();
        for (Cell start : cells.keySet()) {
            if (used.contains(start) || !crowded(cells, start, k)) {
                continue;
            }
            List<PlayerEditPlatform.EntityView> crowd = new ArrayList<>();
            List<Cell> open = new ArrayList<>(List.of(start));
            used.add(start);
            while (!open.isEmpty()) {
                Cell c = open.remove(open.size() - 1);
                crowd.addAll(cells.get(c));
                if (!crowded(cells, c, k)) {
                    continue; // an edge cell: belongs to the crowd but does not carry it further
                }
                for (int dx = -1; dx <= 1; dx++) {
                    for (int dy = -1; dy <= 1; dy++) {
                        for (int dz = -1; dz <= 1; dz++) {
                            Cell n = new Cell(c.x + dx, c.y + dy, c.z + dz);
                            if (cells.containsKey(n) && used.add(n)) {
                                open.add(n);
                            }
                        }
                    }
                }
            }
            if (crowd.size() >= k.min) {
                out.add(crowd);
            }
        }
        return out;
    }

    /** A crowd can sit on the corner of four cells, so a cell also counts as crowded when its surroundings are twice as full. */
    private static boolean crowded(Map<Cell, List<PlayerEditPlatform.EntityView>> cells, Cell c, Kind k) {
        int own = cells.get(c).size();
        if (own >= k.dense) {
            return true;
        }
        int around = 0;
        for (int dx = -1; dx <= 1; dx++) {
            for (int dz = -1; dz <= 1; dz++) {
                List<PlayerEditPlatform.EntityView> n = cells.get(new Cell(c.x + dx, c.y, c.z + dz));
                around += n == null ? 0 : n.size();
            }
        }
        return own * 2 >= k.dense && around >= k.min;
    }

    private static int floor(double v, int cell) {
        return (int) Math.floor(v / cell);
    }

    // ------------------------------------------------------------------ judging one crowd

    private static void judge(List<PlayerEditPlatform.EntityView> crowd, Kind k, List<PlayerEditPlatform.EntityView> evidence, List<PlayerEditPlatform.EntityView> valuables,
            List<PlayerEditPlatform.EntityView> players, List<Suggestion> found, List<LeftAlone> alone) {
        double x = 0;
        double y = 0;
        double z = 0;
        for (PlayerEditPlatform.EntityView e : crowd) {
            x += e.x();
            y += e.y();
            z += e.z();
        }
        int n = crowd.size();
        x /= n;
        y /= n;
        z /= n;
        double radius = 1;
        for (PlayerEditPlatform.EntityView e : crowd) {
            radius = Math.max(radius, Math.hypot(e.x() - x, e.z() - z));
        }
        String world = crowd.get(0).world();
        if (k == Kind.ITEMS && n <= DEATH_MAX && near(valuables, world, x, y, z, radius + 4) >= DEATH_VALUABLES) {
            alone.add(new LeftAlone("death_drop", k.id, world, x, y, z, n));
            return;
        }
        if (k == Kind.VEHICLES && near(evidence, world, x, y, z, radius + BUILD_DISTANCE) > 0) {
            alone.add(new LeftAlone("build", k.id, world, x, y, z, n));
            return;
        }
        boolean playerNear = near(players, world, x, y, z, radius + 6) > 0;
        // density per block of ground, from the area the crowd really covers
        double ground = Math.max(4, Math.PI * radius * radius);
        double perBlock = n / ground;
        double score = 50 + 18 * (Math.log(n / (double) k.min) / Math.log(2)) + Math.min(15, perBlock * 12);
        if (playerNear && (k == Kind.ITEMS || k == Kind.XP)) {
            score -= 15; // somebody is probably about to pick this up
        }
        if (score < 50) {
            return;
        }
        Map<String, Integer> types = new HashMap<>();
        PlayerEditPlatform.EntityView top = crowd.get(0);
        for (PlayerEditPlatform.EntityView e : crowd) {
            String key = k == Kind.ITEMS ? e.traits().item() : e.type();
            int c = types.merge(key, 1, Integer::sum);
            if (c > types.getOrDefault(k == Kind.ITEMS ? top.traits().item() : top.type(), 0)) {
                top = e;
            }
        }
        int age = k.ageSeconds / 60;
        int remove = pick(crowd, k.id, k.keep, age).size();
        if (remove == 0) {
            return;
        }
        String id = k.id + "@" + world + "," + Math.round(x / 4) + "," + Math.round(y / 4) + "," + Math.round(z / 4) + (k == Kind.ANIMALS || k == Kind.WATER ? "," + top.type() : "");
        found.add(new Suggestion(id, k.id, world, x, y, z, radius, top.type(), top.label(), top.category(), n, k.keep, age, remove, (int) Math.round(Math.min(100, score)),
                load(k, remove, n, perBlock), (int) Math.round(perBlock * 10), types.size() > 1, playerNear, crowd));
    }

    private static int near(List<PlayerEditPlatform.EntityView> list, String world, double x, double y, double z, double distance) {
        int n = 0;
        for (PlayerEditPlatform.EntityView e : list) {
            if (e.world().equals(world) && Math.abs(e.y() - y) <= Math.max(8, distance) && PlayerEditRules.inRadius(e.x(), e.z(), x, z, distance)) {
                n++;
            }
        }
        return n;
    }

    /** Milliseconds per tick the removal saves: what each entity costs, plus the pushing in a packed crowd. An estimate, not a measurement. */
    private static double load(Kind k, int remove, int n, double perBlock) {
        double neighbours = Math.min(n, Math.min(24, perBlock * 4));
        return Math.round(remove * (k.cost + k.push * neighbours) / 10.0) / 100.0;
    }

    // ------------------------------------------------------------------ what goes, what stays

    /**
     * The members of a crowd that go. Loose things (items, orbs, arrows, vehicles, blocks) go when they are older than
     * {@code ageMinutes}; of the mobs {@code keep} stay, spread over the variants (every wool colour keeps one before a colour
     * keeps two) and grown ones first, so a herd can be bred up again.
     */
    public static List<PlayerEditPlatform.EntityView> pick(List<PlayerEditPlatform.EntityView> crowd, String kind, int keep, int ageMinutes) {
        boolean mobs = kind.equals(Kind.ANIMALS.id) || kind.equals(Kind.WATER.id) || kind.equals(Kind.MONSTERS.id);
        long minTicks = mobs ? 0 : ageMinutes * 1200L;
        List<PlayerEditPlatform.EntityView> old = new ArrayList<>();
        for (PlayerEditPlatform.EntityView e : crowd) {
            if (e.ageTicks() >= minTicks) {
                old.add(e);
            }
        }
        int young = crowd.size() - old.size();
        int stay = Math.max(0, keep - young);
        if (stay == 0) {
            return old;
        }
        Map<String, List<PlayerEditPlatform.EntityView>> variants = new LinkedHashMap<>();
        old.stream().sorted(Comparator.comparing((PlayerEditPlatform.EntityView e) -> e.traits().has(EntityTraits.BABY)).thenComparing(PlayerEditPlatform.EntityView::id))
                .forEach(e -> variants.computeIfAbsent(e.type() + "/" + e.traits().variant(), v -> new ArrayList<>()).add(e));
        Set<String> staying = new HashSet<>();
        for (int round = 0; staying.size() < stay && round < old.size(); round++) {
            for (List<PlayerEditPlatform.EntityView> v : variants.values()) {
                if (round < v.size() && staying.size() < stay) {
                    staying.add(v.get(round).id());
                }
            }
        }
        List<PlayerEditPlatform.EntityView> go = new ArrayList<>();
        for (PlayerEditPlatform.EntityView e : old) {
            if (!staying.contains(e.id())) {
                go.add(e);
            }
        }
        return go;
    }
}
