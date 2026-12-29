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
                online 0 0 server|player 1 1 server|can 2 2 server|dataof 1 1 server|sessionof 1 1 server|inventory 1 1 server|money 1 1 server|price 1 1 server|richest 1 1 server|command 1 1 server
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
            case "place" -> ModuleRun.map("world", ModuleExpr.text(x), "x", ModuleExpr.number(y), "y", ModuleExpr.number(a.get(2)), "z", ModuleExpr.number(a.get(3)), "yaw", 0.0, "pitch", 0.0);
            default -> throw new Problem("the function '" + name + "' does not exist");
        };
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
