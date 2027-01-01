package dash.pumpkin;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Reads and changes single values of Pumpkin's {@code pumpkin.toml}. Only the line of the changed key is touched, so comments
 * and the order of the file stay as they are. Knows sections and one-line values, which is all this file uses for the keys
 * Dash needs.
 */
public final class PumpkinToml {
    private static final Pattern SECTION = Pattern.compile("\\s*\\[([A-Za-z0-9_.-]+)]\\s*(#.*)?");
    private static final Pattern PAIR = Pattern.compile("(\\s*)([A-Za-z0-9_-]+)(\\s*=\\s*)(.*)");

    private final List<String> lines;
    private final String newline;

    private PumpkinToml(List<String> lines, String newline) {
        this.lines = lines;
        this.newline = newline;
    }

    public static PumpkinToml parse(String text) {
        String source = text == null ? "" : text;
        String nl = source.contains("\r\n") ? "\r\n" : "\n";
        return new PumpkinToml(new ArrayList<>(List.of(source.split("\r?\n", -1))), nl);
    }

    public static PumpkinToml read(Path file) throws IOException {
        return parse(Files.readString(file, StandardCharsets.UTF_8));
    }

    /** Writes next to the file first, then replaces it, so a full disk never leaves half a configuration. */
    public void write(Path file) throws IOException {
        Path real = Files.exists(file) ? file.toRealPath() : file.toAbsolutePath();
        Path temp = Files.createTempFile(real.getParent(), "pumpkin", ".tmp"); // created for the owner only: the file holds a secret
        try {
            Files.writeString(temp, toString(), StandardCharsets.UTF_8);
            try {
                Files.move(temp, real, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
            } catch (java.nio.file.AtomicMoveNotSupportedException ex) {
                Files.move(temp, real, StandardCopyOption.REPLACE_EXISTING);
            }
        } finally {
            Files.deleteIfExists(temp);
        }
    }

    /** The value without quotes, or {@code fallback} when the key is missing. {@code section} is "" for the top of the file. */
    public String get(String section, String key, String fallback) {
        int at = find(section, key);
        if (at < 0) {
            return fallback;
        }
        Matcher m = PAIR.matcher(lines.get(at));
        return m.matches() ? unquote(m.group(4).substring(0, valueEnd(m.group(4))).trim()) : fallback;
    }

    public boolean getBoolean(String section, String key, boolean fallback) {
        String value = get(section, key, null);
        return value == null ? fallback : "true".equals(value);
    }

    public int getInt(String section, String key, int fallback) {
        try {
            return Integer.parseInt(get(section, key, "").replace("_", ""));
        } catch (NumberFormatException ex) {
            return fallback;
        }
    }

    public PumpkinToml set(String section, String key, boolean value) {
        return setRaw(section, key, String.valueOf(value));
    }

    public PumpkinToml set(String section, String key, int value) {
        return setRaw(section, key, String.valueOf(value));
    }

    public PumpkinToml set(String section, String key, String value) {
        return setRaw(section, key, quote(value));
    }

    private PumpkinToml setRaw(String section, String key, String raw) {
        int at = find(section, key);
        if (at >= 0) {
            Matcher m = PAIR.matcher(lines.get(at));
            if (m.matches()) {
                lines.set(at, m.group(1) + m.group(2) + m.group(3) + raw + m.group(4).substring(valueEnd(m.group(4))));
            }
            return this;
        }
        String pair = key + " = " + raw;
        if (section.isEmpty()) {
            lines.add(0, pair);
            return this;
        }
        for (int i = 0; i < lines.size(); i++) {
            Matcher m = SECTION.matcher(lines.get(i));
            if (m.matches() && m.group(1).equals(section)) {
                lines.add(i + 1, pair);
                return this;
            }
        }
        while (!lines.isEmpty() && lines.get(lines.size() - 1).isBlank()) {
            lines.remove(lines.size() - 1);
        }
        lines.addAll(List.of("", "[" + section + "]", pair, ""));
        return this;
    }

    private int find(String section, String key) {
        String current = "";
        for (int i = 0; i < lines.size(); i++) {
            Matcher s = SECTION.matcher(lines.get(i));
            if (s.matches()) {
                current = s.group(1);
                continue;
            }
            Matcher p = PAIR.matcher(lines.get(i));
            if (current.equals(section) && p.matches() && p.group(2).equals(key)) {
                return i;
            }
        }
        return -1;
    }

    /** Where the value ends: before the blanks in front of a comment, or at the end of the line. */
    private static int valueEnd(String text) {
        char quote = 0;
        int end = text.length();
        for (int i = 0; i < text.length(); i++) {
            char c = text.charAt(i);
            if (quote != 0) {
                if (c == '\\' && quote == '"') {
                    i++;
                } else if (c == quote) {
                    quote = 0;
                }
            } else if (c == '"' || c == '\'') {
                quote = c;
            } else if (c == '#') {
                end = i;
                break;
            }
        }
        while (end > 0 && Character.isWhitespace(text.charAt(end - 1))) {
            end--;
        }
        return end;
    }

    static String quote(String value) {
        StringBuilder out = new StringBuilder("\"");
        for (char c : (value == null ? "" : value).toCharArray()) {
            switch (c) {
                case '"' -> out.append("\\\"");
                case '\\' -> out.append("\\\\");
                case '\n' -> out.append("\\n");
                case '\r' -> out.append("\\r");
                case '\t' -> out.append("\\t");
                default -> {
                    if (c < 0x20 || c == 0x7f) {
                        out.append(String.format("\\u%04X", (int) c));
                    } else {
                        out.append(c);
                    }
                }
            }
        }
        return out.append('"').toString();
    }

    private static String unquote(String raw) {
        if (raw.length() >= 2 && raw.startsWith("'") && raw.endsWith("'")) {
            return raw.substring(1, raw.length() - 1);
        }
        if (raw.length() < 2 || !raw.startsWith("\"") || !raw.endsWith("\"")) {
            return raw;
        }
        StringBuilder out = new StringBuilder();
        for (int i = 1; i < raw.length() - 1; i++) {
            char c = raw.charAt(i);
            if (c != '\\' || i + 1 >= raw.length() - 1) {
                out.append(c);
                continue;
            }
            char next = raw.charAt(++i);
            switch (next) {
                case 'n' -> out.append('\n');
                case 'r' -> out.append('\r');
                case 't' -> out.append('\t');
                case 'u' -> {
                    if (i + 4 < raw.length()) {
                        try {
                            out.append((char) Integer.parseInt(raw.substring(i + 1, i + 5), 16));
                            i += 4;
                        } catch (NumberFormatException ex) {
                            out.append("\\u");
                        }
                    }
                }
                default -> out.append(next);
            }
        }
        return out.toString();
    }

    @Override
    public String toString() {
        return String.join(newline, lines);
    }
}
