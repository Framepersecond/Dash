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
    private volatile FeatureHost host;
    private volatile ApplicationStore store;
    private volatile long lastPurge;

    public WhitelistApplyModule() {
        this(System::currentTimeMillis, CommunityPlatform.Holder::current, new MojangClient()::lookup, 4_000L);
    }

    /** Tests pass a clock, a platform, a name lookup and the minimum form age. */
    public WhitelistApplyModule(LongSupplier clock, Supplier<CommunityPlatform> platform, java.util.function.Function<String, MojangClient.Lookup> mojang, long minFormMillis) {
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
                return NameRules.line(host.configString(P + "welcome", DEFAULT_WELCOME), 200);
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
        FeatureHost h = host;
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
                (int) Math.max(1, Math.min(1000, h.configLong(P + "max-pending", 200))), NameRules.line(h.configString(P + "welcome", DEFAULT_WELCOME), 200), templates);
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
        return html(form(set, null, Map.of()));
    }

    private static FeatureResponse html(String page) {
        return FeatureResponse.html(page).withHeader("Cache-Control", "no-store");
    }

    private String form(Settings set, String error, Map<String, String> values) {
        StringBuilder b = new StringBuilder();
        if (error != null) {
            b.append(PublicUi.notice("err", M3.esc(error)));
        }
        b.append(PublicUi.formStart(base(), guard.issue(PURPOSE)));
        b.append(PublicUi.input("name", "Minecraft name", values.getOrDefault("name", ""), 16, true, "Your exact in-game name"));
        if (!"off".equals(set.discord())) {
            b.append(PublicUi.input("discord", "Discord name" + ("required".equals(set.discord()) ? "" : " (optional)"), values.getOrDefault("discord", ""), 40,
                    "required".equals(set.discord()), "for example name or name#1234"));
        }
        for (int i = 0; i < set.questions().size(); i++) {
            b.append(PublicUi.area("q" + (i + 1), set.questions().get(i), values.getOrDefault("q" + (i + 1), ""), 600, true, 3));
        }
        if (!set.rules().isEmpty()) {
            b.append("<div style=\"padding:14px 16px;border-radius:20px;background:var(--sc2);color:var(--osc2);white-space:pre-wrap;overflow-wrap:anywhere;max-height:220px;overflow:auto\">")
                    .append(M3.esc(set.rules())).append("</div>");
            b.append("<label style=\"display:flex;gap:10px;align-items:center\"><input type=\"checkbox\" name=\"rules\" value=\"1\"").append(set.rulesRequired() ? " required" : "")
                    .append("> I have read and accept the rules</label>");
        }
        b.append(PublicUi.submit("send", "Send application"));
        String lead = set.intro().isEmpty() ? "Tell us who you are. Staff will review your application." : M3.esc(set.intro());
        return PublicUi.page("Whitelist application", PublicUi.card("how_to_reg", "Whitelist", set.title(), lead, b.toString(), 640));
    }

    private FeatureResponse submit(FeatureRequest r, Settings set) {
        Map<String, String> v = new LinkedHashMap<>();
        v.put("name", NameRules.line(r.form("name"), 32));
        v.put("discord", NameRules.line(r.form("discord"), 60));
        for (int i = 1; i <= ApplicationStore.MAX_ANSWERS; i++) {
            v.put("q" + i, NameRules.text(r.form("q" + i), 600));
        }
        FormGuard.Verdict verdict = guard.check(PURPOSE, r.form(PublicUi.TOKEN), r.form(PublicUi.HONEYPOT));
        if (verdict == FormGuard.Verdict.HONEYPOT) {
            host.audit("WHITELIST_APPLICATION_BOT", "honeypot ip=" + r.clientIp(), "public", r.clientIp());
            return html(PublicUi.page("Whitelist application", PublicUi.card("task_alt", "Whitelist", "Application received", "Thank you.", "", 520)));
        }
        if (verdict != FormGuard.Verdict.OK) {
            return html(form(set, FormGuard.message(verdict), v)).withStatus(verdict == FormGuard.Verdict.TOO_FAST ? 429 : 400);
        }
        if (!ipLimiter.allow("ip|" + r.clientIp())) {
            return html(form(set, "Too many applications from your network. Please try again later.", v)).withStatus(429).withHeader("Retry-After", "3600");
        }
        String name = NameRules.cleanName(v.get("name"));
        if (name == null) {
            return html(form(set, "Enter your Minecraft name: 3 to 16 letters, digits or underscores.", v)).withStatus(400);
        }
        if (!nameLimiter.allow("name|" + NameRules.key(name))) {
            return html(form(set, "This name has been used a lot already. Please try again tomorrow.", v)).withStatus(429);
        }
        String discord = null;
        if (!"off".equals(set.discord())) {
            discord = NameRules.cleanDiscord(v.get("discord"));
            if (discord == null && ("required".equals(set.discord()) || !v.get("discord").isBlank())) {
                return html(form(set, "Enter a valid Discord name or leave the field empty.", v)).withStatus(400);
            }
        }
        List<String> answers = new ArrayList<>();
        for (int i = 0; i < set.questions().size(); i++) {
            String a = v.get("q" + (i + 1));
            if (a.isEmpty()) {
                return html(form(set, "Please answer every question.", v)).withStatus(400);
            }
            answers.add(a);
        }
        if (!set.rules().isEmpty() && set.rulesRequired() && !"1".equals(r.form("rules"))) {
            return html(form(set, "You have to accept the rules.", v)).withStatus(400);
        }
        String uuid = "";
        String verified = "none";
        if (set.lookup()) {
            MojangClient.Lookup found = mojang.apply(name);
            if (found.kind() == MojangClient.Kind.NOT_FOUND) {
                return html(form(set, "That Minecraft account does not exist. Check the spelling.", v)).withStatus(400);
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
                return html(form(set, "This name is already on the whitelist. Just join the server.", v)).withStatus(400);
            }
        }
        if (autoReject != null && store.hasRecentAutoRejection(name, clock.getAsLong(), 24L * 3_600_000L)) {
            return html(form(set, "There is already a pending application for this name.", v)).withStatus(409);
        }
        ApplicationStore.Submitted result = store.submit(name, uuid, discord == null ? "" : discord, answers, verified, autoReject, set.maxPending(), clock.getAsLong());
        if (!result.ok()) {
            return html(form(set, result.message(), v)).withStatus(409);
        }
        host.audit("WHITELIST_APPLICATION_SUBMITTED", "id=" + result.id() + " name=" + name + " ip=" + r.clientIp() + (autoReject != null ? " auto=rejected" : ""), "public", r.clientIp());
        if (set.notifyStaff() && autoReject == null) {
            host.notifyStaff("New whitelist application", "A player applied for the whitelist. Review it in the panel under Community.", FeatureHost.Severity.INFO);
        }
        String link = dash.feature.PublicSite.absolute(host, base() + "?status=" + result.token());
        String body = PublicUi.notice("ok", "Your application was received. Staff will look at it soon.")
                + "<div>Bookmark this link to check the answer later. Nobody else needs it, and it is shown only now:</div>"
                + "<a href=\"" + M3.esc(link) + "\" style=\"overflow-wrap:anywhere;color:var(--p);font-weight:600\">" + M3.esc(link) + "</a>";
        return html(PublicUi.page("Whitelist application", PublicUi.card("task_alt", "Whitelist", "Application received", "", body, 560)));
    }

    private FeatureResponse statusPage(FeatureRequest r, String token) {
        if (!statusLimiter.allow("s|" + r.clientIp()) || statusFailures.blocked("f|" + r.clientIp())) {
            return FeatureResponse.text("Too many requests").withStatus(429).withHeader("Retry-After", "60");
        }
        java.util.Optional<Application> found = store.byToken(token);
        if (found.isEmpty()) {
            statusFailures.allow("f|" + r.clientIp());
            return html(PublicUi.page("Application status", PublicUi.card("link_off", "Whitelist", "Link not found",
                    "This status link is not valid. It may have been deleted after the retention period.", "", 520))).withStatus(404);
        }
        Application a = found.get();
        String title;
        String lead;
        String icon;
        switch (a.status()) {
            case APPROVED -> {
                title = "Approved";
                lead = "You are on the whitelist. Join the server and have fun.";
                icon = "check_circle";
            }
            case REJECTED -> {
                title = "Not approved";
                lead = a.publicReason().isEmpty() ? "Your application was not approved." : "Your application was not approved. Reason: " + a.publicReason();
                icon = "cancel";
            }
            default -> {
                title = "Waiting for review";
                lead = "Staff have not decided yet. Check this page again later.";
                icon = "hourglass_top";
            }
        }
        return html(PublicUi.page("Application status", PublicUi.card(icon, "Whitelist application", title, M3.esc(lead), "", 520)));
    }

    // ------------------------------------------------------------------ staff side

    @Override
    public List<Route> routes() {
        return List.of(
                Route.get(PAGE, READ, this::adminPage),
                Route.post(PAGE + "/decide", WRITE, this::decide),
                Route.post(PAGE + "/delete", WRITE, this::delete),
                Route.post(PAGE + "/settings", WRITE, this::saveSettings).adminOnly());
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
        ApplicationStore s = store;
        String id = r.form("id");
        boolean approve = "approve".equals(r.form("decision"));
        java.util.Optional<Application> app = s.byId(id);
        if (app.isEmpty()) {
            return AdminUi.back(PAGE, "Application not found.", true);
        }
        Application a = app.get();
        if (a.status() != ApplicationStore.Status.PENDING) {
            return AdminUi.back(PAGE, "This application was already decided.", true);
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
            return AdminUi.back(PAGE, "Write a reason or choose a template for the rejection.", true);
        }
        if (approve) {
            FeatureHost.Guard guardrail = host.checkGuardrails("whitelist_add", r.user(), reason, Map.of("player", a.name()));
            if (guardrail != null && !guardrail.allowed()) {
                host.audit("WHITELIST_APPLICATION_REFUSED_GUARDRAIL", "id=" + a.id() + " name=" + a.name(), r.user(), r.clientIp());
                return AdminUi.back(PAGE, guardrail.message().isEmpty() ? "The guardrails did not allow this." : guardrail.message(), true);
            }
            CommunityPlatform p = platform.get();
            if (p == null || !p.whitelistAdd(a.name())) {
                return AdminUi.back(PAGE, "The player could not be added to the whitelist.", true);
            }
        }
        ApplicationStore.Decision d = s.decide(id, approve, r.user(), reason, reason, approve && set.welcome(), clock.getAsLong());
        if (!d.ok()) {
            return AdminUi.back(PAGE, d.message(), true);
        }
        host.audit(approve ? "WHITELIST_APPLICATION_APPROVED" : "WHITELIST_APPLICATION_REJECTED", "id=" + a.id() + " name=" + a.name()
                + (reason.isEmpty() ? "" : " reason=" + reason), r.user(), r.clientIp());
        if (set.notifyStaff()) {
            host.notifyStaff("Whitelist application " + (approve ? "approved" : "rejected"), a.name() + " was " + (approve ? "approved" : "rejected") + " by " + r.user() + ".", FeatureHost.Severity.INFO);
        }
        return AdminUi.back(PAGE, approve ? a.name() + " is now on the whitelist." : "The application was rejected.", false);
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
        h.configSet(P + "join-hint-text", NameRules.line(r.form("join_hint_text"), 200));
        h.configSet(P + "welcome-enabled", "1".equals(r.form("welcome_enabled")));
        h.configSet(P + "welcome", NameRules.line(r.form("welcome"), 200));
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
        boolean write = r.can(WRITE);
        Settings set = settings();
        StringBuilder html = new StringBuilder("<div style=\"display:flex;flex-direction:column;gap:16px;max-width:960px\">");
        html.append(AdminUi.notice(r));
        html.append(M3.section("how_to_reg", "Whitelist applications", set.enabled() ? M3.chip("On", "ok") : M3.chip("Off", "neutral"),
                "<div style=\"color:var(--onv);font-size:14px\">" + (set.enabled() ? "The public form is open at <b>" + M3.esc(base()) + "</b>."
                        : "The form is switched off. The main admin turns it on in the settings below.")
                        + " The whitelist itself is " + (platform.get() != null && platform.get().whitelistEnabled() ? "switched on" : "switched off")
                        + " on the server.</div>" + PublicSiteUi.urlRow(dash.feature.PublicSite.of(host), ID + "|path")));
        html.append(M3.section("inbox", "Waiting for review", null, list(true, set, write)));
        html.append(M3.section("history", "Decided", null, list(false, set, write)));
        html.append(M3.section("tune", "Settings", null, settingsForm(set, r.isMainAdmin())));
        return FeatureResponse.page("Whitelist applications", html.append("</div>").toString());
    }

    private String list(boolean pending, Settings set, boolean write) {
        List<Application> rows = new ArrayList<>();
        for (Application a : store.all()) {
            if ((a.status() == ApplicationStore.Status.PENDING) == pending) {
                rows.add(a);
            }
        }
        if (rows.isEmpty()) {
            return M3.empty(pending ? "inbox" : "history", pending ? "Nothing is waiting" : "Nothing decided yet", null);
        }
        StringBuilder b = new StringBuilder("<div style=\"display:flex;flex-direction:column;gap:10px\">");
        int shown = 0;
        for (Application a : rows) {
            if (shown++ >= 50) {
                break;
            }
            String chip = switch (a.status()) {
                case PENDING -> M3.chip("Pending", "warn");
                case APPROVED -> M3.chip("Approved", "ok");
                case REJECTED -> M3.chip("Rejected", "err");
            };
            b.append("<details style=\"background:var(--bg);border-radius:20px;padding:12px 16px\"><summary style=\"cursor:pointer;display:flex;gap:10px;align-items:center;flex-wrap:wrap\">")
                    .append("<b style=\"overflow-wrap:anywhere\">").append(M3.esc(a.name())).append("</b>").append(chip)
                    .append("verified".equals(a.mojang()) ? M3.chip("Mojang verified", "info") : "")
                    .append("<span style=\"font-size:12px;color:var(--onv)\">").append(M3.esc(AdminUi.stamp(a.createdAt()))).append("</span></summary>")
                    .append("<div style=\"display:flex;flex-direction:column;gap:10px;margin-top:10px\">");
            if (!a.discord().isEmpty()) {
                b.append(M3.row("forum", "Discord", M3.esc(a.discord()), null, "14px"));
            }
            for (int i = 0; i < a.answers().size(); i++) {
                String q = i < set.questions().size() ? set.questions().get(i) : "Question " + (i + 1);
                b.append("<div><div style=\"font-size:12px;color:var(--onv)\">").append(M3.esc(q)).append("</div>").append(PublicUi.multiline(a.answers().get(i))).append("</div>");
            }
            if (!pending) {
                b.append(M3.row("gavel", "Decision by " + M3.esc(a.decidedBy()), M3.esc(AdminUi.stamp(a.decidedAt())) + (a.reason().isEmpty() ? "" : " &middot; " + M3.esc(a.reason())), null, "14px"));
            }
            if (write) {
                if (pending) {
                    b.append(decideForms(a, set));
                }
                b.append(AdminUi.formOpen(PAGE + "/delete")).append(M3.hidden("id", a.id()))
                        .append("<div>").append(M3.button("text", "delete", "Delete record", M3.confirm("delete", "Delete this application?", "The record and its status link are removed.", "Delete", true)))
                        .append("</div></form>");
            }
            b.append("</div></details>");
        }
        return b.append("</div>").toString();
    }

    private String decideForms(Application a, Settings set) {
        StringBuilder templates = new StringBuilder("<option value=\"\">(no template)</option>");
        for (int i = 0; i < set.templates().size(); i++) {
            templates.append("<option value=\"").append(i).append("\">").append(M3.esc(set.templates().get(i))).append("</option>");
        }
        return AdminUi.formOpen(PAGE + "/decide") + M3.hidden("id", a.id())
                + M3.field("Reason for a rejection (the applicant can read it)", "<input name=\"reason\" maxlength=\"300\" autocomplete=\"off\">", "var(--bg)")
                + M3.field("... or a template", "<select name=\"template\">" + templates + "</select>", "var(--bg)")
                + "<div style=\"display:flex;gap:8px;flex-wrap:wrap\">"
                + M3.button("filled", "check", "Approve and whitelist", "name=\"decision\" value=\"approve\"")
                + M3.button("danger", "close", "Reject", "name=\"decision\" value=\"reject\"") + "</div></form>";
    }

    private String settingsForm(Settings set, boolean admin) {
        boolean dis = !admin;
        FeatureHost h = host;
        StringBuilder b = new StringBuilder();
        if (dis) {
            b.append("<div style=\"color:var(--onv);font-size:14px\">Only the main admin can change these settings.</div>");
        }
        b.append(AdminUi.formOpen(PAGE + "/settings"))
                .append(AdminUi.checkbox("enabled", "Accept applications on the public page", set.enabled(), dis))
                .append(AdminUi.input("title", "Page title", set.title(), 80, dis))
                .append(AdminUi.area("intro", "Introduction text", set.intro(), 600, 2, dis))
                .append(AdminUi.area("rules", "Rules text (with a checkbox to accept; empty = none)", set.rules(), 1200, 4, dis))
                .append(AdminUi.checkbox("rules_required", "Applicants must accept the rules", set.rulesRequired(), dis))
                .append(AdminUi.select("discord", "Discord field", new String[][] {{"off", "Not asked"}, {"optional", "Optional"}, {"required", "Required"}}, set.discord(), dis))
                .append(AdminUi.area("questions", "Questions (one per line, at most 5)", String.join("\n", set.questions()), 900, 4, dis))
                .append(AdminUi.checkbox("lookup", "Check the name at Mojang (contacts api.mojang.com)", set.lookup(), dis))
                .append(AdminUi.area("templates", "Rejection templates (one per line)", String.join("\n", set.templates()), 3000, 4, dis))
                .append(AdminUi.checkbox("notify", "Tell staff about new and decided applications", set.notifyStaff(), dis))
                .append(AdminUi.checkbox("join_hint", "Tell players who are not whitelisted where to apply (needs the public base URL)", h.configBoolean(P + "join-hint", true), dis))
                .append(AdminUi.input("join_hint_text", "Text shown when joining ({url} = address of the form)", h.configString(P + "join-hint-text", ""), 200, dis))
                .append(AdminUi.checkbox("welcome_enabled", "Greet an approved player in game at the next join", set.welcome(), dis))
                .append(AdminUi.input("welcome", "Greeting (& colour codes)", set.welcomeText(), 200, dis))
                .append(AdminUi.input("retention", "Delete decided applications after (days, 0 = never)", Integer.toString(set.retentionDays()), 4, dis))
                .append(AdminUi.input("max_pending", "At most this many waiting applications", Integer.toString(set.maxPending()), 4, dis))
                .append("<div style=\"font-size:13px;color:var(--onv)\">Applications are kept on this server only. Names and answers are personal data: keep the retention short.</div>");
        if (admin) {
            b.append("<div>").append(M3.button("filled", "save", "Save settings", null)).append("</div>");
        }
        return b.append("</form>").toString();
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
            "Only the main admin can change these settings.", "Applications are kept on this server only. Names and answers are personal data: keep the retention short.",
            "The form is switched off. The main admin turns it on in the settings below.", "Open whitelist applications", "This page is not available right now.",
            "Apply for the whitelist", "Whitelist", "Minecraft name", "Your exact in-game name", "Discord name", "Discord name (optional)", "I have read and accept the rules",
            "Send application", "Application received", "Thank you.", "Waiting for review", "Approved", "Not approved", "Link not found",
            "Tell us who you are. Staff will review your application.", "Whitelist application", "Application status", "Whitelist applications",
            "Tell players who are not whitelisted where to apply (needs the public base URL)", "Text shown when joining ({url} = address of the form)");
}
