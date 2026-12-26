package dash.mcp;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

/**
 * One-time cleanup after the internal Dash AI was removed (platform free): deletes the stored provider key and its
 * encryption key (the "vault": {@code ai/ai-secrets.dat} and {@code ai/ai-agent.key} in the panel data folder).
 * The files are overwritten with zeros first (best effort), then deleted. The old conversation database
 * ({@code ai/ai-agent.db}) is left alone: it holds no key, and deleting a record of conversations is the
 * operator's decision; it is no longer read by anything.
 */
public final class LegacyAiCleanup {

    static final List<String> VAULT_FILES = List.of("ai-secrets.dat", "ai-agent.key");

    private LegacyAiCleanup() {
    }

    /** Names of the vault files that existed and were removed (empty when there was nothing to do). */
    public static List<String> removeProviderSecrets(Path dataDir) {
        List<String> removed = new ArrayList<>();
        Path dir = dataDir.resolve("ai");
        for (String name : VAULT_FILES) {
            Path file = dir.resolve(name);
            try {
                if (!Files.exists(file, LinkOption.NOFOLLOW_LINKS)) {
                    continue;
                }
                if (Files.isRegularFile(file, LinkOption.NOFOLLOW_LINKS)) {
                    long size = Files.size(file);
                    if (size > 0 && size < 1_000_000L) {
                        Files.write(file, new byte[(int) size]);
                    }
                }
                Files.delete(file);
                removed.add(name);
            } catch (IOException | RuntimeException ex) {
                try {
                    Files.deleteIfExists(file);
                    removed.add(name);
                } catch (IOException | RuntimeException ignored) {
                    // reported by the next start again: the file is still there
                }
            }
        }
        return removed;
    }

    /** The audit detail for a removal. */
    public static String auditDetail(List<String> removed) {
        return auditDetail(removed, Path.of("plugins", "Dash"));
    }

    /** As above, naming the panel data folder of this server ("plugins/Dash" on Paper). */
    public static String auditDetail(List<String> removed, Path dataDir) {
        Path parent = dataDir.getParent();
        String folder = (parent == null || parent.getFileName() == null ? "" : parent.getFileName() + "/") + dataDir.getFileName();
        return "The internal Dash AI was removed. Deleted the stored provider key files: " + String.join(", ", removed)
                + ". The old conversation database " + folder + "/ai/ai-agent.db is no longer used and can be deleted by hand.";
    }
}
