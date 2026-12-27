package dash.offsite;

import dash.feature.FeatureHost;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.security.DigestInputStream;
import java.security.DigestOutputStream;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.locks.ReentrantLock;
import java.util.function.LongSupplier;
import java.util.regex.Pattern;

/**
 * The offsite engine (platform free): finds new backups, encrypts them client-side, uploads them to the configured target with
 * a retry queue, prunes old copies and verifies the offsite copy with an automatic restore test. All state lives in
 * {@link OffsiteStore}; credentials never leave it except into the target objects. One lock serialises uploads, pruning and
 * tests (they share the temp folder and the disk budget).
 */
public final class OffsiteService {
    public static final String ID = "offsite";
    private static final Pattern LOCAL_BACKUP = Pattern.compile("backup_[0-9A-Za-z_-]{1,60}\\.zip");
    private static final long MANUAL_TEST_GAP_MILLIS = 30_000L;
    private static final long TEST_RETRY_MILLIS = 6L * 3_600_000L;
    private static final int MANIFEST_LIMIT = 300;

    /** Creates the target for the current settings (tests plug in a fake). */
    public interface TargetFactory {
        OffsiteTarget create(OffsiteSettings settings, OffsiteStore store) throws IOException;
    }

    public record Result(boolean ok, String message) {
        static Result ok(String m) {
            return new Result(true, m);
        }

        static Result fail(String m) {
            return new Result(false, m);
        }
    }

    /** The installed service, for the console command and the MCP tools. */
    public static final class Holder {
        private static volatile OffsiteService current;

        private Holder() {
        }

        public static OffsiteService current() {
            return current;
        }

        public static void install(OffsiteService service) {
            current = service;
        }

        public static void uninstall(OffsiteService service) {
            if (current == service) {
                current = null;
            }
        }
    }

    private final FeatureHost host;
    private final OffsiteStore store;
    private final OffsiteCrypto.Params params;
    private final LongSupplier clock;
    private final TargetFactory factory;
    private final DriveAccount driveAccount;
    private final Path backupsDir;
    private final Path tmpDir;
    private final ReentrantLock work = new ReentrantLock();
    private final Object stateLock = new Object();
    private ExecutorService executor;
    private volatile String activity = "";
    private volatile long lastManualTestStart;
    private boolean loaded;
    private UploadQueue queue = new UploadQueue();
    private final Set<String> seen = new LinkedHashSet<>();
    private final List<Map<String, Object>> uploads = new ArrayList<>();
    private Map<String, Object> lastUpload;
    private Map<String, Object> lastPrune;
    private Map<String, Object> lastTest;
    private Map<String, Object> remoteInfo;
    private long nextTestAt;
    private boolean initialized;

    public OffsiteService(FeatureHost host, OffsiteCrypto.Params params, LongSupplier clock, TargetFactory factory) {
        this(host, params, clock, factory, new GoogleSignIn(GoogleSignIn.Hosts.GOOGLE, HttpSupport.client(), HttpSupport.REAL_SLEEP), true);
    }

    /** With another "Google" for the tests; there is deliberately no setting for it. {@code background}: ask Google in an own thread. */
    public OffsiteService(FeatureHost host, OffsiteCrypto.Params params, LongSupplier clock, TargetFactory factory, GoogleSignIn google, boolean background) {
        this.host = host;
        this.params = params;
        this.clock = clock;
        this.factory = factory;
        Path data = host.moduleDataDir(ID);
        this.store = new OffsiteStore(data);
        this.driveAccount = new DriveAccount(store, google, clock, background, (event, actor) -> audit(event, "", actor));
        this.backupsDir = host.dataDir().resolve("backups");
        this.tmpDir = data.resolve("offsite-tmp");
    }

    public OffsiteSettings settings() {
        return OffsiteSettings.read(host);
    }

    public OffsiteStore store() {
        return store;
    }

    // ------------------------------------------------------------------ Google sign-in

    DriveAccount driveAccount() {
        return driveAccount;
    }

    /** Asks Google for a code; empty fields use the stored client. */
    public Result googleConnect(String clientId, String clientSecret, boolean published, String actor) {
        if (!published) {
            return Result.fail("Confirm that the app is \"In production\". Otherwise Google ends the connection after 7 days.");
        }
        return driveAccount.begin(clientId, clientSecret, actor);
    }

    /** Asks Google now when the waiting time is over (the own thread does this; the tests call it). */
    public void googlePoll() {
        driveAccount.poll();
    }

    public Result googleCancel(String actor) {
        return driveAccount.cancel(actor);
    }

    /** Forgets the Google account. Offsite backups that use it are switched off, so that no upload fails afterwards. */
    public Result googleDisconnect(String actor) {
        OffsiteSettings s = settings();
        Result r = driveAccount.disconnect(actor);
        if (r.ok() && s.googleAccount()) {
            lastCheck = null;
            if (s.enabled()) {
                host.configSet(OffsiteSettings.PREFIX + "enabled", false);
                audit("OFFSITE_SETTINGS_SAVED", "target=drive enabled=false (disconnected)", actor);
            }
        }
        return r;
    }

    // ------------------------------------------------------------------ lifecycle

    /** Removes leftovers of a crash (temp files of an interrupted upload or test). */
    public void start() {
        deleteTree(tmpDir);
        synchronized (stateLock) {
            load();
        }
    }

    public synchronized void stop() {
        driveAccount.stop();
        if (executor != null) {
            executor.shutdownNow();
            executor = null;
        }
    }

    private synchronized ExecutorService executor() {
        if (executor == null) {
            executor = Executors.newSingleThreadExecutor(r -> {
                Thread t = new Thread(r, "Dash-Offsite-Worker");
                t.setDaemon(true);
                return t;
            });
        }
        return executor;
    }

    // ------------------------------------------------------------------ state persistence

    @SuppressWarnings("unchecked")
    private void load() {
        if (loaded) {
            return;
        }
        loaded = true;
        Map<String, Object> s = store.state();
        queue = UploadQueue.fromList(s.get("queue") instanceof List<?> l ? (List<Object>) l : null);
        if (s.get("seen") instanceof List<?> l) {
            for (Object o : l) {
                seen.add(String.valueOf(o));
            }
        }
        if (s.get("uploads") instanceof List<?> l) {
            for (Object o : l) {
                if (o instanceof Map<?, ?> m) {
                    uploads.add((Map<String, Object>) m);
                }
            }
        }
        lastUpload = s.get("lastUpload") instanceof Map<?, ?> m ? (Map<String, Object>) m : null;
        lastPrune = s.get("lastPrune") instanceof Map<?, ?> m ? (Map<String, Object>) m : null;
        lastTest = s.get("lastTest") instanceof Map<?, ?> m ? (Map<String, Object>) m : null;
        remoteInfo = s.get("remote") instanceof Map<?, ?> m ? (Map<String, Object>) m : null;
        nextTestAt = s.get("nextTestAt") instanceof Number n ? n.longValue() : 0L;
        initialized = Boolean.TRUE.equals(s.get("initialized"));
    }

    private void persist() {
        Map<String, Object> s = new LinkedHashMap<>();
        s.put("queue", queue.toList());
        s.put("seen", new ArrayList<>(seen));
        s.put("uploads", new ArrayList<>(uploads));
        if (lastUpload != null) {
            s.put("lastUpload", lastUpload);
        }
        if (lastPrune != null) {
            s.put("lastPrune", lastPrune);
        }
        if (lastTest != null) {
            s.put("lastTest", lastTest);
        }
        if (remoteInfo != null) {
            s.put("remote", remoteInfo);
        }
        s.put("nextTestAt", nextTestAt);
        s.put("initialized", initialized);
        store.saveState(s);
    }

    // ------------------------------------------------------------------ configuration checks

    /** Why the feature cannot run with the current settings, or null. */
    public String configProblem(OffsiteSettings s) {
        String place = targetProblem(s);
        if (place != null) {
            return place;
        }
        if (!store.hasSecret(OffsiteStore.PASSPHRASE) || store.secret(OffsiteStore.PASSPHRASE) == null) {
            return "Set the offsite passphrase first.";
        }
        if (!s.confirmedStored()) {
            return "Confirm that you stored the passphrase elsewhere.";
        }
        return null;
    }

    /** Why the chosen place is not usable yet (only the settings are looked at, nothing is contacted), or null. */
    String targetProblem(OffsiteSettings s) {
        switch (s.target()) {
            case OffsiteSettings.TARGET_FOLDER -> {
                String p = folderProblem(s.folderPath());
                if (p != null) {
                    return p;
                }
            }
            case OffsiteSettings.TARGET_S3 -> {
                String secret = store.secret(OffsiteStore.S3_SECRET);
                String p = S3Target.configProblem(s3Config(s, secret == null ? "" : secret));
                if (p != null) {
                    return secret == null ? "Enter the secret key." : p;
                }
            }
            case OffsiteSettings.TARGET_DRIVE -> {
                if (s.googleAccount()) {
                    return !driveAccount.connected() ? "Connect Google Drive first." : driveAccount.lost() ? "Google has ended the connection. Connect Google Drive again." : null;
                }
                String p = DriveTarget.folderProblem(s.driveFolderId());
                if (p != null) {
                    return p;
                }
                String key = store.secret(OffsiteStore.DRIVE_KEY);
                if (key == null) {
                    return "Paste the service account key file.";
                }
            }
            default -> {
                return "Choose where the backups go.";
            }
        }
        return null;
    }

    /** Result of the last target check since the start of the server; forgotten when the target changes. Page only, not part of {@link #status()}. */
    record Check(boolean ok, String message, long time) {
    }

    private volatile Check lastCheck;

    Check lastCheck() {
        return lastCheck;
    }

    /** Address of the stored service account, "" without a usable key. An identifier for the main admin, not a secret. */
    String driveEmail() {
        String json = store.secret(OffsiteStore.DRIVE_KEY);
        if (json == null) {
            return "";
        }
        try {
            return DriveJwt.parse(json).clientEmail();
        } catch (IllegalArgumentException ex) {
            return "";
        }
    }

    /** Size of the newest local backup, 0 without one (the guide estimates the space from it). */
    long newestBackupBytes() {
        List<Path> local = localBackups();
        try {
            return local.isEmpty() ? 0L : Files.size(local.get(0));
        } catch (IOException ex) {
            return 0L;
        }
    }

    String folderProblem(String path) {
        if (path == null || path.isBlank()) {
            return "Enter the folder path.";
        }
        if (path.length() > 400 || path.indexOf('\0') >= 0 || path.contains("..")) {
            return "The folder path is not valid.";
        }
        Path p;
        try {
            p = Path.of(path.trim());
        } catch (RuntimeException ex) {
            return "The folder path is not valid.";
        }
        if (!p.isAbsolute()) {
            return "Use an absolute folder path.";
        }
        Path normalized = p.toAbsolutePath().normalize();
        Path data = host.dataDir().toAbsolutePath().normalize();
        if (normalized.startsWith(data)) {
            return "The folder must be outside the panel's own data folder.";
        }
        return null;
    }

    private S3Target.Config s3Config(OffsiteSettings s, String secret) {
        return new S3Target.Config(s.s3Endpoint(), s.s3Region(), s.s3Bucket(), s.s3Prefix(), s.s3AccessKey(), secret, s.s3PathStyle(),
                s.partSizeKb() > 0 ? s.partSizeKb() * 1024L : 0);
    }

    OffsiteTarget target(OffsiteSettings s) throws IOException {
        return factory != null ? factory.create(s, store) : new DefaultFactory().create(s, store);
    }

    /** Builds the real targets. */
    public final class DefaultFactory implements TargetFactory {
        @Override
        public OffsiteTarget create(OffsiteSettings s, OffsiteStore st) throws IOException {
            switch (s.target()) {
                case OffsiteSettings.TARGET_FOLDER -> {
                    String problem = folderProblem(s.folderPath());
                    if (problem != null) {
                        throw new OffsiteTarget.TargetException(problem, false);
                    }
                    return new FolderTarget(Path.of(s.folderPath().trim()));
                }
                case OffsiteSettings.TARGET_S3 -> {
                    String secret = st.secret(OffsiteStore.S3_SECRET);
                    if (secret == null) {
                        throw new OffsiteTarget.TargetException("The S3 secret key is not set.", false);
                    }
                    S3Target.Config c = s3Config(s, secret);
                    String problem = S3Target.configProblem(c);
                    if (problem != null) {
                        throw new OffsiteTarget.TargetException(problem, false);
                    }
                    return new S3Target(c);
                }
                case OffsiteSettings.TARGET_DRIVE -> {
                    if (s.googleAccount()) {
                        return new DriveTarget(driveAccount, s.driveChunkKb() * 1024L, HttpSupport.client(), HttpSupport.REAL_SLEEP);
                    }
                    String json = st.secret(OffsiteStore.DRIVE_KEY);
                    if (json == null) {
                        throw new OffsiteTarget.TargetException("The Drive key is not set.", false);
                    }
                    DriveJwt.ServiceAccount account;
                    try {
                        account = DriveJwt.parse(json);
                    } catch (IllegalArgumentException ex) {
                        throw new OffsiteTarget.TargetException(ex.getMessage(), false);
                    }
                    String problem = DriveTarget.folderProblem(s.driveFolderId());
                    if (problem != null) {
                        throw new OffsiteTarget.TargetException(problem, false);
                    }
                    boolean override = HttpSupport.loopbackHttp(s.driveApiBase()) && HttpSupport.loopbackHttp(s.driveTokenUrl());
                    return new DriveTarget(new DriveTarget.Config(account, s.driveFolderId().trim(),
                            override ? s.driveApiBase().replaceAll("/+$", "") : DriveTarget.DEFAULT_API,
                            override ? s.driveTokenUrl() : DriveJwt.DEFAULT_TOKEN_URL, s.driveChunkKb() * 1024L));
                }
                default -> throw new OffsiteTarget.TargetException("Choose where the backups go.", false);
            }
        }
    }

    // ------------------------------------------------------------------ the periodic tick

    /** Called by the module's job about every 20 seconds. Never throws. */
    public void tick() {
        OffsiteSettings s = settings();
        if (!s.enabled() || !work.tryLock()) {
            return;
        }
        try {
            synchronized (stateLock) {
                load();
            }
            if (configProblem(s) != null) {
                return;
            }
            discover(s);
            for (int i = 0; i < 5; i++) {
                UploadQueue.Item item;
                synchronized (stateLock) {
                    item = queue.due(clock.getAsLong()).orElse(null);
                }
                if (item == null) {
                    break;
                }
                upload(item, s, "offsite");
            }
            maybeScheduledTest(s);
        } catch (RuntimeException ex) {
            host.warn("Offsite backups: the periodic check failed", ex);
        } finally {
            work.unlock();
        }
    }

    /** Local backups, newest first. */
    List<Path> localBackups() {
        List<Path> out = new ArrayList<>();
        if (!Files.isDirectory(backupsDir)) {
            return out;
        }
        try (var stream = Files.list(backupsDir)) {
            for (Path p : stream.toList()) {
                if (LOCAL_BACKUP.matcher(p.getFileName().toString()).matches() && Files.isRegularFile(p, LinkOption.NOFOLLOW_LINKS)) {
                    out.add(p);
                }
            }
        } catch (IOException ex) {
            return out;
        }
        out.sort(Comparator.comparingLong((Path p) -> {
            try {
                return Files.getLastModifiedTime(p).toMillis();
            } catch (IOException e) {
                return 0L;
            }
        }).reversed().thenComparing(p -> p.getFileName().toString(), Comparator.reverseOrder()));
        return out;
    }

    private void discover(OffsiteSettings s) {
        List<Path> local = localBackups();
        long now = clock.getAsLong();
        synchronized (stateLock) {
            Set<String> names = new LinkedHashSet<>();
            for (Path p : local) {
                names.add(p.getFileName().toString());
            }
            seen.retainAll(names);
            if (!initialized) {
                initialized = true;
                seen.addAll(names);
                if (!local.isEmpty() && !uploaded(local.get(0).getFileName().toString())) {
                    queue.add(local.get(0).getFileName().toString(), now);
                }
            } else if (OffsiteSettings.MODE_AFTER.equals(s.mode())) {
                for (String name : names) {
                    if (seen.add(name) && !uploaded(name)) {
                        queue.add(name, now);
                    }
                }
            } else {
                seen.addAll(names);
                long lastOk = lastUpload != null && Boolean.TRUE.equals(lastUpload.get("ok")) && lastUpload.get("time") instanceof Number n ? n.longValue() : 0L;
                if (!local.isEmpty() && queue.size() == 0 && now - lastOk >= s.intervalHours() * 3_600_000L && !uploaded(local.get(0).getFileName().toString())) {
                    queue.add(local.get(0).getFileName().toString(), now);
                }
            }
            persist();
        }
    }

    private boolean uploaded(String backup) {
        for (Map<String, Object> u : uploads) {
            if (backup.equals(u.get("backup"))) {
                return true;
            }
        }
        return false;
    }

    // ------------------------------------------------------------------ upload

    private void audit(String action, String detail, String actor) {
        host.audit(action, detail, actor == null ? "" : actor);
    }

    private OffsiteTarget.TargetException disk(long needed) {
        return new OffsiteTarget.TargetException("Not enough free disk space for the encrypted copy (" + needed / (1 << 20) + " MiB needed).", true);
    }

    /** Encrypts and uploads one queued backup. The caller holds {@link #work}. */
    private Result upload(UploadQueue.Item item, OffsiteSettings s, String actor) {
        String name = item.backup();
        Path backupsRoot = backupsDir.toAbsolutePath().normalize();
        Path source = backupsRoot.resolve(name).normalize();
        long started = clock.getAsLong();
        activity = "Uploading " + name;
        Path part = tmpDir.resolve(name + ".dbe.part");
        try {
            if (!LOCAL_BACKUP.matcher(name).matches() || !source.startsWith(backupsRoot)
                    || !Files.isRegularFile(source, LinkOption.NOFOLLOW_LINKS)) {
                synchronized (stateLock) {
                    queue.remove(name);
                    lastUpload = new LinkedHashMap<>();
                    lastUpload.put("ok", false);
                    lastUpload.put("time", clock.getAsLong());
                    lastUpload.put("backup", name);
                    lastUpload.put("message", "The local backup " + name + " does not exist any more.");
                    persist();
                }
                audit("OFFSITE_UPLOAD_FAILED", "backup=" + name + " error=\"local backup missing\"", actor);
                return Result.fail("The local backup " + name + " does not exist any more.");
            }
            String pass = store.secret(OffsiteStore.PASSPHRASE);
            if (pass == null) {
                return failUpload(item, "The offsite passphrase is not available.", true, actor, s);
            }
            char[] chars = pass.toCharArray();
            OffsiteTarget target = target(s);
            long size = Files.size(source);
            Files.createDirectories(tmpDir);
            if (Files.getFileStore(tmpDir).getUsableSpace() < size + size / 50 + (64L << 20)) {
                throw disk(size);
            }
            MessageDigest plainSha = MessageDigest.getInstance("SHA-256");
            MessageDigest encSha = MessageDigest.getInstance("SHA-256");
            long encrypted;
            try (InputStream in = new DigestInputStream(Files.newInputStream(source), plainSha);
                    OutputStream out = new DigestOutputStream(Files.newOutputStream(part), encSha)) {
                OffsiteCrypto.encrypt(in, out, chars, params);
            } finally {
                java.util.Arrays.fill(chars, '\0');
            }
            encrypted = Files.size(part);
            String remote = name + ".dbe";
            target.put(remote, part, Throttle.ofKbps(s.bandwidthKbps()));
            long remoteSize = -1;
            for (OffsiteTarget.Obj o : target.list()) {
                if (o.name().equals(remote)) {
                    remoteSize = o.size();
                }
            }
            if (remoteSize != encrypted) {
                throw new OffsiteTarget.TargetException("The upload could not be confirmed (the storage reports "
                        + (remoteSize < 0 ? "no such object" : remoteSize + " bytes instead of " + encrypted) + ").", true);
            }
            long finished = clock.getAsLong();
            Map<String, Object> entry = new LinkedHashMap<>();
            entry.put("backup", name);
            entry.put("remote", remote);
            entry.put("size", encrypted);
            entry.put("plainSize", size);
            entry.put("encSha256", SigV4.hex(encSha.digest()));
            entry.put("plainSha256", SigV4.hex(plainSha.digest()));
            entry.put("time", finished);
            entry.put("fingerprint", store.meta("fingerprint"));
            synchronized (stateLock) {
                uploads.removeIf(u -> name.equals(u.get("backup")));
                uploads.add(entry);
                while (uploads.size() > MANIFEST_LIMIT) {
                    uploads.remove(0);
                }
                queue.success(name);
                lastUpload = new LinkedHashMap<>();
                lastUpload.put("ok", true);
                lastUpload.put("time", finished);
                lastUpload.put("backup", name);
                lastUpload.put("bytes", encrypted);
                lastUpload.put("durationMs", finished - started);
                lastUpload.put("message", "Uploaded " + name + " (" + encrypted + " bytes, encrypted)");
                persist();
            }
            audit("OFFSITE_UPLOAD_OK", "backup=" + name + " bytes=" + encrypted + " target=" + target.describe(), actor);
            prune(s, target, actor);
            return Result.ok("Uploaded " + name + " (" + encrypted + " bytes, encrypted).");
        } catch (OffsiteTarget.TargetException ex) {
            return failUpload(item, ex.getMessage(), !ex.retryable(), actor, s);
        } catch (IOException | java.security.GeneralSecurityException | RuntimeException ex) {
            return failUpload(item, "Upload failed: " + HttpSupport.clean(ex.getMessage()), false, actor, s);
        } finally {
            activity = "";
            try {
                Files.deleteIfExists(part);
            } catch (IOException ignored) {
                // removed at the next start
            }
        }
    }

    private Result failUpload(UploadQueue.Item item, String message, boolean permanent, String actor, OffsiteSettings s) {
        long now = clock.getAsLong();
        UploadQueue.Item updated;
        synchronized (stateLock) {
            updated = queue.failure(item.backup(), message, now, permanent);
            lastUpload = new LinkedHashMap<>();
            lastUpload.put("ok", false);
            lastUpload.put("time", now);
            lastUpload.put("backup", item.backup());
            lastUpload.put("message", message);
            persist();
        }
        audit("OFFSITE_UPLOAD_FAILED", "backup=" + item.backup() + " attempt=" + (updated == null ? 1 : updated.attempts()) + " permanent=" + permanent
                + " error=\"" + RestoreCheck.clip(message) + "\"", actor);
        boolean first = updated != null && updated.attempts() == 1;
        boolean gaveUp = updated != null && updated.gaveUp();
        if (s.notifyOnFailure() && (first || gaveUp)) {
            host.notifyStaff("Offsite backup upload failed", "Backup " + item.backup() + ": " + RestoreCheck.clip(message)
                    + (gaveUp ? " Automatic retries stopped; use \"Upload now\" after fixing the cause." : " Another try is scheduled."), FeatureHost.Severity.WARNING);
        }
        return Result.fail(message);
    }

    // ------------------------------------------------------------------ retention

    private void prune(OffsiteSettings s, OffsiteTarget target, String actor) {
        if (s.keepLast() <= 0 && s.keepDays() <= 0) {
            return;
        }
        try {
            List<OffsiteTarget.Obj> all = target.list();
            List<OffsiteTarget.Obj> victims = Retention.select(all, clock.getAsLong(), s.keepLast(), s.keepDays());
            int removed = 0;
            for (OffsiteTarget.Obj v : victims) {
                target.delete(v.name());
                removed++;
                synchronized (stateLock) {
                    uploads.removeIf(u -> v.name().equals(u.get("remote")));
                }
            }
            synchronized (stateLock) {
                lastPrune = new LinkedHashMap<>();
                lastPrune.put("time", clock.getAsLong());
                lastPrune.put("removed", (long) removed);
                lastPrune.put("kept", (long) (all.size() - removed));
                remoteInfo = remoteSummary(all.size() - removed, all, victims);
                persist();
            }
            if (removed > 0) {
                audit("OFFSITE_PRUNE", "removed=" + removed + " kept=" + (all.size() - removed), actor);
            }
        } catch (IOException | RuntimeException ex) {
            audit("OFFSITE_PRUNE_FAILED", "error=\"" + RestoreCheck.clip(ex.getMessage()) + "\"", actor);
        }
    }

    private Map<String, Object> remoteSummary(int count, List<OffsiteTarget.Obj> all, List<OffsiteTarget.Obj> removed) {
        long bytes = 0;
        for (OffsiteTarget.Obj o : all) {
            if (!removed.contains(o)) {
                bytes += Math.max(0, o.size());
            }
        }
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("count", (long) count);
        m.put("bytes", bytes);
        m.put("time", clock.getAsLong());
        return m;
    }

    // ------------------------------------------------------------------ restore test

    private void maybeScheduledTest(OffsiteSettings s) {
        if (!s.testEnabled()) {
            return;
        }
        long now = clock.getAsLong();
        synchronized (stateLock) {
            if (nextTestAt > now || uploads.isEmpty()) {
                return;
            }
        }
        runRestoreTest(s, "schedule", "offsite");
    }

    /** One restore test run (the caller holds {@link #work}). Never touches the live server. */
    private Map<String, Object> runRestoreTest(OffsiteSettings s, String trigger, String actor) {
        long started = clock.getAsLong();
        activity = "Running the restore test";
        List<RestoreCheck.Step> steps = new ArrayList<>();
        Path work1 = tmpDir.resolve("restore-test-" + started + "-" + Long.toHexString(System.nanoTime()));
        String object = "";
        boolean skipped = false;
        boolean pass = false;
        try {
            Files.createDirectories(work1);
            String problem = configProblem(s);
            if (problem != null) {
                steps.add(new RestoreCheck.Step("Settings", false, problem));
                return finishTest(s, trigger, actor, started, object, steps, false, false, work1);
            }
            OffsiteTarget target = target(s);
            long limit = s.testDiskLimitMb() << 20;
            List<OffsiteTarget.Obj> objects;
            try {
                objects = target.list();
            } catch (IOException ex) {
                steps.add(new RestoreCheck.Step("Find the newest offsite backup", false, "The storage cannot be listed: " + RestoreCheck.clip(ex.getMessage())));
                return finishTest(s, trigger, actor, started, object, steps, false, false, work1);
            }
            String fp = store.meta("fingerprint");
            objects.sort(Comparator.comparingLong(OffsiteTarget.Obj::modified).reversed().thenComparing(OffsiteTarget.Obj::name, Comparator.reverseOrder()));
            OffsiteTarget.Obj chosen = null;
            int otherKey = 0;
            for (OffsiteTarget.Obj o : objects) {
                Map<String, Object> m = manifestFor(o.name());
                if (m != null && m.get("fingerprint") instanceof String f && !f.isEmpty() && !fp.isEmpty() && !f.equals(fp)) {
                    otherKey++;
                    continue;
                }
                chosen = o;
                break;
            }
            if (chosen == null) {
                skipped = true;
                steps.add(new RestoreCheck.Step("Find the newest offsite backup", false, objects.isEmpty() ? "There is no offsite backup yet."
                        : "All " + otherKey + " offsite backup(s) were encrypted with a different passphrase."));
                return finishTest(s, trigger, actor, started, object, steps, false, objects.isEmpty(), work1);
            }
            object = chosen.name();
            steps.add(new RestoreCheck.Step("Find the newest offsite backup", true, object + ", " + chosen.size() + " bytes"));
            long half = limit / 2;
            if (chosen.size() > half) {
                steps.add(new RestoreCheck.Step("Disk limit", false, "The backup needs about " + (chosen.size() * 2 >> 20) + " MiB of temporary space, the limit is "
                        + (limit >> 20) + " MiB. Raise the limit or test a smaller backup."));
                return finishTest(s, trigger, actor, started, object, steps, false, false, work1);
            }
            if (Files.getFileStore(work1).getUsableSpace() < chosen.size() * 2 + (128L << 20)) {
                steps.add(new RestoreCheck.Step("Disk limit", false, "Not enough free disk space for the test."));
                return finishTest(s, trigger, actor, started, object, steps, false, false, work1);
            }
            Path enc = work1.resolve("download.dbe");
            Path zip = work1.resolve("backup.zip");
            try {
                target.get(chosen.name(), enc, half, Throttle.ofKbps(s.bandwidthKbps()));
            } catch (IOException ex) {
                steps.add(new RestoreCheck.Step("Download", false, RestoreCheck.clip(ex.getMessage())));
                return finishTest(s, trigger, actor, started, object, steps, false, false, work1);
            }
            long got = Files.size(enc);
            steps.add(new RestoreCheck.Step("Download", got == chosen.size(), got + " bytes" + (got == chosen.size() ? "" : " (expected " + chosen.size() + ")")));
            if (got != chosen.size()) {
                return finishTest(s, trigger, actor, started, object, steps, false, false, work1);
            }
            Map<String, Object> manifest = manifestFor(chosen.name());
            String encSha = sha256File(enc);
            if (manifest != null && manifest.get("encSha256") instanceof String expected) {
                boolean same = expected.equals(encSha);
                steps.add(new RestoreCheck.Step("Checksum", same, same ? "SHA-256 matches the value recorded at upload" : "SHA-256 differs from the value recorded at upload: the offsite copy was changed or damaged"));
                if (!same) {
                    return finishTest(s, trigger, actor, started, object, steps, false, false, work1);
                }
            } else {
                steps.add(new RestoreCheck.Step("Checksum", true, "No upload record for this object; the encryption seals every chunk, so the next step is the integrity check"));
            }
            String passText = store.secret(OffsiteStore.PASSPHRASE);
            char[] chars = passText == null ? new char[0] : passText.toCharArray();
            MessageDigest plainSha = MessageDigest.getInstance("SHA-256");
            try (InputStream in = Files.newInputStream(enc); OutputStream out = new DigestOutputStream(Files.newOutputStream(zip), plainSha)) {
                OffsiteCrypto.decrypt(in, out, chars);
            } catch (IOException ex) {
                steps.add(new RestoreCheck.Step("Decrypt and authenticate", false, RestoreCheck.clip(ex.getMessage())));
                return finishTest(s, trigger, actor, started, object, steps, false, false, work1);
            } finally {
                java.util.Arrays.fill(chars, '\0');
            }
            Files.deleteIfExists(enc);
            String plainHex = SigV4.hex(plainSha.digest());
            boolean plainOk = manifest == null || !(manifest.get("plainSha256") instanceof String e) || e.equals(plainHex);
            steps.add(new RestoreCheck.Step("Decrypt and authenticate", plainOk, plainOk ? "Every chunk authenticated, " + Files.size(zip) + " bytes of archive" + (manifest != null ? ", checksum matches the original backup" : "")
                    : "The decrypted archive differs from the backup that was uploaded"));
            if (!plainOk) {
                return finishTest(s, trigger, actor, started, object, steps, false, false, work1);
            }
            RestoreCheck.Report report = RestoreCheck.run(zip, work1.resolve("unpacked"));
            steps.addAll(report.steps());
            pass = report.pass();
            return finishTest(s, trigger, actor, started, object, steps, pass, false, work1);
        } catch (IOException | java.security.GeneralSecurityException | RuntimeException ex) {
            steps.add(new RestoreCheck.Step("Restore test", false, "Unexpected problem: " + RestoreCheck.clip(ex.getMessage())));
            return finishTest(s, trigger, actor, started, object, steps, false, skipped, work1);
        } finally {
            activity = "";
        }
    }

    private Map<String, Object> finishTest(OffsiteSettings s, String trigger, String actor, long started, String object,
            List<RestoreCheck.Step> steps, boolean pass, boolean skipped, Path work1) {
        boolean cleaned = deleteTree(work1);
        steps.add(new RestoreCheck.Step("Clean up", cleaned, cleaned ? "Temporary files removed" : "Temporary files could not all be removed; they are deleted at the next start"));
        long now = clock.getAsLong();
        List<Object> stepList = new ArrayList<>();
        for (RestoreCheck.Step st : steps) {
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("name", st.name());
            m.put("ok", st.ok());
            m.put("detail", st.detail());
            stepList.add(m);
        }
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("time", now);
        result.put("durationMs", now - started);
        result.put("pass", pass && cleaned);
        result.put("skipped", skipped);
        result.put("trigger", trigger);
        result.put("object", object);
        result.put("steps", stepList);
        synchronized (stateLock) {
            lastTest = result;
            nextTestAt = now + ((pass || skipped) && !skipped ? s.testIntervalDays() * 86_400_000L : skipped ? TEST_RETRY_MILLIS : TEST_RETRY_MILLIS);
            persist();
        }
        String failed = steps.stream().filter(x -> !x.ok()).map(x -> x.name() + ": " + x.detail()).findFirst().orElse("");
        if (skipped) {
            audit("OFFSITE_RESTORE_TEST_SKIPPED", "trigger=" + trigger + " reason=\"" + RestoreCheck.clip(failed) + "\"", actor);
        } else if (pass && cleaned) {
            audit("OFFSITE_RESTORE_TEST_OK", "trigger=" + trigger + " object=" + object + " durationMs=" + (now - started), actor);
        } else {
            audit("OFFSITE_RESTORE_TEST_FAILED", "trigger=" + trigger + " object=" + object + " failed=\"" + RestoreCheck.clip(failed) + "\"", actor);
            if (s.notifyOnFailure()) {
                host.notifyStaff("Offsite restore test FAILED", "The offsite backup " + (object.isEmpty() ? "" : object + " ") + "could not be restored: "
                        + RestoreCheck.clip(failed) + " Your offsite copy may be unusable; check it now.", FeatureHost.Severity.CRITICAL);
            }
        }
        return result;
    }

    private Map<String, Object> manifestFor(String remote) {
        synchronized (stateLock) {
            for (Map<String, Object> u : uploads) {
                if (remote.equals(u.get("remote"))) {
                    return u;
                }
            }
        }
        return null;
    }

    private static String sha256File(Path file) throws IOException, java.security.GeneralSecurityException {
        MessageDigest sha = MessageDigest.getInstance("SHA-256");
        try (InputStream in = new DigestInputStream(Files.newInputStream(file), sha)) {
            in.transferTo(OutputStream.nullOutputStream());
        }
        return SigV4.hex(sha.digest());
    }

    static boolean deleteTree(Path root) {
        if (!Files.exists(root, LinkOption.NOFOLLOW_LINKS)) {
            return true;
        }
        boolean[] ok = {true};
        try (var walk = Files.walk(root)) {
            walk.sorted(Comparator.reverseOrder()).forEach(p -> {
                try {
                    Files.deleteIfExists(p);
                } catch (IOException ex) {
                    ok[0] = false;
                }
            });
        } catch (IOException ex) {
            return false;
        }
        return ok[0];
    }

    // ------------------------------------------------------------------ operations for the page, the console and MCP

    /** Uploads the newest local backup now, synchronously. */
    public Result uploadNowSync(String actor) {
        OffsiteSettings s = settings();
        String problem = configProblem(s);
        if (problem != null) {
            return Result.fail(problem);
        }
        List<Path> local = localBackups();
        if (local.isEmpty()) {
            return Result.fail("There is no local backup to upload. Create a backup first.");
        }
        String name = local.get(0).getFileName().toString();
        work.lock();
        try {
            synchronized (stateLock) {
                load();
                queue.requeue(name, clock.getAsLong());
                seen.add(name);
                persist();
            }
            UploadQueue.Item item;
            synchronized (stateLock) {
                item = queue.items().stream().filter(i -> i.backup().equals(name)).findFirst().orElse(null);
            }
            return item == null ? Result.fail("Nothing to upload.") : upload(item, s, actor);
        } finally {
            work.unlock();
        }
    }

    /** Runs the restore test now, synchronously (the caller decides the thread). */
    public Map<String, Object> testNowSync(String actor) {
        OffsiteSettings s = settings();
        work.lock();
        try {
            synchronized (stateLock) {
                load();
            }
            return runRestoreTest(s, "manual", actor);
        } finally {
            work.unlock();
        }
    }

    public boolean busy() {
        return work.isLocked();
    }

    /** Starts "Upload now" in the background. */
    public Result uploadNow(String actor) {
        String problem = configProblem(settings());
        if (problem != null) {
            return Result.fail(problem);
        }
        if (work.isLocked()) {
            return Result.fail("Offsite work is already running. Try again in a moment.");
        }
        if (localBackups().isEmpty()) {
            return Result.fail("There is no local backup to upload. Create a backup first.");
        }
        executor().submit(() -> {
            try {
                uploadNowSync(actor);
            } catch (RuntimeException ex) {
                host.warn("Offsite backups: manual upload failed", ex);
            }
        });
        return Result.ok("The upload of the newest backup started. The result appears on this page.");
    }

    /** Starts the restore test in the background; at most one every 30 seconds. */
    public Result testNow(String actor) {
        long now = System.currentTimeMillis();
        if (now - lastManualTestStart < MANUAL_TEST_GAP_MILLIS) {
            return Result.fail("A restore test was started a moment ago. Wait half a minute.");
        }
        if (work.isLocked()) {
            return Result.fail("Offsite work is already running. Try again in a moment.");
        }
        lastManualTestStart = now;
        executor().submit(() -> {
            try {
                testNowSync(actor);
            } catch (RuntimeException ex) {
                host.warn("Offsite backups: manual restore test failed", ex);
            }
        });
        return Result.ok("The restore test started. It downloads the newest offsite backup, decrypts and checks it; the result appears on this page.");
    }

    /** Writes, reads back and deletes a tiny object on the configured target. */
    public Result checkTarget(String actor) {
        OffsiteSettings s = settings();
        try {
            OffsiteTarget t = target(s);
            t.selfTest();
            audit("OFFSITE_TARGET_CHECKED", "ok=true target=" + t.describe(), actor);
            Result r = Result.ok("The target works: a test object was written, read back and deleted (" + t.describe() + ").");
            lastCheck = new Check(true, r.message(), clock.getAsLong());
            return r;
        } catch (IOException | RuntimeException ex) {
            audit("OFFSITE_TARGET_CHECKED", "ok=false error=\"" + RestoreCheck.clip(ex.getMessage()) + "\"", actor);
            Result r = Result.fail("The target check failed: " + RestoreCheck.clip(ex.getMessage()));
            lastCheck = new Check(false, r.message(), clock.getAsLong());
            return r;
        }
    }

    // ------------------------------------------------------------------ settings and passphrase

    public Result savePassphrase(String pass, String confirm, boolean storedElsewhere, boolean replace, String actor) {
        if (pass == null || pass.length() < 12 || pass.length() > 256 || pass.indexOf('\0') >= 0) {
            return Result.fail("The passphrase must be 12 to 256 characters long. A sentence of several words is a good choice.");
        }
        if (!pass.equals(confirm)) {
            return Result.fail("The two passphrases are not the same.");
        }
        if (!storedElsewhere) {
            return Result.fail("Confirm that you stored the passphrase somewhere safe outside this server. Without it the offsite backups cannot be opened.");
        }
        String oldFingerprint = store.meta("fingerprint");
        try {
            byte[] salt = store.installSalt();
            String fp = OffsiteCrypto.fingerprint(pass.toCharArray(), salt, params.iterations());
            boolean changed = store.hasSecret(OffsiteStore.PASSPHRASE) && !fp.equals(oldFingerprint);
            if (changed && !replace) {
                return Result.fail("A passphrase is already set. Changing it means older offsite backups can only be opened with the old passphrase. Tick the box to replace it.");
            }
            store.putSecret(OffsiteStore.PASSPHRASE, pass);
            store.putMeta("fingerprint", fp);
            host.configSet(OffsiteSettings.PREFIX + "passphrase-confirmed", true);
            audit("OFFSITE_PASSPHRASE_SET", "fingerprint=" + fp + (changed ? " replaced=true old_fingerprint=" + oldFingerprint : ""), actor);
            return Result.ok("The passphrase is saved. Its fingerprint is " + fp + ".");
        } catch (IOException | RuntimeException ex) {
            return Result.fail("The passphrase could not be saved: " + RestoreCheck.clip(ex.getMessage()));
        }
    }

    private static final Pattern HOST_LABEL = Pattern.compile("[A-Za-z0-9._:/-]{0,200}");

    private static boolean samePlace(OffsiteSettings a, OffsiteSettings b) {
        return a.target().equals(b.target()) && a.folderPath().equals(b.folderPath()) && a.s3Endpoint().equals(b.s3Endpoint()) && a.s3Region().equals(b.s3Region())
                && a.s3Bucket().equals(b.s3Bucket()) && a.s3Prefix().equals(b.s3Prefix()) && a.s3AccessKey().equals(b.s3AccessKey())
                && a.s3PathStyle() == b.s3PathStyle() && a.driveWay().equals(b.driveWay()) && a.driveFolderId().equals(b.driveFolderId());
    }

    /** Saves the settings form. Empty secret fields keep the stored values. */
    public Result saveSettings(Map<String, String> f, String actor) {
        String target = field(f, "target").toLowerCase(Locale.ROOT);
        if (!target.equals(OffsiteSettings.TARGET_FOLDER) && !target.equals(OffsiteSettings.TARGET_S3) && !target.equals(OffsiteSettings.TARGET_DRIVE)) {
            return Result.fail("Choose where the backups go.");
        }
        Long interval = number(f, "interval_hours", 1, 168);
        Long keepLast = number(f, "keep_last", 0, 365);
        Long keepDays = number(f, "keep_days", 0, 3650);
        Long bandwidth = number(f, "bandwidth_kbps", 0, 1_000_000);
        Long testDays = number(f, "test_interval_days", 1, 90);
        Long testLimit = number(f, "test_disk_limit_mb", 64, 1_048_576);
        if (interval == null || keepLast == null || keepDays == null || bandwidth == null || testDays == null || testLimit == null) {
            return Result.fail("A number is outside its allowed range (hours 1-168, keep last 0-365, keep days 0-3650, bandwidth 0-1000000 KB/s, test every 1-90 days, disk limit 64-1048576 MB).");
        }
        OffsiteSettings before = settings();
        String driveFolder = DriveTarget.folderId(field(f, "drive_folder_id"));
        // a form without the way (older pages, scripts) means the service account when it brings its folder or key
        String givenWay = field(f, "drive_way");
        String way = givenWay.equals(OffsiteSettings.WAY_GOOGLE) || givenWay.equals(OffsiteSettings.WAY_SERVICE) ? givenWay
                : !field(f, "drive_folder_id").isEmpty() || !field(f, "drive_key").isEmpty() ? OffsiteSettings.WAY_SERVICE : before.driveWay();
        String accessKey = field(f, "s3_access_key").isEmpty() ? settings().s3AccessKey() : field(f, "s3_access_key");
        String mode = field(f, "mode").equals(OffsiteSettings.MODE_INTERVAL) ? OffsiteSettings.MODE_INTERVAL : OffsiteSettings.MODE_AFTER;
        try {
            switch (target) {
                case OffsiteSettings.TARGET_FOLDER -> {
                    String p = folderProblem(field(f, "folder_path"));
                    if (p != null) {
                        return Result.fail(p);
                    }
                }
                case OffsiteSettings.TARGET_S3 -> {
                    String newSecret = field(f, "s3_secret");
                    String secret = newSecret.isEmpty() ? store.secret(OffsiteStore.S3_SECRET) : newSecret;
                    OffsiteSettings cur = settings();
                    S3Target.Config c = new S3Target.Config(field(f, "s3_endpoint"), field(f, "s3_region"), field(f, "s3_bucket"), field(f, "s3_prefix"),
                            accessKey, secret == null ? "" : secret, "1".equals(f.get("s3_path_style")), cur.partSizeKb() * 1024L);
                    String p = S3Target.configProblem(c);
                    if (p != null) {
                        return Result.fail(p);
                    }
                    if (!newSecret.isEmpty()) {
                        store.putSecret(OffsiteStore.S3_SECRET, newSecret);
                    }
                }
                case OffsiteSettings.TARGET_DRIVE -> {
                    if (way.equals(OffsiteSettings.WAY_GOOGLE)) {
                        if (!driveAccount.connected()) {
                            return Result.fail("Connect Google Drive first.");
                        }
                        break;
                    }
                    String p = DriveTarget.folderProblem(driveFolder);
                    if (p != null) {
                        return Result.fail(p);
                    }
                    String json = f.get("drive_key") == null ? "" : f.get("drive_key").trim();
                    if (!json.isEmpty()) {
                        try {
                            DriveJwt.parse(json);
                        } catch (IllegalArgumentException ex) {
                            return Result.fail(ex.getMessage());
                        }
                        store.putSecret(OffsiteStore.DRIVE_KEY, json);
                    } else if (store.secret(OffsiteStore.DRIVE_KEY) == null) {
                        return Result.fail("Paste the service account key file.");
                    }
                }
                default -> {
                    return Result.fail("Choose where the backups go.");
                }
            }
        } catch (IOException ex) {
            return Result.fail("The credentials could not be saved: " + RestoreCheck.clip(ex.getMessage()));
        }
        String p = OffsiteSettings.PREFIX;
        host.configSet(p + "target", target);
        host.configSet(p + "folder.path", field(f, "folder_path"));
        host.configSet(p + "s3.endpoint", field(f, "s3_endpoint"));
        host.configSet(p + "s3.region", field(f, "s3_region"));
        host.configSet(p + "s3.bucket", field(f, "s3_bucket"));
        host.configSet(p + "s3.prefix", field(f, "s3_prefix"));
        host.configSet(p + "s3.access-key", target.equals(OffsiteSettings.TARGET_S3) ? accessKey : settings().s3AccessKey());
        host.configSet(p + "s3.path-style", "1".equals(f.get("s3_path_style")));
        host.configSet(p + "drive.folder-id", driveFolder);
        host.configSet(p + "drive.way", way);
        host.configSet(p + "mode", mode);
        host.configSet(p + "interval-hours", interval);
        host.configSet(p + "keep-last", keepLast);
        host.configSet(p + "keep-days", keepDays);
        host.configSet(p + "bandwidth-kbps", bandwidth);
        host.configSet(p + "notify-on-failure", "1".equals(f.get("notify_on_failure")));
        host.configSet(p + "test.enabled", "1".equals(f.get("test_enabled")));
        host.configSet(p + "test.interval-days", testDays);
        host.configSet(p + "test.disk-limit-mb", testLimit);
        boolean placeChanged = !samePlace(before, settings());
        if (placeChanged || !field(f, "s3_secret").isEmpty() || !field(f, "drive_key").isEmpty()) {
            lastCheck = null;
        }
        boolean wantOn = "1".equals(f.get("enabled"));
        boolean wasOn = host.configBoolean(p + "enabled", false);
        String message = "The settings are saved.";
        if (wantOn) {
            String problem = configProblem(OffsiteSettings.read(host));
            if (problem != null) {
                host.configSet(p + "enabled", false);
                audit("OFFSITE_SETTINGS_SAVED", "target=" + target + " enabled=false (" + problem + ")", actor);
                return Result.fail("The settings are saved, but offsite backups stay off: " + problem);
            }
        }
        host.configSet(p + "enabled", wantOn);
        if (placeChanged || wantOn != wasOn) {
            synchronized (stateLock) {
                load();
                boolean dirty = false;
                if (placeChanged) {
                    lastUpload = null;
                    lastTest = null;
                    remoteInfo = null;
                    dirty = true;
                }
                if (wantOn && !wasOn) {
                    initialized = false;
                    if (lastTest != null && !Boolean.TRUE.equals(lastTest.get("pass"))) {
                        lastTest = null;
                    }
                    if (lastUpload != null && !Boolean.TRUE.equals(lastUpload.get("ok"))) {
                        lastUpload = null;
                    }
                    dirty = true;
                }
                if (dirty) {
                    persist();
                }
            }
            if (wantOn != wasOn) {
                message = wantOn ? "The settings are saved and offsite backups are on." : "The settings are saved and offsite backups are off.";
            }
        }
        audit("OFFSITE_SETTINGS_SAVED", "target=" + target + " enabled=" + wantOn + " mode=" + mode + " keep_last=" + keepLast + " keep_days=" + keepDays
                + " bandwidth_kbps=" + bandwidth + " test=" + "1".equals(f.get("test_enabled")), actor);
        return Result.ok(message);
    }

    private static String field(Map<String, String> f, String name) {
        String v = f.get(name);
        return v == null ? "" : v.trim().replaceAll("[\\r\\n\\t]+", " ");
    }

    private static Long number(Map<String, String> f, String name, long min, long max) {
        String v = field(f, name);
        if (v.isEmpty()) {
            return min;
        }
        try {
            long n = Long.parseLong(v);
            return n < min || n > max ? null : n;
        } catch (NumberFormatException ex) {
            return null;
        }
    }

    // ------------------------------------------------------------------ status

    /** Snapshot for the page, the dashboard, the console and MCP. Contains no secret. */
    public Map<String, Object> status() {
        OffsiteSettings s = settings();
        synchronized (stateLock) {
            load();
            Map<String, Object> m = new LinkedHashMap<>();
            String problem = configProblem(s);
            m.put("enabled", s.enabled());
            m.put("configured", problem == null);
            m.put("problem", problem == null ? "" : problem);
            m.put("target", s.target());
            m.put("targetLabel", s.targetLabel());
            m.put("targetDetail", targetDetail(s));
            m.put("mode", s.mode());
            m.put("passphraseSet", store.hasSecret(OffsiteStore.PASSPHRASE));
            m.put("fingerprint", store.meta("fingerprint"));
            m.put("keepLast", (long) s.keepLast());
            m.put("keepDays", (long) s.keepDays());
            m.put("bandwidthKbps", s.bandwidthKbps());
            m.put("testEnabled", s.testEnabled());
            m.put("testIntervalDays", (long) s.testIntervalDays());
            m.put("busy", work.isLocked());
            m.put("activity", activity);
            m.put("queued", (long) queue.size());
            List<Object> items = new ArrayList<>();
            for (UploadQueue.Item i : queue.items()) {
                Map<String, Object> im = new LinkedHashMap<>();
                im.put("backup", i.backup());
                im.put("attempts", (long) i.attempts());
                im.put("gaveUp", i.gaveUp());
                im.put("nextAt", i.gaveUp() ? 0L : i.nextAt());
                im.put("lastError", i.lastError());
                items.add(im);
            }
            m.put("queue", items);
            m.put("uploaded", (long) uploads.size());
            if (lastUpload != null) {
                m.put("lastUpload", new LinkedHashMap<>(lastUpload));
            }
            if (lastPrune != null) {
                m.put("lastPrune", new LinkedHashMap<>(lastPrune));
            }
            if (lastTest != null) {
                m.put("lastTest", lastTest);
            }
            if (remoteInfo != null) {
                m.put("remote", new LinkedHashMap<>(remoteInfo));
            }
            if (s.testEnabled() && nextTestAt > 0) {
                m.put("nextTestAt", nextTestAt);
            }
            return m;
        }
    }

    private String targetDetail(OffsiteSettings s) {
        return switch (s.target()) {
            case OffsiteSettings.TARGET_FOLDER -> s.folderPath();
            case OffsiteSettings.TARGET_S3 -> s.s3Endpoint().replaceFirst("^https?://", "") + " / " + s.s3Bucket() + (s.s3Prefix().isBlank() ? "" : " / " + s.s3Prefix())
                    + " (key " + OffsiteSettings.mask(s.s3AccessKey()) + ")";
            case OffsiteSettings.TARGET_DRIVE -> s.googleAccount() ? "Folder \"" + DriveTarget.FOLDER_NAME + "\"" : "Folder " + OffsiteSettings.mask(s.driveFolderId());
            default -> "";
        };
    }

    /** Lines for {@code /dash offsite status}. */
    public List<String> statusLines() {
        Map<String, Object> m = status();
        List<String> lines = new ArrayList<>();
        lines.add("Offsite backups: " + (Boolean.TRUE.equals(m.get("enabled")) ? "ON" : "OFF") + ", target " + m.get("targetLabel")
                + (String.valueOf(m.get("targetDetail")).isEmpty() ? "" : " (" + m.get("targetDetail") + ")"));
        if (!String.valueOf(m.get("problem")).isEmpty()) {
            lines.add("Not ready: " + m.get("problem"));
        }
        lines.add("Passphrase: " + (Boolean.TRUE.equals(m.get("passphraseSet")) ? "set, fingerprint " + m.get("fingerprint") : "not set"));
        lines.add("Queue: " + m.get("queued") + " waiting, " + m.get("uploaded") + " uploaded so far");
        if (m.get("lastUpload") instanceof Map<?, ?> u) {
            lines.add("Last upload: " + (Boolean.TRUE.equals(u.get("ok")) ? "OK" : "FAILED") + " - " + u.get("message"));
        }
        if (m.get("lastTest") instanceof Map<?, ?> t) {
            lines.add("Last restore test: " + (Boolean.TRUE.equals(t.get("pass")) ? "PASSED" : Boolean.TRUE.equals(t.get("skipped")) ? "skipped" : "FAILED")
                    + " (" + t.get("object") + ", " + t.get("durationMs") + " ms)");
        } else {
            lines.add("Last restore test: never");
        }
        return lines;
    }
}
