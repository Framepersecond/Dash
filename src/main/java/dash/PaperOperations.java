package dash;

import dash.community.CommunityPlatform;
import dash.data.AutopilotEngine;
import dash.data.IntelligenceManager;
import dash.lag.LagCollector;
import dash.maintenance.MaintenancePlatform;
import dash.restart.RestartPlatform;
import org.bukkit.plugin.java.JavaPlugin;

import java.util.function.BiPredicate;
import java.util.function.Supplier;

/**
 * Installs the Paper side of the operations modules (restarts, maintenance mode, lag detective) next to the feature modules.
 * Called by {@code AdminWebServer.startFeatures()} / {@code stopFeatures()}.
 */
final class PaperOperations {
    private static PaperRestartPlatform restart;
    private static PaperMaintenancePlatform maintenance;
    private static PaperLagCollector lag;
    private static PaperCommunityPlatform community;
    private static PaperChatModeration chat;
    private static PaperGdprPlatform gdpr;
    private static PaperQolPlatform qol;
    private static PaperPlayerEditPlatform playerEdit;

    private PaperOperations() {
    }

    static synchronized void install(JavaPlugin plugin, IntelligenceManager intelligence, BiPredicate<String, String> linkedPlayer,
            Supplier<AutopilotEngine> autopilot) {
        uninstall();
        restart = new PaperRestartPlatform(plugin, intelligence::maintenanceWindow);
        RestartPlatform.Holder.install(restart);
        maintenance = new PaperMaintenancePlatform(plugin, linkedPlayer);
        maintenance.register();
        MaintenancePlatform.Holder.install(maintenance);
        community = new PaperCommunityPlatform(plugin, autopilot);
        community.register();
        CommunityPlatform.Holder.install(community);
        chat = new PaperChatModeration(plugin);
        chat.register();
        dash.chatmod.ChatPlatform.Holder.install(chat);
        gdpr = new PaperGdprPlatform(plugin);
        dash.gdpr.GdprPlatform.Holder.install(gdpr);
        qol = new PaperQolPlatform(plugin);
        dash.qol.QolPlatform.Holder.install(qol);
        playerEdit = new PaperPlayerEditPlatform(plugin);
        dash.playeredit.PlayerEditPlatform.Holder.install(playerEdit);
        if (plugin instanceof Dash dash) {
            lag = new PaperLagCollector(dash);
            LagCollector.Holder.install(lag);
        }
    }

    static synchronized void uninstall() {
        if (restart != null) {
            RestartPlatform.Holder.uninstall(restart);
            restart = null;
        }
        if (maintenance != null) {
            MaintenancePlatform.Holder.uninstall(maintenance);
            maintenance.unregister();
            maintenance = null;
        }
        if (community != null) {
            CommunityPlatform.Holder.uninstall(community);
            community.unregister();
            community = null;
        }
        if (chat != null) {
            dash.chatmod.ChatPlatform.Holder.uninstall(chat);
            chat.unregister();
            chat = null;
        }
        if (gdpr != null) {
            dash.gdpr.GdprPlatform.Holder.uninstall(gdpr);
            gdpr = null;
        }
        if (qol != null) {
            dash.qol.QolPlatform.Holder.uninstall(qol);
            qol = null;
        }
        if (playerEdit != null) {
            dash.playeredit.PlayerEditPlatform.Holder.uninstall(playerEdit);
            playerEdit = null;
        }
        if (lag != null) {
            LagCollector.Holder.uninstall(lag);
            lag = null;
        }
    }
}
