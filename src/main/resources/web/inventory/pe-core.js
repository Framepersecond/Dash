/* Inventory page, core: DOM builder, API calls, item icons, overlays. Loaded first; the other pe-*.js files add to window.PE.
 * Rules: user-controlled text only ever goes in through textContent (the h() builder has no HTML option); every visible string
 * goes through t(), which asks the panel's translator and fills {0} {1} placeholders. */
(function () {
  'use strict';
  var root = document.getElementById('pe-root');
  if (!root) return;

  var PE = window.PE = {
    root: root,
    player: root.dataset.player || '',
    ender: root.dataset.ender === '1',
    canGive: root.dataset.canGive === 'true',
    canEdit: root.dataset.canEdit === 'true',
    canStats: root.dataset.canStats === 'true',
    version: root.dataset.version || ''
  };

  // ------------------------------------------------------------------ text and DOM
  PE.t = function (s) {
    var r = window.__dashT ? window.__dashT(s) : s;
    for (var i = 1; i < arguments.length; i++) r = r.split('{' + (i - 1) + '}').join(String(arguments[i]));
    return r;
  };
  var t = PE.t;

  /** h('div.a.b#id', {props}, ...children): strings become text nodes, null/false are skipped, arrays are flattened. */
  function h(spec, props) {
    var m = /^([a-z0-9-]*)((?:[.#][\w-]+)*)$/i.exec(spec) || [null, 'div', ''];
    var el = document.createElement(m[1] || 'div');
    (m[2].match(/[.#][\w-]+/g) || []).forEach(function (p) {
      if (p[0] === '.') el.classList.add(p.slice(1)); else el.id = p.slice(1);
    });
    var start = 1;
    if (props && typeof props === 'object' && !(props instanceof Node) && !Array.isArray(props)) {
      start = 2;
      Object.keys(props).forEach(function (k) {
        var v = props[k];
        if (v == null || v === false) return;
        if (k === 'class') v.split(' ').forEach(function (c) { if (c) el.classList.add(c); });
        else if (k === 'text') el.textContent = v;
        else if (k === 'style') { if (typeof v === 'string') el.style.cssText = v; else Object.keys(v).forEach(function (s) { el.style.setProperty(s, v[s]); }); }
        else if (k === 'dataset') Object.keys(v).forEach(function (d) { el.dataset[d] = v[d]; });
        else if (k.slice(0, 2) === 'on' && typeof v === 'function') el.addEventListener(k.slice(2), v);
        else if (k === 'value' || k === 'checked' || k === 'disabled' || k === 'hidden' || k === 'selected') el[k] = v;
        else el.setAttribute(k, v === true ? '' : String(v));
      });
    }
    for (var i = start; i < arguments.length; i++) add(el, arguments[i]);
    return el;
  }
  function add(el, c) {
    if (c == null || c === false) return;
    if (Array.isArray(c)) c.forEach(function (x) { add(el, x); });
    else if (c instanceof Node) el.appendChild(c);
    else el.appendChild(document.createTextNode(String(c)));
  }
  PE.h = h;
  PE.ico = function (name, cls) { return h('span.material-symbols-rounded' + (cls ? '.' + cls : ''), { 'aria-hidden': 'true' }, name); };
  PE.clear = function (el) { while (el.firstChild) el.removeChild(el.firstChild); return el; };
  PE.$ = function (sel, ctx) { return (ctx || document).querySelector(sel); };
  PE.$$ = function (sel, ctx) { return [].slice.call((ctx || document).querySelectorAll(sel)); };
  PE.debounce = function (fn, ms) {
    var timer = 0;
    var wrapped = function () { var a = arguments, self = this; clearTimeout(timer); timer = setTimeout(function () { fn.apply(self, a); }, ms); };
    wrapped.cancel = function () { clearTimeout(timer); };
    wrapped.flush = function () { clearTimeout(timer); };
    return wrapped;
  };
  PE.num = function (v, digits) {
    var d = digits == null ? 3 : digits, p = Math.pow(10, d);
    return String(Math.round(v * p) / p);
  };
  PE.reduced = function () { return !!(window.matchMedia && matchMedia('(prefers-reduced-motion: reduce)').matches); };
  PE.roman = function (n) {
    if (n < 1 || n > 20) return String(n);
    var map = [[10, 'X'], [9, 'IX'], [5, 'V'], [4, 'IV'], [1, 'I']], out = '';
    map.forEach(function (p) { while (n >= p[0]) { out += p[1]; n -= p[0]; } });
    return out;
  };

  // ------------------------------------------------------------------ API
  var apiBase = (window.dashBasePath || '') + '/api/player-edit/';
  function parse(r) {
    return r.json().then(function (d) { d = d || {}; d.status = r.status; return d; }).catch(function () { return { ok: false, status: r.status, message: 'The server did not answer.' }; });
  }
  var down = function () { return { ok: false, status: 0, message: 'The server did not answer.' }; };
  PE.api = {
    get: function (path, params) {
      var q = new URLSearchParams();
      Object.keys(params || {}).forEach(function (k) { if (params[k] != null && params[k] !== '') q.set(k, params[k]); });
      return fetch(apiBase + path + '?' + q.toString(), { credentials: 'same-origin', cache: 'no-store', headers: { Accept: 'application/json' } }).then(parse).catch(down);
    },
    post: function (path, data) {
      var q = new URLSearchParams();
      Object.keys(data || {}).forEach(function (k) { if (data[k] != null) q.set(k, data[k]); });
      return fetch(apiBase + path, {
        method: 'POST', credentials: 'same-origin',
        headers: { 'X-Requested-With': 'dash-player-edit', 'Content-Type': 'application/x-www-form-urlencoded', Accept: 'application/json' },
        body: q.toString()
      }).then(parse).catch(down);
    }
  };
  PE.toast = function (msg, ok) { if (window.m3 && m3.toast) m3.toast(t(msg), { error: ok === false }); };
  PE.fail = function (d) { PE.toast((d && d.message) || 'Failed', false); };

  // ------------------------------------------------------------------ storage (per browser, never sensitive)
  PE.store = {
    get: function (k, fallback) { try { var v = localStorage.getItem('pe.' + k); return v == null ? fallback : JSON.parse(v); } catch (e) { return fallback; } },
    set: function (k, v) { try { localStorage.setItem('pe.' + k, JSON.stringify(v)); } catch (e) { /* private mode */ } }
  };

  // ------------------------------------------------------------------ item icons
  /* Icons come from the community asset repository InventivetalentDev/minecraft-assets on raw.githubusercontent.com, in the
   * branch that matches the server's game version (fallback 1.21.8). The browser asks GitHub for them directly (the same host the
   * old page used; the panel sends no referrer). An item without a texture, an item of a mod, or "Simple tiles" in the picker
   * gets a generated tile: the category glyph on a color made from the item id. Nothing is sent to GitHub except the image path. */
  var CAT_GLYPH = { blocks: 'deployed_code', tools: 'construction', armor: 'shield', food: 'restaurant', redstone: 'bolt', brewing: 'science', materials: 'diamond', eggs: 'egg', operator: 'terminal', misc: 'category' };
  PE.catGlyph = function (c) { return CAT_GLYPH[c] || 'category'; };
  PE.catIcons = { all: 'apps', blocks: 'deployed_code', tools: 'construction', armor: 'shield', food: 'restaurant', redstone: 'bolt', brewing: 'science', materials: 'diamond', eggs: 'egg', operator: 'terminal', misc: 'category' };
  var ALIAS = { enchanted_golden_apple: 'golden_apple', debug_stick: 'stick', filled_map: 'map', written_book: 'book', knowledge_book: 'book', writable_book: 'writable_book', potion: 'potion', splash_potion: 'potion', lingering_potion: 'potion', tipped_arrow: 'tipped_arrow_base' };
  var SUFFIX = ['_stairs', '_slab', '_fence_gate', '_fence', '_wall', '_button', '_pressure_plate'];
  var icons = { on: PE.store.get('icons', true), base: null, cache: PE.store.get('iconCache', {}), queue: [], active: 0, ready: null };
  PE.iconsOn = function () { return icons.on; };
  PE.setIcons = function (on) { icons.on = !!on; PE.store.set('icons', !!on); PE.hydrate(document); };

  function candidates(id) {
    if (id.indexOf(':') > 0 && id.indexOf('minecraft:') !== 0) return [];
    var p = id.replace(/^minecraft:/, ''), a = ALIAS[p] || p, out = ['item/' + a, 'block/' + a, 'block/' + a + '_front', 'block/' + a + '_side', 'block/' + a + '_top'];
    SUFFIX.forEach(function (s) {
      if (a.length > s.length && a.slice(-s.length) === s) {
        var b = a.slice(0, -s.length);
        out.push('block/' + b, 'block/' + b + '_planks', 'block/' + b + 's', 'block/' + b + '_block');
      }
    });
    return out;
  }
  function probe(src) {
    return new Promise(function (resolve) { var i = new Image(); i.onload = function () { resolve(true); }; i.onerror = function () { resolve(false); }; i.referrerPolicy = 'no-referrer'; i.src = src; });
  }
  function tagBase(v) { return 'https://raw.githubusercontent.com/InventivetalentDev/minecraft-assets/' + v + '/assets/minecraft/textures/'; }
  function resolveBase() {
    if (icons.ready) return icons.ready;
    var saved = PE.store.get('iconBase', null);
    if (saved && saved.v === PE.version) { icons.base = saved.base; icons.ready = Promise.resolve(); return icons.ready; }
    var tags = [PE.version, '1.21.8'].filter(function (v, i, arr) { return v && /^[0-9a-z.\-]+$/i.test(v) && arr.indexOf(v) === i; });
    icons.ready = tags.reduce(function (chain, tag) {
      return chain.then(function (found) {
        if (found != null) return found;
        return probe(tagBase(tag) + 'item/diamond.png').then(function (ok) { return ok ? tagBase(tag) : null; });
      });
    }, Promise.resolve(null)).then(function (base) { icons.base = base || ''; PE.store.set('iconBase', { v: PE.version, base: icons.base }); });
    return icons.ready;
  }
  var saveCache = PE.debounce(function () { PE.store.set('iconCache', icons.cache); }, 1500);

  function load(id) {
    return resolveBase().then(function () {
      if (!icons.base) return null;
      var key = icons.base.split('/')[5] + '|' + id;
      if (icons.cache[key] !== undefined) return icons.cache[key] ? icons.base + icons.cache[key] : null;
      var list = candidates(id);
      return list.reduce(function (chain, c) {
        return chain.then(function (found) {
          if (found) return found;
          return probe(icons.base + c + '.png').then(function (ok) { return ok ? c + '.png' : null; });
        });
      }, Promise.resolve(null)).then(function (found) {
        icons.cache[key] = found || 0; saveCache();
        return found ? icons.base + found : null;
      });
    });
  }
  function pump() {
    while (icons.active < 6 && icons.queue.length) {
      var job = icons.queue.shift();
      icons.active++;
      job().then(function () { icons.active--; pump(); }, function () { icons.active--; pump(); });
    }
  }
  function hue(id) { var x = 7; for (var i = 0; i < id.length; i++) x = (x * 31 + id.charCodeAt(i)) % 360; return x; }

  /** Fills every .pe-ico below ctx (once): the generated tile at once, the game texture when it loads. */
  PE.hydrate = function (ctx) {
    PE.$$('.pe-ico', ctx || document).forEach(function (el) {
      var id = el.dataset.id || '';
      if (!el.dataset.ready) {
        el.dataset.ready = '1';
        el.style.setProperty('--h', hue(id));
        el.appendChild(h('span.pe-fb', PE.ico(PE.catGlyph(el.dataset.cat))));
      }
      var img = el.querySelector('img');
      if (!icons.on) { if (img) img.remove(); el.classList.remove('has-img'); return; }
      if (img || el.dataset.loading === '1') return;
      el.dataset.loading = '1';
      icons.queue.push(function () {
        return load(id).then(function (src) {
          el.dataset.loading = '0';
          if (!src || !icons.on || !el.isConnected || el.querySelector('img')) return;
          var im = h('img', { alt: '', decoding: 'async', referrerpolicy: 'no-referrer', draggable: 'false', src: src });
          el.appendChild(im); el.classList.add('has-img');
        });
      });
      pump();
    });
  };
  /** An item icon element of {size} px. */
  PE.itemIcon = function (id, cat, size) {
    return PE.hydrateEl(h('span.pe-ico', { dataset: { id: id || '', cat: cat || 'misc' }, style: size ? { '--s': size + 'px' } : null }));
  };
  PE.hydrateEl = function (el) { PE.hydrate({ querySelectorAll: function () { return [el]; } }); return el; };

  // ------------------------------------------------------------------ colored text (item names and lore)
  /** Draws runs [{t, c, b, i, u, s, o}]; {italicDefault} is what the game does when a run does not say (names and lore: italic). */
  PE.rich = function (runs, italicDefault) {
    var box = h('span.pe-rich', { 'data-i18n-skip': true });
    (runs || []).forEach(function (r) {
      var s = h('span', { text: r.t });
      if (r.c) s.style.color = r.c;
      if (r.b) s.style.fontWeight = '800';
      var italic = r.i === 1 ? true : r.i === 0 ? false : !!italicDefault;
      if (italic) s.style.fontStyle = 'italic';
      var deco = [];
      if (r.u) deco.push('underline');
      if (r.s) deco.push('line-through');
      if (deco.length) s.style.textDecoration = deco.join(' ');
      if (r.o) s.classList.add('pe-obf');
      box.appendChild(s);
    });
    return box;
  };

  // ------------------------------------------------------------------ overlays (dialog, side sheet)
  var overlays = [];
  function host() { return document.getElementById('m3-root') || document.body; }
  /** {kind: 'dialog'|'sheet', label, onClose} gives {el, body, close()}; Escape and the scrim close it, Tab stays inside. */
  PE.overlay = function (o) {
    var opener = document.activeElement;
    var scrim = h('div.pe-scrim');
    var panel = h('div.pe-overlay.pe-' + o.kind, { role: 'dialog', 'aria-modal': 'true', 'aria-label': t(o.label || 'Dialog'), tabindex: '-1' });
    var closed = false;
    var api = {
      el: panel, scrim: scrim,
      close: function (silent) {
        if (closed) return; closed = true;
        overlays = overlays.filter(function (x) { return x !== api; });
        document.removeEventListener('keydown', onKey, true);
        panel.classList.remove('is-in'); scrim.classList.remove('is-in');
        var done = function () { panel.remove(); scrim.remove(); if (opener && opener.focus && document.contains(opener)) { try { opener.focus({ preventScroll: true }); } catch (e) { /* gone */ } } };
        if (PE.reduced()) done(); else setTimeout(done, 240);
        if (!silent && o.onClose) o.onClose();
      }
    };
    function onKey(e) {
      if (overlays[overlays.length - 1] !== api) return;
      if (e.key === 'Escape') {
        if (e.target && /^(INPUT|TEXTAREA)$/.test(e.target.tagName) && e.target.dataset.escClears === '1' && e.target.value) return;
        e.stopPropagation(); e.preventDefault(); api.close(); return;
      }
      if (e.key !== 'Tab') return;
      var f = PE.$$('button:not([disabled]),[href],input:not([disabled]),textarea:not([disabled]),select:not([disabled]),summary,[tabindex]:not([tabindex="-1"])', panel).filter(function (x) { return x.offsetParent !== null; });
      if (!f.length) return;
      var first = f[0], last = f[f.length - 1];
      if (e.shiftKey && (document.activeElement === first || document.activeElement === panel)) { e.preventDefault(); last.focus(); }
      else if (!e.shiftKey && document.activeElement === last) { e.preventDefault(); first.focus(); }
    }
    scrim.addEventListener('mousedown', function () { api.close(); });
    document.addEventListener('keydown', onKey, true);
    host().appendChild(scrim); host().appendChild(panel);
    overlays.push(api);
    requestAnimationFrame(function () { scrim.classList.add('is-in'); panel.classList.add('is-in'); panel.focus({ preventScroll: true }); });
    return api;
  };

  // ------------------------------------------------------------------ small shared widgets
  /** A -/+ stepper with a typed value. opts: {value, min, max, step, label, onChange(v)}; returns {el, set(v), get(), setMax(n)}. */
  PE.stepper = function (o) {
    var min = o.min == null ? 1 : o.min, max = o.max, step = o.step || 1, value = o.value, hold = 0, repeat = 0;
    var input = h('input.pe-step-in', { type: 'text', inputmode: 'numeric', value: String(value), 'aria-label': t(o.label || 'Amount'), autocomplete: 'off' });
    var minus = h('button.pe-step-btn', { type: 'button', 'aria-label': t('Less') }, PE.ico('remove'));
    var plus = h('button.pe-step-btn', { type: 'button', 'aria-label': t('More') }, PE.ico('add'));
    var el = h('div.pe-stepper', minus, input, plus);
    function clamp(v) { v = Math.round(v / step) * step; return Math.max(min, Math.min(max, v)); }
    function set(v, quiet) { value = clamp(v); input.value = String(value); minus.disabled = value <= min; plus.disabled = value >= max; if (!quiet && o.onChange) o.onChange(value); }
    function press(dir) { set(value + dir * step); }
    [[minus, -1], [plus, 1]].forEach(function (p) {
      var pressed = false;
      // a click without a pointer press (screen reader, test tool) still counts once
      p[0].addEventListener('click', function () { if (!pressed) press(p[1]); pressed = false; });
      p[0].addEventListener('pointerdown', function (e) {
        if (e.button) return;
        pressed = true;
        press(p[1]); clearTimeout(hold); clearInterval(repeat);
        hold = setTimeout(function () { repeat = setInterval(function () { press(p[1]); }, 70); }, 380);
      });
      ['pointerup', 'pointerleave', 'pointercancel'].forEach(function (ev) { p[0].addEventListener(ev, function () { clearTimeout(hold); clearInterval(repeat); }); });
      p[0].addEventListener('keydown', function (e) { if (e.key === 'Enter' || e.key === ' ') { e.preventDefault(); press(p[1]); } });
    });
    input.addEventListener('change', function () { var n = parseInt(input.value.replace(/[^0-9-]/g, ''), 10); set(isNaN(n) ? value : n); });
    input.addEventListener('keydown', function (e) {
      if (e.key === 'ArrowUp') { e.preventDefault(); press(1); } else if (e.key === 'ArrowDown') { e.preventDefault(); press(-1); } else if (e.key === 'Enter') input.dispatchEvent(new Event('change'));
    });
    input.addEventListener('focus', function () { input.select(); });
    set(value, true);
    return { el: el, set: set, get: function () { return value; }, setMax: function (n) { max = n; set(Math.min(value, max), true); }, setDisabled: function (d) { minus.disabled = plus.disabled = input.disabled = d; if (!d) set(value, true); } };
  };

  /** A switch: {checked, label, onChange(bool)}; returns {el, set(bool), get()}. */
  PE.toggle = function (o) {
    var input = h('input', { type: 'checkbox', role: 'switch', checked: !!o.checked, disabled: !!o.disabled });
    var el = h('label.pe-switch', input, h('span.pe-switch-track', h('span.pe-switch-knob')), o.label ? h('span.pe-switch-label', { text: t(o.label) }) : null);
    input.addEventListener('change', function () { if (o.onChange) o.onChange(input.checked); });
    return { el: el, input: input, set: function (v) { input.checked = !!v; }, get: function () { return input.checked; }, disable: function (d) { input.disabled = d; } };
  };

  /** Copies text and says so. */
  PE.copy = function (text) {
    var done = function () { PE.toast('Copied'); };
    if (navigator.clipboard && navigator.clipboard.writeText) navigator.clipboard.writeText(text).then(done, done); else done();
  };

  /** What a slot id is called: "Hotbar 3", "Inventory 12", "Helmet", "Ender chest 5". */
  PE.slotLabel = function (id) {
    var m;
    if ((m = /^inv\.(\d+)$/.exec(id))) { var n = +m[1]; return n < 9 ? t('Hotbar {0}', n + 1) : t('Inventory slot {0}', n - 8); }
    if ((m = /^ender\.(\d+)$/.exec(id))) return t('Ender chest slot {0}', +m[1] + 1);
    if (id === 'offhand') return t('Offhand');
    var armor = { 'armor.head': 'Helmet', 'armor.chest': 'Chestplate', 'armor.legs': 'Leggings', 'armor.feet': 'Boots' };
    return armor[id] ? t(armor[id]) : id;
  };

  /** Reloads the slot grid from the server-rendered page (one source of truth for the cells) and keeps selection and drag state. */
  PE.refreshSlots = function () {
    var grid = document.getElementById('pe-slots');
    if (!grid) return Promise.resolve();
    return fetch(location.pathname + location.search, { credentials: 'same-origin', cache: 'no-store', headers: { Accept: 'text/html' } })
      .then(function (r) { return r.text(); })
      .then(function (html) {
        var doc = new DOMParser().parseFromString(html, 'text/html'), fresh = doc.getElementById('pe-slots');
        if (!fresh) return;
        var keep = (PE.$('.inv-slot.is-sel', grid) || {}).dataset;
        grid.innerHTML = fresh.innerHTML;
        PE.hydrate(grid);
        if (keep && keep.slot) { var again = PE.$('.inv-slot[data-slot="' + keep.slot + '"]', grid); if (again) again.classList.add('is-sel'); }
        if (window.__dashTranslate) window.__dashTranslate();
        document.dispatchEvent(new CustomEvent('pe:slots'));
      }).catch(function () { /* the next action refreshes again */ });
  };

  PE.hydrate(document);
  document.dispatchEvent(new CustomEvent('pe:ready'));
})();
