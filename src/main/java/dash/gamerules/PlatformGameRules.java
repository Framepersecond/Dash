package dash.gamerules;

import org.bukkit.Bukkit;
import org.bukkit.GameRule;
import org.bukkit.World;

import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;

/**
 * Paper/Bukkit gamerules. Every world has its own set. The rules are discovered at runtime so the plugin follows the
 * server version: the game rule registry where the API has one (Paper 1.21.x+/26.x, keys like {@code keep_inventory}),
 * else {@code GameRule.values()}, else the names the world reports. Methods of {@link GameRule} are called through
 * reflection on the API type, because newer APIs changed the class into a registry-backed interface.
 */
public final class PlatformGameRules implements GameRuleAccess {
    private static final PlatformGameRules INSTANCE = new PlatformGameRules();

    public static GameRuleAccess get() {
        return dash.pumpkin.Pumpkin.active() ? PumpkinGameRules.INSTANCE : INSTANCE;
    }

    private PlatformGameRules() {
    }

    @Override
    public List<String> worlds() {
        List<String> names = new ArrayList<>();
        for (World world : dash.Worlds.all()) {
            names.add(dash.Worlds.name(world));
        }
        return names;
    }

    @Override
    public boolean perWorld() {
        return true;
    }

    @Override
    public List<Rule> rules(String worldName) {
        List<World> worlds = dash.Worlds.all();
        if (worlds.isEmpty()) {
            return List.of();
        }
        boolean all = worldName == null || ALL_WORLDS.equals(worldName);
        World world = all ? worlds.get(0) : dash.Worlds.get(worldName);
        if (world == null) {
            world = worlds.get(0);
            all = true;
        }
        List<Rule> rules = new ArrayList<>();
        for (Map.Entry<String, GameRule<?>> entry : discover(world).entrySet()) {
            Rule rule = read(world, entry.getKey(), entry.getValue());
            if (rule == null) {
                continue;
            }
            if (all && worlds.size() > 1) {
                boolean differs = false;
                Object first = world.getGameRuleValue(entry.getValue());
                for (World other : worlds) {
                    if (!Objects.equals(first, other.getGameRuleValue(entry.getValue()))) {
                        differs = true;
                        break;
                    }
                }
                rule = rule.withDiffers(differs);
            }
            rules.add(rule);
        }
        return rules;
    }

    @Override
    @SuppressWarnings({"unchecked", "rawtypes"})
    public String apply(String worldName, String key, String value) {
        List<World> targets = new ArrayList<>();
        if (ALL_WORLDS.equals(worldName)) {
            targets.addAll(dash.Worlds.all());
        } else {
            World world = dash.Worlds.get(worldName);
            if (world != null) {
                targets.add(world);
            }
        }
        if (targets.isEmpty()) {
            return "Unknown world.";
        }
        GameRule<?> rule = discover(targets.get(0)).get(key);
        if (rule == null) {
            return "Unknown gamerule.";
        }
        Class<?> type = typeOf(rule);
        Object parsed;
        if (type == Boolean.class) {
            parsed = Boolean.parseBoolean(value);
        } else if (type == Integer.class) {
            parsed = Integer.parseInt(value);
        } else {
            return "This gamerule cannot be changed here.";
        }
        for (World world : targets) {
            if (!world.setGameRule((GameRule) rule, parsed)) {
                return "The server refused the value.";
            }
        }
        return null;
    }

    // ------------------------------------------------------------------ discovery

    /** Key (as the server names it) to rule, in the order the API lists them. */
    private static Map<String, GameRule<?>> discover(World world) {
        Map<String, GameRule<?>> out = new LinkedHashMap<>();
        for (Object candidate : candidates(world)) {
            if (candidate instanceof GameRule<?> rule) {
                String key = keyOf(rule);
                if (!key.isEmpty()) {
                    out.putIfAbsent(key, rule);
                }
            }
        }
        return out;
    }

    private static List<Object> candidates(World world) {
        List<Object> out = new ArrayList<>();
        try {
            Field field = org.bukkit.Registry.class.getField("GAME_RULE");
            Object registry = field.get(null);
            if (registry instanceof Iterable<?> iterable) {
                for (Object rule : iterable) {
                    out.add(rule);
                }
            }
        } catch (ReflectiveOperationException | RuntimeException | LinkageError ignored) {
            // Older API without a game rule registry.
        }
        if (!out.isEmpty()) {
            return out;
        }
        try {
            Method values = GameRule.class.getMethod("values");
            Object array = values.invoke(null);
            if (array instanceof Object[] rules) {
                out.addAll(List.of(rules));
            }
        } catch (ReflectiveOperationException | RuntimeException | LinkageError ignored) {
            // values() removed.
        }
        if (!out.isEmpty()) {
            return out;
        }
        try {
            for (String name : world.getGameRules()) {
                Object rule = GameRule.class.getMethod("getByName", String.class).invoke(null, name);
                if (rule != null) {
                    out.add(rule);
                }
            }
        } catch (ReflectiveOperationException | RuntimeException | LinkageError ignored) {
            // nothing else to try
        }
        return out;
    }

    private static String keyOf(GameRule<?> rule) {
        Object key = call(rule, "getKey");
        if (key != null) {
            String text = String.valueOf(key);
            return text.startsWith("minecraft:") ? text.substring("minecraft:".length()) : text;
        }
        Object name = call(rule, "getName");
        return name == null ? "" : String.valueOf(name);
    }

    private static Class<?> typeOf(GameRule<?> rule) {
        Object type = call(rule, "getType");
        return type instanceof Class<?> c ? c : null;
    }

    private static Object call(GameRule<?> rule, String method) {
        try {
            return GameRule.class.getMethod(method).invoke(rule);
        } catch (ReflectiveOperationException | RuntimeException | LinkageError ex) {
            return null;
        }
    }

    private static Rule read(World world, String key, GameRule<?> rule) {
        Class<?> type = typeOf(rule);
        Object value;
        Object defaultValue;
        try {
            value = world.getGameRuleValue(rule);
            defaultValue = world.getGameRuleDefault(rule);
        } catch (RuntimeException ex) {
            return null;
        }
        if (type == Boolean.class || value instanceof Boolean) {
            return Rule.bool(key, Boolean.TRUE.equals(value), defaultValue instanceof Boolean b ? b : null, "");
        }
        if (type == Integer.class || value instanceof Integer) {
            int current = value instanceof Number n ? n.intValue() : 0;
            return Rule.integer(key, current, defaultValue instanceof Number n ? n.intValue() : null, "",
                    Integer.MIN_VALUE, Integer.MAX_VALUE);
        }
        return null;
    }

    /** For log lines. */
    @Override
    public String toString() {
        return "PlatformGameRules[paper " + Bukkit.getBukkitVersion().toLowerCase(Locale.ROOT) + "]";
    }
}
