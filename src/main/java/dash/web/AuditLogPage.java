package dash.web;

import dash.Dash;
import dash.adm.SecUi;
import dash.data.AuditDataManager;
import dash.data.AuditDataManager.AuditEntry;
import dash.security.ClientIp;

import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Audit log in the "Dash M3 Expressive v2" design language: every raw action code is turned into a readable sentence,
 * grouped by day and filterable by category, with the original record one click away.
 */
public class AuditLogPage {

    private static final Pattern KV = Pattern.compile("(\\w+)=('[^']*'|\"[^\"]*\"|\\S+)");
    private static final DateTimeFormatter TIME = DateTimeFormatter.ofPattern("HH:mm:ss", Locale.ROOT);
    private static final DateTimeFormatter DAY = DateTimeFormatter.ofPattern("EEEE, d MMMM yyyy", Locale.ENGLISH);

    /** Category id, label, icon, container colour, on-container colour. */
    private static final String[][] CATEGORIES = {
            {"access", "Sign-ins & accounts", "badge", "var(--okc)", "var(--onokc)"},
            {"security", "Security", "gpp_maybe", "var(--ec)", "var(--oec)"},
            {"server", "Server", "dns", "var(--warnc)", "var(--onwarnc)"},
            {"players", "Players", "group", "var(--pc)", "var(--opc)"},
            {"files", "Files & plugins", "folder", "var(--sc2)", "var(--osc2)"},
            {"guardian", "Guardian", "shield", "var(--tc)", "var(--otc)"},
            {"intel", "Intelligence & AI", "neurology", "var(--tc)", "var(--otc)"},
            {"other", "Other", "receipt_long", "var(--schh)", "var(--onv)"}
    };

    private static final int PAGE_SIZE = 100;

    public static String render(String searchQuery) {
        return render(searchQuery, 1);
    }

    public static String render(String searchQuery, int requestedPage) {
        AuditDataManager auditMgr = Dash.getAuditDataManager();
        List<AuditEntry> entries;
        int totalCount = 0;
        int matchCount = 0;
        boolean searching = searchQuery != null && !searchQuery.isBlank();
        int page = Math.max(1, requestedPage);
        if (auditMgr != null) {
            totalCount = auditMgr.countLogs();
            matchCount = searching ? auditMgr.countSearch(searchQuery.trim()) : totalCount;
            int pages = Math.max(1, (matchCount + PAGE_SIZE - 1) / PAGE_SIZE);
            page = Math.min(page, pages);
            int offset = (page - 1) * PAGE_SIZE;
            entries = searching ? auditMgr.searchLogs(searchQuery.trim(), PAGE_SIZE, offset) : auditMgr.getRecentLogs(PAGE_SIZE, offset);
        } else {
            entries = List.of();
        }
        String q = searchQuery == null ? "" : searchQuery;
        ZoneId zone = ZoneId.systemDefault();

        Map<String, Integer> counts = new LinkedHashMap<>();
        int blocked = 0;
        int notable = 0;
        for (AuditEntry entry : entries) {
            counts.merge(category(entry.action()), 1, Integer::sum);
            String flag = flag(entry.action() == null ? "" : entry.action().toUpperCase(Locale.ROOT));
            if ("blocked".equals(flag)) {
                blocked++;
            } else if ("notable".equals(flag)) {
                notable++;
            }
        }
        int attention = blocked + notable;
        String encodedQuery = q.isBlank() ? "" : java.net.URLEncoder.encode(q.trim(), java.nio.charset.StandardCharsets.UTF_8);

        StringBuilder html = new StringBuilder(64_000).append(SecUi.open("audit"));
        String shown = entries.isEmpty() ? M3.num(totalCount) + " records"
                : "Showing " + M3.num((page - 1) * PAGE_SIZE + 1) + "-" + M3.num((page - 1) * PAGE_SIZE + entries.size()) + " of " + M3.num(matchCount);
        String stats = SecUi.stat(M3.num(totalCount), "Records", "")
                + SecUi.stat(Integer.toString(blocked), "Blocked on this page", blocked > 0 ? "err" : "")
                + SecUi.stat(Integer.toString(notable), "Notable on this page", notable > 0 ? "warn" : "");
        SecUi.heroSlim();
        html.append(SecUi.hero(blocked > 0 ? "warn" : "info", "history", 5, "Audit log",
                blocked > 0 ? "Something was blocked recently" : "Everything the panel did, in order",
                "Every panel action is recorded with who did it, when and from where. Click an entry to see the original record.",
                SecUi.link("outline", "download", "Export CSV", "/audit/export?format=csv" + (encodedQuery.isEmpty() ? "" : "&q=" + encodedQuery), null), stats));

        html.append("<section class=\"sx-card sx-au-bar\"><form method=\"get\" action=\"/audit\" class=\"sx-au-search\"><span class=\"material-symbols-rounded\" aria-hidden=\"true\">search</span>")
                .append("<input name=\"q\" type=\"search\" aria-label=\"Search the audit log\" value=\"").append(M3.esc(q))
                .append("\" placeholder=\"Search people, actions, IPs…\" autocomplete=\"off\">")
                .append(SecUi.smallButton("filled", "search", "Search", null)).append("</form>")
                .append(q.isBlank() ? "" : SecUi.link("outline", "close", "Clear", "/audit", null))
                .append("<span class=\"sp\"></span>").append(SecUi.chip(shown, "neutral")).append("</section>");

        html.append("<div id=\"au-filters\" class=\"sx-seg\" role=\"radiogroup\" aria-label=\"Category\">")
                .append("<label class=\"sx-fc\"><input type=\"radio\" name=\"au-cat\" value=\"all\" hidden checked><span>All · ").append(entries.size()).append("</span></label>");
        if (attention > 0) {
            html.append("<label class=\"sx-fc warn\"><input type=\"radio\" name=\"au-cat\" value=\"attention\" hidden><span class=\"material-symbols-rounded\" aria-hidden=\"true\">priority_high</span><span>Needs attention · ")
                    .append(attention).append("</span></label>");
        }
        for (String[] c : CATEGORIES) {
            Integer n = counts.get(c[0]);
            if (n == null) continue;
            html.append("<label class=\"sx-fc\"><input type=\"radio\" name=\"au-cat\" value=\"").append(c[0]).append("\" hidden><span class=\"material-symbols-rounded\" aria-hidden=\"true\">")
                    .append(c[2]).append("</span><span>").append(c[1]).append(" · ").append(n).append("</span></label>");
        }
        html.append("</div>");

        html.append("<section class=\"sx-card sx-au-list\" id=\"au-list\">");
        LocalDate lastDay = null;
        for (AuditEntry entry : entries) {
            LocalDate day = Instant.ofEpochMilli(entry.timestamp()).atZone(zone).toLocalDate();
            if (!day.equals(lastDay)) {
                html.append("<div class=\"au-day\" data-au-day>").append(dayLabel(day)).append("</div>");
                lastDay = day;
            }
            html.append(row(entry, zone));
        }
        if (entries.isEmpty()) {
            html.append(SecUi.empty("receipt_long", q.isBlank() ? "No audit records yet" : "Nothing matches “" + q + "”", "Every panel action is recorded here.", null));
        }
        html.append("<div id=\"au-none\" class=\"au-none\" hidden>No records in this category.</div></section>");
        int totalPages = Math.max(1, (matchCount + PAGE_SIZE - 1) / PAGE_SIZE);
        if (totalPages > 1) {
            String base = "/audit?" + (q.isBlank() ? "" : "q=" + encodedQuery + "&");
            html.append("<div class=\"sx-pager\">")
                    .append(page > 1 ? SecUi.link("outline", "chevron_left", "Newer", base + "page=" + (page - 1), null) : "")
                    .append("<span class=\"sx-small\">Page ").append(page).append(" of ").append(totalPages).append("</span>")
                    .append(page < totalPages ? SecUi.link("outline", "chevron_right", "Older", base + "page=" + (page + 1), null) : "")
                    .append("</div>");
        }
        html.append(SecUi.close());
        return HtmlTemplate.page("Audit Log", "/audit", html.toString());
    }

    /** "blocked" for refused or failed actions, "notable" for the few that deserve a second look, else empty. */
    private static String flag(String action) {
        if (action.endsWith("_FAILED") || action.endsWith("_BLOCKED") || action.equals("ACCESS_DENIED")) return "blocked";
        if (action.equals("STOP") || action.equals("RESTART") || action.equals("USER_DELETE") || action.equals("FILE_DELETE") || action.equals("BAN")) return "notable";
        return "";
    }

    /** CSV export of audit entries; cells that a spreadsheet could read as a formula are prefixed with a quote. */
    public static String csv(List<AuditEntry> entries) {
        StringBuilder out = new StringBuilder("id,timestamp,time,user,action,ip,details\r\n");
        for (AuditEntry entry : entries) {
            out.append(entry.id()).append(',').append(entry.timestamp()).append(',')
                    .append(csvCell(entry.getFormattedTime())).append(',').append(csvCell(entry.username())).append(',')
                    .append(csvCell(entry.action())).append(',').append(csvCell(entry.ipAddress())).append(',')
                    .append(csvCell(entry.details())).append("\r\n");
        }
        return out.toString();
    }

    private static String csvCell(String value) {
        String text = value == null ? "" : value;
        if (!text.isEmpty() && "=+-@\t\r".indexOf(text.charAt(0)) >= 0) {
            text = "'" + text;
        }
        return "\"" + text.replace("\"", "\"\"") + "\"";
    }

    private static String dayLabel(LocalDate day) {
        LocalDate today = LocalDate.now();
        if (day.equals(today)) return "Today";
        if (day.equals(today.minusDays(1))) return "Yesterday";
        return DAY.format(day);
    }

    private static String row(AuditEntry entry, ZoneId zone) {
        String action = entry.action() == null ? "" : entry.action().toUpperCase(Locale.ROOT);
        String details = entry.details() == null ? "" : entry.details();
        Map<String, String> kv = fields(details);
        String actor = actor(entry.username(), kv);
        String[] cat = categoryInfo(category(action));
        boolean suspicious = isSuspicious(actor);
        String shownActor = suspicious ? "an unknown visitor" : actor;
        String ip = entry.ipAddress() == null ? "" : entry.ipAddress();
        if (ip.isBlank()) ip = kv.getOrDefault("ip", "");
        String sentence = sentence(action, shownActor, details, kv);

        StringBuilder html = new StringBuilder(1_200);
        String flag = flag(action);
        html.append("<div class=\"au-row\" role=\"button\" tabindex=\"0\" aria-expanded=\"false\" data-cat=\"").append(cat[0]).append("\" data-flag=\"").append(flag).append("\">")
                .append("<span class=\"au-node\"><span class=\"material-symbols-rounded\" aria-hidden=\"true\">").append(icon(action, cat[2])).append("</span></span>")
                .append("<div class=\"au-body\"><div class=\"au-sentence\">").append(sentence).append("</div><div class=\"au-meta\"><span class=\"au-time\">")
                .append(TIME.format(Instant.ofEpochMilli(entry.timestamp()).atZone(zone))).append("</span>");
        if (!ip.isBlank()) {
            boolean proxy = ClientIp.isTrustedProxy(ip);
            html.append("<span class=\"au-ip\"><span class=\"material-symbols-rounded\" aria-hidden=\"true\">lan</span>").append(M3.esc(ip)).append("</span>");
            if (proxy) {
                html.append("<span class=\"au-proxy\" title=\"A private or local address: usually your reverse proxy or LAN. Newer entries record the visitor's real IP when the proxy forwards it.\">local / proxy</span>");
            }
        }
        if (suspicious) {
            html.append(SecUi.chip("Suspicious input", "err"));
        }
        if ("blocked".equals(flag)) {
            html.append(SecUi.chip("Blocked", "err"));
        } else if ("notable".equals(flag)) {
            html.append(SecUi.chip("Notable", "warn"));
        }
        html.append("<span class=\"au-code\">").append(M3.esc(action)).append("</span></div>")
                .append("<div class=\"au-rawwrap\"><div class=\"au-rawin\"><pre class=\"au-raw\">")
                .append(M3.esc("user: " + (entry.username() == null ? "" : entry.username()) + "\n" + details)).append("</pre></div></div></div>")
                .append("<span class=\"material-symbols-rounded au-chev\" aria-hidden=\"true\">expand_more</span></div>");
        return html.toString();
    }

    private static Map<String, String> fields(String details) {
        Map<String, String> kv = new LinkedHashMap<>();
        Matcher m = KV.matcher(details);
        while (m.find()) {
            String v = m.group(2);
            if ((v.startsWith("'") && v.endsWith("'")) || (v.startsWith("\"") && v.endsWith("\""))) {
                v = v.substring(1, v.length() - 1);
            }
            kv.putIfAbsent(m.group(1).toLowerCase(Locale.ROOT), v);
        }
        return kv;
    }

    /** The person behind the record: stored user, else actor=/user=/admin= from the details. */
    private static String actor(String stored, Map<String, String> kv) {
        if (stored != null && !stored.isBlank() && !"SYSTEM".equalsIgnoreCase(stored) && !"null".equalsIgnoreCase(stored)) {
            return stored;
        }
        for (String key : new String[]{"actor", "user", "admin", "by", "username"}) {
            String v = kv.get(key);
            if (v != null && !v.isBlank() && !"anonymous".equalsIgnoreCase(v)) {
                return v;
            }
        }
        return "System";
    }

    private static boolean isSuspicious(String actor) {
        if (actor == null) return false;
        return actor.length() > 40 || actor.contains("{") || actor.contains("\"") || actor.contains(";")
                || actor.toUpperCase(Locale.ROOT).matches(".*\\b(SELECT|UNION|DROP|INSERT|UPDATE|DELETE)\\b.*") || actor.contains("<");
    }

    private static String b(String text) {
        return "<b style=\"font-weight:650\">" + M3.esc(text) + "</b>";
    }

    private static String sentence(String action, String actor, String details, Map<String, String> kv) {
        String who = b(actor);
        String player = kv.getOrDefault("player", kv.getOrDefault("target", ""));
        if (player.isEmpty() && details.startsWith("Target: ")) {
            int end = details.indexOf(" from ");
            player = end > 8 ? details.substring(8, end) : details.substring(8);
        }
        String p = player.isEmpty() ? "a player" : b(player);
        String path = kv.getOrDefault("path", "");
        switch (action) {
            case "LOGIN": return who + " signed in";
            case "LOGOUT": return "A session ended (signed out or expired)";
            case "LOGIN_FAILED": return "Failed sign-in attempt for " + who;
            case "ACCESS_DENIED": return who + " tried to open " + b(path.isEmpty() ? "a page" : path) + " without permission"
                    + (kv.containsKey("required") ? " <span style=\"color:var(--onv)\">(needs " + M3.esc(kv.get("required")) + ")</span>" : "");
            case "CSRF_BLOCKED": return "Blocked a request to " + b(path.isEmpty() ? "the panel" : path) + " that did not come from a panel page";
            case "SSO_REJECTED": return "Rejected a NeoDash single sign-on attempt";
            case "REGISTER", "REGISTRATION": return who + " created a panel account";
            case "REGISTRATION_PENDING": return "A new account is waiting for approval";
            case "REGISTRATION_APPROVAL": return who + " approved a pending account";
            case "REGISTRATION_DENIED": return who + " denied a pending account";
            case "INVITE_CODE_GENERATED", "REGISTER_CODE_GENERATED", "SETUP_CODE_GENERATED": return who + " created an invite / registration code";
            case "SETUP_COMPLETE": return "The panel setup was completed";
            case "USER_DELETE", "USER_DELETED": return who + " deleted the account " + b(kv.getOrDefault("target", kv.getOrDefault("deleted", "")));
            case "USER_DELETE_BLOCKED": return who + " tried to delete a protected account";
            case "ROLE_CHANGE": return who + " changed a user's role";
            case "ROLE_CHANGE_BLOCKED": return who + " tried a role change that was not allowed";
            case "ROLE_CREATED": return who + " created the rank " + b(kv.getOrDefault("role", ""));
            case "ROLE_DELETED": return who + " deleted the rank " + b(kv.getOrDefault("role", ""));
            case "ROLE_PERMISSIONS_UPDATED": return who + " updated permissions of " + b(kv.getOrDefault("role", "a rank"))
                    + " <span style=\"color:var(--onv)\">(+" + M3.esc(kv.getOrDefault("add", "0")) + " / −" + M3.esc(kv.getOrDefault("remove", "0")) + ")</span>";
            case "ROLE_PERMISSIONS_BLOCKED", "ROLE_CREATE_BLOCKED": return who + " tried a rank change that was not allowed";
            case "ROLE_VALUE_UPDATED": return who + " changed the value of " + b(kv.getOrDefault("role", "a rank"));
            case "MAIN_ADMIN_TRANSFER": return who + " transferred the main admin role";
            case "RESTART", "INGAME_UI_RESTART": return who + " restarted the server";
            case "STOP": return who + " stopped the server";
            case "COMMAND": {
                String cmd = kv.getOrDefault("cmd", "");
                if (cmd.isEmpty() && details.startsWith("'")) {
                    int end = details.indexOf("' executed");
                    cmd = end > 1 ? details.substring(1, end) : "";
                }
                return who + " ran the command " + "<code style=\"font-family:'JetBrains Mono',monospace;background:var(--bg);padding:1px 6px;border-radius:6px\">/" + M3.esc(cmd) + "</code>";
            }
            case "SCHEDULED_COMMAND": return "A scheduled task ran a command";
            case "SCHEDULED_BROADCAST": return "A scheduled task sent a broadcast";
            case "TASK_ADD": return who + " created a scheduled task";
            case "TASK_DELETE": return who + " deleted a scheduled task";
            case "TASK_TOGGLE": return who + " paused or resumed a scheduled task";
            case "KICK": return who + " kicked " + p;
            case "BAN": return who + " banned " + p;
            case "FREEZE": return who + " froze " + p;
            case "UNFREEZE": return who + " unfroze " + p;
            case "MUTE": return who + " muted or unmuted " + p;
            case "WHITELIST_ADD": return who + " added " + p + " to the whitelist";
            case "WHITELIST_REMOVE": return who + " removed " + p + " from the whitelist";
            case "TELEPORT_COORDS", "TELEPORT_TO_PLAYER": return who + " teleported " + p;
            case "GIVE_ITEM": return who + " gave an item to " + p;
            case "GIVE_ENDERCHEST": return who + " put an item into the ender chest of " + p;
            case "ADD_NOTE": return who + " added a note to " + p;
            case "DELETE_NOTE": return who + " deleted a player note";
            case "STAFF_WORKFLOW_CREATE": return who + " filed a ticket";
            case "STAFF_WORKFLOW_STATUS": return who + " changed a ticket's status";
            case "STAFF_WORKFLOW_REPLY": return who + " replied to a ticket";
            case "STAFF_WORKFLOW_DELETE": return who + " deleted a ticket";
            case "PUBLIC_REPORT_LINK_CREATE": return who + " created a one-time report link";
            case "PUBLIC_REPORT_SUBMIT": return "A player submitted a report through a one-time link";
            case "PUBLIC_REPORT_LINK_PLAYER": return "A report link was opened";
            case "FILE_EDIT": return who + " edited a file";
            case "FILE_DELETE": return who + " deleted " + b(kv.getOrDefault("path", "a file"));
            case "FILE_RENAME": return who + " renamed a file";
            case "PLUGIN_DELETE": return who + " deleted a " + HtmlTemplate.PLUGIN_WORD.toLowerCase(Locale.ROOT) + " jar";
            case "PLUGIN_BROWSER_INSTALL": return who + " installed a " + HtmlTemplate.PLUGIN_WORD.toLowerCase(Locale.ROOT) + " from the browser";
            case "DATAPACK_TOGGLE": return who + " enabled or disabled a datapack";
            case "DATAPACK_DELETE": return who + " deleted a datapack";
            case "FEATURE_SETTINGS_SAVE": return who + " changed feature availability";
            case "UI_LANGUAGE_SET": return who + " changed their panel language";
            case "NOTIFICATION_SETTINGS_SAVE": return who + " changed notification routing";
            case "NOTIFICATION_TEST": return who + " sent a test notification";
            case "SPARK_PROFILE": return who + " started a spark profile";
            case "ACTION_GUARDRAIL": return "A guardrail held back " + b(kv.getOrDefault("action", "an action")) + " by " + who;
            case "INTELLIGENCE": return who + " " + intelligenceVerb(kv.getOrDefault("action", ""));
            default:
                break;
        }
        if (action.startsWith("BACKUP_")) return who + " " + (action.contains("DELETE") ? "deleted a backup" : action.contains("SCHEDULE") ? "changed the backup schedule" : "created a backup");
        if (action.startsWith("UPLOAD_")) return who + " uploaded " + b(kv.getOrDefault("file", details.startsWith("File: ") ? details.substring(6).split(" from ")[0] : "a file"));
        if (action.startsWith("PLUGIN_")) return who + " " + action.substring(7).toLowerCase(Locale.ROOT).replace('_', ' ') + " a " + HtmlTemplate.PLUGIN_WORD.toLowerCase(Locale.ROOT);
        if (action.startsWith("SETTING") || action.startsWith("GAMERULE")) return who + " changed a server setting";
        if (action.startsWith("GUARDIAN_")) return who + " · Guardian: " + M3.esc(action.substring(9).toLowerCase(Locale.ROOT).replace('_', ' '));
        String clean = details.replaceAll("\\s+ip=\\S+", "").trim();
        return who + " · " + M3.esc(action.toLowerCase(Locale.ROOT).replace('_', ' ')) + (clean.isEmpty() ? "" : " <span style=\"color:var(--onv)\">" + M3.esc(clean.length() > 140 ? clean.substring(0, 140) + "…" : clean) + "</span>");
    }

    private static String intelligenceVerb(String action) {
        String a = action.startsWith("intel_") ? action.substring(6) : action;
        return switch (a) {
            case "status_update" -> "updated the public status page";
            case "status_component" -> "changed a public status component";
            case "status_delete", "status_incident_delete" -> "removed a public status message";
            case "guardrail_save" -> "saved a guardrail";
            case "guardrail_delete" -> "deleted a guardrail";
            case "snapshot", "snapshot_create" -> "captured a server snapshot";
            default -> "used Intelligence <span style=\"color:var(--onv)\">(" + M3.esc(a.replace('_', ' ')) + ")</span>";
        };
    }

    private static String icon(String action, String fallback) {
        if (action.equals("LOGIN")) return "login";
        if (action.equals("LOGOUT")) return "logout";
        if (action.contains("FAILED") || action.contains("DENIED") || action.contains("BLOCKED") || action.contains("REJECTED")) return "block";
        if (action.equals("RESTART") || action.equals("INGAME_UI_RESTART")) return "restart_alt";
        if (action.equals("STOP")) return "power_settings_new";
        if (action.equals("COMMAND") || action.startsWith("SCHEDULED")) return "terminal";
        if (action.equals("KICK")) return "logout";
        if (action.equals("BAN")) return "gavel";
        if (action.contains("WHITELIST")) return "verified_user";
        if (action.contains("TELEPORT")) return "my_location";
        if (action.contains("BACKUP")) return "backup";
        if (action.contains("UPLOAD")) return "upload";
        return fallback;
    }

    private static String category(String action) {
        String a = action == null ? "" : action.toUpperCase(Locale.ROOT);
        if (a.equals("CSRF_BLOCKED") || a.equals("ACCESS_DENIED") || a.endsWith("_BLOCKED") || a.equals("ACTION_GUARDRAIL") || a.equals("SSO_REJECTED")
                || a.equals("LOGIN_FAILED") || a.endsWith("_FAILED") || a.equals("GUARDRAIL_CHANGE") || a.equals("JIT_GRANT")
                || a.equals("REGISTRATION_RATE_LIMITED")) return "security";
        if (a.startsWith("LOGIN") || a.equals("LOGOUT") || a.startsWith("REGISTER") || a.startsWith("REGISTRATION") || a.startsWith("USER_")
                || a.startsWith("ROLE_") || a.startsWith("INVITE") || a.startsWith("SETUP") || a.equals("MAIN_ADMIN_TRANSFER") || a.equals("UI_LANGUAGE_SET")) return "access";
        if (a.startsWith("GUARDIAN")) return "guardian";
        if (a.startsWith("INTELLIGENCE") || a.startsWith("MCP_") || a.equals("AI_REMOVED") || a.equals("OPERATIONS") || a.equals("DASH_DOCTOR_ACTION")) return "intel";
        if (a.startsWith("FILE") || a.startsWith("UPLOAD") || a.startsWith("PLUGIN") || a.startsWith("DATAPACK")) return "files";
        if (a.equals("KICK") || a.equals("BAN") || a.contains("FREEZE") || a.equals("MUTE") || a.startsWith("WHITELIST") || a.startsWith("TELEPORT")
                || a.startsWith("GIVE") || a.contains("NOTE") || a.startsWith("STAFF") || a.startsWith("PUBLIC_REPORT")) return "players";
        if (a.equals("RESTART") || a.equals("STOP") || a.equals("COMMAND") || a.startsWith("SCHEDULED") || a.startsWith("TASK") || a.startsWith("BACKUP")
                || a.startsWith("SETTING") || a.startsWith("GAMERULE") || a.startsWith("FEATURE") || a.startsWith("NOTIFICATION") || a.equals("SPARK_PROFILE")
                || a.equals("INGAME_UI_RESTART")) return "server";
        return "other";
    }

    private static String[] categoryInfo(String id) {
        for (String[] c : CATEGORIES) {
            if (c[0].equals(id)) return c;
        }
        return CATEGORIES[CATEGORIES.length - 1];
    }
}
