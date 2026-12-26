/* Status page editor: the live picture of the public page. The picture is the page itself, drawn by the server from the values on the form
   (GET <page>/preview) and shown as a sandboxed iframe document, so none of its scripts run and nothing is published. */
(function (K) {
  'use strict';
  K.pages.status = function (root) {
    var box = K.$('[data-cm-preview]', root);
    if (!box) return;
    var frame = K.$('[data-cm-pv-frame]', box), stage = K.$('[data-cm-pv-stage]', box), busy = K.$('[data-cm-pv-busy]', box), note = K.$('[data-cm-pv-note]', box);
    var form = K.$('form[data-cm-form]', root);
    var st = { mood: 'live', theme: document.documentElement.getAttribute('data-theme') === 'light' ? 'light' : 'dark', device: 'desktop' };
    var timer = 0, loaded = false, seq = 0;

    K.$$('[data-cm-pv]', box).forEach(function (b) {
      var g = b.getAttribute('data-cm-pv'), v = b.getAttribute('data-value');
      if (g === 'theme') b.setAttribute('aria-pressed', v === st.theme ? 'true' : 'false');
      b.addEventListener('click', function () {
        st[g] = v;
        K.$$('[data-cm-pv="' + g + '"]', box).forEach(function (o) { o.setAttribute('aria-pressed', o === b ? 'true' : 'false'); });
        note.hidden = st.mood === 'live';
        if (g === 'device') fit(); else load();
      });
    });

    function fit() {
      var w = stage.clientWidth || 600, h = stage.clientHeight || 560;
      var W = st.device === 'mobile' ? 390 : 1200;
      var scale = Math.min(1, w / W);
      frame.style.width = W + 'px';
      frame.style.height = Math.ceil(h / scale) + 'px';
      frame.style.transform = 'scale(' + scale + ')';
      frame.style.left = Math.max(0, Math.round((w - W * scale) / 2)) + 'px';
    }

    function load() {
      if (!form || root.querySelector('[data-cm-panel="page"]').hidden) { loaded = false; return; }
      var params = new URLSearchParams(new FormData(form));
      params.set('mood', st.mood);
      params.set('theme', st.theme);
      var mine = ++seq;
      box.setAttribute('data-busy', '1');
      fetch(K.U(root.getAttribute('data-preview') + '?' + params.toString()), { credentials: 'same-origin', cache: 'no-store' }).then(function (r) {
        if (!r.ok) throw new Error(r.status);
        return r.text();
      }).then(function (html) {
        if (mine !== seq) return;
        frame.srcdoc = html;
        loaded = true;
        fit();
      }).catch(function () {
        if (mine === seq) K.toast(K.t('The picture could not be loaded.'), true);
      }).then(function () { if (mine === seq) box.removeAttribute('data-busy'); });
    }

    function later() { clearTimeout(timer); timer = setTimeout(load, 380); }
    if (form) { form.addEventListener('input', later); form.addEventListener('change', later); }
    root.addEventListener('cm:tab', function (e) { if (e.detail === 'page') { fit(); if (!loaded) load(); } });
    if (window.ResizeObserver) new ResizeObserver(fit).observe(stage);
    fit();
    load();
  };
})(window.__cmKit);
