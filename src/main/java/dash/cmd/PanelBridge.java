package dash.cmd;

import dash.feature.FeatureHost;

/**
 * The two things of the running panel that the in-game commands need and that only the platform's web server owns: the
 * {@link FeatureHost} (permissions, audit, configuration, staff notifications, console command policy) and the link between a
 * player and a panel account. The web server installs them when it starts; without them every command says that the panel
 * is not running.
 */
public final class PanelBridge {
    private PanelBridge() {
    }

    /** Finds the panel account a player is linked to. */
    public interface Link {
        /** The panel user name for the player, or an empty string when the player has no panel account. */
        String linkedUser(String playerName, String playerUuid);

        /** The role name of a panel user ("ADMIN", "MODERATOR", "MAIN_ADMIN"...), or an empty string when unknown. */
        default String roleOf(String panelUser) {
            return "";
        }

        /** Whether this panel user is the main admin. */
        default boolean mainAdmin(String panelUser) {
            return false;
        }

        /** The names of all roles of the panel. */
        default java.util.List<String> roles() {
            return java.util.List.of();
        }
    }

    private static volatile FeatureHost host;
    private static volatile Link link;

    public static void install(FeatureHost featureHost, Link playerLink) {
        host = featureHost;
        link = playerLink;
    }

    public static void uninstall(FeatureHost featureHost) {
        if (host == featureHost) {
            host = null;
            link = null;
        }
    }

    private static volatile java.util.function.IntSupplier alerts = () -> -1;

    /** The source of the "active alerts" number (open Autopilot diagnoses); -1 when the platform has none. */
    public static void alerts(java.util.function.IntSupplier source) {
        alerts = source == null ? () -> -1 : source;
    }

    public static int alertCount() {
        try {
            return alerts.getAsInt();
        } catch (RuntimeException ex) {
            return -1;
        }
    }

    public static FeatureHost host() {
        return host;
    }

    public static Link link() {
        return link;
    }
}
