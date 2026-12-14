package dash.qol;

import java.util.List;

/**
 * What the quality-of-life modules (bulk player actions, scheduled announcements, console history) need from the server
 * software. Installed by the platform through {@link Holder}; without one the modules answer "not available".
 *
 * <p>A {@code scope} names the server an operation is for. Single-server panels (Dash, ForgeDash, FabricDash) only know
 * the empty scope; NeoDash uses the server id and checks the per-server console right in {@link #allowsScope}.
 * Every method may block for a short, bounded time (the platform hops to the server thread) and never throws.
 */
public interface QolPlatform {

    /** Bulk action names, the same words the panel's single actions use. */
    String KICK = "kick";
    String WHITELIST_ADD = "whitelist_add";
    String WHITELIST_REMOVE = "whitelist_remove";
    String MESSAGE = "message";

    /**
     * The permission the panel's own single action needs ({@link #KICK}, {@link #WHITELIST_ADD}, {@link #WHITELIST_REMOVE},
     * {@link #MESSAGE}), so a bulk action can never do more than the single one. Null for an unknown action.
     */
    String permissionFor(String action);

    /** The name of the single action whose guardrails apply to {@code action} ("chat" for messages). */
    default String guardrailAction(String action) {
        return MESSAGE.equals(action) ? "chat" : action;
    }

    /** Servers {@code user} may act on; empty in single-server panels (there the scope is always empty). */
    default List<Scope> scopes(String user) {
        return List.of();
    }

    /** Whether {@code user} may act on {@code scope}; single-server panels accept only the empty scope. */
    default boolean allowsScope(String user, String scope) {
        return scope == null || scope.isEmpty();
    }

    /** Disconnects an online player with {@code reason}. */
    Result kick(String scope, String player, String reason);

    /** Adds the player to or removes the player from the whitelist (online or not). */
    Result whitelist(String scope, String player, boolean add);

    /** A private chat line to one online player. */
    Result message(String scope, String player, String text);

    /** A chat line to every player of the server. */
    Result broadcast(String scope, String text);

    /** One server of a multi-server panel. */
    record Scope(String id, String name) {
    }

    /** Outcome of one operation; {@code message} is a short English sentence for the operator. */
    record Result(boolean ok, String message) {
        public Result {
            message = message == null ? "" : message;
        }

        public static Result ok(String message) {
            return new Result(true, message);
        }

        public static Result fail(String message) {
            return new Result(false, message);
        }
    }

    final class Holder {
        private static volatile QolPlatform installed;

        private Holder() {
        }

        public static void install(QolPlatform platform) {
            installed = platform;
        }

        public static void uninstall(QolPlatform platform) {
            if (installed == platform) {
                installed = null;
            }
        }

        public static QolPlatform current() {
            return installed;
        }
    }
}
