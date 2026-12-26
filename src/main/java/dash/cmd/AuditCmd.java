package dash.cmd;

import dash.cmd.Ui.Role;

import java.util.List;
import java.util.Locale;

/** {@code /dash audit [page]}: the newest entries of the panel's audit log. Reading is the panel's audit right. */
public final class AuditCmd implements Sub {
    static final int PAGE_SIZE = 6;
    static final int FETCH = 60;

    @Override
    public String name() {
        return "audit";
    }

    @Override
    public boolean visible(Ctx c) {
        return c.access.can(Perm.AUDIT_READ);
    }

    @Override
    public String describe(Ctx c) {
        return c.t("The newest audit log entries");
    }

    @Override
    public String usage() {
        return "audit [page]";
    }

    @Override
    public Line hubButton(Ctx c) {
        return c.ui.button(c.t("Audit"), Role.SECONDARY, "/dash audit", c.t("Audit log"), c.t("Who did what, newest first."));
    }

    @Override
    public void run(Ctx c, Args args, Out out) {
        List<CmdPlatform.AuditRow> rows = c.platform.recentAudit(FETCH);
        Pager<CmdPlatform.AuditRow> pager = new Pager<>(rows, PAGE_SIZE, Pager.parsePage(args.at(0)));
        out.add(c.ui.divider());
        out.add(c.ui.title(c.t("Audit log")).text("  " + c.t("newest first"), Palette.FAINT));
        if (rows.isEmpty()) {
            out.add(c.ui.hint(c.t("No entries yet.")));
        }
        long now = c.now();
        for (CmdPlatform.AuditRow r : pager.slice()) {
            Line detail = Line.empty().interactive(Fmt.clip(r.details(), 52), Palette.MUTED, false, false,
                    Ui.hover(r.action(), Fmt.clip(r.details(), 400), r.ip().isBlank() ? null : r.ip()), null);
            Line l = Line.empty().text(c.ago(r.timestamp()) + "  ", Palette.FAINT)
                    .text(r.user().isBlank() ? "-" : r.user(), Palette.ACCENT_SOFT).text("  ", -1)
                    .bold(r.action().toLowerCase(Locale.ROOT), actionColor(r.action())).text("  ", -1);
            out.add(l.add(detail));
        }
        Line footer = c.ui.pager(pager, "/dash audit");
        if (!footer.isEmpty()) {
            out.add(footer);
        }
        out.add(c.ui.back("/dash", c.t("Hub")));
    }

    /** Warm colours for changes that remove or block something, calm ones for the rest. */
    public static int actionColor(String action) {
        String a = action == null ? "" : action.toUpperCase(Locale.ROOT);
        if (a.contains("DENIED") || a.contains("BLOCKED") || a.contains("FAILED") || a.contains("REFUSED")) {
            return Palette.ERR;
        }
        if (a.contains("KICK") || a.contains("BAN") || a.contains("DELETE") || a.contains("REJECT") || a.contains("RESTART") || a.contains("STOP")) {
            return Palette.WARN;
        }
        return Palette.TEXT;
    }

    @Override
    public List<String> complete(Ctx c, Args args) {
        return List.of();
    }
}
