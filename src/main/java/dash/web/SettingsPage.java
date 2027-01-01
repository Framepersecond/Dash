package dash.web;

import org.bukkit.Bukkit;
import org.bukkit.OfflinePlayer;
import dash.Dash;
import dash.FeatureFlags;
import dash.data.BackupManager;
import dash.data.DatapackManager;
import dash.web.adp.AdpUi;

import java.io.*;
import java.lang.reflect.Method;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.Base64;
import java.util.List;
import java.util.Locale;

/** Settings screen of the "Dash M3 Expressive v2" design (masonry of setting sections). */
public class SettingsPage {

    private static List<String> whitelisted() {
        List<String> names = new ArrayList<>();
        for (dash.pumpkin.Pumpkin.Named op : dash.ServerActions.whitelisted()) {
            if (op.name() != null) names.add(op.name());
        }
        names.sort(String.CASE_INSENSITIVE_ORDER);
        return names;
    }

    private static File serverRoot() {
        return dash.Compat.serverRoot();
    }

    public static String render(String sessionUser, boolean isMainAdmin, String message) {
        return render(sessionUser, isMainAdmin, message, null);
    }

    /** {@code gameruleWorld}: the world chosen in the gamerule card (query parameter {@code gr_world}), null for the default. */
    public static String render(String sessionUser, boolean isMainAdmin, String message, String gameruleWorld) {
        ServerSettingsPage.ServerType serverType = ServerSettingsPage.detectServerType();
        boolean supportsPaperExtras = ServerSettingsPage.supportsPaperExtras(serverType);
        boolean supportsSparkUi = ServerSettingsPage.supportsSparkUi(serverType);
        boolean canDistanceViewWrite = canSettingWrite("dash.web.settings.distance.view");
        boolean canDistanceSimulationWrite = supportsPaperExtras && canSettingWrite("dash.web.settings.distance.simulation");
        boolean canMotdWrite = canSettingWrite("dash.web.settings.motd.write");
        boolean canIconWrite = canSettingWrite("dash.web.settings.icon.write");
        boolean canWhitelistManage = HtmlTemplate.can("dash.web.whitelist.manage");
        boolean canBackupsRead = HtmlTemplate.can("dash.web.backups.read");
        boolean canBackupsCreate = HtmlTemplate.can("dash.web.backups.create");
        boolean canBackupsDelete = HtmlTemplate.can("dash.web.backups.delete");
        boolean canBackupsSchedule = HtmlTemplate.can("dash.web.backups.schedule");
        boolean canDatapacksWrite = HtmlTemplate.can("dash.web.datapacks.write");
        boolean canToolsSpark = HtmlTemplate.can("dash.web.tools.spark");
        boolean canSettingsWrite = HtmlTemplate.can("dash.web.settings.write");
        boolean canFiles = HtmlTemplate.can("dash.web.files.read");

        StringBuilder html = new StringBuilder(30_000);
        int[] cut = new int[8];

        // Gamerules (every rule the server reports) and the custom switches module
        html.append(GameRulesSection.render(dash.gamerules.PlatformGameRules.get(), gameruleWorld, HtmlTemplate::can));
        html.append(dash.switches.CustomSwitchesModule.settingsCard(sessionUser, HtmlTemplate::can));

        cut[1] = html.length();
        // View distance
        int viewDistance = dash.ServerActions.viewDistance();
        int simDistance = dash.pumpkin.Pumpkin.active() ? dash.pumpkin.Pumpkin.simulationDistance() : getSimulationDistanceSafe();
        boolean simSupported = supportsPaperExtras && simDistance >= 0;
        html.append("<section style=\"break-inside:avoid;margin-bottom:16px;background:var(--scl);border-radius:32px;padding:20px;display:flex;flex-direction:column;gap:16px\">")
                .append(head("visibility", "View distance", null))
                .append(slider("vd", "Render distance", viewDistance, canDistanceViewWrite, null))
                .append(slider("sd", "Simulation distance", simSupported ? simDistance : 2, canDistanceSimulationWrite && simSupported,
                        simSupported ? null : "Needs Paper or Purpur; plain Spigot/Bukkit has no separate simulation distance."))
                .append("<div style=\"font-size:12px;color:var(--onv)\">Saved to " + (dash.pumpkin.Pumpkin.active() ? "pumpkin.toml" : "server.properties") + " · applies after a restart</div></section>");

        // MOTD & server icon
        String currentMotd = dash.pumpkin.Pumpkin.active() ? dash.pumpkin.Pumpkin.motd() : ServerSettingsPage.readServerPropertySafe("motd", "");
        String iconPreview = "";
        File iconFile = new File(serverRoot(), "server-icon.png");
        if (iconFile.exists()) {
            try {
                iconPreview = "data:image/png;base64," + Base64.getEncoder().encodeToString(Files.readAllBytes(iconFile.toPath()));
            } catch (Exception ignored) {
            }
        }
        html.append("<section style=\"break-inside:avoid;margin-bottom:16px;background:var(--scl);border-radius:32px;padding:20px;display:flex;flex-direction:column;gap:14px\">")
                .append(head("chat", "MOTD &amp; server icon", null))
                .append("<div style=\"display:flex;gap:12px;align-items:center;background:#1d1d1d;border-radius:16px;padding:10px 12px\">")
                .append(iconPreview.isEmpty()
                        ? "<div style=\"width:56px;height:56px;border-radius:12px;background:var(--sch);display:grid;place-items:center;color:var(--onv);flex:none;border:1px dashed var(--ol);box-sizing:border-box\"><span class=\"material-symbols-rounded\" style=\"font-size:22px\">add_photo_alternate</span></div>"
                        : "<img src=\"" + iconPreview + "\" alt=\"Server icon\" style=\"width:56px;height:56px;border-radius:12px;flex:none;image-rendering:pixelated\">")
                .append("<div style=\"min-width:0;font:13px/18px 'JetBrains Mono',monospace\"><div style=\"color:#fff\">Minecraft Server</div><div id=\"motd-preview\" style=\"color:#aaaaaa;white-space:pre;overflow:hidden;text-overflow:ellipsis\"></div></div></div>")
                .append("<textarea id=\"motd-input\" aria-label=\"MOTD\" rows=\"2\"").append(canMotdWrite ? "" : " readonly")
                .append(" spellcheck=\"false\" style=\"min-height:52px;border-radius:12px;border:1px solid var(--ol);background:transparent;padding:14px 16px;color:var(--on);font:14px/20px 'JetBrains Mono',monospace;outline:none;resize:vertical;box-sizing:border-box\" style-focus=\"border:2px solid var(--p);padding:13px 15px\">")
                .append(M3.esc(currentMotd)).append("</textarea>")
                .append("<div style=\"display:flex;gap:8px;justify-content:flex-end;flex-wrap:wrap\">");
        if (canIconWrite) {
            html.append("<label class=\"m3b\" style=\"height:40px;padding:0 16px;border:1px solid var(--ol);border-radius:20px;background:transparent;color:var(--p);font-weight:600;cursor:pointer;display:flex;align-items:center\"><input type=\"file\" id=\"icon-upload\" accept=\"image/png\" class=\"m3-sr-focus\">Upload icon</label>");
        }
        if (canMotdWrite) {
            html.append("<button type=\"button\" id=\"save-motd\" style=\"height:40px;padding:0 18px;border:0;border-radius:20px;background:var(--p);color:var(--op);font-weight:600;cursor:pointer\">Save</button>");
        }
        html.append("</div></section>");

        // Whitelist
        boolean whitelistEnabled = dash.ServerActions.whitelistOn();
        html.append("<section style=\"break-inside:avoid;margin-bottom:16px;background:var(--scl);border-radius:32px;padding:20px 8px 8px\">")
                .append("<div style=\"display:flex;align-items:center;gap:10px;padding:0 12px 8px\"><span class=\"material-symbols-rounded\" style=\"color:var(--p)\">verified_user</span><span style=\"font-size:16px;font-weight:600;flex:1\">Whitelist</span>");
        if (canWhitelistManage) {
            html.append(M3.actionForm("whitelist_toggle", "data-toast=\"Whitelist " + (whitelistEnabled ? "disabled" : "enabled") + "\"",
                    M3.switchButton(whitelistEnabled, "Toggle whitelist", "data-m3-nobusy", true)));
        } else {
            html.append(M3.switchButton(whitelistEnabled, "Whitelist", "disabled", false));
        }
        html.append("</div><div style=\"display:flex;flex-wrap:wrap;gap:8px;padding:4px 12px 12px\">");
        List<String> wl = whitelisted();
        for (String name : wl) {
            html.append("<span style=\"height:32px;padding:0 4px 0 12px;border-radius:8px;border:1px solid var(--olv);display:flex;align-items:center;gap:4px;font-size:13px;font-weight:500;box-sizing:border-box\">")
                    .append(M3.esc(name));
            if (canWhitelistManage) {
                html.append(M3.actionForm("whitelist_remove", "data-toast=\"" + M3.esc(name) + " removed from the whitelist\"",
                        "<button type=\"submit\" aria-label=\"Remove " + M3.esc(name) + "\" data-m3-nobusy style=\"width:24px;height:24px;border-radius:12px;border:0;background:transparent;color:var(--onv);display:grid;place-items:center;cursor:pointer\"><span class=\"material-symbols-rounded\" style=\"font-size:16px\">close</span></button>",
                        "player", name));
            } else {
                html.append("<span style=\"width:8px\"></span>");
            }
            html.append("</span>");
        }
        if (canWhitelistManage) {
            html.append("<form action=\"/action\" method=\"post\" data-toast=\"Player added to the whitelist\" style=\"margin:0;display:flex\">").append(M3.hidden("action", "whitelist_add"))
                    .append("<label style=\"height:32px;padding:0 4px 0 10px;border-radius:8px;border:1px dashed var(--ol);display:flex;align-items:center;gap:4px;box-sizing:border-box;color:var(--onv)\"><span class=\"material-symbols-rounded\" style=\"font-size:16px\">person_add</span>")
                    .append("<input name=\"player\" aria-label=\"Add player\" required maxlength=\"16\" autocomplete=\"off\" placeholder=\"Add player\" style=\"width:96px;border:0;background:none;outline:none;color:var(--on);font-size:13px;padding:0;height:auto;box-shadow:none\">")
                    .append("<button type=\"submit\" aria-label=\"Add to whitelist\" data-m3-nobusy style=\"width:24px;height:24px;border-radius:12px;border:0;background:transparent;color:var(--p);display:grid;place-items:center;cursor:pointer\"><span class=\"material-symbols-rounded\" style=\"font-size:18px\">add</span></button></label></form>");
        }
        if (wl.isEmpty() && !canWhitelistManage) {
            html.append("<span style=\"font-size:13px;color:var(--onv)\">No whitelisted players</span>");
        }
        html.append("</div></section>");

        cut[2] = html.length();
        // Backups
        BackupManager backupMgr = Dash.getBackupManager();
        List<BackupManager.BackupInfo> backups = backupMgr == null ? List.of() : backupMgr.listBackups();
        html.append("<section style=\"break-inside:avoid;margin-bottom:16px;background:var(--scl);border-radius:32px;padding:20px;display:flex;flex-direction:column;gap:12px\">")
                .append("<div style=\"display:flex;align-items:center;gap:10px\"><span class=\"material-symbols-rounded\" style=\"color:var(--p)\">backup</span><span style=\"font-size:16px;font-weight:600;flex:1\">Backups</span>");
        if (canBackupsCreate && backupMgr != null) {
            html.append("<button type=\"button\" data-m3-act=\"backup\" style=\"height:40px;padding:0 16px;border:0;border-radius:14px;background:var(--pc);color:var(--opc);font-weight:600;cursor:pointer;display:flex;align-items:center;gap:6px\" style-hover=\"border-radius:20px\"><span class=\"material-symbols-rounded\" style=\"font-size:18px\">add</span>Backup now</button>");
        }
        html.append("</div><div id=\"backup-progress\" hidden><div style=\"display:flex;flex-direction:column;gap:10px;padding:14px;border-radius:20px;background:var(--pc);color:var(--opc);animation:m3pop .45s cubic-bezier(.38,1.21,.22,1)\"><div style=\"display:flex;align-items:center;gap:10px;font-weight:600\"><m3-loader size=\"22\" color=\"currentColor\"></m3-loader>Creating verified backup…</div><m3-wave indeterminate=\"\" height=\"12\" stroke=\"4\" amp=\"2.5\" color=\"var(--p)\" track=\"var(--bg)\"></m3-wave></div></div>");
        int shown = Math.min(backups.size(), 6);
        for (int i = 0; i < shown; i++) {
            BackupManager.BackupInfo b = backups.get(i);
            html.append("<div style=\"display:flex;align-items:center;gap:12px;padding:12px 14px;border-radius:").append(M3.stackRadius(i, shown)).append(";background:var(--bg)\">")
                    .append("<span class=\"material-symbols-rounded\" style=\"color:var(--onv)\">folder_zip</span><div style=\"flex:1;min-width:0\"><div style=\"font:500 13px 'JetBrains Mono',monospace;white-space:nowrap;overflow:hidden;text-overflow:ellipsis\" title=\"")
                    .append(M3.esc(b.name())).append("\">").append(M3.esc(b.getFormattedDate())).append("</div><div style=\"font-size:12px;color:var(--onv)\">").append(M3.esc(b.getFormattedSize()))
                    .append(" · ").append(M3.esc(relative(b.timestamp()))).append("</div></div>")
                    .append("<span style=\"height:24px;padding:0 8px;border-radius:8px;background:var(--okc);color:var(--onokc);font-size:12px;font-weight:700;display:flex;align-items:center;gap:4px\"><span class=\"material-symbols-rounded\" style=\"font-size:14px\">verified</span>Verified</span>");
            if (canBackupsRead) {
                html.append("<a href=\"/api/backups/download?name=").append(M3.esc(java.net.URLEncoder.encode(b.name(), java.nio.charset.StandardCharsets.UTF_8)))
                        .append("\" download title=\"Download\" aria-label=\"Download ").append(M3.esc(b.name())).append("\" class=\"m3b\" style=\"width:32px;height:32px;border-radius:16px;color:var(--onv);display:grid;place-items:center;flex:none\" style-hover=\"background:var(--sch)\"><span class=\"material-symbols-rounded\" style=\"font-size:18px\">download</span></a>");
            }
            if (canBackupsDelete) {
                html.append(M3.actionForm("backup_delete", M3.confirm("delete", "Delete " + b.name() + "?", "The backup archive is removed from disk. This cannot be undone.", "Delete", true),
                        "<button type=\"submit\" title=\"Delete\" aria-label=\"Delete " + M3.esc(b.name()) + "\" data-m3-nobusy style=\"width:32px;height:32px;border-radius:16px;border:0;background:transparent;color:var(--onv);display:grid;place-items:center;cursor:pointer;flex:none\" style-hover=\"background:var(--ec);color:var(--oec)\"><span class=\"material-symbols-rounded\" style=\"font-size:18px\">delete</span></button>",
                        "name", b.name(), "return_to", "/settings"));
            }
            html.append("</div>");
        }
        if (backups.isEmpty()) {
            html.append("<div style=\"padding:14px;border-radius:20px;background:var(--bg);color:var(--onv);text-align:center\">No backups yet</div>");
        } else if (backups.size() > shown) {
            html.append("<div style=\"font-size:12px;color:var(--onv)\">").append(backups.size() - shown).append(" older backups kept on disk</div>");
        }
        int schedule = backupMgr != null ? backupMgr.getScheduleHours() : 0;
        int keep = Dash.getInstance() == null ? 10 : Math.max(1, Dash.getInstance().getConfig().getInt("backups.max-backups", 10));
        html.append("<div style=\"display:flex;align-items:center;gap:6px;font-size:12px;color:var(--onv);flex-wrap:wrap\">");
        if (canBackupsSchedule && backupMgr != null) {
            html.append("<select id=\"backup-schedule\" class=\"m3-select-sm\" data-dash-select-ready=\"1\" aria-label=\"Backup schedule\">");
            int[][] opts = {{0}, {1}, {6}, {12}, {24}};
            for (int[] o : opts) {
                html.append("<option value=\"").append(o[0]).append("\"").append(schedule == o[0] ? " selected" : "").append(">").append(scheduleLabel(o[0])).append("</option>");
            }
            html.append("</select>");
        } else {
            html.append(scheduleLabel(schedule));
        }
        html.append(" · keeps the last ").append(keep).append("</div></section>");


        cut[3] = html.length();
        // Datapacks & integrations
        List<String[]> rows = new ArrayList<>();
        for (DatapackManager.DatapackInfo dp : DatapackManager.listDatapacks()) {
            rows.add(new String[]{"datapack", dp.name(), dp.enabled() ? "Enabled" : "Disabled", String.valueOf(dp.enabled())});
        }
        boolean sparkInstalled = supportsSparkUi && (Bukkit.getPluginManager().getPlugin("spark") != null || isSparkAvailable());
        boolean discordInstalled = Bukkit.getPluginManager().getPlugin("DiscordSRV") != null;
        String bridgeUrl = Dash.getInstance() == null ? "" : Dash.getInstance().getConfig().getString("bridge.master_url", "");
        html.append("<section style=\"break-inside:avoid;margin-bottom:16px;background:var(--scl);border-radius:32px;padding:20px;display:flex;flex-direction:column;gap:8px\">")
                .append("<div style=\"display:flex;align-items:center;gap:10px;padding-bottom:4px\"><span class=\"material-symbols-rounded\" style=\"color:var(--p)\">hub</span><span style=\"font-size:16px;font-weight:600;flex:1\">Datapacks &amp; integrations</span>");
        if (canDatapacksWrite) {
            html.append("<label class=\"m3b\" title=\"Upload datapack (.zip)\" style=\"height:36px;padding:0 14px;border:1px solid var(--ol);border-radius:18px;color:var(--p);font-weight:600;cursor:pointer;display:flex;align-items:center;gap:4px\"><input type=\"file\" id=\"datapack-upload\" accept=\".zip\" class=\"m3-sr-focus\"><span class=\"material-symbols-rounded\" style=\"font-size:18px\">upload</span>Datapack</label>");
        }
        html.append("</div>");
        int total = rows.size() + 3;
        int idx = 0;
        for (String[] dp : rows) {
            boolean on = Boolean.parseBoolean(dp[3]);
            html.append("<div style=\"display:flex;align-items:center;gap:12px;padding:10px 14px;border-radius:").append(M3.stackRadius(idx++, total)).append(";background:var(--bg)\">")
                    .append("<span class=\"material-symbols-rounded\" style=\"color:var(--onv)\">inventory_2</span><span style=\"flex:1;font-weight:500;min-width:0;overflow-wrap:anywhere\">Datapack · ")
                    .append(M3.esc(dp[1])).append("</span>");
            String chip = "<span style=\"height:24px;padding:0 10px;border-radius:12px;background:" + (on ? "var(--okc)" : "var(--schh)") + ";color:" + (on ? "var(--onokc)" : "var(--onv)")
                    + ";font-size:12px;font-weight:700;display:flex;align-items:center\">" + dp[2] + "</span>";
            if (canDatapacksWrite) {
                html.append(M3.actionForm("datapack_toggle", "data-toast=\"" + M3.esc(dp[1]) + (on ? " disabled" : " enabled") + "\"",
                        "<button type=\"submit\" title=\"" + (on ? "Disable" : "Enable") + "\" data-m3-nobusy style=\"border:0;background:none;padding:0;cursor:pointer;border-radius:12px\">" + chip + "</button>",
                        "name", dp[1], "enable", String.valueOf(!on)));
                html.append(M3.actionForm("datapack_delete", M3.confirm("delete", "Delete " + dp[1] + "?", "The datapack is removed from the world's datapacks folder.", "Delete", true),
                        "<button type=\"submit\" aria-label=\"Delete datapack\" data-m3-nobusy style=\"width:28px;height:28px;border-radius:14px;border:0;background:transparent;color:var(--onv);display:grid;place-items:center;cursor:pointer\" style-hover=\"background:var(--ec);color:var(--oec)\"><span class=\"material-symbols-rounded\" style=\"font-size:16px\">delete</span></button>",
                        "name", dp[1]));
            } else {
                html.append(chip);
            }
            html.append("</div>");
        }
        html.append(integrationRow("bolt", "Spark profiler", sparkInstalled ? "Installed" : supportsSparkUi ? "Not installed" : "Unsupported", sparkInstalled,
                M3.stackRadius(idx++, total), sparkInstalled && canToolsSpark
                        ? "<button type=\"button\" id=\"spark-profile\" style=\"height:28px;padding:0 10px;border:0;border-radius:14px;background:var(--sc2);color:var(--osc2);font-size:12px;font-weight:600;cursor:pointer\">Profile</button>" : ""));
        html.append(integrationRow("forum", "DiscordSRV", discordInstalled ? "Connected" : "Not installed", discordInstalled, M3.stackRadius(idx++, total), ""));
        html.append(integrationRow("link", "NeoDash bridge", bridgeUrl == null || bridgeUrl.isBlank() ? "Not linked" : "Linked", bridgeUrl != null && !bridgeUrl.isBlank(), M3.stackRadius(idx, total), ""));
        html.append("</section>");

        cut[4] = html.length();
        // Server config files
        List<String> files = ServerSettingsPage.getConfigFilesForType(serverType);
        html.append("<section style=\"break-inside:avoid;margin-bottom:16px;background:var(--scl);border-radius:32px;padding:20px;display:flex;flex-direction:column;gap:8px\">")
                .append("<div style=\"display:flex;align-items:center;gap:10px;padding-bottom:4px\"><span class=\"material-symbols-rounded\" style=\"color:var(--p)\">dns</span><span style=\"font-size:16px;font-weight:600;flex:1\">Server config files</span><span style=\"height:24px;padding:0 10px;border-radius:12px;background:var(--sch);color:var(--onv);font-size:12px;font-weight:700;display:flex;align-items:center\">")
                .append(serverType.name()).append("</span></div>");
        for (int i = 0; i < files.size(); i++) {
            String f = files.get(i);
            File file = new File(serverRoot(), f);
            boolean ok = file.isFile();
            String detail = ok ? formatSize(file.length()) : "Not found";
            boolean link = ok && canFiles;
            html.append(link ? "<a href=\"/files/edit?path=" + M3.esc(f) + "\" class=\"m3b\"" : "<div")
                    .append(" style=\"display:flex;align-items:center;gap:12px;padding:10px 14px;border-radius:").append(M3.stackRadius(i, files.size()))
                    .append(";background:var(--bg);color:var(--on)\"").append(link ? " style-hover=\"background:var(--sch)\"" : "").append(">")
                    .append("<span class=\"material-symbols-rounded\" style=\"color:var(--onv)\">description</span><span style=\"flex:1;min-width:0\"><span style=\"display:block;font:500 13px 'JetBrains Mono',monospace\">")
                    .append(M3.esc(f)).append("</span><span style=\"display:block;font-size:12px;color:var(--onv)\">").append(detail).append("</span></span>")
                    .append("<span style=\"height:24px;padding:0 10px;border-radius:12px;background:").append(ok ? "var(--okc)" : "var(--schh)").append(";color:").append(ok ? "var(--onokc)" : "var(--onv)")
                    .append(";font-size:12px;font-weight:700;display:flex;align-items:center\">").append(ok ? "Loaded" : "Missing").append("</span>")
                    .append(link ? "</a>" : "</div>");
        }
        html.append("</section>");
        cut[5] = html.length();
        String all = html.toString();
        html.setLength(0);
        html.append(AdpUi.styles("adp-settings.css")).append("<div class=\"adp\" data-screen-label=\"Settings\">")
                .append(hero(whitelistEnabled, viewDistance, backups.size(), rows.size(), supportsPaperExtras ? simDistance : -1, ServerSettingsPage.readServerPropertySafe("motd", "")))
                .append(tabBar(backups.size(), rows.size(), files.size()));
        // the gamerules and switches lead the "Gamerules" tab; everything else keeps its card
        html.append(pane("general", all.substring(cut[1], cut[2]), false));
        html.append(pane("gamerules", all.substring(0, cut[1]), true));
        html.append(pane("backups", all.substring(cut[2], cut[3]), true));
        html.append(pane("datapacks", all.substring(cut[3], cut[4]), true));
        html.append(pane("files", all.substring(cut[4], cut[5]), true));
        if (HtmlTemplate.can("dash.web.settings.write")) {
            html.append("<section class=\"adp-tabpanel\" data-adp-panel=\"pages\" hidden>").append(pageSetup().replace("margin:20px 0 0;padding:16px;border-radius:24px;background:var(--bg)", "margin:0;padding:20px;border-radius:32px;background:var(--scl)")).append("</section>");
        }
        html.append("</div>");
        html.append(script(canDistanceViewWrite, canDistanceSimulationWrite && simSupported, canMotdWrite, canIconWrite, canDatapacksWrite,
                canBackupsSchedule && backupMgr != null, sparkInstalled && canToolsSpark)).append(AdpUi.script("adp-settings.js"));
        return HtmlTemplate.page("Settings", "/settings", html.toString());
    }

    private static String hero(boolean whitelist, int viewDistance, int backupCount, int datapackCount, int simDistance, String motd) {
        String firstLine = motd == null ? "" : motd.replaceAll("\\u00a7.", "").replace("\\n", " ").trim();
        String tiles = AdpUi.tile("verified_user", whitelist ? "On" : "Off", "Whitelist", null)
                + AdpUi.tile("visibility", String.valueOf(viewDistance), "View distance in chunks", null)
                + AdpUi.tile("backup", String.valueOf(backupCount), "Backups on disk", null)
                + AdpUi.tile("inventory_2", String.valueOf(datapackCount), "Datapacks", null);
        return AdpUi.hero("secondary", "settings", firstLine.isEmpty() ? "Minecraft settings" : firstLine,
                M3.esc("Rules, message of the day, whitelist, backups and datapacks of this server."),
                AdpUi.chip(whitelist ? "Whitelist on" : "Whitelist off", whitelist ? "ok" : "neutral", "verified_user"), null, tiles);
    }

    private static String tabBar(int backups, int datapacks, int files) {
        String[][] t = {{"general", "tune", "General", ""}, {"gamerules", "sports_esports", "Gamerules", ""}, {"backups", "backup", "Backups", String.valueOf(backups)},
                {"datapacks", "hub", "Datapacks & integrations", String.valueOf(datapacks)}, {"files", "dns", "Config files", String.valueOf(files)}, {"pages", "checklist", "Pages", ""}};
        StringBuilder b = new StringBuilder("<div class=\"adp-tabs\"><div class=\"adp-seg\" role=\"tablist\" aria-label=\"Settings sections\">");
        for (String[] x : t) {
            if ("pages".equals(x[0]) && !HtmlTemplate.can("dash.web.settings.write")) continue;
            b.append("<button type=\"button\" role=\"tab\" data-adp-tab=\"").append(x[0]).append("\" aria-selected=\"false\">").append(AdpUi.icon(x[1])).append("<span>").append(x[2]).append("</span>")
                    .append(x[3].isEmpty() ? "" : "<i>" + x[3] + "</i>").append("</button>");
        }
        return b.append("</div></div>").toString();
    }

    private static String pane(String id, String body, boolean hidden) {
        return "<section class=\"adp-tabpanel\" data-adp-panel=\"" + id + "\"" + (hidden ? " hidden" : "") + "><div class=\"adp-cols\">" + body + "</div></section>";
    }

    private static String head(String icon, String title, String padding) {
        return "<div style=\"display:flex;align-items:center;gap:10px" + (padding == null ? "" : ";" + padding) + "\"><span class=\"material-symbols-rounded\" style=\"color:var(--p)\">"
                + icon + "</span><span style=\"font-size:16px;font-weight:600\">" + title + "</span></div>";
    }

    private static String slider(String id, String label, int value, boolean enabled, String hint) {
        return "<div style=\"display:flex;flex-direction:column;gap:6px\"><div style=\"display:flex;justify-content:space-between\"><span>" + label
                + "</span><span style=\"font-weight:700;color:var(--p)\"><span data-val=\"" + id + "\">" + value + "</span> chunks</span></div>"
                + "<input type=\"range\" class=\"m3-range\" aria-label=\"" + M3.esc(label) + "\" min=\"2\" max=\"32\" value=\"" + value + "\" data-range=\"" + id + "\"" + (enabled ? "" : " disabled")
                + ">"
                + (hint == null ? "" : "<div style=\"font-size:12px;color:var(--warn)\">" + M3.esc(hint) + "</div>") + "</div>";
    }

    private static String integrationRow(String icon, String name, String state, boolean on, String radius, String extra) {
        return "<div style=\"display:flex;align-items:center;gap:12px;padding:10px 14px;border-radius:" + radius + ";background:var(--bg)\"><span class=\"material-symbols-rounded\" style=\"color:var(--onv)\">"
                + icon + "</span><span style=\"flex:1;font-weight:500;min-width:0\">" + name + "</span>" + extra
                + "<span style=\"height:24px;padding:0 10px;border-radius:12px;background:" + (on ? "var(--okc)" : "var(--schh)") + ";color:" + (on ? "var(--onokc)" : "var(--onv)")
                + ";font-size:12px;font-weight:700;display:flex;align-items:center\">" + state + "</span></div>";
    }

    private static String scheduleLabel(int hours) {
        return switch (hours) {
            case 0 -> "Automatic backups off";
            case 1 -> "Every hour";
            case 24 -> "Daily";
            default -> "Every " + hours + " hours";
        };
    }

    private static String relative(long millis) {
        long diff = Math.max(0, System.currentTimeMillis() - millis);
        long minutes = diff / 60_000L;
        if (minutes < 1) return "just now";
        if (minutes < 60) return minutes + " min ago";
        long hours = minutes / 60;
        if (hours < 24) return hours + " h ago";
        return new java.text.SimpleDateFormat("MMM d", Locale.ENGLISH).format(new java.util.Date(millis));
    }

    private static String formatSize(long bytes) {
        if (bytes < 1024) return bytes + " B";
        if (bytes < 1024 * 1024) return String.format(Locale.ROOT, "%.1f KB", bytes / 1024.0);
        return String.format(Locale.ROOT, "%.1f MB", bytes / (1024.0 * 1024.0));
    }

    private static String script(boolean view, boolean sim, boolean motd, boolean icon, boolean datapacks, boolean schedule, boolean spark) {
        StringBuilder js = new StringBuilder("<script>(function(){\n");
        js.append("[].forEach.call(document.querySelectorAll('[data-range]'),function(r){var out=document.querySelector('[data-val=\"'+r.getAttribute('data-range')+'\"]');r.addEventListener('input',function(){out.textContent=r.value;});});\n");
        if (view || sim) {
            js.append("function saveDist(){var p={action:'set_distance'};")
                    .append(view ? "p.view=document.querySelector('[data-range=\"vd\"]').value;" : "")
                    .append(sim ? "p.sim=document.querySelector('[data-range=\"sd\"]').value;" : "")
                    .append("m3.post(p).then(function(r){if(!r.cancelled)m3.toast(r.ok?'Distance saved — restart to apply':'Saving the distance failed');});}\n")
                    .append("[].forEach.call(document.querySelectorAll('[data-range]:not([disabled])'),function(r){r.addEventListener('change',saveDist);});\n");
        }
        js.append("var COL={'0':'#000000','1':'#0000aa','2':'#00aa00','3':'#00aaaa','4':'#aa0000','5':'#aa00aa','6':'#ffaa00','7':'#aaaaaa','8':'#555555','9':'#5555ff','a':'#55ff55','b':'#55ffff','c':'#ff5555','d':'#ff55ff','e':'#ffff55','f':'#ffffff'};\n")
                .append("function renderMotd(text,el){el.innerHTML='';var lines=String(text).replace(/\\\\n/g,'\\n').split('\\n').slice(0,2);lines.forEach(function(line,li){if(li)el.appendChild(document.createTextNode('\\n'));var color='#aaaaaa',bold=false,italic=false,under=false,strike=false,buf='';\n")
                .append(" function flush(){if(!buf)return;var s=document.createElement('span');s.textContent=buf;s.style.color=color;if(bold)s.style.fontWeight='700';if(italic)s.style.fontStyle='italic';var dec=(under?'underline ':'')+(strike?'line-through':'');if(dec)s.style.textDecoration=dec;el.appendChild(s);buf='';}\n")
                .append(" for(var i=0;i<line.length;i++){var c=line[i];if((c==='\\u00a7'||c==='&')&&i+1<line.length){var k=line[i+1].toLowerCase();if(COL[k]||'klmnor'.indexOf(k)>=0){flush();i++;if(COL[k]){color=COL[k];bold=italic=under=strike=false;}else if(k==='l')bold=true;else if(k==='o')italic=true;else if(k==='n')under=true;else if(k==='m')strike=true;else if(k==='r'){color='#aaaaaa';bold=italic=under=strike=false;}continue;}}buf+=c;}flush();});}\n")
                .append("var mi=document.getElementById('motd-input'),mp=document.getElementById('motd-preview');if(mi&&mp){renderMotd(mi.value,mp);mi.addEventListener('input',function(){renderMotd(mi.value,mp);});}\n");
        if (motd) {
            js.append("document.getElementById('save-motd').addEventListener('click',function(){var b=this;m3.busy(b,true);m3.post({action:'set_motd',motd:mi.value}).then(function(r){if(!r.cancelled)m3.toast(r.ok?'MOTD saved — restart to apply':'Saving the MOTD failed');}).catch(function(){m3.toast('Saving the MOTD failed');}).then(function(){m3.busy(b,false);});});\n");
        }
        js.append("function upload(id,url,okMsg){var el=document.getElementById(id);if(!el)return;el.addEventListener('change',function(){var f=el.files[0];el.value='';if(!f)return;var fd=new FormData();fd.append('file',f);m3.routing(true);fetch(url,{method:'POST',body:fd,credentials:'same-origin'}).then(function(r){return r.json();}).then(function(d){m3.routing(false);if(d.success){m3.toast(okMsg);m3.reload();}else m3.toast('Upload failed: '+(d.error||'unknown error'));}).catch(function(){m3.routing(false);m3.toast('Upload failed. Please try again.');});});}\n");
        if (icon) js.append("upload('icon-upload','/api/upload/icon','Server icon uploaded');\n");
        if (datapacks) js.append("upload('datapack-upload','/api/upload/datapack','Datapack uploaded');\n");
        if (schedule) {
            js.append("var sch=document.getElementById('backup-schedule');if(sch)sch.addEventListener('change',function(){m3.post({action:'backup_schedule',hours:sch.value}).then(function(r){if(!r.cancelled)m3.toast(r.ok?'Backup schedule updated':'Updating the schedule failed');});});\n");
        }
        if (spark) {
            js.append("var sp=document.getElementById('spark-profile');if(sp)sp.addEventListener('click',function(){m3.post({action:'spark_profile'}).then(function(r){if(!r.cancelled)m3.toast(r.ok?'Spark profile started — the link appears in the console':'Spark could not start a profile');});});\n");
        }
        js.append("var ff=document.getElementById('feature-form');if(ff)ff.addEventListener('click',function(e){var sw=e.target.closest('[data-feature-switch]');if(!sw)return;var box=sw.previousElementSibling;box.checked=!box.checked;},true);\n");
        js.append("var prog=document.getElementById('backup-progress');function bk(on){if(prog)prog.hidden=!on;}bk(m3.isBackingUp());m3.pageOn('m3:backup',function(e){bk(e.detail&&e.detail.running);});\n");
        return js.append("})();</script>").toString();
    }

    /** Design "Feature availability" section; switches save immediately. */
    private static String featureSection(boolean canWrite) {
        String[][] features = {
                {"tickets", "support_agent", "Tickets", "", "Player reports, staff notes and report links"},
                {"notifications", "campaign", "Notifications", "", "Discord and in-game alerts"},
                {"graphs", "query_stats", "Graphs", "", "Performance history and exports"},
                {"intelligence", "neurology", "Intelligence", "", "Investigation, changes and status page"},
                {"maintenance", "stethoscope", "Maintenance", "", "Health checks, crashes and backups"},
                {"guardian", "shield", "Guardian", "", "Block history, rollback and alerts"}};
        StringBuilder html = new StringBuilder("<section style=\"break-inside:avoid;background:var(--scl);border-radius:32px;padding:20px 8px 8px\">");
        html.append("<div style=\"display:flex;align-items:center;gap:10px;padding:0 12px 8px\"><span class=\"material-symbols-rounded\" style=\"color:var(--p)\">toggle_on</span><span style=\"font-size:16px;font-weight:600\">Feature availability</span></div>")
                .append("<div style=\"padding:0 12px 8px;font-size:12px;color:var(--onv);text-wrap:pretty\">Disabled features disappear from navigation and reject direct page, action and API access.</div>")
                .append("<form id=\"feature-form\" action=\"/action\" method=\"post\" data-toast=\"Feature availability saved\" style=\"margin:0;display:grid;grid-template-columns:repeat(auto-fill,minmax(min(320px,100%),1fr));gap:2px 8px\">").append(M3.hidden("action", "save_feature_settings"));
        for (String[] f : features) {
            html.append(featureRow(f[1], f[2], f[4], "feature_" + f[0], FeatureFlags.configured(f[0]), canWrite));
        }
        html.append("</form>");
        if (canWrite) html.append(pageSetup());
        html.append("</section>");
        return html.toString();
    }

    /** The page selection of the first setup, to be repeated at any time: on the settings page and next to the feature switches. */
    private static String pageSetup() {
        return "<form id=\"page-setup\" action=\"/action\" method=\"post\" data-m3-full style=\"margin:20px 0 0;padding:16px;border-radius:24px;background:var(--bg);display:flex;flex-direction:column;gap:12px\" "
                + M3.confirm("restart_alt", "Set up the pages again?", "The menu and the feature switches are set to this selection. Your data and all other settings stay.", "Apply", false) + ">" + M3.hidden("action", "apply_page_setup") + ""
                + "<div><b style=\"display:block;font-size:16px\">Set up the pages again</b><span style=\"display:block;margin-top:2px;font-size:13px;line-height:18px;color:var(--onv)\">Choose which pages the menu shows, like in the first setup. You can change this as often as you like.</span></div>"
                + SetupPage.profileOptions(FeatureFlags.setupProfile())
                + "<div>" + M3.button("filled", "restart_alt", "Apply selection", null) + "</div></form>";
    }

    private static String featureRow(String icon, String name, String sub, String field, boolean on, boolean canWrite) {
        return "<div style=\"display:flex;align-items:center;gap:12px;padding:10px 12px;border-radius:20px\" style-hover=\"background:var(--sch)\"><span class=\"material-symbols-rounded\" style=\"color:var(--onv)\">"
                + icon + "</span><span style=\"flex:1;min-width:0\"><span style=\"font-weight:600;display:flex;align-items:center;gap:8px\">" + name
                + "</span><span style=\"display:block;font-size:12px;line-height:16px;color:var(--onv)\">" + sub + "</span></span><input type=\"checkbox\" name=\"" + field + "\" value=\"true\"" + (on ? " checked" : "") + " hidden>"
                + M3.switchButton(on, "Toggle " + name, canWrite ? "data-feature-switch data-m3-nobusy" : "disabled", canWrite) + "</div>";
    }

    /** Feature panel reused by the plugin settings page (same design section). */
    public static String featureControlPanel(boolean canWrite) {
        return "<div style=\"columns:1\">" + featureSection(canWrite) + "</div>"
                + "<script>(function(){var f=document.getElementById('feature-form');if(!f||f.__bound)return;f.__bound=1;f.addEventListener('click',function(e){var sw=e.target.closest('[data-feature-switch]');if(!sw)return;var box=sw.previousElementSibling;box.checked=!box.checked;},true);})();</script>";
    }

    private static boolean canSettingWrite(String permission) {
        if (HtmlTemplate.can("dash.web.settings.write")) {
            return true;
        }
        return permission != null && !permission.isBlank() && HtmlTemplate.can(permission);
    }

    private static String escapeHtml(String text) {
        return M3.esc(text);
    }

    private static boolean isSparkAvailable() {
        try {
            Class.forName("me.lucko.spark.api.Spark");
            return true;
        } catch (ClassNotFoundException e) {
            try {
                Class.forName("me.lucko.spark.common.SparkPlatform");
                return true;
            } catch (ClassNotFoundException e2) {
                return false;
            }
        }
    }

    private static int getSimulationDistanceSafe() {
        try {
            Method method = Bukkit.class.getMethod("getSimulationDistance");
            Object value = method.invoke(null);
            if (value instanceof Number number) {
                return number.intValue();
            }
        } catch (Exception ignored) {
            // Older or non-paper distributions may not expose simulation distance.
        }
        return -1;
    }
}
