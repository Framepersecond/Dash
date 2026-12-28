package dash.security;

import dash.community.JoinHints;
import dash.feature.PublicModule;
import dash.restart.RestartMode;

import java.io.File;
import java.nio.file.Files;
import java.nio.file.Path;

/** Join hints (whitelist and appeal address), the restart mode detection and the public path rule for the report page. */
final class FollowupTest {
    private FollowupTest() {
    }

    private static void check(boolean ok, String what) {
        if (!ok) {
            throw new AssertionError("FollowupTest: " + what);
        }
    }

    static void run() throws Exception {
        String url = "https://paper.example.de/whitelist";
        check("You are not whitelisted. Apply at https://paper.example.de/whitelist".equals(
                JoinHints.line(true, "", JoinHints.DEFAULT_WHITELIST, url)), "default text");
        check("Join us: https://paper.example.de/whitelist now".equals(JoinHints.line(true, "Join us: {url} now", JoinHints.DEFAULT_WHITELIST, url)), "template");
        check("No luck. https://paper.example.de/whitelist".equals(JoinHints.line(true, "No luck.", JoinHints.DEFAULT_WHITELIST, url)), "url appended without placeholder");
        check(JoinHints.line(false, "", JoinHints.DEFAULT_WHITELIST, url) == null, "switched off");
        check(JoinHints.line(true, "", JoinHints.DEFAULT_WHITELIST, "") == null, "no url known");
        check(JoinHints.line(true, "", JoinHints.DEFAULT_WHITELIST, "/whitelist") == null, "relative url is not enough");
        check(JoinHints.line(true, "", JoinHints.DEFAULT_WHITELIST, "javascript:alert(1)") == null, "no other scheme");
        String dirty = JoinHints.line(true, "A§cB\nC\u0007 {url}", JoinHints.DEFAULT_APPEAL, url);
        check(dirty != null && dirty.indexOf('§') < 0 && dirty.indexOf('\u0007') < 0 && dirty.startsWith("A cB\nC"), "colour and control characters removed, line breaks kept");
        String longText = JoinHints.line(true, "x".repeat(2000), JoinHints.DEFAULT_APPEAL, url);
        check(longText != null && longText.length() <= 480, "length limited");
        check(JoinHints.line(true, "", JoinHints.DEFAULT_APPEAL, "https://a.de/appeal").startsWith("Appeal this ban at "), "appeal default");

        Path dir = Files.createTempDirectory("restartmode");
        Path script = dir.resolve("start.sh");
        Files.writeString(script, "#!/bin/sh\n");
        check(RestartMode.BRIDGE.equals(RestartMode.detect("https://neo.example/server/restart-from-plugin?id=1", "", dir.toFile())), "bridge wins");
        check(RestartMode.SCRIPT.equals(RestartMode.detect("", "./start.sh", dir.toFile())), "relative script exists");
        check(RestartMode.SCRIPT.equals(RestartMode.detect("", script.toString() + " --arg", new File("."))), "absolute script with arguments");
        check(RestartMode.STOP_ONLY.equals(RestartMode.detect("", "./missing.sh", dir.toFile())), "missing script means stop only");
        check(RestartMode.STOP_ONLY.equals(RestartMode.detect("", "", dir.toFile())), "empty script means stop only");
        check(RestartMode.STOP_ONLY.equals(RestartMode.detect("ftp://x", null, dir.toFile())), "non http bridge url ignored");
        dash.restart.NeoDashRestartTest.run(dir);
        dash.consolelog.ConsoleLogTest.run();
        Files.deleteIfExists(script);
        Files.deleteIfExists(dir);

        check("/report".equals(PublicModule.resolvePath("", "/report")), "report default");
        check("/report".equals(PublicModule.resolvePath("/report", "/report")), "report keeps its own core path");
        check("/help".equals(PublicModule.resolvePath("/help", "/report")), "report path editable");
        check("/support".equals(PublicModule.resolvePath("/report", "/support")), "ticket form may not take the report path");
        check("/support".equals(PublicModule.resolvePath("/status", "/support")), "ticket form may not take /status");
        System.out.println("FollowupTest: all checks passed");
    }
}
