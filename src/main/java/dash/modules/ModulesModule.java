package dash.modules;

import dash.feature.FeatureHost;
import dash.feature.FeatureModule;
import dash.feature.FeatureRegistry;
import dash.feature.FeatureRequest;
import dash.feature.FeatureResponse;
import dash.mcp.McpJson;
import dash.modules.ModuleEngine.Installed;
import dash.modules.ModuleEngine.State;
import dash.modules.ModuleExpr.Problem;
import dash.security.ConsoleCommandPolicy;

import java.io.IOException;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.Callable;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.function.Function;

/** The "Modules" part of the panel: browsing, testing, installing and managing Dash modules. */
public final class ModulesModule implements FeatureModule {
    public static final String ID = "modules";
    public static final String READ = "dash.web.modules.read";
    /** Switch official modules on and off and change settings. Adding foreign modules is for the main admin only. */
    public static final String MANAGE = "dash.web.modules.manage";
    private static final String CONSOLE = "dash.web.console.command";
    public static final String PAGE = "/modules";
    private static final String BUSY = "The server is busy. Please try again.";

    private static volatile Function<Runnable, ModulePlatform> platforms;
    /** For the sidebar: {icon, name, path} of the installed modules. */
    private static volatile List<String[]> entries = List.of();

    private static volatile FeatureHost running;

    private volatile FeatureHost host;
    private volatile ModuleEngine engine;
    private volatile ModuleCatalog catalog;

    /** Called by the platform before the panel starts; the function gets the engine's tick. */
    public static void platform(Function<Runnable, ModulePlatform> factory) {
        platforms = factory;
    }

    @Override
    public String id() {
        return ID;
    }

    @Override
    public String displayName() {
        return "Modules";
    }

    @Override
    public void onEnable(FeatureHost h) {
        host = h;
        catalog = new ModuleCatalog(h.configString("modules.catalog", ""));
        Function<Runnable, ModulePlatform> factory = platforms;
        if (factory == null) {
            return;
        }
        ModuleEngine[] made = new ModuleEngine[1];
        ModulePlatform platform = factory.apply(() -> made[0].tick());
        made[0] = new ModuleEngine(platform, h.moduleDataDir(ID), ModuleCatalog.bundled(m -> h.warn("[Modules] " + m, null)), m -> h.warn("[Modules] " + m, null),
                System::currentTimeMillis);
        running = h;
        made[0].share(() -> {
            dash.rotation.SecretTools.NeoDashLink link = dash.rotation.SecretTools.parseMasterUrl(h.configString("bridge.master_url", ""));
            String secret = h.configString("bridge.secret", "");
            return link == null || secret == null || secret.isBlank() ? null : json -> send(link, secret.trim(), json);
        });
        h.runOnServerThread(() -> {
            made[0].start();
            engine = made[0];
            entries(made[0]);
            dash.gdpr.GdprRegistry.shared().register(new ModulePrivacy(this::onServer, () -> engine));
        });
    }

    /** The secret only travels in the Authorization header, and no redirect is followed. */
    private static String send(dash.rotation.SecretTools.NeoDashLink link, String secret, String json) throws IOException {
        java.net.HttpURLConnection c = (java.net.HttpURLConnection) java.net.URI.create(link.origin() + "/api/bridge/shared?server_id=" + link.serverId()).toURL().openConnection();
        c.setInstanceFollowRedirects(false);
        c.setRequestMethod("POST");
        c.setConnectTimeout(4_000);
        c.setReadTimeout(10_000);
        c.setRequestProperty("Authorization", "Bearer " + secret);
        c.setRequestProperty("Content-Type", "application/json; charset=utf-8");
        byte[] body = json.getBytes(java.nio.charset.StandardCharsets.UTF_8);
        c.setDoOutput(true);
        c.setFixedLengthStreamingMode(body.length);
        try (java.io.OutputStream out = c.getOutputStream()) {
            out.write(body);
        }
        int status = c.getResponseCode();
        if (status != 200) {
            try (java.io.InputStream in = c.getErrorStream()) {
                if (in != null) {
                    in.readNBytes(8192);
                }
            }
            throw new ModuleShare.Refused(status);
        }
        try (java.io.InputStream in = c.getInputStream()) {
            byte[] answer = in.readNBytes(80 * 1024 * 1024);
            return new String(answer, java.nio.charset.StandardCharsets.UTF_8);
        }
    }

    @Override
    public void onDisable() {
        ModuleEngine e = engine;
        engine = null;
        running = null;
        dash.gdpr.GdprRegistry.shared().unregister("modules");
        entries = List.of();
        if (e != null) {
            e.stop();
        }
    }

    // ------------------------------------------------------------------ sidebar

    private static void entries(ModuleEngine e) {
        List<String[]> out = new ArrayList<>();
        for (Installed m : e.all()) {
            out.add(new String[]{m.def.icon, m.def.name, PAGE + "/" + m.def.id});
        }
        entries = List.copyOf(out);
    }

    /** Whether the sidebar shows the builder: only the main admin can open it. */
    public static boolean builderFor(String user) {
        FeatureHost h = running;
        return h != null && user != null && !user.isBlank() && h.isMainAdmin(user);
    }

    /** The installed modules for the end of the sidebar. */
    public static List<String[]> sidebar() {
        return entries;
    }

    @Override
    public List<NavItem> navItems() {
        return List.of(NavItem.of("All modules", PAGE, "extension", READ).inGroup("Modules"));
    }

    // ------------------------------------------------------------------ routes

    @Override
    public List<Route> routes() {
        // /modules/<id> is answered by /modules/view, see FeatureRegistry#route
        return List.of(Route.get(PAGE, READ, this::list), Route.get(PAGE + "/view", READ, this::view), Route.get(PAGE + "/build", MANAGE, this::build), Route.get(PAGE + "/blocks", MANAGE, this::blocks),
                Route.get(PAGE + "/guide", READ, r -> FeatureResponse.page("Guide", ModulesPage.guide(r.language()))));
    }

    @Override
    public List<ApiEndpoint> apiEndpoints() {
        return List.of(ApiEndpoint.get("log", READ, this::log), ApiEndpoint.get("export", MANAGE, this::export), ApiEndpoint.post("check", MANAGE, this::check).adminOnly(),
                ApiEndpoint.get("ranks-people", MANAGE, this::rankPeople), ApiEndpoint.get("ranks-why", MANAGE, this::rankWhy), ApiEndpoint.post("ranks-change", MANAGE, this::rankChange),
                ApiEndpoint.get("example", READ, r -> file("example.json", "application/json", "lucky-coin.json")));
    }

    private static FeatureResponse file(String name, String type, String as) {
        return FeatureResponse.binary(ModuleCatalog.resource(name).getBytes(java.nio.charset.StandardCharsets.UTF_8), type).withHeader("Content-Disposition", "attachment; filename=\"" + as + "\"");
    }

    @Override
    public List<Action> actions() {
        return List.of(Action.of("modules_state", MANAGE, this::state), Action.of("modules_pack", MANAGE, this::pack), Action.of("modules_share", MANAGE, this::share), Action.of("modules_first", MANAGE, this::first), Action.of("modules_save", MANAGE, this::save), Action.of("modules_press", MANAGE, this::press),
                Action.of("modules_remove", MANAGE, this::remove), Action.of("modules_upload", MANAGE, this::upload).adminOnly(), Action.of("modules_play", MANAGE, this::play).adminOnly(),
                Action.of("modules_download", MANAGE, this::download).adminOnly(), Action.of("modules_refresh", READ, r -> {
                    catalog.load(true);
                    return ActionResult.ok("The community list is up to date.");
                }));
    }

    @Override
    public List<String> translations() {
        List<String> out = new ArrayList<>(ModulesPage.TEXTS);
        for (ModuleDef def : ModuleCatalog.bundled(m -> { }).values()) {
            out.add(def.about);
            def.settings.forEach(s -> {
                out.add(s.label());
                out.add(s.help());
                out.addAll(s.names());
                s.columns().forEach(c -> {
                    out.add(c.label());
                    out.add(c.help());
                    out.addAll(c.names());
                });
            });
            def.permissions.forEach(p -> out.add(p.label()));
            def.commands.forEach(c -> out.add(c.about()));
            def.lists.forEach(l -> {
                out.add(l.title());
                out.add(l.empty());
                l.buttons().forEach(b -> out.add(b.label()));
            });
        }
        out.removeIf(s -> s.isBlank() || s.startsWith("/"));
        return out.stream().distinct().toList();
    }

    /** Runs on the server thread and waits for the result. */
    private <T> T onServer(Callable<T> work) throws Exception {
        CompletableFuture<T> done = new CompletableFuture<>();
        host.runOnServerThread(() -> {
            try {
                done.complete(work.call());
            } catch (Throwable ex) {
                done.completeExceptionally(ex);
            }
        });
        try {
            return done.get(8, TimeUnit.SECONDS);
        } catch (TimeoutException ex) {
            throw new Problem(BUSY);
        } catch (ExecutionException ex) {
            if (ex.getCause() instanceof Exception cause) {
                throw cause;
            }
            throw ex;
        }
    }

    private ModuleEngine ready() {
        ModuleEngine e = engine;
        if (e == null) {
            throw new Problem("Modules are not ready yet. Please try again in a moment.");
        }
        return e;
    }

    private FeatureResponse list(FeatureRequest r) throws Exception {
        ModuleEngine e;
        try {
            e = ready();
        } catch (Problem ex) {
            return FeatureResponse.page("Modules", ModulesPage.notReady(ex.getMessage()));
        }
        ModuleCatalog.Community community = catalog.known();
        if (community == null || System.currentTimeMillis() - community.at() > 30 * 60_000L) {
            community = catalog.load(false);
        }
        ModuleCatalog.Community shown = community;
        return FeatureResponse.page("Modules", onServer(() -> ModulesPage.list(e, shown, r.can(MANAGE), r.isMainAdmin())));
    }

    private FeatureResponse view(FeatureRequest r) throws Exception {
        String id = r.path().startsWith(PAGE + "/") && !r.path().equals(PAGE + "/view") ? r.path().substring(PAGE.length() + 1) : r.query("id") == null ? "" : r.query("id");
        try {
            ModuleEngine e = ready();
            ModuleCatalog.Community community = catalog.known();
            return onServer(() -> {
                Installed m = e.get(id);
                ModuleDef def = m != null ? m.def : e.bundled().get(id);
                if (def == null) {
                    return FeatureResponse.redirect(PAGE);
                }
                return FeatureResponse.page(def.name, ModulesPage.detail(e, m, def, community, r.can(MANAGE), r.isMainAdmin(), r.can(MANAGE) && r.can(CONSOLE), host.onlinePlayers()));
            });
        } catch (Problem ex) {
            return FeatureResponse.page("Modules", ModulesPage.notReady(ex.getMessage()));
        }
    }

    private FeatureResponse build(FeatureRequest r) throws Exception {
        if (!r.isMainAdmin()) {
            return FeatureResponse.redirect(PAGE);
        }
        String id = r.query("id");
        try {
            ModuleEngine e = ready();
            return onServer(() -> {
                Installed m = id == null ? null : e.get(id);
                if (id != null && (m == null || m.official || ModulesPage.model(m.def) == null)) {
                    return FeatureResponse.redirect(PAGE);
                }
                return FeatureResponse.page("Build a module", ModulesPage.builder(e, m == null ? null : m.def, r.user()));
            });
        } catch (Problem ex) {
            return FeatureResponse.page("Modules", ModulesPage.notReady(ex.getMessage()));
        }
    }

    /** The block builder. Every module can be opened; an official one becomes a copy. */
    private FeatureResponse blocks(FeatureRequest r) throws Exception {
        if (!r.isMainAdmin()) {
            return FeatureResponse.redirect(PAGE);
        }
        String id = r.query("id");
        try {
            ModuleEngine e = ready();
            return onServer(() -> {
                Installed m = id == null ? null : e.get(id);
                ModuleDef def = m != null ? m.def : id == null ? null : e.bundled().get(id);
                if (id != null && def == null) {
                    return FeatureResponse.redirect(PAGE);
                }
                return FeatureResponse.page("Advanced builder", ModulesPage.blocks(e, def, m, r.user()));
            });
        } catch (Problem ex) {
            return FeatureResponse.page("Modules", ModulesPage.notReady(ex.getMessage()));
        }
    }

    /** Looks for mistakes without saving anything. */
    private FeatureResponse check(FeatureRequest r) {
        return FeatureResponse.json(McpJson.write(ModuleDef.check(r.param("file", ""))));
    }

    // ------------------------------------------------------------------ ranks

    private static final int PEOPLE = 60;

    private interface Asked {
        Map<String, Object> answer(ModuleEngine e) throws Exception;
    }

    private FeatureResponse answer(Asked asked) throws Exception {
        try {
            ModuleEngine e = ready();
            return FeatureResponse.json(McpJson.write(onServer(() -> asked.answer(e))));
        } catch (Problem ex) {
            return FeatureResponse.json(McpJson.write(McpJson.obj("ok", false, "message", ex.getMessage())));
        }
    }

    /** Players with a rank or an own right, and the ones online; with a text only those whose name contains it. */
    private FeatureResponse rankPeople(FeatureRequest r) throws Exception {
        String q = r.query("q") == null ? "" : r.query("q").trim().toLowerCase(java.util.Locale.ROOT);
        return answer(e -> {
            Map<java.util.UUID, ModuleRanks.Person> all = new LinkedHashMap<>();
            for (java.util.UUID id : e.platform.online()) {
                all.put(id, e.ranks.person(id, String.valueOf(e.platform.property(id, "name"))));
            }
            e.ranks.people().forEach(p -> all.putIfAbsent(p.id(), p));
            java.util.UUID exact = q.isEmpty() ? null : e.account(q);
            if (exact != null) {
                all.computeIfAbsent(exact, id -> e.ranks.person(id, r.query("q").trim()));
            }
            List<ModuleRanks.Person> hits = all.values().stream().filter(p -> p.name().toLowerCase(java.util.Locale.ROOT).contains(q) || p.id().toString().equals(q)).toList();
            return McpJson.obj("people", hits.stream().limit(PEOPLE).map(ModuleRanks::json).toList(), "more", hits.size() > PEOPLE);
        });
    }

    private FeatureResponse rankWhy(FeatureRequest r) throws Exception {
        return answer(e -> {
            java.util.UUID id = e.account(r.query("player") == null ? "" : r.query("player").trim());
            if (id == null) {
                throw new Problem("Dash does not know this player yet. The player has to join once.");
            }
            String world = r.query("world") == null ? "" : r.query("world");
            String node = r.query("node") == null ? "" : r.query("node").trim().toLowerCase(java.util.Locale.ROOT);
            return McpJson.obj("reasons", e.ranks.why(id, world, node).stream().map(x -> {
                Map<String, Object> out = ModuleRanks.json(x.right());
                out.put("rank", x.rank());
                out.put("name", x.name());
                return out;
            }).toList());
        });
    }

    /** Ranks decide who may run which command, so changing them needs the right to use the console as well. */
    private FeatureResponse rankChange(FeatureRequest r) throws Exception {
        if (!r.can(CONSOLE)) {
            return FeatureResponse.error(403, "Your Dash account may not do this.");
        }
        return answer(e -> {
            Map<String, Object> data = McpJson.parseObject(r.param("data", "{}"));
            String id = String.valueOf(data.get("id"));
            Map<String, Object> done = Map.of();
            String what = r.param("what", "");
            switch (what) {
                case "rank" -> e.ranks.save(ModuleRanks.rank(data));
                case "delete" -> e.ranks.delete(id);
                case "standard" -> e.ranks.standard(id);
                case "order" -> {
                    List<Object> ids = McpJson.asArray(data.get("ids"));
                    e.ranks.order(ids == null ? List.of() : ids.stream().map(String::valueOf).toList());
                }
                case "person" -> e.ranks.save(ModuleRanks.person(data));
                case "starter" -> e.ranks.starter();
                case "import" -> {
                    ModuleRanks.Imported x = e.ranks.luckPerms(data);
                    done = McpJson.obj("ranks", x.ranks(), "people", x.people(), "skipped", x.skipped());
                }
                default -> throw new Problem("That did not work. Please try again.");
            }
            host.audit("MODULE_RANKS", "change=" + what + (data.get("id") == null ? "" : " id=" + ModuleExpr.shorten(id)) + (data.get("name") == null ? "" : " name=" + ModuleExpr.shorten(String.valueOf(data.get("name"))))
                    + (done.isEmpty() ? "" : " ranks=" + done.get("ranks") + " players=" + done.get("people")), r.user(), r.clientIp());
            return McpJson.obj("ok", true, "done", done, "data", ModulesPage.ranks(e, true));
        });
    }

    /** Starts one script of an own module right away, for the player who builds it. */
    private ActionResult play(FeatureRequest r) {
        return act(e -> {
            Installed m = installed(e, r);
            String name = r.param("player", "").trim();
            java.util.UUID player = name.isEmpty() ? null : e.platform.find(name);
            if (!name.isEmpty() && player == null) {
                throw new Problem("This player is not online.");
            }
            String kind = r.param("kind", "");
            int index = (int) ModuleExpr.number(r.param("index", "0"));
            int size = switch (kind) {
                case "commands" -> m.def.commands.size();
                case "events" -> m.def.triggers.size();
                case "timers" -> m.def.timers.size();
                default -> 0;
            };
            if (index < 0 || index >= size) {
                throw new Problem("This cannot be started.");
            }
            List<String> words = new ArrayList<>(List.of(r.param("words", "").trim().split("\\s+")));
            words.removeIf(String::isEmpty);
            e.play(m, kind, index, player, words);
            host.audit("MODULE_PLAY", "module=" + m.def.id + " " + kind + "=" + index + " player=" + name, r.user(), r.clientIp());
            return "Started. The log shows what happens.";
        });
    }

    private FeatureResponse log(FeatureRequest r) throws Exception {
        String id = r.query("id");
        List<Object> lines = onServer(() -> {
            Installed m = ready().get(id == null ? "" : id);
            List<Object> out = new ArrayList<>();
            if (m != null) {
                m.notes().forEach(n -> out.add(McpJson.obj("time", n.time(), "level", n.level(), "text", n.text())));
            }
            return out;
        });
        return FeatureResponse.json(McpJson.write(McpJson.obj("lines", lines)));
    }

    private FeatureResponse export(FeatureRequest r) throws Exception {
        String id = r.query("id");
        ModuleDef def = onServer(() -> {
            Installed m = ready().get(id == null ? "" : id);
            return m != null ? m.def : ready().bundled().get(id == null ? "" : id);
        });
        return def == null ? FeatureResponse.error(404, "Not found")
                : FeatureResponse.binary(def.json.getBytes(java.nio.charset.StandardCharsets.UTF_8), "application/json").withHeader("Content-Disposition", "attachment; filename=\"" + def.id + ".json\"");
    }

    // ------------------------------------------------------------------ actions

    private interface Work {
        String run(ModuleEngine e) throws Exception;
    }

    private ActionResult act(Work work) {
        try {
            ModuleEngine e = ready();
            String text = onServer(() -> {
                String out = work.run(e);
                entries(e);
                return out;
            });
            return ActionResult.ok(text);
        } catch (Problem ex) {
            return ActionResult.failed(ex.getMessage());
        } catch (IOException ex) {
            return ActionResult.failed("The file could not be written.");
        } catch (Exception ex) {
            host.warn("[Modules] An action failed", ex);
            return ActionResult.failed("Something went wrong. The console has the details.");
        }
    }

    private static Installed installed(ModuleEngine e, FeatureRequest r) {
        Installed m = e.get(r.param("id", ""));
        if (m == null) {
            throw new Problem("This module is not installed.");
        }
        return m;
    }

    private ActionResult state(FeatureRequest r) {
        return act(e -> {
            String id = r.param("id", "");
            State to = switch (r.param("to", "")) {
                case "on" -> State.ON;
                case "test" -> State.TEST;
                default -> State.OFF;
            };
            Installed m = e.get(id);
            List<String> testers = null;
            if (to == State.TEST) {
                testers = new ArrayList<>();
                for (String name : r.param("testers", "").split("[\\s,;]+")) {
                    if (name.matches("[A-Za-z0-9_.*-]{1,32}") && testers.stream().noneMatch(name::equalsIgnoreCase) && testers.size() < 50) {
                        testers.add(name);
                    }
                }
                if (testers.isEmpty()) {
                    throw new Problem("Enter the name of at least one player who tests the module.");
                }
            }
            if (m == null) {
                ModuleDef def = e.bundled().get(id);
                if (def == null || to == State.OFF) {
                    throw new Problem("This module is not installed.");
                }
                m = e.install(def, true);
            }
            e.state(m, to, testers);
            host.audit("MODULE_" + to, "module=" + id + " version=" + m.def.version + (testers == null ? "" : " testers=" + String.join(",", testers)), r.user(), r.clientIp());
            return switch (to) {
                case ON -> "The module is now on for everyone.";
                case TEST -> "The test is running.";
                default -> "The module is off.";
            };
        });
    }

    /** Switches on every module of a set; what is on already or cannot run here stays as it is. */
    private ActionResult pack(FeatureRequest r) {
        return act(e -> {
            ModulesPage.Pack pack = ModulesPage.PACKS.stream().filter(p -> p.id().equals(r.param("id"))).findFirst().orElseThrow(() -> new Problem("This set does not exist."));
            int on = 0;
            for (String id : pack.modules()) {
                ModuleDef def = e.bundled().get(id);
                Installed m = e.get(id);
                if (def == null || m != null && !m.official) {
                    continue;
                }
                m = m == null ? e.install(def, true) : m;
                if (m.missing().isEmpty()) {
                    e.state(m, State.ON, null);
                    on++;
                }
            }
            host.audit("MODULE_PACK", "pack=" + pack.id() + " modules=" + on, r.user(), r.clientIp());
            return on + " modules are now on.";
        });
    }

    /** Gives the commands another plugin has too to this module, or back. */
    private ActionResult first(FeatureRequest r) {
        return act(e -> {
            Installed m = e.get(r.param("id"));
            if (m == null) {
                throw new Problem("This module is not installed.");
            }
            boolean on = "on".equals(r.param("to"));
            e.first(m, on);
            host.audit("MODULE_COMMANDS", "module=" + m.def.id + " first=" + on + " commands=" + String.join(",", e.taken(m)), r.user(), r.clientIp());
            return on ? "The commands now belong to this module." : "The commands are given back.";
        });
    }

    private ActionResult share(FeatureRequest r) {
        return act(e -> {
            Installed m = e.get(r.param("id"));
            if (m == null || !m.def.share || !e.share().linked()) {
                throw new Problem("This module is not installed.");
            }
            boolean on = "on".equals(r.param("to"));
            e.share().turn(m, on);
            host.audit("MODULE_SHARE", "module=" + m.def.id + " on=" + on, r.user(), r.clientIp());
            return on ? "The data is now the same on all your servers." : "This server keeps its own data again.";
        });
    }

    private ActionResult save(FeatureRequest r) {
        return act(e -> {
            Installed m = installed(e, r);
            Map<String, Object> settings = new LinkedHashMap<>(m.settings);
            for (ModuleDef.Setting s : m.def.settings) {
                String field = r.param("s." + s.id());
                if (field == null && !s.type().equals("toggle")) {
                    continue; // not part of this form
                }
                Object value = field;
                if (s.type().equals("table")) {
                    try {
                        value = McpJson.parse(field);
                    } catch (RuntimeException ex) {
                        throw new Problem("The table could not be read. Please reload the page.");
                    }
                }
                Object clean = ModuleDef.clean(s, value);
                if (!McpJson.write(McpJson.obj("v", clean)).equals(McpJson.write(McpJson.obj("v", settings.getOrDefault(s.id(), s.standard()))))) {
                    if (m.def.performs.contains("*") && !r.can(CONSOLE) && decides(m.def, s, settings.getOrDefault(s.id(), s.standard()), clean)) {
                        throw new Problem("You need the console permission to change commands.");
                    }
                    for (String command : ModuleDef.commandsIn(s, clean)) {
                        String extra = ConsoleCommandPolicy.requiredExtraPermission(command);
                        if (!r.can(CONSOLE) || extra != null && !r.can(extra)) {
                            throw new Problem("You need the console permission to change console commands.");
                        }
                    }
                }
                settings.put(s.id(), clean);
            }
            Map<String, String> texts = new LinkedHashMap<>(m.texts);
            for (Map.Entry<String, String> t : m.def.texts.entrySet()) {
                String value = r.param("t." + t.getKey());
                if (value == null) {
                    continue;
                }
                if (value.length() > 2000) {
                    throw new Problem("A text can have up to 2000 characters.");
                }
                ModuleText.parse(value);
                if (m.def.performs.contains("*") && !r.can(CONSOLE) && m.def.settings.stream().noneMatch(ModulesModule::command)
                        && !value.replace("\r\n", "\n").equals(m.texts.getOrDefault(t.getKey(), t.getValue()))) {
                    throw new Problem("You need the console permission to change commands.");
                }
                if (value.replace("\r\n", "\n").equals(t.getValue())) {
                    texts.remove(t.getKey()); // the standard text also exists in other languages
                } else {
                    texts.put(t.getKey(), value.replace("\r\n", "\n"));
                }
            }
            Map<String, String> access = new LinkedHashMap<>(m.access);
            for (ModuleDef.Permission p : m.def.permissions) {
                String value = r.param("a." + p.node());
                if (value != null && List.of("everyone", "team", "nobody").contains(value)) {
                    if (value.equals(p.who())) {
                        access.remove(p.node());
                    } else {
                        access.put(p.node(), value);
                    }
                }
            }
            e.configure(m, settings, texts, access);
            host.audit("MODULE_SETTINGS", "module=" + m.def.id, r.user(), r.clientIp());
            return "Saved.";
        });
    }

    /** All console commands inside a value. */
    /** A column or setting whose text players run as a command. */
    private static boolean command(ModuleDef.Setting s) {
        return s.pick().equals("command") || s.columns().stream().anyMatch(ModulesModule::command);
    }

    /** Whether this change can change what players run. Without a marked setting every text could be it. */
    private static boolean decides(ModuleDef def, ModuleDef.Setting s, Object before, Object after) {
        if (!def.settings.stream().anyMatch(ModulesModule::command)) {
            return !List.of("number", "toggle", "choice").contains(s.type());
        }
        if (!command(s)) {
            return false;
        }
        return !s.type().equals("table") || !marked(s, before).equals(marked(s, after));
    }

    private static List<String> marked(ModuleDef.Setting table, Object rows) {
        List<String> out = new ArrayList<>();
        for (Object row : (List<?>) rows) {
            table.columns().stream().filter(ModulesModule::command).forEach(c -> out.add(String.valueOf(McpJson.asObject(row).get(c.id()))));
        }
        return out;
    }

    private ActionResult press(FeatureRequest r) {
        return act(e -> {
            Installed m = installed(e, r);
            int list = (int) ModuleExpr.number(r.param("list", "-1"));
            int button = (int) ModuleExpr.number(r.param("button", "-1"));
            if (list < 0 || list >= m.def.lists.size() || button < 0 || button >= m.def.lists.get(list).buttons().size()) {
                throw new Problem("The list has changed. Please try again.");
            }
            String said = e.press(m, list, r.param("row", ""), button);
            host.audit("MODULE_BUTTON", "module=" + m.def.id + " button=" + m.def.lists.get(list).buttons().get(button).label(), r.user(), r.clientIp());
            return said.isBlank() ? "Done." : said;
        });
    }

    private ActionResult remove(FeatureRequest r) {
        return act(e -> {
            Installed m = installed(e, r);
            boolean data = "1".equals(r.param("data"));
            e.remove(m, data);
            host.audit("MODULE_REMOVE", "module=" + m.def.id + " data=" + (data ? "deleted" : "kept"), r.user(), r.clientIp());
            return "The module was removed.";
        });
    }

    private ActionResult upload(FeatureRequest r) {
        return act(e -> {
            ModuleDef def = ModuleDef.parse(r.param("file", ""));
            if ("1".equals(r.param("new")) && (e.get(def.id) != null || e.bundled().containsKey(def.id))) {
                throw new Problem("A module with this name already exists. Please choose another name.");
            }
            Installed m = e.install(def, false, r.param("new") != null); // null: a file, otherwise the builder
            host.audit("MODULE_UPLOAD", "module=" + def.id + " version=" + def.version + " author=" + def.author, r.user(), r.clientIp());
            return "Added: " + m.def.name + ".";
        });
    }

    private ActionResult download(FeatureRequest r) {
        ModuleDef def;
        try {
            ModuleCatalog.Entry entry = catalog.load(false).entries().stream().filter(x -> x.id().equals(r.param("id"))).findFirst()
                    .orElseThrow(() -> new Problem("This module is no longer in the community list."));
            def = catalog.download(entry); // waits for the network, so not on the server thread
        } catch (Problem ex) {
            return ActionResult.failed(ex.getMessage());
        } catch (IOException ex) {
            return ActionResult.failed("The module could not be downloaded.");
        }
        return act(e -> {
            e.install(def, false, false);
            host.audit("MODULE_DOWNLOAD", "module=" + def.id + " version=" + def.version + " author=" + def.author, r.user(), r.clientIp());
            return "Added: " + def.name + ".";
        });
    }

    /** The running engine, for tests and the platforms; null while modules are not ready. */
    public static ModuleEngine current() {
        return FeatureRegistry.current().entry(ID).map(x -> x.module() instanceof ModulesModule m ? m.engine : null).orElse(null);
    }
}
