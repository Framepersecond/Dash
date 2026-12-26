package dash.cmd;

import dash.community.AppealStore;
import dash.community.AppealsModule;
import dash.community.ApplicationStore;
import dash.community.WhitelistApplyModule;
import dash.update.UpdateModels;
import dash.update.UpdateService;
import dash.web.StaffPage;
import dash.web.StaffPage.TicketDetail;

import java.nio.file.Path;
import java.util.List;

/**
 * The numbers behind the hub and the join summary: what waits for the staff, and what the player's own tickets are doing.
 * Every number is -1 when the sender may not see it or the module is off, so a missing number never looks like "zero".
 */
public record HubData(int tickets, int applications, int appeals, int updates, int alerts, int myTickets, int myAnswered) {

    public static final int HIDDEN = -1;

    public static HubData none() {
        return new HubData(HIDDEN, HIDDEN, HIDDEN, HIDDEN, HIDDEN, HIDDEN, HIDDEN);
    }

    /** Everything that needs a staff decision. */
    public int pendingTotal() {
        return Math.max(0, tickets) + Math.max(0, applications) + Math.max(0, appeals) + Math.max(0, updates) + Math.max(0, alerts);
    }

    public boolean anyStaffNumber() {
        return tickets >= 0 || applications >= 0 || appeals >= 0 || updates >= 0 || alerts >= 0;
    }

    /** Reads the numbers from the same stores the panel pages read, for what {@code access} may see. */
    public static HubData load(Access access, Actor actor) {
        int tickets = HIDDEN;
        int mine = HIDDEN;
        int answered = HIDDEN;
        Path dir = Svc.dataDir();
        if (dir != null) {
            boolean staff = access.can(Perm.TICKETS);
            List<TicketDetail> all = (staff || actor.isPlayer()) ? StaffPage.tickets(dir) : List.of();
            if (staff) {
                tickets = countNeedingStaff(all);
            }
            if (actor.isPlayer()) {
                int own = 0;
                int ans = 0;
                for (TicketDetail t : all) {
                    if (TicketLogic.ownedBy(t, actor.name(), actor.uuid()) && !TicketLogic.closed(t.status())) {
                        own++;
                        if (t.status().equalsIgnoreCase("waiting_player")) {
                            ans++;
                        }
                    }
                }
                mine = own;
                answered = ans;
            }
        }
        return new HubData(tickets, applications(access), appeals(access), updates(access), alerts(access), mine, answered);
    }

    static int countNeedingStaff(List<TicketDetail> all) {
        int n = 0;
        for (TicketDetail t : all) {
            if (TicketLogic.needsStaff(t.status())) {
                n++;
            }
        }
        return n;
    }

    private static int applications(Access access) {
        if (!access.can(Perm.APPLICATIONS_READ)) {
            return HIDDEN;
        }
        ApplicationStore store = WhitelistApplyModule.currentStore();
        return store == null || !Svc.serving(WhitelistApplyModule.ID) ? HIDDEN : store.pendingCount();
    }

    private static int appeals(Access access) {
        if (!access.can(Perm.APPEALS_READ)) {
            return HIDDEN;
        }
        AppealStore store = AppealsModule.currentStore();
        return store == null || !Svc.serving(AppealsModule.ID) ? HIDDEN : store.openCount();
    }

    private static int updates(Access access) {
        if (!access.can(Perm.UPDATES_READ)) {
            return HIDDEN;
        }
        UpdateService service = UpdateService.current();
        if (service == null) {
            return HIDDEN;
        }
        UpdateModels.Discovery d = service.discovery();
        if (d == null) {
            return 0;
        }
        int n = 0;
        for (UpdateModels.Row row : d.rows()) {
            if (row.status() == UpdateModels.Status.UPDATE && !row.denied()) {
                n++;
            }
        }
        return n;
    }

    private static int alerts(Access access) {
        if (!access.can(Perm.SETTINGS_READ)) {
            return HIDDEN;
        }
        int n = PanelBridge.alertCount();
        return n < 0 ? HIDDEN : n;
    }
}
