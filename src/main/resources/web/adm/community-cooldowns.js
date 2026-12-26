/* Cooldowns tab: every limit says in plain words what it means, with presets for the wait. The inputs keep their names
   (<id>.max and <id>.window, minutes), so the form posts exactly what it always did. */
(function (K) {
  'use strict';
  function dur(m) {
    m = +m || 0;
    if (m <= 0) return K.t('no wait');
    if (m < 60) return K.tf('{0} min', m);
    if (m < 1440) { var h = Math.round(m / 6) / 10; return K.tf(h === 1 ? '{0} hour' : '{0} hours', h); }
    var d = Math.round(m / 144) / 10;
    return K.tf(d === 1 ? '{0} day' : '{0} days', d);
  }
  K.pages.cooldowns = function (root) {
    K.$$('[data-cm-limit]', root).forEach(function (row) {
      var max = K.$('input[name$=".max"]', row), win = K.$('input[name$=".window"]', row), human = K.$('[data-cm-human]', row), off = K.$('[data-cm-off]', row);
      function run() {
        var w = +win.value || 0;
        human.textContent = max ? K.tf('At most {0} per {1}', max.value || 0, dur(w)) : (w <= 0 ? K.t('No wait between two uses') : K.tf('One use, then {0} of waiting', dur(w)));
        K.$$('[data-cm-window]', row).forEach(function (c) { c.setAttribute('aria-pressed', +c.getAttribute('data-cm-window') === w ? 'true' : 'false'); });
        if (off) off.hidden = w > 0;
      }
      K.$$('[data-cm-window]', row).forEach(function (c) {
        c.addEventListener('click', function () { win.value = c.getAttribute('data-cm-window'); win.dispatchEvent(new Event('input', { bubbles: true })); });
      });
      row.addEventListener('input', run);
      run();
    });
  };
})(window.__cmKit);
