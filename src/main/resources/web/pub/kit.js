/* Dash public page kit - behaviour of the building blocks in dash.web.PublicKit.
   Everything is progressive: the pages work without this file (native radios, native <details>, a plain form post).
   Blocks are found by data attributes, so a page needs no script of its own for them:
     [data-pk-morph="0,3,1"]       badge whose shape morphs between the design shapes (static <use> shape without script)
     [data-pk-expires="<epoch ms>"] text that counts down ("{0} min left", data-pk-fmt / data-pk-expired)
     [data-pk-copy="<text>"]       button that copies the text (shows "Copied" for a moment)
     [data-pk-copy-from="<selector>"]  same, copies the value of that field
     [data-pk-abs]                 input or link whose "/path" value becomes a full address (the page's own origin)
     [data-pk-count="<max>"]       textarea or input with a live "n / max" counter in the element given by data-pk-count-for
     [data-pk-autosize]            textarea that grows with its text
     form[data-pk-form]            plain form with a busy submit button, double submit guard and first-error focus
     [data-pk-stepper]             stepper + panes ([data-pk-pane]), buttons [data-pk-next] / [data-pk-prev]; the active pane carries
                                   .is-active, a cancelable "pk:before-step" event (detail {from, to}) is sent on the stepper first
     [data-pk-fold]                expandable card; gets .is-read when opened once and sends "pk:read" (detail {read, total})
     [data-pk-namecheck]           Minecraft name field with a live face (JSON endpoint in data-pk-head-endpoint); sends "pk:namecheck"
     [data-pk-countup]             text whose first number counts up when it appears
     [data-pk-time="<epoch ms>"]   relative time ("5 min ago"), the full date stays in the title
     [data-pk-until="<epoch ms>"]  time left as "12 days and 4 hours", kept up to date (with data-pk-fmt="... {0} ...": inside that sentence)
     [data-pk-fmt][data-pk-n]      translatable pattern with a number ("after {0} days")
   Pages use PublicKit.head(el, url) to load a player's face into a .pk-head element. */
(function () {
  'use strict';
  var d = document;
  var reduce = !!(window.matchMedia && window.matchMedia('(prefers-reduced-motion: reduce)').matches);
  var T = function (s) { return window.__dashT ? window.__dashT(s) : s; };
  function all(sel, root) { return Array.prototype.slice.call((root || d).querySelectorAll(sel)); }

  // ---------------------------------------------------------------- morphing badge
  // The same outlines as M3.polar(): r = R * (1 + depth * cos(n * a)), 200 segments, on a 100 x 100 box.
  var SHAPES = [[9, .075], [4, .17], [12, .045], [6, .1], [8, .06]];
  function outline(i) {
    var s = SHAPES[((i % SHAPES.length) + SHAPES.length) % SHAPES.length], n = s[0], depth = s[1];
    var c = 50, radius = c / (1 + depth), out = '';
    for (var k = 0; k <= 200; k++) {
      var a = k / 200 * Math.PI * 2, r = radius * (1 + depth * Math.cos(n * a));
      out += (k ? 'L' : 'M') + (c + r * Math.cos(a)).toFixed(2) + ' ' + (c + r * Math.sin(a)).toFixed(2);
    }
    return out + 'Z';
  }
  function morph(el) {
    var ids = (el.getAttribute('data-pk-morph') || '').split(',').map(function (v) { return parseInt(v, 10); }).filter(function (v) { return !isNaN(v); });
    var svg = el.querySelector('svg');
    if (!svg || ids.length < 2) { return; }
    var ns = 'http://www.w3.org/2000/svg';
    var path = d.createElementNS(ns, 'path');
    var frames = ids.map(outline);
    path.setAttribute('d', frames[0]);
    var use = svg.querySelector('use');
    if (use) { svg.replaceChild(path, use); } else { svg.appendChild(path); }
    if (reduce) { return; }
    frames.push(frames[0]);
    var anim = d.createElementNS(ns, 'animate');
    anim.setAttribute('attributeName', 'd');
    anim.setAttribute('values', frames.join(';'));
    anim.setAttribute('dur', (ids.length * 3.2) + 's');
    anim.setAttribute('repeatCount', 'indefinite');
    anim.setAttribute('calcMode', 'spline');
    var steps = frames.length - 1, times = [], splines = [];
    for (var i = 0; i <= steps; i++) { times.push((i / steps).toFixed(4)); if (i < steps) { splines.push('.38 1.21 .22 1'); } }
    anim.setAttribute('keyTimes', times.join(';'));
    anim.setAttribute('keySplines', splines.join(';'));
    path.appendChild(anim);
  }

  // ---------------------------------------------------------------- countdown
  function countdown(el) {
    var end = parseInt(el.getAttribute('data-pk-expires'), 10);
    if (!end) { return; }
    var fmt = el.getAttribute('data-pk-fmt') || '{0} min left';
    var gone = el.getAttribute('data-pk-expired') || 'Link expired';
    var label = el.querySelector('[data-pk-label]') || el;
    function tick() {
      var left = end - Date.now();
      if (left <= 0) {
        label.textContent = T(gone);
        el.setAttribute('data-expired', '1');
        d.dispatchEvent(new CustomEvent('pk:expired', { detail: el }));
        return;
      }
      var mins = Math.ceil(left / 60000), text;
      if (mins > 120) { text = T('{0} h left').replace('{0}', Math.round(mins / 60)); }
      else { text = T(fmt).replace('{0}', mins); }
      if (label.textContent !== text) { label.textContent = text; }
      setTimeout(tick, left > 90000 ? 15000 : 1000);
    }
    tick();
  }

  // ---------------------------------------------------------------- copy
  function copyText(text) {
    if (navigator.clipboard && window.isSecureContext) { return navigator.clipboard.writeText(text); }
    return new Promise(function (resolve, reject) {
      var ta = d.createElement('textarea');
      ta.value = text; ta.setAttribute('readonly', ''); ta.style.cssText = 'position:fixed;left:-9999px;top:0';
      d.body.appendChild(ta); ta.select();
      try { d.execCommand('copy') ? resolve() : reject(); } catch (e) { reject(e); }
      d.body.removeChild(ta);
    });
  }
  function bindCopy(btn) {
    btn.addEventListener('click', function () {
      var text = btn.getAttribute('data-pk-copy');
      var src = btn.getAttribute('data-pk-copy-from');
      if (src) { var from = d.querySelector(src); text = from ? (from.value || from.textContent) : text; }
      if (!text) { return; }
      var icon = btn.querySelector('.material-symbols-rounded'), old = icon ? icon.textContent : '';
      copyText(text).then(function () {
        if (icon) { icon.textContent = 'check'; }
        btn.setAttribute('data-copied', '1');
        setTimeout(function () { if (icon) { icon.textContent = old; } btn.removeAttribute('data-copied'); }, 1600);
      }, function () { /* clipboard refused: the text stays selectable on the page */ });
    });
  }

  // ---------------------------------------------------------------- relative link -> full address
  function absolute(el) {
    var input = el.tagName === 'INPUT', v = input ? el.value : el.getAttribute('href');
    if (!v || v.charAt(0) !== '/' || v.charAt(1) === '/') { return; }
    if (input) { el.value = location.origin + v; } else { el.setAttribute('href', location.origin + v); }
  }

  // ---------------------------------------------------------------- counter and autosize
  function counter(el) {
    var max = parseInt(el.getAttribute('data-pk-count'), 10) || 0;
    var out = d.querySelector(el.getAttribute('data-pk-count-for') || '');
    if (!out || !max) { return; }
    function update() {
      var n = el.value.length;
      out.textContent = n + ' / ' + max;
      out.classList.toggle('is-near', n > max * .9 && n <= max);
      out.classList.toggle('is-over', n > max);
    }
    el.addEventListener('input', update);
    update();
  }
  function autosize(el) {
    var min = parseInt(getComputedStyle(el).minHeight, 10) || 0;
    function fit() { el.style.height = 'auto'; el.style.height = Math.min(Math.max(el.scrollHeight + 2, min), 520) + 'px'; }
    el.addEventListener('input', fit);
    window.addEventListener('resize', fit);
    fit();
  }

  // ---------------------------------------------------------------- form: busy button, double submit guard
  function bindForm(form) {
    var button = form.querySelector('[type=submit]');
    form.addEventListener('submit', function (e) {
      if (form.getAttribute('data-busy') === '1') { e.preventDefault(); return; }
      if (!form.checkValidity()) { return; }                 // the browser shows its own message
      form.setAttribute('data-busy', '1');
      if (button) {
        var icon = button.querySelector('.material-symbols-rounded'), label = button.querySelector('.pk-btn-label');
        button.classList.add('is-busy');
        if (icon) { icon.textContent = 'progress_activity'; }
        if (label) { label.textContent = T(label.getAttribute('data-busy') || 'Sending…'); }
        setTimeout(function () { button.setAttribute('disabled', ''); }, 0);   // after the browser has read the form
      }
    });
    // back button (page cache): the form is usable again
    window.addEventListener('pageshow', function (e) {
      if (!e.persisted) { return; }
      form.removeAttribute('data-busy');
      if (button) { button.removeAttribute('disabled'); button.classList.remove('is-busy'); }
    });
  }

  // ---------------------------------------------------------------- player heads
  /** Loads the face from url (JSON {ok, face, name}) into a .pk-head element; calls done(ok, data) when it is known. */
  function head(el, url, done) {
    if (!el) { return; }
    var run = (el._pkRun = (el._pkRun || 0) + 1);
    var img = el.querySelector('img');
    if (!img) { img = d.createElement('img'); img.alt = ''; el.appendChild(img); }
    el.classList.remove('is-ok');
    el.classList.add('is-loading');
    var ctl = window.AbortController ? new AbortController() : null;
    if (el._pkAbort) { try { el._pkAbort.abort(); } catch (e) { } }
    el._pkAbort = ctl;
    fetch(url, { credentials: 'omit', headers: { Accept: 'application/json' }, signal: ctl ? ctl.signal : undefined })
      .then(function (r) { return r.ok ? r.json() : { ok: false, status: r.status }; })
      .catch(function () { return { ok: false }; })
      .then(function (data) {
        if (run !== el._pkRun) { return; }
        el.classList.remove('is-loading');
        var ok = !!(data && data.ok && /^data:image\/png;base64,[A-Za-z0-9+\/=]+$/.test(data.face || ''));
        if (ok) { img.src = data.face; el.classList.add('is-ok'); } else { img.removeAttribute('src'); }
        if (done) { done(ok, data || {}); }
      });
  }
  function resetHead(el) {
    if (!el) { return; }
    el._pkRun = (el._pkRun || 0) + 1;
    if (el._pkAbort) { try { el._pkAbort.abort(); } catch (e) { } }
    el.classList.remove('is-ok', 'is-loading');
  }
  function autoHeads() {
    all('.pk-head[data-pk-head-url]').forEach(function (el) { head(el, el.getAttribute('data-pk-head-url')); });
  }

  // ---------------------------------------------------------------- stepper
  function stepper(root) {
    var items = all('li', root.querySelector('.pk-stepper') || root);
    var panes = all('[data-pk-pane]', root.closest('form') || root.parentNode || d);
    var current = -1;
    function show(n, quiet) {
      var target = Math.max(0, Math.min(items.length - 1, n));
      if (current >= 0 && target !== current) {
        var ev = new CustomEvent('pk:before-step', { bubbles: true, cancelable: true, detail: { from: current, to: target } });
        if (!root.dispatchEvent(ev)) { return false; }
      }
      var from = current;
      current = target;
      items.forEach(function (li, i) {
        li.classList.toggle('is-done', i < current);
        li.classList.toggle('is-now', i === current);
        if (i === current) { li.setAttribute('aria-current', 'step'); } else { li.removeAttribute('aria-current'); }
        var dot = li.querySelector('.pk-step-dot');
        if (dot) { dot.innerHTML = i < current ? '<span class="material-symbols-rounded">check</span>' : String(i + 1); }
      });
      root.setAttribute('data-pk-stepper', String(current));
      panes.forEach(function (p) {
        var on = parseInt(p.getAttribute('data-pk-pane'), 10) === current;
        p.hidden = !on;
        p.classList.toggle('is-active', on);
      });
      root.dispatchEvent(new CustomEvent('pk:step', { bubbles: true, detail: current }));
      if (!quiet && from >= 0) {
        var pane = panes.filter(function (p) { return p.classList.contains('is-active'); })[0];
        var anchor = root.closest('.pk-gatebar') || root;
        if (anchor.scrollIntoView) { anchor.scrollIntoView({ block: 'start', behavior: reduce ? 'auto' : 'smooth' }); }
        var focus = pane && pane.querySelector('input:not([type=hidden]):not([type=checkbox]), textarea, [data-pk-focus]');
        if (focus && focus.focus) { try { focus.focus({ preventScroll: true }); } catch (e) { focus.focus(); } }
      }
      return true;
    }
    function inside(el) { return root.contains(el) || panes.some(function (p) { return p.contains(el); }); }
    d.addEventListener('click', function (e) {
      var next = e.target.closest && e.target.closest('[data-pk-next]');
      var prev = e.target.closest && e.target.closest('[data-pk-prev]');
      if (next && inside(next)) { e.preventDefault(); show(current + 1); }
      if (prev && inside(prev)) { e.preventDefault(); show(current - 1); }
    });
    root._pkShow = show;
    show(parseInt(root.getAttribute('data-pk-stepper'), 10) || 0, true);
  }

  // ---------------------------------------------------------------- expandable cards: "read" tracking
  function folds(list) {
    var seen = 0;
    list.forEach(function (el) {
      if (el.hasAttribute('open')) { el.classList.add('is-read'); seen++; }
      el.addEventListener('toggle', function () {
        if (!el.open || el.classList.contains('is-read')) { return; }
        el.classList.add('is-read');
        seen++;
        el.dispatchEvent(new CustomEvent('pk:read', { bubbles: true, detail: { read: seen, total: list.length } }));
      });
    });
    if (seen) { d.dispatchEvent(new CustomEvent('pk:read', { detail: { read: seen, total: list.length } })); }
  }

  // ---------------------------------------------------------------- name field with a live face
  var NAME = /^[A-Za-z0-9_]{3,16}$/;
  function nameCheck(box) {
    var input = box.querySelector('[data-pk-name-input]');
    var face = box.querySelector('.pk-head');
    var text = box.querySelector('[data-pk-namecheck-text]');
    var icon = box.querySelector('.pk-namecheck-status .material-symbols-rounded');
    var endpoint = box.getAttribute('data-pk-head-endpoint');
    if (!input || !face || !text || !endpoint) { return; }
    var timer = 0, last = null;
    function state(name, glyph, message) {
      box.setAttribute('data-state', name);
      if (icon) { icon.textContent = glyph; }
      text.textContent = message;
      box.dispatchEvent(new CustomEvent('pk:namecheck', { bubbles: true, detail: { state: name, name: input.value.trim(), face: face.classList.contains('is-ok') && face.querySelector('img') ? face.querySelector('img').src : '' } }));
    }
    function look() {
      var name = input.value.trim();
      if (name === last) { return; }
      last = name;
      if (!name) { PublicKit.resetHead(face); state('idle', 'info', T(box.getAttribute('data-idle') || '')); return; }
      if (!NAME.test(name)) { PublicKit.resetHead(face); state('invalid', 'error', T('Names have 3 to 16 letters, digits or underscores.')); return; }
      state('loading', 'progress_activity', T('Looking for the skin\u2026'));
      head(face, endpoint + (endpoint.indexOf('?') < 0 ? '?' : '&') + 'name=' + encodeURIComponent(name), function (ok, data) {
        if (input.value.trim() !== name) { return; }
        if (ok) { state('ok', 'check_circle', T('Found the skin of {0}.').replace('{0}', name)); }
        else if (data && data.status === 429) { state('idle', 'hourglass_top', T('The face preview needs a short break. You can keep going.')); }
        else { state('miss', 'help', T(box.getAttribute('data-miss') || 'No skin found for {0}.').replace('{0}', name)); }
      });
    }
    input.addEventListener('input', function () { clearTimeout(timer); timer = setTimeout(look, 450); });
    input.addEventListener('blur', function () { clearTimeout(timer); look(); });
    if (input.value.trim()) { look(); }
  }

  // ---------------------------------------------------------------- count up, relative time
  function countUp(el) {
    var text = el.textContent, m = /\d+/.exec(text);
    if (!m || reduce) { return; }
    var target = parseInt(m[0], 10), pre = text.slice(0, m.index), post = text.slice(m.index + m[0].length);
    if (!isFinite(target) || target > 100000) { return; }
    var t0 = 0, dur = 700;
    function frame(t) {
      if (!t0) { t0 = t; }
      var k = Math.min(1, (t - t0) / dur), e = 1 - Math.pow(1 - k, 3);
      el.textContent = pre + Math.round(target * e) + post;
      if (k < 1) { requestAnimationFrame(frame); }
    }
    el.textContent = pre + '0' + post;
    requestAnimationFrame(frame);
  }
  /** "12 days and 4 hours": the same sentence part as PublicKit.duration(), in the visitor's language. */
  function duration(ms) {
    var minutes = ms <= 0 ? 0 : Math.ceil(ms / 60000);
    var days = Math.floor(minutes / 1440), hours = Math.floor(minutes % 1440 / 60), mins = minutes % 60;
    function unit(n, one, many) { return T(n === 1 ? one : many).replace('{0}', n); }
    function join(a, b) { return T('{0} and {1}').replace('{0}', a).replace('{1}', b); }
    if (days > 0) { return hours > 0 ? join(unit(days, '{0} day', '{0} days'), unit(hours, '{0} hour', '{0} hours')) : unit(days, '{0} day', '{0} days'); }
    if (hours > 0) { return mins > 0 ? join(unit(hours, '{0} hour', '{0} hours'), unit(mins, '{0} minute', '{0} minutes')) : unit(hours, '{0} hour', '{0} hours'); }
    return mins > 0 ? unit(mins, '{0} minute', '{0} minutes') : T('less than a minute');
  }
  function until(el) {
    var at = parseInt(el.getAttribute('data-pk-until'), 10);
    if (!at) { return; }
    var pat = el.getAttribute('data-pk-fmt');
    function say() {
      var span = duration(at - Date.now()), text = pat ? T(pat).replace('{0}', span) : span;
      if (el.textContent !== text) { el.textContent = text; }
    }
    say();
    el._pkTimer = setInterval(function () { if (!d.body.contains(el)) { clearInterval(el._pkTimer); return; } say(); }, 30000);
  }
  function pattern(el) {
    var text = T(el.getAttribute('data-pk-fmt') || '').replace('{0}', el.getAttribute('data-pk-n') || '');
    if (text && el.textContent !== text) { el.textContent = text; }
  }
  function relative(el) {
    var at = parseInt(el.getAttribute('data-pk-time'), 10);
    if (!at) { return; }
    function say() {
      var diff = Date.now() - at, abs = Math.abs(diff), mins = Math.round(abs / 60000), text;
      if (abs < 45000) { text = T('just now'); }
      else if (mins < 60) { text = T(diff > 0 ? '{0} min ago' : 'in {0} min').replace('{0}', mins); }
      else if (mins < 2880) { text = T(diff > 0 ? '{0} h ago' : 'in {0} h').replace('{0}', Math.round(mins / 60)); }
      else { text = T(diff > 0 ? '{0} days ago' : 'in {0} days').replace('{0}', Math.round(mins / 1440)); }
      if (el.textContent !== text) { el.textContent = text; }
    }
    say();
    el._pkTimer = setInterval(function () { if (!d.body.contains(el)) { clearInterval(el._pkTimer); return; } say(); }, 30000);
  }

  // ---------------------------------------------------------------- init
  function init() {
    all('[data-pk-morph]').forEach(morph);
    all('[data-pk-expires]').forEach(countdown);
    all('[data-pk-copy],[data-pk-copy-from]').forEach(bindCopy);
    all('[data-pk-abs]').forEach(absolute);
    all('[data-pk-count]').forEach(counter);
    all('[data-pk-autosize]').forEach(autosize);
    all('form[data-pk-form]').forEach(bindForm);
    all('[data-pk-stepper]').forEach(stepper);
    folds(all('[data-pk-fold]'));
    all('[data-pk-namecheck]').forEach(nameCheck);
    all('[data-pk-countup]').forEach(countUp);
    all('[data-pk-time]').forEach(relative);
    all('[data-pk-until]').forEach(until);
    all('[data-pk-fmt]:not([data-pk-until])').forEach(pattern);
    /* the page translator leaves textareas alone (their text is the visitor's), so their hints are translated here */
    all('textarea[placeholder]').forEach(function (area) {
      var hint = area.getAttribute('placeholder'), shown = T(hint);
      if (shown !== hint) { area.setAttribute('placeholder', shown); }
    });
    autoHeads();
    if (window.m3 && m3.scan) { m3.scan(d.body); }
  }

  window.PublicKit = { head: head, resetHead: resetHead, morph: morph, copy: copyText, T: T, reduceMotion: reduce, countUp: countUp, relative: relative, until: until, pattern: pattern, duration: duration, folds: folds, nameCheck: nameCheck,
    step: function (root, n) { if (root && root._pkShow) { return root._pkShow(n); } } };
  if (d.readyState === 'loading') { d.addEventListener('DOMContentLoaded', init); } else { init(); }
})();
