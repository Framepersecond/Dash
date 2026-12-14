package dash.maintenance;

import java.util.List;

/**
 * What maintenance mode needs from the server software (Paper: Bukkit). Installed through {@link Holder}; the engine is
 * platform free. All methods are safe to call from any thread and never throw for a normal failure.
 */
public interface MaintenancePlatform {

    /** An online player. */
    record Person(String name, String uuid) {
    }

    boolean whitelistEnabled();

    /** Switches the whitelist on or off. The list of names is never touched. */
    void setWhitelist(boolean on);

    /** The server list text (MOTD) as it is shown today, without any override of this module. */
    String currentMotd();

    /** Shows {@code text} (with {@code &} colour codes and {@code \n}) in the server list until cleared; {@code null} clears. */
    void setMotdOverride(String text);

    List<Person> onlinePlayers();

    /**
     * The player may stay and join during maintenance: permission {@code dash.maintenance.bypass}, or (when
     * {@code linkedPlayersStay}) the linked player of a panel user.
     */
    boolean isStaff(String name, String uuid, boolean linkedPlayersStay);

    /** Disconnects the player with a polite message. */
    void kick(String name, String message);

    /** Chat line to everybody online; {@code &} colour codes are translated. */
    void announce(String chat);

    final class Holder {
        private static volatile MaintenancePlatform installed;

        private Holder() {
        }

        public static void install(MaintenancePlatform platform) {
            installed = platform;
        }

        public static void uninstall(MaintenancePlatform platform) {
            if (installed == platform) {
                installed = null;
            }
        }

        public static MaintenancePlatform current() {
            return installed;
        }
    }
}
