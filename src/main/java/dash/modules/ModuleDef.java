package dash.modules;

import dash.mcp.McpJson;
import dash.modules.ModuleExpr.Problem;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * A module file, read and checked completely. A file with any mistake is refused with the place of the mistake, so a module never
 * fails half way because of a typo.
 */
public final class ModuleDef {
    public static final int FORMAT = 1;
    public static final int MAX_FILE = 512 * 1024;
    static final Pattern ID = Pattern.compile("[a-z][a-z0-9-]{1,31}");
    private static final Pattern NAME = Pattern.compile("[a-zA-Z][a-zA-Z0-9_]{0,31}");
    private static final Pattern NODE = Pattern.compile("[a-z][a-z0-9_-]{0,31}");
    static final Pattern COMMAND = Pattern.compile("[a-z0-9_-]{1,32}");
    private static final Pattern VERSION = Pattern.compile("[0-9A-Za-z.+-]{1,24}");
    private static final Pattern ICON = Pattern.compile("[a-z0-9_]{1,40}");
    public static final Set<String> CATEGORIES = Set.of("Team", "Teleport", "Players", "Server", "Fun", "Other");
    static final Set<String> EVENTS = Set.of("start", "stop", "join", "quit", "chat", "death", "respawn", "teleport", "bed", "sneak",
            "break", "place", "click", "attack", "talk", "hurt", "kill", "eat", "craft", "pickup", "drop", "fish", "advancement", "typed",
            "level", "world", "sprint", "swim", "glide", "day", "night", "enter", "leave", "signal");
    static final Set<String> TYPES = Set.of("text", "lines", "number", "toggle", "choice", "word", "words", "commands", "table", "webhook");
    static final Set<String> ARGUMENTS = Set.of("word", "text", "number", "player", "account");

    /** How the panel lets people choose a value instead of typing it. */
    static final Set<String> PICKS = Set.of("items", "item", "sound", "worlds", "command", "group");

    /** A value the admin can change. {@code columns} only for tables, {@code options} only for choices, {@code names}: how the panel calls them. */
    public record Setting(String id, String type, String label, String help, Object standard, double min, double max, List<String> options,
            List<Setting> columns, String pick, List<String> names) {
    }

    public record Argument(String name, String type, boolean optional, ModuleExpr suggest) {
    }

    public record Permission(String node, String label, String who) {
    }

    /** {@code repeat}: one command per row of a table setting, with the row as {@code item}. */
    record Command(String name, ModuleText nameText, List<String> aliases, String about, List<Argument> arguments, String node, boolean console,
            ModuleExpr cooldown, ModuleExpr repeat, ModuleSteps.Block steps) {
    }

    /** {@code when}: a condition or null. {@code area}: for enter and leave. {@code name}: for signals. */
    record Trigger(String on, ModuleExpr when, ModuleExpr area, String name, ModuleSteps.Block steps) {
    }

    /** Every {@code seconds}, or at the times of the day {@code at} ("18:00") on {@code days} (1 is Monday; empty: every day). */
    record Timer(double seconds, List<String> at, Set<Integer> days, boolean perPlayer, ModuleSteps.Block steps) {
    }

    /** Steps with a name that other steps can use with {@code call}. */
    record Own(String name, List<String> arguments, ModuleSteps.Block steps) {
    }

    record Button(String label, String icon, boolean danger, ModuleSteps.Block steps) {
    }

    /** A list on the module's page in the panel. */
    record ListView(String title, String icon, ModuleExpr each, String as, ModuleText line, ModuleText sub, String empty, List<Button> buttons) {
    }

    public final String id;
    public final String name;
    public final String version;
    public final String author;
    public final String about;
    public final String icon;
    public final String category;
    public final List<Setting> settings;
    public final Map<String, String> texts;
    /** language → text id → text */
    public final Map<String, Map<String, String>> languages;
    public final List<Permission> permissions;
    final List<Command> commands;
    final List<Trigger> triggers;
    final List<Timer> timers;
    final Map<String, Own> blocks;
    final List<ListView> lists;
    /** What players did can be the same on all servers of one NeoDash. */
    public final boolean share;
    /** The module's own page (HTML), shown in a closed frame; null for the look of Dash. */
    public final String page;
    /** What the module can do, found by reading its steps. */
    public final Set<String> effects;
    /** First words of the console commands it can run; "*" when they come from its settings. */
    public final Set<String> consoleCommands;
    /** First words of the commands that players run with their own rights; "*" when a setting or a formula decides. */
    public final Set<String> performs;
    /** First words of the console commands the author put into the standard settings. */
    public final Set<String> suggested;
    public final boolean cancels;
    public final String json;

    /** {@code trail}: gets the file and what reads it, to find the place of a mistake; or null. */
    private ModuleDef(String json, Object[] trail) {
        this.json = json;
        if (json == null || json.length() > MAX_FILE) {
            throw new Problem("The file is larger than " + MAX_FILE / 1024 + " KB.");
        }
        Map<String, Object> root;
        try {
            root = McpJson.parseObject(json.startsWith("\uFEFF") ? json.substring(1) : json);
        } catch (RuntimeException ex) {
            throw new Problem("The file is not valid JSON: " + ex.getMessage());
        }
        only(root, "module", "format", "id", "name", "version", "author", "about", "icon", "category", "settings", "texts", "languages", "permissions",
                "commands", "events", "timers", "blocks", "lists", "page", "share");
        share = Boolean.TRUE.equals(root.get("share"));
        if (!(root.get("format") instanceof Number f) || f.intValue() != FORMAT) {
            throw new Problem("\"format\" must be " + FORMAT + ". A higher number needs a newer Dash.");
        }
        id = match(root, "id", ID, "module");
        if (List.of("guide", "view", "build", "blocks").contains(id)) {
            throw new Problem("The id '" + id + "' is used by Dash itself. Please choose another one.");
        }
        name = line(root, "name", 40, true, "module");
        version = match(root, "version", VERSION, "module");
        author = line(root, "author", 40, true, "module");
        about = line(root, "about", 300, true, "module");
        String wantedIcon = line(root, "icon", 40, false, "module");
        icon = ICON.matcher(wantedIcon).matches() ? wantedIcon : "extension";
        String wanted = line(root, "category", 20, false, "module");
        category = CATEGORIES.contains(wanted) ? wanted : "Other";
        settings = settings(list(root, "settings", 60, "module"), "settings", true);
        texts = texts(object(root, "texts", "module"), "texts");
        languages = new LinkedHashMap<>();
        object(root, "languages", "module").forEach((language, value) -> {
            Map<String, String> translated = texts(object(value, "languages." + language), "languages." + language);
            for (String key : translated.keySet()) {
                if (!texts.containsKey(key)) {
                    throw new Problem("languages." + language + ": the text '" + key + "' does not exist");
                }
            }
            languages.put(language.toLowerCase(Locale.ROOT), translated);
        });

        ModuleSteps.Compiler compiler = new ModuleSteps.Compiler(this);
        if (trail != null) {
            trail[0] = root;
            trail[1] = compiler;
        }
        commands = new ArrayList<>();
        blocks = new LinkedHashMap<>();
        List<Object> own = list(root, "blocks", 60, "module");
        for (Object o : own) {
            compiler.own(match(object(o, "blocks"), "name", NAME, "blocks"));
        }
        for (Object o : own) {
            Map<String, Object> b = object(o, "blocks");
            compiler.here = b;
            only(b, "blocks", "name", "about", "args", "do");
            String called = match(b, "name", NAME, "blocks");
            List<String> arguments = new ArrayList<>();
            for (Object a : list(b, "args", 8, "blocks." + called)) {
                if (!(a instanceof String s) || !NAME.matcher(s).matches()) {
                    throw new Problem("blocks." + called + ": '" + a + "' cannot be a name");
                }
                compiler.local(s);
                arguments.add(s);
            }
            if (blocks.put(called, new Own(called, List.copyOf(arguments), compiler.block(b.get("do"), "blocks." + called))) != null) {
                throw new Problem("blocks: '" + called + "' exists twice");
            }
        }
        Map<String, Permission> nodes = new LinkedHashMap<>();
        for (Object o : list(root, "permissions", 30, "module")) {
            Map<String, Object> p = object(o, "permissions");
            only(p, "permissions", "id", "label", "who");
            String node = match(p, "id", NODE, "permissions");
            nodes.put(node, new Permission(node, line(p, "label", 80, true, "permissions"), who(p, "team", "permissions")));
        }
        Set<String> used = new LinkedHashSet<>();
        for (Object o : list(root, "commands", 60, "module")) {
            compiler.here = o;
            Command c = command(object(o, "commands"), compiler, nodes);
            for (String n : c.name() == null ? c.aliases() : plus(c.aliases(), c.name())) {
                if (!used.add(n)) {
                    throw new Problem("commands: /" + n + " exists twice");
                }
            }
            commands.add(c);
        }
        permissions = List.copyOf(nodes.values());
        triggers = new ArrayList<>();
        for (Object o : list(root, "events", 100, "module")) {
            Map<String, Object> e = object(o, "events");
            compiler.here = e;
            only(e, "events", "on", "when", "area", "name", "do");
            String on = line(e, "on", 20, true, "events");
            if (!EVENTS.contains(on)) {
                throw new Problem("events: '" + on + "' does not exist (use " + String.join(", ", new java.util.TreeSet<>(EVENTS)) + ")");
            }
            String at = "events." + on;
            boolean walks = on.equals("enter") || on.equals("leave");
            if (walks && e.get("area") == null) {
                throw new Problem(at + ": \"area\" is missing");
            }
            if (on.equals("typed")) {
                compiler.effects.add("typed");
            }
            triggers.add(new Trigger(on, e.get("when") == null ? null : compiler.formula(e.get("when"), at + ".when"), walks ? compiler.formula(e.get("area"), at + ".area") : null,
                    on.equals("signal") ? match(e, "name", NAME, at) : "", compiler.block(e.get("do"), at)));
        }
        timers = new ArrayList<>();
        for (Object o : list(root, "timers", 40, "module")) {
            Map<String, Object> t = object(o, "timers");
            compiler.here = t;
            only(t, "timers", "seconds", "at", "days", "for", "do");
            List<String> times = times(t);
            double seconds = t.get("seconds") instanceof Number n ? n.doubleValue() : 0;
            if (times.isEmpty() && (seconds < 1 || seconds > 86400)) {
                throw new Problem("timers: \"seconds\" must be 1 to 86400");
            }
            String who = line(t, "for", 10, false, "timers");
            if (!who.isEmpty() && !who.equals("players") && !who.equals("server")) {
                throw new Problem("timers: \"for\" is players or server");
            }
            timers.add(new Timer(seconds, times, days(t), who.equals("players"), compiler.block(t.get("do"), "timers")));
        }
        lists = new ArrayList<>();
        for (Object o : list(root, "lists", 10, "module")) {
            compiler.here = o;
            lists.add(listView(object(o, "lists"), compiler));
        }
        compiler.here = null;
        page = root.get("page") == null ? null : string(root, "page", "module");
        // formulas inside standard values and texts are checked with everything else
        texts.forEach((k, v) -> compiler.text(v, "texts." + k));
        languages.forEach((l, m) -> m.forEach((k, v) -> compiler.text(v, "languages." + l + "." + k)));
        for (Setting s : settings) {
            checkValue(s, s.standard(), compiler);
        }
        compiler.finish();
        effects = Set.copyOf(compiler.effects);
        consoleCommands = Set.copyOf(compiler.roots);
        performs = Set.copyOf(compiler.performs);
        cancels = compiler.cancels;
        Set<String> found = new java.util.TreeSet<>();
        settings.forEach(s -> commandsIn(s, s.standard()).forEach(c -> found.add(dash.security.ConsoleCommandPolicy.rootOf(c))));
        suggested = Set.copyOf(found);
    }

    private static List<String> times(Map<String, Object> t) {
        List<String> out = new ArrayList<>();
        List<Object> given = t.get("at") instanceof String s ? List.of(s) : list(t, "at", 24, "timers");
        for (Object o : given) {
            if (!(o instanceof String s) || !s.matches("([01][0-9]|2[0-3]):[0-5][0-9]")) {
                throw new Problem("timers: \"at\" is a time such as 18:00");
            }
            out.add(s);
        }
        return List.copyOf(out);
    }

    static final List<String> DAYS = List.of("mon", "tue", "wed", "thu", "fri", "sat", "sun");

    private static Set<Integer> days(Map<String, Object> t) {
        Set<Integer> out = new java.util.TreeSet<>();
        for (Object o : list(t, "days", 7, "timers")) {
            int day = DAYS.indexOf(String.valueOf(o));
            if (day < 0) {
                throw new Problem("timers: \"days\" are " + String.join(", ", DAYS));
            }
            out.add(day + 1);
        }
        return Set.copyOf(out);
    }

    /** All console commands in the value of a setting. */
    static List<String> commandsIn(Setting s, Object value) {
        List<String> out = new ArrayList<>();
        if (s.type().equals("commands") && value instanceof List<?> l) {
            l.stream().map(String::valueOf).filter(c -> !c.isBlank()).forEach(out::add);
        } else if (s.type().equals("table") && value instanceof List<?> rows) {
            for (Object row : rows) {
                Map<String, Object> cells = dash.mcp.McpJson.asObject(row);
                s.columns().forEach(c -> out.addAll(commandsIn(c, cells.get(c.id()))));
            }
        }
        return out;
    }

    /** Everything the module can do, to see whether another version can do more. */
    public Set<String> abilities() {
        Set<String> out = new java.util.TreeSet<>(effects);
        consoleCommands.forEach(c -> out.add("console " + c));
        suggested.forEach(c -> out.add("console " + c));
        performs.forEach(c -> out.add("player " + c));
        if (cancels) {
            out.add("cancel");
        }
        if (page != null) {
            out.add("page");
        }
        return out;
    }

    /** Reads a module file; {@link Problem} says what is wrong and where. */
    public static ModuleDef parse(String json) {
        try {
            return new ModuleDef(json, null);
        } catch (ClassCastException | IndexOutOfBoundsException | NullPointerException ex) {
            throw new Problem("The file is not a Dash module.");
        }
    }

    /** Reads a file only to look for mistakes. {@code where} is the way to the part with the mistake: ["commands", 0, "do", 2]. */
    public static Map<String, Object> check(String json) {
        Object[] trail = new Object[2];
        try {
            ModuleDef def = new ModuleDef(json, trail);
            return McpJson.obj("ok", true, "abilities", new ArrayList<Object>(def.abilities()));
        } catch (Problem | ClassCastException | IndexOutOfBoundsException | NullPointerException ex) {
            List<Object> where = new ArrayList<>();
            if (trail[1] instanceof ModuleSteps.Compiler c && c.here != null && !way(trail[0], c.here, where)) {
                where.clear();
            }
            return McpJson.obj("ok", false, "message", ex instanceof Problem ? ex.getMessage() : "The file is not a Dash module.", "where", where);
        }
    }

    private static boolean way(Object from, Object to, List<Object> out) {
        if (from == to) {
            return true;
        }
        if (from instanceof Map<?, ?> m) {
            for (Map.Entry<?, ?> e : m.entrySet()) {
                out.add(e.getKey());
                if (!"//".equals(e.getKey()) && way(e.getValue(), to, out)) {
                    return true;
                }
                out.remove(out.size() - 1);
            }
        } else if (from instanceof List<?> l) {
            for (int i = 0; i < l.size(); i++) {
                out.add((double) i);
                if (way(l.get(i), to, out)) {
                    return true;
                }
                out.remove(out.size() - 1);
            }
        }
        return false;
    }

    private Command command(Map<String, Object> c, ModuleSteps.Compiler compiler, Map<String, Permission> nodes) {
        only(c, "commands", "name", "aliases", "about", "args", "permission", "who", "console", "cooldown", "repeat", "do");
        ModuleExpr repeat = null;
        String name = null;
        ModuleText nameText = null;
        String at = "commands";
        if (c.get("repeat") != null) {
            compiler.local("item");
            repeat = compiler.formula(c.get("repeat"), at + ".repeat");
            nameText = compiler.text(string(c, "name", at), at + ".name");
        } else {
            name = match(c, "name", COMMAND, at);
            at = "/" + name;
        }
        List<Argument> arguments = new ArrayList<>();
        boolean optional = false;
        for (Object o : list(c, "args", 8, at)) {
            Map<String, Object> a = object(o, at);
            only(a, at, "name", "type", "optional", "suggest");
            String type = line(a, "type", 10, false, at);
            type = type.isEmpty() ? "word" : type;
            if (!ARGUMENTS.contains(type)) {
                throw new Problem(at + ": the argument type '" + type + "' does not exist");
            }
            if (!arguments.isEmpty() && arguments.get(arguments.size() - 1).type().equals("text")) {
                throw new Problem(at + ": an argument of the type text must be the last one");
            }
            boolean may = Boolean.TRUE.equals(a.get("optional"));
            if (optional && !may) {
                throw new Problem(at + ": after an optional argument all others must be optional");
            }
            optional = may;
            String argument = match(a, "name", NAME, at);
            compiler.local(argument);
            arguments.add(new Argument(argument, type, may, a.get("suggest") == null ? null : compiler.formula(a.get("suggest"), at + ".suggest")));
        }
        List<String> aliases = new ArrayList<>();
        for (Object o : list(c, "aliases", 10, at)) {
            if (!(o instanceof String s) || !COMMAND.matcher(s).matches()) {
                throw new Problem(at + ": '" + o + "' cannot be a command name");
            }
            aliases.add(s);
        }
        String about = line(c, "about", 120, false, at);
        String node = c.get("permission") == null ? name == null ? "use" : name : match(c, "permission", NODE, at);
        String who = who(c, "everyone", at);
        nodes.putIfAbsent(node, new Permission(node, name == null ? about : "/" + name, who));
        return new Command(name, nameText, List.copyOf(aliases), about, List.copyOf(arguments), node, Boolean.TRUE.equals(c.get("console")),
                c.get("cooldown") == null ? null : compiler.formula(c.get("cooldown"), at + ".cooldown"), repeat, compiler.block(c.get("do"), at));
    }

    private static ListView listView(Map<String, Object> v, ModuleSteps.Compiler compiler) {
        only(v, "lists", "title", "icon", "each", "as", "line", "sub", "empty", "buttons");
        String title = line(v, "title", 60, true, "lists");
        String at = "lists '" + title + "'";
        String as = v.get("as") == null ? "row" : match(v, "as", NAME, at);
        compiler.local(as);
        List<Button> buttons = new ArrayList<>();
        for (Object o : list(v, "buttons", 4, at)) {
            Map<String, Object> b = object(o, at);
            only(b, at, "label", "icon", "danger", "do");
            buttons.add(new Button(line(b, "label", 30, true, at), icon(b, "check"), Boolean.TRUE.equals(b.get("danger")), compiler.block(b.get("do"), at)));
        }
        return new ListView(title, icon(v, "list"), compiler.formula(v.get("each"), at), as, compiler.text(string(v, "line", at), at),
                compiler.text(line(v, "sub", 500, false, at), at), line(v, "empty", 120, false, at), List.copyOf(buttons));
    }

    // ------------------------------------------------------------------ settings

    private static List<Setting> settings(List<Object> items, String at, boolean tables) {
        List<Setting> out = new ArrayList<>();
        Set<String> seen = new LinkedHashSet<>();
        for (Object o : items) {
            Map<String, Object> s = object(o, at);
            only(s, at, "id", "type", "label", "help", "default", "min", "max", "options", "names", "columns", "pick");
            String id = match(s, "id", NAME, at);
            if (!seen.add(id)) {
                throw new Problem(at + ": '" + id + "' exists twice");
            }
            String type = line(s, "type", 10, true, at + "." + id);
            if (!TYPES.contains(type) || !tables && (type.equals("table") || type.equals("webhook"))) {
                throw new Problem(at + "." + id + ": the type '" + type + "' does not exist here");
            }
            List<String> options = new ArrayList<>();
            list(s, "options", 30, at).forEach(x -> options.add(String.valueOf(x)));
            if (type.equals("choice") && options.isEmpty()) {
                throw new Problem(at + "." + id + ": a choice needs \"options\"");
            }
            List<String> names = new ArrayList<>();
            list(s, "names", 30, at).forEach(x -> names.add(String.valueOf(x)));
            if (!names.isEmpty() && names.size() != options.size()) {
                throw new Problem(at + "." + id + ": \"names\" needs one name for each option");
            }
            List<Setting> columns = type.equals("table") ? settings(list(s, "columns", 8, at), at + "." + id, false) : List.of();
            if (type.equals("table") && columns.isEmpty()) {
                throw new Problem(at + "." + id + ": a table needs \"columns\"");
            }
            String pick = line(s, "pick", 10, false, at + "." + id);
            if (!pick.isEmpty() && !PICKS.contains(pick)) {
                throw new Problem(at + "." + id + ": \"pick\" is items, item, sound, worlds, command or group");
            }
            Setting bare = new Setting(id, type, line(s, "label", 80, true, at + "." + id), line(s, "help", 300, false, at + "." + id), null,
                    s.get("min") instanceof Number n ? n.doubleValue() : 0, s.get("max") instanceof Number n ? n.doubleValue() : 1_000_000, List.copyOf(options), columns, pick, List.copyOf(names));
            out.add(new Setting(bare.id, bare.type, bare.label, bare.help, clean(bare, s.get("default")), bare.min, bare.max, bare.options, bare.columns, pick, bare.names));
        }
        return List.copyOf(out);
    }

    /** The value in the form the setting needs; {@link Problem} (made for the admin) when it does not fit. Null gives the empty value. */
    static Object clean(Setting s, Object value) {
        switch (s.type()) {
            case "number" -> {
                double d = value == null ? Math.max(0, s.min()) : ModuleExpr.number(value);
                if (d < s.min() || d > s.max()) {
                    throw new Problem(s.label() + ": enter a number from " + ModuleExpr.text(s.min()) + " to " + ModuleExpr.text(s.max()) + ".");
                }
                return d;
            }
            case "webhook" -> {
                String text = value == null ? "" : value.toString().trim();
                if (!text.isEmpty() && !ModuleDiscord.ADDRESS.matcher(text).matches()) {
                    throw new Problem(s.label() + ": this is not the address of a Discord webhook.");
                }
                return text;
            }
            case "toggle" -> {
                return Boolean.TRUE.equals(value) || "true".equals(value) || "1".equals(value);
            }
            case "choice" -> {
                return value != null && s.options().contains(value.toString()) ? value.toString() : s.options().get(0);
            }
            case "lines", "words", "commands" -> {
                List<Object> out = new ArrayList<>();
                List<?> items = value instanceof List<?> l ? l : value == null ? List.of() : List.of(value.toString().split("\r?\n", -1));
                for (Object item : items) {
                    String text = checked(s, item);
                    if (s.type().equals("commands")) {
                        text = text.trim().replaceFirst("^/+", "");
                        String problem = text.isEmpty() ? null : ModuleSteps.commandProblem(text);
                        if (problem != null) {
                            throw new Problem(s.label() + ": " + problem);
                        }
                    }
                    if (s.type().equals("lines") || !text.isBlank()) {
                        out.add(s.type().equals("lines") ? text : text.trim());
                    }
                }
                while (!out.isEmpty() && out.get(out.size() - 1).toString().isBlank()) {
                    out.remove(out.size() - 1);
                }
                if (out.size() > 200) {
                    throw new Problem(s.label() + ": up to 200 lines are possible.");
                }
                return out;
            }
            case "table" -> {
                List<Object> out = new ArrayList<>();
                for (Object row : ModuleFunctions.items(value)) {
                    Map<String, Object> given = McpJson.asObject(row);
                    Map<String, Object> clean = new LinkedHashMap<>();
                    for (Setting column : s.columns()) {
                        clean.put(column.id(), clean(column, given == null || !given.containsKey(column.id()) ? column.standard() : given.get(column.id())));
                    }
                    out.add(clean);
                }
                if (out.size() > 200) {
                    throw new Problem(s.label() + ": up to 200 entries are possible.");
                }
                return out;
            }
            default -> {
                String text = checked(s, value);
                return s.type().equals("word") ? text.trim() : text;
            }
        }
    }

    private static String checked(Setting s, Object value) {
        String text = value == null ? "" : value.toString();
        if (text.length() > 2000) {
            throw new Problem(s.label() + ": up to 2000 characters are possible.");
        }
        if (s.type().equals("text") || s.type().equals("lines") || s.type().equals("commands")) {
            try {
                ModuleText.parse(text);
            } catch (Problem ex) {
                throw new Problem(s.label() + ": " + ex.getMessage());
            }
        }
        return text;
    }

    private static void checkValue(Setting s, Object value, ModuleSteps.Compiler compiler) {
        if (s.type().equals("text")) {
            compiler.text((String) value, "settings." + s.id());
        } else if (s.type().equals("lines") || s.type().equals("commands")) {
            for (Object line : (List<?>) value) {
                compiler.text((String) line, "settings." + s.id());
            }
        }
    }

    // ------------------------------------------------------------------ reading JSON

    static void only(Map<String, Object> map, String at, String... allowed) {
        for (String key : map.keySet()) {
            if (!key.equals("//") && !List.of(allowed).contains(key)) {
                throw new Problem(at + ": '" + key + "' does not exist here");
            }
        }
    }

    private static List<String> plus(List<String> list, String one) {
        List<String> out = new ArrayList<>(list);
        out.add(one);
        return out;
    }

    static Map<String, Object> object(Object value, String at) {
        Map<String, Object> map = McpJson.asObject(value);
        if (map == null) {
            throw new Problem(at + ": { ... } is expected");
        }
        return map;
    }

    private static Map<String, Object> object(Map<String, Object> in, String key, String at) {
        return in.get(key) == null ? Map.of() : object(in.get(key), at + "." + key);
    }

    static List<Object> list(Map<String, Object> in, String key, int most, String at) {
        if (in.get(key) == null) {
            return List.of();
        }
        List<Object> list = McpJson.asArray(in.get(key));
        if (list == null) {
            throw new Problem(at + "." + key + ": [ ... ] is expected");
        }
        if (list.size() > most) {
            throw new Problem(at + "." + key + ": up to " + most + " entries are possible");
        }
        return list;
    }

    private static String string(Map<String, Object> in, String key, String at) {
        if (!(in.get(key) instanceof String s)) {
            throw new Problem(at + ": \"" + key + "\" is missing");
        }
        return s;
    }

    private static String line(Map<String, Object> in, String key, int most, boolean needed, String at) {
        Object value = in.get(key);
        if (value == null && !needed) {
            return "";
        }
        String text = string(in, key, at);
        if (needed && text.isBlank() || text.length() > most || text.chars().anyMatch(Character::isISOControl)) {
            throw new Problem(at + ": \"" + key + "\" must have 1 to " + most + " characters");
        }
        return text;
    }

    private static String match(Map<String, Object> in, String key, Pattern pattern, String at) {
        String text = string(in, key, at);
        if (!pattern.matcher(text).matches()) {
            throw new Problem(at + ": \"" + key + "\" cannot be '" + ModuleExpr.shorten(text) + "' (allowed: " + pattern.pattern() + ")");
        }
        return text;
    }

    private static String icon(Map<String, Object> in, String standard) {
        return in.get("icon") instanceof String s && ICON.matcher(s).matches() ? s : standard;
    }

    private static String who(Map<String, Object> in, String standard, String at) {
        String who = line(in, "who", 10, false, at);
        if (!who.isEmpty() && !List.of("everyone", "team", "nobody").contains(who)) {
            throw new Problem(at + ": \"who\" is everyone, team or nobody");
        }
        return who.isEmpty() ? standard : who;
    }

    private static Map<String, String> texts(Map<String, Object> in, String at) {
        Map<String, String> out = new LinkedHashMap<>();
        in.forEach((key, value) -> {
            if (!NAME.matcher(key).matches() || !(value instanceof String s)) {
                throw new Problem(at + ": '" + key + "' must be a name with a text");
            }
            out.put(key, s);
        });
        return out;
    }
}
