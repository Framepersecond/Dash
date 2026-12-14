package dash.offsite;

import java.io.ByteArrayOutputStream;
import java.io.EOFException;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.util.Arrays;
import javax.crypto.Cipher;
import javax.crypto.SecretKeyFactory;
import javax.crypto.spec.GCMParameterSpec;
import javax.crypto.spec.PBEKeySpec;
import javax.crypto.spec.SecretKeySpec;

/**
 * Client-side encryption of offsite backups: streaming AES-256-GCM in chunks with its own container format. Platform
 * free. The standalone {@code Decrypt.java} (served by the panel) reads exactly this format.
 *
 * <pre>
 * header (38 bytes)   "DASHENC1" | version=1 | kdf=1 (PBKDF2-HMAC-SHA256) | iterations (int) | chunkSize (int) | salt[16] | noncePrefix[4]
 * chunk, repeated     length (int, = plaintext + 16) | ciphertext+tag
 * nonce of chunk i    noncePrefix | i (long)             (12 bytes, never repeats for one key)
 * AAD of chunk i      header | i (long) | final (byte) | [final only: total plaintext length (long)]
 * </pre>
 *
 * Every chunk except the last holds exactly {@code chunkSize} plaintext bytes; the last one is marked final. A changed
 * byte, a removed or appended chunk, a swapped order, a cut file or a changed header all fail authentication; the
 * total length is bound into the final chunk. The key comes from the passphrase with PBKDF2 and a random salt per file.
 */
public final class OffsiteCrypto {
    public static final byte[] MAGIC = "DASHENC1".getBytes(StandardCharsets.US_ASCII);
    public static final int VERSION = 1;
    public static final int HEADER_LENGTH = 38;
    public static final int DEFAULT_ITERATIONS = 600_000;
    public static final int MIN_CREATE_ITERATIONS = 100_000;
    public static final int DEFAULT_CHUNK = 1 << 20;
    public static final int MAX_ITERATIONS = 20_000_000;
    public static final int MAX_CHUNK = 64 << 20;
    private static final int TAG = 16;
    private static final SecureRandom RANDOM = new SecureRandom();

    private OffsiteCrypto() {
    }

    /** The chunk size and KDF cost of a new file (tests use cheap values; production uses the defaults). */
    public record Params(int iterations, int chunkSize) {
        public static Params production() {
            return new Params(DEFAULT_ITERATIONS, DEFAULT_CHUNK);
        }
    }

    /** The data does not authenticate: wrong passphrase, or the file was changed, cut or reordered. */
    public static final class TamperException extends IOException {
        private static final long serialVersionUID = 1L;

        public TamperException(String message) {
            super(message);
        }
    }

    /** Not a file of this format. */
    public static final class FormatException extends IOException {
        private static final long serialVersionUID = 1L;

        public FormatException(String message) {
            super(message);
        }
    }

    // ------------------------------------------------------------------ key derivation

    public static byte[] deriveKey(char[] passphrase, byte[] salt, int iterations) {
        PBEKeySpec spec = new PBEKeySpec(passphrase, salt, iterations, 256);
        try {
            return SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256").generateSecret(spec).getEncoded();
        } catch (GeneralSecurityException ex) {
            throw new IllegalStateException(ex);
        } finally {
            spec.clearPassword();
        }
    }

    /**
     * Short fingerprint of a passphrase for the admin to compare (for example with a note in a password manager): three groups
     * of four hex digits. Derived with the installation's own random salt, so it cannot be compared across installations and
     * is as expensive to guess as the backups themselves.
     */
    public static String fingerprint(char[] passphrase, byte[] installSalt, int iterations) {
        byte[] key = deriveKey(passphrase, installSalt, iterations);
        try {
            MessageDigest sha = MessageDigest.getInstance("SHA-256");
            sha.update("dash-offsite-fingerprint-v1".getBytes(StandardCharsets.US_ASCII));
            byte[] digest = sha.digest(key);
            StringBuilder hex = new StringBuilder();
            for (int i = 0; i < 6; i++) {
                hex.append(String.format("%02x", digest[i] & 0xff));
                if (i % 2 == 1 && i < 5) {
                    hex.append('-');
                }
            }
            return hex.toString();
        } catch (GeneralSecurityException ex) {
            throw new IllegalStateException(ex);
        } finally {
            Arrays.fill(key, (byte) 0);
        }
    }

    public static byte[] randomBytes(int length) {
        byte[] bytes = new byte[length];
        RANDOM.nextBytes(bytes);
        return bytes;
    }

    // ------------------------------------------------------------------ encryption

    /** Encrypts {@code in} to {@code out}. Returns the plaintext length. */
    public static long encrypt(InputStream in, OutputStream out, char[] passphrase, Params params) throws IOException {
        if (params.chunkSize() < 1024 || params.chunkSize() > MAX_CHUNK) {
            throw new IllegalArgumentException("chunk size out of range");
        }
        if (params.iterations() < 1 || params.iterations() > MAX_ITERATIONS) {
            throw new IllegalArgumentException("iteration count out of range");
        }
        byte[] salt = randomBytes(16);
        byte[] prefix = randomBytes(4);
        byte[] header = ByteBuffer.allocate(HEADER_LENGTH).put(MAGIC).put((byte) VERSION).put((byte) 1)
                .putInt(params.iterations()).putInt(params.chunkSize()).put(salt).put(prefix).array();
        byte[] key = deriveKey(passphrase, salt, params.iterations());
        try {
            SecretKeySpec keySpec = new SecretKeySpec(key, "AES");
            out.write(header);
            byte[] current = new byte[params.chunkSize()];
            byte[] next = new byte[params.chunkSize()];
            int currentLen = readFully(in, current);
            long counter = 0;
            long total = 0;
            while (true) {
                int nextLen = currentLen < current.length ? 0 : readFully(in, next);
                boolean last = nextLen == 0;
                total += currentLen;
                byte[] sealed = seal(keySpec, header, prefix, counter, last, last ? total : 0, current, currentLen);
                out.write(ByteBuffer.allocate(4).putInt(sealed.length).array());
                out.write(sealed);
                if (last) {
                    return total;
                }
                byte[] swap = current;
                current = next;
                next = swap;
                currentLen = nextLen;
                counter++;
            }
        } catch (GeneralSecurityException ex) {
            throw new IOException("Encryption failed", ex);
        } finally {
            Arrays.fill(key, (byte) 0);
        }
    }

    private static byte[] seal(SecretKeySpec key, byte[] header, byte[] prefix, long counter, boolean last, long total,
            byte[] data, int length) throws GeneralSecurityException {
        Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
        cipher.init(Cipher.ENCRYPT_MODE, key, new GCMParameterSpec(128, nonce(prefix, counter)));
        cipher.updateAAD(aad(header, counter, last, total));
        return cipher.doFinal(data, 0, length);
    }

    private static byte[] nonce(byte[] prefix, long counter) {
        return ByteBuffer.allocate(12).put(prefix).putLong(counter).array();
    }

    private static byte[] aad(byte[] header, long counter, boolean last, long total) {
        ByteBuffer buffer = ByteBuffer.allocate(header.length + 8 + 1 + (last ? 8 : 0));
        buffer.put(header).putLong(counter).put((byte) (last ? 1 : 0));
        if (last) {
            buffer.putLong(total);
        }
        return buffer.array();
    }

    // ------------------------------------------------------------------ decryption

    /**
     * Decrypts {@code in} to {@code out}. Plaintext is written chunk by chunk as soon as the chunk authenticated, so a caller that
     * gets an exception must discard the output. Returns the plaintext length.
     */
    public static long decrypt(InputStream in, OutputStream out, char[] passphrase) throws IOException {
        byte[] header = new byte[HEADER_LENGTH];
        try {
            readExactly(in, header);
        } catch (EOFException ex) {
            throw new FormatException("Not an encrypted Dash backup (too short).");
        }
        ByteBuffer h = ByteBuffer.wrap(header);
        byte[] magic = new byte[8];
        h.get(magic);
        if (!Arrays.equals(magic, MAGIC)) {
            throw new FormatException("Not an encrypted Dash backup (wrong file signature).");
        }
        int version = h.get() & 0xff;
        int kdf = h.get() & 0xff;
        if (version != VERSION || kdf != 1) {
            throw new FormatException("Unsupported format version " + version + "/" + kdf + ".");
        }
        int iterations = h.getInt();
        int chunkSize = h.getInt();
        byte[] salt = new byte[16];
        h.get(salt);
        byte[] prefix = new byte[4];
        h.get(prefix);
        if (iterations < 1 || iterations > MAX_ITERATIONS || chunkSize < 1024 || chunkSize > MAX_CHUNK) {
            throw new FormatException("The file header is damaged.");
        }
        byte[] key = deriveKey(passphrase, salt, iterations);
        try {
            SecretKeySpec keySpec = new SecretKeySpec(key, "AES");
            long counter = 0;
            long total = 0;
            byte[] lengthBytes = new byte[4];
            if (!readLength(in, lengthBytes)) {
                throw new TamperException("The file is cut off: there is no data chunk.");
            }
            while (true) {
                int length = ByteBuffer.wrap(lengthBytes).getInt();
                if (length < TAG || length > chunkSize + TAG) {
                    throw new TamperException(counter == 0 ? "Wrong passphrase or damaged file." : "Damaged chunk length at chunk " + counter + ".");
                }
                byte[] sealed = new byte[length];
                try {
                    readExactly(in, sealed);
                } catch (EOFException ex) {
                    throw new TamperException("The file is cut off inside chunk " + counter + ".");
                }
                boolean last = !readLength(in, lengthBytes);
                if (!last && length != chunkSize + TAG) {
                    throw new TamperException("Chunk " + counter + " is short but not the final one: the file was changed.");
                }
                byte[] plain;
                try {
                    Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
                    cipher.init(Cipher.DECRYPT_MODE, keySpec, new GCMParameterSpec(128, nonce(prefix, counter)));
                    cipher.updateAAD(aad(header, counter, last, last ? total + (length - TAG) : 0));
                    plain = cipher.doFinal(sealed);
                } catch (GeneralSecurityException ex) {
                    throw new TamperException(counter == 0 ? "Wrong passphrase or damaged file."
                            : last ? "The end of the file does not authenticate: it was cut off, extended or changed."
                            : "Chunk " + counter + " does not authenticate: the file was changed, reordered or damaged.");
                }
                total += plain.length;
                out.write(plain);
                if (last) {
                    return total;
                }
                counter++;
            }
        } finally {
            Arrays.fill(key, (byte) 0);
        }
    }

    /** Reads a 4-byte length; false at a clean end of the file, an exception when the file ends inside the length. */
    private static boolean readLength(InputStream in, byte[] lengthBytes) throws IOException {
        int read = readFully(in, lengthBytes);
        if (read == 0) {
            return false;
        }
        if (read < 4) {
            throw new TamperException("The file is cut off inside a chunk length.");
        }
        return true;
    }

    private static int readFully(InputStream in, byte[] buffer) throws IOException {
        int read = 0;
        while (read < buffer.length) {
            int n = in.read(buffer, read, buffer.length - read);
            if (n < 0) {
                break;
            }
            read += n;
        }
        return read;
    }

    private static void readExactly(InputStream in, byte[] buffer) throws IOException {
        int read = readFully(in, buffer);
        if (read < buffer.length) {
            throw new EOFException();
        }
    }

    /** For tests and small values: encrypts a byte array. */
    public static byte[] encryptBytes(byte[] data, char[] passphrase, Params params) throws IOException {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        encrypt(new java.io.ByteArrayInputStream(data), out, passphrase, params);
        return out.toByteArray();
    }

    public static byte[] decryptBytes(byte[] data, char[] passphrase) throws IOException {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        decrypt(new java.io.ByteArrayInputStream(data), out, passphrase);
        return out.toByteArray();
    }
}
