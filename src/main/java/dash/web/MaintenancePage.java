package dash.web;

import dash.Dash;
import dash.StatsCollector;
import dash.data.BackupManager;
import dash.data.PlayerDataManager;
import org.bukkit.Bukkit;
import org.bukkit.plugin.Plugin;

import java.io.BufferedReader;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.text.DecimalFormat;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.stream.Stream;

/** Local maintenance (health, backups, crashes, profiler) in the "Dash M3 Expressive v2" design language. */
public final class MaintenancePage {

    private static final DateTimeFormatter DATE_TIME =
            DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm", Locale.ROOT);
    private static final long FRESH_CRASH_WINDOW_MS = 14L * 24L * 60L * 60L * 1000L;

    private MaintenancePage() {
    }

    public static String render(String message) {
        Path root = Bukkit.getWorldContainer().toPath().toAbsolutePath().normalize();
        BackupManager backupManager = Dash.getBackupManager();
        List<BackupManager.BackupInfo> backups = backupManager == null ? List.of() : backupManager.listBackups();
        List<StatsCollector.StatsSample> stats = Dash.getStatsCollector() == null
                ? List.of()
                : Dash.getStatsCollector().getHistory();
        StatsCollector.StatsSample latest = Dash.getStatsCollector() == null
                ? null
                : Dash.getStatsCollector().getLatest();
        List<PlayerDataManager.PlayerInfo> players = Dash.getPlayerDataManager() == null
                ? List.of()
                : Dash.getPlayerDataManager().getAllPlayers(500, 0);
        CrashReport crash = latestCrash(root);
        String pluginLabel = HtmlTemplate.PLUGINS_WORD;

        List<String> alerts = new ArrayList<>();
        if (backups.isEmpty()) {
            alerts.add("No verified backup exists yet.");
        }
        if (crash != null) {
            alerts.add(0, "Latest crash report: " + crash.fileName());
        }
        if (latest != null && latest.tps > 0.0d && latest.tps < 18.0d) {
            alerts.add("TPS is below target: " + formatOne(latest.tps));
        }
        if (latest != null && latest.ramMax > 0 && latest.ramUsed * 100.0d / latest.ramMax >= 85.0d) {
            alerts.add("Memory pressure is above 85%.");
        }
        if (!Files.isDirectory(root.resolve("plugins"))) {
            alerts.add(pluginLabel + " folder is missing.");
        }

        int recentCrashes = recentCrashCount(root);
        StringBuilder html = new StringBuilder(24_000);
        html.append("<div data-screen-label=\"Maintenance\" style=\"display:flex;flex-direction:column;gap:16px\">");
        if (message != null && !message.isBlank()) {
            html.append(M3.banner("info", escape(message), "info"));
        }
        html.append("<style>.mt-cols{display:grid;grid-template-columns:minmax(0,1.35fr) minmax(0,1fr);gap:16px;align-items:start}.mt-col{display:flex;flex-direction:column;gap:16px;min-width:0}@media(max-width:1100px){.mt-cols{grid-template-columns:minmax(0,1fr)}}</style>")
                .append(hero(alerts, root, backups.size(), recentCrashes))
                .append(recentCrashes > 0 ? crashPanel(crash) : "")
                .append("<div class=\"mt-cols\"><div class=\"mt-col\">")
                .append(backupsPanel(backups, backupManager))
                .append(performancePanel(stats, latest))
                .append(playerPanel(players))
                .append("</div><div class=\"mt-col\">")
                .append(recentCrashes > 0 ? "" : crashPanel(crash))
                .append(pluginManager(pluginLabel))
                .append(localToolsPanel(pluginLabel))
                .append(notificationPanel())
                .append("</div></div></div>")
                .append(script());
        return HtmlTemplate.page("Maintenance", "/maintenance", html.toString());
    }

    private static String hero(List<String> alerts, Path root, int backups, int crashes) {
        boolean calm = alerts.isEmpty();
        boolean crashed = crashes > 0;
        String bg = calm ? "var(--okc)" : crashed ? "var(--ec)" : "var(--warnc)";
        String fg = calm ? "var(--onokc)" : crashed ? "var(--oec)" : "var(--onwarnc)";
        return "<section style=\"background:" + bg + ";color:" + fg + ";border-radius:48px 48px 48px 16px;padding:28px 32px;display:flex;flex-direction:column;gap:20px;position:relative;overflow:hidden;box-sizing:border-box\">"
                + M3.shapeSvg(calm ? 4 : 1, 300, calm ? "var(--ok)" : "var(--warn)", "position:absolute;right:-80px;bottom:-110px;pointer-events:none;opacity:.3;animation:m3spin 60s linear infinite")
                + "<div style=\"display:flex;gap:8px;flex-wrap:wrap;position:relative\"><span style=\"height:32px;padding:0 14px;border-radius:16px;background:var(--bg);color:var(--on);display:flex;align-items:center;gap:6px;font-size:13px;font-weight:600\"><span class=\"material-symbols-rounded\" style=\"font-size:18px\">stethoscope</span>Local diagnostics</span>"
                + "<span style=\"height:32px;padding:0 14px;border-radius:16px;border:1px solid currentColor;display:flex;align-items:center;font:600 12px 'JetBrains Mono',monospace;box-sizing:border-box;max-width:100%;overflow:hidden;text-overflow:ellipsis;white-space:nowrap\">" + escape(root.toString()) + "</span></div>"
                + "<div role=\"status\" style=\"position:relative\"><div style=\"font-size:14px;font-weight:600;letter-spacing:.4px\">Server health</div><div style=\"display:flex;align-items:center;gap:14px\"><span class=\"material-symbols-rounded\" style=\"font-size:44px\">"
                + (calm ? "verified" : crashed ? "error" : "warning") + "</span><span style=\"font-size:clamp(34px,8vw,52px);line-height:1.15;font-weight:800;font-variation-settings:'wdth' 130;letter-spacing:-1.5px\">"
                + (calm ? "All calm" : crashed ? "Crash detected" : alerts.size() + (alerts.size() == 1 ? " warning" : " warnings")) + "</span></div></div>"
                + "<div style=\"display:flex;gap:36px;flex-wrap:wrap;position:relative\">"
                + heroFact("RESTORE POINTS", String.valueOf(backups)) + heroFact("CRASHES · 14D", crashes == 0 ? "None" : String.valueOf(crashes)) + heroFact("CHECKS", "5 local") + "</div>"
                + heroAlerts(alerts) + "</section>";
    }

    /** Open warnings as readable rows inside the hero, so the first thing on the page says what needs attention. */
    private static String heroAlerts(List<String> alerts) {
        if (alerts.isEmpty()) {
            return "<div style=\"position:relative;display:flex;align-items:center;gap:10px;padding:12px 16px;border-radius:20px;background:var(--bg);color:var(--on);font-size:14px\"><span class=\"material-symbols-rounded\" style=\"color:var(--ok)\">check_circle</span>Backups, crash reports, TPS, memory and the "
                    + HtmlTemplate.PLUGIN_WORD.toLowerCase(Locale.ROOT) + " folder all look fine.</div>";
        }
        StringBuilder rows = new StringBuilder("<div style=\"position:relative;display:flex;flex-direction:column;gap:4px\">");
        for (int i = 0; i < alerts.size(); i++) {
            rows.append("<div style=\"display:flex;align-items:center;gap:10px;padding:12px 16px;border-radius:").append(M3.stackRadius(i, alerts.size()))
                    .append(";background:var(--bg);color:var(--on);font-size:14px\"><span class=\"material-symbols-rounded\" style=\"color:var(--warn)\">warning</span>")
                    .append(escape(alerts.get(i))).append("</div>");
        }
        return rows.append("</div>").toString();
    }

    private static String heroFact(String label, String value) {
        return "<div><div style=\"font-size:12px;font-weight:600;letter-spacing:.5px;opacity:.85\">" + label + "</div><div style=\"font-size:24px;line-height:32px;font-weight:650;font-variation-settings:'wdth' 110\">" + escape(value) + "</div></div>";
    }

    private static String smartAlerts(List<String> alerts) {
        String rows;
        if (alerts.isEmpty()) {
            rows = alertRow(0, 1, "No active local alerts", "Current backups, crashes, TPS, RAM, and plugin folder checks look calm.", "check_circle", true);
        } else {
            StringBuilder out = new StringBuilder();
            for (int i = 0; i < alerts.size(); i++) {
                out.append(alertRow(i, alerts.size(), "Maintenance warning", alerts.get(i), "warning", false));
            }
            rows = out.toString();
        }
        return panel("Smart alerts", "notifications_active", alerts.isEmpty() ? M3.chip("Calm", "ok") : M3.chip(alerts.size() + " open", "warn"),
                "<div style=\"display:flex;flex-direction:column;gap:4px\">" + rows + "</div>");
    }

    private static String pluginManager(String pluginLabel) {
        boolean canManage = HtmlTemplate.can("dash.web.plugins.manage");
        Plugin[] plugins = Bukkit.getPluginManager().getPlugins();
        int enabled = 0;
        for (Plugin plugin : plugins) {
            if (plugin.isEnabled()) {
                enabled++;
            }
        }
        StringBuilder rows = new StringBuilder();
        int shown = Math.min(8, plugins.length);
        for (int i = 0; i < shown; i++) {
            Plugin plugin = plugins[i];
            rows.append(M3.row(null, escape(plugin.getName()), "v" + escape(plugin.getDescription().getVersion()),
                    M3.chip(plugin.isEnabled() ? "Enabled" : "Disabled", plugin.isEnabled() ? "ok" : "err"), M3.stackRadius(i, shown)));
        }
        if (rows.isEmpty()) {
            rows.append(emptyRow("No " + pluginLabel.toLowerCase(Locale.ROOT) + " detected."));
        }
        String upload = canManage
                ? "<label class=\"m3b\" style=\"height:48px;border-radius:16px;background:var(--p);color:var(--op);display:flex;align-items:center;justify-content:center;gap:8px;font-weight:600;cursor:pointer\" style-hover=\"border-radius:24px\">"
                        + "<input type=\"file\" id=\"maintenance-plugin-upload\" accept=\".jar\" class=\"m3-sr-focus\">"
                        + "<span class=\"material-symbols-rounded\" style=\"font-size:20px\">upload_file</span>Upload " + HtmlTemplate.PLUGIN_WORD.toLowerCase(Locale.ROOT) + " jar</label>"
                : M3.banner("lock", HtmlTemplate.PLUGIN_WORD + " management permission required.", "info");
        return panel(HtmlTemplate.PLUGIN_WORD + " manager", "extension", headLink("arrow_forward", "All", "/plugins"),
                metrics(new String[][]{{"Installed", String.valueOf(plugins.length)}, {"Enabled", enabled + "/" + plugins.length}, {"Platform", "Bukkit/Paper"}, {"Updates", "Local scan"}})
                        + upload
                        + "<div style=\"display:flex;flex-direction:column;gap:4px\">" + rows + "</div>");
    }

    private static String backupsPanel(List<BackupManager.BackupInfo> backups, BackupManager manager) {
        boolean canCreate = HtmlTemplate.can("dash.web.backups.create");
        boolean canDelete = HtmlTemplate.can("dash.web.backups.delete");
        boolean canRead = HtmlTemplate.can("dash.web.backups.read");
        boolean canSchedule = HtmlTemplate.can("dash.web.backups.schedule");
        StringBuilder rows = new StringBuilder();
        int shown = Math.min(6, backups.size());
        for (int i = 0; i < shown; i++) {
            BackupManager.BackupInfo backup = backups.get(i);
            String trailing = (canRead ? "<a href=\"/api/backups/download?name=" + escape(java.net.URLEncoder.encode(backup.name(), StandardCharsets.UTF_8)) + "\" data-m3-full download aria-label=\"Download backup\" class=\"m3b\" style=\"width:48px;height:48px;border-radius:24px;display:grid;place-items:center;color:var(--onv)\" style-hover=\"background:var(--sch);color:var(--p)\"><span class=\"material-symbols-rounded\" style=\"font-size:20px\">download</span></a>" : "")
                    + (canDelete ? M3.actionForm("backup_delete", M3.confirm("delete", "Delete " + backup.name() + "?", "This restore point is removed permanently.", "Delete", true),
                    "<button type=\"submit\" aria-label=\"Delete backup\" style=\"width:48px;height:48px;border-radius:24px;border:0;background:transparent;color:var(--onv);display:grid;place-items:center;cursor:pointer\" style-hover=\"background:var(--ec);color:var(--oec)\"><span class=\"material-symbols-rounded\" style=\"font-size:20px\">delete</span></button>",
                    "name", backup.name(), "return_to", "/maintenance?msg=Backup%20deleted.") : "");
            rows.append(M3.row("folder_zip", "<span style=\"font:500 13px 'JetBrains Mono',monospace\">" + escape(backup.name()) + "</span>",
                    escape(backup.getFormattedDate()) + " · " + escape(backup.getFormattedSize()), "<div style=\"display:flex;gap:2px\">" + trailing + "</div>", M3.stackRadius(i, shown)));
        }
        if (rows.isEmpty()) {
            rows.append(emptyRow("No backups yet."));
        }
        int schedule = manager == null ? 0 : manager.getScheduleHours();
        return panel("Backups", "cloud_upload", M3.chip(schedule <= 0 ? "Manual" : "Every " + schedule + "h", schedule <= 0 ? "neutral" : "ok"),
                metrics(new String[][]{{"Restore points", String.valueOf(backups.size())}, {"Schedule", schedule <= 0 ? "Off" : schedule + "h"}, {"Verification", "Zip checked"}, {"Rollback", "Offline safe"}})
                        + "<div style=\"display:flex;gap:8px;align-items:center;flex-wrap:wrap\">"
                        + M3.button("filled", "verified", "Create restore point", "type=\"button\" id=\"mt-backup\"" + (canCreate ? " data-m3-act=\"backup\"" : " disabled"))
                        + "<form action=\"/action\" method=\"post\" data-toast=\"Backup schedule updated\" style=\"display:flex;gap:6px;align-items:center;margin:0\">" + M3.hidden("action", "backup_schedule")
                        + M3.hidden("return_to", "/maintenance?msg=Backup%20schedule%20updated.")
                        + "<select name=\"hours\" aria-label=\"Backup schedule\" data-m3-pill=\"40\"" + (canSchedule ? "" : " disabled") + " style=\"height:40px;border-radius:20px;border:1px solid var(--ol);background:transparent;color:var(--on);padding:0 12px;font:inherit;font-size:13px;font-weight:600;color-scheme:inherit\">"
                        + scheduleOption(0, schedule, "Manual only") + scheduleOption(1, schedule, "Every hour") + scheduleOption(6, schedule, "Every 6 hours")
                        + scheduleOption(12, schedule, "Every 12 hours") + scheduleOption(24, schedule, "Daily")
                        + "</select>" + M3.button("tonal", null, "Save", canSchedule ? null : "disabled") + "</form></div>"
                        + "<div style=\"display:flex;flex-direction:column;gap:4px\">" + rows + "</div>"
                        + dash.offsite.OffsiteUi.backupsPanelRow(canRead));
    }

    /** Number of crash reports newer than the freshness window (the hero used to show "1 recent" for any number). */
    private static int recentCrashCount(Path root) {
        Path crashDir = root.resolve("crash-reports");
        if (!Files.isDirectory(crashDir)) {
            return 0;
        }
        try (Stream<Path> stream = Files.list(crashDir)) {
            return (int) stream.filter(path -> Files.isRegularFile(path, LinkOption.NOFOLLOW_LINKS)
                            && !Files.isSymbolicLink(path))
                    .filter(path -> path.getFileName().toString().toLowerCase(Locale.ROOT).endsWith(".txt"))
                    .filter(path -> System.currentTimeMillis() - modifiedMillis(path) <= FRESH_CRASH_WINDOW_MS)
                    .count();
        } catch (IOException ignored) {
            return 0;
        }
    }

    private static String crashActions(CrashReport crash) {
        if (!HtmlTemplate.can("dash.web.settings.write")) {
            return "";
        }
        return "<div style=\"display:flex;gap:8px;flex-wrap:wrap\">"
                + M3.actionForm("doctor_mark_reviewed", "data-toast=\"Crash report marked reviewed\"",
                        M3.button("tonal", "task_alt", "Mark reviewed", null), "file", crash.fileName(), "return_to", "/maintenance")
                + M3.actionForm("doctor_delete_crash",
                        M3.confirm("delete", "Delete " + crash.fileName() + "?", "The crash report file is removed from the server.", "Delete", true),
                        M3.button("danger", "delete", "Delete report", null), "file", crash.fileName(), "return_to", "/maintenance")
                + "</div>";
    }

    private static String crashPanel(CrashReport crash) {
        if (crash == null) {
            return panel("Crash diagnostics", "medical_services", M3.chip("Clean", "ok"),
                    alertRow(0, 1, "No crash reports detected", "Local diagnostics are watching crash-reports and latest.log.", "check_circle", true));
        }
        return panel("Crash diagnostics", "medical_services", M3.chip("Recent crash", "err"),
                metrics(new String[][]{{"Latest", crash.fileName()}, {"Detected", crash.modified()}})
                        + "<div style=\"background:var(--ec);color:var(--oec);border-radius:20px;padding:14px 16px\"><div style=\"font-size:12px;font-weight:700;letter-spacing:.5px\">LIKELY CAUSE</div><div style=\"font:500 13px/19px 'JetBrains Mono',monospace;margin-top:4px;overflow-wrap:anywhere\">"
                        + escape(crash.cause()) + "</div></div>"
                        + "<div style=\"background:var(--bg);border-radius:20px;padding:14px 16px\"><div style=\"font-size:12px;font-weight:700;letter-spacing:.5px;color:var(--p)\">SUGGESTED FIX</div><div style=\"font-size:14px;line-height:21px;margin-top:4px\">"
                        + escape(crash.fix()) + "</div></div>" + crashActions(crash));
    }

    private static String playerPanel(List<PlayerDataManager.PlayerInfo> players) {
        long now = System.currentTimeMillis();
        long week = now - 7L * 24L * 60L * 60L * 1000L;
        int newPlayers = 0;
        long totalPlaytime = 0L;
        List<PlayerDataManager.PlayerInfo> sorted = new ArrayList<>(players);
        for (PlayerDataManager.PlayerInfo player : sorted) {
            if (player.firstJoin() >= week) {
                newPlayers++;
            }
            totalPlaytime += Math.max(0L, player.totalPlaytime());
        }
        sorted.sort(Comparator.comparingLong(PlayerDataManager.PlayerInfo::totalPlaytime).reversed());
        long avgPlaytime = players.isEmpty() ? 0L : totalPlaytime / players.size();
        StringBuilder rows = new StringBuilder();
        int shown = Math.min(5, sorted.size());
        for (int i = 0; i < shown; i++) {
            PlayerDataManager.PlayerInfo player = sorted.get(i);
            rows.append("<a href=\"/players/").append(escape(player.name())).append("/profile\" class=\"m3b\" style=\"display:flex;align-items:center;gap:12px;padding:8px 14px 8px 8px;border-radius:").append(M3.stackRadius(i, shown))
                    .append(";background:var(--bg);color:var(--on)\" style-hover=\"background:var(--sch)\">").append(M3.avatar(player.name(), i, 36, 15, 700, null))
                    .append("<span style=\"flex:1;min-width:0;font-weight:600;overflow:hidden;text-overflow:ellipsis;white-space:nowrap\">").append(escape(player.name()))
                    .append("</span><span style=\"font:600 12px 'JetBrains Mono',monospace;color:var(--p)\">").append(escape(player.getFormattedPlaytime())).append("</span></a>");
        }
        if (rows.isEmpty()) {
            rows.append(emptyRow("Player history starts filling after players join."));
        }
        return panel("Player insights", "monitoring", null,
                metrics(new String[][]{{"Known players", String.valueOf(players.size())}, {"New 7d", String.valueOf(newPlayers)},
                        {"Returning", String.valueOf(Math.max(0, players.size() - newPlayers))}, {"Avg playtime", duration(avgPlaytime)}})
                        + "<div style=\"display:flex;flex-direction:column;gap:10px\">"
                        + bar("Growth", percent(newPlayers, Math.max(1, players.size())), "var(--t)")
                        + bar("Retention", percent(Math.max(0, players.size() - newPlayers), Math.max(1, players.size())), "var(--p)")
                        + "</div>"
                        + "<div style=\"display:flex;flex-direction:column;gap:4px\">" + rows + "</div>");
    }

    private static String performancePanel(List<StatsCollector.StatsSample> stats, StatsCollector.StatsSample latest) {
        double avgTps = average(stats.stream().map(sample -> sample.tps).toList());
        double minTps = stats.stream().mapToDouble(sample -> sample.tps).filter(value -> value > 0.0d).min().orElse(0.0d);
        double maxMspt = stats.stream().mapToDouble(sample -> sample.mspt).max().orElse(0.0d);
        double ramPct = latest != null && latest.ramMax > 0 ? latest.ramUsed * 100.0d / latest.ramMax : 0.0d;
        int chunks = latest == null ? 0 : latest.overworldChunks + latest.netherChunks + latest.endChunks;
        return panel("Performance profiler", "speed", headLink("query_stats", "Graphs", "/graphs"),
                metrics(new String[][]{{"Avg TPS", stats.isEmpty() ? "Learning" : formatOne(avgTps)}, {"Min TPS", minTps > 0.0d ? formatOne(minTps) : "Learning"},
                        {"Peak MSPT", maxMspt > 0.0d ? formatOne(maxMspt) : "Learning"}, {"Loaded chunks", String.valueOf(chunks)}})
                        + "<div style=\"display:flex;flex-direction:column;gap:10px\">"
                        + bar("TPS", (int) Math.round(Math.min(100.0d, (avgTps <= 0.0d ? 20.0d : avgTps) * 5.0d)), "var(--p)")
                        + bar("CPU", latest == null ? 0 : (int) Math.round(latest.cpuUsage), "var(--t)")
                        + bar("RAM", (int) Math.round(ramPct), "var(--s2)")
                        + "</div>"
                        + profilerWarning(latest, minTps, maxMspt, ramPct));
    }

    private static String localToolsPanel(String pluginLabel) {
        boolean spark = isSparkAvailable();
        boolean allowed = spark && HtmlTemplate.can("dash.web.tools.spark");
        return panel("Local tools", "construction", null,
                metrics(new String[][]{{"Spark", spark ? "Installed" : "Missing"}, {pluginLabel, "Local"},
                        {"Server type", ServerSettingsPage.detectServerType().name()}, {"Safe updates", "Backup first"}})
                        + M3.actionForm("spark_profile", "data-toast=\"Spark profiling requested\"", M3.button("tonal", "query_stats", "Start Spark profile", allowed ? null : "disabled"),
                        "return_to", "/maintenance?msg=Spark%20profiling%20request%20submitted."));
    }

    private static boolean isSparkAvailable() {
        Plugin plugin = Bukkit.getPluginManager().getPlugin("spark");
        if (plugin != null && plugin.isEnabled()) {
            return true;
        }
        try {
            Class.forName("me.lucko.spark.api.Spark");
            return true;
        } catch (Throwable ignored) {
        }
        try {
            Class.forName("me.lucko.spark.common.SparkPlatform");
            return true;
        } catch (Throwable ignored) {
        }
        Path latestLog = Bukkit.getWorldContainer().toPath().resolve("logs").resolve("latest.log");
        for (String line : tail(latestLog, 120)) {
            String lower = line == null ? "" : line.toLowerCase(Locale.ROOT);
            if (lower.contains("bundles the spark profiler") || lower.contains("[spark]")) {
                return true;
            }
        }
        return false;
    }

    private static String notificationPanel() {
        int discordTargets = Dash.getDiscordWebhookManager() == null
                ? 0 : Dash.getDiscordWebhookManager().getWebhooks().size();
        return panel("Notification targets", "campaign", null,
                metrics(new String[][]{{"Discord", discordTargets + " configured"}, {"Panel", "Smart alerts"}, {"Audit", "Active"}, {"Console", "Rate limited"}})
                        + "<div>" + M3.linkButton("outline", "tune", "Notification settings", "/notifications", null) + "</div>");
    }

    private static CrashReport latestCrash(Path root) {
        Path crashDir = root.resolve("crash-reports");
        if (!Files.isDirectory(crashDir)) {
            return null;
        }
        Optional<Path> latest;
        try (Stream<Path> stream = Files.list(crashDir)) {
            latest = stream.filter(path -> Files.isRegularFile(path, LinkOption.NOFOLLOW_LINKS)
                            && !Files.isSymbolicLink(path))
                    .filter(path -> path.getFileName().toString().toLowerCase(Locale.ROOT).endsWith(".txt"))
                    .max(Comparator.comparingLong(MaintenancePage::modifiedMillis));
        } catch (IOException ignored) {
            latest = Optional.empty();
        }
        if (latest.isEmpty()) {
            return null;
        }
        if (System.currentTimeMillis() - modifiedMillis(latest.get()) > FRESH_CRASH_WINDOW_MS) {
            return null;
        }
        List<String> lines = firstLines(latest.get(), 2000);
        // The real cause is the exception behind "Description:" (the root of a "Caused by:" chain wins); the
        // description itself is only a fallback ("Exception ticking world" says little).
        String description = "";
        String firstException = "";
        String rootCause = "";
        for (String line : lines) {
            String trimmed = line == null ? "" : line.trim();
            if (trimmed.startsWith("Description:") && description.isEmpty()) {
                description = trimmed.substring("Description:".length()).trim();
            } else if (trimmed.startsWith("Caused by:")) {
                rootCause = trimmed.substring("Caused by:".length()).trim();
            } else if (firstException.isEmpty() && !description.isEmpty()
                    && trimmed.matches("[\\w.$]+(?:Exception|Error)(?::.*)?")) {
                firstException = trimmed;
            }
        }
        String cause = !rootCause.isEmpty() ? rootCause : !firstException.isEmpty() ? firstException
                : !description.isEmpty() ? description : "Unknown crash";
        if (!description.isEmpty() && !cause.equals(description)) {
            cause = cause + "  (" + description + ")";
        }
        String fix = "No known signature in this report. Review it, then remove the last changed plugin or dependency and restart.";
        String lower = String.join("\n", lines).toLowerCase(Locale.ROOT);
        if (lower.contains("unsupportedclassversionerror") || lower.contains("classversionerror")) {
            fix = "Run the Java version required by this server/plugin version.";
        } else if (lower.contains("nosuchmethoderror") || lower.contains("noclassdeffounderror")) {
            fix = "Update the named dependency or install the missing plugin library.";
        } else if (lower.contains("outofmemoryerror")) {
            fix = "Increase memory or inspect plugins/world activity for memory pressure.";
        } else if (lower.contains("out of reasonable bounds") || lower.contains("illegalstateexception")) {
            fix = "Check what was done right before the crash (teleports, world edits, plugin actions) and the named exception.";
        }
        return new CrashReport(latest.get().getFileName().toString(), modified(latest.get()), cause, fix);
    }

    private static List<String> firstLines(Path path, int maxLines) {
        List<String> lines = new ArrayList<>();
        try (BufferedReader reader = Files.newBufferedReader(path, StandardCharsets.UTF_8)) {
            String line;
            while ((line = reader.readLine()) != null && lines.size() < maxLines) {
                lines.add(line);
            }
        } catch (IOException ignored) {
        }
        return lines;
    }

    private static List<String> tail(Path path, int maxLines) {
        if (path == null || !Files.isRegularFile(path)) {
            return List.of();
        }
        int safeLimit = Math.max(1, maxLines);
        List<String> lines = new ArrayList<>();
        try (BufferedReader reader = Files.newBufferedReader(path, StandardCharsets.UTF_8)) {
            String line;
            while ((line = reader.readLine()) != null) {
                lines.add(line);
                if (lines.size() > safeLimit) {
                    lines.remove(0);
                }
            }
        } catch (IOException ignored) {
        }
        return lines;
    }

    private static String panel(String title, String icon, String headerExtra, String body) {
        return M3.section(icon, escape(title), headerExtra, body);
    }

    /** Compact text link for section headers (keeps the header row at chip height). */
    private static String headLink(String icon, String label, String href) {
        return "<a href=\"" + href + "\" class=\"m3b\" style=\"height:40px;min-width:48px;justify-content:center;margin:-6px 0;padding:0 12px;border-radius:20px;color:var(--p);font-size:13px;font-weight:600;display:flex;align-items:center;gap:4px\" style-hover=\"background:var(--sch)\"><span class=\"material-symbols-rounded\" style=\"font-size:18px\">"
                + icon + "</span>" + escape(label) + "</a>";
    }

    private static String metrics(String[][] items) {
        StringBuilder out = new StringBuilder("<div style=\"display:grid;grid-template-columns:1fr 1fr;gap:4px\">");
        for (int i = 0; i < items.length; i++) {
            String radius = items.length <= 2 ? (i == 0 ? "20px 6px 6px 20px" : "6px 20px 20px 6px")
                    : i == 0 ? "20px 6px 6px 6px" : i == 1 ? "6px 20px 6px 6px" : i == items.length - 2 ? "6px 6px 6px 20px" : i == items.length - 1 ? "6px 6px 20px 6px" : "6px";
            out.append("<div style=\"background:var(--bg);border-radius:").append(radius).append(";padding:12px 14px;min-width:0\"><div style=\"font-size:11.5px;font-weight:600;letter-spacing:.4px;color:var(--onv)\">")
                    .append(escape(items[i][0])).append("</div><div style=\"font-size:17px;line-height:24px;font-weight:700;font-variation-settings:'wdth' 110;white-space:nowrap;overflow:hidden;text-overflow:ellipsis\" title=\"")
                    .append(escape(items[i][1])).append("\">").append(escape(items[i][1])).append("</div></div>");
        }
        return out.append("</div>").toString();
    }

    private static String alertRow(int i, int n, String title, String details, String icon, boolean good) {
        return "<div style=\"display:flex;align-items:center;gap:12px;padding:12px 14px;border-radius:" + M3.stackRadius(i, n) + ";background:" + (good ? "var(--okc)" : "var(--warnc)")
                + ";color:" + (good ? "var(--onokc)" : "var(--onwarnc)") + "\"><span class=\"material-symbols-rounded\" style=\"font-variation-settings:'FILL' 1\">" + icon
                + "</span><div style=\"min-width:0\"><div style=\"font-weight:650\">" + escape(title) + "</div><div style=\"font-size:13px;opacity:.85;overflow-wrap:anywhere\">" + escape(details) + "</div></div></div>";
    }

    private static String profilerWarning(StatsCollector.StatsSample latest, double minTps, double maxMspt, double ramPct) {
        if ((minTps > 0.0d && minTps < 18.0d) || maxMspt > 55.0d || ramPct >= 85.0d) {
            return alertRow(0, 1, "Profiler warning", "Lag or memory pressure was detected in the retained samples.", "warning", false);
        }
        return alertRow(0, 1, "No retained lag warnings", "TPS, MSPT, CPU, and RAM history look calm so far.", "check_circle", true);
    }

    private static String bar(String label, int percent, String color) {
        int clamped = Math.max(0, Math.min(100, percent));
        return "<div><div style=\"display:flex;justify-content:space-between;font-size:12px;font-weight:600;color:var(--onv);margin-bottom:6px\"><span>" + escape(label)
                + "</span><span style=\"font-family:'JetBrains Mono',monospace\">" + clamped + "%</span></div><div style=\"height:8px;border-radius:4px;background:var(--sch);overflow:hidden\">"
                + "<div data-mt-bar=\"" + clamped + "\" style=\"height:100%;width:100%;border-radius:4px;background:" + color + ";transform:scaleX(0);transform-origin:left;transition:transform .6s cubic-bezier(.2,0,0,1)\"></div></div></div>";
    }

    private static String emptyRow(String text) {
        return "<div style=\"padding:20px 16px;border-radius:20px;background:var(--bg);text-align:center;font-size:13px;color:var(--onv)\">" + escape(text) + "</div>";
    }

    private static String scheduleOption(int value, int current, String label) {
        return "<option value=\"" + value + "\"" + (value == current ? " selected" : "") + ">" + escape(label) + "</option>";
    }

    private static double average(List<Double> values) {
        double sum = 0.0d;
        int count = 0;
        for (Double value : values) {
            if (value != null && Double.isFinite(value) && value > 0.0d) {
                sum += value;
                count++;
            }
        }
        return count == 0 ? 0.0d : sum / count;
    }

    private static int percent(int value, int total) {
        return total <= 0 ? 0 : Math.max(0, Math.min(100, (int) Math.round(value * 100.0d / total)));
    }

    private static String duration(long millis) {
        if (millis <= 0L) {
            return "Learning";
        }
        long minutes = Math.max(1L, millis / 60_000L);
        long hours = minutes / 60L;
        return hours <= 0L ? minutes + "m" : hours + "h " + (minutes % 60L) + "m";
    }

    private static long modifiedMillis(Path path) {
        try {
            return Files.getLastModifiedTime(path).toMillis();
        } catch (IOException ignored) {
            return 0L;
        }
    }

    private static String modified(Path path) {
        long millis = modifiedMillis(path);
        if (millis <= 0L) {
            return "Unknown";
        }
        return DATE_TIME.format(LocalDateTime.ofInstant(Instant.ofEpochMilli(millis), ZoneId.systemDefault()));
    }

    private static String formatOne(double value) {
        return new DecimalFormat("0.0").format(value);
    }

    private static String script() {
        return "<script>(function(){requestAnimationFrame(function(){requestAnimationFrame(function(){[].forEach.call(document.querySelectorAll('[data-mt-bar]'),function(b){b.style.transform='scaleX('+(+b.getAttribute('data-mt-bar')/100)+')';});});});\n"
                + "var bk=document.getElementById('mt-backup');function busy(on){if(bk)m3.busy(bk,on);}busy(m3.isBackingUp());m3.pageOn('m3:backup',function(e){var run=e.detail&&e.detail.running;busy(run);if(!run)m3.reload();});\n"
                + "var up=document.getElementById('maintenance-plugin-upload');if(up)up.addEventListener('change',function(){var f=up.files&&up.files[0];if(!f)return;if(!String(f.name).toLowerCase().endsWith('.jar')){m3.toast('Only .jar files allowed',{error:true});up.value='';return;}\n"
                + "var fd=new FormData();fd.append('file',f);m3.toast('Uploading '+f.name+'…');fetch(m3.url('/api/upload/plugin'),{method:'POST',body:fd,credentials:'same-origin'}).then(function(r){return r.json();}).then(function(d){if(d.success){m3.toast('Uploaded '+f.name+' — restart to load');m3.reload();}else{m3.toast('Error: '+(d.error||'Upload failed'),{error:true});}}).catch(function(){m3.toast('Upload failed',{error:true});}).then(function(){up.value='';});});\n"
                + "})();</script>";
    }

    private static String escape(String text) {
        if (text == null) {
            return "";
        }
        return text.replace("&", "&amp;")
                .replace("<", "&lt;")
                .replace(">", "&gt;")
                .replace("\"", "&quot;").replace("'", "&#39;");
    }

    private record CrashReport(String fileName, String modified, String cause, String fix) {
    }
}
