/* Setup assistant: one question per screen, then a list of what will change, then one button that does it. The server decides what
   may be asked and what really changes (dash.guide.SetupAssistant); this file only draws and collects the answers.
   A click changes the screen in place (class changes with transitions), it is only drawn anew when the question changes. */
(function (K) {
  'use strict';
  var h = K.h, t = K.t, tf = K.tf, calm = !!(window.matchMedia && matchMedia('(prefers-reduced-motion: reduce)').matches);

  /* What fits which kind of server. Only used for things nobody has set up yet. */
  var KINDS = {
    friends: { join: 'list', web: [], chat: 'off', backup: 24, restart: 'off' },
    open: { join: 'open', web: ['community-status', 'public-support', 'ban-appeals'], chat: 'on', backup: 12, restart: 'daily' },
    test: { join: 'open', web: [], chat: 'off', backup: 24, restart: 'off' }
  };
  var NAMES = { kind: 'Your server', menu: 'Panel', join: 'Joining', web: 'Player pages', address: 'Address', chat: 'Chat', backup: 'Backups', restart: 'Restarts', discord: 'Discord', check: 'Check' };
  var ICONS = { kind: 'dns', menu: 'dashboard_customize', join: 'login', web: 'language', address: 'link', chat: 'forum', backup: 'inventory_2', restart: 'restart_alt', discord: 'webhook', check: 'task_alt' };
  var RUN = { whitelist: ['join', 'address'], status: ['web', 'address'], tickets: ['web', 'address'], appeals: ['web', 'address'], chat: ['chat'], backups: ['backup'], restarts: ['restart'], discord: ['discord'] };
  var ADD = { status: 'community-status', tickets: 'public-support', appeals: 'ban-appeals' };
  var ANSWER = {
    kind: { friends: 'With friends', open: 'Public', test: 'Trying out' }, menu: { minimal: 'Simple', normal: 'Usual', full: 'Everything' },
    join: { open: 'Everyone', list: 'Whitelist', apply: 'With application' }, restart: { off: 'Never', keep: 'As planned', daily: 'Every day', weekly: 'Once a week' }
  };
  /* the screens of a public page: which answers they hold and which page the preview shows */
  var PAGES = {
    form: { page: 'whitelist-apply', keys: ['a_title', 'a_intro', 'a_questions', 'a_discord', 'a_lookup'] },
    rules: { page: 'whitelist-apply', part: 'rules', keys: ['a_rules', 'a_must'] },
    after: { keys: ['a_hint', 'a_notify', 'a_welcome', 'a_greet', 'a_keep'] },
    'community-status': { page: 'community-status', keys: ['s_name', 's_players', 's_max', 's_uptime', 's_incidents', 's_maintenance', 's_tps', 's_badge', 's_auto'] },
    'public-support': { page: 'public-support', keys: ['t_title', 't_intro', 't_answer', 't_notify'] },
    'ban-appeals': { page: 'ban-appeals', keys: ['b_title', 'b_intro', 'b_wait', 'b_hint', 'b_ticket', 'b_notify'] },
    look: { keys: ['l_title', 'l_tagline'] }
  };
  /* texts Dash uses while a field is empty */
  var STANDARD = { a_title: 'Apply for the whitelist', t_title: 'Contact the team', b_title: 'Ban appeal', s_name: 'Server' };
  var GREETING = 'Your whitelist application was approved. Welcome!';
  var QUESTIONS = ['How old are you?', 'How did you find us?', 'What do you like to build or play?', 'Have you played on other servers?', 'Do you know someone who plays here?'];
  var RULES = [['Building', 'Do not destroy or take what others built.', 'Ask before you build next to somebody.'], ['Chat', 'Be friendly. No insults and no hate.', 'No spam and no advertising.'],
    ['Fair play', 'No cheats and no hacked clients.', 'Report bugs instead of using them.'], ['PvP', 'Only fight when both players want to.'], ['Accounts', 'One account per person.', 'Never share your password.']];

  K.pages.assistant = function (root) {
    var box = K.$('[data-as]', root), S = JSON.parse(box.getAttribute('data-as')), run = box.getAttribute('data-run') || 'all', back = box.getAttribute('data-back') || '';
    var A = JSON.parse(JSON.stringify(S.now)), seen = {}, cur = '', busy = false, moving = false, error = null, live = [];
    A.kind = ''; A.time = '04:00'; A.day = 'mon'; A.hook = ''; A.events = ['server_start_stop', 'security', 'autopilot'];
    if (!A.age) A.age = 12;
    A.a_questions = lines(A.a_questions);
    A.a_rules = String(A.a_rules || '').replace(/\r/g, '');
    if (!A.a_greet || A.a_greet === '&a' + GREETING) A.a_greet = '&a' + t(GREETING);
    Object.keys(STANDARD).forEach(function (k) { if (A[k] === STANDARD[k]) A[k] = ''; });
    if (!A.langs.length) { var ui = (document.documentElement.lang || 'en').slice(0, 2); A.langs = S.languages.some(function (l) { return l.id === ui; }) ? (ui === 'en' ? ['en'] : [ui, 'en']) : ['en']; }
    /* what is set up already is left out of the full run; "again" holds what somebody wants to change anyway */
    var all = run === 'all', again = {}, only = ADD[run] || '';
    function known(s) { return S.answered.indexOf(s) >= 0 && !again[topic(s)]; }
    var ids = (all ? S.sections : RUN[run] || []).filter(function (s) { return S.sections.indexOf(s) >= 0; });
    if (!all) {
      if (ADD[run] && A.web.indexOf(ADD[run]) < 0) A.web.push(ADD[run]);
      if (run === 'whitelist' && S.canApply) A.join = 'apply';
      if (run === 'chat') A.chat = 'on';
      if (run === 'backups' && !A.backup) A.backup = 24;
      if (run === 'restarts' && A.restart === 'off') A.restart = 'daily';
    }

    function lines(s) { return String(s || '').split('\n').map(function (x) { return x.trim(); }).filter(Boolean); }
    function untouched(s) { return S.untouched.indexOf(s) >= 0; }
    function publicPages() { return ids.indexOf('web') >= 0 && A.web.length > 0 || ids.indexOf('join') >= 0 && A.join === 'apply'; }
    /* the screens that make sense with the answers so far; the ones of a public page follow the question that opens it */
    function steps() {
      var out = [];
      ids.forEach(function (s) {
        if (s === 'address') { if (publicPages()) { if (S.canApply) out.push('look'); out.push(s); } return; }
        if (s === 'web' && only) { out.push(only); return; } /* the setup of one page asks about this page only */
        out.push(s);
        if (s === 'join' && A.join === 'apply' && S.canApply) out.push('form', 'rules', 'after');
        if (s === 'web') ['community-status', 'public-support', 'ban-appeals'].forEach(function (p) { if (A.web.indexOf(p) >= 0) out.push(p); });
      });
      /* one page: its own questions always, name and address of the website only the first time */
      out = out.filter(function (s) { return !known(s) || !all && topic(s) !== 'address'; });
      if (all && out.some(function (s) { return KINDS.open[s] !== undefined && untouched(s); })) out.unshift('kind');
      return out.concat('check');
    }
    /* the parts the server has to look at for these screens */
    function sections(list) {
      var out = [];
      list.forEach(function (s) {
        if (s === 'kind' || s === 'check') return;
        out.push(s === 'look' ? (A.web.length && ids.indexOf('web') >= 0 ? 'web' : 'join') : topic(s));
      });
      return out.filter(function (s, i) { return out.indexOf(s) === i && ids.indexOf(s) >= 0; });
    }
    function topic(s) { return s === 'form' || s === 'rules' || s === 'after' ? 'join' : s === 'look' ? 'address' : PAGES[s] ? 'web' : s; }
    function topics(list) { return list.map(topic).filter(function (x, i, a) { return a.indexOf(x) === i; }); }
    function suggest(kind) {
      var k = KINDS[kind];
      ['join', 'web', 'chat', 'backup', 'restart'].forEach(function (s) { if (untouched(s) && !known(s) && !seen[s] && S.sections.indexOf(s) >= 0) A[s] = Array.isArray(k[s]) ? k[s].slice() : k[s]; });
    }
    function short(s) {
      if (s === 'web') return A.web.length ? tf('{0} open', A.web.length) : t('None');
      if (s === 'address') return A.where === 'own' ? tf('Port {0}', A.port) : t('Like the panel');
      if (s === 'chat') return t(A.chat === 'on' ? 'Filtered' : 'Not filtered');
      if (s === 'backup') return A.backup === 0 ? t('Off') : A.backup === 24 ? t('Every day') : A.backup === 1 ? t('Every hour') : tf('Every {0} hours', A.backup);
      if (s === 'discord') return A.hook ? t('Connected') : S.webhooks > 0 ? t('Stays connected') : t('Skipped');
      if (s === 'restart' && A.restart === 'daily') return tf('Every day at {0}', A.time);
      return ANSWER[s] && ANSWER[s][A[s]] ? t(ANSWER[s][A[s]]) : '';
    }
    function pageAnswers(screen, o) {
      PAGES[screen].keys.forEach(function (k) {
        var v = A[k]; if (v === undefined) return;
        o[k] = v === true ? '1' : v === false ? '0' : Array.isArray(v) ? v.join('\n') : v === '' && STANDARD[k] ? STANDARD[k] : v;
      });
      return o;
    }
    function form() {
      var list = steps(), o = { sections: sections(list).join(','), answered: list.filter(function (s) { return seen[s] && s !== 'kind' && s !== 'check'; }).join(',') };
      ['menu', 'join', 'where', 'port', 'address', 'chat', 'age', 'backup', 'restart', 'time', 'day', 'hook'].forEach(function (k) { o[k] = A[k]; });
      o.web = A.web.join(','); o.langs = A.langs.join(','); o.events = A.events.join(',');
      list.forEach(function (s) { if (PAGES[s] && seen[s]) pageAnswers(s, o); });
      try { o.zone = Intl.DateTimeFormat().resolvedOptions().timeZone || ''; } catch (e) { o.zone = ''; }
      return o;
    }
    /* an answer that is there at once would only flash by: hold the waiting screen for a moment */
    function send(path, hold) {
      var least = new Promise(function (ok) { setTimeout(ok, calm ? 0 : hold || 0); });
      return Promise.all([K.post('/setup-guide/' + path, form()).then(function (r) { if (!r.ok) throw new Error(); return r.json(); }), least]).then(function (x) { return x[0]; });
    }

    /* ---------- building blocks ---------- */
    function mi(n, cls) { return h('span', { 'class': 'mi' + (cls ? ' ' + cls : ''), 'aria-hidden': 'true' }, n); }
    function txt(tag, cls, s) { return h(tag, { 'class': cls }, t(s)); }
    function btn(kind, icon, label, on, last) {
      var b = h('button', { type: 'button', 'class': 'cm-btn', 'data-k': kind });
      if (icon && !last) b.appendChild(mi(icon));
      b.appendChild(txt('span', 'lbl', label));
      if (icon && last) b.appendChild(mi(icon));
      b.addEventListener('click', on); return b;
    }
    /* something changed: everything on the screen adjusts itself, nothing is drawn anew */
    function changed() {
      if (error) { error = null; var e = K.$('.as-error', main); if (e) e.remove(); }
      live.forEach(function (f) { f(); }); drawRail(steps()); later();
    }
    function onoff(b, on, aria) { b.classList.toggle('is-on', !!on); b.setAttribute(aria, on ? 'true' : 'false'); }
    function flip(list, value) { var i = list.indexOf(value); if (i < 0) list.push(value); else list.splice(i, 1); }
    /* options: [value, icon, title, text, tag]; multi = several may be on */
    function cards(key, options, multi) {
      var g = h('div', { 'class': 'as-cards' + (options.length > 3 ? ' is-many' : ''), role: multi ? 'group' : 'radiogroup' });
      options.forEach(function (o) {
        var b = h('button', { type: 'button', 'class': 'as-card', role: multi ? 'checkbox' : 'radio' });
        b.appendChild(mi(o[1], 'as-card-ico'));
        var x = h('span', { 'class': 'as-card-txt' }); x.appendChild(txt('b', '', o[2])); if (o[3]) x.appendChild(txt('span', '', o[3])); b.appendChild(x);
        if (o[4]) b.appendChild(txt('em', '', o[4]));
        b.appendChild(mi('check', 'as-tick'));
        b.addEventListener('click', function () { if (multi) flip(A[key], o[0]); else { A[key] = o[0]; if (key === 'kind') suggest(o[0]); } changed(); });
        live.push(function () { onoff(b, multi ? A[key].indexOf(o[0]) >= 0 : A[key] === o[0], 'aria-checked'); });
        g.appendChild(b);
      });
      return g;
    }
    function chip(label, test, toggle) {
      var b = h('button', { type: 'button', 'class': 'as-chip' });
      b.appendChild(mi('check')); b.appendChild(txt('span', '', label));
      b.addEventListener('click', function () { toggle(); changed(); });
      live.push(function () { onoff(b, test(), 'aria-pressed'); }); return b;
    }
    function chips(key, options, multi) {
      var g = h('div', { 'class': 'as-chips', role: 'group' });
      options.forEach(function (o) {
        g.appendChild(chip(o[1], function () { return multi ? A[key].indexOf(o[0]) >= 0 : A[key] === o[0]; }, function () { if (multi) flip(A[key], o[0]); else A[key] = o[0]; }));
      });
      return g;
    }
    /* several yes/no answers as chips: [key, label] */
    function flags(options) {
      var g = h('div', { 'class': 'as-chips', role: 'group' });
      options.forEach(function (o) { g.appendChild(chip(o[1], function () { return A[o[0]]; }, function () { A[o[0]] = !A[o[0]]; })); });
      return g;
    }
    function toggle(key, icon, label, hint) {
      var b = h('button', { type: 'button', 'class': 'as-switch', role: 'switch' }), x = h('span', { 'class': 'as-switch-txt' });
      b.appendChild(mi(icon)); x.appendChild(txt('b', '', label)); if (hint) x.appendChild(txt('span', '', hint)); b.appendChild(x);
      b.appendChild(h('span', { 'class': 'as-knob', 'aria-hidden': 'true' }));
      b.addEventListener('click', function () { A[key] = !A[key]; changed(); });
      live.push(function () { onoff(b, A[key], 'aria-checked'); }); return b;
    }
    function rows(list) { var d = h('div', { 'class': 'as-switches' }); list.forEach(function (n) { d.appendChild(n); }); return d; }
    /* a part that opens and closes smoothly with an answer */
    function when(test, nodes) {
      var d = h('div', { 'class': 'as-when' }), i = h('div', { 'class': 'as-when-in' }); nodes.forEach(function (n) { i.appendChild(n); }); d.appendChild(i);
      live.push(function () { var on = test(); d.classList.toggle('is-open', on); i.inert = !on; }); return d;
    }
    function field(label, key, attrs, hint, tall) {
      var l = h('label', { 'class': 'as-field' }); l.appendChild(txt('b', '', label));
      var i = h(tall ? 'textarea' : 'input', attrs); i.value = A[key];
      i.addEventListener('input', function () { A[key] = tall ? i.value : i.value.trim(); changed(); });
      live.push(function () { if (document.activeElement !== i && i.value !== String(A[key])) i.value = A[key]; });
      l.appendChild(i); if (hint) l.appendChild(txt('small', '', hint)); return l;
    }
    function line(label, key, max, hint, place) { return field(label, key, { type: 'text', maxlength: max, placeholder: t(place || STANDARD[key] || ''), autocomplete: 'off' }, hint); }
    function area(label, key, max, n, place, hint) { return field(label, key, { maxlength: max, rows: n, placeholder: place ? t(place) : '' }, hint, true); }
    function group(label, node, hint) { var d = h('div', { 'class': 'as-group' }); d.appendChild(txt('b', 'as-label', label)); if (hint) d.appendChild(txt('small', 'as-hint', hint)); d.appendChild(node); return d; }
    function note(icon, s) { var d = h('div', { 'class': 'as-note' }); d.appendChild(mi(icon)); d.appendChild(txt('span', '', s)); return d; }

    /* the questions of the application form: suggestions to switch on, an own one, and the list in the order players see it */
    function questions() {
      var d = h('div', { 'class': 'as-group' }), g = h('div', { 'class': 'as-chips', role: 'group' }), ol = h('ol', { 'class': 'as-list' }), drawn = null;
      function add(s) {
        if (!s || A.a_questions.indexOf(s) >= 0) return;
        if (A.a_questions.length >= 5) { K.toast(t('Five questions are the most. Remove one first.'), true); return; }
        A.a_questions.push(s);
      }
      QUESTIONS.forEach(function (q) {
        g.appendChild(chip(q, function () { return A.a_questions.indexOf(t(q)) >= 0; }, function () { var i = A.a_questions.indexOf(t(q)); if (i >= 0) A.a_questions.splice(i, 1); else add(t(q)); }));
      });
      var own = h('div', { 'class': 'as-own' }), i = h('input', { type: 'text', maxlength: 160, placeholder: t('Your own question'), 'aria-label': t('Your own question') });
      function take() { add(i.value.trim()); i.value = ''; changed(); i.focus(); }
      i.addEventListener('keydown', function (e) { if (e.key === 'Enter') { e.preventDefault(); take(); } });
      own.appendChild(i); own.appendChild(btn('tonal', 'add', 'Add', take));
      live.push(function () {
        var now = A.a_questions.join('\n'); if (now === drawn) return;
        var had = drawn === null ? null : drawn.split('\n'); drawn = now; ol.textContent = '';
        A.a_questions.forEach(function (q, n) {
          var li = h('li', { 'class': had && had.indexOf(q) < 0 ? 'is-fresh' : '' }), s = h('span', { 'data-i18n-skip': '' }), x = h('button', { type: 'button', 'aria-label': tf('Remove question {0}', n + 1) });
          s.textContent = q; x.appendChild(mi('close'));
          x.addEventListener('click', function () { A.a_questions.splice(n, 1); changed(); }); li.appendChild(s); li.appendChild(x); ol.appendChild(li);
        });
      });
      d.appendChild(txt('b', 'as-label', 'What do you want to ask?')); d.appendChild(txt('small', 'as-hint', 'Pick up to five. Short forms are filled in more often.'));
      d.appendChild(g); d.appendChild(ol); d.appendChild(own); return d;
    }
    /* ready-made rules; each is a block of the rules text, so it can still be changed by hand */
    function rules() {
      var g = h('div', { 'class': 'as-chips', role: 'group' });
      RULES.forEach(function (r) {
        var block = t(r[0]) + ':\n' + r.slice(1).map(function (x) { return '- ' + t(x); }).join('\n');
        g.appendChild(chip(r[0], function () { return A.a_rules.indexOf(block) >= 0; }, function () {
          A.a_rules = (A.a_rules.indexOf(block) >= 0 ? A.a_rules.replace(block, '') : A.a_rules + '\n\n' + block).replace(/\n{3,}/g, '\n\n').trim();
        }));
      });
      return g;
    }

    /* ---------- the questions: title, sentence below, what is on the screen ---------- */
    var Q = {
      kind: ['What kind of server is this?', 'Dash uses this to suggest good answers. You can change every one of them.', function (b) {
        b.appendChild(cards('kind', [['friends', 'diversity_3', 'A server for friends', 'You know everyone who plays here.'], ['open', 'public', 'A public server', 'Strangers can join and need rules and help.'],
          ['test', 'science', 'Just trying things out', 'Nobody else plays here yet.']]));
      }],
      menu: ['How much do you want to see in the panel?', 'Hidden pages are not lost. You can show them again at any time.', function (b) {
        b.appendChild(cards('menu', [['minimal', 'looks_one', 'Only the most important', 'Dashboard, console, players, files and plugins.'], ['normal', 'apps', 'The usual pages', 'Also tickets, graphs, users and messages.', 'Good start'],
          ['full', 'dashboard', 'Everything', 'Every tool Dash has.']]));
      }],
      join: ['Who may join your server?', '', function (b) {
        var o = [['open', 'door_open', 'Everyone', 'No list. You can still ban players.'], ['list', 'checklist', 'Only players I add', 'The server uses its whitelist.']];
        if (S.canApply) o.push(['apply', 'how_to_reg', 'Players apply first', 'They fill in a short form on a website. You press Approve.']);
        b.appendChild(cards('join', o));
      }],
      form: ['What should the application form ask?', 'The Minecraft name is always asked. The rest is up to you.', function (b) {
        b.appendChild(questions());
        b.appendChild(group('Should players give their Discord name?', chips('a_discord', [['off', 'Do not ask'], ['optional', 'If they want'], ['required', 'Required']])));
        b.appendChild(line('Title of the page', 'a_title', 80));
        b.appendChild(area('A few words to the players', 'a_intro', 600, 3, 'Tell us who you are. Staff will review your application.'));
        b.appendChild(rows([toggle('a_lookup', 'verified', 'Check if the Minecraft account exists', 'Dash asks Mojang and shows you a badge.')]));
      }],
      rules: ['Do players have to accept rules?', 'Tap what fits your server. Dash writes the text, you can change every word.', function (b) {
        b.appendChild(rules());
        b.appendChild(area('Your rules', 'a_rules', 1200, 9, 'Leave it empty to skip the rules.', 'A line with a colon at the end is a heading, a line with a dash is a point below it.'));
        b.appendChild(when(function () { return !!A.a_rules.trim(); }, [rows([toggle('a_must', 'task_alt', 'Players must accept the rules', 'Without it the form cannot be sent.')])]));
      }],
      after: ['What happens before and after?', 'Dash can do the talking for you.', function (b) {
        b.appendChild(rows([toggle('a_hint', 'signpost', 'Show the way to the form', 'Whoever is not on the whitelist sees the link when joining.'),
          toggle('a_notify', 'notifications_active', 'Tell the team about new applications', 'In the panel and in the game.'),
          toggle('a_welcome', 'waving_hand', 'Greet approved players in the game', 'Once, when they join for the first time.')]));
        b.appendChild(when(function () { return A.a_welcome; }, [area('Greeting', 'a_greet', 600, 2, '', 'Colour codes with & are allowed.')]));
        b.appendChild(group('How long should Dash keep decided applications?', chips('a_keep', [[30, '30 days'], [90, '90 days'], [365, 'One year'], [0, 'Forever']]), 'Names and answers are personal data.'));
      }],
      web: ['What should players find on your website?', 'Dash makes these pages for you. Nobody needs an account. Choose as many as you like.', function (b) {
        b.appendChild(cards('web', [['community-status', 'monitor_heart', 'Is the server online?', 'A page with players, uptime and problems.'], ['public-support', 'support_agent', 'Get help and report players', 'You get a ticket and can answer.'],
          ['ban-appeals', 'gavel', 'Ask for an unban', 'Banned players explain themselves, you decide.']], true));
      }],
      'community-status': ['What may everyone see about your server?', 'The status page shows only what you choose here.', function (b) {
        b.appendChild(line('Name of your server', 's_name', 60));
        b.appendChild(group('What should be on the page?', flags([['s_players', 'Players online'], ['s_max', 'Free places'], ['s_uptime', 'Availability'], ['s_incidents', 'Problems'], ['s_maintenance', 'Maintenance'], ['s_tps', 'Speed of the server']])));
        b.appendChild(rows([toggle('s_auto', 'auto_awesome', 'Report problems automatically', 'Dash writes a short report when the server was down.'),
          toggle('s_badge', 'verified', 'Badge for other websites', 'A small picture with the status, for example for your forum.')]));
      }],
      'public-support': ['How should the help page work?', 'Players write to you here, also about other players. Every message becomes a ticket.', function (b) {
        b.appendChild(line('Title of the page', 't_title', 80));
        b.appendChild(area('A few words to the players', 't_intro', 600, 3, 'Tell the team what you need. Never write passwords or private data.'));
        var o = [[t('A few hours'), 'A few hours'], ['1-2 days', '1-2 days'], [t('About a week'), 'About a week']];
        if (A.t_answer && !o.some(function (x) { return x[0] === A.t_answer; })) o.push([A.t_answer, A.t_answer]);
        b.appendChild(group('How fast do you usually answer?', chips('t_answer', o), 'Players see this next to the form.'));
        b.appendChild(rows([toggle('t_notify', 'notifications_active', 'Tell the team about new tickets', 'In the panel and in the game.')]));
      }],
      'ban-appeals': ['How should unban requests work?', 'Only banned players can use this form.', function (b) {
        b.appendChild(line('Title of the page', 'b_title', 80));
        b.appendChild(area('A few words to the players', 'b_intro', 600, 3, 'Explain what happened. Be honest and polite.'));
        var o = [[0, 'At once'], [7, 'After 7 days'], [14, 'After 14 days'], [30, 'After 30 days']];
        if (!o.some(function (x) { return x[0] === A.b_wait; })) o.push([A.b_wait, tf('After {0} days', A.b_wait)]);
        b.appendChild(group('When may somebody ask again after a no?', chips('b_wait', o)));
        b.appendChild(rows([toggle('b_hint', 'signpost', 'Show the way to the form', 'Banned players see the link when they try to join.'),
          toggle('b_ticket', 'confirmation_number', 'Open a ticket for the team', 'So you can talk about it before you decide.'), toggle('b_notify', 'notifications_active', 'Tell the team about new requests', 'In the panel and in the game.')]));
      }],
      look: ['What is your website called?', 'The name is at the top of every page your players open.', function (b) {
        b.appendChild(line('Name of your website', 'l_title', 60, '', 'For example the name of your server'));
        b.appendChild(line('A short sentence about it (optional)', 'l_tagline', 200, '', 'Survival with friends since 2020'));
      }],
      address: ['Where should players find these pages?', 'Not sure? Keep the first answer, it always works.', function (b) {
        if (S.canApply) b.appendChild(cards('where', [['panel', 'link', 'At the address of this panel', 'Nothing to open or to set up.', 'Easiest'], ['own', 'door_front', 'On their own port', 'Players never see the address of your panel.']]));
        if (S.canApply) b.appendChild(when(function () { return A.where === 'own'; }, [field('Port', 'port', { type: 'number', min: 1024, max: 65535, inputmode: 'numeric' }, 'You have to open this port at your host or in your firewall.')]));
        b.appendChild(field('Do you have a domain for these pages? (optional)', 'address', { type: 'url', placeholder: S.detected || 'https://play.example.com', spellcheck: 'false' },
          'Leave it empty and Dash uses the address it finds by itself.'));
      }],
      chat: ['Should Dash watch the chat?', 'Bad words are stopped before anyone reads them, also when they are written in a tricky way.', function (b) {
        b.appendChild(cards('chat', [['on', 'verified_user', 'Yes, filter the chat', 'You choose languages and age below.'], ['off', 'chat_bubble', 'No', 'The chat stays as it is.']]));
        b.appendChild(when(function () { return A.chat === 'on'; }, [group('Which languages are spoken?', chips('langs', S.languages.map(function (l) { return [l.id, l.name]; }), true)),
          group('How old are your youngest players?', chips('age', [[6, 'From 6'], [12, 'From 12'], [16, 'From 16'], [18, 'Adults only']]))]));
      }],
      backup: ['How often should Dash make a backup?', 'If something breaks, you can go back to the last backup.', function (b) {
        b.appendChild(cards('backup', [[24, 'today', 'Every day', 'Enough for most servers.', 'Good start'], [12, 'routine', 'Every 12 hours', ''], [6, 'schedule', 'Every 6 hours', 'For servers with many players.'], [1, 'hourglass_top', 'Every hour', 'Needs a lot of disk space.'], [0, 'block', 'Never', 'Lost worlds cannot be brought back.']]));
      }],
      restart: ['Should the server restart by itself?', 'A regular restart keeps it fast. Players are warned before.', function (b) {
        var o = S.plans > 0 ? [['keep', 'event_available', 'Keep my plan', 'You have already planned restarts.', '']] : [['daily', 'bedtime', 'Every day', 'Best at night, when nobody plays.'], ['weekly', 'date_range', 'Once a week', '']];
        b.appendChild(cards('restart', o.concat([['off', 'block', 'Never', 'You restart it yourself.']])));
        b.appendChild(when(function () { return A.restart === 'weekly'; }, [group('Which day?', chips('day', [['mon', 'Monday'], ['tue', 'Tuesday'], ['wed', 'Wednesday'], ['thu', 'Thursday'], ['fri', 'Friday'], ['sat', 'Saturday'], ['sun', 'Sunday']]))]));
        b.appendChild(when(function () { return A.restart === 'daily' || A.restart === 'weekly'; }, [field('At what time?', 'time', { type: 'time', required: 'required' })].concat(
          S.stopOnly ? [note('info', 'Dash can only stop this server. Your host or start script has to start it again.')] : [])));
      }],
      discord: ['Do you want messages in Discord?', 'Dash can tell you there when something happens. You can skip this.', function (b) {
        if (S.webhooks > 0) b.appendChild(note('check_circle', 'Discord is already connected. Leave this empty to keep it, or add another channel.'));
        var ol = h('ol', { 'class': 'as-how' });
        ['Open the settings of a channel in Discord.', 'Choose Integrations, then Webhooks, then New Webhook.', 'Press Copy Webhook URL and paste it here.'].forEach(function (s) { ol.appendChild(txt('li', '', s)); });
        b.appendChild(ol);
        b.appendChild(field('Webhook address', 'hook', { type: 'url', placeholder: 'https://discord.com/api/webhooks/...', spellcheck: 'false', autocomplete: 'off' }));
        b.appendChild(group('What should Dash tell you?', chips('events', [['server_start_stop', 'Server starts and stops'], ['security', 'Security warnings'], ['autopilot', 'Problems Dash finds'], ['console_warnings', 'Console warnings'], ['chat', 'Player chat']], true)));
      }]
    };

    /* ---------- the picture of the real page beside the questions ---------- */
    var shot = null, timer = 0, turn = 0;
    function picture(screen) {
      var d = h('aside', { 'class': 'as-shot' }), f = h('iframe', { sandbox: 'allow-same-origin', title: t('Preview'), tabindex: '-1' }), frame = h('div', { 'class': 'as-phone' });
      d.appendChild(txt('b', 'as-label', 'This is what players see')); frame.appendChild(f); d.appendChild(frame);
      f.addEventListener('load', function () { try { speak(f.contentDocument); look(f, screen); } catch (e) { /* stays in English */ } frame.classList.add('is-ready'); });
      shot = { screen: screen, frame: f }; later(0); return d;
    }
    /* the picture shows the part that was just changed: the rules, the questions, or else the top of the page */
    function look(f, screen) {
      var d = f.contentDocument, now = [A.a_questions.join('|') + A.a_discord, A.a_title + A.a_intro], el = null;
      if (screen === 'rules') el = d.querySelector('[data-pk-pane="1"]');
      if (screen === 'form') { if (shot.was && shot.was[0] !== now[0]) shot.low = true; else if (shot.was && shot.was[1] !== now[1]) shot.low = false; shot.was = now; if (shot.low) el = d.querySelector('[name="q1"],[name="discord"]'); }
      while (el && el.parentElement && !el.hasAttribute('data-pk-pane') && !el.parentElement.hasAttribute('data-pk-pane')) el = el.parentElement;
      for (var by = el ? el.parentElement : null; by; by = by.parentElement) {
        if (by.scrollHeight > by.clientHeight + 20 && /auto|scroll/.test(f.contentWindow.getComputedStyle(by).overflowY)) { by.scrollTop += el.getBoundingClientRect().top - by.getBoundingClientRect().top - 20; break; }
      }
    }
    function later(ms) { if (!shot) return; clearTimeout(timer); timer = setTimeout(load, ms === undefined ? 450 : ms); }
    function load() {
      if (!shot) return;
      var mine = ++turn, my = shot, o = { page: PAGES[my.screen].page, part: PAGES[my.screen].part || '' };
      if (my.screen === 'rules') pageAnswers('form', o);
      pageAnswers(my.screen, o);
      K.post('/setup-guide/preview', o).then(function (r) { if (!r.ok) throw new Error(); return r.text(); }).then(function (html) {
        if (mine !== turn || shot !== my || !html) return;
        if (document.documentElement.getAttribute('data-theme') === 'light') html = html.replace('data-theme="dark"', 'data-theme="light"');
        my.frame.srcdoc = html;
      }).catch(function () { /* the questions work without the picture */ });
    }
    /* scripts do not run in the picture, so its texts are translated from here */
    function speak(d) {
      var w = d.createTreeWalker(d.body, 4), n, all = [];
      while ((n = w.nextNode())) all.push(n);
      all.forEach(function (x) { var s = x.nodeValue.trim(); if (s && !x.parentElement.closest('[data-i18n-skip],script,style')) { var to = t(s); if (to !== s) x.nodeValue = x.nodeValue.replace(s, to); } });
      K.$$('[placeholder]', d).forEach(function (i) { i.placeholder = t(i.placeholder); });
      var css = d.createElement('style'); css.textContent = '*{scrollbar-width:none!important}.pk-js-only{display:none!important}'; d.head.appendChild(css);
    }

    /* ---------- drawing ---------- */
    var rail = h('ol', { 'class': 'as-rail' }), main = h('div', { 'class': 'as-main' }), room = h('div', { 'class': 'as-room' }), acts = h('div', { 'class': 'as-acts' });
    var stage = h('div', { 'class': 'as-stage' }); main.appendChild(room); main.appendChild(acts); stage.appendChild(rail); stage.appendChild(main); box.appendChild(stage);
    var backBtn = btn('text', 'arrow_back', 'Back', function () { move(-1); }), nextBtn = btn('filled', 'arrow_forward', 'Next', function () { move(1); }, true);
    function bar(list) { acts.textContent = ''; list.forEach(function (n) { acts.appendChild(n || h('span', { 'class': 'as-grow' })); }); }

    /* the entries stay the same elements, so the marker and the ticks can glide */
    var entries = {};
    function drawRail(list) {
      var names = topics(list), here = names.indexOf(topic(cur));
      Object.keys(entries).forEach(function (s) { if (names.indexOf(s) < 0) { entries[s].li.remove(); delete entries[s]; } });
      names.forEach(function (s, i) {
        var e = entries[s];
        if (!e) {
          e = entries[s] = { li: h('li', {}), b: h('button', { type: 'button' }), i: mi(ICONS[s]), s: h('small', {}), d: h('span', { 'class': 'as-dots', 'aria-hidden': 'true' }) };
          var x = h('span', { 'class': 'as-rail-txt' }); x.appendChild(txt('b', '', NAMES[s])); x.appendChild(e.s); x.appendChild(e.d); e.b.appendChild(e.i); e.b.appendChild(x);
          e.b.addEventListener('click', function () { var first = steps().filter(function (y) { return topic(y) === s; })[0]; if (first) go(first); }); e.li.appendChild(e.b);
        }
        if (rail.children[i] !== e.li) rail.insertBefore(e.li, rail.children[i] || null);
        var parts = list.filter(function (y) { return topic(y) === s; }), reach = parts.some(function (y) { return seen[y]; });
        e.li.classList.toggle('is-on', i === here); e.li.classList.toggle('is-past', i < here);
        if (i === here) e.b.setAttribute('aria-current', 'step'); else e.b.removeAttribute('aria-current');
        e.b.disabled = busy || i > here && !reach;
        e.i.textContent = i < here ? 'check' : ICONS[s];
        e.s.textContent = (i < here || reach) && s !== 'check' ? short(s) : '';
        e.d.textContent = ''; if (i === here && parts.length > 1) parts.forEach(function (y) { e.d.appendChild(h('i', { 'class': y === cur ? 'is-on' : '' })); });
      });
    }
    function top() { var c = root.closest('.dash-sheet-body'); if (c) c.scrollTop = 0; else if (root.getBoundingClientRect().top < 0) root.scrollIntoView({ block: 'start' }); }
    function move(by) { var list = steps(), to = list[list.indexOf(cur) + by]; if (to) go(to); }
    /* the old question leaves, the new one comes from the side you are heading to */
    function go(to) {
      if (moving || busy) return;
      var list = steps(), fwd = list.indexOf(to) >= list.indexOf(cur);
      moving = true; error = null; stage.classList.toggle('to-left', !fwd); room.classList.add('is-leaving');
      setTimeout(function () { moving = false; cur = to; draw(true); }, calm ? 0 : 220);
    }
    function draw(focus) {
      var list = steps(); if (list.indexOf(cur) < 0) cur = list[0];
      live = []; shot = null; room.classList.remove('is-leaving'); drawRail(list);
      if (cur === 'check') { check(); return; }
      seen[cur] = true; room.textContent = '';
      var q = Q[cur], names = topics(list), parts = list.filter(function (y) { return topic(y) === topic(cur); });
      var body = h('section', { 'class': 'as-q is-new' + (PAGES[cur] && PAGES[cur].page ? ' has-shot' : '') });
      var where = tf('Question {0} of {1}', names.indexOf(topic(cur)) + 1, names.length - 1);
      if (parts.length > 1) where += ' \u00b7 ' + tf('Part {0} of {1}', parts.indexOf(cur) + 1, parts.length);
      body.appendChild(txt('small', 'as-step', where));
      var head = txt('h1', '', q[0]); head.tabIndex = -1; body.appendChild(head); if (q[1]) body.appendChild(txt('p', 'as-lead', q[1]));
      if (error) { var e = h('div', { 'class': 'as-error', role: 'alert' }); e.appendChild(mi('error')); e.appendChild(txt('span', '', error)); body.appendChild(e); }
      var ask = h('div', { 'class': 'as-ask' }); q[2](ask); body.appendChild(ask);
      if (list.indexOf(cur) === 0) settled(body);
      if (PAGES[cur] && PAGES[cur].page) body.appendChild(picture(cur));
      room.appendChild(body);
      live.push(function () { nextBtn.disabled = cur === 'kind' && !A.kind; });
      live.forEach(function (f) { f(); });
      K.$('.lbl', nextBtn).textContent = t(list.indexOf(cur) === list.length - 2 ? 'Check my answers' : 'Next');
      bar(list.indexOf(cur) > 0 ? [backBtn, null, nextBtn] : [null, nextBtn]);
      if (focus) { head.focus({ preventScroll: true }); top(); }
    }

    /* what is left out, as buttons that bring a part back */
    function settled(to) {
      if (!all) return;
      var list = topics(S.answered.filter(function (s) { return known(s) && ids.indexOf(topic(s)) >= 0; })).filter(function (s) { return s !== 'address' || publicPages(); });
      if (!list.length) return;
      list.sort(function (a, b) { return ids.indexOf(a) - ids.indexOf(b); });
      var d = h('div', { 'class': 'as-group as-settled' }), g = h('div', { 'class': 'as-chips', role: 'group' });
      d.appendChild(txt('b', 'as-label', 'Already set up')); d.appendChild(txt('small', 'as-hint', 'Dash leaves these out. Tap one to change it.'));
      list.forEach(function (s) {
        var b = h('button', { type: 'button', 'class': 'as-chip is-on' }); b.appendChild(mi('check')); b.appendChild(txt('span', '', NAMES[s]));
        b.addEventListener('click', function () { again[s] = true; go(steps().filter(function (y) { return topic(y) === s; })[0]); }); g.appendChild(b);
      });
      d.appendChild(g); to.appendChild(d);
    }

    function wait(s) { shot = null; room.classList.remove('is-leaving'); room.textContent = ''; bar([]); var d = h('div', { 'class': 'as-wait', role: 'status' }); d.appendChild(h('span', { 'class': 'as-spin' })); d.appendChild(txt('b', '', s)); room.appendChild(d); }
    function broken() {
      busy = false; room.textContent = ''; var d = h('section', { 'class': 'as-q' }); d.appendChild(txt('h1', '', 'That did not work')); d.appendChild(txt('p', 'as-lead', 'The server did not answer. Your answers are still here.')); room.appendChild(d);
      bar([null, btn('filled', 'refresh', 'Try again', function () { draw(); })]);
    }
    /* the server found a problem with an answer: back to that question */
    function wrong(j) { busy = false; error = j.problem; if (steps().indexOf(j.section) >= 0) { cur = j.section; draw(true); } else broken(); }
    function planLine(o, done) {
      var li = h('li', { 'class': done ? (o.ok ? 'is-ok' : 'is-bad') : '' });
      li.appendChild(mi(done ? (o.ok ? 'check' : 'close') : o.icon));
      var x = h('span', {}); x.appendChild(txt('b', '', tf.apply(null, [o.title].concat(o.args))));
      if (o.parts && o.parts.length) x.appendChild(h('small', {}, o.parts.map(t).join(', ')));
      if (o.problem) x.appendChild(txt('small', '', o.problem)); else if (o.warn) x.appendChild(txt('small', '', o.warn));
      li.appendChild(x); return li;
    }

    function check() {
      seen.check = true; wait('Checking your answers');
      send('plan', 900).then(function (j) {
        if (cur !== 'check') return;
        if (!j.ok) { wrong(j); return; }
        room.textContent = '';
        var b = h('section', { 'class': 'as-q is-new' });
        b.appendChild(txt('h1', '', j.items.length ? 'Dash will do this for you' : 'Everything is already set up like this'));
        b.appendChild(txt('p', 'as-lead', j.items.length ? 'Nothing has changed yet. Press the button and Dash sets it all up.' : 'There is nothing to change. You can go back and choose something else.'));
        var ul = h('ul', { 'class': 'as-plan' }); j.items.forEach(function (o) { ul.appendChild(planLine(o)); }); if (j.items.length) b.appendChild(ul); else settled(b);
        room.appendChild(b); top();
        bar([backBtn, null, j.items.length ? btn('filled', 'auto_awesome', 'Set it all up', apply) : btn('filled', 'check', 'Done', function () { K.post('/setup-guide/apply', form()).catch(function () { /* asked again next time */ }); leave(); })]);
      }).catch(broken);
    }
    var sheet = window.dashSheet && root.closest('.dash-sheet') ? window.dashSheet : null;
    function leave() { if (sheet) sheet.close(); else if (window.m3 && window.m3.go) window.m3.go(back || '/'); else location.href = K.U(back || '/'); }

    function apply() {
      if (busy) return; busy = true; drawRail(steps()); wait('Dash is setting everything up');
      send('apply', 1500).then(function (j) {
        if (!j.items || !j.ok) { wrong(j); return; }
        busy = false; if (sheet) sheet.changed(); result(j);
      }).catch(broken);
    }
    function result(j) {
      var bad = j.items.filter(function (o) { return !o.ok; }).length;
      stage.classList.add('is-done'); rail.textContent = ''; room.textContent = '';
      var b = h('section', { 'class': 'as-q is-new' });
      var badge = h('span', { 'class': 'as-badge' + (bad ? ' is-bad' : '') }); badge.appendChild(mi(bad ? 'priority_high' : 'check')); b.appendChild(badge);
      b.appendChild(txt('h1', '', bad ? 'Almost everything is set up' : 'All set up'));
      b.appendChild(txt('p', 'as-lead', bad ? 'The red lines did not work. Everything else is ready.' : 'Your server is ready. You can start the assistant again at any time.'));
      if (j.links.length) {
        b.appendChild(txt('h2', '', 'Give these links to your players'));
        var d = h('div', { 'class': 'as-links' });
        j.links.forEach(function (l) {
          var full = /^https?:/.test(l.url) ? l.url : j.port ? location.protocol + '//' + location.hostname + ':' + j.port + l.url : location.origin + K.U(l.url), r = h('div', {});
          var x = h('span', {}); x.appendChild(txt('b', '', l.label)); var c = h('code', {}); c.textContent = full; x.appendChild(c); r.appendChild(x);
          var o = h('a', { 'class': 'cm-btn', 'data-k': 'tonal', href: full, target: '_blank', rel: 'noopener noreferrer' }); o.appendChild(mi('open_in_new')); o.appendChild(txt('span', 'lbl', 'Open')); r.appendChild(o);
          var cp = h('button', { type: 'button', 'class': 'cm-btn', 'data-k': 'text', 'data-m3-copy': full }); cp.appendChild(mi('content_copy')); cp.appendChild(txt('span', 'lbl', 'Copy')); r.appendChild(cp);
          d.appendChild(r);
        });
        b.appendChild(d);
      }
      if (all && j.todo.length) {
        b.appendChild(txt('h2', '', 'Only you can do this'));
        var td = h('div', { 'class': 'as-todo' });
        j.todo.forEach(function (o) { var a = h('a', { href: K.U(o.href) }); a.appendChild(mi(o.icon)); var x = h('span', {}); x.appendChild(txt('b', '', o.title)); x.appendChild(txt('small', '', o.text)); a.appendChild(x); a.appendChild(mi('arrow_forward')); td.appendChild(a); });
        b.appendChild(td);
      }
      var done = h('details', { 'class': 'as-done' }), head = h('summary', {}); if (bad) done.open = true;
      head.appendChild(txt('b', '', 'What Dash changed')); var count = h('span', { 'class': 'as-count' }); count.textContent = j.items.length; head.appendChild(count); head.appendChild(mi('expand_more')); done.appendChild(head);
      var ul = h('ul', { 'class': 'as-plan' }); j.items.forEach(function (o, i) { var l = planLine(o, true); l.style.setProperty('--i', i); ul.appendChild(l); }); done.appendChild(ul);
      if (bad) b.insertBefore(done, b.children[3] || null); else b.appendChild(done);
      room.appendChild(b);
      bar((j.undo ? [btn('text', 'undo', 'Undo everything', undo)] : []).concat([null, btn('filled', 'check', sheet ? 'Done' : 'Go to the dashboard', leave)]));
      top();
    }
    function undo() {
      wait('Undoing the changes');
      send('undo', 900).then(function (j) { K.toast(j.ok ? 'Everything is back to how it was.' : j.problem, !j.ok); if (sheet) sheet.changed(); leave(); }).catch(broken);
    }

    if (!ids.length) {
      stage.classList.add('is-done');
      var n = h('section', { 'class': 'as-q' }); n.appendChild(txt('h1', '', 'You cannot set this up yourself')); n.appendChild(txt('p', 'as-lead', 'Your account lacks the rights for it. Ask the main admin.')); room.appendChild(n);
      bar([btn('filled', 'arrow_back', 'Back', leave)]); return;
    }
    draw();
  };
})(window.__cmKit);
