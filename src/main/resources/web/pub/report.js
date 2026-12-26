/* Report page: live head preview for the typed names. Needs kit.js (PublicKit.head).
   Inputs with data-head-for="<head element id>" load the player's face from <form data-head-base> + the typed name;
   data-status-for names the element that says what was found. Names that cannot be Minecraft names are not looked up. */
(function () {
  'use strict';
  var d = document;
  var form = d.querySelector('form[data-head-base]');
  if (!form) { return; }
  var base = form.getAttribute('data-head-base') + '&name=';
  var T = function (s) { return window.PublicKit ? PublicKit.T(s) : s; };
  var NAME = /^[A-Za-z0-9_]{3,16}$/;

  Array.prototype.slice.call(d.querySelectorAll('input[data-head-for], .pk-id-input')).forEach(function (input) {
    var head = d.getElementById(input.getAttribute('data-head-for')) || (input.closest('.pk-id') && input.closest('.pk-id').querySelector('.pk-head'));
    var status = d.getElementById(input.getAttribute('data-status-for') || '');
    var timer = 0;
    function say(text) { if (status) { status.textContent = text; } }
    function look() {
      var name = input.value.trim();
      if (!head || !window.PublicKit) { return; }
      if (!NAME.test(name)) {
        PublicKit.resetHead(head);
        say(name ? T('Names have 3 to 16 letters, digits or underscores.') : T(status ? status.getAttribute('data-idle') || '' : ''));
        return;
      }
      say(T('Looking for the skin…'));
      PublicKit.head(head, base + encodeURIComponent(name), function (ok) {
        say(ok ? T('Found the skin of {0}.').replace('{0}', name) : T('No skin found for {0}. You can still report this name.').replace('{0}', name));
      });
    }
    input.addEventListener('input', function () { clearTimeout(timer); timer = setTimeout(look, 450); });
    if (input.value.trim() && input.classList.contains('pk-id-input') === false) { look(); }
  });
})();
