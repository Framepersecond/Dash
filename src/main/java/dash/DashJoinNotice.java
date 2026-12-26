package dash;

import dash.cmd.Actor;
import dash.cmd.CmdPlatform;
import dash.cmd.Line;
import dash.cmd.StaffNotifier;
import org.bukkit.Bukkit;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.player.PlayerJoinEvent;

import java.util.List;

/** Tells a staff member what waits for them a few seconds after they join (the "join summary" of the notifier). */
final class DashJoinNotice implements Listener {
    /** Long enough for the join messages and the resource pack to be out of the way. */
    private static final long DELAY_TICKS = 60L;

    private final Dash plugin;
    private final CmdPlatform platform;

    DashJoinNotice(Dash plugin, CmdPlatform platform) {
        this.plugin = plugin;
        this.platform = platform;
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onJoin(PlayerJoinEvent event) {
        String name = event.getPlayer().getName();
        Bukkit.getScheduler().runTaskLater(plugin, () -> {
            org.bukkit.entity.Player player = Bukkit.getPlayerExact(name);
            if (player == null) {
                return;
            }
            Actor actor = PaperCmdPlatform.actorOf(player);
            List<Line> lines = StaffNotifier.joinSummary(actor);
            if (!lines.isEmpty()) {
                platform.send(name, lines);
            }
            List<Line> tickets = dash.cmd.TicketNotice.forPlayer(dash.cmd.Svc.dataDir(), actor, dash.cmd.Tr.of(platform.locale(name)));
            if (!tickets.isEmpty()) {
                platform.send(name, tickets);
            }
        }, DELAY_TICKS);
    }
}
