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
    private volatile FeatureHost host;
    private volatile AppealStore store;

    public AppealsModule() {
        this(System::currentTimeMillis, CommunityPlatform.Holder::current, 4_000L);
    }

    public AppealsModule(LongSupplier clock, Supplier<CommunityPlatform> platform, long minFormMillis) {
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
        FeatureHost h = host;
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

    private String form(Settings set, String error, Map<String, String> v) {
        StringBuilder b = new StringBuilder();
        if (error != null) {
            b.append(PublicUi.notice("err", M3.esc(error)));
        }
        b.append(PublicUi.notice("info", "If this name is banned you can submit an appeal here. Staff read every appeal. Please send only one."
                + (set.cooldownDays() > 0 ? " After a rejected appeal you have to wait " + set.cooldownDays() + " days before you can send another one." : "")));
        b.append(PublicUi.formStart(base(), guard.issue(PURPOSE)));
        b.append(PublicUi.input("name", "Minecraft name", v.getOrDefault("name", ""), 16, true, "The exact name that was banned"));
        b.append(PublicUi.area("why_banned", "Why do you think you were banned?", v.getOrDefault("why_banned", ""), 1500, true, 4));
        b.append(PublicUi.area("why_unban", "Why should the ban be lifted?", v.getOrDefault("why_unban", ""), 1500, true, 4));
        b.append(PublicUi.area("evidence", "Evidence (optional): links or a description", v.getOrDefault("evidence", ""), 1500, false, 3));
        b.append(PublicUi.submit("send", "Send appeal"));
        String lead = set.intro().isEmpty() ? "Explain what happened. Be honest and polite." : M3.esc(set.intro());
        return PublicUi.page("Ban appeal", PublicUi.card("gavel", "Appeals", set.title(), lead, b.toString(), 680));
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
        if (!ipLimiter.allow("ip|" + r.clientIp())) {
            return html(form(set, "Too many appeals from your network. Please try again later.", v)).withStatus(429).withHeader("Retry-After", "3600");
        }
        String name = NameRules.cleanName(v.get("name"));
        if (name == null) {
            return html(form(set, "Enter the Minecraft name: 3 to 16 letters, digits or underscores.", v)).withStatus(400);
        }
        if (!nameLimiter.allow("name|" + NameRules.key(name))) {
            return html(form(set, "Too many appeals were sent for this name. Please try again tomorrow.", v)).withStatus(429);
        }
        if (v.get("why_banned").length() < 10 || v.get("why_unban").length() < 10) {
            return html(form(set, "Please write a few sentences in both text fields.", v)).withStatus(400);
        }
        CommunityPlatform p = platform.get();
        CommunityPlatform.Ban ban = p == null ? null : p.ban(name).orElse(null);
        AppealStore.Submitted result = store.submit(name, v.get("why_banned"), v.get("why_unban"), v.get("evidence"), ban, clock.getAsLong());
        host.audit("BAN_APPEAL_SUBMITTED", "id=" + result.id() + " name=" + name + " result=" + result.status().name().toLowerCase(Locale.ROOT) + " ip=" + r.clientIp(),
                "public", r.clientIp());
        if (result.status() == AppealStore.Status.OPEN) {
            afterOpen(name, result.id(), set);
        }
        return html(received(result.token()));
    }

    /** Work that only happens for a real appeal runs later on the server thread, so the answer takes the same time for every name. */
    private void afterOpen(String name, String id, Settings set) {
        FeatureHost h = host;
        h.runOnServerThread(() -> {
            try {
                if (set.notifyStaff()) {
                    h.notifyStaff("New ban appeal", "A banned player sent an appeal. Review it in the panel under Community.", FeatureHost.Severity.INFO);
                }
                if (set.ticket()) {
                    dash.web.StaffPage.createDetailed(h.dataDir(), "Ban appeal: " + name, "A ban appeal was submitted. Review it in the panel: " + PAGE + " (appeal " + id + ").",
                            "normal", name, "Public: ban appeals", "appeal");
                }
            } catch (RuntimeException | LinkageError ex) {
                h.warn("Ban appeal follow-up failed", ex);
            }
        });
    }

    private String received(String token) {
        String body = PublicUi.notice("ok", "Your appeal was received. If the name is banned, staff will read it.");
        if (token != null) {
            String link = dash.feature.PublicSite.absolute(host, base() + "?status=" + token);
            body += "<div>Bookmark this link to see the answer later. It is shown only now:</div><a href=\"" + M3.esc(link)
                    + "\" style=\"overflow-wrap:anywhere;color:var(--p);font-weight:600\">" + M3.esc(link) + "</a>";
        }
        return PublicUi.page("Ban appeal", PublicUi.card("task_alt", "Appeals", "Appeal received", "", body, 560));
    }

    private FeatureResponse statusPage(FeatureRequest r, String token, Settings set) {
        if (!statusLimiter.allow("s|" + r.clientIp()) || statusFailures.blocked("f|" + r.clientIp())) {
            return FeatureResponse.text("Too many requests").withStatus(429).withHeader("Retry-After", "60");
        }
        Optional<Appeal> found = store.byToken(token);
        if (found.isEmpty()) {
            statusFailures.allow("f|" + r.clientIp());
            return html(PublicUi.page("Appeal status", PublicUi.card("link_off", "Appeals", "Link not found",
                    "This status link is not valid. It may have been deleted after the retention period.", "", 520))).withStatus(404);
        }
        Appeal a = found.get();
        String title;
        String lead;
        String icon;
        switch (a.status()) {
            case UNBANNED -> {
                title = "Ban lifted";
                lead = "Your appeal was accepted. You can join the server again.";
                icon = "check_circle";
            }
            case REJECTED -> {
                title = "Appeal rejected";
                lead = (a.reason().isEmpty() ? "Your appeal was rejected." : "Your appeal was rejected. Reason: " + a.reason())
                        + (a.cooldownUntil() > 0 ? " You can send a new appeal after " + AdminUi.stamp(a.cooldownUntil()) + "." : "");
                icon = "cancel";
            }
            case COOLDOWN -> {
                long until = store.cooldownUntil(a.name(), clock.getAsLong());
                title = "Please wait";
                lead = "Appeals for this name are paused after a recent rejection" + (until > 0 ? " until " + AdminUi.stamp(until) : "") + ".";
                icon = "hourglass_top";
            }
            default -> {
                title = "Appeal received";
                lead = "If the name is banned, staff will read your appeal and answer here. Check this page again later.";
                icon = "hourglass_top";
            }
        }
        return html(PublicUi.page("Appeal status", PublicUi.card(icon, "Appeals", title, M3.esc(lead), "", 520)));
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
        AppealStore s = store;
        Appeal a = s.byId(r.form("id")).orElse(null);
        if (a == null) {
            return AdminUi.back(PAGE, "Appeal not found.", true);
        }
        if (a.status() != AppealStore.Status.OPEN) {
            return AdminUi.back(PAGE, "This appeal was already decided or closed.", true);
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
        if ("unban".equals(decision)) {
            FeatureHost.Guard guardrail = host.checkGuardrails("unban", r.user(), reason, Map.of("player", a.name()));
            if (guardrail != null && !guardrail.allowed()) {
                host.audit("BAN_APPEAL_REFUSED_GUARDRAIL", "id=" + a.id() + " name=" + a.name(), r.user(), r.clientIp());
                return AdminUi.back(PAGE, guardrail.message().isEmpty() ? "The guardrails did not allow this." : guardrail.message(), true);
            }
            CommunityPlatform p = platform.get();
            if (p == null) {
                return AdminUi.back(PAGE, "The ban list is not available right now.", true);
            }
            boolean was = p.pardon(a.name());
            AppealStore.Decision d = s.decide(a.id(), true, r.user(), reason, 0, clock.getAsLong());
            if (!d.ok()) {
                return AdminUi.back(PAGE, d.message(), true);
            }
            host.audit("BAN_APPEAL_UNBANNED", "id=" + a.id() + " name=" + a.name() + " wasBanned=" + was + (reason.isEmpty() ? "" : " reason=" + reason), r.user(), r.clientIp());
            if (set.notifyStaff()) {
                host.notifyStaff("Ban appeal accepted", a.name() + " was unbanned by " + r.user() + " after an appeal.", FeatureHost.Severity.WARNING);
            }
            return AdminUi.back(PAGE, a.name() + (was ? " was unbanned." : " was not banned any more; the appeal is closed as accepted."), false);
        }
        boolean close = "close".equals(decision);
        if (!close && reason.isEmpty()) {
            return AdminUi.back(PAGE, "Write a reason or choose a template for the rejection.", true);
        }
        int cooldown = close ? 0 : (int) Long.parseLong(AdminUi.number(r, "cooldown", 0, 365, set.cooldownDays()));
        AppealStore.Decision d = s.decide(a.id(), false, r.user(), close ? "Closed: the name is not banned." : reason, cooldown, clock.getAsLong());
        if (!d.ok()) {
            return AdminUi.back(PAGE, d.message(), true);
        }
        host.audit("BAN_APPEAL_REJECTED", "id=" + a.id() + " name=" + a.name() + " cooldownDays=" + cooldown + (reason.isEmpty() ? "" : " reason=" + reason), r.user(), r.clientIp());
        return AdminUi.back(PAGE, "The appeal was rejected.", false);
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
        h.configSet(P + "join-hint-text", NameRules.line(r.form("join_hint_text"), 200));
        h.configSet(P + "retention-days", Long.parseLong(AdminUi.number(r, "retention", 0, 3650, 30)));
        h.audit("BAN_APPEAL_SETTINGS_CHANGED", "enabled=" + "1".equals(r.form("enabled")), r.user(), r.clientIp());
        return AdminUi.back(PAGE, "The settings were saved.", false);
    }

    private FeatureResponse adminPage(FeatureRequest r) {
        if (host == null || store == null) {
            return FeatureResponse.page("Ban appeals", M3.banner("info", "This page is not available right now.", "info"));
        }
        boolean write = r.can(WRITE);
        Settings set = settings();
        StringBuilder html = new StringBuilder("<div style=\"display:flex;flex-direction:column;gap:16px;max-width:960px\">");
        html.append(AdminUi.notice(r));
        html.append(M3.section("gavel", "Ban appeals", set.enabled() ? M3.chip("On", "ok") : M3.chip("Off", "neutral"),
                "<div style=\"color:var(--onv);font-size:14px\">" + (set.enabled() ? "The public page is open at <b>" + M3.esc(base()) + "</b>. It never shows whether a name is banned."
                        : "The page is switched off. The main admin turns it on in the settings below.") + "</div>" + PublicSiteUi.urlRow(dash.feature.PublicSite.of(host), ID + "|path")));
        html.append(M3.section("inbox", "Open appeals", null, list(true, write, set)));
        html.append(M3.section("history", "Decided and closed", null, list(false, write, set)));
        html.append(M3.section("tune", "Settings", null, settingsForm(set, r.isMainAdmin())));
        return FeatureResponse.page("Ban appeals", html.append("</div>").toString());
    }

    private String list(boolean open, boolean write, Settings set) {
        List<Appeal> rows = new ArrayList<>();
        for (Appeal a : store.all()) {
            if ((a.status() == AppealStore.Status.OPEN) == open) {
                rows.add(a);
            }
        }
        if (rows.isEmpty()) {
            return M3.empty(open ? "inbox" : "history", open ? "No open appeals" : "Nothing here yet", null);
        }
        CommunityPlatform p = platform.get();
        StringBuilder b = new StringBuilder("<div style=\"display:flex;flex-direction:column;gap:10px\">");
        int shown = 0;
        for (Appeal a : rows) {
            if (shown++ >= 50) {
                break;
            }
            String chip = switch (a.status()) {
                case OPEN -> M3.chip("Open", "warn");
                case UNBANNED -> M3.chip("Unbanned", "ok");
                case REJECTED -> M3.chip("Rejected", "err");
                case NOT_BANNED -> M3.chip("Not banned", "neutral");
                case DUPLICATE -> M3.chip("Duplicate", "neutral");
                case COOLDOWN -> M3.chip("Cooldown", "neutral");
            };
            b.append("<details style=\"background:var(--bg);border-radius:20px;padding:12px 16px\"").append(open ? " open" : "").append("><summary style=\"cursor:pointer;display:flex;gap:10px;align-items:center;flex-wrap:wrap\">")
                    .append("<b style=\"overflow-wrap:anywhere\">").append(M3.esc(a.name())).append("</b>").append(chip)
                    .append("<span style=\"font-size:12px;color:var(--onv)\">").append(M3.esc(AdminUi.stamp(a.createdAt()))).append("</span></summary>")
                    .append("<div style=\"display:flex;flex-direction:column;gap:10px;margin-top:10px\">");
            if (a.status() == AppealStore.Status.OPEN) {
                boolean stillBanned = p != null && p.ban(a.name()).isPresent();
                b.append(M3.row("gavel", "Ban when the appeal was sent", M3.esc(a.banReason().isEmpty() ? "(no reason given)" : a.banReason()) + " &middot; since "
                        + M3.esc(AdminUi.stamp(a.banCreated())) + " &middot; by " + M3.esc(a.banSource().isEmpty() ? "unknown" : a.banSource()),
                        stillBanned ? M3.chip("Still banned", "warn") : M3.chip("Not banned now", "ok"), "14px"));
                b.append("<div><div style=\"font-size:12px;color:var(--onv)\">Why they say they were banned</div>").append(PublicUi.multiline(a.whyBanned())).append("</div>");
                b.append("<div><div style=\"font-size:12px;color:var(--onv)\">Why the ban should be lifted</div>").append(PublicUi.multiline(a.whyUnban())).append("</div>");
                if (!a.evidence().isEmpty()) {
                    b.append("<div><div style=\"font-size:12px;color:var(--onv)\">Evidence</div>").append(PublicUi.multiline(a.evidence())).append("</div>");
                }
            } else {
                b.append(M3.row("info", M3.esc(a.decidedBy().isEmpty() ? "Closed" : "Closed by " + a.decidedBy()), M3.esc(AdminUi.stamp(a.decidedAt())) + (a.reason().isEmpty() ? "" : " &middot; " + M3.esc(a.reason()))
                        + (a.cooldownUntil() > 0 ? " &middot; cooldown until " + M3.esc(AdminUi.stamp(a.cooldownUntil())) : ""), null, "14px"));
            }
            if (write) {
                if (a.status() == AppealStore.Status.OPEN) {
                    b.append(decideForm(a, set));
                }
                b.append(AdminUi.formOpen(PAGE + "/delete")).append(M3.hidden("id", a.id())).append("<div>")
                        .append(M3.button("text", "delete", "Delete record", M3.confirm("delete", "Delete this appeal?", "The record and its status link are removed.", "Delete", true)))
                        .append("</div></form>");
            }
            b.append("</div></details>");
        }
        return b.append("</div>").toString();
    }

    private String decideForm(Appeal a, Settings set) {
        StringBuilder templates = new StringBuilder("<option value=\"\">(no template)</option>");
        for (int i = 0; i < set.templates().size(); i++) {
            templates.append("<option value=\"").append(i).append("\">").append(M3.esc(set.templates().get(i))).append("</option>");
        }
        return AdminUi.formOpen(PAGE + "/decide") + M3.hidden("id", a.id())
                + M3.field("Reason (the applicant can read it; optional for an unban)", "<input name=\"reason\" maxlength=\"300\" autocomplete=\"off\">", "var(--bg)")
                + M3.field("... or a template for a rejection", "<select name=\"template\">" + templates + "</select>", "var(--bg)")
                + M3.field("Cooldown after a rejection (days)", "<input name=\"cooldown\" inputmode=\"numeric\" value=\"" + set.cooldownDays() + "\">", "var(--bg)")
                + "<div style=\"display:flex;gap:8px;flex-wrap:wrap\">"
                + M3.button("filled", "lock_open", "Accept and unban", "name=\"decision\" value=\"unban\" " + M3.confirm("lock_open", "Unban " + a.name() + "?", "The ban is removed now. The guardrails and the audit log apply.", "Unban", false))
                + M3.button("danger", "close", "Reject", "name=\"decision\" value=\"reject\"")
                + M3.button("tonal", "check", "Close (not banned)", "name=\"decision\" value=\"close\"") + "</div></form>";
    }

    private String settingsForm(Settings set, boolean admin) {
        boolean dis = !admin;
        StringBuilder b = new StringBuilder();
        if (dis) {
            b.append("<div style=\"color:var(--onv);font-size:14px\">Only the main admin can change these settings.</div>");
        }
        b.append(AdminUi.formOpen(PAGE + "/settings"))
                .append(AdminUi.checkbox("enabled", "Accept appeals on the public page", set.enabled(), dis))
                .append(AdminUi.input("title", "Page title", set.title(), 80, dis))
                .append(AdminUi.area("intro", "Introduction text", set.intro(), 600, 2, dis))
                .append(AdminUi.input("cooldown_days", "Days to wait after a rejected appeal", Integer.toString(set.cooldownDays()), 4, dis))
                .append(AdminUi.area("templates", "Rejection templates (one per line)", String.join("\n", set.templates()), 3000, 4, dis))
                .append(AdminUi.checkbox("notify", "Tell staff about new appeals and unbans", set.notifyStaff(), dis))
                .append(AdminUi.checkbox("ticket", "Also add a ticket of type appeal to the staff inbox", set.ticket(), dis))
                .append(AdminUi.checkbox("join_hint", "Add the appeal address to the message a banned player sees (needs the public base URL)", host.configBoolean(P + "join-hint", true), dis))
                .append(AdminUi.input("join_hint_text", "Text added when a banned player joins ({url} = address of the form)", host.configString(P + "join-hint-text", ""), 200, dis))
                .append(AdminUi.input("retention", "Delete decided appeals after (days, 0 = never)", Integer.toString(set.retentionDays()), 4, dis))
                .append("<div style=\"font-size:13px;color:var(--onv)\">Appeals are kept on this server only. They contain personal data: keep the retention short. "
                        + "Only bans of the name ban list are checked; IP bans cannot be matched to a name.</div>");
        if (admin) {
            b.append("<div>").append(M3.button("filled", "save", "Save settings", null)).append("</div>");
        }
        return b.append("</form>").toString();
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
            "Add the appeal address to the message a banned player sees (needs the public base URL)", "Text added when a banned player joins ({url} = address of the form)",
            "Delete decided appeals after (days, 0 = never)", "Save settings", "Only the main admin can change these settings.",
            "Appeals are kept on this server only. They contain personal data: keep the retention short. Only bans of the name ban list are checked; IP bans cannot be matched to a name.",
            "The page is switched off. The main admin turns it on in the settings below.", "No open appeals", "Nothing here yet", "Open ban appeals", "This page is not available right now.",
            "Ban appeal", "Appeals", "Minecraft name", "The exact name that was banned", "Why do you think you were banned?", "Why should the ban be lifted?",
            "Evidence (optional): links or a description", "Send appeal", "Appeal received", "Ban lifted", "Appeal rejected", "Please wait", "Link not found", "Appeal status",
            "Explain what happened. Be honest and polite.");
}
