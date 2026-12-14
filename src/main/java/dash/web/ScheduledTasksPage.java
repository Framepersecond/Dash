package dash.web;

import dash.Dash;
import dash.data.ScheduledTaskManager;
import dash.data.ScheduledTaskManager.ScheduledTask;

import java.util.List;

/** Scheduled tasks in the "Dash M3 Expressive v2" design language. */
public class ScheduledTasksPage {

    public static String render(String message) {
        boolean canWrite = HtmlTemplate.can("dash.web.tasks.write");
        ScheduledTaskManager mgr = Dash.getScheduledTaskManager();
        List<ScheduledTask> tasks = mgr != null ? mgr.getAllTasks() : List.of();
        long active = tasks.stream().filter(ScheduledTask::enabled).count();

        StringBuilder html = new StringBuilder(10_000);
        html.append("<div data-screen-label=\"Tasks\" style=\"display:flex;flex-direction:column;gap:16px\">")
                .append("<div style=\"display:flex;gap:2px;flex-wrap:wrap\">")
                .append(stat("TASKS", String.valueOf(tasks.size()), "var(--pc)", "var(--opc)", "32px 8px 8px 32px"))
                .append(stat("ACTIVE", String.valueOf(active), "var(--okc)", "var(--onokc)", "8px"))
                .append(stat("PAUSED", String.valueOf(tasks.size() - active), "var(--sc2)", "var(--osc2)", "8px 32px 32px 8px"))
                .append("</div>");

        StringBuilder rows = new StringBuilder();
        for (int i = 0; i < tasks.size(); i++) {
            ScheduledTask task = tasks.get(i);
            boolean running = mgr != null && mgr.isRunning(task.id());
            boolean command = "command".equals(task.taskType());
            String trailing = M3.chip(task.getFormattedType(), command ? "warn" : "info")
                    + (running ? M3.chip("Running", "ok") : "") + (!task.enabled() && canWrite ? M3.chip("Paused", "neutral") : "");
            if (canWrite) {
                trailing += M3.actionForm("task_toggle", "data-toast=\"Task #" + task.id() + (task.enabled() ? " paused" : " resumed") + "\"",
                        M3.switchButton(task.enabled(), (task.enabled() ? "Pause" : "Resume") + " task " + task.id(), "data-m3-nobusy", true),
                        "task_id", String.valueOf(task.id()), "enabled", String.valueOf(!task.enabled()))
                        + M3.actionForm("task_delete", M3.confirm("delete", "Delete task #" + task.id() + " (" + shortPayload(task.payload()) + ")?", "The schedule is removed; nothing runs from it any more.", "Delete", true),
                        "<button type=\"submit\" aria-label=\"Delete task\" data-m3-nobusy style=\"width:48px;height:48px;border-radius:24px;border:0;background:transparent;color:var(--onv);display:grid;place-items:center;cursor:pointer;flex:none\" style-hover=\"background:var(--ec);color:var(--oec)\"><span class=\"material-symbols-rounded\" style=\"font-size:20px\">delete</span></button>",
                        "task_id", String.valueOf(task.id()));
            } else {
                trailing += M3.chip(task.enabled() ? "Active" : "Paused", task.enabled() ? "ok" : "neutral");
            }
            rows.append("<div style=\"display:flex;align-items:center;gap:12px;padding:12px 14px;border-radius:").append(M3.stackRadius(i, tasks.size()))
                    .append(";background:var(--bg);flex-wrap:wrap\"><span class=\"material-symbols-rounded\" style=\"color:").append(task.enabled() ? "var(--p)" : "var(--onv)").append("\">")
                    .append(command ? "terminal" : "campaign").append("</span><div style=\"flex:1 1 240px;min-width:0\"><div title=\"").append(M3.esc(task.payload())).append("\" style=\"font:500 14px 'JetBrains Mono',monospace;overflow-wrap:anywhere;display:-webkit-box;-webkit-line-clamp:3;-webkit-box-orient:vertical;overflow:hidden").append(task.enabled() ? "" : ";opacity:.7").append("\">")
                    .append(M3.esc(task.payload())).append("</div><div style=\"font-size:12px;color:var(--onv)\">#").append(task.id()).append(" · every ").append(M3.esc(task.getFormattedInterval()))
                    .append("</div></div><div style=\"display:flex;align-items:center;gap:8px\">").append(trailing).append("</div></div>");
        }
        html.append(M3.section("schedule", "Scheduled tasks", null,
                tasks.isEmpty() ? M3.empty("event_busy", "No scheduled tasks", canWrite ? "Create one below to run a command or broadcast on a fixed interval." : null)
                        : "<div style=\"display:flex;flex-direction:column;gap:4px\">" + rows + "</div>"));

        if (canWrite) {
            html.append(M3.section("add_circle", "Add a scheduled task", null,
                    "<form action=\"/action\" method=\"post\" data-toast=\"Task created\" style=\"display:grid;grid-template-columns:repeat(auto-fit,minmax(min(200px,100%),1fr));gap:16px 8px;align-items:end;margin:4px 0 0\">" + M3.hidden("action", "task_add")
                            + M3.field("Type", "<select name=\"task_type\"><option value=\"command\">Console command</option><option value=\"broadcast\">Broadcast message</option></select>", null)
                            + "<div style=\"grid-column:span 2\">" + M3.field("Payload", "<input name=\"payload\" required autocomplete=\"off\" spellcheck=\"false\" placeholder=\"save-all  or  Server restarts in 10 minutes\">", null) + "</div>"
                            + M3.field("Interval (minutes)", "<input type=\"number\" name=\"interval\" required min=\"1\" max=\"10080\" value=\"60\">", null)
                            + "<div style=\"grid-column:1/-1;display:flex;justify-content:flex-end\">" + M3.button("filled", "add", "Create task", null) + "</div></form>"));
        }
        if (canWrite) {
            // the placeholder follows the task type: a console command or a chat message
            html.append("<script>(function(){var t=document.querySelector('select[name=task_type]'),p=document.querySelector('input[name=payload]');if(!t||!p)return;function ph(){p.placeholder=t.value==='broadcast'?'Server restarts in 10 minutes':'save-all';}t.addEventListener('change',ph);ph();})();</script>");
        }
        html.append("</div>");
        return HtmlTemplate.page("Scheduled Tasks", "/scheduled-tasks", html.toString());
    }

    private static String shortPayload(String payload) {
        String p = payload == null ? "" : payload.replaceAll("\s+", " ").trim();
        return p.length() > 48 ? p.substring(0, 47) + "…" : p;
    }

    private static String stat(String label, String value, String bg, String fg, String radius) {
        return "<div style=\"flex:1 1 140px;background:" + bg + ";color:" + fg + ";border-radius:" + radius + ";padding:18px 20px;display:flex;flex-direction:column;gap:2px\"><span style=\"font-size:12px;font-weight:700;letter-spacing:.6px\">"
                + label + "</span><span style=\"font-size:36px;line-height:44px;font-weight:800;font-variation-settings:'wdth' 125;font-variant-numeric:tabular-nums\">" + value + "</span></div>";
    }
}
