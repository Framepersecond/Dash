package dash.security;

import java.io.File;
import java.io.IOException;
import java.nio.file.Path;

/**
 * Keeps the panel's own data folder out of reach of the web file manager.
 *
 * <p>{@code plugins/Dash} holds the password hashes and 2FA secrets ({@code web-users.yml}), the bridge secret
 * ({@code config.yml}), the session store and every database. The file manager works on the whole server folder,
 * so without this guard an account that only has the files permission could download those files, overwrite
 * them (for example to plant its own admin) or pull them into a ZIP of {@code plugins/}. Administrators configure
 * the panel through its own pages, never through the file manager.
 */
public final class PanelFileGuard {
    private PanelFileGuard() {
    }

    /** True when {@code candidate} is the panel data folder itself or anything below it. */
    public static boolean isPanelData(File dataFolder, File candidate) {
        if (dataFolder == null || candidate == null) {
            return false;
        }
        try {
            return isPanelData(dataFolder.getCanonicalFile().toPath(), candidate.getCanonicalFile().toPath());
        } catch (IOException e) {
            // Cannot prove the path is outside the data folder: refuse it.
            return true;
        }
    }

    public static boolean isPanelData(Path canonicalDataFolder, Path canonicalCandidate) {
        if (canonicalDataFolder == null || canonicalCandidate == null) {
            return false;
        }
        return canonicalCandidate.startsWith(canonicalDataFolder);
    }
}
