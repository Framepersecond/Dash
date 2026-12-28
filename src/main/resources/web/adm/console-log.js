/* Server console tab: three quick choices above the switches; the switches stay the only thing that is sent. */
(function (K) {
  'use strict';
  K.pages.consolelog = function (root) {
    var rows = K.$$('[data-cl]', root), quick = K.$$('[data-cl-set]', root);
    function want(row, set) { return set === 'all' || set === 'important' && row.getAttribute('data-cl') === '1'; }
    function sync() {
      quick.forEach(function (b) {
        var set = b.getAttribute('data-cl-set');
        b.setAttribute('aria-pressed', rows.every(function (r) { return K.$('input', r).checked === want(r, set); }) ? 'true' : 'false');
      });
    }
    quick.forEach(function (b) {
      b.addEventListener('click', function () {
        rows.forEach(function (r) { var i = K.$('input', r), on = want(r, b.getAttribute('data-cl-set')); if (i.checked !== on) { i.checked = on; i.dispatchEvent(new Event('change', { bubbles: true })); } });
        sync();
      });
    });
    root.addEventListener('change', sync); sync();
  };
})(window.__cmKit);
