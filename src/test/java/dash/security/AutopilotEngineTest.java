package dash.security;

import dash.data.AutopilotDiagnosis;
import dash.data.AutopilotEngine;
import dash.data.AutopilotModels.ActionOutcome;
import dash.data.AutopilotModels.ActionResult;
import dash.data.AutopilotModels.ActionType;
import dash.data.AutopilotModels.Analysis;
import dash.data.AutopilotModels.ArtifactInfo;
import dash.data.AutopilotModels.AutopilotEvent;
import dash.data.AutopilotModels.Culprit;
import dash.data.AutopilotModels.Diagnosis;
import dash.data.AutopilotModels.Evaluation;
import dash.data.AutopilotModels.EventKind;
import dash.data.AutopilotModels.GuardOutcome;
import dash.data.AutopilotModels.Hints;
import dash.data.AutopilotModels.JournalEntry;
import dash.data.AutopilotModels.Mode;
import dash.data.AutopilotModels.Platform;
import dash.data.AutopilotModels.PolicyDecision;
import dash.data.AutopilotModels.PolicyOutcome;
import dash.data.AutopilotModels.RecommendedAction;
import dash.data.AutopilotModels.Settings;
import dash.data.AutopilotModels.Status;
import dash.data.IntelligenceManager;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.FileTime;
import java.sql.DriverManager;
import java.sql.Statement;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.OptionalLong;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

/**
 * Contract of the Dash Autopilot: incident diagnosis (every rule, attribution, confidence ranges, noise), the policy
 * and the executor (snapshot first, journal, undo, verification, auto-undo, kill switch, panel protection).
 */
public final class AutopilotEngineTest {
    private AutopilotEngineTest() {
    }

    private static final ZoneId UTC = ZoneOffset.UTC;
    private static final long NOW = Instant.parse("2026-10-17T12:30:00Z").toEpochMilli();
    private static final long MINUTE = 60_000L;
    private static final long DAY = 24L * 60L * MINUTE;

    public static void main(String[] args) throws Exception {
        run();
    }

    public static void run() throws Exception {
        testNormalizationAndCollapse();
        testPluginLoadFailureAndConfidence();
        testLoadFailureWithoutNamedJar();
        testBootSegments();
        testMissingDependency();
        testModLoaderRules();
        testNeoForgeAndFabricLogs();
        testModServersEndToEnd();
        testSystemRules();
        testNoiseAndFalsePositives();
        testModServerStartupNoise();
        testFabricLoggerTagAttribution();
        testPanelIsNeverBlamed();
        testTimestampsAcrossMidnight();
        testExplanationOutputs();
        testSettings();
        testPolicyMatrix();
        testExecutorWithFakeBackend();
        testSuggestApproveAuto();
        testUndoCancelsQueuedRestart();
        testMitigatedFindingKeepsItsCulprit();
        testUndoAndVerification();
        testRepeatedAcrossRestartsUsesState();
        testStillFailingAutoUndoNeverLoops();
        testRetentionAction();
        testCapsRestartAndQuietHours();
        testKillSwitchAndBusy();
        testGuardrailDualControl();
        testPanelProtectionEndToEnd();
        testFalsePositivesNeverAct();
        testNotificationsAreRateLimited();
        testRootCauseReportIsFedByEngine();
        System.out.println("Dash Autopilot tests passed.");
    }

    // Synthetic diagnosis helpers

    private static ArtifactInfo artifact(String file, String id, String loader, String mainPackage, long modifiedAt,
            String... dependencies) {
        return new ArtifactInfo(file, "plugins", id, loader, List.of(), mainPackage.isBlank() ? List.of() : List.of(mainPackage),
                List.of(), List.of(dependencies), List.of(), modifiedAt);
    }

    private static Analysis analyze(List<ArtifactInfo> artifacts, Hints hints, String... lines) {
        return AutopilotDiagnosis.analyze(List.of(lines), artifacts, NOW, UTC, hints, NOW);
    }

    private static Analysis analyze(List<ArtifactInfo> artifacts, String... lines) {
        return analyze(artifacts, Hints.none(), lines);
    }

    private static Diagnosis only(Analysis analysis, String rule) {
        check(analysis.diagnoses().size() == 1 && rule.equals(analysis.diagnoses().get(0).ruleId()),
                "expected exactly one " + rule + " diagnosis but got " + analysis.diagnoses().stream().map(Diagnosis::ruleId).toList());
        return analysis.diagnoses().get(0);
    }

    private static boolean hasFactor(Diagnosis diagnosis, String code) {
        return diagnosis.factors().stream().anyMatch(factor -> factor.code().equals(code));
    }

    private static boolean recommends(Diagnosis diagnosis, ActionType type) {
        return diagnosis.recommendedActions().stream().anyMatch(action -> action.type() == type);
    }

    private static Hints hints(int boots, long freeDiskBytes) {
        return new Hints() {
            @Override public int bootsSeen(String fingerprint) { return boots; }
            @Override public OptionalLong usableDiskBytes() {
                return freeDiskBytes < 0 ? OptionalLong.empty() : OptionalLong.of(freeDiskBytes);
            }
        };
    }

    // Diagnosis

    private static void testNormalizationAndCollapse() {
        String a = AutopilotDiagnosis.normalize("Moved to 12.5, 64, -30.2 uuid 123e4567-e89b-12d3-a456-426614174000 Foo v1.2 took 59.9 seconds from 10.0.0.5:25565");
        String b = AutopilotDiagnosis.normalize("Moved to 99.1, 70, 4.0 uuid 00000000-1111-2222-3333-444444444444 Foo v1.9 took 12.0 seconds from 192.168.1.9:25570");
        check(a.equals(b), "numbers, UUIDs, coordinates and addresses must be normalised into one fingerprint but got: " + a + " / " + b);
        check(!AutopilotDiagnosis.normalize("Foo failed").equals(AutopilotDiagnosis.normalize("Bar failed")),
                "different texts must keep different fingerprints");

        List<String> lines = new ArrayList<>();
        for (int i = 0; i < 30; i++) {
            lines.add(String.format("[12:05:%02d WARN]: Can't keep up! Is the server overloaded? Running %dms or %d ticks behind", i, 2000 + i * 13, 40 + i));
        }
        Analysis analysis = analyze(List.of(), lines.toArray(new String[0]));
        Diagnosis overload = only(analysis, "OVERLOAD");
        check(analysis.incidents().size() == 1 && analysis.incidents().get(0).occurrences() == 30,
                "thirty repeats of one warning must collapse into a single incident with a count");
        check("warning".equals(overload.severity()) && overload.confidence() <= 55 && overload.recommendedActions().isEmpty(),
                "server overload is only a warning: capped confidence and no action");
        check(overload.occurrences() == 30, "occurrence count must be reported");

        Analysis single = analyze(List.of(), "[12:05:01 WARN]: Can't keep up! Is the server overloaded? Running 2500ms or 50 ticks behind");
        check(single.diagnoses().isEmpty(), "one overload warning must not raise a diagnosis (it is not a crash)");
    }

    private static void testPluginLoadFailureAndConfidence() {
        String[] broken = {
                "[12:00:00 INFO]: Starting minecraft server version 1.21.4",
                "[12:00:03 ERROR]: Could not load 'plugins/BrokenPlugin.jar' in folder 'plugins'",
                "org.bukkit.plugin.InvalidPluginException: org.bukkit.plugin.InvalidDescriptionException: Invalid plugin.yml",
                "\tat org.bukkit.plugin.java.JavaPluginLoader.loadPlugin(JavaPluginLoader.java:157) ~[paper-api-1.21.4.jar:?]",
                "\tat org.bukkit.plugin.SimplePluginManager.loadPlugin(SimplePluginManager.java:421) ~[paper-api-1.21.4.jar:?]",
                "Caused by: org.bukkit.plugin.InvalidDescriptionException: Invalid plugin.yml",
                "\tat org.bukkit.plugin.PluginDescriptionFile.<init>(PluginDescriptionFile.java:240) ~[paper-api-1.21.4.jar:?]",
                "Caused by: org.yaml.snakeyaml.error.YAMLException: while scanning a simple key",
                "[12:00:04 INFO]: [Foo] Enabling Foo v1.2"};
        ArtifactInfo fresh = artifact("BrokenPlugin.jar", "", "unknown", "", NOW - 35 * MINUTE);
        Diagnosis d = only(analyze(List.of(fresh), broken), "PLUGIN_LOAD_FAILURE");
        check(d.culprit().isArtifact() && "BrokenPlugin".equals(d.culprit().name())
                        && "BrokenPlugin.jar".equals(d.culprit().file()) && d.culprit().installed(),
                "the jar named in 'Could not load' must be the culprit");
        check(d.confidence() >= 90 && d.confidence() <= 100,
                "an exactly named, freshly dropped, deterministically failing jar must reach the AUTO threshold, got " + d.confidence());
        for (String code : List.of("DIRECT_STATEMENT", "EXACT_FILE", "RECENT_CHANGE", "KNOWN_SIGNATURE", "DETERMINISTIC")) {
            check(hasFactor(d, code), "confidence factor " + code + " must be explained");
        }
        check(d.factors().stream().mapToInt(f -> f.points()).sum() >= d.confidence(), "factors must add up to the confidence");
        check("critical".equals(d.severity()) && "LOAD_FAILURE".equals(d.category()), "load failures are critical");
        check(recommends(d, ActionType.QUARANTINE_ARTIFACT) && recommends(d, ActionType.NOTIFY),
                "a blamed installed jar must offer quarantine and notification");
        check(d.recommendedActions().get(0).target().equals("BrokenPlugin.jar"), "quarantine target is the jar file");
        check(d.id().startsWith("d") && d.id().equals(only(analyze(List.of(fresh), broken), "PLUGIN_LOAD_FAILURE").id()),
                "diagnosis ids must be stable across evaluations");
        check(d.evidence().stream().anyMatch(line -> line.line() == 2 && line.text().contains("Could not load")),
                "evidence must carry the log line reference");
        check(d.firstSeen() == d.lastSeen() && d.occurrences() == 1, "single occurrence bookkeeping");

        ArtifactInfo old = artifact("BrokenPlugin.jar", "", "unknown", "", NOW - 3 * DAY);
        Diagnosis stale = only(analyze(List.of(old), broken), "PLUGIN_LOAD_FAILURE");
        check(stale.confidence() >= 70 && stale.confidence() < 90 && !hasFactor(stale, "RECENT_CHANGE"),
                "an old unchanged jar must stay below the AUTO threshold, got " + stale.confidence());
        Diagnosis repeated = only(analyze(List.of(old), hints(2, -1), broken), "PLUGIN_LOAD_FAILURE");
        check(hasFactor(repeated, "REPEATED_BOOTS") && repeated.confidence() == stale.confidence() + 10,
                "the same failure across restarts must add 10 points");

        Diagnosis modern = only(analyze(List.of(fresh),
                "[12:00:03 ERROR]: [ModernPluginLoadingStrategy] Could not load plugin 'BrokenPlugin.jar' in folder 'plugins'",
                "org.bukkit.plugin.InvalidPluginException: Invalid plugin.yml"), "PLUGIN_LOAD_FAILURE");
        check("BrokenPlugin.jar".equals(modern.culprit().file()) && modern.confidence() >= 90,
                "the newer Paper loader wording must be understood too");
        Diagnosis gone = only(analyze(List.of(), broken), "PLUGIN_LOAD_FAILURE");
        check(gone.culprit().isArtifact() && !gone.culprit().installed() && !recommends(gone, ActionType.QUARANTINE_ARTIFACT)
                        && gone.fingerprint().equals(d.fingerprint()),
                "a named jar that is no longer installed keeps the fingerprint but offers nothing to quarantine");

        // Loader noise-like variants of the same statement must not change the class of finding
        Diagnosis enable = only(analyze(List.of(artifact("Foo-1.2.jar", "Foo", "bukkit", "com.foo", NOW - 3 * DAY)),
                "[12:00:10 ERROR]: Error occurred while enabling Foo v1.2 (Is it up to date?)",
                "java.lang.IllegalStateException: no config"), "PLUGIN_LOAD_FAILURE");
        check("Foo".equals(enable.culprit().name()), "'Error occurred while enabling Foo' names Foo");
    }

    /** Real Paper 1.21.3 output for a plugin.yml without "main": the error never names the jar. */
    private static String[] paperBrokenBoot(String... loadedPlugins) {
        List<String> lines = new ArrayList<>(List.of(
                "[22:43:15] [ServerMain/INFO]: [bootstrap] Running Java 21 (OpenJDK 64-Bit Server VM 21.0.9+10-LTS) on Windows 11",
                "[22:43:15] [ServerMain/INFO]: [bootstrap] Loading Paper 1.21.3-82-ver/1.21.3@5a60ffb (2024-12-23T19:10:30Z) for Minecraft 1.21.3",
                "[22:43:16] [ServerMain/INFO]: [PluginInitializerManager] Initializing plugins...",
                "[22:43:16] [Paper Plugin Remapper Thread - 2/INFO]: [PluginRemapper] Remapping plugin 'plugins\\qa-broken.jar'...",
                "[22:43:17] [ServerMain/ERROR]: [DirectoryProviderSource] Error loading plugin: main is not defined",
                "org.bukkit.plugin.InvalidDescriptionException: main is not defined",
                "\tat org.bukkit.plugin.PluginDescriptionFile.loadMap(PluginDescriptionFile.java:1109) ~[paper-api-1.21.3-R0.1-SNAPSHOT.jar:?]",
                "\tat io.papermc.paper.plugin.provider.source.DirectoryProviderSource.registerProviders(DirectoryProviderSource.java:52) ~[paper-1.21.3.jar:1.21.3-82-5a60ffb]",
                "Caused by: java.lang.NullPointerException: Cannot invoke \"Object.toString()\" because the return value of \"java.util.Map.get(Object)\" is null",
                "\tat org.bukkit.plugin.PluginDescriptionFile.loadMap(PluginDescriptionFile.java:1104) ~[paper-api-1.21.3-R0.1-SNAPSHOT.jar:?]",
                "\t... 14 more",
                "[22:43:17] [ServerMain/INFO]: [PluginInitializerManager] Initialized " + loadedPlugins.length + " plugin(s)",
                "[22:43:17] [ServerMain/INFO]: [PluginInitializerManager] Bukkit plugins (" + loadedPlugins.length + "):"));
        for (String plugin : loadedPlugins) lines.add(" - " + plugin + " (1.0)");
        lines.add("[22:43:25] [Server thread/INFO]: Starting minecraft server version 1.21.3");
        lines.add("[22:43:26] [Server thread/INFO]: Starting Minecraft server on *:25621");
        lines.add("[22:43:40] [Server thread/INFO]: Done (25.072s)! For help, type \"help\"");
        return lines.toArray(new String[0]);
    }

    private static void testLoadFailureWithoutNamedJar() {
        long first = Instant.parse("2026-10-16T22:43:17Z").toEpochMilli();
        ArtifactInfo dash = artifact("dash-5.0.0.jar", "Dash", "bukkit", "dash", first - 5 * DAY);
        ArtifactInfo foo = artifact("Foo-1.0.jar", "Foo", "bukkit", "com.foo", first - 5 * DAY);
        ArtifactInfo broken = artifact("qa-broken.jar", "QaBroken", "bukkit", "", first - 3 * MINUTE);
        String[] boot = paperBrokenBoot("Dash", "Foo");

        Analysis analysis = analyze(List.of(dash, foo, broken), boot);
        Diagnosis d = only(analysis, "PLUGIN_LOAD_FAILURE");
        check(d.culprit().isArtifact() && "QaBroken".equals(d.culprit().name()) && "qa-broken.jar".equals(d.culprit().file())
                        && d.culprit().installed(),
                "the only installed jar missing from the loaded plugin list must be the culprit, got " + d.culprit());
        check(d.confidence() >= 90 && d.confidence() <= 100,
                "a fresh broken jar found by elimination must reach the AUTO threshold, got " + d.confidence());
        for (String code : List.of("NOT_LOADED", "RECENT_CHANGE", "KNOWN_SIGNATURE", "DETERMINISTIC", "ERROR_DETAIL")) {
            check(hasFactor(d, code), "confidence factor " + code + " must be explained");
        }
        check(!hasFactor(d, "DIRECT_STATEMENT") && !hasFactor(d, "REPEATED_BOOTS") && !hasFactor(d, "SINGLE_OCCURRENCE"),
                "elimination is not a direct statement; one boot is not a repetition");
        check(d.culprit().basis().contains("did not load"), "the basis must say why: " + d.culprit().basis());
        check(recommends(d, ActionType.QUARANTINE_ARTIFACT) && d.recommendedActions().get(0).target().equals("qa-broken.jar"),
                "quarantine must target the broken jar");
        check(analysis.serverStarts() == 1, "bootstrap, version and listener lines are one server start, got " + analysis.serverStarts());
        check(d.evidence().stream().anyMatch(line -> line.text().contains("Error loading plugin")), "evidence carries the log line");

        // Panel and platform jars are never the answer, even when they are the ones missing from the list
        Diagnosis panelOnly = only(analyze(List.of(dash, foo), paperBrokenBoot("Foo")), "PLUGIN_LOAD_FAILURE");
        check(!panelOnly.culprit().isArtifact() && panelOnly.confidence() <= 40 && !recommends(panelOnly, ActionType.QUARANTINE_ARTIFACT),
                "an unloaded panel jar must not be blamed or quarantined");

        // Two jars did not load: no reliable culprit
        ArtifactInfo second = artifact("other-broken.jar", "OtherBroken", "bukkit", "", first - 2 * MINUTE);
        Diagnosis two = only(analyze(List.of(dash, foo, broken, second), boot), "PLUGIN_LOAD_FAILURE");
        check(!two.culprit().isArtifact() && two.confidence() <= 40 && !recommends(two, ActionType.QUARANTINE_ARTIFACT),
                "two unexplained jars are ambiguous and must not be acted on");

        // A jar that appeared after the failure cannot have caused it
        ArtifactInfo later = artifact("qa-broken.jar", "QaBroken", "bukkit", "", first + 10 * MINUTE);
        Diagnosis dropped = only(analyze(List.of(dash, foo, later), boot), "PLUGIN_LOAD_FAILURE");
        check(!dropped.culprit().isArtifact(), "a jar written after the failure must not be blamed");

        // Without the server's loaded-plugin list there is nothing to eliminate against
        List<String> noList = new ArrayList<>();
        for (String line : boot) {
            if (!line.contains("Bukkit plugins") && !line.startsWith(" - ")) noList.add(line);
        }
        Diagnosis unknown = only(analyze(List.of(dash, foo, broken), noList.toArray(new String[0])), "PLUGIN_LOAD_FAILURE");
        check(!unknown.culprit().isArtifact() && unknown.confidence() <= 40, "no loaded list, no elimination");

        // A named jar still wins over elimination
        List<String> named = new ArrayList<>(List.of(boot));
        named.add(5, "[22:43:17] [ServerMain/ERROR]: Could not load 'plugins/qa-broken.jar' in folder 'plugins'");
        Diagnosis explicit = only(analyze(List.of(dash, foo, broken), named.toArray(new String[0])), "PLUGIN_LOAD_FAILURE");
        check(hasFactor(explicit, "DIRECT_STATEMENT") && !hasFactor(explicit, "NOT_LOADED"), "an explicit statement outranks elimination");

        // The log window may hold an older boot as well; today's jars say nothing about that boot's anonymous failure
        List<String> twoBoots = new ArrayList<>();
        for (String line : boot) twoBoots.add(line.replace("22:43", "21:43"));
        twoBoots.addAll(List.of(boot));
        Analysis window = analyze(List.of(dash, foo, broken), twoBoots.toArray(new String[0]));
        Diagnosis attributed = window.diagnoses().stream().filter(x -> x.culprit().isArtifact()).findFirst().orElseThrow();
        check(window.diagnoses().size() == 2 && "QaBroken".equals(attributed.culprit().name()) && attributed.occurrences() == 1
                        && window.diagnoses().stream().anyMatch(x -> !x.culprit().isArtifact()),
                "only the newest boot is attributed by elimination, the older failure stays unattributed: " + window.diagnoses());
        check(window.serverStarts() == 2, "two boots in the window");

        // Old unchanged jar: still found, but below the AUTO threshold
        ArtifactInfo old = artifact("qa-broken.jar", "QaBroken", "bukkit", "", first - 4 * DAY);
        Diagnosis stale = only(analyze(List.of(dash, foo, old), boot), "PLUGIN_LOAD_FAILURE");
        check(stale.culprit().isArtifact() && stale.confidence() >= 70 && stale.confidence() < 90 && !hasFactor(stale, "RECENT_CHANGE"),
                "an old jar found by elimination stays below the AUTO threshold, got " + stale.confidence());
    }

    private static void testBootSegments() {
        List<String> two = new ArrayList<>();
        for (int boot = 0; boot < 2; boot++) {
            two.add("[10:0" + boot + ":00] [ServerMain/INFO]: [bootstrap] Running Java 21");
            two.add("[10:0" + boot + ":01] [ServerMain/INFO]: [bootstrap] Loading Paper 1.21.3-82-ver/1.21.3@x (2024) for Minecraft 1.21.3");
            two.add("[10:0" + boot + ":09] [Server thread/INFO]: Starting minecraft server version 1.21.3");
            two.add("[10:0" + boot + ":10] [Server thread/INFO]: Starting Minecraft server on *:25565");
        }
        check(analyze(List.of(), two.toArray(new String[0])).serverStarts() == 2, "two boots of a Paper log are two server starts");
        check(analyze(List.of(), "[10:00:09] [Server thread/INFO]: Starting minecraft server version 1.21.3",
                "[10:00:10] [Server thread/INFO]: Starting Minecraft server on *:25565").serverStarts() == 1,
                "a log that begins after the bootstrap lines still counts one start per boot");
        check(analyze(List.of(), "[10:00:09] [Server thread/INFO]: Starting minecraft server version 1.21.3",
                "[10:00:10] [Server thread/INFO]: Starting Minecraft server on *:25565",
                "[10:30:09] [Server thread/INFO]: Starting minecraft server version 1.21.3",
                "[10:30:10] [Server thread/INFO]: Starting Minecraft server on *:25565").serverStarts() == 2,
                "a repeated marker kind opens the next boot");

        // One failure before and after the same start is not "repeated across restarts"
        ArtifactInfo broken = artifact("Foo.jar", "Foo", "bukkit", "com.foo", NOW - 3 * DAY);
        Diagnosis same = only(analyze(List.of(broken),
                "[10:00:00] [ServerMain/INFO]: [bootstrap] Running Java 21",
                "[10:00:03] [ServerMain/ERROR]: Could not load 'plugins/Foo.jar' in folder 'plugins'",
                "org.bukkit.plugin.InvalidPluginException: boom",
                "[10:00:09] [Server thread/INFO]: Starting minecraft server version 1.21.3",
                "[10:00:12] [Server thread/ERROR]: Could not load 'plugins/Foo.jar' in folder 'plugins'",
                "org.bukkit.plugin.InvalidPluginException: boom"), "PLUGIN_LOAD_FAILURE");
        check(!hasFactor(same, "REPEATED_BOOTS"), "failures inside one boot must not count as a repetition across restarts");
    }

    private static void testMissingDependency() {
        String[] lines = {
                "[12:00:10 ERROR]: Error occurred while enabling Foo v1.2 (Is it up to date?)",
                "java.lang.NoClassDefFoundError: net/milkbowl/vault/economy/Economy",
                "\tat com.foo.economy.Hook.<init>(Hook.java:12) ~[Foo-1.2.jar:?]",
                "\tat com.foo.Foo.onEnable(Foo.java:30) ~[Foo-1.2.jar:?]",
                "\tat org.bukkit.plugin.java.JavaPlugin.setEnabled(JavaPlugin.java:279) ~[paper-api-1.21.4.jar:?]",
                "Caused by: java.lang.ClassNotFoundException: net.milkbowl.vault.economy.Economy",
                "\tat org.bukkit.plugin.java.PluginClassLoader.loadClass0(PluginClassLoader.java:152) ~[paper-1.21.4.jar:?]"};
        ArtifactInfo foo = artifact("Foo-1.2.jar", "Foo", "bukkit", "com.foo", NOW - 2 * DAY, "Vault");
        ArtifactInfo bar = artifact("Bar.jar", "Bar", "bukkit", "com.bar", NOW - 2 * DAY);
        Diagnosis d = only(analyze(List.of(foo, bar), lines), "MISSING_DEPENDENCY");
        check("Foo".equals(d.culprit().name()) && d.culprit().installed(), "the enabling plugin Foo must be blamed, not Bar");
        check(hasFactor(d, "STACK_TOP_FRAME") && hasFactor(d, "DIRECT_STATEMENT") && hasFactor(d, "DEPENDENCY_GRAPH"),
                "frames, the direct statement and the dependency graph must all contribute");
        check(d.confidence() >= 90, "a fully corroborated missing dependency must be highly confident, got " + d.confidence());
        check(d.summary().contains("net.milkbowl.vault.economy.Economy"), "the missing class must be named in the summary");
        check(recommends(d, ActionType.QUARANTINE_ARTIFACT), "quarantine must be offered for the failing plugin");

        // Frames only: top frame without any statement
        Diagnosis frames = only(analyze(List.of(foo),
                "[12:00:10 ERROR]: java.lang.NoClassDefFoundError: com/other/Lib",
                "\tat com.foo.Foo.onEnable(Foo.java:30) ~[Foo-1.2.jar:?]"), "MISSING_DEPENDENCY");
        check("Foo".equals(frames.culprit().name()) && hasFactor(frames, "STACK_TOP_FRAME") && !hasFactor(frames, "DIRECT_STATEMENT"),
                "stack frames alone attribute the culprit, without a direct statement");
        check(frames.confidence() < d.confidence() && frames.confidence() >= 30 && frames.confidence() < 90,
                "frames alone must give a moderate confidence, got " + frames.confidence());

        // No installed artifact is involved: culprit unknown, low confidence, no quarantine
        Diagnosis unknown = only(analyze(List.of(foo),
                "[12:00:20 ERROR]: java.lang.NoClassDefFoundError: com/unknown/Lib",
                "\tat org.bukkit.plugin.SimplePluginManager.loadPlugin(SimplePluginManager.java:1) ~[paper-api.jar:?]"), "MISSING_DEPENDENCY");
        check("UNKNOWN".equals(unknown.culprit().kind()) && unknown.confidence() <= 40 && !recommends(unknown, ActionType.QUARANTINE_ARTIFACT),
                "without evidence the culprit stays unknown and nothing is quarantined");
        check(unknown.title().contains("com.unknown.Lib"), "an unknown culprit still names the missing class");
        check(unknown.changeMyMind().stream().anyMatch(text -> text.contains("naming an installed")),
                "the diagnosis must say which evidence would identify the culprit");

        // A single mention in a log line is weaker than an explicit statement
        Diagnosis mention = only(analyze(List.of(artifact("ExamplePlugin.jar", "ExamplePlugin", "bukkit", "test", NOW - 3 * DAY, "MissingDependency")),
                "[Server thread/ERROR]: ExamplePlugin failed with NoClassDefFoundError: MissingDependency"), "MISSING_DEPENDENCY");
        check("ExamplePlugin".equals(mention.culprit().name()) && hasFactor(mention, "NAME_MENTION") && mention.confidence() < 70,
                "a bare mention counts less than a statement, got " + mention.confidence());
    }

    private static void testModLoaderRules() {
        ArtifactInfo example = new ArtifactInfo("ExampleMod-1.0.jar", "mods", "examplemod", "fabric", List.of("examplemod"),
                List.of("com.example.mod"), List.of(), List.of(), List.of(), NOW - 3 * DAY);
        Diagnosis mixin = only(analyze(List.of(example),
                "[12:01:00] [main/ERROR] [mixin/]: Mixin apply failed examplemod.mixins.json:ServerLevelMixin -> net.minecraft.server.level.ServerLevel: org.spongepowered.asm.mixin.injection.throwables.InvalidInjectionException Critical injection failure: @Inject annotation on tick could not find any targets",
                "\tat org.spongepowered.asm.mixin.injection.struct.InjectionInfo.postInject(InjectionInfo.java:473) ~[sponge-mixin-0.15.jar:?]"),
                "MIXIN_FAILURE");
        check("examplemod".equals(mixin.culprit().name()) && "MIXIN".equals(mixin.category()), "the mixin config name identifies the mod");
        check(mixin.confidence() >= 60 && mixin.confidence() < 90, "a mixin failure naming the mod is confident but not auto-actionable, got " + mixin.confidence());

        ArtifactInfo cool = new ArtifactInfo("CoolMod-1.0.jar", "mods", "coolmod", "neoforge", List.of(), List.of("com.cool"),
                List.of(), List.of("geckolib"), List.of(), NOW - 3 * DAY);
        Diagnosis neo = only(analyze(List.of(cool),
                "[12:02:00] [main/ERROR] [net.neoforged.fml.loading.ModSorter/LOADING]: Missing or unsupported mandatory dependencies:",
                "\tMod ID: 'geckolib', Requested by: 'coolmod', Expected range: '[4.0,)', Actual version: '[MISSING]'"),
                "MISSING_DEPENDENCY");
        check("coolmod".equals(neo.culprit().name()) && hasFactor(neo, "DEPENDENCY_GRAPH"),
                "the NeoForge 'Requested by' mod is blamed, not the missing library");

        Diagnosis fabric = only(analyze(List.of(cool),
                "[12:03:00] [main/ERROR] [net.fabricmc.loader.impl.FabricLoader]: Incompatible mods found!",
                "net.fabricmc.loader.impl.FormattedException: Some of your mods are incompatible with the game or each other!",
                "\t - Mod 'Cool Mod' (coolmod) 1.0 requires version 0.5 or later of mod 'Fabric API' (fabric-api), which is missing!"),
                "MOD_LOAD_FAILURE");
        check("coolmod".equals(fabric.culprit().name()), "Fabric loader messages blame the mod, never 'Fabric API'");

        ArtifactInfo modA = new ArtifactInfo("ModA.jar", "mods", "moda", "fabric", List.of(), List.of("a.mod"), List.of(), List.of(), List.of(), NOW - 3 * DAY);
        ArtifactInfo modB = new ArtifactInfo("ModB.jar", "mods", "modb", "fabric", List.of(), List.of("b.mod"), List.of(), List.of(), List.of(), NOW - 3 * DAY);
        Diagnosis competing = only(analyze(List.of(modA, modB),
                "[12:03:30] [main/ERROR] [net.fabricmc.loader.impl.FabricLoader]: Incompatible mods found!",
                "\t - Mod 'Mod A' (moda) 1.0 conflicts with mod 'Mod B' (modb) 2.0"), "MOD_LOAD_FAILURE");
        check(hasFactor(competing, "COMPETING_CULPRIT"), "two equally implicated mods must lower the confidence");
        check(competing.alternatives().stream().anyMatch(h -> h.title().contains("modb")),
                "the competing mod must appear among the alternative hypotheses");

        Diagnosis java = only(analyze(List.of(artifact("Modern-2.0.jar", "Modern", "bukkit", "com.modern", NOW - 3 * DAY)),
                "[12:03:40 ERROR]: Error occurred while enabling Modern v2.0 (Is it up to date?)",
                "java.lang.UnsupportedClassVersionError: com/modern/Main has been compiled by a more recent version of the Java Runtime (class file version 65.0)"),
                "JAVA_INCOMPATIBLE");
        check("Modern".equals(java.culprit().name()) && "INCOMPATIBLE".equals(java.category()), "newer Java requirement is attributed");
    }

    /** Typical NeoForge and Fabric start-up failures, as printed by the loaders (ForgeDash / FabricDash hosts). */
    private static void testNeoForgeAndFabricLogs() {
        ArtifactInfo cool = new ArtifactInfo("CoolMod-1.0.jar", "mods", "coolmod", "neoforge", List.of(), List.of("com.cool"),
                List.of(), List.of(), List.of(), NOW - 3 * DAY);
        ArtifactInfo fab = new ArtifactInfo("fabcool-2.0.jar", "mods", "fabcool", "fabric", List.of("fabcool"), List.of("net.fab.cool"),
                List.of(), List.of(), List.of(), NOW - 3 * DAY);
        List<ArtifactInfo> installed = List.of(cool, fab);

        // NeoForge: "Mod loading has failed" with a ModLoadingException that names the mod in parentheses
        Diagnosis loading = only(analyze(installed,
                "[17Oct2026 12:00:01.123] [main/FATAL] [net.neoforged.fml.loading.FMLLoader/]: Mod loading has failed",
                "net.neoforged.fml.ModLoadingException: Cool Mod (coolmod) has failed to load correctly",
                "\tat net.neoforged.fml.ModLoader.gatherAndInitializeMods(ModLoader.java:190) ~[loader-4.0.8.jar%23123!/:4.0]"),
                "MOD_LOAD_FAILURE");
        check("coolmod".equals(loading.culprit().name()) && loading.culprit().isArtifact(),
                "'has failed to load correctly (coolmod)' must name the mod, got " + loading.culprit().name());
        check(loading.confidence() >= 70, "a named NeoForge mod load failure is confident, got " + loading.confidence());
        check(recommends(loading, ActionType.QUARANTINE_ARTIFACT), "a mod load failure recommends the quarantine");

        // The bare headline without any exception class still counts
        Diagnosis bare = only(analyze(installed,
                "[17Oct2026 12:00:02.000] [main/ERROR] [net.neoforged.fml.ModLoader/LOADING]: Mod loading has failed"),
                "MOD_LOAD_FAILURE");
        check(!bare.culprit().isArtifact() && bare.confidence() <= 40, "an unattributed loader failure stays vague, got " + bare.confidence());

        // Failed to load mod + qualified exception class
        Diagnosis failed = only(analyze(installed,
                "[17Oct2026 12:00:03.000] [main/ERROR] [net.neoforged.fml.ModLoader/LOADING]: Failed to load mod coolmod",
                "net.neoforged.fml.ModLoadingException: Cool Mod (coolmod) encountered an error while dispatching the net.neoforged.fml.event.lifecycle.FMLCommonSetupEvent event",
                "\tat net.neoforged.fml.ModLoader.dispatchParallelEvent(ModLoader.java:253) ~[loader-4.0.8.jar%23123!/:4.0]",
                "Caused by: java.lang.IllegalStateException: boom",
                "\tat com.cool.CoolMod.setup(CoolMod.java:44) ~[CoolMod-1.0.jar%23125!/:?]"),
                "MOD_LOAD_FAILURE");
        check("coolmod".equals(failed.culprit().name()) && failed.confidence() >= 70, "Failed to load mod + frames blame the mod, got "
                + failed.culprit().name() + " " + failed.confidence());

        // Forge style fully qualified exception inside a "Caused by" only
        Diagnosis caused = only(analyze(installed,
                "[17Oct2026 12:00:04.000] [main/ERROR] [net.neoforged.fml.loading.FMLLoader/]: Crash while loading",
                "Caused by: net.neoforged.fml.ModLoadingException: Mod coolmod failed"),
                "MOD_LOAD_FAILURE");
        check("coolmod".equals(caused.culprit().name()), "a mod id inside the exception text is attributed, got " + caused.culprit().name());

        // Invalid mod file (broken descriptor / not a mod)
        Diagnosis invalid = only(analyze(installed,
                "[17Oct2026 12:00:05.000] [main/ERROR] [net.neoforged.fml.loading.moddiscovery.ModDiscoverer/SCAN]: Invalid mod file found /srv/mc/mods/CoolMod-1.0.jar",
                "net.neoforged.fml.loading.moddiscovery.InvalidModFileException: Missing neoforge.mods.toml"),
                "MOD_LOAD_FAILURE");
        check("coolmod".equals(invalid.culprit().name()), "an invalid mod file is attributed by its jar name, got " + invalid.culprit().name());

        // NeoForge dependency table
        Diagnosis dependency = only(analyze(installed,
                "[17Oct2026 12:00:06.000] [main/ERROR] [net.neoforged.fml.loading.ModSorter/LOADING]: Missing or unsupported mandatory dependencies:",
                "\tMod ID: 'geckolib', Requested by: 'coolmod', Expected range: '[4.0,)', Actual version: '[MISSING]'"),
                "MISSING_DEPENDENCY");
        check("coolmod".equals(dependency.culprit().name()), "the requesting mod is blamed, not geckolib");

        // Fabric: incompatible mods
        Diagnosis incompatible = only(analyze(installed,
                "[12:00:07] [main/ERROR] [net.fabricmc.loader.impl.FabricLoader]: Incompatible mods found!",
                "net.fabricmc.loader.impl.FormattedException: Some of your mods are incompatible with the game or each other!",
                "A potential solution has been determined, this may resolve your problem:",
                "\t - Install fabric-api, any version.",
                "\t - Mod 'FabCool' (fabcool) 2.0 requires any version of mod 'Fabric API' (fabric-api), which is missing!"),
                "MOD_LOAD_FAILURE");
        check("fabcool".equals(incompatible.culprit().name()), "Fabric incompatible mods blame the requiring mod, got " + incompatible.culprit().name());

        // Fabric: mod resolution, real wording
        Diagnosis resolution = only(analyze(installed,
                "[12:00:08] [main/ERROR] [net.fabricmc.loader.impl.FabricLoader]: Mod resolution encountered an incompatible mod set!",
                "\t - Mod 'FabCool' (fabcool) 2.0 requires version 1.21 of 'Minecraft' (minecraft), but only the wrong version is present: 1.20.1!"),
                "MOD_LOAD_FAILURE");
        check("fabcool".equals(resolution.culprit().name()), "mod resolution failure blames the mod, got " + resolution.culprit().name());

        // Fabric: entrypoint failure names the providing mod
        Diagnosis entrypoint = only(analyze(installed,
                "[12:00:09] [main/ERROR] [net.fabricmc.loader.impl.FabricLoader]: Could not execute entrypoint stage 'main' due to errors, provided by 'fabcool'!",
                "net.fabricmc.loader.api.EntrypointException: Exception while loading entries for entrypoint 'main' provided by 'fabcool'",
                "\tat net.fabricmc.loader.impl.entrypoint.EntrypointUtils.lambda$invoke0$0(EntrypointUtils.java:51) ~[fabric-loader-0.16.5.jar:?]",
                "Caused by: java.lang.NullPointerException: no config",
                "\tat net.fab.cool.FabCool.onInitialize(FabCool.java:18) ~[fabcool-2.0.jar:?]"),
                "MOD_LOAD_FAILURE");
        check("fabcool".equals(entrypoint.culprit().name()) && entrypoint.confidence() >= 70,
                "a Fabric entrypoint failure names the mod, got " + entrypoint.culprit().name() + " " + entrypoint.confidence());

        // Fabric: mixin failure in the real loader wording, and the older wording
        Diagnosis mixinReal = only(analyze(installed,
                "[12:00:10] [main/ERROR] [mixin/]: Mixin apply for mod fabcool failed fabcool.mixins.json:ServerWorldMixin from mod fabcool -> net.minecraft.server.world.ServerWorld: org.spongepowered.asm.mixin.transformer.throwables.MixinTransformerError: An unexpected critical error was encountered"),
                "MIXIN_FAILURE");
        check("fabcool".equals(mixinReal.culprit().name()), "Mixin apply for mod X failed names X, got " + mixinReal.culprit().name());
        Diagnosis mixinOld = only(analyze(installed,
                "[12:00:11] [main/ERROR] [mixin/]: Mixin apply failed coolmod.mixins.json:LevelMixin -> net.minecraft.world.level.Level: org.spongepowered.asm.mixin.injection.throwables.InvalidInjectionException"),
                "MIXIN_FAILURE");
        check("coolmod".equals(mixinOld.culprit().name()), "Mixin apply failed names the mixin config's mod, got " + mixinOld.culprit().name());

        // Not a finding: harmless loader chatter
        Analysis chatter = analyze(installed,
                "[17Oct2026 12:00:12.000] [main/INFO] [net.neoforged.fml.loading.ModSorter/LOADING]: Mod loading has finished",
                "[17Oct2026 12:00:13.000] [main/INFO] [net.fabricmc.loader.impl.FabricLoader]: Loading 42 mods: fabcool@2.0",
                "[17Oct2026 12:00:14.000] [main/WARN] [net.neoforged.fml.loading.moddiscovery.ModFileParser/LOADING]: Mod file CoolMod-1.0.jar has no update checker");
        check(chatter.diagnoses().isEmpty(), "loader info lines must not raise findings, got "
                + chatter.diagnoses().stream().map(Diagnosis::ruleId).toList());
    }

    /**
     * ForgeDash / FabricDash end to end with the real manager: real jar descriptors in {@code mods/}, loader style log
     * lines, the quarantine and its undo in the mods folder, and the panel's own jar is never touched.
     */
    private static void testModServersEndToEnd() throws Exception {
        String neoToml = "modLoader=\"javafml\"\nloaderVersion=\"[1,)\"\nlicense=\"MIT\"\n[[mods]]\nmodId=\"coolmod\"\nversion=\"1.0\"\n"
                + "[[dependencies.coolmod]]\nmodId=\"neoforge\"\ntype=\"required\"\n";
        try (Fixture f = new Fixture("AUTO")) {
            Files.createDirectories(f.root.resolve("mods"));
            Path jar = f.modJar("CoolMod-1.0.jar", 5, "META-INF/neoforge.mods.toml", neoToml, "com/cool/CoolMod.class", "x");
            var artifacts = f.manager.autopilotArtifacts();
            check(artifacts.stream().anyMatch(a -> a.fileName().equals("CoolMod-1.0.jar") && a.id().equals("coolmod")
                            && a.loader().equals("neoforge") && a.folder().equals("mods") && a.mainPackages().contains("com.cool")),
                    "the NeoForge descriptor and top package are read from mods/: " + artifacts);
            f.log(List.of(
                    "[" + stamp(f.clock, 70) + "] [main/INFO] [net.neoforged.fml.loading.FMLLoader/]: ModLauncher running: args [--launchTarget, forgeserver]",
                    "[" + stamp(f.clock, 60) + "] [main/FATAL] [net.neoforged.fml.loading.FMLLoader/]: Mod loading has failed",
                    "net.neoforged.fml.ModLoadingException: Cool Mod (coolmod) has failed to load correctly",
                    "\tat net.neoforged.fml.ModLoader.gatherAndInitializeMods(ModLoader.java:190) ~[loader-4.0.8.jar%23123!/:4.0]",
                    "Caused by: java.lang.IllegalStateException: boom",
                    "\tat com.cool.CoolMod.<init>(CoolMod.java:30) ~[CoolMod-1.0.jar%23125!/:?]"));
            Evaluation evaluation = f.engine.evaluate();
            Diagnosis d = evaluation.analysis().diagnoses().get(0);
            check("coolmod".equals(d.culprit().name()) && "mods".equals(d.culprit().folder()) && d.confidence() >= 90,
                    "a fresh NeoForge mod that fails to load reaches the AUTO threshold: " + d.culprit().name() + " " + d.confidence());
            check(!Files.exists(jar) && f.row("QUARANTINE_ARTIFACT").undoToken().startsWith("quarantine:"),
                    "AUTO moves the jar out of mods/ and journals an undo token");
            check(f.engine.undo(f.row("QUARANTINE_ARTIFACT").id(), "admin").ok() && Files.exists(jar),
                    "undo puts the jar back into mods/");
        }

        try (Fixture f = new Fixture("APPROVE")) {
            Files.createDirectories(f.root.resolve("mods"));
            String fabricJson = "{\"schemaVersion\":1,\"id\":\"fabcool\",\"version\":\"2.0\",\"entrypoints\":{\"main\":[\"net.fab.cool.FabCool\"]},"
                    + "\"depends\":{\"fabricloader\":\">=0.15\",\"fabric-api\":\"*\"}}";
            Path jar = f.modJar("fabcool-2.0.jar", 5, "fabric.mod.json", fabricJson, "net/fab/cool/FabCool.class", "x");
            var artifacts = f.manager.autopilotArtifacts();
            check(artifacts.stream().anyMatch(a -> a.id().equals("fabcool") && a.loader().equals("fabric") && a.mainPackages().contains("net.fab.cool")),
                    "the Fabric descriptor and entrypoint package are read from mods/: " + artifacts);
            f.log(List.of(
                    "[" + stamp(f.clock, 70) + "] [main/INFO] (FabricLoader) Loading Minecraft 1.21.8 with Fabric Loader 0.19.5",
                    "[" + stamp(f.clock, 60) + "] [main/ERROR] (FabricLoader) Could not execute entrypoint stage 'main' due to errors, provided by 'fabcool'!",
                    "net.fabricmc.loader.api.EntrypointException: Exception while loading entries for entrypoint 'main' provided by 'fabcool'",
                    "\tat net.fabricmc.loader.impl.entrypoint.EntrypointUtils.lambda$invoke0$0(EntrypointUtils.java:51) ~[fabric-loader-0.19.5.jar:?]",
                    "Caused by: java.lang.NullPointerException: no config",
                    "\tat net.fab.cool.FabCool.onInitialize(FabCool.java:18) ~[fabcool-2.0.jar:?]"));
            Evaluation evaluation = f.engine.evaluate();
            Diagnosis d = evaluation.analysis().diagnoses().get(0);
            check("fabcool".equals(d.culprit().name()) && d.confidence() >= 90 && "MOD_LOAD_FAILURE".equals(d.ruleId()),
                    "a Fabric entrypoint failure is named with high confidence: " + d.culprit().name() + " " + d.confidence());
            check(Files.exists(jar) && f.engine.pending().stream().anyMatch(e -> e.action().equals("QUARANTINE_ARTIFACT")
                            && e.target().equals("fabcool-2.0.jar")), "APPROVE queues the quarantine of the mod jar and moves nothing");
        }

        // The panel's own jar (mod file names carry the Minecraft version) is never blamed or acted upon
        try (Fixture f = new Fixture("AUTO")) {
            Files.createDirectories(f.root.resolve("mods"));
            Path panel = f.modJar("forgedash-mc1.21.8-5.0.0.jar", 5, "META-INF/neoforge.mods.toml",
                    "modLoader=\"javafml\"\nloaderVersion=\"[1,)\"\nlicense=\"x\"\n[[mods]]\nmodId=\"forgedash\"\nversion=\"5.0.0\"\n", "dash/AdminWebServer.class", "x");
            f.log(List.of(
                    "[" + stamp(f.clock, 70) + "] [main/INFO] [net.neoforged.fml.loading.FMLLoader/]: ModLauncher running: args [--launchTarget, forgeserver]",
                    "[" + stamp(f.clock, 60) + "] [main/FATAL] [net.neoforged.fml.loading.FMLLoader/]: Mod loading has failed",
                    "net.neoforged.fml.ModLoadingException: ForgeDash (forgedash) has failed to load correctly",
                    "Caused by: java.lang.IllegalStateException: boom",
                    "\tat dash.AdminWebServer.start(AdminWebServer.java:1) ~[forgedash-mc1.21.8-5.0.0.jar%23125!/:?]"));
            Evaluation evaluation = f.engine.evaluate();
            Diagnosis d = evaluation.analysis().diagnoses().get(0);
            check("PANEL".equals(d.culprit().kind()) && d.recommendedActions().stream().noneMatch(a -> a.type() == ActionType.QUARANTINE_ARTIFACT),
                    "a failure of the panel mod is attributed to the panel and gets no quarantine: " + d.culprit());
            check(Files.exists(panel) && f.engine.journal(20).stream().noneMatch(e -> e.action().equals("QUARANTINE_ARTIFACT")),
                    "the panel jar stays in mods/ and no quarantine is journaled, even in AUTO");
        }

        // A loaded mod jar is locked on Windows: the move fails safely, the jar stays, no empty quarantine directories remain
        if (System.getProperty("os.name", "").toLowerCase(java.util.Locale.ROOT).contains("win")) {
            try (Fixture f = new Fixture("APPROVE")) {
                Path locked = f.modJar("qa-broken.jar", 5, "fabric.mod.json", "{\"schemaVersion\":1,\"id\":\"qa_broken\",\"version\":\"1.0\"}");
                try (java.io.FileInputStream hold = new java.io.FileInputStream(locked.toFile())) {
                    ActionOutcome moved = f.manager.quarantineArtifactTracked("qa-broken.jar", "tester");
                    check(!moved.ok() && moved.message().contains("still has qa-broken.jar open") && !moved.message().contains(f.root.toString()),
                            "a locked jar gives a plain explanation without local paths, got: " + moved.message());
                    check(Files.exists(locked), "the locked jar stays where it is");
                    Path quarantine = f.data.resolve("safe-mode-quarantine");
                    boolean leftovers = Files.isDirectory(quarantine) && Files.list(quarantine).findAny().isPresent();
                    check(!leftovers, "a failed move leaves no empty quarantine directory behind");
                }
            }
        }

        // Fabric's parenthesised logger format is parsed like the bracket format
        Diagnosis paren = only(analyze(List.of(new ArtifactInfo("fabcool-2.0.jar", "mods", "fabcool", "fabric", List.of(), List.of("net.fab.cool"),
                        List.of(), List.of(), List.of(), NOW - 3 * DAY)),
                "[12:30:09] [main/ERROR] (FabricLoader) Could not execute entrypoint stage 'main' due to errors, provided by 'fabcool'!"),
                "MOD_LOAD_FAILURE");
        check("fabcool".equals(paren.culprit().name()), "the (FabricLoader) logger style still names the mod, got " + paren.culprit().name());
    }

    private static void testSystemRules() {
        // Out of memory
        Diagnosis oom = only(analyze(List.of(),
                "[12:04:00 ERROR]: java.lang.OutOfMemoryError: Java heap space",
                "\tat java.base/java.util.Arrays.copyOf(Arrays.java:3512)",
                "\tat net.minecraft.server.MinecraftServer.tickServer(MinecraftServer.java:100) ~[paper-1.21.4.jar:?]"), "OOM");
        check("MEMORY".equals(oom.category()) && "SYSTEM".equals(oom.culprit().kind()) && oom.confidence() >= 45 && oom.confidence() <= 70,
                "OOM is a system finding with moderate confidence, got " + oom.confidence());
        check(recommends(oom, ActionType.NOTIFY) && !recommends(oom, ActionType.QUARANTINE_ARTIFACT), "OOM must never quarantine");
        ArtifactInfo foo = artifact("Foo-1.2.jar", "Foo", "bukkit", "com.foo", NOW - 3 * DAY);
        Diagnosis oomPlugin = only(analyze(List.of(foo),
                "[12:04:00 ERROR]: java.lang.OutOfMemoryError: Java heap space",
                "\tat com.foo.cache.Store.load(Store.java:5) ~[Foo-1.2.jar:?]"), "OOM");
        check("Foo".equals(oomPlugin.culprit().name()) && oomPlugin.confidence() < 50 && !recommends(oomPlugin, ActionType.QUARANTINE_ARTIFACT),
                "frames may suggest a leaking plugin but with low confidence and no automatic action, got " + oomPlugin.confidence());

        // Watchdog
        Diagnosis watchdog = only(analyze(List.of(),
                "[12:04:00 ERROR]: --- DO NOT REPORT THIS TO PAPER - THIS IS NOT A BUG OR A CRASH  - git-Paper-100 ---",
                "[12:04:00 ERROR]: The server has not responded for 10 seconds! Creating thread dump",
                "[12:04:01 ERROR]: A single server tick took 60.00 seconds (should be max 0.05)",
                "[12:04:01 ERROR]: Considering it to be crashed, server will forcibly shutdown."), "WATCHDOG");
        check("critical".equals(watchdog.severity()) && watchdog.occurrences() == 3 && watchdog.confidence() >= 55,
                "a watchdog stall is critical and repeated lines collapse, got " + watchdog.confidence());

        // Port in use
        Diagnosis port = only(analyze(List.of(),
                "[12:05:00 ERROR]: **** FAILED TO BIND TO PORT!",
                "[12:05:00 WARN]: The exception was: java.net.BindException: Address already in use",
                "[12:05:00 WARN]: Perhaps a server is already running on that port?"), "PORT_IN_USE");
        check("PORT".equals(port.category()) && "SYSTEM".equals(port.culprit().kind()) && port.confidence() >= 60,
                "port conflicts are system findings");
        check(!recommends(port, ActionType.QUARANTINE_ARTIFACT) && recommends(port, ActionType.NOTIFY), "port conflicts only notify");

        // Disk full: the free-space probe is what makes it confident enough for automatic cleanup
        String[] disk = new String[9];
        for (int i = 0; i < 3; i++) {
            disk[i * 3] = "[12:06:0" + i + " ERROR]: Failed to save world";
            disk[i * 3 + 1] = "java.io.IOException: No space left on device";
            disk[i * 3 + 2] = "\tat java.base/sun.nio.ch.FileDispatcherImpl.write0(Native Method)";
        }
        Diagnosis lowDisk = only(analyze(List.of(), hints(1, 100L * 1024L * 1024L), disk), "DISK_FULL");
        check(lowDisk.confidence() >= 90 && hasFactor(lowDisk, "PLATFORM_PROBE") && recommends(lowDisk, ActionType.APPLY_RETENTION),
                "repeated disk errors on a nearly full volume must be confident, got " + lowDisk.confidence());
        Diagnosis unknownDisk = only(analyze(List.of(), hints(1, -1), disk), "DISK_FULL");
        check(unknownDisk.confidence() < 90 && unknownDisk.confidence() >= 60, "without a probe the disk finding stays below 90, got " + unknownDisk.confidence());
        Diagnosis roomyDisk = only(analyze(List.of(), hints(1, 50L * 1024L * 1024L * 1024L), disk), "DISK_FULL");
        check(hasFactor(roomyDisk, "CONFLICTING_PROBE") && roomyDisk.confidence() < unknownDisk.confidence(),
                "a volume with plenty of free space must contradict the log");

        // Crash reports (any log level) and hs_err
        Diagnosis crash = only(analyze(List.of(),
                "[12:07:00 INFO]: This crash report has been saved to: /srv/mc/crash-reports/crash-2026-10-17_12.07.00-server.txt"), "CRASH_REPORT");
        check("CRASH".equals(crash.category()) && "critical".equals(crash.severity()), "crash reports are critical");
        Diagnosis jvm = only(analyze(List.of(),
                "[12:07:00 ERROR]: # A fatal error has been detected by the Java Runtime Environment:"), "CRASH_REPORT");
        check("SYSTEM".equals(jvm.culprit().kind()), "a JVM crash has no plugin culprit");

        // Corruption and world errors
        Diagnosis corrupt = only(analyze(List.of(), "[12:08:00 WARN]: Skipping corrupt player data for Alex"), "CORRUPTION");
        check("warning".equals(corrupt.severity()) && corrupt.confidence() <= 30, "a single corrupt-file warning is weak evidence");
        Diagnosis world = only(analyze(List.of(),
                "[12:08:10 ERROR]: Failed to load chunk [12, -4]",
                "java.io.IOException: Chunk file at r.0.-1.mca is in the wrong location"), "WORLD_ERROR");
        check("WORLD".equals(world.category()) && world.confidence() <= 70 && recommends(world, ActionType.CAPTURE_SNAPSHOT),
                "world errors recommend a snapshot and never claim high confidence");

        // Invalid configuration names the plugin folder
        Diagnosis config = only(analyze(List.of(foo),
                "[12:09:00 ERROR]: Cannot load plugins/Foo/config.yml",
                "org.bukkit.configuration.InvalidConfigurationException: mapping values are not allowed here"), "CONFIG_INVALID");
        check("Foo".equals(config.culprit().name()) && recommends(config, ActionType.RESTORE_CONFIG_FROM_SNAPSHOT),
                "an invalid config blames its plugin and offers a snapshot restore");

        // Repeated exception from one artifact needs three occurrences and stays capped
        List<String> repeated = new ArrayList<>();
        for (int i = 0; i < 3; i++) {
            repeated.add("[12:10:0" + i + " ERROR]: Could not pass event PlayerMoveEvent to Foo v1.2");
            repeated.add("org.bukkit.event.EventException: null");
            repeated.add("\tat org.bukkit.plugin.EventExecutor$1.execute(EventExecutor.java:70) ~[paper-api.jar:?]");
            repeated.add("Caused by: java.lang.NullPointerException: Cannot invoke \"Object.toString()\" because \"x\" is null");
            repeated.add("\tat com.foo.listener.MoveListener.onMove(MoveListener.java:44) ~[Foo-1.2.jar:?]");
        }
        Diagnosis exceptions = only(analyze(List.of(foo), repeated.toArray(new String[0])), "REPEATED_EXCEPTION");
        check("Foo".equals(exceptions.culprit().name()) && exceptions.occurrences() == 3 && exceptions.confidence() <= 70,
                "repeated exceptions blame the artifact but never exceed 70, got " + exceptions.confidence());
        Analysis once = analyze(List.of(foo), repeated.subList(0, 5).toArray(new String[0]));
        check(once.diagnoses().isEmpty() && once.unclassifiedErrors() == 1,
                "one exception is not a finding (the old 'exception' rule alone is gone)");
    }

    private static void testNoiseAndFalsePositives() {
        ArtifactInfo foo = artifact("Foo-1.2.jar", "Foo", "bukkit", "com.foo", NOW - 3 * DAY);
        Analysis harmless = analyze(List.of(foo),
                "[12:11:00 WARN]: Alex moved too quickly! -1.0,0.0,2.5",
                "[12:11:01 WARN]: Failed to verify username!",
                "[12:11:02 INFO]: <Alex> I got a NoClassDefFoundError lol",
                "[12:11:03 WARN]: [Foo] Loaded class org.x.Y from Bar v1 which is not a depend, softdepend or loadbefore of Foo",
                "[12:11:04 INFO]: Alex lost connection: Disconnected",
                "[12:11:05 WARN]: Legacy plugin Foo v1.2 does not specify an api-version.",
                "[12:11:06 WARN]: Alex (/127.0.0.1:5000) lost connection: Timed out",
                "[12:11:07 ERROR]: java.io.IOException: Connection reset by peer",
                "\tat java.base/sun.nio.ch.SocketDispatcher.read0(Native Method)",
                "[12:11:08 WARN]: Can't keep up! Is the server overloaded? Running 2500ms or 50 ticks behind",
                "[12:11:09 INFO]: Done (12.5s)! For help, type \"help\"",
                "[12:11:10 INFO]: <Steve> java.lang.OutOfMemoryError is a funny word",
                "[12:11:11 INFO]: Steve issued server command: /help OutOfMemoryError",
                "[12:11:12 INFO]: Foo is checking for updates... new version available");
        check(harmless.diagnoses().isEmpty(), "harmless warnings and chat must not produce a diagnosis but got "
                + harmless.diagnoses().stream().map(Diagnosis::title).toList());
        check(harmless.noiseLines() >= 6, "known harmless lines are counted as noise, got " + harmless.noiseLines());

        // Noise never hides a real failure that shares a log
        Analysis mixed = analyze(List.of(foo),
                "[12:11:00 WARN]: Alex moved too quickly! -1.0,0.0,2.5",
                "[12:11:30 ERROR]: java.lang.OutOfMemoryError: Java heap space");
        only(mixed, "OOM");
    }

    /** The ordinary start log of a NeoForge and a Fabric dev server on Windows (oshi probe failures) must stay silent. */
    private static void testModServerStartupNoise() {
        List<ArtifactInfo> installed = List.of(artifact("forgedash-mc26.3-5.0.0.jar", "forgedash", "neoforge", "dash", NOW - 3 * DAY));
        Analysis neoforge = analyze(installed,
                "[17Oct2026 12:00:01.000] [main/INFO] [net.neoforged.fml.loading.FMLLoader/]: Built game content classloader in 20ms",
                "[17Oct2026 12:00:19.888] [main/ERROR] [oshi.driver.windows.registry.HkeyPerformanceDataUtil/]: Unable to locate English counter names in registry Perflib 009. Counters may need to be rebuilt: ",
                "com.sun.jna.platform.win32.Win32Exception: The parameter is incorrect.",
                "\tat com.sun.jna.platform.win32.Advapi32Util.registryGetStringArray(Advapi32Util.java:921) ~[jna-platform-5.17.0.jar:?]",
                "[17Oct2026 12:00:19.895] [main/WARN] [oshi.util.platform.windows.PerfCounterQuery/]: Unable to locate English counter names in registry Perflib 009. Assuming English counters. Error 0x80070057.",
                "[17Oct2026 12:00:20.189] [main/WARN] [net.minecraft.SystemReport/]: Failed to get system info for Process Loads",
                "java.lang.NullPointerException: Cannot invoke \"oshi.software.os.OSProcess.getUserTime()\" because \"process\" is null",
                "\tat TRANSFORMER/minecraft@26.3/net.minecraft.SystemReport.lambda$putProcessDetails$0(SystemReport.java:191) ~[minecraft-patched-26.3.0.3-beta.jar:?]",
                "[17Oct2026 12:00:20.191] [main/WARN] [net.minecraft.SystemReport/]: Failed to get system info for Process Virtual Size (MiB)",
                "java.lang.NullPointerException: Cannot invoke \"oshi.software.os.OSProcess.getVirtualSize()\" because \"process\" is null",
                "\tat TRANSFORMER/minecraft@26.3/net.minecraft.SystemReport.lambda$putProcessDetails$0(SystemReport.java:191) ~[minecraft-patched-26.3.0.3-beta.jar:?]",
                "[17Oct2026 12:00:20.192] [main/WARN] [net.minecraft.SystemReport/]: Failed to get system info for Process Resident Size (MiB)",
                "java.lang.NullPointerException: Cannot invoke \"oshi.software.os.OSProcess.getResidentSetSize()\" because \"process\" is null",
                "\tat TRANSFORMER/minecraft@26.3/net.minecraft.SystemReport.lambda$putProcessDetails$0(SystemReport.java:191) ~[minecraft-patched-26.3.0.3-beta.jar:?]",
                "[17Oct2026 12:00:24.482] [main/WARN] [net.minecraft.commands.Commands/]: Ambiguity between arguments [teleport, location] and [teleport, destination] with inputs: [0.1 -0.5 .9, 0 0 0]",
                "[17Oct2026 12:00:24.833] [main/WARN] [net.neoforged.neoforge.server.loading.ServerModLoader/LOADING]: Mods loaded with 1 issues",
                "[17Oct2026 12:00:24.833] [main/WARN] [net.neoforged.neoforge.server.loading.ServerModLoader/LOADING]: Mod %s uses the deprecated `logoFile` property; change to `bannerFile` [[forgedash]]",
                "[17Oct2026 12:00:26.310] [Server thread/WARN] [net.minecraft.server.dedicated.DedicatedServer/]: **** SERVER IS RUNNING IN OFFLINE/INSECURE MODE!",
                "[17Oct2026 12:00:27.811] [DedicatedLanServerPinger #1/WARN] [net.neoforged.neoforge.server.dedicated.DedicatedLanServerPinger/]: DedicatedLanServerPinger: Network is unreachable: sendto");
        check(neoforge.diagnoses().isEmpty() && neoforge.unclassifiedErrors() == 0,
                "an ordinary NeoForge start log (Windows oshi noise) must not raise findings, got "
                        + neoforge.diagnoses().stream().map(Diagnosis::title).toList() + " unclassified " + neoforge.unclassifiedErrors());
        Analysis fabric = analyze(installed,
                "[19:49:31] [main/ERROR] (HkeyPerformanceDataUtil) Unable to locate English counter names in registry Perflib 009. Counters may need to be rebuilt: ",
                "com.sun.jna.platform.win32.Win32Exception: The parameter is incorrect.",
                "\tat knot//com.sun.jna.platform.win32.Advapi32Util.registryGetStringArray(Advapi32Util.java:921)",
                "[19:49:31] [main/WARN] (PerfCounterQuery) Unable to locate English counter names in registry Perflib 009. Assuming English counters.",
                "[19:49:32] [main/WARN] (Minecraft) Failed to get system info for Process Loads",
                "java.lang.NullPointerException: Cannot invoke \"oshi.software.os.OSProcess.getUserTime()\" because \"process\" is null",
                "\tat knot//net.minecraft.class_9253.method_56893(class_9253.java:191)",
                "[19:49:32] [main/WARN] (Minecraft) Failed to get system info for Process Virtual Size (MiB)",
                "java.lang.NullPointerException: Cannot invoke \"oshi.software.os.OSProcess.getVirtualSize()\" because \"process\" is null",
                "\tat knot//net.minecraft.class_9253.method_56893(class_9253.java:191)",
                "[19:49:32] [main/WARN] (Minecraft) Failed to get system info for Process Resident Size (MiB)",
                "java.lang.NullPointerException: Cannot invoke \"oshi.software.os.OSProcess.getResidentSetSize()\" because \"process\" is null",
                "\tat knot//net.minecraft.class_9253.method_56893(class_9253.java:191)",
                "[19:49:41] [Server thread/WARN] (Minecraft) **** SERVER IS RUNNING IN OFFLINE/INSECURE MODE!");
        check(fabric.diagnoses().isEmpty() && fabric.unclassifiedErrors() == 0,
                "an ordinary Fabric start log (Windows oshi noise) must not raise findings, got "
                        + fabric.diagnoses().stream().map(Diagnosis::title).toList() + " unclassified " + fabric.unclassifiedErrors());
    }

    /** Fabric prints the logger in parentheses; a mod's own logger name is evidence for attribution (LOGGER_TAG). */
    private static void testFabricLoggerTagAttribution() {
        ArtifactInfo fabcool = new ArtifactInfo("fabcool-2.0.jar", "mods", "fabcool", "fabric", List.of(), List.of("net.fab.cool"),
                List.of(), List.of(), List.of(), NOW - 3 * DAY);
        List<String> lines = new ArrayList<>();
        for (int i = 0; i < 4; i++) {
            lines.add("[12:2" + i + ":00] [Server thread/ERROR] (fabcool) Failed to tick the cool handler");
            lines.add("java.lang.NullPointerException: no state");
            lines.add("	at knot//net.minecraft.server.MinecraftServer.method_3748(MinecraftServer.java:1021)");
        }
        Diagnosis d = only(analyze(List.of(fabcool), lines.toArray(new String[0])), "REPEATED_EXCEPTION");
        check("fabcool".equals(d.culprit().name()) && hasFactor(d, "LOGGER_TAG"),
                "the (modid) logger of a Fabric log line attributes the error to that mod, got " + d.culprit().name() + " " + d.factors());
        Analysis chatter = analyze(List.of(fabcool),
                "[12:20:00] [main/ERROR] (Minecraft) Something odd happened while saving",
                "[12:20:01] [Server thread/WARN] (fabcool) Config value out of range, using default");
        check(chatter.diagnoses().isEmpty(), "a logger tag alone is not a finding, got " + chatter.diagnoses().stream().map(Diagnosis::title).toList());
    }

    private static void testPanelIsNeverBlamed() {
        ArtifactInfo dash = artifact("Dash-5.0.jar", "Dash", "bukkit", "dash", NOW - 60 * MINUTE);
        ArtifactInfo foo = artifact("Foo-1.2.jar", "Foo", "bukkit", "com.foo", NOW - 3 * DAY);
        List<String> frames = new ArrayList<>();
        for (int i = 0; i < 3; i++) {
            frames.add("[12:11:0" + i + " ERROR]: Unhandled exception in web handler");
            frames.add("java.lang.IllegalStateException: boom");
            frames.add("\tat dash.web.IntelligencePage.render(IntelligencePage.java:10) ~[Dash-5.0.jar:?]");
            frames.add("\tat com.foo.Hook.call(Hook.java:3) ~[Foo-1.2.jar:?]");
        }
        Diagnosis panel = only(analyze(List.of(dash, foo), frames.toArray(new String[0])), "REPEATED_EXCEPTION");
        check("PANEL".equals(panel.culprit().kind()), "frames in the panel's package point at the panel itself");
        check(!recommends(panel, ActionType.QUARANTINE_ARTIFACT) && recommends(panel, ActionType.NOTIFY),
                "the panel is never quarantined; only a notification remains");
        Diagnosis explicit = only(analyze(List.of(dash),
                "[12:11:00 ERROR]: Error occurred while enabling Dash v5.0 (Is it up to date?)",
                "java.lang.IllegalStateException: no config"), "PLUGIN_LOAD_FAILURE");
        check("PANEL".equals(explicit.culprit().kind()) && !explicit.recommendedActions().stream().anyMatch(a -> a.type() == ActionType.QUARANTINE_ARTIFACT),
                "a statement naming Dash is attributed to the panel and gets no quarantine action");
        for (String name : List.of("Dash-5.0.jar", "ForgeDash.jar", "FabricDash-2.1.jar", "NeoDash", "paper-1.21.jar", "fabric-loader-0.16.jar", "neoforge-21.jar",
                "forgedash-mc1.21.8-5.0.0.jar", "forgedash-mc26.3-5.0.0.jar", "fabricdash-mc1.21-5.0.0.jar", "fabricdash-mc26.3-5.0.0.jar",
                "fabric-api-0.136.1+1.21.8.jar")) {
            check(AutopilotDiagnosis.isProtectedName(name), name + " must be protected");
        }
        check(!AutopilotDiagnosis.isProtectedName("DashboardX.jar") && !AutopilotDiagnosis.isProtectedName("Essentials-2.20.jar"),
                "unrelated plugins whose names merely contain 'dash' must not be treated as the panel");
    }

    private static void testTimestampsAcrossMidnight() {
        long midnightNow = Instant.parse("2026-10-18T00:10:00Z").toEpochMilli();
        ArtifactInfo foo = artifact("Foo.jar", "Foo", "bukkit", "com.foo", midnightNow - 3 * DAY);
        Analysis analysis = AutopilotDiagnosis.analyze(List.of(
                "[23:59:58 ERROR]: Could not load 'plugins/Foo.jar' in folder 'plugins'",
                "[00:00:02 ERROR]: Could not load 'plugins/Foo.jar' in folder 'plugins'"), List.of(foo), midnightNow, UTC, Hints.none(), midnightNow);
        Diagnosis d = only(analysis, "PLUGIN_LOAD_FAILURE");
        check(d.firstSeen() == Instant.parse("2026-10-17T23:59:58Z").toEpochMilli()
                        && d.lastSeen() == Instant.parse("2026-10-18T00:00:02Z").toEpochMilli(),
                "log times must roll back across midnight");
        Analysis dated = AutopilotDiagnosis.analyze(List.of(
                "[17Oct2026 12:00:01.123] [main/ERROR] [net.neoforged.fml.loading.ModSorter/LOADING]: Failed to load mod coolmod"),
                List.of(), NOW, UTC, Hints.none(), NOW);
        check(dated.diagnoses().size() == 1 && dated.diagnoses().get(0).firstSeen() == Instant.parse("2026-10-17T12:00:01Z").toEpochMilli(),
                "NeoForge style dated timestamps must be parsed");
    }

    private static void testExplanationOutputs() {
        ArtifactInfo foo = artifact("Foo-1.2.jar", "Foo", "bukkit", "com.foo", NOW - 3 * DAY, "Vault");
        Diagnosis d = only(analyze(List.of(foo),
                "[12:00:00 INFO]: Starting minecraft server version 1.21.4",
                "[12:00:10 ERROR]: Error occurred while enabling Foo v1.2 (Is it up to date?)",
                "java.lang.NoClassDefFoundError: net/milkbowl/vault/economy/Economy",
                "[12:10:00 INFO]: Starting minecraft server version 1.21.4",
                "[12:10:10 ERROR]: Error occurred while enabling Foo v1.2 (Is it up to date?)",
                "java.lang.NoClassDefFoundError: net/milkbowl/vault/economy/Economy"), "MISSING_DEPENDENCY");
        check(hasFactor(d, "REPEATED_BOOTS"), "two start markers with the same failure count as repeated across restarts");
        check(!d.changeMyMind().isEmpty() && d.changeMyMind().stream().anyMatch(t -> t.contains("removed")),
                "'what would change my mind' must be present");
        check(!d.alternatives().isEmpty() && d.alternatives().stream().allMatch(h -> h.confidence() > 0 && h.confidence() <= 100),
                "alternative hypotheses must be ranked with a confidence");
        for (int i = 1; i < d.alternatives().size(); i++) {
            check(d.alternatives().get(i - 1).confidence() >= d.alternatives().get(i).confidence(), "alternatives are ranked");
        }
        check(d.timeline().stream().anyMatch(e -> e.kind().equals("first_seen")) && d.timeline().stream().anyMatch(e -> e.kind().equals("after_restart")),
                "the timeline must show the first occurrence and the recurrence after a restart");
        for (int i = 1; i < d.timeline().size(); i++) {
            check(d.timeline().get(i - 1).time() <= d.timeline().get(i).time(), "timeline is chronological");
        }
        check(d.incidentCount() == 1 && d.occurrences() == 2, "identical incidents are collapsed");
    }

    // Settings and policy

    private static void testSettings() {
        Map<String, String> map = new HashMap<>();
        Settings defaults = Settings.read((key, fallback) -> map.getOrDefault(key, fallback));
        check(defaults.mode() == Mode.SUGGEST && defaults.minConfidence() == 90 && defaults.maxActionsPerDay() == 3
                        && defaults.cooldownMinutes() == 15 && !defaults.allowRestart() && defaults.quietHours().isEmpty(),
                "defaults: SUGGEST, 90, 3 per day, 15 minutes, no restart");
        map.put("autopilot.mode", "auto");
        map.put("autopilot.min-confidence", "10");
        map.put("autopilot.max-actions-per-day", "9999");
        map.put("autopilot.cooldown-minutes", "0");
        map.put("autopilot.allow-restart", "TRUE");
        Settings custom = Settings.read((key, fallback) -> map.getOrDefault(key, fallback));
        check(custom.mode() == Mode.AUTO && custom.minConfidence() == 50 && custom.maxActionsPerDay() == 50
                        && custom.cooldownMinutes() == 1 && custom.allowRestart(),
                "settings must be clamped to safe bounds (AUTO can never act below 50%)");
        map.put("autopilot.mode", "turbo");
        check(Settings.read((key, fallback) -> map.getOrDefault(key, fallback)).mode() == Mode.SUGGEST, "unknown modes fall back to SUGGEST");
        Settings quiet = new Settings(Mode.AUTO, 90, 3, 15, true, "23:00-06:30");
        check(quiet.insideQuietHours(23 * 60 + 30) && quiet.insideQuietHours(2 * 60) && !quiet.insideQuietHours(12 * 60)
                        && !quiet.insideQuietHours(6 * 60 + 30), "quiet hours wrap around midnight");
        check(new Settings(Mode.AUTO, 90, 3, 15, true, "").insideQuietHours(12 * 60)
                        && new Settings(Mode.AUTO, 90, 3, 15, true, "garbage").insideQuietHours(12 * 60),
                "unset or malformed quiet hours impose no restriction");
    }

    private static Diagnosis synthetic(String category, int confidence, Culprit culprit, RecommendedAction... actions) {
        return new Diagnosis("dtest", category + "|" + culprit.key(), category, category, "critical", "Test finding", "summary", culprit,
                confidence, List.of(), List.of(), NOW, NOW, 1, List.of(actions), "OPEN", List.of(), List.of(), List.of(), 1);
    }

    private static final Culprit FOO = new Culprit("ARTIFACT", "Foo", "Foo-1.2.jar", "plugins", "test", true);
    private static final RecommendedAction QUARANTINE = new RecommendedAction(ActionType.QUARANTINE_ARTIFACT, "Foo-1.2.jar", "q");

    private static PolicyDecision decide(Settings settings, Diagnosis diagnosis, RecommendedAction action, AutopilotEngine.PolicyState state) {
        return AutopilotEngine.decide(settings, diagnosis, action, state);
    }

    private static AutopilotEngine.PolicyState state(int actions, long cooldown, boolean duplicate, String history, int candidates,
            int minute, boolean notify, int players) {
        return new AutopilotEngine.PolicyState(actions, cooldown, duplicate, history, candidates, minute, notify, players);
    }

    private static void testPolicyMatrix() {
        Settings off = new Settings(Mode.OFF, 90, 3, 15, false, "");
        Settings suggest = new Settings(Mode.SUGGEST, 90, 3, 15, false, "");
        Settings approve = new Settings(Mode.APPROVE, 90, 3, 15, false, "");
        Settings auto = new Settings(Mode.AUTO, 90, 3, 15, false, "");
        AutopilotEngine.PolicyState clear = AutopilotEngine.PolicyState.clear();
        Diagnosis sure = synthetic("LOAD", 95, FOO, QUARANTINE);

        check(decide(off, sure, QUARANTINE, clear).outcome() == PolicyOutcome.BLOCKED, "OFF blocks everything (kill switch)");
        check(decide(suggest, sure, QUARANTINE, clear).outcome() == PolicyOutcome.SUGGEST, "SUGGEST only shows, even at 100%");
        check(decide(approve, sure, QUARANTINE, clear).outcome() == PolicyOutcome.QUEUE, "APPROVE queues a confident risky action");
        check(decide(approve, synthetic("LOAD", 40, FOO, QUARANTINE), QUARANTINE, clear).outcome() == PolicyOutcome.SUGGEST,
                "APPROVE does not queue weak findings");
        check(decide(approve, sure, new RecommendedAction(ActionType.NOTIFY, "", "n"), clear).outcome() == PolicyOutcome.SUGGEST,
                "safe actions are never queued for approval");
        check(decide(auto, sure, QUARANTINE, clear).outcome() == PolicyOutcome.EXECUTE, "AUTO runs an allow-listed confident action");
        check(decide(auto, synthetic("LOAD", 89, FOO, QUARANTINE), QUARANTINE, clear).outcome() == PolicyOutcome.QUEUE,
                "just below the threshold AUTO falls back to approval");
        check(decide(auto, synthetic("LOAD", 50, FOO, QUARANTINE), QUARANTINE, clear).outcome() == PolicyOutcome.SUGGEST,
                "a weak finding is only shown");
        check(decide(auto, synthetic("LOAD", 75, FOO, QUARANTINE), new RecommendedAction(ActionType.NOTIFY, "", "n"), clear).outcome() == PolicyOutcome.SUGGEST,
                "below the AUTO threshold a safe action is shown, never queued as a second approval");
        check(decide(new Settings(Mode.AUTO, 70, 3, 15, false, ""), synthetic("LOAD", 75, FOO, QUARANTINE), QUARANTINE, clear).outcome() == PolicyOutcome.EXECUTE,
                "the confidence threshold is configurable");

        RecommendedAction restore = new RecommendedAction(ActionType.RESTORE_CONFIG_FROM_SNAPSHOT, "latest", "r");
        check(decide(auto, synthetic("CONFIG", 100, FOO, restore), restore, clear).outcome() == PolicyOutcome.QUEUE,
                "restoring a config is not on the AUTO allow-list");
        RecommendedAction restart = new RecommendedAction(ActionType.RESTART_SERVER, "", "x");
        check(decide(auto, sure, restart, clear).outcome() == PolicyOutcome.QUEUE, "restart needs approval by default");
        Settings restartOk = new Settings(Mode.AUTO, 90, 3, 15, true, "");
        check(decide(restartOk, sure, restart, state(0, 0, false, "", 1, 12 * 60, true, 0)).outcome() == PolicyOutcome.EXECUTE,
                "an explicit allow-restart permits an automatic restart");
        check(decide(restartOk, sure, restart, state(0, 0, false, "", 1, 12 * 60, true, 3)).outcome() == PolicyOutcome.QUEUE,
                "automatic restarts never happen with players online");
        Settings night = new Settings(Mode.AUTO, 90, 3, 15, true, "02:00-05:00");
        check(decide(night, sure, restart, state(0, 0, false, "", 1, 12 * 60, true, 0)).outcome() == PolicyOutcome.QUEUE
                        && decide(night, sure, restart, state(0, 0, false, "", 1, 3 * 60, true, 0)).outcome() == PolicyOutcome.EXECUTE,
                "automatic restarts respect the configured quiet hours");

        check(decide(auto, sure, QUARANTINE, state(3, 0, false, "", 1, 0, true, 0)).outcome() == PolicyOutcome.QUEUE
                        && decide(auto, sure, QUARANTINE, state(2, 0, false, "", 1, 0, true, 0)).outcome() == PolicyOutcome.EXECUTE,
                "the daily cap turns AUTO into approval once reached");
        RecommendedAction notify = new RecommendedAction(ActionType.NOTIFY, "", "n");
        check(decide(auto, sure, notify, state(99, 0, false, "", 1, 0, true, 0)).outcome() == PolicyOutcome.EXECUTE,
                "notifications are exempt from the daily cap");
        check(decide(auto, sure, QUARANTINE, state(0, 5 * MINUTE, false, "", 1, 0, true, 0)).outcome() == PolicyOutcome.BLOCKED,
                "cooldown blocks a second action on the same culprit");
        check(decide(auto, sure, notify, state(0, 5 * MINUTE, false, "", 1, 0, true, 0)).outcome() == PolicyOutcome.EXECUTE,
                "cooldown applies to state-changing actions only");
        check(decide(auto, sure, notify, state(0, 0, false, "", 1, 0, false, 0)).outcome() == PolicyOutcome.BLOCKED,
                "the notification rate limit blocks repeats");
        check(decide(auto, sure, QUARANTINE, state(0, 0, true, "", 1, 0, true, 0)).outcome() == PolicyOutcome.BLOCKED, "duplicates are blocked");
        check(decide(auto, sure, QUARANTINE, state(0, 0, false, "It persisted.", 1, 0, true, 0)).outcome() == PolicyOutcome.BLOCKED
                        && decide(approve, sure, QUARANTINE, state(0, 0, false, "It persisted.", 1, 0, true, 0)).outcome() == PolicyOutcome.BLOCKED,
                "an action that failed or was undone before is never repeated");

        // The panel itself and server software
        Culprit panelCulprit = new Culprit("PANEL", "Dash", "", "", "x", false);
        check(decide(auto, synthetic("LOAD", 100, panelCulprit, QUARANTINE), QUARANTINE, clear).outcome() == PolicyOutcome.BLOCKED,
                "a panel culprit blocks every action");
        check(decide(auto, synthetic("LOAD", 100, new Culprit("PLATFORM", "Paper", "", "", "x", false), QUARANTINE), QUARANTINE, clear).outcome() == PolicyOutcome.BLOCKED,
                "server software is never touched");
        for (String protectedTarget : List.of("Dash-5.0.jar", "ForgeDash.jar", "FabricDash-1.0.jar", "NeoDash-2.jar", "paper-1.21.jar")) {
            RecommendedAction hostile = new RecommendedAction(ActionType.QUARANTINE_ARTIFACT, protectedTarget, "x");
            check(decide(auto, synthetic("LOAD", 100, FOO, hostile), hostile, clear).outcome() == PolicyOutcome.BLOCKED,
                    "quarantine of " + protectedTarget + " must be blocked even for an artifact culprit");
        }
        check(decide(auto, synthetic("LOAD", 100, Culprit.NONE, new RecommendedAction(ActionType.QUARANTINE_ARTIFACT, "X.jar", "x")),
                new RecommendedAction(ActionType.QUARANTINE_ARTIFACT, "X.jar", "x"), clear).outcome() == PolicyOutcome.BLOCKED,
                "quarantine needs a blamed installed artifact");

        // Retention only for confirmed disk findings with something to delete
        RecommendedAction retention = new RecommendedAction(ActionType.APPLY_RETENTION, "", "r");
        Culprit disk = new Culprit("SYSTEM", "Disk space", "", "", "x", false);
        check(decide(auto, synthetic("DISK", 95, disk, retention), retention, state(0, 0, false, "", 5, 0, true, 0)).outcome() == PolicyOutcome.EXECUTE
                        && decide(auto, synthetic("DISK", 95, disk, retention), retention, state(0, 0, false, "", 0, 0, true, 0)).outcome() == PolicyOutcome.BLOCKED
                        && decide(auto, synthetic("PERFORMANCE", 95, disk, retention), retention, state(0, 0, false, "", 5, 0, true, 0)).outcome() == PolicyOutcome.BLOCKED,
                "retention runs only for disk findings with files to delete");
    }

    // Executor with a recording fake backend

    private static final class FakeBackend implements dash.data.AutopilotModels.ActionBackend {
        final List<String> calls = new ArrayList<>();
        boolean snapshotWorks = true;
        boolean quarantineWorks = true;
        GuardOutcome guard = GuardOutcome.allow();

        @Override public Optional<String> captureSnapshot(String label, String actor) {
            calls.add("snapshot");
            return snapshotWorks ? Optional.of("snap-1") : Optional.empty();
        }

        @Override public ActionOutcome quarantine(String artifactFile, String actor) {
            calls.add("quarantine:" + artifactFile);
            return quarantineWorks ? ActionOutcome.ok("quarantined", "q-1") : ActionOutcome.fail("disk error");
        }

        @Override public ActionOutcome restoreQuarantine(String quarantineId, String actor) {
            calls.add("restoreQuarantine:" + quarantineId);
            return ActionOutcome.ok("restored");
        }

        @Override public ActionOutcome restoreSnapshot(String snapshotId, String actor) {
            calls.add("restoreSnapshot:" + snapshotId);
            return ActionOutcome.ok("restored");
        }

        @Override public Optional<String> latestSnapshotBefore(long timeMillis) { return Optional.of("snap-old"); }
        @Override public int retentionCandidates() { return 0; }
        @Override public ActionOutcome applyRetention(String actor) { calls.add("retention"); return ActionOutcome.ok("done"); }
        @Override public ActionOutcome restartServer(String actor) { calls.add("restart"); return ActionOutcome.ok("restart scheduled"); }

        @Override public GuardOutcome authorize(String action, String actor, String reason, Map<String, String> payload) {
            calls.add("authorize:" + action);
            return guard;
        }
    }

    private static final class MutableClock extends Clock {
        long millis;

        MutableClock(long millis) { this.millis = millis; }
        void advance(long delta) { millis += delta; }
        @Override public ZoneId getZone() { return ZoneId.systemDefault(); }
        @Override public Clock withZone(ZoneId zone) { return this; }
        @Override public Instant instant() { return Instant.ofEpochMilli(millis); }
        @Override public long millis() { return millis; }
    }

    private static final class TestRuntime implements dash.data.AutopilotModels.RuntimeInfo {
        String bootId = "boot-1";
        long bootStartedAt;
        boolean busy;
        int players;
        OptionalLong disk = OptionalLong.empty();

        TestRuntime(long bootStartedAt) { this.bootStartedAt = bootStartedAt; }
        @Override public String bootId() { return bootId; }
        @Override public long bootStartedAt() { return bootStartedAt; }
        @Override public boolean busy() { return busy; }
        @Override public int onlinePlayers() { return players; }
        @Override public OptionalLong usableDiskBytes() { return disk; }
    }

    private static final class Recorder implements dash.data.AutopilotModels.Notifier {
        final List<AutopilotEvent> events = new ArrayList<>();
        final List<String> audits = new ArrayList<>();

        @Override public void notify(AutopilotEvent event) { events.add(event); }
        @Override public void audit(String actor, String action, String detail) { audits.add(actor + "|" + action + "|" + detail); }
        long count(EventKind kind) { return events.stream().filter(e -> e.kind() == kind).count(); }
    }

    private static final DateTimeFormatter STAMP = DateTimeFormatter.ofPattern("HH:mm:ss");

    private static String stamp(MutableClock clock, long secondsAgo) {
        return STAMP.format(Instant.ofEpochMilli(clock.millis - secondsAgo * 1000L).atZone(clock.getZone()));
    }

    private static List<String> brokenLog(MutableClock clock, String jar) {
        return List.of(
                "[" + stamp(clock, 70) + " INFO]: Starting minecraft server version 1.21.4",
                "[" + stamp(clock, 60) + " ERROR]: Could not load 'plugins/" + jar + "' in folder 'plugins'",
                "org.bukkit.plugin.InvalidPluginException: org.bukkit.plugin.InvalidDescriptionException: Invalid plugin.yml",
                "\tat org.bukkit.plugin.java.JavaPluginLoader.loadPlugin(JavaPluginLoader.java:157) ~[paper-api-1.21.4.jar:?]",
                "Caused by: org.bukkit.plugin.InvalidDescriptionException: Invalid plugin.yml",
                "\tat org.bukkit.plugin.PluginDescriptionFile.<init>(PluginDescriptionFile.java:240) ~[paper-api-1.21.4.jar:?]",
                "[" + stamp(clock, 59) + " INFO]: Done (12.5s)! For help, type \"help\"");
    }

    private static Platform fakePlatform(Path dbFile, MutableClock clock, FakeBackend backend, List<ArtifactInfo> artifacts,
            List<String> log, Map<String, String> config, TestRuntime runtime, Recorder recorder) {
        return new Platform(() -> DriverManager.getConnection("jdbc:sqlite:" + dbFile),
                limit -> log, () -> artifacts, backend, (key, fallback) -> config.getOrDefault(key, fallback), runtime, recorder, clock);
    }

    private static void testExecutorWithFakeBackend() throws Exception {
        Path temp = Files.createTempDirectory("dash-autopilot-fake");
        try {
            MutableClock clock = new MutableClock(NOW);
            FakeBackend backend = new FakeBackend();
            Recorder recorder = new Recorder();
            Map<String, String> config = new HashMap<>(Map.of("autopilot.mode", "AUTO"));
            List<String> log = brokenLog(clock, "BrokenPlugin.jar");
            List<ArtifactInfo> artifacts = List.of(artifact("BrokenPlugin.jar", "BrokenPlugin", "bukkit", "broken", clock.millis - 5 * MINUTE));
            AutopilotEngine engine = new AutopilotEngine(fakePlatform(temp.resolve("a.db"), clock, backend, artifacts, log, config,
                    new TestRuntime(clock.millis - 3 * MINUTE), recorder));
            Evaluation evaluation = engine.evaluate();
            check(!evaluation.skipped(), "evaluation must run");
            int guard = backend.calls.indexOf("authorize:autopilot_quarantine_artifact");
            int snapshot = backend.calls.indexOf("snapshot");
            int quarantine = backend.calls.indexOf("quarantine:BrokenPlugin.jar");
            check(guard >= 0 && snapshot > guard && quarantine > snapshot,
                    "guardrails first, then the snapshot, then the action; calls were " + backend.calls);
            JournalEntry row = engine.journal(10).stream().filter(e -> e.action().equals("QUARANTINE_ARTIFACT")).findFirst().orElseThrow();
            check("PENDING_VERIFY".equals(row.result()) && "snap-1".equals(row.snapshotId()) && "quarantine:q-1".equals(row.undoToken())
                            && "autopilot".equals(row.actor()) && "AUTO".equals(row.mode()) && row.confidence() >= 90,
                    "the journal row must carry actor, mode, confidence, snapshot and undo token: " + row);
            check(recorder.audits.stream().anyMatch(a -> a.contains("autopilot_quarantine_artifact") && a.contains(row.id())),
                    "every executed action is written to the audit log");
            check(recorder.count(EventKind.ACTION_EXECUTED) == 1, "an executed action produces exactly one event");

            // The same diagnosis a minute later: duplicate and cooldown keep the journal unchanged
            int before = engine.journal(50).size();
            clock.advance(MINUTE);
            engine.evaluate();
            check(engine.journal(50).size() == before, "re-evaluating the same finding must not repeat the action");

            // Snapshot failure aborts before anything changes
            FakeBackend failing = new FakeBackend();
            failing.snapshotWorks = false;
            Recorder failRecorder = new Recorder();
            AutopilotEngine abortEngine = new AutopilotEngine(fakePlatform(temp.resolve("b.db"), clock, failing, artifacts, log, config,
                    new TestRuntime(clock.millis - 3 * MINUTE), failRecorder));
            abortEngine.evaluate();
            check(failing.calls.stream().noneMatch(call -> call.startsWith("quarantine")),
                    "a failed snapshot must abort the action before it touches anything: " + failing.calls);
            JournalEntry aborted = abortEngine.journal(10).stream().filter(e -> e.action().equals("QUARANTINE_ARTIFACT")).findFirst().orElseThrow();
            check("FAILED".equals(aborted.result()) && aborted.detail().toLowerCase().contains("snapshot")
                            && failRecorder.count(EventKind.ACTION_FAILED) == 1,
                    "the abort must be journaled and escalated");

            // Backend failure is journaled and never leaves PENDING_VERIFY
            FakeBackend broken = new FakeBackend();
            broken.quarantineWorks = false;
            AutopilotEngine brokenEngine = new AutopilotEngine(fakePlatform(temp.resolve("c.db"), clock, broken, artifacts, log, config,
                    new TestRuntime(clock.millis - 3 * MINUTE), new Recorder()));
            brokenEngine.evaluate();
            JournalEntry failed = brokenEngine.journal(10).stream().filter(e -> e.action().equals("QUARANTINE_ARTIFACT")).findFirst().orElseThrow();
            check("FAILED".equals(failed.result()) && failed.undoToken().isBlank(), "a failing action is journaled as FAILED without an undo token");
            brokenEngine.evaluate();
            check(brokenEngine.journal(50).stream().filter(e -> e.action().equals("QUARANTINE_ARTIFACT")).count() == 1,
                    "a failed action must not be retried in a loop within the cooldown");

            // A failed approval must not leave the finding waiting for approval until the next scheduled evaluation
            FakeBackend lockedBackend = new FakeBackend();
            lockedBackend.quarantineWorks = false;
            Map<String, String> approveConfig = new HashMap<>(Map.of("autopilot.mode", "APPROVE"));
            AutopilotEngine approveEngine = new AutopilotEngine(fakePlatform(temp.resolve("d.db"), clock, lockedBackend, artifacts, log, approveConfig,
                    new TestRuntime(clock.millis - 3 * MINUTE), new Recorder()));
            approveEngine.evaluate();
            check("AWAITING_APPROVAL".equals(approveEngine.lastEvaluation().analysis().diagnoses().get(0).status()), "the queued quarantine is awaiting approval");
            ActionResult refused = approveEngine.approve(approveEngine.pending().get(0).id(), "alice");
            check(!refused.ok() && "FAILED".equals(approveEngine.journal(10).get(0).result()), "the failing approval is journaled as FAILED");
            check("OPEN".equals(approveEngine.lastEvaluation().analysis().diagnoses().get(0).status()),
                    "after a failed approval the shown finding is open again, not awaiting approval: "
                            + approveEngine.lastEvaluation().analysis().diagnoses().get(0).status());
        } finally {
            deleteTree(temp);
        }
    }

    // Full integration with the real IntelligenceManager

    private static final class Fixture implements AutoCloseable {
        final Path root;
        final Path data;
        final IntelligenceManager manager;
        final MutableClock clock = new MutableClock(NOW);
        final TestRuntime runtime = new TestRuntime(clock.millis - 3 * MINUTE);
        final Recorder recorder = new Recorder();
        final Map<String, String> config = new HashMap<>();
        final AtomicInteger restarts = new AtomicInteger();
        final AutopilotEngine engine;

        Fixture(String mode) throws Exception {
            root = Files.createTempDirectory("dash-autopilot-it");
            data = Files.createDirectories(root.resolve(".intelligence"));
            Files.createDirectories(root.resolve("logs"));
            Files.createDirectories(root.resolve("plugins"));
            Files.writeString(root.resolve("server.properties"), "motd=Autopilot\nserver-port=25565\n", StandardCharsets.UTF_8);
            config.put("autopilot.mode", mode);
            manager = new IntelligenceManager(data, root, "TestDash");
            engine = manager.createAutopilotEngine((key, fallback) -> config.getOrDefault(key, fallback), runtime, recorder,
                    actor -> { restarts.incrementAndGet(); return ActionOutcome.ok("restart scheduled"); }, clock);
        }

        Path jar(String fileName, String pluginName, long minutesOld) throws Exception {
            Path jar = root.resolve("plugins").resolve(fileName);
            try (ZipOutputStream zip = new ZipOutputStream(Files.newOutputStream(jar))) {
                zip.putNextEntry(new ZipEntry("plugin.yml"));
                zip.write(("name: " + pluginName + "\nversion: 1.0\n").getBytes(StandardCharsets.UTF_8));
                zip.closeEntry();
                zip.putNextEntry(new ZipEntry("broken/Main.class"));
                zip.write("fixture".getBytes(StandardCharsets.UTF_8));
                zip.closeEntry();
            }
            Files.setLastModifiedTime(jar, FileTime.fromMillis(clock.millis - minutesOld * MINUTE));
            return jar;
        }

        /** Writes a mod jar into {@code mods/}; {@code entries} alternates entry name and text content. */
        Path modJar(String fileName, long minutesOld, String... entries) throws Exception {
            Path dir = Files.createDirectories(root.resolve("mods"));
            Path jar = dir.resolve(fileName);
            try (ZipOutputStream zip = new ZipOutputStream(Files.newOutputStream(jar))) {
                for (int i = 0; i + 1 < entries.length; i += 2) {
                    zip.putNextEntry(new ZipEntry(entries[i]));
                    zip.write(entries[i + 1].getBytes(StandardCharsets.UTF_8));
                    zip.closeEntry();
                }
            }
            Files.setLastModifiedTime(jar, FileTime.fromMillis(clock.millis - minutesOld * MINUTE));
            return jar;
        }

        void log(List<String> lines) throws Exception {
            Files.write(root.resolve("logs/latest.log"), lines, StandardCharsets.UTF_8);
        }

        void restartServer(List<String> cleanLog) throws Exception {
            runtime.bootId = "boot-" + (runtime.bootId.length() + 1);
            runtime.bootStartedAt = clock.millis - 120_000L;
            log(cleanLog);
        }

        List<String> cleanLog() {
            return List.of("[" + stamp(clock, 100) + " INFO]: Starting minecraft server version 1.21.4",
                    "[" + stamp(clock, 20) + " INFO]: Done (12.5s)! For help, type \"help\"");
        }

        JournalEntry row(String action) {
            return engine.journal(100).stream().filter(e -> e.action().equals(action)).findFirst().orElseThrow();
        }

        @Override public void close() throws Exception {
            engine.close();
            deleteTree(root);
        }
    }

    private static void testSuggestApproveAuto() throws Exception {
        // SUGGEST: diagnose and show, nothing changes
        try (Fixture f = new Fixture("SUGGEST")) {
            Path jar = f.jar("BrokenPlugin.jar", "BrokenPlugin", 5);
            f.log(brokenLog(f.clock, "BrokenPlugin.jar"));
            Evaluation evaluation = f.engine.evaluate();
            Diagnosis d = evaluation.analysis().diagnoses().get(0);
            check("BrokenPlugin".equals(d.culprit().name()) && d.confidence() >= 90, "SUGGEST must still name the culprit with high confidence");
            check(Files.exists(jar) && f.engine.journal(10).isEmpty(), "SUGGEST never touches the server and writes no journal entries");
            check(evaluation.decisions().stream().anyMatch(p -> p.action() == ActionType.QUARANTINE_ARTIFACT && p.outcome() == PolicyOutcome.SUGGEST),
                    "the preview shows the quarantine as a suggestion");
            check(f.recorder.count(EventKind.DIAGNOSIS) == 1, "the new diagnosis is announced once");
            Status status = f.engine.status();
            check(status.mode() == Mode.SUGGEST && status.headline().startsWith("Issue detected: BrokenPlugin (")
                            && status.openDiagnoses() == 1 && status.pendingApprovals() == 0 && status.top() != null,
                    "the dashboard status must describe the open issue: " + status.headline());

            // A human can apply the suggestion explicitly; the result is journaled and undoable
            ActionResult applied = f.engine.apply(d.id(), ActionType.QUARANTINE_ARTIFACT, "admin");
            check(applied.ok() && !Files.exists(jar) && "admin".equals(applied.entry().actor()) && !applied.entry().undoToken().isBlank(),
                    "applying a suggestion quarantines the jar and journals the operator: " + applied.message());
            check(!f.engine.apply(d.id(), ActionType.RESTART_SERVER, "admin").ok(), "only recommended actions can be applied");
        }

        // APPROVE: queue, approve by a human, restart follow-up is queued too
        try (Fixture f = new Fixture("APPROVE")) {
            Path jar = f.jar("BrokenPlugin.jar", "BrokenPlugin", 5);
            f.log(brokenLog(f.clock, "BrokenPlugin.jar"));
            Evaluation evaluation = f.engine.evaluate();
            List<JournalEntry> pending = f.engine.pending();
            check(pending.size() == 1 && pending.get(0).action().equals("QUARANTINE_ARTIFACT") && pending.get(0).queued(),
                    "APPROVE queues the quarantine");
            check(Files.exists(jar), "nothing runs before a human approves");
            check(f.recorder.count(EventKind.APPROVAL_NEEDED) == 1 && f.engine.status().pendingApprovals() == 1, "approval is announced and counted");
            f.engine.evaluate();
            check(f.engine.pending().size() == 1, "re-evaluation must not queue the same action twice");

            ActionResult approved = f.engine.approve(pending.get(0).id(), "alice");
            check(approved.ok() && !Files.exists(jar), "approval quarantines the jar: " + approved.message());
            JournalEntry row = f.row("QUARANTINE_ARTIFACT");
            check("PENDING_VERIFY".equals(row.result()) && "alice".equals(row.actor()) && "alice".equals(row.decidedBy())
                            && !row.snapshotId().isBlank(), "the approving operator is journaled together with the safety snapshot");
            JournalEntry restart = f.row("RESTART_SERVER");
            check(restart.queued() && f.restarts.get() == 0, "a restart needed to apply the change is queued, never run without approval");
            f.engine.evaluate();
            check(f.row("RESTART_SERVER").queued() && f.engine.pending().size() == 1,
                    "the queued restart must survive the next evaluation of the same boot: " + f.row("RESTART_SERVER"));
            check(f.engine.reject(restart.id(), "alice").ok() && f.row("RESTART_SERVER").result().equals("REJECTED"), "operators can reject queued actions");
            check(!f.engine.approve(restart.id(), "alice").ok(), "a rejected action cannot be approved afterwards");
            check(f.engine.approve("does-not-exist", "alice").message().contains("not found"), "unknown journal ids are rejected");
            check(evaluation.mode() == Mode.APPROVE, "evaluation reports the mode");
        }

        // AUTO: execute, snapshot taken before the jar moved, journal and audit
        try (Fixture f = new Fixture("AUTO")) {
            Path jar = f.jar("BrokenPlugin.jar", "BrokenPlugin", 5);
            f.log(brokenLog(f.clock, "BrokenPlugin.jar"));
            f.engine.evaluate();
            check(!Files.exists(jar), "AUTO quarantines a confidently named broken jar");
            JournalEntry row = f.row("QUARANTINE_ARTIFACT");
            check("PENDING_VERIFY".equals(row.result()) && "autopilot".equals(row.actor()) && row.confidence() >= 90
                            && row.undoToken().startsWith("quarantine:") && !row.snapshotId().isBlank(),
                    "AUTO journals the action with actor autopilot and an undo token: " + row);
            IntelligenceManager.StateDiff diff = f.manager.diffState(row.snapshotId());
            check(diff.found() && diff.details().contains("Missing: plugins/BrokenPlugin.jar"),
                    "the snapshot was taken before the jar moved (it still contains the jar): " + diff.details());
            check(f.manager.safeModeItems(5).stream().anyMatch(item -> item.artifact().equals("BrokenPlugin.jar") && item.restoredAt() == 0),
                    "the existing Guided Safe Mode records the quarantine");
            check(f.recorder.audits.stream().anyMatch(a -> a.startsWith("autopilot|autopilot_quarantine_artifact")),
                    "the audit log receives the action");
            Status status = f.engine.status();
            check(status.lastAction() != null && status.autoActionsLast24h() == 1 && status.pendingApprovals() == 1,
                    "the status shows the last action and the pending restart approval");
            check(f.engine.journal(20).stream().anyMatch(e -> e.action().equals("NOTIFY") && e.executedAt() > 0L),
                    "the notification ran as well");
            check("QUARANTINE_ARTIFACT".equals(status.lastAction().action()) && status.lastAction().undoable(),
                    "the last action shown on the card is the undoable quarantine, not the notification: " + status.lastAction());
            check(f.row("RESTART_SERVER").queued() && f.restarts.get() == 0, "allow-restart is off, so the restart waits for approval");
            check(f.manager.hasMatchingGuardrail("anything") == false, "no guardrail was needed");
            Diagnosis after = f.engine.lastEvaluation().analysis().diagnoses().get(0);
            check("AWAITING_APPROVAL".equals(after.status()), "the diagnosis shows that the restart that completes the fix waits for approval");
            check(f.engine.reject(f.row("RESTART_SERVER").id(), "alice").ok(), "reject the restart");
            f.engine.evaluate();
            check("MITIGATING".equals(f.engine.lastEvaluation().analysis().diagnoses().get(0).status()),
                    "the diagnosis shows that a fix is waiting for verification");
            check(f.engine.journalCounts().get("PENDING_VERIFY") == 1, "journal counts are exposed");
        }
    }

    /** The quarantined jar must stay the culprit (as a mitigated finding) until the restart proves the fix. */
    private static void testMitigatedFindingKeepsItsCulprit() throws Exception {
        try (Fixture f = new Fixture("AUTO")) {
            Path jar = f.jar("qa-broken.jar", "QaBroken", 5);
            f.log(List.of(
                    "[" + stamp(f.clock, 80) + "] [ServerMain/INFO]: [bootstrap] Running Java 21",
                    "[" + stamp(f.clock, 70) + "] [ServerMain/ERROR]: [DirectoryProviderSource] Error loading plugin: main is not defined",
                    "org.bukkit.plugin.InvalidDescriptionException: main is not defined",
                    "\tat org.bukkit.plugin.PluginDescriptionFile.loadMap(PluginDescriptionFile.java:1109) ~[paper-api-1.21.3.jar:?]",
                    "[" + stamp(f.clock, 69) + "] [ServerMain/INFO]: [PluginInitializerManager] Bukkit plugins (1):",
                    " - Other (1.0)",
                    "[" + stamp(f.clock, 60) + "] [Server thread/INFO]: Starting minecraft server version 1.21.3"));
            Evaluation first = f.engine.evaluate();
            Diagnosis before = first.analysis().diagnoses().get(0);
            check("QaBroken".equals(before.culprit().name()) && before.confidence() >= 90, "elimination names the jar: " + before.culprit());
            check(!Files.exists(jar) && "PENDING_VERIFY".equals(f.row("QUARANTINE_ARTIFACT").result()), "AUTO quarantined the jar");

            f.clock.advance(MINUTE);
            f.engine.evaluate();
            check(f.engine.lastEvaluation().analysis().diagnoses().size() == 1, "still exactly one finding");
            Diagnosis after = f.engine.lastEvaluation().analysis().diagnoses().get(0);
            check(after.fingerprint().equals(before.fingerprint()) && "QaBroken".equals(after.culprit().name())
                            && after.confidence() == before.confidence(),
                    "a quarantined jar must stay the culprit of its finding, not turn into an unknown one: " + after.culprit() + " " + after.confidence());
            check(!"OPEN".equals(after.status()), "the finding shows that a fix is in progress, got " + after.status());
            check(f.engine.journal(50).stream().filter(e -> e.action().equals("QUARANTINE_ARTIFACT")).count() == 1,
                    "the second pass must not quarantine again");
            check(f.engine.status().headline().startsWith("Issue detected: QaBroken ("), f.engine.status().headline());

            // After the restart the log is clean and the fix is verified
            f.restartServer(f.cleanLog());
            f.clock.advance(2 * MINUTE);
            f.log(f.cleanLog());
            f.engine.evaluate();
            check("RESOLVED".equals(f.row("QUARANTINE_ARTIFACT").result()), "clean restart verifies the fix: " + f.row("QUARANTINE_ARTIFACT"));
        }
    }

    private static void testUndoCancelsQueuedRestart() throws Exception {
        try (Fixture f = new Fixture("APPROVE")) {
            Path jar = f.jar("BrokenPlugin.jar", "BrokenPlugin", 5);
            f.log(brokenLog(f.clock, "BrokenPlugin.jar"));
            f.engine.evaluate();
            check(f.engine.approve(f.engine.pending().get(0).id(), "alice").ok() && !Files.exists(jar), "approve quarantines the jar");
            check(f.row("RESTART_SERVER").queued(), "the follow-up restart waits for approval");
            ActionResult undone = f.engine.undo(f.row("QUARANTINE_ARTIFACT").id(), "bob");
            check(undone.ok() && Files.exists(jar), "undo restores the jar: " + undone.message());
            check("CANCELLED".equals(f.row("RESTART_SERVER").result()) && f.engine.pending().isEmpty(),
                    "undo withdraws the queued restart: " + f.row("RESTART_SERVER"));
            check(!f.engine.approve(f.row("RESTART_SERVER").id(), "alice").ok(), "a withdrawn restart cannot be approved");
        }
    }

    private static void testUndoAndVerification() throws Exception {
        try (Fixture f = new Fixture("AUTO")) {
            Path jar = f.jar("BrokenPlugin.jar", "BrokenPlugin", 5);
            f.log(brokenLog(f.clock, "BrokenPlugin.jar"));
            f.engine.evaluate();
            JournalEntry row = f.row("QUARANTINE_ARTIFACT");

            // Before a restart nothing is verified
            f.clock.advance(10 * MINUTE);
            f.engine.evaluate();
            check("PENDING_VERIFY".equals(f.row("QUARANTINE_ARTIFACT").result()), "verification waits for the next server start");
            // Restarted, but the log has not settled yet
            f.restartServer(f.cleanLog());
            f.runtime.bootStartedAt = f.clock.millis - 30_000L;
            f.engine.evaluate();
            check("PENDING_VERIFY".equals(f.row("QUARANTINE_ARTIFACT").result()), "verification waits until the log has settled");
            // Settled and clean: RESOLVED
            f.clock.advance(2 * MINUTE);
            f.log(f.cleanLog());
            f.engine.evaluate();
            JournalEntry resolved = f.row("QUARANTINE_ARTIFACT");
            check("RESOLVED".equals(resolved.result()) && "RESOLVED".equals(resolved.verification()) && resolved.verifiedAt() > 0,
                    "the fix is verified once the finding is gone after a restart: " + resolved);
            check(f.recorder.count(EventKind.VERIFIED) == 1, "the verification result is announced");
            check(f.row("RESTART_SERVER").result().equals("CANCELLED"), "a queued restart is cancelled once the server restarted");

            // Undo by any operator restores the jar and the journal records who did it
            check(!Files.exists(jar), "the jar is still quarantined before the undo");
            ActionResult undone = f.engine.undo(row.id(), "bob");
            check(undone.ok() && Files.exists(jar), "undo must restore the quarantined jar: " + undone.message());
            JournalEntry undoneRow = f.row("QUARANTINE_ARTIFACT");
            check("UNDONE".equals(undoneRow.result()) && "bob".equals(undoneRow.undoneBy()) && undoneRow.undoneAt() > 0,
                    "undo is journaled with the operator");
            check(!f.engine.undo(row.id(), "bob").ok(), "an action can be undone only once");
            check(f.recorder.count(EventKind.UNDO) == 1 && f.recorder.audits.stream().anyMatch(a -> a.contains("autopilot_undo")),
                    "undo is announced and audited");
            check(!f.engine.undo("missing", "bob").ok(), "undo of an unknown entry fails");
        }
        // A human who undid an action is respected: the autopilot does not redo it
        try (Fixture f = new Fixture("AUTO")) {
            Path jar = f.jar("BrokenPlugin.jar", "BrokenPlugin", 5);
            f.log(brokenLog(f.clock, "BrokenPlugin.jar"));
            f.engine.evaluate();
            f.engine.undo(f.row("QUARANTINE_ARTIFACT").id(), "bob");
            f.clock.advance(60 * MINUTE);
            f.log(brokenLog(f.clock, "BrokenPlugin.jar"));
            Evaluation evaluation = f.engine.evaluate();
            check(Files.exists(jar) && f.engine.journal(50).stream().filter(e -> e.action().equals("QUARANTINE_ARTIFACT")).count() == 1,
                    "the autopilot must not repeat an action a human undid");
            check(evaluation.decisions().stream().anyMatch(p -> p.action() == ActionType.QUARANTINE_ARTIFACT
                            && p.outcome() == PolicyOutcome.BLOCKED && p.reason().contains("undid")), "the preview explains why");
        }
    }

    private static void testRepeatedAcrossRestartsUsesState() throws Exception {
        try (Fixture f = new Fixture("SUGGEST")) {
            f.jar("BrokenPlugin.jar", "BrokenPlugin", 60 * 24 * 3);
            f.log(brokenLog(f.clock, "BrokenPlugin.jar"));
            Diagnosis first = f.engine.evaluate().analysis().diagnoses().get(0);
            check(!first.factors().stream().anyMatch(x -> x.code().equals("REPEATED_BOOTS")), "the first boot is not a repetition");
            f.engine.evaluate();
            check(!f.engine.lastEvaluation().analysis().diagnoses().get(0).factors().stream().anyMatch(x -> x.code().equals("REPEATED_BOOTS")),
                    "evaluating again within the same boot is not a repetition");
            f.clock.advance(10 * MINUTE);
            f.restartServer(brokenLog(f.clock, "BrokenPlugin.jar"));
            Diagnosis second = f.engine.evaluate().analysis().diagnoses().get(0);
            check(second.factors().stream().anyMatch(x -> x.code().equals("REPEATED_BOOTS")) && second.confidence() == first.confidence() + 10
                            && second.id().equals(first.id()),
                    "the same finding after a restart gains 10 points, remembered in the intelligence database");
        }
    }

    private static void testStillFailingAutoUndoNeverLoops() throws Exception {
        try (Fixture f = new Fixture("AUTO")) {
            Path jar = f.jar("BrokenPlugin.jar", "BrokenPlugin", 5);
            f.log(brokenLog(f.clock, "BrokenPlugin.jar"));
            f.engine.evaluate();
            check(!Files.exists(jar), "precondition: the jar was quarantined");
            // The server restarts and the very same failure appears again
            f.clock.advance(10 * MINUTE);
            f.restartServer(brokenLog(f.clock, "BrokenPlugin.jar"));
            f.engine.evaluate();
            JournalEntry row = f.row("QUARANTINE_ARTIFACT");
            check("UNDONE".equals(row.result()) && "STILL_FAILING".equals(row.verification()) && "autopilot".equals(row.undoneBy()),
                    "a fix that did not help is undone automatically and marked STILL_FAILING: " + row);
            check(Files.exists(jar), "the auto-undo must restore the jar");
            check(f.recorder.count(EventKind.ESCALATION) == 1, "a human is told that the autopilot gave up");
            // Never loop: the following evaluations must not quarantine again
            f.clock.advance(60 * MINUTE);
            f.log(brokenLog(f.clock, "BrokenPlugin.jar"));
            Evaluation evaluation = f.engine.evaluate();
            f.engine.evaluate();
            check(Files.exists(jar) && f.engine.journal(50).stream().filter(e -> e.action().equals("QUARANTINE_ARTIFACT")).count() == 1,
                    "after STILL_FAILING the same action is never repeated automatically");
            check(evaluation.decisions().stream().anyMatch(p -> p.action() == ActionType.QUARANTINE_ARTIFACT && p.outcome() == PolicyOutcome.BLOCKED),
                    "the policy reports the block");
            check("ESCALATED".equals(f.engine.lastEvaluation().analysis().diagnoses().get(0).status()),
                    "the diagnosis is marked as escalated to a human");
        }
    }

    private static List<String> diskLog(MutableClock clock) {
        List<String> lines = new ArrayList<>();
        lines.add("[" + stamp(clock, 100) + " INFO]: Starting minecraft server version 1.21.4");
        for (int i = 0; i < 3; i++) {
            lines.add("[" + stamp(clock, 50 - i) + " ERROR]: Failed to save world");
            lines.add("java.io.IOException: No space left on device");
            lines.add("\tat java.base/sun.nio.ch.FileDispatcherImpl.write0(Native Method)");
        }
        return lines;
    }

    private static void testRetentionAction() throws Exception {
        try (Fixture f = new Fixture("AUTO")) {
            Path oldLog = Files.writeString(f.root.resolve("logs/2026-09-01-1.log"), "expired diagnostic\n");
            Files.setLastModifiedTime(oldLog, FileTime.fromMillis(f.clock.millis - 40 * DAY));
            Files.createDirectories(f.root.resolve("crash-reports"));
            Path oldCrash = Files.writeString(f.root.resolve("crash-reports/old.txt"), "expired crash\n");
            Files.setLastModifiedTime(oldCrash, FileTime.fromMillis(f.clock.millis - 40 * DAY));
            f.runtime.disk = OptionalLong.of(80L * 1024L * 1024L);
            f.log(diskLog(f.clock));
            f.engine.evaluate();
            check(!Files.exists(oldLog) && !Files.exists(oldCrash), "AUTO applies the retention policy for a confirmed full disk");
            JournalEntry row = f.row("APPLY_RETENTION");
            check("PENDING_VERIFY".equals(row.result()) && row.undoToken().isBlank() && "autopilot".equals(row.actor()),
                    "retention cannot be undone and awaits verification: " + row);
            check(!f.engine.undo(row.id(), "bob").ok(), "an action without undo token reports that it cannot be undone");
            check(Files.exists(f.root.resolve("logs/latest.log")), "the current log is never deleted");
            // still full five minutes later: escalate, nothing to undo
            f.clock.advance(6 * MINUTE);
            f.log(diskLog(f.clock));
            f.engine.evaluate();
            JournalEntry failing = f.row("APPLY_RETENTION");
            check("STILL_FAILING".equals(failing.result()) && f.recorder.count(EventKind.ESCALATION) == 1,
                    "a disk that stays full after cleanup escalates to a human: " + failing);
        }
        try (Fixture f = new Fixture("AUTO")) {
            Path oldLog = Files.writeString(f.root.resolve("logs/2026-09-01-1.log"), "expired diagnostic\n");
            Files.setLastModifiedTime(oldLog, FileTime.fromMillis(f.clock.millis - 40 * DAY));
            f.runtime.disk = OptionalLong.of(80L * 1024L * 1024L);
            f.log(diskLog(f.clock));
            f.engine.evaluate();
            f.clock.advance(6 * MINUTE);
            f.log(f.cleanLog());
            f.engine.evaluate();
            check("RESOLVED".equals(f.row("APPLY_RETENTION").result()), "retention is verified once the disk errors stop");
        }
        // Not confident enough without a probe showing a nearly full volume: never automatic
        try (Fixture f = new Fixture("AUTO")) {
            Path oldLog = Files.writeString(f.root.resolve("logs/2026-09-01-1.log"), "expired diagnostic\n");
            Files.setLastModifiedTime(oldLog, FileTime.fromMillis(f.clock.millis - 40 * DAY));
            f.runtime.disk = OptionalLong.of(500L * 1024L * 1024L * 1024L);
            f.log(diskLog(f.clock));
            f.engine.evaluate();
            check(Files.exists(oldLog) && f.engine.journal(10).stream().noneMatch(e -> e.action().equals("APPLY_RETENTION") && e.executedAt() > 0),
                    "a disk that reports plenty of free space must not trigger deletion");
        }
        // Nothing to delete: blocked
        try (Fixture f = new Fixture("AUTO")) {
            f.runtime.disk = OptionalLong.of(80L * 1024L * 1024L);
            f.log(diskLog(f.clock));
            Evaluation evaluation = f.engine.evaluate();
            check(evaluation.decisions().stream().anyMatch(p -> p.action() == ActionType.APPLY_RETENTION && p.outcome() == PolicyOutcome.BLOCKED),
                    "retention with an empty preview is blocked");
        }
    }

    private static void testCapsRestartAndQuietHours() throws Exception {
        // Daily cap: four broken plugins, three automatic actions, the fourth waits for a human
        try (Fixture f = new Fixture("AUTO")) {
            List<String> lines = new ArrayList<>();
            lines.add("[" + stamp(f.clock, 100) + " INFO]: Starting minecraft server version 1.21.4");
            for (int i = 1; i <= 4; i++) {
                f.jar("Broken" + i + ".jar", "Broken" + i, 5);
                lines.add("[" + stamp(f.clock, 60 - i) + " ERROR]: Could not load 'plugins/Broken" + i + ".jar' in folder 'plugins'");
                lines.add("org.bukkit.plugin.InvalidPluginException: org.bukkit.plugin.InvalidDescriptionException: Invalid plugin.yml");
            }
            f.log(lines);
            f.engine.evaluate();
            long executed = f.engine.journal(100).stream().filter(e -> e.action().equals("QUARANTINE_ARTIFACT") && e.executedAt() > 0).count();
            long queued = f.engine.journal(100).stream().filter(e -> e.action().equals("QUARANTINE_ARTIFACT") && e.queued()).count();
            check(executed == 3 && queued == 1, "the daily cap allows three automatic actions and queues the rest, got " + executed + "/" + queued);
            check(f.engine.status().autoActionsLast24h() == 3, "the status shows the used daily budget");
        }
        // Explicit allow-restart: the follow-up restart runs automatically
        try (Fixture f = new Fixture("AUTO")) {
            f.config.put("autopilot.allow-restart", "true");
            f.jar("BrokenPlugin.jar", "BrokenPlugin", 5);
            f.log(brokenLog(f.clock, "BrokenPlugin.jar"));
            f.engine.evaluate();
            JournalEntry restart = f.row("RESTART_SERVER");
            check(f.restarts.get() == 1 && restart.executedAt() > 0 && "autopilot".equals(restart.actor()),
                    "allow-restart lets the autopilot restart once after a quarantine");
        }
        // Players online: restart queued instead
        try (Fixture f = new Fixture("AUTO")) {
            f.config.put("autopilot.allow-restart", "true");
            f.runtime.players = 4;
            f.jar("BrokenPlugin.jar", "BrokenPlugin", 5);
            f.log(brokenLog(f.clock, "BrokenPlugin.jar"));
            f.engine.evaluate();
            check(f.restarts.get() == 0 && f.row("RESTART_SERVER").queued(), "no automatic restart while players are online");
            ActionResult approved = f.engine.approve(f.row("RESTART_SERVER").id(), "alice");
            check(approved.ok() && f.restarts.get() == 1, "an operator can approve the queued restart");
        }
        // Quiet hours: outside the window the restart waits
        try (Fixture f = new Fixture("AUTO")) {
            int hour = java.time.LocalDateTime.ofInstant(Instant.ofEpochMilli(f.clock.millis), f.clock.getZone()).getHour();
            f.config.put("autopilot.allow-restart", "true");
            f.config.put("autopilot.quiet-hours", ((hour + 6) % 24) + "-" + ((hour + 8) % 24));
            f.jar("BrokenPlugin.jar", "BrokenPlugin", 5);
            f.log(brokenLog(f.clock, "BrokenPlugin.jar"));
            f.engine.evaluate();
            check(f.restarts.get() == 0 && f.row("RESTART_SERVER").queued(), "outside the quiet hours the restart is queued");
        }
        // Raising the cap to one: the restart needs budget too
        try (Fixture f = new Fixture("AUTO")) {
            f.config.put("autopilot.allow-restart", "true");
            f.config.put("autopilot.max-actions-per-day", "1");
            f.jar("BrokenPlugin.jar", "BrokenPlugin", 5);
            f.log(brokenLog(f.clock, "BrokenPlugin.jar"));
            f.engine.evaluate();
            check(f.restarts.get() == 0 && f.row("RESTART_SERVER").queued(), "the restart counts against the daily cap");
        }
        // Cooldown: after the cooldown a repeated action on a culprit is allowed again (second plugin generation)
        try (Fixture f = new Fixture("AUTO")) {
            f.jar("BrokenPlugin.jar", "BrokenPlugin", 5);
            f.log(brokenLog(f.clock, "BrokenPlugin.jar"));
            f.engine.evaluate();
            f.jar("OtherBroken.jar", "OtherBroken", 5);
            f.log(brokenLog(f.clock, "OtherBroken.jar"));
            f.engine.evaluate();
            check(f.engine.journal(50).stream().filter(e -> e.action().equals("QUARANTINE_ARTIFACT") && e.executedAt() > 0).count() == 2,
                    "different culprits do not share a cooldown");
        }
    }

    private static void testKillSwitchAndBusy() throws Exception {
        try (Fixture f = new Fixture("APPROVE")) {
            Path jar = f.jar("BrokenPlugin.jar", "BrokenPlugin", 5);
            f.log(brokenLog(f.clock, "BrokenPlugin.jar"));
            f.engine.evaluate();
            JournalEntry queued = f.engine.pending().get(0);
            f.config.put("autopilot.mode", "OFF");
            check(!f.engine.approve(queued.id(), "alice").ok() && Files.exists(jar), "OFF refuses approvals immediately");
            Evaluation off = f.engine.evaluate();
            check(off.skipped() && off.mode() == Mode.OFF, "OFF stops evaluation");
            check(f.engine.pending().isEmpty() && f.row("QUARANTINE_ARTIFACT").result().equals("CANCELLED"),
                    "switching OFF cancels every queued action");
            check(f.engine.status().headline().contains("off"), "the status says that the autopilot is off");
            check(!"AWAITING_APPROVAL".equals(f.engine.lastEvaluation().analysis().diagnoses().get(0).status()),
                    "a finding must not keep waiting for an approval that the kill switch cancelled");
            f.config.put("autopilot.mode", "AUTO");
            f.engine.evaluate();
            f.config.put("autopilot.mode", "OFF");
            f.engine.evaluate();
            check(f.engine.cancelQueued("again") == 0, "nothing is left to cancel");
        }
        try (Fixture f = new Fixture("APPROVE")) {
            f.jar("BrokenPlugin.jar", "BrokenPlugin", 5);
            f.log(brokenLog(f.clock, "BrokenPlugin.jar"));
            f.engine.evaluate();
            check("AWAITING_APPROVAL".equals(f.engine.lastEvaluation().analysis().diagnoses().get(0).status()), "fixture: waiting");
            check(f.engine.cancelQueued("Autopilot was switched off.") == 1, "one queued action cancelled");
            check("OPEN".equals(f.engine.lastEvaluation().analysis().diagnoses().get(0).status()),
                    "the finding shown right after the kill switch must already be open again");
        }
        try (Fixture f = new Fixture("AUTO")) {
            Path jar = f.jar("BrokenPlugin.jar", "BrokenPlugin", 5);
            f.log(brokenLog(f.clock, "BrokenPlugin.jar"));
            f.config.put("autopilot.mode", "OFF");
            f.engine.evaluate();
            check(Files.exists(jar) && f.engine.journal(10).isEmpty(), "OFF takes effect before any automatic action");
            f.config.put("autopilot.mode", "AUTO");
            f.runtime.busy = true;
            Evaluation busy = f.engine.evaluate();
            check(busy.skipped() && busy.skipReason().contains("backup") && Files.exists(jar) && f.engine.journal(10).isEmpty(),
                    "evaluation is skipped while a backup or restore runs");
            f.runtime.busy = false;
            f.engine.evaluate();
            check(!Files.exists(jar), "evaluation resumes afterwards");
        }
    }

    private static void testGuardrailDualControl() throws Exception {
        try (Fixture f = new Fixture("AUTO")) {
            check(f.manager.saveGuardrail("autopilot_*", -1, false, -1, -1, false, true).contains("saved"), "guardrail fixture");
            Path jar = f.jar("BrokenPlugin.jar", "BrokenPlugin", 5);
            f.log(brokenLog(f.clock, "BrokenPlugin.jar"));
            f.engine.evaluate();
            JournalEntry held = f.row("QUARANTINE_ARTIFACT");
            check(held.queued() && Files.exists(jar) && !held.approvalId().isBlank() && held.detail().contains("guardrail"),
                    "a dual-control guardrail holds the automatic action and reuses the approval flow: " + held);
            ActionResult first = f.engine.approve(held.id(), "alice");
            check(!first.ok() && Files.exists(jar), "the two-person rule still applies to the human who approves");
            String approvalId = f.row("QUARANTINE_ARTIFACT").approvalId();
            check(f.manager.decideApproval(approvalId, "alice", true).contains("different operator"), "no self approval");
            check(f.manager.decideApproval(approvalId, "reviewer", true).contains("approved"), "a second operator approves");
            ActionResult second = f.engine.approve(held.id(), "alice");
            check(second.ok() && !Files.exists(jar), "after the second operator approved the action runs: " + second.message());
        }
    }

    private static void testPanelProtectionEndToEnd() throws Exception {
        try (Fixture f = new Fixture("AUTO")) {
            Path dash = f.jar("Dash-5.0.jar", "Dash", 5);
            f.log(brokenLog(f.clock, "Dash-5.0.jar"));
            Evaluation evaluation = f.engine.evaluate();
            check(Files.exists(dash) && f.engine.journal(10).stream().noneMatch(e -> e.action().equals("QUARANTINE_ARTIFACT")),
                    "the panel must never quarantine itself, even in AUTO");
            Diagnosis d = evaluation.analysis().diagnoses().get(0);
            check("PANEL".equals(d.culprit().kind()) && d.recommendedActions().stream().noneMatch(a -> a.type() == ActionType.QUARANTINE_ARTIFACT),
                    "the panel is reported as culprit without a quarantine recommendation");
            check(!f.engine.apply(d.id(), ActionType.QUARANTINE_ARTIFACT, "admin").ok(), "not even a manual apply is offered for the panel");
            check(f.manager.quarantineArtifactTracked("Dash-5.0.jar", "autopilot").ok() == false && Files.exists(dash),
                    "the Guided Safe Mode backend also refuses the panel jar");
        }
    }

    private static void testFalsePositivesNeverAct() throws Exception {
        try (Fixture f = new Fixture("AUTO")) {
            f.jar("Foo-1.2.jar", "Foo", 60 * 24 * 3);
            List<String> lines = new ArrayList<>();
            lines.add("[" + stamp(f.clock, 100) + " INFO]: Starting minecraft server version 1.21.4");
            for (int i = 0; i < 25; i++) {
                lines.add("[" + stamp(f.clock, 90 - i) + " WARN]: Can't keep up! Is the server overloaded? Running " + (2000 + i) + "ms or " + (40 + i) + " ticks behind");
            }
            lines.add("[" + stamp(f.clock, 50) + " WARN]: Alex moved too quickly! -1.0,0.0,2.5");
            lines.add("[" + stamp(f.clock, 49) + " WARN]: Failed to verify username!");
            lines.add("[" + stamp(f.clock, 48) + " WARN]: [Foo] Loaded class org.x.Y from Bar v1 which is not a depend, softdepend or loadbefore of Foo");
            lines.add("[" + stamp(f.clock, 47) + " INFO]: <Alex> NoClassDefFoundError lol");
            f.log(lines);
            Evaluation evaluation = f.engine.evaluate();
            check(evaluation.analysis().diagnoses().size() == 1 && "OVERLOAD".equals(evaluation.analysis().diagnoses().get(0).ruleId()),
                    "only the repeated overload warning is reported");
            check(f.engine.journal(10).isEmpty() && evaluation.decisions().isEmpty(),
                    "harmless warnings never trigger an action, even in AUTO mode");
            check(f.recorder.events.stream().noneMatch(e -> e.kind() == EventKind.ACTION_EXECUTED || e.kind() == EventKind.APPROVAL_NEEDED),
                    "no action events for warnings");
            check(f.engine.status().openDiagnoses() == 0 && f.engine.status().headline().startsWith("Watching"),
                    "a mere overload warning is not an open issue: " + f.engine.status().headline());
        }
    }

    private static void testNotificationsAreRateLimited() throws Exception {
        try (Fixture f = new Fixture("SUGGEST")) {
            f.jar("BrokenPlugin.jar", "BrokenPlugin", 5);
            f.log(brokenLog(f.clock, "BrokenPlugin.jar"));
            f.engine.evaluate();
            f.clock.advance(MINUTE);
            f.engine.evaluate();
            f.clock.advance(20 * MINUTE);
            f.log(brokenLog(f.clock, "BrokenPlugin.jar"));
            f.engine.evaluate();
            check(f.recorder.count(EventKind.DIAGNOSIS) == 1,
                    "an unchanged finding is announced once, not once per evaluation or per cooldown");
            // A material change (the number of occurrences at least doubles) is announced again after the cooldown
            f.clock.advance(20 * MINUTE);
            List<String> more = new ArrayList<>(brokenLog(f.clock, "BrokenPlugin.jar"));
            more.addAll(brokenLog(f.clock, "BrokenPlugin.jar"));
            f.log(more);
            f.engine.evaluate();
            check(f.recorder.count(EventKind.DIAGNOSIS) == 2, "a clearly worsened finding is announced again after the cooldown");
            // Queue expiry
            try (Fixture g = new Fixture("APPROVE")) {
                g.jar("BrokenPlugin.jar", "BrokenPlugin", 5);
                g.log(brokenLog(g.clock, "BrokenPlugin.jar"));
                g.engine.evaluate();
                check(g.engine.pending().size() == 1, "a queued action exists");
                g.clock.advance(25L * 60L * MINUTE);
                g.log(brokenLog(g.clock, "BrokenPlugin.jar"));
                g.engine.evaluate();
                check(g.engine.journal(20).stream().filter(e -> e.action().equals("QUARANTINE_ARTIFACT")).allMatch(e -> !e.queued() || e.createdAt() > g.clock.millis - 60 * MINUTE),
                        "queued actions expire after 24 hours");
            }
        }
    }

    private static void testRootCauseReportIsFedByEngine() throws Exception {
        try (Fixture f = new Fixture("SUGGEST")) {
            f.jar("BrokenPlugin.jar", "BrokenPlugin", 5);
            f.log(brokenLog(f.clock, "BrokenPlugin.jar"));
            IntelligenceManager.RootCauseReport report = f.manager.rootCauseReport();
            check("critical".equals(report.severity()) && report.summary().contains("BrokenPlugin"),
                    "the Root Cause Explorer must show the engine's diagnosis: " + report.summary());
            check(report.evidence().stream().anyMatch(line -> line.contains("Could not load 'plugins/BrokenPlugin.jar'")),
                    "evidence lines come from the incident");
            check(report.recommendations().stream().anyMatch(text -> text.contains("Guided Safe Mode") || text.contains("quarantine")
                            || text.contains("Move BrokenPlugin.jar")), "recommendations name the quarantine");
            f.log(List.of("[12:00:00 INFO]: Done (3.1s)! For help, type \"help\""));
            IntelligenceManager.RootCauseReport calm = f.manager.rootCauseReport();
            check("info".equals(calm.severity()) && calm.summary().contains("No strong failure signature") && !calm.recommendations().isEmpty(),
                    "a clean log keeps the old calm report");
            try (java.sql.Connection connection = f.manager.openConnection(); Statement statement = connection.createStatement();
                    var rs = statement.executeQuery("SELECT COUNT(*) FROM sqlite_master WHERE name IN ('intel_autopilot_journal','intel_autopilot_state')")) {
                check(rs.next() && rs.getInt(1) == 2, "IntelligenceManager creates the autopilot tables");
            }
        }
    }

    // Utilities

    private static void deleteTree(Path root) throws Exception {
        if (root == null || !Files.exists(root)) return;
        try (var paths = Files.walk(root)) {
            for (Path path : paths.sorted(java.util.Comparator.reverseOrder()).toList()) Files.deleteIfExists(path);
        }
    }

    private static void check(boolean condition, String message) {
        if (!condition) throw new AssertionError(message);
    }
}
