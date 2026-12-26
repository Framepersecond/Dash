/* The map of the Entities page (Dash family): loaded ground, chunk grid, clustered entities, players, the removal circle and the
   places of the cleanup suggestions on one 2D canvas. Drawn only when something changed. */
(function () {
  'use strict';
  var E = window.DashEnt = window.DashEnt || {};
  var TILE = 128; /* blocks per ground tile, one pixel per block */
  var MIN = .12, MAX = 24;

  /* c: {h, mi, t, tf, nf, getJSON, reduce, onOpen(point), onArea(area), onWorld(name), query()} */
  E.createMap = function (c) {
    var h = c.h, t = c.t, tf = c.tf, nf = c.nf;
    var M = { world: '', data: null, cx: 0, cz: 0, s: 2, tiles: {}, area: null, spots: [], hot: -1, sel: null, grid: true, seq: 0, w: 0, hgt: 0, dead: false };
    var cv = h('canvas', { cls: 'ent-mcv', tabindex: '0', role: 'img', 'aria-label': t('Map of the loaded entities. Arrow keys move it, plus and minus zoom.') });
    var ctx = cv.getContext('2d');
    var tip = h('div', { cls: 'ent-mtip', hidden: true, 'aria-hidden': 'true' });
    var note = h('div', { cls: 'ent-mnote', hidden: true, role: 'status' });
    var pos = h('span', { cls: 'xy', 'data-i18n-skip': '' }), bar = h('i'), barTx = h('span', { 'data-i18n-skip': '' });
    var foot = h('div', { cls: 'ent-mfoot', 'aria-hidden': 'true' }, [pos, h('span', { cls: 'sc' }, [bar, barTx])]);
    var worldBox = h('div', { cls: 'ent-mworld' });
    function btn(icon, label, fn, extra) { return h('button', { type: 'button', cls: 'ent-mbtn', 'aria-label': label, title: label, 'aria-pressed': extra, on: { click: fn } }, c.mi(icon)); }
    var gridBtn = btn('grid_4x4', t('Chunk grid'), function () { M.grid = !M.grid; gridBtn.setAttribute('aria-pressed', String(M.grid)); draw(); }, 'true');
    var tools = h('div', { cls: 'ent-mctl' }, [
      h('div', { cls: 'g' }, [btn('add', t('Zoom in'), function () { zoomBy(1.7); }), btn('remove', t('Zoom out'), function () { zoomBy(1 / 1.7); })]),
      h('div', { cls: 'g' }, [btn('fit_screen', t('Show everything'), function () { fit(true); }), gridBtn])]);
    var el = h('div', { cls: 'ent-map', 'data-load': '1' }, [cv, h('div', { cls: 'ent-sk ent-msk', 'aria-hidden': 'true' }), worldBox, tools, foot, note, tip]);

    /* ------------------------------------------------------------ colours from the page's tokens */
    var col = {}, probe = h('span', { style: 'display:none' });
    el.appendChild(probe);
    function css(v) { probe.style.color = ''; probe.style.color = v; return getComputedStyle(probe).color; }
    function colours() {
      col = { bg: css('var(--scn)'), on: css('var(--on)'), p: css('var(--p)'), op: css('var(--op)'), pc: css('var(--pc)'), opc: css('var(--opc)'), e: css('var(--e)'), sch: css('var(--schh)'), onv: css('var(--onv)'), t: css('var(--t)'), tc: css('var(--tc)'), otc: css('var(--otc)'), k: {}, kb: {} };
      c.cats.forEach(function (k) { var n = h('span', { 'data-c': k }); el.appendChild(n); n.style.color = 'var(--k)'; col.k[k] = getComputedStyle(n).color; n.style.color = 'color-mix(in srgb,var(--kb) 70%,var(--k))'; col.kb[k] = getComputedStyle(n).color; n.remove(); });
    }
    function alpha(rgb, a) { var m = /(\d+(?:\.\d+)?)[ ,]+(\d+(?:\.\d+)?)[ ,]+(\d+(?:\.\d+)?)/.exec(rgb); return rgb.indexOf('rgb') === 0 && m ? 'rgba(' + m[1] + ',' + m[2] + ',' + m[3] + ',' + a + ')' : rgb; }

    /* ------------------------------------------------------------ view */
    function sx(x) { return (x - M.cx) * M.s + M.w / 2; }
    function sy(z) { return (z - M.cz) * M.s + M.hgt / 2; }
    function wx(px) { return (px - M.w / 2) / M.s + M.cx; }
    function wz(py) { return (py - M.hgt / 2) / M.s + M.cz; }
    var anim = 0;
    function glide(cx, cz, s, now) {
      cancelAnimationFrame(anim);
      s = Math.max(MIN, Math.min(MAX, s));
      if (now || c.reduce || !M.w) { M.cx = cx; M.cz = cz; M.s = s; draw(); return; }
      var a = [M.cx, M.cz, Math.log(M.s)], b = [cx, cz, Math.log(s)], t0 = performance.now();
      (function step(n) {
        var k = Math.min(1, ((n || t0) - t0) / 380), e = 1 - Math.pow(1 - k, 3);
        M.cx = a[0] + (b[0] - a[0]) * e; M.cz = a[1] + (b[1] - a[1]) * e; M.s = Math.exp(a[2] + (b[2] - a[2]) * e);
        draw();
        if (k < 1 && !M.dead) anim = requestAnimationFrame(step);
      })();
    }
    function zoomBy(f, px, py) {
      if (px == null) { glide(M.cx, M.cz, M.s * f); return; }
      cancelAnimationFrame(anim);
      var x = wx(px), z = wz(py);
      M.s = Math.max(MIN, Math.min(MAX, M.s * f)); M.cx = x - (px - M.w / 2) / M.s; M.cz = z - (py - M.hgt / 2) / M.s; draw();
    }
    function frame(x0, z0, x1, z1, pad, now) {
      var s = Math.min((M.w - pad * 2) / Math.max(8, x1 - x0), (M.hgt - pad * 2) / Math.max(8, z1 - z0));
      glide((x0 + x1) / 2, (z0 + z1) / 2, Math.min(12, Math.max(MIN, s)), now);
    }
    /* Everything means the entities; without any, the loaded ground. One mob far away must not shrink the rest to a dot, so the outermost 1% is ignored. */
    function fit(glideTo) {
      var d = M.data; if (!d) return;
      var xs = d.points.map(function (p) { return p[1]; }).concat(d.players.map(function (p) { return p.x; })), zs = d.points.map(function (p) { return p[2]; }).concat(d.players.map(function (p) { return p.z; }));
      if (!xs.length) d.tiles.forEach(function (q) { xs.push(q[0] * TILE, q[0] * TILE + TILE); zs.push(q[1] * TILE, q[1] * TILE + TILE); });
      if (!xs.length) { glide(0, 0, 2, !glideTo); return; }
      var num = function (a, b) { return a - b; }, cut = xs.length > 200 ? Math.floor(xs.length * .01) : 0; xs.sort(num); zs.sort(num);
      frame(xs[cut], zs[cut], xs[xs.length - 1 - cut], zs[zs.length - 1 - cut], 46, !glideTo);
    }

    /* ------------------------------------------------------------ data */
    function load(world, silent) {
      var seq = ++M.seq, fresh = world !== M.world;
      M.world = world;
      if (fresh) { M.data = null; M.tiles = {}; M.sel = null; M.wish = M.wish && M.wish.world === world ? M.wish : null; el.setAttribute('data-load', '1'); }
      if (!world) { el.removeAttribute('data-load'); say(t('Nothing is loaded right now')); return Promise.resolve(); }
      return c.getJSON('map?' + c.query(world), 'map').then(function (j) {
        if (seq !== M.seq || M.dead) return;
        el.removeAttribute('data-load');
        if (!j.ok) { if (!M.data || !silent) say(t(j.message || 'The server did not answer.')); return; }
        M.data = j; M.at = Date.now(); M.have = {};
        j.tiles.forEach(function (q) { M.have[q[0] + ',' + q[1]] = 1; });
        say(!j.tiles.length ? t('No part of this world is loaded.') : !j.points.length && !j.players.length ? t('No entity matches the filter here.') : '');
        if (fresh) { size(); fit(false); }
        if (M.wish) { var w = M.wish; M.wish = null; show(w); }
        draw();
      }).catch(function (err) { if (err && err.name === 'AbortError') return; el.removeAttribute('data-load'); if (!M.data) say(t('The server did not answer.')); });
    }
    function say(s) { note.textContent = s; note.hidden = !s; }
    var want = [], asking = false, askT = 0;
    function need(key) { var x = M.tiles[key]; if (!x || (x.at && Date.now() - x.at > 90000 && !x.ask)) { M.tiles[key] = { img: x ? x.img : null, ask: 1 }; want.push(key); clearTimeout(askT); askT = setTimeout(ask, 60); } }
    function ask() {
      if (asking || !want.length || M.dead) return;
      var w = M.world, list = want.splice(0, 12); asking = true;
      c.getJSON('tiles?' + new URLSearchParams({ world: w, t: list.join(';') }).toString()).then(function (j) {
        asking = false;
        if (w !== M.world || M.dead) return;
        list.forEach(function (k) {
          var b = j.ok && j.tiles && j.tiles[k], o = M.tiles[k] || (M.tiles[k] = {});
          o.ask = 0; o.at = Date.now();
          if (b) { var im = new Image(); im.onload = function () { o.img = im; o.t0 = o.t0 || performance.now(); draw(); }; im.src = 'data:image/png;base64,' + b; }
          else if (!j.ok || j.busy) { o.at = Date.now() - 86000; }
        });
        if (want.length) ask(); else if (!j.ok || j.busy) setTimeout(draw, 4500);
      }).catch(function () { asking = false; list.forEach(function (k) { delete M.tiles[k]; }); });
    }

    /* ------------------------------------------------------------ drawing */
    var raf = 0, hits = [];
    function draw() { if (!raf && !M.dead) raf = requestAnimationFrame(paint); }
    function size() {
      var dpr = Math.min(2, window.devicePixelRatio || 1), w = el.clientWidth, hh = el.clientHeight;
      if (!w || !hh) return;
      if (w !== M.w || hh !== M.hgt || cv.width !== Math.round(w * dpr)) { M.w = w; M.hgt = hh; cv.width = Math.round(w * dpr); cv.height = Math.round(hh * dpr); }
      M.dpr = dpr;
    }
    function label(tx, x, y, bg, fg, font) {
      ctx.font = font || '600 11px system-ui,sans-serif';
      var w = ctx.measureText(tx).width + 12;
      ctx.fillStyle = bg; round(x - w / 2, y - 9, w, 18, 9); ctx.fill();
      ctx.fillStyle = fg; ctx.textAlign = 'center'; ctx.textBaseline = 'middle'; ctx.fillText(tx, x, y + .5);
    }
    function round(x, y, w, hh, r) { ctx.beginPath(); if (ctx.roundRect) ctx.roundRect(x, y, w, hh, r); else ctx.rect(x, y, w, hh); }
    function paint(now) {
      raf = 0; size();
      if (!M.w || !col.k) return;
      ctx.setTransform(M.dpr, 0, 0, M.dpr, 0, 0);
      ctx.fillStyle = col.bg; ctx.fillRect(0, 0, M.w, M.hgt);
      var d = M.data; hits = [];
      if (!d) return;
      ground(now); if (M.grid) grid();
      M.spots.forEach(function (s, i) { if (s.world === M.world) spot(s, i === M.hot); });
      if (M.area && M.area.world === M.world) circle(M.area);
      dots(d); people(d);
      if (M.area && M.area.world === M.world) label(tf('{0} blocks', nf(M.area.radius)), sx(M.area.x), Math.max(16, sy(M.area.z) - M.area.radius * M.s - 14), col.e, col.bg);
      if (M.sel && M.sel.world === M.world) {
        var x = sx(M.sel.x), y = sy(M.sel.z), k = c.reduce ? .4 : (now % 1500) / 1500;
        ctx.lineWidth = 3; ctx.strokeStyle = col.p; ctx.beginPath(); ctx.arc(x, y, 19, 0, 7); ctx.stroke();
        ctx.lineWidth = 2; ctx.globalAlpha = 1 - k; ctx.beginPath(); ctx.arc(x, y, 19 + k * 16, 0, 7); ctx.stroke(); ctx.globalAlpha = 1;
        if (!c.reduce && cv.isConnected && !document.hidden) draw();
      }
      scaleBar();
    }
    function ground(now) {
      var a = Math.floor(wx(0) / TILE), b = Math.floor(wx(M.w) / TILE), e = Math.floor(wz(0) / TILE), f = Math.floor(wz(M.hgt) / TILE), again = false;
      if ((b - a + 1) * (f - e + 1) > 1500) return;
      for (var z = e; z <= f; z++) for (var x = a; x <= b; x++) {
        var k = x + ',' + z; if (!M.have[k]) continue;
        need(k);
        var o = M.tiles[k]; if (!o || !o.img) continue;
        var fade = c.reduce ? 1 : Math.min(1, (now - o.t0) / 260); if (fade < 1) again = true;
        ctx.globalAlpha = Math.max(0, fade); ctx.imageSmoothingEnabled = M.s < 1;
        var x0 = Math.round(sx(x * TILE)), y0 = Math.round(sy(z * TILE));
        ctx.drawImage(o.img, x0, y0, Math.round(sx((x + 1) * TILE)) - x0, Math.round(sy((z + 1) * TILE)) - y0);
      }
      ctx.globalAlpha = 1;
      ctx.fillStyle = alpha(col.bg, .22); ctx.fillRect(0, 0, M.w, M.hgt); /* a veil, so the symbols stand out */
      if (again) draw();
    }
    function grid() {
      var st = 16; while (st * M.s < 26) st *= 4;
      ctx.lineWidth = 1; ctx.strokeStyle = alpha(col.on, .13); ctx.beginPath();
      for (var x = Math.ceil(wx(0) / st) * st; x <= wx(M.w); x += st) { var p = Math.round(sx(x)) + .5; ctx.moveTo(p, 0); ctx.lineTo(p, M.hgt); }
      for (var z = Math.ceil(wz(0) / st) * st; z <= wz(M.hgt); z += st) { var q = Math.round(sy(z)) + .5; ctx.moveTo(0, q); ctx.lineTo(M.w, q); }
      ctx.stroke();
    }
    function circle(a) {
      var x = sx(a.x), y = sy(a.z), r = a.radius * M.s;
      ctx.fillStyle = alpha(col.e, .16); ctx.strokeStyle = col.e; ctx.lineWidth = 2.5;
      ctx.beginPath(); ctx.arc(x, y, r, 0, 7); ctx.fill(); ctx.stroke();
      ctx.fillStyle = col.e; ctx.beginPath(); ctx.arc(x, y, 4, 0, 7); ctx.fill();
      ctx.lineWidth = 3; ctx.strokeStyle = col.bg; ctx.beginPath(); ctx.arc(x + r, y, 9, 0, 7); ctx.fill(); ctx.stroke();
    }
    function spot(s, hot) {
      var x = sx(s.x), y = sy(s.z), r = Math.max(16, (s.radius + 1.5) * M.s);
      ctx.fillStyle = alpha(col.t, hot ? .3 : .16); ctx.strokeStyle = col.t; ctx.lineWidth = hot ? 3 : 2; ctx.setLineDash([7, 5]);
      ctx.beginPath(); ctx.arc(x, y, r, 0, 7); ctx.fill(); ctx.stroke(); ctx.setLineDash([]);
      if (hot && M.s > 1.5) { ctx.fillStyle = col.t; s.points.forEach(function (p) { ctx.beginPath(); ctx.arc(sx(p[0]), sy(p[1]), 3, 0, 7); ctx.fill(); }); }
    }
    /* Entities share a symbol when they would cover each other. The cells are fixed to the world, so nothing jumps while the map is moved. */
    function dots(d) {
      var cell = 34 / M.s, cells = new Map(), pts = d.points, x0 = wx(-20), x1 = wx(M.w + 20), z0 = wz(-20), z1 = wz(M.hgt + 20);
      for (var i = 0; i < pts.length; i++) {
        var p = pts[i]; if (p[1] < x0 || p[1] > x1 || p[2] < z0 || p[2] > z1) continue;
        var k = Math.floor(p[1] / cell) * 1000003 + Math.floor(p[2] / cell), g = cells.get(k);
        if (!g) { g = { n: 0, x: 0, z: 0, cats: {}, types: {}, i: i, x0: 1e9, x1: -1e9, z0: 1e9, z1: -1e9 }; cells.set(k, g); }
        g.n++; g.x += p[1]; g.z += p[2]; g.x0 = Math.min(g.x0, p[1]); g.x1 = Math.max(g.x1, p[1]); g.z0 = Math.min(g.z0, p[2]); g.z1 = Math.max(g.z1, p[2]);
        var ty = d.types[p[0]]; g.cats[ty[2]] = (g.cats[ty[2]] || 0) + 1; g.types[p[0]] = (g.types[p[0]] || 0) + 1;
      }
      /* neighbours whose symbols would still overlap join the bigger one */
      var all = [], done = [];
      cells.forEach(function (g) { all.push(g); });
      all.sort(function (a, b) { return b.n - a.n || a.i - b.i; });
      all.forEach(function (g) {
        for (var i = 0; i < done.length && done.length < 900; i++) {
          var o = done[i];
          if (Math.hypot(o.x / o.n - g.x / g.n, o.z / o.n - g.z / g.n) * M.s < 31) {
            Object.keys(g.cats).forEach(function (k) { o.cats[k] = (o.cats[k] || 0) + g.cats[k]; }); Object.keys(g.types).forEach(function (k) { o.types[k] = (o.types[k] || 0) + g.types[k]; });
            o.n += g.n; o.x += g.x; o.z += g.z; o.x0 = Math.min(o.x0, g.x0); o.x1 = Math.max(o.x1, g.x1); o.z0 = Math.min(o.z0, g.z0); o.z1 = Math.max(o.z1, g.z1); return;
          }
        }
        done.push(g);
      });
      done.forEach(function (g) {
        var x = sx(g.x / g.n), y = sy(g.z / g.n), top = Object.keys(g.types).sort(function (a, b) { return g.types[b] - g.types[a]; }), ty = d.types[top[0]], r = g.n === 1 ? 12 : Math.min(21, 12.5 + Math.log(g.n) * 1.7);
        ctx.fillStyle = alpha('rgb(0,0,0)', .28); ctx.beginPath(); ctx.arc(x, y + 1.5, r + 1.5, 0, 7); ctx.fill();
        ctx.fillStyle = col.kb[ty[2]] || col.bg; ctx.beginPath(); ctx.arc(x, y, r + 1, 0, 7); ctx.fill();
        var from = -Math.PI / 2, keys = Object.keys(g.cats); ctx.lineWidth = g.n === 1 ? 2.5 : 3.5;
        keys.forEach(function (k) { var to = from + g.cats[k] / g.n * Math.PI * 2; ctx.strokeStyle = col.k[k] || col.onv; ctx.beginPath(); ctx.arc(x, y, r - .6, from, to); ctx.stroke(); from = to; });
        var im = E.sprite ? E.sprite({ type: ty[0], category: ty[2] }, 48, draw) : null, q = (r - 3) * 1.75;
        if (im) { ctx.imageSmoothingEnabled = true; ctx.imageSmoothingQuality = 'high'; ctx.drawImage(im, x - q / 2, y - q / 2, q, q); }
        else { ctx.fillStyle = col.k[ty[2]] || col.onv; ctx.beginPath(); ctx.arc(x, y, r * .45, 0, 7); ctx.fill(); }
        if (g.n > 1) label(g.n > 9999 ? Math.round(g.n / 1000) + 'k' : nf(g.n), x + r * .72, y + r * .78, col.k[keys.sort(function (a, b) { return g.cats[b] - g.cats[a]; })[0]] || col.onv, col.bg, '700 10.5px system-ui,sans-serif');
        hits.push({ x: x, y: y, r: r + 4, g: g, top: top });
      });
    }
    function people(d) {
      d.players.forEach(function (p) {
        var x = sx(p.x), y = sy(p.z);
        if (x < -40 || y < -40 || x > M.w + 40 || y > M.hgt + 40) return;
        ctx.fillStyle = col.p; ctx.strokeStyle = col.bg; ctx.lineWidth = 2.5; ctx.beginPath(); ctx.arc(x, y, 13, 0, 7); ctx.fill(); ctx.stroke();
        ctx.fillStyle = col.op; ctx.font = '800 12px system-ui,sans-serif'; ctx.textAlign = 'center'; ctx.textBaseline = 'middle'; ctx.fillText(p.name.charAt(0).toUpperCase(), x, y + .5);
        label(p.name, x, y - 24, col.p, col.op); hits.push({ x: x, y: y, r: 15, p: p });
      });
    }
    function scaleBar() {
      var want = 90 / M.s, n = [1, 2, 5, 10, 20, 50, 100, 200, 500, 1000, 2000].filter(function (v) { return v <= want; }).pop() || 1;
      bar.style.width = n * M.s + 'px'; barTx.textContent = tf(n === 1 ? '{0} block' : '{0} blocks', nf(n));
    }

    /* ------------------------------------------------------------ pointer and keys */
    var ptr = {}, down = null, lastScroll = 0;
    function at(e) { var r = cv.getBoundingClientRect(); return [e.clientX - r.left, e.clientY - r.top]; }
    function hit(p) { for (var i = hits.length - 1; i >= 0; i--) { var k = hits[i]; if (Math.hypot(k.x - p[0], k.y - p[1]) <= k.r) return k; } return null; }
    function onArea(p) {
      var a = M.area; if (!a || a.world !== M.world) return null;
      var r = a.radius * M.s, x = sx(a.x), y = sy(a.z);
      if (Math.hypot(p[0] - x - r, p[1] - y) < 18 || (Math.abs(Math.hypot(p[0] - x, p[1] - y) - r) < 7 && r > 24)) return 'size';
      return a.move && Math.hypot(p[0] - x, p[1] - y) < Math.min(r, 26) ? 'move' : null;
    }
    cv.addEventListener('pointerdown', function (e) {
      if (e.button) return;
      cancelAnimationFrame(anim); try { cv.setPointerCapture(e.pointerId); } catch (_) { }
      var p = at(e); ptr[e.pointerId] = p; tip.hidden = true;
      var ids = Object.keys(ptr);
      if (ids.length === 2) { down = { pinch: Math.hypot(ptr[ids[0]][0] - ptr[ids[1]][0], ptr[ids[0]][1] - ptr[ids[1]][1]), s: M.s }; return; }
      down = { p: p, cx: M.cx, cz: M.cz, area: onArea(p), moved: false };
    });
    cv.addEventListener('pointermove', function (e) {
      var p = at(e); pos.textContent = Math.floor(wx(p[0])) + ', ' + Math.floor(wz(p[1]));
      if (!down) { hover(p); return; }
      ptr[e.pointerId] = p;
      var ids = Object.keys(ptr);
      if (down.pinch) {
        if (ids.length < 2) return;
        var a = ptr[ids[0]], b = ptr[ids[1]]; zoomBy(down.s * Math.hypot(a[0] - b[0], a[1] - b[1]) / down.pinch / M.s, (a[0] + b[0]) / 2, (a[1] + b[1]) / 2); return;
      }
      if (!down.moved && Math.hypot(p[0] - down.p[0], p[1] - down.p[1]) < 4) return;
      down.moved = true;
      if (down.area === 'size') { M.area.radius = Math.max(1, Math.min(c.maxRadius, Math.round(Math.hypot(wx(p[0]) - M.area.x, wz(p[1]) - M.area.z)))); c.onArea(M.area); draw(); }
      else if (down.area === 'move') { M.area.x = Math.round(wx(p[0])); M.area.z = Math.round(wz(p[1])); c.onArea(M.area); draw(); }
      else { cv.setAttribute('data-drag', '1'); M.cx = down.cx - (p[0] - down.p[0]) / M.s; M.cz = down.cz - (p[1] - down.p[1]) / M.s; draw(); }
    });
    function up(e) {
      delete ptr[e.pointerId];
      var d = down; down = Object.keys(ptr).length && d && d.pinch ? d : null; cv.removeAttribute('data-drag');
      if (!d || d.pinch || d.moved || e.type !== 'pointerup') return;
      click(at(e));
    }
    cv.addEventListener('pointerup', up); cv.addEventListener('pointercancel', up);
    cv.addEventListener('pointerleave', function () { tip.hidden = true; });
    function click(p) {
      /* while a point is being chosen every click sets it, also on top of an entity */
      if (M.area && M.area.move && M.area.world === M.world) { M.area.x = Math.round(wx(p[0])); M.area.z = Math.round(wz(p[1])); c.onArea(M.area); draw(); return; }
      var k = hit(p);
      if (!k) return;
      if (k.p) { c.onOpen({ id: k.p.id }); return; }
      var g = k.g, wide = Math.max(g.x1 - g.x0, g.z1 - g.z0);
      if (g.n > 1 && wide > 2 && M.s < 11) { frame(g.x0, g.z0, g.x1, g.z1, 90); return; }
      c.onOpen({ snap: M.data.snap, i: g.i });
    }
    function hover(p) {
      var k = hit(p), a = k ? null : onArea(p); cv.style.cursor = k ? 'pointer' : a === 'size' ? 'ew-resize' : a === 'move' ? 'move' : '';
      if (!k) { tip.hidden = true; return; }
      while (tip.firstChild) tip.removeChild(tip.firstChild);
      if (k.p) tip.appendChild(h('b', { 'data-i18n-skip': '', text: k.p.name }));
      else {
        k.top.slice(0, 5).forEach(function (i) { var ty = M.data.types[i]; tip.appendChild(h('span', { 'data-c': ty[2] }, [h('i'), h('b', { 'data-i18n-skip': '', text: ty[1] }), k.g.n > 1 ? h('em', { text: nf(k.g.types[i]) }) : null])); });
        if (k.top.length > 5) tip.appendChild(h('small', { text: tf('and {0} more types', k.top.length - 5) }));
      }
      tip.hidden = false;
      tip.style.left = Math.max(6, Math.min(M.w - tip.offsetWidth - 6, k.x - tip.offsetWidth / 2)) + 'px';
      tip.style.top = (k.y - k.r - tip.offsetHeight - 6 > 4 ? k.y - k.r - tip.offsetHeight - 6 : k.y + k.r + 8) + 'px';
    }
    /* The wheel zooms, except while the page itself is being scrolled past the map. */
    cv.addEventListener('wheel', function (e) {
      if (!e.ctrlKey && Date.now() - lastScroll < 350) return;
      e.preventDefault(); var p = at(e); tip.hidden = true;
      zoomBy(Math.exp(-Math.max(-120, Math.min(120, e.deltaY * (e.deltaMode ? 30 : 1))) * .0022), p[0], p[1]);
    }, { passive: false });
    function scrolled() { lastScroll = Date.now(); }
    if (c.scroller) c.scroller.addEventListener('scroll', scrolled, { passive: true });
    cv.addEventListener('dblclick', function (e) { var p = at(e); if (!hit(p) && !(M.area && M.area.move)) zoomBy(1.8, p[0], p[1]); });
    cv.addEventListener('keydown', function (e) {
      var st = 70 / M.s, k = { ArrowLeft: [-st, 0], ArrowRight: [st, 0], ArrowUp: [0, -st], ArrowDown: [0, st] }[e.key];
      if (k) { M.cx += k[0]; M.cz += k[1]; draw(); } else if (e.key === '+' || e.key === '=') zoomBy(1.4); else if (e.key === '-') zoomBy(1 / 1.4); else if (e.key === '0') fit(true); else return;
      e.preventDefault();
    });

    /* ------------------------------------------------------------ outside */
    function show(o) { /* {world, x, z, radius} */
      if (o.world !== M.world || !M.data) { M.wish = o; c.onWorld(o.world); return; }
      var r = Math.max(o.radius || 0, 10); frame(o.x - r, o.z - r, o.x + r, o.z + r, 50);
    }
    var ro = window.ResizeObserver ? new ResizeObserver(function () { size(); draw(); }) : null;
    if (ro) ro.observe(el);
    var mo = new MutationObserver(function () { setTimeout(function () { if (!M.dead) { colours(); draw(); } }, 60); });
    [document.documentElement, document.body].forEach(function (n) { mo.observe(n, { attributes: true, attributeFilter: ['class', 'data-theme', 'data-mode', 'style'] }); });
    setTimeout(function () { if (!M.dead) { colours(); draw(); } }, 0);
    return {
      el: el, worldBox: worldBox, load: load, show: show, fit: fit, redraw: draw,
      world: function () { return M.world; },
      setArea: function (a) { M.area = a; draw(); },
      setSpots: function (l, hot) { M.spots = l; M.hot = hot == null ? -1 : hot; draw(); },
      select: function (e) { M.sel = e; draw(); },
      center: function () { return { x: Math.round(M.cx), z: Math.round(M.cz) }; },
      stop: function () { M.dead = true; cancelAnimationFrame(raf); cancelAnimationFrame(anim); clearTimeout(askT); if (ro) ro.disconnect(); mo.disconnect(); if (c.scroller) c.scroller.removeEventListener('scroll', scrolled); }
    };
  };
})();
