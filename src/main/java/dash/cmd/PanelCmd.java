package dash.cmd;

import dash.cmd.Ui.Role;

import java.util.List;

/**
 * {@code /dash panel}: where the web panel is, and what the sender's account is. For an operator without a panel account it
 * points at {@code /dash register} (the existing bootstrap and invite flow, unchanged); other players are told that an admin
 * creates their account.
 */
public final class PanelCmd implements Sub {

    @Override
    public String name() {
        return "panel";
    }

    @Override
    public List<String> aliases() {
        return List.of("account", "login");
    }

    @Override
    public boolean visible(Ctx c) {
        return true;
    }

    @Override
    public String describe(Ctx c) {
        return c.t("The web panel and your account");
    }

    @Override
    public String usage() {
        return "panel";
    }

    @Override
    public void run(Ctx c, Args args, Out out) {
        out.add(c.ui.divider());
        out.add(c.ui.title(c.t("Panel & account")));
        String url = c.panelUrl();
        if (c.actor.console()) {
            out.add(c.ui.kv(c.t("Panel"), url.isBlank() ? c.t("not running") : url, Palette.TEXT));
            return;
        }
        if (url.isBlank() || !c.access.panelRunning()) {
            out.add(c.ui.note(Ui.Level.WARN, c.t("The web panel is not running on this server.")));
            return;
        }
        Line open = Line.empty().text("  ", -1).add(c.ui.link(c.t("Open the panel"), Role.PRIMARY, url, c.t("Web panel"), url));
        out.add(open);
        if (c.access.linked()) {
            String role = c.access.role().isBlank() ? "" : "  (" + c.access.role().toLowerCase(java.util.Locale.ROOT).replace('_', ' ') + ")";
            out.add(c.ui.kv(c.t("Your account"), c.access.panelUser() + role, Palette.OK));
            out.add(c.ui.hint(c.t("Sign in with your panel name and password. The commands you see in /dash follow the rights of this account.")));
        } else if (c.actor.op()) {
            out.add(c.ui.kv(c.t("Your account"), c.t("none yet"), Palette.WARN));
            out.add(Ui.buttons(c.ui.button(c.t("Create my account"), Role.SUCCESS, "/dash register", c.t("Create a panel account"),
                    c.t("Gives you a one-time link to choose your name and password."))));
        } else {
            out.add(c.ui.kv(c.t("Your account"), c.t("none"), Palette.MUTED));
            out.add(c.ui.hint(c.t("An admin creates panel accounts. Ask the team if you need one; you do not need an account to report a player.")));
        }
        out.add(c.ui.back("/dash", c.t("Hub")));
    }
}
