package dash.update;

import dash.mcp.McpJson;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/**
 * One plugin update on its way through the safe path: trial, rollout, watch, confirm or roll back. The class is the
 * state machine; it knows no clock (every transition takes {@code now}), no files and no server, so every rule can be
 * tested with a fake clock. The service drives it and persists it ({@link #toMap()}).
 *
 * <pre>
 * TRIAL_RUNNING -> TRIAL_PASSED | TRIAL_FAILED
 * TRIAL_PASSED  -> APPLY_ARMED                       (jar swap happens when the server stops)
 * TRIAL_FAILED  -> APPLY_ARMED                       (only with the typed override)
 * APPLY_ARMED   -> WATCHING (server started with the new jar in place) | CANCELLED (swap never happened)
 * WATCHING      -> CONFIRMED (quiet for the whole watch) | ROLLBACK_ARMED (a trigger fired)
 * CONFIRMED     -> ROLLBACK_ARMED                    (manual rollback, while the archive is kept)
 * ROLLBACK_ARMED-> ROLLED_BACK                       (old jar and config restored while the server was stopped)
 * </pre>
 * Platform free.
 */
public final class UpdateJob {

    public enum State {
        TRIAL_RUNNING, TRIAL_PASSED, TRIAL_FAILED, APPLY_ARMED, WATCHING, CONFIRMED, ROLLBACK_ARMED, ROLLED_BACK, CANCELLED;

        /** No further automatic work: the job is only history now. */
        public boolean finished() {
            return this == TRIAL_FAILED || this == CONFIRMED || this == ROLLED_BACK || this == CANCELLED;
        }
    }

    /** Thresholds of the post-rollout watch. */
    public record WatchPolicy(long watchMillis, long enableGraceMillis, int maxErrors, long tpsWarmupMillis, double tpsRatio,
            double tpsFloor, int tpsStreak, int maxRestarts) {
        public static WatchPolicy standard(int watchMinutes) {
            return new WatchPolicy(Math.max(1, watchMinutes) * 60_000L, 180_000L, 3, 120_000L, 0.75, 17.0, 6, 2);
        }
    }

    /** What the service measured at one tick of the watch. {@code tps} below zero means unknown. */
    public record Observation(long now, boolean pluginEnabled, int errorRecords, double tps) {
    }

    public enum Verdict { CONTINUE, CONFIRM, ROLLBACK }

    public record Decision(Verdict verdict, String reason) {
        static Decision go() {
            return new Decision(Verdict.CONTINUE, "");
        }
    }

    private final String id;
    private final String plugin;
    private State state = State.TRIAL_RUNNING;
    private String oldFile = "";
    private String newFile = "";
    private String oldVersion = "";
    private String newVersion = "";
    private String source = "";
    private String versionType = "";
    private String versionId = "";
    private String projectId = "";
    private String sha512 = "";
    private String sha256 = "";
    private String url = "";
    private String published = "";
    private String createdBy = "";
    private String batchId = "";
    private String summary = "";
    private List<String> evidence = new ArrayList<>();
    private List<String> changes = new ArrayList<>();
    private boolean overridden;
    private boolean trialSkipped;
    private String overrideBy = "";
    private long createdAt;
    private long updatedAt;
    private long armedAt;
    private boolean swapDone;
    private long watchStart;
    private long watchUntil;
    private int starts;
    private double baselineTps = -1;
    private String rollbackKind = "";
    private String rollbackReason = "";
    private boolean rollbackDone;
    private String archiveId = "";
    private long finishedAt;
    private final List<String> history = new ArrayList<>();
    private int lowTpsStreak;

    public UpdateJob(String id, String plugin, long now) {
        this.id = id;
        this.plugin = plugin;
        this.createdAt = now;
        this.updatedAt = now;
        note(now, "Trial started");
    }

    // ------------------------------------------------------------------ transitions

    public synchronized void trialFinished(long now, boolean passed, String summaryText, List<String> evidenceLines, List<String> changeLines) {
        require(state == State.TRIAL_RUNNING, "trial is not running");
        this.state = passed ? State.TRIAL_PASSED : State.TRIAL_FAILED;
        this.summary = summaryText == null ? "" : summaryText;
        this.evidence = new ArrayList<>(evidenceLines == null ? List.of() : evidenceLines);
        this.changes = new ArrayList<>(changeLines == null ? List.of() : changeLines);
        if (!passed) {
            this.finishedAt = now;
        }
        note(now, passed ? "Trial passed" : "Trial failed");
    }

    /**
     * The isolated test boot was skipped because the plugin's source is trusted (an admin setting): the download was still
     * verified (hash, plugin descriptor), the job counts as ready to roll out, and the rollback path is unchanged.
     */
    public synchronized void trialSkipped(long now, String summaryText, List<String> changeLines) {
        require(state == State.TRIAL_RUNNING, "trial is not running");
        this.state = State.TRIAL_PASSED;
        this.trialSkipped = true;
        this.summary = summaryText == null ? "" : summaryText;
        this.evidence = new ArrayList<>();
        this.changes = new ArrayList<>(changeLines == null ? List.of() : changeLines);
        note(now, "Test boot skipped (trusted source)");
    }

    /** Whether the rollout may start; {@code override} is the typed confirmation to go on after a failed trial. */
    public synchronized boolean canArm(boolean override) {
        return state == State.TRIAL_PASSED || (state == State.TRIAL_FAILED && override);
    }

    public synchronized void arm(long now, boolean override, String by, String archive) {
        require(canArm(override), "the trial did not pass");
        if (state == State.TRIAL_FAILED) {
            this.overridden = true;
            this.overrideBy = by == null ? "" : by;
            this.finishedAt = 0;
        }
        this.state = State.APPLY_ARMED;
        this.armedAt = now;
        this.archiveId = archive == null ? "" : archive;
        note(now, overridden ? "Rollout armed with override by " + overrideBy : "Rollout armed");
    }

    /** The jar swap was done while the server stopped. */
    public synchronized void swapped(long now) {
        require(state == State.APPLY_ARMED, "no rollout is armed");
        this.swapDone = true;
        note(now, "New jar put in place");
    }

    /** The swap never happened and the operator withdraws the rollout. */
    public synchronized void cancel(long now, String why) {
        require(state == State.APPLY_ARMED && !swapDone, "the jar was already swapped");
        this.state = State.CANCELLED;
        this.finishedAt = now;
        note(now, "Cancelled: " + why);
    }

    /**
     * The server (re)started. With a swapped jar the watch begins; during a watch every further start is counted, and too
     * many starts (a crash loop) end in a rollback decision.
     */
    public synchronized Decision serverStarted(long now, WatchPolicy policy, double baseline) {
        if (state == State.APPLY_ARMED && swapDone) {
            this.state = State.WATCHING;
            this.watchStart = now;
            this.watchUntil = now + policy.watchMillis();
            this.starts = 1;
            this.baselineTps = baseline;
            this.lowTpsStreak = 0;
            note(now, "Watching the first " + (policy.watchMillis() / 60_000L) + " minutes");
            return Decision.go();
        }
        if (state == State.WATCHING) {
            starts++;
            this.watchStart = now;
            this.watchUntil = now + policy.watchMillis();
            this.lowTpsStreak = 0;
            if (starts > policy.maxRestarts()) {
                return new Decision(Verdict.ROLLBACK, "The server restarted " + starts + " times during the watch.");
            }
            note(now, "Server restarted during the watch (start " + starts + ")");
        }
        return Decision.go();
    }

    /** One tick of the watch. Never changes the state; the caller applies the decision with {@link #confirm}/{@link #armRollback}. */
    public synchronized Decision observe(Observation o, WatchPolicy policy) {
        if (state != State.WATCHING) {
            return Decision.go();
        }
        long sinceStart = o.now() - watchStart;
        if (!o.pluginEnabled() && sinceStart >= policy.enableGraceMillis()) {
            return new Decision(Verdict.ROLLBACK, plugin + " is not enabled " + (sinceStart / 1000L) + " seconds after the start.");
        }
        if (o.errorRecords() >= policy.maxErrors()) {
            return new Decision(Verdict.ROLLBACK, plugin + " logged " + o.errorRecords() + " errors since the start.");
        }
        if (o.tps() >= 0 && sinceStart >= policy.tpsWarmupMillis()) {
            double base = baselineTps > 0 ? baselineTps : 20.0;
            double limit = Math.min(base * policy.tpsRatio(), policy.tpsFloor());
            if (o.tps() < limit) {
                lowTpsStreak++;
                if (lowTpsStreak >= policy.tpsStreak()) {
                    return new Decision(Verdict.ROLLBACK, "TPS fell to " + Math.round(o.tps() * 10) / 10.0 + " (baseline "
                            + Math.round(base * 10) / 10.0 + ") and stayed low.");
                }
            } else {
                lowTpsStreak = 0;
            }
        }
        if (o.now() >= watchUntil && o.pluginEnabled()) {
            return new Decision(Verdict.CONFIRM, "");
        }
        return Decision.go();
    }

    public synchronized void confirm(long now) {
        require(state == State.WATCHING, "no watch is running");
        this.state = State.CONFIRMED;
        this.finishedAt = now;
        note(now, "Watch finished without problems");
    }

    /** Rollback is possible from a watch, from a confirmed update and from an armed rollout whose swap already happened. */
    public synchronized boolean canRollback() {
        return state == State.WATCHING || state == State.CONFIRMED || (state == State.APPLY_ARMED && swapDone);
    }

    public synchronized void armRollback(long now, boolean automatic, String reason) {
        require(canRollback(), "nothing to roll back");
        this.state = State.ROLLBACK_ARMED;
        this.rollbackKind = automatic ? "AUTO" : "MANUAL";
        this.rollbackReason = reason == null ? "" : reason;
        this.rollbackDone = false;
        this.finishedAt = 0;
        note(now, (automatic ? "Automatic" : "Manual") + " rollback armed: " + rollbackReason);
    }

    /** The old jar and config were put back. */
    public synchronized void rolledBack(long now) {
        require(state == State.ROLLBACK_ARMED, "no rollback is armed");
        this.state = State.ROLLED_BACK;
        this.rollbackDone = true;
        this.finishedAt = now;
        note(now, "Old version restored");
    }

    // ------------------------------------------------------------------ data

    public synchronized void describe(String oldFile, String newFile, String oldVersion, String newVersion, String source,
            String versionType, String versionId, String projectId, String sha512, String sha256, String url, String published,
            String createdBy, String batchId) {
        this.oldFile = nz(oldFile);
        this.newFile = nz(newFile);
        this.oldVersion = nz(oldVersion);
        this.newVersion = nz(newVersion);
        this.source = nz(source);
        this.versionType = nz(versionType);
        this.versionId = nz(versionId);
        this.projectId = nz(projectId);
        this.sha512 = nz(sha512);
        this.sha256 = nz(sha256);
        this.url = nz(url);
        this.published = nz(published);
        this.createdBy = nz(createdBy);
        this.batchId = nz(batchId);
    }

    private static String nz(String s) {
        return s == null ? "" : s;
    }

    private void require(boolean ok, String message) {
        if (!ok) {
            throw new IllegalStateException(message + " (state " + state + ")");
        }
    }

    private void note(long now, String text) {
        updatedAt = now;
        history.add(now + "|" + text);
        while (history.size() > 24) {
            history.remove(0);
        }
    }

    public synchronized void addNote(long now, String text) {
        note(now, text);
    }

    public synchronized void setBaseline(double tps) {
        this.baselineTps = tps;
    }

    public String id() { return id; }
    public String plugin() { return plugin; }
    public synchronized State state() { return state; }
    public synchronized String oldFile() { return oldFile; }
    public synchronized String newFile() { return newFile; }
    public synchronized String oldVersion() { return oldVersion; }
    public synchronized String newVersion() { return newVersion; }
    public synchronized String source() { return source; }
    public synchronized String versionType() { return versionType; }
    public synchronized String versionId() { return versionId; }
    public synchronized String projectId() { return projectId; }
    public synchronized String sha512() { return sha512; }
    public synchronized String sha256() { return sha256; }
    public synchronized String url() { return url; }
    public synchronized String published() { return published; }
    public synchronized String createdBy() { return createdBy; }
    public synchronized String batchId() { return batchId; }
    public synchronized String summary() { return summary; }
    public synchronized List<String> evidence() { return List.copyOf(evidence); }
    public synchronized List<String> changes() { return List.copyOf(changes); }
    public synchronized boolean overridden() { return overridden; }
    public synchronized boolean trialSkipped() { return trialSkipped; }
    public synchronized String overrideBy() { return overrideBy; }
    public synchronized long createdAt() { return createdAt; }
    public synchronized long updatedAt() { return updatedAt; }
    public synchronized long armedAt() { return armedAt; }
    public synchronized boolean swapDone() { return swapDone; }
    public synchronized long watchStart() { return watchStart; }
    public synchronized long watchUntil() { return watchUntil; }
    public synchronized int starts() { return starts; }
    public synchronized double baselineTps() { return baselineTps; }
    public synchronized String rollbackKind() { return rollbackKind; }
    public synchronized String rollbackReason() { return rollbackReason; }
    public synchronized boolean rollbackDone() { return rollbackDone; }
    public synchronized String archiveId() { return archiveId; }
    public synchronized long finishedAt() { return finishedAt; }
    public synchronized List<String> history() { return List.copyOf(history); }

    // ------------------------------------------------------------------ persistence

    public synchronized Map<String, Object> toMap() {
        return McpJson.obj("id", id, "plugin", plugin, "state", state.name(), "oldFile", oldFile, "newFile", newFile,
                "oldVersion", oldVersion, "newVersion", newVersion, "source", source, "versionType", versionType,
                "versionId", versionId, "projectId", projectId, "sha512", sha512, "sha256", sha256, "url", url,
                "published", published, "createdBy", createdBy, "batchId", batchId, "summary", summary,
                "evidence", new ArrayList<Object>(evidence), "changes", new ArrayList<Object>(changes),
                "overridden", overridden, "trialSkipped", trialSkipped, "overrideBy", overrideBy, "createdAt", createdAt, "updatedAt", updatedAt,
                "armedAt", armedAt, "swapDone", swapDone, "watchStart", watchStart, "watchUntil", watchUntil,
                "starts", (long) starts, "baselineTps", baselineTps, "rollbackKind", rollbackKind,
                "rollbackReason", rollbackReason, "rollbackDone", rollbackDone, "archiveId", archiveId,
                "finishedAt", finishedAt, "history", new ArrayList<Object>(history));
    }

    public static UpdateJob fromMap(Map<String, Object> m) {
        String id = str(m, "id");
        String plugin = str(m, "plugin");
        if (id.isEmpty() || plugin.isEmpty()) {
            throw new IllegalArgumentException("job without id or plugin");
        }
        UpdateJob j = new UpdateJob(id, plugin, lng(m, "createdAt"));
        j.history.clear();
        j.state = State.valueOf(str(m, "state"));
        j.describe(str(m, "oldFile"), str(m, "newFile"), str(m, "oldVersion"), str(m, "newVersion"), str(m, "source"),
                str(m, "versionType"), str(m, "versionId"), str(m, "projectId"), str(m, "sha512"), str(m, "sha256"),
                str(m, "url"), str(m, "published"), str(m, "createdBy"), str(m, "batchId"));
        j.summary = str(m, "summary");
        j.evidence = strings(m.get("evidence"));
        j.changes = strings(m.get("changes"));
        j.overridden = Boolean.TRUE.equals(m.get("overridden"));
        j.trialSkipped = Boolean.TRUE.equals(m.get("trialSkipped"));
        j.overrideBy = str(m, "overrideBy");
        j.updatedAt = lng(m, "updatedAt");
        j.armedAt = lng(m, "armedAt");
        j.swapDone = Boolean.TRUE.equals(m.get("swapDone"));
        j.watchStart = lng(m, "watchStart");
        j.watchUntil = lng(m, "watchUntil");
        j.starts = (int) lng(m, "starts");
        j.baselineTps = m.get("baselineTps") instanceof Number n ? n.doubleValue() : -1;
        j.rollbackKind = str(m, "rollbackKind");
        j.rollbackReason = str(m, "rollbackReason");
        j.rollbackDone = Boolean.TRUE.equals(m.get("rollbackDone"));
        j.archiveId = str(m, "archiveId");
        j.finishedAt = lng(m, "finishedAt");
        j.history.addAll(strings(m.get("history")));
        return j;
    }

    private static String str(Map<String, Object> m, String key) {
        return m.get(key) instanceof String s ? s : "";
    }

    private static long lng(Map<String, Object> m, String key) {
        return m.get(key) instanceof Number n ? n.longValue() : 0L;
    }

    private static List<String> strings(Object value) {
        List<String> out = new ArrayList<>();
        List<Object> list = McpJson.asArray(value);
        if (list != null) {
            for (Object o : list) {
                if (o instanceof String s) {
                    out.add(s);
                }
            }
        }
        return out;
    }
}
