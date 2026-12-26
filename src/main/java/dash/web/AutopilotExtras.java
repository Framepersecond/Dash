package dash.web;

import dash.data.AutopilotEngine;
import dash.data.AutopilotModels.SnoozeInfo;
import dash.data.AutopilotRules;
import dash.data.AutopilotStats;

import java.util.Collection;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * Web contract of the Autopilot extras: learning statistics (A1), custom rules (A2) and the snooze after a rejection
 * (A4). JSON writers for {@code GET /api/autopilot} and the handlers of the rule/snooze actions, as pure Java without
 * loader types so the same file runs in Dash, ForgeDash and FabricDash and is testable without a server. Permission
 * checks of the web layer (session, CSRF, the intelligence write right, guardrails) happen before {@link #run}; the main
 * admin rule for rules that do more than notify is enforced inside the engine.
 */
public final class AutopilotExtras {
    private AutopilotExtras() {
    }

    /** Outcome of one action: {@code json} is the complete answer body for the page script, or null for the plain form. */
    public record Result(boolean ok, String message, String json) {
    }

    private static final int TEST_LINES_DEFAULT = 500;

    // ------------------------------------------------------------------ actions

    public static boolean handles(String action) {
        return AutopilotApi.ACTION_RULE_SAVE.equals(action) || AutopilotApi.ACTION_RULE_DELETE.equals(action)
                || AutopilotApi.ACTION_RULE_TOGGLE.equals(action) || AutopilotApi.ACTION_RULE_TEST.equals(action)
                || AutopilotApi.ACTION_UNSNOOZE.equals(action);
    }

    public static Result run(AutopilotEngine engine, String action, Map<String, String> params, String actor, boolean mainAdmin,
            Collection<String> secrets) {
        switch (action) {
            case AutopilotApi.ACTION_RULE_SAVE -> {
                AutopilotEngine.RuleResult result = engine.saveRule(params, actor, mainAdmin);
                return new Result(result.ok(), result.message(), null);
            }
            case AutopilotApi.ACTION_RULE_DELETE -> {
                AutopilotEngine.RuleResult result = engine.deleteRule(id(params.get("rule_id")), actor);
                return new Result(result.ok(), result.message(), null);
            }
            case AutopilotApi.ACTION_RULE_TOGGLE -> {
                String enabled = params.getOrDefault("enabled", "").trim().toLowerCase(Locale.ROOT);
                if (!enabled.equals("true") && !enabled.equals("false")) return new Result(false, "Enabled must be on or off.", null);
                AutopilotEngine.RuleResult result = engine.setRuleEnabled(id(params.get("rule_id")), Boolean.parseBoolean(enabled), actor, mainAdmin);
                return new Result(result.ok(), result.message(), null);
            }
            case AutopilotApi.ACTION_RULE_TEST -> {
                int lines = TEST_LINES_DEFAULT;
                String wanted = params.getOrDefault("lines", "").trim();
                if (wanted.matches("[0-9]{1,5}")) lines = Integer.parseInt(wanted);
                AutopilotEngine.RuleTest test = engine.testRule(params, lines);
                String json = "{\"ok\":" + test.ok() + ",\"message\":" + M3.json(AutopilotApi.redact(test.message(), secrets))
                        + ",\"test\":" + testJson(test, secrets) + "}";
                return new Result(test.ok(), test.message(), json);
            }
            case AutopilotApi.ACTION_UNSNOOZE -> {
                String diagnosis = params.getOrDefault("diagnosis_id", "").trim();
                if (!diagnosis.matches("[A-Za-z0-9_-]{1,64}")) return new Result(false, "Unknown finding.", null);
                var result = engine.unsnooze(diagnosis, actor);
                return new Result(result.ok(), result.message(), null);
            }
            default -> {
                return new Result(false, "Unsupported Autopilot action.", null);
            }
        }
    }

    private static String id(String raw) {
        String value = raw == null ? "" : raw.trim();
        return value.matches("[A-Za-z0-9_-]{1,64}") ? value : "";
    }

    // ------------------------------------------------------------------ JSON

    private static String testJson(AutopilotEngine.RuleTest test, Collection<String> secrets) {
        StringBuilder out = new StringBuilder("{\"linesRead\":").append(test.linesRead())
                .append(",\"entriesChecked\":").append(test.entriesChecked())
                .append(",\"matched\":").append(test.matched())
                .append(",\"wouldFire\":").append(test.wouldFire())
                .append(",\"aborted\":").append(test.aborted()).append(",\"samples\":[");
        boolean first = true;
        for (AutopilotRules.LogMatch match : test.samples()) {
            out.append(first ? "" : ",").append("{\"line\":").append(match.line()).append(",\"time\":").append(match.time())
                    .append(",\"level\":").append(M3.json(match.level() == null ? "" : match.level()))
                    .append(",\"text\":").append(M3.json(AutopilotApi.redact(match.sample(), secrets))).append('}');
            first = false;
        }
        return out.append("]}").toString();
    }

    /** {@code "stats":{...}} value: counts, per type and kind, windows, trend, weeks and the threshold suggestion. */
    public static String statsJson(AutopilotStats.Report r) {
        StringBuilder out = new StringBuilder(4_000);
        out.append("{\"generatedAt\":").append(r.generatedAt())
                .append(",\"enoughData\":").append(r.enoughData())
                .append(",\"minSamples\":").append(AutopilotStats.MIN_SAMPLES)
                .append(",\"totalRows\":").append(r.totalRows())
                .append(",\"total\":");
        counts(out, r.total());
        out.append(",\"byType\":");
        groups(out, r.byType());
        out.append(",\"byKind\":");
        groups(out, r.byKind());
        out.append(",\"byAction\":");
        groups(out, r.byAction());
        out.append(",\"windows\":{\"last30\":");
        counts(out, r.last30().counts());
        out.append(",\"previous30\":");
        counts(out, r.previous30().counts());
        out.append(",\"last90\":");
        counts(out, r.last90().counts());
        out.append("},\"periods\":{\"30\":{\"byType\":");
        groups(out, r.last30().byType());
        out.append(",\"byKind\":");
        groups(out, r.last30().byKind());
        out.append("},\"90\":{\"byType\":");
        groups(out, r.last90().byType());
        out.append(",\"byKind\":");
        groups(out, r.last90().byKind());
        out.append("}},\"trend\":{\"direction\":").append(M3.json(r.trend())).append(",\"text\":").append(M3.json(r.trendText()))
                .append("},\"weeks\":[");
        boolean first = true;
        for (AutopilotStats.Week week : r.weeks()) {
            out.append(first ? "" : ",").append("{\"start\":").append(week.start()).append(",\"executed\":").append(week.executed())
                    .append(",\"fixed\":").append(week.fixed()).append(",\"notFixed\":").append(week.notFixed())
                    .append(",\"rejected\":").append(week.rejected()).append('}');
            first = false;
        }
        AutopilotStats.Suggestion s = r.suggestion();
        out.append("],\"suggestion\":{\"enough\":").append(s.enough())
                .append(",\"verifiedSamples\":").append(s.verifiedSamples())
                .append(",\"minSamples\":").append(s.minSamples())
                .append(",\"targetRate\":").append(number(s.targetRate()))
                .append(",\"suggested\":").append(s.suggested() == null ? "null" : s.suggested().toString())
                .append(",\"current\":").append(s.current())
                .append(",\"relation\":").append(M3.json(s.relation()))
                .append(",\"reasoning\":").append(M3.json(s.reasoning()))
                .append(",\"candidates\":[");
        first = true;
        for (AutopilotStats.Candidate c : s.candidates()) {
            out.append(first ? "" : ",").append("{\"threshold\":").append(c.threshold()).append(",\"samples\":").append(c.samples())
                    .append(",\"fixed\":").append(c.fixed()).append(",\"rate\":").append(number(c.rate()))
                    .append(",\"meets\":").append(c.meets()).append('}');
            first = false;
        }
        return out.append("]}}").toString();
    }

    private static void groups(StringBuilder out, List<AutopilotStats.Group> groups) {
        out.append('[');
        boolean first = true;
        for (AutopilotStats.Group group : groups) {
            out.append(first ? "" : ",").append("{\"key\":").append(M3.json(group.key())).append(",\"counts\":");
            counts(out, group.counts());
            out.append('}');
            first = false;
        }
        out.append(']');
    }

    private static void counts(StringBuilder out, AutopilotStats.Counts c) {
        out.append("{\"proposed\":").append(c.proposed())
                .append(",\"autoExecuted\":").append(c.autoExecuted())
                .append(",\"approved\":").append(c.approved())
                .append(",\"manual\":").append(c.manual())
                .append(",\"executed\":").append(c.executed())
                .append(",\"rejected\":").append(c.rejected())
                .append(",\"cancelled\":").append(c.cancelled())
                .append(",\"failed\":").append(c.failed())
                .append(",\"undone\":").append(c.undone())
                .append(",\"undoneByHuman\":").append(c.undoneByHuman())
                .append(",\"fixed\":").append(c.fixed())
                .append(",\"notFixed\":").append(c.notFixed())
                .append(",\"unverified\":").append(c.unverified())
                .append(",\"decided\":").append(c.decided())
                .append(",\"rightRate\":").append(number(c.rightRate()))
                .append(",\"verifiedRate\":").append(number(c.verifiedRate()))
                .append(",\"rejectRate\":").append(number(c.rejectRate()))
                .append(",\"undoRate\":").append(number(c.undoRate()))
                .append('}');
    }

    private static String number(Double value) {
        return value == null ? "null" : String.format(Locale.ROOT, "%.4f", value);
    }

    /** {@code "rules":[...]}: every rule with its counters; patterns pass only the exact-secret filter so editing round-trips. */
    public static String rulesJson(List<AutopilotRules.Rule> rules, Collection<String> secrets) {
        StringBuilder out = new StringBuilder(rules.size() * 420 + 16).append('[');
        boolean first = true;
        for (AutopilotRules.Rule r : rules) {
            out.append(first ? "" : ",").append("{\"id\":").append(M3.json(r.id()))
                    .append(",\"name\":").append(M3.json(r.name()))
                    .append(",\"enabled\":").append(r.enabled())
                    .append(",\"kind\":").append(M3.json(r.kind().name()))
                    .append(",\"pattern\":").append(M3.json(exactSecrets(r.pattern(), secrets)))
                    .append(",\"patternMode\":").append(M3.json(r.patternMode().name()))
                    .append(",\"levels\":").append(strings(r.levels()))
                    .append(",\"plugin\":").append(M3.json(r.plugin()))
                    .append(",\"minOccurrences\":").append(r.minOccurrences())
                    .append(",\"windowMinutes\":").append(r.windowMinutes())
                    .append(",\"diagnosisType\":").append(M3.json(r.diagnosisType()))
                    .append(",\"diagnosisMinConfidence\":").append(r.diagnosisMinConfidence())
                    .append(",\"metric\":").append(M3.json(r.metric().name()))
                    .append(",\"threshold\":").append(r.threshold())
                    .append(",\"delivery\":").append(M3.json(r.delivery().name()))
                    .append(",\"action\":").append(M3.json(r.action().name()))
                    .append(",\"target\":").append(M3.json(r.target()))
                    .append(",\"confidence\":").append(r.confidence())
                    .append(",\"silenceBuiltin\":").append(r.silenceBuiltin())
                    .append(",\"powerful\":").append(r.powerful())
                    .append(",\"hits\":").append(r.hits())
                    .append(",\"lastFiredAt\":").append(r.lastFiredAt())
                    .append(",\"createdAt\":").append(r.createdAt())
                    .append(",\"updatedAt\":").append(r.updatedAt())
                    .append(",\"updatedBy\":").append(M3.json(r.updatedBy())).append('}');
            first = false;
        }
        return out.append(']').toString();
    }

    private static String strings(List<String> values) {
        StringBuilder out = new StringBuilder("[");
        boolean first = true;
        for (String value : values) {
            out.append(first ? "" : ",").append(M3.json(value));
            first = false;
        }
        return out.append(']').toString();
    }

    private static String exactSecrets(String text, Collection<String> secrets) {
        String out = text == null ? "" : text;
        if (secrets != null) {
            for (String secret : secrets) {
                if (secret != null && secret.trim().length() >= 4) out = out.replace(secret.trim(), "[redacted]");
            }
        }
        return out;
    }

    /** {@code "presets":[...]}: complete example rules for the editor, plus the diagnosis types a rule can react to. */
    public static String presetsJson() {
        StringBuilder out = new StringBuilder("[");
        boolean first = true;
        for (AutopilotRules.Preset preset : AutopilotRules.presets()) {
            out.append(first ? "" : ",").append("{\"id\":").append(M3.json(preset.id()))
                    .append(",\"title\":").append(M3.json(preset.title()))
                    .append(",\"description\":").append(M3.json(preset.description())).append(",\"fields\":{");
            boolean firstField = true;
            for (Map.Entry<String, String> field : new java.util.TreeMap<>(preset.fields()).entrySet()) {
                out.append(firstField ? "" : ",").append(M3.json(field.getKey())).append(':').append(M3.json(field.getValue()));
                firstField = false;
            }
            out.append("}}");
            first = false;
        }
        return out.append(']').toString();
    }

    /** {@code "ruleOptions":{...}}: limits and choices the editor shows. */
    public static String optionsJson() {
        return "{\"maxRules\":" + AutopilotRules.MAX_RULES + ",\"maxPattern\":" + AutopilotRules.MAX_PATTERN
                + ",\"maxName\":" + AutopilotRules.MAX_NAME + ",\"levels\":" + strings(AutopilotRules.LEVELS)
                + ",\"diagnosisTypes\":" + strings(dash.data.AutopilotDiagnosis.ruleIds())
                + ",\"actions\":" + strings(List.of("CAPTURE_SNAPSHOT", "QUARANTINE_ARTIFACT", "APPLY_RETENTION",
                        "RESTORE_CONFIG_FROM_SNAPSHOT", "RESTART_SERVER"))
                + ",\"snoozeChoices\":" + strings(dash.data.AutopilotModels.Settings.SNOOZE_CHOICES) + "}";
    }

    /** {@code "snoozes":[...]}: rejected proposals that are still quiet, with the time they come back. */
    public static String snoozesJson(List<SnoozeInfo> snoozes, Collection<String> secrets) {
        StringBuilder out = new StringBuilder("[");
        boolean first = true;
        for (SnoozeInfo s : snoozes) {
            out.append(first ? "" : ",").append(snoozeJson(s, secrets));
            first = false;
        }
        return out.append(']').toString();
    }

    public static String snoozeJson(SnoozeInfo s, Collection<String> secrets) {
        return "{\"diagnosisId\":" + M3.json(s.diagnosisId())
                + ",\"title\":" + M3.json(AutopilotApi.redact(s.title(), secrets))
                + ",\"culprit\":" + M3.json(s.culprit() == null ? "" : s.culprit())
                + ",\"action\":" + M3.json(s.action())
                + ",\"target\":" + M3.json(s.target())
                + ",\"rejectedAt\":" + s.rejectedAt()
                + ",\"rejectedBy\":" + M3.json(s.rejectedBy() == null ? "" : s.rejectedBy())
                + ",\"until\":" + s.untilAt()
                + ",\"never\":" + s.never()
                + ",\"choice\":" + M3.json(s.choice())
                + ",\"reason\":" + M3.json(s.reason()) + "}";
    }

    /**
     * Downloadable statistics: the aggregates of {@link #statsJson} plus one anonymous row per proposal (type, culprit
     * kind, action, confidence, times and outcome flags). No names, targets, actors, log text or secrets.
     */
    public static String exportJson(AutopilotEngine engine, long now) {
        AutopilotStats.Report report = engine.stats();
        StringBuilder out = new StringBuilder(8_000);
        out.append("{\"schema\":\"dash-autopilot-statistics/1\",\"generatedAt\":").append(now)
                .append(",\"minConfidenceSetting\":").append(engine.settings().minConfidence())
                .append(",\"stats\":").append(statsJson(report)).append(",\"rows\":[");
        boolean first = true;
        for (AutopilotStats.Outcome row : engine.outcomes()) {
            if (!row.actionable()) continue;
            out.append(first ? "" : ",").append("{\"type\":").append(M3.json(row.ruleId().isBlank() ? "UNKNOWN" : row.ruleId()))
                    .append(",\"culpritKind\":").append(M3.json(row.culpritKind()))
                    .append(",\"action\":").append(M3.json(row.action()))
                    .append(",\"confidence\":").append(row.confidence())
                    .append(",\"createdAt\":").append(row.createdAt())
                    .append(",\"origin\":").append(M3.json(row.origin()))
                    .append(",\"result\":").append(M3.json(row.result()))
                    .append(",\"executedAt\":").append(row.executedAt())
                    .append(",\"verification\":").append(M3.json(row.verification() == null ? "" : row.verification()))
                    .append(",\"undone\":").append(row.undoneAt() > 0L)
                    .append(",\"undoneByHuman\":").append(row.undoneByHuman()).append('}');
            first = false;
        }
        return out.append("]}").toString();
    }
}
