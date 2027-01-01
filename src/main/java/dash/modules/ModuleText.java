package dash.modules;

import dash.modules.ModuleExpr.Problem;

import java.util.ArrayList;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Text with formulas in braces and colours: {@code &aWelcome {player.name}!}. Colours are {@code &a}, {@code &l} and
 * {@code &#ff8800}. Only what the module or its settings wrote is coloured; text of players stays plain, because it never contains
 * the internal colour sign. A text that begins with {@code {?formula}} only exists while the formula is true.
 */
public final class ModuleText {
    private static final String CODES = "0123456789abcdefklmnorABCDEFKLMNOR";

    /** {@code [[label|/command]]} or {@code [[label|https://...]]}: text a player can click. */
    private static final Pattern LINK = Pattern.compile("\\[\\[([^|\\[\\]]{1,200})\\|(/[^\\[\\]]{1,200}|https?://[^\\s\\[\\]]{1,300})]]");
    private static final Pattern MARKED = Pattern.compile("\uE000([^\uE000-\uE002]*)\uE001([^\uE000-\uE002]*)\uE002");

    /** A part of a finished text; {@code click} is a command, an address or null. */
    public record Piece(String text, String click) {
    }

    private final String source;
    private final List<Object> parts; // String or ModuleExpr
    private ModuleExpr when;

    private ModuleText(String source, List<Object> parts) {
        this.source = source;
        this.parts = parts;
    }

    public static ModuleText parse(String text) {
        String s = text == null ? "" : text;
        if (s.length() > 4000) {
            throw new Problem("a text is longer than 4000 characters");
        }
        String source = s;
        s = LINK.matcher(s).replaceAll("\uE000$1\uE001$2\uE002");
        ModuleExpr when = null;
        if (s.startsWith("{?")) {
            int end = end(s, 2);
            if (end < 0) {
                throw new Problem("a '{' is not closed in '" + ModuleExpr.shorten(s) + "'");
            }
            when = ModuleExpr.parse(s.substring(2, end));
            s = s.substring(end + 1);
        }
        List<Object> parts = new ArrayList<>();
        StringBuilder plain = new StringBuilder();
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            if (c == '{' && s.startsWith("{{", i)) {
                plain.append('{');
                i++;
            } else if (c == '{') {
                int end = end(s, i + 1);
                if (end < 0) {
                    throw new Problem("a '{' is not closed in '" + ModuleExpr.shorten(s) + "'");
                }
                if (!plain.isEmpty()) {
                    parts.add(colors(plain.toString()));
                    plain.setLength(0);
                }
                parts.add(ModuleExpr.parse(s.substring(i + 1, end)));
                i = end;
            } else {
                plain.append(c);
            }
        }
        if (!plain.isEmpty()) {
            parts.add(colors(plain.toString()));
        }
        ModuleText out = new ModuleText(source, parts);
        out.when = when;
        return out;
    }

    /** The closing brace, skipping quoted texts. */
    private static int end(String s, int from) {
        char quote = 0;
        for (int i = from; i < s.length(); i++) {
            char c = s.charAt(i);
            if (quote != 0) {
                quote = c == quote ? 0 : quote;
            } else if (c == '\'' || c == '"') {
                quote = c;
            } else if (c == '}') {
                return i;
            }
        }
        return -1;
    }

    /** False: the condition in front of this text is not met, so the whole line is left out. */
    boolean shown(ModuleExpr.Scope scope) {
        if (when == null) {
            return true;
        }
        long before = ModuleExpr.startClock(false);
        try {
            return ModuleExpr.truthy(when.eval(scope));
        } finally {
            ModuleExpr.stopClock(before);
        }
    }

    public List<ModuleExpr> formulas() {
        List<ModuleExpr> out = new ArrayList<>();
        if (when != null) {
            out.add(when);
        }
        for (Object part : parts) {
            if (part instanceof ModuleExpr e) {
                out.add(e);
            }
        }
        return out;
    }

    /** The text before the first formula. */
    public String fixedStart() {
        return parts.isEmpty() ? "" : parts.get(0) instanceof String s ? s : "";
    }

    public String render(ModuleExpr.Scope scope) {
        return render(scope, false);
    }

    /**
     * For a console command: inserted values lose everything that could change the command around them (line breaks, quotes,
     * selectors such as {@code @a}, colours).
     */
    public String renderCommand(ModuleExpr.Scope scope) {
        return strip(render(scope, true)).trim();
    }

    private String render(ModuleExpr.Scope scope, boolean command) {
        long before = ModuleExpr.startClock(false);
        try {
            return fill(scope, command);
        } finally {
            ModuleExpr.stopClock(before);
        }
    }

    private String fill(ModuleExpr.Scope scope, boolean command) {
        StringBuilder out = new StringBuilder();
        if (when != null && !ModuleExpr.truthy(when.eval(scope))) {
            return "";
        }
        for (Object part : parts) {
            ModuleExpr.work();
            if (part instanceof ModuleExpr e) {
                String value = ModuleExpr.text(e.eval(scope));
                out.append(command ? strip(value).replaceAll("[\\p{Cntrl}@\"'\\\\{}\\[\\]]", "") : value);
            } else {
                out.append(part);
            }
            if (out.length() > ModuleExpr.MAX_TEXT) {
                throw new Problem("a text is longer than " + ModuleExpr.MAX_TEXT + " characters");
            }
        }
        return out.toString();
    }

    @Override
    public String toString() {
        return source;
    }

    /** Turns {@code &a} and {@code &#rrggbb} into the internal form (the section sign the game uses). */
    static String colors(String text) {
        if (text.indexOf('&') < 0) {
            return text;
        }
        StringBuilder out = new StringBuilder(text.length() + 16);
        for (int i = 0; i < text.length(); i++) {
            char c = text.charAt(i);
            if (c == '&' && i + 1 < text.length()) {
                char next = text.charAt(i + 1);
                if (next == '#' && i + 8 <= text.length() && text.substring(i + 2, i + 8).matches("[0-9a-fA-F]{6}")) {
                    out.append("§x");
                    for (int k = i + 2; k < i + 8; k++) {
                        out.append('§').append(text.charAt(k));
                    }
                    i += 7;
                    continue;
                }
                if (CODES.indexOf(next) >= 0) {
                    out.append('§').append(Character.toLowerCase(next));
                    i++;
                    continue;
                }
            }
            out.append(c);
        }
        return out.toString();
    }

    /** Without colours; also what makes text of players safe. */
    public static String strip(String text) {
        return MARKED.matcher(text).replaceAll("$1").replaceAll("§x(§[0-9a-fA-F]){6}|§[0-9a-zA-Z]", "").replaceAll("[§\uE000-\uE002]", "");
    }

    /** Any value as text without colours and links. */
    public static String plain(Object value) {
        return strip(ModuleExpr.text(value));
    }

    /** Splits a finished text at its links. Every piece starts with the colours that apply there. */
    public static List<Piece> pieces(String text) {
        List<Piece> out = new ArrayList<>();
        String colors = "";
        int from = 0;
        Matcher m = MARKED.matcher(text);
        while (m.find()) {
            if (m.start() > from) {
                out.add(new Piece(colors + text.substring(from, m.start()), null));
                colors = active(out.get(out.size() - 1).text());
            }
            out.add(new Piece(colors + m.group(1), m.group(2)));
            colors = active(out.get(out.size() - 1).text());
            from = m.end();
        }
        if (from < text.length() || out.isEmpty()) {
            out.add(new Piece(colors + text.substring(from), null));
        }
        return out;
    }

    /** The colour codes that are still open at the end of a text. */
    private static String active(String text) {
        String color = "";
        String style = "";
        for (int i = 0; i + 1 < text.length(); i++) {
            if (text.charAt(i) != '§') {
                continue;
            }
            char c = Character.toLowerCase(text.charAt(i + 1));
            if (c == 'x' && i + 14 <= text.length()) {
                color = text.substring(i, i + 14);
                style = "";
                i += 13;
            } else if ("klmno".indexOf(c) >= 0) {
                style += "§" + c;
                i++;
            } else {
                color = c == 'r' ? "" : "§" + c;
                style = "";
                i++;
            }
        }
        return color + style;
    }
}
