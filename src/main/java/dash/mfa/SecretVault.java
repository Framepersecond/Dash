package dash.mfa;

import dash.security.FilePermissions;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.security.GeneralSecurityException;
import java.security.SecureRandom;
import java.util.Base64;
import javax.crypto.Cipher;
import javax.crypto.spec.GCMParameterSpec;
import javax.crypto.spec.SecretKeySpec;

/**
 * Encryption at rest for the 2FA store: AES-256-GCM with a random key kept in its own file in the panel data folder
 * (owner-only permissions where the file system has them). The key never leaves this class and never appears in HTML,
 * JSON or logs. Platform free.
 *
 * <p>Honest limit: the key sits next to the data, so this protects the secrets against a copied or leaked data file
 * (a backup, a pasted users file), not against somebody who owns the whole panel folder.
 */
public final class SecretVault {
    private static final byte[] AAD = "dash-2fa-v1".getBytes(StandardCharsets.US_ASCII);
    private static final SecureRandom RANDOM = new SecureRandom();

    private final byte[] key;

    private SecretVault(byte[] key) {
        this.key = key;
    }

    /** Loads the key file or creates it (32 random bytes). */
    public static SecretVault open(Path keyFile) throws IOException {
        if (Files.isRegularFile(keyFile)) {
            byte[] raw = Base64.getDecoder().decode(Files.readString(keyFile, StandardCharsets.US_ASCII).trim());
            if (raw.length != 32) {
                throw new IOException("2FA key file is damaged");
            }
            FilePermissions.ownerReadWrite(keyFile);
            return new SecretVault(raw);
        }
        byte[] raw = new byte[32];
        RANDOM.nextBytes(raw);
        Files.createDirectories(keyFile.toAbsolutePath().getParent());
        Path tmp = keyFile.resolveSibling(keyFile.getFileName() + ".tmp");
        Files.writeString(tmp, Base64.getEncoder().encodeToString(raw) + "\n", StandardCharsets.US_ASCII);
        FilePermissions.ownerReadWrite(tmp);
        try {
            Files.move(tmp, keyFile, StandardCopyOption.ATOMIC_MOVE);
        } catch (AtomicMoveNotSupportedException ex) {
            Files.move(tmp, keyFile);
        }
        FilePermissions.ownerReadWrite(keyFile);
        return new SecretVault(raw);
    }

    /** For tests: a vault with a fixed key. */
    public static SecretVault ofKey(byte[] key32) {
        if (key32.length != 32) {
            throw new IllegalArgumentException("key must be 32 bytes");
        }
        return new SecretVault(key32.clone());
    }

    public String encrypt(byte[] plain) {
        try {
            byte[] iv = new byte[12];
            RANDOM.nextBytes(iv);
            Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
            cipher.init(Cipher.ENCRYPT_MODE, new SecretKeySpec(key, "AES"), new GCMParameterSpec(128, iv));
            cipher.updateAAD(AAD);
            byte[] ct = cipher.doFinal(plain);
            byte[] out = new byte[iv.length + ct.length];
            System.arraycopy(iv, 0, out, 0, iv.length);
            System.arraycopy(ct, 0, out, iv.length, ct.length);
            return "v1:" + Base64.getEncoder().encodeToString(out);
        } catch (GeneralSecurityException ex) {
            throw new IllegalStateException(ex);
        }
    }

    /** @return the plain bytes, or null when the text is not ours, was changed or the key is another one */
    public byte[] decrypt(String text) {
        if (text == null || !text.startsWith("v1:")) {
            return null;
        }
        try {
            byte[] all = Base64.getDecoder().decode(text.substring(3));
            if (all.length < 12 + 16) {
                return null;
            }
            Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
            cipher.init(Cipher.DECRYPT_MODE, new SecretKeySpec(key, "AES"), new GCMParameterSpec(128, all, 0, 12));
            cipher.updateAAD(AAD);
            return cipher.doFinal(all, 12, all.length - 12);
        } catch (GeneralSecurityException | IllegalArgumentException ex) {
            return null;
        }
    }
}
