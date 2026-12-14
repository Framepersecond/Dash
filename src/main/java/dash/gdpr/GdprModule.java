package dash.gdpr;

import dash.audit.AuditKeys;
import dash.feature.FeatureHost;
import dash.feature.FeatureModule;
import dash.feature.FeatureRequest;
import dash.feature.FeatureResponse;
import dash.mcp.McpJson;
import dash.mcp.McpResult;
import dash.mcp.McpToolContext;
import dash.ops.Limiter;
import dash.web.M3;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.SecureRandom;
import java.time.Instant;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.LongSupplier;

/**
 * The data-protection tool: for one player, an overview of everything Dash holds, an export as ZIP (JSON plus a plain-language
 * summary), an erasure with a preview and typed confirmation, legal holds, a signed deletion receipt, a request log (no content)
 * and an overview of how long each store keeps data. Everything is main-admin only: every route is {@code adminOnly}, so the
 * permissions {@code dash.web.gdpr.read} and {@code dash.web.gdpr.write} never reach anybody else. The stores are described by
 * {@link GdprProvider}s that modules register in {@link GdprRegistry#shared()}. Platform free.
 */
public final class GdprModule implements FeatureModule {
    public static final String ID = "gdpr";
    public static final String READ = "dash.web.gdpr.read";
    public static final String WRITE = "dash.web.gdpr.write";
    static final String PAGE = "/gdpr";
    private static final DateTimeFormatter STAMP = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss 'UTC'").withZone(ZoneOffset.UTC);
    private static volatile GdprModule current;
    private static final Limiter MCP_LIMIT = new Limiter(20, 60_000L, System::currentTimeMillis);

    private final LongSupplier clock;
    private final GdprPlatform fixedPlatform;
    private volatile FeatureHost host;
    private volatile GdprService service;
    private volatile Path dataDir;
    private final List<GdprProvider> registered = new ArrayList<>();
    private final Map<String, Limiter> limiters = new ConcurrentHashMap<>();

    public GdprModule() {
        this(System::currentTimeMillis, null);
    }

    public GdprModule(LongSupplier clock, GdprPlatform platform) {
        this.clock = clock;
        this.fixedPlatform = platform;
    }

    public static GdprModule current() {
        return current;
    }

    public GdprService service() {
        return service;
    }

    private GdprPlatform platform() {
        return fixedPlatform != null ? fixedPlatform : GdprPlatform.Holder.current();
    }

    @Override
    public String id() {
        return ID;
    }

    @Override
    public String displayName() {
        return "GDPR tool";
    }

    // ------------------------------------------------------------------ lifecycle

    @Override
    public void onEnable(FeatureHost host) throws Exception {
        this.host = host;
        Path dir = host.moduleDataDir(ID);
        this.dataDir = host.dataDir();
        Pseudonyms pseudonyms = new Pseudonyms(loadKey(dir.resolve("pseudonym.key")));
        AuditRedaction redaction = new AuditRedaction(dir.resolve("redactions.txt"), pseudonyms);
        AuditRedaction.Holder.install(redaction);
        long minutes = Math.max(1, Math.min(60, host.configLong("features.gdpr.export-minutes", 15)));
        GdprService created = new GdprService(GdprRegistry.shared(), pseudonyms, redaction, new LegalHolds(dir.resolve("holds.txt")),
                new RequestLog(dir.resolve("requests.jsonl")), this::auditKeys, clock, dir, minutes * 60_000L);
        this.service = created;
        registerStandardProviders(host.dataDir());
        current = this;
    }

    @Override
    public void onDisable() {
        if (current == this) {
            current = null;
        }
        GdprService s = service;
        if (s != null) {
            s.clearExports();
            AuditRedaction.Holder.uninstall(s.redaction());
        }
        for (GdprProvider p : registered) {
            GdprRegistry.shared().unregister(p);
        }
        registered.clear();
    }

    private void register(GdprProvider provider) {
        GdprRegistry.shared().register(provider);
        registered.add(provider);
    }

    private void registerStandardProviders(Path data) {
        for (GdprProvider p : StandardProviders.playerData(data.resolve("playerdata.db"))) {
            register(p);
        }
        register(StandardProviders.guardian(data.resolve("guardian.db")));
        register(StandardProviders.support(data.resolve("intelligence").resolve("intelligence.db")));
        GdprPlatform p = platform();
        register(new TicketsProvider(data.resolve("staff-workflow.txt"), p == null ? null : p.ticketLock()));
        register(new AuditReferencesProvider(StandardProviders.sqlite(data.resolve("audit.db")), service.redaction()));
        register(new PanelAccountsProvider(() -> {
            GdprPlatform platform = platform();
            return platform == null ? List.of() : platform.panelAccounts();
        }));
        register(new ServerListsProvider(new ServerListsProvider.Access() {
            @Override
            public List<ServerListsProvider.Entry> entries(Subject subject) {
                GdprPlatform platform = platform();
                return platform == null ? List.of() : platform.serverLists().entries(subject);
            }

            @Override
            public long remove(Subject subject) {
                GdprPlatform platform = platform();
                return platform == null ? 0 : platform.serverLists().remove(subject);
            }
        }));
    }

    private static byte[] loadKey(Path file) throws IOException {
        if (Files.isRegularFile(file) && Files.size(file) == 32) {
            return Files.readAllBytes(file);
        }
        byte[] key = new byte[32];
        new SecureRandom().nextBytes(key);
        Files.createDirectories(file.getParent());
        Files.write(file, key);
        dash.security.FilePermissions.ownerReadWrite(file);
        return key;
    }

    private AuditKeys auditKeys() {
        try {
            Path file = dataDir.resolve(AuditKeys.FILE_NAME);
            return Files.isRegularFile(file) ? AuditKeys.load(file) : null;
        } catch (IOException | RuntimeException ex) {
            return null;
        }
    }

    // ------------------------------------------------------------------ declaration

    @Override
    public List<Route> routes() {
        return List.of(
                Route.get(PAGE, READ, this::overview).adminOnly(),
                Route.post(PAGE + "/lookup", READ, this::lookup).adminOnly(),
                Route.post(PAGE + "/export", WRITE, this::export).adminOnly(),
                Route.get(PAGE + "/download", WRITE, this::download).adminOnly(),
                Route.post(PAGE + "/erase-preview", WRITE, this::preview).adminOnly(),
                Route.post(PAGE + "/erase", WRITE, this::erase).adminOnly(),
                Route.get(PAGE + "/receipt", READ, this::receipt).adminOnly(),
                Route.post(PAGE + "/hold", WRITE, this::hold).adminOnly(),
                Route.post(PAGE + "/retention", WRITE, this::retention).adminOnly());
    }

    @Override
    public List<NavItem> navItems() {
        return List.of(NavItem.of("GDPR tool", PAGE, "shield_person", READ).inGroup("Admin"));
    }

    @Override
    public List<String> translations() {
        return GdprUi.TEXTS;
    }

    // ------------------------------------------------------------------ helpers

    private boolean limited(String user, String kind, int max, long window) {
        return !limiters.computeIfAbsent(user + "|" + kind, k -> new Limiter(max, window, clock)).allow();
    }

    private Subject subjectOf(FeatureRequest r) {
        Subject typed = Subject.parse(r.form("player"));
        if (typed == null) {
            return null;
        }
        return StandardProviders.resolve(dataDir.resolve("playerdata.db"), typed);
    }

    private GdprService.Options options(FeatureRequest r) {
        return new GdprService.Options("1".equals(r.form("mask")), "1".equals(r.form("serverlists")));
    }

    private FeatureResponse overview(FeatureRequest r) {
        return GdprUi.overview(this, r, null);
    }

    private FeatureResponse notice(FeatureRequest r, String text, boolean error) {
        return GdprUi.overview(this, r, M3.banner(error ? "error" : "check_circle", M3.esc(text), error ? "err" : "ok"));
    }

    // ------------------------------------------------------------------ actions

    private FeatureResponse lookup(FeatureRequest r) {
        if (limited(r.user(), "lookup", 30, 60_000L)) {
            return notice(r, "Too many lookups in a short time. Wait a moment.", true);
        }
        Subject subject = subjectOf(r);
        if (subject == null) {
            return notice(r, "Enter a Minecraft name (up to 16 letters, digits or underscores) or a UUID.", true);
        }
        GdprService.Summary summary = service.summary(subject);
        host.audit("GDPR_SUMMARY", "subject=" + summary.token() + " rows=" + summary.total(), r.user(), r.clientIp());
        service.log().add(clock.getAsLong(), r.user(), "summary", summary.token(), "", summary.total() + " rows");
        return GdprUi.subjectPage(this, r, subject, summary, null);
    }

    private FeatureResponse export(FeatureRequest r) {
        if (limited(r.user(), "export", 6, 600_000L)) {
            return notice(r, "Too many exports in a short time. Wait a few minutes.", true);
        }
        Subject subject = subjectOf(r);
        String reason = reason(r);
        if (subject == null || reason.isEmpty()) {
            return notice(r, subject == null ? "Enter a Minecraft name or a UUID." : "A reason is required (it goes into the request log).", true);
        }
        try {
            GdprService.ExportResult result = service.export(subject, options(r), r.user(), reason);
            host.audit("GDPR_EXPORT_CREATED", "subject=" + service.pseudonyms().token(subject) + " rows=" + result.rows() + " masked=" + options(r).maskIps(), r.user(), r.clientIp());
            return GdprUi.exportPage(this, r, subject, result);
        } catch (IOException | RuntimeException ex) {
            host.warn("GDPR export failed", ex);
            return notice(r, "The export could not be created. See the server log.", true);
        }
    }

    private FeatureResponse download(FeatureRequest r) {
        String id = r.query("id");
        byte[] zip = service.download(id);
        if (zip == null) {
            return FeatureResponse.error(404, "The export does not exist or has expired.");
        }
        host.audit("GDPR_EXPORT_DOWNLOADED", "export=" + id.substring(0, 8), r.user(), r.clientIp());
        return FeatureResponse.binary(zip, "application/zip").withHeader("Content-Disposition", "attachment; filename=\"" + service.exportFileName(id) + "\"")
                .withHeader("Cache-Control", "no-store");
    }

    private FeatureResponse preview(FeatureRequest r) {
        if (limited(r.user(), "preview", 20, 600_000L)) {
            return notice(r, "Too many previews in a short time. Wait a few minutes.", true);
        }
        Subject subject = subjectOf(r);
        if (subject == null) {
            return notice(r, "Enter a Minecraft name or a UUID.", true);
        }
        GdprService.Options options = options(r);
        ErasePlan plan = service.preview(subject, options);
        host.audit("GDPR_ERASE_PREVIEW", "subject=" + service.pseudonyms().token(subject) + " delete=" + plan.deleted() + " anonymise=" + plan.anonymised() + " keep=" + plan.kept(),
                r.user(), r.clientIp());
        service.log().add(clock.getAsLong(), r.user(), "erase-preview", service.pseudonyms().token(subject), reason(r), plan.deleted() + " delete, " + plan.anonymised() + " anonymise, " + plan.kept() + " keep");
        return GdprUi.previewPage(this, r, subject, plan, options);
    }

    private FeatureResponse erase(FeatureRequest r) {
        if (limited(r.user(), "erase", 6, 600_000L)) {
            return notice(r, "Too many erasures in a short time. Wait a few minutes.", true);
        }
        Subject subject = subjectOf(r);
        if (subject == null) {
            return notice(r, "Enter a Minecraft name or a UUID.", true);
        }
        String token = service.pseudonyms().token(subject);
        GdprService.EraseResult result = service.erase(subject, options(r), r.form("typed"), r.form("digest"), r.user(), reason(r));
        if (!result.done()) {
            host.audit("GDPR_ERASE_REFUSED", "subject=" + token + " why=" + result.message().replace(subject.display(), token), r.user(), r.clientIp());
            if (result.plan() != null) {
                return GdprUi.previewPage(this, r, subject, result.plan(), options(r), result.message());
            }
            return GdprUi.subjectPage(this, r, subject, service.summary(subject), M3.banner("error", M3.esc(result.message()), "err"));
        }
        host.audit("GDPR_ERASE", "subject=" + token + " deleted=" + result.plan().deleted() + " anonymised=" + result.plan().anonymised() + " kept=" + result.plan().kept()
                + " receipt=" + result.receiptId() + " matched_preview=" + result.matchedPreview(), r.user(), r.clientIp());
        host.notifyStaff("Personal data erased", "A data-protection erasure was run by " + r.user() + " (" + token + ").", FeatureHost.Severity.WARNING);
        return GdprUi.erasedPage(this, r, token, result);
    }

    private FeatureResponse receipt(FeatureRequest r) {
        String id = r.query("id");
        String json = service.receipt(id);
        if (json == null) {
            return FeatureResponse.error(404, "That receipt does not exist.");
        }
        host.audit("GDPR_RECEIPT_DOWNLOADED", "receipt=" + id, r.user(), r.clientIp());
        return FeatureResponse.binary(json.getBytes(java.nio.charset.StandardCharsets.UTF_8), "application/json")
                .withHeader("Content-Disposition", "attachment; filename=\"dash-gdpr-receipt-" + id + ".json\"");
    }

    private FeatureResponse hold(FeatureRequest r) {
        Subject subject = subjectOf(r);
        if (subject == null) {
            return notice(r, "Enter a Minecraft name or a UUID.", true);
        }
        String token = service.pseudonyms().token(subject);
        boolean clear = "clear".equals(r.form("do"));
        if (clear) {
            service.holds().clear(subject);
            host.audit("GDPR_HOLD_CLEARED", "subject=" + token, r.user(), r.clientIp());
            service.log().add(clock.getAsLong(), r.user(), "hold-clear", token, reason(r), "");
        } else {
            String reason = reason(r);
            if (reason.isEmpty() || !service.holds().set(subject, reason, r.user(), clock.getAsLong())) {
                return GdprUi.subjectPage(this, r, subject, service.summary(subject), M3.banner("error", "A reason is required for a legal hold.", "err"));
            }
            host.audit("GDPR_HOLD_SET", "subject=" + token, r.user(), r.clientIp());
            service.log().add(clock.getAsLong(), r.user(), "hold-set", token, reason, "");
        }
        return GdprUi.subjectPage(this, r, subject, service.summary(subject), M3.banner("check_circle", clear ? "The legal hold was cleared." : "The legal hold was set. This player cannot be erased until it is cleared.", "ok"));
    }

    private FeatureResponse retention(FeatureRequest r) {
        String key = r.form("key") == null ? "" : r.form("key");
        GdprProvider.RetentionInfo info = null;
        for (GdprProvider p : service.registry().providers()) {
            for (GdprProvider.RetentionInfo candidate : p.retention()) {
                if (!candidate.configKey().isEmpty() && candidate.configKey().equals(key)) {
                    info = candidate;
                }
            }
        }
        if (info == null) {
            return notice(r, "That setting cannot be changed here.", true);
        }
        long value;
        try {
            value = Long.parseLong(r.form("value") == null ? "" : r.form("value").strip());
        } catch (NumberFormatException ex) {
            return notice(r, "Enter a number of " + info.unit() + ".", true);
        }
        if (value < info.min() || value > info.max()) {
            return notice(r, "Enter " + info.min() + " to " + info.max() + " " + info.unit() + ".", true);
        }
        host.configSet(key, value);
        host.audit("GDPR_RETENTION_CHANGED", "key=" + key + " value=" + value, r.user(), r.clientIp());
        service.log().add(clock.getAsLong(), r.user(), "retention", "-", key, String.valueOf(value));
        return notice(r, "Saved: " + info.what() + " is kept for " + value + " " + info.unit() + ".", false);
    }

    private static String reason(FeatureRequest r) {
        String text = r.form("reason") == null ? "" : r.form("reason").strip().replaceAll("\\p{Cntrl}", " ");
        return text.length() > 300 ? text.substring(0, 300) : text;
    }

    long now() {
        return clock.getAsLong();
    }

    FeatureHost host() {
        return host;
    }

    static String stamp(long millis) {
        return STAMP.format(Instant.ofEpochMilli(millis));
    }

    /** Current retention value of a store setting from the config, or the provider's own number. */
    long retentionValue(GdprProvider.RetentionInfo info) {
        FeatureHost h = host;
        if (h != null && !info.configKey().isEmpty()) {
            long v = h.configLong(info.configKey(), info.current());
            return v;
        }
        return info.current();
    }

    // ------------------------------------------------------------------ MCP

    /**
     * {@code gdpr_data_summary}: how many rows each store holds about a player (counts only, no content, no name in the answer).
     * Only tokens owned by the main admin work.
     */
    public static McpResult mcpSummary(McpToolContext context, Map<String, Object> args) {
        GdprModule m = current;
        if (m == null || m.service == null) {
            return McpResult.error("The data-protection tool is not running on this server.");
        }
        if (!m.host.isMainAdmin(context.owner())) {
            return McpResult.error("Only tokens owned by the main admin can use this tool.");
        }
        if (!MCP_LIMIT.allow()) {
            return McpResult.error("Too many requests. Wait a moment.");
        }
        Object raw = args.get("player");
        Subject typed = raw instanceof String s ? Subject.parse(s) : null;
        if (typed == null) {
            return McpResult.error("Give a Minecraft name or a UUID in 'player'.");
        }
        Subject subject = StandardProviders.resolve(m.dataDir.resolve("playerdata.db"), typed);
        GdprService.Summary summary = m.service.summary(subject);
        m.host.audit("GDPR_SUMMARY", "subject=" + summary.token() + " rows=" + summary.total() + " via=mcp", context.owner(), context.clientIp());
        m.service.log().add(m.clock.getAsLong(), context.owner(), "summary", summary.token(), "mcp", summary.total() + " rows");
        context.note().append("subject=").append(summary.token());
        List<Object> stores = new ArrayList<>();
        for (GdprService.StoreCount s : summary.stores()) {
            Map<String, Object> e = new LinkedHashMap<>();
            e.put("store", s.id());
            e.put("title", s.title());
            e.put("rows", s.rows());
            Map<String, Object> tables = new LinkedHashMap<>();
            s.tables().forEach(tables::put);
            e.put("tables", tables);
            if (!s.error().isEmpty()) {
                e.put("error", s.error());
            }
            stores.add(e);
        }
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("subject", summary.token());
        out.put("totalRows", summary.total());
        out.put("legalHold", summary.hold() != null);
        out.put("stores", stores);
        return McpResult.okJson(out);
    }

    static String lower(String s) {
        return s == null ? "" : s.toLowerCase(Locale.ROOT);
    }

    static String json(Object o) {
        return McpJson.write(o);
    }
}
