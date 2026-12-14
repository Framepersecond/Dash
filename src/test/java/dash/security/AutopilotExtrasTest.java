package dash.security;

import dash.data.AutopilotDiagnosis;
import dash.data.AutopilotEngine;
import dash.data.AutopilotModels.ActionOutcome;
import dash.data.AutopilotModels.ActionResult;
import dash.data.AutopilotModels.ActionType;
import dash.data.AutopilotModels.ArtifactInfo;
import dash.data.AutopilotModels.AutopilotEvent;
import dash.data.AutopilotModels.Diagnosis;
import dash.data.AutopilotModels.EventKind;
import dash.data.AutopilotModels.GuardOutcome;
import dash.data.AutopilotModels.JournalEntry;
import dash.data.AutopilotModels.Platform;
import dash.data.AutopilotModels.PolicyDecision;
import dash.data.AutopilotModels.PolicyOutcome;
import dash.data.AutopilotModels.Settings;
import dash.data.AutopilotRules;
import dash.data.AutopilotStats;
import dash.web.AutopilotApi;
import dash.web.AutopilotExtras;

import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.Statement;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.OptionalDouble;
import java.util.OptionalLong;

/**
 * Wave 4 Autopilot extras: learning statistics and the threshold suggestion (A1), custom rules with their safety
 * invariants (A2) and the snooze after a rejection (A4). All time is a fake clock; nothing depends on the wall clock.
 */
public final class AutopilotExtrasTest {
    private AutopilotExtrasTest() {
    }

    private static final long NOW = Instant.parse("2026-10-25T12:30:00Z").toEpochMilli();
    private static final long MINUTE = 60_000L;
    private static final long HOUR = 60L * MINUTE;
    private static final long DAY = 24L * HOUR;

    public static void main(String[] args) throws Exception {
        run();
    }

    public static void run() throws Exception {
        testStatsMath();
        testThresholdSuggestion();
        testRuleValidation();
        testPresetsAreValid();
        testRegexSafety();
        testLogMatching();
        testRuleStorageAndPermissions();
        testRuleNotifications();
        testRuleActionsStayUnderPolicy();
        testSilenceBuiltin();
        testRuleVerificationAndStats();
        testDryRun();
        testSnooze();
        testSnoozeNeverAndRelease();
        testSnoozePersistsAcrossRestart();
        testLegacyMigration();
        testApiAndExport();
        System.out.println("AutopilotExtrasTest: all checks passed");
    }

    // ------------------------------------------------------------------ A1

    private static AutopilotStats.Outcome outcome(String type, String kind, String action, int confidence, long ageDays, String origin,
            String result, boolean executed, String verification, boolean undoneHuman) {
        long created = NOW - ageDays * DAY;
        return new AutopilotStats.Outcome(type, "CAT", kind, action, confidence, created, origin, result,
                executed ? created + MINUTE : 0L, verification, undoneHuman ? created + HOUR : 0L, undoneHuman);
    }

    private static void testStatsMath() {
        List<AutopilotStats.Outcome> rows = new ArrayList<>();
        // 6 fixed, 2 not fixed, 1 unverified, all executed automatically
        for (int i = 0; i < 6; i++) rows.add(outcome("PLUGIN_LOAD_FAILURE", "ARTIFACT", "QUARANTINE_ARTIFACT", 90, 2 + i, "AUTO", "RESOLVED", true, "RESOLVED", false));
        for (int i = 0; i < 2; i++) rows.add(outcome("PLUGIN_LOAD_FAILURE", "ARTIFACT", "QUARANTINE_ARTIFACT", 90, 3 + i, "AUTO", "STILL_FAILING", true, "STILL_FAILING", false));
        rows.add(outcome("DISK_FULL", "SYSTEM", "APPLY_RETENTION", 92, 1, "AUTO", "PENDING_VERIFY", true, "", false));
        // 2 approved by a person (one undone by a person), 3 rejected, 1 cancelled, 1 failed
        rows.add(outcome("OOM", "SYSTEM", "RESTART_SERVER", 80, 5, "APPROVED", "EXECUTED", true, "", true));
        rows.add(outcome("PLUGIN_LOAD_FAILURE", "ARTIFACT", "QUARANTINE_ARTIFACT", 70, 40, "APPROVED", "RESOLVED", true, "RESOLVED", false));
        for (int i = 0; i < 3; i++) rows.add(outcome("OOM", "SYSTEM", "RESTART_SERVER", 80, 6 + i, "PROPOSED", "REJECTED", false, "", false));
        rows.add(outcome("OOM", "SYSTEM", "RESTART_SERVER", 80, 9, "PROPOSED", "CANCELLED", false, "", false));
        rows.add(outcome("WORLD_ERROR", "SYSTEM", "QUARANTINE_ARTIFACT", 75, 4, "APPROVED", "FAILED", false, "", false));
        // never counted: notifications, snapshots and restart follow-ups
        rows.add(outcome("PLUGIN_LOAD_FAILURE", "ARTIFACT", "NOTIFY", 90, 1, "AUTO", "EXECUTED", true, "", false));
        rows.add(outcome("PLUGIN_LOAD_FAILURE", "ARTIFACT", "CAPTURE_SNAPSHOT", 90, 1, "AUTO", "EXECUTED", true, "", false));
        rows.add(new AutopilotStats.Outcome("RESTART", "FOLLOW_UP", "ARTIFACT", "RESTART_SERVER", 90, NOW, "AUTO", "EXECUTED", NOW, "", 0L, false));

        AutopilotStats.Report report = AutopilotStats.compute(rows, NOW, 90);
        AutopilotStats.Counts t = report.total();
        check(t.proposed() == 16 && report.totalRows() == 16, "only fixing actions count as proposals: " + t.proposed());
        check(t.executed() == 11 && t.autoExecuted() == 9 && t.approved() == 2 && t.manual() == 0, "executed split by who started it: " + t);
        check(t.fixed() == 7 && t.notFixed() == 2 && t.unverified() == 2, "verified fixed / not fixed / unverified: " + t);
        check(near(t.rightRate(), 7.0 / 11.0) && near(t.verifiedRate(), 7.0 / 9.0), "right rate = fixed / executed, verified rate = fixed / verified");
        check(t.rejected() == 3 && t.cancelled() == 1 && t.failed() == 1, "rejected, cancelled, failed counted: " + t);
        check(t.decided() == 3 + 3 && near(t.rejectRate(), 3.0 / 6.0), "reject rate = rejected / (rejected + approved): " + t.decided());
        check(t.undone() == 1 && t.undoneByHuman() == 1 && near(t.undoRate(), 1.0 / 11.0), "undo rate counts only people");
        check(!report.enoughData() && t.fixed() + t.notFixed() == 9, "9 verified results is not enough data");
        Map<String, AutopilotStats.Counts> byType = new HashMap<>();
        report.byType().forEach(g -> byType.put(g.key(), g.counts()));
        check(byType.get("OOM").proposed() == 5 && byType.get("OOM").rejected() == 3 && byType.get("PLUGIN_LOAD_FAILURE").fixed() == 7,
                "per diagnosis type counts");
        check(report.byKind().stream().anyMatch(g -> g.key().equals("ARTIFACT")) && report.byAction().get(0).counts().proposed() >= 1,
                "per culprit kind and per action groups exist");
        check(report.last30().counts().proposed() == 15 && report.last90().counts().proposed() == 16
                        && report.previous30().counts().proposed() == 1, "30 / 90 day windows: " + report.last30().counts().proposed());
        check(report.weeks().size() == AutopilotStats.WEEKS && report.weeks().stream().mapToInt(AutopilotStats.Week::executed).sum() == 11,
                "weekly buckets cover the executed actions of the last 13 weeks");
        check("unknown".equals(report.trend()), "no trend claim without enough results in both periods: " + report.trendText());

        // trend: improving and declining need 5 verified results in each period
        List<AutopilotStats.Outcome> trend = new ArrayList<>();
        for (int i = 0; i < 5; i++) trend.add(outcome("OOM", "SYSTEM", "RESTART_SERVER", 90, 40 + i, "AUTO", "RESOLVED", true, i < 3 ? "RESOLVED" : "STILL_FAILING", false));
        for (int i = 0; i < 5; i++) trend.add(outcome("OOM", "SYSTEM", "RESTART_SERVER", 90, 2 + i, "AUTO", "RESOLVED", true, "RESOLVED", false));
        check("improving".equals(AutopilotStats.compute(trend, NOW, 90).trend()), "60% to 100% is improving");
        List<AutopilotStats.Outcome> worse = new ArrayList<>();
        for (int i = 0; i < 5; i++) worse.add(outcome("OOM", "SYSTEM", "RESTART_SERVER", 90, 40 + i, "AUTO", "RESOLVED", true, "RESOLVED", false));
        for (int i = 0; i < 5; i++) worse.add(outcome("OOM", "SYSTEM", "RESTART_SERVER", 90, 2 + i, "AUTO", "RESOLVED", true, i < 2 ? "RESOLVED" : "STILL_FAILING", false));
        check("declining".equals(AutopilotStats.compute(worse, NOW, 90).trend()), "100% to 40% is declining");
        List<AutopilotStats.Outcome> same = new ArrayList<>();
        for (int i = 0; i < 5; i++) same.add(outcome("OOM", "SYSTEM", "RESTART_SERVER", 90, 40 + i, "AUTO", "RESOLVED", true, "RESOLVED", false));
        for (int i = 0; i < 5; i++) same.add(outcome("OOM", "SYSTEM", "RESTART_SERVER", 90, 2 + i, "AUTO", "RESOLVED", true, "RESOLVED", false));
        check("steady".equals(AutopilotStats.compute(same, NOW, 90).trend()), "no change is steady");
        check(AutopilotStats.compute(List.of(), NOW, 90).total().rightRate() == null, "empty data has no rates, not 0% or NaN");
    }

    private static void testThresholdSuggestion() {
        // not enough data
        List<AutopilotStats.Outcome> few = new ArrayList<>();
        for (int i = 0; i < 9; i++) few.add(outcome("OOM", "SYSTEM", "RESTART_SERVER", 95, i, "AUTO", "RESOLVED", true, "RESOLVED", false));
        AutopilotStats.Suggestion s = AutopilotStats.suggest(few, 90);
        check(!s.enough() && s.suggested() == null && s.reasoning().startsWith("Not enough data yet") && s.candidates().isEmpty(),
                "9 samples: 'not enough data yet', no suggestion: " + s.reasoning());

        // 12 at 95-100 all fixed, 10 at 75 with 7 fixed, 6 at 60 with 2 fixed
        List<AutopilotStats.Outcome> rows = new ArrayList<>();
        for (int i = 0; i < 12; i++) rows.add(outcome("PLUGIN_LOAD_FAILURE", "ARTIFACT", "QUARANTINE_ARTIFACT", i % 2 == 0 ? 95 : 100, i, "AUTO", "RESOLVED", true, "RESOLVED", false));
        for (int i = 0; i < 10; i++) rows.add(outcome("PLUGIN_LOAD_FAILURE", "ARTIFACT", "QUARANTINE_ARTIFACT", 75, i, "APPROVED", "RESOLVED", true, i < 7 ? "RESOLVED" : "STILL_FAILING", false));
        for (int i = 0; i < 6; i++) rows.add(outcome("OOM", "SYSTEM", "RESTART_SERVER", 60, i, "APPROVED", "RESOLVED", true, i < 2 ? "RESOLVED" : "STILL_FAILING", false));
        s = AutopilotStats.suggest(rows, 90);
        check(s.enough() && s.verifiedSamples() == 28 && s.suggested() != null && s.suggested() == 95, "suggests the lowest threshold with >=95% fixed: " + s.suggested());
        AutopilotStats.Candidate at60 = s.candidates().get(0);
        AutopilotStats.Candidate at75 = s.candidates().get(1);
        check(at60.threshold() == 60 && at60.samples() == 28 && at60.fixed() == 12 + 7 + 2 && !at60.meets(), "table row for 60%: " + at60);
        check(at75.threshold() == 75 && at75.samples() == 22 && at75.fixed() == 19 && !at75.meets() && near(at75.rate(), 19.0 / 22.0),
                "table row for 75%: 22 actions, 19 fixed, below 95%");
        check(s.candidates().get(2).threshold() == 95 && s.candidates().get(2).meets() && s.candidates().get(2).samples() == 12,
                "the 95% row has 12 results, all fixed");
        check("higher".equals(s.relation()) && s.reasoning().contains("12 of 12 fixed") && s.reasoning().contains("95%"),
                "the reasoning names the numbers: " + s.reasoning());
        check("same".equals(AutopilotStats.suggest(rows, 95).relation()) && "lower".equals(AutopilotStats.suggest(rows, 100).relation()),
                "same and lower relations");

        // lowest threshold is picked when everything is fixed
        List<AutopilotStats.Outcome> perfect = new ArrayList<>();
        for (int i = 0; i < 10; i++) perfect.add(outcome("OOM", "SYSTEM", "RESTART_SERVER", 70 + i, i, "AUTO", "RESOLVED", true, "RESOLVED", false));
        check(AutopilotStats.suggest(perfect, 90).suggested() == 70, "all fixed: the lowest seen confidence is suggested");

        // nothing reaches the target
        List<AutopilotStats.Outcome> bad = new ArrayList<>();
        for (int i = 0; i < 12; i++) bad.add(outcome("OOM", "SYSTEM", "RESTART_SERVER", 90, i, "AUTO", "RESOLVED", true, i < 8 ? "RESOLVED" : "STILL_FAILING", false));
        s = AutopilotStats.suggest(bad, 90);
        check(s.enough() && s.suggested() == null && s.reasoning().contains("nothing to suggest"), "no threshold reaches 95%: nothing is suggested: " + s.reasoning());

        // a threshold needs the minimum number of samples itself: 3 perfect results at 100 are not enough
        List<AutopilotStats.Outcome> thin = new ArrayList<>();
        for (int i = 0; i < 9; i++) thin.add(outcome("OOM", "SYSTEM", "RESTART_SERVER", 80, i, "AUTO", "RESOLVED", true, i < 4 ? "RESOLVED" : "STILL_FAILING", false));
        for (int i = 0; i < 3; i++) thin.add(outcome("OOM", "SYSTEM", "RESTART_SERVER", 100, i, "AUTO", "RESOLVED", true, "RESOLVED", false));
        check(AutopilotStats.suggest(thin, 90).suggested() == null, "a threshold backed by fewer than 10 results is never suggested");
        // unverified and failed rows are not samples
        List<AutopilotStats.Outcome> unverified = new ArrayList<>(few);
        for (int i = 0; i < 5; i++) unverified.add(outcome("OOM", "SYSTEM", "RESTART_SERVER", 95, i, "AUTO", "EXECUTED", true, "", false));
        check(AutopilotStats.suggest(unverified, 90).verifiedSamples() == 9, "unverified results do not count as samples");
    }

    // ------------------------------------------------------------------ A2 validation and matching

    private static Map<String, String> fields(String... pairs) {
        Map<String, String> m = new LinkedHashMap<>();
        for (int i = 0; i + 1 < pairs.length; i += 2) m.put(pairs[i], pairs[i + 1]);
        return m;
    }

    private static Map<String, String> logRule(String... extra) {
        Map<String, String> m = fields("name", "Rule", "kind", "LOG", "pattern", "boom");
        for (int i = 0; i + 1 < extra.length; i += 2) m.put(extra[i], extra[i + 1]);
        return m;
    }

    private static void rejects(Map<String, String> input, String why) {
        AutopilotRules.Parsed parsed = AutopilotRules.parse(input);
        check(!parsed.ok(), "must be refused: " + why + " " + input);
    }

    private static void testRuleValidation() {
        AutopilotRules.Parsed ok = AutopilotRules.parse(logRule());
        check(ok.ok() && ok.rule().delivery() == AutopilotRules.Delivery.NOTIFY && ok.rule().enabled() && ok.rule().confidence() == 80
                && ok.rule().windowMinutes() == 10 && ok.rule().minOccurrences() == 1, "defaults: notify only, on, 80, 10 minutes, 1 hit");
        rejects(logRule("name", ""), "empty name");
        rejects(logRule("name", "x".repeat(61)), "name too long");
        rejects(logRule("name", "bad<script>"), "markup in the name");
        rejects(logRule("kind", "NOPE"), "unknown kind");
        rejects(logRule("kind", ""), "missing kind");
        rejects(logRule("pattern", ""), "empty pattern");
        rejects(logRule("pattern", "x".repeat(201)), "pattern too long");
        rejects(logRule("pattern", "a\u0007b"), "control character in the pattern");
        rejects(logRule("pattern", "   "), "blank substring");
        rejects(logRule("pattern_mode", "REGEX", "pattern", "(unclosed"), "invalid regex");
        rejects(logRule("pattern_mode", "REGEX", "pattern", ".*"), "regex matching the empty line");
        rejects(logRule("pattern_mode", "REGEX", "pattern", "a?"), "regex matching the empty line (optional)");
        rejects(logRule("pattern_mode", "REGEX", "pattern", "(a+)+$"), "nested quantifier");
        rejects(logRule("pattern_mode", "REGEX", "pattern", "(a|aa)*b"), "quantified alternation");
        rejects(logRule("pattern_mode", "REGEX", "pattern", "(x)\\1"), "backreference");
        rejects(logRule("pattern_mode", "REGEX", "pattern", "foo(?=bar)"), "lookahead");
        rejects(logRule("pattern_mode", "REGEX", "pattern", "a{1,5000}b"), "huge counted repeat");
        rejects(logRule("pattern_mode", "WILD"), "unknown pattern type");
        rejects(logRule("levels", "LOUD"), "unknown level");
        rejects(logRule("plugin", "bad/plugin"), "plugin filter characters");
        rejects(logRule("min_occurrences", "0"), "zero occurrences");
        rejects(logRule("min_occurrences", "1001"), "too many occurrences");
        rejects(logRule("min_occurrences", "1e3"), "exponent form");
        rejects(logRule("min_occurrences", "٣"), "non-ASCII digit");
        rejects(logRule("window_minutes", "0"), "zero window");
        rejects(logRule("window_minutes", "1441"), "window too large");
        rejects(logRule("enabled", "maybe"), "enabled flag");
        rejects(logRule("id", "bad id!"), "id characters");
        rejects(logRule("delivery", "EXECUTE_EVERYTHING"), "unknown delivery");
        rejects(logRule("delivery", "PROPOSE"), "proposal without an action");
        rejects(logRule("delivery", "PROPOSE", "rule_action", "NOTIFY"), "proposal of a notification");
        rejects(logRule("delivery", "PROPOSE", "rule_action", "FORMAT_DISK"), "unknown action");
        rejects(logRule("delivery", "PROPOSE", "rule_action", "RESTART_SERVER", "target", "x.jar"), "restart with a target");
        rejects(logRule("delivery", "RUN", "rule_action", "QUARANTINE_ARTIFACT"), "quarantine without a target");
        rejects(logRule("delivery", "RUN", "rule_action", "QUARANTINE_ARTIFACT", "target", "../../evil.jar"), "path traversal");
        rejects(logRule("delivery", "RUN", "rule_action", "QUARANTINE_ARTIFACT", "target", "plugins/x.jar"), "path in the target");
        rejects(logRule("delivery", "RUN", "rule_action", "QUARANTINE_ARTIFACT", "target", "x.txt"), "not a jar");
        rejects(logRule("delivery", "RUN", "rule_action", "QUARANTINE_ARTIFACT", "target", "Dash-5.0.0.jar"), "the panel as a target");
        rejects(logRule("delivery", "RUN", "rule_action", "QUARANTINE_ARTIFACT", "target", "paper-1.21.jar"), "server software as a target");
        rejects(logRule("target", "x.jar"), "target on a notify-only rule");
        rejects(logRule("confidence", "49", "delivery", "PROPOSE", "rule_action", "RESTART_SERVER"), "confidence below 50");
        rejects(logRule("confidence", "101", "delivery", "PROPOSE", "rule_action", "RESTART_SERVER"), "confidence above 100");
        rejects(logRule("silence_builtin", "true", "delivery", "PROPOSE", "rule_action", "RESTART_SERVER"), "silence together with an action");
        rejects(fields("name", "M", "kind", "METRIC", "metric", "TPS_BELOW", "threshold", "12", "silence_builtin", "true"), "silence on a metric rule");
        rejects(fields("name", "D", "kind", "DIAGNOSIS", "diagnosis_type", "NOT_A_TYPE"), "unknown diagnosis type");
        rejects(fields("name", "D", "kind", "DIAGNOSIS", "diagnosis_type", "OOM", "diagnosis_min_confidence", "101"), "confidence above 100");
        rejects(fields("name", "M", "kind", "METRIC", "metric", "TPS_BELOW", "threshold", "0.5"), "TPS limit too low");
        rejects(fields("name", "M", "kind", "METRIC", "metric", "TPS_BELOW", "threshold", "25"), "TPS limit too high");
        rejects(fields("name", "M", "kind", "METRIC", "metric", "MEMORY_ABOVE", "threshold", "40"), "memory limit too low");
        rejects(fields("name", "M", "kind", "METRIC", "metric", "MEMORY_ABOVE", "threshold", "100"), "memory limit too high");
        rejects(fields("name", "M", "kind", "METRIC", "metric", "BOGUS", "threshold", "12"), "unknown metric");
        rejects(fields("name", "M", "kind", "METRIC", "metric", "TPS_BELOW", "threshold", "abc"), "threshold not a number");
        rejects(fields("name", "M", "kind", "METRIC", "metric", "TPS_BELOW", "threshold", "12", "min_occurrences", "61"), "too many checks");
        check(AutopilotRules.parse(logRule("levels", "warning, error")).rule().levels().equals(List.of("WARN", "ERROR")), "levels are normalised");
        check(AutopilotRules.parse(logRule("delivery", "PROPOSE", "rule_action", "QUARANTINE_ARTIFACT", "target", "Example-1.2.jar")).ok(),
                "a plain jar name is a valid quarantine target");
        check(AutopilotRules.parse(fields("name", "M", "kind", "METRIC", "metric", "MEMORY_ABOVE", "threshold", "92.5")).ok(), "decimal memory limit");
    }

    private static void testPresetsAreValid() {
        check(AutopilotRules.presets().size() >= 5, "example presets exist");
        boolean port = false;
        boolean oom = false;
        for (AutopilotRules.Preset preset : AutopilotRules.presets()) {
            AutopilotRules.Parsed parsed = AutopilotRules.parse(preset.fields());
            check(parsed.ok(), "preset '" + preset.id() + "' must be a valid rule: " + parsed.errors());
            if (preset.id().equals("port-in-use")) {
                port = parsed.rule().delivery() == AutopilotRules.Delivery.NOTIFY && parsed.rule().silenceBuiltin();
            }
            if (preset.id().equals("oom-restart")) {
                oom = parsed.rule().delivery() == AutopilotRules.Delivery.PROPOSE && parsed.rule().action() == ActionType.RESTART_SERVER;
            }
        }
        check(port && oom, "the documented examples exist: port in use -> notify only, OutOfMemoryError -> propose restart");
    }

    private static AutopilotRules.Rule rawRule(AutopilotRules.PatternMode mode, String pattern) {
        return new AutopilotRules.Rule("r1", "raw", true, AutopilotRules.Kind.LOG, pattern, mode, List.of(), "", 1, 10, "", 0,
                AutopilotRules.Metric.TPS_BELOW, 0, AutopilotRules.Delivery.NOTIFY, ActionType.NOTIFY, "", 80, false, 0, 0, 0, 0, 0, "", "");
    }

    private static List<AutopilotDiagnosis.LogEntry> entries(String... messages) {
        List<AutopilotDiagnosis.LogEntry> out = new ArrayList<>();
        for (int i = 0; i < messages.length; i++) {
            out.add(new AutopilotDiagnosis.LogEntry(i + 1, NOW - (messages.length - i) * MINUTE, "ERROR", "Server thread", "", messages[i], messages[i]));
        }
        return out;
    }

    private static void testRegexSafety() {
        // a pattern that slipped past the screen (built directly) is stopped by the step budget, fast
        String evil = "a".repeat(1800) + "!";
        AutopilotRules.Rule rule = rawRule(AutopilotRules.PatternMode.REGEX, "(a+)+$");
        long started = System.nanoTime();
        AutopilotRules.LogResult result = AutopilotRules.matchLog(rule, entries(evil, evil, evil, evil), 0L, 5);
        long millis = (System.nanoTime() - started) / 1_000_000L;
        check(result.aborted() && result.matched() == 0, "a catastrophic regex is aborted, not run to the end");
        check(millis < 3_000L, "the aborted match finishes quickly (" + millis + " ms)");
        // a normal regex over the same data is unaffected
        AutopilotRules.LogResult fine = AutopilotRules.matchLog(rawRule(AutopilotRules.PatternMode.REGEX, "a{3,5}!"), entries(evil), 0L, 5);
        check(!fine.aborted() && fine.matched() == 1, "a bounded regex matches normally");
        // other well-formed patterns pass the screen
        for (String ok : List.of("(?i)address already in use|failed to bind", "OutOfMemoryError: (Java heap space|Metaspace)", "\\bERROR\\b.*timeout",
                "[0-9]{1,3}\\.[0-9]{1,3}", "Could not load '.*\\.jar'")) {
            check(AutopilotRules.patternProblem(ok, AutopilotRules.PatternMode.REGEX) == null, "ordinary regex accepted: " + ok);
        }
        // the budget is per pass: many expensive lines stop early instead of burning minutes
        List<AutopilotDiagnosis.LogEntry> many = new ArrayList<>();
        for (int i = 0; i < 400; i++) many.add(entries(evil).get(0));
        started = System.nanoTime();
        AutopilotRules.matchLog(rule, many, 0L, 1);
        check((System.nanoTime() - started) / 1_000_000L < 5_000L, "the pass budget bounds the total work");
    }

    private static AutopilotDiagnosis.LogEntry entry(long time, String level, String logger, String message) {
        return new AutopilotDiagnosis.LogEntry(1, time, level, "Server thread", logger, message, message);
    }

    private static void testLogMatching() {
        List<AutopilotDiagnosis.LogEntry> log = List.of(
                entry(NOW - 30 * MINUTE, "ERROR", "", "Boom happened in old code"),
                entry(NOW - 5 * MINUTE, "WARN", "", "[Essentials] boom warning"),
                entry(NOW - 4 * MINUTE, "ERROR", "", "[WorldEdit] BOOM failure"),
                entry(NOW - 3 * MINUTE, "ERROR", "", "[WorldEdit] other"),
                entry(NOW - 2 * MINUTE, "INFO", "", "boom info"));
        AutopilotRules.Rule base = AutopilotRules.parse(logRule("pattern", "boom")).rule();
        check(AutopilotRules.matchLog(base, log, 0L, 5).matched() == 4, "substring match ignores case: 4 lines");
        check(AutopilotRules.matchLog(base, log, NOW - 10 * MINUTE, 5).matched() == 3, "the time window drops the old line");
        AutopilotRules.Rule errors = AutopilotRules.parse(logRule("pattern", "boom", "levels", "ERROR,FATAL")).rule();
        check(AutopilotRules.matchLog(errors, log, 0L, 5).matched() == 2, "level filter: only ERROR lines");
        AutopilotRules.Rule plugin = AutopilotRules.parse(logRule("pattern", "boom", "plugin", "worldedit")).rule();
        AutopilotRules.LogResult byPlugin = AutopilotRules.matchLog(plugin, log, 0L, 5);
        check(byPlugin.matched() == 1 && byPlugin.samples().get(0).sample().contains("WorldEdit"), "plugin filter matches the leading tag only");
        check(AutopilotRules.matchLog(base, log, 0L, 5).newestMatch() == NOW - 2 * MINUTE, "newest match time is reported");
        AutopilotRules.Rule regex = AutopilotRules.parse(logRule("pattern", "^\\[WorldEdit\\] (BOOM|other)", "pattern_mode", "REGEX")).rule();
        check(AutopilotRules.matchLog(regex, log, 0L, 5).matched() == 2, "regex mode");
        // fire gate
        AutopilotRules.Rule rule = AutopilotRules.parse(logRule("min_occurrences", "3")).rule();
        check(!AutopilotRules.shouldFire(rule, 2, NOW, NOW, HOUR) && AutopilotRules.shouldFire(rule, 3, NOW, NOW, HOUR), "min occurrences");
        AutopilotRules.Rule fired = new AutopilotRules.Rule("r", "n", true, rule.kind(), rule.pattern(), rule.patternMode(), List.of(), "", 1, 10, "", 0,
                rule.metric(), 0, rule.delivery(), rule.action(), "", 80, false, 1, NOW - 5 * MINUTE, NOW - 5 * MINUTE, 0, 0, "", "");
        check(!AutopilotRules.shouldFire(fired, 1, NOW - 5 * MINUTE, NOW, HOUR), "the same events never fire twice");
        check(!AutopilotRules.shouldFire(fired, 1, NOW, NOW, HOUR), "new events inside the cooldown wait");
        check(AutopilotRules.shouldFire(fired, 1, NOW, NOW, MINUTE), "new events after the cooldown fire");
        check(!AutopilotRules.shouldFire(fired.withEnabled(false), 5, NOW, NOW + DAY, MINUTE), "a disabled rule never fires");
    }

    // ------------------------------------------------------------------ fixtures

    private static final class MutableClock extends Clock {
        long millis;

        MutableClock(long millis) { this.millis = millis; }
        void advance(long delta) { millis += delta; }
        @Override public ZoneId getZone() { return ZoneId.systemDefault(); }
        @Override public Clock withZone(ZoneId zone) { return this; }
        @Override public Instant instant() { return Instant.ofEpochMilli(millis); }
        @Override public long millis() { return millis; }
    }

    private static final class TestRuntime implements dash.data.AutopilotModels.RuntimeInfo {
        String bootId = "boot-1";
        long bootStartedAt;
        int players;
        OptionalDouble tps = OptionalDouble.empty();
        OptionalDouble memory = OptionalDouble.empty();

        TestRuntime(long bootStartedAt) { this.bootStartedAt = bootStartedAt; }
        @Override public String bootId() { return bootId; }
        @Override public long bootStartedAt() { return bootStartedAt; }
        @Override public int onlinePlayers() { return players; }
        @Override public OptionalLong usableDiskBytes() { return OptionalLong.empty(); }
        @Override public OptionalDouble tps() { return tps; }
        @Override public OptionalDouble memoryUsedPercent() { return memory; }
    }

    private static final class Recorder implements dash.data.AutopilotModels.Notifier {
        final List<AutopilotEvent> events = new ArrayList<>();
        final List<String> audits = new ArrayList<>();

        @Override public void notify(AutopilotEvent event) { events.add(event); }
        @Override public void audit(String actor, String action, String detail) { audits.add(actor + "|" + action + "|" + detail); }
        long count(EventKind kind) { return events.stream().filter(e -> e.kind() == kind).count(); }
        boolean audited(String action) { return audits.stream().anyMatch(a -> a.contains("|" + action + "|")); }
    }

    private static class Backend implements dash.data.AutopilotModels.ActionBackend {
        final List<String> calls = new ArrayList<>();

        @Override public Optional<String> captureSnapshot(String label, String actor) { calls.add("snapshot"); return Optional.of("snap-1"); }
        @Override public ActionOutcome quarantine(String file, String actor) { calls.add("quarantine:" + file); return ActionOutcome.ok("quarantined", "q-1"); }
        @Override public ActionOutcome restoreQuarantine(String id, String actor) { calls.add("restoreQuarantine"); return ActionOutcome.ok("restored"); }
        @Override public ActionOutcome restoreSnapshot(String id, String actor) { calls.add("restoreSnapshot"); return ActionOutcome.ok("restored"); }
        @Override public Optional<String> latestSnapshotBefore(long time) { return Optional.of("snap-old"); }
        @Override public int retentionCandidates() { return 3; }
        @Override public ActionOutcome applyRetention(String actor) { calls.add("retention"); return ActionOutcome.ok("cleaned"); }
        @Override public ActionOutcome restartServer(String actor) { calls.add("restart"); return ActionOutcome.ok("restart scheduled"); }
        @Override public GuardOutcome authorize(String action, String actor, String reason, Map<String, String> payload) { return GuardOutcome.allow(); }
        long count(String call) { return calls.stream().filter(c -> c.equals(call) || c.startsWith(call + ":")).count(); }
    }

    private static final DateTimeFormatter STAMP = DateTimeFormatter.ofPattern("HH:mm:ss");

    private static final class Env implements AutoCloseable {
        final Path temp;
        final Path db;
        final MutableClock clock = new MutableClock(NOW);
        final Backend backend = new Backend();
        final Recorder recorder = new Recorder();
        final Map<String, String> config = new HashMap<>();
        final TestRuntime runtime = new TestRuntime(NOW - 3 * MINUTE);
        final List<String> log = new ArrayList<>();
        final List<ArtifactInfo> artifacts = new ArrayList<>();
        AutopilotEngine engine;

        Env(String mode) throws Exception {
            temp = Files.createTempDirectory("dash-autopilot-extras");
            db = temp.resolve("autopilot.db");
            config.put("autopilot.mode", mode);
            engine = new AutopilotEngine(platform());
        }

        Platform platform() {
            return new Platform(() -> DriverManager.getConnection("jdbc:sqlite:" + db), limit -> new ArrayList<>(log), () -> new ArrayList<>(artifacts),
                    backend, (key, fallback) -> config.getOrDefault(key, fallback), runtime, recorder, clock);
        }

        String stamp(long secondsAgo) {
            return STAMP.format(Instant.ofEpochMilli(clock.millis - secondsAgo * 1000L).atZone(clock.getZone()));
        }

        void brokenPlugin(int times) {
            log.clear();
            log.add("[" + stamp(120) + " INFO]: Starting minecraft server version 1.21.4");
            for (int i = 0; i < times; i++) {
                log.add("[" + stamp(70 - i) + " ERROR]: Could not load 'plugins/BrokenPlugin.jar' in folder 'plugins'");
                log.add("org.bukkit.plugin.InvalidPluginException: org.bukkit.plugin.InvalidDescriptionException: Invalid plugin.yml");
                log.add("\tat org.bukkit.plugin.java.JavaPluginLoader.loadPlugin(JavaPluginLoader.java:157) ~[paper-api-1.21.4.jar:?]");
                log.add("Caused by: org.bukkit.plugin.InvalidDescriptionException: Invalid plugin.yml");
                log.add("\tat org.bukkit.plugin.PluginDescriptionFile.<init>(PluginDescriptionFile.java:240) ~[paper-api-1.21.4.jar:?]");
            }
            log.add("[" + stamp(59) + " INFO]: Done (12.5s)! For help, type \"help\"");
            if (artifacts.isEmpty()) {
                artifacts.add(new ArtifactInfo("BrokenPlugin.jar", "plugins", "BrokenPlugin", "bukkit", List.of(), List.of("broken"), List.of(),
                        List.of(), List.of(), clock.millis - 5 * MINUTE));
            }
        }

        void cleanLog() {
            log.clear();
            log.add("[" + stamp(100) + " INFO]: Starting minecraft server version 1.21.4");
            log.add("[" + stamp(20) + " INFO]: Done (12.5s)! For help, type \"help\"");
        }

        void oom() {
            log.clear();
            log.add("[" + stamp(60) + " ERROR]: Exception in thread \"Server thread\"");
            log.add("java.lang.OutOfMemoryError: Java heap space");
        }

        void restartServer() {
            runtime.bootId = runtime.bootId + "x";
            runtime.bootStartedAt = clock.millis - 120_000L;
            cleanLog();
        }

        AutopilotEngine reopen() {
            engine.close();
            engine = new AutopilotEngine(platform());
            return engine;
        }

        @Override public void close() throws Exception {
            engine.close();
            try (var paths = Files.walk(temp)) {
                for (Path path : paths.sorted(java.util.Comparator.reverseOrder()).toList()) Files.deleteIfExists(path);
            }
        }
    }

    private static AutopilotEngine.RuleResult save(Env env, boolean mainAdmin, String... pairs) {
        return env.engine.saveRule(fields(pairs), mainAdmin ? "root" : "alice", mainAdmin);
    }

    // ------------------------------------------------------------------ A2 engine

    private static void testRuleStorageAndPermissions() throws Exception {
        try (Env env = new Env("SUGGEST")) {
            AutopilotEngine.RuleResult notify = save(env, false, "name", "Port", "kind", "LOG", "pattern", "bind");
            check(notify.ok() && !notify.rule().id().isEmpty() && notify.rule().createdBy().equals("alice"), "a notify-only rule needs no main admin: " + notify.message());
            check(env.recorder.audited("autopilot_rule_create"), "creating a rule is audited");
            AutopilotEngine.RuleResult power = save(env, false, "name", "Restart", "kind", "LOG", "pattern", "oom", "delivery", "PROPOSE", "rule_action", "RESTART_SERVER");
            check(!power.ok() && power.message().contains("main admin"), "a rule with an action needs the main admin: " + power.message());
            check(env.engine.rules().size() == 1, "the refused rule was not stored");
            AutopilotEngine.RuleResult created = save(env, true, "name", "Restart", "kind", "LOG", "pattern", "oom", "delivery", "PROPOSE", "rule_action", "RESTART_SERVER");
            check(created.ok() && created.rule().powerful(), "the main admin may create it");
            String id = created.rule().id();
            check(!save(env, false, "id", id, "name", "Restart", "kind", "LOG", "pattern", "oom2").ok(), "an operator cannot edit a rule that can act");
            check(!save(env, false, "id", notify.rule().id(), "name", "Port", "kind", "LOG", "pattern", "bind", "delivery", "RUN", "rule_action", "RESTART_SERVER").ok(),
                    "an operator cannot turn a notify rule into one that acts");
            check(env.engine.setRuleEnabled(id, false, "alice", false).ok(), "anybody with the write right may switch a rule off");
            check(!env.engine.setRuleEnabled(id, true, "alice", false).ok() && env.engine.setRuleEnabled(id, true, "root", true).ok(),
                    "switching a rule that can act back on needs the main admin");
            check(save(env, true, "id", id, "name", "Restart", "kind", "LOG", "pattern", "oom3", "delivery", "PROPOSE", "rule_action", "RESTART_SERVER").ok()
                    && env.engine.rule(id).orElseThrow().pattern().equals("oom3"), "the main admin edits it");
            check(env.engine.rule(id).orElseThrow().createdBy().equals("root") && env.engine.rule(id).orElseThrow().updatedBy().equals("root"), "creator and editor are recorded");
            check(!save(env, true, "name", "restart", "kind", "LOG", "pattern", "zzz").ok(), "rule names are unique (ignoring case)");
            check(!save(env, true, "id", "doesnotexist", "name", "X", "kind", "LOG", "pattern", "x").ok(), "unknown rule id");
            check(env.engine.deleteRule(id, "alice").ok() && env.engine.rule(id).isEmpty(), "anybody with the write right may delete a rule");
            check(!env.engine.deleteRule(id, "alice").ok(), "deleting twice fails cleanly");
            for (String action : List.of("autopilot_rule_update", "autopilot_rule_enable", "autopilot_rule_disable", "autopilot_rule_delete")) {
                check(env.recorder.audited(action), "audited: " + action);
            }
            // the limit
            for (int i = env.engine.rules().size(); i < AutopilotRules.MAX_RULES; i++) {
                check(save(env, true, "name", "Rule " + i, "kind", "LOG", "pattern", "p" + i).ok(), "rule " + i + " fits");
            }
            check(env.engine.rules().size() == 50 && !save(env, true, "name", "One too many", "kind", "LOG", "pattern", "x").ok(), "at most 50 rules");
            check(env.engine.deleteRule(env.engine.rules().get(0).id(), "root").ok() && save(env, true, "name", "Fits again", "kind", "LOG", "pattern", "x").ok(),
                    "deleting one makes room");
            check(!save(env, true, "name", "Bad", "kind", "LOG", "pattern", "(a+)+$", "pattern_mode", "REGEX").ok(), "dangerous regex refused at save time");
        }
    }

    private static void testRuleNotifications() throws Exception {
        try (Env env = new Env("SUGGEST")) {
            env.oom();
            String id = save(env, false, "name", "Heap", "kind", "LOG", "pattern", "OutOfMemoryError", "window_minutes", "30").rule().id();
            env.engine.evaluate();
            AutopilotModelsEvents.expectOne(env, "Custom rule: Heap");
            AutopilotRules.Rule rule = env.engine.rule(id).orElseThrow();
            check(rule.hits() == 1 && rule.lastFiredAt() == env.clock.millis, "hit counter and last fired are updated");
            check(env.recorder.audited("autopilot_rule_fired"), "firing is audited");
            env.engine.evaluate();
            check(env.engine.rule(id).orElseThrow().hits() == 1, "the same log lines do not fire the rule again");
            env.clock.advance(HOUR);
            env.log.add("[" + env.stamp(5) + " ERROR]: Exception in thread \"Server thread\"");
            env.log.add("java.lang.OutOfMemoryError: Java heap space");
            env.engine.evaluate();
            check(env.engine.rule(id).orElseThrow().hits() == 2, "a new occurrence after the cooldown fires again");
            env.engine.setRuleEnabled(id, false, "root", true);
            env.clock.advance(HOUR);
            env.log.add("[" + env.stamp(5) + " ERROR]: Exception in thread \"Server thread\"");
            env.log.add("java.lang.OutOfMemoryError: Java heap space");
            env.engine.evaluate();
            check(env.engine.rule(id).orElseThrow().hits() == 2, "a disabled rule does not fire");

            // metric rule: three checks in a row
            env.engine.setRuleEnabled(id, true, "root", true);
            String metric = save(env, false, "name", "Low TPS", "kind", "METRIC", "metric", "TPS_BELOW", "threshold", "12", "min_occurrences", "3").rule().id();
            env.cleanLog();
            env.runtime.tps = OptionalDouble.of(8.0);
            env.engine.evaluate();
            env.engine.evaluate();
            check(env.engine.rule(metric).orElseThrow().hits() == 0, "two low checks are not enough");
            env.runtime.tps = OptionalDouble.of(19.9);
            env.engine.evaluate();
            env.runtime.tps = OptionalDouble.of(8.0);
            env.engine.evaluate();
            env.engine.evaluate();
            check(env.engine.rule(metric).orElseThrow().hits() == 0, "a healthy check resets the streak");
            env.engine.evaluate();
            check(env.engine.rule(metric).orElseThrow().hits() == 1, "three low checks in a row fire the rule");
            String memory = save(env, false, "name", "Memory", "kind", "METRIC", "metric", "MEMORY_ABOVE", "threshold", "90", "min_occurrences", "1").rule().id();
            env.runtime.memory = OptionalDouble.of(95.0);
            env.engine.evaluate();
            check(env.engine.rule(memory).orElseThrow().hits() == 1, "memory rule fires above the limit");

            // diagnosis rule
            env.brokenPlugin(1);
            String diag = save(env, false, "name", "Load failures", "kind", "DIAGNOSIS", "diagnosis_type", "PLUGIN_LOAD_FAILURE", "diagnosis_min_confidence", "80").rule().id();
            env.engine.evaluate();
            check(env.engine.rule(diag).orElseThrow().hits() == 1, "a diagnosis rule fires for its finding");
        }
    }

    private static final class AutopilotModelsEvents {
        static void expectOne(Env env, String title) {
            long n = env.recorder.events.stream().filter(e -> e.title().equals(title)).count();
            check(n == 1, "exactly one notification '" + title + "' expected, found " + n + ": " + env.recorder.events);
        }
    }

    private static List<PolicyDecision> decisions(Env env) {
        return env.engine.lastEvaluation().decisions();
    }

    private static void testRuleActionsStayUnderPolicy() throws Exception {
        String[] oomProposal = {"name", "Heap restart", "kind", "LOG", "pattern", "OutOfMemoryError", "window_minutes", "30", "delivery", "PROPOSE",
                "rule_action", "RESTART_SERVER", "confidence", "80"};
        // SUGGEST: shown only, nothing queued, but people hear about it
        try (Env env = new Env("SUGGEST")) {
            env.oom();
            save(env, true, oomProposal);
            env.engine.evaluate();
            check(env.engine.pending().isEmpty() && env.backend.count("restart") == 0, "SUGGEST mode: a rule proposal is only shown");
            check(env.recorder.events.stream().anyMatch(e -> e.title().equals("Custom rule: Heap restart") && e.message().contains("Nothing was changed")),
                    "the operator is told that nothing was changed: " + env.recorder.events);
        }
        // APPROVE: queued for a human
        try (Env env = new Env("APPROVE")) {
            env.oom();
            save(env, true, oomProposal);
            env.engine.evaluate();
            List<JournalEntry> pending = env.engine.pending().stream().filter(e -> e.fingerprint().startsWith("custom:")).toList();
            check(pending.size() == 1 && pending.get(0).action().equals("RESTART_SERVER") && pending.get(0).title().startsWith("Custom rule: Heap restart"),
                    "APPROVE mode queues the proposed restart: " + env.engine.pending());
            check(env.backend.count("restart") == 0, "nothing runs before approval");
            env.engine.evaluate();
            check(env.engine.pending().size() == 1, "evaluating again does not queue it twice");
            ActionResult approved = env.engine.approve(pending.get(0).id(), "alice");
            check(approved.ok() && env.backend.count("restart") == 1, "a person approving it runs the restart");
        }
        // AUTO with every gate open: PROPOSE must still only queue, RUN executes
        for (AutopilotRules.Delivery delivery : AutopilotRules.Delivery.values()) {
            if (delivery == AutopilotRules.Delivery.NOTIFY) continue;
            try (Env env = new Env("AUTO")) {
                env.config.put("autopilot.allow-restart", "true");
                env.oom();
                save(env, true, "name", "Heap", "kind", "LOG", "pattern", "OutOfMemoryError", "window_minutes", "30", "delivery", delivery.name(),
                        "rule_action", "RESTART_SERVER", "confidence", "95");
                env.engine.evaluate();
                if (delivery == AutopilotRules.Delivery.PROPOSE) {
                    check(env.backend.count("restart") == 0 && env.engine.pending().size() == 1,
                            "PROPOSE never executes, even in AUTO with every gate open: " + env.backend.calls);
                } else {
                    check(env.backend.count("restart") == 1, "RUN executes when mode, confidence, restart switch and server state allow it: " + env.backend.calls);
                }
            }
        }
        // every policy gate still applies to RUN
        record Gate(String name, java.util.function.Consumer<Env> setup, String confidence) { }
        List<Gate> gates = List.of(
                new Gate("confidence below the AUTO threshold", e -> { }, "85"),
                new Gate("restart switch off", e -> e.config.put("autopilot.allow-restart", "false"), "95"),
                new Gate("players online", e -> e.runtime.players = 3, "95"),
                new Gate("outside the restart window", e -> {
                    int hour = java.time.LocalDateTime.ofInstant(Instant.ofEpochMilli(e.clock.millis), e.clock.getZone()).getHour();
                    int start = (hour + 3) % 24;
                    e.config.put("autopilot.quiet-hours", start + "-" + ((start + 1) % 24));
                }, "95"),
                new Gate("daily cap of zero", e -> e.config.put("autopilot.max-actions-per-day", "0"), "95"),
                new Gate("mode OFF", e -> e.config.put("autopilot.mode", "OFF"), "95"),
                new Gate("mode SUGGEST", e -> e.config.put("autopilot.mode", "SUGGEST"), "95"));
        for (Gate gate : gates) {
            try (Env env = new Env("AUTO")) {
                env.config.put("autopilot.allow-restart", "true");
                gate.setup().accept(env);
                env.oom();
                save(env, true, "name", "Heap", "kind", "LOG", "pattern", "OutOfMemoryError", "window_minutes", "30", "delivery", "RUN",
                        "rule_action", "RESTART_SERVER", "confidence", gate.confidence());
                env.engine.evaluate();
                check(env.backend.count("restart") == 0, "a rule cannot restart the server: " + gate.name() + " " + env.backend.calls);
            }
        }
        // cooldown: a second restart rule inside the cooldown does not run
        try (Env env = new Env("AUTO")) {
            env.config.put("autopilot.allow-restart", "true");
            env.oom();
            save(env, true, "name", "Heap one", "kind", "LOG", "pattern", "OutOfMemoryError", "window_minutes", "30", "delivery", "RUN", "rule_action", "RESTART_SERVER", "confidence", "95");
            save(env, true, "name", "Heap two", "kind", "LOG", "pattern", "heap space", "window_minutes", "30", "delivery", "RUN", "rule_action", "RESTART_SERVER", "confidence", "95");
            env.engine.evaluate();
            check(env.backend.count("restart") == 1, "one restart per cooldown across rules: " + env.backend.calls);
        }
        // guardrails still hold a rule's action
        try (Env env = new Env("AUTO")) {
            env.config.put("autopilot.allow-restart", "true");
            env.oom();
            save(env, true, "name", "Heap", "kind", "LOG", "pattern", "OutOfMemoryError", "window_minutes", "30", "delivery", "RUN", "rule_action", "RESTART_SERVER", "confidence", "95");
            AutopilotEngine guarded = new AutopilotEngine(new Platform(() -> DriverManager.getConnection("jdbc:sqlite:" + env.db), limit -> new ArrayList<>(env.log),
                    () -> new ArrayList<>(env.artifacts), new Backend() {
                        @Override public GuardOutcome authorize(String action, String actor, String reason, Map<String, String> payload) {
                            return new GuardOutcome(false, "A second operator must approve this", "ap-1");
                        }
                    }, (key, fallback) -> env.config.getOrDefault(key, fallback), env.runtime, env.recorder, env.clock));
            guarded.evaluate();
            check(guarded.pending().stream().anyMatch(e -> e.fingerprint().startsWith("custom:") && e.detail().startsWith("Held by guardrail")),
                    "a guardrail holds the rule's action for approval: " + guarded.pending());
            guarded.close();
        }
        // the panel and uninstalled targets
        try (Env env = new Env("AUTO")) {
            env.brokenPlugin(1);
            check(!save(env, true, "name", "Panel", "kind", "LOG", "pattern", "x", "delivery", "RUN", "rule_action", "QUARANTINE_ARTIFACT", "target", "Dash-5.0.0.jar").ok(),
                    "the panel can never be a target");
            save(env, true, "name", "Ghost", "kind", "LOG", "pattern", "Could not load", "window_minutes", "30", "delivery", "RUN", "rule_action", "QUARANTINE_ARTIFACT",
                    "target", "NotInstalled.jar", "confidence", "99");
            env.engine.evaluate();
            check(env.backend.count("quarantine") == 0 || env.backend.calls.stream().noneMatch(c -> c.contains("NotInstalled")),
                    "a jar that is not installed is never quarantined: " + env.backend.calls);
            check(decisions(env).stream().anyMatch(d -> d.outcome() == PolicyOutcome.BLOCKED && d.reason().contains("No installed artifact")),
                    "the policy blocks it with a reason");
        }
    }

    private static void testSilenceBuiltin() throws Exception {
        try (Env env = new Env("AUTO")) {
            env.brokenPlugin(1);
            String id = save(env, false, "name", "Quiet loads", "kind", "DIAGNOSIS", "diagnosis_type", "PLUGIN_LOAD_FAILURE", "silence_builtin", "true").rule().id();
            env.engine.evaluate();
            check(env.backend.count("quarantine") == 0 && env.engine.journal(10).stream().noneMatch(e -> e.action().equals("QUARANTINE_ARTIFACT")),
                    "a notify-only rule silences the built-in quarantine: " + env.backend.calls);
            check(decisions(env).stream().anyMatch(d -> d.action() == ActionType.QUARANTINE_ARTIFACT && d.outcome() == PolicyOutcome.BLOCKED
                    && d.reason().contains("Quiet loads")), "the plan says which rule silenced it: " + decisions(env));
            Diagnosis shown = env.engine.lastEvaluation().analysis().diagnoses().get(0);
            check(env.engine.preview(shown).stream().allMatch(d -> d.action() == ActionType.NOTIFY || d.outcome() == PolicyOutcome.BLOCKED),
                    "the preview agrees");
            check(env.recorder.count(EventKind.DIAGNOSIS) >= 1, "people are still told about the finding");
            // switching the rule off gives the built-in action back
            env.engine.setRuleEnabled(id, false, "alice", false);
            env.clock.advance(HOUR);
            env.brokenPlugin(1);
            env.engine.evaluate();
            check(env.backend.count("quarantine") == 1, "without the rule the built-in action runs again");
        }
        // a log rule silences by the finding's evidence; a rule without the flag does not
        try (Env env = new Env("AUTO")) {
            env.brokenPlugin(1);
            save(env, false, "name", "Just tell me", "kind", "LOG", "pattern", "Could not load", "window_minutes", "30");
            env.engine.evaluate();
            check(env.backend.count("quarantine") == 1, "a plain notify rule does not silence anything");
        }
        try (Env env = new Env("AUTO")) {
            env.brokenPlugin(1);
            save(env, false, "name", "Silence by text", "kind", "LOG", "pattern", "Could not load", "levels", "ERROR", "silence_builtin", "true");
            env.engine.evaluate();
            check(env.backend.count("quarantine") == 0, "a log rule with the flag silences findings whose evidence matches");
        }
        try (Env env = new Env("AUTO")) {
            env.brokenPlugin(1);
            save(env, false, "name", "Other error", "kind", "LOG", "pattern", "NullPointerException", "silence_builtin", "true");
            env.engine.evaluate();
            check(env.backend.count("quarantine") == 1, "a rule for a different error silences nothing");
        }
    }

    private static void testRuleVerificationAndStats() throws Exception {
        try (Env env = new Env("APPROVE")) {
            env.brokenPlugin(1);
            // a custom rule proposes the quarantine of the broken jar; the built-in finding is silenced to avoid two proposals
            save(env, true, "name", "Quiet", "kind", "DIAGNOSIS", "diagnosis_type", "PLUGIN_LOAD_FAILURE", "silence_builtin", "true");
            save(env, true, "name", "Quarantine broken", "kind", "LOG", "pattern", "Could not load 'plugins/BrokenPlugin.jar'", "window_minutes", "30",
                    "delivery", "PROPOSE", "rule_action", "QUARANTINE_ARTIFACT", "target", "BrokenPlugin.jar", "confidence", "85");
            env.engine.evaluate();
            JournalEntry queued = env.engine.pending().stream().filter(e -> e.action().equals("QUARANTINE_ARTIFACT")).findFirst().orElseThrow();
            check(queued.fingerprint().startsWith("custom:") && queued.queued(), "the rule proposal waits for approval");
            env.engine.evaluate();
            check(env.engine.pending().stream().filter(e -> e.action().equals("QUARANTINE_ARTIFACT")).count() == 1, "still one proposal");
            check(env.engine.approve(queued.id(), "alice").ok() && env.backend.count("quarantine") == 1, "approving runs the quarantine");
            check("PENDING_VERIFY".equals(env.engine.entry(queued.id()).orElseThrow().result()), "waits for verification");
            env.clock.advance(5 * MINUTE);
            env.restartServer();
            env.artifacts.clear();
            env.engine.evaluate();
            JournalEntry verified = env.engine.entry(queued.id()).orElseThrow();
            check("RESOLVED".equals(verified.verification()), "the rule's trigger did not come back: verified fixed (" + verified.verification() + ")");
            AutopilotStats.Report report = env.engine.stats();
            check(report.total().executed() == 1 && report.total().fixed() == 1 && report.total().approved() == 1, "statistics record the approved, verified fix: " + report.total());
            check(report.byType().get(0).key().equals("CUSTOM_RULE"), "custom rule results are their own type");
        }
        // recurrence after the action: STILL_FAILING
        try (Env env = new Env("APPROVE")) {
            env.brokenPlugin(1);
            save(env, true, "name", "Quarantine broken", "kind", "LOG", "pattern", "Could not load 'plugins/BrokenPlugin.jar'", "window_minutes", "30",
                    "delivery", "PROPOSE", "rule_action", "QUARANTINE_ARTIFACT", "target", "BrokenPlugin.jar", "confidence", "85");
            env.engine.evaluate();
            JournalEntry queued = env.engine.pending().stream().filter(e -> e.fingerprint().startsWith("custom:")).findFirst().orElseThrow();
            env.engine.approve(queued.id(), "alice");
            env.clock.advance(5 * MINUTE);
            env.runtime.bootId = "boot-2";
            env.runtime.bootStartedAt = env.clock.millis - 120_000L;
            env.brokenPlugin(1);
            env.engine.evaluate();
            check("STILL_FAILING".equals(env.engine.entry(queued.id()).orElseThrow().verification()), "the trigger came back: not fixed");
            check(env.engine.stats().total().notFixed() == 1, "statistics count it as not fixed");
        }
        // queued rule proposals are cancelled when the rule disappears
        try (Env env = new Env("APPROVE")) {
            env.oom();
            String id = save(env, true, "name", "Heap", "kind", "LOG", "pattern", "OutOfMemoryError", "window_minutes", "30", "delivery", "PROPOSE", "rule_action", "RESTART_SERVER").rule().id();
            env.engine.evaluate();
            check(env.engine.pending().size() == 1, "queued");
            env.engine.deleteRule(id, "root");
            env.engine.evaluate();
            check(env.engine.pending().isEmpty() && env.engine.journal(5).get(0).detail().contains("deleted"), "deleting the rule cancels its queued proposal");
        }
    }

    private static void testDryRun() throws Exception {
        try (Env env = new Env("SUGGEST")) {
            env.oom();
            AutopilotEngine.RuleTest hit = env.engine.testRule(logRule("pattern", "OutOfMemoryError"), 500);
            check(hit.ok() && hit.matched() == 1 && hit.wouldFire() && hit.samples().size() == 1
                    && (hit.samples().get(0).sample().contains("Exception in thread") || hit.samples().get(0).sample().contains("OutOfMemory")), "dry run shows what would match: " + hit.message());
            check(env.engine.rules().isEmpty() && env.recorder.events.isEmpty(), "a dry run stores and fires nothing");
            AutopilotEngine.RuleTest few = env.engine.testRule(logRule("pattern", "OutOfMemoryError", "min_occurrences", "3"), 500);
            check(few.matched() == 1 && !few.wouldFire(), "needs three matches: would not fire");
            check(env.engine.testRule(logRule("pattern", "nothing like this"), 500).matched() == 0, "no match");
            AutopilotEngine.RuleTest invalid = env.engine.testRule(logRule("pattern", "(a+)+$", "pattern_mode", "REGEX"), 500);
            check(!invalid.ok() && invalid.message().contains("Nested"), "an invalid rule explains why: " + invalid.message());
            AutopilotEngine.RuleTest unnamed = env.engine.testRule(fields("kind", "LOG", "pattern", "heap"), 500);
            check(unnamed.ok() && unnamed.matched() == 1, "the test does not need a name");
            env.runtime.tps = OptionalDouble.of(7.5);
            AutopilotEngine.RuleTest metric = env.engine.testRule(fields("kind", "METRIC", "metric", "TPS_BELOW", "threshold", "12"), 500);
            check(metric.ok() && metric.message().contains("7.5") && metric.message().contains("breached"), "metric test shows the current value: " + metric.message());
            env.brokenPlugin(1);
            check(env.engine.testRule(fields("kind", "DIAGNOSIS", "diagnosis_type", "PLUGIN_LOAD_FAILURE"), 500).wouldFire(), "diagnosis test sees the open finding");
        }
    }

    // ------------------------------------------------------------------ A4

    private static JournalEntry queuedQuarantine(Env env) {
        return env.engine.pending().stream().filter(e -> e.action().equals("QUARANTINE_ARTIFACT")).findFirst().orElse(null);
    }

    private static void testSnooze() throws Exception {
        try (Env env = new Env("APPROVE")) {
            env.brokenPlugin(1);
            env.engine.evaluate();
            JournalEntry first = queuedQuarantine(env);
            check(first != null, "proposed once");
            check(!env.engine.reject(first.id(), "alice", "forever-ish").ok(), "an unknown snooze choice is refused");
            ActionResult rejected = env.engine.reject(first.id(), "alice", "1h");
            check(rejected.ok() && rejected.entry().result().equals("REJECTED"), "rejected");
            check(env.recorder.audits.stream().anyMatch(a -> a.contains("autopilot_reject") && a.contains("snooze=1h")), "the audit line carries the snooze");
            env.engine.evaluate();
            check(queuedQuarantine(env) == null, "not proposed again while snoozed");
            check(decisions(env).stream().anyMatch(d -> d.action() == ActionType.QUARANTINE_ARTIFACT && d.outcome() == PolicyOutcome.BLOCKED
                    && d.reason().startsWith("Snoozed until")), "the plan says 'Snoozed until ...': " + decisions(env));
            check(env.engine.snoozes().size() == 1 && env.engine.snoozes().get(0).untilAt() == first.createdAt() + HOUR + (env.clock.millis - first.createdAt()),
                    "one active snooze that ends one hour after the rejection");
            env.clock.advance(59 * MINUTE);
            env.brokenPlugin(1);
            env.engine.evaluate();
            check(queuedQuarantine(env) == null, "still quiet after 59 minutes");
            env.clock.advance(2 * MINUTE);
            env.brokenPlugin(1);
            env.engine.evaluate();
            JournalEntry again = queuedQuarantine(env);
            check(again != null && !again.id().equals(first.id()), "proposed again after the snooze expired");
            check(env.engine.snoozes().isEmpty(), "the expired snooze is no longer listed");
        }
        // material change: more occurrences
        try (Env env = new Env("APPROVE")) {
            env.brokenPlugin(1);
            env.engine.evaluate();
            env.engine.reject(queuedQuarantine(env).id(), "alice", "7d");
            env.clock.advance(MINUTE);
            env.brokenPlugin(1);
            env.engine.evaluate();
            check(queuedQuarantine(env) == null, "the same evidence stays snoozed for 7 days");
            env.clock.advance(MINUTE);
            env.brokenPlugin(3);
            env.engine.evaluate();
            check(queuedQuarantine(env) != null, "a higher occurrence count than at the rejection proposes it again at once");
        }
        // material change: a new version of the culprit
        try (Env env = new Env("APPROVE")) {
            env.brokenPlugin(1);
            env.engine.evaluate();
            env.engine.reject(queuedQuarantine(env).id(), "alice", "7d");
            env.clock.advance(5 * MINUTE);
            env.brokenPlugin(1);
            env.engine.evaluate();
            check(queuedQuarantine(env) == null, "unchanged jar: still quiet");
            env.artifacts.set(0, new ArtifactInfo("BrokenPlugin.jar", "plugins", "BrokenPlugin", "bukkit", List.of(), List.of("broken"), List.of(),
                    List.of(), List.of(), env.clock.millis - MINUTE));
            env.engine.evaluate();
            check(queuedQuarantine(env) != null, "a replaced jar (new version) is a material change");
        }
        // the default comes from the configuration
        try (Env env = new Env("APPROVE")) {
            env.config.put("autopilot.reject-snooze", "7d");
            env.brokenPlugin(1);
            env.engine.evaluate();
            ActionResult result = env.engine.reject(queuedQuarantine(env).id(), "alice");
            check(result.ok() && env.engine.snoozes().get(0).choice().equals("7d") && env.engine.snoozes().get(0).untilAt() == env.clock.millis + 7 * DAY,
                    "default snooze from autopilot.reject-snooze: " + env.engine.snoozes());
            check(new Settings(dash.data.AutopilotModels.Mode.AUTO, 90, 3, 15, false, "").rejectSnooze().equals("24h"), "the default is 24 hours");
            check(Settings.normalizeSnooze("bogus").equals("24h") && Settings.snoozeMillis("1h") == HOUR && Settings.snoozeMillis("never") == 0L, "snooze choices");
        }
        // rejecting a restart follow-up does not silence the original finding's other actions
        try (Env env = new Env("APPROVE")) {
            env.brokenPlugin(1);
            env.engine.evaluate();
            env.engine.approve(queuedQuarantine(env).id(), "alice");
            JournalEntry restart = env.engine.pending().stream().filter(e -> e.action().equals("RESTART_SERVER")).findFirst().orElseThrow();
            check(env.engine.reject(restart.id(), "alice", "never").ok(), "reject the restart");
            env.engine.evaluate();
            check(env.engine.pending().isEmpty(), "the rejected restart is not queued again");
        }
    }

    private static void testSnoozeNeverAndRelease() throws Exception {
        try (Env env = new Env("APPROVE")) {
            env.brokenPlugin(1);
            env.engine.evaluate();
            JournalEntry first = queuedQuarantine(env);
            env.engine.reject(first.id(), "alice", "never");
            env.clock.advance(60 * DAY);
            env.brokenPlugin(4);
            env.engine.evaluate();
            check(queuedQuarantine(env) == null, "never means never, even after 60 days and more occurrences");
            check(env.engine.snoozes().size() == 1 && env.engine.snoozes().get(0).never(), "listed as snoozed for good");
            check(decisions(env).stream().anyMatch(d -> d.reason().startsWith("Snoozed for good")), "the plan says so");
            check(!env.engine.unsnooze("dnotthere", "alice").ok(), "nothing to lift for an unknown finding");
            String diagnosisId = env.engine.snoozes().get(0).diagnosisId();
            ActionResult lifted = env.engine.unsnooze(diagnosisId, "alice");
            check(lifted.ok() && env.recorder.audited("autopilot_unsnooze"), "'propose again now' lifts it and is audited");
            env.brokenPlugin(4);
            env.engine.evaluate();
            check(queuedQuarantine(env) != null, "proposed again after the snooze was lifted");
            check(env.engine.snoozes().isEmpty(), "no active snooze left");
            check(!env.engine.unsnooze(diagnosisId, "alice").ok(), "lifting twice reports that nothing is snoozed");
        }
    }

    private static void testSnoozePersistsAcrossRestart() throws Exception {
        try (Env env = new Env("APPROVE")) {
            env.brokenPlugin(1);
            env.engine.evaluate();
            env.engine.reject(queuedQuarantine(env).id(), "alice", "24h");
            AutopilotEngine reopened = env.reopen();
            env.clock.advance(23 * HOUR);
            env.brokenPlugin(1);
            reopened.evaluate();
            check(queuedQuarantine(env) == null && reopened.snoozes().size() == 1, "the snooze survives a restart of the engine");
            env.clock.advance(2 * HOUR);
            env.brokenPlugin(1);
            reopened.evaluate();
            check(queuedQuarantine(env) != null, "and expires on time after the restart");
            // statistics survive too
            check(env.reopen().stats().total().rejected() == 1, "the rejection is still counted after another restart");
        }
    }

    private static void testLegacyMigration() throws Exception {
        try (Env env = new Env("APPROVE")) {
            env.brokenPlugin(1);
            env.engine.evaluate();
            JournalEntry row = queuedQuarantine(env);
            env.engine.close();
            // simulate a database of the previous version: a rejected row, no snooze row, no statistics rows
            try (Connection c = DriverManager.getConnection("jdbc:sqlite:" + env.db); Statement st = c.createStatement()) {
                st.executeUpdate("UPDATE intel_autopilot_journal SET result='REJECTED',decided_by='bob' WHERE id='" + row.id() + "'");
                st.executeUpdate("DELETE FROM intel_autopilot_snooze");
                st.executeUpdate("DELETE FROM intel_autopilot_outcome");
                st.executeUpdate("INSERT INTO intel_autopilot_journal(id,created_at,updated_at,diagnosis_id,fingerprint,culprit,title,action,target,mode,actor,"
                        + "confidence,result,detail,undo_token,snapshot_id,boot_id,executed_at,verified_at,verification,undone_at,undone_by,decided_by,approval_id) "
                        + "VALUES('legacy1'," + (NOW - 2 * DAY) + "," + (NOW - 2 * DAY) + ",'dx','fp-old','artifact:oldplugin','Old','QUARANTINE_ARTIFACT','Old.jar','AUTO',"
                        + "'autopilot',92,'RESOLVED','done','q:1','s1','b'," + (NOW - 2 * DAY) + "," + (NOW - DAY) + ",'RESOLVED',0,'','','')");
            }
            env.engine = new AutopilotEngine(env.platform());
            AutopilotStats.Counts total = env.engine.stats().total();
            check(total.proposed() == 2 && total.rejected() == 1 && total.executed() == 1 && total.fixed() == 1 && total.autoExecuted() == 1,
                    "old journal rows become statistics rows, nothing is lost: " + total);
            check(env.engine.journal(10).size() == 2, "the journal itself is untouched");
            env.engine.evaluate();
            check(queuedQuarantine(env) == null && env.engine.snoozes().size() == 1 && env.engine.snoozes().get(0).never(),
                    "an old rejection stays in force as a snooze without an end until an operator lifts it");
            env.reopen();
            check(env.engine.stats().total().proposed() == 2 && env.engine.snoozes().size() == 1, "the migration is repeatable");
        }
    }

    // ------------------------------------------------------------------ web contract

    private static void testApiAndExport() throws Exception {
        for (String action : List.of("intel_autopilot_rule_save", "intel_autopilot_rule_delete", "intel_autopilot_rule_toggle",
                "intel_autopilot_rule_test", "intel_autopilot_unsnooze")) {
            check(AutopilotApi.isAutopilotAction(action) && AutopilotApi.WRITE_PERMISSION.equals(AutopilotApi.requiredPermission(action)),
                    "maps to the intelligence write right: " + action);
            check(!AutopilotApi.mainAdminOnly(action), "the main admin rule for rules lives in the engine, not the action name: " + action);
        }
        check(AutopilotApi.exemptFromGuardrails("intel_autopilot_rule_test", Map.of()) && !AutopilotApi.exemptFromGuardrails("intel_autopilot_rule_save", Map.of())
                && AutopilotApi.exemptFromGuardrails("intel_autopilot_mode", Map.of("mode", "OFF")) && !AutopilotApi.exemptFromGuardrails("intel_autopilot_mode", Map.of("mode", "AUTO")),
                "only the kill switch and the dry run skip the guardrails");
        check(AutopilotApi.parseConfig(Map.of("reject_snooze", "7d")).ok() && !AutopilotApi.parseConfig(Map.of("reject_snooze", "8d")).ok()
                && !AutopilotApi.parseConfig(Map.of("reject_snooze", "")).ok(), "the snooze setting is validated");
        check(AutopilotApi.viewFor(null, "stats").equals("stats") && AutopilotApi.viewFor(null, "rules").equals("rules")
                && AutopilotApi.viewFor(null, "extras").equals("extras") && AutopilotApi.viewFor(null, "card").equals("card")
                && AutopilotApi.viewFor(null, "whatever").equals("full") && AutopilotApi.viewFor("1", "stats").equals("brief"), "view selection");

        try (Env env = new Env("APPROVE")) {
            env.config.put("autopilot.reject-snooze", "24h");
            env.brokenPlugin(1);
            env.log.add("[" + env.stamp(30) + " WARN]: connection test token=SUPERSECRETVALUE123 password=hunter2 done");
            env.engine.evaluate();
            env.engine.reject(queuedQuarantine(env).id(), "alice", "never");
            save(env, true, "name", "Secret watcher", "kind", "LOG", "pattern", "SUPERSECRETVALUE123");
            List<String> secrets = List.of("SUPERSECRETVALUE123");
            AutopilotApi.Viewer admin = new AutopilotApi.Viewer(true, true);
            for (String view : List.of("full", "stats", "rules", "extras")) {
                String json = AutopilotApi.statusJson(env.engine, admin, view, secrets, NOW);
                check(dash.mcp.McpJson.parseObject(json).get("ok") == Boolean.TRUE, "valid JSON for view " + view);
                check(!json.contains("SUPERSECRETVALUE123") && !json.contains("hunter2"), "no secrets in view " + view);
            }
            Map<String, Object> full = dash.mcp.McpJson.parseObject(AutopilotApi.statusJson(env.engine, admin, "full", secrets, NOW));
            check(full.containsKey("stats") && full.containsKey("rules") && full.containsKey("snoozes") && full.containsKey("presets") && full.containsKey("ruleOptions"),
                    "the read view includes stats, rules, snoozes and the editor options");
            check(dash.mcp.McpJson.asArray(full.get("snoozes")).size() == 1, "the snooze is listed");
            Map<String, Object> diag = dash.mcp.McpJson.asObject(dash.mcp.McpJson.asArray(full.get("diagnoses")).get(0));
            check(diag.get("snooze") != null, "the finding carries its snooze so the page can say 'snoozed until'");
            Map<String, Object> extras = dash.mcp.McpJson.parseObject(AutopilotApi.statusJson(env.engine, admin, "extras", secrets, NOW));
            check(!extras.containsKey("diagnoses") && !extras.containsKey("journal"), "the extras view has no diagnoses or journal");
            Map<String, Object> stats = dash.mcp.McpJson.parseObject(AutopilotApi.statusJson(env.engine, admin, "stats", secrets, NOW));
            check(stats.containsKey("stats") && !stats.containsKey("rules"), "the stats view has only statistics");
            String exported = AutopilotExtras.exportJson(env.engine, NOW);
            check(dash.mcp.McpJson.parseObject(exported).get("schema").equals("dash-autopilot-statistics/1"), "export is JSON with a schema marker");
            check(!exported.contains("BrokenPlugin") && !exported.contains("alice") && !exported.contains("SUPERSECRET") && !exported.contains("Could not load"),
                    "the export holds no plugin names, people, log text or secrets: " + exported);
            check(exported.contains("\"rows\":[{") && exported.contains("\"type\":\"PLUGIN_LOAD_FAILURE\""), "the export has one anonymous row per proposal");

            // actions through the web contract
            Map<String, String> save = new LinkedHashMap<>(logRule("name", "Via web"));
            AutopilotExtras.Result created = AutopilotExtras.run(env.engine, "intel_autopilot_rule_save", save, "alice", false, secrets);
            check(created.ok() && created.json() == null, "save through the contract");
            String ruleId = env.engine.rules().stream().filter(r -> r.name().equals("Via web")).findFirst().orElseThrow().id();
            check(AutopilotExtras.run(env.engine, "intel_autopilot_rule_toggle", fields("rule_id", ruleId, "enabled", "maybe"), "alice", false, secrets).ok() == false,
                    "bad toggle value");
            check(AutopilotExtras.run(env.engine, "intel_autopilot_rule_toggle", fields("rule_id", ruleId, "enabled", "false"), "alice", false, secrets).ok(), "toggle");
            AutopilotExtras.Result test = AutopilotExtras.run(env.engine, "intel_autopilot_rule_test", logRule("pattern", "token"), "alice", false, secrets);
            check(test.ok() && test.json() != null && test.json().contains("\"samples\"") && !test.json().contains("SUPERSECRETVALUE123") && !test.json().contains("hunter2"),
                    "the dry run answer carries lines with secrets hidden: " + test.json());
            check(!AutopilotExtras.run(env.engine, "intel_autopilot_unsnooze", fields("diagnosis_id", "bad id!"), "alice", false, secrets).ok(), "unsnooze id validated");
            check(!AutopilotExtras.run(env.engine, "intel_autopilot_rule_delete", fields("rule_id", "../x"), "alice", false, secrets).ok(), "rule id validated");
            check(AutopilotExtras.run(env.engine, "intel_autopilot_rule_delete", fields("rule_id", ruleId), "alice", false, secrets).ok(), "delete");
        }
    }

    // ------------------------------------------------------------------ helpers

    private static boolean near(Double value, double expected) {
        return value != null && Math.abs(value - expected) < 1e-9;
    }

    private static void check(boolean condition, String message) {
        if (!condition) throw new AssertionError(message);
    }
}
