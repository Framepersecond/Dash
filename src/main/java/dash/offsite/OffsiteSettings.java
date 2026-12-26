package dash.offsite;

import dash.feature.FeatureHost;

/** The offsite settings (config.yml keys below {@code features.offsite.}); credentials are not part of it. Platform free. */
public record OffsiteSettings(boolean enabled, String target, String folderPath, String s3Endpoint, String s3Region, String s3Bucket,
        String s3Prefix, String s3AccessKey, boolean s3PathStyle, String driveFolderId, String driveWay, String mode, int intervalHours, int keepLast,
        int keepDays, long bandwidthKbps, boolean notifyOnFailure, boolean testEnabled, int testIntervalDays, long testDiskLimitMb,
        boolean confirmedStored, String driveApiBase, String driveTokenUrl, long partSizeKb, long driveChunkKb) {

    public static final String PREFIX = "features.offsite.";
    public static final String TARGET_FOLDER = "folder";
    public static final String TARGET_S3 = "s3";
    public static final String TARGET_DRIVE = "drive";
    /** Drive through the Google account of the owner. */
    public static final String WAY_GOOGLE = "google";
    /** Drive through a service account and a shared drive (Google Workspace). */
    public static final String WAY_SERVICE = "service";
    public static final String MODE_AFTER = "after-backup";
    public static final String MODE_INTERVAL = "interval";

    public static OffsiteSettings read(FeatureHost host) {
        return new OffsiteSettings(
                host.configBoolean(PREFIX + "enabled", false),
                choice(host.configString(PREFIX + "target", ""), "", TARGET_FOLDER, TARGET_S3, TARGET_DRIVE),
                host.configString(PREFIX + "folder.path", ""),
                host.configString(PREFIX + "s3.endpoint", ""),
                host.configString(PREFIX + "s3.region", "us-east-1"),
                host.configString(PREFIX + "s3.bucket", ""),
                host.configString(PREFIX + "s3.prefix", ""),
                host.configString(PREFIX + "s3.access-key", ""),
                host.configBoolean(PREFIX + "s3.path-style", true),
                host.configString(PREFIX + "drive.folder-id", ""),
                // an installation from before the Google sign-in has a folder id and no way: it keeps its service account
                choice(host.configString(PREFIX + "drive.way", ""), host.configString(PREFIX + "drive.folder-id", "").isBlank() ? WAY_GOOGLE : WAY_SERVICE, WAY_GOOGLE, WAY_SERVICE),
                choice(host.configString(PREFIX + "mode", MODE_AFTER), MODE_AFTER, MODE_AFTER, MODE_INTERVAL),
                (int) clamp(host.configLong(PREFIX + "interval-hours", 24), 1, 168),
                (int) clamp(host.configLong(PREFIX + "keep-last", 7), 0, 365),
                (int) clamp(host.configLong(PREFIX + "keep-days", 0), 0, 3650),
                clamp(host.configLong(PREFIX + "bandwidth-kbps", 0), 0, 1_000_000),
                host.configBoolean(PREFIX + "notify-on-failure", true),
                host.configBoolean(PREFIX + "test.enabled", false),
                (int) clamp(host.configLong(PREFIX + "test.interval-days", 7), 1, 90),
                clamp(host.configLong(PREFIX + "test.disk-limit-mb", 2048), 64, 1_048_576),
                host.configBoolean(PREFIX + "passphrase-confirmed", false),
                host.configString(PREFIX + "test.drive-api-base", ""),
                host.configString(PREFIX + "test.drive-token-url", ""),
                clamp(host.configLong(PREFIX + "test.part-size-kb", 0), 0, 1_048_576),
                clamp(host.configLong(PREFIX + "test.drive-chunk-kb", 0), 0, 1_048_576));
    }

    private static String choice(String value, String fallback, String... allowed) {
        String v = value == null ? "" : value.trim().toLowerCase(java.util.Locale.ROOT);
        for (String a : allowed) {
            if (a.equals(v)) {
                return v;
            }
        }
        return fallback;
    }

    private static long clamp(long value, long min, long max) {
        return Math.max(min, Math.min(max, value));
    }

    /** True when the copies go to Drive with the owner's own Google account. */
    boolean googleAccount() {
        return TARGET_DRIVE.equals(target) && WAY_GOOGLE.equals(driveWay);
    }

    public String targetLabel() {
        return switch (target) {
            case TARGET_FOLDER -> "Local or NAS folder";
            case TARGET_S3 -> "S3-compatible storage";
            case TARGET_DRIVE -> "Google Drive";
            default -> "Not chosen";
        };
    }

    /** Masks an identifier for display: the first and last characters stay, the middle becomes dots. */
    public static String mask(String value) {
        if (value == null || value.isBlank()) {
            return "";
        }
        String v = value.trim();
        if (v.length() <= 8) {
            return "••••";
        }
        return v.substring(0, 4) + "••••" + v.substring(v.length() - 4);
    }
}
