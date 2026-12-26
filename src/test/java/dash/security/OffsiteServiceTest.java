package dash.security;

import dash.api.ApiKey;
import dash.api.ApiScope;
import dash.feature.FeatureHost;
import dash.feature.FeatureModule;
import dash.feature.FeatureRegistry;
import dash.feature.FeatureRequest;
import dash.feature.FeatureResponse;
import dash.mcp.McpResult;
import dash.mcp.McpTool;
import dash.mcp.McpToolContext;
import dash.offsite.DriveTarget;
import dash.offsite.FolderTarget;
import dash.offsite.OffsiteCrypto;
import dash.offsite.OffsiteMcpTools;
import dash.offsite.OffsiteModule;
import dash.offsite.OffsiteService;
import dash.offsite.OffsiteStore;
import dash.offsite.OffsiteTarget;

import java.io.IOException;
import java.lang.reflect.Proxy;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.FileTime;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;

import static dash.security.OffsiteTest.check;

/**
 * Wave 3 / C: the offsite service end to end on a folder target (upload after a backup, encrypted at rest, decryptable, retention,
 * restore test pass and the different ways to fail, scheduled test, queue retry and give-up with alerts, state surviving a restart,
 * interval mode, settings and passphrase rules) and the module (routes, masked page, secrets never in output, MCP tools).
 */
final class OffsiteServiceTest {
    private static final String PASS = "correct horse battery staple 42";
    private static final String S3_SECRET = "S3-SECRET-VALUE-0123456789abcdef";

    private OffsiteServiceTest() {
    }

    static void run() throws Exception {
        service();
        module();
        OffsiteGoogleTest.run();
        System.out.println("OffsiteServiceTest: all checks passed");
    }

    /** The recording fake of the platform. */
    static final class Env {
        final Path root;
        final Path data;
        final Path backups;
        final Path nas;
        final Map<String, Object> config = new ConcurrentHashMap<>();
        final List<String> audit = java.util.Collections.synchronizedList(new ArrayList<>());
        final List<String> notes = java.util.Collections.synchronizedList(new ArrayList<>());
        final FeatureHost host;
        final AtomicLong clock = new AtomicLong(System.currentTimeMillis() - 10L * 3_600_000L);

        Env() throws IOException {
            root = Files.createTempDirectory("offsite-env");
            data = Files.createDirectories(root.resolve("plugins/Dash"));
            backups = Files.createDirectories(data.resolve("backups"));
            nas = root.resolve("nas");
            host = (FeatureHost) Proxy.newProxyInstance(OffsiteServiceTest.class.getClassLoader(), new Class<?>[] {FeatureHost.class}, (proxy, method, args) -> {
                switch (method.getName()) {
                    case "configString" -> {
                        Object v = config.get((String) args[0]);
                        return v == null ? args[1] : String.valueOf(v);
                    }
                    case "configBoolean" -> {
                        Object v = config.get((String) args[0]);
                        return v == null ? args[1] : Boolean.valueOf(String.valueOf(v));
                    }
                    case "configLong" -> {
                        Object v = config.get((String) args[0]);
                        return v == null ? args[1] : Long.valueOf(String.valueOf(v));
                    }
                    case "configSet" -> {
                        config.put((String) args[0], args[1]);
                        return null;
                    }
                    case "dataDir" -> {
                        return data;
                    }
                    case "moduleDataDir" -> {
                        return Files.createDirectories(data.resolve("features").resolve((String) args[0]));
                    }
                    case "serverRoot" -> {
                        return root;
                    }
                    case "audit" -> {
                        audit.add(args[0] + "|" + args[1] + "|" + args[2]);
                        return null;
                    }
                    case "notifyStaff" -> {
                        notes.add(args[2] + "|" + args[0] + "|" + args[1]);
                        return null;
                    }
                    case "isMainAdmin" -> {
                        return "root".equalsIgnoreCase(String.valueOf(args[0]));
                    }
                    case "warn", "info" -> {
                        return null;
                    }
                    default -> {
                    }
                }
                Class<?> type = method.getReturnType();
                return type == boolean.class ? Boolean.FALSE : type == int.class || type == long.class ? (Object) 0 : null;
            });
        }

        OffsiteService service(OffsiteService.TargetFactory factory) {
            OffsiteService s = new OffsiteService(host, OffsiteTest.CHEAP, clock::get, factory);
            s.start();
            return s;
        }

        Map<String, String> form(String... kv) {
            Map<String, String> f = new LinkedHashMap<>();
            f.put("target", "folder");
            f.put("folder_path", nas.toString());
            f.put("mode", "after-backup");
            f.put("interval_hours", "24");
            f.put("keep_last", "0");
            f.put("keep_days", "0");
            f.put("bandwidth_kbps", "0");
            f.put("notify_on_failure", "1");
            f.put("test_interval_days", "7");
            f.put("test_disk_limit_mb", "2048");
            for (int i = 0; i + 1 < kv.length; i += 2) {
                f.put(kv[i], kv[i + 1]);
            }
            return f;
        }

        Path backup(String stamp, long seed, boolean world, long mtimeOffsetSeconds) throws IOException {
            Path zip = backups.resolve("backup_" + stamp + ".zip");
            OffsiteTest.writeBackupZip(zip, seed, world);
            Files.setLastModifiedTime(zip, FileTime.fromMillis(clock.get() + mtimeOffsetSeconds * 1000L));
            return zip;
        }

        long tmpFiles() throws IOException {
            Path tmp = data.resolve("features/offsite/offsite-tmp");
            if (!Files.exists(tmp)) {
                return 0;
            }
            try (var s = Files.walk(tmp)) {
                return s.filter(Files::isRegularFile).count();
            }
        }

        void close() throws IOException {
            OffsiteTest.deleteTree(root);
        }

        String everythingSaid() {
            StringBuilder b = new StringBuilder();
            for (String s : audit) {
                b.append(s).append('\n');
            }
            for (String s : notes) {
                b.append(s).append('\n');
            }
            return b.toString();
        }
    }

    private static boolean noteContains(Env env, String severity, String text) {
        return env.notes.stream().anyMatch(n -> n.startsWith(severity + "|") && n.contains(text));
    }

    private static boolean auditHas(Env env, String action) {
        return env.audit.stream().anyMatch(a -> a.startsWith(action + "|"));
    }

    private static boolean stepOk(Map<String, Object> test, String name) {
        for (Object o : (List<?>) test.get("steps")) {
            Map<?, ?> m = (Map<?, ?>) o;
            if (name.equals(m.get("name"))) {
                return Boolean.TRUE.equals(m.get("ok"));
            }
        }
        throw new AssertionError("OffsiteServiceTest: no step " + name + " in " + test.get("steps"));
    }

    private static String stepDetail(Map<String, Object> test, String name) {
        for (Object o : (List<?>) test.get("steps")) {
            Map<?, ?> m = (Map<?, ?>) o;
            if (name.equals(m.get("name"))) {
                return String.valueOf(m.get("detail"));
            }
        }
        return "";
    }

    // ------------------------------------------------------------------ the service

    private static void service() throws Exception {
        Env env = new Env();
        try {
            OffsiteService s = env.service(null);
            Map<String, Object> st = s.status();
            check(Boolean.FALSE.equals(st.get("enabled")) && Boolean.FALSE.equals(st.get("configured")) && !st.get("problem").toString().isEmpty(), "fresh install: off and not configured");
            s.tick();
            check(!Files.exists(env.nas), "disabled: tick does nothing");

            // settings validation
            check(!s.saveSettings(env.form("target", ""), "root").ok(), "a target must be chosen");
            check(!s.saveSettings(env.form("folder_path", "relative/dir"), "root").ok(), "relative folder refused");
            check(!s.saveSettings(env.form("folder_path", env.data.resolve("backups").toString()), "root").ok(), "folder inside the panel data refused");
            check(!s.saveSettings(env.form("folder_path", env.root + "/a/../b"), "root").ok(), "folder with .. refused");
            for (String[] bad : new String[][] {{"keep_last", "366"}, {"keep_last", "-1"}, {"keep_days", "x"}, {"interval_hours", "0"}, {"bandwidth_kbps", "2000000"},
                    {"test_interval_days", "91"}, {"test_disk_limit_mb", "10"}}) {
                check(!s.saveSettings(env.form(bad), "root").ok(), "out of range: " + bad[0] + "=" + bad[1]);
            }
            check(env.config.get("features.offsite.target") == null, "refused settings change nothing");
            OffsiteService.Result r = s.saveSettings(env.form("enabled", "1"), "root");
            check(!r.ok() && r.message().contains("passphrase") && Boolean.FALSE.equals(env.config.get("features.offsite.enabled")), "cannot switch on without a passphrase: " + r.message());

            // passphrase rules
            check(!s.savePassphrase("short", "short", true, false, "root").ok(), "short passphrase refused");
            check(!s.savePassphrase(PASS, PASS + "x", true, false, "root").ok(), "mismatch refused");
            r = s.savePassphrase(PASS, PASS, false, false, "root");
            check(!r.ok() && r.message().contains("stored"), "the confirmation that it is stored elsewhere is mandatory");
            check(!s.status().get("passphraseSet").equals(true), "nothing stored after refusals");
            r = s.savePassphrase(PASS, PASS, true, false, "root");
            check(r.ok(), "passphrase saved: " + r.message());
            String fp = String.valueOf(s.status().get("fingerprint"));
            check(fp.matches("[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}") && r.message().contains(fp), "fingerprint shown");
            check(s.savePassphrase(PASS, PASS, true, false, "root").ok(), "saving the same passphrase again is fine");
            r = s.savePassphrase("another long passphrase 99", "another long passphrase 99", true, false, "root");
            check(!r.ok() && r.message().contains("replace"), "replacing needs the extra confirmation");
            check(String.valueOf(s.status().get("fingerprint")).equals(fp), "the passphrase is unchanged after the refusal");
            String secretsFile = Files.readString(env.data.resolve("features/offsite/offsite-secrets.json"));
            check(!secretsFile.contains(PASS) && secretsFile.contains("v1:") && Files.exists(env.data.resolve("features/offsite/offsite.key")), "the passphrase is stored encrypted with the vault");
            check(s.store().secret(OffsiteStore.PASSPHRASE).equals(PASS), "and decrypts to itself");
            check(!s.status().toString().contains(PASS), "status holds no passphrase");

            // enable; after-backup mode; first discovery uploads only the newest existing backup
            r = s.saveSettings(env.form("enabled", "1", "keep_last", "2"), "root");
            check(r.ok() && Boolean.TRUE.equals(env.config.get("features.offsite.enabled")), "switched on: " + r.message());
            Path a = env.backup("2026-10-25_09-00-00-000", 1, true, -3600);
            Path older = env.backup("2026-10-24_09-00-00-000", 2, true, -90000);
            s.tick();
            check(Files.exists(env.nas.resolve("backup_2026-10-25_09-00-00-000.zip.dbe")) && !Files.exists(env.nas.resolve("backup_2026-10-24_09-00-00-000.zip.dbe")),
                    "the first tick uploads the newest backup only, history is not flooded");
            byte[] enc = Files.readAllBytes(env.nas.resolve("backup_2026-10-25_09-00-00-000.zip.dbe"));
            check(enc.length > Files.size(a) && !(enc[0] == 'P' && enc[1] == 'K'), "the object at rest is not a zip");
            check(!new String(enc, StandardCharsets.ISO_8859_1).contains("server.properties") && !new String(enc, StandardCharsets.ISO_8859_1).contains("level-name"), "no file names or content visible in the object");
            check(Arrays.equals(OffsiteCrypto.decryptBytes(enc, PASS.toCharArray()), Files.readAllBytes(a)), "decrypts to the exact backup");
            check(env.tmpFiles() == 0, "no temp files left");
            st = s.status();
            Map<?, ?> up = (Map<?, ?>) st.get("lastUpload");
            check(Boolean.TRUE.equals(up.get("ok")) && ((Number) st.get("uploaded")).intValue() == 1 && ((Number) st.get("queued")).intValue() == 0, "status after the upload");
            check(auditHas(env, "OFFSITE_UPLOAD_OK") && env.notes.isEmpty(), "audited, nobody alerted");
            long before = env.audit.size();
            s.tick();
            check(env.audit.size() == before, "an idle tick does nothing");

            // two more backups, keep_last=2 prunes the oldest copy
            env.clock.addAndGet(3600_000L);
            env.backup("2026-10-25_10-00-00-000", 3, true, 0);
            s.tick();
            check(Files.exists(env.nas.resolve("backup_2026-10-25_10-00-00-000.zip.dbe")) && Files.exists(env.nas.resolve("backup_2026-10-25_09-00-00-000.zip.dbe")), "second backup uploaded");
            Files.setLastModifiedTime(env.nas.resolve("backup_2026-10-25_09-00-00-000.zip.dbe"), FileTime.fromMillis(env.clock.get() - 7200_000L));
            Files.setLastModifiedTime(env.nas.resolve("backup_2026-10-25_10-00-00-000.zip.dbe"), FileTime.fromMillis(env.clock.get() - 3600_000L));
            env.clock.addAndGet(3600_000L);
            env.backup("2026-10-25_11-00-00-000", 4, true, 0);
            s.tick();
            check(Files.exists(env.nas.resolve("backup_2026-10-25_11-00-00-000.zip.dbe")), "third backup uploaded");
            check(!Files.exists(env.nas.resolve("backup_2026-10-25_09-00-00-000.zip.dbe")) && Files.exists(env.nas.resolve("backup_2026-10-25_10-00-00-000.zip.dbe")), "retention removed the oldest copy, kept two");
            check(auditHas(env, "OFFSITE_PRUNE") && ((Number) ((Map<?, ?>) s.status().get("lastPrune")).get("removed")).intValue() == 1, "prune audited and reported");
            check(((Number) s.status().get("uploaded")).intValue() == 2, "the manifest forgot the pruned object");

            // restore test: pass
            Map<String, Object> test = s.testNowSync("root");
            check(Boolean.TRUE.equals(test.get("pass")), "the restore test passes: " + test.get("steps"));
            check(stepOk(test, "Checksum") && stepDetail(test, "Checksum").contains("matches"), "checksum compared with the upload record");
            check(stepDetail(test, "Decrypt and authenticate").contains("matches the original"), "plain checksum compared with the original backup");
            check(stepDetail(test, "World files present").contains("2 region file(s)") && stepDetail(test, "level.dat readable").contains("DataVersion 3953"), "world and level.dat details");
            check(stepDetail(test, "Configuration parses").contains("4 configuration file(s)"), "configuration parsed: " + stepDetail(test, "Configuration parses"));
            check(stepOk(test, "Clean up") && env.tmpFiles() == 0 && !Files.exists(env.data.resolve("features/offsite/offsite-tmp/restore-test-0")), "temp folder removed");
            check(auditHas(env, "OFFSITE_RESTORE_TEST_OK") && env.notes.isEmpty(), "pass audited without noise");
            check(Files.exists(env.backups.resolve("backup_2026-10-25_11-00-00-000.zip")) && Files.list(env.backups).count() == 4, "the live backups were not touched");

            // restore test: a flipped byte in the stored object -> checksum fails, staff alerted
            Path newest = env.nas.resolve("backup_2026-10-25_11-00-00-000.zip.dbe");
            byte[] good = Files.readAllBytes(newest);
            byte[] bad = good.clone();
            bad[bad.length / 2] ^= 1;
            Files.write(newest, bad);
            test = s.testNowSync("root");
            check(Boolean.FALSE.equals(test.get("pass")) && !stepOk(test, "Checksum") && stepOk(test, "Clean up") && env.tmpFiles() == 0, "a flipped byte is detected by the checksum: " + test.get("steps"));
            check(auditHas(env, "OFFSITE_RESTORE_TEST_FAILED") && noteContains(env, "CRITICAL", "restore test FAILED"), "failure audited and alerted as CRITICAL");
            check(!env.everythingSaid().contains(PASS), "no passphrase in audit or alerts");
            env.notes.clear();
            // the same without an upload record (new service instance after losing the state): the encryption catches it
            Files.delete(env.data.resolve("features/offsite/offsite-state.json"));
            OffsiteService fresh = env.service(null);
            test = fresh.testNowSync("root");
            check(Boolean.FALSE.equals(test.get("pass")) && !stepOk(test, "Decrypt and authenticate") && stepDetail(test, "Decrypt and authenticate").length() > 5, "without a record the authenticated encryption catches the flipped byte: " + stepDetail(test, "Decrypt and authenticate"));
            // truncated object
            Files.write(newest, Arrays.copyOf(good, good.length - 100));
            test = fresh.testNowSync("root");
            check(Boolean.FALSE.equals(test.get("pass")) && !stepOk(test, "Decrypt and authenticate"), "a truncated object fails: " + test.get("steps"));
            // chunks reordered
            byte[] swapped = good.clone();
            int chunk = 4 + 1024 + 16;
            System.arraycopy(good, 38 + chunk, swapped, 38, chunk);
            System.arraycopy(good, 38, swapped, 38 + chunk, chunk);
            Files.write(newest, swapped);
            test = fresh.testNowSync("root");
            check(Boolean.FALSE.equals(test.get("pass")) && !stepOk(test, "Decrypt and authenticate"), "reordered chunks fail");
            check(env.tmpFiles() == 0, "no temp files after the failures");
            // an object encrypted with another passphrase
            Files.write(newest, OffsiteCrypto.encryptBytes(Files.readAllBytes(env.backups.resolve("backup_2026-10-25_11-00-00-000.zip")), "some other passphrase!".toCharArray(), OffsiteTest.CHEAP));
            test = fresh.testNowSync("root");
            check(Boolean.FALSE.equals(test.get("pass")) && stepDetail(test, "Decrypt and authenticate").contains("Wrong passphrase"), "another passphrase: " + stepDetail(test, "Decrypt and authenticate"));
            // a valid archive that has no world
            env.backup("2026-10-25_12-00-00-000", 5, false, 0);
            Path noWorld = env.nas.resolve("backup_2026-10-25_12-00-00-000.zip.dbe");
            Files.write(noWorld, OffsiteCrypto.encryptBytes(Files.readAllBytes(env.backups.resolve("backup_2026-10-25_12-00-00-000.zip")), PASS.toCharArray(), OffsiteTest.CHEAP));
            Files.setLastModifiedTime(noWorld, FileTime.fromMillis(System.currentTimeMillis() + 60_000L + 100_000L));
            test = fresh.testNowSync("root");
            check(Boolean.FALSE.equals(test.get("pass")) && stepOk(test, "Archive integrity") && !stepOk(test, "World files present") && !stepOk(test, "level.dat readable"),
                    "an archive without a world fails the world checks: " + test.get("steps"));
            // a corrupted zip inside valid encryption
            byte[] zipBytes = Files.readAllBytes(env.backups.resolve("backup_2026-10-25_11-00-00-000.zip"));
            byte[] rot = zipBytes.clone();
            rot[2000] ^= 0x55;
            Files.write(noWorld, OffsiteCrypto.encryptBytes(rot, PASS.toCharArray(), OffsiteTest.CHEAP));
            Files.setLastModifiedTime(noWorld, FileTime.fromMillis(System.currentTimeMillis() + 120_000L + 100_000L));
            test = fresh.testNowSync("root");
            check(Boolean.FALSE.equals(test.get("pass")) && !stepOk(test, "Archive integrity"), "a damaged archive inside intact encryption is caught: " + test.get("steps"));
            // disk limit: an object that cannot fit the budget is refused before any download
            Files.delete(noWorld);
            Files.delete(env.backups.resolve("backup_2026-10-25_12-00-00-000.zip"));
            Path huge = env.nas.resolve("backup_2026-10-25_13-00-00-000.zip.dbe");
            try (var out = Files.newOutputStream(huge)) {
                out.write(new byte[1 << 20]);
                for (int i = 0; i < 33; i++) {
                    out.write(new byte[1 << 20]);
                }
            }
            Files.setLastModifiedTime(huge, FileTime.fromMillis(System.currentTimeMillis() + 180_000L + 100_000L));
            env.config.put("features.offsite.test.disk-limit-mb", 64L);
            test = fresh.testNowSync("root");
            check(Boolean.FALSE.equals(test.get("pass")) && !stepOk(test, "Disk limit") && !test.get("steps").toString().contains("Download"), "the disk limit stops the test before downloading: " + test.get("steps"));
            env.config.remove("features.offsite.test.disk-limit-mb");
            Files.delete(huge);
            Files.write(newest, good);
            test = fresh.testNowSync("root");
            check(Boolean.TRUE.equals(test.get("pass")), "restored object passes again: " + test.get("steps"));
            check(stepDetail(test, "Checksum").contains("No upload record"), "without a record the checksum step says so");

            // scheduled test: off by default, on when enabled, honours the interval
            env.notes.clear();
            long tests = env.audit.stream().filter(x -> x.startsWith("OFFSITE_RESTORE_TEST")).count();
            env.clock.addAndGet(40L * 86_400_000L);
            fresh.tick();
            check(env.audit.stream().filter(x -> x.startsWith("OFFSITE_RESTORE_TEST")).count() == tests, "the automatic test is off by default");
            r = fresh.saveSettings(env.form("enabled", "1", "keep_last", "2", "test_enabled", "1", "test_interval_days", "7"), "root");
            check(r.ok(), "enable the schedule: " + r.message());
            env.clock.addAndGet(86_400_000L);
            fresh.tick();
            check(env.audit.stream().filter(x -> x.startsWith("OFFSITE_RESTORE_TEST_OK")).count() >= 1 && "schedule".equals(((Map<?, ?>) fresh.status().get("lastTest")).get("trigger")), "the scheduled test ran");
            long ran = env.audit.stream().filter(x -> x.startsWith("OFFSITE_RESTORE_TEST")).count();
            env.clock.addAndGet(6L * 86_400_000L);
            fresh.tick();
            check(env.audit.stream().filter(x -> x.startsWith("OFFSITE_RESTORE_TEST")).count() == ran, "not again before 7 days");
            env.clock.addAndGet(2L * 86_400_000L);
            fresh.tick();
            check(env.audit.stream().filter(x -> x.startsWith("OFFSITE_RESTORE_TEST")).count() == ran + 1, "again after 7 days");
            check(fresh.status().containsKey("nextTestAt"), "next test time reported");
            // a failing scheduled test retries after 6 hours, not at every tick
            Files.write(newest, bad);
            env.clock.addAndGet(8L * 86_400_000L);
            fresh.tick();
            long failedRuns = env.audit.stream().filter(x -> x.startsWith("OFFSITE_RESTORE_TEST_FAILED")).count();
            check(failedRuns >= 1 && noteContains(env, "CRITICAL", "restore test FAILED"), "a failing scheduled test alerts");
            fresh.tick();
            check(env.audit.stream().filter(x -> x.startsWith("OFFSITE_RESTORE_TEST_FAILED")).count() == failedRuns, "no alert storm: the next try waits");
            env.clock.addAndGet(7L * 3_600_000L);
            fresh.tick();
            check(env.audit.stream().filter(x -> x.startsWith("OFFSITE_RESTORE_TEST_FAILED")).count() == failedRuns + 1, "retried after six hours");
            Files.write(newest, good);

            check(Boolean.TRUE.equals(((Map<?, ?>) fresh.status().get("lastTest")).get("pass")) == false, "last test result is the failure");
            check(!env.everythingSaid().contains(PASS) && !fresh.status().toString().contains(PASS), "the passphrase appears nowhere in output");
        } finally {
            env.close();
        }
        retryQueue();
        intervalMode();
        noBackupYet();
    }

    /** A folder target that can be told to fail. */
    private static final class Flaky implements OffsiteTarget {
        final FolderTarget inner;
        final AtomicBoolean fail;
        final AtomicInteger puts;
        final AtomicBoolean permanent;

        Flaky(Path dir, AtomicBoolean fail, AtomicInteger puts, AtomicBoolean permanent) {
            this.inner = new FolderTarget(dir);
            this.fail = fail;
            this.puts = puts;
            this.permanent = permanent;
        }

        @Override
        public String describe() {
            return inner.describe();
        }

        @Override
        public void put(String name, Path file, dash.offsite.Throttle t) throws IOException {
            puts.incrementAndGet();
            if (fail.get()) {
                throw new TargetException("Network error: connection reset", !permanent.get());
            }
            inner.put(name, file, t);
        }

        @Override
        public void get(String name, Path dest, long max, dash.offsite.Throttle t) throws IOException {
            inner.get(name, dest, max, t);
        }

        @Override
        public List<Obj> list() throws IOException {
            return inner.list();
        }

        @Override
        public void delete(String name) throws IOException {
            inner.delete(name);
        }
    }

    private static void retryQueue() throws Exception {
        Env env = new Env();
        try {
            AtomicBoolean fail = new AtomicBoolean(true);
            AtomicBoolean permanent = new AtomicBoolean(false);
            AtomicInteger puts = new AtomicInteger();
            OffsiteService.TargetFactory factory = (settings, store) -> new Flaky(env.nas, fail, puts, permanent);
            OffsiteService s = env.service(factory);
            check(s.savePassphrase(PASS, PASS, true, false, "root").ok() && s.saveSettings(env.form("enabled", "1"), "root").ok(), "set up");
            env.backup("2026-10-25_09-00-00-000", 1, true, -10);
            s.tick();
            check(puts.get() == 1, "first try at once");
            Map<String, Object> st = s.status();
            Map<?, ?> item = (Map<?, ?>) ((List<?>) st.get("queue")).get(0);
            check(((Number) item.get("attempts")).intValue() == 1 && ((Number) item.get("nextAt")).longValue() == env.clock.get() + 60_000L, "queued for a retry in one minute");
            check(Boolean.FALSE.equals(((Map<?, ?>) st.get("lastUpload")).get("ok")) && noteContains(env, "WARNING", "upload failed"), "the first failure alerts the staff");
            check(env.tmpFiles() == 0, "no temp file after a failed upload");
            s.tick();
            check(puts.get() == 1, "no retry before the back-off ends");
            env.clock.addAndGet(60_000L);
            s.tick();
            check(puts.get() == 2 && env.notes.size() == 1, "retry after a minute, no second alert");
            // restart: the queue and the back-off survive
            OffsiteService again = env.service(factory);
            env.clock.addAndGet(60_000L);
            again.tick();
            check(puts.get() == 2, "after a restart the back-off (4 minutes) still applies");
            env.clock.addAndGet(4 * 60_000L);
            again.tick();
            check(puts.get() == 3, "retry after four minutes");
            for (int i = 3; i < dash.offsite.UploadQueue.MAX_ATTEMPTS; i++) {
                env.clock.addAndGet(7 * 3_600_000L);
                again.tick();
            }
            check(puts.get() == dash.offsite.UploadQueue.MAX_ATTEMPTS, "stops at the maximum number of tries: " + puts.get());
            check(noteContains(env, "WARNING", "retries stopped") && env.notes.size() == 2, "giving up alerts once more");
            env.clock.addAndGet(30L * 86_400_000L);
            again.tick();
            check(puts.get() == dash.offsite.UploadQueue.MAX_ATTEMPTS && Boolean.TRUE.equals(((Map<?, ?>) ((List<?>) again.status().get("queue")).get(0)).get("gaveUp")), "a given-up item is not retried by itself");
            fail.set(false);
            OffsiteService.Result r = again.uploadNowSync("root");
            check(r.ok() && Files.exists(env.nas.resolve("backup_2026-10-25_09-00-00-000.zip.dbe")) && ((Number) again.status().get("queued")).intValue() == 0, "Upload now after the fix works: " + r.message());

            // a permanent failure (bad credentials) gives up at once
            fail.set(true);
            permanent.set(true);
            puts.set(0);
            env.notes.clear();
            env.backup("2026-10-25_10-00-00-000", 2, true, 0);
            again.tick();
            check(puts.get() == 1 && Boolean.TRUE.equals(((Map<?, ?>) ((List<?>) again.status().get("queue")).get(0)).get("gaveUp")) && noteContains(env, "WARNING", "retries stopped"), "a permanent error gives up at once and says so");
            // missing local file: dropped quietly
            fail.set(false);
            Files.delete(env.backups.resolve("backup_2026-10-25_10-00-00-000.zip"));
            r = again.uploadNowSync("root");
            check(r.ok() || r.message().length() > 0, "uploading with the newest remaining backup answers");
        } finally {
            env.close();
        }
    }

    private static void intervalMode() throws Exception {
        Env env = new Env();
        try {
            OffsiteService s = env.service(null);
            check(s.savePassphrase(PASS, PASS, true, false, "root").ok(), "passphrase");
            check(s.saveSettings(env.form("enabled", "1", "mode", "interval", "interval_hours", "6"), "root").ok(), "interval mode saved");
            env.backup("2026-10-25_01-00-00-000", 1, true, -100);
            s.tick();
            check(Files.exists(env.nas.resolve("backup_2026-10-25_01-00-00-000.zip.dbe")), "first run uploads the newest backup");
            env.backup("2026-10-25_02-00-00-000", 2, true, -50);
            env.clock.addAndGet(3_600_000L);
            s.tick();
            check(!Files.exists(env.nas.resolve("backup_2026-10-25_02-00-00-000.zip.dbe")), "inside the interval nothing is uploaded");
            env.clock.addAndGet(6 * 3_600_000L);
            s.tick();
            check(Files.exists(env.nas.resolve("backup_2026-10-25_02-00-00-000.zip.dbe")), "after the interval the newest backup goes");
            check(s.uploadNowSync("root").ok(), "upload now of an already uploaded backup simply repeats it");
        } finally {
            env.close();
        }
    }

    private static void noBackupYet() throws Exception {
        Env env = new Env();
        try {
            OffsiteService s = env.service(null);
            check(s.savePassphrase(PASS, PASS, true, false, "root").ok() && s.saveSettings(env.form("enabled", "1", "test_enabled", "1"), "root").ok(), "set up");
            check(!s.uploadNow("root").ok() && s.uploadNow("root").message().contains("no local backup"), "no local backup: clear answer");
            Map<String, Object> t = s.testNowSync("root");
            check(Boolean.TRUE.equals(t.get("skipped")) && Boolean.FALSE.equals(t.get("pass")), "nothing offsite yet: the test is skipped, not failed");
            check(env.notes.isEmpty() && auditHas(env, "OFFSITE_RESTORE_TEST_SKIPPED"), "skipped does not alert");
            check(s.checkTarget("root").ok() && !Files.list(env.nas).findAny().isPresent(), "Check target writes, reads and deletes a probe");
            env.config.put("features.offsite.folder.path", env.data.resolve("x").toString());
            check(!s.checkTarget("root").ok(), "Check target reports a bad folder");
            check(s.statusLines().stream().anyMatch(l -> l.startsWith("Offsite backups: ON")), "console status lines");
        } finally {
            env.close();
        }
    }

    // ------------------------------------------------------------------ the module

    private static FeatureResponse call(OffsiteModule m, boolean admin, String method, String path, Map<String, String> query, Map<String, String> form) throws Exception {
        FeatureRequest request = new FeatureRequest(method, path, query, form, "", Map.of(), admin ? "root" : "viewer", "198.51.100.1", admin, null, "");
        for (FeatureModule.Route route : m.routes()) {
            if (route.path().equals(path) && route.methods().contains(method)) {
                return route.handler().handle(request);
            }
        }
        for (FeatureModule.ApiEndpoint e : m.apiEndpoints()) {
            if (("/" + e.path()).endsWith(path) || path.endsWith(e.path())) {
                return e.handler().handle(request);
            }
        }
        throw new AssertionError("no route " + method + " " + path);
    }

    private static void module() throws Exception {
        Env env = new Env();
        OffsiteModule module = new OffsiteModule(h -> new OffsiteService(h, OffsiteTest.CHEAP, env.clock::get, null), env.clock::get);
        try {
            check(module.id().equals("offsite") && module.navItems().size() == 1 && module.navItems().get(0).path().equals("/offsite"), "id and navigation");
            check(module.routes().stream().filter(r -> r.methods().contains("POST")).allMatch(FeatureModule.Route::mainAdminOnly), "every POST route is main-admin-only");
            check(module.routes().stream().filter(r -> r.methods().contains("GET")).noneMatch(FeatureModule.Route::mainAdminOnly) && module.routes().size() == 10, "pages readable with the backup right");
            check(module.backgroundJobs().size() == 1 && module.backgroundJobs().get(0).periodMillis() >= 1000 && module.dashboardCards().size() == 1 && !module.translations().isEmpty(), "job, card and texts");
            // registry validation accepts the module and the production list contains it
            FeatureRegistry reg = new FeatureRegistry(List.of(() -> new OffsiteModule(h -> new OffsiteService(h, OffsiteTest.CHEAP, env.clock::get, null), env.clock::get)), n -> false);
            check(reg.entries().stream().allMatch(e -> e.state() != FeatureRegistry.State.DISABLED), "the registry accepts the module's declaration");
            module.onEnable(env.host);
            check(OffsiteService.Holder.current() == module.service(), "the service is installed for the console and MCP");

            String html = call(module, true, "GET", "/offsite", Map.of(), Map.of()).body();
            check(html.contains("Save settings") && html.contains("Passphrase") && html.contains("Recover without this panel") && html.contains("Decrypt.java"), "admin sees the settings and the recovery section");
            html = call(module, false, "GET", "/offsite", Map.of(), Map.of()).body();
            check(!html.contains("Save settings") && !html.contains("name=\"passphrase\"") && html.contains("Only the main admin"), "others see the status only");

            // credentials: S3 target saved through the form
            Map<String, String> form = env.form("target", "s3", "s3_endpoint", "http://127.0.0.1:9", "s3_region", "us-east-1", "s3_bucket", "testbucket", "s3_access_key", "AKIAEXAMPLE12345678",
                    "s3_secret", S3_SECRET, "s3_path_style", "1");
            FeatureResponse r = call(module, true, "POST", "/offsite/save", Map.of(), form);
            check(r.status() == 302 || r.status() == 303 || r.body().contains("/offsite?msg="), "save redirects back");
            check(String.valueOf(env.config.get("features.offsite.target")).equals("s3") && env.config.get("features.offsite.s3.access-key").equals("AKIAEXAMPLE12345678"), "settings saved");
            check(!env.config.values().stream().anyMatch(v -> String.valueOf(v).contains(S3_SECRET)), "the secret key is not in config.yml");
            String secrets = Files.readString(env.data.resolve("features/offsite/offsite-secrets.json"));
            check(!secrets.contains(S3_SECRET) && secrets.contains("s3-secret"), "the secret key is stored encrypted");
            html = call(module, true, "GET", "/offsite", Map.of(), Map.of()).body();
            check(!html.contains(S3_SECRET) && html.contains("AKIA••••5678"), "the page shows the access key masked and never the secret");
            check(!html.contains("AKIAEXAMPLE12345678"), "the full access key is not on the status part either");
            // saving with an empty secret keeps the stored one
            form.put("s3_secret", "");
            call(module, true, "POST", "/offsite/save", Map.of(), form);
            check(module.service().store().secret(OffsiteStore.S3_SECRET).equals(S3_SECRET), "an empty secret field keeps the stored secret");
            // the secret text never in status JSON
            String json = call(module, true, "GET", "/api/offsite/status", Map.of(), Map.of()).body();
            check(json.contains("\"targetLabel\":\"S3-compatible storage\"") && !json.contains(S3_SECRET) && !json.contains("AKIAEXAMPLE12345678"), "status JSON without credentials");
            // refusals
            r = call(module, true, "POST", "/offsite/save", Map.of(), env.form("target", "s3", "s3_endpoint", "http://example.com", "s3_region", "us-east-1", "s3_bucket", "testbucket",
                    "s3_access_key", "AKIAEXAMPLE12345678", "s3_secret", "xxxxxxxxxxxx"));
            check(r.body().contains("e=1") && r.body().contains("https"), "an insecure public endpoint is refused: " + r.body());
            r = call(module, true, "POST", "/offsite/passphrase", Map.of(), Map.of("passphrase", PASS, "passphrase2", PASS));
            check(r.body().contains("e=1") && r.body().contains("stored"), "the passphrase confirmation is enforced by the route");
            r = call(module, true, "POST", "/offsite/passphrase", Map.of(), Map.of("passphrase", PASS, "passphrase2", PASS, "stored", "1"));
            check(!r.body().contains("e=1"), "passphrase saved through the route");
            html = call(module, true, "GET", "/offsite", Map.of(), Map.of()).body();
            check(!html.contains(PASS) && html.contains(String.valueOf(module.service().status().get("fingerprint"))), "the page shows the fingerprint, never the passphrase");
            check(!env.everythingSaid().contains(PASS) && !env.everythingSaid().contains(S3_SECRET), "no credential in audit or alerts");
            check(env.audit.stream().anyMatch(a -> a.startsWith("OFFSITE_SETTINGS_SAVED|")) && env.audit.stream().anyMatch(a -> a.startsWith("OFFSITE_PASSPHRASE_SET|")), "changes are audited");
            // the setup guide: leads until the first use, for the main admin only, without credentials on any step
            check(call(module, true, "GET", "/offsite", Map.of(), Map.of()).body().contains("Setup steps") && !call(module, false, "GET", "/offsite", Map.of("step", "details"), Map.of()).body().contains("Setup steps"), "the guide is for the main admin");
            for (String step : List.of("why", "where", "details", "passphrase", "plan", "test", "on")) {
                for (String target : List.of("folder", "s3", "drive", "<x>")) {
                    String guide = call(module, true, "GET", "/offsite", Map.of("step", step, "target", target, "provider", "<x>"), Map.of()).body();
                    check(guide.contains("Setup steps") && !guide.contains(PASS) && !guide.contains(S3_SECRET) && !guide.contains("AKIAEXAMPLE12345678") && !guide.contains("<x>"), "guide step " + step + " without credentials or raw input");
                }
            }
            check(call(module, true, "GET", "/offsite", Map.of("step", "details", "target", "drive", "way", "service"), Map.of()).body().contains("only works with Google Workspace"), "the service account guide warns before the first step");
            r = call(module, true, "POST", "/offsite/check", Map.of(), Map.of("guide", "test"));
            check(r.body().contains("/offsite?step=test") && call(module, true, "GET", "/offsite", Map.of("step", "test"), Map.of()).body().contains("What to do now"), "a failed check returns to the guide with advice");
            check(!call(module, true, "GET", "/api/offsite/status", Map.of(), Map.of()).body().contains("target check failed"), "the last check is not part of the status");
            Map<String, String> bad = env.form("target", "folder", "folder_path", "relative");
            bad.put("guide", "details");
            check(call(module, true, "POST", "/offsite/save", Map.of(), bad).body().contains("step=details&e=1"), "a refused guide form stays on its step");
            bad.put("guide", "//evil");
            check(!call(module, true, "POST", "/offsite/save", Map.of(), bad).body().contains("evil"), "an unknown step is ignored");
            check(DriveTarget.folderId("https://drive.google.com/drive/u/0/folders/1AbCdEfGhIjKlMn?usp=sharing").equals("1AbCdEfGhIjKlMn")
                    && DriveTarget.folderId(" 1AbCdEfGhIjKlMn ").equals("1AbCdEfGhIjKlMn") && DriveTarget.folderProblem(DriveTarget.folderId("https://evil.test/folders/1AbCdEfGhIjKlMn")) != null, "a Drive address becomes the folder id");
            // recovery tool
            FeatureResponse tool = call(module, false, "GET", "/offsite/decrypt-tool", Map.of(), Map.of());
            check(tool.body().contains("public class Decrypt") && tool.body().contains("DASHENC1"), "the decryptor is served");
            // rate limit on the expensive actions
            int refused = 0;
            for (int i = 0; i < 30; i++) {
                if (call(module, true, "POST", "/offsite/check", Map.of(), Map.of()).body().contains("Too+many")) {
                    refused++;
                }
            }
            check(refused >= 5, "the actions are rate limited");
            env.clock.addAndGet(11 * 60_000L);
            check(!call(module, true, "POST", "/offsite/check", Map.of(), Map.of()).body().contains("Too+many"), "the limit is a window");
            // dashboard card
            String card = module.dashboardCards().get(0).html().get();
            check(card.contains("Off") && card.contains("S3-compatible storage") && !card.contains(S3_SECRET), "dashboard card");

            String row = dash.offsite.OffsiteUi.backupsPanelRow(true);
            check(row.contains("Offsite copy") && row.contains("href=\"/offsite\"") && !row.contains(S3_SECRET) && dash.offsite.OffsiteUi.backupsPanelRow(false).isEmpty(), "status row on the Backups page");

            // MCP tools
            List<McpTool> tools = OffsiteMcpTools.tools();
            McpTool status = tools.stream().filter(t -> t.name().equals("offsite_status")).findFirst().orElseThrow();
            McpTool testTool = tools.stream().filter(t -> t.name().equals("offsite_test")).findFirst().orElseThrow();
            check(status.readOnly() && status.scope() == ApiScope.READ_BACKUPS && status.permissions().equals(List.of("dash.web.backups.read")), "offsite_status is read-only on read:backups");
            check(!testTool.readOnly() && testTool.scope() == ApiScope.WRITE_BACKUPS && testTool.permissions().equals(List.of("dash.web.backups.create")), "offsite_test is a write tool on write:backups");
            check(dash.mcp.McpStandardTools.all().stream().anyMatch(t -> t.name().equals("offsite_status")) && dash.mcp.McpStandardTools.all().stream().anyMatch(t -> t.name().equals("offsite_test")), "both tools are in the standard catalog");
            ApiKey key = new ApiKey("id1", "hash", "ai", Set.of(ApiScope.READ_BACKUPS, ApiScope.WRITE_BACKUPS), 0, 0, false, 0, "root", "dash_pat_", List.of(), 0, "", 0);
            McpToolContext ctx = new McpToolContext(key, "127.0.0.1", null);
            McpResult res = status.executor().run(ctx, Map.of());
            check(!res.error() && res.text().contains("\"fingerprint\"") && !res.text().contains(S3_SECRET) && !res.text().contains(PASS) && !res.text().contains("AKIAEXAMPLE12345678"), "offsite_status answers without credentials");
            res = testTool.executor().run(ctx, Map.of());
            check(res.error() || res.text().length() > 0, "offsite_test answers: " + res.text());
            module.onDisable();
            check(OffsiteService.Holder.current() == null, "uninstalled on disable");
            res = status.executor().run(ctx, Map.of());
            check(res.error(), "without a running service the tool reports it");
        } finally {
            module.onDisable();
            env.close();
        }
        mcpRateLimit();
    }

    private static void mcpRateLimit() throws Exception {
        Env env = new Env();
        OffsiteModule module = new OffsiteModule(h -> new OffsiteService(h, OffsiteTest.CHEAP, env.clock::get, null), env.clock::get);
        try {
            module.onEnable(env.host);
            McpTool testTool = OffsiteMcpTools.tools().stream().filter(t -> t.name().equals("offsite_test")).findFirst().orElseThrow();
            ApiKey key = new ApiKey("id1", "hash", "ai", Set.of(ApiScope.WRITE_BACKUPS), 0, 0, false, 0, "root", "dash_pat_", List.of(), 0, "", 0);
            int errors = 0;
            for (int i = 0; i < 6; i++) {
                McpResult res = testTool.executor().run(new McpToolContext(key, "127.0.0.1", null), Map.of());
                if (res.error() && res.text().contains("Rate limit")) {
                    errors++;
                }
            }
            check(errors >= 3, "offsite_test is rate limited through MCP (at least 3 of 6 calls refused): " + errors);
        } finally {
            module.onDisable();
            env.close();
        }
    }
}
