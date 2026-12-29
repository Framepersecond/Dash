/* Dash family interface translator.
 * Pages are authored in English. With window.__dashI18n (English text -> translation, {0} {1} mark dynamic
 * parts) loaded, this script translates text nodes, placeholders, titles and tooltips, follows later DOM
 * changes, and provides the language switcher menu behind every [data-lang-switch] button. */
(function () {
  'use strict';
  var lang = window.__dashLang || 'en';
  var dict = window.__dashI18n || null;
  var langs = window.__dashLangs || [];

  function norm(s) { return s.replace(/\s+/g, ' ').trim(); }

  // ---------------------------------------------------------------- translation core
  var active = lang !== 'en' && dict && Object.keys(dict).length > 0;
  var tpl = [];
  var memo = Object.create(null);
  var memoSize = 0;

  function esc(s) { return s.replace(/[.*+?^${}()|[\]\\]/g, '\\$&'); }

  if (active) {
    Object.keys(dict).forEach(function (k) {
      if (!/\{\d\}/.test(k)) return;
      var parts = k.split(/\{(\d)\}/);   // text, idx, text, idx, ... text
      var src = '^', ids = [];
      for (var i = 0; i < parts.length; i++) {
        if (i % 2 === 0) src += esc(parts[i]);
        else { src += '([\\s\\S]+?)'; ids.push(+parts[i]); }
      }
      src += '$';
      var literal = k.replace(/\{\d\}/g, '').length;
      var letters = k.replace(/\{\d\}/g, '').replace(/[^A-Za-zÀ-ɏ]/g, '').length;
      var open = /^\{\d\}/.test(k) && /\{\d\}$/.test(k);
      if (letters < (open ? 8 : 4)) return;
      tpl.push({ re: new RegExp(src), ids: ids, out: dict[k], lit: literal, head: parts[0] });
    });
    tpl.sort(function (a, b) { return b.lit - a.lit; });
  }

  function lookup(key, depth) {
    var v = dict[key];
    if (v != null) return v;
    if (depth > 2 || key.length > 400) return null;
    for (var n = 0; n < tpl.length; n++) {
      var t = tpl[n];
      if (t.head && key.indexOf(t.head) !== 0) continue;
      var m = t.re.exec(key);
      if (!m) continue;
      var out = t.out;
      for (var j = 0; j < t.ids.length; j++) {
        var val = m[j + 1];
        var inner = dict[val] != null ? dict[val] : (val.length > 3 ? lookup(val, depth + 1) : null);
        out = out.split('{' + t.ids[j] + '}').join(inner != null ? inner : val);
      }
      return out;
    }
    return null;
  }

  function caseless(key) {
    // SERVERS -> Servers / servers (the page upper-cases some labels in script)
    if (key !== key.toUpperCase() || key.length < 3 || key === key.toLowerCase()) return null;
    var lower = key.toLowerCase();
    var cap = lower.charAt(0).toUpperCase() + lower.slice(1);
    var title = lower.replace(/(^|[\s/&·-])([a-z])/g, function (m, a, b) { return a + b.toUpperCase(); });
    var tries = [cap, title, lower];
    for (var i = 0; i < tries.length; i++) {
      var v = dict[tries[i]];
      if (v != null) { try { return v.toLocaleUpperCase(lang === 'zh-tw' ? 'zh-Hant' : lang); } catch (e) { return v.toUpperCase(); } }
    }
    return null;
  }

  function tr(s) {
    if (!active || typeof s !== 'string') return s;
    var key = norm(s);
    if (key.length < 2 || !/[A-Za-z]{2}/.test(key)) return s;
    var hit = memo[key];
    if (hit === undefined) {
      hit = lookup(key, 0);
      if (hit == null) hit = caseless(key);
      if (memoSize > 6000) { memo = Object.create(null); memoSize = 0; }
      memo[key] = hit; memoSize++;
    }
    if (hit == null || hit === key) return s;
    var pre = s.match(/^\s*/)[0], post = s.match(/\s*$/)[0];
    return pre + hit + post;
  }

  var SKIP = { SCRIPT: 1, STYLE: 1, NOSCRIPT: 1, CODE: 1, PRE: 1, TEXTAREA: 1, SVG: 1, svg: 1 };
  var shownTitle = '';
  var ATTRS = ['placeholder', 'title', 'aria-label', 'alt', 'data-m3-tip', 'data-confirm'];

  function skipEl(el) {
    return !el || SKIP[el.nodeName] || (el.closest && el.closest('[data-i18n-skip],.material-symbols-rounded,[contenteditable="true"]'));
  }

  function walk(node) {
    if (!node) return;
    if (node.nodeType === 3) {
      var p = node.parentNode;
      if (p && p.nodeName === 'TITLE') { translateTitle(); return; }
      if (p && !skipEl(p)) {
        var t = tr(node.nodeValue);
        if (t !== node.nodeValue) node.nodeValue = t;
      }
      return;
    }
    if (node.nodeType !== 1 || (SKIP[node.nodeName] && node.nodeName !== 'TEXTAREA') || node.hasAttribute('data-i18n-skip')) return;
    if (node.classList && node.classList.contains('material-symbols-rounded')) return;
    for (var i = 0; i < ATTRS.length; i++) {
      var a = ATTRS[i];
      if (node.hasAttribute(a)) {
        var cur = node.getAttribute(a), nv = tr(cur);
        if (nv !== cur) node.setAttribute(a, nv);
      }
    }
    if (node.nodeName === 'INPUT' && /^(button|submit|reset)$/.test(node.type) && node.value) {
      var nvv = tr(node.value);
      if (nvv !== node.value) node.value = nvv;
    }
    if (node.nodeName === 'TEXTAREA') return;   // its placeholder is ours, its text belongs to the user
    var c = node.childNodes;
    for (var k = 0; k < c.length; k++) walk(c[k]);
  }

  /* Once per title: a translated title may look like an English text again ("Module"). */
  function translateTitle() {
    if (!document.title || document.title === shownTitle) return;
    var dt = tr(document.title);
    if (dt !== document.title) document.title = dt;
    shownTitle = document.title;
  }

  function run() {
    if (!active) return;
    if (document.body) walk(document.body);
    translateTitle();
  }

  window.__dashT = function (s) { return active ? tr(s) : s; };
  window.__dashTranslate = run;

  if (active) {
    document.documentElement.setAttribute('lang', lang === 'zh-tw' ? 'zh-Hant' : lang);
    var pending = false, queue = [];
    var flush = function () {
      pending = false;
      var q = queue; queue = [];
      for (var i = 0; i < q.length; i++) {
        var n = q[i];
        if (n.nodeType === 3 || document.documentElement.contains(n)) walk(n);
      }
    };
    var obs = new MutationObserver(function (muts) {
      for (var i = 0; i < muts.length; i++) {
        var m = muts[i];
        if (m.type === 'childList') {
          for (var j = 0; j < m.addedNodes.length; j++) queue.push(m.addedNodes[j]);
        } else if (m.type === 'characterData') {
          queue.push(m.target);
        } else if (m.type === 'attributes') {
          queue.push(m.target);
        }
      }
      if (!pending && queue.length) { pending = true; (window.requestAnimationFrame || setTimeout)(flush); }
    });
    try {
      obs.observe(document.documentElement, { childList: true, subtree: true, characterData: true, attributes: true, attributeFilter: ATTRS });
    } catch (e) { /* ignore */ }
    if (document.readyState === 'loading') document.addEventListener('DOMContentLoaded', run); else run();
  }

  // ---------------------------------------------------------------- language switcher
  function setCookie(code) {
    try {
      document.cookie = 'dash_lang=' + (code ? code : '') + '; Path=/; Max-Age=' + (code ? 31536000 : 0) + '; SameSite=Lax';
    } catch (e) { /* ignore */ }
  }

  function choose(code) {
    setCookie(code === 'auto' ? '' : code);
    var url = window.m3 && m3.url ? m3.url('/api/ui-language') : '/api/ui-language';
    var done = function () { location.reload(); };
    try {
      fetch(url, { method: 'POST', headers: { 'Content-Type': 'application/x-www-form-urlencoded' }, credentials: 'same-origin', body: 'language=' + encodeURIComponent(code) }).then(done, done);
    } catch (e) { done(); }
  }

  var menu = null, opener = null;
  function closeMenu(restoreFocus) {
    if (menu) {
      var gone = menu;
      menu = null;
      /* short exit instead of an instant disappearance (skipped for reduced motion) */
      var rm = window.matchMedia && matchMedia('(prefers-reduced-motion: reduce)').matches;
      if (!rm && gone.animate) { try { gone.animate([{ opacity: 1 }, { opacity: 0, transform: 'scale(.96)' }], { duration: 150, easing: 'cubic-bezier(.3,0,1,1)' }).finished.then(function () { gone.remove(); }, function () { gone.remove(); }); } catch (e) { gone.remove(); } }
      else gone.remove();
      if (restoreFocus && opener && opener.focus) { try { opener.focus({ preventScroll: true }); } catch (e) { /* ignore */ } }
    }
    document.removeEventListener('keydown', onKey, true);
    document.removeEventListener('mousedown', onOutside, true);
  }
  function onKey(e) {
    if (e.key === 'Escape') { closeMenu(true); return; }
    if (!menu) return;
    var items = Array.prototype.slice.call(menu.querySelectorAll('[role="menuitemradio"]')), i = items.indexOf(document.activeElement);
    if (e.key === 'ArrowDown') { e.preventDefault(); items[(i + 1) % items.length].focus(); }
    else if (e.key === 'ArrowUp') { e.preventDefault(); items[(i - 1 + items.length) % items.length].focus(); }
    else if (e.key === 'Home') { e.preventDefault(); items[0].focus(); }
    else if (e.key === 'End') { e.preventDefault(); items[items.length - 1].focus(); }
    else if (e.key === 'Tab') closeMenu(true);
  }
  function onOutside(e) { if (menu && !menu.contains(e.target) && !(e.target.closest && e.target.closest('[data-lang-switch]'))) closeMenu(); }

  function openMenu(anchor) {
    closeMenu();
    opener = anchor;
    anchor.setAttribute('aria-haspopup', 'menu');
    menu = document.createElement('div');
    menu.setAttribute('role', 'menu');
    menu.className = 'm3-langmenu';
    menu.setAttribute('data-i18n-skip', '');
    menu.style.cssText = 'position:fixed;z-index:90;min-width:220px;max-height:min(70vh,520px);overflow:auto;padding:8px;border-radius:24px;background:var(--sch,#2a2f33);color:var(--on,#e1e3e4);box-shadow:0 8px 32px rgba(0,0,0,.45);display:flex;flex-direction:column;gap:2px;font-family:inherit';
    var items = [['auto', window.__dashT('Automatic (browser language)')]].concat(langs);
    items.forEach(function (it) {
      var b = document.createElement('button');
      b.type = 'button';
      b.setAttribute('role', 'menuitemradio');
      var on = it[0] === lang;
      b.setAttribute('aria-checked', on ? 'true' : 'false');
      b.style.cssText = 'display:flex;align-items:center;gap:12px;height:48px;padding:0 14px;border:0;border-radius:16px;cursor:pointer;font:inherit;font-size:15px;text-align:left;color:inherit;background:' + (on ? 'var(--pc,#004f58)' : 'transparent');
      var ic = document.createElement('span');
      ic.className = 'material-symbols-rounded';
      ic.style.cssText = 'font-size:20px;width:20px;color:var(--p,#4fd8eb)';
      ic.textContent = on ? 'check' : '';
      var tx = document.createElement('span');
      tx.textContent = it[1];
      b.appendChild(ic); b.appendChild(tx);
      b.addEventListener('click', function () { closeMenu(false); choose(it[0]); });
      menu.appendChild(b);
    });
    document.body.appendChild(menu);
    var r = anchor.getBoundingClientRect();
    var w = menu.offsetWidth, h = menu.offsetHeight;
    var left = Math.max(8, Math.min(window.innerWidth - w - 8, r.right - w));
    var top = r.bottom + 6;
    if (top + h > window.innerHeight - 8) top = Math.max(8, r.top - h - 6);
    menu.style.left = left + 'px';
    menu.style.top = top + 'px';
    document.addEventListener('keydown', onKey, true);
    document.addEventListener('mousedown', onOutside, true);
    if (!(window.matchMedia && matchMedia('(prefers-reduced-motion: reduce)').matches) && menu.animate) menu.animate([{ opacity: 0, transform: 'translateY(-8px) scale(.96)' }, { opacity: 1, transform: 'none' }], { duration: 200, easing: 'cubic-bezier(.2,0,0,1)' });
    var sel = menu.querySelector('[aria-checked="true"]') || menu.firstChild;
    if (sel && sel.focus) sel.focus();
  }

  document.addEventListener('click', function (e) {
    var t = e.target.closest ? e.target.closest('[data-lang-switch]') : null;
    if (!t) return;
    e.preventDefault();
    if (menu) closeMenu(true); else openMenu(t);
  });
})();
