package dash.community;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.util.Base64;
import java.util.function.LongSupplier;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;

/**
 * Anti-abuse for public forms without any external CAPTCHA service: a stateless signed form token (CSRF protection and
 * time trap in one), plus the honeypot rule. The token is {@code issuedAtMillis.nonce.mac}; the mac covers the purpose
 * (a token of one form never works on another) and the issue time. A submission is refused when the token is missing,
 * forged, belongs to another form, is older than the maximum age (the page must be reloaded) or younger than the minimum
 * age (a script posted faster than a person can type). The secret lives only in memory: after a restart old forms ask the
 * visitor to reload the page. Platform free.
 */
public final class FormGuard {
    public enum Verdict {
        OK, MISSING, INVALID, TOO_FAST, EXPIRED, HONEYPOT
    }

    private static final SecureRandom RANDOM = new SecureRandom();

    private final byte[] secret;
    private final LongSupplier clock;
    private final long minAgeMillis;
    private final long maxAgeMillis;

    public FormGuard(LongSupplier clock, long minAgeMillis, long maxAgeMillis) {
        this(randomSecret(), clock, minAgeMillis, maxAgeMillis);
    }

    public FormGuard(byte[] secret, LongSupplier clock, long minAgeMillis, long maxAgeMillis) {
        this.secret = secret.clone();
        this.clock = clock;
        this.minAgeMillis = Math.max(0, minAgeMillis);
        this.maxAgeMillis = Math.max(this.minAgeMillis + 1000, maxAgeMillis);
    }

    private static byte[] randomSecret() {
        byte[] bytes = new byte[32];
        RANDOM.nextBytes(bytes);
        return bytes;
    }

    /** A fresh token for the form {@code purpose}. */
    public String issue(String purpose) {
        byte[] nonce = new byte[9];
        RANDOM.nextBytes(nonce);
        String body = clock.getAsLong() + "." + Base64.getUrlEncoder().withoutPadding().encodeToString(nonce);
        return body + "." + mac(purpose, body);
    }

    /** Checks the token and the honeypot field value (must be empty). */
    public Verdict check(String purpose, String token, String honeypot) {
        if (honeypot != null && !honeypot.isBlank()) {
            return Verdict.HONEYPOT;
        }
        if (token == null || token.isBlank()) {
            return Verdict.MISSING;
        }
        if (token.length() > 120) {
            return Verdict.INVALID;
        }
        String[] parts = token.split("\\.", -1);
        if (parts.length != 3) {
            return Verdict.INVALID;
        }
        long issued;
        try {
            issued = Long.parseLong(parts[0]);
        } catch (NumberFormatException ex) {
            return Verdict.INVALID;
        }
        String expected = mac(purpose, parts[0] + "." + parts[1]);
        if (!MessageDigest.isEqual(expected.getBytes(StandardCharsets.US_ASCII), parts[2].getBytes(StandardCharsets.US_ASCII))) {
            return Verdict.INVALID;
        }
        long age = clock.getAsLong() - issued;
        if (age < 0 || age < minAgeMillis) {
            return Verdict.TOO_FAST;
        }
        if (age > maxAgeMillis) {
            return Verdict.EXPIRED;
        }
        return Verdict.OK;
    }

    private String mac(String purpose, String body) {
        try {
            Mac mac = Mac.getInstance("HmacSHA256");
            mac.init(new SecretKeySpec(secret, "HmacSHA256"));
            mac.update((purpose + "|" + body).getBytes(StandardCharsets.UTF_8));
            return Base64.getUrlEncoder().withoutPadding().encodeToString(mac.doFinal()).substring(0, 32);
        } catch (java.security.GeneralSecurityException ex) {
            throw new IllegalStateException("HmacSHA256 unavailable", ex);
        }
    }

    /** What to tell the visitor for a refused token (forged tokens get the generic text). */
    public static String message(Verdict verdict) {
        return switch (verdict) {
            case TOO_FAST -> "That was very fast. Please wait a few seconds and send the form again.";
            case EXPIRED -> "This form was open for too long. Please reload the page and fill it in again.";
            case OK -> "";
            default -> "The form could not be verified. Please reload the page and try again.";
        };
    }
}
