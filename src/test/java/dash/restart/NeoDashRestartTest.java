package dash.restart;

import java.nio.file.Files;
import java.nio.file.Path;

/** The restart request file NeoDash watches. Called from FollowupTest. */
public final class NeoDashRestartTest {
    private NeoDashRestartTest() {
    }

    public static void run(Path dir) throws Exception {
        Path file = dir.toAbsolutePath().resolve(".neodash-restart");
        check(!NeoDashRestart.request(null) && !NeoDashRestart.request(" "), "without NeoDash there is no request");
        check(!NeoDashRestart.request("relative/file"), "a relative path is refused");
        check(!NeoDashRestart.request(dir.toAbsolutePath().resolve("missing/x").toString()), "a missing folder is refused");
        check(!Files.exists(file), "refused requests write nothing");
        check(NeoDashRestart.request(file.toString()) && Files.isRegularFile(file), "a request writes the file");
        check(NeoDashRestart.request(file.toString()), "a second request is fine");
        Files.delete(file);
    }

    private static void check(boolean ok, String what) {
        if (!ok) {
            throw new AssertionError("NeoDashRestartTest: " + what);
        }
    }
}
