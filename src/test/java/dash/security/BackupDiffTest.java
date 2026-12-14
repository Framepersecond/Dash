package dash.security;

import dash.backupdiff.BackupDiff;
import dash.backupdiff.BackupDiffModule;
import dash.feature.FeatureHost;
import dash.feature.FeatureModule;
import dash.feature.FeatureRequest;
import dash.feature.FeatureResponse;

import java.io.IOException;
import java.lang.reflect.Proxy;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.atomic.AtomicLong;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

/**
 * Restore preview ("what would change"): added / changed / removed per top folder, the zip-slip and panel-data guards, the
 * budget (partial results) and the module's permission gate. Platform free: copied byte-identically to the mods.
 */
public final class BackupDiffTest {
    private static final String S = "BackupDiffTest";

    private BackupDiffTest() {
    }

    public static void main(String[] args) throws Exception {
        run();
    }

    public static void run() throws Exception {
        Path root = Files.createTempDirectory("dash-backup-diff");
        try {
            compare(root);
            budget(root);
            badArchive(root);
            module(root);
        } finally {
            delete(root);
        }
        System.out.println("BackupDiffTest: all checks passed");
    }

    private static void ok(boolean condition, String message) {
        if (!condition) {
            throw new AssertionError(S + ": " + message);
        }
    }

    /** Server folder plus one backup in plugins/Dash/backups; returns the archive. */
    private static Path setup(Path root) throws IOException {
        write(root.resolve("server.properties"), "motd=same");
        write(root.resolve("world/level.dat"), "AAAA");          // same
        write(root.resolve("world/region/r.0.0.mca"), "BBBB");   // same size, other bytes -> changed (CRC)
        write(root.resolve("world/data/raids.dat"), "short");    // other size -> changed
        write(root.resolve("world/newer.dat"), "made after the backup"); // removed (only live)
        write(root.resolve("world/session.lock"), "x");          // never backed up: not "removed"
        write(root.resolve("plugins/Dash/web-users.yml"), "secret-hash"); // panel data: never listed
        write(root.resolve("plugins/Other/config.yml"), "a: 1");
        Path backups = root.resolve("plugins/Dash/backups");
        Files.createDirectories(backups);
        Path zip = backups.resolve("backup_2026-01-01_00-00-00-000.zip");
        try (ZipOutputStream out = new ZipOutputStream(Files.newOutputStream(zip))) {
            entry(out, "server.properties", "motd=same");
            entry(out, "world/level.dat", "AAAA");
            entry(out, "world/region/r.0.0.mca", "CCCC");
            entry(out, "world/data/raids.dat", "a much longer file");
            entry(out, "world/gone.dat", "deleted since");        // added (missing now)
            entry(out, "plugins/Other/config.yml", "a: 1");
            entry(out, "plugins/Other/lang/en.yml", "hello");     // added
            entry(out, "plugins/Dash/web-users.yml", "old-hash"); // protected
            entry(out, "../escape.txt", "x");                      // unsafe
            entry(out, "world/../../escape2.txt", "x");            // unsafe
            entry(out, "a\\b.txt", "x");                           // unsafe
            entry(out, "C:/win.txt", "x");                         // unsafe
            entry(out, "neodash-backup.txt", "manifest");          // ignored bookkeeping
        }
        return zip;
    }

    private static void compare(Path root) throws Exception {
        Path zip = setup(root);
        Path panel = root.resolve("plugins/Dash").toAbsolutePath().normalize();
        BackupDiff.Result r = BackupDiff.compute(zip, root, p -> p.toAbsolutePath().normalize().startsWith(panel), BackupDiff.Budget.defaults(), null);
        ok(r.ok(), "comparison works: " + r.error());
        ok(!r.partial(), "small comparison is complete: " + r.partialReason());
        ok(r.added() == 2, "added = missing now: " + r.added());
        ok(r.changed() == 2, "changed by size and by CRC: " + r.changed());
        ok(r.removed() == 1, "only the newer world file counts as removed (no lock file, no panel data): " + r.removed());
        ok(r.unchanged() == 3, "unchanged files: " + r.unchanged());
        ok(r.protectedSkipped() == 1, "panel data entry skipped: " + r.protectedSkipped());
        ok(r.unsafeSkipped() == 4, "zip-slip entries skipped: " + r.unsafeSkipped());
        ok(r.entries() == 12, "manifest is ignored, every other file entry counted: " + r.entries());
        BackupDiff.Group world = r.groups().stream().filter(g -> g.folder().equals("world")).findFirst().orElseThrow();
        ok(world.added() == 1 && world.changed() == 2 && world.removed() == 1 && world.unchanged() == 1, "world group counts");
        ok(world.removedPaths().equals(List.of("world/newer.dat")) && world.addedPaths().equals(List.of("world/gone.dat")), "sample paths");
        ok(world.changedPaths().contains("world/region/r.0.0.mca") && world.changedPaths().contains("world/data/raids.dat"), "changed paths");
        BackupDiff.Group plugins = r.groups().stream().filter(g -> g.folder().equals("plugins")).findFirst().orElseThrow();
        ok(plugins.added() == 1 && plugins.removed() == 0, "plugins: lang file added, panel folder never walked: " + plugins);
        ok(r.groups().stream().anyMatch(g -> g.folder().isEmpty() && g.unchanged() == 1), "top-level files grouped under the server folder");
        String json = BackupDiff.json(r);
        ok(!json.contains("web-users") && !json.contains("escape") && !json.contains("secret"), "JSON never names protected or unsafe entries: " + json);
        ok(json.contains("\"added\":2") && json.contains("\"partial\":false"), "JSON counts");
        ok(!dash.backupdiff.BackupDiffUi.body(r, "/x", "Back").contains("web-users"), "page never names protected entries");
        // the live files are untouched (read-only)
        ok(Files.readString(root.resolve("world/region/r.0.0.mca")).equals("BBBB") && !Files.exists(root.resolve("world/gone.dat")), "nothing was written");
        ok(BackupDiff.safeName("../x") == null && BackupDiff.safeName("a//b") == null && BackupDiff.safeName("x:y") == null
                && "world/a.dat".equals(BackupDiff.safeName("world/a.dat")), "safeName rules");
        // samples are bounded
        BackupDiff.Result small = BackupDiff.compute(zip, root, p -> p.toAbsolutePath().normalize().startsWith(panel), new BackupDiff.Budget(4_000L, 1L << 30, 1000, 1000, 1), null);
        ok(small.groups().stream().allMatch(g -> g.changedPaths().size() <= 1), "sample limit per kind");
        String smallPage = dash.backupdiff.BackupDiffUi.body(small, null, null);
        ok(smallPage.contains("and 1 more"), "the page says how many paths are not listed");
    }

    private static void budget(Path root) throws Exception {
        Path zip = root.resolve("plugins/Dash/backups/backup_2026-01-01_00-00-00-000.zip");
        Path panel = root.resolve("plugins/Dash").toAbsolutePath().normalize();
        // time: every clock read advances one second, the budget is 1.5 seconds
        AtomicLong t = new AtomicLong(1_000_000L);
        BackupDiff.Result slow = BackupDiff.compute(zip, root, p -> p.startsWith(panel), new BackupDiff.Budget(1_500L, 1L << 30, 1000, 1000, 5),
                () -> t.addAndGet(1_000L));
        ok(slow.ok() && slow.partial() && "time".equals(slow.partialReason()), "time budget -> partial: " + slow.partialReason());
        ok(slow.entries() == 12, "a partial result still counts the archive totals: " + slow.entries());
        ok(dash.backupdiff.BackupDiffUi.body(slow, null, null).contains("Partial result"), "partial is shown");
        BackupDiff.Result bytes = BackupDiff.compute(zip, root, p -> p.startsWith(panel), new BackupDiff.Budget(60_000L, 2L, 1000, 1000, 5), null);
        ok(bytes.partial() && "bytes".equals(bytes.partialReason()), "read budget -> partial: " + bytes.partialReason());
        BackupDiff.Result entries = BackupDiff.compute(zip, root, p -> p.startsWith(panel), new BackupDiff.Budget(60_000L, 1L << 30, 3, 1000, 5), null);
        ok(entries.partial() && "entries".equals(entries.partialReason()), "entry budget -> partial");
        BackupDiff.Result files = BackupDiff.compute(zip, root, p -> p.startsWith(panel), new BackupDiff.Budget(60_000L, 1L << 30, 1000, 1, 5), null);
        ok(files.partial() && "files".equals(files.partialReason()), "walk budget -> partial");
    }

    private static void badArchive(Path root) throws Exception {
        Path junk = root.resolve("plugins/Dash/backups/backup_junk.zip");
        write(junk, "this is not a zip");
        BackupDiff.Result r = BackupDiff.compute(junk, root, null, null, null);
        ok(!r.ok() && r.error().startsWith("The backup could not be read"), "broken archive reports an error: " + r.error());
        ok(!BackupDiff.compute(root.resolve("missing.zip"), root, null, null, null).ok(), "missing archive");
        Files.delete(junk);
    }

    private static void module(Path root) throws Exception {
        Set<String> granted = new HashSet<>(Set.of(BackupDiffModule.FILES, BackupDiffModule.RESTORE));
        FeatureHost host = host(root, granted);
        BackupDiffModule module = new BackupDiffModule();
        module.onEnable(host);
        FeatureModule.Route route = module.routes().get(0);
        ok(route.path().equals("/backup-diff") && route.permission().equals("dash.web.files.write") && route.methods().equals(Set.of("GET")),
                "GET page behind the file write permission");
        ok(module.apiEndpoints().get(0).fullPath(module.id()).equals("/api/backup-diff/preview")
                && module.apiEndpoints().get(0).permission().equals("dash.web.files.write"), "JSON endpoint behind the same permission");
        FeatureResponse page = route.handler().handle(req(host, "/backup-diff", "backup_2026-01-01_00-00-00-000.zip"));
        ok(page.status() == 200 && page.body().contains("Preview only") && page.body().contains("world/gone.dat"), "page lists the changes");
        ok("no-store".equals(page.headers().get("cache-control")), "no caching");
        FeatureResponse api = module.apiEndpoints().get(0).handler().handle(req(host, "/api/backup-diff/preview", "backup_2026-01-01_00-00-00-000.zip"));
        ok(api.status() == 200 && api.body().contains("\"changed\":2"), "JSON preview: " + api.body());
        for (String bad : List.of("../plugins/Dash/backups/backup_2026-01-01_00-00-00-000.zip", "..zip", "/etc/passwd", "web-users.yml", "", "a/b.zip")) {
            FeatureResponse r = module.apiEndpoints().get(0).handler().handle(req(host, "/api/backup-diff/preview", bad));
            ok(r.status() == 404 && !r.body().contains("\"added\""), "refused backup name: " + bad);
        }
        granted.remove(BackupDiffModule.RESTORE);
        ok(route.handler().handle(req(host, "/backup-diff", "backup_2026-01-01_00-00-00-000.zip")).status() == 403, "page needs the restore right too");
        ok(module.apiEndpoints().get(0).handler().handle(req(host, "/api/backup-diff/preview", "backup_2026-01-01_00-00-00-000.zip")).status() == 403,
                "JSON needs the restore right too");
        ok(!module.translations().isEmpty(), "texts for the translation pipeline");
    }

    private static FeatureRequest req(FeatureHost host, String path, String backup) {
        return new FeatureRequest("GET", path, Map.of("backup", backup), Map.of(), "", Map.of(), "alice", "198.51.100.7", false, host, "");
    }

    private static FeatureHost host(Path root, Set<String> granted) {
        return (FeatureHost) Proxy.newProxyInstance(FeatureHost.class.getClassLoader(), new Class<?>[] {FeatureHost.class}, (proxy, method, args) -> {
            switch (method.getName()) {
                case "dataDir" -> {
                    return root.resolve("plugins/Dash");
                }
                case "serverRoot" -> {
                    return root;
                }
                case "hasPermission" -> {
                    return granted.contains((String) args[1]);
                }
                case "configString" -> {
                    return args[1];
                }
                default -> {
                }
            }
            Class<?> type = method.getReturnType();
            if (type == boolean.class) {
                return false;
            }
            if (type == int.class || type == long.class) {
                return 0;
            }
            return null;
        });
    }

    private static void entry(ZipOutputStream out, String name, String text) throws IOException {
        out.putNextEntry(new ZipEntry(name));
        out.write(text.getBytes(StandardCharsets.UTF_8));
        out.closeEntry();
    }

    private static void write(Path file, String text) throws IOException {
        Files.createDirectories(file.getParent());
        Files.writeString(file, text, StandardCharsets.UTF_8);
    }

    private static void delete(Path root) {
        try (var walk = Files.walk(root)) {
            walk.sorted(Comparator.reverseOrder()).forEach(p -> p.toFile().delete());
        } catch (IOException ignored) {
            // temp folder
        }
    }
}
