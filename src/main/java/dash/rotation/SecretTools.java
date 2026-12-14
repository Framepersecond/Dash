package dash.rotation;

import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.util.Base64;
import java.util.Locale;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * Small pure helpers of the secret rotation wizard: secret generation and format, fingerprints, the NeoDash link read
 * from {@code bridge.master_url}, and the Discord webhook URL rule. Platform free, no I/O.
 */
public final class SecretTools {
    /** What the bridge endpoints on both sides accept ({@code /api/bridge/rotate-secret}). */
    public static final Pattern SECRET_FORMAT = Pattern.compile("[A-Za-z0-9_-]{32,256}");
    /** Random bytes of a generated secret: 48 bytes = 384 bits, 64 URL-safe characters. */
    public static final int SECRET_BYTES = 48;

    private static final SecureRandom RANDOM = new SecureRandom();
    private static final Set<String> WEBHOOK_HOSTS = Set.of("discord.com", "discordapp.com", "canary.discord.com", "ptb.discord.com");
    private static final Pattern WEBHOOK_PATH = Pattern.compile("/api/webhooks/[0-9]{5,25}/[A-Za-z0-9_-]{20,200}");

    private SecretTools() {
    }

    /** A new bridge secret: 48 bytes from {@link SecureRandom}, base64url without padding (64 characters). */
    public static String newSecret() {
        byte[] bytes = new byte[SECRET_BYTES];
        RANDOM.nextBytes(bytes);
        return Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
    }

    public static boolean validSecret(String secret) {
        return secret != null && SECRET_FORMAT.matcher(secret).matches() && !"your-super-secret-key".equals(secret);
    }

    /**
     * The fingerprint both panels show for a secret (first 16 hex characters of its SHA-256, the format NeoDash and the
     * Dash operations page already use), or "Not configured". Never reversible to the secret.
     */
    public static String fingerprint(String secret) {
        String value = secret == null ? "" : secret.trim();
        if (value.isEmpty()) {
            return "Not configured";
        }
        try {
            byte[] digest = MessageDigest.getInstance("SHA-256").digest(value.getBytes(StandardCharsets.UTF_8));
            StringBuilder hex = new StringBuilder();
            for (int i = 0; i < 8; i++) {
                hex.append(Character.forDigit((digest[i] >> 4) & 0xF, 16)).append(Character.forDigit(digest[i] & 0xF, 16));
            }
            return hex.toString();
        } catch (Exception ex) {
            return "unavailable";
        }
    }

    // ------------------------------------------------------------------ NeoDash link

    /** The NeoDash instance this panel is linked to: its origin and the server id NeoDash knows this panel by. */
    public record NeoDashLink(String origin, long serverId) {
    }

    /**
     * Reads {@code bridge.master_url} (for example {@code http://127.0.0.1:18095/server?id=1&native=1}). Returns null when
     * it is empty, not http(s), has user info, or carries no positive {@code id}: then there is nothing to push to.
     */
    public static NeoDashLink parseMasterUrl(String masterUrl) {
        if (masterUrl == null || masterUrl.isBlank()) {
            return null;
        }
        try {
            URI uri = URI.create(masterUrl.trim());
            String scheme = uri.getScheme() == null ? "" : uri.getScheme().toLowerCase(Locale.ROOT);
            if (!scheme.equals("http") && !scheme.equals("https") || uri.getHost() == null || uri.getRawUserInfo() != null) {
                return null;
            }
            long id = 0;
            String query = uri.getRawQuery();
            if (query != null) {
                for (String pair : query.split("&")) {
                    if (pair.startsWith("id=") || pair.startsWith("server_id=")) {
                        try {
                            id = Long.parseLong(pair.substring(pair.indexOf('=') + 1));
                        } catch (NumberFormatException ignored) {
                            id = 0;
                        }
                        break;
                    }
                }
            }
            if (id <= 0) {
                return null;
            }
            String host = uri.getHost().contains(":") && !uri.getHost().startsWith("[") ? "[" + uri.getHost() + "]" : uri.getHost();
            return new NeoDashLink(scheme + "://" + host + (uri.getPort() > 0 ? ":" + uri.getPort() : ""), id);
        } catch (IllegalArgumentException ex) {
            return null;
        }
    }

    // ------------------------------------------------------------------ Discord webhooks

    /**
     * Null when {@code url} is a Discord webhook URL ({@code https://discord.com/api/webhooks/<id>/<token>}; the official
     * Discord host names canary/ptb/discordapp are accepted like everywhere else in the panel), else the reason.
     */
    public static String webhookProblem(String url) {
        if (url == null || url.isBlank()) {
            return "Enter the new webhook URL.";
        }
        String value = url.trim();
        if (value.length() > 400 || value.chars().anyMatch(c -> c < 0x21 || c > 0x7e)) {
            return "The URL contains characters a webhook URL never has.";
        }
        try {
            URI uri = URI.create(value);
            String host = uri.getHost() == null ? "" : uri.getHost().toLowerCase(Locale.ROOT);
            if (!"https".equalsIgnoreCase(uri.getScheme()) || !WEBHOOK_HOSTS.contains(host)
                    || uri.getPort() != -1 && uri.getPort() != 443 || uri.getRawUserInfo() != null || uri.getRawFragment() != null
                    || uri.getRawQuery() != null) {
                return "Only Discord webhook URLs (https://discord.com/api/webhooks/...) are allowed.";
            }
            if (uri.getRawPath() == null || !WEBHOOK_PATH.matcher(uri.getRawPath()).matches()) {
                return "This is not a complete Discord webhook URL (https://discord.com/api/webhooks/<id>/<token>).";
            }
            return null;
        } catch (IllegalArgumentException ex) {
            return "Only Discord webhook URLs (https://discord.com/api/webhooks/...) are allowed.";
        }
    }

    /** {@code https://discord.com/api/webhooks/1234…/••••abcd}: the token is never shown, the id only shortened. */
    public static String maskWebhook(String url) {
        if (url == null || url.isBlank()) {
            return "";
        }
        String value = url.trim();
        int marker = value.indexOf("/api/webhooks/");
        if (marker < 0) {
            return "••••";
        }
        String rest = value.substring(marker + "/api/webhooks/".length());
        int slash = rest.indexOf('/');
        String id = slash < 0 ? rest : rest.substring(0, slash);
        String token = slash < 0 ? "" : rest.substring(slash + 1);
        int q = token.indexOf('?');
        if (q >= 0) {
            token = token.substring(0, q);
        }
        String shortId = id.length() > 6 ? id.substring(0, 6) + "…" : id;
        return value.substring(0, marker) + "/api/webhooks/" + shortId + "/••••" + (token.length() >= 8 ? token.substring(token.length() - 4) : "");
    }
}
