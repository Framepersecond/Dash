/* Ban appeal: the "Need a start?" buttons put a sentence starter into the text area above them. Needs kit.js (translations). */
(function () {
  'use strict';
  var d = document;
  var T = function (s) { return window.PublicKit ? PublicKit.T(s) : s; };
  Array.prototype.slice.call(d.querySelectorAll('[data-pk-insert]')).forEach(function (button) {
    var text = T(button.getAttribute('data-pk-insert'));
    var label = button.querySelector('span:last-child');
    if (label) { label.textContent = text; }
    button.addEventListener('click', function () {
      var area = d.querySelector(button.getAttribute('data-pk-insert-into'));
      if (!area) { return; }
      var max = parseInt(area.getAttribute('maxlength'), 10) || 100000;
      var current = area.value;
      var next = current && !/\s$/.test(current) ? current + '\n' + text + ' ' : current + text + ' ';
      if (next.length > max) { return; }
      area.value = next;
      area.dispatchEvent(new Event('input', { bubbles: true }));
      area.focus();
      area.setSelectionRange(next.length, next.length);
    });
  });
})();
