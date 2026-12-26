package dash.web;

/**
 * Intelligence page sections for the Autopilot extras: "Learning" (statistics and the suggested threshold, A1) and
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
            .apx-tiles{display:grid;grid-template-columns:repeat(auto-fit,minmax(min(150px,100%),1fr));gap:10px}
            .apx-tile{background:var(--scl);border-radius:20px;padding:14px;display:flex;flex-direction:column;gap:2px;min-width:0}
            .apx-tile b{font-size:24px;line-height:32px;font-weight:700;font-variation-settings:'wdth' 112}
            .apx-table{width:100%;border-collapse:collapse;font-size:13px;line-height:18px}
            .apx-table th,.apx-table td{padding:6px 8px;text-align:right;border-bottom:1px solid var(--ov)}
            .apx-table th:first-child,.apx-table td:first-child{text-align:left}
            .apx-scroll{overflow-x:auto;max-width:100%}
            .apx-bars{display:flex;align-items:flex-end;gap:4px;height:64px}
            .apx-bars span{flex:1;min-width:6px;display:flex;flex-direction:column;justify-content:flex-end;border-radius:6px 6px 2px 2px;overflow:hidden;background:var(--sch)}
            .apx-bars i{display:block;width:100%}
            .apx-form{display:flex;flex-direction:column;gap:14px;background:var(--scl);border-radius:20px;padding:16px;margin:0}
            .apx-form select{width:100%;box-sizing:border-box;min-height:52px;border-radius:12px;border:1px solid var(--ol);background:transparent;padding:0 12px;color:var(--on);font-family:inherit;font-size:15px}
            .apx-checks{display:flex;gap:8px;flex-wrap:wrap}
            .apx-checks label{display:inline-flex;align-items:center;gap:8px;min-height:48px;padding:0 14px;border-radius:16px;background:var(--bg);cursor:pointer;font-size:14px}
            .apx-checks input{width:20px;height:20px;accent-color:var(--p)}
            .apx-presets{display:flex;gap:8px;flex-wrap:wrap}
            .apx-hidden{display:none!important}
            </style>
            """;

    private static final String RUNTIME = """
            (function(){
            var m3=window.m3;if(!m3)return;
            var TYPES={OOM:'Out of memory',WATCHDOG:'Server stalled',PORT_IN_USE:'Port in use',DISK_FULL:'Disk full',MIXIN_FAILURE:'Mixin failure',JAVA_INCOMPATIBLE:'Java version problem',MISSING_DEPENDENCY:'Missing dependency',PLUGIN_LOAD_FAILURE:'Plugin failed to load',MOD_LOAD_FAILURE:'Mod failed to load',CORRUPTION:'Corrupt data',WORLD_ERROR:'World error',CONFIG_INVALID:'Invalid configuration',OVERLOAD:'Server overloaded',REPEATED_EXCEPTION:'Repeated error',CRASH_REPORT:'Crash',CUSTOM_RULE:'Custom rule',UNKNOWN:'Before statistics were kept'};
            var KINDS={ARTIFACT:'__W0__',SYSTEM:'System',PANEL:'Panel',PLATFORM:'Server software',UNKNOWN:'Unknown'};
            var ACTIONS={CAPTURE_SNAPSHOT:'Take a restore point',QUARANTINE_ARTIFACT:'Quarantine __W1__ mod',APPLY_RETENTION:'Clean up expired logs and backups',RESTORE_CONFIG_FROM_SNAPSHOT:'Restore the latest snapshot',RESTART_SERVER:'Restart the server',NOTIFY:'Notify'};
            var X={editing:null,test:null,busy:false};
            function ap(){return m3.ap;}
            function esc(s){return m3.esc(s);}
            function num(x){return +x||0;}
            function pct(r){return r===null||r===undefined?'n/a':(Math.round(r*1000)/10)+'%';}
            function tname(k){return TYPES[k]||String(k||'').toLowerCase().replace(/_/g,' ');}
            function select(name,opts,val,attrs){var h='<select name="'+name+'" '+(attrs||'')+'>';opts.forEach(function(o){h+='<option value="'+esc(o[0])+'"'+(String(o[0])===String(val)?' selected':'')+'>'+esc(o[1])+'</option>';});return h+'</select>';}
            function when(t){var a=ap();return t?a.ago(t):'never';}
            /* ---------- A1: learning statistics ---------- */
            function tile(value,label,sub){return '<div class="apx-tile"><b>'+esc(value)+'</b><span style="font-weight:600">'+esc(label)+'</span><span class="ap-muted">'+esc(sub||'')+'</span></div>';}
            function countsRow(name,c){return '<tr><td>'+esc(name)+'</td><td>'+num(c.proposed)+'</td><td>'+num(c.executed)+'</td><td>'+num(c.fixed)+'</td><td>'+num(c.notFixed)+'</td><td>'+num(c.rejected)+'</td><td>'+num(c.undoneByHuman)+'</td></tr>';}
            function table(rows,first){return '<div class="apx-scroll"><table class="apx-table"><thead><tr><th>'+esc(first)+'</th><th>Proposed</th><th>Executed</th><th>Fixed</th><th>Not fixed</th><th>Rejected</th><th>Undone</th></tr></thead><tbody>'+rows+'</tbody></table></div>';}
            function bars(weeks){var max=1;weeks.forEach(function(w){max=Math.max(max,num(w.executed),num(w.rejected));});
              var h='<div class="apx-bars" role="img" aria-label="Executed actions per week over the last 13 weeks: '+esc(weeks.map(function(w){return num(w.executed);}).join(', '))+'">';
              weeks.forEach(function(w){var e=num(w.executed),f=num(w.fixed),n=num(w.notFixed),u=Math.max(0,e-f-n),total=Math.max(e,1);
                h+='<span title="'+esc(e+' executed, '+f+' fixed, '+n+' not fixed, '+num(w.rejected)+' rejected')+'" style="height:'+Math.max(e?8:2,Math.round(e/max*100))+'%">'
                  +(e?'<i style="height:'+Math.round(n/total*100)+'%;background:var(--e)"></i><i style="height:'+Math.round(u/total*100)+'%;background:var(--ol)"></i><i style="height:'+Math.round(f/total*100)+'%;background:var(--p)"></i>':'')+'</span>';});
              return h+'</div><div class="ap-muted">Each bar is one week, oldest on the left: fixed (colour), not fixed (red), not verified yet (grey).</div>';}
            function suggestionBox(j,st){var s=st.suggestion,v=j.viewer||{},cur=num(j.settings.minConfidence),h='<div class="ap-box"><h3>'+ap().icon('tune')+'Suggested threshold</h3>';
              if(!s.enough){return h+'<div class="ap-muted">Not enough data yet: '+num(s.verifiedSamples)+' of '+num(s.minSamples)+' verified results needed. Verified means Autopilot ran an action and later checked whether the problem came back.</div></div>';}
              h+='<div style="display:flex;align-items:center;gap:12px;flex-wrap:wrap"><div style="font-size:28px;font-weight:700;font-variation-settings:\\'wdth\\' 112">'+(s.suggested===null?'No suggestion':num(s.suggested)+'%')+'</div><div class="ap-muted">Now: '+cur+'%</div></div>';
              h+='<div class="ap-muted" style="font-size:14px;line-height:20px">'+esc(s.reasoning)+'</div>';
              h+='<div class="apx-scroll"><table class="apx-table"><thead><tr><th>At or above</th><th>Actions</th><th>Fixed</th><th>Share</th><th></th></tr></thead><tbody>';
              (s.candidates||[]).forEach(function(c){h+='<tr><td>'+num(c.threshold)+'%</td><td>'+num(c.samples)+'</td><td>'+num(c.fixed)+'</td><td>'+pct(c.rate)+'</td><td>'+(num(c.threshold)===num(s.suggested)?'<b>suggested</b>':(c.meets?'ok':''))+'</td></tr>';});
              h+='</tbody></table></div>';
              if(s.suggested!==null&&num(s.suggested)!==cur){
                h+='<div style="display:flex;gap:8px;flex-wrap:wrap;align-items:center">'+ap().btn('filled','check','Apply '+num(s.suggested)+'%','data-apx="apply" data-v="'+num(s.suggested)+'"'+(v.mainAdmin?'':' disabled aria-disabled="true"')+' '+ap().cf('tune','Change the threshold to '+num(s.suggested)+'%?','Autopilot will act on its own from '+num(s.suggested)+'% sure instead of '+cur+'%. Only change it if the numbers above convince you. You can set it back any time under Settings.','Change threshold'))
                  +(v.mainAdmin?'':'<span class="ap-muted">Only the main admin can change the threshold.</span>')+'</div>';}
              else if(s.suggested!==null)h+='<div class="ap-muted">Your threshold already matches the suggestion.</div>';
              return h+'<div class="ap-muted">Nothing is ever changed automatically. The suggestion is a guide based on past results.</div></div>';}
            function statsHtml(j){var st=j.stats;if(!st)return '';var t=st.total,w=st.windows||{},h='';
              var chipText=st.enoughData&&t.rightRate!==null?pct(t.rightRate)+' fixed':'collecting data';
              h+='<details class="ap-details" data-k="learn"><summary>'+ap().icon('monitoring',20,'color:var(--p)')+'Learning '+ap().chip(chipText,'neutral')+ap().icon('expand_more',24,'color:var(--onv)').replace('class="material-symbols-rounded"','class="material-symbols-rounded ap-chev"')+'</summary><div>';
              h+='<div class="ap-muted" style="font-size:14px;line-height:20px">How often Autopilot was right, and how often people stopped it. Counted from every action it proposed or ran. '+(st.enoughData?'':'Not enough data yet: rates are shown, but they mean little before '+num(st.minSamples)+' actions have a verified result (so far '+(num(t.fixed)+num(t.notFixed))+').')+'</div>';
              h+='<div class="apx-tiles">'+tile(String(num(t.executed)),'Actions executed',num(t.autoExecuted)+' automatic, '+num(t.approved)+' approved, '+num(t.manual)+' by hand')
                +tile(pct(t.rightRate),'Verified fixed',num(t.fixed)+' of '+num(t.executed)+' executed (not fixed: '+num(t.notFixed)+', not checked yet: '+num(t.unverified)+')')
                +tile(pct(t.rejectRate),'Rejected by people',num(t.rejected)+' of '+num(t.decided)+' decided')
                +tile(pct(t.undoRate),'Undone by people',num(t.undoneByHuman)+' of '+num(t.executed)+' executed')
                +tile(String(num(t.failed)),'Failed',num(t.cancelled)+' cancelled or expired')+'</div>';
              h+='<div class="ap-box"><h3>'+ap().icon('trending_up')+'Trend</h3><div class="ap-muted" style="font-size:14px;line-height:20px">'+esc(st.trend.text)+'</div>'
                +'<div class="apx-scroll"><table class="apx-table"><thead><tr><th>Period</th><th>Proposed</th><th>Executed</th><th>Fixed</th><th>Not fixed</th><th>Rejected</th><th>Undone</th></tr></thead><tbody>'
                +countsRow('Last 30 days',w.last30||t)+countsRow('30 days before',w.previous30||t)+countsRow('Last 90 days',w.last90||t)+'</tbody></table></div>'+bars(st.weeks||[])+'</div>';
              var rows='';(st.byType||[]).forEach(function(g){rows+=countsRow(tname(g.key),g.counts);});
              h+='<div class="ap-box"><h3>'+ap().icon('category')+'By type of problem</h3>'+(rows?table(rows,'Problem'):'<div class="ap-muted">Nothing has been proposed yet.</div>')+'</div>';
              rows='';(st.byKind||[]).forEach(function(g){rows+=countsRow(KINDS[g.key]||g.key,g.counts);});
              if(rows)h+='<div class="ap-box"><h3>'+ap().icon('extension')+'By culprit</h3>'+table(rows,'Culprit')+'</div>';
              h+=suggestionBox(j,st);
              h+='<div style="display:flex;gap:8px;flex-wrap:wrap">'+ap().link('outline','download','Export JSON',ap().url('/api/autopilot?export=1'))+'</div>';
              h+='<div class="ap-muted">The export has the numbers above and one anonymous row per proposal: type, kind of culprit, action, confidence, times and outcome. It contains no __W2__ names, people, log text or secrets.</div>';
              return h+'</div></details>';}
            /* ---------- A2: custom rules ---------- */
            function condText(r){if(r.kind==='LOG')return 'Log '+(r.patternMode==='REGEX'?'matches /':'contains \\u201c')+r.pattern+(r.patternMode==='REGEX'?'/':'\\u201d')+(r.levels&&r.levels.length?' at '+r.levels.join('/'):'')+(r.plugin?' from '+r.plugin:'')+', '+r.minOccurrences+'\\u00d7 within '+r.windowMinutes+' min';
              if(r.kind==='DIAGNOSIS')return 'Autopilot finds: '+tname(r.diagnosisType)+(num(r.diagnosisMinConfidence)>0?' (at least '+r.diagnosisMinConfidence+'% sure)':'');
              return (r.metric==='TPS_BELOW'?'TPS below '+r.threshold:'Memory above '+r.threshold+'%')+' for '+r.minOccurrences+' checks in a row';}
            function actText(r){if(r.delivery==='NOTIFY')return 'Notify only'+(r.silenceBuiltin?', and keep the built-in fix quiet':'');
              var a=ACTIONS[r.action]||r.action;return (r.delivery==='PROPOSE'?'Propose for approval: ':'Run under the normal rules: ')+a+(r.target?' ('+r.target+')':'')+' at '+r.confidence+'% sure';}
            function ruleRow(r,v){var can=!!v.canWrite,ma=!!v.mainAdmin,tr='';
              if(can){tr+=ap().btn('tonal',r.enabled?'toggle_on':'toggle_off',r.enabled?'On':'Off','data-apx="toggle" data-id="'+esc(r.id)+'" data-on="'+(r.enabled?'1':'0')+'" aria-pressed="'+r.enabled+'" aria-label="Rule '+esc(r.name)+' is '+(r.enabled?'on':'off')+'"'+(!r.enabled&&r.powerful&&!ma?' disabled aria-disabled="true"':''));
                tr+=ap().btn('outline','edit','Edit','data-apx="edit" data-id="'+esc(r.id)+'"'+(r.powerful&&!ma?' disabled aria-disabled="true"':''));
                tr+=ap().btn('tonal','delete','Delete','data-apx="delete" data-id="'+esc(r.id)+'" '+ap().cf('delete','Delete this rule?','The rule \\u201c'+r.name+'\\u201d is removed. Its history stays in the audit log.','Delete',true));}
              var sub=esc(condText(r))+'<br>'+esc(actText(r))+'<br>'+(num(r.hits)?'Fired '+num(r.hits)+(num(r.hits)===1?' time':' times')+', last '+esc(when(r.lastFiredAt)):'Has not fired yet');
              return ap().row(r.enabled?'rule':'do_not_disturb_on',esc(r.name)+' '+ap().chip(r.enabled?'On':'Off',r.enabled?'ok':'neutral')+(r.powerful?' '+ap().chip('Can act','warn'):''),sub,tr);}
            function listHtml(j){var rs=j.rules||[],v=j.viewer||{},o=j.ruleOptions||{};
              var h='<div class="ap-muted" style="font-size:14px;line-height:20px">Your own \\u201cif this, then that\\u201d rules. A rule only watches the log, a type of finding or a metric. When it fires it can tell people, propose an action for approval, or ask for one action under the usual rules: mode, confidence, daily limit, cooldown, restart switch, quiet hours and guardrails still apply, and the panel itself is never touched. A notify-only rule can also keep the built-in fix for the same finding quiet.</div>';
              if(!rs.length)h+='<div class="ap-muted">No rules yet. Start from an example below.</div>';
              else{h+='<div style="display:flex;flex-direction:column;gap:2px">';rs.forEach(function(r){h+=ruleRow(r,v);});h+='</div>';}
              h+='<div class="ap-muted">'+rs.length+' of '+num(o.maxRules||50)+' rules used.</div>';
              if(v.canWrite){h+='<div class="apx-presets">'+ap().btn('filled','add','New rule','data-apx="new"'+(rs.length>=num(o.maxRules||50)?' disabled aria-disabled="true"':''))+'</div>';
                h+='<div class="ap-muted">Examples:</div><div class="apx-presets">';(j.presets||[]).forEach(function(p){h+=ap().btn('outline','','Use example: '+p.title,'data-apx="preset" data-id="'+esc(p.id)+'" title="'+esc(p.description)+'"');});h+='</div>';}
              else h+='<div class="ap-muted">You can see the rules but not change them.</div>';
              return h;}
            function rulesHtml(j){var rs=j.rules;if(!rs)return '';
              return '<details class="ap-details" data-k="rules"><summary>'+ap().icon('rule',20,'color:var(--p)')+'Custom rules '+ap().chip(String(rs.length),'neutral')+ap().icon('expand_more',24,'color:var(--onv)').replace('class="material-symbols-rounded"','class="material-symbols-rounded ap-chev"')+'</summary><div><div data-apx-list></div><div data-apx-editor></div></div></details>';}
            function chk(name,val,on,label){return '<label><input type="checkbox" name="'+name+'" value="'+val+'"'+(on?' checked':'')+'> '+esc(label)+'</label>';}
            function editorHtml(j,r){var o=j.ruleOptions||{},v=j.viewer||{},ma=!!v.mainAdmin,isNew=!r.id;
              var kind=r.kind||'LOG',del=r.delivery||'NOTIFY';
              var h='<form class="apx-form" data-apx-form novalidate><div style="font-weight:700;font-size:16px">'+(isNew?'New rule':'Edit rule')+'</div><input type="hidden" name="id" value="'+esc(r.id||'')+'">';
              h+=ap().field('Name',ap().input('name',r.name||'','type="text" maxlength="'+num(o.maxName||60)+'" required'));
              h+=ap().field('Watch',select('kind',[['LOG','The server log'],['DIAGNOSIS','A type of finding'],['METRIC','TPS or memory']],kind));
              h+='<div data-g="LOG" style="display:flex;flex-direction:column;gap:14px">'+ap().field('Text or pattern to look for',ap().input('pattern',r.pattern||'','type="text" maxlength="'+num(o.maxPattern||200)+'"'))
                +ap().field('Pattern type',select('pattern_mode',[['SUBSTRING','Plain text (ignores case)'],['REGEX','Regular expression (safe subset)']],r.patternMode||'SUBSTRING'))
                +'<div><div class="ap-muted" style="margin-bottom:6px">Only these log levels (none ticked = any)</div><div class="apx-checks">'+(o.levels||['INFO','WARN','ERROR','FATAL']).map(function(l){return chk('lv',l,(r.levels||[]).indexOf(l)>=0,l);}).join('')+'</div></div>'
                +ap().field('__W3__ or logger filter (optional)',ap().input('plugin',r.plugin||'','type="text" maxlength="60"'))
                +ap().field('Fire after this many matches',ap().input('min_occurrences',r.minOccurrences||1,'type="number" inputmode="numeric" min="1" max="1000"'))
                +ap().field('Within minutes',ap().input('window_minutes',r.windowMinutes||10,'type="number" inputmode="numeric" min="1" max="1440"'))+'</div>';
              h+='<div data-g="DIAGNOSIS" style="display:flex;flex-direction:column;gap:14px">'+ap().field('Type of finding',select('diagnosis_type',(o.diagnosisTypes||[]).map(function(t){return [t,tname(t)];}),r.diagnosisType||'OOM'))
                +ap().field('At least this sure (0 = any)',ap().input('diagnosis_min_confidence',num(r.diagnosisMinConfidence),'type="number" inputmode="numeric" min="0" max="100"'))+'</div>';
              h+='<div data-g="METRIC" style="display:flex;flex-direction:column;gap:14px">'+ap().field('Metric',select('metric',[['TPS_BELOW','TPS below'],['MEMORY_ABOVE','Memory above (percent)']],r.metric||'TPS_BELOW'))
                +ap().field('Limit',ap().input('threshold',r.threshold||12,'type="text" inputmode="decimal"'))
                +ap().field('Checks in a row (one per minute)',ap().input('min_occurrences_m',r.kind==='METRIC'?r.minOccurrences:3,'type="number" inputmode="numeric" min="1" max="60"'))+'</div>';
              h+=ap().field('When it fires',select('delivery',[['NOTIFY','Notify only (default)'],['PROPOSE','Propose an action for approval'+(ma?'':' (main admin)')],['RUN','Run one action under the normal rules'+(ma?'':' (main admin)')]],del,ma?'':'data-nomain="1"'));
              if(!ma)h+='<div class="ap-muted">Only the main admin can create or change a rule that does more than notify.</div>';
              h+='<div data-g="ACT" style="display:flex;flex-direction:column;gap:14px">'+ap().field('Action',select('rule_action',(o.actions||[]).map(function(a){return [a,ACTIONS[a]||a];}),r.action&&r.action!=='NOTIFY'?r.action:'RESTART_SERVER'))
                +'<div data-g="TARGET">'+ap().field('__W4__ file to quarantine (e.g. Example.jar)',ap().input('target',r.target||'','type="text" maxlength="100"'))+'</div>'
                +ap().field('How sure the rule is (50-100)',ap().input('confidence',r.confidence||80,'type="number" inputmode="numeric" min="50" max="100"'))
                +'<div class="ap-muted">Autopilot acts on its own only when this reaches its own threshold in Auto mode; below that the action waits for approval. A restart additionally needs the restart switch, an empty server and the restart window.</div></div>';
              h+='<div data-g="SILENCE" class="apx-checks">'+chk('silence_builtin','true',!!r.silenceBuiltin,'Also keep the built-in fix for the same finding quiet (notify only wins)')+'</div>';
              h+='<div class="apx-checks">'+chk('enabled','true',isNew?true:!!r.enabled,'Rule is on')+'</div>';
              h+='<div data-apx-test aria-live="polite"></div>';
              h+='<div style="display:flex;gap:8px;flex-wrap:wrap">'+ap().btn('filled','save','Save rule','data-apx="save"')+ap().btn('tonal','science','Test against the last 500 log lines','data-apx="test"')+ap().btn('outline','close','Cancel','data-apx="cancel"')+'</div></form>';
              return h;}
            function groups(form){var kind=form.elements.kind.value,del=form.elements.delivery.value,q=function(g){return form.querySelector('[data-g="'+g+'"]');};
              ['LOG','DIAGNOSIS','METRIC'].forEach(function(g){q(g).classList.toggle('apx-hidden',g!==kind);});
              q('ACT').classList.toggle('apx-hidden',del==='NOTIFY');q('SILENCE').classList.toggle('apx-hidden',del!=='NOTIFY'||kind==='METRIC');
              q('TARGET').classList.toggle('apx-hidden',form.elements.rule_action.value!=='QUARANTINE_ARTIFACT');}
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
            function mount(j){var det=document.querySelector('[data-sec="rules"] [data-apx-list]');if(!det)return;
              var ed=det.parentNode.querySelector('[data-apx-editor]');
              ap().setSec(det,listHtml(j));
              if(X.editing&&!ed.firstChild){ed.innerHTML=editorHtml(j,X.editing);groups(ed.querySelector('form'));}}
            function render(j){var s=document.querySelector('[data-sec="stats"]'),r=document.querySelector('[data-sec="rules"]');
              if(s)ap().setSec(s,statsHtml(j));
              if(r){if(!r.querySelector('[data-apx-list]'))r.innerHTML=rulesHtml(j);mount(j);}}
            function editor(){return document.querySelector('[data-sec="rules"] [data-apx-editor]');}
            function openEditor(rule){var j=ap().data();if(!j)return;X.editing=rule;var ed=editor();if(!ed)return;ed.innerHTML=editorHtml(j,rule);groups(ed.querySelector('form'));
              var det=ed.closest('details');if(det)det.open=true;var f=ed.querySelector('input[name=name]');if(f&&f.focus)f.focus();ed.scrollIntoView&&ed.scrollIntoView({block:'nearest'});}
            function closeEditor(){X.editing=null;var ed=editor();if(ed)ed.innerHTML='';}
            function findRule(id){var j=ap().data(),r=null;((j&&j.rules)||[]).forEach(function(x){if(x.id===id)r=x;});return r;}
            function fromPreset(id){var j=ap().data(),pr=null;((j&&j.presets)||[]).forEach(function(x){if(x.id===id)pr=x;});if(!pr)return null;var f=pr.fields,r={id:'',name:f.name||pr.title,kind:f.kind||'LOG',pattern:f.pattern||'',patternMode:f.pattern_mode||'SUBSTRING',levels:(f.levels||'').split(',').filter(Boolean),plugin:'',minOccurrences:+(f.min_occurrences||1),windowMinutes:10,diagnosisType:f.diagnosis_type||'OOM',diagnosisMinConfidence:+(f.diagnosis_min_confidence||0),metric:f.metric||'TPS_BELOW',threshold:+(f.threshold||12),delivery:f.delivery||'NOTIFY',action:f.rule_action||'NOTIFY',target:'',confidence:+(f.confidence||80),silenceBuiltin:f.silence_builtin==='true',enabled:true};return r;}
            function send(params,button){var a=ap();if(!a||X.busy)return Promise.resolve(null);X.busy=true;if(button&&m3.busy)m3.busy(button,true);
              return m3.post(params).then(function(r){if(!r||r.cancelled)return null;var q=null;try{q=JSON.parse(r.html);}catch(e){}
                var msg=(q&&q.message)||r.msg||'',ok=q?q.ok!==false:r.ok!==false;if(!msg&&!r.ok)msg=r.status===403?'You are not allowed to do that.':'The request was refused.';
                return {ok:ok,msg:msg,q:q};}).catch(function(){return {ok:false,msg:'Request failed. Please try again.',q:null};}).then(function(res){X.busy=false;if(button&&document.documentElement.contains(button)&&m3.busy)m3.busy(button,false);return res;});}
            function done(res,after){if(!res)return;if(res.msg)m3.toast(res.msg,{error:!res.ok});if(after)after(res);ap().poll();}
            document.addEventListener('click',function(e){var b=e.target.closest&&e.target.closest('[data-apx]');var host=document.querySelector('[data-ap-live="hero"]');if(!b||!host||!host.contains(b)||b.disabled)return;
              var a=b.getAttribute('data-apx'),id=b.getAttribute('data-id');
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
            document.addEventListener('change',function(e){var f=e.target.closest&&e.target.closest('form[data-apx-form]');if(f)groups(f);});
            m3.apExtras={render:render};
            if(m3.ap&&m3.ap.data&&m3.ap.data())render(m3.ap.data());
            })();
            """.replace("__W0__", dash.web.Words.pick("Plugin or mod", "Mod")).replace("__W1__", dash.web.Words.pick("a plugin or", "a")).replace("__W2__", dash.web.Words.pick("plugin", "mod")).replace("__W3__", dash.web.Words.pick("Plugin", "Mod")).replace("__W4__", dash.web.Words.pick("Plugin or mod", "Mod"));
}
