package dash.cmd;

import dash.cmd.Ui.Level;
import dash.cmd.Ui.Role;
import dash.web.StaffPage;
import dash.web.StaffPage.TicketDetail;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;

/**
 * {@code /dash tickets}: the staff inbox and "my tickets" in chat, on the same ticket store as the Staff page of the panel.
 * Staff ({@link Perm#TICKETS}) list, view, answer, close and re-status any ticket; every player sees and opens their own
 * tickets (the ones they filed in game) and their private status page.
 */
public final class TicketsCmd implements Sub {
    static final int PAGE_SIZE = 5;
    /** One status link per ticket and half hour: the link file is shared with the public form and must not be flooded. */
    private static final long LINK_REUSE_MILLIS = 30L * 60_000L;
    private static final Map<String, String[]> LINKS = new HashMap<>();

    @Override
    public String name() {
        return "tickets";
    }

    @Override
    public boolean visible(Ctx c) {
        return c.actor.isPlayer() || c.access.can(Perm.TICKETS);
    }

    @Override
    public String describe(Ctx c) {
        return c.access.can(Perm.TICKETS) ? c.t("Support tickets and player reports") : c.t("Your tickets and their answers");
    }

    @Override
    public String usage() {
        return "tickets [mine|open|all|view <n>|reply <n> <text>|close <n>|status <n> <status>|player <name>|link <n>]";
    }

    private static boolean staff(Ctx c) {
        return c.access.can(Perm.TICKETS);
    }

    @Override
    public void run(Ctx c, Args args, Out out) {
        Path dir = Svc.dataDir();
        if (dir == null) {
            out.add(c.ui.note(Level.ERROR, c.t("The panel is not running.")));
            return;
        }
        if (!ticketsOn()) {
            out.add(c.ui.note(Level.WARN, c.t("Tickets are switched off on this server.")));
            return;
        }
        String sub = args.at(0).toLowerCase(Locale.ROOT);
        switch (sub) {
            case "" -> list(c, out, dir, staff(c) ? "needs" : "mine", 1);
            case "mine" -> list(c, out, dir, "mine", Pager.parsePage(args.at(1)));
            case "open", "needs" -> staffList(c, out, dir, "needs", Pager.parsePage(args.at(1)));
            case "all", "closed", "waiting" -> staffList(c, out, dir, sub, Pager.parsePage(args.at(1)));
            case "view" -> view(c, out, dir, args.at(1));
            case "reply" -> reply(c, out, dir, args.at(1), args.from(2));
            case "close" -> setStatus(c, out, dir, args.at(1), "resolved");
            case "status" -> setStatus(c, out, dir, args.at(1), args.at(2).toLowerCase(Locale.ROOT));
            case "player" -> aboutPlayer(c, out, dir, args.at(1), Pager.parsePage(args.at(2)));
            case "link" -> link(c, out, dir, args.at(1));
            default -> {
                if (sub.chars().allMatch(Character::isDigit)) {
                    list(c, out, dir, staff(c) ? "needs" : "mine", Pager.parsePage(sub));
                } else {
                    out.add(c.ui.note(Level.ERROR, c.t("Unknown tickets command. Usage: /dash {0}", usage())));
                }
            }
        }
    }

    private static boolean ticketsOn() {
        dash.community.CommunityPlatform platform = dash.community.CommunityPlatform.Holder.current();
        return platform == null || platform.ticketsEnabled();
    }

    // ------------------------------------------------------------------ lists

    private void staffList(Ctx c, Out out, Path dir, String filter, int page) {
        if (!staff(c)) {
            out.add(c.ui.note(Level.ERROR, c.t("You may only see your own tickets: /dash tickets mine")));
            return;
        }
        list(c, out, dir, filter, page);
    }

    private void list(Ctx c, Out out, Path dir, String filter, int page) {
        List<TicketDetail> all = StaffPage.tickets(dir);
        List<TicketDetail> shown = new ArrayList<>();
        for (TicketDetail t : all) {
            boolean take = switch (filter) {
                case "mine" -> TicketLogic.ownedBy(t, c.actor.name(), c.actor.uuid());
                case "needs" -> TicketLogic.needsStaff(t.status());
                case "waiting" -> t.status().equalsIgnoreCase("waiting_player");
                case "closed" -> TicketLogic.closed(t.status());
                default -> true;
            };
            if (take) {
                shown.add(t);
            }
        }
        boolean mine = filter.equals("mine");
        String base = "/dash tickets " + (filter.equals("needs") ? "open" : filter);
        Pager<TicketDetail> pager = new Pager<>(shown, PAGE_SIZE, page);
        out.add(c.ui.divider());
        out.add(c.ui.title(mine ? c.t("My tickets") : c.t("Tickets")).text("  (" + pager.total() + ")", Palette.MUTED));
        if (!mine) {
            out.add(filterBar(c, filter));
        }
        if (shown.isEmpty()) {
            out.add(c.ui.hint(mine ? c.t("You have not filed a ticket yet.") : c.t("Nothing here. Everything is answered.")));
        }
        long now = c.now();
        for (TicketDetail t : pager.slice()) {
            out.add(row(c, t, now, mine));
            out.add(rowActions(c, t, mine));
        }
        Line footer = c.ui.pager(pager, base);
        if (!footer.isEmpty()) {
            out.add(footer);
        }
        if (mine) {
            out.add(Ui.buttons(
                    c.ui.suggest(c.t("Report a player"), Role.PRIMARY, "/dash report ", c.t("Report a player"), c.t("Opens a private report form in your browser.")),
                    c.ui.button(c.t("Contact support"), Role.SECONDARY, "/dash ticket", c.t("Contact support"), c.t("Opens a private ticket form in your browser."))));
        }
        out.add(c.ui.back("/dash", c.t("Hub")));
    }

    private Line filterBar(Ctx c, String filter) {
        Line bar = Line.of("  ", -1);
        String[][] tabs = { { "needs", c.t("Needs an answer"), "open" }, { "waiting", c.t("Waiting for player"), "waiting" },
                { "closed", c.t("Closed"), "closed" }, { "all", c.t("All"), "all" } };
        for (String[] tab : tabs) {
            boolean on = tab[0].equals(filter);
            bar.interactive(tab[1], on ? Palette.ACCENT : Palette.MUTED, on, false,
                    Ui.hover(tab[1], null, c.t("Click to run {0}", "/dash tickets " + tab[2])),
                    new Line.Click(Line.ClickKind.RUN, "/dash tickets " + tab[2]));
            bar.text("  ", -1);
        }
        return bar;
    }

    private Line row(Ctx c, TicketDetail t, long now, boolean mine) {
        String id = Fmt.shortId(t.id());
        Line l = Line.empty().add(c.ui.bullet(statusColor(t.status())));
        l.add(c.ui.clickable("#" + id, Palette.ACCENT_SOFT, "/dash tickets view " + id, c.t("Ticket #{0}", id), c.t("Read the whole ticket.")));
        l.text("  ", -1).text(statusLabel(c, t.status(), mine), statusColor(t.status()));
        l.text("  ", -1).text(Fmt.clip(t.title(), 44), Palette.TEXT);
        return l;
    }

    private Line rowActions(Ctx c, TicketDetail t, boolean mine) {
        String id = Fmt.shortId(t.id());
        Line l = Line.empty().text("    ", -1);
        long now = c.now();
        if (!mine) {
            String by = t.author().startsWith(TicketLogic.INGAME_PREFIX) ? t.author().substring(TicketLogic.INGAME_PREFIX.length()) : t.author();
            l.text(by, Palette.MUTED);
            if (!t.target().isBlank()) {
                l.text(" \u2192 ", Palette.FAINT).text(t.target(), Palette.MUTED);
            }
            l.text("  \u00B7  ", Palette.FAINT);
        }
        l.text(c.ago(t.createdAt()), Palette.FAINT).text("  ", -1);
        l.add(c.ui.button(c.t("View"), Role.PRIMARY, "/dash tickets view " + id, c.t("Ticket #{0}", id), c.t("Read the whole ticket.")));
        if (!mine && staff(c)) {
            l.text(" ", -1).add(c.ui.suggest(c.t("Reply"), Role.SECONDARY, "/dash tickets reply " + id + " ", c.t("Reply to #{0}", id),
                    c.t("Type your answer after the number. The player sees it on the status page.")));
            if (!TicketLogic.closed(t.status())) {
                l.text(" ", -1).add(c.ui.button(c.t("Close"), Role.SUCCESS, "/dash tickets close " + id, c.t("Close #{0}", id),
                        c.t("Marks the ticket as resolved. You can reopen it in the panel.")));
            }
        }
        return l;
    }

    // ------------------------------------------------------------------ one ticket

    private Optional<TicketDetail> find(Ctx c, Out out, Path dir, String ref) {
        if (ref.isBlank()) {
            out.add(c.ui.note(Level.ERROR, c.t("Which ticket? Give its number, for example /dash tickets view 1a2b3c4d")));
            return Optional.empty();
        }
        Optional<TicketDetail> found = TicketLogic.resolve(StaffPage.tickets(dir), ref);
        if (found.isEmpty()) {
            out.add(c.ui.note(Level.ERROR, c.t("No ticket with the number {0}.", ref)));
            return Optional.empty();
        }
        TicketDetail t = found.get();
        if (!staff(c) && !TicketLogic.ownedBy(t, c.actor.name(), c.actor.uuid())) {
            // the same answer as for a number that does not exist: a player must not learn that a ticket exists
            out.add(c.ui.note(Level.ERROR, c.t("No ticket with the number {0}.", ref)));
            return Optional.empty();
        }
        return found;
    }

    private void view(Ctx c, Out out, Path dir, String ref) {
        Optional<TicketDetail> found = find(c, out, dir, ref);
        if (found.isEmpty()) {
            return;
        }
        TicketDetail t = found.get();
        boolean staff = staff(c);
        String id = Fmt.shortId(t.id());
        long now = c.now();
        out.add(c.ui.divider());
        out.add(c.ui.title(c.t("Ticket #{0}", id)).text("  ", -1).text(statusLabel(c, t.status(), !staff), statusColor(t.status())));
        out.add(Line.empty().text("  ", -1).bold(Fmt.clip(t.title(), 90), Palette.TEXT));
        Line meta = Line.empty().text("  ", -1);
        String category = TicketLogic.category(t.body());
        if (!category.isEmpty()) {
            meta.text(StaffPage.categoryLabel(category), Palette.TERTIARY).text("  \u00B7  ", Palette.FAINT);
        }
        meta.text(c.ago(t.createdAt()), Palette.MUTED);
        if (staff) {
            meta.text("  \u00B7  ", Palette.FAINT).text(c.t("by {0}", t.author().startsWith(TicketLogic.INGAME_PREFIX)
                    ? t.author().substring(TicketLogic.INGAME_PREFIX.length()) : t.author()), Palette.MUTED);
            if (!t.target().isBlank()) {
                meta.text("  \u00B7  ", Palette.FAINT).add(c.ui.clickable(c.t("about {0}", t.target()), Palette.WARN, "/dash player " + t.target(),
                        t.target(), c.t("Open the player card.")));
            }
        }
        out.add(meta);
        String message = TicketLogic.message(t.body());
        if (!message.isEmpty()) {
            out.add(Line.empty().text("  ", -1).text(Fmt.clip(message, 420), Palette.MUTED));
        }
        List<TicketLogic.Reply> replies = TicketLogic.replies(t.body());
        if (replies.isEmpty()) {
            out.add(c.ui.hint(c.t("No answer yet.")));
        } else {
            out.add(Line.empty().text("  ", -1).bold(c.t("Conversation ({0})", replies.size()), Palette.ACCENT));
            int from = Math.max(0, replies.size() - 3);
            for (int i = from; i < replies.size(); i++) {
                TicketLogic.Reply r = replies.get(i);
                Line l = Line.empty().text("  \u258C ", Palette.OK);
                if (!r.staff()) {
                    l.bold(staff ? r.by() : c.t("You"), Palette.WARN).text(": ", Palette.FAINT);
                } else if (staff) {
                    l.bold(r.by(), Palette.TEXT).text(": ", Palette.FAINT);
                } else {
                    l.bold(c.t("Staff"), Palette.TEXT).text(": ", Palette.FAINT);
                }
                out.add(l.text(Fmt.clip(r.text(), 300), Palette.TEXT));
            }
        }
        Line actions = Line.empty().text("  ", -1);
        if (staff) {
            actions.add(c.ui.suggest(c.t("Reply"), Role.PRIMARY, "/dash tickets reply " + id + " ", c.t("Reply to #{0}", id),
                    c.t("Type your answer after the number. The player sees it on the status page.")));
            if (!TicketLogic.closed(t.status())) {
                actions.text(" ", -1).add(c.ui.button(c.t("Close"), Role.SUCCESS, "/dash tickets close " + id, c.t("Close #{0}", id),
                        c.t("Marks the ticket as resolved. You can reopen it in the panel.")));
            } else {
                actions.text(" ", -1).add(c.ui.button(c.t("Reopen"), Role.WARN, "/dash tickets status " + id + " open", c.t("Reopen #{0}", id),
                        c.t("Sets the status back to open.")));
            }
            if (!t.status().equalsIgnoreCase("reviewing") && !TicketLogic.closed(t.status())) {
                actions.text(" ", -1).add(c.ui.button(c.t("In review"), Role.SECONDARY, "/dash tickets status " + id + " reviewing",
                        c.t("Mark as in review"), c.t("Tells the team that you are looking at it.")));
            }
            String panel = c.panelUrl();
            if (!panel.isBlank()) {
                actions.text(" ", -1).add(c.ui.link(c.t("Panel"), Role.NEUTRAL, panel + "/staff?q=" + id, c.t("Open in the panel"),
                        c.t("Shows this ticket on the Tickets page.")));
            }
        } else {
            if (!TicketLogic.closed(t.status()) || dash.web.StaffPage.playerMayAnswer(t.status(), lastActivity(t), now)) {
                actions.add(c.ui.suggest(c.t("Answer"), Role.PRIMARY, "/dash tickets reply " + id + " ", c.t("Answer on #{0}", id),
                        c.t("Type your message after the number. Staff see it and the ticket is open again."))).text(" ", -1);
            }
            actions.add(c.ui.button(c.t("Status page"), Role.SECONDARY, "/dash tickets link " + id, c.t("Open the status page"),
                    c.t("A private page in your browser with the status and the answers of the team.")));
        }
        out.add(actions);
        out.add(c.ui.back(staff ? "/dash tickets" : "/dash tickets mine", staff ? c.t("Tickets") : c.t("My tickets")));
    }

    /** Time of the newest message of a ticket (its creation when nobody wrote since). */
    private static long lastActivity(TicketDetail t) {
        long last = t.createdAt();
        for (TicketLogic.Reply r : TicketLogic.replies(t.body())) {
            try {
                last = Math.max(last, java.time.Instant.parse(r.at()).toEpochMilli());
            } catch (RuntimeException ignored) {
            }
        }
        return last;
    }

    // ------------------------------------------------------------------ changes

    /** A player answers their own ticket: the same text limit and rate limit as for staff, and the ticket goes back to "open". */
    private void playerReply(Ctx c, Out out, Path dir, String ref, String text) {
        if (text.isBlank()) {
            out.add(c.ui.note(Level.ERROR, c.t("Write your message after the number: /dash tickets reply <n> <text>")));
            return;
        }
        Optional<TicketDetail> found = find(c, out, dir, ref);
        if (found.isEmpty()) {
            return;
        }
        if (!c.allowChange()) {
            out.add(c.ui.note(Level.WARN, c.t("Slow down a little and try again in a minute.")));
            return;
        }
        TicketDetail t = found.get();
        String result = StaffPage.appendPlayerReply(dir, t.id(), c.actor.name(), text, c.now());
        if (result.isEmpty()) {
            c.access.audit("TICKET_PLAYER_REPLY", "ticket=" + t.id() + " from ingame");
            out.add(c.ui.note(Level.OK, c.t("Message sent on #{0}. Staff will see it.", Fmt.shortId(t.id()))));
            StaffNotifier.live(StaffNotifier.TICKETS, "Player answered", c.actor.name() + " \u2192 #" + Fmt.shortId(t.id()), dash.feature.FeatureHost.Severity.INFO);
        } else {
            out.add(c.ui.note(Level.ERROR, c.t(result)));
        }
        out.add(Ui.buttons(c.ui.button(c.t("View"), Role.PRIMARY, "/dash tickets view " + Fmt.shortId(t.id()), c.t("Ticket #{0}", Fmt.shortId(t.id())), null)));
    }

    private void reply(Ctx c, Out out, Path dir, String ref, String text) {
        if (!staff(c)) {
            playerReply(c, out, dir, ref, text);
            return;
        }
        if (text.isBlank()) {
            out.add(c.ui.note(Level.ERROR, c.t("Write the answer after the number: /dash tickets reply <n> <text>")));
            return;
        }
        if (text.length() > 2000) {
            out.add(c.ui.note(Level.ERROR, c.t("The answer is too long (limit 2000 characters).")));
            return;
        }
        Optional<TicketDetail> found = find(c, out, dir, ref);
        if (found.isEmpty() || !c.allowChange()) {
            if (found.isPresent()) {
                out.add(c.ui.note(Level.WARN, c.t("Slow down a little and try again in a minute.")));
            }
            return;
        }
        TicketDetail t = found.get();
        String result = StaffPage.appendReply(dir, t.id(), c.access.actorName(), text);
        boolean ok = result.toLowerCase(Locale.ROOT).contains("added");
        if (ok) {
            c.access.audit("STAFF_WORKFLOW_REPLY", "ticket=" + t.id() + " from ingame");
            out.add(c.ui.note(Level.OK, c.t("Answer sent on #{0}.", Fmt.shortId(t.id()))));
            tellOwner(c, t);
        } else {
            out.add(c.ui.note(Level.ERROR, c.t(result)));
        }
        out.add(Ui.buttons(c.ui.button(c.t("View"), Role.PRIMARY, "/dash tickets view " + Fmt.shortId(t.id()), c.t("Ticket #{0}", Fmt.shortId(t.id())), null)));
    }

    /** A player who is online when staff answer gets a line with a button to read the answer. */
    private void tellOwner(Ctx c, TicketDetail t) {
        if (!t.author().startsWith(TicketLogic.INGAME_PREFIX)) {
            return;
        }
        String owner = t.author().substring(TicketLogic.INGAME_PREFIX.length());
        if (owner.equalsIgnoreCase(c.actor.name())) {
            return;
        }
        String id = Fmt.shortId(t.id());
        // the owner reads it in their own language
        Tr theirs = Tr.of(c.platform.locale(owner));
        Ui ui = new Ui(theirs);
        c.platform.send(owner, List.of(Line.empty().text("\u258C ", Palette.ACCENT).text(theirs.t("Staff answered your ticket #{0}.", id) + " ", Palette.TEXT)
                .add(ui.button(theirs.t("Read"), Role.PRIMARY, "/dash tickets view " + id, theirs.t("Ticket #{0}", id), null))));
    }

    private void setStatus(Ctx c, Out out, Path dir, String ref, String status) {
        if (!staff(c)) {
            out.add(c.ui.note(Level.ERROR, c.t("Only staff can change a ticket.")));
            return;
        }
        if (!TicketLogic.STATUSES.contains(status)) {
            out.add(c.ui.note(Level.ERROR, c.t("Status must be one of: {0}", String.join(", ", TicketLogic.STATUSES))));
            return;
        }
        Optional<TicketDetail> found = find(c, out, dir, ref);
        if (found.isEmpty()) {
            return;
        }
        if (!c.allowChange()) {
            out.add(c.ui.note(Level.WARN, c.t("Slow down a little and try again in a minute.")));
            return;
        }
        TicketDetail t = found.get();
        String result = StaffPage.updateStatus(dir, t.id(), status);
        if (result.toLowerCase(Locale.ROOT).contains("updated")) {
            c.access.audit("STAFF_WORKFLOW_STATUS", "ticket=" + t.id() + " status=" + status + " from ingame");
            out.add(c.ui.note(Level.OK, c.t("#{0} is now {1}.", Fmt.shortId(t.id()), statusLabel(c, status, false).toLowerCase(Locale.ROOT))));
        } else {
            out.add(c.ui.note(Level.ERROR, c.t(result)));
        }
        out.add(Ui.buttons(c.ui.button(c.t("View"), Role.PRIMARY, "/dash tickets view " + Fmt.shortId(t.id()), c.t("Ticket #{0}", Fmt.shortId(t.id())), null),
                c.ui.button(c.t("Inbox"), Role.NEUTRAL, "/dash tickets", c.t("Tickets"), null)));
    }

    private void aboutPlayer(Ctx c, Out out, Path dir, String name, int page) {
        if (!staff(c)) {
            out.add(c.ui.note(Level.ERROR, c.t("Only staff can search tickets by player.")));
            return;
        }
        if (name.isBlank()) {
            out.add(c.ui.note(Level.ERROR, c.t("Give a player name: /dash tickets player <name>")));
            return;
        }
        List<TicketDetail> shown = new ArrayList<>();
        for (TicketDetail t : StaffPage.tickets(dir)) {
            if (t.target().equalsIgnoreCase(name)) {
                shown.add(t);
            }
        }
        Pager<TicketDetail> pager = new Pager<>(shown, PAGE_SIZE, page);
        out.add(c.ui.divider());
        out.add(c.ui.title(c.t("Tickets about {0}", name)).text("  (" + pager.total() + ")", Palette.MUTED));
        if (shown.isEmpty()) {
            out.add(c.ui.hint(c.t("No ticket names this player.")));
        }
        for (TicketDetail t : pager.slice()) {
            out.add(row(c, t, c.now(), false));
            out.add(rowActions(c, t, false));
        }
        Line footer = c.ui.pager(pager, "/dash tickets player " + name);
        if (!footer.isEmpty()) {
            out.add(footer);
        }
        out.add(c.ui.back("/dash player " + name, c.t("Player card")));
    }

    private void link(Ctx c, Out out, Path dir, String ref) {
        Optional<TicketDetail> found = find(c, out, dir, ref);
        if (found.isEmpty()) {
            return;
        }
        TicketDetail t = found.get();
        String url = statusLink(c, t.id());
        if (url == null) {
            out.add(c.ui.note(Level.WARN, c.t("Slow down a little and try again in a minute.")));
            return;
        }
        if (url.isEmpty()) {
            out.add(c.ui.note(Level.INFO, c.t("The public status page is switched off. Read the answers here: /dash tickets view {0}", Fmt.shortId(t.id()))));
            return;
        }
        out.add(Line.empty().text("▌ ", Palette.ACCENT).add(c.ui.link(c.t("Open the status page for #{0}", Fmt.shortId(t.id())), Role.PRIMARY, url,
                c.t("Status page"), c.t("A private page: anybody with this link can read the answers."))));
        out.add(c.ui.hint(c.t("Keep this link to yourself.")));
    }

    private static synchronized String statusLink(Ctx c, String ticketId) {
        long now = c.now();
        String[] cached = LINKS.get(ticketId);
        if (cached != null && now - Long.parseLong(cached[0]) < LINK_REUSE_MILLIS) {
            return cached[1];
        }
        if (!c.allowChange()) {
            return null;
        }
        String url = dash.community.SupportModule.newStatusLink(ticketId, c.panelUrl());
        if (!url.isEmpty()) {
            LINKS.put(ticketId, new String[] { Long.toString(now), url });
            if (LINKS.size() > 500) {
                LINKS.clear();
            }
        }
        return url;
    }

    // ------------------------------------------------------------------ looks

    static String statusLabel(Ctx c, String status, boolean forPlayer) {
        return switch (status == null ? "" : status.toLowerCase(Locale.ROOT)) {
            case "reviewing" -> c.t("In review");
            case "waiting_player" -> forPlayer ? c.t("Answered") : c.t("Waiting for player");
            case "resolved" -> c.t("Resolved");
            case "dismissed" -> c.t("Closed");
            default -> c.t("Open");
        };
    }

    static int statusColor(String status) {
        return switch (status == null ? "" : status.toLowerCase(Locale.ROOT)) {
            case "reviewing" -> Palette.TERTIARY;
            case "waiting_player" -> Palette.OK;
            case "resolved" -> Palette.FAINT;
            case "dismissed" -> Palette.FAINT;
            default -> Palette.WARN;
        };
    }

    // ------------------------------------------------------------------ completion

    @Override
    public List<String> complete(Ctx c, Args args) {
        boolean staff = staff(c);
        if (args.size() <= 1) {
            return staff ? List.of("mine", "open", "waiting", "closed", "all", "view", "reply", "close", "status", "player", "link")
                    : List.of("mine", "view", "link");
        }
        String sub = args.at(0).toLowerCase(Locale.ROOT);
        Path dir = Svc.dataDir();
        if (dir == null) {
            return List.of();
        }
        if (args.size() == 2 && List.of("view", "reply", "close", "status", "link").contains(sub)) {
            List<String> ids = new ArrayList<>();
            for (TicketDetail t : StaffPage.tickets(dir)) {
                boolean take = staff ? (sub.equals("view") || sub.equals("status") || !TicketLogic.closed(t.status()))
                        : TicketLogic.ownedBy(t, c.actor.name(), c.actor.uuid());
                if (take && ids.size() < 40) {
                    ids.add(Fmt.shortId(t.id()));
                }
            }
            return ids;
        }
        if (args.size() == 3 && sub.equals("status") && staff) {
            return TicketLogic.STATUSES;
        }
        if (args.size() == 2 && sub.equals("player") && staff) {
            List<String> names = new ArrayList<>();
            for (TicketDetail t : StaffPage.tickets(dir)) {
                if (!t.target().isBlank() && !names.contains(t.target()) && names.size() < 40) {
                    names.add(t.target());
                }
            }
            return names;
        }
        return List.of();
    }
}
