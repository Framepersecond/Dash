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
    public static final String READ = "dash.web.players.moderate";
    static final List<String> CATEGORIES = List.of("player", "griefing", "technical", "appeal", "bug", "other");

    private static volatile SupportModule active;

    private final LongSupplier clock;
    private final FormGuard guard;
    private final KeyedLimiter ipLimiter;
    private final KeyedLimiter statusLimiter;
    private final KeyedLimiter statusFailures;
    private final KeyedLimiter reportSubmit;
    private final KeyedLimiter reportFailures;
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
        this.reportSubmit = new KeyedLimiter(5, 10 * 60_000L, 20_000, clock);
        this.reportFailures = new KeyedLimiter(8, 15 * 60_000L, 20_000, clock);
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

    record Settings(boolean enabled, boolean reportOn, String title, String intro, int maxOpen, boolean notifyStaff) {
    }

    Settings settings() {
        FeatureHost h = host;
        if (h == null) {
            return new Settings(false, false, "Contact the team", "", 100, true);
        }
        String title = NameRules.line(h.configString(P + "title", "Contact the team"), 80);
        CommunityPlatform platform = CommunityPlatform.Holder.current();
        boolean ticketsFeature = platform == null || platform.ticketsEnabled();
        return new Settings(h.configBoolean(P + "enabled", false), ticketsFeature,
                title.isEmpty() ? "Contact the team" : title, NameRules.text(h.configString(P + "intro", ""), 600),
                (int) Math.max(1, Math.min(500, h.configLong(P + "max-open", 100))), h.configBoolean(P + "notify", true));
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
            return submit(r, set);
        }
        String token = r.query("status");
        if (token != null && !token.isBlank()) {
            return statusPage(r, token);
        }
        return html(form(set, null, "", "", "", "", "other"));
    }

    private String form(Settings set, String error, String name, String contact, String title, String body, String category) {
        StringBuilder b = new StringBuilder();
        if (error != null) {
            b.append(PublicUi.notice("err", M3.esc(error)));
        }
        b.append(PublicUi.formStart(base(), guard.issue(PURPOSE)));
        b.append(PublicUi.input("name", "Minecraft name (optional)", name, 16, false, "Your in-game name"));
        b.append(PublicUi.input("contact", "Contact (optional, for example Discord)", contact, 60, false, "How staff can reach you"));
        StringBuilder options = new StringBuilder();
        for (String c : CATEGORIES) {
            options.append("<option value=\"").append(c).append("\"").append(c.equals(category) ? " selected" : "").append(">")
                    .append(Character.toUpperCase(c.charAt(0))).append(c.substring(1)).append("</option>");
        }
        b.append(PublicUi.field("Category", "<select name=\"category\">" + options + "</select>"));
        b.append(PublicUi.input("title", "Short title", title, 120, true, "What is this about?"));
        b.append(PublicUi.area("body", "Your message", body, 4000, true, 6));
        b.append(PublicUi.submit("send", "Send ticket"));
        String lead = set.intro().isEmpty() ? "Tell the team what you need. Never write passwords or private data." : M3.esc(set.intro());
        return PublicUi.page("Support ticket", PublicUi.card("support_agent", "Support", set.title(), lead, b.toString(), 640));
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
            return html(PublicUi.page("Support ticket", PublicUi.card("task_alt", "Support", "Ticket received", "Thank you.", "", 520)));
        }
        if (verdict != FormGuard.Verdict.OK) {
            return html(form(set, FormGuard.message(verdict), name, contact, title, body, category)).withStatus(verdict == FormGuard.Verdict.TOO_FAST ? 429 : 400);
        }
        if (!ipLimiter.allow("ip|" + r.clientIp())) {
            return html(form(set, "Too many tickets from your network. Please try again later.", name, contact, title, body, category))
                    .withStatus(429).withHeader("Retry-After", "3600");
        }
        String cleanName = name.isEmpty() ? null : NameRules.cleanName(name);
        if (!name.isEmpty() && cleanName == null) {
            return html(form(set, "Enter your Minecraft name (3 to 16 letters, digits or underscores) or leave it empty.", name, contact, title, body, category)).withStatus(400);
        }
        if (title.length() < 3 || body.length() < 8) {
            return html(form(set, "Please write a title (at least 3 characters) and a message (at least 8 characters).", name, contact, title, body, category)).withStatus(400);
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
        String link = PublicSite.absolute(host, base() + "?status=" + token);
        String content = PublicUi.notice("ok", "Your ticket was received. Staff will answer it.")
                + "<div>Bookmark this link to see the status and the answers. Nobody else needs it, and it is shown only now:</div>"
                + "<a href=\"" + M3.esc(link) + "\" style=\"overflow-wrap:anywhere;color:var(--p);font-weight:600\">" + M3.esc(link) + "</a>";
        return html(PublicUi.page("Support ticket", PublicUi.card("task_alt", "Support", "Ticket received", "", content, 560)));
    }

    private FeatureResponse statusPage(FeatureRequest r, String token) {
        if (!statusLimiter.allow("s|" + r.clientIp()) || statusFailures.blocked("f|" + r.clientIp())) {
            return FeatureResponse.text("Too many requests").withStatus(429).withHeader("Retry-After", "60");
        }
        String id = ticketOf(token);
        StaffPage.PublicView view = id == null ? null : StaffPage.publicView(dir(), id);
        if (view == null) {
            statusFailures.allow("f|" + r.clientIp());
            return html(PublicUi.page("Ticket status", PublicUi.card("link_off", "Support", "Link not found",
                    "This status link is not valid. The ticket may have been deleted.", "", 520))).withStatus(404);
        }
        String status = view.status() == null ? "open" : view.status().toLowerCase(java.util.Locale.ROOT);
        String title;
        String lead;
        String icon;
        switch (status) {
            case "reviewing" -> {
                title = "Being looked at";
                lead = "A staff member is working on your ticket.";
                icon = "manage_search";
            }
            case "waiting_player" -> {
                title = "Staff answered";
                lead = "Staff wrote to you. If they need more information, please open a new ticket and mention this one.";
                icon = "mark_chat_unread";
            }
            case "resolved" -> {
                title = "Resolved";
                lead = "The team marked this ticket as resolved.";
                icon = "task_alt";
            }
            case "dismissed" -> {
                title = "Closed";
                lead = "The team closed this ticket without further action.";
                icon = "block";
            }
            default -> {
                title = "Waiting for review";
                lead = "Staff have not looked at your ticket yet. Check this page again later.";
                icon = "hourglass_top";
            }
        }
        StringBuilder replies = new StringBuilder();
        for (String reply : view.replies()) {
            replies.append("<div><div style=\"font-size:12px;color:var(--onv)\">Staff</div>").append(PublicUi.multiline(NameRules.text(reply, 2000))).append("</div>");
        }
        return html(PublicUi.page("Ticket status", PublicUi.card(icon, "Ticket", title, M3.esc(lead), replies.toString(), 560)));
    }

    // ------------------------------------------------------------------ report page (one-time links)

    private FeatureResponse reportPage(FeatureRequest r) {
        Settings set = settings();
        if (!set.reportOn() || !r.path().equals(reportBase())) {
            return FeatureResponse.text("Not found").withStatus(404);
        }
        String ip = r.clientIp();
        if (reportFailures.blocked("f|" + ip)) {
            return FeatureResponse.text("Too many requests").withStatus(429).withHeader("Retry-After", "60");
        }
        String token = r.query("token");
        String message = null;
        if ("POST".equals(r.method())) {
            if (!reportSubmit.allow("s|" + ip)) {
                return FeatureResponse.text("Too many requests").withStatus(429).withHeader("Retry-After", "60");
            }
            token = r.form("token");
            message = PublicReportLinks.submit(dir(), token, r.form("title"), r.form("body"), r.form("category"),
                    r.form("target_player"), r.form("reporter"), r.form("contact"), r.form("website"));
            host.audit("PUBLIC_REPORT_SUBMIT", "result=" + message.replaceAll("[^A-Za-z ]", ""), "public", ip);
            if (message.startsWith("Report submitted") && set.notifyStaff()) {
                host.notifyStaff("New player report", "A report arrived through a one-time link. Read it on the Staff page.", FeatureHost.Severity.INFO);
            }
        }
        if (token != null && !token.isBlank() && PublicReportLinks.inspect(dir(), token) == null
                && (message == null || !message.startsWith("Report submitted"))) {
            reportFailures.allow("f|" + ip); // wrong, expired or used token: counts toward the lock
        }
        return html(PublicReportLinks.render(dir(), token, message, reportBase()));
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
        return List.of(Route.get(PAGE, READ, this::adminPage), Route.post(PAGE + "/settings", READ, this::saveSettings).adminOnly());
    }

    @Override
    public List<NavItem> navItems() {
        return List.of(NavItem.of("Public tickets", PAGE, "support_agent", READ).inGroup("Community"));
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
        h.audit("PUBLIC_TICKETS_SETTINGS_CHANGED", "enabled=" + "1".equals(r.form("enabled")), r.user(), r.clientIp());
        return AdminUi.back(PAGE, "The settings were saved.", false);
    }

    private FeatureResponse adminPage(FeatureRequest r) {
        if (host == null) {
            return FeatureResponse.page("Public tickets", M3.banner("info", "This page is not available right now.", "info"));
        }
        Settings set = settings();
        PublicSite site = PublicSite.of(host);
        boolean admin = r.isMainAdmin();
        boolean dis = !admin;
        StringBuilder html = new StringBuilder("<div style=\"display:flex;flex-direction:column;gap:16px;max-width:960px\">");
        html.append(AdminUi.notice(r));
        html.append(M3.section("support_agent", "Public tickets and reports", set.enabled() ? M3.chip("Ticket form on", "ok") : M3.chip("Ticket form off", "neutral"),
                "<div style=\"color:var(--onv);font-size:14px\">Visitors open tickets at the ticket form and send reports through one-time links. Both arrive in the staff inbox.</div>"
                        + PublicSiteUi.urlRow(site, ID + "|path") + PublicSiteUi.urlRow(site, ID + "|report-path")
                        + "<div style=\"display:flex;gap:8px;flex-wrap:wrap\">" + M3.linkButton("tonal", "inbox", "Open the staff inbox", "/staff", null)
                        + M3.linkButton("text", "link", "Create a report link", "/staff?view=links", null) + "</div>"));
        StringBuilder form = new StringBuilder();
        if (dis) {
            form.append("<div style=\"color:var(--onv);font-size:14px\">Only the main admin can change these settings.</div>");
        }
        form.append(AdminUi.formOpen(PAGE + "/settings"))
                .append(AdminUi.checkbox("enabled", "Accept tickets on the public ticket form", set.enabled(), dis))
                .append(AdminUi.input("title", "Form title", set.title(), 80, dis))
                .append(AdminUi.area("intro", "Introduction text", set.intro(), 600, 2, dis))
                .append(AdminUi.input("max_open", "At most this many open public tickets", Integer.toString(set.maxOpen()), 4, dis))
                .append(AdminUi.checkbox("notify", "Tell staff about new tickets and reports", set.notifyStaff(), dis))
                .append("<div style=\"font-size:13px;color:var(--onv)\">The paths of both pages are set under Public website on the Status page. Tickets are stored in the staff inbox; keep them only as long as needed.</div>");
        if (admin) {
            form.append("<div>").append(M3.button("filled", "save", "Save settings", null)).append("</div>");
        }
        form.append("</form>");
        html.append(M3.section("tune", "Settings", null, form.toString()));
        return FeatureResponse.page("Public tickets", html.append("</div>").toString());
    }

    @Override
    public List<String> translations() {
        return CommunityTexts.with(TEXTS);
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
