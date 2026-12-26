package dash.web;

/** The panel's own update: one answer, the two version numbers and one button. Shares the look of the plugin updates page. */
public class UpdatesPage {

    public static String render(String currentVersion, String latestVersion, boolean updateAvailable,
            boolean updatePrepared, boolean updaterEnabled) {
        return render(currentVersion, latestVersion, updateAvailable, updatePrepared, updaterEnabled, null);
    }

    /** @param checkError short reason the last release check failed, or null when it worked */
    public static String render(String currentVersion, String latestVersion, boolean updateAvailable,
            boolean updatePrepared, boolean updaterEnabled, String checkError) {
        String current = currentVersion == null || currentVersion.isBlank() ? "unknown" : currentVersion;
        String latest = latestVersion == null || latestVersion.isBlank() ? current : latestVersion;
        boolean failed = checkError != null && !checkError.isBlank();
        String title, sub, tone, icon;
        if (!updaterEnabled) {
            title = "The updater is off"; tone = "neutral"; icon = "sync_disabled";
            sub = "The updater is disabled. The server console shows the exact reason.";
        } else if (updatePrepared) {
            title = "Ready to apply"; tone = "ok"; icon = "task_alt";
            sub = "The new version is downloaded. It is put in place the next time the server stops.";
        } else if (updateAvailable) {
            title = "Update available"; tone = "primary"; icon = "system_update";
            sub = "A newer version of this panel is out. Download it now; your server keeps running.";
        } else if (failed) {
            title = "The check did not work"; tone = "warn"; icon = "cloud_off";
            sub = "The latest version shown may be out of date. Try again in a few minutes.";
        } else {
            title = "Up to date"; tone = "ok"; icon = "verified";
            sub = "You are running the newest version of this panel.";
        }

        StringBuilder html = new StringBuilder(8_000);
        html.append("<div class=\"upd\" data-screen-label=\"Updates\"><section class=\"upd-hero\" data-tone=\"").append(tone).append("\"><div class=\"upd-hero-top\"><div class=\"upd-hero-text\"><div role=\"status\"><h1>")
                .append(title).append("</h1><p>").append(sub).append("</p></div>");
        html.append("<div class=\"upd-acts\">");
        if (updatePrepared) {
            html.append(act("update-restart-btn", "power_settings_new", "Stop & apply update", true));
        } else if (updaterEnabled && updateAvailable) {
            html.append(act("update-download-btn", "download", "Download now", true));
        }
        if (updaterEnabled) {
            html.append(act("scan-now-btn", "refresh", "Scan for updates now", !updatePrepared && !updateAvailable && failed));
        }
        html.append("</div><div class=\"upd-meta\"><span><span class=\"material-symbols-rounded\" aria-hidden=\"true\">public</span>GitHub releases</span></div></div>")
                .append("<div class=\"upd-self\"><span class=\"upd-self-ico\" aria-hidden=\"true\">").append(M3.shapeSvg(1, 112, "var(--h-acc)", "")).append("<span class=\"material-symbols-rounded\">").append(icon).append("</span></span><dl><div><dt>Installed</dt><dd data-i18n-skip translate=\"no\">")
                .append(M3.esc(current)).append("</dd></div><div><dt>Latest</dt><dd data-i18n-skip translate=\"no\">").append(M3.esc(latest != null && latest.matches("[vV]\\d.*") ? latest.substring(1) : latest)).append("</dd></div></dl></div></div>");
        if (updaterEnabled && (updateAvailable || updatePrepared)) {
            html.append("<ol class=\"upd-how three\">")
                    .append(step("download", "Download", "The new file is fetched and checked. Nothing changes yet."))
                    .append(step("power_settings_new", "Stop", "Players are disconnected and the worlds are saved."))
                    .append(step("rocket_launch", "Start", "Start the server from your host. The panel comes back with the new version.")).append("</ol>");
        }
        html.append("</section>");
        if (updaterEnabled && failed && !updatePrepared) {
            html.append(M3.banner("cloud_off", "The last update check failed: " + M3.esc(checkError) + " The latest version shown may be out of date.", "err"));
        }
        html.append("</div>");
        html.append("<script>(function(){var d=document.getElementById('update-download-btn');if(d)d.addEventListener('click',function(){m3.busy(d,true);fetch(m3.url('/api/update/download'),{method:'POST',credentials:'same-origin',headers:{'X-Requested-With':'dash-mutation'}}).then(function(r){return r.json();}).then(function(x){if(x&&x.success){m3.toast('Update downloaded — it is applied when the server stops');m3.reload();}else{m3.toast((x&&x.error)||'Update download failed.',{error:true});m3.busy(d,false);}}).catch(function(){m3.toast('Update download failed.',{error:true});m3.busy(d,false);});});\n")
                .append("var r=document.getElementById('update-restart-btn');if(r)r.addEventListener('click',function(){m3.ask({icon:'power_settings_new',title:'Stop the server to apply the update?',body:'Players are disconnected. Start the server again from your host afterwards.',cta:'Stop & apply',danger:true}).then(function(ok){if(!ok)return;m3.busy(r,true);fetch(m3.url('/api/update/restart'),{method:'POST',credentials:'same-origin',headers:{'X-Requested-With':'dash-mutation'}}).then(function(x){return x.json();}).then(function(x){if(x&&x.success){m3.toast('Server is shutting down; the update is applied automatically');}else{m3.toast((x&&x.error)||'Restart trigger failed.',{error:true});m3.busy(r,false);}}).catch(function(){m3.toast('Restart trigger failed.',{error:true});m3.busy(r,false);});});});\n")
                .append("var s=document.getElementById('scan-now-btn');if(s)s.addEventListener('click',function(){m3.busy(s,true);fetch(m3.url('/updates/check'),{method:'POST',credentials:'same-origin',headers:{'X-Requested-With':'dash-mutation'}}).then(function(x){return x.json();}).then(function(x){if(x&&x.success){m3.toast(x.updateAvailable?'Update '+x.latestVersion+' is available':'You are on the latest version');m3.reload();}else{m3.toast((x&&x.error)||'Check failed.',{error:true});m3.busy(s,false);}}).catch(function(){m3.toast('Check failed.',{error:true});m3.busy(s,false);});});})();</script>");
        return HtmlTemplate.page("Updates", "/updates", dash.ops.OpsUi.page("updates", System.currentTimeMillis(), html.toString()));
    }

    private static String act(String id, String icon, String label, boolean main) {
        return "<button type=\"button\" id=\"" + id + "\" class=\"" + (main ? "upd-main" : "upd-second") + "\"><span class=\"material-symbols-rounded\" aria-hidden=\"true\">" + icon + "</span>" + M3.esc(label) + "</button>";
    }

    private static String step(String icon, String title, String text) {
        return "<li><span class=\"material-symbols-rounded\" aria-hidden=\"true\">" + icon + "</span><div><b>" + title + "</b><span>" + text + "</span></div></li>";
    }
}
