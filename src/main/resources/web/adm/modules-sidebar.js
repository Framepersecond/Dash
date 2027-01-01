/* The page of the official module "Sidebar": several boards, moving titles, lines with a condition and a live preview.
 * It writes into the normal fields of the form, so saving works as everywhere. ModulesPage collects the texts in t(). */
(function () {
  'use strict';
  var root = document.querySelector('.mod'), form = root && root.querySelector('[data-mod-form]'), T = root && root.__tools;
  if (!form || !T || form.__side) return;
  form.__side = true;
  var t = T.t, h = T.h, ico = T.ico, clear = T.clear, iconButton = T.iconButton, button = T.button, MAX = 15;
  function native(id) { return form.querySelector('[name="s.' + id + '"]'); }
  var F = { title: native('title'), animation: native('animation'), lines: native('lines'), worlds: native('worlds'), boards: native('boards') };
  if (!F.title || !F.animation || !F.lines || !F.worlds || !F.boards) return;
  var edit = !F.title.disabled, ranks = (T.groups.rank || []).map(function (n, i) { return [T.groups.id[i], n]; }), roles = T.groups.role || [];
  var KINDS = [['none', t('No movement')], ['wave', t('Light runs through')], ['rainbow', t('Rainbow')], ['blink', t('Blink')], ['type', t('Typewriter')]];
  function same(p) { p = p || {}; p.translate = 'no'; p['data-i18n-skip'] = true; return p; }
  function words(v) { return Array.isArray(v) ? v.slice() : String(v || '').split('\n').map(function (x) { return x.trim(); }).filter(Boolean); }

  // ------------------------------------------------------------------ the boards
  function line(s) { var m = /^\{\?((?:'[^']*'|"[^"]*"|[^}'"])*)\}/.exec(s); return m ? { when: m[1].trim(), text: s.slice(m[0].length) } : { when: '', text: s }; }
  function board(o) { return { name: o.name || '', worlds: words(o.worlds), rank: o.rank || '', title: o.title || '', animation: o.animation || 'none', lines: (Array.isArray(o.lines) ? o.lines : String(o.lines || '').split('\n')).map(line) }; }
  var boards = [board({ title: F.title.value, animation: F.animation.value, lines: F.lines.value, worlds: F.worlds.value })].concat((JSON.parse(F.boards.value || '[]')).map(board));
  var now = 0, active = null;

  // the normal fields stay in the form, but out of sight
  var card = F.title.closest('.ops-card'), stage = h('div.msb'), store = h('div', { hidden: true }), table = F.boards.closest('[data-mod-table]');
  [F.title, F.animation, F.lines, F.worlds].forEach(function (f) { var w = f.closest('.mod-field'); if (w && !store.contains(w)) { if (!stage.parentNode) w.before(stage); store.append(w); } });
  store.append(F.boards); if (table) table.remove(); card.append(store);
  function text(b) { return b.lines.map(function (l) { return (l.when ? '{?' + l.when + '}' : '') + l.text; }); }
  function write() {
    var b = boards[0]; F.title.value = b.title; F.animation.value = b.animation; F.lines.value = text(b).join('\n'); F.worlds.value = b.worlds.join('\n');
    F.boards.value = JSON.stringify(boards.slice(1).map(function (x) { return { name: x.name, worlds: x.worlds, rank: x.rank, title: x.title, animation: x.animation, lines: text(x) }; }));
    F.title.dispatchEvent(new Event('input', { bubbles: true })); drawPreview();
  }

  // ------------------------------------------------------------------ the preview
  function letters(s) { var out = []; Array.prototype.forEach.call(T.mc(s).childNodes, function (n) { if (n.nodeType === 1) Array.from(n.textContent).forEach(function (c) { out.push([c, n.getAttribute('style') || '']); }); }); return out; }
  /** The same pictures as ModuleAnimation.java. */
  function frame(all, kind, step) {
    var out = h('span.mod-mc-l'), n = all.length;
    all.forEach(function (l, i) {
      if (kind === 'type' && i > step % (n + 12)) return;
      var e = h('span', { text: l[0], style: l[1] }), at = step % (n + 8);
      if (kind === 'wave' && i <= at && i > at - 3 || kind === 'blink' && Math.floor(step / 3) % 2) e.style.color = '#fff';
      if (kind === 'rainbow') e.style.color = 'hsl(' + (((i * 14 - step * 16) % 360 + 360) % 360) + ' 100% 70%)';
      out.append(e);
    });
    if (!out.textContent) out.append('\u00a0');
    return out;
  }
  var preview = h('div.msb-game', { translate: 'no', 'data-i18n-skip': true, 'aria-hidden': 'true' }), head = null, step = 0, still = window.matchMedia('(prefers-reduced-motion: reduce)');
  function drawTitle() { var b = boards[now]; clear(head).append(b.animation === 'none' ? T.mc(b.title) : frame(letters(b.title), b.animation, step)); }
  function drawPreview() {
    var b = boards[now]; head = h('div.msb-t'); clear(preview).append(h('div.msb-board', null, head, b.lines.slice(0, MAX).map(function (l) { return h('div.msb-l' + (l.when ? '.maybe' : ''), null, T.mc(l.text)); }))); drawTitle();
  }
  var timer = setInterval(function () { if (!document.contains(preview)) return clearInterval(timer); if (document.hidden || still.matches || !head || boards[now].animation === 'none') return; step++; drawTitle(); }, 250);

  // ------------------------------------------------------------------ when is a line there
  var CASES = [['', t('Always there')], ['world', t('Only in this world')], ['rank', t('Only with this rank')], ['role', t('Only with this role in Dash')], ['team', t('Only when in a team')], ['op', t('Only for operators')], ['own', t('Only if a formula is true')]];
  function quoted(s) { return "'" + String(s).replace(/'/g, '') + "'"; }
  function build(kind, value) { return kind === 'world' ? 'player.world == ' + quoted(value) : kind === 'rank' ? 'hasrank(player, ' + quoted(value) + ')' : kind === 'role' ? 'player.role == ' + quoted(value) : kind === 'team' ? 'player.team' : kind === 'op' ? 'player.op' : value; }
  function known(when) {
    var m; if (!when) return ['', '']; if (when === 'player.team') return ['team', '']; if (when === 'player.op') return ['op', ''];
    if ((m = /^player\.world == '([^']*)'$/.exec(when))) return ['world', m[1]]; if ((m = /^hasrank\(player, '([^']*)'\)$/.exec(when))) return ['rank', m[1]]; if ((m = /^player\.role == '([^']*)'$/.exec(when))) return ['role', m[1]];
    return ['own', when];
  }
  function pairs(list) { return list.map(function (x) { return [x, x]; }); }
  function choice(options, value, label, act) {
    if (value && !options.some(function (o) { return o[0] === value; })) options = options.concat([[value, value]]);
    var s = h('select', { 'aria-label': label, disabled: !edit }); options.forEach(function (o) { s.append(h('option', { value: o[0], text: o[1] })); }); s.value = value;
    s.addEventListener('input', function (e) { e.stopPropagation(); }); s.addEventListener('change', function (e) { e.stopPropagation(); act(s.value); }); return s;
  }
  function condition(l, again) {
    var is = known(l.when), wrap = h('div.msb-when'), lists = { world: pairs(T.worlds), rank: ranks, role: pairs(roles) };
    var cases = CASES.filter(function (c) { return !lists[c[0]] || lists[c[0]].length || is[0] === c[0]; });
    wrap.append(ico(is[0] ? 'visibility' : 'all_inclusive'), choice(cases, l.own ? 'own' : is[0], t('When is this line there?'), function (k) { l.own = k === 'own'; l.when = k === 'own' ? l.when || 'player.level > 10' : k ? build(k, lists[k] ? lists[k][0][0] : '') : ''; write(); again(); }));
    if (!l.own && lists[is[0]]) wrap.append(choice(lists[is[0]], is[1], t('Which one?'), function (v) { l.when = build(is[0], v); write(); }));
    if (l.own || is[0] === 'own') { var i = h('input.msb-f', same({ value: l.when, disabled: !edit, spellcheck: 'false', autocomplete: 'off', 'aria-label': t('Formula'), oninput: function (e) { e.stopPropagation(); l.when = i.value.trim(); write(); } })); wrap.append(i); }
    return wrap;
  }

  // ------------------------------------------------------------------ drawing
  function put(s) { if (!active || !document.contains(active)) active = stage.querySelector('.msb-title input'); T.insert(active, s); }
  function tools() {
    var dots = h('div.mod-dots', { role: 'group', 'aria-label': t('Colour') });
    Object.keys(T.COLORS).sort().forEach(function (c) { var b = h('button', { type: 'button', title: '&' + c, 'aria-label': t('Colour') + ' &' + c, onclick: function () { put('&' + c); } }); b.style.background = T.COLORS[c]; dots.append(b); });
    var own = h('input', { type: 'color', value: '#ff8800', title: t('Own colour'), 'aria-label': t('Own colour'), oninput: function (e) { e.stopPropagation(); }, onchange: function (e) { e.stopPropagation(); put('&' + own.value); } }); dots.append(own);
    var more = [['player.rank', t('Rank')], ['player.prefix', t('Prefix')], ['player.team', t('Team')], ['player.nick', t('Shown name')], ['player.x', 'X'], ['player.y', 'Y'], ['player.z', 'Z']];
    var pick = h('select.mod-insert', { 'data-dash-select-ready': '1', 'aria-label': t('Insert a value'), oninput: function (e) { e.stopPropagation(); }, onchange: function (e) { e.stopPropagation(); if (pick.value) put('{' + pick.value + '}'); pick.value = ''; } }, h('option', { value: '', text: t('Insert a value') }));
    T.VALUES.concat(more).forEach(function (v) { pick.append(h('option', { value: v[0], text: v[1] })); });
    return h('div.msb-tools', null, dots, h('button.mod-fmt', { type: 'button', title: t('Bold'), 'aria-label': t('Bold'), onclick: function () { put('&l'); } }, h('b', { text: 'B' })), h('button.mod-fmt', { type: 'button', title: t('Normal again'), 'aria-label': t('Normal again'), onclick: function () { put('&r'); } }, ico('format_clear')), pick);
  }
  function input(value, label, act) { var i = h('input', same({ value: value, maxlength: 300, disabled: !edit, spellcheck: 'false', autocomplete: 'off', 'aria-label': label, onfocus: function () { active = i; }, oninput: function (e) { e.stopPropagation(); act(i.value); write(); } })); return i; }
  function field(label, control, help) { return h('div.mod-field', null, h('span', { text: label }), control, help ? h('small', { text: help }) : null); }
  function worlds(b) {
    var box = h('div.mod-cats', same());
    T.worlds.concat(b.worlds.filter(function (w) { return T.worlds.indexOf(w) < 0; })).forEach(function (w) { var c = h('button.mod-cat', { type: 'button', text: w, disabled: !edit, 'aria-pressed': String(b.worlds.indexOf(w) >= 0), onclick: function () { var i = b.worlds.indexOf(w); if (i < 0) b.worlds.push(w); else b.worlds.splice(i, 1); c.setAttribute('aria-pressed', String(i < 0)); write(); } }); box.append(c); });
    return box;
  }
  function move(list, from, to) { if (to < 0 || to >= list.length) return false; list.splice(to, 0, list.splice(from, 1)[0]); return true; }
  function lines(b) {
    var box = h('div.msb-lines');
    function draw(focus) {
      clear(box);
      b.lines.forEach(function (l, i) {
        var row = h('div.msb-row'), grip = edit ? h('span.msb-grip', { draggable: 'true', title: t('Drag to move') }, ico('drag_indicator')) : null;
        var i1 = input(l.text, t('Line {0}', i + 1), function (v) { l.text = v; });
        i1.addEventListener('keydown', function (e) {
          if (e.key === 'Enter') { e.preventDefault(); if (b.lines.length < MAX) { b.lines.splice(i + 1, 0, { when: '', text: '' }); write(); draw(i + 1); } }
          else if (e.key === 'Backspace' && !i1.value && b.lines.length > 1) { e.preventDefault(); b.lines.splice(i, 1); write(); draw(Math.max(0, i - 1)); }
          else if (e.altKey && (e.key === 'ArrowUp' || e.key === 'ArrowDown')) { e.preventDefault(); var to = i + (e.key === 'ArrowUp' ? -1 : 1); if (move(b.lines, i, to)) { write(); draw(to); } }
        });
        row.append(grip || '', h('div.msb-in', null, i1, condition(l, function () { draw(); })), edit ? iconButton('delete', t('Remove this line'), function () { b.lines.splice(i, 1); write(); draw(); }) : '');
        if (grip) {
          grip.addEventListener('dragstart', function (e) { box.__from = i; e.dataTransfer.effectAllowed = 'move'; e.dataTransfer.setData('text/plain', String(i)); e.dataTransfer.setDragImage(row, 10, 20); });
          row.addEventListener('dragover', function (e) { if (box.__from != null) { e.preventDefault(); row.classList.add('over'); } });
          row.addEventListener('dragleave', function () { row.classList.remove('over'); });
          row.addEventListener('drop', function (e) { e.preventDefault(); if (box.__from != null && move(b.lines, box.__from, i)) write(); box.__from = null; draw(); });
          grip.addEventListener('dragend', function () { box.__from = null; row.classList.remove('over'); });
        }
        box.append(row);
      });
      if (edit) box.append(b.lines.length < MAX ? button('add', t('Add a line'), function () { b.lines.push({ when: '', text: '' }); write(); draw(b.lines.length - 1); }, '.add') : h('p.ops-note', { text: t('The game shows up to 15 lines.') }));
      T.selects(box);
      if (typeof focus === 'number') { var f = box.querySelectorAll('.msb-in>input')[focus]; if (f) f.focus(); }
    }
    draw(); return box;
  }
  function draw() {
    var b = boards[now]; active = null; clear(stage);
    var tabs = h('div.mod-cats.msb-tabs');
    boards.forEach(function (x, i) { tabs.append(h('button.mod-cat', { type: 'button', 'aria-pressed': String(i === now), onclick: function () { now = i; draw(); } }, i ? h('span', same({ text: x.name || '#' + i })) : h('span', { text: t('For everyone') }))); });
    if (edit) tabs.append(button('add', t('New board'), function () { boards.push(board({ name: 'Board ' + boards.length, title: boards[0].title, animation: boards[0].animation, lines: text(boards[0]) })); now = boards.length - 1; write(); draw(); }, '.add'));
    var left = h('div.msb-left');
    if (now) {
      var name = h('input', same({ value: b.name, maxlength: 40, disabled: !edit, autocomplete: 'off', oninput: function (e) { e.stopPropagation(); b.name = name.value; tabs.children[now].textContent = b.name || '#' + now; write(); } }));
      left.append(h('div.mod-fields', null, field(t('Name'), name, t('Only you see it.')), field(t('Only with this rank'), choice([['', t('Every rank')]].concat(ranks), b.rank, t('Only with this rank'), function (v) { b.rank = v; write(); }))),
        field(t('Only in these worlds'), worlds(b), t('Nothing chosen: in every world.')));
      if (edit) left.append(h('div.msb-order', null, now > 1 ? button('arrow_back', t('Check earlier'), function () { move(boards, now, now - 1); now--; write(); draw(); }) : null, now < boards.length - 1 ? button('arrow_forward', t('Check later'), function () { move(boards, now, now + 1); now++; write(); draw(); }) : null,
        button('delete', t('Delete this board'), function () { boards.splice(now, 1); now--; write(); draw(); })), h('p.ops-note', { text: t('The boards are checked from left to right. The first one that fits is shown.') }));
    } else left.append(field(t('Worlds without the sidebar'), worlds(b)));
    if (edit) left.append(tools());
    var title = field(t('Title'), input(b.title, t('Title'), function (v) { b.title = v; })); title.classList.add('msb-title');
    left.append(h('div.mod-fields', null, title, field(t('Movement of the title'), choice(KINDS, b.animation, t('Movement of the title'), function (v) { b.animation = v; step = 0; write(); }))), h('div.mod-field', null, h('span', { text: t('Lines') }), lines(b)));
    stage.append(tabs, h('div.msb-cols', null, left, h('div.msb-right', null, h('small', { text: t('This is how it looks in the game') }), preview, h('small', { text: t('Lines with a dotted edge are only there sometimes.') })))); T.selects(stage); drawPreview();
  }
  draw();
})();
