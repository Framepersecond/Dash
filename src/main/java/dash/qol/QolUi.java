package dash.qol;

import dash.web.M3;

/**
 * Page pieces of the quality-of-life modules that live on core pages: the console history/favourites script and the
 * bulk selection bar of the player list. Platform free; the pages of every project call these, so the behaviour is the
 * same everywhere. {@code scope} is the NeoDash server id (empty elsewhere); it is put into the script as a JSON string.
 */
public final class QolUi {
    private QolUi() {
    }

    // ------------------------------------------------------------------ console

    /** The favourites row (filled by the script); place it above the command line. */
    public static String consoleFavourites() {
        return "<div id=\"con-favs\" role=\"group\" aria-label=\"Favourites\" title=\"Click a favourite to put it into the command line.\" style=\"display:none;gap:8px;flex-wrap:wrap;align-items:center\"></div>";
    }

    /** The star button that adds the command in the input to the favourites (or removes it); place it next to Send. */
    public static String consoleStarButton(int size) {
        return "<button type=\"button\" id=\"con-star\" aria-pressed=\"false\" title=\"Star this command\" aria-label=\"Star this command\" style=\"width:" + size + "px;height:" + size
                + "px;border-radius:" + (size / 2) + "px;border:1px solid var(--ol);background:transparent;color:var(--onv);display:grid;place-items:center;cursor:pointer;flex:none\" style-hover=\"background:var(--scl)\">"
                + "<span class=\"material-symbols-rounded\" aria-hidden=\"true\">star</span></button>";
    }

    /**
     * The script: loads the user's history and favourites, binds Up/Down to the input {@code inputId}, the star button and
     * the favourites row, and offers {@code window.dashConsoleTools.sent(command)} for the page to call after a command
     * was accepted (the server decides whether it is stored; password commands never are).
     */
    public static String consoleScript(String scope, String inputId) {
        return "<script>(function(){\n"
                + "var S=" + jsString(scope) + ",inp=document.getElementById(" + jsString(inputId) + "),star=document.getElementById('con-star'),row=document.getElementById('con-favs');if(!inp)return;\n"
                + "var base=(window.dashBasePath||'')+'/api/console-tools/',hist=[],favs=[],hi=-1,draft='';\n"
                + "function t(s){return window.__dashT?window.__dashT(s):s;}\n"
                + "function norm(v){v=(v||'').trim();while(v.charAt(0)==='/')v=v.substring(1).trim();return v;}\n"
                + "function post(p,data){var b=new URLSearchParams(data);if(S)b.append('server',S);return fetch(base+p,{method:'POST',credentials:'same-origin',headers:{'X-Requested-With':'dash-console-mutation','Content-Type':'application/x-www-form-urlencoded'},body:b.toString()}).then(function(r){return r.json();}).catch(function(){return {ok:false};});}\n"
                + "function updStar(){if(!star)return;var v=norm(inp.value),on=!!v&&favs.indexOf(v)>=0;star.setAttribute('aria-pressed',String(on));star.title=t(on?'Remove from favourites':'Star this command');star.setAttribute('aria-label',star.title);star.style.color=on?'var(--p)':'var(--onv)';star.firstChild.style.fontVariationSettings=on?\"'FILL' 1\":\"'FILL' 0\";}\n"
                + "function render(){if(!row)return;row.textContent='';row.style.display=favs.length?'flex':'none';favs.forEach(function(f){var b=document.createElement('button');b.type='button';b.title=f;\n"
                + " b.style.cssText=\"height:32px;padding:0 6px 0 10px;border:0;border-radius:10px;background:var(--tc);color:var(--otc);font:500 12.5px 'JetBrains Mono',monospace;cursor:pointer;display:flex;align-items:center;gap:6px;max-width:100%\";\n"
                + " var ic=document.createElement('span');ic.className='material-symbols-rounded';ic.setAttribute('aria-hidden','true');ic.style.cssText=\"font-size:16px;font-variation-settings:'FILL' 1\";ic.textContent='star';\n"
                + " var tx=document.createElement('span');tx.style.cssText='white-space:nowrap;overflow:hidden;text-overflow:ellipsis;max-width:280px';tx.textContent=f;\n"
                + " var x=document.createElement('span');x.className='material-symbols-rounded';x.setAttribute('role','button');x.setAttribute('aria-label',t('Remove from favourites'));x.title=t('Remove from favourites');x.style.cssText='font-size:16px;opacity:.7;border-radius:8px;padding:2px';x.textContent='close';\n"
                + " x.addEventListener('click',function(e){e.stopPropagation();fav(f,false);});b.appendChild(ic);b.appendChild(tx);b.appendChild(x);\n"
                + " b.addEventListener('click',function(){inp.value=f;hi=-1;updStar();inp.focus();});row.appendChild(b);});updStar();}\n"
                + "function fav(cmd,on){cmd=norm(cmd);if(!cmd)return;post('favourite',{cmd:cmd,on:on?'1':'0'}).then(function(d){if(d&&d.favourites){favs=d.favourites;render();}if(d&&!d.ok&&d.message&&window.m3&&m3.toast)m3.toast(t(d.message));});}\n"
                + "fetch(base+'state'+(S?'?server='+encodeURIComponent(S):''),{credentials:'same-origin',cache:'no-store'}).then(function(r){return r.json();}).then(function(d){if(d&&d.ok){hist=d.history||[];favs=d.favourites||[];render();}}).catch(function(){});\n"
                + "if(star)star.addEventListener('click',function(){var v=norm(inp.value);if(!v)return;fav(v,favs.indexOf(v)<0);});\n"
                + "inp.addEventListener('input',function(){hi=-1;updStar();});\n"
                + "inp.addEventListener('keydown',function(e){if(e.isComposing||e.keyCode===229)return;\n"
                + " if(e.key==='ArrowUp'&&hist.length){e.preventDefault();if(hi<0){draft=inp.value;hi=hist.length-1;}else hi=Math.max(0,hi-1);inp.value=hist[hi];updStar();}\n"
                + " else if(e.key==='ArrowDown'&&hi>=0){e.preventDefault();hi++;if(hi>=hist.length){hi=-1;inp.value=draft;}else inp.value=hist[hi];updStar();}});\n"
                + "window.dashConsoleTools={sent:function(v){v=norm(v);hi=-1;draft='';updStar();if(!v)return;post('record',{cmd:v}).then(function(d){if(d&&d.stored){hist=hist.filter(function(x){return x!==v;});hist.push(v);if(hist.length>100)hist.shift();}});}};\n"
                + "})();</script>";
    }

    // ------------------------------------------------------------------ player list

    /** A selection checkbox for one player card. */
    public static String bulkCheckbox(String player) {
        String name = M3.esc(player);
        return "<label title=\"Select\" style=\"width:40px;height:40px;display:grid;place-items:center;flex:none;cursor:pointer;border-radius:20px\" style-hover=\"background:var(--sch)\">"
                + "<input type=\"checkbox\" data-qb-player=\"" + name + "\" aria-label=\"Select " + name + "\" style=\"width:20px;height:20px;accent-color:var(--p);cursor:pointer;margin:0\"></label>";
    }

    /**
     * The action bar (shown while players are selected) with the buttons the user may use, and its script. Nothing when
     * the user may use none of the actions.
     */
    public static String bulkBar(String scope, boolean canKick, boolean canWhitelist, boolean canMessage) {
        if (!canKick && !canWhitelist && !canMessage) {
            return "";
        }
        StringBuilder html = new StringBuilder(6_000);
        html.append("<div id=\"qb-bar\" role=\"region\" aria-label=\"Bulk actions\" style=\"display:none;position:sticky;top:8px;z-index:5;background:var(--pc);color:var(--opc);border-radius:28px;padding:10px 12px;gap:8px;align-items:center;flex-wrap:wrap;box-shadow:0 4px 16px rgba(0,0,0,.18)\">")
                .append("<span class=\"material-symbols-rounded\" aria-hidden=\"true\" style=\"margin-left:6px\">checklist</span>")
                .append("<span style=\"font-weight:700;font-variant-numeric:tabular-nums\"><span id=\"qb-count\">0</span> <span>selected</span></span>")
                .append(barButton("qb-all", "select_all", "Select all shown", false))
                .append(barButton("qb-none", "deselect", "Clear selection", false))
                .append("<span style=\"flex:1\"></span>");
        if (canWhitelist) {
            html.append(barButton("qb-wl-add", "verified_user", "Add to whitelist", true)).append(barButton("qb-wl-remove", "person_remove", "Remove from whitelist", true));
        }
        if (canKick || canMessage) {
            html.append("<input id=\"qb-reason\" maxlength=\"" + QolRules.MAX_REASON + "\" autocomplete=\"off\" placeholder=\"Reason (optional)\" aria-label=\"Reason (optional)\" style=\"height:40px;border-radius:20px;border:0;padding:0 14px;background:var(--bg);color:var(--on);min-width:0;flex:0 1 200px;box-shadow:none\">");
        }
        if (canKick) {
            html.append(barButton("qb-kick", "logout", "Kick", true));
        }
        if (canMessage) {
            html.append("<input id=\"qb-text\" maxlength=\"" + QolRules.MAX_MESSAGE + "\" autocomplete=\"off\" placeholder=\"Message\" aria-label=\"Message\" style=\"height:40px;border-radius:20px;border:0;padding:0 14px;background:var(--bg);color:var(--on);min-width:0;flex:0 1 220px;box-shadow:none\">")
                    .append(barButton("qb-msg", "chat", "Send message", true));
        }
        html.append("</div>");
        html.append("<script>(function(){\n")
                .append("var S=").append(jsString(scope)).append(",bar=document.getElementById('qb-bar'),cnt=document.getElementById('qb-count'),sel={};if(!bar)return;\n")
                .append("function t(s){return window.__dashT?window.__dashT(s):s;}\n")
                .append("function boxes(){return [].slice.call(document.querySelectorAll('[data-qb-player]'));}\n")
                .append("function visible(b){var c=b.closest('article');return !!b.offsetParent&&(!c||c.style.display!=='none');}\n")
                .append("function names(){return Object.keys(sel);}\n")
                .append("function sync(){boxes().forEach(function(b){b.checked=!!sel[b.getAttribute('data-qb-player')];});var n=names().length;cnt.textContent=n;bar.style.display=n?'flex':'none';}\n")
                .append("document.addEventListener('change',function(e){var b=e.target;if(!b||!b.hasAttribute||!b.hasAttribute('data-qb-player'))return;var p=b.getAttribute('data-qb-player');if(b.checked)sel[p]=1;else delete sel[p];sync();});\n")
                .append("document.getElementById('qb-all').addEventListener('click',function(){boxes().forEach(function(b){if(visible(b)&&names().length<").append(QolRules.MAX_BULK_PLAYERS).append(")sel[b.getAttribute('data-qb-player')]=1;});sync();});\n")
                .append("document.getElementById('qb-none').addEventListener('click',function(){sel={};sync();});\n")
                .append("if(window.m3&&m3.pageOn)m3.pageOn('m3:live',sync);\n")
                .append("function show(d){var host=document.getElementById('m3-root')||document.body,scrim=document.createElement('div'),wrap=document.createElement('div');\n")
                .append(" scrim.style.cssText='position:absolute;inset:0;background:rgba(0,0,0,.45);z-index:60';wrap.style.cssText='position:absolute;inset:0;z-index:61;display:flex;align-items:center;justify-content:center;padding:24px;pointer-events:none';\n")
                .append(" var box=document.createElement('div');box.setAttribute('role','dialog');box.setAttribute('aria-modal','true');box.style.cssText='pointer-events:auto;width:100%;max-width:440px;max-height:80vh;overflow:auto;background:var(--sch);border-radius:28px;padding:20px;display:flex;flex-direction:column;gap:10px;box-shadow:0 20px 60px rgba(0,0,0,.4)';\n")
                .append(" var h=document.createElement('div');h.style.cssText='font-size:20px;font-weight:700';h.textContent=t('Result of the bulk action');box.appendChild(h);\n")
                .append(" var s=document.createElement('div');s.style.cssText='font-size:14px;color:var(--onv)';s.textContent=t('Done')+': '+(d.done||0)+' · '+t('Failed')+': '+(d.failed||0);box.appendChild(s);\n")
                .append(" (d.results||[]).forEach(function(r){var l=document.createElement('div');l.style.cssText='display:flex;gap:8px;align-items:flex-start;font-size:14px';var i=document.createElement('span');i.className='material-symbols-rounded';i.style.cssText='font-size:18px;color:'+(r.ok?'var(--ok)':'var(--e)');i.textContent=r.ok?'check_circle':'error';var x=document.createElement('span');x.textContent=r.player+(r.message?' \\u2013 '+t(r.message):'');l.appendChild(i);l.appendChild(x);box.appendChild(l);});\n")
                .append(" var c=document.createElement('button');c.type='button';c.textContent=t('Close');c.style.cssText='align-self:flex-end;height:40px;padding:0 18px;border:0;border-radius:20px;background:var(--p);color:var(--op);font-weight:600;cursor:pointer';box.appendChild(c);wrap.appendChild(box);host.appendChild(scrim);host.appendChild(wrap);\n")
                .append(" function close(){scrim.remove();wrap.remove();if(window.m3&&m3.go)m3.go(location.pathname+location.search);else location.reload();}c.addEventListener('click',close);scrim.addEventListener('click',close);setTimeout(function(){c.focus();},30);}\n")
                .append("function run(action,reason){var list=names();if(!list.length)return;var txt=document.getElementById('qb-text'),rs=document.getElementById('qb-reason');\n")
                .append(" if(action==='message'&&(!txt||!txt.value.trim())){if(txt)txt.focus();return;}\n")
                .append(" if(reason===undefined&&!confirm(t('Apply to the selected players?')+' ('+list.length+')'))return;\n")
                .append(" var b=new URLSearchParams();b.append('action',action);b.append('players',list.join(','));if(S)b.append('server',S);b.append('reason',reason!==undefined?reason:(rs?rs.value.trim():''));if(txt)b.append('text',txt.value.trim());\n")
                .append(" bar.setAttribute('aria-busy','true');fetch((window.dashBasePath||'')+'/api/player-bulk/run',{method:'POST',credentials:'same-origin',headers:{'X-Requested-With':'dash-bulk-mutation','Content-Type':'application/x-www-form-urlencoded'},body:b.toString()})\n")
                .append(" .then(function(r){return r.json().then(function(d){return {status:r.status,d:d};});}).then(function(o){bar.removeAttribute('aria-busy');var d=o.d||{};\n")
                .append("  if(o.status===428&&d.reasonRequired){var why=prompt(t(d.message||'Please enter a reason for this action.'));if(why&&why.trim())run(action,why.trim());return;}\n")
                .append("  if(!d.ok){if(window.m3&&m3.toast)m3.toast(t(d.message||'Failed'));return;}sel={};sync();show(d);})\n")
                .append(" .catch(function(){bar.removeAttribute('aria-busy');if(window.m3&&m3.toast)m3.toast(t('Failed'));});}\n")
                .append("[['qb-wl-add','whitelist_add'],['qb-wl-remove','whitelist_remove'],['qb-kick','kick'],['qb-msg','message']].forEach(function(p){var b=document.getElementById(p[0]);if(b)b.addEventListener('click',function(){run(p[1]);});});\n")
                .append("sync();})();</script>");
        return html.toString();
    }

    private static String barButton(String id, String icon, String label, boolean filled) {
        return "<button type=\"button\" id=\"" + id + "\" style=\"height:40px;padding:0 14px;border:0;border-radius:20px;background:" + (filled ? "var(--p)" : "transparent")
                + ";color:" + (filled ? "var(--op)" : "inherit") + ";font-weight:600;display:flex;align-items:center;gap:6px;cursor:pointer\"><span class=\"material-symbols-rounded\" aria-hidden=\"true\" style=\"font-size:18px\">"
                + icon + "</span>" + label + "</button>";
    }

    /** A JavaScript string literal that is safe inside an HTML script element. */
    static String jsString(String value) {
        String text = value == null ? "" : value;
        StringBuilder out = new StringBuilder(text.length() + 2).append('\'');
        for (int i = 0; i < text.length(); i++) {
            char c = text.charAt(i);
            if (c == '\'' || c == '\\' || c == '<' || c == '>' || c == '&' || c < 0x20 || c == ' ' || c == ' ') {
                out.append(String.format(java.util.Locale.ROOT, "\\u%04x", (int) c));
            } else {
                out.append(c);
            }
        }
        return out.append('\'').toString();
    }
}
