/* Maintenance mode: the chat preview of the warnings follows the warning text and the marks in the settings. */
(function () {
  'use strict';
  var root = document.querySelector('.ops[data-page="maintenance"]');
  if (!root || root.__mmReady) return;
  root.__mmReady = true;
  var out = root.querySelector('[data-mm-chat]');
  var text = root.querySelector('[name=announce]');
  var marksIn = root.querySelector('[name=marks]');
  var kick = root.querySelector('[name=kick]');
  function t(s) { return window.__dashT ? window.__dashT(s) : s; }
  function words(s) {
    if (s >= 120 && s % 60 === 0) return (s / 60) + ' minutes';
    if (s === 60) return '1 minute';
    if (s > 120) return Math.ceil(s / 60) + ' minutes';
    return s + (s === 1 ? ' second' : ' seconds');
  }
  function parse(v) {
    return String(v || '').split(/[,;\s]+/).map(function (m) {
      var x = /^(\d{1,6})([smh]?)$/i.exec(m.trim());
      return x ? parseInt(x[1], 10) * (x[2].toLowerCase() === 'm' ? 60 : x[2].toLowerCase() === 'h' ? 3600 : 1) : 0;
    }).filter(function (n) { return n > 0; }).sort(function (a, b) { return b - a; });
  }
  function draw() {
    if (!out) return;
    while (out.firstChild) out.removeChild(out.firstChild);
    var marks = parse(marksIn ? marksIn.value : out.getAttribute('data-marks'));
    var msg = text ? text.value : '';
    if (kick && !kick.checked) {
      var off = document.createElement('div');
      off.className = 'ops-note';
      off.style.color = '#aaa';
      off.textContent = t('Disconnecting is off, so no warnings are sent.');
      out.appendChild(off);
      return;
    }
    marks.forEach(function (s) {
      var line = document.createElement('div');
      line.className = 'mm-line';
      var when = document.createElement('b');
      when.textContent = '-' + (s >= 60 && s % 60 === 0 ? (s / 60) + ' min' : s + ' s');
      var span = document.createElement('span');
      if (window.__opsMc) window.__opsMc(msg.replace('{time}', words(s)), span); else span.textContent = msg.replace('{time}', words(s));
      line.appendChild(when);
      line.appendChild(span);
      out.appendChild(line);
    });
  }
  [text, marksIn, kick].forEach(function (el) { if (el) { el.addEventListener('input', draw); el.addEventListener('change', draw); } });
  draw();
})();
