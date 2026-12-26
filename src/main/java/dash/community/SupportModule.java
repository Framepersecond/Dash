package dash.community;

import dash.feature.FeatureHost;
import dash.feature.FeatureModule;
import dash.feature.FeatureRequest;
import dash.feature.FeatureResponse;
import dash.feature.PublicModule;
import dash.feature.PublicSite;
import dash.web.M3;
import dash.web.PublicReportLinks;
import dash.web.StaffPage;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.util.ArrayList;
import java.util.Base64;
import java.util.HexFormat;
import java.util.List;
import java.util.Set;
import java.util.function.LongSupplier;

/**
 * "Public tickets and reports": two pages of the public website that feed the staff inbox of the panel (the Staff page).
 * <ul>
 * <li>a public ticket form (default {@code /support}, OFF until the main admin switches it on): a visitor writes a title and a
 * message, chooses a category and gets a private status link; staff answer in the panel and the visitor sees the status and
 * the answers on that link. Same abuse protection as the other public forms ({@link FormGuard} token and time trap, honeypot,
 * limits per address, a cap on open public tickets, size limits).</li>
 * <li>the player report page (default {@code /report}): the one-time report links created by staff or by {@code /dash report}.
 * The old panel path keeps answering as before; the public site can serve it under another path.</li>
 * </ul>
 * Both paths are edited live under "Public website" like the other pages. Platform free (the ticket store is
 * {@link StaffPage}).
 */
public final class SupportModule implements FeatureModule, PublicModule {
    public static final String ID = "public-support";
    static final String PAGE = "/public-support";
    static final String P = "features.public-support.";
    static final String PURPOSE = "support";
    static final String PURPOSE_REPLY = "support-answer";
    public static final String READ = "dash.web.players.moderate";
    /** The topics of the form (bug, question, store, other) and the older ones that stay valid for forms opened before the update. */
    static final List<String> CATEGORIES = List.of("bug", "question", "store", "other", "player", "griefing", "technical", "appeal");

    private static volatile SupportModule active;

    private final LongSupplier clock;
    private final FormGuard guard;
    private final KeyedLimiter ipLimiter;
    private final KeyedLimiter statusLimiter;
    private final KeyedLimiter statusFailures;
    /** Answers of a player on the status page: few per ticket and per network, so the staff inbox cannot be flooded. */
    private final KeyedLimiter replyLimiter;
    private final KeyedLimiter reportSubmit;
    private final KeyedLimiter reportFailures;
    private final PublicHeads heads;
    private final SecureRandom random = new SecureRandom();
    private volatile FeatureHost host;

    public SupportModule() {
        this(System::currentTimeMillis, 4_000L);
    }

    /** Tests pass a clock and the minimum form age. */
    public SupportModule(LongSupplier clock, long minFormMillis) {
        this.clock = clock;
        this.guard = new FormGuard(clock, minFormMillis, 2L * 3_600_000L);
        this.ipLimiter = new KeyedLimiter(3, 3_600_000L, 20_000, clock);
        this.statusLimiter = new KeyedLimiter(40, 60_000L, 20_000, clock);
        this.statusFailures = new KeyedLimiter(8, 15 * 60_000L, 20_000, clock);
        this.replyLimiter = new KeyedLimiter(6, 10 * 60_000L, 20_000, clock);
        this.reportSubmit = new KeyedLimiter(5, 10 * 60_000L, 20_000, clock);
        this.reportFailures = new KeyedLimiter(8, 15 * 60_000L, 20_000, clock);
        this.heads = new PublicHeads(clock, new MojangClient(), dash.ui.SkinModule::publicFace);
    }

    /** Tests pass the head lookup as well (no network). */
    public SupportModule(LongSupplier clock, long minFormMillis, PublicHeads heads) {
        this.clock = clock;
        this.guard = new FormGuard(clock, minFormMillis, 2L * 3_600_000L);
        this.ipLimiter = new KeyedLimiter(3, 3_600_000L, 20_000, clock);
        this.statusLimiter = new KeyedLimiter(40, 60_000L, 20_000, clock);
        this.statusFailures = new KeyedLimiter(8, 15 * 60_000L, 20_000, clock);
        this.replyLimiter = new KeyedLimiter(6, 10 * 60_000L, 20_000, clock);
        this.reportSubmit = new KeyedLimiter(5, 10 * 60_000L, 20_000, clock);
        this.reportFailures = new KeyedLimiter(8, 15 * 60_000L, 20_000, clock);
        this.heads = heads;
    }

    @Override
    public String id() {
        return ID;
    }

    @Override
    public String displayName() {
        return "Public tickets and reports";
    }

    @Override
    public void onEnable(FeatureHost host) {
        this.host = host;
        active = this;
    }

    @Override
    public void onDisable() {
        if (active == this) {
            active = null;
        }
    }

    /** The path of the report page right now ({@code /report} when the module is not running). */
    public static String reportPath() {
        SupportModule m = active;
        return m == null ? "/report" : m.reportBase();
    }

    /** The report page address without the query: absolute when the public base URL is set, else the path. */
    public static String reportUrlBase() {
        SupportModule m = active;
        if (m == null || m.host == null) {
            return "/report";
        }
        return PublicSite.absolute(m.host, m.reportBase());
    }

    // ------------------------------------------------------------------ settings

    record Settings(boolean enabled, boolean reportOn, String title, String intro, int maxOpen, boolean notifyStaff, String answerTime) {
    }

    Settings settings() {
        return settings(host);
    }

    private static Settings settings(FeatureHost h) {
        if (h == null) {
            return new Settings(false, false, "Contact the team", "", 100, true, "");
        }
        String title = NameRules.line(h.configString(P + "title", "Contact the team"), 80);
        CommunityPlatform platform = CommunityPlatform.Holder.current();
        boolean ticketsFeature = platform == null || platform.ticketsEnabled();
        return new Settings(h.configBoolean(P + "enabled", false), ticketsFeature,
                title.isEmpty() ? "Contact the team" : title, NameRules.text(h.configString(P + "intro", ""), 600),
                (int) Math.max(1, Math.min(500, h.configLong(P + "max-open", 100))), h.configBoolean(P + "notify", true),
                NameRules.line(h.configString(P + "answer-time", "1-2 days"), 40));
    }

    String base() {
        FeatureHost h = host;
        return PublicModule.resolvePath(h == null ? "" : h.configString(P + "path", ""), "/support");
    }

    String reportBase() {
        FeatureHost h = host;
        return PublicModule.resolvePath(h == null ? "" : h.configString(P + "report-path", ""), "/report");
    }

    private Path dir() {
        return host.dataDir();
    }

    // ------------------------------------------------------------------ public side

    @Override
    public List<PublicRoute> publicRoutes() {
        return List.of(
                PublicRoute.form("path", "/support", () -> settings().enabled(), this::publicPage).withTitle("Support ticket"),
                new PublicRoute("report-path", "/report", Set.of("GET", "POST"), 64 * 1024, () -> settings().reportOn(), this::reportPage, "Player report"));
    }

    private static FeatureResponse html(String page) {
        return FeatureResponse.html(page).withHeader("Cache-Control", "no-store");
    }

    private FeatureResponse publicPage(FeatureRequest r) {
        Settings set = settings();
        if (!set.enabled() || !r.path().equals(base())) {
            return FeatureResponse.text("Not found").withStatus(404);
        }
        if ("POST".equals(r.method())) {
            String answering = r.form("status_token");
            return answering != null && !answering.isBlank() ? answer(r, set, answering) : submit(r, set);
        }
        String token = r.query("status");
        if (token != null && !token.isBlank()) {
            return statusPage(r, token, null, "1".equals(r.query("sent")));
        }
        return html(form(set, null, "", "", "", "", "other"));
    }

    /** The public page with other settings, for the preview of the setup assistant; null while the module does not run. */
    static String sample(FeatureHost with) {
        SupportModule m = active;
        if (m == null) {
            return null;
        }
        Settings set = settings(with);
        return SupportPage.form(set.title(), set.intro().isEmpty() ? "Tell the team what you need. Never write passwords or private data." : set.intro(), set.answerTime(), m.base(), "", null, "", "", "", "", "other");
    }

    private String form(Settings set, String error, String name, String contact, String title, String body, String category) {
        String lead = set.intro().isEmpty() ? "Tell the team what you need. Never write passwords or private data." : set.intro();
        return SupportPage.form(set.title(), lead, set.answerTime(), base(), guard.issue(PURPOSE), error, name, contact, title, body,
                CATEGORIES.contains(category) ? category : "");
    }

    private FeatureResponse submit(FeatureRequest r, Settings set) {
        String name = NameRules.line(r.form("name"), 32);
        String contact = NameRules.line(r.form("contact"), 80);
        String title = NameRules.line(r.form("title"), 160);
        String body = NameRules.text(r.form("body"), 4000);
        String category = CATEGORIES.contains(String.valueOf(r.form("category"))) ? r.form("category") : "other";
        FormGuard.Verdict verdict = guard.check(PURPOSE, r.form(PublicUi.TOKEN), r.form(PublicUi.HONEYPOT));
        if (verdict == FormGuard.Verdict.HONEYPOT) {
            host.audit("PUBLIC_TICKET_BOT", "honeypot ip=" + r.clientIp(), "public", r.clientIp());
            return html(SupportPage.received("", set.answerTime(), true));
        }
        if (verdict != FormGuard.Verdict.OK) {
            return html(form(set, FormGuard.message(verdict), name, contact, title, body, category)).withStatus(verdict == FormGuard.Verdict.TOO_FAST ? 429 : 400);
        }
        if (!Cooldowns.tune(ipLimiter, Cooldowns.SUPPORT_TICKET).allow("ip|" + r.clientIp())) {
            return html(form(set, "Too many tickets from your network. Please try again later.", name, contact, title, body, category))
                    .withStatus(429).withHeader("Retry-After", Long.toString(ipLimiter.retryAfterSeconds("ip|" + r.clientIp())));
        }
        String cleanName = name.isEmpty() ? null : NameRules.cleanName(name);
        if (!name.isEmpty() && cleanName == null) {
            return html(form(set, "Enter your Minecraft name (3 to 16 letters, digits or underscores) or leave it empty.", name, contact, title, body, category)).withStatus(400);
        }
        if (body.length() < 8) {
            return html(form(set, "Please write a message of at least 8 characters.", name, contact, title, body, category)).withStatus(400);
        }
        if (title.isEmpty()) {
            // The message box is the one thing the visitor has to fill in: the subject is made from it for the staff inbox.
            String first = NameRules.line(body, 70);
            title = StaffPage.categoryLabel(category) + ": " + (first.length() >= 70 ? first.substring(0, 69).trim() + "…" : first);
        }
        if (title.length() < 3) {
            return html(form(set, "Please write a subject of at least 3 characters.", name, contact, title, body, category)).withStatus(400);
        }
        if (StaffPage.openPublicCount(dir()) >= set.maxOpen()) {
            return html(form(set, "The team has many open tickets right now. Please try again later.", name, contact, title, body, category)).withStatus(503);
        }
        String text = contact.isEmpty() ? body : body + "\n\nReply contact: " + contact;
        String id = StaffPage.createForPublic(dir(), title, text, "Public: " + (cleanName == null ? "visitor" : cleanName), category);
        if (id.startsWith("ERR:")) {
            return html(form(set, id.substring(4), name, contact, title, body, category)).withStatus(409);
        }
        String token = newToken();
        saveLink(token, id);
        host.audit("PUBLIC_TICKET_SUBMITTED", "ticket=" + id.substring(0, 8) + " ip=" + r.clientIp(), "public", r.clientIp());
        if (set.notifyStaff()) {
            host.notifyStaff("New public ticket", "A visitor opened a ticket on the public website. Answer it on the Staff page.", FeatureHost.Severity.INFO);
        }
        return html(SupportPage.received(PublicSite.absolute(host, base() + "?status=" + token), set.answerTime(), false));
    }

    /** The player writes back on the private status page. */
    private FeatureResponse answer(FeatureRequest r, Settings set, String token) {
        if (!statusLimiter.allow("s|" + r.clientIp()) || statusFailures.blocked("f|" + r.clientIp())) {
            return FeatureResponse.text("Too many requests").withStatus(429).withHeader("Retry-After", "60");
        }
        String id = ticketOf(token);
        if (id == null) {
            statusFailures.allow("f|" + r.clientIp());
            return html(SupportPage.notFound()).withStatus(404);
        }
        FormGuard.Verdict verdict = guard.check(PURPOSE_REPLY, r.form(PublicUi.TOKEN), r.form(PublicUi.HONEYPOT));
        if (verdict == FormGuard.Verdict.HONEYPOT) {
            host.audit("PUBLIC_TICKET_BOT", "honeypot ip=" + r.clientIp(), "public", r.clientIp());
            return FeatureResponse.redirect(base() + "?status=" + token + "&sent=1");
        }
        if (verdict != FormGuard.Verdict.OK) {
            return statusPage(r, token, FormGuard.message(verdict), false).withStatus(verdict == FormGuard.Verdict.TOO_FAST ? 429 : 400);
        }
        if (!replyLimiter.allow("t|" + id) || !replyLimiter.allow("ip|" + r.clientIp())) {
            return statusPage(r, token, "You wrote a lot in a short time. Please wait a few minutes.", false).withStatus(429)
                    .withHeader("Retry-After", Long.toString(replyLimiter.retryAfterSeconds("t|" + id)));
        }
        String text = NameRules.text(r.form("body"), StaffPage.MAX_PLAYER_REPLY + 1);
        String problem = StaffPage.appendPlayerReply(dir(), id, null, text, clock.getAsLong());
        if (!problem.isEmpty()) {
            return statusPage(r, token, problem, false).withStatus(400);
        }
        host.audit("PUBLIC_TICKET_ANSWER", "ticket=" + id.substring(0, Math.min(8, id.length())) + " ip=" + r.clientIp(), "public", r.clientIp());
        if (set.notifyStaff()) {
            host.notifyStaff("Player answered a ticket", "A visitor wrote back on ticket #" + id.substring(0, Math.min(8, id.length())) + ". Read it on the Staff page.", FeatureHost.Severity.INFO);
        }
        return FeatureResponse.redirect(base() + "?status=" + token + "&sent=1");
    }

    private FeatureResponse statusPage(FeatureRequest r, String token, String error, boolean sent) {
        if (!statusLimiter.allow("s|" + r.clientIp()) || statusFailures.blocked("f|" + r.clientIp())) {
            return FeatureResponse.text("Too many requests").withStatus(429).withHeader("Retry-After", "60");
        }
        String id = ticketOf(token);
        StaffPage.PublicView view = id == null ? null : StaffPage.publicView(dir(), id);
        if (view == null) {
            statusFailures.allow("f|" + r.clientIp());
            return html(SupportPage.notFound()).withStatus(404);
        }
        String status = view.status() == null ? "open" : view.status().toLowerCase(java.util.Locale.ROOT);
        List<StaffPage.PublicMessage> messages = new ArrayList<>();
        for (StaffPage.PublicMessage m : view.messages()) {
            messages.add(new StaffPage.PublicMessage(m.staff(), NameRules.text(m.text(), 2000), m.at()));
        }
        boolean can = StaffPage.playerMayAnswer(status, view.lastAt(), clock.getAsLong());
        SupportPage.Reply reply = new SupportPage.Reply(can, base(), token, guard.issue(PURPOSE_REPLY), error, sent,
                "dismissed".equals(status) ? "This ticket was closed. Please open a new ticket if you need more help."
                        : "This ticket was resolved a while ago. Please open a new ticket if you need more help.");
        return html(SupportPage.status(status, messages, NameRules.line(view.title(), 160), NameRules.text(view.report(), 4000), reply));
    }

    // ------------------------------------------------------------------ report page (one-time links)

    private FeatureResponse reportPage(FeatureRequest r) {
        Settings set = settings();
        if (!set.reportOn()) {
            return FeatureResponse.text("Not found").withStatus(404);
        }
        if (r.path().equals(reportBase() + "/head")) {
            return reportHead(r);
        }
        if (!r.path().equals(reportBase())) {
            return FeatureResponse.text("Not found").withStatus(404);
        }
        String ip = r.clientIp();
        if (reportFailures.blocked("f|" + ip)) {
            return FeatureResponse.text("Too many requests").withStatus(429).withHeader("Retry-After", "60");
        }
        String token = r.query("token");
        PublicReportLinks.Outcome outcome = null;
        if ("POST".equals(r.method())) {
            if (!Cooldowns.tune(reportSubmit, Cooldowns.SUPPORT_REPORT).allow("s|" + ip)) {
                return FeatureResponse.text("Too many requests").withStatus(429).withHeader("Retry-After", "60");
            }
            token = r.form("token");
            // "reporter" only counts for links that allow a typed name: the link, not the form, says who is reporting
            outcome = PublicReportLinks.submitOutcome(dir(), token, r.form("title"), r.form("body"), r.form("category"),
                    r.form("target_player"), r.form("reporter"), r.form("contact"), r.form("website"), r.form("evidence"));
            host.audit("PUBLIC_REPORT_SUBMIT", "result=" + outcome.message().replaceAll("[^A-Za-z ]", "")
                    + (outcome.submitted() ? " reporter=" + NameRules.line(outcome.reporter(), 80) : ""), "public", ip);
            if (outcome.submitted() && set.enabled() && !outcome.ticketId().isBlank()) {
                // the reporter gets a private link too: staff answers show up there and the reporter can write back
                String statusToken = newToken();
                saveLink(statusToken, outcome.ticketId());
                outcome = outcome.withStatusLink(PublicSite.absolute(host, base() + "?status=" + statusToken));
            }
            if (outcome.submitted() && set.notifyStaff()) {
                host.notifyStaff("New player report", "A report arrived through a one-time link. Read it on the Staff page.", FeatureHost.Severity.INFO);
            }
        }
        if (token != null && !token.isBlank() && PublicReportLinks.inspect(dir(), token) == null
                && (outcome == null || !outcome.submitted())) {
            reportFailures.allow("f|" + ip); // wrong, expired or used token: counts toward the lock
        }
        return html(PublicReportLinks.render(dir(), token, outcome, reportBase(), r.formParams()));
    }

    /**
     * The face for the report page: {@code ?token=...&who=reporter} is the player who made the link (name and UUID come from the
     * link), {@code ?token=...&name=Steve} any typed name. Only visitors with a valid one-time link may ask, so the endpoint
     * cannot be used to probe names; wrong tokens count like on the page itself.
     */
    private FeatureResponse reportHead(FeatureRequest r) {
        String ip = r.clientIp();
        if (!"GET".equals(r.method())) {
            return FeatureResponse.text("Method not allowed").withStatus(405).withHeader("Allow", "GET");
        }
        if (reportFailures.blocked("f|" + ip)) {
            return FeatureResponse.json("{\"ok\":false}").withStatus(429).withHeader("Retry-After", "60");
        }
        PublicReportLinks.Link link = PublicReportLinks.inspect(dir(), r.query("token"));
        if (link == null) {
            reportFailures.allow("f|" + ip);
            return FeatureResponse.json("{\"ok\":false}").withStatus(404).withHeader("Cache-Control", "no-store");
        }
        if ("reporter".equals(r.query("who"))) {
            return link.ingame() ? heads.serve(ip, link.createdBy(), link.creatorUuid())
                    : FeatureResponse.json("{\"ok\":false}").withHeader("Cache-Control", "no-store");
        }
        return heads.serve(ip, r.query("name"), null);
    }

    /**
     * A new private status link for a ticket (the page where a visitor reads the status and the answers), for the in-game
     * command that shows a player their own tickets. Empty when the public ticket form is off or the module is not running.
     */
    public static String newStatusLink(String ticketId) {
        return newStatusLink(ticketId, "");
    }

    /**
     * Like {@link #newStatusLink(String)}, but never relative: without a configured public base URL the link is built on
     * {@code panelUrl} (when the panel port serves the public pages) or on the panel's host with the public site port.
     */
    public static String newStatusLink(String ticketId, String panelUrl) {
        SupportModule m = active;
        if (m == null || m.host == null || ticketId == null || ticketId.isBlank() || !m.settings().enabled()) {
            return "";
        }
        String token = m.newToken();
        m.saveLink(token, ticketId);
        String url = PublicSite.absolute(m.host, m.base() + "?status=" + token);
        if (!url.startsWith("/") || panelUrl == null || panelUrl.isBlank()) {
            return url;
        }
        String panel = panelUrl.trim();
        while (panel.endsWith("/")) {
            panel = panel.substring(0, panel.length() - 1);
        }
        PublicSite site = PublicSite.of(m.host);
        if (site == null || site.servedOnPanel()) {
            return panel + url;
        }
        try {
            java.net.URI u = java.net.URI.create(panel);
            return u.getScheme() + "://" + u.getHost() + ":" + site.settings().port() + url;
        } catch (RuntimeException ex) {
            return panel + url;
        }
    }

    // ------------------------------------------------------------------ status links

    private String newToken() {
        byte[] bytes = new byte[24];
        random.nextBytes(bytes);
        return Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
    }

    private static String hash(String token) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(token.getBytes(StandardCharsets.UTF_8)));
        } catch (java.security.NoSuchAlgorithmException ex) {
            throw new IllegalStateException(ex);
        }
    }

    private Path linkFile() {
        return host.moduleDataDir(ID).resolve("links.txt");
    }

    private synchronized void saveLink(String token, String ticketId) {
        try {
            Path file = linkFile();
            List<String> lines = Files.isRegularFile(file) ? new ArrayList<>(Files.readAllLines(file, StandardCharsets.UTF_8)) : new ArrayList<>();
            lines.add(hash(token) + "|" + ticketId);
            while (lines.size() > 3000) {
                lines.remove(0);
            }
            Files.write(file, lines, StandardCharsets.UTF_8);
        } catch (java.io.IOException ex) {
            host.warn("Public ticket link could not be saved", ex);
        }
    }

    private synchronized String ticketOf(String token) {
        if (token == null || token.length() < 20 || token.length() > 64) {
            return null;
        }
        try {
            Path file = linkFile();
            if (!Files.isRegularFile(file)) {
                return null;
            }
            String wanted = hash(token);
            for (String line : Files.readAllLines(file, StandardCharsets.UTF_8)) {
                int bar = line.indexOf('|');
                if (bar > 0 && MessageDigest.isEqual(line.substring(0, bar).getBytes(StandardCharsets.US_ASCII), wanted.getBytes(StandardCharsets.US_ASCII))) {
                    return line.substring(bar + 1).trim();
                }
            }
        } catch (java.io.IOException ex) {
            return null;
        }
        return null;
    }

    // ------------------------------------------------------------------ staff side

    @Override
    public List<Route> routes() {
        return List.of(Route.get(PAGE, READ, this::adminPage), Route.post(PAGE + "/settings", READ, dash.feature.Manage.guard(this::saveSettings)));
    }

    @Override
    public List<NavItem> navItems() {
        return List.of(NavItem.of("Public tickets", PAGE, "support_agent", READ).inGroup("Community").withBadge(() -> {
            FeatureHost h = host;
            return h == null ? 0 : dash.web.StaffPage.openPublicCount(h.dataDir());
        }));
    }

    @Override
    public List<SettingsSection> settingsSections() {
        return List.of(new SettingsSection("support", "Public tickets and reports", "support_agent", READ,
                () -> "<div style=\"display:flex;flex-direction:column;gap:8px\"><div>The public ticket form is " + (settings().enabled() ? "<b>on</b>" : "<b>off</b>")
                        + ".</div>" + M3.linkButton("tonal", "arrow_forward", "Open public tickets", PAGE, null) + "</div>"));
    }

    private FeatureResponse saveSettings(FeatureRequest r) {
        FeatureHost h = host;
        h.configSet(P + "enabled", "1".equals(r.form("enabled")));
        h.configSet(P + "title", NameRules.line(r.form("title"), 80));
        h.configSet(P + "intro", NameRules.text(r.form("intro"), 600));
        h.configSet(P + "max-open", Long.parseLong(AdminUi.number(r, "max_open", 1, 500, 100)));
        h.configSet(P + "notify", "1".equals(r.form("notify")));
        h.configSet(P + "answer-time", NameRules.line(r.form("answer_time"), 40));
        h.audit("PUBLIC_TICKETS_SETTINGS_CHANGED", "enabled=" + "1".equals(r.form("enabled")), r.user(), r.clientIp());
        return AdminUi.back(PAGE, "The settings were saved.", false);
    }

    private FeatureResponse adminPage(FeatureRequest r) {
        if (host == null) {
            return FeatureResponse.page("Public tickets", M3.banner("info", "This page is not available right now.", "info"));
        }
        return FeatureResponse.page("Public tickets", SupportAdminPage.render(settings(), host, dash.feature.Manage.may(r), AdminUi.notice(r)));
    }

    @Override
    public List<String> translations() {
        List<String> all = new ArrayList<>(TEXTS);
        all.addAll(PublicPageTexts.ALL);
        return CommunityTexts.with(all);
    }

    static final List<String> TEXTS = List.of(
            "Public tickets", "Public tickets and reports", "Open public tickets", "Ticket form on", "Ticket form off",
            "Visitors open tickets at the ticket form and send reports through one-time links. Both arrive in the staff inbox.",
            "Open the staff inbox", "Create a report link", "Accept tickets on the public ticket form",
            "Form title", "At most this many open public tickets", "Tell staff about new tickets and reports",
            "The paths of both pages are set under Public website on the Status page. Tickets are stored in the staff inbox; keep them only as long as needed.",
            "Support ticket", "Player report", "Support", "Contact the team", "Minecraft name (optional)", "Your in-game name",
            "Contact (optional, for example Discord)", "How staff can reach you", "Category", "Short title", "What is this about?", "Your message",
            "Send ticket", "Tell the team what you need. Never write passwords or private data.", "Ticket received", "Ticket status", "Being looked at",
            "Staff answered", "Resolved", "Closed", "Staff");
}
