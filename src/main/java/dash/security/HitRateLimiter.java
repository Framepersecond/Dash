package dash.security;

import java.time.Duration;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/** Counts every call (not only failures) per key inside a fixed window; for anonymous, public routes. */
public final class HitRateLimiter {
    private static final int MAX_TRACKED_KEYS = 4096;

    private final int maxHits;
    private final long windowMillis;
    private final Map<String, Window> windows = new ConcurrentHashMap<>();

    public HitRateLimiter(int maxHits, Duration window) {
        if (maxHits < 1 || window == null || window.isNegative() || window.isZero()) {
            throw new IllegalArgumentException("positive limits are required");
        }
        this.maxHits = maxHits;
        this.windowMillis = window.toMillis();
    }

    /** Records one call and returns whether it is within the limit. */
    public boolean allow(String key) {
        long now = System.currentTimeMillis();
        String normalized = key == null ? "" : key.toLowerCase(Locale.ROOT);
        Window updated = windows.compute(normalized, (ignored, window) -> {
            if (window == null || now - window.startedAt() >= windowMillis) {
                return new Window(now, 1);
            }
            return new Window(window.startedAt(), window.count() + 1);
        });
        if (windows.size() > MAX_TRACKED_KEYS) {
            windows.entrySet().removeIf(entry -> now - entry.getValue().startedAt() >= windowMillis);
        }
        return updated.count() <= maxHits;
    }

    private record Window(long startedAt, int count) {
    }
}
