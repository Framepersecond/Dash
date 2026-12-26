package dash.offsite;

import dash.mcp.McpJson;

import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.KeyFactory;
import java.security.PrivateKey;
import java.security.Signature;
import java.security.spec.PKCS8EncodedKeySpec;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * Google service account key handling and the RS256 JWT of the OAuth "JWT bearer" grant, signed with the JDK only.
 * Platform free. The private key never leaves this class except as a signature.
 */
public final class DriveJwt {
    /**
     * The full Drive scope: with {@code drive.file} a service account does not see the folder a person made and shared with it. The
     * account has no files of its own and reaches only what is shared with it.
     */
    public static final String SCOPE = "https://www.googleapis.com/auth/drive";
    public static final String DEFAULT_TOKEN_URL = "https://oauth2.googleapis.com/token";

    private DriveJwt() {
    }

    /** The parts of a service account key file the feature needs. */
    public record ServiceAccount(String clientEmail, PrivateKey privateKey) {
        @Override
        public String toString() {
            return "ServiceAccount[" + clientEmail + "]";
        }
    }

    /** Parses the downloaded JSON key file; throws {@link IllegalArgumentException} with a short reason. */
    public static ServiceAccount parse(String json) {
        Map<String, Object> map;
        try {
            map = McpJson.parseObject(json);
        } catch (RuntimeException ex) {
            throw new IllegalArgumentException("The key file is not valid JSON.");
        }
        Object type = map.get("type");
        if (type != null && !"service_account".equals(String.valueOf(type))) {
            throw new IllegalArgumentException("This is not a service account key (type must be service_account).");
        }
        String email = map.get("client_email") == null ? "" : String.valueOf(map.get("client_email")).trim();
        String pem = map.get("private_key") == null ? "" : String.valueOf(map.get("private_key"));
        if (!email.matches("[A-Za-z0-9._%+-]{1,100}@[A-Za-z0-9.-]{3,100}")) {
            throw new IllegalArgumentException("The key file has no valid client_email.");
        }
        if (!pem.contains("BEGIN PRIVATE KEY")) {
            throw new IllegalArgumentException("The key file has no PKCS#8 private_key.");
        }
        try {
            String body = pem.replace("-----BEGIN PRIVATE KEY-----", "").replace("-----END PRIVATE KEY-----", "").replaceAll("\\s", "");
            PrivateKey key = KeyFactory.getInstance("RSA").generatePrivate(new PKCS8EncodedKeySpec(Base64.getDecoder().decode(body)));
            return new ServiceAccount(email, key);
        } catch (GeneralSecurityException | IllegalArgumentException ex) {
            throw new IllegalArgumentException("The private key in the file cannot be read.");
        }
    }

    /** {@code header.claims.signature}, base64url without padding. */
    public static String jwt(ServiceAccount account, String audience, long issuedAtSeconds, long lifetimeSeconds) {
        Map<String, Object> header = new LinkedHashMap<>();
        header.put("alg", "RS256");
        header.put("typ", "JWT");
        Map<String, Object> claims = new LinkedHashMap<>();
        claims.put("iss", account.clientEmail());
        claims.put("scope", SCOPE);
        claims.put("aud", audience);
        claims.put("iat", issuedAtSeconds);
        claims.put("exp", issuedAtSeconds + lifetimeSeconds);
        Base64.Encoder enc = Base64.getUrlEncoder().withoutPadding();
        String signingInput = enc.encodeToString(McpJson.write(header).getBytes(StandardCharsets.UTF_8)) + "."
                + enc.encodeToString(McpJson.write(claims).getBytes(StandardCharsets.UTF_8));
        try {
            Signature signature = Signature.getInstance("SHA256withRSA");
            signature.initSign(account.privateKey());
            signature.update(signingInput.getBytes(StandardCharsets.US_ASCII));
            return signingInput + "." + enc.encodeToString(signature.sign());
        } catch (GeneralSecurityException ex) {
            throw new IllegalStateException("The JWT could not be signed.", ex);
        }
    }
}
