/* The block builder for modules: scripts out of blocks, like in Scratch. It works directly on the module file, so every module can be
 * opened and nothing gets lost. Formulas are read into a tree, shown as blocks inside blocks and written back.
 * Every visible text goes through t(); ModulesPage collects them from this file for the translations. */
(function () {
  'use strict';
  var root = document.querySelector('.mod'), stage = root && root.querySelector('[data-studio]');
  if (!stage || stage.__on || !root.__tools) return;
  stage.__on = true;
  var T = root.__tools, t = T.t, h = T.h, ico = T.ico, all = T.all, clear = T.clear, dialog = T.dialog, button = T.button, iconButton = T.iconButton;
  var D = JSON.parse(stage.querySelector('script').textContent);
  /* In the top layer (full screen) the usual message would be hidden behind the page. */
  function toast(text) {
    if (!stage.classList.contains('full')) { T.toast(text); return; }
    var old = stage.querySelector('.st-toast'); if (old) old.remove();
    var el = h('div.st-toast', { role: 'status', popover: 'manual', text: text }); stage.append(el); el.showPopover(); setTimeout(function () { el.remove(); }, 5000);
  }
  function copy(x) { return JSON.parse(JSON.stringify(x)); }

  // ================================================================== formulas: text to tree and back
  /* {k:'num',v} {k:'str',v} {k:'const',v} {k:'name',n} {k:'mem',o,p} {k:'idx',o,i} {k:'fn',n,a} {k:'bin',op,a,b} {k:'not',a} {k:'neg',a} {k:'if',c,a,b} {k:'list',a} {k:'raw',s} */
  function parse(s) {
    var at = 0;
    function bad() { throw new Error('formula'); }
    function space() { while (at < s.length && /\s/.test(s[at])) at++; }
    function take(x) { space(); if (s.substr(at, x.length) === x) { at += x.length; return true; } return false; }
    function need(x) { if (!take(x)) bad(); }
    function word() { var m = /^[A-Za-z_][A-Za-z0-9_]*/.exec(s.slice(at)); if (!m) bad(); at += m[0].length; return m[0]; }
    function cond() { var c = or(); if (!take('?')) return c; var a = cond(); need(':'); return { k: 'if', c: c, a: a, b: cond() }; }
    function or() { var l = and(); while (take('||')) l = { k: 'bin', op: '||', a: l, b: and() }; return l; }
    function and() { var l = cmp(); while (take('&&')) l = { k: 'bin', op: '&&', a: l, b: cmp() }; return l; }
    function cmp() { var l = sum(), ops = ['==', '!=', '<=', '>=', '<', '>']; for (var i = 0; i < 6; i++) if (take(ops[i])) return { k: 'bin', op: ops[i], a: l, b: sum() }; return l; }
    function sum() { var l = prod(); for (;;) { if (take('+')) l = { k: 'bin', op: '+', a: l, b: prod() }; else if (take('-')) l = { k: 'bin', op: '-', a: l, b: prod() }; else return l; } }
    function prod() { var l = un(); for (;;) { if (take('*')) l = { k: 'bin', op: '*', a: l, b: un() }; else if (take('/')) l = { k: 'bin', op: '/', a: l, b: un() }; else if (take('%')) l = { k: 'bin', op: '%', a: l, b: un() }; else return l; } }
    function un() {
      space();
      if (s[at] === '!' && s[at + 1] !== '=') { at++; return { k: 'not', a: un() }; }
      if (take('-')) { var x = un(); return x.k === 'num' && x.v[0] !== '-' ? { k: 'num', v: '-' + x.v } : { k: 'neg', a: x }; }
      var n = prim();
      for (;;) {
        space();
        if (s[at] === '.' && /[A-Za-z_]/.test(s[at + 1] || '')) { at++; n = { k: 'mem', o: n, p: word() }; }
        else if (take('[')) { n = { k: 'idx', o: n, i: cond() }; need(']'); } else return n;
      }
    }
    function args(end) { var out = []; if (take(end)) return out; do out.push(cond()); while (take(',')); need(end); return out; }
    function prim() {
      space(); var c = s[at];
      if (c == null) bad();
      if (c === '(') { at++; var n = cond(); need(')'); return n; }
      if (c === '[') { at++; return { k: 'list', a: args(']') }; }
      if (c === "'" || c === '"') { var e = s.indexOf(c, at + 1); if (e < 0) bad(); var v = s.slice(at + 1, e); at = e + 1; return { k: 'str', v: v }; }
      if (/[0-9]/.test(c)) { var m = /^[0-9.]+/.exec(s.slice(at)); at += m[0].length; return { k: 'num', v: m[0] }; }
      var w = word();
      if (w === 'true' || w === 'false' || w === 'null') return { k: 'const', v: w };
      space();
      if (s[at] === '(') { at++; return { k: 'fn', n: w, a: args(')') }; }
      return { k: 'name', n: w };
    }
    var out = cond(); space(); if (at < s.length) bad(); return out;
  }
  function read(s) { s = s == null ? '' : String(s); if (!s.trim()) return { k: 'str', v: '' }; try { return parse(s); } catch (e) { return { k: 'raw', s: s }; } }
  var LEVEL = { '||': 1, '&&': 2, '==': 3, '!=': 3, '<=': 3, '>=': 3, '<': 3, '>': 3, '+': 4, '-': 4, '*': 5, '/': 5, '%': 5 };
  function level(n) { return n.k === 'if' ? 0 : n.k === 'bin' ? LEVEL[n.op] : n.k === 'not' || n.k === 'neg' || n.k === 'num' && n.v[0] === '-' ? 6 : n.k === 'raw' ? 0 : n.k === 'str' && n.v.indexOf("'") >= 0 && n.v.indexOf('"') >= 0 ? 4 : 8; }
  function write(n, min) {
    var s = put(n);
    return level(n) < (min || 0) ? '(' + s + ')' : s;
  }
  function put(n) {
    switch (n.k) {
      case 'num': return n.v;
      case 'str': return n.v.indexOf("'") < 0 ? "'" + n.v + "'" : n.v.indexOf('"') < 0 ? '"' + n.v + '"' : n.v.split("'").map(function (x) { return "'" + x + "'"; }).join(' + "\'" + ');
      case 'const': return n.v;
      case 'name': return n.n;
      case 'mem': return write(n.o, 7) + '.' + n.p;
      case 'idx': return write(n.o, 7) + '[' + write(n.i) + ']';
      case 'fn': return n.n + '(' + n.a.map(function (a) { return write(a); }).join(', ') + ')';
      case 'list': return '[' + n.a.map(function (a) { return write(a); }).join(', ') + ']';
      case 'not': return '!' + write(n.a, 6);
      case 'neg': return '-' + write(n.a, 6);
      case 'if': return write(n.c, 1) + ' ? ' + write(n.a) + ' : ' + write(n.b);
      case 'bin': var l = LEVEL[n.op]; return write(n.a, l === 3 ? 4 : l) + ' ' + n.op + ' ' + write(n.b, l + 1);
      default: return n.s.trim() || "''";
    }
  }
  if (typeof window !== 'undefined') root.__formula = { read: read, write: write };

  // ================================================================== what blocks exist
  var CATS = [['ev', 'bolt', t('Start')], ['say', 'chat', t('Messages')], ['pl', 'person', t('Players')], ['ec', 'redeem', t('Items and money')], ['wo', 'public', t('World')], ['ct', 'account_tree', t('Control')], ['va', 'sensors', t('Values')],
    ['ma', 'calculate', t('Maths and texts')], ['li', 'format_list_bulleted', t('Lists and places')], ['dt', 'database', t('Memory')], ['my', 'extension', t('My blocks')], ['mo', 'tune', t('Settings')]];

  /* A field is "key:type:hint". Types: e formula, b yes/no formula, t text, w word with a choice, n own name, p place to store something, d steps, i items. */
  var FOR = 'for:e:player', S = {};
  function step(kind, cat, label, fields, more, tpl) { S[kind] = { cat: cat, label: label, fields: fields.map(field), more: (more || []).map(field), tpl: tpl }; }
  function field(x) { var p = x.split(':'); return { key: p[0], type: p[1], hint: p[2] || '' }; }
  var OPT = { 'for': t('for whom'), seconds: t('seconds'), level: t('level'), volume: t('volume'), pitch: t('pitch'), subtitle: t('small text below'), warmup: t('seconds to stand still'), warmupText: t('text before it'), movedText: t('text after moving'), who: t('for whom'), min: t('at least this far'),
    world: t('world'), footer: t('text below'), rows: t('rows'), node: t('only with the right'), as: t('counter'), 'with': t('with'), name: t('name'), forward: t('forward'), slot: t('where'), count: t('amount'), spread: t('spread'), motion: t('speed'), at: t('at'), color: t('colour'), progress: t('percent'),
    harm: t('hurts'), breaks: t('breaks blocks'), into: t('answer into'), by: t('by'), 'else': t('otherwise'), aliases: t('other names'), about: t('description'), cooldown: t('pause in seconds'), permission: t('right'), console: t('also in the console'), repeat: t('one command for each'), when: t('only if'), close: t('close the menu'),
    lore: t('small text'), sub: t('second line'), empty: t('text when empty'), each: t('one button for each'), icon: t('picture'), days: t('days'), suffix: t('text after the name'), order: t('position in the player list'), value: t('value of an own skin'), signature: t('its signature'), animation: t('movement') };

  step('tell', 'say', t('say {0}'), ['tell:t:l'], [FOR], { tell: '&aHello &f{player.name}&a!' });
  step('broadcast', 'say', t('say to everyone {0}'), ['broadcast:t:l'], ['node:n:right'], { broadcast: '&eHello everyone!' });
  step('title', 'say', t('show big {0}'), ['title:t'], ['subtitle:t', 'seconds:e:num', FOR], { title: '&6&lHello!' });
  step('actionbar', 'say', t('show above the hotbar {0}'), ['actionbar:t'], [FOR], { actionbar: '&eHello!' });
  step('sound', 'say', t('play the sound {0}'), ['sound:w:sound'], ['volume:e:num', 'pitch:e:num', FOR], { sound: 'entity.player.levelup' });
  step('bossbar', 'say', t('bar at the top {0}'), ['bossbar:t:off'], ['color:w:color', 'progress:e:num', FOR], { bossbar: '&dHello', color: 'purple', progress: '100' });
  step('sidebar', 'say', t('board at the side {0} with the lines {1}'), ['sidebar:t:off', 'lines:e:list'], ['animation:w:animation', FOR], { sidebar: '&6&lServer', lines: "['&fPlayers: ' + server.online]" });
  step('tablist', 'say', t('player list with the text above {0}'), ['tablist:t:l'], ['footer:t:l', FOR], { tablist: '&6&lMy server', footer: '&7Have fun!' });
  step('tabname', 'say', t('name in the player list {0}'), ['tabname:t'], [FOR], { tabname: '&a{player.name}' });
  step('nametag', 'say', t('text before the name {0}'), ['nametag:t:off'], ['suffix:t', 'order:e:num', FOR], { nametag: '&6[VIP] ' });
  step('message', 'say', t('change the message to {0}'), ['message:t'], [], { message: '&a+ &f{player.name}' });
  step('format', 'say', t('chat looks like {0}'), ['format:t'], [], { format: '&7{player.name} &8» &f{message}' });
  step('fail', 'say', t('say {0} and stop'), ['fail:t:l'], [FOR], { fail: '&cThis does not work here.' });
  step('discord', 'say', t('write {0} to Discord {1}'), ['discord:t:l', 'to:e:webhook'], ['name:t'], { discord: '{player.name}', to: "''" });
  step('log', 'say', t('write to the log {0}'), ['log:t'], [], { log: 'x = {player.x}' });

  step('teleport', 'pl', t('teleport to {0}'), ['teleport:e:place'], ['warmup:e:num', 'warmupText:t', 'movedText:t', 'who:e:player'], { teleport: "place('world', 0, 80, 0)" });
  step('spread', 'pl', t('teleport to a random place up to {0} blocks away'), ['spread:e:num'], ['min:e:num', 'world:e:world', FOR], { spread: '3000', min: '200' });
  step('heal', 'pl', t('heal {0}'), ['heal:b:on'], [FOR], { heal: 'true' });
  step('feed', 'pl', t('fill up the hunger {0}'), ['feed:b:on'], [FOR], { feed: 'true' });
  step('health', 'pl', t('set the health to {0}'), ['health:e:num'], [FOR], { health: '20' });
  step('food', 'pl', t('set the food to {0}'), ['food:e:num'], [FOR], { food: '20' });
  step('hurt', 'pl', t('hurt by {0}'), ['hurt:e:num'], [FOR], { hurt: '4' });
  step('burn', 'pl', t('let burn for {0} seconds'), ['burn:e:num'], [FOR], { burn: '3' });
  step('push', 'pl', t('throw up by {0}'), ['push:e:num'], ['forward:e:num', FOR], { push: '1', forward: '0.5' });
  step('effect', 'pl', t('give the effect {0}'), ['effect:w:effect'], ['seconds:e:num', 'level:e:num', FOR], { effect: 'speed', seconds: '30', level: '1' });
  step('xp', 'pl', t('give {0} experience'), ['xp:e:num'], [FOR], { xp: '50' });
  step('levels', 'pl', t('set the level to {0}'), ['levels:e:num'], [FOR], { levels: '10' });
  step('fly', 'pl', t('flying {0}'), ['fly:b'], [FOR], { fly: '!player.canfly' });
  step('god', 'pl', t('no damage {0}'), ['god:b'], [FOR], { god: '!player.god' });
  step('vanish', 'pl', t('invisible {0}'), ['vanish:b'], [FOR], { vanish: '!player.vanished' });
  step('freeze', 'pl', t('cannot move {0}'), ['freeze:b'], [FOR], { freeze: 'true' });
  step('speed', 'pl', t('set the speed to {0}'), ['speed:e:num'], [FOR], { speed: '3' });
  step('mode', 'pl', t('game mode {0}'), ['mode:w:mode'], [FOR], { mode: 'adventure' });
  step('respawnpoint', 'pl', t('set the respawn point to {0}'), ['respawnpoint:e:place'], [FOR], { respawnpoint: 'player.place' });
  step('perform', 'pl', t('the player runs the command {0}'), ['perform:t:cmd'], [FOR], { perform: 'spawn' });
  step('nick', 'pl', t('appear with the name {0}'), ['nick:t:off'], [FOR], { nick: '&dFoxy' });
  step('skin', 'pl', t('appear with the skin of {0}'), ['skin:t:off', 'else:d'], ['value:e', 'signature:e', FOR], { skin: 'Notch', 'else': [{ tell: '&cThere is no such account.' }] });
  step('rank', 'pl', t('give the rank {0}'), ['rank:t'], ['days:e:num', FOR], { rank: 'vip' });
  step('unrank', 'pl', t('take away the rank {0}'), ['unrank:t'], [FOR], { unrank: 'vip' });
  step('dash', 'pl', t('do in Dash {0}'), ['dash:t'], [], { dash: 'maintenance toggle' });
  step('kick', 'pl', t('kick with the text {0}'), ['kick:t:l'], [FOR], { kick: '&cSee you soon!' });

  step('give', 'ec', t('give {0}'), ['give:i'], [FOR], { give: "'bread 5'" });
  step('take', 'ec', t('take {0}'), ['take:i', 'else:d'], [FOR], { take: "'diamond 1'", 'else': [{ tell: '&cYou need a diamond.' }] });
  step('equip', 'ec', t('put on {0}'), ['equip:i'], ['slot:e:slot', FOR], { equip: "'iron_helmet'", slot: "'head'" });
  step('clearitems', 'ec', t('empty the inventory {0}'), ['clearitems:b:on'], [FOR], { clearitems: 'true' });
  step('earn', 'ec', t('give {0} money'), ['earn:e:num'], [FOR], { earn: '100' });
  step('charge', 'ec', t('take {0} money'), ['charge:e:num', 'else:d'], [FOR], { charge: '50', 'else': [{ tell: '&cThis costs 50. You have {player.balance}.' }] });
  step('menu', 'ec', t('open the menu {0}'), ['menu:t'], ['rows:e:num'], { menu: '&6&lMenu', rows: '3', items: [{ item: "'compass'", name: '&eSpawn', slot: '13', close: true, 'do': [{ perform: 'spawn' }] }] });
  step('open', 'ec', t('open {0}'), ['open:w:open'], [FOR], { open: 'workbench' });

  step('block', 'wo', t('set the block {0} at {1}'), ['block:w:block', 'at:e:place'], [], { block: 'stone', at: 'player.place' });
  step('fill', 'wo', t('fill with {0} from {1} to {2}'), ['fill:w:block', 'from:e:place', 'to:e:place'], [], { fill: 'glass', from: 'offset(player.place, -2, -1, -2)', to: 'offset(player.place, 2, -1, 2)' });
  step('summon', 'wo', t('summon {0} at {1}'), ['summon:w:mob', 'at:e:place'], ['count:e:num', 'name:t'], { summon: 'zombie', at: 'ahead(player.place, 3)' });
  step('drop', 'wo', t('drop {0} at {1}'), ['drop:i', 'at:e:place'], [], { drop: "'diamond 1'", at: 'player.place' });
  step('particle', 'wo', t('show particles {0}'), ['particle:w:particle'], ['at:e:place', 'count:e:num', 'spread:e:num', 'motion:e:num', FOR], { particle: 'heart', count: '10' });
  step('explode', 'wo', t('explosion with the strength {0} at {1}'), ['explode:e:num', 'at:e:place'], ['breaks:b'], { explode: '2', at: 'player.place' });
  step('lightning', 'wo', t('lightning at {0}'), ['lightning:e:place'], ['harm:b'], { lightning: 'player.place' });
  step('weather', 'wo', t('make the weather {0}'), ['weather:w:weather'], ['world:e:world'], { weather: 'clear' });
  step('clock', 'wo', t('make it {0} in the game'), ['clock:w:clock'], ['world:e:world'], { clock: 'day' });
  step('skipnight', 'wo', t('skip the night {0}'), ['skipnight:b:on'], [], { skipnight: true });
  step('command', 'wo', t('console command {0}'), ['command:t:cmd'], [], { command: 'give {player.name} bread 1' });
  step('run', 'wo', t('run the console commands {0}'), ['run:e'], [], { run: "['say Hello']" });

  step('if', 'ct', t('if {0}'), ['if:b', 'then:d', 'else:d'], [], { 'if': 'player.level >= 10', then: [] });
  step('repeat', 'ct', t('repeat {0} times'), ['repeat:e:num', 'do:d'], ['as:n'], { repeat: '3', 'do': [] });
  step('each', 'ct', t('for each {0} in {1}'), ['each:n', 'in:e:list', 'do:d'], [], { each: 'one', 'in': 'online()', 'do': [] });
  step('while', 'ct', t('as long as {0}'), ['while:b', 'do:d'], [], { 'while': 'player.sneaking', 'do': [{ wait: '1' }] });
  step('wait', 'ct', t('wait {0} seconds'), ['wait:e:num'], [], { wait: '1' });
  step('later', 'ct', t('in {0} seconds, without waiting'), ['later:e:num', 'do:d'], [], { later: '10', 'do': [] });
  step('break', 'ct', t('leave the loop {0}'), ['break:b:on'], [], { 'break': true });
  step('next', 'ct', t('go on with the next round {0}'), ['next:b:on'], [], { next: true });
  step('stop', 'ct', t('stop here {0}'), ['stop:b:on'], [], { stop: true });
  step('cancel', 'ct', t('do not let it happen {0}'), ['cancel:b:on'], [], { cancel: true });
  step('send', 'ct', t('send the signal {0}'), ['send:n:signal'], ['with:e'], { send: 'go' });

  step('let', 'dt', t('remember {0} = {1}'), ['let:n', 'be:e'], [], { let: 'number', be: '1' });
  step('set', 'dt', t('set {0} to {1}'), ['set:p', 'to:e'], [], { set: 'data.player.points', to: '0' });
  step('add', 'dt', t('change {0} by {1}'), ['add:p', 'by:e:num'], [], { add: 'data.player.points', by: '1' });
  step('remove', 'dt', t('forget {0}'), ['remove:p'], [], { remove: 'data.player.points' });
  step('call', 'my', t('do my block {0}'), [], ['into:n'], null);
  step('answer', 'my', t('answer with {0}'), ['answer:e'], [], { answer: 'true' });

  var NEW_EVENTS = {
    join: ['login', t('a player joins'), ['first']], quit: ['logout', t('a player leaves'), []], chat: ['chat', t('a player writes in the chat'), ['message']], typed: ['keyboard', t('a player types any command'), ['command', 'text']],
    death: ['skull', t('a player dies'), ['place', 'killer', 'text']], respawn: ['restart_alt', t('a player respawns'), ['bed']], kill: ['swords', t('a player defeats something'), ['type', 'name', 'player', 'place']], attack: ['sports_martial_arts', t('a player hits something'), ['type', 'name', 'player', 'place']],
    hurt: ['heart_broken', t('a player gets hurt'), ['amount', 'cause', 'type', 'player']], 'break': ['construction', t('a player breaks a block'), ['block', 'place', 'item']], place: ['deployed_code', t('a player places a block'), ['block', 'place']],
    click: ['touch_app', t('a player right-clicks'), ['block', 'item', 'place']], talk: ['pets', t('a player clicks on a creature'), ['type', 'name', 'player', 'place']], eat: ['restaurant', t('a player eats or drinks'), ['item']], craft: ['handyman', t('a player crafts'), ['item', 'amount']],
    pickup: ['back_hand', t('a player picks something up'), ['item', 'amount']], drop: ['file_download', t('a player throws something away'), ['item', 'amount']], fish: ['phishing', t('a player catches something'), ['item', 'amount']], advancement: ['trophy', t('a player gets an advancement'), ['title', 'id']],
    level: ['trending_up', t('the level of a player changes'), ['from', 'to']], world: ['travel_explore', t('a player changes the world'), ['from', 'to']], teleport: ['near_me', t('a player is teleported'), ['from', 'to']], bed: ['bed', t('a player goes to bed'), []],
    sneak: ['keyboard_arrow_down', t('a player sneaks or stops'), ['sneaking']], sprint: ['directions_run', t('a player sprints or stops'), ['on']], swim: ['pool', t('a player swims or stops'), ['on']], glide: ['paragliding', t('a player glides or stops'), ['on']],
    enter: ['door_open', t('a player enters the area'), []], leave: ['door_front', t('a player leaves the area'), []], day: ['light_mode', t('the day begins'), []], night: ['dark_mode', t('the night begins'), []],
    start: ['play_circle', t('the module is switched on'), []], stop: ['stop_circle', t('the module is switched off'), []], signal: ['cell_tower', t('the signal arrives'), ['value']]
  };
  var EV = { first: t('for the first time'), message: t('message'), command: t('command'), text: t('text'), place: t('place'), killer: t('winner'), bed: t('at the bed'), type: t('kind'), name: t('name'), player: t('other player'), amount: t('amount'), cause: t('reason'), block: t('block'), item: t('item'),
    title: t('title'), id: t('id'), from: t('before'), to: t('afterwards'), sneaking: t('sneaks'), on: t('starts'), value: t('value') };
  var P = { name: t('name'), place: t('place'), world: t('world'), x: 'x', y: 'y', z: 'z', health: t('health'), maxhealth: t('most health'), food: t('food'), level: t('level'), exp: t('experience in percent'), mode: t('game mode'), item: t('item in the hand'), itemname: t('name of the item in the hand'), itemamount: t('amount in the hand'),
    offhand: t('item in the other hand'), freeslots: t('free places in the inventory'), below: t('block below'), target: t('block in view'), targetplace: t('place in view'), biome: t('biome'), money: t('money'), balance: t('money as text'), playtime: t('seconds played'), kills: t('defeated players'), mobkills: t('defeated creatures'),
    deaths: t('deaths'), ping: t('ping'), idle: t('seconds without moving'), language: t('language'), id: t('id'), op: t('is an operator'), sneaking: t('is sneaking'), sprinting: t('is sprinting'), swimming: t('is swimming'), gliding: t('is gliding'), flying: t('is flying'), canfly: t('may fly'), burning: t('is burning'), wet: t('is in water'),
    ground: t('is on the ground'), riding: t('is riding'), sleeping: t('is sleeping'), vanished: t('is invisible'), frozen: t('cannot move'), god: t('takes no damage') };
  var PB = ['op', 'sneaking', 'sprinting', 'swimming', 'gliding', 'flying', 'canfly', 'burning', 'wet', 'ground', 'riding', 'sleeping', 'vanished', 'frozen', 'god'];
  var SV = { online: t('players online'), max: t('player limit'), tps: 'TPS', time: t('time in the game'), night: t('is it night'), weather: t('weather'), world: t('main world'), worlds: t('all worlds'), bank: t('is there money') };

  /* label, category, hints of the values, y: answers yes or no */
  var F = {
    online: [t('all players online'), 'va', []], player: [t('player with the name {0}'), 'va', ['str']], can: [t('{0} has the right {1}'), 'va', ['player', 'right'], 'y'], carries: [t('how many {1} has {0}'), 'va', ['player', 'item']], inventory: [t('all items of {0}'), 'va', ['player']],
    money: [t('money of {0}'), 'va', ['player']], price: [t('{0} as money'), 'va', ['num']], ranks: [t('all ranks'), 'va', []], hasrank: [t('{0} has the rank {1}'), 'va', ['player', 'text']], mayrank: [t('{0} may give the rank {1}'), 'va', ['player', 'text']], richest: [t('the {0} richest players'), 'va', ['num']], command: [t('may players use the command {0}'), 'va', ['str'], 'y'], block: [t('block at {0}'), 'va', ['place']], biome: [t('biome at {0}'), 'va', ['place']], surface: [t('ground at {0}'), 'va', ['place']],
    mobs: [t('creatures at {0} up to {1} blocks'), 'va', ['place', 'num', 'mob']], near: [t('players at {0} up to {1} blocks'), 'va', ['place', 'num']], now: [t('seconds since 1970'), 'va', []], date: [t('date of {0} as {1}'), 'va', ['', 'str']],
    random: [t('random number from {0} to {1}'), 'ma', ['num', 'num']], round: [t('{0} rounded to {1} digits'), 'ma', ['num', 'num']], floor: [t('{0} rounded down'), 'ma', ['num']], ceil: [t('{0} rounded up'), 'ma', ['num']], min: [t('the smaller of {0} and {1}'), 'ma', ['num', 'num']], max: [t('the larger of {0} and {1}'), 'ma', ['num', 'num']],
    abs: [t('{0} without the sign'), 'ma', ['num']], sqrt: [t('square root of {0}'), 'ma', ['num']], power: [t('{0} to the power of {1}'), 'ma', ['num', 'num']], sin: [t('sine of {0} degrees'), 'ma', ['num']], cos: [t('cosine of {0} degrees'), 'ma', ['num']], number: [t('{0} as a number'), 'ma', ['']], isnumber: [t('{0} is a number'), 'ma', [''], 'y'],
    text: [t('{0} as a text'), 'ma', ['']], contains: [t('{0} contains {1}'), 'ma', ['str', 'str'], 'y'], starts: [t('{0} starts with {1}'), 'ma', ['str', 'str'], 'y'], ends: [t('{0} ends with {1}'), 'ma', ['str', 'str'], 'y'], lower: [t('{0} in small letters'), 'ma', ['str']], upper: [t('{0} in capital letters'), 'ma', ['str']], title: [t('{0} as a heading'), 'ma', ['str']],
    trim: [t('{0} without spaces around it'), 'ma', ['str']], replace: [t('in {0} replace {1} with {2}'), 'ma', ['str', 'str', 'str']], slice: [t('part of {0} from {1} to {2}'), 'ma', ['str', 'num', 'num']], times: [t('{0} written {1} times'), 'ma', ['str', 'num']], bar: [t('bar for {0} of {1}, {2} long'), 'ma', ['num', 'num', 'num']], commas: [t('{0} with commas'), 'ma', ['num']],
    'short': [t('{0} in short, such as 1.2k'), 'ma', ['num']], time: [t('{0} seconds as a time'), 'ma', ['num']], color: [t('{0} with colours'), 'ma', ['str']], plain: [t('{0} without colours'), 'ma', ['str']], either: [t('{0}, or if empty {1}'), 'ma', ['', '']], id: [t('{0} as a short name'), 'ma', ['str']],
    count: [t('how many are in {0}'), 'li', ['list']], has: [t('{0} has the entry {1}'), 'li', ['list', ''], 'y'], first: [t('first of {0}'), 'li', ['list']], last: [t('last of {0}'), 'li', ['list']], pick: [t('any one of {0}'), 'li', ['list']], luck: [t('one of {0}, how often: {1}'), 'li', ['list', 'str']], plus: [t('{0} and also {1}'), 'li', ['list', '']], without: [t('{0} without {1}'), 'li', ['list', '']],
    find: [t('position in {0} of {1}'), 'li', ['list', '']], range: [t('all numbers from {0} to {1}'), 'li', ['num', 'num']], reverse: [t('{0} backwards'), 'li', ['list']], shuffle: [t('{0} mixed'), 'li', ['list']], unique: [t('{0} without repeats'), 'li', ['list']], part: [t('from {0} skip {1} and take {2}'), 'li', ['list', 'num', 'num']],
    sort: [t('{0} sorted by {1}'), 'li', ['list', 'str']], where: [t('entries of {0} where {1} is {2}'), 'li', ['list', 'str', '']], top: [t('the best in {0} by {1}, number {2}'), 'li', ['list', 'str', 'num']], sum: [t('all of {0} added up'), 'li', ['list', 'str']], average: [t('average of {0}'), 'li', ['list', 'str']], join: [t('{0} as a text with {1} between'), 'li', ['list', 'str']],
    split: [t('{0} split at {1}'), 'li', ['str', 'str']], keys: [t('names in {0}'), 'li', ['']], values: [t('values in {0}'), 'li', ['']], entries: [t('names and values in {0}'), 'li', ['']], nested: [t('everything below {1} in {0}'), 'li', ['', 'str']], map: [t('record'), 'li', []],
    place: [t('place in {0} at x {1} y {2} z {3}'), 'li', ['world', 'num', 'num', 'num']], offset: [t('{0} moved by x {1} y {2} z {3}'), 'li', ['place', 'num', 'num', 'num']], ahead: [t('{0} and {1} blocks ahead'), 'li', ['place', 'num']], center: [t('middle of the block at {0}'), 'li', ['place']], distance: [t('distance from {0} to {1}'), 'li', ['place', 'place']],
    area: [t('area from {0} to {1}'), 'li', ['place', 'place']], around: [t('area around {0} up to {1} blocks'), 'li', ['place', 'num']], inside: [t('{0} is inside {1}'), 'li', ['place', 'area'], 'y'], dataof: [t('saved for {0}'), 'dt', ['player']], sessionof: [t('remembered for {0}'), 'dt', ['player']]
  };
  /* The formulas offered in the list, by category. */
  var OFFER = {
    va: ['player.name', 'player.health', 'player.item', 'player.place', 'player.below', 'player.target', 'player.sneaking', 'player.op', 'server.online', 'server.night', 'event.block', 'online()', "player('Alex')", "player('Alex').health", "carries(player, 'diamond')", "can(player, 'use')", 'money(player)', 'price(100)', 'block(player.place)', 'biome(player.place)', 'surface(player.place)',
      "mobs(player.place, 10, 'zombie')", 'near(player.place, 10)', 'inventory(player)', 'richest(10)', "command('spawn')", 'now()', "date(now(), 'HH:mm')"],
    ct: ['player.op && player.sneaking', 'player.op || player.sneaking', '!player.op', "player.op ? 'a' : 'b'", 'true'],
    ma: ['1 + 1', 'player.level >= 10', "player.world == 'world'", 'random(1, 100)', 'random(1, 100) <= 50', 'round(1.234, 1)', 'floor(1.5)', 'ceil(1.5)', 'min(1, 2)', 'max(1, 2)', 'abs(-1)', 'sqrt(9)', 'power(2, 3)', 'sin(90)', 'cos(90)', "'a' + 'b'", "contains('abc', 'b')", "starts('abc', 'a')", "ends('abc', 'c')", "upper('abc')", "lower('ABC')", "title('iron_sword')",
      "replace('abc', 'b', 'x')", "slice('abc', 0, 2)", "trim(' a ')", "times('-', 10)", 'bar(5, 10, 10)', 'commas(12345)', 'short(12345)', 'time(90)', 'number(\'5\')', 'text(5)', "isnumber('5')", "either('', 'x')", "color('&a')", "plain('&a')", "id('My name')"],
    li: ["['a', 'b', 'c']", "count(['a'])", "pick(['a', 'b'])", "first(['a'])", "last(['a'])", "['a', 'b'][0]", "has(['a'], 'a')", "plus(['a'], 'b')", "without(['a', 'b'], 'b')", "find(['a'], 'a')", 'range(1, 10)', "shuffle(['a', 'b'])", "reverse(['a', 'b'])", "unique(['a'])", "part(['a'], 0, 10)", "sort(online(), 'name')", "where(online(), 'sneaking')", "where(online(), 'world', 'world')",
      "top(data.all, 'data.points', 10)", 'sum([1, 2])', 'average([1, 2])', "luck(settings.prizes, 'luck')", "join(['a', 'b'], ', ')", "split('a,b', ',')", "map('name', 'value')", 'keys(data.server)', 'values(data.server)', 'entries(data.server)', "nested(data.all, 'data')", "place('world', 0, 80, 0)", 'offset(player.place, 0, 1, 0)', 'ahead(player.place, 5)', 'center(player.place)',
      "distance(player.place, place('world', 0, 80, 0))", 'around(player.place, 10)', 'area(player.place, offset(player.place, 5, 5, 5))', 'inside(player.place, around(player.place, 10))'],
    dt: ['data.player.points', 'data.server.points', 'session.player.points', 'session.server.points', 'data.server.points[player.name]', 'dataof(player).points', 'sessionof(player).points', 'data.all']
  };

  var WORDS = {
    mode: ['survival', 'creative', 'adventure', 'spectator'], weather: ['clear', 'rain', 'thunder'], clock: ['day', 'noon', 'night', 'midnight', '06:00', '18:00'], color: ['pink', 'blue', 'red', 'green', 'yellow', 'purple', 'white'], animation: ['none', 'wave', 'rainbow', 'blink', 'type'], open: ['workbench', 'enderchest', 'trash'], slot: ['hand', 'offhand', 'head', 'chest', 'legs', 'feet'],
    effect: 'speed slowness haste mining_fatigue strength instant_health instant_damage jump_boost nausea regeneration resistance fire_resistance water_breathing invisibility blindness night_vision hunger weakness poison wither health_boost absorption saturation glowing levitation luck unluck slow_falling conduit_power dolphins_grace darkness'.split(' '),
    mob: 'zombie skeleton creeper spider cave_spider enderman witch slime magma_cube blaze ghast phantom drowned husk stray pillager vindicator evoker ravager wither_skeleton piglin piglin_brute hoglin zoglin silverfish endermite guardian elder_guardian shulker vex wither warden iron_golem snow_golem villager wandering_trader cow pig sheep chicken horse donkey llama wolf cat fox rabbit bee parrot panda polar_bear turtle dolphin squid glow_squid axolotl goat frog allay camel sniffer armadillo bat cod salmon tropical_fish pufferfish armor_stand firework_rocket tnt experience_orb minecart oak_boat'.split(' '),
    particle: 'heart flame soul_fire_flame smoke large_smoke campfire_cosy_smoke cloud crit enchanted_hit happy_villager angry_villager note portal reverse_portal end_rod firework totem_of_undying dragon_breath witch enchant explosion explosion_emitter lava dripping_water dripping_lava splash bubble snowflake cherry_leaves glow electric_spark wax_on wax_off dust sculk_soul spit squid_ink'.split(' '),
    world: T.worlds.length ? T.worlds : ['world']
  };
  var KNOWN = { block: 'block', item: 'block', target: 'block', below: 'block', offhand: 'block', type: 'mob', world: 'world', mode: 'mode', weather: 'weather' };

  // ================================================================== the module and its history
  var LISTS = ['commands', 'events', 'timers', 'blocks', 'lists'], doc = null, isNew = true, dirty = false, hist = [], histAt = -1, turn = 0, selected = null, lastSlot = null, KEY = 'dash-studio-draft', saved = null;
  function note() { if (!doc['//'] || typeof doc['//'] !== 'object') doc['//'] = {}; var n = doc['//']; if (!n.studio) { delete n.builder; delete n.model; n.studio = 1; } n.at = n.at || {}; n.loose = n.loose || []; return n; }
  function list(name) { if (!Array.isArray(doc[name])) doc[name] = []; return doc[name]; }
  function spot(name, i) { var a = note().at; a[name] = a[name] || []; return a[name][i]; }
  function setSpot(name, i, x, y) { spot(name, i); note().at[name][i] = [Math.round(x), Math.round(y)]; }
  function snapshot() { var s = JSON.stringify(doc); if (hist[histAt] === s) return false; hist = hist.slice(Math.max(0, histAt - 98), histAt + 1); hist.push(s); histAt = hist.length - 1; return true; }
  /** After every change. {@code quiet}: the page already shows it. */
  function changed(quiet) {
    turn++; if (!quiet) lastSlot = null;
    if (snapshot()) { dirty = true; if (isNew) { try { localStorage.setItem(KEY, JSON.stringify(doc)); } catch (e) { /* private window */ } } checkSoon(); }
    if (!quiet) drawAll(); else { if (trails) TR.draw(true); bar(); }
  }
  function travel(by) { if (histAt + by < 0 || histAt + by >= hist.length) return; histAt += by; doc = JSON.parse(hist[histAt]); dirty = true; selected = null; lastSlot = null; drawAll(); checkSoon(); }
  /** All names used below data.player and so on, and the ones the author made. */
  function stored(scope) {
    var out = {}, re = new RegExp('\\b' + scope.replace('.', '\\.') + '\\.([A-Za-z_][A-Za-z0-9_]*)', 'g'), m, s = JSON.stringify(doc);
    while ((m = re.exec(s))) out[m[1]] = 1;
    ((note().vars || {})[scope] || []).forEach(function (n) { out[n] = 1; });
    return Object.keys(out).sort();
  }
  function named(steps, out) {
    (steps || []).forEach(function (s) {
      ['let', 'each', 'as', 'into'].forEach(function (k) { if (typeof s[k] === 'string') out[s[k]] = 1; });
      ['do', 'then', 'else'].forEach(function (k) { if (Array.isArray(s[k])) named(s[k], out); });
      if (Array.isArray(s.items)) { out.click = 1; s.items.forEach(function (i) { if (i.each) out[i.each] = 1; named(i['do'], out); }); }
    });
    return out;
  }
  /** The own names a script knows. */
  function locals(name, item) {
    var out = {};
    if (name === 'commands') { (item.args || []).forEach(function (a) { out[a.name] = 1; }); if (item.repeat != null) out.item = 1; }
    if (name === 'blocks') (item.args || []).forEach(function (a) { out[a] = 1; });
    if (name === 'lists') { out[item.as || 'row'] = 1; (item.buttons || []).forEach(function (b) { named(b['do'], out); }); }
    return Object.keys(named(item['do'], out));
  }
  var scopeNow = { names: [], event: null };

  // ================================================================== drawing values
  function select(options, value, act, cls) {
    var s = h('select.sl' + (cls || ''), { 'data-dash-select-ready': '1', onchange: function () { act(s.value); } });
    if (options.every(function (o) { return o[0] !== value; })) options = [[value, value]].concat(options);
    options.forEach(function (o) { s.append(h('option', { value: o[0], text: o[1] })); });
    s.value = value; fitSelect(s); return s;
  }
  var pen = document.createElement('canvas').getContext('2d');
  function fitSelect(s) { var o = s.selectedOptions[0]; pen.font = '600 13px ' + getComputedStyle(stage).fontFamily; s.style.width = Math.min(280, Math.ceil(pen.measureText(o ? o.textContent : '').width) + 32) + 'px'; }
  function wide(input) { input.style.width = Math.max(2, Math.min(34, input.value.length || (input.placeholder || '').length)) + 1.6 + 'ch'; }
  function parts(label, make) { return label.split(/(\{\d\})/).filter(function (x) { return x; }).map(function (x) { var m = /^\{(\d)\}$/.exec(x); return m ? make(+m[1]) : x.trim() ? h('span.w', { text: x.trim() }) : null; }).filter(Boolean); }
  function isYes(n) { return n.k === 'not' || n.k === 'bin' && LEVEL[n.op] <= 3 || n.k === 'const' && n.v !== 'null' || n.k === 'fn' && F[n.n] && F[n.n][3] === 'y' || n.k === 'mem' && (PB.indexOf(n.p) >= 0 || n.o.k === 'name' && (n.o.n === 'event' && /^(first|bed|sneaking|on)$/.test(n.p) || n.o.n === 'server' && /^(night|bank)$/.test(n.p))); }
  function catOf(n) {
    if (n.k === 'fn') return F[n.n] ? F[n.n][1] : 'my';
    if (n.k === 'list' || n.k === 'idx') return n.k === 'idx' && where(n) ? 'dt' : 'li';
    if (n.k === 'name') return /^(player|server|event|module)$/.test(n.n) ? 'va' : n.n === 'settings' || n.n === 'texts' ? 'mo' : 'dt';
    if (n.k === 'mem') { var r = n; while (r.o) r = r.o; return r.k === 'name' ? /^(data|session)$/.test(r.n) ? 'dt' : r.n === 'settings' || r.n === 'texts' ? 'mo' : 'va' : r.k === 'fn' && F[r.n] ? F[r.n][1] : 'va'; }
    return n.k === 'if' || n.k === 'not' || n.k === 'bin' && LEVEL[n.op] < 3 ? 'ct' : 'ma';
  }
  /** "data.player" when the node is a stored value right below it. */
  function where(n) { return n.k === 'mem' && n.o.k === 'mem' && n.o.o.k === 'name' && (n.o.o.n === 'data' || n.o.o.n === 'session') && /^(player|server)$/.test(n.o.p) ? n.o.o.n + '.' + n.o.p : ''; }
  function emptyFor(hint) { return hint === 'b' ? { k: 'const', v: 'true' } : hint === 'num' ? { k: 'num', v: '0' } : { k: 'str', v: '' }; }

  /** One value. put(node) replaces it in the formula, save() writes the formula after a change inside. */
  function value(n, put, save, hint) {
    var el, kids = [];
    function kid(node, key, i, kh) { return value(node, function (x) { if (i == null) n[key] = x; else n[key][i] = x; save(); }, save, kh); }
    if (n.k === 'str' || n.k === 'num') {
      var input = h('input.li' + (n.k === 'num' || hint === 'num' ? '.nu' : ''), { value: n.v, spellcheck: 'false', autocomplete: 'off', placeholder: hint === 'num' ? '0' : hint === 'player' ? t('player') : hint === 'place' ? t('place') : ' ', 'aria-label': t('Value'), inputmode: hint === 'num' ? 'decimal' : null });
      wide(input);
      input.addEventListener('input', function () {
        var v = input.value; wide(input);
        if (/^-?(0|[1-9][0-9]*)(\.[0-9]+)?$/.test(v.trim())) { n.k = 'num'; n.v = v.trim(); } else { n.k = 'str'; n.v = v.replace(/,(?=\d+$)/, hint === 'num' ? '.' : ','); }
        save(true);
      });
      el = h('span.lit', null, input);
      var pick = hint === 'item' ? 'block' : hint;
      if (WORDS[pick] || pick === 'block') el.append(h('button.pk', { type: 'button', title: t('Choose'), 'aria-label': t('Choose'), onclick: function () { choose(pick, n.v, function (v) { put({ k: 'str', v: v }); }); } }, ico('expand_more')));
      if (hint === 'webhook' || hint === 'right') el.append(h('button.pk', { type: 'button', title: t('Choose'), 'aria-label': t('Choose'), onclick: function () { hint === 'webhook' ? pickWebhook(put) : pickRight(put); } }, ico('expand_more')));
      if (hint === 'place' && !n.v) el.append(h('button.pk', { type: 'button', title: t('Choose'), 'aria-label': t('Choose'), onclick: function () { pickPlace(put); } }, ico('place')));
    } else if (n.k === 'const') {
      el = h('span.lit', null, select([['true', t('yes')], ['false', t('no')], ['null', t('nothing')]], n.v, function (v) { n.v = v; save(); }, '.li'));
    } else {
      el = h('span.rp.c-' + catOf(n) + (isYes(n) ? '.yes' : ''));
      if (n.k === 'raw') { var raw = h('input.li.raw', { value: n.s, spellcheck: 'false', 'aria-label': t('Formula'), oninput: function () { n.s = raw.value; wide(raw); save(true); }, onchange: function () { save(); } }); wide(raw); kids = [h('span.w', { text: 'ƒ' }), raw]; }
      else if (n.k === 'bin') {
        var l = LEVEL[n.op], ops = l > 3 ? [['+', '+'], ['-', '−'], ['*', '×'], ['/', '÷'], ['%', t('rest of')]] : l === 3 ? [['==', '='], ['!=', '≠'], ['<', '<'], ['<=', '≤'], ['>', '>'], ['>=', '≥']] : [['&&', t('and')], ['||', t('or')]];
        var side = l === 3 ? KNOWN[n.a.k === 'mem' ? n.a.p : ''] : '', num = l > 3 && n.op !== '+' ? 'num' : l < 3 ? 'b' : '';
        kids = [kid(n.a, 'a', null, num), select(ops, n.op, function (v) { n.op = v; save(); }), kid(n.b, 'b', null, side || num || (l === 3 && n.op.length < 3 && n.op !== '==' && n.op !== '!=' ? 'num' : ''))];
      } else if (n.k === 'not') kids = [h('span.w', { text: t('not') }), kid(n.a, 'a', null, 'b')];
      else if (n.k === 'neg') kids = [h('span.w', { text: '−' }), kid(n.a, 'a', null, 'num')];
      else if (n.k === 'if') kids = parts(t('if {0} then {1} otherwise {2}'), function (i) { return kid([n.c, n.a, n.b][i], ['c', 'a', 'b'][i], null, i ? hint === 'b' ? '' : hint : 'b'); });
      else if (n.k === 'list') { kids = [h('span.w', { text: t('list') })].concat(n.a.map(function (a, i) { return kid(a, 'a', i, ''); })); kids.push(pm(function () { n.a.push({ k: 'str', v: '' }); save(); }, n.a.length ? function () { n.a.pop(); save(); } : null)); }
      else if (n.k === 'fn' && n.n === 'map') { kids = [h('span.w', { text: t('record') })]; n.a.forEach(function (a, i) { kids.push(kid(a, 'a', i, 'str')); if (i % 2 === 0) kids.push(h('span.w', { text: ':' })); }); kids.push(pm(function () { n.a.push({ k: 'str', v: '' }, { k: 'str', v: '' }); save(); }, n.a.length ? function () { n.a.splice(-2); save(); } : null)); }
      else if (n.k === 'fn') {
        var f = F[n.n] || [n.n + ' ' + n.a.map(function (x, i) { return '{' + i + '}'; }).join(' '), '', []], used = {};
        kids = parts(f[0], function (i) { used[i] = 1; return n.a[i] ? kid(n.a[i], 'a', i, f[2][i]) : null; });
        n.a.forEach(function (a, i) { if (!used[i]) kids.push(h('span.w', { text: n.n === 'mobs' ? t('kind') : n.n === 'sum' || n.n === 'average' ? t('of the field') : ',' }), kid(a, 'a', i, f[2][i])); });
      } else if (n.k === 'name') {
        kids = n.n === 'player' ? [ico('person'), h('span.w', { text: t('the player') })] : [scopeNow.names.indexOf(n.n) >= 0 && scopeNow.names.length > 1 ? select(scopeNow.names.map(function (x) { return [x, x]; }), n.n, function (v) { n.n = v; save(); }) : h('span.w', { text: { settings: t('all settings'), server: t('the server'), event: t('everything about it') }[n.n] || n.n })];
      } else if (n.k === 'mem') kids = member(n, kid, save);
      else if (n.k === 'idx') kids = parts(t('{0} entry {1}'), function (i) { return i ? kid(n.i, 'i', null, '') : kid(n.o, 'o', null, 'list'); });
      kids.forEach(function (c) { if (c) el.append(c); });
    }
    el.__val = { node: n, put: put, hint: hint || '' };
    return el;
  }
  function pm(add, del) { return h('span.pm', null, h('button', { type: 'button', 'aria-label': t('Add'), title: t('Add'), onclick: add }, ico('add')), del ? h('button', { type: 'button', 'aria-label': t('Remove'), title: t('Remove'), onclick: del }, ico('remove')) : null); }
  /** Whether this stands for a player, so the list of things known about players fits. */
  function person(o) { return o.k === 'fn' && o.n === 'player' || o.k === 'mem' && (o.p === 'player' || o.p === 'killer') || o.k === 'name' && (scopeNow.people || []).indexOf(o.n) >= 0 || o.k === 'fn' && /^(pick|first|last)$/.test(o.n) && !!o.a[0] && crowd(o.a[0]) || o.k === 'idx' && crowd(o.o); }
  function crowd(n) { return n.k === 'fn' && (/^(online|near)$/.test(n.n) || /^(where|sort|shuffle|without|reverse|part)$/.test(n.n) && !!n.a[0] && crowd(n.a[0])); }
  function people(item, args) {
    var out = (args || []).filter(function (a) { return a && /^(player|account)$/.test(a.type); }).map(function (a) { return a.name; });
    scopeNow = { names: [], event: null, people: out };
    (function go(x) { if (Array.isArray(x)) { x.forEach(go); return; } if (!x || typeof x !== 'object') return; if (typeof x.each === 'string' && x['in'] && crowd(read(x['in']))) out.push(x.each); if (x.let && person(read(x.be))) out.push(x.let); Object.keys(x).forEach(function (k) { go(x[k]); }); })(item);
    return out;
  }
  function pairs(o) { return Object.keys(o).map(function (k) { return [k, o[k]]; }); }
  function member(n, kid, save) {
    function set(v) { n.p = v; save(); }
    var o = n.o, s = where(n);
    if (s) {
      var names = stored(s); if (names.indexOf(n.p) < 0) names.push(n.p);
      return [ico({ 'data.player': 'person', 'data.server': 'dns', 'session.player': 'hourglass_top', 'session.server': 'hourglass_bottom' }[s]),
        select(names.map(function (x) { return [x, x]; }).concat([['+', t('New name …')]]), n.p, function (v) { if (v === '+') ask(t('Name of the value'), '', function (x) { set(x); }); else set(v); }),
        select([['data.player', t('of the player')], ['data.server', t('of the server')], ['session.player', t('of the player, until they leave')], ['session.server', t('of the server, until the restart')]], s, function (v) { v = v.split('.'); o.o.n = v[0]; o.p = v[1]; save(); })];
    }
    if (o.k === 'name' && o.n === 'player') return [ico('person'), select(pairs(P), n.p, set)];
    if (o.k === 'name' && o.n === 'server') return [ico('dns'), select(pairs(SV), n.p, set)];
    if (o.k === 'name' && o.n === 'event') { var may = scopeNow.event ? NEW_EVENTS[scopeNow.event][2] : Object.keys(EV); return [ico('bolt'), select(may.map(function (k) { return [k, EV[k]]; }), n.p, set)]; }
    if (o.k === 'name' && o.n === 'settings') return [ico('tune'), select((doc.settings || []).map(function (x) { return [x.id, x.label || x.id]; }), n.p, set)];
    if (o.k === 'name' && o.n === 'texts') return [ico('translate'), select(Object.keys(doc.texts || {}).map(function (x) { return [x, x]; }), n.p, set)];
    if (o.k === 'name' && o.n === 'data' && n.p === 'all') return [ico('groups'), h('span.w', { text: t('saved for all players') })];
    var free = h('input.li', { value: n.p, spellcheck: 'false', 'aria-label': t('Field'), oninput: function () { if (/^[A-Za-z_][A-Za-z0-9_]*$/.test(free.value)) { n.p = free.value; save(true); } wide(free); } }); wide(free);
    return parts(t('{0} of {1}'), function (i) { return i ? kid(o, 'o', null, '') : P[n.p] && person(o) ? select(pairs(P).slice(), n.p, set) : free; });
  }

  /** A formula in the field of a block. */
  function formula(obj, key, hint) {
    var tree = read(obj[key]);
    function save(quiet) { obj[key] = write(tree); changed(quiet); }
    function draw(n) { return value(n, function (x) { tree = x; save(); }, save, hint); }
    return draw(tree);
  }
  function text(obj, key, hint) {
    var multi = hint === 'l', el = h('button.tx' + (hint === 'cmd' ? '.cmd' : ''), { type: 'button', title: t('Change the text') });
    if (hint === 'cmd') el.append(h('span', { text: '/' + obj[key] }));
    else String(obj[key]).split('\n').forEach(function (l) { el.append(T.mc(l)); });
    el.addEventListener('click', function () {
      dialog(OPT[key] && key !== 'name' ? OPT[key] : t('Text'), function (box, close) {
        var f = h(multi ? 'textarea' : 'input', { rows: 4, value: obj[key], spellcheck: hint === 'cmd' ? 'false' : null, autocomplete: 'off', maxlength: 2000 }), vals = offered();
        f.value = obj[key];
        box.append(h('div.mod-field.wide', null, f)); T.rich(f, { values: vals });
        box.append(h('p.ops-note', { text: hint === 'cmd' ? t('Without the slash. Values stand in braces, for example {player.name}.') : t('Values stand in braces, for example {player.name}. A link is written like [[Click me|/spawn]].') }));
        function done() { obj[key] = hint === 'cmd' ? f.value.replace(/^\/+/, '') : f.value; close(); changed(); }
        f.addEventListener('keydown', function (e) { if (e.key === 'Enter' && (!multi || e.ctrlKey || e.metaKey)) { e.preventDefault(); done(); } });
        box.append(h('div.ops-row.mod-end', null, button('check', t('Done'), done, '.fill'))); setTimeout(function () { f.focus(); f.setSelectionRange(f.value.length, f.value.length); }, 60);
      });
    });
    el.__text = { obj: obj, key: key };
    return el;
  }
  function offered() {
    var out = scopeNow.names.map(function (n) { return [n, n]; }), seen = {};
    ['data.player', 'data.server', 'session.player', 'session.server'].forEach(function (s) { stored(s).forEach(function (n) { out.push([s + '.' + n, n + ' · ' + (/player/.test(s) ? t('of the player') : t('of the server'))]); }); });
    if (scopeNow.event) NEW_EVENTS[scopeNow.event][2].forEach(function (k) { if (k !== 'place') out.push(['event.' + k, EV[k]]); });
    (doc.settings || []).forEach(function (s) { if (s.type !== 'table' && s.type !== 'webhook') out.push(['settings.' + s.id, s.label || s.id]); });
    return out.filter(function (o) { return !seen[o[0]] && (seen[o[0]] = 1); });
  }
  function word(obj, key, hint) {
    var v = String(obj[key]);
    if (/[{}]/.test(v)) return text(obj, key, 'cmd2');
    var el = h('button.wo', { type: 'button', onclick: function () { choose(hint, v, function (x) { obj[key] = x; changed(); }); } }, hint === 'block' ? T.picture(v.replace(/\[.*/, '') || 'stone', 22) : null, h('span', { text: hint === 'sound' ? soundName(v) : T.pretty(v) }), ico('expand_more'));
    el.__text = { obj: obj, key: key };
    return el;
  }
  function soundName(v) { var s = T.SOUNDS.filter(function (x) { return x[0] === v; })[0]; return s ? s[1] : v; }
  function name(obj, key, hint) {
    var i = h('input.li.na', { value: obj[key], maxlength: 32, spellcheck: 'false', autocomplete: 'off', 'aria-label': t('Name') });
    var before = obj[key]; wide(i);
    i.addEventListener('input', function () { wide(i); });
    i.addEventListener('change', function () {
      var v = clean(i.value); if (!v) { i.value = before; return; }
      if (hint !== 'signal' && hint !== 'right') rename(i, before, v);
      obj[key] = v; changed();
    });
    return i;
  }
  function clean(v) { v = v.trim().replace(/\s+(.)/g, function (m, c) { return c.toUpperCase(); }).replace(/[^A-Za-z0-9_]/g, '').replace(/^[^A-Za-z]+/, '').slice(0, 32); return /^(player|settings|texts|data|session|event|server|module|true|false|null)$/.test(v) ? v + '1' : v; }
  /** An own name is changed everywhere in its script. */
  function rename(el, from, to) {
    var sc = el.closest('.sc') || trails && { __item: TR.item() }; if (!sc || !sc.__item) return;
    var seen = {}; (function count(o) { if (Array.isArray(o)) o.forEach(count); else if (o && typeof o === 'object') Object.keys(o).forEach(function (k) { if (/^(let|each|as|into)$/.test(k) && o[k] === from) seen.n = (seen.n || 0) + 1; count(o[k]); }); })(sc.__item['do'] || sc.__item);
    if (seen.n > 1) return; // another block makes the same name
    renameIn(sc.__item, from, to);
  }
  function renameIn(o, from, to) {
    function node(n) { if (!n || typeof n !== 'object') return; if (n.k === 'name' && n.n === from) n.n = to; Object.keys(n).forEach(function (k) { if (typeof n[k] === 'object') Array.isArray(n[k]) ? n[k].forEach(node) : node(n[k]); }); }
    function code(s) { if (!new RegExp('\\b' + from + '\\b').test(s)) return s; var n = read(s); if (n.k === 'raw') return s; node(n); return write(n); }
    function texts(s) { return s.replace(/\{\{|\{([^{}]*)\}/g, function (m, f) { return f == null ? m : '{' + code(f) + '}'; }); }
    (function go(x, kind) {
      if (Array.isArray(x)) { x.forEach(function (y) { go(y, kind); }); return; }
      if (!x || typeof x !== 'object') return;
      var def = null; Object.keys(x).some(function (k) { return (def = S[k]); });
      var types = {}; if (def && kind !== 'item') def.fields.concat(def.more).forEach(function (f) { types[f.key] = f.type; });
      Object.keys(x).forEach(function (k) {
        var v = x[k]; if (k === '//') return;
        if (v && typeof v === 'object') { if (k === 'with') Object.keys(v).forEach(function (a) { v[a] = code(String(v[a])); }); else go(v, k === 'items' ? 'item' : ''); return; }
        if (typeof v !== 'string') return;
        if (k === 'when' || k === 'area' || k === 'cooldown' || k === 'suggest' || k === 'repeat' && !types[k]) x[k] = code(v);
        else if (kind === 'item' || !def) { if (/^(item|slot|in|each)$/.test(k) && !(k === 'each' && kind === 'item')) x[k] = code(v); else if (/^(name|lore|line|sub)$/.test(k)) x[k] = texts(v); }
        else if (/^[ebpi]$/.test(types[k])) x[k] = code(v); else if (/^[tw]$/.test(types[k])) x[k] = texts(v);
      });
    })(o, '');
  }
  function itemsField(obj, key) {
    var n = read(obj[key]), lines = n.k === 'str' ? n.v ? [n.v] : [] : n.k === 'list' && n.a.every(function (a) { return a.k === 'str'; }) ? n.a.map(function (a) { return a.v; }) : null;
    if (!lines) return formula(obj, key, '');
    var el = h('button.wo.its', { type: 'button', title: t('Choose items'), onclick: function () {
      dialog(t('Items'), function (box, close) {
        var f = h('textarea', { value: lines.join('\n') }); f.value = lines.join('\n'); box.append(h('div.mod-field', null, f)); T.items(f);
        box.append(h('div.ops-row.mod-end', null, button('check', t('Done'), function () {
          var l = f.value.split('\n').filter(function (x) { return x.trim(); }).map(function (x) { return write({ k: 'str', v: x }); });
          obj[key] = l.length === 1 ? l[0] : l.length ? '[' + l.join(', ') + ']' : "''"; close(); changed();
        }, '.fill')));
      });
    } });
    lines.slice(0, 5).forEach(function (l) { var i = T.readItem(l); el.append(T.picture(i.id, 22), h('span', { text: (i.n > 1 ? i.n + ' × ' : '') + (lines.length < 3 ? i.name ? i.name.replace(/&./g, '') : T.pretty(i.id) : '') })); });
    if (!lines.length) el.append(h('span', { text: t('Choose items') }));
    if (lines.length > 5) el.append(h('span', { text: '+' + (lines.length - 5) }));
    el.append(ico('expand_more')); el.__val = { node: n, put: function (x) { obj[key] = write(x); changed(); }, hint: '' };
    return el;
  }

  // ---- choosers
  function choose(kind, now, done) {
    if (kind === 'block') { T.pickItem(done); return; }
    var words = kind === 'sound' ? T.SOUNDS : (WORDS[kind] || []).map(function (w) { return [w, kind === 'world' ? w : T.pretty(w)]; });
    dialog(t('Choose'), function (box, close) {
      var q = h('input', { type: 'search', placeholder: t('Search or type a name'), 'aria-label': t('Search'), autocomplete: 'off' }), grid = h('div.st-words');
      function draw() {
        clear(grid); var v = q.value.trim().toLowerCase();
        words.filter(function (w) { return !v || (w[0] + ' ' + w[1]).toLowerCase().indexOf(v) >= 0; }).forEach(function (w) { grid.append(h('button', { type: 'button', 'aria-pressed': String(w[0] === now), text: w[1], onclick: function () { close(); done(w[0]); } })); });
        if (v && !words.some(function (w) { return w[0] === v; })) grid.append(h('button.own', { type: 'button', text: t('Use “{0}”', v), onclick: function () { close(); done(v.replace(/\s+/g, '_')); } }));
      }
      q.addEventListener('input', draw); q.addEventListener('keydown', function (e) { if (e.key === 'Enter' && grid.firstChild) grid.firstChild.click(); });
      box.append(h('label.mod-search', null, ico('search'), q), grid); draw(); setTimeout(function () { q.focus(); }, 60);
    });
  }
  function ask(title, now, done) {
    dialog(title, function (box, close) {
      var i = h('input', { value: now, maxlength: 32, autocomplete: 'off' });
      function ok() { var v = clean(i.value); if (v) { close(); done(v); } }
      i.addEventListener('keydown', function (e) { if (e.key === 'Enter') ok(); });
      box.append(h('div.mod-field', null, i), h('div.ops-row.mod-end', null, button('check', t('Done'), ok, '.fill'))); setTimeout(function () { i.focus(); }, 60);
    });
  }
  function menu(title, options) {
    dialog(title, function (box, close) {
      var g = h('div.mod-choices');
      options.forEach(function (o) { if (o) g.append(h('button', { type: 'button', onclick: function () { close(); o[2](); } }, ico(o[0]), h('span', { text: o[1] }))); });
      box.append(g);
    });
  }
  function pickPlace(put) {
    function use(f) { return function () { put(read(f)); }; }
    menu(t('Which place?'), [['person_pin_circle', t('Where the player is'), use('player.place')], scopeNow.event && NEW_EVENTS[scopeNow.event][2].indexOf('place') >= 0 ? ['bolt', t('Where it happens'), use('event.place')] : null, ['visibility', t('The block the player looks at'), use('player.targetplace')], ['arrow_forward', t('In front of the player'), use('ahead(player.place, 3)')],
      ['pin_drop', t('Fixed numbers'), use("place('" + WORDS.world[0] + "', 0, 80, 0)")], ['bookmark', t('A saved place'), use('data.server.spot')]]);
  }
  function pickWebhook(put) {
    var have = (doc.settings || []).filter(function (s) { return s.type === 'webhook'; });
    menu(t('Which Discord channel?'), have.map(function (s) { return ['forum', s.label, function () { put(read('settings.' + s.id)); }]; }).concat([['add', t('New setting for a channel'), function () {
      list('settings').push({ id: free('channel', doc.settings.map(function (s) { return s.id; })), type: 'webhook', label: t('Discord channel'), 'default': '' }); put(read('settings.' + doc.settings[doc.settings.length - 1].id)); toast(t('Enter the address of the channel on the page of the module.'));
    }]]));
  }
  function pickRight(put) {
    var have = (doc.permissions || []).map(function (p) { return [p.id, p.label]; }).concat((doc.commands || []).filter(function (c) { return !c.permission; }).map(function (c) { return [c.name, '/' + c.name]; }));
    menu(t('Which right?'), have.map(function (p) { return ['key', p[1], function () { put({ k: 'str', v: p[0] }); }]; }).concat([['add', t('New right'), function () { settings('rights'); }]]));
  }
  function free(base, taken) { var n = base, i = 2; while (taken.indexOf(n) >= 0) n = base + i++; return n; }

  // ================================================================== drawing blocks
  function kindOf(s) { for (var k in s) if (S[k]) return k; return null; }
  function drawField(f, obj) {
    if (f.type === 't') return obj[f.key] === false || obj[f.key] == null ? h('span.lit', null, select([['', t('hide')], ['x', t('show')]], '', function () { obj[f.key] = '&fText'; if (f.key === 'sidebar') obj.lines = obj.lines || "['&fText']"; changed(); }, '.li')) : text(obj, f.key, f.hint);
    if (f.type === 'w') return word(obj, f.key, f.hint);
    if (f.type === 'n') return name(obj, f.key, f.hint);
    if (f.type === 'i') return itemsField(obj, f.key);
    if (f.type === 'b' && f.hint === 'on') return obj[f.key] === true || obj[f.key] === 'true' ? null : formula(obj, f.key, 'b');
    return formula(obj, f.key, f.type === 'b' ? 'b' : f.hint);
  }
  function options(more, obj, head, extra) {
    more.forEach(function (f) {
      if (obj[f.key] == null) return;
      var box = h('span.op', null, h('span.w', { text: OPT[f.key] || f.key }), f.type === 'x' ? null : drawField(f, obj), h('button.opx', { type: 'button', 'aria-label': t('Remove'), title: t('Remove'), onclick: function () { delete obj[f.key]; changed(); } }, ico('close')));
      head.append(box);
    });
    var open = more.filter(function (f) { return obj[f.key] == null; });
    if (open.length || extra) head.append(h('button.more', { type: 'button', 'aria-label': t('More options'), title: t('More options'), onclick: function () {
      menu(t('More options'), open.map(function (f) { return ['add', OPT[f.key] || f.key, function () { obj[f.key] = START[f.key] !== undefined ? copy(START[f.key]) : f.type === 'e' ? write(emptyFor(f.hint)) : f.type === 'b' ? 'true' : ''; changed(); }]; }).concat(extra || []));
    } }, ico('add')));
  }
  var START = { 'for': 'online()', who: 'player', seconds: '3', level: '1', volume: '1', pitch: '1', subtitle: '&fText', warmup: '3', warmupText: '&7…', movedText: '&c…', min: '100', world: "'" + WORDS.world[0] + "'", footer: '&7…', rows: '3', node: 'use', as: 'i', 'with': '1', name: '&fName', forward: '1', slot: "'hand'", count: '1', spread: '0.5', motion: '0.1',
    at: 'player.place', color: 'purple', progress: '100', harm: 'true', breaks: 'true', into: 'answer', when: 'true', close: true, lore: '&7…', cooldown: '10', permission: 'use', console: true, repeat: 'settings.commands', sub: '&7…', empty: '…', icon: 'star' };

  function block(steps, i) {
    var s = steps[i], kind = kindOf(s), def = S[kind], el, head = h('div.bl-h');
    if (!def) { el = h('div.bl.c-mo', null, h('div.bl-h', null, h('span.w', { text: JSON.stringify(s).slice(0, 80) }))); el.__step = { list: steps, i: i, obj: s }; return el; }
    el = h('div.bl.c-' + def.cat + (D.missing.indexOf(kind) >= 0 ? '.miss' : '') + (selected === s ? '.sel' : ''));
    el.__step = { list: steps, i: i, obj: s };
    if (typeof s['//'] === 'string') el.append(h('div.cm', null, ico('sticky_note_2'), h('span', { text: s['//'] })));
    if (s.when != null) head.append(h('span.op.wh', null, h('span.w', { text: t('only if') }), formula(s, 'when', 'b'), h('button.opx', { type: 'button', 'aria-label': t('Remove'), title: t('Remove'), onclick: function () { delete s.when; changed(); } }, ico('close'))));
    if (kind === 'call') {
      var own = (doc.blocks || []).filter(function (b) { return b.name === s.call; })[0];
      head.append(h('span.w.nm', { text: s.call })); s['with'] = s['with'] || {};
      (own ? own.args || [] : Object.keys(s['with'])).forEach(function (a) { if (s['with'][a] == null) s['with'][a] = "''"; head.append(h('span.w', { text: a }), formula(s['with'], a, '')); });
    } else parts(def.label, function (n) { var f = def.fields[n]; if (f.type !== 'd' && s[f.key] == null) s[f.key] = def.tpl[f.key]; return drawField(f, s); }).forEach(function (x) { head.append(x); });
    options(def.more, s, head);
    head.append(h('button.kb', { type: 'button', 'aria-label': t('More'), title: t('More'), onclick: function (e) { e.stopPropagation(); stepMenu(steps, s); } }, ico('more_vert')));
    el.append(head);
    def.fields.filter(function (f) { return f.type === 'd'; }).forEach(function (f, n) {
      if (f.key === 'else') {
        if (!s['else'] && kind === 'if') { el.append(h('button.els', { type: 'button', onclick: function () { s['else'] = []; changed(); } }, ico('add'), h('span', { text: t('otherwise') }))); return; }
        el.append(h('div.bl-m', null, h('span.w', { text: kind === 'if' ? t('otherwise') : t('if that is not possible') }), kind === 'if' && !s['else'].length ? h('button.opx', { type: 'button', 'aria-label': t('Remove'), title: t('Remove'), onclick: function () { delete s['else']; changed(); } }, ico('close')) : null));
      }
      if (!Array.isArray(s[f.key])) s[f.key] = [];
      el.append(steplist(s[f.key]));
    });
    if (kind === 'menu') {
      s.items = s.items || [];
      s.items.forEach(function (item, n) { el.append(menuItem(s.items, n)); });
      el.append(h('button.els', { type: 'button', onclick: function () { s.items.push({ item: "'stone'", name: '&fName', 'do': [] }); changed(); } }, ico('add'), h('span', { text: t('Add a button') })));
    }
    if (el.children.length > 1 && !el.querySelector(':scope>.els:last-child') && el.lastChild !== head) el.append(h('div.bl-f'));
    return el;
  }
  function steplist(steps) { var el = h('div.ls'); el.__list = steps; steps.forEach(function (s, i) { el.append(block(steps, i)); }); return el; }
  function menuItem(items, n) {
    var it = items[n], head = h('div.bl-h', null, h('span.w', { text: t('button') }), itemsField(it, 'item'));
    if (it.each != null) head.append(h('span.op', null, h('span.w', { text: OPT.each }), name(it, 'each'), h('span.w', { text: t('in') }), formula(it, 'in', 'list'), h('button.opx', { type: 'button', 'aria-label': t('Remove'), title: t('Remove'), onclick: function () { delete it.each; delete it['in']; changed(); } }, ico('close'))));
    options(['name:t', 'lore:t:l', 'slot:e:num', 'when:b', 'close:x'].map(field), it, head, [it.each == null ? ['apps', OPT.each, function () { it.each = 'one'; it['in'] = 'online()'; changed(); }] : null, n ? ['arrow_upward', t('Move up'), function () { items.splice(n - 1, 0, items.splice(n, 1)[0]); changed(); }] : null,
      ['content_copy', t('Duplicate'), function () { items.splice(n + 1, 0, copy(it)); changed(); }], ['delete', t('Delete'), function () { items.splice(n, 1); changed(); }]]);
    it['do'] = it['do'] || [];
    var el = h('div.bl.pseudo', null, head, steplist(it['do'])); el.__obj = it; return el;
  }

  // ---- the first block of a script
  var CMD_MORE = ['aliases:s', 'about:s', 'cooldown:e:num', 'permission:n:right', 'console:x', 'repeat:e:list'].map(field);
  function plain(obj, key, max, wideIt) { var i = h('input.li', { value: obj[key] || '', maxlength: max, autocomplete: 'off', 'aria-label': OPT[key] || key, oninput: function () { wide(i); obj[key] = i.value; changed(true); } }); wide(i); return i; }
  function given(names, prefix, labels) { return names.map(function (n) { var tree = read(prefix + n), el = value(tree, function () { }, function () { }, ''); all('select,input,button', el).forEach(function (x) { x.replaceWith(h('span.w', { text: labels ? labels[n] : n })); }); el.classList.add('src'); el.__src = prefix + n; el.title = t('Drag this into a block'); return el; }); }
  function hat(kind, i) {
    var o = list(kind)[i], head = h('div.bl-h'), el = h('div.bl.hat.c-' + (kind === 'blocks' ? 'my' : kind === 'lists' ? 'mo' : 'ev'), null, head), extra = [];
    if (typeof o['//'] === 'string') el.prepend(h('div.cm', null, ico('sticky_note_2'), h('span', { text: o['//'] })));
    if (/commands|events|timers/.test(kind)) head.append(h('button.play', { type: 'button', 'aria-label': t('Run now'), title: t('Run now'), onclick: function () { play(kind, i); } }, ico('play_arrow')));
    if (kind === 'commands') {
      var nm = h('input.li.na', { value: o.name, maxlength: o.repeat != null ? 60 : 32, spellcheck: 'false', autocomplete: 'off', 'aria-label': t('Command'), oninput: function () { o.name = o.repeat != null ? nm.value : nm.value.toLowerCase().replace(/^\/+/, '').replace(/[^a-z0-9_-]/g, ''); if (o.name !== nm.value) nm.value = o.name; wide(nm); changed(true); } }); wide(nm);
      head.append(h('span.w', { text: t('when somebody types') }), h('span.w.sla', { text: '/' }), nm);
      (o.args || []).forEach(function (a, n) { var pill = given([a.name], '')[0]; pill.append(h('button.opx', { type: 'button', 'aria-label': t('Change'), title: t('Change'), onclick: function () { argument(o, n); } }, ico('edit'))); if (a.optional) pill.append(h('span.w', { text: '?' })); head.append(pill); });
      head.append(h('button.more.tx2', { type: 'button', onclick: function () { o.args = o.args || []; o.args.push({ name: free('player1', o.args.map(function (a) { return a.name; })).replace('player1', 'target'), type: 'player' }); argument(o, o.args.length - 1); changed(); } }, ico('add'), h('span', { text: t('value') })));
      head.append(h('span.op', null, h('span.w', { text: t('allowed for') }), select([['everyone', t('Everyone')], ['team', t('Team (operators)')], ['nobody', t('Nobody')]], o.who || 'everyone', function (v) { o.who = v; changed(); })));
      CMD_MORE.forEach(function (f) { if (f.type === 's' && o[f.key] != null) { var box = h('span.op', null, h('span.w', { text: OPT[f.key] })); if (f.key === 'aliases') { var al = { aliases: (o.aliases || []).join(', ') }, inp = h('input.li', { value: al.aliases, 'aria-label': OPT.aliases, oninput: function () { wide(inp); o.aliases = inp.value.toLowerCase().split(/[\s,/]+/).filter(function (x) { return /^[a-z0-9_-]{1,32}$/.test(x); }); changed(true); } }); wide(inp); box.append(inp); } else box.append(plain(o, f.key, 120)); box.append(h('button.opx', { type: 'button', 'aria-label': t('Remove'), title: t('Remove'), onclick: function () { delete o[f.key]; changed(); } }, ico('close'))); head.append(box); } });
      options(CMD_MORE.filter(function (f) { return f.type !== 's'; }), o, head, CMD_MORE.filter(function (f) { return f.type === 's' && o[f.key] == null; }).map(function (f) { return ['add', OPT[f.key], function () { o[f.key] = f.key === 'aliases' ? [] : ''; changed(); }]; }));
    } else if (kind === 'events') {
      var e = NEW_EVENTS[o.on] || ['bolt', o.on, []];
      head.append(h('span.w', { text: t('when') }), h('button.wo.evs', { type: 'button', onclick: function () { pickEvent(function (v) { o.on = v; if (/^(enter|leave)$/.test(v)) o.area = o.area || 'around(player.place, 10)'; else delete o.area; if (v === 'signal') o.name = o.name || 'go'; else delete o.name; changed(); }); } }, ico(e[0]), h('span', { text: e[1] }), ico('expand_more')));
      if (o.area != null) head.append(formula(o, 'area', 'area'));
      if (o.on === 'signal') head.append(name(o, 'name', 'signal'));
      given(e[2], 'event.', EV).forEach(function (x) { head.append(x); });
      options([field('when:b')], o, head);
    } else if (kind === 'timers') {
      if (o.at != null) {
        var times = h('input.li', { value: [].concat(o.at).join(', '), 'aria-label': t('Times of the day'), oninput: function () { wide(times); var l = times.value.split(/[\s,;]+/).map(function (x) { return /^\d:\d\d$/.test(x) ? '0' + x : x; }).filter(Boolean); o.at = l; changed(true); } }); wide(times);
        var days = h('span.days'); ['mon', 'tue', 'wed', 'thu', 'fri', 'sat', 'sun'].forEach(function (d, n) {
          var on = !o.days || !o.days.length || o.days.indexOf(d) >= 0;
          days.append(h('button', { type: 'button', 'aria-pressed': String(on), text: new Date(2024, 0, n + 1).toLocaleDateString(document.documentElement.lang || [], { weekday: 'short' }), onclick: function () { var l = o.days && o.days.length ? o.days.slice() : ['mon', 'tue', 'wed', 'thu', 'fri', 'sat', 'sun'], x = l.indexOf(d); if (x < 0) l.push(d); else l.splice(x, 1); if (!l.length || l.length === 7) delete o.days; else o.days = l; changed(); } }));
        });
        head.append(h('span.w', { text: t('every day at') }), times, days);
      } else {
        var secs = h('input.li.nu', { value: o.seconds, inputmode: 'decimal', 'aria-label': t('Seconds'), oninput: function () { wide(secs); var v = +secs.value.replace(',', '.'); if (v > 0) { o.seconds = v; changed(true); } } }); wide(secs);
        parts(t('every {0} seconds'), function () { return secs; }).forEach(function (x) { head.append(x); });
      }
      head.append(h('span.op', null, h('span.w', { text: t('for') }), select([['server', t('the server, once')], ['players', t('every player')]], o['for'] || 'server', function (v) { o['for'] = v; changed(); })));
      extra.push(o.at != null ? ['timer', t('Every few seconds instead'), function () { delete o.at; delete o.days; o.seconds = 60; changed(); }] : ['schedule', t('At times of the day instead'), function () { delete o.seconds; o.at = ['18:00']; changed(); }]);
      options([], o, head, extra);
    } else if (kind === 'blocks') {
      var bn = h('input.li.na', { value: o.name, maxlength: 32, spellcheck: 'false', 'aria-label': t('Name') }), old = o.name; wide(bn);
      bn.addEventListener('input', function () { wide(bn); });
      bn.addEventListener('change', function () { var v = clean(bn.value); if (!v || list('blocks').some(function (b) { return b !== o && b.name === v; })) { bn.value = old; return; } o.name = v; (function go(x) { if (Array.isArray(x)) x.forEach(go); else if (x && typeof x === 'object') { if (x.call === old) x.call = v; Object.keys(x).forEach(function (k) { go(x[k]); }); } })(doc); changed(); });
      head.append(h('span.w', { text: t('my block') }), bn);
      (o.args || []).forEach(function (a, n) { var pill = given([a], '')[0]; pill.append(h('button.opx', { type: 'button', 'aria-label': t('Change'), title: t('Change'), onclick: function () { menu(a, [['edit', t('Rename'), function () { ask(t('Name of the value'), a, function (v) { if (o.args.indexOf(v) >= 0) return; renameIn(o['do'], a, v); o.args[n] = v; calls(o.name, function (c) { if (c['with'] && c['with'][a] != null) { c['with'][v] = c['with'][a]; delete c['with'][a]; } }); changed(); }); }], ['delete', t('Delete'), function () { o.args.splice(n, 1); calls(o.name, function (c) { if (c['with']) delete c['with'][a]; }); changed(); }]]); } }, ico('edit'))); head.append(pill); });
      head.append(h('button.more.tx2', { type: 'button', onclick: function () { ask(t('Name of the value'), '', function (v) { o.args = o.args || []; if (o.args.indexOf(v) < 0) o.args.push(v); changed(); }); } }, ico('add'), h('span', { text: t('value') })));
    } else {
      head.append(h('span.w', { text: t('list on the page of the module') }), plain(o, 'title', 60), h('span.w', { text: t('for each') })); if (o.as == null) o.as = 'row'; head.append(name(o, 'as'), h('span.w', { text: t('in') }), formula(o, 'each', 'list'), h('span.w', { text: t('show') }), text(o, 'line', 'x'));
      options(['sub:t', 'empty:t', 'icon:n:right'].map(field), o, head);
      o.buttons = o.buttons || [];
      o.buttons.forEach(function (b, n) {
        b['do'] = b['do'] || [];
        var bh = h('div.bl-h', null, h('span.w', { text: t('button') }), plain(b, 'label', 30)); options([field('icon:n:right')], b, bh, [['warning', b.danger ? t('Do not ask first') : t('Ask first'), function () { if (b.danger) delete b.danger; else b.danger = true; changed(); }], ['delete', t('Delete'), function () { o.buttons.splice(n, 1); changed(); }]]);
        var be = h('div.bl.pseudo', null, bh, steplist(b['do'])); be.__obj = b; el.append(be);
      });
      if (o.buttons.length < 4) el.append(h('button.els', { type: 'button', onclick: function () { o.buttons.push({ label: 'OK', icon: 'check', 'do': [] }); changed(); } }, ico('add'), h('span', { text: t('Add a button') })));
    }
    head.append(h('button.kb', { type: 'button', 'aria-label': t('More'), title: t('More'), onclick: function () { hatMenu(kind, i); } }, ico('more_vert')));
    el.__obj = o;
    return el;
  }
  function calls(name, act) { (function go(x) { if (Array.isArray(x)) x.forEach(go); else if (x && typeof x === 'object') { if (x.call === name) act(x); Object.keys(x).forEach(function (k) { go(x[k]); }); } })(doc); }
  function argument(o, n) {
    var a = o.args[n];
    dialog(t('Value after the command'), function (box, close) {
      var nm = h('input', { value: a.name, maxlength: 32, autocomplete: 'off' }), ty = h('select', null), op = h('input', { type: 'checkbox' }), su = h('input', { value: a.suggest || '', autocomplete: 'off', spellcheck: 'false', placeholder: "['a', 'b']" });
      [['player', t('A player who is online')], ['account', t('Any player with money')], ['word', t('One word')], ['number', t('A number')], ['text', t('Everything that follows')]].forEach(function (x) { ty.append(h('option', { value: x[0], text: x[1] })); });
      ty.value = a.type || 'word'; op.checked = !!a.optional;
      box.append(h('label.mod-field', null, h('span', { text: t('Name') }), nm), h('label.mod-field', null, h('span', { text: t('Kind') }), ty), h('label.mod-toggle', null, h('span', null, h('b', { text: t('Can be left out') })), op, h('i')), h('label.mod-field', null, h('span', { text: t('Suggestions while typing (a formula with a list)') }), su),
        h('div.ops-row.mod-end', null, button('delete', t('Delete'), function () { o.args.splice(n, 1); close(); changed(); }, '.ghost'), button('check', t('Done'), function () {
          var v = clean(nm.value); if (v && v !== a.name && !o.args.some(function (x) { return x.name === v; })) { renameIn(o['do'], a.name, v); a.name = v; }
          a.type = ty.value; if (op.checked) a.optional = true; else delete a.optional; if (su.value.trim()) a.suggest = su.value.trim(); else delete a.suggest; close(); changed();
        }, '.fill')));
      T.selects(box);
    });
  }
  function pickEvent(done) {
    dialog(t('When should something happen?'), function (box, close) {
      var g = h('div.mod-choices'); Object.keys(NEW_EVENTS).forEach(function (k) { g.append(h('button', { type: 'button', onclick: function () { close(); done(k); } }, ico(NEW_EVENTS[k][0]), h('span', { text: NEW_EVENTS[k][1] }))); });
      box.append(g);
    });
  }

  // ---- menus of blocks
  var clip = null;
  function writeNote(o) { dialog(t('Note'), function (box, close) { var f = h('textarea', { rows: 3, maxlength: 500 }); f.value = typeof o['//'] === 'string' ? o['//'] : ''; box.append(h('div.mod-field', null, f), h('div.ops-row.mod-end', null, button('check', t('Done'), function () { if (f.value.trim()) o['//'] = f.value.trim(); else delete o['//']; close(); changed(); }, '.fill'))); setTimeout(function () { f.focus(); }, 60); }); }
  function code(o, done) {
    dialog(t('Code'), function (box, close) {
      var f = h('textarea.st-code', { spellcheck: 'false' }), warn = h('p.mod-warn', { hidden: true }, ico('error'), h('span')); f.value = JSON.stringify(o, null, 2);
      box.append(h('div.mod-field', null, f), warn, h('div.ops-row.mod-end', null, button('content_copy', t('Copy'), function () { f.select(); navigator.clipboard ? navigator.clipboard.writeText(f.value) : document.execCommand('copy'); toast(t('Copied')); }, '.ghost'), button('check', t('Use it'), function () {
        try { var x = JSON.parse(f.value); if (!x || typeof x !== 'object' || Array.isArray(x)) throw new Error(t('This is not an object.')); done(x); close(); } catch (e) { warn.hidden = false; warn.lastChild.textContent = e.message; }
      }, '.fill')));
    });
  }
  function stepMenu(steps, s) {
    var i = steps.indexOf(s); if (i < 0) return;
    menu(trails ? t('Card') : t('Block'), [['content_copy', t('Duplicate'), function () { steps.splice(i + 1, 0, copy(s)); changed(); }], ['file_copy', t('Copy'), function () { clip = [copy(s)]; toast(t('Copied')); }], clip ? ['content_paste', t('Paste below'), function () { steps.splice.apply(steps, [i + 1, 0].concat(copy(clip))); changed(); }] : null,
      s.when == null ? ['rule', t('Only if ...'), function () { s.when = 'player.op'; changed(); }] : null, ['sticky_note_2', t('Note'), function () { writeNote(s); }], i ? ['arrow_upward', t('Move up'), function () { steps.splice(i - 1, 0, steps.splice(i, 1)[0]); changed(); }] : null, i < steps.length - 1 ? ['arrow_downward', t('Move down'), function () { steps.splice(i + 1, 0, steps.splice(i, 1)[0]); changed(); }] : null,
      ['code', t('Code'), function () { code(s, function (x) { steps[i] = x; changed(); }); }], ['delete', t('Delete'), function () { steps.splice(i, 1); changed(); }]]);
  }
  function drop(kind, i) { list(kind).splice(i, 1); (note().at[kind] || []).splice(i, 1); }
  function hatMenu(kind, i) {
    var o = list(kind)[i];
    menu(trails ? t('Trail') : t('Script'), [/commands|events|timers/.test(kind) ? ['play_arrow', t('Run now'), function () { play(kind, i); }] : null, ['content_copy', t('Duplicate'), function () { var c = copy(o), p = spot(kind, i) || [40, 40]; if (kind === 'commands') c.name = free(c.name, list(kind).map(function (x) { return x.name; })); if (kind === 'blocks') c.name = free(c.name, list(kind).map(function (x) { return x.name; })); list(kind).push(c); setSpot(kind, list(kind).length - 1, p[0] + 40, p[1] + 60); changed(); }],
      o['do'] && clip ? ['content_paste', t('Paste'), function () { o['do'] = o['do'].concat(copy(clip)); changed(); }] : null, ['sticky_note_2', t('Note'), function () { writeNote(o); }], ['code', t('Code'), function () { code(o, function (x) { list(kind)[i] = x; changed(); }); }], ['delete', t('Delete'), function () { drop(kind, i); changed(); }]]);
  }

  // ================================================================== the page
  var view = { x: 24, y: 24, z: 1 }, plane = h('div.pl'), canvas = h('div.cv', { tabindex: '0', 'aria-label': t('Scripts') }, plane), mark = h('div.mark', { hidden: true }), palette = h('aside.pa'), top = h('div.st-top'), log = h('section.st-log', { hidden: true }), status = h('button.st-ok', { type: 'button' });
  function move() { plane.style.transform = 'translate(' + view.x + 'px,' + view.y + 'px) scale(' + view.z + ')'; canvas.style.backgroundPosition = view.x + 'px ' + view.y + 'px'; canvas.style.backgroundSize = 24 * view.z + 'px ' + 24 * view.z + 'px'; }
  function zoom(f, x, y) { var r = canvas.getBoundingClientRect(), z = Math.max(0.3, Math.min(1.6, view.z * f)); x = x == null ? r.width / 2 : x - r.left; y = y == null ? r.height / 2 : y - r.top; view.x = x - (x - view.x) * z / view.z; view.y = y - (y - view.y) * z / view.z; view.z = z; move(); }
  function script(kind, i, item) {
    var who = people(item, item.args); scopeNow = { names: locals(kind, item), event: kind === 'events' ? item.on : null, people: who };
    var el = h('div.sc', null, hat(kind, i)); if (kind !== 'lists') { item['do'] = item['do'] || []; el.append(steplist(item['do'])); }
    el.__item = item; el.__kind = kind; el.__i = i; return el;
  }
  function drawAll() {
    if (trails) { TR.draw(); bar(); trouble(); return; }
    clear(plane);
    var wait = [];
    LISTS.forEach(function (kind) {
      (Array.isArray(doc[kind]) ? doc[kind] : []).forEach(function (item, i) { var el = script(kind, i, item), p = spot(kind, i); if (p) { el.style.left = p[0] + 'px'; el.style.top = p[1] + 'px'; } else wait.push([kind, i, el]); plane.append(el); });
    });
    note().loose.forEach(function (l, i) {
      var who = people(l); scopeNow = { names: Object.keys(named(l['do'], {})), event: null, people: who };
      var el = h('div.sc.loose', null, l.value != null ? formula(l, 'value', '') : steplist(l['do'])); el.__item = l; el.__kind = 'loose'; el.__i = i; el.style.left = l.x + 'px'; el.style.top = l.y + 'px'; plane.append(el);
    });
    scopeNow = { names: [], event: null };
    if (wait.length) arrange(wait);
    plane.append(mark); mark.hidden = true;
    if (!plane.querySelector('.sc')) plane.append(h('div.st-hint', null, ico('extension'), h('span', { text: t('Drag a yellow block from the left to here. It says when something starts.') })));
    bar(); trouble();
  }
  /** Puts scripts next to each other in columns. */
  function arrange(which) {
    var width = Math.max(900, canvas.clientWidth - 60), cols = [], n = Math.max(1, Math.min(3, Math.floor(width / 460))), start = 0;
    all('.sc', plane).forEach(function (s) { if (!which.some(function (w) { return w[2] === s; })) start = Math.max(start, s.offsetTop + s.offsetHeight + 40); });
    for (var i = 0; i < n; i++) cols.push([0, start]);
    var x = 0, most = 0, left = [0];
    which.forEach(function (w) { most = Math.max(most, w[2].offsetWidth); });
    most = Math.min(most, 620) + 50;
    which.forEach(function (w) { var c = 0; for (var j = 1; j < n; j++) if (cols[j][1] < cols[c][1]) c = j; setSpot(w[0], w[1], c * most, cols[c][1]); w[2].style.left = c * most + 'px'; w[2].style.top = cols[c][1] + 'px'; cols[c][1] += w[2].offsetHeight + 40; });
  }
  function tidy() { note().at = {}; changed(); fit(); }
  function fit() {
    if (trails) { TR.fit(); return; }
    var w = 0, y = 0, x0 = 1e9, y0 = 1e9; all('.sc', plane).forEach(function (s) { w = Math.max(w, s.offsetLeft + s.offsetWidth); y = Math.max(y, s.offsetTop + s.offsetHeight); x0 = Math.min(x0, s.offsetLeft); y0 = Math.min(y0, s.offsetTop); });
    if (x0 > 1e8) { view.x = view.y = 24; view.z = 1; move(); return; }
    var phone = canvas.clientWidth < 600; view.z = phone ? 0.85 : Math.max(0.6, Math.min(1, (canvas.clientWidth - 48) / (w - x0))); view.x = (phone ? 12 : 24) - x0 * view.z; view.y = 24 - y0 * view.z; move();
  }

  // ---- the list of blocks
  var cat = 'ev', find = h('input', { type: 'search', placeholder: t('Search blocks'), 'aria-label': t('Search blocks'), autocomplete: 'off' }), rail = h('div.pa-c', { role: 'tablist' }), shelf = h('div.pa-l');
  function offer(tpl, el, words) { el.classList.add('of'); el.__tpl = tpl; el.__words = words; all('input,select,button', el).forEach(function (x) { x.tabIndex = -1; }); return el; }
  function shelfItems(c) {
    var out = [], names = doc.settings || [];
    function st(tpl) { var one = copy(tpl); out.push(offer({ kind: 'steps', items: tpl }, block(one, 0))); }
    function va(f) { out.push(offer({ kind: 'value', f: f }, value(read(f), function () { }, function () { }, ''))); }
    function hatOf(kind, tpl) {
      var real = doc[kind], keep = note().at[kind]; doc[kind] = [copy(tpl)]; var el = hat(kind, 0); doc[kind] = real; if (real === undefined) delete doc[kind]; note().at[kind] = keep; if (keep === undefined) delete note().at[kind];
      out.push(offer({ kind: 'hat', list: kind, item: tpl }, el));
    }
    if (c === 'ev') {
      hatOf('commands', { name: 'hello', 'do': [] }); hatOf('timers', { seconds: 60, 'for': 'server', 'do': [] }); hatOf('timers', { at: ['18:00'], 'do': [] });
      Object.keys(NEW_EVENTS).forEach(function (k) { var o = { on: k, 'do': [] }; if (/enter|leave/.test(k)) o.area = 'around(data.server.spot, 10)'; if (k === 'signal') o.name = 'go'; hatOf('events', o); });
    }
    Object.keys(S).forEach(function (k) { if (S[k].cat === c && S[k].tpl) st([S[k].tpl]); });
    if (c === 'dt') { ['data.player', 'data.server', 'session.player', 'session.server'].forEach(function (s) { stored(s).forEach(function (n) { if (OFFER.dt.indexOf(s + '.' + n) < 0) va(s + '.' + n); }); }); }
    if (c === 'my') {
      out.push(button('add', t('Make a block'), function () { ask(t('Name of the block'), '', function (v) { v = free(v, list('blocks').map(function (b) { return b.name; })); addHat('blocks', { name: v, args: [], 'do': [] }); cat = 'my'; shelfDraw(); }); }, '.add'));
      (doc.blocks || []).forEach(function (b) { var w = {}; (b.args || []).forEach(function (a) { w[a] = "''"; }); st([{ call: b.name, 'with': w }]); });
      out.push(h('p.ops-note', { text: t('A block of your own is a set of steps with a name. You can use it as often as you like.') }));
    }
    if (c === 'mo') {
      out.push(button('tune', t('Settings of the module'), function () { settings('settings'); }, '.add'));
      names.forEach(function (s) { va('settings.' + s.id); }); Object.keys(doc.texts || {}).forEach(function (k) { va('texts.' + k); });
      hatOf('lists', { title: 'Points', each: 'data.all', as: 'row', line: '{row.name}', sub: '{row.data.points}', buttons: [] });
      if (!names.length) out.push(h('p.ops-note', { text: t('Settings can be changed later on the page of the module, without the builder.') }));
    }
    (OFFER[c] || []).forEach(va);
    return out;
  }
  var cache = null;
  function shelfDraw() {
    clear(shelf); var q = find.value.trim().toLowerCase();
    all('button', rail).forEach(function (b) { b.setAttribute('aria-selected', String(!q && b.dataset.c === cat)); });
    if (!q) { cache = null; shelfItems(cat).forEach(function (x) { shelf.append(x); }); shelf.scrollTop = 0; return; }
    if (!cache) { cache = []; CATS.forEach(function (c) { cache = cache.concat(shelfItems(c[0]).filter(function (x) { return x.__tpl; })); }); cache.forEach(function (x) { x.__find = (x.textContent + ' ' + all('select', x).map(function (s) { return s.selectedOptions[0] ? s.selectedOptions[0].textContent : ''; }).join(' ') + ' ' + JSON.stringify(x.__tpl)).toLowerCase(); }); }
    var hits = cache.filter(function (x) { return q.split(/\s+/).every(function (w) { return x.__find.indexOf(w) >= 0; }); }).slice(0, 40);
    hits.forEach(function (x) { shelf.append(x); }); if (!hits.length) shelf.append(h('p.ops-note', { text: t('Nothing found') }));
  }
  function buildPalette() {
    CATS.forEach(function (c) { rail.append(h('button.c-' + c[0], { type: 'button', role: 'tab', 'data-c': c[0], onclick: function () { cat = c[0]; find.value = ''; shelfDraw(); } }, h('i', null, ico(c[1])), h('span', { text: c[2] }))); });
    find.addEventListener('input', shelfDraw);
    palette.append(h('div.pa-h', null, h('label.mod-search', null, ico('search'), find), iconButton('close', t('Close'), function () { palette.classList.remove('open'); }, '.pa-x')), h('div.pa-b', null, rail, shelf), h('div.pa-del', null, ico('delete'), h('span', { text: t('Drop here to delete') })));
  }
  function centre() { var r = canvas.getBoundingClientRect(); return [(r.width / 3 - view.x) / view.z, (r.height / 4 - view.y) / view.z]; }
  function addHat(kind, item, at) {
    item = copy(item); if (kind === 'commands') item.name = free(item.name, list(kind).map(function (x) { return x.name; }));
    var p = at || centre(); if (!at) { var low = 0; all('.sc', plane).forEach(function (s) { if (s.offsetLeft < p[0] + 300 && s.offsetLeft + s.offsetWidth > p[0]) low = Math.max(low, s.offsetTop + s.offsetHeight + 40); }); if (low > p[1]) p[1] = low; }
    list(kind).push(item); setSpot(kind, list(kind).length - 1, p[0], p[1]); selected = null; changed(); show(plane.querySelectorAll('.sc')[all('.sc', plane).map(function (s) { return s.__item; }).indexOf(item)]);
  }
  function show(el) { if (!el) return; var r = el.getBoundingClientRect(), c = canvas.getBoundingClientRect(); if (r.top < c.top + 10 || r.top > c.bottom - 80) view.y += c.top + c.height / 3 - r.top; if (r.left < c.left + 6 || r.left > c.right - 120) view.x += c.left + 24 - r.left; move(); }
  /** A tap on a block in the list. */
  function tap(tpl) {
    if (tpl.kind === 'hat') { addHat(tpl.list, tpl.item); }
    else if (tpl.kind === 'value') {
      if (lastSlot && lastSlot.turn === turn) { var s = lastSlot; lastSlot = null; s.put(read(tpl.f)); }
      else { var p = centre(); note().loose.push({ x: Math.round(p[0]), y: Math.round(p[1]), value: tpl.f }); changed(); }
    } else {
      var items = copy(tpl.items), to = null, i;
      all('.bl', plane).forEach(function (b) { if (b.__step && b.__step.obj === selected) to = b.__step; });
      if (to) { to.list.splice.apply(to.list, [to.i + 1, 0].concat(items)); }
      else { var scripts = all('.sc', plane).filter(function (x) { return x.__item && x.__item['do'] && x.__kind !== 'loose'; }), c = canvas.getBoundingClientRect(); i = scripts.filter(function (x) { var r = x.getBoundingClientRect(); return r.bottom > c.top && r.top < c.bottom; })[0] || scripts[0]; if (i) i.__item['do'].push.apply(i.__item['do'], items); else { var q = centre(); note().loose.push({ x: Math.round(q[0]), y: Math.round(q[1]), 'do': items }); } }
      selected = items[items.length - 1]; changed(); show(plane.querySelector('.sel'));
    }
    palette.classList.remove('open');
  }

  // ================================================================== dragging
  var press = null, drag = null, fingers = {};
  function up(el, prop) { while (el && el !== stage) { if (el[prop]) return el; el = el.parentElement; } return null; }
  stage.addEventListener('pointerdown', function (e) {
    if (e.button > 0 || drag) return;
    var el = e.target, inPalette = shelf.contains(el), inPlane = canvas.contains(el);
    if (!inPalette && !inPlane) return;
    if (inPlane) fingers[e.pointerId] = [e.clientX, e.clientY];
    if (Object.keys(fingers).length === 2) { press = null; pinch = null; if (trails) TR.letGo(); return; }
    if (inPalette) { var of = up(el, '__tpl'); if (of) { press = { id: e.pointerId, x: e.clientX, y: e.clientY, tpl: of.__tpl, el: of, touch: e.pointerType !== 'mouse' }; } return; }
    if (trails) {
      if (e.pointerType === 'mouse' && el.closest('button') || TR.press(e)) return;
      press = { id: e.pointerId, x: e.clientX, y: e.clientY, pan: true, vx: view.x, vy: view.y, touch: e.pointerType !== 'mouse' }; return;
    }
    if (el.closest('input,select,textarea') || el.closest('button:not(.tx):not(.wo)')) { var slot = up(el, '__val'); if (slot && slot.__val) lastSlot = { put: slot.__val.put, turn: turn }; return; }
    var src = up(el, '__src'), val = up(el, '__val'), st = up(el, '__step'), sc = up(el, '__item');
    if (val && !val.classList.contains('rp')) { lastSlot = { put: val.__val.put, turn: turn }; val = null; }
    if (val && st && st.contains(val) === false) val = null;
    if (st && val && val.contains(st)) val = null;
    press = { id: e.pointerId, x: e.clientX, y: e.clientY, src: src, val: src ? null : val, st: st, sc: sc, pan: !sc, vx: view.x, vy: view.y, alt: e.altKey || e.ctrlKey || e.metaKey, touch: e.pointerType !== 'mouse' };
    if (press.pan) { if (document.activeElement && document.activeElement !== document.body) document.activeElement.blur(); }
  });
  var pinch = null;
  window.addEventListener('pointermove', function (e) {
    if (!document.contains(stage)) return;
    if (fingers[e.pointerId]) {
      fingers[e.pointerId] = [e.clientX, e.clientY]; var ids = Object.keys(fingers);
      if (ids.length === 2) { var a = fingers[ids[0]], b = fingers[ids[1]], d = Math.hypot(a[0] - b[0], a[1] - b[1]), mx = (a[0] + b[0]) / 2, my = (a[1] + b[1]) / 2; if (pinch) { view.x += mx - pinch[1]; view.y += my - pinch[2]; zoom(d / pinch[0], mx, my); } pinch = [d, mx, my]; return; }
    }
    if (drag) { if (e.pointerId === drag.id) { e.preventDefault(); drag.x = e.clientX; drag.y = e.clientY; follow(); } return; }
    if (!press || e.pointerId !== press.id) return;
    var dx = e.clientX - press.x, dy = e.clientY - press.y;
    if (press.pan) { view.x = press.vx + dx; view.y = press.vy + dy; move(); if (Math.hypot(dx, dy) > 5) press.moved = true; return; }
    if (press.tpl && press.touch && Math.abs(dy) > Math.abs(dx) && Math.abs(dy) > 8 && !shelfIsRow()) { press = null; return; } // scrolls the list
    if (Math.hypot(dx, dy) > (press.touch ? 9 : 5)) begin(e);
  }, { passive: false });
  function shelfIsRow() { return false; }
  function begin(e) {
    var p = press, pay, ghost = h('div.st-ghost', { popover: 'manual' }), from = null; press = null;
    if (p.tpl) { pay = p.tpl.kind === 'steps' ? { kind: 'steps', items: copy(p.tpl.items) } : p.tpl.kind === 'value' ? { kind: 'value', node: read(p.tpl.f) } : { kind: 'hat', list: p.tpl.list, item: copy(p.tpl.item), fresh: true }; ghost.append(p.el.cloneNode(true)); from = p.el.getBoundingClientRect(); }
    else if (p.src) { pay = { kind: 'value', node: read(p.src.__src) }; ghost.append(p.src.cloneNode(true)); from = p.src.getBoundingClientRect(); }
    else if (p.val) {
      pay = { kind: 'value', node: p.val.__val.node }; ghost.append(p.val.cloneNode(true)); from = p.val.getBoundingClientRect();
      var loose = up(p.val, '__item'); pay.back = JSON.stringify(doc);
      if (loose && loose.__kind === 'loose' && loose.__item.value != null && loose.firstChild === p.val) note().loose.splice(loose.__i, 1); else if (!p.alt) { p.val.__val.put(emptyFor(p.val.__val.hint)); }
    } else if (p.st) {
      var s = p.st.__step, take = p.alt ? 1 : s.list.length - s.i; pay = { kind: 'steps', items: s.list.slice(s.i, s.i + take) }; from = p.st.getBoundingClientRect();
      var n = p.st, wrap = h('div.ls'); for (var i = 0; i < take && n; i++) { wrap.append(n.cloneNode(true)); n = n.nextElementSibling; } ghost.append(wrap); pay.back = JSON.stringify(doc);
      s.list.splice(s.i, take); if (p.sc.__kind === 'loose' && !note().loose[p.sc.__i]['do'].length) note().loose.splice(p.sc.__i, 1);
    } else if (p.sc) { pay = { kind: 'hat', el: p.sc, list: p.sc.__kind, i: p.sc.__i, x: p.sc.offsetLeft, y: p.sc.offsetTop }; }
    else return;
    selected = null; drag = { id: p.id, pay: pay, x: e.clientX, y: e.clientY, sx: p.x, sy: p.y, ghost: ghost, touch: p.touch };
    if (from) { drag.ox = p.x - from.left; drag.oy = p.y - from.top; copyFields(ghost); ghost.style.setProperty('--z', p.tpl ? 1 : view.z); stage.append(ghost); ghost.showPopover(); }
    if (!p.tpl && !p.src && pay.kind !== 'hat') drawAll();
    if (p.tpl && palette.classList.contains('open')) palette.classList.add('away');
    stage.classList.add('dragging'); try { stage.setPointerCapture(p.id); } catch (x) { /* already gone */ }
    aims(); follow(); auto();
  }
  function copyFields(ghost) { all('select', ghost).forEach(function (s) { s.selectedIndex = Math.max(0, s.selectedIndex); }); }
  /** Where the dragged thing may go. */
  function aims() {
    drag.aims = [];
    if (drag.pay.kind === 'steps') all('.ls', plane).forEach(function (l) {
      var kids = Array.prototype.filter.call(l.children, function (c) { return c.__step; }), r = l.getBoundingClientRect();
      for (var i = 0; i <= kids.length; i++) { var y = i < kids.length ? kids[i].getBoundingClientRect().top : kids.length ? kids[kids.length - 1].getBoundingClientRect().bottom : r.top + 4; drag.aims.push({ list: l.__list, i: i, x: r.left, y: y, w: Math.max(120 * view.z, Math.min(r.width, 260 * view.z)) }); }
    });
    if (drag.pay.kind === 'value') all('.rp,.lit,.tx,.its,.wo', plane).forEach(function (s) { if (s.classList.contains('src')) return; var v = s.__val, x = s.__text; if (v || x) { var r = s.getBoundingClientRect(); drag.aims.push({ el: s, val: v, text: x, r: r, size: r.width * r.height + (v && drag.pay.kind === 'value' && (v.hint === 'b' || isYes(v.node)) !== isYes(drag.pay.node) ? 1e7 : 0) }); } });
  }
  function follow() {
    var d = drag, r = canvas.getBoundingClientRect(), over = d.x > r.left && d.x < r.right && d.y > r.top && d.y < r.bottom, pr = palette.getBoundingClientRect(), del = !palette.classList.contains('away') && d.x < pr.right && d.x > pr.left && d.y > pr.top && d.y < pr.bottom, best = null;
    if (d.pay.el) { d.pay.nx = d.pay.x + (d.x - d.sx) / view.z; d.pay.ny = d.pay.y + (d.y - d.sy) / view.z; d.pay.el.style.left = d.pay.nx + 'px'; d.pay.el.style.top = d.pay.ny + 'px'; }
    var lift = d.touch ? 34 : 0, gx = d.x - (d.ox || 0), gy = d.y - (d.oy || 0) - lift;
    if (d.ghost.isConnected) d.ghost.style.transform = 'translate(' + gx + 'px,' + gy + 'px)';
    palette.classList.toggle('del', del && !(d.pay.fresh)); mark.hidden = true;
    if (d.hit) { d.hit.classList.remove('aim'); d.hit = null; }
    if (over && !del) {
      if (d.pay.kind === 'steps') { var far = 1e9; d.aims.forEach(function (a) { var dy = Math.abs(gy - a.y), dx = Math.abs(gx - a.x), s = dy + dx * 0.6; if (dy < 34 && dx < 130 && s < far) { far = s; best = a; } });
        if (best) { mark.hidden = false; mark.style.left = (best.x - r.left - view.x) / view.z + 'px'; mark.style.top = (best.y - r.top - view.y) / view.z - 3 + 'px'; mark.style.width = best.w / view.z + 'px'; } }
      if (d.pay.kind === 'value') { var py = d.y - lift; d.aims.forEach(function (a) { var m = 6; if ((d.x > a.r.left - m && d.x < a.r.right + m || gx + 10 > a.r.left - m && gx + 10 < a.r.right + m) && py > a.r.top - m && py < a.r.bottom + m && (!best || a.size < best.size)) best = a; }); if (best) { best.el.classList.add('aim'); d.hit = best.el; } }
    }
    d.best = best; d.del = del; d.over = over;
  }
  function auto() {
    if (!drag) return; var r = canvas.getBoundingClientRect(), x = 0, y = 0, m = 44;
    if (drag.over && !drag.del) { if (drag.x < r.left + m) x = 1; if (drag.x > r.right - m) x = -1; if (drag.y < r.top + m) y = 1; if (drag.y > r.bottom - m) y = -1; }
    if (x || y) { drag.edge = (drag.edge || 0) + 1; if (drag.edge > 14) { view.x += x * 9; view.y += y * 9; if (drag.pay.el) { drag.sx += x * 9; drag.sy += y * 9; } move(); aims(); follow(); } } else drag.edge = 0;
    requestAnimationFrame(auto);
  }
  function finish(e) {
    delete fingers[e.pointerId]; pinch = null;
    if (press && e.pointerId === press.id) {
      var p = press; press = null; if (e.type === 'pointercancel') return;
      if (p.tpl) tap(p.tpl);
      else if (p.pan && trails) { if (p.moved) { window.addEventListener('click', stopClick, true); setTimeout(function () { window.removeEventListener('click', stopClick, true); }, 30); } }
      else if (p.pan) { if (!p.moved && selected) { selected = null; all('.sel', plane).forEach(function (x) { x.classList.remove('sel'); }); } }
      else if (p.src && lastSlot && lastSlot.turn === turn) { var s = lastSlot; lastSlot = null; s.put(read(p.src.__src)); }
      else if (p.val) lastSlot = { put: p.val.__val.put, turn: turn };
      else if (p.st && !e.target.closest('button')) { selected = p.st.__step.obj; all('.sel', plane).forEach(function (x) { x.classList.remove('sel'); }); p.st.classList.add('sel'); }
      return;
    }
    if (!drag || e.pointerId !== drag.id) return;
    var d = drag, pay = d.pay; drag = null; d.ghost.remove(); mark.hidden = true; stage.classList.remove('dragging'); palette.classList.remove('del', 'away'); if (d.hit) d.hit.classList.remove('aim');
    if (e.type === 'pointercancel') { if (pay.back) doc = JSON.parse(pay.back); drawAll(); return; }
    var r = canvas.getBoundingClientRect(), x = (d.x - (d.ox || 0) - r.left - view.x) / view.z, y = (d.y - (d.oy || 0) - (d.touch ? 34 : 0) - r.top - view.y) / view.z;
    window.addEventListener('click', stopClick, true); setTimeout(function () { window.removeEventListener('click', stopClick, true); }, 30);
    if (d.del) { if (pay.el) { if (pay.list === 'loose') note().loose.splice(pay.i, 1); else drop(pay.list, pay.i); } if (!pay.fresh) changed(); palette.classList.remove('open'); return; }
    if (pay.el) { if (pay.list === 'loose') { note().loose[pay.i].x = Math.round(pay.nx); note().loose[pay.i].y = Math.round(pay.ny); } else setSpot(pay.list, pay.i, pay.nx, pay.ny); changed(); }
    else if (!d.over) { if (pay.back) { doc = JSON.parse(pay.back); drawAll(); } }
    else if (pay.kind === 'hat') addHat(pay.list, pay.item, [x, y]);
    else if (pay.kind === 'steps') { if (d.best) d.best.list.splice.apply(d.best.list, [d.best.i, 0].concat(pay.items)); else note().loose.push({ x: Math.round(x), y: Math.round(y), 'do': pay.items }); selected = pay.items[0]; changed(); }
    else if (d.best && d.best.text) { var o = d.best.text, f = write(pay.node); if (/[{}]/.test(f)) toast(t('This value is too long for a text. Remember it first, then use the name.')); else { o.obj[o.key] = /&f(Text|Name)$/.test(o.obj[o.key]) ? '{' + f + '}' : o.obj[o.key] + '{' + f + '}'; } changed(); }
    else if (d.best) d.best.val.put(pay.node);
    else { note().loose.push({ x: Math.round(x), y: Math.round(y), value: write(pay.node) }); changed(); }
    palette.classList.remove('open');
  }
  function stopClick(e) { if (stage.contains(e.target)) { e.stopPropagation(); e.preventDefault(); } }
  window.addEventListener('pointerup', finish); window.addEventListener('pointercancel', finish);
  canvas.addEventListener('wheel', function (e) { if (e.target.closest('textarea')) return; e.preventDefault(); if (e.ctrlKey || e.metaKey) zoom(Math.exp(-e.deltaY / 300), e.clientX, e.clientY); else { view.x -= e.shiftKey ? e.deltaY : e.deltaX; view.y -= e.shiftKey ? 0 : e.deltaY; move(); } }, { passive: false });
  canvas.addEventListener('contextmenu', function (e) { if (trails && TR.busy()) { e.preventDefault(); return; } var st = up(e.target, '__step'), sc = up(e.target, '__item'); if (st) { e.preventDefault(); stepMenu(st.__step.list, st.__step.obj); } else if (trails && (st = up(e.target, '__start')) && st.__start.kind !== 'loose') { e.preventDefault(); hatMenu(st.__start.kind, st.__start.i); } else if (sc && sc.__kind !== 'loose') { e.preventDefault(); hatMenu(sc.__kind, sc.__i); } });
  canvas.addEventListener('change', function (e) { if (e.target.closest('.rp,.lit') && e.target.matches('input')) { snapshot(); drawAll(); } });
  function find1() { var out = null; all('.bl,.tr-c', plane).forEach(function (b) { if (b.__step && b.__step.obj === selected) out = b.__step; }); return out; }
  document.addEventListener('keydown', function keys(e) {
    if (!document.contains(stage)) { document.removeEventListener('keydown', keys); return; }
    var typing = e.target.closest && e.target.closest('input,textarea,select,[contenteditable]'), ctrl = e.ctrlKey || e.metaKey, k = e.key.toLowerCase();
    if (document.querySelector('dialog[open]')) return;
    if (ctrl && k === 's') { e.preventDefault(); save(''); return; }
    if (typing) return;
    if (ctrl && k === 'z') { e.preventDefault(); travel(e.shiftKey ? 1 : -1); } else if (ctrl && k === 'y') { e.preventDefault(); travel(1); }
    else if (!selected) return;
    else { var s = find1(); if (!s) return;
      if (k === 'delete' || k === 'backspace') { e.preventDefault(); s.list.splice(s.i, 1); selected = null; changed(); } else if (ctrl && k === 'c' && !String(window.getSelection())) { clip = [copy(s.obj)]; toast(t('Copied')); } else if (ctrl && k === 'x') { clip = [copy(s.obj)]; s.list.splice(s.i, 1); selected = null; changed(); }
      else if (ctrl && k === 'v' && clip) { var c = copy(clip); s.list.splice.apply(s.list, [s.i + 1, 0].concat(c)); selected = c[0]; changed(); } else if (ctrl && k === 'd') { e.preventDefault(); var n = copy(s.obj); s.list.splice(s.i + 1, 0, n); selected = n; changed(); } else if (k === 'escape') { selected = null; drawAll(); } }
  });

  // ================================================================== the module: settings, texts, rights, page, code
  function rows(box, items, line, add, fresh) {
    var l = h('div.st-rows'); box.append(l);
    function draw() { clear(l); items().forEach(function (x, i) { l.append(line(x, i, draw)); }); }
    draw(); box.append(button('add', add, function () { fresh(); draw(); T.selects(l); }, '.small'));
    return draw;
  }
  function inp(label, value, act, more) { var i = h('input', Object.assign({ value: value == null ? '' : value, autocomplete: 'off', oninput: function () { act(i.value); } }, more || {})); return h('label.mod-field', null, h('span', { text: label }), i); }
  function sel(label, options, value, act) { var s = h('select', { onchange: function () { act(s.value); } }); options.forEach(function (o) { s.append(h('option', { value: o[0], text: o[1] })); }); s.value = value; return h('label.mod-field', null, h('span', { text: label }), s); }
  var KINDS = [['number', t('Number')], ['toggle', t('Yes or no')], ['text', t('Text with colours')], ['lines', t('Several lines of text')], ['choice', t('Choice')], ['word', t('One word')], ['words', t('List of words or items')], ['commands', t('Console commands')], ['table', t('Table')], ['webhook', t('Discord channel')]];
  var PICKS = [['', t('Type it')], ['item', t('Choose an item')], ['items', t('Choose several items')], ['sound', t('Choose a sound')], ['worlds', t('Choose worlds')], ['command', t('A command for players')]];
  function first(type) { return { number: 1, toggle: false, lines: [], words: [], commands: [], table: [] }[type] === undefined ? '' : { number: 1, toggle: false, lines: [], words: [], commands: [], table: [] }[type]; }
  function settingRow(s, i, draw, all2, table) {
    var box = h('div.st-row'), g = h('div.mod-fields');
    function used(from, to) { if (table) return; var d = JSON.stringify(doc).replace(new RegExp('\\bsettings\\.' + from + '\\b', 'g'), 'settings.' + to); var x = JSON.parse(d); LISTS.concat(['texts', 'languages']).forEach(function (k) { if (x[k]) doc[k] = x[k]; }); }
    g.append(inp(t('Name in Dash'), s.label, function (v) { s.label = v; }, { maxlength: 80 }), sel(t('Kind'), KINDS.filter(function (k) { return !table || k[0] !== 'table' && k[0] !== 'webhook'; }), s.type, function (v) { s.type = v; s['default'] = first(v); if (v === 'choice') { s.options = s.options || ['a', 'b']; s['default'] = s.options[0]; } if (v === 'table') s.columns = s.columns || [{ id: 'name', type: 'word', label: 'Name' }]; else delete s.columns; delete s.pick; draw(); T.selects(box.parentElement); }));
    var idf = inp(t('Short name for the blocks'), s.id, function () { }, { maxlength: 32, spellcheck: 'false' }); idf.querySelector('input').addEventListener('change', function (e) { var v = clean(e.target.value); if (v && !all2.some(function (x) { return x !== s && x.id === v; })) { used(s.id, v); s.id = v; } e.target.value = s.id; }); g.append(idf);
    if (s.type === 'number') g.append(inp(t('At least'), s.min, function (v) { if (v === '') delete s.min; else s.min = +v; }, { type: 'number', step: 'any' }), inp(t('At most'), s.max, function (v) { if (v === '') delete s.max; else s.max = +v; }, { type: 'number', step: 'any' }), inp(t('Standard'), s['default'], function (v) { s['default'] = +v; }, { type: 'number', step: 'any' }));
    else if (s.type === 'toggle') g.append(sel(t('Standard'), [['false', t('no')], ['true', t('yes')]], String(!!s['default']), function (v) { s['default'] = v === 'true'; }));
    else if (s.type === 'choice') { g.append(inp(t('Choices, separated by commas'), (s.options || []).join(', '), function (v) { s.options = v.split(',').map(function (x) { return x.trim(); }).filter(Boolean); if (s.options.indexOf(s['default']) < 0) s['default'] = s.options[0]; })); }
    else if (s.type !== 'webhook') {
      if (/^(word|words|lines|text)$/.test(s.type)) g.append(sel(t('How to enter it'), PICKS, s.pick || '', function (v) { if (v) s.pick = v; else delete s.pick; draw(); T.selects(box.parentElement); }));
      if (s.type === 'table') { var c = h('div.st-sub', null, h('b', { text: t('Columns') })); rows(c, function () { return s.columns; }, function (x, n, d2) { return settingRow(x, n, d2, s.columns, true); }, t('Add a column'), function () { s.columns.push({ id: free('column', s.columns.map(function (y) { return y.id; })), type: 'word', label: 'Name' }); }); g.append(c); }
      var many = Array.isArray(s['default']) || s.type === 'table', f = h(many ? 'textarea' : 'input', { rows: 3, spellcheck: 'false', autocomplete: 'off', 'data-pick': s.pick === 'items' || s.pick === 'item' ? s.pick : null }); f.value = s.type === 'table' ? JSON.stringify(s['default'] || [], null, 1) : many ? s['default'].join('\n') : s['default'] == null ? '' : s['default'];
      f.addEventListener('input', function () { if (s.type === 'table') { try { s['default'] = JSON.parse(f.value); f.setCustomValidity(''); } catch (e) { f.setCustomValidity('JSON'); } } else s['default'] = many ? f.value.split('\n').filter(function (x) { return x.trim() || s.type === 'lines'; }) : f.value; });
      g.append(h('div.mod-field.wide', null, h('span', { text: s.type === 'table' ? t('Standard rows (code)') : t('Standard') }), f)); if (s.pick === 'items' || s.pick === 'item') T.items(f, s.pick === 'item'); else if (/^(text|lines)$/.test(s.type)) T.rich(f);
    }
    g.append(inp(t('Help text'), s.help, function (v) { if (v) s.help = v; else delete s.help; }, { maxlength: 300 }));
    box.append(g, h('div.st-rx', null, i ? iconButton('arrow_upward', t('Move up'), function () { all2.splice(i - 1, 0, all2.splice(i, 1)[0]); draw(); T.selects(box.parentElement); }) : null, iconButton('delete', t('Delete'), function () { all2.splice(i, 1); draw(); }, '.danger')));
    return box;
  }
  function settings(tab) {
    var TABS = [['module', t('This module')], ['settings', t('Settings')], ['texts', t('Texts')], ['rights', t('Rights')], ['page', t('Own page')], ['code', t('Code')]];
    dialog(t('Settings of the module'), function (box, close) {
      box.closest('dialog').classList.add('big'); box.closest('dialog').addEventListener('close', function () { changed(); shelfDraw(); });
      var tabs = h('div.mod-cats'), body = h('div.st-body'); box.append(tabs, body);
      function open(x) {
        clear(tabs); TABS.forEach(function (y) { tabs.append(h('button.mod-cat', { type: 'button', 'aria-pressed': String(y[0] === x), text: y[1], onclick: function () { open(y[0]); } })); }); clear(body);
        if (x === 'module') {
          var id = inp(t('Short name (cannot be changed later)'), doc.id, function (v) { doc.id = v.toLowerCase().replace(/[^a-z0-9-]/g, ''); note().own = 1; }, { maxlength: 32, disabled: !isNew });
          body.append(h('div.mod-fields', null, inp(t('Name'), doc.name, function (v) { doc.name = v; }, { maxlength: 40 }), id, sel(t('Category'), ['Team', 'Teleport', 'Players', 'Server', 'Fun', 'Other'].map(function (c) { return [c, t(c)]; }), doc.category || 'Other', function (v) { doc.category = v; }), inp(t('Picture (a name from Material Symbols)'), doc.icon, function (v) { doc.icon = v; }, { maxlength: 40 }), inp(t('Author'), doc.author, function (v) { doc.author = v; }, { maxlength: 40 }), inp(t('Version'), doc.version, function (v) { doc.version = v; }, { maxlength: 24 })),
            inp(t('What does it do?'), doc.about, function (v) { doc.about = v; }, { maxlength: 300 }), h('label.mod-toggle', null, h('span', null, h('b', { text: t('Saved values of players can be the same on all servers') })), (function () { var c = h('input', { type: 'checkbox', onchange: function () { if (c.checked) doc.share = true; else delete doc.share; } }); c.checked = !!doc.share; return c; })(), h('i')));
        } else if (x === 'settings') {
          body.append(h('p.ops-note', { text: t('Settings can be changed later on the page of the module, without the builder.') }));
          rows(body, function () { return list('settings'); }, function (s, i, d) { return settingRow(s, i, d, doc.settings, false); }, t('Add a setting'), function () { list('settings').push({ id: free('amount', doc.settings.map(function (s) { return s.id; })), type: 'number', label: t('Amount'), 'default': 1 }); });
        } else if (x === 'texts') {
          var lang = ''; body.append(h('p.ops-note', { text: t('Texts for players that can be translated. Use them in a block with {texts.name}.') }));
          var langs = [['', t('Standard')]].concat(['de', 'es', 'fr', 'it', 'ja', 'ko', 'nl', 'pl', 'pt', 'ru', 'tr', 'zh', 'zh-tw'].map(function (l) { return [l, l]; })), part = h('div');
          body.append(sel(t('Language'), langs, '', function (v) { lang = v; fillTexts(); }), part);
          var fillTexts = function () {
            clear(part); doc.texts = doc.texts || {};
            rows(part, function () { return Object.keys(doc.texts); }, function (k, i, d) {
              var from = lang ? (doc.languages || {})[lang] || {} : doc.texts, f = h('input', { value: from[k] || '', placeholder: lang ? doc.texts[k] : '', autocomplete: 'off' });
              f.addEventListener('input', function () { if (!lang) doc.texts[k] = f.value; else { doc.languages = doc.languages || {}; doc.languages[lang] = doc.languages[lang] || {}; if (f.value) doc.languages[lang][k] = f.value; else delete doc.languages[lang][k]; } });
              var r = h('div.st-row', null, h('div.mod-field.wide', null, h('span', { text: k }), f), lang ? null : iconButton('delete', t('Delete'), function () { delete doc.texts[k]; Object.keys(doc.languages || {}).forEach(function (l) { delete doc.languages[l][k]; }); d(); }, '.danger')); T.rich(f); return r;
            }, t('Add a text'), function () { ask(t('Name of the text'), '', function (v) { if (doc.texts[v] == null) doc.texts[v] = '&f…'; fillTexts(); }); });
          }; fillTexts();
        } else if (x === 'rights') {
          body.append(h('p.ops-note', { text: t('Every command has its own right already. Here you add more, for example for a longer list of homes.') }));
          rows(body, function () { return list('permissions'); }, function (p, i, d) { return h('div.st-row', null, h('div.mod-fields', null, inp(t('Short name'), p.id, function (v) { p.id = v.toLowerCase().replace(/[^a-z0-9_-]/g, ''); }, { maxlength: 32 }), inp(t('Name in Dash'), p.label, function (v) { p.label = v; }, { maxlength: 80 }), sel(t('allowed for'), [['everyone', t('Everyone')], ['team', t('Team (operators)')], ['nobody', t('Nobody')]], p.who || 'team', function (v) { p.who = v; })), iconButton('delete', t('Delete'), function () { doc.permissions.splice(i, 1); d(); }, '.danger')); },
            t('Add a right'), function () { list('permissions').push({ id: free('extra', doc.permissions.map(function (p) { return p.id; })), label: 'Extra', who: 'team' }); });
        } else if (x === 'page') {
          var pg = h('textarea.st-code', { spellcheck: 'false', placeholder: '<h1>Hello</h1>' }); pg.value = doc.page || ''; pg.addEventListener('input', function () { if (pg.value.trim()) doc.page = pg.value; else delete doc.page; });
          body.append(h('p.ops-note', { text: t('Your own web page (HTML) on the page of the module. It runs in a closed frame without network. The values are in window.dashModule.') }), h('div.mod-field', null, pg));
        } else {
          var f = h('textarea.st-code', { spellcheck: 'false' }), warn = h('p.mod-warn', { hidden: true }, ico('error'), h('span')); f.value = JSON.stringify(doc, null, 2);
          body.append(h('p.ops-note', { text: t('The whole module as a file. Changes here change the blocks, and the other way round.') }), h('div.mod-field', null, f), warn, h('div.ops-row.mod-end', null, button('content_copy', t('Copy'), function () { f.select(); navigator.clipboard ? navigator.clipboard.writeText(f.value) : document.execCommand('copy'); toast(t('Copied')); }, '.ghost'), button('download', t('Download file'), function () { var a = h('a', { href: URL.createObjectURL(new Blob([f.value], { type: 'application/json' })), download: (doc.id || 'module') + '.json' }); a.click(); }, '.ghost'),
            button('check', t('Use it'), function () { try { var x2 = JSON.parse(f.value); if (!x2 || typeof x2 !== 'object' || Array.isArray(x2)) throw new Error(t('This is not an object.')); if (!isNew) x2.id = doc.id; doc = x2; close(); } catch (e) { warn.hidden = false; warn.lastChild.textContent = e.message; } }, '.fill')));
        }
        T.selects(body);
      }
      open(tab || 'module');
    });
  }

  // ================================================================== checking, saving, testing
  var checking, result = null, state = D.state, busy = false, lastLog = '', logTimer = null;
  function post(url, data) { return fetch(url, { method: 'POST', credentials: 'same-origin', headers: { Accept: 'application/json', 'Content-Type': 'application/x-www-form-urlencoded' }, body: new URLSearchParams(data).toString() }).then(function (r) { return r.json(); }); }
  function ready() {
    var d = copy(doc); LISTS.concat(['settings', 'permissions']).forEach(function (k) { if (Array.isArray(d[k]) && !d[k].length) delete d[k]; });
    d.format = 1; d.name = (d.name || '').trim() || t('My module'); d.about = (d.about || '').trim() || d.name; d.author = d.author || D.user; return d;
  }
  function slug(s) { var x = s.toLowerCase().replace(/ä/g, 'ae').replace(/ö/g, 'oe').replace(/ü/g, 'ue').replace(/ß/g, 'ss').normalize('NFD').replace(/[^a-z0-9]+/g, '-').replace(/^[^a-z]+|-+$/g, '').slice(0, 26); return x.length > 1 ? x : 'module'; }
  function checkSoon() { clearTimeout(checking); checking = setTimeout(check, 600); }
  function check() {
    var now = turn; if (isNew && !note().own) doc.id = free(slug(doc.name || 'module') + '', D.ids);
    return post('/api/modules/check', { file: JSON.stringify(ready()) }).then(function (r) { if (now === turn) { result = r; trouble(); bar(); } return r; }).catch(function () { result = null; bar(); });
  }
  /** Shows the block with the mistake. */
  function trouble() {
    all('.bad', plane).forEach(function (x) { x.classList.remove('bad'); }); if (!result || result.ok || !result.where) return;
    var o = doc; result.where.forEach(function (k) { o = o == null ? null : o[k]; }); if (!o) return;
    all('.bl,.tr-c,.tr-l', plane).forEach(function (b) { if (b.__step && b.__step.obj === o || b.__obj === o) b.classList.add('bad'); });
  }
  function words(m) { return String(m || '').replace(/^.*?\): /, ''); }
  function bar() {
    if (!top.firstChild) return;
    clear(status); status.className = 'st-ok' + (result && !result.ok ? ' no' : ''); status.append(ico(!result ? 'pending' : result.ok ? 'check_circle' : 'error'), h('span', { text: !result ? t('Checking') : result.ok ? t('No mistakes') : words(result.message) })); status.title = result && !result.ok ? result.message : '';
    undo.disabled = histAt < 1; redo.disabled = histAt >= hist.length - 1; title.textContent = doc.name || t('My module'); chip.hidden = !dirty;
  }
  status.addEventListener('click', function () { var b = plane.querySelector('.bad'); if (b) { if (trails) TR.select(b.__obj); show(b); b.classList.remove('shake'); void b.offsetWidth; b.classList.add('shake'); } else if (result && !result.ok) toast(result.message); });
  function save(to, tester) {
    if (busy) return Promise.reject(); busy = true;
    return check().then(function (r) {
      if (!r) throw t('That did not work. Please try again.'); if (!r.ok) { status.click(); throw r.message; }
      var v = /^(.*?)(\d+)$/.exec(doc.version || '1.0.0'); if (dirty && !isNew && v) doc.version = v[1] + (+v[2] + 1);
      if (!isNew && !dirty) return { ok: true };
      return post('/action', { action: 'modules_upload', file: JSON.stringify(ready()), 'new': isNew ? '1' : '' });
    }).then(function (r) {
      if (!r.ok) throw r.message; if (isNew) { isNew = false; try { localStorage.removeItem(KEY); } catch (e) { /* private window */ } history.replaceState(history.state, '', location.pathname.replace(/\/[^/]*$/, '/blocks') + '?id=' + doc.id); }
      hist[histAt] = JSON.stringify(doc); dirty = false; bar();
      if (!to || to === 'test' && state === 'ON' && tester == null) return { ok: true, message: t('Saved.') };
      return post('/action', to === 'test' ? { action: 'modules_state', id: doc.id, to: 'test', testers: tester } : { action: 'modules_state', id: doc.id, to: to });
    }).then(function (r) { if (!r.ok) throw r.message; if (to) state = to === 'test' ? 'TEST' : 'ON'; toast(r.message); busy = false; logOpen(!!to || !log.hidden); bar(); }).catch(function (m) { busy = false; bar(); if (m) toast(typeof m === 'string' ? m : t('That did not work. Please try again.')); throw m; });
  }
  function player() { try { return localStorage.getItem('dash-studio-player') || D.user; } catch (e) { return D.user; } }
  function askPlayer(title, go, label, more) {
    dialog(title, function (box, close) {
      var i = h('input', { value: player(), autocomplete: 'off' }), w = more ? h('input', { autocomplete: 'off', placeholder: more }) : null;
      function ok() { try { localStorage.setItem('dash-studio-player', i.value.trim()); } catch (e) { /* private window */ } close(); go(i.value.trim(), w ? w.value : ''); }
      box.append(h('p.ops-note', { text: t('When you try it alone, only you notice the module. Nothing can break.') }), h('label.mod-field', null, h('span', { text: t('Your name in Minecraft') }), i), w ? h('label.mod-field', null, h('span', { text: t('What is typed after the command') }), w) : '', h('div.ops-row.mod-end', null, button('science', label, ok, '.fill')));
      box.addEventListener('keydown', function (e) { if (e.key === 'Enter') ok(); }); setTimeout(function () { (w || i).focus(); }, 60);
    });
  }
  function test() { askPlayer(t('Try it alone first'), function (n) { save('test', n).catch(function () { }); }, t('Start the test')); }
  function play(kind, i) {
    var o = list(kind)[i], args = kind === 'commands' && (o.args || []).length ? o.args.map(function (a) { return a.name; }).join(' ') : '';
    function go(n, words2) { (state === 'TEST' || state === 'ON' ? dirty ? save('') : Promise.resolve() : save('test', n)).then(function () { return post('/action', { action: 'modules_play', id: doc.id, kind: kind, index: i, player: kind === 'timers' && o['for'] !== 'players' ? '' : n, words: words2 || '' }); }).then(function (r) { toast(r.message); logOpen(true); setTimeout(readLog, 400); }).catch(function () { }); }
    if (state && !args && player()) go(player()); else askPlayer(t('Run now'), go, t('Run now'), args);
  }
  function logOpen(on) { log.hidden = !on; clearInterval(logTimer); if (on) { readLog(); logTimer = setInterval(function () { if (!document.contains(stage)) { clearInterval(logTimer); return; } if (!document.hidden) readLog(); }, 2000); } }
  function readLog() {
    if (isNew) { clear(log.lastChild).append(h('p.ops-note', { text: t('Save the module first. Then you see here what it does.') })); return; }
    fetch('/api/modules/log?id=' + encodeURIComponent(doc.id), { credentials: 'same-origin' }).then(function (r) { return r.text(); }).then(function (x) {
      if (x === lastLog && log.lastChild.firstChild) return; lastLog = x; var b = clear(log.lastChild), l = JSON.parse(x).lines;
      l.forEach(function (n) { b.append(h('div' + (n.level === 'error' ? '.err' : ''), null, h('time', { text: new Date(+n.time).toLocaleTimeString([], { hour: '2-digit', minute: '2-digit', second: '2-digit' }) }), h('span', { text: n.text }))); }); if (!l.length) b.append(h('p.ops-note', { text: t('Nothing has happened yet.') }));
    }).catch(function () { /* the next try follows */ });
  }

  // ================================================================== the two views
  var trails = false, TR = root.__trails({ T: T, S: S, D: D, plane: plane, canvas: canvas, stage: stage, view: view, missing: D.missing, EVENTS: NEW_EVENTS, EV: EV, P: P, PB: PB, SV: SV, F: F, OPT: OPT, START: START, OFFER: OFFER, WORDS: WORDS, KNOWN: KNOWN, LEVEL: LEVEL, LISTS: LISTS, CMD_MORE: CMD_MORE,
    doc: function () { return doc; }, on: function () { return trails; }, selected: function () { return selected; }, setSelected: function (o) { selected = o; }, clip: function () { return clip; }, scope: function () { return scopeNow; }, setScope: function (s) { scopeNow = s; }, letGo: function () { press = null; fingers = {}; pinch = null; },
    copy: copy, read: read, write: write, isYes: isYes, where: where, emptyFor: emptyFor, kindOf: kindOf, note: note, list: list, changed: changed, stored: stored, locals: locals, person: person, people: people, offered: offered, value: value, choose: choose, ask: ask, pickPlace: pickPlace, pickWebhook: pickWebhook, pickRight: pickRight, argument: argument,
    soundName: soundName, clean: clean, rename: rename, free: free, hat: hat, stepMenu: stepMenu, hatMenu: hatMenu, drop: drop, move: move, show: show, play: play });
  /** The switch between Trails and Blocks. The module stays the same, only its picture changes. */
  function views(act) {
    var box = h('div.st-sw', { role: 'group', 'aria-label': t('How it looks') });
    [[true, 'route', 'Trails'], [false, 'extension', t('Blocks')]].forEach(function (v) { box.append(h('button', { type: 'button', 'aria-pressed': String(trails === v[0]), title: v[2], onclick: function () { if (trails === v[0]) return; look(v[0]); try { localStorage.setItem('dash-studio-view', v[0] ? 'trails' : 'blocks'); } catch (e) { /* private window */ } all('button', box).forEach(function (b, i) { b.setAttribute('aria-pressed', String(!i === trails)); }); act(); } }, ico(v[1]), h('span', { text: v[2] }))); });
    return box;
  }
  function look(on) { trails = on; stage.classList.toggle('trails', on); selected = null; lastSlot = null; }

  // ================================================================== start
  var undo = iconButton('undo', t('Undo'), function () { travel(-1); }), redo = iconButton('redo', t('Redo'), function () { travel(1); }), title = h('b'), chip = h('i.st-dot', { title: t('Not saved yet') });
  function size() { if (!document.contains(stage)) { window.removeEventListener('resize', size); return; } if (stage.classList.contains('full')) { stage.style.height = ''; return; } var phone = window.innerWidth < 760; stage.style.height = Math.max(440, window.innerHeight - stage.getBoundingClientRect().top - (phone ? 96 : 20)) + 'px'; }
  function full(on) { stage.classList.toggle('full', on); if (on) { stage.setAttribute('popover', 'manual'); stage.showPopover(); } else { if (stage.matches(':popover-open')) stage.hidePopover(); stage.removeAttribute('popover'); } all('.st-fs .material-symbols-rounded', stage).forEach(function (x) { x.textContent = on ? 'close_fullscreen' : 'open_in_full'; }); size(); }
  function open(d, fresh, name2) {
    doc = d; isNew = fresh; clear(stage); clear(top); hist = []; histAt = -1; selected = null; note();
    if (fresh && !doc.id) doc.id = 'module';
    top.append(h('a.ops-iconbtn', { href: '/modules' + (fresh ? '' : '/' + doc.id), 'aria-label': t('Back'), title: t('Back') }, ico('arrow_back')), h('button.st-name', { type: 'button', title: t('Settings of the module'), onclick: function () { settings('module'); } }, title, chip, ico('edit')), views(function () { drawAll(); fit(); }), status, h('span.st-gap'), undo, redo, iconButton('zoom_out', t('Smaller'), function () { zoom(1 / 1.2); }, '.st-w'), iconButton('zoom_in', t('Larger'), function () { zoom(1.2); }, '.st-w'), iconButton('grid_view', t('Tidy up'), tidy, '.st-w'), iconButton('receipt_long', t('Log'), function () { logOpen(log.hidden); }, '.st-r2'), iconButton('tune', t('Settings of the module'), function () { settings('settings'); }), iconButton('open_in_full', t('Full screen'), function () { full(!stage.classList.contains('full')); }, '.st-fs'),
      button('save', t('Save'), function () { save('').catch(function () { }); }, '.ghost.small.st-sv'), button('science', t('Try it'), test, '.small'), button('check_circle', t('Switch on'), function () { save('on').catch(function () { }); }, '.fill.small'));
    if (!palette.firstChild) buildPalette();
    if (!log.firstChild) log.append(h('div.st-lh', null, ico('receipt_long'), h('b', { text: t('What the module does') }), iconButton('close', t('Close'), function () { logOpen(false); })), h('div.mod-log'));
    stage.append(top, h('div.st-main', null, palette, h('div.st-right', null, canvas, log), TR.panel), h('button.st-fab', { type: 'button', onclick: function () { palette.classList.add('open'); } }, ico('add'), h('span', { text: t('Blocks') })));
    size(); if (window.innerWidth < 760) full(true); drawAll(); snapshot(); dirty = !!name2; shelfDraw(); fit(); bar(); check();
  }
  function empty() { return { format: 1, id: '', name: t('My module'), version: '1.0.0', author: D.user, about: '', icon: 'extension', category: 'Other', commands: [{ name: 'hello', 'do': [{ tell: '&aHello &f{player.name}&a!' }, { sound: 'entity.player.levelup' }] }] }; }
  function start() {
    var draft = null, grid = h('div.mod-choices.big'); try { draft = JSON.parse(localStorage.getItem(KEY)); } catch (e) { /* none */ }
    if (draft && draft.format) grid.append(h('button.draft', { type: 'button', onclick: function () { open(draft, true, true); } }, ico('edit_note'), h('span', null, h('b', { text: t('Continue your draft') }), h('small', { text: draft.name }))));
    grid.append(h('button', { type: 'button', onclick: function () { open(empty(), true); } }, ico('add_circle'), h('span', null, h('b', { text: t('Start empty') }), h('small', { text: t('With one small command to begin with.') }))));
    D.examples.forEach(function (x) { grid.append(h('button', { type: 'button', onclick: function () { var m = copy(x.module); m.author = D.user; m.name = t(x.name); m.about = t(x.about); m.id = free(m.id, D.ids); open(m, true); } }, ico(x.icon), h('span', null, h('b', { text: t(x.name) }), h('small', { text: t(x.about) })))); });
    var head = h('h3.mod-h'), sub = h('p.ops-sub');
    function name2() { head.textContent = trails ? 'Trails' : t('Block builder'); sub.textContent = trails ? t('Every step is a card. Follow the line from the start to the result. A click on a card shows its settings, a plus adds the next card.') : t('Put blocks together like in Scratch. Everything a module can do is possible here. Start with an example and look how it works.'); }
    name2(); stage.append(h('section.ops-card.st-start', null, views(name2), head, sub, grid, h('p.ops-note', null, t('You want it easier?') + ' ', h('a', { href: '/modules/build', text: t('Open the simple builder') }))));
  }
  window.addEventListener('beforeunload', function (e) { if (dirty && !isNew && document.contains(stage)) e.preventDefault(); });
  window.addEventListener('resize', size);
  var way = new URLSearchParams(location.search).get('view'); try { way = way || localStorage.getItem('dash-studio-view'); } catch (e) { /* private window */ } look(way !== 'blocks');
  var handed = null; try { handed = JSON.parse(sessionStorage.getItem('dash-studio-open')); sessionStorage.removeItem('dash-studio-open'); } catch (e) { /* none */ }
  if (handed && handed.module) { if (handed.id) { handed.module.id = handed.id; } open(handed.module, !handed.id, true); }
  else if (D.module) { if (D.copy) { var m = D.module; m.id = free(m.id + '-2', D.ids); m.name = (m.name + ' 2').slice(0, 40); m.version = '1.0.0'; m.author = D.user; note.call(null, doc = m); note().own = 1; } open(D.module, D.copy); }
  else start();
})();
