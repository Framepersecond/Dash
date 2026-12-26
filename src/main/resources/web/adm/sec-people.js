/* Users page: the owner 2FA code refreshes itself every 30 seconds without a reload. */
(function () {
  'use strict';
  var X = window.__sx;
  if (!X) return;
  var d = document;

  function owner2fa() {
    var s = d.getElementById('tfa-secs'), code = d.getElementById('tfa-code'), bar = d.getElementById('tfa-bar');
    if (!s || !code || !X.once(s, 'ready')) return;
    var n = +s.textContent || 30;
    function paint() { s.textContent = n; if (bar) bar.style.width = Math.max(0, Math.min(100, n * 100 / 30)) + '%'; }
    function typing() {
      return X.all('input:not([type=hidden]):not([type=checkbox]):not([type=radio]):not([readonly]),textarea').some(function (i) { return i.value; });
    }
    function refresh() {
      fetch(location.pathname + location.search, { credentials: 'same-origin', cache: 'no-store' })
        .then(function (r) { return r.ok && !r.redirected ? r.text() : null; })
        .then(function (h) {
          if (!h) return;
          var doc = new DOMParser().parseFromString(h, 'text/html'), c = doc.getElementById('tfa-code'), t = doc.getElementById('tfa-secs');
          if (c && code.textContent !== c.textContent) {
            code.textContent = c.textContent;
            if (code.animate && !X.reduced()) code.animate([{ opacity: 0 }, { opacity: 1 }], { duration: 200 });
          }
          if (t) { n = Math.max(1, +t.textContent || 30); paint(); }
        }).catch(function () { /* try again at the next tick */ });
    }
    m3.every(function () {
      n--;
      if (n <= 0) {
        n = 30;
        if (!typing()) refresh();
      }
      paint();
    }, 1000);
  }

  X.inits.push(function () { owner2fa(); });
})();
