package dash.cmd;

/**
 * The panel permissions behind every in-game feature. They are the ones the matching panel page or action checks, so a role
 * edited on the Permissions page changes the in-game command too. Never invent a new one here: use what the panel uses.
 */
public final class Perm {
    private Perm() {
    }

    public static final String TICKETS = "dash.web.players.moderate";
    public static final String APPLICATIONS_READ = "dash.web.applications.read";
    public static final String APPLICATIONS_WRITE = "dash.web.applications.write";
    public static final String APPEALS_READ = "dash.web.appeals.read";
    public static final String APPEALS_WRITE = "dash.web.appeals.write";
    public static final String STATS = "dash.web.stats.read";
    public static final String PLAYERS_READ = "dash.web.players.read";
    public static final String PLAYERS_KICK = "dash.web.players.kick";
    public static final String UPDATES_READ = "dash.web.updates.read";
    public static final String UPDATES_WRITE = "dash.web.updates.write";
    public static final String BACKUPS_READ = "dash.web.backups.read";
    public static final String BACKUPS_CREATE = "dash.web.backups.create";
    public static final String SWITCHES = "dash.web.switches.toggle";
    public static final String CHAT_SEND = "dash.web.chat.send";
    public static final String SETTINGS_READ = "dash.web.settings.read";
    public static final String AUDIT_READ = "dash.web.audit.read";
    /** The security check page of the panel. */
    public static final String SECURITY = "dash.web.settings.read";
}
