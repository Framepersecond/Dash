# 制作 Dash 模块

一个模块就是一个 JSON 文件。它不含程序代码：你把现成的步骤组合起来，由 Dash 执行。同一个文件可在 Paper、NeoForge 和 Fabric 上使用。

1. 在 Dash 中打开**模块**，下载示例文件。
2. 用任意文本编辑器修改它。
3. 在**你自己的模块**下添加它。Dash 会检查文件，并告诉你哪里有什么问题。
4. 点击**先自己试试**，输入你自己的玩家名。只有你会注意到这个模块，它使用单独的数据，控制台命令只会写入日志。运行正常后，点击**为所有人开启**。

要修改模块，请再次添加新文件。设置和数据会保留。

你不必自己写文件：**高级制作器**能打开任何模块，并以连线卡片（**Trails**）或积木形式显示。它的**代码**按钮可以显示文件。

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
| `blocks` | 你自己命名的步骤，见下文。 |
| `lists` | 模块页面上带按钮的列表。 |
| `texts`, `languages` | 给玩家看的文本及其翻译。 |
| `page` | 可选：你自己的 HTML 页面。 |
| `share` | `true`：管理员可以让 `data.player` 在同一个 NeoDash 的所有服务器上保持一致。 |

键 `"//"` 可以在任何位置写注释。

## 设置

`{"id": "max", "type": "number", "label": "Homes per player", "help": "...", "default": 3, "min": 1, "max": 100}`

类型：`text`（一行，可用颜色和值）、`lines`（多行）、`number`、`toggle`、`choice`（可配合 `options` 和 `names`）、`word`、`words`（不含值的纯文本）、`commands`（控制台命令，仅用于步骤 `run`）和 `table`（多行条目，配合 `columns`）。`webhook` 是 Discord 频道的秘密网址，仅用于步骤 `discord`。`"pick": "items"`（或 `item`、`sound`、`worlds`、`group`）让管理员从图片或名称中选择，无需输入。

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
| `break`, `place` | `event.block`, `event.place` |
| `click` | 点击右键：`event.block`、`event.item`、`event.place`。 |
| `attack`, `talk`, `kill` | `event.type`、`event.name`、`event.place`，如果对方是玩家还有 `event.player`。 |
| `hurt` | `event.amount`, `event.cause`, `event.type`, `event.player` |
| `eat`, `craft`, `pickup`, `drop`, `fish` | `event.item`, `event.amount` |
| `advancement` | `event.title`, `event.id` |
| `typed` | 任意命令：`event.command`、`event.text`。密码绝不会传递。 |
| `level`, `world` | `event.from`, `event.to` |
| `sprint`, `swim`, `glide` | `event.on` |
| `day`, `night` | 天亮或天黑时。 |
| `enter`, `leave` | 需要 `"area": "around(data.server.spot, 10)"`。 |
| `signal` | 需要 `"name": "go"`。值为 `event.value`。 |

`{"seconds": 10, "for": "players", "do": [...]}` 会对每个玩家运行，使用 `"for": "server"` 则只运行一次。`{"at": ["18:00"], "days": ["fri", "sat"], "do": [...]}` 在一天中的指定时间运行。

步骤 `cancel` 还能阻止 `break`、`place`、`click`、`attack`、`talk`、`hurt` 和 `typed`。每个事件都可以有 `"when": "formula"`。

## 步骤

每个步骤都可以有 `"when": "formula"`。针对玩家的步骤作用于触发它的玩家，或作用于 `"for": "formula"`。

| 步骤 | 作用 |
| --- | --- |
| `{"tell": "text"}` | 给玩家的消息。 |
| `{"fail": "text"}` | 发送消息，然后结束。 |
| `{"broadcast": "text", "node": "use"}` | 给所有人的消息，或只给拥有某权限的人。 |
| `{"if": "formula", "then": [...], "else": [...]}` | 条件判断。 |
| `{"each": "name", "in": "list", "do": [...]}` | 对每个值重复执行。 |
| `{"repeat": "5", "as": "i", "do": [...]}`, `{"while": "formula", "do": [...]}` | 重复若干次，或只要条件成立就一直重复。`break` 退出循环，`next` 进入下一轮。 |
| `{"later": "10", "do": [...]}` | 稍后执行某件事，但不等待它。 |
| `{"send": "go", "with": "5"}` | 启动模块中所有使用此名称的 `signal` 事件。 |
| `{"call": "name", "with": {"who": "player"}, "into": "result"}` | 运行你自己的积木。`answer` 返回一个值：`{"answer": "5"}`。 |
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
| `{"bossbar": "text", "color": "red", "progress": "50"}`, `{"bossbar": false}` | 顶部状态条。 |
| `{"particle": "heart", "at": "player.place", "count": "10", "spread": "0.5", "motion": "0"}` | 粒子。 |
| `{"sidebar": "title", "lines": "settings.lines", "animation": "wave"}`, `{"sidebar": false}` | 右侧的面板。标题可以有动画：`wave`、`rainbow`、`blink` 或 `type`。 |
| `{"tablist": "text above", "footer": "text below"}`, `{"tabname": "text"}` | 玩家列表。 |
| `{"nametag": "&6[VIP] ", "suffix": "text", "order": "10"}`, `{"nametag": false}` | 名字前后的文字，显示在头顶和玩家列表中。`order` 越小，在列表中越靠上。 |
| `{"nick": "&dFoxy"}`, `{"nick": false}` | 让其他人看到该玩家使用另一个名字。 |
| `{"skin": "Notch", "else": [...]}`, `{"skin": false}` | Minecraft 账户的皮肤，或用 `value` 和 `signature` 指定的自定义皮肤。如果没有这样的账户，则执行 `else`。 |
| `{"rank": "vip", "days": "30"}`, `{"unrank": "vip"}` | 给予或移除模块**Ranks**中的等级。玩家只能给予低于自己的等级。 |
| `{"dash": "maintenance on"}` | 在 Dash 中执行操作：`maintenance`、`restart`、`backup`、`announce`、`switch`、`kick` 或 `ticket`。玩家需要一个已关联且拥有相应权限的 Dash 账户。 |
| `{"open": "workbench"}` | 也可以是 `enderchest` 和 `trash`。 |
| `{"menu": "title", "items": [{"item": "'diamond'", "name": "text", "lore": "text", "do": [...]}]}` | 可点击的菜单。按钮还可以带有 `"each": "row", "in": "settings.goods"`（每个条目一个按钮）、`"slot": "5"`、`"when"` 和 `"close": true`。`click` 表示左键、右键或 Shift 点击。 |
| `{"earn": "100"}`, `{"charge": "50", "else": [...]}` | 金钱。钱不够时会执行 `else`，然后流程结束。 |
| `{"take": "'diamond 3'", "else": [...]}` | 以同样的方式拿走物品。 |
| `{"perform": "spawn"}` | 让玩家以自己的权限执行一条命令。 |
| `{"health": "20"}`, `{"food": "20"}`, `{"levels": "5"}`, `{"xp": "50"}` | 设置生命值、饥饿值和等级，给予经验。 |
| `{"hurt": "4"}`, `{"burn": "3"}`, `{"push": "1", "forward": "0.5"}` | 造成伤害、点燃几秒、向上和向前抛起。 |
| `{"equip": "'iron_helmet'", "slot": "'head'"}`, `{"clearitems": true}` | 穿戴物品、清空物品栏。 |
| `{"respawnpoint": "player.place"}` | 玩家的重生点。 |
| `{"block": "stone", "at": "place"}`, `{"fill": "glass", "from": "place", "to": "place"}` | 更改方块，一次最多 20,000 个。 |
| `{"summon": "zombie", "at": "place", "count": "3", "name": "text"}`, `{"drop": "'diamond 3'", "at": "place"}` | 生成生物、掉落物品。 |
| `{"explode": "2", "at": "place", "breaks": "false"}`, `{"lightning": "place", "harm": "false"}` | 爆炸和闪电。 |
| `{"weather": "rain"}`, `{"clock": "18:00"}` | 天气（晴、雨、雷雨）和游戏时间。 |
| `{"discord": "text", "to": "settings.channel", "name": "text"}` | 发送到 Discord 频道的消息。 |
| `{"kick": "text"}`, `{"skipnight": true}`, `{"log": "text"}` | 踢出、跳过夜晚、写入模块日志。 |

## 文本和公式

文字可以包含颜色（`&a`、`&#ff8800`）、值（`{player.name}`）和链接：`[[Click me|/spawn]]`。要输入花括号，请写 `{{`。玩家输入的内容始终作为纯文本插入。以 `{?player.op}` 开头的文字或行只在该公式成立时显示。

公式支持 `+ - * / %`、`== != < <= > >=`、`&& || !`、`a ? b : c`、`'text'`、`[lists]`、`a.b` 和 `a[b]`。

| 名称 | 包含 |
| --- | --- |
| `player` | `name id world x y z place health maxhealth food level ping mode op flying canfly sneaking sleeping vanished frozen god idle playtime kills deaths money balance biome item itemname itemamount offhand below target targetplace sprinting swimming gliding burning wet ground riding exp freeslots mobkills rank rankid ranks rankplace prefix suffix role team teamtag nick nickname realname` |
| `settings`, `texts` | 你的设置和文本。 |
| `data.player`, `data.server`, `data.all` | 保存的值：玩家的、服务器的，以及所有人的（每行包含 `id`、`name` 和 `data`）。 |
| `session.player`, `session.server` | 在玩家离开或模块停止之前有效的值。 |
| `server` | `online max tps world worlds time night weather bank` |

函数：`count has keys values entries first last join split where sort top nested pick plus lower upper trim contains starts ends replace slice round floor min max abs number text random time now date either id distance place color plain online player can dataof sessionof inventory money price richest command known ranks hasrank mayrank`

数字和文本：`ceil sqrt power sin cos sum average commas short bar times title isnumber`。列表：`range reverse shuffle unique without find part map luck`。地点：`offset ahead center area around inside block biome surface mobs near`。物品：`carries`。

示例：`where(online(), 'sleeping')`、`can(player, 'others')`、`dataof(target).points`、`time(90)` 得到 `1m 30s`、`top(data.all, 'data.points', 10)`、`inside(player, around(data.server.spot, 20))`、`luck(settings.prizes, 'luck')`。

## 你自己的积木

```json
"blocks": [{ "name": "reward", "args": ["who", "amount"], "do": [
  { "earn": "amount", "for": "who" },
  { "answer": "who.money" }] }]
```

用 `{"call": "reward", "with": {"who": "player", "amount": "10"}}` 调用它。在里面记住的值只在里面有效。

## 你自己的页面

`page` 是一个有自己外观的完整 HTML 页面。它在封闭的框架中运行：不能访问 Dash，没有 Cookie，也没有网络。对象 `dashModule` 包含 `name`、`version`、`state`、`settings` 和 `data`（`data.server` 中的值）。

## 限制

一次运行在 10,000 个步骤或 100 毫秒后结束（等待时间不计）。一分钟内出现 20 次错误后，Dash 会关闭模块并显示原因。
