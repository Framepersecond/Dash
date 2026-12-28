package dash.security;

import dash.bridge.BridgeSecurity;

import java.nio.charset.StandardCharsets;
import java.util.HexFormat;
import java.util.Locale;
import java.util.Map;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;

/**
 * Checks the signed sign-on link of NeoDash, the same way for both entry points (/sso and the signed query on any page).
 * The signature is an HMAC with the shared bridge secret over {@code <lower-case user>:<unix seconds>}; the optional grant
 * also covers the role. Platform free.
 */
public final class SsoSignature {
    /** How far the timestamp may be away from this server's clock, in either direction. */
    public static final long MAX_AGE_SECONDS = 300L;
    /** A link stamped slightly in the future stays valid for up to twice the age, so used ones are remembered that long. */
    static final long REMEMBER_MILLIS = 2 * MAX_AGE_SECONDS * 1000L;

    public enum Status { OK, INVALID, EXPIRED, REPLAYED }

    public enum Grant { ABSENT, VALID, BROKEN }

    private SsoSignature() {
    }

    /** The form of a NeoDash user name that is signed. Two names that only differ in case are the same person. */
    public static String canonicalName(String user) {
        return user == null ? "" : user.trim().toLowerCase(Locale.ROOT);
    }

    /** Checks and uses up one link; {@code used} is the replay memory shared by all entry points. */
    public static Status verify(String user, String timestamp, String signature, String secret, long nowMillis, Map<String, Long> used) {
        String name = canonicalName(user);
        if (name.isEmpty() || timestamp == null || signature == null || secret == null || secret.isBlank()) {
            return Status.INVALID;
        }
        long stamp;
        try {
            stamp = Long.parseLong(timestamp);
        } catch (NumberFormatException ex) {
            return Status.INVALID;
        }
        long now = Math.floorDiv(nowMillis, 1000L);
        if (stamp < now - MAX_AGE_SECONDS || stamp > now + MAX_AGE_SECONDS) {
            return Status.EXPIRED;
        }
        String provided = BridgeSecurity.normalizeHex(signature);
        if (!matches(name + ":" + timestamp, provided, secret)) {
            return Status.INVALID;
        }
        used.values().removeIf(at -> nowMillis - at > REMEMBER_MILLIS);
        return used.putIfAbsent(provided, nowMillis) == null ? Status.OK : Status.REPLAYED;
    }

    /** The second signature, with which NeoDash vouches for a role. */
    public static Grant grant(String user, String timestamp, String role, String grant, String secret) {
        if ((role == null || role.isBlank()) && (grant == null || grant.isBlank())) {
            return Grant.ABSENT;
        }
        String wanted = role == null ? "" : role.trim().toUpperCase(Locale.ROOT);
        if (grant == null || secret == null || secret.isBlank() || !wanted.matches("[A-Z0-9_.-]{1,64}")) {
            return Grant.BROKEN;
        }
        return matches(canonicalName(user) + ":" + timestamp + ":" + wanted, BridgeSecurity.normalizeHex(grant), secret)
                ? Grant.VALID : Grant.BROKEN;
    }

    /**
     * May the NeoDash addresses of a sign-on link be saved for the whole panel? Only when NeoDash signed them too
     * ({@code ret}), or when they stay on the NeoDash that is already set. The main admin is not asked this.
     */
    public static boolean mayStoreUrls(String user, String timestamp, String masterUrl, String restartUrl, String ret, String secret,
            String storedMasterUrl) {
        String master = masterUrl == null ? "" : masterUrl.trim();
        String restart = restartUrl == null ? "" : restartUrl.trim();
        if (secret != null && !secret.isBlank() && ret != null
                && matches(canonicalName(user) + ":" + timestamp + ":ret:" + master + "\n" + restart, BridgeSecurity.normalizeHex(ret), secret)) {
            return true;
        }
        String known = origin(storedMasterUrl);
        return known != null && (master.isEmpty() || known.equals(origin(master))) && (restart.isEmpty() || known.equals(origin(restart)));
    }

    /** scheme://host:port in lower case, or null when the address is not a plain web address. */
    private static String origin(String url) {
        try {
            java.net.URI uri = new java.net.URI(url == null ? "" : url.trim());
            String scheme = uri.getScheme() == null ? "" : uri.getScheme().toLowerCase(Locale.ROOT);
            if (uri.getHost() == null || uri.getRawUserInfo() != null || !(scheme.equals("http") || scheme.equals("https"))) {
                return null;
            }
            int port = uri.getPort() >= 0 ? uri.getPort() : scheme.equals("https") ? 443 : 80;
            return scheme + "://" + uri.getHost().toLowerCase(Locale.ROOT) + ":" + port;
        } catch (java.net.URISyntaxException ex) {
            return null;
        }
    }

    private static boolean matches(String payload, String provided, String secret) {
        String expected = hmacHex(payload, secret.trim());
        return expected != null && provided != null && provided.length() == expected.length()
                && BridgeSecurity.equalsConstantTime(expected, provided);
    }

    private static String hmacHex(String payload, String secret) {
        try {
            Mac mac = Mac.getInstance("HmacSHA256");
            mac.init(new SecretKeySpec(secret.getBytes(StandardCharsets.UTF_8), "HmacSHA256"));
            return HexFormat.of().formatHex(mac.doFinal(payload.getBytes(StandardCharsets.UTF_8)));
        } catch (java.security.GeneralSecurityException | IllegalArgumentException ex) {
            return null;
        }
    }
}
