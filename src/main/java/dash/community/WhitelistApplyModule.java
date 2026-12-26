package dash.community;

import dash.community.ApplicationStore.Application;
import dash.feature.FeatureHost;
import dash.feature.FeatureModule;
import dash.feature.FeatureRequest;
import dash.feature.FeatureResponse;
import dash.feature.PublicModule;
import dash.mcp.McpJson;
import dash.mcp.McpResult;
import dash.web.M3;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.function.LongSupplier;
import java.util.function.Supplier;

/**
 * "Whitelist applications": a public form (default {@code /apply}, no login) where a player asks to be whitelisted, and the
 * staff page {@code /whitelist-applications} where it is approved (the player goes on the whitelist, audited, with an optional
 * in-game greeting at the next join) or rejected with a reason or a template. OFF by default; only the main admin can switch
 * it on or change the form. Fields are configurable: the Minecraft name (checked against the name rules and, if switched on,
 * against Mojang), an optional or required Discord tag, up to five questions, a rules checkbox. Abuse protection without any
 * CAPTCHA service: a signed form token that doubles as CSRF protection and time trap, an invisible honeypot field, limits per
 * address and per name, and size limits. A name that is banned is accepted like any other (and rejected automatically,
 * staff-side) so the form cannot be used to find out who is banned. The applicant follows the outcome with a one-time status
 * link (no account, no e-mail). Decided applications are deleted after the retention period. Platform free.
 */
public final class WhitelistApplyModule implements FeatureModule, PublicModule {
    public static final String ID = "whitelist-apply";
    public static final String READ = "dash.web.applications.read";
    public static final String WRITE = "dash.web.applications.write";
    static final String PAGE = "/whitelist-applications";
    static final String P = "features.whitelist-apply.";
    static final String PURPOSE = "apply";
    public static final String DEFAULT_TEMPLATES = "We could not verify your answers. Please apply again and answer every question.\n"
            + "Please read the rules carefully and apply again.\nThe whitelist is closed at the moment. Please try again later.";
    public static final String DEFAULT_WELCOME = "&aYour whitelist application was approved. Welcome!";

    private static volatile WhitelistApplyModule active;

    private final LongSupplier clock;
    private final Supplier<CommunityPlatform> platform;
    private final java.util.function.Function<String, MojangClient.Lookup> mojang;
    private final FormGuard guard;
    private final KeyedLimiter ipLimiter;
    private final KeyedLimiter nameLimiter;
    private final KeyedLimiter statusLimiter;
    private final KeyedLimiter statusFailures;
    private final PublicHeads heads;
    private volatile FeatureHost host;
    private volatile ApplicationStore store;
    private volatile long lastPurge;

    public WhitelistApplyModule() {
        this(System::currentTimeMillis, CommunityPlatform.Holder::current, new MojangClient()::lookup, 4_000L);
    }

    /** Tests pass a clock, a platform, a name lookup and the minimum form age. */
    public WhitelistApplyModule(LongSupplier clock, Supplier<CommunityPlatform> platform, java.util.function.Function<String, MojangClient.Lookup> mojang, long minFormMillis) {
        this(clock, platform, mojang, minFormMillis, PublicHeads.shared());
    }

    /** Tests also pass the face lookup of the name preview (no network). */
    public WhitelistApplyModule(LongSupplier clock, Supplier<CommunityPlatform> platform, java.util.function.Function<String, MojangClient.Lookup> mojang, long minFormMillis,
            PublicHeads heads) {
        this.heads = heads;
        this.clock = clock;
        this.platform = platform;
        this.mojang = mojang;
        this.guard = new FormGuard(clock, minFormMillis, 2L * 3_600_000L);
        this.ipLimiter = new KeyedLimiter(3, 3_600_000L, 20_000, clock);
        this.nameLimiter = new KeyedLimiter(2, 86_400_000L, 20_000, clock);
        this.statusLimiter = new KeyedLimiter(40, 60_000L, 20_000, clock);
        this.statusFailures = new KeyedLimiter(8, 15 * 60_000L, 20_000, clock);
    }

    public static ApplicationStore currentStore() {
        WhitelistApplyModule m = active;
        return m == null ? null : m.store;
    }

    @Override
    public String id() {
        return ID;
    }

    @Override
    public String displayName() {
        return "Whitelist applications";
    }

    @Override
    public void onEnable(FeatureHost host) {
        this.host = host;
        this.store = new ApplicationStore(host.moduleDataDir(ID).resolve("applications.txt"));
        active = this;
        CommunityPlatform.Holder.whitelistHint(() -> JoinHints.line(settings().enabled() && host.configBoolean(P + "join-hint", true),
                host.configString(P + "join-hint-text", ""), JoinHints.DEFAULT_WHITELIST, JoinHints.url(host, base())));
        CommunityPlatform.Holder.joinMessages(name -> {
            ApplicationStore s = store;
            if (s != null && s.takeWelcome(name)) {
                return NameRules.lines(host.configString(P + "welcome", DEFAULT_WELCOME), 600, 8);
            }
            return null;
        });
    }

    @Override
    public void onDisable() {
        CommunityPlatform.Holder.joinMessages(null);
        CommunityPlatform.Holder.whitelistHint(null);
        if (active == this) {
            active = null;
        }
    }

    @Override
    public List<BackgroundJob> backgroundJobs() {
        return List.of(new BackgroundJob("applications-retention", 30_000L, 3_600_000L, h -> purgeNow()));
    }

    /** Deletes decided applications older than the retention period. Public for tests. */
    public int purgeNow() {
        ApplicationStore s = store;
        FeatureHost h = host;
        if (s == null || h == null) {
            return 0;
        }
        int removed = s.purge(clock.getAsLong(), (int) h.configLong(P + "retention-days", 30));
        if (removed > 0) {
            h.audit("WHITELIST_APPLICATIONS_PURGED", "removed=" + removed, "retention");
        }
        return removed;
    }

    // ------------------------------------------------------------------ settings

    record Settings(boolean enabled, String title, String intro, String rules, boolean rulesRequired, String discord, boolean lookup, List<String> questions,
            boolean notifyStaff, boolean welcome, int retentionDays, int maxPending, String welcomeText, List<String> templates) {
    }

    Settings settings() {
        return settings(host);
    }

    private static Settings settings(FeatureHost h) {
        if (h == null) {
            return new Settings(false, "Apply for the whitelist", "", "", true, "optional", false, List.of(), true, true, 30, 200, DEFAULT_WELCOME, List.of());
        }
        List<String> questions = new ArrayList<>();
        for (String line : h.configString(P + "questions", "").split("\n")) {
            String q = NameRules.line(line, 160);
            if (!q.isEmpty() && questions.size() < ApplicationStore.MAX_ANSWERS) {
                questions.add(q);
            }
        }
        List<String> templates = new ArrayList<>();
        for (String line : h.configString(P + "templates", DEFAULT_TEMPLATES).split("\n")) {
            String t = NameRules.line(line, 300);
            if (!t.isEmpty() && templates.size() < 10) {
                templates.add(t);
            }
        }
        String discord = h.configString(P + "discord", "optional").toLowerCase(Locale.ROOT);
        if (!List.of("off", "optional", "required").contains(discord)) {
            discord = "optional";
        }
        String title = NameRules.line(h.configString(P + "title", "Apply for the whitelist"), 80);
        return new Settings(h.configBoolean(P + "enabled", false), title.isEmpty() ? "Apply for the whitelist" : title, NameRules.text(h.configString(P + "intro", ""), 600),
                NameRules.text(h.configString(P + "rules", ""), 1200), h.configBoolean(P + "rules-required", true), discord, h.configBoolean(P + "uuid-lookup", false),
                questions, h.configBoolean(P + "notify", true), h.configBoolean(P + "welcome-enabled", true), (int) Math.max(0, Math.min(3650, h.configLong(P + "retention-days", 30))),
                (int) Math.max(1, Math.min(1000, h.configLong(P + "max-pending", 200))), NameRules.lines(h.configString(P + "welcome", DEFAULT_WELCOME), 600, 8), templates);
    }

    String base() {
        FeatureHost h = host;
        return PublicModule.resolvePath(h == null ? "" : h.configString(P + "path", ""), "/apply");
    }

    // ------------------------------------------------------------------ public side

    @Override
    public List<PublicRoute> publicRoutes() {
        return List.of(PublicRoute.form("path", "/apply", () -> settings().enabled(), this::publicPage).withTitle("Whitelist application"));
    }

    private FeatureResponse publicPage(FeatureRequest r) {
        Settings set = settings();
        if (set.enabled() && store != null && r.path().equals(base() + "/head")) {
            return "GET".equals(r.method()) ? heads.serveAnonymous(r.clientIp(), r.query("name"))
                    : FeatureResponse.text("Method not allowed").withStatus(405).withHeader("Allow", "GET");
        }
        if (!set.enabled() || store == null || !r.path().equals(base())) {
            return FeatureResponse.text("Not found").withStatus(404);
        }
        if ("POST".equals(r.method())) {
            return submit(r, set);
        }
        String token = r.query("status");
        if (token != null && !token.isBlank()) {
            return statusPage(r, token);
        }
        return html(form(set, null, ApplyPage.At.YOU, Map.of()));
    }

    private static FeatureResponse html(String page) {
        return FeatureResponse.html(page).withHeader("Cache-Control", "no-store");
    }

    /** The public page with other settings, for the preview of the setup assistant; null while the module does not run. */
    static String sample(FeatureHost with, boolean rules) {
        WhitelistApplyModule m = active;
        return m == null ? null : ApplyPage.form(settings(with), m.base(), "", null, rules ? ApplyPage.At.RULES : ApplyPage.At.YOU, Map.of());
    }

    private String form(Settings set, String error, ApplyPage.At at, Map<String, String> values) {
        return ApplyPage.form(set, base(), guard.issue(PURPOSE), error, at, values);
    }

    private FeatureResponse submit(FeatureRequest r, Settings set) {
        Map<String, String> v = new LinkedHashMap<>();
        v.put("name", NameRules.line(r.form("name"), 32));
        v.put("discord", NameRules.line(r.form("discord"), 60));
        for (int i = 1; i <= ApplicationStore.MAX_ANSWERS; i++) {
            v.put("q" + i, NameRules.text(r.form("q" + i), 600));
        }
        v.put("rules", "1".equals(r.form("rules")) ? "1" : "");
        FormGuard.Verdict verdict = guard.check(PURPOSE, r.form(PublicUi.TOKEN), r.form(PublicUi.HONEYPOT));
        if (verdict == FormGuard.Verdict.HONEYPOT) {
            host.audit("WHITELIST_APPLICATION_BOT", "honeypot ip=" + r.clientIp(), "public", r.clientIp());
            return html(ApplyPage.received(null));
        }
        if (verdict != FormGuard.Verdict.OK) {
            return html(form(set, FormGuard.message(verdict), ApplyPage.At.SEND, v)).withStatus(verdict == FormGuard.Verdict.TOO_FAST ? 429 : 400);
        }
        if (!Cooldowns.tune(ipLimiter, Cooldowns.APPLY_IP).allow("ip|" + r.clientIp())) {
            return html(form(set, "Too many applications from your network. Please try again later.", ApplyPage.At.SEND, v)).withStatus(429).withHeader("Retry-After", Long.toString(ipLimiter.retryAfterSeconds("ip|" + r.clientIp())));
        }
        String name = NameRules.cleanName(v.get("name"));
        if (name == null) {
            return html(form(set, "Enter your Minecraft name: 3 to 16 letters, digits or underscores.", ApplyPage.At.YOU, v)).withStatus(400);
        }
        if (!Cooldowns.tune(nameLimiter, Cooldowns.APPLY_NAME).allow("name|" + NameRules.key(name))) {
            return html(form(set, "This name has been used a lot already. Please try again tomorrow.", ApplyPage.At.YOU, v)).withStatus(429);
        }
        String discord = null;
        if (!"off".equals(set.discord())) {
            discord = NameRules.cleanDiscord(v.get("discord"));
            if (discord == null && ("required".equals(set.discord()) || !v.get("discord").isBlank())) {
                return html(form(set, "Enter a valid Discord name or leave the field empty.", ApplyPage.At.YOU, v)).withStatus(400);
            }
        }
        List<String> answers = new ArrayList<>();
        for (int i = 0; i < set.questions().size(); i++) {
            String a = v.get("q" + (i + 1));
            if (a.isEmpty()) {
                return html(form(set, "Please answer every question.", ApplyPage.At.YOU, v)).withStatus(400);
            }
            answers.add(a);
        }
        if (!set.rules().isEmpty() && set.rulesRequired() && !"1".equals(r.form("rules"))) {
            return html(form(set, "You have to accept the rules.", ApplyPage.At.RULES, v)).withStatus(400);
        }
        String uuid = "";
        String verified = "none";
        if (set.lookup()) {
            MojangClient.Lookup found = mojang.apply(name);
            if (found.kind() == MojangClient.Kind.NOT_FOUND) {
                return html(form(set, "That Minecraft account does not exist. Check the spelling.", ApplyPage.At.YOU, v)).withStatus(400);
            }
            if (found.kind() == MojangClient.Kind.FOUND) {
                name = found.name();
                uuid = found.uuid();
                verified = "verified";
            } else {
                verified = "unverified";
            }
        }
        CommunityPlatform p = platform.get();
        String autoReject = null;
        if (p != null) {
            if (p.ban(name).isPresent()) {
                autoReject = "Name is currently banned (applicant should use the appeal page).";
            } else if (p.whitelisted(name)) {
                return html(form(set, "This name is already on the whitelist. Just join the server.", ApplyPage.At.YOU, v)).withStatus(400);
            }
        }
        if (autoReject != null && store.hasRecentAutoRejection(name, clock.getAsLong(), 24L * 3_600_000L)) {
            return html(form(set, "There is already a pending application for this name.", ApplyPage.At.YOU, v)).withStatus(409);
        }
        ApplicationStore.Submitted result = store.submit(name, uuid, discord == null ? "" : discord, answers, verified, autoReject, set.maxPending(), clock.getAsLong());
        if (!result.ok()) {
            return html(form(set, result.message(), ApplyPage.At.SEND, v)).withStatus(409);
        }
        host.audit("WHITELIST_APPLICATION_SUBMITTED", "id=" + result.id() + " name=" + name + " ip=" + r.clientIp() + (autoReject != null ? " auto=rejected" : ""), "public", r.clientIp());
        if (set.notifyStaff() && autoReject == null) {
            host.notifyStaff("New whitelist application", "A player applied for the whitelist. Review it in the panel under Community.", FeatureHost.Severity.INFO);
        }
        String link = dash.feature.PublicSite.absolute(host, base() + "?status=" + result.token());
        return html(ApplyPage.received(link));
    }

    private FeatureResponse statusPage(FeatureRequest r, String token) {
        if (!statusLimiter.allow("s|" + r.clientIp()) || statusFailures.blocked("f|" + r.clientIp())) {
            return FeatureResponse.text("Too many requests").withStatus(429).withHeader("Retry-After", "60");
        }
        java.util.Optional<Application> found = store.byToken(token);
        if (found.isEmpty()) {
            statusFailures.allow("f|" + r.clientIp());
            return html(ApplyPage.notFound()).withStatus(404);
        }
        Application a = found.get();
        String state = switch (a.status()) {
            case APPROVED -> "approved";
            case REJECTED -> "rejected";
            default -> "pending";
        };
        return html(ApplyPage.status(state, a.status() == ApplicationStore.Status.REJECTED ? a.publicReason() : ""));
    }

    // ------------------------------------------------------------------ staff side

    @Override
    public List<Route> routes() {
        return List.of(
                Route.get(PAGE, READ, this::adminPage),
                Route.post(PAGE + "/decide", WRITE, this::decide),
                Route.post(PAGE + "/decision", WRITE, this::decision),
                Route.post(PAGE + "/delete", WRITE, this::delete),
                Route.post(PAGE + "/settings", WRITE, dash.feature.Manage.guard(this::saveSettings)));
    }

    @Override
    public List<NavItem> navItems() {
        return List.of(NavItem.of("Whitelist applications", PAGE, "how_to_reg", READ).inGroup("Community").withBadge(() -> {
            ApplicationStore s = store;
            return s == null ? 0 : s.pendingCount();
        }));
    }

    @Override
    public List<ApiEndpoint> apiEndpoints() {
        return List.of(ApiEndpoint.get("list", READ, r -> FeatureResponse.json(McpJson.write(describe(r.query("status"), 100)))));
    }

    @Override
    public List<SettingsSection> settingsSections() {
        return List.of(new SettingsSection("apply", "Whitelist applications", "how_to_reg", READ,
                () -> "<div style=\"display:flex;flex-direction:column;gap:8px\"><div>The public form is " + (settings().enabled() ? "<b>on</b>" : "<b>off</b>") + ".</div>"
                        + M3.linkButton("tonal", "arrow_forward", "Open whitelist applications", PAGE, null) + "</div>"));
    }

    private FeatureResponse decide(FeatureRequest r) {
        Verdict verdict = decideForm(r);
        return AdminUi.back(PAGE, verdict.message(), !verdict.ok());
    }

    /** The decision of the queue (one click, undo window in the page): the same checks and the same outcome as {@code /decide}, answered as JSON. */
    private FeatureResponse decision(FeatureRequest r) {
        Verdict verdict = decideForm(r);
        return FeatureResponse.json(McpJson.write(Map.of("ok", verdict.ok(), "message", verdict.message())));
    }

    private Verdict decideForm(FeatureRequest r) {
        ApplicationStore s = store;
        String id = r.form("id");
        boolean approve = "approve".equals(r.form("decision"));
        java.util.Optional<Application> app = s.byId(id);
        if (app.isEmpty()) {
            return new Verdict(false, "Application not found.");
        }
        Application a = app.get();
        if (a.status() != ApplicationStore.Status.PENDING) {
            return new Verdict(false, "This application was already decided.");
        }
        Settings set = settings();
        String reason = NameRules.line(r.form("reason"), 300);
        if (!approve && reason.isEmpty()) {
            String template = r.form("template");
            try {
                int index = Integer.parseInt(template == null ? "" : template.trim());
                if (index >= 0 && index < set.templates().size()) {
                    reason = set.templates().get(index);
                }
            } catch (NumberFormatException ignored) {
                // no template chosen
            }
        }
        if (!approve && reason.isEmpty()) {
            return new Verdict(false, "Write a reason or choose a template for the rejection.");
        }
        return decideCore(a, approve, reason, r.user(), r.clientIp());
    }

    /** The outcome of a decision: a sentence for the staff member and whether it worked. */
    public record Verdict(boolean ok, String message) {
    }

    /**
     * Approves or rejects the waiting application of {@code id} for a staff member who is not on the web form (the in-game
     * command). The checks, the whitelist change, the guardrails, the audit entry and the staff note are the ones of the
     * panel's own buttons; the caller has already checked the panel permission {@link #WRITE}.
     */
    public static Verdict decideNow(String id, boolean approve, String reason, String user, String source) {
        WhitelistApplyModule m = active;
        if (m == null || m.store == null || m.host == null) {
            return new Verdict(false, "Whitelist applications are not available right now.");
        }
        Application a = m.store.byId(id).orElse(null);
        if (a == null) {
            return new Verdict(false, "Application not found.");
        }
        if (a.status() != ApplicationStore.Status.PENDING) {
            return new Verdict(false, "This application was already decided.");
        }
        String clean = NameRules.line(reason, 300);
        if (!approve && clean.isEmpty()) {
            return new Verdict(false, "Write a reason for the rejection.");
        }
        return m.decideCore(a, approve, clean, user, source);
    }

    private Verdict decideCore(Application a, boolean approve, String reason, String user, String ip) {
        Settings set = settings();
        if (approve) {
            FeatureHost.Guard guardrail = host.checkGuardrails("whitelist_add", user, reason, Map.of("player", a.name()));
            if (guardrail != null && !guardrail.allowed()) {
                host.audit("WHITELIST_APPLICATION_REFUSED_GUARDRAIL", "id=" + a.id() + " name=" + a.name(), user, ip);
                return new Verdict(false, guardrail.message().isEmpty() ? "The guardrails did not allow this." : guardrail.message());
            }
            CommunityPlatform p = platform.get();
            if (p == null || !p.whitelistAdd(a.name())) {
                return new Verdict(false, "The player could not be added to the whitelist.");
            }
        }
        ApplicationStore.Decision d = store.decide(a.id(), approve, user, reason, reason, approve && set.welcome(), clock.getAsLong());
        if (!d.ok()) {
            return new Verdict(false, d.message());
        }
        host.audit(approve ? "WHITELIST_APPLICATION_APPROVED" : "WHITELIST_APPLICATION_REJECTED", "id=" + a.id() + " name=" + a.name()
                + (reason.isEmpty() ? "" : " reason=" + reason), user, ip);
        if (set.notifyStaff()) {
            host.notifyStaff("Whitelist application " + (approve ? "approved" : "rejected"), a.name() + " was " + (approve ? "approved" : "rejected") + " by " + user + ".", FeatureHost.Severity.INFO);
        }
        return new Verdict(true, approve ? a.name() + " is now on the whitelist." : "The application was rejected.");
    }

    private FeatureResponse delete(FeatureRequest r) {
        Application a = store.byId(r.form("id")).orElse(null);
        if (a == null || !store.delete(a.id())) {
            return AdminUi.back(PAGE, "Application not found.", true);
        }
        host.audit("WHITELIST_APPLICATION_DELETED", "id=" + a.id() + " status=" + a.status().name(), r.user(), r.clientIp());
        return AdminUi.back(PAGE, "The application was deleted.", false);
    }

    private FeatureResponse saveSettings(FeatureRequest r) {
        FeatureHost h = host;
        String discord = r.form("discord") == null ? "optional" : r.form("discord");
        if (!List.of("off", "optional", "required").contains(discord)) {
            discord = "optional";
        }
        h.configSet(P + "enabled", "1".equals(r.form("enabled")));
        h.configSet(P + "title", NameRules.line(r.form("title"), 80));
        h.configSet(P + "intro", NameRules.text(r.form("intro"), 600));
        h.configSet(P + "rules", NameRules.text(r.form("rules"), 1200));
        h.configSet(P + "rules-required", "1".equals(r.form("rules_required")));
        h.configSet(P + "discord", discord);
        h.configSet(P + "uuid-lookup", "1".equals(r.form("lookup")));
        h.configSet(P + "questions", cleanLines(r.form("questions"), ApplicationStore.MAX_ANSWERS, 160));
        h.configSet(P + "templates", cleanLines(r.form("templates"), 10, 300));
        h.configSet(P + "notify", "1".equals(r.form("notify")));
        h.configSet(P + "join-hint", "1".equals(r.form("join_hint")));
        h.configSet(P + "join-hint-text", NameRules.lines(r.form("join_hint_text"), JoinHints.MAX_TEMPLATE, JoinHints.MAX_LINES));
        h.configSet(P + "welcome-enabled", "1".equals(r.form("welcome_enabled")));
        h.configSet(P + "welcome", NameRules.lines(r.form("welcome"), 600, 8));
        h.configSet(P + "retention-days", Long.parseLong(AdminUi.number(r, "retention", 0, 3650, 30)));
        h.configSet(P + "max-pending", Long.parseLong(AdminUi.number(r, "max_pending", 1, 1000, 200)));
        h.audit("WHITELIST_APPLICATION_SETTINGS_CHANGED", "enabled=" + "1".equals(r.form("enabled")), r.user(), r.clientIp());
        return AdminUi.back(PAGE, "The settings were saved.", false);
    }

    private static String cleanLines(String raw, int max, int width) {
        List<String> out = new ArrayList<>();
        for (String line : (raw == null ? "" : raw).split("\n")) {
            String t = NameRules.line(line, width);
            if (!t.isEmpty() && out.size() < max) {
                out.add(t);
            }
        }
        return String.join("\n", out);
    }

    private FeatureResponse adminPage(FeatureRequest r) {
        if (host == null || store == null) {
            return FeatureResponse.page("Whitelist applications", M3.banner("info", "This page is not available right now.", "info"));
        }
        return FeatureResponse.page("Whitelist applications", ApplyAdminPage.render(settings(), store, platform.get(), host, base(), r.can(WRITE), dash.feature.Manage.may(r), AdminUi.notice(r)));
    }

    // ------------------------------------------------------------------ MCP

    static Map<String, Object> describe(String statusFilter, int limit) {
        ApplicationStore s = currentStore();
        Map<String, Object> out = new LinkedHashMap<>();
        if (s == null) {
            out.put("available", Boolean.FALSE);
            return out;
        }
        ApplicationStore.Status filter = ApplicationStore.Status.parse(statusFilter);
        List<Object> list = new ArrayList<>();
        for (Application a : s.all()) {
            if (filter != null && a.status() != filter) {
                continue;
            }
            if (list.size() >= Math.max(1, Math.min(100, limit))) {
                break;
            }
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("id", a.id());
            m.put("name", a.name());
            m.put("status", a.status().name().toLowerCase(Locale.ROOT));
            m.put("createdAt", a.createdAt());
            m.put("decidedAt", a.decidedAt());
            m.put("decidedBy", a.decidedBy());
            m.put("discord", a.discord());
            m.put("nameVerified", "verified".equals(a.mojang()));
            list.add(m);
        }
        out.put("available", Boolean.TRUE);
        out.put("pending", (long) s.pendingCount());
        out.put("applications", list);
        return out;
    }

    /** The MCP tool {@code list_whitelist_applications}: read-only, no answers and no free text. */
    public static McpResult mcpList(Map<String, Object> args) {
        if (currentStore() == null) {
            return McpResult.error("Whitelist applications are not running on this server.");
        }
        Object status = args == null ? null : args.get("status");
        Object limit = args == null ? null : args.get("limit");
        int n = limit instanceof Number num ? num.intValue() : 50;
        return McpResult.okJson(describe(status == null ? null : String.valueOf(status), n));
    }

    @Override
    public List<String> translations() {
        return CommunityTexts.with(TEXTS);
    }

    static final List<String> TEXTS = List.of(
            "Whitelist applications", "Waiting for review", "Decided", "Settings", "Pending", "Approved", "Rejected", "Mojang verified", "Discord",
            "Reason for a rejection (the applicant can read it)", "... or a template", "(no template)", "Approve and whitelist", "Reject", "Delete record",
            "Delete this application?", "The record and its status link are removed.", "Delete", "Nothing is waiting", "Nothing decided yet",
            "Accept applications on the public page", "Page title", "Introduction text",
            "Rules text (with a checkbox to accept; empty = none)", "Applicants must accept the rules", "Discord field", "Not asked", "Optional", "Required",
            "Questions (one per line, at most 5)", "Check the name at Mojang (contacts api.mojang.com)", "Rejection templates (one per line)",
            "Tell staff about new and decided applications", "Greet an approved player in game at the next join", "Greeting (& colour codes)",
            "Delete decided applications after (days, 0 = never)", "At most this many waiting applications", "Save settings",
            "Your account may not change these settings.", "Applications are kept on this server only. Names and answers are personal data: keep the retention short.",
            "The form is switched off. The main admin turns it on in the settings below.", "Open whitelist applications", "This page is not available right now.",
            "Apply for the whitelist", "Whitelist", "Minecraft name", "Your exact in-game name", "Discord name", "Discord name (optional)", "I have read and accept the rules",
            "Send application", "Application received", "Thank you.", "Waiting for review", "Approved", "Not approved", "Link not found",
            "Tell us who you are. Staff will review your application.", "Whitelist application", "Application status", "Whitelist applications",
            "Tell players who are not whitelisted where to apply (uses the public address)", "Text shown when joining ({url} = address of the form)");
}
