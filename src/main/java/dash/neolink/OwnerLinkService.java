package dash.neolink;

import dash.feature.FeatureHost;
import dash.mfa.TwoFactorPolicy;
import dash.mfa.TwoFactorService;
import dash.sessions.SessionAccess;

/**
 * Makes and ends the link between the main admin and a NeoDash user. Making it needs all of this: the main admin, a session
 * that did not come through NeoDash, the current password and (when set up) the second step. Ending it needs the main admin;
 * from a session that came through NeoDash the password as well. Platform free.
 */
public final class OwnerLinkService {
    private final OwnerLinkStore store;
    private final TwoFactorService twoFactor;
    private final SessionAccess sessions;
    private final FeatureHost host;

    public OwnerLinkService(OwnerLinkStore store, TwoFactorService twoFactor, SessionAccess sessions, FeatureHost host) {
        this.store = store;
        this.twoFactor = twoFactor;
        this.sessions = sessions;
        this.host = host;
    }

    /** How a session was opened. {@code UNKNOWN} never counts as a normal sign-in. */
    public enum Origin { DIRECT, NEODASH, UNKNOWN }

    public static Origin originOf(SessionAccess sessions, String user, String sessionId) {
        if (sessions == null || user == null || sessionId == null || sessionId.isBlank()) {
            return Origin.UNKNOWN;
        }
        for (SessionAccess.Entry entry : sessions.list(user)) {
            if (sessionId.equals(entry.id())) {
                return entry.bridge() ? Origin.NEODASH : Origin.DIRECT;
            }
        }
        return Origin.UNKNOWN;
    }

    public Origin originOf(String user, String sessionId) {
        return originOf(sessions, user, sessionId);
    }

    /** What stops this session from linking at all (before a password is asked for), or null. */
    public String problemBeforeLinking(String user, String sessionId) {
        if (!isMainAdmin(user)) {
            return "not_main";
        }
        if (originOf(user, sessionId) != Origin.DIRECT) {
            return "session";
        }
        if (!host.configBoolean("bridge.enabled", true)) {
            return "bridge_off";
        }
        TwoFactorService.Directory accounts = twoFactor.directory();
        if (!twoFactor.usable() || twoFactor.standing(user, accounts.roleOf(user), false) == TwoFactorPolicy.Standing.ENFORCED) {
            return "second_step";
        }
        return store.ownerLink() != null ? "already" : null;
    }

    /** Null when the accounts are linked now, otherwise a reason key (nothing changed). */
    public String link(String user, String sessionId, String neoUser, String password, String code, String ip) {
        String problem = problemBeforeLinking(user, sessionId);
        if (problem == null && candidate(neoUser) == null) {
            problem = "account";
        }
        if (problem == null) {
            problem = confirmPerson(user, password, code, ip);
        }
        if (problem == null) {
            problem = store.linkOwner(user, neoUser);
        }
        if (problem != null) {
            host.audit("MAIN_ADMIN_LINK_REFUSED", "neodash_user=" + shorten(neoUser) + " reason=" + problem, user, ip);
            return problem;
        }
        host.audit("MAIN_ADMIN_LINKED", "neodash_user=" + neoUser + " main_admin=" + store.getMainAdmin()
                + " deleted_account=" + neoUser, user, ip);
        AccountMerge.run(host, sessions, twoFactor, neoUser, user, ip);
        if (sessions != null) {
            String name = OwnerLink.displayName(neoUser);
            sessions.devices().securityNote(user, "neodash-link", name, ip, "Main admin account linked with NeoDash",
                    "The NeoDash user " + name + " now signs in as the main admin of this panel.");
        }
        return null;
    }

    /** Null when the link is gone, otherwise a reason key. The password matters only for a session from NeoDash. */
    public String unlink(String user, String sessionId, String password, String ip) {
        OwnerLink link = store.ownerLink();
        String problem = !isMainAdmin(user) ? "not_main" : link == null ? "not_linked" : null;
        if (problem == null && originOf(user, sessionId) != Origin.DIRECT) {
            problem = confirmPassword(user, password, ip);
        }
        if (problem == null) {
            problem = store.unlinkOwner(user);
        }
        if (problem != null) {
            host.audit("MAIN_ADMIN_UNLINK_REFUSED", "reason=" + problem, user, ip);
            return problem;
        }
        host.audit("MAIN_ADMIN_UNLINKED", "neodash_user=" + link.neoUser() + " main_admin=" + link.owner(), user, ip);
        if (sessions != null) {
            for (SessionAccess.Entry entry : sessions.list(user)) {
                if (entry.bridge()) {
                    sessions.revoke(entry.id());
                }
            }
            String name = OwnerLink.displayName(link.neoUser());
            sessions.devices().securityNote(user, "neodash-unlink", name, ip, "Main admin account no longer linked with NeoDash",
                    "The NeoDash user " + name + " can no longer sign in as the main admin of this panel.");
        }
        return null;
    }

    private boolean isMainAdmin(String user) {
        return user != null && !user.isBlank() && user.equals(store.getMainAdmin());
    }

    public OwnerLinkStore.Candidate candidate(String neoUser) {
        for (OwnerLinkStore.Candidate c : store.ownerLinkCandidates()) {
            if (c.name().equals(neoUser)) {
                return c;
            }
        }
        return null;
    }

    private String confirmPassword(String user, String password, String ip) {
        if (twoFactor.confirmOwnPassword(user, password, ip)) {
            return null;
        }
        return twoFactor.passwordLocked(user) ? "locked" : "password";
    }

    /** Current password, then the second step. Both count wrong attempts and lock for a while. */
    private String confirmPerson(String user, String password, String code, String ip) {
        String problem = confirmPassword(user, password, ip);
        if (problem != null) {
            return problem;
        }
        String ticket = twoFactor.beginLogin(user);
        if (ticket == null) {
            return null;
        }
        return switch (twoFactor.submitCode(ticket, code == null ? "" : code.trim(), ip).status()) {
            case OK -> null;
            case LOCKED -> "code_locked";
            default -> "code";
        };
    }

    private static String shorten(String text) {
        String t = text == null ? "" : text;
        return t.length() > 64 ? t.substring(0, 64) : t;
    }
}
