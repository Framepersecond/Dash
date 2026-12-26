package dash.ops;

import dash.web.M3;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * Markup of the notifications page: destinations as cards with their delivery health, the in-game routing as one form.
 * Platform free; the platform page supplies the data. Action and field names are those of the existing page.
 */
public final class NotifyView {
    private NotifyView() {
    }

    public record Dest(String masked, List<String> events, DeliveryLog.Stat stat) {
    }

    public record Toggle(String name, String title, String sub, boolean on) {
    }

    public record Model(List<Dest> dests, List<Toggle> toggles, boolean ingameEnabled, String recipients, String recipientsHelp, boolean canWrite, String pluginWord, long now) {
    }

    private static String eventLabel(String e) {
        return switch (e) {
            case "audit" -> "Audit actions";
            case "chat" -> "Player chat";
            case "server_start_stop" -> "Server lifecycle";
            case "console_warnings" -> "Console warnings";
            case "autopilot" -> "Autopilot";
            case "security" -> "Security";
            default -> e;
        };
    }

    public static String body(Model m) {
        int targets = m.dests().size();
        long failed = m.dests().stream().filter(d -> d.stat() != null && !d.stat().lastOk()).count();
        long sent = m.dests().stream().mapToLong(d -> d.stat() == null ? 0 : d.stat().ok()).sum();
        boolean ready = targets > 0 || m.ingameEnabled();
        String tone = failed > 0 ? "err" : ready ? "ok" : "warn";
        String title = failed > 0 ? failed + (failed == 1 ? " destination is failing" : " destinations are failing") : targets > 0 ? "Delivery is configured" : m.ingameEnabled() ? "In-game alerts only" : "Setup required";
        String sub = targets > 0 ? "Dash has " + targets + " validated Discord destination" + (targets == 1 ? "" : "s") + ". Provider failures never block the server thread."
                : "Add a validated destination before external events can be delivered.";
        String transport = targets > 0 && m.ingameEnabled() ? "Discord + in-game" : targets > 0 ? "Discord" : m.ingameEnabled() ? "In-game" : "None";
        String facts = OpsUi.fact("Destinations", String.valueOf(targets)) + OpsUi.fact("Transport", M3.esc(transport)) + OpsUi.fact("Sent since start", String.valueOf(sent))
                + OpsUi.fact("Failing", String.valueOf(failed));
        String test = m.canWrite() && targets > 0 ? M3.actionForm("test_notification", "data-toast=\"Test notification sent\"", M3.button("filled", "send", "Send test", null)) : "";
        String hero = OpsUi.hero(tone, 22, OpsUi.hchip(ready ? "check_circle" : "pending", ready ? "Ready" : "Needs setup"), failed > 0 ? "notification_important" : "notifications_active", "Notifications", title, sub, facts,
                test + (m.canWrite() ? M3.linkButton("outline", "tune", "Manage destinations", "/plugin-settings", null) : ""),
                OpsUi.artNodes(new String[][] {{"dns", "done"}, {"forum", targets == 0 ? "off" : failed > 0 ? "fail" : "done"}, {"sports_esports", m.ingameEnabled() ? "done" : "off"}}));
        StringBuilder main = new StringBuilder();
        if (m.dests().isEmpty()) {
            main.append(OpsUi.card("forum", "Discord destinations", M3.chip("0 configured", "neutral"), OpsUi.empty("link_off", "No destination",
                    "Configure at least one destination, then send a test from this page.", m.canWrite() ? M3.linkButton("filled", "tune", "Manage destinations", "/plugin-settings", null) : null)));
        } else {
            StringBuilder cards = new StringBuilder("<div class=\"nt-grid\">");
            int n = 0;
            for (Dest d : m.dests()) {
                n++;
                cards.append(destCard(d, n, m.now()));
            }
            cards.append("</div><div class=\"ops-note\">Webhook secrets stay masked and are validated before storage. Destinations are edited in ").append(M3.esc(m.pluginWord())).append(" Settings.</div>");
            main.append(OpsUi.card("forum", "Discord destinations", M3.chip(targets + " configured", "ok"), cards.toString()));
        }
        main.append(OpsUi.card("health_and_safety", "Delivery health", null, health(m)));
        String side = routing(m);
        return hero + "<div class=\"ops-cols ops-side-w\"><div class=\"ops-main\">" + main + "</div><div class=\"ops-side\">" + side + "</div></div>";
    }

    private static String destCard(Dest d, int n, long now) {
        DeliveryLog.Stat s = d.stat();
        String status;
        String cls;
        if (s == null) {
            status = M3.chip("No send since start", "neutral");
            cls = "";
        } else if (s.lastOk()) {
            status = M3.chip("Delivered " + OpsUi.ago(s.lastAt(), now), "ok");
            cls = " ok";
        } else {
            status = M3.chip("Failed " + OpsUi.ago(s.lastAt(), now), "err");
            cls = " err";
        }
        StringBuilder ev = new StringBuilder("<div class=\"ops-chips\">");
        for (String e : d.events()) {
            ev.append(M3.chip(eventLabel(e), "info"));
        }
        if (d.events().isEmpty()) {
            ev.append(M3.chip("No events selected", "neutral"));
        }
        ev.append("</div>");
        String counts = s == null ? "" : "<div class=\"ops-note\">" + s.ok() + " delivered &middot; " + s.failed() + " failed" + (s.lastOk() ? "" : " &middot; " + M3.esc(s.lastDetail())) + "</div>";
        return "<article class=\"nt-card" + cls + "\"><div class=\"nt-h\"><span class=\"nt-ico\"><span class=\"material-symbols-rounded\" aria-hidden=\"true\">forum</span></span><div class=\"nt-t\"><b>Discord #" + n + "</b><code>"
                + M3.esc(d.masked()) + "</code></div></div>" + ev + status + counts + "</article>";
    }

    private static String health(Model m) {
        List<String> rows = new ArrayList<>();
        rows.add(OpsUi.li("https", "HTTPS-only delivery", "Strict Discord host validation, redirects blocked.", null));
        rows.add(OpsUi.li("timer", "Bounded timeouts", "Sends never wait longer than a few seconds.", null));
        rows.add(OpsUi.li("sync_alt", "Asynchronous sends", "The server thread is never blocked.", null));
        rows.add(OpsUi.li("sync_problem", "Failure behaviour", "Errors remain bounded, secrets are omitted, and a later event can retry independently. Delivery counts are kept in memory and start again after a restart.", null));
        return "<div class=\"ops-list\">" + String.join("", rows) + "</div>";
    }

    private static String routing(Model m) {
        boolean w = m.canWrite();
        StringBuilder f = new StringBuilder("<form id=\"notify-ingame-form\" action=\"/action\" method=\"post\" data-toast=\"In-game routing saved\" class=\"ops-form\">");
        f.append(M3.hidden("action", "save_notification_settings")).append(M3.hidden("settings_scope", "ingame"));
        f.append("<div class=\"ops-list\">");
        for (Toggle t : m.toggles()) {
            f.append("<div class=\"ops-li\"><div class=\"ops-li-b\"><div class=\"ops-li-t\">").append(M3.esc(t.title())).append("</div><div class=\"ops-li-s\">").append(M3.esc(t.sub())).append("</div></div>")
                    .append("<input type=\"checkbox\" name=\"").append(t.name()).append("\" hidden").append(t.on() ? " checked" : "").append(">")
                    .append(M3.switchButton(t.on(), t.title(), w ? "data-check-switch data-m3-manual" : "disabled", false)).append("</div>");
        }
        f.append("</div>");
        f.append(OpsUi.field("Recipients", "<input name=\"notifications.ingame.users\" value=\"" + M3.esc(m.recipients()) + "\" placeholder=\"Alex, Sam\" autocomplete=\"off\"" + (w ? "" : " disabled") + ">"));
        f.append("<div class=\"ops-note\">").append(M3.esc(m.recipientsHelp())).append("</div>");
        f.append("<div>").append(M3.button("filled", "save", "Save routing", w ? null : "disabled")).append("</div></form>");
        return OpsUi.card("sports_esports", "In-game routing", m.ingameEnabled() ? M3.chip("On", "ok") : M3.chip("Off", "neutral"), f.toString());
    }

    public static List<String> texts() {
        return List.of("Notifications", "Ready", "Needs setup", "Delivery is configured", "In-game alerts only", "Setup required", "destination is failing", "destinations are failing",
                "Add a validated destination before external events can be delivered.", "Destinations", "Transport", "Sent since start", "Failing", "Send test", "Manage destinations",
                "Discord destinations", "No destination", "Configure at least one destination, then send a test from this page.", "configured", "Delivery health", "In-game routing",
                "No send since start", "No events selected", "delivered", "failed", "Webhook secrets stay masked and are validated before storage. Destinations are edited in",
                "HTTPS-only delivery", "Strict Discord host validation, redirects blocked.", "Bounded timeouts", "Sends never wait longer than a few seconds.", "Asynchronous sends",
                "The server thread is never blocked.", "Failure behaviour",
                "Errors remain bounded, secrets are omitted, and a later event can retry independently. Delivery counts are kept in memory and start again after a restart.",
                "Audit actions", "Player chat", "Server lifecycle", "Console warnings", "Autopilot", "Security", "Recipients", "Save routing", "Discord + in-game", "Discord", "In-game", "None",
                "Delivered", "Failed", "Provider failures never block the server thread.", "Test notification sent", "In-game routing saved");
    }

    static String fmt(double v) {
        return String.format(Locale.ROOT, "%.1f", v);
    }
}
