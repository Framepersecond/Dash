package dash;

import dash.security.DiscordWebhookPolicy;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.event.ClickEvent;
import net.kyori.adventure.text.event.HoverEvent;
import net.kyori.adventure.text.format.NamedTextColor;
import net.kyori.adventure.text.format.TextDecoration;
import org.bukkit.Bukkit;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.HandlerList;
import org.bukkit.event.Listener;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.plugin.java.JavaPlugin;
import org.bukkit.scheduler.BukkitTask;

import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.InetSocketAddress;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

public class SetupNotifier implements Listener {

    private final JavaPlugin plugin;
    private final RegistrationManager registrationManager;


    public SetupNotifier(JavaPlugin plugin, RegistrationManager registrationManager) {
        this.plugin = plugin;
        this.registrationManager = registrationManager;
    }

    /** Milliseconds after a join before the chat of the player is ready; Pumpkin reports a join before it can send anything. */
    private static final long CHAT_READY = 2000;
    private final Map<UUID, Long> joined = new ConcurrentHashMap<>();
    private final Set<UUID> told = ConcurrentHashMap.newKeySet();
    private BukkitTask watch;

    @EventHandler
    public void onPlayerJoin(PlayerJoinEvent event) {
        joined.put(event.getPlayer().getUniqueId(), System.currentTimeMillis());
        told.remove(event.getPlayer().getUniqueId());
    }

    /** Looks for operators who do not have the link yet, also those who became one while they were online. Ends once there is an owner. */
    public void start() {
        watch = Bukkit.getScheduler().runTaskTimer(plugin, this::look, 40L, 20L);
    }

    private void look() {
        Set<UUID> online = new HashSet<>();
        for (Player player : Bukkit.getOnlinePlayers()) {
            UUID id = player.getUniqueId();
            online.add(id);
            if (told.contains(id) || !player.isOp() || System.currentTimeMillis() - joined.getOrDefault(id, 0L) < CHAT_READY) {
                continue;
            }
            if (!new WebAuth(plugin).isSetupRequired()) { // the web server has its own copy of the accounts, so read them again
                watch.cancel();
                HandlerList.unregisterAll(this);
                return;
            }
            told.add(id);
            send(player);
        }
        told.retainAll(online);
        joined.keySet().retainAll(online);
    }

    private void send(Player player) {
        String code = registrationManager.generateCode(player.getUniqueId().toString(), player.getName(), "ADMIN", List.of());
        String setupUrl = ownerSetupUrl(plugin, player, code);
        String baseUrl = ownerSetupUrl(plugin, player, null);

        Component message = Component.text()
                .append(Component.text("[Dash] ", NamedTextColor.AQUA))
                .append(Component.text("Panel setup is still required. Click here to open setup.", NamedTextColor.YELLOW, TextDecoration.BOLD)
                        .clickEvent(ClickEvent.openUrl(setupUrl))
                        .hoverEvent(HoverEvent.showText(Component.text("Click to authenticate server!"))))
                .build();

        Compat.send(player, Component.empty());
        Compat.send(player, message);
        Compat.send(player, Component.text("Setup URL: " + setupUrl, NamedTextColor.GRAY));
        Compat.send(player, Component.text("Code expires in 5 minutes.", NamedTextColor.RED));
        Compat.send(player, Component.empty());
        Compat.send(player, Component.text("If clicking the link doesn't work:", NamedTextColor.GRAY));
        Compat.send(player, Component.text("1. Go to: ", NamedTextColor.GRAY)
                .append(Component.text(baseUrl, NamedTextColor.WHITE)));
        Compat.send(player, Component.text("2. Enter code: ", NamedTextColor.GRAY)
                .append(Component.text(code, NamedTextColor.GREEN, TextDecoration.BOLD)));
        Compat.send(player, Component.empty());

        WebActionLogger.log("SETUP_CODE_GENERATED", "Player " + player.getName() + " received setup link");
    }

    public void sendDiscordSetupNotificationIfConfigured() {
        String webhookUrl = plugin.getConfig().getString("setup-discord-webhook-url", "").trim();
        if (webhookUrl.isEmpty() || !DiscordWebhookPolicy.isAllowed(webhookUrl)) {
            return;
        }

        Bukkit.getScheduler().runTaskAsynchronously(plugin, () -> {
            try {
                String setupUrl = ownerSetupUrl(plugin, null, null);
                String payload = "{\"content\":\"Dash setup required on server **" + escapeJson(Bukkit.getServer().getName())
                        + "**. Open: " + escapeJson(setupUrl) + "\"}";

                HttpURLConnection connection = (HttpURLConnection) DiscordWebhookPolicy.requireAllowed(webhookUrl).toURL().openConnection();
                connection.setInstanceFollowRedirects(false);
                connection.setRequestMethod("POST");
                connection.setRequestProperty("Content-Type", "application/json");
                connection.setDoOutput(true);

                try (OutputStream os = connection.getOutputStream()) {
                    os.write(payload.getBytes(StandardCharsets.UTF_8));
                }

                int status = connection.getResponseCode();
                WebActionLogger.log("SETUP_DISCORD_NOTIFY", "Webhook status=" + status);
            } catch (Exception ex) {
                plugin.getLogger().warning("Failed to send setup webhook: " + ex.getMessage());
            }
        });
    }

    /** The link for the first owner: when NeoDash started this server, the address it opens the panel with. */
    public static String ownerSetupUrl(JavaPlugin plugin, Player player, String code) {
        String neoDash = dash.restart.NeoDashRestart.panelUrl();
        if (neoDash.isEmpty() || !plugin.getConfig().getString("panel-url", "").isBlank() || !plugin.getConfig().getString("server-ip", "").isBlank()) {
            return buildSetupUrl(plugin, player, code);
        }
        return neoDash + "/setup" + (code == null || code.isBlank() ? "" : "?code=" + code);
    }

    /** The host the player typed to join, or "". Pumpkin does not pass it on: there it is the host NeoDash is opened with. */
    static String joinHost(Player player) {
        if (dash.pumpkin.Pumpkin.active()) {
            return dash.restart.NeoDashRestart.panelHost();
        }
        try {
            InetSocketAddress virtualHost = player == null ? null : Compat.virtualHost(player);
            return virtualHost == null || virtualHost.getHostString() == null ? "" : virtualHost.getHostString();
        } catch (RuntimeException | LinkageError ignored) {
            return "";
        }
    }

    public static String buildSetupUrl(JavaPlugin plugin, Player player, String code) {
        String fallback = plugin.getConfig().getString("panel-url", "").trim();
        boolean sslEnabled = plugin.getConfig().getBoolean("ssl-enabled",
                plugin.getConfig().getBoolean("ssl.enabled", false));
        String host = plugin.getConfig().getString("server-ip", "").trim();

        if (host.isBlank()) {
            host = joinHost(player);
        }

        if (host.isBlank()) {
            host = Bukkit.getIp();
        }
        if (host == null || host.isBlank()) {
            host = "localhost";
        }

        String base = "http://" + normalizeHost(host) + ":" + Dash.getWebPort() + "/setup";
        if (!fallback.isEmpty()) {
            String publicBase = normalizePublicBaseUrl(fallback, sslEnabled);
            base = publicBase.endsWith("/") ? publicBase + "setup" : publicBase + "/setup";
        }

        if (code == null || code.isBlank()) {
            return base;
        }

        return base + (base.contains("?") ? "&" : "?") + "code=" + code;
    }

    public static String buildReportUrl(JavaPlugin plugin, Player player, String token) {
        boolean sslEnabled = plugin.getConfig().getBoolean("ssl-enabled",
                plugin.getConfig().getBoolean("ssl.enabled", false));
        String explicit = plugin.getConfig().getString("report-url", "").trim();
        String viaSite = dash.community.SupportModule.reportUrlBase();
        if (explicit.isBlank() && (viaSite.startsWith("http://") || viaSite.startsWith("https://"))) {
            return viaSite + "?token=" + token; // the public website address (public-site.base-url) and the live report path
        }
        String base;
        if (!explicit.isBlank()) {
            base = normalizePublicBaseUrl(explicit, true);
        } else if (sslEnabled) {
            return "";
        } else {
            String host = plugin.getConfig().getString("server-ip", "").trim();
            if (host.isBlank()) host = joinHost(player);
            if (host.isBlank()) host = Bukkit.getIp();
            if (host == null || host.isBlank()) host = "localhost";
            host = normalizeHost(host);
            base = "http://" + addPortWhenRequired(host, Dash.getWebPort(), false);
        }
        while (base.endsWith("/")) base = base.substring(0, base.length() - 1);
        return base + dash.community.SupportModule.reportPath() + "?token=" + token;
    }

    private static String addPortWhenRequired(String host, int port, boolean sslEnabled) {
        if (sslEnabled || host.matches(".*:\\d+$") || host.startsWith("[") && host.contains("]:")) return host;
        return host.contains(":") && !host.startsWith("[") ? "[" + host + "]:" + port : host + ":" + port;
    }

    private static String normalizeHost(String raw) {
        if (raw == null) {
            return "localhost";
        }
        String host = raw.trim();
        if (host.regionMatches(true, 0, "http://", 0, 7)) {
            host = host.substring(7);
        } else if (host.regionMatches(true, 0, "https://", 0, 8)) {
            host = host.substring(8);
        }
        int slash = host.indexOf('/');
        if (slash >= 0) {
            host = host.substring(0, slash);
        }
        return host.isBlank() ? "localhost" : host;
    }

    private static String normalizePublicBaseUrl(String raw, boolean sslEnabled) {
        String url = raw == null ? "" : raw.trim();
        if (url.isBlank()) {
            return "";
        }
        if (sslEnabled && url.regionMatches(true, 0, "http://", 0, 7)) {
            url = "https://" + url.substring(7);
        } else if (!url.regionMatches(true, 0, "http://", 0, 7)
                && !url.regionMatches(true, 0, "https://", 0, 8)) {
            url = (sslEnabled ? "https://" : "http://") + url;
        }
        while (url.endsWith("/") && url.length() > "https://".length()) {
            url = url.substring(0, url.length() - 1);
        }
        return url;
    }

    private String escapeJson(String value) {
        return value.replace("\\", "\\\\").replace("\"", "\\\"");
    }
}
