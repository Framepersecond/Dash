/* /security: passkey registration glue. The WebAuthn helper (window.DashPasskey) comes from the inline PasskeyScript of the page. */
(function () {
  'use strict';
  var X = window.__sx;
  if (!X) return;
  var d = document;

  function passkeys() {
    var add = d.getElementById('pk-add');
    if (!add || !X.once(add, 'ready')) return;
    var btn = d.getElementById('pk-btn'), msg = d.getElementById('pk-msg'), codes = d.getElementById('pk-codes'), un = d.getElementById('pk-unsupported');
    var tries = 0;
    function ready() {
      if (!window.DashPasskey) {
        if (tries++ < 40) setTimeout(ready, 50); else un.hidden = false;
        return;
      }
      if (!DashPasskey.supported || !navigator.credentials || !navigator.credentials.create) { un.hidden = false; return; }
      add.hidden = false;
    }
    function say(text, err) {
      msg.hidden = false;
      msg.setAttribute('data-tone', err ? 'err' : 'ok');
      msg.textContent = '';
      msg.appendChild(X.mi(err ? 'error' : 'check_circle'));
      msg.appendChild(X.h('div', { text: text }));
    }
    function showCodes(list) {
      codes.hidden = false;
      codes.textContent = '';
      var pre = X.h('pre', { id: 'pk-rc', text: list.join('\n') });
      codes.appendChild(X.h('b', { text: X.t('Your recovery codes (shown once, save them now)') }));
      codes.appendChild(pre);
      var row = X.h('div', { cls: 'sx-actions' });
      row.appendChild(X.h('button', { type: 'button', cls: 'sx-btn tonal sm', on: { click: function () { X.copyText(list.join('\n')); } } }, [X.mi('content_copy'), X.t('Copy')]));
      row.appendChild(X.h('a', { cls: 'sx-btn filled sm', href: X.url('/security') }, [X.mi('check'), X.t('Done')]));
      codes.appendChild(row);
    }
    btn.addEventListener('click', function () {
      var pw = d.getElementById('pk-pw');
      if (!pw.value) { pw.focus(); say(X.t('Enter your password first.'), true); return; }
      btn.disabled = true;
      DashPasskey.register(d.getElementById('pk-name').value, pw.value).then(function (r) {
        btn.disabled = false;
        if (!r || !r.ok) {
          say(r && r.reason === 'cancelled' ? X.t('Cancelled.') : (r && r.reason === 'limit' ? X.t('You reached the limit of passkeys.') :
            (r && r.reason === 'password' ? X.t('That password is not correct.') : X.t('The passkey could not be added.'))), true);
          return;
        }
        say(X.t('Passkey added:') + ' ' + r.name, false);
        if (r.recoveryCodes && r.recoveryCodes.length) showCodes(r.recoveryCodes);
        else setTimeout(function () { location.href = X.url('/security'); }, 900);
      });
    });
    ready();
  }

  X.inits.push(function () { passkeys(); });
})();
