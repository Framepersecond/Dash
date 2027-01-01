package dash.restart;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;

/**
 * The restart agreement with NeoDash. NeoDash starts the server in its own screen session and names a file in the environment
 * variable {@value #ENV}. Dash writes that file and lets the server stop cleanly; NeoDash sees it and starts the server again.
 * A start script run by the server itself would end together with that session. Platform free.
 */
public final class NeoDashRestart {
    public static final String ENV = "NEODASH_RESTART_FILE";

    /** Address under which the NeoDash that started this server opens this panel. */
    public static final String PANEL_ENV = "NEODASH_PANEL_URL";

    private NeoDashRestart() {
    }

    /** That address without a trailing slash, or "". It may ask for a NeoDash sign-in, so it is for the owner and not for players. */
    public static String panelUrl() {
        return panelUrl(System.getenv(PANEL_ENV));
    }

    static String panelUrl(String raw) {
        String url = raw == null ? "" : raw.trim();
        return url.matches("https?://(\\[[0-9A-Fa-f:]{2,45}]|[A-Za-z0-9.-]{1,253})(:[0-9]{1,5})?(/[A-Za-z0-9._~/-]{0,200})?") ? url.replaceAll("/+$", "") : "";
    }

    /** The host name of that address, or "": for platforms that cannot tell which address a player used. */
    public static String panelHost() {
        String url = panelUrl();
        return url.isEmpty() ? "" : url.replaceFirst("^https?://", "").replaceFirst("/.*$", "").replaceFirst(":[0-9]{1,5}$", "");
    }

    /** True when the NeoDash that started this server also brings it back after a requested restart. */
    public static boolean managed() {
        return target(System.getenv(ENV)) != null;
    }

    /** Asks NeoDash to start the server again after it stopped; false when it did not start this server. Call before stopping. */
    public static boolean request() {
        return request(System.getenv(ENV));
    }

    static boolean request(String file) {
        Path target = target(file);
        if (target == null) {
            return false;
        }
        try {
            Files.writeString(target, Long.toString(System.currentTimeMillis()), StandardCharsets.UTF_8);
            return true;
        } catch (IOException | RuntimeException ex) {
            return false;
        }
    }

    static Path target(String file) {
        if (file == null || file.isBlank()) {
            return null;
        }
        try {
            Path path = Path.of(file.trim());
            return path.isAbsolute() && path.getParent() != null && Files.isDirectory(path.getParent()) ? path : null;
        } catch (RuntimeException ex) {
            return null;
        }
    }
}
