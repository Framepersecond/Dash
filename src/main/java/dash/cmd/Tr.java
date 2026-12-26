package dash.cmd;

import dash.mcp.McpJson;
import dash.web.I18n;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.HashMap;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Translation of the in-game interface, on the same mechanism as the web panel: the English sentence is the key,
 * {@code {0}}, {@code {1}} mark dynamic parts, one flat JSON dictionary per language. In-game text first looks into
 * {@code web/i18n/ingame/<code>.json} (texts that only exist in chat) and then into the panel's own
 * {@code web/i18n/<code>.json}, so words like "Updates" or "Backups" are translated once for both. The language is the
 * player's client language; anything unknown falls back to English.
 */
public final class Tr {
    private static final Map<String, Map<String, String>> CACHE = new ConcurrentHashMap<>();
    public static final Tr EN = new Tr(I18n.DEFAULT_LANGUAGE, Map.of());

    private final String lang;
    private final Map<String, String> dictionary;

    private Tr(String lang, Map<String, String> dictionary) {
        this.lang = lang;
        this.dictionary = dictionary;
    }

    /** The translator for a client locale such as {@code de_de}, {@code de-DE} or {@code en_US}. */
    public static Tr of(String locale) {
        String code = I18n.normalize(locale);
        if (I18n.DEFAULT_LANGUAGE.equals(code)) {
            return EN;
        }
        return new Tr(code, CACHE.computeIfAbsent(code, Tr::load));
    }

    /** A translator over an explicit dictionary (tests). */
    public static Tr withDictionary(String lang, Map<String, String> dictionary) {
        return new Tr(lang, dictionary == null ? Map.of() : dictionary);
    }

    public String language() {
        return lang;
    }

    /** The text in this language, with {@code {n}} replaced by the arguments. */
    public String t(String english, Object... args) {
        String text = dictionary.get(english);
        if (text == null || text.isEmpty()) {
            text = english;
        }
        return args == null || args.length == 0 ? text : fill(text, args);
    }

    /** Replaces {@code {0}}... in order of index; unknown placeholders stay as they are. */
    public static String fill(String text, Object... args) {
        StringBuilder out = new StringBuilder(text.length() + 16);
        int i = 0;
        while (i < text.length()) {
            char c = text.charAt(i);
            if (c == '{') {
                int close = text.indexOf('}', i);
                if (close > i + 1 && close - i <= 3) {
                    String index = text.substring(i + 1, close);
                    if (index.chars().allMatch(Character::isDigit)) {
                        int n = Integer.parseInt(index);
                        if (n < args.length) {
                            out.append(args[n]);
                            i = close + 1;
                            continue;
                        }
                    }
                }
            }
            out.append(c);
            i++;
        }
        return out.toString();
    }

    private static Map<String, String> load(String code) {
        Map<String, String> merged = new HashMap<>();
        merge(merged, "web/i18n/" + code + ".json");
        merge(merged, "web/i18n/ingame/" + code + ".json");
        return merged;
    }

    private static void merge(Map<String, String> into, String resource) {
        try (InputStream in = Tr.class.getClassLoader().getResourceAsStream(resource)) {
            if (in == null) {
                return;
            }
            Map<String, Object> parsed = McpJson.parseObject(new String(in.readAllBytes(), StandardCharsets.UTF_8));
            for (Map.Entry<String, Object> e : parsed.entrySet()) {
                if (e.getValue() instanceof String s && !s.isEmpty()) {
                    into.put(e.getKey(), s);
                }
            }
        } catch (IOException | RuntimeException ignored) {
            // a missing or damaged dictionary means English, never a broken command
        }
    }
}
