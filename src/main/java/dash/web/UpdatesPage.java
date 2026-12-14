package dash.web;

/** Updates page in the "Dash M3 Expressive v2" design language (dashboard-style hero). */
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
        String label, bg, fg, icon;
        if (!updaterEnabled) {
            label = "Updater off"; bg = "var(--ec)"; fg = "var(--oec)"; icon = "sync_disabled";
        } else if (updatePrepared) {
            label = "Ready to apply"; bg = "var(--okc)"; fg = "var(--onokc)"; icon = "task_alt";
        } else if (updateAvailable) {
            label = "Update available"; bg = "var(--warnc)"; fg = "var(--onwarnc)"; icon = "system_update";
        } else if (checkError != null && !checkError.isBlank()) {
            label = "Check failed"; bg = "var(--ec)"; fg = "var(--oec)"; icon = "cloud_off";
        } else {
            label = "Up to date"; bg = "var(--pc)"; fg = "var(--opc)"; icon = "verified";
        }

        StringBuilder html = new StringBuilder(6_000);
        html.append("<div data-screen-label=\"Updates\" style=\"display:flex;flex-direction:column;gap:16px;max-width:1100px\">")
                .append("<section style=\"background:").append(bg).append(";color:").append(fg).append(";border-radius:48px 48px 48px 16px;padding:28px 32px;display:flex;flex-direction:column;gap:24px;position:relative;overflow:hidden;min-height:240px;box-sizing:border-box\">")
                .append(M3.shapeSvg(0, 320, "var(--p)", "position:absolute;right:-90px;bottom:-120px;pointer-events:none;opacity:.35;animation:m3spin 60s linear infinite"))
                .append("<div style=\"display:flex;gap:8px;flex-wrap:wrap;position:relative\"><span style=\"height:32px;padding:0 14px;border-radius:16px;background:var(--bg);color:var(--on);display:flex;align-items:center;gap:6px;font-size:13px;font-weight:600\"><span class=\"material-symbols-rounded\" style=\"font-size:18px\">deployed_code</span>Dash ")
                .append(M3.esc(current)).append("</span><span style=\"height:32px;padding:0 14px;border-radius:16px;border:1px solid currentColor;display:flex;align-items:center;font-size:13px;font-weight:600;box-sizing:border-box\">GitHub releases</span></div>")
                .append("<div style=\"position:relative\"><div style=\"font-size:14px;font-weight:600;letter-spacing:.4px\">Status</div><div style=\"display:flex;align-items:center;gap:14px\"><span class=\"material-symbols-rounded\" style=\"font-size:44px\">")
                .append(icon).append("</span><span style=\"font-size:clamp(34px,8vw,56px);line-height:1.15;font-weight:800;font-variation-settings:'wdth' 130;letter-spacing:-1.5px\">").append(label).append("</span></div></div>")
                .append("<div style=\"display:flex;gap:36px;flex-wrap:wrap;position:relative\">")
                .append("<div><div style=\"font-size:12px;font-weight:600;letter-spacing:.5px;opacity:.85\">INSTALLED</div><div style=\"font-size:24px;line-height:32px;font-weight:650;font-variation-settings:'wdth' 110\">").append(M3.esc(current)).append("</div></div>")
                .append("<div><div style=\"font-size:12px;font-weight:600;letter-spacing:.5px;opacity:.85\">LATEST</div><div style=\"font-size:24px;line-height:32px;font-weight:650;font-variation-settings:'wdth' 110\">").append(M3.esc(latest)).append("</div></div></div>")
                .append("<div style=\"display:flex;gap:8px;flex-wrap:wrap;position:relative\">");
        if (updaterEnabled && updateAvailable && !updatePrepared) {
            html.append("<button type=\"button\" id=\"update-download-btn\" style=\"height:48px;padding:0 20px;border:0;border-radius:24px;background:var(--p);color:var(--op);display:flex;align-items:center;gap:8px;cursor:pointer;font-size:15px;font-weight:600\" style-active=\"border-radius:16px\"><span class=\"material-symbols-rounded\" style=\"font-size:20px\">download</span>Download now</button>");
        }
        if (updatePrepared) {
            html.append("<button type=\"button\" id=\"update-restart-btn\" style=\"height:48px;padding:0 20px;border:0;border-radius:24px;background:var(--e);color:var(--oe);display:flex;align-items:center;gap:8px;cursor:pointer;font-size:15px;font-weight:600\" style-active=\"border-radius:16px\"><span class=\"material-symbols-rounded\" style=\"font-size:20px\">power_settings_new</span>Stop &amp; apply update</button>");
        }
        if (updaterEnabled) {
            html.append("<button type=\"button\" id=\"scan-now-btn\" style=\"height:48px;padding:0 20px;border:0;border-radius:24px;background:var(--bg);color:var(--on);display:flex;align-items:center;gap:8px;cursor:pointer;font-size:15px;font-weight:600\" style-active=\"border-radius:16px\"><span class=\"material-symbols-rounded\" style=\"font-size:20px\">refresh</span>Scan for updates now</button>");
        }
        html.append("</div></section>");
        if (updatePrepared) {
            html.append(M3.banner("schedule", "The update is staged and is applied automatically the next time the server stops. Use “Stop &amp; apply update” to do it now.", "ok"));
        }
        if (!updaterEnabled) {
            html.append(M3.banner("info", "The updater is disabled. The server console shows the exact reason.", "err"));
        } else if (checkError != null && !checkError.isBlank() && !updatePrepared) {
            html.append(M3.banner("cloud_off", "The last update check failed: " + M3.esc(checkError) + " The latest version shown may be out of date.", "err"));
        }
        html.append("</div>");
        html.append("<script>(function(){var d=document.getElementById('update-download-btn');if(d)d.addEventListener('click',function(){m3.busy(d,true);fetch(m3.url('/api/update/download'),{method:'POST',credentials:'same-origin',headers:{'X-Requested-With':'dash-mutation'}}).then(function(r){return r.json();}).then(function(x){if(x&&x.success){m3.toast('Update downloaded — it is applied when the server stops');m3.reload();}else{m3.toast((x&&x.error)||'Update download failed.',{error:true});m3.busy(d,false);}}).catch(function(){m3.toast('Update download failed.',{error:true});m3.busy(d,false);});});\n")
                .append("var r=document.getElementById('update-restart-btn');if(r)r.addEventListener('click',function(){m3.ask({icon:'power_settings_new',title:'Stop the server to apply the update?',body:'Players are disconnected. Start the server again from your host afterwards.',cta:'Stop & apply',danger:true}).then(function(ok){if(!ok)return;m3.busy(r,true);fetch(m3.url('/api/update/restart'),{method:'POST',credentials:'same-origin',headers:{'X-Requested-With':'dash-mutation'}}).then(function(x){return x.json();}).then(function(x){if(x&&x.success){m3.toast('Server is shutting down; the update is applied automatically');}else{m3.toast((x&&x.error)||'Restart trigger failed.',{error:true});m3.busy(r,false);}}).catch(function(){m3.toast('Restart trigger failed.',{error:true});m3.busy(r,false);});});});\n")
                .append("var s=document.getElementById('scan-now-btn');if(s)s.addEventListener('click',function(){m3.busy(s,true);fetch(m3.url('/updates/check'),{method:'POST',credentials:'same-origin',headers:{'X-Requested-With':'dash-mutation'}}).then(function(x){return x.json();}).then(function(x){if(x&&x.success){m3.toast(x.updateAvailable?'Update '+x.latestVersion+' is available':'You are on the latest version');m3.reload();}else{m3.toast((x&&x.error)||'Check failed.',{error:true});m3.busy(s,false);}}).catch(function(){m3.toast('Check failed.',{error:true});m3.busy(s,false);});});})();</script>");
        return HtmlTemplate.page("Updates", "/updates", html.toString());
    }
}
