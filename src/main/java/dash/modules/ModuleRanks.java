package dash.modules;

import dash.mcp.McpJson;
import dash.modules.ModuleExpr.Problem;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Consumer;
import java.util.function.LongSupplier;
import java.util.regex.Pattern;

/**
 * The ranks of the players and what they may do, for the module Ranks. Everything here is a value that never changes; an edit makes
 * a new {@link State}. So plugins may ask from any thread, and an edit is either visible completely or not at all.
 * <p>
 * How a question is answered, in this order: the rights of the player themselves, then their ranks from the highest to the lowest
 * (with the ranks those build on). The first one that says anything about the right decides. Inside one rank the exact name counts
 * more than a name with a star, a rule for one world more than one for all, and "no" more than "yes".
 */
public final class ModuleRanks {
    static final int MAX_RANKS = 100;
    static final int MAX_RIGHTS = 2000;
    private static final int MAX_CACHE = 200_000;
    private static final Pattern ID = Pattern.compile("[a-z0-9_-]{1,32}");
    private static final Pattern NODE = Pattern.compile("[^\\s\\p{Cntrl}]{1,200}");

    /** One right: {@code world} empty for all worlds, {@code until} 0 for ever. */
    public record Right(String node, boolean allow, String world, long until) {
    }

    /** {@code parents}: ranks whose rights this one has as well. */
    public record Rank(String id, String name, String prefix, String suffix, List<String> parents, List<Right> rights) {
    }

    public record Member(String rank, long until) {
    }

    public record Person(UUID id, String name, List<Member> ranks, List<Right> rights) {
        boolean empty() {
            return ranks.isEmpty() && rights.isEmpty();
        }
    }

    /** One rule that says something about a right. {@code rank} is empty for the player's own rule. */
    public record Reason(String rank, String name, Right right) {
    }

    /** {@code ranks} from the highest to the lowest; {@code standard}: the rank everybody has. */
    private record State(List<Rank> ranks, String standard, Map<UUID, Person> people, long expires, Map<String, Byte> cache) {
        static State of(List<Rank> ranks, String standard, Map<UUID, Person> people) {
            long first = Long.MAX_VALUE;
            for (Rank r : ranks) {
                first = Math.min(first, first(r.rights()));
            }
            for (Person p : people.values()) {
                first = Math.min(first, first(p.rights()));
                for (Member m : p.ranks()) {
                    first = m.until() > 0 ? Math.min(first, m.until()) : first;
                }
            }
            return new State(List.copyOf(ranks), standard, java.util.Collections.unmodifiableMap(people), first, new ConcurrentHashMap<>());
        }

        private static long first(List<Right> rights) {
            return rights.stream().filter(r -> r.until() > 0).mapToLong(Right::until).min().orElse(Long.MAX_VALUE);
        }

        Rank rank(String id) {
            return ranks.stream().filter(r -> r.id().equals(id)).findFirst().orElse(null);
        }
    }

    private final Path file;
    private final LongSupplier clock;
    private volatile State state = State.of(List.of(), "", new LinkedHashMap<>());
    /** right → the rights of plugins that contain it, and with which value. */
    private volatile Map<String, Map<String, Boolean>> inside = Map.of();
    private boolean dirty;
    private long version;

    ModuleRanks(Path file, LongSupplier clock, Consumer<String> warn) {
        this.file = file;
        this.clock = clock;
        if (file == null || !Files.exists(file)) {
            return;
        }
        try {
            read(McpJson.parseObject(Files.readString(file, StandardCharsets.UTF_8)));
        } catch (IOException | RuntimeException ex) {
            Path kept = file.resolveSibling(file.getFileName() + ".damaged-" + System.currentTimeMillis());
            try {
                Files.copy(file, kept);
            } catch (IOException ignored) {
                // reported below
            }
            warn.accept("The ranks could not be read. The file was kept as " + kept.getFileName() + ".");
        }
    }

    // ------------------------------------------------------------------ asking (any thread)

    /** True or false when a rule says so; null when no rule is about this right. */
    public Boolean decide(UUID player, String world, String node) {
        State s = state;
        String asked = node.toLowerCase(Locale.ROOT);
        boolean fresh = clock.getAsLong() < s.expires();
        String key = player + " " + world + " " + asked;
        Byte known = fresh ? s.cache().get(key) : null;
        if (known == null) {
            Reason r = null;
            for (Holder h : holders(s, player)) {
                r = best(h, world, asked);
                if (r != null) {
                    break;
                }
            }
            known = (byte) (r == null ? 0 : r.right().allow() ? 1 : 2);
            if (fresh) {
                if (s.cache().size() > MAX_CACHE) {
                    s.cache().clear();
                }
                s.cache().put(key, known);
            }
        }
        return known == 0 ? null : known == 1;
    }

    /** Every rule about a right, the one that decides first. */
    public List<Reason> why(UUID player, String world, String node) {
        List<Reason> out = new ArrayList<>();
        for (Holder h : holders(state, player)) {
            Reason r = best(h, world, node.toLowerCase(Locale.ROOT));
            if (r != null) {
                out.add(r);
            }
        }
        return out;
    }

    private record Holder(String rank, String name, List<Right> rights) {
    }

    private List<Holder> holders(State s, UUID player) {
        List<Holder> out = new ArrayList<>();
        Person p = s.people().get(player);
        if (p != null && !p.rights().isEmpty()) {
            out.add(new Holder("", p.name(), p.rights()));
        }
        Set<String> all = new LinkedHashSet<>();
        for (Rank r : of(s, p)) {
            collect(s, r.id(), all);
        }
        for (Rank r : s.ranks()) {
            if (all.contains(r.id())) {
                out.add(new Holder(r.id(), r.name(), r.rights()));
            }
        }
        return out;
    }

    private static void collect(State s, String id, Set<String> out) {
        Rank r = s.rank(id);
        if (r != null && out.add(id)) {
            r.parents().forEach(x -> collect(s, x, out));
        }
    }

    private Reason best(Holder h, String world, String node) {
        long now = clock.getAsLong();
        Map<String, Boolean> parents = inside.getOrDefault(node, Map.of());
        Right found = null;
        int most = -1;
        for (Right r : h.rights()) {
            if (r.until() > 0 && r.until() <= now || !r.world().isEmpty() && !r.world().equals(world)) {
                continue;
            }
            int score;
            boolean allow = r.allow();
            if (r.node().equals(node)) {
                score = 100_000;
            } else if (parents.containsKey(r.node())) {
                score = 50_000;
                allow = parents.get(r.node()) == allow;
            } else if (r.node().equals("*") || r.node().endsWith(".*") && node.startsWith(r.node().substring(0, r.node().length() - 1))) {
                score = r.node().length() * 10;
            } else {
                continue;
            }
            score = score + (r.world().isEmpty() ? 0 : 2) + (allow ? 0 : 1);
            if (score > most) {
                most = score;
                found = allow == r.allow() ? r : new Right(r.node(), allow, r.world(), r.until());
            }
        }
        return found == null ? null : new Reason(h.rank(), h.name(), found);
    }

    /** The ranks a player has right now, the highest first; everybody has the standard rank. */
    public List<Rank> of(UUID player) {
        State s = state;
        return of(s, s.people().get(player));
    }

    private List<Rank> of(State s, Person p) {
        long now = clock.getAsLong();
        Set<String> has = new LinkedHashSet<>(List.of(s.standard()));
        if (p != null) {
            p.ranks().stream().filter(m -> m.until() == 0 || m.until() > now).forEach(m -> has.add(m.rank()));
        }
        return s.ranks().stream().filter(r -> has.contains(r.id())).toList();
    }

    /** The prefix of the highest rank that has one; colours as section signs. */
    public String prefix(UUID player) {
        return of(player).stream().map(Rank::prefix).filter(x -> !x.isEmpty()).findFirst().map(ModuleText::colors).orElse("");
    }

    public String suffix(UUID player) {
        return of(player).stream().map(Rank::suffix).filter(x -> !x.isEmpty()).findFirst().map(ModuleText::colors).orElse("");
    }

    public List<Rank> all() {
        return state.ranks();
    }

    /** Null when it does not exist. {@code name}: the short name or the shown one, any case. */
    public Rank find(String name) {
        String wanted = name.trim().toLowerCase(Locale.ROOT);
        State s = state;
        Rank r = s.rank(wanted);
        return r != null ? r : s.ranks().stream().filter(x -> ModuleText.strip(x.name()).equalsIgnoreCase(wanted)).findFirst().orElse(null);
    }

    public String standard() {
        return state.standard();
    }

    List<Person> people() {
        return List.copyOf(state.people().values());
    }

    public UUID byName(String name) {
        return state.people().values().stream().filter(p -> p.name().equalsIgnoreCase(name)).map(Person::id).findFirst().orElse(null);
    }

    /** 0 is the highest rank; a big number for players without any. */
    int place(UUID player) {
        List<Rank> has = of(player);
        return has.isEmpty() ? MAX_RANKS : state.ranks().indexOf(has.get(0));
    }

    /** Whether somebody may hand out this rank: only ranks below their own highest one. */
    boolean below(UUID player, String rank) {
        Rank r = find(rank);
        return r != null && state.ranks().indexOf(r) > place(player);
    }

    /** True when some rule is only for one world, so a change of the world changes rights. */
    public boolean worlds() {
        State s = state;
        return s.ranks().stream().anyMatch(r -> r.rights().stream().anyMatch(x -> !x.world().isEmpty()))
                || s.people().values().stream().anyMatch(p -> p.rights().stream().anyMatch(x -> !x.world().isEmpty()));
    }

    /** Every name a rule uses, so a server without a list of rights can offer them. */
    Set<String> nodes() {
        Set<String> out = new java.util.TreeSet<>();
        State s = state;
        s.ranks().forEach(r -> r.rights().forEach(x -> out.add(x.node())));
        s.people().values().forEach(p -> p.rights().forEach(x -> out.add(x.node())));
        return out;
    }

    // ------------------------------------------------------------------ changing (server thread)

    /** What the plugins of the server say about rights inside other rights. */
    void inside(Map<String, Map<String, Boolean>> known) {
        if (!known.equals(inside)) {
            inside = known;
            change(state.ranks(), state.standard(), state.people());
        }
    }

    /** Counts up with every change. */
    long version() {
        return version;
    }

    /** Takes out what has run out. */
    void tick() {
        long now = clock.getAsLong();
        State s = state;
        if (now < s.expires()) {
            return;
        }
        List<Rank> ranks = s.ranks().stream().map(r -> new Rank(r.id(), r.name(), r.prefix(), r.suffix(), r.parents(), alive(r.rights(), now))).toList();
        Map<UUID, Person> people = new LinkedHashMap<>();
        s.people().forEach((id, p) -> put(people, new Person(id, p.name(), p.ranks().stream().filter(m -> m.until() == 0 || m.until() > now).toList(), alive(p.rights(), now))));
        change(ranks, s.standard(), people);
        dirty = true;
    }

    private static List<Right> alive(List<Right> rights, long now) {
        return rights.stream().filter(r -> r.until() == 0 || r.until() > now).toList();
    }

    private static void put(Map<UUID, Person> people, Person p) {
        if (p.empty()) {
            people.remove(p.id());
        } else {
            people.put(p.id(), p);
        }
    }

    private void change(List<Rank> ranks, String standard, Map<UUID, Person> people) {
        state = State.of(ranks, standard, people);
        version++;
    }

    private void edit(List<Rank> ranks, String standard, Map<UUID, Person> people) {
        change(ranks, standard, people);
        dirty = true;
    }

    /** Adds a rank at the end or replaces the one with the same id. The first rank becomes the one everybody has. */
    void save(Rank rank) {
        State s = state;
        check(rank, s);
        List<Rank> ranks = new ArrayList<>(s.ranks());
        Rank before = s.rank(rank.id());
        if (before != null) {
            ranks.set(ranks.indexOf(before), rank);
        } else {
            if (ranks.size() >= MAX_RANKS) {
                throw new Problem("Up to " + MAX_RANKS + " ranks are possible.");
            }
            // new ones go directly above the rank everybody has
            int at = s.rank(s.standard()) == null ? ranks.size() : ranks.indexOf(s.rank(s.standard()));
            ranks.add(at, rank);
        }
        edit(ranks, s.standard().isEmpty() ? rank.id() : s.standard(), s.people());
    }

    private static void check(Rank r, State s) {
        if (!ID.matcher(r.id()).matches()) {
            throw new Problem("The short name can have up to 32 letters, numbers, - and _.");
        }
        if (r.name().isBlank() || r.name().length() > 40) {
            throw new Problem("Enter a name with up to 40 characters.");
        }
        if (r.prefix().length() > 100 || r.suffix().length() > 100) {
            throw new Problem("The text before and after the name can have up to 100 characters.");
        }
        for (String p : r.parents()) {
            Set<String> above = new LinkedHashSet<>();
            collect(s, p, above);
            if (p.equals(r.id()) || above.contains(r.id())) {
                throw new Problem("Two ranks cannot build on each other.");
            }
        }
        check(r.rights());
    }

    private static void check(List<Right> rights) {
        if (rights.size() > MAX_RIGHTS) {
            throw new Problem("Up to " + MAX_RIGHTS + " rights are possible.");
        }
        for (Right r : rights) {
            int star = r.node().indexOf('*');
            if (!NODE.matcher(r.node()).matches() || star >= 0 && !r.node().equals("*") && (star != r.node().length() - 1 || !r.node().endsWith(".*"))) {
                throw new Problem("This is not the name of a right: " + ModuleExpr.shorten(r.node()));
            }
        }
    }

    void delete(String id) {
        State s = state;
        if (id.equals(s.standard())) {
            throw new Problem("Everybody has this rank. Choose another one for that first.");
        }
        List<Rank> ranks = s.ranks().stream().filter(r -> !r.id().equals(id))
                .map(r -> new Rank(r.id(), r.name(), r.prefix(), r.suffix(), r.parents().stream().filter(p -> !p.equals(id)).toList(), r.rights())).toList();
        Map<UUID, Person> people = new LinkedHashMap<>();
        s.people().values().forEach(p -> put(people, new Person(p.id(), p.name(), p.ranks().stream().filter(m -> !m.rank().equals(id)).toList(), p.rights())));
        edit(ranks, s.standard(), people);
    }

    /** The ids in the new order. */
    void order(List<String> ids) {
        State s = state;
        List<Rank> ranks = new ArrayList<>(s.ranks());
        if (new LinkedHashSet<>(ids).size() != ranks.size() || !ranks.stream().allMatch(r -> ids.contains(r.id()))) {
            throw new Problem("The ranks have changed in the meantime. Please reload the page.");
        }
        ranks.sort(java.util.Comparator.comparingInt(r -> ids.indexOf(r.id())));
        edit(ranks, s.standard(), s.people());
    }

    void standard(String id) {
        if (state.rank(id) == null) {
            throw new Problem("This rank does not exist.");
        }
        edit(state.ranks(), id, state.people());
    }

    void save(Person p) {
        check(p.rights());
        for (Member m : p.ranks()) {
            if (state.rank(m.rank()) == null) {
                throw new Problem("This rank does not exist.");
            }
        }
        Map<UUID, Person> people = new LinkedHashMap<>(state.people());
        put(people, p);
        edit(state.ranks(), state.standard(), people);
    }

    Person person(UUID id, String name) {
        Person p = state.people().get(id);
        return p == null ? new Person(id, name, List.of(), List.of()) : name.isEmpty() || name.equals(p.name()) ? p : new Person(id, name, p.ranks(), p.rights());
    }

    /**
     * Gives a rank, {@code millis} 0 for ever. A rank that runs out gets longer; one for ever stays that way.
     */
    void give(UUID id, String name, String rank, long millis) {
        Rank r = find(rank);
        if (r == null) {
            throw new Problem("the rank '" + ModuleExpr.shorten(rank) + "' does not exist");
        }
        if (r.id().equals(state.standard())) {
            return; // everybody has it
        }
        Person p = person(id, name);
        long now = clock.getAsLong();
        long until = millis <= 0 ? 0 : now + millis;
        List<Member> ranks = new ArrayList<>(p.ranks());
        for (Member m : p.ranks()) {
            if (m.rank().equals(r.id()) && (m.until() == 0 || m.until() > now)) {
                until = m.until() == 0 || millis <= 0 ? 0 : m.until() + millis;
            }
        }
        ranks.removeIf(m -> m.rank().equals(r.id()));
        ranks.add(new Member(r.id(), until));
        save(new Person(id, p.name(), List.copyOf(ranks), p.rights()));
    }

    void take(UUID id, String rank) {
        Rank r = find(rank);
        Person p = state.people().get(id);
        if (r != null && p != null) {
            save(new Person(id, p.name(), p.ranks().stream().filter(m -> !m.rank().equals(r.id())).toList(), p.rights()));
        }
    }

    /** Keeps the name of a known player up to date. */
    void name(UUID id, String name) {
        Person p = state.people().get(id);
        if (p != null && !p.name().equals(name)) {
            save(new Person(id, name, p.ranks(), p.rights()));
        }
    }

    /** What is kept about a player, or null. */
    String personal(UUID id, boolean erase) {
        Person p = state.people().get(id);
        if (p == null) {
            return null;
        }
        if (erase) {
            save(new Person(id, "", List.of(), List.of()));
        }
        return McpJson.write(json(p));
    }

    // ------------------------------------------------------------------ JSON

    static Map<String, Object> json(Right r) {
        Map<String, Object> out = McpJson.obj("node", r.node(), "allow", r.allow());
        if (!r.world().isEmpty()) {
            out.put("world", r.world());
        }
        if (r.until() > 0) {
            out.put("until", r.until());
        }
        return out;
    }

    static Map<String, Object> json(Rank r) {
        return McpJson.obj("id", r.id(), "name", r.name(), "prefix", r.prefix(), "suffix", r.suffix(), "parents", r.parents(), "rights", r.rights().stream().map(ModuleRanks::json).toList());
    }

    static Map<String, Object> json(Person p) {
        return McpJson.obj("id", p.id().toString(), "name", p.name(), "ranks", p.ranks().stream().map(m -> McpJson.obj("rank", m.rank(), "until", m.until())).toList(),
                "rights", p.rights().stream().map(ModuleRanks::json).toList());
    }

    private static String text(Map<String, Object> in, String key) {
        Object value = in.get(key);
        return value == null ? "" : String.valueOf(value);
    }

    private static long number(Map<String, Object> in, String key) {
        return in.get(key) instanceof Number n ? Math.max(0, n.longValue()) : 0;
    }

    private static List<Map<String, Object>> objects(Object list) {
        List<Map<String, Object>> out = new ArrayList<>();
        List<Object> items = McpJson.asArray(list);
        if (items != null) {
            for (Object o : items) {
                Map<String, Object> m = McpJson.asObject(o);
                if (m != null) {
                    out.add(m);
                }
            }
        }
        return out;
    }

    static List<Right> rights(Object list) {
        Map<String, Right> out = new LinkedHashMap<>(); // one rule for each right and world
        for (Map<String, Object> r : objects(list)) {
            String node = text(r, "node").trim().toLowerCase(Locale.ROOT);
            out.put(node + " " + text(r, "world"), new Right(node, !Boolean.FALSE.equals(r.get("allow")), text(r, "world").trim(), number(r, "until")));
        }
        return List.copyOf(out.values());
    }

    static Rank rank(Map<String, Object> in) {
        List<String> parents = new ArrayList<>();
        List<Object> given = McpJson.asArray(in.get("parents"));
        if (given != null) {
            given.forEach(p -> parents.add(String.valueOf(p)));
        }
        return new Rank(text(in, "id"), text(in, "name").trim(), text(in, "prefix"), text(in, "suffix"), List.copyOf(new LinkedHashSet<>(parents)), rights(in.get("rights")));
    }

    static Person person(Map<String, Object> in) {
        Map<String, Member> ranks = new LinkedHashMap<>();
        objects(in.get("ranks")).forEach(m -> ranks.put(text(m, "rank"), new Member(text(m, "rank"), number(m, "until"))));
        return new Person(UUID.fromString(text(in, "id")), text(in, "name"), List.copyOf(ranks.values()), rights(in.get("rights")));
    }

    private void read(Map<String, Object> all) {
        List<Rank> ranks = objects(all.get("ranks")).stream().map(ModuleRanks::rank).toList();
        Map<UUID, Person> people = new LinkedHashMap<>();
        objects(all.get("people")).stream().map(ModuleRanks::person).forEach(p -> people.put(p.id(), p));
        change(ranks, text(all, "standard"), people);
    }

    void write(Consumer<String> warn) {
        if (!dirty || file == null) {
            return;
        }
        State s = state;
        try {
            ModuleData.write(file, McpJson.write(McpJson.obj("standard", s.standard(), "ranks", s.ranks().stream().map(ModuleRanks::json).toList(),
                    "people", s.people().values().stream().map(ModuleRanks::json).toList())));
            dirty = false;
        } catch (IOException ex) {
            warn.accept("The ranks could not be saved: " + ex.getMessage());
        }
    }

    // ------------------------------------------------------------------ LuckPerms

    /** Ranks to start with; ranks that are there already stay as they are. */
    void starter() {
        List<Right> team = java.util.stream.Stream.of("minecraft.command.kick", "minecraft.command.ban", "minecraft.command.pardon", "minecraft.command.banlist", "minecraft.command.teleport", "minecraft.command.tp")
                .map(n -> new Right(n, true, "", 0)).toList();
        List<Right> admin = java.util.stream.Stream.of("minecraft.command.*", "dash.module.*").map(n -> new Right(n, true, "", 0)).toList();
        List<Rank> out = new ArrayList<>(state.ranks());
        for (Rank r : List.of(new Rank("owner", "Owner", "&4&lOwner &c", "", List.of("admin"), List.of(new Right("*", true, "", 0))), new Rank("admin", "Admin", "&cAdmin &7", "", List.of("moderator"), admin),
                new Rank("moderator", "Moderator", "&9Mod &7", "", List.of("vip"), team), new Rank("vip", "VIP", "&6VIP &e", "", List.of("player"), List.of()), new Rank("player", "Player", "&7", "", List.of(), List.of()))) {
            if (state.rank(r.id()) == null) {
                out.add(r);
            }
        }
        if (out.size() > MAX_RANKS) {
            throw new Problem("Up to " + MAX_RANKS + " ranks are possible.");
        }
        edit(List.copyOf(out), state.standard().isEmpty() ? "player" : state.standard(), new LinkedHashMap<>(state.people()));
    }

    /** What an import did: rules that have no match here are counted, not silently lost. */
    public record Imported(int ranks, int people, int skipped) {
    }

    /**
     * Takes over the file of {@code /lp export}, whole or in parts ("groups" and "users"). Ranks and players that exist already are replaced.
     */
    Imported luckPerms(Map<String, Object> file) {
        int[] skipped = new int[1];
        State s = state;
        Map<String, Rank> ranks = new LinkedHashMap<>();
        s.ranks().forEach(r -> ranks.put(r.id(), r));
        Map<String, Double> weight = new LinkedHashMap<>();
        Map<String, Object> groups = McpJson.asObject(file.get("groups"));
        if (groups != null) {
            groups.forEach((key, value) -> {
                String id = id(key);
                Nodes n = new Nodes(McpJson.asObject(value), skipped);
                weight.put(id, n.weight);
                List<String> parents = n.groups.stream().map(Member::rank).filter(p -> !p.equals(id)).toList();
                ranks.put(id, new Rank(id, n.name.isEmpty() ? key.substring(0, 1).toUpperCase(Locale.ROOT) + key.substring(1) : n.name, n.prefix, n.suffix, parents, List.copyOf(n.rights.values())));
            });
        }
        List<Rank> sorted = new ArrayList<>(ranks.values());
        if (!weight.isEmpty()) {
            // heavier groups are higher; without a weight the ones that build on others come first
            sorted.sort((a, b) -> Double.compare(rate(b, weight, ranks), rate(a, weight, ranks)));
        }
        String standard = weight.containsKey("default") ? "default" : s.standard();
        Map<UUID, Person> people = new LinkedHashMap<>(s.people());
        int moved = 0;
        Map<String, Object> users = McpJson.asObject(file.get("users"));
        if (users != null) {
            for (Map.Entry<String, Object> u : users.entrySet()) {
                Map<String, Object> user = McpJson.asObject(u.getValue());
                UUID id;
                try {
                    id = UUID.fromString(u.getKey());
                } catch (IllegalArgumentException ex) {
                    skipped[0]++;
                    continue;
                }
                Nodes n = new Nodes(user, skipped);
                List<Member> has = n.groups.stream().filter(m -> ranks.containsKey(m.rank()) && !m.rank().equals(standard)).toList();
                Person p = new Person(id, text(user, "username"), has, List.copyOf(n.rights.values()));
                if (!p.empty()) {
                    check(p.rights());
                    moved++;
                }
                put(people, p);
            }
        }
        if (sorted.size() > MAX_RANKS) {
            throw new Problem("Up to " + MAX_RANKS + " ranks are possible.");
        }
        List<Rank> clean = sorted.stream().map(r -> new Rank(r.id(), r.name(), r.prefix(), r.suffix(), r.parents().stream().filter(ranks::containsKey).toList(), r.rights())).toList();
        clean.forEach(r -> check(r.rights()));
        edit(clean, standard, people);
        return new Imported(weight.size(), moved, skipped[0]);
    }

    private static double rate(Rank r, Map<String, Double> weight, Map<String, Rank> all) {
        double w = weight.getOrDefault(r.id(), 0.0);
        return w != 0 ? w * 1000 : r.id().equals("default") ? -1 : depth(r, all, 0);
    }

    private static int depth(Rank r, Map<String, Rank> all, int deep) {
        return deep > 20 ? 20 : r.parents().stream().map(all::get).filter(java.util.Objects::nonNull).mapToInt(p -> 1 + depth(p, all, deep + 1)).max().orElse(0);
    }

    private static String id(String name) {
        String id = name.toLowerCase(Locale.ROOT).replaceAll("[^a-z0-9_-]", "-");
        return id.length() > 32 ? id.substring(0, 32) : id;
    }

    /** The entries of a group or user in the file of LuckPerms. */
    private static final class Nodes {
        final List<Member> groups = new ArrayList<>();
        final Map<String, Right> rights = new LinkedHashMap<>();
        double weight;
        String name = "";
        String prefix = "";
        String suffix = "";
        private double prefixes = -Double.MAX_VALUE;
        private double suffixes = -Double.MAX_VALUE;

        Nodes(Map<String, Object> holder, int[] skipped) {
            for (Map<String, Object> n : objects(holder == null ? null : holder.get("nodes"))) {
                String key = text(n, "key").isEmpty() ? text(n, "permission") : text(n, "key");
                String low = key.toLowerCase(Locale.ROOT);
                boolean value = !Boolean.FALSE.equals(n.get("value"));
                long until = number(n, "expiry") * 1000;
                String world = "";
                boolean fits = !key.isBlank();
                Map<String, Object> context = McpJson.asObject(n.get("context"));
                if (context != null) {
                    for (Map.Entry<String, Object> c : context.entrySet()) {
                        List<Object> many = McpJson.asArray(c.getValue());
                        Object one = many == null ? c.getValue() : many.size() == 1 ? many.get(0) : null;
                        if (c.getKey().equals("world") && one != null) {
                            world = String.valueOf(one);
                        } else if (one == null || !String.valueOf(one).equals("global")) {
                            fits = false; // rules for other servers or special situations
                        }
                    }
                }
                String[] parts = key.split("(?<!\\\\)\\.", 3);
                boolean shown = parts.length == 3 && (low.startsWith("prefix.") || low.startsWith("suffix.")) && parts[1].matches("-?\\d+");
                if (!fits || low.startsWith("meta.") || low.startsWith("r=") || shown && (!world.isEmpty() || !value)) {
                    skipped[0]++;
                } else if (low.startsWith("group.") && value && world.isEmpty()) {
                    groups.add(new Member(id(key.substring(6)), until));
                } else if (low.startsWith("weight.") && low.substring(7).matches("-?\\d{1,9}")) {
                    weight = Math.max(weight, Double.parseDouble(low.substring(7)));
                } else if (low.startsWith("displayname.")) {
                    name = plain(key.substring(12));
                } else if (shown) {
                    double priority = Double.parseDouble(parts[1]);
                    if (low.startsWith("prefix.") && priority > prefixes) {
                        prefixes = priority;
                        prefix = plain(parts[2]);
                    } else if (low.startsWith("suffix.") && priority > suffixes) {
                        suffixes = priority;
                        suffix = plain(parts[2]);
                    }
                } else if (low.startsWith("group.") || !NODE.matcher(low).matches() || low.contains("*") && !low.equals("*") && low.indexOf('*') != low.length() - 1 || low.endsWith("*") && !low.equals("*") && !low.endsWith(".*")) {
                    skipped[0]++;
                } else {
                    rights.put(low + " " + world, new Right(low, value, world, until));
                }
            }
        }

        private static String plain(String text) {
            String out = text.replaceAll("\\\\(.)", "$1").replaceAll("[\\p{Cntrl}]", "");
            return out.length() > 100 ? out.substring(0, 100) : out;
        }
    }
}
