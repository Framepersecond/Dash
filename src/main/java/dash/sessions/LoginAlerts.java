package dash.sessions;

import dash.feature.FeatureHost;

/**
 * Where a sign-in from a new device or a new country is reported besides the panel itself (which always shows it on the
 * Sessions page and writes the audit log): the Discord event {@code security} (off by default) and a chat line to the
 * operators in game (on by default where the platform has a game). Texts that leave the panel never carry a full address
 * (IPv4 ends in {@code .x}, IPv6 is cut to its /48) and never a secret. Platform free.
 */
public final class LoginAlerts {
    public static final String KEY_DISCORD = "features.sessions.login-alerts.discord";
    public static final String KEY_INGAME = "features.sessions.login-alerts.ingame";
    public static final String KEY_COUNTRY = "features.sessions.login-alerts.country";

    /** {@code country}: use Cloudflare's country header (no third party is asked). */
    public record Settings(boolean discord, boolean ingame, boolean country) {
        public static final Settings DEFAULTS = new Settings(false, true, true);

        public static Settings from(FeatureHost host) {
            if (host == null) {
                return DEFAULTS;
            }
            return new Settings(host.configBoolean(KEY_DISCORD, DEFAULTS.discord()), host.configBoolean(KEY_INGAME, DEFAULTS.ingame()),
                    host.configBoolean(KEY_COUNTRY, DEFAULTS.country()));
        }
    }

    /** One sign-in worth reporting. {@code country} may be empty. */
    public record Event(String user, boolean admin, boolean newDevice, boolean newCountry, String device, String country, String ip) {
    }

    private LoginAlerts() {
    }

    /** An address for texts that leave the panel: {@code 203.0.113.x}, {@code 2001:db8:1::/48}, or "unknown". */
    public static String maskIp(String ip) {
        String coarse = DeviceInfo.coarseIp(ip);
        if (coarse.endsWith(".0/24")) {
            return coarse.substring(0, coarse.length() - ".0/24".length()) + ".x";
        }
        return coarse;
    }

    public static String title(Event e) {
        return e.newDevice() ? "New device signed in" : "Sign-in from a new country";
    }

    /** The text for Discord and the in-game line. */
    public static String text(Event e) {
        StringBuilder out = new StringBuilder();
        out.append(e.admin() ? "Admin " : "").append(plain(e.user()));
        if (e.newDevice() && e.newCountry()) {
            out.append(" signed in from a new device in a new country: ");
        } else if (e.newDevice()) {
            out.append(" signed in from a new device: ");
        } else {
            out.append(" signed in from a new country: ");
        }
        out.append(plain(e.device()));
        if (!e.country().isEmpty()) {
            out.append(", country ").append(e.country());
        }
        out.append(", address ").append(maskIp(e.ip())).append('.');
        return out.toString();
    }

    /** Names come from the panel's own account list; still, nothing that could ping or format in a chat client. */
    private static String plain(String text) {
        if (text == null) {
            return "";
        }
        StringBuilder out = new StringBuilder(Math.min(text.length(), 64));
        for (int i = 0; i < text.length() && out.length() < 64; i++) {
            char c = text.charAt(i);
            out.append(Character.isISOControl(c) || "@`*_~|<>§".indexOf(c) >= 0 ? ' ' : c);
        }
        return out.toString().trim();
    }
}
