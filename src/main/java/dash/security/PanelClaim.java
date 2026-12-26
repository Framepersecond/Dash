package dash.security;

import java.util.Collection;

/**
 * Decides whether a panel has an owner. A panel is claimed only by a person who registered with a code handed out in
 * the game (or an account that such an owner let in). Accounts that NeoDash sign-on creates never claim a panel: they
 * prove access to NeoDash, not ownership of this server.
 */
public final class PanelClaim {
    /** One stored account: {@code bridge} = created by NeoDash sign-on, {@code fullAdmin} = may manage users and settings. */
    public record Account(String name, boolean bridge, boolean fullAdmin) {
    }

    private PanelClaim() {
    }

    /**
     * @param mainAdmin     the stored main admin, may be blank
     * @param transferredTo the account a main admin handed the panel to, may be blank
     */
    public static boolean claimed(String mainAdmin, String transferredTo, Collection<Account> accounts) {
        boolean anyLocal = false;
        boolean bridgeOwner = false;
        for (Account account : accounts) {
            if (!account.bridge()) {
                if (account.fullAdmin()) {
                    return true;
                }
                anyLocal = true;
            } else if (mainAdmin != null && account.name().equalsIgnoreCase(mainAdmin.trim())) {
                bridgeOwner = true;
            }
        }
        // A NeoDash account may own the panel only when an owner transferred it. Panels from before the transfer marker
        // existed still have the previous owner's local account next to it.
        return bridgeOwner && (anyLocal || mainAdmin.trim().equalsIgnoreCase(transferredTo == null ? "" : transferredTo.trim()));
    }

    /** Role of the first account: the code decides who may claim, so an invite for a lower role cannot. */
    public static boolean codeMayClaim(String codeRole) {
        return codeRole == null || codeRole.isBlank() || "ADMIN".equalsIgnoreCase(codeRole.trim());
    }
}
