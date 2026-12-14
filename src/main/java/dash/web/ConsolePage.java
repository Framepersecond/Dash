package dash.web;

/** Console screen of the "Dash M3 Expressive v2" design: level filters, live log, suggestions and command bar. */
public class ConsolePage {

    /** Command chips under the log (design order). */
    private static final String[] SUGGESTIONS = {"list", "tps", "save-all", "say Hello", "give Player diamond 1", "help"};

    public static String render() {
        boolean canCommand = HtmlTemplate.can("dash.web.console.command");

        StringBuilder html = new StringBuilder(8_000);
        html.append("<div data-screen-label=\"Console\" style=\"display:flex;flex-direction:column;gap:12px;height:100%;min-height:520px\">")
                .append("<div style=\"display:flex;align-items:center;gap:8px;flex-wrap:wrap\"><div id=\"con-filters\" role=\"group\" aria-label=\"Log level\" style=\"display:flex;gap:2px\">");
        String[][] filters = {{"all", "All"}, {"INFO", "Info"}, {"WARN", "Warn"}, {"ERROR", "Error"}};
        for (int i = 0; i < filters.length; i++) {
            boolean on = i == 0;
            html.append("<button type=\"button\" data-filter=\"").append(filters[i][0]).append("\" aria-pressed=\"").append(on).append("\" data-i=\"").append(i)
                    .append("\" style=\"height:40px;padding:0 16px;border:0;border-radius:").append(M3.segRadius(i, filters.length, on))
                    .append(";background:").append(M3.segBg(on)).append(";color:").append(M3.segFg(on))
                    .append(";font-weight:600;cursor:pointer;display:flex;align-items:center;gap:6px\"><span class=\"material-symbols-rounded\" aria-hidden=\"true\" data-check style=\"font-size:18px")
                    .append(on ? "" : ";display:none").append("\">check</span>").append(filters[i][1]).append("</button>");
        }
        html.append("</div><span style=\"flex:1\"></span><span id=\"con-count\" style=\"font-size:13px;color:var(--onv)\">0 lines</span>")
                .append("<button type=\"button\" id=\"con-clear\" style=\"height:40px;padding:0 16px;border:1px solid var(--ol);border-radius:20px;background:transparent;color:var(--onv);font-weight:600;cursor:pointer;display:flex;align-items:center;gap:6px\" style-hover=\"background:var(--scl)\"><span class=\"material-symbols-rounded\" aria-hidden=\"true\" style=\"font-size:18px\">mop</span>Clear</button></div>")
                .append("<section style=\"flex:1;min-height:360px;background:var(--scl0);border:1px solid var(--olv);border-radius:32px;display:flex;flex-direction:column;overflow:hidden\">")
                .append("<div id=\"con-log\" role=\"log\" aria-live=\"off\" aria-label=\"Server console\" tabindex=\"0\" style=\"flex:1;overflow-y:auto;padding:18px 24px;font:13.5px/23px 'JetBrains Mono',monospace;display:flex;flex-direction:column\">")
                .append("<div data-m3-skel aria-hidden=\"true\"><span class=\"m3-skel m3-skel-text\" style=\"width:72%\"></span><span class=\"m3-skel m3-skel-text\" style=\"width:54%\"></span><span class=\"m3-skel m3-skel-text\" style=\"width:63%\"></span></div></div></section>");
        if (canCommand) {
            html.append(dash.qol.QolUi.consoleFavourites()).append("<div style=\"display:flex;gap:8px;flex-wrap:wrap\">");
            for (String s : SUGGESTIONS) {
                html.append("<button type=\"button\" data-suggest=\"").append(M3.esc(s)).append("\" style=\"height:32px;padding:0 12px;border:1px solid var(--ol);border-radius:10px;background:transparent;color:var(--onv);font:500 12.5px 'JetBrains Mono',monospace;cursor:pointer\" style-hover=\"background:var(--sc2);color:var(--osc2);border-color:var(--sc2)\">")
                        .append(M3.esc(s)).append("</button>");
            }
            html.append("</div><div style=\"display:flex;gap:8px;align-items:center\">")
                    .append("<label style=\"flex:1;display:flex;align-items:center;gap:10px;height:60px;border-radius:30px;background:var(--sch);padding:0 10px 0 22px;min-width:0;box-sizing:border-box\"><span aria-hidden=\"true\" style=\"font:600 16px 'JetBrains Mono',monospace;color:var(--p)\">/</span>")
                    .append("<input id=\"m3-cmd\" aria-label=\"Command\" autocomplete=\"off\" spellcheck=\"false\" placeholder=\"Enter command… (e.g. say Hello, give Player diamond 1)\" style=\"flex:1;min-width:0;border:0;background:none;outline:none;color:var(--on);font:15px 'JetBrains Mono',monospace;padding:0;box-shadow:none\"></label>")
                    .append(dash.qol.QolUi.consoleStarButton(60))
                    .append("<button type=\"button\" id=\"con-send\" style=\"height:60px;padding:0 24px;border-radius:20px;border:0;background:var(--p);color:var(--op);display:flex;align-items:center;gap:8px;cursor:pointer;font-size:16px;font-weight:600\" style-hover=\"border-radius:30px\"><span class=\"material-symbols-rounded\" aria-hidden=\"true\">send</span>Send</button></div>");
        } else {
            html.append("<div style=\"display:flex;align-items:center;gap:10px;height:60px;border-radius:30px;background:var(--sch);padding:0 22px;color:var(--onv)\"><span class=\"material-symbols-rounded\">lock</span>You can view the console, but command execution is disabled for your role.</div>");
        }
        html.append("</div>");
        if (canCommand) {
            html.append(dash.qol.QolUi.consoleScript("", "m3-cmd"));
        }
        html.append("<script>(function(){\n")
                .append("var log=document.getElementById('con-log'),cnt=document.getElementById('con-count');\n")
                .append("var c=m3.console(log,{gap:14,max:1000,onCount:function(n){var t=window.__dashT?window.__dashT('{0} lines'):'{0} lines';cnt.textContent=t.replace('{0}',n);}});\n")
                .append("var btns=[].slice.call(document.querySelectorAll('#con-filters [data-filter]')),n=btns.length;\n")
                .append("function seg(i,on){return on?'20px':(n===1?'20px':i===0?'20px 6px 6px 20px':i===n-1?'6px 20px 20px 6px':'6px');}\n")
                .append("btns.forEach(function(b){b.addEventListener('click',function(){btns.forEach(function(x){var on=x===b,i=+x.getAttribute('data-i');x.style.borderRadius=seg(i,on);x.style.background=on?'var(--p)':'var(--sch)';x.style.color=on?'var(--op)':'var(--onv)';x.setAttribute('aria-pressed',on);x.querySelector('[data-check]').style.display=on?'':'none';});c.setFilter(b.getAttribute('data-filter'));});});\n")
                .append("document.getElementById('con-clear').addEventListener('click',function(){c.clear();});\n")
                .append("var inp=document.getElementById('m3-cmd');if(inp){var sb=document.getElementById('con-send'),pend=false;\n")
                .append("try{sessionStorage.removeItem('dash.console.hist');}catch(_){}\n")
                .append("var send=function(){var v=inp.value;if(!v.trim()||pend)return;pend=true;sb.disabled=true;c.send(v).then(function(ok){if(ok){inp.value='';if(window.dashConsoleTools)window.dashConsoleTools.sent(v);}}).then(function(){pend=false;sb.disabled=false;});};\n")
                .append("inp.addEventListener('keydown',function(e){if(e.isComposing||e.keyCode===229)return;if(e.key==='Enter'){e.preventDefault();send();}});sb.addEventListener('click',send);\n")
                .append("[].forEach.call(document.querySelectorAll('[data-suggest]'),function(s){s.addEventListener('click',function(){inp.value=s.getAttribute('data-suggest');inp.dispatchEvent(new Event('input'));inp.focus();});});}\n")
                .append("})();</script>");
        return HtmlTemplate.page("Console", "/console", html.toString());
    }
}
