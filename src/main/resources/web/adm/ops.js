/* Operations pages: the small behaviours the markup asks for through data-ops-* attributes. Everything here is optional:
   without it the forms still post and the lists still read. Safe to run again after a soft navigation. */
(function () {
  'use strict';
  var root = document.querySelector('.ops');
  if (!root || root.__opsReady) return;
  root.__opsReady = true;
  var reduced = !!(window.matchMedia && window.matchMedia('(prefers-reduced-motion: reduce)').matches);

  function all(sel, from) { return Array.prototype.slice.call((from || root).querySelectorAll(sel)); }
  function t(s) { return window.__dashT ? window.__dashT(s) : s; }
  function store(key, val) {
    try { if (val === undefined) return localStorage.getItem(key); localStorage.setItem(key, val); } catch (e) { /* private mode */ }
    return null;
  }

  // ------------------------------------------------------------ tabs: [data-ops-tabs=id] buttons[data-tab] + [data-ops-panel=id][data-tab]
  all('[data-ops-tabs]').forEach(function (bar) {
    var id = bar.getAttribute('data-ops-tabs');
    var btns = all('[data-tab]', bar);
    var panels = all('[data-ops-panel="' + id + '"]');
    function show(key, remember) {
      btns.forEach(function (b) { b.setAttribute('aria-selected', String(b.getAttribute('data-tab') === key)); b.tabIndex = b.getAttribute('data-tab') === key ? 0 : -1; });
      panels.forEach(function (p) {
        var on = p.getAttribute('data-tab') === key;
        p.hidden = !on;
        if (on && !reduced && p.animate) p.animate([{ opacity: 0, transform: 'translateY(8px)' }, { opacity: 1, transform: 'none' }], { duration: 260, easing: 'cubic-bezier(.38,1.21,.22,1)' });
      });
      if (remember) store('dash.ops.tab.' + id, key);
    }
    btns.forEach(function (b, i) {
      b.addEventListener('click', function () { show(b.getAttribute('data-tab'), true); });
      b.addEventListener('keydown', function (e) {
        var d = e.key === 'ArrowRight' ? 1 : e.key === 'ArrowLeft' ? -1 : 0;
        if (!d) return;
        var n = btns[(i + d + btns.length) % btns.length];
        n.focus(); show(n.getAttribute('data-tab'), true); e.preventDefault();
      });
    });
    var saved = bar.hasAttribute('data-remember') ? store('dash.ops.tab.' + id) : null;
    var first = btns.filter(function (b) { return b.getAttribute('data-tab') === saved; })[0] || btns.filter(function (b) { return b.getAttribute('aria-selected') === 'true'; })[0] || btns[0];
    if (first) show(first.getAttribute('data-tab'), false);
  });

  // ------------------------------------------------------------ live countdown: [data-ops-count=epochMillis] (+ data-fmt=words|clock, data-done=text)
  function fmtWords(s) {
    if (s < 0) s = 0;
    var d = Math.floor(s / 86400), h = Math.floor(s % 86400 / 3600), m = Math.floor(s % 3600 / 60), x = s % 60, out = [];
    if (d) out.push(d + 'd');
    if (d || h) out.push(h + 'h');
    if (!d && (h || m)) out.push(m + 'm');
    if (!d && !h) out.push((x < 10 && m ? '0' : '') + x + 's');
    return out.join(' ');
  }
  function fmtClock(s) {
    if (s < 0) s = 0;
    var h = Math.floor(s / 3600), m = Math.floor(s % 3600 / 60), x = s % 60;
    return (h ? h + ':' + (m < 10 ? '0' : '') : '') + m + ':' + (x < 10 ? '0' : '') + x;
  }
  var counters = all('[data-ops-count]');
  if (counters.length) {
    var offset = 0; // server clock minus browser clock, when the page tells us
    var sn = root.getAttribute('data-now');
    if (sn) offset = (parseInt(sn, 10) || Date.now()) - Date.now();
    var tick = function () {
      var now = Date.now() + offset;
      counters.forEach(function (el) {
        var at = parseInt(el.getAttribute('data-ops-count'), 10);
        if (!at) return;
        var s = Math.round((at - now) / 1000);
        el.textContent = s <= 0 && el.getAttribute('data-done') ? t(el.getAttribute('data-done')) : (el.getAttribute('data-fmt') === 'clock' ? fmtClock(s) : fmtWords(s));
      });
    };
    tick();
    var timer = setInterval(function () { if (!document.body.contains(root)) { clearInterval(timer); return; } tick(); }, 1000);
  }

  // ------------------------------------------------------------ fill chips: button[data-ops-fill=input-name][data-v=value][data-extra="name=value;..."]
  root.addEventListener('click', function (e) {
    var b = e.target.closest ? e.target.closest('[data-ops-fill]') : null;
    if (!b) return;
    var scope = b.closest('form') || root;
    var input = scope.querySelector('[name="' + b.getAttribute('data-ops-fill') + '"]');
    if (input) { input.value = b.getAttribute('data-v'); input.dispatchEvent(new Event('input', { bubbles: true })); input.dispatchEvent(new Event('change', { bubbles: true })); }
    (b.getAttribute('data-extra') || '').split(';').forEach(function (pair) {
      var i = pair.indexOf('=');
      if (i < 1) return;
      var other = scope.querySelector('[name="' + pair.slice(0, i) + '"]');
      if (other) { other.value = pair.slice(i + 1); other.dispatchEvent(new Event('input', { bubbles: true })); other.dispatchEvent(new Event('change', { bubbles: true })); }
    });
    all('[data-ops-fill="' + b.getAttribute('data-ops-fill') + '"]', scope).forEach(function (x) { x.setAttribute('aria-pressed', String(x === b)); });
  });

  // ------------------------------------------------------------ weekday toggles: [data-ops-days=hidden-input-name] > button[data-d]
  all('[data-ops-days]').forEach(function (wrap) {
    var form = wrap.closest('form');
    var input = form && form.querySelector('[name="' + wrap.getAttribute('data-ops-days') + '"]');
    if (!input) return;
    function sync() {
      var on = all('[data-d][aria-pressed="true"]', wrap).map(function (b) { return b.getAttribute('data-d'); });
      input.value = on.length === 7 ? '' : on.join(',');
    }
    wrap.addEventListener('click', function (e) {
      var b = e.target.closest('[data-d]');
      if (!b) return;
      b.setAttribute('aria-pressed', String(b.getAttribute('aria-pressed') !== 'true'));
      sync();
    });
    sync();
  });

  // ------------------------------------------------------------ copy: [data-ops-copy=text]
  root.addEventListener('click', function (e) {
    var b = e.target.closest ? e.target.closest('[data-ops-copy]') : null;
    if (!b || !navigator.clipboard) return;
    navigator.clipboard.writeText(b.getAttribute('data-ops-copy')).then(function () {
      var icon = b.querySelector('.material-symbols-rounded');
      var old = icon && icon.textContent;
      if (icon) { icon.textContent = 'check'; setTimeout(function () { icon.textContent = old; }, 1400); }
    });
  });

  // ------------------------------------------------------------ [data-ops-open=id]: jump to an element and open the <details> or tab inside it
  root.addEventListener('click', function (e) {
    var a = e.target.closest ? e.target.closest('[data-ops-open]') : null;
    if (!a) return;
    var target = document.getElementById(a.getAttribute('data-ops-open'));
    if (!target) return;
    e.preventDefault();
    var d = target.querySelector('details');
    if (d) d.open = true;
    target.scrollIntoView({ behavior: reduced ? 'auto' : 'smooth', block: 'center' });
    var f = target.querySelector('input,select,textarea,button');
    if (f) setTimeout(function () { try { f.focus({ preventScroll: true }); } catch (x) { /* ignore */ } }, 350);
  });

  // ------------------------------------------------------------ datetime-local mirrored into a text field: [data-ops-dt=target-name]
  all('[data-ops-dt]').forEach(function (inp) {
    var form = inp.closest('form');
    var target = form && form.querySelector('[name="' + inp.getAttribute('data-ops-dt') + '"]');
    if (!target) return;
    function sync() { target.value = inp.value ? inp.value.replace('T', ' ') : ''; }
    inp.addEventListener('input', sync); inp.addEventListener('change', sync); sync();
    var box = inp.closest('[data-ops-dt-box]');
    var fb = form.querySelector('[data-ops-dt-fallback]');
    if (box) { box.hidden = false; if (fb) fb.hidden = true; }
  });

  // ------------------------------------------------------------ Minecraft colour codes: renders text with & or § codes into a node
  var COLORS = { '0': '#000000', '1': '#0000aa', '2': '#00aa00', '3': '#00aaaa', '4': '#aa0000', '5': '#aa00aa', '6': '#ffaa00', '7': '#aaaaaa', '8': '#555555', '9': '#5555ff', a: '#55ff55', b: '#55ffff', c: '#ff5555', d: '#ff55ff', e: '#ffff55', f: '#ffffff' };
  function mc(text, target) {
    while (target.firstChild) target.removeChild(target.firstChild);
    var color = COLORS.f, bold = false, italic = false, under = false, strike = false;
    String(text || '').split('\n').forEach(function (line, li) {
      if (li) target.appendChild(document.createElement('br'));
      var parts = line.split(/[&\u00a7]/);
      parts.forEach(function (part, i) {
        if (i > 0 && part.length) {
          var c = part.charAt(0).toLowerCase();
          if (COLORS[c]) { color = COLORS[c]; bold = italic = under = strike = false; part = part.slice(1); }
          else if (c === 'l') { bold = true; part = part.slice(1); }
          else if (c === 'o') { italic = true; part = part.slice(1); }
          else if (c === 'n') { under = true; part = part.slice(1); }
          else if (c === 'm') { strike = true; part = part.slice(1); }
          else if (c === 'r') { color = COLORS.f; bold = italic = under = strike = false; part = part.slice(1); }
          else if (c === 'k') { part = part.slice(1); }
          else part = (i > 0 ? '&' : '') + part;
        }
        if (!part) return;
        var s = document.createElement('span');
        s.textContent = part;
        s.style.color = color;
        if (bold) s.style.fontWeight = '700';
        if (italic) s.style.fontStyle = 'italic';
        s.style.textDecoration = (under ? 'underline ' : '') + (strike ? 'line-through' : '') || 'none';
        target.appendChild(s);
      });
    });
  }
  window.__opsMc = mc;
  all('[data-ops-mc]').forEach(function (out) {
    var src = root.querySelector(out.getAttribute('data-ops-mc'));
    var wrap = out.getAttribute('data-ops-sub') || '{}';
    function draw() { mc(wrap.replace('{}', src ? src.value : ''), out); }
    if (src) { src.addEventListener('input', draw); }
    draw();
  });

  // ------------------------------------------------------------ selection counter: [data-ops-count-checked=selector] -> [data-ops-selected] text, [data-ops-bar] toggled
  all('[data-ops-checks]').forEach(function (form) {
    var boxes = all('input[type=checkbox][name^="pick."]', form);
    var out = all('[data-ops-selected]', form);
    var bar = form.querySelector('[data-ops-bar]');
    function sync() {
      var n = boxes.filter(function (b) { return b.checked; }).length;
      out.forEach(function (o) { o.textContent = String(n); });
      if (bar) bar.hidden = n === 0;
      boxes.forEach(function (b) { var card = b.closest('.upd-card'); if (card) card.classList.toggle('picked', b.checked); });
    }
    boxes.forEach(function (b) { b.addEventListener('change', sync); });
    var allBtn = form.querySelector('[data-ops-pick-all]');
    if (allBtn) allBtn.addEventListener('click', function () { var every = boxes.every(function (b) { return b.checked; }); boxes.forEach(function (b) { b.checked = !every; }); sync(); });
    sync();
  });
})();
