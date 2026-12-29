/* Modules: search, file upload, table settings and the live log. */
(function () {
  'use strict';
  var root = document.querySelector('.mod');
  if (!root || root.__ready) return;
  root.__ready = true;
  function all(sel, from) { return Array.prototype.slice.call((from || root).querySelectorAll(sel)); }
  function toast(text) { if (window.m3 && m3.toast) m3.toast(text); }

  // ---- search and categories
  var search = root.querySelector('[data-mod-search]'), cat = '';
  function filter() {
    var words = (search.value || '').toLowerCase().trim().split(/\s+/), shown = 0;
    all('[data-mod-item]').forEach(function (c) {
      // the shown text counts too, so a search in the panel's own language works
      var text = c.getAttribute('data-find') + ' ' + c.textContent.toLowerCase();
      var ok = (!cat || c.getAttribute('data-cat') === cat) && words.every(function (w) { return text.indexOf(w) >= 0; });
      c.hidden = !ok; if (ok) shown++;
    });
    var none = root.querySelector('[data-mod-none]'); if (none) none.hidden = shown > 0;
  }
  if (search) {
    search.addEventListener('input', filter);
    all('[data-mod-cat]').forEach(function (b) {
      b.addEventListener('click', function () {
        cat = b.getAttribute('data-mod-cat');
        all('[data-mod-cat]').forEach(function (o) { o.setAttribute('aria-pressed', String(o === b)); });
        filter();
      });
    });
  }

  // ---- module file: read here and sent as text
  all('[data-mod-upload]').forEach(function (form) {
    var input = form.querySelector('[data-mod-file]'), drop = form.querySelector('.mod-drop');
    function take(file) {
      if (!file) return;
      if (file.size > +input.getAttribute('data-max')) { toast('The file is not a Dash module.'); return; }
      file.text().then(function (text) {
        form.querySelector('[name=file]').value = text;
        input.remove(); // the panel sends forms with a file field in the old way
        form.requestSubmit();
      });
    }
    input.addEventListener('change', function () { take(input.files[0]); });
    ['dragover', 'dragleave', 'drop'].forEach(function (n) {
      drop.addEventListener(n, function (e) { e.preventDefault(); drop.classList.toggle('over', n === 'dragover'); if (n === 'drop') take(e.dataTransfer.files[0]); });
    });
  });

  // ---- testers
  all('[data-mod-open]').forEach(function (b) {
    b.addEventListener('click', function () {
      var el = document.getElementById(b.getAttribute('data-mod-open'));
      el.hidden = false; el.scrollIntoView({ block: 'center', behavior: 'smooth' }); var i = el.querySelector('input:not([type=hidden])'); if (i) i.focus({ preventScroll: true });
    });
  });
  all('[data-mod-add]').forEach(function (b) {
    b.addEventListener('click', function () {
      var i = root.querySelector('[data-mod-testers]'), names = i.value.split(/[\s,;]+/).filter(Boolean), n = b.getAttribute('data-mod-add');
      if (names.indexOf(n) < 0) names.push(n);
      i.value = names.join(' ');
    });
  });

  // ---- settings
  all('[data-mod-form]').forEach(function (form) {
    var bar = form.querySelector('.mod-save');
    function dirty() { if (bar) bar.classList.add('dirty'); }
    function collect(table) {
      var rows = all('[data-mod-rows]>.mod-rowbox', table).map(function (box) {
        var row = {};
        all('[data-col]', box).forEach(function (f) {
          var t = f.getAttribute('data-type');
          row[f.getAttribute('data-col')] = t === 'toggle' ? f.checked : t === 'number' ? +f.value : f.tagName === 'TEXTAREA' ? f.value.split('\n') : f.value;
        });
        return row;
      });
      table.querySelector('input[type=hidden]').value = JSON.stringify(rows);
    }
    form.addEventListener('input', function (e) {
      var table = e.target.closest('[data-mod-table]'); if (table) collect(table);
      dirty();
    });
    form.addEventListener('click', function (e) {
      var add = e.target.closest('[data-mod-addrow]'), del = e.target.closest('[data-mod-delrow]'), table = e.target.closest('[data-mod-table]');
      if (add) {
        var box = table.querySelector('[data-mod-rows]');
        box.appendChild(table.querySelector('template').content.cloneNode(true));
        if (root.__enhance) root.__enhance(box.lastElementChild);
        var first = box.lastElementChild.querySelector('input,textarea,select'); if (first) first.focus();
      } else if (del) {
        del.closest('.mod-rowbox').remove();
      } else { return; }
      collect(table); dirty();
    });
  });

  // ---- log
  function clock(el) { el.textContent = new Date(+el.getAttribute('data-at')).toLocaleTimeString([], { hour: '2-digit', minute: '2-digit', second: '2-digit' }); }
  all('.mod-log time').forEach(clock);
  var log = root.querySelector('[data-mod-log][data-live=true]');
  if (log) {
    var last = '';
    var timer = setInterval(function () {
      if (!document.contains(log)) { clearInterval(timer); return; }
      if (document.hidden) return;
      fetch('/api/modules/log?id=' + encodeURIComponent(log.getAttribute('data-mod-log')), { credentials: 'same-origin' }).then(function (r) { return r.ok ? r.text() : ''; }).then(function (text) {
        if (!text || text === last) return;
        last = text;
        log.textContent = '';
        JSON.parse(text).lines.forEach(function (l) {
          var row = document.createElement('div'), t = document.createElement('time'), s = document.createElement('span');
          if (l.level === 'error') row.className = 'err';
          t.setAttribute('data-at', l.time); clock(t); s.textContent = l.text; row.append(t, s); log.appendChild(row);
        });
        var none = root.querySelector('[data-mod-nolog]'); if (none) none.hidden = log.childElementCount > 0;
      }).catch(function () { /* the next try follows */ });
    }, 3000);
  }
})();
