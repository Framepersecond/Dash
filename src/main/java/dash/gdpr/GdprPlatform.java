package dash.gdpr;

import java.util.List;

/**
 * The few facts the data-protection tool needs from the server that are not plain files in the plugin folder: the panel
 * accounts, the ban list and whitelist, and the lock the ticket page synchronises on. One implementation per platform.
 * Platform free.
 */
public interface GdprPlatform {

    /** Panel accounts with their linked player (never passwords or secrets). */
    List<PanelAccountsProvider.Account> panelAccounts();

    /** Access to the ban list and whitelist. */
    ServerListsProvider.Access serverLists();

    /** The object the ticket page synchronises on (so an anonymisation cannot lose a ticket edit). */
    default Object ticketLock() {
        return new Object();
    }

    final class Holder {
        private static volatile GdprPlatform current;

        private Holder() {
        }

        public static void install(GdprPlatform platform) {
            current = platform;
        }

        public static void uninstall(GdprPlatform platform) {
            if (current == platform) {
                current = null;
            }
        }

        public static GdprPlatform current() {
            return current;
        }
    }
}
