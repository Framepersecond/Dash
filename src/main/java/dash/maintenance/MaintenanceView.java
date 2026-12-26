package dash.maintenance;

import dash.ops.OpsUi;
import dash.restart.Countdown;
import dash.web.M3;

import java.time.Instant;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.List;

/**
 * The markup of the maintenance mode page: a hero that says whether the server is open, a preview of what players see
 * (server list, disconnect screen, warnings in the chat) that follows the text fields while they are edited, the order in
 * which things happen, the switch-on form and the settings in groups. Field names and routes are unchanged. Platform free.
 */
final class MaintenanceView {
    private static final String PAGE = MaintenanceModule.PAGE;
    private static final DateTimeFormatter STAMP = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm 'UTC'").withZone(ZoneOffset.UTC);

    private MaintenanceView() {
    }

    record Model(MaintenanceEngine.Status status, MaintenanceEngine.Settings settings, boolean admin, boolean write, long now) {
    }

    private static String stamp(long millis) {
        return M3.esc(STAMP.format(Instant.ofEpochMilli(millis)));
    }

    static String body(Model m) {
        StringBuilder main = new StringBuilder();
        main.append(previewCard(m));
        if (m.write() && !m.status().active()) {
            main.append(onCard(m));
        }
        StringBuilder side = new StringBuilder();
        side.append(flowCard(m));
        side.append(settingsCard(m));
        return hero(m) + "<div class=\"ops-cols ops-side-w\"><div class=\"ops-main\">" + main + "</div><div class=\"ops-side\">" + side + "</div></div>"
                + OpsUi.callout(null, "badge", "Staff stay and can join: everybody with the permission dash.maintenance.bypass (operators have it) and the linked players of panel users"
                        + (m.settings().linkedStay() ? "" : " (switched off in the settings)") + ". The console command is /dash maintenance on | off | status.");
    }

    // ------------------------------------------------------------------ hero

    private static String hero(Model m) {
        MaintenanceEngine.Status s = m.status();
        MaintenanceEngine.Settings set = m.settings();
        if (s.active()) {
            String facts = OpsUi.fact("Staff online", String.valueOf(s.onlineStaff())) + OpsUi.fact("Other players", String.valueOf(s.onlineOthers()))
                    + OpsUi.fact("Ends", s.autoOffAt() > 0 ? OpsUi.count(s.autoOffAt(), "words", "now") : "manually");
            String chips = OpsUi.hchip("lock", "Whitelist on") + OpsUi.hchip("person", "Switched on by " + s.by());
            String sub = "Since " + stamp(s.since()) + " &middot; switched on by " + M3.esc(s.by()) + (s.reason().isBlank() ? "" : " &middot; " + M3.esc(s.reason()))
                    + ". Only staff can join.";
            String actions = m.write() ? "<form action=\"" + PAGE + "/off\" method=\"post\" style=\"margin:0\">"
                    + M3.button("filled", "power_settings_new", "Turn maintenance mode off", M3.confirm("power_settings_new", "Turn maintenance mode off?",
                            "The whitelist goes back to its earlier state and the normal server list text returns.", "Turn off", false)) + "</form>" : "";
            return OpsUi.hero("warn", 1, chips, "construction", "Server access", "Maintenance mode is on", sub, facts, actions);
        }
        String sub = "Switching it on turns the whitelist on, shows the maintenance text in the server list and "
                + (set.kick() ? "disconnects everybody who is not staff after " + set.kickDelaySeconds() + " seconds." : "keeps the players who are online (kicking is off).");
        String facts = OpsUi.fact("Disconnect after", set.kick() ? set.kickDelaySeconds() + " s" : "never")
                + OpsUi.fact("Warnings", M3.esc(Countdown.formatMarks(set.marks()).replace(",", " ")))
                + OpsUi.fact("Usual end", set.autoOffMinutes() > 0 ? set.autoOffMinutes() + " min" : "manual");
        String actions = m.write() ? M3.linkButton("filled", "construction", "Plan it and turn it on", "#mm-on", "data-ops-open=\"mm-on\"") : "";
        return OpsUi.hero("ok", 4, OpsUi.hchip("lock_open", "Whitelist untouched"), "lock_open", "Server access", "Maintenance mode is off", sub, facts, actions);
    }

    // ------------------------------------------------------------------ preview

    private static String previewCard(Model m) {
        MaintenanceEngine.Settings set = m.settings();
        String marks = Countdown.formatMarks(set.marks());
        String serverList = "<div class=\"mm-list\"><div class=\"mm-icon\">" + M3.shapeSvg(4, 64, "var(--pc)", null) + "<span class=\"material-symbols-rounded\">dns</span></div>"
                + "<div class=\"mm-main\"><div class=\"mm-name\"><span>Minecraft Server</span><span class=\"mm-ping\"><i></i><i></i><i></i><i></i></span><span class=\"mm-count\">0/20</span></div>"
                + "<div class=\"mm-motd\" data-ops-mc=\"[name=motd]\" data-ops-sub=\"{}\"></div></div></div>"
                + "<div class=\"ops-note\">What anybody sees in the multiplayer list while maintenance is on. Colour codes with &amp; work (&amp;c red, &amp;l bold).</div>";
        String kick = "<div class=\"mm-kick\"><div class=\"mm-kick-t\">Disconnected</div><div class=\"mm-kick-m\" data-ops-mc=\"[name=kick_message]\" data-ops-sub=\"{}\"></div>"
                + "<div class=\"mm-kick-b\">Back to server list</div></div>"
                + "<div class=\"ops-note\">" + (set.kick() ? "Shown to every player who is not staff when the countdown ends." : "Disconnecting is off: players who are online stay, new players are kept out by the whitelist.") + "</div>";
        String chat = "<div class=\"mm-chat\" data-mm-chat data-marks=\"" + M3.esc(marks) + "\"></div>"
                + "<div class=\"ops-note\">" + (set.kick() ? "The warnings players get before the disconnect." : "Disconnecting is off, so no warnings are sent.") + "</div>";
        String tabs = OpsUi.tabs("mm-pv", new String[][] {{"list", "dns", "Server list"}, {"kick", "logout", "Disconnect screen"}, {"chat", "chat", "Warnings"}}, "list", false);
        return OpsUi.card(null, "preview", "What players see", "Live preview, it follows the texts in the settings", null,
                tabs + OpsUi.panel("mm-pv", "list", true, serverList) + OpsUi.panel("mm-pv", "kick", false, kick) + OpsUi.panel("mm-pv", "chat", false, chat));
    }

    // ------------------------------------------------------------------ order of events

    private static String flowCard(Model m) {
        MaintenanceEngine.Status s = m.status();
        MaintenanceEngine.Settings set = m.settings();
        boolean on = s.active();
        List<OpsUi.Step> steps = new ArrayList<>();
        steps.add(OpsUi.Step.of(on ? "done" : "todo", "Switch on",
                on ? "Whitelist on. Was " + (s.prevWhitelist() ? "on" : "off") + " before; it goes back to that when maintenance ends. The list of names is not changed."
                        + (s.prevMotd().isBlank() ? "" : "<br>Server list text before: " + M3.esc(s.prevMotd().replace("\n", " / ")))
                        : "The whitelist is switched on and the server list shows the maintenance text.").icon("power_settings_new"));
        if (set.kick()) {
            steps.add(OpsUi.Step.of(on && s.kicked() ? "done" : on ? "active" : "todo", "Warnings",
                    "In the chat at " + M3.esc(Countdown.formatMarks(set.marks()).replace(",", ", ")) + " before the disconnect.").icon("campaign"));
            String kickDetail = s.onlineStaff() + " staff online &middot; " + s.onlineOthers() + " other players online"
                    + (on ? (s.kicked() ? " &middot; others were disconnected" : " &middot; others are disconnected " + (s.kickAt() > 0 ? "at " + stamp(s.kickAt()) : "soon")) : "")
                    + (on ? "" : "<br>Everybody who is not staff leaves " + set.kickDelaySeconds() + " seconds after the switch.");
            steps.add(OpsUi.Step.of(on && s.kicked() ? "done" : "todo", "Disconnect", kickDetail).icon("logout"));
        } else {
            steps.add(OpsUi.Step.of("skip", "Disconnect", "Kicking is off: players who are online stay.").icon("logout"));
        }
        steps.add(OpsUi.Step.of(on ? "active" : "todo", on && s.autoOffAt() > 0 ? "Ends automatically at " + stamp(s.autoOffAt()) : on ? "No automatic end" : "Ends",
                on ? (s.autoOffAt() > 0 ? "In " + OpsUi.count(s.autoOffAt(), "words", "now") + "." : "Somebody has to turn it off.")
                        : (set.autoOffMinutes() > 0 ? "By itself after " + set.autoOffMinutes() + " minutes unless you choose another time." : "When somebody turns it off, or after the time you choose.")).icon("timer"));
        return OpsUi.card("timeline", "How it runs", on ? M3.chip("On", "warn") : M3.chip("Off", "neutral"), OpsUi.steps(steps, false));
    }

    // ------------------------------------------------------------------ switch on

    private static String onCard(Model m) {
        MaintenanceEngine.Settings set = m.settings();
        StringBuilder chips = new StringBuilder("<div class=\"ops-chips\" role=\"group\" aria-label=\"Ends by itself after\">");
        int[] mins = {30, 60, 120, 240, 0};
        String[] names = {"30 min", "1 hour", "2 hours", "4 hours", "Never"};
        for (int i = 0; i < mins.length; i++) {
            chips.append("<button type=\"button\" class=\"ops-pick\" data-ops-fill=\"auto_off\" data-v=\"").append(mins[i]).append("\" aria-pressed=\"").append(mins[i] == set.autoOffMinutes()).append("\">")
                    .append(names[i]).append("</button>");
        }
        chips.append("</div>");
        String form = "<form action=\"" + PAGE + "/on\" method=\"post\" class=\"ops-form\">"
                + "<div class=\"ops-sub\">Pick when it should end. You can turn it off earlier at any time.</div>" + chips
                + OpsUi.field("Ends by itself after (minutes, 0 = never)", "<input name=\"auto_off\" inputmode=\"numeric\" value=\"" + set.autoOffMinutes() + "\">")
                + OpsUi.field("Reason (audit log)", "<input name=\"reason\" maxlength=\"200\" autocomplete=\"off\">")
                + "<div>" + M3.button("filled", "construction", "Turn maintenance mode on", M3.confirm("construction", "Turn maintenance mode on?",
                        "Players who are not staff are warned and disconnected, and nobody but staff can join.", "Turn on", true)) + "</div></form>";
        return "<div id=\"mm-on\">" + OpsUi.card("toggle_on", "Turn it on", null, form) + "</div>";
    }

    // ------------------------------------------------------------------ settings

    private static String settingsCard(Model m) {
        MaintenanceEngine.Settings set = m.settings();
        boolean admin = m.admin();
        String dis = admin ? "" : " disabled";
        StringBuilder f = new StringBuilder();
        if (!admin) {
            f.append("<div class=\"ops-sub\">Only the main admin can change these settings.</div>");
        }
        f.append("<form action=\"").append(PAGE).append("/settings\" method=\"post\" class=\"ops-form\">");
        f.append(OpsUi.details("campaign", "Server list text", "Two lines at most", true,
                OpsUi.field("Server list text (two lines, & codes work)", "<textarea name=\"motd\" rows=\"3\" maxlength=\"260\"" + dis + ">" + M3.esc(set.motd()) + "</textarea>")));
        f.append(OpsUi.details("logout", "Disconnect", set.kick() ? "After " + set.kickDelaySeconds() + " s" : "Off", false,
                OpsUi.check("kick", set.kick(), !admin, "Disconnect players who are not staff", null)
                        + OpsUi.field("Disconnect after (seconds)", "<input name=\"kick_delay\" inputmode=\"numeric\" value=\"" + set.kickDelaySeconds() + "\"" + dis + ">")
                        + OpsUi.field("Warnings before the disconnect (for example 5m,1m,30s,10s)", "<input name=\"marks\" maxlength=\"120\" value=\"" + M3.esc(Countdown.formatMarks(set.marks())) + "\"" + dis + ">")
                        + OpsUi.field("Warning text ({time} is replaced)", "<input name=\"announce\" maxlength=\"240\" value=\"" + M3.esc(set.announce()) + "\"" + dis + ">")
                        + OpsUi.field("Message the disconnected player sees", "<input name=\"kick_message\" maxlength=\"200\" value=\"" + M3.esc(set.kickMessage()) + "\"" + dis + ">")));
        f.append(OpsUi.details("badge", "Staff and timing", set.autoOffMinutes() > 0 ? "Usually ends after " + set.autoOffMinutes() + " min" : "Usually ends manually", false,
                OpsUi.field("Usual automatic end (minutes, 0 = never)", "<input name=\"auto_off_default\" inputmode=\"numeric\" value=\"" + set.autoOffMinutes() + "\"" + dis + ">")
                        + OpsUi.check("linked", set.linkedStay(), !admin, "Linked players of panel users may stay and join", null)));
        if (admin) {
            f.append("<div>").append(M3.button("filled", "save", "Save settings", null)).append("</div>");
        }
        f.append("</form>");
        return OpsUi.card("tune", "Settings", null, f.toString());
    }

    static List<String> texts() {
        return List.of("What players see", "Live preview, it follows the texts in the settings", "Server list", "Disconnect screen", "Warnings", "Disconnected", "Back to server list",
                "Minecraft Server", "Server list text (two lines, & codes work)", "Whitelist on", "Whitelist untouched", "Server access", "Staff online", "Other players", "Ends", "manually", "Disconnect after", "never",
                "Usual end", "Plan it and turn it on", "Switch on", "How it runs", "Turn it on", "Pick when it should end. You can turn it off earlier at any time.",
                "30 min", "1 hour", "2 hours", "4 hours", "Never", "Ends by itself after", "Disconnect", "Server list text", "Two lines at most", "Staff and timing",
                "Ends automatically at ...", "No automatic end", "Somebody has to turn it off.", "Kicking is off: players who are online stay.", "Warnings in the chat",
                "What anybody sees in the multiplayer list while maintenance is on. Colour codes with & work (&c red, &l bold).",
                "Shown to every player who is not staff when the countdown ends.",
                "Disconnecting is off: players who are online stay, new players are kept out by the whitelist.",
                "The warnings players get before the disconnect.", "Disconnecting is off, so no warnings are sent.",
                "The whitelist is switched on and the server list shows the maintenance text.",
                "When somebody turns it off, or after the time you choose.", "Staff stay and can join", "Only staff can join.");
    }
}
