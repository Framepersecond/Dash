/* Offsite backups: the settings group of the chosen target, and the helpers of the setup guide. The key file is read in the
   browser only to show the address of the service account; its text goes nowhere but into the form field. */
(function () {
  'use strict';
  var root = document.querySelector('.ops[data-page="offsite"]');
  if (!root || root.__ofReady) return;
  root.__ofReady = true;
  var all = function (sel, el) { return Array.prototype.slice.call((el || root).querySelectorAll(sel)); };
  var T = function (s) { return window.__dashT ? window.__dashT(s) : s; };

  // ------------------------------------------------------------ settings form: only the group of the chosen target
  all('[data-of-settings]').forEach(function (form) {
    form.addEventListener('change', function (e) {
      if (e.target.name === 'drive_way') all('[data-of-way]', form).forEach(function (g) { g.hidden = g.getAttribute('data-of-way') !== e.target.value; });
      if (e.target.name !== 'target') return;
      all('[data-of-group]', form).forEach(function (g) { g.hidden = g.getAttribute('data-of-group') !== e.target.value; });
    });
  });

  // ------------------------------------------------------------ S3: https:// and the region follow from the endpoint
  all('[data-of-endpoint]').forEach(function (inp) {
    inp.addEventListener('change', function () {
      var v = inp.value.trim().replace(/\/+$/, '');
      if (v && !/^https?:\/\//i.test(v)) v = 'https://' + v;
      inp.value = v;
      var m = /^https:\/\/s3\.([a-z0-9-]+)\.(?:backblazeb2|amazonaws)\.com$/i.exec(v) || /^https:\/\/([a-z0-9]+)\.your-objectstorage\.com$/i.exec(v);
      var region = inp.form && inp.form.elements.s3_region;
      if (region && (m || /\.r2\.cloudflarestorage\.com$/i.test(v))) region.value = m ? m[1].toLowerCase() : 'auto';
    });
  });

  // ------------------------------------------------------------ Drive: folder address -> id, key file -> address of the account
  all('[data-of-folder]').forEach(function (inp) {
    var note = inp.closest('.og-do') && inp.closest('.og-do').querySelector('[data-of-folder-note]');
    function read() {
      var m = /(?:\/folders\/|[?&]id=)([A-Za-z0-9_-]{10,100})/.exec(inp.value);
      if (note) note.textContent = m ? T('Found the id of the folder.') : '';
      return m;
    }
    inp.addEventListener('input', read);
    inp.addEventListener('change', function () { var m = read(); if (m) inp.value = m[1]; });
  });
  var key = root.querySelector('.og textarea[name=drive_key]'), file = root.querySelector('[data-of-file]'), say = root.querySelector('[data-of-key]');
  function readKey() {
    var text = key.value.trim(), mail = '', kind = '';
    if (!text) return;
    try { var j = JSON.parse(text); kind = j.type; mail = String(j.client_email || ''); } catch (e) { kind = ''; }
    var ok = kind === 'service_account' && /^[^\s@]+@[^\s@]+$/.test(mail);
    say.textContent = T(ok ? 'The key is fine. Now share the drive with this address.' : 'This is not the key of a service account. Choose the .json file that Google saved in step 4.');
    all('[data-of-mail]').forEach(function (box) {
      if (!ok) return;
      box.hidden = false;
      box.querySelector('[data-of-mail-v]').textContent = mail;
      box.querySelector('[data-ops-copy]').setAttribute('data-ops-copy', mail);
    });
  }
  if (key) key.addEventListener('input', readKey);
  if (key && file) file.addEventListener('change', function () {
    var f = file.files && file.files[0];
    if (!f) return;
    if (f.size > 65536) { say.textContent = T('This file is too large for a key.'); return; }
    f.text().then(function (text) { key.value = text; file.value = ''; readKey(); });
  });

  // ------------------------------------------------------------ auto-refresh when an upload or restore test is running
  var busy = root.querySelector('[data-of-activity]');
  if (busy) {
    var pollBusy = function () {
      if (!busy.isConnected) return;
      fetch('/api/offsite/status', { credentials: 'same-origin', headers: { Accept: 'application/json' } })
        .then(function (r) { return r.ok ? r.json() : { activity: 'busy' }; })
        .then(function (j) {
          if (!busy.isConnected) return;
          if (!j.activity) location.reload();
          else setTimeout(pollBusy, 3000);
        }).catch(function () { setTimeout(pollBusy, 6000); });
    };
    setTimeout(pollBusy, 3000);
  }

  // ------------------------------------------------------------ Google sign-in: the page goes on when Google answered
  var wait = root.querySelector('[data-of-wait]');
  if (wait) {
    var end = Date.now() + (+wait.getAttribute('data-of-until') - +wait.getAttribute('data-of-now')), left = wait.querySelector('[data-of-left]');
    var ask = function () {
      if (!wait.isConnected) return;
      left.textContent = T('The code is valid for ' + Math.max(1, Math.ceil((end - Date.now()) / 60000)) + ' more minutes.');
      fetch('/api/offsite/google', { credentials: 'same-origin', headers: { Accept: 'application/json' } }).then(function (r) { return r.ok ? r.json() : { waiting: true }; }).then(function (j) {
        if (!j.waiting && wait.isConnected) { wait.querySelector('[data-of-wait-t]').textContent = T('Google answered. One moment.'); location.replace((window.dashBasePath || '') + '/offsite?step=details&target=drive&way=google'); }
        else setTimeout(ask, 3000);
      }).catch(function () { setTimeout(ask, 6000); });
    };
    ask();
  }

  // ------------------------------------------------------------ passphrase suggestion, made in the browser
  var make = root.querySelector('[data-of-make]');
  if (make && window.crypto && crypto.getRandomValues) {
    make.closest('[data-of-suggest]').hidden = false;
    make.addEventListener('click', function () {
      var set = 'abcdefghjkmnpqrstuvwxyz23456789', out = [], buf = new Uint8Array(1);
      while (out.length < 25) { crypto.getRandomValues(buf); if (buf[0] < 248) out.push(set.charAt(buf[0] % 31)); }
      var pass = out.join('').replace(/(.{5})(?=.)/g, '$1-'), form = make.form || make.closest('form'), box = root.querySelector('[data-of-made]');
      form.elements.passphrase.value = pass; form.elements.passphrase2.value = pass;
      box.hidden = false; box.querySelector('code').textContent = pass; box.querySelector('[data-ops-copy]').setAttribute('data-ops-copy', pass);
    });
  }

  // ------------------------------------------------------------ plan: hours only in schedule mode, space estimate
  var hours = root.querySelector('[data-of-hours]');
  if (hours) {
    var showHours = function () { hours.hidden = !root.querySelector('.og input[name=mode][value=interval]').checked; };
    hours.closest('form').addEventListener('change', showHours); showHours();
  }
  var est = root.querySelector('[data-of-est]'), keep = root.querySelector('[data-of-keep]');
  function bytes(n) { var u = ['B', 'KiB', 'MiB', 'GiB', 'TiB'], i = 0; while (n >= 1024 && i < 4) { n /= 1024; i++; } return (i ? n.toFixed(1) : n) + ' ' + u[i]; }
  if (est && keep) keep.addEventListener('input', function () {
    var n = Math.max(0, parseInt(keep.value, 10) || 0), size = +est.getAttribute('data-of-est');
    est.firstChild.textContent = T('Your newest backup is ' + bytes(size) + '. ' + (n ? n + ' copies need about ' + bytes(size * n) + '.' : 'Without a limit the space grows with every backup.'));
  });

  // ------------------------------------------------------------ a refused step keeps what was typed (never a secret)
  var failed = /[?&]e=1/.test(location.search);
  all('form[data-of-draft]').forEach(function (form) {
    var id = 'dash.offsite.draft.' + form.getAttribute('data-of-draft');
    var open = function () { return all('input,select', form).filter(function (e) { return e.name && !/^(hidden|password|file|checkbox|radio)$/.test(e.type) && e.name !== 's3_access_key'; }); };
    try {
      var old = failed && JSON.parse(sessionStorage.getItem(id) || 'null');
      if (old) open().forEach(function (e) { if (typeof old[e.name] === 'string') e.value = old[e.name]; });
      if (!failed) sessionStorage.removeItem(id);
    } catch (e) { /* storage is off */ }
    form.addEventListener('submit', function () {
      var o = {}; open().forEach(function (e) { o[e.name] = e.value; });
      try { sessionStorage.setItem(id, JSON.stringify(o)); } catch (e) { /* storage is off */ }
    });
  });
  all('form[data-of-busy]').forEach(function (form) {
    form.addEventListener('submit', function () { var b = form.querySelector('button'); if (b && window.m3 && m3.busy) setTimeout(function () { m3.busy(b, true); }, 0); });
  });
})();
