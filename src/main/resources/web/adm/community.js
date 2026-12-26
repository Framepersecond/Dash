/* Community admin pages (Dash family). The shared part: tabs, line editors, unsaved-changes bar, relative times, Minecraft colour
   codes and the work queue (list + person, keyboard, decisions with undo). Page scripts (community-status.js ...) register into
   window.__cmKit.pages and are started by boot(). Every text goes through t()/tf() so the panel's language runtime can translate it;
   server data is only ever written as textContent (never as HTML) except the regions that come from the server's own escaped markup. */
var __cmKit = window.__cmKit = {
  pages: {},
  boot: function () { }
};
(function (K) {
  'use strict';
  var d = document, w = window;
  var reduce = !!(w.matchMedia && w.matchMedia('(prefers-reduced-motion: reduce)').matches);

  /* ---------------------------------------------------------------- helpers */
  function t(s) { return w.__dashT ? w.__dashT(s) : s; }
  function tf(tpl) {
    var args = Array.prototype.slice.call(arguments, 1), s = t(tpl);
    args.forEach(function (a, i) { s = s.split('{' + i + '}').join(String(a)); });
    return s;
  }
  function $(sel, root) { return (root || d).querySelector(sel); }
  function $$(sel, root) { return Array.prototype.slice.call((root || d).querySelectorAll(sel)); }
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
  function icon(name, cls) { return h('span', { cls: 'mi' + (cls ? ' ' + cls : ''), 'aria-hidden': 'true', text: name }); }
  function U(path) { return (w.dashBasePath || '') + path; }
  function toast(msg, err) { if (w.m3 && w.m3.toast) w.m3.toast(msg, { error: !!err }); }
  function heads(el) { if (w.m3 && w.m3.heads) w.m3.heads(el); }
  function nf(n) { try { return (+n).toLocaleString(); } catch (_) { return String(n); } }
  K.t = t; K.tf = tf; K.$ = $; K.$$ = $$; K.h = h; K.icon = icon; K.U = U; K.toast = toast; K.heads = heads; K.nf = nf;

  /* A request that the panel accepts as a same-origin mutation (the same header m3.post sends). */
  function post(url, params, keepalive) {
    var body = params instanceof URLSearchParams ? params : new URLSearchParams(params);
    return fetch(U(url), {
      method: 'POST', credentials: 'same-origin', cache: 'no-store', keepalive: !!keepalive, body: body.toString(),
      headers: { 'Content-Type': 'application/x-www-form-urlencoded', 'X-Requested-With': 'dash-mutation' }
    });
  }
  K.post = post;

  /* ---------------------------------------------------------------- relative times */
  function agoText(ms) {
    var s = Math.max(0, (Date.now() - ms) / 1000);
    if (s < 45) return t('just now');
    var m = Math.round(s / 60);
    if (m < 60) return tf('{0} min ago', m);
    var hr = Math.round(m / 60);
    if (hr < 36) return tf('{0} h ago', hr);
    return tf('{0} d ago', Math.round(hr / 24));
  }
  K.agoText = agoText;
  function tickAgo(root) {
    $$('[data-cm-ago]', root).forEach(function (n) {
      var ms = +n.getAttribute('data-cm-ago');
      if (ms > 0) n.textContent = agoText(ms);
    });
  }
  if (w.__cmAgo) clearInterval(w.__cmAgo);
  w.__cmAgo = setInterval(function () { $$('.cm').forEach(tickAgo); }, 30000);

  /* ---------------------------------------------------------------- Minecraft colour codes (& and the section sign) */
  var MC = { '0': '#000000', '1': '#0000aa', '2': '#00aa00', '3': '#00aaaa', '4': '#aa0000', '5': '#aa00aa', '6': '#ffaa00', '7': '#aaaaaa', '8': '#555555', '9': '#5555ff',
    a: '#55ff55', b: '#55ffff', c: '#ff5555', d: '#ff55ff', e: '#ffff55', f: '#ffffff' };
  function mc(el, text) {
    el.textContent = '';
    var color = '', bold = false, italic = false, under = false, strike = false, buf = '';
    function flush() {
      if (!buf) return;
      var s = h('span', { text: buf });
      if (color) s.style.color = color;
      if (bold) s.style.fontWeight = '700';
      if (italic) s.style.fontStyle = 'italic';
      if (under || strike) s.style.textDecoration = (under ? 'underline ' : '') + (strike ? 'line-through' : '');
      el.appendChild(s);
      buf = '';
    }
    for (var i = 0; i < text.length; i++) {
      var c = text.charAt(i);
      if ((c === '&' || c === '\u00a7') && i + 1 < text.length) {
        var k = text.charAt(i + 1).toLowerCase();
        if (MC[k] || 'klmnor'.indexOf(k) >= 0) {
          flush();
          if (MC[k]) { color = MC[k]; bold = italic = under = strike = false; }
          else if (k === 'l') bold = true; else if (k === 'o') italic = true; else if (k === 'n') under = true; else if (k === 'm') strike = true;
          else if (k === 'r') { color = ''; bold = italic = under = strike = false; }
          i++;
          continue;
        }
      }
      buf += c;
    }
    flush();
  }
  K.mc = mc;
  function initMc(root) {
    $$('[data-cm-mc]', root).forEach(function (n) { mc(n, n.getAttribute('data-cm-mc') || ''); });
    $$('[data-cm-mc-from]', root).forEach(function (n) {
      var src = $(n.getAttribute('data-cm-mc-from'));
      if (!src || n.__cmMc) return;
      n.__cmMc = 1;
      var run = function () { mc(n, src.value || ''); };
      src.addEventListener('input', run);
      run();
    });
  }

  /* ---------------------------------------------------------------- rules text as cards (the same reading as the public form: RuleCards.java) */
  function ruleIcon(title) {
    var s = title.toLowerCase();
    function has() { return Array.prototype.slice.call(arguments).some(function (k) { return s.indexOf(k) >= 0; }); }
    if (has('grief', 'build', 'bau', 'steal', 'stehl', 'raid', 'protect', 'claim')) return 'construction';
    if (has('chat', 'respect', 'respekt', 'toxic', 'language', 'sprache', 'insult', 'beleid', 'behavio', 'verhalt', 'kind', 'nice')) return 'forum';
    if (has('cheat', 'hack', 'mod', 'exploit', 'bug', 'unfair', 'client')) return 'bolt';
    if (has('pvp', 'fight', 'kampf', 'kill', 'combat')) return 'swords';
    if (has('spam', 'advert', 'werbung', 'link')) return 'block';
    if (has('general', 'allgemein', 'the rules', 'regeln')) return 'menu_book';
    if (has('account', 'name', 'skin', 'identity')) return 'badge';
    if (has('redstone', 'farm', 'lag', 'perform')) return 'memory';
    return 'gavel';
  }
  function parseRules(text) {
    var items = [], any = false;
    String(text || '').split('\n').forEach(function (raw) {
      var line = raw.replace(/\t/g, ' ').trim();
      if (!line) return;
      var c = line.charAt(0);
      if (c === '-' || c === '\u2022' || c === '\u2013' || (c === '*' && line.charAt(1) === ' ')) { var b = line.substring(1).trim(); if (b) items.push(['b', b]); }
      else if (line.length > 1 && line.charAt(line.length - 1) === ':') { var hd = line.substring(0, line.length - 1).trim(); if (hd) { items.push(['h', hd]); any = true; } }
      else items.push(['n', line]);
    });
    var cards = [];
    items.forEach(function (it) {
      if (it[0] === 'h') { cards.push({ title: it[1], bullets: [], notes: [] }); return; }
      if (!cards.length) cards.push({ title: any ? 'General' : 'The rules', bullets: [], notes: [] });
      cards[cards.length - 1][it[0] === 'b' ? 'bullets' : 'notes'].push(it[1]);
    });
    return cards.slice(0, 12);
  }
  function initRules(root) {
    $$('[data-cm-rules]', root).forEach(function (box) {
      var src = $(box.getAttribute('data-from'), root);
      if (!src || box.__cmRules) return;
      box.__cmRules = 1;
      function run() {
        box.textContent = '';
        var cards = parseRules(src.value);
        if (!cards.length) { box.appendChild(h('div', { cls: 'cm-note' }, [icon('info'), h('span', { text: t(box.getAttribute('data-empty') || '') })])); return; }
        cards.forEach(function (c) {
          var card = h('div', { cls: 'cm-rule' }, [h('b', null, [icon(ruleIcon(c.title)), h('span', { text: (c.title === 'General' || c.title === 'The rules') ? t(c.title) : c.title })])]);
          if (c.notes.length) c.notes.forEach(function (n) { card.appendChild(h('div', { cls: 'cm-rule-note', text: n })); });
          if (c.bullets.length) card.appendChild(h('ul', null, c.bullets.map(function (b) { return h('li', { text: b }); })));
          box.appendChild(card);
        });
      }
      src.addEventListener('input', run);
      run();
    });
  }

  /* ---------------------------------------------------------------- mirrors: text of a form field shown live elsewhere (data-cm-mirror="<selector>") */
  function initMirrors(root) {
    $$('[data-cm-mirror]', root).forEach(function (n) {
      var src = $(n.getAttribute('data-cm-mirror'), root);
      if (!src || n.__cmMirror) return;
      n.__cmMirror = 1;
      var empty = n.getAttribute('data-empty') || '';
      function run() { var v = src.value.trim(); n.textContent = v || t(empty); n.classList.toggle('is-blank', !v); n.hidden = !v && !empty; }
      src.addEventListener('input', run);
      run();
    });
  }

  /* ---------------------------------------------------------------- tabs */
  function initTabs(root) {
    var tabs = $$('[data-cm-tab]', root), panels = $$('[data-cm-panel]', root);
    if (!tabs.length) return;
    function show(id, keepHash) {
      if (!panels.some(function (p) { return p.getAttribute('data-cm-panel') === id; })) id = tabs[0].getAttribute('data-cm-tab');
      tabs.forEach(function (a) { a.setAttribute('aria-selected', a.getAttribute('data-cm-tab') === id ? 'true' : 'false'); });
      panels.forEach(function (p) {
        var on = p.getAttribute('data-cm-panel') === id;
        if (on && p.hidden) { p.hidden = false; if (!reduce) p.animate([{ opacity: 0, transform: 'translateY(8px)' }, { opacity: 1, transform: 'none' }], { duration: 280, easing: 'cubic-bezier(.2,0,0,1)' }); }
        else p.hidden = !on;
      });
      if (!keepHash) { try { history.replaceState(history.state, '', location.pathname + location.search + '#' + id); } catch (_) { } }
      root.dispatchEvent(new CustomEvent('cm:tab', { detail: id }));
    }
    root.__cmShow = show;
    tabs.forEach(function (a) {
      a.addEventListener('click', function (e) { e.preventDefault(); show(a.getAttribute('data-cm-tab')); });
    });
    var start = (location.hash || '').replace('#', '');
    var preset = tabs.filter(function (a) { return a.getAttribute('aria-selected') === 'true'; })[0];
    show(start && panels.some(function (p) { return p.getAttribute('data-cm-panel') === start; }) ? start : (preset || tabs[0]).getAttribute('data-cm-tab'), true);
    if (w.__cmHash) w.removeEventListener('hashchange', w.__cmHash);
    w.__cmHash = function () {
      var r = $('.cm[data-cm-ready]');
      if (r && r.__cmShow) r.__cmShow((location.hash || '').replace('#', ''), true);
    };
    w.addEventListener('hashchange', w.__cmHash);
    $$('[data-cm-goto]', root).forEach(function (b) {
      b.addEventListener('click', function (e) { e.preventDefault(); show(b.getAttribute('data-cm-goto')); var fc = b.getAttribute('data-cm-focus'); if (fc) setTimeout(function () { var f = $(fc, root); if (f) f.focus(); }, 60); var sc = d.getElementById('dash-content'); if (sc) sc.scrollTo({ top: 0, behavior: reduce ? 'auto' : 'smooth' }); });
    });
  }

  /* ---------------------------------------------------------------- one value per line (questions, reasons) */
  function initLines(root) {
    $$('[data-cm-lines]', root).forEach(function (box) {
      var ta = $('textarea', box);
      if (!ta || box.__cmLines) return;
      box.__cmLines = 1;
      var max = +box.getAttribute('data-max') || 5, width = +box.getAttribute('data-width') || 160, ph = box.getAttribute('data-placeholder') || '';
      var off = box.hasAttribute('data-disabled');
      var rows = h('div', { cls: 'cm-lines' }), add = h('button', { type: 'button', cls: 'cm-btn sm', 'data-k': 'tonal' }, [icon('add'), h('span', { text: t('Add') })]);
      ta.hidden = true;
      function write() {
        ta.value = $$('input', rows).map(function (i) { return i.value.replace(/\s+/g, ' ').trim(); }).filter(Boolean).join('\n');
        ta.dispatchEvent(new Event('input', { bubbles: true }));
        number();
      }
      function number() {
        $$('.cm-line', rows).forEach(function (l, i) { $('.no', l).textContent = String(i + 1); });
        add.disabled = off || rows.children.length >= max;
        add.style.display = off ? 'none' : '';
      }
      function row(v) {
        var inp = h('input', { type: 'text', maxlength: width, placeholder: t(ph), value: v || '', autocomplete: 'off' });
        if (off) inp.disabled = true;
        inp.addEventListener('input', write);
        inp.addEventListener('keydown', function (e) {
          if (e.key === 'Enter') { e.preventDefault(); if (rows.children.length < max) { var r = row(''); rows.appendChild(r); $('input', r).focus(); number(); } }
          if (e.key === 'Backspace' && !inp.value && rows.children.length > 1) { e.preventDefault(); var prev = inp.parentNode.previousSibling; inp.parentNode.remove(); write(); if (prev) $('input', prev).focus(); }
        });
        var rm = h('button', { type: 'button', cls: 'cm-btn', 'data-k': 'icon', 'aria-label': t('Remove') }, [icon('close')]);
        rm.addEventListener('click', function () { rm.parentNode.remove(); write(); });
        if (off) rm.style.display = 'none';
        return h('div', { cls: 'cm-line' }, [h('span', { cls: 'no', text: '1' }), inp, rm]);
      }
      function build() {
        rows.textContent = '';
        var vals = ta.value.split('\n').map(function (s) { return s.trim(); }).filter(Boolean).slice(0, max);
        if (!vals.length) vals = [''];
        vals.forEach(function (v) { rows.appendChild(row(v)); });
        number();
      }
      add.addEventListener('click', function () { var r = row(''); rows.appendChild(r); number(); $('input', r).focus(); });
      box.appendChild(rows);
      box.appendChild(add);
      box.__cmRebuild = build;
      build();
    });
  }

  /* ---------------------------------------------------------------- settings forms: unsaved changes */
  function initForms(root) {
    var forms = $$('form[data-cm-form]', root);
    if (!forms.length) return;
    var dirtyAny = function () { return forms.some(function (f) { return f.__cmDirty; }); };
    forms.forEach(function (form) {
      var bar = $('[data-cm-savebar]', form) || $('[data-cm-savebar]', form.parentNode);
      var text = bar && $('[data-cm-savetext]', bar);
      var snap = function () { return new URLSearchParams(new FormData(form)).toString(); };
      var base = snap();
      function check() {
        var dirty = snap() !== base;
        form.__cmDirty = dirty;
        if (bar) { bar.setAttribute('data-state', dirty ? 'dirty' : 'clean'); if (text) text.textContent = dirty ? t('You have unsaved changes') : t('All changes saved'); }
        w.m3 = w.m3 || {};
        w.m3.leaveGuard = dirtyAny() ? function () { return dirtyAny(); } : null;
      }
      form.addEventListener('input', check);
      form.addEventListener('change', check);
      form.addEventListener('submit', function () { form.__cmDirty = false; if (w.m3) w.m3.leaveGuard = null; });
      var discard = $('[data-cm-discard]', form);
      if (discard) discard.addEventListener('click', function () {
        form.reset();
        $$('[data-cm-lines]', form).forEach(function (b) { if (b.__cmRebuild) b.__cmRebuild(); });
        $$('input,textarea,select', form).forEach(function (el) { el.dispatchEvent(new Event('input', { bubbles: true })); });
        check();
      });
      if (bar) bar.setAttribute('data-state', 'clean');
    });
  }

  /* ---------------------------------------------------------------- snackbar with undo */
  var snackEl = null, snackTimer = 0;
  function snackClose(instant) {
    clearTimeout(snackTimer);
    var el = snackEl;
    snackEl = null;
    if (!el) return;
    if (instant || reduce) { el.remove(); return; }
    el.classList.add('out');
    setTimeout(function () { el.remove(); }, 210);
  }
  function snack(text, opts) {
    opts = opts || {};
    snackClose(true);
    var el = h('div', { cls: 'cm-snack', role: 'status', 'aria-live': 'polite', 'data-tone': opts.error ? 'err' : '' });
    el.style.setProperty('--ms', (opts.ms || 6000) + 'ms');
    el.appendChild(h('span', { cls: 't', text: text }));
    if (opts.action) {
      var b = h('button', { type: 'button' }, [icon('undo'), h('span', { text: opts.action })]);
      b.addEventListener('click', function () { snackClose(); if (opts.onAction) opts.onAction(); });
      el.appendChild(b);
      if (opts.ms) el.appendChild(h('span', { cls: 'bar' }));
    }
    (d.getElementById('m3-root') || d.body).appendChild(el);
    snackEl = el;
    if (opts.ms) snackTimer = setTimeout(function () { snackClose(); }, opts.ms + 200);
    else if (!opts.sticky) snackTimer = setTimeout(function () { snackClose(); }, 3800);
    return el;
  }
  K.snack = snack;

  /* ---------------------------------------------------------------- the work queue */
  function Queue(root, el) {
    var q = this;
    q.root = root; q.el = el;
    q.kind = el.getAttribute('data-kind') || '';
    q.postUrl = el.getAttribute('data-post') || '';
    q.undoMs = +el.getAttribute('data-undo-ms') || 6000;
    q.pending = [];
    q.sel = '';
    q.search = '';
    q.list = $('[data-cm-items]', el);
    q.stage = $('[data-cm-stage]', el);
    q.fetching = false;
    q.bind();
    var first = q.visible()[0];
    var want = '';
    try { want = sessionStorage.getItem('cm.sel.' + q.kind) || ''; } catch (_) { }
    if (want && q.item(want)) q.select(want, false, true);
    else if (first) q.select(first.getAttribute('data-cm-item'), false, true);
    else q.sync();
  }
  Queue.prototype.items = function () { return $$('[data-cm-item]:not(.is-gone)', this.list); };
  Queue.prototype.visible = function () { return this.items().filter(function (i) { return !i.hidden; }); };
  Queue.prototype.item = function (id) { return $('[data-cm-item="' + cssId(id) + '"]', this.list); };
  Queue.prototype.detail = function (id) { return $('[data-cm-detail="' + cssId(id) + '"]', this.stage); };
  function cssId(id) { return String(id).replace(/[^A-Za-z0-9_-]/g, ''); }

  Queue.prototype.bind = function () {
    var q = this, el = q.el;
    el.addEventListener('click', function (e) {
      var li = e.target.closest('[data-cm-item]');
      if (li && q.list.contains(li)) { q.select(li.getAttribute('data-cm-item'), true); return; }
      var back = e.target.closest('[data-cm-back]');
      if (back) { el.removeAttribute('data-open'); return; }
      var tog = e.target.closest('[data-cm-toggle]');
      if (tog) { e.preventDefault(); q.toggleSheet(tog.getAttribute('data-cm-toggle'), tog); return; }
      var rc = e.target.closest('[data-cm-reason]');
      if (rc) { e.preventDefault(); q.pickReason(rc); return; }
      var cd = e.target.closest('[data-cm-cd]');
      if (cd) { e.preventDefault(); q.pickCooldown(cd); return; }
    });
    el.addEventListener('submit', function (e) {
      var form = e.target.closest('form[data-cm-decide]');
      if (!form) return;
      if (e.submitter && e.submitter.hasAttribute('formaction')) return;
      e.preventDefault();
      q.submit(form, e.submitter);
    });
    el.addEventListener('input', function (e) {
      if (e.target.matches('[data-cm-search]')) { q.search = e.target.value.toLowerCase().trim(); q.filter(); return; }
      var ta = e.target.closest('textarea[name="reason"]');
      if (ta) q.reasonTyped(ta);
    });
  };

  Queue.prototype.filter = function () {
    var q = this;
    q.items().forEach(function (li) {
      var hit = !q.search || (li.getAttribute('data-q') || '').toLowerCase().indexOf(q.search) >= 0;
      li.hidden = !hit;
    });
    var none = $('[data-cm-nomatch]', q.el);
    if (none) none.hidden = q.visible().length > 0 || !q.items().length;
    if (q.sel && q.item(q.sel) && q.item(q.sel).hidden) { var f = q.visible()[0]; if (f) q.select(f.getAttribute('data-cm-item'), false); }
  };

  Queue.prototype.select = function (id, user, quiet) {
    var q = this, li = q.item(id);
    if (!li) return;
    q.sel = id;
    try { sessionStorage.setItem('cm.sel.' + q.kind, id); } catch (_) { }
    q.items().forEach(function (i) { i.setAttribute('aria-selected', i === li ? 'true' : 'false'); });
    $$('[data-cm-detail]', q.stage).forEach(function (dt) { dt.hidden = dt.getAttribute('data-cm-detail') !== id; });
    var dt = q.detail(id);
    if (dt) { heads(dt); tickAgo(dt); initMc(dt); }
    var empty = $('[data-cm-nothing]', q.el);
    if (empty) empty.hidden = true;
    if (user) {
      if (w.matchMedia && w.matchMedia('(max-width: 860px)').matches) { q.el.setAttribute('data-open', '1'); q.stage.scrollTop = 0; }
    }
    if (!quiet && li.scrollIntoView) li.scrollIntoView({ block: 'nearest', behavior: reduce ? 'auto' : 'smooth' });
    q.root.dispatchEvent(new CustomEvent('cm:select', { detail: { id: id, el: dt } }));
  };

  Queue.prototype.sync = function () {
    var q = this, n = q.items().length;
    var empty = $('[data-cm-nothing]', q.el);
    if (empty) empty.hidden = n > 0;
    q.stage.classList.toggle('is-empty', n === 0);
    if (!n) $$('[data-cm-detail]', q.stage).forEach(function (dt) { dt.hidden = true; });
    $$('[data-cm-live="count"]', q.root).forEach(function (c) { c.textContent = String(n); });
  };

  Queue.prototype.move = function (dir) {
    var q = this, vis = q.visible();
    if (!vis.length) return;
    var i = vis.findIndex(function (li) { return li.getAttribute('data-cm-item') === q.sel; });
    var next = vis[Math.max(0, Math.min(vis.length - 1, i < 0 ? 0 : i + dir))];
    q.select(next.getAttribute('data-cm-item'), false);
  };

  Queue.prototype.neighbor = function (id) {
    var vis = this.visible(), i = vis.findIndex(function (li) { return li.getAttribute('data-cm-item') === id; });
    var n = vis[i + 1] || vis[i - 1];
    return n ? n.getAttribute('data-cm-item') : '';
  };

  /* the reject sheet and the reason chips */
  Queue.prototype.toggleSheet = function (name, btn) {
    var dt = btn.closest('[data-cm-detail]');
    if (!dt) return;
    var sheet = $('[data-cm-sheet="' + name + '"]', dt);
    if (!sheet) return;
    var open = sheet.hidden;
    sheet.hidden = !open;
    btn.setAttribute('aria-expanded', open ? 'true' : 'false');
    if (open) {
      var ta = $('textarea[name="reason"]', sheet);
      if (ta) { this.reasonTyped(ta); setTimeout(function () { ta.focus(); }, 30); }
      var pc = $('[data-cm-cd][aria-pressed="true"]', sheet);
      if (pc) this.pickCooldown(pc);
      if (sheet.scrollIntoView) sheet.scrollIntoView({ block: 'nearest', behavior: reduce ? 'auto' : 'smooth' });
    }
  };
  Queue.prototype.pickReason = function (chip) {
    var sheet = chip.closest('[data-cm-sheet]'), ta = $('textarea[name="reason"]', sheet);
    if (!ta) return;
    var on = chip.getAttribute('aria-pressed') === 'true';
    $$('[data-cm-reason]', sheet).forEach(function (c) { c.setAttribute('aria-pressed', 'false'); });
    ta.value = on ? '' : chip.getAttribute('data-text') || '';
    if (!on) chip.setAttribute('aria-pressed', 'true');
    this.reasonTyped(ta);
    ta.focus();
  };
  Queue.prototype.reasonTyped = function (ta) {
    var sheet = ta.closest('[data-cm-sheet]');
    if (!sheet) return;
    $$('[data-cm-reason]', sheet).forEach(function (c) { c.setAttribute('aria-pressed', c.getAttribute('data-text') === ta.value ? 'true' : 'false'); });
    var out = $('[data-cm-prev-reason]', sheet);
    if (out) out.textContent = ta.value;
    var cnt = $('[data-cm-count]', sheet);
    if (cnt) cnt.textContent = ta.value.length + ' / ' + (ta.getAttribute('maxlength') || 300);
  };
  Queue.prototype.pickCooldown = function (chip) {
    var sheet = chip.closest('[data-cm-sheet]');
    var days = +chip.getAttribute('data-days');
    var inp = $('input[name="cooldown"]', sheet);
    if (inp) inp.value = String(days);
    $$('[data-cm-cd]', sheet).forEach(function (c) { c.setAttribute('aria-pressed', c === chip ? 'true' : 'false'); });
    var out = $('[data-cm-prev-cd]', sheet);
    if (out) {
      if (days <= 0) out.textContent = t('They can send a new appeal right away.');
      else {
        var when = new Date(Date.now() + days * 86400000);
        out.textContent = tf('A new appeal is possible from {0}.', when.toLocaleDateString(undefined, { year: 'numeric', month: 'short', day: 'numeric' }));
      }
    }
  };

  /* a decision: optimistic, committed after the undo window (or at once when the page is left) */
  Queue.prototype.submit = function (form, submitter) {
    var q = this;
    var decision = (submitter && submitter.value) || '';
    if (!decision) return;
    var params = new URLSearchParams(new FormData(form));
    params.set('decision', decision);
    var reasonField = form.elements.reason;
    if (decision === 'reject' && reasonField && !reasonField.value.trim()) {
      reasonField.focus();
      if (reasonField.animate && !reduce) reasonField.animate([{ transform: 'translateX(0)' }, { transform: 'translateX(-6px)' }, { transform: 'translateX(6px)' }, { transform: 'translateX(0)' }], { duration: 260 });
      var host = reasonField.closest('.m3-field') || reasonField;
      var box = host.parentNode;
      var msg = $('.cm-field-err', box);
      if (!msg) { msg = h('div', { cls: 'cm-field-err', role: 'alert' }, [icon('error'), h('span', { text: t('Write a reason or pick one of the presets.') })]); host.insertAdjacentElement('afterend', msg); }
      box.classList.add('cm-invalid');
      reasonField.setAttribute('aria-invalid', 'true');
      if (host.scrollIntoView) host.scrollIntoView({ block: 'center', behavior: reduce ? 'auto' : 'smooth' });
      var clear = function () { box.classList.remove('cm-invalid'); reasonField.removeAttribute('aria-invalid'); var m2 = $('.cm-field-err', box); if (m2) m2.remove(); reasonField.removeEventListener('input', clear); };
      reasonField.addEventListener('input', clear);
      return;
    }
    var confirmText = submitter && submitter.getAttribute('data-confirm-title');
    var go = function () { q.begin(form.elements.id.value, decision, params, submitter); };
    if (confirmText && w.m3 && w.m3.ask) {
      w.m3.ask({ icon: submitter.getAttribute('data-confirm-icon') || 'help', title: confirmText, body: submitter.getAttribute('data-confirm-body') || '', cta: submitter.getAttribute('data-confirm-cta') || t('Confirm'), danger: false }).then(function (ok) { if (ok) go(); });
    } else go();
  };

  Queue.prototype.begin = function (id, decision, params, submitter) {
    var q = this, li = q.item(id);
    if (!li) return;
    q.flush();
    var name = li.getAttribute('data-name') || '';
    var next = q.neighbor(id);
    li.classList.add('is-gone');
    var dt = q.detail(id);
    if (dt) dt.hidden = true;
    q.el.removeAttribute('data-open');
    if (next) q.select(next, false); else { q.sel = ''; q.sync(); }
    var label = (submitter && submitter.getAttribute('data-done')) || '';
    var msg = label ? tf(label, name) : tf('{0}: decision saved', name);
    var p = { id: id, name: name, params: params, li: li, done: false };
    p.timer = setTimeout(function () { q.commit(p); }, q.undoMs);
    q.pending.push(p);
    snack(msg, { action: t('Undo'), ms: q.undoMs, onAction: function () { q.undo(p); } });
    q.sync();
  };

  Queue.prototype.undo = function (p) {
    var q = this;
    if (p.done) return;
    clearTimeout(p.timer);
    q.pending = q.pending.filter(function (x) { return x !== p; });
    p.li.classList.remove('is-gone');
    q.select(p.id, false);
    q.sync();
    q.filter();
  };

  Queue.prototype.undoLast = function () {
    var p = this.pending[this.pending.length - 1];
    if (p) { snackClose(true); this.undo(p); }
  };

  Queue.prototype.commit = function (p, keepalive) {
    var q = this;
    if (p.done) return Promise.resolve();
    p.done = true;
    clearTimeout(p.timer);
    q.pending = q.pending.filter(function (x) { return x !== p; });
    if (snackEl && q.pending.length === 0) snackClose();
    return post(q.postUrl, p.params, keepalive).then(function (r) {
      return r.json().catch(function () { return { ok: false, message: t('Request failed. Please try again.') }; });
    }).then(function (res) {
      if (res && res.ok) {
        p.li.remove();
        var dt = q.detail(p.id);
        if (dt) dt.remove();
        toast(res.message || tf('{0}: decision saved', p.name));
        q.sync();
        q.refresh();
      } else {
        p.li.classList.remove('is-gone');
        if (!q.sel) q.select(p.id, false);
        q.sync();
        toast((res && res.message) || t('Request failed. Please try again.'), true);
        q.refresh();
      }
    }).catch(function () {
      p.li.classList.remove('is-gone');
      q.sync();
      toast(t('Request failed. Please try again.'), true);
    });
  };

  Queue.prototype.flush = function (keepalive) {
    var q = this;
    q.pending.slice().forEach(function (p) { q.commit(p, keepalive); });
  };

  /* refresh: fetch the page again and bring the lists, details, history and counters up to date without touching what the staff member is doing */
  Queue.prototype.refresh = function () {
    var q = this;
    if (q.fetching || d.hidden) return Promise.resolve();
    q.fetching = true;
    return fetch(location.pathname + location.search, { credentials: 'same-origin', cache: 'no-store', headers: { 'X-Requested-With': 'dash-mutation' } }).then(function (r) {
      if (!r.ok) throw new Error(r.status);
      return r.text();
    }).then(function (html) {
      var doc = new DOMParser().parseFromString(html, 'text/html');
      var page = $('.cm[data-cm-page="' + q.root.getAttribute('data-cm-page') + '"]', doc);
      if (!page) return;
      q.apply(page, doc);
    }).catch(function () { }).then(function () { q.fetching = false; });
  };

  Queue.prototype.apply = function (page, doc) {
    var q = this, fresh = $('[data-cm-items]', page), freshStage = $('[data-cm-stage]', page);
    if (!fresh || !freshStage) return;
    var hidden = {};
    q.pending.forEach(function (p) { hidden[p.id] = 1; });
    var have = {};
    q.items().forEach(function (li) { have[li.getAttribute('data-cm-item')] = li; });
    var added = [];
    var ref = $('[data-cm-item]', q.list);
    $$('[data-cm-item]', fresh).forEach(function (nl) {
      var id = nl.getAttribute('data-cm-item');
      if (have[id]) {
        have[id].__keep = 1;
        var oldSig = have[id].getAttribute('data-sig'), newSig = nl.getAttribute('data-sig');
        if (newSig && oldSig !== newSig) {
          // the ticket changed on the server (a reply, a status): swap its row and its conversation, unless somebody is typing in it
          var cur = q.detail(id), fd = $('[data-cm-detail="' + cssId(id) + '"]', freshStage);
          if (fd && !(cur && $$('textarea', cur).some(function (t) { return t.value.trim(); }))) {
            var hadFocus = cur && cur.contains(d.activeElement);
            var wasSel = q.sel === id, hid = cur ? cur.hidden : true;
            var nli = d.importNode(nl, true);
            nli.setAttribute('aria-selected', have[id].getAttribute('aria-selected'));
            have[id].replaceWith(nli); nli.__keep = 1; have[id] = nli;
            var ndt = d.importNode(fd, true); ndt.hidden = hid;
            if (cur) cur.replaceWith(ndt); else q.stage.appendChild(ndt);
            if (wasSel) { heads(ndt); tickAgo(ndt); var th = $('[data-cm-thread]', ndt); if (th && th.parentNode) th.parentNode.scrollTop = th.parentNode.scrollHeight; if (hadFocus) { var nta = $('textarea', ndt); if (nta) nta.focus({ preventScroll: true }); } }
            heads(nli);
          }
        }
        return;
      }
      if (hidden[id] || q.item(id)) return;
      var li = d.importNode(nl, true);
      li.classList.add('is-new');
      q.list.appendChild(li);
      var dt = $('[data-cm-detail="' + cssId(id) + '"]', freshStage);
      if (dt) { var ndt = d.importNode(dt, true); ndt.hidden = true; q.stage.appendChild(ndt); }
      added.push(li.getAttribute('data-name') || '');
    });
    q.items().forEach(function (li) {
      var id = li.getAttribute('data-cm-item');
      if (!li.__keep && !hidden[id]) {
        var nl = $('[data-cm-item="' + cssId(id) + '"]', fresh);
        if (!nl) { var dt2 = q.detail(id); li.remove(); if (dt2) dt2.remove(); if (q.sel === id) { q.sel = ''; } }
      }
      li.__keep = 0;
    });
    // order as on the server
    var order = $$('[data-cm-item]', fresh).map(function (n) { return n.getAttribute('data-cm-item'); });
    order.forEach(function (id) { var li = q.item(id); if (li) q.list.appendChild(li); });
    // history and other regions
    $$('[data-cm-region]', page).forEach(function (nr) {
      var name = nr.getAttribute('data-cm-region');
      var cr = $('[data-cm-region="' + name + '"]', q.root);
      if (cr && cr.innerHTML !== nr.innerHTML) { cr.innerHTML = nr.innerHTML; heads(cr); tickAgo(cr); }
    });
    // counters and tab numbers
    $$('[data-cm-live]', page).forEach(function (n) {
      var key = n.getAttribute('data-cm-live');
      $$('[data-cm-live="' + key + '"]', q.root).forEach(function (c) {
        if (c.textContent !== n.textContent) { c.textContent = n.textContent; if (c.classList.contains('n') && n.hasAttribute('data-hot')) c.setAttribute('data-hot', ''); else if (c.classList.contains('n')) c.removeAttribute('data-hot'); }
      });
    });
    syncNav(doc);
    heads(q.el);
    tickAgo(q.root);
    if (!q.sel || !q.item(q.sel)) { var f = q.visible()[0]; if (f) q.select(f.getAttribute('data-cm-item'), false, true); }
    q.sync();
    q.filter();
    if (added.length) toast(added.length === 1 ? tf('New: {0}', added[0]) : tf('{0} new in the queue', added.length));
  };

  function syncNav(doc) {
    $$('[data-m3-nav]').forEach(function (a) {
      var path = a.getAttribute('data-m3-nav');
      var host = a.closest('nav,aside,[id^="m3-"]');
      var id = host && host.id;
      var other = id && $('#' + id + ' [data-m3-nav="' + path + '"]', doc);
      if (!other) return;
      var ci = $('.m3-ind', a), ni = $('.m3-ind', other);
      if (ci && ni && ci.innerHTML !== ni.innerHTML) ci.innerHTML = ni.innerHTML;
    });
  }
  K.syncNav = syncNav;

  /* keyboard: one handler for the page; it talks to the queue that is on screen */
  function keys(e) {
    var root = $('.cm[data-cm-ready]');
    if (!root || !root.__cmQueue) return;
    if (e.defaultPrevented || e.metaKey || e.ctrlKey || e.altKey) return;
    var tg = e.target, tag = tg && tg.tagName;
    var typing = tag === 'INPUT' || tag === 'TEXTAREA' || tag === 'SELECT' || (tg && tg.isContentEditable);
    var q = root.__cmQueue;
    if (typing) {
      if (e.key === 'Escape') { tg.blur(); var sheet = tg.closest && tg.closest('[data-cm-sheet]'); if (sheet) { var tb = $('[data-cm-toggle="' + sheet.getAttribute('data-cm-sheet') + '"]', sheet.closest('[data-cm-detail]')); if (tb) q.toggleSheet(sheet.getAttribute('data-cm-sheet'), tb); } }
      else if (e.key === 'Enter' && (e.ctrlKey || e.metaKey)) { /* handled by the form */ }
      return;
    }
    // the panel hides tabs not on screen: only act when the queue panel is visible
    var panel = q.el.closest('[data-cm-panel]');
    if (panel && panel.hidden) return;
    var k = e.key.toLowerCase();
    if (k === 'j' || e.key === 'ArrowDown') { e.preventDefault(); q.move(1); return; }
    if (k === 'k' || e.key === 'ArrowUp') { e.preventDefault(); q.move(-1); return; }
    if (k === '/') { var s = $('[data-cm-search]', q.el); if (s) { e.preventDefault(); s.focus(); } return; }
    if (k === 'z') { e.preventDefault(); q.undoLast(); return; }
    if (e.key === 'Escape') { q.el.removeAttribute('data-open'); return; }
    var dt = q.sel && q.detail(q.sel);
    if (!dt || dt.hidden) return;
    var hit = $$('[data-cm-key]', dt).filter(function (b) { return b.getAttribute('data-cm-key').toLowerCase() === k && !b.disabled && b.offsetParent !== null; })[0];
    if (hit) { e.preventDefault(); if (hit.tagName === 'TEXTAREA') hit.focus(); else hit.click(); }
  }
  if (w.__cmKeys) d.removeEventListener('keydown', w.__cmKeys);
  w.__cmKeys = keys;
  d.addEventListener('keydown', keys);

  /* leaving the page with decisions waiting for their undo window: send them now */
  function leave() { $$('.cm[data-cm-ready]').forEach(function (r) { if (r.__cmQueue) r.__cmQueue.flush(true); }); }
  if (w.__cmLeave) { w.removeEventListener('pagehide', w.__cmLeave); d.removeEventListener('visibilitychange', w.__cmVis); d.removeEventListener('click', w.__cmLink, true); }
  w.__cmLeave = leave;
  w.__cmVis = function () { if (d.hidden) leave(); };
  w.__cmLink = function (e) {
    var a = e.target.closest && e.target.closest('a[href]');
    if (a && !a.closest('.cm-queue') && a.getAttribute('href').charAt(0) !== '#' && a.target !== '_blank') leave();
  };
  w.addEventListener('pagehide', leave);
  d.addEventListener('visibilitychange', w.__cmVis);
  d.addEventListener('click', w.__cmLink, true);

  /* ---------------------------------------------------------------- boot */
  K.boot = function () {
    $$('.cm:not([data-cm-ready])').forEach(function (root) {
      root.setAttribute('data-cm-ready', '1');
      root.classList.add('cm-js');
      initTabs(root);
      initLines(root);
      initForms(root);
      initMc(root);
      initRules(root);
      initMirrors(root);
      tickAgo(root);
      heads(root);
      var qel = $('[data-cm-queue]', root);
      if (qel) {
        root.__cmQueue = new Queue(root, qel);
        var poll = +qel.getAttribute('data-poll') || 0;
        if (poll > 0) {
          if (w.__cmPoll) clearInterval(w.__cmPoll);
          w.__cmPoll = setInterval(function () {
            var r = $('.cm[data-cm-ready]');
            if (r && r.__cmQueue && !r.__cmQueue.pending.length && !d.hidden) r.__cmQueue.refresh();
            else if (!r) clearInterval(w.__cmPoll);
          }, poll * 1000);
        }
      }
      var page = K.pages[root.getAttribute('data-cm-page')];
      if (page) page(root, K);
    });
  };
})(__cmKit);
