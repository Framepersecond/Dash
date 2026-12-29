# Building Dash modules

A module is one JSON file. It has no program code: you put ready-made steps together, and Dash runs them. The same file works on
Paper, NeoForge and Fabric.

1. In Dash, open **Modules** and download the example file.
2. Change it with any text editor.
3. Add it under **Your own modules**. Dash checks the file and tells you what is wrong and where.
4. Press **Try it alone first** and enter your own player name. Only you notice the module, it uses separate data, and console commands are
   only written to the log. When it works, press **Switch on for everyone**.

To change a module, add the new file again. Settings and data stay.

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
| `lists` | Lists on the page of the module, with buttons. |
| `texts`, `languages` | Texts for players, and their translations. |
| `page` | Optional: your own HTML page. |
| `share` | `true`: admins can keep `data.player` the same on all servers of one NeoDash. |

The key `"//"` can hold a comment anywhere.

## Settings

`{"id": "max", "type": "number", "label": "Homes per player", "help": "...", "default": 3, "min": 1, "max": 100}`

Types: `text` (one line with colours and values), `lines` (several), `number`, `toggle`, `choice` (with `options`), `word`, `words`
(plain text without values), `commands` (console commands, only for the step `run`) and `table` (rows, with `columns`).
`"pick": "items"` (or `item`, `sound`, `worlds`) lets admins choose from pictures or names instead of typing.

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

`{"seconds": 10, "for": "players", "do": [...]}` runs for every player, with `"for": "server"` once.

## Steps

Every step can have `"when": "formula"`. Steps for players work on the player who started them, or on `"for": "formula"`.

| Step | What it does |
| --- | --- |
| `{"tell": "text"}` | Message to the player. |
| `{"fail": "text"}` | Message, then the end. |
| `{"broadcast": "text", "node": "use"}` | Message to all, or only to those with a right. |
| `{"if": "formula", "then": [...], "else": [...]}` | A decision. |
| `{"each": "name", "in": "list", "do": [...]}` | Repeat for every value. |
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
| `{"sidebar": "title", "lines": "settings.lines"}`, `{"sidebar": false}` | Board on the right. |
| `{"tablist": "text above", "footer": "text below"}`, `{"tabname": "text"}` | Player list. |
| `{"open": "workbench"}` | Also `enderchest` and `trash`. |
| `{"menu": "title", "items": [{"item": "'diamond'", "name": "text", "lore": "text", "do": [...]}]}` | A menu to click on. A button can also have `"each": "row", "in": "settings.goods"` (one button per entry), `"slot": "5"`, `"when"` and `"close": true`. `click` is left, right or shift. |
| `{"earn": "100"}`, `{"charge": "50", "else": [...]}` | Money. When there is not enough, `else` runs and the run ends. |
| `{"take": "'diamond 3'", "else": [...]}` | Takes items, in the same way. |
| `{"perform": "spawn"}` | The player runs a command, with their own rights. |
| `{"kick": "text"}`, `{"skipnight": true}`, `{"log": "text"}` | Kick, skip the night, write to the module's log. |

## Texts and formulas

Texts can contain colours (`&a`, `&#ff8800`), values (`{player.name}`) and links: `[[Click me|/spawn]]`. Write `{{` for a brace. What
players type is always inserted as plain text.

Formulas know `+ - * / %`, `== != < <= > >=`, `&& || !`, `a ? b : c`, `'text'`, `[lists]`, `a.b` and `a[b]`.

| Name | Contains |
| --- | --- |
| `player` | `name id world x y z place health maxhealth food level ping mode op flying canfly sneaking sleeping vanished frozen god idle playtime kills deaths money balance` |
| `settings`, `texts` | Your settings and texts. |
| `data.player`, `data.server`, `data.all` | Saved values: of the player, of the server, and of everybody (rows with `id`, `name` and `data`). |
| `session.player`, `session.server` | Values until the player leaves or the module stops. |
| `server` | `online max tps world worlds time night bank` |

Functions: `count has keys values entries first last join split where sort top nested pick plus lower upper trim contains starts ends
replace slice round floor min max abs number text random time now date either id distance place color plain online player can dataof sessionof
inventory money price richest command`

Examples: `where(online(), 'sleeping')`, `can(player, 'others')`, `dataof(target).points`, `time(90)` gives `1m 30s`,
`top(data.all, 'data.points', 10)`.

## Your own page

`page` is a complete HTML page with its own look. It runs in a closed frame: no access to Dash, no cookies and no network. The object
`dashModule` holds `name`, `version`, `state`, `settings` and `data` (the values in `data.server`).

## Limits

A run ends after 10,000 steps or 100 ms (waiting does not count). After 20 errors in a minute Dash switches the module off and shows why.
