package dash.gdpr;

import java.nio.charset.StandardCharsets;
import java.util.Locale;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;

/**
 * Keyed pseudonyms: the token that replaces a person in anonymised records ({@code p-1a2b3c4d}) and the one-way hashes the
 * audit view uses to recognise an erased identifier without storing it. The key is a local secret; without it neither the
 * token nor the hash can be recomputed from a name. Platform free.
 */
public final class Pseudonyms {
    private final byte[] key;

    public Pseudonyms(byte[] key) {
        if (key == null || key.length < 16) {
            throw new IllegalArgumentException("pseudonym key too short");
        }
        this.key = key.clone();
    }

    /** The token of a person: derived from the uuid when known, else from the name. */
    public String token(Subject subject) {
        String identity = subject.hasUuid() ? subject.uuid() : subject.lowerName();
        return "p-" + hmac("subject|" + identity).substring(0, 8);
    }

    /** One-way code of one identifier (a name, a uuid), case-insensitive. */
    public String hash(String identifier) {
        return hmac("identifier|" + (identifier == null ? "" : identifier.strip().toLowerCase(Locale.ROOT)));
    }

    private String hmac(String text) {
        try {
            Mac mac = Mac.getInstance("HmacSHA256");
            mac.init(new SecretKeySpec(key, "HmacSHA256"));
            byte[] out = mac.doFinal(text.getBytes(StandardCharsets.UTF_8));
            StringBuilder hex = new StringBuilder(64);
            for (byte b : out) {
                hex.append(String.format(Locale.ROOT, "%02x", b));
            }
            return hex.toString();
        } catch (java.security.GeneralSecurityException ex) {
            throw new IllegalStateException(ex);
        }
    }
}
