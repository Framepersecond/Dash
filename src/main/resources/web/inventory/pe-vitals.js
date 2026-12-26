/* Inventory page, vitals and attributes: hearts and drumsticks you can click, Heal and Feed; attributes as cards in groups with
 * a slider, a number field, the default tick, reset, modifiers and presets. Every change is applied by the server after a short
 * pause; the card shows what the server really did (limits and modifiers included) and goes back when the server says no. */
(function () {
  'use strict';
  var PE = window.PE;
  var box = document.getElementById('pe-vitals');
  var attrPane = document.getElementById('pe-tab-attrs');
  if (!PE || (!box && !attrPane)) return;
  var h = PE.h, t = PE.t, ico = PE.ico;
  var NS = 'http://www.w3.org/2000/svg';
  var S = { health: 0, maxHealth: 20, food: 0, saturation: 0, attrs: [], groups: [], presets: [], loaded: false };
  var lastEdit = 0;

  function svg(tag, attrs) { var e = document.createElementNS(NS, tag); Object.keys(attrs || {}).forEach(function (k) { e.setAttribute(k, attrs[k]); }); for (var i = 2; i < arguments.length; i++) e.appendChild(arguments[i]); return e; }
  /* the game keeps attribute values as floats (0.1 comes back as 0.10000000149), so compare with a tolerance */
  function eq(a, b) { return Math.abs(a - b) <= 1e-6 * Math.max(1, Math.abs(a), Math.abs(b)); }
  function fin(n) { return typeof n === 'number' && isFinite(n); }

  // ------------------------------------------------------------------ icons for the bars (drawn here, no game assets)
  var HEART = 'M12 21.35l-1.45-1.32C5.4 15.36 2 12.28 2 8.5 2 5.42 4.42 3 7.5 3c1.74 0 3.41.81 4.5 2.09C13.09 3.81 14.76 3 16.5 3 19.58 3 22 5.42 22 8.5c0 3.78-3.4 6.86-8.55 11.54L12 21.35z';
  function heart() { return svg('svg', { viewBox: '0 0 24 24', 'aria-hidden': 'true' }, svg('path', { d: HEART, class: 'bg' }), svg('path', { d: HEART, class: 'fg' })); }
  function drumstick() {
    var parts = function (cls) {
      return svg('g', { class: cls }, svg('circle', { cx: '14.5', cy: '9.5', r: '7' }), svg('path', { d: 'M9.6 14.4 5 19', 'stroke-width': '3.4', 'stroke-linecap': 'round', fill: 'none' }),
        svg('circle', { cx: '4', cy: '17.6', r: '2.1' }), svg('circle', { cx: '6.4', cy: '20', r: '2.1' }));
    };
    return svg('svg', { viewBox: '0 0 24 24', 'aria-hidden': 'true' }, parts('bg'), parts('fg'));
  }

  // ------------------------------------------------------------------ vitals
  var V = {};
  function buildVitals() {
    PE.clear(box);
    V.hearts = h('div.pe-icons', { role: 'group', 'aria-label': t('Player health') });
    V.foods = h('div.pe-icons', { role: 'group', 'aria-label': t('Food') });
    V.hv = h('span.pe-vital-val'); V.fv = h('span.pe-vital-val'); V.sv = h('span.pe-vital-val');
    V.sat = h('div.pe-bar.is-sat', h('i'));
    var can = PE.canStats;
    var mini = function (icon, label, fn) { return h('button.pe-icon-btn.pe-mini', { type: 'button', disabled: !can, 'aria-label': t(label), onclick: fn }, ico(icon)); };
    var heal = h('button.pe-btn.pe-btn-tonal.pe-sm', { type: 'button', disabled: !can, onclick: function () { setHealth(S.maxHealth); } }, ico('healing'), t('Heal'));
    var feed = h('button.pe-btn.pe-btn-tonal.pe-sm', { type: 'button', disabled: !can, onclick: function () { setFood(20); setSat(20); } }, ico('lunch_dining'), t('Feed'));
    box.append(
      h('header.pe-vitals-head', ico('monitor_heart'), h('h3', { text: t('Vitals') }), h('span.pe-grow'), heal, feed),
      h('div.pe-vital', h('div.pe-vital-row', h('span.pe-vital-name', ico('favorite', 'is-heart'), t('Player health')), V.hv, h('span.pe-grow'), mini('remove', 'Less health', function () { setHealth(S.health - 1); }), mini('add', 'More health', function () { setHealth(S.health + 1); })), V.hearts),
      h('div.pe-vital', h('div.pe-vital-row', h('span.pe-vital-name', ico('restaurant', 'is-food'), t('Food')), V.fv, h('span.pe-grow'), mini('remove', 'Less food', function () { setFood(S.food - 1); }), mini('add', 'More food', function () { setFood(S.food + 1); })), V.foods),
      h('div.pe-vital', h('div.pe-vital-row', h('span.pe-vital-name', ico('grain', 'is-sat'), t('Saturation')), V.sv, h('span.pe-grow'), mini('remove', 'Less saturation', function () { setSat(S.saturation - 1); }), mini('add', 'More saturation', function () { setSat(S.saturation + 1); })), V.sat),
      PE.canStats ? '' : h('p.pe-note', { text: t('You can look at the values, but changing them needs the right to edit player stats.') }));
    // click a heart: left half = half heart, right half = full heart
    var pick = function (container, set, step) {
      container.addEventListener('click', function (e) {
        var cell = e.target.closest('.pe-ic');
        if (!cell || !PE.canStats) return;
        var i = +cell.dataset.i, r = cell.getBoundingClientRect(), half = e.clientX - r.left < r.width / 2;
        set(i * 2 + (half ? 1 : 2));
      });
    };
    pick(V.hearts, setHealth); pick(V.foods, setFood);
  }
  function drawIcons(container, count, value, make) {
    if (container.children.length !== count) {
      PE.clear(container);
      for (var i = 0; i < count; i++) { var c = h('button.pe-ic', { type: 'button', tabindex: '-1', dataset: { i: String(i) }, 'aria-hidden': 'true' }); c.appendChild(make()); container.appendChild(c); }
    }
    for (var j = 0; j < container.children.length; j++) {
      var c2 = container.children[j];
      c2.classList.toggle('is-full', value >= j * 2 + 2);
      c2.classList.toggle('is-half', value >= j * 2 + 1 && value < j * 2 + 2);
    }
  }
  function drawVitals() {
    if (!V.hearts) return;
    drawIcons(V.hearts, Math.min(30, Math.ceil(S.maxHealth / 2)), S.health, heart);
    drawIcons(V.foods, 10, S.food, drumstick);
    PE.clear(V.hv).append(PE.num(S.health, 1) + ' / ' + PE.num(S.maxHealth, 1));
    PE.clear(V.fv).append(S.food + ' / 20');
    PE.clear(V.sv).append(PE.num(S.saturation, 1));
    V.sat.style.setProperty('--pct', Math.max(0, Math.min(100, S.saturation / 20 * 100)) + '%');
  }
  PE.vitals = { update: function (d) { if (!d) return; ['health', 'maxHealth', 'food', 'saturation'].forEach(function (k) { if (fin(d[k])) S[k] = d[k]; }); drawVitals(); } };

  var pend = {};
  var flush = PE.debounce(function () {
    var send = pend; pend = {};
    var data = { player: PE.player };
    Object.keys(send).forEach(function (k) { data[k] = send[k]; });
    PE.api.post('stats-set', data).then(function (r) {
      if (!r.ok) { PE.fail(r); loadStats(false); return; }
      PE.vitals.update(r);
    });
  }, 320);
  function edit(key, value) { lastEdit = Date.now(); pend[key] = value; flush(); }
  function setHealth(v) { if (!PE.canStats) return; S.health = Math.max(1, Math.min(S.maxHealth, Math.round(v))); if (S.saturation > S.food) S.saturation = S.food; drawVitals(); edit('health', S.health); }
  function setFood(v) { if (!PE.canStats) return; S.food = Math.max(0, Math.min(20, Math.round(v))); if (S.saturation > S.food) { S.saturation = S.food; edit('saturation', S.saturation); } drawVitals(); edit('food', S.food); }
  function setSat(v) { if (!PE.canStats) return; S.saturation = Math.max(0, Math.min(S.food, Math.round(v))); drawVitals(); edit('saturation', S.saturation); }

  // ------------------------------------------------------------------ loading
  function loadStats(rebuild) {
    return PE.api.get('stats', { player: PE.player }).then(function (d) {
      if (!d.ok) {
        if (box && !S.loaded) { PE.clear(box).append(h('div.pe-empty', h('div.pe-empty-art', ico('monitor_heart')), h('strong', { text: t(d.message || 'Failed') }))); }
        return;
      }
      S.loaded = true; S.health = d.health; S.maxHealth = d.maxHealth; S.food = d.food; S.saturation = d.saturation;
      S.attrs = d.attributes; S.groups = d.groups; S.presets = d.presets;
      if (box && (rebuild || !V.hearts)) buildVitals();
      drawVitals();
      if (attrPane && A.built) refreshCards();
    });
  }
  if (box) {
    loadStats(true);
    var poll = setInterval(function () {
      if (!box.isConnected) { clearInterval(poll); return; }   /* the page was left through soft navigation */
      if (!document.hidden && Date.now() - lastEdit > 3500 && !Object.keys(pend).length && !document.querySelector('.pe-overlay.is-in')) loadStats(false);
    }, 5000);
  }

  // ------------------------------------------------------------------ attributes
  var A = { built: false, cards: {}, group: 'combat', undo: null, busy: 0 };
  function showTab(name) {
    var attrs = name === 'attrs';
    PE.$$('.pe-tab[data-tab]').forEach(function (b) { b.classList.toggle('is-on', attrs); });
    PE.$$('.pe-tabgroup > a.pe-tab').forEach(function (a) { a.classList.toggle('is-dim', attrs); });
    var items = document.getElementById('pe-tab-items');
    if (items) items.hidden = attrs;
    if (attrPane) attrPane.hidden = !attrs;
    if (attrs) { if (!A.built) buildAttrs(); loadStats(false); }
    if (history.replaceState) history.replaceState(null, '', attrs ? '#attributes' : location.pathname + location.search);
  }
  PE.$$('.pe-tab[data-tab]').forEach(function (b) { b.addEventListener('click', function () { showTab('attrs'); }); });
  PE.$$('.pe-tabgroup > a.pe-tab').forEach(function (a) { a.addEventListener('click', function (e) { if (a.classList.contains('is-on')) return; if (!attrPane || attrPane.hidden) return; e.preventDefault(); showTab('items'); }); });
  if (attrPane && location.hash === '#attributes') showTab('attrs');

  function changedAttrs() { return S.attrs.filter(function (a) { return fin(a.default) && !eq(a.base, a.default); }); }

  function buildAttrs() {
    A.built = true;
    PE.clear(attrPane);
    A.head = h('div.pe-attr-head');
    A.undoBox = h('div.pe-undo', { hidden: true });
    A.tabs = h('div.pe-gtabs', { role: 'tablist', 'aria-label': t('Attribute groups') });
    A.list = h('div.pe-attr-grid');
    var presets = h('section.pe-card.pe-presets', h('div.pe-presets-head', h('div', h('h3', { text: t('Presets') }), h('span', { text: t('Set several values at once. You can undo every preset.') })), h('span.pe-grow'), A.resetAll = h('button.pe-btn.pe-btn-outline.pe-sm', { type: 'button', hidden: true, onclick: resetAll }, ico('restart_alt'), t('Reset all'))),
      h('div.pe-preset-row', S.presets.map(function (p) {
        return h('button.pe-preset', { type: 'button', disabled: !PE.canStats, title: t(p.desc), onclick: function () { applyPreset(p); } },
          h('span.pe-preset-ico', ico(p.icon)), h('strong', { text: t(p.name) }), h('small', { text: t(p.desc) }));
      })), A.undoBox);
    attrPane.append(presets, h('section.pe-card.pe-attrs', A.tabs, A.list));
    if (!PE.canStats) attrPane.insertBefore(h('div.pe-banner', ico('lock'), t('You can look at the values, but changing them needs the right to edit player stats.')), attrPane.firstChild);
    drawCards();
  }
  function groupOf(a) { return S.groups.some(function (g) { return g.id === a.group; }) ? a.group : 'other'; }
  function drawCards() {
    PE.clear(A.list); A.cards = {};
    S.attrs.forEach(function (a) { var c = card(a); A.cards[a.key] = c; A.list.appendChild(c.el); });
    drawTabs();
    showGroup(A.group);
  }
  function drawTabs() {
    PE.clear(A.tabs);
    var first = null;
    S.groups.forEach(function (g) {
      var list = S.attrs.filter(function (a) { return groupOf(a) === g.id; });
      if (!list.length) return;
      first = first || g.id;
      var dot = list.some(function (a) { return fin(a.default) && !eq(a.base, a.default); });
      A.tabs.appendChild(h('button.pe-gtab' + (A.group === g.id ? '.is-on' : ''), { type: 'button', role: 'tab', 'aria-selected': A.group === g.id ? 'true' : 'false', dataset: { g: g.id }, onclick: function () { showGroup(g.id); } },
        t(g.name), h('span.pe-gcount', { text: String(list.length) }), dot ? h('i.pe-gdot', { title: t('Changed') }) : null));
    });
    if (!S.attrs.some(function (a) { return groupOf(a) === A.group; }) && first) A.group = first;
    var n = changedAttrs().length;
    A.resetAll.hidden = n === 0;
    PE.clear(A.resetAll).append(ico('restart_alt'), t('Reset all ({0})', n));
  }
  function showGroup(id) {
    A.group = id;
    PE.$$('.pe-gtab', A.tabs).forEach(function (b) { var on = b.dataset.g === id; b.classList.toggle('is-on', on); b.setAttribute('aria-selected', on ? 'true' : 'false'); });
    S.attrs.forEach(function (a) { var c = A.cards[a.key]; if (c) c.el.hidden = groupOf(a) !== id; });
  }
  function refreshCards() {
    S.attrs.forEach(function (a) { var c = A.cards[a.key]; if (c && !c.busy && c.want == null) c.update(a); });
    drawTabs();
  }

  /** "attribute.modifier add_value 2.0" becomes "+2" with the full text as tooltip. */
  function modChip(m) {
    var parts = m.trim().split(/\s+/), amount = parseFloat(parts[parts.length - 1]), op = parts[parts.length - 2] || '', text;
    if (!fin(amount)) text = m;
    else if (/multiplied/.test(op)) text = '\u00d7' + PE.num(1 + amount, 3) + (op.indexOf('total') >= 0 ? '' : ' ' + t('of base'));
    else text = (amount >= 0 ? '+' : '') + PE.num(amount, 3);
    return h('span.pe-chip2', { title: m }, ico('extension'), text);
  }

  function card(a0) {
    var a = a0, c = { busy: false, want: null, again: false };
    var can = PE.canStats;
    var range = h('input', { type: 'range', 'aria-label': a.name, disabled: !can });
    var tick = h('i.pe-tick', { 'aria-hidden': 'true' });
    var num = h('input.pe-num', { type: 'number', step: 'any', 'aria-label': t('{0}, exact value', a.name), disabled: !can });
    var unit = h('span.pe-unit', { text: a.unit || '' });
    var dot = h('i.pe-cdot', { hidden: true, title: t('Different from the default') });
    var eff = h('span.pe-chip2', { hidden: true });
    var mods = h('div.pe-mods');
    var msg = h('span.pe-msg', { role: 'status' });
    var def = h('span.pe-def');
    var reset = h('button.pe-chip2.pe-resetchip', { type: 'button', hidden: true, disabled: !can, onclick: function () { want(a.default, true); } }, ico('restart_alt'), t('Reset'));
    var spin = h('span.pe-spin', { hidden: true });
    var el = h('article.pe-attr', { dataset: { key: a.key } },
      h('header', h('span.pe-attr-ico', ico(a.icon || 'tune')), h('div.pe-attr-title', h('h4', { text: t(a.name) }, dot), !a.known ? h('code', { text: a.key }) : null), h('span.pe-grow'), spin, eff),
      h('p.pe-attr-desc', { text: a.known ? t(a.desc) : t('This setting comes from your game version. Dash has no description for it yet.') }),
      a.note ? h('p.pe-attr-note', ico('info'), t(a.note)) : null,
      h('div.pe-attr-ctl', h('div.pe-slider', range, tick), h('div.pe-numwrap', num, unit)),
      h('footer', def, reset, h('span.pe-grow'), msg), mods);

    function bounds() {
      var lo = fin(a.softMin) ? a.softMin : Math.max(fin(a.min) ? a.min : 0, Math.min(0, a.default || 0, a.base));
      var hi = fin(a.softMax) ? a.softMax : Math.min(fin(a.max) ? a.max : 1e9, Math.max((fin(a.default) ? a.default : 1) * 3, a.base * 2, lo + 1));
      lo = Math.min(lo, a.base, fin(a.default) ? a.default : lo); hi = Math.max(hi, a.base, fin(a.default) ? a.default : hi);
      if (fin(a.min)) lo = Math.max(lo, a.min);
      if (fin(a.max)) hi = Math.min(hi, a.max);
      if (hi <= lo) hi = lo + 1;
      return [lo, hi];
    }
    function paint(value) {
      var b = bounds(), pct = (value - b[0]) / (b[1] - b[0]);
      range.min = String(b[0]); range.max = String(b[1]);
      range.step = fin(a.step) ? String(a.step) : String((b[1] - b[0]) / 200);
      range.value = String(value);
      var p = Math.max(0, Math.min(1, pct));
      range.parentNode.style.setProperty('--pct', (p * 100) + '%');
      if (fin(a.default)) range.parentNode.style.setProperty('--def', String(Math.max(0, Math.min(1, (a.default - b[0]) / (b[1] - b[0])))));
      tick.hidden = !fin(a.default);
      if (fin(a.min)) num.min = String(a.min); if (fin(a.max)) num.max = String(a.max);
      if (document.activeElement !== num) num.value = PE.num(value, 4);
      var changedNow = fin(a.default) && !eq(value, a.default);
      el.classList.toggle('is-changed', changedNow);
      dot.hidden = !changedNow; reset.hidden = !changedNow || !can;
    }
    function render() {
      paint(a.base);
      PE.clear(def).append(fin(a.default) ? t('Default {0}', PE.num(a.default, 4)) : t('Default unknown'));
      var shown = !eq(a.value, a.base);
      eff.hidden = !shown; PE.clear(eff).append(ico('functions'), t('Effective {0}', PE.num(a.value, 4)));
      PE.clear(mods).append((a.modifiers || []).map(modChip));
    }
    function say(text, bad) { msg.textContent = text ? t(text) : ''; msg.className = 'pe-msg' + (bad ? ' is-bad' : text ? ' is-ok' : ''); if (text) { clearTimeout(say.t); say.t = setTimeout(function () { msg.textContent = ''; msg.className = 'pe-msg'; }, bad ? 6000 : 1800); } }
    var send = PE.debounce(run, 380);
    function want(v, now) {
      if (!can || !fin(v)) return;
      if (fin(a.min)) v = Math.max(a.min, v);
      if (fin(a.max)) v = Math.min(a.max, v);
      c.want = v; paint(v);
      if (now) { send.cancel(); run(); } else send();
    }
    function run() {
      if (c.busy) { c.again = true; return; }
      var v = c.want; if (v == null) return;
      c.want = null; c.busy = true; spin.hidden = false; lastEdit = Date.now();
      PE.api.post('attributes', { player: PE.player, changes: a.key + '=' + v }).then(function (r) {
        c.busy = false; spin.hidden = true;
        if (r.ok) {
          var n = (r.attributes || [])[0];
          if (n) { Object.assign(a, { base: n.base, value: n.value, modifiers: n.modifiers }); var s = S.attrs.find(function (x) { return x.key === a.key; }); if (s) Object.assign(s, a); }
          render(); say(eq(a.base, v) ? 'Applied' : t('Applied: the game kept {0}', PE.num(a.base, 4)));
          PE.vitals.update(r); drawTabs(); A.undo = null; A.undoBox.hidden = true;
        } else { render(); say(r.message || 'Failed', true); el.classList.remove('is-shake'); void el.offsetWidth; el.classList.add('is-shake'); }
        if (c.want != null || c.again) { c.again = false; run(); }
      });
    }
    range.addEventListener('input', function () { var v = parseFloat(range.value); if (isNaN(v)) return; c.want = v; paintLive(v); send(); });
    function paintLive(v) { num.value = PE.num(v, 4); var b = bounds(); range.parentNode.style.setProperty('--pct', (Math.max(0, Math.min(1, (v - b[0]) / (b[1] - b[0]))) * 100) + '%'); var ch = fin(a.default) && !eq(v, a.default); el.classList.toggle('is-changed', ch); dot.hidden = !ch; reset.hidden = !ch || !can; }
    num.addEventListener('change', function () { var v = parseFloat(num.value); if (isNaN(v)) { render(); return; } want(v, true); });
    num.addEventListener('keydown', function (e) { if (e.key === 'Enter') num.dispatchEvent(new Event('change')); });
    c.el = el;
    c.update = function (n) { Object.assign(a, n); render(); };
    render();
    return c;
  }

  // ------------------------------------------------------------------ presets, reset all, undo
  function showUndo(text, undo, skipped) {
    A.undo = undo; PE.clear(A.undoBox); A.undoBox.hidden = false;
    A.undoBox.append(ico('check_circle'), h('span', { text: text + (skipped ? ' \u00b7 ' + t('{0} not available in this version', skipped) : '') }), h('span.pe-grow'),
      h('button.pe-textbtn', { type: 'button', onclick: function () {
        var u = A.undo; if (!u) return;
        PE.api.post('attributes', { player: PE.player, changes: u }).then(function (r) {
          if (!r.ok) { PE.fail(r); return; }
          applyBack(r); A.undo = null; A.undoBox.hidden = true; PE.toast('Undone');
        });
      } }, ico('undo'), t('Undo')));
  }
  function applyBack(r) {
    (r.attributes || []).forEach(function (n) { var s = S.attrs.find(function (x) { return x.key === n.key; }); if (s) Object.assign(s, n); var c = A.cards[n.key]; if (c) c.update(n); });
    PE.vitals.update(r); drawTabs();
  }
  function applyPreset(p) {
    PE.api.post('attributes', { player: PE.player, preset: p.id }).then(function (r) {
      if (!r.ok) { PE.fail(r); return; }
      applyBack(r); showUndo(t('{0} applied', t(p.name)), r.undo, r.skipped);
    });
  }
  function resetAll() {
    var list = changedAttrs();
    if (!list.length) return;
    PE.api.post('attributes', { player: PE.player, changes: list.map(function (a) { return a.key + '=' + a.default; }).join(',') }).then(function (r) {
      if (!r.ok) { PE.fail(r); return; }
      applyBack(r); showUndo(t('{0} values reset to the default', list.length), r.undo, 0);
    });
  }
})();
