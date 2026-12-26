package dash.web;

import dash.data.AutopilotEngine;
import dash.data.AutopilotModels.ActionType;
import dash.data.AutopilotModels.Analysis;
import dash.data.AutopilotModels.Diagnosis;
import dash.data.AutopilotModels.EvidenceLine;
import dash.data.AutopilotModels.Evaluation;
import dash.data.AutopilotModels.Factor;
import dash.data.AutopilotModels.Hypothesis;
import dash.data.AutopilotModels.JournalEntry;
import dash.data.AutopilotModels.Mode;
import dash.data.AutopilotModels.PolicyDecision;
import dash.data.AutopilotModels.RecommendedAction;
import dash.data.AutopilotModels.Settings;
import dash.data.AutopilotModels.Status;
import dash.data.AutopilotModels.TimelineEvent;

import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * Web contract of the Autopilot: which actions exist, who may run them, how their values are validated and what
 * {@code GET /api/autopilot} returns. Pure Java (no loader types), identical in Dash, ForgeDash and FabricDash, and
 * testable without a running server.
 */
public final class AutopilotApi {
    private AutopilotApi() {
    }

    public static final String ACTION_MODE = "intel_autopilot_mode";
    public static final String ACTION_CONFIG = "intel_autopilot_config";
    public static final String ACTION_APPROVE = "intel_autopilot_approve";
    public static final String ACTION_REJECT = "intel_autopilot_reject";
    public static final String ACTION_UNDO = "intel_autopilot_undo";
    public static final String ACTION_RUN_NOW = "intel_autopilot_run_now";

    // Wave 4 extras: custom rules (A2) and "propose again now" after a rejection (A4)
    public static final String ACTION_RULE_SAVE = "intel_autopilot_rule_save";
    public static final String ACTION_RULE_DELETE = "intel_autopilot_rule_delete";
    public static final String ACTION_RULE_TOGGLE = "intel_autopilot_rule_toggle";
    public static final String ACTION_RULE_TEST = "intel_autopilot_rule_test";
    public static final String ACTION_UNSNOOZE = "intel_autopilot_unsnooze";

    public static final Set<String> ACTIONS = Set.of(ACTION_MODE, ACTION_CONFIG, ACTION_APPROVE, ACTION_REJECT,
            ACTION_UNDO, ACTION_RUN_NOW, ACTION_RULE_SAVE, ACTION_RULE_DELETE, ACTION_RULE_TOGGLE, ACTION_RULE_TEST,
            ACTION_UNSNOOZE);
    /** Actions that change what the Autopilot is allowed to do: the main admin only. */
    public static final Set<String> MAIN_ADMIN_ACTIONS = Set.of(ACTION_MODE, ACTION_CONFIG);

    public static final String WRITE_PERMISSION = "dash.web.intelligence.write";
    public static final String READ_PERMISSION = "dash.web.intelligence.read";
    public static final String REASON_REQUIRED = "A reason is required for this action.";

    public static final int MIN_CONFIDENCE_LOW = 50;
    public static final int MIN_CONFIDENCE_HIGH = 100;
    public static final int MAX_ACTIONS_LOW = 1;
    public static final int MAX_ACTIONS_HIGH = 20;
    public static final int COOLDOWN_LOW = 1;
    public static final int COOLDOWN_HIGH = 1440;

    public static boolean isAutopilotAction(String action) {
        return action != null && ACTIONS.contains(action);
    }

    /** Right needed in the permission table (every Autopilot action is an intelligence write). */
    public static String requiredPermission(String action) {
        return isAutopilotAction(action) ? WRITE_PERMISSION : null;
    }

    public static boolean mainAdminOnly(String action) {
        return action != null && MAIN_ADMIN_ACTIONS.contains(action);
    }

    /** Null when the actor may run the action, otherwise the sentence shown to them. */
    public static String accessProblem(String action, Map<String, String> params, boolean mainAdmin) {
        if (!isAutopilotAction(action)) return "Unsupported Autopilot action.";
        if (mainAdminOnly(action) && !mainAdmin) {
            return ACTION_MODE.equals(action)
                    ? "Only the main admin can change the Autopilot mode."
                    : "Only the main admin can change the Autopilot settings.";
        }
        if (ACTION_MODE.equals(action) && Mode.AUTO.name().equalsIgnoreCase(trim(params == null ? null : params.get("mode")))
                && !mainAdmin) {
            return "Only the main admin can switch the Autopilot to Auto.";
        }
        return null;
    }

    /** The kill switch (mode OFF) must keep working even when a guardrail asks for a reason or a second operator. */
    public static boolean isKillSwitch(String action, Map<String, String> params) {
        return ACTION_MODE.equals(action) && Mode.OFF.name().equalsIgnoreCase(trim(params == null ? null : params.get("mode")));
    }

    /**
     * Actions no guardrail may hold back: the kill switch (stopping the Autopilot must always work) and the rule dry run
     * (it only reads the log and changes nothing).
     */
    public static boolean exemptFromGuardrails(String action, Map<String, String> params) {
        return isKillSwitch(action, params) || ACTION_RULE_TEST.equals(action);
    }

    /**
     * Extra rights for the actions that touch jars or configuration, mirroring the existing restore actions: the
     * intelligence write right alone must not be a way to replace code on the server. Null when allowed.
     */
    public static String rightsProblem(String action, JournalEntry entry, boolean files, boolean plugins,
            boolean serverControl, boolean reason) {
        if (entry == null) return null;
        ActionType type = ActionType.parse(entry.action());
        if (ACTION_APPROVE.equals(action) && type != null) {
            switch (type) {
                case RESTART_SERVER:
                    return serverControl ? null : "Approving a restart needs the server control right.";
                case RESTORE_CONFIG_FROM_SNAPSHOT:
                    if (!files || !plugins) {
                        return dash.web.Words.pick("Restoring a snapshot can replace plugin jars: it needs the file write and plugin manage rights.", "Restoring a snapshot can replace mod jars: it needs the file write and mod manage rights.");
                    }
                    return reason ? null : REASON_REQUIRED;
                case APPLY_RETENTION:
                    return reason ? null : REASON_REQUIRED;
                default:
                    return null;
            }
        }
        if (ACTION_UNDO.equals(action) && entry.undoToken() != null && entry.undoToken().startsWith("snapshot:")) {
            if (!files || !plugins) {
                return dash.web.Words.pick("Restoring a snapshot can replace plugin jars: it needs the file write and plugin manage rights.", "Restoring a snapshot can replace mod jars: it needs the file write and mod manage rights.");
            }
            return reason ? null : REASON_REQUIRED;
        }
        return null;
    }

    // ------------------------------------------------------------------ settings validation

    /** Validated {@code autopilot.*} changes (config key to value), or the sentence to show when a value is invalid. */
    public record ConfigChange(Map<String, Object> values, String error) {
        public boolean ok() {
            return error == null;
        }
    }

    /**
     * Accepts only the fields that were sent. Ranges: confidence 50-100, daily limit 1-20, cooldown 1-1440 minutes.
     * Nothing is applied when any value is invalid.
     */
    public static ConfigChange parseConfig(Map<String, String> params) {
        Map<String, Object> values = new LinkedHashMap<>();
        if (params == null) return new ConfigChange(values, "No settings were sent.");
        String confidence = params.get("min_confidence");
        if (confidence != null) {
            Integer value = wholeNumber(confidence, MIN_CONFIDENCE_LOW, MIN_CONFIDENCE_HIGH);
            if (value == null) return failure("The confidence threshold must be a whole number from 50 to 100.");
            values.put(Settings.KEY_MIN_CONFIDENCE, value);
        }
        String limit = params.get("max_actions");
        if (limit != null) {
            Integer value = wholeNumber(limit, MAX_ACTIONS_LOW, MAX_ACTIONS_HIGH);
            if (value == null) return failure("The daily action limit must be a whole number from 1 to 20.");
            values.put(Settings.KEY_MAX_ACTIONS, value);
        }
        String cooldown = params.get("cooldown_minutes");
        if (cooldown != null) {
            Integer value = wholeNumber(cooldown, COOLDOWN_LOW, COOLDOWN_HIGH);
            if (value == null) return failure("The cooldown must be a whole number of minutes from 1 to 1440.");
            values.put(Settings.KEY_COOLDOWN, value);
        }
        String restart = params.get("allow_restart");
        if (restart != null) {
            String flag = restart.trim().toLowerCase(Locale.ROOT);
            if (!flag.equals("true") && !flag.equals("false")) return failure("Allow restart must be on or off.");
            values.put(Settings.KEY_ALLOW_RESTART, Boolean.parseBoolean(flag));
        }
        String snooze = params.get("reject_snooze");
        if (snooze != null) {
            if (!Settings.validSnooze(snooze)) return failure("The snooze after a rejection must be 1h, 24h, 7d or never.");
            values.put(Settings.KEY_REJECT_SNOOZE, snooze.trim().toLowerCase(Locale.ROOT));
        }
        String quiet = params.get("quiet_hours");
        if (quiet != null) {
            String text = quiet.trim();
            if (text.length() > 20) return failure("The restart window is too long. Use a form like 2-5 or 23:00-06:00.");
            if (!text.isEmpty()) {
                Settings probe = new Settings(Mode.SUGGEST, 90, 3, 15, false, text);
                if (probe.quietWindow() == null) {
                    return failure("The restart window must look like 2-5, 02:00-05:30 or 23-6.");
                }
            }
            values.put(Settings.KEY_QUIET_HOURS, text);
        }
        if (values.isEmpty()) return failure("No settings were sent.");
        return new ConfigChange(values, null);
    }

    public static Mode parseMode(String raw) {
        String value = trim(raw);
        if (value.isEmpty()) return null;
        for (Mode mode : Mode.values()) {
            if (mode.name().equalsIgnoreCase(value)) return mode;
        }
        return null;
    }

    private static ConfigChange failure(String message) {
        return new ConfigChange(Map.of(), message);
    }

    private static Integer wholeNumber(String raw, int min, int max) {
        String text = trim(raw);
        if (text.isEmpty() || text.length() > 6 || !text.chars().allMatch(c -> c >= '0' && c <= '9')) return null;
        int value = Integer.parseInt(text);
        return value < min || value > max ? null : value;
    }

    private static String trim(String value) {
        return value == null ? "" : value.trim();
    }

    // ------------------------------------------------------------------ badge

    /** Pending approvals plus open findings nobody has queued an action for yet; what the navigation badge counts. */
    public static int badgeCount(Status status) {
        if (status == null || status.mode() == Mode.OFF) return 0;
        return Math.max(0, status.pendingApprovals()) + openUnqueued(status);
    }

    private static int openUnqueued(Status status) {
        Diagnosis top = status.top();
        if (top == null) return 0;
        int open = Math.max(0, status.openDiagnoses());
        // Findings that are already waiting for approval are counted once, as approvals.
        return "AWAITING_APPROVAL".equals(top.status()) && open > 0 ? open - 1 : open;
    }

    // ------------------------------------------------------------------ redaction

    private static final Pattern KEY_VALUE_SECRET = Pattern.compile(
            "(?i)\\b(pass(?:word|wd)?|secret|token|api[-_ ]?key|apikey|authorization|credentials?|webhook|session[-_ ]?id|cookie)(\\s*[=:]\\s*)(\"[^\"]*\"|'[^']*'|\\S+)");
    private static final Pattern BEARER = Pattern.compile("(?i)\\b(bearer|basic)\\s+[A-Za-z0-9._~+/=-]{8,}");
    private static final Pattern URL_USERINFO = Pattern.compile("(?i)([a-z][a-z0-9+.-]*://)[^/\\s:@]+:[^/\\s@]+@");
    private static final Pattern DISCORD_WEBHOOK = Pattern.compile("(?i)https?://[a-z0-9.-]*discord(?:app)?\\.com/api/webhooks/\\S+");
    private static final Pattern LONG_TOKEN = Pattern.compile("(?<![A-Za-z0-9+/_-])[A-Za-z0-9+/_-]{40,}={0,2}(?![A-Za-z0-9+/_-])");

    /** Hides credentials and long opaque tokens in a log line before it leaves the server. */
    public static String redact(String text, Collection<String> secrets) {
        if (text == null || text.isEmpty()) return "";
        String out = text;
        if (secrets != null) {
            for (String secret : secrets) {
                if (secret != null && secret.trim().length() >= 4) out = out.replace(secret.trim(), "[redacted]");
            }
        }
        out = DISCORD_WEBHOOK.matcher(out).replaceAll("[redacted webhook]");
        out = URL_USERINFO.matcher(out).replaceAll("$1[redacted]@");
        out = BEARER.matcher(out).replaceAll("$1 [redacted]");
        out = KEY_VALUE_SECRET.matcher(out).replaceAll("$1$2[redacted]");
        out = LONG_TOKEN.matcher(out).replaceAll("[redacted]");
        return out;
    }

    // ------------------------------------------------------------------ JSON

    /** Who is looking: the page greys out what the server would refuse anyway (the server stays authoritative). */
    public record Viewer(boolean canWrite, boolean mainAdmin) {
    }

    private static final int MAX_DIAGNOSES = 5;
    private static final int MAX_EVIDENCE = 8;
    private static final int MAX_TIMELINE = 12;
    private static final int JOURNAL_ROWS = 30;

    public static final String VIEW_FULL = "full";
    public static final String VIEW_CARD = "card";
    public static final String VIEW_BRIEF = "brief";
    public static final String VIEW_STATS = "stats";
    public static final String VIEW_RULES = "rules";
    public static final String VIEW_EXTRAS = "extras";
    private static final int CARD_PENDING_ROWS = 5;

    /**
     * {@code brief=1} is the cheap badge/pill form, {@code view=card} the dashboard form, {@code view=stats|rules|extras}
     * the learning statistics, the custom rules, or both with the snoozes; anything else the full page.
     */
    public static String viewFor(String briefParam, String viewParam) {
        if ("1".equals(briefParam) || "true".equalsIgnoreCase(briefParam)) return VIEW_BRIEF;
        if (VIEW_CARD.equalsIgnoreCase(viewParam)) return VIEW_CARD;
        if (VIEW_STATS.equalsIgnoreCase(viewParam)) return VIEW_STATS;
        if (VIEW_RULES.equalsIgnoreCase(viewParam)) return VIEW_RULES;
        if (VIEW_EXTRAS.equalsIgnoreCase(viewParam)) return VIEW_EXTRAS;
        return VIEW_FULL;
    }

    private static boolean isExtrasView(String view) {
        return VIEW_STATS.equals(view) || VIEW_RULES.equals(view) || VIEW_EXTRAS.equals(view);
    }

    /** Body of the {@code stats}, {@code rules} and {@code extras} views (no diagnoses, no journal, no evidence). */
    private static String extrasView(AutopilotEngine engine, Viewer viewer, String view, Collection<String> secrets, long now) {
        Settings settings = engine.settings();
        StringBuilder json = new StringBuilder(8_000);
        json.append("{\"ok\":true,\"now\":").append(now).append(",\"view\":").append(M3.json(view))
                .append(",\"viewer\":{\"canWrite\":").append(viewer.canWrite()).append(",\"mainAdmin\":").append(viewer.mainAdmin()).append('}');
        json.append(",\"settings\":{\"mode\":").append(M3.json(settings.mode().name()))
                .append(",\"minConfidence\":").append(settings.minConfidence())
                .append(",\"rejectSnooze\":").append(M3.json(settings.rejectSnooze())).append('}');
        if (!VIEW_RULES.equals(view)) {
            json.append(",\"stats\":").append(AutopilotExtras.statsJson(engine.stats()));
        }
        if (!VIEW_STATS.equals(view)) {
            json.append(",\"rules\":").append(AutopilotExtras.rulesJson(engine.rules(), secrets));
            json.append(",\"ruleOptions\":").append(AutopilotExtras.optionsJson());
            json.append(",\"presets\":").append(AutopilotExtras.presetsJson());
        }
        if (VIEW_EXTRAS.equals(view)) {
            json.append(",\"snoozes\":").append(AutopilotExtras.snoozesJson(engine.snoozes(), secrets));
        }
        return json.append('}').toString();
    }

    /**
     * What the plugin bridge (NeoDash fleet) gets over the bridge secret: always the read-only card view, for a viewer
     * without any right, whatever query the caller sent. No diagnoses with evidence, no journal, no actions.
     */
    public static String bridgeJson(AutopilotEngine engine, Collection<String> secrets, long now) {
        return statusJson(engine, new Viewer(false, false), VIEW_CARD, secrets, now);
    }

    /**
     * Body of {@code GET /api/autopilot}. {@code brief}: status, settings and the headline finding only (navigation
     * badge, status pill); {@code card}: plus the last action and queued approvals; {@code full}: plus diagnoses with
     * factors, evidence and plan, and the journal.
     */
    public static String statusJson(AutopilotEngine engine, Viewer viewer, String view, Collection<String> secrets,
            long now) {
        boolean brief = VIEW_BRIEF.equals(view);
        boolean card = VIEW_CARD.equals(view);
        Viewer who = viewer == null ? new Viewer(false, false) : viewer;
        if (isExtrasView(view)) return extrasView(engine, who, view, secrets, now);
        Status status = engine.status();
        Settings settings = status.settings();
        Evaluation evaluation = engine.lastEvaluation();
        List<Diagnosis> issues = evaluation == null ? List.of() : evaluation.analysis().diagnoses().stream()
                .filter(AutopilotEngine::isIssue).limit(MAX_DIAGNOSES).toList();
        StringBuilder json = new StringBuilder(brief ? 1_200 : card ? 3_000 : 16_000);
        json.append("{\"ok\":true,\"now\":").append(now).append(",\"view\":").append(M3.json(brief ? VIEW_BRIEF : card ? VIEW_CARD : VIEW_FULL));
        json.append(",\"viewer\":{\"canWrite\":").append(who.canWrite()).append(",\"mainAdmin\":").append(who.mainAdmin()).append('}');
        json.append(",\"status\":{\"mode\":").append(M3.json(status.mode().name()))
                .append(",\"headline\":").append(M3.json(redact(status.headline(), secrets)))
                .append(",\"evaluated\":").append(status.lastEvaluatedAt() > 0L)
                .append(",\"lastEvaluatedAt\":").append(status.lastEvaluatedAt())
                .append(",\"issues\":").append(status.openDiagnoses())
                .append(",\"pending\":").append(status.pendingApprovals())
                .append(",\"badge\":").append(badgeCount(status))
                .append(",\"autoActions24h\":").append(status.autoActionsLast24h())
                .append(",\"paused\":").append(status.paused())
                .append(",\"pausedReason\":").append(M3.json(status.pausedReason() == null ? "" : status.pausedReason()))
                .append('}');
        json.append(",\"settings\":{\"mode\":").append(M3.json(settings.mode().name()))
                .append(",\"minConfidence\":").append(settings.minConfidence())
                .append(",\"maxActionsPerDay\":").append(settings.maxActionsPerDay())
                .append(",\"cooldownMinutes\":").append(settings.cooldownMinutes())
                .append(",\"allowRestart\":").append(settings.allowRestart())
                .append(",\"quietHours\":").append(M3.json(settings.quietHours()))
                .append(",\"rejectSnooze\":").append(M3.json(settings.rejectSnooze())).append('}');
        json.append(",\"limits\":{\"minConfidence\":[").append(MIN_CONFIDENCE_LOW).append(',').append(MIN_CONFIDENCE_HIGH)
                .append("],\"maxActions\":[").append(MAX_ACTIONS_LOW).append(',').append(MAX_ACTIONS_HIGH)
                .append("],\"cooldown\":[").append(COOLDOWN_LOW).append(',').append(COOLDOWN_HIGH).append("]}");
        json.append(",\"lastAction\":");
        if (status.lastAction() == null) json.append("null"); else journalJson(json, status.lastAction(), secrets);
        json.append(",\"top\":");
        if (status.top() == null) json.append("null"); else topJson(json, status.top(), secrets);
        if (brief) {
            return json.append('}').toString();
        }
        if (card) {
            json.append(",\"pending\":[");
            boolean firstRow = true;
            int rows = 0;
            for (JournalEntry entry : engine.pending()) {
                if (rows++ >= CARD_PENDING_ROWS) break;
                json.append(firstRow ? "" : ",");
                firstRow = false;
                journalJson(json, entry, secrets);
            }
            return json.append("]}").toString();
        }
        List<dash.data.AutopilotModels.SnoozeInfo> snoozes = engine.snoozes();
        json.append(",\"diagnoses\":[");
        boolean first = true;
        for (Diagnosis diagnosis : issues) {
            json.append(first ? "" : ",");
            first = false;
            diagnosisJson(json, diagnosis, engine, secrets, snoozes);
        }
        json.append("],\"pending\":[");
        first = true;
        for (JournalEntry entry : engine.pending()) {
            json.append(first ? "" : ",");
            first = false;
            journalJson(json, entry, secrets);
        }
        json.append("],\"journal\":[");
        first = true;
        for (JournalEntry entry : engine.journal(JOURNAL_ROWS)) {
            json.append(first ? "" : ",");
            first = false;
            journalJson(json, entry, secrets);
        }
        json.append("]");
        Analysis analysis = evaluation == null ? null : evaluation.analysis();
        json.append(",\"scan\":{\"lines\":").append(analysis == null ? 0 : analysis.linesScanned())
                .append(",\"noise\":").append(analysis == null ? 0 : analysis.noiseLines())
                .append(",\"unclassified\":").append(analysis == null ? 0 : analysis.unclassifiedErrors())
                .append(",\"serverStarts\":").append(analysis == null ? 0 : analysis.serverStarts()).append('}');
        json.append(",\"snoozes\":").append(AutopilotExtras.snoozesJson(snoozes, secrets));
        json.append(",\"stats\":").append(AutopilotExtras.statsJson(engine.stats()));
        json.append(",\"rules\":").append(AutopilotExtras.rulesJson(engine.rules(), secrets));
        json.append(",\"ruleOptions\":").append(AutopilotExtras.optionsJson());
        json.append(",\"presets\":").append(AutopilotExtras.presetsJson());
        return json.append('}').toString();
    }

    /** Body returned when the Autopilot could not be created on this server. */
    public static String unavailableJson(String reason) {
        return "{\"ok\":false,\"error\":" + M3.json(reason == null ? "Autopilot is unavailable." : reason) + "}";
    }

    private static void topJson(StringBuilder json, Diagnosis diagnosis, Collection<String> secrets) {
        json.append("{\"id\":").append(M3.json(diagnosis.id()))
                .append(",\"title\":").append(M3.json(redact(diagnosis.title(), secrets)))
                .append(",\"culprit\":").append(M3.json(diagnosis.culprit().name()))
                .append(",\"confidence\":").append(diagnosis.confidence())
                .append(",\"severity\":").append(M3.json(diagnosis.severity()))
                .append(",\"status\":").append(M3.json(diagnosis.status())).append('}');
    }

    private static void diagnosisJson(StringBuilder json, Diagnosis d, AutopilotEngine engine, Collection<String> secrets,
            List<dash.data.AutopilotModels.SnoozeInfo> snoozes) {
        json.append("{\"id\":").append(M3.json(d.id()))
                .append(",\"ruleId\":").append(M3.json(d.ruleId()))
                .append(",\"category\":").append(M3.json(d.category()))
                .append(",\"severity\":").append(M3.json(d.severity()))
                .append(",\"title\":").append(M3.json(redact(d.title(), secrets)))
                .append(",\"summary\":").append(M3.json(redact(d.summary(), secrets)))
                .append(",\"confidence\":").append(d.confidence())
                .append(",\"status\":").append(M3.json(d.status()))
                .append(",\"firstSeen\":").append(d.firstSeen())
                .append(",\"lastSeen\":").append(d.lastSeen())
                .append(",\"occurrences\":").append(d.occurrences())
                .append(",\"incidents\":").append(d.incidentCount());
        json.append(",\"culprit\":{\"kind\":").append(M3.json(d.culprit().kind()))
                .append(",\"name\":").append(M3.json(d.culprit().name()))
                .append(",\"file\":").append(M3.json(d.culprit().file()))
                .append(",\"basis\":").append(M3.json(redact(d.culprit().basis(), secrets)))
                .append(",\"installed\":").append(d.culprit().installed()).append('}');
        json.append(",\"factors\":[");
        boolean first = true;
        for (Factor factor : d.factors()) {
            json.append(first ? "" : ",").append("{\"code\":").append(M3.json(factor.code()))
                    .append(",\"label\":").append(M3.json(redact(factor.label(), secrets)))
                    .append(",\"points\":").append(factor.points()).append('}');
            first = false;
        }
        json.append("],\"evidence\":[");
        first = true;
        int shown = 0;
        for (EvidenceLine line : d.evidence()) {
            if (shown++ >= MAX_EVIDENCE) break;
            json.append(first ? "" : ",").append("{\"line\":").append(line.line())
                    .append(",\"time\":").append(line.timestamp())
                    .append(",\"text\":").append(M3.json(redact(line.text(), secrets))).append('}');
            first = false;
        }
        json.append("],\"changeMyMind\":[");
        first = true;
        for (String item : d.changeMyMind()) {
            json.append(first ? "" : ",").append(M3.json(redact(item, secrets)));
            first = false;
        }
        json.append("],\"alternatives\":[");
        first = true;
        for (Hypothesis alt : d.alternatives()) {
            json.append(first ? "" : ",").append("{\"title\":").append(M3.json(redact(alt.title(), secrets)))
                    .append(",\"confidence\":").append(alt.confidence())
                    .append(",\"reasoning\":").append(M3.json(redact(alt.reasoning(), secrets))).append('}');
            first = false;
        }
        json.append("],\"timeline\":[");
        first = true;
        shown = 0;
        for (TimelineEvent event : d.timeline()) {
            if (shown++ >= MAX_TIMELINE) break;
            json.append(first ? "" : ",").append("{\"time\":").append(event.time())
                    .append(",\"kind\":").append(M3.json(event.kind()))
                    .append(",\"text\":").append(M3.json(redact(event.text(), secrets))).append('}');
            first = false;
        }
        json.append("],\"actions\":[");
        first = true;
        for (RecommendedAction action : d.recommendedActions()) {
            json.append(first ? "" : ",").append("{\"type\":").append(M3.json(action.type().name()))
                    .append(",\"target\":").append(M3.json(action.target()))
                    .append(",\"reason\":").append(M3.json(redact(action.reason(), secrets)))
                    .append(",\"risk\":").append(M3.json(action.type().risk().name()))
                    .append(",\"reversible\":").append(action.type().reversible()).append('}');
            first = false;
        }
        json.append("],\"plan\":[");
        first = true;
        List<PolicyDecision> plan = List.of();
        try {
            plan = engine.preview(d);
        } catch (RuntimeException ignored) {
            // the plan is a convenience; a storage hiccup must not hide the diagnosis
        }
        for (PolicyDecision decision : plan) {
            json.append(first ? "" : ",").append("{\"action\":").append(M3.json(decision.action().name()))
                    .append(",\"target\":").append(M3.json(decision.target() == null ? "" : decision.target()))
                    .append(",\"outcome\":").append(M3.json(decision.outcome().name()))
                    .append(",\"reason\":").append(M3.json(redact(decision.reason(), secrets))).append('}');
            first = false;
        }
        json.append("],\"snooze\":");
        dash.data.AutopilotModels.SnoozeInfo snoozed = null;
        for (dash.data.AutopilotModels.SnoozeInfo candidate : snoozes) {
            if (candidate.diagnosisId().equals(d.id())) snoozed = candidate;
        }
        json.append(snoozed == null ? "null" : AutopilotExtras.snoozeJson(snoozed, secrets)).append('}');
    }

    private static void journalJson(StringBuilder json, JournalEntry e, Collection<String> secrets) {
        ActionType type = ActionType.parse(e.action());
        String token = e.undoToken() == null ? "" : e.undoToken();
        String undoKind = token.startsWith("quarantine:") ? "quarantine" : token.startsWith("snapshot:") ? "snapshot" : "";
        json.append("{\"id\":").append(M3.json(e.id()))
                .append(",\"createdAt\":").append(e.createdAt())
                .append(",\"updatedAt\":").append(e.updatedAt())
                .append(",\"diagnosisId\":").append(M3.json(e.diagnosisId()))
                .append(",\"culprit\":").append(M3.json(e.culprit()))
                .append(",\"title\":").append(M3.json(redact(e.title(), secrets)))
                .append(",\"action\":").append(M3.json(e.action()))
                .append(",\"target\":").append(M3.json(e.target()))
                .append(",\"mode\":").append(M3.json(e.mode()))
                .append(",\"actor\":").append(M3.json(e.actor()))
                .append(",\"decidedBy\":").append(M3.json(e.decidedBy() == null ? "" : e.decidedBy()))
                .append(",\"confidence\":").append(e.confidence())
                .append(",\"result\":").append(M3.json(e.result()))
                .append(",\"detail\":").append(M3.json(redact(e.detail(), secrets)))
                .append(",\"executedAt\":").append(e.executedAt())
                .append(",\"verifiedAt\":").append(e.verifiedAt())
                .append(",\"verification\":").append(M3.json(e.verification() == null ? "" : e.verification()))
                .append(",\"undoneAt\":").append(e.undoneAt())
                .append(",\"undoneBy\":").append(M3.json(e.undoneBy() == null ? "" : e.undoneBy()))
                .append(",\"undoable\":").append(e.undoable())
                .append(",\"undoKind\":").append(M3.json(undoKind))
                .append(",\"risk\":").append(M3.json(type == null ? "" : type.risk().name()))
                .append(",\"needsRestart\":").append(type != null && type.needsRestart()).append('}');
    }
}
