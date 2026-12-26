package dash.update;

import dash.update.UpdateModels.ConsoleTail;
import dash.update.UpdateModels.InstalledPlugin;
import dash.update.UpdateModels.LabRun;

import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * What the update manager needs from the platform (Paper today, the mod loaders later): the installed plugins, the
 * server's versions, the live console and TPS, the isolated test boot (the Shadow Boot Lab of the Intelligence module),
 * the restart and the one hook that switches a plugin off while the server stops so its jar can be replaced. The platform
 * installs one implementation ({@link Holder}). Platform free.
 */
public interface UpdateBackend {

    /** Everything the server has loaded, Dash itself included. */
    List<InstalledPlugin> installed();

    String minecraftVersion();

    /** Loader names the server accepts on Modrinth (lower case), for example bukkit, spigot, paper, purpur. */
    List<String> loaders();

    /** The folder the server loads plugin jars from. */
    Path pluginsDir();

    /** Name of the panel plugin itself; it is never updated through this path. */
    String ownPluginName();

    /** Data folder of a plugin ({@code plugins/<name>} unless the platform knows better); may not exist. */
    default Path dataFolder(String pluginName) {
        return pluginsDir().resolve(pluginName);
    }

    boolean isPluginEnabled(String pluginName);

    /** Console lines newer than {@code afterSeq} (0 = everything buffered) with level and the plugin prefix in the text. */
    ConsoleTail console(long afterSeq);

    /** Current TPS, or a negative number when unknown. */
    double tps();

    int onlinePlayers();

    /** What the lab must change in its copy of the server before booting. */
    record LabRequest(String label, String actor, Map<String, Path> addJars, Set<String> removeJars, int timeoutSeconds,
            int settleSeconds) {
    }

    /**
     * Boots an isolated copy of the server (free loopback port, resource caps) with the given jar changes and returns its
     * console output. Blocks until the boot ended or timed out; never touches the live server's files.
     */
    LabRun runLab(LabRequest request);

    /**
     * Whether {@link #runLab} can really prove that an update works. When false nothing offers or promises a test: an update
     * is downloaded, verified and installed directly, protected by the backup, the watch and the rollback.
     */
    default boolean trialAvailable() {
        return true;
    }

    /** Switches a plugin off (shutdown only) so its jar file is released; false when it was not running. */
    boolean disablePlugin(String pluginName);

    /** Restarts (or stops, when the host restarts it) the server soon: players get a short warning. */
    void requestRestart(String reason, String actor);

    final class Holder {
        private static volatile UpdateBackend installed;

        private Holder() {
        }

        public static void install(UpdateBackend backend) {
            installed = backend;
        }

        public static void uninstall(UpdateBackend backend) {
            if (installed == backend) {
                installed = null;
            }
        }

        public static UpdateBackend current() {
            return installed;
        }
    }

    /**
     * Optional replacement of the restart: a scheduled-restart or maintenance feature installs itself here and the update
     * manager then asks it (countdown, quiet window, player warnings) instead of restarting directly.
     */
    interface RestartProvider {
        /** True when the provider took over the restart. */
        boolean request(String reason, String actor);
    }

    final class RestartBridge {
        private static volatile RestartProvider provider;

        private RestartBridge() {
        }

        public static void install(RestartProvider p) {
            provider = p;
        }

        public static void uninstall(RestartProvider p) {
            if (provider == p) {
                provider = null;
            }
        }

        public static RestartProvider current() {
            return provider;
        }
    }
}
