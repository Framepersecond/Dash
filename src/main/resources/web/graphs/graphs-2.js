
  /* ---- sentences ---- */
  var EV = {
    start: ['power', 'Server started'], restart: ['restart_alt', 'Restart'], crash: ['bolt', 'Started again, the server was not shut down properly before'],
    stop: ['power_off', 'Server stopped'], reload: ['refresh', 'Plugins reloaded'], backup: ['inventory_2', 'Backup finished'],
    plugin: ['extension', root.getAttribute('data-changed')], setting: ['tune', 'Settings changed']
  };
  function evText(e) {
    if (e.kind === 'restart' && e.sec) return say('Restart, {0} offline', lasting(e.sec));
    var s = T(EV[e.kind][1]);
    return s + (e.name ? ': ' + e.name : e.count ? ' (' + num(e.count) + ')' : '');
  }
  function crowd(e) {
    if (e.players == null) return e.tps < 18 ? say('TPS fell to {0}.', num(e.tps, 1)) : say('Ticks took up to {0}.', ms(e.mspt));
    if (e.tps < 18) return e.players === 0 ? say('TPS fell to {0} with nobody online.', num(e.tps, 1)) : e.players === 1 ? say('TPS fell to {0} with one player online.', num(e.tps, 1)) : say('TPS fell to {0} with {1} players online.', num(e.tps, 1), num(e.players));
    return e.players === 0 ? say('Ticks took up to {0} with nobody online.', ms(e.mspt)) : e.players === 1 ? say('Ticks took up to {0} with one player online.', ms(e.mspt)) : say('Ticks took up to {0} with {1} players online.', ms(e.mspt), num(e.players));
  }
  var CAUSE = {
    start: 'That was right after the server started.', backup: 'A backup finished around that time.', change: 'Something was changed on the server shortly before.',
    memory: 'The memory was almost full at that time.', machine: 'Other programs on this machine kept the processor busy.', players: 'That was one of the busiest moments.',
    other: 'With even more players there was no lag, so look for another reason.'
  };
  function put(el, parts) { el.textContent = ''; parts.filter(Boolean).forEach(function (p, i) { if (i) el.append(' '); el.append(h('span', '', p)); }); }
  function real() { return V.lag.filter(function (e) { return e.cause !== 'start'; }); }
  function worst(list) { return list.reduce(function (a, e) { return !a || (e.tps < 18 || a.tps < 18 ? e.tps < a.tps : e.mspt > a.mspt) ? e : a; }, null); }
  function calm() {
    if (!V.complete) return T('No lag since the recording started');
    return T({ '1h': 'No lag in the last hour', '6h': 'No lag in the last 6 hours', '24h': 'No lag in the last 24 hours', '7d': 'No lag in the last 7 days' }[range]);
  }
  function story() {
    var lag = real(), w = worst(lag), box = $('.gr-story'), tone = 'ok', ic = 'check_circle', title, sub, S = V.stats;
    var now = V.lag.length && V.now - V.lag[V.lag.length - 1].to < 45000 ? V.lag[V.lag.length - 1] : null;
    if (now) { tone = 'err'; ic = 'speed'; title = T('Lagging right now'); sub = [crowd(now), CAUSE[now.cause] && T(CAUSE[now.cause])]; }
    else if (w) {
      tone = 'warn'; ic = 'speed';
      title = lag.length === 1 ? say('Lag once, at {0}', when(w.at)) : say('Lag {0} times, worst at {1}', num(lag.length), when(w.at));
      sub = [crowd(w), CAUSE[w.cause] && T(CAUSE[w.cause])];
    } else {
      title = calm();
      var p = S.players;
      sub = [V.lag.length ? T('Only the start of the server was slow, which is normal.') : null, !p ? null : p.worst === 0 ? T('Nobody was online.') : say('Most players at {0}: {1}.', when(p.at), num(p.worst))];
    }
    box.setAttribute('data-tone', tone); $('.gr-badge .material-symbols-rounded').textContent = ic;
    $('.gr-title', box).textContent = title; put($('[data-say]', box), sub);
  }
  /* the small mark in front says which part of the chart is meant */
  function fact(kind, color, label, value) { var s = h('span'), k = h('span', 'gr-key ' + kind); k.style.setProperty('--c', color); if (color || kind) s.append(k); s.append(h('span', '', label), h('b', '', value)); return s; }
  function facts(k, list) { var el = $('[data-chart="' + k + '"] .gr-facts'); el.textContent = ''; list.filter(Boolean).forEach(function (f) { el.append(f); }); }
  function lastOf(a) { for (var i = a.length - 1; i >= 0; i--) if (a[i] != null) return a[i]; return null; }
  function readings() {
    var S = V.stats, lag = real(), sum = 0, longest = 0, c = CH, u = V.usual || {};
    if (!S.tps) return;
    lag.forEach(function (e) { sum += e.sec; longest = Math.max(longest, e.sec); });
    var out = {};
    out.tps = lag.length > 1 ? say('Lag for {0} in total, the longest stretch took {1}.', lasting(sum), lasting(longest)) : lag.length ? say('Lag for {0} in total.', lasting(sum))
      : S.tps.worst >= 19 ? T('Full speed the whole time.') : T('Small dips, too short to notice in the game.');
    var use = S.mspt.typical / 50 * 100, slow = S.mspt.slow || 0;
    out.mspt = use >= 70 ? say('Close to the limit: a tick may take 50 ms and typically needs {0}.', ms(S.mspt.typical))
      : slow > 50 ? say('Fine on average, but at the worst moment one tick in twenty took {0} or longer.', ms(slow))
        : say('Uses {0} of the 50 ms a tick may take.', pct(Math.max(1, use)));
    var gc = S.ram.afterGc, max = S.ram.max || 1;
    out.ram = gc == null ? say('Used at most {0} of the memory it may use.', pct(S.ram.worst / max * 100))
      : gc / max > .85 ? say('Almost full: {0} of {1} stay in use even after a cleanup.', mem(gc), mem(max)) : say('After a cleanup only {0} of {1} stay in use, so there is room.', mem(gc), mem(max));
    if (gc != null && gc / max > .6 && gc / max <= .85) out.ram = say('After a cleanup {0} of {1} stay in use.', mem(gc), mem(max));
    var pk = S.cpu.worst, own = S.cpu.ownAtPeak;
    out.cpu = pk >= 85 && own != null && own < pk / 2 ? T('The peaks come from other programs on this machine, not from the server.') : S.cpu.typical >= 80 ? T('The machine is busy almost all the time.')
      : pk >= 90 ? T('Enough power most of the time, but the peaks reach the limit.') : T('The machine has power to spare.');
    Object.keys(out).forEach(function (k) { $('[data-chart="' + k + '"] [data-say]').textContent = out[k]; });
    var uTxt = T(range === '7d' ? 'Average day' : 'Usual at this hour');
    facts('players', [fact('', c.players.c, T('Players online'), S.players ? num(S.players.worst) + ' ' + T('at most') : '–'), u.players ? fact('dash', '', uTxt, num(Math.round(lastOf(u.players)))) : null, V.lag.length ? fact('lag', '', T('Lag'), lasting(V.lag.reduce(function (a, e) { return a + e.sec; }, 0))) : null]);
    facts('tps', [fact('', c.tps.c, T('Typical'), num(S.tps.typical, 1)), fact('band', c.tps.c, T('Lowest'), num(S.tps.worst, 1) + (S.tps.worst < 19 ? ' · ' + when(S.tps.at) : ''))]);
    facts('mspt', [fact('', c.mspt.c, T('Typical'), ms(S.mspt.typical)), fact('band', c.mspt.c, T('Slowest'), ms(Math.max(S.mspt.worst, slow)) + ' · ' + when(slow > S.mspt.worst ? S.mspt.slowAt : S.mspt.at)), u.mspt ? fact('dash', '', uTxt, ms(lastOf(u.mspt))) : null]);
    facts('ram', [fact('', c.ram.c, T('Highest'), mem(S.ram.worst)), gc != null ? fact('fill', c.ram.c, T('After cleanup'), mem(gc)) : null, fact('', '', T('Limit'), mem(max))]);
    facts('cpu', [fact('', c.cpu.c, T('Whole machine'), pct(S.cpu.typical) + ' ' + T('typical')), S.cpu.own != null ? fact('fill', c.cpu.c, T('This server'), pct(S.cpu.own)) : null, fact('', '', T('Highest'), pct(pk) + ' · ' + when(S.cpu.at))]);
    var note = $('#gr-note'), bits = [];
    if (!V.complete) bits.push(say('Recording since {0}.', new Date(V.from).toLocaleString(LOC, { weekday: 'short', hour: 'numeric', minute: '2-digit' })));
    if (!V.usual) bits.push(T('The usual level for comparison appears after three days of recording.'));
    put(note, bits); note.hidden = !bits.length;
  }

  /* ---- hours of the day and room for players ---- */
  function foot() {
    var box = $('.gr-foot'), H = V.hours, L = V.load; box.textContent = '';
    if (H) {
      var off = Math.round(-new Date().getTimezoneOffset() / 60), a = [], i, mx = 0, mi = 0;
      for (i = 0; i < 24; i++) a.push(H.avg[((i - off) % 24 + 24) % 24]);
      a.forEach(function (v, n) { if (v != null && v > mx) { mx = v; mi = n; } });
      if (mx >= .5) {
        var best = null, at = 0;
        for (i = 0; i < 24; i++) { var q = [a[i], a[(i + 1) % 24], a[(i + 2) % 24]]; if (q.indexOf(null) < 0) { var sum = q[0] + q[1] + q[2]; if (best == null || sum < best - 1e-9) { best = sum; at = i; } } }
        var hh = function (n) { var d = new Date(); d.setHours(n % 24, 0, 0, 0); return clock(d.getTime()); };
        var c = h('section', 'gr-sub gr-hours'), strip = h('div', 'gr-strip'), nowH = new Date().getHours();
        c.append(h('h3', '', T('Players by time of day')));
        a.forEach(function (v, n) { var e = h('i', v == null ? 'none' : ''); if (n === nowH) e.classList.add('now'); if (v != null) e.style.setProperty('--v', String(Math.round(v / mx * 92))); e.title = hh(n) + ' – ' + hh(n + 1) + ': ' + (v == null ? T('No data') : num(v, 1)); strip.append(e); });
        for (i = 0; i < 24; i += 6) { var l = h('span', '', hh(i)); l.style.gridColumn = (i + 1) + '/span 6'; strip.append(l); }
        strip.setAttribute('role', 'img'); strip.setAttribute('aria-label', T('Players by time of day') + ': ' + a.map(function (v, n) { return hh(n) + ' ' + (v == null ? '–' : num(v, 1)); }).join(', '));
        c.append(strip);
        var p = h('p'); put(p, [say('Busiest from {0} with {1} players on average.', hh(mi), num(mx, mx < 10 ? 1 : 0)), best != null && best / 3 < mx * .5 ? say('Quietest from {0} to {1}, a good time for restarts and backups.', hh(at), hh(at + 3)) : null]); c.append(p); box.append(c);
      }
    }
    if (L) {
      var r = h('section', 'gr-sub gr-room'), d = h('div');
      if (L.room) { r.append(h('b', '', num(L.room))); d.append(h('h3', '', T('Players before it lags'))); }
      else d.append(h('h3', '', T('Load per player')));
      d.append(h('p', '', L.room ? say('Estimate from this week: each player adds about {0} to a tick.', ms(L.perPlayer)) : say('Each player adds about {0} to a tick. The limit is far away.', ms(L.perPlayer))));
      r.append(d); box.append(r);
    }
    box.hidden = !box.children.length;
  }

  /* ---- the lane with the events, and the same as a list ---- */
  function lane() {
    var el = $('.gr-lane'), W = el.clientWidth, groups = [], sig = JSON.stringify([W, V.from, V.lag, V.events]);
    if (!W || el._sig === sig) return;
    /* a refresh must not take the focus away from somebody who walks through the events with the keyboard */
    var held = el.contains(document.activeElement) ? document.activeElement._t : null;
    el._sig = sig; el.textContent = '';
    V.lag.forEach(function (e) { var i = h('i'), a = Math.max(0, X(e.from, W)); i.style.left = f1(Math.min(W - 8, a)) + 'px'; i.style.width = f1(Math.max(8, Math.min(W, X(e.to, W)) - a)) + 'px'; el.append(i); });
    V.events.forEach(function (e) { var x = Math.max(14, Math.min(W - 14, X(e.t, W))), g = groups[groups.length - 1]; if (g && x - g.x < 34) g.list.push(e); else groups.push({ x: x, list: [e] }); });
    var rank = ['backup', 'setting', 'plugin', 'reload', 'start', 'stop', 'restart', 'crash'];
    groups.forEach(function (g) {
      var main = g.list.reduce(function (a, e) { return rank.indexOf(e.kind) > rank.indexOf(a.kind) ? e : a; }), b = h('button', 'gr-ev' + (main.kind === 'crash' ? ' bad' : ''));
      b.type = 'button'; b.style.left = f1(g.x) + 'px'; b.append(icon(EV[main.kind][0])); if (g.list.length > 1) { var badge = h('b', '', num(g.list.length)); badge.setAttribute('aria-hidden', 'true'); b.append(badge); }
      b.append(h('span', 'gr-sr', g.list.slice(0, 6).map(function (e) { return when(e.t) + ' ' + evText(e); }).join('; ')));
      var show = function () { b.setAttribute('data-on', ''); setCross(main.t, 'players', g.list); }, hide = function () { b.removeAttribute('data-on'); clear(); };
      b.addEventListener('pointerenter', show); b.addEventListener('pointerleave', function (e) { if (e.pointerType !== 'touch') hide(); });
      b.addEventListener('focus', show); b.addEventListener('blur', hide); b.addEventListener('click', show);
      b.addEventListener('keydown', function (e) { if (e.key === 'Escape') hide(); });
      b._t = main.t; el.append(b); if (held === main.t) b.focus({ preventScroll: true });
    });
  }
  function log() {
    var sig = JSON.stringify([range, V.lag, V.events]); if (log.sig === sig) return; log.sig = sig;
    var ol = $('.gr-log ol'), all = V.events.map(function (e) { return { t: e.t, ic: EV[e.kind][0], tx: [evText(e)], cls: e.kind === 'crash' ? 'bad' : '' }; });
    V.lag.forEach(function (e) { all.push({ t: e.at, ic: 'speed', cls: 'lag', tx: [say('Lag for {0}.', lasting(e.sec)), crowd(e), CAUSE[e.cause] && T(CAUSE[e.cause])] }); });
    all.sort(function (a, b) { return b.t - a.t; }); ol.textContent = '';
    all.forEach(function (e) { var li = h('li', e.cls), b = h('button'), tx = h('span'); b.type = 'button'; put(tx, e.tx); b.append(icon(e.ic), h('time', '', when(e.t)), tx); b.addEventListener('click', function () { setCross(e.t, 'players'); $('.gr-story').scrollIntoView({ block: 'nearest', behavior: m3.reduced() ? 'auto' : 'smooth' }); }); li.append(b); ol.append(li); });
    $('.gr-log').hidden = !all.length; $('.gr-log [data-n]').textContent = num(all.length);
  }
