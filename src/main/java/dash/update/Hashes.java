package dash.update;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;
import java.util.Locale;
import java.util.regex.Pattern;

/** Streaming file hashes and the verification of a download against the hash its source published. Platform free. */
public final class Hashes {
    private static final Pattern SHA512 = Pattern.compile("[a-f0-9]{128}");
    private static final Pattern SHA256 = Pattern.compile("[a-f0-9]{64}");

    private Hashes() {
    }

    public static String hex(Path file, String algorithm) throws IOException {
        try (InputStream in = Files.newInputStream(file)) {
            MessageDigest digest = MessageDigest.getInstance(algorithm);
            byte[] buffer = new byte[64 * 1024];
            int read;
            while ((read = in.read(buffer)) != -1) {
                digest.update(buffer, 0, read);
            }
            return HexFormat.of().formatHex(digest.digest());
        } catch (NoSuchAlgorithmException ex) {
            throw new IOException(algorithm + " is unavailable.", ex);
        }
    }

    public static String sha512(Path file) throws IOException {
        return hex(file, "SHA-512");
    }

    public static String sha256(Path file) throws IOException {
        return hex(file, "SHA-256");
    }

    public static boolean validSha512(String value) {
        return value != null && SHA512.matcher(value.trim().toLowerCase(Locale.ROOT)).matches();
    }

    public static boolean validSha256(String value) {
        return value != null && SHA256.matcher(value.trim().toLowerCase(Locale.ROOT)).matches();
    }

    /**
     * Checks {@code file} against the hash the source published: SHA-512 when there is one, else SHA-256. A source that
     * published neither is refused: an unverifiable jar never gets installed.
     *
     * @throws IOException with a short reason when there is no usable hash or it does not match
     */
    public static void verify(Path file, String sha512, String sha256) throws IOException {
        String algorithm;
        String expected;
        if (validSha512(sha512)) {
            algorithm = "SHA-512";
            expected = sha512;
        } else if (validSha256(sha256)) {
            algorithm = "SHA-256";
            expected = sha256;
        } else {
            throw new IOException("The source published no SHA-512 or SHA-256 hash for this file.");
        }
        String actual = hex(file, algorithm);
        if (!MessageDigest.isEqual(actual.getBytes(StandardCharsets.US_ASCII),
                expected.trim().toLowerCase(Locale.ROOT).getBytes(StandardCharsets.US_ASCII))) {
            throw new IOException(algorithm + " verification failed: the download does not match the published hash.");
        }
    }
}
