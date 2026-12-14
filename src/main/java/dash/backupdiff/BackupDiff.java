package dash.backupdiff;

import java.io.IOException;
import java.io.InputStream;
import java.nio.file.FileVisitResult;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.nio.file.SimpleFileVisitor;
import java.nio.file.attribute.BasicFileAttributes;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.function.LongSupplier;
import java.util.function.Predicate;
import java.util.zip.CRC32;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;

/**
 * Read-only "what would a restore change" comparison of a backup ZIP against the live server folder.
 *
 * <p>Every file entry of the archive is compared with the file at the same place below the server root: missing now
 * ({@link Kind#ADDED}, the restore would create it), different ({@link Kind#CHANGED}: other size, other type, or the same
 * size with another CRC32; the live CRC is computed streaming) or the same. Files that exist now below a folder the
 * archive contains but are not in the archive are {@link Kind#REMOVED} (newer than the backup). Results are grouped by the
 * top folder with counts, bytes and the first paths of each kind.
 *
 * <p>Safety: nothing is written. Entry names go through the same zip-slip rules as the restore (no absolute paths, no
 * {@code ..}, no backslash, colon or NUL, the resolved path must stay below the root), paths that cross a symbolic link
 * are skipped, and the caller's {@code protectedPath} predicate (the panel data folder) hides those files completely: they
 * are neither hashed nor listed, only counted. A {@link Budget} bounds time, hashed bytes, entries and walked files; when
 * it runs out the result is marked {@code partial} instead of hanging the request. Platform free (Dash, ForgeDash,
 * FabricDash and NeoDash use the same file).
 */
public final class BackupDiff {
    /** Archive bookkeeping files that a restore skips as well. */
    private static final Set<String> IGNORED_ENTRIES = Set.of("neodash-backup.txt");
    private static final int BUFFER = 64 * 1024;

    private BackupDiff() {
    }

    public enum Kind { ADDED, CHANGED, REMOVED }

    /** Limits of one comparison. */
    public record Budget(long maxMillis, long maxHashBytes, int maxEntries, int maxLiveFiles, int samplePerKind) {
        public Budget {
            maxMillis = Math.max(1L, maxMillis);
            maxHashBytes = Math.max(0L, maxHashBytes);
            maxEntries = Math.max(1, maxEntries);
            maxLiveFiles = Math.max(1, maxLiveFiles);
            samplePerKind = Math.max(0, Math.min(200, samplePerKind));
        }

        /** About four seconds, 2 GiB hashed, 200 000 entries and 200 000 walked files, 15 paths per kind and folder. */
        public static Budget defaults() {
            return new Budget(4_000L, 2L * 1024L * 1024L * 1024L, 200_000, 200_000, 15);
        }
    }

    /** One top folder ("" stands for files directly in the server folder). */
    public record Group(String folder, int added, int changed, int removed, int unchanged, long addedBytes,
            long changedBytes, long removedBytes, List<String> addedPaths, List<String> changedPaths, List<String> removedPaths) {
        public int total() {
            return added + changed + removed;
        }
    }

    /**
     * The comparison. {@code entries}/{@code archiveBytes}: file entries and their uncompressed size in the archive (as far
     * as read); {@code protectedSkipped}: entries in the panel data folder; {@code unsafeSkipped}: entries a restore refuses.
     * {@code partialReason} is empty for a complete result.
     */
    public record Result(String backup, int entries, long archiveBytes, int added, int changed, int removed, int unchanged,
            long addedBytes, long changedBytes, long removedBytes, int protectedSkipped, int unsafeSkipped, List<Group> groups,
            boolean partial, String partialReason, long elapsedMillis, String error) {
        public boolean ok() {
            return error == null || error.isEmpty();
        }

        public int changes() {
            return added + changed + removed;
        }
    }

    /** Compares {@code archive} with {@code serverRoot}; never throws for a bad archive (the result carries the error). */
    public static Result compute(Path archive, Path serverRoot, Predicate<Path> protectedPath, Budget budget, LongSupplier clock) {
        Budget limits = budget == null ? Budget.defaults() : budget;
        LongSupplier time = clock == null ? System::currentTimeMillis : clock;
        Predicate<Path> guard = protectedPath == null ? p -> false : protectedPath;
        long started = time.getAsLong();
        String name = archive == null || archive.getFileName() == null ? "" : archive.getFileName().toString();
        if (archive == null || serverRoot == null || !Files.isRegularFile(archive, LinkOption.NOFOLLOW_LINKS)) {
            return failed(name, "The backup was not found.", 0L);
        }
        Path root = serverRoot.toAbsolutePath().normalize();
        State s = new State(limits, time, started + limits.maxMillis());
        try (ZipFile zip = new ZipFile(archive.toFile())) {
            var entries = zip.entries();
            Set<String> seen = new HashSet<>();
            Set<Path> safeDirs = new HashSet<>();
            while (entries.hasMoreElements()) {
                ZipEntry entry = entries.nextElement();
                if (s.entries >= limits.maxEntries()) {
                    s.cut("entries");
                    break;
                }
                String entryName = entry.getName();
                if (entry.isDirectory()) {
                    String dir = safeName(entryName == null ? "" : stripSlash(entryName));
                    if (dir != null) {
                        s.archiveTops.add(top(dir));
                    }
                    continue;
                }
                if (entryName != null && IGNORED_ENTRIES.contains(entryName)) {
                    continue;
                }
                s.entries++;
                s.archiveBytes += Math.max(0L, entry.getSize());
                if (s.stopped) {
                    continue; // keep counting the archive totals, compare nothing more
                }
                String clean = safeName(entryName);
                Path live = clean == null ? null : root.resolve(clean).normalize();
                if (clean == null || !live.startsWith(root) || live.equals(root) || !seen.add(clean)) {
                    s.unsafeSkipped++;
                    continue;
                }
                if (guard.test(live)) {
                    s.protectedSkipped++;
                    continue;
                }
                if (crossesLink(root, live, safeDirs)) {
                    s.unsafeSkipped++;
                    continue;
                }
                s.archiveFiles.add(clean);
                if (clean.indexOf('/') > 0) {
                    s.archiveTops.add(top(clean));
                }
                compareEntry(s, zip, entry, clean, live);
                if (time.getAsLong() > s.deadline) {
                    s.cut("time");
                }
            }
        } catch (IOException | RuntimeException ex) {
            return failed(name, "The backup could not be read: " + clip(ex.getMessage()), time.getAsLong() - started);
        }
        if (!s.stopped) {
            for (String folder : s.archiveTops) {
                if (s.stopped) {
                    break;
                }
                walkRemoved(s, root, folder, guard);
            }
        }
        List<Group> groups = new ArrayList<>();
        for (Acc a : s.groups.values()) {
            groups.add(new Group(a.folder, a.added, a.changed, a.removed, a.unchanged, a.addedBytes, a.changedBytes, a.removedBytes,
                    List.copyOf(a.addedPaths), List.copyOf(a.changedPaths), List.copyOf(a.removedPaths)));
        }
        return new Result(name, s.entries, s.archiveBytes, s.added, s.changed, s.removed, s.unchanged, s.addedBytes, s.changedBytes,
                s.removedBytes, s.protectedSkipped, s.unsafeSkipped, List.copyOf(groups), s.stopped, s.reason,
                Math.max(0L, time.getAsLong() - started), "");
    }

    private static void compareEntry(State s, ZipFile zip, ZipEntry entry, String clean, Path live) throws IOException {
        long size = Math.max(0L, entry.getSize());
        if (!Files.exists(live, LinkOption.NOFOLLOW_LINKS)) {
            s.count(clean, Kind.ADDED, size);
            return;
        }
        if (Files.isSymbolicLink(live) || !Files.isRegularFile(live, LinkOption.NOFOLLOW_LINKS)) {
            s.count(clean, Kind.CHANGED, size);
            return;
        }
        long liveSize = Files.size(live);
        if (entry.getSize() >= 0 && liveSize != entry.getSize()) {
            s.count(clean, Kind.CHANGED, size);
            return;
        }
        long expected = entry.getCrc();
        if (expected < 0) {
            expected = archiveCrc(s, zip, entry);
            if (expected < 0) {
                return; // budget ran out while reading the archive side
            }
        }
        if (s.hashed + liveSize > s.budget.maxHashBytes()) {
            s.cut("bytes");
            return;
        }
        long actual = fileCrc(s, live);
        if (actual < 0) {
            return;
        }
        if (actual == expected) {
            s.same(clean);
        } else {
            s.count(clean, Kind.CHANGED, size);
        }
    }

    /** CRC32 of a live file, streaming; -1 when the time budget ran out meanwhile (the result is then partial). */
    private static long fileCrc(State s, Path file) throws IOException {
        CRC32 crc = new CRC32();
        byte[] buffer = new byte[BUFFER];
        try (InputStream in = Files.newInputStream(file, LinkOption.NOFOLLOW_LINKS)) {
            int read;
            while ((read = in.read(buffer)) != -1) {
                crc.update(buffer, 0, read);
                s.hashed += read;
                if (s.time.getAsLong() > s.deadline) {
                    s.cut("time");
                    return -1L;
                }
            }
        }
        return crc.getValue();
    }

    private static long archiveCrc(State s, ZipFile zip, ZipEntry entry) throws IOException {
        CRC32 crc = new CRC32();
        byte[] buffer = new byte[BUFFER];
        try (InputStream in = zip.getInputStream(entry)) {
            int read;
            while ((read = in.read(buffer)) != -1) {
                crc.update(buffer, 0, read);
                s.hashed += read;
                if (s.time.getAsLong() > s.deadline || s.hashed > s.budget.maxHashBytes()) {
                    s.cut(s.time.getAsLong() > s.deadline ? "time" : "bytes");
                    return -1L;
                }
            }
        }
        return crc.getValue();
    }

    private static void walkRemoved(State s, Path root, String folder, Predicate<Path> guard) {
        Path start = root.resolve(folder).normalize();
        if (!start.startsWith(root) || start.equals(root) || !Files.isDirectory(start, LinkOption.NOFOLLOW_LINKS)
                || Files.isSymbolicLink(start) || guard.test(start)) {
            return;
        }
        try {
            Files.walkFileTree(start, new SimpleFileVisitor<>() {
                @Override
                public FileVisitResult preVisitDirectory(Path dir, BasicFileAttributes attrs) {
                    if (s.stopped) {
                        return FileVisitResult.TERMINATE;
                    }
                    return attrs.isSymbolicLink() || guard.test(dir.toAbsolutePath().normalize()) ? FileVisitResult.SKIP_SUBTREE
                            : FileVisitResult.CONTINUE;
                }

                @Override
                public FileVisitResult visitFile(Path file, BasicFileAttributes attrs) {
                    if (++s.walked > s.budget.maxLiveFiles()) {
                        s.cut("files");
                        return FileVisitResult.TERMINATE;
                    }
                    if ((s.walked & 255) == 0 && s.time.getAsLong() > s.deadline) {
                        s.cut("time");
                        return FileVisitResult.TERMINATE;
                    }
                    Path abs = file.toAbsolutePath().normalize();
                    if (!attrs.isRegularFile() || attrs.isSymbolicLink() || skippedByBackups(abs) || guard.test(abs)) {
                        return FileVisitResult.CONTINUE;
                    }
                    String rel = root.relativize(abs).toString().replace('\\', '/');
                    if (!s.archiveFiles.contains(rel)) {
                        s.count(rel, Kind.REMOVED, attrs.size());
                    }
                    return FileVisitResult.CONTINUE;
                }

                @Override
                public FileVisitResult visitFileFailed(Path file, IOException exc) {
                    return FileVisitResult.CONTINUE;
                }
            });
        } catch (IOException ignored) {
            // an unreadable folder only means fewer "removed" rows
        }
        if (!s.stopped && s.time.getAsLong() > s.deadline) {
            s.cut("time");
        }
    }

    /** Files the backup writer never stores (locks, logs, partial files): they are not "removed" by a restore. */
    static boolean skippedByBackups(Path file) {
        Path fn = file.getFileName();
        if (fn == null) {
            return true;
        }
        String name = fn.toString().toLowerCase(Locale.ROOT);
        return name.equals("session.lock") || name.endsWith(".lock") || name.endsWith(".lck") || name.endsWith(".pid")
                || name.endsWith(".log") || name.endsWith(".db-journal") || name.endsWith(".part") || name.endsWith(".log.gz");
    }

    /** The entry name when a restore would accept it, else null. Same rules as the restore code (zip-slip guard). */
    public static String safeName(String raw) {
        if (raw == null || raw.isBlank() || raw.length() > 1024 || raw.startsWith("/") || raw.startsWith("\\")
                || raw.contains("\\") || raw.contains(":") || raw.indexOf('\0') >= 0) {
            return null;
        }
        for (String part : raw.split("/", -1)) {
            if (part.equals(".") || part.equals("..") || part.isEmpty()) {
                return null;
            }
        }
        return raw;
    }

    private static boolean crossesLink(Path root, Path live, Set<Path> safeDirs) {
        Path parent = live.getParent();
        if (parent == null || parent.equals(root) || safeDirs.contains(parent)) {
            return false;
        }
        Path cursor = root;
        for (Path part : root.relativize(parent)) {
            cursor = cursor.resolve(part);
            if (safeDirs.contains(cursor)) {
                continue;
            }
            if (Files.isSymbolicLink(cursor)) {
                return true;
            }
            safeDirs.add(cursor);
        }
        return false;
    }

    private static String stripSlash(String name) {
        String out = name;
        while (out.endsWith("/")) {
            out = out.substring(0, out.length() - 1);
        }
        return out;
    }

    static String top(String clean) {
        int slash = clean.indexOf('/');
        return slash < 0 ? "" : clean.substring(0, slash);
    }

    private static Result failed(String name, String message, long elapsed) {
        return new Result(name, 0, 0L, 0, 0, 0, 0, 0L, 0L, 0L, 0, 0, List.of(), false, "", Math.max(0L, elapsed), message);
    }

    private static String clip(String message) {
        String m = message == null ? "unknown error" : message.replaceAll("[\\r\\n\\t]+", " ").trim();
        return m.length() > 160 ? m.substring(0, 160) : m;
    }

    // ------------------------------------------------------------------ JSON

    /** Compact JSON of a result (hand-built like the other panel endpoints). */
    public static String json(Result r) {
        StringBuilder b = new StringBuilder("{");
        b.append("\"backup\":").append(q(r.backup())).append(",\"ok\":").append(r.ok());
        if (!r.ok()) {
            return b.append(",\"error\":").append(q(r.error())).append('}').toString();
        }
        b.append(",\"partial\":").append(r.partial()).append(",\"partialReason\":").append(q(r.partialReason()))
                .append(",\"elapsedMillis\":").append(r.elapsedMillis()).append(",\"entries\":").append(r.entries())
                .append(",\"archiveBytes\":").append(r.archiveBytes()).append(",\"added\":").append(r.added())
                .append(",\"changed\":").append(r.changed()).append(",\"removed\":").append(r.removed())
                .append(",\"unchanged\":").append(r.unchanged()).append(",\"addedBytes\":").append(r.addedBytes())
                .append(",\"changedBytes\":").append(r.changedBytes()).append(",\"removedBytes\":").append(r.removedBytes())
                .append(",\"protectedSkipped\":").append(r.protectedSkipped()).append(",\"unsafeSkipped\":").append(r.unsafeSkipped())
                .append(",\"groups\":[");
        boolean first = true;
        for (Group g : r.groups()) {
            if (!first) {
                b.append(',');
            }
            first = false;
            b.append("{\"folder\":").append(q(g.folder())).append(",\"added\":").append(g.added()).append(",\"changed\":").append(g.changed())
                    .append(",\"removed\":").append(g.removed()).append(",\"unchanged\":").append(g.unchanged())
                    .append(",\"addedBytes\":").append(g.addedBytes()).append(",\"changedBytes\":").append(g.changedBytes())
                    .append(",\"removedBytes\":").append(g.removedBytes()).append(",\"addedPaths\":").append(arr(g.addedPaths()))
                    .append(",\"changedPaths\":").append(arr(g.changedPaths())).append(",\"removedPaths\":").append(arr(g.removedPaths())).append('}');
        }
        return b.append("]}").toString();
    }

    private static String arr(List<String> items) {
        StringBuilder b = new StringBuilder("[");
        for (int i = 0; i < items.size(); i++) {
            if (i > 0) {
                b.append(',');
            }
            b.append(q(items.get(i)));
        }
        return b.append(']').toString();
    }

    static String q(String value) {
        String v = value == null ? "" : value;
        StringBuilder b = new StringBuilder("\"");
        for (int i = 0; i < v.length(); i++) {
            char c = v.charAt(i);
            switch (c) {
                case '"' -> b.append("\\\"");
                case '\\' -> b.append("\\\\");
                case '<' -> b.append("\\u003c");
                case '>' -> b.append("\\u003e");
                case '&' -> b.append("\\u0026");
                default -> {
                    if (c < 0x20) {
                        b.append(String.format(Locale.ROOT, "\\u%04x", (int) c));
                    } else {
                        b.append(c);
                    }
                }
            }
        }
        return b.append('"').toString();
    }

    // ------------------------------------------------------------------ accumulation

    private static final class Acc {
        final String folder;
        int added;
        int changed;
        int removed;
        int unchanged;
        long addedBytes;
        long changedBytes;
        long removedBytes;
        final List<String> addedPaths = new ArrayList<>();
        final List<String> changedPaths = new ArrayList<>();
        final List<String> removedPaths = new ArrayList<>();

        Acc(String folder) {
            this.folder = folder;
        }
    }

    private static final class State {
        final Budget budget;
        final LongSupplier time;
        final long deadline;
        final Map<String, Acc> groups = new TreeMap<>();
        final Set<String> archiveFiles = new HashSet<>();
        final Set<String> archiveTops = new LinkedHashSet<>();
        int entries;
        long archiveBytes;
        int added;
        int changed;
        int removed;
        int unchanged;
        long addedBytes;
        long changedBytes;
        long removedBytes;
        int protectedSkipped;
        int unsafeSkipped;
        long hashed;
        int walked;
        boolean stopped;
        String reason = "";

        State(Budget budget, LongSupplier time, long deadline) {
            this.budget = budget;
            this.time = time;
            this.deadline = deadline;
        }

        void cut(String why) {
            if (!stopped) {
                stopped = true;
                reason = why;
            }
        }

        Acc group(String path) {
            return groups.computeIfAbsent(top(path), Acc::new);
        }

        void same(String path) {
            unchanged++;
            group(path).unchanged++;
        }

        void count(String path, Kind kind, long bytes) {
            Acc a = group(path);
            int sample = budget.samplePerKind();
            switch (kind) {
                case ADDED -> {
                    added++;
                    addedBytes += bytes;
                    a.added++;
                    a.addedBytes += bytes;
                    if (a.addedPaths.size() < sample) {
                        a.addedPaths.add(path);
                    }
                }
                case CHANGED -> {
                    changed++;
                    changedBytes += bytes;
                    a.changed++;
                    a.changedBytes += bytes;
                    if (a.changedPaths.size() < sample) {
                        a.changedPaths.add(path);
                    }
                }
                case REMOVED -> {
                    removed++;
                    removedBytes += bytes;
                    a.removed++;
                    a.removedBytes += bytes;
                    if (a.removedPaths.size() < sample) {
                        a.removedPaths.add(path);
                    }
                }
            }
        }
    }
}
