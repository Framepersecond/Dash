# 製作 Dash 模組

一個模組就是一個 JSON 檔案。它不含程式碼：你把現成的步驟組合起來，由 Dash 執行。同一個檔案可在 Paper、NeoForge 和 Fabric 上使用。

1. 在 Dash 中開啟**模組**，下載範例檔案。
2. 用任何文字編輯器修改它。
3. 在**你自己的模組**下新增它。Dash 會檢查檔案，並告訴你哪裡有什麼問題。
4. 點選**先自己試用**，輸入你自己的玩家名稱。只有你會注意到這個模組，它使用獨立的資料，主控台指令只會寫入記錄。運作正常後，點選**為所有人開啟**。

要修改模組，請再次新增新檔案。設定和資料會保留。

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
| `lists` | 模組頁面上附按鈕的清單。 |
| `texts`, `languages` | 給玩家看的文字及其翻譯。 |
| `page` | 選填：你自己的 HTML 頁面。 |
| `share` | `true`：管理員可以讓 `data.player` 在同一個 NeoDash 的所有伺服器上保持一致。 |

鍵 `"//"` 可以在任何位置寫註解。

## 設定

`{"id": "max", "type": "number", "label": "Homes per player", "help": "...", "default": 3, "min": 1, "max": 100}`

類型：`text`（一行，可用顏色和值）、`lines`（多行）、`number`、`toggle`、`choice`（搭配 `options`）、`word`、`words`（不含值的純文字）、`commands`（主控台指令，僅用於步驟 `run`）和 `table`（多列資料，搭配 `columns`）。`"pick": "items"`（或 `item`、`sound`、`worlds`）讓管理員從圖片或名稱中挑選，不必手動輸入。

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

`{"seconds": 10, "for": "players", "do": [...]}` 會對每位玩家執行，使用 `"for": "server"` 則只執行一次。

## 步驟

每個步驟都可以有 `"when": "formula"`。針對玩家的步驟作用於觸發它的玩家，或作用於 `"for": "formula"`。

| 步驟 | 作用 |
| --- | --- |
| `{"tell": "text"}` | 給玩家的訊息。 |
| `{"fail": "text"}` | 傳送訊息，然後結束。 |
| `{"broadcast": "text", "node": "use"}` | 給所有人的訊息，或只給擁有某權限的人。 |
| `{"if": "formula", "then": [...], "else": [...]}` | 條件判斷。 |
| `{"each": "name", "in": "list", "do": [...]}` | 對每個值重複執行。 |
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
| `{"sidebar": "title", "lines": "settings.lines"}`, `{"sidebar": false}` | 右側的面板。 |
| `{"tablist": "text above", "footer": "text below"}`, `{"tabname": "text"}` | 玩家清單。 |
| `{"open": "workbench"}` | 也可以是 `enderchest` 和 `trash`。 |
| `{"menu": "title", "items": [{"item": "'diamond'", "name": "text", "lore": "text", "do": [...]}]}` | 可點選的選單。按鈕也可以有 `"each": "row", "in": "settings.goods"`（每個項目一個按鈕）、`"slot": "5"`、`"when"` 和 `"close": true`。`click` 代表左鍵、右鍵或 Shift 點擊。 |
| `{"earn": "100"}`, `{"charge": "50", "else": [...]}` | 金錢。錢不夠時會執行 `else`，然後流程結束。 |
| `{"take": "'diamond 3'", "else": [...]}` | 以同樣的方式拿走物品。 |
| `{"perform": "spawn"}` | 讓玩家以自己的權限執行一條指令。 |
| `{"kick": "text"}`, `{"skipnight": true}`, `{"log": "text"}` | 踢出、跳過夜晚、寫入模組記錄。 |

## 文字和公式

文字可以包含顏色（`&a`、`&#ff8800`）、值（`{player.name}`）和連結：`[[Click me|/spawn]]`。大括號請寫成 `{{`。玩家輸入的內容一律以純文字插入。

公式支援 `+ - * / %`、`== != < <= > >=`、`&& || !`、`a ? b : c`、`'text'`、`[lists]`、`a.b` 和 `a[b]`。

| 名稱 | 包含 |
| --- | --- |
| `player` | `name id world x y z place health maxhealth food level ping mode op flying canfly sneaking sleeping vanished frozen god idle playtime kills deaths money balance` |
| `settings`, `texts` | 你的設定和文字。 |
| `data.player`, `data.server`, `data.all` | 儲存的值：玩家的、伺服器的，以及所有人的（每列包含 `id`、`name` 和 `data`）。 |
| `session.player`, `session.server` | 在玩家離開或模組停止之前有效的值。 |
| `server` | `online max tps world worlds time night bank` |

函式：`count has keys values entries first last join split where sort top nested pick plus lower upper trim contains starts ends replace slice round floor min max abs number text random time now date either id distance place color plain online player can dataof sessionof inventory money price richest command`

範例：`where(online(), 'sleeping')`、`can(player, 'others')`、`dataof(target).points`、`time(90)` 得到 `1m 30s`、`top(data.all, 'data.points', 10)`。

## 你自己的頁面

`page` 是一個有自己外觀的完整 HTML 頁面。它在封閉的框架中執行：不能存取 Dash，沒有 Cookie，也沒有網路。物件 `dashModule` 包含 `name`、`version`、`state`、`settings` 和 `data`（`data.server` 中的值）。

## 限制

一次執行在 10,000 個步驟或 100 毫秒後結束（等待時間不計）。一分鐘內出現 20 次錯誤後，Dash 會關閉模組並顯示原因。
