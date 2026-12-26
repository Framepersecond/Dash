/* Shared helpers of the admin "people and world" pages. Every text goes through t()/tf() so the panel's language
   runtime can translate it; nothing from the server is ever written as HTML (textContent only). */
(function () {
  'use strict';
  var d = document;
  function t(s) { return window.__dashT ? window.__dashT(s) : s; }
  function tf(tpl) {
    var a = Array.prototype.slice.call(arguments, 1), s = t(tpl);
    a.forEach(function (v, i) { s = s.split('{' + i + '}').join(String(v)); });
    return s;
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
  function icon(name) { return h('span', { cls: 'material-symbols-rounded', 'aria-hidden': 'true', text: name }); }
  function reduced() { return !!(window.m3 && m3.reduced ? m3.reduced() : (window.matchMedia && matchMedia('(prefers-reduced-motion: reduce)').matches)); }
  function store(key, val) {
    try {
      if (val === undefined) return window.m3 && m3.store ? m3.store(key) : localStorage.getItem(key);
      if (window.m3 && m3.store) m3.store(key, val); else localStorage.setItem(key, val);
    } catch (_) { }
    return null;
  }
  function toast(msg, err) { if (window.m3 && m3.toast) m3.toast(msg, err ? { error: true } : undefined); }
  function stagger(nodes) {
    [].forEach.call(nodes, function (n, i) { n.style.setProperty('--n', Math.min(i, 14)); });
  }

  /* copy buttons: <button data-copy="text"> */
  d.addEventListener('click', function (e) {
    var b = e.target.closest && e.target.closest('[data-copy]');
    if (!b || !b.closest('.adp')) return;
    e.preventDefault();
    var text = b.getAttribute('data-copy');
    function done() {
      b.setAttribute('data-done', '1');
      var ic = b.querySelector('.material-symbols-rounded');
      if (ic) { b.__ic = b.__ic || ic.textContent; ic.textContent = 'check'; }
      toast(t('Copied'));
      setTimeout(function () { b.removeAttribute('data-done'); if (ic && b.__ic) ic.textContent = b.__ic; }, 1400);
    }
    if (navigator.clipboard && navigator.clipboard.writeText) navigator.clipboard.writeText(text).then(done, function () { });
    else { var ta = h('textarea', { style: 'position:fixed;opacity:0' }); ta.value = text; d.body.appendChild(ta); ta.select(); try { d.execCommand('copy'); done(); } catch (_) { } ta.remove(); }
  });

  /* switch that shows or hides IP addresses on the page, remembered per browser */
  function ipSwitch(btn, root) {
    if (!btn || !root) return;
    var label = btn.querySelector('span:last-child'), ic = btn.querySelector('.material-symbols-rounded');
    function set(on) {
      root.classList.toggle('adp-show-ip', on);
      btn.setAttribute('aria-pressed', String(on));
      if (ic) ic.textContent = on ? 'visibility_off' : 'visibility';
      if (label) label.textContent = t(on ? 'Hide IPs' : 'Show IPs');
    }
    set(store('dash.players.ip') === '1');
    btn.addEventListener('click', function () { var on = !root.classList.contains('adp-show-ip'); set(on); store('dash.players.ip', on ? '1' : '0'); });
  }

  /* the 3D skin sheet: <button data-skin-uuid data-skin-name> */
  function skinSheet(uuid, name, profileHref) {
    var host = d.getElementById('m3-root') || d.body, scrim = h('div', { cls: 'adp-sheet-scrim' }), wrap = h('div', { cls: 'adp-sheet-wrap' }), viewer = null;
    var canvas = h('canvas', { width: '280', height: '340', 'aria-label': tf('3D skin of {0}', name) });
    var flat = h('img', { alt: '', hidden: true, style: 'max-height:320px;image-rendering:pixelated' });
    var title = h('h3', { id: 'adp-skin-title', text: name });
    var close = h('button', { cls: 'adp-btn', type: 'button', text: t('Close') });
    var kids = [title, canvas, flat];
    var row = h('div', { cls: 'adp-sheet-row' });
    if (profileHref) row.appendChild(h('a', { cls: 'adp-btn m3b', 'data-kind': 'tonal', href: profileHref }, [icon('person'), h('span', { text: t('Profile') })]));
    row.appendChild(close);
    kids.push(row);
    var sheet = h('div', { cls: 'adp-sheet', role: 'dialog', 'aria-modal': 'true', 'aria-labelledby': 'adp-skin-title' }, kids);
    wrap.appendChild(sheet); host.appendChild(scrim); host.appendChild(wrap);
    if (window.m3 && m3.skin3d) m3.skin3d({ canvas: canvas, img: flat, name: name, uuid: uuid, width: 280, height: 340 }).then(function (v) { viewer = v; });
    var opener = d.activeElement;
    function end() {
      if (viewer) { try { viewer.dispose(); } catch (_) { } }
      d.removeEventListener('keydown', key);
      scrim.remove(); wrap.remove();
      if (opener && opener.focus && opener.isConnected) opener.focus({ preventScroll: true });
    }
    function key(e) { if (e.key === 'Escape') end(); }
    d.addEventListener('keydown', key);
    scrim.addEventListener('click', end); close.addEventListener('click', end);
    if (window.m3 && m3.onLeave) m3.onLeave(end);
    setTimeout(function () { try { close.focus({ preventScroll: true }); } catch (_) { } }, 30);
  }
  function bindSkins(root) {
    root.addEventListener('click', function (e) {
      var b = e.target.closest('[data-skin-uuid]');
      if (!b) return;
      e.preventDefault();
      var n = b.getAttribute('data-skin-name');
      skinSheet(b.getAttribute('data-skin-uuid'), n, window.m3 && m3.url ? m3.url('/players/' + encodeURIComponent(n) + '/profile') : '/players/' + encodeURIComponent(n) + '/profile');
    });
  }

  /* segmented tabs that show panels: tabs [data-adp-tab], panels [data-adp-panel]; the hash keeps the choice */
  function tabs(root, opts) {
    opts = opts || {};
    var bs = [].slice.call(root.querySelectorAll('[data-adp-tab]')), ps = [].slice.call(root.querySelectorAll('[data-adp-panel]'));
    if (!bs.length) return null;
    function show(id, animate, keepHash) {
      if (!bs.some(function (b) { return b.getAttribute('data-adp-tab') === id; })) id = bs[0].getAttribute('data-adp-tab');
      bs.forEach(function (b) { var on = b.getAttribute('data-adp-tab') === id; b.setAttribute('aria-selected', String(on)); b.tabIndex = on ? 0 : -1; });
      ps.forEach(function (p) {
        var on = p.getAttribute('data-adp-panel') === id;
        if (on && p.hidden && animate && !reduced() && p.animate) p.animate([{ opacity: 0, transform: 'translateY(10px)' }, { opacity: 1, transform: 'none' }], { duration: 260, easing: 'cubic-bezier(.2,0,0,1)' });
        p.hidden = !on;
      });
      if (!keepHash) { try { history.replaceState(history.state, '', location.pathname + location.search + (id === bs[0].getAttribute('data-adp-tab') ? '' : '#' + id)); } catch (_) { } }
      if (opts.onShow) opts.onShow(id);
    }
    bs.forEach(function (b, i) {
      b.addEventListener('click', function () { show(b.getAttribute('data-adp-tab'), true); });
      b.addEventListener('keydown', function (e) {
        var j = e.key === 'ArrowRight' ? i + 1 : e.key === 'ArrowLeft' ? i - 1 : -1;
        if (j < 0) return;
        j = (j + bs.length) % bs.length; e.preventDefault(); bs[j].focus(); show(bs[j].getAttribute('data-adp-tab'), true);
      });
    });
    var first = (location.hash || '').replace('#', '');
    show(first, false, true);
    return { show: show };
  }

  /* durations: the server writes "3 h 5 min" in English and the value in data-ms; here it is written in the reader's language */
  function dur(ms) {
    var m = Math.floor(Math.max(0, ms) / 60000);
    if (m < 1) return t('<1 min');
    var days = Math.floor(m / 1440), hrs = Math.floor((m % 1440) / 60), min = m % 60, out = [];
    if (days >= 365) { out.push(tf('{0} y', Math.floor(days / 365))); if (days % 365) out.push(tf('{0} d', days % 365)); }
    else if (days > 0) { out.push(tf('{0} d', days)); if (hrs) out.push(tf('{0} h', hrs)); }
    else if (hrs > 0) { out.push(tf('{0} h', hrs)); if (min) out.push(tf('{0} min', min)); }
    else out.push(tf('{0} min', min));
    return out.join(' ');
  }
  function durations(root) {
    [].forEach.call((root || d).querySelectorAll('.adp-dur[data-ms]'), function (n) {
      var v = dur(+n.getAttribute('data-ms')), key = n.getAttribute('data-ms') + '|' + (window.__dashLang || 'en');
      if (n.__dk === key && n.textContent === v) return;
      n.__dk = key;
      if (n.textContent !== v) n.textContent = v;
    });
  }
  var durBusy = false;
  function scheduleDur() { if (durBusy) return; durBusy = true; setTimeout(function () { durBusy = false; durations(); }, 30); }
  if (d.readyState === 'loading') d.addEventListener('DOMContentLoaded', function () { durations(); }); else durations();
  try { new MutationObserver(scheduleDur).observe(d.body || d.documentElement, { childList: true, subtree: true }); } catch (_) { }

  window.Adp = { dur: dur, durations: durations, t: t, tf: tf, h: h, icon: icon, reduced: reduced, store: store, toast: toast, stagger: stagger, ipSwitch: ipSwitch, bindSkins: bindSkins, tabs: tabs, skinSheet: skinSheet };
})();
