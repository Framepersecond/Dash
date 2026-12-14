package dash.rotation;

import java.util.ArrayList;
import java.util.List;
import java.util.function.BooleanSupplier;
import java.util.function.Supplier;

/**
 * The bridge secret rotation as a small state machine, independent of HTTP and of the platform: generate, push to the
 * linked NeoDash with the old secret, save locally, test with the new secret, and roll back both sides when the test
 * fails. Every step is reported (never with a secret value, only fingerprints).
 *
 * <p>Order matters: NeoDash is changed first (it authenticates the push with the old secret), then this panel. A push
 * whose answer got lost is resolved by asking NeoDash which secret it accepts, so a timeout can neither lose the link
 * nor claim success.
 */
public final class BridgeRotation {

    /** The local secret (config.yml {@code bridge.secret}). {@code save} must be durable and report failure. */
    public interface Store {
        String current();

        boolean save(String secret);
    }

    public record Step(String name, boolean ok, String detail) {
    }

    /**
     * @param success        the new secret is in use on both sides and the test passed
     * @param rolledBack     the test failed (or saving did) and both sides are on the old secret again
     * @param changed        something differs from before (success, or a rollback that could not be completed)
     * @param manualSecret   only for a local-only rotation: the new secret, to be shown once (otherwise empty)
     */
    public record Outcome(boolean success, boolean rolledBack, boolean changed, String oldFingerprint, String newFingerprint,
            String manualSecret, String headline, List<Step> steps) {
    }

    private final Store store;
    private final BridgePeer peer;
    private final Supplier<String> generator;
    private final BooleanSupplier forcedTestFailure;

    public BridgeRotation(Store store, BridgePeer peer, Supplier<String> generator, BooleanSupplier forcedTestFailure) {
        this.store = store;
        this.peer = peer;
        this.generator = generator;
        this.forcedTestFailure = forcedTestFailure == null ? () -> false : forcedTestFailure;
    }

    /** @param link the linked NeoDash, or null for a local-only rotation */
    public Outcome rotate(SecretTools.NeoDashLink link) {
        List<Step> steps = new ArrayList<>();
        String old = store.current() == null ? "" : store.current().trim();
        String oldFp = SecretTools.fingerprint(old);
        if (link != null && !SecretTools.validSecret(old)) {
            steps.add(new Step("Check the current secret", false, "This panel has no valid bridge secret, so NeoDash cannot be told with it. Nothing was changed."));
            return fail(oldFp, "", "Nothing was changed.", steps, false);
        }
        String fresh = generator.get();
        if (!SecretTools.validSecret(fresh) || fresh.equals(old)) {
            steps.add(new Step("Generate a new secret", false, "No valid new secret could be generated."));
            return fail(oldFp, "", "Nothing was changed.", steps, false);
        }
        String newFp = SecretTools.fingerprint(fresh);
        steps.add(new Step("Generate a new secret", true, "New fingerprint " + newFp + " (old " + oldFp + ")."));

        if (link == null) {
            if (!store.save(fresh) || !fresh.equals(store.current())) {
                store.save(old);
                steps.add(new Step("Save in this panel", false, "The configuration could not be written. The old secret is still in use."));
                return fail(oldFp, newFp, "Nothing was changed.", steps, false);
            }
            steps.add(new Step("Save in this panel", true, "The new secret is active here."));
            return new Outcome(true, false, true, oldFp, newFp, fresh,
                    "The bridge secret was rotated locally. Copy the new secret now: it is shown once.", steps);
        }

        // ---- step 3: push to NeoDash
        BridgePeer.Reply push = peer.push(link, old, fresh);
        boolean pushed = push.ok();
        if (!pushed && (push.status() == 0 || push.status() >= 500)) {
            // The answer may have been lost: ask which secret NeoDash accepts now.
            BridgePeer.Reply stillOld = peer.check(link, old);
            if (stillOld.ok()) {
                steps.add(new Step("Push to NeoDash", false, "NeoDash did not accept the change (" + push.error() + "). It still uses the old secret."));
                return fail(oldFp, newFp, "Nothing was changed.", steps, false);
            }
            BridgePeer.Reply nowNew = peer.check(link, fresh);
            if (nowNew.ok()) {
                pushed = true;
                steps.add(new Step("Push to NeoDash", true, "The answer was lost, but NeoDash accepts the new secret."));
            } else {
                steps.add(new Step("Push to NeoDash", false, "NeoDash could not be reached (" + push.error() + "). Nothing was changed on this side; start NeoDash and try again."));
                return fail(oldFp, newFp, "Nothing was changed.", steps, false);
            }
        } else if (!pushed) {
            steps.add(new Step("Push to NeoDash", false, "NeoDash refused the change (" + push.error() + "). It still uses the old secret."));
            return fail(oldFp, newFp, "Nothing was changed.", steps, false);
        } else {
            steps.add(new Step("Push to NeoDash", true, "NeoDash stores the new secret."));
        }

        // ---- save locally
        if (!store.save(fresh) || !fresh.equals(store.current())) {
            steps.add(new Step("Save in this panel", false, "The configuration could not be written."));
            store.save(old);
            return rollbackPeer(link, old, fresh, oldFp, newFp, steps, "The new secret could not be saved here.");
        }
        steps.add(new Step("Save in this panel", true, "The new secret is active here."));

        // ---- step 4: test
        BridgePeer.Reply test = peer.check(link, fresh);
        boolean tested = test.ok() && test.neodashToDash();
        boolean forced = forcedTestFailure.getAsBoolean();
        if (forced) {
            tested = false;
        }
        if (tested) {
            steps.add(new Step("Test the connection", true, "NeoDash accepts the new secret and can read this server with it."));
            return new Outcome(true, false, true, oldFp, newFp, "", "The bridge secret was rotated on both sides and the connection works.", steps);
        }
        steps.add(new Step("Test the connection", false, forced ? "Simulated failure (test hook)."
                : !test.ok() ? "NeoDash did not accept the new secret (" + test.error() + ")."
                : "NeoDash accepts the secret but could not read this server with it."));

        // ---- step 5: roll back both sides
        BridgePeer.Reply back = peer.push(link, fresh, old);
        if (!back.ok()) {
            BridgePeer.Reply nowOld = peer.check(link, old);
            if (!nowOld.ok()) {
                steps.add(new Step("Roll back NeoDash", false, "NeoDash could not be reached to restore the old secret. This panel keeps the new secret, which NeoDash accepted, so both sides still agree. Run the test again once NeoDash is reachable."));
                return new Outcome(false, false, true, oldFp, newFp, "", "The test failed and the rollback is incomplete: this panel and NeoDash still share the new secret.", steps);
            }
        }
        steps.add(new Step("Roll back NeoDash", true, "NeoDash uses the old secret again."));
        if (!store.save(old) || !old.equals(store.current())) {
            steps.add(new Step("Roll back this panel", false, "The old secret could not be written back here. Restore bridge.secret from your backup of config.yml."));
            return new Outcome(false, false, true, oldFp, newFp, "", "The test failed and this panel could not restore the old secret.", steps);
        }
        steps.add(new Step("Roll back this panel", true, "The old secret is active here again."));
        BridgePeer.Reply verify = peer.check(link, old);
        steps.add(new Step("Verify the old secret", verify.ok(), verify.ok() ? "NeoDash accepts the old secret again." : "NeoDash did not confirm the old secret (" + verify.error() + ")."));
        return new Outcome(false, true, false, oldFp, newFp, "", "The test failed, so both sides were rolled back to the old secret.", steps);
    }

    private Outcome rollbackPeer(SecretTools.NeoDashLink link, String old, String fresh, String oldFp, String newFp,
            List<Step> steps, String headline) {
        BridgePeer.Reply back = peer.push(link, fresh, old);
        boolean ok = back.ok() || peer.check(link, old).ok();
        steps.add(new Step("Roll back NeoDash", ok, ok ? "NeoDash uses the old secret again."
                : "NeoDash could not be reached to restore the old secret. It may still have the new one (fingerprint " + newFp + ")."));
        return new Outcome(false, ok, !ok, oldFp, newFp, "", ok ? headline + " Both sides are on the old secret." : headline, steps);
    }

    private static Outcome fail(String oldFp, String newFp, String headline, List<Step> steps, boolean changed) {
        return new Outcome(false, false, changed, oldFp, newFp, "", headline, steps);
    }
}
