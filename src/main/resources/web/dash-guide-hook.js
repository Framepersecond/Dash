/* Setup guide hook, loaded on every panel page: the small "How does this work?" button in the page head (one table of path -> guide,
   no edit per page) and the highlight of the field a guide link points at (?hl=name | id | aria-label | css:selector).
   Also the "Set up" button: a card that walks through the steps of a page on the real page, as often as somebody wants.
   It only reads the page and opens tabs; it never changes a value. */
(function () {
  'use strict';
  var cfg = window.__dashGuide;
  if (!cfg || window.__dashGuideStarted) return;
  window.__dashGuideStarted = true;

  function pathOf(url) {
    var p = String(url || location.pathname).split('#')[0].split('?')[0];
    var prefix = cfg.base || '';
    if (prefix && p.indexOf(prefix) === 0) p = p.slice(prefix.length) || '/';
    return p.length > 1 ? p.replace(/\/+$/, '') : p;
  }

  /* ---------- the help button ---------- */
  function goalFor(p) {
    if (cfg.map[p]) return cfg.map[p];
    for (var k in cfg.map) { if (p.length > k.length && p.slice(-k.length) === k) return cfg.map[k]; }
    return '';
  }
  function help(url) {
    var old = document.getElementById('dash-guide-help');
    var goal = goalFor(pathOf(url));
    var tpl = document.getElementById('dash-guide-tpl');
    var setup = document.getElementById('dash-guide-setup');
    if (!goal || !tpl) { if (old) old.remove(); if (setup) setup.remove(); return; }
    var link = old;
    if (!link) {
      var node = tpl.content ? tpl.content.firstElementChild : null;
      if (!node) return;
      link = node.cloneNode(true);
      var avatar = document.getElementById('m3-avatar');
      var head = document.getElementById('m3-header');
      if (avatar && avatar.parentNode) avatar.parentNode.insertBefore(link, avatar);
      else if (head) head.appendChild(link);
      else return;
    }
    if (!setup) {
      setup = tpl.content.lastElementChild.cloneNode(true);
      link.parentNode.insertBefore(setup, link);
    }
    setup.setAttribute('data-setup-tour', goal);
    link.setAttribute('href', tpl.getAttribute('data-href') + encodeURIComponent(goal));
  }

  /* ---------- the highlight ---------- */
  var shown = '';
  function find(spec) {
    if (!spec) return null;
    try {
      if (spec.indexOf('css:') === 0) return document.querySelector(spec.slice(4));
      var esc = window.CSS && CSS.escape ? CSS.escape(spec) : spec.replace(/[^A-Za-z0-9_-]/g, '\\$&');
      return document.querySelector('[data-hl="' + spec.replace(/"/g, '') + '"]') || document.getElementById(spec)
        || document.querySelector('[name="' + spec.replace(/"/g, '') + '"]') || document.querySelector('[aria-label="' + spec.replace(/"/g, '') + '"]')
        || document.querySelector('#' + esc);
    } catch (e) { return null; }
  }
  function reveal(el) {
    // tabs of the community pages and of the plugin settings hide the panel the field lives in
    var panel = el.closest('[data-cm-panel]');
    if (panel && panel.hidden) {
      var tab = document.querySelector('[data-cm-tab="' + panel.getAttribute('data-cm-panel') + '"]');
      if (tab) tab.click();
    }
    var ps = el.closest('[data-ps-panel]');
    if (ps && ps.hidden) {
      var form = document.getElementById('plugin-settings-form');
      if (form && form.__psShow) { try { form.__psShow(ps.getAttribute('data-ps-panel'), false); } catch (e) { /* ignore */ } }
    }
    var adp = el.closest('[data-adp-panel]');
    if (adp && adp.hidden) {
      var at = document.querySelector('[data-adp-tab="' + adp.getAttribute('data-adp-panel') + '"]');
      if (at) at.click();
    }
    var det = el.closest('details');
    if (det) det.open = true;
  }
  function mark(el) {
    reveal(el);
    var target = el;
    var tag = (el.tagName || '').toLowerCase();
    if (tag === 'input' && (el.type === 'checkbox' || el.type === 'radio') ) target = el.closest('label') || el.parentElement || el;
    else if (tag === 'input' || tag === 'select' || tag === 'textarea') target = el.closest('.dash-select,.m3-field,label') || el;
    target.classList.add('dash-guide-hl');
    try { target.scrollIntoView({ block: 'center', behavior: 'smooth' }); } catch (e) { target.scrollIntoView(); }
    var clear = function () { target.classList.remove('dash-guide-hl'); document.removeEventListener('pointerdown', clear, true); };
    document.addEventListener('pointerdown', clear, true);
    setTimeout(clear, 9000);
  }
  function highlight() {
    var spec = '';
    try { spec = decodeURIComponent((new URLSearchParams(location.search)).get('hl') || ''); } catch (e) { spec = ''; }
    var key = location.pathname + '?' + spec;
    if (!spec || shown === key) return;
    point(spec, key);
  }
  function point(spec, key) {
    var tries = 0;
    (function look() {
      var el = find(spec);
      if (el) { shown = key || shown; mark(el); return; }
      if (++tries < 24) setTimeout(look, 250);
    })();
  }

  /* ---------- the guided setup: walks through the steps of a page on the real page, as often as somebody wants ---------- */
  var KEY = 'dash.setup-tour', goals = {}, card = null, drawn = '';
  function link(h) { return window.m3 && m3.url ? m3.url(h) : (cfg.base || '') + h; }
  function load() { try { return JSON.parse(sessionStorage.getItem(KEY) || 'null'); } catch (e) { return null; } }
  function store(t) { try { if (t) sessionStorage.setItem(KEY, JSON.stringify(t)); else sessionStorage.removeItem(KEY); } catch (e) { /* the tour then ends with the page */ } }
  function fetchGoal(id) {
    return fetch(link('/setup-guide/steps?g=' + encodeURIComponent(id)), { credentials: 'same-origin' }).then(function (r) { if (!r.ok) throw new Error(); return r.json(); }).then(function (j) { goals[id] = j; return j; });
  }
  function place(h) {
    var a = document.createElement('a'); a.href = link(h);
    var q = new URLSearchParams(a.search), hl = q.get('hl') || ''; q.delete('hl');
    return { path: pathOf(a.pathname), rest: q.toString(), hl: hl };
  }
  function here(p) {
    var q = new URLSearchParams(location.search); q.delete('hl'); q.delete('msg');
    return pathOf(location.pathname) === p.path && (!p.rest || q.toString() === p.rest);
  }
  function el(tag, cls, text) { var n = document.createElement(tag); if (cls) n.className = cls; if (text) n.textContent = text; return n; }
  function mi(name) { var n = el('span', 'material-symbols-rounded', name); n.setAttribute('aria-hidden', 'true'); return n; }
  function btn(cls, text, on) { var b = el('button', cls, text); b.type = 'button'; b.addEventListener('click', on); return b; }
  function close() { store(null); drawn = ''; if (card) { card.remove(); card = null; } }
  function go(i) { var t = load(); if (!t) return; t.i = i; store(t); drawn = ''; tour(true); }
  function draw(j, i) {
    var s = j.steps[i], last = i === j.steps.length - 1;
    if (card) card.remove();
    card = el('section', 'dash-tour'); card.setAttribute('role', 'region'); card.setAttribute('aria-label', 'Guided setup');
    var head = el('div', 'dash-tour-head'), what = el('div', 'dash-tour-what');
    what.appendChild(el('small', '', 'Guided setup')); what.appendChild(el('b', '', j.title));
    var x = btn('dash-tour-x', '', close); x.setAttribute('aria-label', 'End the guided setup'); x.title = 'End the guided setup'; x.appendChild(mi('close'));
    head.appendChild(mi(j.icon)); head.appendChild(what); head.appendChild(x); card.appendChild(head);
    var bar = el('div', 'dash-tour-bar');
    j.steps.forEach(function (o, n) {
      var b = btn(n === i ? 'is-on' : n < i ? 'is-past' : '', '', function () { go(n); });
      b.setAttribute('aria-label', o.title); b.title = o.title; if (n === i) b.setAttribute('aria-current', 'step'); bar.appendChild(b);
    });
    card.appendChild(bar);
    var body = el('div', 'dash-tour-body'), h = el('h2', '', s.title); h.tabIndex = -1; body.appendChild(h);
    if (s.state === 'done') { var ok = el('div', 'dash-tour-ok'); ok.appendChild(mi('check_circle')); ok.appendChild(el('span', '', 'Already set up. Change it here or go on.')); body.appendChild(ok); }
    body.appendChild(el('p', '', s.detail));
    if (!s.allowed) { var no = el('div', 'dash-tour-no'); no.appendChild(mi('lock')); no.appendChild(el('span', '', s.mainAdmin ? 'Only the main admin can do this.' : 'Your account lacks the right for this page. Ask an admin.')); body.appendChild(no); }
    else if (s.href) body.appendChild(el('small', 'dash-tour-hint', 'Changed something? Save it on the page before you go on.'));
    card.appendChild(body);
    var acts = el('div', 'dash-tour-acts');
    if (i > 0) acts.appendChild(btn('is-text', 'Back', function () { go(i - 1); }));
    acts.appendChild(btn('is-main', last ? 'Finish' : 'Next', function () {
      if (!last) { go(i + 1); return; }
      close(); if (window.m3 && m3.toast) m3.toast('Setup finished. You can run it again at any time.');
    }));
    card.appendChild(acts);
    document.body.appendChild(card);
  }
  /* move = somebody pressed a button: open the page of the step when it is another one */
  function tour(move) {
    var t = load();
    if (!t) { if (card) { card.remove(); card = null; drawn = ''; } return; }
    (move && goals[t.g] ? Promise.resolve(goals[t.g]) : fetchGoal(t.g)).then(function (j) {
      if (t.i < 0) { t.i = 0; while (t.i < j.steps.length - 1 && j.steps[t.i].state === 'done') t.i++; if (j.steps[t.i].state === 'done') t.i = 0; store(t); } /* start at the first step that is still open */
      var i = Math.max(0, Math.min(t.i | 0, j.steps.length - 1)), s = j.steps[i], p = s.href && s.allowed ? place(s.href) : null;
      if (p && !here(p) && move) { if (window.m3 && m3.go) m3.go(s.href); else location.href = link(s.href); return; }
      var sign = t.g + '/' + i + '/' + s.state;
      if (sign !== drawn || !card || !card.isConnected) { drawn = sign; draw(j, i); }
      if (move && p) { shown = ''; if (p.hl) point(p.hl); }
    }).catch(function () { close(); if (window.m3 && m3.toast) m3.toast('The guided setup could not be loaded.'); });
  }
  document.addEventListener('click', function (e) {
    var b = e.target && e.target.closest ? e.target.closest('[data-setup-tour]') : null;
    if (!b) return;
    e.preventDefault(); e.stopPropagation();
    var goal = b.getAttribute('data-setup-tour');
    if ((' ' + (cfg.run || '') + ' ').indexOf(' ' + goal + ' ') >= 0) { close(); sheet('setup', '/setup-guide?run=' + goal, b); return; }
    store({ g: b.getAttribute('data-setup-tour'), i: -1 }); drawn = ''; tour(true);
  }, true);

  /* ---------- a sheet over the page: the assistant and the news are fetched and drawn on top, the page below stays ---------- */
  var open = null;
  function sheet(kind, href, from) {
    if (open) open.shut();
    var back = el('div', 'dash-sheet'), box = el('div', 'dash-sheet-card'), hold = el('div', 'dash-sheet-load'), x = btn('dash-sheet-x', '', shut), dirty = false;
    back.setAttribute('data-kind', kind); box.setAttribute('role', 'dialog'); box.setAttribute('aria-modal', 'true'); box.setAttribute('aria-label', kind === 'news' ? "What's new" : 'Setup'); box.tabIndex = -1;
    x.setAttribute('aria-label', 'Close'); x.title = 'Close'; x.appendChild(mi('close'));
    hold.appendChild(document.createElement('m3-loader')); box.appendChild(x); box.appendChild(hold); back.appendChild(box); document.body.appendChild(back); box.focus();
    function shut(refresh) {
      if (!open || open.back !== back) return;
      open = null; back.remove(); document.removeEventListener('keydown', key, true);
      if (from && from.isConnected) from.focus({ preventScroll: true });
      if ((dirty || refresh === true) && window.m3 && m3.reload) m3.reload();
    }
    function key(e) {
      if (e.key === 'Escape') { e.stopPropagation(); shut(); return; }
      if (e.key !== 'Tab') return;
      var f = Array.prototype.filter.call(box.querySelectorAll('button:not([disabled]),a[href],input,summary'), function (n) { return n.offsetParent; });
      if (!f.length) return;
      var a = f[0], z = f[f.length - 1], on = document.activeElement;
      if (e.shiftKey && (on === a || on === box)) { e.preventDefault(); z.focus(); } else if (!e.shiftKey && on === z) { e.preventDefault(); a.focus(); }
    }
    document.addEventListener('keydown', key, true);
    back.addEventListener('pointerdown', function (e) { if (e.target === back && kind === 'news') shut(); });
    open = { back: back, shut: shut, changed: function () { dirty = true; } };
    fetch(link(href), { credentials: 'same-origin', headers: { Accept: 'text/html' } }).then(function (r) { if (!r.ok) throw new Error(); return r.text(); }).then(function (html) {
      if (!open || open.back !== back) return;
      var part = new DOMParser().parseFromString(html, 'text/html').querySelector('#dash-content .cm');
      if (!part) throw new Error();
      var host = part.parentNode, code = Array.prototype.filter.call(host.querySelectorAll('script'), function (s) { return /__cmKit/.test(s.textContent); });
      host.querySelectorAll('style').forEach(function (s) { hold.appendChild(document.importNode(s, true)); });
      hold.className = 'dash-sheet-body'; Array.prototype.forEach.call(hold.querySelectorAll('m3-loader'), function (n) { n.remove(); });
      hold.appendChild(document.importNode(part, true));
      code.forEach(function (s) { var n = document.createElement('script'); n.textContent = s.textContent; hold.appendChild(n); });
    }).catch(function () { shut(); if (window.m3 && m3.toast) m3.toast('This could not be loaded. Try again.', { error: true }); });
  }
  window.dashSheet = { open: sheet, active: function () { return !!open; }, changed: function () { if (open) open.changed(); }, close: function () { if (open) open.shut(); } };
  document.addEventListener('click', function (e) {
    if (e.ctrlKey || e.metaKey || e.shiftKey || e.button) return;
    var a = e.target && e.target.closest ? e.target.closest('[data-dash-sheet],a[href*="/setup-guide?run="],a[href$="/whats-new"]') : null;
    if (a) {
      var href = a.getAttribute('data-dash-sheet') || a.getAttribute('href'); href = href.slice(href.search(/\/(setup-guide\?run=|whats-new)/));
      e.preventDefault(); e.stopPropagation(); if (href === '/whats-new') read(); sheet(href === '/whats-new' ? 'news' : 'setup', href, open ? null : a); return;
    }
    if (open && e.target.closest && e.target.closest('.dash-sheet a[href]:not([target])')) { var go = e.target.closest('a'); e.preventDefault(); e.stopPropagation(); var to = go.getAttribute('href'); window.dashSheet.close(); if (window.m3 && m3.go) m3.go(to); else location.href = to; }
  }, true);

  /* ---------- "Setup" and "What's new" in the menu; a dot (and once the sheet itself) after an update ---------- */
  var SEEN = 'dash.news', version = cfg.version || '';
  /* the account remembers it (cfg.news); the browser is asked too, so a failed request does not bring the sheet back */
  function seen() { if (!cfg.news) return true; try { return localStorage.getItem(SEEN) === version; } catch (e) { return false; } }
  function read() {
    if (cfg.news) { cfg.news = false; fetch(link('/setup-guide/news-seen'), { method: 'POST', credentials: 'same-origin', keepalive: true, body: 'v=1', headers: { 'Content-Type': 'application/x-www-form-urlencoded', 'X-Requested-With': 'dash-mutation' } }).catch(function () { /* the browser still knows */ }); }
    try { localStorage.setItem(SEEN, version); } catch (e) { /* the account knows */ } document.querySelectorAll('.dash-entry[data-new]').forEach(function (n) { n.removeAttribute('data-new'); }); }
  function entry(cls, icon, text, href) { var b = btn('dash-entry' + cls, '', function () { /* the click handler above opens the sheet */ }); b.setAttribute('data-dash-sheet', href); b.title = text; b.appendChild(mi(icon)); b.appendChild(el('b', '', text)); return b; }
  function entries() {
    ['m3-header', 'm3-drawer'].forEach(function (id) {
      var nav = document.getElementById(id); if (!nav || nav.querySelector('.dash-entries')) return;
      var g = el('div', 'dash-entries'), n = entry(' is-news', 'campaign', "What's new", '/whats-new');
      if (cfg.setup) g.appendChild(entry('', 'auto_awesome', 'Setup', '/setup-guide?run=all'));
      if (!seen()) n.setAttribute('data-new', ''); g.appendChild(n);
      var before = id === 'm3-header' ? document.getElementById('m3-search-wrap') : nav.querySelector('[data-m3-group]');
      nav.insertBefore(g, before || null);
    });
  }
  function news() {
    if (seen() || open || pathOf(location.pathname) === '/setup-guide' || pathOf(location.pathname) === '/whats-new') return;
    read(); sheet('news', '/whats-new');
  }

  document.addEventListener('submit', function (e) {
    var f = e.target, at = f && f.closest ? f.closest('.dash-start') : null; if (!at) return;
    e.preventDefault(); e.stopPropagation(); at.remove();
    fetch(link('/setup-guide/dismiss'), { method: 'POST', credentials: 'same-origin', body: 'hide=1', headers: { 'Content-Type': 'application/x-www-form-urlencoded', 'X-Requested-With': 'dash-mutation' } });
    if (window.m3 && m3.toast) m3.toast('You find the setup at the top of every page.');
  }, true);

  function run(url) { entries(); help(url); highlight(); tour(false); }
  run(); setTimeout(news, 900);
  document.addEventListener('m3:page', function (e) { run(e && e.detail && e.detail.url); });
})();
