package dash;

import dash.modules.ModulePlatform;
import dash.modules.ModuleRanks;
import net.kyori.adventure.text.format.NamedTextColor;
import net.kyori.adventure.text.format.TextColor;
import org.bukkit.Bukkit;
import org.bukkit.ChatColor;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.player.PlayerChangedWorldEvent;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.permissions.PermissibleBase;
import org.bukkit.permissions.Permission;
import org.bukkit.permissions.PermissionAttachment;
import org.bukkit.permissions.PermissionDefault;
import org.bukkit.plugin.Plugin;
import org.bukkit.plugin.java.JavaPlugin;
import org.bukkit.scoreboard.Scoreboard;
import org.bukkit.scoreboard.Team;

import java.lang.reflect.Field;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/** The ranks of Dash on Paper and Spigot: every plugin that asks for a right gets the answer of the ranks, and names carry their prefix. */
final class PaperRanks implements Listener {
    /** Tools that answer for rights themselves; two of them at once would fight. */
    private static final List<String> OTHERS = List.of("LuckPerms", "PermissionsEx", "GroupManager", "UltraPermissions", "zPermissions", "PowerRanks");
    private static final String TEAM = "dash";

    private final JavaPlugin plugin;
    private final ModulePlatform.Listener engine;
    private final java.util.function.Supplier<Collection<Scoreboard>> boards;
    private final Map<UUID, Map<String, Object>> tags = new HashMap<>();
    /** player → the other name above the head, or null */
    java.util.function.Function<UUID, String> names = id -> null;
    private Field perm;
    private Field attachments;
    private boolean warned;

    PaperRanks(JavaPlugin plugin, ModulePlatform.Listener engine, java.util.function.Supplier<Collection<Scoreboard>> boards) {
        this.plugin = plugin;
        this.engine = engine;
        this.boards = boards;
        clear(Bukkit.getScoreboardManager().getMainScoreboard()); // after a crash
    }

    void stop() {
        for (Player p : Bukkit.getOnlinePlayers()) {
            release(p);
        }
        clear(Bukkit.getScoreboardManager().getMainScoreboard());
    }

    /** Another permission tool that is running, or null. */
    static String other() {
        return OTHERS.stream().filter(n -> Bukkit.getPluginManager().isPluginEnabled(n)).findFirst().orElse(null);
    }

    // ------------------------------------------------------------------ rights

    /** Asks the ranks first and then does what the server always did. */
    private static final class Ranked extends PermissibleBase {
        private final Player player;
        private final ModulePlatform.Listener engine;

        private Ranked(Player player, ModulePlatform.Listener engine) {
            super(player);
            this.player = player;
            this.engine = engine;
        }

        private Boolean ask(String node) {
            org.bukkit.World w = player == null || engine == null ? null : player.getWorld(); // null: still in the constructor above
            return w == null ? null : engine.right(player.getUniqueId(), w.getName(), node);
        }

        @Override
        public boolean isPermissionSet(String name) {
            return ask(name) != null || super.isPermissionSet(name);
        }

        @Override
        public boolean isPermissionSet(Permission p) {
            return ask(p.getName()) != null || super.isPermissionSet(p);
        }

        @Override
        public boolean hasPermission(String name) {
            Boolean set = ask(name);
            return set != null ? set : super.hasPermission(name);
        }

        @Override
        public boolean hasPermission(Permission p) {
            Boolean set = ask(p.getName());
            return set != null ? set : super.hasPermission(p);
        }
    }

    private void fields(Player p) throws ReflectiveOperationException {
        for (Class<?> c = p.getClass(); perm == null && c != null; c = c.getSuperclass()) {
            for (Field f : c.getDeclaredFields()) {
                if (f.getType() == PermissibleBase.class) {
                    f.setAccessible(true);
                    perm = f;
                }
            }
        }
        if (perm == null) {
            throw new NoSuchFieldException("perm");
        }
        if (attachments == null) {
            attachments = PermissibleBase.class.getDeclaredField("attachments");
            attachments.setAccessible(true);
        }
    }

    private void swap(Player p, boolean ranked) {
        try {
            fields(p);
            PermissibleBase now = (PermissibleBase) perm.get(p);
            if (now.getClass() != (ranked ? PermissibleBase.class : Ranked.class)) {
                return; // already done, or it belongs to another plugin
            }
            PermissibleBase next = ranked ? new Ranked(p, engine) : new PermissibleBase(p);
            @SuppressWarnings("unchecked")
            List<PermissionAttachment> to = (List<PermissionAttachment>) attachments.get(next);
            to.addAll((List<PermissionAttachment>) attachments.get(now)); // what other plugins gave
            now.clearPermissions();
            perm.set(p, next);
            next.recalculatePermissions();
        } catch (ReflectiveOperationException | RuntimeException ex) {
            if (!warned) {
                warned = true;
                plugin.getLogger().warning("The ranks of Dash only work for Dash itself on this server: " + ex);
            }
        }
    }

    private void release(Player p) {
        swap(p, false);
    }

    /** The ranks were changed or switched on or off. */
    void refresh() {
        boolean on = other() == null;
        for (Player p : Bukkit.getOnlinePlayers()) {
            swap(p, on);
        }
    }

    @EventHandler(priority = EventPriority.LOWEST)
    public void onJoin(PlayerJoinEvent e) {
        if (other() == null) {
            swap(e.getPlayer(), true);
            if (engine.ranks() != null) {
                e.getPlayer().updateCommands();
            }
        }
    }

    @EventHandler
    public void onWorld(PlayerChangedWorldEvent e) {
        ModuleRanks ranks = engine.ranks();
        if (ranks != null && ranks.worlds()) {
            e.getPlayer().updateCommands();
        }
    }

    static List<ModulePlatform.Known> known() {
        Map<String, String> owner = new HashMap<>();
        Map<String, ModulePlatform.Known> out = new java.util.TreeMap<>();
        for (Plugin p : Bukkit.getPluginManager().getPlugins()) {
            p.getDescription().getPermissions().forEach(x -> owner.put(x.getName().toLowerCase(Locale.ROOT), p.getName()));
            p.getDescription().getCommands().forEach((name, about) -> {
                if (about.get("permission") instanceof String right && !right.isBlank() && !right.contains(";")) {
                    String node = right.toLowerCase(Locale.ROOT);
                    owner.putIfAbsent(node, p.getName());
                    out.put(node, new ModulePlatform.Known(node, "/" + name, p.getName(), "team"));
                }
            });
        }
        for (Permission p : Bukkit.getPluginManager().getPermissions()) {
            String node = p.getName().toLowerCase(Locale.ROOT);
            int dot = node.indexOf('.');
            String by = owner.getOrDefault(node, dot < 0 ? node : node.substring(0, dot));
            for (Plugin x : Bukkit.getPluginManager().getPlugins()) {
                by = by.equalsIgnoreCase(x.getName()) ? x.getName() : by;
            }
            String who = p.getDefault() == PermissionDefault.TRUE || p.getDefault() == PermissionDefault.NOT_OP ? "everyone" : p.getDefault() == PermissionDefault.OP ? "team" : "nobody";
            out.put(node, new ModulePlatform.Known(node, p.getDescription() == null ? "" : p.getDescription(), by.equals("minecraft") || by.equals("bukkit") ? "Minecraft" : by, who));
        }
        return new ArrayList<>(out.values());
    }

    static Map<String, Map<String, Boolean>> inside() {
        Map<String, Map<String, Boolean>> out = new HashMap<>();
        for (Permission p : Bukkit.getPluginManager().getPermissions()) {
            children(p.getName().toLowerCase(Locale.ROOT), p, true, out, new LinkedHashSet<>());
        }
        return out;
    }

    private static void children(String top, Permission p, boolean value, Map<String, Map<String, Boolean>> out, Set<String> seen) {
        p.getChildren().forEach((name, on) -> {
            String node = name.toLowerCase(Locale.ROOT);
            if (!node.equals(top) && seen.add(node)) {
                out.computeIfAbsent(node, k -> new HashMap<>()).put(top, on == value);
                Permission child = Bukkit.getPluginManager().getPermission(name);
                if (child != null) {
                    children(top, child, on == value, out, seen);
                }
            }
        });
    }

    // ------------------------------------------------------------------ around the name

    void tag(Player p, Map<String, Object> v) {
        if (v.containsKey("reset")) {
            tags.remove(p.getUniqueId());
        } else {
            tags.put(p.getUniqueId(), new LinkedHashMap<>(v));
        }
        for (Scoreboard b : all()) {
            show(b, p.getName(), p.getUniqueId());
        }
    }

    private List<Scoreboard> all() {
        List<Scoreboard> out = new ArrayList<>(boards.get());
        out.add(Bukkit.getScoreboardManager().getMainScoreboard());
        return out;
    }

    private void show(Scoreboard board, String name, UUID id) {
        Map<String, Object> v = tags.get(id);
        String mark = "_" + id.toString().substring(0, 8);
        int order = v == null ? 0 : (int) Math.max(0, Math.min(999, ((Number) v.get("order")).doubleValue()));
        String wanted = v == null ? "" : TEAM + String.format(Locale.ROOT, "%03d", order) + mark;
        Team now = board.getEntryTeam(name);
        if (now != null && !now.getName().startsWith(TEAM)) {
            return; // the server or another plugin put this player into a team
        }
        if (now != null && !now.getName().equals(wanted)) {
            now.unregister();
        }
        if (v == null) {
            return;
        }
        Team t = board.getTeam(wanted);
        if (t == null) {
            t = board.registerNewTeam(wanted);
        }
        String prefix = String.valueOf(v.get("prefix"));
        String suffix = String.valueOf(v.get("suffix"));
        if (Compat.PAPER) {
            t.prefix(PaperModulePlatform.component(prefix));
            t.suffix(PaperModulePlatform.component(suffix));
            t.color(color(prefix));
        } else {
            t.setPrefix(prefix);
            t.setSuffix(suffix);
            t.setColor(ChatColor.valueOf(color(prefix).toString().toUpperCase(Locale.ROOT)));
        }
        if (!t.hasEntry(name)) {
            t.addEntry(name);
        }
        String other = names.apply(id);
        if (other != null && !t.hasEntry(other)) {
            t.addEntry(other); // players who see this name look for it here
        }
    }

    /** The name others see above the head has changed; null is the real one. */
    void renamed(Player p, String before, String now) {
        for (Scoreboard b : all()) {
            Team t = b.getEntryTeam(p.getName());
            if (t != null && t.getName().startsWith(TEAM)) {
                if (before != null && !before.equals(p.getName())) {
                    t.removeEntry(before);
                }
                if (now != null) {
                    t.addEntry(now);
                }
            }
        }
    }

    /** The colour the name gets: the last one of the text before it. */
    private static NamedTextColor color(String prefix) {
        NamedTextColor out = NamedTextColor.WHITE;
        for (int i = 0; i + 1 < prefix.length(); i++) {
            if (prefix.charAt(i) != '§') {
                continue;
            }
            char c = Character.toLowerCase(prefix.charAt(i + 1));
            if (c == 'x' && i + 14 <= prefix.length()) {
                TextColor exact = TextColor.fromHexString("#" + prefix.substring(i + 2, i + 14).replace("§", ""));
                out = exact == null ? out : NamedTextColor.nearestTo(exact);
                i += 13;
            } else if (Character.digit(c, 16) >= 0) {
                ChatColor known = ChatColor.getByChar(c);
                NamedTextColor named = known == null ? null : NamedTextColor.NAMES.value(known.name().toLowerCase(Locale.ROOT));
                out = named == null ? out : named;
            } else if (c == 'r') {
                out = NamedTextColor.WHITE;
            }
        }
        return out;
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onQuit(PlayerQuitEvent e) {
        if (tags.containsKey(e.getPlayer().getUniqueId())) {
            tag(e.getPlayer(), Map.of("reset", ""));
        }
    }

    private static void clear(Scoreboard board) {
        for (Team t : new ArrayList<>(board.getTeams())) {
            if (t.getName().matches(TEAM + "\\d{3}_[0-9a-f]{8}")) {
                t.unregister();
            }
        }
    }
}
