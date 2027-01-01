# 製作 Dash 模組

一個模組就是一個 JSON 檔案。它不含程式碼：你把現成的步驟組合起來，由 Dash 執行。同一個檔案可在 Paper、NeoForge 和 Fabric 上使用。

1. 在 Dash 中開啟**模組**，下載範例檔案。
2. 用任何文字編輯器修改它。
3. 在**你自己的模組**下新增它。Dash 會檢查檔案，並告訴你哪裡有什麼問題。
4. 點選**先自己試用**，輸入你自己的玩家名稱。只有你會注意到這個模組，它使用獨立的資料，主控台指令只會寫入記錄。運作正常後，點選**為所有人開啟**。

要修改模組，請再次新增新檔案。設定和資料會保留。

你不必自己寫檔案：**進階製作工具**能開啟任何模組，並以連線卡片（**Trails**）或積木顯示。它的**程式碼**按鈕可以顯示檔案。

## 檔案

| 鍵 | 意義 |
| --- | --- |
| `format` | 一律為 `1`。 |
| `id` | 簡短名稱，例如 `lucky-coin`：a-z、0-9 和 `-`。它永遠不變。 |
| `name`, `version`, `author`, `about` | 顯示在 Dash 中。 |
| `icon` | Google Material Symbols 中的名稱，例如 `redeem`。 |
| `category` | `Team`、`Teleport`、`Players`、`Server`、`Fun` 或 `Other`。 |
| `settings` | 管理員可以在 Dash 中變更的內容。 |
| `permissions` | 額外權限：`{"id": "others", "label": "Use it for others", "who": "team"}`。 |
| `commands`, `events`, `timers` | 事情何時發生。 |
| `blocks` | 你自己命名的步驟，請見下文。 |
| `lists` | 模組頁面上附按鈕的清單。 |
| `texts`, `languages` | 給玩家看的文字及其翻譯。 |
| `page` | 選填：你自己的 HTML 頁面。 |
| `share` | `true`：管理員可以讓 `data.player` 在同一個 NeoDash 的所有伺服器上保持一致。 |

鍵 `"//"` 可以在任何位置寫註解。

## 設定

`{"id": "max", "type": "number", "label": "Homes per player", "help": "...", "default": 3, "min": 1, "max": 100}`

類型：`text`（一行，可用顏色和值）、`lines`（多行）、`number`、`toggle`、`choice`（可搭配 `options` 和 `names`）、`word`、`words`（不含值的純文字）、`commands`（主控台指令，僅用於步驟 `run`）和 `table`（多列項目，搭配 `columns`）。`webhook` 是 Discord 頻道的秘密網址，僅用於步驟 `discord`。`"pick": "items"`（或 `item`、`sound`、`worlds`、`group`）讓管理員從圖片或名稱中選擇，不必輸入。

## 指令、事件和計時器

```json
{ "name": "heal", "aliases": ["h"], "about": "Fill up all hearts", "who": "team", "cooldown": "60",
  "args": [{ "name": "target", "type": "player", "optional": true }],
  "do": [{ "heal": true, "for": "either(target, player)" }] }
```

* `who`：`everyone`、`team`（管理員 OP）或 `nobody`。管理員可以變更。權限外掛可以使用 `dash.module.<id>.<command>`。
* `args` 的類型：`word`、`number`、`player`、`account`（有金錢紀錄的玩家，不論是否在線上），以及接收後面全部內容的 `text`。`suggest` 是傳回清單的公式。
* `console: true` 允許在主控台使用該指令。此時 `player` 為空。
* `cooldown` 是表示秒數的公式。擁有權限 `nowait` 則無需等待。

`{"on": "join", "do": [...]}`。事件及其值：

| 事件 | 值 |
| --- | --- |
| `start`, `stop` | 模組被開啟或關閉。 |
| `join` | `event.first`。步驟 `message` 可變更加入訊息。 |
| `quit`, `death` | 死亡時有 `event.place`、`event.killer` 和 `event.text`。`message` 可變更訊息。 |
| `chat` | `event.message`。用 `format` 設定外觀，或用 `cancel` 阻止訊息。 |
| `respawn` | `event.bed` |
| `teleport` | `event.from`, `event.to` |
| `bed`, `sneak` | `event.sneaking` |
| `break`, `place` | `event.block`, `event.place` |
| `click` | 按右鍵：`event.block`、`event.item`、`event.place`。 |
| `attack`, `talk`, `kill` | `event.type`、`event.name`、`event.place`，如果對方是玩家還有 `event.player`。 |
| `hurt` | `event.amount`, `event.cause`, `event.type`, `event.player` |
| `eat`, `craft`, `pickup`, `drop`, `fish` | `event.item`, `event.amount` |
| `advancement` | `event.title`, `event.id` |
| `typed` | 任何指令：`event.command`、`event.text`。密碼絕不會傳出去。 |
| `level`, `world` | `event.from`, `event.to` |
| `sprint`, `swim`, `glide` | `event.on` |
| `day`, `night` | 天亮或天黑時。 |
| `enter`, `leave` | 需要 `"area": "around(data.server.spot, 10)"`。 |
| `signal` | 需要 `"name": "go"`。值為 `event.value`。 |

`{"seconds": 10, "for": "players", "do": [...]}` 會對每位玩家執行，使用 `"for": "server"` 則只執行一次。`{"at": ["18:00"], "days": ["fri", "sat"], "do": [...]}` 在一天中的指定時間執行。

步驟 `cancel` 也會阻止 `break`、`place`、`click`、`attack`、`talk`、`hurt` 和 `typed`。每個事件都可以有 `"when": "formula"`。

## 步驟

每個步驟都可以有 `"when": "formula"`。針對玩家的步驟作用於觸發它的玩家，或作用於 `"for": "formula"`。

| 步驟 | 作用 |
| --- | --- |
| `{"tell": "text"}` | 給玩家的訊息。 |
| `{"fail": "text"}` | 傳送訊息，然後結束。 |
| `{"broadcast": "text", "node": "use"}` | 給所有人的訊息，或只給擁有某權限的人。 |
| `{"if": "formula", "then": [...], "else": [...]}` | 條件判斷。 |
| `{"each": "name", "in": "list", "do": [...]}` | 對每個值重複執行。 |
| `{"repeat": "5", "as": "i", "do": [...]}`, `{"while": "formula", "do": [...]}` | 重複若干次，或只要條件成立就一直重複。`break` 跳出迴圈，`next` 進入下一輪。 |
| `{"later": "10", "do": [...]}` | 稍後才做某件事，但不等它。 |
| `{"send": "go", "with": "5"}` | 啟動模組中所有使用這個名稱的 `signal` 事件。 |
| `{"call": "name", "with": {"who": "player"}, "into": "result"}` | 執行你自己的積木。`answer` 傳回一個值：`{"answer": "5"}`。 |
| `{"let": "name", "be": "formula"}` | 在本次執行中記住一個值。 |
| `{"set": "data.player.points", "to": "5"}` | 儲存一個值。`add`（搭配 `by`）累加，`remove` 刪除。 |
| `{"wait": "3"}`, `{"stop": true}` | 等待幾秒，或在此結束。 |
| `{"command": "give {player.name} bread"}` | 主控台指令。第一個字詞是固定的；不允許 `op` 或 `stop` 之類的指令。 |
| `{"run": "settings.commands"}` | 來自設定的主控台指令。 |
| `{"teleport": "place", "who": "player", "warmup": "3", "warmupText": "...", "movedText": "..."}` | 傳送到某個地點或玩家。 |
| `{"spread": "5000", "min": "500", "world": "'world'"}` | 傳送到隨機的安全地點。 |
| `heal`, `feed`, `fly`, `god`, `freeze`, `vanish` | 用公式開啟或關閉：`{"fly": "true"}`。 |
| `{"speed": "3"}`, `{"mode": "adventure"}` | 1 到 10 的速度，遊戲模式。 |
| `{"give": "'diamond_sword 1 sharpness:2 name:My_Sword'"}` | 一個物品或一個清單。 |
| `{"effect": "minecraft:speed", "seconds": "30", "level": "2"}` | 藥水效果。 |
| `{"title": "text", "subtitle": "text", "seconds": "3"}`, `{"actionbar": "text"}` | 螢幕上的文字。 |
| `{"sound": "entity.player.levelup", "volume": "1", "pitch": "1"}` | 聲音。 |
| `{"bossbar": "text", "color": "red", "progress": "50"}`, `{"bossbar": false}` | 頂端狀態條。 |
| `{"particle": "heart", "at": "player.place", "count": "10", "spread": "0.5", "motion": "0"}` | 粒子。 |
| `{"sidebar": "title", "lines": "settings.lines", "animation": "wave"}`, `{"sidebar": false}` | 右側的面板。標題可以有動畫：`wave`、`rainbow`、`blink` 或 `type`。 |
| `{"tablist": "text above", "footer": "text below"}`, `{"tabname": "text"}` | 玩家清單。 |
| `{"nametag": "&6[VIP] ", "suffix": "text", "order": "10"}`, `{"nametag": false}` | 名稱前後的文字，顯示在頭頂和玩家清單中。`order` 越小，在清單中越上面。 |
| `{"nick": "&dFoxy"}`, `{"nick": false}` | 讓其他人看到該玩家使用另一個名稱。 |
| `{"skin": "Notch", "else": [...]}`, `{"skin": false}` | Minecraft 帳號的造型，或用 `value` 和 `signature` 指定的自訂造型。如果沒有這樣的帳號，則執行 `else`。 |
| `{"rank": "vip", "days": "30"}`, `{"unrank": "vip"}` | 給予或移除模組**Ranks**中的等級。玩家只能給予低於自己的等級。 |
| `{"dash": "maintenance on"}` | 在 Dash 中執行操作：`maintenance`、`restart`、`backup`、`announce`、`switch`、`kick` 或 `ticket`。玩家需要一個已關聯且擁有相應權限的 Dash 帳號。 |
| `{"open": "workbench"}` | 也可以是 `enderchest` 和 `trash`。 |
| `{"menu": "title", "items": [{"item": "'diamond'", "name": "text", "lore": "text", "do": [...]}]}` | 可點選的選單。按鈕也可以有 `"each": "row", "in": "settings.goods"`（每個項目一個按鈕）、`"slot": "5"`、`"when"` 和 `"close": true`。`click` 代表左鍵、右鍵或 Shift 點擊。 |
| `{"earn": "100"}`, `{"charge": "50", "else": [...]}` | 金錢。錢不夠時會執行 `else`，然後流程結束。 |
| `{"take": "'diamond 3'", "else": [...]}` | 以同樣的方式拿走物品。 |
| `{"perform": "spawn"}` | 讓玩家以自己的權限執行一條指令。 |
| `{"health": "20"}`, `{"food": "20"}`, `{"levels": "5"}`, `{"xp": "50"}` | 設定生命值、飽食度和等級，給予經驗值。 |
| `{"hurt": "4"}`, `{"burn": "3"}`, `{"push": "1", "forward": "0.5"}` | 造成傷害、點燃幾秒、往上和往前拋。 |
| `{"equip": "'iron_helmet'", "slot": "'head'"}`, `{"clearitems": true}` | 穿戴物品、清空物品欄。 |
| `{"respawnpoint": "player.place"}` | 玩家的重生點。 |
| `{"block": "stone", "at": "place"}`, `{"fill": "glass", "from": "place", "to": "place"}` | 變更方塊，一次最多 20,000 個。 |
| `{"summon": "zombie", "at": "place", "count": "3", "name": "text"}`, `{"drop": "'diamond 3'", "at": "place"}` | 生成生物、掉落物品。 |
| `{"explode": "2", "at": "place", "breaks": "false"}`, `{"lightning": "place", "harm": "false"}` | 爆炸和閃電。 |
| `{"weather": "rain"}`, `{"clock": "18:00"}` | 天氣（晴天、下雨、雷雨）和遊戲時間。 |
| `{"discord": "text", "to": "settings.channel", "name": "text"}` | 傳到 Discord 頻道的訊息。 |
| `{"kick": "text"}`, `{"skipnight": true}`, `{"log": "text"}` | 踢出、跳過夜晚、寫入模組記錄。 |

## 文字和公式

文字可以包含顏色（`&a`、`&#ff8800`）、值（`{player.name}`）和連結：`[[Click me|/spawn]]`。若要輸入大括號，請寫 `{{`。玩家輸入的內容一律以純文字插入。以 `{?player.op}` 開頭的文字或行只在該公式成立時顯示。

公式支援 `+ - * / %`、`== != < <= > >=`、`&& || !`、`a ? b : c`、`'text'`、`[lists]`、`a.b` 和 `a[b]`。

| 名稱 | 包含 |
| --- | --- |
| `player` | `name id world x y z place health maxhealth food level ping mode op flying canfly sneaking sleeping vanished frozen god idle playtime kills deaths money balance biome item itemname itemamount offhand below target targetplace sprinting swimming gliding burning wet ground riding exp freeslots mobkills rank rankid ranks rankplace prefix suffix role team teamtag nick nickname realname` |
| `settings`, `texts` | 你的設定和文字。 |
| `data.player`, `data.server`, `data.all` | 儲存的值：玩家的、伺服器的，以及所有人的（每列包含 `id`、`name` 和 `data`）。 |
| `session.player`, `session.server` | 在玩家離開或模組停止之前有效的值。 |
| `server` | `online max tps world worlds time night weather bank` |

函式：`count has keys values entries first last join split where sort top nested pick plus lower upper trim contains starts ends replace slice round floor min max abs number text random time now date either id distance place color plain online player can dataof sessionof inventory money price richest command known ranks hasrank mayrank`

數字和文字：`ceil sqrt power sin cos sum average commas short bar times title isnumber`。清單：`range reverse shuffle unique without find part map luck`。地點：`offset ahead center area around inside block biome surface mobs near`。物品：`carries`。

範例：`where(online(), 'sleeping')`、`can(player, 'others')`、`dataof(target).points`、`time(90)` 得到 `1m 30s`、`top(data.all, 'data.points', 10)`、`inside(player, around(data.server.spot, 20))`、`luck(settings.prizes, 'luck')`。

## 你自己的積木

```json
"blocks": [{ "name": "reward", "args": ["who", "amount"], "do": [
  { "earn": "amount", "for": "who" },
  { "answer": "who.money" }] }]
```

用 `{"call": "reward", "with": {"who": "player", "amount": "10"}}` 使用它。在裡面記住的值只在裡面有效。

## 你自己的頁面

`page` 是一個有自己外觀的完整 HTML 頁面。它在封閉的框架中執行：不能存取 Dash，沒有 Cookie，也沒有網路。物件 `dashModule` 包含 `name`、`version`、`state`、`settings` 和 `data`（`data.server` 中的值）。

## 限制

一次執行在 10,000 個步驟或 100 毫秒後結束（等待時間不計）。一分鐘內出現 20 次錯誤後，Dash 會關閉模組並顯示原因。
