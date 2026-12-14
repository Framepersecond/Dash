package dash.security;

import java.net.URI;
import java.util.regex.Pattern;

/**
 * Small, platform independent validators for values that arrive from forms and APIs. They exist so that every
 * handler applies the same rules instead of trusting the limits the browser form happens to have.
 */
public final class InputRules {
    private static final Pattern PLAYER_NAME = Pattern.compile("[A-Za-z0-9_.]{1,16}");
    private static final Pattern HOST = Pattern.compile("[A-Za-z0-9.\\-:\\[\\]]{1,253}");

    private InputRules() {
    }

    /** Java and Bedrock (Floodgate prefix ".") player names: letters, digits, underscore, dot, at most 16 characters. */
    public static boolean isPlayerName(String value) {
        return value != null && PLAYER_NAME.matcher(value).matches();
    }

    public static boolean hasControlChars(String value) {
        if (value == null) {
            return false;
        }
        for (int i = 0; i < value.length(); i++) {
            char c = value.charAt(i);
            if (Character.isISOControl(c) || c == ' ' || c == ' ') {
                return true;
            }
        }
        return false;
    }

    /** Removes control characters, trims and bounds the length. Never returns null. */
    public static String cleanLine(String value, int max) {
        if (value == null) {
            return "";
        }
        StringBuilder out = new StringBuilder(Math.min(value.length(), max));
        for (int i = 0; i < value.length() && out.length() < max; i++) {
            char c = value.charAt(i);
            if (!Character.isISOControl(c) && c != ' ' && c != ' ') {
                out.append(c);
            }
        }
        return out.toString().trim();
    }

    /** A host name or IP literal as used in server-ip: no scheme, no path, no whitespace. */
    public static boolean isHostLike(String value) {
        return value != null && HOST.matcher(value).matches();
    }

    /**
     * Validates an http(s) URL. Returns null when the value is acceptable (an empty value is acceptable unless
     * {@code required}), otherwise a short reason.
     */
    public static String httpUrlProblem(String value, boolean required) {
        if (value == null || value.isBlank()) {
            return required ? "is required" : null;
        }
        String trimmed = value.trim();
        if (trimmed.length() > 2048) {
            return "is too long";
        }
        if (hasControlChars(trimmed) || trimmed.indexOf(' ') >= 0) {
            return "contains invalid characters";
        }
        try {
            URI uri = new URI(trimmed);
            String scheme = uri.getScheme();
            if (scheme == null || !(scheme.equalsIgnoreCase("http") || scheme.equalsIgnoreCase("https"))) {
                return "must start with http:// or https://";
            }
            if (uri.getHost() == null || uri.getHost().isBlank()) {
                return "needs a host name";
            }
        } catch (Exception ex) {
            return "is not a valid URL";
        }
        return null;
    }

    /** Parses a whole-number setting and enforces its range. Returns null when invalid. */
    public static Integer parseIntInRange(String value, int min, int max) {
        if (value == null) {
            return null;
        }
        String trimmed = value.trim();
        if (!trimmed.matches("[0-9]{1,9}")) {
            return null;
        }
        int parsed = Integer.parseInt(trimmed);
        return parsed < min || parsed > max ? null : parsed;
    }
}
