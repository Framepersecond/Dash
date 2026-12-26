package dash.update;

import dash.feature.FeatureHost;

import java.time.LocalTime;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/** Settings of the update manager as stored below {@code features.plugin-updates.} in config.yml. Platform free. */
public record UpdateSettings(int checkIntervalHours, boolean notifyNew, boolean autoApplyPatch, String window,
        int watchMinutes, int retentionDays, int trialTimeoutSeconds, int settleSeconds, int maxDownloadMb,
        List<String> deny, Map<String, String> githubSources, String testModrinthBase, String testGithubBase,
        String restartMode) {

    public static final String PREFIX = "features.plugin-updates.";
    public static final String KEY_INTERVAL = PREFIX + "check-interval-hours";
    public static final String KEY_NOTIFY = PREFIX + "notify";
    public static final String KEY_AUTO_PATCH = PREFIX + "auto-apply-patch";
    public static final String KEY_WINDOW = PREFIX + "maintenance-window";
    public static final String KEY_WATCH = PREFIX + "watch-minutes";
    public static final String KEY_RETENTION = PREFIX + "retention-days";
    public static final String KEY_TIMEOUT = PREFIX + "trial-timeout-seconds";
    public static final String KEY_SETTLE = PREFIX + "settle-seconds";
    public static final String KEY_MAX_MB = PREFIX + "max-download-mb";
    public static final String KEY_DENY = PREFIX + "deny";
    public static final String KEY_GITHUB = PREFIX + "github-sources";
    public static final String KEY_TEST_MODRINTH = PREFIX + "test-modrinth-base";
    public static final String KEY_TEST_GITHUB = PREFIX + "test-github-base";
    public static final String KEY_RESTART = PREFIX + "restart-mode";
    /** Plugins whose updates may be installed without the isolated test boot (names, comma separated). */
    public static final String KEY_TRUSTED = PREFIX + "trusted";
    /** Skip the test boot for every plugin (off by default). */
    public static final String KEY_TRUST_ALL = PREFIX + "trust-all";

    /** The plugins marked as trusted (install directly, skip the test). */
    public static List<String> trusted(FeatureHost h) {
        return parseList(h.configString(KEY_TRUSTED, ""));
    }

    public static boolean trustAll(FeatureHost h) {
        return h.configBoolean(KEY_TRUST_ALL, false);
    }

    /** Whether updates of {@code plugin} may skip the test boot (global switch or the plugin is on the trusted list). */
    public static boolean isTrusted(FeatureHost h, String plugin) {
        if (trustAll(h)) {
            return true;
        }
        for (String t : trusted(h)) {
            if (t.equalsIgnoreCase(plugin)) {
                return true;
            }
        }
        return false;
    }

    public static UpdateSettings read(FeatureHost h) {
        return new UpdateSettings(
                clamp(h.configLong(KEY_INTERVAL, 24), 0, 720),
                h.configBoolean(KEY_NOTIFY, true),
                h.configBoolean(KEY_AUTO_PATCH, false),
                h.configString(KEY_WINDOW, h.configString("autopilot.quiet-hours", "")),
                clamp(h.configLong(KEY_WATCH, 10), 1, 120),
                clamp(h.configLong(KEY_RETENTION, 30), 1, 365),
                clamp(h.configLong(KEY_TIMEOUT, 180), 30, 900),
                clamp(h.configLong(KEY_SETTLE, 8), 0, 120),
                clamp(h.configLong(KEY_MAX_MB, 64), 1, 256),
                parseList(h.configString(KEY_DENY, "")),
                parseSources(h.configString(KEY_GITHUB, "")),
                h.configString(KEY_TEST_MODRINTH, ""),
                h.configString(KEY_TEST_GITHUB, ""),
                "stop".equalsIgnoreCase(h.configString(KEY_RESTART, "restart")) ? "stop" : "restart");
    }

    private static int clamp(long v, int min, int max) {
        return (int) Math.max(min, Math.min(max, v));
    }

    public boolean denied(String plugin) {
        for (String d : deny) {
            if (d.equalsIgnoreCase(plugin)) {
                return true;
            }
        }
        return false;
    }

    public static List<String> parseList(String raw) {
        List<String> out = new ArrayList<>();
        for (String part : (raw == null ? "" : raw).split("[,\\n\\r;]+")) {
            String p = part.trim();
            if (!p.isEmpty() && p.length() <= 64 && !out.contains(p)) {
                out.add(p);
            }
        }
        return out;
    }

    /** {@code PluginName=owner/repo} entries, separated by commas, semicolons or new lines; invalid repositories are skipped. */
    public static Map<String, String> parseSources(String raw) {
        Map<String, String> out = new LinkedHashMap<>();
        for (String part : (raw == null ? "" : raw).split("[,\\n\\r;]+")) {
            int eq = part.indexOf('=');
            if (eq <= 0) {
                continue;
            }
            String name = part.substring(0, eq).trim();
            String repo = part.substring(eq + 1).trim();
            if (!name.isEmpty() && name.length() <= 64 && GithubApi.validRepo(repo)) {
                out.put(name.toLowerCase(Locale.ROOT), repo);
            }
        }
        return out;
    }

    /**
     * Whether {@code now} is inside a window such as {@code 2-5} or {@code 23:00-06:00} (local time, may wrap midnight).
     * An empty or unreadable window is never "inside": automatic rollouts need an explicit window.
     */
    public static boolean inWindow(String spec, long nowMillis, ZoneId zone) {
        if (spec == null || spec.isBlank()) {
            return false;
        }
        String[] parts = spec.trim().split("\\s*-\\s*");
        if (parts.length != 2) {
            return false;
        }
        try {
            int from = minutes(parts[0]);
            int to = minutes(parts[1]);
            LocalTime t = java.time.Instant.ofEpochMilli(nowMillis).atZone(zone).toLocalTime();
            int now = t.getHour() * 60 + t.getMinute();
            if (from == to) {
                return false;
            }
            return from < to ? now >= from && now < to : now >= from || now < to;
        } catch (RuntimeException ex) {
            return false;
        }
    }

    private static int minutes(String text) {
        String[] hm = text.trim().split(":");
        int h = Integer.parseInt(hm[0]);
        int m = hm.length > 1 ? Integer.parseInt(hm[1]) : 0;
        if (h < 0 || h > 23 || m < 0 || m > 59) {
            throw new IllegalArgumentException("time out of range");
        }
        return h * 60 + m;
    }
}
