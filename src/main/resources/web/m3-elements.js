(function(){
if(window.__m3el)return;window.__m3el=1;
const RMQ=matchMedia('(prefers-reduced-motion: reduce)');const RM=()=>RMQ.matches;
/* number locale follows the panel language (window.__dashLang), not a hard-coded en-US */
const LOC=()=>{const l=window.__dashLang;return !l||l==='en'?'en-US':l==='zh-tw'?'zh-TW':l;};
const eo=t=>1-Math.pow(1-t,3);
const bo=t=>{const c1=1.5,c3=c1+1;return 1+c3*Math.pow(t-1,3)+c1*Math.pow(t-1,2);};
const NS='http://www.w3.org/2000/svg';
const mk=(tag,a)=>{const e=document.createElementNS(NS,tag);for(const k in a)e.setAttribute(k,a[k]);return e;};
const f2=n=>n.toFixed(2);
const sr=el=>el.shadowRoot||el.attachShadow({mode:'open'});
const SH=[[9,.08],[4,.18],[12,.05],[6,.11],[2,.12],[8,.07]];

/* M3 ripple on every button */
document.addEventListener('pointerdown',e=>{
  const b=e.target.closest&&e.target.closest('button');if(!b||b.disabled||RM()||b.classList.contains('m3-switch'))return;
  const r=b.getBoundingClientRect(),size=Math.max(r.width,r.height)*2.4;
  const s=document.createElement('span');
  s.style.cssText='position:absolute;left:'+(e.clientX-r.left-size/2)+'px;top:'+(e.clientY-r.top-size/2)+'px;width:'+size+'px;height:'+size+'px;border-radius:50%;background:currentColor;pointer-events:none;opacity:0;z-index:0';
  b.appendChild(s);
  s.animate([{transform:'scale(0)',opacity:.22},{transform:'scale(1)',opacity:.12}],{duration:520,easing:'cubic-bezier(.2,0,0,1)',fill:'forwards'});
  let done=false;const end=()=>{if(done)return;done=true;const a=s.animate([{opacity:.12},{opacity:0}],{duration:380,delay:120,fill:'forwards'});a.onfinish=()=>s.remove();};
  window.addEventListener('pointerup',end,{once:true});window.addEventListener('pointercancel',end,{once:true});setTimeout(end,1600);
},true);

/* Animated number */
class Count extends HTMLElement{
  static get observedAttributes(){return['value']}
  connectedCallback(){this.style.fontVariantNumeric='tabular-nums';if(this.cur==null)this.set(+this.getAttribute('value')||0,true);else this.draw();}
  attributeChangedCallback(n,o,v){if(o===v||!this.isConnected)return;const to=+v;if(isNaN(to))return;this.set(to,this.cur==null);}
  set(to,now){cancelAnimationFrame(this.raf);if(now||RM()){this.cur=to;this.draw();return;}
    const from=this.cur,t0=performance.now(),d=700;
    const st=t=>{const k=Math.min(1,(t-t0)/d);this.cur=from+(to-from)*eo(k);this.draw();if(k<1)this.raf=requestAnimationFrame(st);};this.raf=requestAnimationFrame(st);}
  draw(){let d=parseInt(this.getAttribute('decimals'),10);if(!(d>=0&&d<=6))d=0;sr(this).textContent=this.cur.toLocaleString('en-US',{minimumFractionDigits:d,maximumFractionDigits:d});}
}
customElements.define('m3-count',Count);

/* spring helper */
function Spring(v){this.v=v;this.t=v;this.vel=0;}
Spring.prototype.step=function(dt,k,c){k=k||170;c=c||19;const a=(this.t-this.v)*k-this.vel*c;this.vel+=a*dt;this.v+=this.vel*dt;if(Math.abs(this.t-this.v)<1e-4&&Math.abs(this.vel)<1e-4){this.v=this.t;this.vel=0;}};

/* Wavy circular progress */
class Ring extends HTMLElement{
  static get observedAttributes(){return['value']}
  connectedCallback(){
    if(!this.svg){sr(this).innerHTML='';
      const S=this.S=+(this.getAttribute('size')||180),sw=this.sw=+(this.getAttribute('stroke')||10);
      this.style.cssText+=';display:block;width:'+S+'px;height:'+S+'px';
      this.svg=mk('svg',{width:S,height:S,viewBox:'0 0 '+S+' '+S});this.svg.style.cssText='display:block;overflow:visible';
      this.tr=mk('path',{fill:'none','stroke-width':sw,'stroke-linecap':'round'});this.tr.style.stroke=this.getAttribute('track')||'var(--sc2)';this.tr.style.transition='stroke .4s';
      this.w=mk('path',{fill:'none','stroke-width':sw,'stroke-linecap':'round','stroke-linejoin':'round'});this.w.style.stroke=this.getAttribute('color')||'var(--p)';this.w.style.transition='stroke .4s';
      this.svg.append(this.tr,this.w);sr(this).append(this.svg);
      this.sp=new Spring(0);this.sp.t=this.val();this.ph=0;this.A=0;
    }
    this.lbl();this.loop();
  }
  lbl(){if(!this.hasAttribute('role')||this._autoRole){this._autoRole=1;this.setAttribute('role','img');}
    if(!this.getAttribute('aria-label')||this._autoLabel){this._autoLabel=1;this.setAttribute('aria-label',Math.round(this.val()*100)+' %');}}
  val(){return Math.max(0,Math.min(1,+this.getAttribute('value')||0));}
  disconnectedCallback(){cancelAnimationFrame(this.raf);this.raf=0;}
  attributeChangedCallback(n){if(this.sp)this.sp.t=this.val();if(this.getAttribute('color')&&this.w)this.w.style.stroke=this.getAttribute('color');if(n==='value'&&this.svg){this.lbl();this.loop();}}
  loop(){if(this.raf)return;let last=performance.now();
    const f=t=>{const dt=Math.min(.05,(t-last)/1000);last=t;
      if(!document.hidden){this.sp.step(dt,90,13);const still=this.hasAttribute('still')||RM();this.ph+=still?0:dt*2.4;const amp=+(this.getAttribute('amp')||4);this.A+=(amp-this.A)*Math.min(1,dt*3);this.draw();
        /* a still / reduced-motion ring is static once the spring has settled: stop burning frames */
        if(still&&this.sp.v===this.sp.t&&Math.abs(this.A-amp)<.01){this.raf=0;return;}}
      this.raf=requestAnimationFrame(f);};
    this.raf=requestAnimationFrame(f);}
  draw(){const S=this.S,c=S/2,sw=this.sw,A=this.A,R=c-sw/2-A-1,st=-Math.PI/2,waves=+(this.getAttribute('waves')||14);
    const fr=Math.max(.015,Math.min(1,this.sp.v)),en=st+Math.PI*2*fr,n=Math.max(8,Math.round(220*fr));let d='';
    for(let i=0;i<=n;i++){const a=st+(en-st)*i/n,tap=Math.min(1,i/6,(n-i)/6),r=R+A*tap*Math.sin(waves*(a-st)-this.ph);d+=(i?'L':'M')+f2(c+r*Math.cos(a))+' '+f2(c+r*Math.sin(a));}
    this.w.setAttribute('d',d);
    const gap=(sw+8)/R,ts=en+gap,te=st+Math.PI*2-gap;let t='';
    if(te>ts){const lg=(te-ts)>Math.PI?1:0;t='M'+f2(c+R*Math.cos(ts))+' '+f2(c+R*Math.sin(ts))+' A'+f2(R)+' '+f2(R)+' 0 '+lg+' 1 '+f2(c+R*Math.cos(te))+' '+f2(c+R*Math.sin(te));}
    this.tr.setAttribute('d',t);}
}
customElements.define('m3-ring',Ring);

/* Wavy linear progress (determinate or indeterminate) */
class Wave extends HTMLElement{
  static get observedAttributes(){return['value']}
  connectedCallback(){
    if(!this.svg){sr(this).innerHTML='';
      const H=this.H=+(this.getAttribute('height')||16);
      this.style.cssText+=';display:block;width:100%;height:'+H+'px';
      this.svg=mk('svg',{height:H});this.svg.style.cssText='display:block;width:100%;overflow:visible';
      const sw=this.sw=+(this.getAttribute('stroke')||5);
      this.tr=mk('path',{fill:'none','stroke-width':sw,'stroke-linecap':'round'});this.tr.style.stroke=this.getAttribute('track')||'var(--sc2)';
      this.w=mk('path',{fill:'none','stroke-width':sw,'stroke-linecap':'round','stroke-linejoin':'round'});this.w.style.stroke=this.getAttribute('color')||'var(--p)';
      this.svg.append(this.tr,this.w);sr(this).append(this.svg);
      this.W=this.getBoundingClientRect().width||300;this.ro=new ResizeObserver(e=>{this.W=e[0].contentRect.width;});this.ro.observe(this);
      this.sp=new Spring(0);this.sp.t=+(this.getAttribute('value')||0);this.ph=0;this.t0=performance.now();
    }
    this.loop();
  }
  disconnectedCallback(){cancelAnimationFrame(this.raf);this.raf=0;}
  attributeChangedCallback(){if(this.sp)this.sp.t=Math.max(0,Math.min(1,+this.getAttribute('value')||0));}
  loop(){if(this.raf)return;let last=performance.now();
    const f=t=>{const dt=Math.min(.05,(t-last)/1000);last=t;if(!document.hidden){this.sp.step(dt,90,13);this.ph+=RM()?0:dt*5;this.draw(t);}this.raf=requestAnimationFrame(f);};
    this.raf=requestAnimationFrame(f);}
  seg(x0,x1){const H=this.H,amp=+(this.getAttribute('amp')||3),wl=+(this.getAttribute('wavelength')||22);let d='';if(x1-x0<1)return '';
    for(let x=x0,i=0;x<=x1+.01;x+=2,i++){const y=H/2+amp*Math.sin(x/wl*Math.PI*2-this.ph);d+=(i?'L':'M')+f2(x)+' '+f2(y);}return d;}
  line(x0,x1){return x1-x0>1?'M'+f2(x0)+' '+this.H/2+' L'+f2(x1)+' '+this.H/2:'';}
  draw(t){const W=this.W,sw=this.sw,g=sw+6,a=sw/2,b=W-sw/2;this.svg.setAttribute('viewBox','0 0 '+W+' '+this.H);
    if(this.hasAttribute('indeterminate')){const p=((t-this.t0)/1700)%1,head=a+(b-a)*eo(Math.min(1,p*1.25)),tail=a+(b-a)*eo(Math.max(0,(p-.28)/.72));
      this.w.setAttribute('d',this.seg(tail,head));this.tr.setAttribute('d',[this.line(a,tail-g),this.line(head+g,b)].join(' '));return;}
    const end=a+(b-a)*this.sp.v;this.w.setAttribute('d',this.seg(a,end));this.tr.setAttribute('d',this.line(Math.min(b,end+g),b));}
}
customElements.define('m3-wave',Wave);

/* Morphing shape loading indicator */
class Loader extends HTMLElement{
  connectedCallback(){
    if(!this.svg){sr(this).innerHTML='';const S=this.S=+(this.getAttribute('size')||48);this.style.cssText+=';display:inline-block;width:'+S+'px;height:'+S+'px;flex:none';
      this.svg=mk('svg',{width:S,height:S,viewBox:'0 0 '+S+' '+S});this.svg.style.display='block';this.p=mk('path',{});this.p.style.fill=this.getAttribute('color')||'currentColor';this.svg.append(this.p);sr(this).append(this.svg);this.t0=performance.now();}
    if(RM()){this.draw(this.t0);return;}
    const f=t=>{this.draw(t);this.raf=requestAnimationFrame(f);};this.raf=requestAnimationFrame(f);}
  disconnectedCallback(){cancelAnimationFrame(this.raf);}
  draw(t){const D=650,el=Math.max(0,(t-this.t0)/D),i=Math.floor(el),k=bo(Math.min(1,(el-i)*1.15)),A=SH[i%SH.length],B=SH[(i+1)%SH.length],S=this.S,c=S/2,rot=(i+k)*Math.PI*.78;let d='';
    for(let j=0;j<=120;j++){const a=j/120*Math.PI*2,ra=(1+A[1]*Math.cos(A[0]*a))/(1+A[1]),rb=(1+B[1]*Math.cos(B[0]*a))/(1+B[1]),r=c*.92*(ra+(rb-ra)*k);d+=(j?'L':'M')+f2(c+r*Math.cos(a+rot))+' '+f2(c+r*Math.sin(a+rot));}
    this.p.setAttribute('d',d+'Z');}
}
customElements.define('m3-loader',Loader);

/* Live area chart: slides on new samples, hover scrubbing */
class Chart extends HTMLElement{
  static get observedAttributes(){return['values']}
  connectedCallback(){
    if(this.svg)return;sr(this).innerHTML='';const H=this.H=+(this.getAttribute('height')||170),col=this.getAttribute('color')||'var(--p)';
    this.style.cssText+=';display:block;position:relative;height:'+H+'px;touch-action:pan-y';
    this.svg=mk('svg',{height:H});this.svg.style.cssText='display:block;width:100%;overflow:hidden;border-radius:12px';
    this.grid=mk('g',{});[.25,.5,.75].forEach(y=>{const l=mk('line',{'stroke-dasharray':'3 6'});l.dataset.y=y;l.style.stroke='var(--olv)';this.grid.append(l);});
    const defs=mk('defs',{}),id='g'+Math.random().toString(36).slice(2),lg=mk('linearGradient',{id,x1:0,y1:0,x2:0,y2:1});
    const s1=mk('stop',{offset:'0'});s1.style.cssText='stop-color:'+col+';stop-opacity:.28';const s2=mk('stop',{offset:'1'});s2.style.cssText='stop-color:'+col+';stop-opacity:0';lg.append(s1,s2);defs.append(lg);
    this.g=mk('g',{});this.area=mk('path',{fill:'url(#'+id+')'});this.ln=mk('path',{fill:'none','stroke-width':3,'stroke-linejoin':'round','stroke-linecap':'round'});this.ln.style.stroke=col;this.g.append(this.area,this.ln);
    const TR=RM()?'none':'opacity .15s var(--std)';
    this.vl=mk('line',{y1:0,y2:H,'stroke-width':1.5});this.vl.style.cssText='stroke:'+col+';opacity:0;transition:'+TR;
    this.dot=mk('circle',{r:6,'stroke-width':3});this.dot.style.cssText='fill:'+col+';stroke:var(--scl);opacity:0;transition:'+TR;
    /* axis labels sit above the plot with a halo so the line never hides them */
    this.lab=mk('g',{});this.yl=[.25,.5,.75].map(()=>{const t=mk('text',{x:4});t.style.cssText='fill:var(--onv);font:500 10px "Roboto Flex",sans-serif;paint-order:stroke;stroke:var(--scl);stroke-width:3px;stroke-linejoin:round';this.lab.append(t);return t;});
    this.svg.append(defs,this.grid,this.g,this.vl,this.dot,this.lab);sr(this).append(this.svg);
    this.empty=document.createElement('div');this.empty.style.cssText='position:absolute;inset:0;display:none;align-items:center;justify-content:center;color:var(--onv);font:500 13px "Roboto Flex",sans-serif';this.empty.textContent=this.getAttribute('empty')||'No samples yet';sr(this).append(this.empty);
    this.setAttribute('role','img');this.setAttribute('tabindex','0');this._lbl0=this.getAttribute('aria-label')||this.getAttribute('label')||'Chart';
    this.tip=document.createElement('div');this.tip.style.cssText='position:absolute;top:0;left:0;pointer-events:none;background:var(--inv);color:var(--oninv);border-radius:12px;padding:6px 10px;font:600 12px/16px "Roboto Flex",sans-serif;white-space:nowrap;opacity:0;transform:translate(-50%,-110%) scale(.9);transition:'+(RM()?'none':'opacity .15s var(--std),transform .22s var(--spring-fast)')+'';sr(this).append(this.tip);
    this.W=this.getBoundingClientRect().width||600;this.vals=this.parse();
    this.ro=new ResizeObserver(e=>{this.W=e[0].contentRect.width;this.draw(this.vals);});this.ro.observe(this);
    this.draw(this.vals);this.intro();
    this.addEventListener('pointermove',e=>{clearTimeout(this._ht);this.hover(e);});
    /* a finger lifted off the chart keeps the readout for a moment */
    this.addEventListener('pointerleave',e=>{if(e.pointerType==='touch'){clearTimeout(this._ht);this._ht=setTimeout(()=>this.unhover(),1500);}else this.unhover();});
    this.addEventListener('keydown',e=>{const n=this.vals.length;if(n<2)return;let i=this.hi==null?n-1:this.hi;
      if(e.key==='ArrowLeft')i--;else if(e.key==='ArrowRight')i++;else if(e.key==='Home')i=0;else if(e.key==='End')i=n-1;else if(e.key==='Escape'){this.unhover();return;}else return;
      e.preventDefault();this.hi=Math.max(0,Math.min(n-1,i));this.place(this.hi);this.show();});
    this.addEventListener('blur',()=>this.unhover());
    this.label();
  }
  label(){const v=this.vals;if(!v||!v.length){this.setAttribute('aria-label',this._lbl0);return;}let dec=parseInt(this.getAttribute('decimals'),10);if(!(dec>=0&&dec<=6))dec=0;const u=this.getAttribute('unit')||'',f=x=>x.toLocaleString(LOC(),{minimumFractionDigits:dec,maximumFractionDigits:dec})+u;
    this.setAttribute('aria-label',this._lbl0+': min '+f(Math.min(...v))+', max '+f(Math.max(...v))+', current '+f(v[v.length-1]));}
  show(){this.vl.style.opacity=.5;this.dot.style.opacity=1;this.tip.style.opacity=1;}
  parse(){return (this.getAttribute('values')||'').split(',').map(Number).filter(v=>!isNaN(v));}
  attributeChangedCallback(){if(!this.svg)return;const nv=this.parse(),ov=this.vals;this.vals=nv;
    const shifted=ov&&ov.length===nv.length&&nv.length>2&&ov.slice(1).every((x,i)=>Math.abs(x-nv[i])<1e-9);
    if(shifted&&!RM()){const step=this.W/(nv.length-1);this.draw(nv,ov[0]);this.g.animate([{transform:'translateX('+step+'px)'},{transform:'translateX(0)'}],{duration:700,easing:'cubic-bezier(.2,0,0,1)'});}
    else this.draw(nv);
    this.label();if(this.hi!=null)this.place(this.hi);}
  y(v){const mn=+this.getAttribute('min'),mx=+this.getAttribute('max'),H=this.H;return Math.max(4,Math.min(H-4,H-(v-mn)/(mx-mn)*H));}
  draw(v,pre){const W=this.W,H=this.H,n=v.length;this.empty.style.display=n<2?'flex':'none';if(n<2)return;this.svg.setAttribute('viewBox','0 0 '+W+' '+H);
    {const mn=+this.getAttribute('min'),mx=+this.getAttribute('max');let dec=parseInt(this.getAttribute('decimals'),10);if(!(dec>=0&&dec<=6))dec=0;const u=this.getAttribute('unit')||'';
     if(isFinite(mn)&&isFinite(mx))this.yl.forEach((t,i)=>{const f=[.25,.5,.75][i];t.setAttribute('y',H*f-4);t.textContent=(mx-(mx-mn)*f).toLocaleString(LOC(),{minimumFractionDigits:dec,maximumFractionDigits:dec})+u;});}
    [...this.grid.children].forEach(l=>{l.setAttribute('x1',0);l.setAttribute('x2',W);l.setAttribute('y1',H*l.dataset.y);l.setAttribute('y2',H*l.dataset.y);});
    const step=W/(n-1),pts=v.map((x,i)=>[i*step,this.y(x)]);if(pre!=null)pts.unshift([-step,this.y(pre)]);
    let d='M'+f2(pts[0][0])+' '+f2(pts[0][1]);for(let i=1;i<pts.length;i++){const p0=pts[i-1],p1=pts[i],mx=(p0[0]+p1[0])/2;d+=' C'+f2(mx)+' '+f2(p0[1])+' '+f2(mx)+' '+f2(p1[1])+' '+f2(p1[0])+' '+f2(p1[1]);}
    this.ln.setAttribute('d',d);this.area.setAttribute('d',d+' L'+f2(W)+' '+H+' L'+f2(pts[0][0])+' '+H+' Z');}
  intro(){if(RM())return;try{const L=this.ln.getTotalLength();this.ln.animate([{strokeDasharray:L+' '+L,strokeDashoffset:L},{strokeDasharray:L+' '+L,strokeDashoffset:0}],{duration:700,easing:'cubic-bezier(.2,0,0,1)'});this.area.animate([{opacity:0},{opacity:1}],{duration:500,delay:150,fill:'backwards'});}catch(_){}}
  hover(e){const r=this.getBoundingClientRect(),n=this.vals.length;if(n<2)return;this.hi=Math.max(0,Math.min(n-1,Math.round((e.clientX-r.left)/r.width*(n-1))));this.place(this.hi);this.show();}
  place(i){const n=this.vals.length,x=i*this.W/(n-1),y=this.y(this.vals[i]);this.vl.setAttribute('x1',x);this.vl.setAttribute('x2',x);this.dot.setAttribute('cx',x);this.dot.setAttribute('cy',y);
    let dec=parseInt(this.getAttribute('decimals'),10);if(!(dec>=0&&dec<=6))dec=0;const u=this.getAttribute('unit')||'',ago=(n-1-i)*(+(this.getAttribute('interval')||2));
    const agoTxt=!ago?'now':ago<120?ago+'s ago':ago<7200?Math.round(ago/60)+' min ago':ago<172800?Math.round(ago/3600)+' h ago':Math.round(ago/86400)+' days ago';
    const clock=new Date(Date.now()-ago*1000).toLocaleTimeString(LOC(),{hour:'2-digit',minute:'2-digit'});
    this.tip.textContent=this.vals[i].toLocaleString(LOC(),{minimumFractionDigits:dec,maximumFractionDigits:dec})+u+'  ·  '+clock+' ('+agoTxt+')';
    this.tip.style.left=Math.max(60,Math.min(this.W-60,x))+'px';this.tip.style.top=y+'px';
    /* near the top edge the readout flips below the point instead of covering the card header */
    this.tip.style.transform=y<34?'translate(-50%,14%) scale(1)':'translate(-50%,-110%) scale(1)';}
  unhover(){this.hi=null;this.vl.style.opacity=0;this.dot.style.opacity=0;this.tip.style.opacity=0;this.tip.style.transform='translate(-50%,-110%) scale(.9)';}
}
customElements.define('m3-chart',Chart);

/* Multi-series area chart: data = {series:[{name,color?,points:[[t,v],...]}], unit, decimals}. Time on x, hover shows every series. */
const PAL=['var(--p)','var(--t)','var(--ok)','var(--warn)','var(--e)','var(--s2)'];
class MultiChart extends HTMLElement{
  connectedCallback(){
    if(this.svg)return;sr(this).innerHTML='';const H=this.H=+(this.getAttribute('height')||220);
    this.style.cssText+=';display:block;position:relative;touch-action:pan-y';
    const wrap=document.createElement('div');wrap.style.cssText='position:relative;height:'+(H+18)+'px';
    this.svg=mk('svg',{height:H+18});this.svg.style.cssText='display:block;width:100%;overflow:visible';
    this.grid=mk('g',{});this.lines=mk('g',{});this.vl=mk('line',{y1:0,y2:H,'stroke-width':1.5});this.vl.style.cssText='stroke:var(--onv);opacity:0;transition:'+(RM()?'none':'opacity .15s var(--std)');
    this.dots=mk('g',{});this.defs=mk('defs',{});this.lab=mk('g',{});this.svg.append(this.defs,this.grid,this.lines,this.lab,this.vl,this.dots);wrap.append(this.svg);
    this.setAttribute('role','img');this._lbl0=this.getAttribute('aria-label')||this.getAttribute('label')||'Chart';
    this.tip=document.createElement('div');this.tip.style.cssText='position:absolute;top:8px;left:0;pointer-events:none;background:var(--inv);color:var(--oninv);border-radius:14px;padding:8px 12px;font:500 12px/18px "Roboto Flex",sans-serif;white-space:nowrap;opacity:0;transform:translateX(-50%) scale(.92);transition:'+(RM()?'none':'opacity .15s var(--std),transform .22s var(--spring-fast)')+';z-index:2';wrap.append(this.tip);
    this.empty=document.createElement('div');this.empty.style.cssText='position:absolute;inset:0;display:none;align-items:center;justify-content:center;color:var(--onv);font:500 14px "Roboto Flex",sans-serif';this.empty.textContent=this.getAttribute('empty')||'No samples yet';wrap.append(this.empty);
    this.legend=document.createElement('div');this.legend.style.cssText='display:flex;flex-wrap:wrap;gap:6px 14px;margin-top:10px;font:500 12px/16px "Roboto Flex",sans-serif;color:var(--onv)';
    sr(this).append(wrap,this.legend);
    this.W=this.getBoundingClientRect().width||600;this.ro=new ResizeObserver(e=>{this.W=e[0].contentRect.width;this.draw(false);});this.ro.observe(this);
    wrap.addEventListener('pointermove',e=>this.hover(e));wrap.addEventListener('pointerleave',()=>this.unhover());
    if(this._data)this.draw(true);
  }
  set data(d){const first=!this._data;this._data=d;if(this.svg)this.draw(first);}
  get data(){return this._data;}
  draw(intro){const d=this._data;if(!d||!this.svg)return;const W=this.W,H=this.H,S=(d.series||[]).filter(s=>s.points&&s.points.length>1);
    this.empty.style.display=S.length?'none':'flex';this.svg.setAttribute('viewBox','0 0 '+W+' '+(H+18));
    let t0=Infinity,t1=-Infinity,mx=d.max!=null?d.max:-Infinity,mn=d.min!=null?d.min:0;
    S.forEach(s=>s.points.forEach(p=>{t0=Math.min(t0,p[0]);t1=Math.max(t1,p[0]);if(d.max==null)mx=Math.max(mx,p[1]);}));
    if(!isFinite(mx)||mx<=mn)mx=mn+1;if(d.max==null)mx=mx*1.12;if(d.max==null&&!d.decimals&&mx<4)mx=4;if(t1<=t0)t1=t0+1;
    this.sx=t=>(t-t0)/(t1-t0)*W;this.sy=v=>Math.max(3,Math.min(H-3,H-(v-mn)/(mx-mn)*H));this.t0=t0;this.t1=t1;
    this.grid.innerHTML='';this.lab.innerHTML='';[0,.25,.5,.75].forEach(f=>{const y=H*f,l=mk('line',{x1:0,x2:W,y1:y,y2:y,'stroke-dasharray':'3 6'});l.style.stroke='var(--ol)';l.style.opacity='.5';this.grid.append(l);
      if(f>0){const tx=mk('text',{x:4,y:y-4});tx.textContent=((mx-mn)*(1-f)+mn).toLocaleString(LOC(),{maximumFractionDigits:d.decimals||0})+(d.unit||'');tx.style.cssText='fill:var(--onv);font:500 10px "Roboto Flex",sans-serif;paint-order:stroke;stroke:var(--scl);stroke-width:3px;stroke-linejoin:round';this.lab.append(tx);}});
    /* time ticks under the plot (start / thirds / end) */
    if(S.length)[0,1/3,2/3,1].forEach((f,k)=>{const tt=mk('text',{x:f*W,y:H+13,'text-anchor':k===0?'start':k===3?'end':'middle'});tt.textContent=new Date(t0+(t1-t0)*f).toLocaleTimeString(LOC(),{hour:'2-digit',minute:'2-digit'});tt.style.cssText='fill:var(--onv);font:500 10px "Roboto Flex",sans-serif';this.lab.append(tt);});
    this.lines.innerHTML='';this.defs.innerHTML='';this.legend.innerHTML='';this.S=S;
    S.forEach((s,i)=>{const col=s.color||PAL[i%PAL.length],pts=s.points.map(p=>[this.sx(p[0]),this.sy(p[1])]);s._col=col;
      let path='M'+f2(pts[0][0])+' '+f2(pts[0][1]);for(let k=1;k<pts.length;k++){const a=pts[k-1],b=pts[k],m=(a[0]+b[0])/2;path+=' C'+f2(m)+' '+f2(a[1])+' '+f2(m)+' '+f2(b[1])+' '+f2(b[0])+' '+f2(b[1]);}
      const id='mg'+i+Math.random().toString(36).slice(2,7),lg=mk('linearGradient',{id,x1:0,y1:0,x2:0,y2:1}),a=mk('stop',{offset:'0'}),b=mk('stop',{offset:'1'});a.style.cssText='stop-color:'+col+';stop-opacity:'+(S.length>1?.12:.26);b.style.cssText='stop-color:'+col+';stop-opacity:0';lg.append(a,b);this.defs.append(lg);
      const area=mk('path',{d:path+' L'+f2(pts[pts.length-1][0])+' '+H+' L'+f2(pts[0][0])+' '+H+' Z',fill:'url(#'+id+')'}),ln=mk('path',{d:path,fill:'none','stroke-width':2.5,'stroke-linejoin':'round','stroke-linecap':'round'});ln.style.stroke=col;
      this.lines.append(area,ln);if(intro&&!RM()){try{const L=ln.getTotalLength();ln.animate([{strokeDasharray:L+' '+L,strokeDashoffset:L},{strokeDasharray:L+' '+L,strokeDashoffset:0}],{duration:1100,delay:i*90,easing:'cubic-bezier(.2,0,0,1)'});area.animate([{opacity:0},{opacity:1}],{duration:800,delay:250+i*90,fill:'backwards'});}catch(_){}}
      const lgd=document.createElement('span');lgd.style.cssText='display:inline-flex;align-items:center;gap:6px';lgd.innerHTML='<span style="width:10px;height:10px;border-radius:5px;background:'+col+'"></span>';lgd.append(document.createTextNode(s.name));this.legend.append(lgd);});
    this.setAttribute('aria-label',this._lbl0+(S.length?': '+S.map(s=>s.name).join(', '):''));
    if(this.hx!=null)this.place(this.hx);}
  hover(e){if(!this.S||!this.S.length)return;const r=this.svg.getBoundingClientRect();this.hx=Math.max(0,Math.min(r.width,e.clientX-r.left));this.place(this.hx);this.vl.style.opacity=.45;this.tip.style.opacity=1;this.tip.style.transform='translateX(-50%) scale(1)';}
  place(x){const d=this._data,t=this.t0+(x/this.W)*(this.t1-this.t0);this.vl.setAttribute('x1',x);this.vl.setAttribute('x2',x);this.dots.innerHTML='';
    const dec=d.decimals||0,rows=this.S.map(s=>{let best=s.points[0];s.points.forEach(p=>{if(Math.abs(p[0]-t)<Math.abs(best[0]-t))best=p;});const c=mk('circle',{cx:this.sx(best[0]),cy:this.sy(best[1]),r:5,'stroke-width':2.5});c.style.cssText='fill:'+s._col+';stroke:var(--scl)';this.dots.append(c);
      return '<div style="display:flex;align-items:center;gap:8px"><span style="width:8px;height:8px;border-radius:4px;background:'+s._col+'"></span><span style="flex:1">'+s.name.replace(/[<>&]/g,'')+'</span><b style="margin-left:12px">'+best[1].toLocaleString(LOC(),{minimumFractionDigits:dec,maximumFractionDigits:dec})+(d.unit||'')+'</b></div>';});
    const when=new Date(t).toLocaleTimeString(LOC(),{hour:'2-digit',minute:'2-digit'});this.tip.innerHTML='<div style="opacity:.7;margin-bottom:2px">'+when+'</div>'+rows.join('');this.tip.style.left=Math.max(90,Math.min(this.W-90,x))+'px';}
  unhover(){this.hx=null;this.vl.style.opacity=0;this.dots.innerHTML='';this.tip.style.opacity=0;this.tip.style.transform='translateX(-50%) scale(.92)';}
}
customElements.define('m3-multichart',MultiChart);
})();
