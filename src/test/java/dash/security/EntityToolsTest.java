package dash.security;

import dash.feature.FeatureResponse;
import dash.playeredit.EntitiesModule;
import dash.playeredit.EntityCleanup;
import dash.playeredit.EntityMapTiles;
import dash.playeredit.EntityRemoval;
import dash.playeredit.EntityRules;
import dash.playeredit.EntitySelection;
import dash.playeredit.EntityTraits;
import dash.playeredit.PlayerEditPlatform;

import java.io.ByteArrayInputStream;
import java.io.DataInputStream;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.Set;

/**
 * The map tiles, the selection with its protections, the cleanup suggestions (fed with the scenes that were built on a real
 * server) and the removal of many entities with progress, cancel and one audit entry. Self contained, identical in every
 * project.
 */
public final class EntityToolsTest {
    private static final Random RND = new Random(11);
    private static int seq;

    private EntityToolsTest() {
    }

    public static void main(String[] args) throws Exception {
        run();
    }

    public static void run() throws Exception {
        categories();
        selection();
        selectionInput();
        cleanupScenes();
        cleanupLeavesAlone();
        cleanupPick();
        tiles();
        removal();
        api();
        System.out.println("EntityToolsTest: all checks passed");
    }

    private static void check(boolean condition, String message) {
        if (!condition) {
            throw new AssertionError("EntityToolsTest: " + message);
        }
    }

    // ------------------------------------------------------------------ building scenes

    private static PlayerEditPlatform.EntityView at(String type, String cat, double x, double y, double z, int ageSeconds, String name, EntityTraits t) {
        return new PlayerEditPlatform.EntityView(String.format("00000000-0000-0000-0000-%012d", ++seq), "minecraft:" + type, name, "world", x, y, z, ageSeconds * 20L,
                10, type.equals("player"), "", cat, 10, "", false, t);
    }

    private static EntityTraits flags(int f) {
        return new EntityTraits(f, "", "", 0, 0);
    }

    private static List<PlayerEditPlatform.EntityView> crowd(int n, String type, String cat, double x, double z, double r, int age, EntityTraits t) {
        List<PlayerEditPlatform.EntityView> out = new ArrayList<>();
        for (int i = 0; i < n; i++) {
            out.add(at(type, cat, x + (RND.nextDouble() * 2 - 1) * r, 64, z + (RND.nextDouble() * 2 - 1) * r, age, "", t));
        }
        return out;
    }

    private static EntityTraits item(String id, int flags) {
        return new EntityTraits(flags, "", "minecraft:" + id, 1, 0);
    }

    private static EntityCleanup.Suggestion only(List<PlayerEditPlatform.EntityView> scene, String kind) {
        EntityCleanup.Report r = EntityCleanup.analyse(scene);
        check(r.suggestions().size() == 1 && r.suggestions().get(0).kind().equals(kind), "exactly one suggestion of " + kind + ": " + r.suggestions().stream().map(s -> s.id() + "/" + s.score()).toList()
                + " alone=" + r.leftAlone());
        return r.suggestions().get(0);
    }

    private static void none(List<PlayerEditPlatform.EntityView> scene, String what) {
        EntityCleanup.Report r = EntityCleanup.analyse(scene);
        check(r.suggestions().isEmpty(), what + " must not become a suggestion: " + r.suggestions().stream().map(s -> s.id() + "/" + s.score()).toList());
    }

    // ------------------------------------------------------------------ rules

    private static void categories() {
        check(EntityRules.refine("minecraft:villager", "passive").equals("villager") && EntityRules.refine("minecraft:iron_golem", "passive").equals("villager")
                && EntityRules.refine("minecraft:squid", "passive").equals("water") && EntityRules.refine("minecraft:cow", "passive").equals("passive")
                && EntityRules.refine("minecraft:experience_orb", "other").equals("xp") && EntityRules.refine("minecraft:armor_stand", "other").equals("decoration")
                && EntityRules.refine("minecraft:tnt", "other").equals("other") && EntityRules.refine("minecraft:zombie_villager", "hostile").equals("hostile")
                && EntityRules.refine("mod:villager", "passive").equals("passive"), "finer categories, modded types keep the game's class");
    }

    private static EntitySelection select(String scope, String everything, String cats, String types, String unprotect) {
        EntitySelection.Parsed p = EntitySelection.parse("world", scope, "0", "0", "20", everything, cats, types, unprotect);
        check(p.problem() == null, "valid selection: " + p.problem());
        return p.selection();
    }

    private static void selection() {
        List<PlayerEditPlatform.EntityView> all = new ArrayList<>(crowd(10, "zombie", "hostile", 0, 0, 5, 60, EntityTraits.NONE));
        all.addAll(crowd(7, "zombie", "hostile", 100, 100, 5, 60, EntityTraits.NONE));
        all.addAll(crowd(5, "cow", "passive", 0, 0, 5, 60, EntityTraits.NONE));
        all.add(at("cow", "passive", 1, 64, 1, 60, "Bertha", EntityTraits.NONE));
        all.add(at("wolf", "passive", 1, 64, 1, 60, "", flags(EntityTraits.TAMED)));
        all.add(at("sheep", "passive", 1, 64, 1, 60, "", flags(EntityTraits.LEASHED)));
        all.add(at("pig", "passive", 1, 64, 1, 60, "", flags(EntityTraits.RIDDEN)));
        all.add(at("zombie", "hostile", 1, 64, 1, 60, "", flags(EntityTraits.PERSISTENT)));
        all.add(at("villager", "passive", 1, 64, 1, 60, "", flags(EntityTraits.TRADES)));
        all.add(at("villager", "passive", 1, 64, 1, 60, "", EntityTraits.NONE));
        for (String deco : List.of("armor_stand", "item_frame", "painting", "text_display")) {
            all.add(at(deco, "other", 1, 64, 1, 60, "", EntityTraits.NONE));
        }
        all.add(at("oak_boat", "vehicle", 1, 64, 1, 60, "", flags(EntityTraits.RIDDEN)));
        all.add(at("wither", "hostile", 1, 64, 1, 60, "", EntityTraits.NONE));
        all.add(at("player", "", 1, 64, 1, 60, "Alex", EntityTraits.NONE));
        all.add(at("oak_boat", "vehicle", 1, 64, 1, 60, "", flags(EntityTraits.RIDDEN | EntityTraits.PLAYER_ABOARD)));

        EntitySelection.Counter c = count(select("area", "1", "", "", ""), all);
        check(c.ids().size() == 16 && c.categories().equals(Map.of("hostile", 10, "passive", 5, "villager", 1)), "everything in the circle except what is protected: " + c.categories());
        Map<String, Integer> kept = c.kept();
        check(kept.equals(Map.ofEntries(Map.entry("named", 1), Map.entry("tamed", 1), Map.entry("leashed", 1), Map.entry("ridden", 1), Map.entry("persistent", 1), Map.entry("traders", 1),
                Map.entry("armor_stands", 1), Map.entry("item_frames", 1), Map.entry("paintings", 1), Map.entry("displays", 1), Map.entry("passengers", 2), Map.entry("bosses", 1))),
                "every protection counts what it keeps: " + kept);
        check(count(select("world", "1", "", "", ""), all).ids().size() == 23, "the whole world");
        check(count(select("area", "", "hostile", "", ""), all).ids().size() == 10 && count(select("area", "", "", "minecraft:cow", ""), all).ids().size() == 5
                && count(select("area", "", "villager", "minecraft:cow", ""), all).ids().size() == 6, "categories and types add up");
        EntitySelection.Counter off = count(select("world", "1", "", "", String.join(",", EntitySelection.PROTECTIONS)), all);
        check(off.ids().size() == all.size() - 2 && off.kept().equals(Map.of("passengers", 1)), "with every switch off players stay, and so does the seat under a player: " + off.kept());
        for (String p : EntitySelection.PROTECTIONS) {
            int more = count(select("area", "1", "", "", p), all).ids().size();
            check(more == 17, "each protection has its own switch: " + p + " " + more);
        }
        EntitySelection.Counter cut = new EntitySelection.Counter(select("world", "1", "", "", ""), 5);
        all.forEach(cut::accept);
        check(cut.ids().size() == 5 && cut.capped() && cut.matching() == 23 && cut.categories().values().stream().mapToInt(i -> i).sum() == 5, "a cut selection says so and counts what really goes");
    }

    private static EntitySelection.Counter count(EntitySelection s, List<PlayerEditPlatform.EntityView> all) {
        EntitySelection.Counter c = new EntitySelection.Counter(s);
        all.forEach(c::accept);
        return c;
    }

    private static String problem(String world, String x, String radius, String everything, String cats, String types) {
        return EntitySelection.parse(world, "area", x, "0", radius, everything, cats, types, "").problem();
    }

    private static void selectionInput() {
        check(problem("w d", "0", "5", "1", "", "") != null && problem("world", "abc", "5", "1", "", "") != null && problem("world", "0", "0", "1", "", "") != null
                && problem("world", "0", "1001", "1", "", "") != null && problem("world", "0", "", "1", "", "") != null, "world, centre and radius are checked");
        check(problem("world", "0", "5", "", "", "") != null && problem("world", "0", "5", "", "nonsense", "") != null, "nothing chosen never means everything");
        check(problem("world", "0", "5", "", "player", "") != null && problem("world", "0", "5", "", "", "minecraft:player") != null, "players cannot be chosen");
        check(problem("world", "0", "5", "", "", "zombie") != null, "types are exact ids");
        EntitySelection s = EntitySelection.parse("world", "area", "0", "0", "5", "1", "", "", "nonsense").selection();
        check(s.protect().size() == EntitySelection.PROTECTIONS.size(), "an unknown switch turns nothing off");
        String d = EntitySelection.parse("world", "area", "0", "0", "5", "", "hostile", "", "named").selection().describe();
        check(d.equals("world=world x=0 z=0 radius=5 what=hostile unprotected=named"), "audit text: " + d);
    }

    // ------------------------------------------------------------------ cleanup suggestions

    private static void cleanupScenes() {
        // a crammed cow pen with a named cow: thin out to 10, the named one is not even counted
        List<PlayerEditPlatform.EntityView> pen = crowd(45, "cow", "passive", 40, 0, 3.8, 900, EntityTraits.NONE);
        pen.add(at("cow", "passive", 40, 64, 0, 900, "Bertha", EntityTraits.NONE));
        EntityCleanup.Suggestion s = only(pen, "animals");
        check(s.count() == 45 && s.keep() == 10 && s.remove() == 35 && s.score() >= 60 && s.loadMs() > .5 && Math.abs(s.x() - 40) < 2, "cow pen: " + s.remove() + " score " + s.score() + " load " + s.loadMs());

        // two pens next to each other with different animals are two suggestions
        List<PlayerEditPlatform.EntityView> two = crowd(45, "cow", "passive", 40, 0, 3.8, 900, EntityTraits.NONE);
        two.addAll(crowd(45, "chicken", "passive", 48, 0, 3.8, 900, EntityTraits.NONE));
        check(EntityCleanup.analyse(two).suggestions().size() == 2, "animals are judged per type");

        // a mob farm that backs up, zombies and skeletons mixed
        List<PlayerEditPlatform.EntityView> farm = crowd(32, "zombie", "hostile", -40, 0, 1.8, 60, EntityTraits.NONE);
        farm.addAll(crowd(16, "skeleton", "hostile", -40, 0, 1.8, 60, EntityTraits.NONE));
        s = only(farm, "monsters");
        check(s.count() == 48 && s.remove() == 40 && s.mixed() && s.type().equals("minecraft:zombie"), "mob farm: " + s.remove());

        // items: only the old ones go
        List<PlayerEditPlatform.EntityView> pile = crowd(80, "item", "item", -40, 40, 5, 120, item("cobblestone", 0));
        pile.addAll(crowd(30, "item", "item", -40, 40, 5, 10, item("dirt", 0)));
        s = only(pile, "items");
        check(s.count() == 110 && s.remove() == 80 && s.ageMinutes() == 1, "item pile: " + s.remove());

        s = only(crowd(60, "experience_orb", "other", 0, 40, 3, 50, EntityTraits.NONE), "xp");
        check(s.remove() == 60, "experience orbs");
        s = only(crowd(60, "arrow", "projectile", 0, 80, 4, 40, flags(EntityTraits.STUCK)), "projectiles"); // arrows vanish after a minute, a rule in minutes would never see them
        check(s.remove() == 60, "stuck arrows");
        s = only(crowd(14, "oak_boat", "vehicle", 80, 40, 8, 900, EntityTraits.NONE), "vehicles");
        check(s.remove() == 14, "abandoned boats");
        only(crowd(12, "minecart", "vehicle", 80, 0, 3.5, 900, EntityTraits.NONE), "vehicles");

        // the worst case comes first
        List<PlayerEditPlatform.EntityView> mix = crowd(300, "zombie", "hostile", -40, 0, 1.8, 60, EntityTraits.NONE);
        mix.addAll(crowd(14, "oak_boat", "vehicle", 80, 40, 8, 900, EntityTraits.NONE));
        EntityCleanup.Report r = EntityCleanup.analyse(mix);
        check(r.suggestions().size() == 2 && r.suggestions().get(0).kind().equals("monsters") && r.suggestions().get(0).loadMs() > r.suggestions().get(1).loadMs(), "worst first");
    }

    private static void cleanupLeavesAlone() {
        none(crowd(36, "villager", "passive", -80, 40, 6, 900, flags(EntityTraits.TRADES)), "a villager hall");
        none(crowd(40, "villager", "passive", -80, 40, 6, 900, EntityTraits.NONE), "a villager breeder");
        none(crowd(60, "armor_stand", "other", -80, 0, 5, 900, EntityTraits.NONE), "an armor stand gallery");
        none(crowd(60, "item_frame", "other", -80, 0, 5, 900, item("diamond", 0)), "a wall of item frames");
        none(crowd(60, "wolf", "passive", 0, -30, 5, 900, flags(EntityTraits.TAMED)), "somebody's pets");
        none(crowd(60, "iron_golem", "passive", 0, -30, 5, 900, EntityTraits.NONE), "golems");
        none(crowd(60, "zombie", "hostile", 0, -30, 5, 900, flags(EntityTraits.PERSISTENT)), "mobs that were made to stay");
        none(crowd(14, "pig", "passive", 40, -60, 24, 900, EntityTraits.NONE), "a wild herd");
        none(crowd(70, "zombie", "hostile", 0, 0, 100, 60, EntityTraits.NONE), "a normal night");
        none(crowd(12, "cow", "passive", 40, 0, 3, 900, EntityTraits.NONE), "a small herd");
        none(crowd(20, "minecart", "vehicle", -80, 80, 4, 900, flags(EntityTraits.ON_RAIL)), "carts on rails");
        none(crowd(20, "chest_minecart", "vehicle", -80, 80, 4, 900, EntityTraits.NONE), "carts with a chest");
        none(crowd(20, "oak_chest_boat", "vehicle", -80, 80, 4, 900, EntityTraits.NONE), "boats with a chest");
        none(crowd(14, "oak_boat", "vehicle", 80, 40, 8, 60, EntityTraits.NONE), "boats somebody just used");
        none(crowd(3, "oak_boat", "vehicle", 80, 80, 3, 900, EntityTraits.NONE), "two or three boats at a dock");
        none(crowd(60, "trident", "projectile", 0, 80, 4, 900, flags(EntityTraits.STUCK)), "tridents");
        none(crowd(60, "arrow", "projectile", 0, 80, 4, 900, EntityTraits.NONE), "arrows in flight");
        none(crowd(60, "item", "item", 0, 80, 4, 900, item("diamond_sword", EntityTraits.SPECIAL_ITEM)), "tools and enchanted things");
        none(crowd(60, "item", "item", 0, 80, 4, 900, item("netherite_ingot", 0)), "valuable things");

        // what a dead player leaves behind: many kinds, several of them valuable
        List<PlayerEditPlatform.EntityView> death = new ArrayList<>();
        for (int i = 0; i < 50; i++) {
            death.addAll(crowd(1, "item", "item", -40, 80, 2, 200, item("thing_" + i, 0)));
        }
        death.addAll(crowd(4, "item", "item", -40, 80, 2, 200, item("diamond_pickaxe", EntityTraits.SPECIAL_ITEM)));
        EntityCleanup.Report r = EntityCleanup.analyse(death);
        check(r.suggestions().isEmpty() && r.leftAlone().size() == 1 && r.leftAlone().get(0).reason().equals("death_drop"), "a death drop is recognised and left alone: " + r.leftAlone());

        // a poor player: few stacks, nothing valuable, all of the same tick
        List<PlayerEditPlatform.EntityView> poor = new ArrayList<>();
        for (String id : List.of("stone_pickaxe", "bread", "cobblestone", "dirt", "oak_log", "torch")) {
            poor.addAll(crowd(1, "item", "item", 200, 80, 2, 30, item(id, 0)));
        }
        r = EntityCleanup.analyse(poor);
        check(r.suggestions().isEmpty() && r.leftAlone().size() == 1 && r.leftAlone().get(0).count() == 6, "a small drop is listed too: " + r.leftAlone());
        // the same drop inside an old rubbish heap: the heap goes, the things of the player stay
        List<PlayerEditPlatform.EntityView> heap = new ArrayList<>(poor);
        heap.addAll(crowd(90, "item", "item", 200, 80, 4, 240, item("cobblestone", 0)));
        r = EntityCleanup.analyse(heap);
        check(r.suggestions().size() == 1 && r.suggestions().get(0).members().stream().noneMatch(poor::contains) && r.leftAlone().size() == 1, "a drop in a heap is taken out of the suggestion");
        // only blocks: nothing tells it apart from rubbish, except that somebody died here
        List<PlayerEditPlatform.EntityView> blocks = crowd(41, "item", "item", 200, 80, 3, 90, item("cobblestone", 0));
        PlayerEditPlatform.DeathSpot here = new PlayerEditPlatform.DeathSpot("Alex", "world", 202, 64, 79);
        check(EntityCleanup.analyse(blocks).leftAlone().isEmpty() && EntityCleanup.analyse(blocks, List.of(here)).suggestions().isEmpty()
                && EntityCleanup.analyse(blocks, List.of(here)).leftAlone().size() == 1, "the last place of death counts");
        check(EntityCleanup.analyse(blocks, List.of(new PlayerEditPlatform.DeathSpot("Alex", "world_nether", 202, 64, 79))).leftAlone().isEmpty(), "a death in another world does not");
        // a farm that drops all the time, next to an old place of death
        List<PlayerEditPlatform.EntityView> farm = new ArrayList<>();
        for (int i = 0; i < 90; i++) {
            farm.addAll(crowd(1, "item", "item", 200, 80, 4, 61 + i, item(i % 2 == 0 ? "bone" : "arrow", 0)));
        }
        r = EntityCleanup.analyse(farm, List.of(here));
        check(r.suggestions().size() == 1 && r.leftAlone().isEmpty(), "an old death does not protect a farm: " + r.leftAlone());

        // boats next to a build
        List<PlayerEditPlatform.EntityView> harbour = crowd(14, "oak_boat", "vehicle", 80, 40, 6, 900, EntityTraits.NONE);
        harbour.addAll(crowd(1, "item_frame", "other", 84, 44, 1, 900, EntityTraits.NONE));
        r = EntityCleanup.analyse(harbour);
        check(r.suggestions().isEmpty() && r.leftAlone().get(0).reason().equals("build"), "boats next to a build stay");
        check(EntityCleanup.analyse(List.of(at("player", "", 0, 64, 0, 9, "Alex", EntityTraits.NONE))).looked() == 0 && EntityCleanup.analyse(List.of()).suggestions().isEmpty(), "players and nothing");
    }

    private static void cleanupPick() {
        List<PlayerEditPlatform.EntityView> sheep = new ArrayList<>();
        for (int i = 0; i < 48; i++) {
            sheep.addAll(crowd(1, "sheep", "passive", 0, 0, 3, 900, new EntityTraits(i < 16 ? EntityTraits.BABY : 0, "colour_" + i % 8, "", 0, 0)));
        }
        List<PlayerEditPlatform.EntityView> go = EntityCleanup.pick(sheep, "animals", 10, 0);
        Set<String> gone = new HashSet<>();
        go.forEach(e -> gone.add(e.id()));
        List<PlayerEditPlatform.EntityView> stay = sheep.stream().filter(e -> !gone.contains(e.id())).toList();
        check(stay.size() == 10 && stay.stream().map(e -> e.traits().variant()).distinct().count() == 8, "every colour keeps one before a colour keeps two");
        check(stay.stream().noneMatch(e -> e.traits().has(EntityTraits.BABY)), "grown ones stay");
        check(new EntityTraits(0, "NONE", "", 0, 0).variant().isEmpty() && new EntityTraits(0, "farmer", "", 0, 0).variant().equals("farmer"), "a villager without a profession has no variant to show");
        check(EntityCleanup.pick(sheep, "animals", 0, 60).size() == 48 && EntityCleanup.pick(sheep, "animals", 60, 0).isEmpty(), "keep none, keep more than there are; age does not matter for mobs");
        List<PlayerEditPlatform.EntityView> items = crowd(20, "item", "item", 0, 0, 3, 30, item("dirt", 0));
        items.addAll(crowd(20, "item", "item", 0, 0, 3, 300, item("dirt", 0)));
        check(EntityCleanup.pick(items, "items", 0, 1).size() == 20 && EntityCleanup.pick(items, "items", 25, 1).size() == 15 && EntityCleanup.pick(items, "items", 0, 0).size() == 40, "items by age, the young ones count for the rest");
    }

    /** One column, from y 0 up: # ground, ~ water, ! hurts, . free. */
    private static int stand(String column, boolean roof) {
        return EntityMapTiles.standing(0, column.length() - 1, roof, y -> switch (column.charAt(y)) {
            case '#' -> EntityMapTiles.Footing.GROUND;
            case '~' -> EntityMapTiles.Footing.WATER;
            case '!' -> EntityMapTiles.Footing.BAD;
            default -> EntityMapTiles.Footing.OPEN;
        });
    }

    private static void standing() {
        check(stand("####", false) == 4 && stand("##..#", false) == 5 && stand("##.", false) == 2, "on the highest block, under flowers and grass, on a roof");
        check(stand("##~~", false) == 4 && stand("##!", false) == EntityMapTiles.NO_PLACE && stand("...", false) == EntityMapTiles.NO_PLACE && stand("", false) == EntityMapTiles.NO_PLACE,
                "on water, not in lava, not in the void");
        check(stand("##....###", true) == 2 && stand("##...#.##", true) == 2 && stand("##.##", true) == EntityMapTiles.NO_PLACE && stand("#!...##", true) == EntityMapTiles.NO_PLACE,
                "below the ceiling, not in a gap that is too low, not in the lava sea");
        check(stand("##..." + "#".repeat(120) + "....", true) == 2, "never on the ceiling");
        check(EntityMapTiles.hurts("lava") && EntityMapTiles.hurts("oak_fence") && !EntityMapTiles.hurts("oak_wall_sign") && !EntityMapTiles.hurts("grass_block"), "blocks nobody is put on");
    }

    /** Every text the script of the teleport page shows is in its list, and the module hands the list to the translation run. */
    private static void teleportTexts() {
        List<String> listed = dash.web.adp.AdpUi.file("teleport-texts.txt").lines().map(String::strip).toList();
        java.util.regex.Matcher m = java.util.regex.Pattern.compile("Adp\\.tf?\\('((?:[^'\\\\]|\\\\.)*)'").matcher(dash.web.adp.AdpUi.file("adp-teleport.js"));
        int found = 0;
        while (m.find()) {
            found++;
            check(listed.contains(m.group(1)), "text of the script is not in teleport-texts.txt: " + m.group(1));
        }
        check(found > 8 && new EntitiesModule().translations().containsAll(listed.stream().filter(l -> !l.isEmpty() && !l.startsWith("#")).toList()), "the texts of the teleport page are listed: " + found);
    }

    // ------------------------------------------------------------------ map tiles

    private static void tiles() throws Exception {
        int[] colour = new int[256];
        int[] height = new int[256];
        java.util.Arrays.fill(colour, 0x7FB238);
        colour[5] = -1;
        byte[] png = EntityMapTiles.png(-1, 0, List.of(new EntityMapTiles.Ground(-8, 0, colour, height, new int[256]), new EntityMapTiles.Ground(50, 50, colour, height, new int[256])));
        java.awt.image.BufferedImage img = javax.imageio.ImageIO.read(new ByteArrayInputStream(png));
        check(img.getWidth() == EntityMapTiles.SIZE && img.getHeight() == EntityMapTiles.SIZE, "a readable PNG");
        check((img.getRGB(3, 3) >>> 24) == 255 && ((img.getRGB(3, 3) >> 8) & 255) > ((img.getRGB(3, 3) >> 16) & 255), "ground has the block's colour");
        check((img.getRGB(5, 0) >>> 24) == 0 && (img.getRGB(40, 40) >>> 24) == 0, "nothing there and chunks that are not loaded are transparent");
        // more shades than a palette holds
        for (int i = 0; i < 256; i++) {
            colour[i] = i * 65_793;
        }
        List<EntityMapTiles.Ground> many = new ArrayList<>();
        for (int i = 0; i < 8; i++) {
            height[i * 9] = i * 3;
            many.add(new EntityMapTiles.Ground(i, 0, colour.clone(), height.clone(), new int[256]));
        }
        check(javax.imageio.ImageIO.read(new ByteArrayInputStream(EntityMapTiles.png(0, 0, many))) != null, "a full palette still gives a valid picture");
        try (DataInputStream in = new DataInputStream(new ByteArrayInputStream(png))) {
            check(in.readLong() == 0x89504E470D0A1A0AL, "PNG signature");
        }
        List<int[]> t = EntityMapTiles.tilesOf(new long[] {EntityMapTiles.pack(0, 0), EntityMapTiles.pack(7, 7), EntityMapTiles.pack(-1, -9), EntityMapTiles.pack(8, 0)}, 10);
        check(t.size() == 3 && t.get(0)[0] == 0 && t.get(0)[1] == 0 && t.get(0)[2] == 2 && t.stream().anyMatch(x -> x[0] == -1 && x[1] == -2), "chunks to tiles, also below zero");
        EntityMapTiles cache = new EntityMapTiles();
        cache.store("world", 1, 2, png, 1000);
        check(cache.cached("world", 1, 2, 2000) != null && cache.cached("world", 1, 2, 1000 + EntityMapTiles.TTL_MILLIS) == null && cache.cached("nether", 1, 2, 2000) == null, "tiles are cached for a while");
    }

    // ------------------------------------------------------------------ removal

    /** Removes at most {@code perBatch} ids per call, as a platform does that runs out of time. */
    private static final class World implements PlayerEditPlatform {
        final Map<String, EntityView> alive = new java.util.LinkedHashMap<>();
        int perBatch = 60;
        int batches;
        boolean silent;
        boolean dead;
        boolean answersCount = true;
        Runnable onBatch = () -> { };

        World(List<EntityView> all) {
            all.forEach(e -> alive.put(e.id(), e));
        }

        @Override
        public synchronized Batch removeBatch(List<String> ids, java.util.function.Predicate<EntityView> allowed, long budgetNanos) {
            batches++;
            onBatch.run();
            if (dead) {
                return null;
            }
            int removed = 0;
            int missing = 0;
            int skipped = 0;
            int n = Math.min(perBatch, ids.size());
            Map<String, Integer> types = new HashMap<>();
            for (String id : ids.subList(0, n)) {
                EntityView e = alive.get(id);
                if (e == null) {
                    missing++;
                } else if (!allowed.test(e)) {
                    skipped++;
                } else {
                    alive.remove(id);
                    removed++;
                    types.merge(e.type(), 1, Integer::sum);
                }
            }
            return new Batch(n, removed, missing, skipped, types);
        }

        @Override
        public boolean visitEntities(String world, java.util.function.Consumer<EntityView> visitor) {
            new ArrayList<>(alive.values()).forEach(visitor);
            return answersCount;
        }

        @Override
        public EntityView entity(String id) {
            return alive.get(id);
        }

        @Override
        public EntityScan entities(String world, String type, int cap) {
            return new EntityScan(new ArrayList<>(alive.values()), alive.size(), false, List.of("world"));
        }

        @Override
        public long[] loadedChunks(String world) {
            return silent ? null : new long[] {EntityMapTiles.pack(0, 0)};
        }

        @Override
        public Integer standing(String world, int x, int z) {
            return x > 100 ? null : x == 4 ? EntityMapTiles.NO_PLACE : (Integer) 71;
        }

        @Override
        public List<EntityMapTiles.Ground> ground(String world, int chunkX, int chunkZ, int size) {
            batches++;
            return List.of();
        }

        @Override
        public ItemView item(String player, String slot) {
            return null;
        }

        @Override
        public Change setSlot(String player, String slot, String spec, int amount) {
            return Change.fail("no");
        }

        @Override
        public GiveResult give(String player, boolean enderChest, String spec, int amount, boolean dropRest) {
            return GiveResult.fail("no");
        }

        @Override
        public Stats stats(String player) {
            return null;
        }

        @Override
        public Change setStats(String player, Double health, Integer food, Double saturation) {
            return Change.fail("no");
        }

        @Override
        public Change setAttribute(String player, String attribute, double base) {
            return Change.fail("no");
        }

        @Override
        public Change teleportToEntity(String player, String entityId) {
            return Change.fail("no");
        }

        @Override
        public Change removeEntity(String entityId) {
            return Change.fail("no");
        }
    }

    private static List<String> idsOf(World w) {
        return new ArrayList<>(w.alive.keySet());
    }

    private static void removal() {
        World w = new World(crowd(500, "zombie", "hostile", 0, 0, 50, 60, EntityTraits.NONE));
        List<String> ids = idsOf(w);
        // one was named and one is gone since the count
        PlayerEditPlatform.EntityView old = w.alive.get(ids.get(100));
        w.alive.put(old.id(), new PlayerEditPlatform.EntityView(old.id(), old.type(), "Bob", "world", 0, 64, 0, 0, 10, false));
        w.alive.remove(ids.get(200));
        List<EntityRemoval.Progress> ends = new ArrayList<>();
        EntityRemoval r = new EntityRemoval(w, "ops", ids, e -> e.name().isEmpty(), ends::add);
        check(r.progress().running() && r.progress().total() == 500, "waiting");
        r.run();
        EntityRemoval.Progress p = r.progress();
        check(p.state().equals("done") && p.done() == 500 && p.removed() == 498 && p.missing() == 1 && p.skipped() == 1 && p.types().equals(Map.of("minecraft:zombie", 498)) && ends.equals(List.of(p)), "all numbers add up: " + p);
        check(w.alive.size() == 1 && w.batches == 9, "spread over several batches: " + w.batches);

        World c = new World(crowd(500, "zombie", "hostile", 0, 0, 50, 60, EntityTraits.NONE));
        EntityRemoval[] run = new EntityRemoval[1];
        c.onBatch = () -> {
            if (c.batches == 3) {
                run[0].cancel("alex");
            }
        };
        run[0] = new EntityRemoval(c, "ops", idsOf(c), e -> true, ends::add);
        run[0].run();
        check(run[0].progress().state().equals("cancelled") && run[0].progress().removed() == 180 && c.alive.size() == 320 && run[0].progress().cancelledBy().equals("alex"), "cancel stops after the current batch");

        World d = new World(crowd(5, "zombie", "hostile", 0, 0, 50, 60, EntityTraits.NONE));
        d.dead = true;
        EntityRemoval f = new EntityRemoval(d, "ops", idsOf(d), e -> true, ends::add);
        f.run();
        check(f.progress().state().equals("failed") && d.batches == 3, "a server that does not answer ends the run");
    }

    // ------------------------------------------------------------------ endpoints

    private static Map<String, String> form(String... kv) {
        Map<String, String> m = new HashMap<>();
        for (int i = 0; i + 1 < kv.length; i += 2) {
            m.put(kv[i], kv[i + 1]);
        }
        return m;
    }

    private static String value(String body, String key) {
        java.util.regex.Matcher m = java.util.regex.Pattern.compile("\"" + key + "\":\"?([^\",}]*)").matcher(body);
        check(m.find(), key + " in " + body);
        return m.group(1);
    }

    private static String finish(EntitiesModule m, QolFeaturesTest.Host h) throws Exception {
        for (int i = 0; i < 200; i++) {
            String b = QolFeaturesTest.api(m, h, "GET", "job", "janitor", form()).body();
            if (!b.contains("\"state\":\"running\"")) {
                return b;
            }
            Thread.sleep(10);
        }
        throw new AssertionError("EntityToolsTest: the run did not end");
    }

    private static void api() throws Exception {
        QolFeaturesTest.Host h = new QolFeaturesTest.Host();
        try {
            List<PlayerEditPlatform.EntityView> all = crowd(45, "cow", "passive", 40, 0, 3.8, 900, EntityTraits.NONE);
            all.addAll(crowd(20, "zombie", "hostile", 0, 0, 5, 60, EntityTraits.NONE));
            all.add(at("cow", "passive", 40, 64, 0, 900, "Bertha", EntityTraits.NONE));
            all.add(at("player", "", 0, 64, 0, 900, "Alex", EntityTraits.NONE));
            World w = new World(all);
            long[] now = {5_000_000L};
            EntitiesModule m = new EntitiesModule(() -> w, () -> now[0]);
            m.onEnable(h.host);
            h.grant("viewer", EntitiesModule.READ);
            h.grant("janitor", EntitiesModule.READ, EntitiesModule.MANAGE);
            h.grant("other", EntitiesModule.READ, EntitiesModule.MANAGE);

            // map: points without players, players apart, an entity opens by its place in the answer
            FeatureResponse r = QolFeaturesTest.api(m, h, "GET", "map", "viewer", form("world", "world", "cat", "hostile"));
            check(r.status() == 200 && r.body().contains("\"players\":[{\"name\":\"Alex\"") && r.body().contains("\"tiles\":[[0,0]]") && !r.body().contains("minecraft:cow"), "map with the list's filter: " + r.body());
            String snap = value(r.body(), "snap");
            check(QolFeaturesTest.api(m, h, "GET", "entity", "viewer", form("snap", snap, "i", "0")).body().contains("minecraft:zombie")
                    && QolFeaturesTest.api(m, h, "GET", "entity", "viewer", form("snap", snap, "i", "999")).status() == 400
                    && QolFeaturesTest.api(m, h, "GET", "entity", "viewer", form("snap", "77", "i", "0")).status() == 410, "a click on the map opens the entity");
            check(QolFeaturesTest.api(m, h, "GET", "map", "viewer", form()).status() == 400, "the map shows one world");
            r = QolFeaturesTest.api(m, h, "GET", "tiles", "viewer", form("world", "world", "t", "0,0;1,0"));
            int sampled = w.batches;
            QolFeaturesTest.api(m, h, "GET", "tiles", "viewer", form("world", "world", "t", "0,0;1,0"));
            check(r.body().contains("\"0,0\":\"iVBOR") && sampled == 2 && w.batches == 2, "tiles are sampled once and then cached");
            check(QolFeaturesTest.api(m, h, "GET", "tiles", "viewer", form("world", "world", "t", "x")).status() == 400
                    && QolFeaturesTest.api(m, h, "GET", "tiles", "viewer", form("world", "world", "t", "0,0;".repeat(13))).status() == 400, "tile requests are bounded");
            // the ground of the teleport page: its own right, only loaded tiles inside the square, pictures at most ten seconds old
            h.grant("mover", EntitiesModule.TELEPORT);
            check(QolFeaturesTest.api(m, h, "GET", "ground", "viewer", form("world", "world", "x", "0", "z", "0", "span", "160")).status() == 403
                    && QolFeaturesTest.api(m, h, "GET", "tiles", "mover", form("world", "world", "t", "0,0")).status() == 403, "the teleport map needs the teleport right and gives nothing else");
            r = QolFeaturesTest.api(m, h, "GET", "ground", "mover", form("world", "My World", "x", "-60", "z", "-60", "span", "160"));
            check(r.status() == 200 && r.body().contains("\"tiles\":[[0,0]]") && r.body().contains("\"chunks\":1"), "the loaded tiles of the square, for any world name: " + r.body());
            check(QolFeaturesTest.api(m, h, "GET", "ground", "mover", form("world", "world", "x", "4000", "z", "0", "span", "160")).body().contains("\"tiles\":[]"), "nothing loaded there");
            check(QolFeaturesTest.api(m, h, "GET", "ground", "mover", form("world", "world", "x", "0", "z", "0", "span", "5000")).status() == 400
                    && QolFeaturesTest.api(m, h, "GET", "ground", "mover", form("world", "world", "x", "a", "z", "0", "span", "160")).status() == 400
                    && QolFeaturesTest.api(m, h, "GET", "ground", "mover", form("world", " ", "x", "0", "z", "0", "span", "160")).status() == 400
                    && QolFeaturesTest.api(m, h, "GET", "ground", "mover", form("world", "world", "t", "0,0;".repeat(13))).status() == 400, "the request is bounded");
            int before = w.batches;
            QolFeaturesTest.api(m, h, "GET", "ground", "mover", form("world", "world", "t", "0,0"));
            now[0] += 11_000;
            r = QolFeaturesTest.api(m, h, "GET", "ground", "mover", form("world", "world", "t", "0,0"));
            check(r.body().contains("\"0,0\":\"iVBOR") && w.batches == before + 1, "an older picture is drawn again");
            w.silent = true;
            check(QolFeaturesTest.api(m, h, "GET", "ground", "mover", form("world", "world", "x", "0", "z", "0", "span", "160")).status() == 503
                    && QolFeaturesTest.api(m, h, "GET", "map", "viewer", form("world", "world")).status() == 200, "a server that does not answer is not the same as nothing loaded");
            w.silent = false;
            check(QolFeaturesTest.api(m, h, "GET", "ground", "viewer", form("world", "world", "x", "3", "z", "3", "stand", "1")).status() == 403, "the height needs the teleport right too");
            check(QolFeaturesTest.api(m, h, "GET", "ground", "mover", form("world", "world", "x", "3", "z", "3", "stand", "1")).body().contains("\"y\":71"), "the height at a spot");
            r = QolFeaturesTest.api(m, h, "GET", "ground", "mover", form("world", "world", "x", "4", "z", "3", "stand", "1"));
            check(r.body().contains("\"found\":false") && r.body().contains("\"loaded\":true") && !r.body().contains("\"y\""), "no place to stand: " + r.body());
            check(QolFeaturesTest.api(m, h, "GET", "ground", "mover", form("world", "world", "x", "900", "z", "3", "stand", "1")).body().contains("\"loaded\":false"), "not loaded");
            check(QolFeaturesTest.api(m, h, "GET", "ground", "mover", form("world", "world", "x", "30000000", "z", "3", "stand", "1")).status() == 400, "outside the world");
            standing();
            teleportTexts();
            check(QolFeaturesTest.api(m, h, "GET", "asset", "viewer", form("f", "../config.yml")).status() == 404
                    && QolFeaturesTest.api(m, h, "GET", "asset", "viewer", form("f", "entities.js")).status() == 200, "only the page's own files");

            // counting needs manage, and changes nothing
            Map<String, String> kill = form("world", "world", "scope", "world", "everything", "1");
            check(QolFeaturesTest.api(m, h, "POST", "plan", "viewer", kill).status() == 403 && QolFeaturesTest.api(m, h, "POST", "run", "viewer", form("plan", "x")).status() == 403
                    && QolFeaturesTest.api(m, h, "POST", "cancel", "viewer", form()).status() == 403, "removing needs manage");
            check(QolFeaturesTest.api(m, h, "POST", "plan", "janitor", form("world", "world", "scope", "world")).status() == 400, "nothing chosen is refused");
            w.answersCount = false;
            check(QolFeaturesTest.api(m, h, "POST", "plan", "janitor", kill).status() == 503, "an incomplete count is never offered for confirmation");
            w.answersCount = true;
            r = QolFeaturesTest.api(m, h, "POST", "plan", "janitor", kill);
            check(r.body().contains("\"count\":65") && r.body().contains("\"kept\":{\"named\":1}") && r.body().contains("\"hostile\":20") && w.alive.size() == 67 && h.audit.isEmpty(), "the plan counts: " + r.body());

            // a plan belongs to its user, runs once and gets old
            String plan = value(r.body(), "plan");
            check(QolFeaturesTest.api(m, h, "POST", "run", "other", form("plan", plan)).status() == 410, "somebody else's plan");
            now[0] += 6 * 60_000L;
            check(QolFeaturesTest.api(m, h, "POST", "run", "janitor", form("plan", plan)).status() == 410, "an old count is not used");
            plan = value(QolFeaturesTest.api(m, h, "POST", "plan", "janitor", form("world", "world", "scope", "area", "x", "0", "z", "0", "radius", "20", "categories", "hostile")).body(), "plan");
            w.alive.values().removeIf(e -> e.type().equals("minecraft:zombie") && w.alive.size() > 66);
            check(QolFeaturesTest.api(m, h, "POST", "run", "janitor", form("plan", plan)).status() == 200, "run");
            String end = finish(m, h);
            check(end.contains("\"state\":\"done\"") && end.contains("\"removed\":19") && end.contains("\"missing\":1") && w.alive.size() == 47, "only the counted ones went: " + end);
            check(h.count("ENTITY_REMOVE_BULK") == 1 && h.audit.stream().anyMatch(a -> a.contains("radius=20") && a.contains("what=hostile") && a.contains("counted=20") && a.contains("removed=19") && a.contains("gone=1")
                    && a.contains("unprotected=none")), "one audit entry with the numbers: " + h.audit);
            check(QolFeaturesTest.api(m, h, "POST", "run", "janitor", form("plan", plan)).status() == 410, "a plan runs once");

            // suggestion: ten cows and Bertha stay
            r = QolFeaturesTest.api(m, h, "GET", "suggest", "janitor", form());
            check(r.body().contains("\"kind\":\"animals\"") && r.body().contains("\"remove\":35") && r.body().contains("\"kept\":{\"named\":1}"), "suggestion: " + r.body());
            String id = r.body().replaceAll("(?s).*\"suggestions\":\\[\\{\"id\":\"([^\"]+)\".*", "$1");
            check(QolFeaturesTest.api(m, h, "POST", "plan-suggestion", "other", form("id", id)).status() == 410, "suggestions belong to the analysis of the user");
            r = QolFeaturesTest.api(m, h, "POST", "plan-suggestion", "janitor", form("id", id, "keep", "10"));
            check(r.body().contains("\"count\":35"), "plan of a suggestion: " + r.body());
            w.perBatch = 5;
            java.util.concurrent.CountDownLatch gate = new java.util.concurrent.CountDownLatch(1);
            w.onBatch = () -> {
                try {
                    gate.await(5, java.util.concurrent.TimeUnit.SECONDS);
                } catch (InterruptedException ex) {
                    Thread.currentThread().interrupt();
                }
            };
            check(QolFeaturesTest.api(m, h, "POST", "run", "janitor", form("plan", value(r.body(), "plan"))).status() == 200, "run the suggestion");
            String second = value(QolFeaturesTest.api(m, h, "POST", "plan", "other", kill).body(), "plan");
            check(QolFeaturesTest.api(m, h, "POST", "run", "other", form("plan", second)).status() == 409, "one run at a time");
            gate.countDown();
            finish(m, h);
            check(w.alive.values().stream().filter(e -> e.type().equals("minecraft:cow")).count() == 11, "ten cows and Bertha are left");
            check(QolFeaturesTest.api(m, h, "POST", "cancel", "janitor", form()).status() == 409, "nothing to cancel");
        } finally {
            h.close();
        }
    }
}
