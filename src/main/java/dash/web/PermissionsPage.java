package dash.web;

import dash.adm.SecUi;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/** Role permissions in the "Dash M3 Expressive v2" design language (switch list with pending changes). */
public class PermissionsPage {

    /** The wildcard grant that covers {@code permission} (without being equal to it), or null. */
    private static String wildcardCover(Iterable<String> grants, String permission) {
        for (String grant : grants) {
            if (grant == null || grant.equals(permission)) continue;
            if (grant.equals("*") || grant.equals("dash.web.*")
                    || (grant.endsWith(".*") && permission.startsWith(grant.substring(0, grant.length() - 1)))) {
                return grant;
            }
        }
        return null;
    }

    private static final List<String> KNOWN_PERMISSIONS = List.of(
            "dash.web.*",
            "dash.web.stats.read",
            "dash.web.console.read",
            "dash.web.console.command",
            "dash.web.server.control",
            "dash.web.players.read",
            "dash.web.players.moderate",
            "dash.web.players.kick",
            "dash.web.players.ban",
            "dash.web.players.notes",
            "dash.web.players.inventory.write",
            "dash.web.players.inventory.edit",
            "dash.web.players.stats.edit",
            "dash.web.entities.read",
            "dash.web.entities.manage",
            "dash.web.files.read",
            "dash.web.files.write",
            "dash.web.plugins.read",
            "dash.web.plugins.manage",
            "dash.web.users.manage",
            "dash.web.settings.read",
            "dash.web.settings.write",
            "dash.web.settings.gamerule.keep_inventory",
            "dash.web.settings.gamerule.mob_spawning",
            "dash.web.settings.gamerule.daylight_cycle",
            "dash.web.settings.gamerule.weather_cycle",
            "dash.web.settings.gamerule.mob_griefing",
            "dash.web.settings.gamerule.fire_tick",
            "dash.web.settings.gamerule.natural_regeneration",
            "dash.web.settings.gamerule.all",
            "dash.web.settings.distance.view",
            "dash.web.settings.distance.simulation",
            "dash.web.settings.motd.write",
            "dash.web.settings.icon.write",
            "dash.web.whitelist.manage",
            "dash.web.backups.read",
            "dash.web.backups.create",
            "dash.web.backups.delete",
            "dash.web.backups.schedule",
            "dash.web.updates.read",
            "dash.web.updates.write",
            "dash.web.datapacks.write",
            "dash.web.chat.send",
            "dash.web.tools.spark",
            "dash.web.audit.read",
            "dash.web.guardian.read",
            "dash.web.guardian.export",
            "dash.web.guardian.import",
            "dash.web.guardian.cases",
            "dash.web.guardian.notes",
            "dash.web.guardian.filters",
            "dash.web.guardian.rollback",
            "dash.web.guardian.restore",
            "dash.web.guardian.purge",
            "dash.web.guardian.manage",
            "dash.web.pluginsettings.read",
            "dash.web.pluginsettings.write",
            "dash.web.tasks.read",
            "dash.web.tasks.write",
            "dash.web.api.tokens.read",
            "dash.web.api.tokens.write",
            "dash.web.mcp.read",
            "dash.web.guide.read",
            "dash.web.restart.read",
            "dash.web.restart.write",
            "dash.web.maintenance.read",
            "dash.web.maintenance.write",
            "dash.web.lag.read",
            "dash.web.lag.write",
            "dash.web.status.read",
            "dash.web.status.write",
            "dash.web.status.address",
            "dash.web.applications.read",
            "dash.web.applications.write",
            "dash.web.appeals.read",
            "dash.web.appeals.write",
            "dash.web.chatmod.read",
            "dash.web.chatmod.write",
            "dash.web.switches.toggle",
            "dash.web.switches.manage",
            "dash.web.modules.read",
            "dash.web.modules.manage");

    /** Rights that are always granted and revoked together with the key (the extra nodes mean the same thing). */
    private static final Map<String, List<String>> LINKED = Map.of(
            "dash.web.guardian.read", List.of("dash.web.guardian.inspect", "dash.web.guardian.preview"));

    private static final Map<String, String> GROUP_LABELS = Map.ofEntries(
            Map.entry("everything", "Everything"), Map.entry("stats", "Dashboard"), Map.entry("console", "Console"),
            Map.entry("server", "Server power"), Map.entry("players", "Players"), Map.entry("files", "Files"),
            Map.entry("plugins", HtmlTemplate.PLUGINS_WORD), Map.entry("users", "Users"), Map.entry("settings", "Server settings"),
            Map.entry("whitelist", "Whitelist"), Map.entry("backups", "Backups"), Map.entry("datapacks", "Datapacks"),
            Map.entry("chat", "Chat"), Map.entry("tools", "Tools"), Map.entry("audit", "Audit log"),
            Map.entry("guardian", "Guardian"), Map.entry("pluginsettings", HtmlTemplate.PLUGIN_WORD + " settings"), Map.entry("tasks", "Scheduled tasks"),
            Map.entry("api", "API access"), Map.entry("mcp", "AI access"),
            Map.entry("restart", "Restarts"), Map.entry("maintenance", "Maintenance mode"), Map.entry("lag", "Lag detective"),
            Map.entry("chatmod", "Chat moderation"), Map.entry("switches", "Custom switches"), Map.entry("modules", "Modules"), Map.entry("entities", "Entities"));

    private static final Map<String, String> LABELS = Map.ofEntries(
            Map.entry("dash.web.*", "Full access to everything"),
            Map.entry("dash.web.stats.read", "View dashboard and live stats"),
            Map.entry("dash.web.console.read", "View the console"),
            Map.entry("dash.web.console.command", "Run console commands"),
            Map.entry("dash.web.server.control", "Start, stop and restart the server"),
            Map.entry("dash.web.players.read", "View players"),
            Map.entry("dash.web.players.moderate", "Teleport and freeze players"),
            Map.entry("dash.web.players.kick", "Kick players"),
            Map.entry("dash.web.players.ban", "Ban players"),
            Map.entry("dash.web.players.notes", "Write player notes"),
            Map.entry("dash.web.players.inventory.write", "Edit inventories and ender chests"),
            Map.entry("dash.web.players.inventory.edit", "Change single inventory slots and give items with components"),
            Map.entry("dash.web.players.stats.edit", "Change health, food and attributes of players"),
            Map.entry("dash.web.entities.read", "See the list of loaded entities"),
            Map.entry("dash.web.entities.manage", "Remove entities and teleport players to them"),
            Map.entry("dash.web.files.read", "View and download files"),
            Map.entry("dash.web.files.write", "Upload, edit and delete files"),
            Map.entry("dash.web.plugins.read", "View installed " + HtmlTemplate.PLUGINS_WORD.toLowerCase(Locale.ROOT)),
            Map.entry("dash.web.plugins.manage", "Install, switch and delete " + HtmlTemplate.PLUGINS_WORD.toLowerCase(Locale.ROOT)),
            Map.entry("dash.web.users.manage", "Manage users, ranks and invites"),
            Map.entry("dash.web.settings.read", "View server settings"),
            Map.entry("dash.web.settings.write", "Change server settings"),
            Map.entry("dash.web.settings.gamerule.keep_inventory", "Change gamerule keepInventory"),
            Map.entry("dash.web.settings.gamerule.mob_spawning", "Change gamerule doMobSpawning"),
            Map.entry("dash.web.settings.gamerule.daylight_cycle", "Change gamerule doDaylightCycle"),
            Map.entry("dash.web.settings.gamerule.weather_cycle", "Change gamerule doWeatherCycle"),
            Map.entry("dash.web.settings.gamerule.mob_griefing", "Change gamerule mobGriefing"),
            Map.entry("dash.web.settings.gamerule.fire_tick", "Change gamerule doFireTick"),
            Map.entry("dash.web.settings.gamerule.natural_regeneration", "Change gamerule naturalRegeneration"),
            Map.entry("dash.web.settings.gamerule.all", "Change any gamerule"),
            Map.entry("dash.web.settings.distance.view", "Change the view (render) distance"),
            Map.entry("dash.web.settings.distance.simulation", "Change the simulation distance"),
            Map.entry("dash.web.settings.motd.write", "Change the MOTD"),
            Map.entry("dash.web.settings.icon.write", "Change the server icon"),
            Map.entry("dash.web.whitelist.manage", "Add and remove whitelist entries"),
            Map.entry("dash.web.backups.read", "View backups"),
            Map.entry("dash.web.backups.create", "Create backups"),
            Map.entry("dash.web.backups.delete", "Delete backups"),
            Map.entry("dash.web.backups.schedule", "Schedule automatic backups"),
            Map.entry("dash.web.updates.read", dash.web.Words.pick("View plugin updates and their tests", "View mod updates and their history")),
            Map.entry("dash.web.updates.write", dash.web.Words.pick("Test, install and roll back plugin updates", "Install and roll back mod updates")),
            Map.entry("dash.web.datapacks.write", "Manage datapacks"),
            Map.entry("dash.web.chat.send", "Send chat messages"),
            Map.entry("dash.web.tools.spark", "Run the spark profiler"),
            Map.entry("dash.web.audit.read", "View the audit log"),
            Map.entry("dash.web.guardian.read", "View and inspect Guardian history"),
            Map.entry("dash.web.guardian.export", "Export Guardian logs as CSV"),
            Map.entry("dash.web.guardian.import", "Import history from CoreProtect"),
            Map.entry("dash.web.guardian.cases", "Create and manage cases"),
            Map.entry("dash.web.guardian.notes", "Keep the player watchlist"),
            Map.entry("dash.web.guardian.filters", "Save searches"),
            Map.entry("dash.web.guardian.rollback", "Roll back changes"),
            Map.entry("dash.web.guardian.restore", "Restore rolled-back changes"),
            Map.entry("dash.web.guardian.purge", "Delete Guardian history"),
            Map.entry("dash.web.guardian.manage", "Manage protected regions and alert rules"),
            Map.entry("dash.web.pluginsettings.read", "View " + HtmlTemplate.PLUGIN_WORD.toLowerCase(Locale.ROOT) + " settings"),
            Map.entry("dash.web.pluginsettings.write", "Change " + HtmlTemplate.PLUGIN_WORD.toLowerCase(Locale.ROOT) + " settings"),
            Map.entry("dash.web.tasks.read", "View scheduled tasks"),
            Map.entry("dash.web.tasks.write", "Create and change scheduled tasks"),
            Map.entry("dash.web.api.tokens.read", "See and manage your own API tokens"),
            Map.entry("dash.web.api.tokens.write", "Create API tokens with write rights"),
            Map.entry("dash.web.mcp.read", "Open the AI access page (MCP connection details and call log)"),
            Map.entry("dash.web.guide.read", "Open the setup guide and see its card and help buttons"),
            Map.entry("dash.web.restart.read", "See the restart schedule and the countdown"),
            Map.entry("dash.web.restart.write", "Start, cancel and skip restarts (the schedule itself is main admin only)"),
            Map.entry("dash.web.maintenance.read", "See the maintenance mode state"),
            Map.entry("dash.web.maintenance.write", "Turn maintenance mode on and off"),
            Map.entry("dash.web.lag.read", "Read lag diagnoses"),
            Map.entry("dash.web.lag.write", "Run a lag diagnosis"),
            Map.entry("dash.web.status.read", "See the public status page settings and incidents"),
            Map.entry("dash.web.status.write", "Write status page incidents"),
            Map.entry("dash.web.status.address", "Set the public address by hand"),
            Map.entry("dash.web.applications.read", "See whitelist applications"),
            Map.entry("dash.web.applications.write", "Approve or reject whitelist applications"),
            Map.entry("dash.web.appeals.read", "See ban appeals"),
            Map.entry("dash.web.appeals.write", "Accept or reject ban appeals"),
            Map.entry("dash.web.chatmod.read", "See chat moderation, the log and suspicious players"),
            Map.entry("dash.web.chatmod.write", "Change chat rules and settings, warn and mute players"),
            Map.entry("dash.web.switches.toggle", "Use custom switches"),
            Map.entry("dash.web.switches.manage", "Create and edit custom switches (needs the console right)"),
            Map.entry("dash.web.modules.read", "See the modules"),
            Map.entry("dash.web.modules.manage", "Install, test and set up modules"));

    /** Role by area overview: every cell says whether the role has all, some or none of the rights of that area (wildcards count). */
    private static String matrix(Map<String, List<String>> rolePermissions, Map<String, Integer> roleValues, List<String> roles, String selectedRole) {
        Map<String, List<String>> groups = new LinkedHashMap<>();
        for (String permission : KNOWN_PERMISSIONS) {
            String key = permission.equals("dash.web.*") ? "everything" : permission.substring("dash.web.".length()).split("\\.")[0];
            groups.computeIfAbsent(key, k -> new ArrayList<>()).add(permission);
        }
        groups.remove("everything");
        StringBuilder t = new StringBuilder("<div class=\"sx-matrix-wrap\"><table class=\"sx-matrix\"><thead><tr><th class=\"role\">Role</th>");
        for (String g : groups.keySet()) {
            t.append("<th><span>").append(M3.esc(GROUP_LABELS.getOrDefault(g, g))).append("</span></th>");
        }
        t.append("</tr></thead><tbody>");
        for (String role : roles) {
            List<String> grants = rolePermissions.getOrDefault(role, List.of());
            boolean full = grants.contains("dash.web.*") || grants.contains("*");
            t.append("<tr").append(role.equalsIgnoreCase(selectedRole) ? " class=\"sel\"" : "").append("><th class=\"role\" scope=\"row\"><a href=\"/permissions?role=")
                    .append(M3.esc(java.net.URLEncoder.encode(role, java.nio.charset.StandardCharsets.UTF_8))).append("\" data-m3-soft><b>").append(M3.esc(role)).append("</b><small>value ")
                    .append(roleValues.getOrDefault(role, 0)).append("</small></a></th>");
            for (Map.Entry<String, List<String>> g : groups.entrySet()) {
                int have = 0;
                for (String p : g.getValue()) {
                    if (full || grants.contains(p) || wildcardCover(grants, p) != null) {
                        have++;
                    }
                }
                String state = have == 0 ? "none" : have == g.getValue().size() ? "all" : "some";
                String label = state.equals("all") ? "all" : state.equals("some") ? have + " of " + g.getValue().size() : "none";
                t.append("<td><span class=\"cell ").append(state).append("\" title=\"").append(M3.esc(role + ": " + GROUP_LABELS.getOrDefault(g.getKey(), g.getKey()) + ", " + label))
                        .append("\"><span class=\"sr\">").append(M3.esc(label)).append("</span></span></td>");
            }
            t.append("</tr>");
        }
        t.append("</tbody></table></div><div class=\"sx-legend\"><span><i class=\"cell all\"></i>All rights of the area</span><span><i class=\"cell some\"></i>Some</span><span><i class=\"cell none\"></i>None</span></div>");
        return SecUi.card("grid_view", "Role matrix", "info", SecUi.chip(roles.size() + (roles.size() == 1 ? " role" : " roles"), "info"), t.toString());
    }

    public static String render(Map<String, List<String>> rolePermissions, Map<String, Integer> roleValues,
            String selectedRole, String message, boolean isMainAdmin, int actorRoleValue) {
        List<String> roles = new ArrayList<>(rolePermissions.keySet());
        roles.sort(String::compareToIgnoreCase);
        if (selectedRole == null || selectedRole.isBlank() || !rolePermissions.containsKey(selectedRole)) {
            selectedRole = roles.isEmpty() ? "" : roles.get(0);
        }
        List<String> activePermissions = rolePermissions.getOrDefault(selectedRole, List.of());
        boolean editingAdminRole = "ADMIN".equalsIgnoreCase(selectedRole);
        int selectedRoleValue = roleValues.getOrDefault(selectedRole == null ? "" : selectedRole.toUpperCase(Locale.ROOT), 0);
        boolean hierarchyReadOnly = !isMainAdmin && selectedRoleValue >= actorRoleValue;
        boolean readOnlyRole = "MAIN_ADMIN".equalsIgnoreCase(selectedRole) || (editingAdminRole && !isMainAdmin) || hierarchyReadOnly;
        String readOnlyReason = "";
        if (editingAdminRole && !isMainAdmin) {
            readOnlyReason = "Only the MAIN_ADMIN account can modify ADMIN role permissions.";
        } else if (hierarchyReadOnly) {
            readOnlyReason = "You can only manage roles below your own level.";
        } else if ("MAIN_ADMIN".equalsIgnoreCase(selectedRole)) {
            readOnlyReason = "MAIN_ADMIN is a system role and is not editable.";
        }

        StringBuilder html = new StringBuilder(48_000);
        html.append(SecUi.open("permissions"));
        int totalGrants = 0;
        for (List<String> grants : rolePermissions.values()) {
            totalGrants += grants.size();
        }
        SecUi.heroSlim();
        html.append(SecUi.hero("info", "rule", 0, "Permissions", "Who may do what",
                "Each role is a set of rights. The matrix shows every role against every area of the panel; pick a role to change its rights below.",
                null, SecUi.stat(Integer.toString(roles.size()), roles.size() == 1 ? "Role" : "Roles", "")
                        + SecUi.stat(Integer.toString(KNOWN_PERMISSIONS.size()), "Rights", "")
                        + SecUi.stat(selectedRole == null || selectedRole.isBlank() ? "-" : selectedRole, "Selected role", "")));
        html.append(matrix(rolePermissions, roleValues, roles, selectedRole));
        html.append("<div data-screen-label=\"Permissions\" style=\"display:grid;grid-template-columns:minmax(260px,320px) minmax(0,1fr);gap:16px;align-items:start\" class=\"perm-layout\">")
                .append("<style>@media(max-width:900px){.perm-layout{grid-template-columns:1fr!important}}.perm-row.is-pending{background:var(--tc)!important;color:var(--otc)}.perm-row.is-pending .perm-state{display:inline-flex!important}</style>");

        // Roles column
        StringBuilder roleList = new StringBuilder("<nav style=\"display:flex;flex-direction:column;gap:2px\">");
        for (String role : roles) {
            boolean active = role.equalsIgnoreCase(selectedRole);
            roleList.append("<a href=\"/permissions?role=").append(M3.esc(java.net.URLEncoder.encode(role, java.nio.charset.StandardCharsets.UTF_8))).append("\" data-m3-soft class=\"m3b\" style=\"min-height:56px;border-radius:28px;padding:8px 16px;display:flex;align-items:center;gap:12px;background:")
                    .append(active ? "var(--sc2)" : "transparent").append(";color:").append(active ? "var(--osc2)" : "var(--on)").append("\"").append(active ? "" : " style-hover=\"background:var(--sch)\"")
                    .append("><span class=\"material-symbols-rounded\" style=\"font-variation-settings:'FILL' ").append(active ? "1" : "0").append("\">badge</span><span style=\"flex:1;min-width:0\"><span style=\"display:block;font-weight:").append(active ? "700" : "600")
                    .append(";overflow-wrap:anywhere\">").append(M3.esc(role)).append("</span><span style=\"display:block;font-size:12px;opacity:.8\">").append(rolePermissions.getOrDefault(role, List.of()).size())
                    .append(" permissions · value ").append(roleValues.getOrDefault(role, 0)).append("</span></span></a>");
        }
        roleList.append("</nav>");
        String presetOptions = "<option value='MODERATOR'>MODERATOR</option>" + (isMainAdmin ? "<option value='ADMIN'>ADMIN</option>" : "");
        html.append("<div style=\"display:flex;flex-direction:column;gap:16px;min-width:0\">")
                .append(M3.section("groups", "Roles", M3.chip(String.valueOf(roles.size()), "neutral"), roleList.toString()))
                .append(M3.section("add_moderator", "Create custom rank", null,
                        "<form id=\"create-role-form\" action=\"/action\" method=\"post\" style=\"display:flex;flex-direction:column;gap:16px;margin:4px 0 0\">" + M3.hidden("action", "role_create")
                                + M3.field("Rank name", "<input id=\"role-name-input\" name=\"role_name\" required maxlength=\"64\" autocomplete=\"off\" placeholder=\"e.g. BUILDER TEAM\">", null)
                                + "<div id=\"role-name-row\" hidden style=\"font-size:12px;color:var(--onv);margin-top:-8px;padding:0 4px\">Saved as <span id=\"role-name-preview\" style=\"font-family:'JetBrains Mono',monospace;color:var(--on)\">-</span> · <span id=\"role-name-hint\">Enter a rank name.</span></div>"
                                + M3.field("Preset", "<select name=\"preset\">" + presetOptions + "</select>", null)
                                + (isMainAdmin ? "" : "<div style=\"font-size:12px;color:var(--warn)\">Only the MAIN_ADMIN can use the ADMIN preset.</div>")
                                + "<div style=\"display:flex;justify-content:flex-end\">" + M3.button("filled", "add", "Create rank", "id=\"create-role-btn\"") + "</div></form>"))
                .append("</div>");

        // Permissions column
        Map<String, List<String>> groups = new LinkedHashMap<>();
        for (String permission : KNOWN_PERMISSIONS) {
            String key = permission.equals("dash.web.*") ? "everything" : permission.substring("dash.web.".length()).split("\\.")[0];
            groups.computeIfAbsent(key, k -> new ArrayList<>()).add(permission);
        }
        StringBuilder shelf = new StringBuilder();
        for (Map.Entry<String, List<String>> group : groups.entrySet()) {
            shelf.append("<div data-perm-group style=\"display:flex;flex-direction:column;gap:2px\"><div style=\"padding:12px 12px 4px;font-size:12px;font-weight:600;letter-spacing:.6px;color:var(--onv);text-transform:uppercase\">")
                    .append(M3.esc(GROUP_LABELS.getOrDefault(group.getKey(), group.getKey()))).append("</div>");
            for (String permission : group.getValue()) {
                boolean direct = activePermissions.contains(permission);
                // A wildcard grant (dash.web.players.*, dash.web.*) really allows this permission: show it as on and
                // locked instead of off, and say which grant provides it.
                String coveredBy = direct ? null : wildcardCover(activePermissions, permission);
                boolean on = direct || coveredBy != null;
                List<String> also = LINKED.getOrDefault(permission, List.of());
                List<String> alsoOn = new ArrayList<>();
                for (String extra : also) if (activePermissions.contains(extra)) alsoOn.add(extra);
                String label = LABELS.getOrDefault(permission, permission);
                shelf.append("<div class=\"perm-row\" data-permission=\"").append(permission).append("\" data-active=\"").append(on)
                        .append("\" data-also=\"").append(String.join(",", also)).append("\" data-also-on=\"").append(String.join(",", alsoOn))
                        .append("\" data-search=\"").append(M3.esc((label + " " + permission + " " + String.join(" ", also)).toLowerCase(Locale.ROOT)))
                        .append("\" style=\"display:flex;align-items:center;gap:12px;padding:8px 12px;border-radius:20px;transition:background .2s\" style-hover=\"background:var(--sch)\">")
                        .append("<span style=\"flex:1;min-width:0\"><span style=\"display:block;font-size:14px;font-weight:600;line-height:20px\">").append(M3.esc(label))
                        .append("</span><span style=\"display:block;font:500 12px/16px 'JetBrains Mono',monospace;color:var(--onv);overflow-wrap:anywhere\">").append(permission)
                        .append(also.isEmpty() ? "" : " + " + also.size() + " linked")
                        .append(coveredBy == null ? "" : " · via " + M3.esc(coveredBy)).append("</span></span>")
                        .append("<span class=\"perm-state\" style=\"display:none;height:22px;padding:0 8px;border-radius:8px;background:var(--otc);color:var(--tc);font-size:12px;font-weight:700;align-items:center\">pending</span>")
                        .append(M3.switchButton(on, "Toggle " + label, readOnlyRole || coveredBy != null ? "disabled" : "data-m3-manual data-perm-switch", false)).append("</div>");
            }
            shelf.append("</div>");
        }
        String presets = "<div style=\"display:flex;gap:8px;flex-wrap:wrap\">"
                + M3.button("tonal", "visibility", "Guardian read", "type=\"button\" data-guardian-preset=\"read\"" + (readOnlyRole ? " disabled" : ""))
                + M3.button("tonal", "travel_explore", "Guardian investigator", "type=\"button\" data-guardian-preset=\"investigator\"" + (readOnlyRole ? " disabled" : ""))
                + M3.button("tonal", "shield", "Guardian admin", "type=\"button\" data-guardian-preset=\"admin\"" + (readOnlyRole ? " disabled" : ""))
                + "</div>";
        String save = "<form id=\"permissions-form\" action=\"/action\" method=\"post\" data-toast=\"Permissions saved\" style=\"display:flex;align-items:center;gap:12px;flex-wrap:wrap;margin:0\">" + M3.hidden("action", "role_permissions_save")
                + M3.hidden("role", selectedRole) + "<input type=\"hidden\" id=\"add-perms\" name=\"add_permissions\" value=\"\"><input type=\"hidden\" id=\"remove-perms\" name=\"remove_permissions\" value=\"\">"
                + "<span id=\"selection-info\" style=\"flex:1;font-size:13px;color:var(--onv)\">No pending changes</span>"
                + M3.button("text", "undo", "Reset", "type=\"button\" id=\"perm-reset\"" + (readOnlyRole ? " disabled" : ""))
                + M3.button("filled", "save", "Save changes", "id=\"perm-save\"" + (readOnlyRole ? " disabled" : "")) + "</form>";
        html.append("<div style=\"display:flex;flex-direction:column;gap:16px;min-width:0\">")
                .append(M3.section("menu_book", "Permissions · " + M3.esc(selectedRole), M3.chip(activePermissions.size() + " active", "ok") + M3.chip("value " + selectedRoleValue, "neutral"),
                        (readOnlyReason.isBlank() ? "" : M3.banner("lock", M3.esc(readOnlyReason), "warn"))
                                + "<label style=\"display:flex;align-items:center;gap:8px;height:48px;padding:0 16px;border-radius:24px;border:1px solid var(--ol);color:var(--onv);box-sizing:border-box\"><span class=\"material-symbols-rounded\" style=\"font-size:20px\">search</span><input id=\"perm-filter\" type=\"search\" aria-label=\"Filter rights\" placeholder=\"Filter rights…\" autocomplete=\"off\" style=\"border:0;background:none;outline:none;color:var(--on);font-size:15px;flex:1;min-width:0;padding:0;box-shadow:none\"></label>"
                                + presets
                                + "<div id=\"permission-shelf\" style=\"display:grid;grid-template-columns:repeat(auto-fill,minmax(min(340px,100%),1fr));gap:4px 16px;max-height:560px;overflow-y:auto\">" + shelf + "</div>"
                                + "<div id=\"perm-empty\" hidden role=\"status\" style=\"padding:32px;text-align:center;color:var(--onv)\">No rights match this filter.</div>"
                                + save));
        if (selectedRole != null && !selectedRole.isBlank()) {
            boolean systemRole = "ADMIN".equalsIgnoreCase(selectedRole) || "MODERATOR".equalsIgnoreCase(selectedRole);
            boolean canDelete = !readOnlyRole && !systemRole;
            html.append(M3.section("military_tech", "Rank value", null,
                    "<div style=\"font-size:13px;color:var(--onv)\">Higher values outrank lower ones. Operators can only manage ranks below their own value.</div>"
                            + "<form action=\"/action\" method=\"post\" data-toast=\"Rank value updated\" style=\"display:flex;gap:8px;align-items:center;margin:0;flex-wrap:wrap\">" + M3.hidden("action", "role_set_value") + M3.hidden("role", selectedRole)
                            + "<div style=\"flex:1;min-width:160px\">" + M3.field("Value", "<input type=\"number\" name=\"value\" min=\"0\" max=\"1000000\" value=\"" + selectedRoleValue + "\"" + (readOnlyRole ? " disabled" : "") + ">", null) + "</div>"
                            + M3.button("tonal", "save", "Update", readOnlyRole ? "disabled" : null) + "</form>"
                            + "<div style=\"display:flex;align-items:center;gap:12px;flex-wrap:wrap\"><span style=\"flex:1;font-size:12px;color:var(--onv)\">" + (systemRole ? "System ranks cannot be deleted." : "") + "</span>"
                            + M3.actionForm("role_delete", M3.confirm("delete", "Delete the rank " + selectedRole + "?", "Users with this rank lose its permissions.", "Delete rank", true),
                            M3.button("danger", "delete", "Delete rank", canDelete ? null : "disabled"), "role", selectedRole) + "</div>"));
        }
        html.append("</div></div>");
        html.append("<script>(function(){var ro=").append(readOnlyRole).append(",toAdd=new Set(),toRemove=new Set();\n")
                .append("var presets={read:['dash.web.guardian.read','dash.web.guardian.inspect','dash.web.guardian.preview'],investigator:['dash.web.guardian.read','dash.web.guardian.inspect','dash.web.guardian.preview','dash.web.guardian.export','dash.web.guardian.cases','dash.web.guardian.notes','dash.web.guardian.filters'],admin:['dash.web.guardian.read','dash.web.guardian.export','dash.web.guardian.import','dash.web.guardian.inspect','dash.web.guardian.preview','dash.web.guardian.cases','dash.web.guardian.notes','dash.web.guardian.filters','dash.web.guardian.rollback','dash.web.guardian.restore','dash.web.guardian.purge','dash.web.guardian.manage']};\n")
                .append("var rows=[].slice.call(document.querySelectorAll('.perm-row')),info=document.getElementById('selection-info');\n")
                .append("function sync(){rows.forEach(function(r){var p=r.dataset.permission,active=r.dataset.active==='true',on=toAdd.has(p)?true:toRemove.has(p)?false:active,sw=r.querySelector('.m3-switch');sw.classList.toggle('is-on',on);sw.setAttribute('aria-checked',String(on));r.classList.toggle('is-pending',[p].concat((r.dataset.also||'').split(',').filter(Boolean)).some(function(x){return toAdd.has(x)||toRemove.has(x);}));});\n")
                .append(" var n=rows.filter(function(r){return r.classList.contains('is-pending');}).length;info.textContent=n?('Pending: '+n+(n===1?' change':' changes')+' · save to apply'):'No pending changes';info.style.color=n?'var(--t)':'var(--onv)';}\n")
                .append("function one(p,active,want){toAdd.delete(p);toRemove.delete(p);if(want&&!active)toAdd.add(p);if(!want&&active)toRemove.add(p);}\n")
                .append("function flip(p,want){var r=rows.find(function(x){return x.dataset.permission===p;});if(!r)return;one(p,r.dataset.active==='true',want);var on=(r.dataset.alsoOn||'').split(',');(r.dataset.also||'').split(',').filter(Boolean).forEach(function(q){one(q,on.indexOf(q)>=0,want);});}\n")
                .append("rows.forEach(function(r){var sw=r.querySelector('[data-perm-switch]');if(!sw)return;sw.addEventListener('click',function(){var p=r.dataset.permission,active=r.dataset.active==='true',cur=toAdd.has(p)?true:toRemove.has(p)?false:active;flip(p,!cur);sync();});});\n")
                .append("[].forEach.call(document.querySelectorAll('[data-guardian-preset]'),function(b){b.addEventListener('click',function(){if(ro)return;(presets[b.dataset.guardianPreset]||[]).forEach(function(p){flip(p,true);});sync();m3.toast('Preset staged — save to apply');});});\n")
                .append("var reset=document.getElementById('perm-reset');if(reset)reset.addEventListener('click',function(){toAdd.clear();toRemove.clear();sync();});\n")
                .append("var form=document.getElementById('permissions-form');if(form)form.addEventListener('submit',function(){document.getElementById('add-perms').value=Array.from(toAdd).join(',');document.getElementById('remove-perms').value=Array.from(toRemove).join(',');});\n")
                .append("var filter=document.getElementById('perm-filter');if(filter)filter.addEventListener('input',function(){var t=filter.value.trim().toLowerCase();rows.forEach(function(r){r.style.display=!t||(r.dataset.search||r.dataset.permission).indexOf(t)>=0?'':'none';});[].forEach.call(document.querySelectorAll('[data-perm-group]'),function(g){var any=[].some.call(g.querySelectorAll('.perm-row'),function(r){return r.style.display!=='none';});g.style.display=any?'':'none';});var pe=document.getElementById('perm-empty');if(pe)pe.hidden=rows.some(function(r){return r.style.display!=='none';});});\n")
                .append("var input=document.getElementById('role-name-input'),preview=document.getElementById('role-name-preview'),hint=document.getElementById('role-name-hint');\n")
                .append("function norm(v){return (v||'').trim().replace(/\\s+/g,'_').replace(/\\./g,'_').toUpperCase();}\n")
                .append("function prev(){if(!input)return;var n=norm(input.value),row=document.getElementById('role-name-row');if(row)row.hidden=!n;preview.textContent=n||'-';if(!n){hint.textContent='Enter a rank name.';hint.style.color='var(--onv)';}else if(n.length>64){hint.textContent='Too long ('+n.length+'/64).';hint.style.color='var(--e)';}else{hint.textContent='Valid name.';hint.style.color='var(--ok)';}}\n")
                .append("if(input){input.addEventListener('input',prev);prev();}\n")
                .append("sync();})();</script>");
        html.append(SecUi.close());
        return HtmlTemplate.page("Permissions", "/permissions", html.toString());
    }
}
