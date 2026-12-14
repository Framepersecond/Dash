package dash.mcp;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * A small strict JSON reader and writer for the MCP server (platform free, no dependencies).
 *
 * <p>Parsed values are {@code Map<String,Object>} (insertion ordered), {@code List<Object>}, {@code String},
 * {@code Long} (integers), {@code Double} (everything with a fraction or exponent), {@code Boolean} and
 * {@code null}. The reader rejects what a lenient parser would let through: duplicate keys (a classic way to
 * smuggle a second value past a validator), trailing text, control characters inside strings, bad escapes,
 * leading zeros, numbers outside the {@code long} range for integers and nesting deeper than {@link #MAX_DEPTH}.
 */
public final class McpJson {

    public static final int MAX_DEPTH = 24;

    private McpJson() {
    }

    /** Thrown for malformed JSON; the message names the position, never the content. */
    public static final class ParseException extends RuntimeException {
        public ParseException(String message) {
            super(message);
        }
    }

    // ------------------------------------------------------------------ reading

    public static Object parse(String text) {
        if (text == null) {
            throw new ParseException("Empty body.");
        }
        Reader reader = new Reader(text);
        reader.skipWhitespace();
        Object value = reader.value(0);
        reader.skipWhitespace();
        if (!reader.atEnd()) {
            throw new ParseException("Unexpected data after the JSON value at position " + reader.pos + ".");
        }
        return value;
    }

    @SuppressWarnings("unchecked")
    public static Map<String, Object> parseObject(String text) {
        Object value = parse(text);
        if (value instanceof Map<?, ?> map) {
            return (Map<String, Object>) map;
        }
        throw new ParseException("A JSON object is required.");
    }

    private static final class Reader {
        private final String s;
        private int pos;

        Reader(String s) {
            this.s = s;
        }

        boolean atEnd() {
            return pos >= s.length();
        }

        void skipWhitespace() {
            while (pos < s.length()) {
                char c = s.charAt(pos);
                if (c == ' ' || c == '\t' || c == '\n' || c == '\r') {
                    pos++;
                } else {
                    break;
                }
            }
        }

        ParseException fail(String what) {
            return new ParseException(what + " at position " + pos + ".");
        }

        Object value(int depth) {
            if (depth > MAX_DEPTH) {
                throw new ParseException("The JSON is nested too deeply.");
            }
            if (atEnd()) {
                throw fail("Unexpected end of input");
            }
            char c = s.charAt(pos);
            switch (c) {
                case '{':
                    return object(depth);
                case '[':
                    return array(depth);
                case '"':
                    return string();
                case 't':
                    literal("true");
                    return Boolean.TRUE;
                case 'f':
                    literal("false");
                    return Boolean.FALSE;
                case 'n':
                    literal("null");
                    return null;
                default:
                    if (c == '-' || (c >= '0' && c <= '9')) {
                        return number();
                    }
                    throw fail("Unexpected character");
            }
        }

        void literal(String word) {
            if (!s.startsWith(word, pos)) {
                throw fail("Invalid literal");
            }
            pos += word.length();
        }

        Map<String, Object> object(int depth) {
            pos++; // {
            Map<String, Object> map = new LinkedHashMap<>();
            skipWhitespace();
            if (pos < s.length() && s.charAt(pos) == '}') {
                pos++;
                return map;
            }
            while (true) {
                skipWhitespace();
                if (atEnd() || s.charAt(pos) != '"') {
                    throw fail("Expected a string key");
                }
                String key = string();
                skipWhitespace();
                if (atEnd() || s.charAt(pos) != ':') {
                    throw fail("Expected ':'");
                }
                pos++;
                skipWhitespace();
                Object value = value(depth + 1);
                if (map.containsKey(key)) {
                    throw new ParseException("Duplicate key \"" + shorten(key) + "\".");
                }
                map.put(key, value);
                skipWhitespace();
                if (atEnd()) {
                    throw fail("Unexpected end of input");
                }
                char c = s.charAt(pos++);
                if (c == ',') {
                    continue;
                }
                if (c == '}') {
                    return map;
                }
                pos--;
                throw fail("Expected ',' or '}'");
            }
        }

        List<Object> array(int depth) {
            pos++; // [
            List<Object> list = new ArrayList<>();
            skipWhitespace();
            if (pos < s.length() && s.charAt(pos) == ']') {
                pos++;
                return list;
            }
            while (true) {
                skipWhitespace();
                list.add(value(depth + 1));
                skipWhitespace();
                if (atEnd()) {
                    throw fail("Unexpected end of input");
                }
                char c = s.charAt(pos++);
                if (c == ',') {
                    continue;
                }
                if (c == ']') {
                    return list;
                }
                pos--;
                throw fail("Expected ',' or ']'");
            }
        }

        String string() {
            pos++; // opening quote
            StringBuilder out = new StringBuilder();
            while (true) {
                if (atEnd()) {
                    throw fail("Unterminated string");
                }
                char c = s.charAt(pos++);
                if (c == '"') {
                    return out.toString();
                }
                if (c < 0x20) {
                    pos--;
                    throw fail("Control character in string");
                }
                if (c != '\\') {
                    out.append(c);
                    continue;
                }
                if (atEnd()) {
                    throw fail("Unterminated escape");
                }
                char e = s.charAt(pos++);
                switch (e) {
                    case '"' -> out.append('"');
                    case '\\' -> out.append('\\');
                    case '/' -> out.append('/');
                    case 'b' -> out.append('\b');
                    case 'f' -> out.append('\f');
                    case 'n' -> out.append('\n');
                    case 'r' -> out.append('\r');
                    case 't' -> out.append('\t');
                    case 'u' -> {
                        if (pos + 4 > s.length()) {
                            throw fail("Bad unicode escape");
                        }
                        int code = 0;
                        for (int i = 0; i < 4; i++) {
                            int digit = Character.digit(s.charAt(pos + i), 16);
                            if (digit < 0) {
                                throw fail("Bad unicode escape");
                            }
                            code = code * 16 + digit;
                        }
                        pos += 4;
                        out.append((char) code);
                    }
                    default -> {
                        pos--;
                        throw fail("Bad escape");
                    }
                }
            }
        }

        Object number() {
            int start = pos;
            if (s.charAt(pos) == '-') {
                pos++;
            }
            if (atEnd()) {
                throw fail("Bad number");
            }
            char first = s.charAt(pos);
            if (first == '0') {
                pos++;
                if (!atEnd() && Character.isDigit(s.charAt(pos))) {
                    throw fail("Leading zero in number");
                }
            } else if (first >= '1' && first <= '9') {
                while (!atEnd() && Character.isDigit(s.charAt(pos))) {
                    pos++;
                }
            } else {
                throw fail("Bad number");
            }
            boolean fractional = false;
            if (!atEnd() && s.charAt(pos) == '.') {
                fractional = true;
                pos++;
                int digits = 0;
                while (!atEnd() && Character.isDigit(s.charAt(pos))) {
                    pos++;
                    digits++;
                }
                if (digits == 0) {
                    throw fail("Bad number");
                }
            }
            if (!atEnd() && (s.charAt(pos) == 'e' || s.charAt(pos) == 'E')) {
                fractional = true;
                pos++;
                if (!atEnd() && (s.charAt(pos) == '+' || s.charAt(pos) == '-')) {
                    pos++;
                }
                int digits = 0;
                while (!atEnd() && Character.isDigit(s.charAt(pos))) {
                    pos++;
                    digits++;
                }
                if (digits == 0) {
                    throw fail("Bad number");
                }
            }
            String text = s.substring(start, pos);
            if (text.length() > 40) {
                throw new ParseException("A number is too long.");
            }
            if (!fractional) {
                try {
                    return Long.parseLong(text);
                } catch (NumberFormatException tooBig) {
                    throw new ParseException("An integer is out of range.");
                }
            }
            double d = Double.parseDouble(text);
            if (Double.isInfinite(d) || Double.isNaN(d)) {
                throw new ParseException("A number is out of range.");
            }
            return d;
        }
    }

    private static String shorten(String key) {
        String clean = key.replaceAll("\\p{Cntrl}", " ");
        return clean.length() > 40 ? clean.substring(0, 40) + "..." : clean;
    }

    // ------------------------------------------------------------------ writing

    public static String write(Object value) {
        StringBuilder out = new StringBuilder();
        write(out, value);
        return out.toString();
    }

    @SuppressWarnings("unchecked")
    private static void write(StringBuilder out, Object value) {
        if (value == null) {
            out.append("null");
        } else if (value instanceof String text) {
            quote(out, text);
        } else if (value instanceof Boolean flag) {
            out.append(flag ? "true" : "false");
        } else if (value instanceof Double || value instanceof Float) {
            double d = ((Number) value).doubleValue();
            if (Double.isNaN(d) || Double.isInfinite(d)) {
                out.append("null");
            } else if (d == Math.rint(d) && Math.abs(d) < 1e15) {
                out.append((long) d).append(".0");
            } else {
                out.append(d);
            }
        } else if (value instanceof Number number) {
            out.append(number.longValue());
        } else if (value instanceof Map<?, ?> map) {
            out.append('{');
            boolean first = true;
            for (Map.Entry<String, Object> entry : ((Map<String, Object>) map).entrySet()) {
                if (!first) {
                    out.append(',');
                }
                first = false;
                quote(out, entry.getKey());
                out.append(':');
                write(out, entry.getValue());
            }
            out.append('}');
        } else if (value instanceof Iterable<?> list) {
            out.append('[');
            boolean first = true;
            for (Object item : list) {
                if (!first) {
                    out.append(',');
                }
                first = false;
                write(out, item);
            }
            out.append(']');
        } else {
            quote(out, String.valueOf(value));
        }
    }

    public static void quote(StringBuilder out, String text) {
        out.append('"');
        for (int i = 0; i < text.length(); i++) {
            char c = text.charAt(i);
            switch (c) {
                case '"' -> out.append("\\\"");
                case '\\' -> out.append("\\\\");
                case '\n' -> out.append("\\n");
                case '\r' -> out.append("\\r");
                case '\t' -> out.append("\\t");
                case '\b' -> out.append("\\b");
                case '\f' -> out.append("\\f");
                default -> {
                    if (c < 0x20 || c == ' ' || c == ' ') {
                        out.append(String.format("\\u%04x", (int) c));
                    } else {
                        out.append(c);
                    }
                }
            }
        }
        out.append('"');
    }

    public static String quote(String text) {
        StringBuilder out = new StringBuilder(text.length() + 2);
        quote(out, text);
        return out.toString();
    }

    // ------------------------------------------------------------------ builders and accessors

    /** Insertion-ordered map from alternating key/value arguments. */
    public static Map<String, Object> obj(Object... keyValues) {
        Map<String, Object> map = new LinkedHashMap<>();
        for (int i = 0; i + 1 < keyValues.length; i += 2) {
            map.put((String) keyValues[i], keyValues[i + 1]);
        }
        return map;
    }

    @SuppressWarnings("unchecked")
    public static Map<String, Object> asObject(Object value) {
        return value instanceof Map<?, ?> map ? (Map<String, Object>) map : null;
    }

    @SuppressWarnings("unchecked")
    public static List<Object> asArray(Object value) {
        return value instanceof List<?> list ? (List<Object>) list : null;
    }
}
