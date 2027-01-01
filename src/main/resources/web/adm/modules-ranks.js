/* The page of the official module "Ranks": ranks, their rights, players, "why?" and the import from LuckPerms.
 * Every visible text goes through t(); ModulesPage collects them from this file for the translations. */
(function () {
  'use strict';
  var root = document.querySelector('.mod'), stage = root && root.querySelector('[data-mod-ranks]');
  if (!stage || stage.__on || !root.__tools) return;
  stage.__on = true;
  var T = root.__tools, t = T.t, h = T.h, ico = T.ico, clear = T.clear, dialog = T.dialog, button = T.button, iconButton = T.iconButton, toast = T.toast;
  var D = JSON.parse(stage.querySelector('script').textContent), edit = D.edit, DAY = 86400000, SHOWN = 150;
  var box = h('div.mod-ranks'); stage.append(box);

  function same(props) { props = props || {}; props.translate = 'no'; props['data-i18n-skip'] = true; return props; }
  function copy(o) { return JSON.parse(JSON.stringify(o)); }
  function get(path, q) { return fetch('/api/modules/' + path + '?' + new URLSearchParams(q || {}), { credentials: 'same-origin' }).then(read); }
  function read(r) { return r.json().then(function (j) { if (!r.ok || j.ok === false) throw new Error(j.message || j.error || ''); return j; }); }
  function change(what, data) {
    return fetch('/api/modules/ranks-change', { method: 'POST', credentials: 'same-origin', headers: { Accept: 'application/json', 'Content-Type': 'application/x-www-form-urlencoded' }, body: new URLSearchParams({ what: what, data: JSON.stringify(data) }).toString() })
      .then(read).then(function (j) { D = j.data; draw(); return j; });
  }
  function failed(e) { toast(e && e.message ? t(e.message) : t('That did not work. Please try again.')); }
  function saved() { toast(t('Saved.')); }
  function rank(id) { return D.ranks.filter(function (r) { return r.id === id; })[0]; }
  function until(ms) { return new Date(ms).toLocaleString([], { day: '2-digit', month: '2-digit', year: 'numeric', hour: '2-digit', minute: '2-digit' }); }
  function field(label, input, help) { return h('label.mod-field', null, h('span', { text: label }), input, help ? h('small', { text: help }) : null); }
  function look(r) { return h('div.mod-mc', same(), T.mc((r.prefix || '') + 'Alex' + (r.suffix || '') + '&7: &f' + t('Hello!'))); }
  function choice(options, value, act, props) {
    var s = h('select', props || {}); options.forEach(function (o) { s.append(h('option', { value: o[0], text: o[1] })); }); s.value = value; s.addEventListener('change', function () { act(s.value); }); return s;
  }
  function worldOptions() { return [['', t('In every world')]].concat(D.worlds.map(function (w) { return [w, w]; })); }

  /** For ever, for some days or until a date; act gets the time in milliseconds, 0 for ever. */
  function duration(value, act) {
    var date = h('input', { type: 'datetime-local', 'aria-label': t('Until when?'), onchange: function () { var x = new Date(date.value).getTime(); if (x > Date.now()) act(x); } });
    function show(ms) { date.hidden = !ms; if (ms) date.value = new Date(ms - new Date(ms).getTimezoneOffset() * 60000).toISOString().slice(0, 16); }
    var pick = choice([['0', t('For ever')], ['1', t('1 day')], ['7', t('7 days')], ['30', t('30 days')], ['90', t('90 days')], ['own', t('Until a date')]], value ? 'own' : '0', function (v) {
      var ms = v === '0' ? 0 : Date.now() + (v === 'own' ? 30 : +v) * DAY; show(ms); act(ms);
    });
    show(value); return h('div.mr-time', null, pick, date);
  }

  // ------------------------------------------------------------------ rights
  /** Everything the ranks below give, with the rank it comes from. */
  function inherited(parents) {
    var out = {}, seen = {};
    (function walk(ids) { D.ranks.forEach(function (r) { if (ids.indexOf(r.id) < 0 || seen[r.id]) return; seen[r.id] = true; r.rights.forEach(function (x) { if (!x.world && !out[x.node]) out[x.node] = { allow: x.allow, from: r.name }; }); walk(r.parents); }); })(parents);
    return out;
  }
  function rights(list, below, changed) {
    var known = {}, groups = {}, open = {}, q = '';
    D.known.forEach(function (k) { known[k.node] = k; (groups[k.by] = groups[k.by] || []).push(k); });
    var search = h('input', { type: 'search', placeholder: t('Search, for example: fly'), 'aria-label': t('Search rights'), oninput: function () { q = search.value.trim().toLowerCase(); fill(); } }), out = h('div.mr-groups'), wrap = h('div.mr-rights', null, h('div.mod-search', null, ico('search'), search), out);
    function rules(node) { return list.filter(function (x) { return x.node === node; }); }
    function set(node, allow) {
      var r = rules(node).filter(function (x) { return !x.world; })[0];
      if (allow == null) list.splice(0, list.length, ...list.filter(function (x) { return x !== r; }));
      else if (r) r.allow = allow; else list.push({ node: node, allow: allow });
      changed();
    }
    function more(node, again) {
      dialog(t('Only in one world or for some time'), function (b) {
        function rows() {
          clear(b); b.append(h('p.ops-sub', same({ text: known[node] ? known[node].about || node : node })));
          rules(node).forEach(function (r) {
            b.append(h('div.mr-rule', null, choice([['1', t('May do it')], ['0', t('May not do it')]], r.allow ? '1' : '0', function (v) { r.allow = v === '1'; changed(); }),
              choice(worldOptions(), r.world || '', function (v) { if (rules(node).some(function (x) { return x !== r && (x.world || '') === v; })) { toast(t('There is already a rule for this world.')); return rows(); } if (v) r.world = v; else delete r.world; changed(); }),
              duration(r.until || 0, function (ms) { if (ms) r.until = ms; else delete r.until; changed(); }),
              iconButton('delete', t('Remove'), function () { list.splice(list.indexOf(r), 1); changed(); rows(); })));
          });
          b.append(button('add', t('Add a rule'), function () {
            var used = rules(node).map(function (x) { return x.world || ''; }), free = [''].concat(D.worlds).filter(function (w) { return used.indexOf(w) < 0; });
            if (!free.length) return toast(t('Every world already has a rule.'));
            var r = { node: node, allow: true }; if (free[0]) r.world = free[0]; list.push(r); changed(); rows();
          }, '.add'));
        }
        rows(); b.closest('dialog').addEventListener('close', again);
      });
    }
    function row(k) {
      var line = h('div.mr-right');
      function paint() {
        var all = rules(k.node), main = all.filter(function (x) { return !x.world; })[0], from = below[k.node], notes = [];
        if (!main && from) notes.push((from.allow ? t('Allowed by {0}', from.from) : t('Forbidden by {0}', from.from)));
        all.forEach(function (x) { if (x.world || x.until) notes.push((x.allow ? t('Allowed') : t('Forbidden')) + (x.world ? ' · ' + x.world : '') + (x.until ? ' · ' + t('until {0}', until(x.until)) : '')); });
        if (!notes.length && k.who === 'everyone') notes.push(t('Everyone may do it anyway'));
        function state(icon, label, value, cls) { return h('button' + cls, { type: 'button', title: label, 'aria-label': label, disabled: !edit, 'aria-pressed': String(value == null ? !main : !!main && main.allow === value), onclick: function () { set(k.node, value); paint(); } }, ico(icon)); }
        clear(line).append(h('div.mr-name', null, h('b', same({ text: k.about || k.node })), k.about ? h('code', same({ text: k.node })) : null, notes.map(function (n) { return h('small', { text: n }); })),
          h('div.mr-state', { role: 'group', 'aria-label': k.node }, state('check', t('Allowed'), true, '.yes'), state('remove', t('Not set'), null, ''), state('close', t('Forbidden'), false, '.no')),
          edit ? iconButton('schedule', t('Only in one world or for some time'), function () { more(k.node, paint); }) : null);
      }
      paint(); return line;
    }
    function group(name, items, force) {
      var used = items.filter(function (k) { return rules(k.node).length; }).length, body = h('div.mr-list');
      var d = h('details.mr-group', { open: force || !!open[name] }, h('summary', null, h('b', { text: name }), h('small', { text: used ? t('{0} of {1} set', used, items.length) : String(items.length) }), ico('expand_more')), body);
      function show() { if (body.firstChild) return; items.slice(0, SHOWN).forEach(function (k) { body.append(row(k)); }); if (items.length > SHOWN) body.append(h('p.ops-note', { text: t('There are more. Use the search to find them.') })); }
      if (d.open) show();
      d.addEventListener('toggle', function () { open[name] = d.open; if (d.open) show(); });
      return d;
    }
    function fill() {
      clear(out);
      var own = {}, ownList = [];
      list.forEach(function (r) { if (!known[r.node] && !own[r.node]) { own[r.node] = true; ownList.push({ node: r.node, about: r.node === '*' ? t('Everything') : '' }); } });
      function hit(k) { return !q || (k.node + ' ' + (k.about || '')).toLowerCase().indexOf(q) >= 0; }
      if (!q) { var set = D.known.filter(function (k) { return rules(k.node).length; }).concat(ownList); if (set.length) out.append(group(t('Already set here'), set, true)); }
      else ownList = ownList.filter(hit);
      if (q && ownList.length) out.append(group(t('Own names'), ownList, true));
      var found = 0;
      Object.keys(groups).sort(function (a, b) { return (b === 'Dash') - (a === 'Dash') || a.localeCompare(b); }).forEach(function (g) { var hits = groups[g].filter(hit); if (hits.length) { found += hits.length; out.append(group(g, hits, !!q)); } });
      if (edit && /^\S+$/.test(q) && !known[q] && !own[q]) out.append(button('add', t('Add "{0}" as an own name', q), function () { set(q, true); search.value = ''; q = ''; fill(); }, '.add'));
      else if (!found && !ownList.length) out.append(h('p.ops-note', { text: t('Nothing found') }));
      if (!q) out.append(h('p.ops-note', { text: t('Is a right missing? Write its name into the search and add it. A star at the end means everything below, for example: essentials.*') }));
    }
    fill(); return wrap;
  }

  // ------------------------------------------------------------------ one rank
  function slug(name) { var base = name.toLowerCase().replace(/ä/g, 'ae').replace(/ö/g, 'oe').replace(/ü/g, 'ue').replace(/ß/g, 'ss').normalize('NFD').replace(/[^a-z0-9]+/g, '-').replace(/^-+|-+$/g, '').slice(0, 26) || 'rank', id = base, n = 2; while (rank(id)) id = base + '-' + n++; return id; }
  function openRank(given) {
    var r = given ? copy(given) : { id: '', name: '', prefix: '', suffix: '', parents: D.standard && rank(D.standard) ? [D.standard] : [], rights: [] };
    dialog(given ? given.name : t('New rank'), function (b, close) {
      b.closest('dialog').classList.add('mr-wide');
      var preview = h('div'), list = h('div');
      function show() { clear(preview).append(look(r)); }
      function drawRights() { clear(list).append(rights(r.rights, inherited(r.parents), function () { })); }
      var name = h('input', same({ value: r.name, maxlength: 40, disabled: !edit, autocomplete: 'off', placeholder: t('For example: VIP'), oninput: function () { r.name = name.value; } }));
      function styled(key) { var i = h('input', same({ value: r[key], maxlength: 100, disabled: !edit, autocomplete: 'off', oninput: function () { r[key] = i.value; show(); } })), f = field(key === 'prefix' ? t('Before the name') : t('After the name'), i); T.rich(i, { noPlayer: true }); return f; }
      var above = {}; (function up(id) { D.ranks.forEach(function (x) { if (id && x.parents.indexOf(id) >= 0 && !above[x.id]) { above[x.id] = true; up(x.id); } }); })(r.id);
      var others = D.ranks.filter(function (x) { return x.id !== r.id && !above[x.id]; }), builds = h('div.mod-cats');
      others.forEach(function (x) { var c = h('button.mod-cat', same({ type: 'button', disabled: !edit, text: x.name, 'aria-pressed': String(r.parents.indexOf(x.id) >= 0), onclick: function () { var i = r.parents.indexOf(x.id); if (i < 0) r.parents.push(x.id); else r.parents.splice(i, 1); c.setAttribute('aria-pressed', String(i < 0)); drawRights(); } })); builds.append(c); });
      b.append(h('div.mod-fields', null, field(t('Name'), name), styled('prefix'), styled('suffix')), h('div.mr-look', null, h('small', { text: t('This is how it looks in the chat') }), preview));
      if (others.length) b.append(h('div.mod-field', null, h('span', { text: t('Can also do everything of') }), builds));
      b.append(h('h4', { text: t('What may this rank do?') }), list); show(); drawRights();
      if (!edit) return;
      var bar = h('div.mr-bar');
      if (given && given.id !== D.standard) bar.append(button('delete', t('Delete'), function () {
        dialog(t('Delete this rank?'), function (c, shut) { c.append(h('p.ops-sub', { text: t('All players lose it. This cannot be undone.') }), button('delete', t('Delete'), function () { change('delete', { id: given.id }).then(function () { shut(); close(); }).catch(failed); }, '.fill')); });
      }, '.ghost'));
      var save = button('check', t('Save'), function () {
        if (!r.name.trim()) { name.focus(); return toast(t('Please give the rank a name.')); }
        if (!r.id) r.id = slug(r.name);
        save.disabled = true; change('rank', r).then(function () { saved(); close(); }).catch(function (e) { save.disabled = false; if (!given) r.id = ''; failed(e); });
      }, '.fill');
      bar.append(save); b.append(bar);
    });
  }

  // ------------------------------------------------------------------ one player
  function openPerson(p) {
    p = copy(p);
    dialog(p.name || p.id, function (b, close) {
      b.closest('dialog').classList.add('mr-wide');
      var has = h('div.mr-has'), list = h('div');
      function drawRights() { clear(list).append(rights(p.rights, inherited(p.ranks.map(function (m) { return m.rank; }).concat(D.standard ? [D.standard] : [])), function () { })); }
      function drawRanks() {
        clear(has);
        D.ranks.forEach(function (r) {
          var m = p.ranks.filter(function (x) { return x.rank === r.id; })[0], always = r.id === D.standard;
          var on = h('input', { type: 'checkbox', disabled: !edit || always, onchange: function () { if (on.checked) p.ranks.push({ rank: r.id, until: 0 }); else p.ranks = p.ranks.filter(function (x) { return x.rank !== r.id; }); drawRanks(); drawRights(); } }); on.checked = always || !!m;
          has.append(h('div.mr-member', null, h('label.mod-toggle', null, h('span', null, h('b', same({ text: r.name })), always ? h('small', { text: t('Everyone has this rank') }) : null), on, h('i')), m && edit ? duration(m.until || 0, function (ms) { m.until = ms; }) : m && m.until ? h('small', { text: t('until {0}', until(m.until)) }) : null));
        });
      }
      b.append(h('h4', { text: t('Ranks of this player') }), has, h('details.mr-own', { open: !!p.rights.length }, h('summary', null, h('b', { text: t('Rights only for this player') }), ico('expand_more')), h('p.ops-note', { text: t('They count more than every rank. Most servers do not need this.') }), list)); drawRanks(); drawRights();
      if (edit) { var save = button('check', t('Save'), function () { save.disabled = true; change('person', p).then(function () { saved(); close(); people(); }).catch(function (e) { save.disabled = false; failed(e); }); }, '.fill'); b.append(h('div.mr-bar', null, save)); }
    });
  }
  var who = h('input', { type: 'search', placeholder: t('Name of the player'), 'aria-label': t('Name of the player'), autocomplete: 'off' }), found = h('div.mr-people'), typing;
  who.addEventListener('input', function () { clearTimeout(typing); typing = setTimeout(people, 300); });
  function people() {
    var q = who.value.trim();
    get('ranks-people', { q: q }).then(function (r) {
      if (q !== who.value.trim()) return;
      clear(found); r.people.forEach(function (p) {
        var names = p.ranks.map(function (m) { var x = rank(m.rank); return (x ? x.name : m.rank) + (m.until ? ' · ' + t('until {0}', until(m.until)) : ''); });
        found.append(h('button.mr-person', { type: 'button', onclick: function () { openPerson(p); } }, ico('person'), h('span', null, h('b', same({ text: p.name || p.id })), h('small', same({ text: names.join(', ') || (rank(D.standard) || { name: '' }).name }))), p.rights.length ? h('small', { text: t('Own rights: {0}', p.rights.length) }) : null, ico('chevron_right')));
      });
      if (!r.people.length) found.append(h('p.ops-note', { text: q ? t('Dash does not know this player yet. The player has to join once.') : t('Nobody has a rank yet. Search for a player to give one.') }));
      if (r.more) found.append(h('p.ops-note', { text: t('There are more. Use the search to find them.') }));
    }).catch(failed);
  }

  // ------------------------------------------------------------------ why
  function why() {
    dialog(t('Why may a player do that?'), function (b) {
      var name = h('input', same({ value: who.value, autocomplete: 'off' })), node = h('input', same({ list: 'mr-nodes', autocomplete: 'off', placeholder: 'minecraft.command.gamemode' })), nodes = h('datalist', { id: 'mr-nodes' }), out = h('div.mr-why'), world = D.worlds[0] || '';
      D.known.slice(0, 1500).forEach(function (k) { nodes.append(h('option', { value: k.node, text: k.about })); });
      function ask() {
        if (!name.value.trim() || !node.value.trim()) return toast(t('Please enter a player and a right.'));
        get('ranks-why', { player: name.value.trim(), world: world, node: node.value.trim() }).then(function (r) {
          clear(out).append(h('div.ops-callout' + (r.reasons.length ? r.reasons[0].allow ? '.ok' : '.err' : ''), null, ico(r.reasons.length ? r.reasons[0].allow ? 'check_circle' : 'block' : 'help'), h('span', { text: r.reasons.length ? r.reasons[0].allow ? t('Yes, the player may do it.') : t('No, the player may not do it.') : t('No rank says anything about it. Then the server decides as it did before.') })));
          r.reasons.forEach(function (x, i) { out.append(h('div.mr-reason', null, h('b', { text: i ? t('Would count next') : t('This decides') }), h('span', null, x.rank ? h('span', same({ text: x.name })) : t('Rights only for this player'), ' · ', h('code', same({ text: x.node })), ' · ', x.allow ? t('Allowed') : t('Forbidden'), x.world ? h('span', same({ text: ' · ' + x.world })) : null, x.until ? ' · ' + t('until {0}', until(x.until)) : ''))); });
        }).catch(failed);
      }
      b.append(field(t('Player'), name), field(t('Right'), node), nodes, field(t('World'), choice(D.worlds.map(function (w) { return [w, w]; }), world, function (v) { world = v; })), button('help', t('Explain'), ask, '.fill'), out);
    });
  }

  // ------------------------------------------------------------------ LuckPerms
  function unpack(file) {
    return file.slice(0, 2).arrayBuffer().then(function (x) {
      var b = new Uint8Array(x), zip = b[0] === 31 && b[1] === 139;
      return zip ? new Response(file.stream().pipeThrough(new DecompressionStream('gzip'))).text() : file.text();
    }).then(JSON.parse);
  }
  function importer() {
    dialog(t('Take over from LuckPerms'), function (b, close) {
      var state = h('p.ops-note'), file = h('input', { type: 'file', accept: '.gz,.json', 'aria-label': t('Choose file'), onchange: function () { if (file.files[0]) run(file.files[0]); } });
      function run(f) {
        file.disabled = true; state.textContent = t('Reading the file ...');
        unpack(f).then(function (all) {
          if (!all || !all.groups && !all.users) throw new Error('This is not an export of LuckPerms.');
          var parts = [], users = Object.keys(all.users || {}), sum = { ranks: 0, people: 0, skipped: 0 }, size = 0, part = {};
          if (all.groups) parts.push({ groups: all.groups });
          users.forEach(function (u) { var n = JSON.stringify(all.users[u]).length; if (size + n > 200000 && size) { parts.push({ users: part }); part = {}; size = 0; } part[u] = all.users[u]; size += n; });
          if (size) parts.push({ users: part });
          return parts.reduce(function (before, p, i) { return before.then(function () { state.textContent = t('Step {0} of {1}', i + 1, parts.length); return change('import', p); }).then(function (j) { ['ranks', 'people', 'skipped'].forEach(function (k) { sum[k] += j.done[k]; }); }); }, Promise.resolve()).then(function () {
            clear(b).append(h('div.ops-callout.ok', null, ico('check_circle'), h('span', { text: t('Taken over: {0} ranks and {1} players.', sum.ranks, sum.people) })), sum.skipped ? h('p.ops-sub', { text: t('{0} entries have no match in Dash and were left out, for example rules for one server only.', sum.skipped) }) : null,
              h('p.ops-sub', { text: t('Now take LuckPerms off the server and restart it. Until then LuckPerms decides.') }), button('check', t('Done'), close, '.fill')); people();
          });
        }).catch(function (e) { file.disabled = false; file.value = ''; state.textContent = ''; toast(e && e.message && !(e instanceof SyntaxError) && !(e instanceof TypeError) ? t(e.message) : t('This is not an export of LuckPerms.')); });
      }
      b.append(h('ol.mr-steps', null, h('li', null, t('Write this into the console:'), ' ', h('code', same({ text: 'lp export dash' }))), h('li', null, t('You find the file here:'), ' ', h('code', same({ text: 'plugins/LuckPerms/dash.json.gz' }))), h('li', { text: t('Choose it here. Ranks with the same name are replaced.') })), h('label.mod-drop', null, ico('upload_file'), h('span', null, h('b', { text: t('Choose file') })), file), state);
    });
  }

  // ------------------------------------------------------------------ the page
  function move(id, to) { var ids = D.ranks.map(function (r) { return r.id; }), from = ids.indexOf(id); if (from < 0 || to < 0 || to >= ids.length || to === from) return; ids.splice(to, 0, ids.splice(from, 1)[0]); change('order', { ids: ids }).catch(failed); }
  var dragged = null, list = h('div.mr-ranks');
  function card(r, i) {
    var c = h('div.mr-rank', { draggable: edit ? 'true' : null }, edit ? h('div.mr-move', null, iconButton('keyboard_arrow_up', t('Higher'), function () { move(r.id, i - 1); }), iconButton('keyboard_arrow_down', t('Lower'), function () { move(r.id, i + 1); })) : null,
      h('button.mr-open', { type: 'button', onclick: function () { openRank(r); } }, h('span.mr-title', null, h('b', same({ text: r.name })), r.id === D.standard ? h('small.mr-chip', { text: t('Everyone has this rank') }) : null), look(r),
        h('small', { text: t('Rights: {0}', r.rights.length) + ' · ' + t('Players: {0}', r.id === D.standard ? '∞' : D.counts[r.id] || 0) }), r.parents.length ? h('small', null, t('Can also do everything of') + ' ', h('span', same({ text: r.parents.map(function (p) { return (rank(p) || { name: p }).name; }).join(', ') }))) : null),
      edit && r.id !== D.standard ? iconButton('groups', t('Everyone gets this rank'), function () { everyone(r); }) : null);
    c.addEventListener('dragstart', function (e) { dragged = r.id; e.dataTransfer.effectAllowed = 'move'; e.dataTransfer.setData('text/plain', r.id); });
    c.addEventListener('dragend', function () { dragged = null; });
    c.addEventListener('dragover', function (e) { if (dragged && dragged !== r.id) { e.preventDefault(); c.classList.add('over'); } });
    c.addEventListener('dragleave', function () { c.classList.remove('over'); });
    c.addEventListener('drop', function (e) { e.preventDefault(); c.classList.remove('over'); if (dragged) move(dragged, i); });
    return c;
  }
  function everyone(r) {
    dialog(t('Everyone gets this rank'), function (b, close) {
      b.append(look(r), h('p.ops-sub', { text: t('Every player on the server then has this rank and may do everything it allows, new players too.') }), button('groups', t('Give it to everyone'), function () { change('standard', { id: r.id }).then(function () { saved(); close(); }).catch(failed); }, '.fill'));
    });
  }
  function draw() {
    clear(list); D.ranks.forEach(function (r, i) { list.append(card(r, i)); });
    if (!D.ranks.length) list.append(h('div.mr-empty', null, h('b', { text: t('No ranks yet') }), h('p.ops-sub', { text: t('Start with ready-made ranks and change what you like. Or build your own.') }),
      edit ? h('div.ops-row', null, button('auto_awesome', t('Add ready-made ranks'), function () { change('starter', {}).then(saved).catch(failed); }, '.fill'), button('add', t('New rank'), function () { openRank(); })) : null));
    else if (edit) list.append(button('add', t('New rank'), function () { openRank(); }, '.add'));
  }
  function title(icon, text, extra) { return h('div.ops-card-h', null, h('span.ops-ico', null, ico(icon)), h('h2', { text: text }), extra); }
  if (D.other) box.append(h('div.ops-callout.warn', null, ico('info'), h('span', null, h('b', same({ text: D.other })), ' ', t('is running on this server and decides about rights. The ranks here start to count as soon as you take it off.'))));
  if (!edit) box.append(h('div.ops-callout', null, ico('lock'), h('span', { text: t('You can look at the ranks. To change them, your Dash account also needs the right to use the console.') })));
  box.append(h('section.ops-card', null, title('military_tech', t('Ranks'), edit ? button('move_to_inbox', t('Take over from LuckPerms'), importer, '.ghost.small') : null), h('p.ops-sub', { text: t('The highest rank is at the top. When two ranks disagree, the higher one counts.') }), list),
    h('section.ops-card', null, title('group', t('Players'), button('help', t('Why may a player do that?'), why, '.ghost.small')), h('div.mod-search', null, ico('search'), who), found));
  draw(); people();
})();
