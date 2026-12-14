package dash.mfa;

import java.util.Collections;
import java.util.Locale;
import java.util.Set;
import java.util.TreeSet;

/**
 * "2FA required" policy, platform free. Set by the main admin: nobody, everybody, or the listed roles; a grace period
 * ends at {@code graceUntil} (epoch millis, 0 = no grace). Bridge (SSO) users are authenticated by NeoDash and are
 * exempt unless {@code exemptBridgeUsers} is switched off.
 */
public record TwoFactorPolicy(Mode mode, Set<String> roles, long graceUntil, boolean exemptBridgeUsers) {

    public enum Mode { OFF, ALL, ROLES }

    /** Where an account stands against the policy. */
    public enum Standing {
        /** The policy does not apply (or the user is exempt). */
        NOT_REQUIRED,
        /** Required and a method is set up. */
        SATISFIED,
        /** Required, no method yet, grace period still running. */
        GRACE,
        /** Required, no method, grace over: only the enrolment page is reachable. */
        ENFORCED
    }

    public static final TwoFactorPolicy OFF = new TwoFactorPolicy(Mode.OFF, Set.of(), 0L, true);

    public TwoFactorPolicy {
        Set<String> clean = new TreeSet<>();
        if (roles != null) {
            for (String role : roles) {
                if (role != null && !role.isBlank()) {
                    clean.add(role.trim().toUpperCase(Locale.ROOT));
                }
            }
        }
        roles = Collections.unmodifiableSet(clean);
        mode = mode == null ? Mode.OFF : mode;
    }

    public boolean appliesTo(String role) {
        return switch (mode) {
            case OFF -> false;
            case ALL -> true;
            case ROLES -> role != null && roles.contains(role.trim().toUpperCase(Locale.ROOT));
        };
    }

    public Standing standing(String role, boolean bridgeUser, boolean hasMethod, long nowMillis) {
        if (!appliesTo(role) || (bridgeUser && exemptBridgeUsers)) {
            return Standing.NOT_REQUIRED;
        }
        if (hasMethod) {
            return Standing.SATISFIED;
        }
        return nowMillis < graceUntil ? Standing.GRACE : Standing.ENFORCED;
    }
}
