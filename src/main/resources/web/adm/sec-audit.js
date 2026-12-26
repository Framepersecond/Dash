/* Audit log: expand a row to see the original record; filter by category or "needs attention". */
(function () {
  'use strict';
  var X = window.__sx;
  if (!X) return;

  function setup() {
    var list = document.getElementById('au-list');
    if (!list || !X.once(list, 'ready')) return;
    list.addEventListener('click', function (e) {
      var r = e.target.closest('.au-row');
      if (!r || e.target.closest('a')) return;
      r.setAttribute('aria-expanded', r.getAttribute('aria-expanded') === 'true' ? 'false' : 'true');
    });
    list.addEventListener('keydown', function (e) {
      var r = e.target.closest('.au-row');
      if (r && (e.key === 'Enter' || e.key === ' ')) { e.preventDefault(); r.click(); }
    });
    var f = document.getElementById('au-filters');
    if (!f) return;
    f.addEventListener('change', function () {
      var v = (f.querySelector('input:checked') || {}).value || 'all', n = 0;
      X.all('.au-row', list).forEach(function (r) {
        var on = v === 'all' || (v === 'attention' ? !!r.getAttribute('data-flag') : r.getAttribute('data-cat') === v), was = r.hidden;
        r.hidden = !on;
        if (on) {
          n++;
          if (was && r.animate && !X.reduced()) r.animate([{ opacity: 0, transform: 'translateY(6px)' }, { opacity: 1, transform: 'none' }], { duration: 220, easing: 'ease-out' });
        }
      });
      X.all('[data-au-day]', list).forEach(function (d) {
        var x = d.nextElementSibling, any = false;
        while (x && !x.hasAttribute('data-au-day')) { if (x.classList.contains('au-row') && !x.hidden) any = true; x = x.nextElementSibling; }
        d.hidden = !any;
      });
      document.getElementById('au-none').hidden = n > 0;
    });
  }
  X.inits.push(function () { setup(); });
})();
