package dash.offsite;

import dash.feature.FeatureHost;
import dash.feature.FeatureModule;
import dash.feature.FeatureRequest;
import dash.feature.FeatureResponse;
import dash.web.M3;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.function.Function;
import java.util.function.LongSupplier;

/**
 * "Offsite backups": encrypted copies of the server backups on S3-compatible storage, Google Drive or a NAS folder, with a
 * retry queue, retention and an automatic restore test. The page is visible with the backup read right; everything that
 * changes something (settings, credentials, passphrase, upload, test) is main-admin only. Credentials are never shown. The
 * engine is {@link OffsiteService}; this class is the web side. Platform free.
 */
public final class OffsiteModule implements FeatureModule {
    public static final String ID = "offsite";
    public static final String PAGE = "/offsite";
    private static final String READ = "dash.web.backups.read";
    private static final String WRITE = "dash.web.settings.write";
    private static final String RUN = "dash.web.backups.create";
    private static final DateTimeFormatter STAMP = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm 'UTC'").withZone(ZoneOffset.UTC);

    private final Function<FeatureHost, OffsiteService> serviceFactory;
    private final LongSupplier clock;
    private final Limiter limiter;
    private volatile FeatureHost host;
    private volatile OffsiteService service;

    public OffsiteModule() {
        this(h -> new OffsiteService(h, OffsiteCrypto.Params.production(), System::currentTimeMillis, null), System::currentTimeMillis);
    }

    public OffsiteModule(Function<FeatureHost, OffsiteService> serviceFactory, LongSupplier clock) {
        this.serviceFactory = serviceFactory;
        this.clock = clock;
        this.limiter = new Limiter(20, 10 * 60_000L, clock);
    }

    @Override
    public String id() {
        return ID;
    }

    @Override
    public String displayName() {
        return "Offsite backups";
    }

    public OffsiteService service() {
        return service;
    }

    @Override
    public void onEnable(FeatureHost host) {
        this.host = host;
        OffsiteService s = serviceFactory.apply(host);
        s.start();
        this.service = s;
        OffsiteService.Holder.install(s);
    }

    @Override
    public void onDisable() {
        OffsiteService s = service;
        if (s != null) {
            OffsiteService.Holder.uninstall(s);
            s.stop();
        }
    }

    @Override
    public List<Route> routes() {
        return List.of(
                Route.get(PAGE, READ, this::page),
                Route.get(PAGE + "/decrypt-tool", READ, this::decryptTool),
                Route.post(PAGE + "/save", WRITE, this::save).adminOnly(),
                Route.post(PAGE + "/passphrase", WRITE, this::passphrase).adminOnly(),
                Route.post(PAGE + "/check", WRITE, this::check).adminOnly(),
                Route.post(PAGE + "/upload", RUN, this::upload).adminOnly(),
                Route.post(PAGE + "/test", RUN, this::test).adminOnly());
    }

    @Override
    public List<ApiEndpoint> apiEndpoints() {
        return List.of(ApiEndpoint.get("status", READ, r -> {
            OffsiteService s = service;
            return s == null ? FeatureResponse.error(503, "Not running")
                    : FeatureResponse.json(dash.mcp.McpJson.write(s.status()));
        }));
    }

    @Override
    public List<NavItem> navItems() {
        return List.of(NavItem.of("Offsite backups", PAGE, "cloud_upload", READ).inGroup("Server"));
    }

    @Override
    public List<DashboardCard> dashboardCards() {
        return List.of(new DashboardCard("offsite", "Offsite backups", "cloud_upload", READ, this::card));
    }

    @Override
    public List<BackgroundJob> backgroundJobs() {
        return List.of(new BackgroundJob("offsite", 30_000L, 20_000L, h -> {
            OffsiteService s = service;
            if (s != null) {
                s.tick();
            }
        }));
    }

    @Override
    public List<String> translations() {
        return TEXTS;
    }

    // ------------------------------------------------------------------ actions

    private FeatureResponse back(OffsiteService.Result r) {
        return FeatureResponse.redirect(PAGE + "?msg=" + java.net.URLEncoder.encode(r.message(), StandardCharsets.UTF_8) + (r.ok() ? "" : "&e=1"));
    }

    private OffsiteService.Result unavailable() {
        return new OffsiteService.Result(false, "Offsite backups are not running.");
    }

    private FeatureResponse save(FeatureRequest r) {
        OffsiteService s = service;
        if (s == null) {
            return back(unavailable());
        }
        return back(s.saveSettings(r.formParams(), r.user()));
    }

    private FeatureResponse passphrase(FeatureRequest r) {
        OffsiteService s = service;
        if (s == null) {
            return back(unavailable());
        }
        if (!limiter.allow()) {
            return back(new OffsiteService.Result(false, "Too many attempts. Wait a few minutes."));
        }
        return back(s.savePassphrase(r.form("passphrase"), r.form("passphrase2"), "1".equals(r.form("stored")), "1".equals(r.form("replace")), r.user()));
    }

    private FeatureResponse check(FeatureRequest r) {
        OffsiteService s = service;
        if (s == null) {
            return back(unavailable());
        }
        if (!limiter.allow()) {
            return back(new OffsiteService.Result(false, "Too many attempts. Wait a few minutes."));
        }
        return back(s.checkTarget(r.user()));
    }

    private FeatureResponse upload(FeatureRequest r) {
        OffsiteService s = service;
        if (s == null) {
            return back(unavailable());
        }
        if (!limiter.allow()) {
            return back(new OffsiteService.Result(false, "Too many attempts. Wait a few minutes."));
        }
        host.audit("OFFSITE_UPLOAD_REQUESTED", "manual", r.user(), r.clientIp());
        return back(s.uploadNow(r.user()));
    }

    private FeatureResponse test(FeatureRequest r) {
        OffsiteService s = service;
        if (s == null) {
            return back(unavailable());
        }
        if (!limiter.allow()) {
            return back(new OffsiteService.Result(false, "Too many attempts. Wait a few minutes."));
        }
        host.audit("OFFSITE_TEST_REQUESTED", "manual", r.user(), r.clientIp());
        return back(s.testNow(r.user()));
    }

    private FeatureResponse decryptTool(FeatureRequest r) {
        try (InputStream in = OffsiteModule.class.getResourceAsStream("/offsite/Decrypt.java")) {
            if (in == null) {
                return FeatureResponse.error(404, "The tool is not part of this build.");
            }
            return FeatureResponse.text(new String(in.readAllBytes(), StandardCharsets.UTF_8))
                    .withHeader("Content-Disposition", "attachment; filename=\"Decrypt.java\"");
        } catch (IOException ex) {
            return FeatureResponse.error(500, "The tool could not be read.");
        }
    }

    // ------------------------------------------------------------------ page

    private static String time(Object millis) {
        return millis instanceof Number n && n.longValue() > 0 ? STAMP.format(Instant.ofEpochMilli(n.longValue())) : "never";
    }

    private static String size(long bytes) {
        if (bytes < 1024) {
            return bytes + " B";
        }
        double v = bytes / 1024d;
        String[] units = {"KiB", "MiB", "GiB", "TiB"};
        int i = 0;
        while (v >= 1024 && i < units.length - 1) {
            v /= 1024d;
            i++;
        }
        return String.format(java.util.Locale.ROOT, "%.1f %s", v, units[i]);
    }

    @SuppressWarnings("unchecked")
    private static Map<String, Object> map(Object o) {
        return o instanceof Map<?, ?> m ? (Map<String, Object>) m : null;
    }

    private FeatureResponse page(FeatureRequest r) {
        OffsiteService s = service;
        if (s == null) {
            return FeatureResponse.page("Offsite backups", M3.banner("info", "This page is not available right now.", "info"));
        }
        Map<String, Object> st = s.status();
        boolean admin = r.isMainAdmin();
        StringBuilder html = new StringBuilder("<div style=\"display:flex;flex-direction:column;gap:16px;max-width:900px\">");
        String msg = r.query("msg");
        if (msg != null && !msg.isBlank()) {
            boolean err = r.query("e") != null;
            html.append(M3.banner(err ? "error" : "check_circle", M3.esc(msg.length() > 400 ? msg.substring(0, 400) : msg), err ? "err" : "ok"));
        }
        html.append(summary(st));
        if (admin) {
            html.append(actions(st));
        }
        html.append(testSection(st));
        html.append(queueSection(st));
        if (admin) {
            html.append(passphraseSection(st));
            html.append(settingsSection(st, s.settings()));
        } else {
            html.append(M3.banner("lock", "Only the main admin can change the offsite settings, the passphrase and the credentials.", "info"));
        }
        html.append(recoverySection());
        return FeatureResponse.page("Offsite backups", html.append("</div>").toString());
    }

    private String summary(Map<String, Object> st) {
        boolean on = Boolean.TRUE.equals(st.get("enabled"));
        boolean ready = Boolean.TRUE.equals(st.get("configured"));
        StringBuilder b = new StringBuilder();
        b.append("<div style=\"color:var(--onv);font-size:14px\">Backups are encrypted on this server with your passphrase before they leave it, then copied to a place outside this machine. A restore test downloads the newest copy and proves that it can be opened.</div>");
        b.append(M3.row("cloud_upload", "Offsite copy", M3.esc(String.valueOf(st.get("targetLabel"))) + (String.valueOf(st.get("targetDetail")).isEmpty() ? "" : " &middot; " + M3.esc(String.valueOf(st.get("targetDetail")))),
                M3.chip(on ? (ready ? "On" : "On, not ready") : "Off", on && ready ? "ok" : on ? "warn" : "neutral"), null));
        if (!String.valueOf(st.get("problem")).isEmpty()) {
            b.append(M3.row("info", "Not ready", M3.esc(String.valueOf(st.get("problem"))), null, null));
        }
        Map<String, Object> up = map(st.get("lastUpload"));
        if (up == null) {
            b.append(M3.row("history", "Last upload", "No upload yet.", M3.chip("None", "neutral"), null));
        } else {
            boolean ok = Boolean.TRUE.equals(up.get("ok"));
            b.append(M3.row("history", "Last upload", M3.esc(String.valueOf(up.get("message"))) + " &middot; " + M3.esc(time(up.get("time"))),
                    M3.chip(ok ? "OK" : "Failed", ok ? "ok" : "err"), null));
        }
        Map<String, Object> remote = map(st.get("remote"));
        b.append(M3.row("inventory_2", "Copies offsite", st.get("uploaded") + " upload(s) recorded"
                + (remote == null ? "" : " &middot; " + remote.get("count") + " object(s), " + M3.esc(size(((Number) remote.get("bytes")).longValue())) + " after the last cleanup")
                + " &middot; keep last " + st.get("keepLast") + ", keep days " + st.get("keepDays"), null, null));
        if (!String.valueOf(st.get("activity")).isEmpty()) {
            b.append(M3.banner("sync", M3.esc(String.valueOf(st.get("activity"))) + "... reload this page to see the result.", "info"));
        }
        return M3.section("cloud_upload", "Offsite backups", M3.chip(on ? "On" : "Off", on && ready ? "ok" : "neutral"), b.toString());
    }

    private String actions(Map<String, Object> st) {
        StringBuilder b = new StringBuilder("<div style=\"display:flex;gap:8px;flex-wrap:wrap\">");
        b.append(postButton("/upload", "filled", "cloud_upload", "Upload newest backup now", null));
        b.append(postButton("/test", "tonal", "fact_check", "Test now", null));
        b.append(postButton("/check", "outline", "network_check", "Check target", null));
        b.append("</div><div style=\"font-size:13px;color:var(--onv)\">\"Check target\" writes, reads back and deletes a tiny test object. \"Test now\" downloads the newest offsite backup, decrypts it, unpacks it into a temporary folder and checks it; the live server is not touched.</div>");
        return M3.section("play_circle", "Run now", null, b.toString());
    }

    private static String postButton(String path, String kind, String icon, String label, String confirm) {
        return "<form action=\"" + PAGE + path + "\" method=\"post\" style=\"margin:0\">" + M3.button(kind, icon, label, confirm) + "</form>";
    }

    @SuppressWarnings("unchecked")
    private String testSection(Map<String, Object> st) {
        StringBuilder b = new StringBuilder();
        Map<String, Object> t = map(st.get("lastTest"));
        boolean enabled = Boolean.TRUE.equals(st.get("testEnabled"));
        if (t == null) {
            b.append(M3.empty("fact_check", "No restore test yet", "Switch the automatic test on in the settings or press Test now."));
        } else {
            boolean pass = Boolean.TRUE.equals(t.get("pass"));
            boolean skipped = Boolean.TRUE.equals(t.get("skipped"));
            b.append(M3.banner(pass ? "check_circle" : skipped ? "info" : "error",
                    pass ? "The offsite copy can be restored. Tested " + M3.esc(time(t.get("time"))) + " in " + t.get("durationMs") + " ms (" + M3.esc(String.valueOf(t.get("trigger"))) + ")."
                            : skipped ? "The test was skipped: " + M3.esc(time(t.get("time"))) : "The restore test FAILED " + M3.esc(time(t.get("time"))) + ". Your offsite copy may be unusable.",
                    pass ? "ok" : skipped ? "info" : "err"));
            if (!String.valueOf(t.get("object")).isEmpty()) {
                b.append("<div style=\"font-size:13px;color:var(--onv)\">Object: ").append(M3.esc(String.valueOf(t.get("object")))).append("</div>");
            }
            if (t.get("steps") instanceof List<?> steps) {
                for (Object o : steps) {
                    Map<String, Object> step = map(o);
                    if (step == null) {
                        continue;
                    }
                    boolean ok = Boolean.TRUE.equals(step.get("ok"));
                    b.append(M3.row(ok ? "check_circle" : "cancel", M3.esc(String.valueOf(step.get("name"))), M3.esc(String.valueOf(step.get("detail"))),
                            M3.chip(ok ? "OK" : "Failed", ok ? "ok" : "err"), null));
                }
            }
        }
        if (enabled && st.get("nextTestAt") instanceof Number n) {
            b.append("<div style=\"font-size:13px;color:var(--onv)\">Next automatic test: ").append(M3.esc(time(n))).append("</div>");
        }
        return M3.section("fact_check", "Restore test", M3.chip(enabled ? "Automatic: every " + st.get("testIntervalDays") + " day(s)" : "Automatic: off", enabled ? "ok" : "neutral"), b.toString());
    }

    private String queueSection(Map<String, Object> st) {
        List<?> items = st.get("queue") instanceof List<?> l ? l : List.of();
        if (items.isEmpty()) {
            return "";
        }
        StringBuilder b = new StringBuilder();
        for (Object o : items) {
            Map<String, Object> i = map(o);
            if (i == null) {
                continue;
            }
            boolean gaveUp = Boolean.TRUE.equals(i.get("gaveUp"));
            long attempts = ((Number) i.get("attempts")).longValue();
            String sub = attempts == 0 ? "Waiting for its turn" : "Failed " + attempts + " time(s): " + M3.esc(String.valueOf(i.get("lastError")))
                    + (gaveUp ? "" : " &middot; next try " + M3.esc(time(i.get("nextAt"))));
            b.append(M3.row("schedule_send", M3.esc(String.valueOf(i.get("backup"))), sub, M3.chip(gaveUp ? "Given up" : attempts == 0 ? "Queued" : "Retrying", gaveUp ? "err" : attempts == 0 ? "info" : "warn"), null));
        }
        return M3.section("schedule_send", "Upload queue", M3.chip(items.size() + " waiting", "neutral"), b.toString());
    }

    private String passphraseSection(Map<String, Object> st) {
        boolean set = Boolean.TRUE.equals(st.get("passphraseSet"));
        StringBuilder b = new StringBuilder();
        b.append("<div style=\"color:var(--onv);font-size:14px\">The passphrase protects every offsite backup. It is stored encrypted in this panel and is never shown again. <b>Without it the offsite backups cannot be opened</b>, by this panel or by anybody else. Keep a copy in a password manager or on paper, outside this server.</div>");
        if (set) {
            b.append(M3.row("fingerprint", "Key fingerprint", "<code style=\"user-select:all\">" + M3.esc(String.valueOf(st.get("fingerprint"))) + "</code> &middot; compare it with the note you made", M3.chip("Set", "ok"), null));
        } else {
            b.append(M3.row("key_off", "No passphrase yet", "Set one before switching offsite backups on.", M3.chip("Missing", "warn"), null));
        }
        b.append("<form action=\"" + PAGE + "/passphrase\" method=\"post\" autocomplete=\"off\" style=\"display:flex;flex-direction:column;gap:12px;margin:0\">")
                .append(M3.field(set ? "New passphrase" : "Passphrase (12 characters or more)", "<input name=\"passphrase\" type=\"password\" autocomplete=\"new-password\" minlength=\"12\" maxlength=\"256\" required>", "var(--scl)"))
                .append(M3.field("Repeat the passphrase", "<input name=\"passphrase2\" type=\"password\" autocomplete=\"new-password\" minlength=\"12\" maxlength=\"256\" required>", "var(--scl)"))
                .append("<label style=\"display:flex;gap:8px;align-items:flex-start;font-size:14px\"><input type=\"checkbox\" name=\"stored\" value=\"1\" required style=\"margin-top:4px\"> I stored my passphrase elsewhere (password manager or paper), not only on this server.</label>");
        if (set) {
            b.append("<label style=\"display:flex;gap:8px;align-items:flex-start;font-size:14px\"><input type=\"checkbox\" name=\"replace\" value=\"1\" style=\"margin-top:4px\"> Replace the current passphrase. Older offsite backups stay encrypted with the old one and need it to be opened.</label>");
        }
        b.append("<div>").append(M3.button("filled", "key", set ? "Replace passphrase" : "Save passphrase", null)).append("</div></form>");
        return M3.section("key", "Passphrase", M3.chip(set ? "Set" : "Missing", set ? "ok" : "warn"), b.toString());
    }

    private static String input(String name, String value, String attrs) {
        return "<input name=\"" + name + "\" value=\"" + M3.esc(value) + "\" autocomplete=\"off\" spellcheck=\"false\" " + (attrs == null ? "" : attrs) + ">";
    }

    private static String select(String name, String current, String[][] options) {
        StringBuilder b = new StringBuilder("<select name=\"" + name + "\">");
        for (String[] o : options) {
            b.append("<option value=\"").append(M3.esc(o[0])).append("\"").append(o[0].equals(current) ? " selected" : "").append(">").append(M3.esc(o[1])).append("</option>");
        }
        return b.append("</select>").toString();
    }

    private static String check(String name, boolean on, String label) {
        return "<label style=\"display:flex;gap:8px;align-items:center;font-size:14px\"><input type=\"checkbox\" name=\"" + name + "\" value=\"1\"" + (on ? " checked" : "") + "> " + M3.esc(label) + "</label>";
    }

    private String settingsSection(Map<String, Object> st, OffsiteSettings s) {
        OffsiteStore store = service.store();
        boolean s3Secret = store.hasSecret(OffsiteStore.S3_SECRET);
        boolean driveKey = store.hasSecret(OffsiteStore.DRIVE_KEY);
        String bg = "var(--scl)";
        StringBuilder f = new StringBuilder("<form action=\"" + PAGE + "/save\" method=\"post\" autocomplete=\"off\" style=\"display:flex;flex-direction:column;gap:14px;margin:0\">");
        f.append(check("enabled", s.enabled(), "Offsite backups are on"));
        f.append(M3.field("Where do the backups go?", select("target", s.target(), new String[][] {{"", "Choose..."}, {"folder", "Local or NAS folder"}, {"s3", "S3-compatible storage (AWS S3, Backblaze B2, Wasabi, MinIO)"}, {"drive", "Google Drive (service account)"}}), bg));
        f.append("<div style=\"font-weight:600\">Folder</div>")
                .append(M3.field("Absolute folder path (outside the panel data folder)", input("folder_path", s.folderPath(), "maxlength=\"400\""), bg));
        f.append("<div style=\"font-weight:600\">S3-compatible storage</div>")
                .append(M3.field("Endpoint, for example https://s3.eu-central-1.amazonaws.com", input("s3_endpoint", s.s3Endpoint(), "maxlength=\"200\""), bg))
                .append(M3.field("Region", input("s3_region", s.s3Region(), "maxlength=\"40\""), bg))
                .append(M3.field("Bucket", input("s3_bucket", s.s3Bucket(), "maxlength=\"63\""), bg))
                .append(M3.field("Prefix (optional, like a folder)", input("s3_prefix", s.s3Prefix(), "maxlength=\"200\""), bg))
                .append(M3.field("Access key" + (s.s3AccessKey().isEmpty() ? "" : " (now " + OffsiteSettings.mask(s.s3AccessKey()) + ", leave empty to keep)"), input("s3_access_key", "", "maxlength=\"128\" placeholder=\"" + M3.esc(OffsiteSettings.mask(s.s3AccessKey())) + "\""), bg))
                .append(M3.field("Secret key" + (s3Secret ? " (stored, leave empty to keep)" : ""), "<input name=\"s3_secret\" type=\"password\" autocomplete=\"new-password\" maxlength=\"256\" placeholder=\"" + (s3Secret ? "••••••••" : "") + "\">", bg))
                .append(check("s3_path_style", s.s3PathStyle(), "Path-style addressing (needed for MinIO and most self-hosted storage)"));
        f.append("<div style=\"font-weight:600\">Google Drive</div>")
                .append(M3.field("Folder id (the last part of the folder URL)", input("drive_folder_id", s.driveFolderId(), "maxlength=\"100\""), bg))
                .append(M3.field("Service account key file (JSON)" + (driveKey ? " (stored, leave empty to keep)" : ""), "<textarea name=\"drive_key\" rows=\"4\" autocomplete=\"off\" spellcheck=\"false\" placeholder=\"" + (driveKey ? "•••• stored ••••" : "{ \"type\": \"service_account\", ... }") + "\"></textarea>", bg))
                .append("<div style=\"font-size:12px;color:var(--onv)\">A service account has no storage space of its own: use a folder on a shared drive, or one shared with the account. The key is stored encrypted and never shown.</div>");
        f.append("<div style=\"font-weight:600\">When and how long</div>")
                .append(M3.field("Upload", select("mode", s.mode(), new String[][] {{"after-backup", "After every successful backup"}, {"interval", "On a schedule (newest backup every N hours)"}}), bg))
                .append(M3.field("Hours between uploads (schedule mode)", input("interval_hours", String.valueOf(s.intervalHours()), "type=\"number\" min=\"1\" max=\"168\""), bg))
                .append(M3.field("Keep the newest N copies (0 = no limit)", input("keep_last", String.valueOf(s.keepLast()), "type=\"number\" min=\"0\" max=\"365\""), bg))
                .append(M3.field("Also keep copies younger than N days (0 = off)", input("keep_days", String.valueOf(s.keepDays()), "type=\"number\" min=\"0\" max=\"3650\""), bg))
                .append(M3.field("Bandwidth cap in KB/s (0 = unlimited)", input("bandwidth_kbps", String.valueOf(s.bandwidthKbps()), "type=\"number\" min=\"0\" max=\"1000000\""), bg))
                .append(check("notify_on_failure", s.notifyOnFailure(), "Alert the staff (Discord audit webhook and in-game) when an upload or a restore test fails"));
        f.append("<div style=\"font-weight:600\">Automatic restore test</div>")
                .append(check("test_enabled", s.testEnabled(), "Test the newest offsite backup automatically"))
                .append(M3.field("Every N days", input("test_interval_days", String.valueOf(s.testIntervalDays()), "type=\"number\" min=\"1\" max=\"90\""), bg))
                .append(M3.field("Temporary disk limit in MB (the test needs about twice the size of the backup)", input("test_disk_limit_mb", String.valueOf(s.testDiskLimitMb()), "type=\"number\" min=\"64\" max=\"1048576\""), bg));
        f.append("<div>").append(M3.button("filled", "save", "Save settings", null)).append("</div></form>");
        return M3.section("tune", "Settings", null, f.toString());
    }

    private String recoverySection() {
        StringBuilder b = new StringBuilder();
        b.append("<div style=\"color:var(--onv);font-size:14px\">Offsite files end in <code>.zip.dbe</code>. You can open them without this panel: download the single-file decryptor, install any Java 11 or newer, and run:</div>");
        b.append("<pre style=\"margin:0;padding:12px 14px;border-radius:16px;background:var(--bg);overflow-x:auto;font-size:13px\"><code>java Decrypt.java backup_2026-01-01_12-00-00-000.zip.dbe \"your passphrase\"</code></pre>");
        b.append("<div style=\"font-size:13px;color:var(--onv)\">The result is the normal backup .zip. Use <code>-</code> instead of the passphrase to be asked on the console, or set <code>DASH_OFFSITE_PASSPHRASE</code>.</div>");
        b.append("<div>").append(M3.linkButton("tonal", "download", "Download Decrypt.java", PAGE + "/decrypt-tool", "download")).append("</div>");
        return M3.section("lock_open", "Recover without this panel", null, b.toString());
    }

    private String card() {
        OffsiteService s = service;
        if (s == null) {
            return "<div>Not running.</div>";
        }
        Map<String, Object> st = s.status();
        boolean on = Boolean.TRUE.equals(st.get("enabled"));
        Map<String, Object> up = map(st.get("lastUpload"));
        Map<String, Object> t = map(st.get("lastTest"));
        StringBuilder b = new StringBuilder("<div style=\"display:flex;flex-direction:column;gap:8px\">");
        b.append("<div style=\"display:flex;gap:6px;flex-wrap:wrap\">").append(M3.chip(on ? "On" : "Off", on ? "ok" : "neutral"));
        if (up != null) {
            b.append(M3.chip(Boolean.TRUE.equals(up.get("ok")) ? "Last upload OK" : "Last upload failed", Boolean.TRUE.equals(up.get("ok")) ? "ok" : "err"));
        }
        if (t != null && !Boolean.TRUE.equals(t.get("skipped"))) {
            b.append(M3.chip(Boolean.TRUE.equals(t.get("pass")) ? "Restore test passed" : "Restore test FAILED", Boolean.TRUE.equals(t.get("pass")) ? "ok" : "err"));
        }
        b.append("</div>");
        b.append("<div style=\"font-size:13px;color:var(--onv)\">").append(M3.esc(String.valueOf(st.get("targetLabel")))).append(up == null ? "" : " &middot; " + M3.esc(time(up.get("time"))))
                .append("</div><a href=\"").append(PAGE).append("\" data-m3-soft style=\"font-size:13px;color:var(--p)\">Open offsite backups</a></div>");
        return b.toString();
    }

    // ------------------------------------------------------------------ rate limit

    static final class Limiter {
        private final int max;
        private final long windowMillis;
        private final LongSupplier clock;
        private final ArrayDeque<Long> hits = new ArrayDeque<>();

        Limiter(int max, long windowMillis, LongSupplier clock) {
            this.max = max;
            this.windowMillis = windowMillis;
            this.clock = clock;
        }

        synchronized boolean allow() {
            long now = clock.getAsLong();
            while (!hits.isEmpty() && now - hits.peekFirst() >= windowMillis) {
                hits.pollFirst();
            }
            if (hits.size() >= max) {
                return false;
            }
            hits.addLast(now);
            return true;
        }
    }

    private static final List<String> TEXTS = new ArrayList<>(List.of(
            "Offsite backups", "Offsite copy", "Last upload", "Copies offsite", "Run now", "Upload newest backup now", "Test now", "Check target",
            "Restore test", "No restore test yet", "Upload queue", "Passphrase", "Key fingerprint", "Settings", "Recover without this panel",
            "Save passphrase", "Replace passphrase", "Save settings", "Download Decrypt.java", "Not ready", "On, not ready", "Given up", "Queued", "Retrying",
            "Set", "Missing", "None", "Failed", "OK", "On", "Off", "Folder", "S3-compatible storage", "Google Drive", "When and how long", "Automatic restore test",
            "New passphrase", "Repeat the passphrase", "Where do the backups go?", "Secret key", "Prefix (optional, like a folder)", "Region", "Bucket",
            "Hours between uploads (schedule mode)", "Keep the newest N copies (0 = no limit)", "Also keep copies younger than N days (0 = off)",
            "Bandwidth cap in KB/s (0 = unlimited)", "Every N days", "Offsite backups are on", "Test the newest offsite backup automatically",
            "Path-style addressing (needed for MinIO and most self-hosted storage)", "Local or NAS folder", "Google Drive (service account)",
            "Only the main admin can change the offsite settings, the passphrase and the credentials.", "This page is not available right now.",
            "Backups are encrypted on this server with your passphrase before they leave it, then copied to a place outside this machine. A restore test downloads the newest copy and proves that it can be opened.",
            "\"Check target\" writes, reads back and deletes a tiny test object. \"Test now\" downloads the newest offsite backup, decrypts it, unpacks it into a temporary folder and checks it; the live server is not touched.",
            "The passphrase protects every offsite backup. It is stored encrypted in this panel and is never shown again. Without it the offsite backups cannot be opened, by this panel or by anybody else. Keep a copy in a password manager or on paper, outside this server.",
            "I stored my passphrase elsewhere (password manager or paper), not only on this server.",
            "Replace the current passphrase. Older offsite backups stay encrypted with the old one and need it to be opened.",
            "Alert the staff (Discord audit webhook and in-game) when an upload or a restore test fails",
            "A service account has no storage space of its own: use a folder on a shared drive, or one shared with the account. The key is stored encrypted and never shown.",
            "Offsite files end in .zip.dbe. You can open them without this panel: download the single-file decryptor, install any Java 11 or newer, and run:",
            "The result is the normal backup .zip. Use - instead of the passphrase to be asked on the console, or set DASH_OFFSITE_PASSPHRASE.",
            "Open offsite backups", "Not running.", "Last upload OK", "Last upload failed", "Restore test passed", "Restore test FAILED"));
}
