package dash.chatmod;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * Text normalisation for chat moderation: undoes the usual evasions before any rule looks at a message. Platform free.
 *
 * <ul>
 *   <li>Unicode compatibility folding (NFKC: full-width letters, ligatures, math alphabets) and removal of combining marks
 *       (accents, "z&#x0361;a&#x0361;l&#x0361;g&#x0361;o").</li>
 *       <li>Invisible and control characters are dropped (zero-width space/joiner, bidi marks, soft hyphen, variation selectors,
 *       tag characters, blank fillers), so "f&#x200B;uck" is "fuck".</li>
 *   <li>Look-alike letters (Cyrillic and Greek) are mapped to Latin.</li>
 *   <li>Leetspeak classes: i/l/1/!/| are one letter, o/0, e/3, a/4/@, s/5/$, t/7/+, b/8, g/9, z/2 likewise. Rules go through the
 *       same mapping, so the two always meet.</li>
 *   <li>Spacing: single letters separated by spaces or punctuation ("f u c k", "f.u.c.k") are also offered as one joined token.</li>
 *   <li>Fragments: short pieces of a word ("fi ck", "hu.ren.sohn", "sch e i s s e") are offered as joined tokens, and words with masked
 *       letters ("f*ck", "sch**sse") as tokens with a "?" for every mask (the word packs decide what they match).</li>
 *   <li>Stretching: a token with a run of three or more equal letters ("fuuuuck") also matches by its collapsed form.</li>
 * </ul>
 *
 * <p>Everything is linear in the (capped) message length.</p>
 */
public final class Normalizer {
    /** Longer messages are cut before analysis (Minecraft itself allows 256 characters). */
    public static final int MAX_ANALYSED_CHARS = 512;

    private Normalizer() {
    }

    /** One word of the cleaned text: its span in {@link Result#clean()} and its canonical forms. */
    public record Token(int start, int end, String canon, String collapsed, boolean stretched, boolean joined, boolean fragments, boolean masked) {
        public Token(int start, int end, String canon, String collapsed, boolean stretched, boolean joined) {
            this(start, end, canon, collapsed, stretched, joined, false, false);
        }

        /** True for tokens that only the word packs read (words joined from fragments, words with masked letters); owner rules ignore them. */
        public boolean extra() {
            return fragments || masked;
        }
    }

    /**
     * @param clean    NFKC folded text without invisible characters and combining marks, original case (word replacement is cut from it)
     * @param light    {@code clean}, lower case, look-alikes mapped to Latin, whitespace collapsed (regex rules and the link scanner read this)
     * @param squeezed canonical letters only (leet classes, no spaces or punctuation): for "contains" rules
     * @param tokens   words with canonical forms, plus joined single-letter runs
     */
    public record Result(String clean, String light, String squeezed, String squeezedCollapsed, List<Token> tokens) {
    }

    public static Result normalize(String raw) {
        String text = raw == null ? "" : raw;
        if (text.length() > MAX_ANALYSED_CHARS) {
            text = text.substring(0, MAX_ANALYSED_CHARS);
        }
        String clean = clean(text);
        StringBuilder light = new StringBuilder(clean.length());
        boolean space = false;
        for (int i = 0; i < clean.length(); i++) {
            char c = clean.charAt(i);
            if (Character.isWhitespace(c)) {
                space = light.length() > 0;
                continue;
            }
            if (space) {
                light.append(' ');
                space = false;
            }
            light.append(lookAlike(Character.toLowerCase(c)));
        }
        StringBuilder squeezed = new StringBuilder(clean.length());
        for (int i = 0; i < clean.length(); i++) {
            char c = lookAlike(Character.toLowerCase(clean.charAt(i)));
            if (Character.isLetterOrDigit(c)) {
                squeezed.append(canonChar(c));
            } else if (isLeetSymbol(c)) {
                // a symbol counts as a letter when a letter follows ("$hit", "b@d") or, except for "!", when one precedes it ("a$$")
                boolean next = i + 1 < clean.length() && Character.isLetterOrDigit(clean.charAt(i + 1));
                boolean prev = i > 0 && Character.isLetterOrDigit(clean.charAt(i - 1));
                if (next || (prev && c != '!')) {
                    squeezed.append(canonChar(c));
                }
            }
        }
        String squeezedText = squeezed.toString();
        return new Result(clean, light.toString(), squeezedText, collapse(squeezedText), tokens(clean));
    }

    /** The canonical form of one rule word (the same mapping the input gets); empty when nothing is left. */
    public static String canonWord(String word) {
        String text = clean(word == null ? "" : word);
        StringBuilder out = new StringBuilder(text.length());
        for (int i = 0; i < text.length(); i++) {
            char c = lookAlike(Character.toLowerCase(text.charAt(i)));
            if (Character.isLetterOrDigit(c) || isLeetSymbol(c) || c == '(') {
                out.append(canonChar(c));
            }
        }
        return out.toString();
    }

    /** Runs of equal characters become one character. */
    public static String collapse(String text) {
        StringBuilder out = new StringBuilder(text.length());
        char last = 0;
        for (int i = 0; i < text.length(); i++) {
            char c = text.charAt(i);
            if (i == 0 || c != last) {
                out.append(c);
            }
            last = c;
        }
        return out.toString();
    }

    static boolean hasLongRun(String text) {
        int run = 1;
        for (int i = 1; i < text.length(); i++) {
            run = text.charAt(i) == text.charAt(i - 1) ? run + 1 : 1;
            if (run >= 3) {
                return true;
            }
        }
        return false;
    }

    // ------------------------------------------------------------------ cleaning

    static String clean(String text) {
        String folded = java.text.Normalizer.normalize(text, java.text.Normalizer.Form.NFKC);
        folded = java.text.Normalizer.normalize(folded, java.text.Normalizer.Form.NFD);
        StringBuilder out = new StringBuilder(folded.length());
        for (int i = 0; i < folded.length(); ) {
            int cp = folded.codePointAt(i);
            i += Character.charCount(cp);
            if (drop(cp)) {
                continue;
            }
            out.appendCodePoint(cp);
        }
        return java.text.Normalizer.normalize(out.toString(), java.text.Normalizer.Form.NFC);
    }

    private static boolean drop(int cp) {
        int type = Character.getType(cp);
        if (type == Character.NON_SPACING_MARK || type == Character.ENCLOSING_MARK || type == Character.FORMAT
                || type == Character.CONTROL || type == Character.PRIVATE_USE || type == Character.UNASSIGNED
                || type == Character.SURROGATE) {
            return !(cp == '\t' || cp == '\n' || cp == '\r');
        }
        return cp == 0x2800 || cp == 0x3164 || cp == 0x115F || cp == 0x1160 || cp == 0xFFA0 || cp == 0x180E
                || cp == 0x034F || (cp >= 0xFE00 && cp <= 0xFE0F) || (cp >= 0xE0000 && cp <= 0xE0FFF)
                || (cp >= 0x200B && cp <= 0x200F) || (cp >= 0x202A && cp <= 0x202E) || (cp >= 0x2060 && cp <= 0x206F);
    }

    // ------------------------------------------------------------------ character classes

    static boolean isLeetSymbol(char c) {
        return c == '@' || c == '$' || c == '!' || c == '|' || c == '+' || c == '\u20AC' || c == '\u00A2';
    }

    /** Cyrillic and Greek letters that look like Latin ones. */
    static char lookAlike(char c) {
        switch (c) {
            case 'а': case 'α': return 'a';
            case 'в': case 'β': return 'b';
            case 'с': case 'ϲ': return 'c';
            case 'е': case 'є': case 'ε': return 'e';
            case 'һ': return 'h';
            case 'і': case 'ї': case 'ι': return 'i';
            case 'ј': return 'j';
            case 'к': case 'κ': return 'k';
            case 'м': return 'm';
            case 'н': case 'η': return 'h';
            case 'о': case 'ο': return 'o';
            case 'р': case 'ρ': return 'p';
            case 'ѕ': return 's';
            case 'т': case 'τ': return 't';
            case 'у': case 'υ': return 'y';
            case 'х': case 'χ': return 'x';
            case 'ɡ': return 'g';
            case 'ı': return 'i';
            case 'ł': return 'l';
            case 'ø': return 'o';
            case 'ß': return 's';
            case 'ф': case 'φ': return 'f';
            case '\u00A2': return 'c';
            default: return c;
        }
    }

    /** The canonical letter of a leet class. */
    static char canonChar(char c) {
        switch (c) {
            case 'l': case '1': case '!': case '|': return 'i';
            case '0': return 'o';
            case '3': return 'e';
            case '4': case '@': return 'a';
            case '5': case '$': return 's';
            case '7': case '+': return 't';
            case '\u20AC': return 'e';
            case '(': return 'c';
            case '8': return 'b';
            case '9': return 'g';
            case '2': return 'z';
            default: return c;
        }
    }

    // ------------------------------------------------------------------ tokens

    private static boolean tokenChar(char c) {
        return Character.isLetterOrDigit(c) || c == '@' || c == '$' || c == '!' || c == '|' || c == '+' || c == '_' || c == '\u20AC' || c == '\u00A2';
    }

    private static boolean plainLetterOrDigit(char c) {
        return Character.isLetterOrDigit(c);
    }

    /** A "(" or "*" belongs to the word when a letter or digit stands on both sides ("fu(k", "f*ck", "sch**sse"); "*" may repeat. */
    private static boolean insideWord(String clean, int i) {
        char c = clean.charAt(i);
        if (c != '(' && c != '*') {
            return false;
        }
        int a = i - 1;
        int b = i + 1;
        if (c == '*') {
            while (a >= 0 && clean.charAt(a) == '*') {
                a--;
            }
            while (b < clean.length() && clean.charAt(b) == '*') {
                b++;
            }
        }
        return a >= 0 && b < clean.length() && Character.isLetterOrDigit(clean.charAt(a)) && Character.isLetterOrDigit(clean.charAt(b));
    }

    private static final int MAX_WINDOW_LETTERS = 24;
    private static final int MAX_WINDOW_WORDS = 8;

    static List<Token> tokens(String clean) {
        List<Token> out = new ArrayList<>();
        List<int[]> singles = new ArrayList<>();
        List<int[]> words = new ArrayList<>();
        int n = clean.length();
        int i = 0;
        while (i < n) {
            if (!tokenChar(clean.charAt(i)) && !insideWord(clean, i)) {
                i++;
                continue;
            }
            int start = i;
            boolean masked = false;
            boolean paren = false;
            while (i < n && (tokenChar(clean.charAt(i)) || insideWord(clean, i))) {
                masked |= clean.charAt(i) == '*';
                paren |= clean.charAt(i) == '(';
                i++;
            }
            if (masked) {
                addMasked(out, clean, start, i);
                flushSingles(out, clean, singles);
                words.add(null);
                continue;
            }
            addVariants(out, clean, start, i);
            if (paren) {
                // "Spieler(in)" stays "Spieler" and "in" as well
                int from = start;
                for (int k = start; k <= i; k++) {
                    if (k == i || clean.charAt(k) == '(') {
                        if (k > from) {
                            addVariants(out, clean, from, k);
                        }
                        from = k + 1;
                    }
                }
            }
            int trimmedStart = start;
            int trimmedEnd = i;
            while (trimmedStart < trimmedEnd && !plainLetterOrDigit(clean.charAt(trimmedStart)) && clean.charAt(trimmedStart) != '@'
                    && clean.charAt(trimmedStart) != '$') {
                trimmedStart++;
            }
            while (trimmedEnd > trimmedStart && !plainLetterOrDigit(clean.charAt(trimmedEnd - 1))) {
                trimmedEnd--;
            }
            if (trimmedEnd - trimmedStart == 1 && Character.isLetterOrDigit(clean.charAt(trimmedStart))) {
                singles.add(new int[] {trimmedStart, trimmedEnd});
            } else {
                flushSingles(out, clean, singles);
            }
            words.add(trimmedEnd > trimmedStart ? new int[] {trimmedStart, trimmedEnd} : null);
            if (out.size() > 600) {
                break;
            }
        }
        flushSingles(out, clean, singles);
        windows(out, clean, words);
        return out;
    }

    /**
     * "fi ck", "hu.ren.sohn", "sch e i s s e": neighbouring pieces joined into one token (at most one piece longer than three
     * letters, at least four letters in all, bounded in length and count, so the work stays linear in the message).
     */
    private static void windows(List<Token> out, String clean, List<int[]> words) {
        int made = 0;
        for (int a = 0; a < words.size() - 1 && made < 200 && out.size() < 900; a++) {
            if (words.get(a) == null || !allLetters(clean, words.get(a))) {
                continue;
            }
            StringBuilder joined = new StringBuilder();
            int letters = 0;
            int longer = 0;
            boolean allSingle = true;
            for (int b = a; b < words.size() && b - a < MAX_WINDOW_WORDS; b++) {
                int[] w = words.get(b);
                if (w == null || !allLetters(clean, w)) {
                    break;
                }
                int len = w[1] - w[0];
                letters += len;
                if (len > 3) {
                    longer++;
                }
                if (len > 1) {
                    allSingle = false;
                }
                if (letters > MAX_WINDOW_LETTERS || longer > 1) {
                    break;
                }
                joined.append(clean, w[0], w[1]);
                if (b > a && !allSingle && letters >= 4) {
                    String canon = canonWord(joined.toString());
                    if (canon.length() >= 4) {
                        boolean stretched = hasLongRun(canon);
                        out.add(new Token(words.get(a)[0], w[1], canon, stretched ? collapse(canon) : canon, stretched, true, true, false));
                        made++;
                    }
                }
            }
        }
    }

    private static boolean allLetters(String clean, int[] span) {
        for (int i = span[0]; i < span[1]; i++) {
            if (!Character.isLetter(clean.charAt(i))) {
                return false;
            }
        }
        return true;
    }

    /** A word with masked letters: every "*" becomes "?" in the canonical form. */
    private static void addMasked(List<Token> out, String clean, int start, int end) {
        StringBuilder canon = new StringBuilder(end - start);
        for (int i = start; i < end; i++) {
            char c = lookAlike(Character.toLowerCase(clean.charAt(i)));
            if (c == '*') {
                canon.append('?');
            } else if (Character.isLetterOrDigit(c) || isLeetSymbol(c) || c == '(') {
                canon.append(canonChar(c));
            }
        }
        String text = canon.toString();
        if (text.length() >= 4 && text.length() <= 24) {
            out.add(new Token(start, end, text, text, false, false, false, true));
        }
    }

    private static void addVariants(List<Token> out, String clean, int start, int end) {
        add(out, clean, start, end, false);
        int s = start;
        int e = end;
        while (e > s && !plainLetterOrDigit(clean.charAt(e - 1)) && clean.charAt(e - 1) != '$' && clean.charAt(e - 1) != '@') {
            e--;
        }
        while (s < e && !plainLetterOrDigit(clean.charAt(s)) && clean.charAt(s) != '$' && clean.charAt(s) != '@') {
            s++;
        }
        if ((s != start || e != end) && e > s) {
            add(out, clean, s, e, false);
        }
    }

    private static void add(List<Token> out, String clean, int start, int end, boolean joined) {
        String canon = canonWord(clean.substring(start, end));
        if (canon.isEmpty()) {
            return;
        }
        boolean stretched = hasLongRun(canon);
        out.add(new Token(start, end, canon, stretched ? collapse(canon) : canon, stretched, joined));
    }

    /** Three or more single letters in a row ("f u c k") are one extra token spanning all of them. */
    private static void flushSingles(List<Token> out, String clean, List<int[]> singles) {
        if (singles.size() >= 3) {
            emitRun(out, clean, singles, 0, singles.size());
            // "f.u.c.k y.o.u": dots inside the words, spaces between them: every group on its own as well
            boolean dotted = false;
            boolean spaced = false;
            for (int k = 1; k < singles.size(); k++) {
                boolean blank = true;
                for (int i = singles.get(k - 1)[1]; i < singles.get(k)[0]; i++) {
                    blank &= Character.isWhitespace(clean.charAt(i));
                }
                dotted |= !blank;
                spaced |= blank;
            }
            if (dotted && spaced) {
                int from = 0;
                for (int k = 1; k <= singles.size(); k++) {
                    boolean cut = k == singles.size();
                    if (!cut) {
                        boolean blank = true;
                        for (int i = singles.get(k - 1)[1]; i < singles.get(k)[0]; i++) {
                            blank &= Character.isWhitespace(clean.charAt(i));
                        }
                        cut = blank;
                    }
                    if (cut) {
                        if (k - from >= 3 && !(from == 0 && k == singles.size())) {
                            emitRun(out, clean, singles, from, k);
                        }
                        from = k;
                    }
                }
            }
        }
        singles.clear();
    }

    private static void emitRun(List<Token> out, String clean, List<int[]> singles, int from, int to) {
        StringBuilder joined = new StringBuilder();
        for (int k = from; k < to; k++) {
            joined.append(clean, singles.get(k)[0], singles.get(k)[1]);
        }
        String canon = canonWord(joined.toString());
        if (!canon.isEmpty()) {
            boolean stretched = hasLongRun(canon);
            out.add(new Token(singles.get(from)[0], singles.get(to - 1)[1], canon, stretched ? collapse(canon) : canon, stretched, true));
        }
    }

    /** The lower-case form used for caps checks and similarity: letters only, original case kept by the caller. */
    static String lettersOnly(String text) {
        StringBuilder out = new StringBuilder(text.length());
        for (int i = 0; i < text.length(); i++) {
            char c = text.charAt(i);
            if (Character.isLetter(c)) {
                out.append(c);
            }
        }
        return out.toString().toLowerCase(Locale.ROOT);
    }
}
