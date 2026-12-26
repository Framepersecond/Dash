package dash.neolink;

import java.util.List;
import java.util.function.Consumer;

/** The account store ({@code WebAuth}) as the main admin link needs it. Platform free. */
public interface OwnerLinkStore {

    /** A NeoDash account of this panel that could be linked. */
    record Candidate(String name, String role, boolean approved) {
    }

    /** Name of the main admin, or empty. */
    String getMainAdmin();

    /** The link that is in force, or null. */
    OwnerLink ownerLink();

    /** NeoDash accounts of this panel, without the main admin. */
    List<Candidate> ownerLinkCandidates();

    /**
     * Saves the link and removes the NeoDash account in one write of the account file. Returns null when it is done,
     * otherwise a reason key; then nothing has changed. The caller has checked the person (session, password, second step).
     */
    String linkOwner(String actor, String neoUser);

    /** Removes the link. Returns null when it is done, otherwise a reason key. */
    String unlinkOwner(String actor);

    final class Holder {
        private static volatile OwnerLinkStore installed;
        private static volatile Consumer<String> removed = user -> { };

        private Holder() {
        }

        /** {@code accountRemoved} lets the server drop what only it keeps for an account (for example lent rights). */
        public static void install(OwnerLinkStore store, Consumer<String> accountRemoved) {
            removed = accountRemoved == null ? user -> { } : accountRemoved;
            installed = store;
        }

        public static void uninstall(OwnerLinkStore store) {
            if (installed == store) {
                installed = null;
            }
        }

        static void accountRemoved(String user) {
            removed.accept(user);
        }

        public static OwnerLinkStore current() {
            return installed;
        }
    }
}
