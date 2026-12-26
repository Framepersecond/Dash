package dash.neolink;

import dash.api.ApiKeyStore;
import dash.feature.FeatureHost;
import dash.guide.GuideModule;
import dash.guide.GuideService;
import dash.mfa.TwoFactorService;
import dash.qol.ConsoleToolsModule;
import dash.sessions.SessionAccess;
import dash.ui.UiPrefsModule;

/**
 * What happens around a NeoDash account that was just merged into the main admin's account. Access is ended (sessions, API
 * tokens, second factor, known devices) and never carried over. Personal settings move only where the main admin has none.
 * Audit entries and notes keep the name they were written under. Every step stands alone: a failing one is logged and the
 * others still run. Platform free.
 */
final class AccountMerge {
    private interface Step {
        void run() throws Exception;
    }

    private AccountMerge() {
    }

    static void run(FeatureHost host, SessionAccess sessions, TwoFactorService twoFactor, String from, String to, String ip) {
        step(host, "sessions", () -> {
            if (sessions != null) {
                sessions.revokeAll(from);
                sessions.devices().forgetUser(from);
            }
        });
        step(host, "second factor", () -> twoFactor.forgetUser(from));
        step(host, "API tokens", () -> {
            int revoked = ApiKeyStore.forFile(host.dataDir().resolve("api-keys.txt")).revokeOwnedBy(from);
            if (revoked > 0) {
                host.audit("API_TOKEN_REVOKED", "reason=account_merged owner=" + from + " tokens=" + revoked, to, ip);
            }
        });
        step(host, "temporary rights", () -> OwnerLinkStore.Holder.accountRemoved(from));
        step(host, "interface settings", () -> UiPrefsModule.adoptUser(host.moduleDataDir(UiPrefsModule.ID), from, to));
        step(host, "console favourites", () -> ConsoleToolsModule.adoptUser(from, to));
        step(host, "guide", () -> {
            java.nio.file.Path dir = host.moduleDataDir(GuideModule.ID);
            if (GuideService.isDismissed(dir, from)) {
                GuideService.setDismissed(dir, from, false);
                GuideService.setDismissed(dir, to, true);
            }
        });
    }

    private static void step(FeatureHost host, String what, Step step) {
        try {
            step.run();
        } catch (Exception ex) {
            host.warn("Account merge: the step \"" + what + "\" failed", ex);
        }
    }
}
