/* Trails: the same module as in the block builder, shown as cards that are joined by lines from the start to the end. A click on a card opens
 * plain fields for it. modules-blocks.js owns the module, the history and the saving and calls this file through root.__trails.
 * Every visible text goes through t(); ModulesPage collects them from this file for the translations. */
(function () {
  'use strict';
  var root = document.querySelector('.mod');
  if (!root || !root.querySelector('[data-studio]')) return;
  root.__trails = function (B) {
    var T = B.T, t = T.t, h = T.h, ico = T.ico, all = T.all, clear = T.clear, dialog = T.dialog, button = T.button, iconButton = T.iconButton, S = B.S, plane = B.plane, canvas = B.canvas;

    // ================================================================== names and pictures of the cards
    var STEP = {
      tell: ['chat_bubble', t('Send a message')], broadcast: ['campaign', t('Send a message to everyone')], title: ['title', t('Show big text on the screen')], actionbar: ['short_text', t('Show text above the hotbar')], sound: ['volume_up', t('Play a sound')], bossbar: ['horizontal_rule', t('Show a bar at the top')],
      sidebar: ['view_sidebar', t('Show a board at the side')], tablist: ['table_rows', t('Text in the player list')], tabname: ['badge', t('Name in the player list')], nametag: ['sell', t('Text around the name of a player')], nick: ['theater_comedy', t('Give another name')], skin: ['face', t('Give another skin')], message: ['edit_note', t('Change the message')], format: ['palette', t('Change how the chat looks')], fail: ['error', t('Send a message and stop')], discord: ['forum', t('Write to Discord')], log: ['receipt_long', t('Write to the log')],
      teleport: ['near_me', t('Teleport')], spread: ['shuffle', t('Teleport to a random place')], heal: ['favorite', t('Heal')], feed: ['restaurant', t('Feed')], health: ['monitor_heart', t('Set the health')], food: ['lunch_dining', t('Set the hunger')], hurt: ['heart_broken', t('Hurt')], burn: ['local_fire_department', t('Set on fire')], push: ['rocket_launch', t('Throw into the air')],
      effect: ['science', t('Give a potion effect')], xp: ['trending_up', t('Give experience')], levels: ['stairs', t('Set the level')], fly: ['flight', t('Flying on or off')], god: ['shield', t('Protection from damage on or off')], vanish: ['visibility_off', t('Invisible on or off')], freeze: ['ac_unit', t('Hold in place on or off')], speed: ['speed', t('Change the walking speed')],
      mode: ['videogame_asset', t('Change the game mode')], respawnpoint: ['bed', t('Set the respawn point')], perform: ['keyboard_command_key', t('The player runs a command')], rank: ['military_tech', t('Give a rank')], unrank: ['person_remove', t('Take a rank away')], dash: ['dashboard', t('Do something in Dash')], kick: ['logout', t('Kick from the server')],
      give: ['redeem', t('Give items')], take: ['remove_shopping_cart', t('Costs items')], equip: ['checkroom', t('Put something on the player')], clearitems: ['delete_sweep', t('Empty the inventory')], earn: ['payments', t('Give money')], charge: ['shopping_cart', t('Costs money')], menu: ['grid_view', t('Open a menu with buttons')], open: ['table_restaurant', t('Open a workbench or chest')],
      block: ['deployed_code', t('Set a block')], fill: ['select_all', t('Fill an area with blocks')], summon: ['pets', t('Create creatures')], drop: ['file_download', t('Drop items on the ground')], particle: ['auto_awesome', t('Show particles')], explode: ['explosion', t('Explosion')], lightning: ['bolt', t('Lightning')], weather: ['partly_cloudy_day', t('Change the weather')],
      clock: ['schedule', t('Change the time in the game')], skipnight: ['wb_sunny', t('Skip the night')], command: ['terminal', t('Run a console command')], run: ['terminal', t('Run console commands')],
      'if': ['help', t('Check something')], repeat: ['repeat', t('Repeat several times')], each: ['groups', t('For each one in a list')], 'while': ['all_inclusive', t('As long as something is true')], wait: ['hourglass_empty', t('Wait')], later: ['alarm', t('Do something later')], 'break': ['output', t('Leave the loop')], next: ['skip_next', t('Go on with the next round')],
      stop: ['stop_circle', t('Stop here')], cancel: ['block', t('Do not let it happen')], send: ['cell_tower', t('Send a signal')], let: ['sticky_note_2', t('Remember something for a moment')], set: ['save', t('Save a value')], add: ['exposure', t('Count up or down')], remove: ['backspace', t('Forget a value')], call: ['extension', t('My steps')], answer: ['reply', t('Give an answer back')]
    };
    var START = {
      join: t('A player joins'), quit: t('A player leaves'), chat: t('A player writes in the chat'), typed: t('A player types any command'), death: t('A player dies'), respawn: t('A player respawns'), kill: t('A player defeats something'), attack: t('A player hits something'), hurt: t('A player gets hurt'), 'break': t('A player breaks a block'), place: t('A player places a block'),
      click: t('A player right-clicks'), talk: t('A player clicks on a creature'), eat: t('A player eats or drinks'), craft: t('A player crafts something'), pickup: t('A player picks something up'), drop: t('A player throws something away'), fish: t('A player catches something'), advancement: t('A player gets an advancement'), level: t('A player reaches a new level'),
      world: t('A player changes the world'), teleport: t('A player is teleported'), bed: t('A player goes to bed'), sneak: t('A player starts or stops sneaking'), sprint: t('A player starts or stops sprinting'), swim: t('A player starts or stops swimming'), glide: t('A player starts or stops gliding'), enter: t('A player enters an area'), leave: t('A player leaves an area'),
      day: t('The day begins in the game'), night: t('The night begins in the game'), start: t('The module is switched on'), stop: t('The module is switched off'), signal: t('A signal arrives')
    };
    var GROUPS = [['say', t('Messages')], ['pl', t('Players')], ['ec', t('Items and money')], ['wo', t('World')], ['ct', t('Decide and repeat')], ['dt', t('Memory')], ['my', t('My steps')]];
    /* What a field is called; "step.key" first, then the key alone. */
    var LABEL = {
      title: t('Big text'), bossbar: t('Text'), sidebar: t('Title'), lines: t('Lines'), sound: t('Sound'), format: t('How a line looks'), 'discord.to': t('Channel'), teleport: t('Where to'), spread: t('At most this many blocks away'), health: t('Half hearts'), hurt: t('Half hearts'), food: t('Hunger from 0 to 20'), burn: t('Seconds'), push: t('Up'), effect: t('Effect'),
      xp: t('Experience points'), levels: t('Level'), speed: t('Speed from 1 to 10 (1 is normal)'), mode: t('Game mode'), respawnpoint: t('Where'), perform: t('Command'), dash: t('What to do: maintenance, restart, backup, announce, switch, kick or ticket'), kick: t('Reason'), give: t('Items'), take: t('Items'), equip: t('Item'), drop: t('Items'), earn: t('Amount'), charge: t('Price'), menu: t('Title'), open: t('What'), block: t('Block'), fill: t('Block'), at: t('Where'),
      'fill.from': t('From this corner'), 'fill.to': t('To this corner'), summon: t('Kind of creature'), particle: t('Particles'), explode: t('Strength (4 is like TNT)'), lightning: t('Where'), weather: t('Weather'), clock: t('Time'), command: t('Command'), run: t('Console commands'), 'if': t('What must be true?'), 'while': t('What must be true?'), repeat: t('How often'), each: t('Name of the one it is about'), 'in': t('Which list'),
      wait: t('Seconds'), later: t('In how many seconds'), send: t('Name of the signal'), let: t('Name'), be: t('Value'), set: t('What to save'), 'set.to': t('New value'), add: t('What to count'), 'add.by': t('How much (minus takes some away)'), remove: t('What to forget'), answer: t('Value'), fly: t('Flying'), god: t('Protection'), vanish: t('Invisible'), freeze: t('Hold in place'), message: t('Message'), tell: t('Message'), broadcast: t('Message'), fail: t('Message'), discord: t('Message'),
      tablist: t('Text above the list'), tabname: t('Name'), nametag: t('Text before the name'), nick: t('The other name'), skin: t('Skin of this Minecraft account'), rank: t('Rank'), unrank: t('Rank'), actionbar: t('Text'), log: t('Text')
    };
    /* Ready checks, so nobody has to know how a formula looks. */
    var CHECKS = [
      ['shield_person', t('The player belongs to the team'), 'player.op'], ['trending_up', t('The player has at least this level'), 'player.level >= 10'], ['savings', t('The player has at least this much money'), 'player.money >= 100'], ['stars', t('The player has at least this many points'), 'data.player.points >= 10'], ['front_hand', t('The player holds this item'), "player.item == 'stick'"],
      ['backpack', t('The player carries this item'), "carries(player, 'diamond') >= 1"], ['inventory_2', t('The player has room in the inventory'), 'player.freeslots > 0'], ['public', t('The player is in this world'), "player.world == '" + B.WORDS.world[0] + "'"], ['layers', t('The player stands on this block'), "player.below == 'gold_block'"], ['pin_drop', t('The player is near a place'), "inside(player.place, around(place('" + B.WORDS.world[0] + "', 0, 80, 0), 10))"],
      ['heart_broken', t('The player has little health left'), 'player.health <= 6'], ['videogame_asset', t('The player has this game mode'), "player.mode == 'survival'"], ['keyboard_arrow_down', t('The player is sneaking'), 'player.sneaking'], ['flight', t('The player is flying'), 'player.flying'], ['water_drop', t('The player is in water'), 'player.wet'],
      ['hourglass_top', t('The player has played at least this long'), 'player.playtime >= 36000'], ['swords', t('The player has defeated at least this many players'), 'player.kills >= 10'], ['casino', t('By chance'), 'random(1, 100) <= 50'], ['groups', t('Enough players are online'), 'server.online >= 5'], ['dark_mode', t('It is night in the game'), 'server.night'], ['rainy', t('The weather is like this'), "server.weather == 'rain'"]
    ];

    // ================================================================== formulas in plain words
    function fill(label, words) { return label.replace(/\{(\d)\}/g, function (m, i) { return words[i] == null ? '' : words[i]; }); }
    function bare(s) { return String(s).replace(/[&§](#[0-9a-fA-F]{6}|[0-9a-fk-orA-FK-OR])/g, ''); }
    function say(n) {
      if (!n) return '';
      switch (n.k) {
        case 'num': return n.v;
        case 'str': return n.v === '' ? '…' : /^[a-z]+(_[a-z0-9]+)+$/.test(n.v) ? T.pretty(n.v) : bare(n.v);
        case 'const': return n.v === 'true' ? t('yes') : n.v === 'false' ? t('no') : t('nothing');
        case 'name': return { player: t('the player'), server: t('the server'), settings: t('all settings'), event: t('everything about it') }[n.n] || n.n;
        case 'mem':
          if (B.where(n)) return n.p;
          if (n.o.k === 'name') {
            if (n.o.n === 'player') return /^(name|place|world|x|y|z)$/.test(n.p) ? fill(t('{0} of {1}'), [B.P[n.p], t('the player')]) : B.P[n.p] || n.p;
            if (n.o.n === 'server') return B.SV[n.p] || n.p;
            if (n.o.n === 'event') return B.EV[n.p] || n.p;
            if (n.o.n === 'settings') { var s = (B.doc().settings || []).filter(function (x) { return x.id === n.p; })[0]; return s && s.label || n.p; }
            if (n.o.n === 'data' && n.p === 'all') return t('saved for all players');
            if (n.o.n === 'texts') return n.p;
          }
          return fill(t('{0} of {1}'), [B.person(n.o) && B.P[n.p] || n.p, say(n.o)]);
        case 'idx': return fill(t('{0} entry {1}'), [say(n.o), say(n.i)]);
        case 'fn':
          if (n.n === 'map') return t('record');
          var f = B.F[n.n], w = n.a.map(say); if (!f) return n.n + '(' + w.join(', ') + ')';
          var rest = w.filter(function (x, i) { return f[0].indexOf('{' + i + '}') < 0; });
          return fill(f[0], w) + (rest.length ? ' (' + rest.join(', ') + ')' : '');
        case 'bin': if (n.op === '+' && textual(n)) return [n.a, n.b].map(function (x) { return x.k === 'str' && !x.v.trim() ? '' : say(x); }).filter(Boolean).join(' ') || '…'; return say(n.a) + ' ' + ({ '==': '=', '!=': '≠', '<=': '≤', '>=': '≥', '&&': t('and'), '||': t('or'), '*': '×', '/': '÷', '%': t('rest of'), '-': '−' }[n.op] || n.op) + ' ' + say(n.b);
        case 'not': return t('not') + ' ' + say(n.a);
        case 'neg': return '−' + say(n.a);
        case 'if': return fill(t('if {0} then {1} otherwise {2}'), [say(n.c), say(n.a), say(n.b)]);
        case 'list': return n.a.map(say).join(', ') || '…';
        default: return n.s;
      }
    }
    function words(formula) { return say(B.read(formula)); }
    /** A condition. A bare value means that there is one. */
    function asked(n) {
      if (n.k === 'bin' && (n.op === '&&' || n.op === '||')) return asked(n.a) + ' ' + (n.op === '&&' ? t('and') : t('or')) + ' ' + asked(n.b);
      var no = n.k === 'not', x = no ? n.a : n;
      if (B.isYes(x) || x.k === 'mem' && x.o.k === 'name' && x.o.n === 'settings') return no ? t('not') + ': ' + say(x) : say(x);
      return fill(no ? t('{0} is missing') : t('{0} is there'), [say(x)]);
    }
    function onlyWords(formula) { return asked(B.read(formula)); }
    /** A text with values in braces, the values in plain words. */
    function mixed(v) { return String(v).replace(/\{([^{}]*)\}/g, function (m, f) { return words(f); }); }
    function wordsFor(formula) { var x = PEOPLE().filter(function (p) { return p[0] === formula; })[0]; return x ? x[1] : words(formula); }
    /** "a {x} b" as a formula and back, so lines of a board can be written like any other text. */
    function toText(n) {
      if (n.k === 'str') return n.v.replace(/\{/g, '{{');
      if (n.k === 'bin' && n.op === '+' && textual(n)) { var a = toText(n.a), b = toText(n.b); return a == null || b == null ? null : a + b; }
      var f = B.write(n); return /[{}]/.test(f) ? null : '{' + f + '}';
    }
    function textual(n) { return n.k === 'str' || n.k === 'bin' && n.op === '+' && (textual(n.a) || textual(n.b)); }
    function fromText(s) {
      var out = null, bits = [], re = /\{\{|\{([^{}]*)\}/g, at = 0, m, plain = '';
      while ((m = re.exec(s))) { plain += s.slice(at, m.index); at = re.lastIndex; if (m[1] == null) { plain += '{'; continue; } if (plain) bits.push({ k: 'str', v: plain }); plain = ''; bits.push(B.read(m[1])); }
      plain += s.slice(at); if (plain || !bits.length) bits.push({ k: 'str', v: plain });
      if (bits[0].k !== 'str' && bits.length > 1) bits.unshift({ k: 'str', v: '' });
      bits.forEach(function (b) { out = out ? { k: 'bin', op: '+', a: out, b: b } : b; });
      return out;
    }

    // ================================================================== cards
    var tall = false, nodes = [], current = null, W = 264;
    function detail(s, kind) {
      var out = [], def = S[kind];
      function put(x) { if (x) out.push(typeof x === 'string' ? h('span', { text: x }) : x); }
      if (kind === 'call') { put(Object.keys(s['with'] || {}).map(function (k) { return k + ': ' + words(s['with'][k]); }).join(' · ')); return out; }
      if (kind === 'set' || kind === 'let') { put(words(s[kind]) + ' = ' + words(kind === 'set' ? s.to : s.be)); return out; }
      if (kind === 'add') { var by = words(s.by == null ? '1' : s.by); put(words(s.add) + ' ' + (/^[-−]/.test(by) ? by : '+' + by)); return out; }
      if (kind === 'each') { put(words(s['in'])); return out; }
      if (/^(wait|later|burn)$/.test(kind)) put(String(s[kind]) === '1' ? t('1 second') : t('{0} seconds', words(s[kind]))); else if (kind === 'repeat') put(t('{0} times', words(s.repeat)));
      if (/^(wait|later|burn|repeat)$/.test(kind)) { if (s['for'] != null) put(t('for whom') + ': ' + wordsFor(s['for'])); return out; }
      if (/^(stop|cancel|skipnight|break|next|heal|feed|clearitems)$/.test(kind) && (s[kind] === true || s[kind] === 'true')) { if (s['for'] != null) put(wordsFor(s['for'])); return out; }
      def.fields.forEach(function (f) {
        var v = s[f.key]; if (f.type === 'd' || v == null) return;
        if (f.type === 't') { if (v === false) return; if (f.hint === 'cmd') put('/' + mixed(v)); else put(h('span.tr-mc', null, T.mc(String(v).split('\n')[0]))); }
        else if (f.type === 'w') put(f.hint === 'sound' ? B.soundName(String(v)) : /[{}]/.test(v) ? mixed(v) : f.hint === 'world' ? String(v) : T.pretty(String(v)));
        else if (f.type === 'i') { var n = B.read(v), l = n.k === 'str' ? [n.v] : n.k === 'list' && n.a.every(function (a) { return a.k === 'str'; }) ? n.a.map(function (a) { return a.v; }) : null; if (!l) put(say(n)); else l.slice(0, 3).forEach(function (x) { var i = T.readItem(x); put(h('span.tr-it', null, T.picture(i.id, 20), h('span', { text: (i.n > 1 ? i.n + ' × ' : '') + (i.name ? bare(i.name) : T.pretty(i.id)) }))); }); if (l && l.length > 3) put('+' + (l.length - 3)); }
        else put(f.type === 'b' ? onlyWords(v) : /^(health|hurt|food|xp|levels|speed|earn|charge|spread|explode)$/.test(f.key) ? label(kind, f.key) + ': ' + words(v) : words(v));
      });
      if (kind === 'menu') put(t('{0} buttons', String((s.items || []).length)));
      if (s['for'] != null) put(t('for whom') + ': ' + wordsFor(s['for']));
      return out;
    }
    function titleOf(s, kind) { return kind === 'call' ? s.call : kind === 'bossbar' && s.bossbar === false ? t('Take the bar at the top away') : kind === 'sidebar' && s.sidebar === false ? t('Take the board at the side away') : STEP[kind][1]; }
    function face(cls, icon, title, lines, only) {
      return h('div.tr-c' + cls, { tabindex: '0', role: 'button' }, h('span.tr-i', { 'aria-hidden': 'true' }, ico(icon)), h('div.tr-t', null, only && !/start/.test(cls) ? h('small.tr-only', { text: t('only if') + ' ' + only }) : null, h('b', { text: title }), only && /start/.test(cls) ? h('small.tr-only', { text: t('only if') + ' ' + only }) : null, lines.length ? h('div.tr-d', null, lines) : null));
    }
    /* A branch is reached through a function, because a missing "otherwise" is only made when something goes into it. */
    function branch(o, key) { return function (make) { if (!Array.isArray(o[key]) && make) o[key] = []; return Array.isArray(o[key]) ? o[key] : []; }; }
    function ends(s, kind) { return s.when == null && /^(stop|fail|answer|break|next)$/.test(kind); }
    function card(get, i, ctx) {
      var list = get(false), s = list[i], kind = B.kindOf(s), def = S[kind], outs = [], after = { get: get, i: i + 1 }, more = i + 1 < list.length, el;
      if (!def) { el = face('.c-mo', 'code', t('Code'), [h('span', { text: JSON.stringify(s).slice(0, 80) })]); outs.push(after); }
      else {
        el = face('.c-' + def.cat + (kind === 'if' || kind === 'while' ? '.ask' : '') + (B.missing.indexOf(kind) >= 0 ? '.miss' : ''), STEP[kind][0], titleOf(s, kind), detail(s, kind), s.when != null ? onlyWords(s.when) : '');
        if (kind === 'if') { outs.push({ label: t('Yes'), tone: 'ok', get: branch(s, 'then'), i: 0 }, { label: t('No'), tone: 'no', get: branch(s, 'else'), i: 0 }); if (more) outs.push(named(after)); }
        else if (/^(repeat|each|while)$/.test(kind)) outs.push({ label: t('Each time'), tone: 'go', get: branch(s, 'do'), i: 0 }, named(after));
        else if (kind === 'later') outs.push({ label: t('Later'), tone: 'go', get: branch(s, 'do'), i: 0 }, named(after, t('Right away')));
        else if (kind === 'skin' && s.skin !== false) outs.push({ label: t('It worked'), tone: 'ok', get: get, i: i + 1 }, { label: t('Not found'), tone: 'no', get: branch(s, 'else'), i: 0 });
        else if (kind === 'take' || kind === 'charge') outs.push({ label: t('It worked'), tone: 'ok', get: get, i: i + 1 }, { label: t('Not enough'), tone: 'no', get: branch(s, 'else'), i: 0 });
        else if (kind === 'menu') { (s.items || []).forEach(function (it, n) { outs.push({ label: bare(mixed(it.name || '')) || itemName(it) || t('Button {0}', String(n + 1)), tone: 'go', get: branch(it, 'do'), i: 0, button: it, buttons: s.items }); }); if (more) outs.push(named(after)); }
        else if (!ends(s, kind) || more) outs.push(after);
      }
      if (typeof s['//'] === 'string') el.append(h('span.tr-note', { title: s['//'] }, ico('sticky_note_2')));
      el.__step = { list: list, i: i, obj: s }; el.__obj = s;
      return node(el, outs, ctx, s, { kind: kind, get: get, i: i });
    }
    function itemName(it) { var n = B.read(it.item); return n.k === 'str' ? T.pretty(T.readItem(n.v).id) : ''; }
    function named(o, label) { return { label: label || t('After that'), tone: '', get: o.get, i: o.i }; }
    function node(el, outs, ctx, obj, more) {
      var n = Object.assign({ el: el, obj: obj, ctx: ctx }, more); nodes.push(n); plane.append(el);
      if (outs.length > 1 && !tall) el.style.minHeight = 40 + outs.length * 24 + 'px';
      n.outs = outs.map(function (o) {
        o.ctx = ctx; var list = o.get(false), out = { label: o.label, tone: o.tone, at: o };
        out.child = o.i < list.length ? card(o.get, o.i, ctx) : end(o);
        if (o.label) { out.tag = h('button.tr-l' + (o.tone ? '.' + o.tone : ''), { type: 'button', title: o.button ? t('Change this button') : t('Add something here'), onclick: function () { if (o.button) select(o.button); else insert(o); } }, h('span', { text: o.label }), ico(o.button ? 'edit' : 'add')); out.tag.__at = o; if (o.button) { out.tag.__obj = o.button; nodes.push({ el: out.tag, obj: o.button, ctx: ctx, kind: 'button', items: o.buttons, outs: [] }); if (B.selected() === o.button) out.tag.classList.add('sel'); } plane.append(out.tag); }
        else if (!out.child.end) { out.plus = h('button.tr-ins', { type: 'button', 'aria-label': t('Add something here'), title: t('Add something here'), onclick: function () { insert(o); } }, ico('add')); out.plus.__at = o; plane.append(out.plus); }
        return out;
      });
      if (B.selected() === obj) el.classList.add('sel');
      return n;
    }
    function end(o) {
      var el = h('button.tr-add', { type: 'button', 'aria-label': t('Add something here'), title: t('Add something here'), onclick: function () { insert(o); } }, ico('add')); el.__at = o; plane.append(el);
      return { el: el, end: true, outs: [] };
    }
    function startFace(kind, o) {
      var e, lines = [];
      function put(x) { if (x) lines.push(h('span', { text: x })); }
      if (kind === 'commands') { if (o.who && o.who !== 'everyone') put(o.who === 'team' ? t('Team (operators)') : t('Nobody')); (o.args || []).forEach(function (a) { put(a.name); }); return ['terminal', '/' + (o.name || ''), [h('span', { text: t('A player types this command') })].concat(lines)]; }
      if (kind === 'events') { e = B.EVENTS[o.on] || ['bolt']; if (o.area != null) put(words(o.area)); if (o.on === 'signal') put(o.name); return [e[0], START[o.on] || o.on, lines]; }
      if (kind === 'timers') { put(o['for'] === 'players' ? t('for every player') : ''); return o.at != null ? ['event', t('Every day at {0}', [].concat(o.at).join(', ')), lines] : ['schedule', +o.seconds === 1 ? t('Every second') : o.seconds % 60 ? t('Every {0} seconds', String(o.seconds)) : +o.seconds === 60 ? t('Every minute') : t('Every {0} minutes', String(o.seconds / 60)), lines]; }
      if (kind === 'blocks') return ['extension', o.name, [h('span', { text: t('My steps') })]];
      if (kind === 'lists') return ['list', o.title || t('List of the module'), [h('span', { text: t('List on the page of the module') })]];
      return ['link_off', t('Not connected'), [h('span', { text: t('These steps do nothing until you use them.') })]];
    }
    function trail(kind, i, o) {
      scopeFor({ kind: kind, item: o });
      var f = startFace(kind, o), el = face('.start.c-' + (kind === 'blocks' ? 'my' : kind === 'lists' || kind === 'loose' ? 'mo' : 'ev'), f[0], f[1], f[2], o.when != null ? onlyWords(o.when) : ''), outs = [];
      if (kind === 'lists') (o.buttons || []).forEach(function (b) { outs.push({ label: b.label, tone: 'go', get: branch(b, 'do'), i: 0 }); });
      else outs.push({ get: branch(o, 'do'), i: 0 });
      el.__obj = o; el.__start = { kind: kind, i: i };
      return node(el, outs, { kind: kind, i: i, item: o }, o, { kind: 'start', start: kind, i: i });
    }

    // ================================================================== where everything goes
    var NS = 'http://www.w3.org/2000/svg', lines = null;
    function line(d, tone) { var p = document.createElementNS(NS, 'path'); p.setAttribute('d', d); p.setAttribute('class', 'tr-w ' + (tone || '')); lines.append(p); }
    function dot(x, y, tone) { var c = document.createElementNS(NS, 'circle'); c.setAttribute('cx', x); c.setAttribute('cy', y); c.setAttribute('r', 5); c.setAttribute('class', 'tr-o ' + (tone || '')); lines.append(c); }
    function at(el, x, y) { el.style.left = Math.round(x) + 'px'; el.style.top = Math.round(y) + 'px'; }
    var PORT = 34, wide = 1200;
    /* A long trail goes on in the next row like a text; rx is where its rows begin, low the bottom of the row so far. */
    function across(n, x, y, rx, low) {
      if (rx == null) { rx = x; low = 0; }
      n.x = x; n.y = y; n.h = n.el.offsetHeight; n.w = n.el.offsetWidth; at(n.el, x, y);
      low = Math.max(low, y + n.h);
      if (!n.outs.length) return low;
      if (n.outs.length === 1 && !n.outs[0].tag && !n.outs[0].child.end && x > rx && x + n.w + 68 + W > Math.max(wide, rx + 2 * W + 68)) return turn(n, x, y, rx, low);
      var tags = n.outs.some(function (o) { return o.tag; }), most = 0, yy = y; n.outs.forEach(function (o) { if (o.tag) most = Math.max(most, o.tag.offsetWidth); });
      var gap = tags ? most + 84 : 68, x2 = x + n.w + gap;
      n.outs.forEach(function (o, k) {
        var c = o.child, py = y + PORT + (n.outs.length > 1 ? k * 24 : 0), bottom, cy;
        bottom = o.tag || c.end ? across(c, x2, c.end ? yy + PORT - 20 : yy) : across(c, x2, yy, rx, low); cy = yy + PORT;
        var x1 = x + n.w, bend = tags ? x2 - most - 28 : x2, half = Math.max(20, (bend - x1) / 2);
        line('M' + x1 + ' ' + py + ' C' + (x1 + half) + ' ' + py + ' ' + (bend - half) + ' ' + cy + ' ' + bend + ' ' + cy + ' L' + x2 + ' ' + cy, o.tone); dot(x1, py, o.tone); if (!c.end) dot(x2, cy, '');
        if (o.tag) at(o.tag, x2 - most - 18, cy - o.tag.offsetHeight / 2);
        if (o.plus) at(o.plus, (x1 + x2) / 2 - 14, cy - 14);
        yy = Math.max(bottom, yy + PORT + 20) + 26;
      });
      return Math.max(low, yy - 26);
    }
    function turn(n, x, y, rx, low) {
      var o = n.outs[0], x1 = x + n.w, py = y + PORT, my = low + 32, ny = low + 64, cy = ny + PORT, l = rx - 22, R = 14;
      line('M' + x1 + ' ' + py + ' h8 q' + R + ' 0 ' + R + ' ' + R + ' V' + (my - R) + ' q0 ' + R + ' -' + R + ' ' + R + ' H' + (l + R) + ' q-' + R + ' 0 -' + R + ' ' + R + ' V' + (cy - R) + ' q0 ' + R + ' ' + R + ' ' + R + ' H' + rx, ''); dot(x1, py, ''); dot(rx, cy, '');
      at(o.plus, rx + 118, my - 14); return across(o.child, rx, ny, rx, 0);
    }
    /** For phones: from the top to the bottom, branches moved in a little. */
    function down(n, x, y) {
      n.x = x; n.y = y; at(n.el, x, y); n.h = n.el.offsetHeight; if (!n.outs.length) return y + n.h;
      var yy = y + n.h, lx = x + 14;
      n.outs.forEach(function (o) {
        var c = o.child, t0 = yy + 14;
        if (!o.tag) { line('M' + (x + 34) + ' ' + (y + n.h) + ' V' + (yy + 44), o.tone); dot(x + 34, y + n.h, o.tone); if (o.plus) at(o.plus, x + 20, yy + 8); yy = down(c, c.end ? x + 14 : x, yy + 44); return; }
        var last = !o.tone, tx = last ? x : x + 32; at(o.tag, tx, t0); var m = t0 + o.tag.offsetHeight / 2;
        if (last) line('M' + lx + ' ' + (y + n.h) + ' V' + t0, ''); else line('M' + lx + ' ' + (y + n.h) + ' V' + (m - 12) + ' Q' + lx + ' ' + m + ' ' + (lx + 12) + ' ' + m + ' H' + tx, o.tone);
        var cy = t0 + o.tag.offsetHeight + 16, cx = last ? x : x + 32; line('M' + (cx + 34) + ' ' + (t0 + o.tag.offsetHeight) + ' V' + cy, o.tone); yy = down(c, c.end ? cx + 14 : cx, cy);
      });
      return yy;
    }
    function draw(quiet) {
      tall = B.stage.clientWidth < 700; wide = Math.max(1000, B.stage.clientWidth - 70); plane.classList.toggle('tall', tall); clear(plane); nodes = [];
      lines = document.createElementNS(NS, 'svg'); lines.setAttribute('class', 'tr-s'); lines.setAttribute('aria-hidden', 'true'); plane.append(lines);
      var starts = [], doc = B.doc(), y = 0;
      B.LISTS.forEach(function (kind) { (Array.isArray(doc[kind]) ? doc[kind] : []).forEach(function (o, i) { starts.push(trail(kind, i, o)); }); });
      B.note().loose.forEach(function (o, i) { if (Array.isArray(o['do'])) starts.push(trail('loose', i, o)); });
      starts.forEach(function (s) { y = (tall ? down : across)(s, 0, y) + 56; });
      var fresh = h('button.tr-new', { type: 'button', onclick: newTrail }, ico('add'), h('span', { text: starts.length ? t('New trail') : t('Choose how it starts') })); plane.append(fresh); at(fresh, 0, y); y += 60;
      current = nodes.filter(function (n) { return n.obj === B.selected(); })[0] || null;
      if (quiet) { if (current) scopeFor(current.ctx); } else panelDraw();
    }
    function fit() {
      var v = B.view, w = 0; nodes.forEach(function (n) { if (n.w) w = Math.max(w, n.x + n.w + 80); });
      v.z = tall ? 1 : Math.max(0.72, Math.min(1, (canvas.clientWidth - 48) / Math.max(1, w))); v.x = tall ? 12 : 38; v.y = 24; B.move();
    }
    /** Moves the view just as far as needed to see a card. */
    function bring(el) {
      var r = el.getBoundingClientRect(), c = canvas.getBoundingClientRect(), dx = Math.min(0, c.right - 24 - r.right), dy = Math.min(0, c.bottom - 70 - r.bottom);
      if (r.left + dx < c.left + 14) dx = c.left + 14 - r.left; if (r.top + dy < c.top + 14) dy = c.top + 14 - r.top; if (dx || dy) { B.view.x += dx; B.view.y += dy; B.move(); }
    }
    function select(obj) {
      if (B.selected() === obj && obj) { panel.classList.add('open'); return; }
      detailed = false;
      B.setSelected(obj || null); all('.sel', plane).forEach(function (x) { x.classList.remove('sel'); });
      current = nodes.filter(function (n) { return n.obj === obj; })[0] || null; if (current) current.el.classList.add('sel');
      panelDraw(); if (current && obj) requestAnimationFrame(function () { if (!current) return; bring(current.el); if (tall) { B.view.y += canvas.getBoundingClientRect().top + 14 - current.el.getBoundingClientRect().top; B.move(); } });
    }

    // ================================================================== adding
    function tiles(box, groups, all2, empty) {
      var q = h('input', { type: 'search', placeholder: t('Search'), 'aria-label': t('Search'), autocomplete: 'off' }), tabs = h('div.mod-cats'), body = h('div.tr-pick'), group = '';
      function drawTiles() {
        clear(body); clear(tabs); var v = q.value.trim().toLowerCase();
        if (groups.length > 1) [['', t('All')]].concat(groups).forEach(function (g) { tabs.append(h('button.mod-cat', { type: 'button', 'aria-pressed': String(!v && g[0] === group), text: g[1], onclick: function () { group = g[0]; q.value = ''; drawTiles(); } })); });
        groups.forEach(function (g) {
          var some = all2.filter(function (x) { return x.g === g[0] && (v ? v.split(/\s+/).every(function (w) { return x.find.indexOf(w) >= 0; }) : !group || group === g[0]); }); if (!some.length) return;
          if (groups.length > 1) body.append(h('h4', { text: g[1] }));
          var grid = h('div.tr-tiles'); some.forEach(function (x) { grid.append(h('button.c-' + x.c, { type: 'button', onclick: x.go }, h('span.tr-i', null, ico(x.icon)), h('span', { text: x.label }))); }); body.append(grid);
        });
        if (!body.firstChild) body.append(h('p.ops-note', { text: empty || t('Nothing found') }));
      }
      all2.forEach(function (x) { x.find = (x.label + ' ' + (x.words || '')).toLowerCase(); });
      q.addEventListener('input', drawTiles); q.addEventListener('keydown', function (e) { if (e.key === 'Enter') { var b = body.querySelector('button'); if (b && q.value.trim()) b.click(); } });
      box.append(h('label.mod-search', null, ico('search'), q), tabs, body); drawTiles(); if (window.innerWidth > 760) setTimeout(function () { q.focus(); }, 60);
    }
    /** Some cards only make sense after certain starts. */
    function fits(k, c) { return !c || c.kind === 'blocks' || c.kind === 'loose' || (k === 'message' || k === 'format' ? c.item.on === 'chat' : k !== 'cancel' || c.kind === 'events'); }
    function insert(o) {
      dialog(t('What should happen?'), function (box, close) {
        var list = [], doc = B.doc();
        function add(steps) { return function () { close(); var l = o.get(true); steps = B.copy(steps); l.splice.apply(l, [o.i, 0].concat(steps)); B.setSelected(steps[0]); B.changed(); if (current) bring(current.el); }; }
        if (B.clip()) list.push({ g: 'ct', c: 'mo', icon: 'content_paste', label: t('Paste'), go: add(B.clip()) });
        Object.keys(S).forEach(function (k) { if (S[k].tpl && STEP[k] && B.missing.indexOf(k) < 0 && fits(k, o.ctx)) list.push({ g: S[k].cat, c: S[k].cat, icon: STEP[k][0], label: STEP[k][1], words: k + ' ' + S[k].label, go: add([S[k].tpl]) }); });
        (doc.blocks || []).forEach(function (b) { var w = {}; (b.args || []).forEach(function (a) { w[a] = "''"; }); list.push({ g: 'my', c: 'my', icon: 'extension', label: b.name, go: add([{ call: b.name, 'with': w }]) }); });
        tiles(box, GROUPS, list);
      });
    }
    function pickEvent(done, everything) {
      dialog(t('When should something happen?'), function (box, close) {
        var list = [];
        function go(kind, item) { return function () { close(); done(kind, item); }; }
        if (everything) list.push({ g: 'a', c: 'ev', icon: 'terminal', label: t('A player types a command'), go: go('commands', { name: 'hello', 'do': [] }) }, { g: 'a', c: 'ev', icon: 'schedule', label: t('Again and again after some time'), go: go('timers', { seconds: 60, 'for': 'server', 'do': [] }) }, { g: 'a', c: 'ev', icon: 'event', label: t('At a time of the day'), go: go('timers', { at: ['18:00'], 'do': [] }) });
        Object.keys(B.EVENTS).forEach(function (k) { var o = { on: k, 'do': [] }; if (/^(enter|leave)$/.test(k)) o.area = "around(place('" + B.WORDS.world[0] + "', 0, 80, 0), 10)"; if (k === 'signal') o.name = 'go'; list.push({ g: 'a', c: 'ev', icon: B.EVENTS[k][0], label: START[k] || k, words: k, go: go('events', o) }); });
        if (everything) list.push({ g: 'a', c: 'my', icon: 'extension', label: t('Steps I use in several places'), go: go('blocks', { name: 'mySteps', args: [], 'do': [] }) }, { g: 'a', c: 'mo', icon: 'list', label: t('List on the page of the module'), go: go('lists', { title: t('Points'), each: 'data.all', as: 'row', line: '{row.name}', sub: '{row.data.points}', buttons: [] }) });
        tiles(box, [['a', '']], list);
      });
    }
    function newTrail() {
      pickEvent(function (kind, item) {
        var l = B.list(kind); if (item.name && kind !== 'events') item.name = B.free(item.name, l.map(function (x) { return x.name; }));
        l.push(item); B.setSelected(item); B.changed(); if (current) bring(current.el);
      }, true);
    }

    // ================================================================== the fields of one card
    var panel = h('aside.tr-p', { 'aria-label': t('Details') });
    function PEOPLE() {
      var out = [['', t('this player')], ['online()', t('everybody online')], ["where(online(), 'op')", t('the team')], ['near(player.place, 20)', t('players nearby (20 blocks)')]];
      if (current && current.ctx.kind === 'events' && B.EVENTS[current.ctx.item.on]) B.EVENTS[current.ctx.item.on][2].forEach(function (k) { if (k === 'player' || k === 'killer') out.push(['event.' + k, B.EV[k]]); });
      (B.scope().people || []).forEach(function (n) { out.push([n, n]); });
      return out;
    }
    function row(label, el, gone) { return h('div.tr-f', null, h('div.tr-fl', null, h('span', { text: label }), gone ? iconButton('close', t('Remove'), gone, '.tr-x') : null), el); }
    function list2(options, value, act) { var s = h('select', { onchange: function () { act(s.value); } }); if (!options.some(function (o) { return o[0] === value; })) options = options.concat([[value, words(value)]]); options.forEach(function (o) { s.append(h('option', { value: o[0], text: o[1] })); }); s.value = value; return s; }
    /** One value. put(node, quiet) writes it back. */
    function ctl(n, put, hint) {
      var plain = n.k === 'num' || n.k === 'str', pick = hint === 'item' ? 'block' : hint;
      function valueButton() { return iconButton('data_object', t('Use a value that changes'), function () { pickValue(hint, function (x) { put(x); }); }, '.tr-vb'); }
      function other(act, text, icon, gone) {
        var box = h('div.tr-dyn', null, h('button.tr-v', { type: 'button', onclick: act }, icon ? ico(icon) : null, h('span', { text: text }), ico('expand_more')), gone ? iconButton('close', t('Enter it myself'), gone, '.tr-vb') : null);
        if (deep(n)) return h('div.tr-col', null, box, fine(n, B.value(n, function (x) { put(x); }, function (q) { put(n, q); }, hint)));
        return box;
      }
      if (hint === 'player') { var now = B.write(n); return list2(PEOPLE(), n.k === 'name' && n.n === 'player' ? '' : now, function (v) { put(B.read(v || 'player')); }); }
      if (hint === 'b' && n.k === 'const') return h('div.tr-dyn', null, list2([['true', t('yes')], ['false', t('no')]], n.v, function (v) { put({ k: 'const', v: v }); }), valueButton());
      if (hint === 'b') return check(n, put);
      if (hint === 'place') {
        if (n.k === 'fn' && n.n === 'place' && n.a.length === 4) {
          var g = h('div.tr-xyz'); ['', 'x', 'y', 'z'].forEach(function (c, i) { g.append(h('label', null, h('small', { text: c || t('World') }), i ? small(n.a[i], function (v) { n.a[i] = v; put(n, true); }, 'num') : list2(B.WORDS.world.map(function (w) { return [w, w]; }), n.a[0].k === 'str' ? n.a[0].v : B.write(n.a[0]), function (v) { n.a[0] = { k: 'str', v: v }; put(n, true); }))); });
          return h('div.tr-col', null, h('div.tr-dyn', null, h('button.tr-v', { type: 'button', onclick: function () { B.pickPlace(put); } }, ico('pin_drop'), h('span', { text: t('Fixed numbers') }), ico('expand_more'))), g);
        }
        var known = { 'player.place': t('Where the player is'), 'event.place': t('Where it happens'), 'player.targetplace': t('The block the player looks at') }[B.write(n)];
        return other(function () { B.pickPlace(put); }, known || (plain ? t('Choose') : say(n)), 'place');
      }
      if (hint === 'area') {
        if (n.k === 'fn' && n.n === 'around' && n.a.length === 2) return h('div.tr-col', null, ctl(n.a[0], function (x, q) { n.a[0] = x; put(n, q); }, 'place'), row(t('How many blocks around it'), ctl(n.a[1], function (x, q) { n.a[1] = x; put(n, q); }, 'num')));
        return fine(n, B.value(n, put, function (q) { put(n, q); }, hint), true);
      }
      if (hint === 'webhook') return other(function () { B.pickWebhook(put); }, plain ? t('Which Discord channel?') : say(n), 'forum');
      if (hint === 'right') return other(function () { B.pickRight(put); }, plain && !n.v ? t('Which right?') : say(n), 'key');
      if (hint === 'list') {
        var texts = n.k === 'list' ? n.a.map(toText) : null;
        if (texts && texts.every(function (x) { return x != null && x.indexOf('\n') < 0; })) { var ta = h('textarea', { rows: 4, spellcheck: 'false' }); ta.value = texts.join('\n'); ta.addEventListener('input', function () { put({ k: 'list', a: ta.value.split('\n').map(fromText) }, true); }); var w = h('div.mod-field', null, ta); T.rich(ta, { values: B.offered() }); return w; }
        return other(function () { pickValue('list', put); }, plain ? t('Choose') : say(n), 'format_list_bulleted');
      }
      if (plain && (B.WORDS[pick] || pick === 'block')) return h('div.tr-dyn', null, h('button.tr-v', { type: 'button', onclick: function () { B.choose(pick, n.v, function (v) { put({ k: 'str', v: v }); }); } }, pick === 'block' ? T.picture((n.v || 'stone').replace(/[\[ ].*/, ''), 24) : null, h('span', { text: n.v ? pick === 'world' ? n.v : T.pretty(n.v) : t('Choose') }), ico('expand_more')), valueButton());
      if (plain) return h('div.tr-dyn', null, small(n, function (x) { n = x; put(x, true); }, hint), valueButton());
      return other(function () { pickValue(hint, put); }, say(n), 'data_object', function () { put(hint === 'num' ? { k: 'num', v: '1' } : { k: 'str', v: '' }); });
    }
    function small(n, act, hint) {
      if (n.k !== 'num' && n.k !== 'str') return fine(n, B.value(n, act, function () { act(n); }, hint), true);
      var i = h('input', { value: n.v, autocomplete: 'off', spellcheck: 'false', inputmode: hint === 'num' ? 'decimal' : null, 'aria-label': t('Value') });
      i.addEventListener('input', function () { var v = i.value.trim(); if (hint === 'num') v = v.replace(',', '.'); act(/^-?(0|[1-9][0-9]*)(\.[0-9]+)?$/.test(v) ? { k: 'num', v: v } : { k: 'str', v: i.value }); });
      return i;
    }
    function deep(n) { return n.k === 'fn' && n.a.length > 0 || /^(bin|if|idx|list|raw|not|neg)$/.test(n.k) || n.k === 'mem' && n.o.k !== 'name' && !B.where(n); }
    /** Conditions as a list: all of them or one of them. */
    function check(tree, put) {
      var op = tree.k === 'bin' && (tree.op === '&&' || tree.op === '||') ? tree.op : '&&', list = [], box = h('div.tr-ifs');
      (function flat(n) { if (n.k === 'bin' && n.op === op) { flat(n.a); flat(n.b); } else list.push(n); })(tree);
      function back(quiet) { var out = null; list.forEach(function (n) { out = out ? { k: 'bin', op: op, a: out, b: n } : n; }); put(out || { k: 'const', v: 'true' }, quiet); }
      if (list.length > 1) box.append(list2([['&&', t('All of these')], ['||', t('One of these')]], op, function (v) { op = v; back(); }));
      list.forEach(function (n, i) {
        function set(x, q) { list[i] = x; back(q); }
        var no = n.k === 'not', x = no ? n.a : n, el = h('div.tr-if'), cmp = n.k === 'bin' && B.LEVEL[n.op] === 3, left = cmp ? n.a : x, known = CHECKS.filter(function (c) { var y = B.read(c[2]); return cmp ? y.k === 'bin' && y.op === n.op && B.write(y.a) === B.write(n.a) : c[2] === B.write(x); })[0];
        el.append(h('div.tr-dyn', null, h('button.tr-v', { type: 'button', title: t('Check something else'), onclick: function () { pickCheck(function (y) { set(y); }); } }, ico(known ? known[0] : 'help'), h('span', { text: known ? known[1] : left.k === 'const' ? t('Choose what to check') : say(left) }), ico('expand_more')), iconButton('close', t('Remove'), function () { list.splice(i, 1); back(); }, '.tr-vb')));
        if (cmp) {
          var side = B.KNOWN[left.k === 'mem' ? left.p : ''] || (/^(==|!=)$/.test(n.op) ? n.b.k === 'num' ? 'num' : '' : 'num');
          el.append(h('div.tr-cmp' + (n.b.k === 'num' || n.b.k === 'str' && !B.WORDS[side] ? '' : '.one'), null, list2([['==', t('is exactly')], ['!=', t('is something other than')], ['>=', t('at least')], ['<=', t('at most')], ['>', t('more than')], ['<', t('less than')]], n.op, function (v) { n.op = v; set(n); }), ctl(n.b, function (y, q) { n.b = y; set(n, q); }, side)));
        } else if (x.k !== 'const') el.append(list2(B.isYes(x) || x.k === 'mem' && x.o.k === 'name' && x.o.n === 'settings' ? [['', t('Yes')], ['1', t('No')]] : [['', t('is there at all')], ['1', t('is not there')]], no ? '1' : '', function (v) { set(v ? { k: 'not', a: x } : x); }));
        if (deep(left)) el.append(fine(left, B.value(left, function (y) { if (cmp) n.a = y; else if (no) n.a = y; else n = y; set(n); }, function (q) { set(n, q); }, cmp ? '' : 'b')));
        box.append(el);
      });
      box.append(button('add', t('Add a condition'), function () { pickCheck(function (y) { if (list.length === 1 && list[0].k === 'const') list = []; list.push(y); back(); }); }, '.small'));
      return box;
    }
    function pickCheck(done) {
      var sc = B.scope();
      dialog(t('Choose what to check'), function (box, close) {
        var list = CHECKS.map(function (c) { return { g: 'a', c: 'ct', icon: c[0], label: c[1], words: c[2], go: function () { close(); done(B.read(c[2])); } }; }), ev = sc.event && B.EVENTS[sc.event];
        if (ev) ev[2].forEach(function (k) { if (/^(place|player|killer)$/.test(k)) return; list.unshift({ g: 'a', c: 'va', icon: 'bolt', label: B.EV[k], words: k, go: function () { close(); done(B.read(/^(first|bed|sneaking|on)$/.test(k) ? 'event.' + k : k === 'amount' || sc.event === 'level' ? 'event.' + k + ' >= 1' : 'event.' + k + " == '" + ({ block: 'stone', item: 'stone', type: 'zombie' }[k] || '') + "'")); } }); });
        list.push({ g: 'a', c: 'mo', icon: 'more_horiz', label: t('Something else'), go: function () { close(); pickValue('', function (n) { done(B.isYes(n) ? n : { k: 'bin', op: '==', a: n, b: { k: 'str', v: '' } }); }); } });
        tiles(box, [['a', '']], list);
      });
    }
    function pickValue(hint, done) {
      var sc = B.scope();
      dialog(t('Which value?'), function (box, close) {
        var list = [], seen = {};
        function add(g, c, icon, f, label) { if (seen[f]) return; var n = B.read(f); if (hint === 'b' && !B.isYes(n)) return; seen[f] = 1; list.push({ g: g, c: c, icon: icon, label: label || say(n), words: f, go: function () { close(); done(B.read(f)); } }); }
        sc.names.forEach(function (n) { add('here', 'dt', 'sticky_note_2', n); });
        if (sc.event && B.EVENTS[sc.event]) B.EVENTS[sc.event][2].forEach(function (k) { add('here', 'va', 'bolt', 'event.' + k); });
        (B.doc().settings || []).forEach(function (s) { add('set', 'mo', 'tune', 'settings.' + s.id); });
        ['data.player', 'data.server', 'session.player', 'session.server'].forEach(function (s) { B.stored(s).forEach(function (n) { add('mem', 'dt', 'database', s + '.' + n, n + ' · ' + (/player/.test(s) ? t('of the player') : t('of the server'))); }); });
        if (hint !== 'list') { Object.keys(B.P).forEach(function (k) { if (hint !== 'num' || !/^(name|world|mode|item|itemname|offhand|below|target|biome|language|id|place|targetplace|balance)$/.test(k) && B.PB.indexOf(k) < 0) add('pl', 'pl', 'person', 'player.' + k); }); Object.keys(B.SV).forEach(function (k) { if (hint !== 'num' || /^(online|max|tps)$/.test(k)) add('sv', 'wo', 'dns', 'server.' + k); }); }
        [['va', 'more'], ['ma', 'ma'], ['li', 'li'], ['ct', 'more']].forEach(function (x) { B.OFFER[x[0]].forEach(function (f) { if (!/^(player|server|event)\.[a-z]+$/.test(f)) add(x[1], x[0], { va: 'sensors', ma: 'calculate', li: 'format_list_bulleted', ct: 'alt_route' }[x[0]], f); }); });
        tiles(box, [['here', t('From this trail')], ['pl', t('About the player')], ['sv', t('About the server')], ['mem', t('Memory')], ['set', t('Settings')], ['more', t('More values')], ['ma', t('Maths and texts')], ['li', t('Lists and places')]].filter(function (g) { return list.some(function (x) { return x.g === g[0]; }); }), list);
      });
    }

    function field(f, o, kind) {
      function put(x, quiet) { o[f.key] = B.write(x); B.changed(quiet); }
      if (f.type === 't') {
        if (o[f.key] === false) return list2([['', t('hide')], ['x', t('show')]], '', function () { o[f.key] = '&fText'; if (f.key === 'sidebar') o.lines = o.lines || "['&fText']"; B.changed(); });
        return textField(o, f.key, f.hint === 'l' ? 3 : 1);
      }
      if (f.type === 'w') {
        var v = String(o[f.key]); if (/[{}]/.test(v)) return textField(o, f.key, 1);
        return h('div.tr-dyn', null, h('button.tr-v', { type: 'button', onclick: function () { B.choose(f.hint, v, function (x) { o[f.key] = x; B.changed(); }); } }, f.hint === 'block' ? T.picture(v.replace(/\[.*/, '') || 'stone', 24) : null, h('span', { text: f.hint === 'sound' ? B.soundName(v) : T.pretty(v) }), ico('expand_more')));
      }
      if (f.type === 'n') {
        var i = h('input', { value: o[f.key], maxlength: 32, spellcheck: 'false', autocomplete: 'off' }), was = o[f.key];
        i.addEventListener('change', function () { var x = B.clean(i.value); if (!x) { i.value = was; return; } if (f.hint !== 'signal' && f.hint !== 'right') B.rename(i, was, x); o[f.key] = x; B.changed(); });
        return i;
      }
      if (f.type === 'p') {
        var n = B.read(o[f.key]), s = B.where(n); if (!s) return fine(n, B.value(n, put, function (q) { put(n, q); }, ''), true);
        var names = B.stored(s); if (names.indexOf(n.p) < 0) names.push(n.p);
        return h('div.tr-two', null, list2(names.map(function (x) { return [x, x]; }).concat([['+', t('New name …')]]), n.p, function (v) { if (v === '+') B.ask(t('Name of the value'), '', function (x) { o[f.key] = s + '.' + x; B.changed(); }); else { o[f.key] = s + '.' + v; B.changed(); } }),
          list2([['data.player', t('of the player')], ['data.server', t('of the server')], ['session.player', t('of the player, until they leave')], ['session.server', t('of the server, until the restart')]], s, function (v) { o[f.key] = v + '.' + n.p; B.changed(); }));
      }
      if (f.type === 'i') {
        var m = B.read(o[f.key]), l = m.k === 'str' ? m.v ? [m.v] : [] : m.k === 'list' && m.a.every(function (a) { return a.k === 'str'; }) ? m.a.map(function (a) { return a.v; }) : null;
        if (!l) return ctl(m, put, '');
        var ta = h('textarea', { value: l.join('\n') }); ta.value = l.join('\n'); var w = h('div.mod-field', null, ta);
        ta.addEventListener('input', function () { var x = ta.value.split('\n').filter(function (y) { return y.trim(); }).map(function (y) { return { k: 'str', v: y }; }); put(x.length === 1 ? x[0] : x.length ? { k: 'list', a: x } : { k: 'str', v: '' }, true); });
        T.items(ta, kind === 'equip'); return w;
      }
      return ctl(B.read(o[f.key]), put, f.type === 'b' ? 'b' : f.hint);
    }
    function textField(o, key, rows) {
      var f = h(rows > 1 ? 'textarea' : 'input', { rows: rows, autocomplete: 'off', maxlength: 2000 }), w = h('div.mod-field', null, f); f.value = o[key];
      f.addEventListener('input', function () { o[key] = f.value; B.changed(true); }); T.rich(f, { values: B.offered() }); return w;
    }
    function plain(o, key, max, act) { var i = h('input', { value: o[key] == null ? '' : o[key], maxlength: max, autocomplete: 'off', oninput: function () { if (act) act(i); else o[key] = i.value; B.changed(true); } }); return i; }
    function label(kind, key) { return LABEL[kind + '.' + key] || LABEL[key] || B.OPT[key] || key; }
    /** The rarely used fields: the ones in use, and a small button for each of the others. */
    function extras(body, more, o, kind, extra) {
      var open = h('div.tr-more');
      more.forEach(function (f) {
        if (f.key === 'for') { var v = o['for'] == null ? '' : String(o['for']); body.append(row(t('For whom'), list2(PEOPLE(), v, function (x) { if (x) o['for'] = x; else delete o['for']; B.changed(); }))); return; }
        if (o[f.key] != null) { body.append(row(B.OPT[f.key] || f.key, f.type === 'x' ? h('span.tr-yes', null, ico('check'), h('span', { text: t('yes') })) : f.type === 's' ? strings(o, f.key) : field(f, o, kind), function () { delete o[f.key]; B.changed(); })); return; }
        open.append(chip('add', B.OPT[f.key] || f.key, function () { o[f.key] = f.type === 's' ? f.key === 'aliases' ? [] : '' : B.START[f.key] !== undefined ? B.copy(B.START[f.key]) : f.type === 'e' ? B.write(B.emptyFor(f.hint)) : f.type === 'b' ? 'true' : ''; B.changed(); }));
      });
      (extra || []).forEach(function (x) { if (x) open.append(chip(x[0], x[1], x[2])); });
      if (open.firstChild) body.append(h('p.tr-ml', { text: t('You can also add') }), open);
    }
    function strings(o, key) { if (key !== 'aliases') return plain(o, key, 120); return plain({ aliases: (o.aliases || []).join(', ') }, 'aliases', 200, function (i) { o.aliases = i.value.toLowerCase().split(/[\s,/]+/).filter(function (x) { return /^[a-z0-9_-]{1,32}$/.test(x); }); }); }
    function chip(icon, text, act) { return h('button.tr-chip', { type: 'button', onclick: act }, ico(icon), h('span', { text: text })); }

    function scopeFor(c) { B.setScope({ names: c.kind === 'loose' ? [] : B.locals(c.kind, c.item), event: c.kind === 'events' ? c.item.on : null, people: B.people(c.item, Array.isArray(c.item.args) ? c.item.args : []) }); }
    /* Formulas of formulas: closed at first, so the fields stay easy to read. */
    var detailed = false;
    function fine(n, el, alone) {
      var d = h('details.tr-det', null, alone ? h('p.tr-say', { text: say(n) }) : null, h('div.tr-fine', null, el)); d.prepend(h('summary', null, ico('tune'), h('span', { text: alone ? say(n) : t('Change in detail') }), ico('expand_more'))); if (alone) d.children[1].remove();
      d.open = detailed; d.addEventListener('toggle', function () { detailed = d.open; }); return d;
    }
    function panelDraw() {
      var old = panel.querySelector('.tr-b'), top = old && panel.__obj === (current && current.obj) ? old.scrollTop : 0;
      clear(panel); var n = current; panel.classList.toggle('open', !!n); panel.__obj = n && n.obj; if (!n) return;
      var o = n.obj; scopeFor(n.ctx);
      var f = n.kind === 'start' ? startFace(n.start, o) : n.kind === 'button' ? ['smart_button', t('Button in the menu')] : S[n.kind] ? [STEP[n.kind][0], titleOf(o, n.kind)] : ['code', t('Code')];
      var body = h('div.tr-b'), foot = h('div.tr-ft'), cls = n.kind === 'start' ? n.start === 'blocks' ? 'my' : n.start === 'lists' || n.start === 'loose' ? 'mo' : 'ev' : S[n.kind] ? S[n.kind].cat : 'ec';
      panel.append(h('div.tr-h.c-' + cls, null, h('span.tr-i', null, ico(f[0])), h('b', { text: f[1] }), iconButton('close', t('Close'), function () { select(null); })), body, foot);
      if (n.kind === 'start') startFields(body, foot, n, o); else if (n.kind === 'button') buttonFields(body, foot, n, o); else stepFields(body, foot, n, o);
      T.selects(body); body.scrollTop = top;
    }
    function onlyIf(o) { return o.when == null ? ['rule', t('Only if ...'), function () { o.when = 'player.op'; B.changed(); }] : null; }
    function whenRow(body, o) { if (o.when != null) body.append(row(t('Only if ...'), ctl(B.read(o.when), function (x, q) { o.when = B.write(x); B.changed(q); }, 'b'), function () { delete o.when; B.changed(); })); }
    function stepFields(body, foot, n, s) {
      var def = S[n.kind], kind = n.kind, l = n.get(false), i = l.indexOf(s);
      if (!def) body.append(h('p.ops-note', { text: t('This step can only be changed as code.') }));
      else {
        if (kind === 'call') { var own = (B.doc().blocks || []).filter(function (b) { return b.name === s.call; })[0]; s['with'] = s['with'] || {}; (own ? own.args || [] : Object.keys(s['with'])).forEach(function (a) { body.append(row(a, ctl(B.read(s['with'][a] == null ? "''" : s['with'][a]), function (x, q) { s['with'][a] = B.write(x); B.changed(q); }, ''))); }); }
        def.fields.forEach(function (f) {
          if (f.type === 'd' || f.type === 'b' && f.hint === 'on' && (s[f.key] === true || s[f.key] === 'true')) return;
          if (/^(fly|god|vanish|freeze)$/.test(kind)) { var p = { fly: 'canfly', god: 'god', vanish: 'vanished', freeze: 'frozen' }[kind]; body.append(row(label(kind, f.key), list2([['true', t('switch on')], ['false', t('switch off')], ['!player.' + p, t('switch over')]], String(s[f.key]), function (v) { s[f.key] = v; B.changed(); }))); return; }
          if (s[f.key] == null) { if (kind === 'sidebar' && s.sidebar === false) return; s[f.key] = def.tpl ? def.tpl[f.key] : ''; }
          body.append(row(label(kind, f.key), field(f, s, kind)));
        });
        if (kind === 'menu') body.append(row(t('Buttons'), h('div.tr-btns', null, (s.items || []).map(function (it) { return h('button.tr-v', { type: 'button', onclick: function () { select(it); } }, itemName(it) ? T.picture(T.readItem(B.read(it.item).v).id, 24) : ico('apps'), h('span', { text: bare(mixed(it.name || '')) || itemName(it) }), ico('chevron_right')); }).concat([button('add', t('Add a button'), function () { s.items = s.items || []; var it = { item: "'stone'", name: '&fName', 'do': [] }; s.items.push(it); B.setSelected(it); B.changed(); }, '.small')]))));
        whenRow(body, s);
        extras(body, def.more, s, kind, [/^(stop|fail|cancel|answer)$/.test(kind) || !/^(if|while|repeat|each)$/.test(kind) ? onlyIf(s) : null, (kind === 'if' || kind === 'menu') && i === l.length - 1 ? ['arrow_forward', t('After that'), function () { insert({ get: n.get, i: i + 1, ctx: n.ctx }); }] : null]);
      }
      foot.append(iconButton('content_copy', t('Duplicate'), function () { var c = B.copy(s); l.splice(i + 1, 0, c); B.setSelected(c); B.changed(); }), iconButton('more_vert', t('More'), function () { B.stepMenu(l, s); }), h('span.st-gap'), button('delete', t('Delete'), function () { l.splice(i, 1); B.setSelected(null); B.changed(); }, '.ghost.small'));
    }
    function buttonFields(body, foot, n, it) {
      var i = n.items.indexOf(it), name = { key: 'name', type: 't', hint: '' };
      body.append(row(t('Item'), field({ key: 'item', type: 'i', hint: '' }, it, 'equip')));
      if (it.name != null) body.append(row(t('Name'), field(name, it)));
      if (it.each != null) body.append(row(B.OPT.each, h('div.tr-col', null, field({ key: 'each', type: 'n', hint: '' }, it), field({ key: 'in', type: 'e', hint: 'list' }, it)), function () { delete it.each; delete it['in']; B.changed(); }));
      whenRow(body, it);
      extras(body, [it.name == null ? name : null, { key: 'lore', type: 't', hint: 'l' }, { key: 'slot', type: 'e', hint: 'num' }, { key: 'close', type: 'x' }].filter(Boolean), it, 'button', [onlyIf(it), it.each == null ? ['apps', B.OPT.each, function () { it.each = 'one'; it['in'] = 'online()'; B.changed(); }] : null]);
      foot.append(iconButton('content_copy', t('Duplicate'), function () { var c = B.copy(it); n.items.splice(i + 1, 0, c); B.setSelected(c); B.changed(); }), i ? iconButton('arrow_upward', t('Move up'), function () { n.items.splice(i - 1, 0, n.items.splice(i, 1)[0]); B.changed(); }) : '', h('span.st-gap'), button('delete', t('Delete'), function () { n.items.splice(i, 1); B.setSelected(null); B.changed(); }, '.ghost.small'));
    }
    function startFields(body, foot, n, o) {
      var kind = n.start, i = n.i;
      if (kind === 'commands') {
        if (o.repeat == null) body.append(row(t('Command'), h('div.tr-cmd', null, h('span', { text: '/' }), plain(o, 'name', 32, function (x) { var v = x.value.toLowerCase().replace(/^\/+/, '').replace(/[^a-z0-9_-]/g, ''); if (v !== x.value) x.value = v; o.name = v; }))));
        else body.append(row(t('Command'), plain(o, 'name', 60)));
        body.append(row(t('Who may use it'), list2([['everyone', t('Everyone')], ['team', t('Team (operators)')], ['nobody', t('Nobody')]], o.who || 'everyone', function (v) { o.who = v; B.changed(); })));
        var a = h('div.tr-more'); (o.args || []).forEach(function (x, k) { a.append(chip('edit', x.name, function () { B.argument(o, k); })); });
        a.append(chip('add', t('Value after the command'), function () { o.args = o.args || []; o.args.push({ name: B.free('target', o.args.map(function (x) { return x.name; })), type: 'player' }); B.argument(o, o.args.length - 1); B.changed(); })); body.append(row(t('What is typed after the command'), a));
        extras(body, B.CMD_MORE, o, 'command');
      } else if (kind === 'events') {
        var e = B.EVENTS[o.on] || ['bolt', '', []];
        body.append(row(t('When'), h('button.tr-v', { type: 'button', onclick: function () { pickEvent(function (k, x) { o.on = x.on; if (x.area) o.area = o.area || x.area; else delete o.area; if (x.name) o.name = o.name || x.name; else delete o.name; B.changed(); }); } }, ico(e[0]), h('span', { text: START[o.on] || o.on }), ico('expand_more'))));
        if (o.area != null) body.append(row(t('Which area'), field({ key: 'area', type: 'e', hint: 'area' }, o)));
        if (o.on === 'signal') body.append(row(t('Name of the signal'), field({ key: 'name', type: 'n', hint: 'signal' }, o)));
        whenRow(body, o); if (o.when == null) extras(body, [], o, '', [onlyIf(o)]);
      } else if (kind === 'timers') {
        body.append(row(t('When'), list2([['s', t('Again and again after some time')], ['at', t('At a time of the day')]], o.at != null ? 'at' : 's', function (v) { if (v === 'at') { delete o.seconds; o.at = ['18:00']; } else { delete o.at; delete o.days; o.seconds = 60; } B.changed(); })));
        if (o.at != null) {
          body.append(row(t('Times, separated by commas'), plain({ x: [].concat(o.at).join(', ') }, 'x', 200, function (x) { o.at = x.value.split(/[\s,;]+/).map(function (y) { return /^\d:\d\d$/.test(y) ? '0' + y : y; }).filter(Boolean); })));
          var names = ['mon', 'tue', 'wed', 'thu', 'fri', 'sat', 'sun'], days = h('div.tr-days'); names.forEach(function (d, k) { days.append(h('button', { type: 'button', 'aria-pressed': String(!o.days || !o.days.length || o.days.indexOf(d) >= 0), text: new Date(2024, 0, k + 1).toLocaleDateString(document.documentElement.lang || [], { weekday: 'short' }), onclick: function () { var l = o.days && o.days.length ? o.days.slice() : names.slice(), x = l.indexOf(d); if (x < 0) l.push(d); else l.splice(x, 1); if (!l.length || l.length === 7) delete o.days; else o.days = l; B.changed(); } })); }); body.append(row(t('Days'), days));
        } else body.append(row(t('Seconds'), plain(o, 'seconds', 9, function (x) { var v = +x.value.replace(',', '.'); if (v > 0) o.seconds = v; })));
        body.append(row(t('For whom'), list2([['server', t('the server, once')], ['players', t('every player')]], o['for'] || 'server', function (v) { o['for'] = v; B.changed(); })));
      } else if (kind !== 'loose') body.append(h('div.tr-fine', null, B.hat(kind, i)));
      if (/^(commands|events|timers)$/.test(kind)) foot.append(button('play_arrow', t('Run now'), function () { B.play(kind, i); }, '.small'));
      if (kind !== 'loose') foot.append(iconButton('more_vert', t('More'), function () { B.hatMenu(kind, i); }));
      foot.append(h('span.st-gap'), button('delete', t('Delete'), function () { if (kind === 'loose') B.note().loose.splice(i, 1); else B.drop(kind, i); B.setSelected(null); B.changed(); }, '.ghost.small'));
    }

    // ================================================================== clicking and moving cards
    var held = null, moving = null, from = [0, 0];
    function cardOf(el) { return el && el.closest ? el.closest('.tr-c') : null; }
    canvas.addEventListener('pointerdown', function (e) { from = [e.clientX, e.clientY]; }, true);
    canvas.addEventListener('click', function (e) {
      if (!B.on() || Math.hypot(e.clientX - from[0], e.clientY - from[1]) > 8) return;
      var c = cardOf(e.target); if (c) select(c.__obj); else if (!e.target.closest('button')) select(null);
    });
    canvas.addEventListener('keydown', function (e) { if (B.on() && (e.key === 'Enter' || e.key === ' ') && cardOf(e.target) === e.target) { e.preventDefault(); select(e.target.__obj); } });
    /** A mouse moves a card at once; a finger has to rest on it first, because it usually wants to scroll. Returns whether the card takes it. */
    function press(e) {
      var c = cardOf(e.target); if (!c || !c.__step || e.button > 0) return false;
      held = { id: e.pointerId, x: e.clientX, y: e.clientY, el: c };
      if (e.pointerType === 'mouse') return true;
      held.timer = setTimeout(function () { if (held) { B.letGo(); begin(held.x, held.y); if (navigator.vibrate) navigator.vibrate(12); } }, 380); return false;
    }
    function begin(x, y) {
      var c = held.el, r = c.getBoundingClientRect(), s = c.__step, ghost = h('div.st-ghost.tr-g', { popover: 'manual' }, c.cloneNode(true));
      moving = { id: held.id, step: s, ghost: ghost, ox: x - r.left, oy: y - r.top, spots: [] }; held = null;
      ghost.firstChild.style.cssText = 'left:0;top:0;position:relative;'; ghost.style.setProperty('--z', B.view.z); B.stage.append(ghost); ghost.showPopover(); c.classList.add('gone'); B.stage.classList.add('dragging', 'tr-move');
      var inner = []; (function go(v) { if (Array.isArray(v)) { inner.push(v); v.forEach(go); } else if (v && typeof v === 'object') Object.keys(v).forEach(function (k) { go(v[k]); }); })(s.obj);
      all('.tr-add,.tr-ins,.tr-l', plane).forEach(function (b) { var a = b.__at, l = a.get(false); if (inner.indexOf(l) >= 0 || l === s.list && (a.i === s.i || a.i === s.i + 1) || b.classList.contains('tr-l') && !b.isConnected) return; if (!l.length && within(b, c)) return; moving.spots.push(b); });
      follow(x, y);
    }
    /* The empty ends that belong to the moved card itself are no place for it. */
    function within(b, c) { var n = nodes.filter(function (x) { return x.el === c; })[0], hit = false; (function go(x, own) { x.outs.forEach(function (o) { var mine = own || o.at.get !== n.get; if (mine && (o.child.el === b || o.tag === b || o.plus === b)) hit = true; if (mine) go(o.child, true); }); })(n, false); return hit; }
    function follow(x, y) {
      var m = moving, best = null, far = 110; m.x = x; m.y = y; m.ghost.style.transform = 'translate(' + (x - m.ox) + 'px,' + (y - m.oy) + 'px)';
      m.spots.forEach(function (b) { var r = b.getBoundingClientRect(), d = Math.hypot(r.left + r.width / 2 - x, r.top + r.height / 2 - y); if (d < far) { far = d; best = b; } });
      if (m.best !== best) { if (m.best) m.best.classList.remove('hot'); if (best) best.classList.add('hot'); m.best = best; }
      var c = canvas.getBoundingClientRect(); if (!m.pan) { m.pan = setInterval(function () { var dx = moving.x < c.left + 40 ? 12 : moving.x > c.right - 40 ? -12 : 0, dy = moving.y < c.top + 40 ? 12 : moving.y > c.bottom - 40 ? -12 : 0; if (dx || dy) { B.view.x += dx; B.view.y += dy; B.move(); } }, 30); }
    }
    window.addEventListener('pointermove', function (e) {
      if (moving && e.pointerId === moving.id) { e.preventDefault(); follow(e.clientX, e.clientY); return; }
      if (!held || e.pointerId !== held.id || Math.hypot(e.clientX - held.x, e.clientY - held.y) < 7) return;
      if (held.timer) { clearTimeout(held.timer); held = null; } else begin(e.clientX, e.clientY);
    }, { passive: false });
    function release(e) {
      if (held && e.pointerId === held.id) { clearTimeout(held.timer); held = null; }
      if (!moving || e.pointerId !== moving.id) return;
      var m = moving; moving = null; clearInterval(m.pan); m.ghost.remove(); B.stage.classList.remove('dragging', 'tr-move'); from = [-99, -99];
      if (m.best && e.type !== 'pointercancel') {
        var a = m.best.__at, l = a.get(true), i = a.i; m.step.list.splice(m.step.i, 1); if (l === m.step.list && i > m.step.i) i--; l.splice(i, 0, m.step.obj); B.setSelected(m.step.obj); B.changed();
      } else draw();
    }
    window.addEventListener('pointerup', release); window.addEventListener('pointercancel', release);
    return { draw: draw, fit: fit, panel: panel, press: press, select: select, item: function () { return current && current.ctx.item; }, busy: function () { return !!moving; }, letGo: function () { if (held) clearTimeout(held.timer); held = null; } };
  };
})();
