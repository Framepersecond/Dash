package dash.cmd;

import dash.feature.FeatureHost;
import dash.feature.FeatureModule;
import dash.feature.FeatureRegistry;

import java.nio.file.Path;
import java.util.Map;
import java.util.Optional;

/**
 * Looks up the services of the running panel for the in-game commands: modules (only while they are serving), the ticket
 * folder, and the same gate the web layer puts in front of a module action ({@link #runAction}). Platform free.
 */
public final class Svc {
    private Svc() {
    }

    /** The module with this id when it is installed and serving (not disabled, not failed). */
    public static <T extends FeatureModule> Optional<T> module(String id, Class<T> type) {
        FeatureRegistry registry = FeatureRegistry.current();
        if (registry == null) {
            return Optional.empty();
        }
        Optional<FeatureRegistry.Entry> entry = registry.entry(id);
        if (entry.isEmpty() || !entry.get().serving() || !type.isInstance(entry.get().module())) {
            return Optional.empty();
        }
        return Optional.of(type.cast(entry.get().module()));
    }

    public static boolean serving(String id) {
        FeatureRegistry registry = FeatureRegistry.current();
        if (registry == null) {
            return false;
        }
        Optional<FeatureRegistry.Entry> entry = registry.entry(id);
        return entry.isPresent() && entry.get().serving();
    }

    /** The panel data folder (where the ticket file lives), or null while the panel is not running. */
    public static Path dataDir() {
        FeatureHost host = PanelBridge.host();
        return host == null ? null : host.dataDir();
    }

    /** The outcome of a module action run from the game. */
    public record ActionOutcome(boolean ok, String message) {
    }

    /**
     * Runs a module action ({@code switches_toggle}, ...) with the same gate the web layer applies: the action must exist and
     * its module be serving, the panel account must hold the action's permission, main-admin-only actions need the main admin,
     * guarded actions pass the guardrails, and a {@code FEATURE_ACTION} audit entry is written. The request names the panel
     * account as user and "ingame" as the source address. The console has no panel account and is refused.
     */
    public static ActionOutcome runAction(Access access, String name, Map<String, String> params) {
        FeatureHost host = access.host();
        FeatureRegistry registry = FeatureRegistry.current();
        if (host == null || registry == null) {
            return new ActionOutcome(false, "The panel is not running.");
        }
        if (!access.linked()) {
            return new ActionOutcome(false, "This needs a panel account.");
        }
        FeatureRegistry.ActionBinding binding = registry.action(name);
        if (binding == null || binding.entry().state() == FeatureRegistry.State.DISABLED || !binding.entry().serving()) {
            return new ActionOutcome(false, "This feature is currently unavailable.");
        }
        FeatureModule.Action action = binding.action();
        String user = access.panelUser();
        if (!host.hasPermission(user, action.permission())) {
            host.audit("ACCESS_DENIED", "user=" + user + " path=ingame action=" + name + " required=" + action.permission(), user, "ingame");
            return new ActionOutcome(false, "You are not allowed to do this.");
        }
        if (action.mainAdminOnly() && !host.isMainAdmin(user)) {
            host.audit("FEATURE_BLOCKED", "module=" + binding.entry().id() + " action=" + name + " reason=main_admin_required", user, "ingame");
            return new ActionOutcome(false, "Only the main admin can do this.");
        }
        String reason = params.get("reason") == null ? "" : params.get("reason").trim();
        if (action.guarded()) {
            FeatureHost.Guard guard;
            try {
                guard = host.checkGuardrails(name, user, reason, params);
            } catch (RuntimeException ex) {
                guard = FeatureHost.Guard.deny("The guardrails could not be checked, the action was not run.");
            }
            if (guard == null || !guard.allowed()) {
                String message = guard == null ? "The guardrails could not be checked, the action was not run." : guard.message();
                host.audit("ACTION_GUARDRAIL", "action=" + name + " actor=" + user + " result=" + message, user, "ingame");
                return new ActionOutcome(false, message);
            }
        }
        dash.feature.FeatureRequest request = new dash.feature.FeatureRequest("POST", "/action", Map.of(), params, "", Map.of(), user,
                "ingame", host.isMainAdmin(user), host);
        FeatureModule.ActionResult result;
        try {
            result = action.handler().handle(request);
            if (result == null) {
                throw new IllegalStateException("handler returned no result");
            }
        } catch (Exception | LinkageError error) {
            String incident = registry.fail(binding.entry(), "action " + name, error);
            host.audit("FEATURE_ACTION", "module=" + binding.entry().id() + " action=" + name + " ok=false error=incident-" + incident
                    + " source=ingame player=" + access.actor().name(), user, "ingame");
            return new ActionOutcome(false, "The action failed (incident " + incident + "). See the server log.");
        }
        host.audit("FEATURE_ACTION", "module=" + binding.entry().id() + " action=" + name + " ok=" + result.ok()
                + (reason.isEmpty() ? "" : " reason=" + reason) + " source=ingame player=" + access.actor().name(), user, "ingame");
        return new ActionOutcome(result.ok(), result.message());
    }
}
