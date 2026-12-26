package dash.cmd;

import dash.cmd.Ui.Role;
import dash.feature.FeatureHost;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * The one place that decides who is told in game about new work: tickets and reports, whitelist applications, ban appeals,
 * plugin updates and the general staff events. It replaces the two separate paths of before (the ticket line of the web
 * server and the chat line of the feature host) with one rule set:
 * <ul>
 *   <li>master switch {@code notifications.ingame.enabled} and one switch per category ({@code ...tickets},
 *       {@code ...applications}, {@code ...appeals}, {@code ...updates}, {@code ...security}, {@code ...autopilot});</li>
 *   <li>recipients: the names in {@code notifications.ingame.users} when that list is not empty; otherwise a player with a
 *       linked panel account is told when that account holds the panel permission of the category, and a player without a
 *       linked account is told when they were told before (operator or {@code dash.ticket.notify});</li>
 *   <li>the line carries a button for the command of the category, only for players who may use it, in the language of the
 *       player;</li>
 *   <li>{@code notifications.ingame.join-summary}: staff who join with work waiting get the open numbers once.</li>
 * </ul>
 */
public final class StaffNotifier {
    private StaffNotifier() {
    }

    public static final String TICKETS = "tickets";
    public static final String APPLICATIONS = "applications";
    public static final String APPEALS = "appeals";
    public static final String UPDATES = "updates";
    public static final String SECURITY = "security";
    public static final String AUTOPILOT = "autopilot";
    public static final String GENERAL = "general";

    public static final String CONFIG = "notifications.ingame.";

    /** The category of a notification: the explicit one when it is known, otherwise guessed from the title. */
    public static String categorize(String explicit, String title) {
        String e = explicit == null ? "" : explicit.toLowerCase(Locale.ROOT);
        if (List.of(TICKETS, APPLICATIONS, APPEALS, UPDATES, SECURITY, AUTOPILOT, GENERAL).contains(e)) {
            return e;
        }
        String t = title == null ? "" : title.toLowerCase(Locale.ROOT);
        if (t.contains("ticket") || t.contains("player report")) {
            return TICKETS;
        }
        if (t.contains("whitelist application")) {
            return APPLICATIONS;
        }
        if (t.contains("ban appeal")) {
            return APPEALS;
        }
        if (t.startsWith("plugin update") || t.startsWith("mod update")) {
            return UPDATES;
        }
        return GENERAL;
    }

    /** The panel permission that lets a linked account see this category; empty for the general events. */
    static String permissionOf(String category) {
        return switch (category) {
            case TICKETS -> Perm.TICKETS;
            case APPLICATIONS -> Perm.APPLICATIONS_READ;
            case APPEALS -> Perm.APPEALS_READ;
            case UPDATES -> Perm.UPDATES_READ;
            case SECURITY, AUTOPILOT, GENERAL -> Perm.SETTINGS_READ;
            default -> Perm.SETTINGS_READ;
        };
    }

    /** The command behind the button of a category, or empty when the category has none. */
    static String commandOf(String category) {
        return switch (category) {
            case TICKETS -> "/dash tickets open";
            case APPLICATIONS -> "/dash whitelist";
            case APPEALS -> "/dash appeals";
            case UPDATES -> "/dash updates";
            case SECURITY -> "/dash security";
            default -> "";
        };
    }

    /**
     * Whether a player is told. {@code explicit} are the names of the configured list; {@code holds} says that the linked panel
     * account holds the category's permission; {@code legacy} is the pre-panel rule (operator or {@code dash.ticket.notify}).
     */
    public static boolean wants(List<String> explicit, String playerName, boolean linked, boolean holds, boolean legacy) {
        if (explicit != null && !explicit.isEmpty()) {
            for (String name : explicit) {
                if (name.equalsIgnoreCase(playerName)) {
                    return true;
                }
            }
            return false;
        }
        return linked ? holds : legacy;
    }

    /** The config switch of a category (empty: only the master switch applies). */
    static String switchKey(String category) {
        return switch (category) {
            case TICKETS, APPLICATIONS, APPEALS, UPDATES, SECURITY, AUTOPILOT -> CONFIG + category;
            default -> "";
        };
    }

    // ------------------------------------------------------------------ live lines

    /** The player whose /dash command is running on this thread: the events it causes are not echoed back to them. */
    private static final ThreadLocal<String> ACTING = new ThreadLocal<>();

    /** Marks {@code playerName} as the doer of everything that is notified on this thread until the returned scope closes. */
    public static AutoCloseable acting(String playerName) {
        String before = ACTING.get();
        ACTING.set(playerName == null || playerName.isBlank() ? null : playerName);
        return () -> {
            if (before == null) {
                ACTING.remove();
            } else {
                ACTING.set(before);
            }
        };
    }

    /**
     * Tells the qualifying online players. Safe from any thread (the work runs on the server thread). Best effort: a
     * failure never reaches the caller.
     */
    public static void live(String category, String title, String message, FeatureHost.Severity severity) {
        String doer = ACTING.get();
        CmdPlatform platform = CmdPlatform.Holder.current();
        FeatureHost host = PanelBridge.host();
        if (platform == null || host == null) {
            return;
        }
        String cat = categorize(category, title);
        try {
            if (!host.configBoolean(CONFIG + "enabled", true)) {
                return;
            }
            String key = switchKey(cat);
            if (!key.isEmpty() && !host.configBoolean(key, true)) {
                return;
            }
            platform.runOnServerThread(() -> deliver(platform, host, cat, title, message, severity, doer));
        } catch (RuntimeException ex) {
            // a notification must never break the work that caused it
        }
    }

    private static void deliver(CmdPlatform platform, FeatureHost host, String cat, String title, String message, FeatureHost.Severity severity,
            String doer) {
        try {
            List<String> explicit = platform.notifyUsers();
            for (Actor actor : platform.onlineActors()) {
                if (doer != null && doer.equalsIgnoreCase(actor.name())) {
                    continue;
                }
                Access access = Access.of(actor, host, PanelBridge.link());
                boolean wants = wants(explicit, actor.name(), access.linked(), access.can(permissionOf(cat)), platform.legacyStaff(actor.name()));
                if (wants) {
                    platform.send(actor.name(), List.of(liveLine(new Ctx(actor, access, platform, System::currentTimeMillis), cat, title, message, severity)));
                }
            }
        } catch (RuntimeException ex) {
            // best effort
        }
    }

    /** The chat line for one recipient: a short title, the message, and the button when the recipient may use it. */
    public static Line liveLine(Ctx c, String cat, String title, String message, FeatureHost.Severity severity) {
        int tone = severity == FeatureHost.Severity.CRITICAL ? Palette.ERR : severity == FeatureHost.Severity.WARNING ? Palette.WARN : Palette.OK;
        Line line = Line.empty().text("\u258C ", Palette.ACCENT).bold(c.t(title), tone);
        // module texts and report titles are typed by outsiders: no formatting codes, no control characters
        String text = AnnounceCmd.clean(c.t(message == null ? "" : message));
        if (!text.isBlank()) {
            line.text("  ", -1).text(Fmt.clip(text, 160), Palette.TEXT);
        }
        String command = commandOf(cat);
        if (!command.isEmpty() && c.access.can(permissionOf(cat))) {
            line.text("  ", -1).add(c.ui.button(c.t("Open"), Role.PRIMARY, command, c.t(title), c.t("Opens the list in chat.")));
        }
        return line;
    }

    // ------------------------------------------------------------------ join summary

    /**
     * What a staff member sees once after joining: the numbers that wait for them, with buttons. Empty when the summary is
     * switched off, nothing waits, or the player is not meant to get notifications.
     */
    public static List<Line> joinSummary(Actor actor) {
        CmdPlatform platform = CmdPlatform.Holder.current();
        FeatureHost host = PanelBridge.host();
        if (platform == null || host == null || actor.console()) {
            return List.of();
        }
        try {
            if (!host.configBoolean(CONFIG + "enabled", true) || !host.configBoolean(CONFIG + "join-summary", true)) {
                return List.of();
            }
            List<String> explicit = platform.notifyUsers();
            if (!explicit.isEmpty() && explicit.stream().noneMatch(n -> n.equalsIgnoreCase(actor.name()))) {
                return List.of();
            }
            Access access = Access.of(actor, host, PanelBridge.link());
            if (!access.staff()) {
                return List.of();
            }
            HubData data = filtered(HubData.load(access, actor), host);
            if (data.pendingTotal() == 0) {
                return List.of();
            }
            return summaryLines(new Ctx(actor, access, platform, System::currentTimeMillis), data);
        } catch (RuntimeException ex) {
            return List.of();
        }
    }

    /** The data without the categories the staff switched off on the Notifications page. */
    public static HubData filtered(HubData d, FeatureHost host) {
        return new HubData(
                host.configBoolean(CONFIG + TICKETS, true) ? d.tickets() : HubData.HIDDEN,
                host.configBoolean(CONFIG + APPLICATIONS, true) ? d.applications() : HubData.HIDDEN,
                host.configBoolean(CONFIG + APPEALS, true) ? d.appeals() : HubData.HIDDEN,
                host.configBoolean(CONFIG + UPDATES, true) ? d.updates() : HubData.HIDDEN,
                host.configBoolean(CONFIG + AUTOPILOT, true) ? d.alerts() : HubData.HIDDEN,
                d.myTickets(), d.myAnswered());
    }

    public static List<Line> summaryLines(Ctx c, HubData data) {
        Out out = new Out();
        Line head = Line.empty().text("\u258C ", Palette.ACCENT).bold("Dash", Palette.TEXT).text("  \u00B7  ", Palette.FAINT)
                .text(c.t("Waiting for you"), Palette.ACCENT_SOFT).text("  ", -1)
                .add(c.ui.button(c.t("Hub"), Role.NEUTRAL, "/dash", c.t("Open the hub"), c.t("The home screen of /dash.")));
        out.add(head);
        HubCmd.rows(c, data, out, false);
        return new ArrayList<>(out.lines());
    }
}
