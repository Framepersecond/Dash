package dash.cmd;

import dash.cmd.Ui.Role;

import java.util.List;

/** {@code /dash status}: the numbers of the panel's dashboard in chat (TPS, MSPT, memory, uptime, players, last backup, updates). */
public final class StatusCmd implements Sub {

    @Override
    public String name() {
        return "status";
    }

    @Override
    public boolean visible(Ctx c) {
        return c.access.can(Perm.STATS);
    }

    @Override
    public String describe(Ctx c) {
        return c.t("Server health: TPS, memory, uptime, backup, updates");
    }

    @Override
    public String usage() {
        return "status";
    }

    @Override
    public Line hubButton(Ctx c) {
        return c.ui.button(c.t("Status"), Role.SECONDARY, "/dash status", c.t("Server status"), c.t("TPS, memory, uptime, last backup."));
    }

    @Override
    public void run(Ctx c, Args args, Out out) {
        CmdPlatform p = c.platform;
        out.add(c.ui.divider());
        out.add(c.ui.title(c.t("Server status")));
        double tps = p.tps();
        double mspt = p.mspt();
        Line speed = Line.empty().text("  TPS  ", Palette.MUTED);
        speed.text(Double.isNaN(tps) ? "?" : Fmt.oneDecimal(Math.min(20.0, tps)), Ui.tpsColor(tps));
        speed.text("     MSPT  ", Palette.MUTED).text(Double.isNaN(mspt) ? "?" : Fmt.oneDecimal(mspt) + " ms", msptColor(mspt));
        out.add(speed);
        long used = p.ramUsedBytes();
        long max = p.ramMaxBytes();
        double fraction = max <= 0 ? 0 : Math.min(1.0, (double) used / max);
        Line ram = Line.empty().text("  " + c.t("Memory") + "  ", Palette.MUTED);
        ram.text(Fmt.filled(fraction, 14), fraction > 0.9 ? Palette.ERR : fraction > 0.75 ? Palette.WARN : Palette.OK);
        ram.text(Fmt.empty(fraction, 14), Palette.FAINT);
        ram.text("  " + Fmt.bytes(used) + " / " + Fmt.bytes(max), Palette.TEXT);
        out.add(ram);
        out.add(c.ui.kv(c.t("Uptime"), Fmt.duration(p.uptimeMillis()), Palette.TEXT));
        Line players = c.ui.kv(c.t("Players"), p.online() + "/" + p.maxPlayers(), Palette.TEXT);
        if (c.access.can(Perm.PLAYERS_READ)) {
            players.text("  ", -1).add(c.ui.button(c.t("Players"), Role.NEUTRAL, "/dash players", c.t("Online players"), null));
        }
        out.add(players);
        if (c.access.can(Perm.BACKUPS_READ)) {
            List<CmdPlatform.Backup> backups = p.backups(1);
            Line backup;
            if (backups.isEmpty()) {
                backup = c.ui.kv(c.t("Last backup"), c.t("none yet"), Palette.WARN);
            } else {
                long age = c.now() - backups.get(0).timestamp();
                backup = c.ui.kv(c.t("Last backup"), c.ago(backups.get(0).timestamp()) + " (" + Fmt.bytes(backups.get(0).size()) + ")",
                        age > 3L * 24 * 3_600_000L ? Palette.WARN : Palette.TEXT);
            }
            backup.text("  ", -1).add(c.ui.button(c.t("Backups"), Role.NEUTRAL, "/dash backup", c.t("Backups"), null));
            out.add(backup);
        }
        HubData d = HubData.load(c.access, c.actor);
        if (d.updates() >= 0) {
            Line u = c.ui.kv(c.t(c.platform.worded("Plugin updates", "Mod updates")), d.updates() == 0 ? c.t("all up to date") : c.t("{0} pending", d.updates()),
                    d.updates() == 0 ? Palette.OK : Palette.WARN);
            if (d.updates() > 0) {
                u.text("  ", -1).add(c.ui.button(c.t("Show"), Role.PRIMARY, "/dash updates", c.t(c.platform.worded("Plugin updates", "Mod updates")), null));
            }
            out.add(u);
        }
        String panel = c.panelUrl();
        Line end = Line.empty().text("  ", -1).add(c.ui.button("\u2039 " + c.t("Hub"), Role.NEUTRAL, "/dash", c.t("Back"), null));
        if (!panel.isBlank()) {
            end.text(" ", -1).add(c.ui.link(c.t("Dashboard"), Role.NEUTRAL, panel + "/", c.t("Open in the panel"),
                    c.t("Graphs and history are in the panel.")));
        }
        out.add(end);
    }

    static int msptColor(double mspt) {
        if (Double.isNaN(mspt)) {
            return Palette.MUTED;
        }
        return mspt <= 40 ? Palette.OK : mspt <= 50 ? Palette.WARN : Palette.ERR;
    }
}
