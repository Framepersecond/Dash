/* Support page: the message box asks the right question for the chosen topic; Ctrl/Cmd+Enter sends. */
(function () {
  'use strict';
  var d = document;
  var area = d.getElementById('sup-body');
  if (!area) { return; }
  var T = function (s) { return window.PublicKit ? PublicKit.T(s) : s; };
  var asks = {
    bug: 'What did you do, and what happened instead?',
    question: 'What would you like to know?',
    store: 'Which purchase is it about? Add the date and what went wrong.',
    other: 'Tell us what is on your mind.'
  };
  function ask() {
    var picked = d.querySelector('input[name=category]:checked');
    area.setAttribute('placeholder', T(asks[picked ? picked.value : 'other'] || asks.other));
  }
  Array.prototype.slice.call(d.querySelectorAll('input[name=category]')).forEach(function (r) {
    r.addEventListener('change', function () { ask(); area.focus({ preventScroll: true }); });
  });
  area.addEventListener('keydown', function (e) {
    if (e.key === 'Enter' && (e.ctrlKey || e.metaKey) && area.form) {
      e.preventDefault();
      if (area.form.requestSubmit) { area.form.requestSubmit(); }
    }
  });
  ask();
})();
