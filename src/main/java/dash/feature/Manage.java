package dash.feature;

import dash.feature.FeatureModule.RouteHandler;

/**
 * Who may switch the community tools on and change them: the main admin, and every admin (right {@code dash.web.settings.write})
 * unless the main admin reserved it. One place, so the setup and the settings pages always agree.
 */
public final class Manage {
    /** Off = only the main admin. On from the start. */
    public static final String KEY = "public-site.admins-may-setup";
    public static final String PERMISSION = "dash.web.settings.write";

    private Manage() {
    }

    public static boolean may(FeatureHost host, String user) {
        return host != null && user != null && !user.isBlank()
                && (host.isMainAdmin(user) || host.configBoolean(KEY, true) && host.hasPermission(user, PERMISSION));
    }

    public static boolean may(FeatureRequest r) {
        return r.isMainAdmin() || may(r.host(), r.user());
    }

    /** A handler that only runs for these people; everybody else gets the same answer as from a main admin route. */
    public static RouteHandler guard(RouteHandler handler) {
        return r -> {
            if (!may(r)) {
                r.host().audit("FEATURE_BLOCKED", "path=" + r.path() + " reason=admin_required", r.user(), r.clientIp());
                return FeatureResponse.error(403, "Your account may not change these settings.");
            }
            return handler.handle(r);
        };
    }
}
