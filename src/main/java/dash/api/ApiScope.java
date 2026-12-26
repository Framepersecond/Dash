package dash.api;

import java.util.Arrays;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;

/**
 * The permissions an API key or API token can carry.
 *
 * <p>Two generations live side by side:
 * <ul>
 *   <li><b>Legacy read scopes</b> ({@code server:read} ...) belong to the read-only {@code dash_ak_} keys that the
 *       server operator issues with {@code /dash api}. They have no owner and can only read.</li>
 *   <li><b>Token scopes</b> ({@code read:status}, {@code write:players} ...) belong to the {@code dash_pat_} tokens
 *       that panel users create. A token's effective rights are always the scope <em>intersected</em> with what its
 *       owner may do right now, so a scope never grants more than the owner has.</li>
 * </ul>
 * Scopes are additive; anything not listed is denied. A token scope that covers a legacy endpoint also opens it
 * ({@link #grantedBy()}), so {@code read:status} can call {@code /api/v1/server}.
 */
public enum ApiScope {

    // ---------------------------------------------------------------- legacy read-only scopes (dash_ak_ keys)
    SERVER("server:read", Kind.READ, true, "Legacy: server information.", false,
            List.of("dash.web.stats.read")),
    PERFORMANCE("performance:read", Kind.READ, true, "Legacy: performance numbers.", false,
            List.of("dash.web.stats.read")),
    PLAYERS("players:read", Kind.READ, true, "Legacy: the player list.", false,
            List.of("dash.web.players.read")),
    WORLDS("worlds:read", Kind.READ, true, "Legacy: worlds.", false,
            List.of("dash.web.stats.read")),
    EXTENSIONS("extensions:read", Kind.READ, true, dash.web.Words.pick("Legacy: installed plugins or mods.", "Legacy: installed mods."), false,
            List.of("dash.web.plugins.read")),

    // ---------------------------------------------------------------- token scopes (dash_pat_ tokens)
    READ_STATUS("read:status", Kind.READ, false,
            dash.web.Words.pick("See the server status, performance numbers, worlds and the installed plugins or mods.", "See the server status, performance numbers, worlds and the installed mods."), true,
            List.of("dash.web.stats.read", "dash.web.plugins.read")),
    READ_CONSOLE("read:console", Kind.READ, false,
            "Read the live console output. Passwords, tokens and addresses are masked.", true,
            List.of("dash.web.console.read")),
    READ_PLAYERS("read:players", Kind.READ, false,
            "See the player list, player profiles and the whitelist. IP addresses are never included.", true,
            List.of("dash.web.players.read")),
    READ_GUARDIAN("read:guardian", Kind.READ, false,
            "Look up what a player did in the Guardian block log.", true,
            List.of("dash.web.guardian.read")),
    READ_INTELLIGENCE("read:intelligence", Kind.READ, false,
            "Read the Intelligence diagnosis and the Autopilot status.", true,
            List.of("dash.web.intelligence.read")),
    READ_FILES("read:files", Kind.READ, false,
            "List folders and read text files of the server folder (MCP tools list_files and read_file). The panel's own data, keys and"
                    + " secret files are never readable; secrets in the text are masked.", true,
            List.of("dash.web.files.read")),
    READ_BACKUPS("read:backups", Kind.READ, false,
            "List backups.", true,
            List.of("dash.web.backups.read")),
    READ_AUDIT("read:audit", Kind.READ, false,
            "Read the audit log: who did what in the panel and through the API.", true,
            List.of("dash.web.audit.read")),
    READ_TICKETS("read:tickets", Kind.READ, false,
            "Read staff tickets and notes (title, status, author and a short excerpt).", true,
            List.of("dash.web.stats.read")),

    WRITE_CONSOLE("write:console", Kind.WRITE, false,
            "Send console commands. Server control commands (stop, restart, reload, op, deop, ban-ip, pardon-ip,"
                    + " whitelist off and similar) are always refused for tokens.", true,
            List.of("dash.web.console.command")),
    WRITE_PLAYERS("write:players", Kind.WRITE, false,
            "Kick, ban and unban players and change the whitelist. A reason is always required.", true,
            List.of("dash.web.players.kick", "dash.web.players.ban", "dash.web.whitelist.manage")),
    WRITE_AUTOPILOT("write:autopilot", Kind.WRITE, false,
            "Approve, reject or undo Autopilot actions and start an Autopilot run.", true,
            List.of("dash.web.intelligence.write")),
    WRITE_BACKUPS("write:backups", Kind.WRITE, false,
            "Create backups and get short-lived download links for them.", true,
            List.of("dash.web.backups.create")),
    WRITE_TICKETS("write:tickets", Kind.WRITE, false,
            "Create staff tickets (for example an AI assistant handing a finding to a human).", true,
            List.of("dash.web.stats.read")),
    WRITE_SETTINGS("write:settings", Kind.WRITE, false,
            "Change a few safe settings (currently the server message of the day).", true,
            List.of("dash.web.settings.write")),

    ADMIN_TOKENS("admin:tokens", Kind.ADMIN, false,
            "List all API tokens and revoke them. Only the main admin can create or use this scope.", true,
            List.of());

    /** How dangerous a scope is; write and admin scopes are restricted when tokens are created. */
    public enum Kind { READ, WRITE, ADMIN }

    private final String id;
    private final Kind kind;
    private final boolean legacy;
    private final String description;
    private final boolean selectable;
    private final List<String> permissions;

    ApiScope(String id, Kind kind, boolean legacy, String description, boolean selectable, List<String> permissions) {
        this.id = id;
        this.kind = kind;
        this.legacy = legacy;
        this.description = description;
        this.selectable = selectable;
        this.permissions = List.copyOf(permissions);
    }

    public String id() {
        return id;
    }

    public Kind kind() {
        return kind;
    }

    public boolean legacy() {
        return legacy;
    }

    /** Plain-language description shown next to the scope when a token is created. */
    public String description() {
        return description;
    }

    /** Whether the panel offers the scope when a token is created. */
    public boolean selectable() {
        return selectable;
    }

    /** True for write and admin scopes. */
    public boolean dangerous() {
        return kind != Kind.READ;
    }

    /** Only the main admin may hold or use the scope. */
    public boolean mainAdminOnly() {
        return this == ADMIN_TOKENS;
    }

    /**
     * Panel permissions the scope implies: a creator must hold all of them, and the owner must hold the one an
     * endpoint needs at the moment of the call.
     */
    public List<String> permissions() {
        return permissions;
    }

    /** Token scopes that also open the endpoints guarded by this (legacy) scope. */
    public Set<ApiScope> grantedBy() {
        return switch (this) {
            case SERVER, PERFORMANCE, WORLDS, EXTENSIONS -> Set.of(this, READ_STATUS);
            case PLAYERS -> Set.of(this, READ_PLAYERS);
            default -> Set.of(this);
        };
    }

    public static ApiScope fromId(String value) {
        if (value == null) {
            return null;
        }
        String normalized = value.trim().toLowerCase(Locale.ROOT);
        for (ApiScope scope : values()) {
            if (scope.id.equals(normalized)) {
                return scope;
            }
        }
        return null;
    }

    /** The scopes a panel user may pick when creating a token, in display order. */
    public static List<ApiScope> selectableTokenScopes() {
        return Arrays.stream(values()).filter(scope -> !scope.legacy && scope.selectable).toList();
    }

    /**
     * Parses a comma- or space-separated scope list.
     *
     * <p>Unknown entries are dropped rather than silently widening access. The
     * literal {@code "*"} expands to every <em>legacy read</em> scope -- it can never grant a write scope or a
     * token scope.
     */
    public static Set<ApiScope> parse(String raw) {
        Set<ApiScope> parsed = new LinkedHashSet<>();
        if (raw == null || raw.isBlank()) {
            return Set.of();
        }
        for (String part : raw.split("[,\\s]+")) {
            if (part.isBlank()) {
                continue;
            }
            if ("*".equals(part.trim())) {
                for (ApiScope scope : values()) {
                    if (scope.legacy) {
                        parsed.add(scope);
                    }
                }
                continue;
            }
            ApiScope scope = fromId(part);
            if (scope != null) {
                parsed.add(scope);
            }
        }
        return Set.copyOf(parsed);
    }

    public static String join(Set<ApiScope> scopes) {
        if (scopes == null || scopes.isEmpty()) {
            return "";
        }
        StringBuilder sb = new StringBuilder();
        for (ApiScope scope : values()) {
            if (!scopes.contains(scope)) {
                continue;
            }
            if (sb.length() > 0) {
                sb.append(',');
            }
            sb.append(scope.id);
        }
        return sb.toString();
    }
}
