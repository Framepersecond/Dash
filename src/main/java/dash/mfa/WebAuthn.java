package dash.mfa;

import java.math.BigInteger;
import java.nio.charset.StandardCharsets;
import java.security.AlgorithmParameters;
import java.security.GeneralSecurityException;
import java.security.KeyFactory;
import java.security.MessageDigest;
import java.security.PublicKey;
import java.security.SecureRandom;
import java.security.Signature;
import java.security.spec.ECGenParameterSpec;
import java.security.spec.ECParameterSpec;
import java.security.spec.ECPoint;
import java.security.spec.ECPublicKeySpec;
import java.security.spec.RSAPublicKeySpec;
import java.util.Base64;
import java.util.Map;
import java.util.Set;

/**
 * Server side WebAuthn (level 2) verification for registration and assertion, platform free.
 *
 * <ul>
 *   <li>Algorithms: ES256 (COSE -7, ECDSA P-256 with SHA-256) and RS256 (COSE -257, RSASSA-PKCS1-v1_5 with SHA-256).</li>
 *   <li>Checks: client data type, one-time challenge (compared in constant time), exact origin against the configured
 *       list, {@code rpIdHash}, user-present flag (and user-verified where required), signature over
 *       {@code authenticatorData || SHA-256(clientDataJSON)}, signature counter (must grow when either side uses one).</li>
 *   <li>Attestation statements are <b>not</b> verified: passkeys are requested with attestation "none" and the
 *       credential key is trusted on first use, as for any consumer passkey flow. Documented in WAVE2-H1.md.</li>
 * </ul>
 */
public final class WebAuthn {
    public static final int ALG_ES256 = -7;
    public static final int ALG_RS256 = -257;

    private static final SecureRandom RANDOM = new SecureRandom();
    private static final int FLAG_UP = 0x01;
    private static final int FLAG_UV = 0x04;
    private static final int FLAG_AT = 0x40;

    private WebAuthn() {
    }

    /** Stored per passkey. {@code coseKey} is the credential public key exactly as the authenticator delivered it. */
    public record Credential(String id, byte[] coseKey, int alg, long signCount) {
    }

    public record Registered(String credentialId, byte[] coseKey, int alg, long signCount, boolean userVerified) {
    }

    public record Asserted(long signCount, boolean userVerified) {
    }

    /** Verification failure; the message is for the audit log only and never shown to the client. */
    public static final class VerifyException extends Exception {
        public VerifyException(String message) {
            super(message);
        }
    }

    public static String b64u(byte[] data) {
        return Base64.getUrlEncoder().withoutPadding().encodeToString(data);
    }

    public static byte[] unb64u(String text) {
        try {
            return Base64.getUrlDecoder().decode(text);
        } catch (IllegalArgumentException ex) {
            throw new IllegalArgumentException("not base64url");
        }
    }

    public static String newChallenge() {
        byte[] raw = new byte[32];
        RANDOM.nextBytes(raw);
        return b64u(raw);
    }

    /** SHA-256 of the relying party id (the first 32 bytes of the authenticator data). */
    public static byte[] rpIdHash(String rpId) {
        return sha256(rpId.getBytes(StandardCharsets.UTF_8));
    }

    // ------------------------------------------------------------------ registration

    public static Registered verifyRegistration(byte[] clientDataJson, byte[] attestationObject, String expectedChallenge,
            Set<String> allowedOrigins, String rpId, boolean requireUserVerification) throws VerifyException {
        checkClientData(clientDataJson, "webauthn.create", expectedChallenge, allowedOrigins);
        Object decoded;
        try {
            decoded = Cbor.decode(attestationObject);
        } catch (IllegalArgumentException ex) {
            throw new VerifyException("attestation object unreadable");
        }
        if (!(decoded instanceof Map<?, ?> map) || !(map.get("authData") instanceof byte[] authData)) {
            throw new VerifyException("attestation object without authData");
        }
        if (authData.length < 37) {
            throw new VerifyException("authData too short");
        }
        checkRpIdHashAndFlags(authData, rpId, requireUserVerification);
        int flags = authData[32] & 0xFF;
        if ((flags & FLAG_AT) == 0) {
            throw new VerifyException("no attested credential data");
        }
        long counter = counter(authData);
        int pos = 37 + 16; // aaguid
        if (authData.length < pos + 2) {
            throw new VerifyException("authData truncated");
        }
        int idLen = ((authData[pos] & 0xFF) << 8) | (authData[pos + 1] & 0xFF);
        pos += 2;
        if (idLen < 16 || idLen > 1024 || authData.length < pos + idLen) {
            throw new VerifyException("bad credential id length");
        }
        byte[] id = new byte[idLen];
        System.arraycopy(authData, pos, id, 0, idLen);
        pos += idLen;
        Cbor.Item key;
        try {
            key = Cbor.decode(authData, pos);
        } catch (IllegalArgumentException ex) {
            throw new VerifyException("credential key unreadable");
        }
        byte[] cose = new byte[key.length()];
        System.arraycopy(authData, pos, cose, 0, cose.length);
        int alg = algorithmOf(key.value());
        publicKey(cose); // must be a usable key
        return new Registered(b64u(id), cose, alg, counter, (flags & FLAG_UV) != 0);
    }

    // ------------------------------------------------------------------ assertion

    public static Asserted verifyAssertion(Credential credential, byte[] clientDataJson, byte[] authData, byte[] signature,
            String expectedChallenge, Set<String> allowedOrigins, String rpId, boolean requireUserVerification)
            throws VerifyException {
        checkClientData(clientDataJson, "webauthn.get", expectedChallenge, allowedOrigins);
        if (authData.length < 37) {
            throw new VerifyException("authData too short");
        }
        checkRpIdHashAndFlags(authData, rpId, requireUserVerification);
        byte[] signed = new byte[authData.length + 32];
        System.arraycopy(authData, 0, signed, 0, authData.length);
        System.arraycopy(sha256(clientDataJson), 0, signed, authData.length, 32);
        boolean ok;
        try {
            PublicKey key = publicKey(credential.coseKey());
            Signature sig = Signature.getInstance(credential.alg() == ALG_ES256 ? "SHA256withECDSA" : "SHA256withRSA");
            sig.initVerify(key);
            sig.update(signed);
            ok = sig.verify(signature);
        } catch (GeneralSecurityException | RuntimeException ex) {
            ok = false;
        }
        if (!ok) {
            throw new VerifyException("signature invalid");
        }
        long counter = counter(authData);
        if ((counter != 0 || credential.signCount() != 0) && counter <= credential.signCount()) {
            throw new VerifyException("signature counter did not increase (cloned authenticator?)");
        }
        return new Asserted(counter, (authData[32] & FLAG_UV) != 0);
    }

    // ------------------------------------------------------------------ pieces

    private static void checkClientData(byte[] clientDataJson, String type, String expectedChallenge,
            Set<String> allowedOrigins) throws VerifyException {
        Map<String, Object> data;
        try {
            data = MiniJson.parseObject(new String(clientDataJson, StandardCharsets.UTF_8));
        } catch (IllegalArgumentException ex) {
            throw new VerifyException("clientDataJSON unreadable");
        }
        if (!type.equals(MiniJson.string(data, "type"))) {
            throw new VerifyException("wrong client data type");
        }
        String challenge = MiniJson.string(data, "challenge");
        if (challenge == null || expectedChallenge == null || !MessageDigest.isEqual(
                challenge.getBytes(StandardCharsets.UTF_8), expectedChallenge.getBytes(StandardCharsets.UTF_8))) {
            throw new VerifyException("challenge mismatch");
        }
        String origin = MiniJson.string(data, "origin");
        if (origin == null || !allowedOrigins.contains(origin)) {
            throw new VerifyException("origin not allowed: " + (origin == null ? "none" : clip(origin)));
        }
        if (Boolean.TRUE.equals(data.get("crossOrigin"))) {
            throw new VerifyException("cross-origin request");
        }
    }

    private static void checkRpIdHashAndFlags(byte[] authData, String rpId, boolean requireUv) throws VerifyException {
        byte[] expected = rpIdHash(rpId);
        byte[] got = new byte[32];
        System.arraycopy(authData, 0, got, 0, 32);
        if (!MessageDigest.isEqual(expected, got)) {
            throw new VerifyException("rpIdHash mismatch");
        }
        int flags = authData[32] & 0xFF;
        if ((flags & FLAG_UP) == 0) {
            throw new VerifyException("user presence missing");
        }
        if (requireUv && (flags & FLAG_UV) == 0) {
            throw new VerifyException("user verification missing");
        }
    }

    private static long counter(byte[] authData) {
        return ((authData[33] & 0xFFL) << 24) | ((authData[34] & 0xFFL) << 16) | ((authData[35] & 0xFFL) << 8)
                | (authData[36] & 0xFFL);
    }

    private static int algorithmOf(Object cose) throws VerifyException {
        if (!(cose instanceof Map<?, ?> map) || !(map.get(3L) instanceof Long alg)) {
            throw new VerifyException("credential key without algorithm");
        }
        if (alg != ALG_ES256 && alg != ALG_RS256) {
            throw new VerifyException("unsupported algorithm " + alg);
        }
        return alg.intValue();
    }

    /** Builds the Java key from a COSE_Key (ES256: kty 2 / crv 1 / x / y; RS256: kty 3 / n / e). */
    public static PublicKey publicKey(byte[] coseKey) throws VerifyException {
        try {
            Object decoded = Cbor.decode(coseKey);
            if (!(decoded instanceof Map<?, ?> map)) {
                throw new VerifyException("credential key is not a map");
            }
            int alg = algorithmOf(decoded);
            if (alg == ALG_ES256) {
                if (!Long.valueOf(2).equals(map.get(1L)) || !Long.valueOf(1).equals(map.get(-1L))
                        || !(map.get(-2L) instanceof byte[] x) || !(map.get(-3L) instanceof byte[] y)
                        || x.length != 32 || y.length != 32) {
                    throw new VerifyException("not a P-256 key");
                }
                AlgorithmParameters params = AlgorithmParameters.getInstance("EC");
                params.init(new ECGenParameterSpec("secp256r1"));
                ECParameterSpec spec = params.getParameterSpec(ECParameterSpec.class);
                return KeyFactory.getInstance("EC").generatePublic(new ECPublicKeySpec(
                        new ECPoint(new BigInteger(1, x), new BigInteger(1, y)), spec));
            }
            if (!Long.valueOf(3).equals(map.get(1L)) || !(map.get(-1L) instanceof byte[] n)
                    || !(map.get(-2L) instanceof byte[] e) || n.length < 256 || n.length > 1024 || e.length > 8) {
                throw new VerifyException("not an RSA key of at least 2048 bits");
            }
            return KeyFactory.getInstance("RSA").generatePublic(new RSAPublicKeySpec(new BigInteger(1, n), new BigInteger(1, e)));
        } catch (GeneralSecurityException | IllegalArgumentException ex) {
            throw new VerifyException("credential key unusable");
        }
    }

    private static byte[] sha256(byte[] data) {
        try {
            return MessageDigest.getInstance("SHA-256").digest(data);
        } catch (GeneralSecurityException ex) {
            throw new IllegalStateException(ex);
        }
    }

    private static String clip(String s) {
        String t = s.length() > 80 ? s.substring(0, 80) : s;
        return t.replaceAll("[^A-Za-z0-9:/._\\-\\[\\]]", "?");
    }
}
