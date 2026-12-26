/* Plugin updates: small helpers around plain forms. Without this file every button still works. */
(function () {
  'use strict';
  var root = document.querySelector('.ops[data-page="updates"]');
  var page = root && root.querySelector('.upd');
  if (!page || page.__updReady || !window.m3) return;
  page.__updReady = true;
  function all(sel, from) { return Array.prototype.slice.call((from || page).querySelectorAll(sel)); }
  if (window.__updQuiet) { root.classList.add('upd-quiet'); window.__updQuiet = false; }

  // ---------------------------------------------------------------- unsaved settings and ticked boxes survive the page's own refresh
  var form = page.querySelector('[data-upd-settings]');
  var dirty = false;
  if (form) {
    var note = form.querySelector('[data-upd-dirty]');
    var mark = function () { dirty = true; if (note) note.hidden = false; };
    form.addEventListener('input', mark);
    form.addEventListener('change', mark);
    var hours = form.querySelector('[name="interval"]');
    if (hours) hours.addEventListener('input', function () {
      all('[data-ops-fill="interval"]', form).forEach(function (b) { b.setAttribute('aria-pressed', String(b.getAttribute('data-v') === hours.value)); });
    });
  }
  function inUse() { return dirty || all('.upd-pick input:checked,.upd-log[open]').length > 0 || !!document.querySelector('dialog[open]'); }

  // ---------------------------------------------------------------- while work runs: ask a small address, refresh only when something changed
  if (page.hasAttribute('data-busy')) {
    var sig = page.getAttribute('data-sig'), path = m3.path(), asking = false;
    m3.every(function () {
      if (asking || document.hidden || m3.path() !== path) return;
      asking = true;
      fetch(m3.url(page.getAttribute('data-state')), { credentials: 'same-origin', headers: { Accept: 'application/json' } })
        .then(function (r) { return r.ok ? r.json() : null; })
        .then(function (j) {
          asking = false;
          if (j && j.sig !== sig && !inUse()) { sig = j.sig; window.__updQuiet = true; m3.reload(); }
        }).catch(function () { asking = false; });
    }, 4000);
  }

  // ---------------------------------------------------------------- the open tab stays in the address, so a refresh keeps it
  function remember(tab) {
    try {
      var u = new URL(location.href);
      u.searchParams.delete('m'); u.searchParams.delete('e');
      if (tab === 'updates') u.searchParams.delete('tab'); else u.searchParams.set('tab', tab);
      history.replaceState(history.state, '', u.pathname + u.search + u.hash);
    } catch (x) { /* the address stays as it is */ }
  }
  all('.ops-tab').forEach(function (b) { b.addEventListener('click', function () { remember(b.getAttribute('data-tab')); }); });

  page.addEventListener('click', function (e) {
    var t = e.target.closest ? e.target : null;
    if (!t) return;
    var go = t.closest('[data-upd-tab]');
    if (go) {
      var tab = page.querySelector('.ops-tab[data-tab="' + go.getAttribute('data-upd-tab') + '"]');
      if (tab) tab.click();
      var field = page.querySelector('[name="' + go.getAttribute('data-focus') + '"]');
      if (field) setTimeout(function () { field.focus(); field.scrollIntoView({ block: 'center' }); }, 60);
    }
    if (t.closest('[data-upd-restart]')) m3.restart();
    // the button of one row means this row only, whatever else is ticked
    if (t.closest('[data-only]')) all('.upd-pick input:checked').forEach(function (c) { c.checked = false; c.dispatchEvent(new Event('change', { bubbles: true })); });
  });

  // ---------------------------------------------------------------- direct installs are only offered when every ticked one is trusted
  var pick = page.querySelector('.upd-pick');
  if (pick && pick.querySelector('[data-needs-trust]')) {
    var trust = function () {
      var on = all('input[name^="pick."]:checked', pick);
      var ok = on.length > 0 && on.every(function (c) { return c.hasAttribute('data-trusted'); });
      all('[data-needs-trust]', pick).forEach(function (x) { x.hidden = !ok; });
    };
    pick.addEventListener('change', trust);
    var every = pick.querySelector('[data-ops-pick-all]');
    if (every) every.addEventListener('click', function () { setTimeout(trust, 0); });
    trust();
  }

  // ---------------------------------------------------------------- an answer the moment something is pressed (these forms load the page again)
  m3.pageOn('submit', function (e) {
    var f = e.target;
    if (e.defaultPrevented || !page.contains(f)) return;
    dirty = false;
    var btn = e.submitter;
    setTimeout(function () {
      if (btn) m3.busy(btn, true);
      if (f.hasAttribute('data-upd-check')) {
        var h = page.querySelector('[data-upd-title]'), p = page.querySelector('[data-upd-sub]');
        if (h) h.textContent = 'Looking for updates';
        if (p) p.textContent = 'This takes a few seconds. Nothing is changed.';
        page.classList.add('is-checking');
      }
    }, 0);
  });

  // ---------------------------------------------------------------- several tested updates, one after the other through the button of each
  var many = page.querySelector('[data-upd-all]');
  if (many) many.addEventListener('click', function () { // runs after the panel's confirmation dialog
    var ids = many.getAttribute('data-upd-all').split(','), bad = 0;
    var arm = page.querySelector('[data-upd-arm]');
    if (!arm) return;
    var action = arm.form.getAttribute('action');
    m3.busy(many, true);
    ids.reduce(function (p, id) {
      return p.then(function () {
        return fetch(m3.url(action), { method: 'POST', credentials: 'same-origin', headers: { 'X-Requested-With': 'dash-mutation', 'Content-Type': 'application/x-www-form-urlencoded' }, body: new URLSearchParams({ id: id, restart: '' }) })
          .then(function (r) { if (!r.ok || /[?&]e=1/.test(r.url)) bad++; }, function () { bad++; });
      });
    }, Promise.resolve()).then(function () {
      m3.toast(bad ? 'Not every update could be prepared. Look at the ones that are left.' : 'Prepared. The next restart installs them.', bad ? { error: true } : undefined);
      remember('updates');
      m3.reload();
    });
  });

  // ---------------------------------------------------------------- the watch bar moves with the clock
  var watches = all('.upd-watch');
  if (watches.length) {
    var skew = (parseInt(root.getAttribute('data-now'), 10) || Date.now()) - Date.now();
    m3.every(function () {
      watches.forEach(function (w) {
        var a = +w.getAttribute('data-from'), z = +w.getAttribute('data-to'), bar = w.querySelector('.ops-bar>i');
        if (bar && z > a) bar.style.setProperty('--w', Math.max(0, Math.min(100, (Date.now() + skew - a) / (z - a) * 100)).toFixed(1) + '%');
      });
    }, 1000);
  }
})();
