package dash.playeredit;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Consumer;
import java.util.function.Predicate;

/**
 * One large removal, spread over many server ticks: the ids that were counted and confirmed are handed to the platform in small
 * batches, each batch has a time budget on the server thread, and the next one waits for the next tick. It can be cancelled
 * between two batches and always reports what really happened.
 *
 * <p>Only ids from the confirmed count are touched, so a run never removes more than the confirmation said; right before an
 * entity goes, the rule is asked again (it may have been named, tamed or mounted in the meantime).
 */
public final class EntityRemoval implements Runnable {
    /** Ids per batch and the time one batch may take on the server thread. */
    static final int BATCH = 200;
    static final long BUDGET_NANOS = 3_000_000L;
    private static final int MAX_STALLS = 3;

    private final PlayerEditPlatform platform;
    private final List<String> ids;
    private final Predicate<PlayerEditPlatform.EntityView> allowed;
    private final Consumer<Progress> whenDone;
    private final String user;
    private final Map<String, Integer> types = new LinkedHashMap<>();
    private volatile boolean cancelled;
    private volatile String cancelledBy = "";
    private volatile Progress progress;

    /** {@code state}: running, done, cancelled or failed. */
    public record Progress(String state, String user, int total, int done, int removed, int missing, int skipped, Map<String, Integer> types, String cancelledBy) {
        public Progress {
            types = Map.copyOf(types);
        }

        public boolean running() {
            return state.equals("running");
        }
    }

    public EntityRemoval(PlayerEditPlatform platform, String user, List<String> ids, Predicate<PlayerEditPlatform.EntityView> allowed, Consumer<Progress> whenDone) {
        this.platform = platform;
        this.user = user;
        this.ids = List.copyOf(ids);
        this.allowed = allowed;
        this.whenDone = whenDone;
        this.progress = new Progress("running", user, ids.size(), 0, 0, 0, 0, Map.of(), "");
    }

    public Progress progress() {
        return progress;
    }

    public void cancel(String by) {
        cancelledBy = by == null ? "" : by;
        cancelled = true;
    }

    @Override
    public void run() {
        int done = 0;
        int removed = 0;
        int missing = 0;
        int skipped = 0;
        int stalls = 0;
        String state = "done";
        try {
            while (done < ids.size()) {
                if (cancelled) {
                    state = "cancelled";
                    break;
                }
                PlayerEditPlatform.Batch b = platform.removeBatch(ids.subList(done, Math.min(ids.size(), done + BATCH)), allowed, BUDGET_NANOS);
                if (b == null || b.processed() <= 0) {
                    if (++stalls >= MAX_STALLS) {
                        state = "failed";
                        break;
                    }
                    continue;
                }
                stalls = 0;
                done += b.processed();
                removed += b.removed();
                missing += b.missing();
                skipped += b.skipped();
                b.types().forEach((t, n) -> types.merge(t, n, Integer::sum));
                progress = new Progress("running", user, ids.size(), done, removed, missing, skipped, types, "");
            }
        } catch (RuntimeException ex) {
            state = "failed";
        }
        Progress end = new Progress(state, user, ids.size(), done, removed, missing, skipped, types, cancelledBy);
        try {
            whenDone.accept(end);
        } finally {
            progress = end;
        }
    }
}
