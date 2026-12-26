/* Players page: tab switch, search, online sort, compact list, live refresh of the online list. */
(function () {
  'use strict';
  var A = window.Adp, d = document, root = d.getElementById('adp-root');
  if (!root || root.__adp) return;
  root.__adp = 1;
  var t = A.t;
  var q = d.getElementById('adp-q'), tab = root.getAttribute('data-tab') || 'online';
  var onlineGrid = d.getElementById('adp-online'), offlineGrid = d.getElementById('adp-offline'), emptyHost = d.getElementById('adp-empty');
  var sortOnline = d.getElementById('adp-sort-online'), sortOffline = d.getElementById('adp-sort-offline');
  var tabs = [].slice.call(root.querySelectorAll('[data-adp-tab]'));

  function cards(grid) { return [].slice.call(grid.querySelectorAll('[data-adp-card]')); }

  function sortOnlineCards() {
    var by = sortOnline.value, list = cards(onlineGrid);
    list.sort(function (a, b) {
      if (by === 'name') return a.getAttribute('data-nm') < b.getAttribute('data-nm') ? -1 : 1;
      if (by === 'ping') return (+a.getAttribute('data-ping')) - (+b.getAttribute('data-ping'));
      if (by === 'playtime') return (+b.getAttribute('data-play')) - (+a.getAttribute('data-play'));
      return (+b.getAttribute('data-joined')) - (+a.getAttribute('data-joined'));
    });
    list.forEach(function (c) { onlineGrid.appendChild(c); });
  }

  function empty(kind) {
    emptyHost.textContent = '';
    if (!kind) { emptyHost.hidden = true; return; }
    var tpl = d.getElementById('adp-tpl-' + kind);
    if (tpl) emptyHost.appendChild(tpl.content.cloneNode(true));
    var clear = emptyHost.querySelector('[data-adp-clear]');
    if (clear) clear.addEventListener('click', function () { q.value = ''; apply(); q.focus(); });
    emptyHost.hidden = false;
  }

  function apply() {
    var term = q.value.trim().toLowerCase(), grid = tab === 'online' ? onlineGrid : offlineGrid, shown = 0, total = 0;
    onlineGrid.hidden = tab !== 'online';
    offlineGrid.hidden = tab !== 'offline';
    cards(grid).forEach(function (c) {
      total++;
      var m = !term || c.getAttribute('data-name').indexOf(term) >= 0;
      c.hidden = !m;
      if (m) shown++;
    });
    var online = cards(onlineGrid).length, c1 = root.querySelector('[data-adp-tab="online"] [data-count]');
    if (c1) c1.textContent = online;
    var pager = root.querySelector('[data-adp-pager]');
    if (pager) pager.hidden = tab !== 'offline';
    root.setAttribute('data-tab', tab);
    // a grid that the server rendered empty brings its own empty state; a search that hides everything gets the "no match" one
    var own = grid.querySelector('.adp-empty');
    empty(!own && total > 0 && shown === 0 ? 'nomatch' : null);
  }

  function setTab(next, animate) {
    tab = next;
    tabs.forEach(function (b) { b.setAttribute('aria-selected', String(b.getAttribute('data-adp-tab') === tab)); });
    try { var u = new URL(location.href); u.searchParams.set('tab', tab); if (tab === 'online') u.searchParams.delete('page'); history.replaceState(null, '', u.pathname + u.search); } catch (_) { }
    apply();
    if (animate && !A.reduced()) {
      [].forEach.call((tab === 'online' ? onlineGrid : offlineGrid).children, function (c, i) {
        if (c.animate && !c.hidden) c.animate([{ opacity: 0, transform: 'translateY(12px) scale(.98)' }, { opacity: 1, transform: 'none' }], { duration: 300, delay: Math.min(i, 10) * 24, easing: 'cubic-bezier(.2,0,0,1)', fill: 'backwards' });
      });
    }
  }
  tabs.forEach(function (b) { b.addEventListener('click', function () { setTab(b.getAttribute('data-adp-tab'), true); }); });

  function offlineUrl() {
    var u = new URL(location.href), p = u.searchParams;
    p.set('tab', 'offline'); p.delete('page');
    var term = q.value.trim();
    if (term) p.set('q', term); else p.delete('q');
    if (sortOffline.value && sortOffline.value !== 'seen') p.set('s', sortOffline.value); else p.delete('s');
    return u.pathname + u.search;
  }
  q.addEventListener('input', apply);
  q.addEventListener('keydown', function (e) { if (e.key === 'Enter' && tab === 'offline') { e.preventDefault(); m3.go(offlineUrl()); } });
  sortOffline.addEventListener('change', function () { m3.go(offlineUrl()); });
  sortOnline.addEventListener('change', function () { sortOnlineCards(); });

  A.ipSwitch(d.getElementById('adp-ip'), root);
  var dense = d.getElementById('adp-dense');
  function setDense(on) { root.classList.toggle('adp-dense', on); dense.setAttribute('aria-pressed', String(on)); dense.querySelector('.material-symbols-rounded').textContent = on ? 'grid_view' : 'view_list'; dense.setAttribute('aria-label', t(on ? 'Card view' : 'Compact list')); }
  setDense(A.store('dash.players.dense') === '1');
  dense.addEventListener('click', function () { var on = !root.classList.contains('adp-dense'); setDense(on); A.store('dash.players.dense', on ? '1' : '0'); });
  A.bindSkins(root);

  // selection mode: every card gets its check, a click on a card toggles it, "Select" in the bar turns it on or off
  var selBtn = d.getElementById('adp-select');
  function setSelecting(on) {
    root.classList.toggle('adp-selecting', on);
    if (selBtn) selBtn.setAttribute('aria-pressed', String(on));
    if (!on) d.dispatchEvent(new CustomEvent('qb-clear')); else d.dispatchEvent(new CustomEvent('qb-refresh'));
  }
  if (selBtn) selBtn.addEventListener('click', function () { setSelecting(!root.classList.contains('adp-selecting')); });
  root.addEventListener('click', function (e) {
    if (!root.classList.contains('adp-selecting')) return;
    var card = e.target.closest('.adp-pc');
    if (!card || e.target.closest('.qb-ck')) return;
    var box = card.querySelector('.qb-ck input');
    if (!box) return;
    e.preventDefault();
    box.checked = !box.checked;
    box.dispatchEvent(new Event('change', { bubbles: true }));
  }, true);
  d.addEventListener('keydown', function (e) { if (e.key === 'Escape' && root.classList.contains('adp-selecting') && !d.querySelector('.m3-dialog,[role=dialog]')) setSelecting(false); });

  A.stagger(root.querySelectorAll('.adp-pc'));
  sortOnlineCards();
  apply();

  if (window.m3 && m3.live) m3.live('.adp-hero,#adp-online', 10000);
  if (window.m3 && m3.pageOn) m3.pageOn('m3:live', function () { sortOnlineCards(); d.dispatchEvent(new CustomEvent('qb-refresh')); A.stagger(onlineGrid.children); apply(); if (window.m3 && m3.heads) m3.heads(root); });
})();
