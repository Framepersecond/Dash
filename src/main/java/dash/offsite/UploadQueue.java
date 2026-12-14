package dash.offsite;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/**
 * Upload queue with retry and back-off. Time is passed in, so tests use a fake clock. A failed item waits 1, 4, 16, 64
 * minutes, then 4 hours and at most 6 hours; after {@link #MAX_ATTEMPTS} failures it is "given up" (visible, no more
 * automatic tries) until somebody requeues it. Not thread-safe by itself: the service guards it. Platform free.
 */
public final class UploadQueue {
    public static final int MAX_ATTEMPTS = 8;
    private static final long MINUTE = 60_000L;
    private static final long MAX_WAIT = 6 * 60 * MINUTE;

    /** @param attempts failed tries so far; {@code nextAt} earliest time of the next try */
    public record Item(String backup, int attempts, long nextAt, String lastError, boolean gaveUp, long queuedAt) {
        public Item withFailure(int attempts, long nextAt, String error, boolean gaveUp) {
            return new Item(backup, attempts, nextAt, error, gaveUp, queuedAt);
        }
    }

    private final LinkedHashMap<String, Item> items = new LinkedHashMap<>();

    public static long backoffMillis(int failedAttempts) {
        if (failedAttempts <= 0) {
            return 0;
        }
        long wait = MINUTE;
        for (int i = 1; i < failedAttempts; i++) {
            wait *= 4;
            if (wait >= MAX_WAIT) {
                return MAX_WAIT;
            }
        }
        return Math.min(wait, MAX_WAIT);
    }

    /** Adds a backup; false when it is already queued. */
    public boolean add(String backup, long now) {
        if (items.containsKey(backup)) {
            return false;
        }
        items.put(backup, new Item(backup, 0, now, "", false, now));
        return true;
    }

    public boolean contains(String backup) {
        return items.containsKey(backup);
    }

    /** The oldest item whose time has come and that was not given up. */
    public Optional<Item> due(long now) {
        for (Item item : items.values()) {
            if (!item.gaveUp() && item.nextAt() <= now) {
                return Optional.of(item);
            }
        }
        return Optional.empty();
    }

    public void success(String backup) {
        items.remove(backup);
    }

    /** Records a failure; returns the updated item (check {@code gaveUp}). A permanent failure gives up at once. */
    public Item failure(String backup, String error, long now, boolean permanent) {
        Item old = items.get(backup);
        if (old == null) {
            return null;
        }
        int attempts = old.attempts() + 1;
        boolean giveUp = permanent || attempts >= MAX_ATTEMPTS;
        Item updated = old.withFailure(attempts, giveUp ? Long.MAX_VALUE : now + backoffMillis(attempts), error == null ? "" : error, giveUp);
        items.put(backup, updated);
        return updated;
    }

    /** "Upload now": resets the tries and makes the item due at once (adds it when missing). */
    public void requeue(String backup, long now) {
        Item old = items.get(backup);
        items.put(backup, new Item(backup, 0, now, "", false, old == null ? now : old.queuedAt()));
    }

    public void remove(String backup) {
        items.remove(backup);
    }

    public List<Item> items() {
        return new ArrayList<>(items.values());
    }

    public int size() {
        return items.size();
    }

    // ------------------------------------------------------------------ persistence (plain maps for the JSON state file)

    public List<Object> toList() {
        List<Object> out = new ArrayList<>();
        for (Item i : items.values()) {
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("backup", i.backup());
            m.put("attempts", (long) i.attempts());
            m.put("nextAt", i.gaveUp() ? 0L : i.nextAt());
            m.put("lastError", i.lastError());
            m.put("gaveUp", i.gaveUp());
            m.put("queuedAt", i.queuedAt());
            out.add(m);
        }
        return out;
    }

    public static UploadQueue fromList(List<Object> list) {
        UploadQueue q = new UploadQueue();
        if (list == null) {
            return q;
        }
        for (Object o : list) {
            if (!(o instanceof Map<?, ?> m) || m.get("backup") == null) {
                continue;
            }
            String backup = String.valueOf(m.get("backup"));
            boolean gaveUp = Boolean.parseBoolean(String.valueOf(m.get("gaveUp")));
            q.items.put(backup, new Item(backup, num(m.get("attempts")), gaveUp ? Long.MAX_VALUE : numLong(m.get("nextAt")),
                    m.get("lastError") == null ? "" : String.valueOf(m.get("lastError")), gaveUp, numLong(m.get("queuedAt"))));
        }
        return q;
    }

    private static int num(Object o) {
        return (int) numLong(o);
    }

    private static long numLong(Object o) {
        return o instanceof Number n ? n.longValue() : 0L;
    }
}
