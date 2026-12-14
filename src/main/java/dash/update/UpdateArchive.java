package dash.update;

import dash.mcp.McpJson;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Stream;

/**
 * The update archive: for every rollout the old jar and a copy of the plugin's config folder, kept for a retention
 * period so any update can be rolled back with one click. Layout: {@code <root>/<id>/jar/<old file>},
 * {@code <root>/<id>/config/...}, {@code <root>/<id>/meta.json}. All paths are checked to stay inside the archive,
 * symbolic links are never followed, the size of a config snapshot is capped. Platform free.
 */
public final class UpdateArchive {
    public static final long MAX_CONFIG_BYTES = 256L * 1024 * 1024;
    public static final int MAX_CONFIG_FILES = 20_000;
    public static final long DAY = 86_400_000L;

    private final Path root;

    public UpdateArchive(Path root) {
        this.root = root.toAbsolutePath().normalize();
    }

    /** What an archive entry says about itself. */
    public record Entry(String id, String plugin, String oldFile, String oldVersion, String newVersion, long createdAt,
            boolean hasJar, boolean configComplete, boolean hasConfig, long bytes) {
    }

    private Path dir(String id) throws IOException {
        if (id == null || !id.matches("[A-Za-z0-9_-]{1,64}")) {
            throw new IOException("Invalid archive id.");
        }
        Path d = root.resolve(id).normalize();
        if (!d.startsWith(root)) {
            throw new IOException("Invalid archive path.");
        }
        return d;
    }

    /** Copies the old jar and the config folder; returns the entry. A config folder that is too big is skipped and flagged. */
    public Entry create(String id, String plugin, Path oldJar, Path configDir, String oldVersion, String newVersion, long now)
            throws IOException {
        Path d = dir(id);
        Files.createDirectories(d.resolve("jar"));
        String jarName = oldJar.getFileName().toString();
        Files.copy(oldJar, d.resolve("jar").resolve(jarName), StandardCopyOption.REPLACE_EXISTING);
        boolean complete = true;
        boolean hasConfig = false;
        if (configDir != null && Files.isDirectory(configDir, LinkOption.NOFOLLOW_LINKS)) {
            long[] budget = {MAX_CONFIG_BYTES};
            int[] files = {0};
            complete = copyTree(configDir, d.resolve("config"), budget, files);
            hasConfig = true;
        }
        Files.writeString(d.resolve("meta.json"), McpJson.write(McpJson.obj("id", id, "plugin", plugin, "oldFile", jarName,
                "oldVersion", oldVersion == null ? "" : oldVersion, "newVersion", newVersion == null ? "" : newVersion,
                "createdAt", now, "configComplete", complete, "hasConfig", hasConfig)), StandardCharsets.UTF_8);
        return entry(id).orElseThrow(() -> new IOException("The archive entry could not be written."));
    }

    private static boolean copyTree(Path source, Path target, long[] budget, int[] files) throws IOException {
        boolean complete = true;
        Files.createDirectories(target);
        try (Stream<Path> stream = Files.walk(source)) {
            for (Path path : stream.sorted().toList()) {
                if (Files.isSymbolicLink(path)) {
                    continue;
                }
                Path dest = target.resolve(source.relativize(path).toString()).normalize();
                if (!dest.startsWith(target)) {
                    throw new IOException("Config copy escaped the archive.");
                }
                if (Files.isDirectory(path, LinkOption.NOFOLLOW_LINKS)) {
                    Files.createDirectories(dest);
                } else if (Files.isRegularFile(path, LinkOption.NOFOLLOW_LINKS)) {
                    long size = Files.size(path);
                    if (++files[0] > MAX_CONFIG_FILES || size > budget[0]) {
                        complete = false;
                        continue;
                    }
                    budget[0] -= size;
                    Files.createDirectories(dest.getParent());
                    Files.copy(path, dest, StandardCopyOption.REPLACE_EXISTING);
                }
            }
        }
        return complete;
    }

    public java.util.Optional<Entry> entry(String id) {
        try {
            Path d = dir(id);
            Path meta = d.resolve("meta.json");
            if (!Files.isRegularFile(meta)) {
                return java.util.Optional.empty();
            }
            Map<String, Object> m = McpJson.parseObject(Files.readString(meta, StandardCharsets.UTF_8));
            String jar = m.get("oldFile") instanceof String s ? s : "";
            return java.util.Optional.of(new Entry(id, str(m, "plugin"), jar, str(m, "oldVersion"), str(m, "newVersion"),
                    m.get("createdAt") instanceof Number n ? n.longValue() : 0L,
                    !jar.isEmpty() && Files.isRegularFile(d.resolve("jar").resolve(jar)),
                    !Boolean.FALSE.equals(m.get("configComplete")), Boolean.TRUE.equals(m.get("hasConfig")) && Files.isDirectory(d.resolve("config")),
                    size(d)));
        } catch (IOException | RuntimeException ex) {
            return java.util.Optional.empty();
        }
    }

    private static String str(Map<String, Object> m, String k) {
        return m.get(k) instanceof String s ? s : "";
    }

    public List<Entry> entries() {
        List<Entry> out = new ArrayList<>();
        if (!Files.isDirectory(root)) {
            return out;
        }
        try (Stream<Path> stream = Files.list(root)) {
            for (Path p : stream.toList()) {
                entry(p.getFileName().toString()).ifPresent(out::add);
            }
        } catch (IOException ignored) {
            // empty listing
        }
        out.sort(Comparator.comparingLong(Entry::createdAt).reversed());
        return out;
    }

    /** The archived old jar, for the restore. */
    public Path jar(String id) throws IOException {
        Entry e = entry(id).orElseThrow(() -> new IOException("No such archive entry."));
        Path jar = dir(id).resolve("jar").resolve(e.oldFile()).normalize();
        if (!e.hasJar() || !jar.startsWith(dir(id))) {
            throw new IOException("The archived jar is missing.");
        }
        return jar;
    }

    /**
     * Puts the archived config folder back: the current folder is first moved to {@code <archive>/config-before-rollback}
     * (so nothing is lost), then the snapshot is copied in. Does nothing when the entry has no config snapshot.
     *
     * @return true when a snapshot was restored
     */
    public boolean restoreConfig(String id, Path configDir) throws IOException {
        Entry e = entry(id).orElseThrow(() -> new IOException("No such archive entry."));
        if (!e.hasConfig() || configDir == null) {
            return false;
        }
        Path d = dir(id);
        Path snapshot = d.resolve("config");
        if (Files.isDirectory(configDir, LinkOption.NOFOLLOW_LINKS)) {
            Path keep = d.resolve("config-before-rollback");
            deleteTree(keep);
            try {
                Files.move(configDir, keep);
            } catch (IOException moveFailed) {
                copyTree(configDir, keep, new long[]{MAX_CONFIG_BYTES}, new int[]{0});
                deleteTree(configDir);
            }
        }
        copyTree(snapshot, configDir, new long[]{Long.MAX_VALUE}, new int[]{Integer.MIN_VALUE});
        return true;
    }

    /**
     * Deletes entries older than the retention. Entries of {@code keep} (jobs still in progress) always stay.
     *
     * @return the ids that were removed
     */
    public List<String> purge(long now, int retentionDays, Set<String> keep) {
        List<String> removed = new ArrayList<>();
        long limit = Math.max(1, retentionDays) * DAY;
        for (Entry e : entries()) {
            if (keep.contains(e.id()) || now - e.createdAt() < limit) {
                continue;
            }
            try {
                deleteTree(dir(e.id()));
                removed.add(e.id());
            } catch (IOException ignored) {
                // stays for the next purge
            }
        }
        return removed;
    }

    public void delete(String id) throws IOException {
        deleteTree(dir(id));
    }

    static void deleteTree(Path path) throws IOException {
        if (!Files.exists(path, LinkOption.NOFOLLOW_LINKS)) {
            return;
        }
        try (Stream<Path> stream = Files.walk(path)) {
            for (Path p : stream.sorted(Comparator.reverseOrder()).toList()) {
                Files.deleteIfExists(p);
            }
        }
    }

    private static long size(Path dir) {
        try (Stream<Path> stream = Files.walk(dir)) {
            return stream.filter(p -> Files.isRegularFile(p, LinkOption.NOFOLLOW_LINKS)).mapToLong(p -> {
                try {
                    return Files.size(p);
                } catch (IOException ex) {
                    return 0L;
                }
            }).sum();
        } catch (IOException ex) {
            return 0L;
        }
    }
}
