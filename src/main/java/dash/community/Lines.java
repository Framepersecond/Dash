package dash.community;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.Base64;
import java.util.List;

/**
 * Tiny record file format shared by the community stores: one record per line, fields joined by {@code |}, every field
 * Base64 (URL-safe) encoded so no text of a visitor can break the format. Writes go through a temporary file and an atomic
 * move; reads refuse links and oversize files. Platform free.
 */
public final class Lines {
    private static final long MAX_BYTES = 16L * 1024 * 1024;

    private Lines() {
    }

    public static String enc(String value) {
        return Base64.getUrlEncoder().withoutPadding().encodeToString((value == null ? "" : value).getBytes(StandardCharsets.UTF_8));
    }

    public static String dec(String value) {
        if (value == null || value.isEmpty()) {
            return "";
        }
        return new String(Base64.getUrlDecoder().decode(value), StandardCharsets.UTF_8);
    }

    public static String join(String... fields) {
        StringBuilder out = new StringBuilder();
        for (int i = 0; i < fields.length; i++) {
            if (i > 0) {
                out.append('|');
            }
            out.append(enc(fields[i]));
        }
        return out.toString();
    }

    /** The decoded fields of one line, or null when the line is not valid. */
    public static String[] split(String line) {
        try {
            String[] parts = line.split("\\|", -1);
            String[] out = new String[parts.length];
            for (int i = 0; i < parts.length; i++) {
                out[i] = dec(parts[i]);
            }
            return out;
        } catch (IllegalArgumentException ex) {
            return null;
        }
    }

    public static List<String> read(Path file) {
        List<String> out = new ArrayList<>();
        try {
            if (file == null || !Files.exists(file, LinkOption.NOFOLLOW_LINKS)) {
                return out;
            }
            if (!Files.isRegularFile(file, LinkOption.NOFOLLOW_LINKS) || Files.size(file) > MAX_BYTES) {
                return out;
            }
            for (String line : Files.readAllLines(file, StandardCharsets.UTF_8)) {
                if (!line.isBlank()) {
                    out.add(line);
                }
            }
        } catch (IOException | RuntimeException ignored) {
            // an unreadable file behaves like an empty one
        }
        return out;
    }

    public static boolean write(Path file, List<String> lines) {
        Path temp = null;
        try {
            Files.createDirectories(file.getParent());
            temp = file.resolveSibling(file.getFileName() + ".tmp");
            Files.write(temp, lines, StandardCharsets.UTF_8);
            try {
                Files.move(temp, file, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
            } catch (AtomicMoveNotSupportedException ex) {
                Files.move(temp, file, StandardCopyOption.REPLACE_EXISTING);
            }
            try {
                dash.security.FilePermissions.ownerReadWrite(file);
            } catch (RuntimeException ignored) {
                // best effort
            }
            return true;
        } catch (IOException | RuntimeException ex) {
            if (temp != null) {
                try {
                    Files.deleteIfExists(temp);
                } catch (IOException ignored) {
                    // nothing to do
                }
            }
            return false;
        }
    }

    public static long num(String value, long fallback) {
        try {
            return Long.parseLong(value);
        } catch (NumberFormatException ex) {
            return fallback;
        }
    }
}
