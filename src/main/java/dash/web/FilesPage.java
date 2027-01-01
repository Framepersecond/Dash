package dash.web;

import org.bukkit.Bukkit;

import java.io.File;
import java.io.IOException;
import java.net.URLEncoder;
import java.nio.file.Files;
import java.nio.charset.StandardCharsets;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.Date;
import java.util.List;
import java.util.Locale;

/** File manager screen of the "Dash M3 Expressive v2" design, plus the text editor. */
public class FilesPage {

    private static final String[] EDITABLE_EXTENSIONS = {
            ".yml", ".yaml", ".properties", ".json", ".txt", ".log", ".conf", ".cfg", ".ini", ".toml",
            ".xml", ".mcmeta", ".md", ".csv", ".tsv", ".sh", ".bat", ".cmd", ".ps1", ".gradle",
            ".java", ".kt", ".kts", ".js", ".ts", ".html", ".css", ".sql"
    };

    private static File serverRoot() {
        return dash.Compat.serverRoot();
    }

    /** Dash's own folder (accounts, secrets, tokens) is never shown in the file manager, not even for reading. */
    private static boolean panelData(File file) {
        return dash.security.PanelFileGuard.isPanelData(dash.Dash.getInstance().getDataFolder(), file);
    }

    public static String render(String currentPath) {
        boolean canWriteFiles = HtmlTemplate.can("dash.web.files.write");
        File serverDir = serverRoot();
        if (currentPath == null) currentPath = "";
        currentPath = currentPath.replace('\\', '/');
        while (currentPath.startsWith("/")) currentPath = currentPath.substring(1);
        while (currentPath.endsWith("/")) currentPath = currentPath.substring(0, currentPath.length() - 1);
        File targetDir = new File(serverDir, currentPath);
        try {
            if (!targetDir.getCanonicalFile().toPath().startsWith(serverDir.getCanonicalFile().toPath()) || !targetDir.isDirectory() || panelData(targetDir)) {
                targetDir = serverDir;
                currentPath = "";
            }
        } catch (IOException e) {
            targetDir = serverDir;
            currentPath = "";
        }

        StringBuilder html = new StringBuilder(24_000);
        html.append("<div data-screen-label=\"Files\" style=\"display:flex;flex-direction:column;gap:16px\">")
                .append("<div style=\"display:flex;align-items:center;gap:8px;flex-wrap:wrap\"><div class=\"m3-grow-m\" style=\"display:flex;align-items:center;gap:4px;flex-wrap:wrap;flex:1;min-width:0\">");
        List<String[]> crumbs = new ArrayList<>();
        crumbs.add(new String[]{"server", "home", ""});
        if (!currentPath.isEmpty()) {
            StringBuilder acc = new StringBuilder();
            for (String part : currentPath.split("/")) {
                if (part.isEmpty()) continue;
                if (acc.length() > 0) acc.append('/');
                acc.append(part);
                crumbs.add(new String[]{part, "folder", acc.toString()});
            }
        }
        for (int i = 0; i < crumbs.size(); i++) {
            String[] c = crumbs.get(i);
            boolean last = i == crumbs.size() - 1;
            html.append("<a href=\"").append(c[2].isEmpty() ? "/files" : "/files?path=" + url(c[2])).append("\" class=\"m3b\" style=\"height:48px;padding:0 16px;border:0;border-radius:24px;background:")
                    .append(last ? "var(--sc2)" : "transparent").append(";color:").append(last ? "var(--osc2)" : "var(--onv)")
                    .append(";font-size:14px;font-weight:600;cursor:pointer;display:flex;align-items:center;gap:6px\"><span class=\"material-symbols-rounded\" style=\"font-size:18px\">")
                    .append(c[1]).append("</span><span").append(i > 0 ? " data-i18n-skip>" : ">").append(M3.esc(c[0])).append("</span></a>");
            if (!last) {
                html.append("<span class=\"material-symbols-rounded\" style=\"color:var(--ol);font-size:18px\">chevron_right</span>");
            }
        }
        html.append("</div>");
        if (canWriteFiles) {
            html.append("<label class=\"m3b m3-half-m\" style=\"height:48px;padding:0 18px;border:0;border-radius:24px;background:var(--sc2);color:var(--osc2);font-size:15px;font-weight:600;display:flex;align-items:center;gap:8px;cursor:pointer;position:relative;overflow:hidden;box-sizing:border-box\"><input type=\"file\" id=\"folder-upload\" webkitdirectory directory multiple class=\"m3-sr-focus\"><span class=\"material-symbols-rounded\" style=\"font-size:20px\">drive_folder_upload</span>Upload folder</label>")
                    .append("<label class=\"m3b m3-half-m\" style=\"height:48px;padding:0 20px;border:0;border-radius:16px;background:var(--p);color:var(--op);font-size:15px;font-weight:600;display:flex;align-items:center;gap:8px;cursor:pointer;position:relative;overflow:hidden;box-sizing:border-box\" style-hover=\"border-radius:24px\"><input type=\"file\" id=\"file-upload\" multiple class=\"m3-sr-focus\"><span class=\"material-symbols-rounded\" style=\"font-size:20px\">upload</span>Upload files</label>");
        }
        html.append("</div>");

        File[] files = targetDir.listFiles();
        List<File> entries = new ArrayList<>();
        if (files != null) {
            Arrays.sort(files, Comparator.comparing(File::isFile).thenComparing(f -> f.getName().toLowerCase(Locale.ROOT)));
            for (File f : files) {
                if (!f.getName().startsWith(".") && !panelData(f)) entries.add(f);
            }
        }
        html.append("<div id=\"files-grid\" style=\"display:").append(entries.isEmpty() ? "none" : "grid").append(";grid-template-columns:repeat(auto-fill,minmax(min(250px,100%),1fr));gap:8px\">");
        for (File file : entries) {
            String path = currentPath.isEmpty() ? file.getName() : currentPath + "/" + file.getName();
            html.append(tile(file, path, canWriteFiles));
        }
        html.append("</div>");
        html.append("<div id=\"files-empty\" style=\"padding:56px 24px;display:").append(entries.isEmpty() ? "flex" : "none")
                .append(";flex-direction:column;align-items:center;gap:12px;background:var(--scl);border-radius:32px;color:var(--onv);transition:background .2s\"><span class=\"material-symbols-rounded\" style=\"font-size:40px\">folder_off</span><div style=\"font-size:16px;font-weight:600;color:var(--on)\">This folder is empty</div><div>")
                .append(canWriteFiles ? "Drop files here or use Upload." : "You have read-only access to files.").append("</div></div>");
        html.append("</div>");
        html.append(script(currentPath, canWriteFiles));
        return HtmlTemplate.page("Files", "/files", html.toString());
    }

    private static String tile(File file, String path, boolean canWrite) {
        boolean dir = file.isDirectory();
        String name = file.getName();
        String lower = name.toLowerCase(Locale.ROOT);
        String icon, bg, fg;
        if (dir) {
            icon = "folder"; bg = "var(--sc2)"; fg = "var(--osc2)";
        } else if (lower.endsWith(".jar")) {
            icon = "deployed_code"; bg = "var(--tc)"; fg = "var(--otc)";
        } else if (isProtected(lower)) {
            icon = "lock"; bg = "var(--ec)"; fg = "var(--oec)";
        } else if (lower.matches(".*\\.(yml|yaml|properties|json|txt|md|toml|cfg|conf|ini|mcmeta|xml)$")) {
            icon = "description"; bg = "var(--sch)"; fg = "var(--onv)";
        } else if (lower.matches(".*\\.(zip|gz|tar|7z|rar)$")) {
            icon = "folder_zip"; bg = "var(--sch)"; fg = "var(--onv)";
        } else {
            icon = "article"; bg = "var(--sch)"; fg = "var(--onv)";
        }
        String meta;
        if (dir) {
            String[] kids = file.list();
            int n = kids == null ? 0 : kids.length;
            meta = n == 0 ? "Empty" : n + (n == 1 ? " item" : " items");
        } else {
            meta = formatSize(file.length()) + " · " + (isProtected(lower) ? "protected" : relativeTime(file.lastModified()));
        }
        String open = dir ? "/files?path=" + url(path) : isEditableFile(name) ? "/files/edit?path=" + url(path) : "/api/files/download?path=" + url(path);
        StringBuilder html = new StringBuilder(2_000);
        html.append("<div data-file-row data-open=\"").append(M3.esc(open)).append("\" data-dir=\"").append(dir).append("\" tabindex=\"0\" role=\"link\" aria-label=\"")
                .append(dir ? "Open folder " : isEditableFile(name) ? "Edit " : "Download ").append(M3.esc(name))
                .append("\" style=\"position:relative;z-index:0;display:flex;align-items:center;gap:12px;padding:10px 6px 10px 10px;border-radius:20px;background:var(--scl);cursor:pointer;transition:background .2s,border-radius .3s var(--std)\" style-hover=\"background:var(--sch);border-radius:28px\">")
                .append("<span style=\"width:44px;height:44px;border-radius:").append(dir ? "14px" : "50%").append(";background:").append(bg).append(";color:").append(fg)
                .append(";display:grid;place-items:center;flex:none\"><span class=\"material-symbols-rounded\" style=\"font-variation-settings:'FILL' 1\">").append(icon).append("</span></span>")
                .append("<div style=\"flex:1;min-width:0\"><div style=\"font-weight:600;white-space:nowrap;overflow:hidden;text-overflow:ellipsis\" data-i18n-skip title=\"").append(M3.esc(name)).append("\">")
                .append(M3.esc(name)).append("</div><div style=\"font-size:12px;line-height:16px;color:var(--onv)\">").append(M3.esc(meta)).append("</div></div>")
                .append("<button type=\"button\" data-file-more aria-label=\"More\" aria-haspopup=\"menu\" aria-expanded=\"false\" style=\"width:48px;height:48px;border-radius:24px;border:0;background:transparent;color:var(--onv);display:grid;place-items:center;cursor:pointer;flex:none\" style-hover=\"background:var(--schh)\"><span class=\"material-symbols-rounded\" style=\"font-size:20px\">more_vert</span></button>")
                .append("<template data-file-menu>");
        String item = "height:48px;border:0;border-radius:14px;background:transparent;color:%s;display:flex;align-items:center;gap:12px;padding:0 14px;font-size:14px;font-weight:500;cursor:pointer;text-align:left;text-decoration:none";
        if (canWrite && !isProtected(lower)) {
            html.append("<button type=\"button\" role=\"menuitem\" data-file-act=\"rename\" data-path=\"").append(M3.esc(path)).append("\" data-name=\"").append(M3.esc(name)).append("\" data-dir=\"").append(dir)
                    .append("\" style=\"").append(String.format(item, "var(--on)")).append("\" style-hover=\"background:var(--sch)\"><span class=\"material-symbols-rounded\" style=\"font-size:20px\">edit</span>Rename</button>");
        }
        html.append("<a href=\"/api/files/download?path=").append(url(path)).append("\" download role=\"menuitem\" class=\"m3b\" style=\"").append(String.format(item, "var(--on)"))
                .append("\" style-hover=\"background:var(--sch)\"><span class=\"material-symbols-rounded\" style=\"font-size:20px\">download</span>").append(dir ? "Download ZIP" : "Download").append("</a>");
        if (canWrite && !isProtected(lower)) {
            html.append("<button type=\"button\" role=\"menuitem\" data-file-act=\"delete\" data-path=\"").append(M3.esc(path)).append("\" data-name=\"").append(M3.esc(name)).append("\" data-dir=\"").append(dir)
                    .append("\" style=\"").append(String.format(item, "var(--e)")).append("\" style-hover=\"background:var(--sch)\"><span class=\"material-symbols-rounded\" style=\"font-size:20px\">delete</span>Delete</button>");
        }
        html.append("</template></div>");
        return html.toString();
    }

    private static String script(String currentPath, boolean canWrite) {
        return "<script>(function(){\n"
                + "var grid=document.getElementById('files-grid'),empty=document.getElementById('files-empty'),cur='" + escapeJs(currentPath) + "',menu=null;\n"
                + "function closeMenu(back){if(menu){var row=menu.parentNode,mm=menu,btn=row&&row.querySelector('[data-file-more]');menu=null;if(btn)btn.setAttribute('aria-expanded','false');if(m3.reduced()||!mm.animate){mm.remove();if(row)row.style.zIndex='0';}else{mm.animate([{opacity:1,transform:'none'},{opacity:0,transform:'scale(.95)'}],{duration:150,easing:'cubic-bezier(.3,0,1,1)',fill:'forwards'}).finished.then(function(){mm.remove();if(row)row.style.zIndex='0';},function(){mm.remove();});}if(back===true&&btn)btn.focus({preventScroll:true});}}\n"
                + "m3.pageOn('m3:escape',function(){closeMenu(true);});m3.pageOn('click',function(e){if(menu&&!menu.contains(e.target)&&!e.target.closest('[data-file-more]'))closeMenu();});\n"
                + "function post(p,msg){return m3.post(p).then(function(r){if(r.cancelled)return;if(!r.ok){m3.toast('Request failed. Please try again.');return;}m3.toast(r.msg||msg);m3.reload();});}\n"
                + "grid.addEventListener('click',function(e){var more=e.target.closest('[data-file-more]');var row=e.target.closest('[data-file-row]');if(!row)return;\n"
                + " if(more){e.stopPropagation();var open=menu&&menu.parentNode===row;closeMenu();if(open)return;var tpl=row.querySelector('template[data-file-menu]');\n"
                + "  menu=document.createElement('div');menu.setAttribute('role','menu');menu.style.cssText='position:absolute;right:6px;top:calc(100% - 6px);min-width:200px;background:var(--schh);border-radius:20px;padding:6px;box-shadow:0 10px 28px rgba(0,0,0,.3);display:flex;flex-direction:column;gap:2px;transform-origin:top right;animation:m3drop .2s cubic-bezier(.2,0,0,1);z-index:5';\n"
                + "  menu.innerHTML=tpl.innerHTML;row.appendChild(menu);row.style.zIndex='5';more.setAttribute('aria-expanded','true');var first=menu.querySelector('[role=menuitem]');if(first)first.focus({preventScroll:true});return;}\n"
                + " var act=e.target.closest('[data-file-act]');if(act){e.stopPropagation();var path=act.getAttribute('data-path'),name=act.getAttribute('data-name'),dir=act.getAttribute('data-dir')==='true';closeMenu();\n"
                + "  if(act.getAttribute('data-file-act')==='rename'){m3.ask({icon:'edit',title:'Rename '+(dir?'folder':'file'),input:'line',inputLabel:'New name',value:name,selectBase:!dir,cta:'Rename'}).then(function(v){if(typeof v!=='string'||!v.trim()||v.trim()===name)return;post({action:'file_rename',path:path,new_name:v.trim()},'Renamed to '+v.trim());});}\n"
                + "  else{m3.ask({icon:'delete',title:'Delete '+name+'?',body:dir?'The folder and everything inside it is removed from the server. This cannot be undone.':'The file is removed from the server. This cannot be undone.',cta:'Delete',danger:true}).then(function(ok){if(ok)post({action:'file_delete',path:path},'Deleted '+name);});}\n"
                + "  return;}\n"
                + " if(e.target.closest('a,button,template'))return;if(menu){closeMenu();return;}\n"
                + " var href=row.getAttribute('data-open');if(href.indexOf('/api/')===0){location.href=m3.url(href);}else{m3.go(href);}});\n"
                + "grid.addEventListener('keydown',function(e){if(menu&&menu.contains(e.target)){var its=[].slice.call(menu.querySelectorAll('[role=menuitem]')),ix=its.indexOf(e.target);if(e.key==='ArrowDown'){e.preventDefault();its[(ix+1)%its.length].focus();}else if(e.key==='ArrowUp'){e.preventDefault();its[(ix-1+its.length)%its.length].focus();}else if(e.key==='Tab'){closeMenu(true);}return;}var row=e.target.closest('[data-file-row]');if(!row||e.target!==row||(e.key!=='Enter'&&e.key!==' '))return;e.preventDefault();var href=row.getAttribute('data-open');if(href.indexOf('/api/')===0)location.href=m3.url(href);else m3.go(href);});\n"
                + (canWrite ? uploadScript() : "")
                + "})();</script>";
    }

    private static String uploadScript() {
        return "function locked(p){var b=(p||'').toLowerCase().split('/').pop();return b==='session.lock'||/\\.(lock|lck|pid)$/.test(b);}\n"
                + "function upload(list){var files=[].slice.call(list||[]);if(!files.length)return;m3.routing(true);var ok=0,skipped=0,errs=[];\n"
                + " var chain=Promise.resolve();files.forEach(function(file){chain=chain.then(function(){var rel=file.webkitRelativePath||file.name,target=cur?cur+'/'+rel:rel;if(locked(target)){skipped++;return;}\n"
                + "  var fd=new FormData();fd.append('file',file);fd.append('fullpath',target);return fetch('/api/upload/file',{method:'POST',body:fd,credentials:'same-origin'}).then(function(r){return r.json();}).then(function(d){if(d&&d.success)ok++;else if(d&&d.error)errs.push(d.error);else errs.push(file.name);}).catch(function(){errs.push(file.name);});});});\n"
                + " chain.then(function(){m3.routing(false);m3.toast('Uploaded '+ok+' of '+files.length+(files.length===1?' file':' files')+(skipped?' (skipped '+skipped+' lock files)':'')+(errs.length?' - '+errs[0]:''),{error:errs.length>0&&ok===0});if(ok)m3.reload();});}\n"
                + "['file-upload','folder-upload'].forEach(function(id){var el=document.getElementById(id);if(el)el.addEventListener('change',function(){upload(el.files);el.value='';});});\n"
                + "var zone=document.getElementById('dash-content');function over(e){if(e.dataTransfer&&[].indexOf.call(e.dataTransfer.types||[],'Files')>=0){e.preventDefault();empty.style.background='var(--sch)';grid.style.outline='3px dashed var(--p)';grid.style.outlineOffset='6px';}}function offDrag(){empty.style.background='';grid.style.outline='';}\n"
                + "m3.pageOn('dragover',over,zone);m3.pageOn('dragleave',function(e){if(!e.relatedTarget||!zone.contains(e.relatedTarget))offDrag();},zone);\n"
                + "m3.pageOn('drop',function(e){if(!e.dataTransfer||!e.dataTransfer.files.length)return;e.preventDefault();offDrag();upload(e.dataTransfer.files);},zone);\n";
    }

    private static boolean isProtected(String lower) {
        return lower.equals("session.lock") || lower.endsWith(".lock") || lower.endsWith(".lck") || lower.endsWith(".pid");
    }

    private static String relativeTime(long millis) {
        long diff = System.currentTimeMillis() - millis;
        if (diff < 60_000L) return "now";
        if (diff < 3_600_000L) return (diff / 60_000L) + "m ago";
        java.util.Calendar today = java.util.Calendar.getInstance();
        java.util.Calendar then = java.util.Calendar.getInstance();
        then.setTimeInMillis(millis);
        if (diff < 86_400_000L) {
            boolean sameDay = today.get(java.util.Calendar.DAY_OF_YEAR) == then.get(java.util.Calendar.DAY_OF_YEAR)
                    && today.get(java.util.Calendar.YEAR) == then.get(java.util.Calendar.YEAR);
            return sameDay && diff >= 6 * 3_600_000L ? "today" : (diff / 3_600_000L) + "h ago";
        }
        boolean sameYear = today.get(java.util.Calendar.YEAR) == then.get(java.util.Calendar.YEAR);
        return new SimpleDateFormat(sameYear ? "MMM d" : "MMM d, yyyy", Locale.ENGLISH).format(new Date(millis));
    }

    private static String url(String raw) {
        return URLEncoder.encode(raw == null ? "" : raw, StandardCharsets.UTF_8);
    }

    private static String escapeHtml(String raw) {
        return M3.esc(raw);
    }

    /**
     * Escapes a value for a JavaScript string literal. The result is also safe
     * inside an inline script element and inside an HTML event attribute, which
     * is why every HTML-significant character leaves as a hex escape rather than
     * as a backslash pair: the HTML parser runs first and neither ends the
     * element at a {@code </script>} it can no longer see, nor closes an
     * attribute on a quote that is no longer there. JavaScript reads the hex
     * escapes back as the plain characters.
     */
    private static String escapeJs(String raw) {
        if (raw == null) {
            return "";
        }
        return raw
                .replace("\\", "\\\\")
                .replace("'", "\\x27")
                .replace("\"", "\\x22")
                .replace("\n", "\\n")
                .replace("\r", "\\r")
                .replace("<", "\\x3C")
                .replace(">", "\\x3E")
                .replace("&", "\\x26");
    }

    public static String renderEditor(String filePath) {
        boolean canWriteFiles = HtmlTemplate.can("dash.web.files.write");
        File serverDir = serverRoot();
        File file = new File(serverDir, filePath == null ? "" : filePath);
        try {
            if (!file.getCanonicalFile().toPath().startsWith(serverDir.getCanonicalFile().toPath())) {
                return editorError(filePath, "Access denied", "This path is outside the server folder.");
            }
        } catch (IOException e) {
            return editorError(filePath, "Access denied", "This path could not be resolved.");
        }
        if (panelData(file)) {
            return editorError(filePath, "Access denied", "This path belongs to the panel itself.");
        }
        if (!file.exists() || !isEditableFile(file.getName())) {
            return editorError(filePath, "File not found or not editable", "Only text files up to 1 MiB open in the editor.");
        }

        String content = "";
        String warning = "";
        boolean readable = true;
        try {
            if (Files.size(file.toPath()) > 1024L * 1024L) {
                readable = false;
                warning = "This file is larger than the 1 MiB editor limit. Download it to inspect it safely.";
            } else {
                content = Files.readString(file.toPath());
            }
        } catch (IOException e) {
            readable = false;
            warning = "The file could not be read. Saving is disabled to protect its contents.";
        }
        boolean writable = canWriteFiles && readable;
        String parentPath = new File(filePath).getParent();
        if (parentPath == null) parentPath = "";
        parentPath = parentPath.replace('\\', '/');
        long lines = content.isEmpty() ? 0 : content.chars().filter(ch -> ch == '\n').count() + 1;

        StringBuilder html = new StringBuilder(content.length() + 6_000);
        html.append("<div data-screen-label=\"File editor\" style=\"display:flex;flex-direction:column;gap:12px;height:100%;min-height:520px\">")
                .append("<div style=\"display:flex;align-items:center;gap:8px;flex-wrap:wrap\">")
                .append("<span style=\"height:40px;padding:0 14px;border-radius:20px;background:var(--sc2);color:var(--osc2);display:flex;align-items:center;gap:6px;font-size:14px;font-weight:600;max-width:100%;box-sizing:border-box\"><span class=\"material-symbols-rounded\" style=\"font-size:18px\">description</span><span style=\"white-space:nowrap;overflow:hidden;text-overflow:ellipsis\">")
                .append(M3.esc(file.getName())).append("</span></span>")
                .append("<span style=\"font-size:13px;color:var(--onv)\">").append(formatSize(file.length())).append(" · ").append(lines).append(lines == 1 ? " line" : " lines").append("</span>")
                .append("<span id=\"ed-state\" style=\"font-size:13px;color:var(--onv)\"></span><span style=\"flex:1\"></span>")
                .append("<a href=\"/api/files/download?path=").append(url(filePath)).append("\" download class=\"m3b\" style=\"height:48px;padding:0 18px;border:1px solid var(--ol);border-radius:24px;background:transparent;color:var(--onv);font-weight:600;display:flex;align-items:center;gap:6px\" style-hover=\"background:var(--scl)\"><span class=\"material-symbols-rounded\" style=\"font-size:18px\">download</span>Download</a>");
        if (writable) {
            html.append("<button type=\"button\" id=\"save-btn\" style=\"height:48px;padding:0 20px;border:0;border-radius:16px;background:var(--p);color:var(--op);font-size:15px;font-weight:600;display:flex;align-items:center;gap:8px;cursor:pointer\" style-hover=\"border-radius:24px\"><span class=\"material-symbols-rounded\" style=\"font-size:20px\">save</span>Save</button>");
        }
        html.append("</div>");
        if (!warning.isEmpty()) {
            html.append("<div style=\"display:flex;align-items:center;gap:10px;padding:12px 16px;border-radius:20px;background:var(--warnc);color:var(--onwarnc);font-weight:500\"><span class=\"material-symbols-rounded\">warning</span>")
                    .append(M3.esc(warning)).append("</div>");
        } else if (!canWriteFiles) {
            html.append("<div style=\"display:flex;align-items:center;gap:10px;padding:12px 16px;border-radius:20px;background:var(--sch);color:var(--onv)\"><span class=\"material-symbols-rounded\">lock</span>Read-only access: editing is disabled for your role.</div>");
        }
        html.append("<section style=\"flex:1;min-height:360px;background:var(--scl0);border:1px solid var(--olv);border-radius:32px;display:flex;flex-direction:column;overflow:hidden\">")
                .append("<textarea id=\"editor\" aria-label=\"File contents\"").append(writable ? "" : " readonly").append(" spellcheck=\"false\" style=\"flex:1;width:100%;box-sizing:border-box;border:0;outline:none;resize:none;background:transparent;color:var(--on);padding:18px 24px;font:13.5px/23px 'JetBrains Mono',monospace;tab-size:4\">")
                // HTML drops one line break right after <textarea>: a file that starts with an empty line lost it on save.
                .append("\n").append(content.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;")).append("</textarea></section></div>");
        if (writable) {
            html.append("<script>(function(){var btn=document.getElementById('save-btn'),ed=document.getElementById('editor'),state=document.getElementById('ed-state'),path='")
                    .append(escapeJs(filePath)).append("',saved=ed.value;\n")
                    .append("function dirty(){var d=ed.value!==saved;state.textContent=d?'Unsaved changes':'';state.style.color=d?'var(--warn)':'var(--onv)';}\n")
                    .append("ed.addEventListener('input',dirty);ed.addEventListener('keydown',function(e){if((e.ctrlKey||e.metaKey)&&e.key.toLowerCase()==='s'){e.preventDefault();save();}if(e.key==='Tab'&&!e.shiftKey){e.preventDefault();var s=ed.selectionStart;ed.setRangeText('    ',s,ed.selectionEnd,'end');dirty();}});\n")
                    .append("function save(){m3.busy(btn,true);fetch('/api/files/save',{method:'POST',headers:{'Content-Type':'application/x-www-form-urlencoded'},credentials:'same-origin',body:'path='+encodeURIComponent(path)+'&content='+encodeURIComponent(ed.value)})\n")
                    .append(".then(function(r){return r.json().then(function(d){return {ok:r.ok,d:d};});}).then(function(x){if(x.ok&&x.d.success){saved=ed.value;dirty();m3.toast('File saved');}else m3.toast('Save failed: '+(x.d.error||'unknown error'),{error:true});})\n")
                    .append(".catch(function(){m3.toast('Save failed. Please try again.',{error:true});}).then(function(){m3.busy(btn,false);});}\n")
                    .append("m3.leaveGuard=function(){return ed.value!==saved;};var bu=function(e){if(ed.value!==saved){e.preventDefault();e.returnValue='';}};window.addEventListener('beforeunload',bu);m3.onLeave(function(){window.removeEventListener('beforeunload',bu);});\n")
                    .append("btn.addEventListener('click',save);})();</script>");
        }
        return HtmlTemplate.page("Edit: " + file.getName(), "/files", html.toString(),
                new HtmlTemplate.Header("files-edit", file.getName(), parentPath.isEmpty() ? "server" : "server / " + parentPath,
                        parentPath.isEmpty() ? "/files" : "/files?path=" + url(parentPath)));
    }

    private static String editorError(String filePath, String title, String body) {
        String html = "<div data-screen-label=\"File editor\" style=\"display:flex;flex-direction:column;gap:16px\"><div style=\"padding:56px 24px;display:flex;flex-direction:column;align-items:center;gap:12px;background:var(--scl);border-radius:32px;color:var(--onv);text-align:center\">"
                + "<span class=\"material-symbols-rounded\" style=\"font-size:40px\">block</span><div style=\"font-size:16px;font-weight:600;color:var(--on)\">" + M3.esc(title) + "</div><div>" + M3.esc(body) + "</div></div></div>";
        return HtmlTemplate.page("Error", "/files", html, new HtmlTemplate.Header("files-edit", "File editor", "server", "/files"));
    }

    public static boolean isEditableFile(String name) {
        String lower = name.toLowerCase(Locale.ROOT);
        if (isProtected(lower)) {
            return false;
        }
        for (String ext : EDITABLE_EXTENSIONS) {
            if (lower.endsWith(ext))
                return true;
        }
        return false;
    }

    private static String formatSize(long bytes) {
        if (bytes < 1024)
            return bytes + " B";
        if (bytes < 1024 * 1024)
            return String.format(Locale.ROOT, "%.1f KB", bytes / 1024.0);
        if (bytes < 1024L * 1024L * 1024L)
            return String.format(Locale.ROOT, "%.1f MB", bytes / (1024.0 * 1024.0));
        return String.format(Locale.ROOT, "%.2f GB", bytes / (1024.0 * 1024.0 * 1024.0));
    }
}
