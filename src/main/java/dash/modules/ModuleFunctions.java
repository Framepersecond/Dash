package dash.modules;

import dash.modules.ModuleExpr.Problem;

import java.time.Instant;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.ThreadLocalRandom;

/** The functions of the module formulas. The ones marked "server" are answered by the running module. */
final class ModuleFunctions {
    /** name, fewest values, most values, "server" when it needs the server. */
    private static final Map<String, Object[]> ALL = new java.util.LinkedHashMap<>();

    static {
        for (String line : """
                count 1 1|has 2 2|keys 1 1|values 1 1|first 1 1|last 1 1|join 1 2|split 2 2|lower 1 1|upper 1 1|trim 1 1|contains 2 2
                starts 2 2|ends 2 2|replace 3 3|slice 2 3|round 1 2|floor 1 1|min 2 2|max 2 2|abs 1 1|number 1 1|text 1 1|random 2 2
                where 2 3|sort 2 2|entries 1 1|nested 2 2|pick 1 1|color 1 1|plain 1 1|time 1 1|now 0 0|date 1 2|either 2 2|id 1 1|top 3 3|distance 2 2|plus 2 2|place 4 4
                ceil 1 1|sqrt 1 1|power 2 2|sin 1 1|cos 1 1|range 2 2|reverse 1 1|shuffle 1 1|sum 1 2|average 1 2|find 2 2|without 2 2|unique 1 1|part 3 3|map 0 40|luck 2 2
                title 1 1|times 2 2|bar 3 3|commas 1 1|short 1 1|isnumber 1 1|area 2 2|around 2 2|inside 2 2|offset 4 4|ahead 2 2|center 1 1
                block 1 1 server|biome 1 1 server|surface 1 1 server|mobs 2 3 server|near 2 2 server|carries 2 2 server
                online 0 0 server|player 1 1 server|can 2 2 server|dataof 1 1 server|sessionof 1 1 server|inventory 1 1 server|money 1 1 server|price 1 1 server|richest 1 1 server|command 1 1 server
                known 1 1 server|ranks 0 0 server|hasrank 2 2 server|mayrank 2 2 server
                """.split("[|\\n]")) {
            String[] p = line.trim().split(" ");
            if (p.length > 2) {
                ALL.put(p[0], new Object[]{Integer.parseInt(p[1]), Integer.parseInt(p[2]), p.length > 3});
            }
        }
    }

    private ModuleFunctions() {
    }

    static java.util.Set<String> names() {
        return ALL.keySet();
    }

    static int[] arity(String name) {
        Object[] f = ALL.get(name);
        return f == null ? null : new int[]{(int) f[0], (int) f[1]};
    }

    static boolean isPure(String name) {
        return !(boolean) ALL.get(name)[2];
    }

    static Object call(String name, List<Object> a) {
        Object x = a.isEmpty() ? null : a.get(0);
        Object y = a.size() > 1 ? a.get(1) : null;
        return switch (name) {
            case "count" -> (double) (x instanceof Collection<?> c ? c.size() : x instanceof Map<?, ?> m ? m.size() : ModuleExpr.text(x).length());
            case "has" -> x instanceof Collection<?> c ? c.stream().anyMatch(i -> ModuleExpr.same(i, y)) : x instanceof Map<?, ?> m && m.containsKey(ModuleExpr.text(y));
            case "keys" -> x instanceof Map<?, ?> m ? new ArrayList<Object>(m.keySet()) : new ArrayList<>();
            case "values" -> x instanceof Map<?, ?> m ? new ArrayList<Object>(m.values()) : new ArrayList<>();
            case "first" -> x instanceof List<?> l && !l.isEmpty() ? l.get(0) : null;
            case "last" -> x instanceof List<?> l && !l.isEmpty() ? l.get(l.size() - 1) : null;
            case "join" -> join(x, a.size() > 1 ? ModuleExpr.text(y) : ", ");
            case "split" -> split(ModuleExpr.text(x), ModuleExpr.text(y));
            case "lower" -> ModuleExpr.text(x).toLowerCase(Locale.ROOT);
            case "upper" -> ModuleExpr.text(x).toUpperCase(Locale.ROOT);
            case "trim" -> ModuleExpr.text(x).trim();
            case "contains" -> ModuleExpr.text(x).toLowerCase(Locale.ROOT).contains(ModuleExpr.text(y).toLowerCase(Locale.ROOT));
            case "starts" -> ModuleExpr.text(x).startsWith(ModuleExpr.text(y));
            case "ends" -> ModuleExpr.text(x).endsWith(ModuleExpr.text(y));
            case "replace" -> replace(ModuleExpr.text(x), ModuleExpr.text(y), ModuleExpr.text(a.get(2)));
            case "slice" -> slice(ModuleExpr.text(x), (int) ModuleExpr.number(y), a.size() > 2 ? (int) ModuleExpr.number(a.get(2)) : Integer.MAX_VALUE);
            case "round" -> {
                double f = Math.pow(10, Math.max(0, Math.min(6, ModuleExpr.number(y))));
                yield Math.round(ModuleExpr.number(x) * f) / f;
            }
            case "floor" -> Math.floor(ModuleExpr.number(x));
            case "min" -> Math.min(ModuleExpr.number(x), ModuleExpr.number(y));
            case "max" -> Math.max(ModuleExpr.number(x), ModuleExpr.number(y));
            case "abs" -> Math.abs(ModuleExpr.number(x));
            case "number" -> ModuleExpr.number(x);
            case "text" -> ModuleExpr.text(x);
            case "random" -> {
                long from = (long) ModuleExpr.number(x);
                long to = (long) ModuleExpr.number(y);
                yield (double) ThreadLocalRandom.current().nextLong(Math.min(from, to), Math.max(from, to) + 1);
            }
            case "where" -> {
                List<Object> out = new ArrayList<>();
                for (Object item : items(x)) {
                    Object value = deep(item, ModuleExpr.text(y));
                    if (a.size() > 2 ? ModuleExpr.same(value, a.get(2)) : ModuleExpr.truthy(value)) {
                        out.add(item);
                    }
                }
                yield out;
            }
            case "sort" -> {
                List<Object> out = new ArrayList<>(items(x));
                out.sort(java.util.Comparator.comparing(i -> ModuleExpr.text(deep(i, ModuleExpr.text(y))), String.CASE_INSENSITIVE_ORDER));
                yield out;
            }
            case "entries" -> {
                List<Object> out = new ArrayList<>();
                if (x instanceof Map<?, ?> m) {
                    m.forEach((k, v) -> out.add(ModuleRun.map("key", k, "value", v)));
                }
                yield out;
            }
            case "nested" -> {
                List<Object> out = new ArrayList<>();
                for (Object item : items(x)) {
                    if (deep(item, ModuleExpr.text(y)) instanceof Map<?, ?> m) {
                        m.forEach((k, v) -> out.add(ModuleRun.map("owner", item, "key", k, "value", v)));
                    }
                }
                yield out;
            }
            case "pick" -> x instanceof List<?> l && !l.isEmpty() ? l.get(ThreadLocalRandom.current().nextInt(l.size())) : null;
            case "color" -> ModuleText.colors(ModuleExpr.text(x));
            case "plain" -> ModuleText.strip(ModuleExpr.text(x));
            case "time" -> time(ModuleExpr.number(x));
            case "now" -> (double) (System.currentTimeMillis() / 1000);
            case "date" -> date(ModuleExpr.number(x), a.size() > 1 ? ModuleExpr.text(y) : "yyyy-MM-dd HH:mm");
            case "either" -> ModuleExpr.truthy(x) ? x : y;
            case "id" -> id(ModuleExpr.text(x));
            case "top" -> top(x, ModuleExpr.text(y), (int) ModuleExpr.number(a.get(2)));
            case "distance" -> distance(x, y);
            case "plus" -> plus(x, y);
            case "ceil" -> Math.ceil(ModuleExpr.number(x));
            case "sqrt" -> Math.sqrt(Math.max(0, ModuleExpr.number(x)));
            case "power" -> {
                double p = Math.pow(ModuleExpr.number(x), ModuleExpr.number(y));
                if (Double.isNaN(p) || Double.isInfinite(p)) {
                    throw new Problem("the number is too large");
                }
                yield p;
            }
            case "sin" -> Math.round(Math.sin(Math.toRadians(ModuleExpr.number(x))) * 1e9) / 1e9;
            case "cos" -> Math.round(Math.cos(Math.toRadians(ModuleExpr.number(x))) * 1e9) / 1e9;
            case "range" -> {
                long from = (long) ModuleExpr.number(x);
                long to = (long) ModuleExpr.number(y);
                if (Math.abs(to - from) >= 1000) {
                    throw new Problem("a list has more than 1000 values");
                }
                List<Object> out = new ArrayList<>();
                for (long i = from; from <= to ? i <= to : i >= to; i += from <= to ? 1 : -1) {
                    out.add((double) i);
                }
                yield out;
            }
            case "reverse" -> {
                List<Object> out = new ArrayList<>(items(x));
                java.util.Collections.reverse(out);
                yield out;
            }
            case "shuffle" -> {
                List<Object> out = new ArrayList<>(items(x));
                java.util.Collections.shuffle(out, ThreadLocalRandom.current());
                yield out;
            }
            case "sum", "average" -> {
                double sum = 0;
                Collection<?> all = x instanceof Map<?, ?> m ? m.values() : items(x);
                for (Object item : all) {
                    sum += ModuleExpr.number(a.size() > 1 ? deep(item, ModuleExpr.text(y)) : item);
                }
                yield name.equals("sum") || all.isEmpty() ? sum : sum / all.size();
            }
            case "find" -> {
                int i = 0;
                for (Object item : items(x)) {
                    if (ModuleExpr.same(item, y)) {
                        break;
                    }
                    i++;
                }
                yield i == items(x).size() ? null : (Object) (double) i;
            }
            case "without" -> {
                List<Object> out = new ArrayList<>(items(x));
                out.removeIf(i -> ModuleExpr.same(i, y));
                yield out;
            }
            case "unique" -> {
                List<Object> out = new ArrayList<>();
                java.util.Set<String> seen = new java.util.HashSet<>();
                for (Object item : items(x)) {
                    if (seen.add(item instanceof ModuleExpr.View v ? String.valueOf(v.get("id")) : ModuleExpr.text(item))) {
                        out.add(item);
                    }
                }
                yield out;
            }
            case "part" -> {
                List<Object> all = new ArrayList<>(items(x));
                int from = (int) Math.max(0, Math.min(all.size(), ModuleExpr.number(y)));
                yield new ArrayList<>(all.subList(from, (int) Math.max(from, Math.min(all.size(), from + ModuleExpr.number(a.get(2))))));
            }
            case "map" -> {
                Map<String, Object> out = new java.util.LinkedHashMap<>();
                for (int i = 0; i + 1 < a.size(); i += 2) {
                    out.put(ModuleExpr.text(a.get(i)), a.get(i + 1));
                }
                yield out;
            }
            case "luck" -> luck(items(x), ModuleExpr.text(y));
            case "title" -> {
                StringBuilder out = new StringBuilder();
                boolean start = true;
                for (char c : ModuleExpr.text(x).replace('_', ' ').toCharArray()) {
                    out.append(start ? Character.toUpperCase(c) : c);
                    start = c == ' ';
                }
                yield out.toString();
            }
            case "times" -> {
                String text = ModuleExpr.text(x);
                int n = (int) Math.max(0, Math.min(ModuleExpr.MAX_TEXT, ModuleExpr.number(y)));
                limit((long) text.length() * n);
                yield text.repeat(n);
            }
            case "bar" -> {
                int length = (int) Math.max(1, Math.min(100, ModuleExpr.number(a.get(2))));
                double most = ModuleExpr.number(y);
                int full = most <= 0 ? 0 : (int) Math.max(0, Math.min(length, Math.round(ModuleExpr.number(x) / most * length)));
                yield "§a" + "■".repeat(full) + "§8" + "■".repeat(length - full) + "§r";
            }
            case "commas" -> String.format(Locale.ENGLISH, "%,d", Math.round(ModuleExpr.number(x)));
            case "short" -> brief(ModuleExpr.number(x));
            case "isnumber" -> {
                try {
                    ModuleExpr.number(x);
                    yield x != null && !(x instanceof Boolean);
                } catch (Problem ex) {
                    yield false;
                }
            }
            // no place saved yet: no area, and nobody is inside
            case "area" -> x == null || y == null ? null : ModuleRun.map("from", ModuleRun.place(x), "to", ModuleRun.place(y));
            case "around" -> x == null ? null : ModuleRun.map("center", ModuleRun.place(x), "radius", ModuleExpr.number(y));
            case "inside" -> inside(x, y);
            case "offset" -> moved(ModuleRun.place(x), ModuleExpr.number(y), ModuleExpr.number(a.get(2)), ModuleExpr.number(a.get(3)));
            case "ahead" -> {
                Map<String, Object> from = ModuleRun.place(x);
                double yaw = Math.toRadians(ModuleExpr.number(from.get("yaw")));
                double pitch = Math.toRadians(ModuleExpr.number(from.get("pitch")));
                double far = ModuleExpr.number(y);
                yield moved(from, -Math.sin(yaw) * Math.cos(pitch) * far, -Math.sin(pitch) * far, Math.cos(yaw) * Math.cos(pitch) * far);
            }
            case "center" -> {
                Map<String, Object> out = new java.util.LinkedHashMap<>(ModuleRun.place(x));
                out.put("x", Math.floor(ModuleExpr.number(out.get("x"))) + 0.5);
                out.put("y", Math.floor(ModuleExpr.number(out.get("y"))));
                out.put("z", Math.floor(ModuleExpr.number(out.get("z"))) + 0.5);
                yield out;
            }
            case "place" -> ModuleRun.map("world", ModuleExpr.text(x), "x", ModuleExpr.number(y), "y", ModuleExpr.number(a.get(2)), "z", ModuleExpr.number(a.get(3)), "yaw", 0.0, "pitch", 0.0);
            default -> throw new Problem("the function '" + name + "' does not exist");
        };
    }

    private static Map<String, Object> moved(Map<String, Object> place, double x, double y, double z) {
        Map<String, Object> out = new java.util.LinkedHashMap<>(place);
        out.put("x", ModuleExpr.number(place.get("x")) + x);
        out.put("y", ModuleExpr.number(place.get("y")) + y);
        out.put("z", ModuleExpr.number(place.get("z")) + z);
        return out;
    }

    /** Whether a place is inside {@code area(corner, corner)} (whole blocks) or {@code around(center, radius)}. */
    static boolean inside(Object what, Object area) {
        Object place = what instanceof ModuleExpr.View v ? v.get("place") : what;
        if (place == null || !(area instanceof Map<?, ?> m)) {
            return false;
        }
        if (m.get("center") != null) {
            return distance(place, m.get("center")) <= ModuleExpr.number(m.get("radius"));
        }
        Object from = m.get("from");
        Object to = m.get("to");
        if (from == null || to == null || !ModuleExpr.same(ModuleExpr.member(place, "world"), ModuleExpr.member(from, "world"))) {
            return false;
        }
        for (String axis : new String[]{"x", "y", "z"}) {
            double at = Math.floor(ModuleExpr.number(ModuleExpr.member(place, axis)));
            double a = Math.floor(ModuleExpr.number(ModuleExpr.member(from, axis)));
            double b = Math.floor(ModuleExpr.number(ModuleExpr.member(to, axis)));
            if (at < Math.min(a, b) || at > Math.max(a, b)) {
                return false;
            }
        }
        return true;
    }

    /** One entry by chance; an entry with twice the number in {@code field} comes twice as often. */
    private static Object luck(Collection<?> all, String field) {
        double sum = 0;
        for (Object item : all) {
            sum += Math.max(0, ModuleExpr.number(deep(item, field)));
        }
        if (sum <= 0) {
            return null;
        }
        double at = ThreadLocalRandom.current().nextDouble(sum);
        for (Object item : all) {
            at -= Math.max(0, ModuleExpr.number(deep(item, field)));
            if (at < 0) {
                return item;
            }
        }
        return null;
    }

    /** 950, 12.5k, 3.2M */
    private static String brief(double n) {
        String[] signs = {"", "k", "M", "B", "T"};
        int i = 0;
        double d = Math.abs(n);
        while (d >= 1000 && i < signs.length - 1) {
            d /= 1000;
            i++;
        }
        return (n < 0 ? "-" : "") + ModuleExpr.text(Math.floor(d * 10) / 10) + signs[i];
    }

    /** The values of a list, the keys of a map, or nothing. */
    static Collection<?> items(Object value) {
        if (value instanceof Collection<?> c) {
            return c;
        }
        if (value instanceof Map<?, ?> m) {
            return m.keySet();
        }
        return List.of();
    }

    private static String join(Object list, String between) {
        StringBuilder out = new StringBuilder();
        for (Object item : items(list)) {
            out.append(out.isEmpty() ? "" : between).append(ModuleExpr.text(item));
            limit(out.length());
        }
        return out.toString();
    }

    private static List<Object> split(String text, String at) {
        List<Object> out = new ArrayList<>();
        int from = 0;
        while (!at.isEmpty() && out.size() < 500) {
            int to = text.indexOf(at, from);
            if (to < 0) {
                break;
            }
            out.add(text.substring(from, to));
            from = to + at.length();
        }
        out.add(text.substring(from));
        return out;
    }

    private static String replace(String text, String from, String to) {
        if (from.isEmpty()) {
            return text;
        }
        limit(text.length() + (long) (text.length() / from.length()) * to.length());
        return text.replace(from, to);
    }

    private static void limit(long length) {
        if (length > ModuleExpr.MAX_TEXT) {
            throw new Problem("a text is longer than " + ModuleExpr.MAX_TEXT + " characters");
        }
    }

    private static String slice(String text, int from, int to) {
        int a = Math.max(0, Math.min(text.length(), from));
        return text.substring(a, Math.max(a, Math.min(text.length(), to)));
    }

    /** Seconds as "2d 3h", "5m 10s" or "8s". */
    static String time(double seconds) {
        long s = Math.max(0, Math.round(seconds));
        long d = s / 86400;
        long h = s % 86400 / 3600;
        long m = s % 3600 / 60;
        long r = s % 60;
        return d > 0 ? d + "d" + (h > 0 ? " " + h + "h" : "") : h > 0 ? h + "h" + (m > 0 ? " " + m + "m" : "") : m > 0 ? m + "m" + (r > 0 ? " " + r + "s" : "") : r + "s";
    }

    private static String date(double seconds, String pattern) {
        try {
            return DateTimeFormatter.ofPattern(pattern, Locale.ENGLISH).withZone(ZoneId.systemDefault()).format(Instant.ofEpochSecond((long) seconds));
        } catch (RuntimeException ex) {
            throw new Problem("'" + ModuleExpr.shorten(pattern) + "' is not a date pattern");
        }
    }

    /** A short name that is safe as a key (letters, digits, - and _), or null when the text is none. */
    private static String id(String text) {
        String id = text.trim().toLowerCase(Locale.ROOT);
        return id.matches("[\\p{L}\\p{N}_-]{1,24}") ? id : null;
    }

    /** {@code a.b.c} below a value; the value itself for an empty path. */
    private static Object deep(Object value, String path) {
        Object at = value;
        for (String key : path.isEmpty() ? new String[0] : path.split("\\.")) {
            at = ModuleExpr.member(at, key);
        }
        return at;
    }

    /** The {@code n} entries of a map or list with the highest {@code field}, each as {key, value}. */
    private static List<Object> top(Object map, String field, int n) {
        List<Map<String, Object>> out = new ArrayList<>();
        Map<Object, Object> all = new java.util.LinkedHashMap<>();
        if (map instanceof Map<?, ?> m) {
            all.putAll(m);
        } else {
            items(map).forEach(i -> all.put((double) all.size(), i));
        }
        {
            all.forEach((k, v) -> {
                Object value = deep(v, field);
                if (value instanceof Number number) {
                    Map<String, Object> row = new java.util.LinkedHashMap<>();
                    row.put("key", k);
                    row.put("value", number.doubleValue());
                    row.put("entry", v);
                    out.add(row);
                }
            });
        }
        out.sort((a, b) -> Double.compare((double) b.get("value"), (double) a.get("value")));
        return new ArrayList<>(out.subList(0, Math.max(0, Math.min(out.size(), n))));
    }

    /** Blocks between two places; a very large number between two worlds. */
    private static double distance(Object a, Object b) {
        if (a == null || b == null || !ModuleExpr.same(ModuleExpr.member(a, "world"), ModuleExpr.member(b, "world"))) {
            return 1e9;
        }
        double sum = 0;
        for (String axis : new String[]{"x", "y", "z"}) {
            double d = ModuleExpr.number(ModuleExpr.member(a, axis)) - ModuleExpr.number(ModuleExpr.member(b, axis));
            sum += d * d;
        }
        return Math.sqrt(sum);
    }

    /** A copy of the list with one more value. */
    private static List<Object> plus(Object list, Object value) {
        List<Object> out = new ArrayList<>(list instanceof Collection<?> c ? c : List.of());
        if (out.size() >= 1000) {
            throw new Problem("a list has more than 1000 values");
        }
        out.add(value);
        return out;
    }
}
