package dash.web;

/**
 * Intelligence page sections for the Autopilot extras: "Learning" (how often Autopilot was right, and the suggested threshold, A1) and
 * "Custom rules" (the rule editor with presets and a dry run, A2). Rendered by one script from the same
 * {@code GET /api/autopilot} answer as the hero, through the helpers the hero script exposes as {@code m3.ap}. The
 * snooze dialog of the reject button (A4) lives in {@link AutopilotUi}. Pure Java, identical in Dash, ForgeDash and
 * FabricDash.
 */
final class AutopilotExtrasUi {
    private AutopilotExtrasUi() {
    }

    static String script() {
        return STYLES + "<script>" + dash.web.Words.pick(RUNTIME, RUNTIME.replace("'Plugin failed to load'", "'Mod failed to load'")) + "</script>";
    }

    private static final String STYLES = """
            <style>
            .apl-top{display:flex;gap:20px;align-items:center;flex-wrap:wrap}
            .apl-ring{position:relative;width:92px;height:92px;flex:none}
            .apl-ring>div{position:absolute;inset:0;display:grid;place-items:center;font-size:21px;font-weight:800;font-variation-settings:'wdth' 110;font-variant-numeric:tabular-nums}
            .apl-say{flex:1 1 300px;min-width:0}
            .apl-say h4{font-size:24px;line-height:31px;font-weight:700;font-variation-settings:'wdth' 112;text-wrap:balance}
            .apl-say p{margin:4px 0 0;font-size:14px;line-height:21px;color:var(--onv);max-width:72ch}
            .apl-seg{display:flex;gap:2px;flex:none}
            .apl-seg button{min-height:48px;padding:0 18px;border:0;border-radius:8px;background:var(--sch);color:var(--onv);font-family:inherit;font-size:14px;font-weight:600;cursor:pointer;transition:border-radius .3s,background .2s}
            .apl-seg button:first-child{border-radius:24px 8px 8px 24px}.apl-seg button:last-child{border-radius:8px 24px 24px 8px}
            .apl-seg button[aria-pressed=true]{background:var(--sc2);color:var(--osc2);border-radius:24px}
            .apl-seg button:focus-visible{outline:3px solid var(--p);outline-offset:2px}
            .apl-grid{display:grid;grid-template-columns:repeat(12,minmax(0,1fr));gap:12px}
            .apl-c{background:var(--scl);border-radius:20px;padding:18px 20px;display:flex;flex-direction:column;gap:14px;min-width:0;grid-column:span 6}
            .apl-c h4{font-size:15px;line-height:22px;font-weight:650}
            .apl-c.w12{grid-column:1/-1}
            .apl-f{display:grid;grid-template-columns:auto minmax(0,1fr) auto;gap:10px 12px;align-items:center;font-size:13px}
            .apl-f b{font-size:18px;font-weight:750;font-variant-numeric:tabular-nums;min-width:1.4em;text-align:right}
            .apl-bar{display:flex;gap:2px;height:26px;min-width:0}
            .apl-bar i{display:block;min-width:4px;border-radius:4px}
            .apl-bar.s{height:12px}.apl-bar.s i{border-radius:3px}
            .apl-bar i:first-child{border-top-left-radius:8px;border-bottom-left-radius:8px}.apl-bar i:last-child{border-top-right-radius:8px;border-bottom-right-radius:8px}
            .apl-bar.s i:first-child{border-radius:6px 3px 3px 6px}.apl-bar.s i:last-child{border-radius:3px 6px 6px 3px}.apl-bar.s i:only-child{border-radius:6px}
            .apl-lg{display:flex;flex-wrap:wrap;gap:8px 20px;font-size:13px;line-height:18px;color:var(--onv)}
            .apl-lg span{display:inline-flex;align-items:center;gap:7px;white-space:nowrap}
            .apl-lg i{width:10px;height:10px;border-radius:3px;flex:none}
            .apl-lg b{color:var(--on);font-variant-numeric:tabular-nums}
            .apl-w{display:grid;grid-template-columns:22px minmax(0,1fr);gap:0 8px}
            .apl-y{position:relative;font-size:11px;color:var(--onv);font-variant-numeric:tabular-nums}
            .apl-y span{position:absolute;right:0;transform:translateY(-50%)}
            .apl-plot{position:relative;display:grid;grid-template-columns:repeat(13,minmax(0,1fr));height:var(--h)}
            .apl-plot>u{position:absolute;left:0;right:0;height:1px;background:var(--olv);opacity:.7}
            .apl-plot>u.z{background:var(--ol);opacity:1}
            .apl-wk{position:relative;border-radius:8px;transition:opacity .2s}
            .apl-wk:hover{background:var(--sch)}
            .apl-wk.dim{opacity:.38}
            .apl-wk div{position:absolute;left:50%;width:min(24px,62%);transform:translateX(-50%);display:flex;flex-direction:column;gap:2px}
            .apl-wk div i{display:block;flex:none;box-sizing:border-box}
            .apl-wk .up i:first-child{border-radius:4px 4px 0 0}.apl-wk .dn i{border-radius:0 0 4px 4px}
            .apl-x{grid-column:2;display:grid;grid-template-columns:repeat(13,minmax(0,1fr));font-size:11px;line-height:16px;color:var(--onv);padding-top:4px}
            .apl-x span{white-space:nowrap;display:flex;justify-content:center;width:0;justify-self:center;overflow:visible}
            .apl-r{display:grid;grid-template-columns:minmax(120px,190px) minmax(0,1fr) auto;gap:14px;align-items:center;min-height:36px;font-size:14px}
            .apl-r>b{font-weight:600;overflow-wrap:anywhere;line-height:19px}
            .apl-r>span{font-size:13px;color:var(--onv);white-space:nowrap;text-align:right;min-width:108px;font-variant-numeric:tabular-nums}
            .apl-list{display:flex;flex-direction:column;gap:4px}
            .apl-tip{background:var(--tc);color:var(--otc)}
            .apl-tip .ap-muted{color:inherit;opacity:.86}
            .apl-to{display:flex;align-items:center;gap:12px;font-size:32px;line-height:42px;font-weight:800;font-variation-settings:'wdth' 118;font-variant-numeric:tabular-nums}
            .apl-to small{font-size:20px;font-weight:600;opacity:.75}
            .apl-cf{position:relative;height:110px;margin:4px 0 18px 34px;border-bottom:1px solid var(--ol)}
            .apl-cf u{position:absolute;left:0;right:0;border-top:1px dashed var(--ol)}
            .apl-cf em{position:absolute;right:100%;margin-right:8px;transform:translateY(-50%);font:normal 11px/14px inherit;font-size:11px;font-style:normal;color:var(--onv)}
            .apl-cf .d{position:absolute;width:24px;height:24px;margin:-12px 0 0 -12px;display:grid;place-items:center}
            .apl-cf .d::before{content:"";width:10px;height:10px;border-radius:5px;background:var(--p);box-shadow:0 0 0 2px var(--scl)}
            .apl-cf .d.lo::before{background:var(--ol)}
            .apl-cf .x{position:absolute;top:100%;margin-top:8px;transform:translateX(-50%);font-size:11px;line-height:14px;color:var(--onv);white-space:nowrap}
            .apl-cf .n{position:absolute;top:0;bottom:0;width:2px;margin-left:-1px;background:var(--t);border-radius:1px}
            .apl-more>summary{min-height:48px;display:inline-flex;align-items:center;gap:4px;list-style:none;cursor:pointer;color:var(--p);font-weight:600;font-size:14px}
            .apl-more>summary::-webkit-details-marker{display:none}
            .apl-more>summary::after{content:"expand_more";font-family:'Material Symbols Rounded';font-weight:400;font-size:22px;line-height:1;transition:transform .25s;font-feature-settings:'liga'}
            .apl-more[open]>summary::after{transform:rotate(180deg)}
            .apl-more>summary:focus-visible{outline:3px solid var(--p);outline-offset:2px;border-radius:12px}
            .apx-ft{display:grid;gap:0}
            .apl-tip .apl-more>summary{color:inherit;text-decoration:underline;text-underline-offset:3px}
            .apl-tb{border-collapse:collapse;font-size:13px;line-height:18px;font-variant-numeric:tabular-nums}
            .apl-tb th,.apl-tb td{padding:5px 18px 5px 0;text-align:left}
            .apl-ft{display:flex;gap:8px 14px;align-items:center;flex-wrap:wrap}
            .apl-ft p{flex:1 1 320px;margin:0;max-width:90ch}
            .apl-how{list-style:none;margin:16px 0 0;padding:0;display:grid;grid-template-columns:repeat(auto-fit,minmax(150px,1fr));gap:12px 20px;font-size:14px;line-height:20px}
            .apl-how li{display:flex;gap:10px;align-items:flex-start}
            .apl-how b{width:24px;height:24px;border-radius:12px;background:var(--pc);color:var(--opc);display:grid;place-items:center;font-size:13px;flex:none}
            .apx-head{display:flex;gap:12px;align-items:center;flex-wrap:wrap}
            .apx-head>div{flex:1 1 300px;min-width:0}
            .apx-head h4{font-size:18px;line-height:26px;font-weight:650}
            .apx-list{display:grid;grid-template-columns:repeat(auto-fill,minmax(min(380px,100%),1fr));gap:12px}
            .apx-r{background:var(--scl);border-radius:20px;padding:16px 16px 10px 18px;display:flex;flex-direction:column;gap:12px;min-width:0}
            .apx-r.off .apx-say{opacity:.6}
            .apx-rt{display:flex;gap:12px;align-items:center}
            .apx-rt>.ic{width:42px;height:42px;border-radius:14px;background:var(--pc);color:var(--opc);display:grid;place-items:center;flex:none}
            .apx-r.off .apx-rt>.ic{background:var(--sch);color:var(--onv)}
            .apx-rt>div{flex:1;min-width:0;display:flex;flex-wrap:wrap;gap:4px 10px;align-items:center}.apx-rt strong{min-width:0;font-size:16px;line-height:22px;font-weight:650;overflow-wrap:anywhere}
            .apx-say{display:grid;grid-template-columns:auto minmax(0,1fr);gap:6px 12px;font-size:14px;line-height:20px;margin:0;flex:1;align-content:start}
            .apx-say dt{font-weight:700;color:var(--p)}
            .apx-say dd{margin:0;overflow-wrap:anywhere}
            .apx-rf{display:flex;align-items:center;gap:4px;border-top:1px solid var(--olv);padding-top:6px;font-size:13px;color:var(--onv)}
            .apx-rf>span{flex:1;min-width:0}
            .apx-ib{width:48px;height:48px;border:0;border-radius:24px;background:transparent;color:var(--onv);display:grid;place-items:center;cursor:pointer;transition:background .2s,border-radius .3s}
            .apx-ib:hover:not(:disabled){background:var(--sch);border-radius:14px;color:var(--p)}.apx-ib:disabled{opacity:.38;cursor:default}
            .apx-ib:focus-visible{outline:3px solid var(--p);outline-offset:-2px}
            .apx-pre{display:grid;grid-template-columns:repeat(auto-fill,minmax(min(280px,100%),1fr));gap:8px}
            .apx-pre button{text-align:left;border:1px solid var(--olv);border-radius:16px;background:transparent;color:var(--on);padding:14px 16px;font-family:inherit;cursor:pointer;display:flex;flex-direction:column;gap:4px;transition:background .2s,border-radius .3s}
            .apx-pre button:hover{background:var(--scl);border-radius:24px}
            .apx-pre button:focus-visible{outline:3px solid var(--p);outline-offset:2px}
            .apx-pre b{font-size:14px;line-height:20px;font-weight:650}.apx-pre span{font-size:13px;line-height:18px;color:var(--onv);font-weight:400}
            .apx-form{display:flex;flex-direction:column;gap:20px;border:2px solid var(--p);border-radius:24px;padding:20px;margin:0;min-width:0}
            .apx-form h4{font-size:18px;line-height:26px;font-weight:650}
            .apx-form select{width:100%;box-sizing:border-box;min-height:52px;border-radius:12px;border:1px solid var(--ol);background:transparent;padding:0 12px;color:var(--on);font-family:inherit;font-size:15px}
            .apx-2{display:grid;grid-template-columns:minmax(0,1fr) minmax(0,1fr);gap:28px}
            .apx-form button{max-width:100%;white-space:normal}
            .apx-2>div,.apx-g{display:flex;flex-direction:column;gap:16px;min-width:0}
            .apx-2 h5{margin:0;font-size:15px;line-height:22px;font-weight:700;color:var(--p)}
            .apx-p2{display:grid;grid-template-columns:minmax(0,1fr) minmax(0,1fr);gap:16px 12px}
            .apx-form .apx-sw{position:relative;display:flex;flex-direction:row;align-items:center;gap:14px;min-height:48px;font-size:14px;line-height:20px;font-weight:500;color:var(--on);text-align:left;margin:0;cursor:pointer}
            .apx-sw>span:last-of-type{flex:1;min-width:0}.apx-sw>input{position:absolute;opacity:0;pointer-events:none}
            .apx-lv{display:flex;gap:8px;flex-wrap:wrap}.apx-form .apx-lv .m3-fchip{display:inline-flex;flex-direction:row;align-items:center;height:48px;margin:0;font-size:14px;color:var(--onv)}.apx-form .apx-lv .m3-fchip:has(input:checked){color:var(--osc2)}
            .apx-live{background:var(--scl);border-radius:16px;padding:14px 16px}
            .apx-hidden{display:none!important}
            @container (min-width:1500px){.apl-grid:not(.two) .w4x{grid-column:span 4}}
            @container (max-width:1499.9px){.apl-c.lv,.apl-c.sg{order:2;grid-column:span 6}.two .apl-c.sg{grid-column:1/-1}}
            @container (max-width:1000px){.apl-c,.apl-c.lv,.apl-c.sg,.two .apl-c.sg{order:0;grid-column:1/-1}}
            @container (max-width:760px){.apx-2{grid-template-columns:minmax(0,1fr)}}
            @container (max-width:520px){.apl-c{padding:16px}.apl-r{grid-template-columns:minmax(0,1fr) auto;gap:4px 12px;padding:4px 0}.apl-r .apl-bar{grid-column:1/-1;grid-row:2}.apl-say h4{font-size:20px;line-height:27px}.apl-seg,.apl-seg button{flex:1}.apx-p2{grid-template-columns:minmax(0,1fr)}.apx-form{padding:16px}.apl-x span:nth-child(3n+1):not(:nth-child(6n+1)){visibility:hidden}}
            @media (prefers-reduced-motion:reduce){.apl-seg button,.apl-wk,.apx-pre button,.apx-ib{transition:none}}
            </style>
            """;

    private static final String RUNTIME = """
            (function(){
            var m3=window.m3;if(!m3)return;
            var TYPES={OOM:'Out of memory',WATCHDOG:'Server stalled',PORT_IN_USE:'Port in use',DISK_FULL:'Disk full',MIXIN_FAILURE:'Mixin failure',JAVA_INCOMPATIBLE:'Java version problem',MISSING_DEPENDENCY:'Missing dependency',PLUGIN_LOAD_FAILURE:'Plugin failed to load',MOD_LOAD_FAILURE:'Mod failed to load',CORRUPTION:'Corrupt data',WORLD_ERROR:'World error',CONFIG_INVALID:'Invalid configuration',OVERLOAD:'Server overloaded',REPEATED_EXCEPTION:'Repeated error',CRASH_REPORT:'Crash',CUSTOM_RULE:'Custom rule',UNKNOWN:'Before statistics were kept'};
            var KINDS={ARTIFACT:'__W0__',SYSTEM:'System',PANEL:'Panel',PLATFORM:'Server software',UNKNOWN:'Unknown'};
            var ACTIONS={CAPTURE_SNAPSHOT:'Take a restore point',QUARANTINE_ARTIFACT:'Quarantine __W1__ mod',APPLY_RETENTION:'Clean up expired logs and backups',RESTORE_CONFIG_FROM_SNAPSHOT:'Restore the latest snapshot',RESTART_SERVER:'Restart the server',NOTIFY:'Notify'};
            var X={editing:null,test:null,busy:false,period:m3.ap&&m3.ap.store('dash.ap.period')==='90'?90:30};
            function ap(){return m3.ap;}
            function esc(s){return m3.esc(s);}
            function num(x){return +x||0;}
            function pct(r){return r===null||r===undefined?'n/a':(Math.round(r*1000)/10)+'%';}
            function tname(k){return TYPES[k]||String(k||'').toLowerCase().replace(/_/g,' ');}
            function select(name,opts,val,attrs){var h='<select name="'+name+'" '+(attrs||'')+'>';opts.forEach(function(o){h+='<option value="'+esc(o[0])+'"'+(String(o[0])===String(val)?' selected':'')+'>'+esc(o[1])+'</option>';});return h+'</select>';}
            function when(t){var a=ap();return t?a.ago(t):'never';}
            /* ---------- A1: what Autopilot learned ---------- */
            var COL={fixed:'var(--ok)',notFixed:'var(--e)',unverified:'var(--ol)',rejected:'var(--t)',other:'var(--schh)',executed:'var(--p)'};
            var NAME={fixed:'Fixed',notFixed:'Not fixed',unverified:'Not checked yet',rejected:'Rejected',undoneByHuman:'Undone by people',failed:'Failed',cancelled:'Cancelled or expired',waiting:'Still waiting'};
            function split(c){var o={fixed:num(c.fixed),notFixed:num(c.notFixed),unverified:num(c.unverified),rejected:num(c.rejected)};o.other=Math.max(0,num(c.proposed)-num(c.executed)-o.rejected);return o;}
            function bar(parts,width,cls){var h='<div class="apl-bar'+(cls||'')+'" aria-hidden="true" style="width:'+width+'%">';parts.forEach(function(p){if(p[1]>0)h+='<i style="flex:'+p[1]+' 1 0;background:'+COL[p[0]]+'"></i>';});return h+'</div>';}
            function legend(items){var h='<div class="apl-lg">';items.forEach(function(i){h+='<span>'+(COL[i[0]]?'<i style="background:'+COL[i[0]]+'"></i>':'')+'<b>'+i[1]+'</b><span>'+esc(NAME[i[0]])+'</span></span>';});return h+'</div>';}
            function outcomeCard(c){var s=split(c),P=num(c.proposed),E=num(c.executed),rest=Math.max(0,s.other-num(c.failed)-num(c.cancelled)),ways=[];
              if(num(c.autoExecuted))ways.push(num(c.autoExecuted)+' automatic');if(num(c.approved))ways.push(num(c.approved)+' approved');if(num(c.manual))ways.push(num(c.manual)+' by hand');
              var h='<section class="apl-c w4x"><h4>What became of the proposals</h4><div class="apl-f"><span>Proposed</span>'+bar([['executed',E],['rejected',s.rejected],['other',s.other]],100)+'<b>'+P+'</b>';
              if(E)h+='<span>Executed</span>'+bar([['fixed',s.fixed],['notFixed',s.notFixed],['unverified',s.unverified]],Math.max(6,Math.round(E/P*100)))+'<b>'+E+'</b>';
              h+='</div>';if(ways.length)h+='<div class="ap-muted">'+ways.map(function(w){return '<span>'+esc(w)+'</span>';}).join(' \\u00b7 ')+'</div>';
              return h+legend([['fixed',s.fixed],['notFixed',s.notFixed],['unverified',s.unverified],['rejected',s.rejected],['undoneByHuman',num(c.undoneByHuman)],['failed',num(c.failed)],['cancelled',num(c.cancelled)],['waiting',rest]].filter(function(i){return i[1]>0;}))+'</section>';}
            function day(t){return new Date(t).toLocaleDateString(ap().lang(),{day:'numeric',month:'short'});}
            function weekCard(st){var ws=st.weeks||[],up=0,dn=0;ws.forEach(function(w){up=Math.max(up,num(w.executed));dn=Math.max(dn,num(w.rejected));});if(!up&&!dn)return '';
              var step=Math.max(1,Math.ceil(up/3)),top=up?Math.ceil(up/step)*step:0,U=up?116:0,D=dn?Math.max(20,Math.min(60,up?dn/top*U:60)):0,unitU=top?U/top:0,unitD=dn?Math.min(unitU||60,D/dn):0,H=U+D+(dn?6:0),lines='',ys='',v;
              for(v=0;v<=top;v+=step){var y=U-v*unitU;lines+='<u'+(v?'':' class="z"')+' style="top:'+y+'px"></u>';if(up)ys+='<span style="top:'+y+'px">'+v+'</span>';if(!up)break;}
              var cols='',xs='',rows='';
              ws.forEach(function(w,i){var e=num(w.executed),f=num(w.fixed),n=num(w.notFixed),r=num(w.rejected),q=Math.max(0,e-f-n),old=X.period===30&&num(w.start)+604800000<=num(st.generatedAt)-30*86400000;
                var ps=[['unverified',q],['notFixed',n],['fixed',f]].filter(function(p){return p[1];});
                cols+='<div class="apl-wk'+(old?' dim':'')+'" title="'+esc('Week of '+day(w.start)+': '+e+' executed, '+f+' fixed, '+n+' not fixed, '+r+' rejected')+'">'
                  +(e?'<div class="up" style="bottom:'+(H-U)+'px">'+ps.map(function(p){return '<i style="height:'+Math.max(4,p[1]*unitU-(ps.length>1?2:0))+'px;background:'+COL[p[0]]+'"></i>';}).join('')+'</div>':'')
                  +(r?'<div class="dn" style="top:'+(U+2)+'px"><i style="height:'+Math.max(4,r*unitD)+'px;background:'+COL.rejected+'"></i></div>':'')+'</div>';
                xs+='<span>'+(i%3===0?esc(day(w.start)):'')+'</span>';rows+='<tr><td>'+esc(day(w.start))+'</td><td>'+e+'</td><td>'+f+'</td><td>'+n+'</td><td>'+r+'</td></tr>';});
              return '<section class="apl-c w4x"><h4>Week by week</h4><div class="apl-w" aria-hidden="true"><div class="apl-y" style="height:'+H+'px">'+ys+'</div><div class="apl-plot" style="--h:'+H+'px">'+lines+cols+'</div><div class="apl-x">'+xs+'</div></div>'
                +(dn?'<div class="ap-muted">Above the line: what ran. Below: what people rejected.</div>':'')
                +'<table class="m3-sr"><caption>Week by week</caption><thead><tr><th>Week</th><th>Executed</th><th>Fixed</th><th>Not fixed</th><th>Rejected</th></tr></thead><tbody>'+rows+'</tbody></table></section>';}
            function verdict(c){var ok=num(c.fixed),all=ok+num(c.notFixed);return all?ok+' of '+all+' worked':num(c.executed)?'Not checked yet':num(c.rejected)?'Rejected':'Not run';}
            function rankCard(title,groups,name,key){var gs=(groups||[]).filter(function(g){return num(g.counts.proposed)>0;});if(!gs.length)return '';
              var max=Math.max.apply(null,gs.map(function(g){return num(g.counts.proposed);}));
              function one(g){var c=g.counts,s=split(c),tip=num(c.proposed)+' proposed, '+num(c.executed)+' executed, '+s.fixed+' fixed, '+s.notFixed+' not fixed, '+s.rejected+' rejected';
                return '<div class="apl-r" title="'+esc(tip)+'"><b>'+esc(name(g.key))+'</b>'+bar([['fixed',s.fixed],['notFixed',s.notFixed],['unverified',s.unverified],['rejected',s.rejected],['other',s.other]],Math.max(3,Math.round(num(c.proposed)/max*100)),' s')+'<span>'+esc(verdict(c))+'</span></div>';}
              var h='<section class="apl-c"><h4>'+esc(title)+'</h4><div class="apl-list">'+gs.slice(0,6).map(one).join('')+'</div>';
              if(gs.length>6)h+='<details class="apl-more" data-k="'+key+'"><summary>Show '+(gs.length-6)+' more</summary><div class="apl-list">'+gs.slice(6).map(one).join('')+'</div></details>';
              return h+'</section>';}
            function levelChart(s,cur){var cs=s.candidates||[];if(cs.length<2)return '';var lo=Math.min(cur,num(cs[0].threshold)),hi=Math.max(cur,num(cs[cs.length-1].threshold)),span=Math.max(1,hi-lo),x=function(v){return Math.round((v-lo)/span*1000)/10;},goal=Math.round(num(s.targetRate)*100);
              var low=100;cs.forEach(function(c){low=Math.min(low,num(c.rate)*100);});low=Math.max(0,Math.floor((low-5)/10)*10);var y=function(p){return Math.round((100-p)/(100-low)*1000)/10;};
              var h='<div class="apl-cf" aria-hidden="true"><em style="top:0">100%</em><em style="top:100%">'+low+'%</em><u style="top:'+y(goal)+'%"></u><span class="n" style="left:'+x(cur)+'%" title="'+esc('Now: '+cur+'%')+'"></span>';
              cs.forEach(function(c){h+='<span class="d'+(c.meets?'':' lo')+'" style="left:'+x(num(c.threshold))+'%;top:'+y(num(c.rate)*100)+'%" title="'+esc('At or above '+num(c.threshold)+'%: '+num(c.fixed)+' of '+num(c.samples)+' fixed ('+pct(c.rate)+')')+'"></span>';});
              return h+'<span class="x" style="left:0">'+lo+'%</span><span class="x" style="left:100%">'+hi+'%</span></div>';}
            function levelCard(j,st){var s=st.suggestion;if(!s.enough||(s.candidates||[]).length<2)return '';
              return '<section class="apl-c w4x lv"><h4>Does being surer help?</h4>'+levelChart(s,num(j.settings.minConfidence))+'<div class="ap-muted">Each dot: the share of fixes that worked at or above that confidence. The dashed line is the goal, the solid line your threshold.</div></section>';}
            function suggestion(j,st){var s=st.suggestion,v=j.viewer||{},cur=num(j.settings.minConfidence);if(!s.enough)return '';
              var why='<details class="apl-more" data-k="why"><summary>How this was worked out</summary><div class="ap-muted" style="max-width:90ch">'+esc(s.reasoning)+'</div><table class="apl-tb"><thead><tr><th>At or above</th><th>Actions</th><th>Fixed</th><th>Share</th></tr></thead><tbody>'+(s.candidates||[]).map(function(c){return '<tr><td>'+num(c.threshold)+'%</td><td>'+num(c.samples)+'</td><td>'+num(c.fixed)+'</td><td>'+pct(c.rate)+'</td></tr>';}).join('')+'</tbody></table></details>';
              if(s.suggested===null||num(s.suggested)===cur)return '<section class="apl-c sg w12"><h4>Suggested threshold</h4><div style="font-size:14px;line-height:20px">'+(s.suggested===null?'No change is suggested: no threshold has a good enough record yet.':'Your threshold already matches the suggestion.')+'</div>'+why+'</section>';
              var h='<section class="apl-c apl-tip sg w12"><div class="apl-top"><div class="apl-say"><h4>Suggested threshold</h4><div class="apl-to"><small>'+cur+'%</small>'+ap().icon('arrow_forward',24)+'<span>'+num(s.suggested)+'%</span></div></div>'+ap().btn('filled','check','Apply '+num(s.suggested)+'%','data-apx="apply" data-v="'+num(s.suggested)+'"'+(v.mainAdmin?'':' disabled aria-disabled="true"')+' '+ap().cf('tune','Change the threshold to '+num(s.suggested)+'%?','Autopilot will act on its own from '+num(s.suggested)+'% sure instead of '+cur+'%. Only change it if the numbers above convince you. You can set it back any time under Settings.','Change threshold'))+'</div>';
              if(!v.mainAdmin)h+='<div class="ap-muted">Only the main admin can change the threshold.</div>';
              return h+'<div class="ap-muted">Nothing is ever changed automatically. The suggestion is a guide based on past results.</div>'+why+'</section>';}
            function ring(value,text,tone){return '<div class="apl-ring"><m3-ring value="'+Math.max(.01,Math.min(1,value)).toFixed(2)+'" size="92" stroke="8" waves="9" amp="2.5" color="'+tone+'" track="var(--sch)" aria-hidden="true" style="position:absolute;inset:0"></m3-ring><div>'+esc(text)+'</div></div>';}
            function answer(j,st,c){var t=st.total,min=num(st.minSamples),seen=num(t.fixed)+num(t.notFixed),ok=num(c.fixed),all=ok+num(c.notFixed),r=all?ok/all:0,h='<div class="apl-top">';
              var seg='<div class="apl-seg" role="group" aria-label="Period">'+[30,90].map(function(d){return '<button type="button" data-apx="period" data-v="'+d+'" aria-pressed="'+(X.period===d)+'">'+d+' days</button>';}).join('')+'</div>';
              if(!st.enoughData)return h+ring(seen/min,seen+'/'+min,'var(--p)')+'<div class="apl-say"><h4>Still collecting results</h4><p>'+esc(seen+' of '+min+' checked results so far. From '+min+' on, Autopilot can say how reliable it is and suggest a threshold.')+'</p></div>'+seg+'</div>';
              if(!all)return h+ring(num(t.fixed)/seen,Math.round(num(t.fixed)/seen*100)+'%','var(--ol)')+'<div class="apl-say"><h4>Nothing was checked in this period</h4><p>'+esc('Since the start, '+num(t.fixed)+' of '+seen+' checked fixes solved the problem.')+'</p></div>'+seg+'</div>';
              return h+ring(r,Math.round(r*100)+'%',r>=.7?'var(--ok)':r>=.5?'var(--warn)':'var(--e)')+'<div class="apl-say"><h4>'+(r>=.9?'Autopilot is right almost every time':r>=.7?'Autopilot is right most of the time':r>=.5?'Autopilot is right about half the time':'Autopilot is wrong more often than right')+'</h4><p>'+esc(ok+' of '+all+' checked fixes in the last '+X.period+' days solved the problem.')+(X.period===30&&st.trend.direction!=='unknown'?' <span>'+esc(st.trend.text)+'</span>':'')+'</p></div>'+seg+'</div>';}
            function statsHtml(j){var st=j.stats;if(!st)return '';var t=st.total;
              ap().count('learn',num(t.proposed)?(st.enoughData&&t.verifiedRate!=null?Math.round(t.verifiedRate*100)+'%':(num(t.fixed)+num(t.notFixed))+'/'+num(st.minSamples)):'');
              if(!num(t.proposed))return ap().empty('school','Nothing to learn from yet',j.status.mode==='OFF'?'Autopilot is off, so there are no results. Choose another mode above to start.':'As soon as Autopilot proposes something, you see here how often it was right.','<ol class="apl-how"><li><b>1</b><span>It proposes a fix.</span></li><li><b>2</b><span>The fix runs, alone or after your approval.</span></li><li><b>3</b><span>It checks whether the problem came back.</span></li><li><b>4</b><span>'+esc('After '+num(st.minSamples)+' checked results it suggests a threshold.')+'</span></li></ol>');
              var c=(st.windows||{})['last'+X.period]||t,g=(st.periods||{})[X.period]||{byType:st.byType,byKind:st.byKind},h=answer(j,st,c),week=weekCard(st),level=levelCard(j,st);
              h+='<div class="apl-grid'+(level?'':' two')+'">'+(num(c.proposed)?outcomeCard(c):'<section class="apl-c w4x"><h4>What became of the proposals</h4><div class="ap-muted">'+esc('Nothing was proposed in the last '+X.period+' days.')+'</div></section>')+week+level
                +rankCard('By type of problem',g.byType,tname,'types')+rankCard('By culprit',g.byKind,function(k){return KINDS[k]||k;},'kinds')+suggestion(j,st)+'</div>';
              return h+'<div class="apl-ft">'+ap().link('ghost','download','Export JSON',ap().url('/api/autopilot?export=1'))+'<p class="ap-muted">Only numbers and anonymous rows. No __W2__ names, people, log text or secrets.</p></div>';}
            /* ---------- A2: custom rules ---------- */
            function condText(r){if(r.kind==='LOG')return 'Log '+(r.patternMode==='REGEX'?'matches /':'contains \\u201c')+r.pattern+(r.patternMode==='REGEX'?'/':'\\u201d')+(r.levels&&r.levels.length?' at '+r.levels.join('/'):'')+(r.plugin?' from '+r.plugin:'')+', '+r.minOccurrences+'\\u00d7 within '+r.windowMinutes+' min';
              if(r.kind==='DIAGNOSIS')return 'Autopilot finds: '+tname(r.diagnosisType)+(num(r.diagnosisMinConfidence)>0?' (at least '+r.diagnosisMinConfidence+'% sure)':'');
              return (r.metric==='TPS_BELOW'?'TPS below '+r.threshold:'Memory above '+r.threshold+'%')+' for '+r.minOccurrences+' checks in a row';}
            function actText(r){if(r.delivery==='NOTIFY')return 'Notify only'+(r.silenceBuiltin?', and keep the built-in fix quiet':'');
              var a=ACTIONS[r.action]||r.action;return (r.delivery==='PROPOSE'?'Propose for approval: ':'Run under the normal rules: ')+a+(r.target?' ('+r.target+')':'')+' at '+r.confidence+'% sure';}
            var KIC={LOG:'receipt_long',DIAGNOSIS:'troubleshoot',METRIC:'speed'};
            function ruleCard(r,v){var can=!!v.canWrite,ma=!!v.mainAdmin,stuck=!r.enabled&&r.powerful&&!ma;
              var h='<article class="apx-r'+(r.enabled?'':' off')+'"><div class="apx-rt"><span class="ic">'+ap().icon(KIC[r.kind]||'rule',22)+'</span><div><strong>'+esc(r.name)+'</strong>'+(r.powerful?ap().chip('Can act','warn'):'')+'</div>'
                +(can?'<button type="button" class="m3-switch'+(r.enabled?' is-on':'')+'" role="switch" aria-checked="'+!!r.enabled+'" data-m3-manual data-apx="toggle" data-id="'+esc(r.id)+'" data-on="'+(r.enabled?'1':'0')+'" aria-label="Rule '+esc(r.name)+' is '+(r.enabled?'on':'off')+'"'+(stuck?' disabled':'')+'><span></span></button>':ap().chip(r.enabled?'On':'Off',r.enabled?'ok':'neutral'))+'</div>';
              h+=sayRule(r);
              h+='<div class="apx-rf"><span>'+esc(num(r.hits)?'Fired '+num(r.hits)+(num(r.hits)===1?' time':' times')+', last '+when(r.lastFiredAt):'Has not fired yet')+'</span>';
              if(can)h+='<button type="button" class="apx-ib" data-apx="edit" data-id="'+esc(r.id)+'" title="Edit" aria-label="Edit '+esc(r.name)+'"'+(r.powerful&&!ma?' disabled':'')+'>'+ap().icon('edit',22)+'</button><button type="button" class="apx-ib" data-apx="delete" data-id="'+esc(r.id)+'" title="Delete" aria-label="Delete '+esc(r.name)+'" '+ap().cf('delete','Delete this rule?','The rule \\u201c'+r.name+'\\u201d is removed. Its history stays in the audit log.','Delete',true)+'>'+ap().icon('delete',22)+'</button>';
              return h+'</div></article>';}
            function sayRule(r){return '<dl class="apx-say"><dt>When</dt><dd>'+esc(condText(r))+'</dd><dt>Then</dt><dd>'+esc(actText(r))+'</dd></dl>';}
            function listHtml(j){var rs=j.rules||[],v=j.viewer||{},o=j.ruleOptions||{},max=num(o.maxRules||50),full=rs.length>=max,more='';
              var h='<div class="apx-head"><div><h4>If this happens, do that</h4><div class="ap-muted">Your own rules, on top of what Autopilot finds by itself.</div></div>'+(rs.length?'<span class="ap-muted">'+rs.length+' of '+max+' rules used.</span>':'')+(v.canWrite?ap().btn('filled','add','New rule','data-apx="new"'+(full?' disabled aria-disabled="true"':'')):'')+'</div>';
              if(rs.length){h+='<div class="apx-list">';rs.forEach(function(r){h+=ruleCard(r,v);});h+='</div>';}
              else h+=ap().empty('rule','No rules yet',v.canWrite?'Start from an example below, or write your own.':'You can see the rules but not change them.');
              if(rs.length&&!v.canWrite)h+='<div class="ap-muted">You can see the rules but not change them.</div>';
              if(v.canWrite&&!X.editing&&!full){var ex='<div class="apx-pre">'+(j.presets||[]).map(function(p){return '<button type="button" data-apx="preset" data-id="'+esc(p.id)+'"><b>'+esc(p.title)+'</b><span>'+esc(p.description)+'</span></button>';}).join('')+'</div>';
                if(rs.length)more='<details class="apl-more" data-k="presets"><summary>Start from an example</summary>'+ex+'</details>';else h+=ex;}
              return h+'<div class="apx-ft">'+more+'<details class="apl-more" data-k="ruleshow"><summary>What a rule may do</summary><div class="ap-muted" style="font-size:14px;line-height:21px;max-width:90ch">Your own \\u201cif this, then that\\u201d rules. A rule only watches the log, a type of finding or a metric. When it fires it can tell people, propose an action for approval, or ask for one action under the usual rules: mode, confidence, daily limit, cooldown, restart switch, quiet hours and guardrails still apply, and the panel itself is never touched. A notify-only rule can also keep the built-in fix for the same finding quiet.</div></details></div>';}
            function sw(name,on,label){return '<label class="apx-sw"><button type="button" class="m3-switch'+(on?' is-on':'')+'" role="switch" aria-checked="'+!!on+'" aria-label="'+esc(label)+'" data-m3-checkbox="apx-'+name+'"><span></span></button><input type="checkbox" id="apx-'+name+'" name="'+name+'" value="true" tabindex="-1" aria-hidden="true"'+(on?' checked':'')+'><span>'+esc(label)+'</span></label>';}
            function editorHtml(j,r){var o=j.ruleOptions||{},v=j.viewer||{},ma=!!v.mainAdmin,isNew=!r.id;
              var kind=r.kind||'LOG',del=r.delivery||'NOTIFY';
              var h='<form class="apx-form" data-apx-form novalidate><div class="apx-head"><div><h4>'+(isNew?'New rule':'Edit rule')+'</h4></div>'+sw('enabled',isNew?true:!!r.enabled,'Rule is on')+'</div><input type="hidden" name="id" value="'+esc(r.id||'')+'">';
              h+=ap().field('Name',ap().input('name',r.name||'','type="text" maxlength="'+num(o.maxName||60)+'" required'));
              h+='<div class="apx-2"><div><h5>When</h5>'+ap().field('Watch',select('kind',[['LOG','The server log'],['DIAGNOSIS','A type of finding'],['METRIC','TPS or memory']],kind));
              h+='<div data-g="LOG" class="apx-g">'+ap().field('Text or pattern to look for',ap().input('pattern',r.pattern||'','type="text" maxlength="'+num(o.maxPattern||200)+'"'))
                +ap().field('Pattern type',select('pattern_mode',[['SUBSTRING','Plain text (ignores case)'],['REGEX','Regular expression (safe subset)']],r.patternMode||'SUBSTRING'))
                +'<div class="apx-p2">'+ap().field('Fire after this many matches',ap().input('min_occurrences',r.minOccurrences||1,'type="number" inputmode="numeric" min="1" max="1000"'))
                +ap().field('Within minutes',ap().input('window_minutes',r.windowMinutes||10,'type="number" inputmode="numeric" min="1" max="1440"'))+'</div>'
                +'<div><div class="ap-muted" style="margin-bottom:8px">Only these log levels (none ticked = any)</div><div class="apx-lv">'+(o.levels||['INFO','WARN','ERROR','FATAL']).map(function(l){return '<label class="m3-fchip"><input type="checkbox" name="lv" value="'+l+'"'+((r.levels||[]).indexOf(l)>=0?' checked':'')+'><span class="material-symbols-rounded m3-fchip-check" aria-hidden="true">check</span>'+l+'</label>';}).join('')+'</div></div>'
                +ap().field('__W3__ or logger filter (optional)',ap().input('plugin',r.plugin||'','type="text" maxlength="60"'))+'</div>';
              h+='<div data-g="DIAGNOSIS" class="apx-g">'+ap().field('Type of finding',select('diagnosis_type',(o.diagnosisTypes||[]).map(function(t){return [t,tname(t)];}),r.diagnosisType||'OOM'))
                +ap().field('At least this sure (0 = any)',ap().input('diagnosis_min_confidence',num(r.diagnosisMinConfidence),'type="number" inputmode="numeric" min="0" max="100"'))+'</div>';
              h+='<div data-g="METRIC" class="apx-g">'+ap().field('Metric',select('metric',[['TPS_BELOW','TPS below'],['MEMORY_ABOVE','Memory above (percent)']],r.metric||'TPS_BELOW'))
                +'<div class="apx-p2">'+ap().field('Limit',ap().input('threshold',r.threshold||12,'type="text" inputmode="decimal"'))
                +ap().field('Checks in a row (one per minute)',ap().input('min_occurrences_m',r.kind==='METRIC'?r.minOccurrences:3,'type="number" inputmode="numeric" min="1" max="60"'))+'</div></div></div>';
              h+='<div><h5>Then</h5>'+ap().field('When it fires',select('delivery',[['NOTIFY','Notify only (default)'],['PROPOSE','Propose an action for approval'+(ma?'':' (main admin)')],['RUN','Run one action under the normal rules'+(ma?'':' (main admin)')]],del,ma?'':'data-nomain="1"'));
              if(!ma)h+='<div class="ap-muted">Only the main admin can create or change a rule that does more than notify.</div>';
              h+='<div data-g="ACT" class="apx-g">'+ap().field('Action',select('rule_action',(o.actions||[]).map(function(a){return [a,ACTIONS[a]||a];}),r.action&&r.action!=='NOTIFY'?r.action:'RESTART_SERVER'))
                +'<div data-g="TARGET">'+ap().field('__W4__ file to quarantine (e.g. Example.jar)',ap().input('target',r.target||'','type="text" maxlength="100"'))+'</div>'
                +ap().field('How sure the rule is (50-100)',ap().input('confidence',r.confidence||80,'type="number" inputmode="numeric" min="50" max="100"'))
                +'<div class="ap-muted">Autopilot acts on its own only when this reaches its own threshold in Auto mode; below that the action waits for approval. A restart additionally needs the restart switch, an empty server and the restart window.</div></div>';
              h+='<div data-g="SILENCE">'+sw('silence_builtin',!!r.silenceBuiltin,'Also keep the built-in fix for the same finding quiet (notify only wins)')+'</div></div></div>';
              h+='<div class="apx-live" data-apx-live></div><div data-apx-test aria-live="polite"></div>';
              h+='<div style="display:flex;gap:8px;flex-wrap:wrap">'+ap().btn('filled','save','Save rule','data-apx="save"')+ap().btn('tonal','science','Test against the last 500 log lines','data-apx="test"')+ap().btn('ghost','','Cancel','data-apx="cancel"')+'</div></form>';
              return h;}
            /* the rule in words, while it is being written */
            function live(form){var box=form.querySelector('[data-apx-live]');if(!box)return;var p=collect(form);
              box.innerHTML=sayRule({kind:p.kind,pattern:p.pattern||'\\u2026',patternMode:p.pattern_mode,levels:(p.levels||'').split(',').filter(Boolean),plugin:p.plugin,minOccurrences:p.min_occurrences,windowMinutes:p.window_minutes,diagnosisType:p.diagnosis_type,diagnosisMinConfidence:p.diagnosis_min_confidence,metric:p.metric,threshold:p.threshold,delivery:p.delivery,silenceBuiltin:p.silence_builtin==='true',action:p.rule_action,target:p.target,confidence:p.confidence});}
            function groups(form){var kind=form.elements.kind.value,del=form.elements.delivery.value,q=function(g){return form.querySelector('[data-g="'+g+'"]');};
              ['LOG','DIAGNOSIS','METRIC'].forEach(function(g){q(g).classList.toggle('apx-hidden',g!==kind);});
              q('ACT').classList.toggle('apx-hidden',del==='NOTIFY');q('SILENCE').classList.toggle('apx-hidden',del!=='NOTIFY'||kind==='METRIC');
              q('TARGET').classList.toggle('apx-hidden',form.elements.rule_action.value!=='QUARANTINE_ARTIFACT');live(form);}
            function collect(form){var e=form.elements,kind=e.kind.value,p={action:'intel_autopilot_rule_save',id:e.id.value,name:e.name.value,kind:kind,delivery:e.delivery.value,enabled:e.enabled.checked?'true':'false',return_to:'/intelligence'};
              if(kind==='LOG'){p.pattern=e.pattern.value;p.pattern_mode=e.pattern_mode.value;p.levels=[].filter.call(form.querySelectorAll('input[name=lv]'),function(c){return c.checked;}).map(function(c){return c.value;}).join(',');p.plugin=e.plugin.value;p.min_occurrences=e.min_occurrences.value;p.window_minutes=e.window_minutes.value;}
              else if(kind==='DIAGNOSIS'){p.diagnosis_type=e.diagnosis_type.value;p.diagnosis_min_confidence=e.diagnosis_min_confidence.value;}
              else{p.metric=e.metric.value;p.threshold=e.threshold.value;p.min_occurrences=e.min_occurrences_m.value;}
              if(p.delivery!=='NOTIFY'){p.rule_action=e.rule_action.value;p.confidence=e.confidence.value;if(p.rule_action==='QUARANTINE_ARTIFACT')p.target=e.target.value;}
              if(p.delivery==='NOTIFY'&&kind!=='METRIC')p.silence_builtin=e.silence_builtin.checked?'true':'false';
              return p;}
            function showTest(box,t){var h='';if(!t){box.innerHTML='';return;}
              h+='<div class="ap-box"><h3>'+ap().icon('science')+'Test result</h3><div style="font-size:14px;line-height:20px;overflow-wrap:anywhere">'+esc(t.message)+'</div>';
              if(t.test&&t.test.samples&&t.test.samples.length){h+='<div style="display:flex;flex-direction:column;gap:4px">';t.test.samples.slice(0,10).forEach(function(s){h+='<div class="ap-ev"><span style="color:var(--onv)">line '+num(s.line)+(s.level?' '+esc(s.level):'')+'</span> '+esc(s.text)+'</div>';});h+='</div>';}
              if(t.test&&t.test.aborted)h+='<div class="ap-muted">The pattern was stopped early: it needs too much time. Use a simpler pattern.</div>';
              box.innerHTML=h+'<div class="ap-muted">Nothing was fired or changed. Matching lines are shown with secrets hidden.</div></div>';}
            function mount(j){var list=document.querySelector('[data-sec="rules"] [data-apx-list]');if(!list)return;
              var ed=list.parentNode.querySelector('[data-apx-editor]');
              ap().setSec(list,listHtml(j));ap().count('rules',(j.rules||[]).length?String(j.rules.length):'');
              if(X.editing&&!ed.firstChild){ed.innerHTML=editorHtml(j,X.editing);groups(ed.querySelector('form'));}}
            function render(j){var s=document.querySelector('[data-sec="stats"]'),r=document.querySelector('[data-sec="rules"]');
              if(s)ap().setSec(s,statsHtml(j));
              if(r&&j.rules){if(!r.querySelector('[data-apx-list]'))r.innerHTML='<div data-apx-editor></div><div data-apx-list class="apx-g"></div>';mount(j);}}
            function editor(){return document.querySelector('[data-sec="rules"] [data-apx-editor]');}
            function openEditor(rule){var j=ap().data();if(!j)return;X.editing=rule;var ed=editor();if(!ed)return;ed.innerHTML=editorHtml(j,rule);groups(ed.querySelector('form'));mount(j);
              var f=ed.querySelector('input[name=name]');if(f&&f.focus)f.focus({preventScroll:true});ed.scrollIntoView&&ed.scrollIntoView({block:'nearest',behavior:matchMedia('(prefers-reduced-motion:reduce)').matches?'auto':'smooth'});}
            function closeEditor(){X.editing=null;var ed=editor(),had=ed&&ed.contains(document.activeElement);if(ed)ed.innerHTML='';if(ap().data())mount(ap().data());
              if(had){var n=document.querySelector('[data-sec="rules"] [data-apx="new"]');if(n)n.focus({preventScroll:true});}}
            function findRule(id){var j=ap().data(),r=null;((j&&j.rules)||[]).forEach(function(x){if(x.id===id)r=x;});return r;}
            function fromPreset(id){var j=ap().data(),pr=null;((j&&j.presets)||[]).forEach(function(x){if(x.id===id)pr=x;});if(!pr)return null;var f=pr.fields,r={id:'',name:f.name||pr.title,kind:f.kind||'LOG',pattern:f.pattern||'',patternMode:f.pattern_mode||'SUBSTRING',levels:(f.levels||'').split(',').filter(Boolean),plugin:'',minOccurrences:+(f.min_occurrences||1),windowMinutes:10,diagnosisType:f.diagnosis_type||'OOM',diagnosisMinConfidence:+(f.diagnosis_min_confidence||0),metric:f.metric||'TPS_BELOW',threshold:+(f.threshold||12),delivery:f.delivery||'NOTIFY',action:f.rule_action||'NOTIFY',target:'',confidence:+(f.confidence||80),silenceBuiltin:f.silence_builtin==='true',enabled:true};return r;}
            function send(params,button){var a=ap();if(!a||X.busy)return Promise.resolve(null);X.busy=true;if(button&&m3.busy)m3.busy(button,true);
              return m3.post(params).then(function(r){if(!r||r.cancelled)return null;var q=null;try{q=JSON.parse(r.html);}catch(e){}
                var msg=(q&&q.message)||r.msg||'',ok=q?q.ok!==false:r.ok!==false;if(!msg&&!r.ok)msg=r.status===403?'You are not allowed to do that.':'The request was refused.';
                return {ok:ok,msg:msg,q:q};}).catch(function(){return {ok:false,msg:'Request failed. Please try again.',q:null};}).then(function(res){X.busy=false;if(button&&document.documentElement.contains(button)&&m3.busy)m3.busy(button,false);return res;});}
            function done(res,after){if(!res)return;if(res.msg)m3.toast(res.msg,{error:!res.ok});if(after)after(res);ap().poll();}
            document.addEventListener('click',function(e){var b=e.target.closest&&e.target.closest('[data-apx]');var host=document.querySelector('[data-ap-live="hero"]');if(!b||!host||!host.contains(b)||b.disabled)return;
              var a=b.getAttribute('data-apx'),id=b.getAttribute('data-id');
              if(a==='period'){X.period=+id2(b)===90?90:30;ap().store('dash.ap.period',String(X.period));if(ap().data())render(ap().data());return;}
              if(a==='new')return openEditor({id:'',enabled:true});
              if(a==='cancel')return closeEditor();
              if(a==='edit'){var r=findRule(id);if(r)openEditor(r);return;}
              if(a==='preset'){var p=fromPreset(id);if(p)openEditor(p);return;}
              if(a==='apply')return send({action:'intel_autopilot_config',min_confidence:b.getAttribute('data-v'),return_to:'/intelligence'},b).then(function(res){done(res);});
              if(a==='toggle')return send({action:'intel_autopilot_rule_toggle',rule_id:id,enabled:b.getAttribute('data-on')==='1'?'false':'true',return_to:'/intelligence'},b).then(function(res){done(res);});
              if(a==='delete')return send({action:'intel_autopilot_rule_delete',rule_id:id,return_to:'/intelligence'},b).then(function(res){done(res,function(r){if(r.ok&&X.editing&&X.editing.id===id)closeEditor();});});
              var form=b.closest('form');if(!form)return;
              if(a==='save')return send(collect(form),b).then(function(res){done(res,function(r){if(r.ok)closeEditor();});});
              if(a==='test'){var p2=collect(form);p2.action='intel_autopilot_rule_test';p2.lines='500';var box=form.querySelector('[data-apx-test]');
                return send(p2,b).then(function(res){if(!res)return;showTest(box,{message:res.msg,test:res.q&&res.q.test});});}
            });
            function id2(b){return b.getAttribute('data-v');}
            document.addEventListener('input',function(e){var f=e.target.closest&&e.target.closest('form[data-apx-form]');if(f)live(f);});
            document.addEventListener('change',function(e){var f=e.target.closest&&e.target.closest('form[data-apx-form]');if(f)groups(f);});
            m3.apExtras={render:render};
            if(m3.ap&&m3.ap.data&&m3.ap.data())render(m3.ap.data());
            })();
            """.replace("__W0__", dash.web.Words.pick("Plugin or mod", "Mod")).replace("__W1__", dash.web.Words.pick("a plugin or", "a")).replace("__W2__", dash.web.Words.pick("plugin", "mod")).replace("__W3__", dash.web.Words.pick("Plugin", "Mod")).replace("__W4__", dash.web.Words.pick("Plugin or mod", "Mod"));
}
