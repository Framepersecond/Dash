package dash.cmd;

import dash.feature.FeatureHost;

import java.util.Locale;

/**
 * What one sender may do, decided by the panel's own role model. A player has the permissions of the panel account that is
 * linked to their Minecraft name (see {@code linkedPlayer} on the Users page, set when the account is created from
 * {@code /dash register}); the console has everything; a player without a linked account has none of the staff features.
 * <p>
 * The game's operator flag does <b>not</b> grant panel permissions: the panel never treated operators as panel users (an
 * operator can create the first panel account with {@code /dash register}, nothing more). Operators keep exactly the
 * commands that were operator-only before ({@code register}, {@code site}, {@code restart}, ...), which stay in the platform
 * command class, and they get the notifications they always got.
 */
public final class Access {
    private final Actor actor;
    private final FeatureHost host;
    private final String panelUser;
    private final String role;

    private Access(Actor actor, FeatureHost host, String panelUser, String role) {
        this.actor = actor;
        this.host = host;
        this.panelUser = panelUser == null ? "" : panelUser;
        this.role = role == null ? "" : role;
    }

    /** The access of {@code actor} on the running panel (no permissions when the panel is not running). */
    public static Access of(Actor actor) {
        return of(actor, PanelBridge.host(), PanelBridge.link());
    }

    public static Access of(Actor actor, FeatureHost host, PanelBridge.Link link) {
        String user = "";
        String role = "";
        if (!actor.console() && host != null && link != null) {
            try {
                String found = link.linkedUser(actor.name(), actor.uuid());
                user = found == null ? "" : found;
                role = user.isEmpty() ? "" : link.roleOf(user);
            } catch (RuntimeException ex) {
                user = "";
            }
        }
        return new Access(actor, host, user, role);
    }

    public Actor actor() {
        return actor;
    }

    public boolean panelRunning() {
        return host != null;
    }

    public boolean console() {
        return actor.console();
    }

    /** True when the player has a panel account. */
    public boolean linked() {
        return !panelUser.isEmpty();
    }

    /** The panel account of the player, or an empty string. */
    public String panelUser() {
        return panelUser;
    }

    public String role() {
        return role;
    }

    /** The name that goes into stores and the audit log as the one who acted. */
    public String actorName() {
        if (actor.console()) {
            return "console";
        }
        return linked() ? panelUser : actor.name();
    }

    public boolean can(String permission) {
        if (host == null) {
            return false;
        }
        if (actor.console()) {
            return true;
        }
        return linked() && host.hasPermission(panelUser, permission);
    }

    public boolean canAny(String... permissions) {
        for (String p : permissions) {
            if (can(p)) {
                return true;
            }
        }
        return false;
    }

    /** True for anybody who has at least one staff feature of the panel (decides whether the staff part of the hub shows). */
    public boolean staff() {
        return canAny(Perm.TICKETS, Perm.APPLICATIONS_READ, Perm.APPEALS_READ, Perm.UPDATES_READ, Perm.STATS, Perm.PLAYERS_READ,
                Perm.BACKUPS_READ, Perm.SWITCHES, Perm.AUDIT_READ, Perm.CHAT_SEND, Perm.SETTINGS_READ);
    }

    /** Writes an audit entry for a change made in game: the panel account (or the console) acted, the source is "ingame". */
    public void audit(String action, String detail) {
        if (host == null) {
            return;
        }
        String who = actor.console() ? "console" : actor.name();
        String text = (detail == null ? "" : detail) + " source=" + (actor.console() ? "console" : "ingame") + " player=" + who
                + (actor.uuid().isEmpty() ? "" : " uuid=" + actor.uuid());
        host.audit(action == null ? "INGAME" : action.toUpperCase(Locale.ROOT), text, actorName(), actor.console() ? "console" : "ingame");
    }

    public FeatureHost host() {
        return host;
    }
}
