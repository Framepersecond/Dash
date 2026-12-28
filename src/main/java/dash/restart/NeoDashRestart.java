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

    private NeoDashRestart() {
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
