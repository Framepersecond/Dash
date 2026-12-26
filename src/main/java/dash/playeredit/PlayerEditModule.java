package dash.playeredit;

import dash.feature.FeatureHost;
import dash.feature.FeatureModule;
import dash.feature.FeatureRequest;
import dash.feature.FeatureResponse;
import dash.mcp.McpJson;
import dash.ops.Limiter;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.LongSupplier;
import java.util.function.Supplier;

/**
 * Item details, slot editing, giving items with data components and more than 64 at once, and health, food and attribute
 * editing of online players (JSON below {@code /api/player-edit/}, used by the inventory page through {@link PlayerEditUi}).
 *
 * <p>Rights: reading needs {@link #READ}; a plain give needs the panel's existing {@link #GIVE}; slot edits and gives with
 * components need {@link #EDIT}; health/food/attributes need {@link #STATS}. Every change is audited with the player, the
 * slot or value and before/after, and rate limited per panel user. Nothing here runs a console command: the platform uses
 * the server API and the game's own item parser.
 */
public final class PlayerEditModule implements FeatureModule {
    public static final String ID = "player-edit";
    public static final String READ = "dash.web.players.read";
    public static final String GIVE = "dash.web.players.inventory.write";
    public static final String EDIT = "dash.web.players.inventory.edit";
    public static final String STATS = "dash.web.players.stats.edit";

    private final Supplier<PlayerEditPlatform> platform;
    private final LongSupplier clock;
    private final Map<String, Limiter> readLimits = new ConcurrentHashMap<>();
    private final Map<String, Limiter> writeLimits = new ConcurrentHashMap<>();
    private final Map<String, Limiter> statLimits = new ConcurrentHashMap<>();
    private volatile FeatureHost host;

    public PlayerEditModule() {
        this(PlayerEditPlatform.Holder::current, System::currentTimeMillis);
    }

    /** Tests pass a fake platform and clock. */
    public PlayerEditModule(Supplier<PlayerEditPlatform> platform, LongSupplier clock) {
        this.platform = platform;
        this.clock = clock;
    }

    @Override
    public String id() {
        return ID;
    }

    @Override
    public String displayName() {
        return "Player editing";
    }

    @Override
    public void onEnable(FeatureHost featureHost) {
        this.host = featureHost;
    }

    @Override
    public List<ApiEndpoint> apiEndpoints() {
        return List.of(
                ApiEndpoint.get("item", READ, this::item),
                ApiEndpoint.get("items", READ, this::items),
                ApiEndpoint.get("enchants", READ, this::enchants),
                new ApiEndpoint("preview", READ, java.util.Set.of("POST"), false, "read", this::preview),
                ApiEndpoint.post("slot", EDIT, this::slot),
                ApiEndpoint.post("swap", EDIT, this::swap),
                ApiEndpoint.post("give", GIVE, this::give),
                ApiEndpoint.get("stats", READ, this::stats),
                ApiEndpoint.post("stats-set", STATS, this::setStats),
                ApiEndpoint.post("attribute", STATS, this::setAttribute),
                ApiEndpoint.post("attributes", STATS, this::setAttributes),
                ApiEndpoint.get("asset", READ, this::asset));
    }

    @Override
    public List<String> translations() {
        List<String> all = new ArrayList<>(PlayerEditUi.TEXTS);
        all.addAll(AttributeCatalog.texts());
        return all;
    }

    // ------------------------------------------------------------------ handlers

    private FeatureResponse item(FeatureRequest r) {
        PlayerEditPlatform p = platform.get();
        if (p == null) {
            return fail(503, "Player editing is not available.");
        }
        if (!allowRead(r)) {
            return fail(429, "Too many requests. Wait a moment.");
        }
        String player = r.param("player", "").trim();
        PlayerEditRules.Slot slot = PlayerEditRules.parseSlot(r.param("slot", ""));
        if (!PlayerEditRules.validPlayer(player)) {
            return fail(400, "Invalid player name.");
        }
        if (slot == null) {
            return fail(400, "Unknown slot.");
        }
        PlayerEditPlatform.ItemView view = p.item(player, slot.id());
        if (view == null) {
            return fail(404, "Player is not online.");
        }
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("ok", Boolean.TRUE);
        out.put("item", itemMap(view));
        return FeatureResponse.json(McpJson.write(out));
    }

    /** Search of the real item registry: {@code q}, {@code cat}, {@code offset}, {@code limit}, or {@code ids} (comma separated). */
    private FeatureResponse items(FeatureRequest r) {
        PlayerEditPlatform p = platform.get();
        if (p == null) {
            return fail(503, "Player editing is not available.");
        }
        if (!allowRead(r)) {
            return fail(429, "Too many requests. Wait a moment.");
        }
        CatalogCache.Entry c = catalogs(p);
        String cat = r.param("cat", "all").trim().toLowerCase(Locale.ROOT);
        if (!ItemCatalog.CATEGORIES.contains(cat)) {
            cat = "all";
        }
        Integer offset = PlayerEditRules.intIn(r.param("offset", "0"), 0, 100_000);
        Integer limit = PlayerEditRules.intIn(r.param("limit", String.valueOf(ItemCatalog.DEFAULT_PAGE)), 1, ItemCatalog.MAX_PAGE);
        List<ItemCatalog.ItemInfo> found;
        int total;
        String ids = r.param("ids", "").trim();
        if (!ids.isEmpty()) {
            List<String> wanted = new ArrayList<>();
            for (String id : ids.split(",")) {
                String t = id.trim().toLowerCase(Locale.ROOT);
                if (!t.isEmpty() && wanted.size() < 40 && t.length() <= 96) {
                    wanted.add(t);
                }
            }
            found = ItemCatalog.lookup(c.items(), wanted);
            total = found.size();
        } else {
            ItemCatalog.Page page = ItemCatalog.search(c.items(), r.param("q", ""), cat, offset == null ? 0 : offset, limit == null ? ItemCatalog.DEFAULT_PAGE : limit);
            found = page.items();
            total = page.total();
        }
        List<Object> list = new ArrayList<>();
        for (ItemCatalog.ItemInfo i : found) {
            list.add(McpJson.obj("id", i.id(), "n", i.name(), "m", i.maxStack(), "c", i.category(), "d", i.durability() > 0 && !i.block()));
        }
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("ok", Boolean.TRUE);
        out.put("total", total);
        out.put("items", list);
        out.put("categories", ItemCatalog.CATEGORIES);
        out.put("version", p.gameVersion());
        out.put("catalog", c.items().size());
        out.put("maxGive", PlayerEditRules.MAX_GIVE);
        return FeatureResponse.json(McpJson.write(out));
    }

    private FeatureResponse enchants(FeatureRequest r) {
        PlayerEditPlatform p = platform.get();
        if (p == null) {
            return fail(503, "Player editing is not available.");
        }
        if (!allowRead(r)) {
            return fail(429, "Too many requests. Wait a moment.");
        }
        List<Object> list = new ArrayList<>();
        for (ItemCatalog.EnchantInfo e : catalogs(p).enchants()) {
            list.add(McpJson.obj("id", e.id(), "n", e.name(), "m", e.maxLevel()));
        }
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("ok", Boolean.TRUE);
        out.put("enchants", list);
        return FeatureResponse.json(McpJson.write(out));
    }

    private static CatalogCache.Entry catalogs(PlayerEditPlatform p) {
        return CatalogCache.of(p);
    }

    /** The problem with the enchantments of a draft against the game's own list, or null. */
    private String enchantProblem(PlayerEditPlatform p, ItemDraft draft) {
        if (draft.enchants().isEmpty()) {
            return null;
        }
        List<ItemCatalog.EnchantInfo> known = catalogs(p).enchants();
        if (known.isEmpty()) {
            return null;
        }
        for (Map.Entry<String, Integer> e : draft.enchants().entrySet()) {
            ItemCatalog.EnchantInfo info = null;
            for (ItemCatalog.EnchantInfo k : known) {
                if (k.id().equals(e.getKey())) {
                    info = k;
                    break;
                }
            }
            if (info == null) {
                return "Unknown enchantment.";
            }
            String problem = ItemDraft.levelProblem(e.getValue(), info.maxLevel(), draft.unsafe());
            if (problem != null) {
                return info.name() + ": " + problem;
            }
        }
        return null;
    }

    /** Builds the item of a draft without giving it, to show the result and the game's own complaints. */
    private FeatureResponse preview(FeatureRequest r) {
        PlayerEditPlatform p = platform.get();
        if (p == null) {
            return fail(503, "Player editing is not available.");
        }
        if (!allowRead(r)) {
            return fail(429, "Too many requests. Wait a moment.");
        }
        ItemDraft.Parse parsed = ItemDraft.parse(n -> r.param(n, ""));
        if (!parsed.ok()) {
            return fail(400, parsed.problem());
        }
        String player = r.param("player", "").trim();
        if (!player.isEmpty() && !PlayerEditRules.validPlayer(player)) {
            return fail(400, "Invalid player name.");
        }
        String problem = enchantProblem(p, parsed.draft());
        if (problem != null) {
            return fail(400, problem);
        }
        boolean ender = "ender".equals(r.param("target", "inventory").trim().toLowerCase(Locale.ROOT));
        PlayerEditPlatform.Preview v;
        try {
            v = p.preview(player, ender, parsed.draft());
        } catch (RuntimeException ex) {
            v = null;
        }
        if (v == null) {
            v = PlayerEditPlatform.Preview.fail("The server did not answer.");
        }
        if (!v.ok()) {
            return fail(400, v.message());
        }
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("ok", Boolean.TRUE);
        out.put("id", v.id());
        out.put("name", v.name());
        out.put("maxStack", v.maxStack());
        out.put("damageable", v.damageable());
        out.put("nameRuns", RichText.json(v.nameRuns()));
        out.put("loreRuns", RichText.jsonLines(v.loreRuns()));
        out.put("enchants", enchantList(v.enchants()));
        out.put("components", v.components());
        out.put("capacity", Math.min(v.capacity(), PlayerEditRules.MAX_GIVE));
        out.put("spec", v.id() + (v.components().isEmpty() ? "" : "[" + String.join(",", v.components()) + "]"));
        return FeatureResponse.json(McpJson.write(out));
    }

    private FeatureResponse slot(FeatureRequest r) {
        PlayerEditPlatform p = platform.get();
        FeatureHost h = host(r);
        if (p == null || h == null) {
            return fail(503, "Player editing is not available.");
        }
        if (!allowWrite(r)) {
            return fail(429, "Too many changes in a short time. Wait a minute.");
        }
        String player = r.param("player", "").trim();
        PlayerEditRules.Slot slot = PlayerEditRules.parseSlot(r.param("slot", ""));
        String op = r.param("op", "").trim().toLowerCase(Locale.ROOT);
        if (!PlayerEditRules.validPlayer(player)) {
            return fail(400, "Invalid player name.");
        }
        if (slot == null) {
            return fail(400, "Unknown slot.");
        }
        String spec;
        ItemDraft draft = null;
        int amount = 0;
        switch (op) {
            case "clear" -> spec = null;
            case "amount" -> {
                Integer n = PlayerEditRules.intIn(r.param("amount", ""), 1, PlayerEditRules.MAX_STACK_LIMIT);
                if (n == null) {
                    return fail(400, "The amount must be a whole number from 1 to " + PlayerEditRules.MAX_STACK_LIMIT + ".");
                }
                spec = "";
                amount = n;
            }
            case "set" -> {
                ItemDraft.Parse parsed = ItemDraft.parse(n -> r.param(n, ""));
                if (!parsed.ok()) {
                    return fail(400, parsed.problem());
                }
                draft = parsed.draft();
                spec = draft.spec();
                String problem = enchantProblem(p, draft);
                if (problem != null) {
                    return fail(400, problem);
                }
                Integer n = PlayerEditRules.intIn(r.param("amount", "1"), 1, PlayerEditRules.MAX_STACK_LIMIT);
                if (n == null) {
                    return fail(400, "The amount must be a whole number from 1 to " + PlayerEditRules.MAX_STACK_LIMIT + ".");
                }
                amount = n;
            }
            default -> {
                return fail(400, "Unknown slot action.");
            }
        }
        String fSpec = spec;
        ItemDraft fDraft = draft;
        int fAmount = amount;
        PlayerEditPlatform.Change change = safe(() -> fDraft != null && !fDraft.isPlain() ? p.setSlot(player, slot.id(), fDraft, fAmount) : p.setSlot(player, slot.id(), fSpec, fAmount));
        h.audit("INVENTORY_SLOT_EDIT", "player=" + player + " slot=" + slot.id() + " op=" + op + " ok=" + change.ok()
                + " before=" + audit(change.before()) + " after=" + audit(change.after())
                + (spec != null && !spec.isEmpty() ? " spec=" + audit(spec) + draftAudit(draft) : "") + (change.ok() ? "" : " error=" + audit(change.message())), r.user(), r.clientIp());
        return result(change.ok(), change.message(), null);
    }

    private FeatureResponse swap(FeatureRequest r) {
        PlayerEditPlatform p = platform.get();
        FeatureHost h = host(r);
        if (p == null || h == null) {
            return fail(503, "Player editing is not available.");
        }
        if (!allowWrite(r)) {
            return fail(429, "Too many changes in a short time. Wait a minute.");
        }
        String player = r.param("player", "").trim();
        PlayerEditRules.Slot a = PlayerEditRules.parseSlot(r.param("a", ""));
        PlayerEditRules.Slot b = PlayerEditRules.parseSlot(r.param("b", ""));
        if (!PlayerEditRules.validPlayer(player)) {
            return fail(400, "Invalid player name.");
        }
        if (a == null || b == null) {
            return fail(400, "Unknown slot.");
        }
        if (a.id().equals(b.id())) {
            return fail(400, "Pick two different slots.");
        }
        PlayerEditPlatform.Change change = safe(() -> p.swapSlots(player, a.id(), b.id()));
        h.audit("INVENTORY_SLOT_SWAP", "player=" + player + " a=" + a.id() + " b=" + b.id() + " ok=" + change.ok() + " before=" + audit(change.before())
                + " after=" + audit(change.after()) + (change.ok() ? "" : " error=" + audit(change.message())), r.user(), r.clientIp());
        return result(change.ok(), change.message(), null);
    }

    private FeatureResponse give(FeatureRequest r) {
        PlayerEditPlatform p = platform.get();
        FeatureHost h = host(r);
        if (p == null || h == null) {
            return fail(503, "Player editing is not available.");
        }
        if (!allowWrite(r)) {
            return fail(429, "Too many changes in a short time. Wait a minute.");
        }
        String player = r.param("player", "").trim();
        if (!PlayerEditRules.validPlayer(player)) {
            return fail(400, "Invalid player name.");
        }
        ItemDraft.Parse parsed = ItemDraft.parse(n -> r.param(n, ""));
        if (!parsed.ok()) {
            return fail(400, parsed.problem());
        }
        ItemDraft draft = parsed.draft();
        if (draft.needsEdit() && !r.can(EDIT)) {
            h.audit("ACCESS_DENIED", "give with components player=" + player + " required=" + EDIT, r.user(), r.clientIp());
            return fail(403, "Giving items with components needs the right to edit inventories.");
        }
        String problem = enchantProblem(p, draft);
        if (problem != null) {
            return fail(400, problem);
        }
        Integer amount = PlayerEditRules.intIn(r.param("amount", "1"), 1, PlayerEditRules.MAX_GIVE);
        if (amount == null) {
            return fail(400, "The amount must be a whole number from 1 to " + PlayerEditRules.MAX_GIVE + ".");
        }
        boolean ender = "ender".equals(r.param("target", "inventory").trim().toLowerCase(Locale.ROOT));
        boolean drop = "1".equals(r.param("drop", "")) || "true".equalsIgnoreCase(r.param("drop", ""));
        PlayerEditPlatform.GiveResult result;
        try {
            result = draft.isPlain() ? p.give(player, ender, draft.spec(), amount, drop && !ender) : p.give(player, ender, draft, amount, drop && !ender);
        } catch (RuntimeException ex) {
            result = null;
        }
        if (result == null) {
            result = PlayerEditPlatform.GiveResult.fail("The server did not answer.");
        }
        h.audit(ender ? "GIVE_ENDERCHEST" : "GIVE_ITEM", "player=" + player + " spec=" + audit(draft.spec()) + draftAudit(draft) + " amount=" + amount + " ok=" + result.ok()
                + " given=" + result.given() + " dropped=" + result.dropped() + " not_given=" + result.notGiven()
                + (result.ok() ? "" : " error=" + audit(result.message())), r.user(), r.clientIp());
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("ok", result.ok());
        out.put("message", result.message());
        out.put("requested", amount);
        out.put("given", result.given());
        out.put("dropped", result.dropped());
        out.put("notGiven", result.notGiven());
        return FeatureResponse.json(McpJson.write(out)).withStatus(result.ok() ? 200 : 400);
    }

    private FeatureResponse stats(FeatureRequest r) {
        PlayerEditPlatform p = platform.get();
        if (p == null) {
            return fail(503, "Player editing is not available.");
        }
        if (!allowRead(r)) {
            return fail(429, "Too many requests. Wait a moment.");
        }
        String player = r.param("player", "").trim();
        if (!PlayerEditRules.validPlayer(player)) {
            return fail(400, "Invalid player name.");
        }
        PlayerEditPlatform.Stats s = statsOf(p, player);
        if (s == null) {
            return fail(404, "Player is not online.");
        }
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("ok", Boolean.TRUE);
        out.put("health", s.health());
        out.put("maxHealth", s.maxHealth());
        out.put("food", s.food());
        out.put("saturation", s.saturation());
        out.put("attributes", attributeList(s.attributes()));
        out.put("groups", groupList());
        out.put("presets", presetList());
        out.put("canEdit", r.can(STATS));
        return FeatureResponse.json(McpJson.write(out));
    }

    private FeatureResponse setStats(FeatureRequest r) {
        PlayerEditPlatform p = platform.get();
        FeatureHost h = host(r);
        if (p == null || h == null) {
            return fail(503, "Player editing is not available.");
        }
        if (!allowStat(r)) {
            return fail(429, "Too many changes in a short time. Wait a minute.");
        }
        String player = r.param("player", "").trim();
        if (!PlayerEditRules.validPlayer(player)) {
            return fail(400, "Invalid player name.");
        }
        Double health = null;
        Integer food = null;
        Double saturation = null;
        String hs = r.param("health", "").trim();
        String fs = r.param("food", "").trim();
        String ss = r.param("saturation", "").trim();
        if (!hs.isEmpty()) {
            health = PlayerEditRules.decimal(hs);
            if (health == null || health <= 0) {
                return fail(400, "Health must be above 0.");
            }
        }
        if (!fs.isEmpty()) {
            food = PlayerEditRules.intIn(fs, 0, PlayerEditRules.MAX_FOOD);
            if (food == null) {
                return fail(400, "The food level must be between 0 and " + PlayerEditRules.MAX_FOOD + ".");
            }
        }
        if (!ss.isEmpty()) {
            saturation = PlayerEditRules.decimal(ss);
            if (saturation == null || saturation < 0) {
                return fail(400, "Saturation must be 0 or more.");
            }
        }
        if (health == null && food == null && saturation == null) {
            return fail(400, "Nothing to change.");
        }
        Double fh = health;
        Integer ff = food;
        Double fsat = saturation;
        PlayerEditPlatform.Change change = safe(() -> p.setStats(player, fh, ff, fsat));
        h.audit("PLAYER_STATS_EDIT", "player=" + player + " ok=" + change.ok() + " before=" + audit(change.before()) + " after=" + audit(change.after())
                + (change.ok() ? "" : " error=" + audit(change.message())), r.user(), r.clientIp());
        Map<String, Object> extra = new LinkedHashMap<>();
        if (change.ok()) {
            PlayerEditPlatform.Stats s = statsOf(p, player);
            if (s != null) {
                extra.put("health", s.health());
                extra.put("maxHealth", s.maxHealth());
                extra.put("food", s.food());
                extra.put("saturation", s.saturation());
            }
        }
        return result(change.ok(), change.message(), extra);
    }

    private FeatureResponse setAttribute(FeatureRequest r) {
        PlayerEditPlatform p = platform.get();
        FeatureHost h = host(r);
        if (p == null || h == null) {
            return fail(503, "Player editing is not available.");
        }
        if (!allowStat(r)) {
            return fail(429, "Too many changes in a short time. Wait a minute.");
        }
        String player = r.param("player", "").trim();
        String key = r.param("key", "").trim().toLowerCase(Locale.ROOT);
        if (!PlayerEditRules.validPlayer(player)) {
            return fail(400, "Invalid player name.");
        }
        if (!PlayerEditRules.validAttributeKey(key)) {
            return fail(400, "Unknown attribute.");
        }
        Double base = PlayerEditRules.decimal(r.param("base", ""));
        if (base == null) {
            return fail(400, "The value must be a number.");
        }
        PlayerEditPlatform.Change change = safe(() -> p.setAttribute(player, key, base));
        h.audit("PLAYER_ATTRIBUTE_EDIT", "player=" + player + " attribute=" + key + " ok=" + change.ok() + " before=" + audit(change.before())
                + " after=" + audit(change.after()) + (change.ok() ? "" : " error=" + audit(change.message())), r.user(), r.clientIp());
        return result(change.ok(), change.message(), change.ok() ? changed(p, player, List.of(key)) : null);
    }

    /**
     * Several attributes at once: {@code changes=key=value,key=value} or {@code preset=giant}. Everything is checked first;
     * the answer carries the new values and {@code undo}, the old values in the same {@code changes} format.
     */
    private FeatureResponse setAttributes(FeatureRequest r) {
        PlayerEditPlatform p = platform.get();
        FeatureHost h = host(r);
        if (p == null || h == null) {
            return fail(503, "Player editing is not available.");
        }
        if (!allowStat(r)) {
            return fail(429, "Too many changes in a short time. Wait a minute.");
        }
        String player = r.param("player", "").trim();
        if (!PlayerEditRules.validPlayer(player)) {
            return fail(400, "Invalid player name.");
        }
        String presetId = r.param("preset", "").trim().toLowerCase(Locale.ROOT);
        Map<String, Double> values;
        int skipped = 0;
        if (!presetId.isEmpty()) {
            AttributeCatalog.Preset preset = AttributeCatalog.preset(presetId);
            if (preset == null) {
                return fail(400, "Unknown preset.");
            }
            PlayerEditPlatform.Stats s = statsOf(p, player);
            if (s == null) {
                return fail(404, "Player is not online.");
            }
            Map<String, double[]> available = new LinkedHashMap<>();
            for (PlayerEditPlatform.AttributeView a : s.attributes()) {
                available.put(a.key(), new double[] {a.min(), a.max()});
            }
            AttributeCatalog.Plan plan = AttributeCatalog.plan(preset, available);
            skipped = plan.skipped();
            values = new LinkedHashMap<>();
            for (AttributeCatalog.Step step : plan.steps()) {
                values.put(step.key(), step.value());
            }
            if (values.isEmpty()) {
                return fail(400, "This player has none of the attributes of the preset.");
            }
        } else {
            values = AttributeCatalog.parseChanges(r.param("changes", ""));
            if (values == null) {
                return fail(400, "The values must look like key=number.");
            }
            if (values.isEmpty()) {
                return fail(400, "Nothing to change.");
            }
        }
        Map<String, Double> fValues = values;
        PlayerEditPlatform.Change change = safe(() -> p.setAttributes(player, fValues));
        h.audit("PLAYER_ATTRIBUTE_EDIT", "player=" + player + (presetId.isEmpty() ? "" : " preset=" + presetId) + " attributes=" + values.size() + " ok=" + change.ok()
                + " before=" + audit(change.before()) + " after=" + audit(change.after()) + (change.ok() ? "" : " error=" + audit(change.message())), r.user(), r.clientIp());
        Map<String, Object> extra = new LinkedHashMap<>();
        if (change.ok()) {
            extra.putAll(changed(p, player, new ArrayList<>(values.keySet())));
            extra.put("undo", PlayerEditRules.tidyValues(change.before()));
            extra.put("skipped", skipped);
        }
        return result(change.ok(), change.message(), extra);
    }

    /** The page's own script and style, from the jar: {@code asset?f=<name>&v=<hash>} (the hash only busts caches). */
    private FeatureResponse asset(FeatureRequest r) {
        PlayerEditAssets.Asset a = PlayerEditAssets.get(r.param("f", ""));
        if (a == null) {
            return fail(404, "Unknown file.");
        }
        return FeatureResponse.binary(a.bytes(), a.contentType()).withHeader("cache-control", "private, max-age=31536000, immutable");
    }

    // ------------------------------------------------------------------ helpers

    static Map<String, Object> itemMap(PlayerEditPlatform.ItemView v) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("slot", v.slot());
        m.put("empty", v.empty());
        if (!v.empty()) {
            m.put("id", v.id());
            m.put("name", v.name());
            m.put("customName", v.customName());
            m.put("lore", v.lore());
            m.put("amount", v.amount());
            m.put("maxStack", v.maxStack());
            m.put("enchantments", v.enchantments());
            m.put("damage", v.damage());
            m.put("maxDamage", v.maxDamage());
            m.put("components", v.components());
            m.put("nameRuns", RichText.json(v.nameRuns()));
            m.put("loreRuns", RichText.jsonLines(v.loreRuns()));
            m.put("enchants", enchantList(v.enchants()));
            m.put("unbreakable", v.unbreakable());
        }
        return m;
    }

    static List<Object> enchantList(List<PlayerEditPlatform.EnchantView> list) {
        List<Object> out = new ArrayList<>();
        for (PlayerEditPlatform.EnchantView e : list) {
            out.add(McpJson.obj("id", e.id(), "name", e.name(), "level", e.level()));
        }
        return out;
    }

    /** Attributes with their panel facts (group, name, description, slider range) and the vanilla default. */
    static List<Object> attributeList(List<PlayerEditPlatform.AttributeView> list) {
        List<Object> out = new ArrayList<>();
        for (PlayerEditPlatform.AttributeView a : list) {
            AttributeCatalog.Meta m = AttributeCatalog.meta(a.key());
            Map<String, Object> o = new LinkedHashMap<>();
            o.put("key", a.key());
            o.put("base", a.base());
            o.put("value", a.value());
            o.put("min", a.min());
            o.put("max", a.max());
            o.put("default", AttributeCatalog.defaultFor(a.key(), a.defaultValue()));
            o.put("modifiers", a.modifiers());
            o.put("group", m.group());
            o.put("name", m.name());
            o.put("icon", m.icon());
            o.put("desc", m.description());
            o.put("note", m.note());
            o.put("unit", m.unit());
            o.put("known", m.known());
            o.put("softMin", m.softMin());
            o.put("softMax", m.softMax());
            o.put("step", m.step());
            out.add(o);
        }
        return out;
    }

    static List<Object> groupList() {
        List<Object> out = new ArrayList<>();
        for (String g : AttributeCatalog.GROUPS) {
            out.add(McpJson.obj("id", g, "name", AttributeCatalog.GROUP_NAMES.get(g)));
        }
        return out;
    }

    static List<Object> presetList() {
        List<Object> out = new ArrayList<>();
        for (AttributeCatalog.Preset p : AttributeCatalog.presets()) {
            Map<String, Object> values = new LinkedHashMap<>();
            p.values().forEach(values::put);
            out.add(McpJson.obj("id", p.id(), "name", p.name(), "icon", p.icon(), "desc", p.description(), "values", values));
        }
        return out;
    }

    private PlayerEditPlatform.Stats statsOf(PlayerEditPlatform p, String player) {
        try {
            return p.stats(player);
        } catch (RuntimeException ex) {
            return null;
        }
    }

    /** The fresh values of {@code keys} plus the player's health, for the panel to show what really happened (clamps included). */
    private Map<String, Object> changed(PlayerEditPlatform p, String player, List<String> keys) {
        Map<String, Object> extra = new LinkedHashMap<>();
        PlayerEditPlatform.Stats s = statsOf(p, player);
        if (s == null) {
            return extra;
        }
        List<PlayerEditPlatform.AttributeView> views = new ArrayList<>();
        for (PlayerEditPlatform.AttributeView a : s.attributes()) {
            for (String k : keys) {
                if (PlayerEditRules.sameAttribute(a.key(), k)) {
                    views.add(a);
                    break;
                }
            }
        }
        extra.put("attributes", attributeList(views));
        extra.put("health", s.health());
        extra.put("maxHealth", s.maxHealth());
        return extra;
    }

    /** Audit text of the customization of a draft: " name=.. lore_lines=2 ench=.. unsafe unbreakable stack=99". */
    private static String draftAudit(ItemDraft d) {
        if (d == null || d.isPlain()) {
            return "";
        }
        StringBuilder b = new StringBuilder();
        if (!d.name().isEmpty()) {
            b.append(" name=").append(audit(d.name()));
        }
        if (!d.lore().isEmpty()) {
            b.append(" lore_lines=").append(d.lore().size());
        }
        if (!d.enchants().isEmpty()) {
            b.append(" ench=").append(audit(ItemDraft.enchantText(d.enchants()))).append(d.unsafe() ? " unsafe" : "");
        }
        if (d.unbreakable()) {
            b.append(" unbreakable");
        }
        if (d.stackSize() != null) {
            b.append(" stack=").append(d.stackSize());
        }
        return b.toString();
    }

    private FeatureHost host(FeatureRequest r) {
        return host != null ? host : r.host();
    }

    private boolean allowRead(FeatureRequest r) {
        return readLimits.computeIfAbsent(String.valueOf(r.user()), u -> new Limiter(480, 60_000L, clock)).allow();
    }

    private boolean allowWrite(FeatureRequest r) {
        return writeLimits.computeIfAbsent(String.valueOf(r.user()), u -> new Limiter(60, 60_000L, clock)).allow();
    }

    /** Vitals and attributes have their own, wider bucket: a slider drag is many small edits. */
    private boolean allowStat(FeatureRequest r) {
        return statLimits.computeIfAbsent(String.valueOf(r.user()), u -> new Limiter(150, 60_000L, clock)).allow();
    }

    private static PlayerEditPlatform.Change safe(Supplier<PlayerEditPlatform.Change> call) {
        try {
            PlayerEditPlatform.Change c = call.get();
            return c == null ? PlayerEditPlatform.Change.fail("The server did not answer.") : c;
        } catch (RuntimeException ex) {
            return PlayerEditPlatform.Change.fail("The server did not answer.");
        }
    }

    static String audit(String text) {
        String t = PlayerEditRules.plain(text, 200).replace(' ', '_');
        return t.isEmpty() ? "-" : t;
    }

    static FeatureResponse result(boolean ok, String message, Map<String, Object> extra) {
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("ok", ok);
        out.put("message", message == null ? "" : message);
        if (extra != null) {
            out.putAll(extra);
        }
        return FeatureResponse.json(McpJson.write(out)).withStatus(ok ? 200 : 400);
    }

    static FeatureResponse fail(int status, String message) {
        return FeatureResponse.json("{\"ok\":false,\"message\":" + FeatureResponse.quote(message) + "}").withStatus(status);
    }
}
