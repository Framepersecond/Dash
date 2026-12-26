/* Restarts: the countdown ring and the preview of what players read in the countdown tool. */
(function () {
  'use strict';
  var root = document.querySelector('.ops[data-page="restart"]');
  if (!root || root.__rsReady) return;
  root.__rsReady = true;
  function t(s) { return window.__dashT ? window.__dashT(s) : s; }

  // ring: the arc shrinks with the time left (data-total = the longest warning mark, at least a minute)
  var ring = root.querySelector('.rs-ring[data-at]');
  if (ring && ring.querySelector('.fg')) {
    var fg = ring.querySelector('.fg'), at = parseInt(ring.getAttribute('data-at'), 10), total = parseInt(ring.getAttribute('data-total'), 10) || 60;
    var offset = (parseInt(root.getAttribute('data-now'), 10) || Date.now()) - Date.now();
    var circ = 326.7;
    var draw = function () {
      var left = Math.max(0, (at - (Date.now() + offset)) / 1000);
      fg.setAttribute('stroke-dashoffset', String(circ * (1 - Math.min(1, left / total))));
    };
    draw();
    var timer = setInterval(function () { if (!document.body.contains(root)) { clearInterval(timer); return; } draw(); }, 1000);
  }

  // the countdown tool: big number, presets and "what players read"
  var tool = root.querySelector('[data-rs-tool]');
  if (tool) {
    var input = tool.querySelector('[name=seconds]');
    var big = tool.querySelector('[data-rs-big]');
    var out = tool.querySelector('[data-rs-preview]');
    var marks = (tool.getAttribute('data-marks') || '').split(',').map(function (m) {
      var n = parseInt(m, 10);
      return /h$/.test(m) ? n * 3600 : /m$/.test(m) ? n * 60 : n;
    }).filter(function (n) { return n > 0; }).sort(function (a, b) { return b - a; });
    var msg = tool.getAttribute('data-msg') || '';
    var titleBelow = parseInt(tool.getAttribute('data-title-below'), 10) || 0;
    var words = function (s) {
      if (s >= 120 && s % 60 === 0) return (s / 60) + ' minutes';
      if (s === 60) return '1 minute';
      if (s > 120) return Math.ceil(s / 60) + ' minutes';
      return s + (s === 1 ? ' second' : ' seconds');
    };
    var label = function (s) { return s >= 3600 && s % 3600 === 0 ? (s / 3600) + ' h' : s >= 60 ? Math.floor(s / 60) + ' min' + (s % 60 ? ' ' + (s % 60) + ' s' : '') : s + ' s'; };
    var render = function () {
      var secs = parseInt(input.value, 10);
      if (isNaN(secs) || secs < 0) secs = 0;
      big.textContent = secs;
      while (out.firstChild) out.removeChild(out.firstChild);
      var head = document.createElement('div');
      head.className = 'rs-pv-h';
      head.textContent = t('Players will read');
      out.appendChild(head);
      var due = secs === 0 ? [] : marks.filter(function (m) { return m < secs; });
      var rows = [secs].concat(due.filter(function (m) { return m !== secs; }));
      if (secs === 0) {
        var none = document.createElement('div');
        none.className = 'rs-pv-none';
        none.textContent = t('The server restarts at once. Nobody is warned first.');
        out.appendChild(none);
        return;
      }
      rows.slice(0, 7).forEach(function (s, i) {
        var row = document.createElement('div');
        row.className = 'rs-pv';
        var when = document.createElement('b');
        when.textContent = i === 0 ? t('now') : '+' + label(secs - s);
        var line = document.createElement('span');
        line.className = 'rs-chat-l';
        if (window.__opsMc) window.__opsMc(msg.replace('{time}', words(s)), line); else line.textContent = msg.replace('{time}', words(s));
        if (titleBelow && s <= titleBelow) {
          var tt = document.createElement('span');
          tt.className = 'rs-title';
          tt.textContent = t('TITLE');
          line.appendChild(tt);
        }
        row.appendChild(when);
        row.appendChild(line);
        out.appendChild(row);
      });
    };
    input.addEventListener('input', render);
    input.addEventListener('change', render);
    render();
  }
})();
