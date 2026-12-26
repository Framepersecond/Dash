/* Player profile: tabs, 3D skin, and the two lazy lookups (chat moderation and Guardian). */
(function () {
  'use strict';
  var A = window.Adp, d = document, root = d.getElementById('adp-root');
  if (!root || root.__adp) return;
  root.__adp = 1;
  var t = A.t, tf = A.tf, h = A.h;
  var name = root.getAttribute('data-name'), uuid = root.getAttribute('data-uuid');

  var tabs = A.tabs(root, { onShow: function (id) { if (id === 'guardian') guardian(); } });
  [].forEach.call(root.querySelectorAll('[data-adp-go]'), function (b) { b.addEventListener('click', function () { if (tabs) tabs.show(b.getAttribute('data-adp-go'), true); }); });
  A.ipSwitch = A.ipSwitch || function () { };

  /* 3D skin */
  (function () {
    var c = d.getElementById('pp-skin'), flat = d.getElementById('pp-skin-flat'), letter = d.getElementById('pp-letter'), viewer = null, walking = false;
    if (!c || !window.m3 || !m3.skin3d) return;
    m3.skin3d({ canvas: c, img: flat, name: name, uuid: uuid, width: 240, height: 300 }).then(function (v) { viewer = v; if (v || !flat.hidden) letter.style.display = 'none'; });
    var rot = d.getElementById('pp-rotate'), walk = d.getElementById('pp-walk');
    function paint(b, on) { if (on) b.setAttribute('data-tone', 'on'); else b.removeAttribute('data-tone'); }
    rot.addEventListener('click', function () { if (!viewer) return; viewer.autoRotate = !viewer.autoRotate; paint(rot, viewer.autoRotate); });
    walk.addEventListener('click', function () { if (!viewer) return; walking = !walking; viewer.animation = walking ? new skinview3d.WalkingAnimation() : new skinview3d.IdleAnimation(); paint(walk, walking); });
  })();

  function getJson(url) {
    return fetch(window.m3 && m3.url ? m3.url(url) : url, { credentials: 'same-origin', headers: { Accept: 'application/json' } }).then(function (r) { return r.ok ? r.json() : null; }).catch(function () { return null; });
  }
  function setCard(id, tone, title, sub, icon) {
    var c = d.getElementById(id);
    if (!c) return;
    c.setAttribute('data-tone', tone || '');
    c.querySelector('[data-t]').textContent = t(title);
    c.querySelector('[data-s]').textContent = sub;
    if (icon) c.querySelector('.material-symbols-rounded').textContent = icon;
  }

  /* chat moderation: the score and counters of this player, from the module's own endpoint */
  if (root.getAttribute('data-chat') === '1') {
    getJson('/api/chat-moderation/players?min=0&q=' + encodeURIComponent(name)).then(function (j) {
      var row = j && j.players ? j.players.filter(function (p) { return String(p.uuid) === uuid; })[0] : null;
      if (!j) { setCard('pf-chat', '', 'Chat moderation', t('Not available right now.')); return; }
      if (!row) { setCard('pf-chat', 'ok', 'Chat is clean', t('No blocked messages or mutes in the last 7 days.'), 'forum'); return; }
      var tone = row.level === 'high' ? 'err' : row.level === 'medium' ? 'warn' : '';
      setCard('pf-chat', tone, tf('Chat score {0}', row.score), tf('{0} blocked, {1} mutes, {2} rapid joins', row.blocked, row.mutes, row.rapidJoins), 'forum');
      var card = d.getElementById('pf-chatcard');
      if (card) {
        card.hidden = false;
        d.getElementById('pf-chatlink').setAttribute('href', '/chat-moderation?v=player&p=' + encodeURIComponent(uuid));
        d.getElementById('pf-chatbody').textContent = tf('{0} blocked messages, {1} mutes and {2} rapid joins in the last 7 days.', row.blocked, row.mutes, row.rapidJoins);
      }
    });
  }

  /* guardian: block and container activity in the last 7 days */
  var gLoaded = false;
  var PRETTY = function (id) { return String(id || '').replace(/^minecraft:/, '').replace(/_/g, ' ').replace(/^./, function (c) { return c.toUpperCase(); }); };
  function guardian() {
    if (root.getAttribute('data-guardian') !== '1' || gLoaded) return;
    gLoaded = true;
    getJson('/api/guardian/timeline/player?player=' + encodeURIComponent(name) + '&hours=168&limit=200').then(function (rows) {
      var list = d.getElementById('pf-glist'), sum = d.getElementById('pf-gsum');
      list.textContent = ''; sum.textContent = '';
      if (!rows) { list.appendChild(h('p', { cls: 'adp-sub', text: t('Guardian history is not available right now.') })); gLoaded = false; return; }
      var br = 0, pl = 0, co = 0;
      rows.forEach(function (r) { if (r.type === 'container') co++; else if (String(r.action).toLowerCase().indexOf('place') >= 0) pl++; else br++; });
      [['dig', br, 'Blocks broken'], ['add_box', pl, 'Blocks placed'], ['inventory_2', co, 'Container changes']].forEach(function (s) {
        sum.appendChild(h('div', { cls: 'adp-stat' }, [A.icon(s[0]), h('b', { text: String(s[1]) }), h('small', { text: t(s[2]) })]));
      });
      if (!rows.length) { list.appendChild(h('p', { cls: 'adp-sub', text: t('Nothing recorded for this player in the last 7 days.') })); return; }
      var wrap = h('div', { cls: 'adp-glist' });
      rows.slice(0, 40).forEach(function (r) {
        var k = r.type === 'container' ? 'container' : String(r.action).toLowerCase().indexOf('place') >= 0 ? 'place' : 'break';
        var ic = k === 'container' ? 'inventory_2' : k === 'place' ? 'add_box' : 'dig';
        var verb = k === 'container' ? (String(r.action).toLowerCase().indexOf('add') >= 0 ? t('Put in') : t('Took out')) : k === 'place' ? t('Placed') : t('Broke');
        wrap.appendChild(h('div', { cls: 'adp-grow-row' }, [
          h('span', { cls: 'adp-sico', 'data-k': k }, [A.icon(ic)]),
          h('div', { style: 'flex:1;min-width:0' }, [h('b', { text: verb + ' ' + PRETTY(r.target) + (r.amount > 1 ? ' ×' + r.amount : '') }), h('small', { text: r.world + ' · ' + r.x + ', ' + r.y + ', ' + r.z })]),
          h('small', { text: r.time })
        ]));
      });
      list.appendChild(wrap);
      if (rows.length > 40) list.appendChild(h('p', { cls: 'adp-sub', style: 'margin:12px 0 0', text: tf('Showing 40 of the latest {0} entries.', rows.length) }));
    });
  }
  if (root.getAttribute('data-guardian') === '1') {
    getJson('/api/guardian/timeline/player?player=' + encodeURIComponent(name) + '&hours=24&limit=500').then(function (rows) {
      if (!rows) { setCard('pf-risk', '', 'Guardian', t('Not available right now.')); return; }
      if (!rows.length) { setCard('pf-risk', 'ok', 'Quiet in the last 24 hours', t('No block or container changes recorded.'), 'shield'); return; }
      setCard('pf-risk', rows.length > 400 ? 'warn' : '', tf('{0} changes in 24 hours', rows.length), t('Block and container changes seen by Guardian.'), 'shield');
    });
  }
})();
