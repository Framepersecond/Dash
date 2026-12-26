package dash;

import java.util.List;
import java.util.Locale;
import java.util.Set;

public final class FeatureFlags {
    public static final List<String> IDS = List.of(
            "tickets", "notifications", "graphs", "intelligence", "maintenance", "guardian");

    private FeatureFlags() {
    }

    public static boolean enabled(String feature) {
        Dash dash = Dash.getInstance();
        if (dash == null) return false;
        String id = normalize(feature);
        if (!IDS.contains(id)) return true;
        return dash.getConfig().getBoolean("features." + id + ".enabled", defaultEnabled(id));
    }

    public static boolean configured(String feature) {
        Dash dash = Dash.getInstance();
        String id = normalize(feature);
        return dash != null && dash.getConfig().getBoolean(
                "features." + id + ".enabled", defaultEnabled(id));
    }

    public static void save(java.util.Map<String, Boolean> values) {
        Dash dash = Dash.getInstance();
        if (dash == null) return;
        for (String id : IDS) {
            dash.getConfig().set("features." + id + ".enabled",
                    values != null && Boolean.TRUE.equals(values.get(id)));
        }
        dash.saveConfig();
    }

    public static void applySetupPreset(String requestedProfile) {
        Dash dash = Dash.getInstance();
        if (dash == null) return;
        String profile = switch (normalize(requestedProfile)) {
            case "minimal", "full" -> normalize(requestedProfile);
            default -> "normal";
        };
        dash.getConfig().set("setup.profile", profile);
        boolean stableFeatures = !"minimal".equals(profile);
        for (String id : IDS) {
            dash.getConfig().set("features." + id + ".enabled", stableFeatures);
        }
        dash.getConfig().set("features.advanced.enabled", "full".equals(profile));
        dash.saveConfig();
    }

    public static boolean pageVisibleForSetupProfile(String path) {
        Dash dash = Dash.getInstance();
        String profile = dash == null ? "full" : normalize(dash.getConfig().getString("setup.profile", "full"));
        String page = path == null ? "" : path.split("\\?", 2)[0];
        if ("full".equals(profile)) return true;
        Set<String> light = Set.of("/", "/console", "/players", "/files", "/plugins", "/settings", "/updates");
        if ("minimal".equals(profile)) return light.contains(page);
        return !Set.of("/plugin-browser", "/permissions", "/scheduled-tasks").contains(page);
    }

    /** The page selection of the first setup or of the settings page: minimal, normal or full. */
    public static String setupProfile() {
        Dash dash = Dash.getInstance();
        String profile = dash == null ? "full" : normalize(dash.getConfig().getString("setup.profile", "full"));
        return List.of("minimal", "normal").contains(profile) ? profile : "full";
    }

    public static String featureForPath(String path) {
        if (path == null) return null;
        if (path.startsWith("/api/guardian")) return "guardian";
        if (path.startsWith("/api/autopilot")) return "intelligence";
        if (path.startsWith("/maintenance/staff/")) return "tickets";
        if (path.startsWith("/maintenance/")) return "maintenance";
        if (path.startsWith("/notifications/")) return "notifications";
        if (path.startsWith("/graphs/")) return "graphs";
        return switch (path) {
            case "/staff", "/tickets", "/report" -> "tickets";
            case "/notifications" -> "notifications";
            case "/graphs" -> "graphs";
            case "/intelligence", "/status" -> "intelligence";
            case "/maintenance", "/doctor" -> "maintenance";
            case "/guardian" -> "guardian";
            default -> null;
        };
    }

    public static String featureForAction(String action) {
        String value = normalize(action);
        if (value.startsWith("intel_")) return "intelligence";
        if (value.startsWith("staff_")) return "tickets";
        if (value.startsWith("guardian_")) return "guardian";
        return switch (value) {
            case "save_notification_settings", "test_notification" -> "notifications";
            case "spark_profile", "doctor_delete_crash", "doctor_mark_reviewed" -> "maintenance";
            default -> null;
        };
    }

    public static boolean defaultEnabled(String feature) {
        return true;
    }

    private static String normalize(String value) {
        return value == null ? "" : value.trim().toLowerCase(Locale.ROOT);
    }
}
