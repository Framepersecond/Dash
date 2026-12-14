package dash.security;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.nio.file.attribute.PosixFilePermissions;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.Base64;
import java.util.HashMap;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;

/**
 * Carries panel sessions across a server restart, so "Restart" from the panel does not log everyone out.
 * Only SHA-256 hashes of the session tokens are written, never the tokens themselves, and the file is
 * consumed (deleted) on the next start. Bridge-bound sessions are never stored.
 */
public final class SessionStore {
    /**
     * {@code id}, {@code created}, {@code lastSeen}, {@code userAgent} and {@code ip} describe the session in the session
     * overview; files written before the overview existed carry only the first two fields and load with empty details.
     */
    public record Saved(String username, long expiresAt, String id, long created, long lastSeen, String userAgent, String ip) {
        public Saved {
            id = id == null ? "" : id;
            userAgent = userAgent == null ? "" : userAgent;
            ip = ip == null ? "" : ip;
        }

        public Saved(String username, long expiresAt) {
            this(username, expiresAt, "", 0L, 0L, "", "");
        }
    }

    private SessionStore() {
    }

    public static String hash(String token) {
        try {
            byte[] digest = MessageDigest.getInstance("SHA-256").digest(token.getBytes(StandardCharsets.UTF_8));
            return HexFormat.of().formatHex(digest);
        } catch (NoSuchAlgorithmException ex) {
            throw new IllegalStateException(ex);
        }
    }

    public static void save(Path file, Map<String, Saved> byHash) {
        long now = System.currentTimeMillis();
        StringBuilder out = new StringBuilder();
        byHash.forEach((hash, saved) -> {
            if (saved.expiresAt() > now && saved.username() != null && !saved.username().isBlank()) {
                out.append(hash).append('\t').append(saved.expiresAt()).append('\t')
                        .append(Base64.getUrlEncoder().withoutPadding().encodeToString(saved.username().getBytes(StandardCharsets.UTF_8)))
                        .append('\t').append(saved.id()).append('\t').append(saved.created()).append('\t').append(saved.lastSeen())
                        .append('\t').append(Base64.getUrlEncoder().withoutPadding().encodeToString(saved.userAgent().getBytes(StandardCharsets.UTF_8)))
                        .append('\t').append(Base64.getUrlEncoder().withoutPadding().encodeToString(saved.ip().getBytes(StandardCharsets.UTF_8)))
                        .append('\n');
            }
        });
        try {
            if (out.length() == 0) {
                Files.deleteIfExists(file);
                return;
            }
            Files.createDirectories(file.getParent());
            Path tmp = file.resolveSibling(file.getFileName() + ".tmp");
            Files.writeString(tmp, out, StandardCharsets.UTF_8);
            try {
                Files.setPosixFilePermissions(tmp, PosixFilePermissions.fromString("rw-------"));
            } catch (UnsupportedOperationException | IOException ignored) {
            }
            try {
                Files.move(tmp, file, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
            } catch (AtomicMoveNotSupportedException ex) {
                Files.move(tmp, file, StandardCopyOption.REPLACE_EXISTING);
            }
        } catch (IOException ignored) {
        }
    }

    /** Reads and deletes the stored sessions; expired or malformed lines are dropped. */
    public static Map<String, Saved> load(Path file) {
        Map<String, Saved> result = new HashMap<>();
        if (file == null || !Files.isRegularFile(file)) {
            return result;
        }
        long now = System.currentTimeMillis();
        try {
            List<String> lines = Files.readAllLines(file, StandardCharsets.UTF_8);
            for (String line : lines) {
                String[] parts = line.split("\t", -1);
                if ((parts.length != 3 && parts.length != 8) || parts[0].length() != 64) continue;
                try {
                    long expiresAt = Long.parseLong(parts[1]);
                    String user = new String(Base64.getUrlDecoder().decode(parts[2]), StandardCharsets.UTF_8);
                    if (expiresAt > now && !user.isBlank()) {
                        if (parts.length == 8) {
                            result.put(parts[0], new Saved(user, expiresAt, parts[3].replaceAll("[^0-9a-f]", ""), Long.parseLong(parts[4]),
                                    Long.parseLong(parts[5]), new String(Base64.getUrlDecoder().decode(parts[6]), StandardCharsets.UTF_8),
                                    new String(Base64.getUrlDecoder().decode(parts[7]), StandardCharsets.UTF_8)));
                        } else {
                            result.put(parts[0], new Saved(user, expiresAt));
                        }
                    }
                } catch (IllegalArgumentException ignored) {
                }
            }
        } catch (IOException ignored) {
        } finally {
            try {
                Files.deleteIfExists(file);
            } catch (IOException ignored) {
            }
        }
        return result;
    }
}
