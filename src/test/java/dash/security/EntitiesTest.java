package dash.security;

import dash.feature.FeatureRegistry;
import dash.feature.FeatureResponse;
import dash.playeredit.EntitiesModule;
import dash.playeredit.EntityRules;
import dash.playeredit.PlayerEditPlatform;
import dash.playeredit.PlayerEditRules;

import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.function.Supplier;

/**
 * The entity page: classification, filter, sort and paging, the summary aggregation, bulk ids, the
 * JSON endpoints (rights, limits, audit with counts, players never removed) and the page's own resources. Self contained
 * (fake host from {@link QolFeaturesTest}, fake platform), identical in every project.
 */
public final class EntitiesTest {
    private static final String SUITE = "EntitiesTest";

    private EntitiesTest() {
    }

    public static void main(String[] args) throws Exception {
        run();
    }

    public static void run() throws Exception {
        classification();
        filterAndPage();
        summary();
        bulkIds();
        api();
        resources();
        System.out.println("EntitiesTest: all checks passed");
    }

    static void check(boolean condition, String message) {
        if (!condition) {
            throw new AssertionError(SUITE + ": " + message);
        }
    }

    // ------------------------------------------------------------------ helpers

    private static final String[] CATS = {"hostile", "passive", "item", "projectile", "vehicle", "other"};

    private static PlayerEditPlatform.EntityView view(int n, String type, String label, String category, String world, double x, double z, double health, double max) {
        return new PlayerEditPlatform.EntityView(String.format("00000000-0000-0000-0000-%012d", n), type, "", world, x, 64, z, n * 40L, health, type.equals("minecraft:player"),
                label, category, max, "", !category.equals("item"));
    }

    /** 30 zombies (hostile), 20 cows (passive), 10 items, 2 players, 3 zombies in the nether. */
    private static List<PlayerEditPlatform.EntityView> world() {
        List<PlayerEditPlatform.EntityView> all = new ArrayList<>();
        int n = 0;
        for (int i = 0; i < 30; i++) {
            all.add(view(n++, "minecraft:zombie", "Zombie", "hostile", "world", i * 3, i, 20, 20));
        }
        for (int i = 0; i < 20; i++) {
            all.add(view(n++, "minecraft:cow", "Cow", "passive", "world", 100 + i, 100, 10, 10));
        }
        for (int i = 0; i < 10; i++) {
            all.add(new PlayerEditPlatform.EntityView(String.format("00000000-0000-0000-0000-%012d", n++), "minecraft:item", "", "world", -50, 64, i, 100, Double.NaN, false,
                    "Item", "item", Double.NaN, "Dirt \u00d7 " + (i + 1), false));
        }
        all.add(new PlayerEditPlatform.EntityView(String.format("00000000-0000-0000-0000-%012d", n++), "minecraft:player", "Alex", "world", 4.5, 70, 8.5, 5000, 20, true));
        all.add(new PlayerEditPlatform.EntityView(String.format("00000000-0000-0000-0000-%012d", n++), "minecraft:player", "Sam", "world_nether", 10, 70, 10, 5000, 20, true));
        for (int i = 0; i < 3; i++) {
            all.add(view(n++, "minecraft:zombie", "Zombie", "hostile", "world_nether", i, i, 4, 20));
        }
        return all;
    }

    private static PlayerEditPlatform.EntityScan scanOf(List<PlayerEditPlatform.EntityView> views) {
        return new PlayerEditPlatform.EntityScan(views, views.size(), false, List.of("world", "world_nether", "world_the_end"));
    }

    private static Map<String, String> form(String... kv) {
        Map<String, String> m = new HashMap<>();
        for (int i = 0; i + 1 < kv.length; i += 2) {
            m.put(kv[i], kv[i + 1]);
        }
        return m;
    }

    // ------------------------------------------------------------------ rules

    private static void classification() {
        check(EntityRules.classify(true, false, false, true, false, false).equals("player"), "players first");
        check(EntityRules.classify(false, true, false, false, false, false).equals("item"), "item stacks");
        check(EntityRules.classify(false, false, true, false, false, false).equals("projectile"), "projectiles");
        check(EntityRules.classify(false, false, false, true, true, false).equals("hostile") && EntityRules.classify(false, false, false, true, false, false).equals("passive"),
                "mobs are hostile or passive by the game's category");
        check(EntityRules.classify(false, false, false, false, false, true).equals("vehicle") && EntityRules.classify(false, false, false, false, false, false).equals("other"),
                "vehicles and the rest");
        check(EntityRules.category("HOSTILE", false).equals("hostile") && EntityRules.category("nonsense", false).equals("other") && EntityRules.category("hostile", true).equals("player")
                && EntityRules.category("player", false).equals("other"), "category ids are normalised");
        PlayerEditPlatform.EntityView plain = new PlayerEditPlatform.EntityView("a", "minecraft:glow_squid", "", "world", 0, 0, 0, 0, 5, false);
        check(plain.label().equals("Glow Squid") && plain.category().equals("other") && Double.isNaN(plain.maxHealth()), "an unclassified entity gets a label from its id");
    }

    private static void filterAndPage() {
        List<PlayerEditPlatform.EntityView> all = world();
        EntityRules.Filter f = EntityRules.filter(null, null, null, null, null, null, null, null);
        check(f.world().isEmpty() && f.categories().isEmpty() && f.sort().equals("type") && f.size() == EntityRules.DEFAULT_PAGE_SIZE && f.page() == 1 && !f.desc(), "defaults");
        f = EntityRules.filter("bad world!", "BAD TYPE<", "x".repeat(200), "evil,hostile,PASSIVE", "evil", "desc", "0", "1000");
        check(f.world().isEmpty() && f.type().isEmpty() && f.text().length() == EntityRules.MAX_TEXT && f.categories().equals(Set.of("hostile", "passive"))
                && f.sort().equals("type") && f.size() == EntityRules.DEFAULT_PAGE_SIZE && f.page() == 1 && f.desc(), "invalid values fall back, known categories stay");
        EntityRules.Page p = EntityRules.page(all, EntityRules.filter("world", "", "", "hostile", "", "", "1", "10"));
        check(p.total() == 30 && p.items().size() == 10 && p.pages() == 3 && p.removable() == 30, "world + category: " + p.total());
        p = EntityRules.page(all, EntityRules.filter("", "minecraft:zombie", "", "", "", "", "99", "10"));
        check(p.total() == 33 && p.page() == 4 && p.items().size() == 3, "exact type across worlds, page clamped to the last");
        p = EntityRules.page(all, EntityRules.filter("", "", "dirt", "", "", "", "", ""));
        check(p.total() == 10 && p.items().stream().allMatch(e -> e.type().equals("minecraft:item")), "text finds the item detail");
        p = EntityRules.page(all, EntityRules.filter("", "", "alex", "", "", "", "", ""));
        check(p.total() == 1 && p.items().get(0).player() && p.removable() == 0, "text finds a player name, players are not removable");
        p = EntityRules.page(all, EntityRules.filter("", "", "COW", "", "", "", "", ""));
        check(p.total() == 20, "text matches the game's display name, case insensitive");
        p = EntityRules.page(all, EntityRules.filter("", "", "", "hostile,item", "", "", "", "100"));
        check(p.total() == 43, "several categories add up");
        p = EntityRules.page(all, EntityRules.filter("", "", "", "", "health", "", "", "100"));
        check(Double.isNaN(p.items().get(0).health()) && p.items().get(0).type().equals("minecraft:item"), "no health sorts first ascending");
        p = EntityRules.page(all, EntityRules.filter("", "", "", "", "age", "desc", "", "5"));
        check(p.items().get(0).ageTicks() >= p.items().get(1).ageTicks(), "age descending");
        p = EntityRules.page(all, EntityRules.filter("", "", "", "", "type", "", "", "100"));
        check(p.items().get(0).label().equals("Cow") && p.items().get(p.items().size() - 1).label().equals("Zombie"), "type sorts by the display name");
        check(EntityRules.page(List.of(), f).pages() == 1, "an empty list has one page");
        check(EntityRules.removableIds(all, EntityRules.filter("", "minecraft:zombie", "", "", "", "", "", ""), 5).size() == 5, "removable ids are capped");
        check(EntityRules.removableIds(all, EntityRules.filter("", "minecraft:player", "", "", "", "", "", ""), 50).isEmpty(), "players are never removable");
    }

    private static void summary() {
        List<PlayerEditPlatform.EntityView> all = world();
        EntityRules.Summary s = EntityRules.summarize(scanOf(all), "");
        check(s.total() == 65 && s.categories().get("hostile") == 33 && s.categories().get("passive") == 20 && s.categories().get("item") == 10 && s.categories().get("player") == 2,
                "category counts: " + s.categories());
        check(s.types().get(0).type().equals("minecraft:zombie") && s.types().get(0).count() == 33 && s.types().get(1).type().equals("minecraft:cow") && s.typeCount() == 4,
                "types sorted by count");
        check(s.worlds().size() == 3 && s.worlds().get(0).count() == 61 && s.worlds().get(1).count() == 4 && s.worlds().get(2).count() == 0, "every world is listed, empty ones with 0");
        check(s.players().size() == 2 && s.players().get(0).name().equals("Alex") && s.players().get(0).world().equals("world"), "online players with positions");
        EntityRules.Summary nether = EntityRules.summarize(scanOf(all), "world_nether");
        check(nether.total() == 4 && nether.types().get(0).count() == 3 && nether.worlds().get(0).count() == 61 && nether.players().size() == 1,
                "a world filter narrows types, categories and players but keeps the world chips");
        List<PlayerEditPlatform.EntityView> many = new ArrayList<>();
        for (int i = 0; i < EntityRules.SUMMARY_TYPES + 30; i++) {
            many.add(view(i, "mod:thing_" + i, "Thing " + i, "other", "world", i, i, Double.NaN, Double.NaN));
        }
        EntityRules.Summary big = EntityRules.summarize(scanOf(many), "");
        check(big.types().size() == EntityRules.SUMMARY_TYPES && big.typeCount() == EntityRules.SUMMARY_TYPES + 30, "the type list is cut, the real number of types stays");
        EntityRules.Summary cut = EntityRules.summarize(new PlayerEditPlatform.EntityScan(all, 50_000, true, List.of("world")), "");
        check(cut.truncated() && cut.seen() == 50_000, "truncation and the real count are passed on");
    }

    private static void bulkIds() {
        String a = "123e4567-e89b-12d3-a456-426614174000";
        String b = "123e4567-e89b-12d3-a456-426614174001";
        check(EntityRules.ids(a + "," + b.toUpperCase() + "\n" + a).equals(List.of(a, b)), "ids are lower cased, deduplicated and keep their order");
        check(EntityRules.ids("") == null && EntityRules.ids(null) == null && EntityRules.ids(a + ",nope") == null && EntityRules.ids("../../etc") == null, "empty or invalid lists are refused");
        StringBuilder many = new StringBuilder();
        for (int i = 0; i <= EntityRules.MAX_BULK; i++) {
            many.append(String.format("00000000-0000-0000-0000-%012d,", i));
        }
        check(EntityRules.ids(many.toString()) == null, "more than " + EntityRules.MAX_BULK + " ids are refused");
        check(EntityRules.bulkAllowed(1) && EntityRules.bulkAllowed(EntityRules.MAX_BULK) && !EntityRules.bulkAllowed(0) && !EntityRules.bulkAllowed(EntityRules.MAX_BULK + 1), "bulk limits");
        check(EntitiesModule.age(20L * 61).equals("1m 1s"), "age text");
    }

    // ------------------------------------------------------------------ API

    static final class Platform implements PlayerEditPlatform {
        final List<String> calls = new CopyOnWriteArrayList<>();
        final List<EntityView> entities = new ArrayList<>();
        boolean truncateAll;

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
        public EntityScan entities(String world, String type, int cap) {
            calls.add("scan:" + world + ":" + type + ":" + cap);
            List<EntityView> out = new ArrayList<>();
            for (EntityView e : entities) {
                if ((world.isEmpty() || world.equals(e.world())) && PlayerEditRules.typeMatches(e.type(), type)) {
                    out.add(e);
                }
            }
            boolean cut = truncateAll && world.isEmpty() && type.isEmpty();
            if (cut) {
                out = new ArrayList<>(out.subList(0, Math.min(10, out.size())));
            }
            return new EntityScan(out, entities.size(), cut, List.of("world", "world_nether"));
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

        @Override
        public BulkRemove removeEntities(List<String> ids) {
            calls.add("many:" + ids.size());
            int players = 0;
            int removed = 0;
            int missing = 0;
            for (String id : ids) {
                EntityView found = entities.stream().filter(e -> e.id().equals(id)).findFirst().orElse(null);
                if (found == null) {
                    missing++;
                } else if (found.player()) {
                    players++;
                } else {
                    removed++;
                }
            }
            return new BulkRemove(true, "", removed, missing, players, "minecraft:zombie x" + removed);
        }
    }

    private static void api() throws Exception {
        QolFeaturesTest.Host h = new QolFeaturesTest.Host();
        try {
            Platform platform = new Platform();
            platform.entities.addAll(world());
            platform.entities.add(new PlayerEditPlatform.EntityView("123e4567-e89b-12d3-a456-426614174000", "minecraft:villager", "<script>x</script>", "world", 1, 2, 3, 40, 20, false,
                    "Villager", "passive", 20, "", true));
            long[] now = {5_000_000L};
            EntitiesModule m = new EntitiesModule(() -> platform, () -> now[0]);
            m.onEnable(h.host);
            h.grant("viewer", EntitiesModule.READ);
            h.grant("janitor", EntitiesModule.READ, EntitiesModule.MANAGE);
            h.grant("ops", EntitiesModule.READ, EntitiesModule.MANAGE, EntitiesModule.TELEPORT);
            String villager = "123e4567-e89b-12d3-a456-426614174000";

            FeatureResponse r = QolFeaturesTest.api(m, h, "GET", "list", "viewer", form("type", "villager", "cat", "villager"));
            check(r.status() == 200 && r.body().contains("\"total\":1") && r.body().contains("\"label\":\"Villager\"") && r.body().contains("\"category\":\"villager\"")
                    && r.body().contains("\"egg\":true") && r.body().contains("\"maxHealth\":20.0"), "list row: " + r.body());
            check(r.body().contains("\"summary\":{") && r.body().contains("\"typeCount\":5") && r.body().contains("\"players\":[{\"name\":\"Alex\""), "the summary comes with the list");
            check(platform.calls.get(0).equals("scan:::" + PlayerEditRules.ENTITY_SCAN_CAP) && platform.calls.size() == 1, "one unfiltered scan serves list and summary: " + platform.calls);
            QolFeaturesTest.api(m, h, "GET", "list", "janitor", form("page", "1"));
            QolFeaturesTest.api(m, h, "GET", "map", "viewer", form("world", "world"));
            QolFeaturesTest.api(m, h, "GET", "suggest", "janitor", form("x", "1"));
            check(platform.calls.stream().filter(c -> c.startsWith("scan:")).count() == 1, "list, map and suggestions of several viewers share one scan: " + platform.calls);
            now[0] += 3_100L;
            QolFeaturesTest.api(m, h, "GET", "map", "viewer", form("world", "world"));
            check(platform.calls.stream().filter(c -> c.startsWith("scan:")).count() == 2, "after three seconds the next question reads again");
            now[0] += 3_100L;
            check(r.body().contains("<script>x</script>") || r.body().contains("\\u003cscript"), "names are data in JSON (the script writes them as text)");
            r = QolFeaturesTest.api(m, h, "GET", "list", "viewer", form("q", "VILLAGER", "ids", "1"));
            check(r.body().contains("\"ids\":[\"" + villager + "\"]") && r.body().contains("\"picked\":[{\"id\":\"" + villager + "\"") && r.body().contains("\"label\":\"Villager\""), "ids and rows of the removable matches on request: " + r.body());
            r = QolFeaturesTest.api(m, h, "GET", "list", "viewer", form("q", "alex", "ids", "1"));
            check(r.body().contains("\"ids\":[]") && r.body().contains("\"picked\":[]"), "players are never in the id list");
            platform.calls.clear();
            platform.truncateAll = true;
            now[0] += 3_100L;
            r = QolFeaturesTest.api(m, h, "GET", "list", "viewer", form("type", "minecraft:cow"));
            check(r.body().contains("\"total\":20") && r.body().contains("\"truncated\":true") && platform.calls.size() == 2 && platform.calls.get(1).equals("scan::minecraft:cow:" + PlayerEditRules.ENTITY_SCAN_CAP),
                    "a truncated scan is repeated with the type pushed down: " + platform.calls);
            platform.truncateAll = false;
            now[0] += 3_100L;
            r = QolFeaturesTest.api(m, h, "GET", "summary", "viewer", form("world", "world_nether"));
            check(r.status() == 200 && r.body().contains("\"summary\":{\"total\":4") && !r.body().contains("\"entities\""), "summary endpoint: " + r.body());

            r = QolFeaturesTest.page(m, h, EntitiesModule.PAGE, "viewer");
            check(r.body().contains("id=\"ent-root\"") && r.body().contains("data-manage=\"0\"") && r.body().contains("data-teleport=\"0\"") && r.body().contains("asset?f=entities.css&amp;v=") && r.body().contains("asset?f=entities.js&amp;v="),
                    "page mount point, flags without rights");
            check(!r.body().contains("Zombie") && !r.body().contains("<script>x</script>"), "no entity data in the page itself");
            r = QolFeaturesTest.page(m, h, EntitiesModule.PAGE, "ops");
            check(r.body().contains("data-manage=\"1\"") && r.body().contains("data-teleport=\"1\"") && r.body().contains("data-me=\"ops\""), "flags with manage and teleport");
            r = QolFeaturesTest.page(m, h, EntitiesModule.PAGE, "janitor");
            check(r.body().contains("data-manage=\"1\"") && r.body().contains("data-teleport=\"0\""), "teleport needs the extra right");

            // list limit
            int limitedList = 0;
            for (int i = 0; i < 60; i++) {
                if (QolFeaturesTest.api(m, h, "GET", "list", "janitor", form()).status() == 429) {
                    limitedList++;
                }
            }
            check(limitedList > 0, "scans are rate limited per user");
            now[0] += 61_000L;

            // remove one
            check(QolFeaturesTest.api(m, h, "POST", "remove", "viewer", form("id", villager)).status() == 403, "remove needs manage");
            check(QolFeaturesTest.api(m, h, "POST", "remove", "janitor", form("id", "nope")).status() == 400, "bad id refused");
            r = QolFeaturesTest.api(m, h, "POST", "remove", "janitor", form("id", villager.toUpperCase()));
            check(r.status() == 200 && platform.calls.contains("rm:" + villager), "remove one");
            check(h.audit.stream().anyMatch(a -> a.startsWith("ENTITY_REMOVE|") && a.contains("before=minecraft:zombie@world")), "remove audited with what it was");

            // remove many
            String z1 = "00000000-0000-0000-0000-000000000001";
            String z2 = "00000000-0000-0000-0000-000000000002";
            String alex = "00000000-0000-0000-0000-000000000060";
            check(platform.entities.stream().anyMatch(e -> e.id().equals(alex) && e.player()), "test setup: the player id exists");
            check(QolFeaturesTest.api(m, h, "POST", "remove-many", "viewer", form("ids", z1)).status() == 403, "remove-many needs manage");
            int before = platform.calls.size();
            check(QolFeaturesTest.api(m, h, "POST", "remove-many", "janitor", form("ids", "")).status() == 400
                    && QolFeaturesTest.api(m, h, "POST", "remove-many", "janitor", form("ids", z1 + ",bad")).status() == 400, "empty or invalid id lists never reach the server");
            StringBuilder tooMany = new StringBuilder();
            for (int i = 0; i <= EntityRules.MAX_BULK; i++) {
                tooMany.append(String.format("00000000-0000-0000-0001-%012d,", i));
            }
            check(QolFeaturesTest.api(m, h, "POST", "remove-many", "janitor", form("ids", tooMany.toString())).status() == 400 && platform.calls.size() == before, "the cap of ids is enforced");
            r = QolFeaturesTest.api(m, h, "POST", "remove-many", "janitor", form("ids", z1 + "," + z2 + "," + alex + ",00000000-0000-0000-0002-000000000000"));
            check(r.status() == 200 && platform.calls.contains("many:4") && r.body().contains("\"removed\":2") && r.body().contains("\"missing\":1") && r.body().contains("\"players\":1")
                    && r.body().contains("Removed 2 entities. 1 was already gone. 1 player was skipped."), "remove many reports every count: " + r.body());
            check(h.audit.stream().anyMatch(a -> a.startsWith("ENTITY_REMOVE_MANY|") && a.contains("requested=4") && a.contains("removed=2") && a.contains("missing=1") && a.contains("players=1") && a.contains("types=")),
                    "bulk removal audited with its counts: " + h.audit);

            // teleport
            check(QolFeaturesTest.api(m, h, "POST", "teleport", "janitor", form("id", villager, "player", "Alex")).status() == 403, "teleport also needs players.moderate");
            r = QolFeaturesTest.api(m, h, "POST", "teleport", "ops", form("id", villager, "player", "Alex"));
            check(r.status() == 200 && platform.calls.contains("tp:Alex:" + villager) && h.count("ENTITY_TELEPORT") == 1, "teleport");

            check(m.translations().contains("Entities") && m.translations().contains("Removed {0} entities."), "texts are listed for translation");

            FeatureRegistry registry = new FeatureRegistry(List.of((Supplier<dash.feature.FeatureModule>) EntitiesModule::new), name -> false);
            check(registry.problems().isEmpty() && registry.route(EntitiesModule.PAGE) != null, "module is valid and mounted: " + registry.problems());
        } finally {
            h.close();
        }
    }

    // ------------------------------------------------------------------ the page's files

    private static String resource(String name) throws Exception {
        try (InputStream in = EntitiesTest.class.getClassLoader().getResourceAsStream(name)) {
            check(in != null, "resource " + name);
            return new String(in.readAllBytes(), StandardCharsets.UTF_8);
        }
    }

    /** The script writes some characters as \\uXXXX; the visitor's browser sees the character, so the text file lists the character. */
    private static String unescape(String source) {
        java.util.regex.Matcher u = java.util.regex.Pattern.compile("\\\\u([0-9a-fA-F]{4})").matcher(source);
        StringBuilder out = new StringBuilder();
        while (u.find()) {
            u.appendReplacement(out, java.util.regex.Matcher.quoteReplacement(String.valueOf((char) Integer.parseInt(u.group(1), 16))));
        }
        u.appendTail(out);
        return out.toString();
    }

    private static void resources() throws Exception {
        StringBuilder all = new StringBuilder();
        for (String f : List.of("ent-models.js", "ent-render.js", "ent-map.js", "ent-tools.js", "entities.js")) {
            all.append(resource("web/entities/" + f)).append('\n');
        }
        String js = all.toString();
        String css = resource("web/entities/entities.css");
        String texts = resource("web/entities/entities-texts.txt");
        check(js.length() > 20_000 && css.length() > 8_000, "script and stylesheet are real files");
        check(!js.toLowerCase().contains("</script") && !css.toLowerCase().contains("</style"), "they cannot end their own tag");
        for (String line : js.split("\n")) {
            if (line.contains("innerHTML") && (line.contains("e.name") || line.contains("e.label") || line.contains("e.detail") || line.contains(".world") || line.contains("p.name"))) {
                throw new AssertionError(SUITE + ": server data would be written as HTML: " + line.strip());
            }
        }
        check(js.contains("textContent") && js.contains("prefers-reduced-motion"), "the script writes text and respects reduced motion");
        check(css.contains("prefers-reduced-motion") && css.contains(".ent-sk") && css.contains(".ent-fab"), "skeleton, floating bar and reduced motion styles");
        check(css.contains("data-le640") && css.contains("data-le860"), "narrow layouts");
        List<String> listed = new ArrayList<>();
        for (String line : texts.split("\n")) {
            if (!line.isBlank() && !line.startsWith("#")) {
                listed.add(line.strip());
            }
        }
        java.util.regex.Matcher m = java.util.regex.Pattern.compile("\\b(?:t|tf)\\('((?:[^'\\\\]|\\\\.)*)'").matcher(js);
        int found = 0;
        while (m.find()) {
            String s = unescape(m.group(1).replace("\\'", "'")).replace("\\\\", "\\");
            found++;
            check(listed.contains(s), "text of the script is not in entities-texts.txt: \"" + s + "\"");
        }
        check(found > 80, "the script's texts were found: " + found);
        check(new EntitiesModule().translations().containsAll(listed), "the module lists every text of the file");
    }
}
