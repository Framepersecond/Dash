package dash.cmd;

import dash.cmd.Ui.Level;
import dash.cmd.Ui.Role;
import dash.community.ApplicationStore;
import dash.community.ApplicationStore.Application;
import dash.community.WhitelistApplyModule;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * {@code /dash whitelist}: the waiting whitelist applications of the Community pages, with approve and deny. The decision
 * runs through the module's own decision code (whitelist change, guardrails, audit entry, staff note), only the buttons are
 * different.
 */
public final class WhitelistCmd implements Sub {
    static final int PAGE_SIZE = 4;

    @Override
    public String name() {
        return "whitelist";
    }

    @Override
    public List<String> aliases() {
        return List.of("applications");
    }

    @Override
    public boolean visible(Ctx c) {
        return c.access.can(Perm.APPLICATIONS_READ) && Svc.serving(WhitelistApplyModule.ID);
    }

    @Override
    public String describe(Ctx c) {
        return c.t("Whitelist applications: approve or deny");
    }

    @Override
    public String usage() {
        return "whitelist [pending|approve <name>|deny <name> <reason>]";
    }

    static List<Application> pending() {
        ApplicationStore store = WhitelistApplyModule.currentStore();
        List<Application> out = new ArrayList<>();
        if (store != null) {
            for (Application a : store.all()) {
                if (a.status() == ApplicationStore.Status.PENDING) {
                    out.add(a);
                }
            }
            out.sort((x, y) -> Long.compare(x.createdAt(), y.createdAt()));
        }
        return out;
    }

    /** The pending application of a name (or id); null when none. */
    static Application find(String nameOrId) {
        for (Application a : pending()) {
            if (a.name().equalsIgnoreCase(nameOrId) || a.id().equalsIgnoreCase(nameOrId)) {
                return a;
            }
        }
        return null;
    }

    @Override
    public void run(Ctx c, Args args, Out out) {
        String sub = args.at(0).toLowerCase(Locale.ROOT);
        switch (sub) {
            case "", "pending" -> list(c, out, 1);
            case "approve", "accept", "allow" -> decide(c, out, args.at(1), true, "");
            case "deny", "reject" -> decide(c, out, args.at(1), false, args.from(2));
            default -> {
                if (sub.chars().allMatch(Character::isDigit)) {
                    list(c, out, Pager.parsePage(sub));
                } else {
                    out.add(c.ui.note(Level.ERROR, c.t("Unknown whitelist command. Usage: /dash {0}", usage())));
                }
            }
        }
    }

    private void list(Ctx c, Out out, int page) {
        List<Application> all = pending();
        Pager<Application> pager = new Pager<>(all, PAGE_SIZE, page);
        boolean write = c.access.can(Perm.APPLICATIONS_WRITE);
        out.add(c.ui.divider());
        out.add(c.ui.title(c.t("Whitelist applications")).text("  (" + pager.total() + ")", Palette.MUTED));
        if (all.isEmpty()) {
            out.add(c.ui.hint(c.t("Nothing is waiting.")));
        }
        long now = c.now();
        for (Application a : pager.slice()) {
            Line l = Line.empty().add(c.ui.bullet(Palette.WARN)).bold(a.name(), Palette.TEXT);
            if ("verified".equals(a.mojang())) {
                l.text("  ", -1).text(c.t("verified"), Palette.OK);
            } else if ("unverified".equals(a.mojang())) {
                l.text("  ", -1).text(c.t("not verified"), Palette.WARN);
            }
            l.text("  \u00B7  ", Palette.FAINT).text(c.ago(a.createdAt()), Palette.FAINT);
            out.add(l);
            Line detail = Line.empty().text("    ", -1);
            if (!a.discord().isBlank()) {
                detail.text("Discord " + Fmt.clip(a.discord(), 32), Palette.MUTED).text("  \u00B7  ", Palette.FAINT);
            }
            detail.text(c.t("{0} answers", a.answers().size()), Palette.MUTED);
            out.add(detail);
            if (write) {
                out.add(Ui.buttons(
                        c.ui.button(c.t("Approve"), Role.SUCCESS, "/dash whitelist approve " + a.name(), c.t("Approve {0}", a.name()),
                                c.t("Adds {0} to the whitelist and tells the player.", a.name())),
                        c.ui.suggest(c.t("Deny"), Role.DANGER, "/dash whitelist deny " + a.name() + " ", c.t("Deny {0}", a.name()),
                                c.t("Type the reason after the name. The player can read it on the status page."))));
            }
        }
        Line footer = c.ui.pager(pager, "/dash whitelist");
        if (!footer.isEmpty()) {
            out.add(footer);
        }
        String panel = c.panelUrl();
        Line end = Line.empty().text("  ", -1).add(c.ui.button("\u2039 " + c.t("Hub"), Role.NEUTRAL, "/dash", c.t("Back"), null));
        if (!panel.isBlank()) {
            end.text(" ", -1).add(c.ui.link(c.t("Panel"), Role.NEUTRAL, panel + "/whitelist-applications", c.t("Open in the panel"),
                    c.t("Shows the answers of the applicants in full.")));
        }
        out.add(end);
    }

    private void decide(Ctx c, Out out, String who, boolean approve, String reason) {
        if (!c.access.can(Perm.APPLICATIONS_WRITE)) {
            out.add(c.ui.note(Level.ERROR, c.t("You are not allowed to decide applications.")));
            return;
        }
        if (who.isBlank()) {
            out.add(c.ui.note(Level.ERROR, c.t("Which applicant? /dash whitelist {0} <name>", approve ? "approve" : "deny")));
            return;
        }
        Application a = find(who);
        if (a == null) {
            out.add(c.ui.note(Level.ERROR, c.t("No waiting application from {0}.", who)));
            return;
        }
        if (!approve && reason.isBlank()) {
            out.add(c.ui.note(Level.ERROR, c.t("Write a reason for the rejection: /dash whitelist deny {0} <reason>", a.name())));
            return;
        }
        if (!c.allowChange()) {
            out.add(c.ui.note(Level.WARN, c.t("Slow down a little and try again in a minute.")));
            return;
        }
        WhitelistApplyModule.Verdict v = WhitelistApplyModule.decideNow(a.id(), approve, reason, c.access.actorName(), "ingame");
        String said = !v.ok() ? c.t(v.message()) : approve ? c.t("{0} is now on the whitelist.", a.name()) : c.t("The application of {0} was rejected.", a.name());
        out.add(c.ui.note(v.ok() ? Level.OK : Level.ERROR, said));
        if (v.ok() && !pending().isEmpty()) {
            out.add(Ui.buttons(c.ui.button(c.t("Next"), Role.PRIMARY, "/dash whitelist", c.t("Whitelist applications"), c.t("Shows the applications that are still waiting."))));
        }
    }

    @Override
    public List<String> complete(Ctx c, Args args) {
        if (args.size() <= 1) {
            return c.access.can(Perm.APPLICATIONS_WRITE) ? List.of("pending", "approve", "deny") : List.of("pending");
        }
        String sub = args.at(0).toLowerCase(Locale.ROOT);
        if (args.size() == 2 && (List.of("approve", "accept", "allow", "deny", "reject").contains(sub)) && c.access.can(Perm.APPLICATIONS_WRITE)) {
            List<String> names = new ArrayList<>();
            for (Application a : pending()) {
                names.add(a.name());
            }
            return names;
        }
        return List.of();
    }
}
