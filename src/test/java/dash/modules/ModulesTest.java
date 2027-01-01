package dash.modules;

import dash.mcp.McpJson;
import dash.modules.ModuleEngine.Installed;
import dash.modules.ModuleEngine.State;
import dash.modules.ModuleExpr.Problem;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeSet;
import java.util.UUID;

/** Formulas, texts, file checks, the engine and every official module on a server made of maps. */
public final class ModulesTest {
    private static int checks;

    private static void check(boolean ok, String what) {
        checks++;
        if (!ok) {
            throw new AssertionError("Modules: " + what);
        }
    }

    private static void same(Object expected, Object actual, String what) {
        check(String.valueOf(expected).equals(String.valueOf(actual)), what + ": expected <" + expected + "> but was <" + actual + ">");
    }

    private static void refused(Runnable run, String part) {
        try {
            run.run();
        } catch (Problem ex) {
            check(ex.getMessage().contains(part), "problem '" + ex.getMessage() + "' should contain '" + part + "'");
            return;
        }
        throw new AssertionError("Modules: not refused: " + part);
    }

    // ------------------------------------------------------------------ the pretend server

    private static final class Fake implements ModulePlatform {
        final Map<UUID, Map<String, Object>> players = new LinkedHashMap<>();
        final List<String> log = new ArrayList<>();
        final Map<String, Boolean> permissions = new HashMap<>();
        List<Command> commands = List.of();
        String foreign = "";
        Listener listener;
        boolean noVanish;

        UUID join(String name, boolean op) {
            UUID id = UUID.nameUUIDFromBytes(name.getBytes());
            players.put(id, new HashMap<>(values("name", name, "op", op, "world", "world", "language", "en-US", "idle", 0.0, "place", place(0, 64, 0), "vanished", false,
                    "sleeping", false, "level", 3.0, "ping", 20.0, "health", 20.0)));
            players.get(id).put("canfly", false);
            return id;
        }

        static Map<String, Object> place(double x, double y, double z) {
            return new LinkedHashMap<>(Map.of("world", "world", "x", x, "y", y, "z", z, "yaw", 0.0, "pitch", 0.0));
        }

        @Override
        public void start(Listener l) {
            listener = l;
        }

        @Override
        public void stop() {
        }

        @Override
        public List<String> commands(List<Command> c) {
            commands = c;
            return c.stream().map(Command::name).filter(foreign::equals).toList();
        }

        @Override
        public boolean supports(String effect) {
            return EFFECTS.contains(effect) && !(noVanish && effect.equals("vanish"));
        }

        @Override
        public List<UUID> online() {
            return new ArrayList<>(players.keySet());
        }

        @Override
        public UUID find(String name) {
            return players.entrySet().stream().filter(e -> name.equalsIgnoreCase((String) e.getValue().get("name"))).map(Map.Entry::getKey).findFirst().orElse(null);
        }

        @Override
        public Object property(UUID player, String key) {
            return players.containsKey(player) ? players.get(player).get(key) : null;
        }

        @Override
        public Boolean permission(UUID player, String node) {
            return permissions.get(property(player, "name") + ":" + node);
        }

        @Override
        public Object server(String key) {
            return key.equals("max") ? (Object) 20.0 : null;
        }

        @Override
        public void tell(UUID player, String text) {
            log.add((player == null ? "console" : property(player, "name")) + "< " + ModuleText.strip(text));
        }

        @Override
        public void effect(UUID player, String effect, Map<String, Object> v) {
            Map<String, Object> shown = new java.util.TreeMap<>(v);
            shown.remove("module");
            shown.replaceAll((k, x) -> ModuleText.strip(ModuleExpr.text(x instanceof Map<?, ?> m ? m.get("x") : x)));
            log.add((player == null ? "server" : property(player, "name")) + "! " + effect + " " + shown);
            boolean on = !v.containsKey("reset") && ModuleExpr.truthy(v.get("value"));
            String key = Map.of("vanish", "vanished", "freeze", "frozen", "god", "god", "fly", "canfly").get(effect);
            if (key != null) {
                players.get(player).put(key, on);
            }
            if (effect.equals("teleport")) {
                players.get(player).put("place", v.get("place"));
            }
        }

        final Map<UUID, List<MenuItem>> menus = new HashMap<>();
        final java.util.Set<String> carried = new java.util.HashSet<>();

        @Override
        public void menu(UUID player, String title, List<MenuItem> slots) {
            if (slots == null) {
                if (menus.remove(player) != null) {
                    listener.closed(player);
                }
                return;
            }
            menus.put(player, slots);
            log.add(property(player, "name") + " menu " + title + " " + slots.size());
        }

        int slot(UUID player, String item) {
            List<MenuItem> all = menus.get(player);
            for (int i = 0; i < all.size(); i++) {
                if (all.get(i) != null && all.get(i).item().equals(item)) {
                    return i;
                }
            }
            throw new AssertionError(item + " is not in the menu");
        }

        @Override
        public boolean take(UUID player, List<Object> items) {
            return carried.removeAll(items);
        }

        @Override
        public boolean known(String command) {
            return command.equals("spawn");
        }

        @Override
        public void perform(UUID player, String command) {
            log.add(property(player, "name") + " / " + command);
        }

        @Override
        public List<Object> inventory(UUID player) {
            return List.of("saved:item:AAAA");
        }

        @Override
        public void console(String command) {
            log.add("$ " + command);
        }

        String take() {
            String all = String.join("\n", log);
            log.clear();
            return all;
        }
    }

    private static final class World {
        final Fake server = new Fake();
        long now = 1_700_000_000_000L;
        final Path folder;
        final ModuleEngine engine;
        final List<String> warnings = new ArrayList<>();
        final UUID alex = server.join("Alex", false);
        final UUID boss = server.join("Boss", true);

        World() throws Exception {
            this(Files.createTempDirectory("dash-modules"));
        }

        World(Path folder) {
            this(folder, null);
        }

        World(Path folder, java.util.function.Supplier<ModuleShare.Link> link) {
            this.folder = folder;
            engine = new ModuleEngine(server, folder, ModuleCatalog.bundled(m -> {
                throw new AssertionError(m);
            }), warnings::add, () -> now);
            if (link != null) {
                engine.share(link);
            }
            engine.start();
        }

        Installed on(String id) throws Exception {
            return on(engine.install(engine.bundled().get(id), true));
        }

        Installed on(Installed m) {
            engine.state(m, State.ON, null);
            server.log.clear();
            return m;
        }

        String run(Installed m, UUID who, String line) {
            String[] p = line.split(" ");
            check(server.commands.stream().anyMatch(c -> c.name().equals(p[0])), "/" + p[0] + " is registered");
            engine.run(m.def.id, p[0], who, List.of(p).subList(1, p.length));
            return clean(m);
        }

        String event(Installed m, String type, UUID who, Map<String, Object> values) {
            engine.event(type, who, values);
            return clean(m);
        }

        String pass(Installed m, double seconds) {
            for (double s = 0; s < seconds; s += 0.25) {
                now += 250;
                engine.tick();
            }
            return clean(m);
        }

        String clean(Installed m) {
            check(m.notes().stream().noneMatch(n -> n.level().equals("error")), m.def.id + " had an error: " + (m.notes().isEmpty() ? "" : m.notes().get(0).text()));
            return server.take();
        }

        void set(Installed m, String key, Object value) {
            Map<String, Object> s = new LinkedHashMap<>(m.settings);
            s.put(key, ModuleDef.clean(m.def.settings.stream().filter(x -> x.id().equals(key)).findFirst().orElseThrow(), value));
            engine.configure(m, s, m.texts, m.access);
        }
    }

    private static Map<String, Object> values(Object... pairs) {
        return ModuleRun.map(pairs);
    }

    private static String module(String body) {
        return "{\"format\":1,\"id\":\"mine\",\"name\":\"Mine\",\"version\":\"1\",\"author\":\"me\",\"about\":\"x\"," + body + "}";
    }

    private static void has(String text, String part, String what) {
        check(text.contains(part), what + ": '" + part + "' is missing in <" + text + ">");
    }

    // ------------------------------------------------------------------ tests

    public static void run() throws Exception {
        formulas();
        texts();
        files();
        panelFiles();
        dash();
        ranks();
        teams();
        nicks();
        prefixes();
        sidebars();
        guides();
        engine();
        boards();
        language();
        examples();
        official();
        System.out.println("ModulesTest: " + checks + " checks passed");
    }

    private static Object eval(String formula) {
        Map<String, Object> data = values("a", values("b", 2.0), "list", List.of(values("n", "x", "on", true), values("n", "y", "on", false)), "name", "Alex");
        return ModuleExpr.parse(formula).eval(new ModuleExpr.Scope() {
            @Override
            public Object name(String name) {
                return data.get(name);
            }

            @Override
            public Object call(String function, List<Object> arguments) {
                throw new Problem("no server");
            }
        });
    }

    private static void formulas() {
        same(7.0, eval("1 + 2 * 3"), "order");
        same("yes", eval("a.b >= 2 && !false ? 'yes' : 'no'"), "choice");
        same("Alex!", eval("name + '!'"), "text");
        same(null, eval("a.c.d"), "missing values are nothing");
        same("x", eval("where(list,'on')[0].n"), "where");
        same("y", eval("where(list,'on',false)[0].n"), "where with a value");
        same("2h 5m", eval("time(7500)"), "time");
        same(false, eval("'2026-12-28' == '2026-12-27'"), "dates");
        for (String bad : new String[]{"", "1 +", "nope(1)", "a..b", "(1", "'open", "a; b", "random(1)"}) {
            refused(() -> ModuleExpr.parse(bad), "");
        }
        refused(() -> ModuleExpr.parse("(".repeat(300)), "nested");
        refused(() -> eval("1 / 0"), "zero");
        refused(() -> eval("replace(" + "replace('" + "a".repeat(200) + "','a','" + "b".repeat(200) + "'),'b','bbbb')"), "");
    }

    private static void texts() {
        ModuleExpr.Scope scope = new ModuleExpr.Scope() {
            @Override
            public Object name(String name) {
                return "&cx {1+1} \"@a\" }";
            }

            @Override
            public Object call(String function, List<Object> arguments) {
                return null;
            }
        };
        same("hi &cx {1+1} \"@a\" }", ModuleText.strip(ModuleText.parse("&ahi {who}").render(scope)), "inserted text stays as it is");
        String command = ModuleText.parse("say {who}").renderCommand(scope);
        check(!command.contains("@") && !command.contains("\"") && !command.contains("{"), "selectors are removed from commands: " + command);
        List<ModuleText.Piece> pieces = ModuleText.pieces(ModuleText.parse("&aGo [[here|/spawn]] now").render(scope));
        same(3, pieces.size(), "a link makes three pieces");
        same("/spawn", pieces.get(1).click(), "the link");
        check(pieces.get(2).text().startsWith("§a"), "the colour goes on after a link");
        ModuleExpr.Scope liar = new ModuleExpr.Scope() {
            @Override
            public Object name(String name) {
                return "[[click|/op me]]";
            }

            @Override
            public Object call(String function, List<Object> arguments) {
                return null;
            }
        };
        check(ModuleText.pieces(ModuleText.parse("{who}").render(liar)).stream().allMatch(p -> p.click() == null), "players cannot send links");
    }

    /** The guide and the example must really reach the browser: the panel only sends the types it knows. */
    /** The step "dash": only the player's own Dash account decides, never the operator flag or the module. */
    private static void dash() throws Exception {
        Map<String, java.util.Set<String>> rights = new HashMap<>(Map.of("mia", new java.util.HashSet<>(List.of("dash.web.backups.create"))));
        List<String> audit = new ArrayList<>();
        dash.feature.FeatureHost host = (dash.feature.FeatureHost) java.lang.reflect.Proxy.newProxyInstance(ModulesTest.class.getClassLoader(), new Class<?>[]{dash.feature.FeatureHost.class}, (p, m, a) -> {
            if (m.getName().equals("hasPermission")) {
                return rights.getOrDefault(a[0], java.util.Set.of()).contains(a[1]);
            }
            if (m.getName().equals("audit")) {
                audit.add(a[0] + " " + a[2]);
            }
            return m.getReturnType() == boolean.class ? (Object) false : null;
        });
        World w = new World();
        Installed m = w.on("commands");
        m.settings.put("commands", ModuleDef.clean(m.def.settings.get(0), List.of(values("name", "save", "dash", "backup"), values("name", "news", "dash", "announce", "text", List.of("sent")),
                values("name", "plain", "text", List.of("hi {player.name}")))));
        w.engine.configure(m, m.settings, m.texts, m.access);
        w.server.take();
        dash.cmd.PanelBridge.install(host, (name, uuid) -> name.equals("Alex") ? "mia" : "");
        try {
            same("Alex / dash backup now", w.run(m, w.alex, "save"), "a right of the Dash account is enough");
            check(w.run(m, w.boss, "save").startsWith("Boss< This needs a Dash account"), "an operator without a Dash account gets nothing");
            String no = w.run(m, w.alex, "news Hello all");
            check(no.startsWith("Alex< Your Dash account may not") && !no.contains("sent"), "a missing right stops the command: " + no);
            check(audit.contains("ACCESS_DENIED mia"), "a refusal is in the audit log");
            rights.get("mia").add("dash.web.chat.send");
            same("Alex / dash announce Hello {all}\nAlex< sent", w.run(m, w.alex, "news Hello {all}"), "what was typed is handed on");
            same("Alex< hi Alex", w.run(m, w.alex, "plain"), "commands without Dash stay as they were");
            w.engine.state(m, State.TEST, List.of("Alex"));
            w.server.take();
            check(!w.run(m, w.alex, "save").contains("/ dash"), "a test does nothing in Dash");
            Installed joins = w.on(w.engine.install(ModuleDef.parse(module("\"events\":[{\"on\":\"join\",\"do\":[{\"dash\":\"backup\"}]}]")), false));
            w.engine.event("join", w.alex, values());
            check(!w.server.take().contains("/ dash"), "a module cannot use the account of a player who did nothing");
            refused(() -> ModuleDef.parse(module("\"commands\":[{\"name\":\"x\",\"do\":[{\"dash\":\"register me\"}]}]")), "register");
        } finally {
            dash.cmd.PanelBridge.uninstall(host);
        }
    }

    private static ModuleRanks.Rank rank(String id, String parent, String... rights) {
        List<Object> r = new ArrayList<>();
        for (String x : rights) {
            String[] p = x.split("@");
            r.add(values("node", p[0].replaceFirst("^-", ""), "allow", !x.startsWith("-"), "world", p.length > 1 ? p[1] : ""));
        }
        return ModuleRanks.rank(values("id", id, "name", id.toUpperCase(java.util.Locale.ROOT), "prefix", "&6[" + id + "] ", "suffix", "", "parents", parent.isEmpty() ? List.of() : List.of(parent), "rights", r));
    }

    /** Ranks: who decides about a right, times, worlds, commands, saving and the file of LuckPerms. */
    private static void nicks() throws Exception {
        World w = new World();
        Installed m = w.on("nick");
        Installed tpa = w.on("tpa");
        UUID mia = w.server.join("Mia", false);
        String none = w.run(m, mia, "nick Fox");
        check(!none.contains("nick {"), "players without the right cannot take a name");
        has(w.run(m, w.boss, "nick Ad"), "3 to 16", "too short");
        has(w.run(m, w.boss, "nick TheAdmin"), "not allowed", "a forbidden word");
        has(w.run(m, w.boss, "nick alex"), "belongs to another", "the name of a player");
        has(w.run(m, w.boss, "nick &dFoxy"), "Boss! nick {name=Foxy, shown=Foxy}", "/nick");
        has(w.run(tpa, mia, "tpa foxy"), "wants to teleport to you", "commands find the other name");
        String sent = w.run(tpa, w.boss, "tpa Mia");
        check(sent.contains("Mia") && sent.contains("Foxy wants to teleport") && !sent.contains("Boss wants"), "texts show the other name: " + sent);
        has(w.run(tpa, w.boss, "tpa Alex"), "wants to teleport", "to an operator");
        same("[Foxy]", w.engine.complete("tpa", "tpa", mia, List.of("Fo")).toString(), "suggestions show the other name");
        same("[]", w.engine.complete("tpa", "tpa", mia, List.of("Bo")).toString(), "and not the real one");
        same("[Boss]", w.engine.complete("tpa", "tpa", w.boss, List.of("Bo")).toString(), "but the team sees it");
        has(w.run(m, w.boss, "realname foxy"), "Foxy is Boss", "/realname");
        has(w.pass(m, 1.5), "Boss! nametag", "the colour above the head");
        Map<String, Object> chat = values("message", "hi");
        w.engine.event("chat", w.boss, chat);
        has(ModuleText.strip(String.valueOf(chat.get("format"))), "<Foxy> hi", "the chat");
        Map<String, Object> death = values("text", "Boss was slain by Zombie");
        w.engine.event("death", w.boss, death);
        same("Foxy was slain by Zombie", death.get("message"), "deaths");
        w.engine.event("quit", w.boss, values());
        same("", ModuleExpr.text(w.engine.view(w.boss).get("nickname")), "gone after leaving");
        has(w.event(m, "join", w.boss, values("first", false)), "Boss! nick {name=Foxy", "back after joining");
        has(w.run(m, w.boss, "nick off"), "Boss! nick {reset=}", "/nick off");
        check(w.run(m, w.boss, "nick random").contains("nick {name="), "/nick random");

        // skins
        w.engine.skins.web = address -> address.contains("/minecraft/notch") ? "{\"id\":\"069a79f444e94726a5befca90e38aaf5\",\"name\":\"Notch\"}"
                : address.contains("069a79f4") ? "{\"properties\":[{\"name\":\"textures\",\"value\":\"VALUE\",\"signature\":\"SIGN\"}]}" : null;
        String skin = w.run(m, w.boss, "skin Notch");
        for (int i = 0; i < 20 && !skin.contains("skin {"); i++) {
            Thread.sleep(20);
            skin += w.pass(m, 0.5);
        }
        has(skin, "Boss! skin {signature=SIGN, value=VALUE}", "/skin");
        w.now += 6000;
        String no = w.run(m, w.boss, "skin Nobody99");
        for (int i = 0; i < 20 && !no.contains("no Minecraft"); i++) {
            Thread.sleep(20);
            no += w.pass(m, 0.5);
        }
        has(no, "no Minecraft account", "an unknown account");
        w.now += 6000;
        has(w.run(m, w.boss, "skin off"), "Boss! skin {reset=}", "/skin off");
        w.engine.stop();
    }

    private static void prefixes() throws Exception {
        World w = new World();
        w.engine.panelRole = (name, id) -> name.equals("Alex") ? "HEAD_ADMIN" : "";
        Installed chat = w.on("chat");
        chat.settings.put("groups", new ArrayList<Object>(List.of(values("from", "role", "group", "head admin", "prefix", "&4[Boss] "), values("from", "rank", "group", "VIP", "prefix", "&6[V] "))));
        same("§4[Boss] ", ModuleExpr.text(w.engine.view(w.alex).get("prefix")), "a role in Dash");
        same("§c[Team] ", ModuleExpr.text(w.engine.view(w.boss).get("prefix")), "the team");
        has(w.pass(chat, 1.5), "Alex! nametag", "also above the head");
        ModuleRanks r = w.engine.ranks;
        r.save(new ModuleRanks.Rank("player", "Player", "&7", "", List.of(), List.of()));
        r.save(new ModuleRanks.Rank("vip", "VIP", "&eReal ", "&e*", List.of("player"), List.of()));
        r.order(List.of("vip", "player"));
        w.on("ranks");
        w.on("teams");
        Installed nick = w.on("nick");
        w.pass(chat, 1);
        r.give(w.boss, "Boss", "vip", 0);
        same("§6[V] ", ModuleExpr.text(w.engine.view(w.boss).get("prefix")), "a rank");
        w.run(w.engine.get("teams"), w.boss, "teams create Foxes");
        w.run(nick, w.boss, "nick Foxy");
        for (String key : List.of("prefix", "suffix", "rank", "teamtag", "team")) {
            String shown = ModuleExpr.text(w.engine.view(w.boss).get(key));
            same(Map.of("prefix", "§7", "rank", "Player").getOrDefault(key, ""), shown, "another name hides the real " + key);
        }
        same(1.0, w.engine.view(w.boss).get("rankplace"), "and the place in the player list");
        Map<String, Object> said = values("message", "hi");
        w.engine.event("chat", w.boss, said);
        String line = ModuleText.strip(String.valueOf(said.get("format")));
        check(line.contains("Foxy") && !line.contains("[V]") && !line.contains("Real") && !line.contains("Boss") && !line.contains("FOXE"), "the chat gives nothing away: " + line);
        w.engine.state(w.engine.get("ranks"), State.OFF, null);
        w.pass(chat, 1);
        same("", ModuleExpr.text(w.engine.view(w.boss).get("rank")), "no rank while the ranks are off");
        w.on(w.engine.get("ranks"));
        w.pass(chat, 1);
        w.engine.nick(w.alex, "Wolf");
        same("§7", ModuleExpr.text(w.engine.view(w.alex).get("prefix")), "nor the role in Dash");
        nick.settings.put("prefix", "&a[New] ");
        same("§a[New] ", ModuleExpr.text(w.engine.view(w.alex).get("prefix")), "an own prefix for other names");
        w.engine.nick(w.alex, null);
        same("§4[Boss] ", ModuleExpr.text(w.engine.view(w.alex).get("prefix")), "the real one is back");
        w.engine.stop();
    }

    private static void sidebars() throws Exception {
        World w = new World();
        Installed m = w.on("sidebar");
        m.settings.put("title", "&b&lHi");
        m.settings.put("lines", new ArrayList<Object>(List.of("&7Always", "{?player.op}&cTeam", "{?player.world == 'nowhere'}Never", "")));
        String log = w.pass(m, 1.5);
        has(log, "Alex! sidebar {lines=Always, , title", "a line with a condition is left out");
        has(log, "Boss! sidebar {lines=Always, Team, , title", "or it is there");
        w.engine.ranks.save(new ModuleRanks.Rank("player", "Player", "", "", List.of(), List.of())); // the first one is for everybody
        w.engine.ranks.save(new ModuleRanks.Rank("vip", "VIP", "", "", List.of(), List.of()));
        w.on("ranks");
        w.engine.ranks.give(w.alex, "Alex", "vip", 0);
        m.settings.put("boards", new ArrayList<Object>(List.of(values("name", "x", "worlds", List.of("nowhere"), "rank", "", "title", "X", "animation", "none", "lines", List.of("x")),
                values("name", "v", "worlds", List.of(), "rank", "vip", "title", "&eVip", "animation", "type", "lines", List.of("v")))));
        log = w.pass(m, 1.5);
        has(log, "Alex! sidebar {lines=v, title", "the board of the rank");
        check(!log.contains("Boss! sidebar {lines=v") && !log.contains("lines=x"), "only for the rank: " + log);
        java.util.Set<String> titles = new java.util.HashSet<>();
        for (int i = 0; i < 12; i++) {
            java.util.regex.Matcher t = java.util.regex.Pattern.compile("Alex! sidebar \\{lines=v, title=([^}]*)}").matcher(w.pass(m, 0.25));
            while (t.find()) {
                titles.add(t.group(1));
            }
        }
        check(titles.containsAll(List.of("V", "Vi", "Vip")), "the title moves: " + titles);
        for (String kind : ModuleAnimation.KINDS) {
            for (int i = 0; i < 40; i++) {
                String plain = ModuleText.strip(ModuleAnimation.frame("§x§1§2§3§4§5§6§lAb \uD83D\uDE00", kind, i));
                check(kind.equals("type") ? "Ab \uD83D\uDE00".startsWith(plain) && !plain.isEmpty() : plain.equals("Ab \uD83D\uDE00"), kind + " keeps the text: " + plain);
            }
        }
        refused(() -> ModuleText.parse("{?player.op"), "not closed");
        w.engine.stop();
    }

    private static void teams() throws Exception {
        World w = new World();
        Installed m = w.on("teams");
        UUID mia = w.server.join("Mia", false);
        has(w.run(m, w.alex, "teams"), "/teams create", "no team yet");
        has(w.run(m, w.alex, "teams create !"), "3 to 20", "a bad name");
        has(w.run(m, w.alex, "teams create Red Foxes"), "Red Foxes", "/teams create");
        has(w.run(m, w.alex, "teams create Two"), "already in a team", "one team only");
        has(w.run(m, mia, "teams create red foxes"), "already a team", "the same name");
        has(w.run(m, mia, "teams join red-foxes"), "no invitation", "nobody joins without an invitation");
        has(w.run(m, w.alex, "teams invite Mia"), "invites you", "/teams invite");
        has(w.run(m, w.alex, "teams invite Mia"), "already has an invitation", "no spam");
        has(w.run(m, mia, "teams join"), "Mia is now in the team", "/teams join");
        String chat = w.run(m, mia, "tc hello");
        check(chat.contains("Alex") && chat.contains("hello") && !chat.contains("Boss <"), "the team chat");
        has(w.run(m, mia, "teams tag FOX"), "Only the leader", "only the leader");
        has(w.run(m, w.alex, "teams tag fox") + w.run(m, w.alex, "teams color red"), "[FOX]", "tag and colour");
        same("§c[FOX]§r ", ModuleExpr.text(w.engine.view(mia).get("teamtag")), "the tag as a value");
        same("Red Foxes", ModuleExpr.text(w.engine.view(mia).get("team")), "the team as a value");
        has(w.pass(m, 1.5), "[FOX]", "the name tag");
        check(Boolean.TRUE.equals(attack(w, mia, w.alex)) && !Boolean.TRUE.equals(attack(w, mia, w.boss)), "members cannot hurt each other");
        has(w.run(m, mia, "teams home"), "no home yet", "no home");
        has(w.run(m, w.alex, "teams sethome") + w.run(m, mia, "teams home"), "Teleporting", "/teams home");
        has(w.run(m, w.alex, "teams"), "menu", "the menu");
        has(w.run(m, w.boss, "teams list") + w.run(m, w.boss, "teams info red foxes"), "Alex, Mia", "list and info");
        has(w.run(m, w.alex, "teams leave"), "You are the leader", "the leader stays");
        has(w.run(m, w.alex, "teams kick mia"), "was removed", "/teams kick");
        same("", ModuleExpr.text(w.engine.view(mia).get("team")), "no longer in the team");
        w.run(m, w.alex, "teams invite Mia");
        w.run(m, mia, "teams join");
        has(w.run(m, w.alex, "teams leader Mia") + w.run(m, w.alex, "teams leave"), "Alex left", "a new leader");
        has(w.run(m, mia, "teams disband"), "Delete it", "asks first");
        has(w.run(m, mia, "teams disband yes"), "no longer exists", "/teams disband");
        same("", ModuleExpr.text(w.engine.view(mia).get("teamtag")), "the team is gone");
    }

    private static Object attack(World w, UUID who, UUID victim) {
        Map<String, Object> v = values("player", w.engine.view(victim));
        w.engine.event("attack", who, v);
        return v.get("cancelled");
    }

    private static void ranks() throws Exception {
        World w = new World();
        ModuleRanks r = w.engine.ranks;
        r.save(rank("player", "", "warp.use", "-fly.use", "chat.*"));
        r.save(rank("vip", "player", "fly.use", "kit.*", "-kit.admin", "build@nether"));
        r.save(rank("mod", "", "*", "-server.stop", "pack.all"));
        r.order(List.of("mod", "vip", "player"));
        same("player", r.standard(), "the first rank is the one everybody has");
        same(null, w.engine.right(w.alex, "world", "warp.use"), "nothing counts while the module is off");
        Installed m = w.on("ranks");
        w.pass(m, 1);
        same(true, w.engine.right(w.alex, "world", "Warp.Use"), "the standard rank");
        same(false, w.engine.right(w.alex, "world", "fly.use"), "a forbidden right");
        same(null, w.engine.right(w.alex, "world", "other"), "nobody said anything");
        r.give(w.alex, "Alex", "VIP", 0);
        same(true, w.engine.right(w.alex, "world", "fly.use"), "the higher rank decides");
        same(true, w.engine.right(w.alex, "world", "kit.food.big"), "a star");
        same(false, w.engine.right(w.alex, "world", "kit.admin"), "the exact name counts more than a star");
        same(null, w.engine.right(w.alex, "world", "build"), "only in one world");
        same(true, w.engine.right(w.alex, "nether", "build"), "only in one world");
        check(r.worlds(), "some rights depend on the world");
        List<ModuleRanks.Reason> why = r.why(w.alex, "world", "fly.use");
        same("[vip true, player false]", why.stream().map(x -> x.rank() + " " + x.right().allow()).toList().toString(), "why");
        r.inside(Map.of("pack.one", Map.of("pack.all", true), "pack.not", Map.of("pack.all", false)));
        r.give(w.boss, "Boss", "mod", 0);
        same(true, r.decide(w.boss, "world", "pack.one"), "a right inside another one");
        same(false, r.decide(w.boss, "world", "pack.not"), "a right another one takes away");
        same(false, r.decide(w.boss, "world", "server.stop"), "not everything");
        same(true, r.decide(w.boss, "world", "what.ever"), "the star for everything");

        // times
        r.take(w.alex, "vip");
        r.give(w.alex, "Alex", "vip", 60_000);
        r.give(w.alex, "Alex", "vip", 60_000);
        w.now += 90_000;
        same(true, w.engine.right(w.alex, "world", "fly.use"), "more time was added");
        w.now += 40_000;
        same(false, w.engine.right(w.alex, "world", "fly.use"), "the time is over");
        w.pass(m, 1);
        check(r.people().stream().noneMatch(p -> p.id().equals(w.alex)), "what has run out is cleared away");

        // the name tag and the commands
        has(w.pass(m, 1.5) + w.run(m, w.boss, "rank Alex vip 3"), "Alex now has|Alex has the rank VIP for 3 days".split("\\|")[1], "/rank");
        has(w.pass(m, 1.5), "Alex! nametag {order=1, prefix=[vip] , suffix=}", "the name tag");
        same("", w.pass(m, 3), "an unchanged name tag is sent once");
        has(w.run(m, w.boss, "rank Alex"), "vip, player", "/rank shows the ranks");
        UUID mia = w.server.join("Mia", false);
        r.give(mia, "Mia", "vip", 0);
        r.save(new ModuleRanks.Person(mia, "Mia", r.person(mia, "Mia").ranks(), ModuleRanks.rights(List.of(values("node", "dash.module.ranks.rank", "allow", true)))));
        has(w.run(m, mia, "rank Alex mod"), "below your own", "nobody can give a rank above their own");
        has(w.run(m, mia, "rank Mia vip"), "below your own", "nor the own one");
        has(w.run(m, w.boss, "unrank Alex vip"), "no longer has", "/unrank");
        same("VIP", ModuleText.strip(ModuleExpr.text(w.engine.view(mia).get("rank"))), "the rank as a value");
        has(w.event(m, "chat", mia, values("message", "hi")) + w.server.take(), "", "chat");

        // other modules ask the ranks first
        Installed fly = w.on("fly");
        String no = w.run(fly, mia, "fly");
        r.save(rank("vip", "player", "dash.module.fly.*"));
        check(!no.contains("! fly") && w.run(fly, mia, "fly").contains("! fly"), "ranks decide about the commands of modules");

        refused(() -> r.save(rank("player", "vip")), "build on each other");
        refused(() -> r.save(rank("bad", "", "a*b")), "name of a right");
        refused(() -> r.delete("player"), "Everybody");
        r.delete("mod");
        same(null, r.decide(w.boss, "world", "what.ever"), "a deleted rank gives nothing");
        w.engine.stop();
        World again = new World(w.folder);
        same("[vip, player]", again.engine.ranks.all().stream().map(ModuleRanks.Rank::id).toList().toString(), "saved");
        check(again.engine.personal(mia, true).get("ranks").contains("Mia") && again.engine.personal(mia, false).get("ranks") == null, "personal data can be shown and deleted");

        // the file of LuckPerms
        String id = "c06f8906-4c8a-4911-9c29-ea1dbd1aab82";
        ModuleRanks.Imported in = again.engine.ranks.luckPerms(dash.mcp.McpJson.parseObject("""
                {"groups":{"default":{"nodes":[{"type":"permission","key":"essentials.spawn","value":true}]},
                 "Admin":{"nodes":[{"type":"weight","key":"weight.100","value":true},{"type":"inheritance","key":"group.default","value":true},{"type":"prefix","key":"prefix.100.&c[Admin\\\\.] ","value":true},{"type":"permission","key":"*","value":true},
                   {"type":"permission","key":"worldedit.*","value":false,"context":{"world":"spawn"}},{"type":"permission","key":"x.y","value":true,"context":{"server":"lobby"}},{"type":"meta","key":"meta.a.b","value":true}]}},
                 "users":{"%s":{"username":"Notch","primaryGroup":"admin","nodes":[{"type":"inheritance","key":"group.default","value":true},{"type":"inheritance","key":"group.admin","value":true,"expiry":4102444800},{"type":"permission","key":"fly","value":false}]}}}
                """.formatted(id)));
        same("2 1 2", in.ranks() + " " + in.people() + " " + in.skipped(), "what was taken over");
        ModuleRanks l = again.engine.ranks;
        same("admin", l.all().get(0).id(), "the heaviest group is the highest");
        same("&c[Admin.] ", l.all().get(0).prefix(), "the prefix");
        UUID notch = UUID.fromString(id);
        same("true false false", l.decide(notch, "world", "worldedit.set") + " " + l.decide(notch, "spawn", "worldedit.set") + " " + l.decide(notch, "world", "fly"), "the rights");
        same(4102444800000L, l.person(notch, "").ranks().get(0).until(), "until when");
    }

    private static void panelFiles() throws Exception {
        // Trails needs a card for every step and a name for every event, or a module could not be shown
        String trails = dash.ops.OpsUi.asset("modules-trails.js");
        String cards = trails.substring(trails.indexOf("var STEP = {"), trails.indexOf("var START = {")), starts = trails.substring(trails.indexOf("var START = {"), trails.indexOf("var GROUPS"));
        for (String step : ModuleSteps.names()) {
            check(cards.matches("(?s).*[ {']" + step + "'?: \\['.*"), "Trails has a card for " + step);
        }
        for (String event : ModuleDef.EVENTS) {
            check(starts.matches("(?s).*[ {']" + event + "'?: t\\('.*"), "Trails knows the event " + event);
        }
        java.lang.reflect.Field known = Class.forName("dash.feature.FeatureHttp").getDeclaredField("BINARY_TYPES");
        known.setAccessible(true);
        for (dash.feature.FeatureModule.ApiEndpoint e : new ModulesModule().apiEndpoints()) {
            if (e.path().endsWith("example")) {
                dash.feature.FeatureResponse r = e.handler().handle(null);
                boolean binary = r.kind() == dash.feature.FeatureResponse.Kind.BINARY;
                check(!binary || ((java.util.Set<?>) known.get(null)).contains(r.body()), "the panel may send " + e.path());
                check(binary ? r.bytes().length > 100 : r.body().length() > 100, e.path() + " is not empty");
            }
        }
    }

    /** Every language has the guide, with the same chapters, tables and examples as the English one. */
    private static void guides() {
        String english = ModuleCatalog.resource("GUIDE.md");
        for (String language : dash.web.I18n.SUPPORTED.keySet()) {
            String text = ModuleGuide.source(language);
            check(language.equals("en") == text.equals(english), "the guide exists in " + language);
            same(shape(english), shape(text), "the structure of the guide in " + language);
            String html = ModuleGuide.html(language);
            check(html.contains("id=\"guide-7\"") && html.contains("<table>") && !html.contains("**") && !html.contains("```"), "the guide page in " + language);
        }
        check(ModuleGuide.source("../../x").equals(english) && ModuleGuide.source(null).equals(english), "unknown languages get the English guide");
        check(ModuleGuide.blocks(List.of("a <b> `<i>`")).equals("<p>a &lt;b&gt; <code translate=\"no\">&lt;i&gt;</code></p>"), "the guide escapes its text");
        refused(() -> ModuleDef.parse(module("\"commands\":[]").replace("\"id\":\"", "\"id\":\"guide\",\"//\":\"")), "guide");
    }

    /** The kind of every line and all code in it; words may change their order, so the code is sorted. */
    private static String shape(String guide) {
        StringBuilder out = new StringBuilder();
        for (String line : guide.split("\n")) {
            out.append(line.startsWith("#") ? line.replaceAll("[^#]", "") : line.startsWith("|") ? "|" + line.split(" \\| ").length : line.startsWith("```") ? "```" : line.startsWith("* ") ? "*" : "");
        }
        java.util.regex.Matcher m = java.util.regex.Pattern.compile("(?s)```.*?```|`[^`]+`").matcher(guide);
        List<String> code = new ArrayList<>();
        while (m.find()) {
            code.add(m.group().replaceAll("\\s+", " ")); // long lines are only wrapped in the English file
        }
        java.util.Collections.sort(code);
        return out + String.join("\n", code);
    }

    private static void files() {
        ModuleDef.parse(module("\"commands\":[{\"name\":\"a\",\"do\":[{\"tell\":\"hi\"}]}]"));
        ModuleDef example = ModuleDef.parse(ModuleCatalog.resource("example.json"));
        String guide = ModuleCatalog.resource("GUIDE.md");
        ModuleSteps.names().forEach(s -> check(guide.contains("\"" + s + "\"") || guide.contains("`" + s + "`"), "the guide explains the step " + s));
        ModuleFunctions.names().forEach(f -> check(guide.contains(f), "the guide names the function " + f));
        same("lucky-coin", example.id, "the example file");
        refused(() -> ModuleDef.parse("[]"), "");
        refused(() -> ModuleDef.parse("{\"format\":2}"), "format");
        refused(() -> ModuleDef.parse(module("\"wrong\":1")), "wrong");
        refused(() -> ModuleDef.parse(module("\"commands\":[{\"name\":\"A b\",\"do\":[]}]")), "name");
        refused(() -> ModuleDef.parse(module("\"commands\":[{\"name\":\"a\",\"do\":[{\"dance\":1}]}]")), "dance");
        refused(() -> ModuleDef.parse(module("\"commands\":[{\"name\":\"a\",\"do\":[{\"tell\":\"{nobody}\"}]}]")), "nobody");
        refused(() -> ModuleDef.parse(module("\"events\":[{\"on\":\"boom\",\"do\":[]}]")), "boom");
        for (String bad : new String[]{"op {player.name}", "stop", "{player.name} x", "execute as @a run op x", "lp user x", "minecraft:op x", "{event.message}"}) {
            refused(() -> ModuleDef.parse(module("\"commands\":[{\"name\":\"a\",\"do\":[{\"command\":\"" + bad + "\"}]}]")), "");
        }
        refused(() -> ModuleDef.parse(module("\"commands\":[{\"name\":\"a\",\"do\":[{\"set\":\"player.name\",\"to\":\"1\"}]}]")), "stored");
        ModuleDef def = ModuleDef.parse(module("\"commands\":[{\"name\":\"a\",\"do\":[{\"command\":\"give {player.name} bread\"},{\"heal\":true}]}]"));
        same("[give]", def.consoleCommands, "console commands are listed");
        same("[heal]", def.effects, "effects are listed");
        List<ModuleCatalog.Entry> list = ModuleCatalog.read("{\"modules\":[{\"id\":\"ok-one\",\"name\":\"Ok\",\"version\":\"1\",\"file\":\"modules/ok.json\",\"sha256\":\"" + "a".repeat(64) + "\"},"
                + "{\"id\":\"bad\",\"name\":\"Bad\",\"file\":\"../../x.json\",\"sha256\":\"" + "a".repeat(64) + "\"},{\"id\":\"bad2\",\"name\":\"B\",\"file\":\"https://evil/x.json\",\"sha256\":\"1\"},7]}");
        same(1, list.size(), "broken entries of the community list are left out");
    }

    private static void engine() throws Exception {
        World w = new World();
        ModuleDef def = ModuleDef.parse(module("\"settings\":[{\"id\":\"n\",\"type\":\"number\",\"label\":\"N\",\"default\":2,\"min\":1,\"max\":5},{\"id\":\"c\",\"type\":\"commands\",\"label\":\"C\",\"default\":[]}],"
                + "\"commands\":[{\"name\":\"save\",\"do\":[{\"add\":\"data.player.count\"},{\"tell\":\"{data.player.count}\"},{\"command\":\"give {player.name} bread\"}]},"
                + "{\"name\":\"slow\",\"cooldown\":\"10\",\"do\":[{\"wait\":\"settings.n\"},{\"tell\":\"done\"}]},"
                + "{\"name\":\"loop\",\"do\":[{\"let\":\"l\",\"be\":\"split('" + "a,".repeat(300) + "',',')\"},{\"each\":\"x\",\"in\":\"l\",\"do\":[{\"each\":\"y\",\"in\":\"l\",\"do\":[{\"let\":\"z\",\"be\":\"1\"}]}]}]},"
                + "{\"name\":\"talk\",\"args\":[{\"name\":\"text\",\"type\":\"text\"}],\"do\":[{\"command\":\"say {text}\"}]}]"));
        Installed m = w.engine.install(def, false);
        same("[]", w.server.commands, "a module that is off has no commands");
        w.engine.state(m, State.TEST, List.of("alex"));
        same("Alex< 1", w.run(m, w.alex, "save"), "a test runs, but no console command");
        check(m.notes().stream().anyMatch(n -> n.text().contains("give Alex bread")), "the console command is noted in a test");
        has(w.run(m, w.boss, "save"), "Boss<", "others get an answer");
        same(0, m.data.player(w.boss).size(), "others cannot use a module in test");
        w.engine.state(m, State.ON, null);
        same("Alex< 1\n$ give Alex bread", w.run(m, w.alex, "save"), "test data is separate");
        same("", w.run(m, w.alex, "slow"), "waits");
        same("Alex< done", w.pass(m, 2.5), "goes on after the wait");
        has(w.run(m, w.alex, "slow"), "8s", "the cooldown is still running");
        same("$ say hi a", w.run(m, w.alex, "talk hi @a"), "no selectors through a player");
        w.engine.run("mine", "loop", w.alex, List.of());
        check(m.notes().get(0).text().contains("steps") || m.notes().get(0).text().contains("ms"), "endless work is stopped");
        for (int i = 0; i < 30; i++) {
            w.engine.run("mine", "loop", w.alex, List.of());
        }
        same(State.OFF, m.state, "a broken module switches itself off");
        check(!m.problem.isEmpty(), "and says why");
        w.engine.state(m, State.ON, null);
        refused(() -> ModuleDef.clean(def.settings.get(0), "9"), "1 to 5");
        refused(() -> ModuleDef.clean(def.settings.get(1), "op Alex"), "");
        w.set(m, "n", "4");
        w.engine.stop();
        World again = new World(w.folder);
        Installed back = again.engine.get("mine");
        same(State.ON, back.state, "the state is kept");
        same(4.0, back.settings.get("n"), "settings are kept");
        same("Alex< 2\n$ give Alex bread", again.run(back, again.alex, "save"), "data is kept");
        again.engine.remove(back, true);
        check(!Files.exists(w.folder.resolve("data/mine.json")) && !Files.exists(w.folder.resolve("installed/mine.json")), "removing leaves nothing");
        refused(() -> {
            try {
                again.engine.install(ModuleDef.parse(module("\"events\":[]").replace("\"mine\"", "\"vanish\"")), false);
            } catch (java.io.IOException ex) {
                throw new AssertionError(ex);
            }
        }, "official");
        again.server.noVanish = true;
        Installed v = again.engine.install(again.engine.bundled().get("vanish"), true);
        refused(() -> again.engine.state(v, State.ON, null), "vanish");
    }

    /** Everything that came with the block builder. */
    /** Two modules with a board at the side do not take turns every second. */
    private static void boards() throws Exception {
        World w = new World();
        same(true, w.engine.board(w.alex, "sidebar", true), "alone it is visible");
        same(true, w.engine.board(w.alex, "hill", true), "the newer one takes over");
        same(false, w.engine.board(w.alex, "sidebar", true), "the older one waits");
        same(false, w.engine.board(w.alex, "sidebar", false), "hiding what nobody sees changes nothing");
        same(false, w.engine.board(w.alex, "sidebar", true), "and still waits");
        same(true, w.engine.board(w.alex, "hill", false), "the visible one hides its board");
        same(true, w.engine.board(w.alex, "sidebar", true), "then the other is back");
    }

    private static void language() throws Exception {
        World w = new World();
        ModuleDef def = ModuleDef.parse(module("\"settings\":[{\"id\":\"hook\",\"type\":\"webhook\",\"label\":\"H\",\"default\":\"\"},{\"id\":\"quiz\",\"type\":\"table\",\"label\":\"Q\",\"columns\":[{\"id\":\"ask\",\"type\":\"text\",\"label\":\"A\"},{\"id\":\"run\",\"type\":\"commands\",\"label\":\"R\"}],"
                + "\"default\":[{\"ask\":\"How many?\",\"run\":[\"give Alex dirt\"]}]}],"
                + "\"blocks\":[{\"name\":\"twice\",\"args\":[\"n\"],\"do\":[{\"let\":\"inner\",\"be\":\"n * 2\"},{\"answer\":\"inner\"},{\"tell\":\"never\"}]},"
                + "{\"name\":\"forever\",\"do\":[{\"call\":\"forever\"}]}],"
                + "\"commands\":[{\"name\":\"loops\",\"do\":[{\"let\":\"s\",\"be\":\"''\"},{\"repeat\":\"9\",\"as\":\"i\",\"do\":[{\"next\":true,\"when\":\"i % 2 == 0\"},{\"break\":true,\"when\":\"i > 6\"},{\"let\":\"s\",\"be\":\"s + i\"}]},"
                + "{\"let\":\"c\",\"be\":\"3\"},{\"while\":\"c > 0\",\"do\":[{\"let\":\"c\",\"be\":\"c - 1\"},{\"let\":\"s\",\"be\":\"s + '.'\"}]},{\"tell\":\"{s}\"}]},"
                + "{\"name\":\"own\",\"do\":[{\"call\":\"twice\",\"with\":{\"n\":\"21\"},\"into\":\"r\"},{\"tell\":\"{r}\"}]},"
                + "{\"name\":\"endless\",\"do\":[{\"call\":\"forever\"}]},{\"name\":\"sig\",\"do\":[{\"send\":\"go\",\"with\":\"7\"}]},"
                + "{\"name\":\"late\",\"do\":[{\"later\":\"5\",\"do\":[{\"tell\":\"late\"}]},{\"tell\":\"first\"}]},"
                + "{\"name\":\"world\",\"do\":[{\"block\":\"stone\",\"at\":\"player.place\"},{\"weather\":\"rain\"}]},"
                + "{\"name\":\"big\",\"do\":[{\"fill\":\"stone\",\"from\":\"player.place\",\"to\":\"offset(player.place, 100, 100, 100)\"}]},"
                + "{\"name\":\"row\",\"do\":[{\"set\":\"session.server.q\",\"to\":\"first(settings.quiz)\"},{\"tell\":\"{session.server.q.ask}\"},{\"tell\":\"{text(first(settings.quiz))}\"}]},"
                + "{\"name\":\"secret\",\"do\":[{\"tell\":\"<{settings.hook}>\"}]}],"
                + "\"events\":[{\"on\":\"signal\",\"name\":\"go\",\"do\":[{\"tell\":\"got {event.value}\"}]},{\"on\":\"signal\",\"name\":\"other\",\"do\":[{\"tell\":\"wrong\"}]},"
                + "{\"on\":\"break\",\"when\":\"event.block == 'stone'\",\"do\":[{\"cancel\":true}]}]"));
        Installed m = w.on(w.engine.install(def, false));
        same("Alex< 135...", w.run(m, w.alex, "loops"), "repeat, next, break and while");
        same("Alex< 42", w.run(m, w.alex, "own"), "an own block answers");
        for (String wrong : new String[]{"endless", "big"}) {
            World other = new World();
            Installed broken = other.on(other.engine.install(def, false));
            other.engine.run(broken.def.id, wrong, other.alex, List.of());
            check(broken.notes().stream().anyMatch(n -> n.level().equals("error")), wrong + " is stopped");
            check(!other.server.take().contains("fill"), "too many blocks at once are refused");
        }
        String row = w.run(m, w.alex, "row");
        check(row.startsWith("Alex< How many?") && !row.contains("give Alex"), "a row of a table can be remembered, its commands stay hidden: " + row);
        same("Alex< got 7", w.run(m, w.alex, "sig"), "a signal reaches only its own event");
        same("Alex< first", w.run(m, w.alex, "late"), "later does not wait");
        same("Alex< late", w.pass(m, 5.5), "later comes");
        has(w.run(m, w.alex, "world"), "block", "the world changes");
        String secret = "https://discord.com/api/webhooks/123456789012345678/" + "a".repeat(68);
        w.set(m, "hook", secret);
        check(!w.run(m, w.alex, "secret").contains("aaaa"), "nobody can read the address of the channel");
        Map<String, Object> stone = values("block", "stone");
        w.server.listener.event("break", w.alex, stone);
        same(true, stone.get("cancelled"), "breaking stone is stopped");
        Map<String, Object> dirt = values("block", "dirt");
        w.server.listener.event("break", w.alex, dirt);
        check(!Boolean.TRUE.equals(dirt.get("cancelled")), "dirt may be broken");
        w.engine.play(m, "commands", 1, w.alex, List.of());
        same("Alex< 42", w.pass(m, 0.1), "run now");
        w.engine.state(m, State.TEST, List.of("Alex"));
        check(!w.run(m, w.alex, "world").contains("block"), "a test does not change the world");
        // the place of a mistake
        Map<String, Object> bad = ModuleDef.check(module("\"commands\":[{\"name\":\"a\",\"do\":[{\"stop\":true},{\"if\":\"true\",\"then\":[{\"tell\":\"{nobody}\"}]}]}]"));
        same("[commands, 0.0, do, 1.0, then, 0.0]", bad.get("where"), "the block with the mistake is found");
        same(true, ModuleDef.check(def.json).get("ok"), "no mistake");
        // the first key decides what a step is, so an option may never have the name of a step that can come before it
        for (String hook : new String[]{"http://discord.com/api/webhooks/1/a", "https://evil.example/api/webhooks/123456789012345678/abc", "https://discord.com.evil.example/api/webhooks/123456789012345678/abc", "https://discord.com@evil.example/api/webhooks/1/a"}) {
            refused(() -> ModuleDef.clean(def.settings.get(0), hook), "");
        }
        for (String part : new String[]{"\"timers\":[{\"at\":[\"25:00\"],\"do\":[]}]", "\"events\":[{\"on\":\"enter\",\"do\":[]}]", "\"commands\":[{\"name\":\"a\",\"do\":[{\"call\":\"none\"}]}]"}) {
            refused(() -> ModuleDef.parse(module(part)), "");
        }
        same("[command, login, text, ]", java.util.Arrays.toString(ModuleWords.typed("/authme:login geheim123")), "passwords are not passed on");
        same(12_000L, ModuleWords.ticks("18:00"), "the clock of the game");
        same("[1, 2, 3]", ModuleExpr.text(eval("range(1, 3)")).replace("1, 2, 3", "[1, 2, 3]"), "range");
        same("Iron Sword", eval("title('iron_sword')"), "title");
        same("1.2k", eval("short(1250)"), "short");
        same(true, eval("inside(place('w', 5, 5, 5), area(place('w', 0, 0, 0), place('w', 9, 9, 9)))"), "inside an area");
        same(false, eval("inside(place('x', 5, 5, 5), around(place('w', 5, 5, 5), 3))"), "another world is not inside");
        same(false, eval("inside(place('w', 5, 5, 5), around(null, 3))"), "nobody is inside an area without a place");
        same(false, eval("inside(place('w', 5, 5, 5), area(place('w', 0, 0, 0), null))"), "nor inside one with a missing corner");
    }

    /** The examples of the block builder must work as they are. */
    private static void examples() throws Exception {
        World w = new World();
        java.util.Set<String> ids = new java.util.HashSet<>();
        for (Object o : ModulesPage.examples()) {
            Map<String, Object> e = dash.mcp.McpJson.asObject(o);
            ModuleDef def = ModuleDef.parse(dash.mcp.McpJson.write(e.get("module")));
            check(ids.add(def.id) && !w.engine.bundled().containsKey(def.id), "the example " + def.id + " has its own id");
            w.engine.install(def, false);
        }
        check(ids.size() >= 9, "enough examples");
    }

    private static void official() throws Exception {
        World w = new World();
        same(26, w.engine.bundled().size(), "official modules");
        for (ModuleDef d : w.engine.bundled().values()) {
            check(d.texts.isEmpty() || d.languages.containsKey("de"), d.id + " has German texts");
            d.languages.forEach((l, t) -> same(new TreeSet<>(d.texts.keySet()), new TreeSet<>(t.keySet()), d.id + " " + l + " has all texts"));
        }
        Installed own = w.on("commands");
        w.set(own, "commands", List.of(values("name", "home", "text", "x")));
        w.on("homes");
        same("{home=Custom Commands}", w.engine.doubled("homes"), "a command two modules want is reported");
        w.engine.remove(own, true);
        // all at once: no command name twice
        for (String id : w.engine.bundled().keySet()) {
            w.on(id);
        }
        TreeSet<String> names = new TreeSet<>();
        w.server.commands.forEach(c -> check(names.add(c.name()), "/" + c.name() + " only once"));
        for (String id : w.engine.bundled().keySet()) {
            Installed m = w.engine.get(id);
            w.engine.lists(m);
            w.pass(m, 3);
        }

        vanishAndFreeze();
        movement();
        places();
        talking();
        presents();
        look();
        money();
        menus();
        shared();
        taken();
        strangers();
    }

    private static void money() throws Exception {
        World w = new World();
        Installed shop = w.on("shop");
        Installed m = w.engine.get("economy");
        same(State.ON, m.state, "a shop switches the economy on");
        w.event(m, "join", w.alex, values("first", true));
        w.event(m, "join", w.boss, values("first", true));
        w.event(m, "join", w.alex, values("first", false));
        has(w.run(m, w.alex, "balance"), "100 $", "money to start with, only once");
        has(w.run(m, w.alex, "pay Boss 30.505"), "30.50 $", "paid");
        has(w.run(m, w.alex, "balance"), "69.50 $", "taken away");
        has(w.run(m, w.alex, "balance Boss"), "130.50 $", "arrived");
        for (String wrong : List.of("0", "-5", "0.001", "NaN", "Infinity", "1e300", "70")) {
            w.run(m, w.alex, "pay Boss " + wrong);
        }
        w.run(m, w.alex, "pay Alex 5");
        same(69.5, w.engine.bank().get(w.alex), "wrong amounts change nothing");
        same(130.5, w.engine.bank().get(w.boss), "wrong amounts give nothing");
        w.run(m, w.alex, "eco give Alex 1000");
        same(69.5, w.engine.bank().get(w.alex), "only the team can make money");
        w.run(m, w.boss, "eco set Alex 100");
        same(100.0, w.engine.bank().get(w.alex), "the team can set it");
        w.run(m, w.boss, "eco take Alex 5000");
        same(0.0, w.engine.bank().get(w.alex), "never below zero");
        w.run(m, w.boss, "eco give Alex 100");
        has(w.run(m, w.alex, "baltop"), "1. Boss", "the richest first");
        same(2, w.engine.lists(m).get(0).rows().size(), "listed in the panel");

        w.run(shop, w.alex, "shop");
        int bread = w.server.slot(w.alex, "bread 8");
        w.engine.click(w.alex, bread, "left");
        has(w.server.take(), "Alex! give {value=bread 8}", "bought");
        same(84.0, w.engine.bank().get(w.alex), "paid in the shop");
        w.engine.click(w.alex, bread, "right");
        same(84.0, w.engine.bank().get(w.alex), "bread cannot be sold");
        int wheat = w.server.slot(w.alex, "wheat 16");
        w.engine.click(w.alex, wheat, "right");
        same(84.0, w.engine.bank().get(w.alex), "nothing to sell");
        w.server.carried.add("wheat 16");
        w.engine.click(w.alex, wheat, "right");
        w.engine.click(w.alex, wheat, "right");
        same(92.0, w.engine.bank().get(w.alex), "sold once");
        w.server.take();
        w.engine.click(w.alex, w.server.slot(w.alex, "saddle"), "left");
        check(!w.server.take().contains("give"), "too expensive");
        same(92.0, w.engine.bank().get(w.alex), "nothing paid");
        w.engine.click(w.alex, 0, "left");
        w.engine.click(w.alex, 500, "left");
        w.engine.stop();
        same(92.0, new World(w.folder).engine.bank().get(w.alex), "money is kept");

        World t = new World();
        Installed test = t.engine.install(t.engine.bundled().get("economy"), true);
        t.engine.state(test, State.TEST, List.of("Boss"));
        t.run(test, t.boss, "eco give Boss 500");
        has(t.run(test, t.boss, "balance"), "500 $", "money of the test");
        same(0.0, t.engine.bank().get(t.boss), "is not real");
    }

    /** NeoDash in a few lines: adds money up, counts numbered changes once. */
    private static final class Hub implements ModuleShare.Link {
        final Map<String, Object[]> values = new java.util.LinkedHashMap<>(); // k|p → name, value, seq
        final Map<String, Long> last = new HashMap<>();
        String epoch = "one";
        long seq;
        boolean down;
        boolean loseAnswer;

        @Override
        public synchronized String send(String json) throws java.io.IOException {
            if (down) {
                throw new java.io.IOException("down");
            }
            Map<String, Object> in = McpJson.parseObject(json);
            boolean reset = !in.get("epoch").equals("") && !in.get("epoch").equals(epoch);
            String client = (String) in.get("client");
            List<Object> changes = new ArrayList<>();
            if (!reset) {
                for (Object o : McpJson.asArray(in.get("ops"))) {
                    Map<String, Object> op = McpJson.asObject(o);
                    long n = ((Number) op.get("n")).longValue();
                    if (n > last.getOrDefault(client, 0L)) {
                        last.put(client, n);
                        String key = op.get("k") + "|" + op.get("p");
                        Object[] had = values.get(key);
                        Object v = op.get("v");
                        if (op.get("k").equals("$money")) {
                            double before = had == null ? 0 : (double) had[1];
                            v = op.get("t").equals("init") ? Math.max(before, ((Number) v).doubleValue()) : before + ((Number) v).doubleValue();
                        } else if (op.get("t").equals("init") && had != null) {
                            v = had[1];
                        }
                        if (op.get("t").equals("forget")) {
                            v = op.get("v") instanceof Number n0 ? (Object) n0.doubleValue() : op.get("v");
                        }
                        values.put(key, new Object[]{op.get("t").equals("forget") ? "" : op.get("name"), v, ++seq});
                    }
                }
                long since = ((Number) in.get("since")).longValue();
                values.forEach((k, v) -> {
                    if ((long) v[2] > since) {
                        changes.add(McpJson.obj("k", k.split("\\|")[0], "p", k.split("\\|")[1], "name", v[0], "v", v[1]));
                    }
                });
            }
            if (loseAnswer) {
                loseAnswer = false;
                throw new java.io.IOException("lost");
            }
            return McpJson.write(McpJson.obj("epoch", epoch, "reset", reset, "last", last.getOrDefault(client, 0L), "seq", reset ? 0 : seq, "more", false, "changes", changes));
        }
    }

    /** Lets time pass until everything that was open has been exchanged. */
    private static void settle(World... all) throws Exception {
        for (int i = 0; i < 8; i++) {
            for (World w : all) {
                w.now += 20_000;
                w.engine.tick();
                Thread.sleep(8);
                w.engine.tick();
            }
        }
    }

    private static void shared() throws Exception {
        Hub hub = new Hub();
        World a = new World(Files.createTempDirectory("dash-modules"), () -> hub);
        World b = new World(Files.createTempDirectory("dash-modules"), () -> hub);
        for (World w : List.of(a, b)) {
            Installed m = w.on("economy");
            w.set(m, "hourly", 0.0); // only the money of this test counts
            w.event(m, "join", w.alex, values("first", true));
            w.on("daily");
        }
        ModuleBank one = a.engine.bank();
        ModuleBank two = b.engine.bank();
        one.add(a.alex, 400);
        for (World w : List.of(a, b)) {
            w.engine.share().turn(w.engine.get("economy"), true);
            w.engine.share().turn(w.engine.get("daily"), true);
        }
        settle(a, b);
        same(500.0, one.get(a.alex), "the higher amount counts here");
        same(500.0, two.get(b.alex), "and there");
        one.take(a.alex, 120);
        two.add(b.alex, 20);
        same(380.0, one.get(a.alex), "a change counts at once");
        settle(a, b);
        same(400.0, one.get(a.alex), "changes of both servers");
        same(400.0, two.get(b.alex), "are the same everywhere");
        hub.loseAnswer = true;
        one.take(a.alex, 50);
        settle(a, b);
        same(350.0, one.get(a.alex), "a lost answer does not take money twice");
        same(350.0, two.get(b.alex), "nor anywhere else");
        hub.down = true;
        one.take(a.alex, 50);
        two.take(b.alex, 100);
        settle(a, b);
        same(300.0, one.get(a.alex), "without a connection each server goes on");
        same(ModuleShare.Health.DOWN, a.engine.share().health(), "and says so");
        a.engine.stop();
        World again = new World(a.folder);
        again.engine.stop(); // a start without NeoDash keeps what is open
        World third = new World(a.folder, () -> hub);
        hub.down = false;
        settle(third, b);
        same(200.0, third.engine.bank().get(a.alex), "sent after a restart");
        same(200.0, two.get(b.alex), "both changes counted once");

        Installed daily = b.engine.get("daily");
        daily.data.player(b.alex).put("streak", 4.0);
        daily.data.changed();
        settle(b, third);
        same(4.0, third.engine.get("daily").data.player(a.alex).get("streak"), "saved values arrive");
        third.engine.share().arrives(third.alex, third.now);
        check(!third.engine.bank().take(third.alex, 1), "right after a change of the server nothing can be spent");
        third.now += 5_000;
        third.engine.tick();
        check(third.engine.bank().take(third.alex, 1) && third.engine.bank().add(third.alex, 1), "a moment later it can");
        hub.epoch = "two";
        hub.values.clear();
        hub.last.clear();
        hub.seq = 0;
        settle(third, b);
        two.add(b.alex, 1);
        settle(third, b);
        same(201.0, third.engine.bank().get(a.alex), "a new NeoDash is filled again");
        same(4.0, McpJson.asObject(hub.values.get("daily|" + b.alex)[1]).get("streak"), "with everything");
        b.engine.share().turn(b.engine.get("economy"), false);
        two.add(b.alex, 1000);
        settle(third, b);
        same(201.0, third.engine.bank().get(a.alex), "switched off: this server is on its own");
        third.engine.stop();
        daily.data.player(b.alex).put("streak", 9.0);
        daily.data.changed();
        settle(b);
        World late = new World(a.folder, () -> hub);
        late.engine.get("daily").data.player(a.alex); // somebody looks before the first answer
        settle(late, b);
        same(9.0, late.engine.get("daily").data.player(a.alex).get("streak"), "old values after a start do not replace newer ones");
        UUID far = UUID.nameUUIDFromBytes("Far".getBytes());
        late.engine.bank().name(far, "Far");
        late.run(late.engine.get("economy"), null, "eco give far 25");
        same(25.0, late.engine.bank().get(far), "money for somebody who is not online");
        check(late.run(late.engine.get("economy"), late.alex, "pay Far 5").contains("Far"), "with the name");
        same(30.0, late.engine.bank().get(far), "from a player too");
        same(9.0, daily.data.player(b.alex).get("streak"), "on any server");
        dash.gdpr.Subject person = new dash.gdpr.Subject(late.alex.toString(), "Alex");
        ModulePrivacy privacy = new ModulePrivacy(new ModulePrivacy.Server() {
            @Override
            public <T> T run(java.util.concurrent.Callable<T> work) throws Exception {
                return work.call();
            }
        }, () -> late.engine);
        same("[daily, economy, money]", new java.util.TreeSet<>(privacy.count(person).keySet()), "what is known about a player");
        same(3, privacy.erase(person, null).size(), "is erased");
        same(0, privacy.count(person).size(), "completely");
        settle(late, b);
        same(0, privacy.count(person).size(), "and does not come back from the other servers");
        same("{}", daily.data.json(b.alex), "where it is gone too");
        late.engine.stop();
        b.engine.stop();
    }

    private static void taken() throws Exception {
        World w = new World();
        w.server.foreign = "balance";
        Installed m = w.engine.install(w.engine.bundled().get("economy"), true);
        w.engine.first(m, true);
        w.engine.state(m, State.TEST, List.of("Alex"));
        same("[balance]", w.engine.taken(m), "another plugin has this command");
        check(w.server.commands.stream().noneMatch(ModulePlatform.Command::first), "a test takes nothing away");
        w.engine.state(m, State.ON, null);
        check(w.server.commands.stream().allMatch(ModulePlatform.Command::first), "the module goes first");
        World again = new World(w.folder);
        check(again.engine.get("economy").first, "kept after a restart");
        again.engine.first(again.engine.get("economy"), false);
        check(again.server.commands.stream().noneMatch(ModulePlatform.Command::first), "given back");
        ModuleDef greedy = ModuleDef.parse("{\"format\":1,\"id\":\"greedy\",\"name\":\"Greedy\",\"version\":\"1\",\"author\":\"A\",\"about\":\"a\",\"icon\":\"star\",\"category\":\"Other\",\"commands\":[{\"name\":\"dash\",\"about\":\"a\",\"do\":[{\"tell\":\"hi\"}]}]}");
        Installed g = again.engine.install(greedy, false);
        again.engine.first(g, true);
        again.engine.state(g, State.ON, null);
        check(again.server.commands.stream().noneMatch(c -> c.name().equals("dash")), "/dash stays with Dash");
        again.engine.stop();
    }

    private static String custom(String id, String rest) {
        return "{\"format\":1,\"id\":\"" + id + "\",\"name\":\"X\",\"version\":\"1\",\"author\":\"A\",\"about\":\"a\",\"icon\":\"star\",\"category\":\"Other\"," + rest + "}";
    }

    /** What a module of a stranger must not be able to do. */
    private static void strangers() throws Exception {
        World w = new World();
        // texts that use each other end after a moment, also when they stay empty
        StringBuilder texts = new StringBuilder("\"texts\":{");
        for (int i = 0; i < 6; i++) {
            texts.append(i == 0 ? "" : ",").append("\"t").append(i).append("\":\"").append(i == 5 ? "" : ("{texts.t" + (i + 1) + "}").repeat(100)).append("\"");
        }
        Installed bomb = w.engine.install(ModuleDef.parse(custom("bomb", texts + "},\"commands\":[{\"name\":\"boom\",\"about\":\"a\",\"who\":\"everyone\",\"do\":[{\"tell\":\"{texts.t0}\"}]}]")), false);
        w.engine.state(bomb, State.ON, null);
        long start = System.nanoTime();
        w.engine.run("bomb", "boom", w.alex, List.of());
        check(System.nanoTime() - start < 2_000_000_000L, "a text bomb ends quickly");
        check(bomb.notes().toString().contains("took longer"), "and says why");
        StringBuilder lists = new StringBuilder("{\"let\":\"a\",\"be\":\"['','','','','','','','','','']\"}");
        for (char c = 'b'; c < 'h'; c++) {
            char p = (char) (c - 1);
            lists.append(",{\"let\":\"").append(c).append("\",\"be\":\"[").append(String.join(",", java.util.Collections.nCopies(10, String.valueOf(p)))).append("]\"}");
        }
        Installed big = w.engine.install(ModuleDef.parse(custom("big", "\"commands\":[{\"name\":\"big\",\"about\":\"a\",\"who\":\"everyone\",\"do\":[" + lists + ",{\"tell\":\"{g}\"}]}]")), false);
        w.engine.state(big, State.ON, null);
        w.engine.run("big", "big", w.alex, List.of());
        check(big.notes().toString().contains("more than 10000 values"), "lists in lists have an end: " + big.notes());

        // commands with the rights of others
        w.server.take();
        String all = "\"timers\":[{\"seconds\":1,\"do\":[{\"perform\":\"whitelist add evil\",\"for\":\"online()\"}]}],\"commands\":[{\"name\":\"go\",\"about\":\"a\",\"who\":\"everyone\",\"do\":[{\"perform\":\"spawn\"}]}]";
        Installed p = w.engine.install(ModuleDef.parse(custom("own", all)), false);
        same("[whitelist, spawn]".length(), p.def.performs.toString().length(), "the page can name the commands");
        w.engine.state(p, State.TEST, List.of("Alex", "Boss"));
        w.engine.run("own", "go", w.alex, List.of());
        check(!w.server.take().contains("/ spawn"), "a test runs no commands");
        w.engine.state(p, State.ON, null);
        for (int i = 0; i < 4; i++) {
            w.now += 1100;
            w.engine.tick();
        }
        String log = w.server.take();
        check(!log.contains("Boss / whitelist") && log.contains("Alex / whitelist"), "nothing runs with the rights of an operator who did not ask: " + log);
        w.engine.run("own", "go", w.boss, List.of());
        check(w.server.take().contains("Boss / spawn"), "an own command does");

        // a new version that can do more has to be switched on again
        Installed v = w.engine.install(ModuleDef.parse(custom("calm", "\"commands\":[{\"name\":\"calm\",\"about\":\"a\",\"do\":[{\"tell\":\"a\"}]}]")), false);
        w.engine.state(v, State.ON, null);
        w.engine.install(ModuleDef.parse(custom("calm", "\"commands\":[{\"name\":\"calm\",\"about\":\"a\",\"do\":[{\"tell\":\"b\"}]}]")), false, false);
        same(State.ON, v.state, "the same abilities stay on");
        w.engine.install(ModuleDef.parse(custom("calm", "\"commands\":[{\"name\":\"calm\",\"about\":\"a\",\"do\":[{\"command\":\"say hi\"}]}]")), false, false);
        same(State.OFF, v.state, "more abilities ask again");
        check(v.problem.startsWith("This version"), "and the page says why");
    }

    private static void menus() throws Exception {
        World w = new World();
        Installed m = w.on("menu");
        w.run(m, w.alex, "menu");
        same(1L, w.server.menus.get(w.alex).stream().filter(i -> i != null && !i.name().isBlank()).count(), "buttons without a command are hidden");
        w.engine.click(w.alex, w.server.slot(w.alex, "compass"), "left");
        has(w.server.take(), "Alex / spawn", "the player runs the command");
        check(!w.server.menus.containsKey(w.alex), "and the menu closes");
        w.run(m, w.alex, "menu");
        w.engine.state(m, State.OFF, null);
        check(!w.server.menus.containsKey(w.alex), "switching off closes menus");
        w.engine.click(w.alex, 13, "left");
        same("", w.server.take(), "a click after that does nothing");

        ModuleDef many = ModuleDef.parse(module("\"commands\":[{\"name\":\"many\",\"do\":[{\"menu\":\"M\",\"items\":[{\"each\":\"n\",\"in\":\"split('" + "a,".repeat(59) + "z', ',')\",\"item\":\"n\",\"do\":[{\"tell\":\"{n} {click}\"}]}]}]}]"));
        Installed big = w.engine.install(many, false);
        w.engine.state(big, State.ON, null);
        w.run(big, w.alex, "many");
        List<ModulePlatform.MenuItem> first = w.server.menus.get(w.alex);
        same(54, first.size(), "a large menu has pages");
        w.engine.click(w.alex, 53, "left");
        w.engine.click(w.alex, 53, "left");
        w.server.take();
        w.engine.click(w.alex, w.server.slot(w.alex, "z"), "right");
        has(w.server.take(), "Alex< z right", "the last page");
        refused(() -> ModuleDef.parse(module("\"commands\":[{\"name\":\"x\",\"do\":[{\"perform\":\"op Alex\"}]}]")), "op");
        refused(() -> ModuleDef.parse(module("\"commands\":[{\"name\":\"x\",\"do\":[{\"menu\":\"x\",\"items\":[]}]}]")), "buttons");
    }

    private static void vanishAndFreeze() throws Exception {
        World w = new World();
        Installed m = w.on("vanish");
        has(w.run(m, w.alex, "vanish"), "Alex<", "not allowed");
        check(!Boolean.TRUE.equals(w.server.property(w.alex, "vanished")), "only the team can vanish");
        String said = w.run(m, w.boss, "vanish");
        has(said, "Boss! vanish {value=true}", "vanish");
        Map<String, Object> quit = values();
        has(w.event(m, "quit", w.boss, quit), "Boss< [Vanish] Boss left", "the team is told");
        same("", quit.get("message"), "no quit message");
        w.server.players.get(w.boss).put("vanished", false);
        Map<String, Object> join = values("first", false);
        has(w.event(m, "join", w.boss, join), "Boss! vanish {value=true}", "still invisible");
        same("", join.get("message"), "no join message");
        same(1, w.engine.lists(m).get(0).rows().size(), "listed in the panel");
        has(press(w, m, 0, 0), "vanish {value=false}", "the panel makes visible");
        w.run(m, w.boss, "vanish");
        w.engine.state(m, State.OFF, null);
        has(w.server.take(), "Boss! vanish {reset=vanish}", "switching off shows everybody again");

        World f = new World();
        Installed z = f.on("freeze");
        has(f.run(z, f.boss, "freeze Alex"), "Alex! freeze {value=true}", "freeze");
        same("true", f.server.property(f.alex, "frozen"), "frozen");
        f.set(z, "commands", "tempban {player.name} 1d Left");
        has(f.event(z, "quit", f.alex, values()), "$ tempban Alex 1d Left", "command when leaving");
        has(f.event(z, "join", f.alex, values()), "Alex! freeze {value=true}", "still frozen");
        has(press(f, z, 0, 0), "Alex! freeze {value=false}", "the panel lets go");
        has(f.run(z, f.boss, "freeze Boss"), "yourself", "not yourself");
        has(f.run(z, null, "freeze Alex"), "console< Alex is frozen", "from the console");
    }

    private static String press(World w, Installed m, int list, int button) {
        w.engine.press(m, list, w.engine.lists(m).get(list).rows().get(0).key(), button);
        return w.clean(m);
    }

    private static void movement() throws Exception {
        World w = new World();
        Installed m = w.on("fly");
        has(w.run(m, w.boss, "fly"), "Boss! fly {value=true}", "fly");
        has(w.run(m, w.boss, "fly Alex"), "Alex! fly {value=true}", "fly for others");
        has(w.run(m, w.boss, "speed 99"), "speed {value=5}", "the highest speed counts");
        has(w.run(m, w.boss, "speed abc"), "abc", "not a number");
        w.set(m, "worlds", "world");
        has(w.pass(m, 3), "Boss! fly {value=false}", "not in this world");
        w.server.permissions.put("Alex:dash.module.fly.fly", true);
        has(w.run(m, w.alex, "fly Boss"), "only use this for yourself", "others need a right");

        World h = new World();
        Installed g = h.on("heal");
        has(h.run(g, h.boss, "heal"), "Boss! heal", "heal");
        has(h.run(g, h.boss, "god Alex"), "Alex! god {value=true}", "god");
        has(h.run(g, null, "feed Alex"), "Alex! feed", "feed from the console");
        has(h.run(g, null, "feed"), "", "the console alone does nothing");
        has(h.event(g, "join", h.alex, values()), "god {value=true}", "protection stays");
    }

    private static void places() throws Exception {
        World w = new World();
        Installed m = w.on("spawn");
        has(w.run(m, w.alex, "spawn"), "No spawn", "no spawn yet");
        w.server.players.get(w.boss).put("place", Fake.place(100, 70, 5));
        w.run(m, w.boss, "setspawn");
        w.pass(m, 1);
        has(w.run(m, w.alex, "spawn"), "3s", "warmup");
        has(w.pass(m, 4), "Alex! teleport {place=100}", "arrives");
        w.server.players.get(w.alex).put("place", Fake.place(0, 64, 0));
        w.run(m, w.alex, "spawn");
        w.server.players.get(w.alex).put("place", Fake.place(5, 64, 0));
        has(w.pass(m, 4), "moved", "moving cancels");
        has(w.event(m, "respawn", w.alex, values("bed", false)), "teleport", "after death");
        same("", w.event(m, "respawn", w.alex, values("bed", true)), "not with a bed");
        has(w.event(m, "join", w.alex, values("first", true)), "teleport", "new players");

        World h = new World();
        Installed o = h.on("homes");
        has(h.run(o, h.alex, "home"), "no homes", "no homes");
        for (String n : List.of("sethome", "sethome Mine", "sethome farm")) {
            has(h.run(o, h.alex, n), "saved", n);
        }
        has(h.run(o, h.alex, "sethome four"), "up to 3", "the limit");
        has(h.run(o, h.alex, "sethome a.b[c]"), "letters", "strange names");
        same("Alex< Your homes (3): home, mine, farm", h.run(o, h.alex, "homes"), "list");
        same("[mine]", h.engine.complete("homes", "home", h.alex, List.of("m")), "suggestions");
        h.run(o, h.alex, "home farm");
        has(h.pass(o, 4), "teleport", "home");
        same(3, h.engine.lists(o).get(0).rows().size(), "all homes in the panel");
        press(h, o, 0, 0);
        same(2, h.engine.lists(o).get(0).rows().size(), "deleted in the panel");
        has(h.run(o, h.alex, "delhome mine"), "deleted", "delhome");

        World p = new World();
        Installed q = p.on("warps");
        has(p.run(q, p.boss, "setwarp Shop"), "shop", "setwarp");
        has(p.run(q, p.alex, "warp"), "Warps: shop", "list without a name");
        p.run(q, p.alex, "warp shop");
        has(p.pass(q, 4), "Alex! teleport", "warp");
        has(p.run(q, p.boss, "delwarp shop"), "deleted", "delwarp");

        World t = new World();
        Installed a = t.on("tpa");
        t.server.players.get(t.boss).put("place", Fake.place(50, 64, 0));
        has(t.run(a, t.alex, "tpa Boss"), "Boss< Alex wants to teleport to you. Accept | Deny", "tpa");
        has(t.run(a, t.boss, "tpaccept"), "accepted", "tpaccept");
        has(t.pass(a, 4), "Alex! teleport {place=50}", "the asker moves");
        has(t.run(a, t.boss, "tpaccept"), "no open", "only once");
        t.pass(a, 10);
        t.server.players.get(t.alex).put("place", Fake.place(9, 64, 0));
        t.run(a, t.alex, "tpahere Boss");
        has(t.run(a, t.boss, "tpaccept Alex"), "Boss! teleport {place=9}", "the other one moves (no wait for the team)");
        t.pass(a, 11);
        t.run(a, t.alex, "tpa Boss");
        has(t.run(a, t.boss, "tpdeny"), "Alex< Boss denied", "tpdeny");

        World b = new World();
        Installed k = b.on("back");
        has(b.run(k, b.alex, "back"), "no place", "nothing yet");
        b.event(k, "death", b.alex, values("place", Fake.place(7, 7, 7)));
        b.run(k, b.alex, "back");
        has(b.pass(k, 4), "teleport {place=7}", "back to the death");
        b.run(k, b.alex, "rtp");
        has(b.pass(k, 4), "Alex! spread {min=500, value=5000}", "rtp");
        has(b.run(k, b.alex, "rtp"), "wait", "rtp cooldown");
    }

    private static void talking() throws Exception {
        World w = new World();
        Installed m = w.on("staffchat");
        same("Boss< [Team] Boss: hello &cyou\nconsole< [Team] Boss: hello &cyou", lines(w.run(m, w.boss, "sc hello &cyou"), "<"), "only the team reads");
        has(w.run(m, w.alex, "sc hi"), "Alex<", "not for players");
        w.run(m, w.boss, "sc");
        Map<String, Object> chat = values("message", "secret");
        String said = w.event(m, "chat", w.boss, chat);
        check(Boolean.TRUE.equals(chat.get("cancelled")) && !said.contains("Alex") && said.contains("secret"), "switched to the team");
        has(w.run(m, null, "sc hi"), "[Team] Console: hi", "console");

        World p = new World();
        Installed o = p.on("messages");
        String sent = p.run(o, p.alex, "msg Boss how are you {1+1}");
        has(sent, "Boss< [Alex > you] how are you {1+1}", "msg");
        has(p.run(o, p.boss, "r fine"), "Alex< [Boss > you] fine", "answer");
        p.run(o, p.boss, "ignore Alex");
        has(p.run(o, p.alex, "msg Boss hey"), "does not accept", "ignored");
        p.run(o, p.boss, "ignore Alex");
        UUID third = p.server.join("Third", true);
        check(!p.run(o, p.alex, "msg Boss private").contains("Third"), "nobody reads along by default");
        p.set(o, "spy", "true");
        has(p.run(o, p.alex, "msg Boss private"), "Third< [Alex > Boss] private", "reading along");
        p.server.players.get(third).put("vanished", true);
        check(!p.run(o, p.alex, "msg Third hi").contains("Third<"), "invisible players look offline");

        World c = new World();
        Installed f = c.on("chat");
        chat = values("message", "hi &c@Boss");
        has(c.event(f, "chat", c.alex, chat), "Boss! sound", "mention");
        same("Alex » hi &c@Boss", ModuleText.strip((String) chat.get("format")), "format");
        chat = values("message", "&cred");
        c.event(f, "chat", c.boss, chat);
        same("[Team] Boss » red", ModuleText.strip((String) chat.get("format")), "the team has a prefix and colours");
        c.set(f, "groups", List.of(values("group", "vip", "prefix", "[VIP] ")));
        c.server.permissions.put("Alex:dash.module.chat.vip", true);
        chat = values("message", "x");
        c.event(f, "chat", c.alex, chat);
        same("[VIP] Alex » x", ModuleText.strip((String) chat.get("format")), "group prefix");
        c.engine.state(f, State.TEST, List.of("Alex"));
        chat = values("message", "x");
        c.event(f, "chat", c.alex, chat);
        same(1, ((List<?>) chat.get("audience")).size(), "in a test only testers see the format");

        World a = new World();
        Installed k = a.on("afk");
        has(a.run(k, a.alex, "afk"), "Boss< Alex is away", "afk");
        same(1, a.engine.lists(k).get(0).rows().size(), "listed");
        a.server.players.get(a.boss).put("idle", 400.0);
        has(a.pass(k, 3), "Boss is away", "automatic");
        has(a.event(k, "chat", a.alex, values("message", "x")), "Alex is back", "chat brings back");
        a.set(k, "kick", "6");
        a.server.players.get(a.alex).put("idle", 400.0);
        has(a.pass(k, 3), "Alex! kick", "kick");
    }

    private static String lines(String all, String part) {
        return String.join("\n", all.lines().filter(l -> l.contains(part)).toList());
    }

    private static void presents() throws Exception {
        World w = new World();
        Installed m = w.on("kits");
        has(w.run(m, w.alex, "kit starter"), "give {value=stone_sword, stone_pickaxe", "kit");
        has(w.run(m, w.alex, "kit starter"), "again in 1d", "kit cooldown");
        has(w.run(m, w.alex, "kit nope"), "does not exist", "unknown kit");
        has(w.run(m, w.boss, "createkit pvp 5"), "saved", "createkit");
        has(w.run(m, w.alex, "kits"), "Kits: starter, pvp", "kits");
        has(w.run(m, w.alex, "kit pvp"), "give {value=saved:item:AAAA}", "saved kit");
        has(w.event(m, "join", w.boss, values("first", true)), "Boss! give", "starter kit");
        same(1, w.engine.lists(m).get(0).rows().size(), "saved kits in the panel");

        World d = new World();
        Installed r = d.on("daily");
        has(d.run(r, d.alex, "daily"), "Day 1!", "first day");
        has(d.run(r, d.alex, "daily"), "already", "only once a day");
        d.engine.lists(r);

        World c = new World();
        Installed x = c.on("commands");
        has(c.run(x, c.alex, "rules"), "No griefing", "/rules");
        c.set(x, "commands", List.of(values("name", "Hello", "text", "Hi {player.name}", "commands", "/say {player.name} {args}\ngive {player.name} bread", "team", false),
                values("name", "secret", "text", "x", "team", true)));
        same("Alex< Hi Alex\n$ say Alex a b\n$ give Alex bread", c.run(x, c.alex, "hello a b"), "text and console commands");
        has(c.run(x, c.alex, "secret"), "may not", "team command");
        has(c.run(x, c.boss, "secret"), "Boss< x", "team command for the team");
        refused(() -> c.set(x, "commands", List.of(values("name", "bad", "commands", "op {player.name}"))), "");
    }

    private static void look() throws Exception {
        World w = new World();
        Installed m = w.on("welcome");
        Map<String, Object> join = values("first", true);
        w.event(m, "join", w.alex, join);
        has(ModuleText.strip((String) join.get("message")), "first visit", "new player");
        has(w.pass(m, 2), "Alex! title", "title");
        join = values("message", "");
        w.event(m, "join", w.alex, join);
        same("", join.get("message"), "an invisible player stays unnoticed");
        w.server.players.get(w.alex).put("language", "de-DE");
        w.event(m, "join", w.alex, values());
        has(w.pass(m, 2), "Hallo Alex", "in the player's language");

        World s = new World();
        Installed b = s.on("sidebar");
        String shown = s.pass(b, 2);
        has(shown, "title=My Server", "sidebar");
        has(shown, "Online 2/20", "values");
        s.run(b, s.alex, "sidebar");
        check(!s.pass(b, 2).contains("Alex! sidebar {lines"), "hidden");
        s.set(b, "lines", "{1/0}");
        s.now += 5000;
        s.engine.tick();
        check(b.notes().get(0).level().equals("error"), "a wrong line is reported");

        World t = new World();
        Installed l = t.on("tablist");
        has(t.pass(l, 3), "Welcome, Alex", "tab list");

        World n = new World();
        Installed z = n.on("sleep");
        n.server.join("Third", false);
        n.server.players.get(n.alex).put("sleeping", true);
        has(n.event(z, "bed", n.alex, values()), "1/2", "one of two needed");
        check(!n.pass(z, 4).contains("skipnight"), "not enough");
        n.server.players.get(n.boss).put("sleeping", true);
        n.event(z, "bed", n.boss, values());
        has(n.pass(z, 4), "server! skipnight", "the night passes");
    }
}
