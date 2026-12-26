package dash.cmd;

import dash.cmd.Ui.Role;

import java.util.List;

/**
 * The bare {@code /dash}: a small home screen. Everybody gets the "You" part (report, support, own tickets, panel); staff
 * additionally get what waits for them, with one-click buttons, and the server buttons of the commands they may use. What a
 * sender sees follows the panel role of the linked account, nothing else.
 */
public final class HubCmd {
    private HubCmd() {
    }

    /** Builds the hub for the sender. {@code subs} are the sub commands that offer a server button. */
    public static void render(Ctx c, HubData data, List<Sub> subs, Out out) {
        out.addAll(c.ui.header(c.platform, c.t("Hub")));
        out.add(c.ui.divider());
        boolean staff = c.access.staff();
        if (staff && data.anyStaffNumber()) {
            out.add(c.ui.section(c.t("Needs attention")));
            attention(c, data, out);
            out.add(c.ui.divider());
        }
        if (staff) {
            Line[] buttons = serverButtons(c, subs);
            if (buttons.length > 0) {
                out.add(c.ui.section(c.t("Server")));
                addRows(out, buttons, 4);
                out.add(c.ui.divider());
            }
        }
        out.add(c.ui.section(c.t("You")));
        addRows(out, youButtons(c, data), 3);
        if (!c.actor.console() && !c.access.linked() && c.actor.op()) {
            out.add(c.ui.hint(c.t("You are an operator, but have no panel account yet: /dash register")));
        }
        out.add(c.ui.divider());
    }

    private static void attention(Ctx c, HubData d, Out out) {
        rows(c, d, out, true);
        if (d.pendingTotal() == 0) {
            out.add(c.ui.hint(c.t("Nothing needs you right now.")));
        }
    }

    /** One row per category with a number; rows that count zero only when {@code withZero}. */
    static void rows(Ctx c, HubData d, Out out, boolean withZero) {
        row(c, out, withZero, d.tickets(), "{0} open ticket", "{0} open tickets", "/dash tickets open", c.t("Open"),
                c.t("Open tickets"), c.t("Tickets that wait for a staff answer."));
        row(c, out, withZero, d.applications(), "{0} whitelist application", "{0} whitelist applications", "/dash whitelist", c.t("Review"),
                c.t("Whitelist applications"), c.t("Approve or deny the players who asked to join."));
        row(c, out, withZero, d.appeals(), "{0} ban appeal", "{0} ban appeals", "/dash appeals", c.t("Review"),
                c.t("Ban appeals"), c.t("Accept or deny the players who asked for an unban."));
        row(c, out, withZero, d.updates(), c.platform.worded("{0} plugin update", "{0} mod update"), c.platform.worded("{0} plugin updates", "{0} mod updates"), "/dash updates", c.t("Show"),
                c.t(c.platform.worded("Plugin updates", "Mod updates")), c.t("The updates the last scan found."));
        row(c, out, withZero, d.alerts(), "{0} active alert", "{0} active alerts", "/dash security", c.t("Show"),
                c.t("Alerts"), c.t("Problems the Autopilot found in the server log."));
    }

    private static void row(Ctx c, Out out, boolean withZero, int n, String one, String many, String command, String button,
            String hoverTitle, String hoverBody) {
        if (n < 0 || (n == 0 && !withZero)) {
            return;
        }
        Line l = Line.empty().add(c.ui.bullet(n == 0 ? Palette.FAINT : Palette.WARN));
        l.add(c.ui.count(n, one, many, Palette.MUTED, Palette.TEXT));
        if (n > 0) {
            l.text("  ", -1).add(c.ui.button(button, Role.PRIMARY, command, hoverTitle, hoverBody));
        }
        out.add(l);
    }

    private static Line[] serverButtons(Ctx c, List<Sub> subs) {
        java.util.List<Line> buttons = new java.util.ArrayList<>();
        for (Sub s : subs) {
            if (s.visible(c)) {
                Line b = s.hubButton(c);
                if (b != null && !b.isEmpty()) {
                    buttons.add(b);
                }
            }
        }
        return buttons.toArray(new Line[0]);
    }

    private static Line[] youButtons(Ctx c, HubData d) {
        java.util.List<Line> buttons = new java.util.ArrayList<>();
        if (c.actor.isPlayer()) {
            buttons.add(c.ui.suggest(c.t("Report a player"), Role.PRIMARY, "/dash report ", c.t("Report a player"),
                    c.t("Opens a private report form in your browser. Your name is filled in for you.")));
            buttons.add(c.ui.button(c.t("Contact support"), Role.SECONDARY, "/dash ticket", c.t("Contact support"),
                    c.t("Opens a private form in your browser to ask the team something.")));
            String mine = d.myTickets() > 0 ? c.t("My tickets") + " (" + d.myTickets() + ")" : c.t("My tickets");
            String hover = d.myAnswered() > 0 ? c.t("{0} of your tickets have an answer.", d.myAnswered()) : c.t("Your tickets and their answers.");
            buttons.add(c.ui.button(mine, d.myAnswered() > 0 ? Role.SUCCESS : Role.SECONDARY, "/dash tickets mine", c.t("My tickets"), hover));
        }
        buttons.add(c.ui.button(c.t("Panel & account"), Role.NEUTRAL, "/dash panel", c.t("Panel & account"),
                c.t("The address of the web panel and how to get an account.")));
        return buttons.toArray(new Line[0]);
    }

    /** Puts {@code perRow} buttons on each line. */
    static void addRows(Out out, Line[] buttons, int perRow) {
        for (int i = 0; i < buttons.length; i += perRow) {
            Line[] row = new Line[Math.min(perRow, buttons.length - i)];
            System.arraycopy(buttons, i, row, 0, row.length);
            out.add(Ui.buttons(row));
        }
    }
}
