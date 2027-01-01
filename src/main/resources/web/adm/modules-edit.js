/* Modules: friendly editors for the settings (coloured texts, items, sounds, worlds) and the builder for own modules.
 * Every visible text goes through t(); ModulesPage collects them from this file for the translations. */
(function () {
  'use strict';
  var root = document.querySelector('.mod');
  if (!root || root.__edit) return;
  root.__edit = true;

  // ------------------------------------------------------------------ small tools
  function t(s) {
    var r = window.__dashT ? window.__dashT(s) : s;
    for (var i = 1; i < arguments.length; i++) r = r.split('{' + (i - 1) + '}').join(String(arguments[i]));
    return r;
  }
  function h(tag, props) {
    var p = tag.split('.'), el = document.createElement(p[0] || 'div');
    if (p.length > 1) el.className = p.slice(1).join(' ');
    Object.keys(props || {}).forEach(function (k) {
      var v = props[k];
      if (v == null || v === false) return;
      if (k === 'text') el.textContent = v;
      else if (k.slice(0, 2) === 'on') el.addEventListener(k.slice(2), v);
      else if (k === 'value') el.value = v;
      else el.setAttribute(k, v === true ? '' : v);
    });
    for (var i = 2; i < arguments.length; i++) [].concat(arguments[i]).forEach(function (c) { if (c != null && c !== false) el.append(c); });
    return el;
  }
  function ico(name) { return h('span.material-symbols-rounded', { 'aria-hidden': 'true', text: name }); }
  function all(sel, from) { return Array.prototype.slice.call((from || root).querySelectorAll(sel)); }
  function changed(field) { field.dispatchEvent(new Event('input', { bubbles: true })); }
  function toast(text) { if (window.m3 && m3.toast) m3.toast(text); }
  function clear(el) { while (el.firstChild) el.firstChild.remove(); return el; }
  function iconButton(icon, label, act, cls) { return h('button.ops-iconbtn' + (cls || ''), { type: 'button', 'aria-label': label, title: label, onclick: act }, ico(icon)); }
  function button(icon, label, act, cls) { return h('button.mod-btn' + (cls || ''), { type: 'button', onclick: act }, icon ? ico(icon) : null, h('span', { text: label })); }

  /** The selects of the page in the look of Dash. */
  function selects(from) { if (window.dashInitCustomSelects) window.dashInitCustomSelects(from); }
  /* A dialog in the look of Dash. body(box, close) fills it. */
  function dialog(title, body) {
    var d = h('dialog.mod-dialog', { 'aria-label': title }), box = h('div.mod-dialog-b');
    function close() { d.close(); }
    d.append(h('div.mod-dialog-h', null, h('h3', { text: title }), iconButton('close', t('Close'), close)), box);
    d.addEventListener('close', function () { d.remove(); });
    d.addEventListener('click', function (e) { if (e.target === d) close(); });
    root.append(d); body(box, close); d.showModal();
    return close;
  }

  // ------------------------------------------------------------------ Minecraft texts
  // the darkest colours of the game cannot be read on the dark preview, so it shows them a little brighter
  var SEEN_ON_DARK = { 0: '#7C7C7C', 1: '#6476FF', 4: '#F05050', 5: '#D050D0', 8: '#8C8C8C' };
  var COLORS = { 0: '#000000', 1: '#0000AA', 2: '#00AA00', 3: '#00AAAA', 4: '#AA0000', 5: '#AA00AA', 6: '#FFAA00', 7: '#AAAAAA', 8: '#555555', 9: '#5555FF', a: '#55FF55', b: '#55FFFF', c: '#FF5555', d: '#FF55FF', e: '#FFFF55', f: '#FFFFFF' };
  var VALUES = [['player.name', t('Player name'), 'Alex'], ['player.world', t('World'), 'world'], ['player.level', t('Level'), '30'], ['player.health', t('Health'), '20'], ['player.ping', t('Ping'), '24'], ['player.balance', t('Money'), '1,250 $'],
    ['player.kills', t('Kills'), '7'], ['player.deaths', t('Deaths'), '3'], ['time(player.playtime)', t('Time played'), '5h 20m'], ['server.online', t('Players online'), '12'], ['server.max', t('Player limit'), '50'], ['server.tps', 'TPS', '20'],
    ["date(now(),'dd.MM.yyyy')", t('Date'), new Date().toLocaleDateString('de-DE', { day: '2-digit', month: '2-digit', year: 'numeric' })], ["date(now(),'HH:mm')", t('Time'), '18:30']];
  var MORE = { message: 'Hello!', 'target.name': 'Steve', args: '...', prefix: '§c[Team] §r', seconds: '3', left: '3', name: 'home', count: '3', amount: '10', '{': '{' };

  function sample(formula, own) {
    var f = formula.trim();
    if (own && own[f] != null) return own[f];
    for (var i = 0; i < VALUES.length; i++) if (VALUES[i][0] === f) return VALUES[i][2];
    if (MORE[f] != null) return MORE[f];
    var simple = /([a-zA-Z]+)\W*$/.exec(f);
    return '⟨' + (simple ? simple[1] : '…') + '⟩';
  }
  /** Draws a text the way the game shows it. */
  function mc(text, own) {
    var out = h('span.mod-mc-l'), color = '#FFFFFF', st = {};
    var s = text.replace(/^\{\?[^}]*\}/, '').replace(/\{\{/g, '\u0001').replace(/\{([^{}]*)\}/g, function (m, f) { return sample(f, own); }).replace(/\u0001/g, '{');
    s.split(/(\[\[.*?\]\])/).forEach(function (part) {
      var link = /^\[\[(.*?)\|(.*)\]\]$/.exec(part), re = /[&§](#[0-9a-fA-F]{6}|[0-9a-fk-orA-FK-OR])/g, m, from = 0, src = link ? link[1] : part;
      function put(x) {
        if (!x) return;
        var e = h('span', { text: x }); e.style.color = color;
        if (st.l) e.style.fontWeight = '700';
        if (st.o) e.style.fontStyle = 'italic';
        if (st.n || st.m || link) e.style.textDecoration = (st.n || link ? 'underline ' : '') + (st.m ? 'line-through' : '');
        out.append(e);
      }
      while ((m = re.exec(src))) {
        put(src.slice(from, m.index)); from = re.lastIndex;
        var c = m[1].toLowerCase();
        if (c[0] === '#') { color = c; st = {}; } else if (COLORS[c]) { color = SEEN_ON_DARK[c] || COLORS[c]; st = {}; } else if (c === 'r') { color = '#FFFFFF'; st = {}; } else st[c] = true;
      }
      put(src.slice(from));
    });
    if (!out.firstChild) out.append('\u00a0');
    return out;
  }

  function insert(field, text) {
    var a = field.selectionStart == null ? field.value.length : field.selectionStart, b = field.selectionEnd == null ? a : field.selectionEnd;
    field.value = field.value.slice(0, a) + text + field.value.slice(b);
    field.focus(); field.setSelectionRange(a + text.length, a + text.length); changed(field);
  }
  /** Colour buttons, values to insert and a preview around an input or textarea. */
  function rich(field, opt) {
    if (field.__rich) return; field.__rich = true;
    opt = opt || {};
    var preview = h('div.mod-mc', { 'data-i18n-skip': true, translate: 'no', 'aria-hidden': 'true' });
    function draw() { clear(preview); field.value.split('\n').forEach(function (l) { preview.append(h('div', null, mc(l, opt.samples))); }); preview.hidden = !field.value.trim(); preview.classList.toggle('light', /^\s*(&[k-o])*&[081]/.test(field.value)); }
    field.addEventListener('input', draw);
    var wrap = h('div.mod-rich');
    field.replaceWith(wrap);
    if (!field.disabled) {
      var dots = h('div.mod-dots', { role: 'group', 'aria-label': t('Colour') });
      Object.keys(COLORS).sort().forEach(function (c) { var b = h('button', { type: 'button', title: '&' + c, 'aria-label': t('Colour') + ' &' + c, onclick: function () { insert(field, '&' + c); } }); b.style.background = COLORS[c]; dots.append(b); });
      var custom = h('input', { type: 'color', value: '#ff8800', title: t('Own colour'), 'aria-label': t('Own colour'), onchange: function (e) { e.stopPropagation(); insert(field, '&' + custom.value); }, oninput: function (e) { e.stopPropagation(); } });
      dots.append(custom);
      var pick = h('select.mod-insert', { 'data-dash-select-ready': '1', 'aria-label': t('Insert a value'), onchange: function (e) { e.stopPropagation(); if (pick.value) insert(field, '{' + pick.value + '}'); pick.value = ''; }, oninput: function (e) { e.stopPropagation(); } }, h('option', { value: '', text: t('Insert a value') }));
      var offered = (opt.values || []).concat(opt.noPlayer ? VALUES.filter(function (v) { return v[0].indexOf('player.') < 0; }) : VALUES);
      offered.forEach(function (v) { pick.append(h('option', { value: v[0], text: v[1] })); });
      wrap.append(h('div.mod-tools', null, dots, h('button.mod-fmt', { type: 'button', title: t('Bold'), 'aria-label': t('Bold'), onclick: function () { insert(field, '&l'); } }, h('b', { text: 'B' })),
        h('button.mod-fmt', { type: 'button', title: t('Italic'), 'aria-label': t('Italic'), onclick: function () { insert(field, '&o'); } }, h('i', { text: 'I' })),
        h('button.mod-fmt', { type: 'button', title: t('Normal again'), 'aria-label': t('Normal again'), onclick: function () { insert(field, '&r'); } }, ico('format_clear')), pick));
    }
    wrap.append(field, preview); draw();
    return wrap;
  }

  // ------------------------------------------------------------------ items
  var enchants = null, waiting = null;
  function api(path) { return fetch(path, { credentials: 'same-origin' }).then(function (r) { if (!r.ok) throw new Error(); return r.json(); }); }
  function pretty(id) { return id.replace(/^minecraft:/, '').split('_').map(function (w) { return w.charAt(0).toUpperCase() + w.slice(1); }).join(' '); }
  /** The item pictures of the player pages, when they are there; a coloured tile until then. */
  function picture(id, size, kind) {
    var box = h('span.mod-item-i'); box.style.width = box.style.height = size + 'px';
    if (!waiting) waiting = new Promise(function (done) {
      if (window.PE && PE.itemIcon) return done(PE);
      api('/api/player-edit/items?limit=1').then(function (r) {
        // the script only starts next to its page element; it is needed just while the script loads
        var stub = h('div', { id: 'pe-root', hidden: true, 'data-version': r.version }), s = h('script', { src: '/api/player-edit/asset?f=pe-core.js&v=' + encodeURIComponent(r.version) });
        s.onload = function () { stub.remove(); done(window.PE); }; s.onerror = function () { stub.remove(); done(null); };
        document.body.append(stub); document.head.append(s);
      }).catch(function () { done(null); });
    });
    waiting.then(function (PE) { if (PE && PE.itemIcon) box.append(PE.itemIcon('minecraft:' + id.replace(/^minecraft:/, ''), kind || 'misc', size)); else box.append(ico('deployed_code')); });
    return box;
  }
  function pickItem(done) {
    dialog(t('Choose an item'), function (box, close) {
      var grid = h('div.mod-items', { 'data-i18n-skip': true }), last = 0, timer;
      var search = h('input', { type: 'search', placeholder: t('Search, for example diamond'), 'aria-label': t('Search'), autocomplete: 'off' });
      function load() {
        var turn = ++last;
        api('/api/player-edit/items?limit=60&q=' + encodeURIComponent(search.value.trim())).then(function (r) {
          if (turn !== last) return;
          clear(grid);
          r.items.forEach(function (i) { grid.append(h('button', { type: 'button', title: i.n, onclick: function () { close(); done(i.id.replace('minecraft:', ''), i.n); } }, picture(i.id, 40, i.c), h('span', { text: i.n }))); });
          if (!r.items.length) grid.append(h('p.ops-note', { text: t('Nothing found') }));
        }).catch(function () {
          clear(grid).append(h('p.ops-note', { text: t('The list of items cannot be shown. Type the name of the item, for example diamond_sword.') }),
            button('check', t('Use this name'), function () { var v = search.value.trim().toLowerCase().replace(/\s+/g, '_'); if (/^[a-z0-9_:]+$/.test(v)) { close(); done(v, pretty(v)); } }));
        });
      }
      search.addEventListener('input', function () { clearTimeout(timer); timer = setTimeout(load, 200); });
      box.append(h('label.mod-search', null, ico('search'), search), grid); load(); setTimeout(function () { search.focus(); }, 60);
    });
  }
  function readItem(line) {
    var p = line.trim().split(/\s+/), item = { id: p[0].replace(/^minecraft:/, ''), n: 1, name: '', ench: [] };
    p.slice(1).forEach(function (x) { var c = x.lastIndexOf(':'); if (c < 0) item.n = Math.max(1, parseInt(x, 10) || 1); else if (x.indexOf('name:') === 0) item.name = x.slice(5).replace(/_/g, ' '); else item.ench.push([x.slice(0, c).replace(/^minecraft:/, ''), +x.slice(c + 1) || 1]); });
    return item;
  }
  function writeItem(i) { return i.id + (i.n > 1 || i.ench.length || i.name ? ' ' + i.n : '') + i.ench.map(function (e) { return ' ' + e[0] + ':' + e[1]; }).join('') + (i.name ? ' name:' + i.name.trim().replace(/\s+/g, '_') : ''); }
  function special(item, done) {
    dialog(pretty(item.id), function (box, close) {
      var name = h('input', { value: item.name, placeholder: t('Like the item itself'), autocomplete: 'off', maxlength: 60 }), list = h('div.mod-ench'), copy = item.ench.map(function (e) { return e.slice(); });
      function draw() {
        clear(list);
        copy.forEach(function (e, i) { list.append(h('div.mod-line', null, h('span', { text: pretty(e[0]), 'data-i18n-skip': true }), h('input', { type: 'number', min: 1, max: 255, value: e[1], 'aria-label': t('Level'), oninput: function (x) { e[1] = Math.max(1, +x.target.value || 1); } }), iconButton('delete', t('Remove'), function () { copy.splice(i, 1); draw(); }, '.danger'))); });
        var add = h('select', { 'data-dash-select-ready': '1', 'aria-label': t('Add an enchantment'), onchange: function () { if (add.value) { copy.push([add.value, +add.selectedOptions[0].dataset.max || 1]); draw(); } } }, h('option', { value: '', text: t('Add an enchantment') }));
        (enchants || []).forEach(function (x) { var id = x.id.replace('minecraft:', ''); if (!copy.some(function (e) { return e[0] === id; })) add.append(h('option', { value: id, 'data-max': x.m, text: x.n })); });
        list.append(add);
      }
      draw();
      if (!enchants) api('/api/player-edit/enchants').then(function (r) { enchants = r.enchants; draw(); }).catch(function () { enchants = []; });
      box.append(h('label.mod-field', null, h('span', { text: t('Name of the item') }), name), h('div.mod-field', null, h('span', { text: t('Enchantments') }), list),
        h('div.ops-row.mod-end', null, button('check', t('Done'), function () { item.name = name.value; item.ench = copy; close(); done(); }, '.fill')));
    });
  }
  /** A list of items instead of a text area. The text area stays (hidden) and keeps the value. */
  function items(field, one, bare) {
    if (field.__items) return; field.__items = true;
    var box = h('div.mod-itemlist'), lines = field.value.split('\n').filter(function (l) { return l.trim(); });
    field.hidden = true; field.after(box);
    function store() { field.value = lines.join('\n'); changed(field); }
    function draw() {
      clear(box);
      lines.forEach(function (line, i) {
        var del = one ? iconButton('swap_horiz', t('Choose an item'), function () { pickItem(function (id) { lines[i] = id; store(); draw(); }); }) : iconButton('delete', t('Remove'), function () { lines.splice(i, 1); store(); draw(); }, '.danger');
        if (/^saved:/.test(line) || /[{}]/.test(line)) { box.append(h('div.mod-item', null, ico('inventory_2'), h('span.mod-item-n', { text: /^saved:/.test(line) ? t('Item saved in the game') : line }), field.disabled ? null : del)); return; }
        var item = readItem(line);
        function keep() { lines[i] = writeItem(item); store(); }
        var amount = h('input', { type: 'number', min: 1, max: 2304, value: item.n, 'aria-label': t('Amount'), disabled: field.disabled, oninput: function (e) { e.stopPropagation(); item.n = Math.max(1, Math.min(2304, parseInt(amount.value, 10) || 1)); keep(); } });
        if (bare) { box.append(h('div.mod-item', null, picture(item.id, 32), h('span.mod-item-n', { 'data-i18n-skip': true }, h('b', { text: pretty(item.id) })), del, iconButton('close', t('Remove'), function () { lines.splice(i, 1); store(); draw(); }))); return; }
        var extra = item.ench.map(function (e) { return pretty(e[0]) + ' ' + e[1]; }).join(', ');
        box.append(h('div.mod-item', null, picture(item.id, 32), h('span.mod-item-n', { 'data-i18n-skip': true }, h('b', { text: item.name ? item.name.replace(/&./g, '') : pretty(item.id) }), extra ? h('small', { text: extra }) : null),
          h('span.mod-x', { text: '×', 'aria-hidden': 'true' }), amount, field.disabled ? null : iconButton('auto_fix_high', t('Name and enchantments'), function () { special(item, function () { keep(); draw(); }); }), field.disabled ? null : del));
      });
      if (!lines.length && !one) box.append(h('p.ops-note', { text: t('No items yet.') }));
      if (!field.disabled && !(one && lines.length)) box.append(button('add', one ? t('Choose an item') : t('Add an item'), function () { pickItem(function (id) { lines.push(id); store(); draw(); }); }));
    }
    draw();
  }

  // ------------------------------------------------------------------ sounds and worlds
  var SOUNDS = [['entity.player.levelup', t('Level up')], ['entity.experience_orb.pickup', t('Experience')], ['block.note_block.pling', t('Pling')], ['block.note_block.bell', t('Bell')], ['block.note_block.chime', t('Chime')], ['entity.item.pickup', t('Pick up')],
    ['ui.toast.challenge_complete', t('Great success')], ['entity.firework_rocket.launch', t('Firework')], ['entity.villager.yes', t('Villager agrees')], ['entity.villager.no', t('Villager refuses')], ['block.anvil.land', t('Anvil')], ['entity.ender_dragon.growl', t('Dragon')], ['block.chest.open', t('Chest opens')], ['ui.button.click', t('Click')]];
  function sound(field, needed) {
    if (field.__sound) return; field.__sound = true;
    var inList = SOUNDS.some(function (s) { return s[0] === field.value; }), sel = h('select', { disabled: field.disabled, 'aria-label': t('Sound') });
    if (!needed) sel.append(h('option', { value: '', text: t('No sound') }));
    SOUNDS.forEach(function (s) { sel.append(h('option', { value: s[0], text: s[1] })); });
    sel.append(h('option', { value: '?', text: t('Another sound') }));
    sel.value = !field.value && !needed ? '' : inList ? field.value : field.value ? '?' : SOUNDS[0][0];
    if (needed && !field.value) field.value = sel.value;
    field.hidden = sel.value !== '?';
    sel.addEventListener('input', function (e) { e.stopPropagation(); if (sel.value === '?') { field.hidden = false; field.focus(); } else { field.hidden = true; field.value = sel.value; changed(field); } });
    field.before(sel);
  }
  var worldNames = (root.querySelector('[data-worlds]') || { dataset: {} }).dataset.worlds; worldNames = worldNames ? JSON.parse(worldNames) : [];
  var groupNames = (root.querySelector('[data-groups]') || { dataset: {} }).dataset.groups; groupNames = groupNames ? JSON.parse(groupNames) : {};
  /** A role of Dash or a rank, offered while typing; which ones depends on the choice in the same row. */
  function group(field) {
    if (field.__group) return; field.__group = true;
    var row = field.closest('.mod-rowbox'), from = row && row.querySelector('[data-col=from]'), list = h('datalist', { id: 'mod-g' + Math.random().toString(36).slice(2) });
    function fill() { clear(list); (groupNames[from ? from.value : 'rank'] || []).forEach(function (n) { list.append(h('option', { value: n })); }); }
    field.after(list); field.setAttribute('list', list.id); field.setAttribute('autocomplete', 'off'); fill(); if (from) from.addEventListener('change', fill);
  }
  function worlds(field) {
    if (field.__worlds || !worldNames.length) return; field.__worlds = true;
    var on = field.value.split('\n').map(function (x) { return x.trim(); }).filter(Boolean), box = h('div.mod-cats', { 'data-i18n-skip': true, translate: 'no' });
    worldNames.concat(on.filter(function (w) { return worldNames.indexOf(w) < 0; })).forEach(function (w) {
      var b = h('button.mod-cat', { type: 'button', 'aria-pressed': String(on.indexOf(w) >= 0), text: w, disabled: field.disabled, onclick: function () { var i = on.indexOf(w); if (i < 0) on.push(w); else on.splice(i, 1); b.setAttribute('aria-pressed', String(i < 0)); field.value = on.join('\n'); changed(field); } });
      box.append(b);
    });
    field.hidden = true; field.after(box);
  }

  /** The values the standard text uses and the common list does not have. */
  function own(f) {
    return JSON.parse(f.getAttribute('data-values') || '[]').filter(function (v) { return !VALUES.some(function (x) { return x[0] === v; }); }).map(function (v) { return [v, v.length > 30 ? v.slice(0, 28) + '…' : v]; });
  }
  function enhance(from) {
    all('[data-pick]', from).forEach(function (f) {
      if (f.closest('template')) return;
      var kind = f.getAttribute('data-pick');
      if (kind === 'items' || kind === 'item') items(f, kind === 'item'); else if (kind === 'sound') sound(f); else if (kind === 'worlds') worlds(f); else if (kind === 'group') group(f); else if (kind === 'rich') rich(f, { values: own(f) });
    });
    selects(from);
  }
  root.__enhance = enhance;
  enhance(root);

  /** For the block builder in modules-blocks.js. */
  root.__tools = { t: t, h: h, ico: ico, all: all, toast: toast, clear: clear, iconButton: iconButton, button: button, selects: selects, dialog: dialog, mc: mc, rich: rich, picture: picture, pretty: pretty, pickItem: pickItem, readItem: readItem, items: items,
    SOUNDS: SOUNDS, VALUES: VALUES, worlds: worldNames, groups: groupNames, insert: insert, COLORS: COLORS };

  // ================================================================== the builder
  var stage = root.querySelector('[data-mod-builder]');
  if (!stage) return;

  /* Fields: [key, kind, label, standard, options]. per: needs a player. to: the steps of the module file. */
  var GROUPS = { cmd: t('Commands and chat'), life: t('Life of a player'), act: t('Building and items'), clock: t('Time and server'), say: t('Messages'), player: t('Players'), items: t('Items and money'), world: t('World'), flow: t('Flow'), luck: t('Luck and pauses') };
  var AT = [['world', 'world', t('World'), ''], ['x', 'number', 'X', 0], ['y', 'number', 'Y', 80], ['z', 'number', 'Z', 0]];
  var WHERE = [['where', 'choice', t('Where'), 'player', [['player', t('Where the player is')], ['front', t('In front of the player')], ['look', t('The block the player looks at')], ['event', t('Where it happens')], ['fixed', t('To a fixed place')]]]].concat(AT);
  var BLOCK = ['block', 'id', t('Only this block (empty: every block)'), ''], ITEM = ['item', 'id', t('Only this item (empty: every item)'), ''];
  var MOB = ['mob', 'choice', t('What'), '', [['', t('Everything')], ['player', t('Another player')], ['zombie', t('Zombie')], ['skeleton', t('Skeleton')], ['creeper', t('Creeper')], ['spider', t('Spider')], ['enderman', t('Enderman')], ['villager', t('Villager')], ['wither', t('Wither')], ['ender_dragon', t('Ender dragon')], ['cow', t('Cow')], ['pig', t('Pig')], ['sheep', t('Sheep')], ['chicken', t('Chicken')]]];
  var SWITCH = [['swap', t('Switch between on and off')], ['on', t('On')], ['off', t('Off')]];
  var WHEN = {
    command: { g: 'cmd', icon: 'terminal', label: t('A player types a command'), fields: [['name', 'command', t('Command'), 'hello'], ['who', 'choice', t('Who may use it'), 'everyone', [['everyone', t('Everyone')], ['team', t('Team (operators)')]]], ['with', 'choice', t('What comes after the command'), '', [['', t('Nothing')], ['player', t('The name of a player')], ['text', t('Any text')], ['number', t('A number')]]], ['wait', 'number', t('Seconds until it can be used again'), 0]] },
    chat: { g: 'cmd', icon: 'chat', label: t('A player writes a word in the chat'), fields: [['word', 'line', t('Word'), 'hello']] },
    first: { g: 'life', icon: 'person_add', label: t('A new player joins for the first time'), on: 'join' },
    join: { g: 'life', icon: 'login', label: t('A player joins') },
    quit: { g: 'life', icon: 'logout', label: t('A player leaves') },
    death: { g: 'life', icon: 'skull', label: t('A player dies') },
    respawn: { g: 'life', icon: 'restart_alt', label: t('A player respawns') },
    kill: { g: 'life', icon: 'swords', label: t('A player defeats something'), fields: [MOB] },
    attack: { g: 'life', icon: 'sports_martial_arts', label: t('A player hits something'), fields: [MOB] },
    hurt: { g: 'life', icon: 'heart_broken', label: t('A player gets hurt') },
    level: { g: 'life', icon: 'trending_up', label: t('A player reaches a new level') },
    advancement: { g: 'life', icon: 'trophy', label: t('A player gets an advancement') },
    enter: { g: 'life', icon: 'door_open', label: t('A player enters an area'), fields: AT.concat([['radius', 'number', t('How many blocks around it'), 10]]) },
    leave: { g: 'life', icon: 'door_front', label: t('A player leaves an area'), fields: AT.concat([['radius', 'number', t('How many blocks around it'), 10]]) },
    world: { g: 'life', icon: 'travel_explore', label: t('A player changes the world') },
    sneak: { g: 'life', icon: 'keyboard_arrow_down', label: t('A player starts to sneak') },
    glide: { g: 'life', icon: 'paragliding', label: t('A player starts to glide') },
    bed: { g: 'life', icon: 'bed', label: t('A player goes to bed') },
    'break': { g: 'act', icon: 'construction', label: t('A player breaks a block'), fields: [BLOCK] },
    place: { g: 'act', icon: 'deployed_code', label: t('A player places a block'), fields: [BLOCK] },
    click: { g: 'act', icon: 'touch_app', label: t('A player right-clicks'), fields: [BLOCK, ITEM] },
    talk: { g: 'act', icon: 'pets', label: t('A player clicks on a creature'), fields: [MOB] },
    eat: { g: 'act', icon: 'restaurant', label: t('A player eats or drinks'), fields: [ITEM] },
    craft: { g: 'act', icon: 'handyman', label: t('A player crafts something'), fields: [ITEM] },
    pickup: { g: 'act', icon: 'back_hand', label: t('A player picks something up'), fields: [ITEM] },
    drop: { g: 'act', icon: 'file_download', label: t('A player throws something away'), fields: [ITEM] },
    fish: { g: 'act', icon: 'phishing', label: t('A player catches something'), fields: [ITEM] },
    every: { g: 'clock', icon: 'schedule', label: t('Again and again after some time'), server: 1, fields: [['minutes', 'number', t('Every how many minutes'), 10]] },
    at: { g: 'clock', icon: 'event', label: t('At a time of the day'), server: 1, fields: [['times', 'line', t('Times, separated by commas'), '18:00'], ['days', 'choice', t('Days'), '', [['', t('Every day')], ['mon,tue,wed,thu,fri', t('Monday to Friday')], ['sat,sun', t('Weekend')], ['mon', t('Monday')], ['tue', t('Tuesday')], ['wed', t('Wednesday')], ['thu', t('Thursday')], ['fri', t('Friday')], ['sat', t('Saturday')], ['sun', t('Sunday')]]]] },
    day: { g: 'clock', icon: 'light_mode', label: t('The day begins in the game'), server: 1 },
    night: { g: 'clock', icon: 'dark_mode', label: t('The night begins in the game'), server: 1 },
    start: { g: 'clock', icon: 'play_circle', label: t('The server starts'), server: 1 }
  };
  var STOPS = ['chat', 'break', 'place', 'click', 'attack', 'talk', 'hurt'], PLACES = ['break', 'place', 'click', 'attack', 'talk', 'kill', 'death'];
  var ONLY = {
    team: { g: 'player', per: 1, icon: 'shield_person', label: t('The player belongs to the team'), is: function () { return 'player.op'; } },
    world: { g: 'player', per: 1, icon: 'public', label: t('The player is in this world'), fields: [['world', 'world', t('World'), '']], is: function (c) { return 'player.world == ' + lit(c.world || worldNames[0] || 'world'); } },
    near: { g: 'player', per: 1, icon: 'pin_drop', label: t('The player is near a place'), fields: AT.concat([['radius', 'number', t('How many blocks around it'), 10]]), is: function (c) { return 'inside(player.place, around(' + fixed(c) + ', ' + num(c.radius, 1, 10000) + '))'; } },
    level: { g: 'player', per: 1, icon: 'trending_up', label: t('The player has at least this level'), fields: [['level', 'number', t('Level'), 10]], is: function (c) { return 'player.level >= ' + num(c.level, 0, 100000); } },
    played: { g: 'player', per: 1, icon: 'hourglass_top', label: t('The player has played at least this long'), fields: [['hours', 'number', t('Hours'), 10]], is: function (c) { return 'player.playtime >= ' + Math.round(num(c.hours, 0, 100000) * 3600); } },
    kills: { g: 'player', per: 1, icon: 'swords', label: t('The player has defeated at least this many players'), fields: [['count', 'number', t('Amount'), 10]], is: function (c) { return 'player.kills >= ' + num(c.count, 0, 1e9); } },
    weak: { g: 'player', per: 1, icon: 'heart_broken', label: t('The player has little health left'), fields: [['health', 'number', t('At most this many half hearts'), 6]], is: function (c) { return 'player.health <= ' + num(c.health, 0, 1000); } },
    sneaks: { g: 'player', per: 1, icon: 'keyboard_arrow_down', label: t('The player is sneaking'), is: function () { return 'player.sneaking'; } },
    flies: { g: 'player', per: 1, icon: 'flight', label: t('The player is flying'), is: function () { return 'player.flying'; } },
    wet: { g: 'player', per: 1, icon: 'water_drop', label: t('The player is in water'), is: function () { return 'player.wet'; } },
    mode: { g: 'player', per: 1, icon: 'videogame_asset', label: t('The player has this game mode'), fields: [['mode', 'choice', t('Game mode'), 'survival', [['survival', t('Survival')], ['creative', t('Creative')], ['adventure', t('Adventure')], ['spectator', t('Spectator')]]]], is: function (c) { return 'player.mode == ' + lit(c.mode); } },
    below: { g: 'player', per: 1, icon: 'layers', label: t('The player stands on this block'), fields: [['block', 'id', t('Block'), 'gold_block']], is: function (c) { return 'player.below == ' + lit(first(c.block)); } },
    rich: { g: 'items', per: 1, icon: 'savings', label: t('The player has at least this much money'), fields: [['amount', 'number', t('Amount'), 100]], is: function (c) { return 'player.money >= ' + num(c.amount, 0, 1e9); } },
    holds: { g: 'items', per: 1, icon: 'front_hand', label: t('The player holds this item'), fields: [['item', 'id', t('Item'), 'stick']], is: function (c) { return 'player.item == ' + lit(first(c.item)); } },
    carries: { g: 'items', per: 1, icon: 'backpack', label: t('The player carries this item'), fields: [['item', 'id', t('Item'), 'diamond'], ['count', 'number', t('At least this many'), 1]], is: function (c) { return 'carries(player, ' + lit(first(c.item)) + ') >= ' + num(c.count, 1, 10000); } },
    points: { g: 'items', per: 1, icon: 'stars', label: t('The player has at least this many points'), fields: [['count', 'number', t('Points'), 10]], is: function (c) { return 'number(data.player.points) >= ' + num(c.count, -1e9, 1e9); } },
    room: { g: 'items', per: 1, icon: 'inventory_2', label: t('The player has room in the inventory'), is: function () { return 'player.freeslots > 0'; } },
    crowd: { g: 'clock', icon: 'groups', label: t('Enough players are online'), fields: [['count', 'number', t('Players online'), 5]], is: function (c) { return 'server.online >= ' + num(c.count, 0, 10000); } },
    dark: { g: 'clock', icon: 'dark_mode', label: t('It is night in the game'), is: function () { return 'server.night'; } },
    weather: { g: 'clock', icon: 'rainy', label: t('The weather is like this'), fields: [['weather', 'choice', t('Weather'), 'rain', [['clear', t('Sun')], ['rain', t('Rain')], ['thunder', t('Thunderstorm')]]]], is: function (c) { return 'server.weather == ' + lit(c.weather); } },
    chance: { g: 'luck', icon: 'casino', label: t('By chance'), fields: [['percent', 'number', t('Chance in percent'), 50]], is: function (c) { return 'random(1, 100) <= ' + num(c.percent, 0, 100); } },
    pause: { g: 'luck', per: 1, icon: 'timer', label: t('Not again for the same player for some time'), fields: [['minutes', 'number', t('Minutes'), 60]] },
    formula: { g: 'luck', icon: 'function', label: t('A formula of your own'), fields: [['code', 'code', t('Formula'), 'player.level > 5']], is: function (c) { return '(' + (String(c.code).trim() || 'true') + ')'; } }
  };
  var WHOM = ['whom', 'choice', t('For whom'), '', [['', t('This player')], ['all', t('Everyone online')], ['target', t('The player named after the command')], ['near', t('Everyone within 20 blocks')]]];
  var DO = {
    tell: { g: 'say', icon: 'chat_bubble', label: t('Send a message'), fields: [['text', 'rich', t('Message'), '&aHello &f{player.name}&a!'], WHOM], to: function (s, x) { String(s.text).split('\n').forEach(function (l) { if (x.all) x.put({ broadcast: l }); else x.add({ tell: l }); }); } },
    title: { g: 'say', icon: 'title', label: t('Show big text on the screen'), fields: [['text', 'richline', t('Big text'), '&6&lWelcome!'], ['sub', 'richline', t('Small text below'), ''], WHOM], to: function (s, x) { x.add(s.sub ? { title: s.text, subtitle: s.sub } : { title: s.text }); } },
    actionbar: { g: 'say', icon: 'short_text', label: t('Show text above the hotbar'), fields: [['text', 'richline', t('Text'), '&eHello!'], WHOM], to: function (s, x) { x.add({ actionbar: s.text }); } },
    bossbar: { g: 'say', icon: 'horizontal_rule', label: t('Show a bar at the top'), fields: [['text', 'richline', t('Text'), '&dHello!'], ['color', 'choice', t('Colour'), 'purple', [['pink', t('Pink')], ['blue', t('Blue')], ['red', t('Red')], ['green', t('Green')], ['yellow', t('Yellow')], ['purple', t('Purple')], ['white', t('White')]]], ['percent', 'number', t('How full in percent'), 100], WHOM], to: function (s, x) { x.add({ bossbar: s.text, color: s.color, progress: String(num(s.percent, 0, 100)) }); } },
    nobar: { g: 'say', icon: 'hide_source', label: t('Take the bar at the top away'), fields: [WHOM], to: function (s, x) { x.add({ bossbar: false }); } },
    sidebar: { g: 'say', icon: 'view_sidebar', label: t('Show a board at the side'), fields: [['title', 'richline', t('Title'), '&6&lServer'], ['lines', 'rich', t('Lines'), '&fPlayers: &a{server.online}\n&fMoney: &a{player.balance}'], WHOM], to: function (s, x) { x.add({ sidebar: s.title, lines: '[' + String(s.lines).split('\n').map(mix).join(', ') + ']' }); } },
    sound: { g: 'say', icon: 'volume_up', label: t('Play a sound'), fields: [['sound', 'sound', t('Sound'), 'entity.player.levelup'], WHOM], to: function (s, x) { x.add({ sound: s.sound }); } },
    discord: { g: 'say', icon: 'forum', label: t('Write to Discord'), fields: [['text', 'line', t('Message'), '{player.name} is online!']], note: t('Enter the address of the channel on the page of the module.'), to: function (s, x) { x.put({ discord: s.text, to: 'settings.channel' }); } },
    cancel: { g: 'flow', icon: 'block', label: t('Do not let it happen'), to: function (s, x) { if (STOPS.indexOf(x.when) >= 0) x.put({ cancel: true }); } },
    heal: { g: 'player', icon: 'favorite', label: t('Heal and feed'), fields: [WHOM], to: function (s, x) { x.add({ heal: 'true' }); x.add({ feed: 'true' }); } },
    effect: { g: 'player', icon: 'science', label: t('Give a potion effect'), fields: [['effect', 'choice', t('Effect'), 'speed', [['speed', t('Speed')], ['jump_boost', t('Jump boost')], ['regeneration', t('Regeneration')], ['strength', t('Strength')], ['resistance', t('Resistance')], ['fire_resistance', t('Fire resistance')], ['water_breathing', t('Water breathing')], ['night_vision', t('Night vision')], ['invisibility', t('Invisibility')], ['slow_falling', t('Slow falling')], ['glowing', t('Glowing')], ['haste', t('Haste')], ['slowness', t('Slowness')], ['blindness', t('Blindness')], ['poison', t('Poison')], ['levitation', t('Levitation')]]], ['seconds', 'number', t('Seconds'), 30], ['level', 'number', t('Level'), 1], WHOM], to: function (s, x) { x.add({ effect: 'minecraft:' + s.effect, seconds: String(num(s.seconds, 1, 86400)), level: String(num(s.level, 1, 255)) }); } },
    teleport: { g: 'player', per: 1, icon: 'near_me', label: t('Teleport'), fields: [['to', 'choice', t('Where to'), 'place', [['place', t('To a fixed place')], ['target', t('To the player named after the command')], ['random', t('To a random safe place')]]]].concat(AT), to: function (s, x) { x.put(s.to === 'random' ? { spread: '3000', min: '200' } : { teleport: s.to === 'target' && x.with === 'player' ? 'target' : fixed(s) }); } },
    fly: { g: 'player', icon: 'flight', label: t('Flying on or off'), fields: [['on', 'choice', t('Flying'), 'swap', SWITCH], WHOM], to: function (s, x) { x.add({ fly: x.flip(s.on, 'canfly') }); } },
    god: { g: 'player', icon: 'shield', label: t('Protection from damage on or off'), fields: [['on', 'choice', t('Protection'), 'swap', SWITCH], WHOM], to: function (s, x) { x.add({ god: x.flip(s.on, 'god') }); } },
    vanish: { g: 'player', icon: 'visibility_off', label: t('Invisible on or off'), fields: [['on', 'choice', t('Invisible'), 'swap', SWITCH], WHOM], to: function (s, x) { x.add({ vanish: x.flip(s.on, 'vanished') }); } },
    freeze: { g: 'player', icon: 'ac_unit', label: t('Hold in place on or off'), fields: [['on', 'choice', t('Hold in place'), 'on', SWITCH], WHOM], to: function (s, x) { x.add({ freeze: x.flip(s.on, 'frozen') }); } },
    mode: { g: 'player', icon: 'videogame_asset', label: t('Change the game mode'), fields: [['mode', 'choice', t('Game mode'), 'adventure', [['survival', t('Survival')], ['creative', t('Creative')], ['adventure', t('Adventure')], ['spectator', t('Spectator')]]], WHOM], to: function (s, x) { x.add({ mode: s.mode }); } },
    speed: { g: 'player', icon: 'speed', label: t('Change the walking speed'), fields: [['speed', 'number', t('Speed from 1 to 10 (1 is normal)'), 2], WHOM], to: function (s, x) { x.add({ speed: String(num(s.speed, 0, 10)) }); } },
    xp: { g: 'player', icon: 'trending_up', label: t('Give experience'), fields: [['xp', 'number', t('Experience points'), 50], WHOM], to: function (s, x) { x.add({ xp: String(Math.round(num(s.xp, -1e6, 1e6))) }); } },
    push: { g: 'player', icon: 'rocket_launch', label: t('Throw into the air'), fields: [['up', 'number', t('Up'), 1], ['forward', 'number', t('Forward'), 0], WHOM], to: function (s, x) { x.add({ push: String(num(s.up, -4, 4)), forward: String(num(s.forward, -4, 4)) }); } },
    hurt: { g: 'player', icon: 'heart_broken', label: t('Hurt'), fields: [['damage', 'number', t('Half hearts'), 4], WHOM], to: function (s, x) { x.add({ hurt: String(num(s.damage, 0, 1000)) }); } },
    burn: { g: 'player', icon: 'local_fire_department', label: t('Set on fire'), fields: [['seconds', 'number', t('Seconds'), 3], WHOM], to: function (s, x) { x.add({ burn: String(num(s.seconds, 0, 600)) }); } },
    respawnpoint: { g: 'player', per: 1, icon: 'bed', label: t('Set the respawn point here'), to: function (s, x) { x.put({ respawnpoint: 'player.place' }); } },
    perform: { g: 'player', per: 1, icon: 'keyboard_command_key', label: t('The player runs a command'), fields: [['command', 'command', t('Command'), 'spawn']], to: function (s, x) { var line = String(s.command).trim().replace(/^\/+/, ''); if (line) x.put({ perform: line }); } },
    rank: { g: 'player', per: 1, icon: 'military_tech', label: t('Give a rank'), fields: [['rank', 'line', t('Rank'), 'vip'], ['days', 'number', t('For how many days (0 is for ever)'), 0]], note: t('Ranks are made on the page of the module Ranks.'), to: function (s, x) { var o = { rank: String(s.rank).trim() || 'vip' }; if (+s.days > 0) o.days = String(num(s.days, 0, 36500)); x.put(o); } },
    dash: { g: 'player', per: 1, icon: 'dashboard', label: t('Do something in Dash'), fields: [['what', 'choice', t('What'), 'maintenance', [['maintenance', t('Maintenance mode on or off')], ['restart', t('Restart the server')], ['restart cancel', t('Cancel the restart')], ['backup', t('Make a backup')], ['announce', t('Send an announcement')], ['switch', t('Use a switch')], ['kick', t('Kick a player')], ['ticket', t('Write a ticket')]]], ['details', 'line', t('Details'), '']], note: t('Works only for players whose own Dash account may do it.'), to: function (s, x) { x.put({ dash: (s.what + ' ' + String(s.details || '').trim()).trim() }); } },
    kick: { g: 'player', per: 1, icon: 'logout', label: t('Kick from the server'), fields: [['text', 'richline', t('Reason'), '&cSee you soon!']], to: function (s, x) { x.put({ kick: s.text }); } },
    give: { g: 'items', icon: 'redeem', label: t('Give items'), fields: [['items', 'items', t('Items'), 'bread 5'], WHOM], to: function (s, x) { var l = goods(s.items); if (l) x.add({ give: l }); } },
    take: { g: 'items', per: 1, icon: 'remove_shopping_cart', label: t('Costs items'), fields: [['items', 'items', t('Items'), 'diamond 1'], ['poor', 'richline', t('Message when the player has too little. Then it stops here.'), '&cYou need more items.']], to: function (s, x) { var l = goods(s.items); if (l) x.put({ take: l, 'else': [{ tell: s.poor || '&c…' }] }); } },
    equip: { g: 'items', icon: 'checkroom', label: t('Put something on the player'), fields: [['item', 'one', t('Item'), 'golden_helmet'], ['slot', 'choice', t('Where'), 'head', [['head', t('Head')], ['chest', t('Chest')], ['legs', t('Legs')], ['feet', t('Feet')], ['hand', t('Hand')], ['offhand', t('Other hand')]]], WHOM], to: function (s, x) { if (first(s.item)) x.add({ equip: lit(line1(s.item)), slot: lit(s.slot) }); } },
    clearitems: { g: 'items', icon: 'delete_sweep', label: t('Empty the inventory'), fields: [WHOM], to: function (s, x) { x.add({ clearitems: 'true' }); } },
    earn: { g: 'items', icon: 'payments', label: t('Give money'), fields: [['amount', 'number', t('Amount'), 50], WHOM], to: function (s, x) { x.add({ earn: String(num(s.amount, 0, 1e9)) }); } },
    charge: { g: 'items', per: 1, icon: 'shopping_cart', label: t('Costs money'), fields: [['amount', 'number', t('Price'), 50], ['poor', 'richline', t('Message when the player has too little. Then it stops here.'), '&cThis costs 50. You have {player.balance}.']], to: function (s, x) { x.put({ charge: String(num(s.amount, 0, 1e9)), 'else': [{ tell: s.poor || '&c' + num(s.amount, 0, 1e9) }] }); } },
    points: { g: 'items', per: 1, icon: 'stars', label: t('Count points'), fields: [['by', 'number', t('How many points (minus takes some away)'), 1]], to: function (s, x) { x.put({ add: 'data.player.points', by: String(num(s.by, -1e6, 1e6)) }); } },
    best: { g: 'items', icon: 'leaderboard', label: t('Show the best players'), fields: [['title', 'richline', t('Title'), '&6&lTop 10'], ['count', 'number', t('How many'), 10], WHOM], to: function (s, x) { function say(l) { if (x.all) return { broadcast: l }; var o = { tell: l }; if (x.f) o['for'] = x.f; return o; } x.put(say(s.title)); x.put({ each: 'best', 'in': "top(data.all, 'data.points', " + Math.round(num(s.count, 1, 50)) + ')', 'do': [say('&e{best.name} &8» &f{best.value}')] }); } },
    menu: { g: 'items', per: 1, icon: 'grid_view', label: t('Open a menu with buttons'), fields: [['title', 'richline', t('Title'), '&6&lMenu'], ['rows', 'number', t('Rows'), 3]], to: function (s, x) {
      x.put({ menu: s.title, rows: String(Math.round(num(s.rows, 1, 6))), items: (s.buttons || []).map(function (b, i) { var o = { item: lit(line1(b.item) || 'stone'), name: b.name || '&f', slot: String(Math.round(num(b.slot, 1, 54)) - 1) }; if (b.lore) o.lore = b.lore; if (b.close !== 'no') o.close = true; o['do'] = x.steps(b.steps || []); return o; }) }); } },
    open: { g: 'items', icon: 'table_restaurant', label: t('Open a workbench or chest'), fields: [['what', 'choice', t('What'), 'workbench', [['workbench', t('Workbench')], ['enderchest', t('Ender chest')], ['trash', t('Rubbish bin')]]], WHOM], to: function (s, x) { x.add({ open: s.what }); } },
    block: { g: 'world', icon: 'deployed_code', label: t('Set a block'), fields: [['block', 'id', t('Block'), 'gold_block']].concat(WHERE), to: function (s, x) { x.put({ block: first(s.block) || 'air', at: x.at(s) }); } },
    summon: { g: 'world', icon: 'pets', label: t('Create creatures'), fields: [['mob', 'line', t('Creature (its name in the game)'), 'zombie'], ['count', 'number', t('How many'), 1], ['name', 'richline', t('Name above it'), '']].concat(WHERE), to: function (s, x) { var o = { summon: String(s.mob).trim().toLowerCase().replace(/\s+/g, '_') || 'zombie', at: x.at(s), count: String(Math.round(num(s.count, 1, 50))) }; if (s.name) o.name = s.name; x.put(o); } },
    drop: { g: 'world', icon: 'file_download', label: t('Drop items on the ground'), fields: [['items', 'items', t('Items'), 'diamond 1']].concat(WHERE), to: function (s, x) { var l = goods(s.items); if (l) x.put({ drop: l, at: x.at(s) }); } },
    particle: { g: 'world', icon: 'auto_awesome', label: t('Show particles'), fields: [['what', 'choice', t('Particles'), 'heart', [['heart', t('Hearts')], ['flame', t('Flames')], ['happy_villager', t('Green stars')], ['totem_of_undying', t('Totem')], ['note', t('Notes')], ['cloud', t('Clouds')], ['portal', t('Portal')], ['firework', t('Sparks')], ['cherry_leaves', t('Cherry leaves')], ['snowflake', t('Snow')]]], ['count', 'number', t('How many'), 20]].concat(WHERE), to: function (s, x) { x.put({ particle: s.what, at: x.at(s), count: String(Math.round(num(s.count, 1, 500))), spread: '0.5' }); } },
    lightning: { g: 'world', icon: 'bolt', label: t('Lightning'), fields: [['harm', 'choice', t('Does it hurt?'), 'no', [['no', t('No, only for show')], ['yes', t('Yes')]]]].concat(WHERE), to: function (s, x) { x.put({ lightning: x.at(s), harm: s.harm === 'yes' ? 'true' : 'false' }); } },
    explode: { g: 'world', icon: 'explosion', label: t('Explosion'), fields: [['power', 'number', t('Strength (4 is like TNT)'), 2], ['breaks', 'choice', t('Does it break blocks?'), 'no', [['no', t('No')], ['yes', t('Yes')]]]].concat(WHERE), to: function (s, x) { x.put({ explode: String(num(s.power, 0, 10)), at: x.at(s), breaks: s.breaks === 'yes' ? 'true' : 'false' }); } },
    weather: { g: 'world', icon: 'partly_cloudy_day', label: t('Change the weather'), fields: [['weather', 'choice', t('Weather'), 'clear', [['clear', t('Sun')], ['rain', t('Rain')], ['thunder', t('Thunderstorm')]]]], to: function (s, x) { x.put({ weather: s.weather }); } },
    clock: { g: 'world', icon: 'schedule', label: t('Change the time in the game'), fields: [['clock', 'choice', t('Time'), 'day', [['day', t('Morning')], ['noon', t('Noon')], ['night', t('Night')], ['midnight', t('Midnight')]]]], to: function (s, x) { x.put({ clock: s.clock }); } },
    console: { g: 'world', icon: 'terminal', label: t('Run console commands'), fields: [['commands', 'commands', t('Console commands, one per line'), 'give {player.name} bread 1']], to: function (s, x) { String(s.commands).split('\n').forEach(function (l) { l = l.trim().replace(/^\/+/, ''); if (l) x.put({ command: l }); }); } },
    wait: { g: 'flow', icon: 'hourglass_empty', label: t('Wait'), fields: [['seconds', 'number', t('Seconds'), 3]], to: function (s, x) { x.put({ wait: String(num(s.seconds, 0.1, 3600)) }); } },
    repeat: { g: 'flow', icon: 'repeat', label: t('Repeat several times'), fields: [['times', 'number', t('How often'), 3], ['pause', 'number', t('Seconds between'), 1]], nest: 1, to: function (s, x) { var l = x.steps(s.steps || []); if (+s.pause > 0) l.push({ wait: String(num(s.pause, 0.05, 3600)) }); if (l.length) x.put({ repeat: String(Math.round(num(s.times, 1, 1000))), 'do': l }); } },
    maybe: { g: 'flow', icon: 'alt_route', label: t('Only with some luck'), fields: [['percent', 'number', t('Chance in percent'), 50]], nest: 1, to: function (s, x) { var l = x.steps(s.steps || []); if (l.length) x.put({ 'if': 'random(1, 100) <= ' + num(s.percent, 0, 100), then: l }); } },
    stop: { g: 'flow', icon: 'stop_circle', label: t('Stop here'), to: function (s, x) { x.put({ stop: true }); } }
  };
  function rule(when, only, steps, other) { var r = { when: when, only: only, steps: steps }; if (other) r.other = other; return r; }
  var START = [
    { icon: 'waving_hand', name: t('Welcome gift'), about: t('New players get items and a warm welcome.'), rules: [rule({ is: 'first' }, [], [{ is: 'title', text: '&6&l' + t('Welcome!'), sub: '&f{player.name}' }, { is: 'give', items: 'bread 16\nstone_sword\ntorch 16' }, { is: 'tell', text: '&a{player.name}', whom: 'all' }])] },
    { icon: 'terminal', name: t('My own command'), about: t('A command that shows a text.'), rules: [rule({ is: 'command', name: 'discord' }, [], [{ is: 'tell', text: '&9&lDiscord &8» &f[[discord.gg/example|https://discord.gg/example]]' }])] },
    { icon: 'campaign', name: t('Announcement'), about: t('A message for everyone every few minutes.'), rules: [rule({ is: 'every', minutes: 15 }, [{ is: 'crowd', count: 1 }], [{ is: 'tell', text: '&e&lTip &8» &f/spawn', whom: 'all' }])] },
    { icon: 'storefront', name: t('Small shop'), about: t('A menu where players buy things with money.'), rules: [rule({ is: 'command', name: 'buy' }, [], [{ is: 'menu', title: '&2&lShop', rows: 3, buttons: [
      { item: 'bread 16', name: '&eBread x16', lore: '&720', slot: 12, close: 'no', steps: [{ is: 'charge', amount: 20, poor: '&c20' }, { is: 'give', items: 'bread 16' }, { is: 'sound', sound: 'entity.experience_orb.pickup' }] },
      { item: 'diamond 1', name: '&bDiamond', lore: '&7200', slot: 14, close: 'no', steps: [{ is: 'charge', amount: 200, poor: '&c200' }, { is: 'give', items: 'diamond 1' }, { is: 'sound', sound: 'entity.experience_orb.pickup' }] },
      { item: 'golden_apple 1', name: '&6Golden Apple', lore: '&7100', slot: 16, close: 'no', steps: [{ is: 'charge', amount: 100, poor: '&c100' }, { is: 'give', items: 'golden_apple 1' }, { is: 'sound', sound: 'entity.experience_orb.pickup' }] }] }])] },
    { icon: 'casino', name: t('Lucky block'), about: t('With some luck a command gives a prize.'), rules: [rule({ is: 'command', name: 'luck', wait: 3600 }, [{ is: 'chance', percent: 25 }], [{ is: 'give', items: 'diamond 1' }, { is: 'sound', sound: 'ui.toast.challenge_complete' }, { is: 'tell', text: '&b{player.name} &f+1 &bDiamond', whom: 'all' }], [{ is: 'tell', text: '&7:(' }, { is: 'sound', sound: 'entity.villager.no' }])] },
    { icon: 'emoji_events', name: t('Reward for playing'), about: t('Everyone online gets something regularly.'), rules: [rule({ is: 'every', minutes: 30 }, [], [{ is: 'give', items: 'emerald 1', whom: 'all' }, { is: 'actionbar', text: '&a+1 Emerald', whom: 'all' }])] },
    { icon: 'diamond', name: t('Lucky miner'), about: t('Mining diamonds sometimes gives an extra one.'), rules: [rule({ is: 'break', block: 'diamond_ore' }, [{ is: 'chance', percent: 20 }], [{ is: 'drop', items: 'diamond 1', where: 'event' }, { is: 'particle', what: 'totem_of_undying', where: 'event', count: 30 }, { is: 'sound', sound: 'entity.player.levelup' }])] },
    { icon: 'leaderboard', name: t('Monster hunters'), about: t('Points for every monster, with a list of the best.'), rules: [rule({ is: 'kill', mob: '' }, [], [{ is: 'points', by: 1 }, { is: 'actionbar', text: '&a+1 &7({number(data.player.points)})' }]), rule({ is: 'command', name: 'hunters' }, [], [{ is: 'best', title: '&6&lTop 10', count: 10 }])] },
    { icon: 'rocket_launch', name: t('Jump pads'), about: t('Whoever sneaks on a slime block flies through the air.'), rules: [rule({ is: 'sneak' }, [{ is: 'below', block: 'slime_block' }], [{ is: 'push', up: 1.4, forward: 1.2 }, { is: 'sound', sound: 'entity.slime.jump' }, { is: 'effect', effect: 'slow_falling', seconds: 5, level: 1 }])] },
    { icon: 'fence', name: t('Safe spawn'), about: t('Only the team can break blocks around a place.'), rules: [rule({ is: 'break', block: '' }, [{ is: 'near', x: 0, y: 64, z: 0, radius: 30 }, { is: 'team', not: true }], [{ is: 'cancel' }, { is: 'actionbar', text: '&c✖' }])] },
    { icon: 'event', name: t('Evening party'), about: t('Every evening: countdown, fireworks and presents.'), rules: [rule({ is: 'at', times: '20:00' }, [{ is: 'crowd', count: 2 }], [{ is: 'title', text: '&d&lParty!', whom: 'all' }, { is: 'repeat', times: 5, pause: 1, steps: [{ is: 'sound', sound: 'entity.firework_rocket.launch', whom: 'all' }] }, { is: 'give', items: 'cake 1\nfirework_rocket 16', whom: 'all' }])] },
    { icon: 'add_circle', name: t('Start empty'), about: t('Put everything together yourself.'), rules: [rule({ is: 'command', name: 'hello' }, [], [{ is: 'tell', text: '&aHello &f{player.name}&a!' }])] }];
  var ICONS = ['redeem', 'terminal', 'campaign', 'casino', 'emoji_events', 'waving_hand', 'star', 'favorite', 'bolt', 'pets', 'swords', 'castle', 'forest', 'sailing', 'celebration', 'music_note', 'rocket_launch', 'diamond', 'shield', 'groups', 'storefront', 'leaderboard', 'event', 'fence'];

  var model = null, KEY = 'dash-module-draft', edited = stage.dataset.model ? JSON.parse(stage.dataset.model) : null, dirty = false;
  function keep() { dirty = true; if (!edited) { try { localStorage.setItem(KEY, JSON.stringify(model)); } catch (e) { /* private window */ } } outline(); }
  function fill(def, values) { (def.fields || []).forEach(function (f) { if (values[f[0]] === undefined) values[f[0]] = f[3]; }); return values; }
  function slug(s) {
    var x = s.toLowerCase().replace(/ä/g, 'ae').replace(/ö/g, 'oe').replace(/ü/g, 'ue').replace(/ß/g, 'ss').normalize('NFD').replace(/[^a-z0-9]+/g, '-').replace(/^[^a-z]+|-+$/g, '').slice(0, 28);
    return x.length > 1 ? x : 'module-' + Math.floor(Math.random() * 9000 + 1000);
  }

  // ---- from the blocks to the module file
  function lit(s) { s = String(s); return s.indexOf("'") < 0 ? "'" + s + "'" : '"' + s.replace(/"/g, '') + '"'; }
  function num(v, min, max) { v = +v; if (!isFinite(v)) v = min; return Math.max(min, Math.min(max, v)); }
  function line1(s) { return String(s || '').split('\n')[0].trim(); }
  function first(s) { return line1(s).split(/\s+/)[0].replace(/^minecraft:/, ''); }
  function goods(s) { var l = String(s).split('\n').filter(function (x) { return x.trim(); }); return l.length ? '[' + l.map(lit).join(', ') + ']' : ''; }
  function fixed(s) { return 'place(' + [lit(s.world || worldNames[0] || 'world'), num(s.x, -3e7, 3e7), num(s.y, -2048, 2048), num(s.z, -3e7, 3e7)].join(', ') + ')'; }
  /** A text with values in braces as a formula. */
  function mix(s) { return String(s).split(/(\{[^{}]+\})/).filter(function (x) { return x; }).map(function (x) { return x[0] === '{' && x.slice(-1) === '}' ? 'text(' + x.slice(1, -1) + ')' : lit(x); }).join(' + ') || "''"; }
  function hasPlayer(rule) { return !WHEN[rule.when.is].server; }
  function uses(kinds) { function deep(l) { return (l || []).some(function (s) { return kinds.indexOf(s.is) >= 0 || deep(s.steps) || (s.buttons || []).some(function (b) { return deep(b.steps); }); }); } return model.rules.some(function (r) { return deep(r.steps) || deep(r.other); }); }
  function build(list, rule) {
    var w = rule.when, per = hasPlayer(rule), steps = [];
    list.forEach(function (s) {
      var def = DO[s.is]; if (!def || def.per && !per) return; fill(def, s);
      var target = s.whom === 'target' && w.is === 'command' && w.with === 'player', near = s.whom === 'near' && per, all = s.whom === 'all' || !per, f = near ? 'near(player.place, 20)' : all ? 'online()' : target ? 'target' : null;
      var x = { all: all, f: f, when: w.is, 'with': w.with, put: function (o) { steps.push(o); }, add: function (o) { if (f) o['for'] = f; steps.push(o); }, steps: function (l) { return build(l, rule); },
        flip: function (on, key) { return on === 'on' ? 'true' : on === 'off' ? 'false' : all || near ? 'true' : '!' + (target ? 'target' : 'player') + '.' + key; },
        at: function (o) { return !per || o.where === 'fixed' ? fixed(o) : o.where === 'front' ? 'ahead(player.place, 3)' : o.where === 'look' ? 'player.targetplace' : o.where === 'event' && PLACES.indexOf(w.is) >= 0 ? 'event.place' : 'player.place'; } };
      // a board or a bar for everybody shows each player their own values
      if (all && s.is === 'sidebar') { var inner = []; x.add = function (o) { o['for'] = 'one'; inner.push(JSON.parse(JSON.stringify(o).replace(/\bplayer\./g, 'one.'))); }; def.to(s, x); steps.push({ each: 'one', 'in': 'online()', 'do': inner }); return; }
      def.to(s, x);
    });
    return steps;
  }
  function compile() {
    var out = { format: 1, id: model.id || slug(model.name), name: model.name.trim(), version: '1.0.' + (model.build || 0), author: stage.dataset.user, about: (model.about || model.name).trim(), icon: model.icon, category: 'Other', '//': { builder: 1, model: model }, commands: [], events: [], timers: [] };
    if (uses(['points'])) out.share = true;
    if (uses(['discord'])) out.settings = [{ id: 'channel', type: 'webhook', label: 'Discord', 'default': '' }];
    model.rules.forEach(function (rule, ri) {
      var w = fill(WHEN[rule.when.is], rule.when), must = [], conds = [], after = [], per = hasPlayer(rule);
      if (w.is === 'first') must.push('event.first');
      if (w.is === 'sneak') must.push('event.sneaking');
      if (w.is === 'glide') must.push('event.on');
      if (w.is === 'level') must.push('event.to > event.from');
      if (w.is === 'chat') must.push('contains(event.message, ' + lit(w.word) + ')');
      if (first(w.block)) must.push('event.block == ' + lit(first(w.block)));
      if (first(w.item)) must.push('event.item == ' + lit(first(w.item)));
      if (w.mob) must.push('event.type == ' + lit(w.mob));
      rule.only.forEach(function (c, ci) {
        var def = ONLY[c.is]; if (!def || def.per && !per) return; fill(def, c);
        if (c.is === 'pause') { var key = 'data.player.pause' + ri + '_' + ci; must.push('now() >= number(' + key + ')'); after.push({ set: key, to: 'now() + ' + Math.round(num(c.minutes, 0, 525600) * 60) }); }
        else conds.push(c.not ? '!(' + def.is(c) + ')' : def.is(c));
      });
      if (conds.length) must = must.concat(rule.any && conds.length > 1 ? ['(' + conds.join(' || ') + ')'] : conds);
      var steps = after.concat(build(rule.steps, rule)), other = build(rule.other || [], rule), on = WHEN[w.is].on || w.is;
      if (must.length) { steps = [{ 'if': must.join(' && '), then: steps }]; if (other.length) steps[0]['else'] = other; }
      if (w.is === 'command') {
        var c = { name: String(w.name).toLowerCase().replace(/^\/+/, ''), about: (model.about || model.name).slice(0, 120), who: w.who, 'do': steps };
        if (+w.wait > 0) c.cooldown = String(num(w.wait, 0, 31536000));
        if (w.with) c.args = [{ name: w.with === 'player' ? 'target' : w.with === 'number' ? 'number1' : 'message', type: w.with }];
        out.commands.push(c);
      } else if (w.is === 'every') out.timers.push({ seconds: Math.round(num(w.minutes, 0.05, 1440) * 60), 'for': 'server', 'do': steps });
      else if (w.is === 'at') { var tm = { at: times(w.times), 'do': steps }; if (w.days) tm.days = w.days.split(','); out.timers.push(tm); }
      else if (on === 'enter' || on === 'leave') out.events.push({ on: on, area: 'around(' + fixed(w) + ', ' + num(w.radius, 1, 1000) + ')', 'do': steps });
      else out.events.push({ on: on, 'do': steps });
    });
    return out;
  }
  function times(s) { return String(s).split(/[\s,;]+/).filter(Boolean).map(function (x) { return /^\d:\d\d$/.test(x) ? '0' + x : x; }); }
  /** What is still missing, in plain words; empty when everything is fine. */
  function problem() {
    if (!model.name.trim()) return t('Give your module a name.');
    var names = {};
    for (var i = 0; i < model.rules.length; i++) {
      var r = model.rules[i];
      if (!r.steps.length) return t('Block {0}: say what should happen.', i + 1);
      if (r.when.is === 'at' && (!times(r.when.times).length || times(r.when.times).some(function (x) { return !/^([01]\d|2[0-3]):[0-5]\d$/.test(x); }))) return t('Block {0}: write the time like 18:00.', i + 1);
      if (r.when.is === 'command') {
        var n = String(r.when.name).toLowerCase().replace(/^\/+/, '');
        if (!/^[a-z0-9_-]{1,32}$/.test(n)) return t('Block {0}: a command is one word made of letters and numbers.', i + 1);
        if (names[n]) return t('The command /{0} exists twice.', n);
        names[n] = 1;
      }
    }
    return '';
  }

  // ---- drawing
  /* Values that belong to what happened, for the texts. */
  var SEEN = { 'break': [['title(event.block)', t('Block')]], place: [['title(event.block)', t('Block')]], click: [['title(event.item)', t('Item')]], eat: [['title(event.item)', t('Item')]], craft: [['title(event.item)', t('Item')], ['event.amount', t('Amount')]], pickup: [['title(event.item)', t('Item')], ['event.amount', t('Amount')]], drop: [['title(event.item)', t('Item')], ['event.amount', t('Amount')]], fish: [['title(event.item)', t('Item')]],
    kill: [['event.name', t('Name of what was defeated')]], attack: [['event.name', t('Name of what was hit')]], talk: [['event.name', t('Name of the creature')]], hurt: [['event.amount', t('Damage')]], death: [['event.text', t('How the player died')]], advancement: [['event.title', t('Advancement')]], level: [['event.to', t('New level')]], world: [['event.to', t('New world')]], chat: [['event.message', t('Chat message')]] };
  function control(f, obj, rule) {
    var key = f[0], kind = f[1], id = 'mb' + Math.random().toString(36).slice(2), input, per = hasPlayer(rule);
    function set(v) { obj[key] = v; keep(); }
    if (key === 'whom') {
      if (!per) return null;
      var opts = f[4].filter(function (o) { return o[0] !== 'target' || rule.when.is === 'command' && rule.when.with === 'player'; });
      f = [key, kind, f[2], f[3], opts];
    }
    if (key === 'where' && f[4][0][0] === 'player') {
      if (!per) { obj.where = 'fixed'; return null; }
      f = [key, kind, f[2], f[3], f[4].filter(function (o) { return o[0] !== 'event' || PLACES.indexOf(rule.when.is) >= 0; })];
      if (obj.where === 'event' && f[4].length < 5) obj.where = 'player';
    }
    if (kind === 'choice') {
      input = h('select', { id: id, onchange: function () { set(input.value); if (/^(with|to|where)$/.test(key)) draw(); } });
      f[4].forEach(function (o) { if (key === 'to' && o[0] === 'target' && rule.when.with !== 'player') return; input.append(h('option', { value: o[0], text: o[1] })); });
      input.value = obj[key];
    } else if (kind === 'world') {
      input = h('select', { id: id, 'data-i18n-skip': true, onchange: function () { set(input.value); } });
      (worldNames.length ? worldNames : ['world']).forEach(function (w) { input.append(h('option', { value: w, text: w })); });
      if (!obj[key]) obj[key] = input.options[0].value; input.value = obj[key];
    } else if (kind === 'number') input = h('input', { id: id, type: 'number', step: 'any', value: obj[key], oninput: function () { set(+input.value); } });
    else if (kind === 'rich' || kind === 'commands' || kind === 'items') input = h('textarea', { id: id, rows: 2, spellcheck: 'false', value: obj[key], oninput: function () { set(input.value); } });
    else input = h('input', { id: id, value: obj[key], maxlength: kind === 'command' && key === 'name' ? 33 : 300, autocomplete: 'off', spellcheck: kind === 'command' || kind === 'code' ? 'false' : null, oninput: function () { set(input.value); } });
    if (obj[key] != null && kind !== 'choice' && kind !== 'world') input.value = obj[key];
    var box = h('div.mod-field' + (/rich|items|commands|code|one/.test(kind) ? '.wide' : ''), null, h('label', { 'for': id, text: f[2] }), input);
    var values = [];
    if (rule.when.is === 'command' && rule.when.with === 'player') values.push(['target.name', t('Name of the other player')]);
    if (rule.when.is === 'command' && rule.when.with === 'text') values.push(['message', t('The text after the command')]);
    if (rule.when.is === 'command' && rule.when.with === 'number') values.push(['number1', t('The number after the command')]);
    values = values.concat(SEEN[rule.when.is] || []);
    if (per && uses(['points'])) values.push(['number(data.player.points)', t('Points')]);
    if (per && uses(['earn', 'charge'])) values.push(['player.balance', t('Money')]);
    if (kind === 'rich' || kind === 'richline') rich(input, { values: values, noPlayer: !per, samples: { 'number(data.player.points)': '12' } });
    if (kind === 'items') items(input);
    if (kind === 'one' || kind === 'id') items(input, true, kind === 'id');
    if (kind === 'sound') sound(input, true);
    if (kind === 'commands' && per) box.append(h('small', { text: t('{player.name} becomes the name of the player.') }));
    if (kind === 'command') { var pre = h('div.mod-slash', null, h('span', { text: '/', 'aria-hidden': 'true' })); input.replaceWith(pre); pre.append(input); }
    return box;
  }
  function fields(def, obj, rule) {
    fill(def, obj);
    var list = (def.fields || []).filter(function (f) { return !/^(world|x|y|z)$/.test(f[0]) || (obj.to === undefined || obj.to === 'place') && (obj.where === undefined || obj.where === 'fixed' || !hasPlayer(rule)); }).map(function (f) { return control(f, obj, rule); }).filter(Boolean);
    return list.length ? h('div.mod-fields', null, list) : null;
  }
  function choose(title, defs, may, done) {
    dialog(title, function (box, close) {
      var q = h('input', { type: 'search', placeholder: t('Search'), 'aria-label': t('Search'), autocomplete: 'off' }), list = h('div.mod-pick-l'), keys = Object.keys(defs).filter(may);
      function show() {
        clear(list); var v = q.value.trim().toLowerCase(), seen = [];
        keys.forEach(function (k) { if (seen.indexOf(defs[k].g) < 0) seen.push(defs[k].g); });
        seen.forEach(function (g) {
          var hits = keys.filter(function (k) { return defs[k].g === g && (!v || (defs[k].label + ' ' + GROUPS[g]).toLowerCase().indexOf(v) >= 0); }); if (!hits.length) return;
          var grid = h('div.mod-choices'); hits.forEach(function (k) { grid.append(h('button', { type: 'button', onclick: function () { close(); done({ is: k }); } }, ico(defs[k].icon), h('span', { text: defs[k].label }))); });
          list.append(h('h4.mod-pick-g', { text: GROUPS[g] }), grid);
        });
        if (!list.firstChild) list.append(h('p.ops-note', { text: t('Nothing found') }));
      }
      q.addEventListener('input', show); q.addEventListener('keydown', function (e) { if (e.key === 'Enter') { var b = list.querySelector('button'); if (b) b.click(); } });
      box.append(h('label.mod-search', null, ico('search'), q), list); show(); if (window.innerWidth > 760) setTimeout(function () { q.focus(); }, 60);
    });
  }
  function part(cls, def, obj, rule, tools) {
    return h('div.mod-part.' + cls, null, h('div.mod-part-h', null, h('span.mod-part-i', null, ico(def.icon)), h('b', { text: def.label }), h('span.mod-part-t', null, tools)), def.note ? h('p.ops-note', { text: def.note }) : null, fields(def, obj, rule));
  }
  function move(list, i, by) { var j = i + by; if (j < 0 || j >= list.length) return; list.splice(j, 0, list.splice(i, 1)[0]); keep(); draw(); }
  function canDo(k, rule) { return (hasPlayer(rule) || !DO[k].per) && (k !== 'cancel' || STOPS.indexOf(rule.when.is) >= 0); }
  function clean(list, rule) { return (list || []).filter(function (s) { if (s.steps) s.steps = clean(s.steps, rule); return DO[s.is] && canDo(s.is, rule); }); }

  /** What happens, one under the other. Repeating and menus have such a list inside. */
  function stepsOf(into, list, rule, add) {
    list.forEach(function (s, k) {
      var def = DO[s.is], el = part('do', def, s, rule, [k > 0 ? iconButton('arrow_upward', t('Move up'), function () { move(list, k, -1); }) : null, k < list.length - 1 ? iconButton('arrow_downward', t('Move down'), function () { move(list, k, 1); }) : null,
        iconButton('content_copy', t('Duplicate'), function () { list.splice(k + 1, 0, JSON.parse(JSON.stringify(s))); keep(); draw(); }), iconButton('delete', t('Remove'), function () { list.splice(k, 1); keep(); draw(); }, '.danger')].filter(Boolean));
      if (def.nest) { s.steps = s.steps || []; var nest = h('div.mod-nest'); stepsOf(nest, s.steps, rule, t('Add what should happen')); el.append(nest); }
      if (s.is === 'menu') el.append(buttons(s, rule));
      into.append(el);
    });
    into.append(button('add', add, function () { choose(t('What should happen?'), DO, function (k) { return canDo(k, rule); }, function (s) { list.push(s); keep(); draw(); }); }, '.add'));
  }
  var openButton = {};
  function buttons(s, rule) {
    var box = h('div.mod-nest.menu'), rows = Math.max(1, Math.min(6, Math.round(+s.rows) || 3)), grid = h('div.mod-slots', { role: 'group', 'aria-label': t('Buttons of the menu') });
    s.buttons = s.buttons || []; if (!s.key) s.key = Math.random().toString(36).slice(2);
    var now = openButton[s.key];
    for (var i = 1; i <= rows * 9; i++) (function (slot) {
      var b = s.buttons.filter(function (x) { return +x.slot === slot; })[0];
      grid.append(h('button', { type: 'button', 'aria-label': t('Place {0}', slot) + (b ? ': ' + pretty(first(b.item)) : ''), 'aria-pressed': String(now === slot), onclick: function () { if (!b) s.buttons.push({ item: 'compass', name: '&e…', lore: '', slot: slot, close: 'yes', steps: [] }); openButton[s.key] = slot; keep(); draw(); } }, b ? picture(first(b.item) || 'stone', 30) : null));
    })(i);
    box.append(h('p.ops-note', { text: t('Click a place to put a button there.') }), grid);
    var b = s.buttons.filter(function (x) { return +x.slot === now; })[0];
    if (b) {
      b.steps = b.steps || [];
      var def = { icon: 'smart_button', label: t('Place {0}', b.slot), fields: [['item', 'one', t('Item'), 'compass'], ['close', 'choice', t('Close the menu afterwards'), 'yes', [['yes', t('Yes')], ['no', t('No')]]], ['name', 'richline', t('Name'), ''], ['lore', 'rich', t('Small text below'), '']] };
      var el = part('do', def, b, rule, iconButton('delete', t('Remove'), function () { s.buttons.splice(s.buttons.indexOf(b), 1); keep(); draw(); }, '.danger')), nest = h('div.mod-nest');
      stepsOf(nest, b.steps, rule, t('Add what the button does')); el.append(nest); box.append(el);
    }
    return box;
  }
  function ruleCard(rule, i) {
    var card = h('section.mod-rule', { 'aria-label': t('Block {0}', i + 1) });
    card.append(h('div.mod-rule-h', null, h('span', { text: t('Block {0}', i + 1) }), h('span.mod-part-t', null, iconButton('content_copy', t('Duplicate'), function () { var c = JSON.parse(JSON.stringify(rule)); if (c.when.is === 'command') c.when.name += '2'; model.rules.splice(i + 1, 0, c); keep(); draw(); }), model.rules.length > 1 ? iconButton('delete', t('Remove this block'), function () { model.rules.splice(i, 1); keep(); draw(); }, '.danger') : null)));
    card.append(h('div.mod-word.w', { text: t('When') }));
    card.append(part('when', WHEN[rule.when.is], rule.when, rule, button('swap_horiz', t('Change'), function () {
      choose(t('When should something happen?'), WHEN, function () { return true; }, function (w) {
        rule.when = w; if (!hasPlayer(rule)) rule.only = rule.only.filter(function (c) { return !ONLY[c.is].per; });
        rule.steps = clean(rule.steps, rule); if (rule.other) rule.other = clean(rule.other, rule);
        keep(); draw();
      });
    }, '.small')));
    if (rule.only.length) card.append(h('div.mod-word.o', null, h('span', { text: t('But only if') }), rule.only.length > 1 ? h('span.mod-any', null, [[false, t('all of this fits')], [true, t('one of this fits')]].map(function (o) { return h('button', { type: 'button', 'aria-pressed': String(!!rule.any === o[0]), text: o[1], onclick: function () { rule.any = o[0]; keep(); draw(); } }); })) : null));
    rule.only.forEach(function (c, k) {
      card.append(part('only', ONLY[c.is], c, rule, [c.is === 'pause' ? null : h('button.mod-not', { type: 'button', 'aria-pressed': String(!!c.not), text: t('Is not'), title: t('Turn it around'), onclick: function () { c.not = !c.not; keep(); draw(); } }), iconButton('delete', t('Remove'), function () { rule.only.splice(k, 1); keep(); draw(); }, '.danger')].filter(Boolean)));
    });
    var addOnly = button('add', t('Add a condition'), function () { choose(t('Only if ...'), ONLY, function (k) { return hasPlayer(rule) || !ONLY[k].per; }, function (c) { rule.only.push(c); keep(); draw(); }); }, '.small.ghost');
    card.append(addOnly, h('div.mod-word.d', { text: t('Then') }));
    stepsOf(card, rule.steps, rule, t('Add what should happen'));
    var special = rule.only.length || /^(first|sneak|glide|level|chat|break|place|click|kill|attack|talk|eat|craft|pickup|drop|fish)$/.test(rule.when.is);
    if (rule.other) {
      card.append(h('div.mod-word.e', null, h('span', { text: t('Otherwise') }), iconButton('delete', t('Remove'), function () { delete rule.other; keep(); draw(); }, '.danger')));
      stepsOf(card, rule.other, rule, t('Add what happens otherwise'));
    } else if (rule.only.length && special) card.append(button('alt_route', t('Add an “otherwise”'), function () { rule.other = []; keep(); draw(); }, '.small.ghost'));
    return card;
  }

  var sum = h('div.mod-sum');
  /** The module in one sentence per block, so everyone can check it by reading. */
  function outline() {
    clear(sum);
    var p = problem();
    model.rules.forEach(function (r) {
      var w = WHEN[r.when.is].label + (r.when.is === 'command' ? ' (/' + r.when.name + ')' : r.when.is === 'every' ? ' (' + r.when.minutes + ' min)' : r.when.is === 'at' ? ' (' + r.when.times + ')' : '');
      function lines(l) { return l.map(function (s) { return h('li', null, h('span', { text: DO[s.is].label }), s.steps && s.steps.length ? h('ul', null, lines(s.steps)) : null); }); }
      sum.append(h('div.mod-sum-r', null, h('b', { text: w }), h('ul', null, r.only.map(function (c) { return h('li.o', { text: (c.not ? t('Is not') + ': ' : '') + ONLY[c.is].label }); }), lines(r.steps), r.other && r.other.length ? h('li.e', null, h('span', { text: t('Otherwise') }), h('ul', null, lines(r.other))) : null)));
    });
    if (p) sum.prepend(h('p.mod-warn', null, ico('error'), h('span', { text: p })));
  }
  function send(to) {
    var p = problem(); if (p) { toast(p); outline(); return; }
    if (edited) { model.id = stage.dataset.id; }
    model.build = (model.build || 0) + 1;
    var def = compile(), url = '/modules/' + def.id;
    all('.mod-send button').forEach(function (b) { b.disabled = true; });
    function post(data) { return fetch('/action', { method: 'POST', credentials: 'same-origin', headers: { Accept: 'application/json', 'Content-Type': 'application/x-www-form-urlencoded' }, body: new URLSearchParams(data).toString() }).then(function (r) { return r.json(); }); }
    post({ action: 'modules_upload', file: JSON.stringify(def), 'new': edited ? '' : '1' }).then(function (r) {
      if (!r.ok) throw r.message;
      return to === 'test' ? post({ action: 'modules_state', id: def.id, to: 'test', testers: tester.value }) : to === 'on' ? post({ action: 'modules_state', id: def.id, to: 'on' }) : r;
    }).then(function (r) {
      if (!r.ok) throw r.message;
      try { localStorage.removeItem(KEY); } catch (e) { /* private window */ }
      dirty = false; location.href = (window.dashBasePath || '') + url + '?msg=' + encodeURIComponent(r.message);
    }).catch(function (m) { all('.mod-send button').forEach(function (b) { b.disabled = false; }); toast(typeof m === 'string' ? m : t('That did not work. Please try again.')); });
  }

  /** Hands the module over to the block builder. */
  function blocks() {
    var m = compile(); if (!m.name) m.name = t('My module'); if (!m.about) m.about = m.name; if (edited) m.id = stage.dataset.id;
    try { sessionStorage.setItem('dash-studio-open', JSON.stringify({ module: m, id: edited ? stage.dataset.id : '' })); } catch (e) { return; }
    dirty = false; location.href = window.dashUrl ? window.dashUrl('/modules/blocks') : '/modules/blocks';
  }
  var tester = h('input', { value: stage.dataset.user, autocomplete: 'off', 'data-i18n-skip': true });
  function draw() {
    var scroller = document.getElementById('dash-content'), y = scroller ? scroller.scrollTop : 0;
    clear(stage);
    if (!model) return start();
    var name = h('input', { value: model.name, maxlength: 40, autocomplete: 'off', placeholder: t('For example: Welcome gift'), oninput: function () { model.name = name.value; keep(); } });
    var about = h('input', { value: model.about, maxlength: 300, autocomplete: 'off', placeholder: t('One sentence for your team'), oninput: function () { model.about = about.value; keep(); } });
    var icons = h('div.mod-icons', { role: 'group', 'aria-label': t('Picture') });
    ICONS.forEach(function (i) { icons.append(h('button', { type: 'button', 'aria-label': i, 'aria-pressed': String(i === model.icon), onclick: function () { model.icon = i; keep(); all('button', icons).forEach(function (b) { b.setAttribute('aria-pressed', String(b.getAttribute('aria-label') === i)); }); } }, ico(i))); });
    var left = h('div.ops-main', null, h('section.ops-card.mod-basics', null, h('label.mod-field', null, h('span', { text: t('Name') }), name), h('label.mod-field', null, h('span', { text: t('What does it do?') }), about), h('div.mod-field.wide', null, h('span', { text: t('Picture') }), icons)),
      model.rules.map(ruleCard), button('add', t('Add another block'), function () { model.rules.push({ when: { is: 'join' }, only: [], steps: [] }); keep(); draw(); }, '.add.big'));
    var right = h('div.ops-side', null, h('section.ops-card.mod-sticky', null, h('h3', { text: t('Your module') }), sum,
      h('div.mod-send', null, h('label.mod-field', null, h('span', { text: t('Your name in Minecraft') }), tester), button('science', t('Try it alone first'), function () { send('test'); }, '.fill'), button('check_circle', t('Switch on for everyone'), function () { send('on'); }), button('save', t('Only save'), function () { send(''); }, '.ghost')),
      h('div.mod-more', null, button('route', t('Open in the advanced builder'), blocks, '.ghost.small'), h('p.ops-note', { text: t('There you can do even more: with cards and lines, or with blocks like in Scratch.') })),
      h('p.ops-note', { text: t('When you try it alone, only you notice the module. Nothing can break.') })));
    stage.append(h('div.ops-cols', null, left, right)); selects(stage);
    outline(); if (scroller) scroller.scrollTo({ top: y, behavior: 'instant' });
  }
  function start() {
    var draft = null; try { draft = JSON.parse(localStorage.getItem(KEY)); } catch (e) { /* none */ }
    var grid = h('div.mod-choices.big');
    if (draft && draft.rules) grid.append(h('button.draft', { type: 'button', onclick: function () { model = draft; draw(); } }, ico('edit_note'), h('span', null, h('b', { text: t('Continue your draft') }), h('small', { text: draft.name || t('No name yet'), 'data-i18n-skip': true }))));
    START.forEach(function (s, i) {
      grid.append(h('button', { type: 'button', onclick: function () { model = { name: i === START.length - 1 ? '' : s.name, about: i === START.length - 1 ? '' : s.about, icon: s.icon === 'add_circle' ? 'star' : s.icon, rules: JSON.parse(JSON.stringify(s.rules)) }; keep(); draw(); } }, ico(s.icon), h('span', null, h('b', { text: s.name }), h('small', { text: s.about }))));
    });
    stage.append(h('section.ops-card', null, h('h3.mod-h', { text: t('What do you want to build?') }), h('p.ops-sub', { text: t('Pick something similar. You can change everything afterwards.') }), grid, h('p.ops-note', null, t('You want to do even more?') + ' ', h('a', { href: '/modules/blocks', text: t('Open the advanced builder') }))));
  }
  if (edited) model = edited;
  window.addEventListener('beforeunload', function (e) { if (dirty && edited && document.contains(stage)) e.preventDefault(); });
  draw();
})();
