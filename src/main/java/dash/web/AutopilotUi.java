package dash.web;

import dash.FeatureFlags;

import java.util.function.BooleanSupplier;
import java.util.function.Supplier;

/**
 * Autopilot surfaces of the panel: the dashboard card, the Intelligence hero and the presence state behind the
 * navigation badge and the status pill. Both views are drawn by one small script from {@code GET /api/autopilot}
 * (polled every 10 s, skeleton while loading, calm error state), so the numbers never disagree between pages.
 * Pure Java, identical in Dash, ForgeDash and FabricDash.
 */
public final class AutopilotUi {
    private AutopilotUi() {
    }

    /** What every page needs to know without asking the engine again: tint, badge and headline. */
    public record Presence(boolean on, int issues, int badge, String mode, String headline) {
        public static final Presence NONE = new Presence(false, 0, 0, "", "");
    }

    private static final BooleanSupplier DEFAULT_GATE = () -> FeatureFlags.enabled("intelligence");
    private static volatile BooleanSupplier featureGate = DEFAULT_GATE;
    private static volatile Supplier<Presence> presenceSource;
    private static volatile Presence cached = Presence.NONE;
    private static volatile long cachedAt;

    /** Called by the host once the engine exists (and with null when it is closed). */
    public static void setPresenceSource(Supplier<Presence> source) {
        presenceSource = source;
        cachedAt = 0L;
        cached = Presence.NONE;
    }

    /** Replaces the Intelligence feature check (tests render the pages without a running plugin); null restores it. */
    public static void setFeatureGate(BooleanSupplier gate) {
        featureGate = gate == null ? DEFAULT_GATE : gate;
    }

    /** True when the signed-in user may see Autopilot and the engine runs on this server. */
    public static boolean visible() {
        return presenceSource != null && HtmlTemplate.can(AutopilotApi.READ_PERMISSION) && featureGate.getAsBoolean();
    }

    /** Presence for the page shell; cached for five seconds so a page render never waits for the journal. */
    public static Presence presence() {
        Supplier<Presence> source = presenceSource;
        if (source == null || !visible()) return Presence.NONE;
        long now = System.currentTimeMillis();
        if (now - cachedAt > 5_000L) {
            try {
                Presence fresh = source.get();
                cached = fresh == null ? Presence.NONE : fresh;
            } catch (RuntimeException ex) {
                cached = Presence.NONE;
            }
            cachedAt = now;
        }
        return cached;
    }

    /** Attributes for {@code #m3-root} read by dash-m3.js (badge, pill tint, headline tooltip). */
    public static String rootAttributes() {
        Presence p = presence();
        if (!p.on()) return "";
        return " data-m3-ap=\"1\" data-m3-ap-issues=\"" + Math.max(0, p.issues()) + "\" data-m3-ap-badge=\"" + Math.max(0, p.badge())
                + "\" data-m3-ap-mode=\"" + M3.esc(p.mode()) + "\" data-m3-ap-headline=\"" + M3.esc(p.headline()) + "\"";
    }

    /** Count badge for the Intelligence navigation entry; empty when nothing needs attention. */
    public static String navBadge() {
        Presence p = presence();
        if (!p.on() || p.badge() <= 0) return "";
        int count = p.badge();
        return "<span class=\"m3-ap-badge\" role=\"img\" aria-label=\"" + (count == 1 ? "1 Autopilot item needs attention"
                : count + " Autopilot items need attention") + "\">" + (count > 9 ? "9+" : Integer.toString(count)) + "</span>";
    }

    // ------------------------------------------------------------------ markup

    /** The "Autopilot" card for the Dashboard; empty when the user cannot see Autopilot. */
    public static String dashboardCard() {
        if (!visible()) return "";
        return STYLES
                + "<section id=\"ap-card\" data-ap-live=\"card\" aria-labelledby=\"ap-card-title\" aria-busy=\"true\" style=\"background:var(--scl);border-radius:32px;padding:20px;display:flex;flex-direction:column;gap:12px;min-width:0;box-sizing:border-box\">"
                + "<div style=\"display:flex;align-items:center;gap:10px;flex-wrap:wrap\"><span class=\"material-symbols-rounded\" aria-hidden=\"true\" style=\"color:var(--p)\">auto_mode</span>"
                + "<h2 id=\"ap-card-title\" style=\"margin:0;font-size:16px;line-height:24px;font-weight:600;flex:1;min-width:0\">Autopilot</h2>"
                + "<span data-ap-mode-chip></span></div>"
                + "<div data-ap-body>" + skeleton() + "</div></section>"
                + script();
    }

    /** The Autopilot hero at the top of the Intelligence page; empty when the user cannot see Autopilot. */
    public static String hero() {
        if (!visible()) return "";
        return STYLES + TAB_STYLES
                + "<section id=\"ap-hero\" data-ap-live=\"hero\" aria-labelledby=\"ap-hero-title\" aria-busy=\"true\" style=\"background:var(--scl);border-radius:48px 48px 48px 16px;padding:24px 24px 20px;display:flex;flex-direction:column;gap:16px;min-width:0;box-sizing:border-box;position:relative;overflow:hidden\">"
                + "<div style=\"display:flex;align-items:center;gap:12px;flex-wrap:wrap\">"
                + M3.shapeIcon(0, 48, "var(--pc)", "var(--opc)", "auto_mode", 24, true)
                + "<div style=\"flex:1 1 220px;min-width:0\"><div style=\"font-size:12px;font-weight:700;letter-spacing:.6px;color:var(--p)\">AUTOPILOT</div>"
                + "<h2 id=\"ap-hero-title\" style=\"margin:0;font-size:24px;line-height:32px;font-weight:700;font-variation-settings:'wdth' 112\">Finds what broke and fixes it safely</h2></div>"
                + "<span data-ap-mode-chip></span></div>"
                + "<div data-ap-body>" + skeleton() + "</div></section>"
                + script() + AutopilotExtrasUi.script();
    }

    private static String skeleton() {
        return "<div data-m3-skel aria-hidden=\"true\"><span class=\"m3-skel m3-skel-text\" style=\"width:62%;height:22px\"></span>"
                + "<span class=\"m3-skel m3-skel-text\" style=\"width:44%\"></span><span class=\"m3-skel m3-skel-text\" style=\"width:54%\"></span></div>"
                + "<span class=\"m3-sr\" role=\"status\">Loading Autopilot status</span>";
    }

    private static String script() {
        return "<script>" + RUNTIME + "</script>";
    }

    /** The four sections below the findings (hero only): tab bar, journal timeline, settings groups. */
    private static final String TAB_STYLES = """
            <style>
            .apt{background:var(--bg);border-radius:28px;min-width:0;container-type:inline-size}
            .apt [hidden]{display:none!important}
            .apt-bar{position:relative;display:flex;padding:0 12px;border-bottom:1px solid var(--olv)}
            .apt-tab{min-height:60px;padding:0 20px;border:0;background:transparent;color:var(--onv);font-family:inherit;font-size:14px;font-weight:600;display:inline-flex;align-items:center;justify-content:center;gap:8px;cursor:pointer;border-radius:16px 16px 0 0;min-width:0;transition:color .2s,background .2s}
            .apt-tab:first-child{border-top-left-radius:24px}
            .apt-tab .material-symbols-rounded{font-size:22px}
            .apt-tab:hover{background:var(--scl);color:var(--on)}
            .apt-tab[aria-selected=true]{color:var(--p)}
            .apt-tab[aria-selected=true] .material-symbols-rounded{font-variation-settings:'FILL' 1}
            .apt-tab:focus-visible{outline:3px solid var(--p);outline-offset:-4px}
            .apt-n{height:22px;min-width:22px;box-sizing:border-box;padding:0 7px;border-radius:11px;background:var(--sch);color:var(--onv);font-size:12px;font-weight:700;font-variant-numeric:tabular-nums;display:inline-flex;align-items:center;justify-content:center;white-space:nowrap}
            .apt-tab[aria-selected=true] .apt-n{background:var(--pc);color:var(--opc)}
            .apt-ind{position:absolute;left:0;bottom:-1px;height:3px;width:0;border-radius:3px 3px 0 0;background:var(--p);pointer-events:none;transition:transform .35s cubic-bezier(.2,.9,.25,1),width .35s cubic-bezier(.2,.9,.25,1)}
            .apt-in{padding:24px;display:flex;flex-direction:column;gap:16px;min-width:0}
            .apt-in h4{margin:0}
            .apt-chips{display:flex;gap:8px;flex-wrap:wrap}
            .apt-chip{min-height:48px;padding:0 16px;border-radius:14px;border:1px solid var(--olv);background:transparent;color:var(--onv);font-family:inherit;font-size:13px;font-weight:600;display:inline-flex;align-items:center;gap:8px;cursor:pointer;transition:background .2s,border-radius .3s}
            .apt-chip b{font-variant-numeric:tabular-nums;color:var(--on)}
            .apt-chip:hover{background:var(--scl)}
            .apt-chip[aria-pressed=true]{background:var(--sc2);color:var(--osc2);border-color:transparent;border-radius:24px}
            .apt-chip[aria-pressed=true] b{color:inherit}
            .apt-chip:focus-visible{outline:3px solid var(--p);outline-offset:2px}
            .apt-empty{display:flex;gap:18px;align-items:flex-start;padding:8px 0;max-width:760px}
            .apt-empty strong{display:block;font-size:18px;line-height:26px;font-weight:650}
            .apt-empty p{margin:2px 0 0;font-size:14px;line-height:21px;color:var(--onv)}
            .apj{list-style:none;margin:0;padding:0}
            .apj-h{font-size:13px;line-height:20px;font-weight:700;color:var(--onv);padding:4px 0 0 72px;margin-bottom:-12px!important}
            .apj-i{position:relative;display:grid;grid-template-columns:56px 36px minmax(0,5fr) minmax(0,6fr) auto;gap:2px 16px;align-items:center;padding:10px 0;min-height:56px;box-sizing:border-box}
            .apj-i::before{content:"";position:absolute;left:89px;top:0;bottom:0;width:2px;background:var(--olv)}
            .apj-i:first-child::before{top:50%}.apj-i:last-child::before{bottom:50%}.apj-i:only-child::before{display:none}
            .apj-t{font-size:13px;color:var(--onv);font-variant-numeric:tabular-nums;text-align:right;line-height:17px}
            .apj-t b{display:block;font-weight:600;color:var(--on);white-space:nowrap}
            .apj-d{position:relative;width:36px;height:36px;border-radius:12px;display:grid;place-items:center;box-shadow:0 0 0 4px var(--bg)}
            .apj-m,.apj-x{min-width:0;overflow-wrap:anywhere}
            .apj-n{font-weight:600;font-size:15px;line-height:22px}
            .apj-s{display:flex;flex-wrap:wrap;font-size:13px;line-height:18px;color:var(--onv)}
            .apj-s span:not(:last-child)::after{content:"\\00b7";margin:0 7px}
            .apj-x{display:flex;flex-direction:column;gap:4px;align-items:flex-start}
            .apj-c{display:flex;gap:6px;flex-wrap:wrap;align-items:center}
            .aps{display:flex;flex-direction:column;gap:20px;margin:0}
            .aps-grid{display:grid;grid-template-columns:repeat(4,minmax(0,1fr));gap:12px}
            .aps-g{border:1px solid var(--olv);border-radius:20px;padding:18px;display:flex;flex-direction:column;gap:18px;min-width:0}
            .aps-g h4{display:flex;align-items:center;gap:8px;font-size:15px;line-height:22px;font-weight:650}
            .aps-g>p{margin:-6px 0 0}
            .aps-sw{display:flex;align-items:center;gap:16px;min-height:52px}
            .aps-sw>div{flex:1;min-width:0;font-size:14px;line-height:20px}
            .aps-save{display:flex;gap:14px;align-items:center;flex-wrap:wrap}
            .aps-dirty{font-size:13px;font-weight:600;color:var(--warn)}
            .aps-lock{display:flex;gap:10px;align-items:center;color:var(--onv);font-size:14px}
            @container (max-width:1180px){.aps-grid{grid-template-columns:repeat(2,minmax(0,1fr))}}
            @container (max-width:860px){.apj-i{grid-template-columns:56px 36px minmax(0,1fr) auto;align-items:start}.apj-t{padding-top:8px}.apj-x{grid-column:3;grid-row:2}.apj-u{grid-column:4;grid-row:1/3}.apj-i::before,.apj-i:first-child::before{top:0}.apj-i:first-child::before{top:20px}.apj-i:last-child::before{bottom:auto;height:20px}}
            @container (max-width:600px){.aps-grid{grid-template-columns:minmax(0,1fr)}.apt-in{padding:18px 16px 20px}
            .apt-bar{padding:0 4px}.apt-tab{flex:1 1 0;flex-direction:column;gap:2px;padding:8px 2px;min-height:64px;font-size:12px;line-height:16px;position:relative}.apt-l{text-align:center}
            .apt-n{position:absolute;top:4px;left:calc(50% + 6px);height:18px;min-width:18px;padding:0 5px;font-size:11px}
            .apj-h{padding-left:50px}.apj-i{grid-template-columns:36px minmax(0,1fr);gap:2px 14px;padding:12px 0}.apj-i::before{left:17px}.apj-d{grid-column:1;grid-row:1/3}.apj-t{grid-column:2;grid-row:1;text-align:left;padding:0;font-size:12px;line-height:16px}.apj-t b{display:inline}.apj-m{grid-column:2;grid-row:2}.apj-x{grid-column:2;grid-row:3}.apj-u{grid-column:2;grid-row:4}.apj-u>*{margin-top:6px}
            .aps-save>button{flex:1}}
            @media (prefers-reduced-motion:reduce){.apt-ind,.apt-tab,.apt-chip{transition:none}}
            </style>
            """;

    private static final String STYLES = """
            <style>
            .ap-grid{display:grid;grid-template-columns:repeat(auto-fit,minmax(min(300px,100%),1fr));gap:12px;align-items:start}
            .ap-box{background:var(--bg);border-radius:24px;padding:16px;display:flex;flex-direction:column;gap:8px;min-width:0}
            .ap-box h3{margin:0;font-size:15px;line-height:22px;font-weight:650;display:flex;align-items:center;gap:8px}
            .ap-box h3 .material-symbols-rounded{font-size:20px;color:var(--p)}
            .ap-box ul{margin:0;padding:0;list-style:none;display:flex;flex-direction:column;gap:6px}
            .ap-box li{display:flex;gap:8px;align-items:flex-start;font-size:14px;line-height:20px;overflow-wrap:anywhere}
            .ap-muted{font-size:13px;line-height:18px;color:var(--onv);overflow-wrap:anywhere}
            .ap-ev{font:12px/18px 'JetBrains Mono',monospace;overflow-wrap:anywhere;white-space:pre-wrap;background:var(--scl);border-radius:12px;padding:8px 10px;color:var(--on)}
            .ap-seg{display:flex;gap:2px;flex-wrap:wrap}
            .ap-seg button[disabled]{opacity:.6;cursor:not-allowed}
            @media (max-width:520px){.ap-seg{display:grid;grid-template-columns:1fr 1fr;gap:6px;width:100%}.ap-seg button{border-radius:20px!important;justify-content:center}}
            </style>
            """;

    /**
     * One script serves both views. It renders from {@code /api/autopilot}, never trusts a string (everything goes
     * through esc()), keeps typed input and opened sections while it refreshes, and posts the normal /action forms
     * through m3.post so CSRF, guardrails and audit are the server's.
     */
    private static final String RUNTIME = """
            (function(){
            var m3=window.m3,host=document.querySelector('[data-ap-live]');
            if(!m3||!host)return;
            var kind=host.getAttribute('data-ap-live'),body=host.querySelector('[data-ap-body]'),chipHost=host.querySelector('[data-ap-mode-chip]');
            var S={data:null,fails:0,busy:false,sel:0,skew:0,jf:'all',jall:false,tab:null};
            var MODES=[['OFF','power_settings_new','Off'],['SUGGEST','lightbulb','Suggest'],['APPROVE','approval','Approve'],['AUTO','bolt','Auto']];
            var MODE_TEXT={OFF:'Autopilot does nothing and any queued action is cancelled.',SUGGEST:'Problems are diagnosed and shown. Nothing on the server is changed.',APPROVE:'Fixes are queued until an operator approves them.',AUTO:'Safe, reversible fixes run on their own when Autopilot is sure enough.'};
            var MODE_TONE={OFF:'neutral',SUGGEST:'info',APPROVE:'primary',AUTO:'tertiary'};
            var TONES={ok:['var(--okc)','var(--onokc)'],warn:['var(--warnc)','var(--onwarnc)'],err:['var(--ec)','var(--oec)'],info:['var(--sc2)','var(--osc2)'],primary:['var(--pc)','var(--opc)'],tertiary:['var(--tc)','var(--otc)'],neutral:['var(--schh)','var(--onv)']};
            var RESULTS={QUEUED:['Waiting for approval','warn'],EXECUTED:['Done','ok'],PENDING_VERIFY:['Done, checking','info'],RESOLVED:['Fixed','ok'],STILL_FAILING:['Did not help','err'],UNVERIFIED:['Done, not verified','neutral'],UNDONE:['Undone','neutral'],FAILED:['Failed','err'],REJECTED:['Rejected','neutral'],CANCELLED:['Cancelled','neutral'],RUNNING:['Running','info']};
            var OUTCOMES={EXECUTE:['Runs automatically','ok'],QUEUE:['Needs your approval','warn'],SUGGEST:['Suggested only','info'],BLOCKED:['Blocked','neutral']};
            function esc(s){return m3.esc(s);}
            function num(x){return +x||0;}
            function cname(c){return String(c||'').replace(/^[a-z]+:/,'');}
            function now(){return Date.now()+S.skew;}
            function ago(t){if(!t)return '';var s=Math.max(0,Math.round((now()-t)/1000));if(s<45)return 'just now';var m=Math.round(s/60);if(m<60)return m+' min ago';var h=Math.round(m/60);if(h<48)return h+' h ago';return Math.round(h/24)+' d ago';}
            function chip(text,tone){var c=TONES[tone]||TONES.neutral;return '<span style="height:24px;padding:0 10px;border-radius:12px;background:'+c[0]+';color:'+c[1]+';font-size:12px;font-weight:700;display:inline-flex;align-items:center;gap:4px;white-space:nowrap;flex:none">'+esc(text)+'</span>';}
            function icon(name,size,style){return '<span class="material-symbols-rounded" aria-hidden="true" style="font-size:'+(size||20)+'px;'+(style||'')+'">'+name+'</span>';}
            function btn(k,ic,label,attrs){var bg,fg,border='0',radius='20px',hover='border-radius:14px';
              if(k==='filled'){bg='var(--p)';fg='var(--op)';radius='16px';hover='border-radius:24px';}
              else if(k==='tonal'){bg='var(--sc2)';fg='var(--osc2)';}
              else if(k==='danger'){bg='var(--ec)';fg='var(--oec)';}
              else if(k==='outline'){bg='transparent';fg='var(--p)';border='1px solid var(--ol)';hover='background:var(--scl)';}
              else{bg='transparent';fg='var(--p)';hover='background:var(--sch)';}
              return '<button type="button" '+(attrs||'')+' style="min-height:48px;padding:0 18px;border:'+border+';border-radius:'+radius+';background:'+bg+';color:'+fg+';font-size:14px;font-weight:600;display:inline-flex;align-items:center;justify-content:center;gap:8px;cursor:pointer;white-space:nowrap;flex:none;box-sizing:border-box" style-hover="'+hover+'">'+(ic?icon(ic,20):'')+esc(label)+'</button>';}
            function link(k,ic,label,href){var b=btn(k,ic,label,'');return b.replace('<button type="button"  style="','<a href="'+esc(href)+'" class="m3b" style="').replace('</button>','</a>');}
            function cf(ic,title,text,cta,danger){return 'data-confirm="'+esc(title)+'" data-confirm-body="'+esc(text)+'" data-confirm-cta="'+esc(cta)+'" data-confirm-icon="'+esc(ic)+'"'+(danger?' data-confirm-danger':'');}
            function row(ic,title,sub,trailing){return '<div style="display:flex;align-items:center;gap:12px;padding:10px 14px;border-radius:16px;background:var(--bg);min-width:0;flex-wrap:wrap">'+(ic?icon(ic,20,'color:var(--onv)'):'')+'<div style="flex:1 1 200px;min-width:0"><div style="font-weight:600;overflow-wrap:anywhere">'+title+'</div>'+(sub?'<div class="ap-muted" style="font-size:12px;line-height:16px">'+sub+'</div>':'')+'</div>'+(trailing?'<div style="display:flex;gap:8px;flex-wrap:wrap">'+trailing+'</div>':'')+'</div>';}
            function label(type,target){var t=target?' '+esc(target):'';
              switch(type){case 'QUARANTINE_ARTIFACT':return 'Quarantine'+t;case 'APPLY_RETENTION':return 'Clean up expired logs and backups';case 'RESTORE_CONFIG_FROM_SNAPSHOT':return 'Restore the configuration from a snapshot';case 'RESTART_SERVER':return 'Restart the server';case 'CAPTURE_SNAPSHOT':return 'Capture a restore point';case 'NOTIFY':return 'Notify operators';default:return esc(type);}}
            function sig(t){var h=5381,i;for(i=0;i<t.length;i++)h=((h<<5)+h+t.charCodeAt(i))|0;return t.length+':'+h;}
            function focusKey(el){var a=document.activeElement;if(!a||a===el||!el.contains(a))return null;if(a.name)return {q:'[name="'+a.name+'"]',s:a.selectionStart,e:a.selectionEnd};
              var q='';['data-ap-act','data-apx','data-id','data-v','data-mode','data-i','data-on','href'].forEach(function(n){var x=a.getAttribute(n);if(x!==null&&n!=='data-on')q+='['+n+'="'+x.replace(/["\\\\]/g,'\\\\$&')+'"]';});
              if(!q&&a.tagName==='SUMMARY'&&a.parentNode.getAttribute('data-k'))q='details[data-k="'+a.parentNode.getAttribute('data-k')+'"]>summary';return q?{q:q}:null;}
            function setSec(el,html){if(!el)return;var key=sig(html);if(el.getAttribute('data-h')===key)return;
              var open={},fk=focusKey(el);[].forEach.call(el.querySelectorAll('details[data-k]'),function(d){open[d.getAttribute('data-k')]=d.open;});
              el.innerHTML=html;el.setAttribute('data-h',key);
              [].forEach.call(el.querySelectorAll('details[data-k]'),function(d){var k=d.getAttribute('data-k');if(open[k]!==undefined)d.open=open[k];});
              if(fk){var f=null;try{f=el.querySelector(fk.q);}catch(e){}if(f){f.focus({preventScroll:true});if(fk.s!=null)try{f.setSelectionRange(fk.s,fk.e);}catch(e){}}}}
            function statusTone(j,top){var s=j.status;if(s.mode==='OFF')return['neutral','power_settings_new'];if(top)return[top.severity==='critical'?'err':'warn','warning'];return['ok','check_circle'];}
            function headline(j){var s=j.status;if(s.mode!=='OFF'&&!s.evaluated)return 'Starting up, the first check runs shortly';return s.headline;}
            function subline(j){var s=j.status,p=[];if(s.evaluated)p.push('Checked '+ago(s.lastEvaluatedAt));if(num(s.autoActions24h)>0)p.push(s.autoActions24h+(s.autoActions24h===1?' automatic action':' automatic actions')+' in 24 h');if(s.paused)p.push('paused while a backup or restore runs');else if(s.pausedReason&&s.mode!=='OFF'&&/failed/.test(s.pausedReason))p.push(s.pausedReason);return esc(p.join(' · '));}
            function tile(tone,ic){var c=TONES[tone];return '<span style="width:48px;height:48px;border-radius:16px;background:'+c[0]+';color:'+c[1]+';display:grid;place-items:center;flex:none">'+icon(ic,26,'font-variation-settings:\\'FILL\\' 1')+'</span>';}
            /* ---- dashboard card ---- */
            function cardHtml(j){var s=j.status,v=j.viewer||{},top=j.top,last=j.lastAction,pend=j.pending||[],t=statusTone(j,top),h='';
              h+='<div style="display:flex;align-items:center;gap:14px;flex-wrap:wrap">'+tile(t[0],t[1])+'<div style="flex:1 1 240px;min-width:0"><div role="status" aria-live="polite" style="font-size:20px;line-height:28px;font-weight:700;font-variation-settings:\\'wdth\\' 112;overflow-wrap:anywhere">'+esc(headline(j))+'</div><div class="ap-muted">'+subline(j)+'</div></div>';
              h+='<div style="display:flex;gap:8px;flex-wrap:wrap">'+link(pend.length||top?'filled':'tonal','fact_check','Review','/intelligence')+'</div></div>';
              var rows='';
              pend.slice(0,2).forEach(function(e){rows+=row('approval','Waiting for approval: '+label(e.action,e.target),esc(e.culprit?cname(e.culprit)+' · ':'')+num(e.confidence)+'% sure · '+esc(ago(e.createdAt)),v.canWrite?approveBtn(e)+btn('text','close','Reject','data-ap-act="reject" data-id="'+esc(e.id)+'" aria-label="Reject: '+esc(e.action+' '+(e.target||''))+'"'):'');});
              if(pend.length>2)rows+='<div class="ap-muted" style="padding:0 14px">+'+(pend.length-2)+' more waiting for approval</div>';
              if(last){var r=RESULTS[last.result]||[last.result,'neutral'];rows+=row('history','Last action: '+label(last.action,last.target),esc((last.actor==='autopilot'?'Autopilot':last.actor)+' · '+ago(last.executedAt||last.createdAt)+' · ')+chip(r[0],r[1]),v.canWrite&&last.undoable?undoBtn(last):'');}
              else if(!pend.length)rows+=row('history','No automatic actions yet','Autopilot lists everything it does here, with a way to undo it.','');
              h+='<div style="display:flex;flex-direction:column;gap:2px">'+rows+'</div>';return h;}
            function approveBtn(e){var risky=e.risk==='MEDIUM'||e.risk==='HIGH'||e.needsRestart;
              var attrs='data-ap-act="approve" data-id="'+esc(e.id)+'" aria-label="Approve: '+esc(e.action+' '+(e.target||''))+'"';
              if(risky)attrs+=' '+cf(e.action==='RESTART_SERVER'?'restart_alt':'approval',e.action==='RESTART_SERVER'?'Restart the server?':'Approve this action?',approveText(e),'Approve',e.action==='RESTART_SERVER');
              return btn('filled','check','Approve',attrs);}
            function approveText(e){var t=e.target?String(e.target):'';
              switch(e.action){
                case 'QUARANTINE_ARTIFACT':return 'Autopilot captures a restore point, then moves '+(t||'the file')+' out of the __W0__ folder. It stays there until you undo it, and it only takes effect after the next restart.';
                case 'RESTART_SERVER':return 'The server restarts a few seconds after you approve. Players who are online are disconnected.';
                case 'RESTORE_CONFIG_FROM_SNAPSHOT':return 'The tracked configuration files and __W1__ jars are put back to an earlier snapshot. Changes made since then are replaced.';
                case 'APPLY_RETENTION':return 'Expired logs, crash reports and old backups are deleted according to your retention policy.';
                default:return 'Autopilot runs this action and records it in the journal.';}}
            function undoBtn(e){var attrs='data-ap-act="undo" data-id="'+esc(e.id)+'" aria-label="Undo: '+esc(e.action+' '+(e.target||''))+'"';
              if(e.undoKind==='snapshot')attrs+=' '+cf('settings_backup_restore','Restore the snapshot?','This puts the tracked configuration files and __W2__ jars back to how they were before the action. Changes made since then are replaced.','Restore',true);
              return btn('tonal','undo','Undo',attrs);}
            /* ---- hero ---- */
            function modeBlock(j){var s=j.settings,v=j.viewer||{},can=!!v.mainAdmin,cur=j.status.mode,h='<div style="display:flex;flex-direction:column;gap:8px"><div class="ap-seg" role="group" aria-label="Autopilot mode">';
              MODES.forEach(function(m,i){var on=m[0]===cur,rad=on?'24px':i===0?'24px 8px 8px 24px':i===MODES.length-1?'8px 24px 24px 8px':'8px';
                var attrs='aria-pressed="'+on+'" data-ap-act="mode" data-mode="'+m[0]+'"'+(can?'':' disabled aria-disabled="true"');
                if(m[0]==='AUTO'&&!on)attrs+=' '+cf('bolt','Switch Autopilot to Auto?','Autopilot will quarantine __W3__ mod it is blamed for on its own when it is at least '+num(s.minConfidence)+'% sure. It captures a restore point first, writes every step to the journal and every step can be undone. Switching the mode back to Off stops it at once.','Enable Auto',true);
                h+='<button type="button" '+attrs+' style="min-height:48px;padding:0 18px;border:0;border-radius:'+rad+';background:'+(on?'var(--p)':'var(--sch)')+';color:'+(on?'var(--op)':'var(--onv)')+';font-size:15px;font-weight:600;display:inline-flex;align-items:center;gap:8px;cursor:pointer;white-space:nowrap;box-sizing:border-box" '+(on?'':'style-hover="border-radius:16px"')+'>'+icon(m[1],20,'font-variation-settings:\\'FILL\\' '+(on?1:0))+m[2]+'</button>';});
              h+='</div><div class="ap-muted">'+esc(MODE_TEXT[cur]||'')+(can?'':' Only the main admin can change the mode and the settings.')+'</div></div>';return h;}
            function diagTop(j,d){var s=j.settings,col=d.confidence>=num(s.minConfidence)?'var(--p)':'var(--t)',t=d.severity==='critical'?'err':'warn',cu=d.culprit||{},h='';
              h+='<div style="display:flex;gap:20px;flex-wrap:wrap;align-items:center;background:var(--bg);border-radius:24px;padding:20px">';
              h+='<div style="position:relative;width:112px;height:112px;flex:none"><m3-ring value="'+(num(d.confidence)/100).toFixed(2)+'" size="112" stroke="9" waves="10" amp="3" color="'+col+'" track="var(--sc2)" role="img" aria-label="'+num(d.confidence)+' percent sure" style="position:absolute;inset:0"></m3-ring><div style="position:absolute;inset:0;display:flex;flex-direction:column;align-items:center;justify-content:center"><span style="font-size:30px;line-height:32px;font-weight:800;font-variation-settings:\\'wdth\\' 125">'+num(d.confidence)+'%</span><span style="font-size:11px;color:var(--onv)">sure</span></div></div>';
              h+='<div style="flex:1 1 260px;min-width:0;display:flex;flex-direction:column;gap:6px"><div style="display:flex;gap:6px;flex-wrap:wrap">'+chip(d.severity==='critical'?'Critical':'Warning',t)+chip(String(d.category||'').replace(/_/g,' ').toLowerCase(),'neutral')+chip(d.status==='AWAITING_APPROVAL'?'Waiting for approval':d.status==='MITIGATING'?'Fix applied, checking':d.status==='ESCALATED'?'Needs a human':'Open',d.status==='OPEN'?'info':'primary')+'</div>';
              h+='<div style="font-size:20px;line-height:28px;font-weight:700;overflow-wrap:anywhere">'+esc(d.title)+'</div>';
              if(d.summary)h+='<div class="ap-muted" style="font-size:14px;line-height:20px">'+esc(d.summary)+'</div>';
              if(cu.name)h+='<div style="font-size:14px;line-height:20px;overflow-wrap:anywhere"><strong>Culprit:</strong> '+esc(cu.name)+(cu.file?' <span class="ap-muted">('+esc(cu.file)+')</span>':'')+(cu.basis?'<div class="ap-muted">'+esc(cu.basis)+'</div>':'')+'</div>';
              h+='<div class="ap-muted">First seen '+esc(ago(d.firstSeen))+' · last seen '+esc(ago(d.lastSeen))+' · '+num(d.occurrences)+(num(d.occurrences)===1?' occurrence':' occurrences')+'</div></div></div>';return h;}
            function factorsBox(d){var h='<div class="ap-box"><h3>'+icon('balance')+'Why we think this</h3><ul>';
              (d.factors||[]).forEach(function(f){var p=num(f.points),tone=p>=0?'ok':'err';h+='<li>'+chip((p>0?'+':p<0?String.fromCharCode(8722):'')+Math.abs(p),tone)+'<span style="flex:1;min-width:0">'+esc(f.label)+'</span></li>';});
              if(!(d.factors||[]).length)h+='<li class="ap-muted">No factors were recorded.</li>';return h+'</ul></div>';}
            function mindBox(d){var h='<div class="ap-box"><h3>'+icon('psychology_alt')+'What would change my mind</h3><ul>';
              (d.changeMyMind||[]).forEach(function(x){h+='<li>'+icon('chevron_right',18,'color:var(--onv);flex:none')+'<span>'+esc(x)+'</span></li>';});
              if(!(d.changeMyMind||[]).length)h+='<li class="ap-muted">Nothing is missing: all expected evidence is present.</li>';return h+'</ul></div>';}
            function evidenceBox(d){var ev=d.evidence||[],h='<div class="ap-box"><h3>'+icon('receipt_long')+'Evidence from the log</h3>';
              if(!ev.length)return h+'<div class="ap-muted">No log lines are attached to this finding.</div></div>';
              h+='<div style="display:flex;flex-direction:column;gap:4px">';ev.slice(0,3).forEach(function(e){h+='<div class="ap-ev"><span style="color:var(--onv)">line '+num(e.line)+'</span> '+esc(e.text)+'</div>';});h+='</div>';
              if(ev.length>3){h+='<details data-k="ev-'+esc(d.id)+'"><summary style="min-height:48px;display:flex;align-items:center;cursor:pointer;color:var(--p);font-weight:600">Show '+(ev.length-3)+' more</summary><div style="display:flex;flex-direction:column;gap:4px">';ev.slice(3).forEach(function(e){h+='<div class="ap-ev"><span style="color:var(--onv)">line '+num(e.line)+'</span> '+esc(e.text)+'</div>';});h+='</div></details>';}
              return h+'</div>';}
            function altBox(d){var al=d.alternatives||[];if(!al.length)return '';var h='<div class="ap-box"><h3>'+icon('shuffle')+'Other possibilities</h3><ul>';
              al.forEach(function(a){h+='<li>'+chip(num(a.confidence)+'%','neutral')+'<span style="flex:1;min-width:0"><strong>'+esc(a.title)+'</strong><div class="ap-muted">'+esc(a.reasoning)+'</div></span></li>';});return h+'</ul></div>';}
            function planBox(d,j){var pl=d.plan||[],jr=(j&&j.journal)||[];var h='<div class="ap-box"><h3>'+icon('route')+'What Autopilot will do</h3><ul>';
              if(d.snooze){var sn=d.snooze,vw=(j&&j.viewer)||{};h+='<li style="flex-wrap:wrap">'+chip('Snoozed','info')+'<span style="flex:1 1 180px;min-width:0"><strong>'+(sn.never?'Snoozed for good':'Snoozed until '+esc(new Date(num(sn.until)).toLocaleString()))+'</strong><div class="ap-muted">An operator'+(sn.rejectedBy?' ('+esc(sn.rejectedBy)+')':'')+' rejected this '+esc(ago(sn.rejectedAt))+'. It comes back earlier if the problem gets worse.</div></span>'+(vw.canWrite?btn('tonal','replay','Propose again now','data-ap-act="unsnooze" data-id="'+esc(d.id)+'"'):'')+'</li>';}
              pl.forEach(function(p){var o=OUTCOMES[p.outcome]||[p.outcome,'neutral'];if(p.outcome==='BLOCKED'&&/^Snoozed/.test(p.reason||''))o=['Snoozed','info'];
                if(p.outcome==='BLOCKED'&&/already (queued|notified)/.test(p.reason||'')){
                  /* say what really happened to this very action, not what the finding as a whole is doing */
                  var hit=null;jr.forEach(function(e){if(!hit&&e.diagnosisId===d.id&&e.action===p.action&&(e.target||'')===(p.target||''))hit=e;});
                  o=(hit&&RESULTS[hit.result]&&hit.result!=='CANCELLED')?RESULTS[hit.result]:['Already handled','neutral'];}
                h+='<li>'+chip(o[0],o[1])+'<span style="flex:1;min-width:0"><strong>'+label(p.action,p.target)+'</strong><div class="ap-muted">'+esc(p.reason)+'</div></span></li>';});
              if(!pl.length)h+='<li class="ap-muted">No action is recommended for this finding. It is shown so you can look at it.</li>';return h+'</ul></div>';}
            function diagHtml(j){var ds=j.diagnoses||[];if(!ds.length){
                var s=j.status;return '<div class="ap-box" style="flex-direction:row;align-items:center;gap:14px">'+tile(s.mode==='OFF'?'neutral':'ok',s.mode==='OFF'?'power_settings_new':'check_circle')+'<div style="min-width:0"><div role="status" aria-live="polite" style="font-size:20px;line-height:28px;font-weight:700;overflow-wrap:anywhere">'+esc(headline(j))+'</div><div class="ap-muted">'+subline(j)+(j.scan&&j.scan.lines?(subline(j)?' · ':'')+num(j.scan.lines)+' log lines read, '+num(j.scan.noise)+' known harmless':'')+'</div></div></div>';}
              if(S.sel>=ds.length)S.sel=0;var d=ds[S.sel],h='';
              if(ds.length>1){h+='<div role="group" aria-label="Findings" style="display:flex;gap:6px;flex-wrap:wrap">';ds.forEach(function(x,i){var on=i===S.sel;h+='<button type="button" aria-pressed="'+on+'" data-ap-act="select" data-i="'+i+'" style="min-height:48px;max-width:100%;padding:0 14px;border:1px solid '+(on?'var(--sc2)':'var(--olv)')+';border-radius:'+(on?'12px':'20px')+';background:'+(on?'var(--sc2)':'transparent')+';color:'+(on?'var(--osc2)':'var(--onv)')+';font-weight:600;cursor:pointer;display:flex;align-items:center;gap:6px;overflow:hidden;text-overflow:ellipsis;white-space:nowrap">'+esc((x.culprit&&x.culprit.name)||x.title)+' · '+num(x.confidence)+'%</button>';});h+='</div>';}
              h+=diagTop(j,d)+'<div class="ap-grid">'+factorsBox(d)+mindBox(d)+evidenceBox(d)+planBox(d,j)+altBox(d)+'</div>';return h;}
            function pendingHtml(j){var pend=j.pending||[],v=j.viewer||{};if(!pend.length)return '';var h='<div style="display:flex;flex-direction:column;gap:6px"><div style="font-size:15px;font-weight:650;display:flex;align-items:center;gap:8px">'+icon('approval',20,'color:var(--p)')+'Waiting for approval '+chip(String(pend.length),'warn')+'</div><div style="display:flex;flex-direction:column;gap:2px">';
              pend.forEach(function(e){h+=row(null,label(e.action,e.target),esc((e.culprit?cname(e.culprit)+' · ':'')+num(e.confidence)+'% sure · '+ago(e.createdAt)+(e.detail?' · '+e.detail:'')),v.canWrite?approveBtn(e)+btn('outline','close','Reject','data-ap-act="reject" data-id="'+esc(e.id)+'" aria-label="Reject: '+esc(e.action+' '+(e.target||''))+'"'):chip(v.canWrite?'':'Read only','neutral'));});
              return h+'</div></div>';}
            /* ---- journal: a timeline, grouped by day ---- */
            var DOTS={EXECUTED:'check',RESOLVED:'check',PENDING_VERIFY:'hourglass_top',RUNNING:'hourglass_top',UNVERIFIED:'help',STILL_FAILING:'close',FAILED:'error',REJECTED:'block',CANCELLED:'block',UNDONE:'undo'};
            var JF=[['all','All'],['ok','Worked'],['check','Not checked yet'],['bad','Did not work'],['stop','Stopped or undone']];
            var JG={EXECUTED:'ok',RESOLVED:'ok',PENDING_VERIFY:'check',RUNNING:'check',UNVERIFIED:'check',STILL_FAILING:'bad',FAILED:'bad',REJECTED:'stop',CANCELLED:'stop',UNDONE:'stop'};
            function lang(){return document.documentElement.lang||undefined;}
            function two(n){return (n<10?'0':'')+n;}
            function dayKey(t){var d=new Date(t);return d.getFullYear()+'-'+two(d.getMonth()+1)+'-'+two(d.getDate());}
            function dayName(t){var k=dayKey(t);return k===dayKey(now())?'Today':k===dayKey(now()-86400000)?'Yesterday':now()-t<7*86400000?'Last 7 days':'Older';}
            function shortDay(t){return new Date(t).toLocaleDateString(lang(),{day:'numeric',month:'short'});}
            function journalRow(e,v,old){var r=RESULTS[e.result]||[e.result,'neutral'],who=e.result==='REJECTED'&&e.decidedBy?e.decidedBy+' rejected':e.decidedBy&&e.decidedBy!==e.actor?e.decidedBy+' approved':(e.actor==='autopilot'?'Autopilot':e.actor),t=num(e.executedAt)||num(e.createdAt),d=new Date(t),c=TONES[r[1]]||TONES.neutral;
              var h='<li class="apj-i"><time class="apj-t" datetime="'+esc(d.toISOString())+'" title="'+esc(d.toLocaleString(lang()))+'">'+(old?'<b>'+esc(shortDay(t))+'</b> ':'')+two(d.getHours())+':'+two(d.getMinutes())+'</time>';
              h+='<span class="apj-d" aria-hidden="true" style="background:'+c[0]+';color:'+c[1]+'">'+icon(DOTS[e.result]||'bolt',20)+'</span>';
              h+='<div class="apj-m"><div class="apj-n">'+label(e.action,e.target)+(cname(e.culprit)&&e.action!=='QUARANTINE_ARTIFACT'?' '+esc('('+cname(e.culprit)+')'):'')+'</div><div class="apj-s">'+(e.title?'<span>'+esc(e.title)+'</span>':'')+'<span>'+esc(who)+'</span>'+(e.confidence?'<span>'+num(e.confidence)+'% sure</span>':'')+'</div></div>';
              h+='<div class="apj-x"><div class="apj-c">'+chip(r[0],r[1])+(e.verification&&e.verification!==e.result&&(e.result==='UNDONE'||e.verification==='STILL_FAILING')?chip('Check: '+String(e.verification).toLowerCase().replace(/_/g,' '),e.verification==='RESOLVED'?'ok':'neutral'):'')+(e.undoneBy?'<span class="ap-muted">'+esc('Undone by '+e.undoneBy)+'</span>':'')+'</div>'+(e.detail?'<div class="ap-muted">'+esc(e.detail)+'</div>':'')+'</div>';
              return h+'<div class="apj-u">'+(v.canWrite&&e.undoable?undoBtn(e):'')+'</div></li>';}
            function journalHtml(j){var jr=(j.journal||[]).filter(function(e){return e.result!=='QUEUED';}),v=j.viewer||{},h='';
              if(!jr.length)return emptyBox('history','Nothing has been done yet','Every action Autopilot takes or proposes is recorded here, with a way to undo it.');
              var n={all:jr.length};jr.forEach(function(e){var g=JG[e.result]||'ok';n[g]=(n[g]||0)+1;});
              var used=JF.filter(function(f){return n[f[0]];});if(!n[S.jf])S.jf='all';
              if(used.length>2&&jr.length>4){h+='<div class="apt-chips" role="group" aria-label="Show">';used.forEach(function(f){var on=S.jf===f[0];h+='<button type="button" class="apt-chip" aria-pressed="'+on+'" data-ap-act="jfilter" data-v="'+f[0]+'">'+(on?icon('check',18):'')+'<span>'+f[1]+'</span><b>'+n[f[0]]+'</b></button>';});h+='</div>';}
              else S.jf='all';
              var rows=jr.filter(function(e){return S.jf==='all'||(JG[e.result]||'ok')===S.jf;}),max=S.jall?rows.length:10,day='';
              rows.slice(0,max).forEach(function(e){var t=num(e.executedAt)||num(e.createdAt),k=dayName(t);if(k!==day){h+=(day?'</ol>':'')+'<h4 class="apj-h">'+esc(k)+'</h4><ol class="apj">';day=k;}h+=journalRow(e,v,k!=='Today'&&k!=='Yesterday');});
              h+='</ol>';
              if(rows.length>max)h+='<div>'+btn('tonal','expand_more','Show '+(rows.length-max)+' older entries','data-ap-act="jmore"')+'</div>';
              return h;}
            function emptyBox(ic,title,text,more){return '<div class="apt-empty">'+tile('info',ic)+'<div><strong>'+esc(title)+'</strong><p>'+esc(text)+'</p>'+(more||'')+'</div></div>';}
            function quietHtml(j){var sn=j.snoozes||[],v=j.viewer||{};if(!sn.length)return '';
              var h='<div style="display:flex;flex-direction:column;gap:6px;margin-top:12px"><div style="font-weight:700;font-size:16px">Quiet for now</div><div class="ap-muted">You rejected these. Autopilot stays quiet until the time shown, or until the problem gets worse.</div>';
              sn.forEach(function(x){h+=row('snooze',esc(label(x.action,x.target)),esc((cname(x.culprit)?cname(x.culprit)+' \u00b7 ':'')+(x.never?'snoozed for good':'snoozed until '+new Date(num(x.until)).toLocaleString())+' \u00b7 rejected '+ago(x.rejectedAt)),v.canWrite?btn('tonal','replay','Propose again now','data-ap-act="unsnooze" data-id="'+esc(x.diagnosisId)+'"'):'');});
              return h+'</div>';}
            function rejectDialog(b){var cur=(S.data&&S.data.settings&&S.data.settings.rejectSnooze)||'24h',opts=[['1h','1 hour'],['24h','24 hours'],['7d','7 days'],['never','Never for this finding']];
              var root=document.getElementById('m3-root')||document.body,wrap=document.createElement('div');
              wrap.style.cssText='position:fixed;inset:0;z-index:2000;display:flex;align-items:center;justify-content:center;padding:24px;background:rgba(0,0,0,.45)';
              var h='<div role="dialog" aria-modal="true" aria-labelledby="ap-rj-t" style="width:100%;max-width:420px;background:var(--sch);color:var(--on);border-radius:28px;padding:24px;display:flex;flex-direction:column;gap:14px;box-sizing:border-box">'
                +'<div id="ap-rj-t" style="font-size:20px;line-height:28px;font-weight:650">Reject this proposal?</div>'
                +'<div class="ap-muted" style="font-size:14px;line-height:20px">Nothing is changed on the server. Autopilot will not propose the same thing again for the time you pick, unless the problem clearly gets worse: more occurrences, a new version of the __W4__ or a higher severity.</div>'
                +'<fieldset style="border:0;margin:0;padding:0;display:flex;flex-direction:column;gap:4px"><legend class="m3-sr">Stay quiet for</legend>';
              opts.forEach(function(o){h+='<label style="display:flex;align-items:center;gap:12px;min-height:48px;padding:0 8px;border-radius:14px;cursor:pointer"><input type="radio" name="ap-snooze" value="'+o[0]+'"'+(o[0]===cur?' checked':'')+' style="width:20px;height:20px;accent-color:var(--p)"><span>'+esc(o[1])+'</span></label>';});
              h+='</fieldset><div class="ap-muted">Choosing Never keeps this quiet until someone presses Propose again now.</div><div style="display:flex;gap:8px;justify-content:flex-end;flex-wrap:wrap">'+btn('ghost','','Cancel','data-rj="cancel"')+btn('danger','block','Reject','data-rj="ok"')+'</div></div>';
              wrap.innerHTML=h;root.appendChild(wrap);var prev=document.activeElement;
              function close(){document.removeEventListener('keydown',key,true);wrap.remove();if(prev&&prev.focus&&document.documentElement.contains(prev))prev.focus();}
              function key(e){if(e.key==='Escape'){e.preventDefault();e.stopPropagation();close();}else if(e.key==='Tab'){var fs=[].filter.call(wrap.querySelectorAll('input,button'),function(x){return !x.disabled;});if(!fs.length)return;var first=fs[0],last=fs[fs.length-1],a=document.activeElement;
                if(!wrap.contains(a)){e.preventDefault();first.focus();}else if(e.shiftKey&&a===first){e.preventDefault();last.focus();}else if(!e.shiftKey&&a===last){e.preventDefault();first.focus();}}}
              document.addEventListener('keydown',key,true);
              wrap.addEventListener('click',function(e){if(e.target===wrap){close();return;}var x=e.target.closest('[data-rj]');if(!x)return;if(x.getAttribute('data-rj')==='cancel'){close();return;}
                var c=wrap.querySelector('input[name=ap-snooze]:checked'),val=c?c.value:cur;close();post({action:'intel_autopilot_reject',journal_id:b.getAttribute('data-id'),snooze:val,return_to:'/intelligence'},b);});
              var on=wrap.querySelector('input:checked');if(on)on.focus();}
            function select2(name,opts,val,attrs){var h='<select name="'+name+'" '+(attrs||'')+' style="width:100%;box-sizing:border-box;min-height:52px;border-radius:12px;border:1px solid var(--ol);background:transparent;padding:0 12px;color:var(--on);font-family:inherit;font-size:15px">';opts.forEach(function(o){h+='<option value="'+o[0]+'"'+(o[0]===val?' selected':'')+'>'+esc(o[1])+'</option>';});return h+'</select>';}
            function field(lbl,control){return '<label class="m3-field" style="position:relative;display:block;min-width:0"><span style="position:absolute;top:-8px;left:12px;padding:0 4px;background:var(--bg);font-size:12px;line-height:16px;color:var(--onv);z-index:1;pointer-events:none">'+esc(lbl)+'</span>'+control+'</label>';}
            function input(name,val,attrs){return '<input name="'+name+'" value="'+esc(val)+'" '+attrs+' autocomplete="off" style="width:100%;box-sizing:border-box;min-height:52px;border-radius:12px;border:1px solid var(--ol);background:transparent;padding:0 16px;color:var(--on);font-family:inherit;font-size:15px;outline:none;box-shadow:none" style-focus="border:2px solid var(--p);padding:0 15px">';}
            function setGroup(ic,title,help,inner){return '<section class="aps-g"><h4>'+icon(ic,20,'color:var(--p)')+'<span>'+esc(title)+'</span></h4>'+inner+'<p class="ap-muted">'+esc(help)+'</p></section>';}
            function settingsHtml(j){var s=j.settings,v=j.viewer||{},lim=j.limits||{},can=!!v.mainAdmin,dis=can?'':' disabled',on=!!s.allowRestart;
              var h=can?'':'<div class="aps-lock">'+icon('lock',20)+'<span>Only the main admin can change these settings.</span></div>';
              h+='<form data-ap-form="config" class="aps" novalidate><div class="aps-grid">';
              h+=setGroup('verified','How sure it must be','In Auto mode, anything below this waits for your approval.',field('Act on its own from (% sure)',input('min_confidence',s.minConfidence,'type="number" inputmode="numeric" min="'+num((lim.minConfidence||[50,100])[0])+'" max="'+num((lim.minConfidence||[50,100])[1])+'" required'+dis)));
              h+=setGroup('speed','How often it may act','Never more often than this per day, and never twice for the same culprit within the cooldown.',field('Automatic actions per day',input('max_actions',s.maxActionsPerDay,'type="number" inputmode="numeric" min="'+num((lim.maxActions||[1,20])[0])+'" max="'+num((lim.maxActions||[1,20])[1])+'" required'+dis))
                +field('Cooldown per culprit (minutes)',input('cooldown_minutes',s.cooldownMinutes,'type="number" inputmode="numeric" min="'+num((lim.cooldown||[1,1440])[0])+'" max="'+num((lim.cooldown||[1,1440])[1])+'" required'+dis)));
              h+=setGroup('snooze','When you say no','It speaks up earlier if the problem gets worse.',field('After a rejection stay quiet for',select2('reject_snooze',[['1h','1 hour'],['24h','24 hours'],['7d','7 days'],['never','Never (until someone asks)']],s.rejectSnooze||'24h',dis)));
              h+=setGroup('restart_alt','Restarts','Only with no players online, and only inside the window when one is set. The switch works at once.','<div class="aps-sw"><div><strong>Allow automatic restarts</strong><div class="ap-muted">Off by default.</div></div><button type="button" class="m3-switch'+(on?' is-on':'')+'" role="switch" aria-checked="'+on+'" aria-label="Allow automatic restarts" data-ap-act="restart-toggle" data-m3-manual data-on="'+(on?'0':'1')+'"'+(can?'':' disabled')+(on?'':' '+cf('restart_alt','Allow automatic restarts?','In Auto mode Autopilot may restart the server by itself after it applied a fix, but only when no players are online'+(s.quietHours?' and inside the restart window '+s.quietHours:'')+'. Restarts are logged in the journal.','Allow restarts',true))+'><span></span></button></div>'
                +field('Restart window (optional)',input('quiet_hours',s.quietHours,'type="text" maxlength="20" placeholder="e.g. 2-5 or 23:00-06:00"'+dis)));
              h+='</div>'+(can?'<div class="aps-save">'+btn('filled','save','Save settings','data-ap-act="save"')+'<span class="aps-dirty" data-aps-dirty role="status"></span></div>':'')+'</form>';
              return h;}
            /* a refresh of the settings keeps what was typed but not saved */
            function formValues(f){var o={};if(f)[].forEach.call(f.elements,function(e){if(!e.name)return;var def=e.tagName==='SELECT'?([].filter.call(e.options,function(x){return x.defaultSelected;})[0]||{}).value:e.defaultValue;if(e.value!==def)o[e.name]=e.value;});return o;}
            function dirty(st){var f=st&&st.querySelector('form'),d=st&&st.querySelector('[data-aps-dirty]');if(d){var t=Object.keys(formValues(f)).length?'Unsaved changes':'';if(d.getAttribute('data-t')!==t){d.setAttribute('data-t',t);d.textContent=t;}}}
            function renderSettings(j){var st=body.querySelector('[data-sec="settings"]'),key=JSON.stringify([j.settings,j.viewer&&j.viewer.mainAdmin]);
              if(st.getAttribute('data-key')===key)return;
              var keep=formValues(st.querySelector('form'));st.setAttribute('data-key',key);st.removeAttribute('data-h');setSec(st,settingsHtml(j));
              var f=st.querySelector('form');Object.keys(keep).forEach(function(n){var e=f&&f.elements[n];if(e&&e.value!==keep[n]){e.value=keep[n];if(e.tagName==='SELECT')e.dispatchEvent(new Event('change',{bubbles:true}));}});dirty(st);}
            /* ---- the four sections as tabs; the bar itself is drawn once, a poll only changes the counts ---- */
            var TABS=[['journal','history','Journal'],['learn','monitoring','Learning'],['rules','rule','Custom rules'],['settings','tune','Settings']];
            function store(k,v){try{if(v===undefined)return localStorage.getItem(k);localStorage.setItem(k,v);}catch(e){}return null;}
            function tabsHtml(){var h='<div class="apt"><div class="apt-bar" role="tablist" aria-label="Autopilot details">';
              TABS.forEach(function(t){h+='<button type="button" class="apt-tab" role="tab" id="apt-t-'+t[0]+'" aria-controls="apt-p-'+t[0]+'" aria-selected="false" tabindex="-1" data-ap-tab="'+t[0]+'"><span class="material-symbols-rounded" aria-hidden="true">'+t[1]+'</span><span class="apt-l">'+t[2]+'</span><span class="apt-n" data-apt-n="'+t[0]+'" hidden></span></button>';});
              h+='<span class="apt-ind" aria-hidden="true"></span></div>';
              [['journal','journal'],['learn','stats'],['rules','rules'],['settings','settings']].forEach(function(p){h+='<div class="apt-p" role="tabpanel" id="apt-p-'+p[0]+'" aria-labelledby="apt-t-'+p[0]+'" hidden><div class="apt-in" data-sec="'+p[1]+'"></div></div>';});
              return h+'</div>';}
            function indicator(){var bar=body.querySelector('.apt-bar'),on=bar&&bar.querySelector('[aria-selected="true"]'),i=bar&&bar.querySelector('.apt-ind');if(!on||!on.offsetWidth)return;
              i.style.width=Math.max(24,on.offsetWidth-32)+'px';i.style.transform='translateX('+(on.offsetLeft+(on.offsetWidth-Math.max(24,on.offsetWidth-32))/2)+'px)';}
            function showTab(k,user){if(!TABS.some(function(t){return t[0]===k;}))k='journal';S.tab=k;
              TABS.forEach(function(t){var b=document.getElementById('apt-t-'+t[0]),p=document.getElementById('apt-p-'+t[0]),on=t[0]===k;if(!b||!p)return;b.setAttribute('aria-selected',String(on));b.tabIndex=on?0:-1;p.hidden=!on;
                if(on&&user&&p.animate&&!matchMedia('(prefers-reduced-motion:reduce)').matches)p.animate([{opacity:0,transform:'translateY(8px)'},{opacity:1,transform:'none'}],{duration:260,easing:'cubic-bezier(.2,.8,.2,1)'});});
              indicator();if(user)store('dash.ap.tab',k);}
            function count(k,text,name){var n=body.querySelector('[data-apt-n="'+k+'"]');if(!n||n.getAttribute('data-t')===text)return;n.setAttribute('data-t',text);n.textContent=text;n.hidden=!text;if(name)n.setAttribute('title',name);indicator();}
            function mountTabs(){var bar=body.querySelector('.apt-bar');if(!bar)return;showTab(S.tab||store('dash.ap.tab')||'journal');
              if(window.ResizeObserver)new ResizeObserver(indicator).observe(bar);
              bar.addEventListener('click',function(e){var b=e.target.closest('[data-ap-tab]');if(b)showTab(b.getAttribute('data-ap-tab'),true);});
              bar.addEventListener('keydown',function(e){var ks=TABS.map(function(t){return t[0];}),i=ks.indexOf(S.tab),to=e.key==='ArrowRight'?(i+1)%ks.length:e.key==='ArrowLeft'?(i+ks.length-1)%ks.length:e.key==='Home'?0:e.key==='End'?ks.length-1:-1;if(to<0)return;e.preventDefault();showTab(ks[to],true);document.getElementById('apt-t-'+ks[to]).focus();});
              var st=body.querySelector('[data-sec="settings"]');['input','change'].forEach(function(n){st.addEventListener(n,function(){dirty(st);});});}
            function heroHead(j){var s=j.status,v=j.viewer||{};var h='<div style="display:flex;gap:12px;flex-wrap:wrap;align-items:flex-start;justify-content:space-between">'+modeBlock(j);
              if(v.canWrite&&s.mode!=='OFF')h+='<div>'+btn('tonal','refresh','Check now','data-ap-act="run"')+'</div>';return h+'</div>';}
            function renderHero(j){setSec(body.querySelector('[data-sec="head"]'),heroHead(j));
              var d=body.querySelector('[data-sec="diag"]');setSec(d,diagHtml(j));
              setSec(body.querySelector('[data-sec="pending"]'),pendingHtml(j)+quietHtml(j));
              setSec(body.querySelector('[data-sec="journal"]'),journalHtml(j));
              count('journal',String((j.journal||[]).filter(function(e){return e.result!=='QUEUED';}).length||''));renderSettings(j);
              if(m3.apExtras)m3.apExtras.render(j);}
            function renderCard(j){setSec(body,cardHtml(j));}
            function render(j){S.data=j;S.fails=0;var off=body.querySelector('[data-ap-off]');if(off)off.remove();host.setAttribute('aria-busy','false');
              if(chipHost)chipHost.innerHTML=chip(j.status.mode==='OFF'?'Off':j.status.mode.charAt(0)+j.status.mode.slice(1).toLowerCase(),MODE_TONE[j.status.mode]||'neutral');
              if(kind==='hero'){if(!body.querySelector('[data-sec]')){body.innerHTML='<div style="display:flex;flex-direction:column;gap:16px"><div data-sec="head"></div><div data-sec="diag" style="display:flex;flex-direction:column;gap:12px"></div><div data-sec="pending"></div>'+tabsHtml()+'</div>';mountTabs();}renderHero(j);}
              else renderCard(j);}
            function failure(err){S.fails++;if(S.data&&S.fails<3)return;
              var msg='<div role="status" style="display:flex;align-items:center;gap:12px;padding:14px 16px;border-radius:20px;background:var(--sc2);color:var(--osc2);font-weight:500;flex-wrap:wrap">'+icon('cloud_off',24)+'<span style="flex:1 1 200px;min-width:0">Autopilot status is not available right now. Trying again in a few seconds.</span>'+btn('text','refresh','Retry','data-ap-act="retry"')+'</div>';
              host.setAttribute('aria-busy','false');
              if(kind==='hero'&&S.data&&!(err&&err.message==='auth')){if(!body.querySelector('[data-ap-off]')){var off=document.createElement('div');off.setAttribute('data-ap-off','');off.style.marginBottom='16px';off.innerHTML=msg;body.insertBefore(off,body.firstChild);}return;}
              if(S.data){S.data=null;}body.removeAttribute('data-h');body.innerHTML=msg;}
            function poll(){if(document.hidden&&S.data)return Promise.resolve();
              return fetch(m3.url('/api/autopilot'+(kind==='hero'?'':'?view=card')),{cache:'no-store',credentials:'same-origin'}).then(function(r){if(r.status===401||r.status===403||r.redirected)throw new Error('auth');if(!r.ok)throw new Error('status '+r.status);return r.json();}).then(function(j){
                if(!j||j.ok===false||!j.status)throw new Error('payload');S.skew=num(j.now)-Date.now();
                var first=!S.data;if(first&&kind==='hero'){body.innerHTML='';}
                render(j);m3.autopilotApply&&m3.autopilotApply(j);}).catch(failure);}
            function post(params,button){if(S.busy)return;S.busy=true;if(button&&m3.busy)m3.busy(button,true);
              m3.post(params).then(function(r){if(!r||r.cancelled)return;var msg=r.msg||'',ok=r.ok!==false;
                if(!msg){try{var q=JSON.parse(r.html);msg=q.message||'';ok=q.ok!==false;}catch(e){}}
                if(!r.ok&&!msg)msg=r.status===403?'You are not allowed to do that.':'The request was refused.';
                if(msg)m3.toast(msg,{error:!ok});return poll();}).catch(function(){m3.toast('Request failed. Please try again.',{error:true});}).then(function(){S.busy=false;if(button&&document.documentElement.contains(button)&&m3.busy)m3.busy(button,false);});}
            function field1(form,name){var el=form.elements[name];return el?el.value:'';}
            host.addEventListener('click',function(e){var b=e.target.closest&&e.target.closest('[data-ap-act]');if(!b||!host.contains(b)||b.disabled)return;
              var a=b.getAttribute('data-ap-act');
              if(a==='retry'){poll();return;}
              if(a==='jfilter'){S.jf=b.getAttribute('data-v');S.jall=false;if(S.data)renderHero(S.data);return;}
              if(a==='jmore'){S.jall=true;if(S.data)renderHero(S.data);return;}
              if(a==='select'){S.sel=num(b.getAttribute('data-i'));if(S.data)renderHero(S.data);return;}
              if(a==='mode'){if(b.getAttribute('aria-pressed')==='true')return;post({action:'intel_autopilot_mode',mode:b.getAttribute('data-mode'),return_to:'/intelligence'},b);return;}
              if(a==='approve')return post({action:'intel_autopilot_approve',journal_id:b.getAttribute('data-id'),return_to:'/intelligence'},b);
              if(a==='reject')return rejectDialog(b);
              if(a==='unsnooze')return post({action:'intel_autopilot_unsnooze',diagnosis_id:b.getAttribute('data-id'),return_to:'/intelligence'},b);
              if(a==='undo')return post({action:'intel_autopilot_undo',journal_id:b.getAttribute('data-id'),return_to:'/intelligence'},b);
              if(a==='run')return post({action:'intel_autopilot_run_now',return_to:'/intelligence'},b);
              if(a==='restart-toggle')return post({action:'intel_autopilot_config',allow_restart:b.getAttribute('data-on')==='1'?'true':'false',return_to:'/intelligence'},b);
              if(a==='save'){var f=b.closest('form');if(f&&f.reportValidity&&!f.reportValidity())return;if(!f)return;
                post({action:'intel_autopilot_config',min_confidence:field1(f,'min_confidence'),max_actions:field1(f,'max_actions'),cooldown_minutes:field1(f,'cooldown_minutes'),reject_snooze:field1(f,'reject_snooze'),quiet_hours:field1(f,'quiet_hours'),return_to:'/intelligence'},b);}
            });
            host.addEventListener('submit',function(e){var f=e.target;if(!f||f.nodeName!=='FORM'||!f.hasAttribute('data-ap-form'))return;e.preventDefault();e.stopPropagation();var b=f.querySelector('[data-ap-act="save"]');if(b)b.click();});
            m3.ap={esc:esc,num:num,chip:chip,btn:btn,link:link,icon:icon,row:row,field:field,input:input,cf:cf,ago:ago,label:label,setSec:setSec,count:count,empty:emptyBox,store:store,lang:lang,
              data:function(){return S.data;},poll:poll,url:function(u){return m3.url(u);}};
            poll();
            m3.every(poll,10000);
            })();
            """.replace("__W0__", dash.web.Words.pick("plugin", "mods")).replace("__W1__", dash.web.Words.pick("plugin", "mod")).replace("__W2__", dash.web.Words.pick("plugin", "mod")).replace("__W3__", dash.web.Words.pick("the plugin or", "the")).replace("__W4__", dash.web.Words.pick("plugin", "mod"));
}
