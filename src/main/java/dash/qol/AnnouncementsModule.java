package dash.qol;

import dash.feature.FeatureHost;
import dash.feature.FeatureModule;
import dash.feature.FeatureRequest;
import dash.feature.FeatureResponse;
import dash.web.M3;

import java.time.Instant;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * Scheduled announcements: recurring broadcasts (every N minutes or daily at a time, optional start and end, on/off)
 * without the generic scheduled-task UI. Stored in the module folder, sent by the module's job through
 * {@link QolPlatform#broadcast}. Texts are limited to {@link QolRules#MAX_ANNOUNCEMENT} characters without control characters.
 */
public final class AnnouncementsModule implements FeatureModule {
    public static final String ID = "announcements";
    /** Announcements are scheduled broadcasts: the scheduled tasks right (which can broadcast already) covers them. */
    public static final String PERMISSION = "dash.web.tasks.write";
    private static final DateTimeFormatter SHOWN = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm", Locale.ROOT);

    private volatile FeatureHost host;
    private volatile AnnouncementStore store;
    private final ZoneId zone;

    public AnnouncementsModule() {
        this(ZoneId.systemDefault());
    }

    AnnouncementsModule(ZoneId zone) {
        this.zone = zone;
    }

    @Override
    public String id() {
        return ID;
    }

    @Override
    public String displayName() {
        return "Announcements";
    }

    @Override
    public void onEnable(FeatureHost featureHost) {
        this.host = featureHost;
        this.store = new AnnouncementStore(featureHost.moduleDataDir(ID).resolve("announcements.tsv"));
    }

    /** For tests and the job: the store in use (null before {@link #onEnable}). */
    public AnnouncementStore store() {
        return store;
    }

    @Override
    public List<Route> routes() {
        return List.of(Route.get("/announcements", PERMISSION, this::page));
    }

    @Override
    public List<NavItem> navItems() {
        return List.of(NavItem.of("Announcements", "/announcements", "campaign", PERMISSION).inGroup("Operate"));
    }

    @Override
    public List<Action> actions() {
        return List.of(
                Action.of("announcements_create", PERMISSION, this::create),
                Action.of("announcements_toggle", PERMISSION, this::toggle),
                Action.of("announcements_delete", PERMISSION, this::delete),
                Action.of("announcements_send", PERMISSION, this::sendNow));
    }

    @Override
    public List<BackgroundJob> backgroundJobs() {
        return List.of(new BackgroundJob("broadcast", 20_000L, 15_000L, h -> tick(System.currentTimeMillis())));
    }

    @Override
    public List<String> translations() {
        return List.of("Announcements", "Scheduled announcements", "New announcement", "Text", "Schedule", "Every",
                "minutes", "Daily at", "Interval (minutes)", "Daily time", "Start (optional)", "End (optional)", "Server",
                "Create announcement", "Announcement created", "Announcement deleted", "Announcement sent",
                "Announcement enabled", "Announcement paused", "Send now", "Delete announcement?",
                "The announcement is removed and will not be sent again.", "No announcements yet",
                "Create one below to remind players of rules, events or your Discord on a schedule.",
                "Next", "Last sent", "never", "Ended", "Paused", "Active", "Starts", "Ends",
                "Plain text, up to 256 characters. Players see it as a chat line.", "Announcement not found.",
                "Announcements are not available on this server.", "Enter the daily time as HH:mm.",
                "The end must be after the start.", "Choose an interval or a daily time.", "Enter dates as shown by the date picker.");
    }

    // ------------------------------------------------------------------ job

    /** Sends every due announcement once; also used by the tests with a fixed clock. */
    public void tick(long now) {
        AnnouncementStore s = store;
        QolPlatform platform = QolPlatform.Holder.current();
        if (s == null || platform == null) {
            return;
        }
        for (AnnouncementStore.Announcement a : s.due(now, zone)) {
            s.markSent(a.id(), now);
            QolPlatform.Result result = platform.broadcast(a.scope(), a.text());
            FeatureHost h = host;
            if (h != null) {
                h.audit("ANNOUNCEMENT_SENT", "id=" + a.id() + (a.scope().isEmpty() ? "" : " server=" + a.scope())
                        + " ok=" + (result != null && result.ok()), "");
            }
        }
    }

    // ------------------------------------------------------------------ actions

    private ActionResult create(FeatureRequest r) {
        AnnouncementStore s = store;
        if (s == null) {
            return ActionResult.failed("Announcements are not available on this server.");
        }
        String scope = r.param("server", "").trim();
        if (!scopeAllowed(r.user(), scope)) {
            return ActionResult.failed("You do not have access to this server.");
        }
        String mode = r.param("mode", "interval").trim();
        int interval;
        try {
            interval = Integer.parseInt(r.param("interval", "0").trim());
        } catch (NumberFormatException ex) {
            interval = -1;
        }
        long start = AnnouncementStore.parseDateTime(r.param("start", ""), zone);
        long end = AnnouncementStore.parseDateTime(r.param("end", ""), zone);
        if (start < 0 || end < 0) {
            return ActionResult.failed("Enter dates as shown by the date picker.");
        }
        List<AnnouncementStore.Announcement> created = new ArrayList<>();
        String problem = s.add(r.param("text", ""), mode, interval, r.param("time", "").trim(), start, end, scope, r.user(),
                System.currentTimeMillis(), created);
        if (problem != null) {
            return ActionResult.failed(problem);
        }
        AnnouncementStore.Announcement a = created.get(0);
        audit(r, "ANNOUNCEMENT_CREATE", a, " schedule=" + summary(a) + " text=" + QolRules.auditText(a.text(), 120));
        return ActionResult.ok("Announcement created");
    }

    private ActionResult toggle(FeatureRequest r) {
        AnnouncementStore.Announcement a = owned(r);
        if (a == null) {
            return ActionResult.failed("Announcement not found.");
        }
        boolean on = "true".equals(r.param("enabled", "")) || "1".equals(r.param("enabled", ""));
        store.setEnabled(a.id(), on);
        audit(r, on ? "ANNOUNCEMENT_ENABLE" : "ANNOUNCEMENT_PAUSE", a, "");
        return ActionResult.ok(on ? "Announcement enabled" : "Announcement paused");
    }

    private ActionResult delete(FeatureRequest r) {
        AnnouncementStore.Announcement a = owned(r);
        if (a == null) {
            return ActionResult.failed("Announcement not found.");
        }
        store.delete(a.id());
        audit(r, "ANNOUNCEMENT_DELETE", a, "");
        return ActionResult.ok("Announcement deleted");
    }

    private ActionResult sendNow(FeatureRequest r) {
        AnnouncementStore.Announcement a = owned(r);
        QolPlatform platform = QolPlatform.Holder.current();
        if (a == null) {
            return ActionResult.failed("Announcement not found.");
        }
        if (platform == null) {
            return ActionResult.failed("Announcements are not available on this server.");
        }
        QolPlatform.Result result = platform.broadcast(a.scope(), a.text());
        boolean ok = result != null && result.ok();
        audit(r, "ANNOUNCEMENT_SEND_NOW", a, " ok=" + ok);
        return ok ? ActionResult.ok("Announcement sent") : ActionResult.failed(result == null ? "The server did not answer." : result.message());
    }

    /** The announcement named by the request if it exists and belongs to a server the user may use. */
    private AnnouncementStore.Announcement owned(FeatureRequest r) {
        AnnouncementStore s = store;
        if (s == null) {
            return null;
        }
        int id;
        try {
            id = Integer.parseInt(r.param("id", "").trim());
        } catch (NumberFormatException ex) {
            return null;
        }
        return s.find(id).filter(a -> scopeAllowed(r.user(), a.scope())).orElse(null);
    }

    private static boolean scopeAllowed(String user, String scope) {
        if (!QolRules.validScope(scope)) {
            return false;
        }
        QolPlatform platform = QolPlatform.Holder.current();
        return platform == null ? scope.isEmpty() : platform.allowsScope(user, scope);
    }

    private void audit(FeatureRequest r, String action, AnnouncementStore.Announcement a, String extra) {
        FeatureHost h = host != null ? host : r.host();
        if (h != null) {
            h.audit(action, "id=" + a.id() + (a.scope().isEmpty() ? "" : " server=" + a.scope()) + extra, r.user(), r.clientIp());
        }
    }

    // ------------------------------------------------------------------ page

    String summary(AnnouncementStore.Announcement a) {
        return a.daily() ? "Daily at " + a.dailyTime() : "Every " + a.intervalMinutes() + " minutes";
    }

    private String shown(long millis) {
        return SHOWN.format(Instant.ofEpochMilli(millis).atZone(zone));
    }

    private FeatureResponse page(FeatureRequest r) {
        AnnouncementStore s = store;
        QolPlatform platform = QolPlatform.Holder.current();
        List<QolPlatform.Scope> scopes = platform == null ? List.of() : platform.scopes(r.user());
        Map<String, String> scopeNames = new HashMap<>();
        for (QolPlatform.Scope sc : scopes) {
            scopeNames.put(sc.id(), sc.name());
        }
        long now = System.currentTimeMillis();
        List<AnnouncementStore.Announcement> shown = new ArrayList<>();
        if (s != null) {
            for (AnnouncementStore.Announcement a : s.list()) {
                if (scopeAllowed(r.user(), a.scope())) {
                    shown.add(a);
                }
            }
        }
        StringBuilder html = new StringBuilder(8_000);
        html.append("<div data-screen-label=\"Announcements\" style=\"display:flex;flex-direction:column;gap:16px\">");
        if (platform == null) {
            html.append(M3.banner("info", "Announcements are not available on this server.", "warn"));
        }
        StringBuilder rows = new StringBuilder();
        for (int i = 0; i < shown.size(); i++) {
            AnnouncementStore.Announcement a = shown.get(i);
            long next = AnnouncementStore.nextRun(a, now, zone);
            boolean ended = a.end() > 0 && now > a.end();
            String state = !a.enabled() ? M3.chip("Paused", "neutral") : ended ? M3.chip("Ended", "neutral") : M3.chip("Active", "ok");
            StringBuilder meta = new StringBuilder(summary(a));
            if (!a.scope().isEmpty()) {
                meta.append(" · ").append(scopeNames.getOrDefault(a.scope(), "#" + a.scope()));
            }
            if (a.start() > 0) {
                meta.append(" · Starts ").append(shown(a.start()));
            }
            if (a.end() > 0) {
                meta.append(" · Ends ").append(shown(a.end()));
            }
            meta.append(" · Last sent ").append(a.lastSent() > 0 ? shown(a.lastSent()) : "never");
            if (next > 0) {
                meta.append(" · Next ").append(shown(next));
            }
            String id = String.valueOf(a.id());
            String controls = M3.actionForm("announcements_send", "data-toast=\"Announcement sent\"",
                    "<button type=\"submit\" title=\"Send now\" aria-label=\"Send now\" data-m3-nobusy style=\"width:48px;height:48px;border-radius:24px;border:0;background:transparent;color:var(--onv);display:grid;place-items:center;cursor:pointer;flex:none\" style-hover=\"background:var(--sc2);color:var(--osc2)\"><span class=\"material-symbols-rounded\" style=\"font-size:20px\">send</span></button>",
                    "id", id, "return_to", "/announcements")
                    + M3.actionForm("announcements_toggle", "data-toast=\"" + (a.enabled() ? "Announcement paused" : "Announcement enabled") + "\"",
                    M3.switchButton(a.enabled(), (a.enabled() ? "Pause" : "Resume") + " announcement " + id, "data-m3-nobusy", true),
                    "id", id, "enabled", String.valueOf(!a.enabled()), "return_to", "/announcements")
                    + M3.actionForm("announcements_delete", M3.confirm("delete", "Delete announcement?", "The announcement is removed and will not be sent again.", "Delete", true),
                    "<button type=\"submit\" aria-label=\"Delete announcement\" data-m3-nobusy style=\"width:48px;height:48px;border-radius:24px;border:0;background:transparent;color:var(--onv);display:grid;place-items:center;cursor:pointer;flex:none\" style-hover=\"background:var(--ec);color:var(--oec)\"><span class=\"material-symbols-rounded\" style=\"font-size:20px\">delete</span></button>",
                    "id", id, "return_to", "/announcements");
            rows.append("<div style=\"display:flex;align-items:center;gap:12px;padding:12px 14px;border-radius:").append(M3.stackRadius(i, shown.size()))
                    .append(";background:var(--bg);flex-wrap:wrap\"><span class=\"material-symbols-rounded\" style=\"color:").append(a.enabled() ? "var(--p)" : "var(--onv)")
                    .append("\">campaign</span><div style=\"flex:1 1 260px;min-width:0\"><div style=\"font-size:14px;overflow-wrap:anywhere").append(a.enabled() ? "" : ";opacity:.7").append("\">")
                    .append(M3.esc(a.text())).append("</div><div style=\"font-size:12px;color:var(--onv)\">").append(M3.esc(meta.toString()))
                    .append("</div></div><div style=\"display:flex;align-items:center;gap:8px\">").append(state).append(controls).append("</div></div>");
        }
        html.append(M3.section("campaign", "Scheduled announcements", null, shown.isEmpty()
                ? M3.empty("campaign", "No announcements yet", "Create one below to remind players of rules, events or your Discord on a schedule.")
                : "<div style=\"display:flex;flex-direction:column;gap:4px\">" + rows + "</div>"));

        StringBuilder form = new StringBuilder();
        form.append("<form action=\"/action\" method=\"post\" data-toast=\"Announcement created\" style=\"display:grid;grid-template-columns:repeat(auto-fit,minmax(min(200px,100%),1fr));gap:16px 8px;align-items:end;margin:4px 0 0\">")
                .append(M3.hidden("action", "announcements_create")).append(M3.hidden("return_to", "/announcements"))
                .append("<div style=\"grid-column:1/-1\">")
                .append(M3.field("Text", "<input name=\"text\" required maxlength=\"" + QolRules.MAX_ANNOUNCEMENT + "\" autocomplete=\"off\" placeholder=\"Join our Discord: discord.gg/…\">", null))
                .append("<div style=\"font-size:12px;color:var(--onv);margin-top:4px\">Plain text, up to 256 characters. Players see it as a chat line.</div></div>")
                .append(M3.field("Schedule", "<select name=\"mode\" id=\"ann-mode\"><option value=\"interval\">Interval (minutes)</option><option value=\"daily\">Daily time</option></select>", null))
                .append("<div data-ann=\"interval\">").append(M3.field("Interval (minutes)", "<input type=\"number\" name=\"interval\" min=\"1\" max=\"" + AnnouncementStore.MAX_INTERVAL + "\" value=\"30\">", null)).append("</div>")
                .append("<div data-ann=\"daily\" style=\"display:none\">").append(M3.field("Daily time", "<input type=\"time\" name=\"time\" value=\"18:00\">", null)).append("</div>")
                .append(M3.field("Start (optional)", "<input type=\"datetime-local\" name=\"start\">", null))
                .append(M3.field("End (optional)", "<input type=\"datetime-local\" name=\"end\">", null));
        if (!scopes.isEmpty()) {
            StringBuilder options = new StringBuilder();
            for (QolPlatform.Scope sc : scopes) {
                options.append("<option value=\"").append(M3.esc(sc.id())).append("\">").append(M3.esc(sc.name())).append("</option>");
            }
            form.append(M3.field("Server", "<select name=\"server\" required>" + options + "</select>", null));
        }
        form.append("<div style=\"grid-column:1/-1;display:flex;justify-content:flex-end\">").append(M3.button("filled", "add", "Create announcement", null)).append("</div></form>");
        if (s != null && (platform == null || !platform.scopes(r.user()).isEmpty() || platform.allowsScope(r.user(), ""))) {
            html.append(M3.section("add_circle", "New announcement", null, form.toString()));
        }
        html.append("<script>(function(){var m=document.getElementById('ann-mode');if(!m)return;function f(){[].forEach.call(document.querySelectorAll('[data-ann]'),function(d){d.style.display=d.getAttribute('data-ann')===m.value?'':'none';});}m.addEventListener('change',f);f();})();</script>");
        html.append("</div>");
        return FeatureResponse.page("Announcements", html.toString());
    }
}
