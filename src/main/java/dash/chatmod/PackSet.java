package dash.chatmod;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;

/**
 * The compiled, immutable form of the chosen word packs: hash lookups only (no regular expressions, no backtracking), so the cost
 * per message grows with the number of words in it, not with the number of terms. Built once when the settings change.
 * Platform free.
 *
 * <p>What each strictness adds, on top of what {@link Normalizer} already undoes (digits and symbols for letters, look-alike
 * letters, accents, zero-width characters, spaced-out letters, stretched letters):</p>
 * <ul>
 *   <li>relaxed: whole words only;</li>
 *   <li>balanced: word endings ({@code stem*}) and doubled or dropped letters;</li>
 *   <li>strict: one-letter typos (words of six letters or more, same first letter), roots hidden inside longer words, words
 *       written backwards, and words split over two messages.</li>
 * </ul>
 * Never matched: tokens without a letter (coordinates, "1337"), the harmless words of the pack's own {@code [safe]} list and the
 * owner's exceptions, names of players (the engine passes them).
 */
public final class PackSet {
    /** A word that matched, with everything the rule tester needs to explain why. */
    public record Found(Rule rule, int start, int end, String lang, Presets.Category category, int severity, String term, String how, String token,
                        String tokenCanon) {
        public String explain() {
            return "preset " + lang + " · " + category.label() + " · severity " + severity + " · \"" + term + "\" · found as \"" + token + "\" (" + how + ")";
        }
    }

    private record Entry(Rule rule, String lang, Presets.Category category, int severity, String text, String canon, int priority) {
    }

    private static final Set<String> FIRST_PERSON = Set.of("ich", "i", "ill", "je", "yo", "io", "eu", "ik", "ja", "\u044f");

    private record Phrase(Entry entry, String[] words) {
    }

    private final Presets.Settings settings;
    private final Map<String, Entry> exact = new HashMap<>();
    private final Map<String, Entry> stretch = new HashMap<>();
    private final Map<String, Entry> collapsed = new HashMap<>();
    private final Map<String, Entry> stems = new HashMap<>();
    private final Map<String, Entry> roots = new HashMap<>();
    private final Map<String, Entry> deletions = new HashMap<>();
    private final Map<String, Entry> reversed = new HashMap<>();
    /** Whole-word terms by length, for words with masked letters ("f*ck"): balanced and strict only. */
    /** Terms of seven or more letters with one vowel blanked ("sch*isse"): a swapped vowel ("schaisse") still finds the word. */
    private final Map<String, Entry> vowelSwap = new HashMap<>();
    private final Map<Integer, List<Entry>> byLength = new HashMap<>();
    private final Map<String, List<Phrase>> phrases = new HashMap<>();
    /** Active languages other than the term's own: their ordinary words make a pack word of another language ambiguous. */
    private final Map<String, Set<String>> activeCommon = new HashMap<>();
    private final Map<String, Set<String>> ownTerms = new HashMap<>();
    private final Set<String> safeWords = new HashSet<>();
    private final Set<String> safeStems = new HashSet<>();
    private final TreeSet<Integer> rootLengths = new TreeSet<>();
    private final Map<String, int[]> counts = new TreeMap<>();
    private int maxStem = 0;
    private int terms;

    private PackSet(Presets.Settings settings) {
        this.settings = settings;
    }

    public static PackSet empty() {
        return new PackSet(Presets.Settings.off());
    }

    public boolean isEmpty() {
        return terms == 0;
    }

    public int termCount() {
        return terms;
    }

    public Presets.Settings settings() {
        return settings;
    }

    /** Active terms per "lang/category" (array: terms, those that do something). For the preview. */
    public Map<String, int[]> counts() {
        return counts;
    }

    public static PackSet build(Map<String, PackLibrary.Pack> packs, Presets.Settings settings) {
        PackSet set = new PackSet(settings);
        if (!settings.active()) {
            return set;
        }
        Presets.Strictness level = settings.strictness();
        for (String lang : settings.languages()) {
            PackLibrary.Pack pack = packs.get(lang);
            if (pack == null) {
                continue;
            }
            set.activeCommon.put(lang, CommonWords.of(lang));
            Set<String> own = new HashSet<>();
            for (PackLibrary.Term term : pack.terms()) {
                if (term.kind() != PackLibrary.Kind.PHRASE) {
                    own.add(Normalizer.canonWord(term.text().endsWith("*") ? term.text().substring(0, term.text().length() - 1) : term.text()));
                }
            }
            set.ownTerms.put(lang, own);
        }
        for (String lang : settings.languages()) {
            PackLibrary.Pack pack = packs.get(lang);
            if (pack == null) {
                continue;
            }
            for (String safe : pack.safe()) {
                set.addSafe(safe);
            }
            Map<String, Rule> rules = new HashMap<>();
            for (PackLibrary.Term term : pack.terms()) {
                if (settings.disabled().contains(term.category())) {
                    continue;
                }
                Presets.Reaction reaction = Presets.reaction(settings.age(), term.category(), term.severity());
                if (reaction == null) {
                    continue;
                }
                String ruleId = "p-" + lang + "-" + term.category().key() + "-" + term.severity();
                Rule rule = rules.computeIfAbsent(ruleId, id -> new Rule(id, Rule.Kind.WORD, term.category().label(), reaction.action(), reaction.muteMinutes(),
                        reaction.action() == Rule.Action.MUTE || reaction.action() == Rule.Action.NOTIFY, true));
                set.add(level, rule, lang, term);
            }
        }
        for (String allow : settings.allow()) {
            set.safeWords.add(allow);
        }
        return set;
    }

    private void addSafe(String raw) {
        boolean stem = raw.endsWith("*");
        String canon = Normalizer.canonWord(stem ? raw.substring(0, raw.length() - 1) : raw);
        if (canon.length() >= 2) {
            (stem ? safeStems : safeWords).add(canon);
        }
    }

    private static boolean stronger(Entry candidate, Entry old) {
        return old == null || candidate.priority() > old.priority();
    }

    private static void put(Map<String, Entry> map, String key, Entry entry) {
        if (stronger(entry, map.get(key))) {
            map.put(key, entry);
        }
    }

    private void add(Presets.Strictness level, Rule rule, String lang, PackLibrary.Term term) {
        int priority = rule.action().ordinal() * 10 + term.severity();
        if (term.kind() == PackLibrary.Kind.PHRASE) {
            String[] parts = term.text().split("\\s+");
            String[] canon = new String[parts.length];
            for (int i = 0; i < parts.length; i++) {
                canon[i] = Normalizer.canonWord(parts[i]);
                if (canon[i].isEmpty()) {
                    return;
                }
            }
            Entry entry = new Entry(rule, lang, term.category(), term.severity(), term.text(), String.join(" ", canon), priority);
            phrases.computeIfAbsent(canon[0], k -> new ArrayList<>()).add(new Phrase(entry, canon));
            count(lang, term, true);
            return;
        }
        String canon = Normalizer.canonWord(term.text());
        if (canon.length() < 3) {
            return;
        }
        Entry entry = new Entry(rule, lang, term.category(), term.severity(), term.text(), canon, priority);
        if (ambiguous(canon, lang)) {
            // an ordinary word of another active language ("dick" is thick in German): only phrases that contain it count
            count(lang, term, false);
            return;
        }
        switch (term.kind()) {
            case ROOT -> {
                if (level != Presets.Strictness.STRICT || canon.length() < 5) {
                    count(lang, term, false);
                    return;
                }
                put(roots, canon, entry);
                rootLengths.add(canon.length());
            }
            case STEM -> {
                put(exact, canon, entry);
                put(stretch, Normalizer.collapse(canon), entry);
                if (level != Presets.Strictness.RELAXED) {
                    put(stems, canon, entry);
                    maxStem = Math.max(maxStem, canon.length());
                } else {
                    count(lang, term, true);
                    return;
                }
            }
            default -> {
                put(exact, canon, entry);
                put(stretch, Normalizer.collapse(canon), entry);
                if (level != Presets.Strictness.RELAXED) {
                    if (canon.length() >= 7 && canon.length() <= 24) {
                        for (int i = 0; i < canon.length(); i++) {
                            if (isVowel(canon.charAt(i))) {
                                put(vowelSwap, canon.substring(0, i) + '*' + canon.substring(i + 1), entry);
                            }
                        }
                    }
                    if (canon.length() >= 4 && canon.length() <= 24) {
                        byLength.computeIfAbsent(canon.length(), k -> new ArrayList<>()).add(entry);
                    }
                    String c = Normalizer.collapse(canon);
                    if (c.length() >= 4) {
                        put(collapsed, c, entry);
                    }
                }
                if (level == Presets.Strictness.STRICT) {
                    if (canon.length() >= 8 && canon.length() <= 20) {
                        put(deletions, canon, entry);
                        for (int i = 0; i < canon.length(); i++) {
                            put(deletions, canon.substring(0, i) + canon.substring(i + 1), entry);
                        }
                    }
                    if (canon.length() >= 5) {
                        put(reversed, new StringBuilder(canon).reverse().toString(), entry);
                    }
                }
            }
        }
        count(lang, term, true);
    }

    private boolean ambiguous(String canon, String lang) {
        for (Map.Entry<String, Set<String>> other : activeCommon.entrySet()) {
            if (!other.getKey().equals(lang) && other.getValue().contains(canon) && !ownTerms.getOrDefault(other.getKey(), Set.of()).contains(canon)) {
                return true;
            }
        }
        return false;
    }

    private void count(String lang, PackLibrary.Term term, boolean active) {
        int[] c = counts.computeIfAbsent(lang + "/" + term.category().key(), k -> new int[2]);
        c[0]++;
        if (active) {
            c[1]++;
            terms++;
        }
    }

    // ------------------------------------------------------------------ matching

    private boolean safe(String canon) {
        if (safeWords.contains(canon)) {
            return true;
        }
        if (safeStems.isEmpty()) {
            return false;
        }
        for (int i = 2; i <= canon.length(); i++) {
            if (safeStems.contains(canon.substring(0, i))) {
                return true;
            }
        }
        return false;
    }

    private static boolean isVowel(char c) {
        return c == 'a' || c == 'e' || c == 'i' || c == 'o' || c == 'u';
    }

    private static boolean hasLetter(String clean, int start, int end) {
        for (int i = start; i < end; i++) {
            if (Character.isLetter(clean.charAt(i))) {
                return true;
            }
        }
        return false;
    }

    /** What is different in the way the word was written ("" when nothing). */
    private static String disguise(String raw, String term) {
        String lower = raw.toLowerCase(Locale.ROOT);
        if (lower.equals(term)) {
            return "";
        }
        boolean symbols = false;
        boolean other = false;
        for (int i = 0; i < raw.length(); i++) {
            char c = raw.charAt(i);
            if (Character.isDigit(c) || c == '@' || c == '$' || c == '!' || c == '|' || c == '+') {
                symbols = true;
            } else if (c > 127) {
                other = true;
            }
        }
        if (symbols) {
            return "digits or symbols for letters";
        }
        if (other) {
            return "look-alike letters or accents";
        }
        return "";
    }

    private Found found(Entry e, Normalizer.Token t, String clean, String base) {
        String raw = clean.substring(t.start(), t.end());
        String how = base;
        String disguise = disguise(raw, e.text());
        if (t.fragments()) {
            how = "pieces of one word" + (base.equals("whole word") || base.equals("pieces of one word") ? "" : ", " + base);
        } else if (t.joined()) {
            how = "letters spaced out" + (base.equals("whole word") ? "" : ", " + base);
        }
        if (!disguise.isEmpty()) {
            how += ", " + disguise;
        }
        return new Found(e.rule(), t.start(), t.end(), e.lang(), e.category(), e.severity(), e.text(), how, raw, t.canon());
    }

    /** The pieces of a joined token ("an al yse") are all ordinary words, so nothing was hidden. */
    private static boolean piecesAreWords(String clean, Normalizer.Token t) {
        Set<String> words = CommonWords.all();
        int pieces = 0;
        int multi = 0;
        int from = -1;
        for (int i = t.start(); i <= t.end(); i++) {
            boolean letter = i < t.end() && Character.isLetterOrDigit(clean.charAt(i));
            if (letter && from < 0) {
                from = i;
            } else if (!letter && from >= 0) {
                if (i - from >= 2) {
                    if (!words.contains(Normalizer.canonWord(clean.substring(from, i)))) {
                        return false;
                    }
                    multi++;
                }
                pieces++;
                from = -1;
            }
        }
        return pieces >= 2 && multi >= 1;
    }

    private Found single(Normalizer.Token t, String clean) {
        String c = t.canon();
        Set<String> words = CommonWords.all();
        boolean relaxed = settings.strictness() == Presets.Strictness.RELAXED;
        Entry e;
        if (t.fragments()) {
            // pieces of one word ("fi ck"): only whole words count, never when it was only ordinary words next to each other
            if (relaxed || words.contains(c) || piecesAreWords(clean, t)) {
                return null;
            }
            e = exact.get(c);
            if (e == null) {
                e = collapsed.get(Normalizer.collapse(c));
            }
            return e == null ? null : found(e, t, clean, "pieces of one word");
        }
        e = exact.get(c);
        if (e != null) {
            return found(e, t, clean, "whole word");
        }
        if (words.contains(c)) {
            return null; // an ordinary word: no fuzzy step may turn it into something else
        }
        if (t.stretched()) {
            e = stretch.get(t.collapsed());
            if (e != null) {
                return found(e, t, clean, "stretched letters");
            }
        }
        if (!relaxed && c.length() >= 8 && c.length() <= 24 && !vowelSwap.isEmpty()) {
            for (int i = 0; i < c.length(); i++) {
                if (isVowel(c.charAt(i))) {
                    e = vowelSwap.get(c.substring(0, i) + '*' + c.substring(i + 1));
                    if (e != null) {
                        return found(e, t, clean, "a vowel swapped");
                    }
                }
            }
        }
        if (!relaxed && c.indexOf('v') >= 0) {
            e = exact.get(c.replace('v', 'u'));
            if (e != null) {
                return found(e, t, clean, "v for u");
            }
        }
        if (stems.isEmpty() && collapsed.isEmpty() && roots.isEmpty() && deletions.isEmpty() && reversed.isEmpty()) {
            return null;
        }
        if (!collapsed.isEmpty() && c.length() >= 4) {
            e = collapsed.get(Normalizer.collapse(c));
            if (e != null) {
                return found(e, t, clean, "doubled or missing letters");
            }
        }
        if (!stems.isEmpty()) {
            int top = Math.min(c.length(), maxStem);
            for (int len = 3; len <= top; len++) {
                e = stems.get(c.substring(0, len));
                if (e != null && c.length() - len <= 8) {
                    return found(e, t, clean, "word ending");
                }
            }
        }
        if (!deletions.isEmpty() && c.length() >= 8 && c.length() <= 21) {
            e = deletions.get(c);
            for (int i = 0; e == null && i < c.length(); i++) {
                e = deletions.get(c.substring(0, i) + c.substring(i + 1));
            }
            if (e != null && e.canon().charAt(0) == c.charAt(0) && Math.abs(e.canon().length() - c.length()) <= 1) {
                return found(e, t, clean, "one letter off");
            }
        }
        if (!reversed.isEmpty() && c.length() >= 5) {
            e = reversed.get(c);
            if (e != null) {
                return found(e, t, clean, "written backwards");
            }
        }
        if (!roots.isEmpty() && c.length() >= 6 && c.length() <= 40) {
            for (int len : rootLengths) {
                if (len > c.length()) {
                    break;
                }
                for (int i = 0; i + len <= c.length(); i++) {
                    e = roots.get(c.substring(i, i + len));
                    if (e != null) {
                        return found(e, t, clean, "hidden inside a longer word");
                    }
                }
            }
        }
        return null;
    }

    /** "f*ck", "sch**sse": the masked letters match any letter; at least two real letters stay, at most a third are hidden. */
    private Found masked(Normalizer.Token t, String clean) {
        String c = t.canon();
        int mask = 0;
        for (int i = 0; i < c.length(); i++) {
            if (c.charAt(i) == '?') {
                mask++;
            }
        }
        int letters = c.length() - mask;
        if (mask == 0 || letters < 2 || mask > Math.max(1, c.length() / 3)) {
            return null;
        }
        List<Entry> candidates = byLength.get(c.length());
        if (candidates == null) {
            return null;
        }
        Entry best = null;
        outer:
        for (Entry e : candidates) {
            String w = e.canon();
            for (int i = 0; i < w.length(); i++) {
                char x = c.charAt(i);
                if (x != '?' && x != w.charAt(i)) {
                    continue outer;
                }
            }
            if (stronger(e, best)) {
                best = e;
            }
        }
        return best == null ? null : found(best, t, clean, "masked letters");
    }

    /** Every pack word in a message (at most one hit per rule and place). */
    public List<Found> match(Normalizer.Result text) {
        List<Found> out = new ArrayList<>(2);
        if (terms == 0 || text.clean().isEmpty()) {
            return out;
        }
        Set<String> seen = new HashSet<>();
        for (Normalizer.Token t : text.tokens()) {
            String c = t.canon();
            if (t.masked()) {
                Found m = settings.strictness() == Presets.Strictness.RELAXED ? null : masked(t, text.clean());
                if (m != null && seen.add(m.rule().id() + "@" + m.start())) {
                    out.add(m);
                }
                continue;
            }
            if (c.length() < 3 || !hasLetter(text.clean(), t.start(), t.end()) || safe(c)) {
                continue;
            }
            Found f = single(t, text.clean());
            if (f != null && seen.add(f.rule().id() + "@" + f.start())) {
                out.add(f);
            }
        }
        if (!phrases.isEmpty()) {
            List<Normalizer.Token> words = new ArrayList<>();
            int end = -1;
            for (Normalizer.Token t : text.tokens()) {
                if (!t.joined() && t.start() >= end) {
                    words.add(t);
                    end = t.end();
                }
            }
            for (int i = 0; i < words.size(); i++) {
                List<Phrase> list = phrases.get(words.get(i).canon());
                if (list == null) {
                    continue;
                }
                for (Phrase p : list) {
                    if (i + p.words().length > words.size()) {
                        continue;
                    }
                    boolean ok = true;
                    for (int k = 1; k < p.words().length && ok; k++) {
                        ok = words.get(i + k).canon().equals(p.words()[k]);
                    }
                    if (ok && i > 0 && p.entry().category() == Presets.Category.THREAT && p.entry().severity() == 3 && FIRST_PERSON.contains(words.get(i - 1).canon())) {
                        ok = false; // "ich t\u00f6te dich" is the speaker's own game talk, "t\u00f6te dich" is the call to self-harm
                    }
                    if (ok) {
                        Normalizer.Token last = words.get(i + p.words().length - 1);
                        Normalizer.Token first = words.get(i);
                        Entry e = p.entry();
                        if (seen.add(e.rule().id() + "@" + first.start())) {
                            out.add(new Found(e.rule(), first.start(), last.end(), e.lang(), e.category(), e.severity(), e.text(), "phrase",
                                    text.clean().substring(first.start(), last.end()), e.canon()));
                        }
                    }
                }
            }
        }
        return out;
    }

    /** The last word of a message as it would be remembered for a split across two messages, or "" (only strict mode needs it). */
    public String tail(Normalizer.Result text) {
        if (settings.strictness() != Presets.Strictness.STRICT || terms == 0) {
            return "";
        }
        Normalizer.Token last = null;
        for (Normalizer.Token t : text.tokens()) {
            if (!t.joined() && hasLetter(text.clean(), t.start(), t.end()) && (last == null || t.start() >= last.end())) {
                last = t;
            }
        }
        return last == null || last.canon().length() < 2 || last.canon().length() > 12 ? "" : last.canon();
    }

    /** A word that was cut in two: the end of the previous message and the start of this one (strict mode). */
    public Found split(String previousTail, Normalizer.Result text) {
        if (previousTail == null || previousTail.length() < 2 || terms == 0 || settings.strictness() != Presets.Strictness.STRICT) {
            return null;
        }
        for (Normalizer.Token t : text.tokens()) {
            if (t.joined() || !hasLetter(text.clean(), t.start(), t.end())) {
                continue;
            }
            if (t.canon().length() < 2 || t.canon().length() > 12) {
                return null;
            }
            String joined = previousTail + t.canon();
            Entry e = exact.get(joined);
            if (e != null && joined.length() >= 5 && !CommonWords.all().contains(joined) && !safe(joined) && !exact.containsKey(previousTail) && !exact.containsKey(t.canon())) {
                return found(e, t, text.clean(), "split over two messages");
            }
            return null; // only the first word of the message can continue the last one
        }
        return null;
    }
}
