package dash.sessions;

import java.util.List;

/**
 * What the sessions page needs from the web server that owns the live sessions. The server installs one
 * implementation at start; the module reads it per request. Sessions are identified by an opaque public id that is
 * unrelated to the cookie token, so the id can safely appear in forms. Platform free.
 */
public interface SessionAccess {

    record Entry(String id, String user, String userAgent, String ip, long created, long lastSeen, long expires, boolean bridge) {
    }

    /** Active sessions of one user, newest first. */
    List<Entry> list(String user);

    /** Active sessions of everybody, grouped by user name order, newest first. */
    List<Entry> listAll();

    /** Ends one session; true when it existed. Takes effect on the next request, running polls included. */
    boolean revoke(String id);

    /** Ends every session of the user except {@code exceptId}; returns how many. */
    int revokeOthers(String user, String exceptId);

    /** Ends every session of the user; returns how many. */
    int revokeAll(String user);

    DeviceTracker devices();

    // ------------------------------------------------------------------ holder

    final class Holder {
        private static volatile SessionAccess installed;

        private Holder() {
        }

        public static void install(SessionAccess access) {
            installed = access;
        }

        public static void uninstall(SessionAccess access) {
            if (installed == access) {
                installed = null;
            }
        }

        public static SessionAccess current() {
            return installed;
        }
    }
}
