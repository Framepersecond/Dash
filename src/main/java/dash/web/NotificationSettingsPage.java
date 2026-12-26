package dash.web;

import dash.Dash;
import dash.DiscordWebhookManager;
import dash.ops.DeliveryLog;
import dash.ops.NotifyView;
import dash.ops.OpsUi;

import java.util.ArrayList;
import java.util.List;

/** Notification routing: reads this platform's destinations and toggles and hands them to the shared view. */
public final class NotificationSettingsPage {
    private NotificationSettingsPage() { }

    private static NotifyView.Toggle toggle(String key, String title, String sub) {
        return new NotifyView.Toggle("notifications.ingame." + key, title, sub, Dash.getInstance().getConfig().getBoolean("notifications.ingame." + key, true));
    }

    public static String render(String message) {
        DiscordWebhookManager manager = Dash.getDiscordWebhookManager();
        boolean canWrite = HtmlTemplate.can("dash.web.pluginsettings.write");
        List<NotifyView.Dest> dests = new ArrayList<>();
        if (manager != null) {
            for (DiscordWebhookManager.WebhookEntry entry : manager.getWebhooks()) {
                String masked = DiscordWebhookManager.maskUrl(entry.url());
                dests.add(new NotifyView.Dest(masked, entry.events(), DeliveryLog.get(masked)));
            }
        }
        List<NotifyView.Toggle> toggles = List.of(
                toggle("enabled", "In-game delivery", "Send selected Dash events to online operators."),
                toggle("tickets", "New tickets", "Notify when a ticket or player report arrives."),
                toggle("applications", "Whitelist applications", "Notify when a player applies for the whitelist."),
                toggle("appeals", "Ban appeals", "Notify when a banned player sends an appeal."),
                toggle("updates", "Plugin updates", "Notify when a scan finds plugin updates."),
                toggle("security", "Security events", "Reserve delivery for security-relevant actions and alerts."),
                toggle("autopilot", "Autopilot alerts", "Tell online operators when Autopilot finds a problem, acts or needs an approval."),
                toggle("join-summary", "Summary when staff join", "Show staff what is waiting for them a few seconds after they join, with buttons."));
        String users = String.join(", ", Dash.getInstance().getConfig().getStringList("notifications.ingame.users"));
        StringBuilder html = new StringBuilder();
        if (message != null && !message.isBlank()) {
            html.append(OpsUi.flash(message, false));
        }
        html.append(NotifyView.body(new NotifyView.Model(dests, toggles, toggles.get(0).on(), users,
                "Comma-separated Minecraft names. Empty tells staff whose panel account may see the item, plus operators without a panel account and holders of dash.ticket.notify.",
                canWrite, HtmlTemplate.PLUGIN_WORD, System.currentTimeMillis())));
        return HtmlTemplate.page("Notifications", "/notifications", OpsUi.page("notify", System.currentTimeMillis(), html.toString()));
    }
}
