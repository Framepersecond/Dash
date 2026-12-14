package dash.web;

import org.bukkit.Bukkit;
import org.bukkit.plugin.Plugin;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;

/** Installed plugins screen of the "Dash M3 Expressive v2" design. */
public class PluginsPage {

    /** Platform-neutral view of an installed plugin. */
    private record Item(String name, String version, String author, String description, boolean enabled, String jar,
                        boolean toggleable, String disabledNote) {
    }

    private static List<Item> items() {
        List<Item> list = new ArrayList<>();
        Plugin[] plugins = Bukkit.getPluginManager().getPlugins();
        Arrays.sort(plugins, Comparator.comparing(p -> p.getName().toLowerCase(Locale.ROOT)));
        for (Plugin plugin : plugins) {
            String description = plugin.getDescription().getDescription();
            List<String> authors = plugin.getDescription().getAuthors();
            boolean self = "Dash".equalsIgnoreCase(plugin.getName());
            list.add(new Item(plugin.getName(), plugin.getDescription().getVersion(),
                    authors == null || authors.isEmpty() ? "" : String.join(", ", authors),
                    description == null || description.isBlank() ? "No description available." : description.trim(),
                    plugin.isEnabled(), getPluginJarFileName(plugin), !self, "Disabled · re-enables on restart"));
        }
        return list;
    }

    public static String render() {
        boolean canManage = HtmlTemplate.can("dash.web.plugins.manage");
        List<Item> items = items();
        int enabledCount = 0;
        for (Item item : items) if (item.enabled()) enabledCount++;
        String word = HtmlTemplate.PLUGIN_WORD.toLowerCase(Locale.ROOT);
        String words = HtmlTemplate.PLUGINS_WORD.toLowerCase(Locale.ROOT);

        StringBuilder html = new StringBuilder(20_000);
        html.append("<div data-screen-label=\"Plugins\" style=\"display:flex;flex-direction:column;gap:16px\">")
                .append("<div style=\"display:flex;align-items:center;gap:8px;flex-wrap:wrap\">")
                .append(M3.segLinks(new String[][]{{"/plugins", "extension", "Installed"}, {"/plugin-browser", "travel_explore", "Discover"}}, "/plugins"))
                .append("<span style=\"flex:1\"></span>")
                .append(M3.chip(enabledCount + "/" + items.size() + " enabled", "ok"))
                .append("<label class=\"m3-grow-m\" style=\"display:flex;align-items:center;gap:8px;height:48px;padding:0 16px;border-radius:24px;border:1px solid var(--ol);flex:1 1 220px;max-width:320px;min-width:0;color:var(--onv);box-sizing:border-box\"><span class=\"material-symbols-rounded\" aria-hidden=\"true\" style=\"font-size:20px\">search</span>")
                .append("<input id=\"pg-q\" type=\"search\" autocomplete=\"off\" aria-label=\"Search ").append(words).append("\" placeholder=\"Search ").append(words).append("…\" style=\"border:0;background:none;outline:none;color:var(--on);font-size:15px;flex:1;min-width:0;padding:0;box-shadow:none\"></label>");
        if (canManage) {
            html.append("<label class=\"m3b m3-grow-m\" style=\"height:48px;padding:0 20px;justify-content:center;border:0;border-radius:16px;background:var(--pc);color:var(--opc);font-size:15px;font-weight:600;display:flex;align-items:center;gap:8px;cursor:pointer;white-space:nowrap\" style-hover=\"border-radius:24px\"><input type=\"file\" id=\"plugin-upload\" accept=\".jar\" class=\"m3-sr-focus\"><span class=\"material-symbols-rounded\" aria-hidden=\"true\">upload</span>Upload ")
                    .append(word).append("</label>");
        }
        html.append("</div><div id=\"pg-grid\" style=\"display:grid;grid-template-columns:repeat(auto-fill,minmax(min(300px,100%),1fr));gap:12px\">");
        for (int i = 0; i < items.size(); i++) {
            Item p = items.get(i);
            boolean on = p.enabled();
            String safe = M3.esc(p.name());
            html.append("<article data-pg=\"").append(M3.esc((p.name() + " " + p.description()).toLowerCase(Locale.ROOT)))
                    .append("\" style=\"background:var(--scl);border-radius:28px;padding:18px;display:flex;flex-direction:column;gap:12px;opacity:").append(on ? "1" : ".78").append(";transition:opacity .2s\">")
                    .append("<div style=\"display:flex;align-items:flex-start;gap:14px\">")
                    .append(M3.shapeIcon(i + 1, 48, on ? "var(--okc)" : "var(--ec)", on ? "var(--onokc)" : "var(--oec)", "extension", 0, true))
                    .append("<div style=\"flex:1;min-width:0\"><div style=\"display:flex;align-items:center;gap:8px;flex-wrap:wrap\"><h2 style=\"margin:0;font-size:17px;line-height:24px;font-weight:650;overflow-wrap:anywhere\">").append(safe)
                    .append("</h2><span style=\"height:22px;padding:0 8px;border-radius:8px;background:var(--sch);color:var(--onv);font:500 12px/22px 'JetBrains Mono',monospace;max-width:100%;overflow:hidden;text-overflow:ellipsis;white-space:nowrap\">v")
                    .append(M3.esc(p.version())).append("</span></div><div style=\"font-size:13px;color:var(--onv)\">").append(p.author().isEmpty() ? "Unknown author" : "by " + M3.esc(p.author())).append("</div></div>");
            if (canManage && p.toggleable()) {
                html.append(M3.actionForm(on ? "plugin_disable" : "plugin_enable", "data-toast=\"" + safe + (on ? " disabled" : " enabled") + "\"",
                        M3.switchButton(on, "Toggle " + p.name(), "data-m3-nobusy", true), "plugin", p.name()));
            } else {
                html.append(M3.switchButton(on, p.toggleable() ? "Toggle " + p.name() : p.name() + " cannot be disabled from its own panel", "disabled", false));
            }
            html.append("</div><p style=\"margin:0;font-size:14px;line-height:20px;color:var(--onv);text-wrap:pretty;overflow-wrap:anywhere\">").append(M3.esc(shorten(p.description(), 160))).append("</p>")
                    .append("<div style=\"display:flex;align-items:center;gap:8px;margin-top:auto\"><span style=\"font-size:12px;font-weight:600;color:").append(on ? "var(--ok)" : "var(--e)").append("\">")
                    .append(on ? "Enabled" : M3.esc(p.disabledNote())).append("</span>").append(p.toggleable() ? "" : "<span style=\"font-size:12px;color:var(--onv)\">· Required by this panel</span>").append("<span style=\"flex:1\"></span>");
            if (canManage && p.jar() != null && !p.jar().isBlank()) {
                html.append(M3.actionForm("plugin_delete", M3.confirm("delete", "Delete " + p.name() + "?",
                                "The " + word + " jar is removed from /" + words + ". A restart is required to unload it.", "Delete file", true)
                                + " data-toast=\"" + safe + " jar deleted — restart to apply\"",
                        "<button type=\"submit\" style=\"height:48px;padding:0 16px;border:0;border-radius:24px;background:transparent;color:var(--e);font-size:13px;font-weight:600;display:flex;align-items:center;gap:6px;cursor:pointer\" style-hover=\"background:var(--ec);color:var(--oec)\"><span class=\"material-symbols-rounded\" aria-hidden=\"true\" style=\"font-size:18px\">delete</span>Delete file</button>",
                        "plugin", p.name(), "plugin_file", p.jar()));
            }
            html.append("</div></article>");
        }
        html.append("</div><div id=\"pg-empty\" role=\"status\" style=\"display:none;padding:48px;text-align:center;color:var(--onv);background:var(--scl);border-radius:28px\"></div></div>");
        html.append("<script>(function(){var q=document.getElementById('pg-q'),empty=document.getElementById('pg-empty');\n")
                .append("try{var init=new URLSearchParams(location.search).get('q');if(init)q.value=init;}catch(_){}\n")
                .append("function apply(){var t=q.value.trim().toLowerCase(),n=0;[].forEach.call(document.querySelectorAll('#pg-grid>[data-pg]'),function(c){var m=!t||c.getAttribute('data-pg').indexOf(t)>=0,was=c.style.display==='none';c.style.display=m?'':'none';if(m){n++;if(was&&c.animate&&!m3.reduced())c.animate([{opacity:0,transform:'translateY(8px)'},{opacity:1,transform:'none'}],{duration:200,easing:m3.STD});}});empty.style.display=n?'none':'block';empty.textContent='No ")
                .append(words).append(" match \\u201c'+q.value.trim()+'\\u201d.';}\n")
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
