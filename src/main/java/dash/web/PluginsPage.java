package dash.web;

import org.bukkit.Bukkit;
import org.bukkit.plugin.Plugin;

import dash.web.adp.AdpUi;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;

/** Installed plugins screen of the "Dash M3 Expressive v2" design. */
public class PluginsPage {

    /** Platform-neutral view of an installed plugin. */
    private record Item(String name, String version, String author, String description, boolean enabled, String jar,
                        boolean toggleable, String disabledNote, List<String> needs, List<String> optional, String update) {
    }

    private static List<Item> items() {
        List<Item> list = new ArrayList<>();
        Plugin[] plugins = Bukkit.getPluginManager().getPlugins();
        Arrays.sort(plugins, Comparator.comparing(p -> p.getName().toLowerCase(Locale.ROOT)));
        java.util.Map<String, String> updates = new java.util.HashMap<>();
        try {
            dash.update.UpdateService service = dash.update.UpdateService.current();
            if (service != null && service.discovery() != null) {
                for (dash.update.UpdateModels.Row row : service.discovery().rows()) {
                    if (row.status() == dash.update.UpdateModels.Status.UPDATE && row.latest() != null) {
                        updates.put(row.plugin().name().toLowerCase(Locale.ROOT), row.latest().versionNumber());
                    }
                }
            }
        } catch (RuntimeException ignored) {
            // the update hint is optional
        }
        for (Plugin plugin : plugins) {
            String description = plugin.getDescription().getDescription();
            List<String> authors = plugin.getDescription().getAuthors();
            boolean self = "Dash".equalsIgnoreCase(plugin.getName());
            list.add(new Item(plugin.getName(), plugin.getDescription().getVersion(),
                    authors == null || authors.isEmpty() ? "" : String.join(", ", authors),
                    description == null || description.isBlank() ? "No description available." : description.trim(),
                    plugin.isEnabled(), getPluginJarFileName(plugin), !self, "Disabled · re-enables on restart",
                    List.copyOf(plugin.getDescription().getDepend()), List.copyOf(plugin.getDescription().getSoftDepend()),
                    updates.get(plugin.getName().toLowerCase(Locale.ROOT))));
        }
        return list;
    }

    private static String depChips(String label, String icon, List<String> names, java.util.Set<String> running, String missingTone) {
        if (names.isEmpty()) {
            return "";
        }
        StringBuilder b = new StringBuilder("<div class=\"adp-pl-deps\"><span class=\"adp-pl-dl\">").append(M3.esc(label)).append("</span>");
        for (String n : names) {
            boolean ok = running.contains(n.toLowerCase(Locale.ROOT));
            b.append("<span class=\"adp-chip\" data-tone=\"").append(ok ? "ok" : missingTone).append("\"").append(ok ? "" : " title=\"Not installed or not running\"").append("><span class=\"material-symbols-rounded\">")
                    .append(ok ? icon : "link_off").append("</span><span>").append(M3.esc(n)).append("</span></span>");
        }
        return b.append("</div>").toString();
    }

    public static String render() {
        boolean canManage = HtmlTemplate.can("dash.web.plugins.manage");
        List<Item> items = items();
        int enabledCount = 0;
        int updateCount = 0;
        java.util.Set<String> running = new java.util.HashSet<>();
        for (Item item : items) {
            if (item.enabled()) {
                enabledCount++;
                running.add(item.name().toLowerCase(Locale.ROOT));
            }
            if (item.update() != null) {
                updateCount++;
            }
        }
        String word = HtmlTemplate.PLUGIN_WORD.toLowerCase(Locale.ROOT);
        String words = HtmlTemplate.PLUGINS_WORD.toLowerCase(Locale.ROOT);

        StringBuilder html = new StringBuilder(24_000);
        html.append(AdpUi.styles("adp-plugins.css")).append("<div class=\"adp\" data-screen-label=\"Plugins\">")
                .append(AdpUi.hero("primary", "extension", "Installed " + words,
                        M3.esc(enabledCount + " of " + items.size() + " " + words + " are running on this server."), null, null,
                        AdpUi.tile("check_circle", String.valueOf(enabledCount), "Enabled", null)
                                + AdpUi.tile("pause_circle", String.valueOf(items.size() - enabledCount), "Disabled", null)
                                + AdpUi.tile("system_update_alt", String.valueOf(updateCount), "Updates", null)))
                .append("<div class=\"adp-bar adp-pl-bar\">")
                .append(M3.segLinks(new String[][]{{"/plugins", "extension", "Installed"}, {"/plugin-browser", "travel_explore", "Discover"}}, "/plugins"))
                .append("<div class=\"adp-chips\" role=\"group\" aria-label=\"State\"><button type=\"button\" class=\"adp-fchip\" data-pf=\"all\" aria-pressed=\"true\">All</button>")
                .append("<button type=\"button\" class=\"adp-fchip\" data-pf=\"on\" aria-pressed=\"false\">Enabled</button><button type=\"button\" class=\"adp-fchip\" data-pf=\"off\" aria-pressed=\"false\">Disabled</button>")
                .append(updateCount > 0 ? "<button type=\"button\" class=\"adp-fchip\" data-pf=\"update\" aria-pressed=\"false\">Updates</button>" : "").append("</div>")
                .append("<span class=\"adp-grow\"></span>")
                .append("<label class=\"adp-search\">").append(AdpUi.icon("search")).append("<input id=\"pg-q\" type=\"search\" autocomplete=\"off\" aria-label=\"Search ").append(words).append("\" placeholder=\"Search ").append(words).append("…\"></label>");
        if (canManage) {
            html.append("<label class=\"adp-btn m3b\" data-kind=\"filled\">").append(AdpUi.icon("upload")).append("<input id=\"plugin-upload\" type=\"file\" accept=\".jar\" class=\"m3-sr-focus\"><span>Upload ").append(word).append("</span></label>");
        }
        html.append("</div><div id=\"pg-grid\" class=\"adp-pl-grid\">");
        for (int i = 0; i < items.size(); i++) {
            Item p = items.get(i);
            boolean on = p.enabled();
            String safe = M3.esc(p.name());
            String state = p.update() != null ? "update" : on ? "on" : "off";
            html.append("<article class=\"adp-pl\" data-on=\"").append(on ? "1" : "0").append("\" data-update=\"").append(p.update() != null ? "1" : "0")
                    .append("\" data-pg=\"").append(M3.esc((p.name() + " " + p.description()).toLowerCase(Locale.ROOT))).append("\">")
                    .append("<div class=\"adp-pl-head\">").append(M3.shapeIcon(i + 1, 52, on ? "var(--okc)" : "var(--ec)", on ? "var(--onokc)" : "var(--oec)", "extension", 0, true))
                    .append("<div class=\"adp-pl-t\"><h2>").append(safe).append("</h2><div class=\"adp-pl-sub\"><code>v").append(M3.esc(p.version())).append("</code><span>")
                    .append(p.author().isEmpty() ? "Unknown author" : "by " + M3.esc(p.author())).append("</span></div></div></div>")
                    .append("<div class=\"adp-pl-chips\">").append(AdpUi.chip(on ? "Enabled" : "Disabled", on ? "ok" : "neutral", on ? "check_circle" : "pause_circle"));
            if (p.update() != null) {
                html.append("<a href=\"/plugin-updates\" class=\"adp-chip\" data-tone=\"warn\"><span class=\"material-symbols-rounded\">system_update_alt</span><span>Update to ").append(M3.esc(p.update())).append("</span></a>");
            }
            if (!p.toggleable()) {
                html.append(AdpUi.chip("Required by this panel", "info", "lock"));
            }
            html.append("</div><p class=\"adp-pl-d\">").append(M3.esc(shorten(p.description(), 160))).append("</p>")
                    .append(depChips("Needs", "link", p.needs(), running, "err")).append(depChips("Works with", "add_link", p.optional(), running, ""))
                    .append("<div class=\"adp-pl-foot\">");
            if (canManage && p.toggleable()) {
                html.append("<label class=\"adp-pl-sw\">").append(M3.actionForm(on ? "plugin_disable" : "plugin_enable", "data-toast=\"" + safe + (on ? " disabled" : " enabled") + "\"",
                        M3.switchButton(on, "Toggle " + p.name(), "data-m3-nobusy", true), "plugin", p.name())).append("<span>").append(on ? "Running" : M3.esc(p.disabledNote())).append("</span></label>");
            } else {
                html.append("<span class=\"adp-pl-sw\">").append(M3.switchButton(on, p.toggleable() ? "Toggle " + p.name() : p.name() + " cannot be disabled from its own panel", "disabled", false))
                        .append("<span>").append(on ? "Running" : M3.esc(p.disabledNote())).append("</span></span>");
            }
            html.append("<span class=\"adp-grow\"></span>");
            if (canManage && p.jar() != null && !p.jar().isBlank()) {
                html.append(M3.actionForm("plugin_delete", M3.confirm("delete", "Delete " + p.name() + "?",
                                "The " + word + " jar is removed from /" + words + ". A restart is required to unload it.", "Delete file", true)
                                + " data-toast=\"" + safe + " jar deleted — restart to apply\"",
                        "<button type=\"submit\" class=\"adp-ico\" data-tone=\"err\" title=\"Delete file\" aria-label=\"Delete file of " + safe + "\" data-m3-nobusy>" + AdpUi.icon("delete") + "</button>",
                        "plugin", p.name(), "plugin_file", p.jar()));
            }
            html.append("</div></article>");
        }
        html.append("</div><div id=\"pg-empty\" role=\"status\" hidden>").append(AdpUi.empty("search_off", "Nothing matches", "Try another name or clear the filter.", null)).append("</div></div>");
        html.append("<script>(function(){var q=document.getElementById('pg-q'),empty=document.getElementById('pg-empty'),mode='all';\n")
                .append("try{var init=new URLSearchParams(location.search).get('q');if(init)q.value=init;}catch(_){}\n")
                .append("function apply(){var t=q.value.trim().toLowerCase(),n=0;[].forEach.call(document.querySelectorAll('#pg-grid>[data-pg]'),function(c){var st=mode==='all'||(mode==='on'&&c.dataset.on==='1')||(mode==='off'&&c.dataset.on==='0')||(mode==='update'&&c.dataset.update==='1');var m=st&&(!t||c.getAttribute('data-pg').indexOf(t)>=0),was=c.style.display==='none';c.style.display=m?'':'none';if(m){n++;if(was&&c.animate&&!m3.reduced())c.animate([{opacity:0,transform:'translateY(8px)'},{opacity:1,transform:'none'}],{duration:200,easing:m3.STD});}});empty.hidden=!!n;}\n")
                .append("[].forEach.call(document.querySelectorAll('[data-pf]'),function(b){b.addEventListener('click',function(){mode=b.dataset.pf;[].forEach.call(document.querySelectorAll('[data-pf]'),function(x){x.setAttribute('aria-pressed',String(x===b));});apply();});});\n")
                .append("q.addEventListener('input',apply);apply();\n");
        if (canManage) {
            html.append("var up=document.getElementById('plugin-upload');up.addEventListener('change',function(){var f=up.files[0];up.value='';if(!f)return;if(!/\\.jar$/i.test(f.name)){m3.toast('Only .jar files can be installed',{error:true});return;}\n")
                    .append("var fd=new FormData();fd.append('file',f);m3.routing(true);fetch('/api/upload/plugin',{method:'POST',body:fd,credentials:'same-origin'}).then(function(r){return r.json();}).then(function(d){m3.routing(false);if(d.success){m3.toast(f.name+' installed — restart to load it');m3.reload();}else m3.toast('Install failed: '+(d.error||'unknown error'),{error:true});}).catch(function(){m3.routing(false);m3.toast('Install failed. Please try again.',{error:true});});});\n");
        }
        html.append("})();</script>");
        return HtmlTemplate.page(HtmlTemplate.PLUGINS_WORD, "/plugins", html.toString());
    }

    private static String shorten(String text, int max) {
        return text.length() <= max ? text : text.substring(0, max - 1).trim() + "…";
    }

    private static String getPluginJarFileName(Plugin plugin) {
        try {
            java.net.URL url = plugin.getClass().getProtectionDomain().getCodeSource().getLocation();
            if (url == null) {
                return null;
            }
            java.io.File f = new java.io.File(url.toURI());
            if (!f.isFile()) {
                return null;
            }
            return f.getName();
        } catch (Exception ignored) {
            return null;
        }
    }
}
