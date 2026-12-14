package dash.audit;

/**
 * What the audit-integrity page needs from the panel's audit store. The store belongs to the platform (Paper: the
 * {@code AuditDataManager}), so it installs itself here and the module stays platform free and testable.
 */
public interface AuditChainAccess {

    /** Facts for the page header. {@code keyProblem} is empty when signing works. */
    record Status(long chainStarted, long lastId, long entries, long legacyEntries, long checkpoints, long lastCheckpoint,
            long lastCheckpointId, String keyId, String keyProblem) {
    }

    Status status();

    /** Verifies the whole stored chain and its checkpoints with the panel's key. */
    AuditChain.Result verify();

    /** Writes the JSON Lines export (header, entries, checkpoints, a signed export statement). Returns the entry count. */
    int export(Appendable out);

    /** PEM of the public key, or "" when no key is available. */
    String publicKeyPem();

    /** Writes a signed checkpoint when there are entries after the last one. Returns true when one was written. */
    boolean checkpoint();

    final class Holder {
        private static volatile AuditChainAccess current;

        private Holder() {
        }

        public static void install(AuditChainAccess access) {
            current = access;
        }

        public static void uninstall(AuditChainAccess access) {
            if (current == access) {
                current = null;
            }
        }

        public static AuditChainAccess current() {
            return current;
        }
    }
}
