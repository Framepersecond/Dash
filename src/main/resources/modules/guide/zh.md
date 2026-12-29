# 制作 Dash 模块

一个模块就是一个 JSON 文件。它不含程序代码：你把现成的步骤组合起来，由 Dash 执行。同一个文件可在 Paper、NeoForge 和 Fabric 上使用。

1. 在 Dash 中打开**模块**，下载示例文件。
2. 用任意文本编辑器修改它。
3. 在**你自己的模块**下添加它。Dash 会检查文件，并告诉你哪里有什么问题。
4. 点击**先自己试试**，输入你自己的玩家名。只有你会注意到这个模块，它使用单独的数据，控制台命令只会写入日志。运行正常后，点击**为所有人开启**。

要修改模块，请再次添加新文件。设置和数据会保留。

## 文件

| 键 | 含义 |
| --- | --- |
| `format` | 始终为 `1`。 |
| `id` | 简短名称，例如 `lucky-coin`：a-z、0-9 和 `-`。它永远不变。 |
| `name`, `version`, `author`, `about` | 显示在 Dash 中。 |
| `icon` | Google Material Symbols 中的名称，例如 `redeem`。 |
| `category` | `Team`、`Teleport`、`Players`、`Server`、`Fun` 或 `Other`。 |
| `settings` | 管理员可以在 Dash 中更改的内容。 |
| `permissions` | 额外权限：`{"id": "others", "label": "Use it for others", "who": "team"}`。 |
| `commands`, `events`, `timers` | 事情何时发生。 |
| `lists` | 模块页面上带按钮的列表。 |
| `texts`, `languages` | 给玩家看的文本及其翻译。 |
| `page` | 可选：你自己的 HTML 页面。 |
| `share` | `true`：管理员可以让 `data.player` 在同一个 NeoDash 的所有服务器上保持一致。 |

键 `"//"` 可以在任何位置写注释。

## 设置

`{"id": "max", "type": "number", "label": "Homes per player", "help": "...", "default": 3, "min": 1, "max": 100}`

类型：`text`（一行，可用颜色和值）、`lines`（多行）、`number`、`toggle`、`choice`（配合 `options`）、`word`、`words`（不含值的纯文本）、`commands`（控制台命令，仅用于步骤 `run`）和 `table`（多行数据，配合 `columns`）。`"pick": "items"`（或 `item`、`sound`、`worlds`）让管理员从图片或名称中选择，而不用手动输入。

## 命令、事件和计时器

```json
{ "name": "heal", "aliases": ["h"], "about": "Fill up all hearts", "who": "team", "cooldown": "60",
  "args": [{ "name": "target", "type": "player", "optional": true }],
  "do": [{ "heal": true, "for": "either(target, player)" }] }
```

* `who`：`everyone`、`team`（管理员 OP）或 `nobody`。管理员可以更改。权限插件可以使用 `dash.module.<id>.<command>`。
* `args` 的类型：`word`、`number`、`player`、`account`（有钱包记录的玩家，在线与否均可），以及接收后面全部内容的 `text`。`suggest` 是返回列表的公式。
* `console: true` 允许在控制台使用该命令。此时 `player` 为空。
* `cooldown` 是表示秒数的公式。拥有权限 `nowait` 则无需等待。

`{"on": "join", "do": [...]}`。事件及其值：

| 事件 | 值 |
| --- | --- |
| `start`, `stop` | 模块被开启或关闭。 |
| `join` | `event.first`。步骤 `message` 可更改加入消息。 |
| `quit`, `death` | 死亡时有 `event.place`、`event.killer` 和 `event.text`。`message` 可更改消息。 |
| `chat` | `event.message`。用 `format` 设置外观，或用 `cancel` 阻止消息。 |
| `respawn` | `event.bed` |
| `teleport` | `event.from`, `event.to` |
| `bed`, `sneak` | `event.sneaking` |

`{"seconds": 10, "for": "players", "do": [...]}` 会对每个玩家运行，使用 `"for": "server"` 则只运行一次。

## 步骤

每个步骤都可以有 `"when": "formula"`。针对玩家的步骤作用于触发它的玩家，或作用于 `"for": "formula"`。

| 步骤 | 作用 |
| --- | --- |
| `{"tell": "text"}` | 给玩家的消息。 |
| `{"fail": "text"}` | 发送消息，然后结束。 |
| `{"broadcast": "text", "node": "use"}` | 给所有人的消息，或只给拥有某权限的人。 |
| `{"if": "formula", "then": [...], "else": [...]}` | 条件判断。 |
| `{"each": "name", "in": "list", "do": [...]}` | 对每个值重复执行。 |
| `{"let": "name", "be": "formula"}` | 在本次运行中记住一个值。 |
| `{"set": "data.player.points", "to": "5"}` | 保存一个值。`add`（配合 `by`）累加，`remove` 删除。 |
| `{"wait": "3"}`, `{"stop": true}` | 等待几秒，或在此结束。 |
| `{"command": "give {player.name} bread"}` | 控制台命令。第一个词是固定的；不允许 `op` 或 `stop` 之类的命令。 |
| `{"run": "settings.commands"}` | 来自设置的控制台命令。 |
| `{"teleport": "place", "who": "player", "warmup": "3", "warmupText": "...", "movedText": "..."}` | 传送到某个地点或玩家。 |
| `{"spread": "5000", "min": "500", "world": "'world'"}` | 传送到随机的安全地点。 |
| `heal`, `feed`, `fly`, `god`, `freeze`, `vanish` | 用公式开启或关闭：`{"fly": "true"}`。 |
| `{"speed": "3"}`, `{"mode": "adventure"}` | 1 到 10 的速度，游戏模式。 |
| `{"give": "'diamond_sword 1 sharpness:2 name:My_Sword'"}` | 一个物品或一个列表。 |
| `{"effect": "minecraft:speed", "seconds": "30", "level": "2"}` | 药水效果。 |
| `{"title": "text", "subtitle": "text", "seconds": "3"}`, `{"actionbar": "text"}` | 屏幕上的文本。 |
| `{"sound": "entity.player.levelup", "volume": "1", "pitch": "1"}` | 声音。 |
| `{"sidebar": "title", "lines": "settings.lines"}`, `{"sidebar": false}` | 右侧的面板。 |
| `{"tablist": "text above", "footer": "text below"}`, `{"tabname": "text"}` | 玩家列表。 |
| `{"open": "workbench"}` | 也可以是 `enderchest` 和 `trash`。 |
| `{"menu": "title", "items": [{"item": "'diamond'", "name": "text", "lore": "text", "do": [...]}]}` | 可点击的菜单。按钮还可以带有 `"each": "row", "in": "settings.goods"`（每个条目一个按钮）、`"slot": "5"`、`"when"` 和 `"close": true`。`click` 表示左键、右键或 Shift 点击。 |
| `{"earn": "100"}`, `{"charge": "50", "else": [...]}` | 金钱。钱不够时会执行 `else`，然后流程结束。 |
| `{"take": "'diamond 3'", "else": [...]}` | 以同样的方式拿走物品。 |
| `{"perform": "spawn"}` | 让玩家以自己的权限执行一条命令。 |
| `{"kick": "text"}`, `{"skipnight": true}`, `{"log": "text"}` | 踢出、跳过夜晚、写入模块日志。 |

## 文本和公式

文本可以包含颜色（`&a`、`&#ff8800`）、值（`{player.name}`）和链接：`[[Click me|/spawn]]`。花括号请写成 `{{`。玩家输入的内容始终作为纯文本插入。

公式支持 `+ - * / %`、`== != < <= > >=`、`&& || !`、`a ? b : c`、`'text'`、`[lists]`、`a.b` 和 `a[b]`。

| 名称 | 包含 |
| --- | --- |
| `player` | `name id world x y z place health maxhealth food level ping mode op flying canfly sneaking sleeping vanished frozen god idle playtime kills deaths money balance` |
| `settings`, `texts` | 你的设置和文本。 |
| `data.player`, `data.server`, `data.all` | 保存的值：玩家的、服务器的，以及所有人的（每行包含 `id`、`name` 和 `data`）。 |
| `session.player`, `session.server` | 在玩家离开或模块停止之前有效的值。 |
| `server` | `online max tps world worlds time night bank` |

函数：`count has keys values entries first last join split where sort top nested pick plus lower upper trim contains starts ends replace slice round floor min max abs number text random time now date either id distance place color plain online player can dataof sessionof inventory money price richest command`

示例：`where(online(), 'sleeping')`、`can(player, 'others')`、`dataof(target).points`、`time(90)` 得到 `1m 30s`、`top(data.all, 'data.points', 10)`。

## 你自己的页面

`page` 是一个有自己外观的完整 HTML 页面。它在封闭的框架中运行：不能访问 Dash，没有 Cookie，也没有网络。对象 `dashModule` 包含 `name`、`version`、`state`、`settings` 和 `data`（`data.server` 中的值）。

## 限制

一次运行在 10,000 个步骤或 100 毫秒后结束（等待时间不计）。一分钟内出现 20 次错误后，Dash 会关闭模块并显示原因。
