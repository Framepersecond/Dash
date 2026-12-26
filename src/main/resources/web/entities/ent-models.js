/* The entity models (Dash family), drawn by hand for this page: every shape is a handful of coloured boxes put together below, with
   its own proportions and colours. Nothing is taken from the game's files. One unit is a sixteenth of a block, y points up, the
   face looks towards +z. A model: {parts:[{p:pivot, r:rotation, s:scale, b:boxes, k:children, a:idle motion}], float, yaw, pitch}. */
(function () {
  'use strict';
  var E = window.DashEnt = window.DashEnt || {};

  /* ---------------------------------------------------------------- building blocks */
  function box(x, y, z, w, h, d, c, o) { var b = { x: x, y: y, z: z, w: w, h: h, d: d, c: c }; if (o) for (var k in o) b[k] = o[k]; return b; }
  /* centred on x and z, standing on y */
  function mid(x, y, z, w, h, d, c, o) { return box(x - w / 2, y, z - d / 2, w, h, d, c, o); }
  function part(p, b, o) { var n = { p: p, b: b }; if (o) for (var k in o) n[k] = o[k]; return n; }
  function pair(fn) { return [fn(-1), fn(1)]; }
  function flat(l) { return [].concat.apply([], l); }
  var GLOW = { e: 1, n: .02 };
  function ex(a, b) { var o = {}, k; for (k in a) o[k] = a[k]; for (k in b) o[k] = b[k]; return o; }
  function num(c) { return parseInt(c.slice(1), 16); }
  function hex(r, g, b) { return '#' + ((1 << 24) + (Math.round(Math.max(0, Math.min(255, r))) << 16) + (Math.round(Math.max(0, Math.min(255, g))) << 8) + Math.round(Math.max(0, Math.min(255, b)))).toString(16).slice(1); }
  function mix(a, b, t) { var p = num(a), q = num(b); return hex((p >> 16) * (1 - t) + (q >> 16) * t, (p >> 8 & 255) * (1 - t) + (q >> 8 & 255) * t, (p & 255) * (1 - t) + (q & 255) * t); }
  function dark(c, f) { return mix(c, '#101018', f == null ? .25 : f); }
  function light(c, f) { return mix(c, '#ffffff', f == null ? .25 : f); }
  function hsl(h, s, l) { function f(n) { var k = (n + h / 30) % 12, a = s * Math.min(l, 1 - l); return 255 * (l - a * Math.max(-1, Math.min(k - 3, 9 - k, 1))); } return hex(f(0), f(8), f(4)); }
  function hash(s) { var x = 2166136261; for (var i = 0; i < s.length; i++) { x ^= s.charCodeAt(i); x = Math.imul(x, 16777619); } return x >>> 0; }
  /* two eyes on a face at depth z: white part and pupil, looking slightly inwards */
  function eyes(y, z, dx, w, h, white, pupil, o) {
    return flat(pair(function (s) {
      var l = [mid(s * dx, y, z, w, h, .4, white || '#f7f7f2', o)];
      if (pupil) l.push(mid(s * (dx - w * .22), y, z + .12, w * .52, h, .4, pupil, o));
      return l;
    }));
  }
  function dots(y, z, dx, s, c, o) { return pair(function (k) { return mid(k * dx, y, z, s, s, .5, c || '#1b1b22', o); }); }
  var WOOL = { white: '#eceeee', orange: '#ef8326', magenta: '#c650bb', light_blue: '#5fb8dd', yellow: '#f5ca3a', lime: '#83c332', pink: '#f0a0bd', gray: '#50575b', light_gray: '#a2a29c', cyan: '#2b9da0', purple: '#8440b4', blue: '#4350ae', brown: '#7d5434', green: '#5d7a2a', red: '#b3322c', black: '#26262c' };

  /* ---------------------------------------------------------------- people-shaped */
  /* o: skin, shirt, pants, shoe, sleeve, arms ('down' 'front' 'fold' 'bow' 'up' 'tool'), sizes, face (boxes on the head), on (boxes on the body), hat (boxes), held (part) */
  function human(o) {
    var lh = o.leg || 9.5, lw = o.legW || 3.7, bw = o.bodyW || 8, bh = o.bodyH || 9.5, bd = o.bodyD || 4.6, aw = o.armW || 3.2, al = o.armL || 10, hs = o.head || 8.6, hh = o.headH || hs;
    var arms = o.arms || 'down', sl = o.sleeve || o.shirt, cut = o.cut == null ? .55 : o.cut, parts = [];
    if (!o.robe) pair(function (s) {
      parts.push(part([s * (bw / 4 + .05), lh, 0], [mid(0, -lh, 0, lw, lh, lw, o.pants), mid(0, -lh, .2, lw + .3, 2.2, lw + .7, o.shoe || dark(o.pants))], { r: [s * (o.stride == null ? 5 : o.stride), 0, 0] }));
    });
    var body = [mid(0, lh, 0, bw, bh, bd, o.shirt)];
    if (o.robe) body.push(mid(0, 1.6, 0, bw + .8, lh - 1, bd + .9, o.robe), mid(0, 0, .3, bw - .6, 1.8, bd, o.shoe || dark(o.robe)));
    parts.push(part([0, 0, 0], body.concat(o.on || [])));
    if (arms === 'fold') {
      parts.push(part([0, lh + bh - 3.4, bd / 2 + 1], [mid(0, -2, 0, bw + 1.2, 3.4, 3.4, sl), mid(0, -1.7, .4, 4.4, 2.8, 3.4, o.skin)], { r: [-18, 0, 0] }));
      pair(function (s) { parts.push(part([s * (bw / 2 + .9), lh + bh - .8, 0], [mid(0, -5.6, 0, 2.6, 5.6, 3.4, sl)], { r: [-38, 0, 0] })); });
    } else pair(function (s) {
      var r = { front: [-84, 0, 0], down: [s * -6, 0, s * 4], bow: s > 0 ? [-86, -32, 0] : [-86, 8, 0], up: [-160, 0, s * 18], tool: s < 0 ? [-48, 0, -4] : [-4, 0, 6] }[arms];
      var kids = o.held && s === -1 ? [part([0, -al + 1, 0], o.held.b, { r: o.held.r || [0, 0, 0] })] : null;
      parts.push(part([s * (bw / 2 + aw / 2 + .1), lh + bh - 1.6, 0], [mid(0, 1.6 - al * cut, 0, aw, al * cut, aw + .2, sl), mid(0, 1.6 - al, 0, aw - .15, al * (1 - cut), aw, o.skin)],
        { r: r, a: { ax: arms === 'front' || arms === 'bow' ? 0 : 2, amp: arms === 'up' ? 9 : 2.5, sp: arms === 'up' ? 3 : 1.6, ph: s, still: 1 }, k: kids }));
    });
    parts.push(part([0, lh + bh, 0], [mid(0, 0, 0, hs, hh, hs * .96, o.skin)].concat(o.face || []).concat(o.hat || []), { a: { ax: 1, amp: 10, sp: .8, still: 1 }, k: o.onHead || null }));
    return { parts: parts, float: o.float || 0 };
  }
  function brow(y, z, w, c) { return pair(function (s) { return mid(s * 2.1, y, z, w, .8, .5, c); }); }
  function rotten(skin, eye) { return eyes(3.6, 4.2, 2.1, 2, 1.5, '#1c2a1c', eye || null).concat([mid(0, 1.4, 4.2, 3.4, .9, .4, dark(skin, .45)), mid(-2.6, 6.4, 4.1, 2.6, 1.6, .5, dark(skin, .18)), mid(2.9, 1, 4.1, 1.6, 1.7, .4, light(skin, .12))]); }
  function zombie(o) { return human(ex({ skin: '#74a862', shirt: '#3fa3a8', pants: '#4a4c9c', shoe: '#55565c', arms: 'front', cut: .42, face: rotten(o.skin || '#74a862', o.eye), on: [mid(-2.4, 9.4, 1.2, 2.4, 2, 2.6, o.skin || '#74a862'), mid(2.6, 15.5, 2.1, 1.8, 2.2, .7, dark(o.shirt || '#3fa3a8'))] }, o)); }
  function skull(bone, eye, o) { return [mid(-2.1, 3.2, 4.15, 2.5, 2.2, .4, eye || '#25252b', o), mid(2.1, 3.2, 4.15, 2.5, 2.2, .4, eye || '#25252b', o), mid(0, 1.9, 4.15, 1.1, 1.2, .4, '#3a3a40'), mid(0, .4, 4.15, 5.4, .7, .4, dark(bone, .5))]; }
  function skeleton(o) {
    var c = o.bone || '#d3d3ce', ribs = []; for (var i = 0; i < 3; i++) ribs.push(mid(0, 13 + i * 2.1, .6, 6.6 - i * .1, 1.1, 3.4, c));
    return human(ex({ skin: c, shirt: dark(c, .35), pants: c, shoe: dark(c, .12), sleeve: c, legW: 2.1, armW: 2.1, bodyW: 2.2, bodyD: 2, bodyH: 9.5, armL: 10, leg: 9.8, arms: 'bow', stride: 7,
      face: skull(c), on: ribs.concat([mid(0, 9.2, 0, 6, 1.8, 3, c), mid(0, 18.2, 0, 7.4, 1.5, 2.6, c)]), held: bow('#8a5f35') }, o), 0);
  }
  function bow(c) { return { r: [84, 0, 0], b: [box(-.6, -5, -.8, 1.2, 10, 1.3, c), box(-.6, 4, -2.6, 1.2, 2.6, 2.2, dark(c, .15), { r: [-34, 0, 0] }), box(-.6, -6.6, -2.6, 1.2, 2.6, 2.2, dark(c, .15), { r: [34, 0, 0] }), box(-.18, -6, -3, .36, 12, .36, '#e8e8e0')] }; }
  function sword(c, grip) { return { r: [70, 0, 0], b: [box(-.6, -2, -.6, 1.2, 4, 1.2, grip || '#6b4a2c'), box(-.6, 1.6, -2.2, 1.2, 1.2, 4.4, dark(c, .3)), box(-.4, 2.8, -1, .8, 11, 2, c)] }; }
  function axe(c) { return { r: [70, 0, 0], b: [box(-.6, -3, -.6, 1.2, 15, 1.2, '#7b5632'), box(-.5, 7, .4, 1, 5, 4, c), box(-.5, 8, -1.8, 1, 3, 1.4, c)] }; }
  function crossbow() { return { r: [84, 0, 0], b: [box(-.8, -3, -1, 1.6, 10, 1.6, '#7b5632'), box(-5, 5, -1.2, 10, 1.4, 1.4, '#a07a48'), box(-5, 3.6, -1, .4, 2, .4, '#eee'), box(4.6, 3.6, -1, .4, 2, .4, '#eee')] }; }
  function nose(c, y) { return mid(0, y == null ? .4 : y, 5.1, 2, 4, 2, dark(c, .1)); }
  var JOB = { farmer: ['#8a6a3c', '#e0c057'], librarian: ['#efe9da', '#b3322c'], cleric: ['#8440b4', '#e9d9ff'], armorer: ['#3c3c44', '#7f858c'], butcher: ['#eceeee', '#b3322c'], cartographer: ['#3f6fae', '#e8d9a8'], fletcher: ['#b98a4e', '#4f7a3a'],
    mason: ['#33343c', '#b8a07a'], fisherman: ['#c9a25c', '#4c7f9a'], leatherworker: ['#8b5a34', '#5c3a22'], shepherd: ['#efe9da', '#8a6a4a'], toolsmith: ['#4a3b33', '#9a9aa0'], weaponsmith: ['#2c2c34', '#a7443a'], nitwit: ['#5d8a3a', '#5d8a3a'] };
  function villager(o) {
    var j = JOB[o.job] || null, robe = o.robe || '#8a6446', hat = [];
    if (o.job === 'farmer' || o.job === 'fisherman' || o.job === 'shepherd') hat = [mid(0, 8, 0, 13.4, 1, 13.4, j[1]), mid(0, 9, 0, 8.6, 2.6, 8.6, light(j[1], .1))];
    else if (o.job === 'librarian') hat = [mid(0, 8.4, 0, 8, 1.6, 8, '#b3322c'), mid(0, 10, 0, 7, 1.4, 7, '#f0e6cf')].concat(pair(function (s) { return mid(s * 2.1, 3.4, 4.5, 3, 2.4, .5, '#d8b24a'); }));
    else if (j && o.job !== 'nitwit') hat = [mid(0, 7.4, 0, 9.4, 2, 9, j[0])];
    return human(ex({ skin: '#c79a7c', shirt: robe, robe: dark(robe, .1), sleeve: robe, shoe: '#4b3a30', arms: 'fold', headH: 9.6, head: 8.2, bodyD: 5.2,
      face: eyes(4.6, 3.9, 1.9, 1.9, 1.1, '#f7f7f2', '#3f8a4a').concat([mid(0, 6, 4, 6.4, .9, .5, '#4a3226'), nose('#c79a7c')]), hat: hat,
      on: j ? [mid(0, 5, 2.5, 6.4, 12.6, 1.2, j[0]), mid(0, 11.4, 2.7, 6.8, 1.3, 1.2, j[1])] : [mid(0, 9.4, 0, 9.4, 1.4, 6.4, '#5c4030')] }, o.more || {}));
  }
  function illager(o) {
    var c = '#99a09b';
    return human(ex({ skin: c, shirt: '#3d4350', robe: '#2d323c', sleeve: '#3d4350', shoe: '#23252b', headH: 9.6, head: 8.2, arms: 'tool',
      face: eyes(4.4, 3.9, 1.9, 1.9, 1.1, '#f7f7f2', '#3e4a55').concat([box(-3.6, 5.7, 3.9, 3.2, .9, .6, '#262a2a', { r: [0, 0, -14] }), box(.4, 5.7, 3.9, 3.2, .9, .6, '#262a2a', { r: [0, 0, 14] }), nose(c)]), on: [mid(0, 9.4, 0, 9, 1.3, 6, '#6e5136')] }, o));
  }
  function piglin(o) {
    var c = o.skin || '#e59a7e';
    return human(ex({ skin: c, shirt: '#6f4a2f', pants: '#5a3d28', shoe: '#463022', head: 8, headH: 7.6, arms: 'down', cut: .35, armW: 3.6, bodyW: 8.6,
      face: eyes(4.2, 3.8, 3, 1.7, 1.2, '#f7f7f2', '#2b2b30').concat([mid(0, 1.2, 4.6, 4.2, 3.2, 1.6, light(c, .12)), mid(-.95, 2, 5.4, .8, 1.2, .3, dark(c, .5)), mid(.95, 2, 5.4, .8, 1.2, .3, dark(c, .5)), mid(-2.5, .8, 4.6, .8, 2, .9, '#f6f0dc'), mid(2.5, .8, 4.6, .8, 2, .9, '#f6f0dc')]),
      onHead: pair(function (s) { return part([s * 4.1, 6, 0], [box(s > 0 ? 0 : -1.2, -4.6, -2, 1.2, 5, 4, s < 0 && o.ear2 || c)], { r: [0, 0, s * 26], a: { ax: 2, amp: 7, sp: 2.2, ph: s, still: 1 } }); }),
      on: [mid(0, 9.6, 0, 9, 1.4, 5.2, '#e8b83c'), mid(-2.2, 14, 2.3, 1.8, 1.8, .6, '#f3d05a')] }, o));
  }

  /* ---------------------------------------------------------------- four-legged */
  /* o: body, leg, hoof colours; bw bh bl body size; lh lw legs; head: part; tail: part; on: boxes; more: parts */
  function beast(o) {
    var lw = o.lw || 3, lh = o.lh, parts = [];
    [[-1, 1, 0], [1, 1, 1], [-1, -1, 1], [1, -1, 0]].forEach(function (q) {
      var b = [mid(0, -lh, 0, lw, lh + 1, lw, o.leg || o.body)];
      if (o.hoof) b.push(mid(0, -lh, .1, lw + .25, o.hoofH || 1.6, lw + .35, o.hoof));
      parts.push(part([q[0] * (o.bw / 2 - lw / 2 - .1), lh, q[1] * (o.bl / 2 - lw / 2 - (o.inset || .4))], b, { r: [q[2] ? 6 : -6, 0, 0] }));
    });
    parts.push(part([0, lh, 0], [mid(0, -.4, 0, o.bw, o.bh, o.bl, o.body, { n: o.fur })].concat(o.on || []), { a: { grow: .008, sp: 2 } }));
    if (o.head) parts.push(o.head);
    if (o.tail) parts.push(o.tail);
    return { parts: parts.concat(o.more || []), yaw: o.yaw, pitch: o.pitch };
  }
  function head(p, b, o) { return part(p, b, ex({ a: { ax: 1, amp: 11, sp: .7, still: 1 }, headed: 1 }, o || {})); }
  function ears(x, y, z, w, h, d, c, tilt) { return pair(function (s) { return mid(s * x, y, z, w, h, d, c, { r: [0, 0, s * -(tilt || 0)] }); }); }
  function tail(p, b, o) { return part(p, b, ex({ a: { ax: 1, amp: 14, sp: 2.4, still: 1 } }, o || {})); }

  function cow(o) {
    var c = o.c, p = o.p;
    return beast({ body: c, leg: dark(c, .12), hoof: '#3a322c', bw: 10, bh: 9.4, bl: 16, lh: 8.4, lw: 3.7, on: [mid(-5, 3, 3.5, .3, 5, 5.6, p), mid(5, 1.5, -3.6, .3, 5.6, 5, p), mid(1.2, 9, 1, 6, .25, 5.6, p), mid(-1.6, 9, -5.4, 4, .25, 3, p), mid(5, 6, 5, .3, 2.6, 3, p), mid(0, -1.6, -3.8, 5, 1.6, 4, '#eaa6a6')].concat(o.on || []),
      head: head([0, 15.6, 8], [mid(0, -4, 2.4, 7.4, 7.4, 6, c), mid(0, 1.4, 5.5, 2.6, 2.2, .3, p), mid(0, -4.1, 5.9, 5.4, 3.2, 1.4, o.muzzle || '#e8c3b4')].concat(dots(-2.8, 6.6, 1.4, .9, '#8a5a50'), eyes(-.2, 5.4, 2.8, 1.8, 1.7, '#f7f7f2', '#26262c'), ears(4.6, .6, 1.6, 2.6, 1.8, 1.4, dark(c, .15)), pair(function (s) { return mid(s * 3.3, 3, 2, 1.3, 2.8, 1.3, '#e8e2d0', { r: [0, 0, s * -14] }); })).concat(o.onHead || [])),
      tail: tail([0, 16.4, -8], [mid(0, -8, -.4, 1.1, 8, 1.1, c), mid(0, -10, -.4, 1.9, 2.8, 1.9, dark(c, .35))], { r: [8, 0, 0] }) });
  }
  function shroom(x, y, z, c) { return [mid(x, y, z, 1.2, 2.2, 1.2, '#efe6d6'), mid(x, y + 2, z, 4.2, 1.9, 4.2, c), mid(x + .8, y + 3.7, z + .4, 1.2, .4, 1.2, light(c, .7)), mid(x - 1, y + 2.4, z + 2, 1, .9, .4, light(c, .7))]; }
  function pig(o) {
    var c = o.c;
    return beast({ body: c, leg: dark(c, .07), hoof: dark(c, .32), hoofH: 1.2, bw: 9.4, bh: 8.2, bl: 14, lh: 5.4, lw: 3.6, on: o.on,
      head: head([0, 11, 7], [mid(0, -4, 2.4, 8.2, 7.8, 7, c), mid(0, -2.4, 6.5, 4.4, 3.2, 1.6, light(c, .22))].concat(dots(-1.5, 7.2, 1.1, 1, dark(c, .5)), eyes(.9, 5.9, 3, 1.8, 1.6, '#f7f7f2', '#26262c'), ears(3.2, 3.2, 3.4, 2.6, 1.4, 2.4, dark(c, .13), 18)).concat(o.onHead || [])),
      tail: tail([0, 11.4, -7], [mid(0, -.5, -.6, 1.1, 1.1, 1.6, dark(c, .1)), mid(.6, .3, -1.6, 1.1, 1.1, 1.1, dark(c, .1))]) });
  }
  function sheep(o) {
    var w = WOOL[o.variant] || WOOL.white, face = '#dcb799', cut = o.sheared, b = cut ? mix(w, '#e9cdb4', .72) : w;
    return beast({ body: b, fur: cut ? .04 : .12, leg: face, hoof: '#5b4a40', bw: cut ? 7.4 : 11, bh: cut ? 7.4 : 10.4, bl: cut ? 13 : 16, lh: 7, lw: 3.2, inset: cut ? .4 : 2,
      on: cut ? [mid(2, 7, -3, 2.4, .5, 2.4, w)] : [mid(0, 9.6, 0, 8.6, 1.2, 13, w, { n: .12 }), mid(0, .6, 0, 12, 7.4, 13, w, { n: .12 }), mid(0, .6, 0, 8.8, 8, 17.4, w, { n: .12 })].concat(flat(pair(function (s) { return [mid(s * 3.7, -4, 5.3, 4.2, 4.2, 4.2, w, { n: .12 }), mid(s * 3.7, -4, -5.3, 4.2, 4.2, 4.2, w, { n: .12 })]; }))),
      head: head([0, 15, cut ? 7 : 8.4], [mid(0, -3.6, 2, 6, 6.4, 6.4, face), mid(0, -3.4, 5.1, 3.4, 2.2, .9, light(face, .2)), mid(0, -1.9, 5.6, 1.4, .9, .4, '#a8685e')].concat(eyes(-.1, 5.2, 2.2, 1.7, 1.5, '#f7f7f2', '#26262c'), ears(3.8, .4, 1.6, 2.6, 1.6, 1.4, dark(face, .1), -16), cut ? [mid(0, 2.6, 1.4, 3, .8, 3, w)] : [mid(0, .4, .4, 7.2, 4, 5.4, w, { n: .12 }), mid(0, 2.6, 2.6, 5, 2.2, 5, w, { n: .12 })])),
      tail: tail([0, 14, cut ? -6.5 : -8.6], [mid(0, -3, -.5, 2.4, 3.4, 1.8, b)]) });
  }
  function goat() {
    var c = '#e7e2da';
    return beast({ body: c, fur: .09, leg: dark(c, .1), hoof: '#57504a', bw: 8.6, bh: 9.4, bl: 14, lh: 7.6, lw: 3, on: [mid(0, -1.6, 2, 9.2, 6, 11, light(c, .3), { n: .1 }), mid(0, 5, 5, 8, 6, 5, light(c, .2), { n: .1 })],
      head: head([0, 17.4, 7], [mid(0, -3.4, 2.8, 5, 6, 8, c, { r: [16, 0, 0] }), mid(0, -7, 4.6, 1.6, 3.4, 1.4, '#cfc8bb')].concat(eyes(-.4, 5.6, 1.6, 1.5, 1.5, '#f0c95a', '#26262c'), dots(-3.1, 7, .9, .7, '#7a5a52'), ears(3.4, .6, 1.4, 2.8, 1.4, 1.4, dark(c, .1), -12), flat(pair(function (s) { return [mid(s * 1.4, 2.6, .4, 1.5, 3.6, 1.7, '#8d857b', { r: [-24, 0, 0] }), mid(s * 1.5, 5, -1.6, 1.3, 3, 1.4, '#a59d92', { r: [-58, 0, 0] })]; })))),
      tail: tail([0, 16, -7], [mid(0, 0, -.4, 2, 2.6, 1.6, light(c, .3))], { r: [-24, 0, 0] }) });
  }
  function dog(o) {
    var c = o.c, m = o.muzzle || light(c, .35);
    return beast({ body: c, fur: .09, leg: light(c, .08), hoof: m, hoofH: 1.1, bw: 5.6, bh: 5.8, bl: 12, lh: 6.6, lw: 2.1, on: [mid(0, -.8, 3.6, 7.2, 7.4, 5.6, light(c, .1), { n: .1 })].concat(o.collar ? [mid(0, 1.4, 6.3, 5.6, 5, 1, o.collar)] : []),
      head: head([0, 12, 7], [mid(0, -2.8, 1.6, 6.4, 6, 4.8, c), mid(0, -2.8, 4.9, 3.2, 3, 3.4, m), mid(0, -.6, 6.6, 1.5, 1.2, .5, '#25222a')].concat(eyes(.4, 3.9, 1.9, 1.6, 1.4, '#f7f7f2', '#26262c'), flat(pair(function (s) { return [mid(s * 2.1, 3, 1, 2.1, 2.5, 1.3, dark(c, .12)), mid(s * 2.1, 3.1, 1.6, 1, 1.4, .3, '#d9a59a')]; })))),
      tail: tail([0, 11.6, -5.8], [mid(0, -7.4, 0, 2.1, 7.6, 2.1, dark(c, .1), { n: .1 })], { r: [o.collar ? 78 : 42, 0, 0], a: { ax: 2, amp: 20, sp: 5, still: 1 } }) });
  }
  function fox(o) {
    var c = o.snow ? '#eef0f2' : '#e07a2c', t = '#f6f1e8', l = o.snow ? '#b9c0c6' : '#4a3026';
    return beast({ body: c, fur: .08, leg: l, bw: 5.8, bh: 5.6, bl: 11, lh: 5, lw: 2, on: [mid(0, -.7, 3.4, 4.4, 4, 4.4, t)],
      head: head([0, 9, 6], [mid(0, -2.8, 2, 8, 6, 5.6, c), mid(0, -2.8, 5.4, 3.6, 2.2, 3, t), mid(0, -1, 7, 1.3, 1, .6, '#26222a'), mid(-3.3, -2.8, 4.5, 1.5, 2.4, .8, t), mid(3.3, -2.8, 4.5, 1.5, 2.4, .8, t)].concat(eyes(-.2, 4.7, 2.7, 1.7, 1.5, '#f7f7f2', '#26262c'), flat(pair(function (s) { return [mid(s * 2.9, 3, 1.4, 2, 2.8, 1.2, c), mid(s * 2.9, 4.8, 1.4, 2.05, 1.1, 1.25, l)]; })))),
      tail: tail([0, 8.6, -5.4], [mid(0, -7, 0, 4, 7, 4, c, { n: .1 }), mid(0, -9.6, 0, 3.5, 2.8, 3.5, t, { n: .08 })], { r: [66, 0, 0] }) });
  }
  var CAT = { tabby: ['#9a7650', '#5f4630'], black: ['#33323a', '#33323a'], red: ['#df9242', '#b9702a'], siamese: ['#ece0cc', '#5c4a42'], british_shorthair: ['#b7bcc0', '#8f959b'], calico: ['#efe6d8', '#c9762f'], persian: ['#f0d9b0', '#d9b681'], ragdoll: ['#f3efe8', '#8f7a6a'], white: ['#f6f5f2', '#dedcd6'], jellie: ['#d3d5d6', '#83868a'], all_black: ['#24232a', '#24232a'], ocelot: ['#e6c25e', '#7a5426'] };
  function cat(o) {
    var q = CAT[o.v] || CAT.tabby, c = q[0], m = q[1], st = m === c ? [] : [mid(0, 4.5, 2.4, 4.6, .25, 1.2, m), mid(0, 4.5, -.6, 4.6, .25, 1.2, m), mid(0, 4.5, -3.6, 4.6, .25, 1.2, m)].concat(pair(function (s) { return mid(s * 2.3, 1, .6, .25, 2.2, 5.4, m); }));
    return beast({ body: c, leg: o.v === 'siamese' ? m : light(c, .08), bw: 4.6, bh: 4.9, bl: 12, lh: 5.4, lw: 1.8, on: st.concat(o.collar ? [mid(0, 1.6, 6.2, 4.2, 3.6, .9, o.collar)] : []),
      head: head([0, 9.8, 6], [mid(0, -2.2, 2.2, 6, 5, 5, o.v === 'siamese' || o.v === 'ragdoll' ? mix(c, m, .55) : c), mid(0, -2.2, 4.9, 3, 1.9, 1.2, light(c, .4)), mid(0, -.7, 5.3, 1, .7, .6, '#d98f86')].concat(eyes(.2, 4.6, 1.8, 1.6, 1.6, o.v === 'white' || o.v === 'siamese' ? '#7fc4e8' : '#a9cf5c', '#1d1d22'), pair(function (s) { return mid(s * 1.9, 2.8, 1.6, 1.7, 1.7, 1.2, m); }))),
      tail: part([0, 9.4, -6], [mid(0, -7.4, 0, 1.4, 7.6, 1.4, c)], { r: [112, 0, 0], a: { ax: 1, amp: 16, sp: 1.6, still: 1 }, k: [part([0, -7.2, 0], [mid(0, -5.4, 0, 1.35, 5.6, 1.35, m)], { r: [34, 0, 0], a: { ax: 0, amp: 12, sp: 1.6 } })] }) });
  }
  var HORSE = { white: ['#eceae6', '#d2cdc4'], creamy: ['#cfa56c', '#efe3cc'], chestnut: ['#9c5a30', '#7a4322'], brown: ['#6f4628', '#3c2619'], black: ['#3a3438', '#1f1c20'], gray: ['#9a9a9e', '#d9d9dc'], dark_brown: ['#4e3322', '#2a1c14'] };
  function horse(o) {
    var c = o.c, m = o.m, big = o.big || 1, long = o.ear || 2.4, bone = o.bone;
    var parts = beast({ body: c, leg: c, hoof: o.hoof || '#3d3630', hoofH: 2.2, bw: 9.4, bh: 9.6, bl: 20, lh: 10.6, lw: 3.2, on: (bone ? [mid(0, 1, 0, 9.8, 1, 16, dark(c, .4)), mid(0, 4, 0, 9.8, 1, 16, dark(c, .4)), mid(0, 7, 0, 9.8, 1, 16, dark(c, .4))] : []).concat(o.on || []),
      more: [part([0, 18, 8.4], [mid(0, -2, 0, 4.6, 14, 6, c), mid(0, -1, -3.3, 1.8, 14, 1.8, m)], { r: [28, 0, 0], a: { ax: 0, amp: 3, sp: 1.1 },
        k: [part([0, 11, .6], [mid(0, -1.8, 1.2, 5.4, 6, 6.2, c), mid(0, -1.7, 6.2, 4.2, 4.4, 5, bone ? c : mix(c, m, .15)), mid(0, 3.6, -1.6, 2, 2.2, 5, m), mid(0, 2.4, 3.4, 2, 1.2, 2.6, m)].concat(pair(function (s) { return mid(s * 2.65, 1.2, 2.6, .5, 1.7, 1.7, o.eye || '#1d1a1e', o.eye ? GLOW : null); }), pair(function (s) { return mid(s * 1.1, .6, 8.7, .9, .9, .4, dark(c, .55)); }), pair(function (s) { return mid(s * 1.7, 4, -.4, 1.3, long, 1.2, c, { r: [0, 0, s * -8] }); })), { r: [2, 0, 0] })] })],
      tail: tail([0, 18.6, -10], [mid(0, -11, 0, 2.6, 11, 2.8, m)], { r: [16, 0, 0], a: { ax: 2, amp: 8, sp: 1.7, still: 1 } }) });
    if (big !== 1) parts = { parts: [part([0, 0, 0], [], { s: big, k: parts.parts })] };
    return parts;
  }
  function camel(o) {
    var c = o.c, d = dark(c, .14);
    return beast({ body: c, fur: .07, leg: c, hoof: d, hoofH: 1.4, bw: 11, bh: 10, bl: 22, lh: 17, lw: 3.8, on: [mid(0, 9, 0, 7.4, 5, 8, d, { n: .1 }), mid(0, 13.4, 0, 5.4, 1.2, 5.6, d, { n: .1 })].concat(o.on || []),
      more: [part([0, 21, 10], [mid(0, -1, 1.4, 5.6, 5.6, 9, c), mid(0, 0, 6.4, 5, 15, 5, c)], { a: { ax: 0, amp: 2, sp: 1 }, k: [part([0, 13.6, 6.4], [mid(0, 0, 1.4, 5.8, 5.4, 7, c), mid(0, 0, 6.6, 4.8, 3.6, 4.6, light(c, .18)), mid(0, 2.3, 8.8, 2.4, 1, .5, d), mid(0, 4.8, -.6, 4, 1.4, 3.4, d)].concat(flat(pair(function (s) { return [mid(s * 2.8, 2.6, 3.2, .6, 2, 1.8, o.eye || '#221c1a'), mid(s * 2.9, 4.4, 3.2, .8, .6, 2.4, d), mid(s * 3.6, 4, -.6, 2.4, 1.2, 1.4, c)]; }))), { a: { ax: 1, amp: 9, sp: .7, still: 1 } })] })],
      tail: tail([0, 25, -11], [mid(0, -10, 0, 1.6, 10, 1.4, d)], { r: [8, 0, 0] }) });
  }
  function llama(o) {
    var c = { creamy: '#ecdcb4', white: '#f0efec', brown: '#8d5b34', gray: '#a9a8aa' }[o.v] || '#ecdcb4', deco = o.trader ? [mid(0, 1.6, 0, 10.6, 8.6, 9, '#3f66b8'), mid(0, 1.6, 0, 10.7, 1.4, 9.1, '#e8b83c'), mid(0, 5.4, 0, 10.7, 1.2, 9.1, '#d8504a')] : [];
    return beast({ body: c, fur: .12, leg: light(c, .1), hoof: '#6b5a4a', bw: 10, bh: 9.6, bl: 15, lh: 9.6, lw: 3.4, on: [mid(0, .2, 0, 11, 7, 13.6, c, { n: .12 })].concat(deco),
      more: [part([0, 15, 6.6], [mid(0, 0, .4, 6.8, 15.4, 5.4, c, { n: .12 }), mid(0, 10, 4, 4.2, 4, 4.8, light(c, .25)), mid(0, 11.9, 6.2, 1.6, 1.2, .6, '#5a4038')].concat(eyes(13.2, 3.1, 2.2, 1.6, 1.4, '#f7f7f2', '#26262c'), pair(function (s) { return mid(s * 2.3, 15, .2, 1.7, 3.4, 1.4, dark(c, .1)); }), o.trader ? [mid(0, 2, .4, 7.2, 1.6, 5.8, '#d8504a')] : []), { a: { ax: 1, amp: 9, sp: .7, still: 1 } })],
      tail: tail([0, 17.4, -7.4], [mid(0, -4, -.4, 3, 4.6, 2.2, c, { n: .12 })], { r: [20, 0, 0] }) });
  }
  function bear(o) {
    var c = o.c, l = o.l || c;
    return beast({ body: c, fur: .08, leg: l, bw: 13, bh: 12, bl: 21, lh: o.lh || 8.6, lw: 5.2, on: (o.on || []).concat([mid(0, 1, 5.4, 11.4, 10.4, 11, o.front || c, { n: .08 })]),
      head: head([0, (o.lh || 8.6) + 6, 11], [mid(0, -4, 3, o.hw || 8, o.hh || 7.4, 7.4, o.face || c), mid(0, -4, 7.4, 4.8, 3.4, 3.2, o.muzzle || light(c, .2)), mid(0, -1.5, 9, 2, 1.4, .6, '#1e1c22')].concat(o.patch ? pair(function (s) { return mid(s * 2.7, -.8, 6.6, 2.8, 2.8, .5, o.patch); }) : [], eyes(-.2, 6.75, 2.5, 1.4, 1.4, '#f7f7f2', '#1e1c22'), ears((o.hw || 8) / 2 - .9, 2.8, 1.8, 2.7, 2.6, 1.5, o.ear || c))),
      tail: tail([0, 18, -10.6], [mid(0, -2, -.4, 3, 3, 2, c)]) });
  }
  function hoglin(o) {
    var c = o.c, m = o.m;
    return beast({ body: c, fur: .09, leg: dark(c, .12), hoof: '#40302c', bw: 13, bh: 12.6, bl: 22, lh: 9, lw: 5, on: [mid(0, 11.4, 1, 2.4, 4, 18, m, { n: .1 })].concat(o.on || []),
      head: head([0, 18, 11], [mid(0, -8, 3.6, 12, 6.4, 15, light(c, .06), { r: [24, 0, 0] }), mid(0, 0, .4, 11, 4, 5, c)].concat(flat(pair(function (s) { return [mid(s * 6.4, -7.6, 7.4, 1.8, 7.4, 1.8, '#efe6cf'), mid(s * 7.6, -1, 0, 5, 1.4, 3.6, c, { r: [0, 0, s * -28] }), mid(s * 4.2, -2, 5.6, 2, 1.6, 1.6, o.eye || '#f7f7f2'), mid(s * 2.4, -9.6, 10.6, 1.4, 1.4, .8, dark(c, .5))]; })), [])), yaw: -38 });
  }

  /* ---------------------------------------------------------------- birds, insects, fliers */
  function wings(y, w, h, d, c, o) { return pair(function (s) { return part([s * o.x, y, o.z || 0], [box(s > 0 ? 0 : -w, -h, -d / 2, w, h, d, c, { a: o.alpha, n: .04 })].concat(o.tip ? [box(s > 0 ? w : -w * 2, -h, -d / 2 + 1, w, h, d - 2, dark(c, .12))] : []), { r: [0, 0, s * (o.lift || 0)], a: { ax: 2, amp: s * (o.amp || 25), sp: o.sp || 6, still: 1 } }); }); }
  function chicken(o) {
    var c = o.c || '#f4f3ee';
    return { parts: [part([0, 0, 0], flat(pair(function (s) { return [mid(s * 1.7, 0, .4, 1, 5, 1, '#e5a03a'), mid(s * 1.7, 0, 1, 2.4, .7, 2.8, '#e5a03a')]; }))), part([0, 5, 0], [mid(0, 0, 0, 6.4, 6, 8, c, { n: .08 }), mid(0, 3.6, -4.4, 4, 3.6, 2.4, c, { r: [-20, 0, 0] })], { a: { grow: .015, sp: 2.2 } })].concat(
      wings(10, 1.1, 4.6, 6, dark(c, .08), { x: 3.2, amp: 16, sp: 4 }),
      [head([0, 9.4, 3.4], [mid(0, -.4, .6, 4.6, 6.4, 3.8, c), mid(0, 2, 3.2, 3.4, 1.5, 2.4, '#efa63a'), mid(0, .4, 2.8, 1.6, 1.8, 1, '#d33d34'), mid(0, 6, .8, 1.2, 1.6, 2.8, '#d33d34')].concat(dots(3.6, 2.5, 1.5, 1, '#1d1d22')), { a: { ax: 0, amp: 9, sp: 2.4, still: 1 } })]) };
  }
  var PARROT = { red: ['#d8322c', '#3e6fc4', '#f0c93a'], blue: ['#3550b8', '#2b3f94', '#f0c93a'], green: ['#7cc23a', '#4f8f2c', '#d9e06a'], cyan: ['#36b3c0', '#f0c93a', '#e7f0f0'], gray: ['#a7a9ad', '#85878c', '#e8e8ea'] };
  function parrot(o) {
    var q = PARROT[o.v] || PARROT.red;
    return { parts: [part([0, 0, 0], pair(function (s) { return mid(s * 1.2, 0, .4, 1, 2, 1.6, '#6d6a66'); })), part([0, 2, 0], [mid(0, 0, 0, 4.2, 7, 4, q[0]), mid(0, .6, 1.9, 2.8, 4.4, .5, light(q[0], .22)), mid(0, -1.4, -3, 2.6, 1.6, 5, q[1], { r: [28, 0, 0] })], { r: [-8, 0, 0] })].concat(wings(8.6, 1.1, 6.4, 3.4, q[1], { x: 2.1, amp: 10, sp: 5 }),
      [head([0, 9, .8], [mid(0, 0, 0, 3.8, 3.8, 3.8, q[0]), mid(0, 1, 2.3, 1.5, 1.9, 1.4, '#33323a'), mid(0, .4, 2, 1.2, 1, .8, '#e8dfc8'), box(-.7, 3.6, -2.4, 1.4, 1.2, 4, q[2], { r: [-18, 0, 0] })].concat(eyes(1.9, 1.75, 1.15, 1.2, 1.2, '#f7f7f2', '#1d1d22')))]) };
  }
  function bee() {
    var y = '#f2b632', b = '#3a2a1c';
    return { float: 1.3, parts: [part([0, 9, 0], [mid(0, 0, 0, 7.4, 7, 10, y, { n: .08 }), mid(0, -.1, 1.4, 7.6, 7.2, 1.9, b), mid(0, -.1, -2, 7.6, 7.2, 1.9, b), mid(0, 2.6, -5.6, 1, 1, 1.8, b)].concat(eyes(2.6, 5, 2.3, 2, 2.4, '#26222a', null), pair(function (s) { return mid(s * 1.8, 3.2, 5.15, .8, .8, .3, '#f7f7f2'); }), pair(function (s) { return mid(s * 1.7, 6.4, 5.4, .7, .8, 2.6, b, { r: [-24, 0, 0] }); }), flat([-2, 0, 2].map(function (z) { return pair(function (s) { return mid(s * 1.7, -1.6, z, .7, 1.8, .7, b); }); })), [mid(0, 1.2, 5, 1.8, .5, .3, '#a5662a')]))].concat(
      wings(16.4, 8, .6, 5.6, '#dcecf5', { x: 1.2, z: -.6, alpha: .62, amp: 22, sp: 30, lift: 18 })) };
  }
  function bat() {
    var c = '#5d4636';
    return { float: 1.6, pitch: 8, parts: [part([0, 9, 0], [mid(0, 0, 0, 4.4, 6.4, 3.4, c, { n: .1 }), mid(0, .8, 1.7, 2.8, 4, .4, light(c, .22))].concat(pair(function (s) { return mid(s * 1, -1.6, 0, .9, 1.8, .9, dark(c)); }))), head([0, 15, .3], [mid(0, 0, 0, 5, 4.6, 4.2, c, { n: .1 }), mid(0, .8, 2.3, 1.7, 1.2, .7, '#d9a59a'), mid(-.8, .1, 2.15, .5, .8, .4, '#fff'), mid(.8, .1, 2.15, .5, .8, .4, '#fff')].concat(eyes(2, 1.95, 1.4, 1.2, 1.2, '#1d1a1e', null), flat(pair(function (s) { return [mid(s * 1.7, 4, 0, 2.2, 3.4, 1, c, { r: [0, 0, s * -14] }), mid(s * 1.75, 4.4, .6, 1.2, 2, .3, '#d9a59a', { r: [0, 0, s * -14] })]; }))))].concat(pair(function (s) {
      return part([s * 2.2, 14.4, 0], [box(s > 0 ? 0 : -7, -6.4, -.4, 7, 7, .8, '#4a372b'), box(s > 0 ? 0 : -7, .2, -.6, 7, .9, 1.2, c)], { r: [0, s * -14, s * 12], a: { ax: 2, amp: s * 26, sp: 8, still: 1 }, k: [part([s * 7, 0, 0], [box(s > 0 ? 0 : -6, -4.8, -.4, 6, 5.4, .8, '#43322a'), box(s > 0 ? 0 : -6, .2, -.6, 6, .9, 1.2, c)], { r: [0, s * -16, s * -12], a: { ax: 2, amp: s * 14, sp: 8, ph: 1, still: 1 } })] });
    })) };
  }
  function phantom() {
    var c = '#4a5590';
    return { float: 1.6, pitch: 38, parts: [part([0, 9, 0], [mid(0, 0, 0, 5, 3.2, 10, c), mid(0, 3, 0, 1.2, 1.2, 8, light(c, .3)), mid(0, .6, 6.8, 6.6, 3.2, 5, c)].concat(pair(function (s) { return mid(s * 2, 1.6, 9.3, 1.9, 1.1, .5, '#8ef06a', GLOW); }))), tail([0, 10.4, -5], [mid(0, -.8, -3, 3, 2, 6.4, dark(c, .1)), mid(0, -.4, -8.4, 1.6, 1.4, 5, dark(c, .2))], { a: { ax: 0, amp: 10, sp: 1.8, still: 1 } })].concat(pair(function (s) {
      return part([s * 2.4, 11.6, 0], [box(s > 0 ? 0 : -8, -1.4, -4.4, 8, 1.6, 9, c), box(s > 0 ? 0 : -8, .1, 2.6, 8, .7, 1.6, light(c, .28))], { r: [0, 0, s * 9], a: { ax: 2, amp: s * 14, sp: 2.4, still: 1 }, k: [part([s * 8, -.4, 0], [box(s > 0 ? 0 : -8, -.8, -4.4, 8, 1.1, 8, dark(c, .12)), box(s > 0 ? 0 : -8, .1, 2, 8, .6, 1.5, light(c, .28))], { r: [0, 0, s * -14], a: { ax: 2, amp: s * 14, sp: 2.4, ph: -.7, still: 1 } })] });
    })) };
  }
  function ghast(o) {
    var c = o.c || '#f0f0ee', legs = [], l = [8, 11, 7, 10, 12, 9, 11, 8, 10];
    for (var i = 0; i < 9; i++) legs.push(part([(i % 3 - 1) * 5, 14, (Math.floor(i / 3) - 1) * 5], [mid(0, -l[i], 0, 2.2, l[i], 2.2, dark(c, .06))], { a: { ax: 0, amp: 9, sp: 1.4, ph: i * 1.3 } }));
    var face = o.happy ? eyes(6.4, 8, 3.8, 2.6, 2.6, '#26262c', null).concat(pair(function (s) { return mid(s * 4.2, 8, 8.2, .9, .9, .4, '#fff'); }), [mid(0, 4.2, 8, 4, .8, .5, '#5a4a50'), mid(-2.2, 4.8, 8, .8, .8, .5, '#5a4a50'), mid(2.2, 4.8, 8, .8, .8, .5, '#5a4a50'), mid(-6, 4.6, 7.9, 2, 1.2, .5, '#f2b7b7'), mid(6, 4.6, 7.9, 2, 1.2, .5, '#f2b7b7')])
      : [mid(-3.8, 7, 8, 3.4, 1.3, .5, '#4a4648'), mid(3.8, 7, 8, 3.4, 1.3, .5, '#4a4648'), mid(-4.4, 4.6, 7.95, 1.2, 2.4, .4, '#b9b4b6'), mid(4.4, 4.6, 7.95, 1.2, 2.4, .4, '#b9b4b6'), mid(0, 3, 8, 2.6, 1.8, .5, '#4a4648')];
    return { float: 1.8, pitch: 6, parts: legs.concat([part([0, 13.6, 0], [mid(0, 0, 0, 16, 16, 16, c, { n: .04 })].concat(face, o.on || []))]) };
  }
  function sprite(o) { /* allay and vex */
    var c = o.c, w = o.w;
    return { float: 1.4, parts: [part([0, 8, 0], [mid(0, 0, 0, 3.2, 4.6, 2.4, c, o.g), mid(0, -3.6, 0, 2.6, 3.8, 2, light(c, .2), ex(o.g || {}, { a: .85 }))]), head([0, 12.6, 0], [mid(0, 0, 0, 6, 5.8, 5.6, c, o.g)].concat(o.face)), part([-2.4, 12, .3], [mid(0, -4.4, 0, 1.4, 4.6, 1.4, c, o.g)].concat(o.sword ? [box(-.4, -5.4, 0, .8, 1, 9, '#c9d3da'), box(-1, -5.8, -.6, 2, 1.8, 1, '#5b626a')] : []), { r: [o.sword ? -50 : -36, 0, 0] }), part([2.4, 12, .3], [mid(0, -4.4, 0, 1.4, 4.6, 1.4, c, o.g)], { r: [-36, 0, 0] })].concat(pair(function (s) {
      return part([s * .8, 12, -1.4], [box(s > 0 ? 0 : -6.4, -2.2, -.3, 6.4, 7, .6, w, { a: .72, n: .03, e: .6 })], { r: [0, s * 34, s * 8], a: { ax: 1, amp: s * 24, sp: 14, still: 1 } });
    })) };
  }
  function dragon() {
    var c = '#3a3846', m = '#8683a0';
    function neck(n, dir) { return part([0, 0, dir * 4.6], [mid(0, -2, 0, 4.4, 4.4, 4.8, c), mid(0, 2.4, 0, 1.2, 1.8, 2.6, m)], { a: { ax: 0, amp: 5, sp: 1.4, ph: n * .7 }, k: n > 0 ? [neck(n - 1, dir)] : dir > 0 ? [part([0, .4, 5], [mid(0, -2.4, 1.6, 7.4, 5.6, 7.4, c), mid(0, -1.8, 7.4, 5.2, 2.4, 6.4, c), mid(0, -3.6, 6.4, 5, 1.5, 7, dark(c, .2))].concat(flat(pair(function (s) { return [mid(s * 2.4, .8, 5.2, 2.2, 1.4, .5, '#d46bf0', GLOW), mid(s * 2.6, 2.8, -.4, 1.2, 1.4, 4.6, m, { r: [24, 0, 0] }), mid(s * 1.5, .6, 9.6, 1, .8, 1.4, m)]; }))))] : [] }); }
    return { float: 1, yaw: -40, pitch: 26, parts: [part([0, 16, 0], [mid(0, -4, 0, 11, 10.4, 21, c), mid(0, 6, -6, 1.4, 2.6, 4, m), mid(0, 6, 0, 1.4, 2.6, 4, m), mid(0, 6, 6, 1.4, 2.6, 4, m), mid(0, -4.2, 0, 7, .6, 18, light(c, .16))], { k: [part([0, 2, 8.4], [], { r: [-12, 0, 0], k: [neck(2, 1)] }), part([0, 1, -9], [], { r: [6, 0, 0], k: [neck(4, -1)] })] })].concat(
      pair(function (s) { return part([s * 5, 20, 5], [box(s > 0 ? 0 : -15, -.8, -1, 15, 1.9, 2.2, m), box(s > 0 ? 0 : -15, -.3, -14, 15, .6, 13.6, '#403a50')], { r: [0, 0, s * 20], a: { ax: 2, amp: s * 16, sp: 1.9, still: 1 }, k: [part([s * 15, 0, 0], [box(s > 0 ? 0 : -14, -.6, -.8, 14, 1.4, 1.7, m), box(s > 0 ? 0 : -14, -.25, -12, 14, .5, 11.6, '#373246')], { r: [0, 0, s * -30], a: { ax: 2, amp: s * 14, sp: 1.9, ph: -.8, still: 1 } })] }); }),
      flat([[5, 6], [-7, 8]].map(function (q) { return pair(function (s) { return part([s * 5, 13, q[0]], [mid(0, -7, 0, 3.4, 8, 3.8, c), mid(0, -11.4, 1.2, 2.8, 5, 3, c), mid(0, -12, 2.8, 4, 1.4, 6, m)], { r: [18, 0, 0] }); }); }))) };
  }
  function wither() {
    var c = '#4a4652', g = '#5a5563';
    function h(s) { return [mid(0, 0, 0, s, s, s, c), mid(-s * .23, s * .42, s / 2, s * .26, s * .2, .5, '#e9eef0', GLOW), mid(s * .23, s * .42, s / 2, s * .26, s * .2, .5, '#e9eef0', GLOW), mid(0, s * .14, s / 2, s * .6, s * .12, .5, '#d5dadd', GLOW)]; }
    return { float: 1.4, parts: [part([0, 24, 0], [mid(0, 0, 0, 22, 3.4, 3.4, g)]), part([0, 24, 0], [mid(0, -13, 0, 3.2, 13, 3.2, g), mid(0, -4.4, .4, 11, 2, 2.6, c), mid(0, -8, .4, 11, 2, 2.6, c), mid(0, -11.6, .4, 9, 2, 2.6, c)], { k: [part([0, -13, 0], [mid(0, -7, 0, 2.8, 7.4, 2.8, g)], { r: [26, 0, 0], a: { ax: 0, amp: 9, sp: 1.6 } })] }), head([0, 27.4, 0], h(8.6)), head([-9.4, 26.4, .6], h(6.4), { a: { ax: 1, amp: 22, sp: 1.1, still: 1 } }), head([9.4, 26.4, .6], h(6.4), { a: { ax: 1, amp: 22, sp: .9, ph: 2, still: 1 } })] };
  }

  /* ---------------------------------------------------------------- water */
  function fish(o) {
    var c = o.c, f = o.fin || dark(c, .2), l = o.l || 10, h = o.h || 5, w = o.w || 3;
    return { float: .8, yaw: -58, parts: [part([0, 6, 0], [mid(0, 0, 0, w, h, l, c), mid(0, 0, .2, w + .1, h * .38, l - .6, o.belly || light(c, .4)), mid(0, h - .2, o.fz || 0, .8, o.fh || 1.8, l * .5, f)].concat(o.stripe ? [mid(0, -.05, l * .18, w + .2, h + .1, l * .14, o.stripe), mid(0, -.05, -l * .2, w + .2, h + .1, l * .14, o.stripe)] : [], flat(pair(function (s) { return [mid(s * w / 2, h * .52, l * .34, .5, 1.5, 1.5, '#f7f7f2'), mid(s * (w / 2 + .15), h * .56, l * .37, .5, 1, 1, '#1d1d22'), mid(s * (w / 2 + .8), h * .22, l * .1, 1.8, .5, 2.2, f, { r: [0, 0, s * -28] })]; })))), tail([0, 6 + h * .5, -l / 2], [mid(0, -h * .22, -1, w * .6, h * .44, 2.4, c), mid(0, -h * .5, -3.4, .8, h, 3, f)], { a: { ax: 1, amp: 24, sp: 5 } })] };
  }
  var DYE = ['orange', 'white', 'yellow', 'blue', 'red', 'cyan', 'magenta', 'lime'];
  function puffer() {
    var c = '#e8b23c', sp = [], i;
    for (i = 0; i < 5; i++) { var a = (i / 4 - .5) * 6.6; sp.push(mid(a, 9, 0, .7, 1.6, .7, '#f5e3a8'), mid(a, -1.4, 0, .7, 1.6, .7, '#f5e3a8')); }
    pair(function (s) { [1.5, 4.5, 7.5].forEach(function (y) { sp.push(mid(s * 5.2, y, 0, 1.6, .7, .7, '#f5e3a8')); }); });
    return { float: 1, parts: [part([0, 5, 0], [mid(0, 0, 0, 9, 9, 9, c, { n: .08 }), mid(0, -.05, .05, 9.1, 3.8, 9.1, '#f6ecd2')].concat(sp, eyes(5.2, 4.5, 3, 2.4, 2.4, '#f7f7f2', '#2f6fae'), [mid(0, 3.4, 4.5, 2.2, 1, .6, '#c98a2e')]), { a: { grow: .035, sp: 1.8 } })].concat(wings(11, 2.6, .7, 3, '#e8a03c', { x: 4.6, amp: 24, sp: 7 })) };
  }
  function squid(o) {
    var c = o.c, t = [], i;
    for (i = 0; i < 8; i++) { var a = i * Math.PI / 4; t.push(part([Math.sin(a) * 3.8, 9.4, Math.cos(a) * 3.8], [mid(0, -9.4, 0, 1.8, 10, 1.8, dark(c, .1), o.g)], { r: [-Math.cos(a) * 14, 0, Math.sin(a) * 14], a: { ax: 0, amp: 6, sp: 1.8, ph: i } })); }
    return { float: 1.2, parts: t.concat([part([0, 9, 0], [mid(0, 0, 0, 10, 13, 10, c, o.g), mid(0, 13, 0, 7, 1.4, 7, light(c, .1), o.g)].concat(eyes(3, 5, 2.7, 2.7, 2.7, '#f7f7f2', '#1d1d22'), o.on || []))]) };
  }
  function guardian(o) {
    var c = o.c, sp = [], s;
    [[0, 1, 0, 0, 0], [0, 1, 0, 0, 90], [0, 1, 0, 0, 180], [0, 1, 0, 0, 270], [0, 1, 0, 0, 45], [0, 1, 0, 0, 135], [0, 1, 0, 0, 225], [0, 1, 0, 0, 315]].forEach(function (q, i) { sp.push(part([0, 12, 0], [mid(0, 7.4, i % 2 ? 4 : -4, 1.5, 4.4, 1.5, o.s), mid(0, 7.4, i % 2 ? -4 : 4, 1.5, 4.4, 1.5, o.s)], { r: [0, 0, q[4]], a: { grow: .05, sp: 1.6 } })); });
    return { float: 1.1, parts: sp.concat([part([0, 4, 0], [mid(0, 0, 0, 15.4, 15.4, 15.4, c, { n: .08 }), mid(0, 4, 0, 16, 7, 14, light(c, .14), { n: .08 }), mid(0, 5, 7.6, 6.4, 6, .7, '#f4efe2'), mid(0, 5.8, 8, 3.2, 4.4, .6, '#c0392f'), mid(.2, 6.8, 8.4, 1.4, 2.4, .5, '#2a1414'), mid(-1, 8.8, 8.5, .9, .9, .4, '#ffffff')])], [tail([0, 11.6, -7.6], [mid(0, -2, -3, 4, 4, 6.4, dark(c, .1)), mid(0, -1.4, -8, 2.8, 2.8, 5, dark(c, .18)), mid(0, -4, -11.4, 1, 8, 4, o.s)], { a: { ax: 1, amp: 16, sp: 2.2, still: 1 } })]) };
  }
  function dolphin() {
    var c = '#8fa3b5';
    return { float: 1.2, yaw: -56, parts: [part([0, 7, 0], [mid(0, 0, 0, 8, 7, 13, c), mid(0, -.1, .4, 7, 2.4, 12, '#dfe7ec'), mid(0, 6.6, -1, 1.2, 4, 4, dark(c, .15), { r: [-28, 0, 0] })].concat(pair(function (s) { return mid(s * 5.4, .6, 2.4, 5, .9, 3, dark(c, .12), { r: [0, s * 18, s * -26] }); }))), head([0, 7, 6.6], [mid(0, 0, 2.6, 7.4, 6.6, 5.6, c), mid(0, 0, 7, 3, 2.2, 4, '#c5d0d9')].concat(flat(pair(function (s) { return [mid(s * 3.7, 2.8, 3.4, .5, 1.3, 1.3, '#1d1d22')]; }))), { a: { ax: 0, amp: 6, sp: 1.7, still: 1 } }), tail([0, 9.4, -6.4], [mid(0, -2.4, -4, 5, 4.8, 8, c), mid(0, -.4, -9.8, 11, 1, 5, dark(c, .12))], { a: { ax: 0, amp: 13, sp: 2, still: 1 } })] };
  }
  function turtle() {
    var g = '#4f9a48', s = '#6f8f3a', k = '#8a7a3c';
    return { yaw: -38, pitch: 28, parts: [part([0, 2, 0], [mid(0, 0, 0, 13, 2, 14.6, '#e2d6a2'), mid(0, 1.6, 0, 14.6, 3, 16.4, s), mid(0, 4.4, 0, 11, 1.8, 12.6, light(s, .1))].concat([[-3, 3], [3, 3], [-3, -3], [3, -3], [0, 0]].map(function (q) { return mid(q[0], 6.1, q[1], 2.8, .4, 2.8, k); }))), head([0, 4.4, 8], [mid(0, -2, 2, 5.4, 4.8, 5.6, g), mid(0, 2.6, 1.4, 3, .4, 3.4, dark(g, .2))].concat(eyes(.4, 4.8, 1.8, 1.4, 1.5, '#f7f7f2', '#1d1d22')))].concat(flat(pair(function (d) { return [part([d * 6, 2.6, 5], [box(d > 0 ? 0 : -8, -1, -2, 8, 1.4, 4.4, g)], { r: [0, d * 24, d * -12], a: { ax: 1, amp: 10, sp: 1.5, ph: d, still: 1 } }), part([d * 4.4, 2.6, -7], [mid(0, -1, -2, 3.4, 1.4, 5, g)], { r: [0, d * -24, 0] })]; }))) };
  }
  var AXO = { lucy: ['#f6bfd4', '#d8528c'], wild: ['#8a6a50', '#5a4436'], gold: ['#f2c43c', '#d9862a'], cyan: ['#e3eef4', '#e08fb0'], blue: ['#5a62c8', '#e0a03c'] };
  function axolotl(o) {
    var q = AXO[o.v] || AXO.lucy, c = q[0];
    return beast({ body: c, leg: dark(c, .08), bw: 6.4, bh: 3.6, bl: 10, lh: 1.6, lw: 1.5, on: [mid(0, 3, -.6, .8, 1.8, 9, q[1])],
      head: head([0, 3, 5], [mid(0, -1.6, 2.4, 8, 5, 5, c), mid(0, -.4, 4.9, 3, .5, .3, dark(c, .35))].concat(dots(1, 4.9, 3, 1.1, '#1d1d22'), [mid(0, 3.2, .6, 7, 2.6, .7, q[1])], pair(function (s) { return mid(s * 5, .4, .6, 2.8, 4.8, .7, q[1]); }))),
      tail: tail([0, 3.4, -5], [mid(0, -2, -3.6, .8, 4.6, 8, q[1]), mid(0, -1, -2.6, 2, 2.4, 6, c)]), yaw: -36, pitch: 22 });
  }
  function nautilus(o) {
    var c = o.c, s = o.s, t = [];
    for (var i = 0; i < 6; i++) t.push(part([(i % 3 - 1) * 2.4, 6 + (i > 2 ? 2.2 : 0), 6.6], [box(-.7, -.7, 0, 1.4, 1.4, 6, light(c, .15))], { r: [i > 2 ? -6 : 16, (i % 3 - 1) * 14, 0], a: { ax: 0, amp: 9, sp: 2, ph: i } }));
    return { float: 1.2, yaw: -52, parts: [part([0, 3, 0], [mid(0, 2, -2, 8, 12, 12, s), mid(0, 5, -8, 6.6, 7.4, 4, dark(s, .08)), mid(0, 13.4, -2, 6.4, 1.8, 8, light(s, .12)), mid(0, 2, .6, 8.2, 12.1, 1.7, o.b), mid(0, 2, -4.8, 8.2, 12.1, 1.7, o.b), mid(0, 1.6, 5, 6.6, 7, 5, c)].concat(flat(pair(function (d) { return [mid(d * 3.4, 4.8, 5.4, .6, 2.6, 2.6, o.eye || '#f7f7f2'), mid(d * 3.6, 5.3, 5.8, .6, 1.5, 1.5, '#1d1d22')]; }))))].concat(t) };
  }

  /* ---------------------------------------------------------------- small and odd ones */
  function spider(o) {
    var c = o.c, legs = [];
    pair(function (s) { [36, 12, -12, -36].forEach(function (a, i) { legs.push(part([s * 2.4, 6.4, 1.6 - i * 1.3], [box(s > 0 ? 0 : -8, -.7, -.7, 8, 1.5, 1.5, dark(c, .12))], { r: [0, s * -a, s * 26], a: { ax: 1, amp: 4, sp: 3, ph: i + s, still: 1 }, k: [part([s * 7.6, 0, 0], [box(s > 0 ? 0 : -10, -.6, -.6, 10, 1.25, 1.25, dark(c, .25))], { r: [0, 0, s * -78] })] })); }); });
    return { yaw: -30, pitch: 24, parts: legs.concat([part([0, 4.6, -7], [mid(0, 0, 0, 9.4, 7.4, 10.4, c, { n: .1 }), mid(0, 7.2, -.6, 4, .5, 6, light(c, .1))], { r: [-7, 0, 0], a: { grow: .015, sp: 2 } }), part([0, 4.6, 0], [mid(0, 0, 0, 5.4, 5, 5, dark(c, .1))]), head([0, 7, 2.4], [mid(0, -3.2, 3, 7.4, 6.8, 7, c)].concat(pair(function (s) { return mid(s * 1.5, -.4, 6.5, 1.7, 1.7, .5, o.e, GLOW); }), pair(function (s) { return mid(s * 3, 1.4, 6.5, 1, 1, .5, o.e, GLOW); }), pair(function (s) { return mid(s * 1.3, -4, 6.4, 1.2, 1.8, 1, '#e8e2d0'); })))]) };
  }
  function creeper() {
    var c = '#68b04e', d = '#1d2a1b', parts = [];
    [[-1, 1], [1, 1], [-1, -1], [1, -1]].forEach(function (q) { parts.push(part([q[0] * 2.1, 5.4, q[1] * 3.2], [mid(0, -5.4, 0, 3.9, 5.6, 4.2, dark(c, .08), { n: .13 }), mid(0, -5.4, .3, 4, 1.4, 4.4, dark(c, .35))])); });
    parts.push(part([0, 5.2, 0], [mid(0, 0, 0, 7.4, 11, 4.4, c, { n: .13 })]));
    parts.push(head([0, 16.2, 0], [mid(0, 0, 0, 9.4, 9.4, 9.2, c, { n: .13 }), mid(-2.3, 4.6, 4.5, 2.5, 2.5, .5, d), mid(2.3, 4.6, 4.5, 2.5, 2.5, .5, d), mid(0, 2, 4.5, 2.4, 3.2, .5, d), mid(-1.8, .9, 4.5, 1.3, 2.7, .5, d), mid(1.8, .9, 4.5, 1.3, 2.7, .5, d)]));
    return { parts: parts };
  }
  function slime(o) {
    var n = Math.max(1, Math.min(4, o.size || 2)), s = 6 + n * 2.4, c = o.c;
    var inner = [mid(0, s * .2, 0, s * .62, s * .6, s * .62, o.core, o.g), mid(-s * .2, s * .52, s * .31, s * .2, s * .17, .5, o.eye, o.eg), mid(s * .2, s * .52, s * .31, s * .2, s * .17, .5, o.eye, o.eg), mid(s * .06, s * .3, s * .31, s * .16, s * .1, .5, o.eye, o.eg)];
    return { pitch: 18, parts: [part([0, 0, 0], inner.concat([mid(0, 0, 0, s, s, s, c, { a: o.a || .5, n: .03 })]), { a: { up: .5, grow: .03, sp: 2.6 } })] };
  }
  function magma(o) {
    var n = Math.max(1, Math.min(4, o.size || 2)), s = 6 + n * 2.4, l = [], i;
    for (i = 0; i < 4; i++) l.push(part([0, 0, 0], [mid(0, i * s / 4 + .1, 0, s - (i === 0 || i === 3 ? .7 : 0), s / 4 - .5, s - (i === 0 || i === 3 ? .7 : 0), i === 0 ? '#5e2216' : '#43181a', { n: .1 })], { a: { up: .22 * i, sp: 2.6 } }));
    l.push(part([0, 0, 0], [mid(0, .3, 0, s - 1.6, s - 1, s - 1.6, '#f08a24', GLOW)]), part([0, 0, 0], [mid(-s * .22, s * .56, s / 2, s * .22, s * .15, .5, '#ffce4a', GLOW), mid(s * .22, s * .56, s / 2, s * .22, s * .15, .5, '#ffce4a', GLOW)], { a: { up: .44, sp: 2.6 } }));
    return { pitch: 18, parts: l };
  }
  function shulker(o) {
    var c = WOOL[o.v] || '#976c98';
    return { pitch: 18, parts: [part([0, 0, 0], [mid(0, 0, 0, 15, 5.4, 15, c), mid(0, 5, 0, 13, .5, 13, dark(c, .4))].concat(flat(pair(function (s) { return [mid(s * 6.4, 0, 6.4, 3, 6.6, 3, dark(c, .13)), mid(s * 6.4, 0, -6.4, 3, 6.6, 3, dark(c, .13))]; })))), part([0, 5.4, 0], [mid(0, 0, 0, 6, 6, 6, '#e9dc9a')].concat(eyes(2.6, 3, 1.5, 1.5, 1.4, '#3a2f3e', null))), part([0, 11, 0], [mid(0, 0, 0, 15, 5.4, 15, c), mid(0, 5.2, 0, 9, .8, 9, light(c, .1))].concat(flat(pair(function (s) { return [mid(s * 6.4, -1.4, 6.4, 3, 6.8, 3, dark(c, .13)), mid(s * 6.4, -1.4, -6.4, 3, 6.8, 3, dark(c, .13))]; }))), { a: { up: 1, sp: 1.3 } })] };
  }
  function worm(o) {
    var w = o.w, parts = [], z = 6;
    w.forEach(function (q, i) { parts.push(part([0, 0, z], [mid(0, 0, 0, q[0], q[1], 2.9, i % 2 ? dark(o.c, .08) : o.c, { n: .1 })].concat(i === 0 ? dots(q[1] * .45, 1.5, q[0] * .26, .9, '#1d1d22') : [], o.fin && i > 0 && i < 4 ? [mid(0, q[1], 0, .7, 1.6, 2, dark(o.c, .25))] : []), { a: { ax: 1, amp: 14, sp: 4, ph: i * .9 } })); z -= 2.7; });
    return { yaw: -48, pitch: 26, parts: parts };
  }
  function rabbit(o) {
    var c = { brown: '#8d6a48', white: '#f2f0ec', black: '#322f36', black_and_white: '#e8e6e2', gold: '#d8a25a', salt_and_pepper: '#9c9890', the_killer_bunny: '#f5f3f0' }[o.v] || '#a5815c';
    return { parts: [part([0, 0, 0], flat(pair(function (s) { return [mid(s * 2, 0, -2, 1.8, 1.2, 5, light(c, .1)), mid(s * 2, .8, -3, 2, 3.4, 3.4, c), mid(s * 1.5, 0, 3, 1.4, 4, 1.4, light(c, .1))]; }))), part([0, 2.2, -.6], [mid(0, 0, 0, 4.6, 4.8, 7.4, c, { n: .1, r: [-14, 0, 0] }), mid(0, 1, -4.4, 2.4, 2.4, 2, light(c, .5))]), head([0, 6.4, 3], [mid(0, -.8, 1, 4.8, 4.4, 4.6, c, { n: .09 }), mid(0, .4, 3.2, 1.2, .9, .6, '#e39a96')].concat(eyes(1.4, 3.15, 1.55, 1.2, 1.3, o.v === 'the_killer_bunny' ? '#c0392f' : '#1d1a1e', null), flat(pair(function (s) { return [mid(s * 1.3, 3.4, -.2, 1.6, 5.4, 1, c, { r: [-8, 0, s * -7] }), mid(s * 1.3, 3.8, .3, .8, 4, .3, '#e8b4ad', { r: [-8, 0, s * -7] })]; }))))] };
  }
  function frog(o) {
    var c = { temperate: '#d07d3e', warm: '#d9d5c4', cold: '#6d9a4a' }[o.v] || '#d07d3e';
    return { pitch: 24, parts: [part([0, 1, 0], [mid(0, 0, 0, 8, 3.8, 9, c), mid(0, -.2, .4, 7, 1.4, 8.6, light(c, .45))]), part([0, 3, 1], [mid(0, 0, 0, 8.2, 3.2, 8, light(c, .06)), mid(0, .9, 4, 6.6, .4, .3, dark(c, .4))].concat(flat(pair(function (s) { return [mid(s * 2.9, 2.6, 1.6, 2.6, 2.4, 2.8, c), mid(s * 2.9, 3.1, 3, 1.7, 1.4, .5, '#f1d57a'), mid(s * 2.9, 3.1, 3.2, .8, 1.4, .5, '#1d1d22')]; }))), { a: { grow: .02, sp: 2.4 } })].concat(flat(pair(function (s) { return [part([s * 4, 2, 2.6], [mid(s * .4, -2, .4, 2, 3, 2, c), mid(s * .8, -2, 1.6, 3.4, .5, 3.4, dark(c, .15))]), part([s * 4, 2, -3], [mid(s * .6, -2, 0, 2.6, 3, 4, c), mid(s * 1.4, -2, 1.4, 3.6, .5, 4, dark(c, .15))])]; }))) };
  }
  function armadillo() {
    var s = '#b3654f', l = '#d99a80';
    return beast({ body: s, leg: l, hoof: '#7b4a3c', bw: 7.6, bh: 6.6, bl: 11, lh: 3, lw: 2, on: [mid(0, 5.4, 0, 6, 1.8, 9.6, light(s, .08)), mid(0, -.3, 2.6, 8, 6.8, .8, dark(s, .22)), mid(0, -.3, -.4, 8, 6.8, .8, dark(s, .22)), mid(0, -.3, -3.4, 8, 6.8, .8, dark(s, .22))],
      head: head([0, 5.4, 5.6], [mid(0, -2, 1.6, 3.4, 3.4, 5.4, l, { r: [18, 0, 0] })].concat(eyes(-.4, 4, 1.2, 1, 1.1, '#1d1a1e', null), flat(pair(function (d) { return mid(d * 1.6, 1, -.4, 1.5, 3, .8, l, { r: [0, 0, d * -18] }); })))), tail: tail([0, 5.4, -5.6], [mid(0, -4, -.4, 1.4, 5, 1.4, dark(s, .1))], { r: [40, 0, 0] }) });
  }
  function strider(o) {
    var c = '#b0403c', hair = [];
    [-6, 0, 6].forEach(function (x, i) { hair.push(mid(x, 13.4, -2 + i, .7, 5, .7, '#6b5a5a', { r: [0, 0, -x * 4] })); });
    return { parts: pair(function (s) { return part([s * 4, 12, 0], [mid(0, -12, 0, 3.4, 12.4, 3.4, '#8a3634'), mid(0, -12, .8, 4, 1.4, 5.4, '#5f2826')], { r: [s * 5, 0, 0] }); }).concat([part([0, 11.6, 0], [mid(0, 0, 0, 15, 13.4, 15, c, { n: .09 }), mid(0, -.1, 0, 15.2, 4, 15.2, '#8f3a3c', { n: .09 })].concat(eyes(6.4, 7.6, 4.8, 2.6, 2, '#f1ead8', '#241a1c'), [mid(0, 3, 7.5, 8.6, .9, .6, '#4a1f22')], hair, o.on || []), { a: { ax: 2, amp: 2.5, sp: 2 } })]) };
  }
  function sniffer() {
    var r = '#a8483a', g = '#3f7f5c';
    var parts = [];
    pair(function (s) { [8, 0, -8].forEach(function (z, i) { parts.push(part([s * 6, 6, z], [mid(0, -6, 0, 4.4, 7, 4.4, r), mid(0, -6, .3, 4.6, 1.6, 4.8, '#6b3a2e')], { r: [i % 2 ? 5 : -5, 0, 0] })); }); });
    parts.push(part([0, 5.4, 0], [mid(0, 0, 0, 17, 9, 25, r, { n: .1 }), mid(0, 8.4, 0, 17.8, 5, 25.8, g, { n: .15 }), mid(0, 13, -2, 13, 1.6, 19, light(g, .08), { n: .15 })], { a: { grow: .01, sp: 1.8 } }));
    parts.push(head([0, 9, 13], [mid(0, -3.4, 3.4, 10, 11, 8, r), mid(0, 6.8, 3, 10.6, 1.6, 8.4, g, { n: .15 }), mid(0, -2.6, 8.2, 8, 5.4, 3.4, '#e6c25c'), mid(0, 1.6, 9.4, 8.6, 2.4, 2.4, '#d58a86')].concat(flat(pair(function (s) { return [mid(s * 5, 2.4, 4.4, .6, 2, 2, '#1d1a1e'), mid(s * 5.8, .6, 1.4, 1.4, 7, 4.6, dark(r, .12), { r: [0, 0, s * 9] })]; }))), { a: { ax: 0, amp: 6, sp: 1.3, still: 1 } }));
    return { yaw: -38, pitch: 20, parts: parts };
  }
  function ravager() {
    var c = '#6f6c68';
    return beast({ body: c, fur: .08, leg: dark(c, .1), hoof: '#3c3a38', bw: 14, bh: 14, bl: 23, lh: 14, lw: 6, on: [mid(0, 13, -2, 9, 4, 11, '#4a3b2e'), mid(0, 2, 5, 15, 13, 11, dark(c, .07), { n: .08 })],
      more: [part([0, 24, 11], [mid(0, -6, 2, 8, 9, 7, c)], { a: { ax: 1, amp: 8, sp: .8, still: 1 }, k: [part([0, -3, 5], [mid(0, -6, 5, 13, 14, 11, light(c, .06)), mid(0, -9.6, 6, 12, 3.6, 10, dark(c, .12)), mid(0, -5, 11, 3.4, 5, 2.4, dark(c, .1))].concat(flat(pair(function (s) { return [mid(s * 3.6, 1.8, 10.4, 3, 1.7, .7, '#f0f0ea'), mid(s * 3, 1.8, 10.6, 1.4, 1.7, .7, '#3f6fae'), mid(s * 7.4, 3, 2, 2.4, 4, 3, '#57504a'), mid(s * 7.6, 6, 4.4, 2.2, 7.4, 2.4, '#8d857b', { r: [28, 0, 0] }), mid(s * 4, 4, 10.6, 4, 1, .8, '#3c3a38', { r: [0, 0, s * 12] })]; }))))] })], yaw: -36 });
  }
  function golem() {
    var c = '#d6cfc6', v = '#6f8f4a';
    return { parts: pair(function (s) { return part([s * 3.4, 12, 0], [mid(0, -12, 0, 5, 12.6, 4.6, dark(c, .06)), mid(0, -12, .2, 5.2, 2.6, 5.2, dark(c, .18))], { r: [s * 4, 0, 0] }); }).concat([part([0, 12, 0], [mid(0, 0, 0, 8.6, 4.4, 5.4, dark(c, .1)), mid(0, 4, 0, 16, 11, 9, c), mid(4.6, 5, 4.4, 1.2, 8, .5, v), mid(3.4, 8, 4.4, 2.6, 1.2, .5, v), mid(-5.4, 4, 4.4, 1, 5, .5, v), mid(-2, 9, 4.4, 4, .8, .5, dark(c, .28))])], pair(function (s) { return part([s * 9.9, 26, 0], [mid(0, -21, 0, 3.7, 22, 5, c), mid(0, -21, 0, 4, 5, 5.3, dark(c, .1)), mid(s * -.2, -10, 2.5, 1, 7, .5, v)], { a: { ax: 0, amp: 5, sp: 1.3, ph: s, still: 1 }, r: [s * 4, 0, 0] }); }),
      [head([0, 26, 1.6], [mid(0, 0, 0, 7.4, 9, 7.4, c), mid(0, 5.6, 3.8, 6.2, 1, .6, dark(c, .5)), mid(0, 1, 4.6, 2, 4, 2, dark(c, .16))].concat(eyes(4.2, 3.6, 1.9, 1.5, 1.1, '#c0392f', '#5a1a16')))]) };
  }
  function snowman() {
    var s = '#f3f7fa';
    return { parts: [part([0, 0, 0], [mid(0, 0, 0, 12, 11, 12, s, { n: .035 }), mid(0, 10.4, 0, 9.6, 9, 9.6, s, { n: .035 })].concat([12.4, 15.6].map(function (y) { return mid(0, y, 4.8, 1.1, 1.1, .6, '#33323a'); }))), head([0, 19, 0], [mid(0, 0, 0, 9, 8.6, 9, '#e08a2c', { n: .08 }), mid(-3, 0, 0, .5, 8.7, 9.1, '#c26f1e'), mid(3, 0, 0, .5, 8.7, 9.1, '#c26f1e'), mid(-2.2, 4.4, 4.5, 2, 2, .5, '#3a2210'), mid(2.2, 4.4, 4.5, 2, 2, .5, '#3a2210'), mid(0, 1.6, 4.5, 5, 1.4, .5, '#3a2210'), mid(-1.4, 2.8, 4.5, 1, .8, .5, '#3a2210'), mid(0, 8.4, 0, 1.6, 1.8, 1.6, '#5d7a2a')])].concat(pair(function (d) { return part([d * 4.6, 17, 0], [box(d > 0 ? 0 : -8, -.6, -.6, 8, 1.2, 1.2, '#7b5632'), box(d > 0 ? 6 : -7, -.4, -.5, 1, 2.6, 1, '#7b5632')], { r: [0, 0, d * 24], a: { ax: 2, amp: 6, sp: 2, ph: d, still: 1 } }); })) };
  }
  function warden() {
    var c = '#17393f', g = '#3fd8d0';
    var m = human({ skin: c, shirt: c, pants: dark(c, .2), shoe: dark(c, .3), leg: 10, legW: 5, bodyW: 15, bodyH: 15, bodyD: 8.6, armW: 5.6, armL: 20, cut: .5, head: 11.4, headH: 11, arms: 'down',
      face: [mid(0, 1.4, 5.3, 8, 4.6, .6, '#0c1f23'), mid(-2.4, 4.6, 5.6, 1.2, 1.4, .4, '#c9d6b0'), mid(1, 1.6, 5.6, 1.2, 1.4, .4, '#c9d6b0'), mid(2.8, 4.6, 5.6, 1.2, 1.4, .4, '#c9d6b0')],
      on: [mid(0, 14.6, 4.2, 7.4, 8, .7, '#0c1f23'), mid(0, 16.4, 4.6, 3, 4, .5, g, GLOW), mid(-2.4, 15.2, 4.6, .9, 6.4, .5, '#c9d6b0'), mid(2.4, 15.2, 4.6, .9, 6.4, .5, '#c9d6b0')] });
    m.parts[m.parts.length - 1].k = pair(function (s) { return part([s * 5.4, 6, 0], [box(s > 0 ? 0 : -8, -1, -.6, 8, 8, 1.2, '#1d5a60'), box(s > 0 ? 2 : -8.1, 1.4, -.1, 6.1, 5.4, .9, g, { e: .7, n: .1 })], { r: [0, s * -10, s * 8], a: { ax: 2, amp: s * 5, sp: 3, still: 1 } }); });
    return m;
  }
  function blaze(o) {
    var rods = [], i;
    [[7.4, 15, 0, 70], [5.6, 9, 45, -90], [4, 3, 20, 80]].forEach(function (q) { var k = []; for (i = 0; i < 4; i++) { var a = (i * 90 + q[2]) * Math.PI / 180; k.push(mid(Math.sin(a) * q[0], 0, Math.cos(a) * q[0], 2.1, 7.4, 2.1, o.rod, o.g)); } rods.push(part([0, q[1] - 2, 0], k, { a: { ax: 1, spin: q[3] } })); });
    return { float: 1.3, parts: rods.concat(o.core || [], [head([0, 19, 0], [mid(0, 0, 0, 8, 8, 8, o.c, o.g)].concat(o.face, o.hat || []))]) };
  }
  function creaking() {
    var w = '#7a6a62', o = '#f0872c';
    return human({ skin: w, shirt: dark(w, .1), pants: dark(w, .06), shoe: dark(w, .3), sleeve: w, leg: 13, legW: 2.6, bodyW: 6.4, bodyH: 13, bodyD: 4, armW: 2.4, armL: 17, head: 6.6, headH: 10, stride: 6,
      face: [mid(-1.5, 5, 3.1, 1.6, 1.3, .5, o, GLOW), mid(1.6, 5.8, 3.1, 1.6, 1.3, .5, o, GLOW), mid(0, 2.6, 3.1, 2.6, .8, .5, '#3a302c')], hat: [mid(-2.4, 10, 0, 1, 5, 1, w, { r: [0, 0, 16] }), mid(2, 9.6, -1, 1, 7, 1, w, { r: [0, 0, -20] }), mid(3.8, 12, -1, 2.6, .9, .9, w)], on: [mid(1.6, 16, 2.1, 1, 6, .5, dark(w, .35)), mid(-1.4, 14, 2.1, .9, 5, .5, dark(w, .35)), mid(0, 19, 2, 1.8, 2.2, .7, o, { e: .7 })] });
  }
  function copperGolem(o) {
    var c = { exposed: '#a8806c', weathered: '#6f9a72', oxidized: '#55a487' }[o.v] || '#cd7450', d = dark(c, .18);
    return { parts: pair(function (s) { return part([s * 2.1, 3.4, 0], [mid(0, -3.4, 0, 3, 3.6, 3.4, d)]); }).concat([part([0, 3.2, 0], [mid(0, 0, 0, 8, 6, 5.4, c), mid(0, 1.4, 2.7, 3, 2.6, .5, d)])], pair(function (s) { return part([s * 5.1, 9, 0], [mid(0, -6.4, 0, 2.2, 7, 2.8, d)], { a: { ax: 0, amp: 14, sp: 2.4, ph: s, still: 1 } }); }), [head([0, 9.2, 0], [mid(0, 0, 0, 10, 6.4, 8, light(c, .06)), mid(0, 1, 4.6, 2, 3, 1.6, d), mid(0, 6.4, 0, 1.5, 3, 1.5, d), mid(0, 9, 0, 3.2, 3, 3.2, c)].concat(eyes(3, 3.95, 2.9, 1.9, 1.7, '#f3e6b8', '#2a201c'), [mid(0, .4, 3.9, 0, 0, 0, c)]))]) };
  }

  /* ---------------------------------------------------------------- things */
  var WOOD = { oak: '#a9834e', spruce: '#7a5a34', birch: '#d3bf83', jungle: '#b18260', acacia: '#b9623a', dark_oak: '#4b321b', mangrove: '#7d3a35', cherry: '#e6b2ac', pale_oak: '#e4ddd8', bamboo: '#d8bd57', poplar: '#c9c08f' };
  function chest(x, y, z, s) { var c = '#a3702c'; return [mid(x, y, z, s, s * .62, s, c), mid(x, y + s * .62, z, s, s * .3, s, light(c, .08)), mid(x, y + s * .58, z, s + .1, .5, s + .1, '#4a3218'), mid(x, y + s * .45, z + s / 2, 1.5, 2, .9, '#d3d3d6')]; }
  function boat(o) {
    var m = /^(.*?)_(chest_)?(boat|raft)$/.exec(o.id) || [], c = WOOD[m[1]] || WOOD.oak, d = dark(c, .16), raft = m[3] === 'raft', b;
    if (raft) { b = []; for (var i = 0; i < 5; i++) b.push(mid((i - 2) * 3.5, 1, 0, 3.3, 3, 26 - (i % 2) * 1.6, i % 2 ? d : c)); b.push(mid(0, 4, 8, 17.6, 1.2, 2.6, d), mid(0, 4, -8, 17.6, 1.2, 2.6, d)); }
    else b = [mid(0, 0, 0, 13, 2, 25, d), mid(0, 1, 12.8, 14, 6.4, 2.2, c), mid(0, 1, -12.8, 14, 6.4, 2.2, c), mid(0, 5, 2, 12, 1.2, 4, d)].concat(pair(function (s) { return mid(s * 7.2, 1, 0, 2.2, 6.4, 25.6, c); }), [mid(0, 7.2, 12.8, 14.4, .6, 2.6, light(c, .12)), mid(0, 7.2, -12.8, 14.4, .6, 2.6, light(c, .12))], pair(function (s) { return mid(s * 7.2, 7.2, 0, 2.6, .6, 28.2, light(c, .12)); }));
    if (m[2]) b = b.concat(chest(0, raft ? 4 : 2, -6, 9));
    return { yaw: -52, pitch: 26, float: .35, parts: [part([0, 0, 0], b)].concat(pair(function (s) { return part([s * 8, 7.6, 2.4], [box(s > 0 ? 0 : -11, -.6, -.6, 11, 1.2, 1.2, d), box(s > 0 ? 9 : -14, -1.7, -.4, 5, 3.4, .8, d)], { r: [0, s * -24, s * -26], a: { ax: 1, amp: s * 12, sp: 1.4, still: 1 } }); })) };
  }
  function cart(o) {
    var c = '#8d9399', d = '#6b7177', b = [mid(0, 2, 0, 13, 1.6, 19, d)].concat(pair(function (s) { return mid(s * 7, 2.4, 0, 1.8, 9, 20.6, c); }), pair(function (s) { return mid(0, 2.4, s * 10, 15.8, 9, 1.8, c); }), pair(function (s) { return mid(s * 7, 11.2, 0, 2.2, .8, 22, light(c, .2)); }), pair(function (s) { return mid(0, 11.2, s * 10, 16.2, .8, 2.2, light(c, .2)); }), flat(pair(function (s) { return [mid(s * 7.3, 0, 6, 1.6, 4, 4, '#43474c'), mid(s * 7.3, 0, -6, 1.6, 4, 4, '#43474c')]; })));
    var k = o.kind;
    if (k === 'chest') b = b.concat(chest(0, 5, 0, 11.4)); else if (k === 'tnt') b = b.concat(tntBoxes(0, 5, 0, 11));
    else if (k === 'furnace') b.push(mid(0, 4, 0, 11.4, 12, 11.4, '#77777c', { n: .1 }), mid(0, 5.4, 5.8, 7, 4, .5, '#2a2422'), mid(0, 5.4, 6, 4.4, 2.6, .5, '#f08a24', GLOW));
    else if (k === 'hopper') b.push(mid(0, 6, 0, 11.4, 6, 11.4, '#4c5056'), mid(0, 11.9, 0, 8, .3, 8, '#2c2e32'));
    else if (k === 'spawner') b.push(mid(0, 4, 0, 11, 11, 11, '#2b3a4a', { a: .55 }), mid(0, 6.4, 0, 4.4, 5, 4.4, '#74a862'));
    else if (k === 'command_block') b.push(mid(0, 4, 0, 11, 11, 11, '#c08a62', { n: .12 }), mid(0, 7, 5.6, 5, 5, .5, '#8ad0c0', GLOW));
    else b.push(mid(0, 3.6, 0, 12.4, .4, 18.6, '#4c5056'));
    return { yaw: -48, pitch: 24, parts: [part([0, 0, 0], b)] };
  }
  function tntBoxes(x, y, z, s) { return [mid(x, y, z, s, s, s, '#cf3a2e'), mid(x, y + s * .34, z, s + .15, s * .34, s + .15, '#f0ede6'), mid(x - s * .2, y + s * .42, z + s / 2 + .1, s * .14, s * .18, .3, '#2a2422'), mid(x + s * .2, y + s * .42, z + s / 2 + .1, s * .14, s * .18, .3, '#2a2422'), mid(x, y + s * .42, z + s / 2 + .1, s * .1, s * .18, .3, '#2a2422'), mid(x, y + s, z, s * .1, s * .14, s * .1, '#55504a')]; }
  function cube(c, o) { return { pitch: 22, parts: [part([0, 0, 0], [mid(0, 0, 0, 14, 14, 14, c, { n: .1 })].concat(o || []))] }; }
  /* a ball of stacked boxes: every pair of axes gets a wider plate, so the outline is round from all sides */
  function orb(c, o) {
    o = o || {}; var s = o.s || 6, b = [], inner = o.i || light(c, .15);
    function add(w, h, d, col) { b.push(mid(0, -h * s / 2, 0, w * s, h * s, d * s, col, o.g)); }
    add(1, .46, .46, inner); add(.46, 1, .46, inner); add(.46, .46, 1, inner);
    add(.9, .72, .46, c); add(.72, .9, .46, c); add(.46, .9, .72, c); add(.46, .72, .9, c); add(.9, .46, .72, c); add(.72, .46, .9, c); add(.76, .76, .76, c);
    b.push(mid(-s * .17, s * .15, s * .455, s * .17, s * .17, .3, '#ffffff', GLOW));
    return { float: .8, parts: [part([0, 6, 0], b.concat(o.on || []), { a: { ax: 1, spin: 40 } })] };
  }
  function arrow(o) { return { yaw: -58, pitch: 26, parts: [part([0, 6, 0], [mid(0, 0, 0, 1.3, 1.3, 20, '#8a6238', o.g), mid(0, -.6, 11, 2.4, 2.4, 2, o.c, o.g), mid(0, -.1, 12.6, 1.4, 1.4, 2, o.c, o.g), mid(0, .4, -8.6, 5.4, .5, 5, '#f2f1ec'), mid(0, -2.1, -8.6, .5, 5.4, 5, '#dddbd4')], { r: [14, 0, 0], a: { ax: 2, spin: 30 } })] }; }
  function bottle(c, o) { return { parts: [part([0, 0, 0], [mid(0, .8, 0, 6.2, 5.2, 6.2, c, { e: .2 }), mid(0, .3, 0, 7.6, 6.4, 7.6, '#d6e6ee', { a: .32, n: 0 }), mid(0, 6.6, 0, 3, 3.4, 3, '#d6e6ee', { a: .5, n: 0 }), mid(0, 9.6, 0, 3.8, 1, 3.8, '#e3eef4', { a: .75, n: 0 }), mid(0, 10.2, 0, 2.2, 1.8, 2.2, '#a5764a')].concat(o || []), { r: [0, 0, -12] })] }; }
  function swirl(c, on) { var k = []; for (var i = 0; i < 4; i++) k.push(part([0, 1.5 + i * 3.2, 0], [mid(0, 0, 0, 5 + i * 2.2, 1.5, 5 + i * 2.2, c, { a: .6, r: [0, i * 20, 0] })], { a: { ax: 1, spin: 120 - i * 20 } })); return k.concat(on || []); }

  /* a dropped item: blocks as a small cube, bars, gems, tools and food as their own little shapes, coloured by their name */
  var STUFF = { diamond: '#5fe0d8', emerald: '#3fce6a', gold: '#f3cf3f', golden: '#f3cf3f', iron: '#d9d9dc', netherite: '#4c454a', copper: '#cd7450', coal: '#33333a', charcoal: '#403a36', redstone: '#d2302a', lapis: '#3558c0', quartz: '#efe8e0', amethyst: '#a678d8', stone: '#87878a', cobblestone: '#7d7d82',
    dirt: '#8a6244', grass: '#6fa34a', sand: '#e0d3a0', gravel: '#8b8584', oak: WOOD.oak, spruce: WOOD.spruce, birch: WOOD.birch, jungle: WOOD.jungle, acacia: WOOD.acacia, dark: WOOD.dark_oak, mangrove: WOOD.mangrove, cherry: WOOD.cherry, bamboo: '#8fbf4a', stick: '#8a6238', bone: '#ecebdf', string: '#eeeeee',
    rotten: '#a85a38', flesh: '#a85a38', gunpowder: '#77777c', arrow: '#c9c4b8', leather: '#a8623a', feather: '#f5f5f2', wool: '#eceeee', beef: '#b8463c', porkchop: '#e59a94', chicken: '#e8c3a0', mutton: '#b8564a', bread: '#c9954a', wheat: '#d9bd55', seeds: '#6fa34a', carrot: '#ef8a2c', potato: '#d9b25a', apple: '#d8392f', kelp: '#5d8a4a', cactus: '#5d9a3a', egg: '#e8dcc0', slime: '#84c268', ender: '#2a8a78', blaze: '#f0a030', obsidian: '#2c2440', netherrack: '#7a3030', glowstone: '#f3cf7a', snow: '#f3f7fa', snowball: '#f3f7fa', ice: '#a3c8f0', prismarine: '#6fb0a0', torch: '#f3b03a', paper: '#f0efe8', book: '#8a5a34', sugar: '#f3f3f0', andesite: '#8d8f8f', diorite: '#c9c9cb', granite: '#a5735c', deepslate: '#55555c', tuff: '#75786f', honey: '#eba02c', pumpkin: '#e08a2c', melon: '#7fae3a' };
  function itemColour(id) {
    var w = id.split('_'), i;
    for (i = 0; i < w.length; i++) { if (WOOL[id.replace(/_(wool|carpet|concrete|terracotta|dye|bed|banner|stained_glass|shulker_box|candle).*$/, '')]) return WOOL[id.replace(/_(wool|carpet|concrete|terracotta|dye|bed|banner|stained_glass|shulker_box|candle).*$/, '')]; if (STUFF[w[i]]) return STUFF[w[i]]; if (WOOL[w[i]]) return WOOL[w[i]]; }
    var h = hash(id); return hsl(h % 360, .42, .56);
  }
  function item(id) {
    var c = itemColour(id), h = '#8a6238', b, t = /_(sword|pickaxe|axe|shovel|hoe|spear)$/.exec(id);
    if (t) {
      var k = t[1];
      b = k === 'sword' ? [mid(0, 0, 0, 1.4, 4.4, 1.4, h), mid(0, 4, 0, 5.4, 1.3, 1.6, dark(c, .2)), mid(0, 5.2, 0, 2.3, 9.4, 1, c), mid(0, 14.4, 0, 1.2, 1.4, .9, light(c, .2))]
        : [mid(0, 0, 0, 1.3, 13, 1.3, h)].concat(k === 'pickaxe' ? [mid(0, 11.6, 0, 8.4, 1.9, 1.5, c), mid(-4.6, 10, 0, 1.9, 2.4, 1.5, c), mid(4.6, 10, 0, 1.9, 2.4, 1.5, c)] : k === 'axe' ? [mid(2, 8, 0, 3.4, 5.4, 1.5, c), mid(-.9, 11, 0, 1.4, 2, 1.5, c)] : k === 'hoe' ? [mid(1.8, 11.6, 0, 5, 1.8, 1.5, c), mid(3.8, 10, 0, 1.4, 1.8, 1.5, c)] : [mid(0, 11, 0, 3.6, 4.6, 1.3, c)]);
      return { float: .6, parts: [part([0, 1, 0], [], { a: { ax: 1, spin: 36 }, k: [part([0, 0, 0], b, { r: [0, 0, -32] })] })] };
    }
    if (/(_ingot|_nugget|^brick|netherite_scrap)$/.test(id)) b = [mid(0, 0, 0, 9, 2, 5, dark(c, .1)), mid(0, 2, 0, 7.4, 1.6, 3.6, c), mid(-1, 3.6, -.4, 4, .3, 1, light(c, .5))];
    else if (/^(diamond|emerald|coal|charcoal|quartz|amethyst_shard|lapis_lazuli|flint|redstone|glowstone_dust|gunpowder|sugar|raw_.*|ender_pearl|slime_ball|snowball|egg)$/.test(id)) b = [mid(0, 1.4, 0, 6, 3.4, 4, c), mid(0, 0, 0, 3.4, 1.6, 2.6, dark(c, .15)), mid(0, 4.6, 0, 4, 1.6, 3, light(c, .2)), mid(-1.2, 3.4, 2, 1.4, 1, .3, '#ffffff', GLOW)];
    else if (/^(stick|blaze_rod|bamboo|arrow|torch|bone|sugar_cane|feather|string|kelp|wheat)$/.test(id)) b = [mid(0, 0, 0, 1.6, 11, 1.6, id === 'torch' ? h : c, { r: [0, 0, -34] })].concat(id === 'torch' ? [mid(3.6, 9.4, 0, 2, 2, 2, '#ffd05a', GLOW)] : id === 'bone' ? [mid(-2.6, 0, 0, 3, 2, 2, c), mid(3, 9.4, 0, 3, 2, 2, c)] : []);
    else if (/(apple|beef|porkchop|chicken|mutton|bread|potato|carrot|seeds|rotten_flesh|leather|cookie|melon_slice|book|paper|map|_dye)/.test(id)) b = [mid(0, 0, 0, 7.4, 3, 5.4, dark(c, .08)), mid(0, 2.6, 0, 5.8, 1.6, 4, light(c, .12))].concat(/apple/.test(id) ? [mid(0, 4, 0, .8, 2, .8, h), mid(1, 5, 0, 1.6, .7, 1, '#6fa34a')] : []);
    else if (/(helmet|chestplate|leggings|boots|elytra)$/.test(id)) b = [mid(0, 0, 0, 8, 7.4, 4, c), mid(0, 5.6, 0, 3, 2, 4.2, dark(c, .5)), mid(-5, 3.4, 0, 2.4, 4, 3.6, dark(c, .12)), mid(5, 3.4, 0, 2.4, 4, 3.6, dark(c, .12))];
    else if (/(bottle|potion)/.test(id)) return bottle(c);
    else if (/chest$/.test(id)) b = chest(0, 0, 0, 9);
    else b = [mid(0, 0, 0, 8, 8, 8, c, { n: .13 }), mid(0, 7.8, 0, 8.05, .5, 8.05, light(c, .16), { n: .13 })];
    return { float: .7, pitch: 20, parts: [part([0, 2, 0], b, { a: { ax: 1, spin: 36 } })] };
  }

  /* ---------------------------------------------------------------- the list */
  var T = {
    player: function (o) { var n = hash(o.name || 'x'), hair = ['#5a3a22', '#2c2422', '#c9954a', '#8a3a22'][n % 4], skin = ['#e6b490', '#c98f68', '#8a5a3c'][n % 3]; return human({ skin: skin, shirt: hsl(n % 360, .5, .5), pants: '#3c4a78', shoe: '#3a3a40', arms: 'down', cut: .4, face: eyes(3.6, 4.2, 2.1, 2, 1.4, '#f7f7f2', '#3f5a9a').concat([mid(0, 1.6, 4.2, 2.6, .7, .4, dark(skin, .35))]), hat: [mid(0, 6.6, -.2, 9.2, 2.6, 9, hair), mid(0, 3, -4, 9.2, 5, 1.4, hair)].concat(pair(function (s) { return mid(s * 4.2, 4, -1.4, 1, 4, 5.4, hair); })) }); },
    mannequin: function () { return human({ skin: '#cfd3d8', shirt: '#b9bec5', pants: '#a4aab2', arms: 'down', face: [mid(0, 3.8, 4.2, 5.4, .8, .4, '#8d949c'), mid(0, 2, 4.2, .8, 4, .4, '#8d949c')] }); },
    zombie: function () { return zombie({}); },
    husk: function () { return zombie({ skin: '#a5946a', shirt: '#7a6a4a', pants: '#5c4f38', shoe: '#4a4030', leg: 10.4 }); },
    drowned: function () { return zombie({ skin: '#5aa39a', shirt: '#3f6f6a', pants: '#3a5580', eye: '#9ff5ee', hat: [mid(2.4, 8.2, -1, 3, .8, 4, '#5d8a3a'), mid(4.4, 3, 0, .6, 5.4, 2.4, '#5d8a3a')], held: { r: [84, 0, 0], b: tridentBoxes() } }); },
    giant: function () { return zombie({}); },
    zombie_villager: function (o) { var c = '#74a862', j = JOB[o.variant]; return villager({ robe: '#6f5a44', job: null, more: { skin: c, arms: 'front', cut: .5, face: rotten(c).slice(0, 2).concat([mid(0, 6, 4, 6.4, .9, .5, '#3f5a36'), nose(c)]), on: j ? [mid(0, 5, 2.5, 6.4, 12.6, 1.2, j[0])] : [mid(0, 9.4, 0, 9.4, 1.4, 6.4, '#4a3828')] } }); },
    skeleton: function () { return skeleton({}); },
    stray: function () { return skeleton({ bone: '#bccbd0', on: [mid(0, 9.4, 0, 8.4, 10, 4.6, '#6f8794'), mid(-2, 6, 0, 3, 4, 4.4, '#5d7480'), mid(2.6, 7.4, 0, 2.6, 3, 4.4, '#5d7480')], hat: [mid(0, 6.4, -.4, 9.2, 2.8, 9.2, '#5d7480')] }); },
    bogged: function () { return skeleton({ bone: '#9aa883', hat: shroom(-1.6, 8.6, 0, '#b3322c').concat([mid(2.4, 8.4, 1, 3.4, .8, 3.4, '#5d7a2a')]), on: [mid(0, 13, .4, 6.8, 5.6, 3.6, '#7a8a5c'), mid(0, 9.2, 0, 6, 1.8, 3, '#9aa883'), mid(1.6, 15, 2, 3, 2, .5, '#5d7a2a')] }); },
    parched: function () { return skeleton({ bone: '#d9c08c', on: [mid(0, 9.4, 0, 7.8, 9.6, 4, '#a5764a'), mid(0, 12, .1, 8, 1.4, 4.2, '#7a5230')], hat: [mid(0, 7.4, -.3, 9.4, 1.6, 9.2, '#a5764a')] }); },
    wither_skeleton: function () { return skeleton({ bone: '#5a565e', leg: 12, armL: 12, arms: 'tool', face: skull('#5a565e', '#17161a'), held: sword('#8d8d92') }); },
    piglin: function () { return piglin({ held: sword('#f3cf3f', '#6b4a2c'), arms: 'tool' }); },
    piglin_brute: function () { return piglin({ shirt: '#33302f', pants: '#2a2726', held: axe('#f3cf3f'), arms: 'tool', on: [mid(0, 9.6, 0, 9.2, 1.6, 5.4, '#e8b83c'), mid(0, 15.8, 0, 9.4, 3, 5.6, '#e8b83c')] }); },
    zombified_piglin: function () { return piglin({ skin: '#dc8f78', ear2: '#7fa35c', shirt: '#7fa35c', pants: '#6b4a34', held: sword('#f3cf3f', '#6b4a2c'), arms: 'tool', hat: [mid(2.2, 2.4, .1, 3.7, 5.3, 7.9, '#8fae66')] }); },
    creeper: creeper,
    enderman: function () { var c = '#2e2a3a'; return human({ skin: c, shirt: c, pants: c, shoe: dark(c, .2), leg: 21, legW: 2.3, bodyW: 7.6, bodyH: 11, bodyD: 4, armW: 2.3, armL: 21, head: 8.4, headH: 8, stride: 3, face: flat(pair(function (s) { return [mid(s * 2.4, 3.4, 4.05, 2.9, 1.3, .5, '#e07af5', GLOW), mid(s * 2.4, 3.4, 4.3, 1.1, 1.3, .4, '#f7d9ff', GLOW)]; })) }); },
    villager: function (o) { return villager({ job: o.variant }); },
    wandering_trader: function () { return villager({ robe: '#3f62a8', more: { sleeve: '#4a70ba', on: [mid(0, 9.4, 0, 9.4, 1.4, 6.4, '#e8b83c'), mid(0, 2, 2.7, 2.4, 16, 1, '#c84a44')], hat: [mid(0, 5.8, -.8, 9.6, 5, 9, '#35549a'), mid(0, 0, -4, 9.6, 8, 2.4, '#35549a')] } }); },
    witch: function () { return villager({ robe: '#5a3a78', more: { hat: [mid(0, 8.4, 0, 14, 1.1, 14, '#33283c'), mid(0, 9.4, 0, 8.4, 3.4, 8.4, '#33283c'), mid(0, 9.6, 0, 8.6, 1.3, 8.6, '#5d8a3a'), mid(.4, 12.6, -.6, 6, 3.4, 6, '#33283c', { r: [-6, 0, -5] }), mid(1.2, 15.6, -1.6, 3.4, 3.4, 3.4, '#33283c', { r: [-14, 0, -12] }), mid(2, 18.4, -2.6, 1.6, 2, 1.6, '#33283c')], on: [mid(0, 9.4, 0, 9.4, 1.6, 6.4, '#3a2a4a'), mid(0, 9.6, 3.2, 2, 1.4, .5, '#e8b83c')], onHead: [part([.9, 1.2, 6.2], [mid(0, 0, 0, .9, .9, .9, '#6f8a4a')])] } }); },
    vindicator: function () { return illager({ held: axe('#c9ced3') }); },
    pillager: function () { return illager({ robe: null, pants: '#4a4038', shirt: '#53504a', sleeve: '#53504a', arms: 'bow', held: crossbow(), on: [mid(0, 9.4, 0, 9, 1.3, 6, '#3a2f28'), mid(0, 12, 2.3, 1.2, 7, .8, '#3a2f28', { r: [0, 0, 30] })] }); },
    evoker: function () { return illager({ arms: 'up', shirt: '#2f3036', sleeve: '#2f3036', on: [mid(0, 2, 2.9, 2.2, 16.6, .8, '#e8b83c'), mid(0, 9.4, 0, 9, 1.3, 6, '#e8b83c')] }); },
    illusioner: function () { return illager({ shirt: '#3a5aa0', robe: '#2f4a86', sleeve: '#3a5aa0', arms: 'bow', held: bow('#8a5f35'), hat: [mid(0, 6.6, -.6, 9.2, 4, 9, '#2f4a86')] }); },
    vex: function () { return sprite({ c: '#93aabf', w: '#e4eef6', sword: 1, face: pair(function (s) { return mid(s * 1.5, 2.4, 2.8, 1.6, 1.2, .5, '#d8402f', GLOW); }).concat([mid(0, 1, 2.8, 2.4, .6, .5, '#3f4f5f'), mid(-3, 4.6, 0, 1, 2.6, 1.4, '#7d94a8'), mid(3, 4.6, 0, 1, 2.6, 1.4, '#7d94a8')]) }); },
    allay: function () { return sprite({ c: '#3fc6ee', w: '#c9f3ff', g: { e: .25, n: .03 }, face: eyes(2.2, 2.75, 1.5, 1.5, 1.5, '#f7fdff', '#1f5f86').concat([mid(0, 5.6, 0, 4, 1, 4, '#8fe3fa')]) }); },
    iron_golem: golem, snow_golem: snowman, copper_golem: function (o) { return copperGolem({ v: o.variant }); }, warden: warden, creaking: creaking,
    blaze: function () { return blaze({ c: '#f0b030', rod: '#f7c83a', g: { e: .55, n: .1 }, face: [mid(-2, 3.6, 4, 2, 1.4, .5, '#3a2210'), mid(2, 3.6, 4, 2, 1.4, .5, '#3a2210'), mid(0, 5.4, 4, 6.6, .9, .5, '#c97a1c')] }); },
    breeze: function () { return { float: 1, parts: swirl('#a9b8e8').concat([part([0, 0, 0], []), head([0, 14.4, 0], [mid(0, 0, 0, 8.6, 7.6, 8, '#7f8fd8'), mid(0, 7.2, -.4, 9.2, 1.6, 8.8, '#5a62b0'), mid(-4.6, 3, -1, 1.4, 5, 5, '#5a62b0'), mid(4.6, 3, -1, 1.4, 5, 5, '#5a62b0')].concat(eyes(3, 4, 2.1, 2.2, 1.6, '#f7f7ff', '#4a3aa0')))]) }; },
    ghast: function () { return ghast({}); },
    happy_ghast: function () { return ghast({ happy: 1, c: '#f5f3ef' }); },
    wither: wither, ender_dragon: dragon, phantom: phantom, bat: bat, bee: bee,
    cow: function (o) { return cow(o.variant === 'warm' ? { c: '#a8452f', p: '#e9d3b4' } : o.variant === 'cold' ? { c: '#b98a4e', p: '#e3cfa0' } : { c: '#6b4a33', p: '#ece6dc' }); },
    mooshroom: function (o) { var b = o.variant === 'brown', c = b ? '#8a6444' : '#b3302c', m = b ? '#a5805c' : '#d8392f'; return cow({ c: c, p: '#e6e0d8', muzzle: '#e6d5cc', on: shroom(-2, 9, 4, m).concat(shroom(2.4, 9, -2.4, m), shroom(-1.6, 9, -6, m)), onHead: shroom(0, 3.4, 2.4, m) }); },
    pig: function (o) { return pig(o.variant === 'warm' ? { c: '#d9845c' } : o.variant === 'cold' ? { c: '#e0b48c', on: [mid(0, .6, 0, 10.2, 8, 12, '#d9a470', { n: .13 })] } : { c: '#f0a5a2' }); },
    sheep: function (o) { return sheep(o); }, goat: goat,
    wolf: function (o) { var c = { pale: '#d5d3d1', woods: '#8a6a4a', ashen: '#8d95a0', black: '#33323a', chestnut: '#a5785a', rusty: '#c9763a', spotted: '#d0a860', striped: '#b09a70', snowy: '#f0efec' }[o.variant] || '#d5d3d1'; return dog({ c: c, collar: o.tamed ? '#c8372e' : null }); },
    fox: function (o) { return fox({ snow: o.variant === 'snow' }); },
    cat: function (o) { return cat({ v: o.variant || 'tabby', collar: o.tamed ? '#c8372e' : null }); }, ocelot: function () { return cat({ v: 'ocelot' }); },
    horse: function (o) { var q = HORSE[o.variant] || HORSE.chestnut; return horse({ c: q[0], m: q[1] }); },
    donkey: function () { return horse({ c: '#8a7868', m: '#4a3f38', ear: 5, big: .88 }); }, mule: function () { return horse({ c: '#5c3a26', m: '#2c1e16', ear: 4.6, big: .95 }); },
    skeleton_horse: function () { return horse({ c: '#dcdbd2', m: '#c4c3ba', bone: 1, hoof: '#b9b8ae' }); }, zombie_horse: function () { return horse({ c: '#5d8a5a', m: '#3a5a3c', eye: '#1c2a1c', hoof: '#33402f' }); },
    camel: function () { return camel({ c: '#e0a860' }); }, camel_husk: function () { return camel({ c: '#a89a78', eye: '#8ef06a', on: [mid(-3, 9.5, 5, 3, 1, 3, '#7a6f54')] }); },
    llama: function (o) { return llama({ v: o.variant }); }, trader_llama: function (o) { return llama({ v: o.variant, trader: 1 }); },
    polar_bear: function () { return bear({ c: '#f0efea', muzzle: '#e0ddd4' }); },
    panda: function (o) { var b = o.variant === 'brown' ? '#7a5a44' : '#2b2a30', w = '#f0efea'; return bear({ c: w, l: b, front: b, hw: 11, hh: 9.4, ear: b, face: w, patch: b, muzzle: '#e6e4dc', lh: 6.6, on: [mid(0, 4, 5.4, 13.4, 8.4, 6, b)] }); },
    hoglin: function () { return hoglin({ c: '#c0765c', m: '#7a4a34' }); }, zoglin: function () { return hoglin({ c: '#d99a88', m: '#5d8a4a', eye: '#f0c95a', on: [mid(3, 4, -6, 7.4, 7, 6, '#7fa35c', { n: .1 }), mid(-6.6, 3, 2, .4, 5, 6, '#e6ddd0')] }); },
    ravager: ravager, sniffer: sniffer, turtle: turtle, armadillo: armadillo, strider: function () { return strider({}); },
    rabbit: function (o) { return rabbit({ v: o.variant }); }, frog: function (o) { return frog({ v: o.variant }); }, axolotl: function (o) { return axolotl({ v: o.variant }); },
    chicken: function (o) { return chicken({ c: o.variant === 'warm' ? '#d99a4e' : o.variant === 'cold' ? '#7d8a8f' : '#f4f3ee' }); }, parrot: function (o) { return parrot({ v: o.variant }); },
    cod: function () { return fish({ c: '#b99a6c', l: 11 }); }, salmon: function () { return fish({ c: '#b8443c', belly: '#8a9a6a', l: 15, h: 5.4 }); },
    tropical_fish: function (o) { var c = WOOL[o.variant] || WOOL.orange; return fish({ c: c, stripe: o.variant === 'white' ? WOOL.orange : '#f7f5ef', belly: light(c, .1), l: 8, h: 6.4, w: 2.4, fh: 2.8 }); },
    pufferfish: puffer, dolphin: dolphin,
    tadpole: function () { return { float: .8, yaw: -48, parts: [part([0, 5, 0], [mid(0, 0, 0, 5, 4.4, 5, '#6b4a3a'), mid(0, 1.4, 2.5, 2.6, .5, .3, '#3a2620')].concat(dots(2.4, 2.4, 1.5, 1.1, '#15110f'))), tail([0, 7, -2.4], [mid(0, -1.8, -3.6, .9, 3.8, 7.4, '#5a3d30')], { a: { ax: 1, amp: 26, sp: 7 } })] }; },
    squid: function () { return squid({ c: '#3f5a78' }); }, glow_squid: function () { return squid({ c: '#2fa39a', g: { e: .5, n: .1 }, on: [mid(-3.4, 9, 5, 1.2, 1.2, .3, '#c9fff2', GLOW), mid(3, 11, 5, 1, 1, .3, '#c9fff2', GLOW), mid(5, 7, 1, .3, 1.4, 1.4, '#c9fff2', GLOW), mid(-5, 10, -1, .3, 1.2, 1.2, '#c9fff2', GLOW)] }); },
    guardian: function () { return guardian({ c: '#5f9a8c', s: '#e08a4a' }); }, elder_guardian: function () { return guardian({ c: '#cfc9b8', s: '#8d7fb0' }); },
    nautilus: function () { return nautilus({ c: '#e8c3a0', s: '#efe6d8', b: '#c8643c' }); }, zombie_nautilus: function () { return nautilus({ c: '#7fae8a', s: '#a9b39a', b: '#5a7a5c', eye: '#9ff5ee' }); },
    spider: function () { return spider({ c: '#4a403c', e: '#e0342c' }); }, cave_spider: function () { return spider({ c: '#2f5a66', e: '#e0342c' }); },
    silverfish: function () { return worm({ c: '#9aa0a5', fin: 1, w: [[3, 2.4], [4, 3.2], [5, 4.2], [4, 3.4], [3, 2.4], [2, 1.6], [1.4, 1.1]] }); }, endermite: function () { return worm({ c: '#4a3a5c', w: [[4, 3], [5.4, 4.4], [4.4, 3.6], [2, 2]] }); },
    slime: function (o) { return slime({ size: o.size, c: '#7fce6a', core: '#5aa84a', eye: '#23351f' }); },
    sulfur_cube: function (o) { return slime({ size: o.size || 2, c: '#f0dc5a', core: '#d9b02c', eye: '#5a4a14', a: .6 }); },
    magma_cube: function (o) { return magma(o); }, shulker: function (o) { return shulker({ v: o.variant }); },

    item: function (o) { return item((o.item || '').split(':').pop() || 'chest'); }, ominous_item_spawner: function () { return orb('#4a7fa0', { g: { e: .5 } }); },
    experience_orb: function (o) { var s = o.size > 30 ? 8.4 : 6.6; return orb('#8fe03a', { s: s, i: '#e2f25a', g: { e: .8, n: .02 } }); }, experience_bottle: function () { return bottle('#b6e04a'); },
    arrow: function () { return arrow({ c: '#c9ced3' }); }, spectral_arrow: function () { return arrow({ c: '#f7d65a', g: { e: .5 } }); },
    trident: function () { return { yaw: -50, parts: [part([0, 0, 0], tridentBoxes(1), { r: [0, 0, -26] })] }; },
    snowball: function () { return orb('#f3f7fa', { s: 7 }); }, egg: function (o) { return orb(o.variant === 'blue' ? '#8fc8d0' : '#e8d9b8', { s: 7 }); }, ender_pearl: function () { return orb('#1f8a78', { s: 7, i: '#2fb89a' }); },
    eye_of_ender: function () { return orb('#5fae6a', { s: 7, on: [mid(0, -1.4, 3.2, 1.6, 2.8, .5, '#1c2a1c')] }); }, fireball: function () { return orb('#f07a24', { s: 10, i: '#f7b03a', g: { e: .8 } }); }, small_fireball: function () { return orb('#f07a24', { s: 6, i: '#f7b03a', g: { e: .8 } }); },
    dragon_fireball: function () { return orb('#c04ae0', { s: 10, i: '#e89af5', g: { e: .8 } }); }, wither_skull: function () { return { float: .8, parts: [part([0, 2, 0], [mid(0, 0, 0, 8, 8, 8, '#2f2d33'), mid(-2, 3.4, 4, 2.2, 1.7, .5, '#e9eef0', GLOW), mid(2, 3.4, 4, 2.2, 1.7, .5, '#e9eef0', GLOW), mid(0, 1, 4, 5, 1, .5, '#d5dadd', GLOW)])] }; },
    wind_charge: function () { return orb('#c3d0f5', { s: 7, i: '#e8eefc', g: { e: .4, a: .85 } }); }, breeze_wind_charge: function () { return orb('#a9b8e8', { s: 7, i: '#d9e2fa', g: { e: .4, a: .85 } }); },
    shulker_bullet: function () { return orb('#e6ddf0', { s: 7, i: '#b98ad0', g: { e: .3 } }); }, llama_spit: function () { return orb('#f0f0ec', { s: 5 }); },
    potion: function () { return bottle('#4a6fe0'); }, splash_potion: function () { return bottle('#e05a9a'); }, lingering_potion: function () { return bottle('#9a5ae0'); },
    firework_rocket: function () { return { parts: [part([0, 0, 0], [mid(0, 0, 0, 1, 7, 1, '#8a6238'), mid(0, 5, 0, 4.4, 7.4, 4.4, '#d8392f'), mid(0, 7.4, 0, 4.5, 1.6, 4.5, '#f0ede6'), mid(0, 12.4, 0, 3, 1.4, 3, '#4350ae'), mid(0, 13.8, 0, 1.4, 1.4, 1.4, '#4350ae')], { r: [0, 0, -16] })] }; },
    fishing_bobber: function () { return { float: .6, parts: [part([0, 2, 0], [mid(0, 0, 0, 5, 2.6, 5, '#f0ede6'), mid(0, 2.6, 0, 5, 2.4, 5, '#d8392f'), mid(0, 5, 0, 1, 3, 1, '#33323a')])] }; },
    evoker_fangs: function () { return { parts: [part([0, 0, 0], [mid(0, 0, 0, 11, 2, 11, '#6b6f6c')])].concat(pair(function (s) { return part([s * 4.6, 1.6, 0], [mid(0, 0, 0, 3, 11, 9, '#8d938f'), mid(s * -1.8, 7, 3, 1.4, 2, 1.4, '#f0eee4'), mid(s * -1.8, 7, -3, 1.4, 2, 1.4, '#f0eee4'), mid(s * -1.8, 9.4, 0, 1.4, 2, 1.4, '#f0eee4')], { r: [0, 0, s * -14], a: { ax: 2, amp: s * 14, sp: 3 } }); })) }; },
    area_effect_cloud: function () { var b = [], i; for (i = 0; i < 9; i++) { var a = i * 2.4, r = 2 + i; b.push(mid(Math.sin(a) * r, i % 3, Math.cos(a) * r, 5, 2.6, 5, i % 2 ? '#b98ae0' : '#d9b4f0', { a: .55 })); } return { pitch: 26, parts: [part([0, 0, 0], b, { a: { ax: 1, spin: 14 } })] }; },
    lightning_bolt: function () { return { parts: [part([0, 0, 0], [box(-1, 0, -1, 2.6, 7, 2, '#fff3a8', { r: [0, 0, 18], e: 1 }), box(-3.6, 5.4, -1, 7, 2, 2, '#fff3a8', GLOW), box(1.4, 6.4, -1, 2.6, 7, 2, '#ffe35a', { r: [0, 0, 14], e: 1 }), box(-1.4, 12.4, -1, 5.6, 2, 2, '#fff3a8', GLOW), box(-2.4, 13.4, -1, 2.6, 7, 2, '#ffe35a', { r: [0, 0, 12], e: 1 })])] }; },
    tnt: function () { return { pitch: 22, parts: [part([0, 0, 0], tntBoxes(0, 0, 0, 14), { a: { grow: .02, sp: 6 } })] }; },
    falling_block: function (o) { return cube(o.item ? itemColour(o.item.split(':').pop()) : '#e0d3a0'); },
    minecart: function () { return cart({}); }, chest_minecart: function () { return cart({ kind: 'chest' }); }, tnt_minecart: function () { return cart({ kind: 'tnt' }); }, furnace_minecart: function () { return cart({ kind: 'furnace' }); }, hopper_minecart: function () { return cart({ kind: 'hopper' }); }, spawner_minecart: function () { return cart({ kind: 'spawner' }); }, command_block_minecart: function () { return cart({ kind: 'command_block' }); },
    armor_stand: function () { var c = '#b08a56', d = dark(c, .15); return { parts: [part([0, 0, 0], [mid(0, 0, 0, 12, 1.2, 12, '#9a9aa0', { n: .1 }), mid(0, 1.2, 0, 10, .5, 10, '#aeaeb4', { n: .1 })].concat(pair(function (s) { return mid(s * 1.9, 1.2, 0, 1.6, 10.4, 1.6, c); }), [mid(0, 11, 0, 7, 1.6, 1.8, d)], pair(function (s) { return mid(s * 1.9, 12, 0, 1.5, 7, 1.5, c); }), [mid(0, 18.6, 0, 11, 2.2, 2.2, c), mid(0, 20.6, 0, 1.6, 6.4, 1.6, c)], pair(function (s) { return mid(s * 6.2, 10.4, 0, 1.5, 10, 1.5, d, { r: [0, 0, s * 6] }); })))] }; },
    item_frame: function (o) { return frame(o, 0); }, glow_item_frame: function (o) { return frame(o, 1); },
    painting: function () { return { yaw: -24, pitch: 8, parts: [part([0, 0, 0], [mid(0, 0, 0, 20, 15, 1.4, '#7b5632'), mid(0, 1.4, .8, 17, 12.2, .4, '#8fc8e8', { n: .03 }), mid(0, 1.4, 1, 17, 4.4, .4, '#5d8a4a'), mid(-3.4, 4.6, .95, 7, 4.4, .4, '#6b7f9a'), mid(-3.4, 8.2, .95, 3.4, 2, .4, '#f0f4f7'), mid(5, 9.4, .95, 2.6, 2.6, .4, '#ffd75a', GLOW), mid(4.6, 4, 1.05, 1, 3, .4, '#6b4a2c'), mid(4.6, 6, 1.1, 3.4, 2.8, .4, '#3f7a3a')])] }; },
    leash_knot: function () { return { parts: [part([0, 0, 0], [mid(0, 0, 0, 4, 16, 4, WOOD.oak), mid(0, 8, 0, 5.4, 3.4, 5.4, '#7a4f2c'), mid(3.6, 8.6, 1.6, 3, 1.4, 1.4, '#7a4f2c'), mid(5, 3.6, 1.6, 1.3, 6, 1.3, '#7a4f2c')])] }; },
    end_crystal: function () { return { parts: [part([0, 0, 0], [mid(0, 0, 0, 13, 3.4, 13, '#4a464f', { n: .12 }), mid(0, 3.2, 0, 11, .4, 11, '#66606e')]), part([0, 14, 0], [mid(0, -3.4, 0, 6.8, 6.8, 6.8, '#e060c8', { r: [35, 0, 45], e: .7 }), mid(0, -5.4, 0, 10.8, 10.8, 10.8, '#e8d9f5', { r: [35, 0, 45], a: .34, n: 0 })], { a: { ax: 1, spin: 50, up: 0 } })] }; },
    text_display: function () { return { yaw: -22, pitch: 8, parts: [part([0, 0, 0], [mid(0, 0, 0, 20, 10, 1, '#2f3440'), mid(-1.6, 6.2, .6, 14, 1.5, .5, '#f0f2f7', GLOW), mid(-3.4, 3.6, .6, 10.4, 1.5, .5, '#b9c3d6', GLOW), mid(-5, 1.2, .6, 7, 1.3, .5, '#b9c3d6', GLOW)])] }; },
    block_display: function () { return cube('#6fa34a', [mid(0, -.05, 0, 14.1, 10, 14.1, '#8a6244', { n: .1 })]); }, item_display: function () { return item('diamond'); },
    interaction: function () { return { pitch: 20, parts: [part([0, 0, 0], [mid(0, 0, 0, 12, 14, 12, '#8fd0f0', { a: .3, n: 0 })].concat(edges(12, 14, '#3f9ac8')))] }; }, marker: function () { return { parts: [part([0, 0, 0], [mid(0, 5, 0, 7, 7, 4, '#d8392f'), mid(0, 7, 2.1, 3, 3, .5, '#f7f5ef'), mid(0, 2.4, 0, 4, 3, 3, '#d8392f'), mid(0, 0, 0, 1.6, 2.6, 1.6, '#b02a22')])] }; },
    cushion: function (o) { var c = WOOL[o.variant] || '#c8574a'; return { pitch: 26, parts: [part([0, 0, 0], [mid(0, .6, 0, 13, 3.4, 13, c, { n: .08 }), mid(0, 0, 0, 11.4, 4.8, 11.4, light(c, .1), { n: .08 }), mid(0, 4.6, 0, 1.8, .6, 1.8, dark(c, .25))].concat(flat(pair(function (s) { return [mid(s * 6.6, 1.4, 6.6, 1.6, 1.6, 1.6, '#e8c95a'), mid(s * 6.6, 1.4, -6.6, 1.6, 1.6, 1.6, '#e8c95a')]; }))))] }; }
  };
  T.giant.big = 1;
  function edges(w, h, c) { var b = []; pair(function (s) { pair(function (q) { b.push(mid(s * w / 2, 0, q * w / 2, .8, h, .8, c), mid(s * w / 2, q > 0 ? h - .4 : 0, 0, .8, .8, w, c), mid(0, q > 0 ? h - .4 : 0, s * w / 2, w, .8, .8, c)); }); }); return b; }
  function tridentBoxes(up) { var y = up ? 0 : -8, c = '#5fc4b8'; return [box(-.7, y, -.7, 1.4, 17, 1.4, dark(c, .25)), box(-3, y + 16, -.7, 6, 1.4, 1.4, c), box(-.6, y + 17, -.6, 1.2, 5.4, 1.2, c), box(-3, y + 17, -.6, 1.2, 4, 1.2, c), box(1.8, y + 17, -.6, 1.2, 4, 1.2, c)]; }
  function frame(o, glow) { var c = glow ? '#d9c24a' : '#a9834e', k = o.item ? itemColour(o.item.split(':').pop()) : null; return { yaw: -22, pitch: 8, parts: [part([0, 0, 0], [mid(0, 0, 0, 14, 14, 1.4, c), mid(0, 1.8, .7, 10.4, 10.4, .6, '#c9a06a', glow ? { e: .3 } : null)].concat(k ? [mid(0, 4.4, 1.6, 5.2, 5.2, 1.6, k, { n: .1 }), mid(-.8, 7.4, 2.5, 1.6, 1, .3, light(k, .6))] : []))] }; }

  /* new and modded types: by the words in their name, else a friendly stand-in of the category in a colour of its own */
  function guess(id, cat, o) {
    var h = hash(id), c = hsl(h % 360, .42, .56), d = dark(c, .3);
    if (/_(boat|raft)$/.test(id)) return boat({ id: id });
    if (/minecart/.test(id)) return cart({ kind: /chest/.test(id) ? 'chest' : null });
    var words = [['zombie', 'zombie'], ['skeleton', 'skeleton'], ['spider', 'spider'], ['creeper', 'creeper'], ['villager', 'villager'], ['golem', 'iron_golem'], ['horse', 'horse'], ['cow', 'cow'], ['pig', 'pig'], ['sheep', 'sheep'], ['wolf', 'wolf'], ['dog', 'wolf'], ['cat', 'cat'], ['fox', 'fox'], ['bear', 'polar_bear'], ['chicken', 'chicken'], ['duck', 'chicken'], ['bird', 'parrot'], ['slime', 'slime'], ['squid', 'squid'], ['ghast', 'ghast'], ['dragon', 'ender_dragon'], ['arrow', 'arrow'], ['bee', 'bee'], ['rabbit', 'rabbit'], ['frog', 'frog'], ['turtle', 'turtle'], ['fish', null], ['potion', 'splash_potion'], ['frame', 'item_frame'], ['display', 'block_display']];
    for (var i = 0; i < words.length; i++) if (words[i][1] && new RegExp('(^|_)' + words[i][0] + '($|_)').test(id)) return T[words[i][1]](o);
    if (cat === 'water' || /fish/.test(id)) return fish({ c: c, stripe: light(c, .4), l: 10, h: 6 });
    if (cat === 'projectile') return orb(c);
    if (cat === 'xp') return T.experience_orb(o);
    if (cat === 'vehicle') return cart({});
    if (cat === 'item') return item(id);
    if (cat === 'player') return T.player(o);
    if (cat === 'villager') return villager({ robe: c });
    if (cat === 'hostile') return { parts: pair(function (s) { return part([s * 3, 4, 0], [mid(0, -4, 0, 3.6, 4.6, 4, d)]); }).concat([part([0, 4, 0], [mid(0, 0, 0, 13, 12, 11, c, { n: .1 }), mid(0, 2.2, 5.4, 7.4, 2.6, .6, '#241c22'), mid(-2.4, 3.8, 5.8, 1.2, 1.2, .5, '#f7f5ef'), mid(0, 2.2, 5.8, 1.2, 1.2, .5, '#f7f5ef'), mid(2.4, 3.8, 5.8, 1.2, 1.2, .5, '#f7f5ef')].concat(eyes(6.8, 5.4, 3, 2.8, 2.4, '#f7f7f2', '#c0392f'), pair(function (s) { return mid(s * 4.6, 11.6, 0, 2, 4.4, 2, '#e8e2d0', { r: [0, 0, s * -18] }); })), { a: { grow: .02, sp: 2.2 } })], pair(function (s) { return part([s * 7.6, 10, 0], [mid(0, -6, 0, 2.6, 7, 3, d)], { r: [-30, 0, s * 10], a: { ax: 0, amp: 14, sp: 2.4, ph: s, still: 1 } }); })) };
    if (cat === 'passive') return beast({ body: c, leg: d, bw: 8.4, bh: 7.6, bl: 12, lh: 5.4, lw: 2.8, head: head([0, 11, 5.6], [mid(0, -3, 2, 7.8, 7.2, 6.4, light(c, .1)), mid(0, -2.6, 5.2, 4, 2.4, 1, light(c, .4)), mid(0, -1, 5.9, 1.4, .9, .5, d)].concat(eyes(.6, 5.1, 2.4, 1.8, 1.8, '#f7f7f2', '#26262c'), ears(3, 3.8, 1.6, 2, 3, 1.4, d, 10))), tail: tail([0, 11, -6], [mid(0, 0, -.6, 2, 4, 2, d)], { r: [-30, 0, 0] }) });
    return { pitch: 22, parts: [part([0, 0, 0], [mid(0, 0, 0, 12, 12, 12, c, { n: .08 })].concat(edges(12, 12, d), [mid(-1.2, 8.4, 6.1, 3.4, 1.4, .5, '#ffffff'), mid(1.4, 6, 6.1, 1.4, 3, .5, '#ffffff'), mid(.2, 4.8, 6.1, 1.4, 1.6, .5, '#ffffff'), mid(.2, 2.4, 6.1, 1.4, 1.4, .5, '#ffffff')]))] };
  }

  /* spec: {type, category, variant, baby, size, item, sheared, tamed, name} */
  E.model = function (spec) {
    var full = String(spec.type || ''), vanilla = full.indexOf('minecraft:') === 0, id = full.split(':').pop();
    var m = vanilla && T[id] ? T[id](spec) : guess(id, spec.category, spec);
    if (spec.baby) m = { parts: [part([0, 0, 0], [], { s: .62, k: m.parts.map(function (p, i) { return p.headed || (i === m.parts.length - 1 && p.a && p.a.ax === 1) ? ex(p, { s: 1.45 }) : p; }) })], float: (m.float || 0) * .6, yaw: m.yaw, pitch: m.pitch };
    return m;
  };
  E.models = Object.keys(T);
})();
