/* /ip-allowlist: the lock-out verdict follows the form while it is edited. The server decides (POST /ip-allowlist/check);
   nothing is saved by this call. Without scripts the Preview button does the same with a full page load. */
(function () {
  'use strict';
  var X = window.__sx;
  if (!X) return;
  var d = document;

  function setup() {
    var panel = d.querySelector('[data-sx-ip-check]');
    var form = d.querySelector('form[data-sx-ip-form]');
    if (!panel || !form || !X.once(panel, 'ready')) return;
    if (form.querySelector('[name=entries]').disabled) return;
    var url = X.url(panel.getAttribute('data-sx-ip-check')), timer = 0, seq = 0;
    var head = panel.querySelector('.v-head'), detail = panel.querySelector('.v-detail');
    var icon = panel.querySelector('.sx-badge .material-symbols-rounded'), lock = form.querySelector('[data-sx-lock-only]');

    function paint(j) {
      var tone, ic, h, text;
      if (j.errors && j.errors.length) {
        tone = 'warn'; ic = 'edit_note'; h = X.t('Check the list'); text = j.errors.join(' ');
      } else if (j.enabled && j.allowed) {
        tone = 'ok'; ic = 'verified_user'; h = X.t('You stay in');
        text = X.tf('With these settings your address {0} is allowed (rule {1}).', j.ip, j.rule);
      } else if (j.enabled) {
        tone = 'err'; ic = 'block'; h = X.t('You would be locked out');
        text = X.tf('With these settings your address {0} is not on the list. Saving would lock you out.', j.ip);
      } else if (j.allowed) {
        tone = 'info'; ic = 'lock_open'; h = X.t('The list is off');
        text = X.tf('If you switched it on now, your address {0} would still be allowed (rule {1}).', j.ip, j.rule);
      } else {
        tone = 'warn'; ic = 'warning'; h = X.t('The list is off');
        text = X.tf('Your address {0} is not on the list: switching the list on would lock you out.', j.ip);
      }
      panel.setAttribute('data-tone', tone);
      head.textContent = h; detail.textContent = text;
      if (icon) icon.textContent = ic;
      if (lock) {
        var need = j.enabled && !j.allowed && !(j.errors && j.errors.length);
        lock.hidden = !need;
        if (!need) lock.querySelector('input').checked = false;
      }
    }
    function run() {
      var mine = ++seq, body = new URLSearchParams();
      ['enabled', 'entries', 'trusted'].forEach(function (n) {
        var el = form.elements[n];
        if (!el) return;
        if (el.type === 'checkbox') { if (el.checked) body.set(n, '1'); } else body.set(n, el.value);
      });
      panel.classList.add('is-busy');
      fetch(url, { method: 'POST', credentials: 'same-origin', headers: { 'Content-Type': 'application/x-www-form-urlencoded', 'X-Requested-With': 'dash-sec' }, body: body.toString() })
        .then(function (r) { return r.ok ? r.json() : null; })
        .then(function (j) { if (j && mine === seq) paint(j); })
        .catch(function () { /* keep the last verdict; the Preview button still works */ })
        .then(function () { if (mine === seq) panel.classList.remove('is-busy'); });
    }
    function later() { clearTimeout(timer); timer = setTimeout(run, 350); }
    form.addEventListener('input', later);
    form.addEventListener('change', later);
  }
  X.inits.push(function () { setup(); });
})();
