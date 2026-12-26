package dash.community;

import dash.feature.FeatureHost;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * The adjustable abuse limits of the public forms and the in-game report command ("Cooldowns &amp; limits" settings tab).
 * Every limit is "at most N per window"; the defaults are the values that were built in before. Values are clamped so a
 * typo cannot switch the protection off: only the in-game report cooldown may be 0 (the panel warns about it). Stored
 * below {@code features.cooldowns.} in the config; {@link #load} applies a change at once (no restart). Platform free.
 */
public final class Cooldowns {
    public static final String PREFIX = "features.cooldowns.";

    public static final String INGAME_REPORT = "ingame-report";
    public static final String INGAME_STAFF = "ingame-staff";
    public static final String SUPPORT_TICKET = "support-ticket";
    public static final String SUPPORT_REPORT = "support-report";
    public static final String APPLY_IP = "apply-ip";
    public static final String APPLY_NAME = "apply-name";
    public static final String APPEAL_IP = "appeal-ip";
    public static final String APPEAL_NAME = "appeal-name";

    /**
     * One limit. {@code countEditable} false: always one per window (a plain cooldown). Window in minutes.
     * {@code minWindow} 0 means the limit may be switched off.
     */
    public record Limit(String id, String group, String label, int defMax, int minMax, int maxMax, boolean countEditable,
            long defWindow, long minWindow, long maxWindow) {
    }

    public static final List<Limit> LIMITS = List.of(
            new Limit(INGAME_REPORT, "In game", "/dash ticket and /dash report per player", 1, 1, 1, false, 5, 0, 1440),
            new Limit(INGAME_STAFF, "In game", "/dash staff actions (approve, reply, kick, backup...) per player", 20, 1, 200, true, 1, 1, 60),
            new Limit(SUPPORT_TICKET, "Public website", "Support tickets per address", 3, 1, 50, true, 60, 1, 10080),
            new Limit(SUPPORT_REPORT, "Public website", "Player reports (one-time report links) per address", 5, 1, 50, true, 10, 1, 1440),
            new Limit(APPLY_IP, "Public website", "Whitelist applications per address", 3, 1, 50, true, 60, 1, 10080),
            new Limit(APPLY_NAME, "Public website", "Whitelist applications per player name", 2, 1, 20, true, 1440, 60, 43200),
            new Limit(APPEAL_IP, "Public website", "Ban appeals per address", 3, 1, 50, true, 60, 1, 10080),
            new Limit(APPEAL_NAME, "Public website", "Ban appeals per player name", 3, 1, 20, true, 1440, 60, 43200));

    /** id -> {max, window minutes}. Missing entries use the defaults. */
    private static final Map<String, long[]> CURRENT = new ConcurrentHashMap<>();

    private Cooldowns() {
    }

    public static Limit limit(String id) {
        for (Limit l : LIMITS) {
            if (l.id().equals(id)) {
                return l;
            }
        }
        throw new IllegalArgumentException("unknown limit " + id);
    }

    /** Reads every limit from the config (clamped) and makes it current. */
    public static void load(FeatureHost h) {
        for (Limit l : LIMITS) {
            long max = l.countEditable() ? clamp(h.configLong(PREFIX + l.id() + ".max", l.defMax()), l.minMax(), l.maxMax()) : 1;
            long window = clamp(h.configLong(PREFIX + l.id() + ".window-minutes", l.defWindow()), l.minWindow(), l.maxWindow());
            CURRENT.put(l.id(), new long[] { max, window });
        }
    }

    /** Back to the built-in values (tests, module off). */
    public static void reset() {
        CURRENT.clear();
    }

    public static int max(String id) {
        long[] v = CURRENT.get(id);
        return v == null ? limit(id).defMax() : (int) v[0];
    }

    public static long windowMinutes(String id) {
        long[] v = CURRENT.get(id);
        return v == null ? limit(id).defWindow() : v[1];
    }

    public static long windowMillis(String id) {
        return windowMinutes(id) * 60_000L;
    }

    /** Puts the current values into a limiter before it is used (applied live; the limiter keeps its counted hits). */
    public static KeyedLimiter tune(KeyedLimiter limiter, String id) {
        limiter.resize(max(id), Math.max(1, windowMillis(id)));
        return limiter;
    }

    /** The values as they would be stored for the form input; problems go to {@code warnings}. */
    public static Map<String, long[]> parse(Map<String, String> form, List<String> warnings) {
        Map<String, long[]> out = new LinkedHashMap<>();
        for (Limit l : LIMITS) {
            long max = l.countEditable() ? number(form.get(l.id() + ".max"), l.defMax()) : 1;
            long window = number(form.get(l.id() + ".window"), l.defWindow());
            long cm = clamp(max, l.minMax(), l.maxMax());
            long cw = clamp(window, l.minWindow(), l.maxWindow());
            if (cm != max || cw != window) {
                warnings.add(l.label() + ": kept within " + l.minMax() + "-" + l.maxMax() + " per " + l.minWindow() + "-" + l.maxWindow() + " minutes.");
            }
            if (cw == 0) {
                warnings.add(l.label() + ": the cooldown is off.");
            }
            out.put(l.id(), new long[] { cm, cw });
        }
        return out;
    }

    private static long number(String raw, long fallback) {
        try {
            return Long.parseLong(raw == null ? "" : raw.trim());
        } catch (NumberFormatException ex) {
            return fallback;
        }
    }

    private static long clamp(long v, long min, long max) {
        return Math.max(min, Math.min(max, v));
    }
}
