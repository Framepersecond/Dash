package dash.gdpr;

import java.util.List;
import java.util.Map;

/**
 * A data provider: one store (a database, a file, a module's own data) that can say what it holds about a person, hand it over,
 * and erase or anonymise it. Every module registers its providers in {@link GdprRegistry#shared()} when it starts and removes
 * them when it stops; the data-protection tool needs no other change. See {@code WAVE5-I3I4.md}, "How to add a provider".
 *
 * <p>Rules for providers: {@link #count}, {@link #plan} and {@link #erase} must use the same selection, so that the preview is
 * exactly what the erasure does; {@link #erase} returns what it really did (rows affected, never a guess); nothing here
 * may throw for "no data"; export rows are plain maps of strings, numbers and booleans and carry no secrets (no password hashes,
 * tokens or keys).</p>
 * Platform free.
 */
public interface GdprProvider {

    enum Mode {
        /** The rows are removed. */
        DELETE,
        /** The rows stay but the identifiers in them are replaced by the pseudonym token. */
        ANONYMISE,
        /** The rows stay on purpose, with the reason in the note. */
        KEEP
    }

    /** One line of a plan or a receipt: {@code rows} rows of {@code table} are deleted / anonymised / kept. */
    record Step(String table, Mode mode, long rows, String note) {
        public Step {
            note = note == null ? "" : note;
        }
    }

    /** How long a store keeps data, and whether the tool can change it. {@code configKey} is empty when it cannot. */
    record RetentionInfo(String what, String text, String configKey, long min, long max, long current, String unit) {
        public static RetentionInfo fixed(String what, String text) {
            return new RetentionInfo(what, text, "", 0, 0, -1, "");
        }
    }

    /** Request-wide settings and helpers. */
    record Context(Pseudonyms pseudonyms, boolean maskIps, boolean removeServerLists, int maxRows) {
        public String token(Subject subject) {
            return pseudonyms.token(subject);
        }

        /** An address as it should appear in an export. */
        public String ip(String ip) {
            if (ip == null || !maskIps) {
                return ip;
            }
            return Ips.mask(ip);
        }
    }

    /** Short stable id, [a-z][a-z0-9-]*. */
    String id();

    String title();

    /** One plain sentence: what is in this store. */
    String description();

    /** Erasure order (low first). Stores that other stores' lookups depend on come last. */
    default int order() {
        return 100;
    }

    default List<RetentionInfo> retention() {
        return List.of();
    }

    /** Row counts per table about this person (counts only, no content). */
    Map<String, Long> count(Subject subject);

    /** The rows about this person. At most {@code ctx.maxRows()} per table; say so with a row {@code {"note": ...}} when cut. */
    List<Map<String, Object>> export(Subject subject, Context ctx);

    /** What {@link #erase} would do now. Changes nothing. */
    List<Step> plan(Subject subject, Context ctx);

    /** Does it, and reports what really happened. */
    List<Step> erase(Subject subject, Context ctx);
}
