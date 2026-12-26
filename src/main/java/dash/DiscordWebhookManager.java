package dash;

import dash.security.DiscordWebhookPolicy;
import org.bukkit.Bukkit;
import org.bukkit.plugin.java.JavaPlugin;

import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.util.*;
import java.util.concurrent.CopyOnWriteArrayList;

/**
 * Reads Discord webhook configurations from config.yml and dispatches
 * JSON payloads asynchronously to webhooks subscribed to a given event.
 *
 * Config structure:
 * <pre>
 * discord-webhooks:
 *   - url: "https://discord.com/api/webhooks/..."
 *     events:
 *       - audit
 *       - chat
 *       - server_start_stop
 *       - console_warnings
 *       - autopilot
 *       - security
 * </pre>
 */
public class DiscordWebhookManager {

    private final JavaPlugin plugin;
    private final List<WebhookEntry> webhooks = new CopyOnWriteArrayList<>();

    public static final String EVENT_AUDIT = "audit";
    public static final String EVENT_CHAT = "chat";
    public static final String EVENT_SERVER_START_STOP = "server_start_stop";
    public static final String EVENT_CONSOLE_WARNINGS = "console_warnings";
    public static final String EVENT_AUTOPILOT = "autopilot";
    public static final String EVENT_SECURITY = "security";

    public static final String[] ALL_EVENTS = {
            EVENT_AUDIT, EVENT_CHAT, EVENT_SERVER_START_STOP, EVENT_CONSOLE_WARNINGS, EVENT_AUTOPILOT, EVENT_SECURITY
    };

    public DiscordWebhookManager(JavaPlugin plugin) {
        this.plugin = plugin;
        reload();
    }

    /** Re-reads webhook list from config.yml. */
    public void reload() {
        webhooks.clear();
        List<?> raw = plugin.getConfig().getList("discord-webhooks");
        if (raw == null) return;

        for (Object obj : raw) {
            if (obj instanceof Map<?, ?> map) {
                String url = String.valueOf(map.get("url")).trim();
                if (url.isEmpty() || url.equals("null") || !DiscordWebhookPolicy.isAllowed(url)) continue;
                List<String> events = new ArrayList<>();
                Object evtObj = map.get("events");
                if (evtObj instanceof List<?> evtList) {
                    for (Object e : evtList) {
                        events.add(String.valueOf(e).trim().toLowerCase());
                    }
                }
                webhooks.add(new WebhookEntry(url, events));
            }
        }
    }

    /** Returns the current webhook list (read-only snapshot). */
    public List<WebhookEntry> getWebhooks() {
        return Collections.unmodifiableList(webhooks);
    }

    /**
     * Saves the given list of webhooks to config.yml and reloads in-memory state.
     */
    public void saveWebhooks(List<WebhookEntry> entries) {
        List<Map<String, Object>> serialized = new ArrayList<>();
        for (WebhookEntry entry : entries) {
            if (entry == null || !DiscordWebhookPolicy.isAllowed(entry.url())) continue;
            Map<String, Object> map = new LinkedHashMap<>();
            map.put("url", entry.url());
            map.put("events", new ArrayList<>(entry.events()));
            serialized.add(map);
        }
        plugin.getConfig().set("discord-webhooks", serialized);
        plugin.saveConfig();
        reload();
    }

    /**
     * Send a message to all webhooks subscribed to the given event.
     * Runs asynchronously on the Bukkit scheduler.
     */
    public void dispatch(String event, String message) {
        if (webhooks.isEmpty()) {
            return;
        }
        String normalizedEvent = event == null ? "" : event.toLowerCase(Locale.ROOT);
        Runnable task = () -> {
            for (WebhookEntry entry : webhooks) {
                if (entry.events().contains(normalizedEvent)) {
                    sendPayload(entry.url(), message);
                }
            }
        };
        runDispatch(task);
    }

    /** Sends a diagnostic message to every configured webhook, regardless of subscriptions. */
    public int dispatchTest(String message) {
        List<WebhookEntry> targets = List.copyOf(webhooks);
        if (targets.isEmpty()) {
            return 0;
        }
        runDispatch(() -> targets.forEach(entry -> sendPayload(entry.url(), message)));
        return targets.size();
    }

    /**
     * Send a rich embed to all webhooks subscribed to the given event.
     */
    public void dispatchEmbed(String event, String title, String description, int color) {
        if (webhooks.isEmpty()) {
            return;
        }
        String normalizedEvent = event == null ? "" : event.toLowerCase(Locale.ROOT);
        String payload = "{\"embeds\":[{\"title\":\"" + escapeJson(neutralizeMentions(title, 250))
                + "\",\"description\":\"" + escapeJson(neutralizeMentions(description, 3900))
                + "\",\"color\":" + color + "}],\"allowed_mentions\":{\"parse\":[]}}";
        Runnable task = () -> {
            for (WebhookEntry entry : webhooks) {
                if (entry.events().contains(normalizedEvent)) {
                    sendRawPayload(entry.url(), payload);
                }
            }
        };
        runDispatch(task);
    }


    private void runDispatch(Runnable task) {
        // During shutdown Paper rejects scheduler registrations for disabled plugins.
        // Fall back to direct execution so stop/warning webhooks do not crash the plugin.
        if (plugin.isEnabled()) {
            Bukkit.getScheduler().runTaskAsynchronously(plugin, task);
        } else {
            task.run();
        }
    }

    private void sendPayload(String webhookUrl, String message) {
        String payload = "{\"content\":\"" + escapeJson(neutralizeMentions(message, 1900))
                + "\",\"allowed_mentions\":{\"parse\":[]}}";
        sendRawPayload(webhookUrl, payload);
    }

    /**
     * Shows a webhook URL without its token: {@code .../webhooks/<id>/••••abcd}. The settings page renders this form
     * and the save handler maps an unchanged masked value back to the stored URL.
     */
    public static String maskUrl(String url) {
        if (url == null || url.isBlank()) {
            return "";
        }
        String trimmed = url.trim();
        int marker = trimmed.indexOf("/webhooks/");
        if (marker < 0) {
            return "••••" + trimmed.substring(Math.max(0, trimmed.length() - 4));
        }
        String rest = trimmed.substring(marker + "/webhooks/".length());
        int slash = rest.indexOf('/');
        if (slash < 0) {
            return trimmed.substring(0, marker + "/webhooks/".length()) + "••••";
        }
        String token = rest.substring(slash + 1);
        int query = token.indexOf('?');
        if (query >= 0) {
            token = token.substring(0, query);
        }
        return trimmed.substring(0, marker + "/webhooks/".length()) + rest.substring(0, slash + 1)
                + "••••" + token.substring(Math.max(0, token.length() - 4));
    }

    /** Breaks @everyone/@here/user pings and bounds the length; chat text and audit details are untrusted. */
    private static String neutralizeMentions(String value, int max) {
        if (value == null) return "";
        String text = value.length() > max ? value.substring(0, max) : value;
        return text.replace("@", "@​");
    }

    private void sendRawPayload(String webhookUrl, String jsonPayload) {
        try {
            HttpURLConnection conn = (HttpURLConnection) DiscordWebhookPolicy.requireAllowed(webhookUrl).toURL().openConnection();
            conn.setInstanceFollowRedirects(false);
            conn.setRequestMethod("POST");
            conn.setRequestProperty("Content-Type", "application/json");
            conn.setDoOutput(true);
            conn.setConnectTimeout(5000);
            conn.setReadTimeout(5000);

            try (OutputStream os = conn.getOutputStream()) {
                os.write(jsonPayload.getBytes(StandardCharsets.UTF_8));
            }

            int status = conn.getResponseCode();
            dash.ops.DeliveryLog.record(maskUrl(webhookUrl), status >= 200 && status < 300, "HTTP " + status, System.currentTimeMillis());
            if (status < 200 || status >= 300) {
                plugin.getLogger().warning("[Webhook] Discord returned HTTP " + status + ".");
            }
        } catch (Exception ex) {
            dash.ops.DeliveryLog.record(maskUrl(webhookUrl), false, String.valueOf(ex.getMessage()), System.currentTimeMillis());
            plugin.getLogger().warning("[Webhook] Failed to send: " + ex.getMessage());
        }
    }

    private static String escapeJson(String value) {
        if (value == null) return "";
        StringBuilder out = new StringBuilder(value.length() + 16);
        for (int i = 0; i < value.length(); i++) {
            char c = value.charAt(i);
            switch (c) {
                case '\\' -> out.append("\\\\");
                case '"' -> out.append("\\\"");
                case '\n' -> out.append("\\n");
                case '\r' -> { }
                case '\t' -> out.append("\\t");
                default -> {
                    if (c < 0x20) {
                        out.append(String.format("\\u%04x", (int) c));
                    } else {
                        out.append(c);
                    }
                }
            }
        }
        return out.toString();
    }

    public record WebhookEntry(String url, List<String> events) {
        public boolean subscribedTo(String event) {
            return events.contains(event.toLowerCase());
        }
    }
}
