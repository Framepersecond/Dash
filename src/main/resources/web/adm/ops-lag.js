/* Lag detective: while a diagnosis runs the page reloads itself when it is done. */
(function () {
  'use strict';
  var root = document.querySelector('.ops[data-page="lag"]');
  if (!root || root.__lgReady || !root.querySelector('[data-lag-running]')) return;
  root.__lgReady = true;
  var t = setInterval(function () {
    if (!document.querySelector('[data-lag-running]')) { clearInterval(t); return; }
    fetch(location.href, { credentials: 'same-origin', cache: 'no-store' }).then(function (r) { return r.text(); }).then(function (x) {
      if (x.indexOf('data-lag-running') < 0) { clearInterval(t); location.reload(); }
    }).catch(function () {});
  }, 3000);
})();
