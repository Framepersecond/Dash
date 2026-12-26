/* The panel next to the map (Dash family): what the cleanup suggests, and removing many entities at once. Nothing is removed before
   the server has counted it and the count was confirmed; the server removes exactly the counted entities and checks each one again. */
(function () {
  'use strict';
  var E = window.DashEnt = window.DashEnt || {};
  /* texts */
  var KIND = {
    items: ['Items on the ground', 'They have been lying here for a while and nobody picked them up.', 'deployed_code'],
    xp: ['Experience orbs', 'Every orb looks for a player and moves on its own.', 'stars'],
    projectiles: ['Stuck arrows', 'They are stuck in blocks and only wait to disappear.', 'rocket_launch'],
    monsters: ['Crowded monsters', 'They stand so close that they push each other all the time. Often a mob farm that backs up.', 'skull'],
    animals: ['Crammed animals', 'Far more than breeding needs. They push each other all the time.', 'pets'],
    water: ['Crowded water animals', 'Far more than this spot needs. They push each other all the time.', 'set_meal'],
    vehicles: ['Abandoned vehicles', 'Empty for more than five minutes, not on rails and not next to a build.', 'directions_boat'],
    falling: ['Falling blocks', 'They have been falling for a long time without landing.', 'view_in_ar']
  };
  var ALONE = { death_drop: 'Looks like the things of a player who died here', build: 'Next to a build, so it may belong to it' };
  var KEPT = { named: 'named', tamed: 'tamed', leashed: 'on a lead', ridden: 'ridden or carrying', villager: 'villagers and golems', decoration: 'decorations', boss: 'bosses', valuable: 'valuable items', rails: 'on rails', cargo: 'with a chest', persistent: 'made to stay' };
  var GUARD = [
    ['named', 'Named', 'badge'], ['tamed', 'Tamed', 'favorite'], ['leashed', 'On a lead', 'link'], ['ridden', 'Ridden or carrying', 'airline_seat_recline_normal'],
    ['persistent', 'Made to stay', 'push_pin'], ['traders', 'Villagers with trades', 'storefront'], ['armor_stands', 'Armor stands', 'accessibility_new'], ['item_frames', 'Item frames', 'filter_frames'],
    ['paintings', 'Paintings', 'palette'], ['displays', 'Displays', 'title'], ['passengers', 'Vehicles in use', 'directions_boat'], ['bosses', 'Bosses', 'whatshot']
  ];
  /* /texts */

  E.createTools = function (c) {
    var h = c.h, mi = c.mi, t = c.t, tf = c.tf, nf = c.nf;
    var R = { tab: c.ls('dash.entities.tab', 'suggest'), sug: null, sugBusy: false, sugErr: '', open: '', keep: {}, job: null,
      f: { scope: 'player', player: '', world: '', x: 0, z: 0, radius: 32, all: false, cats: [], types: [], off: [] }, plan: null, planBusy: false, planErr: '', seq: 0 };
    var body = h('div', { cls: 'ent-tbody' }), foot = h('div', { cls: 'ent-tfoot' }), tabs = h('div', { cls: 'ent-ttabs', role: 'tablist', 'aria-label': t('Tools') });
    var el = h('section', { cls: 'ent-tools', 'aria-label': t('Tools') }, [tabs, body, foot]);
    function clear(n) { while (n.firstChild) n.removeChild(n.firstChild); return n; }
    function btn(cls, icon, label, fn, off) { return h('button', { type: 'button', cls: 'ent-btn ' + cls, disabled: off, on: { click: fn } }, [icon ? mi(icon) : null, h('span', { cls: 't', text: label })]); }

    /* ------------------------------------------------------------ frame */
    function paintTabs() {
      clear(tabs);
      [['suggest', 'auto_awesome', t('Suggestions')], ['remove', 'delete_sweep', t('Remove many')]].forEach(function (x) {
        var n = x[0] === 'suggest' && R.sug ? R.sug.suggestions.length : 0;
        tabs.appendChild(h('button', { type: 'button', role: 'tab', 'aria-selected': String(R.tab === x[0]), on: { click: function () { go(x[0]); } } }, [mi(x[1]), h('span', { text: x[2] }), n ? h('b', { 'data-i18n-skip': '', text: nf(n) }) : null]));
      });
    }
    function go(tab) { R.tab = tab; c.lsSet('dash.entities.tab', tab); paint(); if (tab === 'suggest') { if (!R.sug) look(); } else { count(true); showArea(); } }
    function paint() {
      paintTabs(); var top = body.scrollTop;
      if (R.tab === 'suggest') paintSuggest(); else paintRemove();
      body.scrollTop = top; paintFoot(); onMap();
    }
    function onMap() {
      var m = c.map; if (!m) return;
      if (R.tab === 'suggest') { m.setArea(null); var l = R.sug ? R.sug.suggestions : [], i = l.findIndex(function (s) { return s.id === R.open; }); m.setSpots(l, i); }
      else { m.setSpots([]); var a = R.f.scope === 'world' ? null : centre(); m.setArea(a ? { world: a.world, x: a.x, z: a.z, radius: R.f.radius, move: R.f.scope === 'point' } : null); }
    }

    /* ------------------------------------------------------------ suggestions */
    function look() {
      if (R.sugBusy) return;
      R.sugBusy = true; R.sugErr = ''; paint();
      c.getJSON('suggest', 'suggest').then(function (j) {
        R.sugBusy = false;
        if (!j.ok) R.sugErr = j.message || 'The server did not answer.'; else { R.sug = j; R.keep = {}; if (!j.suggestions.some(function (s) { return s.id === R.open; })) R.open = ''; }
        paint();
      }).catch(function (e) { R.sugBusy = false; if (e && e.name === 'AbortError') return; R.sugErr = 'The server did not answer.'; paint(); });
    }
    function ms(v) { return (Math.round(Math.max(.1, v) * 10) / 10).toLocaleString(); }
    function load(v) { return v < .1 ? tf('less than {0} ms per tick', ms(.1)) : tf('about {0} ms per tick', ms(v)); }
    function paintSuggest() {
      clear(body);
      if (R.sugErr) { body.appendChild(empty('cloud_off', t('The analysis did not work'), t(R.sugErr), btn('tn', 'refresh', t('Try again'), look))); return; }
      if (!R.sug) { for (var i = 0; i < 4; i++) body.appendChild(h('div', { cls: 'ent-sug sk' }, [h('div', { cls: 'ent-sk', style: 'width:56px;height:56px;border-radius:18px' }), h('div', { cls: 'l' }, [h('div', { cls: 'ent-sk', style: 'height:15px;width:' + (70 - i * 8) + '%' }), h('div', { cls: 'ent-sk', style: 'height:11px;width:90%' }), h('div', { cls: 'ent-sk', style: 'height:11px;width:50%' })])])); return; }
      var s = R.sug, sum = s.suggestions.reduce(function (a, x) { return a + x.load; }, 0);
      if (!s.suggestions.length) body.appendChild(empty('task_alt', t('Everything looks tidy'), tf('{0} entities checked, nothing stands out.', nf(s.looked))));
      else {
        body.appendChild(h('div', { cls: 'ent-sumline' }, [h('b', { text: tf(s.suggestions.length === 1 ? '{0} place could be tidied up' : '{0} places could be tidied up', nf(s.suggestions.length)) }), h('span', { text: tf('Together about {0} ms per tick. A tick has 50 ms.', ms(sum)) })]));
        s.suggestions.forEach(function (x) { body.appendChild(card(x)); });
      }
      if (!s.complete) body.appendChild(h('div', { cls: 'ent-note warn' }, [mi('warning'), h('span', { text: t('Not every entity could be looked at. There may be more.') })]));
      var alone = s.leftAlone.concat(), kept = Object.keys(s.kept).filter(function (k) { return s.kept[k] > 0; });
      if (alone.length || kept.length) {
        var box = h('div', { cls: 'ent-alone' }, [h('h4', null, [mi('verified_user'), h('span', { text: t('Left alone on purpose') })])]);
        alone.slice(0, 6).forEach(function (a) {
          box.appendChild(h('button', { type: 'button', cls: 'al', title: t('Show on the map'), on: { click: function () { c.map.show({ world: a.world, x: a.x, z: a.z, radius: 8 }); } } }, [mi((KIND[a.kind] || KIND.items)[2]), h('span', null, [h('b', { text: tf('{0} at {1}', nf(a.count) + ' \u00d7 ' + t((KIND[a.kind] || KIND.items)[0]), a.x + ', ' + a.z) }), h('small', { text: t(ALONE[a.reason] || a.reason) })])]));
        });
        if (kept.length) box.appendChild(h('div', { cls: 'chips' }, kept.map(function (k) { return h('span', { text: nf(s.kept[k]) + ' ' + t(KEPT[k] || k) }); })));
        body.appendChild(box);
      }
      body.appendChild(h('div', { cls: 'ent-again' }, h('button', { type: 'button', cls: 'ent-chip', disabled: R.sugBusy, on: { click: look } }, [mi('refresh'), h('span', { text: R.sugBusy ? t('Looking\u2026') : t('Look again') })])));
    }
    function keepOf(s) { return R.keep[s.id] || (R.keep[s.id] = { keep: s.keep, minutes: s.minutes, count: s.remove, busy: false }); }
    function byAge(s) { return s.kind === 'items' || s.kind === 'xp' || s.kind === 'projectiles' || s.kind === 'falling'; }
    function card(s) {
      var k = KIND[s.kind] || KIND.items, on = R.open === s.id, st = keepOf(s), lv = s.load >= 1 ? 'high' : s.load >= .25 ? 'mid' : 'low';
      var title = s.kind === 'animals' || s.kind === 'water' ? tf('{0} crammed together', nf(s.count) + ' \u00d7 ' + s.label) : nf(s.count) + ' \u00d7 ' + t(k[0]);
      var n = h('article', { cls: 'ent-sug', 'data-c': s.category, 'data-open': on ? '1' : '0' });
      n.appendChild(h('button', { type: 'button', cls: 'top', 'aria-expanded': String(on), on: { click: function () { R.open = on ? '' : s.id; if (!on) c.map.show({ world: s.world, x: s.x, z: s.z, radius: s.radius + 6 }); paint(); } } }, [
        c.icon({ type: s.type, category: s.category }, 56),
        h('span', { cls: 'l' }, [h('b', { text: title }), h('small', null, [mi(c.worldGlyph(s.world)), h('span', { 'data-i18n-skip': '', text: c.worldLabel(s.world) + ' \u00b7 ' + s.x + ' ' + s.y + ' ' + s.z })]), h('span', { cls: 'lv', 'data-lv': lv }, [h('i'), h('i'), h('i'), h('em', { text: load(s.load) })])]), mi('expand_more', 'chev')]));
      if (!on) return n;
      var age = byAge(s), num = h('output', { 'data-i18n-skip': '', text: nf(age ? st.minutes : st.keep) }), go = btn('dg', 'delete_sweep', '', function () { runSuggestion(s, st, go); });
      function label() { go.disabled = st.busy || !st.count || running(); go.querySelector('.t').textContent = st.count ? tf('Remove {0}', nf(st.count)) : t('Nothing to remove'); }
      var recount = c.debounce(function () {
        var q = st.seq = (st.seq || 0) + 1;
        c.post('plan-suggestion', { id: s.id, keep: st.keep, minutes: st.minutes }).then(function (r) { if (q !== st.seq) return; st.busy = false; if (r.ok) st.count = r.count; else c.toast(r.message, true); label(); });
      }, 260);
      function step(d) { if (age) st.minutes = Math.max(0, Math.min(60, st.minutes + d)); else st.keep = Math.max(0, Math.min(500, st.keep + d)); num.textContent = nf(age ? st.minutes : st.keep); st.busy = true; label(); recount(); }
      var facts = [s.mixed ? t('Several kinds are mixed here.') : null, s.playerNear ? t('A player is close by.') : null].filter(Boolean).join(' ');
      n.appendChild(h('div', { cls: 'more' }, [h('p', { text: t(k[1]) + (facts ? ' ' + facts : '') }),
        h('div', { cls: 'ent-step' }, [h('span', { text: s.kind === 'vehicles' ? t('Leave this many') : age ? t('Only older than (minutes)') : t('Leave this many') }), h('span', { cls: 'st' }, [
          h('button', { type: 'button', 'aria-label': t('Less'), on: { click: function () { step(age ? -1 : st.keep > 20 ? -10 : -1); } } }, mi('remove')), num, h('button', { type: 'button', 'aria-label': t('More'), on: { click: function () { step(age ? 1 : st.keep >= 20 ? 10 : 1); } } }, mi('add'))])]),
        h('div', { cls: 'acts' }, [btn('ol', 'map', t('Show on the map'), function () { c.map.show({ world: s.world, x: s.x, z: s.z, radius: s.radius + 6 }); }), go])]));
      label();
      return n;
    }
    function runSuggestion(s, st, go) {
      go.disabled = true;
      c.post('plan-suggestion', { id: s.id, keep: st.keep, minutes: st.minutes }).then(function (r) {
        go.disabled = false;
        if (!r.ok) { c.toast(r.message, true); if (r.status === 410) look(); return; }
        if (!r.count) { c.toast(t('Nothing to remove')); return; }
        var k = KIND[s.kind] || KIND.items;
        confirm(r, nf(r.count) + ' \u00d7 ' + (s.kind === 'animals' || s.kind === 'water' ? s.label : t(k[0])) + '\n' + c.worldLabel(s.world) + ' \u00b7 ' + s.x + ' ' + s.y + ' ' + s.z + '\n' + (byAge(s) ? '' : tf('{0} stay.', nf(Math.max(0, s.count - r.count))) + ' ') + t('Named, tamed and leashed ones are never touched.'));
      });
    }

    /* ------------------------------------------------------------ remove many */
    function centre() {
      var f = R.f, sm = c.summary(); if (!sm) return null;
      if (f.scope === 'player') { var p = sm.players.filter(function (x) { return x.name === f.player; })[0] || sm.players[0]; if (!p) return null; f.player = p.name; return { world: p.world, x: Math.round(p.x), z: Math.round(p.z), label: p.name }; }
      return { world: f.world, x: +f.x || 0, z: +f.z || 0 };
    }
    function defaults() {
      var f = R.f, sm = c.summary(); if (!sm) return;
      if (!sm.players.length && f.scope === 'player') f.scope = 'point';
      if (!f.player) { var me = sm.players.filter(function (p) { return p.name.toLowerCase() === c.me.toLowerCase(); })[0]; f.player = me ? me.name : sm.players.length ? sm.players[0].name : ''; }
      if (!f.world) { f.world = c.map.world() || (sm.worlds[0] || {}).name || ''; var m = c.map.center(); f.x = m.x; f.z = m.z; }
    }
    function toR(v) { return Math.max(1, Math.round(Math.pow(c.maxRadius, v / 100))); }
    function fromR(r) { return Math.log(Math.max(1, r)) / Math.log(c.maxRadius) * 100; }
    var ui = {};
    function paintRemove() {
      defaults(); clear(body);
      var f = R.f, sm = c.summary(); if (!sm) { body.appendChild(h('div', { cls: 'ent-sk', style: 'height:180px;border-radius:24px' })); return; }
      /* where */
      var seg = h('div', { cls: 'ent-seg', role: 'group', 'aria-label': t('Where') }, [['player', 'person_pin_circle', t('Player')], ['point', 'pin_drop', t('Map point')], ['world', 'public', t('Whole world')]].map(function (x) {
        return h('button', { type: 'button', 'aria-pressed': String(f.scope === x[0]), disabled: x[0] === 'player' && !sm.players.length, title: x[0] === 'player' && !sm.players.length ? t('No player is online') : null, on: { click: function () { scope(x[0]); } } }, [mi(x[1]), h('span', { text: x[2] })]);
      }));
      var where = h('div', { cls: 'ent-box' }, [h('h4', { text: t('Where') }), seg]);
      if (f.scope === 'player') where.appendChild(select(t('Player'), sm.players.map(function (p) { return [p.name, p.name + ' \u00b7 ' + c.worldLabel(p.world)]; }), f.player, function (v) { f.player = v; changed(); showArea(); }));
      else where.appendChild(select(t('World'), sm.worlds.map(function (w) { return [w.name, c.worldLabel(w.name)]; }), f.world, function (v) { f.world = v; changed(); showArea(); }));
      if (f.scope === 'point') {
        ui.x = number('X', f.x, function (v) { f.x = v; changed(); }); ui.z = number('Z', f.z, function (v) { f.z = v; changed(); });
        where.appendChild(h('div', { cls: 'ent-row2' }, [ui.x.el, ui.z.el]));
        where.appendChild(h('div', { cls: 'ent-hint' }, [mi('touch_app'), h('span', { text: t('Click the map to move the circle, drag its edge to resize it.') })]));
      }
      if (f.scope !== 'world') {
        var rg = h('input', { type: 'range', cls: 'ent-range', min: 0, max: 100, step: .5, value: fromR(f.radius), 'aria-label': t('Radius') }), rn = h('input', { cls: 'ent-in ent-num', inputmode: 'numeric', value: f.radius, 'aria-label': t('Radius in blocks') });
        ui.radius = function (from) { rg.style.setProperty('--f', fromR(f.radius) + '%'); if (from !== rg) rg.value = fromR(f.radius); if (from !== rn) rn.value = f.radius; };
        rg.addEventListener('input', function () { f.radius = toR(+rg.value); ui.radius(rg); changed(); });
        rn.addEventListener('input', function () { if (/^\d+$/.test(rn.value) && +rn.value > 0) { f.radius = Math.min(c.maxRadius, +rn.value); ui.radius(rn); changed(); } });
        rn.addEventListener('blur', function () { rn.value = f.radius; });
        ui.radius();
        where.appendChild(h('div', { cls: 'ent-fld' }, [h('span', { text: t('Radius in blocks') }), h('div', { cls: 'ent-slide' }, [rg, rn])]));
      }
      body.appendChild(where);
      /* what */
      var chips = h('div', { cls: 'ent-pick' });
      chips.appendChild(h('button', { type: 'button', cls: 'ent-chip all', 'aria-pressed': String(f.all), on: { click: function () { f.all = !f.all; changed(true); } } }, [mi('select_all'), h('span', { text: t('Everything') })]));
      if (!f.all) c.cats.filter(function (k) { return k !== 'player'; }).forEach(function (k) {
        var on = f.cats.indexOf(k) >= 0;
        chips.appendChild(h('button', { type: 'button', cls: 'ent-chip', 'data-c': k, 'aria-pressed': String(on), on: { click: function () { toggle(f.cats, k); changed(true); } } }, [h('i', { cls: 'd' }), h('span', { text: t(c.catName[k]) })]));
      });
      var ty = h('div', { cls: 'ent-pick' });
      f.types.forEach(function (id) { var o = c.typeInfo(id); ty.appendChild(h('button', { type: 'button', cls: 'ent-chip ty', 'data-c': o.category, 'aria-label': tf('Take out {0}', o.label), on: { click: function () { toggle(f.types, id); changed(true); } } }, [E.thumb({ type: id, category: o.category }, 26), h('span', { 'data-i18n-skip': '', text: o.label }), mi('close')])); });
      if (!f.all) ty.appendChild(h('button', { type: 'button', cls: 'ent-chip', 'aria-haspopup': 'listbox', on: { click: function (e) { c.openTypes(e.currentTarget, function (id) { if (f.types.indexOf(id) < 0 && f.types.length < 60) f.types.push(id); changed(true); }); } } }, [mi('add'), h('span', { text: t('Add a type') })]));
      body.appendChild(h('div', { cls: 'ent-box' }, [h('h4', { text: t('What') }), chips, f.all ? h('div', { cls: 'ent-hint' }, [mi('info'), h('span', { text: t('Everything except players and what is protected below.') })]) : ty]));
      /* protected */
      var g = h('div', { cls: 'ent-guard' });
      ui.kept = {};
      GUARD.forEach(function (x) {
        var on = f.off.indexOf(x[0]) < 0, n = h('small', { 'data-i18n-skip': '' }); ui.kept[x[0]] = n;
        g.appendChild(h('button', { type: 'button', role: 'switch', 'aria-checked': String(on), on: { click: function () { toggle(f.off, x[0]); changed(true); } } }, [mi(on ? x[2] : 'lock_open'), h('span', null, [h('b', { text: t(x[1]) }), n]), h('i', { cls: 'sw' })]));
      });
      body.appendChild(h('div', { cls: 'ent-box' }, [h('h4', null, [h('span', { text: t('Protected') }), f.off.length ? h('button', { type: 'button', cls: 'lnk', on: { click: function () { f.off = []; changed(true); } } }, h('span', { text: t('Protect all again') })) : null]), h('p', { text: t('These stay, whatever is chosen above. Players are never removed.') }), g]));
      paintKept();
    }
    function paintKept() { Object.keys(ui.kept || {}).forEach(function (k) { var n = R.plan && R.plan.kept[k]; ui.kept[k].textContent = n ? tf(n === 1 ? '{0} stays' : '{0} stay', nf(n)) : ''; }); }
    function toggle(l, v) { var i = l.indexOf(v); if (i >= 0) l.splice(i, 1); else l.push(v); }
    function select(label, opts, val, fn) {
      var s = h('select', { cls: 'ent-sel', 'aria-label': label }, opts.map(function (o) { return h('option', { value: o[0], 'data-i18n-skip': '', text: o[1], selected: o[0] === val }); }));
      s.addEventListener('change', function () { fn(s.value); }); return h('label', { cls: 'ent-fld' }, [h('span', { text: label }), s]);
    }
    function number(label, val, fn) {
      var i = h('input', { cls: 'ent-in', inputmode: 'numeric', value: val, 'aria-label': label });
      i.addEventListener('input', function () { if (/^-?\d+$/.test(i.value.trim())) fn(+i.value); });
      return { el: h('label', { cls: 'ent-fld' }, [h('span', { 'data-i18n-skip': '', text: label }), i]), set: function (v) { i.value = v; } };
    }
    function scope(s) {
      var f = R.f, a = centre();
      if (s === 'point' && a) { f.world = a.world; f.x = a.x; f.z = a.z; if (f.scope === 'world') { var m = c.map.center(); f.world = c.map.world() || f.world; f.x = m.x; f.z = m.z; } }
      if (s === 'world' && a) f.world = a.world;
      f.scope = s; changed(true); showArea();
    }
    function showArea() { var a = centre(), f = R.f; if (!a) return; if (f.scope === 'world') { if (c.map.world() !== f.world) c.onWorld(f.world); } else c.map.show({ world: a.world, x: a.x, z: a.z, radius: f.radius * 1.2 }); }
    function changed(whole) { R.plan = null; R.planErr = ''; if (whole) paint(); else { paintKept(); paintFoot(); onMap(); } count(); }
    function chosen() { var f = R.f; return f.all || f.cats.length || f.types.length; }
    function form() {
      var f = R.f, a = centre(); if (!a || !a.world) return null;
      return { world: a.world, scope: f.scope === 'world' ? 'world' : 'area', x: a.x, z: a.z, radius: f.radius, everything: f.all ? '1' : '', categories: f.all ? '' : f.cats.join(','), types: f.all ? '' : f.types.join(','), unprotect: f.off.join(',') };
    }
    var soon = c.debounce(recount, 320);
    function count(now) { if (R.tab !== 'remove') return; if (!chosen() || !form()) { R.seq++; R.planBusy = false; paintFoot(); return; } R.planBusy = true; paintFoot(); if (now === true) recount(); else soon(); }
    function recount() {
      var d = form(), q = ++R.seq; if (!d || !chosen()) return Promise.resolve(null);
      return c.post('plan', d).then(function (r) { if (q !== R.seq) return null; R.planBusy = false; if (r.ok) { R.plan = r; R.planErr = ''; } else { R.plan = null; R.planErr = r.message || 'The server did not answer.'; } paintKept(); paintFoot(); return r.ok ? r : null; });
    }
    function paintCount() {
      var p = R.plan, f = R.f, box = h('div', { cls: 'ent-count', 'aria-live': 'polite', 'data-busy': R.planBusy ? '1' : null });
      if (!chosen()) box.appendChild(h('span', { cls: 'd', text: t('Choose what to remove. You see the exact number first.') }));
      else if (R.planErr) box.appendChild(h('span', { cls: 'd bad', text: t(R.planErr) }));
      else {
        var keep = p ? Object.keys(p.kept).reduce(function (a, k) { return a + p.kept[k]; }, 0) : 0;
        box.appendChild(h('div', { cls: 'n' }, [h('b', { 'data-i18n-skip': '', text: p ? nf(p.count) : '\u2026' }), h('span', { text: p ? (p.count === 0 ? (keep ? tf('Nothing to remove, {0} protected stay', nf(keep)) : t('Nothing to remove')) : keep ? tf('will be removed, {0} protected stay', nf(keep)) : t('will be removed')) : t('Counting\u2026') })]));
        if (p && p.count) {
          var cats = c.cats.filter(function (k) { return p.categories[k]; });
          box.appendChild(h('div', { cls: 'bar', 'aria-hidden': 'true' }, cats.map(function (k) { return h('i', { 'data-c': k, style: 'flex-grow:' + p.categories[k] }); })));
          box.appendChild(h('div', { cls: 'cats' }, cats.map(function (k) { return h('span', { 'data-c': k }, [h('i'), h('em', { text: t(c.catName[k]) }), h('b', { 'data-i18n-skip': '', text: nf(p.categories[k]) })]); })));
        }
        if (p && p.capped) box.appendChild(h('span', { cls: 'd', text: tf('One run removes at most {0}. {1} match in total.', nf(p.count), nf(p.matching)) }));
      }
      box.appendChild(btn('dg', 'delete_sweep', p && p.count ? tf('Remove {0}', nf(p.count)) : t('Remove'), runMany, !p || !p.count || R.planBusy || running()));
      return box;
    }
    function runMany() {
      R.planBusy = true; paintFoot();
      recount().then(function (p) {
        if (!p) return;
        if (!p.count) { c.toast(t('Nothing to remove')); return; }
        var f = R.f, a = centre(), top = p.types.slice(0, 5).map(function (x) { return nf(x.count) + ' \u00d7 ' + x.label; }).join(', ') + (p.types.length > 5 ? ', ' + tf('and {0} more types', p.types.length - 5) : '');
        var place = f.scope === 'world' ? tf('in all of {0}', c.worldLabel(a.world)) : tf('within {0} blocks of {1} in {2}', nf(f.radius), a.label || a.x + ', ' + a.z, c.worldLabel(a.world));
        var off = f.off.length ? '\n' + tf('Not protected this time: {0}.', GUARD.filter(function (x) { return f.off.indexOf(x[0]) >= 0; }).map(function (x) { return t(x[1]); }).join(', ')) : '';
        confirm(p, top + '\n' + place + off + '\n' + t('Players are never removed. This cannot be undone.'));
      });
    }

    /* ------------------------------------------------------------ confirm, run, progress */
    function confirm(plan, text) {
      var title = tf(plan.count === 1 ? 'Remove {0} entity?' : 'Remove {0} entities?', nf(plan.count)), big = plan.count >= 1000;
      var o = { icon: 'delete_sweep', danger: true, title: title, body: text + (big ? '\n\n' + tf('Type {0} to confirm.', plan.count) : ''), cta: tf('Remove {0}', nf(plan.count)), cancel: t('Cancel') };
      if (big) { o.input = 'line'; o.inputLabel = t('Number'); o.maxLength = 8; }
      c.ask(o).then(function (ok) {
        if (!ok) return;
        if (big && String(ok).replace(/\D/g, '') !== String(plan.count)) { c.toast(t('The number does not match. Nothing was removed.'), true); return; }
        start(plan.plan, '');
      });
    }
    function start(plan, reason) {
      c.post('run', { plan: plan, reason: reason }).then(function (r) {
        if (r.ok) { R.plan = null; setJob(r); poll(); return; }
        if (r.reasonRequired) { c.ask({ icon: 'shield', title: t('A reason is needed'), body: c.tmsg(r.message), input: true, inputLabel: t('Reason'), cta: t('Continue'), cancel: t('Cancel') }).then(function (v) { if (v) start(plan, v); }); return; }
        c.toast(r.message || 'The server did not answer.', true); if (R.tab === 'remove') count(true); else if (r.status === 410) look();
      });
    }
    function running() { return !!R.job && R.job.state === 'running'; }
    function setJob(j) { R.job = j.state === 'none' ? null : j; paintFoot(); }
    var timer = 0, dead = false;
    function poll() {
      clearTimeout(timer);
      timer = setTimeout(function () {
        c.getJSON('job').then(function (j) {
          if (dead) return;
          if (!j.ok) { if (running()) poll(); return; }
          var was = running(); setJob(j);
          if (running()) { poll(); return; }
          if (was) { R.fresh = true; paintFoot(); c.reload(); if (R.tab === 'suggest') look(); else { R.sug = null; paint(); count(true); } }
        }).catch(function () { if (!dead && running()) poll(); });
      }, 350);
    }
    function paintFoot() {
      clear(foot); var j = R.job;
      if (running()) {
        var pc = j.total ? j.done * 100 / j.total : 0;
        foot.appendChild(h('div', { cls: 'ent-job', role: 'status' }, [h('div', { cls: 'hd' }, [h('b', { text: tf('Removing {0} of {1}', nf(j.done), nf(j.total)) }), h('span', { 'data-i18n-skip': '', text: j.user })]),
          h('div', { cls: 'pb', role: 'progressbar', 'aria-valuemin': 0, 'aria-valuemax': 100, 'aria-valuenow': Math.round(pc), 'aria-label': t('Progress') }, h('i', { style: 'width:' + pc.toFixed(1) + '%' })), btn('tn', 'stop_circle', t('Cancel'), function () { c.post('cancel', {}).then(function (r) { if (!r.ok) c.toast(r.message, true); }); })]));
        return;
      }
      if (j && R.fresh) {
        var bits = [j.missing ? tf('{0} were already gone.', nf(j.missing)) : '', j.skipped ? tf('{0} are protected by now and stayed.', nf(j.skipped)) : ''].filter(Boolean).join(' ');
        foot.appendChild(h('div', { cls: 'ent-done', 'data-st': j.state, role: 'status' }, [mi(j.state === 'done' ? 'task_alt' : j.state === 'cancelled' ? 'block' : 'error'), h('span', null, [h('b', { text: j.state === 'done' ? tf(j.removed === 1 ? '{0} entity removed' : '{0} entities removed', nf(j.removed)) : j.state === 'cancelled' ? tf('Cancelled after {0}', nf(j.removed)) : tf('Stopped after {0}, the server did not answer', nf(j.removed)) }), bits ? h('small', { text: bits }) : null]),
          h('button', { type: 'button', cls: 'ent-ibtn', 'aria-label': t('Close'), on: { click: function () { R.fresh = false; paintFoot(); } } }, mi('close'))]));
      }
      if (R.tab === 'remove') foot.appendChild(paintCount());
    }
    function empty(icon, title, text, act) { return h('div', { cls: 'ent-empty sm' }, [h('div', { cls: 'art' }, [c.blob(2, 'var(--pc)', 1), mi(icon)]), h('h3', { text: title }), h('p', { text: text }), act ? h('div', { cls: 'acts' }, act) : null]); }

    return {
      el: el,
      ready: function () { /* first data: draw, look for suggestions, pick up a run that is still going */
        paint(); if (R.tab === 'suggest') look(); else { count(true); showArea(); }
        c.getJSON('job').then(function (j) { if (j.ok && j.state === 'running') { setJob(j); poll(); } }).catch(function () { });
      },
      data: function () { if (R.tab === 'remove' && !el.contains(document.activeElement)) paint(); if (R.tab === 'remove' && !running()) count(true); },
      area: function (a) { var f = R.f; f.radius = a.radius; if (f.scope === 'point') { f.x = a.x; f.z = a.z; if (ui.x) { ui.x.set(a.x); ui.z.set(a.z); } } if (ui.radius) ui.radius(); R.plan = null; paintKept(); count(); },
      around: function (e) { R.f.scope = 'point'; R.f.world = e.world; R.f.x = Math.round(e.x); R.f.z = Math.round(e.z); R.f.all = false; R.f.cats = []; R.f.types = [e.type]; R.plan = null; go('remove'); },
      stop: function () { dead = true; clearTimeout(timer); }
    };
  };
})();
