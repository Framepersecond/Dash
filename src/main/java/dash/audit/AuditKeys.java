package dash.audit;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.nio.file.attribute.AclEntry;
import java.nio.file.attribute.AclEntryPermission;
import java.nio.file.attribute.AclEntryType;
import java.nio.file.attribute.AclFileAttributeView;
import java.nio.file.attribute.PosixFilePermissions;
import java.nio.file.attribute.UserPrincipal;
import java.security.KeyFactory;
import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.security.PrivateKey;
import java.security.PublicKey;
import java.security.Signature;
import java.security.spec.PKCS8EncodedKeySpec;
import java.security.spec.X509EncodedKeySpec;
import java.util.Base64;
import java.util.EnumSet;
import java.util.List;

/**
 * The panel's Ed25519 signing key for audit checkpoints (JDK built-in {@code Ed25519}, no extra library). Stored in
 * {@code audit-signing.key} in the panel data folder, owner-only where the file system supports it (POSIX mode 600 or
 * an owner-only ACL on Windows). The private key never leaves this class; the public key is shown in the panel and
 * written into every export so a copy of it can be kept elsewhere.
 *
 * <p>A key file that exists but cannot be read is never replaced (that would silently invalidate every checkpoint):
 * {@link #load} throws and the caller runs without signing until an operator fixes or removes the file.</p>
 *
 * <p>Platform free; identical in Dash, ForgeDash and FabricDash.</p>
 */
public final class AuditKeys {
    public static final String FILE_NAME = "audit-signing.key";
    private static final String HEADER = "dash-audit-signing-key v1";

    private final PrivateKey privateKey;
    private final PublicKey publicKey;

    private AuditKeys(PrivateKey privateKey, PublicKey publicKey) {
        this.privateKey = privateKey;
        this.publicKey = publicKey;
    }

    /** Loads the key from {@code file}, creating a new one when the file does not exist. */
    public static AuditKeys loadOrCreate(Path file) throws IOException {
        if (Files.exists(file)) {
            return load(file);
        }
        try {
            KeyPair pair = KeyPairGenerator.getInstance("Ed25519").generateKeyPair();
            String text = HEADER + "\npublic " + Base64.getEncoder().encodeToString(pair.getPublic().getEncoded())
                    + "\nprivate " + Base64.getEncoder().encodeToString(pair.getPrivate().getEncoded()) + "\n";
            Files.createDirectories(file.toAbsolutePath().getParent());
            Path tmp = file.resolveSibling(file.getFileName() + ".tmp");
            Files.deleteIfExists(tmp);
            try {
                Files.createFile(tmp, PosixFilePermissions.asFileAttribute(PosixFilePermissions.fromString("rw-------")));
            } catch (UnsupportedOperationException ex) {
                Files.createFile(tmp);
            }
            ownerOnly(tmp);
            Files.writeString(tmp, text, StandardCharsets.US_ASCII);
            try {
                Files.move(tmp, file, StandardCopyOption.ATOMIC_MOVE);
            } catch (AtomicMoveNotSupportedException ex) {
                Files.move(tmp, file);
            }
            ownerOnly(file);
            return new AuditKeys(pair.getPrivate(), pair.getPublic());
        } catch (java.security.GeneralSecurityException ex) {
            throw new IOException("Ed25519 is not available in this Java runtime", ex);
        }
    }

    /** Loads an existing key file; throws when it is missing or damaged. */
    public static AuditKeys load(Path file) throws IOException {
        List<String> lines = Files.readAllLines(file, StandardCharsets.US_ASCII);
        if (lines.isEmpty() || !lines.get(0).trim().equals(HEADER)) {
            throw new IOException("not a Dash audit signing key");
        }
        String pub = null;
        String priv = null;
        for (String line : lines) {
            if (line.startsWith("public ")) {
                pub = line.substring(7).trim();
            } else if (line.startsWith("private ")) {
                priv = line.substring(8).trim();
            }
        }
        if (pub == null || priv == null) {
            throw new IOException("the key file is incomplete");
        }
        try {
            KeyFactory kf = KeyFactory.getInstance("Ed25519");
            PrivateKey privateKey = kf.generatePrivate(new PKCS8EncodedKeySpec(Base64.getDecoder().decode(priv)));
            PublicKey publicKey = kf.generatePublic(new X509EncodedKeySpec(Base64.getDecoder().decode(pub)));
            AuditKeys keys = new AuditKeys(privateKey, publicKey);
            // the two halves must belong together
            byte[] probe = "dash-audit-key-check".getBytes(StandardCharsets.US_ASCII);
            if (!verify(publicKey, probe, keys.sign(probe))) {
                throw new IOException("the public and private key do not match");
            }
            ownerOnly(file);
            return keys;
        } catch (java.security.GeneralSecurityException | IllegalArgumentException ex) {
            throw new IOException("the key file is damaged", ex);
        }
    }

    /** A key pair in memory only (tests). */
    public static AuditKeys generate() {
        try {
            KeyPair pair = KeyPairGenerator.getInstance("Ed25519").generateKeyPair();
            return new AuditKeys(pair.getPrivate(), pair.getPublic());
        } catch (java.security.GeneralSecurityException ex) {
            throw new IllegalStateException(ex);
        }
    }

    public PublicKey publicKey() {
        return publicKey;
    }

    public String keyId() {
        return keyId(publicKey);
    }

    public String publicKeyBase64() {
        return Base64.getEncoder().encodeToString(publicKey.getEncoded());
    }

    /** PEM ("BEGIN PUBLIC KEY", X.509 SubjectPublicKeyInfo) for offline verifiers such as openssl. */
    public String publicKeyPem() {
        String b64 = Base64.getMimeEncoder(64, "\n".getBytes(StandardCharsets.US_ASCII)).encodeToString(publicKey.getEncoded());
        return "-----BEGIN PUBLIC KEY-----\n" + b64 + "\n-----END PUBLIC KEY-----\n";
    }

    /** Base64 Ed25519 signature of {@code payload}. */
    public String sign(byte[] payload) {
        try {
            Signature s = Signature.getInstance("Ed25519");
            s.initSign(privateKey);
            s.update(payload);
            return Base64.getEncoder().encodeToString(s.sign());
        } catch (java.security.GeneralSecurityException ex) {
            throw new IllegalStateException("signing failed", ex);
        }
    }

    public static boolean verify(PublicKey key, byte[] payload, String signatureB64) {
        if (key == null || signatureB64 == null) {
            return false;
        }
        try {
            Signature s = Signature.getInstance("Ed25519");
            s.initVerify(key);
            s.update(payload);
            return s.verify(Base64.getDecoder().decode(signatureB64));
        } catch (Exception ex) {
            return false;
        }
    }

    /** Short public identifier: the first 16 hex digits of SHA-256 over the encoded public key. */
    public static String keyId(PublicKey key) {
        return AuditChain.sha256(key.getEncoded()).substring(0, 16);
    }

    public static PublicKey publicKeyFromBase64(String b64) {
        try {
            return KeyFactory.getInstance("Ed25519").generatePublic(new X509EncodedKeySpec(Base64.getDecoder().decode(b64.trim())));
        } catch (Exception ex) {
            throw new IllegalArgumentException("not an Ed25519 public key");
        }
    }

    /** POSIX 600, or on Windows an ACL with a single entry for the file owner; best effort. */
    static void ownerOnly(Path file) {
        try {
            Files.setPosixFilePermissions(file, PosixFilePermissions.fromString("rw-------"));
            return;
        } catch (IOException | UnsupportedOperationException | SecurityException ignored) {
        }
        try {
            AclFileAttributeView view = Files.getFileAttributeView(file, AclFileAttributeView.class);
            if (view == null) {
                return;
            }
            UserPrincipal owner = view.getOwner();
            AclEntry entry = AclEntry.newBuilder().setType(AclEntryType.ALLOW).setPrincipal(owner)
                    .setPermissions(EnumSet.allOf(AclEntryPermission.class)).build();
            view.setAcl(List.of(entry));
        } catch (IOException | UnsupportedOperationException | SecurityException ignored) {
        }
    }
}
