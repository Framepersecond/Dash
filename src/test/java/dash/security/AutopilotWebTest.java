package dash.security;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import dash.DiscordWebhookManager;
import dash.FeatureFlags;
import dash.data.AutopilotEngine;
import dash.data.AutopilotModels.ActionOutcome;
import dash.data.AutopilotModels.AutopilotEvent;
import dash.data.AutopilotModels.EventKind;
import dash.data.AutopilotModels.JournalEntry;
import dash.data.AutopilotModels.Mode;
import dash.data.AutopilotModels.Notifier;
import dash.data.AutopilotModels.RuntimeInfo;
import dash.data.AutopilotNotifications;
import dash.data.IntelligenceManager;
import dash.web.AutopilotApi;
import dash.web.AutopilotUi;
import dash.web.HtmlTemplate;

import java.lang.reflect.Method;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.FileTime;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

/**
 * Contract of the Autopilot web layer that can be checked without a running server: which actions exist and who may
 * run them, validation of the settings, the JSON that leaves the server (and what must never be in it), the
 * notification delivery policy and the markup of the dashboard card and Intelligence hero.
 */
public final class AutopilotWebTest {
    private AutopilotWebTest() {
    }

    private static final long MINUTE = 60_000L;

    public static void main(String[] args) throws Exception {
        run();
    }

    public static void run() throws Exception {
        testActionMapping();
        testAccessMainAdminVersusOthers();
        testConfigValidation();
        testRightsForRiskyApprovals();
        testRedaction();
        testJsonOutputWithoutSecrets();
        testBridgeView();
        testNotificationPolicy();
        testDiscordEventAndMentions();
        testMarkup();
        System.out.println("AutopilotWebTest: all checks passed");
    }

    // Action to permission mapping, feature and beta logic

    private static void testActionMapping() {
        for (String action : List.of("intel_autopilot_mode", "intel_autopilot_config", "intel_autopilot_approve",
                "intel_autopilot_reject", "intel_autopilot_undo", "intel_autopilot_run_now")) {
            check(AutopilotApi.isAutopilotAction(action), action + " must be an Autopilot action");
            check("dash.web.intelligence.write".equals(AutopilotApi.requiredPermission(action)),
                    action + " must need dash.web.intelligence.write");
            check("intelligence".equals(FeatureFlags.featureForAction(action)),
                    action + " must follow the Intelligence feature switch (beta)");
        }
        check(AutopilotApi.ACTIONS.size() == 11, "the six original Autopilot actions plus the rule and snooze actions of Wave 4 exist");
        check(!AutopilotApi.isAutopilotAction("intel_autopilot_disable_guardrails")
                        && !AutopilotApi.isAutopilotAction("intel_guardrail_save")
                        && !AutopilotApi.isAutopilotAction(null) && !AutopilotApi.isAutopilotAction("restart"),
                "unknown or foreign actions are not Autopilot actions");
        check(AutopilotApi.requiredPermission("intel_guardrail_save") == null,
                "the Autopilot table never answers for other actions");
        check("intelligence".equals(FeatureFlags.featureForPath("/api/autopilot")),
                "the endpoint must be disabled together with the Intelligence feature");
        check(AutopilotApi.mainAdminOnly("intel_autopilot_mode") && AutopilotApi.mainAdminOnly("intel_autopilot_config")
                        && !AutopilotApi.mainAdminOnly("intel_autopilot_approve")
                        && !AutopilotApi.mainAdminOnly("intel_autopilot_undo")
                        && !AutopilotApi.mainAdminOnly("intel_autopilot_run_now"),
                "only mode and settings are reserved for the main admin");
        check(!AutopilotApi.ACTIONS.contains("intel_guardrail_save") && !AutopilotApi.ACTIONS.contains("intel_approval_decide"),
                "the Autopilot has no action that edits guardrails or approvals");
    }

    private static void testAccessMainAdminVersusOthers() {
        Map<String, String> auto = Map.of("mode", "AUTO");
        Map<String, String> off = Map.of("mode", "off");
        check(AutopilotApi.accessProblem("intel_autopilot_mode", auto, true) == null, "the main admin may switch to Auto");
        check(AutopilotApi.accessProblem("intel_autopilot_mode", auto, false) != null, "other users must not switch to Auto");
        check(AutopilotApi.accessProblem("intel_autopilot_mode", Map.of("mode", " auto "), false) != null,
                "padding or casing must not bypass the Auto check");
        check(AutopilotApi.accessProblem("intel_autopilot_mode", Map.of("mode", "SUGGEST"), false) != null
                        && AutopilotApi.accessProblem("intel_autopilot_mode", off, false) != null,
                "every mode change is reserved for the main admin");
        check(AutopilotApi.accessProblem("intel_autopilot_config", Map.of("min_confidence", "70"), false) != null
                        && AutopilotApi.accessProblem("intel_autopilot_config", Map.of("min_confidence", "70"), true) == null,
                "settings are reserved for the main admin");
        for (String action : List.of("intel_autopilot_approve", "intel_autopilot_reject", "intel_autopilot_undo",
                "intel_autopilot_run_now")) {
            check(AutopilotApi.accessProblem(action, Map.of(), false) == null,
                    action + " is open to anyone with the intelligence write right");
        }
        check(AutopilotApi.accessProblem("intel_autopilot_nothing", Map.of(), true) != null, "unknown actions are refused");
        check(AutopilotApi.isKillSwitch("intel_autopilot_mode", off) && AutopilotApi.isKillSwitch("intel_autopilot_mode", Map.of("mode", "OFF"))
                        && !AutopilotApi.isKillSwitch("intel_autopilot_mode", auto)
                        && !AutopilotApi.isKillSwitch("intel_autopilot_config", off),
                "only the switch to OFF is exempt from guardrails");
        check(AutopilotApi.parseMode("approve") == Mode.APPROVE && AutopilotApi.parseMode(" AUTO ") == Mode.AUTO
                        && AutopilotApi.parseMode("turbo") == null && AutopilotApi.parseMode("") == null
                        && AutopilotApi.parseMode(null) == null,
                "mode parsing accepts exactly the four modes");
    }

    // Input validation

    private static void testConfigValidation() {
        AutopilotApi.ConfigChange good = AutopilotApi.parseConfig(Map.of("min_confidence", "95", "max_actions", "5",
                "cooldown_minutes", "30", "allow_restart", "true", "quiet_hours", "02:00-05:30"));
        check(good.ok() && good.values().size() == 5
                        && Integer.valueOf(95).equals(good.values().get("autopilot.min-confidence"))
                        && Integer.valueOf(5).equals(good.values().get("autopilot.max-actions-per-day"))
                        && Integer.valueOf(30).equals(good.values().get("autopilot.cooldown-minutes"))
                        && Boolean.TRUE.equals(good.values().get("autopilot.allow-restart"))
                        && "02:00-05:30".equals(good.values().get("autopilot.quiet-hours")),
                "valid settings map onto the autopilot.* keys with the right types");

        for (String bad : List.of("49", "101", "0", "-5", "abc", "", " ", "90.5", "1e2", "+90", "9999999", "90; DROP", "٩٠")) {
            check(!AutopilotApi.parseConfig(Map.of("min_confidence", bad)).ok(), "confidence '" + bad + "' must be rejected");
        }
        for (String ok : List.of("50", "75", "100", " 90 ")) {
            check(AutopilotApi.parseConfig(Map.of("min_confidence", ok)).ok(), "confidence '" + ok + "' must be accepted");
        }
        for (String bad : List.of("0", "21", "-1", "three", "", "100")) {
            check(!AutopilotApi.parseConfig(Map.of("max_actions", bad)).ok(), "daily limit '" + bad + "' must be rejected");
        }
        check(AutopilotApi.parseConfig(Map.of("max_actions", "1")).ok() && AutopilotApi.parseConfig(Map.of("max_actions", "20")).ok(),
                "daily limit 1 and 20 are the inclusive bounds");
        for (String bad : List.of("0", "1441", "-15", "1h", "")) {
            check(!AutopilotApi.parseConfig(Map.of("cooldown_minutes", bad)).ok(), "cooldown '" + bad + "' must be rejected");
        }
        check(AutopilotApi.parseConfig(Map.of("cooldown_minutes", "1")).ok() && AutopilotApi.parseConfig(Map.of("cooldown_minutes", "1440")).ok(),
                "cooldown 1 and 1440 are the inclusive bounds");
        check(!AutopilotApi.parseConfig(Map.of("allow_restart", "yes")).ok() && !AutopilotApi.parseConfig(Map.of("allow_restart", "1")).ok()
                        && AutopilotApi.parseConfig(Map.of("allow_restart", "FALSE")).ok(),
                "allow restart is strictly true or false");
        for (String bad : List.of("25-30", "noon", "2-", "1-2-3", "00:61-02:00", "123456789012345678901")) {
            check(!AutopilotApi.parseConfig(Map.of("quiet_hours", bad)).ok(), "restart window '" + bad + "' must be rejected");
        }
        for (String ok : List.of("2-5", "23-6", "02:00-05:30", "")) {
            check(AutopilotApi.parseConfig(Map.of("quiet_hours", ok)).ok(), "restart window '" + ok + "' must be accepted");
        }

        // nothing is applied when any value is invalid, and an empty request is refused
        Map<String, String> mixed = new HashMap<>();
        mixed.put("min_confidence", "80");
        mixed.put("cooldown_minutes", "0");
        AutopilotApi.ConfigChange none = AutopilotApi.parseConfig(mixed);
        check(!none.ok() && none.values().isEmpty() && none.error().contains("cooldown"),
                "one invalid value rejects the whole change and names the field");
        check(!AutopilotApi.parseConfig(Map.of()).ok() && !AutopilotApi.parseConfig(null).ok()
                        && !AutopilotApi.parseConfig(Map.of("mode", "AUTO")).ok(),
                "a request without settings is refused, and the mode cannot be smuggled in through the settings action");
        check(!AutopilotApi.parseConfig(Map.of("guardrail", "off", "autopilot.mode", "AUTO", "min_confidence", "90")).values()
                        .containsKey("autopilot.mode"),
                "unknown fields never reach the configuration");
        for (String key : AutopilotApi.parseConfig(Map.of("min_confidence", "90", "max_actions", "3", "cooldown_minutes", "15",
                "allow_restart", "false", "quiet_hours", "")).values().keySet()) {
            check(key.startsWith("autopilot.") && !key.equals("autopilot.mode"), "settings only write autopilot.* keys other than the mode");
        }
    }

    private static void testRightsForRiskyApprovals() {
        JournalEntry restart = entry("e1", "RESTART_SERVER", "", "");
        JournalEntry config = entry("e2", "RESTORE_CONFIG_FROM_SNAPSHOT", "", "snapshot:abc");
        JournalEntry retention = entry("e3", "APPLY_RETENTION", "", "");
        JournalEntry quarantine = entry("e4", "QUARANTINE_ARTIFACT", "Broken.jar", "quarantine:q1");
        JournalEntry restore = entry("e5", "QUARANTINE_ARTIFACT", "Broken.jar", "snapshot:s1");
        check(AutopilotApi.rightsProblem("intel_autopilot_approve", quarantine, false, false, false, false) == null,
                "approving a quarantine needs only the intelligence write right (spec)");
        check(AutopilotApi.rightsProblem("intel_autopilot_undo", quarantine, false, false, false, false) == null,
                "anyone with intelligence write can undo a quarantine (spec)");
        check(AutopilotApi.rightsProblem("intel_autopilot_approve", restart, true, true, false, true) != null
                        && AutopilotApi.rightsProblem("intel_autopilot_approve", restart, false, false, true, false) == null,
                "approving a restart needs the server control right");
        check(AutopilotApi.rightsProblem("intel_autopilot_approve", config, false, true, false, true) != null
                        && AutopilotApi.rightsProblem("intel_autopilot_approve", config, true, false, false, true) != null,
                "restoring a configuration snapshot needs file write and plugin manage");
        check(AutopilotApi.REASON_REQUIRED.equals(AutopilotApi.rightsProblem("intel_autopilot_approve", config, true, true, false, false))
                        && AutopilotApi.rightsProblem("intel_autopilot_approve", config, true, true, false, true) == null,
                "restoring a snapshot needs a reason, like the existing restore action");
        check(AutopilotApi.REASON_REQUIRED.equals(AutopilotApi.rightsProblem("intel_autopilot_approve", retention, false, false, false, false))
                        && AutopilotApi.rightsProblem("intel_autopilot_approve", retention, false, false, false, true) == null,
                "retention cleanup needs a reason");
        check(AutopilotApi.rightsProblem("intel_autopilot_undo", restore, false, true, false, true) != null
                        && AutopilotApi.REASON_REQUIRED.equals(AutopilotApi.rightsProblem("intel_autopilot_undo", restore, true, true, false, false))
                        && AutopilotApi.rightsProblem("intel_autopilot_undo", restore, true, true, false, true) == null,
                "undoing through a snapshot is a restore: rights and reason");
        check(AutopilotApi.rightsProblem("intel_autopilot_reject", config, false, false, false, false) == null
                        && AutopilotApi.rightsProblem("intel_autopilot_approve", null, false, false, false, false) == null,
                "rejecting never needs extra rights; a missing entry is the engine's message");
    }

    private static JournalEntry entry(String id, String action, String target, String undoToken) {
        return new JournalEntry(id, 1L, 1L, "d1", "fp", "culprit", "title", action, target, "APPROVE", "autopilot", 90,
                "QUEUED", "detail", undoToken, "", "boot", 0L, 0L, "", 0L, "", "", "");
    }

    // Nothing secret leaves the server

    private static void testRedaction() {
        List<String> secrets = List.of("s3cr3t-bridge-value", "tin");
        String raw = "login failed password=hunter2 token: abcDEF123456 api_key=\"quoted secret\" Authorization: Bearer abcdefghijklmnop"
                + " bridge s3cr3t-bridge-value https://user:pw@example.org/x https://discord.com/api/webhooks/123456789/AbCdEfGhIjKl"
                + " hash 0123456789abcdef0123456789abcdef0123456789abcdef end";
        String out = AutopilotApi.redact(raw, secrets);
        for (String leaked : List.of("hunter2", "abcDEF123456", "quoted secret", "abcdefghijklmnop", "s3cr3t-bridge-value", "pw@",
                "AbCdEfGhIjKl", "0123456789abcdef0123456789abcdef0123456789abcdef")) {
            check(!out.contains(leaked), "'" + leaked + "' must be redacted: " + out);
        }
        check(out.contains("login failed") && out.contains("example.org"), "ordinary text survives redaction: " + out);
        String plain = "Could not load 'plugins/BrokenPlugin.jar' in folder 'plugins' (uuid 123e4567-e89b-12d3-a456-426614174000)";
        check(plain.equals(AutopilotApi.redact(plain, secrets)), "plugin names, paths and UUIDs are not mistaken for secrets");
        check(AutopilotApi.redact(null, secrets).isEmpty() && AutopilotApi.redact("", null).isEmpty(), "null and empty are safe");
        check(AutopilotApi.redact("a tin word", List.of("tin")).contains("tin"), "values under four characters are not treated as secrets");
    }

    private static final DateTimeFormatter STAMP = DateTimeFormatter.ofPattern("HH:mm:ss");

    private static String stamp(long millis, long secondsAgo) {
        return STAMP.format(Instant.ofEpochMilli(millis - secondsAgo * 1000L).atZone(ZoneId.systemDefault()));
    }

    private static final class Rig implements AutoCloseable {
        final Path root = Files.createTempDirectory("dash-autopilot-web");
        final long now = java.time.LocalDate.now().atTime(12, 30).atZone(ZoneId.systemDefault()).toInstant().toEpochMilli();
        final Map<String, String> config = new HashMap<>();
        final RuntimeInfo runtime = new RuntimeInfo() {
            @Override public String bootId() { return "boot-web"; }
            @Override public long bootStartedAt() { return now - 3 * MINUTE; }
        };
        final List<AutopilotEvent> events = new ArrayList<>();
        final IntelligenceManager manager;
        final AutopilotEngine engine;

        Rig(String mode) throws Exception {
            Files.createDirectories(root.resolve(".intelligence"));
            Files.createDirectories(root.resolve("logs"));
            Files.createDirectories(root.resolve("plugins"));
            Files.writeString(root.resolve("server.properties"), "motd=Web\nserver-port=25565\n", StandardCharsets.UTF_8);
            config.put("autopilot.mode", mode);
            manager = new IntelligenceManager(root.resolve(".intelligence"), root, "TestDash");
            Notifier notifier = events::add;
            engine = manager.createAutopilotEngine((key, fallback) -> config.getOrDefault(key, fallback), runtime, notifier,
                    actor -> ActionOutcome.ok("restart scheduled"), Clock.fixed(Instant.ofEpochMilli(now), ZoneId.systemDefault()));
            Path jar = root.resolve("plugins/BrokenPlugin.jar");
            try (ZipOutputStream zip = new ZipOutputStream(Files.newOutputStream(jar))) {
                zip.putNextEntry(new ZipEntry("plugin.yml"));
                zip.write("name: BrokenPlugin\nversion: 1.0\n".getBytes(StandardCharsets.UTF_8));
                zip.closeEntry();
                zip.putNextEntry(new ZipEntry("broken/Main.class"));
                zip.write("fixture".getBytes(StandardCharsets.UTF_8));
                zip.closeEntry();
            }
            Files.setLastModifiedTime(jar, FileTime.fromMillis(now - 5 * MINUTE));
            Files.write(root.resolve("logs/latest.log"), List.of(
                    "[" + stamp(now, 70) + " INFO]: Starting minecraft server version 1.21.4",
                    "[" + stamp(now, 60) + " ERROR]: Could not load 'plugins/BrokenPlugin.jar' in folder 'plugins' password=hunter2 s3cr3t-bridge-value",
                    "org.bukkit.plugin.InvalidPluginException: org.bukkit.plugin.InvalidDescriptionException: Invalid plugin.yml",
                    "\tat org.bukkit.plugin.java.JavaPluginLoader.loadPlugin(JavaPluginLoader.java:157) ~[paper-api-1.21.4.jar:?]",
                    "Caused by: org.bukkit.plugin.InvalidDescriptionException: Invalid plugin.yml",
                    "\tat org.bukkit.plugin.PluginDescriptionFile.<init>(PluginDescriptionFile.java:240) ~[paper-api-1.21.4.jar:?]",
                    "[" + stamp(now, 59) + " INFO]: Done (12.5s)! For help, type \"help\""), StandardCharsets.UTF_8);
        }

        @Override public void close() throws Exception {
            engine.close();
            try (var paths = Files.walk(root)) {
                for (Path path : paths.sorted(java.util.Comparator.reverseOrder()).toList()) Files.deleteIfExists(path);
            }
        }
    }

    private static void testJsonOutputWithoutSecrets() throws Exception {
        List<String> secrets = List.of("s3cr3t-bridge-value");
        try (Rig rig = new Rig("APPROVE")) {
            check(rig.engine.diagnose().diagnoses().stream().flatMap(d -> d.evidence().stream())
                            .anyMatch(line -> line.text().contains("hunter2")),
                    "fixture check: the raw evidence really contains the secret");
            rig.engine.evaluate();
            String full = AutopilotApi.statusJson(rig.engine, new AutopilotApi.Viewer(true, false), AutopilotApi.VIEW_FULL, secrets, rig.now);
            for (String leaked : List.of("hunter2", "s3cr3t-bridge-value", "undoToken", "undo_token", "snapshot:", "snapshotId")) {
                check(!full.contains(leaked), "'" + leaked + "' must not appear in /api/autopilot");
            }
            JsonObject json = JsonParser.parseString(full).getAsJsonObject();
            check(json.get("ok").getAsBoolean() && "full".equals(json.get("view").getAsString()), "full view is valid JSON with ok=true");
            JsonObject status = json.getAsJsonObject("status");
            check("APPROVE".equals(status.get("mode").getAsString()) && status.get("issues").getAsInt() == 1
                            && status.get("pending").getAsInt() == 1 && status.get("badge").getAsInt() >= 1
                            && status.get("headline").getAsString().startsWith("Issue detected: BrokenPlugin ("),
                    "status carries mode, counts and the dashboard headline: " + status);
            JsonObject viewer = json.getAsJsonObject("viewer");
            check(viewer.get("canWrite").getAsBoolean() && !viewer.get("mainAdmin").getAsBoolean(), "viewer flags follow the caller");
            JsonObject settings = json.getAsJsonObject("settings");
            check(settings.get("minConfidence").getAsInt() == 90 && settings.get("maxActionsPerDay").getAsInt() == 3
                            && settings.get("cooldownMinutes").getAsInt() == 15 && !settings.get("allowRestart").getAsBoolean(),
                    "settings are reported with their defaults");
            JsonObject diagnosis = json.getAsJsonArray("diagnoses").get(0).getAsJsonObject();
            check("BrokenPlugin".equals(diagnosis.getAsJsonObject("culprit").get("name").getAsString())
                            && diagnosis.get("confidence").getAsInt() >= 90
                            && diagnosis.getAsJsonArray("factors").size() >= 2
                            && diagnosis.getAsJsonArray("evidence").size() >= 1
                            && diagnosis.has("changeMyMind") && diagnosis.has("alternatives") && diagnosis.has("plan")
                            && diagnosis.has("timeline") && diagnosis.has("actions"),
                    "the diagnosis exposes confidence, factors, evidence, alternatives and the plan");
            for (JsonElement factor : diagnosis.getAsJsonArray("factors")) {
                check(factor.getAsJsonObject().has("label") && factor.getAsJsonObject().has("points"), "every factor is explained");
            }
            JsonArray pending = json.getAsJsonArray("pending");
            check(pending.size() == 1 && "QUARANTINE_ARTIFACT".equals(pending.get(0).getAsJsonObject().get("action").getAsString())
                            && pending.get(0).getAsJsonObject().get("id").getAsString().length() > 4,
                    "the queued quarantine is listed as pending approval");
            check(json.getAsJsonArray("journal").size() >= 1 && json.has("scan") && json.has("limits"), "journal, scan counters and limits are present");

            String card = AutopilotApi.statusJson(rig.engine, new AutopilotApi.Viewer(false, false), AutopilotApi.VIEW_CARD, secrets, rig.now);
            JsonObject cardJson = JsonParser.parseString(card).getAsJsonObject();
            check(cardJson.has("pending") && cardJson.has("lastAction") && cardJson.has("top") && !cardJson.has("journal") && !cardJson.has("diagnoses")
                            && !cardJson.getAsJsonObject("viewer").get("canWrite").getAsBoolean() && !card.contains("hunter2"),
                    "the card view is the cheap middle form");
            String brief = AutopilotApi.statusJson(rig.engine, null, AutopilotApi.VIEW_BRIEF, secrets, rig.now);
            JsonObject briefJson = JsonParser.parseString(brief).getAsJsonObject();
            check(!briefJson.has("pending") && !briefJson.has("journal") && briefJson.getAsJsonObject("status").get("badge").getAsInt() >= 1
                            && brief.length() < full.length() / 2 && !briefJson.getAsJsonObject("viewer").get("canWrite").getAsBoolean(),
                    "the brief view only feeds the badge and the pill; a missing viewer means no rights");
            check(AutopilotApi.viewFor("1", null).equals("brief") && AutopilotApi.viewFor(null, "card").equals("card")
                            && AutopilotApi.viewFor(null, null).equals("full") && AutopilotApi.viewFor("0", "bogus").equals("full"),
                    "view selection by query parameter");

            // journal entries after an approval show the operator but never the undo token
            String id = rig.engine.pending().get(0).id();
            check(rig.engine.approve(id, "alice").ok(), "approve through the engine");
            String after = AutopilotApi.statusJson(rig.engine, new AutopilotApi.Viewer(true, true), AutopilotApi.VIEW_FULL, secrets, rig.now);
            JsonObject afterJson = JsonParser.parseString(after).getAsJsonObject();
            JsonObject row = null;
            for (JsonElement element : afterJson.getAsJsonArray("journal")) {
                if ("QUARANTINE_ARTIFACT".equals(element.getAsJsonObject().get("action").getAsString())) row = element.getAsJsonObject();
            }
            check(row != null && "alice".equals(row.get("decidedBy").getAsString()) && row.get("undoable").getAsBoolean()
                            && "quarantine".equals(row.get("undoKind").getAsString()) && !after.contains("quarantine:"),
                    "the journal names the approving operator and offers undo without exposing the token");
            check(AutopilotApi.badgeCount(rig.engine.status()) >= 0, "badge count is never negative");

            rig.config.put("autopilot.mode", "OFF");
            rig.engine.evaluate();
            check(AutopilotApi.badgeCount(rig.engine.status()) == 0, "nothing is counted while the Autopilot is off");
        }
        JsonObject unavailable = JsonParser.parseString(AutopilotApi.unavailableJson("Autopilot is not running on this server.")).getAsJsonObject();
        check(!unavailable.get("ok").getAsBoolean() && unavailable.get("error").getAsString().contains("not running"),
                "the 503 body is valid JSON");
    }

    // Delivery policy

    private static final class StepClock extends Clock {
        long millis = 1_000_000L;
        @Override public ZoneId getZone() { return ZoneId.systemDefault(); }
        @Override public Clock withZone(ZoneId zone) { return this; }
        @Override public Instant instant() { return Instant.ofEpochMilli(millis); }
        @Override public long millis() { return millis; }
    }

    private static AutopilotEvent event(EventKind kind, String fingerprint, String journalId) {
        return new AutopilotEvent(kind, "warning", "title", "message", "d1", journalId, fingerprint, 0L);
    }

    /** The NeoDash bridge reads GET /api/autopilot with the bridge secret: card view only, never anything writable. */
    private static void testBridgeView() throws Exception {
        List<String> secrets = List.of("s3cr3t-bridge-value");
        try (Rig rig = new Rig("APPROVE")) {
            rig.engine.evaluate();
            String body = AutopilotApi.bridgeJson(rig.engine, secrets, rig.now);
            JsonObject json = JsonParser.parseString(body).getAsJsonObject();
            check(json.get("ok").getAsBoolean() && "card".equals(json.get("view").getAsString()), "the bridge gets the card view");
            JsonObject viewer = json.getAsJsonObject("viewer");
            check(!viewer.get("canWrite").getAsBoolean() && !viewer.get("mainAdmin").getAsBoolean(), "the bridge viewer has no rights");
            check(!json.has("diagnoses") && !json.has("journal") && !json.has("scan"), "no evidence, journal or scan details over the bridge");
            for (String leaked : List.of("hunter2", "s3cr3t-bridge-value", "undoToken", "undo_token", "snapshot:", "snapshotId", "evidence")) {
                check(!body.contains(leaked), "'" + leaked + "' must not appear in the bridge view");
            }
        }
        check(dash.bridge.BridgeSecurity.bearerMatchesSecret("Bearer shared-secret", "shared-secret"), "the bridge secret is accepted as bearer");
        check(!dash.bridge.BridgeSecurity.bearerMatchesSecret("Bearer wrong", "shared-secret"), "a wrong bearer is refused");
        check(!dash.bridge.BridgeSecurity.bearerMatchesSecret("Bearer ", "shared-secret") && !dash.bridge.BridgeSecurity.bearerMatchesSecret("Bearer x", ""),
                "an empty bearer or an empty secret never matches");
        // The handler wiring (source guard, runs from the project root): GET only, 401 for a wrong bearer, nothing writable.
        Path server = Path.of("src/main/java/dash/AdminWebServer.java");
        if (Files.exists(server)) {
            String src = Files.readString(server, StandardCharsets.UTF_8).replace("\r\n", "\n");
            int start = src.indexOf("private class AutopilotApiHandler");
            String handler = src.substring(start, src.indexOf("\n    }\n", start));
            int get = handler.indexOf("\"GET\".equalsIgnoreCase");
            int wrong = handler.indexOf("bridgeCall && !isBridgeBearerAuthorized(t)");
            int bridge = handler.indexOf("AutopilotApi.bridgeJson(");
            check(get >= 0 && wrong > get && bridge > wrong, "the handler checks GET, then refuses a wrong bearer, then serves the bridge view");
            check(handler.contains("sendResponseWithStatus(t, 401") && !handler.contains("handleAutopilotAction") && !handler.contains("POST"),
                    "a wrong bearer answers 401 and the handler offers no write action");
        }
    }

    private static void testNotificationPolicy() {
        StepClock clock = new StepClock();
        List<AutopilotEvent> discord = new ArrayList<>();
        List<AutopilotEvent> ingame = new ArrayList<>();
        List<String> audits = new ArrayList<>();
        AutopilotNotifications notifications = new AutopilotNotifications(discord::add, ingame::add,
                (actor, action, detail) -> audits.add(actor + "|" + action + "|" + detail), clock, () -> 15 * MINUTE);

        notifications.notify(event(EventKind.DIAGNOSIS, "fp-a", ""));
        notifications.notify(event(EventKind.DIAGNOSIS, "fp-a", ""));
        clock.millis += 14 * MINUTE;
        notifications.notify(event(EventKind.DIAGNOSIS, "fp-a", ""));
        check(discord.size() == 1 && ingame.size() == 1, "one diagnosis message per fingerprint inside the cooldown");
        notifications.notify(event(EventKind.DIAGNOSIS, "fp-b", ""));
        check(discord.size() == 2, "another fingerprint is not held back by the first");
        clock.millis += 2 * MINUTE;
        notifications.notify(event(EventKind.DIAGNOSIS, "fp-a", ""));
        check(discord.size() == 3, "after the cooldown the same fingerprint may be announced again");

        notifications.notify(event(EventKind.APPROVAL_NEEDED, "fp-a", "j1"));
        notifications.notify(event(EventKind.APPROVAL_NEEDED, "fp-a", "j2"));
        check(discord.size() == 4, "approval requests are limited per fingerprint and cooldown too");
        notifications.notify(event(EventKind.ACTION_EXECUTED, "fp-a", "j1"));
        notifications.notify(event(EventKind.ACTION_EXECUTED, "fp-a", "j1"));
        notifications.notify(event(EventKind.VERIFIED, "fp-a", "j1"));
        notifications.notify(event(EventKind.UNDO, "fp-a", "j1"));
        notifications.notify(event(EventKind.ESCALATION, "fp-a", "j1"));
        check(discord.size() == 8, "executed, verified, undo and escalation arrive once per journal entry: " + discord.size());
        notifications.notify(null);

        notifications.audit("autopilot", "autopilot_quarantine_artifact", "x");
        check(audits.size() == 1, "audit lines pass straight through");

        // flood protection: distinct fingerprints cannot exceed the per-sink caps inside the window
        StepClock flood = new StepClock();
        List<AutopilotEvent> discordFlood = new ArrayList<>();
        List<AutopilotEvent> ingameFlood = new ArrayList<>();
        AutopilotNotifications limited = new AutopilotNotifications(discordFlood::add, ingameFlood::add, null, flood, () -> 15 * MINUTE);
        for (int i = 0; i < 60; i++) limited.notify(event(EventKind.DIAGNOSIS, "fp-" + i, ""));
        check(discordFlood.size() == 20 && ingameFlood.size() == 8, "caps per window: discord " + discordFlood.size() + ", in-game " + ingameFlood.size());
        flood.millis += 11 * MINUTE;
        limited.notify(event(EventKind.DIAGNOSIS, "fp-new", ""));
        check(discordFlood.size() == 21 && ingameFlood.size() == 9, "the caps reopen after the window");

        // switches and failing sinks
        List<AutopilotEvent> only = new ArrayList<>();
        AutopilotNotifications switched = new AutopilotNotifications(only::add, e -> { throw new IllegalStateException("boom"); }, null, new StepClock(), null);
        switched.setDiscordEnabled(false);
        switched.notify(event(EventKind.DIAGNOSIS, "x", ""));
        check(only.isEmpty(), "a disabled sink receives nothing");
        switched.setDiscordEnabled(true);
        switched.notify(event(EventKind.DIAGNOSIS, "y", ""));
        check(only.size() == 1, "a failing in-game sink never stops the Discord delivery");
    }

    private static void testDiscordEventAndMentions() throws Exception {
        check(DiscordWebhookManager.EVENT_AUTOPILOT.equals("autopilot")
                        && List.of(DiscordWebhookManager.ALL_EVENTS).contains("autopilot"),
                "the webhook event type 'autopilot' is selectable in the settings");
        Method neutralize = DiscordWebhookManager.class.getDeclaredMethod("neutralizeMentions", String.class, int.class);
        neutralize.setAccessible(true);
        String masked = (String) neutralize.invoke(null, "Culprit @everyone and @here <@123456789>", 200);
        check(!masked.contains("@everyone") && !masked.contains("@here") && !masked.contains("<@1"),
                "Autopilot messages go through the existing mention neutralisation: " + masked);
    }

    // Markup of the two views

    private static void testMarkup() throws Exception {
        HtmlTemplate.setUiPermissions(Set.of());
        AutopilotUi.setPresenceSource(null);
        check(AutopilotUi.dashboardCard().isEmpty() && AutopilotUi.hero().isEmpty() && AutopilotUi.rootAttributes().isEmpty()
                        && AutopilotUi.navBadge().isEmpty(),
                "without an engine nothing is rendered");
        try {
            AutopilotUi.setFeatureGate(() -> true);
            AutopilotUi.setPresenceSource(() -> new AutopilotUi.Presence(true, 1, 2, "AUTO", "Issue detected: \"X\" onmouseover=<b> (92% sure)"));
            check(AutopilotUi.dashboardCard().isEmpty() && AutopilotUi.hero().isEmpty(),
                    "a user without the intelligence read right sees no Autopilot");
            HtmlTemplate.setUiPermissions(Set.of("dash.web.intelligence.read"));

            String root = AutopilotUi.rootAttributes();
            check(root.contains("data-m3-ap=\"1\"") && root.contains("data-m3-ap-issues=\"1\"") && root.contains("data-m3-ap-badge=\"2\"")
                            && root.contains("data-m3-ap-mode=\"AUTO\"") && !root.contains("\"X\"") && root.contains("&quot;X&quot;")
                            && !root.contains("<b>"),
                    "the pill and badge state is escaped: " + root);
            String badge = AutopilotUi.navBadge();
            check(badge.contains("m3-ap-badge") && badge.contains(">2<") && badge.contains("2 Autopilot items need attention"),
                    "the navigation badge counts items and has an accessible name: " + badge);
            AutopilotUi.setPresenceSource(() -> new AutopilotUi.Presence(true, 0, 12, "APPROVE", "x"));
            check(AutopilotUi.navBadge().contains(">9+<"), "large counts are capped in the badge");
            AutopilotUi.setPresenceSource(() -> new AutopilotUi.Presence(true, 0, 0, "SUGGEST", "Watching"));
            check(AutopilotUi.navBadge().isEmpty(), "no badge when nothing needs attention");
            AutopilotUi.setPresenceSource(() -> new AutopilotUi.Presence(true, 1, 2, "AUTO", "h"));

            String card = AutopilotUi.dashboardCard();
            String hero = AutopilotUi.hero();
            check(card.contains("id=\"ap-card\"") && card.contains("data-ap-live=\"card\"") && card.contains("aria-labelledby=\"ap-card-title\"")
                            && card.contains("aria-busy=\"true\"") && card.contains("m3-skel") && card.contains("Autopilot</h2>"),
                    "the dashboard card ships a skeleton and labelled landmark");
            check(hero.contains("id=\"ap-hero\"") && hero.contains("data-ap-live=\"hero\"") && hero.contains("aria-labelledby=\"ap-hero-title\"")
                            && hero.contains("m3-skel"),
                    "the Intelligence hero ships a skeleton and labelled landmark");
            for (String page : List.of(card, hero)) {
                check(page.contains("Switch Autopilot to Auto?") && page.contains("data-confirm-danger") && page.contains("data-confirm-body")
                                && page.contains("Allow automatic restarts?"),
                        "AUTO and automatic restarts ask for confirmation");
                check(page.contains("role=\"group\"") && page.contains("aria-pressed") && page.contains("aria-checked")
                                && page.contains("role=\"switch\"") && page.contains("aria-label"),
                        "mode switch and restart switch carry their roles and labels");
                check(page.contains("min-height:48px") && !page.contains("height:40px"), "touch targets are at least 48 px");
                check(page.contains("m3.every(poll,10000)") && page.contains("/api/autopilot") && page.contains("m3.autopilotApply"),
                        "the script polls /api/autopilot every 10 seconds and updates the shell");
                check(page.contains("main admin") && page.contains("mainAdmin"), "the main-admin restriction is explained to others");
                check(!page.contains("http://") && !page.contains("https://") && !page.contains("src=\""),
                        "no external hosts and no script sources");
                check(!page.contains("eval(") && !page.contains("document.write") && !page.contains("javascript:"),
                        "no dynamic code evaluation");
                check(page.contains("function esc(s){return m3.esc(s);}"), "all dynamic text goes through the shared escaper");
            }
            // the plan box reports what happened to each action itself (a blocked action may be done, queued or checking)
            check(hero.contains("planBox(d,j)") && hero.contains("hit.result") && hero.contains("already (queued|notified)"),
                    "the plan box must derive the state of a blocked action from the journal, not from the finding's status");
            // every script of the views must parse and must not contain a closing script tag
            Matcher scripts = Pattern.compile("<script>(.*?)</script>", Pattern.DOTALL).matcher(card + hero);
            int count = 0;
            while (scripts.find()) {
                count++;
                String js = scripts.group(1);
                check(!js.toLowerCase().contains("</script"), "the runtime must not close its own script element");
                nodeSyntaxCheck(js);
            }
            check(count == 3, "one script per view plus the extras script (statistics, rules) on the hero");
        } finally {
            AutopilotUi.setPresenceSource(null);
            AutopilotUi.setFeatureGate(null);
            HtmlTemplate.clearUiPermissions();
        }
    }

    /** Parses the script with Node when it is installed; skipped (not failed) on machines without it. */
    private static void nodeSyntaxCheck(String js) throws Exception {
        Path file = Files.createTempFile("dash-autopilot-", ".js");
        try {
            Files.writeString(file, js, StandardCharsets.UTF_8);
            Process process;
            try {
                process = new ProcessBuilder("node", "--check", file.toString()).redirectErrorStream(true).start();
            } catch (java.io.IOException missing) {
                return;
            }
            String output = new String(process.getInputStream().readAllBytes(), StandardCharsets.UTF_8);
            check(process.waitFor() == 0, "the Autopilot script must be valid JavaScript: " + output);
        } finally {
            Files.deleteIfExists(file);
        }
    }

    private static void check(boolean condition, String message) {
        if (!condition) throw new AssertionError(message);
    }
}
