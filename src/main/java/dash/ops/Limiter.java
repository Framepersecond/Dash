package dash.ops;

import java.util.ArrayDeque;
import java.util.function.LongSupplier;

/** At most {@code max} calls per sliding window; thread-safe, clock injected. */
public final class Limiter {
    private final int max;
    private final long windowMillis;
    private final LongSupplier clock;
    private final ArrayDeque<Long> hits = new ArrayDeque<>();

    public Limiter(int max, long windowMillis, LongSupplier clock) {
        this.max = max;
        this.windowMillis = windowMillis;
        this.clock = clock;
    }

    public synchronized boolean allow() {
        long now = clock.getAsLong();
        while (!hits.isEmpty() && now - hits.peekFirst() >= windowMillis) {
            hits.pollFirst();
        }
        if (hits.size() >= max) {
            return false;
        }
        hits.addLast(now);
        return true;
    }
}
