package dash.cmd;

import dash.cmd.Ui.Role;
import dash.securitycheck.SecurityCheck;
import dash.securitycheck.SecurityCheckModule;

import java.util.ArrayList;
import java.util.List;

/** {@code /dash security}: the traffic lights of the panel's Security check page; problems first, fixes link into the panel. */
public final class SecurityCmd implements Sub {
    static final int MAX_ITEMS = 8;

    @Override
    public String name() {
        return "security";
    }

    @Override
    public boolean visible(Ctx c) {
        return c.access.can(Perm.SECURITY) && Svc.module(SecurityCheckModule.ID, SecurityCheckModule.class).isPresent();
    }

    @Override
    public String describe(Ctx c) {
        return c.t("The security check of the panel");
    }

    @Override
    public String usage() {
        return "security [all]";
    }

    @Override
    public Line hubButton(Ctx c) {
        return c.ui.button(c.t("Security"), Role.SECONDARY, "/dash security", c.t("Security check"), c.t("The traffic lights of the panel's security page."));
    }

    @Override
    public void run(Ctx c, Args args, Out out) {
        SecurityCheckModule module = Svc.module(SecurityCheckModule.ID, SecurityCheckModule.class).orElse(null);
        List<SecurityCheck.Item> items = module == null ? List.of() : module.currentChecks();
        boolean all = args.at(0).equalsIgnoreCase("all");
        int[] counts = SecurityCheck.counts(items);
        out.add(c.ui.divider());
        Line title = c.ui.title(c.t("Security check"));
        int bad = counts[SecurityCheck.Status.BAD.ordinal()];
        int warn = counts[SecurityCheck.Status.WARN.ordinal()];
        title.text("  ", -1).text(c.t("{0} to fix", bad), bad > 0 ? Palette.ERR : Palette.FAINT)
                .text("  ·  ", Palette.FAINT).text(c.t("{0} to review", warn), warn > 0 ? Palette.WARN : Palette.FAINT)
                .text("  ·  ", Palette.FAINT).text(c.t("{0} fine", counts[SecurityCheck.Status.OK.ordinal()]), Palette.OK);
        out.add(title);
        List<SecurityCheck.Item> shown = new ArrayList<>(order(items));
        int hidden = 0;
        if (!all) {
            List<SecurityCheck.Item> problems = new ArrayList<>();
            for (SecurityCheck.Item i : shown) {
                if (i.status() == SecurityCheck.Status.BAD || i.status() == SecurityCheck.Status.WARN) {
                    problems.add(i);
                }
            }
            hidden = shown.size() - problems.size();
            shown = problems;
        }
        if (shown.isEmpty()) {
            out.add(c.ui.note(Ui.Level.OK, c.t("Everything the check looks at is fine.")));
        }
        String panel = c.panelUrl();
        int n = 0;
        for (SecurityCheck.Item i : shown) {
            if (n++ >= MAX_ITEMS) {
                out.add(c.ui.hint(c.t("{0} more in the panel.", shown.size() - MAX_ITEMS)));
                break;
            }
            Line l = Line.empty().add(c.ui.bullet(color(i.status())));
            l.add(Line.empty().interactive(c.t(i.title()), Palette.TEXT, false, false,
                    Ui.hover(c.t(i.title()), c.t(i.explanation()), null), null));
            if (!i.fixHref().isBlank() && i.fixHref().startsWith("/") && !panel.isBlank()) {
                l.text("  ", -1).add(c.ui.link(i.fixLabel().isBlank() ? c.t("Fix") : c.t(i.fixLabel()), Role.PRIMARY, panel + i.fixHref(),
                        c.t(i.title()), c.t("Opens the page of the panel that fixes this.")));
            }
            out.add(l);
        }
        Line end = Line.empty().text("  ", -1);
        if (!all && hidden > 0) {
            end.add(c.ui.button(c.t("Show all"), Role.NEUTRAL, "/dash security all", c.t("All checks"), c.t("{0} more checks are fine or only informational.", hidden)));
            end.text(" ", -1);
        }
        end.add(c.ui.button("\u2039 " + c.t("Hub"), Role.NEUTRAL, "/dash", c.t("Back"), null));
        out.add(end);
    }

    /** Worst first (BAD, WARN, INFO, OK), the page's order inside a group. */
    static List<SecurityCheck.Item> order(List<SecurityCheck.Item> items) {
        List<SecurityCheck.Item> out = new ArrayList<>(items);
        out.sort((a, b) -> Integer.compare(rank(a.status()), rank(b.status())));
        return out;
    }

    private static int rank(SecurityCheck.Status s) {
        return switch (s) {
            case BAD -> 0;
            case WARN -> 1;
            case INFO -> 2;
            default -> 3;
        };
    }

    private static int color(SecurityCheck.Status s) {
        return switch (s) {
            case BAD -> Palette.ERR;
            case WARN -> Palette.WARN;
            case OK -> Palette.OK;
            default -> Palette.MUTED;
        };
    }

    @Override
    public List<String> complete(Ctx c, Args args) {
        return args.size() <= 1 ? List.of("all") : List.of();
    }
}
