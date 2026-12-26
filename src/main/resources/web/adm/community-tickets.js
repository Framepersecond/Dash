/* Tickets page (/staff): quick replies, one-click status and replies without leaving the conversation. The actions are the panel's own
   /action requests (staff_ticket_status, staff_ticket_reply, staff_ticket_delete); afterwards the list and the conversation are refreshed. */
(function (K) {
  'use strict';
  K.pages.tickets = function (root) {
    function queue() { return root.__cmQueue; }
    function toBottom(dt) { var th = dt && K.$('[data-cm-thread]', dt); if (th) { var box = th.closest('.cm-d-body') || th; box.scrollTop = box.scrollHeight; } }
    root.addEventListener('cm:select', function (e) { toBottom(e.detail && e.detail.el); });

    root.addEventListener('click', function (e) {
      var c = e.target.closest('[data-cm-canned]');
      if (!c) return;
      var ta = K.$('textarea[name="reply"]', c.closest('form'));
      if (!ta) return;
      ta.value = c.getAttribute('data-text') || '';
      ta.dispatchEvent(new Event('input', { bubbles: true }));
      ta.focus();
    });
    root.addEventListener('input', function (e) {
      var ta = e.target.closest && e.target.closest('textarea[name="reply"]');
      if (!ta) return;
      var cnt = K.$('[data-cm-count]', ta.closest('form'));
      if (cnt) cnt.textContent = ta.value.length + ' / ' + (ta.getAttribute('maxlength') || 2000);
    });
    root.addEventListener('keydown', function (e) {
      var ta = e.target.closest && e.target.closest('textarea[name="reply"]');
      if (ta && e.key === 'Enter' && (e.ctrlKey || e.metaKey)) {
        e.preventDefault();
        var f = ta.closest('form');
        if (f.requestSubmit) f.requestSubmit(K.$('[data-cm-send]', f)); else f.submit();
      }
    });

    function closeMenus(except) {
      K.$$('.cm-catmenu', root).forEach(function (m) {
        if (m !== except && !m.hidden) { m.hidden = true; var b = m.parentNode && K.$('[data-cm-catbtn]', m.parentNode); if (b) b.setAttribute('aria-expanded', 'false'); }
      });
    }
    root.addEventListener('click', function (e) {
      var btn = e.target.closest('[data-cm-catbtn]');
      if (!btn) { closeMenus(null); return; }
      var menu = K.$('.cm-catmenu', btn.parentNode);
      closeMenus(menu);
      menu.hidden = !menu.hidden;
      btn.setAttribute('aria-expanded', menu.hidden ? 'false' : 'true');
      if (!menu.hidden) { var cur = K.$('[aria-current]', menu) || K.$('button', menu); if (cur) cur.focus(); }
    });
    root.addEventListener('keydown', function (e) { if (e.key === 'Escape') closeMenus(null); });

    root.addEventListener('submit', function (e) {
      var f = e.target.closest('form[data-cm-act]');
      if (!f) return;
      e.preventDefault();
      if (f.classList.contains('cm-status') && e.submitter && e.submitter.name) {
        // A status clicked while an answer is being typed is the status "after sending": it is kept in the reply box,
        // nothing is saved yet, and the typed text stays exactly as it is.
        var detail = f.closest('[data-cm-detail]');
        var ta0 = detail && K.$('textarea[name="reply"]', detail);
        var after = detail && K.$('[data-cm-after]', detail);
        if (ta0 && after && ta0.value.trim()) {
          after.value = e.submitter.value;
          after.dispatchEvent(new Event('change', { bubbles: true }));
          K.toast(K.t('The status is set when you send the answer.'));
          return;
        }
      }
      var params = new URLSearchParams(new FormData(f));
      if (e.submitter && e.submitter.name) params.set(e.submitter.name, e.submitter.value);
      if (f.__busy) return;
      f.__busy = true;
      var btns = K.$$('button', f);
      btns.forEach(function (b) { b.disabled = true; });
      K.post(f.getAttribute('action') || '/action', params).then(function (r) {
        if (!r.ok) throw new Error(r.status);
        var json = (r.headers.get('content-type') || '').indexOf('json') >= 0;
        return (json ? r.json() : Promise.resolve(null)).then(function (res) {
          if (res && res.ok === false) { K.toast(K.t(res.message || 'Request failed. Please try again.'), true); return false; }
          K.toast(K.t(f.getAttribute('data-done') || 'Saved'));
          return true;
        });
      }).then(function (done) {
        if (!done) return null;
        var ta = K.$('textarea[name="reply"]', f);
        if (ta) { ta.value = ''; ta.dispatchEvent(new Event('input', { bubbles: true })); }
        var q = queue();
        return q ? q.refresh() : null;
      }).catch(function () {
        K.toast(K.t('Request failed. Please try again.'), true);
      }).then(function () {
        f.__busy = false;
        btns.forEach(function (b) { b.disabled = false; });
      });
    });
    var q0 = queue();
    if (q0 && q0.sel) toBottom(q0.detail(q0.sel));
  };
})(window.__cmKit);
