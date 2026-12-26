
  /* ---- one crosshair for all charts ---- */
  function at(t) { return Math.max(0, Math.min(V.count - 1, Math.floor((t - V.from) / (V.step * 1000)))); }
  function rows(i, me) {
    var c = V.cols, o = [], add = function (label, v, cls) { o.push([label, v, cls]); };
    if (c.tps[i] == null) return null;
    if (c.players[i] != null) add('Players', num(c.players[i]), me === 'players' ? 'me' : '');
    if (me === 'players' && V.usual && V.usual.players && V.usual.players[i] != null) add('Usual', num(V.usual.players[i], 1), 'sub');
    add('TPS', num(c.tps[i], 1), me === 'tps' ? 'me' : '');
    if (me === 'tps' || c.tpsLo[i] < 18) add('Lowest', num(c.tpsLo[i], 1), 'sub');
    add('MSPT', ms(c.mspt[i]), me === 'mspt' ? 'me' : '');
    if (me === 'mspt') { add('Slowest', ms(c.msptHi[i]), 'sub'); if (V.usual && V.usual.mspt && V.usual.mspt[i] != null) add('Usual', ms(V.usual.mspt[i]), 'sub'); }
    add('RAM', mem(c.ram[i]), me === 'ram' ? 'me' : '');
    if (me === 'ram' && c.ramGc[i] != null) add('After cleanup', mem(c.ramGc[i]), 'sub');
    add('CPU', pct(c.cpu[i]), me === 'cpu' ? 'me' : '');
    if (me === 'cpu') { if (c.cpuOwn[i] != null) add('This server', pct(c.cpuOwn[i]), 'sub'); add('Highest', pct(c.cpuHi[i]), 'sub'); }
    if (c.chunks[i] != null) add('Loaded chunks', num(c.chunks[i]), '');
    return o;
  }
  function span(i) { var a = V.from + i * V.step * 1000; return V.step < 300 ? when(a) : when(a) + ' – ' + clock(a + V.step * 1000); }
  function clear() { cross = null; $$('.gr-x,.gr-dot,.gr-val,.gr-tip').forEach(function (e) { e.remove(); }); }
  function setCross(t, me, list) {
    cross = { t: t, me: me, list: list };
    var i = at(t), r = rows(i, me), spoken = '';
    $$('.gr-x,.gr-dot,.gr-val,.gr-tip').forEach(function (e) { e.remove(); });
    Object.keys(CH).forEach(function (k) {
      var box = $('[data-chart="' + k + '"] .gr-plot'), W = box.clientWidth, x = (i + .5) * W / V.count, v = V.cols[CH[k].line][i], ln = h('div', 'gr-x');
      ln.style.left = f1(x) + 'px'; box.append(ln);
      if (v != null && box._y) {
        var y = f1(box._y(v)) + 'px', d = h('div', 'gr-dot'); d.style.left = f1(x) + 'px'; d.style.top = y; d.style.background = CH[k].c; box.append(d);
        if (k !== me) { var b = h('div', 'gr-val' + (x > W - 90 ? ' l' : ''), CH[k].fmt(v)); b.style.left = f1(x) + 'px'; b.style.top = Math.max(12, Math.min(box.clientHeight - 12, box._y(v))) + 'px'; box.append(b); }
      }
      if (k !== me) return;
      var tip = h('div', 'gr-tip'), dl = h('dl'), a = V.from + i * V.step * 1000, z = a + V.step * 1000;
      tip.append(h('h4', '', span(i)));
      if (r) { r.forEach(function (q) { dl.append(h('dt', q[2], T(q[0])), h('dd', q[2], q[1])); }); tip.append(dl); spoken = span(i) + '. ' + r.map(function (q) { return T(q[0]) + ' ' + q[1]; }).join(', '); }
      else { tip.append(h('div', '', T('No data: the server was off or not recording.'))); spoken = span(i) + '. ' + T('No data: the server was off or not recording.'); }
      var evs = (list || V.events.filter(function (e) { return e.t >= a && e.t < z; })).slice(0, 5), ul = h('ul');
      V.lag.forEach(function (e) { if (e.to > a && e.from < z) { var li = h('li'); li.append(icon('speed'), h('span', '', say('Lag for {0}.', lasting(e.sec)))); ul.append(li); spoken += '. ' + li.lastChild.textContent; } });
      evs.forEach(function (e) { var li = h('li'); li.append(icon(EV[e.kind][0]), h('span', '', (list && list.length > 1 ? when(e.t) + ' ' : '') + evText(e))); ul.append(li); spoken += '. ' + li.lastChild.textContent; });
      if (ul.children.length) tip.append(ul);
      box.append(tip);
      var w = tip.offsetWidth, left = x + 16 + w <= W ? x + 16 : x - 16 - w; tip.style.left = Math.max(-6, Math.min(Math.max(0, W - w + 6), left)) + 'px';
    });
    clearTimeout(setCross.s); setCross.s = setTimeout(function () { $('#gr-spoken').textContent = spoken; }, 250);
  }
  function wire(box) {
    var k = box.closest('[data-chart]').getAttribute('data-chart'), timer = 0;
    function move(e) { clearTimeout(timer); if (!V) return; var r = box.getBoundingClientRect(); setCross(V.from + Math.max(0, Math.min(.9999, (e.clientX - r.left) / r.width)) * V.count * V.step * 1000, k); }
    box.addEventListener('pointermove', move); box.addEventListener('pointerdown', move);
    /* a finger lifted off the chart keeps the readout for a moment */
    box.addEventListener('pointerleave', function (e) { clearTimeout(timer); if (e.pointerType === 'touch') timer = setTimeout(clear, 2500); else clear(); });
    box.addEventListener('keydown', function (e) {
      if (!V || e.ctrlKey || e.metaKey || e.altKey) return;
      var i = cross ? at(cross.t) : V.count - 1, by = { ArrowLeft: -1, ArrowRight: 1, PageUp: -Math.round(V.count / 12), PageDown: Math.round(V.count / 12) }[e.key];
      if (e.key === 'Escape') { clear(); return; }
      if (e.key === 'Home') i = 0; else if (e.key === 'End') i = V.count - 1; else if (by) i = cross ? i + by : i; else return;
      e.preventDefault(); i = Math.max(0, Math.min(V.count - 1, i)); setCross(V.from + (i + .5) * V.step * 1000, k);
    });
    box.addEventListener('blur', clear);
  }

  /* ---- drawing, loading, live ---- */
  function paint(intro) {
    var seen = !!V && V.samples > 1;
    $('#gr-empty').style.display = seen ? 'none' : 'flex'; $('#gr-body').hidden = !seen;
    if (!seen) return;
    Object.keys(CH).forEach(function (k) { draw(k, intro); });
    lane(); story(); readings(); foot(); log();
    $$('[data-chart]').forEach(function (c) { $('.gr-plot', c).setAttribute('aria-label', $('.gr-t,.gr-title', c).textContent + '. ' + $('[data-say]', c).textContent.trim()); });
    if (cross) setCross(cross.t, cross.me, cross.list);
  }
  var turn = 0;
  function load(quiet) {
    var g = $('#gr-body'), my = ++turn, want = range; if (!quiet) { g.style.transition = 'opacity .15s var(--std)'; g.style.opacity = '.5'; }
    return fetch('/api/stats/history?view=1&range=' + want, { credentials: 'same-origin', cache: 'no-store' }).then(function (r) { return r.ok ? r.json() : null; }).then(function (j) {
      if (my !== turn || !j || !j.cols) return;
      V = j; if (!quiet) cross = null; paint(!quiet);
    }).catch(function () { }).then(function () { if (my === turn) g.style.opacity = ''; });
  }
  function liveTick(s) {
    if (!live) return;
    lastLive = s;
    var now = { tps: Math.min(20, s.tps), ram: Math.round(s.ramUsed), cpu: Math.round(s.cpu), mspt: s.mspt, players: s.players };
    Object.keys(now).forEach(function (k) { var n = $('[data-chart="' + k + '"] [data-num]'); if (n && now[k] != null && !isNaN(now[k])) n.setAttribute('value', now[k]); });
  }
  var rb = $$('#gr-ranges [data-range]');
  function seg(i, on) { return on ? '20px' : i === 0 ? '20px 6px 6px 20px' : i === rb.length - 1 ? '6px 20px 20px 6px' : '6px'; }
  rb.forEach(function (b) {
    b.addEventListener('click', function () {
      range = b.getAttribute('data-range');
      rb.forEach(function (x) { var on = x === b; x.style.borderRadius = seg(+x.getAttribute('data-i'), on); x.style.background = on ? 'var(--p)' : 'var(--sch)'; x.style.color = on ? 'var(--op)' : 'var(--onv)'; x.setAttribute('aria-pressed', String(on)); });
      load();
    });
  });
  var lb = $('#gr-live');
  lb.addEventListener('click', function () {
    live = !live; lb.style.background = live ? 'var(--okc)' : 'var(--sch)'; lb.style.color = live ? 'var(--onokc)' : 'var(--onv)'; lb.setAttribute('aria-pressed', String(live));
    lb.firstChild.textContent = live ? 'sensors' : 'sensors_off'; lb.lastChild.textContent = live ? 'Live' : 'Paused'; if (live) load(true);
  });
  function download(name, type, text) { var a = document.createElement('a'); a.href = URL.createObjectURL(new Blob([text], { type: type })); a.download = name; document.body.appendChild(a); a.click(); setTimeout(function () { URL.revokeObjectURL(a.href); a.remove(); }, 800); }
  function raw(fn) {
    fetch('/api/stats/history?range=' + range, { credentials: 'same-origin', cache: 'no-store' }).then(function (r) { if (!r.ok) throw 0; return r.json(); }).then(function (j) { fn(j); m3.toast('Export started'); }).catch(function () { m3.toast('Export failed'); });
  }
  $('#gr-json').addEventListener('click', function () { raw(function (j) { download('dash-graphs-' + range + '.json', 'application/json', JSON.stringify(j, null, 2)); }); });
  $('#gr-csv').addEventListener('click', function () {
    raw(function (j) {
      var keys = ['tps', 'mspt', 'ram', 'ramMax', 'cpuUsage', 'ow', 'nether', 'end', 'players', 'ramAfterGc', 'msptP95', 'cpuOwn', 'lagSec'];
      download('dash-graphs-' + range + '.csv', 'text/csv', 'time,tps,mspt,ram_mb,ram_max_mb,cpu_percent,overworld_chunks,nether_chunks,end_chunks,players,ram_after_gc_mb,mspt_p95,cpu_server_percent,lag_seconds\n'
        + j.map(function (p) { return [new Date(p.t).toISOString()].concat(keys.map(function (k) { return p[k] == null ? '' : p[k]; })).join(','); }).join('\n'));
    });
  });
  $$('.gr-plot').forEach(wire);
  var wide = 0, ro = window.ResizeObserver ? new ResizeObserver(function () { if ($('#gr-body').clientWidth === wide) return; wide = $('#gr-body').clientWidth; cancelAnimationFrame(ro.f); ro.f = requestAnimationFrame(function () { if (V && !$('#gr-body').hidden) { Object.keys(CH).forEach(function (k) { draw(k); }); lane(); if (cross) setCross(cross.t, cross.me, cross.list); } }); }) : null;
  paint(true);
  if (ro) { ro.observe($('#gr-body')); m3.onLeave(function () { ro.disconnect(); }); }
  m3.onStats(liveTick);
  var beat = 0;
  m3.every(function () { if (live && !document.hidden && (++beat % 6 === 0 || range === '1h' || !V || V.samples < 2)) load(true); }, 10000);
})();
