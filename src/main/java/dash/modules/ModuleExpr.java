package dash.modules;

import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * The small formula language of Dash modules, for example {@code count(data.player.homes) >= settings.max}. A formula can only
 * calculate and look up what the {@link Scope} offers: no Java, no files, no network, no loops. It is read once when a module is
 * loaded, so mistakes show up before anybody runs it.
 *
 * <p>Values are text, numbers (double), true/false, null, lists and maps, the same as in JSON, plus {@link View} objects.
 */
public final class ModuleExpr {
    public static final int MAX_LENGTH = 1000;
    public static final int MAX_TEXT = 8000;
    private static final int MAX_DEPTH = 40;

    /** A mistake in a formula or a value that does not fit; the message is meant for the module's author. */
    public static final class Problem extends RuntimeException {
        public Problem(String message) {
            super(message, null, false, false);
        }
    }

    /** Something with named properties that are looked up when they are needed. */
    public interface View {
        Object get(String key);
    }

    /** What names and functions mean where the formula runs. */
    public interface Scope {
        /** The value of a name; {@link Problem} when it does not exist. */
        Object name(String name);

        /** Calls a function that needs the server; {@link Problem} when it does not exist. */
        Object call(String function, List<Object> arguments);
    }

    private interface Node {
        Object eval(Scope scope);
    }

    /** How long everything one run does may take: formulas and texts can use each other, so counting steps alone is not enough. */
    static final long MAX_NANOS = 100_000_000L;
    private static final int MAX_ITEMS = 10_000;

    private static final class Clock {
        private long until;
        private int inside;
        private int work;
    }

    private static final ThreadLocal<Clock> CLOCK = ThreadLocal.withInitial(Clock::new);

    /** Starts the time of a run; give the answer back to {@link #stopClock}. */
    static long startClock(boolean fresh) {
        Clock c = CLOCK.get();
        long before = c.until;
        if (c.inside++ == 0 || fresh) {
            c.until = System.nanoTime() + MAX_NANOS;
        }
        return before;
    }

    static void stopClock(long before) {
        Clock c = CLOCK.get();
        c.inside--;
        c.until = before;
    }

    /** One piece of work; {@link Problem} when the time is over. */
    static void work() {
        Clock c = CLOCK.get();
        if (c.inside > 0 && (++c.work & 63) == 0 && System.nanoTime() - c.until > 0) {
            throw new Problem("stopped because it took longer than " + MAX_NANOS / 1_000_000 + " ms");
        }
    }

    /** Lists in lists count with everything inside them, so a short formula cannot build something endless. */
    private static int weigh(Collection<?> list, int sum) {
        for (Object item : list) {
            work();
            sum = item instanceof Collection<?> c ? weigh(c, sum + 1) : sum + 1;
            if (sum > MAX_ITEMS) {
                throw new Problem("a list has more than " + MAX_ITEMS + " values");
            }
        }
        return sum;
    }

    private final String source;
    private final Node root;
    private final List<String> names;
    private final List<String> functions;

    private ModuleExpr(String source, Node root, List<String> names, List<String> functions) {
        this.source = source;
        this.root = root;
        this.names = List.copyOf(names);
        this.functions = List.copyOf(functions);
    }

    public static ModuleExpr parse(String text) {
        if (text == null || text.isBlank()) {
            throw new Problem("a formula is empty");
        }
        if (text.length() > MAX_LENGTH) {
            throw new Problem("a formula is longer than " + MAX_LENGTH + " characters");
        }
        Parser parser = new Parser(text);
        Node node = parser.ternary(0);
        parser.space();
        if (parser.at < text.length()) {
            throw parser.problem("unexpected '" + text.charAt(parser.at) + "'");
        }
        return new ModuleExpr(text, node, parser.names, parser.functions);
    }

    public Object eval(Scope scope) {
        long before = startClock(false);
        try {
            work();
            return root.eval(scope);
        } finally {
            stopClock(before);
        }
    }

    public boolean test(Scope scope) {
        return truthy(eval(scope));
    }

    /** First names the formula looks up ("data", "player", ...). */
    public List<String> names() {
        return names;
    }

    public List<String> functions() {
        return functions;
    }

    @Override
    public String toString() {
        return source;
    }

    // ------------------------------------------------------------------ writing to a path

    /** Whether the formula is a place a value can be stored at ({@code data.player.homes[name]}). */
    public boolean isPath() {
        return root instanceof Member member && member.isPath();
    }

    /** Stores {@code value} (null removes it) and creates the maps on the way. Only plain maps can be written to. */
    public void assign(Scope scope, Object value) {
        if (!(root instanceof Member member)) {
            throw new Problem("'" + source + "' is not a place to store something");
        }
        Map<String, Object> target = member.container(scope, value != null);
        if (target == null) {
            return;
        }
        String key = member.key(scope);
        if (value == null) {
            target.remove(key);
        } else {
            target.put(key, value);
        }
    }

    // ------------------------------------------------------------------ values

    public static boolean truthy(Object value) {
        if (value == null) {
            return false;
        }
        if (value instanceof Boolean b) {
            return b;
        }
        if (value instanceof Number n) {
            return n.doubleValue() != 0;
        }
        if (value instanceof CharSequence s) {
            return !s.isEmpty();
        }
        return !(value instanceof Collection<?> c) ? !(value instanceof Map<?, ?> m) || !m.isEmpty() : !c.isEmpty();
    }

    public static double number(Object value) {
        if (value instanceof Number n) {
            return n.doubleValue();
        }
        if (value instanceof Boolean b) {
            return b ? 1 : 0;
        }
        if (value == null) {
            return 0;
        }
        if (value instanceof CharSequence s) {
            try {
                double d = Double.parseDouble(s.toString().trim().replace(',', '.'));
                if (!Double.isNaN(d) && !Double.isInfinite(d)) {
                    return d;
                }
            } catch (NumberFormatException ignored) {
                // reported below
            }
        }
        throw new Problem("'" + shorten(text(value)) + "' is not a number");
    }

    public static String text(Object value) {
        if (value == null) {
            return "";
        }
        if (value instanceof Number n) {
            double d = n.doubleValue();
            if (d == Math.rint(d) && Math.abs(d) < 1e15) {
                return String.valueOf((long) d);
            }
            String s = String.format(Locale.ROOT, "%.2f", d);
            return s.endsWith("0") ? s.substring(0, s.length() - 1) : s;
        }
        if (value instanceof Collection<?> c) {
            StringBuilder out = new StringBuilder();
            for (Object item : c) {
                work();
                out.append(out.isEmpty() ? "" : ", ").append(text(item));
                limit(out.length());
            }
            return out.toString();
        }
        if (value instanceof View v) {
            Object name = v.get("name");
            return name == null ? "" : text(name);
        }
        return value.toString();
    }

    static String shorten(String s) {
        return s.length() > 40 ? s.substring(0, 40) + "..." : s;
    }

    private static void limit(int length) {
        if (length > MAX_TEXT) {
            throw new Problem("a text is longer than " + MAX_TEXT + " characters");
        }
    }

    static boolean same(Object a, Object b) {
        if (a == null || b == null) {
            return a == b;
        }
        if (a instanceof Number || b instanceof Number) {
            try {
                return number(a) == number(b);
            } catch (Problem ex) {
                return false;
            }
        }
        if (a instanceof View va && b instanceof View vb) {
            return same(va.get("id"), vb.get("id"));
        }
        return a.equals(b);
    }

    /** {@code value.key} for maps and views, {@code value[0]} for lists; null when there is nothing. */
    static Object member(Object value, Object key) {
        if (value instanceof Map<?, ?> map) {
            return map.get(text(key));
        }
        if (value instanceof View view) {
            return view.get(text(key));
        }
        if (value instanceof List<?> list) {
            int i = (int) number(key);
            return i >= 0 && i < list.size() ? list.get(i) : null;
        }
        return null;
    }

    /** {@code dataof(...)} and {@code sessionof(...)}: the values below can be written. */
    private interface Stored extends Node {
    }

    private record Member(Node owner, String name, Node index, String root) implements Node {
        @Override
        public Object eval(Scope scope) {
            if (root != null) {
                return scope.name(root);
            }
            return member(owner.eval(scope), name != null ? name : index.eval(scope));
        }

        boolean isPath() {
            return root != null || (owner instanceof Member m ? m.isPath() : owner instanceof Stored);
        }

        String key(Scope scope) {
            String key = name != null ? name : text(index.eval(scope));
            if (key.isEmpty() || key.length() > 64) {
                throw new Problem("the name of a stored value must have 1 to 64 characters");
            }
            return key;
        }

        /** The map this path ends in. */
        Map<String, Object> container(Scope scope, boolean create) {
            if (root == null && owner instanceof Member parent) {
                return parent.map(scope, create);
            }
            if (root == null && owner instanceof Stored && owner.eval(scope) instanceof Map<?, ?> m) {
                return plain(m);
            }
            throw new Problem("this is not a place to store something");
        }

        @SuppressWarnings("unchecked")
        private static Map<String, Object> plain(Map<?, ?> map) {
            return (Map<String, Object>) map;
        }

        private Map<String, Object> map(Scope scope, boolean create) {
            Object here = eval(scope);
            if (here instanceof Map<?, ?> m) {
                return plain(m);
            }
            if (here != null || root != null) {
                throw new Problem("nothing can be stored below '" + (root != null ? root : name) + "'");
            }
            if (!create) {
                return null;
            }
            Map<String, Object> fresh = new java.util.LinkedHashMap<>();
            container(scope, true).put(key(scope), fresh);
            return fresh;
        }
    }

    // ------------------------------------------------------------------ reading

    private static final class Parser {
        private final String s;
        private int at;
        private final List<String> names = new ArrayList<>();
        private final List<String> functions = new ArrayList<>();

        Parser(String s) {
            this.s = s;
        }

        Problem problem(String what) {
            return new Problem("formula '" + shorten(s) + "': " + what);
        }

        void space() {
            while (at < s.length() && Character.isWhitespace(s.charAt(at))) {
                at++;
            }
        }

        boolean take(String token) {
            space();
            if (s.startsWith(token, at)) {
                at += token.length();
                return true;
            }
            return false;
        }

        void need(String token) {
            if (!take(token)) {
                throw problem("'" + token + "' is missing");
            }
        }

        Node ternary(int depth) {
            if (depth > MAX_DEPTH) {
                throw problem("too deeply nested");
            }
            Node condition = or(depth);
            if (!take("?")) {
                return condition;
            }
            Node yes = ternary(depth + 1);
            need(":");
            Node no = ternary(depth + 1);
            return scope -> truthy(condition.eval(scope)) ? yes.eval(scope) : no.eval(scope);
        }

        private Node or(int depth) {
            Node left = and(depth);
            while (take("||")) {
                Node a = left;
                Node b = and(depth);
                left = scope -> truthy(a.eval(scope)) || truthy(b.eval(scope));
            }
            return left;
        }

        private Node and(int depth) {
            Node left = compare(depth);
            while (take("&&")) {
                Node a = left;
                Node b = compare(depth);
                left = scope -> truthy(a.eval(scope)) && truthy(b.eval(scope));
            }
            return left;
        }

        private Node compare(int depth) {
            Node a = sum(depth);
            for (String op : new String[]{"==", "!=", "<=", ">=", "<", ">"}) {
                if (take(op)) {
                    Node b = sum(depth);
                    return switch (op) {
                        case "==" -> scope -> same(a.eval(scope), b.eval(scope));
                        case "!=" -> scope -> !same(a.eval(scope), b.eval(scope));
                        case "<=" -> scope -> number(a.eval(scope)) <= number(b.eval(scope));
                        case ">=" -> scope -> number(a.eval(scope)) >= number(b.eval(scope));
                        case "<" -> scope -> number(a.eval(scope)) < number(b.eval(scope));
                        default -> scope -> number(a.eval(scope)) > number(b.eval(scope));
                    };
                }
            }
            return a;
        }

        private Node sum(int depth) {
            Node left = product(depth);
            while (true) {
                Node a = left;
                if (take("+")) {
                    Node b = product(depth);
                    left = scope -> {
                        Object x = a.eval(scope);
                        Object y = b.eval(scope);
                        if (x instanceof CharSequence || y instanceof CharSequence) {
                            String joined = text(x) + text(y);
                            limit(joined.length());
                            return joined;
                        }
                        return number(x) + number(y);
                    };
                } else if (take("-")) {
                    Node b = product(depth);
                    left = scope -> number(a.eval(scope)) - number(b.eval(scope));
                } else {
                    return left;
                }
            }
        }

        private Node product(int depth) {
            Node left = unary(depth);
            while (true) {
                Node a = left;
                if (take("*")) {
                    Node b = unary(depth);
                    left = scope -> number(a.eval(scope)) * number(b.eval(scope));
                } else if (take("/")) {
                    Node b = unary(depth);
                    left = scope -> number(a.eval(scope)) / divisor(b.eval(scope));
                } else if (take("%")) {
                    Node b = unary(depth);
                    left = scope -> number(a.eval(scope)) % divisor(b.eval(scope));
                } else {
                    return left;
                }
            }
        }

        private static double divisor(Object value) {
            double d = number(value);
            if (d == 0) {
                throw new Problem("division by zero");
            }
            return d;
        }

        private Node unary(int depth) {
            if (depth > MAX_DEPTH) {
                throw problem("too deeply nested");
            }
            space();
            if (at < s.length() && s.charAt(at) == '!' && !s.startsWith("!=", at)) {
                at++;
                Node a = unary(depth + 1);
                return scope -> !truthy(a.eval(scope));
            }
            if (take("-")) {
                Node a = unary(depth + 1);
                return scope -> -number(a.eval(scope));
            }
            Node node = primary(depth);
            while (true) {
                space();
                if (at + 1 < s.length() && s.charAt(at) == '.' && isStart(s.charAt(at + 1))) {
                    at++;
                    node = new Member(node, word(), null, null);
                } else if (take("[")) {
                    Node index = ternary(depth + 1);
                    need("]");
                    node = new Member(node, null, index, null);
                } else {
                    return node;
                }
            }
        }

        private static boolean isStart(char c) {
            return c >= 'a' && c <= 'z' || c >= 'A' && c <= 'Z' || c == '_';
        }

        private String word() {
            int from = at;
            while (at < s.length() && (isStart(s.charAt(at)) || s.charAt(at) >= '0' && s.charAt(at) <= '9')) {
                at++;
            }
            return s.substring(from, at);
        }

        private Node primary(int depth) {
            space();
            if (at >= s.length()) {
                throw problem("something is missing at the end");
            }
            char c = s.charAt(at);
            if (c == '(') {
                at++;
                Node inner = ternary(depth + 1);
                need(")");
                return inner;
            }
            if (c == '[') {
                at++;
                List<Node> items = arguments(depth, "]");
                return scope -> {
                    List<Object> list = new ArrayList<>();
                    items.forEach(i -> list.add(i.eval(scope)));
                    weigh(list, 0);
                    return list;
                };
            }
            if (c == '\'' || c == '"') {
                int end = s.indexOf(c, at + 1);
                if (end < 0) {
                    throw problem("a text is not closed");
                }
                String literal = ModuleText.colors(s.substring(at + 1, end));
                at = end + 1;
                return scope -> literal;
            }
            if (c >= '0' && c <= '9') {
                int from = at;
                while (at < s.length() && (Character.isDigit(s.charAt(at)) || s.charAt(at) == '.')) {
                    at++;
                }
                double value;
                try {
                    value = Double.parseDouble(s.substring(from, at));
                } catch (NumberFormatException ex) {
                    throw problem("'" + s.substring(from, at) + "' is not a number");
                }
                return scope -> value;
            }
            if (!isStart(c)) {
                throw problem("unexpected '" + c + "'");
            }
            String word = word();
            switch (word) {
                case "true" -> {
                    return scope -> true;
                }
                case "false" -> {
                    return scope -> false;
                }
                case "null" -> {
                    return scope -> null;
                }
                default -> {
                    // a name or a function
                }
            }
            space();
            if (at < s.length() && s.charAt(at) == '(') {
                at++;
                List<Node> arguments = arguments(depth, ")");
                int count = arguments.size();
                int[] allowed = ModuleFunctions.arity(word);
                if (allowed == null) {
                    throw problem("the function '" + word + "' does not exist");
                }
                if (count < allowed[0] || count > allowed[1]) {
                    throw problem("the function '" + word + "' got " + count + " values");
                }
                functions.add(word);
                Stored call = scope -> {
                    List<Object> values = new ArrayList<>(count);
                    arguments.forEach(a -> values.add(a.eval(scope)));
                    return ModuleFunctions.isPure(word) ? ModuleFunctions.call(word, values) : scope.call(word, values);
                };
                return word.equals("dataof") || word.equals("sessionof") ? call : call::eval;
            }
            names.add(word);
            return new Member(null, null, null, word);
        }

        private List<Node> arguments(int depth, String end) {
            List<Node> out = new ArrayList<>();
            if (take(end)) {
                return out;
            }
            do {
                out.add(ternary(depth + 1));
                if (out.size() > 50) {
                    throw problem("too many values");
                }
            } while (take(","));
            need(end);
            return out;
        }
    }
}
