package dash.ops;

import dash.web.M3;

import java.util.List;
import java.util.Locale;

/**
 * Markup of the scheduled tasks page. Platform free: the platform page turns its task objects into {@link Row}s and
 * wraps the returned body. Actions and field names are those of the existing page (task_add, task_toggle, task_delete).
 */
public final class TasksView {
    private TasksView() {
    }

    public record Row(int id, boolean command, int intervalMinutes, String payload, boolean enabled, boolean running) {
    }

    /** Position 0..100 of an interval on the logarithmic rhythm axis (1 minute .. 7 days). */
    static double axis(int minutes) {
        double max = Math.log(10080.0);
        return Math.max(0, Math.min(100, Math.log(Math.max(1, minutes)) / max * 100.0));
    }

    static String every(int minutes) {
        if (minutes < 60) {
            return minutes + " min";
        }
        if (minutes % 1440 == 0) {
            return minutes / 1440 + (minutes == 1440 ? " day" : " days");
        }
        int h = minutes / 60;
        int m = minutes % 60;
        return m == 0 ? h + " h" : h + " h " + m + " min";
    }

    private static String shortPayload(String payload) {
        String p = payload == null ? "" : payload.replaceAll("\\s+", " ").trim();
        return p.length() > 48 ? p.substring(0, 47) + "\u2026" : p;
    }

    public static String body(List<Row> tasks, boolean canWrite) {
        long active = tasks.stream().filter(Row::enabled).count();
        long commands = tasks.stream().filter(Row::command).count();
        String facts = OpsUi.fact("Active", String.valueOf(active)) + OpsUi.fact("Paused", String.valueOf(tasks.size() - active))
                + OpsUi.fact("Console commands", String.valueOf(commands)) + OpsUi.fact("Broadcasts", String.valueOf(tasks.size() - commands));
        String hero = OpsUi.hero("secondary", 8, tasks.isEmpty() ? "" : OpsUi.hchip("event_repeat", active + " running on a timer"), "event_repeat", "Automation",
                tasks.isEmpty() ? "Nothing scheduled" : tasks.size() + (tasks.size() == 1 ? " scheduled task" : " scheduled tasks"),
                "Console commands and chat broadcasts that run by themselves, every few minutes or days, for as long as the server is up.",
                facts, canWrite ? M3.linkButton("filled", "add", "New task", "#tk-add", "data-ops-open=\"tk-add\"") : "",
                OpsUi.artBadge("event_repeat", String.valueOf(active), active == 1 ? "task running" : "tasks running"));
        StringBuilder main = new StringBuilder();
        if (tasks.isEmpty()) {
            main.append(OpsUi.card("schedule", "Tasks", null, OpsUi.empty("event_busy", "No scheduled tasks",
                    canWrite ? "Pick a template on the right or write your own: a command like save-all, or a message for the chat." : "Nobody has created a task yet.", null)));
        } else {
            main.append(OpsUi.card("schedule", "Tasks", M3.chip(tasks.size() + (tasks.size() == 1 ? " task" : " tasks"), "neutral"), rhythm(tasks) + list(tasks, canWrite)));
        }
        String side = canWrite ? "<div id=\"tk-add\">" + addCard() + "</div>" : OpsUi.callout(null, "lock", "You can see the tasks, but changing them needs the permission dash.web.tasks.write.");
        return hero + "<div class=\"ops-cols\"><div class=\"ops-main\">" + main + "</div><div class=\"ops-side\">" + side + "</div></div>";
    }

    /** The rhythm ruler: every task as a dot on a logarithmic time axis. */
    private static String rhythm(List<Row> tasks) {
        StringBuilder b = new StringBuilder("<div class=\"tk-rhythm\" role=\"img\" aria-label=\"How often the tasks run\"><div class=\"tk-axis\">");
        String[] ticks = {"1 min", "10 min", "1 h", "6 h", "1 day", "7 days"};
        int[] at = {1, 10, 60, 360, 1440, 10080};
        for (int i = 0; i < ticks.length; i++) {
            b.append("<span class=\"tk-tick\" style=\"--x:").append(String.format(Locale.ROOT, "%.2f", axis(at[i]))).append("\"><i></i><b>").append(ticks[i]).append("</b></span>");
        }
        for (Row t : tasks) {
            b.append("<span class=\"tk-dot").append(t.command() ? " cmd" : " msg").append(t.enabled() ? "" : " off").append("\" style=\"--x:").append(String.format(Locale.ROOT, "%.2f", axis(t.intervalMinutes())))
                    .append("\" title=\"#").append(t.id()).append(" \u00b7 ").append(M3.esc(shortPayload(t.payload()))).append(" \u00b7 every ").append(every(t.intervalMinutes())).append("\"><span class=\"material-symbols-rounded\" aria-hidden=\"true\">")
                    .append(t.command() ? "terminal" : "campaign").append("</span></span>");
        }
        return b.append("</div><div class=\"tk-legend\"><span><i class=\"tk-dot cmd\"></i>Console command</span><span><i class=\"tk-dot msg\"></i>Broadcast</span><span><i class=\"tk-dot off\"></i>Paused</span></div></div>").toString();
    }

    private static String list(List<Row> tasks, boolean canWrite) {
        StringBuilder rows = new StringBuilder();
        for (Row t : tasks) {
            String chips = M3.chip(t.command() ? "Console Command" : "Broadcast", t.command() ? "warn" : "info") + (t.running() ? M3.chip("Running", "ok") : "");
            String trail;
            if (canWrite) {
                trail = M3.actionForm("task_toggle", "data-toast=\"Task #" + t.id() + (t.enabled() ? " paused" : " resumed") + "\"",
                        M3.switchButton(t.enabled(), (t.enabled() ? "Pause" : "Resume") + " task " + t.id(), "data-m3-nobusy", true),
                        "task_id", String.valueOf(t.id()), "enabled", String.valueOf(!t.enabled()))
                        + M3.actionForm("task_delete", M3.confirm("delete", "Delete task #" + t.id() + " (" + shortPayload(t.payload()) + ")?", "The schedule is removed; nothing runs from it any more.", "Delete", true),
                        "<button type=\"submit\" class=\"ops-iconbtn danger\" aria-label=\"Delete task\" title=\"Delete task\" data-m3-nobusy><span class=\"material-symbols-rounded\">delete</span></button>",
                        "task_id", String.valueOf(t.id()));
            } else {
                trail = M3.chip(t.enabled() ? "Active" : "Paused", t.enabled() ? "ok" : "neutral");
            }
            rows.append("<div class=\"tk-row").append(t.enabled() ? "" : " off").append("\"><span class=\"tk-ico ").append(t.command() ? "cmd" : "msg").append("\"><span class=\"material-symbols-rounded\" aria-hidden=\"true\">")
                    .append(t.command() ? "terminal" : "campaign").append("</span></span><div class=\"tk-main\"><div class=\"tk-pay\" title=\"").append(M3.esc(t.payload())).append("\">")
                    .append(t.command() ? "<span class=\"tk-prompt\">/</span>" : "").append(M3.esc(t.payload())).append("</div><div class=\"tk-meta\">#").append(t.id()).append(" \u00b7 every ")
                    .append(every(t.intervalMinutes())).append(t.enabled() ? "" : " \u00b7 paused").append("</div></div><div class=\"tk-x\"><span class=\"tk-chips\">").append(chips).append("</span><span class=\"tk-act\">").append(trail).append("</span>").append("</div></div>");
        }
        return "<div class=\"tk-list\">" + rows + "</div>";
    }

    private static String tpl(String label, String icon, String type, String payload, int minutes) {
        return "<button type=\"button\" class=\"ops-pick\" data-ops-fill=\"payload\" data-v=\"" + M3.esc(payload) + "\" data-extra=\"task_type=" + type + ";interval=" + minutes + "\">"
                + "<span class=\"material-symbols-rounded\" aria-hidden=\"true\" style=\"font-size:18px\">" + icon + "</span>" + M3.esc(label) + "</button>";
    }

    private static String addCard() {
        String chips = "<div class=\"ops-chips\">" + tpl("Save the world", "save", "command", "save-all", 30)
                + tpl("Rules reminder", "gavel", "broadcast", "&7Please read the rules with /rules.", 60)
                + tpl("Vote reminder", "how_to_vote", "broadcast", "&6Enjoying the server? Vote with /vote!", 120)
                + tpl("Clear dropped items", "cleaning_services", "command", "kill @e[type=item]", 15) + "</div>";
        String form = "<form action=\"/action\" method=\"post\" data-toast=\"Task created\" class=\"ops-form\">" + M3.hidden("action", "task_add")
                + "<div class=\"ops-sub\">Start from a template and change it, or write your own.</div>" + chips
                + OpsUi.field("Type", "<select name=\"task_type\"><option value=\"command\">Console command</option><option value=\"broadcast\">Broadcast message</option></select>")
                + OpsUi.field("Payload", "<input name=\"payload\" required autocomplete=\"off\" spellcheck=\"false\" placeholder=\"save-all  or  Server restarts in 10 minutes\">")
                + OpsUi.field("Interval (minutes)", "<input type=\"number\" name=\"interval\" required min=\"1\" max=\"10080\" value=\"60\">")
                + "<div class=\"ops-note\" data-tk-hint></div><div>" + M3.button("filled", "add", "Create task", null) + "</div></form>";
        return OpsUi.card("add_circle", "Add a scheduled task", null, form);
    }

    public static List<String> texts() {
        return List.of("Automation", "task running", "tasks running", "Nothing scheduled", "scheduled task", "scheduled tasks", "running on a timer", "New task", "Console commands", "Broadcasts",
                "Console commands and chat broadcasts that run by themselves, every few minutes or days, for as long as the server is up.",
                "Pick a template on the right or write your own: a command like save-all, or a message for the chat.", "Nobody has created a task yet.",
                "You can see the tasks, but changing them needs the permission dash.web.tasks.write.", "Tasks", "task", "tasks", "Running", "Active", "Paused", "Console Command", "Broadcast",
                "Console command", "Broadcast message", "min", "day", "days", "h", "paused", "every", "Save the world", "Rules reminder", "Vote reminder", "Clear dropped items",
                "Start from a template and change it, or write your own.", "How often the tasks run", "1 min", "10 min", "1 h", "6 h", "1 day", "7 days",
                "&7Please read the rules with /rules.", "&6Enjoying the server? Vote with /vote!", "Add a scheduled task", "Type", "Payload", "Interval (minutes)", "Create task",
                "Sent to everybody in the chat. & colour codes work.", "Runs as the console. Write it without the leading slash.", "Server restarts in 10 minutes", "save-all", "Delete task", "Pause", "Resume", "Task created", "Delete", "The schedule is removed; nothing runs from it any more.");
    }
}
