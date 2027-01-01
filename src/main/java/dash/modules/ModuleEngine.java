package dash.modules;

import dash.mcp.McpJson;
import dash.modules.ModuleExpr.Problem;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Deque;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import java.util.function.Consumer;
import java.util.function.LongSupplier;

/**
 * Keeps the installed modules and runs them. Everything here happens on the server thread; the panel goes through
 * {@link ModulesModule}, which switches threads.
 */
public final class ModuleEngine implements ModulePlatform.Listener {
    public enum State {
        OFF,
        /** Only the testers notice the module. Its data is separate and console commands are only written to the log. */
        TEST,
        ON
    }

    public record Note(long time, String level, String text) {
    }

    static final int MAX_NOTES = 200;
    /** This many mistakes within a minute switch a module off. */
    static final int MAX_ERRORS = 20;

    /** One installed module with everything that belongs to it. */
    public final class Installed {
        public ModuleDef def;
        public final boolean official;
        public State state = State.OFF;
        public List<String> testers = new ArrayList<>();
        public Map<String, Object> settings = new LinkedHashMap<>();
        public Map<String, String> texts = new LinkedHashMap<>();
        /** permission id → everyone, team or nobody */
        public Map<String, String> access = new LinkedHashMap<>();
        /** Why Dash switched it off, or empty. */
        public String problem = "";
        /** Its commands go before those of other plugins with the same name. */
        public boolean first;
        /** Time its runs took in the current second. */
        long spent;
        private long spentSince;
        ModuleData data;
        final Deque<Note> notes = new ArrayDeque<>();
        final Map<String, Object> serverSession = new LinkedHashMap<>();
        private final Map<UUID, Map<String, Object>> sessions = new HashMap<>();
        private final Map<String, Long> cooldowns = new HashMap<>();
        private final Map<String, ModuleText> compiled = new HashMap<>();
        private final long[] timerDue;
        /** How often an effect was used in the current second. */
        private final Map<String, Integer> used = new HashMap<>();
        /** "number of the event/player" for players who are inside the area of an event */
        private final java.util.Set<String> within = new java.util.HashSet<>();
        private long errorsSince;
        private int errors;

        private Installed(ModuleDef def, boolean official) {
            this.def = def;
            this.official = official;
            this.timerDue = new long[40];
        }

        /** What the admin chose, else the standard. */
        Object setting(String key) {
            Object own = settings.get(key);
            return own != null ? own : def.settings.stream().filter(s -> s.id().equals(key)).map(ModuleDef.Setting::standard).findFirst().orElse(null);
        }

        Map<String, Object> session(UUID id) {
            return sessions.computeIfAbsent(id, k -> new LinkedHashMap<>());
        }

        ModuleText compiled(String source) {
            if (compiled.size() > 2000) {
                compiled.clear();
            }
            return compiled.computeIfAbsent(source, ModuleText::parse);
        }

        /** What the admin wrote, else the text in the reader's language, else the standard text. */
        String textFor(String key, String language) {
            String own = texts.get(key);
            if (own != null) {
                return own;
            }
            String l = language == null ? "" : language.toLowerCase(Locale.ROOT);
            Map<String, String> translated = def.languages.get(l);
            if (translated == null && l.length() > 2) {
                translated = def.languages.get(l.substring(0, 2));
            }
            String text = translated == null ? null : translated.get(key);
            text = text == null ? def.texts.get(key) : text;
            if (text == null) {
                throw new Problem("the text '" + key + "' does not exist");
            }
            return text;
        }

        public List<Note> notes() {
            return new ArrayList<>(notes);
        }

        public String accessOf(ModuleDef.Permission p) {
            return access.getOrDefault(p.node(), p.who());
        }

        /** Effects the module uses that this server does not offer. */
        public List<String> missing() {
            return def.effects.stream().filter(e -> !platform.supports(e)).toList();
        }
    }

    /** What the list in the panel needs to know about a command name that is taken. */
    private final Map<String, List<String>> taken = new HashMap<>();
    /** "module:command" → name of the module that already has this command */
    private final Map<String, String> doubled = new HashMap<>();

    final ModulePlatform platform;
    private final Path folder;
    private final Consumer<String> warn;
    private final LongSupplier clock;
    private final Map<String, Installed> modules = new LinkedHashMap<>();
    private final Map<String, ModuleDef> bundled;
    private final List<ModuleRun> parked = new ArrayList<>();
    /** command name → row of the table setting it came from */
    private final Map<String, Integer> rows = new HashMap<>();
    private long savedAt;
    private final ModuleBank bank;
    /** Null when this server cannot belong to a NeoDash. */
    private ModuleShare share;
    /** Money of the test mode: never saved, never mixed with the real one. */
    private ModuleBank testBank;
    final ModuleRanks ranks;
    /** For whom the ranks count right now; read from any thread. */
    private volatile java.util.function.Predicate<UUID> ranked = id -> false;
    private volatile boolean rankedAll;
    private Object rankedBefore;
    private long insideAt;
    /** What modules show around the name of a player: player → module → prefix, suffix and order. */
    private final Map<UUID, Map<String, Map<String, Object>>> tags = new HashMap<>();
    private final Map<UUID, Map<String, Object>> shownTags = new HashMap<>();
    private final Map<UUID, ModuleMenu> menus = new HashMap<>();
    /** Which modules show a board at the side to a player; the first one is visible. */
    private final Map<UUID, List<String>> boards = new HashMap<>();
    ModuleDiscord discord = new ModuleDiscord();
    /** Problems from other threads: module id and text. */
    private final java.util.Queue<String[]> reported = new java.util.concurrent.ConcurrentLinkedQueue<>();
    /** What players looked like at the last tick, for events the game does not send. */
    private final Map<UUID, Map<String, Object>> watched = new HashMap<>();
    private Boolean night;
    private int firing;

    public ModuleEngine(ModulePlatform platform, Path folder, Map<String, ModuleDef> bundled, Consumer<String> warn, LongSupplier clock) {
        this.platform = platform;
        this.folder = folder;
        this.bundled = bundled;
        this.warn = warn;
        this.clock = clock;
        this.bank = new ModuleBank(folder.resolve("money.json"), platform::money, warn);
        this.testBank = new ModuleBank(null, () -> null, warn);
        this.ranks = new ModuleRanks(folder.resolve("ranks.json"), clock, warn);
        this.skins = new ModuleSkins(folder.resolve("skins.json"), warn);
    }

    long now() {
        return clock.getAsLong();
    }

    /** What is saved about one player: module id (or "money") and the values. */
    Map<String, String> personal(UUID id, boolean erase) {
        Map<String, String> out = new LinkedHashMap<>();
        for (Installed m : modules.values()) {
            String json = m.data.json(id);
            if (!json.equals("{}")) {
                out.put(m.def.id, json);
            }
            if (erase) {
                m.data.forget(id);
            }
        }
        String money = bank.personal(id, erase);
        if (money != null) {
            out.put("money", money);
        }
        String rank = ranks.personal(id, erase);
        if (rank != null) {
            out.put(RANKS, rank);
        }
        if (erase) {
            if (share != null) {
                share.forget(id);
            }
            save(true);
        }
        return out;
    }

    /** Call before {@link #start}: how to reach NeoDash (the supplier answers null while there is none). */
    void share(java.util.function.Supplier<ModuleShare.Link> link) {
        share = new ModuleShare(this, folder.resolve("share.json"), link, warn);
        bank.listen(share::money);
        bank.block(share::unsure);
    }

    ModuleShare share() {
        return share;
    }

    // ------------------------------------------------------------------ money and menus

    // ------------------------------------------------------------------ ranks

    static final String RANKS = "ranks";

    @Override
    public Boolean right(UUID player, String world, String node) {
        return ranked.test(player) ? ranks.decide(player, world, node) : null;
    }

    @Override
    public ModuleRanks ranks() {
        return rankedAll ? ranks : null;
    }

    boolean ranked(UUID player) {
        return ranked.test(player);
    }

    /** Notices changes of the ranks and of who they count for, and tells the platform once. */
    private void rankTick() {
        Installed m = modules.get(RANKS);
        State state = m == null || !m.official ? State.OFF : m.state;
        java.util.Set<UUID> only = state == State.TEST ? java.util.Set.copyOf(audience(m)) : java.util.Set.of();
        if (state != State.OFF && now() - insideAt > 60_000) {
            insideAt = now(); // plugins may come later than Dash
            ranks.inside(platform.insideRights());
        }
        ranks.tick();
        Object now = List.of(state, only, ranks.version());
        if (now.equals(rankedBefore)) {
            return;
        }
        boolean used = rankedBefore != null && !((List<?>) rankedBefore).get(0).equals(State.OFF) || state != State.OFF;
        rankedBefore = now;
        ranked = state == State.ON ? id -> true : state == State.TEST ? only::contains : id -> false;
        rankedAll = state == State.ON;
        if (used) {
            platform.rights();
            refreshed.run();
        }
    }

    /** Called after the ranks changed. */
    private Runnable refreshed = () -> { };

    void refreshed(Runnable r) {
        refreshed = r;
    }

    /** What one module wants around the name; null takes it away. The text of the ranks comes first. */
    void tag(UUID player, String module, Map<String, Object> values) {
        Map<String, Map<String, Object>> all = tags.computeIfAbsent(player, id -> new java.util.TreeMap<>(
                java.util.Comparator.comparing((String x) -> !x.equals(RANKS)).thenComparing(x -> x)));
        if (values == null) {
            all.remove(module);
        } else {
            all.put(module, values);
        }
        Map<String, Object> shown = new LinkedHashMap<>();
        if (all.isEmpty()) {
            tags.remove(player);
        } else {
            StringBuilder before = new StringBuilder();
            StringBuilder after = new StringBuilder();
            all.values().forEach(v -> {
                before.append(v.get("prefix"));
                after.append(v.get("suffix"));
            });
            shown.put("prefix", before.toString());
            shown.put("suffix", after.toString());
            shown.put("order", all.values().iterator().next().get("order"));
        }
        Map<String, Object> was = shown.isEmpty() ? shownTags.remove(player) : shownTags.put(player, shown);
        if (!shown.equals(was) && !(shown.isEmpty() && was == null)) {
            platform.effect(player, "nametag", shown.isEmpty() ? Map.of("reset", module) : shown);
        }
    }

    /** The team of a player in the official module "Teams", or null. */
    private Map<String, Object> team(UUID player) {
        Installed m = modules.get("teams");
        if (m == null || !m.official || !reaches(m, player)) {
            return null;
        }
        Map<String, Object> teams = McpJson.asObject(m.data.server().get("teams"));
        Object key = m.data.player(player).get("team");
        return teams == null || key == null ? null : McpJson.asObject(teams.get(ModuleExpr.text(key)));
    }

    // ------------------------------------------------------------------ other names

    static final String NICK = "nick";
    final ModuleSkins skins;
    /** player → the coloured name others see */
    private final Map<UUID, String> nicks = new HashMap<>();
    /** A text for players is being made: the run it belongs to, and whether everyone gets the same text. */
    private ModuleRun masking;
    private boolean forAll;

    void nick(UUID player, String shown) {
        if (shown == null) {
            nicks.remove(player);
        } else {
            nicks.put(player, shown);
        }
    }

    /** What a player without any rank of their own has. */
    private List<ModuleRanks.Rank> plain() {
        ModuleRanks.Rank r = ranks.standard().isEmpty() ? null : ranks.find(ranks.standard());
        return r == null ? List.of() : List.of(r);
    }

    static final String MAIN = "MAIN_ADMIN";

    private record Role(String name, long until) {
    }

    private final Map<UUID, Role> roles = new HashMap<>();
    /** The role of the panel account a player is linked to; replaced in tests. */
    java.util.function.BiFunction<String, UUID, String> panelRole = (name, id) -> {
        dash.cmd.PanelBridge.Link link = dash.cmd.PanelBridge.link();
        String user = link == null ? null : link.linkedUser(name, id.toString());
        return user == null || user.isEmpty() ? "" : link.mainAdmin(user) ? MAIN : link.roleOf(user);
    };

    /** The role in Dash, or "" without a linked account; asked again every ten seconds. */
    String role(UUID id) {
        Role known = roles.get(id);
        if (known == null || known.until() < now()) {
            Object name = platform.property(id, "name");
            String role = "";
            try {
                role = name == null ? "" : panelRole.apply(name.toString(), id);
            } catch (RuntimeException ex) {
                warn.accept("The role of a player could not be read: " + ex);
            }
            known = new Role(role == null ? "" : role, now() + 10_000);
            roles.put(id, known);
        }
        return known.name();
    }

    /**
     * The prefix of a player everywhere: the first fitting line of the module "Chat Format", then the one of the rank, then the one for
     * the team. A player with another name never has the own one.
     */
    String prefix(UUID id) {
        boolean hidden = nicks.containsKey(id);
        Installed nick = modules.get(NICK);
        if (hidden && nick != null && !ModuleExpr.text(nick.setting("prefix")).isBlank()) {
            return ModuleText.colors(ModuleExpr.text(nick.setting("prefix")));
        }
        boolean counts = ranked(id);
        List<ModuleRanks.Rank> has = !counts ? List.of() : hidden ? plain() : ranks.of(id);
        Installed chat = modules.get("chat");
        boolean on = chat != null && chat.official && reaches(chat, id);
        if (on && chat.setting("groups") instanceof List<?> rows) {
            for (Object o : rows) {
                Map<String, Object> row = McpJson.asObject(o);
                String group = row == null ? "" : ModuleText.strip(ModuleExpr.text(row.get("group"))).trim();
                if (group.isEmpty()) {
                    continue;
                }
                boolean fits = switch (ModuleExpr.text(row.get("from"))) {
                    case "role" -> !hidden && (group.replace(' ', '_').equalsIgnoreCase(role(id).replace(' ', '_')) || role(id).equals(MAIN) && group.equalsIgnoreCase("ADMIN"));
                    case "rank" -> has.stream().anyMatch(r -> r.id().equalsIgnoreCase(group) || ModuleText.strip(ModuleText.colors(r.name())).equalsIgnoreCase(group));
                    default -> !hidden && (group.contains(".") ? holds(id, group.toLowerCase(Locale.ROOT)) : can(chat, id, group.toLowerCase(Locale.ROOT)));
                };
                if (fits) {
                    return ModuleText.colors(ModuleExpr.text(row.get("prefix")));
                }
            }
        }
        String own = has.isEmpty() ? "" : hidden ? ModuleText.colors(has.get(0).prefix()) : ranks.prefix(id);
        return !own.isEmpty() || hidden || !on || !can(chat, id, "prefix") ? own : ModuleText.colors(ModuleExpr.text(chat.setting("team")));
    }

    private boolean holds(UUID id, String node) {
        Boolean set = right(id, ModuleExpr.text(platform.property(id, "world")), node);
        return Boolean.TRUE.equals(set != null ? set : platform.permission(id, node));
    }

    /** Whether this player sees the real names of others. */
    @Override
    public boolean knows(UUID player) {
        Installed m = modules.get(NICK);
        return m != null && m.state != State.OFF && can(m, player, "see");
    }

    /** Runs a step whose text players read. */
    void masked(ModuleRun run, String kind, ModuleSteps.Step step) {
        ModuleRun before = masking;
        boolean all = forAll;
        masking = run;
        forAll = kind.equals("format") || kind.equals("message");
        try {
            step.run(run);
        } finally {
            masking = before;
            forAll = all;
        }
    }

    /** The name a text may show: the other one, except for the console and for players who see the real names. */
    private String mask(UUID player) {
        String nick = masking == null ? null : nicks.get(player);
        return nick == null || !forAll && (masking.viewer() == null || knows(masking.viewer())) ? null : ModuleText.strip(nick);
    }

    private UUID byNick(String name) {
        return nicks.entrySet().stream().filter(e -> ModuleText.strip(e.getValue()).equalsIgnoreCase(name)).map(Map.Entry::getKey).findFirst().orElse(null);
    }

    static final String ECONOMY = "economy";

    @Override
    public ModuleBank bank() {
        return bank;
    }

    ModuleBank bank(Installed m) {
        return m.state == State.TEST ? testBank : bank;
    }

    @Override
    public boolean economy() {
        Installed m = modules.get(ECONOMY);
        return m != null && m.official && m.state == State.ON;
    }

    /** An amount with the currency from the settings of the module Economy. */
    @Override
    public String price(double amount) {
        Installed m = modules.get(ECONOMY);
        Object sign = m == null ? null : m.settings.get("currency");
        return (ModuleBank.amount(amount) + " " + (sign == null ? "$" : ModuleText.strip(ModuleExpr.text(sign)))).trim();
    }

    void open(UUID player, ModuleMenu menu) {
        menus.put(player, menu);
        menu.show();
    }

    @Override
    public void click(UUID player, int slot, String kind) {
        ModuleMenu menu = menus.get(player);
        if (menu == null || !reaches(menu.module, player)) {
            platform.menu(player, "", null);
            return;
        }
        try {
            if (menu.click(slot, kind) && menus.get(player) == menu) {
                menu.show();
            }
        } catch (Problem ex) {
            platform.menu(player, "", null);
            failed(menu.module, ex.getMessage());
        }
    }

    /**
     * There is one board at the side, so of several modules the one that came last has it until it hides its board.
     * The module "sidebar", which every player sees all the time, always steps back.
     *
     * @return whether this module may change the board now
     */
    boolean board(UUID player, String module, boolean show) {
        List<String> order = boards.computeIfAbsent(player, id -> new ArrayList<>());
        boolean first = !order.isEmpty() && order.get(0).equals(module);
        if (!show) {
            order.remove(module);
            return first || order.isEmpty();
        }
        if (!order.contains(module)) {
            order.add(module.equals("sidebar") ? order.size() : 0, module);
        }
        return order.get(0).equals(module);
    }

    /** Boards with a moving title: player → what was shown last. */
    private final Map<UUID, Map<String, Object>> moving = new HashMap<>();
    private long step;

    /** Remembers a board whose title moves and puts its picture of now into the values. */
    void moving(UUID player, Map<String, Object> values) {
        Object kind = values.remove("animation");
        if (!values.containsKey("title") || kind == null || kind.equals("none") || !ModuleAnimation.KINDS.contains(kind.toString())) {
            moving.remove(player);
            return;
        }
        Map<String, Object> kept = new LinkedHashMap<>(values);
        kept.put("animation", kind.toString());
        moving.put(player, kept);
        values.put("title", ModuleAnimation.frame(values.get("title").toString(), kind.toString(), step));
    }

    private void move() {
        step++;
        moving.entrySet().removeIf(e -> {
            List<String> order = boards.get(e.getKey());
            return order == null || order.isEmpty() || !order.get(0).equals(e.getValue().get("module"));
        });
        for (Map.Entry<UUID, Map<String, Object>> e : new ArrayList<>(moving.entrySet())) {
            Map<String, Object> values = new LinkedHashMap<>(e.getValue());
            String kind = values.remove("animation").toString();
            String title = values.get("title").toString();
            String now = ModuleAnimation.frame(title, kind, step);
            if (!now.equals(ModuleAnimation.frame(title, kind, step - 1))) {
                values.put("title", now);
                try {
                    platform.effect(e.getKey(), "sidebar", values);
                } catch (Problem ex) {
                    moving.remove(e.getKey()); // the module says why at its next turn
                }
            }
        }
    }

    @Override
    public void closed(UUID player) {
        menus.remove(player);
    }

    // ------------------------------------------------------------------ start and stop

    public void start() {
        Map<String, Object> saved = Map.of();
        Path file = folder.resolve("state.json");
        if (Files.exists(file)) {
            try {
                saved = McpJson.parseObject(Files.readString(file, StandardCharsets.UTF_8));
            } catch (IOException | RuntimeException ex) {
                warn.accept("The list of installed modules could not be read; all modules stay off: " + ex.getMessage());
                try {
                    Files.move(file, folder.resolve("state.json.damaged-" + now()));
                } catch (IOException ignored) {
                    // reported above
                }
            }
        }
        saved.forEach((id, value) -> {
            try {
                restore(id, ModuleDef.object(value, id));
            } catch (Problem | IOException ex) {
                warn.accept("The module " + id + " could not be loaded: " + ex.getMessage());
            }
        });
        if (share != null) {
            share.start();
        }
        platform.start(this);
        refresh();
        for (Installed m : new ArrayList<>(modules.values())) {
            if (m.state != State.OFF) {
                fire(m, "start", null, new LinkedHashMap<>());
            }
        }
    }

    private void restore(String id, Map<String, Object> s) throws IOException {
        boolean official = Boolean.TRUE.equals(s.get("official"));
        ModuleDef def = official ? bundled.get(id) : ModuleDef.parse(Files.readString(definition(id), StandardCharsets.UTF_8));
        if (def == null) {
            throw new Problem("it is no longer part of Dash");
        }
        Installed m = new Installed(def, official);
        try {
            m.state = State.valueOf(String.valueOf(s.get("state")));
        } catch (IllegalArgumentException ex) {
            m.state = State.OFF;
        }
        m.first = Boolean.TRUE.equals(s.get("first"));
        m.problem = s.get("problem") instanceof String p ? p : "";
        if (McpJson.asArray(s.get("testers")) != null) {
            McpJson.asArray(s.get("testers")).forEach(t -> m.testers.add(String.valueOf(t)));
        }
        if (McpJson.asObject(s.get("settings")) != null) {
            Map<String, Object> values = McpJson.asObject(s.get("settings"));
            for (ModuleDef.Setting setting : def.settings) {
                if (values.containsKey(setting.id())) {
                    try {
                        m.settings.put(setting.id(), ModuleDef.clean(setting, values.get(setting.id())));
                    } catch (Problem ex) {
                        warn.accept(def.name + ": " + ex.getMessage() + " The standard value is used.");
                    }
                }
            }
        }
        strings(s.get("texts")).forEach((k, v) -> {
            if (def.texts.containsKey(k)) {
                m.texts.put(k, v);
            }
        });
        m.access.putAll(strings(s.get("access")));
        open(m);
        modules.put(id, m);
    }

    private static Map<String, String> strings(Object value) {
        Map<String, String> out = new LinkedHashMap<>();
        Map<String, Object> map = McpJson.asObject(value);
        if (map != null) {
            map.forEach((k, v) -> out.put(k, String.valueOf(v)));
        }
        return out;
    }

    private void open(Installed m) {
        m.data = m.state == State.TEST ? ModuleData.memory() : ModuleData.load(folder.resolve("data").resolve(m.def.id + ".json"), warn);
    }

    public void stop() {
        for (Installed m : new ArrayList<>(modules.values())) {
            if (m.state != State.OFF) {
                fire(m, "stop", null, new LinkedHashMap<>());
            }
        }
        parked.clear();
        discord.stop();
        skins.stop();
        platform.stop();
        if (share != null) {
            share.stop();
        }
        save(true);
    }

    private Path definition(String id) {
        return folder.resolve("installed").resolve(id + ".json");
    }

    // ------------------------------------------------------------------ managing (panel)

    public Collection<Installed> all() {
        return modules.values();
    }

    public Installed get(String id) {
        return modules.get(id);
    }

    public Map<String, ModuleDef> bundled() {
        return bundled;
    }

    /** Commands of this module whose name another plugin has too. */
    public List<String> taken(Installed m) {
        return taken.getOrDefault(m.def.id, List.of());
    }

    /** A test must not take a command away from players who do not take part. */
    private static boolean first(Installed m) {
        return m.first && m.state == State.ON;
    }

    /** Whether the commands of this module go before those of other plugins with the same name. */
    public void first(Installed m, boolean first) {
        m.first = first;
        changed();
    }

    /** The commands of a module that another module already has, with the name of that module. */
    public Map<String, String> doubled(String module) {
        Map<String, String> out = new java.util.TreeMap<>();
        doubled.forEach((k, v) -> {
            if (k.startsWith(module + ":")) {
                out.put(k.substring(module.length() + 1), v);
            }
        });
        return out;
    }

    /** Adds a module (switched off) or replaces the definition of the installed one. Settings and data stay. */
    public Installed install(ModuleDef def, boolean official) throws IOException {
        return install(def, official, true);
    }

    /** {@code trusted} false: a version of somebody else. It is switched off when it can do more than the one before. */
    public Installed install(ModuleDef def, boolean official, boolean trusted) throws IOException {
        Installed known = modules.get(def.id);
        if (!official && (bundled.containsKey(def.id) || known != null && known.official)) {
            throw new Problem("The id '" + def.id + "' belongs to an official Dash module.");
        }
        if (!official) {
            ModuleData.write(definition(def.id), def.json);
        }
        if (known != null) {
            boolean more = !trusted && known.state != State.OFF && !known.def.abilities().containsAll(def.abilities());
            if (more) {
                state(known, State.OFF, null);
            }
            leave(known);
            known.def = def;
            known.settings.keySet().removeIf(k -> def.settings.stream().noneMatch(s -> s.id().equals(k)));
            known.settings.entrySet().removeIf(e -> {
                try {
                    e.setValue(ModuleDef.clean(def.settings.stream().filter(s -> s.id().equals(e.getKey())).findFirst().orElseThrow(), e.getValue()));
                    return false;
                } catch (Problem ex) {
                    return true;
                }
            });
            known.texts.keySet().retainAll(def.texts.keySet());
            known.compiled.clear();
            known.problem = more ? "This version can do more than the one before. Please look at what it can do and switch it on again." : "";
            java.util.Arrays.fill(known.timerDue, 0);
            known.within.clear();
            if (known.state != State.OFF) {
                fire(known, "start", null, new LinkedHashMap<>());
            }
        } else {
            known = new Installed(def, official);
            open(known);
            modules.put(def.id, known);
        }
        changed();
        return known;
    }

    /** Switches a module to off, test or on. */
    public void state(Installed m, State state, List<String> testers) {
        if (m.state == state && (testers == null || testers.equals(m.testers))) {
            return;
        }
        if (state != State.OFF && !m.missing().isEmpty()) {
            throw new Problem("This module does not work on this server. Missing: " + String.join(", ", m.missing()));
        }
        if (m.state != State.OFF) {
            fire(m, "stop", null, new LinkedHashMap<>());
            leave(m);
        }
        writeData(m);
        boolean data = m.state == State.TEST || state == State.TEST;
        m.state = state;
        m.problem = "";
        m.errors = 0;
        if (testers != null) {
            m.testers = new ArrayList<>(testers);
        }
        if (data) {
            open(m); // test data never mixes with the real one
        }
        m.serverSession.clear();
        m.sessions.clear();
        m.cooldowns.clear();
        java.util.Arrays.fill(m.timerDue, 0);
        m.within.clear();
        changed();
        if (state != State.OFF) {
            fire(m, "start", null, new LinkedHashMap<>());
        }
        if (state == State.TEST && m.def.id.equals(ECONOMY)) {
            testBank = new ModuleBank(null, () -> null, warn);
        }
        // a module that asks for money is no use when nobody can see or earn it
        ModuleDef economy = bundled.get(ECONOMY);
        if (state == State.ON && m.def.effects.contains("money") && economy != null && m.def != economy && !economy() && bank.other() == null) {
            try {
                Installed known = modules.get(ECONOMY);
                state(known == null ? install(economy, true) : known, State.ON, null);
            } catch (IOException ex) {
                throw new Problem("the module " + economy.name + " could not be switched on: " + ex.getMessage());
            }
        }
    }

    /** Takes back what the module changed on players and forgets waiting runs. */
    private void leave(Installed m) {
        parked.removeIf(r -> r.module == m);
        for (Map.Entry<UUID, Map<String, Map<String, Object>>> t : new ArrayList<>(tags.entrySet())) {
            if (t.getValue().containsKey(m.def.id)) {
                tag(t.getKey(), m.def.id, null);
            }
        }
        for (Map.Entry<UUID, ModuleMenu> open : new ArrayList<>(menus.entrySet())) {
            if (open.getValue().module == m) {
                platform.menu(open.getKey(), "", null);
                menus.remove(open.getKey());
            }
        }
        for (String effect : List.of("vanish", "freeze", "god", "fly", "sidebar", "tablist", "tabname", "speed", "bossbar", "nick", "skin")) {
            if (m.def.effects.contains(effect) && platform.supports(effect)) {
                if (effect.equals("nick")) {
                    nicks.clear();
                }
                for (UUID id : platform.online()) {
                    if (effect.equals("sidebar") && !board(id, m.def.id, false)) {
                        continue;
                    }
                    try {
                        platform.effect(id, effect, Map.of("reset", m.def.id));
                    } catch (Problem ignored) {
                        // nothing to take back
                    }
                }
            }
        }
    }

    public void remove(Installed m, boolean withData) throws IOException {
        state(m, State.OFF, null);
        rankTick();
        if (share != null) {
            share.turn(m, false);
        }
        modules.remove(m.def.id);
        if (!m.official) {
            Files.deleteIfExists(definition(m.def.id));
        }
        if (withData) {
            Files.deleteIfExists(folder.resolve("data").resolve(m.def.id + ".json"));
        }
        changed();
    }

    /** Applies new settings, texts and access rules; everything was checked before. */
    public void configure(Installed m, Map<String, Object> settings, Map<String, String> texts, Map<String, String> access) {
        m.settings = new LinkedHashMap<>(settings);
        m.texts = new LinkedHashMap<>(texts);
        m.access = new LinkedHashMap<>(access);
        m.compiled.clear();
        changed();
    }

    private void changed() {
        rankTick();
        refresh();
        save(false);
    }

    /** Tells the platform all commands of the running modules. */
    private void refresh() {
        List<ModulePlatform.Command> commands = new ArrayList<>();
        rows.clear();
        doubled.clear();
        Map<String, String> used = new HashMap<>();
        used.put("dash", "Dash"); // its own command stays its own
        for (Installed m : modules.values()) {
            if (m.state == State.OFF) {
                continue;
            }
            for (ModuleDef.Command c : m.def.commands) {
                if (c.repeat() == null) {
                    if (claim(used, m, c.name())) {
                        commands.add(new ModulePlatform.Command(m.def.id, c.name(), c.aliases().stream().filter(a -> used.putIfAbsent(a, m.def.name) == null).toList(), c.about(), first(m), m.state == State.TEST));
                    }
                    continue;
                }
                try {
                    int row = 0;
                    ModuleRun scope = new ModuleRun(this, m, null, null);
                    for (Object item : ModuleFunctions.items(c.repeat().eval(scope))) {
                        scope.local("item", item);
                        String name = ModuleText.strip(c.nameText().render(scope)).trim().toLowerCase(Locale.ROOT).replaceFirst("^/+", "");
                        if (ModuleDef.COMMAND.matcher(name).matches() && claim(used, m, name)) {
                            rows.put(m.def.id + ":" + name, row);
                            commands.add(new ModulePlatform.Command(m.def.id, name, List.of(), c.about(), first(m), m.state == State.TEST));
                        }
                        row++;
                    }
                } catch (Problem ex) {
                    failed(m, ex.getMessage());
                }
            }
        }
        List<String> names = platform.commands(commands);
        taken.clear();
        for (ModulePlatform.Command c : commands) {
            if (names.contains(c.name())) {
                taken.computeIfAbsent(c.module(), k -> new ArrayList<>()).add(c.name());
            }
        }
    }

    private boolean claim(Map<String, String> used, Installed m, String name) {
        String owner = used.putIfAbsent(name, m.def.name);
        if (owner != null) {
            doubled.put(m.def.id + ":" + name, owner);
        }
        return owner == null;
    }

    // ------------------------------------------------------------------ saving

    private void save(boolean now) {
        Map<String, Object> all = new LinkedHashMap<>();
        for (Installed m : modules.values()) {
            all.put(m.def.id, McpJson.obj("official", m.official, "state", m.state.name(), "problem", m.problem, "testers", m.testers,
                    "settings", m.settings, "texts", m.texts, "access", m.access, "first", m.first));
        }
        try {
            ModuleData.write(folder.resolve("state.json"), McpJson.write(all));
        } catch (IOException ex) {
            warn.accept("The list of installed modules could not be saved: " + ex.getMessage());
        }
        if (now) {
            bank.save(warn);
            ranks.write(warn);
            modules.values().forEach(this::writeData);
        }
    }

    /** Players who were already online when the module started have no name in its data yet. */
    private void names(Installed m) {
        if (m.data != null) {
            for (UUID id : platform.online()) {
                if (m.data.knows(id)) {
                    m.data.name(id, String.valueOf(platform.property(id, "name")));
                }
            }
        }
    }

    private void writeData(Installed m) {
        names(m);
        String json = m.data == null ? null : m.data.pending();
        if (json != null) {
            try {
                ModuleData.write(m.data.file(), json);
            } catch (IOException ex) {
                m.data.changed();
                failed(m, "the data could not be saved: " + ex.getMessage());
            }
        }
    }

    // ------------------------------------------------------------------ who

    ModuleExpr.View view(UUID id) {
        return new PlayerView(id, this);
    }

    record PlayerView(UUID id, ModuleEngine engine) implements ModuleExpr.View {
        @Override
        public Object get(String key) {
            if (key.equals("id")) {
                return id.toString();
            }
            if (key.equals("money")) {
                return engine.bank.get(id);
            }
            if (key.equals("balance")) {
                return engine.price(engine.bank.get(id));
            }
            switch (key) {
                case "prefix" -> {
                    return engine.prefix(id);
                }
                case "role" -> {
                    return engine.role(id);
                }
                case "rank", "rankid", "suffix", "ranks" -> {
                    List<ModuleRanks.Rank> has = engine.ranked(id) ? engine.ranks.of(id) : List.of();
                    if (engine.ranked(id) && engine.nicks.containsKey(id) && (key.equals("rank") || key.equals("suffix"))) {
                        has = engine.plain(); // the real one would give the player away
                    }
                    return switch (key) {
                        case "suffix" -> has.isEmpty() ? "" : engine.nicks.containsKey(id) ? ModuleText.colors(has.get(0).suffix()) : engine.ranks.suffix(id);
                        case "ranks" -> new ArrayList<Object>(has.stream().map(ModuleRanks.Rank::id).toList());
                        case "rankid" -> has.isEmpty() ? "" : has.get(0).id();
                        default -> has.isEmpty() ? "" : ModuleText.colors(has.get(0).name());
                    };
                }
                case "nick" -> {
                    String nick = engine.nicks.get(id);
                    return nick == null ? get("realname") : nick;
                }
                case "nickname" -> {
                    return engine.nicks.containsKey(id) ? ModuleText.strip(engine.nicks.get(id)) : "";
                }
                case "name" -> {
                    String other = engine.mask(id);
                    return other == null ? get("realname") : other;
                }
                case "team", "teamtag" -> {
                    Map<String, Object> team = engine.nicks.containsKey(id) ? null : engine.team(id);
                    return team == null ? "" : key.equals("team") ? ModuleText.strip(ModuleExpr.text(team.get("name")))
                            : ModuleText.colors(ModuleExpr.text(team.get("color"))) + "[" + ModuleText.strip(ModuleExpr.text(team.get("tag"))) + "]§r ";
                }
                case "rankplace" -> {
                    return (double) (engine.nicks.containsKey(id) ? Math.max(0, engine.ranks.all().indexOf(engine.ranks.find(engine.ranks.standard()))) : engine.ranks.place(id));
                }
                default -> {
                }
            }
            Object value = engine.platform.property(id, key.equals("realname") ? "name" : key);
            if (value == null && key.equals("realname")) {
                value = engine.bank.nameOf(id); // somebody who is not online
                if (value.toString().isEmpty()) {
                    value = engine.ranks.person(id, "").name();
                }
            }
            return value instanceof String s ? ModuleText.strip(s) : value;
        }

        @Override
        public String toString() {
            return ModuleExpr.text(get("name"));
        }
    }

    /** The players a module may notice: everybody, or only the testers. */
    List<UUID> audience(Installed m) {
        List<UUID> online = platform.online();
        return m.state != State.TEST ? online : online.stream().filter(id -> tester(m, id)).toList();
    }

    private boolean tester(Installed m, UUID id) {
        String name = String.valueOf(platform.property(id, "name"));
        return m.testers.stream().anyMatch(name::equalsIgnoreCase);
    }

    private boolean reaches(Installed m, UUID id) {
        return m.state == State.ON || m.state == State.TEST && (id == null || tester(m, id));
    }

    UUID find(Installed m, String name) {
        UUID other = byNick(name);
        UUID id = name.isEmpty() ? null : other != null ? other : platform.find(name);
        return id != null && reaches(m, id) ? id : null;
    }

    /** A player by name (or id), online or known from the ranks or the money; null when nobody knows the player. */
    UUID account(String name) {
        if (name.isEmpty()) {
            return null;
        }
        UUID id = platform.find(name);
        if (id == null) {
            id = ranks.byName(name);
        }
        if (id == null) {
            id = bank().byName(name);
        }
        try {
            return id != null || name.length() != 36 ? id : UUID.fromString(name);
        } catch (IllegalArgumentException ex) {
            return null;
        }
    }

    /** A permission plugin decides first, then the choice in the panel. */
    boolean can(Installed m, UUID id, String node) {
        String name = "dash.module." + m.def.id + "." + node;
        Boolean set = right(id, ModuleExpr.text(platform.property(id, "world")), name);
        if (set == null) {
            set = platform.permission(id, name);
        }
        if (set != null) {
            return set;
        }
        for (ModuleDef.Permission p : m.def.permissions) {
            if (p.node().equals(node)) {
                String who = m.accessOf(p);
                return who.equals("everyone") || who.equals("team") && Boolean.TRUE.equals(platform.property(id, "op"));
            }
        }
        return false;
    }

    @Override
    public boolean can(String module, UUID player, String node) {
        Installed m = modules.get(module);
        return m != null && can(m, player, node);
    }

    Object server(Installed m, String key) {
        if (key.equals("bank")) { // "Dash" or the plugin that keeps the money
            ModuleBank.Outside other = bank(m).other();
            return other == null ? "Dash" : other.name();
        }
        if (key.equals("ranks")) {
            return new ArrayList<Object>(ranks.all().stream().map(ModuleRanks.Rank::id).toList());
        }
        return key.equals("online") ? (Object) (double) audience(m).stream().filter(id -> !Boolean.TRUE.equals(platform.property(id, "vanished"))).count() : platform.server(key);
    }

    // ------------------------------------------------------------------ problems

    void note(Installed m, String level, String text) {
        m.notes.addFirst(new Note(now(), level, text.length() > 500 ? text.substring(0, 500) : text));
        while (m.notes.size() > MAX_NOTES) {
            m.notes.removeLast();
        }
    }

    void failed(Installed m, String text) {
        note(m, "error", text);
        if (now() - m.errorsSince > 60_000) {
            m.errorsSince = now();
            m.errors = 0;
        }
        if (++m.errors == MAX_ERRORS && m.state != State.OFF) {
            m.problem = "Switched off after " + MAX_ERRORS + " errors in a minute: " + text;
            warn.accept("The module " + m.def.name + " was switched off after " + MAX_ERRORS + " errors in a minute. Last one: " + text);
            State before = m.state;
            m.state = State.OFF;
            leave(m);
            if (before == State.ON) {
                writeData(m);
            } else {
                open(m);
            }
            changed();
        }
    }

    // ------------------------------------------------------------------ running

    void park(ModuleRun run) {
        if (parked.size() >= 2000) {
            failed(run.module, "too many waiting steps");
            return;
        }
        parked.add(run);
    }

    private void fire(Installed m, String type, UUID player, Map<String, Object> values) {
        for (ModuleDef.Trigger t : m.def.triggers) {
            if (t.on().equals(type) && m.state != State.OFF) {
                fire(m, t, new ModuleRun(this, m, player, values));
            }
        }
    }

    private void fire(Installed m, ModuleDef.Trigger t, ModuleRun run) {
        if (run.player != null && m.spent > 5 * ModuleExpr.MAX_NANOS) {
            return; // events like clicks come very often: this second is used up
        }
        try {
            if (t.when() != null && !t.when().test(run)) {
                return;
            }
        } catch (Problem ex) {
            failed(m, "events." + t.on() + ": " + ex.getMessage());
            return;
        }
        if (m.state == State.TEST) {
            note(m, "info", "Event " + t.on() + (t.name().isEmpty() ? "" : " " + t.name()) + (run.player == null ? "" : ": " + platform.property(run.player, "name")));
        }
        run.begin(t.steps());
    }

    /** The step {@code send}: runs the events of the same module that wait for this signal. */
    void signal(ModuleRun from, String name, Object value) {
        if (from.signals >= 8) {
            throw new Problem("the signal '" + name + "' starts itself again and again");
        }
        for (ModuleDef.Trigger t : from.module.def.triggers) {
            if (t.on().equals("signal") && t.name().equals(name) && from.module.state != State.OFF) {
                fire(from.module, t, from.inner(ModuleRun.map("name", name, "value", value)));
            }
        }
    }

    private static final Map<String, Integer> QUOTAS = Map.of("block", 4000, "fill", 40_000, "summon", 60, "drop", 100, "explode", 10, "lightning", 20, "weather", 5, "clock", 20,
            "particle", 600, "discord", 5);

    /** Keeps one module from flooding the world. */
    void quota(Installed m, String effect, int amount) {
        if (m.used.merge(effect, amount, Integer::sum) > QUOTAS.getOrDefault(effect, Integer.MAX_VALUE)) {
            throw new Problem("'" + effect + "' was used too often within one second");
        }
    }

    void discord(Installed m, String address, String name, String text) {
        String id = m.def.id;
        discord.send(address, name, text, problem -> reported.add(new String[]{id, problem}));
    }

    /** Runs one part of a module now, for the panel: "commands", "events" or "timers" and its number. */
    public void play(Installed m, String kind, int index, UUID player, List<String> arguments) {
        if (m.state == State.OFF || player != null && !reaches(m, player)) {
            throw new Problem("Start the test first.");
        }
        switch (kind) {
            case "commands" -> {
                ModuleDef.Command c = m.def.commands.get(index);
                if (c.name() == null) {
                    throw new Problem("This command is made from the settings. Type it in the game.");
                }
                run(m.def.id, c.name(), player, arguments);
            }
            case "events" -> {
                ModuleDef.Trigger t = m.def.triggers.get(index);
                note(m, "info", "Started from the panel: " + t.on());
                new ModuleRun(this, m, player, new LinkedHashMap<>()).begin(t.steps());
            }
            case "timers" -> {
                note(m, "info", "Started from the panel: timer");
                new ModuleRun(this, m, m.def.timers.get(index).perPlayer() ? player : null, null).begin(m.def.timers.get(index).steps());
            }
            default -> throw new Problem("This cannot be started.");
        }
    }

    @Override
    public void event(String type, UUID player, Map<String, Object> values) {
        if (firing >= 4) {
            return; // a module that hurts players when they are hurt would never end
        }
        firing++;
        try {
            values.replaceAll((k, v) -> v instanceof UUID id ? view(id) : v);
            pass(type, player, values);
        } finally {
            firing--;
        }
    }

    private void pass(String type, UUID player, Map<String, Object> values) {
        if (type.equals("join") && player != null) {
            ranks.name(player, String.valueOf(platform.property(player, "name")));
        }
        if (type.equals("join") && player != null && economy()) {
            bank.name(player, String.valueOf(platform.property(player, "name")));
        }
        if (type.equals("quit")) {
            menus.remove(player);
            boards.remove(player);
            moving.remove(player);
            tags.remove(player);
            shownTags.remove(player);
            watched.remove(player);
            modules.values().forEach(m -> m.within.removeIf(k -> k.endsWith("/" + player)));
        }
        if (share != null && (type.equals("quit") || type.equals("join"))) {
            share.hurry();
            if (type.equals("join") && player != null) {
                share.arrives(player, now());
            }
        }
        List<Installed> order = new ArrayList<>(modules.values());
        if (type.equals("join")) {
            order.sort(java.util.Comparator.comparing(m -> !m.def.id.equals(NICK))); // before another module says the real name
        }
        for (Installed m : order) {
            if (!reaches(m, player)) {
                continue;
            }
            if (type.equals("join") && player != null && m.data != null) {
                m.data.name(player, String.valueOf(platform.property(player, "name")));
            }
            Object format = values.get("format");
            fire(m, type, player, values);
            if (m.state == State.TEST && values.get("format") != format) {
                values.put("audience", audience(m)); // others keep the normal chat
            }
            if (type.equals("quit")) {
                m.sessions.remove(player);
            }
        }
        if (type.equals("quit")) {
            nicks.remove(player); // now that all modules have said goodbye
            roles.remove(player);
        }
    }

    /** True when some running module listens to this event; lets the platform skip work. */
    @Override
    public boolean listens(String type) {
        for (Installed m : new ArrayList<>(modules.values())) {
            if (m.state != State.OFF && m.def.triggers.stream().anyMatch(t -> t.on().equals(type))) {
                return true;
            }
        }
        return false;
    }

    private void due(Installed m, ModuleDef.Timer t) {
        if (!t.perPlayer()) {
            new ModuleRun(this, m, null, null).begin(t.steps());
            return;
        }
        for (UUID id : audience(m)) {
            if (m.spent > 2 * ModuleExpr.MAX_NANOS) {
                failed(m, "the timer took too long for all players");
                break;
            }
            new ModuleRun(this, m, id, null).begin(t.steps());
        }
    }

    /** Events that are found by looking: level, world, sprint, swim, glide, day, night and areas. */
    private void watch() {
        if (listens("day") || listens("night")) {
            boolean dark = Boolean.TRUE.equals(platform.server("night"));
            if (night != null && night != dark) {
                event(dark ? "night" : "day", null, new LinkedHashMap<>());
            }
            night = dark;
        } else {
            night = null;
        }
        for (String[] type : new String[][]{{"level", "level"}, {"world", "world"}, {"sprint", "sprinting"}, {"swim", "swimming"}, {"glide", "gliding"}}) {
            boolean used = listens(type[0]);
            for (UUID id : platform.online()) {
                Map<String, Object> before = watched.computeIfAbsent(id, k -> new HashMap<>());
                if (!used) {
                    before.remove(type[0]);
                    continue;
                }
                Object now = platform.property(id, type[1]);
                Object old = before.put(type[0], now == null ? "" : now);
                if (old != null && now != null && !old.equals(now)) {
                    event(type[0], id, now instanceof Boolean ? ModuleRun.map("on", now) : ModuleRun.map("from", old, "to", now));
                }
            }
        }
        for (Installed m : new ArrayList<>(modules.values())) {
            for (int i = 0; i < m.def.triggers.size() && m.state != State.OFF; i++) {
                ModuleDef.Trigger t = m.def.triggers.get(i);
                if (t.area() == null) {
                    continue;
                }
                try {
                    Object area = t.area().eval(new ModuleRun(this, m, null, null));
                    for (UUID id : audience(m)) {
                        String key = i + "/" + id;
                        boolean in = ModuleFunctions.inside(platform.property(id, "place"), area);
                        boolean was = in ? !m.within.add(key) : m.within.remove(key);
                        if (in != was && in == t.on().equals("enter")) {
                            fire(m, t, new ModuleRun(this, m, id, new LinkedHashMap<>()));
                        }
                    }
                } catch (Problem ex) {
                    failed(m, "events." + t.on() + ": " + ex.getMessage());
                }
            }
        }
    }

    /** Call several times a second. */
    public void tick() {
        long now = now();
        if (share != null) {
            share.tick(now);
        }
        for (ModuleRun run : new ArrayList<>(parked)) {
            if (run.broken()) {
                parked.remove(run);
            } else if (run.dueAt <= now && parked.remove(run)) {
                run.resume();
            }
        }
        for (Installed m : new ArrayList<>(modules.values())) {
            if (now - m.spentSince >= 1000) {
                m.spentSince = now;
                m.spent = 0;
                m.used.clear();
            }
            for (int i = 0; i < m.def.timers.size() && m.state != State.OFF; i++) {
                ModuleDef.Timer t = m.def.timers.get(i);
                if (!t.at().isEmpty()) {
                    long minute = now / 60_000;
                    if (m.timerDue[i] != minute) {
                        boolean fresh = m.timerDue[i] == 0; // just switched on: not for the minute that already runs
                        m.timerDue[i] = minute;
                        java.time.ZonedDateTime at = java.time.Instant.ofEpochMilli(now).atZone(java.time.ZoneId.systemDefault());
                        if (!fresh && t.at().contains(String.format(Locale.ROOT, "%02d:%02d", at.getHour(), at.getMinute()))
                                && (t.days().isEmpty() || t.days().contains(at.getDayOfWeek().getValue()))) {
                            due(m, t);
                        }
                    }
                } else if (m.timerDue[i] == 0) {
                    m.timerDue[i] = now + (long) (t.seconds() * 1000);
                } else if (now >= m.timerDue[i]) {
                    m.timerDue[i] = now + (long) (t.seconds() * 1000);
                    due(m, t);
                }
            }
        }
        rankTick();
        watch();
        move();
        for (String[] r = reported.poll(); r != null; r = reported.poll()) {
            Installed m = modules.get(r[0]);
            if (m != null) {
                note(m, "error", r[1]);
            }
        }
        if (now - savedAt > 30_000) {
            savedAt = now;
            bank.save(warn);
            skins.write();
            ranks.write(warn);
            modules.values().forEach(this::writeData);
            if (share != null) {
                share.save();
            }
        }
    }

    private ModuleDef.Command command(Installed m, String name) {
        if (m == null || m.state == State.OFF) {
            return null;
        }
        boolean row = rows.containsKey(m.def.id + ":" + name);
        for (ModuleDef.Command c : m.def.commands) {
            if (c.repeat() == null ? c.name().equals(name) : row) {
                return c;
            }
        }
        return null;
    }

    @Override
    public boolean mayUse(String module, String command, UUID player) {
        Installed m = modules.get(module);
        ModuleDef.Command c = command(m, command);
        return c != null && (player == null ? c.console() : reaches(m, player) && can(m, player, c.node()));
    }

    @Override
    public void run(String module, String command, UUID player, List<String> arguments) {
        Installed m = modules.get(module);
        ModuleDef.Command c = command(m, command);
        if (c == null) {
            return;
        }
        String language = player == null ? "" : ModuleExpr.text(platform.property(player, "language"));
        if (player == null && !c.console()) {
            platform.tell(null, ModuleWords.get(language, "players"));
            return;
        }
        if (!mayUse(module, command, player)) {
            platform.tell(player, ModuleWords.get(language, "denied"));
            return;
        }
        if (m.state == State.TEST) {
            note(m, "info", (player == null ? "Console" : platform.property(player, "name")) + ": /" + command + " " + String.join(" ", arguments));
        }
        ModuleRun run = new ModuleRun(this, m, player, null);
        run.direct = true;
        try {
            Integer row = rows.get(m.def.id + ":" + command);
            if (c.repeat() != null) {
                run.local("item", row == null ? null : ModuleExpr.member(c.repeat().eval(run), (double) row));
            }
            for (int i = 0; i < c.arguments().size(); i++) {
                ModuleDef.Argument a = c.arguments().get(i);
                String text = i < arguments.size() ? a.type().equals("text") ? String.join(" ", arguments.subList(i, arguments.size())) : arguments.get(i) : "";
                text = ModuleText.strip(text);
                if (text.isEmpty()) {
                    if (!a.optional()) {
                        platform.tell(player, ModuleWords.get(language, "usage").replace("%", "/" + command + usage(c)));
                        return;
                    }
                    run.local(a.name(), null);
                    continue;
                }
                Object value = text;
                if (a.type().equals("number")) {
                    try {
                        value = ModuleExpr.number(text);
                    } catch (Problem ex) {
                        platform.tell(player, ModuleWords.get(language, "number").replace("%", text));
                        return;
                    }
                } else if (a.type().equals("player") || a.type().equals("account")) {
                    UUID id = find(m, text);
                    if (id == null && a.type().equals("account")) { // not online, but known to the bank; money can still arrive
                        id = bank(m).byName(text) != null ? bank(m).byName(text) : ranks.byName(text);
                        if (id != null) {
                            run.local(a.name(), view(id));
                            continue;
                        }
                    }
                    boolean hidden = id != null && !id.equals(player) && Boolean.TRUE.equals(platform.property(id, "vanished"))
                            && player != null && !Boolean.TRUE.equals(platform.property(player, "op"));
                    if (id == null || hidden) {
                        platform.tell(player, ModuleWords.get(language, "offline").replace("%", text));
                        return;
                    }
                    value = view(id);
                }
                run.local(a.name(), value);
            }
            if (c.repeat() != null) { // once more: the texts of the row may use what was typed
                run.local("item", row == null ? null : ModuleExpr.member(c.repeat().eval(run), (double) row));
            }
            if (c.cooldown() != null && player != null && !can(m, player, "nowait")) {
                double seconds = ModuleExpr.number(c.cooldown().eval(run));
                String key = player + "/" + command;
                Long until = m.cooldowns.get(key);
                if (until != null && until > now()) {
                    platform.tell(player, ModuleWords.get(language, "cooldown").replace("%", ModuleFunctions.time(Math.ceil((until - now()) / 1000.0))));
                    return;
                }
                if (m.cooldowns.size() > 5000) {
                    m.cooldowns.values().removeIf(t -> t <= now());
                }
                if (seconds > 0) {
                    m.cooldowns.put(key, now() + (long) (seconds * 1000));
                }
            }
        } catch (Problem ex) {
            failed(m, "/" + command + ": " + ex.getMessage());
            return;
        }
        run.begin(c.steps());
    }

    private static String usage(ModuleDef.Command c) {
        StringBuilder out = new StringBuilder();
        for (ModuleDef.Argument a : c.arguments()) {
            out.append(a.optional() ? " [" : " <").append(a.name()).append(a.optional() ? "]" : ">");
        }
        return out.toString();
    }

    @Override
    public List<String> complete(String module, String command, UUID player, List<String> arguments) {
        if (player == null || !mayUse(module, command, player) || arguments.isEmpty()) {
            return List.of();
        }
        Installed m = modules.get(module);
        ModuleDef.Command c = command(m, command);
        int at = arguments.size() - 1;
        if (at >= c.arguments().size()) {
            return List.of();
        }
        ModuleDef.Argument a = c.arguments().get(at);
        List<String> out = new ArrayList<>();
        if (a.suggest() != null) {
            try {
                Object values = a.suggest().eval(new ModuleRun(this, m, player, null));
                for (Object v : ModuleFunctions.items(values)) {
                    out.add(ModuleExpr.text(v));
                }
            } catch (Problem ex) {
                return List.of();
            }
        } else if (a.type().equals("player") || a.type().equals("account")) {
            boolean op = Boolean.TRUE.equals(platform.property(player, "op"));
            boolean knows = player == null || knows(player);
            for (UUID id : audience(m)) {
                if (op || !Boolean.TRUE.equals(platform.property(id, "vanished"))) {
                    out.add(!knows && nicks.containsKey(id) ? ModuleText.strip(nicks.get(id)) : String.valueOf(platform.property(id, "name")));
                }
            }
        }
        String typed = arguments.get(at).toLowerCase(Locale.ROOT);
        return out.stream().filter(s -> s.toLowerCase(Locale.ROOT).startsWith(typed)).limit(100).toList();
    }

    // ------------------------------------------------------------------ lists of the panel

    public record Row(String key, String line, String sub) {
    }

    public record Shown(String title, String icon, String empty, List<Row> rows, List<ModuleDef.Button> buttons, int more) {
    }

    /** The lists a module shows on its page. */
    public List<Shown> lists(Installed m) {
        List<Shown> out = new ArrayList<>();
        names(m);
        for (ModuleDef.ListView v : m.def.lists) {
            List<Row> rows = new ArrayList<>();
            int more = 0;
            try {
                ModuleRun run = new ModuleRun(this, m, null, null);
                for (Object item : items(v, run)) {
                    if (rows.size() >= 200) {
                        more++;
                        continue;
                    }
                    run.local(v.as(), item);
                    String line = ModuleText.strip(v.line().render(run));
                    rows.add(new Row(key(rows.size() + more, line), line, ModuleText.strip(v.sub().render(run))));
                }
            } catch (Problem ex) {
                failed(m, v.title() + ": " + ex.getMessage());
            }
            out.add(new Shown(v.title(), v.icon(), v.empty(), rows, v.buttons(), more));
        }
        return out;
    }

    private static List<Object> items(ModuleDef.ListView v, ModuleRun run) {
        return new ArrayList<>(ModuleFunctions.items(v.each().eval(run)));
    }

    private static String key(int index, String line) {
        return index + "-" + Integer.toHexString(line.hashCode());
    }

    /** Presses a button of a row. Returns what the steps said; {@link Problem} when the row is gone. */
    public String press(Installed m, int list, String key, int button) {
        ModuleDef.ListView v = m.def.lists.get(list);
        ModuleRun run = new ModuleRun(this, m, null, null);
        run.panel = true;
        int index = 0;
        for (Object item : items(v, run)) {
            run.local(v.as(), item);
            if (key(index, ModuleText.strip(v.line().render(run))).equals(key)) {
                run.begin(v.buttons().get(button).steps());
                return String.join(" ", run.output);
            }
            index++;
        }
        throw new Problem("The list has changed. Please try again.");
    }
}
