package dash.restart;

import java.io.File;

/**
 * What a "restart" of a Paper/Spigot server really does: {@code Bukkit.spigot().restart()} runs the restart script of
 * spigot.yml ({@code settings.restart-script}); when that file does not exist the server only stops. Platform free.
 */
public final class RestartMode {
    public static final String BRIDGE = "bridge";
    public static final String SCRIPT = "script";
    public static final String STOP_ONLY = "stop-only";

    private RestartMode() {
    }

    /** {@code bridge} when a linked NeoDash restart page is configured, {@code script} when the script file exists, else {@code stop-only}. */
    public static String detect(String bridgeRestartUrl, String restartScript, File serverRoot) {
        if (NeoDashRestart.managed()) {
            return BRIDGE;
        }
        String url = bridgeRestartUrl == null ? "" : bridgeRestartUrl.trim().toLowerCase(java.util.Locale.ROOT);
        if (url.startsWith("http://") || url.startsWith("https://")) {
            return BRIDGE;
        }
        String script = restartScript == null ? "" : restartScript.trim();
        if (script.isEmpty()) {
            return STOP_ONLY;
        }
        String first = script.split("\s+")[0];
        File file = new File(first);
        if (!file.isAbsolute() && serverRoot != null) {
            file = new File(serverRoot, first);
        }
        return file.isFile() ? SCRIPT : STOP_ONLY;
    }
}
