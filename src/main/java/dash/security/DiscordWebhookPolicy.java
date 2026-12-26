package dash.security;

import java.net.URI;
import java.util.Locale;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * Only Discord HTTPS webhook URLs: {@code https://<discord host>/api/webhooks/<id>/<token>}, also with an API version
 * ({@code /api/v10/webhooks/...}) as Discord shows it in some places. The host list, the scheme and the port stay strict.
 */
public final class DiscordWebhookPolicy {
    private static final Set<String> ALLOWED_HOSTS = Set.of(
            "discord.com", "discordapp.com", "canary.discord.com", "ptb.discord.com");
    /** {@code /api/webhooks/} or {@code /api/v<1-3 digits>/webhooks/}, followed by at least one more character. */
    private static final Pattern PATH = Pattern.compile("^/api/(?:v[0-9]{1,3}/)?webhooks/[^/].*$");

    private DiscordWebhookPolicy() {
    }

    public static URI requireAllowed(String value) {
        try {
            URI uri = URI.create(value == null ? "" : value.trim());
            String host = uri.getHost() == null ? "" : uri.getHost().toLowerCase(Locale.ROOT);
            String path = uri.getRawPath() == null ? "" : uri.getRawPath();
            if (!"https".equalsIgnoreCase(uri.getScheme()) || !ALLOWED_HOSTS.contains(host)
                    || uri.getPort() != -1 && uri.getPort() != 443
                    || uri.getUserInfo() != null || uri.getFragment() != null
                    || !PATH.matcher(path).matches() || path.contains("/../") || path.contains("/./")) {
                throw new IllegalArgumentException("Only Discord HTTPS webhook URLs are allowed.");
            }
            return uri;
        } catch (IllegalArgumentException e) {
            throw new IllegalArgumentException("Only Discord HTTPS webhook URLs are allowed.");
        }
    }

    public static boolean isAllowed(String value) {
        try {
            requireAllowed(value);
            return true;
        } catch (IllegalArgumentException ignored) {
            return false;
        }
    }
}
