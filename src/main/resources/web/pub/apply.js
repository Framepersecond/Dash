/* Whitelist application ("the gate"): one form, shown as a three step wizard when script runs (You, Rules, Send).
   Without this file the form is one long page that posts the same fields. Needs kit.js (stepper, folds, name check). */
(function () {
  'use strict';
  var d = document;
  var form = d.querySelector('form[data-pk-gate]');
  if (!form || !window.PublicKit) { return; }
  var T = PublicKit.T;
  var stepperEl = form.querySelector('[data-pk-stepper]');
  var panes = Array.prototype.slice.call(form.querySelectorAll('[data-pk-pane]'));
  var last = panes.length - 1;
  var rulesMode = form.getAttribute('data-pk-rules');          // "required", "optional" or null (no rules)
  var rulesPane = rulesMode ? panes[1] : null;
  var accept = form.querySelector('[data-pk-accept]');
  var progress = form.querySelector('[data-pk-rules-progress]');
  var folds = Array.prototype.slice.call(form.querySelectorAll('[data-pk-fold]'));
  var nameBox = form.querySelector('[data-pk-namecheck]');

  function el(tag, cls, text) {
    var n = d.createElement(tag);
    if (cls) { n.className = cls; }
    if (text != null) { n.textContent = text; }
    return n;
  }

  // ------------------------------------------------------------ rules: read progress and the accept switch
  function readCount() { return folds.filter(function (f) { return f.classList.contains('is-read'); }).length; }
  function updateRules() {
    if (!progress) { return; }
    var read = readCount(), total = folds.length;
    var all = read >= total;
    progress.style.setProperty('--v', String(total ? Math.round(read * 100 / total) : 100));
    progress.setAttribute('aria-valuenow', String(total ? Math.round(read * 100 / total) : 100));
    progress.setAttribute('data-done', all ? '1' : '0');
    var cap = progress.querySelector('.pk-progress-cap');
    if (cap) { cap.textContent = all ? T('All read') : T('{0} of {1} read').replace('{0}', read).replace('{1}', total); }
    if (accept && rulesMode === 'required') {
      var locked = !all && !accept.checked;
      accept.disabled = locked;
      var row = accept.closest('.pk-switch-row');
      var hint = row && row.querySelector('small');
      if (hint) {
        if (!hint.hasAttribute('data-keep')) { hint.setAttribute('data-keep', hint.textContent); }
        hint.textContent = locked ? T('Open every card to unlock this switch.') : T(hint.getAttribute('data-keep'));
      }
      if (all) { message(rulesPane, ''); }
    }
  }
  d.addEventListener('pk:read', updateRules);
  if (accept) { accept.addEventListener('change', function () { message(rulesPane, ''); updateRules(); }); }
  var expandAll = rulesPane && rulesPane.querySelector('.pk-rules');
  if (expandAll) {
    // one click opens every card: reading them is still up to the visitor, but nobody has to hunt for the last one
    var bar = el('button', 'pk-btn is-text pk-js-only pk-rules-open');
    bar.type = 'button';
    var glyph = el('span', 'material-symbols-rounded', 'unfold_more');
    glyph.setAttribute('aria-hidden', 'true');
    bar.appendChild(glyph);
    bar.appendChild(el('span', '', T('Open all cards')));
    bar.addEventListener('click', function () { folds.forEach(function (f) { f.open = true; }); });
    expandAll.parentNode.insertBefore(bar, expandAll);
  }
  updateRules();

  // ------------------------------------------------------------ validation before a step is left
  function message(pane, text) {
    if (!pane) { return; }
    var box = pane.querySelector('.pk-gate-msg');
    if (!text) { if (box) { box.hidden = true; } return; }
    if (!box) {
      box = el('div', 'pk-notice');
      box.className = 'pk-notice pk-gate-msg';
      box.setAttribute('data-tone', 'error');
      box.setAttribute('role', 'alert');
      var icon = el('span', 'material-symbols-rounded', 'error');
      icon.setAttribute('aria-hidden', 'true');
      box.appendChild(icon);
      box.appendChild(el('span', ''));
      var nav = pane.querySelector('.pk-gate-nav');
      pane.insertBefore(box, nav || null);
    }
    box.lastChild.textContent = text;
    box.hidden = false;
  }
  function valid(pane) {
    var bad = null;
    Array.prototype.slice.call(pane.querySelectorAll('input:not([type=hidden]):not([type=checkbox]), textarea')).forEach(function (f) {
      if (!bad && !f.checkValidity()) { bad = f; }
    });
    if (bad) { bad.reportValidity(); return false; }
    return true;
  }
  stepperEl.addEventListener('pk:before-step', function (e) {
    var from = e.detail.from, to = e.detail.to;
    if (to > from) {
      if (from === 0 && !valid(panes[0])) { e.preventDefault(); return; }
      if (rulesPane && from === 1 && rulesMode === 'required' && accept && !accept.checked) {
        e.preventDefault();
        message(rulesPane, T(accept.disabled ? 'Open every card to unlock this switch.' : 'Please read and accept the rules first.'));
        return;
      }
      if (to === last) { summary(); }
    }
  });

  // Enter inside a one-line field goes to the next step instead of sending the half-filled form
  form.addEventListener('keydown', function (e) {
    if (e.key !== 'Enter' || e.target.tagName !== 'INPUT' || e.target.type === 'checkbox') { return; }
    var current = parseInt(stepperEl.getAttribute('data-pk-stepper'), 10) || 0;
    if (current < last) {
      e.preventDefault();
      var next = panes[current].querySelector('[data-pk-next]');
      if (next) { next.click(); }
    }
  });

  // ------------------------------------------------------------ summary on the last step
  function row(label, value, cls) {
    var r = el('div', 'pk-sum-row' + (cls ? ' ' + cls : ''));
    r.appendChild(el('small', '', label));
    r.appendChild(el('div', '', value));
    return r;
  }
  function summary() {
    var box = form.querySelector('[data-pk-summary]');
    if (!box) { return; }
    box.textContent = '';
    var nameInput = form.querySelector('input[name=name]');
    var id = el('div', 'pk-sum-id');
    var head = el('div', 'pk-head');
    head.style.setProperty('--s', '72px');
    head.appendChild(el('span', 'material-symbols-rounded', 'person'));
    var face = nameBox && nameBox.querySelector('.pk-head.is-ok img');
    if (face && /^data:image\/png;base64,[A-Za-z0-9+\/=]+$/.test(face.src)) {
      var img = d.createElement('img');
      img.alt = '';
      img.src = face.src;
      head.appendChild(img);
      head.classList.add('is-ok');
    }
    id.appendChild(head);
    var text = el('div', 'pk-sum-id-text');
    text.appendChild(el('small', '', T('Minecraft name')));
    text.appendChild(el('b', '', nameInput ? nameInput.value.trim() : ''));
    id.appendChild(text);
    box.appendChild(id);
    var discord = form.querySelector('input[name=discord]');
    if (discord && discord.value.trim()) { box.appendChild(row(T('Discord'), discord.value.trim())); }
    Array.prototype.slice.call(form.querySelectorAll('textarea[data-sum]')).forEach(function (a) {
      box.appendChild(row(a.getAttribute('data-sum'), a.value.trim() || '\u2014', 'is-answer'));
    });
    if (accept) {
      var chip = el('div', 'pk-sum-accept' + (accept.checked ? ' is-on' : ''));
      var icon = el('span', 'material-symbols-rounded', accept.checked ? 'verified' : 'gavel');
      icon.setAttribute('aria-hidden', 'true');
      chip.appendChild(icon);
      chip.appendChild(el('span', '', T(accept.checked ? 'Rules accepted' : 'Rules not accepted yet')));
      box.appendChild(chip);
    }
  }
})();
