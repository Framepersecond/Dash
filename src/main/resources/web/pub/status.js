/* Status page: about every 30 seconds the page asks for itself again and swaps the live region when something changed. The colours
   of the headline band glide to the new mood (data-role on the page root is registered in status.css). Paused while the tab is hidden,
   stopped when the page is left. Needs kit.js (badge shapes, relative times). */
(function () {
  'use strict';
  var d = document;
  var live = d.querySelector('[data-st-live]');
  var root = d.querySelector('.pk-status');
  if (!live || !root || !window.PublicKit || !window.fetch || !window.DOMParser) { return; }
  var T = PublicKit.T;
  var EVERY = 30000;
  var timer = 0;
  var busy = null;

  function mark(state, text) {
    var chip = d.querySelector('[data-st-poll]');
    if (!chip) { return; }
    chip.setAttribute('data-state', state);
    var label = chip.querySelector('[data-st-poll-text]');
    if (label) { label.textContent = T(text); }
  }

  function upgrade(scope) {
    var all = function (sel) { return Array.prototype.slice.call(scope.querySelectorAll(sel)); };
    all('[data-pk-morph]').forEach(function (b) { PublicKit.morph(b); b.classList.add('is-new'); });
    all('[data-pk-until]').forEach(PublicKit.until);
    all('[data-pk-fmt]:not([data-pk-until])').forEach(PublicKit.pattern);
    all('[data-pk-time]').forEach(PublicKit.relative);
  }

  function apply(doc) {
    var next = doc.querySelector('[data-st-live]');
    var nextRoot = doc.querySelector('.pk-status');
    if (!next || !nextRoot) { return false; }
    var time = d.querySelector('[data-st-updated]');
    var nextTime = doc.querySelector('[data-st-updated]');
    if (time && nextTime) {
      time.setAttribute('data-pk-time', nextTime.getAttribute('data-pk-time'));
      time.setAttribute('title', nextTime.getAttribute('title') || '');
      PublicKit.relative(time);
    }
    if (next.getAttribute('data-st-sig') === live.getAttribute('data-st-sig')) { return true; }
    // colours first: they glide while the new content fades in
    root.setAttribute('data-role', nextRoot.getAttribute('data-role'));
    live.setAttribute('data-st-mood', next.getAttribute('data-st-mood'));
    live.setAttribute('data-st-sig', next.getAttribute('data-st-sig'));
    live.textContent = '';
    Array.prototype.slice.call(next.childNodes).forEach(function (n) { live.appendChild(d.importNode(n, true)); });
    live.classList.add('pk-st-swapped');
    upgrade(live);
    return true;
  }

  function poll() {
    if (d.hidden || busy) { return; }
    var ctl = window.AbortController ? new AbortController() : null;
    busy = ctl || {};
    var guard = setTimeout(function () { if (ctl) { ctl.abort(); } }, 12000);
    fetch(location.pathname + location.search, { credentials: 'omit', cache: 'no-store', headers: { 'Accept': 'text/html' }, signal: ctl ? ctl.signal : undefined })
      .then(function (r) { if (!r.ok) { throw new Error('http'); } return r.text(); })
      .then(function (html) {
        var doc = new DOMParser().parseFromString(html, 'text/html');
        if (!apply(doc)) { throw new Error('shape'); }
        mark('live', 'Updates automatically');
      })
      .catch(function () {
        if (d.hidden) { return; }
        mark('error', 'Could not refresh. Trying again\u2026');
      })
      .then(function () { clearTimeout(guard); busy = null; });
  }

  function start() { if (!timer) { timer = setInterval(poll, EVERY); } }
  function stop() { if (timer) { clearInterval(timer); timer = 0; } if (busy && busy.abort) { busy.abort(); } busy = null; }

  d.addEventListener('visibilitychange', function () {
    if (d.hidden) { mark('paused', 'Paused while this tab is in the background'); stop(); }
    else { mark('live', 'Updates automatically'); start(); poll(); }
  });
  window.addEventListener('pagehide', stop);
  start();
})();
