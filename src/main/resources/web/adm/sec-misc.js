/* Small page behaviours: guardrail reason chips and counter, AI access endpoint tabs. */
(function () {
  'use strict';
  var X = window.__sx;
  if (!X) return;
  var d = document;

  function reasons() {
    var ta = d.querySelector('textarea[data-sx-count-to]');
    if (!ta || !X.once(ta, 'ready')) return;
    var out = d.querySelector(ta.getAttribute('data-sx-count-to'));
    function count() { if (out) out.textContent = ta.value.length + ' / 500'; }
    ta.addEventListener('input', count);
    count();
    X.all('[data-sx-reason]').forEach(function (b) {
      b.addEventListener('click', function () {
        var text = X.t(b.getAttribute('data-sx-reason'));
        ta.value = ta.value && ta.value.trim() ? ta.value.replace(/\s+$/, '') + '. ' + text : text;
        ta.focus();
        count();
      });
    });
  }

  function tabs() {
    X.all('[data-sx-tabs]').forEach(function (root) {
      if (!X.once(root, 'ready')) return;
      var btns = X.all('[data-sx-tab]', root), panes = X.all('[data-sx-pane]', root);
      function pick(name) {
        btns.forEach(function (b) { var on = b.getAttribute('data-sx-tab') === name; b.setAttribute('aria-selected', on ? 'true' : 'false'); b.tabIndex = on ? 0 : -1; });
        panes.forEach(function (p) { p.hidden = p.getAttribute('data-sx-pane') !== name; });
      }
      btns.forEach(function (b) { b.addEventListener('click', function () { pick(b.getAttribute('data-sx-tab')); }); });
      if (btns.length) pick(btns[0].getAttribute('data-sx-tab'));
    });
  }

  X.inits.push(function () { reasons(); tabs(); });
})();
