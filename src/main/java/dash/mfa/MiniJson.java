package dash.mfa;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Small strict JSON reader for the WebAuthn exchange (browser JSON and {@code clientDataJSON}). Objects become
 * {@code Map<String,Object>}, arrays {@code List<Object>}, numbers {@code Double}, plus {@code String}, {@code Boolean}
 * and {@code null}. Depth and size are bounded; anything malformed throws {@link IllegalArgumentException}. Platform free.
 */
public final class MiniJson {
    private static final int MAX_DEPTH = 8;
    private static final int MAX_LENGTH = 64 * 1024;

    private final String text;
    private int pos;

    private MiniJson(String text) {
        this.text = text;
    }

    public static Map<String, Object> parseObject(String text) {
        if (text == null || text.length() > MAX_LENGTH) {
            throw new IllegalArgumentException("json too large");
        }
        MiniJson parser = new MiniJson(text);
        parser.ws();
        Object value = parser.value(0);
        parser.ws();
        if (parser.pos != text.length() || !(value instanceof Map)) {
            throw new IllegalArgumentException("not a json object");
        }
        @SuppressWarnings("unchecked")
        Map<String, Object> map = (Map<String, Object>) value;
        return map;
    }

    /** String value of a field, or null when absent or not a string. */
    public static String string(Map<String, Object> map, String key) {
        return map.get(key) instanceof String s ? s : null;
    }

    private void ws() {
        while (pos < text.length() && " \t\r\n".indexOf(text.charAt(pos)) >= 0) {
            pos++;
        }
    }

    private Object value(int depth) {
        if (depth > MAX_DEPTH || pos >= text.length()) {
            throw new IllegalArgumentException("bad json");
        }
        char c = text.charAt(pos);
        if (c == '{') {
            pos++;
            Map<String, Object> map = new LinkedHashMap<>();
            ws();
            if (peek('}')) {
                pos++;
                return map;
            }
            while (true) {
                ws();
                if (!peek('"')) {
                    throw new IllegalArgumentException("bad json");
                }
                String key = string();
                ws();
                expect(':');
                ws();
                if (map.put(key, value(depth + 1)) != null) {
                    throw new IllegalArgumentException("duplicate key");
                }
                ws();
                if (peek(',')) {
                    pos++;
                    continue;
                }
                expect('}');
                return map;
            }
        }
        if (c == '[') {
            pos++;
            List<Object> list = new ArrayList<>();
            ws();
            if (peek(']')) {
                pos++;
                return list;
            }
            while (true) {
                ws();
                list.add(value(depth + 1));
                ws();
                if (peek(',')) {
                    pos++;
                    continue;
                }
                expect(']');
                return list;
            }
        }
        if (c == '"') {
            return string();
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
        if (start == pos) {
            throw new IllegalArgumentException("bad json");
        }
        return Double.parseDouble(text.substring(start, pos));
    }

    private boolean peek(char c) {
        return pos < text.length() && text.charAt(pos) == c;
    }

    private void expect(char c) {
        if (!peek(c)) {
            throw new IllegalArgumentException("bad json");
        }
        pos++;
    }

    private String string() {
        expect('"');
        StringBuilder sb = new StringBuilder();
        while (true) {
            if (pos >= text.length()) {
                throw new IllegalArgumentException("unterminated string");
            }
            char c = text.charAt(pos++);
            if (c == '"') {
                return sb.toString();
            }
            if (c < 0x20) {
                throw new IllegalArgumentException("control character");
            }
            if (c != '\\') {
                sb.append(c);
                continue;
            }
            if (pos >= text.length()) {
                throw new IllegalArgumentException("bad escape");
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
                        throw new IllegalArgumentException("bad escape");
                    }
                    sb.append((char) Integer.parseInt(text.substring(pos, pos + 4), 16));
                    pos += 4;
                }
                default -> throw new IllegalArgumentException("bad escape");
            }
        }
    }
}
