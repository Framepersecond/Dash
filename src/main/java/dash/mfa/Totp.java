package dash.mfa;

import java.nio.ByteBuffer;
import java.security.GeneralSecurityException;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.nio.charset.StandardCharsets;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;

/** RFC 6238 time based one-time passwords (HMAC-SHA-1, 6 digits, 30 second steps), platform free. */
public final class Totp {
    public static final int STEP_SECONDS = 30;
    public static final int DIGITS = 6;
    /** Accepted clock drift in steps (one step either side). */
    public static final int WINDOW = 1;

    private static final SecureRandom RANDOM = new SecureRandom();

    private Totp() {
    }

    public static byte[] newSecret() {
        byte[] raw = new byte[20];
        RANDOM.nextBytes(raw);
        return raw;
    }

    public static long stepAt(long epochMillis) {
        return Math.floorDiv(epochMillis, STEP_SECONDS * 1000L);
    }

    /** Code of one time step (HOTP of the step counter). */
    public static String code(byte[] secret, long step) {
        return code(secret, step, DIGITS, "HmacSHA1");
    }

    /** Generic form used by the RFC 6238 test vectors (SHA-1, SHA-256, SHA-512, 8 digits). */
    public static String code(byte[] secret, long step, int digits, String hmac) {
        try {
            Mac mac = Mac.getInstance(hmac);
            mac.init(new SecretKeySpec(secret, hmac));
            byte[] h = mac.doFinal(ByteBuffer.allocate(8).putLong(step).array());
            int offset = h[h.length - 1] & 0x0F;
            int binary = ((h[offset] & 0x7F) << 24) | ((h[offset + 1] & 0xFF) << 16)
                    | ((h[offset + 2] & 0xFF) << 8) | (h[offset + 3] & 0xFF);
            long mod = 1;
            for (int i = 0; i < digits; i++) {
                mod *= 10;
            }
            return String.format("%0" + digits + "d", binary % mod);
        } catch (GeneralSecurityException ex) {
            throw new IllegalStateException(ex);
        }
    }

    /**
     * Checks a user supplied code against the steps now-1..now+1.
     *
     * @param lastUsedStep the highest step already accepted for this secret (replay protection); a code of a step
     *                     less than or equal to it is refused
     * @return the accepted step, or -1 when the code is wrong, malformed or replayed
     */
    public static long verify(byte[] secret, String input, long nowMillis, long lastUsedStep) {
        if (input == null) {
            return -1;
        }
        String normalized = input.replaceAll("[\s-]", "");
        if (normalized.length() != DIGITS) {
            return -1;
        }
        for (int i = 0; i < normalized.length(); i++) {
            if (normalized.charAt(i) < '0' || normalized.charAt(i) > '9') {
                return -1;
            }
        }
        long now = stepAt(nowMillis);
        long accepted = -1;
        // Every step is evaluated (no early exit) so the timing does not tell which step matched.
        for (long step = now - WINDOW; step <= now + WINDOW; step++) {
            boolean equal = MessageDigest.isEqual(code(secret, step).getBytes(StandardCharsets.US_ASCII),
                    normalized.getBytes(StandardCharsets.US_ASCII));
            if (equal && step > lastUsedStep && step > accepted) {
                accepted = step;
            }
        }
        return accepted;
    }

    /** {@code otpauth://} URI for authenticator apps. */
    public static String otpauthUri(String issuer, String account, byte[] secret) {
        String label = enc(issuer) + ":" + enc(account);
        return "otpauth://totp/" + label + "?secret=" + Base32.encode(secret) + "&issuer=" + enc(issuer)
                + "&algorithm=SHA1&digits=" + DIGITS + "&period=" + STEP_SECONDS;
    }

    private static String enc(String value) {
        return java.net.URLEncoder.encode(value, StandardCharsets.UTF_8).replace("+", "%20");
    }
}
