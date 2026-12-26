package dash.data;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeSet;

/**
 * Learning statistics of the Autopilot: how often its actions were right, how often people rejected or undid them, per
 * diagnosis type, over 30 and 90 days, and a transparent suggestion for the AUTO confidence threshold. All math is here
 * and nothing else: pure Java, no I/O, no clock (the caller passes {@code now}), identical in Dash, ForgeDash and
 * FabricDash. The outcome rows carry no names, actors, targets or log text, only categories and numbers.
 */
public final class AutopilotStats {
    private AutopilotStats() {
    }

    /** Verified results needed before any rate or suggestion is shown as meaningful. */
    public static final int MIN_SAMPLES = 10;
    /** Share of verified fixes a threshold must have shown to be suggested. */
    public static final double TARGET_RATE = 0.95;
    /** Verified results needed in each window before a trend direction is claimed. */
    public static final int MIN_TREND_SAMPLES = 5;
    /** Rate change (absolute) that counts as a trend. */
    public static final double TREND_DELTA = 0.05;
    public static final int WEEKS = 13;
    private static final long DAY = 24L * 3_600_000L;

    public static final String ORIGIN_AUTO = "AUTO";
    public static final String ORIGIN_APPROVED = "APPROVED";
    public static final String ORIGIN_MANUAL = "MANUAL";
    public static final String ORIGIN_PROPOSED = "PROPOSED";

    /** One proposal and what became of it (a row of {@code intel_autopilot_outcome}). */
    public record Outcome(String ruleId, String category, String culpritKind, String action, int confidence,
            long createdAt, String origin, String result, long executedAt, String verification, long undoneAt,
            boolean undoneByHuman) {
        /** NOTIFY and snapshots never change the server; they are not "fixes" and stay out of the rates. */
        public boolean actionable() {
            return !"NOTIFY".equals(action) && !"CAPTURE_SNAPSHOT".equals(action) && !"FOLLOW_UP".equals(category);
        }

        public boolean executed() { return executedAt > 0L; }
        public boolean fixed() { return AutopilotModels.RESULT_RESOLVED.equals(verification); }
        public boolean notFixed() { return AutopilotModels.RESULT_STILL_FAILING.equals(verification); }
        public boolean verified() { return fixed() || notFixed(); }
        public boolean rejected() { return AutopilotModels.RESULT_REJECTED.equals(result); }
        public boolean cancelled() { return AutopilotModels.RESULT_CANCELLED.equals(result); }
        public boolean failed() { return AutopilotModels.RESULT_FAILED.equals(result); }
    }

    /** Counters for one slice of the data. */
    public record Counts(int proposed, int autoExecuted, int approved, int manual, int executed, int rejected,
            int cancelled, int failed, int undone, int undoneByHuman, int fixed, int notFixed, int unverified,
            int approvedAny) {
        /** Verified fixed divided by executed; null when nothing was executed. */
        public Double rightRate() { return executed == 0 ? null : (double) fixed / executed; }

        /** Verified fixed divided by all verified results; null when nothing was verified yet. */
        public Double verifiedRate() { return fixed + notFixed == 0 ? null : (double) fixed / (fixed + notFixed); }

        /** Humans decided on a proposal: rejected or approved. */
        public int decided() { return rejected + approvedAny; }

        /** Share of human decisions that were rejections; null when nobody decided yet. */
        public Double rejectRate() { return decided() == 0 ? null : (double) rejected / decided(); }

        /** Share of executed actions a person undid; null when nothing was executed. */
        public Double undoRate() { return executed == 0 ? null : (double) undoneByHuman / executed; }
    }

    public record Group(String key, Counts counts) {
    }

    /** The counts of one period, also split by type of problem and by kind of culprit. */
    public record Window(int days, Counts counts, List<Group> byType, List<Group> byKind) {
    }

    public record Week(long start, int executed, int fixed, int notFixed, int rejected) {
    }

    public record Candidate(int threshold, int samples, int fixed, double rate, boolean meets) {
    }

    /** The suggested {@code autopilot.min-confidence}, with everything that led to it. */
    public record Suggestion(boolean enough, int verifiedSamples, int minSamples, double targetRate, Integer suggested,
            int current, String relation, String reasoning, List<Candidate> candidates) {
    }

    public record Report(long generatedAt, Counts total, List<Group> byType, List<Group> byKind, List<Group> byAction,
            Window last30, Window previous30, Window last90, String trend, String trendText, List<Week> weeks,
            Suggestion suggestion, boolean enoughData, int totalRows) {
    }

    // ------------------------------------------------------------------ computation

    public static Report compute(List<Outcome> rows, long now, int currentThreshold) {
        List<Outcome> actionable = new ArrayList<>();
        for (Outcome row : rows) if (row.actionable()) actionable.add(row);
        Counts total = count(actionable);
        Window last30 = window(30, between(actionable, now - 30 * DAY, now + DAY));
        Window prev30 = window(30, between(actionable, now - 60 * DAY, now - 30 * DAY));
        Window last90 = window(90, between(actionable, now - 90 * DAY, now + DAY));
        String[] trend = trend(last30.counts(), prev30.counts());
        boolean enough = total.fixed() + total.notFixed() >= MIN_SAMPLES;
        return new Report(now, total, groups(actionable, "type"), groups(actionable, "kind"), groups(actionable, "action"),
                last30, prev30, last90, trend[0], trend[1],
                weeks(actionable, now), suggest(actionable, currentThreshold), enough, actionable.size());
    }

    private static Window window(int days, List<Outcome> rows) {
        return new Window(days, count(rows), groups(rows, "type"), groups(rows, "kind"));
    }

    private static List<Outcome> between(List<Outcome> rows, long from, long to) {
        List<Outcome> out = new ArrayList<>();
        for (Outcome row : rows) if (row.createdAt() >= from && row.createdAt() < to) out.add(row);
        return out;
    }

    public static Counts count(List<Outcome> rows) {
        int proposed = 0, auto = 0, approved = 0, manual = 0, executed = 0, rejected = 0, cancelled = 0, failed = 0;
        int undone = 0, undoneHuman = 0, fixed = 0, notFixed = 0, unverified = 0, approvedAny = 0;
        for (Outcome row : rows) {
            if (!row.actionable()) continue;
            proposed++;
            if (row.rejected()) rejected++;
            if (row.cancelled()) cancelled++;
            if (row.failed()) failed++;
            if (ORIGIN_APPROVED.equals(row.origin()) && !row.rejected() && !row.cancelled()) approvedAny++;
            if (row.executed()) {
                executed++;
                if (ORIGIN_AUTO.equals(row.origin())) auto++;
                else if (ORIGIN_APPROVED.equals(row.origin())) approved++;
                else manual++;
                if (row.fixed()) fixed++;
                else if (row.notFixed()) notFixed++;
                else unverified++;
                if (row.undoneAt() > 0L) {
                    undone++;
                    if (row.undoneByHuman()) undoneHuman++;
                }
            }
        }
        return new Counts(proposed, auto, approved, manual, executed, rejected, cancelled, failed, undone, undoneHuman,
                fixed, notFixed, unverified, approvedAny);
    }

    private static List<Group> groups(List<Outcome> rows, String by) {
        Map<String, List<Outcome>> buckets = new LinkedHashMap<>();
        for (Outcome row : rows) {
            String key = switch (by) {
                case "type" -> row.ruleId().isBlank() ? "UNKNOWN" : row.ruleId();
                case "kind" -> row.culpritKind().isBlank() ? "UNKNOWN" : row.culpritKind();
                default -> row.action();
            };
            buckets.computeIfAbsent(key, k -> new ArrayList<>()).add(row);
        }
        List<Group> out = new ArrayList<>();
        for (Map.Entry<String, List<Outcome>> entry : buckets.entrySet()) out.add(new Group(entry.getKey(), count(entry.getValue())));
        out.sort(Comparator.comparingInt((Group g) -> g.counts().proposed()).reversed().thenComparing(Group::key));
        return List.copyOf(out);
    }

    private static List<Week> weeks(List<Outcome> rows, long now) {
        int[] executed = new int[WEEKS];
        int[] fixed = new int[WEEKS];
        int[] notFixed = new int[WEEKS];
        int[] rejected = new int[WEEKS];
        for (Outcome row : rows) {
            long age = now - row.createdAt();
            if (age < 0L) age = 0L;
            int back = (int) (age / (7 * DAY));
            if (back >= WEEKS) continue;
            int slot = WEEKS - 1 - back;
            if (row.executed()) executed[slot]++;
            if (row.fixed()) fixed[slot]++;
            if (row.notFixed()) notFixed[slot]++;
            if (row.rejected()) rejected[slot]++;
        }
        List<Week> out = new ArrayList<>();
        for (int i = 0; i < WEEKS; i++) {
            out.add(new Week(now - (long) (WEEKS - i) * 7 * DAY, executed[i], fixed[i], notFixed[i], rejected[i]));
        }
        return List.copyOf(out);
    }

    private static String[] trend(Counts recent, Counts before) {
        int recentN = recent.fixed() + recent.notFixed();
        int beforeN = before.fixed() + before.notFixed();
        if (recentN < MIN_TREND_SAMPLES || beforeN < MIN_TREND_SAMPLES) {
            return new String[] {"unknown", "Not enough verified results in the last two 30-day periods to call a trend (" + MIN_TREND_SAMPLES
                    + " needed in each, found " + recentN + " and " + beforeN + ")."};
        }
        double now = recent.verifiedRate();
        double then = before.verifiedRate();
        double delta = now - then;
        String detail = " Verified fixes: " + percent(now) + " in the last 30 days (" + recentN + " results) against "
                + percent(then) + " in the 30 days before (" + beforeN + " results).";
        if (delta >= TREND_DELTA) return new String[] {"improving", "Improving." + detail};
        if (delta <= -TREND_DELTA) return new String[] {"declining", "Declining." + detail};
        return new String[] {"steady", "Steady (change under " + (int) Math.round(TREND_DELTA * 100) + " points)." + detail};
    }

    // ------------------------------------------------------------------ threshold suggestion

    /**
     * The lowest confidence threshold at which every past executed action at or above it was verified fixed at least
     * {@link #TARGET_RATE} of the time with at least {@link #MIN_SAMPLES} verified results. Only executed actions whose
     * verification finished (fixed or not fixed) count. The candidates are all distinct confidences seen, so the table
     * shows exactly what the suggestion was picked from.
     */
    public static Suggestion suggest(List<Outcome> rows, int currentThreshold) {
        List<Outcome> samples = new ArrayList<>();
        for (Outcome row : rows) if (row.actionable() && row.executed() && row.verified()) samples.add(row);
        if (samples.size() < MIN_SAMPLES) {
            return new Suggestion(false, samples.size(), MIN_SAMPLES, TARGET_RATE, null, currentThreshold, "none",
                    "Not enough data yet: " + samples.size() + " of " + MIN_SAMPLES + " verified results needed. A suggestion appears "
                            + "once Autopilot has seen enough executed actions whose outcome was checked.", List.of());
        }
        TreeSet<Integer> levels = new TreeSet<>();
        for (Outcome sample : samples) levels.add(Math.max(50, Math.min(100, sample.confidence())));
        List<Candidate> candidates = new ArrayList<>();
        Candidate pick = null;
        for (int level : levels) {
            int n = 0;
            int fixed = 0;
            for (Outcome sample : samples) {
                if (sample.confidence() >= level) {
                    n++;
                    if (sample.fixed()) fixed++;
                }
            }
            double rate = n == 0 ? 0.0 : (double) fixed / n;
            boolean meets = n >= MIN_SAMPLES && rate >= TARGET_RATE;
            Candidate candidate = new Candidate(level, n, fixed, rate, meets);
            candidates.add(candidate);
            if (meets && pick == null) pick = candidate;
        }
        String base = "Looked at " + samples.size() + " executed actions with a verified result. For each confidence level the table "
                + "shows how many actions at or above it were fixed. ";
        if (pick == null) {
            return new Suggestion(true, samples.size(), MIN_SAMPLES, TARGET_RATE, null, currentThreshold, "none",
                    base + "No threshold reached " + percent(TARGET_RATE) + " fixed with at least " + MIN_SAMPLES + " results, "
                            + "so there is nothing to suggest; keep the current " + currentThreshold + "% or higher.", List.copyOf(candidates));
        }
        String relation = pick.threshold() < currentThreshold ? "lower" : pick.threshold() > currentThreshold ? "higher" : "same";
        String why = base + "Lowest threshold where at least " + percent(TARGET_RATE) + " were fixed (and at least " + MIN_SAMPLES
                + " results): " + pick.threshold() + "% (" + pick.fixed() + " of " + pick.samples() + " fixed = " + percent(pick.rate()) + "). "
                + switch (relation) {
                    case "lower" -> "Your current threshold of " + currentThreshold + "% is stricter than the data needs.";
                    case "higher" -> "Your current threshold of " + currentThreshold + "% is lower than the data supports.";
                    default -> "This is your current threshold.";
                } + " Past results only cover actions that were allowed to run, so this is a guide, not a guarantee.";
        return new Suggestion(true, samples.size(), MIN_SAMPLES, TARGET_RATE, pick.threshold(), currentThreshold, relation, why,
                List.copyOf(candidates));
    }

    public static String percent(double rate) {
        return Math.round(rate * 1000.0) / 10.0 + "%";
    }
}
