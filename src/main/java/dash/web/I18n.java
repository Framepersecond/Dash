package dash.web;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.zip.CRC32;

/**
 * Interface language support shared by Dash, ForgeDash, FabricDash and NeoDash.
 *
 * <p>Pages are authored in English. A small browser runtime ({@code web/dash-i18n.js}) translates visible text,
 * placeholders, titles and tooltips with one dictionary per language ({@code web/i18n/<code>.json}, a flat
 * "English text" to "translation" object; {@code {0}}, {@code {1}} mark dynamic parts). Dictionaries are served as
 * immutable, content-hashed assets, so a page only downloads the language of the signed-in user once.
 *
 * <p>Which language applies: the user's saved choice, otherwise the {@code dash_lang} cookie (set by the language
 * switcher, also before sign-in), otherwise the browser's {@code Accept-Language}, otherwise English.
 */
public final class I18n {

    public static final String DEFAULT_LANGUAGE = "en";
    /** Stored value meaning "follow the browser". */
    public static final String AUTO = "auto";
    public static final String COOKIE = "dash_lang";

    /** Supported languages (code to native name); the order is the order of the pickers. */
    public static final Map<String, String> SUPPORTED;
    static {
        LinkedHashMap<String, String> m = new LinkedHashMap<>();
        m.put("en", "English");
        m.put("de", "Deutsch");
        m.put("es", "Español");
        m.put("fr", "Français");
        m.put("it", "Italiano");
        m.put("pt", "Português");
        m.put("nl", "Nederlands");
        m.put("pl", "Polski");
        m.put("tr", "Türkçe");
        m.put("ru", "Русский");
        m.put("zh", "简体中文");
        m.put("zh-tw", "繁體中文");
        m.put("ja", "日本語");
        m.put("ko", "한국어");
        SUPPORTED = Collections.unmodifiableMap(m);
    }

    private static final Map<String, byte[]> DICTIONARIES = new ConcurrentHashMap<>();
    private static final Map<String, String> HASHES = new ConcurrentHashMap<>();
    private static volatile byte[] runtime;
    private static volatile String runtimeHash;

    private I18n() {
    }

    // ------------------------------------------------------------------ language codes

    /** Maps any user-supplied code ("de_DE", "zh-Hant", "PT-br") to a supported code, else English. */
    public static String normalize(String code) {
        if (code == null) {
            return DEFAULT_LANGUAGE;
        }
        String c = code.trim().toLowerCase(Locale.ROOT).replace('_', '-');
        if (c.isEmpty()) {
            return DEFAULT_LANGUAGE;
        }
        if (SUPPORTED.containsKey(c)) {
            return c;
        }
        if (c.startsWith("zh")) {
            return c.contains("hant") || c.endsWith("-tw") || c.endsWith("-hk") || c.endsWith("-mo") ? "zh-tw" : "zh";
        }
        int cut = c.indexOf('-');
        String base = cut > 0 ? c.substring(0, cut) : c;
        return SUPPORTED.containsKey(base) ? base : DEFAULT_LANGUAGE;
    }

    /** Like {@link #normalize} but keeps "auto" (follow the browser) for stored preferences. */
    public static String normalizePreference(String code) {
        return code != null && code.trim().equalsIgnoreCase(AUTO) ? AUTO : normalize(code);
    }

    /** First supported language of an Accept-Language header, or null when none matches. */
    public static String fromAcceptLanguage(String header) {
        if (header == null || header.isBlank()) {
            return null;
        }
        String best = null;
        double bestQ = -1;
        for (String part : header.split(",")) {
            String[] bits = part.trim().split(";");
            String tag = bits[0].trim();
            if (tag.isEmpty() || tag.equals("*")) {
                continue;
            }
            double q = 1;
            for (int i = 1; i < bits.length; i++) {
                String b = bits[i].trim();
                if (b.startsWith("q=")) {
                    try {
                        q = Double.parseDouble(b.substring(2));
                    } catch (NumberFormatException ignored) {
                        q = 0;
                    }
                }
            }
            String n = normalize(tag);
            boolean matched = !n.equals(DEFAULT_LANGUAGE) || tag.toLowerCase(Locale.ROOT).startsWith("en");
            if (matched && q > bestQ) {
                best = n;
                bestQ = q;
            }
        }
        return best;
    }

    /** Value of the language cookie, or null. */
    public static String fromCookies(String cookieHeader) {
        if (cookieHeader == null) {
            return null;
        }
        for (String part : cookieHeader.split(";")) {
            String p = part.trim();
            if (p.startsWith(COOKIE + "=")) {
                String v = p.substring(COOKIE.length() + 1).trim().toLowerCase(Locale.ROOT);
                if (SUPPORTED.containsKey(v)) {
                    return v;
                }
            }
        }
        return null;
    }

    /**
     * Picks the language for one request.
     *
     * @param saved the signed-in user's saved choice ("auto", a code, or null/blank when unset or signed out)
     */
    public static String resolve(String saved, String cookieHeader, String acceptLanguage) {
        if (saved != null && !saved.isBlank() && !saved.trim().equalsIgnoreCase(AUTO)) {
            return normalize(saved);
        }
        String cookie = fromCookies(cookieHeader);
        if (cookie != null) {
            return cookie;
        }
        String browser = fromAcceptLanguage(acceptLanguage);
        return browser != null ? browser : DEFAULT_LANGUAGE;
    }

    // ------------------------------------------------------------------ markup

    /** Options of the language picker; {@code current} may be a code or "auto". */
    public static String optionsHtml(String current) {
        String cur = normalizePreference(current);
        StringBuilder sb = new StringBuilder();
        sb.append("<option value=\"").append(AUTO).append("\"").append(AUTO.equals(cur) ? " selected" : "")
                .append(">Automatic (browser language)</option>");
        for (Map.Entry<String, String> e : SUPPORTED.entrySet()) {
            sb.append("<option value=\"").append(e.getKey()).append("\"")
                    .append(e.getKey().equals(cur) ? " selected" : "")
                    .append(">").append(e.getValue()).append("</option>");
        }
        return sb.toString();
    }

    /** Head markup that loads the translator and (for languages other than English) the dictionary. */
    public static String translatorScript(String currentCode) {
        String lang = normalize(currentCode);
        StringBuilder sb = new StringBuilder();
        sb.append("<script>window.__dashLang=\"").append(lang).append("\";window.__dashLangs=")
                .append(languagesJson()).append(";</script>\n");
        if (!DEFAULT_LANGUAGE.equals(lang) && dictionary(lang).length > 0) {
            sb.append("<script src=\"").append(dictionaryPath(lang)).append("\"></script>\n");
        }
        sb.append("<script src=\"").append(runtimePath()).append("\"></script>\n");
        return sb.toString();
    }

    private static String languagesJson() {
        StringBuilder sb = new StringBuilder("[");
        boolean first = true;
        for (Map.Entry<String, String> e : SUPPORTED.entrySet()) {
            if (!first) {
                sb.append(',');
            }
            first = false;
            sb.append("[\"").append(e.getKey()).append("\",\"").append(e.getValue()).append("\"]");
        }
        return sb.append(']').toString();
    }

    // ------------------------------------------------------------------ assets

    public static final String ASSET_PREFIX = "/assets/i18n/";

    public static String runtimePath() {
        loadRuntime();
        return "/assets/dash-i18n-" + runtimeHash + ".js";
    }

    public static String dictionaryPath(String lang) {
        dictionary(lang);
        return ASSET_PREFIX + lang + "-" + HASHES.getOrDefault(lang, "0") + ".js";
    }

    public static byte[] runtime() {
        loadRuntime();
        return runtime;
    }

    /** JavaScript body of a dictionary asset request path such as /assets/i18n/de-1a2b3c.js; empty when unknown. */
    public static byte[] dictionaryForPath(String path) {
        if (path == null || !path.startsWith(ASSET_PREFIX) || !path.endsWith(".js")) {
            return new byte[0];
        }
        String name = path.substring(ASSET_PREFIX.length(), path.length() - 3);
        int dash = name.lastIndexOf('-');
        String lang = dash > 0 ? name.substring(0, dash) : name;
        return SUPPORTED.containsKey(lang) ? dictionary(lang) : new byte[0];
    }

    private static byte[] dictionary(String lang) {
        if (DEFAULT_LANGUAGE.equals(lang) || !SUPPORTED.containsKey(lang)) {
            return new byte[0];
        }
        return DICTIONARIES.computeIfAbsent(lang, l -> {
            byte[] json = read("web/i18n/" + l + ".json");
            if (json.length == 0) {
                HASHES.put(l, "0");
                return json;
            }
            byte[] head = "window.__dashI18n=".getBytes(StandardCharsets.UTF_8);
            byte[] tail = ";\n".getBytes(StandardCharsets.UTF_8);
            byte[] all = new byte[head.length + json.length + tail.length];
            System.arraycopy(head, 0, all, 0, head.length);
            System.arraycopy(json, 0, all, head.length, json.length);
            System.arraycopy(tail, 0, all, head.length + json.length, tail.length);
            HASHES.put(l, hash(all));
            return all;
        });
    }

    private static void loadRuntime() {
        if (runtime == null) {
            synchronized (I18n.class) {
                if (runtime == null) {
                    byte[] body = read("web/dash-i18n.js");
                    runtimeHash = hash(body);
                    runtime = body;
                }
            }
        }
    }

    private static String hash(byte[] body) {
        CRC32 crc = new CRC32();
        crc.update(body);
        return Long.toHexString(crc.getValue());
    }

    private static byte[] read(String resource) {
        try (InputStream in = I18n.class.getClassLoader().getResourceAsStream(resource)) {
            return in == null ? new byte[0] : in.readAllBytes();
        } catch (IOException ignored) {
            return new byte[0];
        }
    }
}
