package dash.community;

import java.util.ArrayDeque;
import java.util.HashMap;
import java.util.Map;
import java.util.function.LongSupplier;

/**
 * At most {@code max} hits per key within a sliding window (for example per address or per player name). Thread-safe, the
 * clock is injected, the number of tracked keys is capped so a flood of keys cannot use up memory: when the table is full
 * idle keys are dropped first. Platform free.
 */
public final class KeyedLimiter {
    private int max;
    private long windowMillis;
    private final int maxKeys;
    private final LongSupplier clock;
    private final Map<String, ArrayDeque<Long>> hits = new HashMap<>();

    public KeyedLimiter(int max, long windowMillis, int maxKeys, LongSupplier clock) {
        this.max = Math.max(1, max);
        this.windowMillis = Math.max(1, windowMillis);
        this.maxKeys = Math.max(16, maxKeys);
        this.clock = clock;
    }

    /** New limit and window (settings changed); hits already counted stay and are judged by the new values. */
    public synchronized void resize(int newMax, long newWindowMillis) {
        this.max = Math.max(1, newMax);
        this.windowMillis = Math.max(1, newWindowMillis);
    }

    /** Counts a hit and returns true when it is within the limit. A refused hit is not counted. */
    public synchronized boolean allow(String key) {
        key = bucketKey(key);
        long now = clock.getAsLong();
        ArrayDeque<Long> queue = hits.get(key);
        if (queue == null) {
            if (hits.size() >= maxKeys) {
                prune(now);
                if (hits.size() >= maxKeys) {
                    return false; // table full of active keys: refuse rather than grow
                }
            }
            queue = new ArrayDeque<>();
            hits.put(key, queue);
        }
        while (!queue.isEmpty() && now - queue.peekFirst() >= windowMillis) {
            queue.pollFirst();
        }
        if (queue.size() >= max) {
            return false;
        }
        queue.addLast(now);
        return true;
    }

    /** True when {@link #allow} would currently refuse, without counting. */
    public synchronized boolean blocked(String key) {
        key = bucketKey(key);
        long now = clock.getAsLong();
        ArrayDeque<Long> queue = hits.get(key);
        if (queue == null) {
            return false;
        }
        int live = 0;
        for (long t : queue) {
            if (now - t < windowMillis) {
                live++;
            }
        }
        return live >= max;
    }

    /** Seconds until the oldest counted hit leaves the window (at least 1). */
    public synchronized long retryAfterSeconds(String key) {
        key = bucketKey(key);
        ArrayDeque<Long> queue = hits.get(key);
        if (queue == null || queue.isEmpty()) {
            return 1;
        }
        long left = windowMillis - (clock.getAsLong() - queue.peekFirst());
        return Math.max(1, (left + 999) / 1000);
    }

    public synchronized int trackedKeys() {
        return hits.size();
    }

    /**
     * IPv6 parts of a key ("pub|2001:db8::1") are reduced to their /64: one client usually owns a whole /64 and would
     * otherwise get a fresh budget per address.
     */
    static String bucketKey(String key) {
        if (key == null || key.indexOf(':') < 0) {
            return key;
        }
        String[] parts = key.split("\\|", -1);
        for (int i = 0; i < parts.length; i++) {
            if (parts[i].indexOf(':') >= 0) {
                parts[i] = dash.security.ClientIp.bucket(parts[i]);
            }
        }
        return String.join("|", parts);
    }

    private void prune(long now) {
        hits.values().removeIf(q -> q.isEmpty() || now - q.peekLast() >= windowMillis);
    }
}
