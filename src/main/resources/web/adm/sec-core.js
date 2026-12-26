/* Security pages (Dash family): shared helpers. Every text goes through t()/tf() so the panel's language runtime can translate it,
   and nothing from the server is ever written as HTML (textContent only). The whole bundle may run again after a soft navigation;
   every part marks what it already handled (data-sx-ready), so a second run does no harm. */
(function () {
  'use strict';
  var d = document;
  var X = window.__sx = window.__sx || {};
  X.inits = [];

  function t(s) { return window.__dashT ? window.__dashT(s) : s; }
  function tf(tpl) {
    var args = Array.prototype.slice.call(arguments, 1), s = tpl;
    args.forEach(function (a, i) { s = s.split('{' + i + '}').join(String(a)); });
    return t(s);
  }
  function h(tag, props, kids) {
    var n = d.createElement(tag);
    if (props) {
      Object.keys(props).forEach(function (k) {
        var v = props[k];
        if (v == null || v === false) return;
        if (k === 'cls') n.className = v;
        else if (k === 'text') n.textContent = v;
        else if (k === 'on') Object.keys(v).forEach(function (ev) { n.addEventListener(ev, v[ev]); });
        else n.setAttribute(k, v === true ? '' : String(v));
      });
    }
    (Array.isArray(kids) ? kids : kids == null ? [] : [kids]).forEach(function (c) {
      if (c == null || c === false) return;
      n.appendChild(typeof c === 'string' ? d.createTextNode(c) : c);
    });
    return n;
  }
  function mi(name) { return h('span', { cls: 'material-symbols-rounded', 'aria-hidden': 'true', text: name }); }
  function reduced() { return !!(window.matchMedia && matchMedia('(prefers-reduced-motion: reduce)').matches); }
  function toast(msg, err) { if (window.m3 && m3.toast) m3.toast(msg, err ? { error: true } : undefined); }
  function url(u) { return window.dashUrl ? window.dashUrl(u) : u; }
  function once(el, key) {
    var a = 'data-sx-' + key;
    if (el.hasAttribute(a)) return false;
    el.setAttribute(a, '1');
    return true;
  }
  function all(sel, root) { return Array.prototype.slice.call((root || d).querySelectorAll(sel)); }
  function copyText(text, done) {
    var ok = function () { toast(t('Copied')); if (done) done(); };
    var fallback = function () {
      var ta = h('textarea', { style: 'position:fixed;left:-9999px;top:0', 'aria-hidden': 'true' });
      ta.value = text; d.body.appendChild(ta); ta.select();
      try { if (d.execCommand('copy')) ok(); else toast(t('Select the text and press Ctrl+C to copy.'), true); } catch (e) { toast(t('Select the text and press Ctrl+C to copy.'), true); }
      ta.remove();
    };
    if (navigator.clipboard && navigator.clipboard.writeText) navigator.clipboard.writeText(text).then(ok, fallback); else fallback();
  }
  function ago(ms) {
    var s = Math.max(0, Math.round((Date.now() - ms) / 1000));
    if (s < 45) return t('just now');
    var m = Math.round(s / 60);
    if (m < 60) return tf(m === 1 ? '{0} minute ago' : '{0} minutes ago', m);
    var hr = Math.round(m / 60);
    if (hr < 36) return tf(hr === 1 ? '{0} hour ago' : '{0} hours ago', hr);
    var dd = Math.round(hr / 24);
    if (dd < 60) return tf(dd === 1 ? '{0} day ago' : '{0} days ago', dd);
    return null;
  }
  X.t = t; X.tf = tf; X.h = h; X.mi = mi; X.reduced = reduced; X.toast = toast; X.url = url; X.once = once; X.all = all; X.copyText = copyText; X.ago = ago;

  /* ---------------------------------------------------------------- generic behaviours */
  function rings(root) {
    all('[data-sx-ring]', root).forEach(function (el) {
      if (!once(el, 'ready')) return;
      var go = function () { el.setAttribute('data-on', ''); };
      if (reduced()) go(); else requestAnimationFrame(function () { requestAnimationFrame(go); });
    });
  }
  function counts(root) {
    all('[data-sx-count]', root).forEach(function (el) {
      if (!once(el, 'ready')) return;
      var to = parseInt(el.getAttribute('data-sx-count'), 10);
      if (isNaN(to) || reduced() || to <= 0) return;
      var start = performance.now(), dur = 900;
      el.textContent = '0';
      (function tick(now) {
        var p = Math.min(1, (now - start) / dur), e = 1 - Math.pow(1 - p, 3);
        el.textContent = String(Math.round(to * e));
        if (p < 1) requestAnimationFrame(tick);
      })(start);
    });
  }
  function reveal(root) {
    all('[data-sx-reveal]', root).forEach(function (b) {
      if (!once(b, 'ready')) return;
      b.addEventListener('click', function () {
        var input = b.parentNode.querySelector('input');
        if (!input) return;
        var show = input.type === 'password';
        input.type = show ? 'text' : 'password';
        b.firstChild.textContent = show ? 'visibility_off' : 'visibility';
        var label = show ? t('Hide password') : t('Show password');
        b.setAttribute('aria-label', label); b.setAttribute('title', label);
      });
    });
  }
  function copiers(root) {
    all('[data-sx-copy]', root).forEach(function (b) {
      if (!once(b, 'ready')) return;
      b.addEventListener('click', function () {
        var src = b.getAttribute('data-sx-copy'), el = src.charAt(0) === '#' ? d.querySelector(src) : null;
        var text = el ? (el.value != null && el.tagName !== 'PRE' && el.tagName !== 'CODE' ? el.value : el.textContent) : (b.getAttribute('data-sx-text') || '');
        copyText(text, function () {
          var ic = b.querySelector('.material-symbols-rounded'), old = ic && ic.textContent;
          if (ic) { ic.textContent = 'check'; setTimeout(function () { ic.textContent = old; }, 1400); }
        });
      });
    });
    all('[data-sx-download]', root).forEach(function (b) {
      if (!once(b, 'ready')) return;
      b.addEventListener('click', function () {
        var el = d.querySelector(b.getAttribute('data-sx-download'));
        if (!el) return;
        var blob = new Blob([el.textContent + '\n'], { type: 'text/plain;charset=utf-8' });
        var a = h('a', { href: URL.createObjectURL(blob), download: b.getAttribute('data-sx-file') || 'download.txt' });
        d.body.appendChild(a); a.click(); a.remove();
        setTimeout(function () { URL.revokeObjectURL(a.href); }, 4000);
      });
    });
  }
  function times(root) {
    var els = all('[data-sx-ago]', root);
    function paint(el) {
      var ms = parseInt(el.getAttribute('data-sx-ago'), 10), text = ago(ms);
      if (text) el.textContent = text;
    }
    els.forEach(function (el) { if (once(el, 'ready')) paint(el); });
    if (els.length && window.m3 && m3.every && !X.agoTimer) {
      X.agoTimer = m3.every(function () { all('[data-sx-ago]').forEach(paint); }, 30000);
      if (m3.onLeave) m3.onLeave(function () { X.agoTimer = null; });
    }
  }
  /* A row of filter buttons narrows a list: <div data-sx-filter="#list"><button data-f="warn">..</button></div>, items carry data-k="warn ok". */
  function filters(root) {
    all('[data-sx-filter]', root).forEach(function (bar) {
      if (!once(bar, 'ready')) return;
      var list = d.querySelector(bar.getAttribute('data-sx-filter'));
      if (!list) return;
      var empty = list.parentNode && list.parentNode.querySelector('[data-sx-none]');
      function apply(value) {
        var shown = 0;
        all('[data-k]', list).forEach(function (it) {
          var on = value === 'all' || (' ' + it.getAttribute('data-k') + ' ').indexOf(' ' + value + ' ') >= 0;
          if (on && it.hidden && !reduced() && it.animate) it.animate([{ opacity: 0, transform: 'translateY(6px)' }, { opacity: 1, transform: 'none' }], { duration: 220, easing: 'cubic-bezier(.2,0,0,1)' });
          it.hidden = !on;
          if (on) shown++;
        });
        all('[data-sx-group]', list).forEach(function (g) { g.hidden = !g.querySelector('[data-k]:not([hidden])'); });
        if (empty) empty.hidden = shown > 0;
      }
      bar.addEventListener('click', function (e) {
        var b = e.target.closest('[data-f]');
        if (!b) return;
        all('[data-f]', bar).forEach(function (x) { x.setAttribute('aria-pressed', String(x === b)); });
        apply(b.getAttribute('data-f'));
      });
    });
  }

  function run(root) {
    rings(root); counts(root); reveal(root); copiers(root); times(root); filters(root);
    X.inits.forEach(function (fn) { try { fn(root || d); } catch (e) { if (window.console) console.error('[sec]', e); } });
  }
  X.run = run;
  function start() { run(d); }
  Promise.resolve().then(function () {
    if (d.readyState === 'loading') d.addEventListener('DOMContentLoaded', start, { once: true }); else start();
  });
})();
