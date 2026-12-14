package dash.web;

import dash.Dash;
import dash.StatsCollector;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Locale;

/** Server graphs screen of the "Dash M3 Expressive v2" design (live area charts over retained samples). */
public final class GraphsPage {
    private GraphsPage() { }

    private static StatsCollector collector() {
        return Dash.getStatsCollector();
    }

    private static Path dataFolder() {
        return Dash.getInstance().getDataFolder().toPath();
    }

    public static String render() {
        StatsCollector collector = collector();
        String json = collector == null ? "[]" : collector.getHistoryJson();
        StatsCollector.StatsSample s = collector == null ? null : collector.getLatest();
        long ramMax = s == null ? Math.max(1, Runtime.getRuntime().maxMemory() / 1024 / 1024) : Math.max(1, s.ramMax);

        StringBuilder html = new StringBuilder(10_000);
        html.append("<div data-screen-label=\"Graphs\" style=\"display:flex;flex-direction:column;gap:16px\">")
                .append("<div style=\"display:flex;align-items:center;gap:8px;flex-wrap:wrap\"><div id=\"gr-ranges\" role=\"group\" aria-label=\"Time range\" style=\"display:flex;gap:2px\">");
        String[] ranges = {"1h", "6h", "24h", "7d"};
        for (int i = 0; i < ranges.length; i++) {
            boolean on = i == 0;
            html.append("<button type=\"button\" data-range=\"").append(ranges[i]).append("\" data-i=\"").append(i).append("\" aria-pressed=\"").append(on)
                    .append("\" style=\"height:48px;min-width:56px;padding:0 14px;border:0;border-radius:").append(M3.segRadius(i, 4, on))
                    .append(";background:").append(M3.segBg(on)).append(";color:").append(M3.segFg(on)).append(";font-weight:600;cursor:pointer\">")
                    .append(ranges[i]).append("</button>");
        }
        html.append("</div><span style=\"flex:1\"></span>")
                .append("<button type=\"button\" id=\"gr-live\" aria-pressed=\"true\" style=\"height:48px;padding:0 18px;border:0;border-radius:24px;background:var(--okc);color:var(--onokc);font-weight:700;cursor:pointer;display:flex;align-items:center;gap:6px\"><span class=\"material-symbols-rounded\" aria-hidden=\"true\" style=\"font-size:18px\">sensors</span><span>Live</span></button>")
                .append("<button type=\"button\" id=\"gr-json\" title=\"Export JSON\" aria-label=\"Export JSON\" style=\"width:48px;height:48px;border-radius:24px;border:1px solid var(--ol);background:transparent;color:var(--onv);display:grid;place-items:center;cursor:pointer\"><span class=\"material-symbols-rounded\" style=\"font-size:20px\">data_object</span></button>")
                .append("<button type=\"button\" id=\"gr-csv\" title=\"Export CSV\" aria-label=\"Export CSV\" style=\"width:48px;height:48px;border-radius:24px;border:1px solid var(--ol);background:transparent;color:var(--onv);display:grid;place-items:center;cursor:pointer\"><span class=\"material-symbols-rounded\" style=\"font-size:20px\">table_view</span></button>")
                .append("</div>")
                .append("<div id=\"gr-empty\" style=\"display:none;padding:56px 24px;flex-direction:column;align-items:center;gap:12px;background:var(--scl);border-radius:32px;color:var(--onv)\"><span class=\"material-symbols-rounded\" style=\"font-size:40px\">monitoring</span><div style=\"font-size:16px;font-weight:600;color:var(--on)\">No samples in this range yet</div><div>Dash records a sample every 10 seconds and draws the charts as telemetry arrives.</div></div>")
                .append("<div id=\"gr-grid\" style=\"display:grid;grid-template-columns:repeat(auto-fit,minmax(min(360px,100%),1fr));gap:12px\">")
                .append(chart("tps", "TPS", "Target 20", "var(--p)", s == null ? 20 : Math.min(20, s.tps), 2, "", "16", "20.5"))
                .append(chart("ram", "RAM", "MB used", "var(--t)", s == null ? 0 : s.ramUsed, 0, "", "0", String.valueOf(ramMax)))
                .append(chart("cpu", "CPU", "Percent", "var(--ok)", s == null ? 0 : Math.round(s.cpuUsage), 0, "%", "0", "100"))
                .append(chart("mspt", "MSPT", "Lower is better", "var(--warn)", s == null ? 0 : s.mspt, 1, "", "0", "50"))
                .append("</div></div>");
        html.append(script(json));
        return HtmlTemplate.page("Graphs", "/graphs", html.toString());
    }

    private static String chart(String key, String title, String detail, String color, double num, int dec, String unit, String min, String max) {
        return "<article data-chart=\"" + key + "\" style=\"background:var(--scl);border-radius:32px;padding:20px 20px 12px;display:flex;flex-direction:column;gap:6px;min-width:0\">"
                + "<div style=\"display:flex;align-items:baseline;gap:10px\"><span style=\"font-size:16px;font-weight:600\">" + title + "</span><span style=\"font-size:12px;color:var(--onv);flex:1\">" + detail + "</span>"
                + "<span style=\"font-size:32px;line-height:40px;font-weight:800;font-variation-settings:'wdth' 125;color:" + color + "\"><m3-count data-num value=\"" + String.format(Locale.ROOT, "%.3f", num)
                + "\" decimals=\"" + dec + "\"></m3-count>" + unit + "</span></div>"
                + "<div data-c-slot data-min=\"" + min + "\" data-max=\"" + max + "\" data-color=\"" + color + "\" data-unit=\"" + unit + "\" data-dec=\"" + dec + "\" style=\"height:170px\"></div>"
                + "<div style=\"display:flex;justify-content:space-between;font-size:11px;color:var(--onv)\"><span data-from>60 min ago</span><span>now</span></div></article>";
    }

    private static String script(String json) {
        String data = json == null || json.isBlank() ? "[]" : json;
        return "<script>(function(){\n"
                + "var all=" + data + ",range='1h',live=true,N=60,spans={'1h':36e5,'6h':216e5,'24h':864e5,'7d':6048e5},from={'1h':'60 min ago','6h':'6 h ago','24h':'24 h ago','7d':'7 days ago'};\n"
                + "var KEYS={tps:function(p){return Math.min(20,+p.tps||0);},ram:function(p){return +p.ram||+p.ramUsed||0;},cpu:function(p){return +p.cpuUsage||0;},mspt:function(p){return +p.mspt||0;}};\n"
                + "var series={},bucketIdx=-1,acc={},firstBucket=0;\n"
                + "function epoch(v){var n=+v||0;return n>0&&n<1e12?n*1000:n;}\n"
                + "function bucketMs(){return spans[range]/N;}\n"
                + "function build(){var now=Date.now(),bm=bucketMs(),end=Math.floor(now/bm),start=end-N+1,sums={},cnt={};Object.keys(KEYS).forEach(function(k){sums[k]=new Array(N).fill(0);cnt[k]=new Array(N).fill(0);});\n"
                + " (Array.isArray(all)?all:[]).forEach(function(p){var b=Math.floor(epoch(p.t)/bm)-start;if(b<0||b>=N)return;Object.keys(KEYS).forEach(function(k){sums[k][b]+=KEYS[k](p);cnt[k][b]++;});});\n"
                + " var any=false,firstB=N;(Array.isArray(all)?all:[]).forEach(function(p){var b=Math.floor(epoch(p.t)/bm)-start;if(b>=0&&b<N&&b<firstB)firstB=b;});\n"
                + " Object.keys(KEYS).forEach(function(k){var out=[],last=null;for(var i=0;i<N;i++){if(cnt[k][i]){last=sums[k][i]/cnt[k][i];any=true;}out.push(last);}series[k]=out.slice(Math.min(firstB,N-1)).map(function(v){return v==null?0:+v.toFixed(3);});});\n"
                + " firstBucket=any?Math.min(firstB,N-1):0;\n"
                + " bucketIdx=end;acc={};Object.keys(KEYS).forEach(function(k){if(cnt[k][N-1])acc[k]={sum:sums[k][N-1],n:cnt[k][N-1]};});return any;}\n"
                + "function fromLabel(){if(!firstBucket)return from[range];var m=Math.round((N-firstBucket)*bucketMs()/6e4);return m<90?m+' min ago':(m<2880?Math.round(m/60)+' h ago':Math.round(m/1440)+' days ago');}\n"
                + "function chartEl(card){var c=card.querySelector('m3-chart');if(c)return c;var slot=card.querySelector('[data-c-slot]');c=document.createElement('m3-chart');['min','max','color','unit'].forEach(function(a){c.setAttribute(a,slot.getAttribute('data-'+a));});c.setAttribute('decimals',slot.getAttribute('data-dec'));c.setAttribute('height','170');c.setAttribute('label',(card.querySelector('span')||{}).textContent||'Chart');c._slot=slot;return c;}\n"
                + "function draw(){var seen=build();document.getElementById('gr-empty').style.display=seen?'none':'flex';document.getElementById('gr-grid').style.display=seen?'grid':'none';\n"
                + " Object.keys(KEYS).forEach(function(k){var card=document.querySelector('[data-chart=\"'+k+'\"]');if(!card)return;var c=chartEl(card);c.setAttribute('interval',String(Math.round(bucketMs()/1000)));\n"
                + "  if(k==='ram'){var mx=0;(all||[]).forEach(function(p){mx=Math.max(mx,+p.ramMax||0);});if(mx)c.setAttribute('max',String(mx));}if(k==='mspt'){var mm=Math.max.apply(null,series[k].concat([0]));c.setAttribute('max',String(Math.max(50,Math.ceil(mm*1.1))));}if(k==='tps'){var tm=Math.min.apply(null,series[k].concat([20]));c.setAttribute('min',String(Math.max(0,Math.min(16,Math.floor(tm)))));}c.setAttribute('values',series[k].join(','));if(c._slot){c._slot.replaceWith(c);c._slot=null;}card.querySelector('[data-from]').textContent=fromLabel();});}\n"
                + "function liveTick(s){if(!live)return;var vals={tps:Math.min(20,s.tps),ram:s.ramUsed,cpu:s.cpu,mspt:s.mspt};\n"
                + " Object.keys(vals).forEach(function(k){var card=document.querySelector('[data-chart=\"'+k+'\"]');if(card)card.querySelector('[data-num]').setAttribute('value',k==='ram'||k==='cpu'?Math.round(vals[k]):vals[k]);});\n"
                + " if(!live||!series.tps)return;var idx=Math.floor(Date.now()/bucketMs()),fresh=idx>bucketIdx;if(fresh)acc={};\n"
                + " Object.keys(vals).forEach(function(k){var a=acc[k]||(acc[k]={sum:0,n:0});a.sum+=vals[k];a.n++;var v=+(a.sum/a.n).toFixed(3),arr=series[k].slice();if(fresh)arr=arr.length>=N?arr.slice(1).concat([v]):arr.concat([v]);else arr[arr.length-1]=v;series[k]=arr;\n"
                + "  var card=document.querySelector('[data-chart=\"'+k+'\"]'),c=card&&card.querySelector('m3-chart');if(c)c.setAttribute('values',arr.join(','));});\n"
                + " bucketIdx=idx;}\n"
                + "function load(){var g=document.getElementById('gr-grid');g.style.transition='opacity .15s var(--std)';g.style.opacity='.5';fetch('/api/stats/history?range='+range,{credentials:'same-origin',cache:'no-store'}).then(function(r){return r.ok?r.json():null;}).then(function(j){if(Array.isArray(j)){all=j;draw();}}).catch(function(){}).then(function(){g.style.opacity='';});}\n"
                + "var rb=[].slice.call(document.querySelectorAll('#gr-ranges [data-range]'));function seg(i,on){return on?'20px':(i===0?'20px 6px 6px 20px':i===3?'6px 20px 20px 6px':'6px');}\n"
                + "rb.forEach(function(b){b.addEventListener('click',function(){range=b.getAttribute('data-range');rb.forEach(function(x){var on=x===b,i=+x.getAttribute('data-i');x.style.borderRadius=seg(i,on);x.style.background=on?'var(--p)':'var(--sch)';x.style.color=on?'var(--op)':'var(--onv)';x.setAttribute('aria-pressed',String(on));});load();});});\n"
                + "var lb=document.getElementById('gr-live');lb.addEventListener('click',function(){live=!live;lb.style.background=live?'var(--okc)':'var(--sch)';lb.style.color=live?'var(--onokc)':'var(--onv)';lb.setAttribute('aria-pressed',String(live));lb.firstChild.textContent=live?'sensors':'sensors_off';lb.lastChild.textContent=live?'Live':'Paused';if(live)load();});\n"
                + "function download(name,type,text){var a=document.createElement('a');a.href=URL.createObjectURL(new Blob([text],{type:type}));a.download=name;document.body.appendChild(a);a.click();setTimeout(function(){URL.revokeObjectURL(a.href);a.remove();},800);}\n"
                + "function rows(){var cut=Date.now()-spans[range];return (all||[]).filter(function(p){return epoch(p.t)>=cut;});}\n"
                + "document.getElementById('gr-json').addEventListener('click',function(){download('dash-graphs-'+range+'.json','application/json',JSON.stringify(rows(),null,2));m3.toast('Export started');});\n"
                + "document.getElementById('gr-csv').addEventListener('click',function(){var r=rows(),csv='time,tps,mspt,ram_mb,ram_max_mb,cpu_percent,overworld_chunks,nether_chunks,end_chunks\\n'+r.map(function(p){return [new Date(epoch(p.t)).toISOString(),p.tps,p.mspt,p.ram,p.ramMax,p.cpuUsage,p.ow,p.nether,p.end].join(',');}).join('\\n');download('dash-graphs-'+range+'.csv','text/csv',csv);m3.toast('Export started');});\n"
                + "draw();m3.onStats(liveTick);m3.every(function(){if(live)load();},60000);\n"
                + "})();</script>";
    }
}
