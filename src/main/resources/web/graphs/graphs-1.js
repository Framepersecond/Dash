(function () {
  'use strict';
  var root = document.querySelector('.gr'), seed = document.getElementById('gr-data');
  if (!root || !seed) return;
  var NS = 'http://www.w3.org/2000/svg', V = null, range = root.getAttribute('data-range'), live = true, cross = null, lastLive = null;
  try { V = JSON.parse(seed.textContent); } catch (_) { V = null; }
  var lang = window.__dashLang, LOC = !lang || lang === 'en' ? 'en-US' : lang === 'zh-tw' ? 'zh-TW' : lang;
  function $(s, r) { return (r || root).querySelector(s); }
  function $$(s, r) { return [].slice.call((r || root).querySelectorAll(s)); }
  function T(s) { return window.__dashT ? window.__dashT(s) : s; }
  function say(s) { var a = arguments; return T(s.replace(/\{(\d)\}/g, function (_, i) { return a[+i + 1]; })); }
  function h(tag, cls, text) { var e = document.createElement(tag); if (cls) e.className = cls; if (text != null) e.textContent = text; return e; }
  function sv(tag, at) { var e = document.createElementNS(NS, tag); for (var k in at) e.setAttribute(k, at[k]); return e; }
  function icon(name) { var i = h('span', 'material-symbols-rounded', name); i.setAttribute('aria-hidden', 'true'); return i; }
  function num(v, d) { return Number(v).toLocaleString(LOC, { minimumFractionDigits: d || 0, maximumFractionDigits: d || 0 }); }
  function f1(n) { return n.toFixed(1); }
  function mem(mb) { return mb >= 1000 ? num(mb / 1024, 1) + ' GB' : num(mb) + ' MB'; }
  function ms(v) { return num(v, v < 10 ? 1 : 0) + ' ms'; }
  function pct(v) { return num(v) + '%'; }
  function clock(t) { return new Date(t).toLocaleTimeString(LOC, { hour: 'numeric', minute: '2-digit' }); }
  function when(t) {
    if (range !== '7d') return clock(t);
    return new Date(t).toLocaleDateString(LOC, { weekday: 'short' }) + ' ' + clock(t);
  }
  function lasting(sec) {
    if (sec < 90) return say('{0} seconds', num(Math.max(1, sec)));
    if (sec < 5400) return say('{0} minutes', num(Math.round(sec / 60)));
    return say('{0} hours', num(sec / 3600, 1));
  }

  /* ---- what the four values and the player count look like ---- */
  var CH = {
    players: { c: 'var(--p)', line: 'players', area: .22, usual: 'players', step: true, fmt: function (v) { return num(v); } },
    tps: { c: 'var(--p)', line: 'tps', band: 'tpsLo', fmt: function (v) { return num(v, 1); } },
    mspt: { c: 'var(--p)', line: 'mspt', band: 'msptHi', usual: 'mspt', fmt: ms },
    ram: { c: 'var(--t)', line: 'ram', area: .14, floor: 'ramGc', fmt: mem },
    cpu: { c: 'var(--t)', line: 'cpu', area: .14, floor: 'cpuOwn', fmt: pct }
  };
  function vals(name) { return (V.cols[name] || []).filter(function (v) { return v != null; }); }
  function top(a) { return a.length ? Math.max.apply(null, a) : 0; }
  function nice(v) { var p = Math.pow(10, Math.floor(Math.log(v) / Math.LN10)), m = v / p; return (m <= 1 ? 1 : m <= 2 ? 2 : m <= 2.5 ? 2.5 : m <= 5 ? 5 : 10) * p; }
  function scale(k) {
    var hi, st;
    if (k === 'tps') { var lo = vals('tpsLo'), min = Math.min(15, Math.floor((lo.length ? Math.min.apply(null, lo) : 20) / 5) * 5); return { min: Math.max(0, min), max: 20.4, ticks: min <= 5 ? [5, 10, 15, 20] : min === 10 ? [15, 20] : [18, 20] }; }
    if (k === 'cpu') return { min: 0, max: 100, ticks: [50] };
    if (k === 'ram') { hi = top(vals('ramMax')) || 1; st = nice(hi / 1024 / 3) * 1024; return { min: 0, max: hi, ticks: series(st, hi * .92) }; }
    if (k === 'mspt') { /* above 100 ms it is simply bad: a single spike must not flatten the normal level (its value stands below the chart) */
      hi = Math.min(100, Math.max(20, top(vals('msptHi')) * 1.12)); if (hi > 38) hi = Math.max(hi, 60); st = hi > 38 && hi <= 110 ? 25 : nice(hi / 3); return { min: 0, max: hi, ticks: series(st, hi * .95) }; }
    hi = Math.max(4, top(vals('players')) * 1.18, top((V.usual && V.usual.players || []).filter(Boolean)) * 1.1); st = Math.max(1, nice(hi / 3)); if (st === 2.5) st = 2;
    return { min: 0, max: hi, ticks: series(st, hi * .95) };
  }
  function series(step, max) { var o = []; for (var v = step; v <= max; v += step) o.push(v); return o; }

  function X(t, W) { return (t - V.from) / (V.count * V.step * 1000) * W; }
  function runs(a) { var out = [], cur = null; for (var i = 0; i < a.length; i++) { if (a[i] == null) { cur = null; continue; } if (!cur) out.push(cur = []); cur.push(i); } return out; }
  function curve(p, move) {
    var d = (move ? 'M' : 'L') + f1(p[0][0]) + ' ' + f1(p[0][1]);
    for (var i = 1; i < p.length; i++) { var m = f1((p[i - 1][0] + p[i][0]) / 2); d += 'C' + m + ' ' + f1(p[i - 1][1]) + ' ' + m + ' ' + f1(p[i][1]) + ' ' + f1(p[i][0]) + ' ' + f1(p[i][1]); }
    return d;
  }
  function stairs(p, move) {
    var d = (move ? 'M' : 'L') + f1(p[0][0]) + ' ' + f1(p[0][1]);
    for (var i = 1; i < p.length; i++) { var m = f1((p[i - 1][0] + p[i][0]) / 2); d += 'H' + m + 'V' + f1(p[i][1]) + 'H' + f1(p[i][0]); }
    return d;
  }

  function draw(k, intro) {
    var card = $('[data-chart="' + k + '"]'), box = $('.gr-plot', card), W = box.clientWidth, H = box.clientHeight, def = CH[k], s = scale(k);
    if (!W) return;
    var y = function (v) { return Math.max(2, Math.min(H - 1.5, H - (v - s.min) / (s.max - s.min) * H)); }, cw = W / V.count;
    var svg = sv('svg', { viewBox: '0 0 ' + W + ' ' + H, 'aria-hidden': 'true' }), g = sv('g', {}), i;
    function pts(run, col) { return run.map(function (n) { return [(n + .5) * cw, y(col[n])]; }); }
    function wide(p) { if (p.length === 1) return [[p[0][0] - cw / 2, p[0][1]], [p[0][0] + cw / 2, p[0][1]]]; p = p.slice(); p[0] = [p[0][0] - cw / 2, p[0][1]]; p[p.length - 1] = [p[p.length - 1][0] + cw / 2, p[p.length - 1][1]]; return p; }
    /* lag and restarts lie behind every chart, so a cause and its effects line up */
    V.lag.forEach(function (e) { var a = Math.max(0, X(e.from, W)), b = Math.min(W, X(e.to, W)), w = Math.max(4, b - a), r = sv('rect', { x: f1(Math.max(0, (a + b) / 2 - w / 2)), y: 0, width: f1(w), height: H }); r.style.cssText = 'fill:var(--warn);opacity:.2'; svg.append(r); });
    var ups = V.events.filter(function (e) { return /^(start|crash|restart|stop)$/.test(e.kind); }), faint = ups.length > 3 ? .3 : .7;
    ups.forEach(function (e) { var x = X(e.t, W), l = sv('line', { x1: x, x2: x, y1: 0, y2: H, 'stroke-width': 1.5 }); l.style.cssText = 'stroke:' + (e.kind === 'crash' ? 'var(--e)' : 'var(--ol)') + ';opacity:' + (e.kind === 'crash' ? .8 : faint); svg.append(l); });
    s.ticks.forEach(function (v) { var l = sv('line', { x1: 0, x2: W, y1: y(v), y2: y(v) }); l.style.cssText = 'stroke:var(--olv);opacity:.6'; svg.append(l); });
    var line = V.cols[def.line], draws = def.step ? stairs : curve;
    if (def.band) runs(line).forEach(function (r) {
      var a = wide(pts(r, line)), b = wide(pts(r, V.cols[def.band])).reverse(), p = sv('path', { d: curve(a, true) + curve(b) + 'Z' }); p.style.cssText = 'fill:' + def.c + ';opacity:.26'; g.append(p);
    });
    if (def.area) runs(line).forEach(function (r) {
      var a = wide(pts(r, line)), p = sv('path', { d: draws(a, true) + 'V' + H + 'H' + f1(a[0][0]) + 'Z' }); p.style.cssText = 'fill:' + def.c + ';opacity:' + def.area; g.append(p);
    });
    if (def.floor) runs(V.cols[def.floor]).forEach(function (r) {
      var a = wide(pts(r, V.cols[def.floor])), p = sv('path', { d: curve(a, true) + 'V' + H + 'H' + f1(a[0][0]) + 'Z' }); p.style.cssText = 'fill:' + def.c + ';opacity:.42'; g.append(p);
    });
    var u = def.usual && V.usual && V.usual[def.usual];
    if (u) runs(u).forEach(function (r) { var p = sv('path', { d: curve(wide(pts(r, u)), true), fill: 'none', 'stroke-width': 1.75, 'stroke-dasharray': '5 5' }); p.style.cssText = 'stroke:var(--onv);opacity:.85'; g.append(p); });
    runs(line).forEach(function (r) {
      var p = sv('path', { d: draws(wide(pts(r, line)), true), fill: 'none', 'stroke-width': 2.25, 'stroke-linejoin': 'round', 'stroke-linecap': 'round' }); p.style.stroke = def.c; g.append(p);
    });
    svg.append(g);
    if (k === 'mspt' && s.max >= 50) { var l5 = sv('line', { x1: 0, x2: W, y1: y(50), y2: y(50), 'stroke-width': 1.5 }); l5.style.cssText = 'stroke:var(--e)'; svg.append(l5); }
    s.ticks.forEach(function (v) { var t = sv('text', { x: 4, y: y(v) < 16 ? y(v) + 13 : y(v) - 4 }); t.textContent = k === 'ram' ? mem(v) : k === 'cpu' ? pct(v) : k === 'mspt' ? num(v) + ' ms' : num(v); svg.append(t); });
    var old = $('svg', box); if (old) old.replaceWith(svg); else box.prepend(svg);
    if (intro && !m3.reduced() && g.animate) g.animate([{ clipPath: 'inset(0 100% 0 0)' }, { clipPath: 'inset(0 0 0 0)' }], { duration: 650, easing: 'cubic-bezier(.2,0,0,1)' });
    box._y = y;
    var none = $('.gr-none', box), some = vals(def.line).length > 0;
    if (some && none) none.remove(); else if (!some && !none) box.append(h('div', 'gr-none', T('Player numbers are recorded from now on.')));
    axis($('.gr-axis', card), W);
  }

  function axis(el, W) {
    var total = V.count * V.step * 1000, room = Math.max(2, Math.floor(W / 74)), out = [], days = total > 2 * 864e5, end = V.from + total;
    if (days) {
      var d = new Date(V.from); d.setHours(24, 0, 0, 0);
      for (; d.getTime() < end; d.setDate(d.getDate() + 1)) out.push([d.getTime(), d.toLocaleDateString(LOC, { weekday: 'short', day: 'numeric' })]);
      var every = Math.ceil(out.length / room); out = out.filter(function (_, i) { return i % every === 0; });
    } else {
      var steps = [1, 2, 5, 10, 15, 30, 60, 120, 180, 240, 360, 720], st = steps[steps.length - 1];
      for (var i = 0; i < steps.length; i++) if (total / 6e4 / steps[i] <= room) { st = steps[i]; break; }
      var z = new Date(V.from); z.setHours(0, 0, 0, 0);
      for (var t = z.getTime(); t < end; t += st * 6e4) if (t >= V.from) out.push([t, clock(t)]);
    }
    el.textContent = '';
    var last = -99;
    out.forEach(function (o) { var x = X(o[0], W); if (x - last < 60) return; last = x < 26 ? x + 26 : x; var s = h('span', x < 26 ? 's' : x > W - 26 ? 'e' : '', o[1]); s.style.left = f1(x < 26 ? Math.max(0, x) : Math.min(W, x)) + 'px'; el.append(s); });
  }
