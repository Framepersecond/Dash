package dash.chatmod;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;

/**
 * Normal words of the ten languages, bundled with the plugin ({@code chatmod/common/<lang>.txt}, one word per line). The word
 * packs use them as a guard: a fuzzy step (dropped or doubled letters, a swapped vowel, joined pieces, a typo) never fires on a
 * text that is an ordinary word of any language, and a pack word that is an ordinary word of another active language does not
 * fire on its own. Words are stored in the canonical form of {@link Normalizer} so that both sides compare alike. Loaded once.
 * Platform free.
 */
public final class CommonWords {
    private static volatile Map<String, Set<String>> byLanguage;
    private static volatile Set<String> union;

    private CommonWords() {
    }

    private static synchronized void load() {
        if (byLanguage != null) {
            return;
        }
        Map<String, Set<String>> map = new HashMap<>();
        Set<String> all = new HashSet<>();
        for (String lang : PackLibrary.LANGUAGES.keySet()) {
            Set<String> words = new HashSet<>();
            try (InputStream in = CommonWords.class.getResourceAsStream("/chatmod/common/" + lang + ".txt")) {
                if (in != null) {
                    BufferedReader reader = new BufferedReader(new InputStreamReader(in, StandardCharsets.UTF_8));
                    String line;
                    while ((line = reader.readLine()) != null) {
                        String canon = Normalizer.canonWord(line.trim());
                        if (canon.length() >= 2) {
                            words.add(canon);
                        }
                    }
                }
            } catch (IOException ignored) {
                // a missing list only means fewer guards
            }
            map.put(lang, words);
            all.addAll(words);
        }
        union = all;
        byLanguage = map;
    }

    /** Ordinary words of one language (canonical form); empty for an unknown language. */
    public static Set<String> of(String lang) {
        load();
        return byLanguage.getOrDefault(lang, Set.of());
    }

    /** Ordinary words of every language together. */
    public static Set<String> all() {
        load();
        return union;
    }

    /** Count of distinct canonical words over all lists (for the memory report). */
    public static int size() {
        load();
        int n = 0;
        for (Set<String> s : byLanguage.values()) {
            n += s.size();
        }
        return n;
    }
}
