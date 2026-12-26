/* Public address tab of the plugin settings: tests the address in the field (or the one in use) from the server and shows what came back. */
(function (K) {
  'use strict';
  K.pages.address = function (root) {
    var btn = K.$('[data-cm-addr-test]', root);
    var out = K.$('[data-cm-addr-result]', root);
    var input = K.$('input[name="address"]', root);
    if (!btn || !out) return;
    btn.addEventListener('click', function () {
      var typed = input ? input.value.trim() : '';
      var shown = K.$('[data-cm-addr]', root);
      var url = typed || (shown ? shown.textContent.trim() : '');
      out.className = 'cm-addr-result';
      out.textContent = K.t('Testing...');
      btn.disabled = true;
      K.post(btn.getAttribute('data-url'), new URLSearchParams({ address: url })).then(function (r) { return r.json(); }).then(function (res) {
        out.textContent = K.tf.apply(null, [res.message || ''].concat(res.args || []));
        out.className = 'cm-addr-result ' + (res.ok ? 'is-ok' : 'is-bad');
      }).catch(function () {
        out.textContent = K.t('Request failed. Please try again.');
        out.className = 'cm-addr-result is-bad';
      }).then(function () { btn.disabled = false; });
    });
  };
})(window.__cmKit);
