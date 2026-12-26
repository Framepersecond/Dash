/* Notifications: the switches of the in-game routing toggle their hidden check boxes. */
(function () {
  'use strict';
  var root = document.querySelector('.ops[data-page="notify"]');
  if (!root || root.__ntReady) return;
  root.__ntReady = true;
  var f = document.getElementById('notify-ingame-form');
  if (!f) return;
  f.addEventListener('click', function (e) {
    var sw = e.target.closest('[data-check-switch]');
    if (!sw) return;
    var box = sw.previousElementSibling;
    box.checked = !box.checked;
    sw.classList.toggle('is-on', box.checked);
    sw.setAttribute('aria-checked', String(box.checked));
  });
})();
