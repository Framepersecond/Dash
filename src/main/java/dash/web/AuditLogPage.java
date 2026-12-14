package dash.web;

import dash.Dash;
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
        for (AuditEntry entry : entries) {
            counts.merge(category(entry.action()), 1, Integer::sum);
        }

        StringBuilder html = new StringBuilder(64_000);
        html.append("<style>.au-row{display:flex;align-items:flex-start;gap:14px;padding:12px 14px;border-radius:20px;cursor:pointer;transition:background var(--dur-s) var(--std)}")
                .append(".au-row:hover{background:var(--sch)}.au-row:active{background:var(--schh)}.au-row[aria-expanded=true]{background:var(--sch)}")
                // details open and close by animating the grid track (no height measuring, no display switch)
                .append(".au-rawwrap{display:grid;grid-template-rows:0fr;visibility:hidden;transition:grid-template-rows .3s var(--std),visibility 0s .3s}.au-rawin{overflow:hidden;min-height:0}")
                .append(".au-row[aria-expanded=true] .au-rawwrap{grid-template-rows:1fr;visibility:visible;transition:grid-template-rows .3s var(--std),visibility 0s 0s}")
                .append(".au-chev{transition:transform .3s var(--std)}.au-row[aria-expanded=true] .au-chev{transform:rotate(180deg)}")
                .append(".au-meta{display:flex;align-items:center;gap:6px 10px;flex-wrap:wrap;font-size:12px;color:var(--onv);margin-top:2px}</style>")
                .append("<div data-screen-label=\"Audit Log\" style=\"display:flex;flex-direction:column;gap:16px\">")
                .append("<div style=\"display:flex;align-items:center;gap:8px;flex-wrap:wrap\">")
                .append("<form method=\"get\" action=\"/audit\" style=\"display:flex;flex:1 1 280px;max-width:520px;min-width:0;margin:0\"><label style=\"display:flex;align-items:center;gap:8px;height:48px;padding:0 6px 0 16px;border-radius:24px;border:1px solid var(--ol);flex:1;min-width:0;color:var(--onv);box-sizing:border-box\"><span class=\"material-symbols-rounded\" aria-hidden=\"true\" style=\"font-size:20px\">manage_search</span>")
                .append("<input name=\"q\" type=\"search\" aria-label=\"Search the audit log\" value=\"").append(M3.esc(q)).append("\" placeholder=\"Search people, actions, IPs…\" autocomplete=\"off\" style=\"border:0;background:none;outline:none;color:var(--on);font-size:15px;flex:1;min-width:0;padding:0;box-shadow:none\">")
                .append("<button style=\"height:40px;padding:0 16px;border:0;border-radius:20px;background:var(--p);color:var(--op);font-weight:600;cursor:pointer\">Search</button></label></form>")
                .append(q.isBlank() ? "" : M3.linkButton("outline", "close", "Clear", "/audit", null))
                .append("<span style=\"flex:1\"></span>")
                .append(M3.linkButton("outline", "download", "Export CSV", "/audit/export?format=csv" + (q.isBlank() ? "" : "&q=" + java.net.URLEncoder.encode(q.trim(), java.nio.charset.StandardCharsets.UTF_8)), null))
                .append(M3.chip(entries.isEmpty() ? M3.num(totalCount) + " records"
                        : "Showing " + M3.num((page - 1) * PAGE_SIZE + 1) + "-" + M3.num((page - 1) * PAGE_SIZE + entries.size())
                                + " of " + M3.num(matchCount), "neutral")).append("</div>");

        // Category filter chips
        html.append("<div id=\"au-filters\" style=\"display:flex;gap:8px;flex-wrap:wrap\">")
                .append("<label class=\"m3-fchip\"><input type=\"radio\" name=\"au-cat\" value=\"all\" hidden checked><span class=\"material-symbols-rounded m3-fchip-check\">check</span>All · ")
                .append(entries.size()).append("</label>");
        for (String[] c : CATEGORIES) {
            Integer n = counts.get(c[0]);
            if (n == null) continue;
            html.append("<label class=\"m3-fchip\"><input type=\"radio\" name=\"au-cat\" value=\"").append(c[0]).append("\" hidden><span class=\"material-symbols-rounded m3-fchip-check\">check</span><span class=\"material-symbols-rounded\" style=\"font-size:18px\">")
                    .append(c[2]).append("</span>").append(c[1]).append(" · ").append(n).append("</label>");
        }
        html.append("</div>");

        html.append("<section style=\"background:var(--scl);border-radius:32px;padding:12px 8px;display:flex;flex-direction:column;gap:2px\" id=\"au-list\">");
        LocalDate lastDay = null;
        for (AuditEntry entry : entries) {
            LocalDate day = Instant.ofEpochMilli(entry.timestamp()).atZone(zone).toLocalDate();
            if (!day.equals(lastDay)) {
                html.append("<div data-au-day style=\"padding:14px 14px 6px;font-size:12px;font-weight:700;letter-spacing:.6px;color:var(--onv);text-transform:uppercase\">")
                        .append(dayLabel(day)).append("</div>");
                lastDay = day;
            }
            html.append(row(entry, zone));
        }
        if (entries.isEmpty()) {
            html.append(M3.empty("receipt_long", q.isBlank() ? "No audit records yet" : "Nothing matches “" + q + "”", "Every panel action is recorded here."));
        }
        html.append("<div id=\"au-none\" hidden style=\"padding:32px;text-align:center;color:var(--onv)\">No records in this category.</div></section>");
        int totalPages = Math.max(1, (matchCount + PAGE_SIZE - 1) / PAGE_SIZE);
        if (totalPages > 1) {
            String base = "/audit?" + (q.isBlank() ? "" : "q=" + java.net.URLEncoder.encode(q.trim(), java.nio.charset.StandardCharsets.UTF_8) + "&");
            html.append("<div style=\"display:flex;align-items:center;gap:8px;justify-content:center\">")
                    .append(page > 1 ? M3.linkButton("outline", "chevron_left", "Newer", base + "page=" + (page - 1), null) : "")
                    .append("<span style=\"font-size:13px;color:var(--onv)\">Page ").append(page).append(" of ").append(totalPages).append("</span>")
                    .append(page < totalPages ? M3.linkButton("outline", "chevron_right", "Older", base + "page=" + (page + 1), null) : "")
                    .append("</div>");
        }
        html.append("</div>");
        html.append("<script>(function(){var list=document.getElementById('au-list');if(!list)return;\n")
                .append("list.addEventListener('click',function(e){var r=e.target.closest('.au-row');if(!r||e.target.closest('a'))return;r.setAttribute('aria-expanded',r.getAttribute('aria-expanded')==='true'?'false':'true');});\n")
                .append("list.addEventListener('keydown',function(e){var r=e.target.closest('.au-row');if(r&&(e.key==='Enter'||e.key===' ')){e.preventDefault();r.click();}});\n")
                .append("var f=document.getElementById('au-filters');f.addEventListener('change',function(){var v=(f.querySelector('input:checked')||{}).value||'all',n=0;\n")
                .append("[].forEach.call(list.querySelectorAll('.au-row'),function(r){var on=v==='all'||r.getAttribute('data-cat')===v,was=r.hidden;r.hidden=!on;if(on){n++;if(was&&r.animate&&!m3.reduced())r.animate([{opacity:0,transform:'translateY(4px)'},{opacity:1,transform:'none'}],{duration:150,easing:m3.STD});}});\n")
                .append("[].forEach.call(list.querySelectorAll('[data-au-day]'),function(d){var x=d.nextElementSibling,any=false;while(x&&!x.hasAttribute('data-au-day')){if(x.classList.contains('au-row')&&!x.hidden){any=true;break;}x=x.nextElementSibling;}d.hidden=!any;});\n")
                .append("document.getElementById('au-none').hidden=n>0;});})();</script>");
        return HtmlTemplate.page("Audit Log", "/audit", html.toString());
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
        html.append("<div class=\"au-row\" role=\"button\" tabindex=\"0\" aria-expanded=\"false\" data-cat=\"").append(cat[0]).append("\">")
                .append("<span style=\"width:40px;height:40px;border-radius:14px;background:").append(cat[3]).append(";color:").append(cat[4])
                .append(";display:grid;place-items:center;flex:none\"><span class=\"material-symbols-rounded\" style=\"font-size:20px;font-variation-settings:'FILL' 1\">")
                .append(icon(action, cat[2])).append("</span></span><div style=\"flex:1;min-width:0\"><div style=\"font-size:14.5px;line-height:21px;overflow-wrap:anywhere\">")
                .append(sentence).append("</div><div class=\"au-meta\"><span style=\"font-family:'JetBrains Mono',monospace\">")
                .append(TIME.format(Instant.ofEpochMilli(entry.timestamp()).atZone(zone))).append("</span>");
        if (!ip.isBlank()) {
            boolean proxy = ClientIp.isTrustedProxy(ip);
            html.append("<span style=\"display:inline-flex;align-items:center;gap:4px;font-family:'JetBrains Mono',monospace\"><span class=\"material-symbols-rounded\" style=\"font-size:15px\">lan</span>")
                    .append(M3.esc(ip)).append("</span>");
            if (proxy) {
                html.append("<span title=\"A private or local address: usually your reverse proxy or LAN. Newer entries record the visitor's real IP when the proxy forwards it.\" style=\"height:20px;padding:0 8px;border-radius:10px;background:var(--schh);color:var(--onv);font-size:12px;font-weight:700;display:inline-flex;align-items:center\">local / proxy</span>");
            }
        }
        if (suspicious) {
            html.append(M3.chip("Suspicious input", "err"));
        }
        if (action.endsWith("_FAILED") || action.endsWith("_BLOCKED") || action.equals("ACCESS_DENIED")) {
            html.append(M3.chip("Blocked", "err"));
        } else if (action.equals("STOP") || action.equals("RESTART") || action.equals("USER_DELETE") || action.equals("FILE_DELETE") || action.equals("BAN")) {
            html.append(M3.chip("Notable", "warn"));
        }
        html.append("<span style=\"height:20px;padding:0 8px;border-radius:6px;background:var(--sch);font:600 11.5px/20px 'JetBrains Mono',monospace;color:var(--onv)\">")
                .append(M3.esc(action)).append("</span></div>")
                .append("<div class=\"au-rawwrap\"><div class=\"au-rawin\"><pre class=\"au-raw\" style=\"margin:8px 0 0;padding:10px 12px;border-radius:12px;background:var(--bg);font:12px/18px 'JetBrains Mono',monospace;color:var(--onv);white-space:pre-wrap;overflow-wrap:anywhere\">")
                .append(M3.esc("user: " + (entry.username() == null ? "" : entry.username()) + "\n" + details)).append("</pre></div></div></div>")
                .append("<span class=\"material-symbols-rounded au-chev\" aria-hidden=\"true\" style=\"color:var(--onv);font-size:20px;margin-top:8px\">expand_more</span></div>");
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
