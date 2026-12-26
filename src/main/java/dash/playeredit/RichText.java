package dash.playeredit;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * Item names and lore as colored runs, platform free. Admins type {@code &} codes ({@code &6Gold &lbold}, {@code &#ff8800}
 * for any color, {@code &r} to reset); the platform turns the runs into the game's own text components, and the panel draws the
 * runs back (what the game reports for an item is converted to runs by the platform, so the same drawing code serves both).
 *
 * <p>Italic is tri-state on purpose: {@code null} means "not set", and the game then shows custom names and lore in italics.
 * Text typed in the panel always sets it ({@code false} unless {@code &o}), so a typed name looks as typed.
 */
public final class RichText {
    public static final int MAX_NAME = 120;
    public static final int MAX_LORE_LINES = 32;
    public static final int MAX_LORE_LINE = 200;

    private static final String CODES = "0123456789abcdef";
    private static final String[] HEX = {"#000000", "#0000aa", "#00aa00", "#00aaaa", "#aa0000", "#aa00aa", "#ffaa00", "#aaaaaa",
            "#555555", "#5555ff", "#55ff55", "#55ffff", "#ff5555", "#ff55ff", "#ffff55", "#ffffff"};

    private RichText() {
    }

    /** One piece of text with one style; {@code color} is {@code #rrggbb} or empty for none. */
    public record Run(String text, String color, boolean bold, Boolean italic, boolean underlined, boolean strikethrough, boolean obfuscated) {
        public Run {
            text = text == null ? "" : text;
            color = color == null ? "" : color;
        }

        public static Run plain(String text) {
            return new Run(text, "", false, null, false, false, false);
        }

        /** The JSON shape the panel reads: short keys, flags only when set. */
        public Map<String, Object> json() {
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("t", text);
            if (!color.isEmpty()) {
                m.put("c", color);
            }
            if (bold) {
                m.put("b", 1);
            }
            if (italic != null) {
                m.put("i", italic ? 1 : 0);
            }
            if (underlined) {
                m.put("u", 1);
            }
            if (strikethrough) {
                m.put("s", 1);
            }
            if (obfuscated) {
                m.put("o", 1);
            }
            return m;
        }
    }

    /** {@code #rrggbb} of a legacy color code character, or null. */
    public static String legacyColor(char code) {
        int i = CODES.indexOf(Character.toLowerCase(code));
        return i < 0 ? null : HEX[i];
    }

    /**
     * Parses {@code &} codes into runs. {@code &&} is a literal ampersand and {@code §} counts like {@code &}. A color code
     * resets the decorations, as in the game's legacy format. Every run has italic set (false unless {@code &o}).
     */
    public static List<Run> parse(String text) {
        List<Run> out = new ArrayList<>();
        if (text == null || text.isEmpty()) {
            return out;
        }
        StringBuilder buf = new StringBuilder();
        String color = "";
        boolean bold = false;
        boolean italic = false;
        boolean underlined = false;
        boolean strike = false;
        boolean obfuscated = false;
        for (int i = 0; i < text.length(); i++) {
            char c = text.charAt(i);
            if ((c == '&' || c == '\u00a7') && i + 1 < text.length()) {
                char n = text.charAt(i + 1);
                if (c == '&' && n == '&') {
                    buf.append('&');
                    i++;
                    continue;
                }
                String hex = null;
                int skip = 1;
                if (n == '#' && isHex6(text, i + 2)) {
                    hex = "#" + text.substring(i + 2, i + 8).toLowerCase(Locale.ROOT);
                    skip = 7;
                } else if (legacyColor(n) != null) {
                    hex = legacyColor(n);
                }
                char lower = Character.toLowerCase(n);
                boolean format = lower == 'l' || lower == 'o' || lower == 'n' || lower == 'm' || lower == 'k' || lower == 'r';
                if (hex == null && !format) {
                    buf.append(c);
                    continue;
                }
                flush(out, buf, color, bold, italic, underlined, strike, obfuscated);
                i += skip;
                if (hex != null) {
                    color = hex;
                    bold = false;
                    italic = false;
                    underlined = false;
                    strike = false;
                    obfuscated = false;
                } else {
                    switch (lower) {
                        case 'l' -> bold = true;
                        case 'o' -> italic = true;
                        case 'n' -> underlined = true;
                        case 'm' -> strike = true;
                        case 'k' -> obfuscated = true;
                        default -> {
                            color = "";
                            bold = false;
                            italic = false;
                            underlined = false;
                            strike = false;
                            obfuscated = false;
                        }
                    }
                }
                continue;
            }
            buf.append(c);
        }
        flush(out, buf, color, bold, italic, underlined, strike, obfuscated);
        return out;
    }

    private static boolean isHex6(String s, int from) {
        if (from + 6 > s.length()) {
            return false;
        }
        for (int i = from; i < from + 6; i++) {
            if (Character.digit(s.charAt(i), 16) < 0) {
                return false;
            }
        }
        return true;
    }

    private static void flush(List<Run> out, StringBuilder buf, String color, boolean bold, boolean italic, boolean underlined, boolean strike, boolean obfuscated) {
        if (buf.length() == 0) {
            return;
        }
        out.add(new Run(buf.toString(), color, bold, italic, underlined, strike, obfuscated));
        buf.setLength(0);
    }

    /** The text of the runs without any styling. */
    public static String plain(List<Run> runs) {
        StringBuilder b = new StringBuilder();
        for (Run r : runs) {
            b.append(r.text());
        }
        return b.toString();
    }

    /** Runs as the JSON the panel reads. */
    public static List<Object> json(List<Run> runs) {
        List<Object> out = new ArrayList<>();
        for (Run r : runs) {
            out.add(r.json());
        }
        return out;
    }

    /** Lines of runs as JSON. */
    public static List<Object> jsonLines(List<List<Run>> lines) {
        List<Object> out = new ArrayList<>();
        for (List<Run> line : lines) {
            out.add(json(line));
        }
        return out;
    }

    /** The problem with a custom name typed in the panel, or null. */
    public static String nameProblem(String name) {
        if (name == null || name.isEmpty()) {
            return null;
        }
        if (hasControl(name, false)) {
            return "The name contains characters that are not allowed.";
        }
        if (plain(parse(name)).length() > MAX_NAME) {
            return "The name can have at most " + MAX_NAME + " characters.";
        }
        return null;
    }

    /** The problem with the lore lines typed in the panel, or null. */
    public static String loreProblem(List<String> lines) {
        if (lines.size() > MAX_LORE_LINES) {
            return "The lore can have at most " + MAX_LORE_LINES + " lines.";
        }
        for (String l : lines) {
            if (hasControl(l, false)) {
                return "The lore contains characters that are not allowed.";
            }
            if (plain(parse(l)).length() > MAX_LORE_LINE) {
                return "A lore line can have at most " + MAX_LORE_LINE + " characters.";
            }
        }
        return null;
    }

    static boolean hasControl(String s, boolean allowNewline) {
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            if (Character.isISOControl(c) && !(allowNewline && (c == '\n' || c == '\r'))) {
                return true;
            }
        }
        return false;
    }
}
