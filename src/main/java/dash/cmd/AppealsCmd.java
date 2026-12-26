package dash.cmd;

import dash.cmd.Ui.Level;
import dash.cmd.Ui.Role;
import dash.community.AppealStore;
import dash.community.AppealStore.Appeal;
import dash.community.AppealsModule;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * {@code /dash appeals}: open ban appeals with accept (unban) and deny. Decisions use the module's own code: ban list change,
 * guardrails, audit entry, staff note and the cooldown after a rejection.
 */
public final class AppealsCmd implements Sub {
    static final int PAGE_SIZE = 4;

    @Override
    public String name() {
        return "appeals";
    }

    @Override
    public boolean visible(Ctx c) {
        return c.access.can(Perm.APPEALS_READ) && Svc.serving("ban-appeals");
    }

    @Override
    public String describe(Ctx c) {
        return c.t("Ban appeals: accept or deny");
    }

    @Override
    public String usage() {
        return "appeals [pending|accept <name>|deny <name> <reason>]";
    }

    static List<Appeal> open() {
        AppealStore store = AppealsModule.currentStore();
        List<Appeal> out = new ArrayList<>();
        if (store != null) {
            for (Appeal a : store.all()) {
                if (a.status() == AppealStore.Status.OPEN) {
                    out.add(a);
                }
            }
            out.sort((x, y) -> Long.compare(x.createdAt(), y.createdAt()));
        }
        return out;
    }

    static Appeal find(String nameOrId) {
        for (Appeal a : open()) {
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
            case "", "pending", "open" -> list(c, out, 1);
            case "accept", "approve", "unban" -> decide(c, out, args.at(1), true, "");
            case "deny", "reject" -> decide(c, out, args.at(1), false, args.from(2));
            default -> {
                if (sub.chars().allMatch(Character::isDigit)) {
                    list(c, out, Pager.parsePage(sub));
                } else {
                    out.add(c.ui.note(Level.ERROR, c.t("Unknown appeals command. Usage: /dash {0}", usage())));
                }
            }
        }
    }

    private void list(Ctx c, Out out, int page) {
        List<Appeal> all = open();
        Pager<Appeal> pager = new Pager<>(all, PAGE_SIZE, page);
        boolean write = c.access.can(Perm.APPEALS_WRITE);
        out.add(c.ui.divider());
        out.add(c.ui.title(c.t("Ban appeals")).text("  (" + pager.total() + ")", Palette.MUTED));
        if (all.isEmpty()) {
            out.add(c.ui.hint(c.t("Nothing is waiting.")));
        }
        long now = c.now();
        for (Appeal a : pager.slice()) {
            out.add(Line.empty().add(c.ui.bullet(Palette.WARN)).bold(a.name(), Palette.TEXT).text("  \u00B7  ", Palette.FAINT)
                    .text(c.ago(a.createdAt()), Palette.FAINT));
            if (!a.banReason().isBlank()) {
                out.add(Line.empty().text("    ", -1).text(c.t("Banned for") + ": ", Palette.MUTED).text(Fmt.clip(a.banReason(), 60), Palette.TEXT));
            }
            if (!a.whyUnban().isBlank()) {
                out.add(Line.empty().text("    ", -1).text(c.t("Says") + ": ", Palette.MUTED).text(Fmt.clip(a.whyUnban(), 110), Palette.TEXT));
            }
            if (write) {
                out.add(Ui.buttons(
                        c.ui.button(c.t("Unban"), Role.SUCCESS, "/dash appeals accept " + a.name(), c.t("Accept the appeal of {0}", a.name()),
                                c.t("Removes the ban of {0}.", a.name())),
                        c.ui.suggest(c.t("Deny"), Role.DANGER, "/dash appeals deny " + a.name() + " ", c.t("Deny the appeal of {0}", a.name()),
                                c.t("Type the reason after the name. The player can read it on the status page."))));
            }
        }
        Line footer = c.ui.pager(pager, "/dash appeals");
        if (!footer.isEmpty()) {
            out.add(footer);
        }
        String panel = c.panelUrl();
        Line end = Line.empty().text("  ", -1).add(c.ui.button("\u2039 " + c.t("Hub"), Role.NEUTRAL, "/dash", c.t("Back"), null));
        if (!panel.isBlank()) {
            end.text(" ", -1).add(c.ui.link(c.t("Panel"), Role.NEUTRAL, panel + "/ban-appeals", c.t("Open in the panel"),
                    c.t("Shows the appeals with the full text and the evidence.")));
        }
        out.add(end);
    }

    private void decide(Ctx c, Out out, String who, boolean accept, String reason) {
        if (!c.access.can(Perm.APPEALS_WRITE)) {
            out.add(c.ui.note(Level.ERROR, c.t("You are not allowed to decide appeals.")));
            return;
        }
        if (who.isBlank()) {
            out.add(c.ui.note(Level.ERROR, c.t("Which player? /dash appeals {0} <name>", accept ? "accept" : "deny")));
            return;
        }
        Appeal a = find(who);
        if (a == null) {
            out.add(c.ui.note(Level.ERROR, c.t("No open appeal from {0}.", who)));
            return;
        }
        if (!accept && reason.isBlank()) {
            out.add(c.ui.note(Level.ERROR, c.t("Write a reason for the rejection: /dash appeals deny {0} <reason>", a.name())));
            return;
        }
        if (!c.allowChange()) {
            out.add(c.ui.note(Level.WARN, c.t("Slow down a little and try again in a minute.")));
            return;
        }
        AppealsModule.Verdict v = AppealsModule.decideNow(a.id(), accept, reason, c.access.actorName(), "ingame");
        String said = !v.ok() ? c.t(v.message()) : accept ? c.t("{0} was unbanned.", a.name()) : c.t("The appeal of {0} was rejected.", a.name());
        out.add(c.ui.note(v.ok() ? Level.OK : Level.ERROR, said));
        if (v.ok() && !open().isEmpty()) {
            out.add(Ui.buttons(c.ui.button(c.t("Next"), Role.PRIMARY, "/dash appeals", c.t("Ban appeals"), c.t("Shows the appeals that are still waiting."))));
        }
    }

    @Override
    public List<String> complete(Ctx c, Args args) {
        boolean write = c.access.can(Perm.APPEALS_WRITE);
        if (args.size() <= 1) {
            return write ? List.of("pending", "accept", "deny") : List.of("pending");
        }
        String sub = args.at(0).toLowerCase(Locale.ROOT);
        if (args.size() == 2 && write && (List.of("accept", "approve", "unban", "deny", "reject").contains(sub))) {
            List<String> names = new ArrayList<>();
            for (Appeal a : open()) {
                names.add(a.name());
            }
            return names;
        }
        return List.of();
    }
}
