package dash.api;

import dash.ai.AiRedactor;
import dash.data.AutopilotEngine;
import dash.data.AutopilotModels;
import dash.feature.FeatureHost;
import dash.security.ConsoleCommandPolicy;
import dash.security.InputRules;
import dash.web.AutopilotApi;

import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.security.SecureRandom;
import java.util.ArrayList;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

/**
 * The endpoints of the API-token API below {@code /api/v1}: everything beyond the legacy read-only endpoints that
 * {@link ReadApiHandler} serves itself. Platform free; the platform enters only through {@link TokenApiBackend}.
 *
 * <h2>What every call goes through</h2>
 * <ol>
 *   <li>the caller authenticated with a {@code dash_pat_} token (done by {@link ReadApiHandler}: bearer, expiry,
 *       revocation, source address list, rate limit);</li>
 *   <li>the token's owner still exists;</li>
 *   <li>the endpoint's <b>scope</b> is on the token;</li>
 *   <li>the <b>owner's current permissions</b> allow the operation (so a demoted owner loses power at once);</li>
 *   <li>for writes: a JSON body of bounded size, strict validation, a reason where the panel asks for one, the
 *       Intelligence <b>guardrails</b> (reason, backup, maintenance hours, dual control) under the same action
 *       names as the panel;</li>
 *   <li>one audit entry naming the token ({@link #afterRequest}).</li>
 * </ol>
 * Responses never contain secrets: console and audit text goes through the redactor, token lists carry no hashes.
 */
public final class TokenApiV1 {

    public static final int MAX_BODY_BYTES = 16 * 1024;
    public static final int MAX_REASON = 200;
    private static final long DOWNLOAD_TICKET_MILLIS = 120_000L;
    private static final int MAX_TICKETS = 64;
    private static final long READ_AUDIT_INTERVAL_MILLIS = 300_000L;
    private static final long RATE_AUDIT_INTERVAL_MILLIS = 60_000L;
    private static final java.util.regex.Pattern BACKUP_NAME = java.util.regex.Pattern.compile("[A-Za-z0-9._-]{1,160}");
    private static final java.util.regex.Pattern JOURNAL_ID = java.util.regex.Pattern.compile("[A-Za-z0-9_-]{1,64}");
    private static final java.util.regex.Pattern TOKEN_ID = java.util.regex.Pattern.compile("[A-Za-z0-9_-]{4,40}");

    private final TokenApiBackend backend;
    private final ApiKeyStore store;
    private final SecureRandom random = new SecureRandom();
    private final Map<String, Ticket> tickets = new ConcurrentHashMap<>();
    private final Map<String, long[]> readAudits = new ConcurrentHashMap<>();
    private final Map<String, Long> rateAudits = new ConcurrentHashMap<>();

    public TokenApiV1(TokenApiBackend backend, ApiKeyStore store) {
        this.backend = backend;
        this.store = store;
    }

    // ------------------------------------------------------------------ types

    /** One request as {@link ReadApiHandler} hands it over. {@code path} is below {@code /api/v1}, no trailing slash. */
    public record Request(String method, String path, String rawQuery, String body, String contentType, ApiKey key,
            String clientIp, StringBuilder note) {
        public Request(String method, String path, String rawQuery, String body, String contentType, ApiKey key,
                String clientIp) {
            this(method, path, rawQuery, body, contentType, key, clientIp, new StringBuilder());
        }
    }

    /** Status, JSON body (or a file for a download) and a few headers. */
    public record Response(int status, String body, Map<String, String> headers, Path file, String fileName) {
        static Response json(int status, String body) {
            return new Response(status, body, Map.of(), null, null);
        }

        static Response file(Path file, String name) {
            return new Response(200, "", Map.of(), file, name);
        }

        Response with(String header, String value) {
            Map<String, String> copy = new LinkedHashMap<>(headers);
            copy.put(header, value);
            return new Response(status, body, copy, file, fileName);
        }
    }

    private record Ticket(String keyId, String owner, String name, long expiresAt) {
    }

    @FunctionalInterface
    private interface Handler {
        Response run(Request request, String[] segments);
    }

    private record Route(Set<String> methods, ApiScope scope, List<String> permissions, Handler handler) {
    }

    // ------------------------------------------------------------------ entry points

    /** The endpoints and scopes of a token, for {@code GET /api/v1}. */
    public String indexJson(ApiKey key, String apiVersion) {
        List<String> scopes = new ArrayList<>();
        for (ApiScope scope : ApiScope.values()) {
            if (key.scopes().contains(scope)) {
                scopes.add(scope.id());
            }
        }
        List<String> endpoints = new ArrayList<>();
        addEndpoints(endpoints, key, ApiScope.READ_STATUS, "GET /status", "GET /server", "GET /performance",
                "GET /performance/history", "GET /worlds", "GET /extensions");
        addEndpoints(endpoints, key, ApiScope.READ_PLAYERS, "GET /players", "GET /players/{uuid|name}", "GET /whitelist");
        addEndpoints(endpoints, key, ApiScope.READ_CONSOLE, "GET /console?lines=&after=");
        addEndpoints(endpoints, key, ApiScope.READ_GUARDIAN, "GET /guardian/lookup?player=&hours=&limit=");
        addEndpoints(endpoints, key, ApiScope.READ_INTELLIGENCE, "GET /intelligence/diagnosis", "GET /autopilot");
        addEndpoints(endpoints, key, ApiScope.READ_BACKUPS, "GET /backups");
        addEndpoints(endpoints, key, ApiScope.READ_AUDIT, "GET /audit?limit=&offset=&q=");
        addEndpoints(endpoints, key, ApiScope.WRITE_CONSOLE, "POST /console/command");
        addEndpoints(endpoints, key, ApiScope.WRITE_PLAYERS, "POST /players/{name}/kick", "POST /players/{name}/ban",
                "POST /players/{name}/unban", "POST /whitelist/add", "POST /whitelist/remove");
        addEndpoints(endpoints, key, ApiScope.WRITE_AUTOPILOT, "POST /autopilot/approve", "POST /autopilot/reject",
                "POST /autopilot/undo", "POST /autopilot/run-now");
        addEndpoints(endpoints, key, ApiScope.WRITE_BACKUPS, "POST /backups", "POST /backups/{name}/download-link");
        addEndpoints(endpoints, key, ApiScope.WRITE_SETTINGS, "GET /settings", "POST /settings");
        addEndpoints(endpoints, key, ApiScope.ADMIN_TOKENS, "GET /tokens", "POST /tokens/{id}/revoke");
        return ApiJson.object()
                .field("api", "dash")
                .field("version", apiVersion)
                .field("token", key.label())
                .field("owner", key.owner())
                .strings("scopes", scopes)
                .strings("endpoints", endpoints)
                .end();
    }

    private static void addEndpoints(List<String> out, ApiKey key, ApiScope scope, String... endpoints) {
        if (key.hasScope(scope)) {
            for (String endpoint : endpoints) {
                int space = endpoint.indexOf(' ');
                out.add(endpoint.substring(0, space) + " " + ReadApiHandler.BASE_PATH + endpoint.substring(space + 1));
            }
        }
    }

    /**
     * Scope and owner-permission check for the endpoints {@link ReadApiHandler} serves itself (status, server,
     * players ...). Null when allowed, otherwise the answer to send.
     */
    public Response authorize(ApiKey key, ApiScope scope, List<String> permissions) {
        if (!key.isToken()) {
            return key.hasScope(scope) ? null : forbiddenScope(scope);
        }
        if (!backend.userExists(key.owner())) {
            revokeOwner(key.owner());
            return error(401, "unauthorized", "A valid API token is required.");
        }
        if (!key.hasScope(scope)) {
            return forbiddenScope(scope);
        }
        if (scope.mainAdminOnly() && !backend.isMainAdmin(key.owner())) {
            return error(403, "forbidden", "This scope needs the main admin as the token owner.");
        }
        for (String permission : permissions) {
            if (!backend.hasPermission(key.owner(), permission)) {
                return error(403, "owner_permission_missing",
                        "The owner of this token no longer has the right " + permission + ".");
            }
        }
        return null;
    }

    private static Response forbiddenScope(ApiScope scope) {
        return error(403, "forbidden", "This key lacks the scope " + scope.id() + ".");
    }

    /** Handles a request to one of the token endpoints. Never throws for bad input. */
    public Response handle(Request r) {
        ApiKey key = r.key();
        if (!key.isToken()) {
            return error(403, "token_required",
                    "This endpoint needs an API token (dash_pat_...), not a read-only API key.");
        }
        String[] segments = segmentsOf(r.path());
        if (segments == null) {
            return error(404, "not_found", "Unknown endpoint.");
        }
        Route route = route(segments);
        if (route == null) {
            return error(404, "not_found", "Unknown endpoint.");
        }
        if (!route.methods().contains(r.method())) {
            return error(405, "method_not_allowed", "Use " + String.join(" or ", route.methods()) + " for this endpoint.")
                    .with("Allow", String.join(", ", route.methods()));
        }
        if (route.scope() != null) {
            Response denied = authorize(key, route.scope(), route.permissions());
            if (denied != null) {
                return denied;
            }
        } else if (!backend.userExists(key.owner())) {
            // the handler authorizes per method; the owner check must not depend on that
            revokeOwner(key.owner());
            return error(401, "unauthorized", "A valid API token is required.");
        }
        if ("POST".equals(r.method())) {
            String type = r.contentType() == null ? "" : r.contentType().toLowerCase(Locale.ROOT);
            if (!r.body().isBlank() && !type.startsWith("application/json")) {
                return error(415, "unsupported_media_type", "Send the body as application/json.");
            }
        }
        try {
            return route.handler().run(r, segments);
        } catch (ApiJsonIn.BadJson bad) {
            return error(400, "bad_request", bad.getMessage());
        }
    }

    /**
     * Audit entry for a finished request. Writes and refusals are audited every time; successful reads once per
     * token every five minutes with a counter (a polling dashboard would otherwise flood the audit log).
     */
    public void afterRequest(Request r, int status, String note) {
        ApiKey key = r.key();
        if (key == null || !key.isToken()) {
            return;
        }
        String method = r.method();
        boolean read = "GET".equals(method) || "HEAD".equals(method);
        String path = clean(r.path(), 120);
        String base = "API token " + ApiKeyStore.auditLabel(key) + " method=" + method + " path=" + path + " status=" + status;
        String extra = note == null || note.isBlank() ? "" : " " + clean(note, 300);
        if (status == 429) {
            long now = System.currentTimeMillis();
            Long last = rateAudits.get(key.id());
            if (last == null || now - last > RATE_AUDIT_INTERVAL_MILLIS) {
                rateAudits.put(key.id(), now);
                audit("API_RATE_LIMITED", base, key.owner(), r.clientIp());
            }
        } else if (!read) {
            audit("API_WRITE", base + extra, key.owner(), r.clientIp());
        } else if (status == 401 || status == 403 || status == 409 || status == 428) {
            audit("API_DENIED", base + extra, key.owner(), r.clientIp());
        } else if (status < 400) {
            long now = System.currentTimeMillis();
            long[] state = readAudits.computeIfAbsent(key.id(), k -> new long[] {0L, 0L});
            synchronized (state) {
                state[1]++;
                if (now - state[0] >= READ_AUDIT_INTERVAL_MILLIS) {
                    long count = state[1];
                    state[0] = now;
                    state[1] = 0;
                    audit("API_READ", base + " calls=" + count, key.owner(), r.clientIp());
                }
            }
        }
    }

    /** Audit for an event that is not a request (token created, revoked ...). */
    public void auditEvent(String action, String detail, String actor, String ip) {
        audit(action, detail, actor, ip);
    }

    private void audit(String action, String detail, String actor, String ip) {
        try {
            backend.audit(action, detail, actor, ip);
        } catch (RuntimeException ignored) {
            // Auditing must never break a response.
        }
    }

    /** Short-lived single-use download. Null when the ticket is unknown, expired or no longer allowed. */
    public Response download(String ticketId, String clientIp) {
        Ticket ticket = ticketId == null ? null : tickets.remove(ticketId);
        if (ticket == null || System.currentTimeMillis() > ticket.expiresAt()) {
            return error(404, "not_found", "This download link is unknown or has expired.");
        }
        Optional<ApiKey> key = store.find(ticket.keyId());
        if (key.isEmpty() || !key.get().isUsable(System.currentTimeMillis())
                || !key.get().hasScope(ApiScope.WRITE_BACKUPS)
                || !backend.userExists(ticket.owner())
                || !backend.hasPermission(ticket.owner(), "dash.web.backups.read")
                || !ApiIpRules.allows(key.get().allowedSources(), clientIp)) {
            return error(403, "forbidden", "This download is no longer allowed.");
        }
        Optional<Path> file = backend.backupFile(ticket.name());
        if (file.isEmpty()) {
            return error(404, "not_found", "The backup no longer exists.");
        }
        audit("API_BACKUP_DOWNLOAD", "API token " + ApiKeyStore.auditLabel(key.get()) + " backup=" + clean(ticket.name(), 100),
                ticket.owner(), clientIp);
        return Response.file(file.get(), ticket.name());
    }

    // ------------------------------------------------------------------ routing

    private static String[] segmentsOf(String path) {
        String trimmed = path == null ? "" : path;
        while (trimmed.startsWith("/")) {
            trimmed = trimmed.substring(1);
        }
        if (trimmed.isEmpty() || trimmed.length() > 300) {
            return null;
        }
        String[] raw = trimmed.split("/", -1);
        if (raw.length > 4) {
            return null;
        }
        String[] decoded = new String[raw.length];
        for (int i = 0; i < raw.length; i++) {
            try {
                decoded[i] = URLDecoder.decode(raw[i].replace("+", "%2B"), StandardCharsets.UTF_8);
            } catch (IllegalArgumentException ex) {
                return null;
            }
            if (decoded[i].isEmpty() || decoded[i].indexOf('/') >= 0 || decoded[i].indexOf('\\') >= 0
                    || InputRules.hasControlChars(decoded[i])) {
                return null;
            }
        }
        return decoded;
    }

    private Route route(String[] s) {
        String first = s[0].toLowerCase(Locale.ROOT);
        int n = s.length;
        switch (first) {
            case "console":
                if (n == 1) {
                    return new Route(Set.of("GET"), ApiScope.READ_CONSOLE, List.of("dash.web.console.read"), this::consoleTail);
                }
                if (n == 2 && "command".equalsIgnoreCase(s[1])) {
                    return new Route(Set.of("POST"), ApiScope.WRITE_CONSOLE, List.of("dash.web.console.command"), this::consoleCommand);
                }
                return null;
            case "players":
                if (n == 3) {
                    String verb = s[2].toLowerCase(Locale.ROOT);
                    return switch (verb) {
                        case "kick" -> new Route(Set.of("POST"), ApiScope.WRITE_PLAYERS, List.of("dash.web.players.kick"), this::kick);
                        case "ban" -> new Route(Set.of("POST"), ApiScope.WRITE_PLAYERS, List.of("dash.web.players.ban"), this::ban);
                        case "unban" -> new Route(Set.of("POST"), ApiScope.WRITE_PLAYERS, List.of("dash.web.players.ban"), this::unban);
                        default -> null;
                    };
                }
                return null;
            case "whitelist":
                if (n == 1) {
                    return new Route(Set.of("GET"), ApiScope.READ_PLAYERS, List.of("dash.web.players.read"), this::whitelistList);
                }
                if (n == 2 && ("add".equalsIgnoreCase(s[1]) || "remove".equalsIgnoreCase(s[1]))) {
                    return new Route(Set.of("POST"), ApiScope.WRITE_PLAYERS, List.of("dash.web.whitelist.manage"), this::whitelistChange);
                }
                return null;
            case "guardian":
                return n == 2 && "lookup".equalsIgnoreCase(s[1])
                        ? new Route(Set.of("GET"), ApiScope.READ_GUARDIAN, List.of("dash.web.guardian.read"), this::guardianLookup) : null;
            case "intelligence":
                return n == 2 && "diagnosis".equalsIgnoreCase(s[1])
                        ? new Route(Set.of("GET"), ApiScope.READ_INTELLIGENCE, List.of("dash.web.intelligence.read"), this::autopilotStatus) : null;
            case "autopilot":
                if (n == 1) {
                    return new Route(Set.of("GET"), ApiScope.READ_INTELLIGENCE, List.of("dash.web.intelligence.read"), this::autopilotStatus);
                }
                if (n == 2) {
                    String verb = s[1].toLowerCase(Locale.ROOT);
                    if (verb.equals("approve") || verb.equals("reject") || verb.equals("undo") || verb.equals("run-now")) {
                        return new Route(Set.of("POST"), ApiScope.WRITE_AUTOPILOT, List.of(AutopilotApi.WRITE_PERMISSION), this::autopilotAct);
                    }
                }
                return null;
            case "backups":
                if (n == 1) {
                    // GET lists, POST creates: two routes behind one path.
                    return new Route(Set.of("GET", "POST"), null, List.of(), this::backupsRoot);
                }
                if (n == 3 && "download-link".equalsIgnoreCase(s[2])) {
                    return new Route(Set.of("POST"), ApiScope.WRITE_BACKUPS,
                            List.of("dash.web.backups.create", "dash.web.backups.read"), this::downloadLink);
                }
                return null;
            case "audit":
                return n == 1 ? new Route(Set.of("GET"), ApiScope.READ_AUDIT, List.of("dash.web.audit.read"), this::auditRead) : null;
            case "settings":
                return n == 1 ? new Route(Set.of("GET", "POST"), ApiScope.WRITE_SETTINGS, List.of("dash.web.settings.write"), this::settings) : null;
            case "tokens":
                if (n == 1) {
                    return new Route(Set.of("GET"), ApiScope.ADMIN_TOKENS, List.of(), this::tokensList);
                }
                if (n == 3 && "revoke".equalsIgnoreCase(s[2])) {
                    return new Route(Set.of("POST"), ApiScope.ADMIN_TOKENS, List.of(), this::tokenRevoke);
                }
                return null;
            default:
                return null;
        }
    }

    // ------------------------------------------------------------------ console

    private Response consoleTail(Request r, String[] s) {
        int lines = intParam(r, "lines", 50, 1, 200);
        long after = longParam(r, "after", 0L);
        List<TokenApiBackend.ConsoleLine> tail = backend.consoleTail(after, lines);
        List<String> rendered = new ArrayList<>();
        long last = after;
        for (TokenApiBackend.ConsoleLine line : tail) {
            String text = line.text();
            if ("CMD".equals(line.level())) {
                // Recorded as "> command" and already masked; mask again so a stray secret can never leave.
                text = text.startsWith("> ") ? "> " + ConsoleCommandPolicy.maskForLog(text.substring(2))
                        : ConsoleCommandPolicy.maskForLog(text);
            }
            rendered.add(ApiJson.object().field("seq", line.seq()).field("time", line.timeEpochMillis())
                    .field("level", line.level()).field("text", AiRedactor.redact(text, 1000)).end());
            last = Math.max(last, line.seq());
        }
        return Response.json(200, ApiJson.object().field("count", rendered.size()).field("lastSeq", last)
                .raw("lines", ApiJson.array(rendered)).end());
    }

    private Response consoleCommand(Request r, String[] s) {
        Map<String, Object> body = ApiJsonIn.parseObject(r.body());
        String text = ApiJsonIn.string(body, "command");
        if (text == null) {
            return error(400, "bad_request", "The field \"command\" (string) is required.");
        }
        text = text.trim();
        while (text.startsWith("/")) {
            text = text.substring(1).trim();
        }
        String problem = ApiCommandDenyList.problem(text, backend.deniedCommandRoots());
        if (problem != null) {
            boolean invalid = problem.startsWith("Command ");
            r.note().append("command=").append(ConsoleCommandPolicy.maskForLog(clean(text, 200))).append(" refused");
            return invalid ? error(400, "bad_request", problem) : error(403, "command_denied", problem);
        }
        String extra = ConsoleCommandPolicy.requiredExtraPermission(text);
        if (extra != null && !backend.hasPermission(r.key().owner(), extra)) {
            r.note().append("command=").append(ConsoleCommandPolicy.maskForLog(clean(text, 200))).append(" missing=").append(extra);
            return error(403, "owner_permission_missing",
                    "The owner of this token lacks the additional right " + extra + " this command needs.");
        }
        String reason = reason(body, false);
        Response guard = guardrails(r, "command", reason, Map.of("cmd", text));
        if (guard != null) {
            return guard;
        }
        long head = backend.consoleHeadSeq();
        TokenApiBackend.Outcome outcome = backend.dispatchConsole(text, r.key().owner());
        r.note().append("command=").append(ConsoleCommandPolicy.maskForLog(clean(text, 200)));
        if (!outcome.ok()) {
            return error(409, "not_executed", outcome.message());
        }
        return Response.json(202, ApiJson.object().field("ok", true).field("queued", true)
                .field("consoleSeq", head)
                .field("message", "The command was sent. Read its output with GET /api/v1/console?after=" + head + ".").end());
    }

    // ------------------------------------------------------------------ players

    private String playerFrom(String[] s) {
        return InputRules.isPlayerName(s[1]) ? s[1] : null;
    }

    private Response kick(Request r, String[] s) {
        return playerAction(r, playerFrom(s), "kick", null);
    }

    private Response ban(Request r, String[] s) {
        return playerAction(r, playerFrom(s), "ban", null);
    }

    private Response unban(Request r, String[] s) {
        return playerAction(r, playerFrom(s), "unban", null);
    }

    private Response whitelistChange(Request r, String[] s) {
        Map<String, Object> body = ApiJsonIn.parseObject(r.body());
        String player = ApiJsonIn.string(body, "player");
        if (player == null || !InputRules.isPlayerName(player)) {
            return error(400, "bad_request", "The field \"player\" must be a valid player name.");
        }
        return playerAction(r, player, "add".equalsIgnoreCase(s[1]) ? "whitelist_add" : "whitelist_remove", body);
    }

    private Response playerAction(Request r, String player, String action, Map<String, Object> parsed) {
        if (player == null) {
            return error(400, "bad_request", "Invalid player name.");
        }
        Map<String, Object> body = parsed != null ? parsed : ApiJsonIn.parseObject(r.body());
        String reason = reason(body, true);
        if (reason == null) {
            return error(400, "reason_required", "The field \"reason\" (1 to " + MAX_REASON + " characters) is required.");
        }
        r.note().append("action=").append(action).append(" player=").append(player).append(" reason=").append(clean(reason, 100));
        Response guard = guardrails(r, action, reason, Map.of("player", player));
        if (guard != null) {
            return guard;
        }
        String actor = r.key().owner();
        TokenApiBackend.Outcome outcome = switch (action) {
            case "kick" -> backend.kick(player, reason, actor);
            case "ban" -> backend.ban(player, reason, actor);
            case "unban" -> backend.unban(player, actor);
            case "whitelist_add" -> backend.whitelist(player, true, actor);
            default -> backend.whitelist(player, false, actor);
        };
        if (!outcome.ok()) {
            return error(409, "not_executed", outcome.message());
        }
        return Response.json(200, ApiJson.object().field("ok", true).field("action", action).field("player", player)
                .field("message", outcome.message()).end());
    }

    private Response whitelistList(Request r, String[] s) {
        List<String> names = new ArrayList<>(backend.whitelistedNames());
        java.util.Collections.sort(names, String.CASE_INSENSITIVE_ORDER);
        return Response.json(200, ApiJson.object().field("enabled", backend.whitelistEnabled())
                .field("count", names.size()).strings("players", names).end());
    }

    // ------------------------------------------------------------------ guardian, autopilot

    private Response guardianLookup(Request r, String[] s) {
        String player = param(r, "player");
        if (player == null || !InputRules.isPlayerName(player)) {
            return error(400, "bad_request", "The parameter \"player\" must be a valid player name.");
        }
        int hours = intParam(r, "hours", 24, 1, 720);
        int limit = intParam(r, "limit", 50, 1, 200);
        return Response.json(200, backend.guardianLookupJson(player, hours, limit));
    }

    private Response autopilotStatus(Request r, String[] s) {
        AutopilotEngine engine = backend.autopilot().orElse(null);
        if (engine == null) {
            return error(503, "unavailable", "Autopilot is not running on this server.");
        }
        String view = AutopilotApi.viewFor(param(r, "brief"), param(r, "view"));
        boolean canWrite = r.key().hasScope(ApiScope.WRITE_AUTOPILOT);
        return Response.json(200, AutopilotApi.statusJson(engine, new AutopilotApi.Viewer(canWrite, false), view,
                backend.redactionList(), System.currentTimeMillis()));
    }

    private Response autopilotAct(Request r, String[] s) {
        AutopilotEngine engine = backend.autopilot().orElse(null);
        if (engine == null) {
            return error(503, "unavailable", "Autopilot is not running on this server.");
        }
        String verb = s[1].toLowerCase(Locale.ROOT);
        String owner = r.key().owner();
        Map<String, Object> body = ApiJsonIn.parseObject(r.body());
        String reason = reason(body, false);
        String action = switch (verb) {
            case "approve" -> AutopilotApi.ACTION_APPROVE;
            case "reject" -> AutopilotApi.ACTION_REJECT;
            case "undo" -> AutopilotApi.ACTION_UNDO;
            default -> AutopilotApi.ACTION_RUN_NOW;
        };
        String journalId = "";
        if (!"run-now".equals(verb)) {
            journalId = ApiJsonIn.string(body, "journal_id");
            if (journalId == null || !JOURNAL_ID.matcher(journalId).matches()) {
                return error(400, "bad_request", "The field \"journal_id\" must be the id of a journal entry.");
            }
            Optional<AutopilotModels.JournalEntry> entry = engine.entry(journalId);
            String rights = AutopilotApi.rightsProblem(action, entry.orElse(null),
                    backend.hasPermission(owner, "dash.web.files.write"),
                    backend.hasPermission(owner, "dash.web.plugins.manage"),
                    backend.hasPermission(owner, "dash.web.server.control"), reason != null);
            if (rights != null) {
                r.note().append("action=").append(action).append(" journal=").append(journalId).append(" refused");
                return AutopilotApi.REASON_REQUIRED.equals(rights) ? error(428, "reason_required", rights)
                        : error(403, "owner_permission_missing", rights);
            }
        }
        Map<String, String> params = new LinkedHashMap<>();
        params.put("journal_id", journalId);
        Response guard = guardrails(r, action, reason, params);
        if (guard != null) {
            return guard;
        }
        r.note().append("action=").append(action);
        if (!journalId.isEmpty()) {
            r.note().append(" journal=").append(journalId);
        }
        String message;
        boolean ok = true;
        try {
            switch (verb) {
                case "approve" -> {
                    AutopilotModels.ActionResult result = engine.approve(journalId, owner);
                    ok = result.ok();
                    message = result.message();
                }
                case "reject" -> {
                    AutopilotModels.ActionResult result = engine.reject(journalId, owner);
                    ok = result.ok();
                    message = result.message();
                }
                case "undo" -> {
                    AutopilotModels.ActionResult result = engine.undo(journalId, owner);
                    ok = result.ok();
                    message = result.message();
                }
                default -> message = backend.autopilotRunNow(owner);
            }
        } catch (RuntimeException ex) {
            return error(500, "internal_error", "The Autopilot action failed safely.");
        }
        if (!ok) {
            return error(409, "not_executed", AiRedactor.redact(message, 300));
        }
        return Response.json(200, ApiJson.object().field("ok", true).field("action", verb)
                .field("message", AiRedactor.redact(message, 300)).end());
    }

    // ------------------------------------------------------------------ backups

    private Response backupsRoot(Request r, String[] s) {
        boolean post = "POST".equals(r.method());
        Response denied = authorize(r.key(), post ? ApiScope.WRITE_BACKUPS : ApiScope.READ_BACKUPS,
                List.of(post ? "dash.web.backups.create" : "dash.web.backups.read"));
        if (denied != null) {
            return denied;
        }
        if (!post) {
            List<String> rows = new ArrayList<>();
            for (TokenApiBackend.BackupRow row : backend.backups()) {
                rows.add(ApiJson.object().field("name", row.name()).field("time", row.timeEpochMillis())
                        .field("sizeBytes", row.sizeBytes()).end());
            }
            return Response.json(200, ApiJson.object().field("count", rows.size()).raw("backups", ApiJson.array(rows)).end());
        }
        Map<String, Object> body = ApiJsonIn.parseObject(r.body());
        String reason = reason(body, false);
        Response guard = guardrails(r, "backup_create", reason, Map.of());
        if (guard != null) {
            return guard;
        }
        TokenApiBackend.Outcome outcome = backend.createBackup(r.key().owner());
        r.note().append("action=backup_create");
        if (!outcome.ok()) {
            return error(409, "not_executed", outcome.message());
        }
        return Response.json(202, ApiJson.object().field("ok", true).field("started", true)
                .field("message", outcome.message()).end());
    }

    private Response downloadLink(Request r, String[] s) {
        String name = s[1];
        if (!BACKUP_NAME.matcher(name).matches()) {
            return error(400, "bad_request", "Invalid backup name.");
        }
        boolean exists = backend.backups().stream().anyMatch(row -> row.name().equals(name));
        if (!exists) {
            return error(404, "not_found", "Unknown backup.");
        }
        long now = System.currentTimeMillis();
        tickets.values().removeIf(t -> now > t.expiresAt());
        if (tickets.size() >= MAX_TICKETS) {
            return error(429, "rate_limited", "Too many open download links. Use or wait for the existing ones.")
                    .with("Retry-After", "30");
        }
        byte[] raw = new byte[24];
        random.nextBytes(raw);
        String ticket = Base64.getUrlEncoder().withoutPadding().encodeToString(raw);
        tickets.put(ticket, new Ticket(r.key().id(), r.key().owner(), name, now + DOWNLOAD_TICKET_MILLIS));
        r.note().append("action=backup_download_link backup=").append(clean(name, 100));
        return Response.json(200, ApiJson.object().field("url", ReadApiHandler.BASE_PATH + "/backups/download/" + ticket)
                .field("expiresInSeconds", DOWNLOAD_TICKET_MILLIS / 1000L).field("singleUse", true).end());
    }

    // ------------------------------------------------------------------ audit

    private Response auditRead(Request r, String[] s) {
        int limit = intParam(r, "limit", 50, 1, 200);
        int offset = intParam(r, "offset", 0, 0, 1_000_000);
        String query = param(r, "q");
        if (query != null) {
            query = clean(query, 80);
        }
        List<String> rows = new ArrayList<>();
        for (TokenApiBackend.AuditRow row : backend.auditRows(limit, offset, query)) {
            rows.add(ApiJson.object().field("id", row.id()).field("time", row.timeEpochMillis())
                    .field("user", row.user()).field("action", row.action())
                    .field("details", AiRedactor.redact(row.details(), 500)).end());
        }
        int total = backend.auditCount(query);
        ApiJson json = ApiJson.object().field("total", total).field("limit", limit).field("offset", offset);
        if (offset + rows.size() < total) {
            json.field("nextOffset", offset + rows.size());
        } else {
            json.raw("nextOffset", "null");
        }
        return Response.json(200, json.raw("entries", ApiJson.array(rows)).end());
    }

    // ------------------------------------------------------------------ settings

    private Response settings(Request r, String[] s) {
        Map<String, String> safe = backend.safeSettings();
        if ("GET".equals(r.method())) {
            ApiJson values = ApiJson.object();
            for (Map.Entry<String, String> entry : safe.entrySet()) {
                values.field(entry.getKey(), AiRedactor.redact(entry.getValue(), 300));
            }
            return Response.json(200, ApiJson.object().raw("settings", values.end())
                    .strings("writable", new ArrayList<>(safe.keySet())).end());
        }
        Map<String, Object> body = ApiJsonIn.parseObject(r.body());
        String key = ApiJsonIn.string(body, "key");
        String value = ApiJsonIn.string(body, "value");
        if (key == null || !safe.containsKey(key)) {
            return error(400, "bad_request", "The field \"key\" must be one of: " + String.join(", ", safe.keySet()) + ".");
        }
        if (value == null || value.length() > 120 || InputRules.hasControlChars(value)) {
            return error(400, "bad_request", "The field \"value\" must be text of at most 120 characters.");
        }
        Response guard = guardrails(r, "set_" + key.replace('-', '_'), reason(body, false), Map.of("key", key));
        if (guard != null) {
            return guard;
        }
        r.note().append("setting=").append(key);
        TokenApiBackend.Outcome outcome = backend.setSafeSetting(key, value, r.key().owner());
        if (!outcome.ok()) {
            return error(409, "not_executed", outcome.message());
        }
        return Response.json(200, ApiJson.object().field("ok", true).field("key", key).field("message", outcome.message()).end());
    }

    // ------------------------------------------------------------------ token administration

    private Response tokensList(Request r, String[] s) {
        if (!backend.isMainAdmin(r.key().owner())) {
            return error(403, "forbidden", "Only the main admin can list all tokens.");
        }
        long now = System.currentTimeMillis();
        List<String> rows = new ArrayList<>();
        for (ApiKey key : store.list()) {
            if (!key.isToken()) {
                continue;
            }
            String state = key.revoked() ? "revoked" : key.isExpired(now) ? "expired" : "active";
            rows.add(ApiJson.object().field("id", key.id()).field("name", key.label()).field("owner", key.owner())
                    .field("prefix", key.displayPrefix()).field("state", state)
                    .strings("scopes", scopeIds(key))
                    .field("createdAt", key.createdAtEpochMillis())
                    .raw("expiresAt", key.expiresAtEpochMillis() == 0 ? "null" : Long.toString(key.expiresAtEpochMillis()))
                    .raw("lastUsedAt", key.lastUsedAtEpochMillis() == 0 ? "null" : Long.toString(key.lastUsedAtEpochMillis()))
                    .field("rateLimitPerMinute", key.rateLimitPerMinute())
                    .field("restrictedToAddresses", !key.allowedSources().isEmpty()).end());
        }
        return Response.json(200, ApiJson.object().field("count", rows.size()).raw("tokens", ApiJson.array(rows)).end());
    }

    private Response tokenRevoke(Request r, String[] s) {
        if (!backend.isMainAdmin(r.key().owner())) {
            return error(403, "forbidden", "Only the main admin can revoke other tokens.");
        }
        String id = s[1];
        if (!TOKEN_ID.matcher(id).matches()) {
            return error(400, "bad_request", "Invalid token id.");
        }
        Optional<ApiKey> target = store.find(id);
        if (target.isEmpty() || !target.get().isToken()) {
            return error(404, "not_found", "Unknown token.");
        }
        r.note().append("revoked=").append(ApiKeyStore.auditLabel(target.get()));
        try {
            boolean changed = store.revoke(id);
            return Response.json(200, ApiJson.object().field("ok", true).field("revoked", changed).end());
        } catch (java.io.IOException ex) {
            return error(500, "internal_error", "The token store could not be updated.");
        }
    }

    private static List<String> scopeIds(ApiKey key) {
        List<String> out = new ArrayList<>();
        for (ApiScope scope : ApiScope.values()) {
            if (key.scopes().contains(scope)) {
                out.add(scope.id());
            }
        }
        return out;
    }

    private void revokeOwner(String owner) {
        try {
            int revoked = store.revokeOwnedBy(owner);
            if (revoked > 0) {
                audit("API_TOKEN_REVOKED", "reason=owner_deleted owner=" + clean(owner, 64) + " tokens=" + revoked, "", null);
            }
        } catch (java.io.IOException ignored) {
            // the owner check fails closed on every request anyway
        }
    }

    // ------------------------------------------------------------------ helpers

    /** Guardrails of the panel; null when the action may go ahead, else the response to send. */
    private Response guardrails(Request r, String action, String reason, Map<String, String> params) {
        FeatureHost.Guard guard;
        try {
            guard = backend.checkGuardrails(action, r.key().owner(), reason == null ? "" : reason, params);
        } catch (RuntimeException ex) {
            return error(503, "guardrails_unavailable", "The guardrails could not be checked, nothing was done.");
        }
        if (guard.allowed()) {
            return null;
        }
        r.note().append("guardrail=").append(clean(guard.message(), 160));
        if (guard.reasonRequired()) {
            return error(428, "reason_required", "A guardrail requires an operator reason: send the field \"reason\".");
        }
        if (guard.message().startsWith("Dual control required")) {
            return error(409, "approval_required", guard.message());
        }
        return error(403, "guardrail_denied", guard.message());
    }

    /** The trimmed reason, or null when missing; throws no exception. A reason may not contain control characters. */
    private static String reason(Map<String, Object> body, boolean required) {
        String reason = ApiJsonIn.string(body, "reason");
        if (reason == null) {
            return null;
        }
        String clean = reason.replace("§", "").trim();
        if (clean.isEmpty() || clean.length() > MAX_REASON || InputRules.hasControlChars(clean)) {
            if (required || !clean.isEmpty()) {
                throw new ApiJsonIn.BadJson("The field \"reason\" must be 1 to " + MAX_REASON
                        + " characters without control characters.");
            }
            return null;
        }
        return clean;
    }

    private static String param(Request r, String name) {
        String query = r.rawQuery();
        if (query == null || query.isBlank()) {
            return null;
        }
        for (String pair : query.split("&")) {
            int eq = pair.indexOf('=');
            String key = eq < 0 ? pair : pair.substring(0, eq);
            if (key.equals(name)) {
                try {
                    String value = URLDecoder.decode(eq < 0 ? "" : pair.substring(eq + 1), StandardCharsets.UTF_8);
                    return value.length() > 200 || InputRules.hasControlChars(value) ? null : value;
                } catch (IllegalArgumentException ex) {
                    return null;
                }
            }
        }
        return null;
    }

    private static int intParam(Request r, String name, int fallback, int min, int max) {
        String raw = param(r, name);
        if (raw == null) {
            return fallback;
        }
        try {
            return Math.max(min, Math.min(max, Integer.parseInt(raw.trim())));
        } catch (NumberFormatException ex) {
            return fallback;
        }
    }

    private static long longParam(Request r, String name, long fallback) {
        String raw = param(r, name);
        if (raw == null) {
            return fallback;
        }
        try {
            return Math.max(0L, Long.parseLong(raw.trim()));
        } catch (NumberFormatException ex) {
            return fallback;
        }
    }

    /** One line of text safe for audit lines: no control characters, bounded. */
    static String clean(String value, int max) {
        if (value == null) {
            return "";
        }
        StringBuilder out = new StringBuilder(Math.min(value.length(), max));
        for (int i = 0; i < value.length() && out.length() < max; i++) {
            char c = value.charAt(i);
            out.append(Character.isISOControl(c) ? ' ' : c);
        }
        return out.toString().trim();
    }

    static Response error(int status, String code, String message) {
        return Response.json(status, ApiJson.object().field("error", code).field("message", message).end());
    }
}
