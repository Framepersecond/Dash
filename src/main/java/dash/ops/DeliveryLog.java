package dash.ops;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * What happened to the last sends to each notification destination: counts and the last result, kept in memory only
 * (it resets with the server). The key is the masked destination, never a token. Platform free, thread safe.
 */
public final class DeliveryLog {
    /** The state of one destination. {@code lastOk} is false when the last send failed; {@code lastAt} 0 when nothing was sent yet. */
    public record Stat(String key, long ok, long failed, long lastAt, boolean lastOk, String lastDetail, long lastFailureAt) {
    }

    private static final int MAX_KEYS = 40;
    private static final Map<String, Stat> STATS = new LinkedHashMap<>();
    private static final ArrayDeque<String> ORDER = new ArrayDeque<>();

    private DeliveryLog() {
    }

    public static synchronized void record(String maskedKey, boolean ok, String detail, long now) {
        String key = maskedKey == null || maskedKey.isBlank() ? "?" : maskedKey;
        Stat old = STATS.get(key);
        String text = detail == null ? "" : detail.length() > 120 ? detail.substring(0, 120) : detail;
        long okCount = (old == null ? 0 : old.ok()) + (ok ? 1 : 0);
        long failed = (old == null ? 0 : old.failed()) + (ok ? 0 : 1);
        STATS.put(key, new Stat(key, okCount, failed, now, ok, text, ok ? (old == null ? 0 : old.lastFailureAt()) : now));
        ORDER.remove(key);
        ORDER.addLast(key);
        while (ORDER.size() > MAX_KEYS) {
            STATS.remove(ORDER.removeFirst());
        }
    }

    public static synchronized Stat get(String maskedKey) {
        return STATS.get(maskedKey);
    }

    public static synchronized List<Stat> all() {
        return new ArrayList<>(STATS.values());
    }

    public static synchronized void clear() {
        STATS.clear();
        ORDER.clear();
    }
}
