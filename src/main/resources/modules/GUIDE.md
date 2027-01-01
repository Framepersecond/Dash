# Building Dash modules

A module is one JSON file. It has no program code: you put ready-made steps together, and Dash runs them. The same file works on
Paper, NeoForge and Fabric.

1. In Dash, open **Modules** and download the example file.
2. Change it with any text editor.
3. Add it under **Your own modules**. Dash checks the file and tells you what is wrong and where.
4. Press **Try it alone first** and enter your own player name. Only you notice the module, it uses separate data, and console commands are
   only written to the log. When it works, press **Switch on for everyone**.

To change a module, add the new file again. Settings and data stay.

You do not have to write the file yourself: the **advanced builder** opens every module and shows it as cards joined by lines (**Trails**) or as blocks. Its button **Code** shows the
file.

## The file

| Key | Meaning |
| --- | --- |
| `format` | Always `1`. |
| `id` | Short name, for example `lucky-coin`: a-z, 0-9 and `-`. It never changes. |
| `name`, `version`, `author`, `about` | Shown in Dash. |
| `icon` | A name from Google's Material Symbols, for example `redeem`. |
| `category` | `Team`, `Teleport`, `Players`, `Server`, `Fun` or `Other`. |
| `settings` | What admins can change in Dash. |
| `permissions` | Extra rights: `{"id": "others", "label": "Use it for others", "who": "team"}`. |
| `commands`, `events`, `timers` | When something happens. |
| `blocks` | Your own steps with a name, see below. |
| `lists` | Lists on the page of the module, with buttons. |
| `texts`, `languages` | Texts for players, and their translations. |
| `page` | Optional: your own HTML page. |
| `share` | `true`: admins can keep `data.player` the same on all servers of one NeoDash. |

The key `"//"` can hold a comment anywhere.

## Settings

`{"id": "max", "type": "number", "label": "Homes per player", "help": "...", "default": 3, "min": 1, "max": 100}`

Types: `text` (one line with colours and values), `lines` (several), `number`, `toggle`, `choice` (with `options` and `names`), `word`, `words`
(plain text without values), `commands` (console commands, only for the step `run`) and `table` (rows, with `columns`).
`webhook` is the secret address of a Discord channel, only for the step `discord`.
`"pick": "items"` (or `item`, `sound`, `worlds`, `group`) lets admins choose from pictures or names instead of typing.

## Commands, events and timers

```json
{ "name": "heal", "aliases": ["h"], "about": "Fill up all hearts", "who": "team", "cooldown": "60",
  "args": [{ "name": "target", "type": "player", "optional": true }],
  "do": [{ "heal": true, "for": "either(target, player)" }] }
```

* `who`: `everyone`, `team` (operators) or `nobody`. Admins can change it. Permission plugins can use `dash.module.<id>.<command>`.
* `args` types: `word`, `number`, `player`, `account` (a player with money, online or not), and `text` for everything that follows. `suggest` is a formula with a list.
* `console: true` allows the command in the console. There, `player` is empty.
* `cooldown` is a formula with seconds. The permission `nowait` skips it.

`{"on": "join", "do": [...]}`. Events and their values:

| Event | Values |
| --- | --- |
| `start`, `stop` | The module is switched on or off. |
| `join` | `event.first`. The step `message` changes the join message. |
| `quit`, `death` | `event.place`, `event.killer` and `event.text` at a death. `message` changes the message. |
| `chat` | `event.message`. Use `format` for the look or `cancel` to stop it. |
| `respawn` | `event.bed` |
| `teleport` | `event.from`, `event.to` |
| `bed`, `sneak` | `event.sneaking` |
| `break`, `place` | `event.block`, `event.place` |
| `click` | A right click: `event.block`, `event.item`, `event.place`. |
| `attack`, `talk`, `kill` | `event.type`, `event.name`, `event.place`, and `event.player` when it was a player. |
| `hurt` | `event.amount`, `event.cause`, `event.type`, `event.player` |
| `eat`, `craft`, `pickup`, `drop`, `fish` | `event.item`, `event.amount` |
| `advancement` | `event.title`, `event.id` |
| `typed` | Any command: `event.command`, `event.text`. Passwords are never passed on. |
| `level`, `world` | `event.from`, `event.to` |
| `sprint`, `swim`, `glide` | `event.on` |
| `day`, `night` | The day or the night begins. |
| `enter`, `leave` | Needs `"area": "around(data.server.spot, 10)"`. |
| `signal` | Needs `"name": "go"`. The value is `event.value`. |

`{"seconds": 10, "for": "players", "do": [...]}` runs for every player, with `"for": "server"` once.
`{"at": ["18:00"], "days": ["fri", "sat"], "do": [...]}` runs at times of the day.

The step `cancel` also stops `break`, `place`, `click`, `attack`, `talk`, `hurt` and `typed`. Every event can have `"when": "formula"`.

## Steps

Every step can have `"when": "formula"`. Steps for players work on the player who started them, or on `"for": "formula"`.

| Step | What it does |
| --- | --- |
| `{"tell": "text"}` | Message to the player. |
| `{"fail": "text"}` | Message, then the end. |
| `{"broadcast": "text", "node": "use"}` | Message to all, or only to those with a right. |
| `{"if": "formula", "then": [...], "else": [...]}` | A decision. |
| `{"each": "name", "in": "list", "do": [...]}` | Repeat for every value. |
| `{"repeat": "5", "as": "i", "do": [...]}`, `{"while": "formula", "do": [...]}` | Repeat some times, or as long as something is true. `break` leaves the loop, `next` goes on with the next round. |
| `{"later": "10", "do": [...]}` | Does something later, without waiting for it. |
| `{"send": "go", "with": "5"}` | Starts all `signal` events with this name in the module. |
| `{"call": "name", "with": {"who": "player"}, "into": "result"}` | Runs your own block. `answer` gives back a value: `{"answer": "5"}`. |
| `{"let": "name", "be": "formula"}` | Remember a value for this run. |
| `{"set": "data.player.points", "to": "5"}` | Save a value. `add` (with `by`) counts up, `remove` deletes. |
| `{"wait": "3"}`, `{"stop": true}` | Wait some seconds, or end here. |
| `{"command": "give {player.name} bread"}` | Console command. The first word is fixed; commands such as `op` or `stop` are not allowed. |
| `{"run": "settings.commands"}` | Console commands from a setting. |
| `{"teleport": "place", "who": "player", "warmup": "3", "warmupText": "...", "movedText": "..."}` | Teleport to a place or a player. |
| `{"spread": "5000", "min": "500", "world": "'world'"}` | Teleport to a random safe place. |
| `heal`, `feed`, `fly`, `god`, `freeze`, `vanish` | On or off with a formula: `{"fly": "true"}`. |
| `{"speed": "3"}`, `{"mode": "adventure"}` | Speed from 1 to 10, game mode. |
| `{"give": "'diamond_sword 1 sharpness:2 name:My_Sword'"}` | One item or a list. |
| `{"effect": "minecraft:speed", "seconds": "30", "level": "2"}` | Potion effect. |
| `{"title": "text", "subtitle": "text", "seconds": "3"}`, `{"actionbar": "text"}` | Text on the screen. |
| `{"sound": "entity.player.levelup", "volume": "1", "pitch": "1"}` | Sound. |
| `{"bossbar": "text", "color": "red", "progress": "50"}`, `{"bossbar": false}` | Bar at the top. |
| `{"particle": "heart", "at": "player.place", "count": "10", "spread": "0.5", "motion": "0"}` | Particles. |
| `{"sidebar": "title", "lines": "settings.lines", "animation": "wave"}`, `{"sidebar": false}` | Board on the right. The title can move: `wave`, `rainbow`, `blink` or `type`. |
| `{"tablist": "text above", "footer": "text below"}`, `{"tabname": "text"}` | Player list. |
| `{"nametag": "&6[VIP] ", "suffix": "text", "order": "10"}`, `{"nametag": false}` | Text around the name, above the head and in the player list. A lower `order` is higher in the list. |
| `{"nick": "&dFoxy"}`, `{"nick": false}` | Shows the player to others with another name. |
| `{"skin": "Notch", "else": [...]}`, `{"skin": false}` | Skin of a Minecraft account, or an own one with `value` and `signature`. Without such an account `else` runs. |
| `{"rank": "vip", "days": "30"}`, `{"unrank": "vip"}` | Gives or takes a rank of the module **Ranks**. A player can only give ranks below the own one. |
| `{"dash": "maintenance on"}` | Something in Dash: `maintenance`, `restart`, `backup`, `announce`, `switch`, `kick` or `ticket`. The player needs a linked Dash account that may do it. |
| `{"open": "workbench"}` | Also `enderchest` and `trash`. |
| `{"menu": "title", "items": [{"item": "'diamond'", "name": "text", "lore": "text", "do": [...]}]}` | A menu to click on. A button can also have `"each": "row", "in": "settings.goods"` (one button per entry), `"slot": "5"`, `"when"` and `"close": true`. `click` is left, right or shift. |
| `{"earn": "100"}`, `{"charge": "50", "else": [...]}` | Money. When there is not enough, `else` runs and the run ends. |
| `{"take": "'diamond 3'", "else": [...]}` | Takes items, in the same way. |
| `{"perform": "spawn"}` | The player runs a command, with their own rights. |
| `{"health": "20"}`, `{"food": "20"}`, `{"levels": "5"}`, `{"xp": "50"}` | Set hearts, hunger and level, give experience. |
| `{"hurt": "4"}`, `{"burn": "3"}`, `{"push": "1", "forward": "0.5"}` | Hurt, burn for some seconds, throw up and forward. |
| `{"equip": "'iron_helmet'", "slot": "'head'"}`, `{"clearitems": true}` | Put on an item, empty the inventory. |
| `{"respawnpoint": "player.place"}` | Where the player respawns. |
| `{"block": "stone", "at": "place"}`, `{"fill": "glass", "from": "place", "to": "place"}` | Change blocks, up to 20,000 at once. |
| `{"summon": "zombie", "at": "place", "count": "3", "name": "text"}`, `{"drop": "'diamond 3'", "at": "place"}` | Create creatures, drop items. |
| `{"explode": "2", "at": "place", "breaks": "false"}`, `{"lightning": "place", "harm": "false"}` | Explosion and lightning. |
| `{"weather": "rain"}`, `{"clock": "18:00"}` | Weather (clear, rain, thunder) and time of the game. |
| `{"discord": "text", "to": "settings.channel", "name": "text"}` | Message to a Discord channel. |
| `{"kick": "text"}`, `{"skipnight": true}`, `{"log": "text"}` | Kick, skip the night, write to the module's log. |

## Texts and formulas

Texts can contain colours (`&a`, `&#ff8800`), values (`{player.name}`) and links: `[[Click me|/spawn]]`. Write `{{` for a brace. What
players type is always inserted as plain text. A text or a line that begins with `{?player.op}` is only there while this formula is true.

Formulas know `+ - * / %`, `== != < <= > >=`, `&& || !`, `a ? b : c`, `'text'`, `[lists]`, `a.b` and `a[b]`.

| Name | Contains |
| --- | --- |
| `player` | `name id world x y z place health maxhealth food level ping mode op flying canfly sneaking sleeping vanished frozen god idle playtime kills deaths money balance biome item itemname itemamount offhand below target targetplace sprinting swimming gliding burning wet ground riding exp freeslots mobkills rank rankid ranks rankplace prefix suffix role team teamtag nick nickname realname` |
| `settings`, `texts` | Your settings and texts. |
| `data.player`, `data.server`, `data.all` | Saved values: of the player, of the server, and of everybody (rows with `id`, `name` and `data`). |
| `session.player`, `session.server` | Values until the player leaves or the module stops. |
| `server` | `online max tps world worlds time night weather bank` |

Functions: `count has keys values entries first last join split where sort top nested pick plus lower upper trim contains starts ends
replace slice round floor min max abs number text random time now date either id distance place color plain online player can dataof sessionof
inventory money price richest command known ranks hasrank mayrank`

Numbers and texts: `ceil sqrt power sin cos sum average commas short bar times title isnumber`. Lists: `range reverse shuffle unique without find part map luck`.
Places: `offset ahead center area around inside block biome surface mobs near`. Items: `carries`.

Examples: `where(online(), 'sleeping')`, `can(player, 'others')`, `dataof(target).points`, `time(90)` gives `1m 30s`,
`top(data.all, 'data.points', 10)`,
`inside(player, around(data.server.spot, 20))`, `luck(settings.prizes, 'luck')`.

## Your own blocks

```json
"blocks": [{ "name": "reward", "args": ["who", "amount"], "do": [
  { "earn": "amount", "for": "who" },
  { "answer": "who.money" }] }]
```

Use it with `{"call": "reward", "with": {"who": "player", "amount": "10"}}`. Values you remember inside stay inside.

## Your own page

`page` is a complete HTML page with its own look. It runs in a closed frame: no access to Dash, no cookies and no network. The object
`dashModule` holds `name`, `version`, `state`, `settings` and `data` (the values in `data.server`).

## Limits

A run ends after 10,000 steps or 100 ms (waiting does not count). After 20 errors in a minute Dash switches the module off and shows why.
