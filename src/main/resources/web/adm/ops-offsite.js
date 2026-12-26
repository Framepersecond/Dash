/* Offsite backups: only the settings group of the chosen target is shown. */
(function () {
  'use strict';
  var root = document.querySelector('.ops[data-page="offsite"]');
  if (!root || root.__ofReady) return;
  root.__ofReady = true;
  var sel = root.querySelector('select[name=target]');
  if (!sel) return;
  function sync() {
    Array.prototype.forEach.call(root.querySelectorAll('[data-of-group]'), function (g) {
      g.hidden = sel.value !== '' && g.getAttribute('data-of-group') !== sel.value;
    });
  }
  sel.addEventListener('change', sync);
  sync();
})();
