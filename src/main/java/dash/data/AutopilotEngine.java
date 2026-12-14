package dash.data;

import dash.data.AutopilotModels.ActionOutcome;
import dash.data.AutopilotModels.ActionResult;
import dash.data.AutopilotModels.ActionType;
import dash.data.AutopilotModels.Analysis;
import dash.data.AutopilotModels.AutopilotEvent;
import dash.data.AutopilotModels.Diagnosis;
import dash.data.AutopilotModels.EventKind;
import dash.data.AutopilotModels.Evaluation;
import dash.data.AutopilotModels.GuardOutcome;
import dash.data.AutopilotModels.Hints;
import dash.data.AutopilotModels.JournalEntry;
import dash.data.AutopilotModels.Mode;
import dash.data.AutopilotModels.Platform;
import dash.data.AutopilotModels.PolicyDecision;
import dash.data.AutopilotModels.PolicyOutcome;
import dash.data.AutopilotModels.RecommendedAction;
import dash.data.AutopilotModels.Settings;
import dash.data.AutopilotModels.Status;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.OptionalLong;
import java.util.UUID;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;

/**
 * Dash Autopilot: evaluates the server log into diagnoses, applies the policy (OFF / SUGGEST / APPROVE / AUTO), executes
 * guarded actions with snapshot, journal, undo and verification. Pure Java; platform data and side effects enter through
 * {@link AutopilotModels.Platform}.
 */
public final class AutopilotEngine implements AutoCloseable {
    public static final String ACTOR = "autopilot";

    /**
     * Artifacts this engine quarantined during this server run (lower-case file name to the descriptor data it had before).
     * The failure stays in the log until the next restart; without them the diagnosis would lose its culprit the moment the
     * jar moved and would show a vague, unrelated finding instead of "mitigated".
     */
    private final Map<String, AutopilotModels.ArtifactInfo> removedThisRun = new java.util.concurrent.ConcurrentHashMap<>();

    /** DDL for the autopilot tables; executed by {@code IntelligenceManager} and, defensively, by the engine itself. */
    public static final List<String> SCHEMA = List.of(
            "CREATE TABLE IF NOT EXISTS intel_autopilot_journal(id TEXT PRIMARY KEY,created_at INTEGER NOT NULL,"
                    + "updated_at INTEGER NOT NULL,diagnosis_id TEXT NOT NULL,fingerprint TEXT NOT NULL,culprit TEXT NOT NULL,"
                    + "title TEXT NOT NULL,action TEXT NOT NULL,target TEXT NOT NULL,mode TEXT NOT NULL,actor TEXT NOT NULL,"
                    + "confidence INTEGER NOT NULL,result TEXT NOT NULL,detail TEXT NOT NULL,undo_token TEXT NOT NULL,"
                    + "snapshot_id TEXT NOT NULL,boot_id TEXT NOT NULL,executed_at INTEGER NOT NULL,verified_at INTEGER NOT NULL,"
                    + "verification TEXT NOT NULL,undone_at INTEGER NOT NULL,undone_by TEXT NOT NULL,decided_by TEXT NOT NULL,"
                    + "approval_id TEXT NOT NULL)",
            "CREATE TABLE IF NOT EXISTS intel_autopilot_state(key TEXT PRIMARY KEY,value TEXT NOT NULL,updated_at INTEGER NOT NULL)",
            "CREATE INDEX IF NOT EXISTS idx_intel_autopilot_journal_time ON intel_autopilot_journal(created_at)",
            "CREATE INDEX IF NOT EXISTS idx_intel_autopilot_journal_fp ON intel_autopilot_journal(fingerprint,action)",
            // A4: a rejected proposal stays quiet until it expires or the evidence changes materially
            "CREATE TABLE IF NOT EXISTS intel_autopilot_snooze(fingerprint TEXT NOT NULL,action TEXT NOT NULL,target TEXT NOT NULL,"
                    + "diagnosis_id TEXT NOT NULL,culprit TEXT NOT NULL,title TEXT NOT NULL,journal_id TEXT NOT NULL,"
                    + "rejected_at INTEGER NOT NULL,rejected_by TEXT NOT NULL,until_at INTEGER NOT NULL,choice TEXT NOT NULL,"
                    + "occurrences INTEGER NOT NULL,severity_rank INTEGER NOT NULL,culprit_version TEXT NOT NULL,"
                    + "released_at INTEGER NOT NULL DEFAULT 0,PRIMARY KEY(fingerprint,action,target))",
            // A1: what became of every proposal (no names, actors, targets or log text)
            "CREATE TABLE IF NOT EXISTS intel_autopilot_outcome(journal_id TEXT PRIMARY KEY,rule_id TEXT NOT NULL,"
                    + "category TEXT NOT NULL,culprit_kind TEXT NOT NULL,action TEXT NOT NULL,confidence INTEGER NOT NULL,"
                    + "created_at INTEGER NOT NULL,origin TEXT NOT NULL,result TEXT NOT NULL,executed_at INTEGER NOT NULL,"
                    + "verification TEXT NOT NULL,undone_at INTEGER NOT NULL,undone_by_human INTEGER NOT NULL,updated_at INTEGER NOT NULL)",
            "CREATE INDEX IF NOT EXISTS idx_intel_autopilot_outcome_time ON intel_autopilot_outcome(created_at)",
            // A2: custom rules
            "CREATE TABLE IF NOT EXISTS intel_autopilot_rule(id TEXT PRIMARY KEY,seq INTEGER NOT NULL,name TEXT NOT NULL,"
                    + "enabled INTEGER NOT NULL,kind TEXT NOT NULL,pattern TEXT NOT NULL,pattern_mode TEXT NOT NULL,"
                    + "levels TEXT NOT NULL,plugin TEXT NOT NULL,min_occurrences INTEGER NOT NULL,window_minutes INTEGER NOT NULL,"
                    + "diagnosis_type TEXT NOT NULL,diagnosis_min_confidence INTEGER NOT NULL,metric TEXT NOT NULL,"
                    + "threshold REAL NOT NULL,delivery TEXT NOT NULL,action TEXT NOT NULL,target TEXT NOT NULL,"
                    + "confidence INTEGER NOT NULL,silence_builtin INTEGER NOT NULL,hits INTEGER NOT NULL,"
                    + "last_fired_at INTEGER NOT NULL,last_event_at INTEGER NOT NULL,created_at INTEGER NOT NULL,"
                    + "updated_at INTEGER NOT NULL,created_by TEXT NOT NULL,updated_by TEXT NOT NULL)");

    /**
     * Fills the statistics and snooze tables from journal rows that existed before they did (no data loss, repeatable).
     * Rejections of older versions were permanent, so they migrate as "never" snoozes until an operator lifts them.
     */
    private static final List<String> MIGRATIONS = List.of(
            "INSERT OR IGNORE INTO intel_autopilot_outcome(journal_id,rule_id,category,culprit_kind,action,confidence,created_at,"
                    + "origin,result,executed_at,verification,undone_at,undone_by_human,updated_at) "
                    + "SELECT id,'','',UPPER(CASE WHEN instr(culprit,':')>0 THEN substr(culprit,1,instr(culprit,':')-1) ELSE culprit END),"
                    + "action,confidence,created_at,CASE WHEN decided_by<>'' THEN 'APPROVED' WHEN actor='autopilot' THEN 'AUTO' ELSE 'MANUAL' END,"
                    + "result,executed_at,verification,undone_at,CASE WHEN undone_by<>'' AND undone_by<>'autopilot' THEN 1 ELSE 0 END,updated_at "
                    + "FROM intel_autopilot_journal",
            "INSERT OR IGNORE INTO intel_autopilot_snooze(fingerprint,action,target,diagnosis_id,culprit,title,journal_id,rejected_at,"
                    + "rejected_by,until_at,choice,occurrences,severity_rank,culprit_version,released_at) "
                    + "SELECT fingerprint,action,target,diagnosis_id,culprit,title,id,updated_at,decided_by,0,'never',0,0,'',0 "
                    + "FROM intel_autopilot_journal WHERE result='REJECTED'");

    public static final int LOG_WINDOW_LINES = 4_000;
    /** Verification of restart-dependent actions waits until the server has been up this long. */
    public static final long SETTLE_MILLIS = 90_000L;
    public static final long RETENTION_VERIFY_MILLIS = 5L * 60_000L;
    public static final long QUEUE_EXPIRY_MILLIS = 24L * 3_600_000L;
    public static final long UNVERIFIED_AFTER_MILLIS = 48L * 3_600_000L;
    /** APPROVE mode (and AUTO below the threshold) queues findings from this confidence upward. */
    public static final int QUEUE_MIN_CONFIDENCE = 60;

    private static final String RESULT_RUNNING = "RUNNING";
    private static final String COLUMNS = "id,created_at,updated_at,diagnosis_id,fingerprint,culprit,title,action,target,mode,"
            + "actor,confidence,result,detail,undo_token,snapshot_id,boot_id,executed_at,verified_at,verification,"
            + "undone_at,undone_by,decided_by,approval_id";

    /** Last synthetic finding per custom rule fingerprint (needed for snapshots and verification of rule actions). */
    private final Map<String, Diagnosis> customFindings = new java.util.concurrent.ConcurrentHashMap<>();
    private final Platform platform;
    private final ZoneId zone;
    private volatile Evaluation last;
    private ScheduledExecutorService scheduler;

    public AutopilotEngine(Platform platform) {
        this.platform = platform;
        this.zone = platform.clock().getZone();
        try (Connection connection = platform.db().open(); Statement statement = connection.createStatement()) {
            for (String ddl : SCHEMA) statement.executeUpdate(ddl);
            for (String migration : MIGRATIONS) statement.executeUpdate(migration);
        } catch (SQLException ex) {
            throw new IllegalStateException("Autopilot storage could not be initialized: " + ex.getMessage(), ex);
        }
    }

    // Configuration and diagnosis

    public Settings settings() {
        return Settings.read(platform.config());
    }

    /** Side-effect-free diagnosis of the current log window. */
    public Analysis diagnose() {
        long now = platform.clock().millis();
        List<AutopilotModels.ArtifactInfo> artifacts = new ArrayList<>(platform.artifacts().artifacts());
        for (AutopilotModels.ArtifactInfo removed : removedThisRun.values()) {
            boolean installed = artifacts.stream().anyMatch(a -> a.fileName().equalsIgnoreCase(removed.fileName()));
            if (!installed) artifacts.add(removed);
        }
        return AutopilotDiagnosis.analyze(platform.log().recentLines(LOG_WINDOW_LINES), artifacts, now,
                zone, hints(), platform.log().lastModifiedMillis());
    }

    private Hints hints() {
        return new Hints() {
            @Override public int bootsSeen(String fingerprint) {
                String row = state("seen:" + fingerprint);
                String boot = platform.runtime().bootId();
                if (row == null) return 1;
                String[] parts = row.split("\\|", -1);
                int boots = parts.length > 0 ? parseInt(parts[0], 1) : 1;
                String lastBoot = parts.length > 1 ? parts[1] : "";
                return lastBoot.equals(boot) ? boots : boots + 1;
            }

            @Override public OptionalLong usableDiskBytes() {
                return platform.runtime().usableDiskBytes();
            }
        };
    }

    public Evaluation lastEvaluation() {
        return last;
    }

    // Scheduling

    public synchronized void start() {
        start(SETTLE_MILLIS / 1000L, 60L);
    }

    public synchronized void start(long initialDelaySeconds, long periodSeconds) {
        if (scheduler != null) return;
        scheduler = Executors.newSingleThreadScheduledExecutor(runnable -> {
            Thread thread = new Thread(runnable, "Dash-Autopilot");
            thread.setDaemon(true);
            return thread;
        });
        scheduler.scheduleWithFixedDelay(() -> {
            try {
                evaluate();
            } catch (RuntimeException ignored) {
                // an evaluation failure must never kill the schedule
            }
        }, Math.max(1L, initialDelaySeconds), Math.max(5L, periodSeconds), TimeUnit.SECONDS);
    }

    @Override
    public synchronized void close() {
        if (scheduler != null) {
            scheduler.shutdownNow();
            scheduler = null;
        }
    }

    // Evaluation

    public synchronized Evaluation evaluate() {
        long now = platform.clock().millis();
        Settings settings = settings();
        List<JournalEntry> changes = new ArrayList<>();
        List<AutopilotEvent> events = new ArrayList<>();
        try {
            if (settings.mode() == Mode.OFF) {
                cancelQueuedInternal("Autopilot was switched off.", changes);
                return remember(skipped(now, settings, "Autopilot is off.", changes, events));
            }
            if (platform.runtime().busy()) {
                return remember(skipped(now, settings, "A backup or restore is running.", changes, events));
            }
            failInterrupted(now, changes);
            Analysis analysis = diagnose();
            recordSeen(analysis, now);
            expireQueue(analysis, now, changes);
            verifyPending(analysis, settings, now, changes, events);
            List<Diagnosis> overlaid = overlay(analysis.diagnoses());
            Analysis current = new Analysis(overlaid, analysis.incidents(), analysis.linesScanned(), analysis.noiseLines(),
                    analysis.unclassifiedErrors(), analysis.serverStarts(), analysis.analyzedAt());
            // remember early so manual approvals during the pass can resolve the diagnosis
            last = new Evaluation(now, settings.mode(), false, "", current, List.of(), List.of(), List.of());
            List<PolicyDecision> decisions = new ArrayList<>();
            for (Diagnosis diagnosis : overlaid) {
                handleDiagnosis(diagnosis, settings, now, decisions, changes, events);
            }
            for (Diagnosis diagnosis : overlaid) {
                announce(diagnosis, settings, now, events);
            }
            try {
                evaluateRules(current, settings, now, decisions, changes, events);
            } catch (RuntimeException ignored) {
                // a broken custom rule must never stop the Autopilot
            }
            List<Diagnosis> finalList = overlay(overlaid);
            Analysis result = new Analysis(finalList, analysis.incidents(), analysis.linesScanned(), analysis.noiseLines(),
                    analysis.unclassifiedErrors(), analysis.serverStarts(), analysis.analyzedAt());
            return remember(new Evaluation(now, settings.mode(), false, "", result, List.copyOf(decisions),
                    List.copyOf(changes), List.copyOf(events)));
        } catch (RuntimeException ex) {
            return remember(skipped(now, settings, "Autopilot evaluation failed: " + clean(ex.getMessage(), 300), changes, events));
        }
    }

    private Evaluation skipped(long now, Settings settings, String reason, List<JournalEntry> changes, List<AutopilotEvent> events) {
        Evaluation previous = last;
        Analysis analysis = previous == null ? Analysis.empty(now) : previous.analysis();
        if (previous != null && !analysis.diagnoses().isEmpty()) {
            // keep the shown findings honest: cancelled approvals must not still read "waiting for approval"
            analysis = new Analysis(overlay(analysis.diagnoses()), analysis.incidents(), analysis.linesScanned(), analysis.noiseLines(),
                    analysis.unclassifiedErrors(), analysis.serverStarts(), analysis.analyzedAt());
        }
        return new Evaluation(now, settings.mode(), true, reason, analysis, List.of(), List.copyOf(changes), List.copyOf(events));
    }

    private Evaluation remember(Evaluation evaluation) {
        last = evaluation;
        return evaluation;
    }

    private void handleDiagnosis(Diagnosis diagnosis, Settings settings, long now, List<PolicyDecision> decisions,
            List<JournalEntry> changes, List<AutopilotEvent> events) {
        AutopilotRules.Rule silencer = AutopilotRules.silencer(silencingRules(), diagnosis).orElse(null);
        for (RecommendedAction action : diagnosis.recommendedActions()) {
            PolicyState state = policyState(diagnosis, action, settings, now);
            PolicyDecision decision = AutopilotRules.restrict(decide(settings, diagnosis, action, state), silencer);
            decisions.add(decision);
            if (decision.outcome() == PolicyOutcome.QUEUE) {
                Row row = newRow(diagnosis, action, settings.mode(), ACTOR, now);
                row.origin = AutopilotStats.ORIGIN_PROPOSED;
                row.result = AutopilotModels.RESULT_QUEUED;
                row.detail = decision.reason();
                insert(row);
                changes.add(row.entry());
                fire(events, emit(EventKind.APPROVAL_NEEDED, diagnosis.severity(), "Approval needed: " + action.type().name(),
                        diagnosis.title() + " - " + action.reason() + " (" + decision.reason() + ")", diagnosis.id(), row.id,
                        diagnosis.fingerprint(), now));
            } else if (decision.outcome() == PolicyOutcome.EXECUTE) {
                Row row = newRow(diagnosis, action, settings.mode(), ACTOR, now);
                row.result = RESULT_RUNNING;
                insert(row);
                ActionResult result = run(row, ACTOR, true, settings, diagnosis, events);
                changes.add(result.entry());
                if (!result.ok() && !action.type().safe()) break;
            }
        }
    }

    // Policy

    /** Journal-derived facts the pure policy needs. */
    public record PolicyState(int actionsLast24h, long cooldownRemainingMillis, boolean duplicateActive,
            String historyBlock, int retentionCandidates, int minuteOfDay, boolean notifyAllowed, int onlinePlayers) {
        public static PolicyState clear() {
            return new PolicyState(0, 0L, false, "", 1, 12 * 60, true, 0);
        }
    }

    /**
     * Pure policy: decides what the autopilot may do with one recommended action. No I/O; every safety rule that does
     * not need the journal lives here so it can be tested exhaustively.
     */
    public static PolicyDecision decide(Settings settings, Diagnosis diagnosis, RecommendedAction action, PolicyState state) {
        ActionType type = action.type();
        String target = action.target();
        if (settings.mode() == Mode.OFF) return outcome(type, target, PolicyOutcome.BLOCKED, "Autopilot is off.");
        String kind = diagnosis.culprit().kind();
        boolean protectedTarget = "PANEL".equals(kind) || "PLATFORM".equals(kind)
                || (type == ActionType.QUARANTINE_ARTIFACT && AutopilotDiagnosis.isProtectedName(target));
        if (protectedTarget) {
            return outcome(type, target, PolicyOutcome.BLOCKED, "The panel itself and server software are never touched.");
        }
        if (type == ActionType.QUARANTINE_ARTIFACT && (target == null || target.isBlank() || !diagnosis.culprit().actionable())) {
            return outcome(type, target, PolicyOutcome.BLOCKED, "No installed artifact is blamed.");
        }
        if (settings.mode() == Mode.SUGGEST) {
            return outcome(type, target, PolicyOutcome.SUGGEST, "Suggest mode: shown only, nothing runs automatically.");
        }
        if (!state.historyBlock().isBlank()) return outcome(type, target, PolicyOutcome.BLOCKED, state.historyBlock());
        if (state.duplicateActive()) {
            return outcome(type, target, PolicyOutcome.BLOCKED, "This action is already queued, running or recently executed.");
        }
        if (type == ActionType.NOTIFY && !state.notifyAllowed()) {
            return outcome(type, target, PolicyOutcome.BLOCKED, "Operators were already notified about this finding.");
        }
        if (!type.safe() && state.cooldownRemainingMillis() > 0L) {
            return outcome(type, target, PolicyOutcome.BLOCKED, "Cooldown: this culprit was acted on "
                    + "recently; " + Math.max(1L, state.cooldownRemainingMillis() / 60_000L) + " minute(s) remain.");
        }
        int confidence = diagnosis.confidence();
        int queueMin = Math.min(QUEUE_MIN_CONFIDENCE, settings.minConfidence());
        if (settings.mode() == Mode.APPROVE) {
            if (type.safe()) return outcome(type, target, PolicyOutcome.SUGGEST, "Safe action: shown, no approval needed to run it manually.");
            return confidence >= queueMin
                    ? outcome(type, target, PolicyOutcome.QUEUE, "Waiting for an operator to approve.")
                    : outcome(type, target, PolicyOutcome.SUGGEST, "Confidence " + confidence + "% is too low to queue.");
        }
        // AUTO
        boolean allowListed = type.autoAllowed() || (type == ActionType.RESTART_SERVER && settings.allowRestart());
        if (!allowListed) {
            return confidence >= queueMin
                    ? outcome(type, target, PolicyOutcome.QUEUE, type.name() + " is not on the AUTO allow-list and needs approval.")
                    : outcome(type, target, PolicyOutcome.SUGGEST, "Confidence " + confidence + "% is too low to queue.");
        }
        if (confidence < settings.minConfidence()) {
            // safe actions (notify, snapshot) never wait for a human; the finding itself already informs the operators
            if (type.safe()) return outcome(type, target, PolicyOutcome.SUGGEST, "Safe action: shown only below the AUTO threshold of "
                    + settings.minConfidence() + "%, no approval needed.");
            return confidence >= queueMin
                    ? outcome(type, target, PolicyOutcome.QUEUE, "Confidence " + confidence + "% is below the AUTO threshold of "
                            + settings.minConfidence() + "%; queued for approval.")
                    : outcome(type, target, PolicyOutcome.SUGGEST, "Confidence " + confidence + "% is too low to act or queue.");
        }
        if (type == ActionType.APPLY_RETENTION) {
            if (!"DISK".equals(diagnosis.category())) {
                return outcome(type, target, PolicyOutcome.BLOCKED, "Retention only runs for confirmed disk-full findings.");
            }
            if (state.retentionCandidates() <= 0) {
                return outcome(type, target, PolicyOutcome.BLOCKED, "The retention preview has nothing to delete.");
            }
        }
        if (!type.safe() && state.actionsLast24h() >= settings.maxActionsPerDay()) {
            return outcome(type, target, PolicyOutcome.QUEUE, "Daily cap of " + settings.maxActionsPerDay()
                    + " automatic actions reached; queued for approval.");
        }
        if (type == ActionType.RESTART_SERVER) {
            if (!settings.insideQuietHours(state.minuteOfDay())) {
                return outcome(type, target, PolicyOutcome.QUEUE, "Outside the configured quiet hours; queued for approval.");
            }
            if (state.onlinePlayers() > 0) {
                return outcome(type, target, PolicyOutcome.QUEUE, "Players are online; queued for approval.");
            }
        }
        return outcome(type, target, PolicyOutcome.EXECUTE, "Allow-listed, reversible and confident enough (" + confidence + "%).");
    }

    private static PolicyDecision outcome(ActionType type, String target, PolicyOutcome outcome, String reason) {
        return new PolicyDecision(type, target == null ? "" : target, outcome, List.of(reason));
    }

    /** What the policy would do for a diagnosis right now; used by the UI to show "what autopilot will do". */
    public List<PolicyDecision> preview(Diagnosis diagnosis) {
        Settings settings = settings();
        long now = platform.clock().millis();
        List<PolicyDecision> out = new ArrayList<>();
        AutopilotRules.Rule silencer = AutopilotRules.silencer(silencingRules(), diagnosis).orElse(null);
        for (RecommendedAction action : diagnosis.recommendedActions()) {
            out.add(AutopilotRules.restrict(decide(settings, diagnosis, action, policyState(diagnosis, action, settings, now)), silencer));
        }
        return List.copyOf(out);
    }

    private PolicyState policyState(Diagnosis diagnosis, RecommendedAction action, Settings settings, long now) {
        ActionType type = action.type();
        long cooldownMillis = TimeUnit.MINUTES.toMillis(settings.cooldownMinutes());
        int actions = 0;
        long cooldownRemaining = 0L;
        boolean duplicate = false;
        String history = "";
        try (Connection connection = platform.db().open()) {
            try (PreparedStatement ps = connection.prepareStatement("SELECT COUNT(*) FROM intel_autopilot_journal WHERE actor=? "
                    + "AND action NOT IN ('NOTIFY','CAPTURE_SNAPSHOT') AND executed_at>?")) {
                ps.setString(1, ACTOR);
                ps.setLong(2, now - TimeUnit.HOURS.toMillis(24));
                try (ResultSet rs = ps.executeQuery()) { if (rs.next()) actions = rs.getInt(1); }
            }
            if (!type.safe()) {
                try (PreparedStatement ps = connection.prepareStatement("SELECT MAX(executed_at) FROM intel_autopilot_journal "
                        + "WHERE culprit=? AND action NOT IN ('NOTIFY','CAPTURE_SNAPSHOT') AND executed_at>0")) {
                    ps.setString(1, diagnosis.culprit().key());
                    try (ResultSet rs = ps.executeQuery()) {
                        if (rs.next() && rs.getLong(1) > 0L) cooldownRemaining = Math.max(0L, rs.getLong(1) + cooldownMillis - now);
                    }
                }
            }
            int failures = 0;
            try (PreparedStatement ps = connection.prepareStatement("SELECT result,executed_at,verification,undone_by,updated_at FROM "
                    + "intel_autopilot_journal WHERE fingerprint=? AND action=? AND target=?")) {
                ps.setString(1, diagnosis.fingerprint());
                ps.setString(2, type.name());
                ps.setString(3, action.target() == null ? "" : action.target());
                try (ResultSet rs = ps.executeQuery()) {
                    while (rs.next()) {
                        String result = rs.getString(1);
                        long executed = rs.getLong(2);
                        if (AutopilotModels.RESULT_QUEUED.equals(result) || RESULT_RUNNING.equals(result)
                                || AutopilotModels.RESULT_PENDING_VERIFY.equals(result)
                                || (executed > 0L && executed > now - cooldownMillis)) duplicate = true;
                        if (AutopilotModels.RESULT_FAILED.equals(result)) {
                            failures++;
                            if (rs.getLong(5) > now - cooldownMillis) duplicate = true;
                            if (failures >= 3 && history.isBlank()) history = "This action failed repeatedly; the autopilot holds back.";
                        }
                        if (AutopilotModels.RESULT_STILL_FAILING.equals(rs.getString(3)) && !type.safe()) {
                            history = "This action ran before and the problem persisted; the autopilot will not repeat it.";
                        }
                        String undoneBy = rs.getString(4);
                        if (undoneBy != null && !undoneBy.isBlank() && !ACTOR.equals(undoneBy) && history.isBlank()) {
                            history = "An operator undid this action; the autopilot will not repeat it.";
                        }
                    }
                }
            }
        } catch (SQLException ignored) {
            history = "The journal is unavailable; the autopilot holds back.";
        }
        if (history.isBlank()) {
            Snooze snooze = snooze(diagnosis.fingerprint(), type.name(), action.target() == null ? "" : action.target());
            if (snooze != null) {
                String why = snoozeBlock(snooze, diagnosis, now);
                if (why != null) history = why;
            }
        }
        int candidates = type == ActionType.APPLY_RETENTION ? platform.backend().retentionCandidates() : 0;
        int minute = LocalDateTime.ofInstant(Instant.ofEpochMilli(now), zone).getHour() * 60
                + LocalDateTime.ofInstant(Instant.ofEpochMilli(now), zone).getMinute();
        return new PolicyState(actions, cooldownRemaining, duplicate, history, candidates, minute,
                shouldNotify(diagnosis, now, settings), platform.runtime().onlinePlayers());
    }

    // Execution

    private ActionResult run(Row row, String actor, boolean autonomous, Settings settings, Diagnosis diagnosis,
            List<AutopilotEvent> events) {
        long now = platform.clock().millis();
        ActionType type = ActionType.parse(row.action);
        if (type == null) return finish(row, false, "Unknown action.", events, now);
        Settings live = settings();
        if (live.mode() == Mode.OFF) {
            row.result = AutopilotModels.RESULT_CANCELLED;
            row.detail = "Autopilot is off.";
            update(row);
            return new ActionResult(false, row.detail, row.entry());
        }
        if (type == ActionType.QUARANTINE_ARTIFACT && AutopilotDiagnosis.isProtectedName(row.target)) {
            return finish(row, false, "The panel itself and server software are never quarantined.", events, now);
        }
        if (diagnosis != null && ("PANEL".equals(diagnosis.culprit().kind()) || "PLATFORM".equals(diagnosis.culprit().kind()))
                && !type.safe()) {
            return finish(row, false, "The panel itself and server software are never touched.", events, now);
        }
        GuardOutcome guard = platform.backend().authorize("autopilot_" + type.name().toLowerCase(Locale.ROOT), actor,
                "Autopilot " + type.name() + ": " + row.title, Map.of("action", type.name(), "target", row.target,
                        "diagnosis", row.diagnosisId));
        if (!guard.allowed()) {
            row.result = AutopilotModels.RESULT_QUEUED;
            row.detail = "Held by guardrail: " + clean(guard.message(), 300);
            row.approvalId = guard.approvalId() == null ? "" : guard.approvalId();
            update(row);
            if (autonomous) {
                fire(events, emit(EventKind.APPROVAL_NEEDED, "warning", "Approval needed: " + type.name(), row.title + " - "
                        + row.detail, row.diagnosisId, row.id, row.fingerprint, now));
            }
            return new ActionResult(false, row.detail, row.entry());
        }
        // Always capture a snapshot first (best effort for retention, which only deletes expired non-state files).
        String preSnapshot = "";
        if (type.snapshotFirst()) {
            Optional<String> snapshot = platform.backend().captureSnapshot("Autopilot before " + type.name() + " (" + row.title + ")", actor);
            if (snapshot.isPresent()) {
                preSnapshot = snapshot.get();
                row.snapshotId = preSnapshot;
            } else if (type != ActionType.APPLY_RETENTION) {
                return finish(row, false, "Snapshot failed; the action was aborted before anything changed.", events, now);
            }
        }
        ActionOutcome outcome;
        String undo = "";
        switch (type) {
            case CAPTURE_SNAPSHOT -> {
                Optional<String> snapshot = platform.backend().captureSnapshot("Autopilot: " + row.title, actor);
                outcome = snapshot.isPresent() ? ActionOutcome.ok("Snapshot " + snapshot.get(), snapshot.get())
                        : ActionOutcome.fail("Snapshot failed.");
                if (snapshot.isPresent()) row.snapshotId = snapshot.get();
            }
            case NOTIFY -> {
                fire(events, emit(EventKind.DIAGNOSIS, diagnosis == null ? "warning" : diagnosis.severity(),
                        row.title, notifyText(row, diagnosis), row.diagnosisId, row.id, row.fingerprint, now));
                if (diagnosis != null) markNotified(diagnosis, now);
                outcome = ActionOutcome.ok("Operators were notified.");
            }
            case QUARANTINE_ARTIFACT -> {
                AutopilotModels.ArtifactInfo before = platform.artifacts().artifacts().stream()
                        .filter(a -> a.fileName().equalsIgnoreCase(row.target)).findFirst().orElse(null);
                outcome = platform.backend().quarantine(row.target, actor);
                if (outcome.ok() && !outcome.ref().isBlank()) undo = "quarantine:" + outcome.ref();
                if (outcome.ok() && before != null) removedThisRun.put(row.target.toLowerCase(Locale.ROOT), before);
            }
            case APPLY_RETENTION -> outcome = platform.backend().applyRetention(actor);
            case RESTORE_CONFIG_FROM_SNAPSHOT -> {
                long firstSeen = diagnosis != null ? diagnosis.firstSeen() : row.createdAt;
                Optional<String> source = "latest".equalsIgnoreCase(row.target) || row.target.isBlank()
                        ? platform.backend().latestSnapshotBefore(firstSeen) : Optional.of(row.target);
                if (source.isEmpty()) {
                    outcome = ActionOutcome.fail("No snapshot older than the first error exists.");
                } else {
                    row.target = source.get();
                    outcome = platform.backend().restoreSnapshot(source.get(), actor);
                    if (outcome.ok() && !preSnapshot.isBlank()) undo = "snapshot:" + preSnapshot;
                }
            }
            case RESTART_SERVER -> outcome = platform.backend().restartServer(actor);
            default -> outcome = ActionOutcome.fail("Unsupported action.");
        }
        if (!outcome.ok()) {
            return finish(row, false, outcome.message(), events, now);
        }
        row.actor = actor;
        row.executedAt = Math.max(now, platform.clock().millis()); // after the snapshot and the action itself
        row.bootId = platform.runtime().bootId();
        row.undoToken = undo;
        row.detail = clean(outcome.message(), 500);
        row.result = type.needsRestart() || type == ActionType.APPLY_RETENTION
                ? AutopilotModels.RESULT_PENDING_VERIFY : AutopilotModels.RESULT_EXECUTED;
        update(row);
        platform.notifier().audit(actor, "autopilot_" + type.name().toLowerCase(Locale.ROOT),
                row.title + " | target=" + row.target + " | " + row.detail + " | journal=" + row.id);
        if (type != ActionType.NOTIFY) {
            fire(events, emit(EventKind.ACTION_EXECUTED, "info", "Autopilot executed " + type.name(),
                    row.title + " - " + row.detail + (actor.equals(ACTOR) ? "" : " (approved by " + actor + ")"),
                    row.diagnosisId, row.id, row.fingerprint, now));
        }
        if (type.needsRestart()) followUpRestart(row, live, diagnosis, events, now);
        return new ActionResult(true, row.detail, row.entry());
    }

    private ActionResult finish(Row row, boolean ok, String message, List<AutopilotEvent> events, long now) {
        row.result = AutopilotModels.RESULT_FAILED;
        row.detail = clean(message, 500);
        update(row);
        platform.notifier().audit(row.actor, "autopilot_failed", row.title + " | " + row.action + " | " + row.detail);
        fire(events, emit(EventKind.ACTION_FAILED, "warning", "Autopilot could not run " + row.action,
                row.title + " - " + row.detail, row.diagnosisId, row.id, row.fingerprint, now));
        return new ActionResult(ok, row.detail, row.entry());
    }

    /** After an action that needs a restart: queue the restart (approval) or, only when explicitly allowed, run it. */
    private void followUpRestart(Row source, Settings settings, Diagnosis diagnosis, List<AutopilotEvent> events, long now) {
        if (settings.mode() != Mode.APPROVE && settings.mode() != Mode.AUTO) return;
        try (Connection connection = platform.db().open(); PreparedStatement ps = connection.prepareStatement(
                "SELECT COUNT(*) FROM intel_autopilot_journal WHERE fingerprint=? AND action='RESTART_SERVER' AND result IN ('QUEUED','RUNNING')")) {
            ps.setString(1, source.fingerprint);
            try (ResultSet rs = ps.executeQuery()) { if (rs.next() && rs.getInt(1) > 0) return; }
        } catch (SQLException ex) {
            return;
        }
        Row restart = new Row();
        restart.id = UUID.randomUUID().toString();
        restart.createdAt = now;
        restart.updatedAt = now;
        restart.diagnosisId = source.diagnosisId;
        restart.fingerprint = source.fingerprint;
        restart.culprit = source.culprit;
        restart.title = "Restart to apply: " + source.title;
        restart.action = ActionType.RESTART_SERVER.name();
        restart.mode = settings.mode().name();
        restart.actor = ACTOR;
        restart.confidence = source.confidence;
        restart.ruleId = "RESTART";
        restart.category = "FOLLOW_UP";
        restart.culpritKind = source.culpritKind;
        restart.origin = AutopilotStats.ORIGIN_PROPOSED;
        // expireQueue() cancels a queued restart once the boot id differs, so the row must carry the current one
        restart.bootId = platform.runtime().bootId();
        int minute = LocalDateTime.ofInstant(Instant.ofEpochMilli(now), zone).getHour() * 60
                + LocalDateTime.ofInstant(Instant.ofEpochMilli(now), zone).getMinute();
        PolicyState state = policyState(diagnosisOrSynthetic(source, diagnosis),
                new RecommendedAction(ActionType.RESTART_SERVER, "", "Apply the change"), settings, now);
        boolean direct = settings.mode() == Mode.AUTO && settings.allowRestart() && ACTOR.equals(source.actor)
                && settings.insideQuietHours(minute) && platform.runtime().onlinePlayers() == 0
                && source.confidence >= settings.minConfidence() && state.actionsLast24h() < settings.maxActionsPerDay()
                && state.historyBlock().isBlank();
        if (direct) {
            restart.origin = AutopilotStats.ORIGIN_AUTO;
            restart.result = RESULT_RUNNING;
            insert(restart);
            run(restart, ACTOR, true, settings, diagnosisOrSynthetic(source, diagnosis), events);
        } else {
            restart.result = AutopilotModels.RESULT_QUEUED;
            restart.detail = "A restart is needed to apply this change and to verify it.";
            insert(restart);
            fire(events, emit(EventKind.APPROVAL_NEEDED, "info", "Approval needed: RESTART_SERVER", restart.title + " - "
                    + restart.detail, restart.diagnosisId, restart.id, restart.fingerprint, now));
        }
    }

    private Diagnosis diagnosisOrSynthetic(Row row, Diagnosis diagnosis) {
        if (diagnosis != null) return diagnosis;
        Evaluation evaluation = last;
        if (evaluation != null) {
            for (Diagnosis candidate : evaluation.analysis().diagnoses()) {
                if (candidate.fingerprint().equals(row.fingerprint)) return candidate;
            }
        }
        String[] parts = row.culprit.split(":", 2);
        AutopilotModels.Culprit culprit = new AutopilotModels.Culprit(parts[0].toUpperCase(Locale.ROOT),
                parts.length > 1 ? parts[1] : "", "", "", "", false);
        return new Diagnosis(row.diagnosisId, row.fingerprint, "", "", "warning", row.title, "", culprit, row.confidence,
                List.of(), List.of(), row.createdAt, row.createdAt, 1, List.of(), "OPEN", List.of(), List.of(), List.of(), 1);
    }

    // Human decisions

    /** Approve a queued action; the approving operator becomes the actor. Thresholds are the operator's call. */
    public synchronized ActionResult approve(String journalId, String approver) {
        Settings settings = settings();
        Optional<Row> found = find(journalId);
        if (found.isEmpty()) return new ActionResult(false, "Journal entry not found.", null);
        Row row = found.get();
        if (settings.mode() == Mode.OFF) return new ActionResult(false, "Autopilot is off.", row.entry());
        if (settings.mode() == Mode.SUGGEST) {
            return new ActionResult(false, "Autopilot is in Suggest mode; switch to Approve to run queued actions.", row.entry());
        }
        if (!AutopilotModels.RESULT_QUEUED.equals(row.result)) {
            return new ActionResult(false, "Only queued actions can be approved.", row.entry());
        }
        String who = clean(approver, 64);
        if (who.isBlank()) return new ActionResult(false, "An approving operator is required.", row.entry());
        row.decidedBy = who;
        row.origin = AutopilotStats.ORIGIN_APPROVED;
        row.mode = settings.mode().name();
        List<AutopilotEvent> events = new ArrayList<>();
        Diagnosis diagnosis = currentDiagnosis(row);
        row.result = RESULT_RUNNING;
        update(row);
        ActionResult result = run(row, who, false, settings, diagnosis, events);
        refreshShown();
        return result;
    }

    public synchronized ActionResult reject(String journalId, String actor) {
        return reject(journalId, actor, null);
    }

    /**
     * Rejects a queued action and snoozes the same proposal ({@code choice}: 1h, 24h, 7d or never; null/blank uses
     * {@code autopilot.reject-snooze}, default 24h). The same finding is not proposed again until the snooze ends or the
     * evidence changes materially.
     */
    public synchronized ActionResult reject(String journalId, String actor, String choice) {
        Optional<Row> found = find(journalId);
        if (found.isEmpty()) return new ActionResult(false, "Journal entry not found.", null);
        Row row = found.get();
        if (!AutopilotModels.RESULT_QUEUED.equals(row.result)) {
            return new ActionResult(false, "Only queued actions can be rejected.", row.entry());
        }
        if (choice != null && !choice.isBlank() && !Settings.validSnooze(choice)) {
            return new ActionResult(false, "Choose how long to stay quiet: 1h, 24h, 7d or never.", row.entry());
        }
        String picked = choice == null || choice.isBlank() ? settings().rejectSnooze() : Settings.normalizeSnooze(choice);
        long now = platform.clock().millis();
        row.result = AutopilotModels.RESULT_REJECTED;
        row.decidedBy = clean(actor, 64);
        row.detail = "Rejected by " + row.decidedBy + "; " + describeSnooze(picked) + ".";
        update(row);
        Diagnosis finding = findingFor(row.fingerprint);
        long millis = Settings.snoozeMillis(picked);
        putSnooze(new Snooze(row.fingerprint, row.action, row.target, row.diagnosisId, row.culprit, row.title, row.id, now,
                row.decidedBy, millis == 0L ? 0L : now + millis, picked, finding == null ? 0 : finding.occurrences(),
                finding == null ? 0 : severityRank(finding.severity()), culpritVersion(finding), 0L));
        platform.notifier().audit(row.decidedBy, "autopilot_reject", row.title + " | " + row.action + " | journal=" + row.id
                + " | snooze=" + picked);
        refreshShown();
        return new ActionResult(true, row.detail, row.entry());
    }

    private static String describeSnooze(String choice) {
        return switch (choice) {
            case "1h" -> "it will not be proposed again for 1 hour unless the problem gets worse";
            case "7d" -> "it will not be proposed again for 7 days unless the problem gets worse";
            case "never" -> "it will not be proposed again until someone asks for it";
            default -> "it will not be proposed again for 24 hours unless the problem gets worse";
        };
    }

    // Snooze after reject (A4)

    private record Snooze(String fingerprint, String action, String target, String diagnosisId, String culprit, String title,
            String journalId, long rejectedAt, String rejectedBy, long untilAt, String choice, int occurrences,
            int severityRank, String culpritVersion, long releasedAt) {
    }

    private static int severityRank(String severity) {
        return "critical".equals(severity) ? 3 : "warning".equals(severity) ? 2 : 1;
    }

    /** Version marker of the blamed artifact: its modification time (a replaced jar has a new one). */
    private String culpritVersion(Diagnosis diagnosis) {
        if (diagnosis == null || diagnosis.culprit().file().isBlank()) return "";
        for (AutopilotModels.ArtifactInfo info : platform.artifacts().artifacts()) {
            if (info.fileName().equalsIgnoreCase(diagnosis.culprit().file())) return Long.toString(info.modifiedAt());
        }
        return "";
    }

    /** The finding with this fingerprint as last evaluated (built-in) or last fired (custom rule), or null. */
    private Diagnosis findingFor(String fingerprint) {
        Evaluation evaluation = last;
        if (evaluation != null) {
            for (Diagnosis candidate : evaluation.analysis().diagnoses()) {
                if (candidate.fingerprint().equals(fingerprint)) return candidate;
            }
        }
        return customFindings.get(fingerprint);
    }

    private static final DateTimeFormatter SNOOZE_TIME = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm");

    /** Why the snooze still holds, or null when it ended (time over, released, or the evidence changed materially). */
    private String snoozeBlock(Snooze snooze, Diagnosis diagnosis, long now) {
        if (snooze.releasedAt() > 0L) return null;
        if (snooze.untilAt() == 0L) {
            return "Snoozed for good: an operator chose never to propose this again. Use \"Propose again now\" to lift it.";
        }
        if (materialChange(snooze, diagnosis)) return null;
        if (now >= snooze.untilAt()) return null;
        return "Snoozed until " + SNOOZE_TIME.format(Instant.ofEpochMilli(snooze.untilAt()).atZone(zone))
                + " after an operator rejected it. It comes back earlier if the problem gets worse.";
    }

    /** More occurrences than at the rejection, a new culprit version or a higher severity. */
    private boolean materialChange(Snooze snooze, Diagnosis diagnosis) {
        if (diagnosis == null) return false;
        if (snooze.occurrences() > 0 && diagnosis.occurrences() > snooze.occurrences()) return true;
        if (snooze.severityRank() > 0 && severityRank(diagnosis.severity()) > snooze.severityRank()) return true;
        String version = culpritVersion(diagnosis);
        return !snooze.culpritVersion().isBlank() && !version.isBlank() && !version.equals(snooze.culpritVersion());
    }

    private Snooze snooze(String fingerprint, String action, String target) {
        try (Connection connection = platform.db().open(); PreparedStatement ps = connection.prepareStatement(
                "SELECT " + SNOOZE_COLUMNS + " FROM intel_autopilot_snooze WHERE fingerprint=? AND action=? AND target=?")) {
            ps.setString(1, fingerprint);
            ps.setString(2, action);
            ps.setString(3, target);
            try (ResultSet rs = ps.executeQuery()) {
                return rs.next() ? readSnooze(rs) : null;
            }
        } catch (SQLException ex) {
            return null;
        }
    }

    private static final String SNOOZE_COLUMNS = "fingerprint,action,target,diagnosis_id,culprit,title,journal_id,rejected_at,"
            + "rejected_by,until_at,choice,occurrences,severity_rank,culprit_version,released_at";

    private static Snooze readSnooze(ResultSet rs) throws SQLException {
        return new Snooze(rs.getString(1), rs.getString(2), rs.getString(3), rs.getString(4), rs.getString(5), rs.getString(6),
                rs.getString(7), rs.getLong(8), rs.getString(9), rs.getLong(10), rs.getString(11), rs.getInt(12), rs.getInt(13),
                rs.getString(14), rs.getLong(15));
    }

    private void putSnooze(Snooze s) {
        try (Connection connection = platform.db().open(); PreparedStatement ps = connection.prepareStatement(
                "INSERT OR REPLACE INTO intel_autopilot_snooze(" + SNOOZE_COLUMNS + ") VALUES(?,?,?,?,?,?,?,?,?,?,?,?,?,?,?)")) {
            ps.setString(1, s.fingerprint());
            ps.setString(2, s.action());
            ps.setString(3, s.target());
            ps.setString(4, s.diagnosisId());
            ps.setString(5, s.culprit());
            ps.setString(6, s.title());
            ps.setString(7, s.journalId());
            ps.setLong(8, s.rejectedAt());
            ps.setString(9, s.rejectedBy());
            ps.setLong(10, s.untilAt());
            ps.setString(11, s.choice());
            ps.setInt(12, s.occurrences());
            ps.setInt(13, s.severityRank());
            ps.setString(14, s.culpritVersion());
            ps.setLong(15, s.releasedAt());
            ps.executeUpdate();
        } catch (SQLException ex) {
            throw new IllegalStateException("Autopilot snooze write failed: " + ex.getMessage(), ex);
        }
    }

    /** Snoozes that still hold right now (not released, time not over, evidence not materially worse). */
    public List<AutopilotModels.SnoozeInfo> snoozes() {
        long now = platform.clock().millis();
        List<AutopilotModels.SnoozeInfo> out = new ArrayList<>();
        try (Connection connection = platform.db().open(); Statement statement = connection.createStatement();
                ResultSet rs = statement.executeQuery("SELECT " + SNOOZE_COLUMNS
                        + " FROM intel_autopilot_snooze WHERE released_at=0 ORDER BY rejected_at DESC LIMIT 100")) {
            while (rs.next()) {
                Snooze s = readSnooze(rs);
                String why = snoozeBlock(s, findingFor(s.fingerprint()), now);
                if (why == null) continue;
                out.add(new AutopilotModels.SnoozeInfo(s.diagnosisId(), s.title(), s.culprit(), s.action(), s.target(),
                        s.rejectedAt(), s.rejectedBy(), s.untilAt(), s.choice(), true, why));
            }
        } catch (SQLException ex) {
            return List.of();
        }
        return List.copyOf(out);
    }

    /** "Propose again now": lifts every snooze of a finding; the next evaluation may queue its actions again. */
    public synchronized ActionResult unsnooze(String diagnosisId, String actor) {
        long now = platform.clock().millis();
        int released;
        try (Connection connection = platform.db().open(); PreparedStatement ps = connection.prepareStatement(
                "UPDATE intel_autopilot_snooze SET released_at=? WHERE diagnosis_id=? AND released_at=0")) {
            ps.setLong(1, now);
            ps.setString(2, diagnosisId == null ? "" : diagnosisId);
            released = ps.executeUpdate();
        } catch (SQLException ex) {
            return new ActionResult(false, "The snooze could not be lifted: " + clean(ex.getMessage(), 200), null);
        }
        if (released == 0) return new ActionResult(false, "Nothing is snoozed for that finding.", null);
        platform.notifier().audit(clean(actor, 64), "autopilot_unsnooze", "diagnosis=" + clean(diagnosisId, 40));
        return new ActionResult(true, "Snooze lifted. Autopilot will propose this again on its next check.", null);
    }

    /** Apply a suggested action immediately on a human's say-so (any mode except OFF). */
    public synchronized ActionResult apply(String diagnosisId, ActionType type, String actor) {
        Settings settings = settings();
        if (settings.mode() == Mode.OFF) return new ActionResult(false, "Autopilot is off.", null);
        Evaluation evaluation = last;
        Diagnosis diagnosis = null;
        if (evaluation != null) {
            for (Diagnosis candidate : evaluation.analysis().diagnoses()) if (candidate.id().equals(diagnosisId)) diagnosis = candidate;
        }
        if (diagnosis == null) {
            for (Diagnosis candidate : diagnose().diagnoses()) if (candidate.id().equals(diagnosisId)) diagnosis = candidate;
        }
        if (diagnosis == null) return new ActionResult(false, "The finding is no longer present.", null);
        RecommendedAction action = null;
        for (RecommendedAction candidate : diagnosis.recommendedActions()) if (candidate.type() == type) action = candidate;
        if (action == null) return new ActionResult(false, "That action is not recommended for this finding.", null);
        PolicyDecision gate = decide(new Settings(Mode.APPROVE, 50, 50, 1, settings.allowRestart(), settings.quietHours()),
                diagnosis, action, PolicyState.clear());
        if (gate.outcome() == PolicyOutcome.BLOCKED) return new ActionResult(false, gate.reason(), null);
        long now = platform.clock().millis();
        Row row = newRow(diagnosis, action, settings.mode(), clean(actor, 64), now);
        row.decidedBy = clean(actor, 64);
        row.result = RESULT_RUNNING;
        insert(row);
        ActionResult result = run(row, clean(actor, 64), false, settings, diagnosis, new ArrayList<>());
        refreshShown();
        return result;
    }

    /** Undo an executed action (restore quarantine / restore snapshot). Authorisation is the caller's job. */
    public synchronized ActionResult undo(String journalId, String actor) {
        Optional<Row> found = find(journalId);
        if (found.isEmpty()) return new ActionResult(false, "Journal entry not found.", null);
        Row row = found.get();
        List<AutopilotEvent> events = new ArrayList<>();
        ActionResult result = undoRow(row, clean(actor, 64), events);
        refreshShown();
        return result;
    }

    private ActionResult undoRow(Row row, String actor, List<AutopilotEvent> events) {
        if (row.undoneAt > 0L) return new ActionResult(false, "This action was already undone.", row.entry());
        if (row.undoToken.isBlank()) return new ActionResult(false, "This action cannot be undone.", row.entry());
        if (row.executedAt <= 0L) return new ActionResult(false, "This action never ran.", row.entry());
        String[] token = row.undoToken.split(":", 2);
        ActionOutcome outcome;
        if (token.length == 2 && "quarantine".equals(token[0])) {
            outcome = platform.backend().restoreQuarantine(token[1], actor);
        } else if (token.length == 2 && "snapshot".equals(token[0])) {
            outcome = platform.backend().restoreSnapshot(token[1], actor);
        } else {
            return new ActionResult(false, "Unknown undo token.", row.entry());
        }
        long now = platform.clock().millis();
        if (!outcome.ok()) {
            return new ActionResult(false, "Undo failed: " + clean(outcome.message(), 300), row.entry());
        }
        removedThisRun.remove(row.target.toLowerCase(Locale.ROOT));
        row.result = AutopilotModels.RESULT_UNDONE;
        row.undoneAt = now;
        row.undoneBy = actor;
        row.detail = clean(row.detail + " | Undone by " + actor + ": " + outcome.message(), 500);
        update(row);
        cancelFollowUpRestarts(row, "The action was undone, so the restart is no longer needed.");
        platform.notifier().audit(actor, "autopilot_undo", row.title + " | " + row.action + " | journal=" + row.id);
        fire(events, emit(EventKind.UNDO, "info", "Autopilot action undone", row.title + " - undone by " + actor + ".",
                row.diagnosisId, row.id, row.fingerprint, now));
        return new ActionResult(true, "Undone: " + clean(outcome.message(), 300), row.entry());
    }

    /** A restart queued to apply an action makes no sense once that action was undone. */
    private void cancelFollowUpRestarts(Row source, String reason) {
        for (Row row : rows("WHERE result='QUEUED' AND action='RESTART_SERVER'")) {
            if (!source.fingerprint.equals(row.fingerprint)) continue;
            row.result = AutopilotModels.RESULT_CANCELLED;
            row.detail = clean(reason, 300);
            update(row);
        }
    }

    /** Global kill switch: cancels every queued action. Called when the mode changes to OFF; evaluate() also enforces it. */
    public synchronized int cancelQueued(String reason) {
        int cancelled = cancelQueuedInternal(reason, new ArrayList<>());
        // the shown findings must not keep waiting for approvals that were just cancelled
        if (cancelled > 0) refreshShown();
        return cancelled;
    }

    /** Re-applies the journal status to the findings of the last evaluation (after approve, reject, undo, cancel). */
    private void refreshShown() {
        Evaluation previous = last;
        if (previous == null || previous.analysis().diagnoses().isEmpty()) return;
        Analysis shown = previous.analysis();
        last = new Evaluation(previous.at(), previous.mode(), previous.skipped(), previous.skipReason(),
                new Analysis(overlay(shown.diagnoses()), shown.incidents(), shown.linesScanned(), shown.noiseLines(),
                        shown.unclassifiedErrors(), shown.serverStarts(), shown.analyzedAt()),
                previous.decisions(), previous.changes(), previous.events());
    }

    private int cancelQueuedInternal(String reason, List<JournalEntry> changes) {
        int cancelled = 0;
        for (Row row : rows("WHERE result IN ('QUEUED','RUNNING')")) {
            row.result = AutopilotModels.RESULT_CANCELLED;
            row.detail = clean(reason, 300);
            update(row);
            changes.add(row.entry());
            cancelled++;
        }
        return cancelled;
    }

    private void failInterrupted(long now, List<JournalEntry> changes) {
        for (Row row : rows("WHERE result='RUNNING' AND updated_at<" + (now - 600_000L))) {
            row.result = AutopilotModels.RESULT_FAILED;
            row.detail = "Interrupted before it finished.";
            update(row);
            changes.add(row.entry());
        }
    }

    private void expireQueue(Analysis analysis, long now, List<JournalEntry> changes) {
        for (Row row : rows("WHERE result='QUEUED'")) {
            boolean custom = row.fingerprint.startsWith("custom:");
            boolean present = custom || analysis.diagnoses().stream().anyMatch(d -> d.fingerprint().equals(row.fingerprint));
            boolean restartFollowUp = ActionType.RESTART_SERVER.name().equals(row.action);
            String reason = null;
            if (custom && !(restartFollowUp && row.title.startsWith("Restart to apply:"))) {
                AutopilotRules.Rule owner = rule(row.fingerprint.substring("custom:".length())).orElse(null);
                if (owner == null) reason = "The custom rule was deleted.";
                else if (!owner.enabled()) reason = "The custom rule was switched off.";
            }
            if (reason != null) {
                // decided above
            } else if (now - row.createdAt > QUEUE_EXPIRY_MILLIS) reason = "Expired after 24 hours without a decision.";
            else if (restartFollowUp && !platform.runtime().bootId().equals(row.bootId)) reason = "The server already restarted.";
            else if (!present && !restartFollowUp) reason = "The finding is no longer present.";
            if (reason != null) {
                row.result = AutopilotModels.RESULT_CANCELLED;
                row.detail = reason;
                update(row);
                changes.add(row.entry());
            }
        }
    }

    private Diagnosis currentDiagnosis(Row row) {
        Diagnosis custom = customFindings.get(row.fingerprint);
        if (custom != null) return custom;
        Evaluation evaluation = last;
        if (evaluation != null) {
            for (Diagnosis candidate : evaluation.analysis().diagnoses()) {
                if (candidate.fingerprint().equals(row.fingerprint)) return candidate;
            }
        }
        return diagnosisOrSynthetic(row, null);
    }

    // Verification

    private void verifyPending(Analysis analysis, Settings settings, long now, List<JournalEntry> changes, List<AutopilotEvent> events) {
        String boot = platform.runtime().bootId();
        long bootStarted = platform.runtime().bootStartedAt();
        for (Row row : rows("WHERE result='PENDING_VERIFY'")) {
            ActionType type = ActionType.parse(row.action);
            if (type == null) continue;
            boolean due = type.needsRestart()
                    ? !boot.equals(row.bootId) && now - bootStarted >= SETTLE_MILLIS
                    : now - row.executedAt >= RETENTION_VERIFY_MILLIS;
            if (!due) {
                if (now - row.executedAt > UNVERIFIED_AFTER_MILLIS) {
                    row.result = AutopilotModels.RESULT_UNVERIFIED;
                    row.verification = AutopilotModels.RESULT_UNVERIFIED;
                    row.verifiedAt = now;
                    row.detail = clean(row.detail + " | Not verified: the server was not restarted within 48 hours.", 500);
                    update(row);
                    changes.add(row.entry());
                }
                continue;
            }
            long threshold = type.needsRestart() ? Math.max(row.executedAt, bootStarted - 5_000L) : row.executedAt;
            boolean recurred = false;
            if (row.fingerprint.startsWith("custom:")) {
                Boolean customResult = customRecurred(row.fingerprint, threshold, analysis, now);
                if (customResult == null) {
                    row.result = AutopilotModels.RESULT_UNVERIFIED;
                    row.verification = AutopilotModels.RESULT_UNVERIFIED;
                    row.verifiedAt = now;
                    row.detail = clean(row.detail + " | Not verified: this custom rule cannot tell whether the problem is gone.", 500);
                    update(row);
                    changes.add(row.entry());
                    continue;
                }
                recurred = customResult;
            } else {
                for (Diagnosis candidate : analysis.diagnoses()) {
                    if (candidate.fingerprint().equals(row.fingerprint) && candidate.lastSeen() >= threshold) recurred = true;
                }
            }
            row.verifiedAt = now;
            if (!recurred) {
                row.result = AutopilotModels.RESULT_RESOLVED;
                row.verification = AutopilotModels.RESULT_RESOLVED;
                update(row);
                fire(events, emit(EventKind.VERIFIED, "info", "Autopilot verified a fix", row.title
                        + " - the finding did not recur after " + row.action + ".", row.diagnosisId, row.id, row.fingerprint, now));
            } else {
                row.verification = AutopilotModels.RESULT_STILL_FAILING;
                row.result = AutopilotModels.RESULT_STILL_FAILING;
                row.detail = clean(row.detail + " | Verification: the same finding recurred.", 500);
                update(row);
                boolean autoUndone = false;
                if (ACTOR.equals(row.actor) && !row.undoToken.isBlank()) {
                    ActionResult undone = undoRow(row, ACTOR, events);
                    autoUndone = undone.ok();
                    if (autoUndone) {
                        row.verification = AutopilotModels.RESULT_STILL_FAILING;
                        row.detail = clean(row.detail + " | Auto-undone because the problem persisted.", 500);
                        update(row);
                    }
                }
                fire(events, emit(EventKind.ESCALATION, "critical", "Autopilot fix did not work",
                        row.title + " - the finding recurred after " + row.action + "."
                                + (autoUndone ? " The change was undone automatically." : "")
                                + " A human needs to look at this.", row.diagnosisId, row.id, row.fingerprint, now));
            }
            changes.add(row.entry());
        }
    }

    // Presence: status, journal, overlay

    public Status status() {
        Settings settings = settings();
        Evaluation evaluation = last;
        Analysis analysis = evaluation == null ? Analysis.empty(platform.clock().millis()) : evaluation.analysis();
        Diagnosis top = null;
        int open = 0;
        for (Diagnosis diagnosis : analysis.diagnoses()) {
            if (isIssue(diagnosis)) {
                open++;
                if (top == null) top = diagnosis;
            }
        }
        int pending = rows("WHERE result='QUEUED'").size();
        // the card shows the last action that changed something (it carries the undo); a notification that ran right
        // after it must not hide it
        List<Row> executed = rows("WHERE executed_at>0 AND action NOT IN ('NOTIFY','CAPTURE_SNAPSHOT') ORDER BY executed_at DESC LIMIT 1");
        if (executed.isEmpty()) executed = rows("WHERE executed_at>0 ORDER BY executed_at DESC LIMIT 1");
        long since = platform.clock().millis() - TimeUnit.HOURS.toMillis(24);
        int auto = (int) rows("WHERE actor='" + ACTOR + "' AND action NOT IN ('NOTIFY','CAPTURE_SNAPSHOT') AND executed_at>" + since).size();
        String headline;
        if (settings.mode() == Mode.OFF) headline = "Autopilot is off";
        else if (top == null) headline = "Watching · no issues";
        else headline = "Issue detected: " + (top.culprit().name().isBlank() ? top.title() : top.culprit().name())
                + " (" + top.confidence() + "% sure)";
        boolean paused = platform.runtime().busy();
        String pausedReason = evaluation != null && evaluation.skipped() ? evaluation.skipReason() : "";
        return new Status(settings.mode(), headline, top, open, pending, executed.isEmpty() ? null : executed.get(0).entry(),
                evaluation == null ? 0L : evaluation.at(), settings, auto, paused, pausedReason);
    }

    /** A diagnosis worth showing as an open issue: critical, or at least moderately certain. */
    public static boolean isIssue(Diagnosis diagnosis) {
        return "critical".equals(diagnosis.severity()) || diagnosis.confidence() >= 60;
    }

    public List<JournalEntry> journal(int limit) {
        List<JournalEntry> out = new ArrayList<>();
        for (Row row : rows("ORDER BY created_at DESC LIMIT " + Math.max(1, Math.min(500, limit)))) out.add(row.entry());
        return List.copyOf(out);
    }

    public List<JournalEntry> pending() {
        List<JournalEntry> out = new ArrayList<>();
        for (Row row : rows("WHERE result='QUEUED' ORDER BY created_at DESC")) out.add(row.entry());
        return List.copyOf(out);
    }

    public Optional<JournalEntry> entry(String id) {
        return find(id).map(Row::entry);
    }

    private List<Diagnosis> overlay(List<Diagnosis> diagnoses) {
        List<Diagnosis> out = new ArrayList<>();
        for (Diagnosis diagnosis : diagnoses) {
            String status = "OPEN";
            for (Row row : rows("WHERE fingerprint='" + diagnosis.fingerprint().replace("'", "''") + "'")) {
                if (AutopilotModels.RESULT_QUEUED.equals(row.result)) status = "AWAITING_APPROVAL";
                else if (AutopilotModels.RESULT_PENDING_VERIFY.equals(row.result) && !"AWAITING_APPROVAL".equals(status)) status = "MITIGATING";
                else if (AutopilotModels.RESULT_STILL_FAILING.equals(row.verification) && "OPEN".equals(status)) status = "ESCALATED";
            }
            out.add(diagnosis.withStatus(status));
        }
        return List.copyOf(out);
    }

    // Notifications (rate limited)

    private void announce(Diagnosis diagnosis, Settings settings, long now, List<AutopilotEvent> events) {
        if (!(diagnosis.severity().equals("critical") || diagnosis.confidence() >= 60)) return;
        if (!shouldNotify(diagnosis, now, settings)) return;
        markNotified(diagnosis, now);
        String culprit = diagnosis.culprit().name().isBlank() ? "" : " Culprit: " + diagnosis.culprit().name() + " ("
                + diagnosis.confidence() + "% sure).";
        fire(events, emit(EventKind.DIAGNOSIS, diagnosis.severity(), diagnosis.title(),
                diagnosis.summary() + culprit, diagnosis.id(), "", diagnosis.fingerprint(), now));
    }

    private boolean shouldNotify(Diagnosis diagnosis, long now, Settings settings) {
        String value = state("notified:" + diagnosis.fingerprint());
        if (value == null) return true;
        String[] parts = value.split("\\|", -1);
        long at = parts.length > 0 ? parseLong(parts[0]) : 0L;
        int confidence = parts.length > 1 ? parseInt(parts[1], 0) : 0;
        int occurrences = parts.length > 2 ? parseInt(parts[2], 0) : 0;
        if (now - at < TimeUnit.MINUTES.toMillis(settings.cooldownMinutes())) return false;
        return Math.abs(diagnosis.confidence() - confidence) >= 10 || diagnosis.occurrences() >= Math.max(2, occurrences * 2);
    }

    private void markNotified(Diagnosis diagnosis, long now) {
        putState("notified:" + diagnosis.fingerprint(), now + "|" + diagnosis.confidence() + "|" + diagnosis.occurrences(), now);
    }

    private String notifyText(Row row, Diagnosis diagnosis) {
        if (diagnosis == null) return row.title;
        String culprit = diagnosis.culprit().name().isBlank() ? "" : " Culprit: " + diagnosis.culprit().name() + " ("
                + diagnosis.confidence() + "% sure).";
        return diagnosis.summary() + culprit;
    }

    private AutopilotEvent emit(EventKind kind, String severity, String title, String message, String diagnosisId,
            String journalId, String fingerprint, long now) {
        return new AutopilotEvent(kind, severity, clean(title, 200), clean(message, 800), diagnosisId, journalId, fingerprint, now);
    }

    private void fire(List<AutopilotEvent> events, AutopilotEvent event) {
        events.add(event);
        publish(event);
    }

    private void publish(AutopilotEvent event) {
        try {
            platform.notifier().notify(event);
        } catch (RuntimeException ignored) {
            // notification failures never affect the engine
        }
    }

    // Seen-fingerprint bookkeeping ("repeated across restarts")

    private void recordSeen(Analysis analysis, long now) {
        String boot = platform.runtime().bootId();
        for (Diagnosis diagnosis : analysis.diagnoses()) {
            String key = "seen:" + diagnosis.fingerprint();
            String value = state(key);
            if (value == null) {
                putState(key, "1|" + boot + "|" + now, now);
                continue;
            }
            String[] parts = value.split("\\|", -1);
            if (parts.length > 1 && !parts[1].equals(boot)) {
                putState(key, (parseInt(parts[0], 1) + 1) + "|" + boot + "|" + (parts.length > 2 ? parts[2] : now), now);
            }
        }
    }

    // Persistence

    private static final class Row {
        String id = "";
        long createdAt;
        long updatedAt;
        String diagnosisId = "";
        String fingerprint = "";
        String culprit = "";
        String title = "";
        String action = "";
        String target = "";
        String mode = "";
        String actor = "";
        int confidence;
        String result = "";
        String detail = "";
        String undoToken = "";
        String snapshotId = "";
        String bootId = "";
        long executedAt;
        long verifiedAt;
        String verification = "";
        long undoneAt;
        String undoneBy = "";
        String decidedBy = "";
        String approvalId = "";
        // statistics (not part of the journal table): the finding's type and who started the action
        String ruleId = "";
        String category = "";
        String culpritKind = "";
        String origin = "";

        JournalEntry entry() {
            return new JournalEntry(id, createdAt, updatedAt, diagnosisId, fingerprint, culprit, title, action, target, mode,
                    actor, confidence, result, detail, undoToken, snapshotId, bootId, executedAt, verifiedAt, verification,
                    undoneAt, undoneBy, decidedBy, approvalId);
        }
    }

    private Row newRow(Diagnosis diagnosis, RecommendedAction action, Mode mode, String actor, long now) {
        Row row = new Row();
        row.id = UUID.randomUUID().toString();
        row.createdAt = now;
        row.updatedAt = now;
        row.diagnosisId = diagnosis.id();
        row.fingerprint = diagnosis.fingerprint();
        row.culprit = diagnosis.culprit().key();
        row.title = clean(diagnosis.title(), 200);
        row.action = action.type().name();
        row.target = action.target() == null ? "" : action.target();
        row.mode = mode.name();
        row.actor = actor;
        row.confidence = diagnosis.confidence();
        row.bootId = platform.runtime().bootId();
        row.ruleId = diagnosis.ruleId();
        row.category = diagnosis.category();
        row.culpritKind = diagnosis.culprit().kind();
        row.origin = ACTOR.equals(actor) ? AutopilotStats.ORIGIN_AUTO : AutopilotStats.ORIGIN_MANUAL;
        return row;
    }

    private void insert(Row row) {
        try (Connection connection = platform.db().open(); PreparedStatement ps = connection.prepareStatement(
                "INSERT INTO intel_autopilot_journal(" + COLUMNS + ") VALUES(?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?)")) {
            bind(ps, row, false);
            ps.executeUpdate();
        } catch (SQLException ex) {
            throw new IllegalStateException("Autopilot journal write failed: " + ex.getMessage(), ex);
        }
        outcomeInsert(row);
    }

    private void update(Row row) {
        row.updatedAt = platform.clock().millis();
        try (Connection connection = platform.db().open(); PreparedStatement ps = connection.prepareStatement(
                "UPDATE intel_autopilot_journal SET created_at=?,updated_at=?,diagnosis_id=?,fingerprint=?,culprit=?,title=?,"
                        + "action=?,target=?,mode=?,actor=?,confidence=?,result=?,detail=?,undo_token=?,snapshot_id=?,boot_id=?,"
                        + "executed_at=?,verified_at=?,verification=?,undone_at=?,undone_by=?,decided_by=?,approval_id=? WHERE id=?")) {
            bind(ps, row, true);
            ps.executeUpdate();
        } catch (SQLException ex) {
            throw new IllegalStateException("Autopilot journal update failed: " + ex.getMessage(), ex);
        }
        outcomeSync(row);
    }

    // Statistics bookkeeping (A1). Failures here never affect the journal or the action.

    private void outcomeInsert(Row row) {
        try (Connection connection = platform.db().open(); PreparedStatement ps = connection.prepareStatement(
                "INSERT OR IGNORE INTO intel_autopilot_outcome(journal_id,rule_id,category,culprit_kind,action,confidence,created_at,"
                        + "origin,result,executed_at,verification,undone_at,undone_by_human,updated_at) VALUES(?,?,?,?,?,?,?,?,?,?,?,?,?,?)")) {
            ps.setString(1, row.id);
            ps.setString(2, row.ruleId);
            ps.setString(3, row.category);
            ps.setString(4, row.culpritKind);
            ps.setString(5, row.action);
            ps.setInt(6, row.confidence);
            ps.setLong(7, row.createdAt);
            ps.setString(8, row.origin.isBlank() ? AutopilotStats.ORIGIN_PROPOSED : row.origin);
            ps.setString(9, row.result);
            ps.setLong(10, row.executedAt);
            ps.setString(11, row.verification);
            ps.setLong(12, row.undoneAt);
            ps.setInt(13, humanUndo(row) ? 1 : 0);
            ps.setLong(14, row.updatedAt);
            ps.executeUpdate();
        } catch (SQLException ignored) {
            // statistics only
        }
    }

    private void outcomeSync(Row row) {
        try (Connection connection = platform.db().open(); PreparedStatement ps = connection.prepareStatement(
                "UPDATE intel_autopilot_outcome SET confidence=?,origin=CASE WHEN ?<>'' THEN ? ELSE origin END,result=?,executed_at=?,"
                        + "verification=?,undone_at=?,undone_by_human=?,updated_at=? WHERE journal_id=?")) {
            ps.setInt(1, row.confidence);
            ps.setString(2, row.origin);
            ps.setString(3, row.origin);
            ps.setString(4, row.result);
            ps.setLong(5, row.executedAt);
            ps.setString(6, row.verification);
            ps.setLong(7, row.undoneAt);
            ps.setInt(8, humanUndo(row) ? 1 : 0);
            ps.setLong(9, row.updatedAt);
            ps.setString(10, row.id);
            ps.executeUpdate();
        } catch (SQLException ignored) {
            // statistics only
        }
    }

    private static boolean humanUndo(Row row) {
        return row.undoneAt > 0L && row.undoneBy != null && !row.undoneBy.isBlank() && !ACTOR.equals(row.undoneBy);
    }

    private void bind(PreparedStatement ps, Row row, boolean forUpdate) throws SQLException {
        int i = 1;
        if (!forUpdate) ps.setString(i++, row.id);
        ps.setLong(i++, row.createdAt);
        ps.setLong(i++, row.updatedAt);
        ps.setString(i++, row.diagnosisId);
        ps.setString(i++, row.fingerprint);
        ps.setString(i++, row.culprit);
        ps.setString(i++, row.title);
        ps.setString(i++, row.action);
        ps.setString(i++, row.target);
        ps.setString(i++, row.mode);
        ps.setString(i++, row.actor);
        ps.setInt(i++, row.confidence);
        ps.setString(i++, row.result);
        ps.setString(i++, row.detail);
        ps.setString(i++, row.undoToken);
        ps.setString(i++, row.snapshotId);
        ps.setString(i++, row.bootId);
        ps.setLong(i++, row.executedAt);
        ps.setLong(i++, row.verifiedAt);
        ps.setString(i++, row.verification);
        ps.setLong(i++, row.undoneAt);
        ps.setString(i++, row.undoneBy);
        ps.setString(i++, row.decidedBy);
        ps.setString(i++, row.approvalId);
        if (forUpdate) ps.setString(i, row.id);
    }

    /** {@code clause} is internal SQL built from constants and escaped fingerprints only. */
    private List<Row> rows(String clause) {
        List<Row> out = new ArrayList<>();
        try (Connection connection = platform.db().open(); Statement statement = connection.createStatement();
                ResultSet rs = statement.executeQuery("SELECT " + COLUMNS + " FROM intel_autopilot_journal " + clause)) {
            while (rs.next()) {
                Row row = new Row();
                row.id = rs.getString(1);
                row.createdAt = rs.getLong(2);
                row.updatedAt = rs.getLong(3);
                row.diagnosisId = rs.getString(4);
                row.fingerprint = rs.getString(5);
                row.culprit = rs.getString(6);
                row.title = rs.getString(7);
                row.action = rs.getString(8);
                row.target = rs.getString(9);
                row.mode = rs.getString(10);
                row.actor = rs.getString(11);
                row.confidence = rs.getInt(12);
                row.result = rs.getString(13);
                row.detail = rs.getString(14);
                row.undoToken = rs.getString(15);
                row.snapshotId = rs.getString(16);
                row.bootId = rs.getString(17);
                row.executedAt = rs.getLong(18);
                row.verifiedAt = rs.getLong(19);
                row.verification = rs.getString(20);
                row.undoneAt = rs.getLong(21);
                row.undoneBy = rs.getString(22);
                row.decidedBy = rs.getString(23);
                row.approvalId = rs.getString(24);
                out.add(row);
            }
        } catch (SQLException ex) {
            return List.of();
        }
        return out;
    }

    private Optional<Row> find(String id) {
        try (Connection connection = platform.db().open(); PreparedStatement ps = connection.prepareStatement(
                "SELECT id FROM intel_autopilot_journal WHERE id=?")) {
            ps.setString(1, id == null ? "" : id);
            try (ResultSet rs = ps.executeQuery()) {
                if (!rs.next()) return Optional.empty();
            }
        } catch (SQLException ex) {
            return Optional.empty();
        }
        List<Row> rows = rows("WHERE id='" + id.replaceAll("[^A-Za-z0-9-]", "") + "'");
        return rows.isEmpty() ? Optional.empty() : Optional.of(rows.get(0));
    }

    private String state(String key) {
        try (Connection connection = platform.db().open(); PreparedStatement ps = connection.prepareStatement(
                "SELECT value FROM intel_autopilot_state WHERE key=?")) {
            ps.setString(1, key);
            try (ResultSet rs = ps.executeQuery()) {
                return rs.next() ? rs.getString(1) : null;
            }
        } catch (SQLException ex) {
            return null;
        }
    }

    private void putState(String key, String value, long now) {
        try (Connection connection = platform.db().open(); PreparedStatement ps = connection.prepareStatement(
                "INSERT INTO intel_autopilot_state(key,value,updated_at) VALUES(?,?,?) "
                        + "ON CONFLICT(key) DO UPDATE SET value=excluded.value,updated_at=excluded.updated_at")) {
            ps.setString(1, key);
            ps.setString(2, value);
            ps.setLong(3, now);
            ps.executeUpdate();
        } catch (SQLException ignored) {
            // bookkeeping only
        }
    }

    // Custom rules (A2)

    public record RuleResult(boolean ok, String message, AutopilotRules.Rule rule) {
    }

    /** Result of the dry run: what the rule would match right now (nothing is fired, counted or changed). */
    public record RuleTest(boolean ok, String message, int linesRead, int entriesChecked, int matched, boolean wouldFire,
            boolean aborted, List<AutopilotRules.LogMatch> samples) {
    }

    private static final String RULE_COLUMNS = "id,seq,name,enabled,kind,pattern,pattern_mode,levels,plugin,min_occurrences,"
            + "window_minutes,diagnosis_type,diagnosis_min_confidence,metric,threshold,delivery,action,target,confidence,"
            + "silence_builtin,hits,last_fired_at,last_event_at,created_at,updated_at,created_by,updated_by";

    private final Object rulesLock = new Object();
    /** Consecutive checks a metric rule has been breached (memory only: a restart starts counting again). */
    private final Map<String, Integer> metricStreaks = new java.util.concurrent.ConcurrentHashMap<>();

    /** All custom rules in creation order. */
    public List<AutopilotRules.Rule> rules() {
        List<AutopilotRules.Rule> out = new ArrayList<>();
        try (Connection connection = platform.db().open(); Statement statement = connection.createStatement();
                ResultSet rs = statement.executeQuery("SELECT " + RULE_COLUMNS + " FROM intel_autopilot_rule ORDER BY seq,created_at")) {
            while (rs.next()) out.add(readRule(rs));
        } catch (SQLException ex) {
            return List.of();
        }
        return List.copyOf(out);
    }

    private static AutopilotRules.Rule readRule(ResultSet rs) throws SQLException {
        List<String> levels = new ArrayList<>();
        for (String level : rs.getString(8).split(",")) if (!level.isBlank()) levels.add(level.trim());
        return new AutopilotRules.Rule(rs.getString(1), rs.getString(3), rs.getInt(4) != 0,
                enumOr(AutopilotRules.Kind.class, rs.getString(5), AutopilotRules.Kind.LOG), rs.getString(6),
                enumOr(AutopilotRules.PatternMode.class, rs.getString(7), AutopilotRules.PatternMode.SUBSTRING), levels,
                rs.getString(9), rs.getInt(10), rs.getInt(11), rs.getString(12), rs.getInt(13),
                enumOr(AutopilotRules.Metric.class, rs.getString(14), AutopilotRules.Metric.TPS_BELOW), rs.getDouble(15),
                enumOr(AutopilotRules.Delivery.class, rs.getString(16), AutopilotRules.Delivery.NOTIFY),
                ActionType.parse(rs.getString(17)) == null ? ActionType.NOTIFY : ActionType.parse(rs.getString(17)),
                rs.getString(18), rs.getInt(19), rs.getInt(20) != 0, rs.getLong(21), rs.getLong(22), rs.getLong(23),
                rs.getLong(24), rs.getLong(25), rs.getString(26), rs.getString(27));
    }

    private static <E extends Enum<E>> E enumOr(Class<E> type, String value, E fallback) {
        try {
            return Enum.valueOf(type, value);
        } catch (RuntimeException ex) {
            return fallback;
        }
    }

    public Optional<AutopilotRules.Rule> rule(String id) {
        for (AutopilotRules.Rule rule : rules()) if (rule.id().equals(id)) return Optional.of(rule);
        return Optional.empty();
    }

    private static final String NOT_MAIN_ADMIN = "Only the main admin can create or change a rule that does more than notify.";

    /**
     * Creates ({@code id} empty) or updates a rule. Validation is strict and all-or-nothing. A rule that does more than
     * notify (propose or run an action), and any change to such a rule, needs the main admin; the audit log gets a line
     * for every change.
     */
    public RuleResult saveRule(Map<String, String> fields, String actor, boolean mainAdmin) {
        AutopilotRules.Parsed parsed = AutopilotRules.parse(fields);
        if (!parsed.ok()) return new RuleResult(false, String.join(" ", parsed.errors().subList(0, Math.min(3, parsed.errors().size()))), null);
        AutopilotRules.Rule input = parsed.rule();
        long now = platform.clock().millis();
        String who = clean(actor, 64);
        synchronized (rulesLock) {
            List<AutopilotRules.Rule> all = rules();
            AutopilotRules.Rule existing = null;
            if (!input.id().isEmpty()) {
                for (AutopilotRules.Rule rule : all) if (rule.id().equals(input.id())) existing = rule;
                if (existing == null) return new RuleResult(false, "That rule no longer exists.", null);
            }
            if (!mainAdmin && (input.powerful() || (existing != null && existing.powerful()))) {
                return new RuleResult(false, NOT_MAIN_ADMIN, null);
            }
            for (AutopilotRules.Rule rule : all) {
                if (rule.name().equalsIgnoreCase(input.name()) && (existing == null || !rule.id().equals(existing.id()))) {
                    return new RuleResult(false, "Another rule already uses this name.", null);
                }
            }
            if (existing == null && all.size() >= AutopilotRules.MAX_RULES) {
                return new RuleResult(false, "At most " + AutopilotRules.MAX_RULES + " custom rules are allowed. Delete one first.", null);
            }
            AutopilotRules.Rule saved;
            try (Connection connection = platform.db().open()) {
                if (existing == null) {
                    String id = UUID.randomUUID().toString().replace("-", "").substring(0, 12);
                    saved = withMeta(input.withId(id), 0L, 0L, 0L, now, now, who, who);
                    int seq = all.isEmpty() ? 1 : all.size() + 1;
                    try (PreparedStatement ps = connection.prepareStatement("INSERT INTO intel_autopilot_rule(" + RULE_COLUMNS
                            + ") VALUES(?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?)")) {
                        bindRule(ps, saved, seq);
                        ps.executeUpdate();
                    }
                } else {
                    saved = withMeta(input.withId(existing.id()), existing.hits(), existing.lastFiredAt(), existing.lastEventAt(),
                            existing.createdAt(), now, existing.createdBy(), who);
                    try (PreparedStatement ps = connection.prepareStatement("UPDATE intel_autopilot_rule SET name=?,enabled=?,kind=?,"
                            + "pattern=?,pattern_mode=?,levels=?,plugin=?,min_occurrences=?,window_minutes=?,diagnosis_type=?,"
                            + "diagnosis_min_confidence=?,metric=?,threshold=?,delivery=?,action=?,target=?,confidence=?,"
                            + "silence_builtin=?,updated_at=?,updated_by=? WHERE id=?")) {
                        int i = 1;
                        ps.setString(i++, saved.name());
                        ps.setInt(i++, saved.enabled() ? 1 : 0);
                        ps.setString(i++, saved.kind().name());
                        ps.setString(i++, saved.pattern());
                        ps.setString(i++, saved.patternMode().name());
                        ps.setString(i++, String.join(",", saved.levels()));
                        ps.setString(i++, saved.plugin());
                        ps.setInt(i++, saved.minOccurrences());
                        ps.setInt(i++, saved.windowMinutes());
                        ps.setString(i++, saved.diagnosisType());
                        ps.setInt(i++, saved.diagnosisMinConfidence());
                        ps.setString(i++, saved.metric().name());
                        ps.setDouble(i++, saved.threshold());
                        ps.setString(i++, saved.delivery().name());
                        ps.setString(i++, saved.action().name());
                        ps.setString(i++, saved.target());
                        ps.setInt(i++, saved.confidence());
                        ps.setInt(i++, saved.silenceBuiltin() ? 1 : 0);
                        ps.setLong(i++, saved.updatedAt());
                        ps.setString(i++, saved.updatedBy());
                        ps.setString(i, saved.id());
                        ps.executeUpdate();
                    }
                    metricStreaks.remove(saved.id());
                }
            } catch (SQLException ex) {
                return new RuleResult(false, "The rule could not be saved: " + clean(ex.getMessage(), 160), null);
            }
            platform.notifier().audit(who, existing == null ? "autopilot_rule_create" : "autopilot_rule_update",
                    AutopilotRules.describe(saved) + " | rule=" + saved.id());
            return new RuleResult(true, existing == null ? "Rule created." : "Rule saved.", saved);
        }
    }

    private static AutopilotRules.Rule withMeta(AutopilotRules.Rule r, long hits, long lastFired, long lastEvent, long created,
            long updated, String createdBy, String updatedBy) {
        return new AutopilotRules.Rule(r.id(), r.name(), r.enabled(), r.kind(), r.pattern(), r.patternMode(), r.levels(),
                r.plugin(), r.minOccurrences(), r.windowMinutes(), r.diagnosisType(), r.diagnosisMinConfidence(), r.metric(),
                r.threshold(), r.delivery(), r.action(), r.target(), r.confidence(), r.silenceBuiltin(), hits, lastFired,
                lastEvent, created, updated, createdBy, updatedBy);
    }

    private static void bindRule(PreparedStatement ps, AutopilotRules.Rule r, int seq) throws SQLException {
        int i = 1;
        ps.setString(i++, r.id());
        ps.setInt(i++, seq);
        ps.setString(i++, r.name());
        ps.setInt(i++, r.enabled() ? 1 : 0);
        ps.setString(i++, r.kind().name());
        ps.setString(i++, r.pattern());
        ps.setString(i++, r.patternMode().name());
        ps.setString(i++, String.join(",", r.levels()));
        ps.setString(i++, r.plugin());
        ps.setInt(i++, r.minOccurrences());
        ps.setInt(i++, r.windowMinutes());
        ps.setString(i++, r.diagnosisType());
        ps.setInt(i++, r.diagnosisMinConfidence());
        ps.setString(i++, r.metric().name());
        ps.setDouble(i++, r.threshold());
        ps.setString(i++, r.delivery().name());
        ps.setString(i++, r.action().name());
        ps.setString(i++, r.target());
        ps.setInt(i++, r.confidence());
        ps.setInt(i++, r.silenceBuiltin() ? 1 : 0);
        ps.setLong(i++, r.hits());
        ps.setLong(i++, r.lastFiredAt());
        ps.setLong(i++, r.lastEventAt());
        ps.setLong(i++, r.createdAt());
        ps.setLong(i++, r.updatedAt());
        ps.setString(i++, r.createdBy());
        ps.setString(i, r.updatedBy());
    }

    /** Switches a rule on or off. Switching a rule that does more than notify ON needs the main admin; off is always allowed. */
    public RuleResult setRuleEnabled(String id, boolean enabled, String actor, boolean mainAdmin) {
        synchronized (rulesLock) {
            Optional<AutopilotRules.Rule> found = rule(id);
            if (found.isEmpty()) return new RuleResult(false, "That rule no longer exists.", null);
            AutopilotRules.Rule rule = found.get();
            if (enabled && rule.powerful() && !mainAdmin) return new RuleResult(false, NOT_MAIN_ADMIN, null);
            try (Connection connection = platform.db().open(); PreparedStatement ps = connection.prepareStatement(
                    "UPDATE intel_autopilot_rule SET enabled=?,updated_at=?,updated_by=? WHERE id=?")) {
                ps.setInt(1, enabled ? 1 : 0);
                ps.setLong(2, platform.clock().millis());
                ps.setString(3, clean(actor, 64));
                ps.setString(4, id);
                ps.executeUpdate();
            } catch (SQLException ex) {
                return new RuleResult(false, "The rule could not be changed: " + clean(ex.getMessage(), 160), null);
            }
            metricStreaks.remove(id);
            platform.notifier().audit(clean(actor, 64), enabled ? "autopilot_rule_enable" : "autopilot_rule_disable",
                    AutopilotRules.describe(rule.withEnabled(enabled)) + " | rule=" + id);
            return new RuleResult(true, enabled ? "Rule switched on." : "Rule switched off.", rule.withEnabled(enabled));
        }
    }

    /** Deletes a rule. Removing a rule only ever takes power away, so the intelligence write right is enough. */
    public RuleResult deleteRule(String id, String actor) {
        synchronized (rulesLock) {
            Optional<AutopilotRules.Rule> found = rule(id);
            if (found.isEmpty()) return new RuleResult(false, "That rule no longer exists.", null);
            try (Connection connection = platform.db().open(); PreparedStatement ps = connection.prepareStatement(
                    "DELETE FROM intel_autopilot_rule WHERE id=?")) {
                ps.setString(1, id);
                ps.executeUpdate();
            } catch (SQLException ex) {
                return new RuleResult(false, "The rule could not be deleted: " + clean(ex.getMessage(), 160), null);
            }
            metricStreaks.remove(id);
            customFindings.remove("custom:" + id);
            platform.notifier().audit(clean(actor, 64), "autopilot_rule_delete", AutopilotRules.describe(found.get()) + " | rule=" + id);
            return new RuleResult(true, "Rule deleted.", found.get());
        }
    }

    /**
     * Dry run: what would this rule match in the last {@code lines} log lines right now. Nothing is stored, fired or
     * counted. Invalid rules answer with the validation message.
     */
    public RuleTest testRule(Map<String, String> fields, int lines) {
        Map<String, String> copy = new LinkedHashMap<>(fields == null ? Map.of() : fields);
        if (copy.getOrDefault("name", "").isBlank()) copy.put("name", "Test");
        AutopilotRules.Parsed parsed = AutopilotRules.parse(copy);
        if (!parsed.ok()) {
            return new RuleTest(false, String.join(" ", parsed.errors().subList(0, Math.min(3, parsed.errors().size()))), 0, 0, 0, false, false, List.of());
        }
        AutopilotRules.Rule rule = parsed.rule();
        long now = platform.clock().millis();
        int wanted = Math.max(50, Math.min(LOG_WINDOW_LINES, lines <= 0 ? 500 : lines));
        switch (rule.kind()) {
            case LOG -> {
                List<String> read = platform.log().recentLines(wanted);
                List<AutopilotDiagnosis.LogEntry> entries = AutopilotDiagnosis.logEntries(read, now, zone, platform.log().lastModifiedMillis());
                AutopilotRules.LogResult result = AutopilotRules.matchLog(rule, entries, 0L, 20);
                boolean fire = result.matched() >= rule.minOccurrences();
                String text = result.aborted() ? "The pattern was stopped because it needs too much time to match. Make it simpler."
                        : result.matched() == 0 ? "No log entry matches in the last " + read.size() + " lines."
                        : result.matched() + (result.matched() == 1 ? " entry matches" : " entries match") + " in the last " + read.size()
                                + " lines" + (fire ? "; the rule would fire." : "; the rule needs at least " + rule.minOccurrences()
                                + " within " + rule.windowMinutes() + " minutes.");
                return new RuleTest(true, text, read.size(), result.scanned(), result.matched(), fire && !result.aborted(), result.aborted(),
                        result.samples());
            }
            case DIAGNOSIS -> {
                Optional<Diagnosis> hit = AutopilotRules.matchDiagnosis(rule, diagnose().diagnoses());
                return new RuleTest(true, hit.isPresent() ? "A matching finding exists right now: " + clean(hit.get().title(), 120)
                        + " (" + hit.get().confidence() + "% sure); the rule would fire."
                        : "No finding of type " + rule.diagnosisType() + " is open right now.", 0, 0, hit.isPresent() ? 1 : 0,
                        hit.isPresent(), false, List.of());
            }
            default -> {
                java.util.OptionalDouble tps = platform.runtime().tps();
                java.util.OptionalDouble memory = platform.runtime().memoryUsedPercent();
                boolean breached = AutopilotRules.metricBreached(rule, tps, memory);
                String value = rule.metric() == AutopilotRules.Metric.TPS_BELOW
                        ? (tps.isPresent() ? String.format(Locale.ROOT, "TPS is %.1f", tps.getAsDouble()) : "TPS is not available on this server")
                        : (memory.isPresent() ? String.format(Locale.ROOT, "Memory use is %.0f%%", memory.getAsDouble()) : "Memory use is not available");
                return new RuleTest(true, value + "; the limit is " + rule.threshold() + (breached
                        ? ", so it is breached now (the rule fires after " + rule.minOccurrences() + " checks in a row)."
                        : ", so it is not breached now."), 0, 0, breached ? 1 : 0, false, false, List.of());
            }
        }
    }

    private List<AutopilotRules.Rule> silencingRules() {
        List<AutopilotRules.Rule> out = new ArrayList<>();
        for (AutopilotRules.Rule rule : rules()) if (rule.enabled() && rule.silenceBuiltin()) out.add(rule);
        return out;
    }

    /** The synthetic finding a firing rule hands to the policy: same shape as a built-in finding, fingerprint {@code custom:<id>}. */
    private Diagnosis customFinding(AutopilotRules.Rule rule, int matched, String sample, long lastSeen, long now) {
        String fingerprint = "custom:" + rule.id();
        ActionType type = rule.effectiveAction();
        AutopilotModels.Culprit culprit;
        if (type == ActionType.QUARANTINE_ARTIFACT) {
            AutopilotModels.ArtifactInfo found = null;
            for (AutopilotModels.ArtifactInfo info : platform.artifacts().artifacts()) {
                if (info.fileName().equalsIgnoreCase(rule.target())) found = info;
            }
            culprit = found == null
                    ? new AutopilotModels.Culprit("ARTIFACT", rule.target().replaceFirst("(?i)\\.jar$", ""), rule.target(), "",
                            "Named by your custom rule, but not installed.", false)
                    : new AutopilotModels.Culprit("ARTIFACT", found.id().isBlank() ? found.stem() : found.id(), found.fileName(),
                            found.folder(), "Named by your custom rule.", true);
        } else {
            culprit = new AutopilotModels.Culprit("SYSTEM", "custom " + type.name().toLowerCase(Locale.ROOT).replace('_', ' '), "", "",
                    "Chosen by your custom rule.", false);
        }
        String text = switch (rule.kind()) {
            case LOG -> "Matched " + matched + (matched == 1 ? " time" : " times") + " in the last " + rule.windowMinutes() + " minutes."
                    + (sample.isBlank() ? "" : " Latest: " + clean(sample, 160));
            case DIAGNOSIS -> "Autopilot diagnosed " + rule.diagnosisType() + ".";
            default -> rule.metric() == AutopilotRules.Metric.TPS_BELOW
                    ? "TPS stayed below " + rule.threshold() + " for " + matched + " checks."
                    : "Memory use stayed above " + rule.threshold() + "% for " + matched + " checks.";
        };
        List<AutopilotModels.EvidenceLine> evidence = sample.isBlank() ? List.of()
                : List.of(new AutopilotModels.EvidenceLine(0, lastSeen, clean(sample, 240)));
        return new Diagnosis(AutopilotDiagnosis.diagnosisId(fingerprint), fingerprint, "CUSTOM_RULE", "CUSTOM", "warning",
                "Custom rule: " + rule.name(), text, culprit, rule.confidence(),
                List.of(new AutopilotModels.Factor("CUSTOM_RULE", "Matched your custom rule \"" + rule.name() + "\"", rule.confidence())),
                evidence, lastSeen, lastSeen, Math.max(1, matched),
                List.of(new RecommendedAction(type, rule.target(), "Custom rule \"" + rule.name() + "\"")), "OPEN", List.of(),
                List.of(), List.of(), 1);
    }

    /** One pass over the enabled rules; every action a rule asks for goes through the same policy as a built-in finding. */
    private void evaluateRules(Analysis analysis, Settings settings, long now, List<PolicyDecision> decisions,
            List<JournalEntry> changes, List<AutopilotEvent> events) {
        List<AutopilotRules.Rule> enabled = new ArrayList<>();
        for (AutopilotRules.Rule rule : rules()) if (rule.enabled()) enabled.add(rule);
        if (enabled.isEmpty()) return;
        List<AutopilotDiagnosis.LogEntry> entries = null;
        long cooldown = TimeUnit.MINUTES.toMillis(settings.cooldownMinutes());
        for (AutopilotRules.Rule rule : enabled) {
            int matched = 0;
            long newest = 0L;
            String sample = "";
            switch (rule.kind()) {
                case LOG -> {
                    if (entries == null) {
                        entries = AutopilotDiagnosis.logEntries(platform.log().recentLines(LOG_WINDOW_LINES), now, zone,
                                platform.log().lastModifiedMillis());
                    }
                    AutopilotRules.LogResult result = AutopilotRules.matchLog(rule, entries,
                            now - TimeUnit.MINUTES.toMillis(rule.windowMinutes()), 1);
                    matched = result.matched();
                    newest = result.newestMatch();
                    sample = result.samples().isEmpty() ? "" : result.samples().get(0).sample();
                }
                case DIAGNOSIS -> {
                    Optional<Diagnosis> hit = AutopilotRules.matchDiagnosis(rule, analysis.diagnoses());
                    if (hit.isPresent()) {
                        matched = 1;
                        newest = hit.get().lastSeen();
                        sample = hit.get().title();
                    }
                }
                default -> {
                    boolean breached = AutopilotRules.metricBreached(rule, platform.runtime().tps(), platform.runtime().memoryUsedPercent());
                    matched = breached ? metricStreaks.merge(rule.id(), 1, Integer::sum) : 0;
                    if (!breached) metricStreaks.remove(rule.id());
                    newest = now;
                }
            }
            if (!AutopilotRules.shouldFire(rule, matched, newest, now, cooldown)) continue;
            fireRule(rule, matched, newest, sample, settings, now, decisions, changes, events);
        }
    }

    private void fireRule(AutopilotRules.Rule rule, int matched, long newest, String sample, Settings settings, long now,
            List<PolicyDecision> decisions, List<JournalEntry> changes, List<AutopilotEvent> events) {
        Diagnosis finding = customFinding(rule, matched, sample, newest, now);
        customFindings.put(finding.fingerprint(), finding);
        try (Connection connection = platform.db().open(); PreparedStatement ps = connection.prepareStatement(
                "UPDATE intel_autopilot_rule SET hits=hits+1,last_fired_at=?,last_event_at=? WHERE id=?")) {
            ps.setLong(1, now);
            ps.setLong(2, Math.max(newest, 1L));
            ps.setString(3, rule.id());
            ps.executeUpdate();
        } catch (SQLException ignored) {
            return; // without the counters the rule would fire on every pass
        }
        platform.notifier().audit(ACTOR, "autopilot_rule_fired", rule.name() + " | matched=" + matched + " | rule=" + rule.id());
        if (rule.delivery() == AutopilotRules.Delivery.NOTIFY) {
            fire(events, emit(EventKind.DIAGNOSIS, "warning", finding.title(), finding.summary(), finding.id(), "",
                    finding.fingerprint(), now));
            return;
        }
        RecommendedAction action = finding.recommendedActions().get(0);
        PolicyState state = policyState(finding, action, settings, now);
        PolicyDecision decision = AutopilotRules.cap(decide(settings, finding, action, state), rule.delivery());
        decisions.add(decision);
        if (decision.outcome() == PolicyOutcome.QUEUE) {
            Row row = newRow(finding, action, settings.mode(), ACTOR, now);
            row.origin = AutopilotStats.ORIGIN_PROPOSED;
            row.result = AutopilotModels.RESULT_QUEUED;
            row.detail = decision.reason();
            insert(row);
            changes.add(row.entry());
            fire(events, emit(EventKind.APPROVAL_NEEDED, finding.severity(), "Approval needed: " + action.type().name(),
                    finding.title() + " - " + finding.summary() + " (" + decision.reason() + ")", finding.id(), row.id,
                    finding.fingerprint(), now));
        } else if (decision.outcome() == PolicyOutcome.EXECUTE) {
            Row row = newRow(finding, action, settings.mode(), ACTOR, now);
            row.result = RESULT_RUNNING;
            insert(row);
            ActionResult result = run(row, ACTOR, true, settings, finding, events);
            changes.add(result.entry());
        } else if (decision.outcome() == PolicyOutcome.SUGGEST) {
            fire(events, emit(EventKind.DIAGNOSIS, "warning", finding.title(), finding.summary() + " Nothing was changed: "
                    + decision.reason(), finding.id(), "", finding.fingerprint(), now));
        }
    }

    /** Did a custom rule's trigger come back after its action? TRUE/FALSE, or null when the rule cannot tell. */
    private Boolean customRecurred(String fingerprint, long threshold, Analysis analysis, long now) {
        AutopilotRules.Rule rule = rule(fingerprint.substring("custom:".length())).orElse(null);
        if (rule == null) return null;
        switch (rule.kind()) {
            case LOG -> {
                List<AutopilotDiagnosis.LogEntry> entries = AutopilotDiagnosis.logEntries(platform.log().recentLines(LOG_WINDOW_LINES),
                        now, zone, platform.log().lastModifiedMillis());
                return AutopilotRules.matchLog(rule, entries, Math.max(1L, threshold), 0).matched() > 0;
            }
            case DIAGNOSIS -> {
                Optional<Diagnosis> hit = AutopilotRules.matchDiagnosis(rule, analysis.diagnoses());
                return hit.isPresent() && hit.get().lastSeen() >= threshold;
            }
            default -> {
                return null;
            }
        }
    }

    // Learning statistics (A1)

    /** Outcomes of the newest proposals (anonymous rows: categories and numbers only). */
    public List<AutopilotStats.Outcome> outcomes() {
        List<AutopilotStats.Outcome> out = new ArrayList<>();
        try (Connection connection = platform.db().open(); Statement statement = connection.createStatement();
                ResultSet rs = statement.executeQuery("SELECT rule_id,category,culprit_kind,action,confidence,created_at,origin,result,"
                        + "executed_at,verification,undone_at,undone_by_human FROM intel_autopilot_outcome "
                        + "ORDER BY created_at DESC LIMIT 5000")) {
            while (rs.next()) {
                out.add(new AutopilotStats.Outcome(rs.getString(1), rs.getString(2), rs.getString(3), rs.getString(4), rs.getInt(5),
                        rs.getLong(6), rs.getString(7), rs.getString(8), rs.getLong(9), rs.getString(10), rs.getLong(11),
                        rs.getInt(12) != 0));
            }
        } catch (SQLException ex) {
            return List.of();
        }
        return List.copyOf(out);
    }

    /** Statistics and the threshold suggestion as of now (never changes any setting). */
    public AutopilotStats.Report stats() {
        return AutopilotStats.compute(outcomes(), platform.clock().millis(), settings().minConfidence());
    }

    // Helpers

    private static String clean(String value) {
        return clean(value, 200);
    }

    private static String clean(String value, int max) {
        String text = value == null ? "" : value.trim();
        return text.length() <= max ? text : text.substring(0, max);
    }

    private static int parseInt(String value, int fallback) {
        try {
            return Integer.parseInt(value.trim());
        } catch (Exception ex) {
            return fallback;
        }
    }

    private static long parseLong(String value) {
        try {
            return Long.parseLong(value.trim());
        } catch (Exception ex) {
            return 0L;
        }
    }

    /** Immutable view used by tests and the web layer for quick lookups. */
    public Map<String, Integer> journalCounts() {
        Map<String, Integer> counts = new LinkedHashMap<>();
        for (Row row : rows("")) counts.merge(row.result, 1, Integer::sum);
        return counts;
    }
}
