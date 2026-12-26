package dash.community;

import dash.community.AppealStore.Appeal;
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
import java.util.Optional;
import java.util.function.LongSupplier;
import java.util.function.Supplier;

/**
 * "Ban appeals": a public page (default {@code /appeal}, no login) where a banned player asks for an unban, and the staff page
 * {@code /ban-appeals}. OFF by default; only the main admin can switch it on. The page never says whether a name is banned: it
 * always shows the same generic text, accepts the form for any valid name and answers with the same page and a status link.
 * The truth is on the staff side only: the plugin looks at the ban list when the appeal is sent and keeps the reason, date and
 * banning staff member as a snapshot for the staff. Appeals for names that are not banned, second appeals for a name with an
 * open one, and appeals during the cooldown after a rejection are closed automatically (free text not kept). Staff accept
 * (the ban is removed through the same ban list call as the panel's unban button, after the guardrails, audited) or reject
 * (reason or template, cooldown before the next appeal). The applicant follows the outcome with a one-time status link. Abuse
 * protection: signed form token (CSRF and time trap), honeypot, limits per address and per name, size limits, retention.
 * Platform free.
 */
public final class AppealsModule implements FeatureModule, PublicModule {
    public static final String ID = "ban-appeals";
    public static final String READ = "dash.web.appeals.read";
    public static final String WRITE = "dash.web.appeals.write";
    static final String PAGE = "/ban-appeals";
    static final String P = "features.ban-appeals.";
    static final String PURPOSE = "appeal";
    public static final String DEFAULT_TEMPLATES = "The ban stays. The reason is still valid.\nPlease explain in more detail why you were banned.\n"
            + "We could not verify your account. Please contact staff on Discord.";

    private static volatile AppealsModule active;

    private final LongSupplier clock;
    private final Supplier<CommunityPlatform> platform;
    private final FormGuard guard;
    private final KeyedLimiter ipLimiter;
    private final KeyedLimiter nameLimiter;
    private final KeyedLimiter statusLimiter;
    private final KeyedLimiter statusFailures;
    private final PublicHeads heads;
    private volatile FeatureHost host;
    private volatile AppealStore store;

    public AppealsModule() {
        this(System::currentTimeMillis, CommunityPlatform.Holder::current, 4_000L);
    }

    public AppealsModule(LongSupplier clock, Supplier<CommunityPlatform> platform, long minFormMillis) {
        this(clock, platform, minFormMillis, PublicHeads.shared());
    }

    /** Tests also pass the face lookup of the name preview (no network). */
    public AppealsModule(LongSupplier clock, Supplier<CommunityPlatform> platform, long minFormMillis, PublicHeads heads) {
        this.heads = heads;
        this.clock = clock;
        this.platform = platform;
        this.guard = new FormGuard(clock, minFormMillis, 2L * 3_600_000L);
        this.ipLimiter = new KeyedLimiter(3, 3_600_000L, 20_000, clock);
        this.nameLimiter = new KeyedLimiter(3, 86_400_000L, 20_000, clock);
        this.statusLimiter = new KeyedLimiter(40, 60_000L, 20_000, clock);
        this.statusFailures = new KeyedLimiter(8, 15 * 60_000L, 20_000, clock);
    }

    public static AppealStore currentStore() {
        AppealsModule m = active;
        return m == null ? null : m.store;
    }

    @Override
    public String id() {
        return ID;
    }

    @Override
    public String displayName() {
        return "Ban appeals";
    }

    @Override
    public void onEnable(FeatureHost host) {
        this.host = host;
        this.store = new AppealStore(host.moduleDataDir(ID).resolve("appeals.txt"));
        active = this;
        CommunityPlatform.Holder.appealHint(() -> JoinHints.line(settings().enabled() && host.configBoolean(P + "join-hint", true),
                host.configString(P + "join-hint-text", ""), JoinHints.DEFAULT_APPEAL, JoinHints.url(host, base())));
    }

    @Override
    public void onDisable() {
        CommunityPlatform.Holder.appealHint(null);
        if (active == this) {
            active = null;
        }
    }

    @Override
    public List<BackgroundJob> backgroundJobs() {
        return List.of(new BackgroundJob("appeals-retention", 45_000L, 3_600_000L, h -> purgeNow()));
    }

    public int purgeNow() {
        AppealStore s = store;
        FeatureHost h = host;
        if (s == null || h == null) {
            return 0;
        }
        int removed = s.purge(clock.getAsLong(), (int) h.configLong(P + "retention-days", 30));
        if (removed > 0) {
            h.audit("BAN_APPEALS_PURGED", "removed=" + removed, "retention");
        }
        return removed;
    }

    // ------------------------------------------------------------------ settings

    record Settings(boolean enabled, String title, String intro, int cooldownDays, boolean notifyStaff, int retentionDays, List<String> templates, boolean ticket) {
    }

    Settings settings() {
        return settings(host);
    }

    private static Settings settings(FeatureHost h) {
        if (h == null) {
            return new Settings(false, "Ban appeal", "", 14, true, 30, List.of(), true);
        }
        List<String> templates = new ArrayList<>();
        for (String line : h.configString(P + "templates", DEFAULT_TEMPLATES).split("\n")) {
            String t = NameRules.line(line, 300);
            if (!t.isEmpty() && templates.size() < 10) {
                templates.add(t);
            }
        }
        String title = NameRules.line(h.configString(P + "title", "Ban appeal"), 80);
        return new Settings(h.configBoolean(P + "enabled", false), title.isEmpty() ? "Ban appeal" : title, NameRules.text(h.configString(P + "intro", ""), 600),
                (int) Math.max(0, Math.min(365, h.configLong(P + "cooldown-days", 14))), h.configBoolean(P + "notify", true),
                (int) Math.max(0, Math.min(3650, h.configLong(P + "retention-days", 30))), templates, h.configBoolean(P + "ticket", true));
    }

    String base() {
        FeatureHost h = host;
        return PublicModule.resolvePath(h == null ? "" : h.configString(P + "path", ""), "/appeal");
    }

    // ------------------------------------------------------------------ public side

    @Override
    public List<PublicRoute> publicRoutes() {
        return List.of(PublicRoute.form("path", "/appeal", () -> settings().enabled(), this::publicPage).withTitle("Ban appeal"));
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
            return statusPage(r, token, set);
        }
        return html(form(set, null, Map.of()));
    }

    private static FeatureResponse html(String page) {
        return FeatureResponse.html(page).withHeader("Cache-Control", "no-store");
    }

    /** The public page with other settings, for the preview of the setup assistant; null while the module does not run. */
    static String sample(FeatureHost with) {
        AppealsModule m = active;
        return m == null ? null : AppealPage.form(settings(with), m.base(), "", null, Map.of());
    }

    private String form(Settings set, String error, Map<String, String> v) {
        return AppealPage.form(set, base(), guard.issue(PURPOSE), error, v);
    }

    private FeatureResponse submit(FeatureRequest r, Settings set) {
        Map<String, String> v = new LinkedHashMap<>();
        v.put("name", NameRules.line(r.form("name"), 32));
        v.put("why_banned", NameRules.text(r.form("why_banned"), 1500));
        v.put("why_unban", NameRules.text(r.form("why_unban"), 1500));
        v.put("evidence", NameRules.text(r.form("evidence"), 1500));
        FormGuard.Verdict verdict = guard.check(PURPOSE, r.form(PublicUi.TOKEN), r.form(PublicUi.HONEYPOT));
        if (verdict == FormGuard.Verdict.HONEYPOT) {
            host.audit("BAN_APPEAL_BOT", "honeypot ip=" + r.clientIp(), "public", r.clientIp());
            return html(received(null));
        }
        if (verdict != FormGuard.Verdict.OK) {
            return html(form(set, FormGuard.message(verdict), v)).withStatus(verdict == FormGuard.Verdict.TOO_FAST ? 429 : 400);
        }
        if (!Cooldowns.tune(ipLimiter, Cooldowns.APPEAL_IP).allow("ip|" + r.clientIp())) {
            return html(form(set, "Too many appeals from your network. Please try again later.", v)).withStatus(429).withHeader("Retry-After", Long.toString(ipLimiter.retryAfterSeconds("ip|" + r.clientIp())));
        }
        String name = NameRules.cleanName(v.get("name"));
        if (name == null) {
            return html(form(set, "Enter the Minecraft name: 3 to 16 letters, digits or underscores.", v)).withStatus(400);
        }
        if (!Cooldowns.tune(nameLimiter, Cooldowns.APPEAL_NAME).allow("name|" + NameRules.key(name))) {
            return html(form(set, "Too many appeals were sent for this name. Please try again tomorrow.", v)).withStatus(429);
        }
        if (v.get("why_banned").length() < 10 || v.get("why_unban").length() < 10) {
            return html(form(set, "Please write a few sentences in both text fields.", v)).withStatus(400);
        }
        CommunityPlatform p = platform.get();
        if (p == null) {
            return html(form(set, "The ban list is not available right now. Please try again in a few minutes.", v)).withStatus(503);
        }
        CommunityPlatform.Ban ban = p.ban(name).orElse(null);
        if (ban == null) {
            // Said in the form, right away: no appeal, no ticket and no notice for staff. The limits above still apply, so the
            // form cannot be used to look through a long list of names.
            host.audit("BAN_APPEAL_NOT_BANNED", "name=" + name + " ip=" + r.clientIp(), "public", r.clientIp());
            return html(form(set, "This name is not banned on this server, so there is nothing to appeal. If you cannot join, check the spelling of the name"
                    + " and the server address. For anything else, please open a support ticket.", v)).withStatus(409);
        }
        AppealStore.Submitted result = store.submit(name, v.get("why_banned"), v.get("why_unban"), v.get("evidence"), ban, clock.getAsLong());
        host.audit("BAN_APPEAL_SUBMITTED", "id=" + result.id() + " name=" + name + " result=" + result.status().name().toLowerCase(Locale.ROOT) + " ip=" + r.clientIp(),
                "public", r.clientIp());
        if (result.status() == AppealStore.Status.OPEN) {
            afterOpen(name, result.id(), set, ban);
        }
        return html(received(result.token()));
    }

    /** Work that only happens for a real appeal runs later on the server thread, so the answer takes the same time for every name. */
    private void afterOpen(String name, String id, Settings set, CommunityPlatform.Ban ban) {
        FeatureHost h = host;
        h.runOnServerThread(() -> {
            try {
                if (set.notifyStaff()) {
                    h.notifyStaff("New ban appeal", "A banned player sent an appeal. Review it in the panel under Community.", FeatureHost.Severity.INFO);
                }
                if (set.ticket()) {
                    Appeal a = store.byId(id).orElse(null);
                    dash.web.StaffPage.createDetailed(h.dataDir(), "Ban appeal: " + name, ticketText(a, ban, id),
                            "normal", name, "Public: ban appeals", "appeal");
                }
            } catch (RuntimeException | LinkageError ex) {
                h.warn("Ban appeal follow-up failed", ex);
            }
        });
    }

    private static final java.util.regex.Pattern APPEAL_REF = java.util.regex.Pattern.compile("\\(appeal ([0-9a-f]{8})\\)");

    /** The text of the ticket of an appeal: what the player wrote, and the reference that ties ticket and appeal together. */
    private static String ticketText(Appeal a, CommunityPlatform.Ban ban, String id) {
        StringBuilder b = new StringBuilder("A ban appeal was submitted. Decide on this ticket or on the page " + PAGE + " (appeal " + id + ").");
        if (a != null) {
            b.append("\n\nWhy the player thinks they were banned:\n").append(a.whyBanned());
            b.append("\n\nWhy they should be unbanned:\n").append(a.whyUnban());
            if (!a.evidence().isBlank()) {
                b.append("\n\nEvidence: ").append(a.evidence());
            }
        }
        return b.toString();
    }

    /** The id of the appeal a ticket belongs to, or "" when it is not the ticket of an appeal. */
    public static String appealIdOf(String ticketBody) {
        java.util.regex.Matcher m = APPEAL_REF.matcher(ticketBody == null ? "" : ticketBody);
        return m.find() ? m.group(1) : "";
    }

    /** The ticket of an appeal (the number that staff see in the inbox), or "" when there is none. */
    static String ticketIdOf(java.nio.file.Path dataDir, String appealId) {
        for (dash.web.StaffPage.TicketDetail t : dash.web.StaffPage.tickets(dataDir)) {
            if ("Public: ban appeals".equals(t.author()) && appealId.equals(appealIdOf(t.body()))) {
                return t.id();
            }
        }
        return "";
    }

    /** Writes the outcome into the conversation of the ticket and closes it, so ticket and appeal never disagree. */
    private void closeTicket(String appealId, String user, String text) {
        try {
            String ticket = ticketIdOf(host.dataDir(), appealId);
            if (!ticket.isEmpty()) {
                dash.web.StaffPage.appendReply(host.dataDir(), ticket, user, text, "resolved");
            }
        } catch (RuntimeException ex) {
            host.warn("The ticket of a ban appeal could not be updated", ex);
        }
    }

    /** What the ticket of an appeal shows: the appeal, the ban behind it, and whether the name is still banned. */
    public static dash.web.AppealInfo facts(String appealId) {
        AppealsModule m = active;
        if (m == null || m.store == null || appealId == null) {
            return null;
        }
        Appeal a = m.store.byId(appealId).orElse(null);
        if (a == null) {
            return null;
        }
        CommunityPlatform p = m.platform.get();
        CommunityPlatform.Ban now = p == null ? null : p.ban(a.name()).orElse(null);
        String state = switch (a.status()) {
            case OPEN -> "open";
            case UNBANNED -> "unbanned";
            case REJECTED -> "rejected";
            default -> "closed";
        };
        return new dash.web.AppealInfo(a.id(), a.name(), state, a.whyBanned(), a.whyUnban(), a.evidence(),
                now != null ? now.reason() : a.banReason(), now != null ? now.source() : a.banSource(), now != null ? now.createdMillis() : a.banCreated(),
                now != null ? now.expiresMillis() : 0, now != null && now.byAddress(), now != null, a.decidedBy(), a.reason());
    }

    private String received(String token) {
        return AppealPage.received(token == null ? null : dash.feature.PublicSite.absolute(host, base() + "?status=" + token));
    }

    private FeatureResponse statusPage(FeatureRequest r, String token, Settings set) {
        if (!statusLimiter.allow("s|" + r.clientIp()) || statusFailures.blocked("f|" + r.clientIp())) {
            return FeatureResponse.text("Too many requests").withStatus(429).withHeader("Retry-After", "60");
        }
        Optional<Appeal> found = store.byToken(token);
        if (found.isEmpty()) {
            statusFailures.allow("f|" + r.clientIp());
            return html(AppealPage.notFound()).withStatus(404);
        }
        Appeal a = found.get();
        long now = clock.getAsLong();
        return html(switch (a.status()) {
            case UNBANNED -> AppealPage.status("unbanned", "", 0, now, base());
            case REJECTED -> AppealPage.status("rejected", a.reason(), a.cooldownUntil(), now, base());
            case COOLDOWN -> AppealPage.status("cooldown", "", store.cooldownUntil(a.name(), now), now, base());
            default -> AppealPage.status("open", "", 0, now, base());
        });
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
        return List.of(NavItem.of("Ban appeals", PAGE, "gavel", READ).inGroup("Community").withBadge(() -> {
            AppealStore s = store;
            return s == null ? 0 : s.openCount();
        }));
    }

    @Override
    public List<ApiEndpoint> apiEndpoints() {
        return List.of(ApiEndpoint.get("list", READ, r -> FeatureResponse.json(McpJson.write(describe(r.query("status"), 100)))));
    }

    @Override
    public List<SettingsSection> settingsSections() {
        return List.of(new SettingsSection("appeals", "Ban appeals", "gavel", READ,
                () -> "<div style=\"display:flex;flex-direction:column;gap:8px\"><div>The public appeal page is " + (settings().enabled() ? "<b>on</b>" : "<b>off</b>") + ".</div>"
                        + M3.linkButton("tonal", "arrow_forward", "Open ban appeals", PAGE, null) + "</div>"));
    }

    private FeatureResponse decide(FeatureRequest r) {
        Verdict verdict = decideForm(r);
        return AdminUi.back(PAGE, verdict.message(), !verdict.ok());
    }

    /** The decision of the queue (one click, undo window in the page): the same checks and outcome as {@code /decide}, answered as JSON. */
    private FeatureResponse decision(FeatureRequest r) {
        Verdict verdict = decideForm(r);
        return FeatureResponse.json(McpJson.write(Map.of("ok", verdict.ok(), "message", verdict.message())));
    }

    private Verdict decideForm(FeatureRequest r) {
        AppealStore s = store;
        Appeal a = s.byId(r.form("id")).orElse(null);
        if (a == null) {
            return new Verdict(false, "Appeal not found.");
        }
        if (a.status() != AppealStore.Status.OPEN) {
            return new Verdict(false, "This appeal was already decided or closed.");
        }
        Settings set = settings();
        String decision = r.form("decision") == null ? "" : r.form("decision");
        String reason = NameRules.line(r.form("reason"), 300);
        if (!"unban".equals(decision) && reason.isEmpty() && !"close".equals(decision)) {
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
        int cooldown = "unban".equals(decision) || "close".equals(decision) ? 0
                : (int) Long.parseLong(AdminUi.number(r, "cooldown", 0, 365, set.cooldownDays()));
        return decideCore(a, decision, reason, cooldown, r.user(), r.clientIp());
    }

    /** The outcome of a decision: a sentence for the staff member and whether it worked. */
    public record Verdict(boolean ok, String message) {
    }

    /**
     * Decides the open appeal {@code id} for a staff member who is not on the web form (the in-game command): {@code accept}
     * unbans the name, otherwise the appeal is rejected with {@code reason} and the configured cooldown. Guardrails, ban list
     * change, audit entry and staff note are the ones of the panel's buttons; the caller has already checked {@link #WRITE}.
     */
    public static Verdict decideNow(String id, boolean accept, String reason, String user, String source) {
        AppealsModule m = active;
        if (m == null || m.store == null || m.host == null) {
            return new Verdict(false, "Ban appeals are not available right now.");
        }
        Appeal a = m.store.byId(id).orElse(null);
        if (a == null) {
            return new Verdict(false, "Appeal not found.");
        }
        if (a.status() != AppealStore.Status.OPEN) {
            return new Verdict(false, "This appeal was already decided or closed.");
        }
        String clean = NameRules.line(reason, 300);
        if (!accept && clean.isEmpty()) {
            return new Verdict(false, "Write a reason for the rejection.");
        }
        return m.decideCore(a, accept ? "unban" : "reject", clean, accept ? 0 : m.settings().cooldownDays(), user, source);
    }

    /** {@code decision} is "unban", "close" (the name is not banned) or anything else for a rejection. */
    private Verdict decideCore(Appeal a, String decision, String reason, int cooldown, String user, String ip) {
        AppealStore s = store;
        Settings set = settings();
        if ("unban".equals(decision)) {
            FeatureHost.Guard guardrail = host.checkGuardrails("unban", user, reason, Map.of("player", a.name()));
            if (guardrail != null && !guardrail.allowed()) {
                host.audit("BAN_APPEAL_REFUSED_GUARDRAIL", "id=" + a.id() + " name=" + a.name(), user, ip);
                return new Verdict(false, guardrail.message().isEmpty() ? "The guardrails did not allow this." : guardrail.message());
            }
            CommunityPlatform p = platform.get();
            if (p == null) {
                return new Verdict(false, "The ban list is not available right now.");
            }
            boolean was = p.pardon(a.name());
            AppealStore.Decision d = s.decide(a.id(), true, user, reason, 0, clock.getAsLong());
            if (!d.ok()) {
                return new Verdict(false, d.message());
            }
            host.audit("BAN_APPEAL_UNBANNED", "id=" + a.id() + " name=" + a.name() + " wasBanned=" + was + (reason.isEmpty() ? "" : " reason=" + reason), user, ip);
            if (set.notifyStaff()) {
                host.notifyStaff("Ban appeal accepted", a.name() + " was unbanned by " + user + " after an appeal.", FeatureHost.Severity.WARNING);
            }
            closeTicket(a.id(), user, "Appeal accepted: " + a.name() + (was ? " was unbanned" : " was not banned any more; the appeal is closed as accepted") + " by " + user + "."
                    + (reason.isEmpty() ? "" : "\n" + reason));
            return new Verdict(true, a.name() + (was ? " was unbanned." : " was not banned any more; the appeal is closed as accepted."));
        }
        boolean close = "close".equals(decision);
        if (!close && reason.isEmpty()) {
            return new Verdict(false, "Write a reason or choose a template for the rejection.");
        }
        AppealStore.Decision d = s.decide(a.id(), false, user, close ? "Closed: the name is not banned." : reason, cooldown, clock.getAsLong());
        if (!d.ok()) {
            return new Verdict(false, d.message());
        }
        host.audit("BAN_APPEAL_REJECTED", "id=" + a.id() + " name=" + a.name() + " cooldownDays=" + cooldown + (reason.isEmpty() ? "" : " reason=" + reason), user, ip);
        closeTicket(a.id(), user, close ? "Appeal closed by " + user + ": the name is not banned any more."
                : "Appeal rejected by " + user + "." + (reason.isEmpty() ? "" : "\n" + reason) + (cooldown > 0 ? "\nA new appeal is possible after " + cooldown + " days." : ""));
        return new Verdict(true, "The appeal was rejected.");
    }

    private FeatureResponse delete(FeatureRequest r) {
        Appeal a = store.byId(r.form("id")).orElse(null);
        if (a == null || !store.delete(a.id())) {
            return AdminUi.back(PAGE, "Appeal not found.", true);
        }
        host.audit("BAN_APPEAL_DELETED", "id=" + a.id() + " status=" + a.status().name(), r.user(), r.clientIp());
        return AdminUi.back(PAGE, "The appeal was deleted.", false);
    }

    private FeatureResponse saveSettings(FeatureRequest r) {
        FeatureHost h = host;
        List<String> templates = new ArrayList<>();
        for (String line : (r.form("templates") == null ? "" : r.form("templates")).split("\n")) {
            String t = NameRules.line(line, 300);
            if (!t.isEmpty() && templates.size() < 10) {
                templates.add(t);
            }
        }
        h.configSet(P + "enabled", "1".equals(r.form("enabled")));
        h.configSet(P + "title", NameRules.line(r.form("title"), 80));
        h.configSet(P + "intro", NameRules.text(r.form("intro"), 600));
        h.configSet(P + "cooldown-days", Long.parseLong(AdminUi.number(r, "cooldown_days", 0, 365, 14)));
        h.configSet(P + "templates", String.join("\n", templates));
        h.configSet(P + "notify", "1".equals(r.form("notify")));
        h.configSet(P + "ticket", "1".equals(r.form("ticket")));
        h.configSet(P + "join-hint", "1".equals(r.form("join_hint")));
        h.configSet(P + "join-hint-text", NameRules.lines(r.form("join_hint_text"), JoinHints.MAX_TEMPLATE, JoinHints.MAX_LINES));
        h.configSet(P + "retention-days", Long.parseLong(AdminUi.number(r, "retention", 0, 3650, 30)));
        h.audit("BAN_APPEAL_SETTINGS_CHANGED", "enabled=" + "1".equals(r.form("enabled")), r.user(), r.clientIp());
        return AdminUi.back(PAGE, "The settings were saved.", false);
    }

    private FeatureResponse adminPage(FeatureRequest r) {
        if (host == null || store == null) {
            return FeatureResponse.page("Ban appeals", M3.banner("info", "This page is not available right now.", "info"));
        }
        return FeatureResponse.page("Ban appeals", AppealsAdminPage.render(settings(), store, platform.get(), host, base(), r.can(WRITE), dash.feature.Manage.may(r), AdminUi.notice(r)));
    }

    // ------------------------------------------------------------------ MCP

    static Map<String, Object> describe(String statusFilter, int limit) {
        AppealStore s = currentStore();
        Map<String, Object> out = new LinkedHashMap<>();
        if (s == null) {
            out.put("available", Boolean.FALSE);
            return out;
        }
        AppealStore.Status filter = AppealStore.Status.parse(statusFilter);
        List<Object> list = new ArrayList<>();
        for (Appeal a : s.all()) {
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
            m.put("banReason", a.banReason());
            m.put("banSince", a.banCreated());
            m.put("banBy", a.banSource());
            list.add(m);
        }
        out.put("available", Boolean.TRUE);
        out.put("open", (long) s.openCount());
        out.put("appeals", list);
        return out;
    }

    /** The MCP tool {@code list_appeals}: read-only; the appeal texts of the players are not included. */
    public static McpResult mcpList(Map<String, Object> args) {
        if (currentStore() == null) {
            return McpResult.error("Ban appeals are not running on this server.");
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
            "Ban appeals", "Open appeals", "Decided and closed", "Settings", "Open", "Unbanned", "Rejected", "Not banned", "Duplicate", "Cooldown", "Still banned", "Not banned now",
            "Ban when the appeal was sent", "Why they say they were banned", "Why the ban should be lifted", "Evidence", "Delete record", "Delete this appeal?",
            "The record and its status link are removed.", "Delete", "Reason (the applicant can read it; optional for an unban)", "... or a template for a rejection",
            "Cooldown after a rejection (days)", "Accept and unban", "Reject", "Close (not banned)", "Unban", "The ban is removed now. The guardrails and the audit log apply.",
            "Accept appeals on the public page", "Page title", "Introduction text", "Days to wait after a rejected appeal",
            "Rejection templates (one per line)", "Tell staff about new appeals and unbans", "Also add a ticket of type appeal to the staff inbox",
            "Add the appeal address to the message a banned player sees (uses the public address)", "Text added when a banned player joins ({url} = address of the form)",
            "Delete decided appeals after (days, 0 = never)", "Save settings", "Your account may not change these settings.",
            "Appeals are kept on this server only. They contain personal data: keep the retention short. Only bans of the name ban list are checked; IP bans cannot be matched to a name.",
            "The page is switched off. The main admin turns it on in the settings below.", "No open appeals", "Nothing here yet", "Open ban appeals", "This page is not available right now.",
            "Ban appeal", "Appeals", "Minecraft name", "The exact name that was banned", "Why do you think you were banned?", "Why should the ban be lifted?",
            "Evidence (optional): links or a description", "Send appeal", "Appeal received", "Ban lifted", "Appeal rejected", "Please wait", "Link not found", "Appeal status",
            "Explain what happened. Be honest and polite.");
}
