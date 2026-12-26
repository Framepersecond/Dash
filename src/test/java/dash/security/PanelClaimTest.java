package dash.security;

import dash.security.PanelClaim.Account;

import java.util.List;

/** A panel is claimed in the game only: NeoDash sign-on accounts never count as its owner. */
final class PanelClaimTest {
    private PanelClaimTest() {
    }

    static void run() {
        Account bridgeAdmin = new Account("nd_alex", true, true);
        Account localAdmin = new Account("Alex", false, true);
        Account localMod = new Account("Mia", false, false);

        check(!PanelClaim.claimed("", "", List.of()), "a new panel is not claimed");
        check(!PanelClaim.claimed("", "", List.of(bridgeAdmin)), "a NeoDash admin does not claim the panel");
        check(!PanelClaim.claimed("nd_alex", "", List.of(bridgeAdmin)), "a NeoDash account elected by an old version does not count");
        check(!PanelClaim.claimed(null, null, List.of(bridgeAdmin)), "null values are safe");
        check(!PanelClaim.claimed("", "", List.of(localMod, bridgeAdmin)), "a moderator next to a NeoDash admin is no owner");
        check(PanelClaim.claimed("Alex", "", List.of(localAdmin)), "a registered admin owns the panel");
        check(PanelClaim.claimed("Alex", "", List.of(bridgeAdmin, localAdmin)), "order does not matter");
        check(PanelClaim.claimed("nd_alex", "nd_alex", List.of(bridgeAdmin)), "an owner may transfer to a NeoDash account");
        check(PanelClaim.claimed("nd_alex", "", List.of(bridgeAdmin, localMod)), "old transfers stay valid");
        check(!PanelClaim.claimed("nd_alex", "nd_other", List.of(bridgeAdmin)), "the marker is bound to the account");

        check(PanelClaim.codeMayClaim(null) && PanelClaim.codeMayClaim("") && PanelClaim.codeMayClaim("admin"), "setup codes claim");
        check(!PanelClaim.codeMayClaim("MODERATOR"), "a moderator invite cannot claim the panel");
        System.out.println("PanelClaimTest: all checks passed");
    }

    private static void check(boolean ok, String what) {
        if (!ok) {
            throw new AssertionError("PanelClaimTest: " + what);
        }
    }
}
