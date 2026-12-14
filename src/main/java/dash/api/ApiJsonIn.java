package dash.api;

import java.util.LinkedHashMap;
import java.util.Map;

/**
 * Strict parser for the request bodies of the write API: exactly one flat JSON object whose values are strings,
 * numbers, booleans or null. Nested objects and arrays, duplicate keys, trailing garbage, control characters in
 * strings and oversized input are rejected, so a handler only ever sees plain values.
 */
public final class ApiJsonIn {

    public static final int MAX_KEYS = 32;
    public static final int MAX_STRING = 4096;

    private final String text;
    private int pos;

    private ApiJsonIn(String text) {
        this.text = text;
    }

    /** Thrown for any malformed or unsupported body; the message is safe to show to the caller. */
    public static final class BadJson extends IllegalArgumentException {
        public BadJson(String message) {
            super(message);
        }
    }

    /** Values are {@code String}, {@code Long}/{@code Double} (as {@code Number}), {@code Boolean} or null. */
    public static Map<String, Object> parseObject(String body) {
        if (body == null || body.isBlank()) {
            return new LinkedHashMap<>();
        }
        ApiJsonIn in = new ApiJsonIn(body);
        Map<String, Object> out = in.object();
        in.skipSpace();
        if (in.pos != body.length()) {
            throw new BadJson("Unexpected data after the JSON object.");
        }
        return out;
    }

    public static String string(Map<String, Object> map, String key) {
        Object value = map.get(key);
        return value instanceof String s ? s : null;
    }

    private Map<String, Object> object() {
        skipSpace();
        expect('{');
        Map<String, Object> map = new LinkedHashMap<>();
        skipSpace();
        if (peek() == '}') {
            pos++;
            return map;
        }
        while (true) {
            skipSpace();
            String key = string();
            if (map.size() >= MAX_KEYS) {
                throw new BadJson("Too many fields.");
            }
            if (map.containsKey(key)) {
                throw new BadJson("Duplicate field \"" + clip(key) + "\".");
            }
            skipSpace();
            expect(':');
            skipSpace();
            map.put(key, value());
            skipSpace();
            char c = next();
            if (c == '}') {
                return map;
            }
            if (c != ',') {
                throw new BadJson("Expected , or } in the JSON object.");
            }
        }
    }

    private Object value() {
        char c = peek();
        if (c == '"') {
            return string();
        }
        if (c == '{' || c == '[') {
            throw new BadJson("Nested objects and arrays are not accepted.");
        }
        if (text.startsWith("true", pos)) {
            pos += 4;
            return Boolean.TRUE;
        }
        if (text.startsWith("false", pos)) {
            pos += 5;
            return Boolean.FALSE;
        }
        if (text.startsWith("null", pos)) {
            pos += 4;
            return null;
        }
        int start = pos;
        while (pos < text.length() && "+-0123456789.eE".indexOf(text.charAt(pos)) >= 0) {
            pos++;
        }
        if (start == pos || pos - start > 20) {
            throw new BadJson("Invalid JSON value.");
        }
        String number = text.substring(start, pos);
        try {
            if (number.matches("-?[0-9]+")) {
                return Long.parseLong(number);
            }
            return Double.parseDouble(number);
        } catch (NumberFormatException ex) {
            throw new BadJson("Invalid number.");
        }
    }

    private String string() {
        expect('"');
        StringBuilder sb = new StringBuilder();
        while (true) {
            if (pos >= text.length()) {
                throw new BadJson("Unterminated string.");
            }
            char c = text.charAt(pos++);
            if (c == '"') {
                return sb.toString();
            }
            if (c < 0x20) {
                throw new BadJson("Control characters must be escaped in strings.");
            }
            if (c == '\\') {
                if (pos >= text.length()) {
                    throw new BadJson("Unterminated string.");
                }
                char e = text.charAt(pos++);
                switch (e) {
                    case '"', '\\', '/' -> sb.append(e);
                    case 'b' -> sb.append('\b');
                    case 'f' -> sb.append('\f');
                    case 'n' -> sb.append('\n');
                    case 'r' -> sb.append('\r');
                    case 't' -> sb.append('\t');
                    case 'u' -> {
                        if (pos + 4 > text.length()) {
                            throw new BadJson("Invalid \\u escape.");
                        }
                        try {
                            sb.append((char) Integer.parseInt(text.substring(pos, pos + 4), 16));
                        } catch (NumberFormatException ex) {
                            throw new BadJson("Invalid \\u escape.");
                        }
                        pos += 4;
                    }
                    default -> throw new BadJson("Invalid escape in string.");
                }
            } else {
                sb.append(c);
            }
            if (sb.length() > MAX_STRING) {
                throw new BadJson("A string is too long.");
            }
        }
    }

    private void skipSpace() {
        while (pos < text.length() && (text.charAt(pos) == ' ' || text.charAt(pos) == '\n'
                || text.charAt(pos) == '\r' || text.charAt(pos) == '\t')) {
            pos++;
        }
    }

    private char peek() {
        if (pos >= text.length()) {
            throw new BadJson("Unexpected end of the JSON body.");
        }
        return text.charAt(pos);
    }

    private char next() {
        char c = peek();
        pos++;
        return c;
    }

    private void expect(char c) {
        if (next() != c) {
            throw new BadJson("Expected '" + c + "' in the JSON body.");
        }
    }

    private static String clip(String value) {
        return value.length() <= 30 ? value : value.substring(0, 30) + "...";
    }
}
