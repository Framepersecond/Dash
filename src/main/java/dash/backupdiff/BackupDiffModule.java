package dash.backupdiff;

import dash.feature.FeatureHost;
import dash.feature.FeatureModule;
import dash.feature.FeatureRequest;
import dash.feature.FeatureResponse;
import dash.web.M3;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.LongSupplier;
import java.util.function.Predicate;

/**
 * "What would change" preview before a backup restore: {@code /backup-diff?backup=<name>} (page) and
 * {@code /api/backup-diff/preview?backup=<name>} (JSON). Read-only. Guarded like the restore itself: the file write right
 * (route permission) plus the intelligence write right (the restore action's permission). The panel data folder is never
 * compared or listed, one preview runs at a time and each has a time and size budget. Platform free.
 */
public final class BackupDiffModule implements FeatureModule {
    public static final String ID = "backup-diff";
    public static final String PAGE = "/backup-diff";
    /** Route permission: restoring writes server files. */
    public static final String FILES = "dash.web.files.write";
    /** The restore action ({@code intel_backup_restore}) needs this as well. */
    public static final String RESTORE = "dash.web.intelligence.write";
    private static final String BACK = "/intelligence?tab=lab";

    private final LongSupplier clock;
    private final BackupDiff.Budget budget;
    private final AtomicBoolean running = new AtomicBoolean();
    private volatile FeatureHost host;

    public BackupDiffModule() {
        this(System::currentTimeMillis, BackupDiff.Budget.defaults());
    }

    public BackupDiffModule(LongSupplier clock, BackupDiff.Budget budget) {
        this.clock = clock;
        this.budget = budget;
    }

    @Override
    public String id() {
        return ID;
    }

    @Override
    public String displayName() {
        return "Restore preview";
    }

    @Override
    public void onEnable(FeatureHost featureHost) {
        this.host = featureHost;
    }

    @Override
    public List<Route> routes() {
        return List.of(Route.get(PAGE, FILES, this::page));
    }

    @Override
    public List<ApiEndpoint> apiEndpoints() {
        return List.of(ApiEndpoint.get("preview", FILES, this::api));
    }

    @Override
    public List<String> translations() {
        return BackupDiffUi.TEXTS;
    }

    private FeatureResponse page(FeatureRequest r) {
        String name = r.query("backup");
        String back = BACK + "&backup=" + java.net.URLEncoder.encode(name == null ? "" : name, java.nio.charset.StandardCharsets.UTF_8);
        if (!r.can(RESTORE)) {
            return FeatureResponse.page("Restore preview", M3.banner("lock", M3.esc("Restoring needs the intelligence write right as well."), "err")).withStatus(403);
        }
        Outcome o = run(name);
        if (o.busy) {
            return FeatureResponse.page("Restore preview", M3.banner("hourglass_top", M3.esc("A preview is already running. Try again in a moment."), "warn")).withStatus(429)
                    .withHeader("Retry-After", "5");
        }
        return FeatureResponse.page("Restore preview", dash.ops.OpsUi.page("diff", System.currentTimeMillis(), BackupDiffUi.body(o.result, back, "Back to the backup explorer")))
                .withStatus(o.result.ok() ? 200 : 404).withHeader("Cache-Control", "no-store");
    }

    private FeatureResponse api(FeatureRequest r) {
        if (!r.can(RESTORE)) {
            return FeatureResponse.json("{\"ok\":false,\"error\":\"forbidden\"}").withStatus(403);
        }
        Outcome o = run(r.query("backup"));
        if (o.busy) {
            return FeatureResponse.json("{\"ok\":false,\"error\":\"busy\"}").withStatus(429).withHeader("Retry-After", "5");
        }
        return FeatureResponse.json(BackupDiff.json(o.result)).withStatus(o.result.ok() ? 200 : 404).withHeader("Cache-Control", "no-store");
    }

    private record Outcome(BackupDiff.Result result, boolean busy) {
    }

    private Outcome run(String rawName) {
        FeatureHost h = host;
        Path archive = h == null ? null : locate(h, rawName);
        if (archive == null) {
            return new Outcome(new BackupDiff.Result(safe(rawName), 0, 0L, 0, 0, 0, 0, 0L, 0L, 0L, 0, 0, List.of(), false, "", 0L,
                    "The backup was not found."), false);
        }
        if (!running.compareAndSet(false, true)) {
            return new Outcome(null, true);
        }
        try {
            return new Outcome(BackupDiff.compute(archive, h.serverRoot(), panelData(h), budget, clock), false);
        } finally {
            running.set(false);
        }
    }

    /** True for the panel data folder and everything below it (password hashes, secrets, databases, the backups themselves). */
    static Predicate<Path> panelData(FeatureHost h) {
        List<Path> roots = new ArrayList<>();
        Path data = h.dataDir();
        if (data != null) {
            roots.add(data.toAbsolutePath().normalize());
            try {
                roots.add(data.toRealPath());
            } catch (IOException | RuntimeException ignored) {
                // not created yet: the normalised path is enough
            }
        }
        return p -> {
            Path abs = p.toAbsolutePath().normalize();
            for (Path root : roots) {
                if (abs.startsWith(root)) {
                    return true;
                }
            }
            return false;
        };
    }

    /** The same backup folders as the backup explorer; only plain ZIP names, no paths. */
    static Path locate(FeatureHost h, String rawName) {
        String name = safe(rawName);
        if (name.isEmpty()) {
            return null;
        }
        Path server = h.serverRoot().toAbsolutePath().normalize();
        List<Path> dirs = new ArrayList<>();
        if (h.dataDir() != null) {
            dirs.add(h.dataDir().resolve("backups"));
        }
        dirs.add(server.resolve("backups"));
        dirs.add(server.resolve("plugins").resolve("Dash").resolve("backups"));
        dirs.add(server.resolve("config").resolve("fabricdash").resolve("backups"));
        dirs.add(server.resolve("config").resolve("forgedash").resolve("backups"));
        for (Path raw : dirs) {
            Path dir = raw.toAbsolutePath().normalize();
            if (!Files.isDirectory(dir, LinkOption.NOFOLLOW_LINKS) || Files.isSymbolicLink(dir)) {
                continue;
            }
            Path candidate = dir.resolve(name).normalize();
            if (candidate.getParent() != null && candidate.getParent().equals(dir)
                    && Files.isRegularFile(candidate, LinkOption.NOFOLLOW_LINKS) && !Files.isSymbolicLink(candidate)) {
                return candidate;
            }
        }
        return null;
    }

    static String safe(String raw) {
        String v = raw == null ? "" : raw.trim();
        return v.matches("[A-Za-z0-9][A-Za-z0-9._-]{0,179}\\.zip") && !v.contains("..") ? v : "";
    }
}
