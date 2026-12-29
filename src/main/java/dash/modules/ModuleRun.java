package dash.modules;

import dash.modules.ModuleExpr.Problem;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Deque;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * One run of a module's steps, for example one typed command. It keeps its own position, so {@code wait} and teleport countdowns can
 * pause it without blocking the server. Limits on steps and time keep a badly written module from slowing the server down.
 */
final class ModuleRun implements ModuleExpr.Scope {
    static final int MAX_STEPS = 10_000;

    private static final class Frame {
        private final Iterator<ModuleSteps.Step> steps;

        private Frame(ModuleSteps.Block block) {
            steps = block.steps().iterator();
        }
    }

    final ModuleEngine engine;
    final ModuleEngine.Installed module;
    final UUID player; // null: the server or the console
    private final Map<String, Object> locals = new LinkedHashMap<>();
    private final Map<String, Object> event;
    private final Deque<Object> frames = new ArrayDeque<>(); // Frame or Loop
    /** What was told to the console; shown in the panel when a button started the run. */
    final List<String> output = new ArrayList<>();
    boolean panel;
    /** The player started this run with an own command or click. */
    boolean direct;
    private UUID viewer; // whose language texts use right now
    private int steps;
    private int depth;
    private boolean finished;

    // while paused
    long dueAt;
    UUID watched;
    Object watchedFrom;
    ModuleText movedText;
    private Runnable onDue;

    private record Loop(String name, Iterator<?> items, ModuleSteps.Block body) {
    }

    ModuleRun(ModuleEngine engine, ModuleEngine.Installed module, UUID player, Map<String, Object> event) {
        this.engine = engine;
        this.module = module;
        this.player = player;
        this.viewer = player;
        this.event = event == null ? new LinkedHashMap<>() : event;
    }

    static Map<String, Object> map(Object... pairs) {
        Map<String, Object> out = new LinkedHashMap<>();
        for (int i = 0; i + 1 < pairs.length; i += 2) {
            out.put((String) pairs[i], pairs[i + 1]);
        }
        return out;
    }

    // ------------------------------------------------------------------ running

    ModuleRun begin(ModuleSteps.Block block) {
        enter(block);
        proceed();
        return this;
    }

    /** Runs until the end, a pause or a limit. Never throws: a problem ends the run and is noted. */
    private void proceed() {
        long start = System.nanoTime();
        long before = ModuleExpr.startClock(true);
        try {
            while (!finished && dueAt == 0 && !frames.isEmpty()) {
                Object top = frames.peek();
                if (top instanceof Loop loop) {
                    if (!loop.items().hasNext()) {
                        frames.pop();
                        continue;
                    }
                    locals.put(loop.name(), loop.items().next());
                    enter(loop.body());
                } else if (((Frame) top).steps.hasNext()) {
                    if (++steps > MAX_STEPS) {
                        throw new Problem("stopped after " + MAX_STEPS + " steps");
                    }
                    if (System.nanoTime() - start > ModuleExpr.MAX_NANOS) {
                        throw new Problem("stopped because it took longer than " + ModuleExpr.MAX_NANOS / 1_000_000 + " ms");
                    }
                    ((Frame) top).steps.next().run(this);
                } else {
                    frames.pop();
                }
            }
        } catch (Problem ex) {
            finished = true;
            engine.failed(module, ex.getMessage());
        } catch (RuntimeException | LinkageError ex) {
            finished = true;
            engine.failed(module, ex.toString());
        } finally {
            ModuleExpr.stopClock(before);
            module.spent += System.nanoTime() - start;
        }
        if (dueAt != 0 && !finished) {
            engine.park(this);
        }
    }

    /** Called by the engine when the pause is over. */
    void resume() {
        dueAt = 0;
        watched = null;
        Runnable next = onDue;
        onDue = null;
        try {
            if (next != null) {
                next.run();
            }
        } catch (Problem ex) {
            engine.failed(module, ex.getMessage());
            return;
        }
        proceed();
    }

    void enter(ModuleSteps.Block block) {
        if (frames.size() > 60) {
            throw new Problem("too deeply nested");
        }
        frames.push(new Frame(block));
    }

    void loop(String name, Object items, ModuleSteps.Block body) {
        Collection<?> all = items instanceof Collection<?> c ? c : items instanceof Map<?, ?> m ? m.keySet() : items == null ? List.of() : List.of(items);
        frames.push(new Loop(name, new ArrayList<>(all).iterator(), body));
    }

    void stop() {
        finished = true;
    }

    void pause(double seconds) {
        if (seconds <= 0) {
            return;
        }
        dueAt = engine.now() + (long) (Math.min(seconds, 86_400) * 1000);
    }

    // ------------------------------------------------------------------ names

    void local(String name, Object value) {
        locals.put(name, value);
    }

    @Override
    public Object name(String name) {
        if (locals.containsKey(name)) {
            return locals.get(name);
        }
        return switch (name) {
            case "player" -> player == null ? null : engine.view(player);
            case "settings" -> (ModuleExpr.View) key -> setting(module.def.settings, module.settings, key);
            case "texts" -> (ModuleExpr.View) this::text;
            case "data" -> (ModuleExpr.View) key -> switch (key) {
                case "player" -> module.data.player(needPlayer());
                case "server" -> module.data.server();
                case "all" -> module.data.all();
                default -> null;
            };
            case "session" -> (ModuleExpr.View) key -> switch (key) {
                case "player" -> module.session(needPlayer());
                case "server" -> module.serverSession;
                default -> null;
            };
            case "event" -> event;
            case "server" -> (ModuleExpr.View) key -> engine.server(module, key);
            case "module" -> (ModuleExpr.View) key -> switch (key) {
                case "name" -> module.def.name;
                case "testing" -> module.state == ModuleEngine.State.TEST;
                default -> null;
            };
            default -> null; // a local that was not set on this way through the steps
        };
    }

    private UUID needPlayer() {
        if (player == null) {
            throw new Problem("data.player needs a player");
        }
        return player;
    }

    @Override
    public Object call(String function, List<Object> a) {
        Object x = a.isEmpty() ? null : a.get(0);
        return switch (function) {
            case "online" -> {
                List<Object> out = new ArrayList<>();
                engine.audience(module).forEach(id -> out.add(engine.view(id)));
                yield out;
            }
            case "player" -> {
                UUID id = engine.find(module, ModuleExpr.text(x));
                yield id == null ? null : engine.view(id);
            }
            case "can" -> x != null && engine.can(module, id(x), ModuleExpr.text(a.get(1)));
            case "dataof" -> module.data.player(id(x));
            case "sessionof" -> module.session(id(x));
            case "inventory" -> engine.platform.inventory(online(x));
            case "money" -> engine.bank(module).get(id(x));
            case "price" -> engine.price(ModuleExpr.number(x));
            case "command" -> engine.platform.known(ModuleExpr.text(x).trim().replaceFirst("^/+", "").split(" ")[0].toLowerCase(java.util.Locale.ROOT));
            case "richest" -> {
                List<Object> out = new ArrayList<>();
                engine.bank(module).richest((int) Math.max(1, Math.min(100, ModuleExpr.number(x)))).forEach(r -> out.add(map("id", r.id().toString(), "name", r.name(), "money", r.money())));
                yield out;
            }
            default -> throw new Problem("the function '" + function + "' does not exist");
        };
    }

    /** The id behind a player value or a stored id. */
    private static UUID id(Object value) {
        try {
            return UUID.fromString(ModuleExpr.text(value instanceof ModuleExpr.View v ? v.get("id") : value));
        } catch (IllegalArgumentException ex) {
            throw new Problem("'" + ModuleExpr.shorten(ModuleExpr.text(value)) + "' is not a player");
        }
    }

    private UUID online(Object value) {
        UUID id = id(value);
        if (engine.platform.property(id, "name") == null) {
            throw new Problem("the player is not online");
        }
        return id;
    }

    /** A setting as formulas see it: texts are filled in, tables are lists of rows. */
    private Object setting(List<ModuleDef.Setting> known, Map<String, Object> values, String key) {
        for (ModuleDef.Setting s : known) {
            if (!s.id().equals(key)) {
                continue;
            }
            Object value = values.containsKey(key) ? values.get(key) : s.standard();
            return switch (s.type()) {
                case "text" -> render((String) value);
                case "lines" -> {
                    List<Object> out = new ArrayList<>();
                    ((List<?>) value).forEach(line -> out.add(render((String) line)));
                    yield out;
                }
                case "commands" -> new Commands((List<?>) value);
                case "table" -> {
                    List<Object> out = new ArrayList<>();
                    for (Object row : (List<?>) value) {
                        Map<String, Object> cells = dash.mcp.McpJson.asObject(row);
                        out.add((ModuleExpr.View) column -> setting(s.columns(), cells, column));
                    }
                    yield out;
                }
                default -> value;
            };
        }
        throw new Problem("the setting '" + key + "' does not exist");
    }

    /** Console commands an admin wrote into the settings; only the step {@code run} can use them. */
    private record Commands(List<?> lines) implements ModuleExpr.View {
        @Override
        public Object get(String key) {
            return null;
        }
    }

    private String render(String source) {
        if (++depth > 6) {
            depth = 0;
            throw new Problem("a text contains itself");
        }
        try {
            return module.compiled(source).render(this);
        } finally {
            depth--;
        }
    }

    private Object text(String key) {
        return render(module.textFor(key, viewer == null ? "" : ModuleExpr.text(engine.platform.property(viewer, "language"))));
    }

    /** Renders a text in the language of the one who reads it. */
    private String renderFor(UUID reader, ModuleText text) {
        UUID before = viewer;
        viewer = reader;
        try {
            return text.render(this);
        } finally {
            viewer = before;
        }
    }

    // ------------------------------------------------------------------ what steps do

    void store(ModuleExpr path, Object value) {
        path.assign(this, ModuleData.storable(value));
        if (path.names().contains("data") || path.functions().contains("dataof")) {
            module.data.changed();
        }
    }

    void event(String key, Object value) {
        event.put(key, value);
    }

    void log(String text) {
        engine.note(module, "info", text);
    }

    private List<UUID> targets(Object value) {
        List<UUID> out = new ArrayList<>();
        Collection<?> items = value instanceof Collection<?> c ? c : value == null ? List.of() : List.of(value);
        for (Object item : items) {
            UUID id = id(item);
            if (engine.platform.property(id, "name") != null) {
                out.add(id);
            }
        }
        return out;
    }

    void tell(Object to, boolean given, ModuleText text) {
        if (!given && player == null) {
            String line = renderFor(null, text);
            output.add(ModuleText.strip(line));
            if (!panel && !line.isEmpty()) {
                engine.platform.tell(null, line);
            }
            return;
        }
        List<UUID> readers = given ? targets(to) : List.of(player);
        for (UUID id : readers) {
            String line = renderFor(id, text);
            if (!line.isEmpty()) { // an emptied text switches the message off
                engine.platform.tell(id, line);
            }
        }
    }

    void broadcast(ModuleText text, String node) {
        for (UUID id : engine.audience(module)) {
            if (node == null || engine.can(module, id, node)) {
                String line = renderFor(id, text);
                if (!line.isEmpty()) {
                    engine.platform.tell(id, line);
                }
            }
        }
        if (module.state != ModuleEngine.State.TEST) {
            String line = renderFor(null, text);
            if (!line.isEmpty()) {
                engine.platform.tell(null, line);
            }
        }
    }

    void console(String command) {
        String problem = ModuleSteps.commandProblem(command.replace("{", "").replace("}", ""));
        if (problem != null) {
            throw new Problem(problem);
        }
        if (module.state == ModuleEngine.State.TEST) {
            log("Would run in the console: " + command);
            return;
        }
        engine.platform.console(command);
    }

    /** The one player a step is about: the given one (online or a stored id) or the one who started the run. */
    private UUID one(Object value, boolean given, String step) {
        if (given && value instanceof Collection<?> c) {
            value = c.size() == 1 ? c.iterator().next() : null;
        }
        if (given ? value == null : player == null) {
            throw new Problem("'" + step + "' needs one player");
        }
        return given ? id(value) : player;
    }

    void earn(Object to, boolean given, double amount) {
        Collection<?> all = given && to instanceof Collection<?> c ? c : null;
        if (all == null) {
            engine.bank(module).add(one(to, given, "earn"), amount);
        } else {
            all.forEach(p -> engine.bank(module).add(id(p), amount));
        }
    }

    /** Takes money or items. When there is not enough, {@code no} runs and the run ends. */
    void charge(boolean money, Object from, boolean given, Object what, ModuleSteps.Block no) {
        UUID who = one(from, given, money ? "charge" : "take");
        boolean done;
        if (money) {
            double amount = ModuleExpr.number(what);
            if (amount < 0) {
                throw new Problem("'charge' needs a positive amount");
            }
            done = engine.bank(module).take(who, amount);
        } else {
            List<Object> items = new ArrayList<>(what instanceof Collection<?> c ? c : what == null ? List.of() : List.of(what));
            done = engine.platform.property(who, "name") != null && engine.platform.take(who, items);
        }
        if (!done) {
            frames.clear();
            enter(no);
        }
    }

    /**
     * The player runs a command with their own rights. Nobody else decides that for an operator: without an own command or click of
     * the player only commands that stand fixed in the module run, and never for operators.
     */
    void perform(Object who, boolean given, ModuleText text) {
        for (UUID id : given ? targets(who) : List.of(one(null, false, "perform"))) {
            boolean own = direct && id.equals(player);
            if (!own && !text.formulas().isEmpty()) {
                throw new Problem("'perform' with a formula only works for the player who typed the command or clicked");
            }
            String command = renderFor(id, text).replaceFirst("^\\s*/+", "").trim();
            if (command.isEmpty()) {
                continue;
            }
            command = ModuleText.strip(command).replace('\n', ' ');
            String problem = ModuleSteps.commandProblem(command.replace("{", "").replace("}", ""));
            if (problem != null) {
                throw new Problem(problem);
            }
            if (module.state == ModuleEngine.State.TEST) {
                log("Would run as " + engine.platform.property(id, "name") + ": /" + command);
            } else if (!own && ModuleExpr.truthy(engine.platform.property(id, "op"))) {
                log("Not run for the operator " + engine.platform.property(id, "name") + ": /" + command);
            } else {
                engine.platform.perform(id, command);
            }
        }
    }

    void menu(ModuleMenu.Def menu) {
        if (player == null || engine.platform.property(player, "name") == null) {
            throw new Problem("'menu' needs a player");
        }
        engine.open(player, new ModuleMenu(engine, module, player, menu, locals, event));
    }

    void consoleAll(Object commands) {
        if (!(commands instanceof Commands list)) {
            throw new Problem("\"run\" needs a setting of the type commands");
        }
        for (Object line : list.lines()) {
            console(module.compiled((String) line).renderCommand(this));
        }
    }

    void effect(UUID who, String effect, Map<String, Object> values) {
        if (!engine.platform.supports(effect)) {
            throw new Problem("'" + effect + "' does not work on this server");
        }
        Map<String, Object> all = new LinkedHashMap<>(values);
        all.put("module", module.def.id);
        engine.platform.effect(who, effect, all);
    }

    void each(ModuleExpr target, ModuleSteps.Values values, String effect) {
        if (target == null && player == null) {
            throw new Problem("'" + effect + "' needs a player");
        }
        List<UUID> players = target == null ? List.of(player) : targets(target.eval(this));
        for (UUID id : players) {
            UUID before = viewer;
            viewer = id;
            try {
                effect(id, effect, values.of(id));
            } finally {
                viewer = before;
            }
        }
    }

    void teleport(Object place, Object who, double warmup, ModuleText before, ModuleText moved) {
        UUID traveller = who == null ? player : online(who);
        if (traveller == null) {
            throw new Problem("'teleport' needs a player");
        }
        if (place == null) {
            throw new Problem("there is no place to teleport to");
        }
        Runnable go = () -> {
            // a player as target may have moved on during the countdown
            Object target = place instanceof ModuleExpr.View v ? v.get("place") : place;
            if (target == null || engine.platform.property(traveller, "name") == null) {
                stop();
                return;
            }
            effect(traveller, "teleport", Map.of("place", target));
        };
        if (warmup <= 0 || engine.can(module, traveller, "nowait")) {
            go.run();
            return;
        }
        if (before != null) {
            engine.platform.tell(traveller, renderFor(traveller, before));
        }
        pause(warmup);
        watched = traveller;
        watchedFrom = engine.platform.property(traveller, "place");
        movedText = moved;
        onDue = go;
    }

    /** True when the one who waits for a teleport walked away or left. */
    boolean broken() {
        if (player != null && engine.platform.property(player, "name") == null) {
            return true;
        }
        if (watched == null) {
            return false;
        }
        Object now = engine.platform.property(watched, "place");
        if (now == null) {
            return true;
        }
        if (ModuleExpr.number(ModuleFunctions.call("distance", List.of(now, watchedFrom))) > 0.8) {
            if (movedText != null) {
                engine.platform.tell(watched, renderFor(watched, movedText));
            }
            return true;
        }
        return false;
    }
}
