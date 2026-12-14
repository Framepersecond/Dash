package dash.lag;

import java.util.Optional;

/**
 * What the lag detective needs from the server software (Paper adapter: {@code PaperLagCollector}; the mods later get their
 * own). Installed through {@link Holder}. Everything here may take a moment (it reads the server on its thread or runs a
 * profile), so the engine calls it from its own worker thread, never from a web or game thread.
 */
public interface LagCollector {

    /**
     * The facts the server can give without a profiler: performance history, loaded chunks and entities per world, the crowded
     * chunks, entity types, repeating tasks and listeners per plugin. The spark part of the result is "absent"; the engine fills
     * it in. Must return within a few seconds even on a slow server; may return partial lists.
     */
    LagEvidence collect(String trigger);

    /** Whether the spark profiler can be started here (installed or bundled). */
    boolean sparkInstalled();

    /**
     * Profiles the server thread for {@code seconds} and returns the profile file's bytes. Blocks until the result is there or
     * the attempt failed; the reason for a failure is in {@link SparkRun#note()}.
     */
    SparkRun profile(int seconds);

    /** The current TPS and MSPT (for the automatic trigger); empty while unknown. */
    Optional<LagEvidence.TpsPoint> current();

    record SparkRun(boolean ok, String note, byte[] data) {
        public SparkRun {
            note = note == null ? "" : note;
        }

        public static SparkRun failed(String note) {
            return new SparkRun(false, note, null);
        }
    }

    final class Holder {
        private static volatile LagCollector installed;

        private Holder() {
        }

        public static void install(LagCollector collector) {
            installed = collector;
        }

        public static void uninstall(LagCollector collector) {
            if (installed == collector) {
                installed = null;
            }
        }

        public static LagCollector current() {
            return installed;
        }
    }
}
