package dash.chatmod;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * The compiled, immutable form of the rule list that the chat thread reads. Whole-word rules are two hash lookups per token
 * (exact and collapsed form); fragments are a bounded number of {@code indexOf} calls on a text of at most
 * {@link Normalizer#MAX_ANALYSED_CHARS} characters; expressions run under {@link RegexGuard}'s step budget and are skipped after
 * {@link #MAX_BUDGET_FAILURES} abandoned matches. Platform free.
 */
public final class RuleSet {
    public static final int MAX_RULES = 500;
    public static final int MAX_CONTAINS = 150;
    public static final int MAX_REGEX = 25;
    public static final int MAX_BUDGET_FAILURES = 3;

    /** A rule that matched; {@code start..end} is its span in the cleaned text, or -1 when it has none. */
    public record Hit(Rule rule, int start, int end) {
        public boolean hasSpan() {
            return start >= 0;
        }
    }

    private record Fragment(String canon, String collapsed, Rule rule) {
    }

    private record Expression(RegexGuard.Compiled compiled, Rule rule) {
    }

    private final Map<String, Rule> exact = new HashMap<>();
    private final Map<String, Rule> collapsed = new HashMap<>();
    private final List<Fragment> fragments = new ArrayList<>();
    private final List<Expression> expressions = new ArrayList<>();
    private final Map<String, AtomicInteger> budgetFailures = new ConcurrentHashMap<>();
    private final List<String> problems = new ArrayList<>();
    private int count;

    public RuleSet(List<Rule> rules) {
        for (Rule rule : rules == null ? List.<Rule>of() : rules) {
            if (!rule.enabled() || count >= MAX_RULES) {
                continue;
            }
            switch (rule.kind()) {
                case WORD -> {
                    String canon = Normalizer.canonWord(rule.pattern());
                    if (canon.length() < 2) {
                        continue;
                    }
                    stronger(exact, canon, rule);
                    stronger(collapsed, Normalizer.collapse(canon), rule);
                    count++;
                }
                case CONTAINS -> {
                    String canon = Normalizer.canonWord(rule.pattern());
                    if (canon.length() < 3 || fragments.size() >= MAX_CONTAINS) {
                        continue;
                    }
                    fragments.add(new Fragment(canon, canon.length() >= 4 ? Normalizer.collapse(canon) : null, rule));
                    count++;
                }
                case REGEX -> {
                    if (expressions.size() >= MAX_REGEX) {
                        continue;
                    }
                    RegexGuard.Compiled compiled = RegexGuard.compile(rule.pattern());
                    if (compiled.ok()) {
                        expressions.add(new Expression(compiled, rule));
                        count++;
                    } else {
                        problems.add(rule.id() + ": " + compiled.problem());
                    }
                }
            }
        }
    }

    private static void stronger(Map<String, Rule> map, String key, Rule rule) {
        Rule old = map.get(key);
        if (old == null || rule.action().ordinal() > old.action().ordinal()) {
            map.put(key, rule);
        }
    }

    public int size() {
        return count;
    }

    /** Rules that were refused when compiling (expression problems), for the page. */
    public List<String> problems() {
        return List.copyOf(problems);
    }

    public List<Hit> match(Normalizer.Result text) {
        List<Hit> hits = new ArrayList<>(2);
        if (count == 0 || text.clean().isEmpty()) {
            return hits;
        }
        java.util.Set<String> seen = new java.util.HashSet<>();
        for (Normalizer.Token token : text.tokens()) {
            if (token.extra()) {
                continue;
            }
            Rule rule = exact.get(token.canon());
            if (rule == null && token.stretched()) {
                rule = collapsed.get(token.collapsed());
            }
            if (rule != null) {
                hits.add(new Hit(rule, token.start(), token.end()));
                seen.add(rule.id());
            }
        }
        for (Fragment fragment : fragments) {
            if (seen.contains(fragment.rule().id())) {
                continue;
            }
            if (text.squeezed().contains(fragment.canon())
                    || (fragment.collapsed() != null && text.squeezedCollapsed().contains(fragment.collapsed()))) {
                hits.add(new Hit(fragment.rule(), -1, -1));
                seen.add(fragment.rule().id());
            }
        }
        for (Expression expression : expressions) {
            String id = expression.rule().id();
            AtomicInteger failures = budgetFailures.get(id);
            if (failures != null && failures.get() >= MAX_BUDGET_FAILURES) {
                continue;
            }
            RegexGuard.Found found = RegexGuard.find(expression.compiled(), text.light());
            if (found.outcome() == RegexGuard.Outcome.MATCH) {
                hits.add(new Hit(expression.rule(), -1, -1));
            } else if (found.outcome() == RegexGuard.Outcome.BUDGET_EXCEEDED) {
                budgetFailures.computeIfAbsent(id, k -> new AtomicInteger()).incrementAndGet();
            }
        }
        return hits;
    }

    /** True when the expression rule was abandoned too often and is no longer evaluated. */
    public boolean disabledByBudget(String ruleId) {
        AtomicInteger failures = budgetFailures.get(ruleId);
        return failures != null && failures.get() >= MAX_BUDGET_FAILURES;
    }

    /**
     * The message with every REPLACE hit covered by asterisks, or null when a hit has no place in the text (a fragment hit or an
     * expression that finds nothing in the original wording): the caller then blocks the message instead.
     */
    public String censor(Normalizer.Result text, List<Hit> hits) {
        List<int[]> spans = new ArrayList<>();
        for (Hit hit : hits) {
            if (hit.rule().action() != Rule.Action.REPLACE) {
                continue;
            }
            if (hit.hasSpan()) {
                spans.add(new int[] {hit.start(), hit.end()});
            } else if (hit.rule().kind() == Rule.Kind.REGEX) {
                RegexGuard.Compiled compiled = RegexGuard.compile(hit.rule().pattern());
                RegexGuard.Found found = RegexGuard.find(compiled, text.clean());
                if (found.outcome() != RegexGuard.Outcome.MATCH || found.end() <= found.start()) {
                    return null;
                }
                spans.add(new int[] {found.start(), found.end()});
            } else {
                return null;
            }
        }
        if (spans.isEmpty()) {
            return text.clean();
        }
        char[] chars = text.clean().toCharArray();
        for (int[] span : spans) {
            for (int i = Math.max(0, span[0]); i < Math.min(chars.length, span[1]); i++) {
                chars[i] = '*';
            }
        }
        return new String(chars);
    }
}
