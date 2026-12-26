package dash.data;

import dash.data.AutopilotModels.ActionType;
import dash.data.AutopilotModels.Diagnosis;
import dash.data.AutopilotModels.EvidenceLine;
import dash.data.AutopilotModels.PolicyDecision;
import dash.data.AutopilotModels.PolicyOutcome;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.OptionalDouble;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.regex.PatternSyntaxException;

/**
 * Custom Autopilot rules ("if error X then Y"): the data model, strict validation, ReDoS-safe matching and the
 * conflict rule against the built-in diagnoses. Pure Java (no loader types), identical in Dash, ForgeDash and
 * FabricDash.
 *
 * <p>A rule never executes anything itself. When it fires, the engine turns it into a synthetic finding and hands the
 * recommended action to the very same policy ({@code AutopilotEngine.decide}) every built-in finding goes through, so a
 * rule can never do what the policy forbids: mode, confidence threshold, allow-list, cooldown, daily cap, restart
 * switch, quiet hours, guardrails and the protection of the panel all still apply. {@link Delivery#PROPOSE} is even
 * stricter: it can only ever queue an action for a human.
 */
public final class AutopilotRules {
    private AutopilotRules() {
    }

    public static final int MAX_RULES = 50;
    public static final int MAX_NAME = 60;
    public static final int MAX_PATTERN = 200;
    public static final int MAX_PLUGIN = 60;
    public static final int MAX_TARGET = 100;
    /** Longest text of one log entry that is ever matched. */
    public static final int MAX_MATCH_TEXT = 2_000;
    /** Character reads one regex may spend on one log entry before it is stopped. */
    public static final long BUDGET_PER_ENTRY = 100_000L;
    /** Character reads one regex may spend on one pass over the whole log window. */
    public static final long BUDGET_PER_PASS = 3_000_000L;
    public static final int DEFAULT_WINDOW_MINUTES = 10;
    public static final int DEFAULT_CONFIDENCE = 80;
    public static final int MAX_SAMPLE_CHARS = 240;

    public enum Kind { LOG, DIAGNOSIS, METRIC }

    public enum PatternMode { SUBSTRING, REGEX }

    public enum Metric { TPS_BELOW, MEMORY_ABOVE }

    /** What happens when a rule fires: tell people, queue the action for a human, or hand it to the normal policy. */
    public enum Delivery { NOTIFY, PROPOSE, RUN }

    public static final List<String> LEVELS = List.of("INFO", "WARN", "ERROR", "FATAL");

    /**
     * One rule. {@code hits}, {@code lastFiredAt} and {@code lastEventAt} are runtime counters written by the engine
     * only; they are never part of a save request.
     */
    public record Rule(String id, String name, boolean enabled, Kind kind,
            String pattern, PatternMode patternMode, List<String> levels, String plugin, int minOccurrences, int windowMinutes,
            String diagnosisType, int diagnosisMinConfidence, Metric metric, double threshold,
            Delivery delivery, ActionType action, String target, int confidence, boolean silenceBuiltin,
            long hits, long lastFiredAt, long lastEventAt, long createdAt, long updatedAt, String createdBy, String updatedBy) {
        public Rule {
            levels = levels == null ? List.of() : List.copyOf(levels);
            id = id == null ? "" : id;
            plugin = plugin == null ? "" : plugin;
            pattern = pattern == null ? "" : pattern;
            diagnosisType = diagnosisType == null ? "" : diagnosisType;
            target = target == null ? "" : target;
            createdBy = createdBy == null ? "" : createdBy;
            updatedBy = updatedBy == null ? "" : updatedBy;
        }

        public Rule withId(String newId) {
            return new Rule(newId, name, enabled, kind, pattern, patternMode, levels, plugin, minOccurrences, windowMinutes,
                    diagnosisType, diagnosisMinConfidence, metric, threshold, delivery, action, target, confidence,
                    silenceBuiltin, hits, lastFiredAt, lastEventAt, createdAt, updatedAt, createdBy, updatedBy);
        }

        public Rule withEnabled(boolean value) {
            return new Rule(id, name, value, kind, pattern, patternMode, levels, plugin, minOccurrences, windowMinutes,
                    diagnosisType, diagnosisMinConfidence, metric, threshold, delivery, action, target, confidence,
                    silenceBuiltin, hits, lastFiredAt, lastEventAt, createdAt, updatedAt, createdBy, updatedBy);
        }

        /** True when this rule can cause something other than a notification. */
        public boolean powerful() {
            return delivery != Delivery.NOTIFY;
        }

        /** The action the rule asks for; {@link ActionType#NOTIFY} for notify-only rules. */
        public ActionType effectiveAction() {
            return delivery == Delivery.NOTIFY ? ActionType.NOTIFY : action;
        }
    }

    public record Parsed(Rule rule, List<String> errors) {
        public boolean ok() {
            return errors.isEmpty();
        }

        public String firstError() {
            return errors.isEmpty() ? "" : errors.get(0);
        }
    }

    // ------------------------------------------------------------------ validation

    private static final Pattern NAME = Pattern.compile("[\\p{L}\\p{N} _.,:;()/+'&>%\\-]{1,60}");
    private static final Pattern PLUGIN = Pattern.compile("[A-Za-z0-9 _.\\-]{0,60}");
    private static final Pattern TARGET = Pattern.compile("[A-Za-z0-9._ +()\\-]{1,100}");
    private static final Pattern ID = Pattern.compile("[A-Za-z0-9_-]{0,64}");

    /**
     * Strict parse of a save request (the form fields of {@code intel_autopilot_rule_save}). Every value is checked;
     * nothing is clamped silently. The returned rule has no id when the request names none.
     */
    public static Parsed parse(Map<String, String> fields) {
        List<String> errors = new ArrayList<>();
        Map<String, String> f = fields == null ? Map.of() : fields;
        String id = text(f, "id");
        if (!ID.matcher(id).matches()) errors.add("The rule id is not valid.");
        String name = text(f, "name");
        if (name.isEmpty()) errors.add("Give the rule a name.");
        else if (!NAME.matcher(name).matches()) {
            errors.add("The name may have up to 60 letters, digits, spaces and . , : ; ( ) / + ' & > % - characters.");
        }
        Boolean enabled = flag(f, "enabled", true);
        if (enabled == null) {
            errors.add("Enabled must be on or off.");
            enabled = true;
        }
        Kind kind = enumValue(Kind.class, text(f, "kind"));
        if (kind == null) {
            errors.add("Choose what the rule watches: the log, a diagnosis type or a server metric.");
            kind = Kind.LOG;
        }
        Delivery delivery = text(f, "delivery").isEmpty() ? Delivery.NOTIFY : enumValue(Delivery.class, text(f, "delivery"));
        if (delivery == null) {
            errors.add("Choose what the rule does: notify only, propose an action or run an action.");
            delivery = Delivery.NOTIFY;
        }

        String pattern = "";
        PatternMode mode = PatternMode.SUBSTRING;
        List<String> levels = List.of();
        String plugin = "";
        int minOccurrences = 1;
        int window = DEFAULT_WINDOW_MINUTES;
        String diagnosisType = "";
        int diagnosisMin = 0;
        Metric metric = Metric.TPS_BELOW;
        double threshold = 0.0;

        if (kind == Kind.LOG) {
            pattern = text(f, "pattern");
            String modeText = text(f, "pattern_mode");
            if (!modeText.isEmpty()) {
                PatternMode parsedMode = enumValue(PatternMode.class, modeText);
                if (parsedMode == null) errors.add("The pattern type must be text or regex.");
                else mode = parsedMode;
            }
            String patternError = patternProblem(pattern, mode);
            if (patternError != null) errors.add(patternError);
            levels = parseLevels(text(f, "levels"), errors);
            plugin = text(f, "plugin");
            if (!PLUGIN.matcher(plugin).matches()) errors.add(dash.web.Words.pick("The plugin filter may have up to 60 letters, digits, spaces and . _ - characters.", "The mod filter may have up to 60 letters, digits, spaces and . _ - characters."));
            Integer min = whole(f, "min_occurrences", 1, 1, 1000);
            if (min == null) errors.add("Minimum occurrences must be a whole number from 1 to 1000."); else minOccurrences = min;
            Integer win = whole(f, "window_minutes", DEFAULT_WINDOW_MINUTES, 1, 1440);
            if (win == null) errors.add("The time window must be a whole number of minutes from 1 to 1440."); else window = win;
        } else if (kind == Kind.DIAGNOSIS) {
            diagnosisType = text(f, "diagnosis_type").toUpperCase(Locale.ROOT);
            if (!AutopilotDiagnosis.ruleIds().contains(diagnosisType)) {
                errors.add("Choose one of the known diagnosis types.");
            }
            Integer min = whole(f, "diagnosis_min_confidence", 0, 0, 100);
            if (min == null) errors.add("The minimum confidence must be a whole number from 0 to 100."); else diagnosisMin = min;
        } else {
            Metric parsedMetric = enumValue(Metric.class, text(f, "metric"));
            if (parsedMetric == null) errors.add("Choose a server metric: TPS below or memory above.");
            else metric = parsedMetric;
            Double value = decimal(text(f, "threshold"));
            if (value == null) {
                errors.add("The threshold must be a number.");
            } else if (metric == Metric.TPS_BELOW && (value < 1.0 || value > 19.5)) {
                errors.add("The TPS threshold must be between 1 and 19.5.");
            } else if (metric == Metric.MEMORY_ABOVE && (value < 50.0 || value > 99.0)) {
                errors.add("The memory threshold must be between 50 and 99 percent.");
            } else {
                threshold = value;
            }
            Integer checks = whole(f, "min_occurrences", 3, 1, 60);
            if (checks == null) errors.add("The number of checks in a row must be a whole number from 1 to 60."); else minOccurrences = checks;
        }

        ActionType action = ActionType.NOTIFY;
        String target = "";
        if (delivery != Delivery.NOTIFY) {
            ActionType parsedAction = ActionType.parse(text(f, "rule_action"));
            if (parsedAction == null || parsedAction == ActionType.NOTIFY) {
                errors.add("Choose the action the rule should " + (delivery == Delivery.PROPOSE ? "propose" : "run") + ".");
            } else {
                action = parsedAction;
            }
            target = text(f, "target");
            String targetError = targetProblem(action, target);
            if (targetError != null) errors.add(targetError);
        } else if (!text(f, "target").isEmpty()) {
            errors.add("A notify-only rule has no action target.");
        }
        Integer confidence = whole(f, "confidence", DEFAULT_CONFIDENCE, 50, 100);
        if (confidence == null) {
            errors.add("The rule confidence must be a whole number from 50 to 100.");
            confidence = DEFAULT_CONFIDENCE;
        }
        Boolean silence = flag(f, "silence_builtin", false);
        if (silence == null) {
            errors.add("Silence built-in actions must be on or off.");
            silence = false;
        } else if (silence && delivery != Delivery.NOTIFY) {
            errors.add("Only a notify-only rule can silence the built-in actions.");
        } else if (silence && kind == Kind.METRIC) {
            errors.add("A metric rule has no built-in finding to silence.");
        }
        Rule rule = new Rule(id, name, enabled, kind, pattern, mode, levels, plugin, minOccurrences, window,
                diagnosisType, diagnosisMin, metric, threshold, delivery, action, target, confidence, silence,
                0L, 0L, 0L, 0L, 0L, "", "");
        return new Parsed(rule, List.copyOf(errors));
    }

    private static String text(Map<String, String> fields, String key) {
        String value = fields.get(key);
        return value == null ? "" : value.trim();
    }

    private static Boolean flag(Map<String, String> fields, String key, boolean fallback) {
        String value = text(fields, key).toLowerCase(Locale.ROOT);
        if (value.isEmpty()) return fallback;
        if (value.equals("true") || value.equals("on") || value.equals("1")) return Boolean.TRUE;
        if (value.equals("false") || value.equals("off") || value.equals("0")) return Boolean.FALSE;
        return null;
    }

    private static Integer whole(Map<String, String> fields, String key, int fallback, int min, int max) {
        String value = text(fields, key);
        if (value.isEmpty()) return fallback;
        if (value.length() > 6 || !value.chars().allMatch(c -> c >= '0' && c <= '9')) return null;
        int number = Integer.parseInt(value);
        return number < min || number > max ? null : number;
    }

    private static Double decimal(String value) {
        if (value == null || value.isEmpty() || value.length() > 8 || !value.matches("[0-9]{1,3}(\\.[0-9]{1,2})?")) return null;
        return Double.parseDouble(value);
    }

    private static <E extends Enum<E>> E enumValue(Class<E> type, String value) {
        if (value == null || value.isBlank()) return null;
        try {
            return Enum.valueOf(type, value.trim().toUpperCase(Locale.ROOT).replace('-', '_'));
        } catch (IllegalArgumentException ex) {
            return null;
        }
    }

    private static List<String> parseLevels(String raw, List<String> errors) {
        List<String> out = new ArrayList<>();
        if (raw == null || raw.isBlank() || raw.trim().equalsIgnoreCase("any")) return out;
        for (String part : raw.split("[,\\s]+")) {
            if (part.isBlank()) continue;
            String level = part.trim().toUpperCase(Locale.ROOT);
            if (level.equals("WARNING")) level = "WARN";
            if (!LEVELS.contains(level)) {
                errors.add("Unknown log level \"" + part.trim() + "\". Use INFO, WARN, ERROR or FATAL.");
                return List.of();
            }
            if (!out.contains(level)) out.add(level);
        }
        return out;
    }

    /** Null when the pattern is acceptable, otherwise the sentence to show. */
    public static String patternProblem(String pattern, PatternMode mode) {
        if (pattern == null || pattern.isEmpty()) return "Enter the text or pattern to look for.";
        if (pattern.length() > MAX_PATTERN) return "The pattern is too long (at most " + MAX_PATTERN + " characters).";
        for (int i = 0; i < pattern.length(); i++) {
            char c = pattern.charAt(i);
            if (c < 0x20 || c == 0x7f) return "The pattern must not contain control characters.";
        }
        if (mode == PatternMode.SUBSTRING) {
            return pattern.isBlank() ? "The text must not be blank." : null;
        }
        String risk = regexRisk(pattern);
        if (risk != null) return risk;
        try {
            Pattern compiled = Pattern.compile(pattern);
            if (compiled.matcher("").find()) return "The regex matches an empty line, so it would fire on everything.";
        } catch (PatternSyntaxException ex) {
            return "The regex is not valid: " + clean(ex.getDescription(), 80) + ".";
        } catch (RuntimeException ex) {
            return "The regex is not valid.";
        }
        return null;
    }

    /**
     * Static ReDoS screen: backreferences, lookarounds, huge counted repeats and a quantified group that itself
     * contains a quantifier or an alternation ({@code (a+)+}, {@code (a|aa)*}) are refused. The matcher additionally
     * runs under a step budget, so a pattern this screen misses is still stopped.
     */
    public static String regexRisk(String p) {
        if (p.matches("(?s).*\\\\[1-9].*") || p.contains("\\k<")) return "Backreferences are not allowed in rule patterns.";
        if (p.contains("(?<=") || p.contains("(?<!") || p.contains("(?=") || p.contains("(?!") || p.contains("(?>")) {
            return "Lookarounds and atomic groups are not allowed in rule patterns.";
        }
        java.util.ArrayDeque<boolean[]> groups = new java.util.ArrayDeque<>(); // {hasQuantifier, hasAlternation}
        boolean inClass = false;
        int n = p.length();
        for (int i = 0; i < n; i++) {
            char c = p.charAt(i);
            if (c == '\\') {
                i++;
                continue;
            }
            if (inClass) {
                if (c == ']') inClass = false;
                continue;
            }
            switch (c) {
                case '[' -> inClass = true;
                case '(' -> groups.push(new boolean[] {false, false});
                case '|' -> {
                    if (!groups.isEmpty()) groups.peek()[1] = true;
                }
                case '*', '+', '?' -> {
                    if (!groups.isEmpty() && !(c == '?' && i > 0 && p.charAt(i - 1) == '(')) groups.peek()[0] = true;
                }
                case '{' -> {
                    int close = p.indexOf('}', i);
                    if (close > i && p.substring(i + 1, close).matches("[0-9]+(,[0-9]*)?")) {
                        for (String number : p.substring(i + 1, close).split(",")) {
                            if (!number.isEmpty() && Integer.parseInt(number.length() > 6 ? "999999" : number) > 200) {
                                return "Counted repeats above 200 are not allowed in rule patterns.";
                            }
                        }
                        if (!groups.isEmpty()) groups.peek()[0] = true;
                    }
                }
                case ')' -> {
                    if (groups.isEmpty()) return null; // syntax error, reported by the compiler
                    boolean[] group = groups.pop();
                    char next = i + 1 < n ? p.charAt(i + 1) : ' ';
                    boolean repeats = next == '*' || next == '+' || next == '{';
                    if (repeats && (group[0] || group[1])) {
                        return "Nested repeats such as (a+)+ or (a|b)* are not allowed in rule patterns.";
                    }
                    if (!groups.isEmpty()) {
                        if (group[0]) groups.peek()[0] = true;
                    }
                }
                default -> { }
            }
        }
        return null;
    }

    /** Null when the target fits the action, otherwise the sentence to show. */
    public static String targetProblem(ActionType action, String target) {
        String t = target == null ? "" : target.trim();
        switch (action) {
            case QUARANTINE_ARTIFACT -> {
                if (t.isEmpty()) return dash.web.Words.pick("Name the plugin or mod file to quarantine, for example Example.jar.", "Name the mod file to quarantine, for example Example.jar.");
                if (t.length() > MAX_TARGET || !TARGET.matcher(t).matches() || t.contains("..")
                        || !t.toLowerCase(Locale.ROOT).endsWith(".jar")) {
                    return "The target must be a plain jar file name such as Example.jar.";
                }
                if (AutopilotDiagnosis.isProtectedName(t)) return "The panel itself and server software can never be a target.";
                return null;
            }
            case RESTORE_CONFIG_FROM_SNAPSHOT -> {
                return t.isEmpty() || t.equalsIgnoreCase("latest") ? null : "This action restores the latest snapshot; leave the target empty.";
            }
            default -> {
                return t.isEmpty() ? null : "This action takes no target.";
            }
        }
    }

    private static String clean(String value, int max) {
        String text = value == null ? "" : value.replaceAll("[\\p{Cntrl}]", " ").trim();
        return text.length() <= max ? text : text.substring(0, max);
    }

    // ------------------------------------------------------------------ bounded matching

    /** Thrown when a pattern spent its character budget. */
    public static final class BudgetExceeded extends RuntimeException {
        private static final long serialVersionUID = 1L;

        BudgetExceeded() {
            super("budget", null, false, false);
        }
    }

    /** Text that counts every character read and stops the match when the budget is spent. */
    private static final class Budgeted implements CharSequence {
        private final String text;
        private final long[] remaining;

        Budgeted(String text, long[] remaining) {
            this.text = text;
            this.remaining = remaining;
        }

        @Override public int length() { return text.length(); }

        @Override public char charAt(int index) {
            if (--remaining[0] < 0L) throw new BudgetExceeded();
            return text.charAt(index);
        }

        @Override public CharSequence subSequence(int start, int end) { return text.substring(start, end); }

        @Override public String toString() { return text; }
    }

    public record LogMatch(int line, long time, String level, String sample) {
    }

    public record LogResult(int matched, long newestMatch, List<LogMatch> samples, int scanned, boolean aborted) {
        public static final LogResult NONE = new LogResult(0, 0L, List.of(), 0, false);
    }

    /**
     * Matches a LOG rule against parsed log entries. {@code windowFrom} is the earliest entry time that counts
     * (0 = no window, used by the dry run). Level and plugin filters apply; a regex that spends its budget aborts the
     * pass (reported) instead of hanging the Autopilot thread.
     */
    public static LogResult matchLog(Rule rule, List<AutopilotDiagnosis.LogEntry> entries, long windowFrom, int maxSamples) {
        if (rule.kind() != Kind.LOG || entries == null || entries.isEmpty()) return LogResult.NONE;
        Pattern regex = null;
        String needle = rule.pattern().toLowerCase(Locale.ROOT);
        if (rule.patternMode() == PatternMode.REGEX) {
            try {
                regex = Pattern.compile(rule.pattern());
            } catch (RuntimeException ex) {
                return LogResult.NONE;
            }
        }
        long[] budget = {BUDGET_PER_PASS};
        int matched = 0;
        int scanned = 0;
        long newest = 0L;
        boolean aborted = false;
        List<LogMatch> samples = new ArrayList<>();
        for (AutopilotDiagnosis.LogEntry entry : entries) {
            if (windowFrom > 0L && entry.time() < windowFrom) continue;
            if (!levelMatches(rule.levels(), entry.level())) continue;
            if (!rule.plugin().isEmpty() && !pluginMatches(rule.plugin(), entry)) continue;
            String text = entry.text();
            if (text.length() > MAX_MATCH_TEXT) text = text.substring(0, MAX_MATCH_TEXT);
            scanned++;
            boolean hit;
            if (regex == null) {
                hit = text.toLowerCase(Locale.ROOT).contains(needle);
            } else {
                long initial = Math.min(BUDGET_PER_ENTRY, budget[0]);
                long[] entryBudget = {initial};
                try {
                    hit = regex.matcher(new Budgeted(text, entryBudget)).find();
                } catch (BudgetExceeded ex) {
                    aborted = true;
                    hit = false;
                }
                budget[0] -= initial - Math.max(0L, entryBudget[0]);
                if (budget[0] <= 0L) {
                    aborted = true;
                    break;
                }
            }
            if (!hit) continue;
            matched++;
            newest = Math.max(newest, entry.time());
            if (samples.size() < maxSamples) {
                samples.add(new LogMatch(entry.line(), entry.time(), entry.level(), sample(entry.message().isEmpty() ? text : entry.message(), text)));
            }
        }
        return new LogResult(matched, newest, List.copyOf(samples), scanned, aborted);
    }

    private static String sample(String message, String full) {
        String line = message.lines().findFirst().orElse("");
        if (line.length() > MAX_SAMPLE_CHARS) line = line.substring(0, MAX_SAMPLE_CHARS);
        return line;
    }

    static boolean levelMatches(List<String> wanted, String level) {
        if (wanted.isEmpty()) return true;
        return level != null && wanted.contains(level.toUpperCase(Locale.ROOT));
    }

    static boolean pluginMatches(String filter, AutopilotDiagnosis.LogEntry entry) {
        String needle = filter.toLowerCase(Locale.ROOT);
        StringBuilder tags = new StringBuilder(entry.logger()).append(' ').append(entry.thread());
        Matcher lead = Pattern.compile("^(?:\\s*\\[[^\\]]{1,60}])+").matcher(entry.message());
        if (lead.find()) tags.append(' ').append(lead.group());
        return tags.toString().toLowerCase(Locale.ROOT).contains(needle);
    }

    // ------------------------------------------------------------------ other conditions

    public static boolean metricBreached(Rule rule, OptionalDouble tps, OptionalDouble memoryPercent) {
        if (rule.kind() != Kind.METRIC) return false;
        if (rule.metric() == Metric.TPS_BELOW) return tps.isPresent() && tps.getAsDouble() < rule.threshold();
        return memoryPercent.isPresent() && memoryPercent.getAsDouble() > rule.threshold();
    }

    public static Optional<Diagnosis> matchDiagnosis(Rule rule, List<Diagnosis> diagnoses) {
        if (rule.kind() != Kind.DIAGNOSIS || diagnoses == null) return Optional.empty();
        for (Diagnosis diagnosis : diagnoses) {
            if (diagnosis.ruleId().equals(rule.diagnosisType()) && diagnosis.confidence() >= rule.diagnosisMinConfidence()) {
                return Optional.of(diagnosis);
            }
        }
        return Optional.empty();
    }

    /**
     * Fire gate shared by all conditions: enough hits, something newer than the last time the rule reacted, and the
     * per-rule cooldown (the Autopilot cooldown) since it last fired.
     */
    public static boolean shouldFire(Rule rule, int matched, long newestEvent, long now, long cooldownMillis) {
        if (!rule.enabled() || matched < rule.minOccurrences()) return false;
        if (newestEvent <= rule.lastEventAt()) return false;
        return rule.lastFiredAt() <= 0L || now - rule.lastFiredAt() >= cooldownMillis;
    }

    // ------------------------------------------------------------------ built-in conflicts

    private static final Pattern LEVEL_IN_LINE = Pattern.compile("(?i)[\\s/\\[](FATAL|ERROR|WARN(?:ING)?|INFO)]");

    static String levelOf(String line) {
        Matcher m = LEVEL_IN_LINE.matcher(line == null ? "" : line);
        if (!m.find()) return "";
        String level = m.group(1).toUpperCase(Locale.ROOT);
        return level.equals("WARNING") ? "WARN" : level;
    }

    /** Whether an enabled notify-only rule with the silence flag covers this built-in finding. */
    public static boolean silences(Rule rule, Diagnosis diagnosis) {
        if (!rule.enabled() || !rule.silenceBuiltin() || rule.delivery() != Delivery.NOTIFY) return false;
        if (rule.kind() == Kind.DIAGNOSIS) {
            return diagnosis.ruleId().equals(rule.diagnosisType()) && diagnosis.confidence() >= rule.diagnosisMinConfidence();
        }
        if (rule.kind() != Kind.LOG || diagnosis.occurrences() < rule.minOccurrences()) return false;
        List<AutopilotDiagnosis.LogEntry> pseudo = new ArrayList<>();
        for (EvidenceLine line : diagnosis.evidence()) {
            String raw = line.text() == null ? "" : line.text();
            // evidence lines often carry no level; an unknown level cannot rule the line out (silencing is the safe direction)
            String level = levelOf(raw);
            if (level.isEmpty() && !rule.levels().isEmpty()) level = rule.levels().get(0);
            pseudo.add(new AutopilotDiagnosis.LogEntry(line.line(), line.timestamp(), level, "", "", raw, raw));
        }
        return matchLog(rule, pseudo, 0L, 0).matched() > 0;
    }

    /** First rule that silences the finding (rule order = creation order), or empty. */
    public static Optional<Rule> silencer(List<Rule> rules, Diagnosis diagnosis) {
        for (Rule rule : rules) {
            if (silences(rule, diagnosis)) return Optional.of(rule);
        }
        return Optional.empty();
    }

    /** "Notify only" wins over a built-in action: everything except the notification is blocked. */
    public static PolicyDecision restrict(PolicyDecision decision, Rule silencer) {
        if (silencer == null || decision.action() == ActionType.NOTIFY) return decision;
        return new PolicyDecision(decision.action(), decision.target(), PolicyOutcome.BLOCKED,
                List.of("Silenced by your custom rule \"" + silencer.name() + "\" (notify only)."));
    }

    /**
     * A rule's request can never be more than what it asked for: a proposing rule is capped at "queue for a human",
     * even when the policy would have executed the action.
     */
    public static PolicyDecision cap(PolicyDecision decision, Delivery delivery) {
        if (delivery == Delivery.PROPOSE && decision.outcome() == PolicyOutcome.EXECUTE) {
            return new PolicyDecision(decision.action(), decision.target(), PolicyOutcome.QUEUE,
                    List.of("Custom rule proposes this action; an operator has to approve it."));
        }
        return decision;
    }

    // ------------------------------------------------------------------ presets

    public record Preset(String id, String title, String description, Map<String, String> fields) {
    }

    /** Ready-made examples for the editor; each is a complete, valid save request. */
    public static List<Preset> presets() {
        List<Preset> out = new ArrayList<>();
        out.add(preset("port-in-use", "Port in use -> notify only",
                "Tell people when the server cannot bind its port. Also keeps the built-in finding from proposing anything.",
                "kind", "LOG", "pattern", "(?i)address already in use|failed to bind to port", "pattern_mode", "REGEX",
                "levels", "ERROR,FATAL", "delivery", "NOTIFY", "silence_builtin", "true"));
        out.add(preset("oom-restart", "OutOfMemoryError -> propose restart",
                "Queue a restart for approval when the log shows an out-of-memory error. Needs the main admin.",
                "kind", "LOG", "pattern", "java.lang.OutOfMemoryError", "pattern_mode", "SUBSTRING", "levels", "ERROR,FATAL",
                "delivery", "PROPOSE", "rule_action", "RESTART_SERVER", "confidence", "80"));
        out.add(preset("low-tps", "Low TPS -> notify",
                "Notify when the server stays below 12 TPS for five checks in a row (about five minutes).",
                "kind", "METRIC", "metric", "TPS_BELOW", "threshold", "12", "min_occurrences", "5", "delivery", "NOTIFY"));
        out.add(preset("memory-high", "Memory above 92% -> notify",
                "Notify when heap use stays above 92 percent for three checks in a row.",
                "kind", "METRIC", "metric", "MEMORY_ABOVE", "threshold", "92", "min_occurrences", "3", "delivery", "NOTIFY"));
        out.add(preset("disk-cleanup", "Disk full -> propose cleanup",
                "When Autopilot diagnoses a full disk, queue the retention cleanup for approval.",
                "kind", "DIAGNOSIS", "diagnosis_type", "DISK_FULL", "delivery", "PROPOSE", "rule_action", "APPLY_RETENTION", "confidence", "80"));
        out.add(preset("watchdog-notify", "Stalled tick -> notify only",
                "Tell people about a watchdog stall and keep Autopilot from acting on it.",
                "kind", "DIAGNOSIS", "diagnosis_type", "WATCHDOG", "delivery", "NOTIFY", "silence_builtin", "true"));
        return List.copyOf(out);
    }

    private static Preset preset(String id, String title, String description, String... pairs) {
        Map<String, String> fields = new LinkedHashMap<>();
        fields.put("name", title);
        for (int i = 0; i + 1 < pairs.length; i += 2) fields.put(pairs[i], pairs[i + 1]);
        return new Preset(id, title, description, Map.copyOf(fields));
    }

    /** One-line description for audit entries (no secrets: patterns are the operator's own text). */
    public static String describe(Rule rule) {
        StringBuilder out = new StringBuilder(rule.name()).append(" | ").append(rule.kind().name().toLowerCase(Locale.ROOT));
        switch (rule.kind()) {
            case LOG -> out.append(" ").append(rule.patternMode().name().toLowerCase(Locale.ROOT)).append(" '")
                    .append(clean(rule.pattern(), 80)).append("' x").append(rule.minOccurrences()).append("/").append(rule.windowMinutes()).append("m");
            case DIAGNOSIS -> out.append(" ").append(rule.diagnosisType()).append(" >=").append(rule.diagnosisMinConfidence());
            default -> out.append(" ").append(rule.metric()).append(" ").append(rule.threshold()).append(" x").append(rule.minOccurrences());
        }
        out.append(" | ").append(rule.delivery().name().toLowerCase(Locale.ROOT));
        if (rule.delivery() != Delivery.NOTIFY) {
            out.append(" ").append(rule.action()).append(rule.target().isEmpty() ? "" : " " + rule.target())
                    .append(" conf=").append(rule.confidence());
        }
        if (rule.silenceBuiltin()) out.append(" | silences built-in");
        out.append(rule.enabled() ? " | enabled" : " | disabled");
        return out.toString();
    }
}
