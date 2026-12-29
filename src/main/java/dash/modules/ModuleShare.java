package dash.modules;

import dash.mcp.McpJson;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.UUID;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.function.Consumer;
import java.util.function.Supplier;

/**
 * Keeps the money and the saved values of players the same on all servers of one NeoDash. This server works on its own copy, so
 * nothing waits for the network; every two seconds the changes go out and the changes of the others come in. Without a connection
 * the changes are kept and sent later. Server thread only, except for the money that other plugins move ({@link #money}).
 */
final class ModuleShare {
    static final String MONEY = "$money";
    private static final long PAUSE = 2_000;
    private static final int MAX_OPS = 400;
    private static final int MAX_BYTES = 400 * 1024;
    /** Larger values of one player stay on this server. */
    private static final int MAX_VALUE = 60 * 1024;

    /** The line to NeoDash. Called on a thread of its own. */
    interface Link {
        /** Answers the JSON of NeoDash; {@link Refused} with the HTTP status when it does not want the request. */
        String send(String json) throws IOException;
    }

    static final class Refused extends IOException {
        final int status;

        Refused(int status) {
            super("HTTP " + status);
            this.status = status;
        }
    }

    enum Health {
        WAITING, OK, DOWN, OLD, DENIED
    }

    private record Key(String k, UUID p) {
    }

    private record Op(String type, Object value) {
    }

    private record Answer(Map<String, Object> json, Health problem) {
    }

    private final ModuleEngine engine;
    private final Path file;
    private final Supplier<Link> link;
    private final Consumer<String> warn;
    private final ExecutorService network = Executors.newSingleThreadExecutor(r -> {
        Thread t = new Thread(r, "Dash modules sync");
        t.setDaemon(true);
        return t;
    });
    private final ConcurrentLinkedQueue<Answer> answers = new ConcurrentLinkedQueue<>();

    private String client = UUID.randomUUID().toString();
    private String epoch = "";
    private long since;
    private long next = 1;
    private final Set<String> on = new TreeSet<>();
    /** Changes that still have to go out; guarded by itself, because other plugins may move money from any thread. */
    private final Map<Key, Op> waiting = new LinkedHashMap<>();
    /** Numbered changes NeoDash has not confirmed yet; they are sent again until it does. */
    private List<Object> sent = new ArrayList<>();
    /** What the others know, to see what changed here. */
    private final Map<Key, String> known = new HashMap<>();
    private boolean busy;
    private boolean fresh = true; // the first exchange after a start only asks
    private long due;
    private Health health = Health.WAITING;
    private boolean dirty;

    ModuleShare(ModuleEngine engine, Path file, Supplier<Link> link, Consumer<String> warn) {
        this.engine = engine;
        this.file = file;
        this.link = link;
        this.warn = warn;
        if (Files.exists(file)) {
            try {
                read(McpJson.parseObject(Files.readString(file, StandardCharsets.UTF_8)));
            } catch (IOException | RuntimeException ex) {
                warn.accept("What still had to be sent to NeoDash could not be read: " + ex.getMessage());
            }
        }
    }

    private void read(Map<String, Object> s) {
        client = String.valueOf(s.get("client"));
        epoch = String.valueOf(s.get("epoch"));
        since = ((Number) s.get("since")).longValue();
        next = ((Number) s.get("next")).longValue();
        McpJson.asArray(s.get("on")).forEach(k -> on.add(String.valueOf(k)));
        sent = new ArrayList<>(McpJson.asArray(s.get("sent")));
        for (Object o : McpJson.asArray(s.get("waiting"))) {
            Map<String, Object> op = McpJson.asObject(o);
            waiting.put(new Key(String.valueOf(op.get("k")), UUID.fromString(String.valueOf(op.get("p")))), new Op(String.valueOf(op.get("t")), op.get("v")));
        }
    }

    /** After the modules are loaded: what they have now is not a change. */
    void start() {
        for (ModuleEngine.Installed m : engine.all()) {
            if (on.contains(m.def.id)) {
                m.data.players().forEach((id, json) -> known.put(new Key(m.def.id, id), json));
            }
        }
    }

    void save() {
        look(); // what the module files get now must not be forgotten here
        if (!dirty) {
            return;
        }
        List<Object> rest = new ArrayList<>();
        synchronized (waiting) {
            waiting.forEach((key, op) -> rest.add(McpJson.obj("k", key.k(), "p", key.p().toString(), "t", op.type(), "v", op.value())));
        }
        try {
            ModuleData.write(file, McpJson.write(McpJson.obj("client", client, "epoch", epoch, "since", since, "next", next, "on", new ArrayList<>(on), "sent", sent, "waiting", rest)));
            dirty = false;
        } catch (IOException ex) {
            warn.accept("What still has to be sent to NeoDash could not be saved: " + ex.getMessage());
        }
    }

    // ------------------------------------------------------------------ switching

    boolean linked() {
        return link.get() != null;
    }

    boolean isOn(String module) {
        return on.contains(module);
    }

    Health health() {
        return health;
    }

    /** Joins the data of this server with the others: for money the higher amount counts, for the rest what is there already. */
    void turn(ModuleEngine.Installed m, boolean want) {
        if (want == on.contains(m.def.id)) {
            return;
        }
        dirty = true;
        if (!want) {
            on.remove(m.def.id);
            synchronized (waiting) {
                waiting.keySet().removeIf(k -> k.k().equals(m.def.id) || economy(m) && k.k().equals(MONEY));
            }
            return;
        }
        on.add(m.def.id);
        everything(m);
        since = 0;
        due = 0;
        health = Health.WAITING;
    }

    private static boolean economy(ModuleEngine.Installed m) {
        return m.def.id.equals(ModuleEngine.ECONOMY);
    }

    private void everything(ModuleEngine.Installed m) {
        if (m.state != ModuleEngine.State.TEST) {
            m.data.players().forEach((id, json) -> {
                known.put(new Key(m.def.id, id), json);
                if (json.length() <= MAX_VALUE) {
                    put(new Key(m.def.id, id), new Op("init", McpJson.parseObject(json)));
                }
            });
        }
        if (economy(m)) {
            engine.bank().all().forEach((id, amount) -> {
                if (amount > 0) {
                    put(new Key(MONEY, id), new Op("init", amount));
                }
            });
        }
    }

    private void put(Key key, Op op) {
        synchronized (waiting) {
            waiting.put(key, op);
        }
        dirty = true;
    }

    /** Money moved here. Called by the bank, from any thread. */
    void money(UUID id, double change) {
        if (!on.contains(ModuleEngine.ECONOMY)) {
            return;
        }
        synchronized (waiting) {
            Op before = waiting.get(new Key(MONEY, id));
            waiting.put(new Key(MONEY, id), before == null ? new Op("add", change) : new Op(before.type(), ModuleExpr.number(before.value()) + change));
        }
        dirty = true;
    }

    /** The data of this player was erased here: the others have to forget it too, with the name. */
    void forget(UUID id) {
        for (String module : on) {
            known.put(new Key(module, id), "{}");
            put(new Key(module, id), new Op("forget", Map.of()));
        }
        if (on.contains(ModuleEngine.ECONOMY)) {
            put(new Key(MONEY, id), new Op("forget", 0.0));
        }
    }

    /** Players who just came: until this time their money may still be on its way from the server they left. */
    private final Map<UUID, Long> arriving = new java.util.concurrent.ConcurrentHashMap<>();
    private volatile long clock;

    void arrives(UUID id, long now) {
        if (on.contains(ModuleEngine.ECONOMY) && linked()) {
            arriving.put(id, now + 4_000);
        }
    }

    /** True while the money of this player must not be spent, so nobody spends it on two servers. From any thread. */
    boolean unsure(UUID id) {
        Long until = arriving.get(id);
        return until != null && until > clock;
    }

    /** A player comes or goes: do not wait for the next round. */
    void hurry() {
        due = 0;
    }

    // ------------------------------------------------------------------ exchanging

    /** Call several times a second. */
    void tick(long now) {
        clock = now;
        arriving.values().removeIf(until -> until <= now);
        for (Answer a = answers.poll(); a != null; a = answers.poll()) {
            busy = false;
            if (a.problem() != null) {
                health = a.problem();
                due = now + 15_000;
            } else {
                health = Health.OK;
                due = now + PAUSE;
                try {
                    take(a.json());
                } catch (RuntimeException ex) {
                    health = Health.DOWN;
                    due = now + 60_000;
                    warn.accept("The answer of NeoDash about the shared data makes no sense: " + ex);
                }
            }
        }
        if (busy || now < due || on.isEmpty()) {
            return;
        }
        Link line = link.get();
        if (line == null) {
            due = now + 15_000;
            health = Health.DOWN;
            return;
        }
        look();
        number();
        String json = McpJson.write(McpJson.obj("client", client, "epoch", epoch, "since", since, "ops", fresh ? List.of() : sent));
        busy = true;
        network.execute(() -> answers.add(ask(line, json)));
    }

    private static Answer ask(Link line, String json) {
        try {
            return new Answer(McpJson.parseObject(line.send(json)), null);
        } catch (Refused ex) {
            return new Answer(null, ex.status == 404 || ex.status == 405 ? Health.OLD : ex.status == 401 || ex.status == 403 || ex.status == 429 ? Health.DENIED : Health.DOWN);
        } catch (IOException | RuntimeException ex) {
            return new Answer(null, Health.DOWN);
        }
    }

    /** Finds saved values that changed since the last round. */
    private void look() {
        for (ModuleEngine.Installed m : engine.all()) {
            if (!on.contains(m.def.id) || m.state == ModuleEngine.State.TEST) {
                continue;
            }
            for (UUID id : m.data.touched()) {
                Key key = new Key(m.def.id, id);
                String json = m.data.json(id);
                if (json.length() <= MAX_VALUE && !json.equals(known.getOrDefault(key, "{}"))) {
                    known.put(key, json);
                    Op before;
                    synchronized (waiting) {
                        before = waiting.get(key);
                    }
                    put(key, new Op(before != null && before.type().equals("init") ? "init" : "set", McpJson.parseObject(json)));
                }
            }
        }
    }

    /** Gives the waiting changes their numbers. From here on they stay as they are until NeoDash confirms them. */
    private void number() {
        if (fresh || !sent.isEmpty()) {
            return;
        }
        List<Map.Entry<Key, Op>> batch = new ArrayList<>();
        synchronized (waiting) {
            var all = waiting.entrySet().iterator();
            int size = 0;
            while (all.hasNext() && batch.size() < MAX_OPS && size < MAX_BYTES) {
                Map.Entry<Key, Op> e = all.next();
                batch.add(Map.entry(e.getKey(), e.getValue()));
                size += 200 + (e.getValue().value() instanceof Number ? 0 : McpJson.write(e.getValue().value()).getBytes(StandardCharsets.UTF_8).length);
                all.remove();
            }
        }
        // outside the lock: the bank has its own and asks for this one
        for (Map.Entry<Key, Op> e : batch) {
            sent.add(McpJson.obj("n", next++, "k", e.getKey().k(), "p", e.getKey().p().toString(), "name", engine.bank().nameOf(e.getKey().p()), "t", e.getValue().type(), "v", e.getValue().value()));
            dirty = true;
        }
    }

    private void take(Map<String, Object> a) {
        dirty = true;
        epoch = String.valueOf(a.get("epoch"));
        long last = ((Number) a.get("last")).longValue();
        next = Math.max(next, last + 1);
        if (Boolean.TRUE.equals(a.get("reset"))) {
            // NeoDash lost its data: start again with what is here
            sent.clear();
            since = 0;
            engine.all().stream().filter(m -> on.contains(m.def.id)).forEach(this::everything);
            due = 0;
            return;
        }
        // money that was sent but not confirmed is not part of the amounts in this answer
        sent.removeIf(o -> ((Number) McpJson.asObject(o).get("n")).longValue() <= last);
        fresh = false;
        for (Object o : McpJson.asArray(a.get("changes"))) {
            Map<String, Object> c = McpJson.asObject(o);
            UUID id = UUID.fromString(String.valueOf(c.get("p")));
            String k = String.valueOf(c.get("k"));
            Key key = new Key(k, id);
            if (k.equals(MONEY)) {
                if (on.contains(ModuleEngine.ECONOMY)) {
                    engine.bank().put(id, String.valueOf(c.get("name")), ModuleExpr.number(c.get("v")), () -> open(key));
                }
                continue;
            }
            ModuleEngine.Installed m = engine.get(k);
            boolean own;
            synchronized (waiting) {
                own = waiting.containsKey(key);
            }
            own |= sent.stream().map(McpJson::asObject).anyMatch(s -> k.equals(s.get("k")) && id.toString().equals(s.get("p")));
            if (m == null || !on.contains(k) || m.state == ModuleEngine.State.TEST || own) {
                continue; // what was changed here in the meantime goes out next
            }
            Map<String, Object> values = McpJson.asObject(c.get("v"));
            if (values.isEmpty() && "".equals(c.get("name"))) {
                m.data.forget(id); // erased on another server
            } else {
                m.data.put(id, String.valueOf(c.get("name")), values);
            }
            known.put(key, m.data.json(id));
        }
        since = ((Number) a.get("seq")).longValue();
        boolean open;
        synchronized (waiting) {
            open = !waiting.isEmpty();
        }
        if (Boolean.TRUE.equals(a.get("more")) || !sent.isEmpty() || open) {
            due = 0;
        }
    }

    /** Money that moved here and is not part of what NeoDash answered. Null: this amount still has to be joined, leave it alone. */
    private Double open(Key key) {
        double sum = 0;
        Op op;
        synchronized (waiting) {
            op = waiting.get(key);
        }
        List<Object> all = new ArrayList<>(sent);
        if (op != null) {
            all.add(McpJson.obj("k", key.k(), "p", key.p().toString(), "t", op.type(), "v", op.value()));
        }
        for (Object o : all) {
            Map<String, Object> s = McpJson.asObject(o);
            if (key.k().equals(s.get("k")) && key.p().toString().equals(s.get("p"))) {
                if (!s.get("t").equals("add")) {
                    return null;
                }
                sum += ModuleExpr.number(s.get("v"));
            }
        }
        return sum;
    }

    /** Before the server stops: what is still open goes out now, at most three seconds long. */
    void stop() {
        look();
        if (!on.isEmpty() && link.get() != null && health == Health.OK) {
            if (!busy) {
                number();
                if (!sent.isEmpty()) {
                    Link line = link.get();
                    String json = McpJson.write(McpJson.obj("client", client, "epoch", epoch, "since", since, "ops", sent));
                    try {
                        Answer a = network.submit(() -> ask(line, json)).get(3, java.util.concurrent.TimeUnit.SECONDS);
                        if (a.problem() == null) {
                            take(a.json());
                        }
                    } catch (InterruptedException ex) {
                        Thread.currentThread().interrupt();
                    } catch (java.util.concurrent.ExecutionException | java.util.concurrent.TimeoutException | RuntimeException ex) {
                        // kept in the file and sent after the next start
                    }
                }
            }
        }
        network.shutdownNow();
        dirty = true;
        save();
    }
}
