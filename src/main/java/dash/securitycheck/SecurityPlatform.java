package dash.securitycheck;

/**
 * Platform facts the security check and the login alerts need and that only the panel's own platform layer knows: the
 * panel version, the cached result of the existing update check (never a new network call) and a chat line to the
 * operators in game. Installed once by the web server; absent in tests and on platforms without a game. Platform free.
 */
public interface SecurityPlatform {

    /** The running panel version, e.g. {@code 5.2.0}, or "". */
    String panelVersion();

    /** Whether the panel's own update check is switched on. */
    boolean updateCheckEnabled();

    /** Epoch millis of the last finished update check, 0 when none ran yet. */
    long lastUpdateCheck();

    /** Short reason the last update check failed, or "". */
    String lastUpdateError();

    /** True when the last known release (cached, no network) is newer than the running panel. */
    boolean updateAvailable();

    /** The latest known release from the cache, or "" when the platform does not keep it. */
    default String latestKnownVersion() {
        return "";
    }

    /** The port the panel listens on, or 0 when the module should read it from the configuration. */
    default int panelPort() {
        return 0;
    }

    /** One chat line to the operators in game; best effort, never throws. Platforms without a game do nothing. */
    default void notifyOps(String line) {
    }

    final class Holder {
        private static volatile SecurityPlatform installed;

        private Holder() {
        }

        public static void install(SecurityPlatform platform) {
            installed = platform;
        }

        public static void uninstall(SecurityPlatform platform) {
            if (installed == platform) {
                installed = null;
            }
        }

        public static SecurityPlatform current() {
            return installed;
        }
    }
}
