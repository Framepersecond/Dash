import java.io.BufferedInputStream;
import java.io.BufferedOutputStream;
import java.io.EOFException;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.ByteBuffer;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.Arrays;
import javax.crypto.Cipher;
import javax.crypto.SecretKeyFactory;
import javax.crypto.spec.GCMParameterSpec;
import javax.crypto.spec.PBEKeySpec;
import javax.crypto.spec.SecretKeySpec;

/**
 * Standalone decryptor for Dash offsite backups (*.zip.dbe). Needs only a JDK 11 or newer, not the plugin.
 *
 *   java Decrypt.java backup_2026-10-25_12-00-00-000.zip.dbe "my passphrase" [output.zip]
 *
 * Instead of the passphrase argument you can write - (ask on the console) or set the environment variable
 * DASH_OFFSITE_PASSPHRASE (keeps the passphrase out of the process list). The output defaults to the file name without
 * ".dbe". The output is written to a temporary file and only renamed when every chunk authenticated.
 *
 * Format: "DASHENC1" | version 1 | kdf 1 (PBKDF2-HMAC-SHA256) | iterations int | chunkSize int | salt[16] | noncePrefix[4]
 * (38 bytes), then chunks: length int (= plaintext + 16) | AES-256-GCM ciphertext+tag. Nonce = noncePrefix | chunkIndex (long).
 * AAD = header | chunkIndex (long) | final byte | (final chunk only) total plaintext length (long).
 */
public class Decrypt {
    public static void main(String[] args) throws Exception {
        if (args.length < 1) {
            System.err.println("Usage: java Decrypt.java <file.zip.dbe> <passphrase | -> [output.zip]");
            System.exit(2);
        }
        String pass = args.length > 1 ? args[1] : null;
        if (pass == null || pass.equals("-")) {
            pass = System.getenv("DASH_OFFSITE_PASSPHRASE");
        }
        if (pass == null) {
            if (System.console() == null) {
                System.err.println("No passphrase given.");
                System.exit(2);
            }
            pass = new String(System.console().readPassword("Passphrase: "));
        }
        Path in = Path.of(args[0]);
        String name = in.getFileName().toString();
        Path out = args.length > 2 ? Path.of(args[2]) : in.resolveSibling(name.endsWith(".dbe") ? name.substring(0, name.length() - 4) : name + ".out");
        Path tmp = out.resolveSibling(out.getFileName() + ".part");
        try (InputStream is = new BufferedInputStream(Files.newInputStream(in)); OutputStream os = new BufferedOutputStream(Files.newOutputStream(tmp))) {
            long total = decrypt(is, os, pass.toCharArray());
            os.flush();
            System.out.println("OK: " + total + " bytes written to " + out);
        } catch (IOException | RuntimeException e) {
            Files.deleteIfExists(tmp);
            System.err.println("FAILED: " + e.getMessage());
            System.exit(1);
        }
        Files.move(tmp, out, StandardCopyOption.REPLACE_EXISTING);
    }

    static long decrypt(InputStream in, OutputStream out, char[] pass) throws Exception {
        byte[] header = new byte[38];
        if (readFully(in, header) < 38) {
            throw new IOException("Not an encrypted Dash backup (too short).");
        }
        ByteBuffer h = ByteBuffer.wrap(header);
        byte[] magic = new byte[8];
        h.get(magic);
        if (!Arrays.equals(magic, "DASHENC1".getBytes("US-ASCII"))) {
            throw new IOException("Not an encrypted Dash backup (wrong file signature).");
        }
        int version = h.get() & 0xff;
        int kdf = h.get() & 0xff;
        if (version != 1 || kdf != 1) {
            throw new IOException("Unsupported format version.");
        }
        int iterations = h.getInt();
        int chunkSize = h.getInt();
        byte[] salt = new byte[16];
        h.get(salt);
        byte[] prefix = new byte[4];
        h.get(prefix);
        if (iterations < 1 || iterations > 20_000_000 || chunkSize < 1024 || chunkSize > (64 << 20)) {
            throw new IOException("The file header is damaged.");
        }
        PBEKeySpec spec = new PBEKeySpec(pass, salt, iterations, 256);
        SecretKeySpec key = new SecretKeySpec(SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256").generateSecret(spec).getEncoded(), "AES");
        spec.clearPassword();
        byte[] lengthBytes = new byte[4];
        if (!readLength(in, lengthBytes)) {
            throw new IOException("The file is cut off: there is no data chunk.");
        }
        long counter = 0;
        long total = 0;
        while (true) {
            int length = ByteBuffer.wrap(lengthBytes).getInt();
            if (length < 16 || length > chunkSize + 16) {
                throw new IOException(counter == 0 ? "Wrong passphrase or damaged file." : "Damaged chunk length at chunk " + counter + ".");
            }
            byte[] sealed = new byte[length];
            if (readFully(in, sealed) < length) {
                throw new IOException("The file is cut off inside chunk " + counter + ".");
            }
            boolean last = !readLength(in, lengthBytes);
            if (!last && length != chunkSize + 16) {
                throw new IOException("Chunk " + counter + " is short but not the final one: the file was changed.");
            }
            byte[] plain;
            try {
                Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
                cipher.init(Cipher.DECRYPT_MODE, key, new GCMParameterSpec(128, ByteBuffer.allocate(12).put(prefix).putLong(counter).array()));
                ByteBuffer aad = ByteBuffer.allocate(38 + 8 + 1 + (last ? 8 : 0));
                aad.put(header).putLong(counter).put((byte) (last ? 1 : 0));
                if (last) {
                    aad.putLong(total + (length - 16));
                }
                cipher.updateAAD(aad.array());
                plain = cipher.doFinal(sealed);
            } catch (java.security.GeneralSecurityException e) {
                throw new IOException(counter == 0 ? "Wrong passphrase or damaged file."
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
    }

    static boolean readLength(InputStream in, byte[] b) throws IOException {
        int n = readFully(in, b);
        if (n == 0) {
            return false;
        }
        if (n < 4) {
            throw new IOException("The file is cut off inside a chunk length.");
        }
        return true;
    }

    static int readFully(InputStream in, byte[] b) throws IOException {
        int read = 0;
        while (read < b.length) {
            int n = in.read(b, read, b.length - read);
            if (n < 0) {
                break;
            }
            read += n;
        }
        return read;
    }
}
