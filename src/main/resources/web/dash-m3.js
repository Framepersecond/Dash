/* Dash M3 Expressive v2 - shell runtime.
   Theme flip, navigation rail/drawer, quick actions, search, dialogs, snackbar, live server status
   and SPA page transitions. Motion values (durations, easings, offsets) follow the design 1:1. */
(function () {
  'use strict';
  if (window.m3 && window.m3.__shell) return;
  var m3 = window.m3 = window.m3 || {};
  m3.__shell = 1;
  var d = document, de = d.documentElement;
  var EXP = 'cubic-bezier(.38,1.21,.22,1)', STD = 'cubic-bezier(.2,0,0,1)';
  m3.EXP = EXP; m3.STD = STD;
  var RM = m3.reduced = function () { return !!(window.matchMedia && matchMedia('(prefers-reduced-motion: reduce)').matches); };
  function $(s, r) { return (r || d).querySelector(s); }
  function $$(s, r) { return Array.prototype.slice.call((r || d).querySelectorAll(s)); }
  m3.$ = $; m3.$$ = $$;
  function store(k, v) {
    try {
      if (arguments.length < 2) return localStorage.getItem(k);
      if (v == null) localStorage.removeItem(k); else localStorage.setItem(k, String(v));
    } catch (_) { }
    return null;
  }
  m3.store = store;
  var ESC = { '&': '&amp;', '<': '&lt;', '>': '&gt;', '"': '&quot;', "'": '&#39;' };
  function esc(s) { return String(s == null ? '' : s).replace(/[&<>"']/g, function (c) { return ESC[c]; }); }
  m3.esc = esc;
  function url(u) { return (window.dashUrl && typeof u === 'string') ? window.dashUrl(u) : u; }
  m3.url = url;

  /* Mark every same-origin write request from panel pages (fetch + XHR uploads) as coming from the panel, so the
     server's CSRF check passes behind reverse proxies that rewrite Host/Origin. Cross-site pages cannot set it. */
  function sameOrigin(u) {
    if (typeof u !== 'string') return false;
    if (u.charAt(0) === '/' && u.charAt(1) !== '/') return true;
    try { return new URL(u, location.href).origin === location.origin; } catch (_) { return false; }
  }
  (function () {
    if (window.__m3MutationHeader) return;
    window.__m3MutationHeader = true;
    var f = window.fetch;
    if (f) {
      window.fetch = function (input, init) {
        try {
          var method = String((init && init.method) || (input && input.method) || 'GET').toUpperCase();
          var target = typeof input === 'string' ? input : (input && input.url) || '';
          if (method !== 'GET' && method !== 'HEAD' && sameOrigin(target)) {
            init = init || {};
            var h = new Headers(init.headers || (input && input.headers) || {});
            if (!h.has('X-Requested-With')) h.set('X-Requested-With', 'dash-fetch');
            init.headers = h;
          }
        } catch (_) { }
        return f.call(this, input, init);
      };
    }
    if (window.XMLHttpRequest) {
      var open = XMLHttpRequest.prototype.open, send = XMLHttpRequest.prototype.send, setH = XMLHttpRequest.prototype.setRequestHeader;
      XMLHttpRequest.prototype.open = function (method, u) { this.__m3mark = String(method || 'GET').toUpperCase() !== 'GET' && sameOrigin(u); return open.apply(this, arguments); };
      XMLHttpRequest.prototype.setRequestHeader = function (name) { if (String(name).toLowerCase() === 'x-requested-with') this.__m3has = true; return setH.apply(this, arguments); };
      XMLHttpRequest.prototype.send = function () { if (this.__m3mark && !this.__m3has) { try { setH.call(this, 'X-Requested-With', 'dash-xhr'); } catch (_) { } } return send.apply(this, arguments); };
    }
  })();
  function appPath(p) {
    var b = window.dashBasePath || '';
    if (b && (p === b || p.indexOf(b + '/') === 0)) p = p.slice(b.length) || '/';
    return p;
  }
  m3.path = function () { return appPath(location.pathname); };
  function host() { return $('#m3-root') || d.body; }
  function isMobile() { return !!(window.matchMedia && matchMedia('(max-width:760px)').matches); }
  function fire(type, detail) { d.dispatchEvent(new CustomEvent(type, { detail: detail })); }

  /* ---------- organic shapes (design: polar(n, depth, size)) ---------- */
  var shapeCache = {};
  m3.polar = function (n, dd, size) {
    var k = n + '|' + dd + '|' + size;
    if (shapeCache[k]) return shapeCache[k];
    var c = size / 2, R = c / (1 + dd), s = '';
    for (var i = 0; i <= 200; i++) {
      var a = i / 200 * Math.PI * 2, r = R * (1 + dd * Math.cos(n * a));
      s += (i ? 'L' : 'M') + (c + r * Math.cos(a)).toFixed(2) + ' ' + (c + r * Math.sin(a)).toFixed(2);
    }
    return shapeCache[k] = s + 'Z';
  };

  /* ---------- style-hover / style-active / style-focus attributes ---------- */
  var pseudoSheet = null, pseudoCache = {}, pseudoN = 0;
  var PSEUDO = ['hover', 'active', 'focus', 'focus-within', 'focus-visible'];
  var PSEL = PSEUDO.map(function (p) { return '[style-' + p + ']'; }).join(',');
  function importantify(css) {
    return css.split(';').map(function (x) {
      x = x.trim();
      return x ? (/!important\s*$/.test(x) ? x : x + ' !important') : '';
    }).filter(Boolean).join(';');
  }
  function pseudoClass(p, css) {
    var k = p + '|' + css;
    if (pseudoCache[k]) return pseudoCache[k];
    if (!pseudoSheet) {
      var s = d.createElement('style');
      s.id = 'm3-pseudo';
      (d.head || de).appendChild(s);
      pseudoSheet = s.sheet;
    }
    var cls = 'm3p' + (pseudoN++).toString(36);
    try { pseudoSheet.insertRule('.' + cls + ':' + p + '{' + importantify(css) + '}', pseudoSheet.cssRules.length); } catch (_) { }
    return pseudoCache[k] = cls;
  }
  function applyPseudo(el) {
    for (var i = 0; i < PSEUDO.length; i++) {
      var a = 'style-' + PSEUDO[i];
      if (el.hasAttribute(a)) { el.classList.add(pseudoClass(PSEUDO[i], el.getAttribute(a))); el.removeAttribute(a); }
    }
  }
  function scanPseudo(root) {
    if (!root || root.nodeType !== 1) return;
    if (root.matches && root.matches(PSEL)) applyPseudo(root);
    var list = root.querySelectorAll(PSEL);
    for (var i = 0; i < list.length; i++) applyPseudo(list[i]);
    $$('.m3-range', root).forEach(fillRange);
  }
  /* the filled part of a slider */
  function fillRange(r) { var lo = +r.min || 0, hi = r.max === '' ? 100 : +r.max; r.style.setProperty('--f', (hi > lo ? (r.value - lo) / (hi - lo) * 100 : 0) + '%'); }
  d.addEventListener('input', function (e) { if (e.target.classList && e.target.classList.contains('m3-range')) fillRange(e.target); });
  m3.scan = scanPseudo;
  if (window.MutationObserver) {
    new MutationObserver(function (muts) {
      for (var i = 0; i < muts.length; i++) {
        var added = muts[i].addedNodes;
        for (var j = 0; j < added.length; j++) if (added[j].nodeType === 1) scanPseudo(added[j]);
      }
    }).observe(de, { childList: true, subtree: true });
  }

  /* ---------- theme ---------- */
  m3.theme = function () { return de.getAttribute('data-theme') === 'light' ? 'light' : 'dark'; };
  function themeLabel(t) {
    $$('[data-m3-act="theme"]').forEach(function (b) { b.setAttribute('aria-label', t === 'dark' ? 'Switch to light theme' : 'Switch to dark theme'); });
  }
  function applyTheme(t) {
    t = t === 'light' ? 'light' : 'dark';
    var changed = de.getAttribute('data-theme') !== t;
    de.setAttribute('data-theme', t);
    $$('[data-m3-theme-icon]').forEach(function (ic) { ic.textContent = t === 'dark' ? 'light_mode' : 'dark_mode'; });
    themeLabel(t);
    if (changed) fire('m3:theme', t);
  }
  /* Global theme (all pages without their own override). */
  function setTheme(t) {
    t = t === 'light' ? 'light' : 'dark';
    store('dash.m3.theme', t);
    applyTheme(pageTheme() === 'auto' ? t : pageTheme());
  }
  m3.setTheme = setTheme;
  /* Per-page theme override: { "<pathname>": "light" | "dark" } in localStorage, read again by the head boot script
     (HtmlTemplate THEME_BOOT_JS) so a page with an override paints in its own theme from the first frame. */
  var PAGE_THEMES = 'dash.m3.pagetheme';
  function pageKey() {
    var p = location.pathname || '/';
    if (p.length > 1 && p.charAt(p.length - 1) === '/') p = p.slice(0, -1);
    return p;
  }
  function pageThemes() {
    try { var o = JSON.parse(store(PAGE_THEMES) || '{}'); return o && typeof o === 'object' && !Array.isArray(o) ? o : {}; } catch (_) { return {}; }
  }
  function globalTheme() { return store('dash.m3.theme') === 'light' ? 'light' : 'dark'; }
  function pageTheme() {
    var v = pageThemes()[pageKey()];
    return v === 'light' || v === 'dark' ? v : 'auto';
  }
  m3.pageTheme = pageTheme;
  m3.globalTheme = globalTheme;
  m3.setPageTheme = function (v) {
    var all = pageThemes(), k = pageKey();
    if (v === 'light' || v === 'dark') all[k] = v; else delete all[k];
    var keys = Object.keys(all);
    /* keep the map small: the newest 200 page overrides are plenty */
    if (keys.length > 200) keys.slice(0, keys.length - 200).forEach(function (x) { delete all[x]; });
    store(PAGE_THEMES, Object.keys(all).length ? JSON.stringify(all) : null);
    applyTheme(v === 'light' || v === 'dark' ? v : globalTheme());
    syncPrefs();
  };
  function applyPageTheme() { applyTheme(pageTheme() === 'auto' ? globalTheme() : pageTheme()); syncPrefs(); }

  /* ---------- table/list density (per user, per browser) ---------- */
  function densityKey() {
    var av = d.getElementById('m3-avatar'), u = av ? (av.getAttribute('title') || '') : '';
    return 'dash.m3.density' + (u ? ':' + u.toLowerCase() : '');
  }
  m3.density = function () { return store(densityKey()) === 'compact' ? 'compact' : 'comfortable'; };
  function applyDensity() {
    if (m3.density() === 'compact') de.setAttribute('data-m3-density', 'compact'); else de.removeAttribute('data-m3-density');
  }
  m3.setDensity = function (v) {
    store(densityKey(), v === 'compact' ? 'compact' : null);
    applyDensity();
    syncPrefs();
    fire('m3:density', m3.density());
  };

  /* ---------- display options menu (header): theme for this page + compact tables ---------- */
  var prefMenu = null, prefOpener = null;
  function prefButton() {
    var hdr = d.getElementById('m3-header');
    if (!hdr || hdr.querySelector('[data-m3-act="prefs"]')) return;
    var th = hdr.querySelector('[data-m3-act="theme"]');
    var b = d.createElement('button');
    b.type = 'button';
    b.setAttribute('data-m3-act', 'prefs');
    b.setAttribute('aria-label', 'Display options');
    b.setAttribute('title', 'Display options');
    b.setAttribute('aria-haspopup', 'menu');
    b.setAttribute('aria-expanded', 'false');
    b.className = 'm3-prefbtn';
    b.innerHTML = '<span class="material-symbols-rounded">tune</span>';
    if (th) th.parentNode.insertBefore(b, th); else hdr.appendChild(b);
  }
  function syncPrefs() {
    if (!prefMenu) return;
    var pt = pageTheme();
    $$('[data-m3-pt]', prefMenu).forEach(function (x) {
      var on = x.getAttribute('data-m3-pt') === pt;
      x.setAttribute('aria-checked', on ? 'true' : 'false');
    });
    var ua = userAccent(), preset = false;
    $$('[data-m3-accent]', prefMenu).forEach(function (x) {
      var v = x.getAttribute('data-m3-accent'), on = v === ua;
      if (on) preset = true;
      x.setAttribute('aria-checked', on ? 'true' : 'false');
    });
    var cs = $('[data-m3-accent="custom"]', prefMenu);
    if (cs) {
      var custom = !preset && ua.charAt(0) === '#';
      cs.setAttribute('aria-checked', custom ? 'true' : 'false');
      if (custom) cs.style.setProperty('--sw', ua); else cs.style.removeProperty('--sw');
    }
    var dn = $('[data-m3-density-toggle]', prefMenu);
    if (dn) {
      var c = m3.density() === 'compact';
      dn.setAttribute('aria-checked', c ? 'true' : 'false');
      var sw = dn.querySelector('.m3-pref-switch');
      if (sw) sw.setAttribute('data-on', c ? '1' : '0');
    }
  }
  function closePrefs(restore) {
    if (!prefMenu) return;
    var gone = prefMenu;
    prefMenu = null;
    if (prefOpener) prefOpener.setAttribute('aria-expanded', 'false');
    d.removeEventListener('keydown', prefKey, true);
    d.removeEventListener('mousedown', prefOutside, true);
    if (!RM() && gone.animate) {
      try { gone.animate([{ opacity: 1 }, { opacity: 0, transform: 'scale(.96)' }], { duration: 150, easing: 'cubic-bezier(.3,0,1,1)' }).finished.then(function () { gone.remove(); }, function () { gone.remove(); }); } catch (_) { gone.remove(); }
    } else gone.remove();
    if (restore && prefOpener && prefOpener.focus) { try { prefOpener.focus({ preventScroll: true }); } catch (_) { } }
  }
  function prefKey(e) {
    if (!prefMenu) return;
    if (e.key === 'Escape') { e.preventDefault(); closePrefs(true); return; }
    var items = $$('[role^="menuitem"]', prefMenu), i = items.indexOf(d.activeElement);
    if (e.key === 'ArrowDown') { e.preventDefault(); items[(i + 1) % items.length].focus(); }
    else if (e.key === 'ArrowUp') { e.preventDefault(); items[(i - 1 + items.length) % items.length].focus(); }
    else if (e.key === 'Home') { e.preventDefault(); items[0].focus(); }
    else if (e.key === 'End') { e.preventDefault(); items[items.length - 1].focus(); }
    else if (e.key === 'Tab') closePrefs(false);
  }
  function prefOutside(e) {
    if (prefMenu && !prefMenu.contains(e.target) && !(e.target.closest && e.target.closest('[data-m3-act="prefs"]'))) closePrefs(false);
  }
  m3.openPrefs = function (anchor) {
    if (prefMenu) { closePrefs(true); return; }
    anchor = anchor || $('[data-m3-act="prefs"]') || $('[data-m3-act="theme"]');
    prefOpener = anchor;
    var m = prefMenu = d.createElement('div');
    m.className = 'm3-prefmenu';
    m.setAttribute('role', 'menu');
    m.setAttribute('aria-label', 'Display options');
    var h = '<div class="m3-pref-head">Theme for this page</div>';
    [['auto', 'Auto (follow global theme)', 'brightness_auto'], ['light', 'Light', 'light_mode'], ['dark', 'Dark', 'dark_mode']].forEach(function (o) {
      h += '<button type="button" role="menuitemradio" data-m3-pt="' + o[0] + '" aria-checked="false">'
        + '<span class="material-symbols-rounded m3-pref-ic">' + o[2] + '</span><span class="m3-pref-tx">' + esc(o[1]) + '</span></button>';
    });
    h += '<div class="m3-pref-sep" role="separator"></div>';
    h += '<button type="button" role="menuitemcheckbox" data-m3-density-toggle aria-checked="false"><span class="material-symbols-rounded m3-pref-ic">density_small</span>'
      + '<span class="m3-pref-tx">Compact tables</span><span class="m3-pref-switch" data-on="0" aria-hidden="true"></span></button>';
    h += '<div class="m3-pref-sep" role="separator"></div><div class="m3-pref-head">Accent color</div><div class="m3-pref-swatches">';
    var sw = [['', 'Server default', ''], ['cyan', 'Cyan', '#00a5b8'], ['violet', 'Violet', '#7e5bd0'], ['green', 'Green', '#4b8a46']]
      .concat(ACCENT_SEEDS.map(function (x) { return [x[0], x[1], x[0]]; }));
    sw.forEach(function (o) {
      h += '<button type="button" role="menuitemradio" class="m3-swatch' + (o[0] ? '' : ' is-default') + '" data-m3-accent="' + o[0] + '" aria-checked="false" aria-label="' + esc(o[1]) + '" title="' + esc(o[1]) + '"'
        + (o[2] ? ' style="--sw:' + o[2] + '"' : '') + '>' + (o[0] ? '' : '<span class="material-symbols-rounded" aria-hidden="true">restart_alt</span>') + '</button>';
    });
    h += '<button type="button" role="menuitemradio" class="m3-swatch is-custom" data-m3-accent="custom" aria-checked="false" aria-label="Custom color" title="Custom color">'
      + '<span class="material-symbols-rounded" aria-hidden="true">colorize</span><input type="color" data-m3-accent-pick tabindex="-1" aria-hidden="true" value="#3f6ad8"></button></div>';
    if (prefsInfo && prefsInfo.canSetDefault) {
      h += '<button type="button" role="menuitem" data-m3-accent-default-set><span class="material-symbols-rounded m3-pref-ic">groups</span>'
        + '<span class="m3-pref-tx">Make this accent the default for everyone</span></button>';
    }
    if (navBase) {
      h += '<div class="m3-pref-sep" role="separator"></div><button type="button" role="menuitem" data-m3-navedit><span class="material-symbols-rounded m3-pref-ic">reorder</span>'
        + '<span class="m3-pref-tx">Customize navigation</span></button>';
    }
    m.innerHTML = h;
    var pick = m.querySelector('[data-m3-accent-pick]');
    if (pick) {
      pick.addEventListener('click', function (e) { e.stopPropagation(); });
      pick.addEventListener('input', function () { m3.setAccent(pick.value, true); });
      pick.addEventListener('change', function () { m3.setAccent(pick.value); });
    }
    m.addEventListener('click', function (e) {
      var t = e.target.closest ? e.target.closest('button') : null;
      if (!t) return;
      e.preventDefault();
      if (t.hasAttribute('data-m3-pt')) { m3.setPageTheme(t.getAttribute('data-m3-pt')); closePrefs(true); }
      else if (t.hasAttribute('data-m3-density-toggle')) m3.setDensity(m3.density() === 'compact' ? 'comfortable' : 'compact');
      else if (t.hasAttribute('data-m3-accent')) {
        var av = t.getAttribute('data-m3-accent');
        if (av === 'custom') {
          var ip = t.querySelector('[data-m3-accent-pick]'), cur = userAccent();
          if (ip) { if (cur.charAt(0) === '#') ip.value = cur; try { if (ip.showPicker) ip.showPicker(); else ip.click(); } catch (_) { ip.click(); } }
        } else m3.setAccent(av);
      }
      else if (t.hasAttribute('data-m3-accent-default-set')) { closePrefs(true); m3.setDefaultAccent(userAccent() || defaultAccent()); }
      else if (t.hasAttribute('data-m3-navedit')) openNavEditor();
    });
    d.body.appendChild(m);
    syncPrefs();
    var r = anchor ? anchor.getBoundingClientRect() : { right: innerWidth - 8, bottom: 56, top: 56 };
    var w = m.offsetWidth, hh = m.offsetHeight;
    var top = r.bottom + 6;
    if (top + hh > innerHeight - 8) top = Math.max(8, r.top - hh - 6);
    m.style.left = Math.max(8, Math.min(innerWidth - w - 8, r.right - w)) + 'px';
    m.style.top = top + 'px';
    if (anchor) anchor.setAttribute('aria-expanded', 'true');
    d.addEventListener('keydown', prefKey, true);
    d.addEventListener('mousedown', prefOutside, true);
    if (!RM() && m.animate) m.animate([{ opacity: 0, transform: 'translateY(-8px) scale(.96)' }, { opacity: 1, transform: 'none' }], { duration: 200, easing: STD });
    var first = m.querySelector('[aria-checked="true"]') || m.querySelector('button');
    if (first) first.focus({ preventScroll: true });
  };
  /* ---------- per-user interface preferences (accent color, navigation layout) ----------
     localStorage is the fast cache (read by the head boot script, so the first frame is right); the account copy lives on
     the server (/api/uiprefs/prefs) so the choice follows the user to every browser. Older servers without the endpoint
     simply keep the local copy. */
  function uKey() {
    var u = de.getAttribute('data-m3-u');
    if (!u) { var av = d.getElementById('m3-avatar'); u = av ? (av.getAttribute('title') || '') : ''; }
    return String(u || '').toLowerCase();
  }
  var prefsReq = null, prefsInfo = null;
  function serverPrefs() {
    if (prefsReq) return prefsReq;
    if (!uKey() || !d.getElementById('m3-nav')) { prefsReq = Promise.resolve(null); return prefsReq; }
    prefsReq = fetch(url('/api/uiprefs/prefs'), { credentials: 'same-origin', cache: 'no-store', headers: { Accept: 'application/json' } })
      .then(function (r) { return r.ok ? r.json() : null; })
      .then(function (j) { prefsInfo = j && j.ok ? j : null; return prefsInfo; })
      .catch(function () { return null; });
    return prefsReq;
  }
  function postForm(path, fields) {
    var body = Object.keys(fields).map(function (k) { return encodeURIComponent(k) + '=' + encodeURIComponent(fields[k] == null ? '' : fields[k]); }).join('&');
    return fetch(url(path), {
      method: 'POST', credentials: 'same-origin', body: body,
      headers: { 'Content-Type': 'application/x-www-form-urlencoded', 'X-Requested-With': 'dash-fetch', Accept: 'application/json' }
    }).then(function (r) { return r.ok; }).catch(function () { return false; });
  }
  function savePrefs(fields) { return prefsInfo || uKey() ? postForm('/api/uiprefs/prefs', fields) : Promise.resolve(false); }

  /* ---------- accent color: presets and a full M3-style tonal palette generated from one seed color ----------
     Tones are CIE L* (the tone axis of M3's HCT), so the usual M3 tone pairs keep their contrast in light and dark:
     primary 80/20 (dark) and 40/100 (light), containers 30/90 and 90/10, surfaces tinted with a little chroma. */
  var ACCENT_PRESETS = ['cyan', 'violet', 'green'];
  var ACCENT_SEEDS = [['#c0362c', 'Red'], ['#d9730d', 'Orange'], ['#b4912a', 'Gold'], ['#c2185b', 'Pink'], ['#3f6ad8', 'Blue'], ['#6d6f78', 'Graphite']];
  function normAccent(v) {
    v = String(v == null ? '' : v).trim().toLowerCase();
    return ACCENT_PRESETS.indexOf(v) >= 0 || /^#[0-9a-f]{6}$/.test(v) ? v : '';
  }
  var LAB_E = 216 / 24389, LAB_K = 24389 / 27;
  function srgbToLab(hex) {
    var n = parseInt(hex.slice(1), 16), c = [(n >> 16) & 255, (n >> 8) & 255, n & 255].map(function (x) {
      x /= 255; return x <= 0.04045 ? x / 12.92 : Math.pow((x + 0.055) / 1.055, 2.4);
    });
    var X = (0.4124564 * c[0] + 0.3575761 * c[1] + 0.1804375 * c[2]) / 0.95047, Y = 0.2126729 * c[0] + 0.7151522 * c[1] + 0.0721750 * c[2],
      Z = (0.0193339 * c[0] + 0.1191920 * c[1] + 0.9503041 * c[2]) / 1.08883;
    var f = function (t) { return t > LAB_E ? Math.cbrt(t) : (LAB_K * t + 16) / 116; };
    var fx = f(X), fy = f(Y), fz = f(Z);
    return [116 * fy - 16, 500 * (fx - fy), 200 * (fy - fz)];
  }
  /* LCh -> linear sRGB channels (may lie outside 0..1 when the color is out of gamut) */
  function lchToLinear(L, C, h) {
    var a = C * Math.cos(h), b = C * Math.sin(h), fy = (L + 16) / 116, fx = fy + a / 500, fz = fy - b / 200;
    var X = (fx * fx * fx > LAB_E ? fx * fx * fx : (116 * fx - 16) / LAB_K) * 0.95047;
    var Y = L > LAB_K * LAB_E ? fy * fy * fy : L / LAB_K;
    var Z = (fz * fz * fz > LAB_E ? fz * fz * fz : (116 * fz - 16) / LAB_K) * 1.08883;
    return [3.2404542 * X - 1.5371385 * Y - 0.4985314 * Z, -0.9692660 * X + 1.8760108 * Y + 0.0415560 * Z, 0.0556434 * X - 0.2040259 * Y + 1.0572252 * Z];
  }
  function inGamut(c) { return c[0] >= -1e-4 && c[0] <= 1.0001 && c[1] >= -1e-4 && c[1] <= 1.0001 && c[2] >= -1e-4 && c[2] <= 1.0001; }
  /* the color of tone L at hue h with the most chroma up to C that sRGB can show */
  function toneHex(h, C, L) {
    var lin = lchToLinear(L, C, h);
    if (!inGamut(lin)) {
      var lo = 0, hi = C;
      for (var i = 0; i < 14; i++) { var mid = (lo + hi) / 2; if (inGamut(lchToLinear(L, mid, h))) lo = mid; else hi = mid; }
      lin = lchToLinear(L, lo, h);
    }
    return '#' + lin.map(function (x) {
      x = Math.max(0, Math.min(1, x));
      x = x <= 0.0031308 ? 12.92 * x : 1.055 * Math.pow(x, 1 / 2.4) - 0.055;
      return ('0' + Math.round(x * 255).toString(16)).slice(-2);
    }).join('');
  }
  m3.palette = function (seed) {
    var lab = srgbToLab(seed), C = Math.hypot(lab[1], lab[2]), H = Math.atan2(lab[2], lab[1]);
    var pc = C < 10 ? Math.max(C, 4) : Math.max(32, Math.min(C, 64));
    var P = [H, pc], S = [H, Math.min(pc / 3, 18)], T = [H + Math.PI / 3, Math.min(pc * 0.66, 36)], N = [H, Math.min(pc / 12, 5)], V = [H, Math.min(pc / 6, 10)];
    var spec = {
      dark: { p: [P, 80], op: [P, 20], pc: [P, 30], opc: [P, 90], s2: [S, 80], sc2: [S, 30], osc2: [S, 90], t: [T, 80], tc: [T, 30], otc: [T, 90],
        bg: [N, 6], scl0: [N, 4], scl: [N, 10], scn: [N, 12], sch: [N, 17], schh: [N, 22], on: [N, 90], onv: [V, 80], ol: [V, 60], olv: [V, 30], inv: [N, 90], oninv: [N, 20] },
      light: { p: [P, 40], op: [P, 100], pc: [P, 90], opc: [P, 10], s2: [S, 40], sc2: [S, 90], osc2: [S, 10], t: [T, 40], tc: [T, 90], otc: [T, 10],
        bg: [N, 98], scl0: [N, 100], scl: [N, 96], scn: [N, 94], sch: [N, 92], schh: [N, 90], on: [N, 10], onv: [V, 30], ol: [V, 50], olv: [V, 80], inv: [N, 20], oninv: [N, 95] }
    };
    var out = {};
    Object.keys(spec).forEach(function (mode) {
      out[mode] = {};
      Object.keys(spec[mode]).forEach(function (k) { var s = spec[mode][k]; out[mode][k] = toneHex(s[0][0], s[0][1], s[1]); });
    });
    return out;
  };
  function accentCss(seed) {
    var pal = m3.palette(seed), css = '/*' + seed + '*/';
    ['dark', 'light'].forEach(function (mode) {
      css += 'html[data-accent="custom"][data-theme="' + mode + '"]{';
      Object.keys(pal[mode]).forEach(function (k) { css += '--' + k + ':' + pal[mode][k] + ';'; });
      css += '}';
    });
    return css;
  }
  function accentKey() { var u = uKey(); return u ? 'dash.m3.accent:' + u : ''; }
  function userAccent() { var k = accentKey(); return k ? normAccent(store(k)) : ''; }
  function defaultAccent() { return normAccent(de.getAttribute('data-m3-accent-default')); }
  m3.accent = function () { return userAccent() || defaultAccent() || 'cyan'; };
  function applyAccent(v) {
    v = normAccent(v) || 'cyan';
    if (v.charAt(0) === '#') {
      var cached = store('dash.m3.accentcss') || '', css = cached.indexOf('/*' + v + '*/') === 0 ? cached : accentCss(v);
      if (css !== cached) store('dash.m3.accentcss', css);
      var st = d.getElementById('m3-accent-css');
      if (!st) { st = d.createElement('style'); st.id = 'm3-accent-css'; d.head.appendChild(st); }
      if (st.textContent !== css) st.textContent = css;
      de.setAttribute('data-accent', 'custom');
    } else de.setAttribute('data-accent', v);
    fire('m3:accent', v);
  }
  /* v: a preset, "#rrggbb", or "" to follow the server default. Saved for this account. */
  m3.setAccent = function (v, preview) {
    v = normAccent(v);
    if (preview) { applyAccent(v || defaultAccent()); return; }
    var k = accentKey();
    if (k) store(k, v || null);
    applyAccent(v || defaultAccent());
    syncPrefs();
    savePrefs({ accent: v });
  };
  m3.setDefaultAccent = function (v) {
    v = normAccent(v);
    return postForm('/api/uiprefs/default-accent', { accent: v }).then(function (ok) {
      if (ok) {
        if (v) de.setAttribute('data-m3-accent-default', v); else de.removeAttribute('data-m3-accent-default');
        if (prefsInfo) prefsInfo.defaultAccent = v;
        applyAccent(m3.accent());
        syncPrefs();
      }
      m3.toast(ok ? 'Default accent saved for every user.' : 'Could not save the default accent.', { error: !ok });
      return ok;
    });
  };
  function accentFromServer(j) {
    if (!j) return;
    var def = normAccent(j.defaultAccent);
    if (def) de.setAttribute('data-m3-accent-default', def); else de.removeAttribute('data-m3-accent-default');
    var k = accentKey();
    if (k) store(k, normAccent(j.accent) || null);
    applyAccent(m3.accent());
    syncPrefs();
  }

  /* ---------- navigation: collapsible categories and a per-user layout ----------
     The server renders only the entries the user may open (permission filtering stays there); the layout below only
     reorders, regroups, hides or pins those entries. Layout: {v:1, groups:[{id, name, items:[path]}], hidden:[path],
     rail:{path:1|0}}. Entries the layout does not know (new pages) stay in their default category. */
  var navBase = null;
  function navKey() { var u = uKey(); return 'dash.m3.navlayout' + (u ? ':' + u : ''); }
  function foldKey() { var u = uKey(); return 'dash.m3.navfold' + (u ? ':' + u : ''); }
  function readLayout() {
    try { var o = JSON.parse(store(navKey()) || 'null'); return o && typeof o === 'object' && Array.isArray(o.groups) ? o : null; } catch (_) { return null; }
  }
  function foldState() { try { var o = JSON.parse(store(foldKey()) || '{}'); return o && typeof o === 'object' ? o : {}; } catch (_) { return {}; } }
  function navItemInfo(p) {
    var a = $('#m3-drawer a[data-m3-nav="' + cssEsc(p) + '"]');
    var r = $('#m3-rail a[data-m3-nav="' + cssEsc(p) + '"]');
    var ic = a && a.querySelector('.material-symbols-rounded'), lb = a && a.querySelector('.m3-lbl');
    return { icon: ic ? ic.textContent : 'link', label: lb ? lb.textContent.trim() : p, rail: !!r, railDefault: !!r && !r.hasAttribute('data-m3-rail-extra') };
  }
  function cssEsc(s) { return window.CSS && CSS.escape ? CSS.escape(s) : String(s).replace(/["\\]/g, '\\$&'); }
  function groupShell(id, label, custom) {
    var g = d.createElement('div');
    g.className = 'm3-nav-g';
    g.setAttribute('data-m3-group', id);
    if (custom) g.setAttribute('data-m3-custom', '');
    g.innerHTML = '<button type="button" class="m3-nav-ghead" data-m3-fold aria-expanded="true"><span class="m3-nav-glbl"></span>'
      + '<span class="m3-nav-gdot" aria-hidden="true"></span><span class="material-symbols-rounded m3-nav-chev" aria-hidden="true">expand_more</span></button>'
      + '<div class="m3-nav-gbody"><div class="m3-nav-ginner"></div></div>';
    var l = g.querySelector('.m3-nav-glbl');
    l.textContent = label;
    l.setAttribute('data-m3-glabel', label);
    return g;
  }
  /* Turns the server's category blocks into collapsible groups and remembers the default structure. */
  function navPrepare() {
    var dr = d.getElementById('m3-drawer');
    if (!dr) { navBase = null; return; }
    var groups = $$('[data-m3-group]', dr);
    if (!groups.length) { navBase = null; return; }
    if (dr.__m3prepared) return;
    dr.__m3prepared = 1;
    navBase = [];
    var last = groups[groups.length - 1];
    groups.forEach(function (g) {
      var id = g.getAttribute('data-m3-group'), head = g.querySelector('[data-m3-group-head]');
      var label = head ? head.textContent.trim() : id;
      var shell = groupShell(id, label, false), inner = shell.querySelector('.m3-nav-ginner'), items = [];
      $$('a[data-m3-nav]', g).forEach(function (a) { items.push(a.getAttribute('data-m3-nav')); inner.appendChild(a); });
      g.parentNode.replaceChild(shell, g);
      if (g === last) last = shell;
      navBase.push({ id: id, label: label, items: items });
    });
    var end = d.createElement('div');
    end.setAttribute('data-m3-nav-end', '');
    end.hidden = true;
    last.parentNode.insertBefore(end, last.nextSibling);
    var edit = d.createElement('button');
    edit.type = 'button';
    edit.className = 'm3-nav-editbtn';
    edit.setAttribute('data-m3-act', 'nav-edit');
    edit.innerHTML = '<span class="material-symbols-rounded" aria-hidden="true">edit</span><span>Customize navigation</span>';
    end.parentNode.insertBefore(edit, end.nextSibling);
    var rail = d.getElementById('m3-rail'), ritems = rail ? $$('a[data-m3-nav]', rail) : [];
    if (ritems.length) {
      var rend = d.createElement('div');
      rend.setAttribute('data-m3-nav-end', '');
      rend.hidden = true;
      ritems[ritems.length - 1].parentNode.insertBefore(rend, ritems[ritems.length - 1].nextSibling);
    }
  }
  function layoutPlan(L) {
    var known = {}, used = {}, out = [];
    navBase.forEach(function (b) { b.items.forEach(function (p) { known[p] = b.id; }); });
    (L && Array.isArray(L.groups) ? L.groups : []).forEach(function (g) {
      if (!g || typeof g.id !== 'string' || out.some(function (o) { return o.id === g.id; })) return;
      var base = navBase.filter(function (b) { return b.id === g.id; })[0];
      if (!base && !/^c[a-z0-9]{1,15}$/.test(g.id)) return;
      var items = [];
      (Array.isArray(g.items) ? g.items : []).forEach(function (p) { if (typeof p === 'string' && known[p] && !used[p]) { used[p] = 1; items.push(p); } });
      out.push({ id: g.id, name: typeof g.name === 'string' ? g.name.trim().slice(0, 40) : '', custom: !base, label: base ? base.label : '', items: items });
    });
    navBase.forEach(function (b) {
      var o = out.filter(function (x) { return x.id === b.id; })[0];
      if (!o) { o = { id: b.id, name: '', custom: false, label: b.label, items: [] }; out.push(o); }
      b.items.forEach(function (p) { if (!used[p]) { used[p] = 1; o.items.push(p); } });
    });
    return out;
  }
  function applyNav(L) {
    var dr = d.getElementById('m3-drawer');
    if (!dr || !navBase) return;
    var end = $('[data-m3-nav-end]', dr), plan = layoutPlan(L), hidden = {}, pins = L && L.rail && typeof L.rail === 'object' ? L.rail : {};
    (L && Array.isArray(L.hidden) ? L.hidden : []).forEach(function (p) { hidden[p] = 1; });
    var itemsD = {};
    $$('a[data-m3-nav]', dr).forEach(function (a) { itemsD[a.getAttribute('data-m3-nav')] = a; });
    var keep = {};
    plan.forEach(function (g) {
      var el = $('[data-m3-group="' + cssEsc(g.id) + '"]', dr);
      if (!el) el = groupShell(g.id, g.name || 'Category', true);
      keep[g.id] = 1;
      var lbl = el.querySelector('.m3-nav-glbl');
      if (g.name) { lbl.textContent = g.name; lbl.setAttribute('data-i18n-skip', ''); }
      else if (lbl.hasAttribute('data-i18n-skip')) { lbl.removeAttribute('data-i18n-skip'); lbl.textContent = lbl.getAttribute('data-m3-glabel') || g.label; }
      var inner = el.querySelector('.m3-nav-ginner'), shown = 0;
      g.items.forEach(function (p) {
        var a = itemsD[p];
        if (!a) return;
        inner.appendChild(a);
        if (hidden[p]) a.setAttribute('data-m3-hide', ''); else { a.removeAttribute('data-m3-hide'); shown++; }
      });
      if (shown) el.removeAttribute('data-m3-hide'); else el.setAttribute('data-m3-hide', '');
      dr.insertBefore(el, end);
    });
    $$('[data-m3-group]', dr).forEach(function (g) { if (!keep[g.getAttribute('data-m3-group')]) g.remove(); });
    var rail = d.getElementById('m3-rail'), rend = rail && $('[data-m3-nav-end]', rail);
    if (rend) {
      var itemsR = {};
      $$('a[data-m3-nav]', rail).forEach(function (a) { itemsR[a.getAttribute('data-m3-nav')] = a; });
      plan.forEach(function (g) {
        g.items.forEach(function (p) {
          var r = itemsR[p];
          if (!r) return;
          rail.insertBefore(r, rend);
          if (hidden[p]) r.setAttribute('data-m3-hide', ''); else r.removeAttribute('data-m3-hide');
          if (pins[p] === 1 || pins[p] === 0) r.setAttribute('data-m3-pin', String(pins[p])); else r.removeAttribute('data-m3-pin');
        });
      });
    }
    applyFold();
  }
  function applyFold() {
    var f = foldState();
    $$('#m3-drawer [data-m3-group]').forEach(function (g) {
      var folded = !!f[g.getAttribute('data-m3-group')], body = g.querySelector('.m3-nav-gbody'), btn = g.querySelector('[data-m3-fold]');
      if (folded) { g.setAttribute('data-m3-folded', ''); if (body) body.setAttribute('inert', ''); }
      else { g.removeAttribute('data-m3-folded'); if (body) body.removeAttribute('inert'); }
      if (btn) btn.setAttribute('aria-expanded', folded ? 'false' : 'true');
      g.classList.toggle('has-active', !!g.querySelector('.is-active'));
    });
  }
  m3.toggleNavGroup = function (id, force) {
    var f = foldState(), folded = typeof force === 'boolean' ? force : !f[id];
    if (folded) f[id] = 1; else delete f[id];
    store(foldKey(), Object.keys(f).length ? JSON.stringify(f) : null);
    applyFold();
  };
  function navInit() {
    navPrepare();
    if (!navBase) return;
    applyNav(readLayout());
  }
  m3.navLayout = function () { return readLayout(); };
  m3.setNavLayout = function (L, local) {
    var json = L ? JSON.stringify(L) : '';
    if (json.length > 8000) { m3.toast('This navigation layout is too large to save.', { error: true }); return Promise.resolve(false); }
    store(navKey(), json || null);
    applyNav(L);
    return local ? Promise.resolve(true) : savePrefs({ nav: json });
  };
  function navFromServer(j) {
    if (!j || !navBase) return;
    var cur = store(navKey()) || '', srv = typeof j.nav === 'string' ? j.nav : '';
    if (srv === cur) return;
    var L = null;
    try { L = srv ? JSON.parse(srv) : null; } catch (_) { L = null; }
    store(navKey(), L ? srv : null);
    applyNav(L);
  }

  /* ---------- "Customize navigation" editor ---------- */
  var navEd = null;
  function openNavEditor() {
    if (!navBase || navEd) return;
    closePrefs(false);
    if (isMobile()) m3.toggleNav(false);
    var L = readLayout() || {}, known = {};
    navBase.forEach(function (b) { b.items.forEach(function (p) { known[p] = navItemInfo(p); }); });
    var draft = {
      groups: layoutPlan(L).map(function (g) { return { id: g.id, name: g.name, custom: g.custom, label: g.label, items: g.items.slice() }; }),
      hidden: (Array.isArray(L.hidden) ? L.hidden : []).filter(function (p) { return known[p]; }),
      rail: {}
    };
    if (L.rail && typeof L.rail === 'object') Object.keys(L.rail).forEach(function (p) { if (known[p] && (L.rail[p] === 0 || L.rail[p] === 1)) draft.rail[p] = L.rail[p]; });
    var root = host(), prev = d.activeElement;
    var scrim = d.createElement('div');
    scrim.className = 'm3-naved-scrim';
    var box = d.createElement('div');
    box.className = 'm3-naved';
    box.setAttribute('role', 'dialog');
    box.setAttribute('aria-modal', 'true');
    box.setAttribute('aria-labelledby', 'm3-naved-title');
    box.innerHTML = '<div class="m3-naved-head"><h2 id="m3-naved-title">Customize navigation</h2>'
      + '<p>Reorder entries, move them between categories, hide them or pin them to the collapsed rail. Only you see this layout.</p></div>'
      + '<div class="m3-naved-list" data-naved-list></div>'
      + '<div class="m3-naved-foot"><button type="button" class="m3-naved-tonal" data-ed="add"><span class="material-symbols-rounded" aria-hidden="true">create_new_folder</span>Add category</button>'
      + '<button type="button" class="m3-naved-text" data-ed="reset">Reset to default</button><span class="m3-naved-gap"></span>'
      + '<button type="button" class="m3-naved-text" data-ed="cancel">Cancel</button><button type="button" class="m3-naved-cta" data-ed="save">Save</button></div>';
    root.appendChild(scrim);
    root.appendChild(box);
    var list = box.querySelector('[data-naved-list]');
    function groupName(g) { return g.name || g.label || 'Category'; }
    function render(focusSel) {
      var h = '', isHidden = {};
      draft.hidden.forEach(function (p) { isHidden[p] = 1; });
      draft.groups.forEach(function (g, gi) {
        h += '<section class="m3-naved-g" data-g="' + esc(g.id) + '"><div class="m3-naved-gh">'
          + '<span class="material-symbols-rounded" aria-hidden="true">' + (g.custom ? 'folder' : 'folder_special') + '</span>'
          + '<input data-ed-name maxlength="40" value="' + esc(g.name) + '" placeholder="' + esc(g.label || 'Category name') + '" aria-label="Category name" data-i18n-skip>'
          + '<button type="button" class="m3-naved-ic" data-ed="gup" aria-label="Move category up"' + (gi === 0 ? ' disabled' : '') + '><span class="material-symbols-rounded">arrow_upward</span></button>'
          + '<button type="button" class="m3-naved-ic" data-ed="gdown" aria-label="Move category down"' + (gi === draft.groups.length - 1 ? ' disabled' : '') + '><span class="material-symbols-rounded">arrow_downward</span></button>'
          + (g.custom ? '<button type="button" class="m3-naved-ic m3-naved-danger" data-ed="gdel" aria-label="Delete category"><span class="material-symbols-rounded">delete</span></button>' : '')
          + '</div><ul>';
        if (!g.items.length) h += '<li class="m3-naved-empty">Empty. Use "Move to" on an entry to fill this category.</li>';
        g.items.forEach(function (p, i) {
          var info = known[p], hid = !!isHidden[p], pin = draft.rail[p] === 1 || (draft.rail[p] !== 0 && info.railDefault);
          h += '<li data-p="' + esc(p) + '"' + (hid ? ' class="is-hidden"' : '') + '><span class="material-symbols-rounded m3-naved-icon" aria-hidden="true">' + esc(info.icon) + '</span>'
            + '<span class="m3-naved-lbl">' + esc(info.label) + '</span>'
            + '<button type="button" class="m3-naved-ic" data-ed="up" aria-label="Move up"' + (i === 0 ? ' disabled' : '') + '><span class="material-symbols-rounded">keyboard_arrow_up</span></button>'
            + '<button type="button" class="m3-naved-ic" data-ed="down" aria-label="Move down"' + (i === g.items.length - 1 ? ' disabled' : '') + '><span class="material-symbols-rounded">keyboard_arrow_down</span></button>'
            + '<select data-ed-move aria-label="Move to category"><option value="" disabled selected>Move to</option>'
            + draft.groups.filter(function (o) { return o !== g; }).map(function (o) { return '<option value="' + esc(o.id) + '" data-i18n-skip>' + esc(groupName(o)) + '</option>'; }).join('')
            + '</select>'
            + '<button type="button" class="m3-naved-ic" data-ed="pin" aria-pressed="' + pin + '" aria-label="Show in the collapsed rail"' + (info.rail ? '' : ' disabled') + '><span class="material-symbols-rounded">' + (pin ? 'push_pin' : 'keep_off') + '</span></button>'
            + '<button type="button" class="m3-naved-ic" data-ed="hide" aria-pressed="' + hid + '" aria-label="Hide this entry"><span class="material-symbols-rounded">' + (hid ? 'visibility_off' : 'visibility') + '</span></button></li>';
        });
        h += '</ul></section>';
      });
      list.innerHTML = h;
      scanPseudo(list);
      if (focusSel) { var f = list.querySelector(focusSel); if (f && !f.disabled) { try { f.focus({ preventScroll: false }); } catch (_) { } } }
    }
    function findItem(p) {
      for (var i = 0; i < draft.groups.length; i++) { var j = draft.groups[i].items.indexOf(p); if (j >= 0) return [draft.groups[i], j]; }
      return null;
    }
    function baseGroupOf(p) { var b = navBase.filter(function (x) { return x.items.indexOf(p) >= 0; })[0]; return b ? b.id : draft.groups[0].id; }
    function close() {
      if (navEd !== box) return;
      navEd = null;
      d.removeEventListener('keydown', onKey, true);
      scrim.style.animation = 'm3fadeOut .19s forwards';
      box.style.animation = 'm3popOut .19s cubic-bezier(.3,0,1,1) forwards';
      setTimeout(function () { scrim.remove(); box.remove(); }, 190);
      if (prev && prev.focus && prev.isConnected) { try { prev.focus({ preventScroll: true }); } catch (_) { } }
    }
    function result() {
      var rail = {};
      Object.keys(draft.rail).forEach(function (p) { if (known[p] && (draft.rail[p] === 1) !== known[p].railDefault) rail[p] = draft.rail[p]; });
      return {
        v: 1,
        groups: draft.groups.map(function (g) { var o = { id: g.id, items: g.items.slice() }; if (g.name) o.name = g.name; return o; }),
        hidden: draft.hidden.slice(),
        rail: rail
      };
    }
    function onKey(e) {
      if (e.key === 'Escape') { e.preventDefault(); e.stopPropagation(); close(); return; }
      if (e.key === 'Tab') {
        var fs = $$('input,select,button', box).filter(function (x) { return !x.disabled && x.offsetParent !== null; });
        if (!fs.length) return;
        var first = fs[0], last = fs[fs.length - 1], cur = d.activeElement;
        if (!box.contains(cur)) { e.preventDefault(); first.focus(); }
        else if (e.shiftKey && cur === first) { e.preventDefault(); last.focus(); }
        else if (!e.shiftKey && cur === last) { e.preventDefault(); first.focus(); }
      }
    }
    box.addEventListener('input', function (e) {
      var t = e.target;
      if (!t.hasAttribute || !t.hasAttribute('data-ed-name')) return;
      var sec = t.closest('[data-g]'), g = draft.groups.filter(function (x) { return x.id === sec.getAttribute('data-g'); })[0];
      if (g) g.name = t.value.trim().slice(0, 40);
    });
    box.addEventListener('change', function (e) {
      var t = e.target;
      if (!t.hasAttribute || !t.hasAttribute('data-ed-move') || !t.value) return;
      var p = t.closest('[data-p]').getAttribute('data-p'), at = findItem(p), to = draft.groups.filter(function (x) { return x.id === t.value; })[0];
      if (!at || !to) return;
      at[0].items.splice(at[1], 1);
      to.items.push(p);
      render('[data-p="' + cssEsc(p) + '"] [data-ed-move]');
      m3.toast('Moved to ' + groupName(to) + '.');
    });
    box.addEventListener('click', function (e) {
      var b = e.target.closest ? e.target.closest('[data-ed]') : null;
      if (!b || b.disabled) return;
      var ed = b.getAttribute('data-ed'), li = b.closest('[data-p]'), sec = b.closest('[data-g]');
      var p = li ? li.getAttribute('data-p') : null, gid = sec ? sec.getAttribute('data-g') : null;
      var gi = -1;
      draft.groups.forEach(function (x, i) { if (x.id === gid) gi = i; });
      if (ed === 'cancel') { close(); return; }
      if (ed === 'save') {
        m3.setNavLayout(result()).then(function (ok) {
          m3.toast(ok ? 'Navigation saved.' : 'Saved in this browser only (the server did not take it).', { error: !ok });
        });
        close();
        return;
      }
      if (ed === 'reset') {
        m3.setNavLayout(null).then(function (ok) { m3.toast(ok ? 'Navigation reset to the default.' : 'Reset in this browser only.'); });
        close();
        return;
      }
      if (ed === 'add') {
        var id = 'c' + Date.now().toString(36).slice(-6) + Math.floor(Math.random() * 1296).toString(36);
        draft.groups.push({ id: id, name: window.__dashT ? window.__dashT('New category') : 'New category', custom: true, label: '', items: [] });
        render('[data-g="' + id + '"] [data-ed-name]');
        var inp = list.querySelector('[data-g="' + id + '"] [data-ed-name]');
        if (inp) inp.select();
        return;
      }
      if ((ed === 'gup' || ed === 'gdown') && gi >= 0) {
        var to = ed === 'gup' ? gi - 1 : gi + 1;
        if (to < 0 || to >= draft.groups.length) return;
        var g = draft.groups.splice(gi, 1)[0];
        draft.groups.splice(to, 0, g);
        render('[data-g="' + cssEsc(gid) + '"] [data-ed="' + ed + '"]');
        return;
      }
      if (ed === 'gdel' && gi >= 0) {
        var gone = draft.groups.splice(gi, 1)[0];
        gone.items.forEach(function (x) {
          var home = draft.groups.filter(function (o) { return o.id === baseGroupOf(x); })[0] || draft.groups[0];
          home.items.push(x);
        });
        render('[data-ed="add"]');
        if (!list.contains(d.activeElement)) { var add = box.querySelector('[data-ed="add"]'); if (add) add.focus(); }
        m3.toast('Category deleted. Its entries went back to their default category.');
        return;
      }
      if (!p) return;
      var at = findItem(p);
      if (!at) return;
      var sel = '[data-p="' + cssEsc(p) + '"] [data-ed="' + ed + '"]';
      if (ed === 'up' || ed === 'down') {
        var j = ed === 'up' ? at[1] - 1 : at[1] + 1;
        if (j < 0 || j >= at[0].items.length) return;
        at[0].items.splice(at[1], 1);
        at[0].items.splice(j, 0, p);
        render(sel);
      } else if (ed === 'hide') {
        var k = draft.hidden.indexOf(p);
        if (k >= 0) draft.hidden.splice(k, 1); else draft.hidden.push(p);
        render(sel);
      } else if (ed === 'pin') {
        var on = draft.rail[p] === 1 || (draft.rail[p] !== 0 && known[p].railDefault);
        draft.rail[p] = on ? 0 : 1;
        render(sel);
      }
    });
    scrim.addEventListener('click', close);
    d.addEventListener('keydown', onKey, true);
    navEd = box;
    render();
    var first = box.querySelector('[data-ed-name]');
    setTimeout(function () { try { (box.querySelector('[data-ed="save"]') || first).focus({ preventScroll: true }); } catch (_) { } }, 30);
  }
  m3.openNavEditor = openNavEditor;
  m3.themeFlip = function (e) {
    var next = m3.theme() === 'dark' ? 'light' : 'dark';
    /* On a page with its own theme the button flips that override (back to "auto" when it meets the global theme). */
    var flip = pageTheme() === 'auto' ? function () { setTheme(next); }
      : function () { m3.setPageTheme(next === globalTheme() ? 'auto' : next); };
    var x = e && e.clientX ? e.clientX : innerWidth - 60, y = e && e.clientY ? e.clientY : 40;
    if (!d.startViewTransition || RM()) { flip(); return; }
    try {
      var vt = d.startViewTransition(flip);
      vt.ready.then(function () {
        var R = Math.hypot(Math.max(x, innerWidth - x), Math.max(y, innerHeight - y));
        de.animate({ clipPath: ['circle(0px at ' + x + 'px ' + y + 'px)', 'circle(' + R + 'px at ' + x + 'px ' + y + 'px)'] },
          { duration: 720, easing: 'cubic-bezier(.2,0,0,1)', pseudoElement: '::view-transition-new(root)' });
      }).catch(function () { });
    } catch (_) { flip(); }
  };

  /* ---------- snackbar ---------- */
  var toastEl = null, toastT1 = 0, toastT2 = 0;
  function dropToast() { clearTimeout(toastT1); clearTimeout(toastT2); if (toastEl) { toastEl.remove(); toastEl = null; } }
  m3.toast = function (msg, opts) {
    if (msg == null || msg === '') return;
    var isErr = !!(opts && opts.error);
    clearTimeout(toastT1); clearTimeout(toastT2);
    if (!toastEl || !toastEl.isConnected || toastEl.getAttribute('data-out')) {
      if (toastEl) toastEl.remove();
      toastEl = d.createElement('div');
      toastEl.id = 'm3-toast';
      toastEl.setAttribute('role', 'status');
      toastEl.setAttribute('aria-live', 'polite');
      toastEl.style.cssText = 'position:absolute;left:50%;bottom:28px;transform:translateX(-50%);animation:m3snack .5s cubic-bezier(.38,1.21,.22,1);min-width:280px;max-width:min(560px,calc(100% - 48px));background:var(--inv);color:var(--oninv);border-radius:16px;padding:14px 8px 14px 18px;display:flex;align-items:center;gap:12px;box-shadow:0 6px 20px rgba(0,0,0,.3);z-index:50;box-sizing:border-box';
      toastEl.innerHTML = '<span style="flex:1;font-size:14px"></span><button type="button" aria-label="Dismiss" style="width:36px;height:36px;border-radius:18px;border:0;background:transparent;color:var(--oninv);display:grid;place-items:center;cursor:pointer;flex:none"><span class="material-symbols-rounded" style="font-size:20px">close</span></button>';
      toastEl.querySelector('button').addEventListener('click', dropToast);
      host().appendChild(toastEl);
    }
    toastEl.firstChild.textContent = String(msg);
    /* Failures use the error container colours and an assertive live region; successes stay neutral. */
    toastEl.setAttribute('role', isErr ? 'alert' : 'status');
    toastEl.setAttribute('aria-live', isErr ? 'assertive' : 'polite');
    toastEl.style.background = isErr ? 'var(--ec)' : 'var(--inv)';
    toastEl.style.color = isErr ? 'var(--oec)' : 'var(--oninv)';
    var tb = toastEl.querySelector('button'); if (tb) tb.style.color = isErr ? 'var(--oec)' : 'var(--oninv)';
    toastT1 = setTimeout(function () {
      if (!toastEl) return;
      toastEl.setAttribute('data-out', '1');
      toastEl.style.animation = 'm3snackOut .21s cubic-bezier(.3,0,1,1) forwards';
      toastT2 = setTimeout(function () { if (toastEl) { toastEl.remove(); toastEl = null; } }, 210);
    }, isErr ? 6200 : 3400);
  };
  window.showToast = function (msg) { m3.toast(msg); };

  /* ---------- dialog ---------- */
  var dlgClose = null;
  m3.ask = function (o) {
    o = o || {};
    return new Promise(function (resolve) {
      if (dlgClose) dlgClose(false, true);
      var danger = !!o.danger, root = host();
      var shapeBg = danger ? 'var(--ec)' : 'var(--sc2)', shapeFg = danger ? 'var(--oec)' : 'var(--osc2)';
      var ctaBg = danger ? 'var(--e)' : 'var(--p)', ctaFg = danger ? 'var(--oe)' : 'var(--op)';
      var scrim = d.createElement('div');
      scrim.style.cssText = 'position:absolute;inset:0;background:rgba(0,0,0,.45);z-index:60;animation:m3fade .25s ease-out';
      var wrap = d.createElement('div');
      wrap.style.cssText = 'position:absolute;inset:0;z-index:61;display:flex;align-items:center;justify-content:center;padding:24px;pointer-events:none';
      var fieldLabel = '<span style="position:absolute;top:-8px;left:12px;padding:0 4px;background:var(--sch);font-size:12px;line-height:16px;color:var(--onv)">' + esc(o.inputLabel || 'Reason') + '</span>';
      var field = o.input === 'line'
        ? '<label style="position:relative;display:block;align-self:stretch;margin-top:4px">' + fieldLabel + '<input data-m3-dlg-input maxlength="' + (o.maxLength || 255) + '" placeholder="' + esc(o.placeholder || '') + '" autocomplete="off" spellcheck="false" style="width:100%;box-sizing:border-box;height:56px;border-radius:12px;border:1px solid var(--ol);background:transparent;padding:0 16px;color:var(--on);font-family:inherit;font-size:16px;outline:none;display:block" style-focus="border:2px solid var(--p);padding:0 15px"></label>'
        : o.input ? '<label style="position:relative;display:block;align-self:stretch;margin-top:4px">' + fieldLabel + '<textarea data-m3-dlg-input maxlength="' + (o.maxLength || 500) + '" rows="' + (o.rows || 3) + '" placeholder="' + esc(o.placeholder || '') + '" style="width:100%;box-sizing:border-box;min-height:96px;border-radius:12px;border:1px solid var(--ol);background:transparent;padding:14px 16px;color:var(--on);font-family:inherit;font-size:15px;line-height:22px;outline:none;resize:vertical;display:block" style-focus="border:2px solid var(--p);padding:13px 15px"></textarea></label>' : '';
      wrap.innerHTML = '<div role="dialog" aria-modal="true" aria-labelledby="m3-dlg-title" style="pointer-events:auto;width:100%;max-width:420px;background:var(--sch);color:var(--on);border-radius:32px;padding:28px 24px 20px;display:flex;flex-direction:column;align-items:center;gap:16px;box-shadow:0 20px 60px rgba(0,0,0,.4);animation:m3pop .3s cubic-bezier(.05,.7,.1,1);box-sizing:border-box">'
        + '<div style="position:relative;width:64px;height:64px;flex:none"><svg width="64" height="64" viewBox="0 0 64 64" style="position:absolute;inset:0;animation:m3spin 14s linear infinite"><path d="' + m3.polar(9, .075, 64) + '" fill="' + shapeBg + '"></path></svg><span class="material-symbols-rounded" style="position:absolute;inset:0;display:grid;place-items:center;color:' + shapeFg + ';font-size:30px">' + esc(o.icon || 'help') + '</span></div>'
        + '<div id="m3-dlg-title" data-m3-dlg-title style="font-size:24px;line-height:32px;font-weight:650;font-variation-settings:\'wdth\' 112;text-align:center;overflow-wrap:anywhere"></div>'
        + (o.body ? '<div data-m3-dlg-body style="font-size:14px;line-height:20px;color:var(--onv);text-align:center;text-wrap:pretty;white-space:pre-line;overflow-wrap:anywhere"></div>' : '')
        + field
        + '<div style="display:flex;gap:8px;justify-content:flex-end;align-self:stretch;margin-top:8px">'
        + '<button type="button" data-m3-dlg-cancel style="height:48px;padding:0 20px;border:0;border-radius:24px;background:transparent;color:var(--p);font-size:15px;font-weight:600;cursor:pointer" style-hover="background:var(--schh)">' + esc(o.cancel || 'Cancel') + '</button>'
        + '<button type="button" data-m3-dlg-ok style="height:48px;padding:0 24px;border:0;border-radius:16px;background:' + ctaBg + ';color:' + ctaFg + ';font-size:15px;font-weight:600;cursor:pointer" style-hover="border-radius:24px">' + esc(o.cta || 'Confirm') + '</button>'
        + '</div></div>';
      wrap.querySelector('[data-m3-dlg-title]').textContent = o.title || 'Are you sure?';
      if (o.body) wrap.querySelector('[data-m3-dlg-body]').textContent = o.body;
      root.appendChild(scrim);
      root.appendChild(wrap);
      scanPseudo(wrap);
      var input = wrap.querySelector('[data-m3-dlg-input]'), ok = wrap.querySelector('[data-m3-dlg-ok]'), prev = d.activeElement;
      if (input && o.value != null) input.value = String(o.value);
      function close(val, immediate) {
        if (dlgClose !== close) return;
        dlgClose = null;
        d.removeEventListener('keydown', onKey, true);
        scrim.style.animation = 'm3fadeOut .19s forwards';
        wrap.firstChild.style.animation = 'm3popOut .19s cubic-bezier(.3,0,1,1) forwards';
        setTimeout(function () { scrim.remove(); wrap.remove(); }, immediate ? 0 : 190);
        if (!immediate && prev && prev.focus && prev.isConnected) { try { prev.focus({ preventScroll: true }); } catch (_) { } }
        resolve(val);
      }
      dlgClose = close;
      function confirmNow() {
        if (input) { var v = input.value.trim(); if (!v) { input.focus(); return; } close(v); }
        else close(true);
      }
      function onKey(e) {
        if (e.key === 'Escape') { e.preventDefault(); e.stopPropagation(); close(false); }
        else if (e.key === 'Enter' && input && (e.ctrlKey || e.metaKey || input.tagName === 'INPUT')) { e.preventDefault(); confirmNow(); }
        else if (e.key === 'Tab') {
          /* focus trap: Tab / Shift+Tab cycle through the dialog controls only */
          var fs = $$('input,textarea,button', wrap).filter(function (x) { return !x.disabled && x.offsetParent !== null; });
          if (!fs.length) return;
          var first = fs[0], last = fs[fs.length - 1], cur = d.activeElement;
          if (!wrap.contains(cur)) { e.preventDefault(); first.focus(); }
          else if (e.shiftKey && cur === first) { e.preventDefault(); last.focus(); }
          else if (!e.shiftKey && cur === last) { e.preventDefault(); first.focus(); }
        }
      }
      d.addEventListener('keydown', onKey, true);
      scrim.addEventListener('click', function () { close(false); });
      wrap.querySelector('[data-m3-dlg-cancel]').addEventListener('click', function () { close(false); });
      ok.addEventListener('click', confirmNow);
      setTimeout(function () {
        try {
          (input || (danger ? wrap.querySelector('[data-m3-dlg-cancel]') : ok)).focus({ preventScroll: true });
          if (input && input.tagName === 'INPUT' && o.selectBase) { var dot = input.value.lastIndexOf('.'); input.setSelectionRange(0, dot > 0 ? dot : input.value.length); }
        } catch (_) { }
      }, 30);
    });
  };
  window.dashRequestActionReason = function (message) {
    return m3.ask({
      icon: 'policy', title: 'Why is this action necessary?', body: message || 'An operator reason is required by policy.',
      input: true, inputLabel: 'Operator reason', placeholder: 'Describe the operational need and expected outcome', cta: 'Continue'
    }).then(function (v) { return typeof v === 'string' ? v : null; });
  };

  /* ---------- confirmations: data-confirm-* and legacy confirm() handlers ---------- */
  function specFrom(el) {
    if (!el || !el.getAttribute) return null;
    var t = el.getAttribute('data-confirm');
    if (t == null) return null;
    return {
      title: t, body: el.getAttribute('data-confirm-body') || '', cta: el.getAttribute('data-confirm-cta') || 'Confirm',
      icon: el.getAttribute('data-confirm-icon') || 'help', danger: el.hasAttribute('data-confirm-danger')
    };
  }
  var CONFIRM_RULES = [
    [/delete|remove|wipe|purge|erase/, 'delete', 'Delete', true], [/\bban\b/, 'block', 'Ban', true],
    [/\bkick\b/, 'logout', 'Kick', false], [/\bstop\b|shut ?down/, 'power_settings_new', 'Stop', true],
    [/restart/, 'restart_alt', 'Restart', false], [/restore|roll ?back/, 'settings_backup_restore', 'Restore', true],
    [/revoke/, 'key_off', 'Revoke', true], [/reset|regenerat/, 'restart_alt', 'Continue', true],
    [/disable/, 'toggle_off', 'Disable', false], [/install|update|download/, 'download', 'Continue', false]
  ];
  function deriveSpec(msg) {
    var m = String(msg || '').trim(), low = m.toLowerCase(), icon = 'help', cta = 'Confirm', danger = false;
    for (var i = 0; i < CONFIRM_RULES.length; i++) {
      if (CONFIRM_RULES[i][0].test(low)) { icon = CONFIRM_RULES[i][1]; cta = CONFIRM_RULES[i][2]; danger = CONFIRM_RULES[i][3]; break; }
    }
    var title = m, body = '';
    if (m.length > 64) { title = 'Please confirm'; body = m; }
    return { icon: icon, title: title || 'Are you sure?', body: body, cta: cta, danger: danger };
  }
  var bypass = false;
  function stubConfirm(fn) {
    var msg = null, oc = window.confirm;
    window.confirm = function (x) { msg = String(x == null ? '' : x); return false; };
    try { fn(); } catch (_) { } finally { window.confirm = oc; }
    return msg;
  }
  function withConfirmTrue(fn) {
    bypass = true;
    var oc = window.confirm;
    window.confirm = function () { return true; };
    try { fn(); } finally { window.confirm = oc; bypass = false; }
  }
  d.addEventListener('submit', function (e) {
    if (bypass) return;
    var f = e.target;
    if (!f || f.nodeName !== 'FORM') return;
    var sub = e.submitter || null;
    var av = f.querySelector('input[name="action"]');
    var method = (f.getAttribute('method') || 'get').toLowerCase();
    if (method === 'post' && av && /^(restart|stop)$/i.test(av.value) && !f.hasAttribute('data-m3-full')) {
      e.preventDefault();
      e.stopImmediatePropagation();
      if (av.value.toLowerCase() === 'stop') m3.stop(); else m3.restart();
      return;
    }
    var spec = specFrom(sub) || specFrom(f);
    var inline = f.getAttribute('onsubmit') || '';
    if (!spec && !/confirm\s*\(/.test(inline)) return;
    e.preventDefault();
    e.stopImmediatePropagation();
    var go = function () {
      withConfirmTrue(function () {
        if (f.requestSubmit) f.requestSubmit(sub && sub.form === f ? sub : undefined); else f.submit();
      });
    };
    if (!spec) {
      var msg = stubConfirm(function () { if (f.onsubmit) f.onsubmit.call(f, e); });
      if (msg === null) { go(); return; }
      spec = deriveSpec(msg);
    }
    m3.ask(spec).then(function (ok) { if (ok) go(); });
  }, true);
  d.addEventListener('click', function (e) {
    if (bypass || e.button !== 0) return;
    var el = e.target && e.target.closest ? e.target.closest('[onclick*="confirm("],a[data-confirm],button[type="button"][data-confirm]') : null;
    if (!el) return;
    e.preventDefault();
    e.stopImmediatePropagation();
    var spec = specFrom(el);
    var run = function () { withConfirmTrue(function () { el.click(); }); };
    if (!spec) {
      var msg = stubConfirm(function () { if (el.onclick) el.onclick.call(el, e); });
      if (msg === null) { run(); return; }
      spec = deriveSpec(msg);
    }
    m3.ask(spec).then(function (ok) { if (ok) run(); });
  }, true);

  /* Switches flip immediately (design spring) while their form round-trips to the server. */
  d.addEventListener('click', function (e) {
    var sw = e.target && e.target.closest ? e.target.closest('.m3-switch') : null;
    if (!sw || sw.disabled || sw.hasAttribute('data-m3-manual')) return;
    var on = !sw.classList.contains('is-on');
    sw.classList.toggle('is-on', on);
    sw.setAttribute('aria-checked', String(on));
    /* data-m3-checkbox: the switch mirrors a hidden checkbox (the preceding sibling or #id) of a regular form. */
    if (sw.hasAttribute('data-m3-checkbox')) {
      var ref = sw.getAttribute('data-m3-checkbox'), box = ref ? d.getElementById(ref) : sw.previousElementSibling;
      if (box && box.type === 'checkbox') { box.checked = on; box.dispatchEvent(new Event('change', { bubbles: true })); }
    }
  });

  /* ---------- busy buttons ---------- */
  m3.busy = function (btn, on, orig) {
    if (!btn) return;
    if (on) {
      if (btn.__m3busy != null) return;
      btn.__m3busy = orig != null ? orig : btn.innerHTML;
      var r = btn.getBoundingClientRect();
      btn.style.minWidth = r.width + 'px';
      btn.disabled = true;
      var sz = Math.max(18, Math.min(28, Math.round(r.height * .5)));
      btn.innerHTML = '<m3-loader size="' + sz + '" color="currentColor"></m3-loader>';
      btn.setAttribute('aria-busy', 'true');
    } else {
      if (btn.__m3busy == null) return;
      btn.innerHTML = btn.__m3busy;
      btn.__m3busy = null;
      btn.disabled = false;
      btn.style.minWidth = '';
      btn.removeAttribute('aria-busy');
    }
  };

  /* ---------- page-scoped listeners ---------- */
  var pageCleanups = [], pageListeners = [];
  function pageOn(type, fn, target) {
    target = target || d;
    target.addEventListener(type, fn);
    pageListeners.push([target, type, fn]);
  }
  m3.pageOn = pageOn;
  m3.onLeave = function (fn) { pageCleanups.push(fn); };
  m3.every = function (fn, ms) { var id = setInterval(fn, ms); pageCleanups.push(function () { clearInterval(id); }); return id; };
  function leavePage() {
    m3.leaveGuard = null;
    pageCleanups.splice(0).forEach(function (f) { try { f(); } catch (_) { } });
    pageListeners.splice(0).forEach(function (x) { x[0].removeEventListener(x[1], x[2]); });
    ['_dashStatsTimer', '_dashPageTimer', '_dashPageTimer2'].forEach(function (k) { if (window[k]) { clearInterval(window[k]); window[k] = null; } });
    if (window.dashPageAbortController) { try { window.dashPageAbortController.abort(); } catch (_) { } window.dashPageAbortController = null; }
  }

  /* ---------- server actions ---------- */
  function msgOf(u) { try { return new URL(u, location.href).searchParams.get('msg'); } catch (_) { return null; } }
  /* The server appends "&err=1" to a redirect that carries a failure message (e.g. a failed backup). */
  function errOf(u) { try { return new URL(u, location.href).searchParams.get('err') === '1'; } catch (_) { return false; } }
  m3.post = function (params) {
    var body = params instanceof URLSearchParams ? params : new URLSearchParams(params);
    var req = {
      method: 'POST', credentials: 'same-origin', cache: 'no-store', body: body.toString(),
      headers: { 'Content-Type': 'application/x-www-form-urlencoded', 'X-Requested-With': 'dash-mutation' }
    };
    function finish(resp) {
      var u = resp.url || '';
      return resp.text().then(function (html) { return { ok: resp.ok, status: resp.status, url: u, html: html, msg: msgOf(u), err: errOf(u), navigate: resp.headers.get('X-Dash-Navigate') || '' }; });
    }
    return fetch('/action', req).then(function (resp) {
      if (resp.status === 428 && resp.headers.get('X-Dash-Reason-Required') === '1') {
        return resp.text().then(function (t) { return window.dashRequestActionReason(t); }).then(function (reason) {
          if (!reason) return { ok: false, cancelled: true };
          body.set('reason',reason);
          req.body = body.toString();
          return fetch('/action', req).then(finish);
        });
      }
      return finish(resp);
    });
  };

  /* ---------- live server status ---------- */
  var serverState = 'online', lastStats = null, failCount = 0, watchTimer = 0, sawDown = false, restartAt = 0;
  function setServerState(s) {
    if (serverState === s) return;
    serverState = s;
    de.setAttribute('data-m3-server', s);
    renderChip();
    fire('m3:server', s);
  }
  m3.serverState = function () { return serverState; };
  m3.stats = function () { return lastStats; };
  function normStats(j) {
    return {
      tps: +j.tps || 0, mspt: +j.mspt || 0,
      ramUsed: +(j.ram_used != null ? j.ram_used : j.ramUsed) || 0, ramMax: +(j.ram_max != null ? j.ram_max : j.ramMax) || 1,
      cpu: +(j.cpu_percent != null ? j.cpu_percent : j.cpuPercent) || 0,
      uptime: j.uptime || '', uptimeSec: j.uptime_seconds != null ? +j.uptime_seconds : null,
      players: j.online_players != null ? +j.online_players : null, maxPlayers: j.max_players != null ? +j.max_players : null,
      chunks: { ow: +j.overworld_chunks || 0, nether: +j.nether_chunks || 0, end: +j.end_chunks || 0 },
      at: Date.now(), raw: j
    };
  }
  m3.uptimeSec = function () {
    if (!lastStats || lastStats.uptimeSec == null) return null;
    return lastStats.uptimeSec + Math.floor((Date.now() - lastStats.at) / 1000);
  };
  function renderChip() {
    var chips = $$('[data-m3-chip]');
    if (!chips.length) return;
    var bg, fg, dot, text, st = lastStats;
    if (serverState === 'online') {
      bg = 'var(--okc)'; fg = 'var(--onokc)'; dot = 'var(--ok)';
      if (st) {
        var up = m3.uptimeSec(), upTxt = up == null ? st.uptime : (Math.floor(up / 86400) + 'd ' + Math.floor(up % 86400 / 3600) + 'h');
        text = 'TPS ' + st.tps.toFixed(1) + ' · RAM ' + Math.round(st.ramUsed / st.ramMax * 100) + '% · Up ' + upTxt;
      } else text = 'Connecting…';
      /* Autopilot: an open finding tints the pill like "starting" does, so it is noticed on every page. */
      if (ap.on && ap.issues > 0 && ap.mode !== 'OFF') {
        bg = 'var(--warnc)'; fg = 'var(--onwarnc)'; dot = 'var(--warn)';
        text += ' · ' + (ap.issues === 1 ? '1 issue' : ap.issues + ' issues');
      }
    } else if (serverState === 'restarting') { bg = 'var(--warnc)'; fg = 'var(--onwarnc)'; dot = 'var(--warn)'; text = 'Server starting…'; }
    else { bg = 'var(--ec)'; fg = 'var(--oec)'; dot = 'var(--e)'; text = 'Server offline'; }
    chips.forEach(function (chip) {
      chip.style.background = bg;
      chip.style.color = fg;
      var dt = chip.querySelector('[data-m3-chip-dot]'), tx = chip.querySelector('[data-m3-chip-text]');
      if (dt) dt.style.background = dot;
      if (tx) tx.textContent = text;
      if (ap.on && ap.headline) { chip.title = 'Autopilot: ' + ap.headline; chip.setAttribute('data-ap-title', '1'); }
      else if (chip.hasAttribute('data-ap-title')) { chip.removeAttribute('title'); chip.removeAttribute('data-ap-title'); }
    });
  }
  /* ---------- Autopilot presence: navigation badge, status pill tint, shared state for the pages ---------- */
  var ap = { on: false, issues: 0, badge: 0, mode: '', headline: '' }, apAt = 0;
  function apRead() {
    var root = $('#m3-root');
    if (!root || root.getAttribute('data-m3-ap') !== '1') { ap.on = false; return; }
    ap.on = true;
    ap.issues = parseInt(root.getAttribute('data-m3-ap-issues'), 10) || 0;
    ap.badge = parseInt(root.getAttribute('data-m3-ap-badge'), 10) || 0;
    ap.mode = root.getAttribute('data-m3-ap-mode') || '';
    ap.headline = root.getAttribute('data-m3-ap-headline') || '';
  }
  function apBadges() {
    $$('[data-m3-nav="/intelligence"]').forEach(function (a) {
      var host = a.querySelector('.m3-ind') || a, b = a.querySelector('.m3-ap-badge');
      if (!ap.on || ap.badge <= 0) { if (b) b.remove(); a.removeAttribute('data-ap-count'); return; }
      if (!b) { b = d.createElement('span'); b.className = 'm3-ap-badge'; host.appendChild(b); }
      b.setAttribute('role', 'img');
      b.setAttribute('aria-label', ap.badge === 1 ? '1 Autopilot item needs attention' : ap.badge + ' Autopilot items need attention');
      b.textContent = ap.badge > 9 ? '9+' : String(ap.badge);
      a.setAttribute('data-ap-count', String(ap.badge));
    });
  }
  /* Pages that show the live Autopilot view hand every fresh /api/autopilot answer over; others poll the brief form. */
  m3.autopilotApply = function (j) {
    if (!j || j.ok === false || !j.status) return;
    var root = $('#m3-root');
    ap.on = true; apAt = Date.now();
    ap.issues = +j.status.issues || 0; ap.badge = +j.status.badge || 0;
    ap.mode = j.status.mode || ''; ap.headline = j.status.headline || '';
    if (root) {
      root.setAttribute('data-m3-ap', '1');
      root.setAttribute('data-m3-ap-issues', String(ap.issues));
      root.setAttribute('data-m3-ap-badge', String(ap.badge));
      root.setAttribute('data-m3-ap-mode', ap.mode);
      root.setAttribute('data-m3-ap-headline', ap.headline);
    }
    apBadges(); renderChip();
    fire('m3:autopilot', j);
  };
  m3.autopilot = function () { return { on: ap.on, issues: ap.issues, badge: ap.badge, mode: ap.mode, headline: ap.headline }; };
  function pollAutopilot() {
    var root = $('#m3-root');
    if (!root || root.getAttribute('data-m3-ap') !== '1' || (d.hidden && apAt) || Date.now() - apAt < 20000) return;
    fetch(url('/api/autopilot?brief=1'), { cache: 'no-store', credentials: 'same-origin' }).then(function (r) {
      if (r.status === 401 || r.status === 403 || r.redirected || !r.ok) return null;
      return r.json();
    }).then(function (j) { if (j) m3.autopilotApply(j); }).catch(function () { });
  }
  function pollStats() {
    var root = $('#m3-root');
    if (!root || root.getAttribute('data-m3-stats') !== '1') return;
    if (d.hidden && lastStats) return;
    fetch('/api/stats', { cache: 'no-store', credentials: 'same-origin' }).then(function (r) {
      if (r.status === 401 || r.status === 403 || r.redirected) return null;
      if (!r.ok) throw new Error('stats ' + r.status);
      return r.json();
    }).then(function (j) {
      if (!j || j.error) return;
      failCount = 0;
      lastStats = normStats(j);
      if (serverState === 'offline' && !watchTimer) setServerState('online');
      renderChip();
      fire('m3:stats', lastStats);
    }).catch(function () {
      failCount++;
      if (failCount >= 3 && serverState === 'online') { setServerState('offline'); sawDown = true; startWatch(); }
    });
  }
  /* NeoDash fleet mode (#m3-root[data-m3-fleet="1"]): the header chip summarises every visible server. */
  var fleetLast = null;
  function fmtMb(mb) { mb = Number(mb) || 0; return mb >= 1024 ? (mb / 1024).toFixed(1) + ' GB' : Math.round(mb) + ' MB'; }
  function pollFleet() {
    var root = $('#m3-root');
    if (!root || root.getAttribute('data-m3-fleet') !== '1' || (d.hidden && fleetLast)) return;
    fetch('/api/fleet/summary', { cache: 'no-store', credentials: 'same-origin' }).then(function (r) {
      return r.ok && !r.redirected ? r.json() : null;
    }).then(function (j) {
      if (!j) return;
      fleetLast = j;
      var all = j.total > 0 && j.online === j.total, none = !j.online;
      var bg = !j.total ? 'var(--sch)' : none ? 'var(--ec)' : all ? 'var(--okc)' : 'var(--warnc)';
      var fg = !j.total ? 'var(--onv)' : none ? 'var(--oec)' : all ? 'var(--onokc)' : 'var(--onwarnc)';
      var dot = !j.total ? 'var(--ol)' : none ? 'var(--e)' : all ? 'var(--ok)' : 'var(--warn)';
      var text = !j.total ? 'No servers yet' : j.online + '/' + j.total + ' online' + (j.online ? ' · TPS ' + Number(j.tps || 0).toFixed(1) + ' · RAM ' + fmtMb(j.ramUsed) : '');
      $$('[data-m3-chip]').forEach(function (chip) {
        chip.style.background = bg; chip.style.color = fg;
        var dt = chip.querySelector('[data-m3-chip-dot]'), tx = chip.querySelector('[data-m3-chip-text]');
        if (dt) dt.style.background = dot;
        if (tx) tx.textContent = text;
      });
      fire('m3:fleet', j);
    }).catch(function () { });
  }
  m3.fleet = function () { return fleetLast; };

  m3.onStats = function (fn) {
    pageOn('m3:stats', function (e) { fn(e.detail); });
    if (lastStats) { try { fn(lastStats); } catch (_) { } }
  };
  /* Reverse proxies answer 502/503/504 while the server is down, so only a real panel response counts as "up". */
  /* Any answer from Dash itself means the server process is up: /api/ping wants the bridge secret, so a browser
     gets 401, and after a restart the session is gone anyway. Reverse proxies answer 502-504 (Cloudflare 52x)
     while the server is down, so only those, network errors and timeouts count as "down". */
  var GATEWAY_DOWN = { 502: 1, 503: 1, 504: 1, 520: 1, 521: 1, 522: 1, 523: 1, 524: 1, 530: 1 };
  function ping() {
    var ctl = window.AbortController ? new AbortController() : null;
    var t = ctl ? setTimeout(function () { ctl.abort(); }, 4000) : 0;
    return fetch('/api/ping', { cache: 'no-store', credentials: 'same-origin', signal: ctl ? ctl.signal : undefined }).then(function (r) {
      clearTimeout(t);
      if (!r.status || GATEWAY_DOWN[r.status]) throw new Error('down ' + r.status);
      return r;
    }, function (e) { clearTimeout(t); throw e; });
  }
  function rejection(r, fallback) {
    if (r && r.msg) return r.msg;
    var text = r && r.html ? String(r.html).replace(/<style[\s\S]*?<\/style>|<script[\s\S]*?<\/script>/gi, ' ').replace(/<[^>]+>/g, ' ').replace(/\s+/g, ' ').trim() : '';
    if (text && text.length < 160) return fallback + ' ' + text;
    return fallback;
  }
  function startWatch() {
    clearInterval(watchTimer);
    watchTimer = setInterval(function () {
      ping().then(function () {
        if (!sawDown) {
          if (serverState === 'restarting' && Date.now() - restartAt > 150000) {
            stopWatch(); setServerState('online');
            m3.toast('The server did not restart. Check the server console for details.');
          }
          return;
        }
        var was = serverState;
        stopWatch();
        failCount = 0;
        setServerState('online');
        m3.toast(was === 'restarting' ? 'Server is back online' : 'Server started');
        setTimeout(function () { m3.reload(); }, 900);
      }).catch(function () {
        sawDown = true;
        if (serverState === 'restarting' && Date.now() - restartAt > 240000) {
          setServerState('offline');
          m3.toast('The server stopped but did not come back. Start it from your host — Dash reconnects automatically.');
        }
      });
    }, 1500);
  }
  function stopWatch() { clearInterval(watchTimer); watchTimer = 0; }
  /* NeoDash (fleet mode) manages other servers: the panel itself stays up, so there is nothing to ping; the request
     must name the server of the current page. */
  function fleetMode() { var root = $('#m3-root'); return !!root && root.getAttribute('data-m3-fleet') === '1'; }
  function currentServerId() {
    var bar = $('[data-nd-server]');
    if (bar) return bar.getAttribute('data-nd-server');
    try { return new URL(location.href).searchParams.get('id') || ''; } catch (_) { return ''; }
  }
  function powerParams(action) {
    var p = { action: action };
    if (fleetMode()) { var id = currentServerId(); if (id) { p.server_id = id; p.id = id; } }
    return p;
  }
  function powerDone(what) {
    stopWatch(); setServerState('online');
    m3.toast(what + ' requested. The server list updates in a moment.');
    setTimeout(function () { m3.reload(); }, 3500);
  }
  function doRestart() {
    if (fleetMode() && !currentServerId()) { m3.toast('Open a server first, then restart it.'); return; }
    var fleet = fleetMode();
    if (!fleet) setServerState('restarting');
    sawDown = false;
    restartAt = Date.now();
    m3.post(powerParams('restart')).then(function (r) {
      if (r && r.navigate && /^https?:\/\//i.test(r.navigate)) { stopWatch(); setServerState('online'); m3.toast('Opening the restart confirmation of the linked NeoDash…'); setTimeout(function () { window.location.href = r.navigate; }, 400); return; }
      if (r && r.cancelled) { stopWatch(); setServerState('online'); return; }
      if (r && ((!r.ok && r.status >= 400) || r.msg)) {
        stopWatch(); setServerState('online');
        m3.toast(rejection(r, 'The restart request was rejected.'));
        return;
      }
      if (fleet) { powerDone('Restart'); return; }
      m3.toast('Restarting… Dash reconnects automatically.');
    }).catch(function () { sawDown = true; });
    if (!fleet) startWatch();
  }
  function doStop() {
    if (fleetMode()) {
      if (!currentServerId()) { m3.toast('Open a server first, then stop it.'); return; }
      m3.post(powerParams('stop')).then(function (r) {
        if (r && r.cancelled) return;
        if (r && ((!r.ok && r.status >= 400) || r.msg)) { m3.toast(rejection(r, 'The stop request was rejected.')); return; }
        powerDone('Stop');
      }).catch(function () { m3.toast('The stop request failed.'); });
      return;
    }
    m3.post({ action: 'stop' }).then(function (r) {
      if (r && r.cancelled) { stopWatch(); setServerState('online'); return; }
      if (r && ((!r.ok && r.status >= 400) || r.msg)) { stopWatch(); setServerState('online'); m3.toast(rejection(r, 'The stop request was rejected.')); return; }
      m3.toast('Server stopped');
    }).catch(function () { });
    sawDown = false;
    setServerState('offline');
    startWatch();
  }
  m3.restart = function () {
    if (serverState === 'offline') { m3.toast('Start the server from your host. Dash reconnects automatically.'); return; }
    if (serverState === 'restarting' && Date.now() - restartAt < 15000) return;
    var ask = function (note) {
      m3.ask({
        icon: 'restart_alt', title: 'Restart the server?',
        body: 'Players are disconnected, worlds are saved, and Dash reconnects automatically when the server is back.' + (note ? ' ' + note : ''),
        cta: 'Restart'
      }).then(function (ok) { if (ok) doRestart(); });
    };
    if (fleetMode()) { ask(''); return; }
    /* Without a restart script (spigot.yml) a Paper server only stops; say so instead of promising a restart. */
    fetch('/api/restart-info', { cache: 'no-store', credentials: 'same-origin' }).then(function (r) { return r.ok ? r.json() : null; })
      .then(function (j) { ask(j && j.mode === 'stop-only' ? 'Note: no restart script is configured (spigot.yml settings.restart-script), so the server will only stop. Start it again from your host, or run it under a wrapper that restarts it.' : ''); })
      .catch(function () { ask(''); });
  };
  m3.stop = function () {
    if (serverState !== 'online') return;
    var n = lastStats && lastStats.players != null ? lastStats.players : null;
    m3.ask({
      icon: 'power_settings_new', title: 'Stop the server?',
      body: (n == null ? 'Online players' : n + (n === 1 ? ' player' : ' players')) + ' will be disconnected. The server stays offline until it is started again from your host.',
      cta: 'Stop server', danger: true
    }).then(function (ok) { if (ok) doStop(); });
  };

  /* ---------- backups ---------- */
  var backingUp = false;
  m3.isBackingUp = function () { return backingUp; };
  m3.backup = function () {
    if (backingUp) return Promise.resolve(false);
    backingUp = true;
    fire('m3:backup', { running: true });
    var onSettings = m3.path() === '/settings';
    return m3.post({ action: 'backup_create', return_to: onSettings ? '/settings' : '/' }).then(function (r) {
      backingUp = false;
      var good = !!(r && r.ok && !r.err);
      fire('m3:backup', { running: false, ok: good, msg: r && r.msg });
      if (r && r.cancelled) return false;
      m3.toast((r && r.msg) || (good ? 'Backup created and verified' : 'Backup failed. Please try again.'), { error: !good });
      if (m3.path() === '/settings') m3.reload();
      return good;
    }).catch(function () {
      backingUp = false;
      fire('m3:backup', { running: false, ok: false });
      m3.toast('Backup failed. Please try again.', { error: true });
      return false;
    });
  };

  /* ---------- navigation rail / drawer ---------- */
  function navActive(p) {
    p = p || m3.path();
    var links = $$('[data-m3-nav]'), best = '';
    var fits = function (t) { return t === '/' ? p === '/' : (p === t || p.indexOf(t + '/') === 0 || (t === '/plugins' && p === '/plugin-browser')); };
    links.forEach(function (a) { var t = a.getAttribute('data-m3-nav'); if (fits(t) && t.length > best.length) best = t; });
    links.forEach(function (a) {
      var t = a.getAttribute('data-m3-nav');
      var on = fits(t) && best.indexOf(t) === 0;
      if (on && t !== best && best.indexOf(t + '/') === 0) on = false; // only the entry that fits best
      a.classList.toggle('is-active', on);
      if (on) a.setAttribute('aria-current', 'page'); else a.removeAttribute('aria-current');
    });
  }
  m3.navActive = navActive;
  /* The width spring and the rail/drawer crossfade live in CSS (#m3-nav); JS only adds a light item stagger. */
  m3.toggleNav = function (force) {
    var was = de.classList.contains('m3-nav-open');
    var open = typeof force === 'boolean' ? force : !was;
    if (open === was) return;
    if (open) { m3.toggleSearch(false); m3.toggleFab(false); }
    de.classList.toggle('m3-nav-open', open);
    if (!isMobile()) store('dash.m3.nav', open ? 'expanded' : 'collapsed');
    var fl = $('[data-m3-fab-list]');
    if (fl) fl.style.left = fabLeft();
    if (!open || RM()) return;
    $$('#m3-drawer > *').slice(0, 24).forEach(function (b, i) {
      if (b.animate) b.animate([{ opacity: 0, transform: 'translateX(-10px)' }, { opacity: 1, transform: 'none' }], { duration: 380, delay: 70 + i * 18, easing: STD, fill: 'backwards' });
    });
  };

  /* ---------- phone search overlay ---------- */
  m3.toggleSearch = function (force) {
    var was = de.classList.contains('m3-search-open');
    var open = typeof force === 'boolean' ? force : !was;
    if (open === was) return;
    de.classList.toggle('m3-search-open', open);
    var inp = $('#m3-search-input');
    if (open) { de.classList.remove('m3-nav-open'); if (inp) setTimeout(function () { inp.focus(); }, 30); }
    else if (inp && d.activeElement === inp) inp.blur();
  };

  /* ---------- quick actions (FAB) ---------- */
  var fabLayer = null;
  function fabLeft() { return isMobile() ? '16px' : (de.classList.contains('m3-nav-open') ? '292px' : '104px'); }
  m3.toggleFab = function (force) {
    var open = typeof force === 'boolean' ? force : !fabLayer;
    if (open === !!fabLayer) return;
    if (open && isMobile()) { de.classList.remove('m3-nav-open'); m3.toggleSearch(false); }
    $$('[data-m3-fab-icon]').forEach(function (ic) { ic.textContent = open ? 'close' : 'bolt'; ic.style.transform = 'rotate(' + (open ? '90deg' : '0deg') + ')'; });
    if (!open) { fabLayer.remove(); fabLayer = null; return; }
    var tpl = $('#m3-fab-tpl');
    if (!tpl) return;
    fabLayer = d.createElement('div');
    fabLayer.id = 'm3-fab-layer';
    fabLayer.innerHTML = '<div data-m3-fab-scrim style="position:absolute;inset:0;z-index:40;background:rgba(0,0,0,.12);animation:m3fade .25s"></div>'
      + '<div data-m3-fab-list style="position:absolute;left:' + fabLeft() + ';top:72px;z-index:41;display:flex;flex-direction:column;align-items:flex-start;gap:8px">' + tpl.innerHTML + '</div>';
    host().appendChild(fabLayer);
    scanPseudo(fabLayer);
    fabLayer.querySelector('[data-m3-fab-scrim]').addEventListener('click', function () { m3.toggleFab(false); });
  };
  function focusCmd() { var c = $('#m3-cmd'); if (c) { c.focus(); try { c.setSelectionRange(c.value.length, c.value.length); } catch (_) { } } }
  m3.focusCmd = focusCmd;
  function fabAction(act) {
    m3.toggleFab(false);
    if (act === 'run') m3.go('/console').then(function () { setTimeout(focusCmd, 350); });
    else if (act === 'broadcast') m3.go('/console').then(function () {
      setTimeout(function () { var c = $('#m3-cmd'); if (c) { c.value = 'say '; c.dispatchEvent(new Event('input', { bubbles: true })); } focusCmd(); }, 350);
    });
    else if (act === 'backup') { m3.backup(); m3.toast('Backup started'); }
    else if (act === 'restart') m3.restart();
    else if (act.indexOf('go:') === 0) m3.go(act.slice(3));
  }

  /* ---------- search ---------- */
  var sIdx = 0, sOpen = false, sBlurT = 0, sResults = [], sData = null;
  function searchData() {
    if (sData) return sData;
    var el = $('#m3-index');
    sData = { pages: [], players: [], plugins: [] };
    try { if (el) sData = JSON.parse(el.textContent); } catch (_) { }
    return sData;
  }
  function buildResults(q) {
    var D = searchData();
    var nav = (D.pages || []).map(function (p) { return { icon: p.icon, label: p.label, sub: 'Page', act: function () { m3.go(p.href); } }; });
    var pl = (D.players || []).map(function (p) {
      return { icon: 'person', label: p.name, sub: p.online ? 'Player · online' : 'Player · last seen ' + (p.last || 'unknown'), act: function () { m3.go('/players/' + encodeURIComponent(p.name) + '/profile'); } };
    });
    var pg = (D.plugins || []).map(function (p) {
      return { icon: 'extension', label: p.name, sub: (D.pluginWord || 'Plugin') + ' · v' + p.version, act: function () { m3.go('/plugins?q=' + encodeURIComponent(p.name)); } };
    });
    var sv = (D.servers || []).map(function (s) {
      return { icon: 'dns', label: s.name, sub: 'Server · ' + (s.online ? 'online' : 'offline'), act: function () { m3.go('/server?id=' + encodeURIComponent(s.id) + '&native=1'); } };
    });
    var cmd = [];
    if (D.canConsole) cmd.push({ icon: 'terminal', label: 'Run a command', sub: 'Action', act: function () { m3.go('/console').then(function () { setTimeout(focusCmd, 350); }); } });
    if (D.canBackup) cmd.push({ icon: 'backup', label: 'Backup now', sub: 'Action', act: function () { m3.go('/settings'); m3.backup(); } });
    cmd.push({ icon: 'contrast', label: 'Switch theme', sub: 'Action', act: function () { m3.themeFlip(); } });
    cmd.push({ icon: 'tune', label: 'Display options', sub: 'Action', act: function () { setTimeout(function () { m3.openPrefs(); }, 0); } });
    cmd.push({ icon: 'density_small', label: m3.density() === 'compact' ? 'Comfortable tables' : 'Compact tables', sub: 'Action', act: function () { m3.setDensity(m3.density() === 'compact' ? 'comfortable' : 'compact'); } });
    q = (q || '').trim().toLowerCase();
    if (!q) return nav.slice(0, 4).concat(cmd);
    return nav.concat(sv, pl, pg, cmd).filter(function (r) { return r.label.toLowerCase().indexOf(q) >= 0 || r.sub.toLowerCase().indexOf(q) >= 0; }).slice(0, 7);
  }
  function renderSearch() {
    var lbl = $('#m3-search'), pop = $('#m3-search-pop'), inp = $('#m3-search-input');
    if (!lbl || !pop || !inp) return;
    lbl.style.borderRadius = sOpen ? '24px 24px 8px 8px' : '24px';
    inp.setAttribute('aria-expanded', sOpen ? 'true' : 'false');
    if (!sOpen) { pop.hidden = true; pop.innerHTML = ''; inp.setAttribute('aria-activedescendant', ''); return; }
    var q = inp.value.trim();
    sResults = buildResults(q);
    var n = sResults.length, sI = n ? sIdx % n : 0;
    inp.setAttribute('aria-activedescendant', n ? 'm3-sr-' + sI : '');
    var html = '<div style="padding:8px 12px 4px;font-size:11px;font-weight:700;letter-spacing:.6px;color:var(--onv)">' + (q ? 'RESULTS' : 'JUMP TO') + '</div>';
    sResults.forEach(function (r, i) {
      var on = i === sI;
      html += '<button type="button" role="option" id="m3-sr-' + i + '" aria-selected="' + (on ? 'true' : 'false') + '" tabindex="-1" data-m3-sr="' + i + '" style="height:52px;border:0;border-radius:16px;background:' + (on ? 'var(--sc2)' : 'transparent') + ';color:' + (on ? 'var(--osc2)' : 'var(--on)') + ';display:flex;align-items:center;gap:12px;padding:0 12px;cursor:pointer;text-align:left;flex:none" style-hover="background:var(--schh)">'
        + '<span style="width:36px;height:36px;border-radius:12px;background:var(--bg);color:var(--p);display:grid;place-items:center;flex:none"><span class="material-symbols-rounded" style="font-size:20px">' + esc(r.icon) + '</span></span>'
        + '<span style="flex:1;min-width:0"><span style="display:block;font-weight:600;white-space:nowrap;overflow:hidden;text-overflow:ellipsis">' + esc(r.label) + '</span><span style="display:block;font-size:12px;line-height:16px;color:var(--onv)">' + esc(r.sub) + '</span></span>'
        + '<span class="material-symbols-rounded" style="font-size:18px;color:var(--onv)">north_west</span></button>';
    });
    if (!n) html += '<div style="padding:14px 12px 16px;color:var(--onv)">No matches for “' + esc(q) + '”</div>';
    pop.innerHTML = html;
    pop.hidden = false;
    scanPseudo(pop);
  }
  function runResult(i) {
    var r = sResults[i];
    var inp = $('#m3-search-input');
    sOpen = false;
    if (inp) { inp.value = ''; inp.blur(); }
    renderSearch();
    if (r) r.act();
  }
  function bindSearch() {
    var inp = $('#m3-search-input'), pop = $('#m3-search-pop');
    if (!inp || inp.__m3) return;
    inp.__m3 = 1;
    inp.setAttribute('role', 'combobox'); inp.setAttribute('aria-autocomplete', 'list'); inp.setAttribute('aria-expanded', 'false');
    if (pop) { pop.id = pop.id || 'm3-search-pop'; pop.setAttribute('role', 'listbox'); inp.setAttribute('aria-controls', pop.id); }
    inp.addEventListener('input', function () { sIdx = 0; sOpen = true; renderSearch(); });
    inp.addEventListener('focus', function () { clearTimeout(sBlurT); sOpen = true; renderSearch(); });
    inp.addEventListener('blur', function () { sBlurT = setTimeout(function () { sOpen = false; renderSearch(); if (isMobile()) m3.toggleSearch(false); }, 140); });
    inp.addEventListener('keydown', function (e) {
      var n = sResults.length, sI = n ? sIdx % n : 0;
      if (e.key === 'ArrowDown') { e.preventDefault(); sIdx = (sI + 1) % Math.max(1, n); renderSearch(); }
      else if (e.key === 'ArrowUp') { e.preventDefault(); sIdx = (sI - 1 + n) % Math.max(1, n); renderSearch(); }
      else if (e.key === 'Enter' && n) { e.preventDefault(); runResult(sI); }
      else if (e.key === 'Escape') { inp.blur(); }
    });
    if (pop) pop.addEventListener('mousedown', function (e) {
      var b = e.target.closest('[data-m3-sr]');
      if (!b) return;
      e.preventDefault();
      runResult(+b.getAttribute('data-m3-sr'));
    });
  }

  /* ---------- page entrance + routing indicator ---------- */
  function animPage() {
    var el = $('#dash-content');
    if (!el || RM()) return;
    var root = el.querySelector('[data-screen-label]') || el.querySelector('main') || el;
    var els = [], skip = { SCRIPT: 1, STYLE: 1, TEMPLATE: 1, LINK: 1 };
    Array.prototype.forEach.call(root.children, function (c) {
      if (skip[c.nodeName] || c.hidden) return;
      var cs = getComputedStyle(c);
      if (cs.display === 'none') return;
      if (c.children.length > 1 && (cs.display === 'flex' || cs.display === 'grid') && c.tagName === 'DIV') {
        Array.prototype.forEach.call(c.children, function (x) { if (!skip[x.nodeName]) els.push(x); });
      } else els.push(c);
    });
    /* Every element in (or just below) the viewport flies in; the stagger is capped so long grids (files, players)
       finish together instead of a few tiles still fading while later ones already sit there. */
    var limit = (window.innerHeight || 900) + 160, n = 0;
    els.slice(0, 240).forEach(function (x) {
      if (!x.animate) return;
      var r = x.getBoundingClientRect();
      if (r.top > limit) return;
      x.animate([{ opacity: 0, transform: 'translateY(28px) scale(.96)' }, { opacity: 1, transform: 'none' }],
        { duration: 560, delay: Math.min(n, 12) * 30, easing: EXP, fill: 'backwards' });
      n++;
    });
  }
  m3.animPage = animPage;
  function animTitle() {
    var t = $('#m3-title');
    if (t && t.animate && !RM()) t.animate([{ opacity: 0, transform: 'translateY(14px)' }, { opacity: 1, transform: 'none' }], { duration: 520, easing: EXP });
  }
  var routingEl = null, routingSince = 0, routingT = 0;
  function routing(on) {
    var surface = $('#m3-surface');
    clearTimeout(routingT);
    if (on) {
      routingSince = Date.now();
      if (routingEl || !surface) return;
      routingEl = d.createElement('div');
      routingEl.id = 'm3-routing';
      routingEl.innerHTML = '<m3-wave indeterminate="" height="10" stroke="4" amp="2" wavelength="14"></m3-wave>';
      surface.insertBefore(routingEl, surface.firstChild);
    } else {
      var left = Math.max(0, 700 - (Date.now() - routingSince));
      routingT = setTimeout(function () { if (routingEl) { routingEl.remove(); routingEl = null; } }, left);
    }
  }
  m3.routing = routing;

  /* ---------- SPA navigation ---------- */
  var navBusy = false;
  function runScripts(el) {
    var scripts = el.querySelectorAll('script');
    for (var i = 0; i < scripts.length; i++) {
      var o = scripts[i], type = (o.getAttribute('type') || '').toLowerCase();
      if (type && type !== 'text/javascript' && type !== 'module' && type !== 'application/javascript') continue;
      if (o.src) { var s = d.createElement('script'); s.src = o.src; o.parentNode.replaceChild(s, o); }
      else { try { (0, eval)(o.textContent); } catch (ex) { if (window.console) console.warn('[Dash]', ex); } o.remove(); }
    }
  }
  function msgToast(u) {
    var msg = msgOf(u || location.href);
    if (!msg) return;
    m3.toast(msg, { error: errOf(u || location.href) });
    try {
      var x = new URL(location.href);
      x.searchParams.delete('msg');
      x.searchParams.delete('err');
      history.replaceState(history.state, '', x.pathname + (x.search ? x.search : '') + x.hash);
    } catch (_) { }
  }
  /* A soft reload (form POST, m3.live, 30 s refresh) replaces the DOM; CSS entrance animations on the new nodes would
     blink the whole list. Jump finite animations to their end state instead. */
  function settle(root) {
    if (!root || !root.getAnimations) return;
    try {
      root.getAnimations({ subtree: true }).forEach(function (a) {
        var t = a.effect && a.effect.getComputedTiming && a.effect.getComputedTiming();
        if (t && isFinite(t.endTime) && a.constructor && a.constructor.name === 'CSSAnimation') a.finish();
      });
    } catch (_) { }
  }
  m3.settle = settle;
  /* Keyboard access for clickable rows: [data-m3-go] becomes a focusable link (Enter / Space opens it). */
  function enhance(root) {
    $$('[data-m3-go]:not([data-m3-kb])', root || d).forEach(function (n) {
      n.setAttribute('data-m3-kb', '1');
      if (!n.hasAttribute('tabindex')) n.setAttribute('tabindex', '0');
      if (!n.hasAttribute('role')) n.setAttribute('role', 'link');
    });
  }
  m3.enhance = enhance;
  /* One entrance for tab panels everywhere (350 ms, spatial spring); nothing happens for reduced motion. */
  m3.panelIn = function (el) {
    if (!el || !el.animate || RM()) return;
    el.animate([{ opacity: 0, transform: 'translateY(16px)' }, { opacity: 1, transform: 'none' }], { duration: 350, easing: EXP });
  };
  /* Tab lists: the selected tab is the only tab stop (roving tabindex); arrow keys / Home / End move and activate. */
  function syncTabs(root) {
    $$('[role="tablist"]', root || d).forEach(function (tl) {
      var tabs = $$('[role="tab"]', tl);
      if (!tabs.length) return;
      var sel = tabs.filter(function (t) { return t.getAttribute('aria-selected') === 'true'; })[0] || tabs[0];
      tabs.forEach(function (t) { t.setAttribute('tabindex', t === sel ? '0' : '-1'); });
    });
  }
  m3.syncTabs = syncTabs;
  d.addEventListener('keydown', function (e) {
    var tab = e.target && e.target.closest ? e.target.closest('[role="tab"]') : null;
    if (!tab || e.target !== tab || ['ArrowLeft', 'ArrowRight', 'Home', 'End'].indexOf(e.key) < 0) return;
    var tl = tab.closest('[role="tablist"]');
    if (!tl) return;
    var tabs = $$('[role="tab"]', tl).filter(function (t) { return t.offsetParent !== null; });
    var i = tabs.indexOf(tab), n = e.key === 'Home' ? 0 : e.key === 'End' ? tabs.length - 1 : (i + (e.key === 'ArrowRight' ? 1 : -1) + tabs.length) % tabs.length;
    e.preventDefault();
    tabs[n].focus();
    tabs[n].click();
    syncTabs(tl.parentNode);
  });
  d.addEventListener('click', function (e) {
    var tl = e.target && e.target.closest ? e.target.closest('[role="tablist"]') : null;
    if (tl) setTimeout(function () { syncTabs(tl.parentNode); }, 0);
  });
  d.addEventListener('keydown', function (e) {
    if ((e.key !== 'Enter' && e.key !== ' ') || e.target !== e.target.closest('[data-m3-go]')) return;
    var go = e.target.getAttribute('data-m3-go');
    if (!go) return;
    e.preventDefault();
    m3.go(go);
  });
  function swapFrom(doc, u, push, preserveScroll) {
    var el = $('#dash-content'), nc = doc.getElementById('dash-content');
    if (!el || !nc) return false;
    var oldRoute = de.getAttribute('data-m3-route') || '';
    var prior = el.scrollTop;
    leavePage();
    var hl = $('#m3-headline'), nhl = doc.getElementById('m3-headline');
    if (hl && nhl) hl.innerHTML = nhl.innerHTML;
    var route = doc.documentElement.getAttribute('data-m3-route') || '';
    de.setAttribute('data-m3-route', route);
    // Navigation and search index follow permission/feature changes without a full reload.
    var sig = function (root) { return Array.prototype.map.call(root.querySelectorAll('[data-m3-nav]'), function (a) { return a.getAttribute('data-m3-nav'); }).sort().join('|'); };
    var navChanged = ['m3-rail', 'm3-drawer', 'm3-bottom'].some(function (id) {
      var cur = d.getElementById(id), nxt = doc.getElementById(id);
      return cur && nxt && sig(cur) !== sig(nxt);
    });
    if (navChanged) {
      ['m3-rail', 'm3-drawer', 'm3-bottom'].forEach(function (id) {
        var cur = d.getElementById(id), nxt = doc.getElementById(id);
        if (cur && nxt) cur.innerHTML = nxt.innerHTML;
      });
      var drw = d.getElementById('m3-drawer');
      if (drw) drw.__m3prepared = 0;
      navInit();
      scanPseudo(d.getElementById('m3-nav') || d.body);
    }
    var idx = d.getElementById('m3-index'), nidx = doc.getElementById('m3-index');
    if (idx && nidx && idx.textContent !== nidx.textContent) { idx.textContent = nidx.textContent; sData = null; }
    el.innerHTML = nc.innerHTML;
    if (window.dashInitCustomSelects) window.dashInitCustomSelects(el);
    var full = new URL(u, location.href);
    navActive(appPath(full.pathname));
    el.style.scrollBehavior = 'auto';
    el.scrollTop = preserveScroll ? prior : 0;
    el.style.scrollBehavior = '';
    var tt = doc.querySelector('title');
    if (tt) d.title = tt.textContent;
    if (push === 'replace') history.replaceState(null, '', u);
    else if (push !== false) history.pushState(null, '', u);
    runScripts(el);
    m3.heads(el);
    enhance(el);
    if (!preserveScroll) animPage(); else settle(el);
    if (route !== oldRoute) animTitle();
    msgToast(u);
    fire('m3:page', { route: route, url: u });
    return true;
  }
  /* A page may set m3.leaveGuard = function () { return true when there is unsaved work; }. Navigating away then asks first. */
  function spaNav(u, push, preloadedHtml, preserveScroll) {
    if (navBusy) return Promise.resolve(false);
    if (push !== 'replace' && push !== false && typeof m3.leaveGuard === 'function' && m3.leaveGuard()) {
      return m3.ask({ icon: 'edit_off', title: 'Discard unsaved changes?', body: 'Your edits on this page have not been saved.', cta: 'Discard', danger: true }).then(function (ok) {
        if (!ok) return false;
        m3.leaveGuard = null;
        return spaNav(u, push, preloadedHtml, preserveScroll);
      });
    }
    var el = $('#dash-content');
    if (!el) { location.href = url(u); return Promise.resolve(false); }
    navBusy = true;
    de.setAttribute('data-dash-navigating', 'true');
    el.setAttribute('aria-busy', 'true');
    routing(true);
    m3.toggleFab(false);
    m3.toggleSearch(false);
    hideTip();
    if (isMobile()) m3.toggleNav(false);
    var request = typeof preloadedHtml === 'string' ? Promise.resolve({ html: preloadedHtml, u: u })
      : fetch(u, { credentials: 'same-origin', cache: 'no-store' }).then(function (r) {
        if (!r.ok) throw new Error(r.status);
        return r.text().then(function (h) { return { html: h, u: r.redirected ? r.url : u }; });
      });
    function done() { navBusy = false; el.removeAttribute('aria-busy'); de.removeAttribute('data-dash-navigating'); routing(false); }
    return request.then(function (res) {
      var doc = new DOMParser().parseFromString(res.html, 'text/html');
      var target = res.u;
      try { var tu = new URL(target, location.href); target = tu.pathname + tu.search + tu.hash; } catch (_) { }
      if (!doc.getElementById('dash-content')) { done(); location.href = target; return false; }
      var ok = swapFrom(doc, target, push, preserveScroll);
      done();
      if (!ok) location.href = target;
      return ok;
    }).catch(function () { done(); location.href = url(u); return false; });
  }
  m3.go = function (u, opts) {
    opts = opts || {};
    u = url(u);
    var cur = location.pathname + location.search;
    if (u === cur && !opts.force) { return Promise.resolve(true); }
    return spaNav(u, opts.replace ? 'replace' : true, null, false);
  };
  /* the hash (active tab of settings pages) survives a reload */
  m3.reload = function () { return spaNav(location.pathname + location.search + location.hash, 'replace', null, true); };
  window.dashNavigate = spaNav;
  window.dashAnimateContent = function () { animPage(); };
  window.dashMotion = { progress: function (on) { routing(!!on); }, busy: function (b, on, h) { m3.busy(b, on, h); }, swap: function (a, f) { a(); if (f) f(); return true; } };

  d.addEventListener('click', function (e) {
    if (e.defaultPrevented || e.button !== 0 || e.metaKey || e.ctrlKey || e.shiftKey || e.altKey) return;
    var t = e.target && e.target.closest ? e.target : null;
    if (!t) return;
    var act = t.closest('[data-m3-act]');
    if (act) {
      var a = act.getAttribute('data-m3-act');
      if (a === 'nav') { e.preventDefault(); m3.toggleNav(); return; }
      if (a === 'fab') { e.preventDefault(); m3.toggleFab(); return; }
      if (a === 'theme') { e.preventDefault(); m3.themeFlip(e); return; }
      if (a === 'prefs') { e.preventDefault(); m3.openPrefs(act); return; }
      if (a === 'nav-edit') { e.preventDefault(); openNavEditor(); return; }
      if (a === 'restart') { e.preventDefault(); m3.restart(); return; }
      if (a === 'stop') { e.preventDefault(); m3.stop(); return; }
      if (a === 'backup') { e.preventDefault(); m3.backup(); return; }
      if (a === 'nav-close') { e.preventDefault(); m3.toggleNav(false); m3.toggleSearch(false); return; }
      if (a === 'search') { e.preventDefault(); m3.toggleSearch(true); return; }
      if (a === 'search-close') { e.preventDefault(); m3.toggleSearch(false); return; }
      if (a.indexOf('fab:') === 0) { e.preventDefault(); fabAction(a.slice(4)); return; }
      if (a === 'toast') { e.preventDefault(); m3.toast(act.getAttribute('data-m3-msg')); return; }
    }
    var fold = t.closest('[data-m3-fold]');
    if (fold) { e.preventDefault(); var fg = fold.closest('[data-m3-group]'); if (fg) m3.toggleNavGroup(fg.getAttribute('data-m3-group')); return; }
    var go = t.closest('[data-m3-go]');
    if (go) {
      var inner = t.closest('a[href],button,input,select,textarea,label,form');
      if (!inner || inner === go || !go.contains(inner)) { e.preventDefault(); m3.go(go.getAttribute('data-m3-go')); return; }
    }
    var link = t.closest('a[href]');
    if (!link) return;
    var h = link.getAttribute('href');
    if (!h || h.charAt(0) !== '/' || h.charAt(1) === '/' || appPath(h.split('?')[0]).indexOf('/api/') === 0) return;
    if (link.hasAttribute('download') || (link.getAttribute('target') && link.getAttribute('target') !== '_self') || link.hasAttribute('data-m3-full')) return;
    e.preventDefault();
    var cur = location.pathname + location.search;
    if (h === cur) { var c = $('#dash-content'); if (c) c.scrollTo({ top: 0, behavior: 'smooth' }); return; }
    spaNav(h, true, null, link.hasAttribute('data-m3-soft'));
  });

  /* GET filter/search forms stay inside the app (no full reload, scroll kept). */
  d.addEventListener('submit', function (e) {
    if (e.defaultPrevented) return;
    var form = e.target;
    if (!form || form.nodeName !== 'FORM' || form.hasAttribute('data-m3-full')) return;
    var method = (form.getAttribute('method') || 'get').toLowerCase();
    if (method !== 'get') return;
    var action = form.getAttribute('action') || location.pathname;
    if (action.charAt(0) !== '/' || action.charAt(1) === '/' || appPath(action.split('?')[0]).indexOf('/api/') === 0) return;
    e.preventDefault();
    var params = new URLSearchParams();
    try { new FormData(form).forEach(function (v, k) { if (typeof v === 'string') params.append(k, v); }); } catch (_) { return; }
    if (e.submitter && e.submitter.name) params.append(e.submitter.name, e.submitter.value || '');
    var qs = params.toString();
    spaNav(action.split('?')[0] + (qs ? '?' + qs : ''), true, null, true);
  });
  window.addEventListener('popstate', function () { spaNav(location.pathname + location.search, false); });

  /* Copy buttons: <button data-m3-copy="text">. */
  d.addEventListener('click', function (e) {
    var c = e.target && e.target.closest ? e.target.closest('[data-m3-copy]') : null;
    if (!c) return;
    e.preventDefault();
    var text = c.getAttribute('data-m3-copy') || '';
    var done = function () { m3.toast('Copied'); };
    if (navigator.clipboard && navigator.clipboard.writeText) navigator.clipboard.writeText(text).then(done, function () { m3.toast(text); });
    else { var ta = d.createElement('textarea'); ta.value = text; d.body.appendChild(ta); ta.select(); try { d.execCommand('copy'); done(); } catch (_) { m3.toast(text); } ta.remove(); }
  });

  /* SPA form submissions (POST /action). Start/stop/restart and uploads keep full navigation. */
  d.addEventListener('submit', function (e) {
    if (e.defaultPrevented) return;
    var form = e.target;
    if (!form || form.nodeName !== 'FORM') return;
    var submitter = e.submitter || null;
    var method = ((submitter && submitter.getAttribute('formmethod')) || form.getAttribute('method') || 'get').toLowerCase();
    if (method !== 'post' || (submitter && submitter.hasAttribute('data-dash-full-submit')) || form.hasAttribute('data-m3-full')) return;
    var actionAttr = (submitter && submitter.getAttribute('formaction')) || form.getAttribute('action') || '';
    var fa = appPath(actionAttr.split('?')[0]);
    if (fa && fa !== '/action') return;
    if (form.querySelector('input[type="file"]')) return;
    var data;
    try { data = new FormData(form); if (submitter && submitter.name) data.append(submitter.name, submitter.value || ''); } catch (_) { return; }
    var actionValue = String(data.get('action') || '').toLowerCase();
    if (actionValue === 'restart') { e.preventDefault(); m3.restart(); return; }
    if (actionValue === 'stop') { e.preventDefault(); m3.stop(); return; }
    if (actionValue === 'start' || actionValue === 'logout' || actionValue === 'login') return;
    e.preventDefault();
    if (window._dashMutationPending) return;
    window._dashMutationPending = true;
    de.setAttribute('data-dash-mutation-pending', 'true');
    var btn = submitter || form.querySelector('button[type="submit"],button:not([type="button"]):not([type="reset"])');
    var toastMsg = (submitter && submitter.getAttribute('data-toast')) || form.getAttribute('data-toast');
    if (btn && !btn.hasAttribute('data-m3-nobusy')) m3.busy(btn, true);
    routing(true);
    var params = new URLSearchParams();
    data.forEach(function (v, k) { if (typeof v === 'string') params.append(k, v); });
    /* fetch() never sees the fragment of a redirect, so the active tab (#hash) of the page is carried over by hand */
    var keepPath = location.pathname, keepHash = location.hash;
    m3.post(params).then(function (r) {
      if (r.cancelled) return;
      if (!r.ok) throw new Error('HTTP ' + r.status);
      var finalUrl = r.url || location.href;
      try { var fu = new URL(finalUrl, location.href); finalUrl = fu.pathname + fu.search + (fu.hash || (fu.pathname === keepPath ? keepHash : '')); } catch (_) { }
      var hadMsg = !!r.msg;
      return spaNav(finalUrl, 'replace', r.html, true).then(function (navigated) {
        if (navigated === false) throw new Error('Navigation busy');
        if (!hadMsg && toastMsg) m3.toast(toastMsg);
      });
    }).catch(function () {
      m3.toast('Request failed. Please try again.');
    }).then(function () {
      window._dashMutationPending = false;
      de.removeAttribute('data-dash-mutation-pending');
      routing(false);
      if (btn && d.documentElement.contains(btn)) m3.busy(btn, false);
    });
  }, false);

  /* ---------- live server console (design console card) ---------- */
  function lvlColor(l) { return l === 'WARN' ? 'var(--warn)' : l === 'ERROR' || l === 'FATAL' ? 'var(--e)' : l === 'CMD' ? 'var(--t)' : 'var(--p)'; }
  function msgColor(l) { return l === 'WARN' ? 'var(--warn)' : l === 'ERROR' || l === 'FATAL' ? 'var(--e)' : l === 'CMD' ? 'var(--t)' : 'var(--on)'; }
  m3.console = function (el, opts) {
    opts = opts || {};
    if (!el) return null;
    var seq = 0, filter = opts.filter || 'all', max = opts.max || 200, gap = opts.gap || 12, stopped = false, polling = false, first = true;
    function matches(lvl) { return filter === 'all' || lvl === 'CMD' || lvl === filter || (filter === 'ERROR' && lvl === 'FATAL'); }
    function row(l) {
      var dv = d.createElement('div');
      dv.style.cssText = 'display:flex;gap:' + gap + 'px';
      dv.setAttribute('data-lvl', l.lvl);
      /* The level tag is a code, never translated (data-i18n-skip); min-width keeps ERROR/WARN aligned without ever overlapping the message. */
      dv.innerHTML = '<span style="color:var(--ol);flex:none">' + esc(l.t || '') + '</span><span data-i18n-skip translate="no" style="color:' + lvlColor(l.lvl) + ';flex:none;min-width:5.5ch;font-weight:500">' + esc(l.lvl === 'FATAL' ? 'ERROR' : l.lvl) + '</span><span style="color:' + msgColor(l.lvl) + ';word-break:break-word;overflow-wrap:anywhere;min-width:0;white-space:pre-wrap">' + esc(l.msg) + '</span>';
      if (!matches(l.lvl)) dv.classList.add('m3-hidden');
      return dv;
    }
    function count() { var n = 0; Array.prototype.forEach.call(el.children, function (c) { if (c.hasAttribute('data-lvl') && !c.classList.contains('m3-hidden')) n++; }); return n; }
    function changed() { if (opts.onCount) opts.onCount(count()); }
    function append(lines) {
      if (!lines.length) return;
      var nearBottom = el.scrollHeight - el.scrollTop - el.clientHeight < 80;
      var added = [];
      lines.forEach(function (l) { var r = row(l); el.appendChild(r); added.push(r); });
      while (el.children.length > max) el.removeChild(el.firstChild);
      if (first) { first = false; el.scrollTop = el.scrollHeight; changed(); return; }
      if (!RM()) added.slice(-6).forEach(function (r) { if (!r.classList.contains('m3-hidden') && r.animate) r.animate([{ opacity: 0, transform: 'translateY(4px)' }, { opacity: 1, transform: 'none' }], { duration: 200, easing: STD }); });
      /* bursts (e.g. "help") would restart a long smooth scroll on every poll */
      if (nearBottom) el.scrollTo({ top: el.scrollHeight, behavior: (RM() || lines.length > 6) ? 'auto' : 'smooth' });
      changed();
    }
    /* Connection state: after 3 failed polls a status bar offers a manual retry; polling itself keeps going with a back-off. */
    var fails = 0, bar = null, skipNext = 0;
    function showBar(on) {
      if (!on) { if (bar) { bar.remove(); bar = null; } return; }
      if (bar || !el.parentNode) return;
      bar = d.createElement('div');
      bar.setAttribute('role', 'status');
      bar.style.cssText = 'display:flex;align-items:center;gap:12px;flex-wrap:wrap;padding:8px 12px;margin:0 0 8px;border-radius:12px;background:var(--ec);color:var(--oec);font:500 13px/18px "Roboto Flex",system-ui,sans-serif';
      bar.innerHTML = '<span class="material-symbols-rounded" aria-hidden="true" style="font-size:18px">cloud_off</span><span style="flex:1;min-width:0">Connection to the server console lost. Retrying…</span><button type="button" style="height:36px;padding:0 14px;border:0;border-radius:18px;background:var(--oec);color:var(--ec);font:600 13px/18px system-ui,sans-serif;cursor:pointer">Retry now</button>';
      bar.querySelector('button').addEventListener('click', function () { skipNext = 0; poll(true); });
      el.parentNode.insertBefore(bar, el);
    }
    /* Tolerant parse: one bad control character in a log line must not freeze the console for everybody. */
    function parseBody(txt) {
      try { return JSON.parse(txt); } catch (_) { }
      return JSON.parse(txt.replace(/[\u0000-\u001f\u2028\u2029]/g, ' '));
    }
    function poll(force) {
      if (stopped || polling || (d.hidden && !first)) return;
      if (!force && skipNext > 0) { skipNext--; return; }
      polling = true;
      fetch('/api/console?format=json&after=' + seq, { cache: 'no-store', credentials: 'same-origin' }).then(function (r) {
        if (!r.ok || r.redirected) throw new Error('console ' + r.status);
        return r.text();
      }).then(function (txt) {
        var j = parseBody(txt);
        var lines = (j && j.lines) || [];
        fails = 0; skipNext = 0; showBar(false);
        /* first answer: drop the loading skeleton; an empty log gets a calm hint instead of a black box */
        Array.prototype.slice.call(el.querySelectorAll(lines.length ? '[data-m3-skel],[data-m3-empty]' : '[data-m3-skel]')).forEach(function (x) { x.remove(); });
        if (lines.length) {
          if (!first && seq && lines[0].seq > seq + 1) {
            /* the server buffer rolled over between two polls: say so instead of silently dropping lines */
            lines.unshift({ seq: lines[0].seq, t: '', lvl: 'WARN', msg: (lines[0].seq - seq - 1) + ' lines skipped' });
          }
          seq = lines[lines.length - 1].seq;
        }
        if (first && !lines.length) {
          first = false;
          var em = d.createElement('div');
          em.setAttribute('data-m3-empty', '');
          em.style.cssText = 'color:var(--onv);font-family:system-ui,sans-serif;padding:8px 0';
          em.textContent = 'No console output yet.';
          el.appendChild(em);
          changed();
        }
        append(lines);
      }).catch(function () {
        fails++;
        skipNext = Math.min(8, fails);
        if (fails >= 3) showBar(true);
      }).then(function () { polling = false; });
    }
    var timer = setInterval(poll, opts.interval || 1500);
    pageCleanups.push(function () { stopped = true; clearInterval(timer); });
    poll();
    return {
      poll: poll,
      count: count,
      setFilter: function (f) {
        filter = f || 'all';
        /* toggle a class: assigning style.display = '' used to wipe the row's inline display:flex and collapse its columns */
        Array.prototype.forEach.call(el.children, function (c) { c.classList.toggle('m3-hidden', !matches(c.getAttribute('data-lvl'))); });
        el.scrollTop = el.scrollHeight;
        changed();
      },
      clear: function () { el.innerHTML = ''; changed(); },
      retry: function () { poll(true); },
      send: function (cmd) {
        cmd = String(cmd || '').trim().replace(/^\//, '');
        if (!cmd) return Promise.resolve(false);
        return m3.post({ action: 'command', cmd: cmd }).then(function (r) {
          if (r.cancelled) return false;
          if (!r.ok) { m3.toast(r.msg || 'The command was rejected.'); return false; }
          setTimeout(poll, 120);
          setTimeout(poll, 700);
          return true;
        }).catch(function () { m3.toast('Request failed. Please try again.'); return false; });
      }
    };
  };

  /* Re-fetches the current page every {@code ms} and swaps the given regions when the server markup changed. */
  m3.live = function (selector, ms) {
    var baseline = {};
    m3.every(function () {
      if (d.hidden || navBusy || window._dashMutationPending) return;
      var here = location.pathname + location.search;
      fetch(here, { credentials: 'same-origin', cache: 'no-store' }).then(function (r) { return r.ok && !r.redirected ? r.text() : null; }).then(function (h) {
        if (!h || here !== location.pathname + location.search) return;
        var doc = new DOMParser().parseFromString(h, 'text/html');
        var fresh = doc.querySelectorAll(selector), cur = $$(selector);
        cur.forEach(function (el, i) {
          var n = fresh[i];
          if (!n) return;
          var src = n.innerHTML;
          if (baseline[i] === undefined) { baseline[i] = el.getAttribute('data-m3-src') || src; }
          if (src === baseline[i] || el.contains(d.activeElement)) return;
          baseline[i] = src;
          el.innerHTML = src;
          enhance(el);
          settle(el);
          fire('m3:live', { el: el });
        });
      }).catch(function () { });
    }, ms || 10000);
  };

  /* ---------- player skins ----------
     1. the panel's own /api/skins/skin: the skin the server shows (also skins applied by plugins on offline-mode
        servers) or, for real online-mode accounts, Mojang's; served as data: URLs from the panel origin;
     2. crafatar by UUID, only for real online-mode (version 4) UUIDs - offline-mode UUIDs are unknown there;
     3. name-based services (they answer Steve for names they do not know, so they come last). */
  function realUuid(u) { return /^[0-9a-f]{12}4[0-9a-f]{3}[89ab][0-9a-f]{15}$/i.test(String(u || '').replace(/-/g, '')); }
  function skinSources(name, uuid) {
    var n = encodeURIComponent(String(name || '').trim()), raw = String(uuid || '').replace(/-/g, ''), u = encodeURIComponent(raw);
    var skins = [], bodies = [];
    if (u && realUuid(raw)) { skins.push('https://crafatar.com/skins/' + u); bodies.push('https://crafatar.com/renders/body/' + u + '?scale=8&overlay'); }
    if (n) { skins.push('https://mc-heads.net/skin/' + n, 'https://minotar.net/skin/' + n); bodies.push('https://mc-heads.net/body/' + n + '/300'); }
    return { skins: skins, bodies: bodies };
  }
  var skinReq = {};
  function skinApiOff(set) {
    try { if (set) sessionStorage.setItem('dash.m3.skinapi', 'off'); return sessionStorage.getItem('dash.m3.skinapi') === 'off'; } catch (_) { return !!set; }
  }
  function okSkin(v) { return v && typeof v.skin === 'string' && v.skin.indexOf('data:image/png;base64,') === 0 ? v : null; }
  function serverSkin(name, uuid) {
    var u = String(uuid || '').replace(/-/g, '').toLowerCase(), n = String(name || '').trim();
    if (!/^[0-9a-f]{32}$/.test(u)) u = '';
    if (!u && !/^[.*]?[A-Za-z0-9_]{1,16}$/.test(n)) return Promise.resolve(null);
    var key = u || 'n:' + n.toLowerCase();
    if (skinReq[key]) return skinReq[key];
    var cached = null;
    try { cached = sessionStorage.getItem('dash.m3.skin:' + key); } catch (_) { }
    if (cached != null) { try { return (skinReq[key] = Promise.resolve(okSkin(JSON.parse(cached)))); } catch (_) { } }
    if (skinApiOff()) return Promise.resolve(null);
    var q = (u ? 'uuid=' + u : '') + (u && n ? '&' : '') + (n ? 'name=' + encodeURIComponent(n) : '');
    skinReq[key] = fetch(url('/api/skins/skin?' + q), { credentials: 'same-origin', headers: { Accept: 'application/json' } })
      .then(function (r) {
        if (r.status === 401 || r.status === 403 || r.status === 404) { skinApiOff(true); return null; }
        return r.ok ? r.json() : null;
      })
      .then(function (j) {
        var v = j && j.ok ? okSkin({ skin: j.skin, face: j.face }) : null;
        if (v) { try { sessionStorage.setItem('dash.m3.skin:' + key, JSON.stringify(v)); } catch (_) { } }
        return v;
      })
      .catch(function () { return null; });
    return skinReq[key];
  }
  m3.serverSkin = serverSkin;
  function firstLoadable(urls, cors) {
    return new Promise(function (resolve) {
      var i = 0;
      (function next() {
        if (i >= urls.length) { resolve(null); return; }
        var url = urls[i++], img = new Image();
        if (cors) img.crossOrigin = 'anonymous';
        img.onload = function () { resolve(url); };
        img.onerror = next;
        img.src = url;
      })();
    });
  }
  function waitForSkinview(tries) {
    return new Promise(function (resolve) {
      (function poll(n) {
        if (window.skinview3d) resolve(true);
        else if (n <= 0) resolve(false);
        else setTimeout(function () { poll(n - 1); }, 150);
      })(tries == null ? 40 : tries);
    });
  }
  /* Renders a rotating 3D skin into opts.canvas; falls back to a flat body render in opts.img. Returns the viewer. */
  m3.skin3d = function (opts) {
    var src = skinSources(opts.name, opts.uuid), c = opts.canvas, fb = opts.img;
    function flat() {
      if (c) c.hidden = true;
      if (!fb) return null;
      return firstLoadable(src.bodies, false).then(function (url) { if (url) { fb.src = url; fb.hidden = false; } return null; });
    }
    if (!c) return Promise.resolve(flat());
    var skinUrl = serverSkin(opts.name, opts.uuid).then(function (v) { return v ? v.skin : firstLoadable(src.skins, true); });
    return Promise.all([waitForSkinview(), skinUrl]).then(function (r) {
      if (!r[0] || !r[1] || !c.isConnected) return flat();
      try {
        var viewer = new skinview3d.SkinViewer({ canvas: c, width: opts.width || c.width, height: opts.height || c.height, skin: r[1] });
        viewer.zoom = opts.zoom || 0.86;
        viewer.autoRotate = opts.rotate !== false;
        viewer.autoRotateSpeed = 0.7;
        viewer.animation = new skinview3d.IdleAnimation();
        viewer.controls.enablePan = false;
        pageCleanups.push(function () { try { viewer.dispose(); } catch (_) { } });
        return viewer;
      } catch (_) { return flat(); }
    });
  };
  /* <img data-m3-head="name" data-m3-uuid="uuid">: face from the first service that answers. */
  m3.heads = function (root) {
    $$('img[data-m3-head]', root).forEach(function (img) {
      if (img.__m3head) return;
      img.__m3head = 1;
      var name = img.getAttribute('data-m3-head') || '', raw = (img.getAttribute('data-m3-uuid') || '').replace(/-/g, '');
      var n = encodeURIComponent(name), u = encodeURIComponent(raw);
      var size = img.getAttribute('data-m3-size') || '64', urls = [];
      if (u && realUuid(raw)) urls.push('https://crafatar.com/avatars/' + u + '?size=' + size + '&overlay');
      if (n) urls.push('https://mc-heads.net/avatar/' + n + '/' + size, 'https://minotar.net/helm/' + n + '/' + size);
      serverSkin(name, raw).then(function (v) {
        if (v && v.face) { img.style.imageRendering = 'pixelated'; img.src = v.face; img.style.opacity = '1'; return; }
        firstLoadable(urls, false).then(function (url) { if (url) { img.src = url; img.style.opacity = '1'; } else img.remove(); });
      });
    });
  };

  /* ---------- M3 plain tooltips ----------
     Every title="" (and the aria-label of icon-only buttons) shows the design's tooltip instead of the browser's
     native bubble: hover 500ms (60ms when moving between tooltips), keyboard focus, or long-press on touch. */
  var tipEl = null, tipTarget = null, tipShowT = 0, tipHideT = 0, tipWarm = 0, lastTouch = 0, tipWatch = 0;
  var TIP_SEL = '[title],[data-m3-tip],button[aria-label],a[aria-label]';
  function hasText(n) {
    if (n.nodeType === 3) return !!n.nodeValue.trim();
    if (n.nodeType !== 1) return false;
    var c = typeof n.className === 'string' ? n.className : '';
    if (c.indexOf('material-symbols') >= 0 || n.getAttribute('aria-hidden') === 'true') return false;
    for (var k = n.firstChild; k; k = k.nextSibling) if (hasText(k)) return true;
    return false;
  }
  function tipOf(el) {
    if (!el || el.nodeName === 'FORM' || el.nodeName === 'HTML' || el.nodeName === 'BODY') return null;
    if (el.hasAttribute('title')) {
      var t = el.getAttribute('title');
      el.removeAttribute('title');
      if (t) {
        el.setAttribute('data-m3-tip', t);
        if (!el.hasAttribute('aria-label') && /^(BUTTON|A)$/.test(el.nodeName) && !hasText(el)) el.setAttribute('aria-label', t);
      }
    }
    var tip = el.getAttribute('data-m3-tip');
    if (tip) return tip;
    var label = el.getAttribute('aria-label');
    if (label && /^(BUTTON|A)$/.test(el.nodeName) && !hasText(el)) return label;
    return null;
  }
  function tipTargetOf(node) {
    var el = node && node.closest ? node.closest(TIP_SEL) : null;
    return el && tipOf(el) ? el : null;
  }
  function placeTip(el) {
    var r = el.getBoundingClientRect(), vw = de.clientWidth, vh = de.clientHeight;
    var tw = tipEl.offsetWidth, th = tipEl.offsetHeight, left, top, origin;
    if (el.closest('#m3-rail') && r.right + 8 + tw < vw) {
      left = r.right + 8; top = Math.max(8, Math.min(vh - th - 8, r.top + r.height / 2 - th / 2)); origin = 'left center';
    } else {
      var below = r.bottom + 8 + th <= vh - 8;
      top = below ? r.bottom + 8 : Math.max(8, r.top - 8 - th);
      left = Math.max(8, Math.min(vw - tw - 8, r.left + r.width / 2 - tw / 2));
      origin = Math.round(r.left + r.width / 2 - left) + 'px ' + (below ? 'top' : 'bottom');
    }
    tipEl.style.left = Math.round(left) + 'px';
    tipEl.style.top = Math.round(top) + 'px';
    tipEl.style.setProperty('--tip-o', origin);
  }
  function showTip(el) {
    var text = tipOf(el);
    if (!text || !el.isConnected) return;
    if (!tipEl || !tipEl.isConnected) { tipEl = d.createElement('div'); tipEl.id = 'm3-tip'; tipEl.setAttribute('role', 'tooltip'); d.body.appendChild(tipEl); }
    tipEl.textContent = text;
    tipEl.classList.remove('is-on');
    placeTip(el);
    void tipEl.offsetWidth;
    tipEl.classList.add('is-on');
    // Targets that get hidden or replaced (tab switches, live refresh) take their tooltip with them.
    clearInterval(tipWatch);
    tipWatch = setInterval(function () {
      if (tipTarget !== el || !el.isConnected || !el.getClientRects().length) { clearInterval(tipWatch); if (tipTarget === el || !tipTarget) hideTip(); }
    }, 300);
  }
  function scheduleTip(el, delay) {
    clearTimeout(tipShowT);
    tipTarget = el;
    tipShowT = setTimeout(function () { if (tipTarget === el) showTip(el); }, delay);
  }
  function hideTip() {
    clearTimeout(tipShowT); clearTimeout(tipHideT); clearInterval(tipWatch);
    if (tipEl && tipEl.classList.contains('is-on')) tipWarm = Date.now() + 500;
    tipTarget = null;
    if (tipEl) tipEl.classList.remove('is-on');
  }
  m3.hideTip = hideTip;
  d.addEventListener('mouseover', function (e) {
    if (Date.now() - lastTouch < 1000) return;
    var el = tipTargetOf(e.target);
    if (el === tipTarget) return;
    var warm = Date.now() < tipWarm || !!(tipEl && tipEl.classList.contains('is-on'));
    hideTip();
    if (el) scheduleTip(el, warm ? 60 : 500);
  }, true);
  d.addEventListener('mouseout', function (e) { if (!e.relatedTarget) hideTip(); }, true);
  ['mousedown', 'click', 'wheel', 'keydown'].forEach(function (t) { d.addEventListener(t, hideTip, true); });
  d.addEventListener('scroll', function () { if (tipTarget) hideTip(); }, true);
  window.addEventListener('blur', hideTip);
  d.addEventListener('focusin', function (e) {
    var el = tipTargetOf(e.target), fv = false;
    if (!el || el !== e.target) return;
    try { fv = el.matches(':focus-visible'); } catch (_) { }
    if (fv) scheduleTip(el, 300);
  });
  d.addEventListener('focusout', function (e) { if (tipTarget && tipTarget === e.target) hideTip(); });
  d.addEventListener('touchstart', function (e) {
    lastTouch = Date.now();
    hideTip();
    var el = tipTargetOf(e.target);
    if (!el) return;
    tipTarget = el;
    tipShowT = setTimeout(function () { if (tipTarget === el) { showTip(el); tipHideT = setTimeout(hideTip, 1600); } }, 520);
  }, { passive: true, capture: true });
  d.addEventListener('touchmove', function () { clearTimeout(tipShowT); }, { passive: true, capture: true });
  d.addEventListener('touchend', function () { lastTouch = Date.now(); clearTimeout(tipShowT); }, { passive: true, capture: true });

  /* ---------- keyboard ---------- */
  d.addEventListener('keydown', function (e) {
    if ((e.metaKey || e.ctrlKey) && String(e.key).toLowerCase() === 'k') {
      var s = $('#m3-search-input');
      if (s) { e.preventDefault(); if (isMobile()) m3.toggleSearch(true); else s.focus(); }
    } else if (e.key === 'Escape') {
      if (fabLayer) m3.toggleFab(false);
      else if (de.classList.contains('m3-search-open')) m3.toggleSearch(false);
      else if (isMobile() && de.classList.contains('m3-nav-open')) m3.toggleNav(false);
      fire('m3:escape');
    }
  });

  /* ---------- boot ---------- */
  /* Only #dash-content scrolls. scrollIntoView() may still shift clipped shell boxes in browsers without
     overflow:clip, which used to leave the whole app stuck half off-screen; snap them back. */
  function pinShell() {
    ['m3-root', 'm3-main', 'm3-surface'].forEach(function (id) {
      var el = d.getElementById(id);
      if (el) el.addEventListener('scroll', function () { if (el.scrollTop || el.scrollLeft) { el.scrollTop = 0; el.scrollLeft = 0; } }, { passive: true });
    });
    window.addEventListener('scroll', function () { if (window.scrollY || window.scrollX) window.scrollTo(0, 0); }, { passive: true });
  }

  function landmarks() {
    var c = $('#dash-content');
    if (c) { if (!c.hasAttribute('role')) c.setAttribute('role', 'main'); if (!c.hasAttribute('tabindex')) c.setAttribute('tabindex', '-1'); }
    if (c && !$('.m3-skip')) {
      var a = d.createElement('a');
      a.className = 'm3-skip';
      a.href = '#dash-content';
      a.textContent = 'Skip to content';
      /* a hash link would fire popstate (= SPA reload), so move focus by script */
      a.addEventListener('click', function (e) { e.preventDefault(); c.focus({ preventScroll: true }); });
      d.body.insertBefore(a, d.body.firstChild);
    }
  }
  // A page title that does not fit in one line gets a smaller size and may use two lines instead of being cut off.
  function fitTitle() {
    var box = d.getElementById('m3-headline');
    if (!box || box.__m3fit) return;
    box.__m3fit = 1;
    var fit = function () {
      var h = d.getElementById('m3-title');
      if (!h) return;
      h.classList.remove('is-long');
      if (h.scrollWidth > h.clientWidth + 1) h.classList.add('is-long');
    };
    if (window.ResizeObserver) new ResizeObserver(fit).observe(box);
    new MutationObserver(fit).observe(box, { childList: true });
    fit();
  }
  function boot() {
    fitTitle();
    scanPseudo(d.body);
    pinShell();
    landmarks();
    enhance(d);
    syncTabs(d);
    prefButton();
    navInit();
    applyAccent(m3.accent());
    serverPrefs().then(function (j) { if (j) { accentFromServer(j); navFromServer(j); } });
    applyDensity();
    applyPageTheme();
    themeLabel(m3.theme());
    $$('[data-m3-theme-icon]').forEach(function (ic) { ic.textContent = m3.theme() === 'dark' ? 'light_mode' : 'dark_mode'; });
    if (window.dashInitCustomSelects) { try { window.dashInitCustomSelects(d); } catch (_) { } }
    navActive();
    m3.heads(d);
    d.addEventListener('m3:live', function (e) { if (e.detail && e.detail.el) m3.heads(e.detail.el); });
    d.addEventListener('m3:page', function () { enhance(d); syncTabs(d); apBadges(); closePrefs(false); applyPageTheme(); applyFold(); });
    /* another tab changed the global theme, a page override or the density */
    window.addEventListener('storage', function (e) {
      if (e.key === 'dash.m3.theme' || e.key === PAGE_THEMES) applyPageTheme();
      else if (e.key && e.key.indexOf('dash.m3.density') === 0) { applyDensity(); syncPrefs(); }
      else if (e.key && e.key === accentKey()) { applyAccent(m3.accent()); syncPrefs(); }
      else if (e.key && e.key === navKey()) applyNav(readLayout());
      else if (e.key && e.key === foldKey()) applyFold();
    });
    bindSearch();
    apRead();
    apBadges();
    renderChip();
    var root = $('#m3-root');
    if (root && root.getAttribute('data-m3-ap') === '1') { setTimeout(pollAutopilot, 1500); setInterval(pollAutopilot, 10000); }
    if (root && root.getAttribute('data-m3-stats') === '1') { pollStats(); setInterval(pollStats, 2000); }
    if (root && root.getAttribute('data-m3-fleet') === '1') { pollFleet(); setInterval(pollFleet, 5000); }
    var splash = $('#m3-boot');
    var visible = splash && getComputedStyle(splash).display !== 'none';
    if (visible) {
      var since = (performance && performance.now) ? performance.now() : 0;
      var wait = Math.max(0, 1400 - since);
      setTimeout(function () {
        splash.style.animation = 'm3fadeOut .5s cubic-bezier(.3,0,.8,.15) forwards';
        animPage();
        try { sessionStorage.setItem('dash.m3.booted', '1'); } catch (_) { }
        setTimeout(function () { splash.remove(); }, 500);
      }, wait);
    } else {
      if (splash) splash.remove();
      animPage();
    }
    msgToast(location.href);
  }
  if (d.readyState === 'loading') d.addEventListener('DOMContentLoaded', boot, { once: true }); else boot();
})();

/* The phone keyboard covers the page instead of shrinking it (always on iOS): the frame then takes the free part, so everything can still be scrolled to. */
(function () {
  var v = window.visualViewport, de = document.documentElement, full = 0, width = 0;
  if (!v || !window.matchMedia || !matchMedia('(pointer:coarse)').matches) return;
  function typing() {
    var a = document.activeElement;
    return !!a && (a.isContentEditable || a.tagName === 'TEXTAREA' || (a.tagName === 'INPUT' && !/^(checkbox|radio|range|button|submit|reset|file|color|hidden)$/.test(a.type)));
  }
  function sync() {
    if (v.scale > 1.05) return;
    if (width !== window.innerWidth) { width = window.innerWidth; full = 0; }
    full = Math.max(full, window.innerHeight, v.height);
    var open = typing() && full - v.height > 120, was = de.classList.contains('m3-keys');
    if (open) {
      de.style.setProperty('--m3-keys-h', v.height + 'px');
      de.style.setProperty('--m3-keys-y', Math.max(0, v.offsetTop) + 'px');
    }
    de.classList.toggle('m3-keys', open);
    if (open && !was) setTimeout(function () {
      var a = document.activeElement, r = a && a.getBoundingClientRect();
      if (typing() && r && (r.top < v.offsetTop + 8 || r.bottom > v.offsetTop + v.height - 8)) a.scrollIntoView({ block: 'center' });
    }, 60);
  }
  v.addEventListener('resize', sync);
  v.addEventListener('scroll', sync);
  window.addEventListener('resize', sync);
  document.addEventListener('focusin', sync);
  document.addEventListener('focusout', function () { setTimeout(sync, 100); });
  window.addEventListener('load', sync);
  sync();
})();
