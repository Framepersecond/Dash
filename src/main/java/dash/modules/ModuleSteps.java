package dash.modules;

import dash.api.ApiCommandDenyList;
import dash.modules.ModuleExpr.Problem;
import dash.security.ConsoleCommandPolicy;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/** The building blocks of a module ("steps"): reading them from the file and what each one does. */
final class ModuleSteps {
    /** Every step with the options it knows. The first key found in a step decides what it is. */
    private static final Map<String, Set<String>> STEPS = new LinkedHashMap<>();
    /** Effects that need only a player and simple values: option → formula, or a text when marked with "~". */
    private static final Map<String, String> TEXT_FIRST = Map.of("title", "title", "actionbar", "text", "kick", "reason", "particle", "particle", "tabname", "text", "sound", "sound",
            "effect", "effect", "mode", "mode", "open", "what");
    private static final Set<String> SIMPLE = Set.of("heal", "feed", "fly", "speed", "god", "freeze", "vanish", "give", "spread",
            "xp", "levels", "health", "food", "hurt", "burn", "push", "clearitems", "respawnpoint", "equip");
    /** Effects on the world instead of a player; the first value is a text, except for the ones in {@link #WORLD_FORMULA}. */
    static final Set<String> WORLD = Set.of("block", "fill", "summon", "drop", "explode", "lightning", "weather", "clock");
    /** Steps whose text players read: there a player with another name has that name. */
    private static final Set<String> SEEN = Set.of("tell", "fail", "broadcast", "message", "format", "title", "actionbar", "sidebar", "tablist", "tabname", "bossbar", "kick", "menu");
    private static final Set<String> WORLD_FORMULA = Set.of("drop", "explode", "lightning");

    static {
        for (String line : """
                let be|set to|add by|remove|if then else|each in do|stop|fail|wait|tell for|broadcast node|command|run|cancel|message|format|log
                teleport who warmup warmupText movedText|spread who min world|heal for|feed for|fly for|speed for|god for|freeze for|vanish for|give for
                mode for|effect for seconds level|kick for|sound for volume pitch|title for subtitle seconds|actionbar for|tabname for|open for
                sidebar lines animation for|tablist footer for|skipnight
                repeat as do|while do|break|next|later do|send with|call with into|answer|discord to name
                rank for days|unrank for|nametag suffix order for|nick for|skin value signature for else
                block at|fill from to|summon at count name|drop at|explode at breaks|lightning harm|weather world|clock world
                xp for|levels for|health for|food for|hurt for|burn for|push for forward|clearitems for|respawnpoint for|equip slot for
                particle at count spread motion for|bossbar color progress for
                earn for|charge for else|take for else|perform for|dash|menu rows items
                """.split("[|\\n]")) {
            String[] p = line.trim().split(" ");
            if (!p[0].isEmpty()) {
                STEPS.put(p[0], new LinkedHashSet<>(List.of(p)));
            }
        }
    }

    interface Step {
        void run(ModuleRun run);
    }

    record Block(List<Step> steps) {
        static final Block EMPTY = new Block(List.of());
    }

    private ModuleSteps() {
    }

    static Set<String> names() {
        return STEPS.keySet();
    }

    /** Why a console command may not be part of a module, or null. */
    static String commandProblem(String command) {
        String start = command.indexOf('{') < 0 ? command : command.substring(0, command.indexOf('{'));
        if (start.isBlank() || start.length() < command.length() && start.indexOf(' ') < 0) {
            return "the first word of a console command must be fixed";
        }
        String problem = ApiCommandDenyList.problem(command);
        if (problem == null) {
            return null;
        }
        String basic = ConsoleCommandPolicy.problem(command);
        return basic != null ? basic : "the command '" + ConsoleCommandPolicy.rootOf(command) + "' is not allowed in modules";
    }

    // ------------------------------------------------------------------ reading

    static final class Compiler {
        private static final Set<String> NAMES = Set.of("player", "settings", "texts", "data", "session", "event", "server", "module");
        private final Set<String> locals = new LinkedHashSet<>();
        private final Set<String> own = new LinkedHashSet<>();
        private final List<Map.Entry<String, String>> calls = new ArrayList<>();
        private final List<Object> callers = new ArrayList<>();
        private final List<Map.Entry<String, ModuleExpr>> formulas = new ArrayList<>();
        /** The part of the file every formula belongs to, in the same order. */
        private final List<Object> places = new ArrayList<>();
        /** The part of the file that is read right now; the one with the mistake after a {@link Problem}. */
        Object here;
        final Set<String> effects = new java.util.TreeSet<>();
        final Set<String> roots = new java.util.TreeSet<>();
        /** First words of the commands players run; "*" when a formula decides. */
        final Set<String> performs = new java.util.TreeSet<>();
        boolean cancels;
        private int count;

        Compiler(ModuleDef def) {
        }

        /** A block of the module's author. */
        void own(String name) {
            own.add(name);
        }

        void local(String name) {
            if (NAMES.contains(name)) {
                throw new Problem("'" + name + "' is a fixed name and cannot be used for your own value");
            }
            locals.add(name);
        }

        ModuleExpr formula(Object value, String at) {
            if (value instanceof Boolean || value instanceof Number) {
                value = ModuleExpr.text(value);
            }
            if (!(value instanceof String s)) {
                throw new Problem(at + ": a formula is expected");
            }
            try {
                ModuleExpr e = ModuleExpr.parse(s);
                formulas.add(Map.entry(at, e));
                places.add(here);
                return e;
            } catch (Problem ex) {
                throw new Problem(at + ": " + ex.getMessage());
            }
        }

        ModuleText text(Object value, String at) {
            if (!(value instanceof String s)) {
                throw new Problem(at + ": a text is expected");
            }
            try {
                ModuleText t = ModuleText.parse(s);
                t.formulas().forEach(f -> {
                    formulas.add(Map.entry(at, f));
                    places.add(here);
                });
                return t;
            } catch (Problem ex) {
                throw new Problem(at + ": " + ex.getMessage());
            }
        }

        /** Names can be defined after a text that uses them, so they are checked at the very end. */
        void finish() {
            int place = 0;
            for (Map.Entry<String, String> call : calls) {
                here = callers.get(place++);
                if (!own.contains(call.getValue())) {
                    throw new Problem(call.getKey() + ": the block '" + call.getValue() + "' does not exist");
                }
            }
            place = 0;
            for (Map.Entry<String, ModuleExpr> f : formulas) {
                here = places.get(place++);
                for (String name : f.getValue().names()) {
                    if (!NAMES.contains(name) && !locals.contains(name)) {
                        throw new Problem(f.getKey() + ": '" + name + "' does not exist");
                    }
                }
                if (f.getValue().functions().contains("inventory")) {
                    effects.add("inventory");
                }
                if (f.getValue().functions().contains("money")) {
                    effects.add("money");
                }
            }
        }

        Block block(Object value, String at) {
            List<Object> items = dash.mcp.McpJson.asArray(value);
            if (items == null) {
                throw new Problem(at + ": \"do\" must be a list of steps [ ... ]");
            }
            List<Step> steps = new ArrayList<>();
            for (Object item : items) {
                if (++count > 2000) {
                    throw new Problem("The module has more than 2000 steps.");
                }
                steps.add(step(ModuleDef.object(item, at), at));
            }
            return new Block(List.copyOf(steps));
        }

        private Step step(Map<String, Object> s, String at) {
            Object before = here;
            here = s;
            Step made = read(s, at);
            here = before; // not after a mistake: then it shows where it is
            return made;
        }

        private Step read(Map<String, Object> s, String at) {
            String kind = null;
            for (String key : s.keySet()) {
                if (STEPS.containsKey(key)) {
                    kind = key;
                    break;
                }
            }
            if (kind == null) {
                throw new Problem(at + ": the step " + s.keySet() + " does not exist");
            }
            ModuleDef.only(s, at + " (" + kind + ")", java.util.stream.Stream.concat(STEPS.get(kind).stream(), java.util.stream.Stream.of("when")).toArray(String[]::new));
            Step made = compile(kind, s, at + " (" + kind + ")");
            String what = kind;
            Step step = SEEN.contains(kind) ? run -> run.engine.masked(run, what, made) : made;
            if (s.get("when") == null) {
                return step;
            }
            ModuleExpr when = formula(s.get("when"), at + " (when)");
            return run -> {
                if (when.test(run)) {
                    step.run(run);
                }
            };
        }

        private String named(Object value, String at) {
            if (!(value instanceof String name) || !name.matches("[a-zA-Z][a-zA-Z0-9_]{0,31}")) {
                throw new Problem(at + ": '" + value + "' cannot be a name");
            }
            local(name);
            return name;
        }

        private ModuleExpr path(Object value, String at) {
            ModuleExpr path = formula(value, at);
            String root = path.names().isEmpty() ? "" : path.names().get(0);
            if (!path.isPath() || path.functions().stream().noneMatch(f -> f.equals("dataof") || f.equals("sessionof")) && forbidden(root)) {
                throw new Problem(at + ": nothing can be stored at '" + path + "' (use data.player, data.server, session.player or session.server)");
            }
            return path;
        }

        private static boolean forbidden(String root) {
            return root.isEmpty() || !root.equals("data") && NAMES.contains(root) && !root.equals("session");
        }

        private ModuleExpr optional(Map<String, Object> s, String key, String at) {
            return s.get(key) == null ? null : formula(s.get(key), at);
        }

        private Step compile(String kind, Map<String, Object> s, String at) {
            Object first = s.get(kind);
            ModuleExpr target = optional(s, "for", at);
            switch (kind) {
                case "let" -> {
                    if (!(first instanceof String name) || !name.matches("[a-zA-Z][a-zA-Z0-9_]{0,31}")) {
                        throw new Problem(at + ": '" + first + "' cannot be a name");
                    }
                    local(name);
                    ModuleExpr value = formula(s.get("be"), at);
                    return run -> run.local(name, value.eval(run));
                }
                case "set" -> {
                    ModuleExpr path = path(first, at);
                    ModuleExpr value = formula(s.get("to"), at);
                    return run -> run.store(path, value.eval(run));
                }
                case "add" -> {
                    ModuleExpr path = path(first, at);
                    ModuleExpr value = s.get("by") == null ? ModuleExpr.parse("1") : formula(s.get("by"), at);
                    return run -> run.store(path, ModuleExpr.number(path.eval(run)) + ModuleExpr.number(value.eval(run)));
                }
                case "remove" -> {
                    ModuleExpr path = path(first, at);
                    return run -> run.store(path, null);
                }
                case "if" -> {
                    ModuleExpr condition = formula(first, at);
                    Block yes = s.get("then") == null ? Block.EMPTY : block(s.get("then"), at);
                    Block no = s.get("else") == null ? Block.EMPTY : block(s.get("else"), at);
                    return run -> run.enter(condition.test(run) ? yes : no);
                }
                case "each" -> {
                    if (!(first instanceof String name) || !name.matches("[a-zA-Z][a-zA-Z0-9_]{0,31}")) {
                        throw new Problem(at + ": '" + first + "' cannot be a name");
                    }
                    local(name);
                    ModuleExpr in = formula(s.get("in"), at);
                    Block body = block(s.get("do"), at);
                    return run -> run.loop(name, in.eval(run), body);
                }
                case "repeat" -> {
                    ModuleExpr times = formula(first, at);
                    String name = s.get("as") == null ? null : named(s.get("as"), at);
                    Block body = block(s.get("do"), at);
                    return run -> run.repeat(name, ModuleExpr.number(times.eval(run)), body);
                }
                case "while" -> {
                    ModuleExpr condition = formula(first, at);
                    Block body = block(s.get("do"), at);
                    return run -> run.loop(condition, body);
                }
                case "break" -> {
                    return run -> run.leave(true);
                }
                case "next" -> {
                    return run -> run.leave(false);
                }
                case "later" -> {
                    ModuleExpr seconds = formula(first, at);
                    Block body = block(s.get("do"), at);
                    return run -> run.later(ModuleExpr.number(seconds.eval(run)), body);
                }
                case "send" -> {
                    if (!(first instanceof String name) || !name.matches("[a-zA-Z][a-zA-Z0-9_]{0,31}")) {
                        throw new Problem(at + ": '" + first + "' cannot be a name");
                    }
                    ModuleExpr with = optional(s, "with", at);
                    return run -> run.engine.signal(run, name, with == null ? null : with.eval(run));
                }
                case "call" -> {
                    if (!(first instanceof String name)) {
                        throw new Problem(at + ": the name of a block is expected");
                    }
                    calls.add(Map.entry(at, name));
                    callers.add(here);
                    Map<String, ModuleExpr> with = new LinkedHashMap<>();
                    if (s.get("with") != null) {
                        ModuleDef.object(s.get("with"), at + ".with").forEach((k, v) -> with.put(k, formula(v, at + ".with." + k)));
                    }
                    String into = s.get("into") == null ? null : named(s.get("into"), at);
                    return run -> run.call(name, with, into);
                }
                case "answer" -> {
                    ModuleExpr value = formula(first, at);
                    return run -> run.answer(value.eval(run));
                }
                case "discord" -> {
                    effects.add(kind);
                    ModuleText text = text(first, at);
                    ModuleExpr to = formula(s.get("to"), at + " (to)");
                    ModuleText name = s.get("name") == null ? null : text(s.get("name"), at);
                    return run -> run.discord(to.eval(run), name == null ? "" : name.render(run), text.render(run));
                }
                case "stop" -> {
                    return ModuleRun::stop;
                }
                case "wait" -> {
                    ModuleExpr seconds = formula(first, at);
                    return run -> run.pause(ModuleExpr.number(seconds.eval(run)));
                }
                case "tell", "fail" -> {
                    ModuleText text = text(first, at);
                    boolean stop = kind.equals("fail");
                    return run -> {
                        run.tell(target == null ? null : target.eval(run), target != null, text);
                        if (stop) {
                            run.stop();
                        }
                    };
                }
                case "broadcast" -> {
                    ModuleText text = text(first, at);
                    String node = s.get("node") == null ? null : s.get("node").toString();
                    return run -> run.broadcast(text, node);
                }
                case "command" -> {
                    ModuleText text = text(first, at);
                    String problem = commandProblem((String) first);
                    if (problem != null) {
                        throw new Problem(at + ": " + problem);
                    }
                    roots.add(ConsoleCommandPolicy.rootOf(text.fixedStart()));
                    return run -> run.console(text.renderCommand(run));
                }
                case "run" -> {
                    ModuleExpr commands = formula(first, at);
                    roots.add("*");
                    return run -> run.consoleAll(commands.eval(run));
                }
                case "cancel" -> {
                    cancels = true;
                    return run -> run.event("cancelled", true);
                }
                case "message", "format" -> {
                    ModuleText text = text(first, at);
                    effects.add("chat");
                    return run -> run.event(kind, text.render(run));
                }
                case "log" -> {
                    ModuleText text = text(first, at);
                    return run -> run.log(ModuleText.strip(text.render(run)));
                }
                case "teleport" -> {
                    effects.add(kind);
                    ModuleExpr place = formula(first, at);
                    ModuleExpr who = optional(s, "who", at);
                    ModuleExpr warmup = optional(s, "warmup", at);
                    ModuleText before = s.get("warmupText") == null ? null : text(s.get("warmupText"), at);
                    ModuleText moved = s.get("movedText") == null ? null : text(s.get("movedText"), at);
                    return run -> run.teleport(place.eval(run), who == null ? null : who.eval(run), warmup == null ? 0 : ModuleExpr.number(warmup.eval(run)), before, moved);
                }
                case "earn" -> {
                    effects.add("money");
                    ModuleExpr amount = formula(first, at);
                    return run -> run.earn(target == null ? null : target.eval(run), target != null, ModuleExpr.number(amount.eval(run)));
                }
                case "charge", "take" -> {
                    boolean money = kind.equals("charge");
                    effects.add(money ? "money" : kind);
                    ModuleExpr what = formula(first, at);
                    Block no = s.get("else") == null ? Block.EMPTY : block(s.get("else"), at);
                    return run -> run.charge(money, target == null ? null : target.eval(run), target != null, what.eval(run), no);
                }
                case "perform" -> {
                    effects.add(kind);
                    ModuleText text = text(first, at);
                    String problem = commandProblem((String) first);
                    if (problem != null && !text.fixedStart().isBlank()) {
                        throw new Problem(at + ": " + problem);
                    }
                    performs.add(text.formulas().isEmpty() ? ConsoleCommandPolicy.rootOf(text.fixedStart()) : "*");
                    return run -> run.perform(target == null ? null : target.eval(run), target != null, text);
                }
                case "rank", "unrank" -> {
                    effects.add("rank");
                    ModuleText name = text(first, at);
                    ModuleExpr days = optional(s, "days", at);
                    return run -> run.rank(target == null ? null : target.eval(run), target != null, name.render(run), kind.equals("rank"), days == null ? 0 : ModuleExpr.number(days.eval(run)));
                }
                case "nick" -> {
                    effects.add(kind);
                    boolean off = first == null || Boolean.FALSE.equals(first);
                    ModuleText name = off ? null : text(first, at);
                    return run -> run.nick(target == null ? null : target.eval(run), target != null, off ? "" : name.render(run));
                }
                case "skin" -> {
                    effects.add(kind);
                    boolean off = first == null || Boolean.FALSE.equals(first);
                    ModuleText account = off ? null : text(first, at);
                    ModuleExpr value = optional(s, "value", at);
                    ModuleExpr signature = optional(s, "signature", at);
                    Block no = s.get("else") == null ? Block.EMPTY : block(s.get("else"), at);
                    return run -> run.skin(target == null ? null : target.eval(run), target != null, off ? "" : account.render(run),
                            value == null ? "" : ModuleExpr.text(value.eval(run)), signature == null ? "" : ModuleExpr.text(signature.eval(run)), no);
                }
                case "nametag" -> {
                    effects.add(kind);
                    boolean hide = first == null || Boolean.FALSE.equals(first);
                    ModuleText before = hide ? null : text(first, at);
                    ModuleText after = s.get("suffix") == null ? null : text(s.get("suffix"), at);
                    ModuleExpr order = optional(s, "order", at);
                    return run -> run.each(target, id -> hide ? Map.of() : ModuleRun.map("prefix", before.render(run), "suffix", after == null ? "" : after.render(run),
                            "order", order == null ? 0.0 : ModuleExpr.number(order.eval(run))), kind);
                }
                case "dash" -> {
                    effects.add(kind);
                    ModuleText text = text(first, at);
                    if (!text.fixedStart().isBlank()) {
                        ModuleDash.action(text.fixedStart());
                    }
                    return run -> run.dash(text);
                }
                case "menu" -> {
                    effects.add(kind);
                    ModuleText title = text(first, at);
                    ModuleExpr rows = optional(s, "rows", at);
                    List<ModuleMenu.Entry> entries = new ArrayList<>();
                    List<Object> items = dash.mcp.McpJson.asArray(s.get("items"));
                    if (items == null || items.isEmpty() || items.size() > 200) {
                        throw new Problem(at + ": \"items\" must be a list of 1 to 200 buttons");
                    }
                    for (Object item : items) {
                        entries.add(entry(ModuleDef.object(item, at), at + " (items)"));
                    }
                    ModuleMenu.Def menu = new ModuleMenu.Def(title, rows, List.copyOf(entries), rows == null && entries.stream().allMatch(e -> e.slot() == null));
                    return run -> run.menu(menu);
                }
                case "skipnight" -> {
                    effects.add(kind);
                    return run -> run.effect(null, kind, Map.of());
                }
                case "sidebar" -> {
                    effects.add(kind);
                    // null or false hides it
                    boolean hide = first == null || Boolean.FALSE.equals(first);
                    ModuleText title = hide ? null : text(first, at);
                    ModuleExpr lines = hide ? null : formula(s.get("lines"), at);
                    ModuleText animation = hide || s.get("animation") == null ? null : text(s.get("animation"), at);
                    return run -> run.each(target, id -> hide ? Map.of() : ModuleRun.map("title", title.render(run), "lines", lines.eval(run), "animation", animation == null ? "none" : animation.render(run)), kind);
                }
                case "bossbar" -> {
                    effects.add(kind);
                    boolean hide = first == null || Boolean.FALSE.equals(first);
                    ModuleText text = hide ? null : text(first, at);
                    ModuleText color = s.get("color") == null ? null : text(s.get("color"), at);
                    ModuleExpr progress = optional(s, "progress", at);
                    return run -> run.each(target, id -> hide ? Map.of() : ModuleRun.map("text", text.render(run), "color", color == null ? "white" : color.render(run),
                            "progress", progress == null ? 100.0 : progress.eval(run)), kind);
                }
                case "block", "fill", "summon", "drop", "explode", "lightning", "weather", "clock" -> {
                    effects.add(kind);
                    boolean asText = !WORLD_FORMULA.contains(kind);
                    ModuleText text = asText ? text(first, at) : null;
                    ModuleExpr value = asText ? null : formula(first, at);
                    Map<String, ModuleExpr> options = new LinkedHashMap<>();
                    for (String key : STEPS.get(kind)) {
                        if (!key.equals(kind) && !key.equals("name") && s.get(key) != null) {
                            options.put(key, formula(s.get(key), at));
                        }
                    }
                    for (String key : kind.equals("fill") ? List.of("from", "to") : kind.equals("block") || kind.equals("drop") || kind.equals("explode") || kind.equals("summon") ? List.of("at") : List.<String>of()) {
                        if (!options.containsKey(key)) {
                            throw new Problem(at + ": \"" + key + "\" is missing");
                        }
                    }
                    ModuleText name = s.get("name") == null ? null : text(s.get("name"), at);
                    return run -> {
                        Map<String, Object> v = values(run, "value", asText ? ModuleText.strip(text.render(run)) : value.eval(run), options);
                        if (name != null) {
                            v.put("name", name.render(run));
                        }
                        run.world(kind, v);
                    };
                }
                case "tablist" -> {
                    effects.add(kind);
                    ModuleText header = text(first, at);
                    ModuleText footer = s.get("footer") == null ? null : text(s.get("footer"), at);
                    return run -> run.each(target, id -> ModuleRun.map("header", header.render(run), "footer", footer == null ? "" : footer.render(run)), kind);
                }
                default -> {
                    effects.add(kind);
                    Map<String, ModuleExpr> options = new LinkedHashMap<>();
                    for (String key : STEPS.get(kind)) {
                        if (!key.equals(kind) && !key.equals("for") && !key.equals("who") && !key.equals("subtitle") && s.get(key) != null) {
                            options.put(key, formula(s.get(key), at));
                        }
                    }
                    ModuleExpr who = target != null ? target : optional(s, "who", at);
                    ModuleText subtitle = s.get("subtitle") == null ? null : text(s.get("subtitle"), at);
                    if (SIMPLE.contains(kind)) {
                        ModuleExpr value = formula(first, at);
                        return run -> run.each(who, id -> values(run, "value", value.eval(run), options), kind);
                    }
                    ModuleText text = text(first, at);
                    String name = TEXT_FIRST.get(kind);
                    return run -> run.each(who, id -> {
                        Map<String, Object> v = values(run, name, text.render(run), options);
                        if (subtitle != null) {
                            v.put("subtitle", subtitle.render(run));
                        }
                        return v;
                    }, kind);
                }
            }
        }

        private ModuleMenu.Entry entry(Map<String, Object> e, String at) {
            Object before = here;
            here = e;
            ModuleMenu.Entry made = button(e, at);
            here = before;
            return made;
        }

        private ModuleMenu.Entry button(Map<String, Object> e, String at) {
            ModuleDef.only(e, at, "item", "name", "lore", "slot", "when", "each", "in", "do", "close");
            String each = null;
            ModuleExpr in = null;
            if (e.get("each") != null) {
                if (!(e.get("each") instanceof String name) || !name.matches("[a-zA-Z][a-zA-Z0-9_]{0,31}")) {
                    throw new Problem(at + ": '" + e.get("each") + "' cannot be a name");
                }
                local(name);
                each = name;
                in = formula(e.get("in"), at);
            }
            local("click");
            return new ModuleMenu.Entry(formula(e.get("item"), at), e.get("name") == null ? null : text(e.get("name"), at), e.get("lore") == null ? null : text(e.get("lore"), at),
                    optional(e, "slot", at), optional(e, "when", at), each, in, e.get("do") == null ? Block.EMPTY : block(e.get("do"), at), Boolean.TRUE.equals(e.get("close")));
        }

        private static Map<String, Object> values(ModuleRun run, String name, Object value, Map<String, ModuleExpr> options) {
            Map<String, Object> out = new LinkedHashMap<>();
            out.put(name, value);
            options.forEach((k, e) -> out.put(k, e.eval(run)));
            return out;
        }
    }

    interface Values {
        Map<String, Object> of(UUID player);
    }
}
