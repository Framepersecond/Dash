package dash.qol;

import dash.feature.FeatureHost;
import dash.feature.FeatureModule;
import dash.feature.FeatureRequest;
import dash.feature.FeatureResponse;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * Bulk actions of the player list: whitelist add/remove, kick with a reason and a private message for up to
 * {@link QolRules#MAX_BULK_PLAYERS} players at once. Every request needs the permission of the panel's single action
 * ({@link QolPlatform#permissionFor}), passes the same guardrails, writes one audit entry per player and answers with a
 * result per player. The page script lives in {@link QolUi}.
 */
public final class PlayerBulkModule implements FeatureModule {
    public static final String ID = "player-bulk";
    /** Entry right (seeing the player list); the action's own right is checked per request. */
    public static final String PERMISSION = "dash.web.players.read";
    static final Set<String> ACTIONS = Set.of(QolPlatform.KICK, QolPlatform.WHITELIST_ADD, QolPlatform.WHITELIST_REMOVE, QolPlatform.MESSAGE);

    private volatile FeatureHost host;

    @Override
    public String id() {
        return ID;
    }

    @Override
    public String displayName() {
        return "Bulk player actions";
    }

    @Override
    public void onEnable(FeatureHost featureHost) {
        this.host = featureHost;
    }

    @Override
    public List<ApiEndpoint> apiEndpoints() {
        return List.of(ApiEndpoint.post("run", PERMISSION, this::run));
    }

    @Override
    public List<String> translations() {
        return List.of("Select", "selected", "Select all shown", "Clear selection", "Add to whitelist", "Remove from whitelist",
                "Kick", "Send message", "Reason (optional)", "Message", "Apply to the selected players?",
                "Bulk actions are not available.", "Choose at least one player.", "Too many players (limit 100).",
                "Unknown bulk action.", "Invalid player name.", "Player is not online.", "Done", "Failed",
                "Result of the bulk action", "Close", "Please enter a reason for this action.");
    }

    private FeatureResponse run(FeatureRequest r) {
        QolPlatform platform = QolPlatform.Holder.current();
        FeatureHost h = host != null ? host : r.host();
        if (platform == null || h == null) {
            return fail(503, "Bulk actions are not available.");
        }
        String action = r.param("action", "").trim().toLowerCase(Locale.ROOT);
        if (!ACTIONS.contains(action)) {
            return fail(400, "Unknown bulk action.");
        }
        String scope = ConsoleToolsModule.scopeOf(r);
        if (scope == null) {
            return fail(403, "You do not have access to this server.");
        }
        String permission = platform.permissionFor(action);
        if (permission == null || !r.can(permission)) {
            h.audit("ACCESS_DENIED", "bulk action=" + action + " required=" + permission + (scope.isEmpty() ? "" : " server=" + scope),
                    r.user(), r.clientIp());
            return fail(403, "You do not have permission for this.");
        }

        List<String> invalid = new ArrayList<>();
        List<String> players = QolRules.parsePlayers(r.param("players", ""), invalid);
        if (players.size() > QolRules.MAX_BULK_PLAYERS) {
            return fail(400, "Too many players (limit " + QolRules.MAX_BULK_PLAYERS + ").");
        }
        if (players.isEmpty() && invalid.isEmpty()) {
            return fail(400, "Choose at least one player.");
        }

        String reason = r.param("reason", "").trim();
        String text = r.param("text", "").trim();
        String problem = QolRules.textProblem(reason, QolRules.MAX_REASON, false);
        if (problem == null && QolPlatform.MESSAGE.equals(action)) {
            problem = QolRules.textProblem(text, QolRules.MAX_MESSAGE, true);
        }
        if (problem != null) {
            return fail(400, problem);
        }

        Map<String, String> params = new LinkedHashMap<>();
        params.put("player", players.isEmpty() ? "" : players.get(0));
        params.put("players", String.valueOf(players.size()));
        params.put("bulk", "true");
        if (!scope.isEmpty()) {
            params.put("server", scope);
        }
        FeatureHost.Guard guard = h.checkGuardrails(platform.guardrailAction(action), r.user(), reason, params);
        if (guard == null || !guard.allowed()) {
            String message = guard == null ? "The guardrails could not be checked, the action was not run." : guard.message();
            h.audit("ACTION_GUARDRAIL", "bulk action=" + action + " players=" + players.size() + " allowed=false", r.user(), r.clientIp());
            return FeatureResponse.json("{\"ok\":false,\"reasonRequired\":" + (guard != null && guard.reasonRequired())
                    + ",\"message\":" + FeatureResponse.quote(message) + "}").withStatus(guard != null && guard.reasonRequired() ? 428 : 403);
        }

        StringBuilder results = new StringBuilder("[");
        int done = 0;
        int failed = 0;
        for (String name : invalid) {
            appendResult(results, name, false, "Invalid player name.");
            failed++;
        }
        String auditAction = "BULK_" + action.toUpperCase(Locale.ROOT);
        String kickReason = reason.isEmpty() ? "Kicked by an admin" : reason;
        for (String player : players) {
            QolPlatform.Result result;
            try {
                result = switch (action) {
                    case QolPlatform.KICK -> platform.kick(scope, player, kickReason);
                    case QolPlatform.WHITELIST_ADD -> platform.whitelist(scope, player, true);
                    case QolPlatform.WHITELIST_REMOVE -> platform.whitelist(scope, player, false);
                    default -> platform.message(scope, player, text);
                };
            } catch (RuntimeException ex) {
                result = QolPlatform.Result.fail("The server did not answer.");
            }
            if (result == null) {
                result = QolPlatform.Result.fail("The server did not answer.");
            }
            if (result.ok()) {
                done++;
            } else {
                failed++;
            }
            StringBuilder detail = new StringBuilder("player=").append(player).append(" ok=").append(result.ok());
            if (!scope.isEmpty()) {
                detail.append(" server=").append(scope);
            }
            if (QolPlatform.KICK.equals(action)) {
                detail.append(" reason=").append(QolRules.auditText(kickReason, 120));
            } else if (QolPlatform.MESSAGE.equals(action)) {
                detail.append(" text=").append(QolRules.auditText(text, 120));
            }
            if (!reason.isEmpty() && !QolPlatform.KICK.equals(action)) {
                detail.append(" operator_reason=").append(QolRules.auditText(reason, 120));
            }
            if (!result.ok()) {
                detail.append(" error=").append(QolRules.auditText(result.message(), 80));
            }
            h.audit(auditAction, detail.toString(), r.user(), r.clientIp());
            appendResult(results, player, result.ok(), result.message());
        }
        results.append(']');
        return FeatureResponse.json("{\"ok\":true,\"action\":" + FeatureResponse.quote(action) + ",\"done\":" + done
                + ",\"failed\":" + failed + ",\"results\":" + results + "}");
    }

    private static void appendResult(StringBuilder out, String player, boolean ok, String message) {
        if (out.length() > 1) {
            out.append(',');
        }
        out.append("{\"player\":").append(FeatureResponse.quote(player)).append(",\"ok\":").append(ok)
                .append(",\"message\":").append(FeatureResponse.quote(message == null ? "" : message)).append('}');
    }

    private static FeatureResponse fail(int status, String message) {
        return FeatureResponse.json("{\"ok\":false,\"message\":" + FeatureResponse.quote(message) + "}").withStatus(status);
    }
}
