package dash.community;

import java.util.List;
import java.util.Optional;
import java.util.function.Function;

/**
 * What the community modules (public status page, whitelist applications, ban appeals) need from the server software.
 * Installed by the platform through {@link Holder}; without a platform every answer is "unknown / not available". All
 * methods are safe to call from any thread and do not throw for normal failures.
 */
public interface CommunityPlatform {

    int onlinePlayers();

    int maxPlayers();

    /** Ticks per second over the last minute, or {@code NaN} when the platform cannot tell. */
    double tps();

    /**
     * A current ban of the name: on the name / profile ban list, or ({@code byAddress}) on the address the player used last. A ban of
     * the address also stops everybody else behind it, which staff should know before they lift it.
     */
    record Ban(String reason, long createdMillis, String source, long expiresMillis, boolean byAddress) {
        public Ban(String reason, long createdMillis, String source, long expiresMillis) {
            this(reason, createdMillis, source, expiresMillis, false);
        }
    }

    Optional<Ban> ban(String name);

    boolean whitelistEnabled();

    /** True while the panel's tickets and reports feature is switched on (the player report page follows it). */
    default boolean ticketsEnabled() {
        return true;
    }

    boolean whitelisted(String name);

    /** Adds the player to the whitelist (the same effect as {@code whitelist add}); true on success. */
    boolean whitelistAdd(String name);

    /** Removes the ban of the name (the same effect as {@code pardon}); true when the name was banned and is not any more. */
    boolean pardon(String name);

    /** An action the Autopilot executed (or failed to execute), without any detail. */
    record AutopilotEvent(String id, long atMillis, boolean failed) {
    }

    List<AutopilotEvent> autopilotEvents(long sinceMillis);

    final class Holder {
        private static volatile CommunityPlatform installed;
        private static volatile Function<String, String> joinMessage = name -> null;
        private static volatile java.util.function.Supplier<String> whitelistHint = () -> null;
        private static volatile java.util.function.Supplier<String> appealHint = () -> null;

        private Holder() {
        }

        public static void install(CommunityPlatform platform) {
            installed = platform;
        }

        public static void uninstall(CommunityPlatform platform) {
            if (installed == platform) {
                installed = null;
            }
        }

        public static CommunityPlatform current() {
            return installed;
        }

        /** The applications module registers a function that returns a one-time chat line for a joining player (or null). */
        public static void joinMessages(Function<String, String> supplier) {
            joinMessage = supplier == null ? name -> null : supplier;
        }

        /** The applications module registers the line that tells a non-whitelisted player where to apply (null = nothing). */
        public static void whitelistHint(java.util.function.Supplier<String> supplier) {
            whitelistHint = supplier == null ? () -> null : supplier;
        }

        public static void appealHint(java.util.function.Supplier<String> supplier) {
            appealHint = supplier == null ? () -> null : supplier;
        }

        /** Called by the platform when a non-whitelisted player is refused; the line to show, or null. */
        public static String whitelistHintLine() {
            try {
                return whitelistHint.get();
            } catch (RuntimeException ex) {
                return null;
            }
        }

        /** Called by the platform when a banned player is refused; the line to add, or null. */
        public static String appealHintLine() {
            try {
                return appealHint.get();
            } catch (RuntimeException ex) {
                return null;
            }
        }

        /** Called by the platform when a player joined; the returned line (if any) is sent to that player only. */
        public static String joinMessageFor(String name) {
            try {
                return joinMessage.apply(name);
            } catch (RuntimeException ex) {
                return null;
            }
        }
    }
}
