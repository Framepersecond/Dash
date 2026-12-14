package dash.offsite;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.regex.Pattern;

/** A place offsite backups go to. Object names are plain file names (see {@link #NAME}); platform free. */
public interface OffsiteTarget {
    /** The only object names this feature writes, reads and deletes. */
    Pattern NAME = Pattern.compile("backup_[0-9A-Za-z_-]{1,60}\\.zip\\.dbe");

    /** One stored object. {@code modified} is epoch millis. */
    record Obj(String name, long size, long modified) {
    }

    /** A storage failure; {@code retryable} says whether trying again later can help. */
    final class TargetException extends IOException {
        private static final long serialVersionUID = 1L;
        private final boolean retryable;

        public TargetException(String message, boolean retryable) {
            super(message);
            this.retryable = retryable;
        }

        public TargetException(String message, boolean retryable, Throwable cause) {
            super(message, cause);
            this.retryable = retryable;
        }

        public boolean retryable() {
            return retryable;
        }
    }

    /** Short description for the page and the audit log (never a secret). */
    String describe();

    void put(String name, Path file, Throttle throttle) throws IOException;

    /** Downloads into {@code dest}; refuses when the object is larger than {@code maxBytes}. */
    void get(String name, Path dest, long maxBytes, Throttle throttle) throws IOException;

    /** Every object of this feature below the configured prefix/folder. */
    List<Obj> list() throws IOException;

    void delete(String name) throws IOException;

    /** Writes, reads back and deletes a tiny object; used by "Check target". */
    default void selfTest() throws IOException {
        byte[] probe = ("dash-offsite-probe-" + System.nanoTime()).getBytes(java.nio.charset.StandardCharsets.US_ASCII);
        String name = "backup_probe-" + Long.toHexString(System.nanoTime()) + ".zip.dbe";
        Path src = Files.createTempFile("dash-probe", ".bin");
        Path dst = Files.createTempFile("dash-probe", ".bin");
        try {
            Files.write(src, probe);
            put(name, src, null);
            get(name, dst, 1024, null);
            if (!java.util.Arrays.equals(Files.readAllBytes(dst), probe)) {
                throw new TargetException("The probe object came back different.", false);
            }
        } finally {
            try {
                delete(name);
            } catch (IOException ignored) {
                // the probe is tiny; a failed cleanup must not hide the real result
            }
            Files.deleteIfExists(src);
            Files.deleteIfExists(dst);
        }
    }
}
