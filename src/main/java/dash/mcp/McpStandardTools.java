package dash.mcp;

import dash.ai.AiRedactor;
import dash.api.ApiScope;
import dash.api.DashReadApi;
import dash.api.ExtensionSnapshot;
import dash.api.PerformanceSnapshot;
import dash.api.PlayerSnapshot;
import dash.api.ReadApiHandler;
import dash.api.TokenApiBackend;
import dash.api.TokenApiV1;
import dash.security.InputRules;
import dash.web.AutopilotApi;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

import static dash.mcp.JsonSchema.bool;
import static dash.mcp.JsonSchema.choice;
import static dash.mcp.JsonSchema.integer;
import static dash.mcp.JsonSchema.object;
import static dash.mcp.JsonSchema.props;
import static dash.mcp.JsonSchema.string;

/**
 * The tool catalog of the Dash MCP server (platform free). Nothing here re-implements server logic:
 * <ul>
 *   <li>writes and most reads call the <b>token API</b> ({@link TokenApiV1}) with a synthesized request, so validation,
 *       deny list, guardrails, dual control and owner permissions exist exactly once;</li>
 *   <li>status, players and plugins read the {@link DashReadApi};</li>
 *   <li>files go through {@link McpFiles}, tickets through {@link McpPlatform}.</li>
 * </ul>
 * Every tool names the {@link ApiScope} a token needs and the panel permissions its owner needs; the call pipeline
 * ({@link McpService}) checks both before the executor runs.
 */
public final class McpStandardTools {

    /** How long {@code run_console_command} waits for output before it answers (tests shorten it). */
    static volatile long commandOutputWaitMillis = 1000L;

    private McpStandardTools() {
    }

    private static final Map<String, Object> NO_ARGS = object(props());

    private static Map<String, Object> reason(String what) {
        return string(what, 1, TokenApiV1.MAX_REASON);
    }

    private static Map<String, Object> optionalReason() {
        return string("Optional note for the audit log and for guardrails that ask for a reason.", 1, TokenApiV1.MAX_REASON);
    }

    private static Map<String, Object> player() {
        return string("Exact Minecraft player name.", 1, 32);
    }

    // ------------------------------------------------------------------ catalog

    /** Tools that feature modules add at start-up (before the MCP service is built); appended after the standard ones. */
    private static final java.util.concurrent.CopyOnWriteArrayList<McpTool> EXTRA_TOOLS = new java.util.concurrent.CopyOnWriteArrayList<>();

    /** Adds (or replaces, by name) an extra tool. Call it before the panel creates its MCP service. */
    public static void registerExtra(McpTool tool) {
        EXTRA_TOOLS.removeIf(existing -> existing.name().equals(tool.name()));
        EXTRA_TOOLS.add(tool);
    }

    public static void unregisterExtra(String name) {
        EXTRA_TOOLS.removeIf(existing -> existing.name().equals(name));
    }

    public static List<McpTool> all() {
        List<McpTool> tools = new ArrayList<>();
        // ---- status
        tools.add(new McpTool("get_server_status", "Server status",
                "Current state of the Minecraft server: software and version, uptime, online and maximum players, TPS and MSPT, memory, "
                        + "CPU load, loaded chunks, entity count, number of worlds and plugins. Read-only. Start here to judge whether the server is healthy.",
                NO_ARGS, true, false, true, ApiScope.READ_STATUS, List.of("dash.web.stats.read", "dash.web.plugins.read"),
                (c, a) -> serverStatus(c)));
        tools.add(new McpTool("get_performance_history", "Performance history",
                "Recent performance samples (oldest first): tps, mspt, heap use, cpu load, chunks, entities. Use it to see whether lag is "
                        + "recent or constant. Read-only.",
                object(props("points", integer("How many of the newest samples to return (one sample is about one minute apart).", 1, 240, 60L))),
                true, false, true, ApiScope.READ_STATUS, List.of("dash.web.stats.read"), McpStandardTools::performanceHistory));
        tools.add(new McpTool("list_plugins", "Installed plugins",
                "Plugins (Bukkit) or mods (Fabric, Forge) loaded on the server with name, version, enabled flag and authors. Read-only.",
                NO_ARGS, true, false, true, ApiScope.READ_STATUS, List.of("dash.web.plugins.read"), (c, a) -> listPlugins(c)));
        // ---- console
        tools.add(new McpTool("read_console", "Read the console",
                "Newest console lines (oldest first) with a sequence number each. Passwords, tokens and addresses are masked. Use `after` "
                        + "with the `lastSeq` of a previous call to read only new lines. `level` and `contains` filter inside the window of `lines`. Read-only.",
                object(props(
                        "lines", integer("How many of the newest lines to return.", 1, 200, 50L),
                        "after", integer("Only lines with a sequence number above this value (0 = from the start of the buffer).", 0, Long.MAX_VALUE / 2, 0L),
                        "level", choice("Only lines of this level.", null, "INFO", "WARN", "ERROR", "CMD"),
                        "contains", string("Only lines containing this text (case-insensitive).", 1, 100))),
                true, false, true, ApiScope.READ_CONSOLE, List.of("dash.web.console.read"), McpStandardTools::readConsole));
        tools.add(new McpTool("run_console_command", "Run a console command",
                "Runs one command as the server console, in Minecraft syntax without the leading slash. NOT allowed for tokens, whatever the "
                        + "scopes: stop, restart, reload, op, deop, ban-ip, pardon-ip, whitelist off, permission plugins and dash. The panel's guardrails apply "
                        + "(they can refuse the command or ask for an approval by another operator: then tell the human). The command runs "
                        + "asynchronously: this tool waits about a second and returns the lines printed meanwhile; a slow command prints later, "
                        + "so call read_console with `after` = the returned consoleSeq. Prefer the dedicated tools (kick_player, ban_player ...) when one fits.",
                object(props("command", string("The command without the leading slash, for example: say Backup in 5 minutes", 1, 256),
                        "reason", optionalReason()), "command"),
                false, true, false, ApiScope.WRITE_CONSOLE, List.of("dash.web.console.command"), McpStandardTools::runCommand));
        // ---- players
        tools.add(new McpTool("list_players", "Online players",
                "All players who are online now: name, world, game mode, level, health, operator flag, first and last seen, playtime. IP addresses are never included. Read-only.",
                NO_ARGS, true, false, true, ApiScope.READ_PLAYERS, List.of("dash.web.players.read"), (c, a) -> listPlayers(c)));
        tools.add(new McpTool("get_player_profile", "Player profile",
                "Profile of one player, online or known offline: world, game mode, level, health, operator flag, first seen, last seen, playtime. Read-only.",
                object(props("player", string("Player name (case-insensitive) or UUID.", 1, 64)), "player"),
                true, false, true, ApiScope.READ_PLAYERS, List.of("dash.web.players.read"), McpStandardTools::playerProfile));
        tools.add(new McpTool("list_whitelist", "Whitelist",
                "Whether the whitelist is on and the names on it. Read-only.",
                NO_ARGS, true, false, true, ApiScope.READ_PLAYERS, List.of("dash.web.players.read"),
                (c, a) -> v1(c, "GET", "/whitelist", "", null)));
        tools.add(new McpTool("kick_player", "Kick a player",
                "Disconnects an online player. A reason is required; the player sees it and it is written to the audit log. Fails when the player is not online.",
                object(props("player", player(), "reason", reason("Why the player is kicked (shown to the player).")), "player", "reason"),
                false, true, false, ApiScope.WRITE_PLAYERS, List.of("dash.web.players.kick"),
                (c, a) -> playerAction(c, "kick", a)));
        tools.add(new McpTool("ban_player", "Ban a player",
                "Bans a player by name (and kicks them if online). A reason is required and is written to the audit log. Reversible with unban_player.",
                object(props("player", player(), "reason", reason("Why the player is banned.")), "player", "reason"),
                false, true, false, ApiScope.WRITE_PLAYERS, List.of("dash.web.players.ban"),
                (c, a) -> playerAction(c, "ban", a)));
        tools.add(new McpTool("unban_player", "Unban a player",
                "Removes a player's ban. A reason is required and is written to the audit log.",
                object(props("player", player(), "reason", reason("Why the ban is lifted.")), "player", "reason"),
                false, false, true, ApiScope.WRITE_PLAYERS, List.of("dash.web.players.ban"),
                (c, a) -> playerAction(c, "unban", a)));
        tools.add(new McpTool("whitelist_add", "Add to the whitelist",
                "Adds a player to the whitelist. A reason is required and is written to the audit log.",
                object(props("player", player(), "reason", reason("Why the player is allowed in.")), "player", "reason"),
                false, false, true, ApiScope.WRITE_PLAYERS, List.of("dash.web.whitelist.manage"),
                (c, a) -> playerAction(c, "whitelist/add", a)));
        tools.add(new McpTool("whitelist_remove", "Remove from the whitelist",
                "Removes a player from the whitelist (they can no longer join while the whitelist is on). A reason is required and is written to the audit log.",
                object(props("player", player(), "reason", reason("Why the player is removed.")), "player", "reason"),
                false, true, true, ApiScope.WRITE_PLAYERS, List.of("dash.web.whitelist.manage"),
                (c, a) -> playerAction(c, "whitelist/remove", a)));
        // ---- guardian, diagnosis, autopilot
        tools.add(new McpTool("guardian_lookup", "Guardian block log of a player",
                "What a player did to blocks in the last hours according to the Guardian log (break, place, container actions with world, position and block), "
                        + "plus the suspicion summary when Guardian has one. Read-only.",
                object(props("player", player(),
                        "hours", integer("How many hours back to look.", 1, 720, 24L),
                        "limit", integer("Maximum number of log rows.", 1, 200, 50L)), "player"),
                true, false, true, ApiScope.READ_GUARDIAN, List.of("dash.web.guardian.read"), McpStandardTools::guardianLookup));
        tools.add(new McpTool("get_diagnosis", "Intelligence diagnosis",
                "The current Intelligence/Autopilot diagnosis: what is wrong, how sure the engine is, evidence and the planned fix. `brief` is a headline only, "
                        + "`card` adds the last action and queued approvals, `full` adds factors, evidence, plan and journal. Read-only.",
                object(props("view", choice("How much detail to return.", "card", "brief", "card", "full"))),
                true, false, true, ApiScope.READ_INTELLIGENCE, List.of("dash.web.intelligence.read"),
                (c, a) -> autopilot(c, "/intelligence/diagnosis", a)));
        tools.add(new McpTool("autopilot_status", "Autopilot status",
                "State of the Autopilot: mode, settings, the headline finding, queued approvals (with their journal_id) and the journal. `view` as in get_diagnosis. Read-only.",
                object(props("view", choice("How much detail to return.", "card", "brief", "card", "full"))),
                true, false, true, ApiScope.READ_INTELLIGENCE, List.of("dash.web.intelligence.read"),
                (c, a) -> autopilot(c, "/autopilot", a)));
        tools.add(new McpTool("autopilot_stats", "Autopilot learning statistics",
                "How often the Autopilot was right and how often people rejected or undid it: counts and rates in total, per diagnosis type and culprit kind, "
                        + "over 30 and 90 days with a trend, plus a suggested AUTO confidence threshold with the numbers and reasoning behind it "
                        + "(or 'not enough data yet'). The suggestion is advice only; nothing is changed. Contains no names, secrets or log text. Read-only.",
                NO_ARGS, true, false, true, ApiScope.READ_INTELLIGENCE, List.of("dash.web.intelligence.read"),
                (c, a) -> v1(c, "GET", "/autopilot", "view=stats", null)));
        tools.add(new McpTool("autopilot_rules_list", "Autopilot custom rules",
                "The custom 'if this then that' rules of the Autopilot: condition (log pattern, diagnosis type or TPS/memory threshold), what the rule does "
                        + "(notify only, propose an action for approval, or run one action under the normal policy), whether it is on, how often it fired and when "
                        + "last, plus the limits and example presets. Rules never bypass the Autopilot guardrails. Read-only.",
                NO_ARGS, true, false, true, ApiScope.READ_INTELLIGENCE, List.of("dash.web.intelligence.read"),
                (c, a) -> v1(c, "GET", "/autopilot", "view=rules", null)));
        tools.add(autopilotAct("autopilot_approve", "Approve an Autopilot action", "approve",
                "Approves a queued Autopilot action by its journal_id: the engine then performs the planned change (for example restoring or quarantining a plugin, restarting). "
                        + "Only approve what you or a human reviewed in autopilot_status.", true));
        tools.add(autopilotAct("autopilot_reject", "Reject an Autopilot action", "reject",
                "Rejects a queued Autopilot action by its journal_id; nothing is changed on the server.", false));
        tools.add(autopilotAct("autopilot_undo", "Undo an Autopilot action", "undo",
                "Reverts an Autopilot action that was already executed (restores what it changed) by its journal_id.", true));
        // ---- operations
        tools.add(new McpTool("get_lag_diagnosis", "Lag diagnosis",
                "The result of the lag detective: why the server lags (or that it does not), with the suspects ranked by impact and confidence, a plain explanation and a recommended "
                        + "action for each, and the facts behind it (TPS and MSPT, chunks, entities, spark profile when spark is installed). `view` = latest (default) or history "
                        + "(the last 20 diagnoses, newest first, without details); `id` returns one older diagnosis. It never starts a diagnosis: a person starts one with the button on "
                        + "the Lag detective page, so the answer may be old (check `time`). Read-only.",
                object(props("view", choice("What to return.", "latest", "latest", "history"),
                        "id", string("Id of one diagnosis from the history.", 1, 40))),
                true, false, true, ApiScope.READ_STATUS, List.of("dash.web.lag.read"), (c, a) -> dash.lag.LagDetectiveModule.mcpDiagnosis(a)));
        tools.add(new McpTool("maintenance_status", "Maintenance mode status",
                "Whether the server is in maintenance mode (whitelist on, maintenance text in the server list, players without the bypass right kept out), since when, who switched it on, "
                        + "when it ends by itself and how many staff and other players are online. Read-only; a person turns maintenance mode on or off in the panel or the console.",
                NO_ARGS, true, false, true, ApiScope.READ_STATUS, List.of("dash.web.maintenance.read"), (c, a) -> dash.maintenance.MaintenanceModule.mcpStatus()));
        // ---- community
        tools.add(new McpTool("list_whitelist_applications", "Whitelist applications",
                "The whitelist applications from the public form: name, status (pending, approved, rejected), times, who decided, whether the name was verified at Mojang. "
                        + "The answers of the applicants are not included. Read-only; a person approves or rejects in the panel.",
                object(props("status", choice("Only applications with this status.", null, "pending", "approved", "rejected"),
                        "limit", integer("How many to return (1-100, default 50).", 1, 100, 50L))),
                true, false, true, ApiScope.READ_PLAYERS, List.of("dash.web.applications.read"), (c, a) -> dash.community.WhitelistApplyModule.mcpList(a)));
        tools.add(new McpTool("list_appeals", "Ban appeals",
                "The ban appeals from the public appeal page: name, status (open, unbanned, rejected, not_banned, duplicate, cooldown), the ban reason and who banned at the time of the appeal, "
                        + "and who decided. The texts the players wrote are not included. Read-only; a person decides in the panel.",
                object(props("status", choice("Only appeals with this status.", null, "open", "unbanned", "rejected", "not_banned", "duplicate", "cooldown"),
                        "limit", integer("How many to return (1-100, default 50).", 1, 100, 50L))),
                true, false, true, ApiScope.READ_PLAYERS, List.of("dash.web.appeals.read"), (c, a) -> dash.community.AppealsModule.mcpList(a)));
        tools.add(new McpTool("chat_suspicious_players", "Suspicious chat players",
                "Players the chat moderation module scores as suspicious (blocked messages, automatic mutes, rapid joins in the last 7 days; the score fades with time), highest first, with the "
                        + "score (0-100), level, counts and the time of the last hit. Read-only. Contains player names: treat it as moderation data.",
                object(props("min_score", integer("Only players with at least this score.", 0, 100, 1L),
                        "limit", integer("How many players to return.", 1, 100, 25L),
                        "search", string("Only names that contain this text.", 1, 40))),
                true, false, true, ApiScope.READ_PLAYERS, List.of("dash.web.chatmod.read"), (c, a) -> dash.chatmod.ChatTools.suspiciousPlayers(a)));
        tools.add(new McpTool("chat_recent_hits", "Recent chat moderation hits",
                "The newest entries of the chat moderation log: when, which player, which rule or protection (word, link, invite, ip, repeat, flood, caps, similar, mute, muted, join), the action "
                        + "taken and the offending message text. Optional filters: category, text in player name, rule or message. Read-only. Contains players' messages: treat it as personal data.",
                object(props("limit", integer("How many entries to return.", 1, 100, 25L),
                        "category", string("Only this category, for example WORD or LINK.", 1, 12),
                        "player", string("Only entries whose player name, rule or message contains this text.", 1, 40))),
                true, false, true, ApiScope.READ_PLAYERS, List.of("dash.web.chatmod.read"), (c, a) -> dash.chatmod.ChatTools.recentHits(a)));
        tools.add(new McpTool("gdpr_data_summary", "Data held about a player",
                "How many rows each data store of the server holds about one player (profile, sessions with addresses, chat moderation log, Guardian logs and cases, tickets, audit entries, "
                        + "support cases, panel account, ban list and whitelist). Counts only: no content and no name in the answer, the player is identified by a pseudonym token. "
                        + "Read-only, and only tokens owned by the main admin work. Exports and erasures are done by a person on the GDPR tool page.",
                object(props("player", string("Minecraft name or UUID of the player.", 1, 40)), "player"),
                true, false, true, ApiScope.READ_PLAYERS, List.of("dash.web.gdpr.read"), (c, a) -> dash.gdpr.GdprModule.mcpSummary(c, a)));
        // ---- backups
        tools.add(new McpTool("list_backups", "List backups",
                "The server backups with name, time and size, newest first. Read-only.",
                NO_ARGS, true, false, true, ApiScope.READ_BACKUPS, List.of("dash.web.backups.read"),
                (c, a) -> v1(c, "GET", "/backups", "", null)));
        tools.add(new McpTool("create_backup", "Create a backup",
                "Starts a backup of the server in the background (it can take minutes and uses disk space; old backups are removed by the retention setting). "
                        + "Check list_backups afterwards. Guardrails of the panel apply.",
                object(props("reason", optionalReason())),
                false, false, false, ApiScope.WRITE_BACKUPS, List.of("dash.web.backups.create"),
                (c, a) -> v1(c, "POST", "/backups", "", reasonBody(a))));
        // ---- files
        tools.add(new McpTool("list_files", "List files",
                "Lists a folder of the server (name, type, size, modified time; at most 200 entries). Paths are relative to the server folder with forward slashes. "
                        + "The panel's own data, keys and secret files are not shown. Read-only.",
                object(props("path", string("Folder relative to the server folder; empty = the server folder itself.", 0, 300))),
                true, false, true, ApiScope.READ_FILES, List.of("dash.web.files.read"), McpStandardTools::listFiles));
        tools.add(new McpTool("read_file", "Read a text file",
                "Reads a text file of the server, for example logs/latest.log, server.properties or a plugin config. Only text files; at most 65536 bytes per call "
                        + "(page through larger files with `offset` and the returned nextOffset). Secrets (passwords, tokens, keys) in the text are masked. "
                        + "The panel's own data, key files and secret files cannot be read. Read-only.",
                object(props("path", string("File relative to the server folder, with forward slashes.", 1, 300),
                        "offset", integer("Byte offset to start at.", 0, Long.MAX_VALUE / 2, 0L),
                        "max_bytes", integer("Maximum bytes to return.", 1, McpFiles.MAX_READ, (long) McpFiles.DEFAULT_READ)), "path"),
                true, false, true, ApiScope.READ_FILES, List.of("dash.web.files.read"), McpStandardTools::readFile));
        // ---- audit
        tools.add(new McpTool("get_audit_log", "Audit log",
                "The panel's audit log (who did what, including actions through the API and MCP), newest first, paged. `query` filters by text. Read-only.",
                object(props("limit", integer("Rows per page.", 1, 100, 25L),
                        "offset", integer("Rows to skip.", 0, 1_000_000L, 0L),
                        "query", string("Only entries containing this text.", 1, 80))),
                true, false, true, ApiScope.READ_AUDIT, List.of("dash.web.audit.read"), McpStandardTools::auditLog));
        // ---- tickets
        tools.add(new McpTool("list_tickets", "List tickets",
                "Staff tickets and notes, newest first, with status, priority, author, target player and a short excerpt. Read-only.",
                object(props("status", choice("Only tickets with this status.", null, "open", "reviewing", "waiting_player", "resolved", "dismissed"),
                        "limit", integer("Maximum number of tickets.", 1, 50, 20L))),
                true, false, true, ApiScope.READ_TICKETS, List.of("dash.web.stats.read"), McpStandardTools::listTickets));
        tools.add(new McpTool("create_ticket", "Create a ticket",
                "Creates a staff ticket (for example to hand a finding to a human). It starts as open and is attributed to the token owner (via MCP).",
                object(props("title", string("Short title.", 1, 160),
                        "body", string("Details: what was found, evidence, what a human should do.", 1, 4000),
                        "priority", choice("Priority.", "normal", "low", "normal", "high", "urgent"),
                        "player", string("Player this ticket is about (optional).", 1, 32)), "title", "body"),
                false, false, false, ApiScope.WRITE_TICKETS, List.of("dash.web.stats.read"), McpStandardTools::createTicket));
        // ---- offsite backups (module "offsite")
        tools.addAll(dash.offsite.OffsiteMcpTools.tools());
        tools.addAll(EXTRA_TOOLS);
        return List.copyOf(tools);
    }

    /** Read-only resources: fixed addresses that run a read tool. */
    public static List<McpResource> resources() {
        return List.of(
                new McpResource("dash://server/status", "Server status", "Health, version, TPS and players.", "get_server_status", Map.of()),
                new McpResource("dash://players/online", "Online players", "Everyone online right now.", "list_players", Map.of()),
                new McpResource("dash://console/recent", "Recent console", "The newest 50 console lines.", "read_console",
                        McpJson.obj("lines", 50L)),
                new McpResource("dash://autopilot/status", "Autopilot status", "Autopilot state, findings and queued approvals.",
                        "autopilot_status", McpJson.obj("view", "card")),
                new McpResource("dash://backups", "Backups", "Existing backups.", "list_backups", Map.of()));
    }

    private static McpTool autopilotAct(String name, String title, String verb, String description, boolean destructive) {
        return new McpTool(name, title, description,
                object(props("journal_id", JsonSchema.pattern(string("The journal_id of the entry, from autopilot_status.", 1, 64), "^[A-Za-z0-9_-]{1,64}$"),
                        "reason", optionalReason()), "journal_id"),
                false, destructive, false, ApiScope.WRITE_AUTOPILOT, List.of(AutopilotApi.WRITE_PERMISSION),
                (c, a) -> {
                    Map<String, Object> body = new LinkedHashMap<>();
                    body.put("journal_id", a.get("journal_id"));
                    if (a.get("reason") != null) {
                        body.put("reason", a.get("reason"));
                    }
                    return v1(c, "POST", "/autopilot/" + verb, "", body);
                });
    }

    // ------------------------------------------------------------------ executors: token API

    private static McpResult playerAction(McpToolContext c, String verb, Map<String, Object> a) {
        String name = (String) a.get("player");
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("reason", a.get("reason"));
        if (verb.startsWith("whitelist/")) {
            body.put("player", name);
            return v1(c, "POST", "/" + verb, "", body);
        }
        return v1(c, "POST", "/players/" + enc(name) + "/" + verb, "", body);
    }

    private static Map<String, Object> reasonBody(Map<String, Object> a) {
        Map<String, Object> body = new LinkedHashMap<>();
        if (a.get("reason") != null) {
            body.put("reason", a.get("reason"));
        }
        return body;
    }

    private static McpResult guardianLookup(McpToolContext c, Map<String, Object> a) {
        return v1(c, "GET", "/guardian/lookup", query("player", a.get("player"), "hours", a.get("hours"), "limit", a.get("limit")), null);
    }

    private static McpResult auditLog(McpToolContext c, Map<String, Object> a) {
        return v1(c, "GET", "/audit", query("limit", a.get("limit"), "offset", a.get("offset"), "q", a.get("query")), null);
    }

    private static McpResult autopilot(McpToolContext c, String path, Map<String, Object> a) {
        String view = a.get("view") instanceof String s ? s : "card";
        String q = switch (view) {
            case "brief" -> "brief=1";
            case "full" -> "";
            default -> "view=card";
        };
        return v1(c, "GET", path, q, null);
    }

    private static McpResult readConsole(McpToolContext c, Map<String, Object> a) {
        long lines = number(a, "lines", 50L);
        String level = a.get("level") instanceof String s ? s : null;
        String contains = a.get("contains") instanceof String s ? s.toLowerCase(java.util.Locale.ROOT) : null;
        boolean filtering = level != null || contains != null;
        McpResult raw = v1(c, "GET", "/console", query("lines", filtering ? 200L : lines, "after", a.get("after")), null);
        if (raw.error() || !filtering || raw.structured() == null) {
            return raw;
        }
        List<Object> kept = new ArrayList<>();
        for (Object line : McpJson.asArray(raw.structured().get("lines")) == null ? List.of()
                : McpJson.asArray(raw.structured().get("lines"))) {
            Map<String, Object> row = McpJson.asObject(line);
            if (row == null) {
                continue;
            }
            if (level != null && !level.equalsIgnoreCase(String.valueOf(row.get("level")))) {
                continue;
            }
            if (contains != null && !String.valueOf(row.get("text")).toLowerCase(java.util.Locale.ROOT).contains(contains)) {
                continue;
            }
            kept.add(row);
        }
        if (kept.size() > lines) {
            kept = new ArrayList<>(kept.subList(kept.size() - (int) lines, kept.size()));
        }
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("count", (long) kept.size());
        out.put("lastSeq", raw.structured().get("lastSeq"));
        out.put("lines", kept);
        return McpResult.okJson(out);
    }

    private static McpResult runCommand(McpToolContext c, Map<String, Object> a) {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("command", a.get("command"));
        if (a.get("reason") != null) {
            body.put("reason", a.get("reason"));
        }
        McpResult sent = v1(c, "POST", "/console/command", "", body);
        if (sent.error() || sent.structured() == null) {
            return sent;
        }
        long seq = number(sent.structured(), "consoleSeq", 0L);
        List<Object> output = new ArrayList<>();
        try {
            long deadline = System.currentTimeMillis() + Math.max(0L, commandOutputWaitMillis);
            boolean seen = false;
            while (System.currentTimeMillis() < deadline) {
                Thread.sleep(100L);
                if (hasOutput(c, seq)) {
                    if (!seen) {
                        seen = true;
                        deadline = Math.min(deadline, System.currentTimeMillis() + 200L);
                    }
                }
            }
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
        }
        long last = seq;
        for (TokenApiBackend.ConsoleLine line : c.services().backend().consoleTail(seq, 50)) {
            if ("CMD".equals(line.level())) {
                continue;
            }
            output.add(McpJson.obj("seq", line.seq(), "level", line.level(), "text", AiRedactor.redact(line.text(), 1000)));
            last = Math.max(last, line.seq());
        }
        Map<String, Object> result = new LinkedHashMap<>(sent.structured());
        result.put("output", output);
        result.put("lastSeq", last);
        result.put("message", output.isEmpty()
                ? "The command was sent; it printed nothing yet. Call read_console with after=" + seq + " to see later output."
                : "The command was sent. Lines printed meanwhile are in \"output\"; call read_console with after=" + last + " for more.");
        return McpResult.okJson(result);
    }

    private static boolean hasOutput(McpToolContext c, long afterSeq) {
        for (TokenApiBackend.ConsoleLine line : c.services().backend().consoleTail(afterSeq, 5)) {
            if (!"CMD".equals(line.level())) {
                return true;
            }
        }
        return false;
    }

    // ------------------------------------------------------------------ executors: read API

    private static DashReadApi readApi(McpToolContext c) {
        return c.services().readApi() == null ? null : c.services().readApi().get();
    }

    private static final McpResult NOT_READY = McpResult.error("The server is not ready yet. Try again in a moment.");

    private static McpResult serverStatus(McpToolContext c) {
        DashReadApi api = readApi(c);
        if (api == null) {
            return NOT_READY;
        }
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("server", McpJson.parse(ReadApiHandler.render(api.server())));
        out.put("performance", McpJson.parse(ReadApiHandler.render(api.performance())));
        out.put("worlds", (long) api.worlds().size());
        out.put("plugins", (long) api.extensions().size());
        return McpResult.okJson(out);
    }

    private static McpResult performanceHistory(McpToolContext c, Map<String, Object> a) {
        DashReadApi api = readApi(c);
        if (api == null) {
            return NOT_READY;
        }
        List<Object> samples = new ArrayList<>();
        for (PerformanceSnapshot sample : api.performanceHistory((int) number(a, "points", 60L))) {
            samples.add(McpJson.parse(ReadApiHandler.render(sample)));
        }
        return McpResult.okJson(McpJson.obj("count", (long) samples.size(), "samples", samples));
    }

    private static McpResult listPlugins(McpToolContext c) {
        DashReadApi api = readApi(c);
        if (api == null) {
            return NOT_READY;
        }
        List<Object> plugins = new ArrayList<>();
        for (ExtensionSnapshot extension : api.extensions()) {
            plugins.add(McpJson.parse(ReadApiHandler.render(extension)));
        }
        return McpResult.okJson(McpJson.obj("count", (long) plugins.size(), "plugins", plugins));
    }

    private static McpResult listPlayers(McpToolContext c) {
        DashReadApi api = readApi(c);
        if (api == null) {
            return NOT_READY;
        }
        List<Object> players = new ArrayList<>();
        for (PlayerSnapshot player : api.players()) {
            players.add(McpJson.parse(ReadApiHandler.render(player)));
        }
        return McpResult.okJson(McpJson.obj("count", (long) players.size(), "players", players));
    }

    private static McpResult playerProfile(McpToolContext c, Map<String, Object> a) {
        DashReadApi api = readApi(c);
        if (api == null) {
            return NOT_READY;
        }
        String id = ((String) a.get("player")).trim();
        Optional<PlayerSnapshot> found;
        try {
            found = api.player(UUID.fromString(id));
        } catch (IllegalArgumentException notAUuid) {
            if (!InputRules.isPlayerName(id)) {
                return McpResult.error("The value is neither a UUID nor a valid player name.");
            }
            found = api.playerByName(id);
        }
        if (found.isEmpty()) {
            return McpResult.error("Unknown player.");
        }
        return McpResult.okJson(McpJson.asObject(McpJson.parse(ReadApiHandler.render(found.get()))));
    }

    // ------------------------------------------------------------------ executors: files and tickets

    private static McpFiles files(McpToolContext c) {
        McpPlatform platform = c.services().platform();
        return new McpFiles(platform.serverRoot(), platform.panelDataDir());
    }

    private static McpResult listFiles(McpToolContext c, Map<String, Object> a) {
        String path = a.get("path") instanceof String s ? s : "";
        try {
            McpFiles.Listing listing = files(c).list(path);
            c.note().append("list path=").append(clean(listing.path()));
            List<Object> entries = new ArrayList<>();
            for (McpFiles.Entry entry : listing.entries()) {
                entries.add(McpJson.obj("name", entry.name(), "type", entry.directory() ? "directory" : "file",
                        "size", entry.size(), "modified", entry.modifiedEpochMillis()));
            }
            return McpResult.okJson(McpJson.obj("path", listing.path(), "count", (long) entries.size(),
                    "truncated", listing.truncated(), "entries", entries));
        } catch (McpFiles.Denied denied) {
            c.note().append("list refused path=").append(clean(path));
            return McpResult.error(denied.getMessage());
        }
    }

    private static McpResult readFile(McpToolContext c, Map<String, Object> a) {
        String path = (String) a.get("path");
        try {
            McpFiles.FileText file = files(c).read(path, number(a, "offset", 0L), (int) number(a, "max_bytes", McpFiles.DEFAULT_READ));
            c.note().append("read path=").append(clean(file.path())).append(" bytes=").append(file.bytesRead());
            Map<String, Object> out = new LinkedHashMap<>();
            out.put("path", file.path());
            out.put("size", file.size());
            out.put("offset", file.offset());
            out.put("bytesRead", (long) file.bytesRead());
            out.put("truncated", file.truncated());
            if (file.truncated()) {
                out.put("nextOffset", file.nextOffset());
            }
            out.put("text", file.text());
            return McpResult.okJson(out);
        } catch (McpFiles.Denied denied) {
            c.note().append("read refused path=").append(clean(path));
            return McpResult.error(denied.getMessage());
        }
    }

    private static McpResult listTickets(McpToolContext c, Map<String, Object> a) {
        String status = a.get("status") instanceof String s ? s : "";
        List<Object> rows = new ArrayList<>();
        for (McpPlatform.TicketRow row : c.services().platform().tickets(status, (int) number(a, "limit", 20L))) {
            rows.add(McpJson.obj("id", row.id(), "type", row.type(), "status", row.status(), "priority", row.priority(),
                    "author", row.author(), "title", row.title(), "player", row.target(),
                    "createdAt", row.createdAtEpochMillis(), "excerpt", row.excerpt()));
        }
        return McpResult.okJson(McpJson.obj("count", (long) rows.size(), "tickets", rows));
    }

    private static McpResult createTicket(McpToolContext c, Map<String, Object> a) {
        String player = a.get("player") instanceof String s ? s : "";
        if (!player.isEmpty() && !InputRules.isPlayerName(player)) {
            return McpResult.error("\"player\" must be a valid player name.");
        }
        String priority = a.get("priority") instanceof String s ? s : "normal";
        String title = (String) a.get("title");
        c.note().append("ticket title=").append(clean(title));
        TokenApiBackend.Outcome outcome = c.services().platform().createTicket(title, (String) a.get("body"), priority, player,
                c.owner() + " (via MCP)");
        return outcome.ok() ? McpResult.okJson(McpJson.obj("ok", true, "message", outcome.message()))
                : McpResult.error(outcome.message());
    }

    // ------------------------------------------------------------------ plumbing

    /** Calls an endpoint of the token API as the caller and turns its answer into a tool result. */
    static McpResult v1(McpToolContext c, String method, String path, String query, Map<String, Object> body) {
        String json = body == null ? "" : McpJson.write(body);
        TokenApiV1.Response response = c.services().tokenApi().handle(new TokenApiV1.Request(method, path, query, json,
                body == null ? "" : "application/json", c.key(), c.clientIp(), c.note()));
        Map<String, Object> parsed = null;
        try {
            parsed = McpJson.parseObject(response.body());
        } catch (McpJson.ParseException ignored) {
            // not JSON: shown as text below
        }
        if (response.status() >= 200 && response.status() < 300) {
            return parsed != null ? McpResult.okJson(parsed) : McpResult.ok(response.body());
        }
        String code = parsed != null && parsed.get("error") != null ? String.valueOf(parsed.get("error")) : "error";
        String message = parsed != null && parsed.get("message") != null ? String.valueOf(parsed.get("message")) : "The request failed.";
        return McpResult.error(message + " [" + code + ", HTTP " + response.status() + "]");
    }

    private static String query(Object... pairs) {
        StringBuilder out = new StringBuilder();
        for (int i = 0; i + 1 < pairs.length; i += 2) {
            if (pairs[i + 1] == null) {
                continue;
            }
            if (out.length() > 0) {
                out.append('&');
            }
            out.append(pairs[i]).append('=').append(enc(String.valueOf(pairs[i + 1] instanceof Double d && d == Math.rint(d)
                    ? (Object) (long) d.doubleValue() : pairs[i + 1])));
        }
        return out.toString();
    }

    /** Percent-encoding of every byte except unreserved characters; a space becomes %20 (never '+'). */
    static String enc(String value) {
        StringBuilder out = new StringBuilder();
        for (byte b : value.getBytes(StandardCharsets.UTF_8)) {
            int c = b & 0xFF;
            if ((c >= 'A' && c <= 'Z') || (c >= 'a' && c <= 'z') || (c >= '0' && c <= '9') || c == '-' || c == '_' || c == '.' || c == '~') {
                out.append((char) c);
            } else {
                out.append('%').append(Character.toUpperCase(Character.forDigit(c >> 4, 16)))
                        .append(Character.toUpperCase(Character.forDigit(c & 15, 16)));
            }
        }
        return out.toString();
    }

    static long number(Map<String, Object> args, String key, long fallback) {
        Object value = args.get(key);
        return value instanceof Number n ? n.longValue() : fallback;
    }

    private static String clean(String value) {
        return value == null ? "" : value.replaceAll("\\p{Cntrl}", " ");
    }
}
