package dash.web;

import dash.Dash;
import dash.data.ScheduledTaskManager;
import dash.data.ScheduledTaskManager.ScheduledTask;
import dash.ops.OpsUi;
import dash.ops.TasksView;

import java.util.List;

/** Scheduled tasks: reads the tasks of this platform and hands them to the shared view. */
public class ScheduledTasksPage {

    public static String render(String message) {
        boolean canWrite = HtmlTemplate.can("dash.web.tasks.write");
        ScheduledTaskManager mgr = Dash.getScheduledTaskManager();
        List<ScheduledTask> tasks = mgr != null ? mgr.getAllTasks() : List.of();
        List<TasksView.Row> rows = tasks.stream()
                .map(t -> new TasksView.Row(t.id(), "command".equals(t.taskType()), t.intervalMinutes(), t.payload(), t.enabled(), mgr.isRunning(t.id())))
                .toList();
        return HtmlTemplate.page("Scheduled Tasks", "/scheduled-tasks", OpsUi.page("tasks", System.currentTimeMillis(), TasksView.body(rows, canWrite)));
    }
}
