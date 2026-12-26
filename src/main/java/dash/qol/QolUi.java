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

    /**
     * The selection mark of one player card: a round check that sits on the player's face (the page style {@code adp-players.css}
     * draws it; the input stays a real, focusable checkbox so keyboards and screen readers work). The card must be
     * {@code position:relative} around it.
     */
    public static String bulkCheckbox(String player) {
        String name = M3.esc(player);
        return "<label class=\"qb-ck\" title=\"Select\"><input type=\"checkbox\" data-qb-player=\"" + name + "\" aria-label=\"Select " + name + "\">"
                + "<span class=\"qb-box\" aria-hidden=\"true\"><span class=\"material-symbols-rounded\">check</span></span></label>";
    }

    /**
     * The action bar (shown while players are selected or the page is in selection mode) with the buttons the user may use, and
     * its script. Nothing when the user may use none of the actions. Look: {@code adp-players.css}.
     */
    public static String bulkBar(String scope, boolean canKick, boolean canWhitelist, boolean canMessage) {
        if (!canKick && !canWhitelist && !canMessage) {
            return "";
        }
        StringBuilder html = new StringBuilder(6_000);
        html.append("<div id=\"qb-bar\" class=\"qb-bar\" role=\"region\" aria-label=\"Bulk actions\" hidden>")
                .append("<div class=\"qb-row\"><button type=\"button\" id=\"qb-done\" class=\"qb-ico\" aria-label=\"Leave selection mode\" title=\"Leave selection mode\"><span class=\"material-symbols-rounded\" aria-hidden=\"true\">close</span></button>")
                .append("<span class=\"qb-count\" aria-live=\"polite\"><b id=\"qb-count\">0</b> <span>selected</span></span><span class=\"qb-hint\">Tap players to select them</span>")
                .append("<span class=\"qb-grow\"></span>")
                .append(barButton("qb-all", "select_all", "Select all shown", "text"))
                .append(barButton("qb-none", "deselect", "Clear selection", "text"));
        if (canMessage) {
            html.append(barButton("qb-msg", "chat", "Message", "tonal"));
        }
        if (canWhitelist) {
            html.append(barButton("qb-wl", "verified_user", "Whitelist", "tonal"));
        }
        if (canKick) {
            html.append(barButton("qb-kick", "logout", "Kick", "warn"));
        }
        html.append("</div>");
        html.append("</div>");
        html.append("<script>(function(){\n")
                .append("var S=").append(jsString(scope)).append(",bar=document.getElementById('qb-bar'),cnt=document.getElementById('qb-count'),sel={};if(!bar)return;\n")
                .append("function t(s){return window.__dashT?window.__dashT(s):s;}\n")
                .append("function boxes(){return [].slice.call(document.querySelectorAll('[data-qb-player]'));}\n")
                .append("function visible(b){var c=b.closest('article');return !!b.offsetParent&&(!c||c.style.display!=='none');}\n")
                .append("function names(){return Object.keys(sel);}\n")
                .append("function ask(o){if(window.m3&&m3.ask)return m3.ask(o);return Promise.resolve(o.input?prompt(o.title):confirm(o.title));}\n")
                .append("function mode(){var r=document.getElementById('adp-root');return !!(r&&r.classList.contains('adp-selecting'));}\n")
                .append("function sync(){boxes().forEach(function(b){var on=!!sel[b.getAttribute('data-qb-player')];b.checked=on;var c=b.closest('article');if(c)c.toggleAttribute('data-selected',on);});var n=names().length;cnt.textContent=n;bar.hidden=!(n||mode());bar.setAttribute('data-empty',n?'0':'1');}\n")
                .append("document.addEventListener('change',function(e){var b=e.target;if(!b||!b.hasAttribute||!b.hasAttribute('data-qb-player'))return;var p=b.getAttribute('data-qb-player');if(b.checked)sel[p]=1;else delete sel[p];sync();});\n")
                .append("document.getElementById('qb-all').addEventListener('click',function(){boxes().forEach(function(b){if(visible(b)&&names().length<").append(QolRules.MAX_BULK_PLAYERS).append(")sel[b.getAttribute('data-qb-player')]=1;});sync();});\n")
                .append("document.getElementById('qb-none').addEventListener('click',function(){sel={};sync();});\n")
                .append("document.addEventListener('qb-refresh',function(){sync();});document.addEventListener('qb-clear',function(){sel={};sync();});\n")
                .append("var dn=document.getElementById('qb-done');if(dn)dn.addEventListener('click',function(){sel={};var r=document.getElementById('adp-root');if(r)r.classList.remove('adp-selecting');var sb=document.getElementById('adp-select');if(sb)sb.setAttribute('aria-pressed','false');sync();});\n")
                .append("if(window.m3&&m3.pageOn)m3.pageOn('m3:live',sync);\n")
                .append("function show(d){var host=document.getElementById('m3-root')||document.body,scrim=document.createElement('div'),wrap=document.createElement('div');\n")
                .append(" scrim.style.cssText='position:absolute;inset:0;background:rgba(0,0,0,.45);z-index:60';wrap.style.cssText='position:absolute;inset:0;z-index:61;display:flex;align-items:center;justify-content:center;padding:24px;pointer-events:none';\n")
                .append(" var box=document.createElement('div');box.setAttribute('role','dialog');box.setAttribute('aria-modal','true');box.style.cssText='pointer-events:auto;width:100%;max-width:440px;max-height:80vh;overflow:auto;background:var(--sch);border-radius:28px;padding:20px;display:flex;flex-direction:column;gap:10px;box-shadow:0 20px 60px rgba(0,0,0,.4)';\n")
                .append(" var h=document.createElement('div');h.style.cssText='font-size:20px;font-weight:700';h.textContent=t('Result of the bulk action');box.appendChild(h);\n")
                .append(" var s=document.createElement('div');s.style.cssText='font-size:14px;color:var(--onv)';s.textContent=t('Done')+': '+(d.done||0)+' · '+t('Failed')+': '+(d.failed||0);box.appendChild(s);\n")
                .append(" (d.results||[]).forEach(function(r){var l=document.createElement('div');l.style.cssText='display:flex;gap:8px;align-items:flex-start;font-size:14px';var i=document.createElement('span');i.className='material-symbols-rounded';i.style.cssText='font-size:18px;color:'+(r.ok?'var(--ok)':'var(--e)');i.textContent=r.ok?'check_circle':'error';var x=document.createElement('span');x.textContent=r.player+(r.message?' \\u2013 '+t(r.message):'');l.appendChild(i);l.appendChild(x);box.appendChild(l);});\n")
                .append(" var c=document.createElement('button');c.type='button';c.textContent=t('Close');c.style.cssText='align-self:flex-end;height:40px;padding:0 18px;border:0;border-radius:20px;background:var(--p);color:var(--op);font-weight:600;cursor:pointer';box.appendChild(c);wrap.appendChild(box);host.appendChild(scrim);host.appendChild(wrap);\n")
                .append(" function close(){scrim.remove();wrap.remove();if(window.m3&&m3.go)m3.go(location.pathname+location.search);else location.reload();}c.addEventListener('click',close);scrim.addEventListener('click',close);setTimeout(function(){c.focus();},30);}\n")
                .append("function esc(x){return String(x).replace(/[&<>\"]/g,function(c){return {'&':'&amp;','<':'&lt;','>':'&gt;','\"':'&quot;'}[c];});}\n")
                .append("function dlg(o){return new Promise(function(res){var host=document.getElementById('m3-root')||document.body,scrim=document.createElement('div'),wrap=document.createElement('div');scrim.className='qb-scrim';wrap.className='qb-dwrap';\n")
                .append(" var list=o.names,shown=list.slice(0,8).map(esc).join(', ')+(list.length>8?' '+t('and {0} more').replace('{0}',list.length-8):'');\n")
                .append(" var h='<div class=\"qb-dlg\" role=\"dialog\" aria-modal=\"true\"><div class=\"qb-dh\"><span class=\"material-symbols-rounded\" aria-hidden=\"true\">'+o.icon+'</span><b></b></div><p class=\"qb-dn\"></p><div class=\"qb-names\">'+shown+'</div>';\n")
                .append(" if(o.choices){h+='<div class=\"qb-seg\" role=\"radiogroup\">'+o.choices.map(function(c,i){return '<label><input type=\"radio\" name=\"qb-ch\" value=\"'+c[0]+'\"'+(i?'':' checked')+'><span>'+esc(t(c[1]))+'</span></label>';}).join('')+'</div>';}\n")
                .append(" if(o.field){h+='<label class=\"qb-fld\"><span>'+esc(t(o.field.label))+'</span>'+(o.field.multi?'<textarea rows=\"3\"':'<input')+' maxlength=\"'+o.field.max+'\" autocomplete=\"off\">'+(o.field.multi?'</textarea>':'')+'</label>';}\n")
                .append(" h+='<div class=\"qb-da\"><button type=\"button\" class=\"qb-btn\" data-kind=\"text\" data-x=\"0\"><span>'+esc(t('Cancel'))+'</span></button><button type=\"button\" class=\"qb-btn\" data-kind=\"'+(o.danger?'warn':'primary')+'\" data-x=\"1\"><span>'+esc(t(o.cta))+'</span></button></div></div>';\n")
                .append(" wrap.innerHTML=h;wrap.querySelector('.qb-dh b').textContent=t(o.title);wrap.querySelector('.qb-dn').textContent=t('{0} players selected').replace('{0}',list.length);\n")
                .append(" host.appendChild(scrim);host.appendChild(wrap);var f=wrap.querySelector('textarea,input[type=text],input:not([type])'),ok=wrap.querySelector('[data-x=\"1\"]');\n")
                .append(" function close(v){document.removeEventListener('keydown',key,true);scrim.remove();wrap.remove();res(v);}\n")
                .append(" function submit(){var v=f?f.value.trim():'';if(o.field&&o.field.required&&!v){f.focus();f.setAttribute('aria-invalid','true');return;}var r=wrap.querySelector('input[name=qb-ch]:checked');close({text:v,choice:r?r.value:''});}\n")
                .append(" function key(e){if(e.key==='Escape'){e.preventDefault();e.stopPropagation();close(null);}else if(e.key==='Enter'&&f&&(f.tagName==='INPUT'||e.ctrlKey||e.metaKey)){e.preventDefault();submit();}}\n")
                .append(" document.addEventListener('keydown',key,true);scrim.addEventListener('click',function(){close(null);});wrap.querySelector('[data-x=\"0\"]').addEventListener('click',function(){close(null);});ok.addEventListener('click',submit);\n")
                .append(" setTimeout(function(){(f||ok).focus();},30);});}\n")
                .append("var DLG={message:{icon:'chat',title:'Message the selected players',cta:'Send',field:{label:'Message',max:").append(QolRules.MAX_MESSAGE).append(",multi:true,required:true}},\n")
                .append(" whitelist:{icon:'verified_user',title:'Whitelist the selected players',cta:'Apply',choices:[['whitelist_add','Add to whitelist'],['whitelist_remove','Remove from whitelist']]},\n")
                .append(" kick:{icon:'logout',title:'Kick the selected players',cta:'Kick',danger:true,field:{label:'Reason (optional)',max:").append(QolRules.MAX_REASON).append(",multi:false,required:false}}};\n")
                .append("function start(kind){var list=names();if(!list.length)return;var o=Object.assign({names:list},DLG[kind]);dlg(o).then(function(v){if(!v)return;var action=kind==='whitelist'?v.choice:kind;go(action,kind==='kick'?v.text:undefined,list,kind==='message'?v.text:'');});}\n")
                .append("function go(action,reason,list,text){\n")
                .append(" var b=new URLSearchParams();b.append('action',action);b.append('players',list.join(','));if(S)b.append('server',S);b.append('reason',reason||'');if(text)b.append('text',text);\n")
                .append(" bar.setAttribute('aria-busy','true');fetch((window.dashBasePath||'')+'/api/player-bulk/run',{method:'POST',credentials:'same-origin',headers:{'X-Requested-With':'dash-bulk-mutation','Content-Type':'application/x-www-form-urlencoded'},body:b.toString()})\n")
                .append(" .then(function(r){return r.json().then(function(d){return {status:r.status,d:d};});}).then(function(o){bar.removeAttribute('aria-busy');var d=o.d||{};\n")
                .append("  if(o.status===428&&d.reasonRequired){ask({title:t('Why is this action necessary?'),body:t(d.message||'Please enter a reason for this action.'),input:'line',inputLabel:t('Reason'),cta:t('Continue')}).then(function(why){if(why&&String(why).trim())go(action,String(why).trim(),list,text);});return;}\n")
                .append("  if(!d.ok){if(window.m3&&m3.toast)m3.toast(t(d.message||'Failed'));return;}sel={};sync();show(d);})\n")
                .append(" .catch(function(){bar.removeAttribute('aria-busy');if(window.m3&&m3.toast)m3.toast(t('Failed'));});}\n")
                .append("[['qb-wl','whitelist'],['qb-kick','kick'],['qb-msg','message']].forEach(function(p){var b=document.getElementById(p[0]);if(b)b.addEventListener('click',function(){start(p[1]);});});\n")
                .append("sync();})();</script>");
        return html.toString();
    }

    private static String barButton(String id, String icon, String label, String kind) {
        return "<button type=\"button\" id=\"" + id + "\" class=\"qb-btn\" data-kind=\"" + kind + "\"><span class=\"material-symbols-rounded\" aria-hidden=\"true\">"
                + icon + "</span><span>" + label + "</span></button>";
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
