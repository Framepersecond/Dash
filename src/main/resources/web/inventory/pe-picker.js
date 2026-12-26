/* Inventory page, item picker: search the game's real item list, choose an amount from the item's real stack size, customize
 * (name, lore, enchantments, unbreakable, stack size), see the game's own result, give. The same dialog sets a slot (mode "slot"). */
(function () {
  'use strict';
  var PE = window.PE;
  if (!PE) return;
  var h = PE.h, t = PE.t, ico = PE.ico;

  var CAT_NAMES = { all: 'All', blocks: 'Blocks', tools: 'Tools', armor: 'Armor', food: 'Food', redstone: 'Redstone', brewing: 'Brewing', materials: 'Materials', eggs: 'Spawn eggs', operator: 'Operator', misc: 'Other' };
  var COLORS = [['0', '#000000'], ['1', '#0000aa'], ['2', '#00aa00'], ['3', '#00aaaa'], ['4', '#aa0000'], ['5', '#aa00aa'], ['6', '#ffaa00'], ['7', '#aaaaaa'],
    ['8', '#555555'], ['9', '#5555ff'], ['a', '#55ff55'], ['b', '#55ffff'], ['c', '#ff5555'], ['d', '#ff55ff'], ['e', '#ffff55'], ['f', '#ffffff']];
  var DEFAULT_QUICK = ['diamond_sword', 'golden_apple', 'cooked_beef', 'torch', 'diamond', 'ender_pearl', 'elytra', 'tnt'];
  PE.limits = { maxGive: 3564 };

  function fmt(n) { return Number(n).toLocaleString(document.documentElement.lang || undefined); }
  var enchantCache = null;
  function enchantList() {
    if (!enchantCache) enchantCache = PE.api.get('enchants', {}).then(function (d) { return d.ok ? d.enchants : []; });
    return enchantCache;
  }

  // ------------------------------------------------------------------ recents and the quick row
  function recents() { return PE.store.get('recent', []); }
  function remember(it) {
    var list = recents().filter(function (x) { return x.id !== it.id; });
    list.unshift({ id: it.id, n: it.n, m: it.m, c: it.c, d: !!it.d });
    PE.store.set('recent', list.slice(0, 10));
    initQuick();
  }
  function initQuick() {
    var box = document.getElementById('pe-quick');
    if (!box) return;
    var list = recents();
    var draw = function (items, label) {
      PE.clear(box);
      if (!items.length) return;
      box.appendChild(h('span.pe-quick-label', { text: t(label) }));
      items.slice(0, 8).forEach(function (it) {
        box.appendChild(h('button.pe-quick-chip', { type: 'button', title: it.n, disabled: !PE.canGive, onclick: function () { PE.openPicker({ mode: 'give', preselect: it }); } },
          PE.itemIcon(it.id, it.c, 24), h('span', { text: it.n, 'data-i18n-skip': true })));
      });
    };
    if (list.length) { draw(list, 'Recent'); PE.hydrate(box); return; }
    PE.api.get('items', { ids: DEFAULT_QUICK.join(',') }).then(function (d) { if (d.ok) { draw(d.items, 'Quick give'); PE.hydrate(box); } });
  }

  // ------------------------------------------------------------------ the dialog
  PE.openPicker = function (o) {
    o = o || {};
    var slotMode = o.mode === 'slot';
    if (slotMode ? !PE.canEdit : !PE.canGive) return;
    var S = {
      q: '', cat: 'all', items: [], total: 0, catalog: 0, loading: false, seq: 0, sel: null, amount: 1, drop: false,
      name: '', lore: '', ench: {}, unsafe: false, unbreakable: false, stack: null, expert: '', prev: null, prevErr: '', prevSeq: 0, cap: -1, busy: false, result: null, categories: []
    };
    var R = {};
    var dlg = PE.overlay({ kind: 'dialog', label: slotMode ? 'Set item' : 'Give item' });
    var title = slotMode ? t('Set item in {0}', PE.slotLabel(o.slot)) : (PE.ender ? t('Fill the ender chest of {0}', PE.player) : t('Give items to {0}', PE.player));

    // ---- left pane: search, categories, results
    R.search = h('input.pe-search-in', { type: 'search', placeholder: t('Search items, e.g. sword, golden, shulker'), autocomplete: 'off', spellcheck: 'false', 'aria-label': t('Search items'), maxlength: '64' });
    R.clear = h('button.pe-icon-btn', { type: 'button', hidden: true, 'aria-label': t('Clear search'), onclick: function () { R.search.value = ''; S.q = ''; R.clear.hidden = true; search(); R.search.focus(); } }, ico('close'));
    R.cats = h('div.pe-chipbar', { role: 'tablist', 'aria-label': t('Categories') });
    R.grid = h('div.pe-pgrid', { role: 'listbox', 'aria-label': t('Items') });
    R.sentinel = h('div.pe-sentinel');
    R.count = h('span.pe-count');
    R.iconToggle = h('button.pe-textbtn', { type: 'button', onclick: function () { PE.setIcons(!PE.iconsOn()); iconLabel(); } });
    R.scroll = h('div.pe-pscroll', R.grid, R.sentinel);
    var left = h('section.pe-pane-pick', h('div.pe-search', ico('search'), R.search, R.clear), R.cats, R.scroll,
      h('div.pe-pfoot', R.count, h('span.pe-grow'), R.iconToggle));
    function iconLabel() { PE.clear(R.iconToggle).append(ico(PE.iconsOn() ? 'image' : 'grid_view'), t(PE.iconsOn() ? 'Game textures' : 'Simple tiles')); }
    iconLabel();

    // ---- right pane: the composer
    R.emptyBox = h('div.pe-compose-empty', h('div.pe-empty-art', ico('inventory_2')), h('strong', { text: t('Pick an item') }),
      h('span', { text: t('Choose one on the left. You can set the amount and customize it here.') }));
    R.iconBox = h('div.pe-big-ico');
    R.name = h('h3.pe-compose-name', { 'data-i18n-skip': true });
    R.sub = h('div.pe-compose-sub');
    R.tip = h('div.pe-tip', { hidden: true, 'data-i18n-skip': true });
    var head = h('header.pe-compose-head', R.iconBox, h('div.pe-compose-title', R.name, R.sub));

    // amount
    var maxAmount = function () { return slotMode ? Math.max(1, effectiveMax()) : PE.limits.maxGive; };
    R.stepper = PE.stepper({ value: 1, min: 1, max: PE.limits.maxGive, label: 'Amount', onChange: function (v) { S.amount = v; renderAmount(); } });
    R.chips = h('div.pe-chips-row');
    R.sum = h('div.pe-sum');
    R.dropBox = h('div.pe-field', { hidden: slotMode || PE.ender });
    var dropSeg = h('div.pe-seg2', { role: 'radiogroup', 'aria-label': t('If the inventory is full') });
    var dropA = h('button', { type: 'button', role: 'radio', onclick: function () { setDrop(false); } }, ico('block'), t('Keep what fits'));
    var dropB = h('button', { type: 'button', role: 'radio', onclick: function () { setDrop(true); } }, ico('arrow_downward'), t('Drop the rest'));
    dropSeg.append(dropA, dropB);
    R.dropNote = h('p.pe-note');
    R.dropBox.append(h('div.pe-label2', { text: t('If the inventory is full') }), dropSeg, R.dropNote);
    function setDrop(v) { S.drop = v; renderAmount(); }
    var amountSec = h('section.pe-sec', h('div.pe-label2', { text: t('Amount') }), R.stepper.el, R.chips, R.sum, R.dropBox);

    // customize
    var nameIn = h('input.pe-in', { type: 'text', maxlength: '200', placeholder: t('Custom name, for example &6Excalibur'), autocomplete: 'off', spellcheck: 'false', 'aria-label': t('Custom name') });
    var loreIn = h('textarea.pe-in', { rows: '3', placeholder: t('One lore line per row. Use & codes for colors.'), spellcheck: 'false', 'aria-label': t('Lore') });
    nameIn.addEventListener('input', function () { S.name = nameIn.value; changed(); });
    loreIn.addEventListener('input', function () { S.lore = loreIn.value; changed(); });
    function fmtBar(input) {
      var bar = h('div.pe-fmt', { role: 'group', 'aria-label': t('Text formatting') });
      function put(code) {
        var s = input.selectionStart, e = input.selectionEnd, v = input.value, sel = v.slice(s, e), ins = sel ? code + sel + '&r' : code;
        input.value = v.slice(0, s) + ins + v.slice(e);
        var pos = s + ins.length - (sel ? 2 : 0);
        input.focus(); input.setSelectionRange(pos, pos); input.dispatchEvent(new Event('input'));
      }
      COLORS.forEach(function (c) { bar.appendChild(h('button.pe-dot', { type: 'button', style: { '--c': c[1] }, title: '&' + c[0], 'aria-label': t('Color {0}', '&' + c[0]), onclick: function () { put('&' + c[0]); } })); });
      [['l', 'format_bold', 'Bold'], ['o', 'format_italic', 'Italic'], ['n', 'format_underlined', 'Underline'], ['m', 'format_strikethrough', 'Strikethrough'], ['r', 'format_clear', 'Reset formatting']].forEach(function (f) {
        bar.appendChild(h('button.pe-fmt-btn', { type: 'button', title: t(f[2]), 'aria-label': t(f[2]), onclick: function () { put('&' + f[0]); } }, ico(f[1])));
      });
      return bar;
    }
    // enchantments
    R.enchRows = h('div.pe-ench');
    R.enchIn = h('input.pe-in', { type: 'text', placeholder: t('Add an enchantment…'), autocomplete: 'off', spellcheck: 'false', 'aria-label': t('Add an enchantment'), role: 'combobox', 'aria-expanded': 'false' });
    R.combo = h('ul.pe-combo', { role: 'listbox', hidden: true });
    R.unsafe = PE.toggle({ label: 'Allow levels above the normal maximum', onChange: function (v) { S.unsafe = v; if (!v) clampEnchants(); drawEnch(); changed(); } });
    R.unbreakable = PE.toggle({ label: 'Unbreakable', onChange: function (v) { S.unbreakable = v; changed(); } });
    R.unbreakNote = h('p.pe-note', { text: t('Never loses durability.') });
    R.stackIn = h('input', { type: 'range', min: '1', max: '99', step: '1', value: '64', 'aria-label': t('Stack size') });
    R.stackVal = h('output.pe-stack-val');
    R.stackReset = h('button.pe-textbtn', { type: 'button', hidden: true, onclick: function () { S.stack = null; syncStack(); changed(); } }, t('Use the normal size'));
    R.stackNote = h('p.pe-note');
    R.stackIn.addEventListener('input', function () { var n = +R.stackIn.value; S.stack = n === normalMax() ? null : n; syncStack(); changed(); });
    var customize = h('details.pe-acc', h('summary', ico('palette'), h('span.pe-acc-title', { text: t('Customize') }), R.custSum = h('span.pe-acc-sum'), ico('expand_more', 'pe-acc-chev')),
      h('div.pe-acc-body',
        h('label.pe-field', h('span.pe-label2', { text: t('Name') }), nameIn, fmtBar(nameIn)),
        h('label.pe-field', h('span.pe-label2', { text: t('Lore') }), loreIn, fmtBar(loreIn)),
        h('div.pe-field', h('span.pe-label2', { text: t('Enchantments') }), R.enchRows, h('div.pe-combo-wrap', R.enchIn, R.combo), R.unsafe.el),
        h('div.pe-field', R.unbreakable.el, R.unbreakNote),
        h('div.pe-field', h('span.pe-label2', { text: t('Stack size') }), h('div.pe-slider-row', R.stackSlider = h('div.pe-slider', R.stackIn, R.stackTick = h('i.pe-tick', { 'aria-hidden': 'true' })), R.stackVal), R.stackReset, R.stackNote)));

    // advanced
    R.spec = h('pre.pe-spec', { text: '' });
    R.expert = h('textarea.pe-in.pe-mono', { rows: '3', placeholder: 'minecraft:diamond_sword[damage=100]', spellcheck: 'false', autocomplete: 'off', 'aria-label': t('Your own item syntax') });
    R.expert.addEventListener('input', function () { S.expert = R.expert.value.trim(); changed(); });
    var advanced = h('details.pe-acc', h('summary', ico('code'), h('span.pe-acc-title', { text: t('Advanced') }), ico('expand_more', 'pe-acc-chev')),
      h('div.pe-acc-body',
        h('div.pe-field', h('span.pe-label2', { text: t('What the game builds') }), R.spec,
          h('button.pe-textbtn', { type: 'button', onclick: function () { PE.copy(R.spec.textContent); } }, ico('content_copy'), t('Copy'))),
        h('label.pe-field', h('span.pe-label2', { text: t('Your own item syntax') }), R.expert,
          h('p.pe-note', { text: t('Replaces the item above, for example minecraft:dirt[max_stack_size=99]. The game checks it. The fields above still apply on top.') }))));

    R.err = h('div.pe-error', { hidden: true, role: 'alert' });
    R.result = h('div.pe-result', { hidden: true, role: 'status' });
    R.go = h('button.pe-btn.pe-btn-filled.pe-go', { type: 'button', disabled: true, onclick: submit });
    R.busy = h('span.pe-spin', { hidden: true });
    var foot = h('footer.pe-compose-foot', R.result, R.err, h('div.pe-foot-row', h('span.pe-foot-sum'), R.go));
    R.footSum = PE.$('.pe-foot-sum', foot);
    R.body = h('div.pe-compose-body', { hidden: true }, head, R.tip, amountSec, customize, advanced);
    var right = h('section.pe-pane-compose', h('div.pe-compose-scroll', R.emptyBox, R.body), foot);
    var back = h('button.pe-icon-btn.pe-back', { type: 'button', 'aria-label': t('Back to the list'), onclick: function () { dlg.el.classList.remove('is-compose'); } }, ico('arrow_back'));
    var closeBtn = h('button.pe-icon-btn', { type: 'button', 'aria-label': t('Close'), onclick: function () { dlg.close(); } }, ico('close'));
    dlg.el.append(h('header.pe-dlg-head', back, h('h2', { text: title }), h('span.pe-grow'), closeBtn), h('div.pe-dlg-body', left, right));

    // ------------------------------------------------------------------ search
    var searchSeq = 0;
    function search(more) {
      var seq = ++searchSeq, offset = more ? S.items.length : 0;
      if (!more) { S.items = []; PE.clear(R.grid); for (var i = 0; i < 12; i++) R.grid.appendChild(h('div.pe-tile.pe-skel')); }
      S.loading = true;
      PE.api.get('items', { q: S.q, cat: S.cat, offset: offset, limit: 60 }).then(function (d) {
        if (seq !== searchSeq) return;
        S.loading = false;
        if (!d.ok) { PE.clear(R.grid); R.grid.appendChild(emptyState('error', d.message || 'Failed', '')); return; }
        if (d.maxGive) PE.limits.maxGive = d.maxGive;
        S.total = d.total; S.catalog = d.catalog; S.categories = d.categories || S.categories;
        S.items = more ? S.items.concat(d.items) : d.items;
        if (!R.cats.firstChild) drawCats();
        drawResults(more);
      });
    }
    function emptyState(icon, titleText, text) {
      return h('div.pe-empty', h('div.pe-empty-art', ico(icon)), h('strong', { text: t(titleText) }), text ? h('span', { text: t(text) }) : null);
    }
    function drawCats() {
      PE.clear(R.cats);
      S.categories.forEach(function (c) {
        var on = c === S.cat;
        R.cats.appendChild(h('button.pe-fchip' + (on ? '.is-on' : ''), { type: 'button', role: 'tab', 'aria-selected': on ? 'true' : 'false', dataset: { cat: c }, onclick: function () { S.cat = c; drawCats(); search(); } },
          ico(on ? 'check' : PE.catIcons[c] || 'category'), t(CAT_NAMES[c] || c)));
      });
    }
    function drawResults(more) {
      if (!more) PE.clear(R.grid);
      var start = more ? R.grid.children.length : 0;
      if (!S.items.length) {
        R.grid.appendChild(emptyState('search_off', 'No item found', S.q ? 'Try a shorter word or another category.' : 'Nothing in this category.'));
      }
      S.items.slice(start).forEach(function (it) {
        var on = S.sel && S.sel.id === it.id;
        var tile = h('button.pe-tile' + (on ? '.is-sel' : ''), { type: 'button', role: 'option', 'aria-selected': on ? 'true' : 'false', dataset: { id: it.id }, title: it.n + ' \u00b7 ' + it.id, onclick: function () { select(it); } },
          PE.itemIcon(it.id, it.c, 40), h('span.pe-tile-name', { text: it.n, 'data-i18n-skip': true }));
        R.grid.appendChild(tile);
      });
      PE.clear(R.count).append(S.q || S.cat !== 'all' ? (S.total === 1 ? t('1 result') : t('{0} results', fmt(S.total))) : t('{0} items in this game', fmt(S.catalog || S.total)));
    }
    var onSearch = PE.debounce(function () { S.q = R.search.value.trim(); R.clear.hidden = !R.search.value; search(); }, 180);
    R.search.addEventListener('input', onSearch);
    R.search.addEventListener('keydown', function (e) {
      if (e.key === 'ArrowDown') { var f = R.grid.querySelector('.pe-tile:not(.pe-skel)'); if (f) { e.preventDefault(); f.focus(); } }
      else if (e.key === 'Enter') { var first = R.grid.querySelector('.pe-tile:not(.pe-skel)'); if (first) { e.preventDefault(); first.click(); } }
    });
    R.grid.addEventListener('keydown', function (e) {
      var tiles = PE.$$('.pe-tile:not(.pe-skel)', R.grid), i = tiles.indexOf(document.activeElement);
      if (i < 0) return;
      var cols = getComputedStyle(R.grid).gridTemplateColumns.split(' ').length, to = -1;
      if (e.key === 'ArrowRight') to = i + 1; else if (e.key === 'ArrowLeft') to = i - 1; else if (e.key === 'ArrowDown') to = i + cols; else if (e.key === 'ArrowUp') to = i - cols;
      else return;
      e.preventDefault();
      if (to < 0) { R.search.focus(); return; }
      if (tiles[Math.min(to, tiles.length - 1)]) tiles[Math.min(to, tiles.length - 1)].focus();
    });
    if (window.IntersectionObserver) {
      new IntersectionObserver(function (es) { if (es[0].isIntersecting && !S.loading && S.items.length && S.items.length < S.total) search(true); }, { root: R.scroll, rootMargin: '200px' }).observe(R.sentinel);
    }

    // ------------------------------------------------------------------ choosing and customizing
    function normalMax() { return S.sel ? (S.sel.m || 64) : (S.prev ? S.prev.maxStack : 64); }
    function effectiveMax() { return S.stack || (S.prev && !S.stack ? S.prev.maxStack : normalMax()); }
    function damageable() { return S.prev ? !!S.prev.damageable : !!(S.sel && S.sel.d); }
    function select(it) {
      var changedItem = !S.sel || S.sel.id !== it.id;
      S.sel = it;
      if (changedItem) {
        S.name = ''; S.lore = ''; S.ench = {}; S.unsafe = false; S.unbreakable = false; S.stack = null; S.expert = ''; S.prev = null; S.prevErr = ''; S.result = null; S.amount = 1;
        nameIn.value = ''; loreIn.value = ''; R.expert.value = ''; R.unsafe.set(false); R.unbreakable.set(false); drawEnch();
      }
      PE.$$('.pe-tile', R.grid).forEach(function (x) { var on = x.dataset.id === it.id; x.classList.toggle('is-sel', on); x.setAttribute('aria-selected', on ? 'true' : 'false'); });
      dlg.el.classList.add('is-compose');
      R.emptyBox.hidden = true; R.body.hidden = false;
      syncStack(); renderHead(); renderAmount(); renderResult();
      changed(true);
    }
    function clampEnchants() {
      enchantList().then(function (list) {
        Object.keys(S.ench).forEach(function (id) { var e = list.find(function (x) { return x.id === id; }); if (e && S.ench[id] > e.m) S.ench[id] = e.m; });
        drawEnch(); changed();
      });
    }
    function drawEnch() {
      enchantList().then(function (list) {
        PE.clear(R.enchRows);
        Object.keys(S.ench).forEach(function (id) {
          var e = list.find(function (x) { return x.id === id; }) || { id: id, n: id, m: 5 };
          var st = PE.stepper({ value: S.ench[id], min: 1, max: S.unsafe ? 255 : e.m, label: e.n, onChange: function (v) { S.ench[id] = v; badge.hidden = v <= e.m; changed(); } });
          var badge = h('span.pe-badge-warn', { text: t('above the normal maximum'), hidden: S.ench[id] <= e.m });
          R.enchRows.appendChild(h('div.pe-ench-row', h('div.pe-ench-name', h('strong', { text: e.n }), h('small', { text: t('normal maximum {0}', PE.roman(e.m)) }), badge), st.el,
            h('button.pe-icon-btn', { type: 'button', 'aria-label': t('Remove {0}', e.n), onclick: function () { delete S.ench[id]; drawEnch(); changed(); } }, ico('close'))));
        });
      });
    }
    function comboList() {
      var q = R.enchIn.value.trim().toLowerCase();
      enchantList().then(function (list) {
        var rows = list.filter(function (e) { return !S.ench[e.id] && (!q || e.n.toLowerCase().indexOf(q) >= 0 || e.id.indexOf(q) >= 0); }).slice(0, 9);
        PE.clear(R.combo);
        rows.forEach(function (e) {
          R.combo.appendChild(h('li', { role: 'option' }, h('button', { type: 'button', onmousedown: function (ev) { ev.preventDefault(); },
            onclick: function () { S.ench[e.id] = e.m; R.enchIn.value = ''; R.combo.hidden = true; R.enchIn.setAttribute('aria-expanded', 'false'); drawEnch(); changed(); } },
            h('span', { text: e.n }), h('small', { text: t('up to {0}', PE.roman(e.m)) }))));
        });
        R.combo.hidden = !rows.length; R.enchIn.setAttribute('aria-expanded', rows.length ? 'true' : 'false');
      });
    }
    R.enchIn.addEventListener('input', comboList);
    R.enchIn.addEventListener('focus', comboList);
    R.enchIn.addEventListener('blur', function () { setTimeout(function () { R.combo.hidden = true; R.enchIn.setAttribute('aria-expanded', 'false'); }, 120); });
    R.enchIn.addEventListener('keydown', function (e) { if (e.key === 'Escape' && !R.combo.hidden) { e.stopPropagation(); R.combo.hidden = true; } });

    function syncStack() {
      var normal = normalMax(), dmg = damageable(), v = S.stack || normal;
      R.stackIn.value = String(v); R.stackIn.disabled = dmg;
      R.stackSlider.style.setProperty('--pct', ((v - 1) / 98 * 100) + '%'); R.stackSlider.style.setProperty('--def', String((normal - 1) / 98));
      PE.clear(R.stackVal).append(String(v));
      R.stackReset.hidden = !S.stack;
      PE.clear(R.stackNote).append(dmg ? t('Items with durability always stay at 1 per slot.')
        : t('How many of this item fit in one slot, from 1 to 99. Normally {0}. Only this item gets the new size.', normal));
    }

    // ---- the preview: the game builds the item and reports back
    var schedule = PE.debounce(preview, 230);
    function changed(now) { S.result = null; renderResult(); renderCustomSummary(); if (now) preview(); else schedule(); renderAmount(); }
    function draft() {
      if (!S.sel && !S.expert) return null;
      var d = { player: PE.player, target: PE.ender ? 'ender' : 'inventory' };
      if (S.expert) d.spec = S.expert; else d.id = S.sel.id;
      if (S.name) d.name = S.name;
      if (S.lore.trim()) d.lore = S.lore;
      var ench = Object.keys(S.ench).map(function (k) { return k + '=' + S.ench[k]; }).join(',');
      if (ench) { d.ench = ench; if (S.unsafe) d.unsafe = '1'; }
      if (S.unbreakable) d.unbreakable = '1';
      if (S.stack) d.stack = String(S.stack);
      return d;
    }
    function preview() {
      var d = draft();
      if (!d) return;
      var seq = ++S.prevSeq;
      R.go.classList.add('is-wait');
      PE.api.post('preview', d).then(function (r) {
        if (seq !== S.prevSeq) return;
        R.go.classList.remove('is-wait');
        if (r.ok) { S.prev = r; S.prevErr = ''; S.cap = typeof r.capacity === 'number' ? r.capacity : -1; if (S.expert && !S.sel) S.sel = { id: r.id, n: r.name, m: r.maxStack, c: 'misc', d: r.damageable }; }
        else { S.prev = null; S.prevErr = r.message || 'Failed'; S.cap = -1; }
        renderHead(); renderTip(); renderAmount(); syncStack(); renderSpec(); renderErr();
      });
    }
    function renderHead() {
      var it = S.sel;
      if (!it) { R.emptyBox.hidden = false; R.body.hidden = true; return; }
      R.emptyBox.hidden = true; R.body.hidden = false;
      var id = S.prev ? S.prev.id : it.id;
      if (!R.iconBox.firstChild || R.iconBox.dataset.id !== id) { PE.clear(R.iconBox).append(PE.itemIcon(id, it.c, 76)); R.iconBox.dataset.id = id; }
      PE.clear(R.name);
      if (S.prev && S.prev.nameRuns && S.prev.nameRuns.length) R.name.appendChild(PE.rich(S.prev.nameRuns, false)); else R.name.append(S.prev ? S.prev.name : it.n);
      PE.clear(R.sub).append(h('code', { text: id }), h('span.pe-chip2', ico('stacks'), t('stacks to {0}', effectiveMax())));
    }
    function renderTip() {
      var p = S.prev;
      if (!p || (!(p.nameRuns || []).length && !(p.loreRuns || []).length && !(p.enchants || []).length)) { R.tip.hidden = true; return; }
      R.tip.hidden = false; PE.clear(R.tip);
      R.tip.appendChild(h('div.pe-tip-name', p.nameRuns && p.nameRuns.length ? PE.rich(p.nameRuns, false) : p.name));
      (p.enchants || []).forEach(function (e) { R.tip.appendChild(h('div.pe-tip-line.pe-tip-ench', { text: e.name + (e.level > 1 || e.level === 1 ? ' ' + PE.roman(e.level) : '') })); });
      (p.loreRuns || []).forEach(function (l) { R.tip.appendChild(h('div.pe-tip-line.pe-tip-lore', PE.rich(l.length ? l : [{ t: ' ' }], true))); });
    }
    function renderSpec() {
      PE.clear(R.spec).append(S.prev ? S.prev.spec : t('Pick an item first.'));
    }
    function renderErr() {
      R.err.hidden = !S.prevErr; PE.clear(R.err);
      if (S.prevErr) R.err.append(ico('error'), t(S.prevErr));
      renderFoot();
    }
    function renderCustomSummary() {
      var bits = [];
      if (S.name) bits.push(t('name'));
      if (S.lore.trim()) bits.push(t('lore'));
      var n = Object.keys(S.ench).length;
      if (n) bits.push(n === 1 ? t('1 enchantment') : t('{0} enchantments', n));
      if (S.unbreakable) bits.push(t('unbreakable'));
      if (S.stack) bits.push(t('stack {0}', S.stack));
      PE.clear(R.custSum).append(bits.join(' \u00b7 '));
    }

    // ---- amount, chips, summary
    function renderAmount() {
      if (!S.sel) return;
      var max = effectiveMax(), cap = slotMode ? -1 : S.cap, limit = maxAmount();
      R.stepper.setMax(limit);
      if (S.amount > limit) S.amount = limit;
      R.stepper.set(S.amount, true);
      var chips = [];
      var put = function (v, label) { if (v >= 1 && v <= limit && !chips.some(function (c) { return c.v === v; })) chips.push({ v: v, l: label || fmt(v) }); };
      put(1);
      if (max >= 16) put(16);
      if (max >= 32) put(32);
      if (max > 1) put(max, slotMode ? t('Full stack ({0})', max) : t('1 stack ({0})', max));
      if (!slotMode && max > 1) put(max * 9, t('{0} stacks', 9));
      if (!slotMode && cap > 0) put(Math.min(cap, PE.limits.maxGive), PE.ender ? t('Fill ender chest ({0})', fmt(cap)) : t('Fill inventory ({0})', fmt(cap)));
      PE.clear(R.chips);
      chips.forEach(function (c) {
        R.chips.appendChild(h('button.pe-fchip' + (S.amount === c.v ? '.is-on' : ''), { type: 'button', onclick: function () { S.amount = c.v; S.result = null; renderResult(); renderAmount(); } }, c.l));
      });
      // what the amount means
      var parts = [];
      if (max > 1 && S.amount > max) {
        var full = Math.floor(S.amount / max), rest = S.amount % max;
        parts.push(rest ? t('{0} full stacks and {1} more', fmt(full), rest) : t('{0} full stacks', fmt(full)));
      } else if (!slotMode) parts.push(S.amount === 1 ? t('One item') : t('{0} items', fmt(S.amount)));
      PE.clear(R.sum).append(parts.join(' '));
      if (cap >= 0 && S.amount > cap) {
        var extra = S.amount - cap;
        R.sum.append(h('span.pe-sum-warn', ico('warning'), S.drop && !PE.ender ? t('{0} will be dropped at the feet.', fmt(extra)) : (cap <= 0 ? t('There is no free space. {0} will not be given.', fmt(extra)) : t('Only {0} fit. {1} will not be given.', fmt(cap), fmt(extra)))));
      }
      dropA.setAttribute('aria-checked', S.drop ? 'false' : 'true'); dropB.setAttribute('aria-checked', S.drop ? 'true' : 'false');
      dropA.classList.toggle('is-on', !S.drop); dropB.classList.toggle('is-on', S.drop);
      PE.clear(R.dropNote).append(S.drop ? t('What does not fit falls at the player\'s feet, where anyone nearby can pick it up.') : t('What does not fit is not given. Nothing is lost or dropped.'));
      renderFoot();
    }
    function renderFoot() {
      var name = S.prev ? S.prev.name : S.sel ? S.sel.n : '';
      var ok = !!S.prev && !S.prevErr && !S.busy;
      R.go.disabled = !ok;
      PE.clear(R.go).append(ico(slotMode ? 'swap_horiz' : 'redeem'), slotMode ? t('Set slot') : S.sel ? t('Give {0}', fmt(S.amount)) : t('Give'));
      PE.clear(R.footSum).append(S.sel ? PE.itemIcon(S.sel.id, S.sel.c, 24) : '', h('span', { text: name ? (slotMode ? name + ' \u00d7 ' + S.amount : name + ' \u2192 ' + PE.player) : '', 'data-i18n-skip': true }));
    }
    function renderResult() {
      var r = S.result;
      R.result.hidden = !r; PE.clear(R.result);
      if (!r) return;
      var warn = r.notGiven > 0 || !r.ok;
      R.result.className = 'pe-result ' + (!r.ok ? 'is-bad' : warn ? 'is-warn' : 'is-ok');
      var name = S.prev ? S.prev.name : '';
      var bits = [];
      if (r.given > 0) bits.push(t('Given {0} \u00d7 {1}', fmt(r.given), name));
      if (r.dropped > 0) bits.push(t('{0} dropped at the feet', fmt(r.dropped)));
      if (r.notGiven > 0) bits.push(t('{0} did not fit', fmt(r.notGiven)));
      if (!r.ok && !bits.length) bits.push(t(r.message || 'Failed'));
      R.result.append(ico(!r.ok ? 'error' : warn ? 'warning' : 'check_circle'), h('span', { text: bits.join(' \u00b7 ') }));
      if (r.notGiven > 0 && !PE.ender) {
        R.result.append(h('button.pe-textbtn', { type: 'button', onclick: function () { giveAgain(r.notGiven); } }, t('Drop the other {0} instead', fmt(r.notGiven))));
      }
    }

    // ---- sending
    function submit() {
      var d = draft();
      if (!d || S.busy) return;
      S.busy = true; R.go.disabled = true; R.go.classList.add('is-wait');
      if (slotMode) {
        d.slot = o.slot; d.op = 'set'; d.amount = String(S.amount);
        PE.api.post('slot', d).then(function (r) {
          S.busy = false; R.go.classList.remove('is-wait'); renderFoot();
          if (!r.ok) { S.result = { ok: false, message: r.message, given: 0, dropped: 0, notGiven: 0 }; renderResult(); return; }
          PE.toast(r.message || 'Item set.'); if (S.sel) remember(S.sel);
          PE.refreshSlots(); dlg.close(true); if (o.onDone) o.onDone(o.slot);
        });
        return;
      }
      d.amount = String(S.amount);
      if (S.drop && !PE.ender) d.drop = '1';
      send(d);
    }
    function send(d) {
      PE.api.post('give', d).then(function (r) {
        S.busy = false; R.go.classList.remove('is-wait');
        S.result = { ok: !!r.ok, message: r.message, given: r.given || 0, dropped: r.dropped || 0, notGiven: r.notGiven || 0 };
        renderResult(); renderFoot();
        if (r.ok) { if (S.sel) remember(S.sel); PE.refreshSlots(); preview(); }
        else if (!(r.notGiven > 0)) PE.fail(r);   // "did not fit" is shown in the result card, not as an error toast
      });
    }
    function giveAgain(n) {
      var d = draft();
      if (!d) return;
      d.amount = String(n); d.drop = '1'; S.busy = true; R.go.disabled = true;
      send(d);
    }

    // ------------------------------------------------------------------ start
    renderFoot();
    search();
    if (o.preselect) select(o.preselect);
    else setTimeout(function () { R.search.focus({ preventScroll: true }); }, 60);
    PE.hydrate(dlg.el);
    return dlg;
  };

  var open = document.getElementById('pe-give-open');
  if (open) open.addEventListener('click', function () { PE.openPicker({ mode: 'give' }); });
  initQuick();
})();
