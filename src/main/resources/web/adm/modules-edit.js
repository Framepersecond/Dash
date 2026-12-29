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
    var s = text.replace(/\{\{/g, '\u0001').replace(/\{([^{}]*)\}/g, function (m, f) { return sample(f, own); }).replace(/\u0001/g, '{');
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
        if (c[0] === '#') { color = c; st = {}; } else if (COLORS[c]) { color = COLORS[c]; st = {}; } else if (c === 'r') { color = '#FFFFFF'; st = {}; } else st[c] = true;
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
  function items(field, one) {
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
      if (kind === 'items' || kind === 'item') items(f, kind === 'item'); else if (kind === 'sound') sound(f); else if (kind === 'worlds') worlds(f); else if (kind === 'rich') rich(f, { values: own(f) });
    });
    selects(from);
  }
  root.__enhance = enhance;
  enhance(root);

  // ================================================================== the builder
  var stage = root.querySelector('[data-mod-builder]');
  if (!stage) return;

  /* Fields: [key, kind, label, standard, options]. */
  var WHEN = {
    command: { icon: 'terminal', label: t('A player types a command'), fields: [['name', 'command', t('Command'), 'hello'], ['who', 'choice', t('Who may use it'), 'everyone', [['everyone', t('Everyone')], ['team', t('Team (operators)')]]], ['with', 'choice', t('What comes after the command'), '', [['', t('Nothing')], ['player', t('The name of a player')], ['text', t('Any text')]]], ['wait', 'number', t('Seconds until it can be used again'), 0]] },
    first: { icon: 'person_add', label: t('A new player joins for the first time') },
    join: { icon: 'login', label: t('A player joins') },
    quit: { icon: 'logout', label: t('A player leaves') },
    death: { icon: 'skull', label: t('A player dies') },
    respawn: { icon: 'restart_alt', label: t('A player respawns') },
    chat: { icon: 'chat', label: t('A player writes a word in the chat'), fields: [['word', 'line', t('Word'), 'hello']] },
    sneak: { icon: 'keyboard_arrow_down', label: t('A player starts to sneak') },
    every: { icon: 'schedule', label: t('Again and again after some time'), fields: [['minutes', 'number', t('Every how many minutes'), 10]] }
  };
  var ONLY = {
    chance: { icon: 'casino', label: t('By chance'), fields: [['percent', 'number', t('Chance in percent'), 50]] },
    world: { icon: 'public', label: t('The player is in this world'), fields: [['world', 'world', t('World'), '']] },
    team: { icon: 'shield_person', label: t('The player belongs to the team') },
    rich: { icon: 'savings', label: t('The player has at least this much money'), fields: [['amount', 'number', t('Amount'), 100]] },
    level: { icon: 'trending_up', label: t('The player has at least this level'), fields: [['level', 'number', t('Level'), 10]] },
    played: { icon: 'hourglass_top', label: t('The player has played at least this long'), fields: [['hours', 'number', t('Hours'), 10]] },
    pause: { icon: 'timer', label: t('Not again for the same player for some time'), fields: [['minutes', 'number', t('Minutes'), 60]] },
    crowd: { icon: 'groups', label: t('Enough players are online'), fields: [['count', 'number', t('Players online'), 5]] }
  };
  var WHOM = ['whom', 'choice', t('For whom'), '', [['', t('This player')], ['all', t('Everyone online')], ['target', t('The player named after the command')]]];
  var DO = {
    tell: { icon: 'chat_bubble', label: t('Send a message'), fields: [['text', 'rich', t('Message'), '&aHello &f{player.name}&a!'], WHOM] },
    title: { icon: 'title', label: t('Show big text on the screen'), fields: [['text', 'richline', t('Big text'), '&6&lWelcome!'], ['sub', 'richline', t('Small text below'), ''], WHOM] },
    actionbar: { icon: 'short_text', label: t('Show text above the hotbar'), fields: [['text', 'richline', t('Text'), '&eHello!'], WHOM] },
    give: { icon: 'redeem', label: t('Give items'), fields: [['items', 'items', t('Items'), 'bread 5'], WHOM] },
    sound: { icon: 'volume_up', label: t('Play a sound'), fields: [['sound', 'sound', t('Sound'), 'entity.player.levelup'], WHOM] },
    heal: { icon: 'favorite', label: t('Heal and feed'), fields: [WHOM] },
    effect: { icon: 'science', label: t('Give a potion effect'), fields: [['effect', 'choice', t('Effect'), 'speed', [['speed', t('Speed')], ['jump_boost', t('Jump boost')], ['regeneration', t('Regeneration')], ['strength', t('Strength')], ['resistance', t('Resistance')], ['fire_resistance', t('Fire resistance')], ['water_breathing', t('Water breathing')], ['night_vision', t('Night vision')], ['invisibility', t('Invisibility')], ['slow_falling', t('Slow falling')], ['glowing', t('Glowing')], ['haste', t('Haste')]]], ['seconds', 'number', t('Seconds'), 30], ['level', 'number', t('Level'), 1], WHOM] },
    teleport: { icon: 'near_me', label: t('Teleport'), fields: [['to', 'choice', t('Where to'), 'place', [['place', t('To a fixed place')], ['target', t('To the player named after the command')], ['random', t('To a random safe place')]]], ['world', 'world', t('World'), ''], ['x', 'number', 'X', 0], ['y', 'number', 'Y', 80], ['z', 'number', 'Z', 0]] },
    fly: { icon: 'flight', label: t('Flying on or off'), fields: [['on', 'choice', t('Flying'), 'swap', [['swap', t('Switch between on and off')], ['on', t('On')], ['off', t('Off')]]], WHOM] },
    earn: { icon: 'payments', label: t('Give money'), fields: [['amount', 'number', t('Amount'), 50], WHOM] },
    charge: { icon: 'shopping_cart', label: t('Costs money'), fields: [['amount', 'number', t('Price'), 50], ['poor', 'richline', t('Message when the player has too little. Then it stops here.'), '&cThis costs 50. You have {player.balance}.']] },
    perform: { icon: 'keyboard_command_key', label: t('The player runs a command'), fields: [['command', 'command', t('Command'), 'spawn']] },
    points: { icon: 'stars', label: t('Count points'), fields: [['by', 'number', t('How many points (minus takes some away)'), 1]] },
    console: { icon: 'terminal', label: t('Run console commands'), fields: [['commands', 'commands', t('Console commands, one per line'), 'give {player.name} bread 1']] },
    cancel: { icon: 'block', label: t('Hide the chat message') },
    wait: { icon: 'hourglass_empty', label: t('Wait'), fields: [['seconds', 'number', t('Seconds'), 3]] }
  };
  var START = [
    { icon: 'waving_hand', name: t('Welcome gift'), about: t('New players get items and a warm welcome.'), rules: [{ when: { is: 'first' }, only: [], steps: [{ is: 'title', text: '&6&l' + t('Welcome!'), sub: '&f{player.name}' }, { is: 'give', items: 'bread 16\nstone_sword\ntorch 16' }, { is: 'tell', text: '&a{player.name}', whom: 'all' }] }] },
    { icon: 'terminal', name: t('My own command'), about: t('A command that shows a text.'), rules: [{ when: { is: 'command', name: 'discord' }, only: [], steps: [{ is: 'tell', text: '&9&lDiscord &8» &f[[discord.gg/example|https://discord.gg/example]]' }] }] },
    { icon: 'campaign', name: t('Announcement'), about: t('A message for everyone every few minutes.'), rules: [{ when: { is: 'every', minutes: 15 }, only: [{ is: 'crowd', count: 1 }], steps: [{ is: 'tell', text: '&e&lTip &8» &f/spawn', whom: 'all' }] }] },
    { icon: 'casino', name: t('Lucky block'), about: t('With some luck a command gives a prize.'), rules: [{ when: { is: 'command', name: 'luck', wait: 3600 }, only: [{ is: 'chance', percent: 25 }], steps: [{ is: 'give', items: 'diamond 1' }, { is: 'sound', sound: 'ui.toast.challenge_complete' }, { is: 'tell', text: '&b{player.name} &f+1 &bDiamond', whom: 'all' }] }] },
    { icon: 'emoji_events', name: t('Reward for playing'), about: t('Everyone online gets something regularly.'), rules: [{ when: { is: 'every', minutes: 30 }, only: [], steps: [{ is: 'give', items: 'emerald 1', whom: 'all' }, { is: 'actionbar', text: '&a+1 Emerald', whom: 'all' }] }] },
    { icon: 'add_circle', name: t('Start empty'), about: t('Put everything together yourself.'), rules: [{ when: { is: 'command', name: 'hello' }, only: [], steps: [{ is: 'tell', text: '&aHello &f{player.name}&a!' }] }] }];
  var ICONS = ['redeem', 'terminal', 'campaign', 'casino', 'emoji_events', 'waving_hand', 'star', 'favorite', 'bolt', 'pets', 'swords', 'castle', 'forest', 'sailing', 'celebration', 'music_note', 'rocket_launch', 'diamond', 'shield', 'groups'];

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
  function hasPlayer(rule) { return rule.when.is !== 'every'; }
  function compile() {
    var out = { format: 1, id: model.id || slug(model.name), name: model.name.trim(), version: '1.0.' + (model.build || 0), author: stage.dataset.user, about: (model.about || model.name).trim(), icon: model.icon, category: 'Other', '//': { builder: 1, model: model }, commands: [], events: [], timers: [] };
    if (model.rules.some(function (r) { return r.steps.some(function (s) { return s.is === 'points'; }); })) out.share = true;
    model.rules.forEach(function (rule, ri) {
      var w = fill(WHEN[rule.when.is], rule.when), conds = [], after = [], steps = [], per = hasPlayer(rule);
      if (w.is === 'first') conds.push('event.first');
      if (w.is === 'sneak') conds.push('event.sneaking');
      if (w.is === 'chat') conds.push('contains(event.message, ' + lit(w.word) + ')');
      rule.only.forEach(function (c, ci) {
        fill(ONLY[c.is], c);
        if (c.is === 'chance') conds.push('random(1, 100) <= ' + num(c.percent, 0, 100));
        else if (c.is === 'crowd') conds.push('server.online >= ' + num(c.count, 0, 10000));
        else if (!per) return;
        else if (c.is === 'world') conds.push('player.world == ' + lit(c.world || worldNames[0] || 'world'));
        else if (c.is === 'rich') conds.push('player.money >= ' + num(c.amount, 0, 1e9));
        else if (c.is === 'team') conds.push('player.op');
        else if (c.is === 'level') conds.push('player.level >= ' + num(c.level, 0, 100000));
        else if (c.is === 'played') conds.push('player.playtime >= ' + Math.round(num(c.hours, 0, 100000) * 3600));
        else if (c.is === 'pause') { var key = 'data.player.pause' + ri + '_' + ci; conds.push('now() >= number(' + key + ')'); after.push({ set: key, to: 'now() + ' + Math.round(num(c.minutes, 0, 525600) * 60) }); }
      });
      rule.steps.forEach(function (s) {
        fill(DO[s.is], s);
        var target = s.whom === 'target' && w.is === 'command' && w.with === 'player', many = s.whom === 'all' || !per, f = many ? 'online()' : target ? 'target' : null;
        function add(step) { if (f) step.for = f; steps.push(step); }
        if (s.is === 'tell') String(s.text).split('\n').forEach(function (l) { if (many) steps.push({ broadcast: l }); else add({ tell: l }); });
        else if (s.is === 'title') add(s.sub ? { title: s.text, subtitle: s.sub } : { title: s.text });
        else if (s.is === 'actionbar') add({ actionbar: s.text });
        else if (s.is === 'give') { var list = String(s.items).split('\n').filter(function (x) { return x.trim(); }); if (list.length) add({ give: '[' + list.map(lit).join(', ') + ']' }); }
        else if (s.is === 'sound') add({ sound: s.sound });
        else if (s.is === 'heal') { add({ heal: 'true' }); add({ feed: 'true' }); }
        else if (s.is === 'effect') add({ effect: 'minecraft:' + s.effect, seconds: String(num(s.seconds, 1, 86400)), level: String(num(s.level, 1, 255)) });
        else if (s.is === 'fly') add({ fly: s.on === 'on' ? 'true' : s.on === 'off' ? 'false' : many ? 'true' : target ? '!target.canfly' : '!player.canfly' });
        else if (s.is === 'wait') steps.push({ wait: String(num(s.seconds, 0.1, 3600)) });
        else if (s.is === 'console') String(s.commands).split('\n').forEach(function (l) { l = l.trim().replace(/^\/+/, ''); if (l) steps.push({ command: l }); });
        else if (s.is === 'cancel') { if (w.is === 'chat') steps.push({ cancel: true }); }
        else if (s.is === 'earn') add({ earn: String(num(s.amount, 0, 1e9)) });
        else if (!per) return;
        else if (s.is === 'charge') steps.push({ charge: String(num(s.amount, 0, 1e9)), 'else': [{ tell: s.poor || '&c' + num(s.amount, 0, 1e9) }] });
        else if (s.is === 'perform') { var line = String(s.command).trim().replace(/^\/+/, ''); if (line) steps.push({ perform: line }); }
        else if (s.is === 'points') steps.push({ add: 'data.player.points', by: String(num(s.by, -1e6, 1e6)) });
        else if (s.is === 'teleport') steps.push(s.to === 'random' ? { spread: '3000', min: '200' } : { teleport: s.to === 'target' && w.with === 'player' ? 'target' : 'place(' + [lit(s.world || worldNames[0] || 'world'), num(s.x, -3e7, 3e7), num(s.y, -2048, 2048), num(s.z, -3e7, 3e7)].join(', ') + ')' });
      });
      steps = after.concat(steps);
      if (conds.length) steps = [{ 'if': conds.join(' && '), then: steps }];
      if (w.is === 'command') {
        var c = { name: String(w.name).toLowerCase().replace(/^\/+/, ''), about: (model.about || model.name).slice(0, 120), who: w.who, do: steps };
        if (+w.wait > 0) c.cooldown = String(num(w.wait, 0, 31536000));
        if (w.with) c.args = [{ name: w.with === 'player' ? 'target' : 'message', type: w.with }];
        out.commands.push(c);
      } else if (w.is === 'every') out.timers.push({ seconds: Math.round(num(w.minutes, 0.05, 1440) * 60), 'for': 'server', do: steps });
      else out.events.push({ on: w.is === 'first' ? 'join' : w.is, do: steps });
    });
    return out;
  }
  /** What is still missing, in plain words; empty when everything is fine. */
  function problem() {
    if (!model.name.trim()) return t('Give your module a name.');
    var names = {};
    for (var i = 0; i < model.rules.length; i++) {
      var r = model.rules[i];
      if (!r.steps.length) return t('Block {0}: say what should happen.', i + 1);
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
  function control(f, obj, rule) {
    var key = f[0], kind = f[1], id = 'mb' + Math.random().toString(36).slice(2), input;
    function set(v) { obj[key] = v; keep(); }
    if (key === 'whom') {
      var per = hasPlayer(rule); if (!per) return null;
      var opts = f[4].filter(function (o) { return o[0] !== 'target' || rule.when.is === 'command' && rule.when.with === 'player'; });
      f = [key, kind, f[2], f[3], opts];
    }
    if (kind === 'choice') {
      input = h('select', { id: id, onchange: function () { set(input.value); if (key === 'with' || key === 'to') draw(); } });
      f[4].forEach(function (o) { if (key === 'to' && o[0] === 'target' && rule.when.with !== 'player') return; input.append(h('option', { value: o[0], text: o[1] })); });
      input.value = obj[key];
    } else if (kind === 'world') {
      input = h('select', { id: id, 'data-i18n-skip': true, onchange: function () { set(input.value); } });
      (worldNames.length ? worldNames : ['world']).forEach(function (w) { input.append(h('option', { value: w, text: w })); });
      if (!obj[key]) obj[key] = input.options[0].value; input.value = obj[key];
    } else if (kind === 'number') input = h('input', { id: id, type: 'number', step: 'any', value: obj[key], oninput: function () { set(+input.value); } });
    else if (kind === 'rich' || kind === 'commands' || kind === 'items') input = h('textarea', { id: id, rows: 2, spellcheck: 'false', value: obj[key], oninput: function () { set(input.value); } });
    else input = h('input', { id: id, value: obj[key], maxlength: kind === 'command' && key === 'name' ? 33 : 300, autocomplete: 'off', spellcheck: kind === 'command' ? 'false' : null, oninput: function () { set(input.value); } });
    if (obj[key] != null && kind !== 'choice' && kind !== 'world') input.value = obj[key];
    var box = h('div.mod-field' + (/rich|items|commands/.test(kind) ? '.wide' : ''), null, h('label', { 'for': id, text: f[2] }), input);
    var values = [];
    if (rule.when.is === 'command' && rule.when.with === 'player') values.push(['target.name', t('Name of the other player')]);
    if (rule.when.is === 'command' && rule.when.with === 'text') values.push(['message', t('The text after the command')]);
    if (hasPlayer(rule) && model.rules.some(function (r) { return r.steps.some(function (s) { return s.is === 'points'; }); })) values.push(['number(data.player.points)', t('Points')]);
    if (hasPlayer(rule) && model.rules.some(function (r) { return r.steps.some(function (s) { return s.is === 'earn' || s.is === 'charge'; }); })) values.push(['player.balance', t('Money')]);
    if (kind === 'rich' || kind === 'richline') rich(input, { values: values, noPlayer: !hasPlayer(rule), samples: { 'number(data.player.points)': '12' } });
    if (kind === 'items') items(input);
    if (kind === 'sound') sound(input, true);
    if (kind === 'commands' && hasPlayer(rule)) box.append(h('small', { text: t('{player.name} becomes the name of the player.') }));
    if (kind === 'command') { var pre = h('div.mod-slash', null, h('span', { text: '/', 'aria-hidden': 'true' })); input.replaceWith(pre); pre.append(input); }
    return box;
  }
  function fields(def, obj, rule) {
    fill(def, obj);
    var list = (def.fields || []).filter(function (f) { return obj.is !== 'teleport' || obj.to === 'place' || f[0] === 'to'; }).map(function (f) { return control(f, obj, rule); }).filter(Boolean);
    return list.length ? h('div.mod-fields', null, list) : null;
  }
  function choose(title, defs, may, done) {
    dialog(title, function (box, close) {
      var grid = h('div.mod-choices');
      Object.keys(defs).forEach(function (k) { if (may(k)) grid.append(h('button', { type: 'button', onclick: function () { close(); done({ is: k }); } }, ico(defs[k].icon), h('span', { text: defs[k].label }))); });
      box.append(grid);
    });
  }
  function part(cls, def, obj, rule, tools) {
    return h('div.mod-part.' + cls, null, h('div.mod-part-h', null, h('span.mod-part-i', null, ico(def.icon)), h('b', { text: def.label }), h('span.mod-part-t', null, tools)), fields(def, obj, rule));
  }
  function move(list, i, by) { var j = i + by; if (j < 0 || j >= list.length) return; list.splice(j, 0, list.splice(i, 1)[0]); keep(); draw(); }
  function perOnly(k) { return ['world', 'team', 'rich', 'level', 'played', 'pause'].indexOf(k) >= 0; }
  function perStep(k) { return ['points', 'teleport', 'charge', 'perform'].indexOf(k) >= 0; }

  function ruleCard(rule, i) {
    var card = h('section.mod-rule', { 'aria-label': t('Block {0}', i + 1) });
    card.append(h('div.mod-rule-h', null, h('span', { text: t('Block {0}', i + 1) }), model.rules.length > 1 ? iconButton('delete', t('Remove this block'), function () { model.rules.splice(i, 1); keep(); draw(); }, '.danger') : null));
    card.append(h('div.mod-word.w', { text: t('When') }));
    card.append(part('when', WHEN[rule.when.is], rule.when, rule, button('swap_horiz', t('Change'), function () {
      choose(t('When should something happen?'), WHEN, function () { return true; }, function (w) {
        rule.when = w; if (w.is === 'every') { rule.only = rule.only.filter(function (c) { return !perOnly(c.is); }); rule.steps = rule.steps.filter(function (s) { return !perStep(s.is); }); }
        if (w.is !== 'chat') rule.steps = rule.steps.filter(function (s) { return s.is !== 'cancel'; });
        keep(); draw();
      });
    }, '.small')));
    if (rule.only.length) card.append(h('div.mod-word.o', { text: t('But only if') }));
    rule.only.forEach(function (c, k) { card.append(part('only', ONLY[c.is], c, rule, iconButton('delete', t('Remove'), function () { rule.only.splice(k, 1); keep(); draw(); }, '.danger'))); });
    var addOnly = button('add', t('Add a condition'), function () { choose(t('Only if ...'), ONLY, function (k) { return hasPlayer(rule) || !perOnly(k); }, function (c) { rule.only.push(c); keep(); draw(); }); }, '.small.ghost');
    card.append(addOnly, h('div.mod-word.d', { text: t('Then') }));
    rule.steps.forEach(function (s, k) {
      card.append(part('do', DO[s.is], s, rule, [k > 0 ? iconButton('arrow_upward', t('Move up'), function () { move(rule.steps, k, -1); }) : null, k < rule.steps.length - 1 ? iconButton('arrow_downward', t('Move down'), function () { move(rule.steps, k, 1); }) : null,
        iconButton('delete', t('Remove'), function () { rule.steps.splice(k, 1); keep(); draw(); }, '.danger')].filter(Boolean)));
    });
    card.append(button('add', t('Add what should happen'), function () { choose(t('What should happen?'), DO, function (k) { return (hasPlayer(rule) || !perStep(k)) && (k !== 'cancel' || rule.when.is === 'chat'); }, function (s) { rule.steps.push(s); keep(); draw(); }); }, '.add'));
    return card;
  }

  var sum = h('div.mod-sum');
  /** The module in one sentence per block, so everyone can check it by reading. */
  function outline() {
    clear(sum);
    var p = problem();
    model.rules.forEach(function (r) {
      var w = WHEN[r.when.is].label + (r.when.is === 'command' ? ' (/' + r.when.name + ')' : r.when.is === 'every' ? ' (' + r.when.minutes + ' min)' : '');
      sum.append(h('div.mod-sum-r', null, h('b', { text: w }), h('ul', null, r.only.map(function (c) { return h('li.o', { text: ONLY[c.is].label }); }), r.steps.map(function (s) { return h('li', { text: DO[s.is].label }); }))));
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
      dirty = false; location.href = url + '?msg=' + encodeURIComponent(r.message);
    }).catch(function (m) { all('.mod-send button').forEach(function (b) { b.disabled = false; }); toast(typeof m === 'string' ? m : t('That did not work. Please try again.')); });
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
    stage.append(h('section.ops-card', null, h('h3.mod-h', { text: t('What do you want to build?') }), h('p.ops-sub', { text: t('Pick something similar. You can change everything afterwards.') }), grid));
  }
  if (edited) model = edited;
  window.addEventListener('beforeunload', function (e) { if (dirty && edited && document.contains(stage)) e.preventDefault(); });
  draw();
})();
