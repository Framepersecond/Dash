/* Renderer of the entity models (Dash family): one off-screen WebGL canvas for everything on the page, copied into plain 2D canvases.
   Models come from ent-models.js as parts made of boxes; no textures, no libraries. Without WebGL the same boxes are painted
   filled in plain JavaScript on a 2D canvas. */
(function () {
  'use strict';
  var E = window.DashEnt = window.DashEnt || {};
  var D2R = Math.PI / 180, STRIDE = 16;
  var reduce = !!(window.matchMedia && matchMedia('(prefers-reduced-motion: reduce)').matches);

  /* ---------------------------------------------------------------- matrices (column major, 4x4) */
  function ident() { return [1, 0, 0, 0, 0, 1, 0, 0, 0, 0, 1, 0, 0, 0, 0, 1]; }
  function mul(a, b) {
    var o = new Array(16);
    for (var c = 0; c < 4; c++) for (var r = 0; r < 4; r++) o[c * 4 + r] = a[r] * b[c * 4] + a[4 + r] * b[c * 4 + 1] + a[8 + r] * b[c * 4 + 2] + a[12 + r] * b[c * 4 + 3];
    return o;
  }
  function move(x, y, z) { return [1, 0, 0, 0, 0, 1, 0, 0, 0, 0, 1, 0, x, y, z, 1]; }
  function scale(s) { return [s, 0, 0, 0, 0, s, 0, 0, 0, 0, s, 0, 0, 0, 0, 1]; }
  function rot(ax, deg) {
    var a = deg * D2R, c = Math.cos(a), s = Math.sin(a);
    if (ax === 0) return [1, 0, 0, 0, 0, c, s, 0, 0, -s, c, 0, 0, 0, 0, 1];
    if (ax === 1) return [c, 0, -s, 0, 0, 1, 0, 0, s, 0, c, 0, 0, 0, 0, 1];
    return [c, s, 0, 0, -s, c, 0, 0, 0, 0, 1, 0, 0, 0, 0, 1];
  }
  function rot3(r) { return mul(mul(rot(1, r[1]), rot(0, r[0])), rot(2, r[2])); }
  function apply(m, x, y, z) { return [m[0] * x + m[4] * y + m[8] * z + m[12], m[1] * x + m[5] * y + m[9] * z + m[13], m[2] * x + m[6] * y + m[10] * z + m[14]]; }

  /* ---------------------------------------------------------------- boxes to triangles */
  var FACES = [ /* normal, four corners (0/1 per axis), the two axes that span the face */
    [[0, 0, 1], [[0, 0, 1], [1, 0, 1], [1, 1, 1], [0, 1, 1]], 0, 1], [[0, 0, -1], [[1, 0, 0], [0, 0, 0], [0, 1, 0], [1, 1, 0]], 0, 1],
    [[1, 0, 0], [[1, 0, 1], [1, 0, 0], [1, 1, 0], [1, 1, 1]], 2, 1], [[-1, 0, 0], [[0, 0, 0], [0, 0, 1], [0, 1, 1], [0, 1, 0]], 2, 1],
    [[0, 1, 0], [[0, 1, 1], [1, 1, 1], [1, 1, 0], [0, 1, 0]], 0, 2], [[0, -1, 0], [[0, 0, 0], [1, 0, 0], [1, 0, 1], [0, 0, 1]], 0, 2]];
  function rgb(c) { if (c.length === 4) c = '#' + c[1] + c[1] + c[2] + c[2] + c[3] + c[3]; var n = parseInt(c.slice(1), 16); return [(n >> 16 & 255) / 255, (n >> 8 & 255) / 255, (n & 255) / 255]; }
  function addBox(out, b) {
    var s = [b.w, b.h, b.d], o = [b.x, b.y, b.z], c = rgb(b.c), m = b.r ? rot3(b.r) : null;
    var mid = [b.x + b.w / 2, b.y + b.h / 2, b.z + b.d / 2];
    FACES.forEach(function (f) {
      var fw = s[f[2]], fh = s[f[3]];
      if (fw < .001 || fh < .001) return;
      var n = f[0]; if (m) { var q = apply(m, n[0], n[1], n[2]); n = q; }
      var uv = [[0, 0], [fw, 0], [fw, fh], [0, fh]];
      [0, 1, 2, 0, 2, 3].forEach(function (i) {
        var k = f[1][i], p = [o[0] + k[0] * s[0], o[1] + k[1] * s[1], o[2] + k[2] * s[2]];
        if (m) { var t = apply(m, p[0] - mid[0], p[1] - mid[1], p[2] - mid[2]); p = [t[0] + mid[0], t[1] + mid[1], t[2] + mid[2]]; }
        out.push(p[0], p[1], p[2], n[0], n[1], n[2], c[0], c[1], c[2], b.a == null ? 1 : b.a, uv[i][0], uv[i][1], fw, fh, b.e || 0, b.n == null ? .055 : b.n);
      });
    });
  }
  /* Flattens a model into one vertex list with a range per part: solid boxes first, see-through ones after them. */
  function bake(model) {
    var data = [], nodes = [];
    (function walk(list, parent) {
      list.forEach(function (p) {
        var nd = { p: p.p || [0, 0, 0], r: p.r || [0, 0, 0], s: p.s || 1, a: p.a || null, parent: parent }, solid = [], clear = [];
        (p.b || []).forEach(function (b) { addBox(b.a != null && b.a < 1 ? clear : solid, b); });
        nd.at = data.length / STRIDE; nd.n = solid.length / STRIDE; data.push.apply(data, solid);
        nd.at2 = data.length / STRIDE; nd.n2 = clear.length / STRIDE; data.push.apply(data, clear);
        nodes.push(nd);
        if (p.k) walk(p.k, nodes.length - 1);
      });
    })(model.parts, -1);
    var baked = { v: new Float32Array(data), nodes: nodes, model: model };
    var mats = pose(baked, 0), box = { minY: 1e9, maxY: -1e9, r: 0, foot: 0 };
    each(baked, mats, function (q) { box.minY = Math.min(box.minY, q[1]); box.maxY = Math.max(box.maxY, q[1]); box.r = Math.max(box.r, Math.hypot(q[0], q[2])); });
    each(baked, mats, function (q) { if (q[1] < box.minY + 4) box.foot = Math.max(box.foot, Math.hypot(q[0], q[2])); });
    baked.box = box;
    return baked;
  }
  function each(baked, mats, fn) {
    var v = baked.v;
    baked.nodes.forEach(function (nd, i) {
      [[nd.at, nd.n], [nd.at2, nd.n2]].forEach(function (g) { for (var k = g[0]; k < g[0] + g[1]; k++) fn(apply(mats[i], v[k * STRIDE], v[k * STRIDE + 1], v[k * STRIDE + 2]), k); });
    });
  }
  /* The matrix of every part at time t (seconds); t = 0 is the still picture. */
  function pose(baked, t) {
    var out = [], fl = baked.model.float ? baked.model.float * Math.sin(t * 1.7) : 0;
    baked.nodes.forEach(function (nd) {
      var r = nd.r.slice(), p = nd.p.slice(), s = nd.s, a = nd.a;
      if (a) {
        var w = Math.sin(t * (a.sp || 1.5) + (a.ph || 0)) * (t === 0 && a.still ? 0 : 1);
        if (a.spin) r[a.ax || 0] += a.spin * t; else if (a.amp) r[a.ax || 0] += a.amp * w;
        if (a.up) p[1] += a.up * w;
        if (a.grow) s *= 1 + a.grow * w;
      }
      if (nd.parent < 0) p[1] += fl;
      var m = mul(move(p[0], p[1], p[2]), rot3(r));
      if (s !== 1) m = mul(m, scale(s));
      out.push(nd.parent < 0 ? m : mul(out[nd.parent], m));
    });
    return out;
  }

  /* ---------------------------------------------------------------- WebGL */
  var VS = 'attribute vec3 p;attribute vec3 n;attribute vec4 c;attribute vec4 u;attribute vec2 x;uniform mat4 m;uniform mat4 v;uniform vec4 f;uniform float low;'
    + 'varying vec4 vc;varying vec4 vu;varying vec2 vx;varying vec3 vn;varying float vy;'
    + 'void main(){vec4 w=m*vec4(p,1.);vy=w.y-low;vec4 q=v*w;vn=mat3(v[0].xyz,v[1].xyz,v[2].xyz)*(mat3(m[0].xyz,m[1].xyz,m[2].xyz)*n);vc=c;vu=u;vx=x;'
    + 'float k=1.-q.z*f.w;gl_Position=vec4(q.x*f.x,(q.y+f.z)*f.y,-q.z*.0016*k,k);}';
  var FS = 'precision mediump float;varying vec4 vc;varying vec4 vu;varying vec2 vx;varying vec3 vn;varying float vy;'
    + 'float h(vec2 a){return fract(sin(dot(a,vec2(41.3,289.1)))*7583.5);}'
    + 'void main(){vec3 n=normalize(vn);vec3 c=vc.rgb;'
    + 'float g=h(floor(vu.xy*.999+.001)+floor(vu.zw*3.1))-.5;c*=1.+g*2.*vx.y;'
    + 'vec2 d=min(vu.xy,vu.zw-vu.xy);float e=min(d.x,d.y);float big=step(1.6,min(vu.z,vu.w));'
    + 'float bev=(1.-smoothstep(.0,.42,e))*big;c=mix(c,c*1.16+.035,bev*step(vx.x,.5));'
    + 'float l=.60+.30*(n.y*.5+.5)+.34*max(dot(n,normalize(vec3(-.45,.75,.62))),0.);'
    + 'l*=mix(.84,1.,smoothstep(0.,7.,vy));'
    + 'vec3 lit=c*l*mix(vec3(.93,.96,1.07),vec3(1.05,1.01,.95),clamp(n.y*.5+.55+n.x*-.2,0.,1.));'
    + 'c=mix(lit,c*1.08,vx.x);gl_FragColor=vec4(c*vc.a,vc.a);}';
  var gl = null, cv = null, prog = null, loc = null, bufs = [], tried = false;
  function start() {
    if (tried) return gl;
    tried = true;
    try {
      cv = document.createElement('canvas'); cv.width = cv.height = 64;
      var o = { alpha: true, antialias: true, depth: true, premultipliedAlpha: true, preserveDrawingBuffer: true };
      gl = cv.getContext('webgl', o) || cv.getContext('experimental-webgl', o);
      if (!gl) return null;
      prog = gl.createProgram();
      [[gl.VERTEX_SHADER, VS], [gl.FRAGMENT_SHADER, FS]].forEach(function (s) {
        var sh = gl.createShader(s[0]); gl.shaderSource(sh, s[1]); gl.compileShader(sh);
        if (!gl.getShaderParameter(sh, gl.COMPILE_STATUS)) throw new Error(gl.getShaderInfoLog(sh));
        gl.attachShader(prog, sh);
      });
      gl.linkProgram(prog);
      if (!gl.getProgramParameter(prog, gl.LINK_STATUS)) throw new Error(gl.getProgramInfoLog(prog));
      loc = { m: gl.getUniformLocation(prog, 'm'), v: gl.getUniformLocation(prog, 'v'), f: gl.getUniformLocation(prog, 'f'), low: gl.getUniformLocation(prog, 'low') };
      ['p', 'n', 'c', 'u', 'x'].forEach(function (k) { loc['a' + k] = gl.getAttribLocation(prog, k); });
      cv.addEventListener('webglcontextlost', function (e) { e.preventDefault(); gl = null; tried = false; bufs.forEach(function (b) { b.buf = null; }); bufs = []; });
    } catch (err) { gl = null; if (window.console) console.warn('Entity models: WebGL is not available, painting without it.', err && err.message); }
    return gl;
  }
  function bind(baked) {
    if (!baked.buf) {
      baked.buf = gl.createBuffer();
      gl.bindBuffer(gl.ARRAY_BUFFER, baked.buf); gl.bufferData(gl.ARRAY_BUFFER, baked.v, gl.STATIC_DRAW);
      bufs.push(baked);
      if (bufs.length > 40) { var old = bufs.shift(); gl.deleteBuffer(old.buf); old.buf = null; }
    } else gl.bindBuffer(gl.ARRAY_BUFFER, baked.buf);
    [['ap', 3, 0], ['an', 3, 3], ['ac', 4, 6], ['au', 4, 10], ['ax', 2, 14]].forEach(function (a) { gl.enableVertexAttribArray(loc[a[0]]); gl.vertexAttribPointer(loc[a[0]], a[1], gl.FLOAT, false, STRIDE * 4, a[2] * 4); });
  }

  /* ---------------------------------------------------------------- one picture */
  /* Draws a baked model into a w x h rectangle of ctx. o: yaw, pitch (degrees), t (seconds), fit ('turn' keeps the size while turning), zoom, shadow. */
  function draw(ctx, baked, w, h, o) {
    var view = mul(rot(0, o.pitch), rot(1, o.yaw)), mats = pose(baked, o.t || 0), b = baked.box;
    var x0 = 1e9, x1 = -1e9, y0 = 1e9, y1 = -1e9;
    if (o.fit === 'turn') {
      var cp = Math.cos(o.pitch * D2R), sp = Math.abs(Math.sin(o.pitch * D2R)), fl = baked.model.float || 0;
      x0 = -b.r; x1 = b.r; y0 = (b.minY - fl) * cp - b.r * sp; y1 = (b.maxY + fl) * cp + b.r * sp;
    } else each(baked, mats, function (q) { var p = apply(view, q[0], q[1], q[2]); x0 = Math.min(x0, p[0]); x1 = Math.max(x1, p[0]); y0 = Math.min(y0, p[1]); y1 = Math.max(y1, p[1]); });
    var cx = (x0 + x1) / 2, cy = (y0 + y1) / 2, sc = Math.min(w / (x1 - x0), h / (y1 - y0)) * (o.zoom || .92);
    if (o.maxScale) sc = Math.min(sc, o.maxScale);
    view = mul(move(-cx, 0, 0), view);
    if (o.shadow) {
      var lift = Math.max(0, b.minY), fy = o.pitch * D2R, gx = w / 2 - cx * sc, gy = h / 2 + (cy + 0) * sc, rx = Math.max(3, b.foot * 1.12 + lift * .12) * sc, ry = rx * Math.max(.16, Math.sin(fy));
      ctx.save(); ctx.translate(gx, gy); ctx.scale(1, ry / rx);
      var gr = ctx.createRadialGradient(0, 0, rx * .15, 0, 0, rx), al = o.shadow * Math.max(.35, 1 - lift / 40);
      gr.addColorStop(0, 'rgba(0,0,0,' + al + ')'); gr.addColorStop(.6, 'rgba(0,0,0,' + al * .55 + ')'); gr.addColorStop(1, 'rgba(0,0,0,0)');
      ctx.fillStyle = gr; ctx.beginPath(); ctx.arc(0, 0, rx, 0, 7); ctx.fill(); ctx.restore();
    }
    if (start()) {
      var W = Math.ceil(w), H = Math.ceil(h);
      if (cv.width < W || cv.height < H) { cv.width = Math.max(cv.width, W); cv.height = Math.max(cv.height, H); }
      gl.viewport(0, 0, W, H); gl.enable(gl.SCISSOR_TEST); gl.scissor(0, 0, W, H);
      gl.clearColor(0, 0, 0, 0); gl.clear(gl.COLOR_BUFFER_BIT | gl.DEPTH_BUFFER_BIT);
      gl.enable(gl.DEPTH_TEST); gl.enable(gl.CULL_FACE); gl.enable(gl.BLEND); gl.blendFunc(gl.ONE, gl.ONE_MINUS_SRC_ALPHA);
      gl.useProgram(prog); bind(baked);
      gl.uniformMatrix4fv(loc.v, false, view); gl.uniform4f(loc.f, sc * 2 / W, sc * 2 / H, -cy, .0022); gl.uniform1f(loc.low, b.minY);
      baked.nodes.forEach(function (nd, i) { if (nd.n) { gl.uniformMatrix4fv(loc.m, false, mats[i]); gl.drawArrays(gl.TRIANGLES, nd.at, nd.n); } });
      /* see-through boxes: first the depth of their nearest side, then the colour, so their back never shines through */
      var clear = baked.nodes.some(function (nd) { return nd.n2; });
      if (clear) {
        [false, true].forEach(function (colour) {
          gl.colorMask(colour, colour, colour, colour); gl.depthFunc(colour ? gl.LEQUAL : gl.LESS);
          baked.nodes.forEach(function (nd, i) { if (nd.n2) { gl.uniformMatrix4fv(loc.m, false, mats[i]); gl.drawArrays(gl.TRIANGLES, nd.at2, nd.n2); } });
        });
        gl.colorMask(true, true, true, true); gl.depthFunc(gl.LESS);
      }
      ctx.drawImage(cv, 0, cv.height - H, W, H, 0, 0, W, H);
    } else paint(ctx, baked, mats, view, w, h, sc, cy);
    return true;
  }
  /* Without WebGL: the same triangles filled pixel by pixel with a depth buffer, at twice the size and scaled down for smooth edges. */
  var soft = null;
  function paint(ctx, baked, mats, view, w, h, sc, cy) {
    var k = w * h > 90000 ? 1 : 2, W = Math.ceil(w * k), H = Math.ceil(h * k), v = baked.v;
    if (!soft || soft.w !== W || soft.h !== H) {
      var c = document.createElement('canvas'); c.width = W; c.height = H;
      soft = { c: c, w: W, h: H, x: c.getContext('2d'), z: new Float32Array(W * H) }; soft.img = soft.x.createImageData(W, H);
    }
    var px = soft.img.data, zb = soft.z, S = sc * k;
    px.fill(0); zb.fill(-1e9);
    function tri(m, at) {
      var q = [], a, b, d, i;
      for (i = 0; i < 3; i++) { a = (at + i) * STRIDE; b = apply(m, v[a], v[a + 1], v[a + 2]); d = 1 + b[2] * .0022; q.push([W / 2 + b[0] * S * d, H / 2 - (b[1] - cy) * S * d, b[2]]); }
      var area = (q[1][0] - q[0][0]) * (q[2][1] - q[0][1]) - (q[1][1] - q[0][1]) * (q[2][0] - q[0][0]);
      if (area >= 0) return;
      var s0 = at * STRIDE, n = [0, 1, 2].map(function (r) { return m[r] * v[s0 + 3] + m[4 + r] * v[s0 + 4] + m[8 + r] * v[s0 + 5]; }), nl = Math.hypot(n[0], n[1], n[2]) || 1;
      var ny = n[1] / nl, dt = Math.max(0, (n[0] * -.45 + n[1] * .75 + n[2] * .62) / nl / 1.073), l = v[s0 + 14] > .5 ? 1.05 : .6 + .3 * (ny * .5 + .5) + .34 * dt, al = v[s0 + 9], no = v[s0 + 15];
      var x0 = Math.max(0, Math.floor(Math.min(q[0][0], q[1][0], q[2][0]))), x1 = Math.min(W - 1, Math.ceil(Math.max(q[0][0], q[1][0], q[2][0]))), y0 = Math.max(0, Math.floor(Math.min(q[0][1], q[1][1], q[2][1]))), y1 = Math.min(H - 1, Math.ceil(Math.max(q[0][1], q[1][1], q[2][1])));
      for (var y = y0; y <= y1; y++) for (var x = x0; x <= x1; x++) {
        var X = x + .5, Y = y + .5;
        var w0 = ((q[1][0] - X) * (q[2][1] - Y) - (q[1][1] - Y) * (q[2][0] - X)) / area, w1 = ((q[2][0] - X) * (q[0][1] - Y) - (q[2][1] - Y) * (q[0][0] - X)) / area, w2 = 1 - w0 - w1;
        if (w0 < -.0001 || w1 < -.0001 || w2 < -.0001) continue;
        var z = w0 * q[0][2] + w1 * q[1][2] + w2 * q[2][2], o = y * W + x;
        if (z <= zb[o]) continue;
        zb[o] = z;
        var tu = Math.floor(w0 * v[s0 + 10] + w1 * v[s0 + STRIDE + 10] + w2 * v[s0 + 2 * STRIDE + 10] + .001), tv = Math.floor(w0 * v[s0 + 11] + w1 * v[s0 + STRIDE + 11] + w2 * v[s0 + 2 * STRIDE + 11] + .001);
        var g = Math.sin(tu * 41.3 + tv * 289.1 + v[s0 + 12] * 7) * 7583.5, f = l * (1 + (g - Math.floor(g) - .5) * 2 * no) * 255 * al, p = o * 4, r = 1 - al;
        px[p] = px[p] * r + v[s0 + 6] * f; px[p + 1] = px[p + 1] * r + v[s0 + 7] * f; px[p + 2] = px[p + 2] * r + v[s0 + 8] * f; px[p + 3] = px[p + 3] * r + 255 * al;
      }
    }
    var ms = mats.map(function (m) { return mul(view, m); });
    baked.nodes.forEach(function (nd, i) { for (var a = nd.at; a < nd.at + nd.n; a += 3) tri(ms[i], a); });
    baked.nodes.forEach(function (nd, i) { for (var a = nd.at2; a < nd.at2 + nd.n2; a += 3) tri(ms[i], a); });
    soft.x.putImageData(soft.img, 0, 0);
    ctx.save(); ctx.imageSmoothingEnabled = true; ctx.imageSmoothingQuality = 'high'; ctx.drawImage(soft.c, 0, 0, W, H, 0, 0, W / k, H / k); ctx.restore();
  }

  /* ---------------------------------------------------------------- cache of baked models */
  var baked = {}, order = [];
  function key(s) { return [s.type, s.category, s.variant || '', s.baby ? 1 : 0, s.size || 0, s.item || '', s.sheared ? 1 : 0, s.tamed ? 1 : 0, /:player$/.test(s.type) ? s.name || '' : ''].join('|'); }
  function get(spec) {
    var k = key(spec);
    if (!baked[k]) {
      try { baked[k] = bake(E.model(spec)); } catch (err) { baked[k] = bake(E.model({ type: 'dash:unknown', category: 'other' })); if (window.console) console.warn('Entity model', spec.type, err); }
      order.push(k);
      if (order.length > 160) { var old = order.shift(), b = baked[old]; if (b && b.buf && gl) { gl.deleteBuffer(b.buf); bufs = bufs.filter(function (x) { return x !== b; }); } delete baked[old]; }
    }
    return baked[k];
  }

  /* ---------------------------------------------------------------- still pictures (list rows, type picker) */
  var stills = {}, queue = [], busy = false;
  function still(spec, px) {
    var k = key(spec) + '@' + px;
    if (!stills[k]) {
      var c = document.createElement('canvas'); c.width = c.height = px;
      var m = get(spec);
      draw(c.getContext('2d'), m, px, px, { yaw: m.model.yaw == null ? -32 : m.model.yaw, pitch: m.model.pitch == null ? 16 : m.model.pitch, t: 0, zoom: .94 });
      stills[k] = c;
    }
    return stills[k];
  }
  function work() {
    busy = false;
    var end = performance.now() + 7, later = [];
    while (queue.length && performance.now() < end) {
      var j = queue.shift();
      if (j.run) { j.run(); continue; }
      if (!j.c.isConnected && j.tries++ < 30) { later.push(j); continue; }
      if (!j.c.isConnected) continue;
      try { j.c.getContext('2d').drawImage(still(j.spec, j.c.width), 0, 0); j.c.setAttribute('data-on', '1'); } catch (_) { }
    }
    queue = queue.concat(later);
    next();
  }
  function next() { if (!busy && queue.length) { busy = true; requestAnimationFrame(work); } }
  /* A canvas of size x size CSS pixels that gets its picture in one of the next frames; a few pictures per frame. */
  E.thumb = function (spec, size) {
    var c = document.createElement('canvas'), dpr = Math.min(3, Math.max(1, window.devicePixelRatio || 1)), px = Math.round(size * dpr);
    c.className = 'ent-3d'; c.width = c.height = px; c.style.width = c.style.height = size + 'px'; c.setAttribute('aria-hidden', 'true');
    var ready = stills[key(spec) + '@' + px];
    if (ready) { c.getContext('2d').drawImage(ready, 0, 0); c.setAttribute('data-on', '1'); } else { queue.push({ c: c, spec: spec, tries: 0 }); next(); }
    return c;
  };

  /* A still picture for drawing onto another canvas: null until it is ready, then ready() is called once. */
  var asked = {};
  E.sprite = function (spec, px, ready) {
    var k = key(spec) + '@' + px;
    if (stills[k]) return stills[k];
    if (!asked[k]) { asked[k] = 1; queue.push({ run: function () { still(spec, px); delete asked[k]; ready(); } }); next(); }
    return null;
  };

  /* ---------------------------------------------------------------- the turnable view */
  E.view = function (canvas) {
    var ctx = canvas.getContext('2d'), m = null, yaw = -32, pitch = 14, vy = 0, sway = true, t0 = performance.now(), raf = 0, dead = false, seen = true, drag = null, W = 0, H = 0, dpr = 1;
    function size() {
      dpr = Math.min(2, Math.max(1, window.devicePixelRatio || 1));
      W = Math.max(40, Math.round(canvas.clientWidth * dpr)); H = Math.max(40, Math.round(canvas.clientHeight * dpr));
      if (canvas.width !== W || canvas.height !== H) { canvas.width = W; canvas.height = H; }
    }
    function frame(now) {
      raf = 0;
      if (dead || !m) return;
      var t = reduce ? 0 : (now - t0) / 1000;
      if (!drag && Math.abs(vy) > .02) { yaw += vy; vy *= .93; }
      ctx.clearRect(0, 0, W, H);
      draw(ctx, m, W, H, { yaw: yaw + (sway && !reduce ? Math.sin(t * .55) * 16 : 0), pitch: pitch, t: t, fit: 'turn', zoom: .86, shadow: .34 });
      if (canvas.isConnected && seen && !document.hidden && !reduce) again();
    }
    function again() { if (!raf && !dead) raf = requestAnimationFrame(frame); }
    function touch() { if (sway) { yaw += reduce ? 0 : Math.sin((performance.now() - t0) / 1000 * .55) * 16; sway = false; } }
    canvas.addEventListener('pointerdown', function (e) { touch(); drag = { x: e.clientX, y: e.clientY }; vy = 0; try { canvas.setPointerCapture(e.pointerId); } catch (_) { } canvas.setAttribute('data-drag', '1'); });
    canvas.addEventListener('pointermove', function (e) {
      if (!drag) return;
      vy = (e.clientX - drag.x) * .55; yaw += vy; pitch = Math.max(-25, Math.min(75, pitch + (e.clientY - drag.y) * .4)); drag = { x: e.clientX, y: e.clientY }; again();
    });
    function up() { drag = null; canvas.removeAttribute('data-drag'); if (reduce) vy = 0; again(); }
    canvas.addEventListener('pointerup', up); canvas.addEventListener('pointercancel', up);
    canvas.addEventListener('dblclick', home);
    function home() { yaw = m && m.model.yaw != null ? m.model.yaw : -32; pitch = m && m.model.pitch != null ? m.model.pitch : 14; vy = 0; sway = true; t0 = performance.now(); again(); }
    canvas.addEventListener('keydown', function (e) {
      var k = { ArrowLeft: [-15, 0], ArrowRight: [15, 0], ArrowUp: [0, -8], ArrowDown: [0, 8] }[e.key];
      if (k) { touch(); yaw += k[0]; pitch = Math.max(-25, Math.min(75, pitch + k[1])); again(); e.preventDefault(); e.stopPropagation(); }
      else if (e.key === 'Home') { home(); e.preventDefault(); }
    });
    var io = window.IntersectionObserver ? new IntersectionObserver(function (l) { seen = l[l.length - 1].isIntersecting; if (seen) again(); }) : null;
    if (io) io.observe(canvas);
    var ro = window.ResizeObserver ? new ResizeObserver(function () { size(); again(); }) : null;
    if (ro) ro.observe(canvas);
    function vis() { if (!document.hidden) again(); }
    document.addEventListener('visibilitychange', vis);
    return {
      show: function (spec) { var n = get(spec); if (n !== m) { m = n; home(); } size(); again(); },
      stop: function () { dead = true; if (raf) cancelAnimationFrame(raf); if (io) io.disconnect(); if (ro) ro.disconnect(); document.removeEventListener('visibilitychange', vis); }
    };
  };
  E.renderStill = still;
  E.webgl = function () { return !!start(); };
})();
