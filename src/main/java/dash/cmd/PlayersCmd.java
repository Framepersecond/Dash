package dash.cmd;

import dash.cmd.Ui.Level;
import dash.cmd.Ui.Role;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

/**
 * {@code /dash players} (who is online) and {@code /dash player <name>} (the info card). The card shows what the panel's
 * player page shows; the buttons depend on the sender's rights: profile and inventory pages of the panel, tickets about the
 * player, kick.
 */
public final class PlayersCmd implements Sub {
    static final int PAGE_SIZE = 8;

    @Override
    public String name() {
        return "players";
    }

    @Override
    public List<String> aliases() {
        return List.of("player");
    }

    @Override
    public boolean visible(Ctx c) {
        return c.access.can(Perm.PLAYERS_READ);
    }

    @Override
    public String describe(Ctx c) {
        return c.t("Who is online, and a card for one player");
    }

    @Override
    public String usage() {
        return "players [page] | player <name>";
    }

    @Override
    public Line hubButton(Ctx c) {
        return c.ui.button(c.t("Players"), Role.SECONDARY, "/dash players", c.t("Online players"), c.t("Who is online, with ping and world."));
    }

    @Override
    public void run(Ctx c, Args args, Out out) {
        // "/dash player Name" arrives here too (alias): the word is gone, so it is told apart by the sub command in Ctx
        String first = args.at(0);
        if (first.isBlank() || first.chars().allMatch(Character::isDigit)) {
            list(c, out, Pager.parsePage(first));
        } else {
            card(c, out, first);
        }
    }

    private void list(Ctx c, Out out, int page) {
        List<CmdPlatform.OnlinePlayer> all = new ArrayList<>(c.platform.onlinePlayers());
        all.sort((a, b) -> a.name().compareToIgnoreCase(b.name()));
        Pager<CmdPlatform.OnlinePlayer> pager = new Pager<>(all, PAGE_SIZE, page);
        out.add(c.ui.divider());
        out.add(c.ui.title(c.t("Online players")).text("  " + c.platform.online() + "/" + c.platform.maxPlayers(), Palette.MUTED));
        if (all.isEmpty()) {
            out.add(c.ui.hint(c.t("Nobody is online.")));
        }
        for (CmdPlatform.OnlinePlayer p : pager.slice()) {
            Line l = Line.empty().add(c.ui.bullet(pingColor(p.ping())));
            l.add(c.ui.clickable(p.name(), Palette.TEXT, "/dash player " + p.name(), p.name(), c.t("Open the player card.")));
            l.text("  " + p.ping() + " ms", pingColor(p.ping()));
            l.text("  \u00B7  ", Palette.FAINT).text(p.world(), Palette.MUTED);
            l.text("  \u00B7  ", Palette.FAINT).text(p.gameMode(), Palette.MUTED);
            out.add(l);
        }
        Line footer = c.ui.pager(pager, "/dash players");
        if (!footer.isEmpty()) {
            out.add(footer);
        }
        out.add(c.ui.back("/dash", c.t("Hub")));
    }

    private void card(Ctx c, Out out, String name) {
        Optional<CmdPlatform.PlayerCard> found = c.platform.playerCard(name);
        if (found.isEmpty()) {
            out.add(c.ui.note(Level.ERROR, c.t("No player named {0} is known on this server.", name)));
            return;
        }
        CmdPlatform.PlayerCard p = found.get();
        long now = c.now();
        out.add(c.ui.divider());
        Line title = c.ui.title(p.name());
        title.text("  ", -1).text(p.online() ? "\u25CF " + c.t("online") : "\u25CF " + c.t("offline"), p.online() ? Palette.OK : Palette.FAINT);
        out.add(title);
        if (p.online()) {
            out.add(c.ui.kv(c.t("Ping"), p.ping() + " ms", pingColor(p.ping())));
            out.add(c.ui.kv(c.t("World"), p.world() + (p.position().isBlank() ? "" : "  " + p.position()), Palette.TEXT));
            out.add(c.ui.kv(c.t("Game mode"), p.gameMode(), Palette.TEXT));
            out.add(c.ui.kv(c.t("Health"), Fmt.oneDecimal(p.health()) + " / 20   " + c.t("Food") + " " + p.food() + "   " + c.t("Level") + " " + p.level(), Palette.TEXT));
        } else if (p.lastSeen() > 0) {
            out.add(c.ui.kv(c.t("Last seen"), c.ago(p.lastSeen()), Palette.TEXT));
        }
        if (p.playtimeMillis() > 0) {
            out.add(c.ui.kv(c.t("Playtime"), Fmt.duration(p.playtimeMillis()), Palette.TEXT));
        }
        if (p.firstJoin() > 0) {
            out.add(c.ui.kv(c.t("First joined"), c.ago(p.firstJoin()), Palette.MUTED));
        }
        Line actions = Line.empty().text("  ", -1);
        String panel = c.panelUrl();
        String enc = java.net.URLEncoder.encode(p.name(), java.nio.charset.StandardCharsets.UTF_8);
        if (!panel.isBlank()) {
            actions.add(c.ui.link(c.t("Profile"), Role.PRIMARY, panel + "/players/" + enc + "/profile", c.t("Open in the panel"),
                    c.t("The full player page: history, inventory and more.")));
            actions.text(" ", -1).add(c.ui.link(c.t("Inventory"), Role.SECONDARY, panel + "/players/" + enc + "/inventory", c.t("Open in the panel"),
                    c.t("Opens the inventory page of {0} in the panel.", p.name())));
        }
        if (c.access.can(Perm.TICKETS)) {
            actions.text(" ", -1).add(c.ui.button(c.t("Tickets"), Role.SECONDARY, "/dash tickets player " + p.name(), c.t("Tickets about {0}", p.name()),
                    c.t("Reports and tickets that name this player.")));
        }
        if (p.online() && c.access.can(Perm.PLAYERS_KICK)) {
            actions.text(" ", -1).add(c.ui.suggest(c.t("Kick"), Role.DANGER, "/dash kick " + p.name() + " ", c.t("Kick {0}", p.name()),
                    c.t("Type a reason after the name. The player can join again.")));
        }
        out.add(actions);
        out.add(c.ui.back("/dash players", c.t("Players")));
    }

    static int pingColor(int ping) {
        return ping < 0 ? Palette.MUTED : ping <= 100 ? Palette.OK : ping <= 250 ? Palette.WARN : Palette.ERR;
    }

    @Override
    public List<String> complete(Ctx c, Args args) {
        List<String> names = new ArrayList<>();
        for (CmdPlatform.OnlinePlayer p : c.platform.onlinePlayers()) {
            names.add(p.name());
        }
        return args.size() <= 1 ? names : List.of();
    }

    /** {@code /dash kick <name> [reason]}: the panel's kick action, from the game. */
    public static final class Kick implements Sub {
        @Override
        public String name() {
            return "kick";
        }

        @Override
        public boolean visible(Ctx c) {
            return c.access.can(Perm.PLAYERS_KICK);
        }

        @Override
        public String describe(Ctx c) {
            return c.t("Kick an online player");
        }

        @Override
        public String usage() {
            return "kick <name> [reason]";
        }

        @Override
        public void run(Ctx c, Args args, Out out) {
            String target = args.at(0);
            if (target.isBlank()) {
                out.add(c.ui.note(Level.ERROR, c.t("Which player? /dash kick <name> [reason]")));
                return;
            }
            if (!c.allowChange()) {
                out.add(c.ui.note(Level.WARN, c.t("Slow down a little and try again in a minute.")));
                return;
            }
            if (target.equalsIgnoreCase(c.actor.name())) {
                out.add(c.ui.note(Level.ERROR, c.t("You cannot kick yourself.")));
                return;
            }
            String reason = Fmt.clip(args.from(1).isBlank() ? "Kicked by staff" : args.from(1), 120);
            boolean done = c.platform.kick(target, reason);
            if (!done) {
                out.add(c.ui.note(Level.ERROR, c.t("{0} is not online.", target)));
                return;
            }
            c.access.audit("KICK", "Target: " + target + " reason=" + reason);
            out.add(c.ui.note(Level.OK, c.t("{0} was kicked.", target)));
        }

        @Override
        public List<String> complete(Ctx c, Args args) {
            List<String> names = new ArrayList<>();
            if (args.size() <= 1) {
                for (CmdPlatform.OnlinePlayer p : c.platform.onlinePlayers()) {
                    if (!p.name().equalsIgnoreCase(c.actor.name())) {
                        names.add(p.name());
                    }
                }
            }
            return names;
        }
    }
}
