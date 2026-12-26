package dash.playeredit;

import dash.feature.FeatureHost;
import dash.feature.FeatureModule;
import dash.feature.FeatureRequest;
import dash.feature.FeatureResponse;
import dash.mcp.McpJson;
import dash.ops.Limiter;
import dash.web.M3;

import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.LongSupplier;
import java.util.function.Supplier;

/**
 * The entity page: a live overview of every loaded entity with summary tiles, a filter bar, rows with the game's own names,
 * health and position, multi-select, a map, cleanup suggestions and the removal of many entities. The page itself is a
 * mount point plus a script ({@link EntitiesPage}); the data comes from the JSON endpoints below and in {@link EntityTools},
 * which read the game on the server thread in bounded batches.
 *
 * <p>With {@link #MANAGE} an operator can remove entities (one, a selection of at most {@link EntityRules#MAX_BULK}, or
 * everything an {@link EntitySelection} counted and the operator confirmed); teleporting a player to an entity additionally
 * needs {@link #TELEPORT}. Players are never removed. Every change is rate limited and audited with its counts.
 */
public final class EntitiesModule implements FeatureModule {
    public static final String ID = "entities";
    public static final String READ = "dash.web.entities.read";
    public static final String MANAGE = "dash.web.entities.manage";
    /** Teleporting a player additionally needs the panel's teleport right. */
    public static final String TELEPORT = "dash.web.players.moderate";
    public static final String PAGE = "/entities";

    private static final PlayerEditPlatform.EntityScan NOTHING = new PlayerEditPlatform.EntityScan(List.of(), 0, false, List.of());

    private final Supplier<PlayerEditPlatform> platform;
    private final LongSupplier clock;
    private final Map<String, Limiter> scanLimits = new ConcurrentHashMap<>();
    private final Map<String, Limiter> writeLimits = new ConcurrentHashMap<>();
    private final EntityTools tools;
    private final EntityScans scans;
    private volatile FeatureHost host;

    public EntitiesModule() {
        this(PlayerEditPlatform.Holder::current, System::currentTimeMillis);
    }

    /** Tests pass a fake platform and clock. */
    public EntitiesModule(Supplier<PlayerEditPlatform> platform, LongSupplier clock) {
        this.platform = platform;
        this.clock = clock;
        this.scans = new EntityScans(clock);
        this.tools = new EntityTools(platform, clock, this::host, scans);
    }

    @Override
    public String id() {
        return ID;
    }

    @Override
    public String displayName() {
        return "Entities";
    }

    @Override
    public void onEnable(FeatureHost featureHost) {
        this.host = featureHost;
    }

    @Override
    public void onDisable() {
        tools.stop();
    }

    @Override
    public List<Route> routes() {
        return List.of(Route.get(PAGE, READ, this::page));
    }

    @Override
    public List<ApiEndpoint> apiEndpoints() {
        return List.of(
                ApiEndpoint.get("list", READ, this::list),
                ApiEndpoint.get("summary", READ, this::summary),
                ApiEndpoint.get("entity", READ, tools::entity),
                ApiEndpoint.get("map", READ, tools::map),
                ApiEndpoint.get("tiles", READ, tools::tiles),
                ApiEndpoint.get("ground", TELEPORT, tools::ground),
                ApiEndpoint.get("suggest", READ, tools::suggest),
                ApiEndpoint.get("job", READ, tools::job),
                ApiEndpoint.get("asset", READ, EntitiesPage::asset),
                ApiEndpoint.post("teleport", MANAGE, this::teleport),
                ApiEndpoint.post("remove", MANAGE, this::remove),
                ApiEndpoint.post("remove-many", MANAGE, this::removeMany),
                ApiEndpoint.post("plan", MANAGE, tools::plan),
                ApiEndpoint.post("plan-suggestion", MANAGE, tools::planSuggestion),
                ApiEndpoint.post("run", MANAGE, tools::run),
                ApiEndpoint.post("cancel", MANAGE, tools::cancel));
    }

    @Override
    public List<NavItem> navItems() {
        return List.of(NavItem.of("Entities", PAGE, "pets", READ).inGroup("Server"));
    }

    @Override
    public List<String> translations() {
        return TEXTS;
    }

    // ------------------------------------------------------------------ page

    private FeatureResponse page(FeatureRequest r) {
        if (platform.get() == null) {
            return FeatureResponse.page("Entities", M3.banner("info", "The entity list is not available right now.", "info"));
        }
        boolean manage = r.can(MANAGE);
        return FeatureResponse.page("Entities", EntitiesPage.html(manage, manage && r.can(TELEPORT), r.user()));
    }

    // ------------------------------------------------------------------ JSON: reading

    /**
     * One scan, three answers: the page of rows for the filter, the summary of everything loaded (tiles, type picker,
     * cleanup centres) and, on request ({@code ids=1}), the ids of the removable matches for "select all".
     */
    private FeatureResponse list(FeatureRequest r) {
        PlayerEditPlatform p = platform.get();
        if (p == null) {
            return PlayerEditModule.fail(503, "The entity list is not available.");
        }
        if (!limit(scanLimits, r, 40, 60_000L)) {
            return PlayerEditModule.fail(429, "Too many requests. Wait a moment.");
        }
        EntityRules.Filter f = filter(r);
        EntityScans.Shared shared = scans.all(p);
        PlayerEditPlatform.EntityScan all = shared == null ? NOTHING : shared.scan();
        PlayerEditPlatform.EntityScan source = all;
        if (all.truncated() && (!f.world().isEmpty() || !f.type().isEmpty())) {
            // the first scan stopped at the cap: read again with the world and type pushed down to reach the rest
            source = scan(p, f.world(), f.type());
        }
        EntityRules.Page page = EntityRules.page(source.entities(), f);
        EntityRules.Summary summary = EntityRules.summarize(all, f.world());
        List<Object> rows = new ArrayList<>();
        for (PlayerEditPlatform.EntityView e : page.items()) {
            rows.add(entityMap(e));
        }
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("ok", Boolean.TRUE);
        out.put("total", page.total());
        out.put("removable", page.removable());
        out.put("page", page.page());
        out.put("pages", page.pages());
        out.put("size", f.size());
        out.put("seen", all.seen());
        out.put("truncated", all.truncated());
        out.put("scanMs", shared == null ? 0L : shared.millis());
        out.put("worlds", all.worlds());
        out.put("entities", rows);
        out.put("summary", summaryMap(summary));
        out.put("online", onlinePlayers(r));
        if ("1".equals(r.query("ids"))) {
            List<PlayerEditPlatform.EntityView> picked = EntityRules.removableViews(source.entities(), f, EntityRules.MAX_BULK);
            List<String> ids = new ArrayList<>();
            List<Map<String, Object>> info = new ArrayList<>();
            for (PlayerEditPlatform.EntityView e : picked) {
                ids.add(e.id());
                info.add(entityMap(e));
            }
            out.put("ids", ids);
            out.put("picked", info);
        }
        return FeatureResponse.json(McpJson.write(out));
    }

    /** The aggregation alone (counts per category, type, world, online players); {@code world} limits the type counts. */
    private FeatureResponse summary(FeatureRequest r) {
        PlayerEditPlatform p = platform.get();
        if (p == null) {
            return PlayerEditModule.fail(503, "The entity list is not available.");
        }
        if (!limit(scanLimits, r, 40, 60_000L)) {
            return PlayerEditModule.fail(429, "Too many requests. Wait a moment.");
        }
        String world = r.query("world") == null ? "" : r.query("world").trim();
        if (!world.isEmpty() && !PlayerEditRules.validWorld(world)) {
            world = "";
        }
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("ok", Boolean.TRUE);
        EntityScans.Shared shared = scans.all(p);
        out.put("summary", summaryMap(EntityRules.summarize(shared == null ? NOTHING : shared.scan(), world)));
        return FeatureResponse.json(McpJson.write(out));
    }

    // ------------------------------------------------------------------ JSON: changing

    private FeatureResponse teleport(FeatureRequest r) {
        PlayerEditPlatform p = platform.get();
        FeatureHost h = host(r);
        if (p == null || h == null) {
            return PlayerEditModule.fail(503, "The entity list is not available.");
        }
        if (!r.can(TELEPORT)) {
            h.audit("ACCESS_DENIED", "entity teleport required=" + TELEPORT, r.user(), r.clientIp());
            return PlayerEditModule.fail(403, "Teleporting players needs the right to teleport and freeze players.");
        }
        if (!limit(writeLimits, r, 30, 60_000L)) {
            return PlayerEditModule.fail(429, "Too many changes in a short time. Wait a minute.");
        }
        String player = r.param("player", "").trim();
        String id = PlayerEditRules.entityId(r.param("id", "").trim());
        if (!PlayerEditRules.validPlayer(player)) {
            return PlayerEditModule.fail(400, "Choose an online player to teleport.");
        }
        if (id == null) {
            return PlayerEditModule.fail(400, "Unknown entity.");
        }
        PlayerEditPlatform.Change c = safe(() -> p.teleportToEntity(player, id));
        scans.drop();
        h.audit("ENTITY_TELEPORT", "player=" + player + " entity=" + id + " ok=" + c.ok() + " from=" + PlayerEditModule.audit(c.before())
                + " to=" + PlayerEditModule.audit(c.after()) + (c.ok() ? "" : " error=" + PlayerEditModule.audit(c.message())), r.user(), r.clientIp());
        return PlayerEditModule.result(c.ok(), c.message(), null);
    }

    private FeatureResponse remove(FeatureRequest r) {
        PlayerEditPlatform p = platform.get();
        FeatureHost h = host(r);
        if (p == null || h == null) {
            return PlayerEditModule.fail(503, "The entity list is not available.");
        }
        if (!limit(writeLimits, r, 30, 60_000L)) {
            return PlayerEditModule.fail(429, "Too many changes in a short time. Wait a minute.");
        }
        String id = PlayerEditRules.entityId(r.param("id", "").trim());
        if (id == null) {
            return PlayerEditModule.fail(400, "Unknown entity.");
        }
        PlayerEditPlatform.Change c = safe(() -> p.removeEntity(id));
        scans.drop();
        h.audit("ENTITY_REMOVE", "entity=" + id + " ok=" + c.ok() + " before=" + PlayerEditModule.audit(c.before())
                + (c.ok() ? "" : " error=" + PlayerEditModule.audit(c.message())), r.user(), r.clientIp());
        return PlayerEditModule.result(c.ok(), c.message(), null);
    }

    /** Removes the selection of the page: at most {@link EntityRules#MAX_BULK} ids, players are skipped and counted. */
    private FeatureResponse removeMany(FeatureRequest r) {
        PlayerEditPlatform p = platform.get();
        FeatureHost h = host(r);
        if (p == null || h == null) {
            return PlayerEditModule.fail(503, "The entity list is not available.");
        }
        List<String> ids = EntityRules.ids(r.param("ids", ""));
        if (ids == null) {
            return PlayerEditModule.fail(400, "Select between 1 and " + EntityRules.MAX_BULK + " entities.");
        }
        if (!limit(writeLimits, r, 30, 60_000L)) {
            return PlayerEditModule.fail(429, "Too many changes in a short time. Wait a minute.");
        }
        PlayerEditPlatform.BulkRemove b = safeBulk(() -> p.removeEntities(ids));
        scans.drop();
        h.audit("ENTITY_REMOVE_MANY", "requested=" + ids.size() + " removed=" + b.removed() + " missing=" + b.missing() + " players=" + b.players()
                + " ok=" + b.ok() + " types=" + PlayerEditModule.audit(b.tally()) + (b.ok() ? "" : " error=" + PlayerEditModule.audit(b.message())), r.user(), r.clientIp());
        if (!b.ok()) {
            return PlayerEditModule.result(false, b.message(), null);
        }
        if (b.removed() >= 10) {
            h.notifyStaff("Entities removed", r.user() + " removed " + b.removed() + " selected entities (" + b.tally() + ").", FeatureHost.Severity.INFO);
        }
        Map<String, Object> extra = new LinkedHashMap<>();
        extra.put("removed", b.removed());
        extra.put("missing", b.missing());
        extra.put("players", b.players());
        return PlayerEditModule.result(true, bulkMessage(b), extra);
    }

    /** "Removed 12 entities." plus what did not happen: gone already, players skipped. */
    static String bulkMessage(PlayerEditPlatform.BulkRemove b) {
        StringBuilder m = new StringBuilder(b.removed() == 1 ? "Removed 1 entity." : "Removed " + b.removed() + " entities.");
        if (b.missing() > 0) {
            m.append(b.missing() == 1 ? " 1 was already gone." : " " + b.missing() + " were already gone.");
        }
        if (b.players() > 0) {
            m.append(b.players() == 1 ? " 1 player was skipped." : " " + b.players() + " players were skipped.");
        }
        return m.toString();
    }

    // ------------------------------------------------------------------ links

    /** The link the lag detective puts on an entity suspect: the world (and the type when known), sorted by chunk. */
    public static String filterLink(String world, String type) {
        StringBuilder b = new StringBuilder(PAGE).append("?sort=chunk");
        if (world != null && PlayerEditRules.validWorld(world)) {
            b.append("&world=").append(enc(world));
        }
        String t = PlayerEditRules.typeFilter(type);
        if (t != null && !t.isEmpty()) {
            b.append("&type=").append(enc(t));
        }
        return b.toString();
    }

    private static String enc(String s) {
        return URLEncoder.encode(s, StandardCharsets.UTF_8);
    }

    // ------------------------------------------------------------------ helpers

    private EntityRules.Filter filter(FeatureRequest r) {
        String text = r.query("q");
        if (text == null || text.isBlank()) {
            text = r.query("name");
        }
        return EntityRules.filter(r.query("world"), r.query("type"), text, r.query("cat"), r.query("sort"), r.query("dir"), r.query("page"), r.query("size"));
    }

    private static PlayerEditPlatform.EntityScan scan(PlayerEditPlatform p, String world, String type) {
        try {
            PlayerEditPlatform.EntityScan s = p.entities(world, type, PlayerEditRules.ENTITY_SCAN_CAP);
            return s == null ? NOTHING : s;
        } catch (RuntimeException ex) {
            return NOTHING;
        }
    }

    static Map<String, Object> entityMap(PlayerEditPlatform.EntityView e) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("id", e.id());
        m.put("type", e.type());
        m.put("label", e.label());
        m.put("name", e.name());
        m.put("category", e.category());
        m.put("egg", e.egg());
        m.put("world", e.world());
        m.put("x", e.x());
        m.put("y", e.y());
        m.put("z", e.z());
        m.put("chunkX", e.chunkX());
        m.put("chunkZ", e.chunkZ());
        m.put("ageTicks", e.ageTicks());
        m.put("health", Double.isNaN(e.health()) ? null : e.health());
        m.put("maxHealth", Double.isNaN(e.health()) || Double.isNaN(e.maxHealth()) || e.maxHealth() <= 0 ? null : e.maxHealth());
        m.put("detail", e.detail());
        m.put("player", e.player());
        EntityTraits t = e.traits();
        if (!t.equals(EntityTraits.NONE)) {
            m.put("flags", t.flags());
            m.put("variant", t.variant());
            m.put("item", t.item());
            m.put("amount", t.amount());
            m.put("scale", t.size());
        }
        return m;
    }

    static Map<String, Object> summaryMap(EntityRules.Summary s) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("total", s.total());
        m.put("seen", s.seen());
        m.put("truncated", s.truncated());
        m.put("categories", new LinkedHashMap<String, Object>(s.categories()));
        List<Object> types = new ArrayList<>();
        for (EntityRules.TypeStat t : s.types()) {
            Map<String, Object> o = new LinkedHashMap<>();
            o.put("type", t.type());
            o.put("label", t.label());
            o.put("category", t.category());
            o.put("egg", t.egg());
            o.put("count", t.count());
            types.add(o);
        }
        m.put("types", types);
        m.put("typeCount", s.typeCount());
        List<Object> worlds = new ArrayList<>();
        for (EntityRules.WorldStat w : s.worlds()) {
            Map<String, Object> o = new LinkedHashMap<>();
            o.put("name", w.name());
            o.put("count", w.count());
            worlds.add(o);
        }
        m.put("worlds", worlds);
        List<Object> players = new ArrayList<>();
        for (EntityRules.PlayerPos p : s.players()) {
            Map<String, Object> o = new LinkedHashMap<>();
            o.put("name", p.name());
            o.put("world", p.world());
            o.put("x", p.x());
            o.put("y", p.y());
            o.put("z", p.z());
            players.add(o);
        }
        m.put("players", players);
        return m;
    }

    /** "45s", "12m 3s", "5h 2m", "3d 4h" from game ticks. */
    public static String age(long ticks) {
        long s = Math.max(0, ticks) / 20;
        if (s < 60) {
            return s + "s";
        }
        if (s < 3600) {
            return (s / 60) + "m " + (s % 60) + "s";
        }
        if (s < 86_400) {
            return (s / 3600) + "h " + (s % 3600 / 60) + "m";
        }
        return (s / 86_400) + "d " + (s % 86_400 / 3600) + "h";
    }

    private List<String> onlinePlayers(FeatureRequest r) {
        FeatureHost h = host(r);
        return h == null ? List.of() : safeList(h::onlinePlayers);
    }

    private FeatureHost host(FeatureRequest r) {
        return host != null ? host : r.host();
    }

    private boolean limit(Map<String, Limiter> limits, FeatureRequest r, int max, long window) {
        return limits.computeIfAbsent(String.valueOf(r.user()), u -> new Limiter(max, window, clock)).allow();
    }

    private static List<String> safeList(Supplier<List<String>> s) {
        try {
            List<String> l = s.get();
            return l == null ? List.of() : l;
        } catch (RuntimeException ex) {
            return List.of();
        }
    }

    private static PlayerEditPlatform.Change safe(Supplier<PlayerEditPlatform.Change> call) {
        try {
            PlayerEditPlatform.Change c = call.get();
            return c == null ? PlayerEditPlatform.Change.fail("The server did not answer.") : c;
        } catch (RuntimeException ex) {
            return PlayerEditPlatform.Change.fail("The server did not answer.");
        }
    }

    private static PlayerEditPlatform.BulkRemove safeBulk(Supplier<PlayerEditPlatform.BulkRemove> call) {
        try {
            PlayerEditPlatform.BulkRemove b = call.get();
            return b == null ? PlayerEditPlatform.BulkRemove.fail("The server did not answer.") : b;
        } catch (RuntimeException ex) {
            return PlayerEditPlatform.BulkRemove.fail("The server did not answer.");
        }
    }

    /** The page's texts (the file next to the script) plus every message the endpoints send. */
    static final List<String> TEXTS = texts();

    private static List<String> texts() {
        List<String> all = new ArrayList<>(List.of("Entities", "The entity list is not available.", "The entity list is not available right now.",
                "The entity list needs JavaScript.", "Too many requests. Wait a moment.", "Too many changes in a short time. Wait a minute.",
                "Teleporting players needs the right to teleport and freeze players.",
                "Choose an online player to teleport.", "Unknown entity.", "Choose a world.", "The centre must be two numbers inside the world.",
                "Select between 1 and 200 entities.", "The server did not answer.", "Entity removed.", "Teleported.",
                "Entity not found.", "The entity is in another world than the player.", "Player is not online.", "Removed {0} entities.", "World not found.",
                "Removed 1 entity.", "{0} were already gone.", "1 was already gone.", "{0} players were skipped.", "1 player was skipped.",
                "Removing the selection is not available on this server.", "The server refused the teleport."));
        all.addAll(EntityTools.TEXTS);
        all.addAll(EntityTools.teleportTexts());
        for (String s : EntitiesPage.texts()) {
            if (!all.contains(s)) {
                all.add(s);
            }
        }
        return List.copyOf(all);
    }
}
