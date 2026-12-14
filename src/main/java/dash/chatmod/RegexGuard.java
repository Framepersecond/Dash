package dash.chatmod;

import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.regex.PatternSyntaxException;

/**
 * Regular expressions typed by an administrator must never be able to freeze the chat. Three layers:
 * <ol>
 *   <li>a size limit and a refusal of the constructs that make backtracking explode (a quantified group that itself holds a
 *       quantifier or an alternation, back references, look-behind);</li>
 *   <li>the input is cut to {@link Normalizer#MAX_ANALYSED_CHARS} characters;</li>
 *   <li>matching reads the text through a counting {@link CharSequence}: after {@link #STEP_BUDGET} character reads the match is
 *       abandoned and counts as "no match" (and the caller can switch the rule off). No clock is involved, so the limit is
 *       deterministic.</li>
 * </ol>
 * Platform free.
 */
public final class RegexGuard {
    public static final int MAX_PATTERN_CHARS = 200;
    public static final int STEP_BUDGET = 40_000;

    private RegexGuard() {
    }

    /** A compiled expression, or the reason it was refused. */
    public record Compiled(Pattern pattern, String problem) {
        public boolean ok() {
            return pattern != null;
        }
    }

    public enum Outcome { MATCH, NO_MATCH, BUDGET_EXCEEDED }

    public record Found(Outcome outcome, int start, int end) {
        static final Found NONE = new Found(Outcome.NO_MATCH, -1, -1);
    }

    public static Compiled compile(String regex) {
        String problem = problem(regex);
        if (problem != null) {
            return new Compiled(null, problem);
        }
        return compileUnchecked(regex);
    }

    /** Compiles without the structural checks (the step budget still applies when matching). For tests of the budget. */
    static Compiled compileUnchecked(String regex) {
        try {
            return new Compiled(Pattern.compile(regex, Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CASE), null);
        } catch (PatternSyntaxException | StackOverflowError ex) {
            return new Compiled(null, "The expression is not valid.");
        }
    }

    /** First match of {@code compiled} in {@code text}, within the step budget. */
    public static Found find(Compiled compiled, CharSequence text) {
        if (compiled == null || compiled.pattern() == null || text == null || text.length() == 0) {
            return Found.NONE;
        }
        CharSequence input = text.length() > Normalizer.MAX_ANALYSED_CHARS ? text.subSequence(0, Normalizer.MAX_ANALYSED_CHARS) : text;
        Counting counting = new Counting(input, STEP_BUDGET);
        try {
            Matcher matcher = compiled.pattern().matcher(counting);
            if (matcher.find()) {
                return new Found(Outcome.MATCH, matcher.start(), matcher.end());
            }
            return Found.NONE;
        } catch (BudgetExceeded ex) {
            return new Found(Outcome.BUDGET_EXCEEDED, -1, -1);
        } catch (StackOverflowError ex) {
            return new Found(Outcome.BUDGET_EXCEEDED, -1, -1);
        }
    }

    /** Null when the expression is acceptable, otherwise a short reason for the administrator. */
    public static String problem(String regex) {
        if (regex == null || regex.isBlank()) {
            return "The expression is empty.";
        }
        if (regex.length() > MAX_PATTERN_CHARS) {
            return "The expression is longer than " + MAX_PATTERN_CHARS + " characters.";
        }
        // Walk the pattern once, tracking groups: does a group contain a quantifier or an alternation, and is it quantified?
        java.util.ArrayDeque<boolean[]> groups = new java.util.ArrayDeque<>(); // [hasQuantifierInside, hasAlternation]
        boolean inClass = false;
        for (int i = 0; i < regex.length(); i++) {
            char c = regex.charAt(i);
            if (c == '\\') {
                if (i + 1 < regex.length()) {
                    char next = regex.charAt(i + 1);
                    if (!inClass && ((next >= '1' && next <= '9') || next == 'k')) {
                        return "Back references are not allowed.";
                    }
                    if (next == 'Q') {
                        return "Quoted sections (\\Q) are not allowed.";
                    }
                }
                i++;
                continue;
            }
            if (inClass) {
                if (c == ']') {
                    inClass = false;
                }
                continue;
            }
            if (c == '[') {
                inClass = true;
                continue;
            }
            if (c == '(') {
                if (regex.startsWith("(?<=", i) || regex.startsWith("(?<!", i)) {
                    return "Look-behind is not allowed.";
                }
                groups.push(new boolean[] {false, false});
                continue;
            }
            if (c == '|') {
                if (!groups.isEmpty()) {
                    groups.peek()[1] = true;
                }
                continue;
            }
            if (c == ')') {
                boolean[] inner = groups.isEmpty() ? new boolean[] {false, false} : groups.pop();
                int j = i + 1;
                boolean quantified = j < regex.length() && isQuantifierStart(regex, j);
                if (quantified && (inner[0] || inner[1]) && isRepeating(regex, j)) {
                    return "A repeated group may not contain another repetition or an alternative (it can make the chat freeze).";
                }
                if (!groups.isEmpty() && (inner[0] || (quantified && isRepeating(regex, j)))) {
                    groups.peek()[0] = true;
                }
                continue;
            }
            if (c == '*' || c == '+' || (c == '{' && isRepeating(regex, i))) {
                if (!groups.isEmpty()) {
                    groups.peek()[0] = true;
                }
            }
        }
        return null;
    }

    private static boolean isQuantifierStart(String regex, int i) {
        char c = regex.charAt(i);
        return c == '*' || c == '+' || c == '?' || c == '{';
    }

    /** True for a quantifier that can repeat more than once (*, +, {n,}, {n,m} with m above 1). */
    private static boolean isRepeating(String regex, int i) {
        char c = regex.charAt(i);
        if (c == '*' || c == '+') {
            return true;
        }
        if (c == '{') {
            int close = regex.indexOf('}', i);
            if (close < 0) {
                return false;
            }
            String body = regex.substring(i + 1, close);
            if (!body.matches("\\d+(,\\d*)?")) {
                return false;
            }
            if (body.endsWith(",")) {
                return true;
            }
            String[] parts = body.split(",");
            try {
                long max = Long.parseLong(parts[parts.length - 1]);
                return max > 1;
            } catch (NumberFormatException ex) {
                return true;
            }
        }
        return false;
    }

    private static final class BudgetExceeded extends RuntimeException {
        BudgetExceeded() {
            super(null, null, false, false);
        }
    }

    private static final class Counting implements CharSequence {
        private final CharSequence inner;
        private final int[] steps;
        private final int from;
        private final int to;

        Counting(CharSequence inner, int budget) {
            this(inner, new int[] {budget}, 0, inner.length());
        }

        private Counting(CharSequence inner, int[] steps, int from, int to) {
            this.inner = inner;
            this.steps = steps;
            this.from = from;
            this.to = to;
        }

        @Override
        public char charAt(int index) {
            if (--steps[0] < 0) {
                throw new BudgetExceeded();
            }
            return inner.charAt(from + index);
        }

        @Override
        public int length() {
            return to - from;
        }

        @Override
        public CharSequence subSequence(int start, int end) {
            return new Counting(inner, steps, from + start, from + end);
        }

        @Override
        public String toString() {
            return inner.subSequence(from, to).toString();
        }
    }
}
