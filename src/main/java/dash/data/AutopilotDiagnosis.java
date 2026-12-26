package dash.data;

import dash.data.AutopilotModels.Analysis;
import dash.data.AutopilotModels.ActionType;
import dash.data.AutopilotModels.ArtifactInfo;
import dash.data.AutopilotModels.Culprit;
import dash.data.AutopilotModels.Diagnosis;
import dash.data.AutopilotModels.EvidenceLine;
import dash.data.AutopilotModels.Factor;
import dash.data.AutopilotModels.Hints;
import dash.data.AutopilotModels.Hypothesis;
import dash.data.AutopilotModels.Incident;
import dash.data.AutopilotModels.RecommendedAction;
import dash.data.AutopilotModels.TimelineEvent;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Incident-based log diagnosis: parses a log window into entries with stack traces, collapses repeats into incidents,
 * classifies them with a weighted rule table, attributes a culprit artifact and explains the confidence with factors.
 * Pure Java and side-effect free; identical in Dash, ForgeDash and FabricDash.
 */
public final class AutopilotDiagnosis {
    private AutopilotDiagnosis() {
    }

    private static final long LOW_DISK_BYTES = 2L * 1024L * 1024L * 1024L;
    private static final int MAX_FRAMES = 120;
    private static final int MAX_EXC_LINES = 60;
    private static final int MAX_LINE = 600;

    // Log format

    private static final Pattern TS = Pattern.compile(
            "^\\[(?:(\\d{1,2})([A-Za-z]{3})(\\d{4}) )?(\\d{1,2}):(\\d{2}):(\\d{2})(?:[.,]\\d{1,3})?"
                    + "(?: (TRACE|DEBUG|INFO|WARN|WARNING|ERROR|FATAL|SEVERE))?]\\s*");
    private static final Pattern THREAD_LEVEL = Pattern.compile(
            "^\\[([^\\]]*?)/(TRACE|DEBUG|INFO|WARN|WARNING|ERROR|FATAL|SEVERE)]\\s*");
    private static final Pattern LOGGER = Pattern.compile("^\\[([^\\]]*)]\\s*:\\s?");
    /** Fabric names the logger in parentheses without a colon: {@code [12:00:00] [Server thread/ERROR] (modid) message}. */
    private static final Pattern PAREN_LOGGER = Pattern.compile("^\\(([^()\\r\\n]{1,80})\\)\\s*:?\\s?");
    private static final Pattern FRAME = Pattern.compile("^\\s*at\\s+(\\S.*)$");
    private static final Pattern JAR_HINT = Pattern.compile("\\[([^\\]\\s:%!]+?\\.jar)", Pattern.CASE_INSENSITIVE);
    /** Marker lines of a server start. A boot prints several of them (bootstrap, version, listener); each kind counts once. */
    private static final List<Pattern> START_MARKERS = List.of(
            Pattern.compile("\\[bootstrap] (?:Running Java|Loading \\S+ \\S+ for Minecraft)|Loading libraries, please wait"),
            Pattern.compile("Starting minecraft server version"),
            Pattern.compile("Starting Minecraft server on"),
            Pattern.compile("Starting org\\.bukkit\\.craftbukkit\\.Main|Starting net\\.minecraft\\.server\\.Main"
                    + "|Starting net\\.minecraft\\.server\\.dedicated"),
            Pattern.compile("ModLauncher running|Loading Minecraft \\S+ with Fabric Loader"));
    private static final Pattern PLUGIN_LIST_HEADER = Pattern.compile("(?i)\\b(?:Bukkit|Paper|Spigot) plugins \\(\\d+\\):?");
    private static final Pattern PLUGIN_LIST_ITEM = Pattern.compile("^\\s*-\\s+([^()\\s][^()]*?)(?:\\s+\\([^)]*\\))?\\s*$");
    private static final Pattern PLUGIN_LOADING = Pattern.compile("^\\[([^\\]]{1,60})] (?:Loading|Enabling) (\\S+) v\\S+");
    private static final Map<String, Integer> MONTHS = Map.ofEntries(
            Map.entry("jan", 1), Map.entry("feb", 2), Map.entry("mar", 3), Map.entry("apr", 4), Map.entry("may", 5),
            Map.entry("jun", 6), Map.entry("jul", 7), Map.entry("aug", 8), Map.entry("sep", 9), Map.entry("oct", 10),
            Map.entry("nov", 11), Map.entry("dec", 12));

    // Noise list: known harmless lines never raise an alarm

    private static final List<Pattern> NOISE = List.of(
            Pattern.compile("moved too quickly!|moved wrongly!"),
            Pattern.compile("Keeping entity .* that already exists with UUID"),
            Pattern.compile("Ignoring unknown attribute"),
            Pattern.compile("(?i)Failed to verify username|Failed to retrieve profile key pair|sessionserver"
                    + "|authentication servers are (?:down|unavailable)|Could not authenticate|Invalid session"),
            Pattern.compile("(?i)lost connection:|Disconnecting .{0,80}:|Connection reset by peer|Read timed out"
                    + "|Broken pipe|ReadTimeoutException|ClosedChannelException|Connection timed out|Timed out"),
            Pattern.compile("(?i)Legacy plugin .* does not specify an api-version|Initializing Legacy Material Support"
                    + "|is deprecated|deprecated and will be removed|Unknown or incomplete command|Unknown command"),
            Pattern.compile("Loaded class \\S+ from \\S+ which is not a depend"),
            Pattern.compile("(?i)SERVER IS RUNNING IN OFFLINE/INSECURE MODE|Enabling offline mode|online-mode"),
            Pattern.compile("(?i)Failed to check for updates|Could not check for updates|update ?check"
                    + "|new version (?:is )?available|checking for updates"),
            Pattern.compile("Mismatch in destroy block pos"),
            Pattern.compile("(?i)was kicked|left the game|joined the game|logged in with entity id"),
            Pattern.compile("^\\s*(?:\\[Not Secure\\]\\s*)?<[^>\\s]{1,40}>\\s"),
            Pattern.compile("issued server command"),
            Pattern.compile("(?i)Failed to load advancement|Couldn't parse element|Unable to resolve texture"),
            Pattern.compile("(?i)Ambiguous plugin name .* for files"),
            // Minecraft's own hardware probe (oshi) fails on many Windows hosts at every start; the server is fine
            Pattern.compile("(?i)Unable to locate English counter names in registry|Failed to get system info for"
                    + "|HkeyPerformanceDataUtil|PerfCounterQuery|oshi\\.(?:software|hardware|driver|util)\\."),
            Pattern.compile("Ambiguity between arguments \\["),
            Pattern.compile("(?i)Mods loaded with \\d+ issues?|uses the deprecated `\\w+` property|DedicatedLanServerPinger"));

    // Platform and panel packages are never blamed

    private static final List<String> PLATFORM_PREFIXES = List.of("java.", "javax.", "jdk.", "sun.", "com.sun.",
            "net.minecraft.", "net.minecraftforge.", "org.bukkit.", "org.spigotmc.", "io.papermc.", "com.destroystokyo.",
            "ca.spottedleaf.", "net.neoforged.", "net.fabricmc.", "org.apache.logging.", "io.netty.", "it.unimi.",
            "com.mojang.", "org.slf4j.", "org.spongepowered.", "cpw.mods.", "org.objectweb.asm.", "net.kyori.",
            "com.google.common.", "org.yaml.snakeyaml.", "org.sqlite.", "com.velocitypowered.", "net.md_5.",
            "org.eclipse.", "org.apache.");
    private static final List<String> PANEL_PREFIXES = List.of("dash.", "forgedash.", "fabricdash.", "neodash.");
    private static final Pattern PANEL_NAME = Pattern.compile(
            "(?i)^(?:neo|forge|fabric)?dash(?:[-_ .]?v?\\d[\\w.\\-+]*|[-_ .]mc\\d[\\w.\\-+]*)?$");
    private static final Pattern PLATFORM_NAME = Pattern.compile(
            "(?i)^(?:paper|spigot|bukkit|craftbukkit|purpur|folia|pufferfish|leaf|minecraft|java|neoforge|forge"
                    + "|fabric-loader|fabricloader|fabric-api|fabric|server|mojang|velocity|bungeecord|waterfall)"
                    + "(?:[-_ .]?v?\\d[\\w.\\-+]*)?$");

    // Explicit statements that name an artifact: pattern, group value is a jar file or a plugin/mod name

    private static final List<Pattern> EXPLICIT = List.of(
            Pattern.compile("Could not load (?:plugin )?'(?:[^']*[\\\\/])?([^'\\\\/]+\\.jar)'"),
            Pattern.compile("Error occurred while (?:enabling|loading) (\\S+)"),
            Pattern.compile("Could not pass event \\S+ to (\\S+)"),
            Pattern.compile("Task #\\d+ for (\\S+)"),
            Pattern.compile("Failed to load plugin ([^\\s:]+)"),
            Pattern.compile("to run '([^']+)'"),
            Pattern.compile("(?i)Mod ['\"]?([^'\"\\n(]{1,60}?)['\"]? \\(([\\w\\-]+)\\)"),
            Pattern.compile("(?i)Failed to load mod ([\\w.\\-]+)"),
            Pattern.compile("(?i)Requested by: '([\\w\\-]+)'"),
            Pattern.compile("(?i)Mod file (?:\\S*[\\\\/])?([^\\s\\\\/]+\\.jar)"),
            Pattern.compile("(?i)Invalid mod file found (?:\\S*[\\\\/])?([^\\s\\\\/]+\\.jar)"),
            Pattern.compile("(?i)\\(([\\w\\-]+)\\) has failed to load correctly"),
            Pattern.compile("(?i)entrypoints? '[^']*' provided by '([\\w\\-]+)'|errors, provided by '([\\w\\-]+)'"),
            Pattern.compile("(?i)Mixin apply for mod ([\\w\\-]+) failed"),
            Pattern.compile("(?i)Failed to enable plugin (\\S+)"),
            Pattern.compile("(?i)([\\w.\\-]+)\\.mixins?\\.json"),
            Pattern.compile("(?i)Invalid or corrupt jarfile (\\S+\\.jar)"));
    private static final Pattern MESSAGE_TAG = Pattern.compile("^\\[([^\\]]{2,40})]");
    private static final Pattern FOLDER_NAME = Pattern.compile("(?i)(?:plugins|mods)[/\\\\]([A-Za-z0-9_.\\- ]{2,60})[/\\\\]");
    private static final Pattern MISSING_CLASS = Pattern.compile(
            "(?:NoClassDefFoundError|ClassNotFoundException|NoSuchMethodError|NoSuchFieldError)\\s*:?\\s*([\\w$./]+)");
    private static final Pattern EXCEPTION_CLASS = Pattern.compile(
            "(?:^|\\s)((?:[A-Za-z_][\\w$]*\\.)+[A-Z][\\w$]*(?:Exception|Error))\\b");

    // Rules

    private enum Mode { ARTIFACT, SYSTEM, BOTH }

    private static final class Rule {
        final String id;
        final String category;
        final String severity;
        final int priority;
        final Pattern pattern;
        final Mode mode;
        final String systemLabel;
        final String title;
        final String titleNoCulprit;
        final String summary;
        final List<String> alternatives;
        boolean specific;
        boolean deterministic;
        boolean anyLevel;
        boolean notify = true;
        int minOccurrences = 1;
        int maxConfidence = 100;
        int minRank = 4;

        Rule(String id, String category, String severity, int priority, String regex, Mode mode, String systemLabel,
                String title, String titleNoCulprit, String summary, String... alternatives) {
            this.id = id;
            this.category = category;
            this.severity = severity;
            this.priority = priority;
            this.pattern = Pattern.compile(regex, Pattern.MULTILINE);
            this.mode = mode;
            this.systemLabel = systemLabel;
            this.title = title;
            this.titleNoCulprit = titleNoCulprit;
            this.summary = summary;
            this.alternatives = List.of(alternatives);
        }

        Rule specific() { specific = true; return this; }
        Rule deterministic() { deterministic = true; return this; }
        Rule anyLevel() { anyLevel = true; return this; }
        Rule silent() { notify = false; return this; }
        Rule min(int value) { minOccurrences = value; return this; }
        Rule cap(int value) { maxConfidence = value; return this; }
        Rule rank(int value) { minRank = value; return this; }
    }

    /** Rule table, highest priority first: the first matching rule decides an entry's classification. */
    private static final List<Rule> RULES = List.of(
            new Rule("CRASH_REPORT", "CRASH", "critical", 95,
                    "This crash report has been saved to|---- Minecraft Crash Report ----"
                            + "|A fatal error has been detected by the Java Runtime Environment|^#\\s*SIGSEGV"
                            + "|\\bhs_err_pid\\d+|EXCEPTION_ACCESS_VIOLATION",
                    Mode.BOTH, "Server process", "Server crash involving {c}", "Server crash detected",
                    "The server process crashed and wrote a crash report.",
                    dash.web.Words.pick("A native library or JVM bug unrelated to any plugin or mod", "A native library or JVM bug unrelated to any mod"),
                    "Faulty hardware or an exhausted system resource").specific().anyLevel(),
            new Rule("OOM", "MEMORY", "critical", 90, "OutOfMemoryError",
                    Mode.BOTH, "JVM memory", "Server ran out of memory around {c}", "Server ran out of memory",
                    "The JVM exhausted available memory.",
                    dash.web.Words.pick("The heap limit is simply too low for the player count and plugin set", "The heap limit is simply too low for the player count and mod set"),
                    dash.web.Words.pick("A memory leak in one plugin or mod", "A memory leak in one mod")).specific(),
            new Rule("WATCHDOG", "WATCHDOG", "critical", 88,
                    "A single server tick took \\d+(?:[.,]\\d+)? seconds|Considering it to be crashed"
                            + "|The server has stopped responding|--- DO NOT REPORT THIS TO PAPER|Server Watchdog",
                    Mode.BOTH, "Server tick loop", "Server tick stalled in {c}", "Server tick stalled (watchdog)",
                    "The server watchdog detected a stalled tick.",
                    "Slow disk I/O or a long world save blocked the main thread",
                    dash.web.Words.pick("A plugin or mod doing blocking work on the main thread", "A mod doing blocking work on the main thread")).specific(),
            new Rule("PORT_IN_USE", "PORT", "critical", 86,
                    "FAILED TO BIND TO PORT|Address already in use|java\\.net\\.BindException"
                            + "|Perhaps a server is already running on that port",
                    Mode.BOTH, "Network port", "Network port used by {c} is already occupied", "Server port is already in use",
                    "The configured network port is already occupied.",
                    "A second server instance is still running",
                    "Another program on this machine uses the port").specific(),
            new Rule("DISK_FULL", "DISK", "critical", 85,
                    "(?i)No space left on device|There is not enough space on the disk|Disk quota exceeded|\\bENOSPC\\b",
                    Mode.BOTH, "Disk space", "Disk is full", "Server disk is full",
                    "The server storage volume is full.",
                    "A quota on the hosting account rather than the physical disk",
                    "A runaway log or backup directory").specific(),
            new Rule("JAVA_INCOMPATIBLE", "INCOMPATIBLE", "critical", 79,
                    "UnsupportedClassVersionError|compiled by a more recent version of the Java Runtime"
                            + "|Unsupported class file major version",
                    Mode.ARTIFACT, "", "{c} needs a newer Java version", "An artifact needs a newer Java version",
                    "An artifact was built for a newer Java version than this server runs.",
                    "The artifact targets a different Minecraft version, not just a different Java").specific().deterministic(),
            new Rule("MISSING_DEPENDENCY", "DEPENDENCY", "critical", 78,
                    "NoClassDefFoundError|ClassNotFoundException|NoSuchMethodError|NoSuchFieldError"
                            + "|(?i:Unknown/missing dependency)|Unknown dependency|requires [^\\n]{1,100} to be installed"
                            + "|Missing or unsupported mandatory dependencies|Could not find (?:required )?dependency",
                    Mode.ARTIFACT, "", "{c} cannot find a required class or dependency",
                    "A required class or dependency is missing",
                    dash.web.Words.pick("A plugin or mod dependency is missing or incompatible.", "A mod dependency is missing or incompatible."),
                    "The artifact was built for a different server or Minecraft version",
                    "A shaded library was stripped or relocated incorrectly").specific().deterministic(),
            new Rule("MIXIN_FAILURE", "MIXIN", "critical", 80,
                    "(?i)Mixin apply failed|Mixin apply for mod \\S+ failed|Mixin transformation of [^\\n]{1,200} failed|InvalidMixinException"
                            + "|MixinApplyError|MixinTransformerError|Critical injection failure"
                            + "|MixinTargetAlreadyLoadedException|Mixin config [^\\n]{1,120} failed",
                    Mode.ARTIFACT, "", "Mixin failure in {c}", "A mod mixin failed to apply",
                    "A mod mixin could not be applied to this game version.",
                    "Two mods patch the same method and conflict",
                    "The mod targets another Minecraft version").specific().deterministic(),
            new Rule("PLUGIN_LOAD_FAILURE", "LOAD_FAILURE", "critical", 70,
                    "Could not load (?:plugin )?'[^']*'|Error occurred while (?:enabling|loading) \\S+|Failed to load plugin"
                            + "|InvalidPluginException|InvalidDescriptionException|Invalid plugin\\.yml"
                            + "|Cannot find main class|Failed to enable plugin",
                    Mode.ARTIFACT, "", "Plugin failed to load: {c}", "A plugin failed to load",
                    "A plugin failed during loader initialization.",
                    "The jar file is corrupt or incomplete (download it again)",
                    "The plugin needs a different server version or a missing dependency").specific().deterministic(),
            new Rule("MOD_LOAD_FAILURE", "LOAD_FAILURE", "critical", 69,
                    "(?i)Incompatible mods? (?:found|set)|Mod resolution (?:failed|encountered)|Some of your mods are incompatible"
                            + "|Mod loading has failed|Failed to load mod\\b|has failed to load correctly|ModLoadingException"
                            + "|LoadingFailedException|FormattedException|Could not execute entrypoint stage|EntrypointException"
                            + "|InvalidModFileException|Invalid mod file found"
                            + "|Mod ['\"]?[^\\n]{1,80}?['\"]? \\([\\w\\-]+\\) (?:\\S+ )?requires"
                            + "|Mod file \\S+ (?:is missing|needs to be|is not a valid|is incompatible|has been made incompatible)",
                    Mode.ARTIFACT, "", "Mod failed to load: {c}", "A mod failed to load",
                    "A mod failed during loader initialization.",
                    "The mod targets a different Minecraft or loader version",
                    "A required library mod is missing").specific().deterministic(),
            new Rule("CORRUPTION", "CORRUPTION", "warning", 60,
                    "(?i)Invalid or corrupt jarfile|ZipException|zip END header not found|error in opening zip file"
                            + "|\\bcorrupt(?:ed|ion)?\\b|Not in GZIP format",
                    Mode.BOTH, "Server files", "Corrupt file affecting {c}", "A corrupt file was detected",
                    "A file or world resource appears corrupted.",
                    "A partial upload or interrupted download left a broken file",
                    "Disk errors damaged the file").rank(3),
            new Rule("WORLD_ERROR", "WORLD", "warning", 55,
                    "(?i)Failed to load chunk|Exception reading [^\\n]{0,120}\\.mca|Chunk file at [^\\n]{1,120} is in the wrong location"
                            + "|Failed to read chunk|Failed to save chunk|Could not save data|ChunkLoadingFailure"
                            + "|Error while loading chunk|Failed to write chunk",
                    Mode.SYSTEM, "World data", "World data errors", "World or chunk data errors",
                    "World data could not be read or written reliably.",
                    "A crash corrupted a region file",
                    "A world editing tool wrote invalid data").specific().cap(70),
            new Rule("CONFIG_INVALID", "CONFIG", "warning", 50,
                    "InvalidConfigurationException|Cannot load [^\\n]{1,160}\\.(?:yml|yaml|toml|json|properties)"
                            + "|mapping values are not allowed here|could not determine a constructor"
                            + "|while scanning a simple key|Failed to (?:parse|read|load) (?:the )?config",
                    Mode.BOTH, "Configuration", "Invalid configuration for {c}", "A configuration file is invalid",
                    "A configuration file has a syntax error.",
                    "A manual edit introduced a YAML or TOML syntax error",
                    dash.web.Words.pick("The plugin generated a config for a newer version", "The mod generated a config for a newer version")).specific().deterministic().rank(3),
            new Rule("OVERLOAD", "PERFORMANCE", "warning", 40,
                    "Can't keep up! Is the server overloaded|Running \\d+ms or \\d+ ticks behind",
                    Mode.SYSTEM, "Server tick rate", "Server is repeatedly overloaded", "Server is repeatedly overloaded",
                    "The server repeatedly cannot keep up with its tick rate; this is a warning, not a crash.",
                    "A short spike from world generation or a backup",
                    "Too little CPU for the player count").min(5).cap(55).silent(),
            new Rule("REPEATED_EXCEPTION", "EXCEPTION", "warning", 20,
                    "(?:[A-Za-z_][\\w$]*\\.)+[A-Z][\\w$]*(?:Exception|Error)\\b|Could not pass event"
                            + "|generated an exception",
                    Mode.ARTIFACT, "", "Repeated errors from {c}", "Repeated unclassified errors",
                    dash.web.Words.pick("The same exception is raised repeatedly by one plugin or mod.", "The same exception is raised repeatedly by one mod."),
                    "A one-off problem triggered by a single player action",
                    dash.web.Words.pick("An incompatibility with another plugin", "An incompatibility with another mod")).min(3).cap(70));

    // Public helpers

    /** True for the panel itself, server software and loaders; these are never blamed or acted upon. */
    public static boolean isProtectedName(String fileOrId) {
        if (fileOrId == null) return false;
        String stem = fileOrId.trim().replaceFirst("(?i)\\.jar$", "");
        return PANEL_NAME.matcher(stem).matches() || PLATFORM_NAME.matcher(stem).matches()
                || PANEL_NAME.matcher(stem.replaceFirst("[-_ ](?:v)?\\d.*$", "")).matches()
                || PLATFORM_NAME.matcher(stem.replaceFirst("[-_ ](?:v)?\\d.*$", "")).matches();
    }

    public static boolean isProtectedArtifact(ArtifactInfo info) {
        return info != null && (isProtectedName(info.fileName()) || isProtectedName(info.id()) || isProtectedName(info.stem()));
    }

    /** Ids of the built-in diagnosis rules (custom rules can react to a diagnosis type). */
    public static List<String> ruleIds() {
        List<String> ids = new ArrayList<>();
        for (Rule rule : RULES) ids.add(rule.id);
        return List.copyOf(ids);
    }

    /** One parsed log entry (header line plus its continuation lines) for the custom rule engine. */
    public record LogEntry(int line, long time, String level, String thread, String logger, String message, String text) {
    }

    /** Parses the log window into entries with resolved timestamps; no classification, no side effects. */
    public static List<LogEntry> logEntries(List<String> lines, long now, ZoneId zone, long fallbackTime) {
        if (lines == null || lines.isEmpty()) return List.of();
        ZoneId safeZone = zone == null ? ZoneId.systemDefault() : zone;
        List<Entry> parsed = parse(lines, new int[] {0}, new HashMap<>());
        resolveTimes(parsed, now, safeZone, fallbackTime > 0L ? fallbackTime : now);
        List<LogEntry> out = new ArrayList<>(parsed.size());
        for (Entry entry : parsed) {
            out.add(new LogEntry(entry.line, entry.time, entry.level, entry.thread, entry.logger, entry.message, entry.text()));
        }
        return List.copyOf(out);
    }

    /** Replaces numbers, UUIDs, hex ids, addresses and coordinates so repeats share a fingerprint. */
    public static String normalize(String text) {
        if (text == null) return "";
        String s = text;
        s = s.replaceAll("[0-9a-fA-F]{8}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{12}", "<uuid>");
        s = s.replaceAll("\\b(?:\\d{1,3}\\.){3}\\d{1,3}(?::\\d+)?\\b", "<ip>");
        s = s.replaceAll("-?\\d+(?:\\.\\d+)?\\s*,\\s*-?\\d+(?:\\.\\d+)?\\s*,\\s*-?\\d+(?:\\.\\d+)?", "<xyz>");
        s = s.replaceAll("0x[0-9a-fA-F]+|\\b[0-9a-fA-F]{8,}\\b", "<hex>");
        s = s.replaceAll("\\d+(?:\\.\\d+)?", "<n>");
        s = s.replaceAll("\\s+", " ").trim();
        return s.length() > 240 ? s.substring(0, 240) : s;
    }

    // Analysis

    public static Analysis analyze(List<String> lines, List<ArtifactInfo> artifacts, long now, ZoneId zone, Hints hints,
            long fallbackTime) {
        Hints safeHints = hints == null ? Hints.none() : hints;
        if (lines == null || lines.isEmpty()) return Analysis.empty(now);
        ZoneId safeZone = zone == null ? ZoneId.systemDefault() : zone;
        Index index = new Index(artifacts == null ? List.of() : artifacts);
        int[] starts = {0};
        List<Entry> entries = parse(lines, starts, index.loaded);
        index.lastSegment = starts[0];
        resolveTimes(entries, now, safeZone, fallbackTime > 0L ? fallbackTime : now);

        int noise = 0;
        List<Entry> classified = new ArrayList<>();
        for (Entry entry : entries) {
            Rule rule = classify(entry);
            if (rule == null) {
                if (entry.noise) noise++;
                continue;
            }
            entry.rule = rule;
            entry.headline = headline(entry);
            entry.fingerprint = rule.id + ":" + normalize(entry.headline);
            attribute(entry, index);
            classified.add(entry);
        }

        // Group entries into diagnoses by rule and culprit.
        Map<String, List<Entry>> groups = new LinkedHashMap<>();
        for (Entry entry : classified) {
            groups.computeIfAbsent(entry.rule.id + "|" + groupCulpritKey(entry), key -> new ArrayList<>()).add(entry);
        }
        List<Diagnosis> diagnoses = new ArrayList<>();
        int unclassified = 0;
        for (List<Entry> group : groups.values()) {
            Rule rule = group.get(0).rule;
            if (group.size() < rule.minOccurrences) {
                unclassified += group.size();
                continue;
            }
            diagnoses.add(buildDiagnosis(rule, group, index, safeHints));
        }
        diagnoses.sort(Comparator.comparingInt((Diagnosis d) -> severityRank(d.severity())).reversed()
                .thenComparing(Comparator.comparingInt(Diagnosis::confidence).reversed())
                .thenComparing(Comparator.comparingLong(Diagnosis::lastSeen).reversed()));
        return new Analysis(List.copyOf(diagnoses), List.copyOf(incidents(classified)), lines.size(), noise,
                unclassified, starts[0], now);
    }

    private static int severityRank(String severity) {
        return switch (severity) {
            case "critical" -> 3;
            case "warning" -> 2;
            default -> 1;
        };
    }

    // Parsing

    private static final class Frame {
        final String cls;
        final String jar;
        final int section;
        final int line;
        final String raw;

        Frame(String cls, String jar, int section, int line, String raw) {
            this.cls = cls;
            this.jar = jar;
            this.section = section;
            this.line = line;
            this.raw = raw;
        }
    }

    private static final class Entry {
        int line;
        long sod = -1L;
        LocalDate date;
        long time;
        String thread = "";
        String level = "";
        String logger = "";
        String message = "";
        final List<String> exc = new ArrayList<>();
        final List<Integer> excNo = new ArrayList<>();
        final List<Frame> frames = new ArrayList<>();
        int section;
        int segment;
        Rule rule;
        String headline = "";
        String fingerprint = "";
        boolean noise;
        Map<String, Candidate> candidates = new LinkedHashMap<>();
        Candidate chosen;
        Candidate runnerUp;

        String text() {
            StringBuilder out = new StringBuilder(message);
            for (String line : exc) {
                if (out.length() > 8000) break;
                out.append('\n').append(line);
            }
            return out.toString();
        }

        boolean errorLevel() { return level.isEmpty() || "ERROR".equals(level) || "FATAL".equals(level); }
    }

    private static List<Entry> parse(List<String> lines, int[] starts, Map<Integer, Set<String>> loaded) {
        List<Entry> out = new ArrayList<>();
        Entry current = null;
        int segment = 0;
        int markersSeen = 0;
        boolean pluginList = false;
        for (int i = 0; i < lines.size(); i++) {
            String line = lines.get(i) == null ? "" : lines.get(i).replace("\r", "");
            if (line.length() > MAX_LINE) line = line.substring(0, MAX_LINE);
            for (int kind = 0; kind < START_MARKERS.size(); kind++) {
                if (!START_MARKERS.get(kind).matcher(line).find()) continue;
                int bit = 1 << kind;
                // the first bootstrap line always opens a boot; another marker of an already seen kind opens the next one
                if (kind == 0 || (markersSeen & bit) != 0 || segment == 0) {
                    segment++;
                    starts[0]++;
                    markersSeen = 0;
                }
                markersSeen |= bit;
                break;
            }
            Entry header = parseHeader(line, i + 1);
            if (header != null) {
                header.segment = segment;
                out.add(header);
                current = header;
                pluginList = PLUGIN_LIST_HEADER.matcher(header.message).find();
                Matcher loading = PLUGIN_LOADING.matcher(header.message);
                if (loading.find()) {
                    Set<String> names = loaded.computeIfAbsent(segment, key -> new LinkedHashSet<>());
                    names.add(loading.group(1).trim().toLowerCase(Locale.ROOT));
                    names.add(loading.group(2).trim().toLowerCase(Locale.ROOT));
                }
                continue;
            }
            if (pluginList) {
                Matcher item = PLUGIN_LIST_ITEM.matcher(line);
                if (item.matches()) {
                    loaded.computeIfAbsent(segment, key -> new LinkedHashSet<>()).add(item.group(1).trim().toLowerCase(Locale.ROOT));
                } else if (!line.isBlank()) {
                    pluginList = false;
                }
            }
            if (current == null || line.isBlank()) continue;
            Matcher frame = FRAME.matcher(line);
            if (frame.find()) {
                if (current.frames.size() < MAX_FRAMES) current.frames.add(parseFrame(line, frame.group(1), current.section, i + 1));
                continue;
            }
            if (line.trim().startsWith("Caused by:")) current.section++;
            if (line.trim().startsWith("...") || line.trim().startsWith("Suppressed:")) continue;
            if (current.exc.size() < MAX_EXC_LINES) {
                current.exc.add(line.trim());
                current.excNo.add(i + 1);
            }
        }
        return out;
    }

    private static Frame parseFrame(String line, String body, int section, int lineNo) {
        int paren = body.indexOf('(');
        String call = paren > 0 ? body.substring(0, paren) : body;
        int slash = call.lastIndexOf('/');
        if (slash >= 0) call = call.substring(slash + 1);
        call = call.trim();
        int dot = call.lastIndexOf('.');
        String cls = dot > 0 ? call.substring(0, dot) : call;
        Matcher jar = JAR_HINT.matcher(body);
        return new Frame(cls, jar.find() ? jar.group(1) : "", section, lineNo, line.trim());
    }

    private static Entry parseHeader(String line, int number) {
        Entry entry = new Entry();
        entry.line = number;
        int position = 0;
        boolean header = false;
        Matcher ts = TS.matcher(line);
        if (ts.find()) {
            header = true;
            entry.sod = Integer.parseInt(ts.group(4)) * 3600L + Integer.parseInt(ts.group(5)) * 60L + Integer.parseInt(ts.group(6));
            if (ts.group(1) != null) {
                Integer month = MONTHS.get(ts.group(2).toLowerCase(Locale.ROOT));
                if (month != null) {
                    try {
                        entry.date = LocalDate.of(Integer.parseInt(ts.group(3)), month, Integer.parseInt(ts.group(1)));
                    } catch (Exception ignored) {
                        entry.date = null;
                    }
                }
            }
            if (ts.group(7) != null) entry.level = normalizeLevel(ts.group(7));
            position = ts.end();
        }
        String rest = line.substring(position);
        Matcher threadLevel = THREAD_LEVEL.matcher(rest);
        if (threadLevel.find()) {
            header = true;
            entry.thread = threadLevel.group(1);
            entry.level = normalizeLevel(threadLevel.group(2));
            rest = rest.substring(threadLevel.end());
            Matcher logger = LOGGER.matcher(rest);
            if (logger.find()) {
                entry.logger = logger.group(1);
                rest = rest.substring(logger.end());
            } else {
                Matcher paren = PAREN_LOGGER.matcher(rest);
                if (paren.find()) {
                    entry.logger = paren.group(1);
                    rest = rest.substring(paren.end());
                }
            }
        }
        if (!header) return null;
        if (rest.startsWith(":")) rest = rest.substring(1);
        entry.message = rest.strip();
        return entry;
    }

    private static String normalizeLevel(String level) {
        return switch (level.toUpperCase(Locale.ROOT)) {
            case "WARNING" -> "WARN";
            case "SEVERE" -> "ERROR";
            default -> level.toUpperCase(Locale.ROOT);
        };
    }

    private static void resolveTimes(List<Entry> entries, long now, ZoneId zone, long fallback) {
        LocalDate day = LocalDate.ofInstant(Instant.ofEpochMilli(now), zone);
        long previous = -1L;
        boolean first = true;
        for (int i = entries.size() - 1; i >= 0; i--) {
            Entry entry = entries.get(i);
            if (entry.sod < 0L) continue;
            if (entry.date != null) {
                day = entry.date;
            } else if (first) {
                if (toMillis(day, entry.sod, zone) > now + 600_000L) day = day.minusDays(1);
            } else if (entry.sod > previous + 3600L) {
                day = day.minusDays(1);
            }
            entry.time = toMillis(day, entry.sod, zone);
            previous = entry.sod;
            first = false;
        }
        long lastKnown = 0L;
        for (Entry entry : entries) {
            if (entry.sod >= 0L) lastKnown = entry.time;
            else if (lastKnown > 0L) entry.time = lastKnown;
        }
        long nextKnown = 0L;
        for (int i = entries.size() - 1; i >= 0; i--) {
            Entry entry = entries.get(i);
            if (entry.time > 0L) nextKnown = entry.time;
            else entry.time = nextKnown > 0L ? nextKnown : fallback;
        }
    }

    private static long toMillis(LocalDate day, long secondOfDay, ZoneId zone) {
        return LocalDateTime.of(day, LocalTime.ofSecondOfDay(Math.min(86_399L, secondOfDay))).atZone(zone).toInstant().toEpochMilli();
    }

    // Classification

    private static Rule classify(Entry entry) {
        String text = entry.text();
        boolean warnOrWorse = entry.level.isEmpty() || "WARN".equals(entry.level) || "ERROR".equals(entry.level)
                || "FATAL".equals(entry.level);
        Rule best = null;
        for (Rule rule : RULES) {
            if (!warnOrWorse && !rule.anyLevel) continue;
            if (rule.pattern.matcher(text).find()) {
                best = rule;
                break;
            }
        }
        boolean noisy = false;
        for (Pattern pattern : NOISE) {
            if (pattern.matcher(entry.message).find() || (!entry.exc.isEmpty() && pattern.matcher(text).find())) {
                noisy = true;
                break;
            }
        }
        if (noisy && (best == null || best.priority <= 55)) {
            entry.noise = true;
            return null;
        }
        return best;
    }

    private static String headline(Entry entry) {
        String first = entry.message.lines().findFirst().orElse("");
        if (first.length() > 200) first = first.substring(0, 200);
        if (!entry.exc.isEmpty()) {
            String exception = entry.exc.get(0);
            first += " | " + (exception.length() > 160 ? exception.substring(0, 160) : exception);
        }
        return first;
    }

    // Culprit attribution

    private static final int RANK_EXPLICIT_JAR = 6;
    private static final int RANK_EXPLICIT_NAME = 5;
    private static final int RANK_ELIMINATION = 4;
    private static final int RANK_FRAME_TOP = 4;
    private static final int RANK_MENTION = 3;
    private static final int RANK_TAG = 2;
    private static final int RANK_FRAME_DEEP = 1;

    private static final class Candidate {
        final String key;
        final String kind;
        final ArtifactInfo artifact;
        final String name;
        final Map<String, Integer> flags = new LinkedHashMap<>();
        final List<Integer> lines = new ArrayList<>();

        Candidate(String key, String kind, ArtifactInfo artifact, String name) {
            this.key = key;
            this.kind = kind;
            this.artifact = artifact;
            this.name = name;
        }

        void flag(String flag, int rank, int line) {
            flags.merge(flag, rank, Math::max);
            if (line > 0 && !lines.contains(line) && lines.size() < 6) lines.add(line);
        }

        int rank() { return flags.values().stream().mapToInt(Integer::intValue).max().orElse(0); }
        boolean has(String flag) { return flags.containsKey(flag); }
    }

    private static final class Index {
        final List<ArtifactInfo> artifacts;
        final Map<String, ArtifactInfo> byFile = new HashMap<>();
        final Map<String, ArtifactInfo> byName = new HashMap<>();
        final Map<ArtifactInfo, Pattern> mention = new HashMap<>();
        final List<Object[]> packages = new ArrayList<>();
        /** Plugin names the server reported as loaded, per boot segment (lower case). */
        final Map<Integer, Set<String>> loaded = new HashMap<>();
        /** Number of the newest boot segment in the log window (the running server). */
        int lastSegment;

        Index(List<ArtifactInfo> artifacts) {
            this.artifacts = artifacts;
            for (ArtifactInfo artifact : artifacts) {
                byFile.put(artifact.fileName().toLowerCase(Locale.ROOT), artifact);
                List<String> names = new ArrayList<>(List.of(artifact.stem(), artifact.id()));
                names.addAll(artifact.aliases());
                for (String name : names) {
                    if (name != null && !name.isBlank()) byName.putIfAbsent(name.trim().toLowerCase(Locale.ROOT), artifact);
                }
                for (String name : List.of(artifact.stem(), artifact.id())) {
                    if (name != null && name.trim().length() >= 4) {
                        mention.putIfAbsent(artifact, Pattern.compile("(?<![A-Za-z0-9_])" + Pattern.quote(name.trim())
                                + "(?![A-Za-z0-9_])", Pattern.CASE_INSENSITIVE));
                    }
                }
                for (String pkg : artifact.mainPackages()) packages.add(new Object[] {pkg + ".", artifact, Boolean.TRUE});
                for (String pkg : artifact.packages()) packages.add(new Object[] {pkg + ".", artifact, Boolean.FALSE});
            }
            packages.sort((a, b) -> Integer.compare(((String) b[0]).length(), ((String) a[0]).length()));
        }

        ArtifactInfo resolve(String name) {
            if (name == null) return null;
            String lower = name.trim().toLowerCase(Locale.ROOT);
            ArtifactInfo byJar = byFile.get(lower);
            if (byJar != null) return byJar;
            return byName.get(lower.replaceFirst("\\.jar$", ""));
        }

        /** Owner of a package: longest matching prefix wins, ties between artifacts are ambiguous (null). */
        ArtifactInfo ownerOf(String cls) {
            String dotted = cls + ".";
            ArtifactInfo found = null;
            int length = -1;
            boolean strong = false;
            for (Object[] row : packages) {
                String prefix = (String) row[0];
                if (!dotted.startsWith(prefix)) continue;
                if (found == null) {
                    found = (ArtifactInfo) row[1];
                    length = prefix.length();
                    strong = (Boolean) row[2];
                    continue;
                }
                if (prefix.length() < length) break;
                if (row[1] != found && prefix.length() == length && (Boolean) row[2] == strong) return null;
            }
            return found;
        }
    }

    private static boolean isPlatformClass(String cls) {
        for (String prefix : PLATFORM_PREFIXES) if (cls.startsWith(prefix)) return true;
        return false;
    }

    private static boolean isPanelClass(String cls) {
        for (String prefix : PANEL_PREFIXES) if (cls.startsWith(prefix)) return true;
        return false;
    }

    private static void attribute(Entry entry, Index index) {
        String text = entry.text();
        int headerLine = entry.line;
        // 1. explicit statements; a statement counts for the installed artifact it resolves to, else for its first name
        for (Pattern pattern : EXPLICIT) {
            Matcher matcher = pattern.matcher(text);
            while (matcher.find()) {
                String fallback = null;
                boolean resolved = false;
                for (int g = 1; g <= matcher.groupCount() && !resolved; g++) {
                    String value = matcher.group(g);
                    if (value == null || value.isBlank()) continue;
                    if (fallback == null) fallback = value.trim();
                    if (index.resolve(value) != null || isPanelName(value.trim().replaceFirst("(?i)\\.jar$", ""))) {
                        addNamedValue(entry, index, value.trim(), headerLine);
                        resolved = true;
                    }
                }
                if (!resolved && fallback != null) addNamedValue(entry, index, fallback, headerLine);
            }
        }
        // 2. plugin folder in a path ("plugins/Foo/config.yml") names the owner
        Matcher folder = FOLDER_NAME.matcher(text);
        while (folder.find()) {
            ArtifactInfo artifact = index.resolve(folder.group(1));
            boolean configPath = "CONFIG_INVALID".equals(entry.rule.id);
            if (artifact != null) {
                addArtifact(entry, artifact, configPath ? "EXPLICIT_NAME" : "MENTION",
                        configPath ? RANK_EXPLICIT_NAME : RANK_MENTION, headerLine);
            }
        }
        // 3. logger tag / message prefix
        String tag = entry.logger;
        Matcher prefix = MESSAGE_TAG.matcher(entry.message);
        if (prefix.find()) tag = tag.isEmpty() ? prefix.group(1) : tag;
        if (!tag.isEmpty()) {
            ArtifactInfo artifact = index.resolve(tag.replaceFirst("/.*$", ""));
            if (artifact == null) artifact = index.ownerOf(tag.replaceFirst("/.*$", ""));
            if (artifact != null) addArtifact(entry, artifact, "TAG", RANK_TAG, headerLine);
        }
        // 4. mentions of installed artifacts in the message and exception lines
        for (Map.Entry<ArtifactInfo, Pattern> row : index.mention.entrySet()) {
            if (row.getValue().matcher(text).find()) addArtifact(entry, row.getKey(), "MENTION", RANK_MENTION, headerLine);
        }
        // 5. stack frames: the first owned frame of the deepest cause section is the top frame
        attributeFrames(entry, index);
        // 6. a load failure that names nothing: the one installed jar the server did not load
        if (entry.rule.id.equals("PLUGIN_LOAD_FAILURE")) attributeByElimination(entry, index);

        Candidate best = null;
        Candidate second = null;
        for (Candidate candidate : entry.candidates.values()) {
            if (best == null || candidate.rank() > best.rank()) {
                second = best;
                best = candidate;
            } else if (second == null || candidate.rank() > second.rank()) {
                second = candidate;
            }
        }
        entry.chosen = best;
        entry.runnerUp = second;
    }

    /**
     * Paper prints "Error loading plugin: main is not defined" without the jar name. The server also lists the plugins it
     * did load; when exactly one installed plugin jar is missing from that list, it is the one that failed.
     */
    private static void attributeByElimination(Entry entry, Index index) {
        for (Candidate candidate : entry.candidates.values()) {
            if (candidate.rank() >= RANK_FRAME_TOP) return;
        }
        // Only the running server: the installed jars of today say nothing reliable about an older boot of the window
        if (entry.segment != index.lastSegment) return;
        Set<String> loaded = index.loaded.get(entry.segment);
        if (loaded == null || loaded.isEmpty()) return;
        boolean mentionsDescriptor = entry.text().toLowerCase(Locale.ROOT).contains("plugin.yml");
        ArtifactInfo missing = null;
        for (ArtifactInfo artifact : index.artifacts) {
            if (isProtectedArtifact(artifact)) continue;
            boolean pluginJar = "bukkit".equals(artifact.loader()) || ("unknown".equals(artifact.loader()) && mentionsDescriptor);
            if (!pluginJar || artifact.modifiedAt() > entry.time + 60_000L) continue;
            Set<String> names = new LinkedHashSet<>();
            names.add(artifact.id().toLowerCase(Locale.ROOT));
            names.add(artifact.stem().toLowerCase(Locale.ROOT));
            names.add(artifact.fileName().replaceFirst("(?i)\\.jar$", "").toLowerCase(Locale.ROOT));
            for (String alias : artifact.aliases()) names.add(alias.toLowerCase(Locale.ROOT));
            names.remove("");
            boolean accounted = false;
            for (String name : names) {
                if (loaded.contains(name)) {
                    accounted = true;
                    break;
                }
            }
            if (accounted) continue;
            if (missing != null) return; // two jars did not load: no reliable culprit
            missing = artifact;
        }
        if (missing != null) addArtifact(entry, missing, "ELIMINATION", RANK_ELIMINATION, entry.line);
    }

    private static void addNamedValue(Entry entry, Index index, String value, int line) {
        boolean jar = value.toLowerCase(Locale.ROOT).endsWith(".jar");
        addNamed(entry, index, value, jar ? "EXPLICIT_JAR" : "EXPLICIT_NAME", jar ? RANK_EXPLICIT_JAR : RANK_EXPLICIT_NAME, line);
    }

    private static void addNamed(Entry entry, Index index, String value, String flag, int rank, int line) {
        ArtifactInfo artifact = index.resolve(value);
        if (artifact != null) {
            addArtifact(entry, artifact, flag, rank, line);
            return;
        }
        String stem = value.replaceFirst("(?i)\\.jar$", "");
        if (isPanelName(stem)) {
            Candidate panel = entry.candidates.computeIfAbsent("panel", key -> new Candidate(key, "PANEL", null, "Dash"));
            panel.flag(flag, rank, line);
            return;
        }
        if (PLATFORM_NAME.matcher(stem.replace(' ', '-')).matches() || stem.length() < 2) return;
        String key = stem.replaceFirst("[-_ ](?:v)?\\d.*$", "").toLowerCase(Locale.ROOT);
        entry.candidates.computeIfAbsent(key, k -> new Candidate(k, "ARTIFACT", null, value.trim())).flag(flag, rank, line);
    }

    private static boolean isPanelName(String stem) {
        return PANEL_NAME.matcher(stem).matches() || PANEL_NAME.matcher(stem.replaceFirst("[-_ ](?:v)?\\d.*$", "")).matches();
    }

    private static void addArtifact(Entry entry, ArtifactInfo artifact, String flag, int rank, int line) {
        if (isProtectedArtifact(artifact)) {
            boolean panel = isPanelName(artifact.stem()) || isPanelName(artifact.id()) || isPanelName(artifact.fileName());
            if (!panel) return;
            entry.candidates.computeIfAbsent("panel", key -> new Candidate(key, "PANEL", null, "Dash")).flag(flag, rank, line);
            return;
        }
        String name = artifact.id().isBlank() ? artifact.stem() : artifact.id();
        entry.candidates.computeIfAbsent(name.toLowerCase(Locale.ROOT), k -> new Candidate(k, "ARTIFACT", artifact, name))
                .flag(flag, rank, line);
    }

    private static final ArtifactInfo PANEL_MARK = new ArtifactInfo("<panel>", "", "", "", null, null, null, null, null, 0L);

    private static ArtifactInfo frameOwner(Frame frame, Index index) {
        if (!frame.jar.isEmpty()) {
            ArtifactInfo hinted = index.byFile.get(frame.jar.toLowerCase(Locale.ROOT));
            if (hinted != null) return hinted;
        }
        if (isPlatformClass(frame.cls)) return null;
        if (isPanelClass(frame.cls)) return PANEL_MARK;
        return index.ownerOf(frame.cls);
    }

    private static void addFrameCandidate(Entry entry, ArtifactInfo owner, String flag, int rank, int line) {
        if (owner == PANEL_MARK) {
            entry.candidates.computeIfAbsent("panel", key -> new Candidate(key, "PANEL", null, "Dash")).flag(flag, rank, line);
        } else {
            addArtifact(entry, owner, flag, rank, line);
        }
    }

    /** The first owned frame of the deepest cause section is the top frame; every other owned frame is deeper evidence. */
    private static void attributeFrames(Entry entry, Index index) {
        int deciding = -1;
        for (int section = entry.section; section >= 0 && deciding < 0; section--) {
            for (Frame frame : entry.frames) {
                if (frame.section == section && frameOwner(frame, index) != null) {
                    deciding = section;
                    break;
                }
            }
        }
        if (deciding < 0) return;
        int position = 0;
        boolean topDone = false;
        for (Frame frame : entry.frames) {
            ArtifactInfo owner = frameOwner(frame, index);
            if (frame.section == deciding) {
                position++;
                if (owner == null) continue;
                boolean top = !topDone && position <= 12;
                topDone = true;
                addFrameCandidate(entry, owner, top ? "FRAME_TOP" : "FRAME_DEEP", top ? RANK_FRAME_TOP : RANK_FRAME_DEEP, frame.line);
            } else if (owner != null) {
                addFrameCandidate(entry, owner, "FRAME_DEEP", RANK_FRAME_DEEP, frame.line);
            }
        }
    }

    /** Which candidate represents an entry for grouping: system rules use the system label unless evidence is strong. */
    private static Candidate pick(Entry entry) {
        Candidate chosen = entry.chosen;
        if (chosen == null) return null;
        Rule rule = entry.rule;
        if (rule.mode == Mode.SYSTEM) return null;
        if (rule.mode == Mode.BOTH && chosen.rank() < rule.minRank) return null;
        return chosen;
    }

    private static String groupCulpritKey(Entry entry) {
        Candidate chosen = pick(entry);
        if (chosen != null) return chosen.key;
        if (entry.rule.mode == Mode.ARTIFACT) return "unknown";
        return "system:" + entry.rule.systemLabel.toLowerCase(Locale.ROOT);
    }

    // Diagnosis construction

    private static Diagnosis buildDiagnosis(Rule rule, List<Entry> group, Index index, Hints hints) {
        Entry first = group.get(0);
        Candidate chosen = pick(first);
        String key = groupCulpritKey(first);
        final Candidate merged = chosen == null ? null : mergeCandidate(chosen, group);
        long firstSeen = group.stream().mapToLong(e -> e.time).min().orElse(0L);
        long lastSeen = group.stream().mapToLong(e -> e.time).max().orElse(0L);
        Culprit culprit = culpritOf(rule, merged, group);
        String fingerprint = rule.id + "|" + key;

        List<Factor> factors = new ArrayList<>();
        int bootsSeen = hints.bootsSeen(fingerprint);
        long segments = group.stream().map(e -> e.segment).distinct().count();
        boolean repeatedBoots = bootsSeen >= 2 || segments >= 2;
        boolean artifactModel = merged != null && "ARTIFACT".equals(merged.kind);
        boolean singleOccurrence = group.size() == 1;
        boolean warnOnly = group.stream().allMatch(e -> "WARN".equals(e.level));
        List<Candidate> competing = new ArrayList<>();
        boolean ambiguous = false;
        for (Entry entry : group) {
            if (entry.runnerUp != null && merged != null && entry.chosen != null && entry.chosen.key.equals(merged.key)
                    && !entry.runnerUp.key.equals(merged.key)) {
                if (!competing.contains(entry.runnerUp)) competing.add(entry.runnerUp);
                if (entry.runnerUp.rank() >= entry.chosen.rank() && entry.runnerUp.rank() >= RANK_MENTION) ambiguous = true;
            }
        }

        if (artifactModel) {
            artifactFactors(rule, merged, firstSeen, factors, repeatedBoots, singleOccurrence, warnOnly, ambiguous, group, index);
        } else {
            systemFactors(rule, group, factors, repeatedBoots, singleOccurrence, hints, warnOnly);
        }
        int sum = factors.stream().mapToInt(Factor::points).sum();
        int confidence = Math.max(0, Math.min(100, sum));
        confidence = Math.min(confidence, rule.maxConfidence);
        if (rule.mode == Mode.ARTIFACT && merged == null) confidence = Math.min(confidence, 40);
        if (merged != null && "PANEL".equals(merged.kind)) confidence = Math.min(confidence, 85);

        List<RecommendedAction> actions = plan(rule, culprit, group);
        List<EvidenceLine> evidence = evidence(group, merged);
        List<String> mind = changeMyMind(rule, culprit, merged, factors, repeatedBoots, ambiguous, competing, hints, artifactModel);
        List<Hypothesis> alternatives = alternatives(rule, confidence, competing);
        List<TimelineEvent> timeline = timeline(rule, culprit, merged, firstSeen, lastSeen, group);
        String missing = missingClass(group);
        boolean named = !culprit.name().isBlank() && ("ARTIFACT".equals(culprit.kind()) || "PANEL".equals(culprit.kind()));
        String title = rule.id.equals("MISSING_DEPENDENCY") && !named && !missing.isBlank()
                ? "Missing class " + missing : named ? fill(rule.title, rule, culprit) : rule.titleNoCulprit;
        String summary = rule.summary + (missing.isBlank() ? "" : " Missing: " + missing + ".");
        Set<String> incidentKeys = new LinkedHashSet<>();
        for (Entry entry : group) incidentKeys.add(entry.fingerprint);
        return new Diagnosis("d" + sha(fingerprint).substring(0, 12), fingerprint, rule.id, rule.category, rule.severity,
                title, summary, culprit, confidence, List.copyOf(factors), evidence, firstSeen, lastSeen, group.size(),
                actions, "OPEN", mind, alternatives, timeline, incidentKeys.size());
    }

    private static Candidate mergeCandidate(Candidate chosen, List<Entry> group) {
        Candidate merged = new Candidate(chosen.key, chosen.kind, chosen.artifact, chosen.name);
        for (Entry entry : group) {
            Candidate other = entry.candidates.get(chosen.key);
            if (other == null) continue;
            other.flags.forEach((flag, rank) -> merged.flags.merge(flag, rank, Math::max));
            for (int line : other.lines) if (!merged.lines.contains(line) && merged.lines.size() < 8) merged.lines.add(line);
        }
        return merged;
    }

    private static String fill(String template, Rule rule, Culprit culprit) {
        String name = culprit.name().isBlank() ? rule.systemLabel : culprit.name();
        return template.replace("{c}", name);
    }

    private static String missingClass(List<Entry> group) {
        for (Entry entry : group) {
            Matcher matcher = MISSING_CLASS.matcher(entry.text());
            if (matcher.find()) return matcher.group(1).replace('/', '.');
        }
        return "";
    }

    private static Culprit culpritOf(Rule rule, Candidate merged, List<Entry> group) {
        if (merged == null) {
            if (rule.mode == Mode.ARTIFACT) return Culprit.NONE;
            return new Culprit("SYSTEM", rule.systemLabel, "", "", "The log states the failure directly; no installed artifact is implicated.", false);
        }
        if ("PANEL".equals(merged.kind)) {
            return new Culprit("PANEL", "Dash", "", "", "Stack frames or log lines point at the panel itself; it is never acted upon.", false);
        }
        ArtifactInfo artifact = merged.artifact;
        String basis = basisOf(merged);
        if (artifact == null) {
            boolean jar = merged.name.toLowerCase(Locale.ROOT).endsWith(".jar");
            return new Culprit("ARTIFACT", merged.name.replaceFirst("(?i)\\.jar$", "").replaceFirst("[-_ ](?:v)?\\d.*$", ""),
                    jar ? merged.name : "", "",
                    basis + " It is not installed any more.", false);
        }
        return new Culprit("ARTIFACT", artifact.id().isBlank() ? artifact.stem() : artifact.id(), artifact.fileName(),
                artifact.folder(), basis, true);
    }

    private static String basisOf(Candidate candidate) {
        if (candidate.has("EXPLICIT_JAR")) return "The log names this exact jar as failing.";
        if (candidate.has("EXPLICIT_NAME")) return dash.web.Words.pick("The log states that this plugin or mod failed.", "The log states that this mod failed.");
        if (candidate.has("ELIMINATION")) {
            return "A plugin failed to load and this is the only installed plugin jar that the server did not load.";
        }
        if (candidate.has("FRAME_TOP")) return "The top stack frames are inside this artifact.";
        if (candidate.has("MENTION")) return "The log mentions this artifact next to the error.";
        if (candidate.has("TAG")) return "The error was logged under this artifact's logger.";
        return "Stack frames inside this artifact appear deeper in the trace.";
    }

    private static void artifactFactors(Rule rule, Candidate c, long firstSeen, List<Factor> factors, boolean repeatedBoots,
            boolean single, boolean warnOnly, boolean ambiguous, List<Entry> group, Index index) {
        boolean explicit = c.has("EXPLICIT_JAR") || c.has("EXPLICIT_NAME");
        boolean eliminated = !explicit && c.has("ELIMINATION");
        if (explicit) {
            factors.add(new Factor("DIRECT_STATEMENT", "The log directly names this artifact as the one that failed", 40));
        } else if (eliminated) {
            factors.add(new Factor("NOT_LOADED", "A plugin failed to load and this is the only installed plugin jar missing from the"
                    + " server's list of loaded plugins", 45));
        } else if (c.has("MENTION")) {
            factors.add(new Factor("NAME_MENTION", "A log line mentions this artifact next to the error", 20));
        } else if (c.has("TAG")) {
            factors.add(new Factor("LOGGER_TAG", "The error was logged under this artifact's name", 15));
        }
        if (c.has("EXPLICIT_JAR") && c.artifact != null) {
            factors.add(new Factor("EXACT_FILE", "The named jar file is installed under exactly that name", 15));
        } else if (c.has("EXPLICIT_NAME") && c.artifact != null) {
            factors.add(new Factor("EXACT_ID", "The stated name matches the installed artifact's id exactly", 10));
        }
        if (c.has("FRAME_TOP")) {
            factors.add(new Factor("STACK_TOP_FRAME", "Top stack frames are inside the artifact", 25));
        } else if (c.has("FRAME_DEEP")) {
            factors.add(new Factor("STACK_DEEP_FRAME", "Stack frames inside the artifact appear deeper in the trace", 12));
        }
        if (c.artifact != null && c.artifact.modifiedAt() > 0L && firstSeen > 0L
                && c.artifact.modifiedAt() <= firstSeen + 60_000L && firstSeen - c.artifact.modifiedAt() <= 86_400_000L) {
            long minutes = Math.max(0L, (firstSeen - c.artifact.modifiedAt()) / 60_000L);
            factors.add(new Factor("RECENT_CHANGE", "The artifact was changed " + minutes + " minute(s) before the first failure", 15));
        }
        if (repeatedBoots) factors.add(new Factor("REPEATED_BOOTS", "The same failure appeared across server restarts", 10));
        if (rule.specific) factors.add(new Factor("KNOWN_SIGNATURE", "Matches the known signature " + rule.id, 10));
        if (rule.deterministic && (explicit || eliminated)) {
            factors.add(new Factor("DETERMINISTIC", "This kind of failure recurs on every start", 10));
        }
        if (eliminated && group.stream().anyMatch(e -> !e.exc.isEmpty() || !e.frames.isEmpty())) {
            factors.add(new Factor("ERROR_DETAIL", "An exception backs the load failure message", 10));
        }
        if (c.artifact != null && (rule.id.equals("MISSING_DEPENDENCY") || rule.id.equals("PLUGIN_LOAD_FAILURE")
                || rule.id.equals("MOD_LOAD_FAILURE"))) {
            List<String> absent = missingDependencies(c.artifact, index);
            if (!absent.isEmpty()) {
                factors.add(new Factor("DEPENDENCY_GRAPH", "The artifact declares required dependencies that are not installed: "
                        + String.join(", ", absent), 10));
            }
        }
        if (group.size() >= 3) factors.add(new Factor("MANY_OCCURRENCES", "Seen " + group.size() + " times in the log window", 5));
        if (single && !(rule.deterministic && (explicit || eliminated))) {
            factors.add(new Factor("SINGLE_OCCURRENCE", "Only one occurrence so far", -10));
        }
        if (warnOnly) factors.add(new Factor("WARN_ONLY", "Only logged at WARN level, which is often harmless", -10));
        if (ambiguous) factors.add(new Factor("COMPETING_CULPRIT", "Another artifact is implicated with equal strength", -15));
    }

    private static List<String> missingDependencies(ArtifactInfo artifact, Index index) {
        List<String> absent = new ArrayList<>();
        for (String dependency : artifact.dependencies()) {
            String lower = dependency.toLowerCase(Locale.ROOT);
            if (Set.of("minecraft", "java", "neoforge", "forge", "fabricloader", "fabric").contains(lower)) continue;
            if (index.resolve(dependency) == null) absent.add(dependency);
        }
        return absent;
    }

    private static void systemFactors(Rule rule, List<Entry> group, List<Factor> factors, boolean repeatedBoots,
            boolean single, Hints hints, boolean warnOnly) {
        boolean errorLevel = group.stream().anyMatch(Entry::errorLevel);
        if (rule.specific) {
            factors.add(errorLevel
                    ? new Factor("DIRECT_STATEMENT", "The log states this failure explicitly", 40)
                    : new Factor("DIRECT_STATEMENT", "The log states this failure explicitly (as a warning)", 25));
            factors.add(new Factor("KNOWN_SIGNATURE", "Matches the known signature " + rule.id, 10));
        } else {
            factors.add(new Factor("INDIRECT_STATEMENT", "The log mentions this kind of problem", 20));
        }
        if (group.stream().anyMatch(e -> !e.frames.isEmpty() || !e.exc.isEmpty())) {
            factors.add(new Factor("ERROR_DETAIL", "An exception or stack trace backs the message", 10));
        }
        if (group.size() >= 3) factors.add(new Factor("MANY_OCCURRENCES", "Seen " + group.size() + " times in the log window", 10));
        if (repeatedBoots) factors.add(new Factor("REPEATED_BOOTS", "The same failure appeared across server restarts", 10));
        if (rule.id.equals("DISK_FULL") && hints.usableDiskBytes().isPresent()) {
            long free = hints.usableDiskBytes().getAsLong();
            if (free < LOW_DISK_BYTES) {
                factors.add(new Factor("PLATFORM_PROBE", "The volume has only " + (free / (1024L * 1024L)) + " MiB free", 25));
            } else {
                factors.add(new Factor("CONFLICTING_PROBE", "The volume currently reports " + (free / (1024L * 1024L))
                        + " MiB free, which does not look full", -15));
            }
        }
        if (single && !rule.id.equals("CRASH_REPORT")) factors.add(new Factor("SINGLE_OCCURRENCE", "Only one occurrence so far", -10));
        if (warnOnly && !rule.specific) factors.add(new Factor("WARN_ONLY", "Only logged at WARN level, which is often harmless", -10));
    }

    private static List<RecommendedAction> plan(Rule rule, Culprit culprit, List<Entry> group) {
        List<RecommendedAction> out = new ArrayList<>();
        boolean panel = "PANEL".equals(culprit.kind());
        if (panel) {
            out.add(new RecommendedAction(ActionType.NOTIFY, "", "The panel itself appears involved; no automatic action is taken on it."));
            return out;
        }
        switch (rule.id) {
            case "PLUGIN_LOAD_FAILURE", "MOD_LOAD_FAILURE", "MISSING_DEPENDENCY", "JAVA_INCOMPATIBLE", "MIXIN_FAILURE",
                    "CORRUPTION", "REPEATED_EXCEPTION", "CRASH_REPORT" -> {
                if (culprit.actionable()) {
                    out.add(new RecommendedAction(ActionType.QUARANTINE_ARTIFACT, culprit.file(),
                            "Move " + culprit.file() + " out of the load folder (Guided Safe Mode); undo restores it."));
                }
            }
            case "DISK_FULL" -> out.add(new RecommendedAction(ActionType.APPLY_RETENTION, "",
                    "Delete only expired logs, crash reports and old backups according to the retention preview."));
            case "CONFIG_INVALID" -> out.add(new RecommendedAction(ActionType.RESTORE_CONFIG_FROM_SNAPSHOT, "latest",
                    "Restore the configuration from the newest snapshot taken before the first error; needs approval."));
            case "WORLD_ERROR" -> out.add(new RecommendedAction(ActionType.CAPTURE_SNAPSHOT, "",
                    "Capture a State Time Machine snapshot before anything else touches the world."));
            default -> { }
        }
        if (rule.notify) {
            out.add(new RecommendedAction(ActionType.NOTIFY, "", "Tell the operators about this finding."));
        }
        return out;
    }

    private static List<EvidenceLine> evidence(List<Entry> group, Candidate merged) {
        Map<Integer, EvidenceLine> rows = new LinkedHashMap<>();
        List<Integer> picks = new ArrayList<>();
        picks.add(0);
        if (group.size() > 1) picks.add(1);
        if (group.size() > 2) picks.add(2);
        if (group.size() > 3) picks.add(group.size() - 1);
        for (int index : picks) {
            Entry entry = group.get(index);
            rows.putIfAbsent(entry.line, new EvidenceLine(entry.line, entry.time, trim(entry.message, 400)));
            if (index == 0) {
                for (int i = 0; i < Math.min(2, entry.exc.size()); i++) {
                    rows.putIfAbsent(entry.excNo.get(i), new EvidenceLine(entry.excNo.get(i), entry.time, trim(entry.exc.get(i), 400)));
                }
                if (merged != null) {
                    for (Frame frame : entry.frames) {
                        if (merged.lines.contains(frame.line) && rows.size() < 10) {
                            rows.putIfAbsent(frame.line, new EvidenceLine(frame.line, entry.time, trim(frame.raw, 400)));
                            break;
                        }
                    }
                }
            }
        }
        return List.copyOf(new ArrayList<>(rows.values()).subList(0, Math.min(10, rows.size())));
    }

    private static String trim(String text, int max) {
        return text.length() <= max ? text : text.substring(0, max);
    }

    private static List<String> changeMyMind(Rule rule, Culprit culprit, Candidate merged, List<Factor> factors,
            boolean repeatedBoots, boolean ambiguous, List<Candidate> competing, Hints hints, boolean artifactModel) {
        Set<String> have = new LinkedHashSet<>();
        for (Factor factor : factors) have.add(factor.code());
        List<String> out = new ArrayList<>();
        if (artifactModel && culprit.isArtifact()) {
            String name = culprit.name();
            if (!have.contains("DIRECT_STATEMENT")) out.add("A log line that names " + name + dash.web.Words.pick(" as the plugin or mod that failed would confirm it.", " as the mod that failed would confirm it."));
            if (!have.contains("STACK_TOP_FRAME")) out.add("A stack trace whose top frames are inside " + name + " would raise confidence.");
            if (!have.contains("RECENT_CHANGE")) out.add("If " + name + " had been installed or updated shortly before the first failure, confidence would rise; an old unchanged file points to another cause.");
            if (!repeatedBoots) out.add("The same error after another restart would confirm that it is reproducible.");
            if (ambiguous) out.add("Stronger evidence against " + competing.get(0).name + " would settle the competing explanation.");
            out.add("If the error persists after " + name + " is removed, this diagnosis was wrong.");
        } else if (merged == null && rule.mode == Mode.ARTIFACT) {
            out.add(dash.web.Words.pick("A log line or stack frame naming an installed plugin or mod would let the diagnosis blame it.", "A log line or stack frame naming an installed mod would let the diagnosis blame it."));
            out.add("A stack trace with frames inside an installed artifact would identify the culprit.");
        } else {
            if (rule.id.equals("DISK_FULL") && hints.usableDiskBytes().isEmpty()) out.add("A free-space reading below 2 GiB on the server volume would confirm it.");
            if (!repeatedBoots) out.add("The same failure after another restart would confirm that it is persistent.");
            if (!have.contains("ERROR_DETAIL")) out.add("An exception with a stack trace next to the message would add detail.");
            out.add("If the symptom disappears without any change, treat this as a one-off.");
        }
        return List.copyOf(out);
    }

    private static List<Hypothesis> alternatives(Rule rule, int confidence, List<Candidate> competing) {
        List<Hypothesis> out = new ArrayList<>();
        for (Candidate candidate : competing) {
            int score = Math.max(5, Math.min(60, candidate.rank() * 10));
            if ("PANEL".equals(candidate.kind)) {
                out.add(new Hypothesis("The panel itself is involved", score, "Frames or lines also point at Dash; it is never blamed automatically."));
            } else {
                out.add(new Hypothesis(candidate.name + " is the real culprit", score, basisOf(candidate)));
            }
        }
        int remaining = Math.max(5, Math.min(40, 100 - confidence));
        int share = remaining;
        for (String text : rule.alternatives) {
            out.add(new Hypothesis(text, Math.max(5, share / 2), "Not excluded by the evidence in the log."));
            share = Math.max(10, share / 2);
        }
        out.sort(Comparator.comparingInt(Hypothesis::confidence).reversed());
        return List.copyOf(out.subList(0, Math.min(5, out.size())));
    }

    private static List<TimelineEvent> timeline(Rule rule, Culprit culprit, Candidate merged, long firstSeen, long lastSeen,
            List<Entry> group) {
        List<TimelineEvent> out = new ArrayList<>();
        if (merged != null && merged.artifact != null && merged.artifact.modifiedAt() > 0L
                && merged.artifact.modifiedAt() <= firstSeen + 60_000L && firstSeen - merged.artifact.modifiedAt() <= 7L * 86_400_000L) {
            out.add(new TimelineEvent(merged.artifact.modifiedAt(), "artifact_changed", merged.artifact.fileName() + " was last modified"));
        }
        out.add(new TimelineEvent(firstSeen, "first_seen", "First occurrence: " + trim(group.get(0).message, 160)));
        Set<Integer> segments = new LinkedHashSet<>();
        for (Entry entry : group) {
            if (segments.add(entry.segment) && segments.size() > 1) {
                out.add(new TimelineEvent(entry.time, "after_restart", "Occurred again after a server start"));
            }
        }
        if (group.size() > 1) out.add(new TimelineEvent(lastSeen, "last_seen", "Latest occurrence (" + group.size() + " in total)"));
        out.sort(Comparator.comparingLong(TimelineEvent::time));
        return List.copyOf(out);
    }

    private static List<Incident> incidents(List<Entry> classified) {
        Map<String, List<Entry>> byFingerprint = new LinkedHashMap<>();
        for (Entry entry : classified) byFingerprint.computeIfAbsent(entry.fingerprint, key -> new ArrayList<>()).add(entry);
        List<Incident> out = new ArrayList<>();
        for (Map.Entry<String, List<Entry>> row : byFingerprint.entrySet()) {
            List<Entry> list = row.getValue();
            Entry first = list.get(0);
            Entry last = list.get(list.size() - 1);
            List<String> stack = first.frames.stream().limit(6).map(f -> f.raw).toList();
            out.add(new Incident(row.getKey(), first.rule.id, first.rule.category, trim(first.message, 300), list.size(),
                    list.stream().mapToLong(e -> e.time).min().orElse(0L), list.stream().mapToLong(e -> e.time).max().orElse(0L),
                    first.line, last.line, first.thread, first.level, stack));
        }
        return out;
    }

    /** Stable id of a finding: {@code d} plus 12 hex digits of the fingerprint's SHA-256 (also used for custom rule findings). */
    public static String diagnosisId(String fingerprint) {
        return "d" + sha(fingerprint == null ? "" : fingerprint).substring(0, 12);
    }

    private static String sha(String value) {
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            byte[] bytes = digest.digest(value.getBytes(StandardCharsets.UTF_8));
            StringBuilder out = new StringBuilder();
            for (byte b : bytes) out.append(String.format("%02x", b));
            return out.toString();
        } catch (Exception ex) {
            return Integer.toHexString(value.hashCode()) + "000000000000";
        }
    }
}
