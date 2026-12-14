package dash.web;

/**
 * Guardian screen of the "Dash M3 Expressive v2" design. One tab bar at the top splits the tools into
 * Lookup (search + inspector), Alerts, Cases, Rollback, Protection and Storage so every task has one place.
 */
public class GuardianPage {
    public static String render(String msg) {
        boolean canExport = HtmlTemplate.can("dash.web.guardian.export");
        boolean canImport = HtmlTemplate.can("dash.web.guardian.import");
        boolean canRollback = HtmlTemplate.can("dash.web.guardian.rollback")
                || HtmlTemplate.can("dash.web.guardian.restore")
                || HtmlTemplate.can("dash.web.guardian.manage");
        boolean canCases = HtmlTemplate.can("dash.web.guardian.cases")
                || HtmlTemplate.can("dash.web.guardian.manage");
        boolean canFilters = HtmlTemplate.can("dash.web.guardian.filters")
                || HtmlTemplate.can("dash.web.guardian.manage");
        boolean canNotes = HtmlTemplate.can("dash.web.guardian.notes")
                || HtmlTemplate.can("dash.web.guardian.manage");
        boolean canPurge = HtmlTemplate.can("dash.web.guardian.purge")
                || HtmlTemplate.can("dash.web.guardian.manage");
        boolean canManage = HtmlTemplate.can("dash.web.guardian.manage");

        String exportButtons = canExport
                ? "<a id='guardian-export-blocks' href='/api/guardian/export/blocks' download class='m3b g-outline' title='Download the matching block changes as CSV'>" + ic("download", 18) + "Blocks CSV</a>"
                + "<a id='guardian-export-containers' href='/api/guardian/export/containers' download class='m3b g-outline' title='Download the matching container changes as CSV'>" + ic("download", 18) + "Containers CSV</a>"
                : "";

        String savedFilters = canFilters
                ? "<div class='g-saved'><span class='g-label' style='margin:0'>Saved searches</span>"
                + "<div id='guardian-saved-filters' class='g-chips'></div>"
                + "<form id='guardian-filter-save' class='g-save-form'>"
                + "<input name='name' placeholder='Name the current search' class='g-input' aria-label='Name for the current search'>"
                + "<button class='g-btn g-tonal' title='Save the current search' aria-label='Save the current search'>" + ic("bookmark_add", 20) + "Save</button>"
                + "</form></div>"
                : "";

        String casePanel = canCases
                ? card("Cases", "cases", "Collect evidence about an incident and track it until it is resolved. Select a case to change its state.",
                        "<div id='guardian-cases' class='g-list g-scroll'></div>"
                                + "<div id='guardian-case-actions' class='hidden' style='border-radius:20px;background:var(--bg);padding:14px;display:flex;flex-direction:column;gap:10px'>"
                                + "<div class='g-label' style='margin:0'>Selected case</div>"
                                + "<div style='display:grid;grid-template-columns:1fr 1fr;gap:8px'>"
                                + "<button type='button' data-case-status='INVESTIGATING' class='g-btn g-tonal'>" + ic("search", 18) + "Investigating</button>"
                                + "<button type='button' data-case-status='RESOLVED' class='g-btn g-tonal'>" + ic("task_alt", 18) + "Resolved</button>"
                                + "<button type='button' data-case-status='FALSE_ALARM' class='g-btn g-tonal'>" + ic("do_not_disturb_on", 18) + "False alarm</button>"
                                + "<button type='button' data-case-status='OPEN' class='g-btn g-tonal'>" + ic("replay", 18) + "Reopen</button>"
                                + "<a id='guardian-case-bundle' href='#' target='_blank' class='m3b g-btn g-outline' style='grid-column:1/-1'>" + ic("ios_share", 18) + "Download evidence bundle</a>"
                                + "</div></div>"
                                + "<details class='g-more'><summary>" + ic("add_task", 20) + "New case</summary>"
                                + "<form id='guardian-case-form' class='g-form' style='padding:12px 4px 4px'>"
                                + field("Title", "<input name='title' placeholder='Chest theft near spawn' required>", 2)
                                + field("Priority", "<select name='priority'><option>NORMAL</option><option>LOW</option><option>HIGH</option><option>URGENT</option></select>", 1)
                                + field("Player", "<input name='player' id='case-player' placeholder='Optional'>", 1)
                                + field("World", "<input name='world' id='case-world' placeholder='world'>", 2)
                                + "<div class='g-trio'>" + field("X", "<input name='x' id='case-x' type='number'>", 0)
                                + field("Y", "<input name='y' id='case-y' type='number'>", 0)
                                + field("Z", "<input name='z' id='case-z' type='number'>", 0) + "</div>"
                                + field("Notes", "<textarea name='notes' rows='3' placeholder='Internal notes'></textarea>", 2)
                                + "<button class='g-btn g-primary' style='grid-column:1/-1'>" + ic("add_task", 20) + "Create case</button>"
                                + "</form></details>")
                : "";

        String notesPanel = canNotes
                ? card("Player watchlist", "flag", "Private notes about players your team should keep an eye on. Click a player to edit the note.",
                        "<div id='guardian-player-notes' class='g-list g-scroll'></div>"
                                + "<form id='guardian-note-form' class='g-form'>"
                                + field("Player", "<input name='player' id='note-player' placeholder='Player' required>", 1)
                                + field("Level", "<select name='severity' id='note-severity'><option value='WATCH'>Watch</option><option value='ALERT'>Alert</option><option value='INFO'>Info</option><option value='TRUSTED'>Trusted</option></select>", 1)
                                + field("Note", "<textarea name='notes' id='note-notes' rows='3' placeholder='Private moderation note'></textarea>", 2)
                                + "<button class='g-btn g-primary'>" + ic("save", 20) + "Save note</button>"
                                + "<button id='guardian-note-delete' type='button' class='g-btn g-danger'>" + ic("delete", 20) + "Delete</button>"
                                + "</form>")
                : "";

        String actionPanel = canRollback
                ? card("Undo or redo changes", "history", "Roll back reverts griefing; restore re-applies changes that were rolled back by mistake.",
                        "<form id='guardian-action-form' class='g-form'>"
                                + field("What to do", "<select name='mode'><option value='rollback'>Roll back (undo changes)</option><option value='restore'>Restore (redo changes)</option></select>", 2)
                                + field("Affects", "<select name='scope'><option value='both'>Blocks and containers</option><option value='blocks'>Only blocks</option><option value='containers'>Only containers</option></select>", 1)
                                + field("Changes of", "<select name='action'><option value=''>Every kind</option><option value='break'>Breaks &amp; removals</option><option value='place'>Placements &amp; additions</option></select>", 1)
                                + field("Player", "<input name='player' id='action-player' placeholder='Everyone'>", 1)
                                + field("World", "<input name='world' id='action-world' placeholder='Every world'>", 1)
                                + field("Look back (hours)", "<input name='hours' type='number' min='1' max='2160' value='24'>", 1)
                                + field("Radius (blocks)", "<input name='radius' type='number' min='0' value='0'>", 1)
                                + "<div class='g-trio'>" + field("X", "<input name='x' id='action-x' type='number'>", 0)
                                + field("Y", "<input name='y' id='action-y' type='number'>", 0)
                                + field("Z", "<input name='z' id='action-z' type='number'>", 0) + "</div>"
                                + "<details class='g-more' style='grid-column:1/-1'><summary>" + ic("tune", 20) + "Block filters &amp; limit</summary>"
                                + "<div class='g-form' style='padding:12px 4px 4px'>"
                                + field("Only these", "<input name='include' placeholder='chest,diamond_block'>", 1)
                                + field("Ignore these", "<input name='exclude' placeholder='bedrock,barrier'>", 1)
                                + field("Max changes", "<input name='limit' type='number' min='1' max='10000' value='1000'>", 2)
                                + "</div></details>"
                                + "<div style='grid-column:1/-1'>" + field("Reason (needed when a guardrail asks for one)", "<input name='reason' maxlength='500' placeholder='Why this change is needed'>", 0) + "</div>"
                                + "<label class='g-check' style='grid-column:1/-1'><input name='preview' type='checkbox' checked>Preview only &ndash; nothing changes in the world</label>"
                                + "<button id='guardian-action-run' class='g-btn g-primary' style='grid-column:1/-1'>" + ic("visibility", 20) + "<span>Preview changes</span></button>"
                                + "<div id='guardian-action-result' class='hidden g-result' style='grid-column:1/-1'></div>"
                                + "</form>")
                : "";

        String rollbackHelp = canRollback
                ? card("How it works", "school", "",
                        "<ol class='g-steps'>"
                                + "<li><b>Find the damage.</b> Search in <a href='#lookup' data-guardian-goto='lookup'>Lookup</a> and click one of the changes.</li>"
                                + "<li><b>Press &ldquo;Roll back here&rdquo;.</b> Player, world and position are copied into the form.</li>"
                                + "<li><b>Preview.</b> Guardian shows how many blocks and items would change.</li>"
                                + "<li><b>Apply.</b> Untick &ldquo;Preview only&rdquo; and run it again.</li>"
                                + "</ol>")
                : "";

        String purgePanel = canPurge
                ? card("Delete old history", "delete_sweep", "Permanently removes matching log rows to free space. Cases keep their evidence.",
                        "<form id='guardian-purge-form' class='g-form'>"
                                + field("Older than (hours)", "<input name='hours' type='number' min='1' value='720'>", 2)
                                + field("World", "<input name='world' placeholder='Every world'>", 1)
                                + field("Only these", "<input name='include' placeholder='Optional blocks/items'>", 1)
                                + "<div style='grid-column:1/-1'>" + field("Reason (needed when a guardrail asks for one)", "<input name='reason' maxlength='500' placeholder='Why this history is deleted'>", 0) + "</div>"
                                + "<button class='g-btn g-danger' style='grid-column:1/-1'>" + ic("delete", 20) + "Delete history</button>"
                                + "</form>")
                : "";

        String retentionPanel = canPurge
                ? card("Automatic cleanup", "policy", "Guardian deletes history older than this on its own.",
                        "<div id='guardian-retention-status' style='font-size:13px;color:var(--onv)'>Loading policy&hellip;</div>"
                                + "<form id='guardian-retention-form' class='g-form'>"
                                + field("Keep history for (days)", "<input name='logDays' type='number' min='1' max='3650' value='90'>", 2)
                                + "<label class='g-check' style='grid-column:1/-1'><input name='keepCases' type='checkbox' checked>Keep cases and their evidence</label>"
                                + "<button class='g-btn g-primary'>" + ic("save", 20) + "Save</button>"
                                + "<button id='guardian-retention-apply' type='button' class='g-btn g-danger'>" + ic("auto_delete", 20) + "Clean up now</button>"
                                + "</form>")
                : "";

        String regionPanel = canManage
                ? card("Protected regions", "shield_lock", "Guardian raises an alert whenever someone changes blocks inside one of these areas.",
                        "<div><p class='g-label'>Recent hits</p><div id='guardian-region-hits' class='g-list g-scroll-s'></div></div>"
                                + "<div><p class='g-label'>Regions</p><div id='guardian-regions' class='g-list g-scroll-s'></div></div>"
                                + "<details class='g-more'><summary>" + ic("add_location_alt", 20) + "Add or edit a region</summary>"
                                + "<form id='guardian-region-form' class='g-form' style='padding:12px 4px 4px'>"
                                + field("Name", "<input name='name' placeholder='Spawn / Shop / Base' required>", 2)
                                + field("World", "<input name='world' id='region-world' placeholder='world' required>", 1)
                                + field("Level", "<select name='severity'><option>WATCH</option><option>ALERT</option><option>CRITICAL</option><option>INFO</option></select>", 1)
                                + "<p class='g-label' style='grid-column:1/-1;margin:4px 0 -6px'>Corner 1</p>"
                                + "<div class='g-trio'>" + field("X", "<input name='x1' id='region-x1' type='number' required>", 0)
                                + field("Y", "<input name='y1' id='region-y1' type='number' required>", 0)
                                + field("Z", "<input name='z1' id='region-z1' type='number' required>", 0) + "</div>"
                                + "<p class='g-label' style='grid-column:1/-1;margin:4px 0 -6px'>Corner 2</p>"
                                + "<div class='g-trio'>" + field("X", "<input name='x2' id='region-x2' type='number' required>", 0)
                                + field("Y", "<input name='y2' id='region-y2' type='number' required>", 0)
                                + field("Z", "<input name='z2' id='region-z2' type='number' required>", 0) + "</div>"
                                + "<button class='g-btn g-primary' style='grid-column:1/-1'>" + ic("add_location_alt", 20) + "Save region</button>"
                                + "</form></details>")
                : "";

        String alertRulePanel = canManage
                ? card("Alert rules", "notification_important", "Flag players who change a lot in a short time &ndash; for example 25 diamond ores in 10 minutes.",
                        "<div><p class='g-label'>Triggered now</p><div id='guardian-alert-hits' class='g-list g-scroll-s'></div></div>"
                                + "<div><p class='g-label'>Rules</p><div id='guardian-alert-rules' class='g-list g-scroll-s'></div></div>"
                                + "<details class='g-more'><summary>" + ic("rule", 20) + "Add or edit a rule</summary>"
                                + "<form id='guardian-alert-rule-form' class='g-form' style='padding:12px 4px 4px'>"
                                + field("Name", "<input name='name' placeholder='Diamond rush / chest sweep' required>", 2)
                                + field("At least (changes)", "<input name='minActions' type='number' min='1' value='25'>", 1)
                                + field("Within (seconds)", "<input name='windowSeconds' type='number' min='60' value='600'>", 1)
                                + field("Kind of change", "<select name='action'><option value=''>Any</option><option value='break'>Break</option><option value='place'>Place</option><option value='remove'>Take from container</option><option value='add'>Put into container</option></select>", 1)
                                + field("Priority", "<select name='priority'><option>HIGH</option><option>URGENT</option><option>NORMAL</option><option>LOW</option></select>", 1)
                                + field("Block or item", "<input name='material' placeholder='Optional, e.g. diamond_ore'>", 2)
                                + "<label class='g-check'><input name='enabled' type='checkbox' checked>Enabled</label>"
                                + "<label class='g-check'><input name='autoCase' type='checkbox' checked>Open a case</label>"
                                + "<button class='g-btn g-primary'>" + ic("rule", 20) + "Save rule</button>"
                                + "<button id='guardian-alert-evaluate' type='button' class='g-btn g-tonal'>" + ic("task_alt", 20) + "Check now</button>"
                                + "</form></details>")
                : "";

        String coreProtectPanel = canImport
                ? card("Import from CoreProtect", "database", "Copies history from CoreProtect, if it is installed, so older changes show up here too.",
                        "<div style='display:flex;align-items:center;justify-content:space-between;font-size:13px;color:var(--onv)'><span>CoreProtect</span><span id='coreprotect-status' class='g-chip'>Checking</span></div>"
                                + "<form id='coreprotect-import' class='g-form'>"
                                + field("Look back (hours)", "<input name='hours' type='number' min='1' max='2160' value='24'>", 1)
                                + field("Max rows", "<input name='limit' type='number' min='1' max='10000' value='2000'>", 1)
                                + field("Player", "<input name='player' placeholder='Every player'>", 2)
                                + "<button class='g-btn g-primary' style='grid-column:1/-1'>" + ic("sync", 20) + "Import</button>"
                                + "</form>")
                : "";

        String[][] metrics = {
                {"Blocks broken", "guardian-broken", "var(--ec)", "var(--oec)"}, {"Blocks placed", "guardian-placed", "var(--okc)", "var(--onokc)"},
                {"Items taken", "guardian-removed", "var(--warnc)", "var(--onwarnc)"}, {"Items added", "guardian-added", "var(--sc2)", "var(--osc2)"},
                {"Players", "guardian-players", "var(--tc)", "var(--otc)"}};
        StringBuilder strip = new StringBuilder("<div class='g-metrics' aria-label='Recorded since Guardian started'>");
        for (String[] metric : metrics) {
            strip.append("<div class='g-metric' style='background:").append(metric[2]).append(";color:").append(metric[3])
                    .append("'><span class='g-metric-k'>").append(metric[0]).append("</span><span id='").append(metric[1]).append("' class='g-metric-v'>0</span></div>");
        }
        strip.append("</div>");

        java.util.List<String[]> tabs = new java.util.ArrayList<>();
        tabs.add(new String[]{"lookup", "manage_search", "Lookup"});
        tabs.add(new String[]{"alerts", "notifications_active", "Alerts"});
        if (canCases || canNotes) tabs.add(new String[]{"cases", "cases", "Cases"});
        if (canRollback) tabs.add(new String[]{"rollback", "history", "Rollback"});
        if (canManage) tabs.add(new String[]{"protection", "shield_lock", "Protection"});
        tabs.add(new String[]{"storage", "database", "Storage"});
        StringBuilder tabBar = new StringBuilder("<nav class='g-tabs' role='tablist' aria-label='Guardian sections'>");
        for (int i = 0; i < tabs.size(); i++) {
            tabBar.append(workspaceTab(tabs.get(i)[0], tabs.get(i)[1], tabs.get(i)[2], i, tabs.size(), i == 0));
        }
        tabBar.append("</nav>");

        String lookup = "<div data-guardian-workspace='lookup' class='g-ws'>"
                + "<section class='guardian-card g-search'>"
                + "<div class='g-head'>" + ic("manage_search", 24, "color:var(--p)") + "<div style='flex:1;min-width:0'><h2>Who changed what?</h2>"
                + "<p class='g-desc'>Search by player, block, item or world. Click a result to see details and next steps.</p></div></div>"
                + "<div class='g-chips' role='group' aria-label='Quick searches'>"
                + preset("hours=1", "schedule", "Last hour") + preset("hours=24", "today", "Last 24 hours") + preset("hours=168", "date_range", "Last 7 days")
                + preset("action=break", "heart_broken", "Breaks &amp; thefts") + preset("action=place", "add_box", "Placements")
                + "<button type='button' class='g-chip-btn' data-guardian-preset='reset'>" + ic("restart_alt", 18) + "Reset</button>"
                + "</div>"
                + "<form id='guardian-filters' class='g-search-form'>"
                + fieldSearch("Search", "<input name='q' placeholder='Player, block, item or world'>", true)
                + fieldSearch("Player", "<input name='player' placeholder='Exact or partial'>", false)
                + fieldSearch("World", "<select id='guardian-world' name='world'><option value=''>All worlds</option></select>", false)
                + fieldSearch("Look back (hours)", "<input name='hours' type='number' min='1' max='2160' value='24'>", false)
                + "<button class='g-btn g-primary g-search-btn'>" + ic("search", 20) + "Search</button>"
                + "<details class='g-more' style='grid-column:1/-1'><summary>" + ic("tune", 20) + "More filters: kind of change, position, blocks</summary>"
                + "<div style='display:grid;grid-template-columns:repeat(auto-fit,minmax(min(130px,100%),1fr));gap:16px 12px;padding:18px 4px 4px'>"
                + fieldSearch("Kind of change", "<select name='action'><option value=''>Every kind</option><option value='break'>Breaks &amp; removals</option><option value='place'>Placements &amp; additions</option></select>", false)
                + fieldSearch("X", "<input name='x' type='number'>", false)
                + fieldSearch("Y", "<input name='y' type='number'>", false)
                + fieldSearch("Z", "<input name='z' type='number'>", false)
                + fieldSearch("Radius (blocks)", "<input name='radius' type='number' min='0' value='5'>", false)
                + fieldSearch("Only these", "<input name='include' placeholder='diamond_ore,chest'>", false)
                + fieldSearch("Ignore these", "<input name='exclude' placeholder='stone,dirt'>", false)
                + "</div></details>"
                + "</form>"
                + (savedFilters.isEmpty() && exportButtons.isEmpty() ? "" : "<div class='g-search-foot'>" + savedFilters
                + (exportButtons.isEmpty() ? "" : "<div class='g-exports'>" + exportButtons + "</div>") + "</div>")
                + "</section>"
                + "<div class='g-split'>"
                + "<section class='guardian-card g-results' style='padding:0;gap:0;overflow:hidden'>"
                + "<div class='g-results-head'>"
                + "<div style='flex:1;min-width:150px'><h2>Results</h2><div id='guardian-status-line' class='g-desc'>Loading Guardian data&hellip;</div></div>"
                + "<div class='g-seg' role='tablist' aria-label='Result type'>"
                + tabButton("timeline", "All", 0, true) + tabButton("blocks", "Blocks", 1, false) + tabButton("containers", "Containers", 2, false)
                + "</div>"
                + "<div style='display:flex;align-items:center;gap:2px'>"
                + "<button id='guardian-page-prev' type='button' data-guardian-page='-1' class='guardian-page-btn' aria-label='Previous page' title='Previous page' disabled style='height:40px;width:44px;border:0;border-radius:20px 6px 6px 20px;background:var(--sch);color:var(--onv);display:grid;place-items:center;cursor:pointer'>" + ic("chevron_left", 20) + "</button>"
                + "<span id='guardian-page-label' style='height:40px;padding:0 14px;display:flex;align-items:center;background:var(--sch);color:var(--onv);font:600 12px \"JetBrains Mono\",monospace;border-radius:6px;white-space:nowrap'>0 of 0</span>"
                + "<button id='guardian-page-next' type='button' data-guardian-page='1' class='guardian-page-btn' aria-label='Next page' title='Next page' disabled style='height:40px;width:44px;border:0;border-radius:6px 20px 20px 6px;background:var(--sch);color:var(--onv);display:grid;place-items:center;cursor:pointer'>" + ic("chevron_right", 20) + "</button>"
                + "</div></div>"
                + table("guardian-timeline-view", "guardian-timeline-table", "WHAT", "")
                + table("guardian-block-view", "guardian-block-table", "WHAT", "display:none")
                + table("guardian-container-view", "guardian-container-table", "WHAT", "display:none")
                + "</section>"
                + "<aside id='guardian-inspector' class='guardian-card g-inspect'>"
                + "<div class='g-head'>" + ic("my_location", 24, "color:var(--p)") + "<h2 style='flex:1'>Selected change</h2></div>"
                + "<div id='guardian-selection'><div class='g-pick'>" + ic("touch_app", 32) + "<span>Click a change in the results to see who did it, where, and what you can do about it.</span></div></div>"
                + "<div id='guardian-inspect-more' class='hidden' style='display:flex;flex-direction:column;gap:12px'>"
                + "<div class='g-actions'>"
                + "<button id='guardian-copy-tp' type='button' class='g-btn g-tonal' disabled title='Copy a /tp command to this position'>" + ic("content_copy", 18) + "Copy /tp</button>"
                + "<button id='guardian-fill-action' type='button' class='g-btn g-tonal' disabled" + (canRollback ? "" : " hidden") + " title='Open Rollback with this player and position filled in'>" + ic("history", 18) + "Roll back here</button>"
                + (canCases ? "<button id='guardian-attach-evidence' type='button' class='g-btn g-tonal' disabled title='Attach this change to the selected case'>" + ic("attach_file", 18) + "Add to case</button>" : "")
                + (canNotes ? "<button id='guardian-flag-player' type='button' class='g-btn g-tonal' disabled title='Write a watchlist note about this player'>" + ic("flag", 18) + "Note player</button>" : "")
                + "</div>"
                + "<div><p class='g-label'>Dig deeper</p><div class='g-tools'>"
                + "<button type='button' data-guardian-tool='near' class='g-btn g-outline'>" + ic("radar", 18) + "Who else was here?</button>"
                + "<button type='button' data-guardian-tool='lookup' class='g-btn g-outline'>" + ic("person_search", 18) + "Everything by this player</button>"
                + "<button type='button' data-guardian-tool='has-placed' class='g-btn g-outline'>" + ic("add_box", 18) + "Was a block placed here?</button>"
                + "<button type='button' data-guardian-tool='has-removed' class='g-btn g-outline'>" + ic("indeterminate_check_box", 18) + "Was something taken here?</button>"
                + "</div><div id='guardian-tool-result' class='g-result hidden' style='margin-top:8px'></div></div>"
                + "<div><p class='g-label'>This player&rsquo;s recent changes in this world</p><div id='guardian-replay' class='g-list g-scroll' style='font-size:14px;color:var(--onv)'></div></div>"
                + "<div id='guardian-restore-wrap'><p class='g-label'>Items that could be restored here</p><div id='guardian-container-restore' class='g-list g-scroll' style='font-size:14px;color:var(--onv)'></div></div>"
                + "</div></aside>"
                + "</div></div>";

        String alerts = "<div data-guardian-workspace='alerts' class='g-ws hidden'>"
                + lead("Things Guardian thinks deserve a look. Click a player to look up everything they changed.")
                + "<div class='g-grid'>"
                + card("Needs attention", "inbox", "Triggered alert rules and open cases.", "<div id='guardian-inbox' class='g-list g-scroll'></div>")
                + card("Unusual players", "speed", "Scored by how much they broke, took from containers and how many rare blocks were involved.", "<div id='guardian-scores' class='g-list g-scroll'></div>")
                + card("Hotspots", "local_fire_department", "Places where one player changed a lot in a short time.", "<div id='guardian-incidents' class='g-list g-scroll'></div>")
                + card("Insights", "query_stats", "Who is most active, where and when &ndash; for the time range of your search.", "<div id='guardian-insights' style='display:flex;flex-direction:column;gap:12px'></div>")
                + "</div></div>";

        String cases = canCases || canNotes
                ? "<div data-guardian-workspace='cases' class='g-ws hidden'>"
                + lead("Keep track of incidents and suspicious players. Tip: select a change in Lookup and use &ldquo;Add to case&rdquo; to attach it as evidence.")
                + "<div class='g-grid'>" + casePanel + notesPanel + "</div></div>"
                : "";

        String rollback = canRollback
                ? "<div data-guardian-workspace='rollback' class='g-ws hidden'><div class='g-grid'>" + actionPanel + rollbackHelp + "</div></div>"
                : "";

        String protection = canManage
                ? "<div data-guardian-workspace='protection' class='g-ws hidden'>"
                + lead("Get warned automatically instead of searching by hand.")
                + "<div class='g-grid'>" + regionPanel + alertRulePanel + "</div></div>"
                : "";

        String storage = "<div data-guardian-workspace='storage' class='g-ws hidden'><div class='g-grid'>"
                + card("Recording", "storage", "Guardian records changes on its own &ndash; CoreProtect is optional.", "<div id='guardian-status' class='g-list'></div>")
                + retentionPanel + purgePanel + coreProtectPanel
                + card("Admin actions", "manage_history", "Rollbacks, deletions and other Guardian actions by your team.", "<div id='guardian-activity' class='g-list g-scroll'></div>")
                + "</div></div>";

        String content = styles()
                + "<div data-screen-label='Guardian' class='guardian-main' style='display:flex;flex-direction:column;gap:16px'>"
                + "<div class='g-intro'>" + ic("shield", 28) + "<div style='flex:1;min-width:0'><b>Guardian records every block and container change on your server.</b>"
                + "<span>Find out who did what, undo griefing and get warned early. Totals below count everything recorded so far.</span></div>"
                + "<span id='guardian-db-chip' class='g-chip'>Checking&hellip;</span></div>"
                + strip
                + tabBar
                + lookup + alerts + cases + rollback + protection + storage
                + "</div>"
                + script(canCases);
        return HtmlTemplate.page("Guardian", "/guardian", content);
    }

    private static String ic(String name, int size) {
        return "<span class='material-symbols-rounded' aria-hidden='true' style='font-size:" + size + "px'>" + name + "</span>";
    }

    private static String ic(String name, int size, String style) {
        return "<span class='material-symbols-rounded' aria-hidden='true' style='font-size:" + size + "px;" + style + "'>" + name + "</span>";
    }

    private static String lead(String text) {
        return "<p class='g-lead'>" + text + "</p>";
    }

    private static String preset(String query, String icon, String label) {
        return "<button type='button' class='g-chip-btn' data-guardian-preset='" + query + "'>" + ic(icon, 18) + label + "</button>";
    }

    private static String card(String title, String icon, String description, String body) {
        return "<section class='guardian-card'>"
                + "<div class='g-head'>" + ic(icon, 24, "color:var(--p)") + "<div style='flex:1;min-width:0'><h2>" + title + "</h2>"
                + (description.isEmpty() ? "" : "<p class='g-desc'>" + description + "</p>") + "</div></div>" + body + "</section>";
    }

    /** Outlined field with a floating label; {@code span} 2 = full width in the two-column form grid. */
    private static String field(String label, String control, int span) {
        return "<label class='g-field'" + (span == 2 ? " style='grid-column:1/-1'" : "") + "><span>" + label + "</span>" + control + "</label>";
    }

    private static String fieldSearch(String label, String control, boolean wide) {
        return "<label class='g-field" + (wide ? " g-wide" : "") + "'><span>" + label + "</span>" + control + "</label>";
    }

    private static String tabButton(String tab, String label, int i, boolean active) {
        return "<button type='button' data-guardian-tab='" + tab + "' data-i='" + i + "' class='guardian-tab' role='tab' aria-selected='" + active + "' style='height:40px;padding:0 16px;border:0;border-radius:"
                + M3.segRadius(i, 3, active) + ";background:" + M3.segBg(active) + ";color:" + M3.segFg(active) + ";font-weight:600;cursor:pointer'>" + label + "</button>";
    }

    private static String workspaceTab(String tab, String icon, String label, int i, int n, boolean active) {
        return "<button type='button' role='tab' aria-selected='" + active + "' data-guardian-workspace-tab='" + tab + "' data-i='" + i + "' data-n='" + n
                + "' class='g-wtab" + (active ? " on" : "") + "' style='border-radius:" + M3.segRadius(i, n, active) + "'>"
                + ic(icon, 20) + "<span>" + label + "</span>"
                + ("alerts".equals(tab) ? "<span class='g-badge hidden' data-guardian-badge='alerts'></span>" : "") + "</button>";
    }

    private static String table(String id, String bodyId, String third, String style) {
        return "<div id='" + id + "' class='g-tablewrap' style='" + style + "'><div class='g-tableinner'>"
                + "<div class='g-trow g-thead'><span>TIME</span><span>PLAYER</span><span>" + third + "</span><span>BLOCK / ITEM</span><span>WHERE</span><span>SOURCE</span></div>"
                + "<div id='" + bodyId + "'></div></div></div>";
    }

    private static String styles() {
        return """
        <style>
        .guardian-main .guardian-card{background:var(--scl);border-radius:32px;padding:20px;display:flex;flex-direction:column;gap:14px;min-width:0;box-sizing:border-box}
        .guardian-main .g-head{display:flex;align-items:flex-start;gap:12px}
        .guardian-main .g-head>.material-symbols-rounded{margin-top:1px;flex:none}
        .guardian-main h2{margin:0;font-size:16px;font-weight:600;line-height:24px}
        .guardian-main .g-desc{margin:2px 0 0;font-size:13px;line-height:18px;color:var(--onv)}
        .guardian-main .g-lead{margin:0 6px;font-size:14px;line-height:20px;color:var(--onv)}
        .guardian-main .g-intro{display:flex;align-items:center;gap:14px;padding:16px 20px;border-radius:28px;background:var(--pc);color:var(--opc)}
        .guardian-main .g-intro b{display:block;font-size:15px;line-height:22px}
        .guardian-main .g-intro div>span{display:block;font-size:13px;line-height:18px;opacity:.85;margin-top:2px}
        .guardian-main .g-metrics{display:grid;grid-template-columns:repeat(5,minmax(0,1fr));gap:2px}
        .guardian-main .g-metric{border-radius:8px;padding:16px 20px;display:flex;flex-direction:column;gap:2px;min-width:0}
        .guardian-main .g-metric:first-child{border-radius:32px 8px 8px 32px}
        .guardian-main .g-metric:last-child{border-radius:8px 32px 32px 8px}
        .guardian-main .g-metric-k{font-size:12px;font-weight:700;letter-spacing:.4px;text-transform:uppercase;white-space:nowrap;overflow:hidden;text-overflow:ellipsis}
        .guardian-main .g-metric-v{font-size:34px;line-height:42px;font-weight:800;font-variation-settings:'wdth' 125;font-variant-numeric:tabular-nums}
        .guardian-main .g-tabs{display:flex;gap:2px;overflow-x:auto;scrollbar-width:none;padding:2px 0}
        .guardian-main .g-tabs::-webkit-scrollbar{display:none}
        .guardian-main .g-wtab{height:48px;padding:0 18px;border:0;background:var(--sch);color:var(--onv);font:inherit;font-size:14px;font-weight:600;display:flex;align-items:center;justify-content:center;gap:8px;white-space:nowrap;flex:1 0 auto;cursor:pointer;transition:border-radius .3s var(--std),background var(--dur-s) var(--std),color var(--dur-s) var(--std)}
        .guardian-main .g-wtab:hover{background:var(--schh)}
        .guardian-main .g-wtab.on{background:var(--p);color:var(--op)}
        .guardian-main .g-badge{min-width:20px;height:20px;padding:0 6px;border-radius:10px;background:var(--e);color:var(--oe);font-size:11px;font-weight:700;display:inline-grid;place-items:center;box-sizing:border-box}
        .guardian-main .g-ws{display:flex;flex-direction:column;gap:12px}
        .guardian-main .g-chips{display:flex;gap:8px;flex-wrap:wrap;align-items:center}
        .guardian-main .g-chip-btn{height:36px;padding:0 14px 0 10px;border:1px solid var(--olv);border-radius:10px;background:transparent;color:var(--onv);font:inherit;font-size:13px;font-weight:600;display:inline-flex;align-items:center;gap:6px;cursor:pointer;transition:background .2s,border-radius .3s,color .2s}
        .guardian-main .g-chip-btn:hover{background:var(--sch)}
        .guardian-main .g-chip-btn.on{background:var(--sc2);color:var(--osc2);border-color:var(--sc2);border-radius:18px}
        .guardian-main .g-search-form{display:grid;grid-template-columns:repeat(auto-fit,minmax(min(170px,100%),1fr));gap:16px 12px;align-items:end;margin:6px 0 0}
        .guardian-main .g-wide{grid-column:span 2}
        .guardian-main .g-search-btn{height:52px}
        .guardian-main .g-search-foot{display:flex;gap:12px;align-items:center;flex-wrap:wrap;justify-content:space-between;border-top:1px solid var(--olv);padding-top:14px}
        .guardian-main .g-saved{display:flex;align-items:center;gap:8px;flex-wrap:wrap;flex:1;min-width:0}
        .guardian-main .g-save-form{display:flex;gap:6px;margin:0;flex:1 1 240px;max-width:360px}
        .guardian-main .g-save-form .g-input{height:40px;flex:1;min-width:0}
        .guardian-main .g-save-form .g-btn{height:40px}
        .guardian-main .g-exports{display:flex;gap:6px;flex-wrap:wrap}
        .guardian-main .g-fchip{display:inline-flex;align-items:center;height:36px;border-radius:10px;background:var(--sc2);color:var(--osc2);padding:0 2px 0 12px;gap:2px;max-width:100%}
        .guardian-main .g-fchip .guardian-filter{border:0;background:none;color:inherit;font:inherit;font-size:13px;font-weight:600;cursor:pointer;max-width:180px;white-space:nowrap;overflow:hidden;text-overflow:ellipsis;padding:0}
        .guardian-main .g-fchip .g-x{color:inherit}
        .guardian-main .g-split{display:grid;grid-template-columns:minmax(0,1fr) minmax(300px,360px);gap:12px;align-items:start}
        .guardian-main .g-inspect{position:sticky;top:12px}
        .guardian-main .g-results{container:gres/inline-size}
        .guardian-main .g-results-head{display:flex;align-items:center;gap:12px;padding:18px 20px;flex-wrap:wrap}
        .guardian-main .g-seg{display:flex;gap:2px}
        .guardian-main .g-tablewrap{overflow-x:auto}
        .guardian-main .g-tableinner{min-width:760px;padding:0 8px 8px}
        .guardian-main .g-pick{display:flex;flex-direction:column;align-items:center;gap:10px;text-align:center;padding:24px 16px;border-radius:20px;background:var(--bg);color:var(--onv);font-size:14px;line-height:20px}
        .guardian-main .g-sentence{font-size:15px;line-height:22px;padding:4px 4px 6px}
        .guardian-main .g-actions{display:grid;grid-template-columns:1fr 1fr;gap:8px}
        .guardian-main .g-actions .g-btn{height:40px;padding:0 12px;font-size:13px}
        .guardian-main .g-tools{display:flex;flex-direction:column;gap:6px}
        .guardian-main .g-tools .g-btn{justify-content:flex-start;width:100%}
        .guardian-main .g-steps{margin:0;padding:0;list-style:none;counter-reset:gs;display:flex;flex-direction:column;gap:8px}
        .guardian-main .g-steps li{counter-increment:gs;display:flex;gap:12px;align-items:flex-start;padding:12px 14px;border-radius:16px;background:var(--bg);font-size:14px;line-height:20px;color:var(--onv)}
        .guardian-main .g-steps li::before{content:counter(gs);flex:none;width:26px;height:26px;border-radius:13px;background:var(--pc);color:var(--opc);display:grid;place-items:center;font-weight:700;font-size:13px}
        .guardian-main .g-steps b{color:var(--on)}
        .guardian-main .g-steps a{color:var(--p);font-weight:600}
        .guardian-main [hidden]{display:none!important}
        .guardian-main .g-grid{display:grid;grid-template-columns:repeat(auto-fill,minmax(min(320px,100%),1fr));gap:12px;align-items:start}
        .guardian-main .g-grid.hidden{display:none}
        .guardian-main .g-trow{display:grid;grid-template-columns:90px 140px 110px minmax(160px,1.4fr) minmax(180px,1.4fr) 100px;gap:12px;padding:10px 12px;align-items:center;border-radius:16px}
        .guardian-main .g-thead{font-size:12px;font-weight:600;color:var(--onv);letter-spacing:.4px}
        .guardian-main .guardian-row{cursor:pointer;transition:background .15s}
        .guardian-main .guardian-row:hover{background:var(--sch)}
        .guardian-main .guardian-row.is-selected{background:var(--sc2);color:var(--osc2)}
        .guardian-main .g-t-time{font:13px 'JetBrains Mono',monospace;color:var(--onv)}
        .guardian-main .g-t-player{font-weight:600;white-space:nowrap;overflow:hidden;text-overflow:ellipsis}
        .guardian-main .g-t-target{font:13px 'JetBrains Mono',monospace;white-space:nowrap;overflow:hidden;text-overflow:ellipsis}
        .guardian-main .g-t-loc{font-size:13px;color:var(--onv);white-space:nowrap;overflow:hidden;text-overflow:ellipsis}
        .guardian-main .g-t-src{font-size:12px;color:var(--onv)}
        .guardian-main .is-selected :is(.g-t-time,.g-t-loc,.g-t-src){color:inherit;opacity:.85}
        .guardian-main .g-act{height:26px;padding:0 10px;border-radius:13px;font-size:12px;font-weight:700;display:inline-flex;align-items:center;white-space:nowrap}
        .guardian-main .g-act.break{background:var(--ec);color:var(--oec)}.guardian-main .g-act.place{background:var(--okc);color:var(--onokc)}
        .guardian-main .g-act.removed{background:var(--warnc);color:var(--onwarnc)}.guardian-main .g-act.added{background:var(--sc2);color:var(--osc2)}
        .guardian-main .g-empty{padding:28px 12px;text-align:center;color:var(--onv)}
        .guardian-main .g-field{position:relative;display:block;min-width:0}
        .guardian-main .g-field>span:first-child{position:absolute;top:-8px;left:12px;padding:0 4px;background:var(--scl);font-size:12px;line-height:16px;color:var(--onv);z-index:2;pointer-events:none}
        .guardian-main .g-field input,.guardian-main .g-field select,.guardian-main .g-field textarea,.guardian-main .g-input{width:100%;box-sizing:border-box;height:52px;border-radius:12px;border:1px solid var(--ol);background:transparent;padding:0 16px;color:var(--on);font:inherit;font-size:15px;outline:none;box-shadow:none}
        .guardian-main .g-input{height:48px;border-radius:24px;border-color:var(--olv)}
        .guardian-main .g-field textarea{height:auto;min-height:92px;padding:14px 16px;line-height:22px;resize:vertical}
        .guardian-main .g-field input:focus,.guardian-main .g-field select:focus,.guardian-main .g-field textarea:focus,.guardian-main .g-input:focus{border:2px solid var(--p);padding-left:15px;padding-right:15px}
        .guardian-main .g-field .dash-select-button{min-height:52px}
        .guardian-main .g-form{display:grid;grid-template-columns:1fr 1fr;gap:16px 8px;align-items:end;margin:4px 0 0}
        .guardian-main .g-trio{grid-column:1/-1;display:grid;grid-template-columns:repeat(3,1fr);gap:8px}
        .guardian-main .g-check{display:flex;align-items:center;gap:10px;min-height:44px;border-radius:14px;background:var(--bg);padding:0 14px;font-size:14px;cursor:pointer}
        .guardian-main .g-check input{accent-color:var(--p);width:18px;height:18px;margin:0}
        .guardian-main .g-btn{height:44px;padding:0 16px;border:0;border-radius:22px;font-size:14px;font-weight:600;display:inline-flex;align-items:center;justify-content:center;gap:6px;cursor:pointer;text-decoration:none;box-sizing:border-box}
        .guardian-main .g-btn:hover{border-radius:14px}
        .guardian-main .g-btn:disabled{opacity:.38;cursor:default}
        .guardian-main .g-primary{background:var(--p);color:var(--op);height:48px;border-radius:16px}.guardian-main .g-primary:hover{border-radius:24px}
        .guardian-main .g-tonal{background:var(--sc2);color:var(--osc2)}
        .guardian-main .g-danger{background:var(--ec);color:var(--oec)}
        .guardian-main .g-outline,.guardian-main a.g-outline{height:36px;padding:0 14px;border:1px solid var(--olv);border-radius:18px;background:transparent;color:var(--onv);font-weight:600;display:inline-flex;align-items:center;gap:6px;text-decoration:none}
        .guardian-main .g-outline:hover{background:var(--sch)}
        .guardian-main .g-more{border-radius:20px;background:var(--bg)}
        .guardian-main .g-more>summary{display:flex;align-items:center;gap:8px;padding:14px 16px;cursor:pointer;color:var(--p);font-weight:600;list-style:none}
        .guardian-main .g-more>summary::-webkit-details-marker{display:none}
        .guardian-main .g-more[open]{padding:0 12px 12px}
        .guardian-main .g-more[open]>summary{padding:14px 4px}
        .guardian-main .g-more .g-field>span:first-child{background:var(--bg)}
        .guardian-main .g-list{display:flex;flex-direction:column;gap:4px}
        .guardian-main .g-scroll{max-height:280px;overflow-y:auto}
        .guardian-main .g-scroll-s{max-height:180px;overflow-y:auto}
        .guardian-main .g-item{display:block;width:100%;text-align:left;border:0;border-radius:16px;background:var(--bg);color:var(--on);padding:10px 14px;font:inherit;font-size:14px;box-sizing:border-box}
        .guardian-main button.g-item{cursor:pointer;transition:background .2s}
        .guardian-main button.g-item:hover{background:var(--sch)}
        .guardian-main .g-item.is-selected{background:var(--sc2);color:var(--osc2)}
        .guardian-main .g-item.tone-alert{background:var(--ec);color:var(--oec)}
        .guardian-main .g-item.tone-warn{background:var(--warnc);color:var(--onwarnc)}
        .guardian-main .g-line{display:flex;align-items:center;justify-content:space-between;gap:8px;min-width:0}
        .guardian-main .g-title{font-weight:600;white-space:nowrap;overflow:hidden;text-overflow:ellipsis;min-width:0}
        .guardian-main .g-sub{display:block;font-size:12px;line-height:16px;color:var(--onv);white-space:nowrap;overflow:hidden;text-overflow:ellipsis;margin-top:2px}
        .guardian-main :is(.tone-alert,.tone-warn,.is-selected) .g-sub{color:inherit;opacity:.85}
        .guardian-main .g-num{font:500 12px 'JetBrains Mono',monospace;flex:none}
        .guardian-main .g-chip{height:22px;padding:0 8px;border-radius:8px;font-size:11px;font-weight:700;display:inline-flex;align-items:center;flex:none;background:var(--schh);color:var(--onv)}
        .guardian-main .g-chip.alert{background:var(--ec);color:var(--oec)}.guardian-main .g-chip.warn{background:var(--warnc);color:var(--onwarnc)}
        .guardian-main .g-chip.ok{background:var(--okc);color:var(--onokc)}.guardian-main .g-chip.info{background:var(--sc2);color:var(--osc2)}
        .guardian-main .g-none{padding:14px;text-align:center;color:var(--onv);border-radius:16px;background:var(--bg);font-size:13px}
        .guardian-main .g-kv{display:flex;justify-content:space-between;gap:12px;padding:10px 14px;border-radius:14px;background:var(--bg);font-size:14px}
        .guardian-main .g-kv>span:first-child{color:var(--onv)}
        .guardian-main .g-label{font-size:12px;font-weight:600;letter-spacing:.5px;color:var(--onv);text-transform:uppercase;margin:0 0 6px}
        .guardian-main .g-x{width:28px;height:28px;border-radius:14px;border:0;background:transparent;color:var(--onv);display:grid;place-items:center;cursor:pointer;flex:none}
        .guardian-main .g-x:hover{background:var(--ec);color:var(--oec)}
        .guardian-main .g-result{border-radius:16px;background:var(--bg);padding:12px 14px;font-size:13px;color:var(--onv)}
        .guardian-main .hidden{display:none!important}
        @container gres (max-width:720px){
          .guardian-main .g-tableinner{min-width:0}
          .guardian-main .g-thead{display:none}
          .guardian-main .g-trow{grid-template-columns:minmax(0,1fr) auto;grid-template-areas:"player act" "target time" "loc src";gap:2px 10px;padding:12px 14px;margin-bottom:2px;background:var(--bg)}
          .guardian-main .g-t-player{grid-area:player}.guardian-main .g-t-act{grid-area:act;justify-self:end}
          .guardian-main .g-t-target{grid-area:target}.guardian-main .g-t-time{grid-area:time;justify-self:end}
          .guardian-main .g-t-loc{grid-area:loc}.guardian-main .g-t-src{grid-area:src;justify-self:end}
        }
        @media (max-width:1180px){.guardian-main .g-split{grid-template-columns:minmax(0,1fr)}.guardian-main .g-inspect{position:static}}
        @media (max-width:900px){
          .guardian-main .g-metrics{grid-template-columns:repeat(6,minmax(0,1fr))}
          .guardian-main .g-metric{grid-column:span 2;padding:12px 14px}
          .guardian-main .g-metric:nth-child(n+4){grid-column:span 3}
          .guardian-main .g-metric:first-child{border-radius:24px 8px 8px 8px}
          .guardian-main .g-metric:nth-child(3){border-radius:8px 24px 8px 8px}
          .guardian-main .g-metric:nth-child(4){border-radius:8px 8px 8px 24px}
          .guardian-main .g-metric:last-child{border-radius:8px 8px 24px 8px}
          .guardian-main .g-metric-v{font-size:24px;line-height:30px}
          .guardian-main .g-metric-k{font-size:11px;line-height:14px;white-space:normal;letter-spacing:.2px}
        }
        @media (max-width:760px){
          .guardian-main .guardian-card{border-radius:24px;padding:16px}
          .guardian-main .g-intro{display:none}
          .guardian-main .g-intro>.material-symbols-rounded{display:none}
          .guardian-main .g-wtab{height:44px;padding:0 14px;flex:none}
          .guardian-main .g-results-head{padding:14px 16px}
          .guardian-main .g-wide{grid-column:1/-1}
          .guardian-main .g-chip-btn{height:34px;font-size:12.5px}
        }
        @media (prefers-reduced-motion:no-preference){.guardian-main .guardian-row:nth-child(-n+10){animation:guardian-row-in .36s cubic-bezier(.2,0,0,1) both}@keyframes guardian-row-in{from{opacity:0;transform:translateX(-10px)}to{opacity:1;transform:none}}}
        </style>
        """;
    }

    private static String script(boolean canCases) {
        return """
        <script>
        (function(){
        if(window.dashPageAbortController){try{window.dashPageAbortController.abort();}catch(_){}}
        const guardianAbortController=new AbortController();
        window.dashPageAbortController=guardianAbortController;
        const guardianEventOptions={signal:guardianAbortController.signal};
        const esc=s=>(s??'').toString().replace(/[&<>"']/g,c=>({'&':'&amp;','<':'&lt;','>':'&gt;','"':'&quot;',"'":'&#39;'}[c]));
        const fmt=n=>Number(n||0).toLocaleString('en-US');
        const asArray=value=>Array.isArray(value)?value:[];
        const form=document.getElementById('guardian-filters');
        let activeGuardianTab='timeline';
        let selectedEvent=null;
        let selectedCaseId=0;
        let guardianRows={timeline:[],blocks:[],containers:[]};
        let guardianPage={timeline:1,blocks:1,containers:1};
        let guardianLoadSequence=0;
        const guardianPageSize=10;
        function params(){return new URLSearchParams(new FormData(form));}
        function actionFor(type,action){if(!action)return'';if(type==='blocks')return action==='break'?'break':'place';return action==='break'?'remove':'add';}
        function loc(r){return `${esc(r.world)} · ${r.x}, ${r.y}, ${r.z}`;}
        function actLabel(type,action){const a=String(action||'').toUpperCase();if(type==='container')return a==='ADD'?['Put in','added']:['Took','removed'];return a==='PLACE'?['Placed','place']:['Broke','break'];}
        function statusLine(n){const hours=params().get('hours')||'24';return `${fmt(n)} ${n===1?'change':'changes'} in the last ${hours==='1'?'hour':hours+' hours'}`;}
        function syncPresets(){const p=params();document.querySelectorAll('[data-guardian-preset]').forEach(b=>{const v=b.dataset.guardianPreset;if(v==='reset')return;const kv=v.split('=');b.classList.toggle('on',(p.get(kv[0])||'')===kv[1]);});}
        function applyPreset(v){if(v==='reset'){form.reset();for(const el of form.elements){if(el.tagName==='SELECT')el.dispatchEvent(new Event('change'));}loadGuardian();return;}const kv=v.split('=');const el=form.elements[kv[0]];if(!el)return;el.value=(kv[0]==='action'&&el.value===kv[1])?'':kv[1];if(el.tagName==='SELECT')el.dispatchEvent(new Event('change'));loadGuardian();}
        function clock(t){const s=String(t||'');const m=s.match(/(\\d{1,2}:\\d{2}:\\d{2})/);return m?m[1]:s;}
        function none(text){return `<div class="g-none">${esc(text)}</div>`;}
        function activeRows(){return guardianRows[activeGuardianTab]||[];}
        function activeTotalPages(){return Math.max(1,Math.ceil(activeRows().length/guardianPageSize));}
        function pageRows(tab){const rows=guardianRows[tab]||[];const total=Math.max(1,Math.ceil(rows.length/guardianPageSize));const page=Math.min(Math.max(guardianPage[tab]||1,1),total);guardianPage[tab]=page;return rows.slice((page-1)*guardianPageSize,page*guardianPageSize);}
        function renderPagedGuardian(){renderTimeline(pageRows('timeline'));renderBlocks(pageRows('blocks'));renderContainers(pageRows('containers'));updatePager();}
        function updatePager(){const rows=activeRows();const total=activeTotalPages();const page=Math.min(Math.max(guardianPage[activeGuardianTab]||1,1),total);guardianPage[activeGuardianTab]=page;const label=document.getElementById('guardian-page-label');if(label){const start=rows.length?((page-1)*guardianPageSize+1):0;const end=Math.min(rows.length,page*guardianPageSize);label.textContent=`${fmt(start)}–${fmt(end)} of ${fmt(rows.length)}${rows.length>=100?'+':''}`;}const prev=document.getElementById('guardian-page-prev');const next=document.getElementById('guardian-page-next');if(prev){prev.disabled=page<=1;prev.style.opacity=page<=1?'.38':'1';}if(next){next.disabled=page>=total;next.style.opacity=page>=total?'.38':'1';}}
        async function apiJson(path,q){return fetch(path+(q?('?'+q):''),{credentials:'same-origin',cache:'no-store'}).then(async r=>{const body=await r.json().catch(()=>null);return r.ok?body:null;}).catch(()=>null);}
        async function postForm(path,data){return fetch(path,{method:'POST',headers:{'Content-Type':'application/x-www-form-urlencoded'},body:new URLSearchParams(data),credentials:'same-origin',cache:'no-store'}).then(async r=>{const body=await r.json().catch(()=>null);return body&&typeof body==='object'?body:{success:r.ok,error:r.ok?'':'Request failed'};}).catch(()=>({success:false,error:'Request failed'}));}
        async function loadGuardian(){
          const sequence=++guardianLoadSequence;
          const p=params();
          const base=new URLSearchParams(p);base.set('limit','100');
          const bp=new URLSearchParams(p);bp.set('limit','100');bp.set('action',actionFor('blocks',p.get('action')));
          const cp=new URLSearchParams(p);cp.set('limit','100');cp.set('action',actionFor('containers',p.get('action')));
          const [stats,status,timeline,blocks,containers,cases,filters,notes,insights]=await Promise.all([
            apiJson('/api/guardian/stats'),
            apiJson('/api/guardian/status'),
            apiJson('/api/guardian/timeline/events',base),
            apiJson('/api/guardian/logs/blocks',bp),
            apiJson('/api/guardian/logs/containers',cp),
            apiJson('/api/guardian/cases',new URLSearchParams('limit=20')),
            apiJson('/api/guardian/saved-filters'),
            loadPlayerNotes(p),
            loadInsights(p)
          ]);
          if(sequence!==guardianLoadSequence)return;
          if(stats){setText('guardian-broken',stats.totalBlocksBroken);setText('guardian-placed',stats.totalBlocksPlaced);setText('guardian-removed',stats.totalItemsRemoved);setText('guardian-added',stats.totalItemsAdded);setText('guardian-players',stats.uniquePlayers);}
          guardianRows={timeline:asArray(timeline),blocks:asArray(blocks),containers:asArray(containers)};
          guardianPage={timeline:1,blocks:1,containers:1};
          renderStatus(status);
          renderPagedGuardian();renderCases(asArray(cases));renderFilters(asArray(filters));renderPlayerNotes(asArray(notes));renderInsights(insights);
          loadGuardianPanels(p,sequence);
          updateExports(p);
          const line=document.getElementById('guardian-status-line');
          if(line)line.textContent=statusLine(guardianRows[activeGuardianTab].length);
          syncPresets();
        }
        async function loadInsights(p){const hours=p.get('hours')||'24';const since=new URLSearchParams();since.set('hours',hours);const [heat,suspicious,top,types,peaks]=await Promise.all([apiJson('/api/guardian/heatmap',since),apiJson('/api/guardian/suspicious',since),apiJson('/api/guardian/top-players',since),apiJson('/api/guardian/block-types',since),apiJson('/api/guardian/peak-hours',since)]);return {heat:asArray(heat),suspicious:asArray(suspicious),top:asArray(top),types:asArray(types),peaks:asArray(peaks)};}
        async function loadPlayerNotes(p){if(!document.getElementById('guardian-player-notes'))return[];const q=new URLSearchParams();q.set('limit','20');const search=p.get('player')||p.get('q')||'';if(search)q.set('q',search);return asArray(await apiJson('/api/guardian/player-notes',q));}
        async function loadGuardianPanels(p,sequence){const q=new URLSearchParams();q.set('hours',p.get('hours')||'24');q.set('limit','20');const [inbox,incidents,scores,regions,regionHits,rules,ruleHits,retention,activity]=await Promise.all([apiJson('/api/guardian/inbox',q),apiJson('/api/guardian/incidents',q),apiJson('/api/guardian/scores',q),apiJson('/api/guardian/protected-regions'),apiJson('/api/guardian/protected-regions/hits',q),apiJson('/api/guardian/alert-rules'),apiJson('/api/guardian/alert-rules/hits'),apiJson('/api/guardian/retention'),apiJson('/api/guardian/activity')]);if(sequence!==guardianLoadSequence)return;renderInbox(inbox);renderIncidents(asArray(incidents));renderScores(asArray(scores));renderRegions(asArray(regions));renderRegionHits(asArray(regionHits));renderAlertRules(asArray(rules));renderAlertHits(asArray(ruleHits));renderRetention(retention);renderActivity(asArray(activity));}
        function item(title,num,sub,tone){return `<div class="g-item${tone?' tone-'+tone:''}"><div class="g-line"><span class="g-title">${title}</span>${num!=null?`<span class="g-num">${num}</span>`:''}</div>${sub?`<span class="g-sub">${sub}</span>`:''}</div>`;}
        function smallList(title,rows,render){const safe=rows||[];return `<div><p class="g-label">${esc(title)}</p><div class="g-list">${safe.length?safe.slice(0,4).map(render).join(''):'<div class="g-none">No data yet.</div>'}</div></div>`;}
        function insightRow(left,right){return `<div class="g-item"><div class="g-line"><span class="g-title" style="font-weight:500">${left}</span><span class="g-num">${right}</span></div></div>`;}
        function renderInsights(data){const box=document.getElementById('guardian-insights');if(!box)return;if(!data){box.innerHTML=none('Insights unavailable.');return;}box.innerHTML=smallList('Most blocks broken',data.suspicious,r=>insightRow(esc(r.player||r.playerName||'Unknown'),fmt(r.totalBroken||r.total||0)))+smallList('Most active players',data.top,r=>insightRow(esc(r.player||r.playerName||'Unknown'),fmt(r.totalActions||r.total||0)))+smallList('Busiest chunks',data.heat,r=>insightRow(`${esc(r.world||'world')} ${r.chunkX}, ${r.chunkZ}`,fmt(r.count)))+smallList('Most changed blocks',data.types,r=>insightRow(esc(r.label||r.blockType||r.type||'Unknown'),fmt(r.count)))+smallList('Busiest hours',data.peaks,r=>insightRow(esc(r.label||r.hour||r.timeSlot||'Unknown'),fmt(r.count)));}
        function renderInbox(data){const badge=document.querySelector('[data-guardian-badge="alerts"]');if(badge){const n=(data&&data.alerts||[]).length+(data&&data.openCases||[]).length;badge.textContent=n>99?'99+':String(n);badge.classList.toggle('hidden',!n);}const box=document.getElementById('guardian-inbox');if(!box)return;if(!data){box.innerHTML=none('Inbox unavailable.');return;}const rows=[];(data.alerts||[]).slice(0,4).forEach(a=>rows.push(`<button type="button" class="g-item tone-alert" data-score-player="${esc(a.player)}"><div class="g-line"><span class="g-title">${esc(a.player)}</span><span class="g-num">${fmt(a.count)}</span></div><span class="g-sub">${esc(a.rule)}</span></button>`));(data.openCases||[]).slice(0,4).forEach(c=>rows.push(`<button type="button" data-case-id="${c.id}" data-guardian-goto="cases" class="guardian-case g-item"><div class="g-line"><span class="g-title">${esc(c.title)}</span><span class="g-chip">${esc(c.priority)}</span></div><span class="g-sub">${esc(c.player||'No player')}</span></button>`));box.innerHTML=rows.length?rows.join(''):none('Nothing needs your attention right now.');}
        function renderActivity(rows){const box=document.getElementById('guardian-activity');if(!box)return;rows=asArray(rows);if(!rows.length){box.innerHTML=none('No Guardian admin activity yet.');return;}box.innerHTML=rows.slice(0,6).map(r=>item(esc(r.action),null,`${esc(r.time||'')} · ${esc(r.details||'')}`)).join('');}
        function renderIncidents(rows){const box=document.getElementById('guardian-incidents');if(!box)return;if(!rows||!rows.length){box.innerHTML=none('No incident clusters yet.');return;}box.innerHTML=rows.slice(0,10).map(r=>`<button type="button" class="g-item" data-incident-player="${esc(r.player)}" data-incident-world="${esc(r.world)}"><div class="g-line"><span class="g-title">${esc(r.player)}</span><span class="g-chip warn">${fmt(r.score)}</span></div><span class="g-sub">${esc(r.world)} chunk ${r.chunkX}, ${r.chunkZ} · ${fmt(r.totalActions)} actions</span></button>`).join('');}
        function renderScores(rows){const box=document.getElementById('guardian-scores');if(!box)return;if(!rows||!rows.length){box.innerHTML=none('No scores yet.');return;}box.innerHTML=rows.slice(0,10).map(r=>`<button type="button" data-score-player="${esc(r.player)}" class="g-item"><div class="g-line"><span class="g-title">${esc(r.player)}</span><span class="g-chip ${r.severity==='CRITICAL'?'alert':r.severity==='HIGH'?'warn':'info'}">${esc(r.severity)} ${fmt(r.score)}</span></div><span class="g-sub">${fmt(r.blockBreaks)} breaks · ${fmt(r.containerRemoves)} removals · ${fmt(r.rareHits)} rare</span></button>`).join('');}
        function renderRegions(rows){const box=document.getElementById('guardian-regions');if(!box)return;if(!rows||!rows.length){box.innerHTML=none('No protected regions.');return;}box.innerHTML=rows.map(r=>`<div class="g-item" style="display:flex;align-items:center;gap:8px;padding:6px 6px 6px 14px"><button type="button" class="guardian-region" data-region='${esc(JSON.stringify(r))}' style="flex:1;min-width:0;text-align:left;border:0;background:none;color:inherit;font:inherit;cursor:pointer;padding:4px 0"><span class="g-title" style="display:block">${esc(r.name)}</span><span class="g-sub">${esc(r.world)} ${r.minX},${r.minY},${r.minZ} → ${r.maxX},${r.maxY},${r.maxZ}</span></button><button type="button" data-region-delete="${r.id}" class="g-x" aria-label="Delete region"><span class="material-symbols-rounded" style="font-size:16px">close</span></button></div>`).join('');}
        function renderRegionHits(rows){const box=document.getElementById('guardian-region-hits');if(!box)return;if(!rows||!rows.length){box.innerHTML=none('No protected-region hits.');return;}box.innerHTML=rows.slice(0,5).map(r=>item(esc(r.region),fmt(r.totalActions),`${esc(r.player)} · ${esc(r.world)}`,'warn')).join('');}
        function renderAlertRules(rows){const box=document.getElementById('guardian-alert-rules');if(!box)return;if(!rows||!rows.length){box.innerHTML=none('No alert rules.');return;}box.innerHTML=rows.map(r=>`<div class="g-item" style="display:flex;align-items:center;gap:8px;padding:6px 6px 6px 14px"><button type="button" class="guardian-alert-rule" data-rule='${esc(JSON.stringify(r))}' style="flex:1;min-width:0;text-align:left;border:0;background:none;color:inherit;font:inherit;cursor:pointer;padding:4px 0"><span class="g-title" style="display:block">${esc(r.name)}</span><span class="g-sub">${r.enabled?'Enabled':'Paused'} · ${fmt(r.minActions)} in ${fmt(r.windowSeconds)}s · ${esc(r.action||'any')}</span></button><button type="button" data-rule-delete="${r.id}" class="g-x" aria-label="Delete rule"><span class="material-symbols-rounded" style="font-size:16px">close</span></button></div>`).join('');}
        function renderAlertHits(rows){const box=document.getElementById('guardian-alert-hits');if(!box)return;if(!rows||!rows.length){box.innerHTML=none('No active rule hits.');return;}box.innerHTML=rows.slice(0,5).map(r=>item(esc(r.player),fmt(r.count),esc(r.rule),'alert')).join('');}
        function renderRetention(row){const box=document.getElementById('guardian-retention-status');if(!box||!row)return;box.textContent=`Keeping logs for ${fmt(row.logDays)} days. Last update: ${row.updatedTime||'never'}`;const f=document.getElementById('guardian-retention-form');if(f){const days=f.querySelector('[name="logDays"]'),keep=f.querySelector('[name="keepCases"]');if(days)days.value=row.logDays||90;if(keep)keep.checked=row.keepCases!==false;}}
        function renderReplay(rows){const box=document.getElementById('guardian-replay');if(!box)return;if(!rows||!rows.length){box.innerHTML=none('No other changes in the last 24 hours.');return;}box.innerHTML=rows.slice(0,12).map(r=>item(`${esc(String(r.action||'').toLowerCase())} ${esc(r.target)}`,esc(clock(r.time)),`${esc(r.player)} · ${esc(r.world)} ${r.x}, ${r.y}, ${r.z}`)).join('');}
        function renderContainerRestore(rows){const box=document.getElementById('guardian-container-restore');if(!box)return;if(!rows||!rows.length){box.innerHTML=none('No taken items found at this container.');return;}box.innerHTML=rows.slice(0,12).map(r=>item(esc(r.item),fmt(r.amount))).join('');}
        async function loadSelectionTools(){if(!selectedEvent)return;const q=new URLSearchParams();q.set('hours','24');q.set('limit','24');q.set('player',selectedEvent.player||'');q.set('world',selectedEvent.world||'');const replay=await apiJson('/api/guardian/replay',q);renderReplay(replay);const c=new URLSearchParams(q);c.set('x',selectedEvent.x||'');c.set('y',selectedEvent.y||'');c.set('z',selectedEvent.z||'');c.set('radius','0');const plan=await apiJson('/api/guardian/container-restore-plan',c);renderContainerRestore(plan);}
        function setText(id,val){const el=document.getElementById(id);if(el)el.textContent=fmt(val);}
        function rowClickAttrs(type,row){return `data-event-type="${esc(type)}" data-event-id="${row.id}" data-player="${esc(row.player)}" data-world="${esc(row.world)}" data-x="${row.x}" data-y="${row.y}" data-z="${row.z}" data-target="${esc(row.target||row.block||row.item||'')}" data-action="${esc(row.action||'')}" data-time="${esc(row.time||'')}" data-amount="${esc(row.amount||'')}"`;}
        function rowHtml(type,r,target){const a=actLabel(type,r.action);return `<div ${rowClickAttrs(type,r)} role="button" tabindex="0" class="guardian-row g-trow${selectedEvent&&selectedEvent.id==r.id&&selectedEvent.type===type?' is-selected':''}"><span class="g-t-time" title="${esc(r.time)}">${esc(clock(r.time))}</span><span class="g-t-player">${esc(r.player)}</span><span class="g-t-act"><span class="g-act ${a[1]}">${a[0]}</span></span><span class="g-t-target">${target}</span><span class="g-t-loc">${loc(r)}</span><span class="g-t-src">${esc(r.source)}</span></div>`;}
        function renderTimeline(rows){const body=document.getElementById('guardian-timeline-table');if(!rows.length){body.innerHTML='<div class="g-empty">No changes found. Try a longer time range or fewer filters.</div>';return;}body.innerHTML=rows.map(r=>rowHtml(r.type==='block'?'block':'container',r,esc(r.target)+(r.amount?` ×${fmt(r.amount)}`:''))).join('');}
        function renderBlocks(rows){const body=document.getElementById('guardian-block-table');if(!rows.length){body.innerHTML='<div class="g-empty">No block changes found. Try a longer time range or fewer filters.</div>';return;}body.innerHTML=rows.map(r=>{r.target=r.block;return rowHtml('block',r,esc(r.block));}).join('');}
        function renderContainers(rows){const body=document.getElementById('guardian-container-table');if(!rows.length){body.innerHTML='<div class="g-empty">No container changes found. Try a longer time range or fewer filters.</div>';return;}body.innerHTML=rows.map(r=>{r.target=r.item;return rowHtml('container',r,`${fmt(r.amount)}× ${esc(r.item)}`);}).join('');}
        function renderStatus(data){const chip=document.getElementById('guardian-db-chip');if(chip){const ok=!!(data&&data.available);chip.textContent=ok?'Recording':'Database offline';chip.className='g-chip '+(ok?'ok':'alert');}const box=document.getElementById('guardian-status');if(!box)return;if(!data){box.innerHTML=none('Guardian status unavailable.');return;}box.innerHTML=`<div class="g-kv"><span>Database</span><span class="g-chip ${data.available?'ok':'alert'}">${data.available?'Online':'Offline'}</span></div><div class="g-kv"><span>Block rows</span><span class="g-num" style="font-size:13px">${fmt(data.blockRows)}</span></div><div class="g-kv"><span>Container rows</span><span class="g-num" style="font-size:13px">${fmt(data.containerRows)}</span></div><div class="g-kv"><span>Needs CoreProtect</span><span>No</span></div>`;}
        function renderCases(rows){const box=document.getElementById('guardian-cases');const actions=document.getElementById('guardian-case-actions');const bundle=document.getElementById('guardian-case-bundle');if(actions)actions.classList.toggle('hidden',!selectedCaseId);if(bundle){bundle.href=selectedCaseId?'/api/guardian/cases/bundle?caseId='+encodeURIComponent(selectedCaseId):'#';bundle.style.opacity=selectedCaseId?'1':'.38';}if(!box)return;if(!rows.length){box.innerHTML=none('No cases yet.');return;}box.innerHTML=rows.map(c=>`<button type="button" data-case-id="${c.id}" class="guardian-case g-item${selectedCaseId==c.id?' is-selected':''}"><div class="g-line"><span class="g-title">${esc(c.title)}</span><span class="g-chip">${esc(c.status)}</span></div><span class="g-sub">${esc(c.player||'No player')} ${esc(c.world||'')}</span></button>`).join('');}
        function renderFilters(rows){const box=document.getElementById('guardian-saved-filters');if(!box)return;if(!rows.length){box.innerHTML='<span style="font-size:13px;color:var(--onv)">None yet</span>';return;}box.innerHTML=rows.map(f=>`<span class="g-fchip"><button type="button" data-filter-query="${esc(f.query)}" class="guardian-filter" title="Run this search">${esc(f.name)}</button><button type="button" data-filter-id="${f.id}" class="guardian-filter-delete g-x" aria-label="Delete saved search" title="Delete saved search"><span class="material-symbols-rounded" style="font-size:16px">close</span></button></span>`).join('');}
        function noteTone(severity){return severity==='ALERT'?'alert':severity==='TRUSTED'?'ok':severity==='INFO'?'info':'warn';}
        function renderPlayerNotes(rows){const box=document.getElementById('guardian-player-notes');if(!box)return;if(!rows||!rows.length){box.innerHTML=none('No watched players yet.');return;}box.innerHTML=rows.map(n=>`<button type="button" data-note-player="${esc(n.player)}" data-note-severity="${esc(n.severity)}" data-note-notes="${esc(n.notes||'')}" class="guardian-note g-item"><div class="g-line"><span class="g-title">${esc(n.player)}</span><span class="g-chip ${noteTone(n.severity)}">${esc(n.severity)}</span></div><span class="g-sub">${esc(n.notes||'No notes')}</span></button>`).join('');}
        document.addEventListener('keydown',e=>{if((e.key==='Enter'||e.key===' ')&&e.target.classList&&e.target.classList.contains('guardian-row')){e.preventDefault();e.target.click();}});
        function selectEvent(el){selectedEvent={type:el.dataset.eventType,id:el.dataset.eventId,player:el.dataset.player,world:el.dataset.world,x:el.dataset.x,y:el.dataset.y,z:el.dataset.z,target:el.dataset.target,action:el.dataset.action,time:el.dataset.time,amount:el.dataset.amount};document.querySelectorAll('.guardian-row').forEach(r=>r.classList.remove('is-selected'));el.classList.add('is-selected');renderSelection();}
        function verb(ev){const a=String(ev.action||'').toUpperCase();if(ev.type==='container')return a==='ADD'?'put':'took';return a==='PLACE'?'placed':'broke';}
        function renderSelection(){const box=document.getElementById('guardian-selection');const more=document.getElementById('guardian-inspect-more');const btns=['guardian-copy-tp','guardian-fill-action','guardian-attach-evidence','guardian-flag-player'].map(id=>document.getElementById(id)).filter(Boolean);if(!box)return;if(!selectedEvent){box.innerHTML='<div class="g-pick"><span class="material-symbols-rounded" style="font-size:32px">touch_app</span><span>Click a change in the results to see who did it, where, and what you can do about it.</span></div>';if(more)more.classList.add('hidden');btns.forEach(b=>b.disabled=true);return;}const ev=selectedEvent;const v=verb(ev);const what=ev.type==='container'?`${ev.amount?fmt(ev.amount)+'× ':''}<b>${esc(ev.target)}</b> ${v==='put'?'into':'from'} a container`:`<b>${esc(ev.target)}</b>`;box.innerHTML=`<div class="g-list"><div class="g-sentence"><b>${esc(ev.player)}</b> ${v} ${what}</div><div class="g-kv"><span>When</span><span>${esc(ev.time)}</span></div><div class="g-kv"><span>Where</span><span class="g-num" style="font-size:13px">${esc(ev.world)} ${ev.x}, ${ev.y}, ${ev.z}</span></div><div style="font-size:12px;color:var(--onv);padding:2px 4px">Evidence id: ${esc(ev.type)} #${esc(ev.id)}</div></div>`;if(more)more.classList.remove('hidden');const rw=document.getElementById('guardian-restore-wrap');if(rw)rw.classList.toggle('hidden',ev.type!=='container');btns.forEach(b=>b.disabled=false);const tr=document.getElementById('guardian-tool-result');if(tr){tr.classList.add('hidden');tr.innerHTML='';}fillCaseFromSelection();loadSelectionTools();}
        function fillCaseFromSelection(){if(!selectedEvent)return;for(const [id,val] of [['case-player',selectedEvent.player],['case-world',selectedEvent.world],['case-x',selectedEvent.x],['case-y',selectedEvent.y],['case-z',selectedEvent.z],['action-player',selectedEvent.player],['action-world',selectedEvent.world],['action-x',selectedEvent.x],['action-y',selectedEvent.y],['action-z',selectedEvent.z],['note-player',selectedEvent.player]]){const el=document.getElementById(id);if(el)el.value=val||'';}}
        function seg(i,on){return on?'20px':(i===0?'20px 6px 6px 20px':i===2?'6px 20px 20px 6px':'6px');}
        function setTab(tab){activeGuardianTab=tab;document.getElementById('guardian-timeline-view').style.display=tab==='timeline'?'':'none';document.getElementById('guardian-block-view').style.display=tab==='blocks'?'':'none';document.getElementById('guardian-container-view').style.display=tab==='containers'?'':'none';document.querySelectorAll('.guardian-tab').forEach(btn=>{const on=btn.dataset.guardianTab===tab,i=+btn.dataset.i;btn.style.borderRadius=seg(i,on);btn.style.background=on?'var(--p)':'var(--sch)';btn.style.color=on?'var(--op)':'var(--onv)';});updatePager();const line=document.getElementById('guardian-status-line');if(line)line.textContent=statusLine(activeRows().length);}
        function wsRadius(i,n,on){return on||n===1?'20px':(i===0?'20px 6px 6px 20px':i===n-1?'6px 20px 20px 6px':'6px');}
        function setWorkspace(tab,animate){const tabs=[].slice.call(document.querySelectorAll('[data-guardian-workspace-tab]'));if(!tabs.some(b=>b.dataset.guardianWorkspaceTab===tab))tab='lookup';document.querySelectorAll('[data-guardian-workspace]').forEach(panel=>panel.classList.toggle('hidden',panel.dataset.guardianWorkspace!==tab));tabs.forEach((btn,i)=>{const on=btn.dataset.guardianWorkspaceTab===tab;btn.classList.toggle('on',on);btn.setAttribute('aria-selected',String(on));btn.style.borderRadius=wsRadius(i,tabs.length,on);if(on&&animate!==false){const bar=btn.parentElement;if(bar&&bar.scrollWidth>bar.clientWidth)bar.scrollTo({left:btn.offsetLeft-(bar.clientWidth-btn.offsetWidth)/2,behavior:m3.reduced()?'auto':'smooth'});}});try{history.replaceState(history.state,'',location.pathname+location.search+(tab==='lookup'?'':'#'+tab));}catch(_){}if(animate===false)return;const panel=document.querySelector(`[data-guardian-workspace="${tab}"]`);if(panel&&!m3.reduced()){const kids=panel.querySelectorAll(':scope>.g-lead,:scope>.guardian-card,:scope>.g-grid>*,:scope>.g-split>*');[].slice.call(kids,0,6).forEach((c,i)=>c.animate([{opacity:0,transform:'translateY(14px)'},{opacity:1,transform:'none'}],{duration:420,delay:i*30,easing:m3.EXP,fill:'backwards'}));}}
        function updateExports(p){const b=document.getElementById('guardian-export-blocks');const c=document.getElementById('guardian-export-containers');if(b)b.href=m3.url('/api/guardian/export/blocks?'+p);if(c)c.href=m3.url('/api/guardian/export/containers?'+p);}
        async function loadWorlds(){const select=document.getElementById('guardian-world');if(!select)return;select.innerHTML='<option value="">All worlds</option>';const worlds=asArray(await apiJson('/api/guardian/worlds'));worlds.forEach(w=>select.insertAdjacentHTML('beforeend',`<option value="${esc(w)}">${esc(w)}</option>`));}
        let coreProtectLoadSeq=0;
        async function loadCoreProtect(){const el=document.getElementById('coreprotect-status');if(!el)return;const importForm=document.getElementById('coreprotect-import');const setDisabled=disabled=>{if(!importForm)return;importForm.dataset.available=disabled?'false':'true';importForm.setAttribute('aria-disabled',String(disabled));importForm.querySelectorAll('input,select,button,textarea').forEach(control=>{control.disabled=disabled;});};const seq=++coreProtectLoadSeq;el.textContent='Checking';el.className='g-chip';setDisabled(true);const data=await apiJson('/api/guardian/coreprotect/status');if(seq!==coreProtectLoadSeq)return;const available=Boolean(data&&data.available);el.textContent=available?'Ready':'Unavailable';el.className='g-chip '+(available?'ok':'');if(importForm)importForm.title=available?'':(data&&data.message||'CoreProtect is unavailable on this server.');setDisabled(!available);}
        form.addEventListener('submit',e=>{e.preventDefault();e.stopPropagation();loadGuardian();},guardianEventOptions);
        document.addEventListener('click',e=>{const workspace=e.target.closest('[data-guardian-workspace-tab]');if(workspace){setWorkspace(workspace.dataset.guardianWorkspaceTab);return;}const go=e.target.closest('[data-guardian-goto]');if(go){e.preventDefault();setWorkspace(go.dataset.guardianGoto);}const preset=e.target.closest('[data-guardian-preset]');if(preset){applyPreset(preset.dataset.guardianPreset);return;}const apply=e.target.closest('[data-guardian-apply]');if(apply){const q=new URLSearchParams(apply.dataset.guardianApply);for(const el of form.elements){if(el.name&&el.name!=='hours')el.value=q.get(el.name)||(el.name==='radius'?'5':'');}const w=form.elements.world;if(w)w.dispatchEvent(new Event('change'));loadGuardian();window.scrollTo({top:0,behavior:m3.reduced()?'auto':'smooth'});return;}const pager=e.target.closest('[data-guardian-page]');if(!pager)return;const total=activeTotalPages();guardianPage[activeGuardianTab]=Math.min(Math.max((guardianPage[activeGuardianTab]||1)+Number(pager.dataset.guardianPage||0),1),total);renderPagedGuardian();},guardianEventOptions);
        document.addEventListener('click',async e=>{const row=e.target.closest('.guardian-row');if(row){selectEvent(row);if(window.matchMedia('(max-width:1180px)').matches){const ins=document.getElementById('guardian-inspector');if(ins)ins.scrollIntoView({behavior:m3.reduced()?'auto':'smooth',block:'start'});}}const tab=e.target.closest('.guardian-tab');if(tab)setTab(tab.dataset.guardianTab);const f=e.target.closest('.guardian-filter');if(f){const q=new URLSearchParams(f.dataset.filterQuery||'');for(const el of form.elements){if(el.name)el.value=q.get(el.name)||'';}loadGuardian();}const noteRow=e.target.closest('.guardian-note');if(noteRow){const p=document.getElementById('note-player'),s=document.getElementById('note-severity'),n=document.getElementById('note-notes');if(p)p.value=noteRow.dataset.notePlayer||'';if(s){s.value=noteRow.dataset.noteSeverity||'WATCH';s.dispatchEvent(new Event('change'));}if(n)n.value=noteRow.dataset.noteNotes||'';}const del=e.target.closest('.guardian-filter-delete');if(del){const body=new URLSearchParams();body.set('id',del.dataset.filterId);await fetch('/api/guardian/saved-filters/delete',{method:'POST',headers:{'Content-Type':'application/x-www-form-urlencoded'},body});loadGuardian();}const c=e.target.closest('.guardian-case');if(c){selectedCaseId=c.dataset.caseId;loadGuardian();}const status=e.target.closest('[data-case-status]');if(status){if(!selectedCaseId){showToast('Select a case first');return;}const body=new URLSearchParams();body.set('caseId',selectedCaseId);body.set('status',status.dataset.caseStatus);const res=await fetch('/api/guardian/cases/update',{method:'POST',headers:{'Content-Type':'application/x-www-form-urlencoded'},body});const out=await res.json().catch(()=>({success:false,error:'Update failed'}));showToast(out.success?'Case updated':(out.error||'Update failed'));loadGuardian();} },guardianEventOptions);
        document.addEventListener('click',async e=>{const tool=e.target.closest('[data-guardian-tool]');if(!tool)return;const box=document.getElementById('guardian-tool-result');if(!selectedEvent){showToast('Select a change first');return;}const ev=selectedEvent;const name=tool.dataset.guardianTool;const q=new URLSearchParams();q.set('hours',params().get('hours')||'24');q.set('limit','8');q.set('world',ev.world||'');if(name==='lookup'){q.set('player',ev.player||'');}else{q.set('x',ev.x||'');q.set('y',ev.y||'');q.set('z',ev.z||'');if(name==='near')q.set('radius','5');}const path=name==='near'?'/api/guardian/near':name==='lookup'?'/api/guardian/lookup':'/api/guardian/'+name;if(box){box.classList.remove('hidden');box.textContent='Checking…';}const out=await apiJson(path,q);if(!box)return;if(!out){box.innerHTML=none('Guardian could not answer that right now.');return;}if(name.startsWith('has-')){const yes=!!(out.found||out.matches);const text=name==='has-placed'?(yes?'Yes, a block was placed at this exact spot.':'No block was placed at this exact spot.'):(yes?'Yes, a block was broken at this exact spot.':'No block was broken at this exact spot.');box.innerHTML=`<div class="g-line"><span>${text}</span><span class="g-chip ${yes?'warn':'ok'}">${yes?'Yes':'No'}</span></div><div style="font-size:12px;margin-top:4px">Within the last ${esc(q.get('hours'))} hours.</div>`;return;}const blocks=asArray(out.blocks),containers=asArray(out.containers);const count=out.count||{blocks:blocks.length,containers:containers.length};const rows=blocks.map(r=>Object.assign({},r,{type:'block',target:r.block})).concat(containers.map(r=>Object.assign({},r,{type:'container',target:r.item}))).slice(0,6);box.innerHTML=`<div class="g-list"><div class="g-line" style="padding:2px 2px 6px"><span><b>${fmt(count.blocks)}</b> block and <b>${fmt(count.containers)}</b> container changes</span><button type="button" class="g-btn g-tonal" style="height:32px;padding:0 12px;font-size:12px;flex:none" data-guardian-apply="${esc(q.toString())}">Show all</button></div>${rows.map(r=>item(`${esc(r.player)} ${esc(actLabel(r.type,r.action)[0].toLowerCase())} ${esc(r.target)}`,esc(clock(r.time)),`${esc(r.world)} ${r.x}, ${r.y}, ${r.z}`)).join('')}</div>`;},guardianEventOptions);
        document.addEventListener('click',async e=>{const score=e.target.closest('[data-score-player]');if(score){form.elements.player.value=score.dataset.scorePlayer||'';setWorkspace('lookup');loadGuardian();}const incident=e.target.closest('[data-incident-player]');if(incident){form.elements.player.value=incident.dataset.incidentPlayer||'';form.elements.world.value=incident.dataset.incidentWorld||'';form.elements.world.dispatchEvent(new Event('change'));setWorkspace('lookup');loadGuardian();}const regionDel=e.target.closest('[data-region-delete]');if(regionDel){if(!await m3.ask({icon:'delete',title:'Delete this region?',body:'Guardian stops flagging activity inside it.',cta:'Delete',danger:true}))return;const out=await postForm('/api/guardian/protected-regions/delete',{id:regionDel.dataset.regionDelete});showToast(out.success?'Region deleted':(out.error||'Delete failed'));loadGuardian();}const ruleDel=e.target.closest('[data-rule-delete]');if(ruleDel){if(!await m3.ask({icon:'delete',title:'Delete this alert rule?',body:'Existing cases stay; the rule stops matching new activity.',cta:'Delete',danger:true}))return;const out=await postForm('/api/guardian/alert-rules/delete',{id:ruleDel.dataset.ruleDelete});showToast(out.success?'Rule deleted':(out.error||'Delete failed'));loadGuardian();}},guardianEventOptions);
        const filterForm=document.getElementById('guardian-filter-save');
        if(filterForm){filterForm.addEventListener('submit',async e=>{e.preventDefault();e.stopPropagation();const data=new FormData(filterForm);data.set('query',params().toString());const res=await fetch('/api/guardian/saved-filters',{method:'POST',headers:{'Content-Type':'application/x-www-form-urlencoded'},body:new URLSearchParams(data)});const out=await res.json().catch(()=>({success:false,error:'Save failed'}));showToast(out.success?'Search saved':(out.error||'Save failed'));loadGuardian();});}
        const caseForm=document.getElementById('guardian-case-form');
        if(caseForm){caseForm.addEventListener('submit',async e=>{e.preventDefault();e.stopPropagation();const res=await fetch('/api/guardian/cases',{method:'POST',headers:{'Content-Type':'application/x-www-form-urlencoded'},body:new URLSearchParams(new FormData(caseForm))});const out=await res.json().catch(()=>({success:false,error:'Case failed'}));if(out.case)selectedCaseId=out.case.id;showToast(out.success?'Case created':(out.error||'Case failed'));loadGuardian();});}
        const noteForm=document.getElementById('guardian-note-form');
        if(noteForm){noteForm.addEventListener('submit',async e=>{e.preventDefault();e.stopPropagation();const res=await fetch('/api/guardian/player-notes',{method:'POST',headers:{'Content-Type':'application/x-www-form-urlencoded'},body:new URLSearchParams(new FormData(noteForm))});const out=await res.json().catch(()=>({success:false,error:'Note failed'}));showToast(out.success?'Player note saved':(out.error||'Note failed'));if(out.notes)renderPlayerNotes(out.notes);});}
        const noteDelete=document.getElementById('guardian-note-delete');
        if(noteDelete){noteDelete.addEventListener('click',async()=>{const player=document.getElementById('note-player')?.value||'';if(!player){showToast('Choose a player first');return;}if(!await m3.ask({icon:'delete',title:'Delete the note for '+player+'?',body:'The player is removed from the watchlist.',cta:'Delete',danger:true}))return;const body=new URLSearchParams();body.set('player',player);const res=await fetch('/api/guardian/player-notes/delete',{method:'POST',headers:{'Content-Type':'application/x-www-form-urlencoded'},body});const out=await res.json().catch(()=>({success:false,error:'Delete failed'}));showToast(out.success?'Player note deleted':(out.error||'Delete failed'));if(out.notes)renderPlayerNotes(out.notes);});}
        const regionForm=document.getElementById('guardian-region-form');
        if(regionForm){regionForm.addEventListener('submit',async e=>{e.preventDefault();e.stopPropagation();const out=await postForm('/api/guardian/protected-regions',new FormData(regionForm));showToast(out.success?'Region saved':(out.error||'Region failed'));if(out.regions)renderRegions(out.regions);loadGuardian();});}
        const alertRuleForm=document.getElementById('guardian-alert-rule-form');
        if(alertRuleForm){alertRuleForm.addEventListener('submit',async e=>{e.preventDefault();e.stopPropagation();const out=await postForm('/api/guardian/alert-rules',new FormData(alertRuleForm));showToast(out.success?'Rule saved':(out.error||'Rule failed'));if(out.rules)renderAlertRules(out.rules);loadGuardian();});}
        const alertEvaluate=document.getElementById('guardian-alert-evaluate');
        if(alertEvaluate){alertEvaluate.addEventListener('click',async()=>{const out=await postForm('/api/guardian/alert-rules/evaluate',{autoCase:'on'});showToast(out.success?`Evaluated ${fmt((out.hits||[]).length)} hits`:(out.error||'Evaluate failed'));if(out.hits)renderAlertHits(out.hits);loadGuardian();});}
        const retentionForm=document.getElementById('guardian-retention-form');
        if(retentionForm){retentionForm.addEventListener('submit',async e=>{e.preventDefault();e.stopPropagation();const out=await postForm('/api/guardian/retention',new FormData(retentionForm));showToast(out.success?'Retention saved':(out.error||'Retention failed'));if(out.policy)renderRetention(out.policy);});}
        const retentionApply=document.getElementById('guardian-retention-apply');
        if(retentionApply){retentionApply.addEventListener('click',async()=>{if(!await m3.ask({icon:'auto_delete',title:'Apply the retention policy now?',body:'Guardian logs older than the policy are purged. Cases and evidence follow your keep setting.',cta:'Apply',danger:true}))return;const out=await postForm('/api/guardian/retention/apply',{});showToast(out.message||out.error||'Retention finished');if(out.success)loadGuardian();});}
        const actionForm=document.getElementById('guardian-action-form');
        function renderActionDiff(box,diff){if(!box||!diff)return;box.classList.remove('hidden');box.innerHTML=`<div class="g-list"><div class="g-kv"><span>Matched rows</span><span class="g-num" style="font-size:13px">${fmt(diff.blockRows)} blocks / ${fmt(diff.containerRows)} containers</span></div><div class="g-kv"><span>Block diff</span><span class="g-num" style="font-size:13px">${fmt(diff.blockBreaks)} breaks / ${fmt(diff.blockPlaces)} places</span></div><div class="g-kv"><span>Container diff</span><span class="g-num" style="font-size:13px">${fmt(diff.containerRemovedItems)} removed / ${fmt(diff.containerAddedItems)} added</span></div>${(diff.topTargets||[]).length?`<div style="padding:4px;color:var(--onv)">Top: ${(diff.topTargets||[]).slice(0,4).map(t=>esc(t.item)+' ×'+fmt(t.amount)).join(', ')}</div>`:''}</div>`;}
        if(actionForm){const run=document.getElementById('guardian-action-run');const pv=actionForm.querySelector('[name="preview"]');const syncRun=()=>{if(!run||!pv)return;run.lastElementChild.textContent=pv.checked?'Preview changes':'Apply to the world';run.firstElementChild.textContent=pv.checked?'visibility':'play_arrow';run.classList.toggle('g-danger',!pv.checked);run.classList.toggle('g-primary',pv.checked);};if(pv)pv.addEventListener('change',syncRun);syncRun();}
        if(actionForm){actionForm.addEventListener('submit',async e=>{e.preventDefault();e.stopPropagation();const data=new FormData(actionForm);const mode=data.get('mode')||'rollback';const box=document.getElementById('guardian-action-result');const diff=await apiJson('/api/guardian/preview-diff',new URLSearchParams(data));renderActionDiff(box,diff);const preview=data.get('preview')==='on'||data.get('preview')==='true';if(!preview){const total=(diff?diff.blockRows+diff.containerRows:0);if(!await m3.ask({icon:mode==='restore'?'settings_backup_restore':'history',title:(mode==='restore'?'Restore':'Roll back')+' '+fmt(total)+' rows?',body:'Guardian applies the matched changes to the live world. Preview first if you are unsure.',cta:mode==='restore'?'Restore':'Roll back',danger:true}))return;}const res=await fetch('/api/guardian/'+mode,{method:'POST',headers:{'Content-Type':'application/x-www-form-urlencoded'},body:new URLSearchParams(data)});const out=await res.json().catch(()=>({success:false,error:'Action failed'}));if(box){box.classList.remove('hidden');box.insertAdjacentHTML('beforeend',`<div style="margin-top:8px;padding-top:8px;border-top:1px solid var(--olv)">${esc(out.message||out.error||'Action finished')}</div>`);}showToast(out.message||out.error||'Guardian action finished');if(out.success&&!out.preview)loadGuardian();});}
        const purgeForm=document.getElementById('guardian-purge-form');
        if(purgeForm){purgeForm.addEventListener('submit',async e=>{e.preventDefault();e.stopPropagation();if(!await m3.ask({icon:'delete_sweep',title:'Purge matching Guardian logs?',body:'Matching block and container history is deleted permanently. This cannot be undone.',cta:'Purge',danger:true}))return;const res=await fetch('/api/guardian/purge',{method:'POST',headers:{'Content-Type':'application/x-www-form-urlencoded'},body:new URLSearchParams(new FormData(purgeForm))});const out=await res.json().catch(()=>({success:false,error:'Purge failed'}));showToast(out.message||out.error||'Purge finished');if(out.success)loadGuardian();});}
        const cpForm=document.getElementById('coreprotect-import');
        if(cpForm){cpForm.addEventListener('submit',async e=>{e.preventDefault();e.stopPropagation();if(cpForm.dataset.available!=='true'){showToast(cpForm.title||'CoreProtect is unavailable on this server.');return;}const res=await fetch('/api/guardian/coreprotect/import',{method:'POST',headers:{'Content-Type':'application/x-www-form-urlencoded'},body:new URLSearchParams(new FormData(cpForm))});const out=await res.json().catch(()=>({success:false,error:'Import failed'}));showToast(out.message||out.error||'Import finished');loadGuardian();});}
        const copyTp=document.getElementById('guardian-copy-tp');
        if(copyTp){copyTp.addEventListener('click',()=>{if(!selectedEvent)return;const cmd=`/tp ${selectedEvent.x} ${selectedEvent.y} ${selectedEvent.z}`;navigator.clipboard?.writeText(cmd);showToast('Teleport command copied');});}
        const fillAction=document.getElementById('guardian-fill-action');
        if(fillAction){fillAction.addEventListener('click',()=>{fillCaseFromSelection();if(document.querySelector('[data-guardian-workspace="rollback"]')){setWorkspace('rollback');showToast('Player and position copied into Rollback');}});}
        const flagPlayer=document.getElementById('guardian-flag-player');
        if(flagPlayer){flagPlayer.addEventListener('click',()=>{fillCaseFromSelection();const notes=document.getElementById('note-notes');if(notes&&!notes.value&&selectedEvent){notes.value=`${selectedEvent.target} at ${selectedEvent.world} ${selectedEvent.x}, ${selectedEvent.y}, ${selectedEvent.z}`;}setWorkspace('cases');notes?.focus();});}
        const attachEvidence=document.getElementById('guardian-attach-evidence');
        if(attachEvidence){attachEvidence.addEventListener('click',async()=>{if(!selectedEvent){showToast('Select an event first');return;}if(!selectedCaseId){showToast('Select or create a case first');return;}const body=new URLSearchParams();body.set('caseId',selectedCaseId);body.set('eventType',selectedEvent.type);body.set('eventId',selectedEvent.id);body.set('label',`${selectedEvent.player} ${selectedEvent.target} at ${selectedEvent.world} ${selectedEvent.x},${selectedEvent.y},${selectedEvent.z}`);const res=await fetch('/api/guardian/cases/evidence',{method:'POST',headers:{'Content-Type':'application/x-www-form-urlencoded'},body});const out=await res.json().catch(()=>({success:false,error:'Evidence failed'}));showToast(out.success?'Evidence attached':(out.error||'Evidence failed'));});}
        setWorkspace((location.hash||'').replace('#','')||'lookup',false);renderSelection();loadWorlds().then(loadGuardian);loadCoreProtect();
        })();
        </script>
        """;
    }

    private static String escape(String value) {
        return value == null ? "" : value.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;")
                .replace("\"", "&quot;").replace("'", "&#39;");
    }
}
