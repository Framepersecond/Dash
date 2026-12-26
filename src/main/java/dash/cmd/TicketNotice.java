package dash.cmd;

import dash.cmd.Ui.Role;
import dash.web.StaffPage;
import dash.web.StaffPage.TicketDetail;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

/**
 * What a player is told after joining when staff answered one of their tickets and now wait for them. Platform free: the caller
 * (the join listener of the server) sends the lines. At most three tickets are named, the rest is a count.
 */
public final class TicketNotice {
    private TicketNotice() {
    }

    public static List<Line> forPlayer(Path dataDir, Actor player, Tr tr) {
        List<Line> out = new ArrayList<>();
        if (dataDir == null || player == null || player.name().isBlank()) {
            return out;
        }
        Ui ui = new Ui(tr);
        int more = 0;
        for (TicketDetail t : StaffPage.tickets(dataDir)) {
            if (!"waiting_player".equalsIgnoreCase(t.status()) || !TicketLogic.ownedBy(t, player.name(), player.uuid())) {
                continue;
            }
            if (out.size() >= 3) {
                more++;
                continue;
            }
            String id = Fmt.shortId(t.id());
            out.add(Line.empty().text("\u258C ", Palette.ACCENT).text(tr.t("Staff answered your ticket #{0}.", id) + " ", Palette.TEXT)
                    .add(ui.button(tr.t("Read"), Role.PRIMARY, "/dash tickets view " + id, tr.t("Ticket #{0}", id), null)));
        }
        if (more > 0) {
            out.add(Line.empty().text("\u258C ", Palette.ACCENT).text(tr.t("{0} more tickets wait for your answer.", more) + " ", Palette.TEXT)
                    .add(ui.button(tr.t("My tickets"), Role.NEUTRAL, "/dash tickets mine", tr.t("My tickets"), null)));
        }
        return out;
    }
}
