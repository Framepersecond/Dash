package dash.web;

import dash.data.IntelligenceManager;

import java.net.URLDecoder;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * Intelligence screen of the "Dash M3 Expressive v2" design: hero, live metrics, workspace tabs, a featured
 * insight and expandable tool cards that open the full workflows. Shared by all Dash platforms.
 */
public final class IntelligencePage {
    private static final DateTimeFormatter DATE_TIME = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm")
            .withZone(ZoneId.systemDefault());
    private static final Set<String> TABS = Set.of("lab", "change", "players", "policy", "supply",
            "reliability", "response");
    /** Design ITABS: id, icon, label. */
    private static final String[][] TAB_LIST = {
            {"lab", "science", "Investigate"}, {"change", "history", "Changes"}, {"players", "diversity_3", "Player care"},
            {"policy", "policy", "Policies"}, {"supply", "deployed_code", "Software"}, {"reliability", "monitor_heart", "Reliability"},
            {"response", "emergency", "Incidents"}};
    /** Card counter so tool shapes/palettes cycle like the design's shape(i)/TC[i % 3]. */
    private static final ThreadLocal<int[]> CARD_INDEX = ThreadLocal.withInitial(() -> new int[1]);

    private IntelligencePage() {
    }

    public static String render(IntelligenceManager manager, String message, String rawQuery, boolean canWrite,
            boolean canManageUsers, String actor, long serverId, List<ServerOption> servers,
            RuntimeMetrics metrics, List<IntelligenceManager.SearchHit> searchOverride,
            List<IntelligenceManager.PlayerIdentity> identityOverride) {
        return render(manager, manager, message, rawQuery, canWrite, canManageUsers, actor, serverId, servers,
                metrics, searchOverride, identityOverride);
    }

    public static String render(IntelligenceManager manager, IntelligenceManager accessManager, String message,
            String rawQuery, boolean canWrite, boolean canManageUsers, String actor, long serverId,
            List<ServerOption> servers, RuntimeMetrics metrics,
            List<IntelligenceManager.SearchHit> searchOverride,
            List<IntelligenceManager.PlayerIdentity> identityOverride) {
        IntelligenceManager access = accessManager == null ? manager : accessManager;
        Map<String, String> query = parseQuery(rawQuery);
        String requestedTab = query.get("tab");
        String tab = requestedTab != null && TABS.contains(requestedTab) ? requestedTab : "lab";
        RuntimeMetrics live = metrics == null ? RuntimeMetrics.offline() : metrics;
        List<ServerOption> availableServers = servers == null ? List.of() : List.copyOf(servers);
        IntelligenceManager.ServiceLevel service = manager.serviceLevel();
        long openCases = manager.supportCases("open", "", 300).size();
        long pendingApprovals = manager.approvals(300).stream().filter(row -> "pending".equals(row.status())).count();
        CARD_INDEX.get()[0] = 0;

        String content = styles()
                + "<div data-screen-label=\"Intelligence\" class=\"intel-main\" style=\"display:flex;flex-direction:column;gap:16px\">"
                + AutopilotUi.hero()
                + header(serverId, availableServers, tab, live)
                + metrics(live, service, openCases, pendingApprovals)
                + tabs(tab, serverId)
                + featured(manager, tab, live, service, openCases, pendingApprovals)
                + "<section class='intel-workspace' data-intel-tab='" + tab + "' data-autoopen='" + esc(autoOpen(tab, query)) + "'>"
                + switch (tab) {
                    case "change" -> changePanel(manager, query, canWrite, serverId, live);
                    case "players" -> playersPanel(manager, query, canWrite, serverId, identityOverride);
                    case "policy" -> policyPanel(manager, access, query, canWrite, canManageUsers, serverId);
                    case "supply" -> supplyPanel(manager, query, serverId, searchOverride);
                    case "reliability" -> reliabilityPanel(manager, canWrite, serverId, live);
                    case "response" -> responsePanel(manager, canWrite, serverId);
                    default -> labPanel(manager, query, canWrite, serverId);
                }
                + "</section></div>"
                + script();
        return HtmlTemplate.page("Intelligence Center", "/intelligence", content);
    }

    /** Tool cards opened automatically because the query targets them (search results, selections). */
    private static String autoOpen(String tab, Map<String, String> query) {
        List<String> open = new ArrayList<>();
        if ("lab".equals(tab) && notBlank(query.get("backup"))) open.add("backup-content-explorer");
        if ("change".equals(tab) && notBlank(query.get("snapshot"))) open.add("state-time-machine");
        if ("players".equals(tab) && notBlank(query.get("player"))) {
            open.add("cross-server-player-identity");
            open.add("player-journey-replay");
            open.add("player-experience-score");
        }
        if ("players".equals(tab) && notBlank(query.get("support_status"))) open.add("support-appeals-inbox");
        if ("policy".equals(tab) && notBlank(query.get("config"))) open.add("config-schema-assistant");
        if ("supply".equals(tab) && notBlank(query.get("q"))) open.add("fleet-universal-search");
        return String.join(",", open);
    }

    private static boolean notBlank(String value) {
        return value != null && !value.isBlank();
    }

    public static String renderPublicStatus(IntelligenceManager.PublicStatus status, String serverName,
            long selectedServer, List<ServerOption> servers) {
        String displayName = serverName == null || serverName.isBlank() ? "Dash" : serverName.trim();
        String initial = displayName.substring(0, 1).toUpperCase(Locale.ROOT);
        IntelligenceManager.PublicStatus safe = status == null
                ? new IntelligenceManager.PublicStatus("operational", List.of(), List.of(), System.currentTimeMillis())
                : status;
        StringBuilder components = new StringBuilder();
        int n = Math.max(1, safe.components().size());
        int i = 0;
        for (IntelligenceManager.StatusComponent component : safe.components()) {
            components.append("<li style='border-radius:").append(M3.stackRadius(i++, n)).append("'><span class='status-dot status-").append(cssToken(component.status()))
                    .append("'></span><span><strong>").append(esc(component.component())).append("</strong><small>")
                    .append(esc(component.message())).append("</small></span><b class='chip status-").append(cssToken(component.status())).append("'>")
                    .append(esc(human(component.status()))).append("</b></li>");
        }
        if (components.isEmpty()) components.append("<li style='border-radius:20px'><span class='status-dot status-operational'></span><span><strong>Service</strong><small>No component notices.</small></span><b class='chip status-operational'>Operational</b></li>");

        StringBuilder incidents = new StringBuilder();
        for (IntelligenceManager.PublicIncident incident : safe.incidents()) {
            incidents.append("<article><div><span class='incident-severity severity-")
                    .append(cssToken(incident.severity())).append("'>").append(esc(human(incident.severity())))
                    .append("</span><time>").append(time(incident.startedAt())).append("</time></div><h2>")
                    .append(esc(incident.title())).append("</h2><p>").append(esc(incident.message()))
                    .append("</p><small>").append("closed".equals(incident.status()) ? "Resolved " + time(incident.resolvedAt()) : "Monitoring in progress")
                    .append("</small></article>");
        }
        if (incidents.isEmpty()) incidents.append("<div class='empty'><span class='material-symbols-rounded'>verified</span>No published incidents.</div>");

        String selector = publicServerSelector(selectedServer, servers);
        String overall = cssToken(safe.overall());
        String heroIcon = switch (overall) {
            case "major-outage" -> "error";
            case "partial-outage", "degraded" -> "warning";
            case "maintenance" -> "construction";
            default -> "check_circle";
        };
        return "<!doctype html><html lang='en'><head><meta charset='utf-8'><meta name='viewport' content='width=device-width,initial-scale=1'>"
                + "<meta name='color-scheme' content='dark light'><title>" + esc(displayName) + " status</title>"
                + "<link rel='preconnect' href='https://fonts.googleapis.com'><link href='https://fonts.googleapis.com/css2?family=Roboto+Flex:opsz,wdth,wght@8..144,25..151,100..1000&display=swap' rel='stylesheet'>"
                + "<link href='https://fonts.googleapis.com/css2?family=Material+Symbols+Rounded:opsz,wght,FILL,GRAD@20..48,100..700,0..1,-50..200&display=block' rel='stylesheet'>"
                + publicStyles() + "</head><body><main><header><div class='brand'><span class='mark'><svg width='40' height='40' viewBox='0 0 40 40'><path d='" + M3.polar(9, .075, 40)
                + "'/></svg><b>" + esc(initial) + "</b></span><strong>" + esc(displayName) + " Status</strong></div>"
                + selector + "</header><section role='status' class='hero status-" + overall + "'><svg class='hero-shape' width='320' height='320' viewBox='0 0 320 320'><path d='" + M3.polar(12, .05, 320)
                + "'/></svg><div class='pulse'><span class='material-symbols-rounded' aria-hidden='true'>" + heroIcon + "</span></div><div class='hero-text'><p>"
                + esc(displayName) + "</p><h1>" + esc(human(safe.overall())) + "</h1>"
                + (safe.headline() == null || safe.headline().isBlank() ? "" : "<div class='headline'>" + esc(safe.headline()) + "</div>")
                + "<small>Updated " + time(safe.generatedAt()) + "</small></div></section>" + publicNotices(safe) + "<section class='layout'><div><h2 class='section-title'>Components</h2><ul class='components'>"
                + components + "</ul></div><div><h2 class='section-title'>Incident history</h2><div class='incidents'>"
                + incidents + "</div></div></section><footer>Live operational status · powered by Dash</footer></main></body></html>";
    }

    private static String publicNotices(IntelligenceManager.PublicStatus status) {
        if (status.notices() == null || status.notices().isEmpty()) return "";
        StringBuilder out = new StringBuilder("<section class='notices'><h2 class='section-title'>Status updates</h2><div class='incidents'>");
        int shown = 0;
        for (IntelligenceManager.StatusNotice notice : status.notices()) {
            if (shown++ >= 10) break;
            out.append("<article><div><span class='chip status-").append(cssToken(notice.status())).append("'>").append(esc(human(notice.status())))
                    .append("</span><time>").append(time(notice.createdAt())).append("</time></div><h2>").append(esc(notice.title())).append("</h2>")
                    .append(notice.message().isBlank() ? "" : "<p>" + esc(notice.message()) + "</p>").append("</article>");
        }
        return out.append("</div></section>").toString();
    }

    public static String renderUnavailable(String incident) {
        String reference = clean(incident, 32, "unknown");
        String content = styles()
                + "<div data-screen-label=\"Intelligence\" class=\"intel-main\" style=\"display:flex;flex-direction:column;gap:16px\">"
                + "<section style=\"background:var(--tc);color:var(--otc);border-radius:48px 16px 48px 48px;padding:24px 28px;display:flex;flex-direction:column;gap:6px;position:relative;overflow:hidden\">"
                + M3.shapeSvg(1, 220, "var(--t)", "position:absolute;right:-50px;top:-70px;opacity:.3;pointer-events:none")
                + "<div style=\"display:flex;align-items:center;gap:6px;font-size:13px;font-weight:700;letter-spacing:.4px;position:relative\"><span class=\"material-symbols-rounded\" style=\"font-size:18px\">neurology</span>INTELLIGENCE CENTER</div>"
                + "<div style=\"font-size:28px;line-height:36px;font-weight:700;font-variation-settings:'wdth' 115;position:relative\">Intelligence is recovering</div>"
                + "<div style=\"font-size:15px;line-height:22px;position:relative\">The dashboard caught an unexpected data condition instead of dropping the connection.</div></section>"
                + "<div style=\"display:flex;align-items:center;gap:12px;padding:16px 20px;border-radius:24px;background:var(--warnc);color:var(--onwarnc)\" role=\"alert\"><span class=\"material-symbols-rounded\">warning</span><span>Reload this page once. If it persists, search the server log for incident <b>"
                + esc(reference) + "</b>.</span></div></div>";
        return HtmlTemplate.page("Intelligence Center", "/intelligence", content);
    }

    private static String header(long serverId, List<ServerOption> servers, String tab, RuntimeMetrics metrics) {
        String selector = serverSelector(serverId, servers, tab);
        if (selector.isEmpty()) {
            selector = "<span style=\"height:40px;padding:0 16px;border-radius:20px;background:var(--bg);color:var(--on);display:flex;align-items:center;gap:6px;font-weight:600\"><span class=\"material-symbols-rounded\" style=\"font-size:18px\">dns</span>"
                    + esc(HtmlTemplate.serverLabel()) + "</span>";
        }
        boolean online = metrics.online();
        return "<section style=\"background:var(--tc);color:var(--otc);border-radius:48px 16px 48px 48px;padding:24px 28px;display:flex;align-items:center;gap:20px;flex-wrap:wrap;position:relative;overflow:hidden\">"
                + M3.shapeSvg(1, 220, "var(--t)", "position:absolute;right:-50px;top:-70px;opacity:.3;pointer-events:none")
                + "<div style=\"flex:1 1 280px;position:relative\"><div style=\"display:flex;align-items:center;gap:6px;font-size:13px;font-weight:700;letter-spacing:.4px\"><span class=\"material-symbols-rounded\" style=\"font-size:18px\">neurology</span>INTELLIGENCE CENTER</div>"
                + "<div style=\"font-size:28px;line-height:36px;font-weight:700;font-variation-settings:'wdth' 115;margin-top:6px;text-wrap:pretty\">Diagnose, guard changes and recover — with evidence.</div></div>"
                + "<div style=\"display:flex;gap:8px;flex-wrap:wrap;position:relative\">" + selector
                + "<a href='/status" + (serverId > 0 ? "?id=" + serverId : "") + "' target='_blank' rel='noopener' class=\"m3b\" style=\"height:40px;padding:0 16px;border:1px solid var(--otc);border-radius:20px;background:transparent;color:var(--otc);display:flex;align-items:center;gap:6px;font-weight:600;cursor:pointer\"><span class=\"material-symbols-rounded\" style=\"font-size:18px\">public</span>Public status</a>"
                + "<span style=\"height:40px;padding:0 16px;border-radius:20px;background:" + (online ? "var(--okc)" : "var(--ec)") + ";color:" + (online ? "var(--onokc)" : "var(--oec)")
                + ";display:flex;align-items:center;gap:8px;font-weight:700\"><span style=\"width:8px;height:8px;border-radius:4px;background:" + (online ? "var(--ok)" : "var(--e)") + "\"></span>"
                + (online ? "Live" : "Offline") + "</span></div></section>";
    }

    private static String metrics(RuntimeMetrics metrics, IntelligenceManager.ServiceLevel service,
            long openCases, long pendingApprovals) {
        String serviceValue = service.samples() == 0 ? "Learning" : format(service.availabilityPercent(), 2) + "%";
        return "<div class='intel-metrics' style=\"display:grid;grid-template-columns:repeat(auto-fit,minmax(min(170px,100%),1fr));gap:8px\" aria-label='Current intelligence metrics'>"
                + metric("TPS", format(metrics.tps(), 1), "speed", metrics.tps() >= 18)
                + metric("Players", Integer.toString(metrics.players()), "groups", true)
                + metric("30-day availability", serviceValue, "monitoring", "meeting".equals(service.status()))
                + metric("Open support", Long.toString(openCases), "support_agent", openCases == 0)
                + metric("Pending approvals", Long.toString(pendingApprovals), "approval", pendingApprovals == 0)
                + "</div>";
    }

    private static String metric(String label, String value, String icon, boolean good) {
        return "<div title=\"" + esc(metricHelp(label)) + "\" style=\"background:var(--scl);border-radius:24px;padding:16px;display:flex;align-items:center;gap:12px;min-width:0\">"
                + "<span style=\"width:44px;height:44px;border-radius:14px;background:" + (good ? "var(--okc)" : "var(--warnc)") + ";color:" + (good ? "var(--onokc)" : "var(--onwarnc)")
                + ";display:grid;place-items:center;flex:none\"><span class=\"material-symbols-rounded\">" + icon + "</span></span>"
                + "<div style=\"min-width:0\"><div style=\"font-size:12px;color:var(--onv);white-space:nowrap;overflow:hidden;text-overflow:ellipsis\">" + esc(label)
                + "</div><div style=\"font-size:22px;line-height:28px;font-weight:750;font-variation-settings:'wdth' 115;white-space:nowrap;overflow:hidden;text-overflow:ellipsis\">" + esc(value) + "</div></div></div>";
    }

    private static String metricHelp(String label) {
        return switch (label) {
            case "TPS" -> "Current server ticks per second. Values near 20 indicate healthy game-loop performance.";
            case "Players" -> "Players currently connected to this server.";
            case "30-day availability" -> "Observed service availability calculated from Dash health samples during the last 30 days.";
            case "Open support" -> "Support cases that still need an operator response or resolution.";
            case "Pending approvals" -> "Protected changes waiting for an authorized operator to approve or reject them.";
            default -> "Current value collected by Dash for this workspace.";
        };
    }

    private static String tabs(String active, long serverId) {
        StringBuilder html = new StringBuilder("<nav aria-label='Intelligence workspaces' style=\"display:flex;gap:8px;overflow-x:auto;padding-bottom:2px\">");
        for (String[] t : TAB_LIST) {
            boolean on = t[0].equals(active);
            html.append("<a href='").append(tabUrl(t[0], serverId)).append("' data-m3-soft class=\"m3b intel-tab\"").append(on ? " aria-current=\"page\"" : "")
                    .append(" style=\"height:40px;padding:0 16px;border:1px solid ").append(on ? "var(--sc2)" : "var(--olv)").append(";border-radius:").append(on ? "12px" : "20px")
                    .append(";background:").append(on ? "var(--sc2)" : "transparent").append(";color:").append(on ? "var(--osc2)" : "var(--onv)")
                    .append(";font-weight:600;cursor:pointer;display:flex;align-items:center;gap:6px;white-space:nowrap;flex:none;box-sizing:border-box\"><span class=\"material-symbols-rounded\" style=\"font-size:18px\">")
                    .append(on ? "check" : t[1]).append("</span>").append(t[2]).append("</a>");
        }
        return html.append("</nav>").toString();
    }

    /** Design "featured" card: the most important real signal of the active workspace. */
    private static String featured(IntelligenceManager manager, String tab, RuntimeMetrics live,
            IntelligenceManager.ServiceLevel service, long openCases, long pendingApprovals) {
        String kicker, title, body, cta, icon, tool;
        switch (tab) {
            case "change" -> {
                IntelligenceManager.PerformanceRegression r = manager.performanceRegression();
                kicker = "PERFORMANCE REGRESSION RADAR";
                title = human(r.status()) + " · " + r.samples() + (r.samples() == 1 ? " sample" : " samples");
                body = r.message();
                cta = "Open radar"; icon = "radar"; tool = "performance-regression-radar";
            }
            case "players" -> {
                List<IntelligenceManager.SupportCase> open = manager.supportCases("open", "", 50);
                kicker = "SUPPORT & APPEALS";
                title = openCases == 0 ? "No conversation is waiting for a reply" : openCases + (openCases == 1 ? " conversation needs a reply" : " conversations need a reply");
                body = open.isEmpty() ? "New support cases and appeals appear here as soon as they are opened."
                        : "Oldest open case: " + open.get(open.size() - 1).subject() + " (" + open.get(open.size() - 1).player() + ").";
                cta = "Open inbox"; icon = "inbox"; tool = "support-appeals-inbox";
            }
            case "policy" -> {
                List<IntelligenceManager.Approval> pending = manager.approvals(50).stream().filter(a -> "pending".equals(a.status())).toList();
                kicker = "DUAL CONTROL";
                title = pendingApprovals == 0 ? "No action is waiting for approval" : pendingApprovals + (pendingApprovals == 1 ? " action waiting for approval" : " actions waiting for approval");
                body = pending.isEmpty() ? "Guarded actions that need a second operator are listed here with their exact payload."
                        : pending.get(0).requestedBy() + " requested " + pending.get(0).action() + ".";
                cta = "Review requests"; icon = "approval"; tool = "dual-control-actions";
            }
            case "supply" -> {
                List<IntelligenceManager.SupplyArtifact> artifacts = manager.supplyChain();
                long risky = artifacts.stream().filter(a -> !a.warnings().isEmpty()).count();
                kicker = "SUPPLY CHAIN";
                title = artifacts.isEmpty() ? "No runtime artifacts found" : risky == 0 ? "All " + artifacts.size() + " artifacts verified" : risky + " of " + artifacts.size() + " artifacts need review";
                body = "Every JAR is fingerprinted, its readable content verified and native or executable payloads flagged.";
                cta = "View report"; icon = "verified"; tool = "supply-chain-center";
            }
            case "reliability" -> {
                kicker = "SERVICE LEVEL";
                title = service.samples() == 0 ? "Learning your service level" : format(service.availabilityPercent(), 2) + "% over 30 days";
                body = service.samples() + " samples · average " + format(service.averageTps(), 1) + " TPS, " + format(service.averageMspt(), 1) + " MSPT · status " + human(service.status()) + ".";
                cta = "Open dashboard"; icon = "monitoring"; tool = "service-level-dashboard";
            }
            case "response" -> {
                long rooms = manager.warRooms(40).stream().filter(r -> "open".equals(r.status())).count();
                IntelligenceManager.PublicStatus status = manager.publicStatus();
                kicker = "WAR ROOM";
                title = rooms == 0 ? "No active incidents" : rooms + (rooms == 1 ? " incident in progress" : " incidents in progress");
                body = "Your public status page shows: " + human(status.overall()) + ".";
                cta = rooms == 0 ? "Open status page" : "Open war room"; icon = rooms == 0 ? "podcasts" : "emergency_home";
                tool = rooms == 0 ? "public-status-page" : "operator-war-room";
            }
            default -> {
                IntelligenceManager.RootCauseReport rc = manager.rootCauseReport();
                kicker = "ROOT CAUSE EXPLORER";
                title = rc.summary();
                body = !rc.recommendations().isEmpty() ? rc.recommendations().get(0) : !rc.evidence().isEmpty() ? rc.evidence().get(0) : "No failure signature in the current window.";
                cta = "Open explorer"; icon = "troubleshoot"; tool = "root-cause-explorer";
            }
        }
        return "<section style=\"background:var(--pc);color:var(--opc);border-radius:32px;padding:24px;display:flex;gap:24px;flex-wrap:wrap;align-items:center\">"
                + "<div style=\"flex:1 1 300px;display:flex;flex-direction:column;gap:8px;min-width:0\"><span style=\"font-size:12px;font-weight:700;letter-spacing:.6px\">" + esc(kicker)
                + "</span><span style=\"font-size:24px;line-height:32px;font-weight:700;font-variation-settings:'wdth' 112;text-wrap:pretty;overflow-wrap:anywhere\">" + esc(title)
                + "</span><span style=\"font-size:15px;line-height:22px;text-wrap:pretty;overflow-wrap:anywhere\">" + esc(body) + "</span></div>"
                + "<div style=\"display:flex;gap:8px;flex-wrap:wrap\"><button type=\"button\" data-open-tool=\"" + tool + "\" style=\"height:48px;padding:0 20px;border:0;border-radius:24px;background:var(--p);color:var(--op);font-size:15px;font-weight:600;cursor:pointer;display:flex;align-items:center;gap:8px\"><span class=\"material-symbols-rounded\" style=\"font-size:20px\">"
                + icon + "</span>" + esc(cta) + "</button></div></section>";
    }

    private static String labPanel(IntelligenceManager manager, Map<String, String> query, boolean canWrite,
            long serverId) {
        IntelligenceManager.RootCauseReport rootCause = manager.rootCauseReport();
        List<IntelligenceManager.ShadowLab> labs = manager.shadowLabs(8);
        List<String> artifacts = manager.artifactNames();
        List<IntelligenceManager.SafeModeItem> safeMode = manager.safeModeItems(20);
        List<String> backups = manager.backupCandidates();
        String selectedBackup = clean(query.get("backup"), 180, "");
        if (!backups.contains(selectedBackup)) selectedBackup = "";
        IntelligenceManager.BackupView backup = selectedBackup.isBlank() ? null
                : manager.browseBackup(selectedBackup, query.get("backup_q"), 120);
        long quarantined = safeMode.stream().filter(row -> row.restoredAt() == 0).count();

        return "<div class='intel-grid'>"
                + card("Shadow Boot Lab", "science", "Boot this server in an isolated loopback workspace before a risky rollout.",
                        labs.size() + (labs.size() == 1 ? " lab" : " labs"),
                        (canWrite ? actionButton("intel_shadow_start", "lab", serverId, "science", "Run isolated boot", "primary") : readOnly())
                                + shadowRows(labs))
                + card("Root Cause Explorer", "troubleshoot", "Correlates current failure signatures with recent configuration and artifact changes.",
                        human(rootCause.severity()),
                        "<div class='intel-verdict verdict-" + cssToken(rootCause.severity()) + "'><strong>"
                                + esc(rootCause.summary()) + "</strong><span>" + esc(human(rootCause.severity())) + "</span></div>"
                                + evidence(rootCause.evidence(), "Evidence") + evidence(rootCause.recommendations(), "Recommended next steps"))
                + card("Guided Safe Mode", "health_and_safety", dash.web.Words.pick("Quarantine one plugin or mod, test safely, then restore it without path ambiguity.", "Quarantine one mod, test safely, then restore it without path ambiguity."),
                        quarantined == 0 ? "Ready" : quarantined + " quarantined",
                        safeModeForm(artifacts, canWrite, serverId) + quarantineRows(safeMode, canWrite, serverId))
                + card("Backup Content Explorer", "folder_zip", "Inspect archive contents and restore only the selected verified file.",
                        backups.size() + (backups.size() == 1 ? " backup" : " backups"),
                        backupExplorer(backups, selectedBackup, backup, query.get("backup_q"), canWrite, serverId))
                + "</div>";
    }

    private static String changePanel(IntelligenceManager manager, Map<String, String> query, boolean canWrite,
            long serverId, RuntimeMetrics metrics) {
        List<IntelligenceManager.StateSnapshot> snapshots = manager.stateSnapshots(20);
        String selected = clean(query.get("snapshot"), 80, snapshots.isEmpty() ? "" : snapshots.get(0).id());
        IntelligenceManager.StateDiff diff = selected.isBlank()
                ? new IntelligenceManager.StateDiff(false, 0, 0, 0, List.of("Capture a snapshot to begin."))
                : manager.diffState(selected);
        IntelligenceManager.PerformanceRegression regression = manager.performanceRegression();
        IntelligenceManager.DependencyGraph graph = manager.dependencyGraph();
        IntelligenceManager.MaintenanceWindow window = manager.maintenanceWindow();
        return "<div class='intel-grid'>"
                + card("State Time Machine", "history", "Capture, compare and transactionally restore exact configuration and runtime state with automatic rollback.",
                        snapshots.size() + (snapshots.size() == 1 ? " snapshot" : " snapshots"),
                        stateMachine(snapshots, selected, diff, canWrite, serverId))
                + card("Performance Regression Radar", "radar", "Compares live performance with a named pre-change baseline.",
                        human(regression.status()),
                        performanceRadar(regression, metrics, canWrite, serverId))
                + card("Dependency & Impact Map", "account_tree", "Reads loader metadata to show required, optional and missing dependencies.",
                        graph.edges().size() + (graph.edges().size() == 1 ? " edge" : " edges"),
                        dependencyMap(graph))
                + card("Adaptive Maintenance Window", "event_available", "Learns the quietest hour from sixty days of actual player joins.",
                        human(window.day()).substring(0, Math.min(3, human(window.day()).length())) + " " + pad(window.hour()) + ":00",
                        "<div class='intel-big-value'><strong>" + esc(human(window.day())) + " " + pad(window.hour())
                                + ":00</strong><span>" + percent(window.confidence()) + " confidence</span></div><p class='intel-note'>"
                                + esc(window.message()) + "</p><div class='intel-progress'><i style='width:"
                                + (int) Math.round(window.confidence() * 100) + "%'></i></div><p class='intel-note'><a href='/restart-schedule'>Plan a restart in this window</a></p>")
                + card("Lag detective", "troubleshoot", "Collects evidence while the server lags and ranks the suspects (read-only for the Autopilot).",
                        "Open", lagDetectiveBody())
                + "</div>";
    }

    /** Link and the headline of the newest lag diagnosis; read-only, the Autopilot is not changed by it. */
    private static String lagDetectiveBody() {
        dash.lag.LagDetective detective = dash.lag.LagDetective.Holder.current();
        java.util.Optional<dash.lag.LagDiagnosis> latest = detective == null ? java.util.Optional.empty() : detective.latest();
        return "<p class='intel-note'>" + (latest.isPresent() ? esc(latest.get().headline()) : "No diagnosis has been run yet.")
                + "</p><p class='intel-note'><a href='/lag-detective'>Why is it lagging now?</a></p>";
    }

    private static String playersPanel(IntelligenceManager manager, Map<String, String> query, boolean canWrite,
            long serverId, List<IntelligenceManager.PlayerIdentity> identityOverride) {
        String player = clean(query.get("player"), 64, "");
        List<IntelligenceManager.PlayerIdentity> identities = identityOverride != null ? identityOverride
                : player.isBlank() ? List.of() : manager.searchPlayerIdentities(player, 50);
        IntelligenceManager.PlayerJourney journey = player.isBlank() ? null : manager.playerJourney(player, 120);
        IntelligenceManager.ExperienceScore experience = player.isBlank() ? null : manager.playerExperience(player);
        List<IntelligenceManager.SupportCase> support = manager.supportCases(query.get("support_status"), "", 80);
        long open = support.stream().filter(c -> "open".equals(c.status())).count();
        return "<div class='intel-grid'>"
                + card("Cross-Server Player Identity", "badge", "Find a player by name or UUID and see one stable identity across the fleet.",
                        player.isBlank() ? "Search" : identities.size() + (identities.size() == 1 ? " match" : " matches"),
                        playerSearch(player, identities, serverId))
                + card("Player Journey Replay", "route", "Reconstructs sessions, staff notes, Guardian activity and support touchpoints.",
                        journey == null ? "Pick a player" : journey.events().size() + " events",
                        journey == null ? empty("Search for a player to build their journey.") : journey(journey))
                + card("Player Experience Score", "sentiment_satisfied", "Turns abrupt sessions, short visits and related errors into a clear service signal.",
                        experience == null ? "Pick a player" : experience.score() + " / 100",
                        experience == null ? empty("Search for a player to calculate experience quality.") : experience(experience))
                + card("Support & Appeals Inbox", "inbox", "Own support, appeals and player-visible replies through a complete workflow.",
                        open + " open",
                        supportInbox(support, canWrite, serverId))
                + "</div>";
    }

    private static String policyPanel(IntelligenceManager manager, IntelligenceManager accessManager,
            Map<String, String> query, boolean canWrite, boolean canManageUsers, long serverId) {
        List<IntelligenceManager.Guardrail> guardrails = manager.guardrails();
        List<IntelligenceManager.TemporaryGrant> grants = accessManager.temporaryGrants(false);
        List<IntelligenceManager.Approval> approvals = manager.approvals(80);
        IntelligenceManager.RetentionPolicy retention = manager.retentionPolicy();
        IntelligenceManager.RetentionPreview preview = manager.retentionPreview();
        List<String> configs = manager.configCandidates();
        String selectedConfig = clean(query.get("config"), 500, configs.isEmpty() ? "" : configs.get(0));
        IntelligenceManager.ConfigDocument config = selectedConfig.isBlank() ? null : manager.inspectConfig(selectedConfig);
        long now = System.currentTimeMillis();
        long activeGrants = grants.stream().filter(g -> g.revokedAt() == 0 && g.expiresAt() > now).count();
        long pending = approvals.stream().filter(a -> "pending".equals(a.status())).count();
        return "<div class='intel-grid'>"
                + card("Action Guardrails", "gpp_good", "Block unsafe mutations by player count, backup age, quiet hours, reason or second approval.",
                        guardrails.size() + (guardrails.size() == 1 ? " rule" : " rules"),
                        guardrailEditor(guardrails, canWrite, serverId))
                + card("Just-in-Time Staff Access", "key", "Grant a narrow permission for a bounded period and revoke it immediately.",
                        activeGrants + " active",
                        accessGrants(grants, canWrite && canManageUsers, serverId))
                + card("Dual-Control Actions", "how_to_reg", "A second operator approves the exact action payload; approvals are single-use.",
                        pending + " pending",
                        approvals(approvals, canWrite, serverId))
                + card("Retention Center", "inventory", "Preview and enforce bounded log, crash and backup retention while preserving recovery generations.",
                        retention.logDays() + " days",
                        retention(retention, preview, canWrite, serverId))
                + card("Config Schema Assistant", "data_check", "Inspect inferred scalar types and update supported formats behind an automatic safety snapshot.",
                        configs.size() + (configs.size() == 1 ? " file" : " files"),
                        configAssistant(configs, selectedConfig, config, canWrite, serverId))
                + "</div>";
    }

    private static String supplyPanel(IntelligenceManager manager, Map<String, String> query, long serverId,
            List<IntelligenceManager.SearchHit> searchOverride) {
        List<IntelligenceManager.ResourceAttribution> attribution = manager.resourceAttribution();
        List<IntelligenceManager.SupplyArtifact> supply = manager.supplyChain();
        String search = clean(query.get("q"), 160, "");
        List<IntelligenceManager.SearchHit> hits = searchOverride != null ? searchOverride
                : search.isBlank() ? List.of() : manager.universalSearch(search, 120);
        long risky = supply.stream().filter(a -> !a.warnings().isEmpty()).count();
        return "<div class='intel-grid'>"
                + card("Supply Chain Center", "verified", "Fingerprints every JAR, verifies readable content and flags native or executable payloads.",
                        risky + (risky == 1 ? " risk" : " risks"),
                        supplyChain(supply))
                + card(dash.web.Words.pick("Plugin Resource Attribution", "Mod Resource Attribution"), "pie_chart", "Ranks likely resource impact using artifact inventory and recent warning evidence.",
                        attribution.size() + " " + HtmlTemplate.PLUGINS_WORD.toLowerCase(Locale.ROOT),
                        attribution(attribution))
                + card("Fleet Universal Search", "search", "Search players, support, logs, configuration and runtime artifacts from one query.",
                        search.isBlank() ? "Indexed" : hits.size() + " results",
                        universalSearch(search, hits, serverId))
                + "</div>";
    }

    private static String reliabilityPanel(IntelligenceManager manager, boolean canWrite, long serverId,
            RuntimeMetrics metrics) {
        IntelligenceManager.WorldHealth world = manager.worldHealth();
        IntelligenceManager.StorageReport storage = manager.storageIntelligence();
        IntelligenceManager.ServiceLevel service = manager.serviceLevel();
        return "<div class='intel-grid'>"
                + card("World Health Center", "public", "Validates region headers and chunk locations without loading live world chunks.",
                        human(world.status()), worldHealth(world))
                + card("Storage Intelligence", "hard_drive", "Classifies managed storage, shows volume headroom and previews reclaimable bytes.",
                        bytes(storage.usableBytes()) + " free", storage(storage))
                + card("Service Level Dashboard", "monitoring", "Tracks availability, TPS, MSPT and backup freshness against a thirty-day objective.",
                        service.samples() == 0 ? "Learning" : format(service.availabilityPercent(), 2) + "%",
                        serviceLevel(service, metrics, canWrite, serverId))
                + "</div>";
    }

    private static String responsePanel(IntelligenceManager manager, boolean canWrite, long serverId) {
        List<IntelligenceManager.WarRoom> rooms = manager.warRooms(40);
        IntelligenceManager.PublicStatus status = manager.publicStatus();
        long open = rooms.stream().filter(r -> "open".equals(r.status())).count();
        return "<div class='intel-grid'>"
                + card("Operator War Room", "emergency", "Coordinate ownership, decisions, actions and a publishable incident timeline.",
                        open == 0 ? "None open" : open + " open",
                        warRooms(rooms, canWrite, serverId))
                + card("Public Status Page", "podcasts", "Publish sanitized component health and selected incident updates without exposing the admin panel.",
                        human(status.overall()),
                        statusEditor(status, rooms, canWrite, serverId))
                + "</div>";
    }

    private static String shadowRows(List<IntelligenceManager.ShadowLab> rows) {
        if (rows.isEmpty()) return empty("No isolated startup has been run yet.");
        StringBuilder out = new StringBuilder("<div class='intel-list'>");
        for (IntelligenceManager.ShadowLab row : rows) {
            out.append(row("experiment", row.summary(), human(row.status()), time(row.createdAt()), row.status()));
        }
        return out.append("</div>").toString();
    }

    private static String evidence(List<String> rows, String title) {
        StringBuilder out = new StringBuilder("<div class='intel-evidence'><b>").append(esc(title)).append("</b><ul>");
        if (rows == null || rows.isEmpty()) out.append("<li>No evidence in the current window.</li>");
        else for (String item : rows) out.append("<li>").append(esc(item)).append("</li>");
        return out.append("</ul></div>").toString();
    }

    private static String safeModeForm(List<String> artifacts, boolean canWrite,
            long serverId) {
        if (!canWrite) return readOnly();
        StringBuilder options = new StringBuilder();
        for (String artifact : artifacts) {
            options.append(option(artifact, artifact, false));
        }
        if (options.isEmpty()) options.append("<option value=''>No active artifacts</option>");
        return formStart("intel_safe_quarantine", "lab", serverId, "intel-inline-form")
                + dash.web.Words.pick("<label><span>Plugin or mod</span><select name='artifact' required>", "<label><span>Mod</span><select name='artifact' required>") + options + "</select></label>"
                + submit("shield_lock", "Quarantine for next restart", "danger") + "</form>";
    }

    private static String quarantineRows(List<IntelligenceManager.SafeModeItem> rows, boolean canWrite, long serverId) {
        List<IntelligenceManager.SafeModeItem> active = rows.stream().filter(row -> row.restoredAt() == 0).toList();
        if (active.isEmpty()) return empty("No artifact is currently quarantined.");
        StringBuilder out = new StringBuilder("<div class='intel-list'>");
        for (IntelligenceManager.SafeModeItem item : active) {
            String action = canWrite ? formStart("intel_safe_restore", "lab", serverId, "intel-row-action")
                    + hidden("quarantine_id", item.id()) + submit("restore", "Restore", "quiet") + "</form>" : "";
            out.append("<div class='intel-row'><span class='material-symbols-outlined'>inventory_2</span><div><strong>")
                    .append(esc(item.artifact())).append("</strong><small>Quarantined ").append(time(item.createdAt()))
                    .append(" by ").append(esc(item.actor())).append("</small></div>").append(action).append("</div>");
        }
        return out.append("</div>").toString();
    }

    private static String backupExplorer(List<String> backups, String selected, IntelligenceManager.BackupView view,
            String search, boolean canWrite, long serverId) {
        if (backups.isEmpty()) return empty("No managed ZIP backup is available.");
        StringBuilder options = new StringBuilder();
        for (String backup : backups) options.append(option(backup, backup, backup.equals(selected)));
        String out = "<form method='get' action='/intelligence' class='intel-filter'>" + hidden("tab", "lab")
                + serverHidden(serverId) + "<label><span>Backup</span><select name='backup'>" + options
                + "</select></label><label><span>Find entry</span><input name='backup_q' value='" + esc(search)
                + "' maxlength='160' placeholder='world/datapacks'></label>" + filterButton() + "</form>";
        if (view == null) return out;
        if (canWrite) {
            // Read-only "what would change" comparison of the whole archive with the live files (backup-diff module).
            out += "<div class='intel-inline-form'>" + M3.linkButton("tonal", "difference", "Preview restore",
                    "/backup-diff?backup=" + java.net.URLEncoder.encode(selected, java.nio.charset.StandardCharsets.UTF_8), null)
                    + "<span>What would change</span></div>";
        }
        StringBuilder rows = new StringBuilder("<div class='intel-table'><div class='intel-table-head'><span>Archive path</span><span>Live state</span><span>Size</span><span></span></div>");
        for (IntelligenceManager.BackupEntry entry : view.entries()) {
            String action = canWrite ? formStart("intel_backup_restore", "lab", serverId, "intel-row-action")
                    + hidden("backup", selected) + hidden("entry", entry.path())
                    + submit("restore_page", "Restore", "quiet") + "</form>" : "";
            rows.append("<div class='intel-table-row'><span class='intel-path'>").append(esc(entry.path()))
                    .append("</span><span>").append(badge(entry.liveState())).append("</span><span>")
                    .append(bytes(entry.bytes())).append("</span><span>").append(action).append("</span></div>");
        }
        if (view.entries().isEmpty()) rows.append("<div class='empty'>No entries match this filter.</div>");
        return out + "<div class='intel-summary'><b>" + view.totalEntries() + " entries</b><span>" + bytes(view.bytes())
                + "</span><span>" + esc(view.message()) + "</span></div>" + rows.append("</div>");
    }

    private static String stateMachine(List<IntelligenceManager.StateSnapshot> snapshots, String selected,
            IntelligenceManager.StateDiff diff, boolean canWrite, long serverId) {
        String controls = canWrite ? formStart("intel_state_capture", "change", serverId, "intel-inline-form")
                + "<label><span>Snapshot label</span><input name='label' maxlength='100' required placeholder='Before 1.21 rollout'></label>"
                + submit("add_a_photo", "Capture state", "primary") + "</form>" : readOnly();
        StringBuilder timeline = new StringBuilder("<div class='intel-timeline'>");
        for (IntelligenceManager.StateSnapshot snapshot : snapshots) {
            String href = tabUrl("change", serverId) + "&snapshot=" + url(snapshot.id());
            timeline.append("<a href='").append(href).append("' class='")
                    .append(snapshot.id().equals(selected) ? "is-selected" : "").append("'><i></i><span><strong>")
                    .append(esc(snapshot.label())).append("</strong><small>").append(time(snapshot.createdAt()))
                    .append(" | ").append(snapshot.files()).append(" files | ").append(bytes(snapshot.bytes()))
                    .append("</small></span></a>");
        }
        if (snapshots.isEmpty()) timeline.append("<div class='empty'>No snapshots captured.</div>");
        timeline.append("</div>");
        String restore = canWrite && diff.found() ? formStart("intel_state_restore", "change", serverId, "intel-row-action")
                + hidden("snapshot_id", selected) + "<label class='intel-reason'><span>Restore reason</span><input name='reason' required maxlength='500' placeholder='Why this rollback is necessary'></label>"
                + submit("settings_backup_restore", "Restore selected state", "danger") + "</form>" : "";
        return controls + "<div class='intel-split'><div>" + timeline + "</div><div class='intel-diff'><div class='intel-diff-metrics'>"
                + diffMetric("Changed", diff.changed()) + diffMetric("Added", diff.added()) + diffMetric("Missing", diff.missing())
                + "</div>" + evidence(diff.details(), "Diff details") + restore + "</div></div>";
    }

    private static String diffMetric(String label, int value) {
        return "<span><strong>" + value + "</strong><small>" + esc(label) + "</small></span>";
    }

    private static String performanceRadar(IntelligenceManager.PerformanceRegression regression,
            RuntimeMetrics metrics, boolean canWrite, long serverId) {
        String controls = canWrite ? "<div class='intel-button-pair'>"
                + metricSampleForm("baseline", "Save baseline", metrics, serverId)
                + metricSampleForm("sample", "Record current", metrics, serverId) + "</div>" : "";
        return "<div class='intel-verdict verdict-" + cssToken(regression.status()) + "'><strong>"
                + esc(human(regression.status())) + "</strong><span>" + regression.samples() + " samples</span></div>"
                + "<div class='intel-delta-grid'>" + delta("TPS", regression.tpsDelta())
                + delta("MSPT", regression.msptDelta()) + delta("Memory MiB", regression.memoryDeltaMb()) + "</div>"
                + "<p class='intel-note'>" + esc(regression.message()) + "</p>" + controls;
    }

    private static String metricSampleForm(String label, String text, RuntimeMetrics metrics, long serverId) {
        return formStart("intel_performance_sample", "change", serverId, "intel-row-action")
                + hidden("label", label) + submit("baseline".equals(label) ? "flag" : "add_chart", text,
                        "baseline".equals(label) ? "quiet" : "primary") + "</form>";
    }

    private static String delta(String label, double value) {
        String tone = value > 0.001 ? "up" : value < -0.001 ? "down" : "flat";
        return "<span class='delta-" + tone + "'><small>" + esc(label) + "</small><strong>"
                + (value > 0 ? "+" : "") + format(value, 1) + "</strong></span>";
    }

    private static String dependencyMap(IntelligenceManager.DependencyGraph graph) {
        if (graph.nodes().isEmpty()) return empty(dash.web.Words.pick("No plugin or mod metadata was found.", "No mod metadata was found."));
        StringBuilder out = new StringBuilder("<div class='intel-list'>");
        for (IntelligenceManager.DependencyNode node : graph.nodes()) {
            long required = graph.edges().stream().filter(edge -> edge.source().equals(node.id()) && "requires".equals(edge.kind())).count();
            out.append(row("account_tree", node.id(), required + " required | " + node.loader(), node.artifact(),
                    graph.missingRequired().isEmpty() ? "healthy" : "warning"));
        }
        out.append("</div>");
        if (!graph.missingRequired().isEmpty()) out.append(evidence(graph.missingRequired(), "Missing required dependencies"));
        return out.toString();
    }

    private static String playerSearch(String player, List<IntelligenceManager.PlayerIdentity> identities,
            long serverId) {
        String out = "<form method='get' action='/intelligence' class='intel-search'>" + hidden("tab", "players")
                + serverHidden(serverId) + "<span class='material-symbols-outlined'>person_search</span><input name='player' value='"
                + esc(player) + "' maxlength='64' placeholder='Player name or UUID' required><button>Search</button></form>";
        StringBuilder rows = new StringBuilder("<div class='intel-table'><div class='intel-table-head identity-head'><span>Player</span><span>Server</span><span>Sessions</span><span>Last seen</span></div>");
        for (IntelligenceManager.PlayerIdentity identity : identities) {
            rows.append("<a class='intel-table-row identity-row' href='").append(tabUrl("players", serverId))
                    .append("&player=").append(url(identity.name())).append("'><span><strong>")
                    .append(esc(identity.name())).append("</strong><small>").append(esc(identity.uuid()))
                    .append("</small></span><span>").append(esc(identity.source())).append("</span><span>")
                    .append(identity.sessions()).append("</span><span>").append(time(identity.lastJoin())).append("</span></a>");
        }
        if (identities.isEmpty() && !player.isBlank()) rows.append("<div class='empty'>No matching player identity.</div>");
        return out + rows.append("</div>");
    }

    private static String journey(IntelligenceManager.PlayerJourney journey) {
        if (journey.events().isEmpty()) return empty(journey.message());
        StringBuilder out = new StringBuilder("<div class='intel-journey'>");
        for (IntelligenceManager.JourneyEvent event : journey.events()) {
            out.append("<div><i class='journey-").append(cssToken(event.category())).append("'></i><span><small>")
                    .append(time(event.timestamp())).append(" | ").append(esc(human(event.category())))
                    .append("</small><strong>").append(esc(event.title())).append("</strong><p>")
                    .append(esc(event.detail())).append("</p></span></div>");
        }
        return out.append("</div>").toString();
    }

    private static String experience(IntelligenceManager.ExperienceScore score) {
        return "<div class='intel-score score-" + cssToken(score.status()) + "'><div style='--score:"
                + score.score() + "'><strong>" + score.score() + "</strong><span>/100</span></div><section><b>"
                + esc(human(score.status())) + "</b><small>" + score.sessions() + " sessions | "
                + score.abruptSessions() + " abrupt | " + duration(score.averageSessionMillis()) + " average</small></section></div>"
                + evidence(score.signals(), "Experience signals");
    }

    private static String supportInbox(List<IntelligenceManager.SupportCase> cases, boolean canWrite, long serverId) {
        String composer = canWrite ? "<details class='intel-composer'><summary><span class='material-symbols-outlined'>add</span>New support case</summary>"
                + formStart("intel_support_create", "players", serverId, "intel-form-grid")
                + field("Type", select("type", List.of("support", "appeal", "bug", "billing", "other"), "support"))
                + field("Player", "<input name='player' maxlength='64' placeholder='Player or Anonymous'>")
                + fieldWide("Subject", "<input name='subject' maxlength='160' required>")
                + fieldWide("Message", "<textarea name='message' rows='3' maxlength='5000' required></textarea>")
                + submit("send", "Create case", "primary") + "</form></details>" : readOnly();
        StringBuilder rows = new StringBuilder("<div class='intel-accordion'>");
        for (IntelligenceManager.SupportCase item : cases) {
            rows.append("<details><summary><span>").append(badge(item.type())).append("<strong>")
                    .append(esc(item.subject())).append("</strong><small>").append(esc(item.player())).append(" | ")
                    .append(time(item.updatedAt())).append("</small></span>").append(badge(item.status())).append("</summary>")
                    .append("<div class='intel-case-body'><p>").append(esc(item.message())).append("</p>");
            for (IntelligenceManager.SupportReply reply : item.replies()) {
                rows.append("<blockquote><b>").append(esc(reply.author())).append(reply.publicReply() ? " | public" : " | internal")
                        .append("</b><p>").append(esc(reply.message())).append("</p></blockquote>");
            }
            if (canWrite) {
                rows.append("<div class='intel-case-actions'>")
                        .append(formStart("intel_support_update", "players", serverId, "intel-inline-form"))
                        .append(hidden("case_id", item.id())).append("<label><span>Status</span>")
                        .append(select("status", List.of("open", "investigating", "waiting", "resolved", "rejected"), item.status()))
                        .append("</label><label><span>Owner</span><input name='owner' value='").append(esc(item.owner()))
                        .append("' maxlength='64'></label>").append(submit("save", "Update", "quiet")).append("</form>")
                        .append(formStart("intel_support_reply", "players", serverId, "intel-inline-form"))
                        .append(hidden("case_id", item.id())).append("<label class='grow'><span>Reply</span><input name='message' required maxlength='5000'></label>")
                        .append("<label class='intel-check'><input type='checkbox' name='public_reply'><span>Player-visible</span></label>")
                        .append(submit("reply", "Reply", "primary")).append("</form></div>");
            }
            rows.append("</div></details>");
        }
        if (cases.isEmpty()) rows.append("<div class='empty'>No support cases in this view.</div>");
        return composer + rows.append("</div>");
    }

    private static String guardrailEditor(List<IntelligenceManager.Guardrail> rows, boolean canWrite, long serverId) {
        String editor = canWrite ? "<details class='intel-composer' open><summary><span class='material-symbols-outlined'>add</span>Add policy</summary>"
                + formStart("intel_guardrail_save", "policy", serverId, "intel-form-grid")
                + actionPatternField()
                + field("Max online players", "<input type='number' name='max_players' min='-1' max='100000' value='-1'><small>-1 disables this threshold</small>")
                + field("Quiet start", "<input type='number' name='quiet_start' min='-1' max='23' value='-1'>")
                + field("Quiet end", "<input type='number' name='quiet_end' min='-1' max='23' value='-1'>")
                + "<div class='intel-check-grid'>" + checkbox("require_backup", "Fresh backup required")
                + checkbox("require_reason", "Operator reason required") + checkbox("dual_control", "Second operator required") + "</div>"
                + submit("policy", "Save guardrail", "primary") + "</form></details>" : readOnly();
        StringBuilder list = new StringBuilder("<div class='intel-table'><div class='intel-table-head guard-head'><span>Pattern</span><span>Controls</span><span>Created</span><span></span></div>");
        for (IntelligenceManager.Guardrail row : rows) {
            List<String> controls = new ArrayList<>();
            if (row.maxPlayers() >= 0) controls.add("max " + row.maxPlayers() + " players");
            if (row.requireBackup()) controls.add("fresh backup");
            if (row.requireReason()) controls.add("reason");
            if (row.dualControl()) controls.add("dual control");
            if (row.quietStart() >= 0) controls.add(pad(row.quietStart()) + ":00-" + pad(row.quietEnd()) + ":00");
            String remove = canWrite ? formStart("intel_guardrail_delete", "policy", serverId, "intel-row-action")
                    + hidden("guardrail_id", row.id()) + submit("delete", "Delete", "danger") + "</form>" : "";
            list.append("<div class='intel-table-row guard-row'><span class='intel-path'>").append(esc(row.actionPattern()))
                    .append("</span><span>").append(controls.isEmpty() ? "Audit only" : esc(String.join(" | ", controls)))
                    .append("</span><span>").append(time(row.createdAt())).append("</span><span>").append(remove).append("</span></div>");
        }
        if (rows.isEmpty()) list.append("<div class='empty'>No guardrails configured. Unmatched actions continue normally.</div>");
        return editor + list.append("</div>");
    }

    private static String accessGrants(List<IntelligenceManager.TemporaryGrant> grants, boolean canManage,
            long serverId) {
        String editor = canManage ? formStart("intel_jit_grant", "policy", serverId, "intel-stack-form")
                + field("User", "<input name='username' maxlength='64' required>")
                + field("Permission", "<input name='permission' maxlength='160' required placeholder='dash.web.intelligence.read'>")
                + field("Minutes", "<input type='number' name='minutes' min='1' max='1440' value='30' required>")
                + submit("timer", "Grant temporary access", "primary") + "</form>" : readOnly();
        StringBuilder rows = new StringBuilder("<div class='intel-list'>");
        long now = System.currentTimeMillis();
        for (IntelligenceManager.TemporaryGrant grant : grants) {
            boolean active = grant.revokedAt() == 0 && grant.expiresAt() > now;
            String revoke = canManage && active ? formStart("intel_jit_revoke", "policy", serverId, "intel-row-action")
                    + hidden("grant_id", grant.id()) + submit("block", "Revoke", "danger") + "</form>" : "";
            rows.append("<div class='intel-row'><span class='material-symbols-outlined'>timer</span><div><strong>")
                    .append(esc(grant.username())).append("</strong><small>").append(esc(grant.permission())).append(" | ")
                    .append(active ? "expires " + time(grant.expiresAt()) : "inactive").append("</small></div>")
                    .append(revoke).append("</div>");
        }
        if (grants.isEmpty()) rows.append("<div class='empty'>No temporary grants.</div>");
        return editor + rows.append("</div>");
    }

    private static String approvals(List<IntelligenceManager.Approval> approvals, boolean canWrite, long serverId) {
        StringBuilder out = new StringBuilder("<div class='intel-list'>");
        for (IntelligenceManager.Approval approval : approvals) {
            String controls = "";
            if (canWrite && "pending".equals(approval.status())) {
                controls = "<div class='intel-button-pair'>" + approvalForm(approval.id(), true, serverId)
                        + approvalForm(approval.id(), false, serverId) + "</div>";
            }
            out.append("<div class='intel-row intel-row-wrap'><span class='material-symbols-outlined'>approval</span><div><strong>")
                    .append(esc(approval.action())).append("</strong><small>Requested by ").append(esc(approval.requestedBy()))
                    .append(" | ").append(time(approval.createdAt())).append("</small>").append(badge(approval.status()))
                    .append("</div>").append(controls).append("</div>");
        }
        if (approvals.isEmpty()) out.append("<div class='empty'>No dual-control requests.</div>");
        return out.append("</div>").toString();
    }

    private static String approvalForm(String id, boolean approve, long serverId) {
        return formStart("intel_approval_decide", "policy", serverId, "intel-row-action") + hidden("approval_id", id)
                + hidden("decision", approve ? "approve" : "reject")
                + submit(approve ? "check" : "close", approve ? "Approve" : "Reject", approve ? "primary" : "danger") + "</form>";
    }

    private static String retention(IntelligenceManager.RetentionPolicy policy,
            IntelligenceManager.RetentionPreview preview, boolean canWrite, long serverId) {
        String editor = canWrite ? formStart("intel_retention_save", "policy", serverId, "intel-form-grid compact")
                + field("Log days", number("log_days", policy.logDays(), 1, 3650))
                + field("Backup days", number("backup_days", policy.backupDays(), 1, 3650))
                + field("Crash days", number("crash_days", policy.crashDays(), 1, 3650))
                + field("Minimum backups", number("keep_min_backups", policy.keepMinBackups(), 1, 100))
                + submit("save", "Save policy", "quiet") + "</form>" : "";
        String apply = canWrite && preview.files() > 0 ? formStart("intel_retention_apply", "policy", serverId, "intel-row-action")
                + "<label class='intel-reason'><span>Cleanup reason</span><input name='reason' required maxlength='500' placeholder='Routine retention cleanup'></label>"
                + submit("delete_sweep", "Remove previewed files", "danger") + "</form>" : "";
        return "<div class='intel-big-value'><strong>" + bytes(preview.bytes()) + "</strong><span>"
                + preview.files() + " eligible files</span></div>" + editor + evidence(preview.sample(), "Preview sample") + apply;
    }

    private static String configAssistant(List<String> configs, String selected,
            IntelligenceManager.ConfigDocument document, boolean canWrite, long serverId) {
        if (configs.isEmpty()) return empty("No supported configuration files were found.");
        StringBuilder options = new StringBuilder();
        for (String config : configs) options.append(option(config, config, config.equals(selected)));
        String filter = "<form method='get' action='/intelligence' class='intel-filter'>" + hidden("tab", "policy")
                + serverHidden(serverId) + "<label class='grow'><span>Configuration</span><select name='config'>"
                + options + "</select></label>" + filterButton() + "</form>";
        if (document == null) return filter;
        StringBuilder fields = new StringBuilder("<div class='intel-table'><div class='intel-table-head config-head'><span>Key</span><span>Value</span><span>Schema</span><span></span></div>");
        for (IntelligenceManager.ConfigField field : document.fields()) {
            String action = canWrite && document.editable() && field.editable()
                    ? formStart("intel_config_update", "policy", serverId, "intel-config-form")
                            + hidden("path", document.path()) + hidden("key", field.key())
                            + "<input name='value' value='" + esc(field.value()) + "' maxlength='4000' aria-label='New value for "
                            + esc(field.key()) + "'>" + submit("save", "Save", "quiet") + "</form>"
                    : "<span class='intel-path'>" + esc(field.value()) + "</span>";
            fields.append("<div class='intel-table-row config-row'><span class='intel-path'>").append(esc(field.key()))
                    .append("</span><span>").append(action).append("</span><span><b>").append(esc(field.type()))
                    .append("</b><small>").append(esc(field.constraint())).append("</small></span><span></span></div>");
        }
        if (document.fields().isEmpty()) fields.append("<div class='empty'>No scalar fields could be inferred.</div>");
        return filter + evidence(document.warnings(), "Safety notes") + fields.append("</div>");
    }

    private static String universalSearch(String search, List<IntelligenceManager.SearchHit> hits, long serverId) {
        String form = "<form method='get' action='/intelligence' class='intel-search'>" + hidden("tab", "supply")
                + serverHidden(serverId) + "<span class='material-symbols-outlined'>search</span><input name='q' value='"
                + esc(search) + dash.web.Words.pick("' maxlength='160' placeholder='Player, incident, config or plugin' required><button>Search fleet</button></form>", "' maxlength='160' placeholder='Player, incident, config or mod' required><button>Search fleet</button></form>");
        StringBuilder rows = new StringBuilder("<div class='intel-table'><div class='intel-table-head search-head'><span>Result</span><span>Type</span><span>Server</span><span>Score</span></div>");
        for (IntelligenceManager.SearchHit hit : hits) {
            rows.append("<div class='intel-table-row search-row'><span><strong>").append(esc(hit.title()))
                    .append("</strong><small>").append(esc(hit.reference())).append("</small></span><span>")
                    .append(badge(hit.type())).append("</span><span>").append(esc(hit.server())).append("</span><span>")
                    .append(hit.score()).append("</span></div>");
        }
        if (hits.isEmpty() && !search.isBlank()) rows.append("<div class='empty'>No ranked result for this query.</div>");
        return form + rows.append("</div>");
    }

    private static String attribution(List<IntelligenceManager.ResourceAttribution> rows) {
        if (rows.isEmpty()) return empty("No runtime artifacts found.");
        StringBuilder out = new StringBuilder("<div class='intel-list'>");
        for (IntelligenceManager.ResourceAttribution item : rows) {
            out.append("<div class='intel-resource'><div><strong>").append(esc(item.artifact())).append("</strong>")
                    .append(badge(item.confidence())).append("</div><div class='intel-progress'><i style='width:")
                    .append(item.score()).append("%'></i></div><small>").append(item.score()).append(" impact score | ")
                    .append(item.classes()).append(" classes | ").append(item.logSignals()).append(" log signals</small></div>");
        }
        return out.append("</div>").toString();
    }

    private static String supplyChain(List<IntelligenceManager.SupplyArtifact> rows) {
        if (rows.isEmpty()) return empty("No runtime artifacts found.");
        StringBuilder out = new StringBuilder("<div class='intel-accordion'>");
        for (IntelligenceManager.SupplyArtifact item : rows) {
            out.append("<details><summary><span><strong>").append(esc(item.fileName())).append("</strong><small>")
                    .append(bytes(item.bytes())).append(" | ").append(esc(item.loader())).append(" | ")
                    .append(item.entries()).append(" entries</small></span>").append(badge(item.trust())).append("</summary>")
                    .append("<div class='intel-case-body'><code>SHA-256 ").append(esc(item.sha256())).append("</code>")
                    .append(evidence(item.warnings(), "Trust findings")).append("</div></details>");
        }
        return out.append("</div>").toString();
    }

    private static String worldHealth(IntelligenceManager.WorldHealth world) {
        StringBuilder findings = new StringBuilder("<div class='intel-list'>");
        for (IntelligenceManager.WorldFinding finding : world.findings()) {
            findings.append(row("warning", finding.path(), finding.message(), human(finding.severity()), finding.severity()));
        }
        if (world.findings().isEmpty()) findings.append("<div class='empty'>All scanned region headers are structurally valid.</div>");
        return "<div class='intel-verdict verdict-" + cssToken(world.status()) + "'><strong>"
                + esc(human(world.status())) + "</strong><span>" + world.invalidRegions() + " invalid</span></div>"
                + "<div class='intel-diff-metrics'>" + diffMetric("Worlds", world.worlds())
                + diffMetric("Regions", world.regionFiles()) + diffMetric("Storage", (int) Math.min(Integer.MAX_VALUE, world.bytes() / 1_048_576L))
                + "</div>" + findings.append("</div>");
    }

    private static String storage(IntelligenceManager.StorageReport storage) {
        StringBuilder rows = new StringBuilder("<div class='intel-table'><div class='intel-table-head storage-head'><span>Area</span><span>Category</span><span>Size</span><span>Cleanup</span></div>");
        for (IntelligenceManager.StorageBucket bucket : storage.buckets()) {
            rows.append("<div class='intel-table-row storage-row'><span class='intel-path'>").append(esc(bucket.name()))
                    .append("</span><span>").append(badge(bucket.category())).append("</span><span>")
                    .append(bytes(bucket.bytes())).append("</span><span>")
                    .append(bucket.cleanupCandidate() ? "Policy-managed" : "Protected").append("</span></div>");
        }
        return "<div class='intel-storage-summary'><span><small>Managed</small><strong>" + bytes(storage.managedBytes())
                + "</strong></span><span><small>Free volume</small><strong>" + bytes(storage.usableBytes())
                + "</strong></span><span><small>Reclaimable</small><strong>" + bytes(storage.reclaimableBytes())
                + "</strong></span></div>" + rows.append("</div>");
    }

    private static String serviceLevel(IntelligenceManager.ServiceLevel service, RuntimeMetrics metrics,
            boolean canWrite, long serverId) {
        String sample = canWrite ? actionButton("intel_service_sample", "reliability", serverId, "add_chart", "Record live sample", "primary") : "";
        return "<div class='intel-score score-" + cssToken(service.status()) + "'><div style='--score:"
                + (int) Math.round(service.availabilityPercent()) + "'><strong>" + format(service.availabilityPercent(), 2)
                + "</strong><span>%</span></div><section><b>" + esc(human(service.status())) + "</b><small>"
                + service.samples() + " samples in 30 days</small></section></div>"
                + "<div class='intel-delta-grid'>" + simpleValue("Avg TPS", format(service.averageTps(), 1))
                + simpleValue("Avg MSPT", format(service.averageMspt(), 1))
                + simpleValue("Backup age", format(service.averageBackupAgeHours(), 1) + "h") + "</div>" + sample;
    }

    private static String simpleValue(String label, String value) {
        return "<span><small>" + esc(label) + "</small><strong>" + esc(value) + "</strong></span>";
    }

    private static String warRooms(List<IntelligenceManager.WarRoom> rooms, boolean canWrite, long serverId) {
        String create = canWrite ? "<details class='intel-composer'><summary><span class='material-symbols-outlined'>add</span>Open war room</summary>"
                + formStart("intel_war_create", "response", serverId, "intel-form-grid")
                + field("Title", "<input name='title' required maxlength='160'>")
                + field("Severity", select("severity", List.of("info", "warning", "critical"), "warning"))
                + fieldWide("Situation summary", "<textarea name='summary' rows='3' required maxlength='4000'></textarea>")
                + submit("emergency_home", "Open war room", "primary") + "</form></details>" : readOnly();
        StringBuilder rows = new StringBuilder("<div class='intel-accordion'>");
        for (IntelligenceManager.WarRoom room : rooms) {
            rows.append("<details ").append("open".equals(room.status()) ? "open" : "").append("><summary><span>")
                    .append(badge(room.severity())).append("<strong>").append(esc(room.title())).append("</strong><small>Commander ")
                    .append(esc(room.commander())).append(" | ").append(time(room.createdAt())).append("</small></span>")
                    .append(badge(room.status())).append("</summary><div class='intel-case-body'><p>")
                    .append(esc(room.summary())).append("</p><div class='intel-war-timeline'>");
            for (IntelligenceManager.WarRoomUpdate update : room.updates()) {
                rows.append("<div><b>").append(esc(human(update.kind()))).append(" | ").append(esc(update.author()))
                        .append("</b><span>").append(esc(update.message())).append("</span><small>")
                        .append(time(update.createdAt())).append("</small></div>");
            }
            rows.append("</div>");
            if (canWrite && "open".equals(room.status())) {
                rows.append("<div class='intel-case-actions'>")
                        .append(formStart("intel_war_update", "response", serverId, "intel-inline-form"))
                        .append(hidden("room_id", room.id())).append("<label class='grow'><span>Timeline update</span><input name='message' required maxlength='4000'></label>")
                        .append("<label><span>Kind</span>").append(select("kind", List.of("update", "decision", "action", "resolution"), "update")).append("</label>")
                        .append(checkbox("publish", "Publish")).append(submit("send", "Add update", "primary")).append("</form>")
                        .append(formStart("intel_war_close", "response", serverId, "intel-inline-form"))
                        .append(hidden("room_id", room.id())).append("<label class='grow'><span>Resolution</span><input name='resolution' required maxlength='4000'></label>")
                        .append(checkbox("publish", "Publish")).append(submit("check_circle", "Close incident", "quiet")).append("</form></div>");
            }
            rows.append("</div></details>");
        }
        if (rooms.isEmpty()) rows.append("<div class='empty'>No incident war rooms.</div>");
        return create + rows.append("</div>");
    }

    private static final List<String> STATUS_STATES = List.of("operational", "degraded", "partial-outage", "major-outage", "maintenance");

    private static String statusTone(String status) {
        return switch (status == null ? "" : status) {
            case "major-outage" -> "var(--ec);color:var(--oec)";
            case "partial-outage", "degraded" -> "var(--warnc);color:var(--onwarnc)";
            case "maintenance" -> "var(--sc2);color:var(--osc2)";
            default -> "var(--okc);color:var(--onokc)";
        };
    }

    private static String statusPill(String status) {
        return "<span style='height:24px;padding:0 10px;border-radius:12px;background:" + statusTone(status)
                + ";font-size:12px;font-weight:700;display:inline-flex;align-items:center;white-space:nowrap'>" + esc(human(status)) + "</span>";
    }

    private static String miniDelete(String action, String field, String value, String label, long serverId) {
        return formStart(action, "response", serverId, "intel-inline-form") + hidden(field, value)
                + "<button type='submit' title='" + esc(label) + "' aria-label='" + esc(label) + "' data-confirm='" + esc(label) + "?' data-confirm-body='It disappears from the public status page right away.' data-confirm-cta='Remove' data-confirm-icon='delete' data-confirm-danger"
                + " style='width:36px;height:36px;border-radius:18px;border:0;background:transparent;color:var(--onv);display:grid;place-items:center;cursor:pointer;flex:none' style-hover='background:var(--ec);color:var(--oec)'><span class='material-symbols-outlined' style='font-size:18px'>delete</span></button></form>";
    }

    private static String statusEditor(IntelligenceManager.PublicStatus status, List<IntelligenceManager.WarRoom> rooms, boolean canWrite, long serverId) {
        StringBuilder html = new StringBuilder(8_000);
        String link = "/status" + (serverId > 0 ? "?id=" + serverId : "");
        html.append("<div style='display:flex;flex-direction:column;gap:14px'>")
                .append("<div style='display:flex;align-items:center;gap:12px;flex-wrap:wrap;padding:14px 16px;border-radius:20px;background:").append(statusTone(status.overall())).append("'>")
                .append("<span class='material-symbols-outlined' style='font-size:28px'>").append("operational".equals(status.overall()) ? "check_circle" : "maintenance".equals(status.overall()) ? "construction" : "warning")
                .append("</span><div style='flex:1;min-width:0'><div style='font-size:12px;font-weight:700;letter-spacing:.5px'>OVERALL STATUS · ").append(status.manual() ? "SET MANUALLY" : "AUTOMATIC")
                .append("</div><div style='font-size:20px;font-weight:700'>").append(esc(human(status.overall()))).append("</div>")
                .append(status.headline().isBlank() ? "" : "<div style='font-size:13px;opacity:.9'>" + esc(status.headline()) + "</div>")
                .append(status.manual() ? "<div style='font-size:12px;opacity:.85'>Automatic would be: " + esc(human(status.computed())) + "</div>" : "")
                .append("</div><a href='").append(link).append("' target='_blank' rel='noopener' data-m3-full style='height:36px;padding:0 14px;border-radius:18px;background:var(--bg);color:var(--on);font-weight:600;display:flex;align-items:center;gap:6px'><span class='material-symbols-outlined' style='font-size:18px'>open_in_new</span>Open public page</a></div>");
        if (!canWrite) {
            html.append(readOnly());
        } else {
            // Pin or release the overall status
            html.append("<div style='display:flex;flex-direction:column;gap:8px'><b style='font-size:14px'>Set the overall status</b>")
                    .append("<small style='color:var(--onv)'>Pin a state while you work on something, or let components and open incidents decide automatically.</small>")
                    .append("<div style='display:flex;gap:6px;flex-wrap:wrap'>");
            for (String state : STATUS_STATES) {
                boolean on = status.manual() && state.equals(status.overall());
                html.append(formStart("intel_status_override", "response", serverId, "intel-inline-form")).append(hidden("status", state))
                        .append("<button type='submit' style='height:36px;padding:0 14px;border-radius:18px;border:").append(on ? "0;background:" + statusTone(state) : "1px solid var(--olv);background:transparent;color:var(--on)")
                        .append(";font-size:13px;font-weight:600;cursor:pointer'>").append(on ? "✓ " : "").append(esc(human(state))).append("</button></form>");
            }
            html.append(formStart("intel_status_override", "response", serverId, "intel-inline-form")).append(hidden("status", "auto"))
                    .append("<button type='submit' style='height:36px;padding:0 14px;border-radius:18px;border:").append(status.manual() ? "1px solid var(--olv);background:transparent;color:var(--p)" : "0;background:var(--p);color:var(--op)")
                    .append(";font-size:13px;font-weight:600;cursor:pointer'>").append(status.manual() ? "" : "✓ ").append("Automatic</button></form></div></div>");

            // New status update
            html.append(formStart("intel_status_notice", "response", serverId, "intel-form-grid"))
                    .append(field("Status", select("status", STATUS_STATES, "operational")))
                    .append(field("Headline", "<input name='title' maxlength='140' placeholder='Login issues resolved'>"))
                    .append(fieldWide("Message", "<input name='message' maxlength='2000' placeholder='What players should know right now'>"))
                    .append(checkbox("apply_overall", "Also set as the overall status").replace("type='checkbox'", "type='checkbox' checked"))
                    .append(submit("campaign", "Publish update", "primary")).append("</form>");
        }

        // Status updates timeline
        html.append("<div style='display:flex;flex-direction:column;gap:4px'><b style='font-size:14px;padding:4px 0'>Published updates</b>");
        for (IntelligenceManager.StatusNotice notice : status.notices()) {
            html.append("<div style='display:flex;align-items:flex-start;gap:10px;padding:10px 12px;border-radius:16px;background:var(--bg)'>")
                    .append("<div style='flex:1;min-width:0'><div style='display:flex;align-items:center;gap:8px;flex-wrap:wrap'><strong>").append(esc(notice.title())).append("</strong>")
                    .append(statusPill(notice.status())).append("</div>")
                    .append(notice.message().isBlank() ? "" : "<div style='font-size:13px;color:var(--onv);margin-top:2px'>" + esc(notice.message()) + "</div>")
                    .append("<small style='color:var(--onv)'>").append(time(notice.createdAt())).append(" · ").append(esc(notice.author())).append("</small></div>")
                    .append(canWrite ? miniDelete("intel_status_notice_delete", "notice_id", notice.id(), "Delete this update", serverId) : "")
                    .append("</div>");
        }
        if (status.notices().isEmpty()) html.append("<div class='empty'>No status updates published yet.</div>");
        html.append("</div>");

        // Components
        html.append("<div style='display:flex;flex-direction:column;gap:4px'><b style='font-size:14px;padding:4px 0'>Components</b>");
        for (IntelligenceManager.StatusComponent component : status.components()) {
            html.append("<div style='display:flex;align-items:center;gap:10px;padding:10px 12px;border-radius:16px;background:var(--bg)'>")
                    .append("<div style='flex:1;min-width:0'><strong>").append(esc(component.component())).append("</strong><small style='display:block;color:var(--onv)'>")
                    .append(esc(component.message())).append("</small></div>").append(statusPill(component.status()))
                    .append(canWrite ? miniDelete("intel_status_component_delete", "component", component.component(), "Remove " + component.component(), serverId) : "")
                    .append("</div>");
        }
        if (status.components().isEmpty()) html.append("<div class='empty'>No components listed.</div>");
        if (canWrite) {
            html.append(formStart("intel_status_update", "response", serverId, "intel-form-grid"))
                    .append(field("Component", "<input name='component' maxlength='100' required placeholder='Authentication'>"))
                    .append(field("State", select("status", STATUS_STATES, "operational")))
                    .append(fieldWide("Public message", "<input name='message' maxlength='500' placeholder='Short, sanitized service update'>"))
                    .append(submit("public", "Add or update component", "quiet")).append("</form>");
        }
        html.append("</div>");

        // Published incidents
        StringBuilder published = new StringBuilder();
        for (IntelligenceManager.WarRoom room : rooms) {
            if (room.publicMessage() == null || room.publicMessage().isBlank()) continue;
            published.append("<div style='display:flex;align-items:flex-start;gap:10px;padding:10px 12px;border-radius:16px;background:var(--bg)'><div style='flex:1;min-width:0'><strong>")
                    .append(esc(room.title())).append("</strong> ").append(statusPill("closed".equals(room.status()) ? "operational" : "critical".equals(room.severity()) ? "major-outage" : "degraded"))
                    .append("<div style='font-size:13px;color:var(--onv);margin-top:2px'>").append(esc(room.publicMessage())).append("</div></div>")
                    .append(canWrite ? miniDelete("intel_status_unpublish", "room_id", room.id(), "Remove this incident from the status page", serverId) : "")
                    .append("</div>");
        }
        if (published.length() > 0) {
            html.append("<div style='display:flex;flex-direction:column;gap:4px'><b style='font-size:14px;padding:4px 0'>Incidents on the status page</b>").append(published).append("</div>");
        }
        return html.append("</div>").toString();
    }

    private static String actionButton(String action, String tab, long serverId, String icon, String label,
            String tone) {
        return formStart(action, tab, serverId, "intel-action-form") + submit(icon, label, tone) + "</form>";
    }

    private static String formStart(String action, String tab, long serverId, String css) {
        return "<form method='post' action='/action' class='" + css + "' data-intel-form>"
                + hidden("action", action) + hidden("return_to", tabUrl(tab, serverId)) + serverHidden(serverId);
    }

    /** Body text for the confirmation dialog of a destructive submit button. */
    private static String confirmBody(String label) {
        String l = label.toLowerCase(Locale.ROOT);
        if (l.contains("restore")) return "The server state is rolled back to the selected snapshot. Current data may be replaced.";
        if (l.contains("quarantine")) return "The artifact is blocked at the next restart.";
        if (l.contains("remove")) return "The previewed files are deleted from disk and cannot be restored.";
        if (l.contains("revoke")) return "The grant ends immediately.";
        if (l.contains("reject")) return "The request is declined and the decision is recorded.";
        if (l.contains("delete")) return "This cannot be undone.";
        return "This action is applied immediately and recorded in the audit log.";
    }

    private static String submit(String icon, String label, String tone) {
        String confirm = "danger".equals(tone)
                ? " data-confirm='" + esc(label) + "?' data-confirm-body='" + esc(confirmBody(label)) + "' data-confirm-cta='" + esc(label)
                + "' data-confirm-icon='" + esc(icon) + "' data-confirm-danger" : "";
        return "<button class='intel-button button-" + cssToken(tone) + "'" + confirm + "><span class='intel-button-label'><span class='material-symbols-outlined'>"
                + icon + "</span>" + esc(label) + "</span><span class='intel-spinner' aria-hidden='true'></span></button>";
    }

    private static String filterButton() {
        return "<button class='intel-button button-quiet'><span class='material-symbols-outlined'>filter_alt</span>Apply</button>";
    }

    private static String field(String label, String control) {
        return "<label><span>" + esc(label) + "</span>" + control + "</label>";
    }

    private static String actionPatternField() {
        return "<label><span class='intel-field-label'>Action pattern <details class='intel-pattern-help'><summary aria-label='Show action pattern examples' title='Action pattern examples'>?</summary><div><b>Match an exact action</b><code>restart</code><b>Match an action family</b><code>delete_*</code><code>intel_*</code><b>Match every guarded action</b><code>*</code><small>Only the asterisk is a wildcard. Letters, numbers, dots, underscores and hyphens are accepted. Use the narrowest pattern possible.</small></div></details></span><input name='action_pattern' maxlength='120' pattern='[A-Za-z0-9_*.-]+' required placeholder='restart or delete_*'></label>";
    }

    private static String fieldWide(String label, String control) {
        return "<label class='intel-field-wide'><span>" + esc(label) + "</span>" + control + "</label>";
    }

    private static String checkbox(String name, String label) {
        return "<label class='intel-check'><input type='checkbox' name='" + esc(name) + "'><span>" + esc(label) + "</span></label>";
    }

    private static String number(String name, int value, int min, int max) {
        return "<input type='number' name='" + esc(name) + "' value='" + value + "' min='" + min + "' max='" + max + "' required>";
    }

    private static String select(String name, List<String> values, String selected) {
        StringBuilder out = new StringBuilder("<select name='").append(esc(name)).append("'>");
        for (String value : values) out.append(option(value, human(value), value.equals(selected)));
        return out.append("</select>").toString();
    }

    private static String option(String value, String label, boolean selected) {
        return "<option value='" + esc(value) + "'" + (selected ? " selected" : "") + ">" + esc(label) + "</option>";
    }

    private static String hidden(String name, String value) {
        return "<input type='hidden' name='" + esc(name) + "' value='" + esc(value) + "'>";
    }

    private static String serverHidden(long serverId) {
        return serverId > 0 ? hidden("id", Long.toString(serverId)) : "";
    }

    /** Design tool card; the full workflow lives in its expandable body. */
    private static String card(String title, String icon, String description, String stat, String body) {
        int i = CARD_INDEX.get()[0]++;
        String[] pal = M3.TC[i % 3];
        String id = slug(title);
        return "<article class='intel-card' data-tool='" + id + "' id='tool-" + id + "' style=\"background:var(--scl);border-radius:28px;padding:20px;display:flex;flex-direction:column;gap:12px;min-width:0;transition:border-radius .3s var(--std),background .2s\" style-hover=\"border-radius:32px;background:var(--scn)\">"
                + "<div style=\"display:flex;align-items:center;gap:12px\">" + M3.shapeIcon(i, 48, pal[0], pal[1], icon, 0, false)
                + "<h2 style=\"margin:0;font-size:17px;line-height:22px;font-weight:650;flex:1\">" + esc(title) + "</h2></div>"
                + "<p style=\"margin:0;color:var(--onv);font-size:14px;line-height:20px;text-wrap:pretty\">" + esc(description) + "</p>"
                + "<div style=\"display:flex;align-items:center;gap:8px;margin-top:auto\"><span style=\"height:28px;padding:0 10px;border-radius:8px;background:var(--sch);color:var(--onv);font-size:12px;font-weight:600;display:flex;align-items:center;white-space:nowrap\">"
                + esc(stat) + "</span><span style=\"flex:1\"></span>"
                + "<button type=\"button\" data-tool-toggle aria-expanded=\"false\" aria-controls=\"tool-body-" + id + "\" style=\"height:48px;padding:0 16px;border:0;border-radius:24px;background:var(--sc2);color:var(--osc2);font-weight:600;cursor:pointer;display:flex;align-items:center;gap:4px\"><span data-tool-label>Open</span><span class=\"material-symbols-rounded\" aria-hidden=\"true\" data-tool-icon style=\"font-size:18px\">arrow_forward</span></button></div>"
                + "<div class='intel-card-body' id='tool-body-" + id + "' data-tool-body hidden>" + body + "</div></article>";
    }

    private static String slug(String title) {
        String s = title.toLowerCase(Locale.ROOT).replaceAll("[^a-z0-9]+", "-");
        return s.replaceAll("^-+|-+$", "");
    }

    private static String row(String icon, String title, String detail, String meta, String tone) {
        return "<div class='intel-row'><span class='material-symbols-outlined tone-icon-" + cssToken(tone) + "'>" + icon
                + "</span><div><strong>" + esc(title) + "</strong><small>" + esc(detail) + "</small></div><span>"
                + esc(meta) + "</span></div>";
    }

    private static String badge(String value) {
        return "<span class='intel-badge badge-" + cssToken(value) + "'>" + esc(human(value)) + "</span>";
    }

    private static String empty(String message) {
        return "<div class='empty'><span class='material-symbols-outlined'>inbox</span>" + esc(message) + "</div>";
    }

    private static String readOnly() {
        return "<div class='intel-readonly'><span class='material-symbols-outlined'>lock</span>Read-only access</div>";
    }

    private static String serverSelector(long selected, List<ServerOption> servers, String tab) {
        if (servers == null || servers.isEmpty()) return "";
        StringBuilder options = new StringBuilder();
        for (ServerOption server : servers) {
            options.append(option(Long.toString(server.id()), server.name() + (server.online() ? " | online" : " | offline"), server.id() == selected));
        }
        return "<form method='get' action='/intelligence' class='intel-server-select'>" + hidden("tab", tab)
                + "<span class='material-symbols-outlined'>dns</span><select name='id' aria-label='Server' onchange='this.form.requestSubmit()'>"
                + options + "</select></form>";
    }

    private static String publicServerSelector(long selected, List<ServerOption> servers) {
        if (servers == null || servers.size() < 2) return "";
        StringBuilder options = new StringBuilder();
        for (ServerOption server : servers) options.append(option(Long.toString(server.id()), server.name(), server.id() == selected));
        return "<form method='get' action='/status'><select name='id' aria-label='Server' onchange='this.form.submit()'>"
                + options + "</select></form>";
    }

    private static String tabUrl(String tab, long serverId) {
        return "/intelligence?tab=" + url(tab) + (serverId > 0 ? "&id=" + serverId : "");
    }

    private static Map<String, String> parseQuery(String raw) {
        Map<String, String> result = new LinkedHashMap<>();
        if (raw == null || raw.isBlank()) return result;
        for (String pair : raw.split("&")) {
            int split = pair.indexOf('=');
            String key = split < 0 ? pair : pair.substring(0, split);
            String value = split < 0 ? "" : pair.substring(split + 1);
            try {
                result.put(URLDecoder.decode(key, StandardCharsets.UTF_8),
                        URLDecoder.decode(value, StandardCharsets.UTF_8));
            } catch (IllegalArgumentException ignored) {
            }
        }
        return result;
    }

    private static String url(String value) {
        return URLEncoder.encode(value == null ? "" : value, StandardCharsets.UTF_8);
    }

    private static String clean(String value, int max, String fallback) {
        String safe = value == null ? "" : value.trim();
        if (safe.length() > max) safe = safe.substring(0, max);
        return safe.isBlank() ? fallback : safe;
    }

    private static String esc(String value) {
        if (value == null) return "";
        return value.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;")
                .replace("\"", "&quot;").replace("'", "&#39;");
    }

    private static String human(String value) {
        String safe = value == null || value.isBlank() ? "Unknown" : value.replace('-', ' ').replace('_', ' ');
        String[] parts = safe.split("\\s+");
        StringBuilder out = new StringBuilder();
        for (String part : parts) {
            if (part.isBlank()) continue;
            if (!out.isEmpty()) out.append(' ');
            out.append(Character.toUpperCase(part.charAt(0))).append(part.substring(1).toLowerCase(Locale.ROOT));
        }
        return out.toString();
    }

    private static String cssToken(String value) {
        String safe = value == null ? "neutral" : value.toLowerCase(Locale.ROOT).replaceAll("[^a-z0-9-]", "-");
        return safe.isBlank() ? "neutral" : safe;
    }

    private static String time(long timestamp) {
        return timestamp <= 0 ? "Never" : DATE_TIME.format(Instant.ofEpochMilli(timestamp));
    }

    private static String bytes(long value) {
        double size = Math.max(0L, value);
        String[] units = {"B", "KiB", "MiB", "GiB", "TiB"};
        int unit = 0;
        while (size >= 1024.0 && unit < units.length - 1) { size /= 1024.0; unit++; }
        return format(size, unit == 0 ? 0 : 1) + " " + units[unit];
    }

    private static String duration(long millis) {
        if (millis <= 0) return "0m";
        long minutes = millis / 60_000L;
        return minutes >= 60 ? (minutes / 60) + "h " + (minutes % 60) + "m" : minutes + "m";
    }

    private static String format(double value, int decimals) {
        if (!Double.isFinite(value)) return "n/a";
        return String.format(Locale.ROOT, "%." + Math.max(0, decimals) + "f", value);
    }

    private static String percent(double value) {
        return format(Math.max(0.0, Math.min(1.0, value)) * 100.0, 0) + "%";
    }

    private static String pad(int hour) {
        return String.format(Locale.ROOT, "%02d", Math.max(0, Math.min(23, hour)));
    }

    /** Material 3 Expressive skin for the workflow bodies inside the tool cards. */
    private static String styles() {
        return """
                <style>
                .intel-main .intel-grid{display:grid;grid-template-columns:repeat(auto-fill,minmax(min(280px,100%),1fr));gap:12px;align-items:start}
                .intel-main .intel-card[data-open]{grid-column:1/-1}
                .intel-main .intel-card[data-open],.intel-main .intel-card[data-open]:hover{border-radius:32px!important;background:var(--scl)!important}
                .intel-main .intel-card-body{display:flex;flex-direction:column;gap:12px;padding-top:8px;border-top:1px solid var(--olv);margin-top:4px;padding-top:16px;min-width:0}
                .intel-main label{display:flex;flex-direction:column;gap:6px;min-width:0;color:var(--onv);font-size:12px;font-weight:500}
                .intel-main label>span{font-size:12px;font-weight:500;color:var(--onv)}
                .intel-main input:not([type=checkbox]):not([type=hidden]),.intel-main textarea,.intel-main select{width:100%;min-height:48px;border:1px solid var(--ol);background:transparent;border-radius:12px;padding:0 14px;color:var(--on);font:inherit;font-size:15px;outline:none;box-sizing:border-box;box-shadow:none;transition:border-color .2s}
                .intel-main textarea{padding:12px 14px;line-height:22px;resize:vertical}
                .intel-main input:not([type=checkbox]):focus,.intel-main textarea:focus,.intel-main select:focus{border:2px solid var(--p);padding-left:13px;padding-right:13px}
                .intel-main textarea:focus{padding-top:11px;padding-bottom:11px}
                .intel-main label small{font-size:11px;color:var(--ol)}
                .intel-main .intel-button{display:inline-flex;align-items:center;justify-content:center;gap:8px;height:40px;border:0;border-radius:20px;padding:0 18px;font-size:14px;font-weight:600;cursor:pointer;white-space:nowrap}
                .intel-main .intel-button:hover{border-radius:14px}
                .intel-main .intel-button-label{display:inline-flex;align-items:center;gap:8px}
                .intel-main .intel-button .material-symbols-outlined,.intel-main .intel-button .material-symbols-rounded{font-size:18px}
                .intel-main .button-primary{background:var(--p);color:var(--op)}
                .intel-main .button-quiet{background:var(--sc2);color:var(--osc2)}
                .intel-main .button-danger{background:var(--ec);color:var(--oec)}
                .intel-main .intel-spinner{display:none}
                .intel-main .intel-action-form{display:flex}
                .intel-main .intel-inline-form{display:flex;align-items:flex-end;flex-wrap:wrap;gap:8px}
                .intel-main .intel-inline-form>label{flex:1 1 180px}
                .intel-main .intel-stack-form{display:grid;gap:12px}
                .intel-main .intel-form-grid{display:grid;grid-template-columns:repeat(2,minmax(0,1fr));gap:12px;align-items:end}
                .intel-main .intel-field-wide,.intel-main .intel-form-grid>.intel-button,.intel-main .intel-form-grid>.intel-check-grid{grid-column:1/-1}
                .intel-main .intel-form-grid>.intel-button{justify-self:end}
                .intel-main .intel-filter{display:flex;align-items:flex-end;gap:8px;flex-wrap:wrap}
                .intel-main .intel-filter label{flex:1 1 220px}
                .intel-main .intel-search{display:flex;align-items:center;gap:10px;height:52px;border-radius:26px;background:var(--sch);padding:0 6px 0 18px;color:var(--onv)}
                .intel-main .intel-search input{border:0!important;background:none!important;min-height:0!important;height:auto;padding:0!important;font-size:15px}
                .intel-main .intel-search button{height:40px;border:0;border-radius:20px;background:var(--p);color:var(--op);padding:0 18px;font-weight:600;cursor:pointer;white-space:nowrap}
                .intel-main .intel-button-pair{display:flex;align-items:center;gap:8px;flex-wrap:wrap}
                .intel-main .grow{flex:1 1 220px!important}
                .intel-main .intel-reason{min-width:220px}
                .intel-main .intel-field-label{display:flex!important;align-items:center;gap:6px}
                .intel-main .intel-pattern-help{position:relative;display:inline-block}
                .intel-main .intel-pattern-help summary{display:grid;place-items:center;width:20px;height:20px;border-radius:10px;background:var(--sch);color:var(--p);font-size:11px;font-weight:700;cursor:pointer;list-style:none}
                .intel-main .intel-pattern-help summary::-webkit-details-marker{display:none}
                .intel-main .intel-pattern-help>div{position:absolute;left:0;top:26px;z-index:30;display:grid;width:min(300px,75vw);gap:6px;border-radius:20px;background:var(--schh);padding:14px;box-shadow:0 10px 28px rgba(0,0,0,.3);animation:m3drop .3s cubic-bezier(.2,0,0,1);transform-origin:top left}
                .intel-main .intel-pattern-help b{font-size:12px;color:var(--on)}
                .intel-main .intel-pattern-help code{border-radius:8px;background:var(--bg);padding:4px 8px;color:var(--p);font:12px 'JetBrains Mono',monospace}
                .intel-main .intel-pattern-help small{font-size:12px;line-height:17px;color:var(--onv)}
                .intel-main .intel-check-grid{display:grid;grid-template-columns:repeat(auto-fit,minmax(min(180px,100%),1fr));gap:8px}
                .intel-main .intel-check{display:flex!important;flex-direction:row!important;align-items:center!important;gap:10px!important;min-height:44px;border-radius:14px;background:var(--bg);padding:0 14px;cursor:pointer}
                .intel-main .intel-check input{accent-color:var(--p);width:18px;height:18px;margin:0}
                .intel-main .intel-check span{font-size:14px!important;color:var(--on)!important}
                .intel-main details.intel-composer{border-radius:20px;background:var(--bg)}
                .intel-main .intel-composer>summary{display:flex;align-items:center;gap:8px;padding:14px 16px;cursor:pointer;color:var(--p);font-size:14px;font-weight:600;list-style:none}
                .intel-main .intel-composer>summary::-webkit-details-marker{display:none}
                .intel-main .intel-composer>form{padding:0 16px 16px}
                .intel-main .intel-list{display:flex;flex-direction:column;gap:4px;max-height:420px;overflow:auto;overscroll-behavior:contain}
                .intel-main .intel-row{display:flex;align-items:center;gap:12px;min-width:0;padding:10px 14px;border-radius:16px;background:var(--bg)}
                .intel-main .intel-row>.material-symbols-outlined,.intel-main .intel-row>.material-symbols-rounded{font-size:20px;color:var(--onv)}
                .intel-main .intel-row>div{min-width:0;flex:1}
                .intel-main .intel-row strong,.intel-main .intel-row small{display:block}
                .intel-main .intel-row strong{overflow:hidden;text-overflow:ellipsis;overflow-wrap:anywhere;font-size:14px;font-weight:600;color:var(--on)}
                .intel-main .intel-row small{margin-top:2px;font-size:12px;color:var(--onv);line-height:16px}
                .intel-main .intel-row>span:last-child{font-size:12px;color:var(--onv)}
                .intel-main .intel-row-wrap{align-items:flex-start;flex-wrap:wrap}
                .intel-main .intel-row-action{display:inline-flex;align-items:flex-end;gap:8px}
                .intel-main .intel-row-action .intel-button{height:36px;padding:0 14px}
                .intel-main .intel-readonly{display:flex;align-items:center;gap:8px;color:var(--onv);font-size:13px}
                .intel-main .empty{display:flex;align-items:center;justify-content:center;gap:8px;min-height:64px;padding:16px;text-align:center;color:var(--onv);font-size:14px;border-radius:16px;background:var(--bg)}
                .intel-main .intel-verdict{display:flex;align-items:center;justify-content:space-between;gap:12px;background:var(--sch);color:var(--on);padding:14px 16px;border-radius:20px}
                .intel-main .intel-verdict strong{font-size:15px;font-weight:600}
                .intel-main .intel-verdict span{height:24px;padding:0 10px;border-radius:12px;background:rgba(0,0,0,.14);font-size:11.5px;font-weight:700;display:flex;align-items:center;flex:none}
                .intel-main :is(.verdict-critical,.verdict-major-outage,.verdict-regression,.verdict-degraded){background:var(--ec);color:var(--oec)}
                .intel-main :is(.verdict-warning,.verdict-watch,.verdict-at-risk,.verdict-partial-outage,.verdict-learning,.verdict-maintenance){background:var(--warnc);color:var(--onwarnc)}
                .intel-main :is(.verdict-passed,.verdict-stable,.verdict-healthy,.verdict-meeting,.verdict-operational,.verdict-excellent){background:var(--okc);color:var(--onokc)}
                .intel-main .intel-evidence>b{font-size:12px;font-weight:600;letter-spacing:.4px;color:var(--onv);text-transform:uppercase}
                .intel-main .intel-evidence ul{display:grid;gap:6px;margin:8px 0 0;padding:0;list-style:none}
                .intel-main .intel-evidence li{position:relative;padding-left:16px;font-size:14px;line-height:20px;color:var(--on)}
                .intel-main .intel-evidence li:before{content:'';position:absolute;left:2px;top:8px;width:6px;height:6px;border-radius:3px;background:var(--p)}
                .intel-main .intel-note{margin:0;font-size:14px;line-height:20px;color:var(--onv)}
                .intel-main .intel-summary{display:flex;align-items:center;flex-wrap:wrap;gap:12px;color:var(--onv);font-size:13px}
                .intel-main .intel-summary b{color:var(--on)}
                .intel-main .intel-table{min-width:0;overflow-x:auto;border-radius:20px;background:var(--bg);padding:0 8px 8px}
                .intel-main .intel-table-head,.intel-main .intel-table-row{display:grid;grid-template-columns:minmax(220px,1.6fr) minmax(100px,.7fr) minmax(80px,.5fr) minmax(70px,.35fr);align-items:center;gap:12px;min-width:620px;padding:10px 12px}
                .intel-main .intel-table-head{color:var(--onv);font-size:12px;font-weight:600;letter-spacing:.4px;text-transform:uppercase}
                .intel-main .intel-table-row{border-radius:16px;font-size:13px;color:var(--onv);transition:background .15s}
                .intel-main .intel-table-row:hover{background:var(--sch)}
                .intel-main .intel-table-row strong,.intel-main .intel-table-row small{display:block}
                .intel-main .intel-table-row strong{color:var(--on);font-weight:600}
                .intel-main .intel-table-row small{margin-top:2px;color:var(--onv);font-size:12px}
                .intel-main .intel-path{font:13px 'JetBrains Mono',monospace;overflow-wrap:anywhere;color:var(--on)}
                .intel-main .identity-head,.intel-main .identity-row{grid-template-columns:minmax(210px,1.4fr) minmax(100px,.6fr) 70px 140px}
                .intel-main .guard-head,.intel-main .guard-row{grid-template-columns:minmax(160px,.7fr) minmax(220px,1.3fr) 140px 110px}
                .intel-main .config-head,.intel-main .config-row{grid-template-columns:minmax(170px,.7fr) minmax(260px,1.2fr) minmax(170px,.8fr) 0}
                .intel-main .search-head,.intel-main .search-row{grid-template-columns:minmax(220px,1.4fr) 120px minmax(110px,.6fr) 60px}
                .intel-main .storage-head,.intel-main .storage-row{grid-template-columns:minmax(190px,1fr) 130px 100px 120px}
                .intel-main .intel-config-form{display:flex;align-items:center;gap:8px}
                .intel-main .intel-config-form input{min-width:150px;min-height:40px!important}
                .intel-main .intel-config-form .intel-button{height:40px}
                .intel-main .intel-timeline{display:flex;flex-direction:column;gap:4px;max-height:360px;overflow:auto}
                .intel-main .intel-timeline a{display:flex;align-items:flex-start;gap:10px;padding:10px 14px;border-radius:16px;background:var(--bg);color:var(--on);text-decoration:none;transition:background .2s}
                .intel-main .intel-timeline a:hover{background:var(--sch)}
                .intel-main .intel-timeline a>i{width:10px;height:10px;margin-top:5px;flex:none;border:2px solid var(--ol);border-radius:50%;box-sizing:border-box}
                .intel-main .intel-timeline a.is-selected{background:var(--sc2);color:var(--osc2)}
                .intel-main .intel-timeline a.is-selected>i{border-color:var(--p);background:var(--p)}
                .intel-main .intel-timeline strong,.intel-main .intel-timeline small{display:block}
                .intel-main .intel-timeline strong{font-size:14px;font-weight:600}
                .intel-main .intel-timeline small{margin-top:2px;font-size:12px;opacity:.8}
                .intel-main .intel-split{display:grid;grid-template-columns:minmax(230px,.8fr) minmax(280px,1.2fr);gap:12px}
                .intel-main .intel-diff{display:flex;flex-direction:column;gap:12px;min-width:0}
                .intel-main .intel-diff-metrics,.intel-main .intel-delta-grid,.intel-main .intel-storage-summary{display:grid;grid-template-columns:repeat(3,minmax(0,1fr));gap:8px}
                .intel-main :is(.intel-diff-metrics,.intel-delta-grid,.intel-storage-summary)>span{padding:12px 14px;border-radius:16px;background:var(--bg)}
                .intel-main :is(.intel-diff-metrics,.intel-delta-grid,.intel-storage-summary) :is(small,strong){display:block}
                .intel-main :is(.intel-diff-metrics,.intel-delta-grid,.intel-storage-summary) small{font-size:11px;font-weight:600;letter-spacing:.5px;color:var(--onv);text-transform:uppercase}
                .intel-main :is(.intel-diff-metrics,.intel-delta-grid,.intel-storage-summary) strong{margin-top:2px;font-size:20px;line-height:28px;font-weight:700;font-variation-settings:'wdth' 112;color:var(--on)}
                .intel-main .delta-up strong{color:var(--e)!important}
                .intel-main .delta-down strong{color:var(--ok)!important}
                .intel-main .intel-big-value{display:flex;align-items:baseline;gap:10px;flex-wrap:wrap}
                .intel-main .intel-big-value strong{font-size:32px;line-height:40px;font-weight:800;font-variation-settings:'wdth' 125;color:var(--p)}
                .intel-main .intel-big-value span{font-size:13px;color:var(--onv)}
                .intel-main .intel-progress{height:8px;overflow:hidden;border-radius:4px;background:var(--sc2)}
                .intel-main .intel-progress i{display:block;height:100%;border-radius:inherit;background:var(--p);transform-origin:left;animation:intelGrow .9s cubic-bezier(.2,0,0,1) both}
                .intel-main .intel-journey{display:flex;flex-direction:column;max-height:440px;overflow:auto}
                .intel-main .intel-journey>div{display:flex;gap:12px;position:relative;padding:0 0 14px}
                .intel-main .intel-journey>div:before{content:'';position:absolute;left:5px;top:14px;bottom:0;width:2px;background:var(--olv)}
                .intel-main .intel-journey i{position:relative;z-index:1;width:12px;height:12px;margin-top:4px;flex:none;border-radius:50%;background:var(--p)}
                .intel-main .intel-journey strong,.intel-main .intel-journey small{display:block}
                .intel-main .intel-journey small{font-size:12px;color:var(--onv)}
                .intel-main .intel-journey strong{margin-top:2px;font-size:14px;color:var(--on)}
                .intel-main .intel-journey p{margin:2px 0 0;font-size:13px;color:var(--onv)}
                .intel-main .journey-guardian{background:var(--warn)!important}
                .intel-main .journey-support{background:var(--t)!important}
                .intel-main .journey-staff{background:var(--e)!important}
                .intel-main .intel-score{display:flex;align-items:center;gap:16px}
                .intel-main .intel-score>div{--score:0;display:grid;place-content:center;justify-items:center;width:88px;height:88px;flex:none;border-radius:50%;background:radial-gradient(circle at center,var(--scl) 60%,transparent 62%),conic-gradient(var(--p) calc(var(--score)*1%),var(--sc2) 0)}
                .intel-main .intel-score>div strong{font-size:22px;font-weight:800;color:var(--on)}
                .intel-main .intel-score>div span{font-size:11px;color:var(--onv)}
                .intel-main .intel-score section b,.intel-main .intel-score section small{display:block}
                .intel-main .intel-score section b{font-size:16px;color:var(--on)}
                .intel-main .intel-score section small{margin-top:2px;font-size:13px;color:var(--onv)}
                .intel-main .intel-accordion{display:flex;flex-direction:column;gap:4px;max-height:600px;overflow:auto}
                .intel-main .intel-accordion>details{border-radius:16px;background:var(--bg)}
                .intel-main .intel-accordion>details[open]{background:var(--sch)}
                .intel-main .intel-accordion>details>summary{display:flex;align-items:center;justify-content:space-between;gap:12px;padding:12px 14px;cursor:pointer;list-style:none}
                .intel-main .intel-accordion>details>summary::-webkit-details-marker{display:none}
                .intel-main .intel-accordion summary>span:first-child{min-width:0}
                .intel-main .intel-accordion summary strong,.intel-main .intel-accordion summary small{display:block}
                .intel-main .intel-accordion summary strong{margin-top:4px;font-size:14px;font-weight:600;color:var(--on)}
                .intel-main .intel-accordion summary small{margin-top:2px;font-size:12px;color:var(--onv)}
                .intel-main .intel-case-body{display:flex;flex-direction:column;gap:10px;padding:0 14px 14px}
                .intel-main .intel-case-body>p{margin:0;font-size:14px;line-height:20px;color:var(--on);white-space:pre-wrap}
                .intel-main .intel-case-body blockquote{margin:0;border-radius:16px 16px 16px 6px;background:var(--tc);color:var(--otc);padding:10px 14px}
                .intel-main .intel-case-body blockquote b{font-size:12px;font-weight:600;opacity:.9}
                .intel-main .intel-case-body blockquote p{margin:2px 0 0;font-size:14px;line-height:20px}
                .intel-main .intel-case-body code{display:block;overflow-wrap:anywhere;padding:10px 12px;border-radius:12px;background:var(--scl0);font:12px 'JetBrains Mono',monospace;color:var(--onv)}
                .intel-main .intel-case-actions{display:grid;gap:10px;padding-top:12px;border-top:1px solid var(--olv)}
                .intel-main .intel-badge{display:inline-flex;align-items:center;width:max-content;height:24px;margin-right:6px;border-radius:12px;padding:0 10px;font-size:11.5px;font-weight:700;background:var(--schh);color:var(--onv)}
                .intel-main :is(.badge-critical,.badge-major-outage,.badge-blocked,.badge-rejected,.badge-degraded){background:var(--ec);color:var(--oec)}
                .intel-main :is(.badge-warning,.badge-review,.badge-pending,.badge-partial-outage,.badge-maintenance,.badge-watch,.badge-open,.badge-investigating,.badge-waiting){background:var(--warnc);color:var(--onwarnc)}
                .intel-main :is(.badge-operational,.badge-healthy,.badge-meeting,.badge-approved,.badge-passed,.badge-signed,.badge-resolved,.badge-used,.badge-trusted,.badge-closed){background:var(--okc);color:var(--onokc)}
                .intel-main :is(.badge-support,.badge-appeal,.badge-bug,.badge-billing,.badge-other,.badge-info){background:var(--sc2);color:var(--osc2)}
                .intel-main .intel-resource{padding:12px 14px;border-radius:16px;background:var(--bg)}
                .intel-main .intel-resource>div:first-child{display:flex;align-items:center;justify-content:space-between;gap:8px}
                .intel-main .intel-resource strong{font-size:14px;font-weight:600;color:var(--on)}
                .intel-main .intel-resource .intel-progress{margin-top:8px}
                .intel-main .intel-resource>small{display:block;margin-top:6px;font-size:12px;color:var(--onv)}
                .intel-main .intel-war-timeline{display:flex;flex-direction:column;gap:6px}
                .intel-main .intel-war-timeline>div>*,.intel-main .intel-case-body p,.intel-main .intel-case-body blockquote,.intel-main .intel-row>*{min-width:0;overflow-wrap:anywhere}
                @media (pointer:coarse){.intel-main :is(.intel-button,.intel-tab,[data-tool-toggle],.intel-row-action .intel-button){min-height:48px}.intel-main .intel-pattern-help summary{width:32px;height:32px;font-size:13px}.intel-main .intel-check{min-height:48px;display:flex;flex-direction:row;align-items:center}}
                @media (max-width:760px){.intel-main .intel-war-timeline>div{grid-template-columns:1fr}}
                .intel-main .intel-war-timeline>div{display:grid;grid-template-columns:160px 1fr 130px;gap:10px;padding:10px 14px;border-radius:14px;background:var(--bg);font-size:13px}
                .intel-main .intel-war-timeline b{color:var(--on);font-weight:600}
                .intel-main .intel-war-timeline span{color:var(--on)}
                .intel-main .intel-war-timeline small{color:var(--onv)}
                .intel-main .intel-public-overall{display:flex;align-items:center;gap:12px;padding:14px 16px;border-radius:20px;background:var(--sch)}
                .intel-main .intel-public-overall>i{width:10px;height:10px;border-radius:5px;background:currentColor;flex:none}
                .intel-main .intel-public-overall span{flex:1}
                .intel-main .intel-public-overall small,.intel-main .intel-public-overall strong{display:block}
                .intel-main .intel-public-overall small{font-size:12px;opacity:.8}
                .intel-main .intel-public-overall strong{font-size:16px}
                .intel-main .intel-public-overall a{height:36px;padding:0 14px;border-radius:18px;background:var(--p);color:var(--op);font-weight:600;display:flex;align-items:center;text-decoration:none}
                .intel-main .intel-server-select{height:40px;display:inline-flex;align-items:center;gap:6px;border-radius:20px;background:var(--bg);color:var(--on);padding:0 6px 0 14px;font-weight:600}
                .intel-main .intel-server-select select{border:0;background:transparent;min-height:0;height:36px;padding:0 4px;color:var(--on);font-weight:600;min-width:120px}
                .intel-main .intel-server-select .dash-select-button{border:0!important;min-height:36px;padding:0 4px!important;background:transparent!important;font-weight:600}
                @keyframes intelGrow{from{transform:scaleX(0)}}
                @media(max-width:760px){.intel-main .intel-form-grid{grid-template-columns:1fr}.intel-main .intel-split{grid-template-columns:1fr}.intel-main :is(.intel-diff-metrics,.intel-delta-grid,.intel-storage-summary){grid-template-columns:1fr}.intel-main .intel-war-timeline>div{grid-template-columns:1fr}.intel-main .intel-inline-form>.intel-button{width:100%}}
                @media(prefers-reduced-motion:reduce){.intel-main .intel-progress i{animation:none!important}}
                </style>
                """;
    }

    private static String script() {
        return "<script>(function(){var ws=document.querySelector('.intel-workspace');if(!ws)return;var tab=ws.getAttribute('data-intel-tab'),key='dash.intel.open.'+tab;\n"
                + "function saved(){try{return JSON.parse(sessionStorage.getItem(key)||'[]');}catch(_){return [];}}\n"
                + "function persist(){var ids=[].map.call(ws.querySelectorAll('[data-tool][data-open]'),function(c){return c.getAttribute('data-tool');});try{sessionStorage.setItem(key,JSON.stringify(ids));}catch(_){}}\n"
                + "function setOpen(card,open,animate){var body=card.querySelector('[data-tool-body]'),btn=card.querySelector('[data-tool-toggle]');if(!body||!btn)return;\n"
                + " btn.setAttribute('aria-expanded',String(open));btn.querySelector('[data-tool-label]').textContent=open?'Close':'Open';btn.querySelector('[data-tool-icon]').textContent=open?'close':'arrow_forward';\n"
                + " if(open){card.setAttribute('data-open','');body.hidden=false;if(animate&&!m3.reduced())body.animate([{opacity:0,transform:'translateY(-8px)'},{opacity:1,transform:'none'}],{duration:350,easing:m3.STD});}\n"
                + " else if(animate&&!m3.reduced()&&!body.hidden){body.animate([{opacity:1},{opacity:0}],{duration:150,easing:'cubic-bezier(.3,0,1,1)'}).finished.then(function(){card.removeAttribute('data-open');body.hidden=true;persist();},function(){card.removeAttribute('data-open');body.hidden=true;persist();});}\n"
                + " else{card.removeAttribute('data-open');body.hidden=true;}}\n"
                + "var auto=(ws.getAttribute('data-autoopen')||'').split(',').filter(Boolean),keep=saved();\n"
                + "[].forEach.call(ws.querySelectorAll('[data-tool]'),function(c){var id=c.getAttribute('data-tool');if(auto.indexOf(id)>=0||keep.indexOf(id)>=0)setOpen(c,true,false);});\n"
                + "function reveal(c){setTimeout(function(){c.scrollIntoView({behavior:m3.reduced()?'auto':'smooth',block:'start'});},60);}\n"
                + "ws.addEventListener('click',function(e){var b=e.target.closest('[data-tool-toggle]');if(!b)return;var c=b.closest('[data-tool]');var open=!c.hasAttribute('data-open');setOpen(c,open,true);persist();if(open)reveal(c);});\n"
                + "[].forEach.call(document.querySelectorAll('[data-open-tool]'),function(b){b.addEventListener('click',function(){var c=ws.querySelector('[data-tool=\"'+b.getAttribute('data-open-tool')+'\"]');if(!c)return;if(!c.hasAttribute('data-open')){setOpen(c,true,true);persist();}reveal(c);});});\n"
                + "})();</script>";
    }

    private static String publicStyles() {
        return "<style>"
                + ":root{--bg:#0e1415;--scl:#161d1e;--sch:#252b2c;--on:#dee3e5;--onv:#bfc8ca;--olv:#3f484a;--ol:#899294;--p:#4fd8eb;--op:#00363d;--pc:#004f58;--opc:#97f0ff;--ok:#7ddc95;--okc:#1f5130;--onokc:#a8f5b8;--warn:#ffb951;--warnc:#5c4000;--onwarnc:#ffddb3;--e:#ffb4ab;--ec:#93000a;--oec:#ffdad6;--sc2:#334b4f;--osc2:#cde7ec;--exp:cubic-bezier(.38,1.21,.22,1);color-scheme:dark}"
                + "@media(prefers-color-scheme:light){:root{--bg:#f5fafb;--scl:#eff5f6;--sch:#e3e9ea;--on:#171d1e;--onv:#3f484a;--olv:#bfc8ca;--ol:#687273;--p:#006874;--op:#fff;--pc:#97f0ff;--opc:#001f24;--ok:#1e6b38;--okc:#a8f5b8;--onokc:#00210c;--warn:#7d5700;--warnc:#ffddb3;--onwarnc:#271900;--e:#ba1a1a;--ec:#ffdad6;--oec:#410002;--sc2:#cde7ec;--osc2:#051f23;color-scheme:light}}"
                + "*{box-sizing:border-box}body{margin:0;min-height:100vh;background:var(--bg);color:var(--on);font-family:'Roboto Flex',system-ui,sans-serif}"
                + ".material-symbols-rounded{font-family:'Material Symbols Rounded';font-weight:normal;font-style:normal;font-size:24px;line-height:1;display:inline-block;white-space:nowrap;-webkit-font-feature-settings:'liga';font-feature-settings:'liga';-webkit-font-smoothing:antialiased;font-variation-settings:'FILL' 1}"
                + "main{width:min(980px,calc(100% - 32px));margin:auto;padding:24px 0 48px;overflow-wrap:anywhere}header{display:flex;align-items:center;justify-content:space-between;gap:16px;margin-bottom:28px}"
                + ".brand{display:flex;align-items:center;gap:12px}.mark{position:relative;width:40px;height:40px}.mark svg{position:absolute;inset:0;fill:var(--p);animation:spin 20s linear infinite}.mark b{position:absolute;inset:0;display:grid;place-items:center;color:var(--op);font-weight:800}"
                + ".brand strong{font-size:18px;font-weight:650;font-variation-settings:'wdth' 112}header select{height:48px;border-radius:24px;border:1px solid var(--ol);background:transparent;color:var(--on);padding:0 14px;font:inherit;font-weight:600}"
                + ".hero{position:relative;overflow:hidden;display:flex;align-items:center;gap:24px;border-radius:48px 48px 48px 16px;padding:32px;background:var(--okc);color:var(--onokc);animation:pop .5s var(--exp)}"
                + ".hero-shape{position:absolute;right:-90px;bottom:-130px;fill:var(--ok);opacity:.25;animation:spin 60s linear infinite;pointer-events:none}"
                + ".hero.status-degraded,.hero.status-partial-outage,.hero.status-maintenance{background:var(--warnc);color:var(--onwarnc)}.hero.status-degraded .hero-shape,.hero.status-partial-outage .hero-shape,.hero.status-maintenance .hero-shape{fill:var(--warn)}"
                + ".hero.status-major-outage{background:var(--ec);color:var(--oec)}.hero.status-major-outage .hero-shape{fill:var(--e)}"
                + ".pulse{position:relative;display:grid;place-items:center;width:72px;height:72px;border-radius:24px;background:var(--bg);color:var(--ok);flex:none;animation:breathe 2.4s ease-in-out infinite}.pulse span{font-size:40px}"
                + ".status-degraded .pulse,.status-partial-outage .pulse,.status-maintenance .pulse{color:var(--warn)}.status-major-outage .pulse{color:var(--e)}"
                + ".hero-text{position:relative}.hero p{margin:0 0 4px;font-size:13px;font-weight:700;letter-spacing:.6px;text-transform:uppercase;opacity:.85}.hero h1{margin:0;font-size:clamp(32px,6vw,52px);line-height:1.1;font-weight:800;font-variation-settings:'wdth' 130;letter-spacing:-1px;text-transform:capitalize}.hero small{display:block;margin-top:8px;font-size:13px;opacity:.85}.hero .headline{margin-top:6px;font-size:16px;font-weight:600}.notices{margin-top:16px;background:var(--scl);border-radius:32px;padding:20px}"
                + ".layout{display:grid;grid-template-columns:1fr 1fr;gap:16px;margin-top:16px}.layout>div{background:var(--scl);border-radius:32px;padding:20px;min-width:0}.section-title{margin:0 0 12px;font-size:16px;font-weight:600}"
                + ".components{list-style:none;margin:0;padding:0;display:flex;flex-direction:column;gap:4px}.components li{display:grid;grid-template-columns:10px 1fr auto;align-items:center;gap:12px;padding:12px 14px;background:var(--bg)}"
                + ".components strong,.components small{display:block}.components strong{font-size:14px;font-weight:600}.components small{margin-top:2px;color:var(--onv);font-size:12px}"
                + ".chip{height:24px;padding:0 10px;border-radius:12px;background:var(--okc);color:var(--onokc);font-size:12px;font-weight:700;display:inline-flex;align-items:center;white-space:nowrap;text-transform:capitalize}"
                + ".chip.status-degraded,.chip.status-partial-outage,.chip.status-maintenance{background:var(--warnc);color:var(--onwarnc)}.chip.status-major-outage{background:var(--ec);color:var(--oec)}"
                + ".status-dot{width:10px;height:10px;border-radius:5px;background:var(--ok)}.status-dot.status-degraded,.status-dot.status-partial-outage,.status-dot.status-maintenance{background:var(--warn)}.status-dot.status-major-outage{background:var(--e)}"
                + ".incidents{display:flex;flex-direction:column;gap:8px}.incidents article{border-radius:20px;padding:14px 16px;background:var(--bg);animation:pop .4s var(--exp) both}.incidents article>div{display:flex;align-items:center;justify-content:space-between;gap:8px}"
                + ".incident-severity{height:24px;padding:0 10px;border-radius:12px;background:var(--sc2);color:var(--osc2);font-size:12px;font-weight:700;display:inline-flex;align-items:center;text-transform:capitalize}.severity-critical,.severity-major{background:var(--ec);color:var(--oec)}"
                + ".incidents time,.incidents small{font-size:12px;color:var(--onv)}.incidents h2{margin:10px 0 4px;font-size:15px;font-weight:650}.incidents p{margin:0 0 8px;color:var(--onv);font-size:14px;line-height:1.5}"
                + ".empty{display:flex;flex-direction:column;align-items:center;justify-content:center;gap:8px;min-height:120px;border-radius:20px;background:var(--bg);color:var(--onv);font-size:14px}.empty span{font-size:32px;color:var(--ok)}"
                + "footer{text-align:center;margin-top:28px;color:var(--onv);font-size:12px}"
                + "@keyframes spin{to{transform:rotate(360deg)}}@keyframes pop{from{opacity:0;transform:scale(.96)}to{opacity:1;transform:none}}@keyframes breathe{50%{transform:scale(1.05)}}"
                + "@media(max-width:720px){.layout{grid-template-columns:1fr}.hero{padding:24px;flex-direction:column;align-items:flex-start}.components li{grid-template-columns:10px 1fr}.components b{grid-column:2;justify-self:start}}"
                + "@media(prefers-reduced-motion:reduce){*,*::before,*::after{animation:none!important;transition:none!important}}</style>";
    }

    public record ServerOption(long id, String name, boolean online) {
    }

    public record RuntimeMetrics(boolean online, double tps, double mspt, long memoryMb, int players) {
        public static RuntimeMetrics offline() {
            return new RuntimeMetrics(false, 0.0, 0.0, 0L, 0);
        }
    }
}
