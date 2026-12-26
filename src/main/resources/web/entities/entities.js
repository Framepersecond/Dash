/* Entities page (Dash family). Renders everything from /api/entities/*; every text goes through t()/tf() so the panel's
   language runtime can translate it, and nothing from the server is ever written as HTML (textContent only). */
(function () {
  'use strict';
  var root = document.getElementById('ent-root');
  if (!root || root.getAttribute('data-ready')) return;
  root.setAttribute('data-ready', '1');

  var d = document;
  var scroller = d.getElementById('dash-content') || d.scrollingElement;
  var CFG = {
    manage: root.getAttribute('data-manage') === '1',
    teleport: root.getAttribute('data-teleport') === '1',
    me: root.getAttribute('data-me') || '',
    maxBulk: +root.getAttribute('data-max-bulk') || 200,
    maxRadius: +root.getAttribute('data-max-radius') || 1000,
    scanCap: +root.getAttribute('data-scan-cap') || 20000
  };
  var E = window.DashEnt;
  /* texts */
  var CATS = ['hostile', 'passive', 'water', 'villager', 'item', 'xp', 'projectile', 'vehicle', 'decoration', 'other', 'player'];
  var CAT_NAME = { hostile: 'Hostile', passive: 'Animals', water: 'Water animals', villager: 'Villagers', item: 'Items', xp: 'Experience', projectile: 'Projectiles', vehicle: 'Vehicles', decoration: 'Decoration', other: 'Other', player: 'Players' };
  /* what is worth knowing about one entity: flag bits of the server, in the order they are shown */
  var FLAGS = [[8, 'Ridden or carrying', 'airline_seat_recline_normal'], [2, 'Tamed', 'favorite'], [4, 'On a lead', 'link'], [64, 'Has trades', 'storefront'], [128, 'Baby', 'child_care'], [32, 'Made to stay', 'push_pin'], [256, 'Stuck in a block', 'vertical_align_bottom'], [512, 'On rails', 'train'], [1024, 'Special item', 'auto_awesome'], [2048, 'Sheared', 'content_cut']];
  var WHY = { named: 'it has a name', tamed: 'it is tamed', leashed: 'it is on a lead', ridden: 'it is ridden or carries something', villager: 'villagers and golems belong to a village', decoration: 'it is part of a build', boss: 'it is a boss', valuable: 'it is valuable', rails: 'it is on rails', cargo: 'it has a chest', persistent: 'it was made to stay' };
  /* /texts */
  /* texts */
  var SORTS = [['type', 'Type', 'sort_by_alpha'], ['name', 'Name', 'badge'], ['world', 'World', 'public'], ['age', 'Age', 'schedule'], ['health', 'Health points', 'favorite'], ['chunk', 'Chunk', 'grid_view']];
  /* /texts */
  var reduce = !!(window.matchMedia && matchMedia('(prefers-reduced-motion: reduce)').matches);
  var store = window.localStorage;

  /* ---------------------------------------------------------------- helpers */
  function t(s) { return window.__dashT ? window.__dashT(s) : s; }
  function tf(tpl) {
    var args = Array.prototype.slice.call(arguments, 1), s = tpl;
    args.forEach(function (a, i) { s = s.split('{' + i + '}').join(String(a)); });
    return t(s);
  }
  function nf(n) { try { return (+n).toLocaleString(); } catch (_) { return String(n); } }
  function esc(s) { return String(s == null ? '' : s); }
  function h(tag, props, kids) {
    var n = d.createElement(tag);
    if (props) {
      Object.keys(props).forEach(function (k) {
        var v = props[k];
        if (v == null || v === false) return;
        if (k === 'cls') n.className = v;
        else if (k === 'text') n.textContent = v;
        else if (k === 'on') Object.keys(v).forEach(function (ev) { n.addEventListener(ev, v[ev]); });
        else if (k === 'style') n.style.cssText = v;
        else n.setAttribute(k, v === true ? '' : String(v));
      });
    }
    (Array.isArray(kids) ? kids : kids == null ? [] : [kids]).forEach(function (c) {
      if (c == null || c === false) return;
      n.appendChild(typeof c === 'string' ? d.createTextNode(c) : c);
    });
    return n;
  }
  function mi(name, extra) { return h('span', { cls: 'material-symbols-rounded mi' + (extra ? ' ' + extra : ''), 'aria-hidden': 'true', text: name }); }
  function txt(s) { return h('span', { 'data-i18n-skip': '', text: esc(s) }); }
  function clear(n) { while (n.firstChild) n.removeChild(n.firstChild); return n; }
  function hash(s) { var x = 2166136261; for (var i = 0; i < s.length; i++) { x ^= s.charCodeAt(i); x = Math.imul(x, 16777619); } return x >>> 0; }
  function pretty(id) { return String(id).split(':').pop().split(/[_/]/).filter(Boolean).map(function (w) { return w.charAt(0).toUpperCase() + w.slice(1); }).join(' '); }
  function age(ticks) {
    var s = Math.max(0, Math.floor(ticks / 20));
    if (s < 60) return s + 's';
    if (s < 3600) return Math.floor(s / 60) + 'm ' + (s % 60) + 's';
    if (s < 86400) return Math.floor(s / 3600) + 'h ' + Math.floor(s % 3600 / 60) + 'm';
    return Math.floor(s / 86400) + 'd ' + Math.floor(s % 86400 / 3600) + 'h';
  }
  function worldLabel(w) {
    if (w.indexOf(':') < 0) return w;
    return pretty(w);
  }
  function worldGlyph(w) {
    var l = w.toLowerCase();
    return l.indexOf('nether') >= 0 ? 'local_fire_department' : /(^|[_:])end$|the_end/.test(l) ? 'auto_awesome' : 'public';
  }
  function debounce(fn, ms) { var id = 0; return function () { var a = arguments; clearTimeout(id); id = setTimeout(function () { fn.apply(null, a); }, ms); }; }
  /* Server messages are one or two English sentences ("Removed 3 entities. 1 was already gone."); each is translated on its own. */
  function tmsg(m) { return String(m == null ? '' : m).split(/(?<=\.)\s+/).map(t).join(' '); }
  function toast(msg, err) { if (window.m3 && m3.toast) m3.toast(tmsg(msg), { error: !!err }); }
  function url(p) { return window.dashUrl ? window.dashUrl(p) : p; }
  function pos(e) { return Math.round(e.x) + ' ' + Math.round(e.y) + ' ' + Math.round(e.z); }
  function copyText(text, done) {
    function ok() { if (done) done(); }
    if (navigator.clipboard && navigator.clipboard.writeText) navigator.clipboard.writeText(text).then(ok, fallback);
    else fallback();
    function fallback() {
      var ta = h('textarea', { style: 'position:fixed;left:-999px;top:0;opacity:0' });
      ta.value = text; d.body.appendChild(ta); ta.select();
      try { d.execCommand('copy'); ok(); } catch (_) { toast(text); }
      ta.remove();
    }
  }
  function lsGet(k, def) { try { var v = store.getItem(k); return v == null ? def : v; } catch (_) { return def; } }
  function lsSet(k, v) { try { store.setItem(k, v); } catch (_) { } }

  /* ---------------------------------------------------------------- api */
  function getJSON(path, signalKey) {
    var ctl = window.AbortController ? new AbortController() : null;
    if (signalKey) { if (S.abort[signalKey]) { try { S.abort[signalKey].abort(); } catch (_) { } } S.abort[signalKey] = ctl; }
    return fetch(url('/api/entities/' + path), { credentials: 'same-origin', cache: 'no-store', headers: { Accept: 'application/json' }, signal: ctl ? ctl.signal : undefined })
      .then(function (r) { return r.json().catch(function () { return { ok: false, message: 'The server did not answer.' }; }).then(function (j) { j.status = r.status; return j; }); });
  }
  function post(path, data) {
    return fetch(url('/api/entities/' + path), {
      method: 'POST', credentials: 'same-origin', cache: 'no-store',
      headers: { 'X-Requested-With': 'dash-entities', 'Content-Type': 'application/x-www-form-urlencoded', Accept: 'application/json' },
      body: new URLSearchParams(data).toString()
    }).then(function (r) { return r.json().catch(function () { return { ok: false, message: 'The server did not answer.' }; }).then(function (j) { j.status = r.status; return j; }); })
      .catch(function () { return { ok: false, message: 'The server did not answer.' }; });
  }

  /* ---------------------------------------------------------------- state */
  var S = {
    q: { world: '', type: '', text: '', cat: [], sort: 'type', dir: 'asc', page: 1, size: 25 },
    data: null, types: {}, firstLoad: true, busy: false, seq: 0, abort: {},
    sel: {}, nsel: 0, tp: '', live: lsGet('dash.entities.live', '0') === '1', loadedAt: 0, countShown: 0,
    pop: null, fresh: true, known: {}, mapWorld: ''
  };
  (function readUrl() {
    var u = new URLSearchParams(location.search), q = S.q;
    q.world = u.get('world') || ''; q.type = (u.get('type') || '').toLowerCase(); q.text = u.get('q') || u.get('name') || '';
    q.cat = (u.get('cat') || '').split(',').filter(function (c) { return CATS.indexOf(c) >= 0; });
    if (SORTS.some(function (s) { return s[0] === u.get('sort'); })) q.sort = u.get('sort');
    q.dir = u.get('dir') === 'desc' ? 'desc' : 'asc';
    q.page = Math.max(1, parseInt(u.get('page'), 10) || 1);
    var z = parseInt(u.get('size'), 10); q.size = z === 50 || z === 100 ? z : 25;
  })();
  function queryString(extra) {
    var q = S.q, u = new URLSearchParams();
    if (q.world) u.set('world', q.world);
    if (q.type) u.set('type', q.type);
    if (q.text) u.set('q', q.text);
    if (q.cat.length) u.set('cat', q.cat.join(','));
    if (q.sort !== 'type') u.set('sort', q.sort);
    if (q.dir === 'desc') u.set('dir', 'desc');
    if (q.page > 1) u.set('page', q.page);
    if (q.size !== 25) u.set('size', q.size);
    if (extra) Object.keys(extra).forEach(function (k) { u.set(k, extra[k]); });
    return u.toString();
  }
  function syncUrl() {
    var qs = queryString();
    try { history.replaceState(history.state, '', location.pathname + (qs ? '?' + qs : '')); } catch (_) { }
  }
  function filtersActive() { var q = S.q; return !!(q.world || q.type || q.text || q.cat.length); }

  /* ---------------------------------------------------------------- icons */
  function spec(e) {
    var f = e.flags || 0;
    return { type: e.type, category: e.category, variant: e.variant || '', item: e.item || '', size: e.scale || 0, baby: !!(f & 128), sheared: !!(f & 2048), tamed: !!(f & 2), name: e.player ? e.name || e.label : '' };
  }
  /* The model of an entity on a cookie-shaped tile (one of the five panel shapes, chosen by the type). */
  function entIcon(sp, size) {
    var n = h('span', { cls: 'ic', 'data-c': sp.category, style: 'width:' + size + 'px;height:' + size + 'px' });
    n.innerHTML = '<svg class="bg" viewBox="0 0 100 100" aria-hidden="true"><use href="#m3s' + (hash(sp.type) % 5) + '"></use></svg>';
    n.appendChild(E.thumb(sp, Math.round(size * .84)));
    return n;
  }
  function blobArt(i, fill, opacity) {
    var s = h('span', { 'aria-hidden': 'true' });
    s.innerHTML = '<svg viewBox="0 0 100 100"><use href="#m3s' + i + '" style="fill:' + fill + ';opacity:' + opacity + '"></use></svg>';
    return s.firstChild;
  }

  /* ---------------------------------------------------------------- layout */
  var ui = {};
  function build() {
    clear(root);
    root.classList.toggle('no-sel', !CFG.manage);
    ui.tiles = h('div', { cls: 'ent-tiles' });
    ui.bar = buildBar();
    ui.trunc = h('div', { cls: 'ent-trunc', role: 'status', hidden: true });
    ui.res = h('section', { cls: 'ent-res', 'aria-label': t('Entities') });
    ui.fab = buildFab();
    root.appendChild(ui.bar);
    root.appendChild(ui.trunc);
    root.appendChild(buildWork());
    root.appendChild(ui.tiles);
    root.appendChild(ui.res);
    root.appendChild(ui.fab);
    skeleton();
  }
  /* The map, and next to it the tools for those who may remove entities. */
  function buildWork() {
    ui.map = E.createMap({ h: h, mi: mi, t: t, tf: tf, nf: nf, getJSON: getJSON, reduce: reduce, cats: CATS, scroller: scroller, maxRadius: CFG.maxRadius,
      onOpen: openDetail, onArea: function (a) { if (ui.tools) ui.tools.area(a); }, onWorld: function (w) { setMapWorld(w); },
      query: function (w) { var q = S.q, u = new URLSearchParams({ world: w }); if (q.type) u.set('type', q.type); if (q.text) u.set('q', q.text); if (q.cat.length) u.set('cat', q.cat.join(',')); return u.toString(); } });
    ui.mapWorld = h('button', { type: 'button', cls: 'ent-chip menu', 'aria-haspopup': 'listbox', 'aria-label': t('World on the map'), on: { click: function (e) { openMapWorlds(e.currentTarget); } } });
    ui.map.worldBox.appendChild(ui.mapWorld);
    ui.work = h('section', { cls: 'ent-work', 'aria-label': t('Map and tools') }, ui.map.el);
    if (CFG.manage) {
      ui.tools = E.createTools({ h: h, mi: mi, t: t, tf: tf, nf: nf, getJSON: getJSON, post: post, ask: ask, toast: toast, tmsg: tmsg, debounce: debounce, ls: lsGet, lsSet: lsSet, me: CFG.me, maxRadius: CFG.maxRadius,
        cats: CATS, catName: CAT_NAME, map: ui.map, icon: entIcon, blob: function (i, f, o) { var b = blobArt(i, f, o); b.setAttribute('class', 'a2'); return b; }, worldLabel: worldLabel, worldGlyph: worldGlyph,
        onWorld: setMapWorld, summary: function () { return S.data ? S.data.summary : null; }, reload: function () { load(true); },
        typeInfo: function (id) { return S.types[id] || S.known[id] || { type: id, label: pretty(id), category: 'other' }; },
        openTypes: function (a, fn) { openTypePicker(a, '', fn, false); } });
      ui.work.appendChild(ui.tools.el);
    }
    return ui.work;
  }
  function setMapWorld(w) { if (S.q.world && S.q.world !== w) { S.mapWorld = w; setWorld(w); return; } S.mapWorld = w; syncMap(false); }
  function syncMap(silent) {
    var sm = S.data.summary, ws = sm.worlds, has = function (n) { return n && ws.some(function (w) { return w.name === n; }); };
    if (S.q.world) S.mapWorld = S.q.world;
    if (!has(S.mapWorld)) {
      var me = sm.players.filter(function (p) { return p.name.toLowerCase() === CFG.me.toLowerCase(); })[0], best = ws.slice().sort(function (a, b) { return b.count - a.count; })[0];
      S.mapWorld = me && has(me.world) ? me.world : best ? best.name : '';
    }
    var b = clear(ui.mapWorld); ui.mapWorld.hidden = !S.mapWorld;
    [mi(worldGlyph(S.mapWorld || '')), txt(worldLabel(S.mapWorld || '')), ws.length > 1 ? mi('expand_more', 'ar') : null].forEach(function (n) { if (n) b.appendChild(n); });
    ui.mapWorld.disabled = ws.length < 2;
    ui.map.load(S.mapWorld, silent);
  }
  function openMapWorlds(anchor) {
    if (S.pop && S.pop.anchor === anchor) { closePop(); return; }
    var list = h('div', { cls: 'ent-pl2', role: 'listbox' });
    S.data.summary.worlds.forEach(function (w) { list.appendChild(plainOpt(worldGlyph(w.name), worldLabel(w.name), S.mapWorld === w.name, function () { setMapWorld(w.name); }, w.count)); });
    openPop(anchor, h('div', { cls: 'ent-pop' }, list), list.querySelector('[aria-selected="true"]') || list.firstChild);
  }
  function skeleton() {
    clear(ui.tiles);
    ['hero', 'top', 'worlds'].forEach(function (k) { ui.tiles.appendChild(h('div', { cls: 'ent-tile ent-skt' }, [h('div', { cls: 'ent-sk', style: 'height:18px;width:40%' }), h('div', { cls: 'ent-sk', style: 'height:56px;width:70%;margin-top:18px' }), h('div', { cls: 'ent-sk', style: 'height:14px;width:90%;margin-top:18px' }), h('div', { cls: 'ent-sk', style: 'height:14px;width:60%;margin-top:10px' })])); });
    var res = clear(ui.res);
    res.appendChild(h('div', { cls: 'ent-rhead' }, [h('div', { cls: 'ent-sk', style: 'height:24px;width:180px' })]));
    var l = h('div', { cls: 'ent-list' });
    for (var i = 0; i < 8; i++) {
      l.appendChild(h('div', { cls: 'ent-skr' }, [h('div', { cls: 'ent-sk', style: 'width:44px;height:44px;border-radius:16px' }),
        h('div', { cls: 'l' }, [h('div', { cls: 'ent-sk', style: 'height:14px;width:' + (38 + (i * 13) % 30) + '%' }), h('div', { cls: 'ent-sk', style: 'height:11px;width:' + (22 + (i * 7) % 20) + '%' })]),
        h('div', { cls: 'ent-sk', style: 'height:14px;width:70px;justify-self:end' })]));
    }
    res.appendChild(l);
  }

  /* ---------------------------------------------------------------- summary tiles */
  function countUp(node, to) {
    var from = S.countShown;
    S.countShown = to;
    if (reduce || !S.fresh && from === to) { node.textContent = nf(to); return; }
    if (from === to) { node.textContent = nf(to); return; }
    var start = performance.now(), dur = 650;
    function step(now) {
      var k = Math.min(1, (now - start) / dur), e = 1 - Math.pow(1 - k, 3);
      node.textContent = nf(Math.round(from + (to - from) * e));
      if (k < 1 && node.isConnected) requestAnimationFrame(step);
    }
    requestAnimationFrame(step);
  }
  /* The category split as a ring of rounded arcs; arcs of categories that are not part of the filter fade back. */
  function ringSvg(sm, total) {
    var R = 80, C = 2 * Math.PI * R, ns = 'http://www.w3.org/2000/svg';
    var svg = document.createElementNS(ns, 'svg');
    svg.setAttribute('viewBox', '0 0 200 200'); svg.setAttribute('aria-hidden', 'true');
    var trk = document.createElementNS(ns, 'circle');
    trk.setAttribute('class', 'trk'); trk.setAttribute('cx', '100'); trk.setAttribute('cy', '100'); trk.setAttribute('r', String(R));
    svg.appendChild(trk);
    var segs = CATS.filter(function (c) { return (sm.categories[c] || 0) > 0; });
    var gap = segs.length > 1 ? 26 : 0, off = 0, todo = [], minLen = gap + 6;
    /* every category gets at least a dot's worth of the ring; the big ones give up the room */
    var lens = segs.map(function (c) { return sm.categories[c] / total * C; });
    var small = lens.map(function (l) { return segs.length > 1 && l < minLen; });
    var bigSum = 0, nSmall = 0;
    lens.forEach(function (l, i) { if (small[i]) nSmall++; else bigSum += l; });
    var scale = bigSum > 0 ? Math.max(.2, (C - nSmall * minLen) / bigSum) : 1;
    segs.forEach(function (c, i) {
      var len = small[i] ? minLen : lens[i] * scale;
      var vis = segs.length > 1 ? Math.max(.1, len - gap) : C;
      var el = document.createElementNS(ns, 'circle');
      el.setAttribute('class', 'seg'); el.setAttribute('data-c', c); el.setAttribute('cx', '100'); el.setAttribute('cy', '100'); el.setAttribute('r', String(R));
      el.setAttribute('transform', 'rotate(' + ((off + gap / 2) / C * 360 - 90).toFixed(2) + ' 100 100)');
      el.style.strokeDasharray = '0 ' + C.toFixed(2); el.style.setProperty('--i', String(i));
      if (S.q.cat.length && S.q.cat.indexOf(c) < 0) el.setAttribute('data-dim', '1');
      var tip = document.createElementNS(ns, 'title'); tip.textContent = t(CAT_NAME[c]) + ': ' + nf(sm.categories[c]); el.appendChild(tip);
      svg.appendChild(el); todo.push([el, vis]); off += len;
    });
    requestAnimationFrame(function () { requestAnimationFrame(function () { todo.forEach(function (x) { x[0].style.strokeDasharray = x[1].toFixed(2) + ' ' + C.toFixed(2); }); }); });
    return svg;
  }
  function renderTiles() {
    var sm = S.data.summary, total = sm.total;
    var nodes = [];
    S.types = {};
    sm.types.forEach(function (ty) { S.types[ty.type] = ty; S.known[ty.type] = ty; });

    /* hero */
    var big = h('div', { cls: 'ent-big', 'data-i18n-skip': '', text: '0' });
    var blobs = h('div', { cls: 'blobs', 'aria-hidden': 'true' }, [blobArt(0, 'var(--p)', .30), blobArt(3, 'var(--opc)', .16)]);
    blobs.children[0].setAttribute('class', 'b1'); blobs.children[1].setAttribute('class', 'b2');
    blobs.children[1].style.cssText = 'transform:scale(.62) translate(70px,60px)';
    var worlds = sm.worlds.length;
    var sub = h('div', { cls: 'ent-sub' }, [h('span', { text: S.q.world ? tf('{0} types in {1}', sm.typeCount, worldLabel(S.q.world)) : tf(worlds === 1 ? '{0} types in {1} world' : '{0} types in {1} worlds', sm.typeCount, worlds) })]);
    if (S.q.world) sub.firstChild.setAttribute('data-i18n-skip', '');
    var legend = h('div', { cls: 'ent-legend' });
    CATS.forEach(function (c) {
      var n = sm.categories[c] || 0;
      if (n > 0) legend.appendChild(h('button', { type: 'button', cls: 'ent-lg', 'data-c': c, 'aria-pressed': String(S.q.cat.indexOf(c) >= 0), on: { click: function () { toggleCat(c); } } },
        [h('i'), h('span', { text: t(CAT_NAME[c]) }), h('b', { text: nf(n) })]));
    });
    big.style.fontSize = total >= 100000 ? '28px' : total >= 10000 ? '34px' : total >= 1000 ? '40px' : '';
    var ring = h('div', { cls: 'ent-ring', role: 'img', 'aria-label': t('Share of each category') }, [ringSvg(sm, total), h('div', { cls: 'mid' }, [big, h('small', { text: t(total === 1 ? 'entity' : 'entities') })])]);
    nodes.push(h('div', { cls: 'ent-tile ent-hero' }, [blobs,
      h('h2', null, [mi('pets'), h('span', { text: S.q.world ? t('Loaded in this world') : t('Loaded right now') })]), ring, sub, legend]));
    countUp(big, total);

    /* most common types */
    var top = h('div', { cls: 'ent-tile ent-top' }, [h('h2', null, [mi('leaderboard'), h('span', { text: t('Most common') }), h('span', { cls: 'sp' }),
      sm.typeCount ? h('span', { cls: 'cnt', style: 'font-size:12px;font-weight:700;background:var(--sch);padding:2px 10px;border-radius:12px;color:var(--onv)', text: tf(sm.typeCount === 1 ? '{0} type' : '{0} types', nf(sm.typeCount)) }) : null])]);
    var topList = sm.types.slice(0, 5);
    if (!topList.length) top.appendChild(h('div', { cls: 'ent-na', style: 'padding:14px 4px', text: t('Nothing is loaded here right now.') }));
    topList.forEach(function (ty) {
      var share = total ? ty.count * 100 / total : 0;
      top.appendChild(h('button', { type: 'button', cls: 'ent-trow', 'data-c': ty.category, 'aria-pressed': String(S.q.type === ty.type), on: { click: function () { setType(S.q.type === ty.type ? '' : ty.type); } } }, [
        entIcon(spec(ty), 40),
        h('span', { cls: 'nm' }, [h('b', { 'data-i18n-skip': '', text: ty.label }), h('small', { 'data-i18n-skip': '', text: ty.type })]),
        h('span', { cls: 'ct' }, [h('span', { text: nf(ty.count) }), h('small', { text: share >= 1 ? Math.round(share) + '%' : '<1%' })]),
        h('span', { cls: 'ent-share' }, h('i', { style: '--w:' + Math.max(2, share).toFixed(1) + '%' }))]));
    });
    if (sm.typeCount > 5) top.appendChild(h('button', { type: 'button', cls: 'ent-chip ent-more', on: { click: function (e) { openTypePicker(e.currentTarget, S.q.type, setType, true); } } }, [mi('manage_search'), h('span', { text: t('All types') })]));
    nodes.push(top);

    /* worlds and players */
    var wt = h('div', { cls: 'ent-tile ent-worlds' }, [h('h2', null, [mi('travel_explore'), h('span', { text: t('Worlds') })])]);
    var wl = h('div', { cls: 'ent-wlist' });
    wl.appendChild(h('button', { type: 'button', cls: 'ent-wchip', 'aria-pressed': String(!S.q.world), on: { click: function () { setWorld(''); } } }, [mi('stack'), h('span', { cls: 'nm', text: t('All worlds') }), h('span', { cls: 'ct', text: nf(sm.worlds.reduce(function (a, w) { return a + w.count; }, 0)) })]));
    var worldTotal = sm.worlds.reduce(function (a, w) { return a + w.count; }, 0);
    sm.worlds.forEach(function (w) {
      wl.appendChild(h('button', { type: 'button', cls: 'ent-wchip', title: w.name, 'aria-pressed': String(S.q.world === w.name), on: { click: function () { setWorld(S.q.world === w.name ? '' : w.name); } } },
        [mi(worldGlyph(w.name)), h('span', { cls: 'nm', 'data-i18n-skip': '', text: worldLabel(w.name) }), h('span', { cls: 'ct', text: nf(w.count) }), h('span', { cls: 'mt' }, h('i', { style: '--w:' + (worldTotal ? Math.max(w.count ? 3 : 0, w.count * 100 / worldTotal) : 0).toFixed(1) + '%' }))]));
    });
    wt.appendChild(wl);
    var pls = sm.players || [];
    if (pls.length) {
      var row = h('div', { cls: 'ent-pl' }, [h('span', { text: t('Online') })]);
      pls.slice(0, 6).forEach(function (p) { row.appendChild(h('span', { cls: 'av', title: p.name + ' - ' + worldLabel(p.world) }, [h('i', { 'data-i18n-skip': '', text: p.name.charAt(0).toUpperCase() }), txt(p.name)])); });
      if (pls.length > 6) row.appendChild(h('span', { text: tf('+{0} more', pls.length - 6) }));
      wt.appendChild(row);
    }
    wt.appendChild(h('div', { cls: 'ent-scan' }, [mi('speed'), h('span', { text: tf('Scan took {0} ms', S.data.scanMs) })]));
    nodes.push(wt);
    clear(ui.tiles);
    nodes.forEach(function (n) { ui.tiles.appendChild(n); });
  }

  /* ---------------------------------------------------------------- filter bar */
  function buildBar() {
    var bar = h('div', { cls: 'ent-bar', role: 'search' });
    var input = h('input', { type: 'search', placeholder: t('Search by name or type'), 'aria-label': t('Search by name or type'), autocomplete: 'off', spellcheck: 'false', maxlength: '64', value: S.q.text });
    var x = h('button', { type: 'button', cls: 'x', 'aria-label': t('Clear search'), hidden: !S.q.text, on: { click: function () { input.value = ''; x.hidden = true; S.q.text = ''; reload(true); input.focus(); } } }, mi('close', ''));
    input.addEventListener('input', function () { x.hidden = !input.value; applySearch(); });
    var applySearch = debounce(function () { S.q.text = input.value.trim(); reload(true); }, 260);
    ui.search = input;
    var search = h('div', { cls: 'ent-search' }, [mi('search'), input, x]);

    ui.worldChip = h('button', { type: 'button', cls: 'ent-chip menu', 'aria-haspopup': 'listbox', on: { click: function (e) { openWorldMenu(e.currentTarget); } } });
    ui.typeChip = h('button', { type: 'button', cls: 'ent-chip menu', 'aria-haspopup': 'listbox', on: { click: function (e) { openTypePicker(e.currentTarget, S.q.type, setType, true); } } });
    ui.sortChip = h('button', { type: 'button', cls: 'ent-chip menu', 'aria-haspopup': 'menu', on: { click: function (e) { openSortMenu(e.currentTarget); } } });
    ui.live = h('button', { type: 'button', cls: 'ent-live', role: 'switch', 'aria-checked': String(S.live), title: t('Refresh every 10 seconds'), on: { click: toggleLive } }, [h('span', { cls: 'pulse' }), h('span', { cls: 'lt', text: t('Live') }), h('span', { cls: 'sw' })]);
    ui.stamp = h('span', { cls: 'ent-stamp', 'data-i18n-skip': '' });
    ui.refresh = h('button', { type: 'button', cls: 'ent-ibtn', 'aria-label': t('Refresh now'), title: t('Refresh now'), on: { click: function () { load(false); } } }, mi('refresh'));
    var row1 = h('div', { cls: 'ent-brow top' }, [search, h('div', { cls: 'ent-bctl' }, [ui.worldChip, ui.typeChip, ui.sortChip, ui.stamp, ui.live, ui.refresh])]);
    ui.catRow = h('div', { cls: 'ent-chips', role: 'group', 'aria-label': t('Categories') });
    bar.appendChild(row1);
    bar.appendChild(ui.catRow);
    return bar;
  }
  function chipLabel(icon, label, value, extra) {
    return [mi(icon), h('span', { cls: 'lb', text: label }), value ? h('span', { 'data-i18n-skip': '', text: value, style: 'font-weight:700' }) : null, mi('expand_more', 'ar')].concat(extra || []);
  }
  function syncBar() {
    var q = S.q, sm = S.data ? S.data.summary : null;
    var wc = clear(ui.worldChip);
    ui.worldChip.hidden = !sm || sm.worlds.length < 2;
    chipLabel('public', t('World'), q.world ? worldLabel(q.world) : t('All')).forEach(function (n) { wc.appendChild(n); });
    ui.worldChip.classList.toggle('on', !!q.world);
    var tc = clear(ui.typeChip);
    var tl = q.type ? (S.types[q.type] ? S.types[q.type].label : (q.type.indexOf(':') > 0 ? pretty(q.type) : '"' + q.type + '"')) : t('Any');
    chipLabel('category', t('Type'), tl).forEach(function (n) { tc.appendChild(n); });
    ui.typeChip.classList.toggle('on', !!q.type);
    var s = SORTS.filter(function (x) { return x[0] === q.sort; })[0];
    var sc = clear(ui.sortChip);
    chipLabel(q.dir === 'desc' ? 'arrow_downward' : 'arrow_upward', t('Sort'), t(s[1])).forEach(function (n) { sc.appendChild(n); });
    ui.live.setAttribute('aria-checked', String(S.live));
    clear(ui.catRow);
    var all = CATS.reduce(function (a, c) { return a + (sm ? sm.categories[c] || 0 : 0); }, 0);
    ui.catRow.appendChild(h('button', { type: 'button', cls: 'ent-chip', 'aria-pressed': String(!q.cat.length), on: { click: function () { q.cat = []; reload(true); } } }, [mi('select_all'), h('span', { text: t('All') }), sm ? h('b', { text: nf(all) }) : null]));
    CATS.forEach(function (c) {
      var n = sm ? sm.categories[c] || 0 : 0;
      if (!n && q.cat.indexOf(c) < 0) return;
      ui.catRow.appendChild(h('button', { type: 'button', cls: 'ent-chip', 'data-c': c, 'aria-pressed': String(q.cat.indexOf(c) >= 0), on: { click: function () { toggleCat(c); } } }, [h('i', { cls: 'd' }), h('span', { text: t(CAT_NAME[c]) }), h('b', { text: nf(n) })]));
    });
  }

  /* ---------------------------------------------------------------- popovers */
  function closePop() {
    if (!S.pop) return;
    var p = S.pop; S.pop = null;
    p.el.remove();
    d.removeEventListener('pointerdown', p.out, true);
    d.removeEventListener('keydown', p.key, true);
    if (scroller) scroller.removeEventListener('scroll', p.scroll);
    if (p.anchor && p.anchor.isConnected) { try { p.anchor.focus({ preventScroll: true }); } catch (_) { } }
  }
  function openPop(anchor, el, focusEl) {
    closePop();
    root.appendChild(el);
    var rr = root.getBoundingClientRect(), ar = anchor.getBoundingClientRect();
    var left = Math.max(0, Math.min(ar.left - rr.left, rr.width - el.offsetWidth)), top = ar.bottom - rr.top + 6;
    el.style.left = left + 'px'; el.style.top = top + 'px';
    if (!root.getAttribute('data-le640')) {
      /* keep the whole popover inside what the visitor can see: open upwards when there is more room there, and shorten the list to fit */
      var vr = scroller ? scroller.getBoundingClientRect() : { top: 0, bottom: window.innerHeight };
      var below = vr.bottom - ar.bottom - 16, above = ar.top - Math.max(vr.top, 0) - 16, ph = el.offsetHeight;
      var up = ph > below && above > below, room = up ? above : below, lst = el.querySelector('.ent-pl2');
      if (lst && ph > room) lst.style.maxHeight = Math.max(150, room - (ph - lst.offsetHeight)) + 'px';
      if (up) { el.style.top = 'auto'; el.style.bottom = (rr.bottom - ar.top + 6) + 'px'; el.style.transformOrigin = 'bottom left'; }
    }
    var p = {
      el: el, anchor: anchor,
      out: function (e) { if (!el.contains(e.target) && !anchor.contains(e.target)) closePop(); },
      key: function (e) { if (e.key === 'Escape') { e.stopPropagation(); closePop(); } },
      scroll: function () { if (!root.getAttribute('data-le640')) closePop(); }
    };
    S.pop = p;
    d.addEventListener('pointerdown', p.out, true);
    d.addEventListener('keydown', p.key, true);
    if (scroller) scroller.addEventListener('scroll', p.scroll, { passive: true });
    if (focusEl) setTimeout(function () { try { focusEl.focus({ preventScroll: true }); } catch (_) { } }, 30);
    return p;
  }
  function plainOpt(icon, label, selected, onPick, count) {
    return h('button', { type: 'button', cls: 'ent-opt plain', role: 'option', 'aria-selected': String(!!selected), on: { click: function () { closePop(); onPick(); } } },
      [mi(icon), h('span', { cls: 'nm' }, h('b', { 'data-i18n-skip': '', text: label })), count != null ? h('span', { cls: 'ct', text: nf(count) }) : h('span')]);
  }
  function openWorldMenu(anchor) {
    if (S.pop && S.pop.anchor === anchor) { closePop(); return; }
    var sm = S.data.summary, list = h('div', { cls: 'ent-pl2', role: 'listbox' });
    var el = h('div', { cls: 'ent-pop' }, list);
    list.appendChild(plainOpt('stack', t('All worlds'), !S.q.world, function () { setWorld(''); }));
    sm.worlds.forEach(function (w) { list.appendChild(plainOpt(worldGlyph(w.name), worldLabel(w.name), S.q.world === w.name, function () { setWorld(w.name); }, w.count)); });
    openPop(anchor, el, list.querySelector('[aria-selected="true"]') || list.firstChild);
  }
  function openSortMenu(anchor) {
    if (S.pop && S.pop.anchor === anchor) { closePop(); return; }
    var list = h('div', { cls: 'ent-pl2', role: 'menu' });
    var el = h('div', { cls: 'ent-pop' }, list);
    SORTS.forEach(function (s) { list.appendChild(plainOpt(s[2], t(s[1]), S.q.sort === s[0], function () { S.q.sort = s[0]; reload(true); })); });
    list.appendChild(h('div', { style: 'height:1px;background:var(--olv);margin:4px 8px' }));
    list.appendChild(plainOpt(S.q.dir === 'desc' ? 'arrow_upward' : 'arrow_downward', S.q.dir === 'desc' ? t('Ascending') : t('Descending'), false, function () { S.q.dir = S.q.dir === 'desc' ? 'asc' : 'desc'; reload(true); }));
    openPop(anchor, el, list.querySelector('[aria-selected="true"]') || list.firstChild);
  }
  /* The type picker: searchable, with the entity icon, the game's name, the id and how many are loaded. */
  function openTypePicker(anchor, cur, onPick, any) {
    if (S.pop && S.pop.anchor === anchor) { closePop(); return; }
    var all = (S.data ? S.data.summary.types : []).filter(function (ty) { return any || ty.type !== 'minecraft:player'; });
    var inp = h('input', { type: 'search', placeholder: t('Search types'), 'aria-label': t('Search types'), autocomplete: 'off', spellcheck: 'false' });
    var list = h('div', { cls: 'ent-pl2', role: 'listbox' });
    var el = h('div', { cls: 'ent-pop' }, [h('div', { cls: 'sf' }, [mi('search'), inp]), list]);
    var shown = [], kb = -1;
    function pick(type) { closePop(); onPick(type); }
    function paint() {
      var n = inp.value.trim().toLowerCase();
      clear(list); shown = []; kb = -1;
      if (any && !n) { shown.push({ any: true }); }
      all.forEach(function (ty) { if (!n || ty.label.toLowerCase().indexOf(n) >= 0 || ty.type.indexOf(n) >= 0 || t(CAT_NAME[ty.category]).toLowerCase().indexOf(n) >= 0) shown.push(ty); });
      if (!shown.length) { list.appendChild(h('div', { cls: 'ent-pnone', text: t('No type matches.') })); return; }
      shown.forEach(function (ty, i) {
        if (ty.any) { list.appendChild(plainOpt('select_all', t('Any type'), !cur, function () { pick(''); })); return; }
        var b = h('button', { type: 'button', cls: 'ent-opt', role: 'option', 'data-c': ty.category, 'aria-selected': String(cur === ty.type), 'data-i': i, on: { click: function () { pick(ty.type); } } },
          [entIcon(spec(ty), 40), h('span', { cls: 'nm' }, [h('b', { 'data-i18n-skip': '', text: ty.label }), h('small', { 'data-i18n-skip': '', text: ty.type })]), h('span', { cls: 'ct', text: nf(ty.count) })]);
        list.appendChild(b);
      });
    }
    function move(delta) {
      var items = list.querySelectorAll('.ent-opt');
      if (!items.length) return;
      kb = (kb + delta + items.length) % items.length;
      Array.prototype.forEach.call(items, function (it, i) { it.classList.toggle('kb', i === kb); });
      items[kb].scrollIntoView({ block: 'nearest' });
    }
    inp.addEventListener('input', paint);
    inp.addEventListener('keydown', function (e) {
      if (e.key === 'ArrowDown') { e.preventDefault(); move(1); }
      else if (e.key === 'ArrowUp') { e.preventDefault(); move(-1); }
      else if (e.key === 'Enter') { e.preventDefault(); var items = list.querySelectorAll('.ent-opt'); var it = items[kb >= 0 ? kb : 0]; if (it) it.click(); }
    });
    paint();
    openPop(anchor, el, inp);
  }

  /* ---------------------------------------------------------------- filters */
  function reload(resetPage) { if (resetPage) S.q.page = 1; closePop(); load(false, true); }
  function setWorld(w) { S.q.world = w; reload(true); }
  function setType(ty) { S.q.type = ty; reload(true); }
  function toggleCat(c) { var i = S.q.cat.indexOf(c); if (i >= 0) S.q.cat.splice(i, 1); else S.q.cat.push(c); reload(true); }
  function clearFilters() { S.q.world = ''; S.q.type = ''; S.q.text = ''; S.q.cat = []; if (ui.search) ui.search.value = ''; reload(true); }
  function toggleLive() {
    S.live = !S.live; lsSet('dash.entities.live', S.live ? '1' : '0');
    ui.live.setAttribute('aria-checked', String(S.live));
    S.liveTick = 0;
    if (S.live) load(true);
    stamp();
  }

  /* ---------------------------------------------------------------- loading */
  function load(silent, filterChange) {
    var seq = ++S.seq;
    S.busy = true;
    ui.refresh.classList.add('spin');
    if (filterChange) { S.sel = {}; S.nsel = 0; renderFab(); }
    syncUrl();
    return getJSON('list?' + queryString(), 'list').then(function (j) {
      if (seq !== S.seq) return;
      S.busy = false; ui.refresh.classList.remove('spin');
      if (!j.ok) {
        if (j.status === 429) { S.live = false; ui.live.setAttribute('aria-checked', 'false'); }
        if (S.data) { toast(j.message || 'The server did not answer.', true); return; }
        renderFailure(j.message || 'The server did not answer.');
        return;
      }
      S.data = j;
      S.q.page = j.page;
      S.loadedAt = Date.now();
      /* a selected entity that is gone is no longer selected */
      if (!S.tp) S.tp = pickDefaultPlayer(j);
      else if (j.online.indexOf(S.tp) < 0) S.tp = pickDefaultPlayer(j);
      render();
      S.firstLoad = false; S.fresh = false; S.pageFlip = false;
      stamp();
    }).catch(function (err) {
      if (err && err.name === 'AbortError') return;
      S.busy = false; ui.refresh.classList.remove('spin');
      if (!S.data) renderFailure('The server did not answer.');
    });
  }
  function pickDefaultPlayer(j) {
    var on = j.online || [];
    for (var i = 0; i < on.length; i++) if (on[i].toLowerCase() === CFG.me.toLowerCase()) return on[i];
    return on.length ? on[0] : '';
  }
  function renderFailure(msg) {
    var res = clear(ui.res);
    res.appendChild(h('div', { cls: 'ent-empty' }, [h('div', { cls: 'art' }, [mi('cloud_off')]), h('h3', { text: t('The entity list could not be loaded') }), h('p', { text: t(msg) }),
      h('div', { cls: 'acts' }, h('button', { type: 'button', cls: 'ent-btn tn', on: { click: function () { skeleton(); load(false); } } }, [mi('refresh'), h('span', { text: t('Try again') })]))]));
  }
  function stamp() {
    if (!ui.stamp) return;
    if (!S.loadedAt) { ui.stamp.textContent = ''; return; }
    var s = Math.round((Date.now() - S.loadedAt) / 1000);
    ui.stamp.textContent = s < 3 ? t('Just updated') : tf('Updated {0}s ago', s);
  }

  /* ---------------------------------------------------------------- results */
  function render() {
    var j = S.data;
    renderTiles();
    syncBar();
    renderTrunc(j);
    renderResults(j);
    renderFab();
    syncMap(!S.firstLoad);
    if (ui.tools) { if (S.firstLoad) ui.tools.ready(); else ui.tools.data(); }
  }
  function renderTrunc(j) {
    var show = j.truncated;
    ui.trunc.hidden = !show;
    if (!show) return;
    clear(ui.trunc);
    ui.trunc.appendChild(mi('warning'));
    ui.trunc.appendChild(h('span', { text: tf('More entities are loaded ({0}) than one scan reads ({1}). Counts cover the first {1}; filter by world or type to reach the rest.', nf(j.seen), nf(CFG.scanCap)) }));
  }
  function selectable(e) { return CFG.manage && !e.player; }
  function renderResults(j) {
    var res = clear(ui.res);
    var head = h('div', { cls: 'ent-rhead' });
    head.appendChild(h('h2', null, [mi('pets'), h('span', { text: t('Entities') }), h('span', { cls: 'cnt', 'data-i18n-skip': '', text: nf(j.total) })]));
    if (CFG.teleport) head.appendChild(tpChip());
    var pageSel = j.entities.filter(selectable);
    var allIn = pageSel.length > 0 && pageSel.every(function (e) { return S.sel[e.id]; });
    if (CFG.manage && allIn && j.removable > pageSel.length && S.nsel < Math.min(j.removable, CFG.maxBulk)) {
      var cap = Math.min(j.removable, CFG.maxBulk);
      head.appendChild(h('button', { type: 'button', cls: 'ent-chip on', on: { click: selectAllMatching } }, [mi('checklist'), h('span', { text: j.removable > CFG.maxBulk ? tf('Select the first {0} matches', nf(cap)) : tf('Select all {0} matches', nf(cap)) })]));
    }
    res.appendChild(head);
    if (!j.entities.length) { res.appendChild(emptyState(j)); return; }
    var cols = h('div', { cls: 'ent-cols', role: 'row' });
    var master = null;
    if (CFG.manage) {
      master = h('button', { type: 'button', cls: 'ent-chk', role: 'checkbox', 'aria-label': t('Select all on this page'), 'aria-checked': allIn ? 'true' : pageSel.some(function (e) { return S.sel[e.id]; }) ? 'mixed' : 'false', disabled: !pageSel.length, on: { click: function () { setPage(!allIn); } } },
        mi(!allIn && pageSel.some(function (e) { return S.sel[e.id]; }) ? 'remove' : 'check'));
      cols.appendChild(h('span', null, master));
    } else cols.appendChild(h('span'));
    [['type', 'Entity'], null, ['chunk', 'Position'], ['health', 'Health points'], ['age', 'Age']].forEach(function (c, i) {
      if (i === 1) { cols.appendChild(h('button', { type: 'button', on: { click: function () { S.q.dir = S.q.sort === 'world' && S.q.dir === 'asc' ? 'desc' : 'asc'; S.q.sort = 'world'; reload(true); } } }, [h('span', { text: t('World') }), S.q.sort === 'world' ? mi(S.q.dir === 'desc' ? 'arrow_downward' : 'arrow_upward') : null])); return; }
      cols.appendChild(h('button', { type: 'button', on: { click: function () { if (S.q.sort === c[0]) S.q.dir = S.q.dir === 'asc' ? 'desc' : 'asc'; else { S.q.sort = c[0]; S.q.dir = 'asc'; } reload(true); } } },
        [h('span', { text: t(c[1]) }), S.q.sort === c[0] ? mi(S.q.dir === 'desc' ? 'arrow_downward' : 'arrow_upward') : null]));
    });
    cols.appendChild(h('span'));
    res.appendChild(cols);
    var list = h('ul', { cls: 'ent-list' });
    j.entities.forEach(function (e, i) { list.appendChild(row(e, i)); });
    res.appendChild(list);
    res.appendChild(pager(j));
  }
  function tpChip() {
    var online = S.data.online || [];
    var b = h('button', { type: 'button', cls: 'ent-chip menu', disabled: !online.length, 'aria-haspopup': 'listbox', title: online.length ? t('The player that is teleported') : t('No player is online'),
      on: { click: function (e) { openTpMenu(e.currentTarget); } } },
      [mi('near_me'), h('span', { text: t('Teleport') }), online.length ? h('span', { 'data-i18n-skip': '', style: 'font-weight:700', text: S.tp }) : h('span', { text: t('no player online') }), mi('expand_more', 'ar')]);
    if (!online.length) b.style.opacity = '.55';
    return b;
  }
  function openTpMenu(anchor) {
    if (S.pop && S.pop.anchor === anchor) { closePop(); return; }
    var list = h('div', { cls: 'ent-pl2', role: 'listbox' }), el = h('div', { cls: 'ent-pop' }, list);
    (S.data.online || []).forEach(function (n) { list.appendChild(plainOpt('person', n + (n.toLowerCase() === CFG.me.toLowerCase() ? ' (' + t('you') + ')' : ''), S.tp === n, function () { S.tp = n; renderResults(S.data); renderFab(); })); });
    openPop(anchor, el, list.querySelector('[aria-selected="true"]') || list.firstChild);
  }
  function row(e, i) {
    var sel = !!S.sel[e.id], cat = e.category;
    var li = h('li', { cls: 'ent-r' + (S.fresh || S.pageFlip ? ' in' : ''), 'data-c': cat, 'data-id': e.id, 'data-sel': sel ? '1' : '0', style: '--i:' + Math.min(i, 14) });
    var ck = h('span', { cls: 'c-ck' });
    if (CFG.manage) ck.appendChild(h('button', { type: 'button', cls: 'ent-chk', role: 'checkbox', 'aria-label': tf('Select {0}', e.label), 'aria-checked': String(sel), disabled: e.player, on: { click: function () { toggleSel(e); } } }, mi('check')));
    var l1 = h('span', { cls: 'l1' }, [h('button', { type: 'button', cls: 'open', 'data-i18n-skip': '', text: e.label, title: t('Show details'), on: { click: function () { openDetail(e); } } })]);
    if (e.player) l1.appendChild(h('span', { cls: 'pl', text: t('Player') }));
    if (e.name) l1.appendChild(h('span', { cls: 'cn', title: t('Custom name') }, [mi('label'), txt(e.name)]));
    var sec = [h('button', { type: 'button', 'data-i18n-skip': '', title: t('Show only this type'), text: e.type, on: { click: function () { setType(e.type); } } })];
    var l2 = h('span', { cls: 'sec' }, sec);
    if (e.detail) l2.appendChild(h('span', { 'data-i18n-skip': '', text: ' \u00b7 ' + e.detail }));
    var who = h('div', { cls: 'who', on: { click: function (ev) { if (!ev.target.closest('button')) openDetail(e); } } }, [entIcon(spec(e), 52), h('span', { cls: 'nm' }, [l1, l2])]);

    var w = h('div', { cls: 'c-w' }, h('button', { type: 'button', cls: 'ent-wc', title: e.world, on: { click: function () { setWorld(e.world); } } }, [mi(worldGlyph(e.world)), txt(worldLabel(e.world))]));
    var cp = h('button', { type: 'button', cls: 'ent-ibtn', 'aria-label': t('Copy position'), title: t('Copy position') }, mi('content_copy'));
    cp.addEventListener('click', function () { copyText(pos(e), function () { cp.classList.add('ok'); cp.firstChild.textContent = 'check'; setTimeout(function () { cp.classList.remove('ok'); cp.firstChild.textContent = 'content_copy'; }, 1300); }); });
    var p = h('div', { cls: 'c-pos ent-pos' }, [h('span', { cls: 'xyz' }, [h('code', { 'data-i18n-skip': '', text: pos(e) }), h('span', { cls: 'sec', 'data-i18n-skip': '', text: tf('chunk {0}, {1}', e.chunkX, e.chunkZ) })]), cp]);
    var hp = h('div', { cls: 'c-hp' });
    if (e.health != null) {
      var max = e.maxHealth, ratio = max ? Math.max(0, Math.min(1, e.health / max)) : 1;
      var hpn = h('div', { cls: 'ent-hp', 'data-lv': ratio < .34 ? 'low' : ratio < .67 ? 'mid' : 'ok', title: max ? tf('{0} of {1} health', fmt1(e.health), fmt1(max)) : tf('{0} health', fmt1(e.health)) }, [
        h('div', { cls: 'tx' }, [mi('favorite', 'fill'), h('span', { 'data-i18n-skip': '', text: fmt1(e.health) }), max ? h('small', { 'data-i18n-skip': '', text: '/ ' + fmt1(max) }) : null]),
        max ? h('div', { cls: 'bar' }, h('i', { style: '--w:' + (ratio * 100).toFixed(0) + '%' })) : null]);
      hp.appendChild(hpn);
    } else hp.appendChild(h('span', { cls: 'ent-na', text: '\u2013' }));
    var ag = h('div', { cls: 'c-age' }, h('span', { cls: 'ent-age', 'data-i18n-skip': '', text: age(e.ageTicks), title: t('Age') }));
    var act = h('div', { cls: 'ent-act c-act' });
    if (CFG.teleport) act.appendChild(h('button', { type: 'button', cls: 'ent-ibtn', 'aria-label': t('Teleport the selected player here'), title: t('Teleport the selected player here'), on: { click: function () { teleportTo(e); } } }, [mi('near_me'), h('span', { cls: 'lb', text: t('Teleport') })]));
    if (CFG.manage && !e.player) act.appendChild(h('button', { type: 'button', cls: 'ent-ibtn', 'aria-label': t('Clean up around here'), title: t('Clean up around here'), on: { click: function () { cleanHere(e); } } }, [mi('cleaning_services'), h('span', { cls: 'lb', text: t('Clean up') })]));
    if (CFG.manage && !e.player) act.appendChild(h('button', { type: 'button', cls: 'ent-ibtn danger', 'aria-label': t('Remove this entity'), title: t('Remove this entity'), on: { click: function () { removeOne(e, li); } } }, [mi('delete'), h('span', { cls: 'lb', text: t('Remove') })]));
    var meta = h('div', { cls: 'c-meta' }, [w, p, hp, ag]);
    [ck, who, meta, act].forEach(function (n) { li.appendChild(n); });
    return li;
  }
  function fmt1(n) { return (Math.round(n * 10) / 10).toString(); }
  function pager(j) {
    var wrap = h('div', { cls: 'ent-pager' });
    var sizes = h('div', { cls: 'ent-sizes', role: 'group', 'aria-label': t('Rows per page') });
    [25, 50, 100].forEach(function (n) { sizes.appendChild(h('button', { type: 'button', 'aria-pressed': String(S.q.size === n), text: String(n), on: { click: function () { S.q.size = n; reload(true); } } })); });
    var pg = h('div', { cls: 'pg' }, [
      h('button', { type: 'button', cls: 'ent-ibtn', 'aria-label': t('Previous page'), disabled: j.page <= 1, on: { click: function () { S.pageFlip = true; S.q.page = j.page - 1; load(false); scrollToList(); } } }, mi('chevron_left')),
      h('span', null, [h('b', { text: nf(j.page) }), h('span', { text: ' / ' + nf(j.pages) })]),
      h('button', { type: 'button', cls: 'ent-ibtn', 'aria-label': t('Next page'), disabled: j.page >= j.pages, on: { click: function () { S.pageFlip = true; S.q.page = j.page + 1; load(false); scrollToList(); } } }, mi('chevron_right'))]);
    wrap.appendChild(sizes); wrap.appendChild(pg);
    return wrap;
  }
  function scrollToList() { scroller.scrollTo({ top: Math.max(0, ui.res.offsetTop - 80), behavior: reduce ? 'auto' : 'smooth' }); }
  function emptyState(j) {
    var active = filtersActive();
    var art = h('div', { cls: 'art', 'aria-hidden': 'true' });
    var a1 = blobArt(0, 'var(--pc)', 1), a2 = blobArt(3, 'var(--tc)', 1), a3 = blobArt(1, 'var(--sc2)', 1);
    a1.setAttribute('class', 'a1'); a2.setAttribute('class', 'a2'); a3.setAttribute('class', 'a3');
    [a1, a2, a3, mi(active ? 'search_off' : 'pets')].forEach(function (n) { art.appendChild(n); });
    var acts = h('div', { cls: 'acts' });
    if (active) acts.appendChild(h('button', { type: 'button', cls: 'ent-btn fl', on: { click: clearFilters } }, [mi('filter_alt_off'), h('span', { text: t('Clear filters') })]));
    acts.appendChild(h('button', { type: 'button', cls: 'ent-btn tn', on: { click: function () { load(false); } } }, [mi('refresh'), h('span', { text: t('Refresh') })]));
    return h('div', { cls: 'ent-empty' }, [art, h('h3', { text: active ? t('No entity matches') : t('Nothing is loaded right now') }),
      h('p', { text: active ? t('Try a broader search, another category or a different world.') : t('Entities only exist in loaded chunks. Once a player explores, or mobs spawn, they show up here.') }), acts]);
  }

  /* ---------------------------------------------------------------- selection and the floating bar */
  function toggleSel(e) {
    if (S.sel[e.id]) { delete S.sel[e.id]; S.nsel--; } else { S.sel[e.id] = { id: e.id, type: e.type, label: e.label, x: e.x, y: e.y, z: e.z, world: e.world }; S.nsel++; }
    syncRows();
  }
  function setPage(on) {
    S.data.entities.filter(selectable).forEach(function (e) {
      if (on && !S.sel[e.id]) { S.sel[e.id] = { id: e.id, type: e.type, label: e.label, x: e.x, y: e.y, z: e.z, world: e.world }; S.nsel++; }
      if (!on && S.sel[e.id]) { delete S.sel[e.id]; S.nsel--; }
    });
    syncRows();
  }
  function syncRows() {
    renderResults(S.data);
    renderFab();
  }
  function selectAllMatching() {
    getJSON('list?' + queryString({ ids: '1', size: '1', page: '1' })).then(function (j) {
      if (!j.ok || !j.picked) { toast(j.message || 'The server did not answer.', true); return; }
      (j.picked || []).forEach(function (e) { if (!S.sel[e.id]) S.nsel++; S.sel[e.id] = { id: e.id, type: e.type, label: e.label, x: e.x, y: e.y, z: e.z, world: e.world }; });
      syncRows();
      if (j.removable > CFG.maxBulk) toast(tf('Selected the first {0} matches.', CFG.maxBulk));
    });
  }
  function buildFab() {
    var f = h('div', { cls: 'ent-fab', role: 'toolbar', 'aria-label': t('Selection'), hidden: true });
    ui.fabSel = h('span', { cls: 'sel' });
    ui.fabTp = h('button', { type: 'button', cls: 'ent-btn tn', on: { click: function () { var id = Object.keys(S.sel)[0]; var s = S.sel[id]; if (s) teleportTo(s); } } }, [mi('near_me'), h('span', { cls: 't', text: t('Teleport') })]);
    ui.fabCopy = h('button', { type: 'button', cls: 'ent-btn tn', title: t('Copy positions'), on: { click: copyPositions } }, [mi('content_copy'), h('span', { cls: 't', text: t('Copy positions') })]);
    ui.fabRm = h('button', { type: 'button', cls: 'ent-btn dg', on: { click: removeSelected } }, [mi('delete'), h('span', { cls: 't', text: t('Remove') })]);
    ui.fabClear = h('button', { type: 'button', cls: 'ent-ibtn', 'aria-label': t('Clear selection'), title: t('Clear selection'), on: { click: function () { S.sel = {}; S.nsel = 0; syncRows(); } } }, mi('close'));
    [ui.fabSel, ui.fabTp, ui.fabCopy, ui.fabRm, ui.fabClear].forEach(function (n) { f.appendChild(n); });
    return f;
  }
  function renderFab() {
    var n = S.nsel;
    ui.fab.hidden = n === 0;
    d.body.classList.toggle('ent-has-fab', n > 0);
    if (!n) return;
    clear(ui.fabSel);
    ui.fabSel.appendChild(h('b', { text: nf(n) }));
    ui.fabSel.appendChild(h('span', { text: t('selected') }));
    ui.fabTp.hidden = !(CFG.teleport && n === 1 && S.tp);
    ui.fabRm.querySelector('.t').textContent = tf('Remove {0}', nf(n));
  }
  function copyPositions() {
    var lines = Object.keys(S.sel).map(function (id) { var s = S.sel[id]; return s.type ? s.type + ' ' + pos(s) + (s.world ? ' ' + s.world : '') : id; });
    copyText(lines.join('\n'), function () { toast(tf('Copied {0} positions', lines.length)); });
  }

  /* ---------------------------------------------------------------- actions */
  function ask(o) {
    if (window.m3 && m3.ask) return m3.ask(o);
    return Promise.resolve(window.confirm((o.title || '') + '\n' + (o.body || '')));
  }
  function breakdown(list) {
    var by = {}, order = [];
    list.forEach(function (s) { var k = s.label || s.type || '?'; if (!by[k]) { by[k] = 0; order.push(k); } by[k]++; });
    order.sort(function (a, b) { return by[b] - by[a]; });
    var parts = order.slice(0, 6).map(function (k) { return by[k] + ' \u00d7 ' + k; });
    if (order.length > 6) parts.push(tf('and {0} more types', order.length - 6));
    return parts.join(', ');
  }
  function removeOne(e, li) {
    ask({ icon: 'delete', title: tf('Remove this {0}?', e.label), body: e.name ? '"' + e.name + '" \u00b7 ' + pos(e) + ' \u00b7 ' + worldLabel(e.world) : pos(e) + ' \u00b7 ' + worldLabel(e.world), cta: t('Remove'), danger: true, cancel: t('Cancel') }).then(function (ok) {
      if (!ok) return;
      if (li) li.classList.add('gone');
      post('remove', { id: e.id }).then(function (r) {
        if (r.ok) { closeDetail(); toast(r.message || 'Entity removed.'); if (S.sel[e.id]) { delete S.sel[e.id]; S.nsel--; } setTimeout(function () { load(true); }, reduce ? 0 : 280); }
        else { if (li) li.classList.remove('gone'); toast(r.message || 'Failed', true); }
      });
    });
  }
  function removeSelected() {
    var list = Object.keys(S.sel).map(function (id) { return S.sel[id]; });
    if (!list.length) return;
    ask({ icon: 'delete_sweep', title: tf(list.length === 1 ? 'Remove {0} entity?' : 'Remove {0} entities?', nf(list.length)), body: (breakdown(list) ? breakdown(list) + '\n' : '') + t('Players are never removed. This cannot be undone.'), cta: tf('Remove {0}', nf(list.length)), danger: true, cancel: t('Cancel') }).then(function (ok) {
      if (!ok) return;
      ui.fabRm.disabled = true;
      post('remove-many', { ids: list.map(function (s) { return s.id; }).join(',') }).then(function (r) {
        ui.fabRm.disabled = false;
        if (r.ok) { toast(r.message); S.sel = {}; S.nsel = 0; load(true); }
        else toast(r.message || 'Failed', true);
      });
    });
  }
  function teleportTo(e) {
    if (!S.tp) { toast('Choose an online player to teleport.', true); return; }
    var self = S.tp.toLowerCase() === CFG.me.toLowerCase();
    var go = function () {
      post('teleport', { id: e.id, player: S.tp }).then(function (r) { toast(r.message || (r.ok ? 'Done' : 'Failed'), !r.ok); });
    };
    if (self) go();
    else ask({ icon: 'near_me', title: tf('Teleport {0}?', S.tp), body: tf('{0} is moved to the {1} at {2}.', S.tp, e.label || t('entity'), pos(e)), cta: t('Teleport'), cancel: t('Cancel') }).then(function (ok) { if (ok) go(); });
  }

  function cleanHere(e) {
    closeDetail(); ui.tools.around(e);
    scroller.scrollTo({ top: Math.max(0, ui.work.offsetTop - 130), behavior: reduce ? 'auto' : 'smooth' });
  }

  /* ---------------------------------------------------------------- one entity: the turnable model and everything known about it */
  var D = null;
  function closeDetail() {
    if (!D) return;
    var x = D; D = null; d.body.classList.remove('ent-has-detail'); x.view.stop(); d.removeEventListener('keydown', x.key, true);
    ui.map.select(null); x.el.setAttribute('data-out', '1'); setTimeout(function () { x.el.remove(); }, reduce ? 0 : 220);
    if (x.prev && x.prev.isConnected) { try { x.prev.focus({ preventScroll: true }); } catch (_) { } }
  }
  function openDetail(ref) {
    if (!D) {
      var cv = h('canvas', { cls: 'ent-stage-cv', tabindex: '0', role: 'img' }), info = h('div', { cls: 'ent-dinfo' });
      var box = h('aside', { cls: 'ent-detail', role: 'dialog', 'aria-label': t('Entity details') }, [
        h('button', { type: 'button', cls: 'ent-ibtn cl', 'aria-label': t('Close'), on: { click: closeDetail } }, mi('close')),
        h('div', { cls: 'ent-stage' }, [cv, h('span', { cls: 'turn', 'aria-hidden': 'true' }, [mi('3d_rotation'), h('span', { text: t('Drag to turn') })])]), info]);
      D = { el: box, cv: cv, info: info, view: E.view(cv), prev: d.activeElement, seq: 0, key: function (e) { if (e.key === 'Escape' && !S.pop && !d.querySelector('[data-m3-dlg-title]')) { e.stopPropagation(); closeDetail(); } } };
      d.addEventListener('keydown', D.key, true); root.appendChild(box); d.body.classList.add('ent-has-detail');
      setTimeout(function () { if (D) { try { D.el.querySelector('.cl').focus({ preventScroll: true }); } catch (_) { } } }, 40);
    }
    var seq = ++D.seq;
    if (ref.type) paintDetail(ref, null);
    else { clear(D.info); [40, 70, 55, 90].forEach(function (w) { D.info.appendChild(h('div', { cls: 'ent-sk', style: 'height:16px;width:' + w + '%;margin:8px 0' })); }); }
    getJSON('entity?' + new URLSearchParams(ref.id ? { id: ref.id } : { snap: ref.snap, i: ref.i }).toString()).then(function (j) {
      if (!D || D.seq !== seq) return;
      if (j.ok) { paintDetail(j.entity, j.kept); return; }
      if (j.status === 410) { closeDetail(); syncMap(true); toast(j.message, true); return; }
      if (ref.type && j.status !== 404) return;
      D.el.setAttribute('data-gone', '1'); clear(D.info);
      D.info.appendChild(h('div', { cls: 'ent-empty sm' }, [h('div', { cls: 'art' }, [blobArt(1, 'var(--pc)', 1), mi('search_off')]), h('h3', { text: t('This entity is gone') }), h('p', { text: t('It was removed, picked up or its chunk is no longer loaded.') })]));
      D.info.querySelector('svg').setAttribute('class', 'a2');
    }).catch(function () { });
  }
  function paintDetail(e, kept) {
    var f = e.flags || 0, box = clear(D.info);
    D.el.removeAttribute('data-gone'); D.el.setAttribute('data-c', e.category); D.view.show(spec(e));
    D.cv.setAttribute('aria-label', tf('3D model: {0}. Arrow keys turn it.', e.label));
    ui.map.select({ world: e.world, x: e.x, z: e.z });
    box.appendChild(h('div', { cls: 'hd' }, [h('h3', { 'data-i18n-skip': '', text: e.player ? e.name || e.label : e.name || e.label }), h('p', null, [h('span', { cls: 'cat' }, [h('i'), h('span', { text: t(CAT_NAME[e.category] || 'Other') })]), e.name && !e.player ? txt(e.label) : null, e.variant ? h('span', { 'data-i18n-skip': '', text: pretty(e.variant) }) : null])]));
    var chips = FLAGS.filter(function (x) { return f & x[0]; }).map(function (x) { return h('span', null, [mi(x[2]), h('span', { text: t(x[1]) })]); });
    if (chips.length) box.appendChild(h('div', { cls: 'chips' }, chips));
    if (e.health != null) {
      var max = e.maxHealth, k = max ? Math.max(0, Math.min(1, e.health / max)) : 1;
      box.appendChild(h('div', { cls: 'ent-hp big', 'data-lv': k < .34 ? 'low' : k < .67 ? 'mid' : 'ok' }, [h('div', { cls: 'tx' }, [mi('favorite', 'fill'), h('span', { 'data-i18n-skip': '', text: fmt1(e.health) + (max ? ' / ' + fmt1(max) : '') })]), h('div', { cls: 'bar' }, h('i', { style: '--w:' + (k * 100).toFixed(0) + '%' }))]));
    }
    var dl = h('dl');
    function fact(icon, label, val, copy) {
      var b = copy ? h('button', { type: 'button', cls: 'ent-ibtn', 'aria-label': tf('Copy {0}', label), title: tf('Copy {0}', label) }, mi('content_copy')) : null;
      if (b) b.addEventListener('click', function () { copyText(copy, function () { b.classList.add('ok'); b.firstChild.textContent = 'check'; setTimeout(function () { b.classList.remove('ok'); b.firstChild.textContent = 'content_copy'; }, 1300); }); });
      dl.appendChild(h('div', null, [mi(icon), h('dt', { text: label }), h('dd', { 'data-i18n-skip': '', text: val, title: val }), b]));
    }
    if (e.item) fact('deployed_code', t('Item'), (e.amount > 1 ? e.amount + ' \u00d7 ' : '') + pretty(e.item));
    fact('location_on', t('Position'), pos(e), pos(e)); fact(worldGlyph(e.world), t('World'), worldLabel(e.world)); fact('grid_view', t('Chunk'), e.chunkX + ', ' + e.chunkZ); fact('schedule', t('Age'), age(e.ageTicks));
    fact('category', t('Type'), e.type, e.type); fact('fingerprint', t('Entity id'), e.id, e.id);
    box.appendChild(dl);
    if (e.player) box.appendChild(h('div', { cls: 'ent-note' }, [mi('verified_user'), h('span', { text: t('Players are never removed.') })]));
    else if (kept) box.appendChild(h('div', { cls: 'ent-note' }, [mi('verified_user'), h('span', { text: tf('The cleanup leaves it alone: {0}.', t(WHY[kept] || kept)) })]));
    var acts = h('div', { cls: 'acts' });
    acts.appendChild(h('button', { type: 'button', cls: 'ent-btn tn', on: { click: function () { ui.map.show({ world: e.world, x: e.x, z: e.z, radius: 14 }); if (root.getAttribute('data-le860') != null) closeDetail(); scroller.scrollTo({ top: Math.max(0, ui.work.offsetTop - 130), behavior: reduce ? 'auto' : 'smooth' }); } } }, [mi('map'), h('span', { text: t('On the map') })]));
    if (CFG.teleport && S.tp && !(e.player && e.name === S.tp)) acts.appendChild(h('button', { type: 'button', cls: 'ent-btn tn', title: tf('Teleport {0}', S.tp), on: { click: function () { teleportTo(e); } } }, [mi('near_me'), h('span', { text: t('Teleport') })]));
    if (CFG.manage && !e.player) {
      acts.appendChild(h('button', { type: 'button', cls: 'ent-btn tn', on: { click: function () { cleanHere(e); } } }, [mi('cleaning_services'), h('span', { text: t('Clean up') })]));
      acts.appendChild(h('button', { type: 'button', cls: 'ent-btn dg', on: { click: function () { removeOne(e, null); } } }, [mi('delete'), h('span', { text: t('Remove') })]));
    }
    box.appendChild(acts);
  }

  /* ---------------------------------------------------------------- lifecycle */
  function measure() {
    var w = root.clientWidth || 1200;
    root.toggleAttribute('data-le1080', w <= 1080);
    root.toggleAttribute('data-le860', w <= 860);
    root.toggleAttribute('data-le640', w <= 640);
  }
  function onScroll() {
    if (!scroller || !ui.bar) return;
    var r = ui.bar.getBoundingClientRect(), s = scroller.getBoundingClientRect();
    ui.bar.setAttribute('data-stuck', r.top <= s.top + 6 && scroller.scrollTop > 40 ? '1' : '0');
  }
  var ro = window.ResizeObserver ? new ResizeObserver(measure) : null;
  if (ro) ro.observe(root);
  measure();
  build();
  load(false);
  var tick = 0;
  function everySecond() {
    tick++;
    stamp();
    if (S.live && !d.hidden && !S.busy && !S.pop && tick % 10 === 0) load(true);
  }
  var every = window.m3 && m3.every ? function (fn, ms) { return m3.every(fn, ms); } : function (fn, ms) { return setInterval(fn, ms); };
  every(everySecond, 1000);
  if (scroller) {
    if (window.m3 && m3.pageOn) m3.pageOn('scroll', onScroll, scroller); else scroller.addEventListener('scroll', onScroll, { passive: true });
  }
  function cleanup() {
    closePop();
    if (D) { D.view.stop(); d.removeEventListener('keydown', D.key, true); D = null; }
    ui.map.stop(); if (ui.tools) ui.tools.stop();
    if (ro) ro.disconnect();
    d.body.classList.remove('ent-has-fab', 'ent-has-detail');
    S.seq++;
    Object.keys(S.abort).forEach(function (k) { try { S.abort[k].abort(); } catch (_) { } });
  }
  if (window.m3 && m3.onLeave) m3.onLeave(cleanup);
})();
