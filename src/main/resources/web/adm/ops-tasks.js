/* Scheduled tasks: the payload hint follows the task type. */
(function () {
  'use strict';
  var root = document.querySelector('.ops[data-page="tasks"]');
  if (!root || root.__tkReady) return;
  root.__tkReady = true;
  var type = root.querySelector('select[name=task_type]');
  var pay = root.querySelector('input[name=payload]');
  var hint = root.querySelector('[data-tk-hint]');
  if (!type || !pay) return;
  function t(s) { return window.__dashT ? window.__dashT(s) : s; }
  function sync() {
    var b = type.value === 'broadcast';
    pay.placeholder = b ? t('Server restarts in 10 minutes') : t('save-all');
    if (hint) hint.textContent = b ? t('Sent to everybody in the chat. & colour codes work.') : t('Runs as the console. Write it without the leading slash.');
  }
  type.addEventListener('change', sync);
  sync();
})();
