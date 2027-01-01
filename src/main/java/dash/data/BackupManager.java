package dash.data;

import org.bukkit.Bukkit;
import org.bukkit.plugin.java.JavaPlugin;
import org.bukkit.scheduler.BukkitTask;

import java.io.*;
import java.nio.file.*;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.*;
import java.util.concurrent.CompletableFuture;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

public class BackupManager {

    private final JavaPlugin plugin;
    private final File backupDir;
    private BukkitTask scheduledTask;
    private int scheduleHours = 0;
    private final java.util.concurrent.atomic.AtomicBoolean backupRunning = new java.util.concurrent.atomic.AtomicBoolean();
    private final java.util.concurrent.atomic.AtomicInteger activeWriters = new java.util.concurrent.atomic.AtomicInteger();
    private volatile long lastBackupFinishedAt = 0L;
    private static final long MIN_MANUAL_INTERVAL_MILLIS = 60_000L;

    public BackupManager(JavaPlugin plugin) {
        this.plugin = plugin;
        this.backupDir = new File(plugin.getDataFolder(), "backups");
        if (!backupDir.exists())
            backupDir.mkdirs();

        scheduleHours = plugin.getConfig().getInt("backup-schedule-hours", 0);
        if (scheduleHours > 0) {
            startSchedule(scheduleHours);
        }
    }

    public void stop() {
        if (scheduledTask != null) {
            scheduledTask.cancel();
        }
    }

    public void startSchedule(int hours) {
        this.scheduleHours = hours;
        plugin.getConfig().set("backup-schedule-hours", hours);
        plugin.saveConfig();

        if (scheduledTask != null) {
            scheduledTask.cancel();
        }

        if (hours > 0) {
            long ticks = hours * 60L * 60L * 20L;
            scheduledTask = Bukkit.getScheduler().runTaskTimerAsynchronously(plugin, this::createBackup, ticks, ticks);
        }
    }

    public void stopSchedule() {
        scheduleHours = 0;
        plugin.getConfig().set("backup-schedule-hours", 0);
        plugin.saveConfig();

        if (scheduledTask != null) {
            scheduledTask.cancel();
            scheduledTask = null;
        }
    }

    public int getScheduleHours() {
        return scheduleHours;
    }

    /** True while a backup archive is being written; the Autopilot skips its evaluation meanwhile. */
    public boolean isBusy() {
        return backupRunning.get() || activeWriters.get() > 0;
    }

    /**
     * Starts a backup on a worker thread. Only one backup runs at a time and manual requests are spaced one minute
     * apart: a loop of requests must not be able to rotate every real restore point away.
     */
    public CompletableFuture<BackupResult> createBackupAsync() {
        CompletableFuture<BackupResult> future = new CompletableFuture<>();
        if (System.currentTimeMillis() - lastBackupFinishedAt < MIN_MANUAL_INTERVAL_MILLIS) {
            future.complete(new BackupResult(false, null, 0, "A backup finished less than a minute ago. Try again shortly."));
            return future;
        }
        if (!backupRunning.compareAndSet(false, true)) {
            future.complete(new BackupResult(false, null, 0, "A backup is already running."));
            return future;
        }
        try {
            Bukkit.getScheduler().runTaskAsynchronously(plugin, () -> {
                try {
                    future.complete(createBackup());
                } catch (Throwable error) {
                    future.completeExceptionally(error);
                } finally {
                    backupRunning.set(false);
                }
            });
        } catch (Throwable error) {
            backupRunning.set(false);
            future.completeExceptionally(error);
        }
        return future;
    }

    public BackupResult createBackup() {
        activeWriters.incrementAndGet();
        try {
            return writeBackup();
        } finally {
            activeWriters.decrementAndGet();
        }
    }

    private synchronized BackupResult writeBackup() {
        String timestamp = LocalDateTime.now().format(DateTimeFormatter.ofPattern("yyyy-MM-dd_HH-mm-ss-SSS"));
        String fileName = "backup_" + timestamp + ".zip";
        Path backupRoot = backupDir.toPath().toAbsolutePath().normalize();
        Path archive = backupRoot.resolve(fileName);
        Path partial = backupRoot.resolve(fileName + ".part");
        boolean committed = false;

        try {
            Files.createDirectories(backupRoot);
            Path serverRoot = dash.Compat.serverRoot().toPath().toAbsolutePath().normalize();
            LinkedHashSet<String> toBackup = new LinkedHashSet<>(List.of(
                    "plugins",
                    "config",
                    "server.properties",
                    "bukkit.yml",
                    "spigot.yml",
                    "paper.yml",
                    "ops.json",
                    "whitelist.json",
                    "banned-players.json",
                    "banned-ips.json",
                    "world",
                    "world_nether",
                    "world_the_end"));
            String levelName = resolveLevelName(serverRoot);
            if (!levelName.isBlank()) {
                toBackup.add(levelName);
                toBackup.add(levelName + "_nether");
                toBackup.add(levelName + "_the_end");
            }

            if (dash.pumpkin.Pumpkin.active()) {
                dash.pumpkin.Pumpkin.save(); // the Paper core does not know the real worlds
                toBackup.addAll(dash.pumpkin.Pumpkin.backupRoots());
            }

            int entriesWritten = writeBackupArchive(serverRoot, backupRoot, partial, toBackup);
            if (entriesWritten == 0) {
                throw new IOException("No backup files were found in the server root.");
            }
            moveAtomically(partial, archive);
            committed = true;
            verifyBackupArchive(archive, entriesWritten);

            int maxBackups = Math.max(1, plugin.getConfig().getInt("backups.max-backups", 10));
            cleanOldBackups(maxBackups);
            lastBackupFinishedAt = System.currentTimeMillis();
            return new BackupResult(true, fileName, Files.size(archive), null);
        } catch (Exception e) {
            try {
                Files.deleteIfExists(partial);
                if (committed) {
                    Files.deleteIfExists(archive);
                }
            } catch (IOException ignored) {
            }
            plugin.getLogger().warning("Backup creation failed: " + e.getMessage());
            return new BackupResult(false, null, 0, e.getMessage());
        }
    }

    public static int writeBackupArchive(Path serverRoot, Path backupRoot, Path archive,
            Collection<String> roots) throws IOException {
        Path normalizedServerRoot = serverRoot.toAbsolutePath().normalize();
        Path normalizedBackupRoot = backupRoot.toAbsolutePath().normalize();
        Path normalizedArchive = archive.toAbsolutePath().normalize();
        if (!normalizedArchive.getParent().equals(normalizedBackupRoot)) {
            throw new IOException("Backup archive must be created inside the backup directory.");
        }
        if (Files.isSymbolicLink(normalizedBackupRoot)) {
            throw new IOException("Symbolic-link backup directories are not supported.");
        }

        int written = 0;
        try (ZipOutputStream output = new ZipOutputStream(Files.newOutputStream(normalizedArchive,
                StandardOpenOption.CREATE_NEW, StandardOpenOption.WRITE))) {
            for (String rootName : roots) {
                if (rootName == null || rootName.isBlank()) {
                    continue;
                }
                Path source = normalizedServerRoot.resolve(rootName).normalize();
                if (!source.startsWith(normalizedServerRoot)) {
                    throw new IOException("Backup source escapes the server root.");
                }
                written += addToArchive(source, rootName.replace('\\', '/'), normalizedBackupRoot, output);
            }
        }
        return written;
    }

    /** Hundreds of megabytes of Paper that PatchBukkit downloads again when they are missing. */
    private static final Path PATCHBUKKIT_CACHE = Path.of("plugins", "data", "patchbukkit", "cache");

    private static int addToArchive(Path source, String entryName, Path backupRoot,
            ZipOutputStream output) throws IOException {
        Path normalized = source.toAbsolutePath().normalize();
        if (normalized.startsWith(backupRoot) || Files.isSymbolicLink(normalized)
                || !Files.exists(normalized, LinkOption.NOFOLLOW_LINKS)
                || isPanelDataFolder(normalized) || normalized.endsWith(PATCHBUKKIT_CACHE)) {
            return 0;
        }
        if (Files.isDirectory(normalized, LinkOption.NOFOLLOW_LINKS)) {
            int written = 0;
            try (var children = Files.list(normalized)) {
                for (Path child : children.sorted().toList()) {
                    written += addToArchive(child, entryName + "/" + child.getFileName(), backupRoot, output);
                }
            }
            return written;
        }
        if (!Files.isRegularFile(normalized, LinkOption.NOFOLLOW_LINKS) || skipBackupFile(normalized)) {
            return 0;
        }

        ZipEntry entry = new ZipEntry(entryName);
        entry.setTime(Files.getLastModifiedTime(normalized, LinkOption.NOFOLLOW_LINKS).toMillis());
        output.putNextEntry(entry);
        Files.copy(normalized, output);
        output.closeEntry();
        return 1;
    }

    /**
     * The panel's own data folder ({@code plugins/Dash}) holds password hashes, the bridge secret, sessions and
     * databases. Server backups can be downloaded through the web panel, so they must never contain it.
     */
    private static boolean isPanelDataFolder(Path dir) {
        Path name = dir.getFileName();
        Path parent = dir.getParent();
        return name != null && parent != null && parent.getFileName() != null
                && name.toString().equalsIgnoreCase("dash")
                && parent.getFileName().toString().equalsIgnoreCase("plugins");
    }

    private static boolean skipBackupFile(Path file) {
        String name = file.getFileName().toString().toLowerCase(Locale.ROOT);
        return name.equals("session.lock") || name.endsWith(".lock") || name.endsWith(".lck")
                || name.endsWith(".pid") || name.endsWith(".log") || name.endsWith(".db-journal")
                || name.endsWith(".part");
    }

    private static void verifyBackupArchive(Path archive, int expectedEntries) throws IOException {
        int actualEntries = 0;
        try (java.util.zip.ZipFile zip = new java.util.zip.ZipFile(archive.toFile())) {
            var entries = zip.entries();
            while (entries.hasMoreElements()) {
                entries.nextElement();
                actualEntries++;
            }
        }
        if (actualEntries != expectedEntries) {
            throw new IOException("Backup verification failed.");
        }
    }

    private static void moveAtomically(Path source, Path target) throws IOException {
        try {
            Files.move(source, target, StandardCopyOption.ATOMIC_MOVE);
        } catch (AtomicMoveNotSupportedException ignored) {
            Files.move(source, target);
        }
    }

    private static String resolveLevelName(Path serverRoot) {
        Path propertiesFile = serverRoot.resolve("server.properties");
        if (!Files.isRegularFile(propertiesFile, LinkOption.NOFOLLOW_LINKS)) {
            return "world";
        }
        Properties properties = new Properties();
        try (InputStream input = Files.newInputStream(propertiesFile)) {
            properties.load(input);
            String value = properties.getProperty("level-name", "world").trim();
            return value.isBlank() ? "world" : value;
        } catch (IOException ignored) {
            return "world";
        }
    }

    private void cleanOldBackups(int keep) {
        File[] backups = backupDir.listFiles((dir, name) -> name.startsWith("backup_") && name.endsWith(".zip"));
        if (backups == null || backups.length <= keep)
            return;

        Arrays.sort(backups, Comparator.comparingLong(File::lastModified).reversed());

        // Rotation must never leave only very recent copies: the newest backup older than a day is kept as well.
        File oldestSafe = null;
        long dayAgo = System.currentTimeMillis() - 24L * 60L * 60L * 1000L;
        for (File backup : backups) {
            if (backup.lastModified() < dayAgo) {
                oldestSafe = backup;
                break;
            }
        }
        for (int i = keep; i < backups.length; i++) {
            if (backups[i].equals(oldestSafe)) {
                continue;
            }
            backups[i].delete();
        }
    }

    public List<BackupInfo> listBackups() {
        List<BackupInfo> list = new ArrayList<>();
        File[] backups = backupDir.listFiles((dir, name) -> name.startsWith("backup_") && name.endsWith(".zip"));
        if (backups == null)
            return list;

        Arrays.sort(backups, Comparator.comparingLong(File::lastModified).reversed());

        for (File backup : backups) {
            list.add(new BackupInfo(
                    backup.getName(),
                    backup.lastModified(),
                    backup.length()));
        }

        return list;
    }

    public File getBackupFile(String name) {
        // Only archives this manager creates: "backup_<timestamp>.zip". An empty name, ".", partial files or device
        // names must not resolve to anything.
        if (name == null || !name.matches("backup_[0-9A-Za-z_-]{1,60}\\.zip")) {
            return null;
        }
        File file = new File(backupDir, name);
        try {
            if (!Files.isRegularFile(file.toPath(), LinkOption.NOFOLLOW_LINKS)
                    || !file.getCanonicalFile().toPath().startsWith(backupDir.getCanonicalFile().toPath())) {
                return null;
            }
        } catch (IOException ex) {
            return null;
        }
        return file;
    }

    public boolean deleteBackup(String name) {
        File file = getBackupFile(name);
        return file != null && file.delete();
    }

    public boolean restoreBackup(String name) {
        activeWriters.incrementAndGet();
        try {
            return restoreBackupInternal(name);
        } finally {
            activeWriters.decrementAndGet();
        }
    }

    private boolean restoreBackupInternal(String name) {
        File backup = getBackupFile(name);
        if (backup == null || Files.isSymbolicLink(backup.toPath()))
            return false;

        File restoreDir = new File(backupDir, "restore_" + System.currentTimeMillis());
        Path restoreRoot = restoreDir.toPath().toAbsolutePath().normalize();

        try (java.util.zip.ZipFile zipFile = new java.util.zip.ZipFile(backup)) {
            long totalBytes = 0L;
            int entries = 0;
            var zipEntries = zipFile.entries();
            while (zipEntries.hasMoreElements()) {
                var entry = zipEntries.nextElement();
                if (++entries > 500_000) throw new IOException("Backup contains too many entries.");
                Path destinationPath = restoreRoot.resolve(entry.getName()).normalize();
                if (!destinationPath.startsWith(restoreRoot) || entry.getName().indexOf('\0') >= 0) {
                    throw new IOException("Invalid backup entry.");
                }
                if (entry.isDirectory()) {
                    Files.createDirectories(destinationPath);
                    continue;
                }
                if (Files.exists(destinationPath, LinkOption.NOFOLLOW_LINKS)) {
                    throw new IOException("Backup contains duplicate entries.");
                }
                Files.createDirectories(destinationPath.getParent());
                long entryBytes = 0L;
                try (InputStream input = zipFile.getInputStream(entry); OutputStream output = Files.newOutputStream(destinationPath)) {
                    byte[] buffer = new byte[16 * 1024];
                    int read;
                    while ((read = input.read(buffer)) != -1) {
                        entryBytes += read;
                        totalBytes += read;
                        if (entryBytes > 8L * 1024L * 1024L * 1024L || totalBytes > 64L * 1024L * 1024L * 1024L) {
                            throw new IOException("Backup expands beyond the restore limit.");
                        }
                        output.write(buffer, 0, read);
                    }
                }
            }
            return true;
        } catch (Exception e) {
            deleteRestoreDirectory(restoreRoot);
            return false;
        }
    }

    private void deleteRestoreDirectory(Path root) {
        if (!Files.exists(root, LinkOption.NOFOLLOW_LINKS)) return;
        try (var paths = Files.walk(root)) {
            paths.sorted(Comparator.reverseOrder()).forEach(path -> {
                try { Files.deleteIfExists(path); } catch (IOException ignored) { }
            });
        } catch (IOException ignored) { }
    }

    private String formatSize(long bytes) {
        if (bytes < 1024)
            return bytes + " B";
        if (bytes < 1024 * 1024)
            return String.format("%.1f KB", bytes / 1024.0);
        if (bytes < 1024 * 1024 * 1024)
            return String.format("%.1f MB", bytes / (1024.0 * 1024.0));
        return String.format("%.2f GB", bytes / (1024.0 * 1024.0 * 1024.0));
    }

    public record BackupInfo(String name, long timestamp, long size) {
        public String getFormattedSize() {
            if (size < 1024)
                return size + " B";
            if (size < 1024 * 1024)
                return String.format("%.1f KB", size / 1024.0);
            if (size < 1024 * 1024 * 1024)
                return String.format("%.1f MB", size / (1024.0 * 1024.0));
            return String.format("%.2f GB", size / (1024.0 * 1024.0 * 1024.0));
        }

        public String getFormattedDate() {
            return LocalDateTime.ofInstant(java.time.Instant.ofEpochMilli(timestamp), java.time.ZoneId.systemDefault())
                    .format(DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm"));
        }
    }

    public record BackupResult(boolean success, String fileName, long size, String error) {
    }
}
