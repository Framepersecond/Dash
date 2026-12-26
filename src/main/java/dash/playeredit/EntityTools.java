package dash.playeredit;

import dash.feature.FeatureHost;
import dash.feature.FeatureRequest;
import dash.feature.FeatureResponse;
import dash.mcp.McpJson;
import dash.ops.Limiter;

import java.util.ArrayList;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.locks.ReentrantLock;
import java.util.function.Function;
import java.util.function.LongSupplier;
import java.util.function.Predicate;
import java.util.function.Supplier;

/**
 * The map, the cleanup suggestions and the removal of many entities behind the entity page.
 *
 * <p>Every removal has two steps: a plan counts exactly what would go (and what a protection keeps) and remembers those ids for
 * a few minutes, running the plan removes these ids and nothing else. There is one run at a time for the whole server; it is
 * spread over ticks ({@link EntityRemoval}), can be cancelled and leaves one audit entry with all numbers.
 */
final class EntityTools {
    static final long PLAN_MILLIS = 5 * 60_000L;
    /** Runs per user in ten minutes (each one was counted and confirmed). */
    static final int RUNS = 15;
    private static final int SUGGEST_CAP = 100_000;
    private static final int TILES_PER_REQUEST = 12;
    private static final int MAX_TILE_LIST = 2_000;
    /** The widest map the teleport page may ask for, in blocks. */
    public static final int TELEPORT_SPAN = 1_024;
    private static final long TELEPORT_TILE_MILLIS = 10_000L;
    private static final int SNAPSHOTS = 6;
    private static final int NOTIFY_FROM = 10;

    private final Supplier<PlayerEditPlatform> platform;
    private final LongSupplier clock;
    private final Function<FeatureRequest, FeatureHost> hosts;
    private final Map<String, Limiter> readLimits = new ConcurrentHashMap<>();
    private final Map<String, Limiter> tileLimits = new ConcurrentHashMap<>();
    private final Map<String, Limiter> standLimits = new ConcurrentHashMap<>();
    private final Map<String, Limiter> suggestLimits = new ConcurrentHashMap<>();
    private final Map<String, Limiter> planLimits = new ConcurrentHashMap<>();
    private final Map<String, Limiter> runLimits = new ConcurrentHashMap<>();
    private final Map<String, Plan> plans = new ConcurrentHashMap<>();
    private final Map<String, EntityCleanup.Report> reports = new ConcurrentHashMap<>();
    private final EntityMapTiles tiles = new EntityMapTiles();
    private final ReentrantLock sampling = new ReentrantLock();
    private final Map<Long, List<String>> snapshots = new LinkedHashMap<>() {
        @Override
        protected boolean removeEldestEntry(Map.Entry<Long, List<String>> eldest) {
            return size() > SNAPSHOTS;
        }
    };
    private long snapshotSeq;
    private final EntityScans scans;
    private volatile EntityRemoval job;

    /** A counted removal waiting for its confirmation. */
    private record Plan(String id, String user, long at, List<String> ids, Predicate<PlayerEditPlatform.EntityView> allowed, String describe) {
    }

    EntityTools(Supplier<PlayerEditPlatform> platform, LongSupplier clock, Function<FeatureRequest, FeatureHost> hosts, EntityScans scans) {
        this.scans = scans;
        this.platform = platform;
        this.clock = clock;
        this.hosts = hosts;
    }

    void stop() {
        EntityRemoval j = job;
        if (j != null) {
            j.cancel("shutdown");
        }
        plans.clear();
        reports.clear();
    }

    // ------------------------------------------------------------------ reading

    /** One entity with its current state: by {@code id}, or by {@code snap} and {@code i} (its place in a map answer). */
    FeatureResponse entity(FeatureRequest r) {
        PlayerEditPlatform p = platform.get();
        if (p == null) {
            return unavailable();
        }
        String id = PlayerEditRules.entityId(r.query("id") == null ? "" : r.query("id").trim());
        if (id == null && r.query("snap") != null) {
            Integer snap = PlayerEditRules.intIn(r.query("snap"), 0, 999_999_999);
            Integer i = PlayerEditRules.intIn(r.query("i"), 0, PlayerEditRules.ENTITY_SCAN_CAP);
            synchronized (snapshots) {
                List<String> ids = snap == null ? null : snapshots.get((long) snap);
                if (ids == null) {
                    return PlayerEditModule.fail(410, "The map is out of date. Refresh it.");
                }
                id = i == null || i >= ids.size() ? null : ids.get(i);
            }
        }
        if (id == null) {
            return PlayerEditModule.fail(400, "Unknown entity.");
        }
        if (!limit(readLimits, r, 90)) {
            return tooMany();
        }
        String wanted = id;
        PlayerEditPlatform.EntityView e = quiet(() -> p.entity(wanted), null);
        if (e == null) {
            return PlayerEditModule.fail(404, "This entity is gone.");
        }
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("ok", Boolean.TRUE);
        m.put("entity", EntitiesModule.entityMap(e));
        String keep = EntityCleanup.untouchable(e);
        m.put("kept", keep == null ? "" : keep);
        return json(m);
    }

    /** The entities of one world that pass the list's filter as compact points, the players in it and the tiles that have ground. */
    FeatureResponse map(FeatureRequest r) {
        PlayerEditPlatform p = platform.get();
        if (p == null) {
            return unavailable();
        }
        String world = r.query("world") == null ? "" : r.query("world").trim();
        if (!PlayerEditRules.validWorld(world)) {
            return PlayerEditModule.fail(400, "Choose a world.");
        }
        if (!limit(readLimits, r, 90)) {
            return tooMany();
        }
        PlayerEditPlatform.EntityScan scan = quiet(() -> scans.world(p, world), null);
        if (scan == null) {
            return PlayerEditModule.fail(503, "The server did not answer.");
        }
        EntityRules.Filter f = EntityRules.filter(world, r.query("type"), r.query("q"), r.query("cat"), "", "", "", "");
        Map<String, Integer> typeIndex = new LinkedHashMap<>();
        List<Object> types = new ArrayList<>();
        List<Object> points = new ArrayList<>();
        List<Object> players = new ArrayList<>();
        List<String> ids = new ArrayList<>();
        for (PlayerEditPlatform.EntityView e : scan.entities()) {
            if (e.player()) {
                Map<String, Object> o = new LinkedHashMap<>();
                o.put("name", e.name());
                o.put("x", round(e.x()));
                o.put("y", Math.round(e.y()));
                o.put("z", round(e.z()));
                o.put("id", e.id());
                players.add(o);
                continue;
            }
            if (!EntityRules.matches(e, f)) {
                continue;
            }
            Integer t = typeIndex.get(e.type());
            if (t == null) {
                t = typeIndex.size();
                typeIndex.put(e.type(), t);
                types.add(List.of(e.type(), e.label(), e.category()));
            }
            ids.add(e.id());
            points.add(List.of(t, round(e.x()), round(e.z())));
        }
        long snap;
        synchronized (snapshots) {
            snap = ++snapshotSeq;
            snapshots.put(snap, ids);
        }
        long[] chunks = quiet(() -> p.loadedChunks(world), new long[0]);
        List<Object> tileList = new ArrayList<>();
        for (int[] t : EntityMapTiles.tilesOf(chunks, MAX_TILE_LIST)) {
            tileList.add(List.of(t[0], t[1]));
        }
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("ok", Boolean.TRUE);
        m.put("world", world);
        m.put("snap", snap);
        m.put("types", types);
        m.put("points", points);
        m.put("players", players);
        m.put("tiles", tileList);
        m.put("chunks", chunks.length);
        m.put("truncated", scan.truncated());
        return json(m);
    }

    /** The ground of up to {@link #TILES_PER_REQUEST} tiles ({@code t=0,0;1,0}) as PNG in base64; only loaded chunks are drawn. */
    FeatureResponse tiles(FeatureRequest r) {
        PlayerEditPlatform p = platform.get();
        if (p == null) {
            return unavailable();
        }
        String world = r.query("world") == null ? "" : r.query("world").trim();
        if (!PlayerEditRules.validWorld(world)) {
            return PlayerEditModule.fail(400, "Choose a world.");
        }
        return pictures(r, p, world, EntityMapTiles.TTL_MILLIS);
    }

    /**
     * The ground for the map of the teleport page, for people who may teleport players (they need no right on the entity list).
     * With {@code x}, {@code z} and {@code span} (blocks) it answers which tiles of that square hold loaded chunks, nearest to the
     * middle first; with {@code t} it sends the pictures like {@link #tiles}, but never older than {@link #TELEPORT_TILE_MILLIS},
     * because the ground around a player who was just teleported has only now been loaded. With {@code stand=1} it answers at
     * which height somebody can stand at the block {@code x}, {@code z}, or why that is not known.
     */
    FeatureResponse ground(FeatureRequest r) {
        PlayerEditPlatform p = platform.get();
        if (p == null) {
            return PlayerEditModule.fail(503, "The map is not available on this server.");
        }
        String world = r.query("world") == null ? "" : r.query("world");
        if (world.isBlank() || world.length() > 128) { // only looked up among the worlds that exist, so any name may be asked for
            return PlayerEditModule.fail(400, "Choose a world.");
        }
        if (r.query("t") != null) {
            return pictures(r, p, world, TELEPORT_TILE_MILLIS);
        }
        int x = number(r.query("x"));
        int z = number(r.query("z"));
        if ("1".equals(r.query("stand"))) {
            return standing(r, p, world, x, z);
        }
        int span = number(r.query("span"));
        if (x == Integer.MIN_VALUE || z == Integer.MIN_VALUE || span < 1 || span > TELEPORT_SPAN) {
            return PlayerEditModule.fail(400, "The centre must be two numbers inside the world.");
        }
        if (!limit(readLimits, r, 90)) {
            return tooMany();
        }
        long[] chunks = quiet(() -> p.loadedChunks(world), null);
        if (chunks == null) {
            return PlayerEditModule.fail(503, "The server did not answer in time. It may be busy or still starting.");
        }
        int x1 = Math.floorDiv(x + span - 1, EntityMapTiles.SIZE);
        int z1 = Math.floorDiv(z + span - 1, EntityMapTiles.SIZE);
        int x0 = Math.floorDiv(x, EntityMapTiles.SIZE);
        int z0 = Math.floorDiv(z, EntityMapTiles.SIZE);
        List<Object> tileList = new ArrayList<>();
        EntityMapTiles.tilesOf(chunks, Integer.MAX_VALUE).stream()
                .filter(t -> t[0] >= x0 && t[0] <= x1 && t[1] >= z0 && t[1] <= z1)
                .sorted(java.util.Comparator.comparingInt(t -> Math.abs(2 * t[0] - x0 - x1) + Math.abs(2 * t[1] - z0 - z1)))
                .forEach(t -> tileList.add(List.of(t[0], t[1])));
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("ok", Boolean.TRUE);
        m.put("size", EntityMapTiles.SIZE);
        m.put("tiles", tileList);
        m.put("chunks", chunks.length);
        return json(m);
    }

    private FeatureResponse standing(FeatureRequest r, PlayerEditPlatform p, String world, int x, int z) {
        if (Math.abs((long) x) > 29_999_984L || Math.abs((long) z) > 29_999_984L) {
            return PlayerEditModule.fail(400, "The centre must be two numbers inside the world.");
        }
        if (!limit(standLimits, r, 180)) {
            return tooMany();
        }
        Integer y = quiet(() -> p.standing(world, x, z), null);
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("ok", Boolean.TRUE);
        m.put("found", y != null && y != EntityMapTiles.NO_PLACE);
        m.put("loaded", y != null);
        if (y != null && y != EntityMapTiles.NO_PLACE) {
            m.put("y", y);
        }
        return json(m);
    }

    /** A whole number inside the world, or {@link Integer#MIN_VALUE}. */
    private static int number(String s) {
        return s != null && s.matches("-?[0-9]{1,8}") ? Integer.parseInt(s) : Integer.MIN_VALUE;
    }

    private FeatureResponse pictures(FeatureRequest r, PlayerEditPlatform p, String world, long maxAge) {
        List<int[]> wanted = new ArrayList<>();
        for (String part : (r.query("t") == null ? "" : r.query("t")).split(";")) {
            if (part.matches("-?[0-9]{1,6},-?[0-9]{1,6}")) {
                String[] xz = part.split(",");
                wanted.add(new int[] {Integer.parseInt(xz[0]), Integer.parseInt(xz[1])});
            }
        }
        if (wanted.isEmpty() || wanted.size() > TILES_PER_REQUEST) {
            return PlayerEditModule.fail(400, "Choose a world.");
        }
        if (!limit(tileLimits, r, 180)) {
            return tooMany();
        }
        Map<String, Object> out = new LinkedHashMap<>();
        boolean busy = false;
        for (int[] t : wanted) {
            byte[] png = tiles.cached(world, t[0], t[1], clock.getAsLong(), maxAge);
            if (png == null) {
                png = sample(p, world, t[0], t[1], maxAge);
            }
            if (png == null) {
                busy = true; // somebody else is sampling: the page asks again for what is missing
                continue;
            }
            out.put(t[0] + "," + t[1], Base64.getEncoder().encodeToString(png));
        }
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("ok", Boolean.TRUE);
        m.put("tiles", out);
        m.put("busy", busy);
        return json(m);
    }

    /** One tile at a time for the whole server, so several open maps cannot add up on the server thread. */
    private byte[] sample(PlayerEditPlatform p, String world, int tx, int tz, long maxAge) {
        boolean mine = false;
        try {
            mine = sampling.tryLock(2, TimeUnit.SECONDS);
            if (!mine) {
                return null;
            }
            byte[] ready = tiles.cached(world, tx, tz, clock.getAsLong(), maxAge);
            if (ready != null) {
                return ready;
            }
            List<EntityMapTiles.Ground> ground = quiet(() -> p.ground(world, tx * EntityMapTiles.CHUNKS, tz * EntityMapTiles.CHUNKS, EntityMapTiles.CHUNKS), null);
            if (ground == null) {
                return null;
            }
            byte[] png = EntityMapTiles.png(tx, tz, ground);
            tiles.store(world, tx, tz, png, clock.getAsLong());
            return png;
        } catch (InterruptedException ex) {
            Thread.currentThread().interrupt();
            return null;
        } finally {
            if (mine) {
                sampling.unlock();
            }
        }
    }

    /** Looks at everything that is loaded and says what is worth cleaning up. */
    FeatureResponse suggest(FeatureRequest r) {
        PlayerEditPlatform p = platform.get();
        if (p == null) {
            return unavailable();
        }
        if (!limit(suggestLimits, r, 15)) {
            return tooMany();
        }
        long started = System.nanoTime();
        List<PlayerEditPlatform.EntityView> all = new ArrayList<>();
        EntityScans.Shared shared = scans.all(p);
        boolean complete;
        if (shared != null && !shared.scan().truncated() && !shared.scan().worlds().isEmpty()) {
            all.addAll(shared.scan().entities());
            complete = true;
        } else {
            complete = quiet(() -> p.visitEntities("", e -> {
                if (all.size() < SUGGEST_CAP) {
                    all.add(e);
                }
            }), Boolean.FALSE);
        }
        if (all.isEmpty() && !complete) {
            return PlayerEditModule.fail(503, "The server did not answer.");
        }
        EntityCleanup.Report report = EntityCleanup.analyse(all, quiet(p::deathSpots, List.of()));
        reports.put(user(r), report);
        List<Object> list = new ArrayList<>();
        for (EntityCleanup.Suggestion s : report.suggestions()) {
            Map<String, Object> o = new LinkedHashMap<>();
            o.put("id", s.id());
            o.put("kind", s.kind());
            o.put("world", s.world());
            o.put("x", Math.round(s.x()));
            o.put("y", Math.round(s.y()));
            o.put("z", Math.round(s.z()));
            o.put("radius", Math.ceil(s.radius()));
            o.put("type", s.type());
            o.put("label", s.label());
            o.put("category", s.category());
            o.put("count", s.count());
            o.put("remove", s.remove());
            o.put("keep", s.keep());
            o.put("minutes", s.ageMinutes());
            o.put("score", s.score());
            o.put("load", s.loadMs());
            o.put("mixed", s.mixed());
            o.put("playerNear", s.playerNear());
            List<Object> pts = new ArrayList<>();
            double step = Math.max(1, s.members().size() / (double) EntityCleanup.POINTS);
            for (double i = 0; i < s.members().size(); i += step) {
                PlayerEditPlatform.EntityView e = s.members().get((int) i);
                pts.add(List.of(round(e.x()), round(e.z())));
            }
            o.put("points", pts);
            list.add(o);
        }
        List<Object> alone = new ArrayList<>();
        for (EntityCleanup.LeftAlone a : report.leftAlone()) {
            Map<String, Object> o = new LinkedHashMap<>();
            o.put("reason", a.reason());
            o.put("kind", a.kind());
            o.put("world", a.world());
            o.put("x", Math.round(a.x()));
            o.put("z", Math.round(a.z()));
            o.put("count", a.count());
            alone.add(o);
        }
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("ok", Boolean.TRUE);
        m.put("suggestions", list);
        m.put("leftAlone", alone);
        m.put("kept", new LinkedHashMap<String, Object>(report.kept()));
        m.put("looked", report.looked());
        m.put("complete", complete);
        m.put("ms", (System.nanoTime() - started) / 1_000_000L);
        return json(m);
    }

    // ------------------------------------------------------------------ planning

    /** Counts exactly what a selection would remove and what its protections keep; nothing changes yet. */
    FeatureResponse plan(FeatureRequest r) {
        PlayerEditPlatform p = platform.get();
        if (p == null) {
            return unavailable();
        }
        EntitySelection.Parsed parsed = EntitySelection.parse(r.param("world", ""), r.param("scope", "area"), r.param("x", ""), r.param("z", ""), r.param("radius", ""),
                r.param("everything", ""), r.param("categories", ""), r.param("types", ""), r.param("unprotect", ""));
        if (parsed.problem() != null) {
            return PlayerEditModule.fail(400, parsed.problem());
        }
        if (!limit(planLimits, r, 120)) {
            return tooMany();
        }
        EntitySelection s = parsed.selection();
        EntitySelection.Counter c = new EntitySelection.Counter(s);
        if (!quiet(() -> p.visitEntities(s.world(), c::accept), Boolean.FALSE)) {
            // an incomplete count must not end up in a confirmation
            return PlayerEditModule.fail(503, "The server did not answer.");
        }
        // where the entity stands was confirmed with the count; what may have changed since then is its protection
        Plan plan = keep(new Plan(UUID.randomUUID().toString(), user(r), clock.getAsLong(), c.ids(), e -> !e.player() && s.protection(e) == null, s.describe()));
        Map<String, Object> m = planMap(plan);
        m.put("matching", c.matching());
        m.put("capped", c.capped());
        m.put("categories", new LinkedHashMap<String, Object>(c.categories()));
        m.put("kept", new LinkedHashMap<String, Object>(c.kept()));
        List<Object> types = new ArrayList<>();
        for (EntityRules.TypeStat t : c.types()) {
            Map<String, Object> o = new LinkedHashMap<>();
            o.put("type", t.type());
            o.put("label", t.label());
            o.put("category", t.category());
            o.put("count", t.count());
            types.add(o);
        }
        m.put("types", types);
        return json(m);
    }

    /** The plan of one suggestion from the user's last analysis, with the chosen rest and age. */
    FeatureResponse planSuggestion(FeatureRequest r) {
        EntityCleanup.Report report = reports.get(user(r));
        String id = r.param("id", "");
        EntityCleanup.Suggestion s = report == null ? null : report.suggestions().stream().filter(x -> x.id().equals(id)).findFirst().orElse(null);
        if (s == null) {
            return PlayerEditModule.fail(410, "This suggestion is out of date. Look again.");
        }
        Integer keep = PlayerEditRules.intIn(r.param("keep", String.valueOf(s.keep())), 0, EntityCleanup.MAX_KEEP);
        Integer minutes = PlayerEditRules.intIn(r.param("minutes", String.valueOf(s.ageMinutes())), 0, EntityCleanup.MAX_AGE_MINUTES);
        if (keep == null || minutes == null) {
            return PlayerEditModule.fail(400, "Choose what stays.");
        }
        if (!limit(planLimits, r, 120)) {
            return tooMany();
        }
        List<String> ids = new ArrayList<>();
        for (PlayerEditPlatform.EntityView e : EntityCleanup.pick(s.members(), s.kind(), keep, minutes)) {
            ids.add(e.id());
        }
        String describe = "suggestion=" + s.kind() + " world=" + s.world() + " x=" + Math.round(s.x()) + " z=" + Math.round(s.z()) + " radius=" + (int) Math.ceil(s.radius())
                + " found=" + s.count() + " keep=" + keep + " olderThanMinutes=" + minutes;
        return json(planMap(keep(new Plan(UUID.randomUUID().toString(), user(r), clock.getAsLong(), ids, e -> !e.player() && EntityCleanup.untouchable(e) == null, describe))));
    }

    private Plan keep(Plan plan) {
        long now = clock.getAsLong();
        plans.values().removeIf(x -> x.user.equals(plan.user) || now - x.at > PLAN_MILLIS);
        plans.put(plan.id, plan);
        return plan;
    }

    private static Map<String, Object> planMap(Plan plan) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("ok", Boolean.TRUE);
        m.put("plan", plan.id);
        m.put("count", plan.ids.size());
        return m;
    }

    // ------------------------------------------------------------------ running

    FeatureResponse run(FeatureRequest r) {
        PlayerEditPlatform p = platform.get();
        FeatureHost h = hosts.apply(r);
        if (p == null || h == null) {
            return unavailable();
        }
        Plan plan = plans.get(r.param("plan", ""));
        if (plan == null || !plan.user.equals(user(r)) || clock.getAsLong() - plan.at > PLAN_MILLIS) {
            return PlayerEditModule.fail(410, "The count is out of date. Count again.");
        }
        if (plan.ids.isEmpty()) {
            return PlayerEditModule.fail(400, "Nothing to remove.");
        }
        String reason = r.param("reason", "").trim();
        FeatureHost.Guard guard = h.checkGuardrails("entity_remove", r.user(), reason, Map.of("selection", plan.describe));
        if (guard != null && !guard.allowed()) {
            h.audit("ACTION_GUARDRAIL", "action=entity_remove actor=" + r.user() + " result=" + PlayerEditModule.audit(guard.message()), r.user(), r.clientIp());
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("ok", Boolean.FALSE);
            m.put("message", guard.message().isEmpty() ? "The guardrails did not allow this." : guard.message());
            m.put("reasonRequired", guard.reasonRequired());
            return json(m).withStatus(409);
        }
        String user = r.user();
        String ip = r.clientIp();
        synchronized (this) {
            EntityRemoval running = job;
            if (running != null && running.progress().running()) {
                return PlayerEditModule.fail(409, "A removal is already running. Wait until it is done or cancel it.");
            }
            if (!limit(runLimits, r, RUNS, 10 * 60_000L)) {
                return PlayerEditModule.fail(429, "Too many removals in a short time. Wait a few minutes.");
            }
            plans.remove(plan.id);
            job = new EntityRemoval(p, user, plan.ids, plan.allowed, end -> {
                scans.drop();
                finished(h, plan, end, user, ip, reason);
            });
            Thread t = new Thread(job, "dash-entity-removal");
            t.setDaemon(true);
            t.start();
        }
        return job(r);
    }

    private static void finished(FeatureHost h, Plan plan, EntityRemoval.Progress end, String user, String ip, String reason) {
        StringBuilder types = new StringBuilder();
        end.types().entrySet().stream().sorted(Map.Entry.<String, Integer>comparingByValue().reversed().thenComparing(Map.Entry.comparingByKey())).limit(12)
                .forEach(t -> types.append(types.length() == 0 ? "" : ", ").append(t.getKey()).append(" x").append(t.getValue()));
        h.audit("ENTITY_REMOVE_BULK", plan.describe + " counted=" + end.total() + " removed=" + end.removed() + " gone=" + end.missing() + " kept=" + end.skipped()
                + " result=" + end.state() + (end.cancelledBy().isEmpty() ? "" : " cancelledBy=" + PlayerEditModule.audit(end.cancelledBy()))
                + (reason.isEmpty() ? "" : " reason=" + PlayerEditModule.audit(reason)) + " types=" + PlayerEditModule.audit(types.toString()), user, ip);
        if (end.removed() >= NOTIFY_FROM) {
            h.notifyStaff("Entities removed", user + " removed " + end.removed() + " entities (" + types + ").", FeatureHost.Severity.INFO);
        }
    }

    /** The current or last run. */
    FeatureResponse job(FeatureRequest r) {
        EntityRemoval j = job;
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("ok", Boolean.TRUE);
        if (j == null) {
            m.put("state", "none");
            return json(m);
        }
        EntityRemoval.Progress p = j.progress();
        m.put("state", p.state());
        m.put("user", p.user());
        m.put("total", p.total());
        m.put("done", p.done());
        m.put("removed", p.removed());
        m.put("missing", p.missing());
        m.put("skipped", p.skipped());
        return json(m);
    }

    FeatureResponse cancel(FeatureRequest r) {
        EntityRemoval j = job;
        if (j == null || !j.progress().running()) {
            return PlayerEditModule.fail(409, "No removal is running.");
        }
        j.cancel(r.user());
        return job(r);
    }

    // ------------------------------------------------------------------ helpers

    private static double round(double d) {
        return Math.round(d * 10.0) / 10.0;
    }

    private static String user(FeatureRequest r) {
        return String.valueOf(r.user());
    }

    private static FeatureResponse json(Map<String, Object> m) {
        return FeatureResponse.json(McpJson.write(m));
    }

    private static FeatureResponse unavailable() {
        return PlayerEditModule.fail(503, "The entity list is not available.");
    }

    private static FeatureResponse tooMany() {
        return PlayerEditModule.fail(429, "Too many requests. Wait a moment.");
    }

    private boolean limit(Map<String, Limiter> limits, FeatureRequest r, int perMinute) {
        return limit(limits, r, perMinute, 60_000L);
    }

    private boolean limit(Map<String, Limiter> limits, FeatureRequest r, int max, long window) {
        return limits.computeIfAbsent(user(r), u -> new Limiter(max, window, clock)).allow();
    }

    private static <T> T quiet(Supplier<T> call, T fallback) {
        try {
            T v = call.get();
            return v == null ? fallback : v;
        } catch (RuntimeException ex) {
            return fallback;
        }
    }

    /** The texts of the teleport page, whose map is served here ({@code web/adm/teleport-texts.txt}). */
    static List<String> teleportTexts() {
        return dash.web.adp.AdpUi.file("teleport-texts.txt").lines().map(String::strip).filter(l -> !l.isEmpty() && !l.startsWith("#")).toList();
    }

    /** Every message these endpoints send. */
    static final List<String> TEXTS = List.of("The map is not available on this server.", "The map is out of date. Refresh it.", "This entity is gone.", "This suggestion is out of date. Look again.", "Choose what stays.",
            "The count is out of date. Count again.", "Nothing to remove.", "The guardrails did not allow this.", "A removal is already running. Wait until it is done or cancel it.",
            "Too many removals in a short time. Wait a few minutes.", "No removal is running.", "Choose what to remove.", "Players cannot be removed.",
            "The radius must be between 1 and 1000 blocks.", "Choose exact entity types (for example minecraft:zombie).", "Choose at most 60 types.");
}
