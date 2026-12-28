package dash.web;

import dash.Dash;
import dash.DiscordWebhookManager;
import dash.DiscordWebhookManager.WebhookEntry;
import dash.web.adp.AdpUi;

import java.util.List;
import java.util.Locale;

/**
 * Core plugin settings (config.yml), NeoBridge, Discord webhooks and UI language in the
 * "Dash M3 Expressive v2" design language.
 */
public class PluginSettingsPage {

    private static String groupOf(String label) {
        return switch (label) {
            case "Features", "Connection", "Language", "Server console" -> "Panel";
            case "NeoBridge", "Webhooks", "API access", "Status page", "Public address" -> "Connections";
            case "Login alerts", "Cooldowns & limits", "Cooldowns &amp; limits" -> "Safety";
            case "Whitelist applications", "Ban appeals", "Public tickets and reports" -> "Community";
            default -> "More";
        };
    }

    public static String render(String message) {
        return render(message, false);
    }

    /** The connection to NeoDash can hand out admin sessions, so only the main admin changes it. */
    public static String render(String message, boolean mainAdmin) {
        boolean canWrite = HtmlTemplate.can("dash.web.pluginsettings.write");

        int currentPort = Dash.getWebPort();
        String serverIp = Dash.getInstance().getConfig().getString("server-ip", "");
        boolean sslEnabled = Dash.getInstance().getConfig().getBoolean("ssl-enabled", false);
        String panelUrl = Dash.getInstance().getConfig().getString("panel-url", "");
        String reportUrl = Dash.getInstance().getConfig().getString("report-url", "");
        int maxBackups = Dash.getInstance().getConfig().getInt("backups.max-backups", 10);
        boolean bridgeEnabled = Dash.getInstance().getConfig().getBoolean("bridge.enabled", true);
        // The secret is never sent back to the browser: an empty field means "keep the current secret".
        String bridgeSecret = "";
        String bridgeMasterUrl = Dash.getInstance().getConfig().getString("bridge.master_url", "");

        DiscordWebhookManager whMgr = Dash.getDiscordWebhookManager();
        List<WebhookEntry> webhooks = whMgr != null ? whMgr.getWebhooks() : List.of();
        String ro = canWrite ? "" : " readonly";
        boolean canBridge = canWrite && mainAdmin;
        String roBridge = canBridge ? "" : " readonly";

        StringBuilder webhookRows = new StringBuilder();
        for (int i = 0; i < webhooks.size(); i++) {
            webhookRows.append(webhookRow(String.valueOf(i), canWrite ? DiscordWebhookManager.maskUrl(webhooks.get(i).url()) : "", webhooks.get(i).events(), canWrite));
        }

        StringBuilder html = new StringBuilder(20_000);
        html.append("<div data-screen-label=\"").append(HtmlTemplate.PLUGIN_WORD).append(" Settings\" style=\"display:flex;flex-direction:column;gap:16px\">");
        html.append(AdpUi.styles("adp-pset.css")).append(AdpUi.hero("secondary", "tune", HtmlTemplate.PLUGIN_WORD + " settings",
                M3.esc("Connection, NeoBridge, Discord webhooks and the panel language."), AdpUi.chip(bridgeEnabled ? "NeoBridge on" : "NeoBridge off", bridgeEnabled ? "ok" : "neutral", "hub"), null,
                AdpUi.tile("lan", String.valueOf(currentPort), "Web port", null) + AdpUi.tile("webhook", String.valueOf(webhooks.size()), "Webhooks", null)
                        + AdpUi.tile("backup", String.valueOf(maxBackups), "Backups kept", null)));
        if (message != null && !message.isEmpty()) {
            String lower = message.toLowerCase(Locale.ROOT);
            boolean isError = lower.contains("error") || lower.contains("fail");
            html.append(M3.banner(isError ? "error" : "check_circle", escapeHtml(message), isError ? "err" : "ok"));
        }
        // Feature modules append one tab per settings section they provide (panels follow after the form).
        String[][] tabs = FeatureUi.settingsTabs(new String[][]{{"features", "toggle_on", "Features"}, {"general", "tune", "Connection"}, {"bridge", "hub", "NeoBridge"},
                {"webhooks", "webhook", "Webhooks"}, {"language", "language", "Language"}});
        html.append("<div class=\"adp-ps\"><nav class=\"adp-psnav\" role=\"tablist\" aria-label=\"Settings sections\" aria-orientation=\"vertical\">");
        String[] groupOrder = {"Panel", "Connections", "Safety", "Community", "More"};
        for (String group : groupOrder) {
            StringBuilder items = new StringBuilder();
            for (int i = 0; i < tabs.length; i++) {
                if (!groupOf(tabs[i][2]).equals(group)) {
                    continue;
                }
                items.append("<button type=\"button\" role=\"tab\" data-ps-tab=\"").append(tabs[i][0]).append("\" data-i=\"").append(i)
                        .append("\" aria-selected=\"").append(i == 0).append("\"><span class=\"material-symbols-rounded\" aria-hidden=\"true\">")
                        .append(tabs[i][1]).append("</span><span>").append(tabs[i][2]).append("</span></button>");
            }
            if (items.length() > 0) {
                html.append("<div class=\"adp-psg\"><span class=\"adp-psh\">").append(group).append("</span>").append(items).append("</div>");
            }
        }
        html.append("</nav><div class=\"adp-ps-main\">");
        // Inline result of a failed save (validation errors stay visible next to the tabs instead of a toast only).
        html.append("<div id=\"ps-save-error\" role=\"alert\" hidden></div>");
        html.append("<div data-ps-panel=\"features\">").append(SettingsPage.featureControlPanel(canWrite)).append("</div>");
        html.append("<form method=\"post\" action=\"/action\" id=\"plugin-settings-form\" style=\"display:flex;flex-direction:column;gap:16px;margin:0\">")
                .append(M3.hidden("action", "save_plugin_settings"));

        html.append("<div data-ps-panel=\"general\" hidden>").append(M3.section("tune", "Connection", null,
                "<div style=\"display:grid;grid-template-columns:repeat(auto-fit,minmax(min(200px,100%),1fr));gap:20px 12px;margin-top:8px\">"
                        + fieldWithHint("Web port", "<input type=\"number\" name=\"web_port\" value=\"" + currentPort + "\" min=\"1\" max=\"65535\"" + ro + ">", "Changing the port requires a server restart.", true)
                        + fieldWithHint("Max backups", "<input type=\"number\" name=\"max_backups\" value=\"" + maxBackups + "\" min=\"1\" max=\"100\"" + ro + ">", "Older restore points are pruned automatically.", false)
                        + fieldWithHint("Server IP / host", "<input id=\"server-ip-input\" type=\"text\" name=\"server_ip\" value=\"" + escapeHtml(serverIp) + "\" placeholder=\"play.example.com\" autocomplete=\"off\"" + ro + ">", "Kept for the IP-based setup and bridge path.", false)
                        + fieldWithHint("Panel URL", "<input id=\"panel-url-input\" type=\"text\" name=\"panel_url\" value=\"" + escapeHtml(panelUrl) + "\" placeholder=\"https://panel.example.com\" autocomplete=\"off\"" + ro + ">", "Browser-facing URL. Required when SSL is enabled.", false)
                        + "<div style=\"grid-column:1/-1\">" + fieldWithHint("Public report URL", "<input type=\"url\" name=\"report_url\" value=\"" + escapeHtml(reportUrl) + "\" placeholder=\"https://paper.example.com\" autocomplete=\"off\"" + ro + ">", "Optional. Must point to this " + HtmlTemplate.PLUGIN_WORD.toLowerCase(Locale.ROOT) + " dashboard, never NeoDash.", false) + "</div>"
                        + "</div>"
                        + toggleRow("Use SSL public URL", "NeoDash SSO and setup links use the Panel URL without the raw IP port.", "ssl_enabled", "ssl-enabled-toggle", sslEnabled, canWrite))).append("</div>");

        html.append("<div data-ps-panel=\"bridge\" hidden>").append(M3.section("hub", "NeoBridge", bridgeEnabled ? M3.chip("Enabled", "ok") : M3.chip("Off", "neutral"),
                (canWrite && !canBridge ? M3.banner("lock", "Only the main admin can change these settings.", "info") : "")
                        + toggleRow("Bridge enabled", "Lets a NeoDash master manage this server.", "bridge_enabled", null, bridgeEnabled, canBridge)
                        + "<div style=\"display:flex;flex-direction:column;gap:20px;margin-top:8px\">"
                        + "<div style=\"position:relative\">" + M3.field("Bridge secret", "<input id=\"bridge-secret-input\" type=\"password\" name=\"bridge_secret\" value=\"" + escapeHtml(bridgeSecret) + "\" placeholder=\"Unchanged (enter a new secret to replace it)\" autocomplete=\"off\"" + roBridge + ">", null)
                        + "<button type=\"button\" id=\"bridge-secret-toggle\" aria-label=\"Show secret\"" + (canBridge ? "" : " disabled") + " style=\"position:absolute;right:6px;top:6px;width:40px;height:40px;border-radius:20px;border:0;background:transparent;color:var(--onv);display:grid;place-items:center;cursor:pointer\" style-hover=\"background:var(--sch)\"><span id=\"bridge-secret-eye\" class=\"material-symbols-rounded\" style=\"font-size:20px\">visibility</span></button></div>"
                        + fieldWithHint("NeoDash master URL", "<input type=\"text\" name=\"bridge_master_url\" value=\"" + escapeHtml(bridgeMasterUrl) + "\" placeholder=\"https://neodash.example.com\" autocomplete=\"off\"" + roBridge + ">", "Used for the drawer's “Back to NeoDash” button on SSO accounts.", false)
                        + "</div>")).append("</div>");

        html.append("<div data-ps-panel=\"webhooks\" hidden>").append(M3.section("webhook", "Discord webhooks", M3.chip(webhooks.size() + " configured", webhooks.isEmpty() ? "neutral" : "ok").replaceFirst("^<span ", "<span id=\"wh-count\" ")
                        + (canWrite ? M3.button("tonal", "add", "Add webhook", "type=\"button\" id=\"add-webhook-btn\"") : ""),
                "<div id=\"webhook-list\" style=\"display:flex;flex-direction:column;gap:8px\">" + webhookRows + "</div>"
                        + "<div id=\"webhook-empty\"" + (webhooks.isEmpty() ? "" : " hidden") + ">" + M3.empty("webhook", "No webhooks yet", canWrite ? "Add a Discord webhook to deliver audit, chat and lifecycle events." : null) + "</div>"))
                .append("</div>");

        html.append("<div data-i18n-skip-form data-ps-panel=\"language\" hidden>").append(M3.section("language", "Language", null,
                "<div style=\"max-width:360px;margin-top:8px\">" + M3.field("UI language", "<select id=\"ui-language-select\" data-i18n-skip>" + I18n.optionsHtml(HtmlTemplate.currentUiLanguagePreference()) + "</select>", null) + "</div>"
                        + "<div style=\"font-size:12px;color:var(--onv)\">Choose the display language for the admin panel. Saved to your user account.</div>"))
                .append("</div>");

        if (canWrite) {
            html.append("<div class=\"m3-savebar\" data-ps-save hidden style=\"position:sticky;bottom:16px;display:flex;justify-content:flex-end;z-index:5;pointer-events:none\"><div style=\"pointer-events:auto;box-shadow:0 6px 20px rgba(0,0,0,.3);border-radius:16px\">")
                    .append(M3.button("filled", "save", "Save settings", "id=\"plugin-settings-save\"")).append("</div></div>");
        }
        html.append("</form>").append(FeatureUi.settingsPanels()).append("</div></div></div>");
        html.append(webhookScript(canWrite)).append(sslScript(canWrite));
        html.append("<script>(function(){var tabs=[].slice.call(document.querySelectorAll('[data-ps-tab]')),panels=[].slice.call(document.querySelectorAll('[data-ps-panel]')),save=document.querySelector('[data-ps-save]');\n")
                .append("function seg(i,n,on){return on||n===1?'20px':(i===0?'20px 6px 6px 20px':i===n-1?'6px 20px 20px 6px':'6px');}\n")
                .append("function show(id,anim){if(!tabs.some(function(t){return t.dataset.psTab===id;}))id='features';tabs.forEach(function(t,i){var on=t.dataset.psTab===id;t.setAttribute('aria-selected',String(on));t.style.borderRadius=seg(i,tabs.length,on);t.style.background=on?'var(--p)':'var(--sch)';t.style.color=on?'var(--op)':'var(--onv)';});\n")
                .append(" panels.forEach(function(p){var on=p.dataset.psPanel===id;p.hidden=!on;if(on&&anim)m3.panelIn(p);});\n")
                .append(" if(save)save.hidden=['general','bridge','webhooks'].indexOf(id)<0;try{history.replaceState(history.state,'',location.pathname+location.search+(id==='features'?'':'#'+id));}catch(_){}}\n")
                .append("tabs.forEach(function(t){t.id='ps-tab-'+t.dataset.psTab;t.setAttribute('aria-controls','ps-panel-'+t.dataset.psTab);t.addEventListener('click',function(){show(t.dataset.psTab,true);});});panels.forEach(function(p){p.id='ps-panel-'+p.dataset.psPanel;p.setAttribute('role','tabpanel');p.setAttribute('aria-labelledby','ps-tab-'+p.dataset.psPanel);});show((location.hash||'').replace('#',''),false);\n")
                // A required or malformed field in a hidden tab would block the submit without any visible hint: open its tab,
                // focus it and say what is wrong (applies to the core form and to every module form in the panels).
                .append("var pf=document.getElementById('plugin-settings-form');if(pf)pf.__psShow=show;var root=tabs.length?tabs[0].closest('[data-screen-label]'):null,told=0;\n")
                .append("if(root)root.addEventListener('invalid',function(e){var c=e.target,p=c&&c.closest?c.closest('[data-ps-panel]'):null;if(p&&p.hidden)show(p.dataset.psPanel,false);if(told)return;told=1;\n")
                .append(" setTimeout(function(){told=0;try{c.focus();}catch(_){}var lab=c.getAttribute('aria-label')||'';var f=c.closest('label,.m3-field');if(!lab&&f){var t=f.querySelector('span,legend,div');lab=t?t.textContent.trim():'';}m3.toast((lab?lab+': ':'')+(c.validationMessage||'Check this field'),{error:true});},0);},true);})();</script>");
        html.append("<script>(function(){var sel=document.getElementById('ui-language-select');if(!sel)return;sel.addEventListener('change',function(){fetch(m3.url('/api/ui-language'),{method:'POST',headers:{'Content-Type':'application/x-www-form-urlencoded'},credentials:'same-origin',body:'language='+encodeURIComponent(sel.value)})\n")
                .append(".then(function(r){return r.json().catch(function(){return{success:r.ok};});}).then(function(j){if(j&&j.success){m3.toast('Language preference saved');setTimeout(function(){location.reload();},350);}else m3.toast('Failed to save language preference',{error:true});}).catch(function(){m3.toast('Failed to save language preference',{error:true});});});})();</script>");
        return HtmlTemplate.page(HtmlTemplate.PLUGIN_WORD + " Settings", "/plugin-settings", html.toString());
    }

    private static String fieldWithHint(String label, String control, String hint, boolean warn) {
        return "<div style=\"min-width:0\">" + M3.field(label, control, null) + "<div style=\"font-size:12px;line-height:16px;padding:4px 16px 0;color:" + (warn ? "var(--warn)" : "var(--onv)") + "\">" + escapeHtml(hint) + "</div></div>";
    }

    private static String toggleRow(String title, String sub, String name, String id, boolean on, boolean canWrite) {
        return "<div style=\"display:flex;align-items:center;gap:12px;padding:12px 14px;border-radius:20px;background:var(--bg)\"><div style=\"flex:1;min-width:0\"><div style=\"font-weight:600\">" + escapeHtml(title)
                + "</div><div style=\"font-size:12px;color:var(--onv)\">" + escapeHtml(sub) + "</div></div><input type=\"checkbox\" name=\"" + name + "\"" + (id == null ? "" : " id=\"" + id + "\"") + " hidden" + (on ? " checked" : "") + ">"
                + M3.switchButton(on, title, canWrite ? "data-check-switch data-m3-manual" : "disabled", false) + "</div>";
    }

    /** 1-based label number for a webhook row; the "__I__" template row used by the add button has none. */
    private static String rowNumber(String index) {
        return index != null && index.matches("\\d{1,6}") ? String.valueOf(Integer.parseInt(index) + 1) : "";
    }

    private static String webhookRow(String index, String url, List<String> events, boolean canWrite) {
        StringBuilder row = new StringBuilder("<div data-wh-row style=\"background:var(--bg);border-radius:24px;padding:14px;display:flex;flex-direction:column;gap:12px;animation:m3pop .35s var(--exp) both\">")
                .append("<div style=\"display:flex;align-items:center;gap:8px\"><span class=\"material-symbols-rounded\" style=\"color:var(--p);padding:0 4px\">link</span>")
                .append("<input type=\"text\" aria-label=\"Discord webhook URL ").append(rowNumber(index)).append("\" name=\"wh_url_").append(index).append("\" value=\"").append(escapeHtml(url)).append("\" placeholder=\"")
                .append(canWrite ? "https://discord.com/api/webhooks/…" : "Configured webhook (hidden)").append("\"").append(canWrite ? "" : " readonly")
                .append(" autocomplete=\"off\" spellcheck=\"false\" style=\"flex:1;min-width:0;height:48px;border-radius:24px;border:1px solid var(--ol);background:transparent;padding:0 16px;color:var(--on);font:13px 'JetBrains Mono',monospace;outline:none;box-shadow:none\" style-focus=\"border-color:var(--p)\">");
        if (canWrite) {
            row.append("<button type=\"button\" data-wh-remove aria-label=\"Remove webhook\" style=\"width:40px;height:40px;border-radius:20px;border:0;background:transparent;color:var(--onv);display:grid;place-items:center;cursor:pointer;flex:none\" style-hover=\"background:var(--ec);color:var(--oec)\"><span class=\"material-symbols-rounded\" style=\"font-size:20px\">delete</span></button>");
        }
        row.append("</div><div style=\"display:flex;flex-wrap:wrap;gap:8px\">");
        for (String evt : DiscordWebhookManager.ALL_EVENTS) {
            boolean checked = events.contains(evt);
            row.append("<label class=\"m3-fchip\"><input type=\"checkbox\" name=\"wh_evt_").append(index).append("_").append(evt).append("\" hidden")
                    .append(checked ? " checked" : "").append(canWrite ? "" : " disabled").append("><span class=\"material-symbols-rounded m3-fchip-check\">check</span>")
                    .append(eventLabel(evt)).append("</label>");
        }
        return row.append("</div></div>").toString();
    }

    private static String webhookScript(boolean canWrite) {
        if (!canWrite) return "";
        return "<script>(function(){var form=document.getElementById('plugin-settings-form'),list=document.getElementById('webhook-list'),empty=document.getElementById('webhook-empty');if(!form)return;\n"
                + "var whIdx=list.querySelectorAll('[data-wh-row]').length,tpl=" + M3.json(webhookRow("__I__", "", List.of(), true)) + ";\n"
                + "var errBox=document.getElementById('ps-save-error'),errTpl=" + M3.json(M3.banner("error", "__MSG__", "err")) + ";\n"
                // A validation error from the server is shown inline and its tab is opened; nothing is submitted a second time.
                + "function psErr(msg){if(!errBox)return;if(!msg){errBox.hidden=true;errBox.innerHTML='';return;}errBox.innerHTML=errTpl.split('__MSG__').join(m3.esc(String(msg).replace(/^Error:\\s*/,'')));errBox.hidden=false;\n"
                + " var tab=/webhook/i.test(msg)?'webhooks':/bridge|neodash/i.test(msg)?'bridge':'general';if(form.__psShow)form.__psShow(tab,false);try{errBox.scrollIntoView({block:'nearest'});}catch(_){}}\n"
                + "function sync(){var n=list.querySelectorAll('[data-wh-row]').length;empty.hidden=n>0;var c=document.getElementById('wh-count');if(c)c.textContent=n+' configured';}\n"
                + "var add=document.getElementById('add-webhook-btn');if(add)add.addEventListener('click',function(){var w=document.createElement('div');w.innerHTML=tpl.split('__I__').join(String(whIdx++));var row=w.firstChild;list.appendChild(row);sync();row.querySelector('input[type=text]').focus();});\n"
                + "list.addEventListener('click',function(e){var b=e.target.closest('[data-wh-remove]');if(!b)return;var row=b.closest('[data-wh-row]');row.style.animation='m3popOut .2s forwards';setTimeout(function(){row.remove();sync();},200);});\n"
                + "form.addEventListener('click',function(e){var sw=e.target.closest('[data-check-switch]');if(!sw)return;var box=sw.previousElementSibling;box.checked=!box.checked;sw.classList.toggle('is-on',box.checked);sw.setAttribute('aria-checked',String(box.checked));box.dispatchEvent(new Event('change'));});\n"
                + "var eye=document.getElementById('bridge-secret-toggle');if(eye)eye.addEventListener('click',function(){var input=document.getElementById('bridge-secret-input'),icon=document.getElementById('bridge-secret-eye');var showing=input.type==='text';input.type=showing?'password':'text';icon.textContent=showing?'visibility':'visibility_off';eye.setAttribute('aria-pressed',String(!showing));});\n"
                + "form.addEventListener('submit',function(e){e.preventDefault();var rows=list.querySelectorAll('[data-wh-row]'),hiddenBox=document.getElementById('wh-hidden-fields');if(!hiddenBox){hiddenBox=document.createElement('div');hiddenBox.id='wh-hidden-fields';form.appendChild(hiddenBox);}\n"
                + " hiddenBox.innerHTML='<input type=\"hidden\" name=\"wh_count\" value=\"'+rows.length+'\">';var btn=document.getElementById('plugin-settings-save');m3.busy(btn,true);var fd=new FormData(form);fd.delete('action');var payload=new URLSearchParams();fd.forEach(function(v,k){payload.append(k,v);});\n"
                + " fetch(m3.url('/api/settings'),{method:'POST',headers:{'Content-Type':'application/x-www-form-urlencoded; charset=UTF-8'},credentials:'same-origin',body:payload.toString()}).then(function(r){return r.json().catch(function(){return null;}).then(function(j){if(!r.ok||!j||j.success!==true){var ex=new Error((j&&j.error)||'Save failed');ex.server=!!(j&&j.error);throw ex;}});})\n"
                + " .then(function(){psErr('');m3.toast('Settings saved');}).catch(function(err){if(err&&err.server){psErr(err.message);m3.toast(err.message,{error:true});return;}\n"
                + "  m3.toast('Failed to save settings',{error:true});var tab=document.createElement('input');tab.type='hidden';tab.name='ps_tab';tab.value=(location.hash||'').replace('#','');hiddenBox.appendChild(tab);form.setAttribute('data-m3-full','');HTMLFormElement.prototype.submit.call(form);}).then(function(){m3.busy(btn,false);});});\n"
                + "})();</script>";
    }

    private static String sslScript(boolean canWrite) {
        if (!canWrite) return "";
        return "<script>(function(){var ssl=document.getElementById('ssl-enabled-toggle'),serverIp=document.getElementById('server-ip-input'),panelUrl=document.getElementById('panel-url-input');if(!ssl||!serverIp||!panelUrl)return;\n"
                + "var reportUrl=document.querySelector('input[name=\"report_url\"]');\n"
                // The server also needs the public report URL with SSL on; mark it so the browser says so before the save.
                + "function sync(){serverIp.required=ssl.checked;panelUrl.required=ssl.checked;if(reportUrl)reportUrl.required=ssl.checked;}ssl.addEventListener('change',sync);sync();})();</script>";
    }

    private static String eventLabel(String event) {
        return switch (event) {
            case DiscordWebhookManager.EVENT_AUDIT -> "Audit logs";
            case DiscordWebhookManager.EVENT_CHAT -> "Player chat";
            case DiscordWebhookManager.EVENT_SERVER_START_STOP -> "Server start/stop";
            case DiscordWebhookManager.EVENT_CONSOLE_WARNINGS -> "Console warnings";
            case DiscordWebhookManager.EVENT_AUTOPILOT -> "Autopilot";
            case DiscordWebhookManager.EVENT_SECURITY -> "Security";
            default -> event;
        };
    }

    private static String escapeHtml(String text) {
        if (text == null) return "";
        return text.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;").replace("\"", "&quot;").replace("'", "&#39;");
    }
}
