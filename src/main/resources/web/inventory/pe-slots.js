/* Inventory page, slots: click a slot to open the side sheet (big icon, the item as the game shows it, enchantments, amount,
 * clear, replace through the picker); drag a slot onto another one to swap them. */
(function () {
  'use strict';
  var PE = window.PE;
  var grid = document.getElementById('pe-slots');
  if (!PE || !grid) return;
  var h = PE.h, t = PE.t, ico = PE.ico;
  var sheet = null, current = null, loadSeq = 0;

  function fmt(n) { return Number(n).toLocaleString(document.documentElement.lang || undefined); }

  function select(id) {
    PE.$$('.inv-slot.is-sel', grid).forEach(function (x) { x.classList.remove('is-sel'); });
    var cell = id && PE.$('.inv-slot[data-slot="' + id + '"]', grid);
    if (cell) cell.classList.add('is-sel');
  }

  function openSlot(id, cat, filled) {
    var empty = !filled && !PE.$('.inv-slot[data-slot="' + id + '"].has-item', grid);
    // after the picker filled an empty slot the grid refreshes in the background: open the sheet without asking the grid again
    if (empty && PE.canEdit) { select(id); PE.openPicker({ mode: 'slot', slot: id, onDone: function () { openSlot(id, undefined, true); } }); return; }
    current = id; select(id);
    if (!sheet) {
      sheet = PE.overlay({ kind: 'sheet', label: 'Slot details', onClose: function () { sheet = null; current = null; select(null); } });
    }
    load(id, cat);
  }

  function load(id, cat) {
    var seq = ++loadSeq, body = PE.clear(sheet.el);
    body.append(head(id), h('div.pe-sheet-body', h('div.pe-skel', { style: 'height:96px;border-radius:24px' }), h('div.pe-skel', { style: 'height:140px;margin-top:12px' })));
    PE.api.get('item', { player: PE.player, slot: id }).then(function (d) {
      if (seq !== loadSeq || !sheet) return;
      PE.clear(sheet.el).append(head(id), h('div.pe-sheet-body', d.ok ? detail(id, d.item, cat) : h('div.pe-error', ico('error'), t(d.message || 'Failed'))));
      PE.hydrate(sheet.el);
      if (window.__dashTranslate) window.__dashTranslate();
    });
  }

  function head(id) {
    return h('header.pe-sheet-head', h('div', h('small', { text: t('Slot') }), h('h2', { text: PE.slotLabel(id) })), h('span.pe-grow'),
      h('button.pe-icon-btn', { type: 'button', 'aria-label': t('Close'), onclick: function () { sheet.close(); } }, ico('close')));
  }

  function detail(id, it, cat) {
    var box = h('div.pe-sheet-col');
    if (it.empty) {
      box.append(h('div.pe-empty', h('div.pe-empty-art', ico('inventory_2')), h('strong', { text: t('This slot is empty.') })));
      return box;
    }
    var category = cat || (PE.$('.inv-slot[data-slot="' + id + '"]', grid) || { dataset: {} }).dataset.cat || 'misc';
    var named = it.nameRuns && it.nameRuns.length;
    var amount = it.amount;
    // hero: icon, name, id
    var badge = h('b.pe-hero-count', { text: amount > 1 ? String(amount) : '' });
    box.append(h('div.pe-sheet-hero', h('div.pe-big-ico.pe-big-ico-lg', PE.itemIcon(it.id, category, 88), badge),
      h('div.pe-compose-title', h('h3.pe-compose-name', { 'data-i18n-skip': true }, named ? PE.rich(it.nameRuns, true) : it.name),
        h('div.pe-compose-sub', h('code', { text: it.id }), h('button.pe-icon-btn.pe-mini', { type: 'button', 'aria-label': t('Copy the id'), onclick: function () { PE.copy(it.id); } }, ico('content_copy'))))));
    // chips
    var chips = h('div.pe-chips-row');
    chips.append(h('span.pe-chip2', ico('stacks'), t('stacks to {0}', it.maxStack)));
    if (it.unbreakable) chips.append(h('span.pe-chip2.is-t', ico('shield'), t('Unbreakable')));
    if (named) chips.append(h('span.pe-chip2', ico('edit'), t('Renamed')));
    box.append(chips);
    // the item as the game shows it
    if (named || (it.loreRuns || []).length || (it.enchants || []).length) {
      var tip = h('div.pe-tip', { 'data-i18n-skip': true }, h('div.pe-tip-name', named ? PE.rich(it.nameRuns, true) : it.name));
      (it.enchants || []).forEach(function (e) { tip.append(h('div.pe-tip-line.pe-tip-ench', { text: e.name + ' ' + PE.roman(e.level) })); });
      (it.loreRuns || []).forEach(function (l) { tip.append(h('div.pe-tip-line.pe-tip-lore', PE.rich(l.length ? l : [{ t: ' ' }], true))); });
      box.append(tip);
    }
    if (it.maxDamage > 0) {
      var left = it.maxDamage - it.damage, pct = Math.max(0, Math.min(100, left / it.maxDamage * 100));
      box.append(h('div.pe-field', h('div.pe-label2', { text: t('Durability') }),
        h('div.pe-bar', { style: { '--pct': pct + '%' }, class: pct > 50 ? 'is-ok' : pct > 20 ? 'is-warn' : 'is-bad' }, h('i')),
        h('small.pe-bar-text', { text: fmt(left) + ' / ' + fmt(it.maxDamage) })));
    }
    // amount
    if (PE.canEdit && it.maxStack > 1) {
      var save = PE.debounce(function (v) {
        status.textContent = t('Saving…');
        PE.api.post('slot', { player: PE.player, slot: id, op: 'amount', amount: String(v) }).then(function (r) {
          if (r.ok) { amount = v; status.textContent = t('Saved'); PE.refreshSlots(); }
          else { status.textContent = ''; PE.fail(r); st.set(amount, true); badge.textContent = amount > 1 ? String(amount) : ''; chipRow(); }
        });
      }, 450);
      var status = h('span.pe-status');
      var st = PE.stepper({ value: amount, min: 1, max: it.maxStack, label: 'Amount', onChange: function (v) { badge.textContent = v > 1 ? String(v) : ''; chipRow(); save(v); } });
      var chipsBox = h('div.pe-chips-row');
      var chipRow = function () {
        PE.clear(chipsBox);
        var vals = [1]; if (it.maxStack >= 4) vals.push(Math.floor(it.maxStack / 2)); vals.push(it.maxStack);
        vals.filter(function (v, i, a) { return a.indexOf(v) === i; }).forEach(function (v) {
          chipsBox.append(h('button.pe-fchip' + (st.get() === v ? '.is-on' : ''), { type: 'button', onclick: function () { st.set(v); } }, v === it.maxStack ? t('Full stack ({0})', v) : String(v)));
        });
      };
      chipRow();
      box.append(h('section.pe-sec', h('div.pe-label2', { text: t('Amount') }), h('div.pe-row', st.el, status), chipsBox));
    }
    // actions
    if (PE.canEdit) {
      var clear = h('button.pe-btn.pe-btn-danger', { type: 'button' }, ico('delete'), t('Clear slot')), armed = 0;
      clear.addEventListener('click', function () {
        if (!armed) {
          armed = setTimeout(function () { armed = 0; PE.clear(clear).append(ico('delete'), t('Clear slot')); clear.classList.remove('is-armed'); }, 3200);
          PE.clear(clear).append(ico('warning'), t('Really clear?')); clear.classList.add('is-armed'); return;
        }
        clearTimeout(armed); clear.disabled = true;
        PE.api.post('slot', { player: PE.player, slot: id, op: 'clear' }).then(function (r) {
          if (!r.ok) { PE.fail(r); clear.disabled = false; return; }
          PE.toast(r.message || 'Slot cleared.'); PE.refreshSlots(); load(id);
        });
      });
      box.append(h('div.pe-actions',
        h('button.pe-btn.pe-btn-tonal', { type: 'button', onclick: function () { PE.openPicker({ mode: 'slot', slot: id, onDone: function () { load(id); } }); } }, ico('swap_horiz'), t('Replace item')), clear));
    }
    if ((it.components || []).length) {
      box.append(h('details.pe-acc.pe-acc-flat', h('summary', ico('data_object'), h('span.pe-acc-title', { text: t('Raw components') }), ico('expand_more', 'pe-acc-chev')),
        h('div.pe-acc-body', it.components.map(function (c) { return h('code.pe-mono-line', { text: c }); }))));
    }
    return box;
  }

  // ------------------------------------------------------------------ events
  grid.addEventListener('click', function (e) {
    var s = e.target.closest('.inv-slot[data-slot]');
    if (s) openSlot(s.dataset.slot, s.dataset.cat);
  });
  grid.addEventListener('keydown', function (e) {
    if (e.key !== 'Enter' && e.key !== ' ') return;
    var s = e.target.closest('.inv-slot[data-slot]');
    if (s) { e.preventDefault(); s.click(); }
  });
  document.addEventListener('pe:slots', function () { if (grid.isConnected && current) select(current); });

  // drag one slot onto another: swap
  var drag = null;
  function over(e) { var s = e.target.closest('.inv-slot[data-slot]'); return s && drag && s.dataset.slot !== drag ? s : null; }
  if (PE.canEdit) {
    grid.addEventListener('dragstart', function (e) {
      var s = e.target.closest('.inv-slot.has-item');
      if (!s) return;
      drag = s.dataset.slot;
      e.dataTransfer.effectAllowed = 'move'; e.dataTransfer.setData('text/plain', drag);
      var ic = s.querySelector('.pe-ico'); if (ic && e.dataTransfer.setDragImage) e.dataTransfer.setDragImage(ic, 20, 20);
      requestAnimationFrame(function () { s.classList.add('is-drag'); });
    });
    grid.addEventListener('dragover', function (e) {
      var s = over(e);
      PE.$$('.inv-slot.is-over', grid).forEach(function (x) { if (x !== s) x.classList.remove('is-over'); });
      if (s) { e.preventDefault(); e.dataTransfer.dropEffect = 'move'; s.classList.add('is-over'); }
    });
    grid.addEventListener('dragleave', function (e) { if (!grid.contains(e.relatedTarget)) PE.$$('.inv-slot.is-over', grid).forEach(function (x) { x.classList.remove('is-over'); }); });
    grid.addEventListener('drop', function (e) {
      var s = over(e), from = drag;
      PE.$$('.inv-slot.is-over,.inv-slot.is-drag', grid).forEach(function (x) { x.classList.remove('is-over'); x.classList.remove('is-drag'); });
      if (!s || !from) return;
      e.preventDefault();
      var to = s.dataset.slot;
      PE.api.post('swap', { player: PE.player, a: from, b: to }).then(function (r) {
        if (!r.ok) { PE.fail(r); return; }
        PE.toast(t('Swapped {0} and {1}', PE.slotLabel(from), PE.slotLabel(to)));
        PE.refreshSlots().then(function () { if (current) load(current); });
      });
    });
    grid.addEventListener('dragend', function () { drag = null; PE.$$('.inv-slot.is-over,.inv-slot.is-drag', grid).forEach(function (x) { x.classList.remove('is-over'); x.classList.remove('is-drag'); }); });
  }
})();
