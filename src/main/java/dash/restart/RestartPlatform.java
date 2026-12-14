package dash.restart;

import java.util.Optional;

/**
 * What the restart module needs from the server software (Paper: Bukkit; the mods later: their own server). Installed by
 * the platform through {@link Holder}; the module is platform free and answers "not available" without one.
 */
public interface RestartPlatform {

    /** Players online right now. */
    int onlinePlayers();

    /**
     * Tells the players: a chat line and, when {@code title} is not blank, a title with {@code subtitle}. Colour codes
     * written as {@code &} are translated by the platform. Never throws.
     */
    void announce(String chat, String title, String subtitle);

    /**
     * Restarts the server through the panel's own restart mechanism (the call the restart button uses). Returns false
     * when it could not even be scheduled. The call returns before the server goes down.
     */
    boolean restart(String actor);

    /** The quietest hour the Intelligence module learned from player joins, if it has an answer. */
    Optional<QuietWindow> suggestedWindow();

    /** Day name (English, upper case), hour of day (0-23), how sure the learning is (0-1) and a sentence for people. */
    record QuietWindow(String day, int hour, double confidence, String message) {
    }

    final class Holder {
        private static volatile RestartPlatform installed;

        private Holder() {
        }

        public static void install(RestartPlatform platform) {
            installed = platform;
        }

        public static void uninstall(RestartPlatform platform) {
            if (installed == platform) {
                installed = null;
            }
        }

        public static RestartPlatform current() {
            return installed;
        }
    }
}
