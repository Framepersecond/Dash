package dash;

import dash.restart.RestartPlatform;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.serializer.legacy.LegacyComponentSerializer;
import net.kyori.adventure.title.Title;
import org.bukkit.Bukkit;
import org.bukkit.entity.Player;
import org.bukkit.plugin.java.JavaPlugin;

import java.time.Duration;
import java.util.Optional;
import java.util.function.Supplier;

/**
 * Paper adapter of the restart module: warnings in chat and as titles, the restart through the same call the panel's restart
 * button uses ({@code Bukkit.spigot().restart()}, which runs the restart script of spigot.yml), and the learned quiet window of
 * the Intelligence page.
 */
final class PaperRestartPlatform implements RestartPlatform {
    private static final LegacyComponentSerializer LEGACY = LegacyComponentSerializer.legacyAmpersand();

    private final JavaPlugin plugin;
    private final Supplier<dash.data.IntelligenceManager.MaintenanceWindow> window;

    PaperRestartPlatform(JavaPlugin plugin, Supplier<dash.data.IntelligenceManager.MaintenanceWindow> window) {
        this.plugin = plugin;
        this.window = window;
    }

    @Override
    public int onlinePlayers() {
        return Bukkit.getOnlinePlayers().size();
    }

    @Override
    public void announce(String chat, String title, String subtitle) {
        if (!plugin.isEnabled()) {
            return;
        }
        Component line = LEGACY.deserialize(clean(chat));
        Title shown = title == null || title.isBlank() ? null
                : Title.title(LEGACY.deserialize(clean(title)), LEGACY.deserialize(clean(subtitle)),
                        Title.Times.times(Duration.ofMillis(300), Duration.ofSeconds(2), Duration.ofMillis(600)));
        Bukkit.getScheduler().runTask(plugin, () -> {
            Bukkit.getServer().broadcast(line);
            if (shown != null) {
                for (Player player : Bukkit.getOnlinePlayers()) {
                    player.showTitle(shown);
                }
            }
        });
    }

    @Override
    public boolean restart(String actor) {
        if (!plugin.isEnabled()) {
            return false;
        }
        try {
            Bukkit.getScheduler().runTaskLater(plugin, () -> {
                WebActionLogger.log("RESTART", "Server restart initiated by the restart module (" + actor + ")",
                        actor == null || actor.isBlank() ? null : actor, null);
                Bukkit.spigot().restart();
            }, 20L);
            return true;
        } catch (RuntimeException ex) {
            return false;
        }
    }

    @Override
    public Optional<QuietWindow> suggestedWindow() {
        try {
            dash.data.IntelligenceManager.MaintenanceWindow w = window.get();
            return w == null ? Optional.empty() : Optional.of(new QuietWindow(w.day(), w.hour(), w.confidence(), w.message()));
        } catch (RuntimeException ex) {
            return Optional.empty();
        }
    }

    private static String clean(String text) {
        if (text == null) {
            return "";
        }
        StringBuilder out = new StringBuilder(text.length());
        for (int i = 0; i < text.length() && out.length() < 300; i++) {
            char c = text.charAt(i);
            out.append(Character.isISOControl(c) || c == '§' ? ' ' : c);
        }
        return out.toString();
    }
}
