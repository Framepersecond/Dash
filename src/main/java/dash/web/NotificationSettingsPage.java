package dash.web;

import dash.Dash;
import dash.DiscordWebhookManager;

/** Notification routing in the "Dash M3 Expressive v2" design language. */
public final class NotificationSettingsPage {
    private NotificationSettingsPage() { }

    public static String render(String message) {
        DiscordWebhookManager manager = Dash.getDiscordWebhookManager();
        int targets = manager == null ? 0 : manager.getWebhooks().size();
        boolean canWrite = HtmlTemplate.can("dash.web.pluginsettings.write");
        boolean ingameEnabled = Dash.getInstance().getConfig().getBoolean("notifications.ingame.enabled", true);
        boolean ticketAlerts = Dash.getInstance().getConfig().getBoolean("notifications.ingame.tickets", true);
        boolean securityAlerts = Dash.getInstance().getConfig().getBoolean("notifications.ingame.security", true);
        boolean autopilotAlerts = Dash.getInstance().getConfig().getBoolean("notifications.ingame.autopilot", true);
        String ingameUsers = String.join(", ", Dash.getInstance().getConfig().getStringList("notifications.ingame.users"));
        boolean ready = targets > 0 || ingameEnabled;
        // Counts that reflect the real subscriptions instead of constants.
        java.util.Set<String> subscribedEvents = new java.util.HashSet<>();
        if (manager != null) {
            for (DiscordWebhookManager.WebhookEntry entry : manager.getWebhooks()) {
                subscribedEvents.addAll(entry.events());
            }
        }
        int activeEvents = subscribedEvents.size() + (ingameEnabled ? (ticketAlerts ? 1 : 0) + (securityAlerts ? 1 : 0) + (autopilotAlerts ? 1 : 0) : 0);
        String transport = targets > 0 && ingameEnabled ? "Discord + in-game" : targets > 0 ? "Discord" : ingameEnabled ? "In-game" : "None";
        String test = !canWrite || targets == 0 ? ""
                : M3.actionForm("test_notification", "data-toast=\"Test notification sent\"", M3.button("tonal", "send", "Send test", null));

        StringBuilder html = new StringBuilder(14_000);
        html.append("<div data-screen-label=\"Notifications\" style=\"display:flex;flex-direction:column;gap:16px\">");
        if (message != null && !message.isBlank()) {
            html.append(M3.banner("info", M3.esc(message), "info"));
        }
        html.append("<div style=\"display:flex;gap:2px;flex-wrap:wrap\">")
                .append(stat("DESTINATIONS", String.valueOf(targets), "var(--pc)", "var(--opc)", "32px 8px 8px 32px"))
                .append(stat("TRANSPORT", transport, "var(--sc2)", "var(--osc2)", "8px"))
                .append(stat("EVENTS", activeEvents + " active", "var(--tc)", "var(--otc)", "8px"))
                .append(stat("HEALTH", ready ? "Ready" : "Needs setup", ready ? "var(--okc)" : "var(--warnc)", ready ? "var(--onokc)" : "var(--onwarnc)", "8px 32px 32px 8px"))
                .append("</div>");

        String[][] tabs = {{"overview", "dashboard", "Overview"}, {"destinations", "forum", "Destinations"}, {"events", "bolt", "Events"}, {"health", "health_and_safety", "Delivery health"}};
        html.append("<div style=\"display:flex;align-items:center;gap:12px;flex-wrap:wrap\"><div class=\"m3-tabrow\" role=\"tablist\" aria-label=\"Notification sections\" style=\"display:flex;gap:2px;flex-wrap:wrap\">");
        for (int i = 0; i < tabs.length; i++) {
            boolean on = i == 0;
            html.append("<button type=\"button\" role=\"tab\" aria-selected=\"").append(on).append("\" data-notify-tab=\"").append(tabs[i][0]).append("\" data-i=\"").append(i).append("\" style=\"height:48px;padding:0 18px;border:0;border-radius:")
                    .append(tabRadius(i, tabs.length, on)).append(";background:").append(on ? "var(--p)" : "var(--sch)").append(";color:").append(on ? "var(--op)" : "var(--onv)")
                    .append(";font-size:15px;font-weight:600;cursor:pointer;display:flex;align-items:center;gap:8px;transition:border-radius .3s var(--std),background var(--dur-s) var(--std),color var(--dur-s) var(--std)\"><span class=\"material-symbols-rounded\" aria-hidden=\"true\" style=\"font-size:20px\">")
                    .append(tabs[i][1]).append("</span>").append(tabs[i][2]).append("</button>");
        }
        html.append("</div><span style=\"flex:1\"></span>").append(test).append("</div>");

        String grid = "<div style=\"display:grid;grid-template-columns:repeat(auto-fit,minmax(min(320px,100%),1fr));gap:16px;align-items:start\"";
        html.append(grid).append(" data-notify-panel=\"overview\">")
                .append(M3.section("notifications_active", "Current state", targets > 0 ? M3.chip("Configured", "ok") : M3.chip("Setup required", "warn"),
                        hero(targets > 0 ? "task_alt" : "pending", targets > 0 ? "Delivery configured" : "Setup required",
                                targets > 0 ? "Dash has " + targets + " validated Discord destination" + (targets == 1 ? "" : "s") + "."
                                        : "Add a validated destination before external events can be delivered.", targets > 0)))
                .append(M3.section("dashboard", "In-dashboard alerts", null,
                        "<div style=\"font-size:14px;line-height:21px;color:var(--onv)\">Maintenance health, backup state and crash diagnostics remain local and do not depend on an external provider.</div>"
                                + "<div>" + M3.linkButton("outline", "stethoscope", "Open Maintenance", "/maintenance", null) + "</div>"))
                .append("</div>");

        html.append(grid).append(" data-notify-panel=\"destinations\" hidden>")
                .append(M3.section("forum", "Discord destinations", M3.chip(targets + " configured", targets > 0 ? "ok" : "neutral"),
                        "<div style=\"font-size:14px;line-height:21px;color:var(--onv)\">Webhook secrets stay masked and are validated before storage. Destinations are edited in " + HtmlTemplate.PLUGIN_WORD + " Settings.</div>"
                                + "<div style=\"display:flex;gap:8px;flex-wrap:wrap\">" + M3.linkButton("filled", "tune", "Manage destinations", "/plugin-settings", null) + test + "</div>"))
                .append(M3.section("shield_lock", "Transport policy", null,
                        "<div style=\"display:flex;flex-direction:column;gap:4px\">"
                                + M3.row("https", "HTTPS-only delivery", "Strict Discord host validation, redirects blocked.", null, M3.stackRadius(0, 3))
                                + M3.row("timer", "Bounded timeouts", "Sends never wait longer than a few seconds.", null, M3.stackRadius(1, 3))
                                + M3.row("sync_alt", "Asynchronous sends", "The server thread is never blocked.", null, M3.stackRadius(2, 3))
                                + "</div>"))
                .append("</div>");

        String disabled = canWrite ? "" : " disabled";
        html.append(grid).append(" data-notify-panel=\"events\" hidden>")
                .append(M3.section("bolt", "Event sources", null,
                        "<div style=\"display:flex;flex-direction:column;gap:4px\">"
                                + M3.row("receipt_long", "Audit actions", "Administrative and security-relevant web actions", state(securityAlerts), M3.stackRadius(0, 5))
                                + M3.row("chat", "Player chat", "Messages captured by the configured server listener", state(true), M3.stackRadius(1, 5))
                                + M3.row("power_settings_new", "Server lifecycle", "Server start, restart and stop events", state(true), M3.stackRadius(2, 5))
                                + M3.row("flag", "Ticket reports", "New web and /dash ticket or report submissions", state(ticketAlerts), M3.stackRadius(3, 5))
                                + M3.row("auto_mode", "Autopilot", "New diagnoses, actions, approvals, checks and undo", state(subscribedEvents.contains(DiscordWebhookManager.EVENT_AUTOPILOT) || (ingameEnabled && autopilotAlerts)), M3.stackRadius(4, 5))
                                + "</div>"))
                .append(M3.section("sports_esports", "In-game routing", null,
                        "<form id=\"notify-ingame-form\" action=\"/action\" method=\"post\" data-toast=\"In-game routing saved\" style=\"display:flex;flex-direction:column;gap:4px;margin:0\">"
                                + M3.hidden("action", "save_notification_settings") + M3.hidden("settings_scope", "ingame")
                                + toggleRow(0, "In-game delivery", "Send selected Dash events to online operators.", "notifications.ingame.enabled", ingameEnabled, canWrite)
                                + toggleRow(1, "New tickets", "Notify when a ticket or player report arrives.", "notifications.ingame.tickets", ticketAlerts, canWrite)
                                + toggleRow(2, "Security events", "Reserve delivery for security-relevant actions and alerts.", "notifications.ingame.security", securityAlerts, canWrite)
                                + toggleRow(3, "Autopilot alerts", "Tell online operators when Autopilot finds a problem, acts or needs an approval.", "notifications.ingame.autopilot", autopilotAlerts, canWrite)
                                + "<div style=\"padding-top:16px\">" + M3.field("Recipients", "<input name=\"notifications.ingame.users\" value=\"" + M3.esc(ingameUsers) + "\" placeholder=\"Alex, Sam\" autocomplete=\"off\"" + disabled + ">", null)
                                + "<div style=\"font-size:12px;color:var(--onv);padding:4px 16px 0\">Comma-separated Minecraft names. Empty uses online OPs and dash.ticket.notify.</div></div>"
                                + "<div style=\"display:flex;justify-content:flex-end;padding-top:12px\">" + M3.button("filled", "save", "Save routing", canWrite ? null : "disabled") + "</div></form>"))
                .append("</div>");

        html.append(grid).append(" data-notify-panel=\"health\" hidden>")
                .append(M3.section("health_and_safety", "Delivery readiness", null,
                        hero(targets > 0 ? "verified" : "link_off", targets > 0 ? "Ready for test delivery" : "No destination",
                                targets > 0 ? "The same validated transport is used for tests and live events." : "Configure at least one destination, then send a test from this page.", targets > 0)))
                .append(M3.section("sync_problem", "Failure behaviour", null,
                        "<div style=\"font-size:14px;line-height:21px;color:var(--onv)\">Provider failures never block the server thread. Errors remain bounded, secrets are omitted, and a later event can retry independently.</div>"))
                .append("</div></div>");

        html.append("<script>(function(){var tabs=[].slice.call(document.querySelectorAll('[data-notify-tab]')),n=tabs.length;\n")
                .append("function rad(i,on){return on?'24px':i===0?'24px 8px 8px 24px':i===n-1?'8px 24px 24px 8px':'8px';}\n")
                .append("var panels=[].slice.call(document.querySelectorAll('[data-notify-panel]'));panels.forEach(function(p){p.id='notify-panel-'+p.dataset.notifyPanel;p.setAttribute('role','tabpanel');p.setAttribute('aria-labelledby','notify-tab-'+p.dataset.notifyPanel);});\n")
                .append("tabs.forEach(function(b){b.id='notify-tab-'+b.dataset.notifyTab;b.setAttribute('aria-controls','notify-panel-'+b.dataset.notifyTab);b.addEventListener('click',function(){tabs.forEach(function(x){var on=x===b,i=+x.dataset.i;x.setAttribute('aria-selected',String(on));x.style.background=on?'var(--p)':'var(--sch)';x.style.color=on?'var(--op)':'var(--onv)';x.style.borderRadius=rad(i,on);});\n")
                .append("panels.forEach(function(p){var show=p.dataset.notifyPanel===b.dataset.notifyTab;p.hidden=!show;if(show)m3.panelIn(p);});m3.store('dash.notify.tab',b.dataset.notifyTab);});});\n")
                .append("var last=m3.store('dash.notify.tab'),lt=tabs.filter(function(t){return t.dataset.notifyTab===last;})[0];if(lt&&lt!==tabs[0])lt.click();\n")
                .append("var f=document.getElementById('notify-ingame-form');if(f)f.addEventListener('click',function(e){var sw=e.target.closest('[data-check-switch]');if(!sw)return;var box=sw.previousElementSibling;box.checked=!box.checked;sw.classList.toggle('is-on',box.checked);sw.setAttribute('aria-checked',String(box.checked));});\n")
                .append("})();</script>");
        return HtmlTemplate.page("Notifications", "/notifications", html.toString());
    }

    private static String tabRadius(int i, int n, boolean on) {
        return on ? "24px" : i == 0 ? "24px 8px 8px 24px" : i == n - 1 ? "8px 24px 24px 8px" : "8px";
    }

    private static String stat(String label, String value, String bg, String fg, String radius) {
        return "<div style=\"flex:1 1 160px;background:" + bg + ";color:" + fg + ";border-radius:" + radius + ";padding:18px 20px;display:flex;flex-direction:column;gap:2px;min-width:0\"><span style=\"font-size:12px;font-weight:700;letter-spacing:.6px\">"
                + label + "</span><span style=\"font-size:26px;line-height:36px;font-weight:800;font-variation-settings:'wdth' 120;white-space:nowrap;overflow:hidden;text-overflow:ellipsis\">" + M3.esc(value) + "</span></div>";
    }

    private static String hero(String icon, String title, String body, boolean good) {
        return "<div style=\"display:flex;align-items:center;gap:16px;padding:16px;border-radius:24px;background:var(--bg)\">"
                + M3.shapeIcon(good ? 4 : 1, 56, good ? "var(--okc)" : "var(--warnc)", good ? "var(--onokc)" : "var(--onwarnc)", icon, 26, true)
                + "<div style=\"min-width:0\"><div style=\"font-size:18px;font-weight:650\">" + M3.esc(title) + "</div><div style=\"font-size:13px;color:var(--onv);margin-top:2px\">" + M3.esc(body) + "</div></div></div>";
    }

    private static String state(boolean active) {
        return M3.chip(active ? "Active" : "Off", active ? "ok" : "neutral");
    }

    private static String toggleRow(int i, String title, String sub, String name, boolean on, boolean canWrite) {
        return "<div style=\"display:flex;align-items:center;gap:12px;padding:12px 14px;border-radius:" + M3.stackRadius(i, 4) + ";background:var(--bg)\"><div style=\"flex:1;min-width:0\"><div style=\"font-weight:600\">"
                + M3.esc(title) + "</div><div style=\"font-size:12px;color:var(--onv)\">" + M3.esc(sub) + "</div></div><input type=\"checkbox\" name=\"" + name + "\" hidden" + (on ? " checked" : "") + ">"
                + M3.switchButton(on, title, canWrite ? "data-check-switch data-m3-manual" : "disabled", false) + "</div>";
    }
}
