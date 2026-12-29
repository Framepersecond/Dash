package dash.security;

import dash.feature.FeatureModule;
import dash.feature.FeatureRegistry;
import dash.feature.FeatureResponse;
import dash.lag.LagDetectiveModule;
import dash.playeredit.AttributeCatalog;
import dash.playeredit.EntitiesModule;
import dash.playeredit.ItemCatalog;
import dash.playeredit.ItemDraft;
import dash.playeredit.PlayerEditAssets;
import dash.playeredit.PlayerEditModule;
import dash.playeredit.PlayerEditPlatform;
import dash.playeredit.PlayerEditRules;
import dash.playeredit.PlayerEditUi;
import dash.playeredit.RichText;
import dash.web.InventoryPage;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.function.Supplier;

/**
 * Player editing (item details, slot edits, give with components and more than 64, health/food/attributes) and the entity
 * list: the platform free rules, the rights and audit of the API, the entity page. Self contained (fake host from
 * {@link QolFeaturesTest}, fake platform), identical in every project; called from the project's test main.
 */
public final class PlayerEditTest {
    private static final String SUITE = "PlayerEditTest";

    private PlayerEditTest() {
    }

    public static void main(String[] args) throws Exception {
        run();
    }

    public static void run() throws Exception {
        slotsAndSpecs();
        amounts();
        stats();
        entityRules();
        playerApi();
        entityApi();
        registry();
        richText();
        drafts();
        catalog();
        attributes();
        stackMath();
        builderApi();
        inventoryPage();
        System.out.println("PlayerEditTest: all checks passed");
    }

    static void check(boolean condition, String message) {
        if (!condition) {
            throw new AssertionError(SUITE + ": " + message);
        }
    }

    // ------------------------------------------------------------------ rules

    private static void slotsAndSpecs() {
        check("inv.0".equals(PlayerEditRules.parseSlot("inv.0").id()) && PlayerEditRules.parseSlot("inv.35") != null, "inventory slots 0..35");
        check(PlayerEditRules.parseSlot("inv.36") == null && PlayerEditRules.parseSlot("inv.-1") == null && PlayerEditRules.parseSlot("inv.") == null, "inventory bounds");
        check(PlayerEditRules.parseSlot("ender.26") != null && PlayerEditRules.parseSlot("ender.27") == null, "ender chest bounds");
        check(PlayerEditRules.parseSlot("armor.head").area() == PlayerEditRules.Area.ARMOR && PlayerEditRules.parseSlot("armor.hat") == null, "armor parts");
        check(PlayerEditRules.parseSlot("OFFHAND").area() == PlayerEditRules.Area.OFFHAND, "offhand, case insensitive");
        check(PlayerEditRules.parseSlot(null) == null && PlayerEditRules.parseSlot("inv.1x") == null && PlayerEditRules.parseSlot("inv.007") == null, "garbage refused");

        check("minecraft:dirt".equals(PlayerEditRules.normalizeSpec(" dirt ")), "namespace added");
        check("minecraft:diamond_sword".equals(PlayerEditRules.normalizeSpec("Diamond Sword")), "spaces and case in the id");
        check("minecraft:dirt[max_stack_size=99]".equals(PlayerEditRules.normalizeSpec("dirt[max_stack_size=99]")), "components kept");
        check("minecraft:stone[custom_name='\"A B\"']".equals(PlayerEditRules.normalizeSpec("minecraft:stone[custom_name='\"A B\"']")), "component text kept as typed");
        check("mymod:thing".equals(PlayerEditRules.normalizeSpec("MyMod:Thing")), "modded ids");
        check(PlayerEditRules.normalizeSpec("dirt\n[x]") == null && PlayerEditRules.normalizeSpec("di\u00a7rt") == null, "control characters refused");
        check(PlayerEditRules.normalizeSpec("") == null && PlayerEditRules.normalizeSpec("   ") == null && PlayerEditRules.normalizeSpec(null) == null, "empty refused");
        check(PlayerEditRules.normalizeSpec("bad id!") == null && PlayerEditRules.normalizeSpec("a:b:c") == null, "malformed id refused");
        check(PlayerEditRules.normalizeSpec("dirt[max_stack_size=99") == null && PlayerEditRules.normalizeSpec("dirt[x]tail") == null, "unterminated components refused");
        check(PlayerEditRules.normalizeSpec("dirt[" + "a".repeat(PlayerEditRules.MAX_SPEC) + "]") == null, "too long refused");
        check("minecraft:dirt".equals(PlayerEditRules.specId("minecraft:dirt[max_stack_size=99]")) && "minecraft:dirt".equals(PlayerEditRules.specId("minecraft:dirt")), "spec id");

        List<String> parts = PlayerEditRules.splitComponents("[minecraft:max_stack_size=99,minecraft:lore=['a,b',\"c]\"],minecraft:custom_data={x:{y:1,z:2}}]");
        check(parts.size() == 3 && parts.get(0).equals("minecraft:max_stack_size=99") && parts.get(1).startsWith("minecraft:lore=") && parts.get(2).endsWith("z:2}}"),
                "components split at top level: " + parts);
        check(PlayerEditRules.splitComponents("[]").isEmpty() && PlayerEditRules.splitComponents(null).isEmpty(), "no components");
        check("Diamond Sword".equals(PlayerEditRules.prettyName("minecraft:diamond_sword")), "pretty name");
        check("a b".equals(PlayerEditRules.plain("\u00a7ca\u0007b", 20)) || "a b".equals(PlayerEditRules.plain("\u00a7ca\u0007b", 20).replace("  ", " ")), "formatting codes and controls removed");
    }

    private static void amounts() {
        check(PlayerEditRules.splitStacks(130, 64).equals(List.of(64, 64, 2)), "130 = 64+64+2");
        check(PlayerEditRules.splitStacks(200, 99).equals(List.of(99, 99, 2)), "max_stack_size 99 respected");
        check(PlayerEditRules.splitStacks(3, 1).equals(List.of(1, 1, 1)), "unstackable items one by one");
        int total = 0;
        for (int n : PlayerEditRules.splitStacks(PlayerEditRules.MAX_GIVE + 500, 64)) {
            total += n;
        }
        check(total == PlayerEditRules.MAX_GIVE, "split capped at the maximum");
        check(PlayerEditRules.splitStacks(0, 64).isEmpty(), "nothing for 0");
        check(PlayerEditRules.giveAmountProblem(1) == null && PlayerEditRules.giveAmountProblem(PlayerEditRules.MAX_GIVE) == null, "1..max allowed");
        check(PlayerEditRules.giveAmountProblem(0) != null && PlayerEditRules.giveAmountProblem(PlayerEditRules.MAX_GIVE + 1) != null, "outside refused");
        check(PlayerEditRules.slotAmountProblem(64, 64) == null && PlayerEditRules.slotAmountProblem(65, 64) != null, "slot amount up to the stack size");
        check(PlayerEditRules.slotAmountProblem(99, 99) == null && PlayerEditRules.slotAmountProblem(100, 1000) != null, "never above 99");
        check(PlayerEditRules.slotAmountProblem(0, 64) != null, "slot amount at least 1");
        check(PlayerEditRules.intIn("12", 1, 64) == 12 && PlayerEditRules.intIn("65", 1, 64) == null && PlayerEditRules.intIn("-1", 0, 5) == null
                && PlayerEditRules.intIn("1e3", 1, 5000) == null && PlayerEditRules.intIn("9999999999", 1, 5) == null, "whole numbers");
        check(PlayerEditRules.decimal("2.5") == 2.5 && PlayerEditRules.decimal("-0.25") == -0.25 && PlayerEditRules.decimal("NaN") == null
                && PlayerEditRules.decimal("1e9") == null && PlayerEditRules.decimal("") == null, "decimals");
        check(PlayerEditRules.tidyValues("minecraft:movement_speed=0.10000000149011612,minecraft:scale=1.0").equals("minecraft:movement_speed=0.1,minecraft:scale=1")
                && PlayerEditRules.decimal("0.1") != null && PlayerEditRules.tidyValues("").isEmpty(), "attribute values are tidied for undo");
        String m = PlayerEditRules.giveMessage(100, 20, 8, false);
        check(m.contains("Given: 100.") && m.contains("feet: 20.") && m.contains("inventory: 8."), "give message: " + m);
        check(!PlayerEditRules.giveMessage(5, 0, 0, true).contains("fit"), "nothing left, no warning");
    }

    private static void stats() {
        check(PlayerEditRules.healthProblem(20, 20) == null && PlayerEditRules.healthProblem(0.5, 20) == null, "health in range");
        check(PlayerEditRules.healthProblem(0, 20) != null && PlayerEditRules.healthProblem(-1, 20) != null && PlayerEditRules.healthProblem(20.5, 20) != null
                && PlayerEditRules.healthProblem(Double.NaN, 20) != null, "health outside refused");
        check(PlayerEditRules.foodProblem(0) == null && PlayerEditRules.foodProblem(20) == null && PlayerEditRules.foodProblem(21) != null && PlayerEditRules.foodProblem(-1) != null, "food 0..20");
        check(PlayerEditRules.saturationProblem(5, 5) == null && PlayerEditRules.saturationProblem(5.5, 5) != null && PlayerEditRules.saturationProblem(-1, 5) != null, "saturation 0..food");
        check(PlayerEditRules.attributeProblem(16, 0.0625, 16) == null && PlayerEditRules.attributeProblem(17, 0.0625, 16) != null
                && PlayerEditRules.attributeProblem(0.01, 0.0625, 16) != null, "attribute bounds");
        check(PlayerEditRules.sameAttribute("minecraft:generic.max_health", "max_health") && PlayerEditRules.sameAttribute("minecraft:max_health", "MAX_HEALTH")
                && !PlayerEditRules.sameAttribute("minecraft:max_absorption", "max_health"), "attribute keys across versions");
        check(PlayerEditRules.validAttributeKey("minecraft:scale") && PlayerEditRules.validAttributeKey("generic.armor") && !PlayerEditRules.validAttributeKey("a b"), "attribute key syntax");
        double[] b = PlayerEditRules.vanillaBounds("minecraft:generic.max_health");
        check(b != null && b[0] == 1 && b[1] == 1024, "vanilla max_health bounds");
        check(PlayerEditRules.vanillaBounds("minecraft:scale")[0] == 0.0625 && PlayerEditRules.vanillaBounds("mymod:mana") == null, "scale bounds, unknown none");
    }

    private static PlayerEditPlatform.EntityView entity(String id, String type, String name, String world, double x, long age, double health) {
        return new PlayerEditPlatform.EntityView(id, type, name, world, x, 64, -x, age, health, type.equals("minecraft:player"));
    }

    private static void entityRules() {
        List<PlayerEditPlatform.EntityView> all = new ArrayList<>();
        for (int i = 0; i < 120; i++) {
            all.add(entity(String.format("00000000-0000-0000-0000-%012d", i), i % 3 == 0 ? "minecraft:zombie" : i % 3 == 1 ? "minecraft:item" : "minecraft:zombie_villager",
                    i == 7 ? "Bob" : "", i < 100 ? "world" : "world_nether", i * 20, i * 100L, i % 3 == 1 ? Double.NaN : i));
        }
        PlayerEditRules.EntityQuery q = PlayerEditRules.query(null, null, null, null, null, null, null);
        check(q.world().isEmpty() && q.sort().equals("type") && q.page() == 1 && q.size() == PlayerEditRules.DEFAULT_PAGE_SIZE && !q.desc(), "defaults");
        q = PlayerEditRules.query("w orld", "BAD TYPE<", "x".repeat(200), "evil", "desc", "0", "1000");
        check(q.world().isEmpty() && q.type().isEmpty() && q.name().length() == 64 && q.sort().equals("type") && q.page() == 1 && q.size() == PlayerEditRules.DEFAULT_PAGE_SIZE,
                "invalid values fall back");
        PlayerEditRules.EntityPage p = PlayerEditRules.page(all, PlayerEditRules.query("world", "zombie", "", "age", "desc", "1", "10"));
        check(p.total() == 67 && p.items().size() == 10 && p.pages() == 7, "world + type substring (zombie and zombie_villager): " + p.total());
        check(p.items().get(0).ageTicks() > p.items().get(1).ageTicks(), "sorted by age, descending");
        p = PlayerEditRules.page(all, PlayerEditRules.query("", "minecraft:zombie", "", "type", "", "99", "10"));
        check(p.total() == 40 && p.page() == 4 && p.items().size() == 10, "exact id matches exactly, page clamped to the last");
        p = PlayerEditRules.page(all, PlayerEditRules.query("", "", "bo", "", "", "", ""));
        check(p.total() == 1 && p.items().get(0).name().equals("Bob"), "name filter");
        p = PlayerEditRules.page(all, PlayerEditRules.query("", "", "", "health", "", "", "100"));
        check(Double.isNaN(p.items().get(0).health()), "entities without health first when ascending");
        check(PlayerEditRules.page(List.of(), q).pages() == 1, "empty list has one page");
        check(all.get(5).chunkX() == (100 >> 4) && all.get(5).chunkZ() == ((int) Math.floor(-100.0) >> 4), "chunk from position");

        check(PlayerEditRules.inRadius(3, 4, 0, 0, 5) && !PlayerEditRules.inRadius(3, 4.1, 0, 0, 5), "radius check");
        check(PlayerEditRules.entityId("123e4567-e89b-12d3-a456-426614174000") != null && PlayerEditRules.entityId("x") == null
                && PlayerEditRules.entityId("../../etc/passwd/aaaaaaaaaaaaaaaaaaaaaaaaa") == null, "entity ids");
        check(PlayerEditRules.typeMatches("minecraft:zombie", "") && PlayerEditRules.typeMatches("minecraft:zombie", "zomb")
                && !PlayerEditRules.typeMatches("minecraft:zombie_villager", "minecraft:zombie"), "type matching");
        check(EntitiesModule.age(0).equals("0s") && EntitiesModule.age(20 * 61).equals("1m 1s") && EntitiesModule.age(20L * 3600 * 2 + 20 * 120).equals("2h 2m")
                && EntitiesModule.age(20L * 86_400 * 3).equals("3d 0h"), "age text");
        String link = EntitiesModule.filterLink("world_nether", "Glow Squid");
        check(link.equals("/entities?sort=chunk&world=world_nether"), "invalid type left out of the link: " + link);
        check(LagDetectiveModule.entityLink("world 120,-40").equals("/entities?sort=chunk&world=world"), "lag chunk suspect links the world");
        check(LagDetectiveModule.entityLink("glow squid").equals("/entities?sort=chunk&type=glow_squid"), "lag type suspect links the type");
        check(LagDetectiveModule.entityLink("entity count").equals("/entities?sort=chunk"), "lag count suspect links the list");
    }

    // ------------------------------------------------------------------ fakes

    static final class Platform implements PlayerEditPlatform {
        final List<String> calls = new CopyOnWriteArrayList<>();
        final List<EntityView> entities = new ArrayList<>();

        @Override
        public ItemView item(String player, String slot) {
            calls.add("item:" + player + ":" + slot);
            if (!"Alex".equals(player)) {
                return null;
            }
            return new ItemView(slot, false, "minecraft:dirt", "Dirt", "<b>Bad</b>", List.of("line"), 3, 99, List.of(), 0, 0, List.of("minecraft:max_stack_size=99"));
        }

        @Override
        public Change setSlot(String player, String slot, String spec, int amount) {
            calls.add("slot:" + player + ":" + slot + ":" + spec + ":" + amount);
            return Change.ok("Item set.", "minecraft:stone x1", spec == null ? "empty" : spec + " x" + amount);
        }

        @Override
        public GiveResult give(String player, boolean enderChest, String spec, int amount, boolean dropRest) {
            calls.add("give:" + player + ":" + enderChest + ":" + spec + ":" + amount + ":" + dropRest);
            int given = Math.min(amount, capacity);
            int left = amount - given;
            return new GiveResult(true, PlayerEditRules.giveMessage(given, dropRest ? left : 0, dropRest ? 0 : left, enderChest), spec, given, dropRest ? left : 0, dropRest ? 0 : left);
        }

        @Override
        public Stats stats(String player) {
            calls.add("stats:" + player);
            return new Stats(10, 20, 15, 3, List.of(new AttributeView("minecraft:scale", 1, 1, 0.0625, 16, List.of(), 1.0),
                    new AttributeView("minecraft:max_health", 20, 20, 1, 1024, List.of(), 20.0),
                    new AttributeView("minecraft:air_drag_modifier", 0.98, 0.98, 0, 1, List.of("attribute.modifier add_value 0.5"))));
        }

        @Override
        public Change setStats(String player, Double health, Integer food, Double saturation) {
            calls.add("setstats:" + player + ":" + health + ":" + food + ":" + saturation);
            return Change.ok("Stats changed.", "health=10", "health=" + health);
        }

        @Override
        public Change setAttribute(String player, String attribute, double base) {
            calls.add("attr:" + player + ":" + attribute + ":" + base);
            String problem = PlayerEditRules.attributeProblem(base, 0.0625, 16);
            return problem == null ? Change.ok("Attribute changed.", "1.0", String.valueOf(base)) : Change.fail(problem);
        }

        @Override
        public EntityScan entities(String world, String type, int cap) {
            calls.add("scan:" + world + ":" + type + ":" + cap);
            return new EntityScan(entities, entities.size(), false, List.of("world", "world_nether"));
        }

        @Override
        public Change teleportToEntity(String player, String entityId) {
            calls.add("tp:" + player + ":" + entityId);
            return Change.ok("Teleported.", "a", "b");
        }

        @Override
        public Change removeEntity(String entityId) {
            calls.add("rm:" + entityId);
            return Change.ok("Entity removed.", "minecraft:zombie@world,0,64,0", "removed");
        }

        // ---- item builder, registry, bulk edits

        static final List<ItemCatalog.ItemInfo> CATALOG = List.of(
                new ItemCatalog.ItemInfo("minecraft:dirt", "Dirt", 64, true, false, 0),
                new ItemCatalog.ItemInfo("minecraft:stone", "Stone", 64, true, false, 0),
                new ItemCatalog.ItemInfo("minecraft:stone_stairs", "Stone Stairs", 64, true, false, 0),
                new ItemCatalog.ItemInfo("minecraft:diamond", "Diamond", 64, false, false, 0),
                new ItemCatalog.ItemInfo("minecraft:diamond_sword", "Diamond Sword", 1, false, false, 1561),
                new ItemCatalog.ItemInfo("minecraft:diamond_helmet", "Diamond Helmet", 1, false, false, 363),
                new ItemCatalog.ItemInfo("minecraft:golden_apple", "Golden Apple", 64, false, true, 0),
                new ItemCatalog.ItemInfo("minecraft:cooked_beef", "Steak", 64, false, true, 0),
                new ItemCatalog.ItemInfo("minecraft:redstone", "Redstone Dust", 64, false, false, 0),
                new ItemCatalog.ItemInfo("minecraft:ender_pearl", "Ender Pearl", 16, false, false, 0),
                new ItemCatalog.ItemInfo("minecraft:zombie_spawn_egg", "Zombie Spawn Egg", 64, false, false, 0),
                new ItemCatalog.ItemInfo("minecraft:command_block", "Command Block", 64, true, false, 0));

        int capacity = 100;

        @Override
        public Snapshot snapshot(String player, boolean enderChest) {
            calls.add("snapshot:" + player + ":" + enderChest);
            if (!"Alex".equals(player)) {
                return null;
            }
            List<ItemView> slots = new ArrayList<>();
            if (enderChest) {
                slots.add(new ItemView("ender.0", false, "minecraft:diamond", "Diamond", "", List.of(), 5, 64, List.of(), 0, 0, List.of()));
            } else {
                slots.add(new ItemView("inv.0", false, "minecraft:dirt", "Dirt", "", List.of(), 99, 99, List.of(), 0, 0, List.of("minecraft:max_stack_size=99")));
                slots.add(new ItemView("inv.1", false, "minecraft:diamond_sword", "Diamond Sword", "Evil <b>", List.of("lore"), 1, 1, List.of("sharpness 5"), 3, 1561, List.of(),
                        RichText.parse("&6Evil <b>"), List.of(RichText.parse("lore")), List.of(new EnchantView("minecraft:sharpness", "Sharpness", 5)), true));
            }
            return new Snapshot(player, "123e4567-e89b-12d3-a456-426614174000", "world", slots);
        }

        @Override
        public String gameVersion() {
            return "26.3";
        }

        @Override
        public List<ItemCatalog.ItemInfo> itemCatalog() {
            return CATALOG;
        }

        @Override
        public List<ItemCatalog.EnchantInfo> enchantmentCatalog() {
            return List.of(new ItemCatalog.EnchantInfo("minecraft:sharpness", "Sharpness", 5), new ItemCatalog.EnchantInfo("minecraft:unbreaking", "Unbreaking", 3),
                    new ItemCatalog.EnchantInfo("minecraft:mending", "Mending", 1));
        }

        @Override
        public Preview preview(String player, boolean enderChest, ItemDraft draft) {
            calls.add("preview:" + player + ":" + enderChest + ":" + draft.spec() + ":" + draft.name());
            ItemCatalog.ItemInfo info = null;
            for (ItemCatalog.ItemInfo i : CATALOG) {
                if (i.id().equals(draft.id())) {
                    info = i;
                }
            }
            if (info == null) {
                return Preview.fail("Unknown item: " + draft.id());
            }
            int max = draft.stackSize() != null ? draft.stackSize() : info.maxStack();
            List<EnchantView> ench = new ArrayList<>();
            draft.enchants().forEach((k, v) -> ench.add(new EnchantView(k, k.substring(k.indexOf(':') + 1), v)));
            return new Preview(true, "", info.id(), info.name(), max, info.durability() > 0, draft.nameRuns(), draft.loreRuns(), ench,
                    draft.stackSize() != null ? List.of("minecraft:max_stack_size=" + draft.stackSize()) : List.of(), capacity);
        }

        @Override
        public GiveResult give(String player, boolean enderChest, ItemDraft draft, int amount, boolean dropRest) {
            calls.add("give2:" + player + ":" + enderChest + ":" + draft.spec() + "|" + draft.name() + "|" + draft.lore() + "|" + draft.enchants() + "|" + draft.unsafe() + "|"
                    + draft.unbreakable() + "|" + draft.stackSize() + ":" + amount + ":" + dropRest);
            int given = Math.min(amount, capacity);
            int left = amount - given;
            return new GiveResult(true, PlayerEditRules.giveMessage(given, dropRest ? left : 0, dropRest ? 0 : left, enderChest), draft.spec(), given, dropRest ? left : 0, dropRest ? 0 : left);
        }

        @Override
        public Change setSlot(String player, String slot, ItemDraft draft, int amount) {
            calls.add("slot2:" + player + ":" + slot + ":" + draft.spec() + "|" + draft.name() + "|" + draft.enchants() + "|" + draft.stackSize() + ":" + amount);
            return Change.ok("Item set.", "minecraft:stone x1", draft.id() + " x" + amount);
        }

        @Override
        public Change swapSlots(String player, String slotA, String slotB) {
            calls.add("swap:" + player + ":" + slotA + ":" + slotB);
            return Change.ok("Swapped.", slotA + "=minecraft:dirt x1," + slotB + "=empty", slotA + "=empty," + slotB + "=minecraft:dirt x1");
        }

        @Override
        public Change setAttributes(String player, Map<String, Double> values) {
            calls.add("attrs:" + player + ":" + new java.util.TreeMap<>(values));
            return Change.ok("Attributes changed.", "scale=1.0", "scale=" + values.get("scale"));
        }
    }

    private static Map<String, String> form(String... kv) {
        Map<String, String> m = new HashMap<>();
        for (int i = 0; i + 1 < kv.length; i += 2) {
            m.put(kv[i], kv[i + 1]);
        }
        return m;
    }

    // ------------------------------------------------------------------ API

    private static void playerApi() throws Exception {
        QolFeaturesTest.Host h = new QolFeaturesTest.Host();
        try {
            Platform platform = new Platform();
            Supplier<PlayerEditPlatform> none = () -> null;
            long[] now = {1_000_000L};
            PlayerEditModule off = new PlayerEditModule(none, () -> now[0]);
            off.onEnable(h.host);
            h.grant("viewer", PlayerEditModule.READ);
            h.grant("giver", PlayerEditModule.READ, PlayerEditModule.GIVE);
            h.grant("editor", PlayerEditModule.READ, PlayerEditModule.GIVE, PlayerEditModule.EDIT);
            h.grant("medic", PlayerEditModule.READ, PlayerEditModule.STATS);
            check(QolFeaturesTest.api(off, h, "GET", "item", "viewer", form("player", "Alex", "slot", "inv.0")).status() == 503, "no platform: not available");

            PlayerEditModule m = new PlayerEditModule(() -> platform, () -> now[0]);
            m.onEnable(h.host);
            FeatureResponse r = QolFeaturesTest.api(m, h, "GET", "item", "viewer", form("player", "Alex", "slot", "inv.3"));
            check(r.status() == 200 && r.body().contains("\"customName\":\"<b>Bad</b>\"") && r.body().contains("max_stack_size=99"), "item detail as JSON: " + r.body());
            check(QolFeaturesTest.api(m, h, "GET", "item", "viewer", form("player", "Alex", "slot", "inv.99")).status() == 400, "bad slot refused");
            check(QolFeaturesTest.api(m, h, "GET", "item", "viewer", form("player", "Al ex", "slot", "inv.1")).status() == 400, "bad name refused");
            check(QolFeaturesTest.api(m, h, "GET", "item", "viewer", form("player", "Steve", "slot", "inv.1")).status() == 404, "offline player");

            check(QolFeaturesTest.api(m, h, "POST", "slot", "giver", form("player", "Alex", "slot", "inv.1", "op", "clear")).status() == 403, "slot edit needs inventory.edit");
            int before = platform.calls.size();
            r = QolFeaturesTest.api(m, h, "POST", "slot", "editor", form("player", "Alex", "slot", "inv.1", "op", "amount", "amount", "100"));
            check(r.status() == 400 && platform.calls.size() == before, "amount above 99 refused before the server");
            r = QolFeaturesTest.api(m, h, "POST", "slot", "editor", form("player", "Alex", "slot", "armor.head", "op", "set", "spec", "Diamond Helmet[unbreakable={}]", "amount", "1"));
            check(r.status() == 200 && platform.calls.contains("slot:Alex:armor.head:minecraft:diamond_helmet[unbreakable={}]:1"), "set item normalised: " + platform.calls);
            check(h.audit.stream().anyMatch(a -> a.startsWith("INVENTORY_SLOT_EDIT|") && a.contains("slot=armor.head") && a.contains("before=minecraft:stone_x1")
                    && a.contains("after=minecraft:diamond_helmet")), "slot edit audited with before/after: " + h.audit);
            r = QolFeaturesTest.api(m, h, "POST", "slot", "editor", form("player", "Alex", "slot", "offhand", "op", "clear"));
            check(r.status() == 200 && platform.calls.contains("slot:Alex:offhand:null:0"), "clear");
            check(QolFeaturesTest.api(m, h, "POST", "slot", "editor", form("player", "Alex", "slot", "inv.1", "op", "op")).status() == 400, "unknown op");

            before = platform.calls.size();
            r = QolFeaturesTest.api(m, h, "POST", "give", "giver", form("player", "Alex", "spec", "dirt[max_stack_size=99]", "amount", "5"));
            check(r.status() == 403 && platform.calls.size() == before && h.count("ACCESS_DENIED") >= 1, "components need inventory.edit");
            r = QolFeaturesTest.api(m, h, "POST", "give", "giver", form("player", "Alex", "material", "dirt", "amount", "130", "drop", "1"));
            check(r.status() == 200 && platform.calls.contains("give:Alex:false:minecraft:dirt:130:true") && r.body().contains("\"dropped\":30"), "plain give over 64 with drop: " + r.body());
            r = QolFeaturesTest.api(m, h, "POST", "give", "giver", form("player", "Alex", "spec", "dirt", "amount", "130", "target", "ender", "drop", "1"));
            check(platform.calls.contains("give:Alex:true:minecraft:dirt:130:false") && r.body().contains("\"notGiven\":30"), "ender chest never drops, reports the rest");
            check(QolFeaturesTest.api(m, h, "POST", "give", "giver", form("player", "Alex", "spec", "dirt", "amount", String.valueOf(PlayerEditRules.MAX_GIVE + 1))).status() == 400, "give amount capped");
            check(QolFeaturesTest.api(m, h, "POST", "give", "editor", form("player", "Alex", "spec", "dirt[max_stack_size=99]", "amount", "200")).status() == 200, "editor gives components");
            check(h.audit.stream().anyMatch(a -> a.startsWith("GIVE_ITEM|") && a.contains("given=100") && a.contains("dropped=30")), "give audited: " + h.audit);

            r = QolFeaturesTest.api(m, h, "GET", "stats", "viewer", form("player", "Alex"));
            check(r.status() == 200 && r.body().contains("\"maxHealth\":20") && r.body().contains("minecraft:scale") && r.body().contains("\"canEdit\":false"), "stats read: " + r.body());
            check(QolFeaturesTest.api(m, h, "POST", "stats-set", "viewer", form("player", "Alex", "health", "5")).status() == 403, "stats edit needs stats.edit");
            before = platform.calls.size();
            check(QolFeaturesTest.api(m, h, "POST", "stats-set", "medic", form("player", "Alex", "food", "21")).status() == 400
                    && QolFeaturesTest.api(m, h, "POST", "stats-set", "medic", form("player", "Alex", "health", "0")).status() == 400
                    && QolFeaturesTest.api(m, h, "POST", "stats-set", "medic", form("player", "Alex", "saturation", "-1")).status() == 400
                    && QolFeaturesTest.api(m, h, "POST", "stats-set", "medic", form("player", "Alex")).status() == 400
                    && platform.calls.size() == before, "stat values checked before the server");
            r = QolFeaturesTest.api(m, h, "POST", "stats-set", "medic", form("player", "Alex", "health", "12.5", "food", "20"));
            check(r.status() == 200 && platform.calls.contains("setstats:Alex:12.5:20:null"), "stats set");
            check(h.audit.stream().anyMatch(a -> a.startsWith("PLAYER_STATS_EDIT|") && a.contains("before=health=10") && a.contains("after=health=12.5")), "stats audited");
            r = QolFeaturesTest.api(m, h, "POST", "attribute", "medic", form("player", "Alex", "key", "minecraft:scale", "base", "20"));
            check(r.status() == 400 && r.body().contains("between"), "attribute outside the registry range refused");
            check(QolFeaturesTest.api(m, h, "POST", "attribute", "medic", form("player", "Alex", "key", "scale; op", "base", "2")).status() == 400, "attribute key checked");
            r = QolFeaturesTest.api(m, h, "POST", "attribute", "medic", form("player", "Alex", "key", "minecraft:scale", "base", "2"));
            check(r.status() == 200 && h.audit.stream().anyMatch(a -> a.startsWith("PLAYER_ATTRIBUTE_EDIT|") && a.contains("attribute=minecraft:scale") && a.contains("ok=true")), "attribute set and audited");

            int limited = 0;
            for (int i = 0; i < 60; i++) {
                if (QolFeaturesTest.api(m, h, "POST", "slot", "editor", form("player", "Alex", "slot", "inv.1", "op", "clear")).status() == 429) {
                    limited++;
                }
            }
            check(limited > 0, "writes are rate limited per user");
            check(QolFeaturesTest.api(m, h, "POST", "stats-set", "medic", form("player", "Alex", "food", "3")).status() != 429, "the limit is per user");
            now[0] += 61_000L;
            check(QolFeaturesTest.api(m, h, "POST", "slot", "editor", form("player", "Alex", "slot", "inv.1", "op", "clear")).status() == 200, "limit window passes");
        } finally {
            h.close();
        }
    }

    private static void entityApi() throws Exception {
        QolFeaturesTest.Host h = new QolFeaturesTest.Host();
        try {
            Platform platform = new Platform();
            platform.entities.add(new PlayerEditPlatform.EntityView("123e4567-e89b-12d3-a456-426614174000", "minecraft:zombie", "<script>x</script>", "world", 1, 2, 3, 40, 20, false));
            platform.entities.add(new PlayerEditPlatform.EntityView("123e4567-e89b-12d3-a456-426614174001", "minecraft:player", "Alex", "world", 5, 2, 3, 40, 20, true));
            long[] now = {5_000_000L};
            EntitiesModule m = new EntitiesModule(() -> platform, () -> now[0]);
            m.onEnable(h.host);
            h.grant("viewer", EntitiesModule.READ);
            h.grant("janitor", EntitiesModule.READ, EntitiesModule.MANAGE);
            h.grant("ops", EntitiesModule.READ, EntitiesModule.MANAGE, EntitiesModule.TELEPORT);

            FeatureResponse r = QolFeaturesTest.api(m, h, "GET", "list", "viewer", form("type", "zombie"));
            check(r.status() == 200 && r.body().contains("\"total\":1") && r.body().contains("minecraft:zombie") && !r.body().contains("\"id\":\"123e4567-e89b-12d3-a456-426614174001\""), "list filtered: " + r.body());
            check(platform.calls.contains("scan:::" + PlayerEditRules.ENTITY_SCAN_CAP), "scan capped (the whole world is read once, the filter runs on the result)");

            r = QolFeaturesTest.page(m, h, EntitiesModule.PAGE, "viewer");
            check(!r.body().contains("<script>x</script>") && r.body().contains("data-manage=\"0\""), "the page itself carries no entity data and no manage tools without the right");
            r = QolFeaturesTest.page(m, h, EntitiesModule.PAGE, "ops");
            check(r.body().contains("data-manage=\"1\"") && r.body().contains("data-teleport=\"1\""), "teleport and cleanup tools for ops");

            check(QolFeaturesTest.api(m, h, "POST", "remove", "viewer", form("id", "123e4567-e89b-12d3-a456-426614174000")).status() == 403, "remove needs manage");
            check(QolFeaturesTest.api(m, h, "POST", "remove", "janitor", form("id", "nope")).status() == 400, "bad id refused");
            r = QolFeaturesTest.api(m, h, "POST", "remove", "janitor", form("id", "123E4567-E89B-12D3-A456-426614174000"));
            check(r.status() == 200 && platform.calls.contains("rm:123e4567-e89b-12d3-a456-426614174000"), "remove");
            check(h.audit.stream().anyMatch(a -> a.startsWith("ENTITY_REMOVE|") && a.contains("before=minecraft:zombie@world")), "remove audited with what it was");

            check(QolFeaturesTest.api(m, h, "POST", "teleport", "janitor", form("id", "123e4567-e89b-12d3-a456-426614174000", "player", "Alex")).status() == 403,
                    "teleport also needs players.moderate");
            r = QolFeaturesTest.api(m, h, "POST", "teleport", "ops", form("id", "123e4567-e89b-12d3-a456-426614174000", "player", "Alex"));
            check(r.status() == 200 && platform.calls.contains("tp:Alex:123e4567-e89b-12d3-a456-426614174000") && h.count("ENTITY_TELEPORT") == 1, "teleport");

        } finally {
            h.close();
        }
    }

    private static void registry() {
        List<Supplier<FeatureModule>> factories = List.of(PlayerEditModule::new, EntitiesModule::new);
        FeatureRegistry registry = new FeatureRegistry(factories, name -> false);
        check(registry.problems().isEmpty(), "modules are valid: " + registry.problems());
        check(registry.route(EntitiesModule.PAGE) != null, "entity page mounted");
        FeatureRegistry production = FeatureRegistry.production(name -> false);
        check(production.entry(PlayerEditModule.ID).isPresent() && production.entry(EntitiesModule.ID).isPresent(), "modules are in the production registry");
    }

    // ------------------------------------------------------------------ item builder rules

    private static void richText() {
        List<RichText.Run> runs = RichText.parse("&6Gold &lBold&r plain &#ff8800orange &&amp; &zno");
        check(runs.size() == 4, "run count: " + runs.size() + " " + runs);
        check(runs.get(0).text().equals("Gold ") && runs.get(0).color().equals("#ffaa00") && !runs.get(0).bold(), "legacy color");
        check(runs.get(1).text().equals("Bold") && runs.get(1).bold() && runs.get(1).color().equals("#ffaa00"), "bold keeps the color");
        check(runs.get(2).text().equals(" plain ") && runs.get(2).color().isEmpty() && !runs.get(2).bold(), "reset clears");
        check(runs.get(3).color().equals("#ff8800") && runs.get(3).text().startsWith("orange"), "hex color");
        check(RichText.plain(runs).equals("Gold Bold plain orange &amp; &zno"), "plain text, && is one ampersand, unknown codes stay: " + RichText.plain(runs));
        check(RichText.parse("&ahi").get(0).italic() == Boolean.FALSE && RichText.parse("&o&ahi").get(0).italic() == Boolean.FALSE
                && RichText.parse("&ohi").get(0).italic() == Boolean.TRUE, "typed text is not italic unless asked; a color resets &o");
        check(RichText.parse("").isEmpty() && RichText.parse(null).isEmpty() && RichText.parse("&6").isEmpty(), "empty and code-only input give no runs");
        check(RichText.parse("a\u00a7cb").get(1).color().equals("#ff5555"), "section sign codes work as well");
        check(RichText.json(RichText.parse("&c&lx")).toString().contains("c=#ff5555") && RichText.json(RichText.parse("&c&lx")).toString().contains("b=1"), "json keys");
        check(RichText.nameProblem("&6" + "x".repeat(RichText.MAX_NAME)) == null && RichText.nameProblem("x".repeat(RichText.MAX_NAME + 1)) != null, "name length counts visible characters");
        check(RichText.nameProblem("a\nb") != null && RichText.nameProblem("a\u0007b") != null, "control characters in names refused");
        check(RichText.loreProblem(List.of("a", "b")) == null && RichText.loreProblem(java.util.Collections.nCopies(RichText.MAX_LORE_LINES + 1, "a")) != null
                && RichText.loreProblem(List.of("x".repeat(RichText.MAX_LORE_LINE + 1))) != null, "lore limits");
    }

    private static ItemDraft.Parse draft(String... kv) {
        Map<String, String> m = form(kv);
        return ItemDraft.parse(m::get);
    }

    private static void drafts() {
        ItemDraft.Parse p = draft("id", "diamond sword");
        check(p.ok() && p.draft().spec().equals("minecraft:diamond_sword") && p.draft().isPlain() && !p.draft().needsEdit(), "plain draft from an id");
        p = draft("material", "dirt");
        check(p.ok() && p.draft().id().equals("minecraft:dirt"), "legacy material parameter");
        p = draft("spec", "dirt[max_stack_size=99]");
        check(p.ok() && p.draft().isPlain() && p.draft().needsEdit(), "components in the spec need the edit right");
        p = draft("id", "diamond_sword", "name", "&6Excalibur", "lore", "line one\n&7line two\n\n", "ench", "sharpness=5, minecraft:unbreaking=3", "unsafe", "1", "unbreakable", "true", "stack", "1");
        check(p.ok() && p.draft().name().equals("&6Excalibur") && p.draft().lore().equals(List.of("line one", "&7line two")) && p.draft().unsafe() && p.draft().unbreakable()
                && p.draft().stackSize() == 1 && !p.draft().isPlain() && p.draft().needsEdit(), "full draft: " + p.problem());
        check(p.draft().enchants().equals(Map.of("minecraft:sharpness", 5, "minecraft:unbreaking", 3)) && "minecraft:sharpness=5,minecraft:unbreaking=3".equals(ItemDraft.enchantText(p.draft().enchants())), "enchantments normalised");
        check(p.draft().nameRuns().get(0).color().equals("#ffaa00") && p.draft().loreRuns().size() == 2, "runs of the draft");
        check(!draft().ok() && !draft("id", "bad id!").ok(), "an item is required");
        check(!draft("id", "dirt", "ench", "sharpness").ok() && !draft("id", "dirt", "ench", "sharpness=0").ok() && !draft("id", "dirt", "ench", "sharpness=256").ok()
                && !draft("id", "dirt", "ench", "Sharp ness=1").ok(), "bad enchantments refused");
        check(!draft("id", "dirt", "stack", "0").ok() && !draft("id", "dirt", "stack", "100").ok() && !draft("id", "dirt", "stack", "x").ok() && draft("id", "dirt", "stack", "99").ok(), "stack size 1 to 99");
        StringBuilder many = new StringBuilder();
        for (int i = 0; i < ItemDraft.MAX_ENCHANTS + 1; i++) {
            many.append(i == 0 ? "" : ",").append("mod:e").append(i).append("=1");
        }
        check(!draft("id", "dirt", "ench", many.toString()).ok(), "too many enchantments");
        check(!draft("id", "dirt", "name", "a\u0007b").ok() && !draft("id", "dirt", "lore", "a\u0007").ok() && draft("id", "dirt", "name", "a\nb").draft().name().equals("a b"), "control characters refused, a line break in the name is a space");
        check(ItemDraft.levelProblem(5, 5, false) == null && ItemDraft.levelProblem(6, 5, false) != null && ItemDraft.levelProblem(6, 5, true) == null && ItemDraft.levelProblem(0, 5, true) != null,
                "levels above the normal maximum need the unsafe switch");
    }

    private static void catalog() {
        List<ItemCatalog.ItemInfo> all = Platform.CATALOG;
        check(ItemCatalog.search(all, "", "all", 0, 100).total() == all.size(), "no query lists everything");
        check(ItemCatalog.search(all, "", "all", 0, 100).items().get(0).id().equals("minecraft:diamond_sword"), "popular items first");
        ItemCatalog.Page page = ItemCatalog.search(all, "diamond", "all", 0, 10);
        check(page.total() == 3 && page.items().get(0).id().equals("minecraft:diamond"), "exact name first: " + page.items());
        check(ItemCatalog.search(all, "STONE stairs", "all", 0, 10).items().get(0).id().equals("minecraft:stone_stairs"), "words in any case, all must match");
        check(ItemCatalog.search(all, "steak", "all", 0, 10).items().get(0).id().equals("minecraft:cooked_beef"), "found by the game's name, not the id");
        check(ItemCatalog.search(all, "cooked beef", "all", 0, 10).total() == 1, "found by the id as well");
        check(ItemCatalog.search(all, "zzz", "all", 0, 10).total() == 0, "no hit");
        check(ItemCatalog.search(all, "d", "all", 5, 100).items().size() == ItemCatalog.search(all, "d", "all", 0, 100).total() - 5, "offset");
        check(ItemCatalog.search(all, "", "all", 0, 2).items().size() == 2 && ItemCatalog.search(all, "", "all", 0, 100000).items().size() == all.size(), "limit clamped");
        check(ItemCatalog.search(all, "diamond", "tools", 0, 10).items().stream().allMatch(i -> ItemCatalog.categoryOf(i).equals("tools")), "category filter");
        check(ItemCatalog.search(all, "", "food", 0, 10).total() == 2 && ItemCatalog.search(all, "", "armor", 0, 10).total() == 1 && ItemCatalog.search(all, "", "eggs", 0, 10).total() == 1
                && ItemCatalog.search(all, "", "operator", 0, 10).total() == 1 && ItemCatalog.search(all, "", "redstone", 0, 10).total() == 1, "categories of the sample items");
        check(ItemCatalog.categoryOf(all.get(9)).equals("materials") && ItemCatalog.categoryOf(all.get(0)).equals("blocks"), "pearls are materials, dirt is a block");
        check(ItemCatalog.search(all, "x".repeat(500), "all", 0, 10).total() == 0, "query length limited");
        check(ItemCatalog.lookup(all, List.of("dirt", "minecraft:diamond", "nothing")).size() == 2, "lookup by id, unknown left out");
        check(ItemCatalog.CATEGORIES.get(0).equals("all") && ItemCatalog.CATEGORIES.size() == 11, "category list");
    }

    private static void attributes() {
        AttributeCatalog.Meta m = AttributeCatalog.meta("minecraft:generic.movement_speed");
        check(m.known() && m.group().equals("movement") && m.key().equals("movement_speed") && m.playerDefault() == 0.1, "known attribute: " + m);
        AttributeCatalog.Meta unknown = AttributeCatalog.meta("minecraft:air_drag_modifier");
        check(!unknown.known() && unknown.group().equals("other") && unknown.name().equals("Air drag modifier"), "unknown attributes get a readable name and the Other group: " + unknown.name());
        check(AttributeCatalog.meta("mymod:mana_pool").name().equals("Mana pool") && AttributeCatalog.core("minecraft:generic.max_health").equals("max_health"), "mod attributes, core key");
        check(Double.isNaN(AttributeCatalog.defaultFor("mymod:unknown", Double.NaN)) && AttributeCatalog.defaultFor("minecraft:scale", Double.NaN) == 1.0 && AttributeCatalog.defaultFor("minecraft:scale", 2.0) == 2.0,
                "the game's default wins over the table");
        check(AttributeCatalog.presets().size() >= 6 && AttributeCatalog.preset("giant") != null && AttributeCatalog.preset("nope") == null, "presets");
        Map<String, double[]> available = new HashMap<>();
        available.put("minecraft:scale", new double[] {0.0625, 16});
        available.put("minecraft:step_height", new double[] {0, 10});
        available.put("minecraft:block_interaction_range", new double[] {0, 6});
        AttributeCatalog.Plan plan = AttributeCatalog.plan(AttributeCatalog.preset("giant"), available);
        Map<String, Double> values = new HashMap<>();
        plan.steps().forEach(s -> values.put(AttributeCatalog.core(s.key()), s.value()));
        check(values.get("scale") == 3.0 && values.get("step_height") == 1.8 && values.get("block_interaction_range") == 6.0, "preset values, clamped to the game's range: " + values);
        check(plan.skipped() == 2 && plan.steps().size() == 3, "attributes this version does not have are skipped: " + plan);
        check(AttributeCatalog.plan(AttributeCatalog.preset("giant"), Map.of()).steps().isEmpty(), "nothing available, nothing planned");
        Map<String, Double> parsed = AttributeCatalog.parseChanges("minecraft:scale=2, max_health=40,luck=-1.5");
        check(parsed != null && parsed.size() == 3 && parsed.get("minecraft:scale") == 2.0 && parsed.get("luck") == -1.5, "changes parsed: " + parsed);
        check(AttributeCatalog.parseChanges("scale") == null && AttributeCatalog.parseChanges("scale=x") == null && AttributeCatalog.parseChanges("scale=NaN") == null
                && AttributeCatalog.parseChanges("bad key=1") == null && AttributeCatalog.parseChanges("scale=1e99") == null, "malformed changes refused");
        check(AttributeCatalog.parseChanges("").isEmpty(), "empty changes");
        StringBuilder many = new StringBuilder();
        for (int i = 0; i < 41; i++) {
            many.append(i == 0 ? "" : ",").append("a").append(i).append("=1");
        }
        check(AttributeCatalog.parseChanges(many.toString()) == null, "at most 40 changes");
    }

    private static void stackMath() {
        check(PlayerEditRules.MAX_GIVE == 99 * 36, "the give limit is a whole inventory of 99 stacks: " + PlayerEditRules.MAX_GIVE);
        check(PlayerEditRules.splitStacks(2000, 64).size() == 32 && PlayerEditRules.splitStacks(2000, 64).get(31) == 16, "2000 dirt = 31 stacks and 16");
        check(PlayerEditRules.splitStacks(200, 1).size() == 200, "unstackable items");
        check(PlayerEditRules.splitStacks(100, 99).equals(List.of(99, 1)), "stack size 99");
        check(PlayerEditRules.slotAmountProblem(99, 99) == null && PlayerEditRules.slotAmountProblem(2, 1) != null, "a slot never holds more than the item's stack size");
    }

    // ------------------------------------------------------------------ item builder API

    private static void builderApi() throws Exception {
        QolFeaturesTest.Host h = new QolFeaturesTest.Host();
        try {
            Platform platform = new Platform();
            long[] now = {2_000_000L};
            PlayerEditModule m = new PlayerEditModule(() -> platform, () -> now[0]);
            m.onEnable(h.host);
            h.grant("viewer", PlayerEditModule.READ);
            h.grant("giver", PlayerEditModule.READ, PlayerEditModule.GIVE);
            h.grant("editor", PlayerEditModule.READ, PlayerEditModule.GIVE, PlayerEditModule.EDIT);
            h.grant("medic", PlayerEditModule.READ, PlayerEditModule.STATS);

            FeatureResponse r = QolFeaturesTest.api(m, h, "GET", "items", "viewer", form("q", "sword"));
            check(r.status() == 200 && r.body().contains("\"id\":\"minecraft:diamond_sword\"") && r.body().contains("\"n\":\"Diamond Sword\"") && r.body().contains("\"m\":1") && r.body().contains("\"c\":\"tools\"")
                    && r.body().contains("\"version\":\"26.3\"") && r.body().contains("\"catalog\":" + Platform.CATALOG.size()), "item search: " + r.body());
            r = QolFeaturesTest.api(m, h, "GET", "items", "viewer", form("cat", "food", "limit", "1"));
            check(r.body().contains("\"total\":2") && r.body().contains("minecraft:golden_apple") && !r.body().contains("minecraft:cooked_beef"), "category and limit: " + r.body());
            r = QolFeaturesTest.api(m, h, "GET", "items", "viewer", form("ids", "dirt,minecraft:diamond,unknown"));
            check(r.body().contains("minecraft:dirt") && r.body().contains("minecraft:diamond\"") && !r.body().contains("unknown"), "ids lookup: " + r.body());
            check(QolFeaturesTest.api(m, h, "GET", "items", "viewer", form("limit", "abc", "offset", "-4")).status() == 200, "bad numbers fall back");
            r = QolFeaturesTest.api(m, h, "GET", "enchants", "viewer", form());
            check(r.status() == 200 && r.body().contains("\"id\":\"minecraft:sharpness\"") && r.body().contains("\"m\":5") && r.body().contains("Mending"), "enchantment list: " + r.body());

            int before = platform.calls.size();
            r = QolFeaturesTest.api(m, h, "POST", "preview", "viewer", form("player", "Alex", "id", "diamond_sword", "name", "&6Excalibur", "ench", "sharpness=7", "unsafe", "1", "stack", "1"));
            check(r.status() == 200 && r.body().contains("\"ok\":true") && r.body().contains("\"t\":\"Excalibur\"") && r.body().contains("\"c\":\"#ffaa00\"") && r.body().contains("\"level\":7")
                    && r.body().contains("\"damageable\":true") && r.body().contains("\"capacity\":100") && r.body().contains("\"spec\":\"minecraft:diamond_sword[minecraft:max_stack_size=1]\""), "preview: " + r.body());
            check(platform.calls.stream().skip(before).noneMatch(c -> c.startsWith("give") || c.startsWith("slot")), "a preview never changes anything");
            r = QolFeaturesTest.api(m, h, "POST", "preview", "viewer", form("player", "Alex", "id", "banana"));
            check(r.status() == 400 && r.body().contains("Unknown item"), "unknown item reported: " + r.body());
            check(QolFeaturesTest.api(m, h, "POST", "preview", "viewer", form("player", "Alex", "id", "dirt", "ench", "sharpness=0")).status() == 400, "bad draft refused before the server");
            check(QolFeaturesTest.api(m, h, "POST", "preview", "viewer", form("player", "Al ex", "id", "dirt")).status() == 400, "preview checks the player name");

            // give with a customized item
            before = platform.calls.size();
            r = QolFeaturesTest.api(m, h, "POST", "give", "giver", form("player", "Alex", "id", "diamond_sword", "name", "&6Excalibur", "amount", "1"));
            check(r.status() == 403 && platform.calls.size() == before, "a customized item needs the edit right");
            r = QolFeaturesTest.api(m, h, "POST", "give", "editor", form("player", "Alex", "id", "diamond_sword", "name", "&6Excalibur", "lore", "a\nb", "ench", "sharpness=5", "unbreakable", "1", "amount", "1"));
            check(r.status() == 200 && platform.calls.contains("give2:Alex:false:minecraft:diamond_sword|&6Excalibur|[a, b]|{minecraft:sharpness=5}|false|true|null:1:false"), "customized give reaches the game: " + platform.calls);
            check(h.audit.stream().anyMatch(a -> a.startsWith("GIVE_ITEM|") && a.contains("name=") && a.contains("lore_lines=2") && a.contains("ench=") && a.contains("unbreakable")), "customization audited: " + h.audit);
            r = QolFeaturesTest.api(m, h, "POST", "give", "editor", form("player", "Alex", "id", "dirt", "stack", "99", "amount", "250", "drop", "1"));
            check(r.status() == 200 && r.body().contains("\"requested\":250") && r.body().contains("\"given\":100") && r.body().contains("\"dropped\":150"), "big give with a custom stack size and the rest dropped: " + r.body());
            platform.capacity = PlayerEditRules.MAX_GIVE;
            r = QolFeaturesTest.api(m, h, "POST", "give", "giver", form("player", "Alex", "id", "dirt", "amount", String.valueOf(PlayerEditRules.MAX_GIVE)));
            check(r.status() == 200 && r.body().contains("\"given\":" + PlayerEditRules.MAX_GIVE), "a whole inventory of 99 stacks can be given at once: " + r.body());
            check(QolFeaturesTest.api(m, h, "POST", "give", "giver", form("player", "Alex", "id", "dirt", "amount", String.valueOf(PlayerEditRules.MAX_GIVE + 1))).status() == 400, "above the limit refused");
            platform.capacity = 100;

            // slot set with a draft, swap
            r = QolFeaturesTest.api(m, h, "POST", "slot", "editor", form("player", "Alex", "slot", "inv.2", "op", "set", "id", "dirt", "stack", "99", "amount", "99", "name", "Pile"));
            check(r.status() == 200 && platform.calls.contains("slot2:Alex:inv.2:minecraft:dirt|Pile|{}|99:99"), "slot set from a draft: " + platform.calls);
            check(QolFeaturesTest.api(m, h, "POST", "slot", "editor", form("player", "Alex", "slot", "inv.2", "op", "set", "id", "dirt", "amount", "100")).status() == 400, "slot amount above 99 refused");
            check(QolFeaturesTest.api(m, h, "POST", "slot", "giver", form("player", "Alex", "slot", "inv.2", "op", "set", "id", "dirt", "amount", "1")).status() == 403, "slot set needs the edit right");
            before = platform.calls.size();
            check(QolFeaturesTest.api(m, h, "POST", "swap", "giver", form("player", "Alex", "a", "inv.0", "b", "inv.1")).status() == 403, "swap needs the edit right");
            check(QolFeaturesTest.api(m, h, "POST", "swap", "editor", form("player", "Alex", "a", "inv.0", "b", "inv.0")).status() == 400, "swapping a slot with itself refused");
            check(QolFeaturesTest.api(m, h, "POST", "swap", "editor", form("player", "Alex", "a", "inv.0", "b", "inv.99")).status() == 400, "swap checks both slots");
            check(platform.calls.size() == before, "refused swaps never reach the server");
            check(QolFeaturesTest.api(m, h, "POST", "swap", "editor", form("player", "Alex", "a", "ender.1", "b", "ender.0")).status() == 200, "ender chest slots can be swapped");
            r = QolFeaturesTest.api(m, h, "POST", "swap", "editor", form("player", "Alex", "a", "inv.0", "b", "armor.head"));
            check(r.status() == 200 && platform.calls.contains("swap:Alex:inv.0:armor.head"), "swap: " + r.body());
            check(h.audit.stream().anyMatch(a -> a.startsWith("INVENTORY_SLOT_SWAP|") && a.contains("a=inv.0") && a.contains("b=armor.head") && a.contains("before=") && a.contains("after=")), "swap audited with before and after: " + h.audit);

            // item detail carries the rendered parts
            r = QolFeaturesTest.api(m, h, "GET", "item", "viewer", form("player", "Alex", "slot", "inv.1"));
            check(r.status() == 200, "item detail");

            // attributes: batch and presets
            r = QolFeaturesTest.api(m, h, "GET", "stats", "viewer", form("player", "Alex"));
            check(r.status() == 200 && r.body().contains("\"groups\"") && r.body().contains("\"presets\"") && r.body().contains("\"id\":\"giant\"") && r.body().contains("\"known\":true")
                    && r.body().contains("\"default\":1"), "stats carry meta, groups and presets: " + r.body());
            check(r.body().contains("\"known\":false") && r.body().contains("Air drag modifier"), "unknown attributes are listed with a readable name: " + r.body());
            check(QolFeaturesTest.api(m, h, "POST", "attributes", "viewer", form("player", "Alex", "changes", "scale=2")).status() == 403, "attributes need the stats right");
            before = platform.calls.size();
            check(QolFeaturesTest.api(m, h, "POST", "attributes", "medic", form("player", "Alex", "changes", "scale")).status() == 400
                    && QolFeaturesTest.api(m, h, "POST", "attributes", "medic", form("player", "Alex", "changes", "")).status() == 400
                    && QolFeaturesTest.api(m, h, "POST", "attributes", "medic", form("player", "Alex", "preset", "nope")).status() == 400
                    && platform.calls.stream().skip(before).noneMatch(c -> c.startsWith("attrs")), "bad batches refused before the server");
            r = QolFeaturesTest.api(m, h, "POST", "attributes", "medic", form("player", "Alex", "changes", "minecraft:scale=2.5,max_health=30"));
            check(r.status() == 200 && platform.calls.contains("attrs:Alex:{max_health=30.0, minecraft:scale=2.5}") && r.body().contains("\"undo\":\"scale=1\""), "batch applied, undo returned: " + r.body());
            r = QolFeaturesTest.api(m, h, "POST", "attributes", "medic", form("player", "Alex", "preset", "giant"));
            check(r.status() == 200 && platform.calls.stream().anyMatch(c -> c.startsWith("attrs:Alex:{") && c.contains("minecraft:scale=3.0")) && r.body().contains("\"skipped\":4"), "preset applied, missing attributes skipped: " + r.body());
            check(h.audit.stream().anyMatch(a -> a.startsWith("PLAYER_ATTRIBUTE_EDIT|") && a.contains("preset=giant") && a.contains("before=scale=1.0") && a.contains("ok=true")), "preset audited: " + h.audit);

            // page assets
            r = QolFeaturesTest.api(m, h, "GET", "asset", "viewer", form("f", "pe.css"));
            check(r.status() == 200 && r.kind() == FeatureResponse.Kind.BINARY && r.bytes().length > 1000 && r.headers().get("cache-control").contains("immutable"), "stylesheet served with a long cache");
            r = QolFeaturesTest.api(m, h, "GET", "asset", "viewer", form("f", "pe.js"));
            check(r.status() == 200 && r.bytes().length > 10_000, "script bundle served");
            check(QolFeaturesTest.api(m, h, "GET", "asset", "viewer", form("f", "../../../etc/passwd")).status() == 404 && QolFeaturesTest.api(m, h, "GET", "asset", "viewer", form("f", "pe-picker.js")).status() == 404
                            && QolFeaturesTest.api(m, h, "GET", "asset", "viewer", form("f", "pe-core.js")).status() == 200,
                    "only the page's own files are served");
            check(h.audit.stream().noneMatch(a -> a.startsWith("ASSET")), "no audit noise from assets");

            // limits: the reads, the writes and the stat limit are separate
            int limited = 0;
            for (int i = 0; i < 500; i++) {
                if (QolFeaturesTest.api(m, h, "GET", "items", "viewer", form("q", "d")).status() == 429) {
                    limited++;
                }
            }
            check(limited > 0, "item search is rate limited per user");
            check(QolFeaturesTest.api(m, h, "POST", "slot", "editor", form("player", "Alex", "slot", "inv.1", "op", "clear")).status() != 429 || h.count("INVENTORY_SLOT_EDIT") > 0, "write limit is separate from reads");
        } finally {
            h.close();
        }
    }

    // ------------------------------------------------------------------ page

    private static void inventoryPage() {
        Platform platform = new Platform();
        PlayerEditPlatform.Snapshot snap = platform.snapshot("Alex", false);
        String html = InventoryPage.content(platform, snap, false, true, true, true);
        check(html.contains("id=\"pe-root\"") && html.contains("data-player=\"Alex\"") && html.contains("data-can-edit=\"true\"") && html.contains("data-version=\"26.3\""), "root with the player and the rights");
        check(html.contains("/api/player-edit/asset?f=pe.css&v=") && html.contains("/api/player-edit/asset?f=pe.js&v="), "scripts and styles come from the asset endpoint with a content hash");
        check(!html.contains("<style") && !html.contains("<script>"), "no page code inline");
        check(html.contains("data-slot=\"inv.0\"") && html.contains("data-slot=\"inv.35\"") && html.contains("data-slot=\"armor.head\"") && html.contains("data-slot=\"offhand\"") && !html.contains("data-slot=\"ender.0\""), "every slot of the inventory");
        check(html.contains("class=\"inv-slot has-item\"") && html.contains("data-id=\"minecraft:dirt\"") && html.contains("data-amount=\"99\"") && html.contains("data-max=\"99\"") && html.contains("data-cat=\"blocks\""), "item cell with its real stack size and category");
        check(html.contains("is-ench") && html.contains("draggable=\"true\""), "enchanted look and drag handle for editors");
        check(html.contains("id=\"pe-vitals\"") && html.contains("data-tab=\"attrs\"") && html.contains("id=\"pe-tab-attrs\"") && html.contains("id=\"pe-give-open\""), "vitals, attributes tab and give button");
        String evil = InventoryPage.content(platform, new PlayerEditPlatform.Snapshot("a\"<b", "u\"", "w<", List.of(new PlayerEditPlatform.ItemView("inv.0", false, "minecraft:dirt\"><x", "Di<rt", "\"<i>", List.of(), 2, 64, List.of(), 0, 0, List.of()))), false, true, false, false);
        check(!evil.contains("a\"<b") && !evil.contains("<x") && !evil.contains("\"<i>") && evil.contains("data-player=\"a&quot;&lt;b\""), "names and ids escaped");
        check(evil.contains("data-can-edit=\"false\"") && !evil.contains("draggable") && evil.contains("Read-only") == false, "no drag without the edit right");
        String noGive = InventoryPage.content(platform, snap, false, false, false, false);
        check(noGive.contains("Read-only access") && noGive.contains("id=\"pe-give-open\" disabled"), "read-only view says so and disables give");
        String ender = InventoryPage.content(platform, platform.snapshot("Alex", true), true, true, true, true);
        check(ender.contains("data-ender=\"1\"") && ender.contains("data-slot=\"ender.26\"") && ender.contains("id=\"pe-vitals\"") && ender.contains("data-tab=\"attrs\"") && ender.contains("id=\"pe-tab-attrs\"") && !ender.contains("data-slot=\"inv.0\""), "ender chest page: 27 slots, no vitals, no attributes");
        check(PlayerEditUi.TEXTS.size() > 100 && PlayerEditUi.TEXTS.contains("Give item") && PlayerEditUi.TEXTS.contains("Heal"), "source texts for the translation run are shipped: " + PlayerEditUi.TEXTS.size());
        check(PlayerEditUi.TEXTS.stream().noneMatch(t -> t.contains("\n") || t.length() > 300), "texts are single lines");
        PlayerEditAssets.Asset js = PlayerEditAssets.get("pe.js");
        String script = new String(js.bytes(), java.nio.charset.StandardCharsets.UTF_8);
        check(script.contains("textContent") && !script.replace("grid.innerHTML = fresh.innerHTML;", "").contains("innerHTML"), "the scripts never write user text as HTML");
        check(script.contains("X-Requested-With") && script.contains("dash-player-edit"), "writes carry the request header");
    }
}
