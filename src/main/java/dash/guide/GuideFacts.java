package dash.guide;

/**
 * Facts about the running server that only the platform can tell (everything else the guide reads through the feature host and
 * the platform-free services). Every method has a safe "I do not know" answer, so a platform that does not implement a fact
 * simply shows that step without an automatic check mark.
 */
public interface GuideFacts {

    /** True when the server whitelist is switched on, false when it is off, null when this platform cannot tell. */
    default Boolean whitelistEnforced() {
        return null;
    }

    /** How many Discord webhooks are configured, or -1 when this platform cannot tell. */
    default int discordWebhooks() {
        return -1;
    }

    /** What a restart does: "bridge" (a linked NeoDash), "script" (restart script found) or "stop-only"; "" when unknown. */
    default String restartMode() {
        return "";
    }

    // ------------------------------------------------------------------ what the setup assistant may change
    // A platform that cannot do one of these keeps the default; the assistant then leaves that question out.

    /** Switches the server whitelist. */
    default void whitelist(boolean on) {
        throw new UnsupportedOperationException();
    }

    /** Hours between two automatic backups, 0 when they are off, -1 when this platform cannot tell. */
    default int backupHours() {
        return -1;
    }

    default void backupHours(int hours) {
        throw new UnsupportedOperationException();
    }

    /** The page selection ("minimal", "normal", "full"), null when this platform has none. */
    default String menu() {
        return null;
    }

    default void menu(String profile) {
        throw new UnsupportedOperationException();
    }

    /** The feature switches a page selection sets, with their current values. */
    default java.util.Map<String, Boolean> menuFlags() {
        return java.util.Map.of();
    }

    default boolean webhookAllowed(String url) {
        return false;
    }

    /** Adds a Discord webhook; false when it is there already. */
    default boolean addWebhook(String url, java.util.List<String> events) {
        return false;
    }

    default void removeWebhook(String url) {
    }

    /** The facts of the running platform; an object that knows nothing until the server installs its own. */
    final class Holder {
        private static final GuideFacts NONE = new GuideFacts() {
        };
        private static volatile GuideFacts current = NONE;

        private Holder() {
        }

        public static GuideFacts current() {
            return current;
        }

        public static void install(GuideFacts facts) {
            current = facts == null ? NONE : facts;
        }
    }
}
