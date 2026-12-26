(function () {
  var root = document.querySelector('.adp[data-screen-label="Teleport"]');
  if (!root) return;
  var map = document.getElementById('tp-map'), pin = document.getElementById('tp-pin');
  var dest = document.getElementById('tp-dest'), go = document.getElementById('tp-go'), goT = document.getElementById('tp-go-t');
  function pick(name) {
    [].forEach.call(root.querySelectorAll('[data-tp-pick]'), function (e) { e.toggleAttribute('data-sel', e.getAttribute('data-tp-pick') === name); });
    [].forEach.call(root.querySelectorAll('[data-tp-dot]'), function (e) { e.toggleAttribute('data-sel', e.getAttribute('data-tp-dot') === name); });
    if (!dest) return;
    dest.value = name; go.disabled = false;
    goT.textContent = Adp.tf('Teleport to {0}', name);
  }
  [].forEach.call(root.querySelectorAll('[data-tp-pick]'), function (e) {
    e.addEventListener('click', function () { pick(e.getAttribute('data-tp-pick')); });
  });
  if (map && !map.hasAttribute('data-ro')) {
    map.addEventListener('click', function (ev) {
      var r = map.getBoundingClientRect(), fx = (ev.clientX - r.left) / r.width, fz = (ev.clientY - r.top) / r.height;
      var span = parseFloat(map.dataset.span), bx = Math.floor(parseFloat(map.dataset.x0) + fx * span), bz = Math.floor(parseFloat(map.dataset.z0) + fz * span);
      /* the middle of the block: on its corner a player would also reach into three neighbours */
      var x = bx + .5, z = bz + .5;
      var fxI = root.querySelector('.adp-tp-form [name=x]'), fzI = root.querySelector('.adp-tp-form [name=z]');
      if (fxI) { fxI.value = x; fxI.dispatchEvent(new Event('input', { bubbles: true })); }
      if (fzI) { fzI.value = z; fzI.dispatchEvent(new Event('input', { bubbles: true })); }
      height(bx, bz);
      pin.hidden = false; pin.style.left = (fx * 100) + '%'; pin.style.top = (fz * 100) + '%';
      if (!Adp.reduced() && pin.animate) pin.animate([{ transform: 'translate(-50%,-100%) scale(.4)', opacity: 0 }, { transform: 'translate(-50%,-100%) scale(1)', opacity: 1 }], { duration: 260, easing: 'cubic-bezier(.2,0,0,1)' });
    });
  }

  /* ---------------------------------------------------------------- the ground */
  var canvas = document.getElementById('tp-ground'), state = document.getElementById('tp-state'), note = document.getElementById('tp-note');
  if (!map || !canvas || !state) return;
  var X0 = +map.dataset.x0, Z0 = +map.dataset.z0, SPAN = +map.dataset.span, run = 0, drawn = 0, left = [], size = 128, ctx = canvas.getContext('2d');

  function show(kind, icon, title, text) {
    state.textContent = ''; state.hidden = !kind;
    state.toggleAttribute('data-bad', kind === 'bad'); state.toggleAttribute('data-busy', kind === 'busy');
    if (!kind) return;
    state.appendChild(Adp.icon(icon));
    state.appendChild(Adp.h('div', null, [Adp.h('b', { text: title }), text ? Adp.h('small', { text: text }) : null]));
    if (kind === 'busy') return;
    state.appendChild(Adp.h('button', {
      type: 'button', cls: 'adp-btn m3b', 'data-kind': 'tonal', id: 'tp-retry', text: Adp.t('Try again'),
      on: { click: function (ev) { ev.stopPropagation(); load(); } }
    }));
  }
  function fail(why) {
    show('bad', 'error', drawn ? Adp.t('Part of the map is missing') : Adp.t('The map could not be loaded'), why);
  }
  /* the height at a picked spot; the field stays as it is when nobody can say, and when it was typed in meanwhile */
  var picks = 0;
  function height(x, z) {
    var y = root.querySelector('.adp-tp-form [name=y]'), line = document.getElementById('tp-height'), id = ++picks;
    if (!y || !line) return;
    var before = y.value;
    line.hidden = true;
    get({ world: map.dataset.world, x: x, z: z, stand: 1 }).then(function (j) {
      if (id !== picks || y.value !== before) return;
      if (j.ok && j.found) {
        y.value = j.y; y.dispatchEvent(new Event('input', { bubbles: true }));
        return;
      }
      line.textContent = !j.ok ? j.why + ' ' + Adp.t('The height stays as it is.')
        : j.loaded ? Adp.t('There is no safe place to stand here. The height stays as it is.')
          : Adp.t('The ground here is not loaded, so the height stays as it is. Check it before you teleport.');
      line.hidden = false;
    });
  }
  /* always resolves with {ok} or {ok:false, why} so no failure can disappear */
  function get(params) {
    var path = '/api/entities/ground?' + new URLSearchParams(params).toString(), ctl = window.AbortController ? new AbortController() : null;
    var late = Adp.t('The server did not answer in time. It may be busy or still starting.');
    var timer = setTimeout(function () { if (ctl) ctl.abort(); }, 45000);
    return fetch(window.dashUrl ? window.dashUrl(path) : path, { credentials: 'same-origin', cache: 'no-store', headers: { Accept: 'application/json' }, signal: ctl ? ctl.signal : undefined })
      .then(function (res) {
        if (res.status === 401 || res.redirected) return { ok: false, why: Adp.t('You are signed out. Sign in again to see the map.') };
        if (res.status === 403) return { ok: false, why: Adp.t('Your role may not see this map.') };
        return res.json().then(function (j) { return j && j.ok ? j : { ok: false, why: j && j.message ? Adp.t(j.message) : late }; }, function () { return { ok: false, why: late }; });
      }, function (e) { return { ok: false, why: e && e.name === 'AbortError' ? late : Adp.t('The panel cannot be reached. Check your connection.') }; })
      .then(function (j) { clearTimeout(timer); return j; });
  }
  function paint(key, b64) {
    return new Promise(function (done) {
      var im = new Image(), q = key.split(',');
      im.onload = function () {
        ctx.clearRect(q[0] * size - X0, q[1] * size - Z0, size, size);
        ctx.drawImage(im, q[0] * size - X0, q[1] * size - Z0);
        drawn++; map.setAttribute('data-ground', ''); done(true);
      };
      im.onerror = function () { done(false); };
      im.src = 'data:image/png;base64,' + b64;
    });
  }
  /* true when a visible part of the square has no ground */
  function holes() {
    var a = ctx.getImageData(0, 0, SPAN, SPAN).data, n = 0;
    for (var i = 3; i < a.length; i += 4) if (!a[i]) n++;
    return n > SPAN * SPAN * .01;
  }
  function finish() {
    var gaps = holes();
    if (!drawn) show('empty', 'grid_on', Adp.t('This area is not loaded'), Adp.t('The server keeps only the ground around living players ready. If this player has died, try again after they respawn. You can still pick a spot on the grid.'));
    else show();
    if (note) { note.hidden = !(drawn && gaps); note.textContent = Adp.t('Where you see the grid, the server has not loaded the ground. You can still pick a spot there.'); }
  }
  function next(id, tries) {
    if (id !== run || !map.isConnected) return;
    if (!left.length) { finish(); return; }
    var ask = left.slice(0, 6);
    get({ world: map.dataset.world, t: ask.join(';') }).then(function (j) {
      if (id !== run) return;
      if (!j.ok) { fail(j.why); return; }
      var got = ask.filter(function (k) { return j.tiles && j.tiles[k]; });
      Promise.all(got.map(function (k) { return paint(k, j.tiles[k]); })).then(function (ok) {
        if (id !== run) return;
        got = got.filter(function (k, i) { return ok[i]; });
        left = left.filter(function (k) { return got.indexOf(k) < 0; });
        if (got.length) { next(id, 0); return; }
        /* the server is still reading the ground for somebody else: wait a little, but not forever */
        if (tries >= 4) { fail(Adp.t('The server did not answer in time. It may be busy or still starting.')); return; }
        setTimeout(function () { next(id, tries + 1); }, 1500);
      });
    });
  }
  function load() {
    var id = ++run; drawn = map.hasAttribute('data-ground') ? 1 : 0; left = [];
    if (note) note.hidden = true;
    show('busy', 'progress_activity', Adp.t('Loading the map'));
    get({ world: map.dataset.world, x: X0, z: Z0, span: SPAN }).then(function (j) {
      if (id !== run) return;
      if (!j.ok) { fail(j.why); return; }
      size = j.size || size;
      left = j.tiles.map(function (q) { return q[0] + ',' + q[1]; });
      next(id, 0);
    });
  }
  load();
})();
