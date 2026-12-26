package dash.offsite;

import dash.feature.FeatureHost;
import dash.feature.FeatureModule;
import dash.feature.FeatureRequest;
import dash.feature.FeatureResponse;
import dash.ops.OpsUi;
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
                Route.post(PAGE + "/google/connect", WRITE, r -> google(r, s -> s.googleConnect(r.form("client_id"), r.form("client_secret"), "1".equals(r.form("published")), r.user()))).adminOnly(),
                Route.post(PAGE + "/google/cancel", WRITE, r -> google(r, s -> s.googleCancel(r.user()))).adminOnly(),
                Route.post(PAGE + "/google/disconnect", WRITE, r -> google(r, s -> s.googleDisconnect(r.user()))).adminOnly(),
                Route.post(PAGE + "/upload", RUN, this::upload).adminOnly(),
                Route.post(PAGE + "/test", RUN, this::test).adminOnly());
    }

    @Override
    public List<ApiEndpoint> apiEndpoints() {
        return List.of(ApiEndpoint.get("status", READ, r -> {
            OffsiteService s = service;
            return s == null ? FeatureResponse.error(503, "Not running")
                    : FeatureResponse.json(dash.mcp.McpJson.write(s.status()));
        }), ApiEndpoint.get("google", WRITE, r -> {
            // only "is it still waiting": the code and every credential stay out of it
            OffsiteService s = service;
            return s == null ? FeatureResponse.error(503, "Not running") : FeatureResponse.json("{\"waiting\":" + s.driveAccount().view().waiting() + "}");
        }).adminOnly());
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

    /**
     * As {@link #back(OffsiteService.Result)}, but a form of the setup guide returns to the guide: to the next step when it
     * worked, to the same step when not. The step comes from the form and is only used when it is a known one.
     */
    private FeatureResponse back(FeatureRequest r, OffsiteService.Result result) {
        String here = OffsiteGuide.step(r.form("guide"));
        if (here == null) {
            return back(result);
        }
        String to = PAGE + "?step=" + (result.ok() ? OffsiteGuide.next(here) : here);
        if (!result.ok()) {
            to += "&e=1&msg=" + java.net.URLEncoder.encode(result.message(), StandardCharsets.UTF_8);
            if (OffsiteGuide.target(r.form("target")) != null) {
                to += "&target=" + r.form("target");
            }
            if (OffsiteGuide.provider(r.form("guide_provider")) != null) {
                to += "&provider=" + r.form("guide_provider");
            }
            if (OffsiteGuide.way(r.form("drive_way")) != null) {
                to += "&way=" + r.form("drive_way");
            }
        }
        return FeatureResponse.redirect(to);
    }

    private OffsiteService.Result unavailable() {
        return new OffsiteService.Result(false, "Offsite backups are not running.");
    }

    private FeatureResponse save(FeatureRequest r) {
        OffsiteService s = service;
        if (s == null) {
            return back(unavailable());
        }
        OffsiteService.Result saved = s.saveSettings(r.formParams(), r.user());
        if (saved.ok() && "1".equals(r.form("first_upload")) && "1".equals(r.form("enabled"))) {
            return back(firstUpload(s, r));
        }
        return back(r, saved);
    }

    /** The last step of the guide: offsite copies are on now; the newest backup is copied at once when there is one. */
    private OffsiteService.Result firstUpload(OffsiteService s, FeatureRequest r) {
        if (s.newestBackupBytes() == 0L || !limiter.allow()) {
            return OffsiteService.Result.ok("Offsite copies are on. The next backup is copied by itself.");
        }
        host.audit("OFFSITE_UPLOAD_REQUESTED", "guide", r.user(), r.clientIp());
        return s.uploadNow(r.user());
    }

    private FeatureResponse passphrase(FeatureRequest r) {
        OffsiteService s = service;
        if (s == null) {
            return back(unavailable());
        }
        if (!limiter.allow()) {
            return back(r, new OffsiteService.Result(false, "Too many attempts. Wait a few minutes."));
        }
        return back(r, s.savePassphrase(r.form("passphrase"), r.form("passphrase2"), "1".equals(r.form("stored")), "1".equals(r.form("replace")), r.user()));
    }

    private FeatureResponse check(FeatureRequest r) {
        OffsiteService s = service;
        if (s == null) {
            return back(unavailable());
        }
        if (!limiter.allow()) {
            return back(r, new OffsiteService.Result(false, "Too many attempts. Wait a few minutes."));
        }
        OffsiteService.Result checked = s.checkTarget(r.user());
        // the guide draws the result of the check itself, with the advice, so no message is needed
        return OffsiteGuide.step(r.form("guide")) != null ? FeatureResponse.redirect(PAGE + "?step=test") : back(checked);
    }

    /** The three buttons of the Google sign-in; all of them return to the step of the guide that shows the state. */
    private FeatureResponse google(FeatureRequest r, Function<OffsiteService, OffsiteService.Result> action) {
        OffsiteService s = service;
        if (s == null) {
            return back(unavailable());
        }
        OffsiteService.Result result = limiter.allow() ? action.apply(s) : new OffsiteService.Result(false, "Too many attempts. Wait a few minutes.");
        String to = PAGE + "?step=details&target=drive&way=google";
        return FeatureResponse.redirect(result.ok() && !r.path().endsWith("/disconnect") ? to : to + (result.ok() ? "" : "&e=1") + "&msg=" + java.net.URLEncoder.encode(result.message(), StandardCharsets.UTF_8));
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
        boolean admin = r.isMainAdmin();
        StringBuilder html = new StringBuilder();
        String msg = r.query("msg");
        if (msg != null && !msg.isBlank()) {
            String shown = msg.length() > 400 ? msg.substring(0, 400) : msg;
            html.append(OpsUi.flash(shown, r.query("e") != null));
            if (admin && r.query("e") != null) {
                html.append(OffsiteGuide.adviceBox(OffsiteAdvice.of(s.settings(), shown)));
            }
        }
        OffsiteStore store = s.store();
        if (admin) {
            OffsiteGuide.Model guide = new OffsiteGuide.Model(s, r.query("target"), r.query("provider"), r.query("way"), System.currentTimeMillis());
            String step = OffsiteGuide.step(r.query("step"));
            if (step != null || OffsiteGuide.leads(guide)) {
                html.append(OffsiteGuide.body(guide, step == null ? OffsiteGuide.resume(guide) : step));
                return FeatureResponse.page("Offsite backups", OpsUi.page("offsite", System.currentTimeMillis(), html.toString()));
            }
        }
        html.append(OffsiteView.body(new OffsiteView.Model(s.status(), s.settings(), admin, store.hasSecret(OffsiteStore.S3_SECRET), store.hasSecret(OffsiteStore.DRIVE_KEY), s.driveAccount().view(), System.currentTimeMillis())));
        return FeatureResponse.page("Offsite backups", OpsUi.page("offsite", System.currentTimeMillis(), html.toString()));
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
            
            "Bandwidth cap in KB/s (0 = unlimited)", "Every N days", "Offsite backups are on", "Test the newest offsite backup automatically",
            "Path-style addressing (needed for MinIO and most self-hosted storage)", "Local or NAS folder", "Google Drive (service account)",
            "Only the main admin can change the offsite settings, the passphrase and the credentials.", "This page is not available right now.",
            "Backups are encrypted on this server with your passphrase before they leave it, then copied to a place outside this machine. A restore test downloads the newest copy and proves that it can be opened.",
            "\"Check target\" writes, reads back and deletes a tiny test object. \"Test now\" downloads the newest offsite backup, decrypts it, unpacks it into a temporary folder and checks it; the live server is not touched.",
            "The passphrase protects every offsite backup. It is stored encrypted in this panel and is never shown again. Without it the offsite backups cannot be opened, by this panel or by anybody else. Keep a copy in a password manager or on paper, outside this server.",
            "I stored my passphrase elsewhere (password manager or paper), not only on this server.",
            "Replace the current passphrase. Older offsite backups stay encrypted with the old one and need it to be opened.",
            "Alert the staff (Discord audit webhook and in-game) when an upload or a restore test fails",
            "Offsite files end in .zip.dbe. You can open them without this panel: download the single-file decryptor, install any Java 11 or newer, and run:",
            "The result is the normal backup .zip. Use - instead of the passphrase to be asked on the console, or set DASH_OFFSITE_PASSPHRASE.",
            "Open offsite backups", "Not running.", "Last upload OK", "Last upload failed", "Restore test passed", "Restore test FAILED"));

    static {
        TEXTS.addAll(OffsiteView.texts());
        TEXTS.addAll(OffsiteGuide.texts());
        TEXTS.addAll(OffsiteAdvice.texts());
    }
}
