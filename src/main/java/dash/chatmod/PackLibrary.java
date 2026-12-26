package dash.chatmod;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * The word packs: plain text files, one per language, bundled in the jar ({@code /chatmod/packs/<lang>.txt}) and optionally
 * replaced by a file of the same name in the module's {@code packs} folder (the file with the higher {@code version} wins, so an
 * update can ship in a new jar or be dropped in by hand without touching the owner's own rules).
 *
 * <pre>
 * version: 3
 * lang: de
 * name: Deutsch
 * [strong:2]        category and severity 1 (mild) to 3 (severe)
 * word              a whole word (also when written with digits, symbols, look-alike letters, spaced out or stretched)
 * stem*             a word with any ending (stem of an inflected word)
 * *root*            hidden inside longer words (strict mode only)
 * two words         a phrase (consecutive words)
 * [safe]            harmless words that must never match (word, or stem*)
 * </pre>
 * Platform free.
 */
public final class PackLibrary {
    private PackLibrary() {
    }

    /** Language code to its name in that language. */
    public static final Map<String, String> LANGUAGES = new LinkedHashMap<>();

    static {
        LANGUAGES.put("de", "Deutsch");
        LANGUAGES.put("en", "English");
        LANGUAGES.put("fr", "Français");
        LANGUAGES.put("es", "Español");
        LANGUAGES.put("it", "Italiano");
        LANGUAGES.put("pt", "Português");
        LANGUAGES.put("pl", "Polski");
        LANGUAGES.put("nl", "Nederlands");
        LANGUAGES.put("tr", "Türkçe");
        LANGUAGES.put("ru", "Русский");
    }

    public static final int MAX_FILE_BYTES = 400_000;
    public static final int MAX_TERMS = 6000;

    /** One term with where it belongs. {@code kind}: WORD, STEM, ROOT or PHRASE. */
    public record Term(String text, Presets.Category category, int severity, Kind kind) {
    }

    public enum Kind { WORD, STEM, ROOT, PHRASE }

    public record Pack(String lang, String name, int version, List<Term> terms, List<String> safe, String source) {
        public int count() {
            return terms.size();
        }
    }

    /** Reads one pack; null when the text is not a pack. */
    public static Pack parse(String text, String source) {
        if (text == null) {
            return null;
        }
        int version = 0;
        String lang = null;
        String name = null;
        List<Term> terms = new ArrayList<>();
        List<String> safe = new ArrayList<>();
        Presets.Category category = null;
        int severity = 1;
        boolean inSafe = false;
        for (String raw : text.split("\\r?\\n")) {
            String line = raw.strip();
            if (line.isEmpty() || line.startsWith("#")) {
                continue;
            }
            if (line.startsWith("[") && line.endsWith("]")) {
                String head = line.substring(1, line.length() - 1).strip().toLowerCase(Locale.ROOT);
                if (head.equals("safe")) {
                    inSafe = true;
                    category = null;
                    continue;
                }
                inSafe = false;
                String[] parts = head.split(":");
                category = Presets.Category.of(parts[0]);
                try {
                    severity = parts.length > 1 ? Math.max(1, Math.min(3, Integer.parseInt(parts[1].strip()))) : 1;
                } catch (NumberFormatException ex) {
                    severity = 1;
                }
                continue;
            }
            if (category == null && !inSafe) {
                int colon = line.indexOf(':');
                if (colon > 0) {
                    String key = line.substring(0, colon).strip().toLowerCase(Locale.ROOT);
                    String value = line.substring(colon + 1).strip();
                    switch (key) {
                        case "version" -> {
                            try {
                                version = Integer.parseInt(value);
                            } catch (NumberFormatException ignored) {
                                version = 0;
                            }
                        }
                        case "lang" -> lang = value.toLowerCase(Locale.ROOT);
                        case "name" -> name = value;
                        default -> { }
                    }
                }
                continue;
            }
            if (terms.size() + safe.size() >= MAX_TERMS) {
                break;
            }
            if (inSafe) {
                safe.add(line.toLowerCase(Locale.ROOT));
                continue;
            }
            Kind kind = Kind.WORD;
            String word = line;
            if (word.startsWith("*") && word.endsWith("*") && word.length() > 2) {
                kind = Kind.ROOT;
                word = word.substring(1, word.length() - 1);
            } else if (word.endsWith("*")) {
                kind = Kind.STEM;
                word = word.substring(0, word.length() - 1);
            } else if (word.indexOf(' ') > 0) {
                kind = Kind.PHRASE;
            }
            if (word.length() >= 2 && word.length() <= 60) {
                terms.add(new Term(word.toLowerCase(Locale.ROOT), category, severity, kind));
            }
        }
        if (lang == null || !LANGUAGES.containsKey(lang)) {
            return null;
        }
        return new Pack(lang, name == null ? LANGUAGES.get(lang) : name, version, List.copyOf(terms), List.copyOf(safe), source);
    }

    /** The bundled pack of a language, or null. */
    public static Pack bundled(String lang) {
        if (!LANGUAGES.containsKey(lang)) {
            return null;
        }
        try (InputStream in = PackLibrary.class.getResourceAsStream("/chatmod/packs/" + lang + ".txt")) {
            if (in == null) {
                return null;
            }
            return parse(new String(in.readNBytes(MAX_FILE_BYTES), StandardCharsets.UTF_8), "bundled");
        } catch (IOException ex) {
            return null;
        }
    }

    /** Every language: the bundled pack, or the file in {@code overrideDir} when its version is higher. */
    public static Map<String, Pack> load(Path overrideDir) {
        Map<String, Pack> out = new LinkedHashMap<>();
        for (String lang : LANGUAGES.keySet()) {
            Pack pack = bundled(lang);
            if (overrideDir != null) {
                Path file = overrideDir.resolve(lang + ".txt");
                try {
                    if (Files.isRegularFile(file) && Files.size(file) <= MAX_FILE_BYTES) {
                        Pack custom = parse(Files.readString(file, StandardCharsets.UTF_8), "file");
                        if (custom != null && custom.lang().equals(lang) && (pack == null || custom.version() > pack.version())) {
                            pack = custom;
                        }
                    }
                } catch (IOException | RuntimeException ignored) {
                    // a damaged file is ignored: the bundled pack stays
                }
            }
            if (pack != null) {
                out.put(lang, pack);
            }
        }
        return out;
    }
}
