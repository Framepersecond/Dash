package dash.data;

import java.sql.Connection;
import java.sql.SQLException;
import java.time.Clock;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.OptionalLong;

/**
 * Data types and platform interfaces of the Dash Autopilot. Pure Java: no Bukkit, NeoForge or Fabric types, so the same
 * file compiles unchanged in Dash, ForgeDash and FabricDash. Platform data enters through the small interfaces below.
 */
public final class AutopilotModels {
    private AutopilotModels() {
    }

    // Enumerations

    public enum Mode {
        OFF, SUGGEST, APPROVE, AUTO;

        public static Mode parse(String value, Mode fallback) {
            if (value == null) return fallback;
            try {
                return Mode.valueOf(value.trim().toUpperCase(Locale.ROOT));
            } catch (IllegalArgumentException ex) {
                return fallback;
            }
        }
    }

    public enum Risk { SAFE, LOW, MEDIUM, HIGH }

    /**
     * Action catalog. {@code autoAllowed} is the default AUTO allow-list, {@code snapshotFirst} means a State Time
     * Machine snapshot is captured before the action runs, {@code needsRestart} means the effect (and its verification)
     * only becomes visible after the next server start.
     */
    public enum ActionType {
        CAPTURE_SNAPSHOT(Risk.SAFE, false, true, false, false),
        NOTIFY(Risk.SAFE, false, true, false, false),
        QUARANTINE_ARTIFACT(Risk.LOW, true, true, true, true),
        APPLY_RETENTION(Risk.LOW, false, true, true, false),
        RESTORE_CONFIG_FROM_SNAPSHOT(Risk.MEDIUM, true, false, true, true),
        RESTART_SERVER(Risk.MEDIUM, false, false, true, false);

        private final Risk risk;
        private final boolean reversible;
        private final boolean autoAllowed;
        private final boolean snapshotFirst;
        private final boolean needsRestart;

        ActionType(Risk risk, boolean reversible, boolean autoAllowed, boolean snapshotFirst, boolean needsRestart) {
            this.risk = risk;
            this.reversible = reversible;
            this.autoAllowed = autoAllowed;
            this.snapshotFirst = snapshotFirst;
            this.needsRestart = needsRestart;
        }

        public Risk risk() { return risk; }
        public boolean reversible() { return reversible; }
        public boolean autoAllowed() { return autoAllowed; }
        public boolean snapshotFirst() { return snapshotFirst; }
        public boolean needsRestart() { return needsRestart; }
        /** SAFE actions never change server state; they are exempt from cooldown and daily cap. */
        public boolean safe() { return risk == Risk.SAFE; }

        public static ActionType parse(String value) {
            if (value == null) return null;
            try {
                return ActionType.valueOf(value.trim().toUpperCase(Locale.ROOT));
            } catch (IllegalArgumentException ex) {
                return null;
            }
        }
    }

    public enum PolicyOutcome { EXECUTE, QUEUE, SUGGEST, BLOCKED }

    public enum EventKind { DIAGNOSIS, ACTION_EXECUTED, APPROVAL_NEEDED, VERIFIED, UNDO, ESCALATION, ACTION_FAILED }

    // Journal result values (strings are persisted)
    public static final String RESULT_QUEUED = "QUEUED";
    public static final String RESULT_EXECUTED = "EXECUTED";
    public static final String RESULT_PENDING_VERIFY = "PENDING_VERIFY";
    public static final String RESULT_RESOLVED = "RESOLVED";
    public static final String RESULT_STILL_FAILING = "STILL_FAILING";
    public static final String RESULT_UNVERIFIED = "UNVERIFIED";
    public static final String RESULT_UNDONE = "UNDONE";
    public static final String RESULT_FAILED = "FAILED";
    public static final String RESULT_REJECTED = "REJECTED";
    public static final String RESULT_CANCELLED = "CANCELLED";

    // Diagnosis

    /** One explainable confidence contribution; {@code points} may be negative. */
    public record Factor(String code, String label, int points) { }

    /** A log line reference: 1-based line number inside the scanned window plus the (truncated) text. */
    public record EvidenceLine(int line, long timestamp, String text) { }

    /**
     * Who is blamed. {@code kind} is ARTIFACT (installed plugin/mod), PANEL (Dash itself, never actionable), PLATFORM
     * (server software or loader, never actionable), SYSTEM (disk, memory, port, world data...) or UNKNOWN.
     */
    public record Culprit(String kind, String name, String file, String folder, String basis, boolean installed) {
        public static final Culprit NONE = new Culprit("UNKNOWN", "", "", "", "No culprit could be determined.", false);

        public boolean isArtifact() { return "ARTIFACT".equals(kind); }
        public boolean actionable() { return isArtifact() && installed && !file.isBlank(); }
        public String key() { return kind.toLowerCase(Locale.ROOT) + ":" + name.toLowerCase(Locale.ROOT); }
    }

    public record Hypothesis(String title, int confidence, String reasoning) { }

    public record TimelineEvent(long time, String kind, String text) { }

    public record RecommendedAction(ActionType type, String target, String reason) { }

    /** A collapsed group of identical log incidents (numbers, UUIDs and coordinates normalised in the fingerprint). */
    public record Incident(String fingerprint, String ruleId, String category, String sample, int occurrences,
            long firstSeen, long lastSeen, int firstLine, int lastLine, String thread, String level,
            List<String> stack) { }

    public record Diagnosis(String id, String fingerprint, String ruleId, String category, String severity,
            String title, String summary, Culprit culprit, int confidence, List<Factor> factors,
            List<EvidenceLine> evidence, long firstSeen, long lastSeen, int occurrences,
            List<RecommendedAction> recommendedActions, String status, List<String> changeMyMind,
            List<Hypothesis> alternatives, List<TimelineEvent> timeline, int incidentCount) {
        public Diagnosis withStatus(String newStatus) {
            return new Diagnosis(id, fingerprint, ruleId, category, severity, title, summary, culprit, confidence, factors,
                    evidence, firstSeen, lastSeen, occurrences, recommendedActions, newStatus, changeMyMind,
                    alternatives, timeline, incidentCount);
        }
    }

    public record Analysis(List<Diagnosis> diagnoses, List<Incident> incidents, int linesScanned, int noiseLines,
            int unclassifiedErrors, int serverStarts, long analyzedAt) {
        public static Analysis empty(long now) { return new Analysis(List.of(), List.of(), 0, 0, 0, 0, now); }
    }

    /** Installed plugin or mod as seen by the diagnosis (descriptor data, no live loader objects). */
    public record ArtifactInfo(String fileName, String folder, String id, String loader, List<String> aliases,
            List<String> mainPackages, List<String> packages, List<String> dependencies,
            List<String> optionalDependencies, long modifiedAt) {
        public ArtifactInfo {
            fileName = fileName == null ? "" : fileName;
            folder = folder == null ? "" : folder;
            id = id == null ? "" : id;
            loader = loader == null ? "" : loader;
            aliases = aliases == null ? List.of() : List.copyOf(aliases);
            mainPackages = mainPackages == null ? List.of() : List.copyOf(mainPackages);
            packages = packages == null ? List.of() : List.copyOf(packages);
            dependencies = dependencies == null ? List.of() : List.copyOf(dependencies);
            optionalDependencies = optionalDependencies == null ? List.of() : List.copyOf(optionalDependencies);
        }

        public String stem() {
            return fileName.replaceFirst("(?i)\\.jar$", "").replaceFirst("[-_ ](?:v)?\\d.*$", "");
        }
    }

    // Journal and policy

    public record JournalEntry(String id, long createdAt, long updatedAt, String diagnosisId, String fingerprint,
            String culprit, String title, String action, String target, String mode, String actor, int confidence,
            String result, String detail, String undoToken, String snapshotId, String bootId, long executedAt,
            long verifiedAt, String verification, long undoneAt, String undoneBy, String decidedBy, String approvalId) {
        public boolean queued() { return RESULT_QUEUED.equals(result); }
        public boolean undoable() {
            return !undoToken.isBlank() && undoneAt == 0L && executedAt > 0L;
        }
    }

    /**
     * A rejected proposal that stays quiet (A4). {@code untilAt} 0 means "never"; {@code active} is false once the time is
     * over or the evidence changed materially (more occurrences, a new culprit version, higher severity).
     */
    public record SnoozeInfo(String diagnosisId, String title, String culprit, String action, String target, long rejectedAt,
            String rejectedBy, long untilAt, String choice, boolean active, String reason) {
        public boolean never() { return untilAt == 0L; }
    }

    public record PolicyDecision(ActionType action, String target, PolicyOutcome outcome, List<String> reasons) {
        public String reason() { return reasons.isEmpty() ? "" : reasons.get(0); }
    }

    /** Parsed {@code autopilot.*} configuration with sanitised bounds. */
    public record Settings(Mode mode, int minConfidence, int maxActionsPerDay, int cooldownMinutes,
            boolean allowRestart, String quietHours, String rejectSnooze) {
        /** Six-argument form: the reject snooze takes its default (24 hours). */
        public Settings(Mode mode, int minConfidence, int maxActionsPerDay, int cooldownMinutes,
                boolean allowRestart, String quietHours) {
            this(mode, minConfidence, maxActionsPerDay, cooldownMinutes, allowRestart, quietHours, DEFAULT_REJECT_SNOOZE);
        }

        public Settings {
            rejectSnooze = normalizeSnooze(rejectSnooze);
        }

        public static final String KEY_MODE = "autopilot.mode";
        public static final String KEY_MIN_CONFIDENCE = "autopilot.min-confidence";
        public static final String KEY_MAX_ACTIONS = "autopilot.max-actions-per-day";
        public static final String KEY_COOLDOWN = "autopilot.cooldown-minutes";
        public static final String KEY_ALLOW_RESTART = "autopilot.allow-restart";
        public static final String KEY_QUIET_HOURS = "autopilot.quiet-hours";
        public static final String KEY_REJECT_SNOOZE = "autopilot.reject-snooze";
        public static final String DEFAULT_REJECT_SNOOZE = "24h";
        /** The choices of the reject dialog (and of {@code autopilot.reject-snooze}). */
        public static final List<String> SNOOZE_CHOICES = List.of("1h", "24h", "7d", "never");

        /** Canonical snooze choice; anything unknown becomes the 24 hour default. */
        public static String normalizeSnooze(String value) {
            String text = value == null ? "" : value.trim().toLowerCase(Locale.ROOT);
            return SNOOZE_CHOICES.contains(text) ? text : DEFAULT_REJECT_SNOOZE;
        }

        /** True when the text is exactly one of the snooze choices. */
        public static boolean validSnooze(String value) {
            return value != null && SNOOZE_CHOICES.contains(value.trim().toLowerCase(Locale.ROOT));
        }

        /** Length of a snooze in millis; 0 means "never expires" (only an operator can lift it). */
        public static long snoozeMillis(String choice) {
            return switch (normalizeSnooze(choice)) {
                case "1h" -> 3_600_000L;
                case "7d" -> 7L * 24L * 3_600_000L;
                case "never" -> 0L;
                default -> 24L * 3_600_000L;
            };
        }

        public static final String DEFAULT_MODE = "SUGGEST";
        public static final int DEFAULT_MIN_CONFIDENCE = 90;
        public static final int DEFAULT_MAX_ACTIONS = 3;
        public static final int DEFAULT_COOLDOWN = 15;

        public static Settings read(Config config) {
            if (config == null) return defaults();
            return new Settings(
                    Mode.parse(config.get(KEY_MODE, DEFAULT_MODE), Mode.SUGGEST),
                    clamp(parseInt(config.get(KEY_MIN_CONFIDENCE, ""), DEFAULT_MIN_CONFIDENCE), 50, 100),
                    clamp(parseInt(config.get(KEY_MAX_ACTIONS, ""), DEFAULT_MAX_ACTIONS), 0, 50),
                    clamp(parseInt(config.get(KEY_COOLDOWN, ""), DEFAULT_COOLDOWN), 1, 1440),
                    "true".equalsIgnoreCase(config.get(KEY_ALLOW_RESTART, "false").trim()),
                    config.get(KEY_QUIET_HOURS, "").trim(),
                    config.get(KEY_REJECT_SNOOZE, DEFAULT_REJECT_SNOOZE));
        }

        public static Settings defaults() {
            return new Settings(Mode.SUGGEST, DEFAULT_MIN_CONFIDENCE, DEFAULT_MAX_ACTIONS, DEFAULT_COOLDOWN, false, "");
        }

        /**
         * Quiet hours as {@code {startMinute, endMinute}} of the day, or null when unset or malformed.
         * Accepted forms: {@code 2-5}, {@code 02:00-05:30}, {@code 23-6} (wraps midnight).
         */
        public int[] quietWindow() {
            if (quietHours == null || quietHours.isBlank()) return null;
            String[] parts = quietHours.trim().split("\\s*-\\s*");
            if (parts.length != 2) return null;
            int start = minutes(parts[0]);
            int end = minutes(parts[1]);
            return start < 0 || end < 0 ? null : new int[] {start, end};
        }

        public boolean insideQuietHours(int minuteOfDay) {
            int[] window = quietWindow();
            if (window == null) return true;
            if (window[0] == window[1]) return true;
            return window[0] < window[1] ? minuteOfDay >= window[0] && minuteOfDay < window[1]
                    : minuteOfDay >= window[0] || minuteOfDay < window[1];
        }

        private static int minutes(String text) {
            String[] hm = text.trim().split(":");
            try {
                int h = Integer.parseInt(hm[0].trim());
                int m = hm.length > 1 ? Integer.parseInt(hm[1].trim()) : 0;
                return h < 0 || h > 24 || m < 0 || m > 59 ? -1 : (h % 24) * 60 + m;
            } catch (NumberFormatException ex) {
                return -1;
            }
        }

        private static int parseInt(String value, int fallback) {
            try {
                return Integer.parseInt(value.trim());
            } catch (Exception ex) {
                return fallback;
            }
        }

        private static int clamp(int value, int min, int max) { return Math.max(min, Math.min(max, value)); }
    }

    /** Outcome of one engine pass; {@code skipped} passes carry the reason and keep the previous analysis. */
    public record Evaluation(long at, Mode mode, boolean skipped, String skipReason, Analysis analysis,
            List<PolicyDecision> decisions, List<JournalEntry> changes, List<AutopilotEvent> events) { }

    public record ActionResult(boolean ok, String message, JournalEntry entry) { }

    public record AutopilotEvent(EventKind kind, String severity, String title, String message, String diagnosisId,
            String journalId, String fingerprint, long time) { }

    /** Snapshot for the dashboard card and API. */
    public record Status(Mode mode, String headline, Diagnosis top, int openDiagnoses, int pendingApprovals,
            JournalEntry lastAction, long lastEvaluatedAt, Settings settings, int autoActionsLast24h, boolean paused,
            String pausedReason) { }

    public record ActionOutcome(boolean ok, String message, String ref) {
        public static ActionOutcome ok(String message) { return new ActionOutcome(true, message, ""); }
        public static ActionOutcome ok(String message, String ref) { return new ActionOutcome(true, message, ref); }
        public static ActionOutcome fail(String message) { return new ActionOutcome(false, message, ""); }
    }

    public record GuardOutcome(boolean allowed, String message, String approvalId) {
        public static GuardOutcome allow() { return new GuardOutcome(true, "Allowed", ""); }
    }

    // Platform interfaces

    public interface LogSource {
        /** Newest {@code limit} lines of the server log, oldest first. */
        List<String> recentLines(int limit);

        /** Last modification time of the log file, used for lines that carry no timestamp; 0 when unknown. */
        default long lastModifiedMillis() { return 0L; }
    }

    public interface ArtifactCatalog {
        List<ArtifactInfo> artifacts();
    }

    /** Reads {@code autopilot.*} keys from the platform configuration at the moment of use. */
    @FunctionalInterface
    public interface Config {
        String get(String key, String fallback);
    }

    public interface RuntimeInfo {
        /** Identifier of the current server run, stable until the next start. */
        String bootId();

        /** Start of the current run in epoch millis; use the JVM start time, not the plugin enable time. */
        long bootStartedAt();

        /** True while a backup or restore runs; the engine skips evaluation meanwhile. */
        default boolean busy() { return false; }

        default int onlinePlayers() { return 0; }

        default OptionalLong usableDiskBytes() { return OptionalLong.empty(); }

        /** Current ticks per second (newest short average), when the platform can tell; used by custom TPS rules. */
        default java.util.OptionalDouble tps() { return java.util.OptionalDouble.empty(); }

        /** Heap used in percent of the maximum (0-100); the default reads the JVM, a host may override it. */
        default java.util.OptionalDouble memoryUsedPercent() {
            Runtime runtime = Runtime.getRuntime();
            long max = runtime.maxMemory();
            if (max <= 0L || max == Long.MAX_VALUE) return java.util.OptionalDouble.empty();
            return java.util.OptionalDouble.of(100.0 * (runtime.totalMemory() - runtime.freeMemory()) / max);
        }
    }

    public interface Notifier {
        /** Deliver an event (Discord webhook, in-game message...). Rate limiting for diagnoses happens in the engine. */
        void notify(AutopilotEvent event);

        /** Write one audit-log line. */
        default void audit(String actor, String action, String detail) { }

        Notifier NONE = event -> { };
    }

    /** Everything the engine needs from its host; all callbacks may be called from the background thread. */
    public interface ActionBackend {
        /** Capture a State Time Machine snapshot; empty when it failed. */
        Optional<String> captureSnapshot(String label, String actor);

        ActionOutcome quarantine(String artifactFile, String actor);

        ActionOutcome restoreQuarantine(String quarantineId, String actor);

        ActionOutcome restoreSnapshot(String snapshotId, String actor);

        /** Newest snapshot created before the given time, if any. */
        Optional<String> latestSnapshotBefore(long timeMillis);

        /** Number of files {@link #applyRetention} would delete right now. */
        int retentionCandidates();

        ActionOutcome applyRetention(String actor);

        /** Schedule a server restart; must return immediately. */
        ActionOutcome restartServer(String actor);

        /** Existing guardrail and dual-control check, e.g. {@code IntelligenceManager.authorizeAction}. */
        GuardOutcome authorize(String action, String actor, String reason, Map<String, String> payload);
    }

    /** Persistence of the autopilot journal; the host hands out connections to the intelligence database. */
    @FunctionalInterface
    public interface ConnectionFactory {
        Connection open() throws SQLException;
    }

    /** Optional corroboration signals handed to the diagnosis. */
    public interface Hints {
        /** Number of distinct server runs in which this diagnosis fingerprint was seen, including the current one. */
        int bootsSeen(String fingerprint);

        OptionalLong usableDiskBytes();

        static Hints none() {
            return new Hints() {
                @Override public int bootsSeen(String fingerprint) { return 0; }
                @Override public OptionalLong usableDiskBytes() { return OptionalLong.empty(); }
            };
        }
    }

    public record Platform(ConnectionFactory db, LogSource log, ArtifactCatalog artifacts, ActionBackend backend,
            Config config, RuntimeInfo runtime, Notifier notifier, Clock clock) {
        public Platform {
            if (db == null || log == null || artifacts == null || backend == null || runtime == null) {
                throw new IllegalArgumentException("Autopilot platform callbacks are incomplete.");
            }
            if (config == null) config = (key, fallback) -> fallback;
            if (notifier == null) notifier = Notifier.NONE;
            if (clock == null) clock = Clock.systemDefaultZone();
        }
    }
}
